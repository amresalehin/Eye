cmake_minimum_required(VERSION 3.22.1)
project(emre_llama_ocr LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 11)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Pinned llama.cpp release b12844 (includes GLM-OCR #19677 & PaddleOCR-VL 1.6 mtmd support).
set(EMRE_LLAMA_CPP_COMMIT "db1165480c214ae0634bb6ad8a6ddc3783f6022b")

if (NOT DEFINED LLAMA_CPP_DIR OR LLAMA_CPP_DIR STREQUAL "")
    get_filename_component(_DEFAULT_LLAMA_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp" ABSOLUTE)
    if (EXISTS "${_DEFAULT_LLAMA_DIR}/CMakeLists.txt")
        set(LLAMA_CPP_DIR "${_DEFAULT_LLAMA_DIR}")
    endif()
endif()

if (NOT DEFINED LLAMA_CPP_DIR OR NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    include(FetchContent)
    message(STATUS "Fetching llama.cpp (${EMRE_LLAMA_CPP_COMMIT}) for Deep Read OCR runtime...")
    FetchContent_Declare(
        llama_cpp_src
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG ${EMRE_LLAMA_CPP_COMMIT}
        GIT_SHALLOW FALSE
        GIT_PROGRESS TRUE
    )
    FetchContent_MakeAvailable(llama_cpp_src)
    set(LLAMA_CPP_DIR "${llama_cpp_src_SOURCE_DIR}")
else()
    message(STATUS "Using local llama.cpp source at ${LLAMA_CPP_DIR}")
endif()

# Build ggml, llama, and mtmd as static libraries so only a single stripped
# libemre_llama_ocr.so is packaged into the APK.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_HTTPLIB OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)

set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
set(GGML_CPU_ALL_VARIANTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(GGML_CPU_ARM_ARCH "armv8-a" CACHE STRING "" FORCE)
endif()

if (NOT TARGET llama)
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_cpp_build" EXCLUDE_FROM_ALL)
endif()

if (NOT TARGET mtmd)
    add_subdirectory("${LLAMA_CPP_DIR}/tools/mtmd" "${CMAKE_CURRENT_BINARY_DIR}/llama_mtmd_build" EXCLUDE_FROM_ALL)
endif()

add_library(emre_llama_ocr SHARED
    llama_ocr_jni.cpp
)

target_include_directories(emre_llama_ocr PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/tools/mtmd"
)

target_compile_options(emre_llama_ocr PRIVATE
    -O3
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
)

target_link_options(emre_llama_ocr PRIVATE
    -Wl,--gc-sections
    -Wl,--strip-debug
    -Wl,-z,max-page-size=16384
)

target_link_libraries(emre_llama_ocr PRIVATE
    mtmd
    llama
    ggml
    log
)

# Optional real Phil Harvey ExifTool (embedded static libperl.a)
get_filename_component(_PERL_ANDROID_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/perl-android/${ANDROID_ABI}" ABSOLUTE)
if (EXISTS "${_PERL_ANDROID_DIR}/lib/libperl.a" AND EXISTS "${_PERL_ANDROID_DIR}/include/perl.h")
    message(STATUS "Building libperl_exiftool.so with static libperl.a at ${_PERL_ANDROID_DIR}")
    add_library(perl_exiftool SHARED
        perl_exiftool_jni.cpp
    )
    target_include_directories(perl_exiftool PRIVATE
        "${_PERL_ANDROID_DIR}/include"
    )
    target_compile_options(perl_exiftool PRIVATE
        -O2
        -fvisibility=hidden
        -ffunction-sections
        -fdata-sections
    )
    target_link_options(perl_exiftool PRIVATE
        -Wl,--gc-sections
        -Wl,--strip-debug
        -Wl,-z,max-page-size=16384
    )
    target_link_libraries(perl_exiftool PRIVATE
        "${_PERL_ANDROID_DIR}/lib/libperl.a"
        m
        dl
        log
    )
else()
    message(STATUS "third_party/perl-android/${ANDROID_ABI} not found; skipping libperl_exiftool.so (Kotlin fallback active)")
endif()

# Optional bundled Rclone (Go c-shared librclone.so + JNI bridge libemre_rclone.so)
get_filename_component(_RCLONE_ANDROID_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/rclone-android/${ANDROID_ABI}" ABSOLUTE)
if (EXISTS "${_RCLONE_ANDROID_DIR}/lib/librclone.so" AND EXISTS "${_RCLONE_ANDROID_DIR}/include/librclone.h")
    message(STATUS "Building libemre_rclone.so linked against librclone.so at ${_RCLONE_ANDROID_DIR}")
    add_library(rclone_go SHARED IMPORTED)
    set_target_properties(rclone_go PROPERTIES
        IMPORTED_LOCATION "${_RCLONE_ANDROID_DIR}/lib/librclone.so"
    )
    add_library(emre_rclone SHARED
        rclone_jni.cpp
    )
    target_include_directories(emre_rclone PRIVATE
        "${_RCLONE_ANDROID_DIR}/include"
    )
    target_compile_options(emre_rclone PRIVATE
        -O2
        -fvisibility=hidden
    )
    target_link_options(emre_rclone PRIVATE
        -Wl,--strip-debug
        -Wl,-z,max-page-size=16384
        -Wl,-z,common-page-size=16384
    )
    target_link_libraries(emre_rclone PRIVATE
        rclone_go
        m
        dl
        log
    )
else()
    message(STATUS "third_party/rclone-android/${ANDROID_ABI} not found; skipping libemre_rclone.so (graceful fallback active)")
endif()
