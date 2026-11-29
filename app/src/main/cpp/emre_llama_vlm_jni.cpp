#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cstdint>
#include <cstring>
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

    ensure_backend_initialized();

    const char * model_path = env->GetStringUTFChars(jModelPath, nullptr);
    const char * mmproj_path = env->GetStringUTFChars(jMmprojPath, nullptr);
    if (model_path == nullptr || mmproj_path == nullptr) {
        if (model_path) env->ReleaseStringUTFChars(jModelPath, model_path);
        if (mmproj_path) env->ReleaseStringUTFChars(jMmprojPath, mmproj_path);
        return 0;
    }

    auto * session = new EmreVlmSession();
    session->n_threads = nThreads > 0 ? nThreads : 4;
    session->n_batch = 512;

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;

    session->model = llama_model_load_from_file(model_path, mparams);
    if (session->model == nullptr) {
        LOGE("Failed to load GGUF model: %s", model_path);
        env->ReleaseStringUTFChars(jModelPath, model_path);
        env->ReleaseStringUTFChars(jMmprojPath, mmproj_path);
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
        env->ReleaseStringUTFChars(jModelPath, model_path);
        env->ReleaseStringUTFChars(jMmprojPath, mmproj_path);
        delete session;
        return 0;
    }

    mtmd_context_params mtmd_params = mtmd_context_params_default();
    mtmd_params.use_gpu = false;
    mtmd_params.n_threads = session->n_threads;
    mtmd_params.print_timings = false;
    mtmd_params.warmup = false;
    mtmd_params.media_marker = mtmd_default_marker();
    // Bound dynamic-resolution image tokens to n_ubatch for safe non-causal attention and mobile speed
    mtmd_params.image_max_tokens = session->n_batch;

    session->mtmd = mtmd_init_from_file(mmproj_path, session->model, mtmd_params);
    if (session->mtmd == nullptr) {
        LOGE("Failed to load mmproj vision encoder: %s", mmproj_path);
        env->ReleaseStringUTFChars(jModelPath, model_path);
        env->ReleaseStringUTFChars(jMmprojPath, mmproj_path);
        delete session;
        return 0;
    }

    LOGI("Initialized local VLM session (ctx=%u, threads=%d)", cparams.n_ctx, session->n_threads);
    env->ReleaseStringUTFChars(jModelPath, model_path);
    env->ReleaseStringUTFChars(jMmprojPath, mmproj_path);
    return reinterpret_cast<jlong>(session);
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

    const char * prompt_cstr = env->GetStringUTFChars(jFormattedPrompt, nullptr);
    if (prompt_cstr == nullptr) {
        return nullptr;
    }
    std::string prompt_str(prompt_cstr);
    env->ReleaseStringUTFChars(jFormattedPrompt, prompt_cstr);

    // Clear KV / recurrent state before each independent image or text inference
    llama_memory_clear(llama_get_memory(session->ctx), true);

    mtmd_bitmap * bitmap = nullptr;
    if (jRgbImageBytes != nullptr && imageWidth > 0 && imageHeight > 0) {
        jsize len = env->GetArrayLength(jRgbImageBytes);
        jsize expected = imageWidth * imageHeight * 3;
        if (len >= expected) {
            jbyte * raw = env->GetByteArrayElements(jRgbImageBytes, nullptr);
            if (raw != nullptr) {
                bitmap = mtmd_bitmap_init(
                    static_cast<uint32_t>(imageWidth),
                    static_cast<uint32_t>(imageHeight),
                    reinterpret_cast<const unsigned char *>(raw)
                );
                env->ReleaseByteArrayElements(jRgbImageBytes, raw, JNI_ABORT);
            }
        }
    }

    mtmd_input_text input_text{};
    input_text.text = prompt_str.c_str();
    input_text.text_len = prompt_str.size();
    input_text.add_special = true;
    input_text.parse_special = true;

    mtmd_input_chunks * chunks = mtmd_input_chunks_init();
    const mtmd_bitmap * bitmaps_arr[1] = { bitmap };
    size_t n_bitmaps = bitmap != nullptr ? 1u : 0u;

    int32_t tok_rc = mtmd_tokenize(
        session->mtmd,
        chunks,
        &input_text,
        n_bitmaps > 0 ? bitmaps_arr : nullptr,
        n_bitmaps
    );
    if (bitmap != nullptr) {
        mtmd_bitmap_free(bitmap);
        bitmap = nullptr;
    }

    if (tok_rc != 0) {
        LOGE("mtmd_tokenize failed with code %d", tok_rc);
        mtmd_input_chunks_free(chunks);
        return nullptr;
    }

    if (session->cancel_requested.load(std::memory_order_relaxed)) {
        mtmd_input_chunks_free(chunks);
        return env->NewByteArray(0);
    }

    llama_pos n_past = 0;
    int32_t eval_rc = mtmd_helper_eval_chunks(
        session->mtmd,
        session->ctx,
        chunks,
        0,
        0,
        session->n_batch,
        true,
        &n_past
    );
    mtmd_input_chunks_free(chunks);

    if (eval_rc != 0) {
        LOGE("mtmd_helper_eval_chunks failed with code %d", eval_rc);
        return nullptr;
    }
    if (session->cancel_requested.load(std::memory_order_relaxed)) {
        return env->NewByteArray(0);
    }

    const llama_vocab * vocab = llama_model_get_vocab(session->model);

    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.90f, 1));
        llama_sampler_chain_add(sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(vocab), 64, 1.15f, 0.0f, 0.0f));
        llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    llama_batch decode_batch = llama_batch_init(1, 0, 1);

    std::string output;
    output.reserve(1024);

    const int32_t limit = maxTokens > 0 ? maxTokens : 512;
    const uint32_t n_ctx = llama_n_ctx(session->ctx);
    const bool track_json = (stopOnJsonComplete == JNI_TRUE);
    bool json_started = false;
    bool json_in_string = false;
    bool json_escaped = false;
    int32_t json_brace_depth = 0;

    for (int32_t step = 0; step < limit; ++step) {
        if (session->cancel_requested.load(std::memory_order_relaxed)) {
            break;
        }
        if (static_cast<uint32_t>(n_past + 1) >= n_ctx) {
            break;
        }
        llama_token next_tok = llama_sampler_sample(sampler, session->ctx, -1);
        llama_sampler_accept(sampler, next_tok);

        if (llama_vocab_is_eog(vocab, next_tok)) {
            break;
        }

        std::string piece = token_to_piece(vocab, next_tok);
        output.append(piece);

        // Stop early on ChatML / SmolVLM / Llama end markers if emitted as literal text
        if (output.size() >= 10 && output.rfind("<|im_end|>") == output.size() - 10) {
            output.erase(output.size() - 10);
            break;
        }
        if (output.size() >= 18 && output.rfind("<end_of_utterance>") == output.size() - 18) {
            output.erase(output.size() - 18);
            break;
        }
        if (output.size() >= 13 && output.rfind("<|endoftext|>") == output.size() - 13) {
            output.erase(output.size() - 13);
            break;
        }
        if (output.size() >= 10 && output.rfind("<|eot_id|>") == output.size() - 10) {
            output.erase(output.size() - 10);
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
                } else {
                    if (ch == '"') {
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
            }
            if (json_started && json_brace_depth <= 0) {
                break;
            }
        }

        // Explicit position tracking for M-RoPE (Qwen2.5-VL / Qwen3.5) and standard RoPE (SmolVLM)
        decode_batch.n_tokens = 1;
        decode_batch.token[0] = next_tok;
        decode_batch.pos[0] = n_past;
        decode_batch.n_seq_id[0] = 1;
        decode_batch.seq_id[0][0] = 0;
        decode_batch.logits[0] = 1;

        if (llama_decode(session->ctx, decode_batch) != 0) {
            LOGE("llama_decode failed at step %d", step);
            break;
        }
        n_past += 1;
    }

    llama_batch_free(decode_batch);
    llama_sampler_free(sampler);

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
    delete session;
}

} // extern "C"
