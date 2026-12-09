cmake_minimum_required(VERSION 3.22.1)
project(itwhisper C CXX)

# whisper.cpp source, pinned to a release commit (gradle/libs.versions.toml: whisperCpp), fetched at build time.
include(FetchContent)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
FetchContent_Declare(
    whispercpp
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG ${WHISPER_CPP_TAG}
    GIT_SHALLOW FALSE
)
FetchContent_MakeAvailable(whispercpp)

add_library(itwhisper SHARED whisper_jni.cpp)
target_link_libraries(itwhisper PRIVATE whisper android log)
target_compile_options(itwhisper PRIVATE -O3)
# 16 KB page alignment for Android 15+ devices.
target_link_options(itwhisper PRIVATE "-Wl,-z,max-page-size=16384")
