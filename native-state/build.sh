#!/bin/sh
# Builds libnmstate.so for the ABIs the app ships and drops it into the Java module.
# Usage: build.sh [ndk-root]   (default /opt/andk)
set -e
NDK=${1:-/opt/andk}
HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
OUT="$REPO/app/src/main/jniLibs"
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
API=21

build_abi() {
    abi=$1
    target=$2
    mkdir -p "$OUT/$abi"
    "$TOOLCHAIN/clang" --target="$target$API" -shared -fPIC -O2 -Wall -Wextra -Wno-unused-parameter \
        -o "$OUT/$abi/libnmstate.so" "$HERE/nmstate.c" -llog
    "$TOOLCHAIN/llvm-strip" --strip-unneeded "$OUT/$abi/libnmstate.so"
    ls -l "$OUT/$abi/libnmstate.so"
}

build_abi arm64-v8a aarch64-linux-android
build_abi armeabi-v7a armv7a-linux-androideabi
