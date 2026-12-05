# NPN Kora for Seeker

Android mainnet Kora operator for the Neiro Payment Network. The handset runs Kora natively, uses Android Keystore for unattended operator signatures, and exposes authenticated Kora requests through an outbound Cloudflare tunnel. The Join, receipt and wallet layouts, tab bar and single-choice segmented controls use Jetpack Compose Material 3. Form fields use Material Components for Android. The navigation and action icons are Google Material Symbols Rounded. The included Quickstart covers funding, listing, operation and withdrawals.

## Build

Use JDK 17, Gradle 9.3.1, Android SDK Platform 37.0, Build Tools 36.0.0, NDK r28c, and Rust stable with the aarch64-linux-android target. Install the SDK and NDK on the build host and point ANDROID_HOME and ANDROID_NDK_ROOT at them.

```sh
git init kora
git -C kora fetch --depth=1 https://github.com/solana-foundation/kora.git 5ab6494af08129a2de878c72aa51deacb40615e6
git -C kora checkout --detach FETCH_HEAD
git -C kora apply ../android-kora.patch
rustup target add aarch64-linux-android --toolchain stable
mobile/build-native.sh
# Set JAVA_HOME, ANDROID_HOME and SDK_TOOLS (Android build-tools directory).
# Set APK_KEYSTORE, APK_ALIAS and APK_PASS using your signing credentials.
mobile/package.sh
```

The signed APK is written to mobile/build/NPN-Kora-Seeker.apk. Updating a funded installation requires the same signing certificate. Use a separate package ID for builds signed with another key. The release excludes debug UI fixtures, emulator certificates and device credentials.

## Dependencies and verification

The Material Symbols assets come from google/material-design-icons at 10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7. The upstream license is included.

The Gradle build pins Google’s Android UI libraries. The bundled jars include Mobile Wallet Adapter clientlib and common 2.0.7, nv-websocket-client 2.14, ZXing core 3.5.3 and rustls-platform-verifier Android classes. The Rust revisions are pinned in mobile/native/Cargo.lock. The Neiro coin uses the artwork published by the network. [NPN artwork](https://neiropay.com/assets/neiro-official.png)

The relay source is in `relay/cloudflare`. Its example Wrangler configuration has no production routes. For an authorized deployment, supply a local `wrangler.toml` with the correct routes and rate-limit namespace for that environment. Keep deployment credentials and APK signing credentials outside Git. The source checkout omits device-specific debug fixtures and transaction evidence.

The managed relay checks the operator’s signed, finalized mainnet listing before opening a phone connection and before forwarding each public request. A missing listing returns 404. A registry outage returns 503. Active sockets are periodically rechecked. A temporary registry error leaves an authenticated connection idle for up to five minutes since its last successful check. Public requests still require a fresh registry check. Confirmed removal closes the socket on recheck. The shared hostname persists when an operator leaves. Its operator path stops serving requests once the RPC sees the finalized removal.

Run `node --test relay/cloudflare/membership.test.mjs` with Node 24 to test relay admission and removal.

### Managed RPC

The Android and native Kora clients send signed requests to the NPN gateway. The gateway checks Android hardware attestation, verified boot, the Seeker model, the Android package and the release signing certificate. A separate device key signs each timestamped request with a single-use nonce. Google’s published trust roots and revocation list are refreshed hourly. Enrollments expire after one day. The gateway limits RPC methods, request sizes and request rates. An operator can enter a custom HTTPS mainnet RPC in Settings. The phone then sends its chain requests to that provider. Device verification for the NPN relay is independent of this choice.

The gateway is in `relay/gateway`. Install its pinned dependencies with `npm ci`, then run `npm test`. For a deployment, configure the hostname, the expected Android release certificate digest and the Worker secret `TRITON_MAINNET_RPC`. Only the Worker needs the upstream credential. The relay calls the gateway through a private Cloudflare service binding. Only an enrolled device’s signed, finalized listing is checked through Triton. Missing configuration or an upstream outage fails closed.

### Wallet and listing changes

The operator wallet swaps NEIRO to native SOL using a fixed Raydium AMM v4 pool. The app builds the instructions locally, simulates the quote and enforces a 0.5% minimum-output tolerance. It returns temporary account rent to the operator in the same transaction. An owner-approved swap is recorded locally before broadcast. A retry sends the identical signed transaction.

Apply settings restarts Kora with the saved configuration. Changes to advertised fee terms require device approval for a registry write. The operator resumes public sponsorship when its finalized listing matches its local policy.

### License

NPN code is MIT licensed. The bundled nv-websocket-client 2.14 and ZXing core 3.5.3 jars use Apache License 2.0. The rustls-platform-verifier Android library is used under Apache License 2.0. Third-party components and artwork retain their original terms. Kora’s MIT notice and the bundled third-party license files are included.
