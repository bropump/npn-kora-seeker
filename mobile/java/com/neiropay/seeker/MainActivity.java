package com.neiropay.seeker;

import android.app.ActivityManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends androidx.appcompat.app.AppCompatActivity {
    private SharedPreferences prefs;
    private MainScreenState uiState;
    private static final long BALANCE_REFRESH_MS = 120_000L;
    private boolean readingBalance;
    private String publishedUrl;
    private long nextBalance;
    private boolean autoSetup;
    private boolean wasRunning;
    private boolean setupNeedsSol;
    private String secret = "";
    private String advanced = "";
    private JSONObject saved = new JSONObject();
    private boolean starting, stopRequested, restartForSettings;
    private long runChange;
    private boolean polling = false, resumed = false, verifying = false;
    private boolean checkingReceipt;
    private long nextReceiptCheck;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();

    private void refreshSoon() { nextBalance = 0; }

    private String defaultRpc() {
        String rpc = BuildTrust.defaultRpc(this);
        return (rpc == null || rpc.isEmpty()) ? Chain.DEFAULT_RPC : rpc;
    }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        stopRequested = b != null && b.getBoolean("stopRequested");
        restartForSettings = b != null && b.getBoolean("restartForSettings");
        prefs = getSharedPreferences("settings", MODE_PRIVATE);
        prefs.edit().remove("wallet").remove("withdrawAddress").remove("payoutKey").apply();
        getSharedPreferences("wallet-association", 0).edit().clear().apply();

        String settingsError = "";
        try {
            saved = SettingsVault.load(prefs);
        } catch (Exception e) {
            settingsError = "Could not read saved settings. Review the fields before starting.";
        }
        if (!saved.has("mainnetSchema") && saved.length() > 0) {
            saved = new JSONObject();
            settingsError = "Update applied. Review your mainnet RPC and operator policy before starting.";
        }
        if (!saved.has("rpcChosen") && "https://api.mainnet-beta.solana.com".equals(saved.optString("rpc"))) {
            try {
                saved.put("rpc", defaultRpc());
                SettingsVault.save(prefs, saved);
            } catch (Exception e) {
                settingsError = "Could not save RPC settings.";
            }
        }
        secret = saved.optString("peer", "");
        advanced = saved.optString("advanced", "");

        uiState = new MainScreenState();
        uiState.setOfficialRelease(BuildTrust.isOfficialRelease(this));
        uiState.setCustomPackage(BuildTrust.isCustomPackage(this));
        uiState.setSelectedTab(b == null ? 0 : b.getInt("tab", 0));

        String initialRpc = savedRpc();
        uiState.setSavedRpcUrl(initialRpc);
        uiState.setRpcInput(initialRpc);
        uiState.setRelayInput(Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN)));
        uiState.setCustomToml(advanced);

        String savedMode = prefs.getString("priceMode", "margin");
        uiState.setPriceMode("fixed".equals(savedMode) || "free".equals(savedMode) ? savedMode : "margin");
        uiState.setMarginPercent(prefs.getString("margin", "50"));
        uiState.setFixedNeiro(prefs.getString("fixedNeiro", "1"));
        uiState.setStrictFee(prefs.getBoolean("strictFee", true));

        String oldCap = prefs.getString("cap", "100000");
        String solLimit = prefs.getString("capSol", null);
        if (solLimit == null) {
            try {
                solLimit = TransferQuote.units(Long.parseLong(oldCap), 9);
            } catch (NumberFormatException e) {
                solLimit = "0.0001";
            }
        }
        uiState.setCapSol(solLimit);
        uiState.setRateLimit(prefs.getString("rate", "10"));

        JSONObject initialInfo = operatorInfo();
        String initialPayer = initialInfo.optString("payer");
        uiState.setPayerAddress(initialPayer);
        uiState.setStorageProtection(initialInfo.optString("storage"));
        uiState.setWalletCreated(!initialPayer.isEmpty());

        MainScreen.attach(this, uiState, new MainScreenCallbacks() {
            @Override public void onStartNode() { autoSetup = true; startNode(false); }
            @Override public void onStopNode() { stopNode(); }
            @Override public void onSetupAction() { if (setupNeedsSol) openMoney(true); else openListing(false); }
            @Override public void onFundSol() { openMoney(true); }
            @Override public void onWithdraw() { openMoney(false); }
            @Override public void onOpenSwap() {
                if (operatorInfo().optString("payer").isEmpty()) {
                    note("Start the operator to create its wallet first.");
                    return;
                }
                startActivity(new Intent(MainActivity.this, SwapActivity.class));
            }
            @Override public void onOpenDepositQr() {
                if (operatorInfo().optString("payer").isEmpty()) {
                    note("Start the operator to create its wallet first.");
                    return;
                }
                startActivity(new Intent(MainActivity.this, OwnerActivity.class)
                    .putExtra("fund", true)
                    .putExtra("depositOnly", true));
            }
            @Override public void onRefreshBalances() { balance(); }
            @Override public void onCopyUrl() { copy("Operator URL", operatorInfo().optString("url")); }
            @Override public void onOpenReceipt() {
                startActivity(new Intent(MainActivity.this, ListingActivity.class).putExtra("receipt", true));
            }
            @Override public void onLeaveNetwork() { openListing(true); }
            @Override public void onCopyAddress() { copy("Operator deposit address", operatorInfo().optString("payer")); }
            @Override public void onCopyActivePayer() { copyActivePayer(); }
            @Override public void onVerifyMainnet() { verifyMainnet(); }
            @Override public void onCheckRpc() { checkRpc(); }
            @Override public void onCheckPrice() { checkPrice(); }
            @Override public void onTestFeeQuote() { quote(); }
            @Override public void onTestDevice() { checkDevice(); }
            @Override public void onOpenBatterySettings() {
                startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
            @Override public void onCopyAiBrief() {
                copy("Operator brief",
                    "Use the Neiro Payment Network operator guide at https://github.com/bropump/neiro-payment-network and the published Bunny Kora template. "
                        + "Help me configure a Seeker operator on Solana mainnet. Ask which programs to sponsor. "
                        + "My pricing mode is " + uiState.getPriceMode() + ", the transaction limit is " + uiState.getCapSol() + " SOL, and the request limit is " + uiState.getRateLimit() + " per second. "
                        + "Return Kora 3.0 TOML with Jupiter pricing and the canonical NEIRO mint " + Chain.NEIRO + ". "
                        + "Explain the fee-payer permissions. I enter RPC credentials locally on my phone.");
            }
            @Override public void onOpenTomlEditor() {
                try {
                    uiState.setTomlDraft(config());
                    uiState.setTomlEditorOpen(true);
                } catch (Exception e) {
                    note(e.getMessage());
                }
            }
            @Override public void onApplyToml(String toml) {
                advanced = toml == null ? "" : toml;
                uiState.setCustomToml(advanced);
                note("Custom TOML selected. Apply settings or start Kora to activate.");
            }
            @Override public void onResetTomlToForm() {
                advanced = "";
                prefs.edit().remove("advanced").apply();
                uiState.setCustomToml("");
                note("Form settings selected.");
            }
            @Override public void onConfirmBunnyPreset() {
                try (InputStream in = getAssets().open("bunny.toml")) {
                    String preset = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    uiState.setTomlDraft(preset);
                    uiState.setTomlEditorOpen(true);
                } catch (Exception e) {
                    note("Unable to load the operator template.");
                }
            }
            @Override public void onApplySettings() {
                uiState.setSelectedTab(0);
                autoSetup = true;
                startNode(true);
            }
            @Override public void onResetBuiltInRpc() {
                if (BuildTrust.isOfficialRelease(MainActivity.this)) {
                    uiState.setRpcInput(ManagedRpc.URL);
                    note("RPC reset. Tap Apply settings to use it.");
                }
            }
            @Override public void onTabSelected(int index) {
                if (index == 0 || index == 1) refreshActivity(false);
            }
            @Override public void onRefreshActivity() {
                refreshActivity(true);
            }
            @Override public void onOpenTx(String signature) {
                if (signature == null || signature.isEmpty()) return;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://orbmarkets.io/tx/" + signature)));
                } catch (Exception e) {
                    note("Unable to open transaction link.");
                }
            }
            @Override public void onCopySignature(String signature) {
                copy("Transaction signature", signature);
            }
        });

        if (!settingsError.isEmpty()) note(settingsError);
        refreshActivity(false);
    }

    private void openListing(boolean leave) {
        startActivity(new Intent(this, ListingActivity.class).putExtra("leave", leave).putExtra("automatic", true));
    }

    private void openMoney(boolean fund) {
        if (operatorInfo().optString("payer").isEmpty()) {
            if (fund) {
                uiState.setSelectedTab(0);
                autoSetup = true;
                startNode(false);
            } else {
                note("Start the operator to create its wallet first.");
            }
            return;
        }
        if (fund) autoSetup = true;
        startActivity(new Intent(this, OwnerActivity.class).putExtra("fund", fund).putExtra("treasury", ""));
    }

    private String savedRpc() {
        String fallback = defaultRpc();
        String value = saved.optString("rpc", fallback);
        if (value == null || value.isEmpty()) return fallback;
        return "https://api.mainnet-beta.solana.com".equals(value) && !saved.has("rpcChosen") ? fallback : value;
    }

    private void note(String s) {
        if (s != null && !s.isEmpty()) uiState.postSnackbar(s);
    }

    static String base58(byte[] input) {
        String alphabet = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";
        BigInteger x = new BigInteger(1, input), b = BigInteger.valueOf(58);
        StringBuilder out = new StringBuilder();
        while (x.signum() > 0) {
            BigInteger[] qr = x.divideAndRemainder(b);
            out.append(alphabet.charAt(qr[1].intValue()));
            x = qr[0];
        }
        for (byte v : input) {
            if (v != 0) break;
            out.append('1');
        }
        return out.reverse().toString();
    }

    private String priceToml() {
        String mode = uiState.getPriceMode();
        String head = "type = \"" + mode + "\"";
        if ("free".equals(mode)) return head;
        if ("fixed".equals(mode)) {
            long raw = PriceForm.units(uiState.getFixedNeiro(), 6, "Enter a positive NEIRO fee with up to six decimal places.");
            return head + "\namount = " + raw + "\ntoken = \"" + Chain.NEIRO + "\"\nstrict = " + uiState.getStrictFee();
        }
        BigDecimal value;
        try {
            value = new BigDecimal(uiState.getMarginPercent().trim());
            if (value.signum() < 0 || !Double.isFinite(value.doubleValue())) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Enter a nonnegative markup percentage.");
        }
        return head + "\nmargin = " + value.movePointLeft(2).stripTrailingZeros().toPlainString();
    }

    private String config() throws Exception {
        if (!advanced.isEmpty()) return advanced;
        String price = priceToml();
        long c = PriceForm.units(uiState.getCapSol(), 9, "Enter a positive SOL limit with up to nine decimal places.");
        long r = PriceForm.units(uiState.getRateLimit(), 0, "Enter a positive whole number of requests per second.");
        try (InputStream in = getAssets().open("priced.toml");
             BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = reader.readLine()) != null) {
                if (l.equals("type = \"margin\"")) l = price;
                if (l.startsWith("margin = ")) continue;
                if (l.startsWith("max_allowed_lamports = ")) l = "max_allowed_lamports = " + c;
                if (l.startsWith("rate_limit = ")) l = "rate_limit = " + r;
                if (l.startsWith("global_rate_limit = ")) l = "global_rate_limit = " + r;
                sb.append(l).append('\n');
            }
            return sb.toString();
        }
    }

    private void stopNode() {
        stopRequested = true;
        starting = false;
        autoSetup = false;
        runChange++;
        uiState.setStatusHeadline("Stopping…");
        uiState.setStatusSubtitle("Disconnecting your operator.");
        uiState.setRunningLive(false);
        uiState.setTransitioning(true);
        uiState.setStopEnabled(false);
        uiState.setSetupActionLabel("");
        try {
            startService(new Intent(this, OperatorService.class).setAction(OperatorService.STOP));
        } catch (RuntimeException e) {
            stopRequested = false;
            note("Couldn’t stop the operator. Try again.");
        }
    }

    private void startNode(boolean apply) {
        if (stopRequested || starting) return;
        try {
            String endpoint = uiState.getRpcInput().trim();
            Chain.requireHttps(endpoint);
            String relayOrigin = Relay.origin(uiState.getRelayInput().trim());
            if (relayOrigin.isEmpty()) relayOrigin = Relay.DEFAULT_ORIGIN;
            String previous = Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN));
            boolean sharedRoutes = relayOrigin.equals(Relay.DEFAULT_ORIGIN)
                || (!relayOrigin.equals(Relay.LEGACY_ORIGIN) && (!relayOrigin.equals(previous) || saved.optBoolean("sharedRoutes", !saved.has("relay"))));
            String cfg = config();
            if (secret.isEmpty()) {
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                secret = Base64.encodeToString(random, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            }
            saved.put("rpcChosen", true)
                .put("publicPayments", false)
                .put("relay", relayOrigin).put("sharedRoutes", sharedRoutes)
                .put("mainnetSchema", 1)
                .put("rpc", endpoint)
                .put("advanced", advanced)
                .put("peer", secret);
            SettingsVault.save(prefs, saved);
            uiState.setSavedRpcUrl(endpoint);

            if (advanced.isEmpty()) {
                prefs.edit()
                    .putString("capSol", uiState.getCapSol())
                    .putString("rate", uiState.getRateLimit())
                    .putString("priceMode", uiState.getPriceMode())
                    .putString("margin", uiState.getMarginPercent())
                    .putString("fixedNeiro", uiState.getFixedNeiro())
                    .putBoolean("strictFee", uiState.getStrictFee())
                    .apply();
            }
            if (apply && servicePresent()) {
                stopNode();
                restartForSettings = true;
                note("Applying your settings…");
                return;
            }
            Intent i = new Intent(this, OperatorService.class)
                .putExtra("publicPayments", false)
                .putExtra("relay", relayOrigin).putExtra("sharedRoutes", sharedRoutes)
                .putExtra("rpc", endpoint)
                .putExtra("jupiter", "")
                .putExtra("config", cfg)
                .putExtra("token", secret);
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 23);
            }
            runChange++;
            long change = runChange;
            startForegroundService(i);
            starting = true;
            ui.postDelayed(() -> { if (runChange == change) starting = false; }, 3500);
            uiState.setStatusHeadline("Starting…");
            uiState.setStatusSubtitle("Connecting to mainnet.");
            uiState.setTransitioning(true);
            uiState.setStartEnabled(false);
        } catch (Exception e) {
            note(e.getMessage());
        }
    }

    private JSONObject operatorInfo() {
        try {
            JSONObject info = new JSONObject(new String(Files.readAllBytes(new File(getFilesDir(), "operator-info.json").toPath()), StandardCharsets.UTF_8));
            return OperatorKey.MAINNET.equals(info.optString("genesis")) ? info : new JSONObject();
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void copyActivePayer() {
        if (!uiState.getStopEnabled()) {
            note("Start Kora on the intended network before copying a verified fee-payer address.");
            return;
        }
        String token = secret;
        io.execute(() -> {
            try {
                String active = Rpc.call("getPayerSigner", token, 2500).getString("signer_address");
                if (!active.equals(operatorInfo().optString("payer"))) throw new IOException("Fee payer changed");
                ui.post(() -> { if (uiState.getStopEnabled()) copy("Fee payer", active); });
            } catch (Exception e) {
                ui.post(() -> note("Could not verify the active fee payer."));
            }
        });
    }

    private void copy(String label, String value) {
        if (value == null || value.isEmpty()) {
            note("Start Kora first.");
            return;
        }
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label, value));
        note("Copied " + label.toLowerCase(Locale.ROOT) + ".");
    }

    private void balance() {
        refreshSoon();
        if (servicePresent()) startService(new Intent(this, OperatorService.class).setAction(OperatorService.RECHECK));
        if (operatorInfo().optString("payer").isEmpty()) {
            uiState.setRefreshingBalances(false);
            return;
        }
        readBalance(true);
    }

    private void refreshActivity(boolean syncChain) {
        String pub = operatorInfo().optString("payer");
        if (pub.isEmpty()) {
            uiState.setAnalyticsSnapshot(null);
            uiState.setRefreshingActivity(false);
            return;
        }
        if (syncChain) uiState.setRefreshingActivity(true);
        String endpoint = savedRpc();
        io.execute(() -> {
            Earnings.AnalyticsSnapshot snap = null;
            try {
                Earnings tracker = Earnings.get(MainActivity.this);
                if (syncChain) {
                    try { tracker.sync(endpoint, pub); } catch (Exception ignored) {}
                }
                snap = tracker.snapshot(pub);
            } catch (Exception ignored) {}
            final Earnings.AnalyticsSnapshot result = snap;
            ui.post(() -> {
                if (isDestroyed() || !pub.equals(operatorInfo().optString("payer"))) return;
                uiState.setRefreshingActivity(false);
                if (result != null) uiState.setAnalyticsSnapshot(result);
            });
        });
    }

    private static boolean verifyRecordSignature(byte[] address, byte[] recordBytes, byte[] raw, int n) throws Exception {
        if (n <= 0 || 107 + n > raw.length) return false;
        for (int i = 107 + n; i < raw.length; i++) if (raw[i] != 0) return false;
        byte[] prefix = Base64.decode("MCowBQYDK2VwAyEA", Base64.DEFAULT);
        byte[] spki = Arrays.copyOf(prefix, 44);
        System.arraycopy(address, 0, spki, 12, 32);
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki)));
        verifier.update(Listing.bytes("NEIRO069-MSG1\0"));
        verifier.update(recordBytes);
        verifier.update(Listing.key(OperatorKey.MAINNET));
        verifier.update(raw, 43, n);
        return verifier.verify(raw, 43 + n, 64);
    }

    private void readBalance(boolean userPull) {
        JSONObject info = operatorInfo();
        String pub = info.optString("payer");
        String endpoint = savedRpc();
        String credential = secret;
        if (pub.isEmpty()) {
            if (userPull) uiState.setRefreshingBalances(false);
            return;
        }
        if (readingBalance) {
            if (userPull) uiState.setRefreshingBalances(true);
            return;
        }
        readingBalance = true;
        if (userPull) uiState.setRefreshingBalances(true);
        nextBalance = SystemClock.elapsedRealtime() + BALANCE_REFRESH_MS;

        io.execute(() -> {
            String sol = "Unavailable", held = "Unavailable", earned = "Unavailable";
            Boolean listed = null;
            String verifiedUrl = "";

            // Run Earnings.sync concurrently with the batched account query
            Future<String> earnedFuture = io.submit(() -> {
                try {
                    Earnings tracker = Earnings.get(MainActivity.this);
                    tracker.sync(endpoint, pub);
                    return tracker.display(pub) + " NEIRO";
                } catch (Exception ignored) {
                    return "Unavailable";
                }
            });

            boolean batchedOk = false;
            try {
                Chain.checkMainnet(endpoint);
                byte[] payerBytes = Listing.key(pub);
                String ata = Engine.feeAddress(payerBytes);
                Listing entry = new Listing(this, endpoint, info.optString("url"), credential, pub);

                JSONArray keys = new JSONArray().put(pub).put(ata).put(entry.record);
                JSONObject opts = new JSONObject().put("encoding", "base64").put("commitment", "confirmed");
                JSONArray accounts = ((JSONObject) Chain.call(endpoint, "getMultipleAccounts", new JSONArray().put(keys).put(opts))).getJSONArray("value");

                if (accounts.length() == 3) {
                    // 0: SOL balance
                    long lamports = accounts.isNull(0) ? 0L : accounts.getJSONObject(0).getLong("lamports");
                    sol = TransferQuote.units(lamports, 9) + " SOL";

                    // 1: NEIRO SPL Token ATA
                    if (accounts.isNull(1)) {
                        held = "0 NEIRO";
                    } else {
                        JSONObject ataAcct = accounts.getJSONObject(1);
                        byte[] ataRaw = Base64.decode(ataAcct.getJSONArray("data").getString(0), Base64.DEFAULT);
                        byte[] expectedMint = Listing.key(Chain.NEIRO);
                        if (Chain.TOKEN_PROGRAM.equals(ataAcct.optString("owner"))
                            && ataRaw.length == 165
                            && ataRaw[108] == 1
                            && Arrays.equals(expectedMint, Arrays.copyOfRange(ataRaw, 0, 32))
                            && Arrays.equals(payerBytes, Arrays.copyOfRange(ataRaw, 32, 64))) {
                            byte[] amtBe = new byte[8];
                            for (int i = 0; i < 8; i++) amtBe[7 - i] = ataRaw[64 + i];
                            long rawNeiro = new BigInteger(1, amtBe).longValueExact();
                            held = TransferQuote.units(rawNeiro, 6) + " NEIRO";
                        } else {
                            held = TransferQuote.units(TransferQuote.operatorNeiro(endpoint, pub), 6) + " NEIRO";
                        }
                    }

                    // 2: Listing Record PDA
                    if (accounts.isNull(2)) {
                        listed = false;
                    } else {
                        JSONObject recAcct = accounts.getJSONObject(2);
                        if (Listing.PROGRAM.equals(recAcct.optString("owner")) && !recAcct.optBoolean("executable")) {
                            byte[] raw = Base64.decode(recAcct.getJSONArray("data").getString(0), Base64.DEFAULT);
                            if (raw.length == 733 && raw[0] == 1 && Arrays.equals(entry.address, Arrays.copyOfRange(raw, 1, 33))) {
                                listed = recAcct.getLong("lamports") > 0;
                                int n = (raw[41] & 255) | ((raw[42] & 255) << 8);
                                try {
                                    if (Arrays.equals(Listing.bytes("NEIRO069"), Arrays.copyOfRange(raw, 33, 41))
                                        && verifyRecordSignature(entry.address, entry.recordBytes, raw, n)) {
                                        JSONObject body = new JSONObject(new String(raw, 43, n, StandardCharsets.UTF_8));
                                        boolean valid = (body.optInt("v") == 6 || body.optInt("v") == 5)
                                            && entry.url.equals(body.optString("url"))
                                            && pub.equals(body.optString("operator"))
                                            && pub.equals(body.optString("payment"))
                                            && OperatorKey.MAINNET.equals(body.optString("genesis"))
                                            && Chain.NEIRO.equals(body.optString("mint"));
                                        if (valid) verifiedUrl = entry.url;
                                    }
                                } catch (Exception ignored) {}
                            }
                        }
                    }
                    batchedOk = true;
                }
            } catch (Exception ignored) {}

            // Fallback to individual RPC calls if batched query failed
            if (!batchedOk) {
                try {
                    Chain.checkMainnet(endpoint);
                    long lamports = ((JSONObject) Chain.call(endpoint, "getBalance",
                        new JSONArray().put(pub).put(new JSONObject().put("commitment", "confirmed")))).getLong("value");
                    sol = TransferQuote.units(lamports, 9) + " SOL";
                    held = TransferQuote.units(TransferQuote.operatorNeiro(endpoint, pub), 6) + " NEIRO";
                } catch (Exception ignored) {}
                try {
                    Listing entry = new Listing(this, endpoint, info.optString("url"), credential, pub);
                    listed = entry.closePreview() > 0;
                    if (entry.hasPublishedUrl) verifiedUrl = entry.url;
                } catch (Exception ignored) {}
            }

            try {
                earned = earnedFuture.get(15, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {}

            final String solText = sol, heldText = held, earnedText = earned;
            final Boolean canLeave = listed;
            final String chainUrl = verifiedUrl;
            ui.post(() -> {
                readingBalance = false;
                uiState.setRefreshingBalances(false);
                if (isDestroyed() || !pub.equals(operatorInfo().optString("payer"))) return;
                uiState.setSolBalance(solText);
                uiState.setNeiroEarned(earnedText);
                uiState.setNeiroWithdrawable(heldText);
                uiState.setPayerAddress(pub);
                uiState.setStorageProtection(info.optString("storage"));
                if (canLeave != null) {
                    publishedUrl = chainUrl;
                    uiState.setCanLeave(canLeave);
                }
                refreshActivity(false);
            });
        });
    }

    private void refreshReceipt(JSONObject info) {
        long now = SystemClock.elapsedRealtime();
        if (checkingReceipt || now < nextReceiptCheck) return;
        checkingReceipt = true;
        nextReceiptCheck = now + 3500;
        String endpoint = savedRpc(), credential = secret;
        io.execute(() -> {
            boolean complete = false;
            try {
                Listing entry = new Listing(this, endpoint, info.optString("url"), credential, info.getString("payer"));
                entry.recover(false);
                complete = !entry.journal.contains("pending");
            } catch (Exception ignored) {}
            final boolean refreshed = complete;
            ui.post(() -> {
                checkingReceipt = false;
                if (isDestroyed() || !resumed || !refreshed) return;
                refreshSoon();
                if (servicePresent()) startService(new Intent(this, OperatorService.class).setAction(OperatorService.RECHECK));
            });
        });
    }

    private boolean servicePresent() {
        for (ActivityManager.RunningServiceInfo service : getSystemService(ActivityManager.class).getRunningServices(32)) {
            if (OperatorService.class.getName().equals(service.service.getClassName())) return true;
        }
        return false;
    }

    private void checkDevice() {
        String endpoint = uiState.getRpcInput().trim();
        uiState.setDiagDevice(new DiagResult(DiagStatus.Running, "Checking mainnet and hardware signer…", -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            String stage = "mainnet connection";
            boolean ok = false;
            String result;
            try {
                long slot = Chain.checkMainnetFresh(endpoint);
                stage = "device signer";
                OperatorKey key = new OperatorKey(OperatorKey.MAINNET);
                byte[] challenge = "NeiroPay device readiness check".getBytes(StandardCharsets.UTF_8);
                byte[] signature = key.sign(challenge);
                KeyStore store = KeyStore.getInstance("AndroidKeyStore");
                store.load(null);
                Signature verify = Signature.getInstance("Ed25519");
                verify.initVerify(store.getCertificate("neiropay.payer.v1." + OperatorKey.MAINNET));
                verify.update(challenge);
                if (!verify.verify(signature)) throw new IOException("Device signature did not verify");
                ok = true;
                result = "Mainnet slot " + slot + " · NEIRO verified · Ed25519 signer OK";
            } catch (Exception e) {
                result = "Failed at " + stage + " · " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String v = result;
            ui.post(() -> uiState.setDiagDevice(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, v, ms)));
        });
    }

    private void verifyMainnet() {
        String endpoint = uiState.getRpcInput().trim();
        uiState.setVerifyMainnetResult(new DiagResult(DiagStatus.Running, "Checking mainnet and NEIRO mint…", -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String value;
            try {
                long slot = Chain.checkMainnetFresh(endpoint);
                ok = true;
                value = "Mainnet verified · NEIRO mint (6 dec) · slot " + slot;
            } catch (ManagedRpc.AuthRejectedException rejected) {
                value = ManagedRpc.AuthRejectedException.MESSAGE;
            } catch (Exception e) {
                value = e instanceof IllegalArgumentException ? e.getMessage() : "Unable to verify mainnet. Check your RPC and connection.";
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String result = value;
            ui.post(() -> uiState.setVerifyMainnetResult(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, result, ms)));
        });
    }

    private void checkPrice() {
        uiState.setDiagPrice(new DiagResult(DiagStatus.Running, "Querying price.neiropay.app…", -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String value;
            try {
                value = Engine.priceCheck(getApplicationContext());
                ok = true;
            } catch (Exception e) {
                value = "Price service unavailable. Try again.";
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String result = value;
            ui.post(() -> uiState.setDiagPrice(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, result, ms)));
        });
    }

    private void quote() {
        if (!wasRunning) {
            note("Start Kora before requesting a quote.");
            return;
        }
        String token = secret;
        uiState.setDiagQuote(new DiagResult(DiagStatus.Running, "Simulating NEIRO fee quote…", -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String value;
            try {
                JSONObject signer = Rpc.call("getPayerSigner", token, 5000);
                String payer = signer.getString("signer_address");
                String hash = Rpc.call("getBlockhash", token, 10000).getString("blockhash");
                // Unsigned, read-only quote for a no-op compute-budget instruction. Never submitted.
                byte[] pk = Listing.key(payer), program = Listing.key("ComputeBudget111111111111111111111111111111");
                ByteArrayOutputStream tx = new ByteArrayOutputStream();
                tx.write(1);
                tx.write(new byte[64]);
                tx.write(new byte[]{1, 0, 1, 2});
                tx.write(pk);
                tx.write(program);
                tx.write(Listing.key(hash));
                tx.write(new byte[]{1, 1, 0, 5, 2, 0x20, 0x4e, 0, 0});
                JSONObject params = new JSONObject()
                    .put("transaction", Listing.b64(tx.toByteArray()))
                    .put("fee_token", Chain.NEIRO)
                    .put("signer_key", payer);
                JSONObject req = new JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "estimateTransactionFee")
                    .put("params", params);
                JSONObject res = Rpc.forward(req, token, 25000);
                if (res.has("error")) {
                    String reason = res.getJSONObject("error").optString("message").toLowerCase(Locale.ROOT);
                    if (reason.contains("accountnotfound") || reason.contains("insufficient") || reason.contains("no record of a prior credit")) {
                        throw new IOException("Mainnet simulation needs a funded fee payer.");
                    }
                    if (reason.contains("rate limit") || reason.contains("429")) {
                        throw new IOException("Pricing or RPC rate limit. Retry shortly.");
                    }
                    throw new IOException("Kora could not price the sample. Check funding, pricing and RPC.");
                }
                JSONObject q = res.getJSONObject("result");
                if (!payer.equals(q.getString("signer_pubkey"))) throw new IOException("Fee payer changed");
                ok = true;
                value = new BigDecimal(q.getString("fee_in_token")).movePointLeft(6).stripTrailingZeros().toPlainString()
                    + " NEIRO · " + q.getLong("fee_in_lamports") + " lamports (read-only)";
            } catch (Exception e) {
                value = "Quote unavailable · " + (e instanceof IOException ? e.getMessage() : "check the node and retry");
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String result = value;
            ui.post(() -> uiState.setDiagQuote(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, result, ms)));
        });
    }

    private void checkRpc() {
        if (verifying) return;
        verifying = true;
        uiState.setDiagRpc(new DiagResult(DiagStatus.Running, "Requesting blockhash through Kora…", -1L));
        String token = secret;
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String result;
            try {
                result = "Blockhash " + Rpc.call("getBlockhash", token, 15000).getString("blockhash");
                ok = true;
            } catch (Exception e) {
                result = "RPC check failed · " + e.getMessage();
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String v = result;
            ui.post(() -> {
                verifying = false;
                uiState.setDiagRpc(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, v, ms));
            });
        });
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!resumed) return;
            if (!polling) {
                polling = true;
                String token = secret;
                long change = runChange;
                io.execute(() -> {
                    String version = null, file = "";
                    try { version = Rpc.call("getVersion", token, 800).getString("version"); } catch (Exception ignored) {}
                    try { file = new String(Files.readAllBytes(OperatorService.statusFile(MainActivity.this).toPath()), StandardCharsets.UTF_8); } catch (Exception ignored) {}
                    final String v = version, f = file;
                    ui.post(() -> {
                        polling = false;
                        if (!resumed || change != runChange) return;
                        boolean present = servicePresent();
                        if (!present) {
                            stopRequested = false;
                            if (restartForSettings) {
                                restartForSettings = false;
                                autoSetup = true;
                                startNode(false);
                                return;
                            }
                        }
                        boolean stopping = present && (stopRequested || (f.equals("Stopped") && !starting));
                        boolean runningService = present && !stopping && f.equals("Running");
                        boolean ok = runningService && v != null;
                        boolean waiting = present && !stopping && (f.startsWith("Starting") || f.startsWith("Waiting"));

                        JSONObject info = operatorInfo();
                        String url = info.optString("url"), member = "", link = "";
                        try {
                            member = new String(Files.readAllBytes(new File(getFilesDir(), "membership-status").toPath()), StandardCharsets.UTF_8);
                            link = new String(Files.readAllBytes(new File(getFilesDir(), "relay-status").toPath()), StandardCharsets.UTF_8);
                        } catch (Exception ignored) {}

                        boolean connected = ok && link.equals("Connected");
                        boolean needsSol = member.startsWith("Fund SOL");
                        boolean repair = member.startsWith("Set up NEIRO");
                        boolean ready = member.startsWith("Ready to list") || repair;
                        boolean listed = member.startsWith("Listed");

                        SharedPreferences receipts = getSharedPreferences("listing-" + info.optString("payer"), MODE_PRIVATE);
                        boolean pending = receipts.contains("pending");
                        if (pending) refreshReceipt(info);
                        String last = receipts.getString("last", "");
                        boolean joined = last.startsWith("Listing transaction finalized") && ready
                            && System.currentTimeMillis() - receipts.getLong("finalizedAt", 0) < 30000;

                        uiState.setShowReceiptButton(pending || !last.isEmpty());
                        uiState.setReceiptButtonLabel(pending ? "Pending" : "Receipt");

                        boolean showUrl = !url.isEmpty() && ((ok && listed) || url.equals(publishedUrl));
                        boolean startupFailed = f.startsWith("Startup failed");

                        String headline = stopping ? "Stopping…"
                            : !ok ? (waiting ? "Starting…" : runningService ? "Checking…" : startupFailed ? "Unable to start" : showUrl ? "Offline" : "Stopped")
                            : listed ? (connected ? "Running" : link.equals("Reconnecting") ? "Reconnecting…" : "Connecting…")
                            : pending ? "Submitted"
                            : joined ? "Listed"
                            : needsSol ? "Needs SOL"
                            : repair ? "Setup needed"
                            : ready ? "Setup needed"
                            : "Checking…";

                        String hint = stopping ? "Disconnecting."
                            : !ok ? (waiting ? "Connecting to mainnet." : runningService ? "Waiting for Kora." : startupFailed ? f : showUrl ? "Start to serve payments." : "Start to go online.")
                            : listed ? (connected ? "Accepting payments." : "Connecting operator URL.")
                            : pending ? "Check receipt for confirmation."
                            : joined ? "Checking operator listing."
                            : needsSol ? member.replace("Fund SOL · ", "")
                            : repair ? "Create your NEIRO fee account."
                            : ready ? "Review rent and network fee to join."
                            : "Checking mainnet listing.";

                        if (ok) starting = false;
                        else if (starting && !startupFailed) headline = "Starting…";

                        uiState.setStatusHeadline(headline);
                        uiState.setStatusSubtitle(hint);
                        uiState.setRunningLive(ok && listed && connected);
                        uiState.setTransitioning(stopping || waiting || starting || (runningService && !ok) || (ok && listed && !connected) || (ok && !listed && !pending && !joined && !needsSol && !ready));
                        uiState.setErrorState(startupFailed && !ok);

                        uiState.setListingUrl(url);
                        uiState.setShowListingUrl(showUrl);
                        uiState.setListingStatusText(publishedUrl == null && !url.isEmpty() ? "Checking listing…" : "Not listed yet");
                        uiState.setListingBadge(showUrl ? "Listed" : pending ? "Pending" : (publishedUrl == null && !url.isEmpty()) ? "Checking" : "Not listed");

                        String payer = info.optString("payer");
                        uiState.setPayerAddress(payer);
                        uiState.setStorageProtection(info.optString("storage"));
                        uiState.setWalletCreated(!payer.isEmpty());

                        if (info.has("payer") && SystemClock.elapsedRealtime() >= nextBalance) readBalance(false);

                        setupNeedsSol = needsSol;
                        uiState.setSetupActionNeedsSol(needsSol);
                        boolean showSetup = ok && !pending && !joined && (needsSol || ready);
                        uiState.setSetupActionLabel(showSetup ? (needsSol ? "Fund SOL" : repair ? "Set up NEIRO" : "Finish setup") : "");

                        if (resumed && ok && ready && !pending && !joined && autoSetup && !isFinishing()) {
                            autoSetup = false;
                            ui.post(() -> { if (resumed && change == runChange && !stopRequested) openListing(false); });
                        }

                        wasRunning = ok;
                        boolean active = runningService || waiting || stopping;
                        uiState.setActive(active);
                        uiState.setStartEnabled(!active && !starting);
                        uiState.setStopEnabled(active && !stopping);
                        uiState.setOperatorRunningForProbe(ok);
                    });
                });
            }
            ui.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putInt("tab", uiState.getSelectedTab());
        b.putBoolean("stopRequested", stopRequested);
        b.putBoolean("restartForSettings", restartForSettings);
    }

    @Override
    public void onResume() {
        super.onResume();
        resumed = true;
        refreshSoon();
        ui.post(tick);
    }

    @Override
    public void onPause() {
        super.onPause();
        resumed = false;
        ui.removeCallbacks(tick);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }
}
