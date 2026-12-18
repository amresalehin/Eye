#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <cstdlib>
#include <mutex>
#include <string>

#include "librclone.h"

#define LOG_TAG "EmreRclone"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {
std::mutex g_init_mutex;
std::atomic<bool> g_initialized{false};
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
