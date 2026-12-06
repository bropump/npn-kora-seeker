#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_NDK_ROOT:?set ANDROID_NDK_ROOT to Android NDK r28c}"

host_tag=""
for candidate in darwin-x86_64 linux-x86_64 darwin-arm64; do
  if [ -d "$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$candidate/bin" ]; then
    host_tag="$candidate"
    break
  fi
done
if [ -z "$host_tag" ]; then
  echo "Error: Could not find NDK LLVM prebuilt toolchain under $ANDROID_NDK_ROOT" >&2
  exit 1
fi

toolchain="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$host_tag/bin"
export PATH="$toolchain:$PATH"
export CC_aarch64_linux_android="$toolchain/aarch64-linux-android30-clang"
export CXX_aarch64_linux_android="$toolchain/aarch64-linux-android30-clang++"
export AR_aarch64_linux_android="$toolchain/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC_aarch64_linux_android"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-Clink-arg=-Wl,-z,max-page-size=16384"
export ANDROID_NDK_HOME="$ANDROID_NDK_ROOT"
export CARGO_PROFILE_RELEASE_OPT_LEVEL="${CARGO_PROFILE_RELEASE_OPT_LEVEL:-3}"
export CARGO_PROFILE_RELEASE_LTO="${CARGO_PROFILE_RELEASE_LTO:-thin}"
export CARGO_PROFILE_RELEASE_CODEGEN_UNITS="${CARGO_PROFILE_RELEASE_CODEGEN_UNITS:-4}"
export CARGO_PROFILE_RELEASE_DEBUG=0
export CARGO_PROFILE_RELEASE_STRIP=symbols

if [ ! -d "../kora/crates/lib" ]; then
  if [ -d "../../kora/crates/lib" ]; then
    ln -sfn "../kora" "../kora"
  else
    echo "Error: patched kora checkout missing at $(cd .. && pwd)/kora. Run scripts/build-apk.sh or see README.md." >&2
    exit 1
  fi
fi

jobs="${CARGO_BUILD_JOBS:-$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo 6)}"
cd native
cargo +stable build -j "$jobs" --release --locked --target aarch64-linux-android
