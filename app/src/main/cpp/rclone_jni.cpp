#include <jni.h>
#include <android/log.h>
#include <unistd.h>
#include <atomic>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>

#include "librclone.h"

#define LOG_TAG "EmreRclone"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_init_mutex;
std::atomic<bool> g_initialized{false};
std::atomic<bool> g_log_pipe_started{false};

std::mutex g_auth_url_mutex;
std::string g_captured_auth_url;

void extractAuthUrlFromLine(const std::string& line) {
    static const char* kPrefixes[] = {
        "http://127.0.0.1:",
        "http://localhost:",
        "http://[::1]:"
    };
    size_t pos = std::string::npos;
    for (const char* prefix : kPrefixes) {
        size_t found = line.find(prefix);
        if (found != std::string::npos && (pos == std::string::npos || found < pos)) {
            pos = found;
        }
    }
    if (pos == std::string::npos) {
        return;
    }
    size_t end = pos;
    while (end < line.size()) {
        unsigned char ch = static_cast<unsigned char>(line[end]);
        if (ch <= 0x20 || ch == '"' || ch == '\'' || ch == '<' || ch == '>' || ch == ')') {
            break;
        }
        ++end;
    }
    std::string candidate = line.substr(pos, end - pos);
    if (candidate.find("/auth") != std::string::npos) {
        std::lock_guard<std::mutex> lock(g_auth_url_mutex);
        g_captured_auth_url = candidate;
        LOGI("Captured local OAuth URL: %s", candidate.c_str());
    }
}

void startStdioCaptureOnce() {
    bool expected = false;
    if (!g_log_pipe_started.compare_exchange_strong(expected, true)) {
        return;
    }
    int pipeFds[2];
    if (pipe(pipeFds) != 0) {
        g_log_pipe_started.store(false, std::memory_order_release);
        LOGE("Failed to create stdio pipe for rclone OAuth URL capture");
        return;
    }
    dup2(pipeFds[1], STDOUT_FILENO);
    dup2(pipeFds[1], STDERR_FILENO);
    close(pipeFds[1]);

    int readFd = pipeFds[0];
    std::thread([readFd]() {
        char buf[1024];
        std::string pending;
        ssize_t n;
        while ((n = read(readFd, buf, sizeof(buf))) > 0) {
            pending.append(buf, static_cast<size_t>(n));
            size_t nl;
            while ((nl = pending.find('\n')) != std::string::npos) {
                std::string line = pending.substr(0, nl);
                pending.erase(0, nl + 1);
                if (!line.empty() && line.back() == '\r') {
                    line.pop_back();
                }
                if (!line.empty()) {
                    LOGI("%s", line.c_str());
                    extractAuthUrlFromLine(line);
                }
            }
            if (pending.size() > 8192) {
                extractAuthUrlFromLine(pending);
                pending.clear();
            }
        }
        close(readFd);
    }).detach();
}

void ensureRcloneInitialized() {
    if (!g_initialized.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lock(g_init_mutex);
        if (!g_initialized.load(std::memory_order_acquire)) {
            startStdioCaptureOnce();
            RcloneInitialize();
            g_initialized.store(true, std::memory_order_release);
            LOGI("librclone initialized in-process");
        }
    }
}

jbyteArray packRpcBytes(JNIEnv* env, int32_t status, const char* data, size_t len) {
    // Guard against integer overflow in jsize (32-bit signed int)
    constexpr size_t kMaxPayloadBytes = 256u * 1024u * 1024u;
    if (len > kMaxPayloadBytes) {
        const char* err = "{\"error\":\"Rclone RPC response exceeded 256 MB safety limit\"}";
        status = 500;
        data = err;
        len = std::strlen(err);
    }

    const jsize totalLen = static_cast<jsize>(4 + len);
    jbyteArray out = env->NewByteArray(totalLen);
    if (!out || env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }

    jbyte header[4];
    header[0] = static_cast<jbyte>((status >> 24) & 0xFF);
    header[1] = static_cast<jbyte>((status >> 16) & 0xFF);
    header[2] = static_cast<jbyte>((status >> 8) & 0xFF);
    header[3] = static_cast<jbyte>(status & 0xFF);
    env->SetByteArrayRegion(out, 0, 4, header);
    if (len > 0 && data != nullptr) {
        env->SetByteArrayRegion(out, 4, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(data));
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return nullptr;
    }
    return out;
}
}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeSetEnv(
    JNIEnv* env,
    jclass /* clazz */,
    jstring jKey,
    jstring jValue
) {
    if (!jKey || !jValue) {
        return JNI_FALSE;
    }
    const char* cKey = env->GetStringUTFChars(jKey, nullptr);
    const char* cValue = env->GetStringUTFChars(jValue, nullptr);
    if (!cKey || !cValue) {
        if (cKey) env->ReleaseStringUTFChars(jKey, cKey);
        if (cValue) env->ReleaseStringUTFChars(jValue, cValue);
        return JNI_FALSE;
    }
    int rc = setenv(cKey, cValue, 1);
    env->ReleaseStringUTFChars(jKey, cKey);
    env->ReleaseStringUTFChars(jValue, cValue);
    return rc == 0 ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeInitialize(
    JNIEnv* /* env */,
    jclass /* clazz */
) {
    ensureRcloneInitialized();
}

extern "C" JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeFinalize(
    JNIEnv* /* env */,
    jclass /* clazz */
) {
    std::lock_guard<std::mutex> lock(g_init_mutex);
    if (g_initialized.load(std::memory_order_acquire)) {
        RcloneFinalize();
        g_initialized.store(false, std::memory_order_release);
        LOGI("librclone finalized");
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeConsumeAuthUrl(
    JNIEnv* env,
    jclass /* clazz */
) {
    std::string url;
    {
        std::lock_guard<std::mutex> lock(g_auth_url_mutex);
        if (!g_captured_auth_url.empty()) {
            url.swap(g_captured_auth_url);
        }
    }
    if (url.empty()) {
        return nullptr;
    }
    return env->NewStringUTF(url.c_str());
}

/**
 * Binary-safe RPC transport accepting raw UTF-8 JSON input bytes and returning
 * `[4-byte big-endian HTTP status][raw UTF-8 JSON bytes]`.
 * Avoids ART's Modified-UTF-8 corruption/abort in both directions on 4-byte UTF-8 characters
 * (emojis, supplementary CJK) and eliminates intermediate std::string copies on large listings.
 */
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeRpcBytes(
    JNIEnv* env,
    jclass /* clazz */,
    jstring jMethod,
    jbyteArray jInputBytes
) {
    if (!jMethod || !jInputBytes) {
        const char* err = "{\"error\":\"null rpc arguments\"}";
        return packRpcBytes(env, 400, err, std::strlen(err));
    }

    ensureRcloneInitialized();

    const char* cMethod = env->GetStringUTFChars(jMethod, nullptr);
    std::string methodStr(cMethod ? cMethod : "");
    if (cMethod) env->ReleaseStringUTFChars(jMethod, cMethod);

    const jsize inputLen = env->GetArrayLength(jInputBytes);
    std::string inputStr;
    if (inputLen > 0) {
        inputStr.resize(static_cast<size_t>(inputLen));
        env->GetByteArrayRegion(
            jInputBytes,
            0,
            inputLen,
            reinterpret_cast<jbyte*>(&inputStr[0])
        );
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            const char* err = "{\"error\":\"failed to read rpc input bytes\"}";
            return packRpcBytes(env, 400, err, std::strlen(err));
        }
    } else {
        inputStr = "{}";
    }

    struct RcloneRPCResult rpcRes = RcloneRPC(
        const_cast<char*>(methodStr.c_str()),
        const_cast<char*>(inputStr.c_str())
    );

    jbyteArray packed = nullptr;
    if (rpcRes.Output) {
        packed = packRpcBytes(env, static_cast<int32_t>(rpcRes.Status), rpcRes.Output, std::strlen(rpcRes.Output));
        RcloneFreeString(rpcRes.Output);
    } else {
        const char* empty = "{}";
        packed = packRpcBytes(env, static_cast<int32_t>(rpcRes.Status), empty, 2);
    }
    return packed;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amresalehin_emregallery_files_rclone_RcloneNativeBridge_nativeRpc(
    JNIEnv* env,
    jclass /* clazz */,
    jstring jMethod,
    jstring jInput
) {
    jclass stringClass = env->FindClass("java/lang/String");
    if (!stringClass) {
        return nullptr;
    }
    jobjectArray resultArray = env->NewObjectArray(2, stringClass, nullptr);
    if (!resultArray) {
        return nullptr;
    }

    if (!jMethod || !jInput) {
        env->SetObjectArrayElement(resultArray, 0, env->NewStringUTF("400"));
        env->SetObjectArrayElement(resultArray, 1, env->NewStringUTF("{\"error\":\"null rpc arguments\"}"));
        return resultArray;
    }

    ensureRcloneInitialized();

    const char* cMethod = env->GetStringUTFChars(jMethod, nullptr);
    const char* cInput = env->GetStringUTFChars(jInput, nullptr);
    std::string methodStr(cMethod ? cMethod : "");
    std::string inputStr(cInput ? cInput : "{}");
    if (cMethod) env->ReleaseStringUTFChars(jMethod, cMethod);
    if (cInput) env->ReleaseStringUTFChars(jInput, cInput);

    struct RcloneRPCResult rpcRes = RcloneRPC(
        const_cast<char*>(methodStr.c_str()),
        const_cast<char*>(inputStr.c_str())
    );

    std::string statusStr = std::to_string(rpcRes.Status);
    env->SetObjectArrayElement(resultArray, 0, env->NewStringUTF(statusStr.c_str()));

    if (rpcRes.Output) {
        constexpr size_t kMaxPayloadBytes = 256u * 1024u * 1024u;
        const size_t len = std::strlen(rpcRes.Output);
        jbyteArray bytes = (len <= kMaxPayloadBytes) ? env->NewByteArray(static_cast<jsize>(len)) : nullptr;
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            bytes = nullptr;
        }
        jmethodID strCtor = env->GetMethodID(stringClass, "<init>", "([BLjava/lang/String;)V");
        if (bytes && strCtor) {
            env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(rpcRes.Output));
            jstring utf8 = env->NewStringUTF("UTF-8");
            jstring jOut = static_cast<jstring>(env->NewObject(stringClass, strCtor, bytes, utf8));
            if (jOut && !env->ExceptionCheck()) {
                env->SetObjectArrayElement(resultArray, 1, jOut);
            } else {
                env->ExceptionClear();
                env->SetObjectArrayElement(resultArray, 1, env->NewStringUTF("{}"));
            }
            if (utf8) env->DeleteLocalRef(utf8);
            if (jOut) env->DeleteLocalRef(jOut);
            env->DeleteLocalRef(bytes);
        } else {
            if (bytes) env->DeleteLocalRef(bytes);
            env->SetObjectArrayElement(resultArray, 1, env->NewStringUTF("{}"));
        }
        RcloneFreeString(rpcRes.Output);
    } else {
        env->SetObjectArrayElement(resultArray, 1, env->NewStringUTF("{}"));
    }
    return resultArray;
}
