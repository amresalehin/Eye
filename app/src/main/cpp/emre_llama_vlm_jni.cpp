#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cstdint>
#include <cstring>
#include <exception>
#include <string>
#include <vector>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

#define LOG_TAG "EmreLlamaVlm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::atomic<bool> g_backend_initialized{false};

struct EmreVlmSession {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    mtmd_context * mtmd = nullptr;
    int32_t n_batch = 512;
    int32_t n_threads = 4;
    std::atomic<bool> cancel_requested{false};

    ~EmreVlmSession() {
        if (mtmd != nullptr) {
            mtmd_free(mtmd);
            mtmd = nullptr;
        }
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

void ensure_backend_initialized() {
    bool expected = false;
    if (g_backend_initialized.compare_exchange_strong(expected, true)) {
        llama_backend_init();
    }
}

std::string token_to_piece(const llama_vocab * vocab, llama_token token) {
    char buf[256];
    int32_t n = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
    if (n < 0) {
        std::vector<char> big(static_cast<size_t>(-n));
        int32_t n2 = llama_token_to_piece(vocab, token, big.data(), static_cast<int32_t>(big.size()), 0, true);
        if (n2 > 0) {
            return std::string(big.data(), static_cast<size_t>(n2));
        }
        return {};
    }
    if (n == 0) return {};
    return std::string(buf, static_cast<size_t>(n));
}


// JNI GetStringUTFChars returns *modified* UTF-8 (supplementary characters such as
// emoji become two 3-byte surrogate sequences), which is invalid for llama tokenizers.
// Convert the UTF-16 payload ourselves into standard UTF-8.
std::string jstring_to_utf8(JNIEnv * env, jstring jstr) {
    std::string out;
    if (jstr == nullptr) return out;
    const jsize len = env->GetStringLength(jstr);
    const jchar * chars = env->GetStringChars(jstr, nullptr);
    if (chars == nullptr) return out;
    out.reserve(static_cast<size_t>(len) * 3);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < len && chars[i + 1] >= 0xDC00 && chars[i + 1] <= 0xDFFF) {
            cp = 0x10000 + ((cp - 0xD800) << 10) + (static_cast<uint32_t>(chars[i + 1]) - 0xDC00);
            ++i;
        } else if (cp >= 0xD800 && cp <= 0xDFFF) {
            cp = 0xFFFD; // lone surrogate
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    env->ReleaseStringChars(jstr, chars);
    return out;
}

// Polled by ggml between graph nodes so Cancel / timeouts stop prefill immediately.
bool abort_requested(void * data) {
    auto * session = static_cast<EmreVlmSession *>(data);
    return session != nullptr && session->cancel_requested.load(std::memory_order_relaxed);
}

bool strip_suffix(std::string & text, const char * suffix) {
    const size_t n = std::strlen(suffix);
    if (text.size() >= n && text.compare(text.size() - n, n, suffix) == 0) {
        text.erase(text.size() - n);
        return true;
    }
    return false;
}

struct BitmapGuard {
    mtmd_bitmap * p = nullptr;
    ~BitmapGuard() { if (p != nullptr) mtmd_bitmap_free(p); }
};
struct ChunksGuard {
    mtmd_input_chunks * p = nullptr;
    ~ChunksGuard() { if (p != nullptr) mtmd_input_chunks_free(p); }
};
struct SamplerGuard {
    llama_sampler * p = nullptr;
    ~SamplerGuard() { if (p != nullptr) llama_sampler_free(p); }
};
struct BatchGuard {
    llama_batch b{};
    bool valid = false;
    ~BatchGuard() { if (valid) llama_batch_free(b); }
};

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_amresalehin_emregallery_ai_LocalLlamaVlmEngine_nativeInit(
    JNIEnv * env,
    jclass /* clazz */,
    jstring jModelPath,
    jstring jMmprojPath,
    jint nCtx,
    jint nThreads
) {
    if (jModelPath == nullptr || jMmprojPath == nullptr) {
        return 0;
    }

    // Never let a C++ exception unwind into the JVM (that aborts the whole app process).
    EmreVlmSession * session = nullptr;
    try {
        ensure_backend_initialized();

        const std::string model_path = jstring_to_utf8(env, jModelPath);
        const std::string mmproj_path = jstring_to_utf8(env, jMmprojPath);
        if (model_path.empty() || mmproj_path.empty()) {
            return 0;
        }

        session = new EmreVlmSession();
        session->n_threads = nThreads > 0 ? nThreads : 4;
        session->n_batch = 512;

        llama_model_params mparams = llama_model_default_params();
        mparams.n_gpu_layers = 0;
        mparams.load_mode = LLAMA_LOAD_MODE_MMAP;

        session->model = llama_model_load_from_file(model_path.c_str(), mparams);
        if (session->model == nullptr) {
            LOGE("Failed to load GGUF model: %s", model_path.c_str());
            delete session;
            return 0;
        }

        llama_context_params cparams = llama_context_default_params();
        cparams.n_ctx = nCtx > 512 ? static_cast<uint32_t>(nCtx) : 2048u;
        cparams.n_batch = static_cast<uint32_t>(session->n_batch);
        cparams.n_ubatch = static_cast<uint32_t>(session->n_batch);
        cparams.n_threads = session->n_threads;
        cparams.n_threads_batch = session->n_threads;

        session->ctx = llama_init_from_model(session->model, cparams);
        if (session->ctx == nullptr) {
            LOGE("Failed to create llama_context");
            delete session;
            return 0;
        }
        llama_set_abort_callback(session->ctx, abort_requested, session);

        mtmd_context_params mtmd_params = mtmd_context_params_default();
        mtmd_params.use_gpu = false;
        mtmd_params.n_threads = session->n_threads;
        mtmd_params.print_timings = false;
        mtmd_params.warmup = false;
        mtmd_params.media_marker = mtmd_default_marker();
        // Bound dynamic-resolution image tokens to n_ubatch for safe non-causal attention and mobile speed
        mtmd_params.image_max_tokens = session->n_batch;

        session->mtmd = mtmd_init_from_file(mmproj_path.c_str(), session->model, mtmd_params);
        if (session->mtmd == nullptr) {
            LOGE("Failed to load mmproj vision encoder: %s", mmproj_path.c_str());
            delete session;
            return 0;
        }

        LOGI("Initialized local VLM session (ctx=%u, threads=%d)", cparams.n_ctx, session->n_threads);
        return reinterpret_cast<jlong>(session);
    } catch (const std::exception & e) {
        LOGE("nativeInit exception: %s", e.what());
    } catch (...) {
        LOGE("nativeInit unknown exception");
    }
    delete session;
    return 0;
}

JNIEXPORT jbyteArray JNICALL
Java_com_amresalehin_emregallery_ai_LocalLlamaVlmEngine_nativeGenerate(
    JNIEnv * env,
    jclass /* clazz */,
    jlong handle,
    jstring jFormattedPrompt,
    jbyteArray jRgbImageBytes,
    jint imageWidth,
    jint imageHeight,
    jint maxTokens,
    jfloat temperature,
    jboolean stopOnJsonComplete
) {
    auto * session = reinterpret_cast<EmreVlmSession *>(handle);
    if (session == nullptr || session->ctx == nullptr || session->model == nullptr || session->mtmd == nullptr) {
        return nullptr;
    }
    if (jFormattedPrompt == nullptr) {
        return nullptr;
    }

    session->cancel_requested.store(false, std::memory_order_relaxed);

    try {
        const std::string prompt_str = jstring_to_utf8(env, jFormattedPrompt);
        if (prompt_str.empty()) {
            return nullptr;
        }

        // Clear KV / recurrent state before each independent image or text inference
        llama_memory_clear(llama_get_memory(session->ctx), true);

        BitmapGuard bitmap;
        if (jRgbImageBytes != nullptr && imageWidth > 0 && imageHeight > 0) {
            const int64_t expected = static_cast<int64_t>(imageWidth) * static_cast<int64_t>(imageHeight) * 3;
            const jsize len = env->GetArrayLength(jRgbImageBytes);
            if (static_cast<int64_t>(len) < expected) {
                LOGE("RGB buffer too small: %d < %lld", static_cast<int>(len), static_cast<long long>(expected));
                return nullptr;
            }
            jbyte * raw = env->GetByteArrayElements(jRgbImageBytes, nullptr);
            if (raw == nullptr) {
                return nullptr;
            }
            bitmap.p = mtmd_bitmap_init(
                static_cast<uint32_t>(imageWidth),
                static_cast<uint32_t>(imageHeight),
                reinterpret_cast<const unsigned char *>(raw)
            );
            env->ReleaseByteArrayElements(jRgbImageBytes, raw, JNI_ABORT);
            if (bitmap.p == nullptr) {
                LOGE("mtmd_bitmap_init failed");
                return nullptr;
            }
        }

        mtmd_input_text input_text{};
        input_text.text = prompt_str.c_str();
        input_text.text_len = prompt_str.size();
        input_text.add_special = true;
        input_text.parse_special = true;

        ChunksGuard chunks;
        chunks.p = mtmd_input_chunks_init();
        const mtmd_bitmap * bitmaps_arr[1] = { bitmap.p };
        const size_t n_bitmaps = bitmap.p != nullptr ? 1u : 0u;

        const int32_t tok_rc = mtmd_tokenize(
            session->mtmd,
            chunks.p,
            &input_text,
            n_bitmaps > 0 ? bitmaps_arr : nullptr,
            n_bitmaps
        );
        if (tok_rc != 0) {
            LOGE("mtmd_tokenize failed with code %d", tok_rc);
            return nullptr;
        }

        const uint32_t n_ctx = llama_n_ctx(session->ctx);
        // KV cells consumed by the prompt (image tokens occupy cells even when M-RoPE
        // advances the position counter by less).
        int64_t kv_used = static_cast<int64_t>(mtmd_helper_get_n_tokens(chunks.p));
        if (kv_used + 1 >= static_cast<int64_t>(n_ctx)) {
            LOGE("Prompt (%lld tokens) does not fit the context window (%u)",
                 static_cast<long long>(kv_used), n_ctx);
            return nullptr;
        }

        // Evaluate chunk-by-chunk so cancellation is honoured between the (slow) image
        // encode and each text batch instead of only after the whole prefill.
        llama_pos n_past = 0;
        const size_t n_chunks = mtmd_input_chunks_size(chunks.p);
        for (size_t i = 0; i < n_chunks; ++i) {
            if (session->cancel_requested.load(std::memory_order_relaxed)) {
                return env->NewByteArray(0);
            }
            const bool last = (i + 1 == n_chunks);
            llama_pos next_past = n_past;
            const int32_t eval_rc = mtmd_helper_eval_chunk_single(
                session->mtmd,
                session->ctx,
                mtmd_input_chunks_get(chunks.p, i),
                n_past,
                0,
                session->n_batch,
                last,
                &next_past
            );
            if (eval_rc != 0) {
                if (session->cancel_requested.load(std::memory_order_relaxed)) {
                    return env->NewByteArray(0);
                }
                LOGE("mtmd_helper_eval_chunk_single failed with code %d (chunk %zu)", eval_rc, i);
                return nullptr;
            }
            n_past = next_past;
        }
        if (session->cancel_requested.load(std::memory_order_relaxed)) {
            return env->NewByteArray(0);
        }

        const llama_vocab * vocab = llama_model_get_vocab(session->model);
        const bool track_json = (stopOnJsonComplete == JNI_TRUE);

        SamplerGuard sampler;
        sampler.p = llama_sampler_chain_init(llama_sampler_chain_default_params());
        if (temperature <= 0.01f) {
            llama_sampler_chain_add(sampler.p, llama_sampler_init_greedy());
        } else {
            // Repetition penalties are applied first (standard ordering). They are skipped
            // for JSON output: structural tokens (quotes, commas, braces) legitimately repeat
            // and penalising them corrupts the JSON small models produce.
            if (!track_json) {
                llama_sampler_chain_add(
                    sampler.p,
                    llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.15f, 0.0f, 0.0f)
                );
            }
            llama_sampler_chain_add(sampler.p, llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler.p, llama_sampler_init_top_p(0.90f, 1));
            llama_sampler_chain_add(sampler.p, llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler.p, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        }

        BatchGuard decode_batch;
        decode_batch.b = llama_batch_init(1, 0, 1);
        decode_batch.valid = true;

        std::string output;
        output.reserve(1024);

        static const char * const kStopMarkers[] = {
            "<|im_end|>", "<end_of_utterance>", "<|endoftext|>", "<|eot_id|>"
        };

        const int32_t limit = maxTokens > 0 ? maxTokens : 512;
        bool json_started = false;
        bool json_in_string = false;
        bool json_escaped = false;
        int32_t json_brace_depth = 0;

        for (int32_t step = 0; step < limit; ++step) {
            if (session->cancel_requested.load(std::memory_order_relaxed)) {
                break;
            }
            if (kv_used + 1 >= static_cast<int64_t>(n_ctx)) {
                break;
            }
            llama_token next_tok = llama_sampler_sample(sampler.p, session->ctx, -1);
            llama_sampler_accept(sampler.p, next_tok);

            if (llama_vocab_is_eog(vocab, next_tok)) {
                break;
            }

            const std::string piece = token_to_piece(vocab, next_tok);
            output.append(piece);

            // Stop on ChatML / SmolVLM / Llama end markers if emitted as literal text
            bool hit_marker = false;
            for (const char * marker : kStopMarkers) {
                if (strip_suffix(output, marker)) {
                    hit_marker = true;
                    break;
                }
            }
            if (hit_marker) {
                break;
            }

            // Stop immediately once the top-level JSON object closes so small VLMs don't ramble
            if (track_json) {
                for (char ch : piece) {
                    if (!json_started) {
                        if (ch == '{') {
                            json_started = true;
                            json_brace_depth = 1;
                        }
                        continue;
                    }
                    if (json_in_string) {
                        if (json_escaped) {
                            json_escaped = false;
                        } else if (ch == '\\') {
                            json_escaped = true;
                        } else if (ch == '"') {
                            json_in_string = false;
                        }
                    } else if (ch == '"') {
                        json_in_string = true;
                    } else if (ch == '{') {
                        json_brace_depth++;
                    } else if (ch == '}') {
                        json_brace_depth--;
                        if (json_brace_depth <= 0) {
                            break;
                        }
                    }
                }
                if (json_started && json_brace_depth <= 0) {
                    break;
                }
            }

            // Explicit position tracking for M-RoPE (Qwen2.5-VL / Qwen3.5) and standard RoPE (SmolVLM)
            decode_batch.b.n_tokens = 1;
            decode_batch.b.token[0] = next_tok;
            decode_batch.b.pos[0] = n_past;
            decode_batch.b.n_seq_id[0] = 1;
            decode_batch.b.seq_id[0][0] = 0;
            decode_batch.b.logits[0] = 1;

            if (llama_decode(session->ctx, decode_batch.b) != 0) {
                if (!session->cancel_requested.load(std::memory_order_relaxed)) {
                    LOGE("llama_decode failed at step %d", step);
                }
                break;
            }
            n_past += 1;
            kv_used += 1;
        }

        // Return raw UTF-8 bytes so 4-byte emoji / truncated multi-byte tokens never crash JNI NewStringUTF
        jbyteArray result = env->NewByteArray(static_cast<jsize>(output.size()));
        if (result != nullptr && !output.empty()) {
            env->SetByteArrayRegion(
                result,
                0,
                static_cast<jsize>(output.size()),
                reinterpret_cast<const jbyte *>(output.data())
            );
        }
        return result;
    } catch (const std::exception & e) {
        LOGE("nativeGenerate exception: %s", e.what());
    } catch (...) {
        LOGE("nativeGenerate unknown exception");
    }
    return nullptr;
}

JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_ai_LocalLlamaVlmEngine_nativeCancel(
    JNIEnv * /* env */,
    jclass /* clazz */,
    jlong handle
) {
    auto * session = reinterpret_cast<EmreVlmSession *>(handle);
    if (session != nullptr) {
        session->cancel_requested.store(true, std::memory_order_relaxed);
    }
}

JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_ai_LocalLlamaVlmEngine_nativeFree(
    JNIEnv * /* env */,
    jclass /* clazz */,
    jlong handle
) {
    auto * session = reinterpret_cast<EmreVlmSession *>(handle);
    try {
        delete session;
    } catch (...) {
        LOGE("nativeFree exception");
    }
}

} // extern "C"
