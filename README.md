# NPN Kora for Seeker

Android mainnet Kora operator for the Neiro Payment Network. The handset runs Kora natively, supports recoverable local wallets, Privy and Google Cloud KMS wallets for unattended signing, and exposes authenticated Kora requests through an outbound authenticated WebSocket. All screens use Jetpack Compose Material 3 Expressive with automatic Light and OLED-friendly Dark themes, Google Material Symbols Rounded icons, and an included Quickstart covering funding, listing, operation, and withdrawals.

## Install or update

[Download the signed Android app](https://github.com/bropump/npn-kora-seeker/releases/latest/download/NPN-Kora-Seeker.apk). Only the APK is needed. If NPN is already installed, open **Settings → Software updates → Check for updates**. Install over the existing app to preserve wallets and settings. If Android rejects the signature, keep the installed copy and check that you have the right release.

Starting with 0.30.2, the app shows a wallet review before you install the next update. It records completed encrypted exports on this device. Earlier backups and recovery words saved elsewhere can still appear as unconfirmed. Open **Manage wallets** to check your recovery options.

## Public operator URL

On first launch, paste your provider’s HTTPS URL on **Node** and choose **Verify and save RPC**. Change it later under **Settings → Solana mainnet RPC**. Press **Start**, fund the operator wallet if needed, and confirm the mainnet listing. NPN Kora connects to the NPN relay automatically. Find and copy the installation’s public URL in **Settings → Your listing**. When the phone reconnects after a network change, it uses the same URL. To use a personal address, open **Settings → Public relay → Cloudflare relay**. Accept Cloudflare’s policies, complete the claim in Cloudflare within one hour, then return to NPN Kora. The phone checks the claim with Cloudflare and verifies the relay for this installation. Select **Use relay** when ready to switch the live endpoint. Use **Remove personal relay** in the Cloudflare relay settings to forget a saved relay independently of your RPC. Quick setup creates a separate Cloudflare account for this Worker. Claiming it adds that account to your login. To use a domain in an existing Cloudflare account, deploy the relay in that account. Setup uses the public operator address and does not require an NPN account, a Git provider, or a pasted token.

For your own domain or a self-hosted NPN relay, choose **Settings → Public relay → Custom relay**, enter its public HTTPS address, and select **Verify relay**. All three relay choices have a **Verify relay** button, including the active relay. It checks the public operator route and the WebSocket challenge, and reports whether the operator is online at that address. **Use relay** switches the running operator’s tunnel. Review the new mainnet listing URL on the phone.

## Architecture

### Operator cache

NPN starts Redis 8.12.2 with the foreground operator. No additional installation, account, port forwarding or user-supplied password is needed. Old encrypted sessions and custom policies enable caching on load. The editor keeps user-defined TTLs and comments. Runtime credentials are never written back to the operator policy. Kora handles account and blockhash expiry, including force-refresh for critical reads. Balance and confirmation subscriptions stay live. On Android the selected feed owns the five-second price window. The runtime disables Redis price caching even if imported TOML specifies a different price_ttl. This prevents a second price lifetime and stale quotes across provider switches.

Redis runs as a separate child executable packaged under the app’s native library directory. The private filesystem socket has mode 0600, password authentication and no TCP listener. The service rotates the password on launch and retries unexpected child exits with backoff. The RDB snapshots in the app’s no-backup directory contain cached chain data and may contain counters if usage limits are enabled. These files are unencrypted inside the app sandbox. They are separate from wallet keys and encrypted settings. Kora’s Redis memory threshold is 256 MiB. This is an eviction threshold, not a reservation or process memory cap.

Gradle builds the ARM64 server from a SHA-256 verified tarball using [the Redis build script](mobile/redis/build.sh) and the [Android compatibility patch](mobile/redis/android.patch). Redis has [its own license terms](mobile/assets/Redis-LICENSE.txt). A matching source archive and build instructions should accompany distribution of the modified server. The separate Kora patch permits the private Unix socket transport on Android.

### Performance
- **Batched Solana state refreshes**: `MainActivity` batches operator SOL balance, NEIRO ATA, and SPL Record listing lookups into a single `getMultipleAccounts` RPC round-trip (with graceful fallback) while running `Earnings.sync` concurrently.
- **Cached mainnet verification & rent exemption**: `Chain.checkMainnet()` caches verified mainnet genesis status for 5 minutes (with `Chain.checkMainnetFresh()` for uncached diagnostics) and reuses simple rent estimates for up to 60 seconds per RPC and size. Explicit RPC requests, including finalized rent, always preserve their parameters.
- **Price feed coalescing**: `Engine.priceResponse()` adds a 5-second thread-safe in-memory cache with in-flight request coalescing so bursts of Kora fee quotes and signs share requests to the selected provider.
- **Keep-alive networking & loopback tuning**: `Chain`, `Rpc`, and `Engine` preserve HTTP keep-alive TLS connections on `200 OK` responses. `PeerTls` binds with `SO_REUSEADDR`, `TCP_NODELAY`, backlog 32, and 24 concurrent slots to eliminate restart `BindException` failures.
- **Split relay pools & instant reconnect**: `Relay` separates fast read-only/health calls (4-thread pool) from signing/quote workloads (8-thread pool), applies ±25% reconnect backoff jitter, and wakes immediately on `ConnectivityManager.onAvailable()`.
- **16KB-aligned native engine**: `mobile/build-native.sh` compiles `libneiro_seeker.so` with 16KB ELF page alignment (`-Wl,-z,max-page-size=16384`), symbol stripping, and optimized release builds.

### Security
- **Strict cleartext policy**: `AndroidManifest.xml` replaces global cleartext traffic with `@xml/network_security_config`, forbidding cleartext network traffic globally and allowing loopback cleartext only for `127.0.0.1` and `localhost`.
- **Bounded relay & vault validation**: `relay/cloudflare/membership.mjs` enforces bounded response reads; `SettingsVault` strictly validates payload structure and 12-byte GCM IVs; `BuildTrust` surfaces compile-time and runtime package/signer trust status cleanly.

### Reliability
- **Atomic cross-process state**: `OperatorService` writes `operator-info.json` atomically via `AtomicFile`, eliminating torn reads between background service and UI processes.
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

`scripts/build-apk.sh` auto-discovers `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_NDK_ROOT`, `SDK_TOOLS`, and `GRADLE` (including standard Android Studio and Gradle JDK/wrapper locations), and automatically fetches and patches `solana-foundation/kora` at commit `4f6d706a0073530c9058ca1512120768965eb812` (Kora 3.1.0, with the reviewed Android patch).

### 1-Command Community Build Flow

1. **Create your own signing keystore** (PKCS12 RSA-3072, `chmod 600`) and print its SHA-256 fingerprint:
   ```sh
   scripts/build-apk.sh --init-keystore ~/npn-community.p12 --community
   ```
2. **Build, sign, verify, and install** your community APK, then add your provider URL in **Settings → Solana mainnet RPC**:
   ```sh
   scripts/build-apk.sh \
     --keystore ~/npn-community.p12 \
     --community \
     --install
   ```

You can also run both steps in one command:
```sh
scripts/build-apk.sh \
  --init-keystore ~/npn-community.p12 \
  --community \
  --install
```

Useful options:
- `--skip-native` — reuse an already-built `libneiro_seeker.so` for fast UI/APK rebuilds.
- `--pass-env MY_KS_PASS` — supply the keystore password via an environment variable (never passed in command-line arguments or printed to logs; prompts securely when interactive).
- `--package-id com.example.seeker` — customize `applicationId` (`--community` defaults to `com.neiropay.seeker.community` so it installs cleanly side-by-side with the official app).
- `--official-signer <64-char-sha256>` — maintainer flag to pin `BuildConfig.OFFICIAL_SIGNER_SHA256` on official release builds.
- Run `scripts/build-apk.sh --help` for the complete reference.

### Official GitHub signing

On GitHub, open **Actions → Sign Android APK → Run workflow** and select `main`. The build job assembles the unsigned APK. Open the run, review the commit and unsigned APK checksum, then choose **Review deployments → android-release → Approve and deploy**. Download the **NPN-Kora-Seeker** artifact from the completed run and unzip it to get the signed APK. Select **Publish the verified APK** when starting the workflow to publish it after signing approval.

Only the approval-gated signing job uses the environment secrets. It checks the signed APK against the existing official certificate. The workflow builds the ARM64 engine from the pinned upstream revision and the reviewed Android patch for each release.

### Maintainer / Manual Gradle & `mobile/package.sh` Flow

You can also use `mobile/build-native.sh` and `mobile/package.sh` directly (supporting Gradle `-P` passthrough flags), or configure an ignored local `signing.properties` file (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) for direct `gradle assembleRelease`:

```sh
mobile/build-native.sh
# Set JAVA_HOME, ANDROID_HOME (SDK_TOOLS auto-detected if unset), APK_KEYSTORE, APK_ALIAS, APK_PASS.
mobile/package.sh -PnpnOfficialSignerSha256=<OFFICIAL_CERT_SHA256>
```

The signed and verified APK is written to `mobile/build/NPN-Kora-Seeker.apk`. Updating a funded installation requires the same signing certificate. Always use a separate package ID (such as `com.neiropay.seeker.community`) for builds signed with another key, and never commit keystores or `signing.properties` (both are gitignored).

---

## Price feed

Under **Settings → Price feed**, NPN uses the free `price.neiropay.app` feed. Choose **Jupiter** for guided setup, or open **Add Jupiter key** / **Manage Jupiter key** to manage the credential independently. **Save key** stores it encrypted on this device. **Verify key** checks the entered key with Jupiter, or checks the saved key when the field is empty. Select **Jupiter** to check a NEIRO/SOL quote and switch the running operator to that feed. Switching back to **NPN** keeps the saved key. **Delete key** removes it and switches to NPN if Jupiter was active. Only `api.jup.ag` receives the key.

## Solana RPC requirements

Enter your own HTTPS Solana mainnet endpoint in Settings. Provider keys in the path or query are supported. Android stores the URL in its encrypted settings. Each installation uses its own provider quota. The app checks the mainnet genesis and NEIRO mint before running.

Choose a standard JSON-RPC endpoint that supports account, balance, blockhash and fee reads, simulation, transaction submission, signature status and recent confirmed transaction retrieval. Standard WebSocket `signatureSubscribe` on the corresponding WSS URL speeds up confirmation. The app also polls HTTPS for confirmations. There is no configured minimum credit balance, requests per second, or provider subscription level.

## Dependencies and verification

The Material Symbols assets come from `google/material-design-icons` at `10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7`. The upstream license is included.

The Gradle build pins Google's Android UI libraries (`material:1.14.0`, `activity-compose:1.13.0`, `material3:1.5.0`). The bundled jars include Mobile Wallet Adapter clientlib and common 2.0.7, nv-websocket-client 2.14, ZXing core 3.5.3, and rustls-platform-verifier Android classes. The Rust revisions are pinned in `mobile/native/Cargo.lock`. The Neiro coin uses the artwork published by the network: [NPN artwork](https://neiropay.com/assets/neiro-official.png).

### Self-host the relay

Run `npm ci`, `npm test` and `npm start` in `relay/` behind an HTTPS reverse proxy with WebSocket upgrades enabled. Set `REGISTRY_RPC` to a private HTTPS mainnet connection used by the relay solely to verify signed operator listings. Existing deployments may use `TRITON_MAINNET_RPC`. Set `PORT` to override the loopback port (8790). Operator apps contact their configured provider directly.

### Operator wallets

Open **Wallet → Manage wallets** to create, select, export, or restore a wallet. An in-place update recognizes the original device-bound wallet and keeps its address active. Additional wallets become active only when you choose **Use wallet**. Stop Kora before switching, then start it with your chosen wallet. Balances, pending withdrawals, swaps and listings belong to their respective addresses.

Tap a wallet for its full address and key storage details. Its actions menu includes **Remove from list**. Removed wallets stay on the phone and can be restored to the list. Removing the active wallet requires stopping Kora and leaves the active wallet unselected. To erase a local key, open **Removed wallets**, choose **Delete key permanently**, review the address, and approve with the device credential or biometrics. Deleting a device-bound key is irreversible. Kora checks the configured mainnet RPC for SOL, SPL tokens and an NPN listing before deleting one. Check any other accounts or permissions controlled by the address yourself.

Every new local wallet has 12 BIP-39 recovery words at `m/44'/501'/0'/0'`. Android Keystore holds the AES-256-GCM key that encrypts the local signing material. The signer decrypts it in app memory when needed. Open the wallet menu and authenticate with your biometric or screen lock to show the words or export a passphrase-encrypted `.npn-wallet` file. Keep the words private and store the backup off the phone. Android and the terminal can restore the same address. Older recoverable wallets created without words still support file backup. Original device-bound wallets continue to sign inside their original phone’s secure hardware.

For **Google Cloud KMS**, open **Wallet → Manage wallets → Connect Google Cloud KMS**. The operator owns the Google project and key. NPN has no signing account or credential server. Google performs signing in Cloud KMS. Use a local wallet instead if signing must happen entirely on the device.

1. Choose an enabled **EC_SIGN_ED25519** key. Use a dedicated service account for this device. Grant only `cloudkms.cryptoKeyVersions.viewPublicKey` and `cloudkms.cryptoKeyVersions.useToSign` for this key. An identity with signing rights can authorize spending.
2. Paste the key version resource name or enter project, location, ring, key and version separately. Enter the service account email. Never enter private keys or service account JSON.
3. Choose **Save to Downloads**. Android Keystore generates a device authentication key. Only its public certificate is saved as a PEM file. Open **Google Cloud** and select that account, then **Keys → Add key → Upload existing key**. Upload only the certificate just created by this phone. No shell command is needed. If uploads are disabled by organization policy, keep the policy and choose another wallet or an operator on a server with an attached identity.
4. Return and tap **Verify wallet**. NPN uses temporary Google access tokens held in memory. Solana Keychain verifies the off-chain signature. Confirm the full Solana address before switching.

The certificate is valid for one year. Reopen setup with the same details to renew an expired certificate. Removing a connection hides it. Forgetting it removes the device credential locally. Revoke the uploaded certificate in IAM when retiring the phone. See [Google key uploads](https://cloud.google.com/iam/docs/keys-upload) and [service account security guidance](https://docs.cloud.google.com/iam/docs/best-practices-for-managing-service-account-keys). Google recommends user credentials for general mobile apps. This unattended operator uses a device-bound service credential with the operator's own dedicated account.

For remote signing, choose **Connect Privy** and enter credentials from your own Privy operator project. The Android app verifies a random off-chain challenge, then shows the Solana address for selection. Solana Keychain sends full transactions to Privy for `signTransaction`, and uses `signMessage` for ownership proofs. Permit the operations your operator needs in its Privy wallet policy. Android Keystore protects the saved credentials on the device. Operator wallet backups exclude these credentials. Reconnect using your Privy account on a new device. Forgetting the connection removes its credentials from NPN on this phone. Revoke the authorization in Privy to revoke it at the provider.

### Wallet and listing changes

The operator wallet swaps NEIRO to native SOL using a fixed Raydium AMM v4 pool. The app builds the instructions locally, simulates the quote, and enforces a 0.5% minimum-output tolerance. It returns temporary account rent to the operator in the same transaction. An owner-approved swap is recorded locally before broadcast; a retry sends the identical signed transaction.

Save pricing and Save limits apply only their own fields. Saving while Kora is running restarts it. Saving while stopped keeps it stopped. Changes to advertised fee terms require device approval for a registry write. The operator resumes public sponsorship when its finalized listing matches its local policy.

### License

NPN code is MIT licensed. The bundled nv-websocket-client 2.14 and ZXing core 3.5.3 jars use Apache License 2.0. The rustls-platform-verifier Android library is used under Apache License 2.0. Third-party components and artwork retain their original terms. Kora's MIT notice and the bundled third-party license files are included.

Official builds check GitHub for a newer signed APK when the app opens, at most once per day after a successful check. Settings → Software updates shows the installed app and Kora versions and offers a manual check. Open the downloaded APK and choose Update. Android verifies the signing certificate and preserves the app data. Community builds use their original distributor and signing key.

### Updating an installed app

In **Settings → Software updates**, tap **Update**. On the first update Android may ask you to enable **Allow from this source** for NPN Kora. The app downloads the release, verifies its checksum, package ID, newer version and official signing certificate, then opens Android’s **Update** confirmation. This keeps the operator wallet and settings in place. Older versions can install the signed APK once from the [latest release](https://github.com/bropump/npn-kora-seeker/releases/latest/download/NPN-Kora-Seeker.apk) to get the built-in updater.
