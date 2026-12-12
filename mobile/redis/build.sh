#!/bin/bash
# Build the same Redis server as the operator container, for Android Bionic.
set -euo pipefail
cd "$(dirname "$0")/.."
ndk=${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-${ANDROID_HOME:?Android SDK required}/ndk/28.2.13676358}}
case "$(uname -s)" in
  Darwin) host=darwin-x86_64 ;;
  Linux) host=linux-x86_64 ;;
  *) echo "Use a macOS or Linux Android builder" >&2; exit 1 ;;
esac
export PATH="$ndk/toolchains/llvm/prebuilt/$host/bin:$PATH"
command -v aarch64-linux-android33-clang >/dev/null
version=8.12.2
sha=4e8d8d5d9922eff2357a1c091bf1dc88438c3cded5dd1a826b38d0a8dd667c00
mkdir -p build/redis build/native-libs/arm64-v8a
root=$PWD
archive="$root/build/redis/redis-$version.tar.gz"
if [[ ! -s "$archive" ]]; then
    curl -fsSL --retry 3 "https://download.redis.io/releases/redis-$version.tar.gz" -o "$archive.part"
    mv "$archive.part" "$archive"
fi
echo "$sha  $archive" | shasum -a 256 -c -
tmp=$(mktemp -d "$root/build/redis/src.XXXXXXXX")
trap 'rm -rf "$tmp"' EXIT
tar -xzf "$archive" -C "$tmp"
cd "$tmp/redis-$version"
cmp LICENSE.txt "$root/assets/Redis-LICENSE.txt"
patch -p1 < "$root/redis/android.patch"
make -C src -j4 uname_S=Linux uname_M=aarch64 CC=aarch64-linux-android33-clang \
  AR=llvm-ar RANLIB=llvm-ranlib MALLOC=libc USE_SYSTEMD=no OPTIMIZATION=-O2 DEBUG='' \
  FINAL_LIBS="-lm -ldl" REDIS_LDFLAGS="-Wl,-z,max-page-size=16384" redis-server
llvm-strip -o "$root/build/native-libs/arm64-v8a/libnpn_redis.so" src/redis-server
