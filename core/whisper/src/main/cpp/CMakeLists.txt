cmake_minimum_required(VERSION 3.22.1)
project(itwhisper C CXX)

# whisper.cpp source, pinned to a release commit (gradle/libs.versions.toml: whisperCpp), fetched at build time.
# Only the source is fetched here (SOURCE_SUBDIR has no CMakeLists): it is built twice below.
include(FetchContent)
include(ExternalProject)
FetchContent_Declare(
    whispercpp
    GIT_REPOSITORY https://github.com/ggml-org/whisper.cpp.git
    GIT_TAG ${WHISPER_CPP_TAG}
    GIT_SHALLOW FALSE
    SOURCE_SUBDIR source-only
)
FetchContent_MakeAvailable(whispercpp)

# Builds whisper.cpp as static libraries for one CPU level, always optimised (Release) even in debug APKs, and links
# the JNI bridge against them as lib<name>.so. WhisperEngine loads the fastest one the phone's CPU supports.
function(add_whisper name arm_arch)
    set(prefix ${CMAKE_BINARY_DIR}/${name}-whisper)
    set(libs
        ${prefix}/lib/libwhisper.a
        ${prefix}/lib/libggml.a
        ${prefix}/lib/libggml-cpu.a
        ${prefix}/lib/libggml-base.a)
    set(arch_arg "")
    if (arm_arch)
        set(arch_arg -DGGML_CPU_ARM_ARCH=${arm_arch})
    endif ()
    ExternalProject_Add(${name}-whisper
        SOURCE_DIR ${whispercpp_SOURCE_DIR}
        INSTALL_DIR ${prefix}
        CMAKE_ARGS
            -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}
            -DCMAKE_MAKE_PROGRAM=${CMAKE_MAKE_PROGRAM}
            -DANDROID_ABI=${ANDROID_ABI}
            -DANDROID_PLATFORM=${ANDROID_PLATFORM}
            -DANDROID_STL=${ANDROID_STL}
            -DCMAKE_BUILD_TYPE=Release
            -DCMAKE_INSTALL_PREFIX=<INSTALL_DIR>
            -DCMAKE_INSTALL_LIBDIR=lib
            -DCMAKE_POSITION_INDEPENDENT_CODE=ON
            -DBUILD_SHARED_LIBS=OFF
            -DWHISPER_BUILD_EXAMPLES=OFF
            -DWHISPER_BUILD_TESTS=OFF
            -DWHISPER_BUILD_SERVER=OFF
            -DGGML_NATIVE=OFF
            -DGGML_OPENMP=OFF
            ${arch_arg}
        BUILD_BYPRODUCTS ${libs}
    )
    add_library(${name} SHARED whisper_jni.cpp)
    add_dependencies(${name} ${name}-whisper)
    target_include_directories(${name} PRIVATE ${prefix}/include)
    target_link_libraries(${name} PRIVATE ${libs} android log dl m)
    target_compile_options(${name} PRIVATE -O3)
    # 16 KB page alignment for Android 15+ devices.
    target_link_options(${name} PRIVATE "-Wl,-z,max-page-size=16384" -pthread)
endfunction()

# Every 64-bit ARM phone.
add_whisper(itwhisper "")
# ARMv8.2 phones with dot product and half-precision maths (most phones since 2018): several times faster.
add_whisper(itwhisper_fast "armv8.2-a+dotprod+fp16")

# TinyASR (Apache-2.0): a Rust library with a C API, built with cargo (rustup target aarch64-linux-android) using the
# NDK's clang as linker, then linked into the JNI bridge ittinyasr. Source pinned to a commit (TINYASR_TAG).
FetchContent_Declare(
    tinyasr
    GIT_REPOSITORY https://github.com/dkaraush/tinyasr.git
    GIT_TAG ${TINYASR_TAG}
    GIT_SHALLOW FALSE
    SOURCE_SUBDIR source-only
)
FetchContent_MakeAvailable(tinyasr)
set(TINYASR_TARGET aarch64-linux-android)
set(TINYASR_LIB ${CMAKE_BINARY_DIR}/tinyasr-target/${TINYASR_TARGET}/release/libtinyasr.a)
set(TINYASR_LINKER ${ANDROID_TOOLCHAIN_ROOT}/bin/${TINYASR_TARGET}${ANDROID_NATIVE_API_LEVEL}-clang)
add_custom_command(
    OUTPUT ${TINYASR_LIB}
    COMMAND ${CMAKE_COMMAND} -E env
        CARGO_TARGET_DIR=${CMAKE_BINARY_DIR}/tinyasr-target
        CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=${TINYASR_LINKER}
        cargo build --release --features c-api --target ${TINYASR_TARGET}
        --manifest-path ${tinyasr_SOURCE_DIR}/Cargo.toml
    VERBATIM
)
add_custom_target(tinyasr-rs DEPENDS ${TINYASR_LIB})
add_library(ittinyasr SHARED tinyasr_jni.cpp)
add_dependencies(ittinyasr tinyasr-rs)
target_include_directories(ittinyasr PRIVATE ${tinyasr_SOURCE_DIR}/include)
target_link_libraries(ittinyasr PRIVATE ${TINYASR_LIB} android log dl m)
target_link_options(ittinyasr PRIVATE "-Wl,-z,max-page-size=16384" -pthread)
