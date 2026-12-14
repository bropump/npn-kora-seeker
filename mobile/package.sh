#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_HOME:?Android SDK path required}" "${JAVA_HOME:?JDK 17 required}"
: "${APK_KEYSTORE:?Signing keystore required}" "${APK_PASS:?Signing password required}"

export PATH="$JAVA_HOME/bin:$PATH"

if [ -z "${SDK_TOOLS:-}" ]; then
  if [ -d "$ANDROID_HOME/build-tools" ]; then
    while IFS= read -r candidate; do
      if [ -x "$candidate/apksigner" ]; then
        SDK_TOOLS="$candidate"
        break
      fi
    done < <(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -type d | (sort -rV 2>/dev/null || sort -r))
  fi
fi
: "${SDK_TOOLS:?Build tools path required (set SDK_TOOLS or install Android SDK build-tools under \$ANDROID_HOME/build-tools)}"

if [ ! -x "$SDK_TOOLS/apksigner" ]; then
  echo "Error: apksigner not found at $SDK_TOOLS/apksigner" >&2
  exit 1
fi

native_so="native/target/aarch64-linux-android/release/libneiro_seeker.so"
staged_so="build/native-libs/arm64-v8a/libneiro_seeker.so"
mkdir -p build/native-libs/arm64-v8a
rm -f build/native-libs/arm64-v8a/libnpn_redis.so
if [ -f "$native_so" ]; then
  cp "$native_so" "$staged_so"
elif [ ! -f "$staged_so" ]; then
  echo "Error: native library missing at $native_so. Run mobile/build-native.sh first." >&2
  exit 1
fi

# Remove stale release APKs from previous signed/unsigned builds so we always pick the fresh artifact.
rm -f build/outputs/apk/release/*.apk build/outputs/apk/release/*.idsig

"${GRADLE:-gradle}" assembleRelease "$@"

built_apk=""
for candidate in build/outputs/apk/release/*-unsigned.apk build/outputs/apk/release/*-release.apk build/outputs/apk/release/*.apk; do
  if [ -f "$candidate" ]; then
    built_apk="$candidate"
    break
  fi
done
if [ -z "$built_apk" ]; then
  echo "Error: no release APK produced under mobile/build/outputs/apk/release/" >&2
  exit 1
fi

out_apk="${APK_OUT:-build/NPN-Kora-Seeker.apk}"
mkdir -p "$(dirname "$out_apk")"

sign_args=(
  sign
  --ks "$APK_KEYSTORE"
  --ks-key-alias "${APK_ALIAS:-neiro-device-test}"
  --ks-pass env:APK_PASS
)
if [ -n "${APK_KEY_PASS:-}" ]; then
  sign_args+=(--key-pass env:APK_KEY_PASS)
fi
sign_args+=(--out "$out_apk" "$built_apk")

"$SDK_TOOLS/apksigner" "${sign_args[@]}"
"$SDK_TOOLS/apksigner" verify --verbose --print-certs "$out_apk"
