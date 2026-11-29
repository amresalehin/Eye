cmake_minimum_required(VERSION 3.22.1)
project(emre_llama_vlm LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Allow CI or local developers to pass a pre-cloned llama.cpp directory via -DLLAMA_CPP_DIR=...
set(LLAMA_CPP_DIR "" CACHE PATH "Path to local ggml-org/llama.cpp checkout")
# Pinned ggml-org/llama.cpp release tag (keep in sync with .github/workflows/android-build.yml)
set(LLAMA_CPP_GIT_TAG "b12844" CACHE STRING "Pinned ggml-org/llama.cpp release tag")

# Configure llama.cpp for compact, reliable Android CPU + libmtmd builds
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)

if(LLAMA_CPP_DIR AND EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(STATUS "Using local llama.cpp source at: ${LLAMA_CPP_DIR}")
    set(LLAMA_SRC_DIR "${LLAMA_CPP_DIR}")
    add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_BINARY_DIR}/llama.cpp-build" EXCLUDE_FROM_ALL)
else()
    include(FetchContent)
    FetchContent_Declare(
        llama_cpp
        GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
        GIT_TAG "${LLAMA_CPP_GIT_TAG}"
        GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(llama_cpp)
    set(LLAMA_SRC_DIR "${llama_cpp_SOURCE_DIR}")
endif()

add_library(emre_llama_vlm SHARED
    emre_llama_vlm_jni.cpp
)

target_include_directories(emre_llama_vlm PRIVATE
    "${LLAMA_SRC_DIR}/include"
    "${LLAMA_SRC_DIR}/ggml/include"
    "${LLAMA_SRC_DIR}/tools/mtmd"
)

find_library(ANDROID_LOG_LIB log)

target_link_libraries(emre_llama_vlm PRIVATE
    llama
    mtmd
    ${ANDROID_LOG_LIB}
)

target_compile_options(emre_llama_vlm PRIVATE
    -O3
    -fvisibility=hidden
)

# Ensure 16 KB ELF segment alignment for Android 15+ (targetSdk = 35)
target_link_options(emre_llama_vlm PRIVATE
    "-Wl,-z,max-page-size=16384"
)
