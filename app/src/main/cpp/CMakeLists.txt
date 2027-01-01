cmake_minimum_required(VERSION 3.22.1)
project(goftar_jni C)

# libtinyasr.a and tinyasr.h are produced by native/build-tinyasr.sh (cargo-ndk, pinned commit).
# GOFTAR_NATIVE_OUT is passed from app/build.gradle.kts and points at native/out.
if(NOT DEFINED GOFTAR_NATIVE_OUT)
    get_filename_component(GOFTAR_NATIVE_OUT "${CMAKE_CURRENT_SOURCE_DIR}/../../../../native/out" ABSOLUTE)
endif()

set(TINYASR_LIB "${GOFTAR_NATIVE_OUT}/${ANDROID_ABI}/libtinyasr.a")
if(NOT EXISTS "${TINYASR_LIB}")
    message(FATAL_ERROR "Missing ${TINYASR_LIB}. Run native/build-tinyasr.sh first.")
endif()

add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION "${TINYASR_LIB}")

add_library(goftar_jni SHARED goftar_jni.c)
target_include_directories(goftar_jni PRIVATE "${GOFTAR_NATIVE_OUT}/include")
target_compile_options(goftar_jni PRIVATE -O2 -Wall -Wextra -fvisibility=hidden)
# Rust std on Android needs liblog, libm and libdl; --gc-sections drops the unused parts of the static library.
target_link_libraries(goftar_jni PRIVATE tinyasr log m dl)
target_link_options(goftar_jni PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
