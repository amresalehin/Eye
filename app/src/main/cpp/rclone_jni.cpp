#include <jni.h>
#include <android/log.h>
#include <unistd.h>
#include <atomic>
#include <cstdlib>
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
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amresalehin_emregallery_rclone_RcloneNativeBridge_nativeSetEnv(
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
Java_com_amresalehin_emregallery_rclone_RcloneNativeBridge_nativeInitialize(
    JNIEnv* /* env */,
    jclass /* clazz */
) {
    std::lock_guard<std::mutex> lock(g_init_mutex);
    if (!g_initialized.load(std::memory_order_acquire)) {
        startStdioCaptureOnce();
        RcloneInitialize();
        g_initialized.store(true, std::memory_order_release);
        LOGI("librclone initialized in-process");
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_amresalehin_emregallery_rclone_RcloneNativeBridge_nativeFinalize(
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
Java_com_amresalehin_emregallery_rclone_RcloneNativeBridge_nativeConsumeAuthUrl(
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

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amresalehin_emregallery_rclone_RcloneNativeBridge_nativeRpc(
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

    if (!g_initialized.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lock(g_init_mutex);
        if (!g_initialized.load(std::memory_order_acquire)) {
            startStdioCaptureOnce();
            RcloneInitialize();
            g_initialized.store(true, std::memory_order_release);
        }
    }

    const char* cMethod = env->GetStringUTFChars(jMethod, nullptr);
    const char* cInput = env->GetStringUTFChars(jInput, nullptr);
    std::string methodStr(cMethod ? cMethod : "");
    std::string inputStr(cInput ? cInput : "{}");
    if (cMethod) env->ReleaseStringUTFChars(jMethod, cMethod);
    if (cInput) env->ReleaseStringUTFChars(jInput, cInput);

    // RcloneRPC is safe for concurrent Go goroutines and returns a C-allocated Output string
    // that must be freed via RcloneFreeString.
    struct RcloneRPCResult rpcRes = RcloneRPC(
        const_cast<char*>(methodStr.c_str()),
        const_cast<char*>(inputStr.c_str())
    );

    std::string statusStr = std::to_string(rpcRes.Status);
    std::string outputStr = rpcRes.Output ? std::string(rpcRes.Output) : std::string("{}");
    if (rpcRes.Output) {
        RcloneFreeString(rpcRes.Output);
    }

    env->SetObjectArrayElement(resultArray, 0, env->NewStringUTF(statusStr.c_str()));
    env->SetObjectArrayElement(resultArray, 1, env->NewStringUTF(outputStr.c_str()));
    return resultArray;
}
