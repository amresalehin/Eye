#include <jni.h>
#include <android/log.h>
#include <cstdlib>
#include <mutex>
#include <string>
#include <vector>

#include "EXTERN.h"
#include "perl.h"

#define LOG_TAG "PerlExifTool"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

EXTERN_C void boot_DynaLoader(pTHX_ CV* cv);

static void xs_init(pTHX) {
    static const char file[] = __FILE__;
    dXSUB_SYS;
    newXS("DynaLoader::boot_DynaLoader", boot_DynaLoader, file);
}

namespace {
std::mutex g_perl_mutex;
std::once_flag g_perl_sys_init_once;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amresalehin_emregallery_studio_metadata_RealExifToolBridge_nativeRunExifTool(
    JNIEnv* env,
    jclass /* clazz */,
    jstring jRuntimeDir,
    jstring jArgFilePath,
    jstring jOutFilePath,
    jstring jErrFilePath
) {
    if (!jRuntimeDir || !jArgFilePath || !jOutFilePath || !jErrFilePath) {
        return -1;
    }

    const char* cRuntimeDir = env->GetStringUTFChars(jRuntimeDir, nullptr);
    const char* cArgFile = env->GetStringUTFChars(jArgFilePath, nullptr);
    const char* cOutFile = env->GetStringUTFChars(jOutFilePath, nullptr);
    const char* cErrFile = env->GetStringUTFChars(jErrFilePath, nullptr);

    std::string runtimeDir(cRuntimeDir ? cRuntimeDir : "");
    std::string argFile(cArgFile ? cArgFile : "");
    std::string outFile(cOutFile ? cOutFile : "");
    std::string errFile(cErrFile ? cErrFile : "");

    if (cRuntimeDir) env->ReleaseStringUTFChars(jRuntimeDir, cRuntimeDir);
    if (cArgFile) env->ReleaseStringUTFChars(jArgFilePath, cArgFile);
    if (cOutFile) env->ReleaseStringUTFChars(jOutFilePath, cOutFile);
    if (cErrFile) env->ReleaseStringUTFChars(jErrFilePath, cErrFile);

    std::lock_guard<std::mutex> lock(g_perl_mutex);

    std::string libDir = runtimeDir + "/lib";
    std::string tmpDir = runtimeDir + "/tmp";
    std::string entryScript = runtimeDir + "/exiftool_entry.pl";
    std::string exiftoolScript = runtimeDir + "/exiftool";
    std::string incFlag = "-I" + libDir;

    setenv("PERL5LIB", libDir.c_str(), 1);
    setenv("TMPDIR", tmpDir.c_str(), 1);
    setenv("LC_ALL", "C.UTF-8", 1);

    std::vector<char*> perlArgs;
    std::vector<std::string> storage = {
        "perl",
        incFlag,
        entryScript,
        outFile,
        errFile,
        exiftoolScript,
        argFile
    };
    for (auto& s : storage) {
        perlArgs.push_back(const_cast<char*>(s.c_str()));
    }
    perlArgs.push_back(nullptr);

    int argc = static_cast<int>(storage.size());
    char** argv = perlArgs.data();

    std::call_once(g_perl_sys_init_once, [&]() {
        char** dummyEnv = nullptr;
        PERL_SYS_INIT3(&argc, &argv, &dummyEnv);
    });

    PerlInterpreter* my_perl = perl_alloc();
    if (!my_perl) {
        LOGE("perl_alloc() failed");
        return -2;
    }

    int exitStatus = -3;
    PERL_SET_CONTEXT(my_perl);
    perl_construct(my_perl);
    PL_exit_flags |= PERL_EXIT_DESTRUCT_END;

    if (perl_parse(my_perl, xs_init, argc, argv, nullptr) == 0) {
        exitStatus = perl_run(my_perl);
    } else {
        LOGE("perl_parse() failed for %s", entryScript.c_str());
        exitStatus = -4;
    }

    perl_destruct(my_perl);
    perl_free(my_perl);
    return static_cast<jint>(exitStatus);
}
