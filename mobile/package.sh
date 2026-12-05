#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Android SDK path required}" "${JAVA_HOME:?JDK 17 required}"
: "${APK_KEYSTORE:?Signing keystore required}" "${APK_PASS:?Signing password required}"
mkdir -p build/native-libs/arm64-v8a
cp native/target/aarch64-linux-android/release/libneiro_seeker.so build/native-libs/arm64-v8a/
"${GRADLE:-gradle}" assembleRelease
"${SDK_TOOLS:?Build tools path}/apksigner" sign --ks "$APK_KEYSTORE" --ks-key-alias "${APK_ALIAS:-neiro-device-test}" --ks-pass env:APK_PASS --out build/NPN-Kora-Seeker.apk build/outputs/apk/release/*-unsigned.apk
"$SDK_TOOLS/apksigner" verify --verbose --print-certs build/NPN-Kora-Seeker.apk
