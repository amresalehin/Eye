#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <array>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <type_traits>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace {

constexpr const char * kLogTag = "EmreLlamaOcr";
constexpr int32_t kBatchSize = 512;
constexpr int32_t kMaxMobileCtx = 8192;

std::mutex g_log_mutex;
std::string g_last_error_log;

void clear_last_error_log() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    g_last_error_log.clear();
}

std::string get_last_error_log() {
    std::lock_guard<std::mutex> lock(g_log_mutex);
    std::string trimmed = g_last_error_log;
    while (!trimmed.empty() && (trimmed.back() == '\n' || trimmed.back() == '\r' || trimmed.back() == ' ')) {
        trimmed.pop_back();
    }
    return trimmed;
}

void android_llama_log_callback(enum ggml_log_level level, const char * text, void * /*user_data*/) {
    if (text == nullptr || text[0] == '\0') {
        return;
    }

    int prio = ANDROID_LOG_DEBUG;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR:
            prio = ANDROID_LOG_ERROR;
            break;
        case GGML_LOG_LEVEL_WARN:
            prio = ANDROID_LOG_WARN;
            break;
        case GGML_LOG_LEVEL_INFO:
            prio = ANDROID_LOG_INFO;
            break;
        case GGML_LOG_LEVEL_CONT:
            prio = ANDROID_LOG_INFO;
            break;
        default:
            return;
    }

    __android_log_print(prio, kLogTag, "%s", text);

    if (level == GGML_LOG_LEVEL_ERROR) {
        std::lock_guard<std::mutex> lock(g_log_mutex);
        if (g_last_error_log.size() < 512) {
            g_last_error_log.append(text);
            if (g_last_error_log.size() > 512) {
                g_last_error_log.resize(512);
            }
        }
    }
}

struct MtmdBitmapDeleter {
    void operator()(mtmd_bitmap * ptr) const noexcept {
        if (ptr != nullptr) mtmd_bitmap_free(ptr);
    }
};

struct MtmdChunksDeleter {
    void operator()(mtmd_input_chunks * ptr) const noexcept {
        if (ptr != nullptr) mtmd_input_chunks_free(ptr);
    }
};

struct LlamaSamplerDeleter {
    void operator()(llama_sampler * ptr) const noexcept {
        if (ptr != nullptr) llama_sampler_free(ptr);
    }
};

struct OcrRuntimeState {
    std::mutex mutex;
    bool backend_initialized = false;
    std::string model_path;
    std::string mmproj_path;
    int32_t threads = 4;
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    mtmd_context * mctx = nullptr;

    void release_locked() noexcept {
        if (mctx != nullptr) {
            mtmd_free(mctx);
            mctx = nullptr;
        }
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
        model_path.clear();
        mmproj_path.clear();
    }

    void ensure_loaded_locked(
        const std::string & new_model_path,
        const std::string & new_mmproj_path,
        int32_t new_threads
    ) {
        if (!backend_initialized) {
            llama_log_set(android_llama_log_callback, nullptr);
            mtmd_helper_log_set(android_llama_log_callback, nullptr);
            llama_backend_init();
            backend_initialized = true;
        }

        const int32_t clamped_threads = std::clamp(new_threads, 1, 8);
        if (model != nullptr && ctx != nullptr && mctx != nullptr &&
            model_path == new_model_path &&
            mmproj_path == new_mmproj_path &&
            threads == clamped_threads) {
            return;
        }

        release_locked();

        __android_log_print(
            ANDROID_LOG_INFO,
            kLogTag,
            "Loading Deep Read VLM: model=%s mmproj=%s threads=%d",
            new_model_path.c_str(),
            new_mmproj_path.c_str(),
            clamped_threads
        );

        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = 0;

        model = llama_model_load_from_file(new_model_path.c_str(), mparams);
        if (model == nullptr) {
            throw std::runtime_error("Failed to load GGUF language model from " + new_model_path);
        }

        const int32_t train_ctx = llama_model_n_ctx_train(model);
        int32_t target_ctx = (train_ctx > 0)
            ? std::min<int32_t>(train_ctx, kMaxMobileCtx)
            : kMaxMobileCtx;

        llama_context_params cparams = llama_context_default_params();
        cparams.n_batch = kBatchSize;
        cparams.n_ubatch = kBatchSize;
        cparams.n_threads = clamped_threads;
        cparams.n_threads_batch = clamped_threads;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        // Cap context to kMaxMobileCtx (8192) so models with 32K–256K training windows
        // (e.g. LFM2.5-VL, Qwen3-VL) do not trigger Android LMK / native OOM kills.
        // Prefer Q8_0 KV cache (~50% less RAM) when supported by Flash Attention, falling
        // back to F16 for architectures that require unquantized V cache.
        while (ctx == nullptr) {
            cparams.n_ctx = static_cast<uint32_t>(target_ctx);
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
            ctx = llama_init_from_model(model, cparams);
            if (ctx == nullptr) {
                cparams.type_k = GGML_TYPE_F16;
                cparams.type_v = GGML_TYPE_F16;
                ctx = llama_init_from_model(model, cparams);
            }
            if (ctx != nullptr || target_ctx <= 2048) {
                break;
            }
            target_ctx /= 2;
        }
        if (ctx == nullptr) {
            release_locked();
            throw std::runtime_error("Failed to initialize llama_context for Deep Read.");
        }

        mtmd_context_params mtmd_params = mtmd_context_params_default();
        mtmd_params.use_gpu = false;
        mtmd_params.print_timings = false;
        mtmd_params.n_threads = clamped_threads;
        mtmd_params.media_marker = mtmd_default_marker();
        mtmd_params.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;
        mtmd_params.warmup = false;

        mctx = mtmd_init_from_file(new_mmproj_path.c_str(), model, mtmd_params);
        if (mctx == nullptr) {
            release_locked();
            throw std::runtime_error("Failed to load multimodal projector from " + new_mmproj_path);
        }

        if (!mtmd_support_vision(mctx)) {
            release_locked();
            throw std::runtime_error("Loaded mmproj file does not support vision input.");
        }

        model_path = new_model_path;
        mmproj_path = new_mmproj_path;
        threads = clamped_threads;
    }

    void ensure_text_loaded_locked(
        const std::string & new_model_path,
        int32_t new_threads
    ) {
        if (!backend_initialized) {
            llama_log_set(android_llama_log_callback, nullptr);
            mtmd_helper_log_set(android_llama_log_callback, nullptr);
            llama_backend_init();
            backend_initialized = true;
        }

        const int32_t clamped_threads = std::clamp(new_threads, 1, 8);
        if (model != nullptr && ctx != nullptr &&
            model_path == new_model_path &&
            threads == clamped_threads) {
            return;
        }

        release_locked();

        __android_log_print(
            ANDROID_LOG_INFO,
            kLogTag,
            "Loading AI OCR text model: model=%s threads=%d",
            new_model_path.c_str(),
            clamped_threads
        );

        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = 0;

        model = llama_model_load_from_file(new_model_path.c_str(), mparams);
        if (model == nullptr) {
            throw std::runtime_error("Failed to load GGUF language model from " + new_model_path);
        }

        const int32_t train_ctx = llama_model_n_ctx_train(model);
        int32_t target_ctx = (train_ctx > 0)
            ? std::min<int32_t>(train_ctx, kMaxMobileCtx)
            : kMaxMobileCtx;

        llama_context_params cparams = llama_context_default_params();
        cparams.n_batch = kBatchSize;
        cparams.n_ubatch = kBatchSize;
        cparams.n_threads = clamped_threads;
        cparams.n_threads_batch = clamped_threads;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        while (ctx == nullptr) {
            cparams.n_ctx = static_cast<uint32_t>(target_ctx);
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
            ctx = llama_init_from_model(model, cparams);
            if (ctx == nullptr) {
                cparams.type_k = GGML_TYPE_F16;
                cparams.type_v = GGML_TYPE_F16;
                ctx = llama_init_from_model(model, cparams);
            }
            if (ctx != nullptr || target_ctx <= 2048) {
                break;
            }
            target_ctx /= 2;
        }
        if (ctx == nullptr) {
            release_locked();
            throw std::runtime_error("Failed to initialize llama_context for AI OCR.");
        }

        model_path = new_model_path;
        mmproj_path.clear();
        threads = clamped_threads;
    }
};

OcrRuntimeState g_runtime;

std::string jstring_to_utf8(JNIEnv * env, jstring value) {
    if (value == nullptr || env->ExceptionCheck()) return {};
    const jsize len = env->GetStringLength(value);
    if (len <= 0 || env->ExceptionCheck()) return {};
    const jchar * chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return {};

    std::string out;
    out.reserve(static_cast<size_t>(len));

    auto append_codepoint = [&out](uint32_t cp) {
        if (cp <= 0x7F) {
            out.push_back(static_cast<char>(cp));
        } else if (cp <= 0x7FF) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0xFFFF) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp <= 0x10FFFF) {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    };

    for (jsize i = 0; i < len; ++i) {
        const uint32_t u = chars[i];
        if (u >= 0xD800 && u <= 0xDBFF) {
            if (i + 1 < len) {
                const uint32_t low = chars[i + 1];
                if (low >= 0xDC00 && low <= 0xDFFF) {
                    const uint32_t cp = 0x10000 + (((u - 0xD800) << 10) | (low - 0xDC00));
                    append_codepoint(cp);
                    ++i;
                    continue;
                }
            }
            append_codepoint(0xFFFD);
        } else if (u >= 0xDC00 && u <= 0xDFFF) {
            append_codepoint(0xFFFD);
        } else {
            append_codepoint(u);
        }
    }

    env->ReleaseStringChars(value, chars);
    return out;
}

void throw_illegal_state(JNIEnv * env, const std::string & message) {
    if (env->ExceptionCheck()) return;
    jclass ex_class = env->FindClass("java/lang/IllegalStateException");
    if (ex_class != nullptr) {
        env->ThrowNew(ex_class, message.c_str());
    }
}

jstring utf8_to_jstring(JNIEnv * env, const std::string & utf8) {
    std::vector<jchar> utf16;
    utf16.reserve(utf8.size());

    const size_t len = utf8.size();
    size_t i = 0;
    while (i < len) {
        uint32_t cp = 0xFFFD;
        const uint8_t b0 = static_cast<uint8_t>(utf8[i]);
        if (b0 < 0x80) {
            cp = b0;
            i += 1;
        } else if ((b0 & 0xE0) == 0xC0 && i + 1 < len) {
            const uint8_t b1 = static_cast<uint8_t>(utf8[i + 1]);
            if ((b1 & 0xC0) == 0x80) {
                const uint32_t candidate = ((b0 & 0x1F) << 6) | (b1 & 0x3F);
                if (candidate >= 0x80) cp = candidate;
                i += 2;
            } else {
                i += 1;
            }
        } else if ((b0 & 0xF0) == 0xE0 && i + 2 < len) {
            const uint8_t b1 = static_cast<uint8_t>(utf8[i + 1]);
            const uint8_t b2 = static_cast<uint8_t>(utf8[i + 2]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80) {
                const uint32_t candidate = ((b0 & 0x0F) << 12) | ((b1 & 0x3F) << 6) | (b2 & 0x3F);
                if (candidate >= 0x800 && !(candidate >= 0xD800 && candidate <= 0xDFFF)) {
                    cp = candidate;
                }
                i += 3;
            } else {
                i += 1;
            }
        } else if ((b0 & 0xF8) == 0xF0 && i + 3 < len) {
            const uint8_t b1 = static_cast<uint8_t>(utf8[i + 1]);
            const uint8_t b2 = static_cast<uint8_t>(utf8[i + 2]);
            const uint8_t b3 = static_cast<uint8_t>(utf8[i + 3]);
            if ((b1 & 0xC0) == 0x80 && (b2 & 0xC0) == 0x80 && (b3 & 0xC0) == 0x80) {
                const uint32_t candidate =
                    ((b0 & 0x07) << 18) | ((b1 & 0x3F) << 12) | ((b2 & 0x3F) << 6) | (b3 & 0x3F);
                if (candidate >= 0x10000 && candidate <= 0x10FFFF) {
                    cp = candidate;
                }
                i += 4;
            } else {
                i += 1;
            }
        } else {
            i += 1;
        }

        if (cp <= 0xFFFF) {
            utf16.push_back(static_cast<jchar>(cp));
        } else {
            const uint32_t adj = cp - 0x10000;
            utf16.push_back(static_cast<jchar>(0xD800 + (adj >> 10)));
            utf16.push_back(static_cast<jchar>(0xDC00 + (adj & 0x3FF)));
        }
    }

    static const jchar kEmptyUtf16 = 0;
    return env->NewString(
        utf16.empty() ? &kEmptyUtf16 : utf16.data(),
        static_cast<jsize>(utf16.size())
    );
}

bool should_add_special(const llama_model * model, const std::string & formatted_prompt) {
    const llama_vocab * vocab = llama_model_get_vocab(model);
    if (vocab == nullptr || !llama_vocab_get_add_bos(vocab)) {
        return false;
    }
    const llama_token bos = llama_vocab_bos(vocab);
    if (bos == LLAMA_TOKEN_NULL) {
        return true;
    }
    char bos_buf[64];
    const int32_t bos_len = llama_token_to_piece(
        vocab,
        bos,
        bos_buf,
        static_cast<int32_t>(sizeof(bos_buf)),
        /*lstrip=*/0,
        /*special=*/true
    );
    if (bos_len <= 0) {
        return true;
    }
    const std::string bos_piece(bos_buf, static_cast<size_t>(bos_len));
    return formatted_prompt.rfind(bos_piece, 0) != 0;
}

std::string append_no_think_suffix_if_needed(const char * tmpl, std::string formatted) {
    if (tmpl == nullptr) {
        return formatted;
    }
    if (std::strstr(tmpl, "<think>\n\n</think>") != nullptr ||
        std::strstr(tmpl, "<think>\\n\\n</think>") != nullptr) {
        if (formatted.find("<think>") == std::string::npos) {
            formatted.append("<think>\n\n</think>\n\n");
        }
    }
    return formatted;
}

std::string apply_model_template(const llama_model * model, const std::string & user_prompt) {
    const char * marker = mtmd_default_marker();
    const std::string user_content = (!user_prompt.empty() && user_prompt.front() != '\n')
        ? (std::string(marker) + "\n" + user_prompt)
        : (std::string(marker) + user_prompt);

    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && tmpl[0] != '\0') {
        llama_chat_message msg{};
        msg.role = "user";
        msg.content = user_content.c_str();

        std::vector<char> buf(user_content.size() + 512, '\0');
        int32_t res = llama_chat_apply_template(
            tmpl,
            &msg,
            1,
            /*add_ass=*/true,
            buf.data(),
            static_cast<int32_t>(buf.size())
        );
        if (res >= static_cast<int32_t>(buf.size())) {
            buf.resize(static_cast<size_t>(res) + 1, '\0');
            res = llama_chat_apply_template(
                tmpl,
                &msg,
                1,
                /*add_ass=*/true,
                buf.data(),
                static_cast<int32_t>(buf.size())
            );
        }
        if (res > 0 && static_cast<size_t>(res) < buf.size()) {
            return append_no_think_suffix_if_needed(tmpl, std::string(buf.data(), static_cast<size_t>(res)));
        }

        // Fallback for Jinja templates with custom macros (such as GLM-OCR, PaddleOCR-VL, or Qwen3.5).
        if (std::strstr(tmpl, "[gMASK]<sop>") != nullptr) {
            return "[gMASK]<sop><|user|>\n" + user_content + "<|assistant|>\n";
        }
        if (std::strstr(tmpl, "<|begin_of_sentence|>") != nullptr) {
            return "<|begin_of_sentence|>User: " + user_content + "\nAssistant:\n";
        }
        return append_no_think_suffix_if_needed(
            tmpl,
            "<|im_start|>user\n" + user_content + "<|im_end|>\n<|im_start|>assistant\n"
        );
    }

    return "User: " + user_content + "\nAssistant:\n";
}

size_t count_substr(const std::string & haystack, const std::string & needle) {
    if (needle.empty()) return 0;
    size_t count = 0;
    size_t pos = 0;
    while ((pos = haystack.find(needle, pos)) != std::string::npos) {
        ++count;
        pos += needle.size();
    }
    return count;
}

// Some chat templates (or the legacy llama_chat_apply_template matcher picking a
// look-alike template) can drop or rewrite the user content, which removes the
// <__media__> marker. mtmd_tokenize then fails with "number of media markers in
// text (0) does not match number of bitmaps (1)". Guarantee exactly one marker.
std::string build_formatted_prompt(const llama_model * model, const std::string & user_prompt) {
    const std::string marker = mtmd_default_marker();
    std::string formatted = apply_model_template(model, user_prompt);

    const size_t markers = count_substr(formatted, marker);
    if (markers == 1) {
        return formatted;
    }

    __android_log_print(
        ANDROID_LOG_WARN,
        kLogTag,
        "Chat template produced %zu media markers (expected 1); repairing prompt.",
        markers
    );

    // Too many markers: keep the first one only.
    if (markers > 1) {
        const size_t first = formatted.find(marker);
        std::string repaired = formatted.substr(0, first + marker.size());
        size_t pos = first + marker.size();
        size_t next;
        while ((next = formatted.find(marker, pos)) != std::string::npos) {
            repaired.append(formatted, pos, next - pos);
            pos = next + marker.size();
        }
        repaired.append(formatted, pos, std::string::npos);
        return repaired;
    }

    // No marker: put it right before the user's text if the template kept that.
    if (!user_prompt.empty()) {
        const size_t at = formatted.rfind(user_prompt);
        if (at != std::string::npos) {
            formatted.insert(at, marker);
            return formatted;
        }
    }

    // Template swallowed the user turn entirely: use an explicit generic prompt.
    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && std::strstr(tmpl, "[gMASK]<sop>") != nullptr) {
        return "[gMASK]<sop><|user|>\n" + marker + user_prompt + "<|assistant|>\n";
    }
    if (tmpl != nullptr && std::strstr(tmpl, "<|begin_of_sentence|>") != nullptr) {
        return "<|begin_of_sentence|>User: " + marker + "\n" + user_prompt + "\nAssistant:\n";
    }
    return append_no_think_suffix_if_needed(
        tmpl,
        "<|im_start|>user\n" + marker + "\n" + user_prompt + "<|im_end|>\n<|im_start|>assistant\n"
    );
}

std::string run_inference_locked(
    const uint8_t * rgb_data,
    int32_t width,
    int32_t height,
    const std::string & prompt,
    int32_t max_tokens
) {
    std::unique_ptr<mtmd_bitmap, MtmdBitmapDeleter> bitmap(
        mtmd_bitmap_init(static_cast<uint32_t>(width), static_cast<uint32_t>(height), rgb_data)
    );
    if (!bitmap) {
        throw std::runtime_error("Failed to create mtmd vision bitmap.");
    }

    const std::string formatted_prompt = build_formatted_prompt(g_runtime.model, prompt);
    const mtmd_bitmap * bitmaps[1] = { bitmap.get() };

    mtmd_input_text text_input{};
    text_input.text = formatted_prompt.c_str();
    text_input.text_len = formatted_prompt.size();
    text_input.add_special = should_add_special(g_runtime.model, formatted_prompt);
    text_input.parse_special = true;

    std::unique_ptr<mtmd_input_chunks, MtmdChunksDeleter> chunks(mtmd_input_chunks_init());
    if (!chunks) {
        throw std::runtime_error("Failed to allocate mtmd input chunks.");
    }

    clear_last_error_log();
    const int32_t tok_rc = mtmd_tokenize(g_runtime.mctx, chunks.get(), &text_input, bitmaps, 1);
    if (tok_rc != 0) {
        const std::string detail = get_last_error_log();
        __android_log_print(
            ANDROID_LOG_ERROR,
            kLogTag,
            "mtmd_tokenize rc=%d image=%dx%d prompt_head=%.160s",
            tok_rc,
            width,
            height,
            formatted_prompt.c_str()
        );
        throw std::runtime_error(
            detail.empty()
                ? ("mtmd_tokenize failed with code " + std::to_string(tok_rc))
                : ("mtmd_tokenize failed with code " + std::to_string(tok_rc) + ": " + detail)
        );
    }

    llama_memory_clear(llama_get_memory(g_runtime.ctx), true);

    clear_last_error_log();
    llama_pos n_past = 0;
    const int32_t eval_rc = mtmd_helper_eval_chunks(
        g_runtime.mctx,
        g_runtime.ctx,
        chunks.get(),
        /*n_past=*/0,
        /*seq_id=*/0,
        kBatchSize,
        /*logits_last=*/true,
        &n_past
    );
    if (eval_rc != 0) {
        const std::string detail = get_last_error_log();
        throw std::runtime_error(
            detail.empty()
                ? ("mtmd_helper_eval_chunks failed with code " + std::to_string(eval_rc))
                : ("mtmd_helper_eval_chunks failed with code " + std::to_string(eval_rc) + ": " + detail)
        );
    }

    const llama_vocab * vocab = llama_model_get_vocab(g_runtime.model);
    const auto sparams = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, LlamaSamplerDeleter> sampler(llama_sampler_chain_init(sparams));
    if (!sampler) {
        throw std::runtime_error("Failed to create llama sampler chain.");
    }
    // Apply top-k before penalties (per llama.h recommendation) so repetition penalties
    // stay fast on mobile CPUs, then finish with greedy selection for deterministic OCR.
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
    auto make_penalties = [&](auto fn) -> llama_sampler * {
        using Fn = decltype(fn);
        if constexpr (std::is_invocable_v<Fn, int32_t, int32_t, float, float, float>) {
            return fn(llama_vocab_n_tokens(vocab), /*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        } else {
            return fn(/*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        }
    };
    llama_sampler_chain_add(sampler.get(), make_penalties(&llama_sampler_init_penalties));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(g_runtime.ctx));
    const int32_t remaining_ctx = std::max<int32_t>(1, n_ctx - n_past - 1);
    const int32_t token_budget = (max_tokens > 0) ? std::min<int32_t>(max_tokens, remaining_ctx) : remaining_ctx;
    std::string output;
    output.reserve(static_cast<size_t>(std::min<int32_t>(token_budget, 8192)) * 4);

    // Detects and trims degenerate 3x consecutive block repetition loops (e.g. same 2-3 lines
    // repeating endlessly on small quantized VLMs) and terminates decoding early.
    auto trim_repeating_tail_if_looping = [](std::string & text) -> bool {
        const size_t n = text.size();
        if (n < 48) return false;
        const size_t max_period = std::min<size_t>(400, n / 3);
        for (size_t period = 16; period <= max_period; ++period) {
            const size_t base = n - 3 * period;
            if (std::memcmp(text.data() + base, text.data() + base + period, period) == 0 &&
                std::memcmp(text.data() + base, text.data() + base + 2 * period, period) == 0) {
                size_t cut = base + period;
                while (cut > 0 && (static_cast<uint8_t>(text[cut]) & 0xC0) == 0x80) {
                    --cut;
                }
                text.resize(cut);
                return true;
            }
        }
        return false;
    };

    std::vector<char> piece_buf(256);
    for (int32_t i = 0; i < token_budget && n_past < n_ctx - 1; ++i) {
        // llama_sampler_sample() already calls llama_sampler_accept() internally;
        // accepting a second time advances grammar/penalty state twice per token.
        llama_token token = llama_sampler_sample(sampler.get(), g_runtime.ctx, -1);

        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        int32_t piece_len = llama_token_to_piece(
            vocab,
            token,
            piece_buf.data(),
            static_cast<int32_t>(piece_buf.size()),
            /*lstrip=*/0,
            /*special=*/false
        );
        if (piece_len < 0) {
            piece_buf.resize(static_cast<size_t>(-piece_len) + 1);
            piece_len = llama_token_to_piece(
                vocab,
                token,
                piece_buf.data(),
                static_cast<int32_t>(piece_buf.size()),
                /*lstrip=*/0,
                /*special=*/false
            );
        }
        if (piece_len > 0) {
            output.append(piece_buf.data(), static_cast<size_t>(piece_len));
            if ((i & 7) == 7 && trim_repeating_tail_if_looping(output)) {
                __android_log_print(
                    ANDROID_LOG_WARN,
                    kLogTag,
                    "Stopped Deep Read decoding early after detecting a 3x repetition loop at token %d.",
                    i
                );
                break;
            }
        }

        llama_batch batch = llama_batch_get_one(&token, 1);
        const int decode_rc = llama_decode(g_runtime.ctx, batch);
        if (decode_rc != 0) {
            __android_log_print(
                ANDROID_LOG_ERROR,
                kLogTag,
                "llama_decode failed during Deep Read token generation (rc=%d, token=%d).",
                decode_rc,
                i
            );
            if (output.empty()) {
                throw std::runtime_error("llama_decode failed during Deep Read token generation.");
            }
            break;
        }
        ++n_past;
    }

    trim_repeating_tail_if_looping(output);
    return output;
}

std::string apply_text_chat_template(const llama_model * model, const std::string & user_prompt) {
    const char * tmpl = llama_model_chat_template(model, nullptr);
    if (tmpl != nullptr && tmpl[0] != '\0') {
        llama_chat_message msg{};
        msg.role = "user";
        msg.content = user_prompt.c_str();

        std::vector<char> buf(user_prompt.size() + 512, '\0');
        int32_t res = llama_chat_apply_template(
            tmpl,
            &msg,
            1,
            /*add_ass=*/true,
            buf.data(),
            static_cast<int32_t>(buf.size())
        );
        if (res >= static_cast<int32_t>(buf.size())) {
            buf.resize(static_cast<size_t>(res) + 1, '\0');
            res = llama_chat_apply_template(
                tmpl,
                &msg,
                1,
                /*add_ass=*/true,
                buf.data(),
                static_cast<int32_t>(buf.size())
            );
        }
        if (res > 0 && static_cast<size_t>(res) < buf.size()) {
            return append_no_think_suffix_if_needed(tmpl, std::string(buf.data(), static_cast<size_t>(res)));
        }
        if (std::strstr(tmpl, "[gMASK]<sop>") != nullptr) {
            return "[gMASK]<sop><|user|>\n" + user_prompt + "<|assistant|>\n";
        }
        if (std::strstr(tmpl, "<|begin_of_sentence|>") != nullptr) {
            return "<|begin_of_sentence|>User: " + user_prompt + "\nAssistant:\n";
        }
        return append_no_think_suffix_if_needed(
            tmpl,
            "<|im_start|>user\n" + user_prompt + "<|im_end|>\n<|im_start|>assistant\n"
        );
    }
    return "User: " + user_prompt + "\nAssistant:\n";
}

std::string run_text_inference_locked(
    const std::string & prompt,
    const std::string & grammar,
    int32_t max_tokens
) {
    const llama_vocab * vocab = llama_model_get_vocab(g_runtime.model);
    const std::string formatted = apply_text_chat_template(g_runtime.model, prompt);
    const bool add_bos = should_add_special(g_runtime.model, formatted);

    const int32_t n_prompt = -llama_tokenize(
        vocab,
        formatted.c_str(),
        static_cast<int32_t>(formatted.size()),
        nullptr,
        0,
        add_bos,
        /*parse_special=*/true
    );
    if (n_prompt <= 0) {
        throw std::runtime_error("Failed to tokenize AI OCR prompt.");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(
            vocab,
            formatted.c_str(),
            static_cast<int32_t>(formatted.size()),
            tokens.data(),
            n_prompt,
            add_bos,
            /*parse_special=*/true
        ) < 0) {
        throw std::runtime_error("AI OCR prompt tokenization failed.");
    }

    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(g_runtime.ctx));
    if (n_prompt >= n_ctx - 64) {
        throw std::runtime_error("OCR text exceeds model context window.");
    }

    llama_memory_clear(llama_get_memory(g_runtime.ctx), true);
    for (int32_t i = 0; i < n_prompt; i += kBatchSize) {
        const int32_t chunk = std::min<int32_t>(kBatchSize, n_prompt - i);
        llama_batch batch = llama_batch_get_one(tokens.data() + i, chunk);
        if (llama_decode(g_runtime.ctx, batch) != 0) {
            throw std::runtime_error("llama_decode failed during AI OCR prompt prefill.");
        }
    }

    llama_pos n_past = n_prompt;
    const auto sparams = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, LlamaSamplerDeleter> sampler(llama_sampler_chain_init(sparams));
    if (!sampler) {
        throw std::runtime_error("Failed to create llama sampler chain for AI OCR.");
    }
    // Apply grammar BEFORE top_k/penalties so valid tokens are never pruned
    // before grammar masking (otherwise greedy() can pick a -inf invalid token).
    if (!grammar.empty()) {
        llama_sampler * g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (g == nullptr) {
            throw std::runtime_error("Failed to compile GBNF grammar for AI OCR.");
        }
        llama_sampler_chain_add(sampler.get(), g);
    }
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
    auto make_penalties = [&](auto fn) -> llama_sampler * {
        using Fn = decltype(fn);
        if constexpr (std::is_invocable_v<Fn, int32_t, int32_t, float, float, float>) {
            return fn(llama_vocab_n_tokens(vocab), /*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        } else {
            return fn(/*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        }
    };
    llama_sampler_chain_add(sampler.get(), make_penalties(&llama_sampler_init_penalties));
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    const int32_t remaining_ctx = std::max<int32_t>(1, n_ctx - n_past - 1);
    const int32_t token_budget = (max_tokens > 0) ? std::min<int32_t>(max_tokens, remaining_ctx) : remaining_ctx;
    std::string output;
    output.reserve(static_cast<size_t>(std::min<int32_t>(token_budget, 8192)) * 4);

    auto trim_repeating_tail_if_looping = [](std::string & text) -> bool {
        const size_t n = text.size();
        if (n < 48) return false;
        const size_t max_period = std::min<size_t>(400, n / 3);
        for (size_t period = 16; period <= max_period; ++period) {
            const size_t base = n - 3 * period;
            if (std::memcmp(text.data() + base, text.data() + base + period, period) == 0 &&
                std::memcmp(text.data() + base, text.data() + base + 2 * period, period) == 0) {
                size_t cut = base + period;
                while (cut > 0 && (static_cast<uint8_t>(text[cut]) & 0xC0) == 0x80) {
                    --cut;
                }
                text.resize(cut);
                return true;
            }
        }
        return false;
    };

    std::vector<char> piece_buf(256);
    for (int32_t i = 0; i < token_budget && n_past < n_ctx - 1; ++i) {
        // llama_sampler_sample() already calls llama_sampler_accept() internally;
        // accepting a second time advances grammar/penalty state twice per token.
        llama_token token = llama_sampler_sample(sampler.get(), g_runtime.ctx, -1);

        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        int32_t piece_len = llama_token_to_piece(
            vocab,
            token,
            piece_buf.data(),
            static_cast<int32_t>(piece_buf.size()),
            /*lstrip=*/0,
            /*special=*/false
        );
        if (piece_len < 0) {
            piece_buf.resize(static_cast<size_t>(-piece_len) + 1);
            piece_len = llama_token_to_piece(
                vocab,
                token,
                piece_buf.data(),
                static_cast<int32_t>(piece_buf.size()),
                /*lstrip=*/0,
                /*special=*/false
            );
        }
        if (piece_len > 0) {
            output.append(piece_buf.data(), static_cast<size_t>(piece_len));
            if ((i & 7) == 7 && trim_repeating_tail_if_looping(output)) {
                __android_log_print(
                    ANDROID_LOG_WARN,
                    kLogTag,
                    "Stopped AI OCR decoding early after detecting a 3x repetition loop at token %d.",
                    i
                );
                break;
            }
        }

        llama_batch batch = llama_batch_get_one(&token, 1);
        const int decode_rc = llama_decode(g_runtime.ctx, batch);
        if (decode_rc != 0) {
            __android_log_print(
                ANDROID_LOG_ERROR,
                kLogTag,
                "llama_decode failed during AI OCR token generation (rc=%d, token=%d).",
                decode_rc,
                i
            );
            if (output.empty()) {
                throw std::runtime_error("llama_decode failed during AI OCR token generation.");
            }
            break;
        }
        ++n_past;
    }

    trim_repeating_tail_if_looping(output);
    return output;
}


bool trim_repeating_tail_if_looping(std::string & text) {
    const size_t n = text.size();
    if (n < 48) return false;
    const size_t max_period = std::min<size_t>(400, n / 3);
    for (size_t period = 16; period <= max_period; ++period) {
        const size_t base = n - 3 * period;
        if (std::memcmp(text.data() + base, text.data() + base + period, period) == 0 &&
            std::memcmp(text.data() + base, text.data() + base + 2 * period, period) == 0) {
            size_t cut = base + period;
            while (cut > 0 && (static_cast<uint8_t>(text[cut]) & 0xC0) == 0x80) {
                --cut;
            }
            text.resize(cut);
            return true;
        }
    }
    return false;
}

constexpr std::array<const char *, 5> kDefaultStopMarkers = {
    "\nUser:",
    "\nHuman:",
    "<|im_end|>",
    "<|eot_id|>",
    "<|endoftext|>"
};

constexpr size_t kMaxStopMarkerLen = 13; // length of "<|endoftext|>"

struct CachedTextSession {
    std::mutex mutex;
    std::string model_path;
    int32_t threads = 4;
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    int32_t n_ctx = 0;
    std::vector<llama_token> cached_tokens;

    void release_locked() noexcept {
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
        model_path.clear();
        n_ctx = 0;
        cached_tokens.clear();
    }

    void ensure_loaded_locked(const std::string & new_model_path, int32_t new_threads, bool & backend_initialized) {
        if (!backend_initialized) {
            llama_log_set(android_llama_log_callback, nullptr);
            mtmd_helper_log_set(android_llama_log_callback, nullptr);
            llama_backend_init();
            backend_initialized = true;
        }

        const int32_t clamped_threads = std::clamp(new_threads, 1, 8);
        if (model != nullptr && ctx != nullptr &&
            model_path == new_model_path &&
            threads == clamped_threads) {
            return;
        }

        release_locked();

        __android_log_print(
            ANDROID_LOG_INFO,
            kLogTag,
            "Loading cached text session: model=%s threads=%d",
            new_model_path.c_str(),
            clamped_threads
        );

        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = 0;
        model = llama_model_load_from_file(new_model_path.c_str(), mparams);
        if (model == nullptr) {
            throw std::runtime_error("Failed to load GGUF language model from " + new_model_path);
        }

        const int32_t train_ctx = llama_model_n_ctx_train(model);
        int32_t target_ctx = (train_ctx > 0)
            ? std::min<int32_t>(train_ctx, kMaxMobileCtx)
            : kMaxMobileCtx;

        llama_context_params cparams = llama_context_default_params();
        cparams.n_batch = kBatchSize;
        cparams.n_ubatch = kBatchSize;
        cparams.n_threads = clamped_threads;
        cparams.n_threads_batch = clamped_threads;
        cparams.flash_attn_type = LLAMA_FLASH_ATTN_TYPE_AUTO;

        while (ctx == nullptr) {
            cparams.n_ctx = static_cast<uint32_t>(target_ctx);
            cparams.type_k = GGML_TYPE_Q8_0;
            cparams.type_v = GGML_TYPE_Q8_0;
            ctx = llama_init_from_model(model, cparams);
            if (ctx == nullptr) {
                cparams.type_k = GGML_TYPE_F16;
                cparams.type_v = GGML_TYPE_F16;
                ctx = llama_init_from_model(model, cparams);
            }
            if (ctx != nullptr || target_ctx <= 2048) {
                break;
            }
            target_ctx /= 2;
        }
        if (ctx == nullptr) {
            release_locked();
            throw std::runtime_error("Failed to initialize llama_context for cached text session.");
        }

        model_path = new_model_path;
        threads = clamped_threads;
        n_ctx = static_cast<int32_t>(llama_n_ctx(ctx));
        cached_tokens.clear();
    }
};

CachedTextSession g_text_session;

size_t complete_utf8_prefix_len(const std::string & s) {
    const size_t n = s.size();
    if (n == 0) return 0;

    size_t back = 0;
    while (back < n && back < 4) {
        const uint8_t b = static_cast<uint8_t>(s[n - 1 - back]);
        if ((b & 0xC0) != 0x80) {
            const size_t lead_pos = n - 1 - back;
            size_t expected = 1;
            if ((b & 0xE0) == 0xC0) expected = 2;
            else if ((b & 0xF0) == 0xE0) expected = 3;
            else if ((b & 0xF8) == 0xF0) expected = 4;
            else if (b >= 0x80) return n;

            const size_t available = n - lead_pos;
            return (available < expected) ? lead_pos : n;
        }
        ++back;
    }
    return n;
}

bool emit_callback_chunk(JNIEnv * env, jobject callback, jmethodID on_token_method, const std::string & chunk) {
    if (chunk.empty()) return true;
    jstring jpiece = utf8_to_jstring(env, chunk);
    if (jpiece == nullptr || env->ExceptionCheck()) {
        if (jpiece != nullptr) env->DeleteLocalRef(jpiece);
        return false;
    }
    const jboolean keep_going = env->CallBooleanMethod(callback, on_token_method, jpiece);
    env->DeleteLocalRef(jpiece);
    if (env->ExceptionCheck()) {
        return false;
    }
    return keep_going == JNI_TRUE;
}

size_t longest_common_token_prefix(
    const std::vector<llama_token> & a,
    const std::vector<llama_token> & b
) {
    const size_t limit = std::min(a.size(), b.size());
    size_t i = 0;
    while (i < limit && a[i] == b[i]) {
        ++i;
    }
    return i;
}

size_t find_earliest_stop_marker(const std::string & text) {
    size_t earliest = std::string::npos;
    for (const char * marker : kDefaultStopMarkers) {
        const size_t pos = text.find(marker);
        if (pos != std::string::npos && (earliest == std::string::npos || pos < earliest)) {
            earliest = pos;
        }
    }
    return earliest;
}

std::string run_text_stream_locked(
    CachedTextSession & session,
    const std::string & prompt,
    const std::string & grammar,
    int32_t max_tokens,
    float temperature,
    JNIEnv * env,
    jobject callback,
    jmethodID on_token_method
) {
    const llama_vocab * vocab = llama_model_get_vocab(session.model);
    const std::string formatted = apply_text_chat_template(session.model, prompt);
    const bool add_bos = should_add_special(session.model, formatted);

    const int32_t n_prompt = -llama_tokenize(
        vocab,
        formatted.c_str(),
        static_cast<int32_t>(formatted.size()),
        nullptr,
        0,
        add_bos,
        /*parse_special=*/true
    );
    if (n_prompt <= 0) {
        throw std::runtime_error("Failed to tokenize prompt.");
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(
            vocab,
            formatted.c_str(),
            static_cast<int32_t>(formatted.size()),
            prompt_tokens.data(),
            n_prompt,
            add_bos,
            /*parse_special=*/true
        ) < 0) {
        throw std::runtime_error("Prompt tokenization failed.");
    }

    const int32_t n_ctx = session.n_ctx > 0 ? session.n_ctx : static_cast<int32_t>(llama_n_ctx(session.ctx));
    if (n_prompt >= n_ctx - 64) {
        throw std::runtime_error("Prompt exceeds model context window (" + std::to_string(n_ctx) + " tokens).");
    }

    size_t common_prefix = longest_common_token_prefix(session.cached_tokens, prompt_tokens);
    if (common_prefix == prompt_tokens.size() && common_prefix > 0) {
        --common_prefix;
    }

    llama_memory_t mem = llama_get_memory(session.ctx);
    if (common_prefix == 0) {
        llama_memory_clear(mem, true);
    } else if (common_prefix < session.cached_tokens.size()) {
        const bool removed = llama_memory_seq_rm(mem, /*seq_id=*/0, static_cast<llama_pos>(common_prefix), /*p1=*/-1);
        if (!removed) {
            __android_log_print(
                ANDROID_LOG_WARN,
                kLogTag,
                "llama_memory_seq_rm returned false at pos=%zu; clearing full KV cache.",
                common_prefix
            );
            llama_memory_clear(mem, true);
            common_prefix = 0;
        }
    }

    for (size_t i = common_prefix; i < prompt_tokens.size(); i += static_cast<size_t>(kBatchSize)) {
        const int32_t chunk = static_cast<int32_t>(
            std::min<size_t>(static_cast<size_t>(kBatchSize), prompt_tokens.size() - i)
        );
        llama_batch batch = llama_batch_get_one(prompt_tokens.data() + i, chunk);
        if (llama_decode(session.ctx, batch) != 0) {
            session.cached_tokens.clear();
            throw std::runtime_error("llama_decode failed during prompt prefill.");
        }
    }
    session.cached_tokens = prompt_tokens;

    llama_pos n_past = static_cast<llama_pos>(prompt_tokens.size());
    const auto sparams = llama_sampler_chain_default_params();
    std::unique_ptr<llama_sampler, LlamaSamplerDeleter> sampler(llama_sampler_chain_init(sparams));
    if (!sampler) {
        throw std::runtime_error("Failed to create llama sampler chain.");
    }
    if (!grammar.empty()) {
        llama_sampler * g = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (g == nullptr) {
            throw std::runtime_error("Failed to compile GBNF grammar.");
        }
        llama_sampler_chain_add(sampler.get(), g);
    }
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
    auto make_penalties = [&](auto fn) -> llama_sampler * {
        using Fn = decltype(fn);
        if constexpr (std::is_invocable_v<Fn, int32_t, int32_t, float, float, float>) {
            return fn(llama_vocab_n_tokens(vocab), /*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        } else {
            return fn(/*penalty_last_n=*/128, /*penalty_repeat=*/1.15f, /*penalty_freq=*/0.05f, /*penalty_present=*/0.0f);
        }
    };
    llama_sampler_chain_add(sampler.get(), make_penalties(&llama_sampler_init_penalties));
    if (temperature > 0.01f) {
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(std::clamp(temperature, 0.01f, 2.0f)));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    } else {
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());
    }

    const int32_t remaining_ctx = std::max<int32_t>(1, n_ctx - n_past - 1);
    const int32_t token_budget = (max_tokens > 0) ? std::min<int32_t>(max_tokens, remaining_ctx) : remaining_ctx;

    std::string full_output;
    std::string pending_utf8;
    full_output.reserve(static_cast<size_t>(std::min<int32_t>(token_budget, 8192)) * 4);

    std::vector<char> piece_buf(256);
    bool cancelled = false;
    bool hit_stop = false;

    for (int32_t i = 0; i < token_budget && n_past < n_ctx - 1; ++i) {
        llama_token token = llama_sampler_sample(sampler.get(), session.ctx, -1);

        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        int32_t piece_len = llama_token_to_piece(
            vocab,
            token,
            piece_buf.data(),
            static_cast<int32_t>(piece_buf.size()),
            /*lstrip=*/0,
            /*special=*/false
        );
        if (piece_len < 0) {
            piece_buf.resize(static_cast<size_t>(-piece_len) + 1);
            piece_len = llama_token_to_piece(
                vocab,
                token,
                piece_buf.data(),
                static_cast<int32_t>(piece_buf.size()),
                /*lstrip=*/0,
                /*special=*/false
            );
        }

        if (piece_len > 0) {
            pending_utf8.append(piece_buf.data(), static_cast<size_t>(piece_len));

            const size_t stop_pos = find_earliest_stop_marker(pending_utf8);
            if (stop_pos != std::string::npos) {
                if (stop_pos > 0) {
                    const std::string before_stop = pending_utf8.substr(0, stop_pos);
                    full_output.append(before_stop);
                    if (callback != nullptr && on_token_method != nullptr) {
                        if (!emit_callback_chunk(env, callback, on_token_method, before_stop)) {
                            cancelled = true;
                        }
                    }
                }
                pending_utf8.clear();
                hit_stop = true;
                break;
            }

            const size_t safe_holdback = (kMaxStopMarkerLen > 1) ? (kMaxStopMarkerLen - 1) : 0;
            if (pending_utf8.size() > safe_holdback) {
                std::string candidate = pending_utf8.substr(0, pending_utf8.size() - safe_holdback);
                const size_t emit_len = complete_utf8_prefix_len(candidate);
                if (emit_len > 0) {
                    const std::string emit_chunk = pending_utf8.substr(0, emit_len);
                    pending_utf8.erase(0, emit_len);
                    full_output.append(emit_chunk);
                    if (callback != nullptr && on_token_method != nullptr) {
                        if (!emit_callback_chunk(env, callback, on_token_method, emit_chunk)) {
                            cancelled = true;
                        }
                    }
                }
            }
        }

        if (cancelled) {
            break;
        }

        llama_batch batch = llama_batch_get_one(&token, 1);
        const int decode_rc = llama_decode(session.ctx, batch);
        if (decode_rc != 0) {
            session.cached_tokens.clear();
            if (full_output.empty()) {
                throw std::runtime_error("llama_decode failed during streaming generation.");
            }
            break;
        }
        session.cached_tokens.push_back(token);
        ++n_past;
    }

    if (!hit_stop && !cancelled && !pending_utf8.empty()) {
        const size_t stop_pos = find_earliest_stop_marker(pending_utf8);
        const std::string tail = (stop_pos != std::string::npos)
            ? pending_utf8.substr(0, stop_pos)
            : pending_utf8;
        if (!tail.empty()) {
            full_output.append(tail);
            if (callback != nullptr && on_token_method != nullptr) {
                emit_callback_chunk(env, callback, on_token_method, tail);
            }
        }
    }

    trim_repeating_tail_if_looping(full_output);
    return full_output;
}

}  // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_amresalehin_emregallery_intelligence_ocr_vlm_LlamaCppBridge_nativeExtractDocumentRgb(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring jModelPath,
    jstring jMmprojPath,
    jbyteArray jRgbBytes,
    jint width,
    jint height,
    jstring jPrompt,
    jint maxTokens,
    jint threads
) {
    try {
        const std::string model_path = jstring_to_utf8(env, jModelPath);
        const std::string mmproj_path = jstring_to_utf8(env, jMmprojPath);
        const std::string prompt = jstring_to_utf8(env, jPrompt);

        if (model_path.empty() || mmproj_path.empty()) {
            throw std::runtime_error("Model path and mmproj path must be non-empty.");
        }
        if (jRgbBytes == nullptr || width <= 0 || height <= 0) {
            throw std::runtime_error("Invalid RGB image buffer or dimensions.");
        }

        const jsize byte_len = env->GetArrayLength(jRgbBytes);
        const int64_t expected_len = static_cast<int64_t>(width) * static_cast<int64_t>(height) * 3;
        if (static_cast<int64_t>(byte_len) != expected_len) {
            throw std::runtime_error("RGB byte array length does not match width * height * 3.");
        }

        std::vector<uint8_t> rgb_copy(static_cast<size_t>(byte_len));
        env->GetByteArrayRegion(
            jRgbBytes,
            0,
            byte_len,
            reinterpret_cast<jbyte *>(rgb_copy.data())
        );
        if (env->ExceptionCheck()) {
            return nullptr;
        }

        std::scoped_lock lock(g_runtime.mutex, g_text_session.mutex);
        if (g_text_session.model != nullptr) {
            g_text_session.release_locked();
        }
        g_runtime.ensure_loaded_locked(model_path, mmproj_path, threads);
        const std::string text = run_inference_locked(
            rgb_copy.data(),
            width,
            height,
            prompt,
            maxTokens
        );
        return utf8_to_jstring(env, text);
    } catch (const std::exception & ex) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Deep Read native error: %s", ex.what());
        throw_illegal_state(env, ex.what());
        return nullptr;
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Deep Read native unknown error");
        throw_illegal_state(env, "Unexpected native error during Deep Read inference.");
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_amresalehin_emregallery_intelligence_ocr_vlm_LlamaCppBridge_nativeGenerateText(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring jModelPath,
    jstring jPrompt,
    jstring jGrammar,
    jint maxTokens,
    jint threads
) {
    try {
        const std::string model_path = jstring_to_utf8(env, jModelPath);
        const std::string prompt = jstring_to_utf8(env, jPrompt);
        const std::string grammar = jstring_to_utf8(env, jGrammar);

        if (model_path.empty()) {
            throw std::runtime_error("Model path must be non-empty.");
        }

        std::scoped_lock lock(g_runtime.mutex, g_text_session.mutex);
        if (g_text_session.model != nullptr) {
            g_text_session.release_locked();
        }
        g_runtime.ensure_text_loaded_locked(model_path, threads);
        const std::string text = run_text_inference_locked(prompt, grammar, maxTokens);
        return utf8_to_jstring(env, text);
    } catch (const std::exception & ex) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "AI OCR native error: %s", ex.what());
        throw_illegal_state(env, ex.what());
        return nullptr;
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "AI OCR native unknown error");
        throw_illegal_state(env, "Unexpected native error during AI OCR inference.");
        return nullptr;
    }
}

JNIEXPORT jstring JNICALL
Java_com_amresalehin_emregallery_intelligence_ocr_vlm_LlamaCppBridge_nativeGenerateTextStream(
    JNIEnv * env,
    jclass /*clazz*/,
    jstring jModelPath,
    jstring jPrompt,
    jstring jGrammar,
    jint maxTokens,
    jint threads,
    jfloat temperature,
    jobject callback
) {
    try {
        const std::string model_path = jstring_to_utf8(env, jModelPath);
        const std::string prompt = jstring_to_utf8(env, jPrompt);
        const std::string grammar = jstring_to_utf8(env, jGrammar);

        if (model_path.empty()) {
            throw std::runtime_error("Model path must be non-empty.");
        }

        jmethodID on_token_method = nullptr;
        if (callback != nullptr) {
            jclass cb_class = env->GetObjectClass(callback);
            if (cb_class == nullptr) {
                throw std::runtime_error("Failed to resolve LlamaTokenCallback class.");
            }
            on_token_method = env->GetMethodID(cb_class, "onToken", "(Ljava/lang/String;)Z");
            env->DeleteLocalRef(cb_class);
            if (on_token_method == nullptr) {
                throw std::runtime_error("LlamaTokenCallback.onToken(String): Boolean method not found.");
            }
        }

        std::scoped_lock lock(g_runtime.mutex, g_text_session.mutex);
        if (g_runtime.model != nullptr) {
            g_runtime.release_locked();
        }
        g_text_session.ensure_loaded_locked(model_path, threads, g_runtime.backend_initialized);
        const std::string text = run_text_stream_locked(
            g_text_session,
            prompt,
            grammar,
            maxTokens,
            temperature,
            env,
            callback,
            on_token_method
        );
        return utf8_to_jstring(env, text);
    } catch (const std::exception & ex) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Streaming text native error: %s", ex.what());
        throw_illegal_state(env, ex.what());
        return nullptr;
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Streaming text native unknown error");
        throw_illegal_state(env, "Unexpected native error during streaming text inference.");
        return nullptr;
    }
}

JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_intelligence_ocr_vlm_LlamaCppBridge_nativeRelease(
    JNIEnv * /*env*/,
    jclass /*clazz*/
) {
    std::scoped_lock lock(g_runtime.mutex, g_text_session.mutex);
    g_text_session.release_locked();
    g_runtime.release_locked();
}

}  // extern "C"
