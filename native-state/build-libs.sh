#!/bin/bash
set -e
T=/opt/andk/android-ndk-r27c/toolchains/llvm/prebuilt/linux-x86_64/bin
mkdir -p /tmp/out/arm64-v8a /tmp/out/armeabi-v7a
cd /tmp
$T/clang --target=aarch64-linux-android21 -shared -fPIC -O2 -Wall -Wextra -Wno-unused-parameter -o /tmp/out/arm64-v8a/libnmstate.so nmstate.c -llog
$T/clang --target=armv7a-linux-androideabi21 -shared -fPIC -O2 -Wall -Wextra -Wno-unused-parameter -o /tmp/out/armeabi-v7a/libnmstate.so nmstate.c -llog
$T/llvm-strip --strip-unneeded /tmp/out/arm64-v8a/libnmstate.so /tmp/out/armeabi-v7a/libnmstate.so
ls -l /tmp/out/arm64-v8a/libnmstate.so /tmp/out/armeabi-v7a/libnmstate.so
echo -n "arm64 JNI symbols: "
$T/llvm-nm -D /tmp/out/arm64-v8a/libnmstate.so | grep -c "Java_chenxi"
echo -n "v7a JNI symbols: "
$T/llvm-nm -D /tmp/out/armeabi-v7a/libnmstate.so | grep -c "Java_chenxi"
