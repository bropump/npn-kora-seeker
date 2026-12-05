#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_NDK_ROOT:?set ANDROID_NDK_ROOT to Android NDK r28c}"
toolchain="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/darwin-x86_64/bin"
export PATH="$toolchain:$PATH"
export CC_aarch64_linux_android="$toolchain/aarch64-linux-android30-clang"
export CXX_aarch64_linux_android="$toolchain/aarch64-linux-android30-clang++"
export AR_aarch64_linux_android="$toolchain/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-Clink-arg=-Wl,-z,max-page-size=16384"
export ANDROID_NDK_HOME="$ANDROID_NDK_ROOT"
export CARGO_PROFILE_RELEASE_OPT_LEVEL=1 CARGO_PROFILE_RELEASE_DEBUG=0 CARGO_PROFILE_RELEASE_STRIP=symbols
cd native
cargo +stable build -j 6 --release --locked --target aarch64-linux-android
