# NPN Kora for Seeker

Android mainnet Kora operator for the Neiro Payment Network. The handset runs Kora natively, uses Android Keystore (StrongBox / TEE) for unattended operator signatures, and exposes authenticated Kora requests through an outbound authenticated WebSocket. All screens use Jetpack Compose Material 3 Expressive with automatic Light and OLED-friendly Dark themes, Google Material Symbols Rounded icons, and an included Quickstart covering funding, listing, operation, and withdrawals.

## Architecture & 0.20.0 Improvements

### Performance
- **Batched Solana state refreshes**: `MainActivity` batches operator SOL balance, NEIRO ATA, and SPL Record listing lookups into a single `getMultipleAccounts` RPC round-trip (with graceful fallback) while running `Earnings.sync` concurrently.
- **Cached mainnet verification & rent exemption**: `Chain.checkMainnet()` caches verified mainnet genesis status for 5 minutes (with `Chain.checkMainnetFresh()` for uncached diagnostics) and caches immutable `getMinimumBalanceForRentExemption` lookups per RPC URL.
- **Price feed coalescing**: `Engine.priceResponse()` adds a 5-second thread-safe in-memory cache with in-flight request coalescing so bursts of Kora fee quotes and signs do not hammer `price.neiropay.app`.
- **Keep-alive networking & loopback tuning**: `Chain`, `ManagedRpc`, `Rpc`, and `Engine` preserve HTTP keep-alive TLS connections on `200 OK` responses. `PeerTls` binds with `SO_REUSEADDR`, `TCP_NODELAY`, backlog 32, and 24 concurrent slots to eliminate restart `BindException` failures.
- **Split relay pools & instant reconnect**: `Relay` separates fast read-only/health calls (4-thread pool) from signing/quote workloads (8-thread pool), applies ±25% reconnect backoff jitter, and wakes immediately on `ConnectivityManager.onAvailable()`.
- **16KB-aligned native engine**: `mobile/build-native.sh` compiles `libneiro_seeker.so` with 16KB ELF page alignment (`-Wl,-z,max-page-size=16384`), symbol stripping, and optimized release builds.

### Security
- **Strict cleartext policy**: `AndroidManifest.xml` replaces global cleartext traffic with `@xml/network_security_config`, forbidding cleartext network traffic globally and allowing loopback cleartext only for `127.0.0.1` and `localhost`.
- **Hardened Hardware Key Attestation gateway**: `relay/gateway/attest.mjs` enforces constant-time release signer matching (`timingSafeEqual`), non-zero verified boot key checks, hardware-generated sign-only EC P-256 keys, rejection of `allApplications` keys, optional `MIN_APP_VERSION_CODE` enforcement, and single-flight Google trust-root refresh with stale grace window.
- **Bounded relay & vault validation**: `relay/cloudflare/membership.mjs` enforces bounded response reads; `SettingsVault` strictly validates payload structure and 12-byte GCM IVs; `BuildTrust` surfaces compile-time and runtime package/signer trust status cleanly.

### Reliability
- **Atomic cross-process state**: `OperatorService` writes `operator-info.json` atomically via `AtomicFile`, eliminating torn reads between background service and UI processes.
- **Resilient Keystore & startup handling**: `ManagedRpc` caches active aliases and re-reads disk state before re-enrolling on cross-process rotation. `OperatorService` fails fast on HTTP 403 (`ManagedRpc.AuthRejectedException`) so community-signed builds immediately display actionable RPC guidance instead of retrying indefinitely, and gracefully drains worker threads on shutdown.
- **Per-receipt earnings isolation**: `Earnings` isolates per-receipt sync errors and expires persistently unlanded/pruned receipts after 24 failed attempts so stale transactions never stall syncing or waste RPC quota.

### Material 3 Expressive UI (Light & Dark Themes)
- **Full Compose redesign**: Node Command Center, Wallet & Custody Hub, Grouped Settings, Owner (Fund / Withdraw / Deposit QR), NEIRO → SOL Swap, and Listing Receipt screens built in Jetpack Compose Material 3 (`material3:1.5.0`) with automatic Light and OLED-friendly Dark color schemes, `enableEdgeToEdge()`, and tabular numerals (`tnum`).
- **Operator UX**: Live pulsing status indicators, dark-mode-safe white quiet zone for Deposit QR codes, 25% / 50% / 75% / Max quick-fill chips, interactive RPC / Price / Fee Quote / Hardware Signer latency diagnostics, and a one-tap Settings shortcut banner for community builds.

---

## Build, sign, and install your own APK

### Prerequisites
Install JDK 17, Gradle 9.3.1, Android SDK Platform 37.0, Build Tools 36.0.0, Android NDK r28c, and Rust stable with the Android ARM64 target:

```sh
rustup target add aarch64-linux-android --toolchain stable
```

`scripts/build-apk.sh` auto-discovers `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_NDK_ROOT`, `SDK_TOOLS`, and `GRADLE` (including standard Android Studio and Gradle JDK/wrapper locations), and automatically fetches and patches `solana-foundation/kora` at commit `5ab6494af08129a2de878c72aa51deacb40615e6` (reusing `../kora` if already present).

### 1-Command Community Build Flow

1. **Create your own signing keystore** (PKCS12 RSA-3072, `chmod 600`) and print its SHA-256 fingerprint:
   ```sh
   scripts/build-apk.sh --init-keystore ~/npn-community.p12 --community
   ```
2. **Build, sign, verify, and install** your community APK with your own HTTPS Solana mainnet RPC (Helius, Triton, QuickNode, Alchemy, or your own validator):
   ```sh
   scripts/build-apk.sh \
     --keystore ~/npn-community.p12 \
     --community \
     --rpc https://mainnet.helius-rpc.com/?api-key=YOUR_KEY \
     --install
   ```

You can also run both steps in one command:
```sh
scripts/build-apk.sh \
  --init-keystore ~/npn-community.p12 \
  --community \
  --rpc https://mainnet.helius-rpc.com/?api-key=YOUR_KEY \
  --install
```

Useful options:
- `--skip-native` — reuse an already-built `libneiro_seeker.so` for fast UI/APK rebuilds.
- `--pass-env MY_KS_PASS` — supply the keystore password via an environment variable (never passed in command-line arguments or printed to logs; prompts securely when interactive).
- `--package-id com.example.seeker` — customize `applicationId` (`--community` defaults to `com.neiropay.seeker.community` so it installs cleanly side-by-side with the official app).
- `--official-signer <64-char-sha256>` — maintainer flag to pin `BuildConfig.OFFICIAL_SIGNER_SHA256` on official release builds.
- Run `scripts/build-apk.sh --help` for the complete reference.

### Official GitHub signing

On GitHub, open **Actions → Sign Android APK → Run workflow** and select `main`. The build job assembles the unsigned APK. Open the run, review the commit and unsigned APK checksum, then choose **Review deployments → android-release → Approve and deploy**. Download the **NPN-Kora-Seeker** artifact from the completed run and unzip it to get the signed APK. Publishing that APK to a GitHub Release is a separate step.

Only the approval-gated signing job uses the environment secrets. It checks the signed APK against the existing official certificate. For Android-only updates the build can reuse the hash-verified ARM64 library from v0.22.2. Native source, upstream revision or patch changes trigger a native build.

### Maintainer / Manual Gradle & `mobile/package.sh` Flow

You can also use `mobile/build-native.sh` and `mobile/package.sh` directly (supporting Gradle `-P` passthrough flags), or configure an ignored local `signing.properties` file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) for direct `gradle assembleRelease`:

```sh
mobile/build-native.sh
# Set JAVA_HOME, ANDROID_HOME (SDK_TOOLS auto-detected if unset), APK_KEYSTORE, APK_ALIAS, APK_PASS.
mobile/package.sh -PnpnOfficialSignerSha256=<OFFICIAL_CERT_SHA256>
```

The signed and verified APK is written to `mobile/build/NPN-Kora-Seeker.apk`. Updating a funded installation requires the same signing certificate. Always use a separate package ID (such as `com.neiropay.seeker.community`) for builds signed with another key, and never commit keystores or `signing.properties` (both are gitignored).

---

## Free Managed RPC Security Boundary

Community-signed and self-built APKs are first-class citizens on the Neiro Payment Network — they work seamlessly with any HTTPS Solana mainnet RPC provider (Helius, Triton, QuickNode, etc.), configured either at build time via `--rpc` (`BuildConfig.DEFAULT_RPC_URL`) or at runtime under **Settings → Network & RPC**.

To protect the free Managed RPC at `https://rpc.neiropay.app` against quota drain and abuse, `relay/gateway/` supports two explicit deployment modes controlled by `ALLOW_COMMUNITY_BUILDS`:

### Hardware Attestation Baseline (Always Enforced in Both Modes)
On every enrollment, `relay/gateway/attest.mjs` verifies the handset's **Android Hardware Key Attestation** chain against Google's hourly-refreshed trust roots and revocation list and always enforces:

1. **Genuine Seeker hardware**: `attestationIdManufacturer == "Solana Mobile Inc."` and `attestationIdModel == "Seeker"`.
2. **Locked Verified Boot**: Verified Boot state is `Verified`, device is locked, and the 32-byte verified boot key is non-zero.
3. **Hardware-isolated signing key**: Hardware-backed (TEE / StrongBox) EC P-256 sign-only key generated in hardware, with `allApplications` strictly rejected.
4. **Single-app attestation identity**: Exactly one Android package ID and one 32-byte signing certificate digest in `attestationApplicationId`.

### Mode 1: Strict Official-Only (`ALLOW_COMMUNITY_BUILDS=false`, default)
- Enrollment additionally requires the exact official package ID (`com.neiropay.seeker`), a constant-time SHA-256 match against `APP_SIGNER_SHA256`, and optional `MIN_APP_VERSION_CODE`.
- Even if a third-party APK is compiled with `com.neiropay.seeker`, Android's KeyMint/Keymaster hardware embeds the actual signing certificate digest directly into the signed attestation extension — the gateway immediately rejects enrollment with HTTP `403`, and the app directs the operator to configure their own HTTPS mainnet RPC.

### Mode 2: Anti-Drain Open Community Seeker (`ALLOW_COMMUNITY_BUILDS=true`, opt-in)
When a gateway operator opts into `ALLOW_COMMUNITY_BUILDS=true`, community-signed APKs with a valid Android package ID (such as `com.neiropay.seeker.community`) running on **genuine, locked Seeker hardware** can enroll in the `community` tier behind a 4-layer anti-drain defense:

1. **Hardware Seeker gate**: Emulators, rooted/unlocked devices, servers, and bots cannot enroll.
2. **Strict `feePayer === payer` transaction enforcement**: `relay/gateway/policy.mjs` (`txFeePayer`) parses both Solana Legacy and Versioned v0 transactions and enforces `accountKeys[0] === payer` on every `sendTransaction` and `simulateTransaction`, even after listing — preventing anyone from turning the Managed RPC into a general-purpose Solana RPC proxy.
3. **Finalized mainnet listing gate**: Unlisted devices are restricted to minimal bootstrap operations until their signed mainnet SPL Record listing is finalized on-chain.
4. **Two-tier per-device quotas + instant kill-switch**: Host-local SQLite tracks per-device minute, hourly, daily, and heavy-call (`getTransaction`) budgets separately for official vs. community tiers (defaults — Official: 60/min & 500/day unlisted, 180/min, 3,000/hr, 25,000/day & 30 `getTransaction`/min listed; Community: 20/min & 200/day unlisted, 120/min, 1,500/hr, 10,000/day & 15 `getTransaction`/min listed), alongside an optional `UNLISTED_TRAFFIC` IP rate-limit binding for `/challenge` and unlisted traffic. Setting `ALLOW_COMMUNITY_BUILDS=false` immediately invalidates cached community enrollments with HTTP `401`.

---

## Dependencies and verification

The Material Symbols assets come from `google/material-design-icons` at `10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7`. The upstream license is included.

The Gradle build pins Google's Android UI libraries (`material:1.14.0`, `activity-compose:1.13.0`, `material3:1.5.0`). The bundled jars include Mobile Wallet Adapter clientlib and common 2.0.7, nv-websocket-client 2.14, ZXing core 3.5.3, and rustls-platform-verifier Android classes. The Rust revisions are pinned in `mobile/native/Cargo.lock`. The Neiro coin uses the artwork published by the network: [NPN artwork](https://neiropay.com/assets/neiro-official.png).

### Self-host the Seeker relay and RPC gateway

One Node.js 24.2+ process handles the operator WebSockets and the RPC gateway. Each public relay call and socket admission checks device enrollment, revocation and the operator’s finalized listing. The phone signs a fresh challenge scoped to its wallet and relay origin. A missing listing returns 404, and a registry outage returns 503. Idle sockets are rechecked every minute with up to five minutes of grace during a registry outage.

From `relay/`, install with `npm ci`, verify with `npm test`, and launch with `npm start`. Set these variables in the service manager’s private environment:

- `SEEKER_DB` points to a file on persistent local storage writable by the service account. SQLite stores device enrollments, pending challenges, consumed proofs and usage counters. Back up this database. Device session secrets stay in memory.
- `TRITON_MAINNET_RPC` supplies the private Triton mainnet endpoint. `APP_SIGNER_SHA256` supplies the approved Android release certificate digest. The official and community policy settings above still apply, including `MIN_APP_VERSION_CODE`, `ALLOW_COMMUNITY_BUILDS` and per-tier quotas. Optionally set `UNLISTED_IP_RPM` for an additional per-IP bootstrap rate limit.
- `PORT` defaults to 8790 on loopback. The TLS proxy should preserve the Host header, support WebSocket upgrades and overwrite X-Real-IP with the verified client address. Route the relay hostname (default `seeker.neiropay.com`) and the existing gateway paths (`/`, `/challenge`, `/enroll`, `/status` on `rpc.neiropay.app`) to this listener. Keep any unrelated routes at their existing destinations. `OPERATORS` is the comma-separated allowlist for legacy op-* hostnames. `GATEWAY_HOST` and `RELAY_HOST` override the server-side host checks. Existing phones still dial their configured URLs.

Use a single process per relay hostname so requests reach the live operator sockets. On restart, phones reconnect, and enrolled devices can renew RAM-only sessions with their hardware keys. Signs of successful cutover are a real Seeker completing enrollment or renewal, an authenticated operator socket, and a successful mainnet read through the new gateway. An empty SQLite store requires re-enrollment and starts fresh quota counters. When moving a live installation, preserve outstanding quotas or account for that reset, switch traffic only after verifying the new host, then retire the old services and storage to end their usage charges. Changing the source or routing alone does not delete old resources.

### Wallet and listing changes

The operator wallet swaps NEIRO to native SOL using a fixed Raydium AMM v4 pool. The app builds the instructions locally, simulates the quote, and enforces a 0.5% minimum-output tolerance. It returns temporary account rent to the operator in the same transaction. An owner-approved swap is recorded locally before broadcast; a retry sends the identical signed transaction.

Apply settings restarts Kora with the saved configuration. Changes to advertised fee terms require device approval for a registry write. The operator resumes public sponsorship when its finalized listing matches its local policy.

### License

NPN code is MIT licensed. The bundled nv-websocket-client 2.14 and ZXing core 3.5.3 jars use Apache License 2.0. The rustls-platform-verifier Android library is used under Apache License 2.0. Third-party components and artwork retain their original terms. Kora's MIT notice and the bundled third-party license files are included.
