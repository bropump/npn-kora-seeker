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
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends androidx.appcompat.app.AppCompatActivity {
    private SharedPreferences prefs;
    private MainScreenState uiState;
    private boolean readingBalance, syncingEarnings, earningsDirty;
    private boolean removingRelay;
    private String publishedUrl;
    private boolean balanceRefreshRequested = true;
    private boolean autoSetup;
    private boolean wasRunning;
    private String secret = "";
    private String advanced = "";
    private JSONObject saved = new JSONObject();
    private boolean starting, stopRequested, restartForSettings;
    private long runChange;
    private boolean readingStatus, statusDirty, resumed, verifying;
    private android.os.FileObserver statusObserver;
    private AccountWatch balanceWatch;
    private String watchedPayer = "", watchedEndpoint = "";
    private int watchGeneration;
    private boolean checkingReceipt;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newCachedThreadPool();

    private final androidx.activity.result.ActivityResultLauncher<Intent> wallets =
        registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) recreate();
        });
    private final androidx.activity.result.ActivityResultLauncher<Intent> cloudflareSetup =
        registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
            Intent data = result.getData();
            if (removingRelay || result.getResultCode() != RESULT_OK || data == null) return;
            saveLinkedRelay(data.getStringExtra("origin"), data.getStringExtra("node"));
        });

    private void saveLinkedRelay(String origin, String node) {
        if (isDestroyed() || removingRelay || !PersonalTunnel.isOrigin(origin) || !PhoneRelay.permitted(this, origin)) return;
        try {
            if (!relayNode().equals(node)) return;
            JSONObject next = new JSONObject(saved.toString()).put(RelayIdentity.NODE, node);
            next.remove(PhoneRelay.UNVERIFIED);
            next.put(PhoneRelay.APPROVED, origin).put("pendingTunnel", origin);
            SettingsVault.save(prefs, next);
            saved = next;
            uiState.setUnverifiedRelay("");
            uiState.setApprovedRelay(origin);
            uiState.selectRelay(RelayChoice.Cloudflare);
            checkedNodeOrigin = origin;
            checkedNodeMode = true;
            checkedNodeId = node;
            uiState.setReconnectCheckedRelay(!configuredNodeRoutes());
            getSharedPreferences("cloudflare-claim", MODE_PRIVATE).edit().clear().commit();
            uiState.setHasPersonalSetup(false);
            note(getString(R.string.ui_cloudflare_relay_linked_select_use_relay_to));
        } catch (Exception e) { note(getString(R.string.ui_could_not_save_your_relay_reopen_cloudflare)); }
    }

    private boolean checkingCloudflareClaim;
    private String checkedNodeOrigin = "", checkedNodeId = "";
    private boolean checkedNodeMode;

    private boolean savedNodeRoutes() {
        String active = operatorInfo().optString("payer");
        try {
            String legacy = RelayIdentity.legacyPayer(saved, new WalletCatalog(this).lastOperator(), active);
            return legacy.isEmpty() || !legacy.equals(active);
        } catch (Exception unreadable) {
            return saved.optBoolean(RelayIdentity.NODE_ROUTES, true);
        }
    }

    private boolean configuredNodeRoutes() {
        return saved.has(RelayIdentity.NODE_ROUTES) ? saved.optBoolean(RelayIdentity.NODE_ROUTES) : savedNodeRoutes();
    }

    private String relayNode() throws Exception {
        String node = RelayIdentity.get(this).id;
        RelayIdentity.requireIdentity(saved.optString(RelayIdentity.NODE), node);
        return node;
    }

    private void resumeCloudflareClaim() {
        if (checkingCloudflareClaim || removingRelay || !uiState.getHasPersonalSetup()) return;
        checkingCloudflareClaim = true;
        io.execute(() -> {
            String result = null, node = null;
            try {
                node = relayNode();
                CloudflareClaim claim = new CloudflareClaim(this, node);
                CloudflareClaim.Pending pending = claim.pending();
                if (pending != null && claim.linkIfClaimed(pending.getOrigin())) result = pending.getOrigin();
            } catch (Exception ignored) {
                // Pending setup stays available in Network, which can display a retryable error.
            }
            String origin = result, linkedNode = node;
            runOnUiThread(() -> {
                checkingCloudflareClaim = false;
                if (origin != null && !isDestroyed() && uiState.getHasPersonalSetup()) saveLinkedRelay(origin, linkedNode);
            });
        });
    }

    private void refreshSoon() {
        balanceRefreshRequested = true;
        if (resumed) scheduleStatus();
    }

    private void scheduleStatus() {
        // Coalesce bursts without postponing UI updates on a busy account.
        if (!ui.hasCallbacks(tick)) ui.postDelayed(tick, 80);
    }

    private void stopBalanceWatch() {
        watchGeneration++;
        if (balanceWatch != null) balanceWatch.close();
        balanceWatch = null;
        watchedPayer = watchedEndpoint = "";
    }

    private void watchBalance(String payer, String endpoint) {
        if (payer.equals(watchedPayer) && endpoint.equals(watchedEndpoint)) return;
        stopBalanceWatch();
        if (payer.isEmpty() || endpoint.isEmpty()) return;
        watchedPayer = payer;
        watchedEndpoint = endpoint;
        int generation = watchGeneration;
        io.execute(() -> {
            try {
                String ata = Engine.feeAddress(Listing.key(payer));
                ListingRecord records = new ListingRecord(RelayIdentity.get(this).id, payer, "");
                ui.post(() -> {
                    if (!resumed || generation != watchGeneration) return;
                    balanceWatch = new AccountWatch(endpoint, "confirmed", new AccountWatch.Listener() {
                        private void reconcile() {
                            ui.post(() -> {
                                if (resumed && generation == watchGeneration) refreshSoon();
                            });
                        }
                        @Override public void status(boolean ready) { if (ready) reconcile(); }
                        @Override public void changed(String account, boolean removed) { reconcile(); }
                    }, payer, ata, records.deviceRecord, records.legacyRecord);
                });
            } catch (Exception unavailable) {
                // A manual refresh still reads the latest balances through HTTPS.
            }
        });
    }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        stopRequested = b != null && b.getBoolean("stopRequested");
        restartForSettings = b != null && b.getBoolean("restartForSettings");
        prefs = getSharedPreferences("settings", MODE_PRIVATE);


        String settingsError = "";
        try {
            saved = SettingsVault.loadOperator(this);
        } catch (Exception unreadable) {
            new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.ui_unlock_saved_settings))
                .setMessage(getString(R.string.ui_android_could_not_open_the_saved_configuration))
                .setPositiveButton(getString(R.string.ui_retry), (dialog, which) -> recreate())
                .setNegativeButton(getString(R.string.ui_close), (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish()).show();
            return;
        }
        prefs.edit().remove("wallet").remove("withdrawAddress").remove("payoutKey").apply();
        getSharedPreferences("wallet-association", 0).edit().clear().apply();
        secret = saved.optString("peer", "");
        advanced = saved.optString("advanced", "");
        // Existing encrypted profiles migrate on read. Persist on the next settings save.
        if (!advanced.isEmpty()) advanced = Engine.managedCachePolicy(advanced);

        uiState = new MainScreenState();
        uiState.setOfficialRelease(BuildTrust.isOfficialRelease(this));
        uiState.setCustomPackage(BuildTrust.isCustomPackage(this));
        uiState.setSelectedTab(b == null ? 0 : b.getInt("tab", 0));

        try {
            showPriceSettings(PriceFeedSettings.load(this));
        } catch (Exception unreadable) {
            settingsError = getString(R.string.ui_could_not_read_the_saved_price_feed);
        }
        String initialRpc = savedRpc();
        uiState.setSavedRpcUrl(initialRpc);
        uiState.setRpcInput(initialRpc);
        uiState.setRelayInput(Relay.savedOrigin(saved.optString("pendingTunnel", saved.optString("relay", Relay.DEFAULT_ORIGIN))));
        uiState.setUnverifiedRelay(saved.optString(PhoneRelay.UNVERIFIED));
        String approvedRelay = saved.optString(PhoneRelay.APPROVED);
        if (PersonalTunnel.isOrigin(approvedRelay)) uiState.setApprovedRelay(approvedRelay);
        restoreRelaySelection();
        if (saved.has("pendingTunnel") && approvedRelay.equals(saved.optString("pendingTunnel"))) uiState.selectRelay(RelayChoice.Cloudflare);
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
        uiState.setSavedFees(uiState.feeInputs());
        uiState.setSavedLimits(uiState.limitInputs());

        JSONObject initialInfo = operatorInfo();
        String initialPayer = initialInfo.optString("payer");
        uiState.setPayerAddress(initialPayer);
        uiState.setManualSelection(initialInfo.optBoolean("manualSelection"));
        uiState.setStorageProtection(initialInfo.optString("storage"));

        MainScreen.attach(this, uiState, new MainScreenCallbacks() {
            @Override public void onStartNode() { autoSetup = true; startNode(); }
            @Override public void onStopNode() { stopNode(); }
            @Override public void onSetupAction() { if (uiState.getSetupActionNeedsSol()) openMoney(true); else openListing(false); }
            @Override public void onManageWallets() { wallets.launch(new Intent(MainActivity.this, WalletManagerActivity.class)); }
            @Override public void onFundSol() { openMoney(true); }
            @Override public void onWithdraw() { openMoney(false); }
            @Override public void onOpenSwap() {
                if (operatorInfo().optString("payer").isEmpty()) {
                    note(getString(R.string.ui_start_the_operator_to_create_its_wallet));
                    return;
                }
                startActivity(new Intent(MainActivity.this, SwapActivity.class));
            }
            @Override public void onOpenDepositQr() {
                if (operatorInfo().optString("payer").isEmpty()) {
                    note(getString(R.string.ui_start_the_operator_to_create_its_wallet));
                    return;
                }
                startActivity(new Intent(MainActivity.this, OwnerActivity.class)
                    .putExtra("fund", true)
                    .putExtra("depositOnly", true));
            }
            @Override public void onRefreshBalances() { balance(); }
            @Override public void onCopyUrl() { copy(getString(R.string.ui_operator_url), operatorInfo().optString("url")); }
            @Override public void onOpenReceipt() {
                startActivity(new Intent(MainActivity.this, ListingActivity.class).putExtra("receipt", true));
            }
            @Override public void onLeaveNetwork() { openListing(true); }
            @Override public void onCopyAddress() { copy(getString(R.string.ui_operator_deposit_address), operatorInfo().optString("payer")); }
            @Override public void onCopyActivePayer() { copyActivePayer(); }
            @Override public void onVerifyMainnet() { verifyMainnet(); }
            @Override public void onCheckRpc() { checkRpc(); }
            @Override public void onSelectPriceFeed(String provider) { selectPriceFeed(provider); }
            @Override public void onSaveJupiterKey() { changeJupiterKey(false); }
            @Override public void onDeleteJupiterKey() { changeJupiterKey(true); }
            @Override public void onVerifyJupiterKey() { verifyJupiterKey(); }
            @Override public void onCheckPrice() { checkPrice(false); }
            @Override public void onTestFeeQuote() { quote(); }
            @Override public void onTestDevice() { checkDevice(); }
            @Override public void onRemovePersonalRelay() { removePersonalRelay(); }
            @Override public void onConfirmRelay() { applyRelay(); }
            @Override public void onCancelRelay() {
                try {
                    saved.remove("pendingTunnel");
                    SettingsVault.save(prefs, saved);
                    restoreRelaySelection();
                } catch (Exception e) { note(getString(R.string.ui_could_not_restore_the_relay_selection)); }
            }
            @Override public void onVerifyRelay() { verifyRelay(); }
            @Override public void onOpenWorkerUpgrade() {
                String origin = uiState.getApprovedRelay();
                if (uiState.getRelayChoice() != RelayChoice.Cloudflare || !PersonalTunnel.isOrigin(origin)
                        || !origin.equals(uiState.getLegacyPersonalOrigin()) || !PhoneRelay.permitted(MainActivity.this, origin)) return;
                try (java.io.InputStream input = getAssets().open("cloudflare/personal-worker.mjs")) {
                    String script = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                    getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("NPN personal Worker code", script));
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://dash.cloudflare.com/?to=/:account/workers-and-pages")));
                } catch (Exception e) { note(getString(R.string.ui_couldn_t_open_the_worker_update_try)); }
            }
            @Override public void onOpenCloudflare() {
                if (removingRelay) return;
                io.execute(() -> {
                    try {
                        String node = relayNode();
                        runOnUiThread(() -> {
                            if (!isDestroyed() && !removingRelay)
                                cloudflareSetup.launch(new Intent(MainActivity.this, ClaimRelayActivity.class).putExtra("node", node));
                        });
                    } catch (Exception e) { runOnUiThread(() -> note(getString(R.string.ui_could_not_open_this_installation_s_relay))); }
                });
            }
            @Override public void onOpenBatterySettings() {
                startActivity(new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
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
                saveAdvanced(toml);
            }
            @Override public void onResetTomlToForm() {
                saveAdvanced("");
            }
            @Override public void onReviewPreset() {
                try (InputStream in = getAssets().open("bunny.toml")) {
                    String preset = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    uiState.setTomlDraft(preset);
                    uiState.setTomlEditorOpen(true);
                } catch (Exception e) {
                    note(getString(R.string.ui_unable_to_load_the_operator_template));
                }
            }
            @Override public void onSavePricing() { savePricing(); }
            @Override public void onSaveLimits() { saveLimits(); }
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
                    note(getString(R.string.ui_unable_to_open_transaction_link));
                }
            }
            @Override public void onCopySignature(String signature) {
                copy(getString(R.string.ui_transaction_signature), signature);
            }
        });

        if (!settingsError.isEmpty()) note(settingsError);
        refreshActivity(false);
    }

    private void removePersonalRelay() {
        if (removingRelay) return;
        removingRelay = true;
        io.execute(() -> {
            try {
                CloudflareClaim.Companion.forgetSetup(this);
                runOnUiThread(() -> {
                    removingRelay = false;
                    if (isDestroyed()) return;
                    try {
                        JSONObject next = new JSONObject(saved.toString());
                        PhoneRelay.remove(next);
                        SettingsVault.save(prefs, next);
                        saved = next;
                        uiState.setApprovedRelay("");
                        uiState.setUnverifiedRelay("");
                        uiState.setHasPersonalSetup(false);
                        restoreRelaySelection();
                        if (servicePresent()) startService(new Intent(this, OperatorService.class).setAction(OperatorService.RELAY_REMOVED));
                        note(getString(R.string.ui_personal_relay_removed_from_this_phone));
                    } catch (Exception e) { note(getString(R.string.ui_could_not_save_your_relay_settings_retry)); }
                });
            } catch (Exception e) {
                runOnUiThread(() -> { removingRelay = false; if (!isDestroyed()) note(getString(R.string.ui_could_not_remove_the_personal_relay_try)); });
            }
        });
    }

    private void openListing(boolean leave) {
        startActivity(new Intent(this, ListingActivity.class).putExtra("leave", leave).putExtra("automatic", true));
    }

    private void openMoney(boolean fund) {
        if (operatorInfo().optString("payer").isEmpty()) {
            if (fund) {
                uiState.setSelectedTab(0);
                autoSetup = true;
                startNode();
            } else {
                note(getString(R.string.ui_start_the_operator_to_create_its_wallet));
            }
            return;
        }
        if (fund) autoSetup = true;
        startActivity(new Intent(this, OwnerActivity.class).putExtra("fund", fund).putExtra("treasury", ""));
    }

    private String savedRpc() {
        return ProviderRpc.savedUrl(saved.optString("rpc"), saved.optBoolean("rpcChosen"));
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

    private void savePricing() {
        CustomerFees fees = uiState.feeInputs();
        try {
            priceToml(fees);
            boolean saved = prefs.edit().putString("priceMode", fees.getMode())
                    .putString("margin", fees.getMargin()).putString("fixedNeiro", fees.getFixed())
                    .putBoolean("strictFee", fees.getStrict()).commit();
            if (!saved) { note(getString(R.string.ui_could_not_save_pricing)); return; }
            uiState.setSavedFees(fees);
            applySavedChange(getString(R.string.ui_pricing));
        } catch (IllegalArgumentException invalid) { note(invalid.getMessage()); }
    }

    private long limitLamports(OperatorLimits limits) {
        return positiveUnits(limits.getCap(), 9, getString(R.string.ui_enter_a_positive_sol_limit_with_up));
    }

    private long limitRate(OperatorLimits limits) {
        return positiveUnits(limits.getRate(), 0, getString(R.string.ui_enter_a_positive_whole_number_of_requests));
    }

    private void saveLimits() {
        OperatorLimits limits = uiState.limitInputs();
        try {
            limitLamports(limits);
            limitRate(limits);
            if (!prefs.edit().putString("capSol", limits.getCap()).putString("rate", limits.getRate()).commit()) {
                note(getString(R.string.ui_could_not_save_limits)); return;
            }
            uiState.setSavedLimits(limits);
            applySavedChange(getString(R.string.ui_limits));
        } catch (IllegalArgumentException invalid) { note(invalid.getMessage()); }
    }

    private void saveAdvanced(String toml) {
        if (toml == null) return;
        if (!toml.isEmpty()) toml = Engine.managedCachePolicy(toml);
        if (toml.equals(advanced)) {
            uiState.setCustomToml(advanced);
            return;
        }
        try {
            JSONObject next = new JSONObject(saved.toString()).put("mainnetSchema", 1).put("advanced", toml);
            SettingsVault.save(prefs, next);
            saved = next;
            advanced = toml;
            uiState.setCustomToml(toml);
            applySavedChange(getString(R.string.ui_configuration));
        } catch (Exception failure) { note(getString(R.string.ui_could_not_save_your_configuration)); }
    }

    private void applySavedChange(String name) {
        if (servicePresent() && !stopRequested) {
            stopNode();
            restartForSettings = stopRequested;
            note(getString(restartForSettings ? R.string.ui_restart_now : R.string.ui_restart_later, name));
        } else note(getString(R.string.ui_settings_saved, name));
    }

    private String priceToml(CustomerFees fees) {
        String mode = fees.getMode();
        String head = "type = \"" + mode + "\"";
        if ("free".equals(mode)) return head;
        if ("fixed".equals(mode)) {
            long raw = positiveUnits(fees.getFixed(), 6, getString(R.string.ui_enter_a_positive_neiro_fee_with_up));
            return head + "\namount = " + raw + "\ntoken = \"" + Chain.NEIRO + "\"\nstrict = " + fees.getStrict();
        }
        BigDecimal value;
        try {
            value = new BigDecimal(fees.getMargin().trim());
            if (value.signum() < 0 || !Double.isFinite(value.doubleValue())) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(getString(R.string.ui_enter_a_nonnegative_markup_percentage));
        }
        return head + "\nmargin = " + value.movePointLeft(2).stripTrailingZeros().toPlainString();
    }

    private String config() throws Exception {
        if (!advanced.isEmpty()) return advanced;
        String price = priceToml(uiState.getSavedFees());
        OperatorLimits limits = uiState.getSavedLimits();
        long c = limitLamports(limits);
        long r = limitRate(limits);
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
        uiState.setStatusHeadline(getString(R.string.ui_stopping));
        uiState.setStatusSubtitle(getString(R.string.ui_disconnecting_your_operator));
        uiState.setRunningLive(false);
        uiState.setTransitioning(true);
        uiState.setStopEnabled(false);
        uiState.setSetupActionLabel("");
        try {
            startService(new Intent(this, OperatorService.class).setAction(OperatorService.STOP));
            scheduleStatus();
        } catch (RuntimeException e) {
            stopRequested = false;
            note(getString(R.string.ui_couldn_t_stop_the_operator_try_again));
        }
    }

    private void verifyRelay() {
        RelayChoice choice = uiState.getRelayChoice();
        String wallet = operatorInfo().optString("payer");
        int edit = uiState.getRelayEdit() + 1;
        uiState.setRelayEdit(edit);
        final String origin, node;
        try {
            node = relayNode();
            if (choice == RelayChoice.Npn) origin = Relay.DEFAULT_ORIGIN;
            else if (choice == RelayChoice.Cloudflare) {
                origin = uiState.getApprovedRelay();
                if (origin.isEmpty()) throw new IllegalArgumentException(getString(R.string.ui_finish_cloudflare_setup_to_verify_this_relay));
            } else {
                origin = RelayVerifier.origin(uiState.getCustomRelayDraft(), wallet, node);
                if (origin.equals(Relay.DEFAULT_ORIGIN)) throw new IllegalArgumentException(getString(R.string.ui_choose_npn_relay_for_this_address));
            }
            if (PhoneRelay.isWorker(origin) && !PhoneRelay.customWorker(origin) && !PhoneRelay.allowed(this, saved, origin))
                throw new IllegalArgumentException(getString(R.string.ui_complete_cloudflare_setup_on_this_phone_to));
        } catch (Exception e) {
            uiState.setRelayCheckError(true);
            uiState.setRelayCheckMessage(e.getMessage() == null || e.getCause() instanceof java.net.URISyntaxException
                    ? getString(R.string.ui_enter_the_public_https_relay_url) : e.getMessage());
            return;
        }
        final boolean allowLegacy = !wallet.isEmpty() && !savedNodeRoutes()
                && origin.equals(Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN)));
        checkedNodeOrigin = "";
        uiState.setLegacyPersonalOrigin("");
        uiState.setCheckingRelay(true);
        if (choice == RelayChoice.Custom) {
            uiState.setRelayInput("");
            uiState.setCheckedCustomOrigin("");
        }
        uiState.setRelayCheckError(false);
        uiState.setRelayCheckMessage("");
        io.execute(() -> {
            try {
                RelayVerifier.Result result = RelayVerifier.check(origin, wallet, node, allowLegacy);
                runOnUiThread(() -> {
                    if (isDestroyed() || edit != uiState.getRelayEdit()) return;
                    uiState.setCheckingRelay(false);
                    if (!wallet.isEmpty() && !wallet.equals(operatorInfo().optString("payer"))) {
                        uiState.setRelayCheckError(true);
                        uiState.setRelayCheckMessage(getString(R.string.ui_the_operator_wallet_changed_verify_again));
                        return;
                    }
                    if (choice == RelayChoice.Cloudflare && !result.nodeRoute) uiState.setLegacyPersonalOrigin(origin);
                    checkedNodeOrigin = origin;
                    checkedNodeMode = result.nodeRoute;
                    checkedNodeId = node;
                    uiState.setReconnectCheckedRelay(saved.has(PhoneRelay.PREVIOUS_WORKER) || result.nodeRoute != configuredNodeRoutes());
                    if (choice == RelayChoice.Custom) {
                        uiState.setCustomRelayDraft(origin);
                        uiState.setCheckedCustomOrigin(origin);
                        uiState.setCustomSharedRoutes(result.shared);
                        uiState.setCustomRelayWallet(wallet);
                        uiState.setRelayInput(origin);
                    }
                    String status;
                    switch (result.route) {
                        case READY: status = getString(R.string.ui_verified_start_the_operator_to_connect_this); break;
                        case ONLINE: status = getString(R.string.ui_verified_your_operator_is_online_at_this); break;
                        case OFFLINE: status = getString(R.string.ui_relay_reachable_your_operator_is_offline_at); break;
                        default: status = getString(R.string.ui_relay_reachable_this_address_has_no_active);
                    }
                    uiState.setRelayCheckMessage(result.nodeRoute ? status : status + getString(R.string.ui_update_this_relay_in_place_to_switch));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || edit != uiState.getRelayEdit()) return;
                    uiState.setCheckingRelay(false);
                    uiState.setRelayCheckError(true);
                    if (choice == RelayChoice.Cloudflare && e instanceof RelayVerifier.LegacyWorker) uiState.setLegacyPersonalOrigin(origin);
                    uiState.setRelayCheckMessage(e instanceof RelayVerifier.Failure || e instanceof RelayVerifier.LegacyWorker ? e.getMessage()
                            : getString(R.string.ui_couldn_t_reach_the_relay_check_the));
                });
            }
        });
    }

    private void restoreRelaySelection() {
        String active = Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN));
        boolean personal = active.equals(uiState.getApprovedRelay()) && !"Custom".equals(saved.optString("relayChoice"));
        RelayChoice choice = active.equals(Relay.DEFAULT_ORIGIN) ? RelayChoice.Npn : personal ? RelayChoice.Cloudflare : RelayChoice.Custom;
        String custom = saved.optString(PhoneRelay.CUSTOM, choice == RelayChoice.Custom ? active : "");
        uiState.editCustomRelay(custom);
        uiState.setCheckedCustomOrigin(custom);
        uiState.setCustomSharedRoutes(saved.optBoolean("customSharedRoutes", saved.optBoolean("sharedRoutes", true)));
        uiState.setCustomRelayWallet(saved.optString("customRelayWallet", operatorInfo().optString("payer")));
        uiState.setAppliedRelayOrigin(active);
        uiState.setAppliedRelayChoice(choice);
        uiState.selectRelay(choice);
    }

    private void applyRelay() {
        try {
            String selection = uiState.getRelayInput();
            boolean custom = uiState.getRelayChoice() == RelayChoice.Custom;
            String node = relayNode();
            boolean sameNode = (selection.equals(checkedNodeOrigin) && checkedNodeMode && node.equals(checkedNodeId))
                    || (selection.equals(saved.optString(PhoneRelay.CUSTOM)) && node.equals(saved.optString("customRelayNode")));
            String previous = Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN));
            boolean previouslyVerifiedLegacy = !savedNodeRoutes() && selection.equals(previous);
            boolean sameLegacyWallet = (previouslyVerifiedLegacy || (selection.equals(checkedNodeOrigin) && !checkedNodeMode))
                    && !uiState.getCustomRelayWallet().isEmpty()
                    && operatorInfo().optString("payer").equals(uiState.getCustomRelayWallet());
            if (custom && (selection.isEmpty() || !selection.equals(uiState.getCheckedCustomOrigin())
                    || (!sameNode && !sameLegacyWallet)))
                throw new IllegalArgumentException(getString(R.string.ui_check_the_custom_relay_before_applying_it));
            if (selection.isEmpty()) throw new IllegalArgumentException(getString(R.string.ui_finish_cloudflare_setup_or_choose_another_relay));
            String relayOrigin = Relay.savedOrigin(selection);
            JSONObject nextSettings = new JSONObject(saved.toString());
            nextSettings.remove(PhoneRelay.PREVIOUS_WORKER);
            if (custom) nextSettings.put(PhoneRelay.CUSTOM, relayOrigin).put("customSharedRoutes", uiState.getCustomSharedRoutes())
                    .put("customRelayWallet", uiState.getCustomRelayWallet());
            if (!PhoneRelay.allowed(this, nextSettings, relayOrigin)) throw new IllegalArgumentException(getString(R.string.ui_this_relay_is_not_paired_with_this));
            boolean nodeMode = relayOrigin.equals(checkedNodeOrigin) ? checkedNodeMode : sameNode || !relayOrigin.equals(previous) || savedNodeRoutes();
            nextSettings.put(RelayIdentity.NODE_ROUTES, nodeMode).put(RelayIdentity.NODE, node);
            if (nodeMode) nextSettings.remove(RelayIdentity.LEGACY_PAYER);
            else nextSettings.put(RelayIdentity.LEGACY_PAYER, operatorInfo().getString("payer"));
            if (custom) nextSettings.put("customRelayNode", nodeMode ? node : "");
            boolean sharedRoutes = custom ? uiState.getCustomSharedRoutes() : relayOrigin.equals(Relay.DEFAULT_ORIGIN)
                || !relayOrigin.equals(previous) || saved.optBoolean("sharedRoutes", !saved.has("relay"));
            nextSettings.put("relay", relayOrigin).put("sharedRoutes", sharedRoutes).put("relayChoice", uiState.getRelayChoice().name());
            nextSettings.remove("pendingTunnel");
            SettingsVault.save(prefs, nextSettings);
            saved = nextSettings;
            restoreRelaySelection();
            if (servicePresent()) {
                autoSetup = true;
                startService(new Intent(this, OperatorService.class).setAction(OperatorService.CHANGE_RELAY)
                    .putExtra(RelayIdentity.NODE_ROUTES, nodeMode).putExtra(RelayIdentity.NODE, node)
                    .putExtra("relay", relayOrigin).putExtra("sharedRoutes", sharedRoutes)
                    .putExtra(PhoneRelay.APPROVED, saved.optString(PhoneRelay.APPROVED))
                    .putExtra("relayChoice", saved.optString("relayChoice"))
                    .putExtra(PhoneRelay.PREVIOUS_WORKER, saved.optString(PhoneRelay.PREVIOUS_WORKER))
                    .putExtra("customRelayWallet", saved.optString("customRelayWallet"))
                    .putExtra(PhoneRelay.CUSTOM, saved.optString(PhoneRelay.CUSTOM)));
                note(getString(R.string.ui_relay_saved_connecting_to) + Uri.parse(relayOrigin).getAuthority() + "…");
            } else note(getString(R.string.ui_relay_saved_it_will_connect_when_you));
        } catch (Exception e) { note(e instanceof IllegalArgumentException ? e.getMessage() : getString(R.string.ui_could_not_apply_the_relay)); }
    }

    private void startNode() {
        if (stopRequested || starting) return;
        try {
            String endpoint = savedRpc();
            try { ProviderRpc.requireHttps(endpoint); }
            catch (IllegalArgumentException invalid) {
                uiState.setFocusRpcNonce(uiState.getFocusRpcNonce() + 1);
                note(invalid.getMessage());
                return;
            }
            String relayOrigin = Relay.savedOrigin(saved.optString("relay", Relay.DEFAULT_ORIGIN));
            boolean sharedRoutes = relayOrigin.equals(Relay.DEFAULT_ORIGIN) || saved.optBoolean("sharedRoutes", !saved.has("relay"));
            if (!PhoneRelay.allowed(this, saved, relayOrigin)) throw new IllegalArgumentException(getString(R.string.ui_this_relay_is_not_paired_with_this));
            JSONObject nextSettings = new JSONObject(saved.toString());
            String payer = operatorInfo().optString("payer");
            String legacy = RelayIdentity.legacyPayer(saved, new WalletCatalog(this).lastOperator(), payer);
            String node = relayNode();
            nextSettings.put(RelayIdentity.NODE_ROUTES, legacy.isEmpty()).put(RelayIdentity.NODE, node);
            nextSettings.put(RelayIdentity.LEGACY_PAYER, legacy);
            String cfg = config();
            if (secret.isEmpty()) {
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                secret = Base64.encodeToString(random, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            }
            nextSettings.put("rpcChosen", true)
                .put("publicPayments", false)
                .put("relay", relayOrigin).put("sharedRoutes", sharedRoutes)
                .put("mainnetSchema", 1)
                .put("rpc", endpoint)
                .put("advanced", advanced)
                .put("peer", secret);
            SettingsVault.save(prefs, nextSettings);
            saved = nextSettings;
            uiState.setSavedRpcUrl(endpoint);

            Intent i = new Intent(this, OperatorService.class)
                .putExtra(RelayIdentity.NODE_ROUTES, legacy.isEmpty()).putExtra(RelayIdentity.NODE, node)
                .putExtra(RelayIdentity.LEGACY_PAYER, legacy)
                .putExtra("publicPayments", false)
                .putExtra("relayChoice", saved.optString("relayChoice"))
                    .putExtra(PhoneRelay.PREVIOUS_WORKER, saved.optString(PhoneRelay.PREVIOUS_WORKER))
                    .putExtra("customRelayWallet", saved.optString("customRelayWallet"))
                    .putExtra(PhoneRelay.CUSTOM, saved.optString(PhoneRelay.CUSTOM))
                .putExtra("relay", relayOrigin).putExtra(PhoneRelay.APPROVED, saved.optString(PhoneRelay.APPROVED)).putExtra("sharedRoutes", sharedRoutes)
                .putExtra("rpc", endpoint)
                .putExtra("config", cfg)
                .putExtra("expectedPayer", payer).putExtra("token", secret);
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 23);
            }
            runChange++;
            long change = runChange;
            startForegroundService(i);
            starting = true;
            ui.postDelayed(() -> { if (runChange == change) { starting = false; scheduleStatus(); } }, 3500);
            uiState.setStatusHeadline(getString(R.string.ui_starting));
            uiState.setStatusSubtitle(getString(R.string.ui_connecting_to_mainnet));
            uiState.setTransitioning(true);
            uiState.setStartEnabled(false);
        } catch (Exception e) {
            note(e.getMessage());
        }
    }

    private JSONObject operatorInfo() {
        try {
            JSONObject info = new WalletCatalog(this).info();
            return OperatorKey.MAINNET.equals(info.optString("genesis")) ? info : new JSONObject();
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void copyActivePayer() {
        if (!uiState.getStopEnabled()) {
            note(getString(R.string.ui_start_kora_on_the_intended_network_before));
            return;
        }
        String token = secret;
        io.execute(() -> {
            try {
                String active = Rpc.call("getPayerSigner", token, 2500).getString("signer_address");
                if (!active.equals(operatorInfo().optString("payer"))) throw new IOException(getString(R.string.ui_fee_payer_changed));
                ui.post(() -> { if (uiState.getStopEnabled()) copy(getString(R.string.ui_fee_payer), active); });
            } catch (Exception e) {
                ui.post(() -> note(getString(R.string.ui_could_not_verify_the_active_fee_payer)));
            }
        });
    }

    private void copy(String label, String value) {
        if (value == null || value.isEmpty()) {
            note(getString(R.string.ui_start_kora_first));
            return;
        }
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(label, value));
        note(getString(R.string.ui_copied_2) + label.toLowerCase(Locale.ROOT) + ".");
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
                if (syncChain && !endpoint.isEmpty()) {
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

    private void syncEarnings(String endpoint, String payer) {
        if (syncingEarnings) {
            earningsDirty = true;
            return;
        }
        syncingEarnings = true;
        earningsDirty = false;
        io.execute(() -> {
            String amount = null;
            try {
                Earnings tracker = Earnings.get(this);
                try { tracker.sync(endpoint, payer); } catch (Exception offline) { /* Use the settled ledger. */ }
                amount = tracker.display(payer) + " NEIRO";
            } catch (Exception unavailable) { /* A later receipt or a manual refresh retries the ledger. */ }
            String settled = amount;
            ui.post(() -> {
                syncingEarnings = false;
                if (isDestroyed() || !resumed || !payer.equals(operatorInfo().optString("payer"))) return;
                if (settled != null) uiState.setNeiroEarned(settled);
                refreshActivity(false);
                if (earningsDirty && !savedRpc().isEmpty()) syncEarnings(savedRpc(), payer);
            });
        });
    }

    private void readBalance(boolean userPull) {
        JSONObject info = operatorInfo();
        String pub = info.optString("payer");
        String endpoint = savedRpc();
        String credential = secret;
        if (pub.isEmpty() || endpoint.isEmpty()) {
            if (userPull) uiState.setRefreshingBalances(false);
            return;
        }
        if (readingBalance) {
            balanceRefreshRequested = true;
            if (userPull) uiState.setRefreshingBalances(true);
            return;
        }
        readingBalance = true;
        if (userPull) uiState.setRefreshingBalances(true);
        balanceRefreshRequested = false;
        syncEarnings(endpoint, pub);

        io.execute(() -> {
            String sol = getString(R.string.ui_unavailable), held = getString(R.string.ui_unavailable);
            Boolean listed = null;
            String verifiedUrl = "";

            boolean batchedOk = false;
            try {
                Chain.checkMainnet(endpoint);
                byte[] payerBytes = Listing.key(pub);
                String ata = Engine.feeAddress(payerBytes);
                Listing entry = new Listing(this, endpoint, info.optString("url"), info.optString("probeUrl", info.optString("url")), credential, pub);

                JSONArray keys = new JSONArray().put(pub).put(ata).put(entry.records.deviceRecord).put(entry.records.legacyRecord);
                JSONObject opts = new JSONObject().put("encoding", "base64").put("commitment", "confirmed");
                JSONArray accounts = ((JSONObject) Chain.call(endpoint, "getMultipleAccounts", new JSONArray().put(keys).put(opts))).getJSONArray("value");

                if (accounts.length() == 4) {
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

                    ListingRecord.Verified current = entry.records.select(accounts, 2);
                    listed = current != null;
                    if (listed && entry.url.equals(current.body.getString("url"))) verifiedUrl = entry.url;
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
                    Listing entry = new Listing(this, endpoint, info.optString("url"), info.optString("probeUrl", info.optString("url")), credential, pub);
                    listed = entry.closePreview() > 0;
                    if (entry.hasPublishedUrl) verifiedUrl = entry.url;
                } catch (Exception ignored) {}
            }

            final String solText = sol, heldText = held;
            final Boolean canLeave = listed;
            final String chainUrl = verifiedUrl;
            ui.post(() -> {
                readingBalance = false;
                if (balanceRefreshRequested && resumed) scheduleStatus();
                uiState.setRefreshingBalances(false);
                if (isDestroyed() || !pub.equals(operatorInfo().optString("payer")) || !endpoint.equals(savedRpc())) return;
                uiState.setSolBalance(solText);
                uiState.setNeiroWithdrawable(heldText);
                uiState.setPayerAddress(pub);
                uiState.setStorageProtection(info.optString("storage"));
                if (canLeave != null) {
                    boolean changed = !chainUrl.equals(publishedUrl);
                    publishedUrl = chainUrl;
                    uiState.setCanLeave(canLeave);
                    if (changed && resumed) scheduleStatus();
                }
            });
        });
    }

    private final Runnable receiptRetry = () -> { if (resumed) scheduleStatus(); };

    private void refreshReceipt(JSONObject info) {
        if (savedRpc().isEmpty() || checkingReceipt) return;
        ui.removeCallbacks(receiptRetry);
        checkingReceipt = true;
        String endpoint = savedRpc(), credential = secret;
        io.execute(() -> {
            boolean complete = false;
            try {
                Listing entry = new Listing(this, endpoint, info.optString("url"), info.optString("probeUrl", info.optString("url")), credential, info.getString("payer"));
                entry.recover(false);
                if (entry.journal.contains("pending")) entry.awaitReceipt();
                complete = !entry.journal.contains("pending");
            } catch (Exception ignored) {}
            final boolean refreshed = complete;
            ui.post(() -> {
                checkingReceipt = false;
                if (isDestroyed() || !resumed) return;
                if (!refreshed) {
                    ui.postDelayed(receiptRetry, 4000);
                    return;
                }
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
        uiState.setDiagDevice(new DiagResult(DiagStatus.Running, getString(R.string.ui_checking_mainnet_and_wallet_signer), -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            String stage = getString(R.string.ui_mainnet_connection);
            boolean ok = false;
            String result;
            try {
                long slot = Chain.checkMainnetFresh(endpoint);
                stage = getString(R.string.ui_device_signer);
                OperatorKey key = new OperatorKey(MainActivity.this, OperatorKey.MAINNET);
                byte[] challenge = "NeiroPay device readiness check".getBytes(StandardCharsets.UTF_8);
                byte[] signature = key.sign(challenge);
                if (!org.bouncycastle.math.ec.rfc8032.Ed25519.verify(signature, 0, key.address, 0, challenge, 0, challenge.length)) throw new IOException(getString(R.string.ui_device_signature_did_not_verify));
                ok = true;
                result = getString(R.string.ui_mainnet_slot) + slot + getString(R.string.ui_neiro_verified_ed25519_signer_ok);
            } catch (Exception e) {
                result = getString(R.string.ui_failed_at) + stage + " · " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String v = result;
            ui.post(() -> uiState.setDiagDevice(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, v, ms)));
        });
    }

    private void verifyMainnet() {
        String endpoint = uiState.getRpcInput().trim();
        if (uiState.getVerifyMainnetResult().getStatus() == DiagStatus.Running) return;
        final DiagResult pending = new DiagResult(DiagStatus.Running, getString(R.string.ui_checking_solana_mainnet), -1L);
        uiState.setVerifyMainnetResult(pending);
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String value;
            try {
                Chain.checkMainnetFresh(endpoint);
                ok = true;
                value = getString(R.string.ui_solana_mainnet_and_neiro_verified);
            } catch (Exception e) {
                value = e instanceof IllegalArgumentException ? e.getMessage() : getString(R.string.ui_couldn_t_reach_solana_check_your_connection);
            }
            long ms = SystemClock.elapsedRealtime() - t0;
            final boolean passed = ok;
            final String result = value;
            ui.post(() -> {
                if (isDestroyed() || uiState.getVerifyMainnetResult() != pending || !endpoint.equals(uiState.getRpcInput().trim())) return;
                String detail = result;
                if (passed && !endpoint.equals(savedRpc())) {
                    try {
                        JSONObject next = new JSONObject(saved.toString());
                        next.put("mainnetSchema", 1).put("rpcChosen", true).put("rpc", endpoint);
                        SettingsVault.save(prefs, next);
                        saved = next;
                        uiState.setSavedRpcUrl(endpoint);
                        refreshSoon();
                        detail = getString(R.string.ui_connected_to_solana_mainnet);
                        applySavedChange("RPC");
                    } catch (Exception failure) {
                        uiState.setVerifyMainnetResult(new DiagResult(DiagStatus.Fail, getString(R.string.ui_could_not_save_your_rpc_try_again), ms));
                        return;
                    }
                }
                uiState.setVerifyMainnetResult(new DiagResult(passed ? DiagStatus.Pass : DiagStatus.Fail, detail, ms));
            });
        });
    }

    private void showPriceSettings(PriceFeedSettings settings) {
        uiState.setFeedProvider(settings.provider);
        uiState.setHasJupiterKey(settings.hasKey());
    }

    private void reloadOperatorPriceFeed() {
        if (!servicePresent()) return;
        try { startService(new Intent(this, OperatorService.class).setAction(OperatorService.CHANGE_PRICE_FEED)); }
        catch (IllegalStateException unavailable) { note(getString(R.string.ui_settings_saved_restart_kora_to_apply_them)); }
    }

    private void changeJupiterKey(boolean delete) {
        try {
            PriceFeedSettings previous = PriceFeedSettings.load(this);
            PriceFeedSettings next = delete ? previous.deleteKey() : previous.saveKey(uiState.getFeedKey());
            next.save(this);
            showPriceSettings(next);
            uiState.setFeedKey("");
            uiState.setDiagPrice(new DiagResult());
            uiState.setKeyResult(new DiagResult(DiagStatus.Pass,
                delete ? getString(R.string.ui_jupiter_key_deleted_2) : getString(R.string.ui_jupiter_key_saved_on_this_device), -1L));
            if (PriceFeed.JUPITER.equals(previous.provider)) reloadOperatorPriceFeed();
        } catch (IllegalArgumentException invalid) {
            uiState.setKeyResult(new DiagResult(DiagStatus.Fail, getString(R.string.ui_enter_a_valid_jupiter_api_key), -1L));
        } catch (Exception failure) {
            uiState.setKeyResult(new DiagResult(DiagStatus.Fail, getString(R.string.ui_could_not_update_the_jupiter_key), -1L));
        }
    }

    private void selectPriceFeed(String provider) {
        if (provider.equals(uiState.getFeedProvider())) return;
        if (PriceFeed.JUPITER.equals(provider)) {
            checkPrice(true);
            return;
        }
        try {
            PriceFeedSettings next = PriceFeedSettings.load(this).select(PriceFeed.NPN);
            next.save(this);
            showPriceSettings(next);
            uiState.setDiagPrice(new DiagResult());
            reloadOperatorPriceFeed();
        } catch (Exception failure) {
            uiState.setDiagPrice(new DiagResult(DiagStatus.Fail, getString(R.string.ui_could_not_switch_the_price_feed), -1L));
        }
    }

    private String priceError(Exception failure, String fallback) {
        String message = failure.getMessage();
        if ("Jupiter rejected this API key.".equals(message)) return getString(R.string.ui_jupiter_rejected_this_api_key);
        if ("Price feed rate limit reached. Try again shortly.".equals(message)) return getString(R.string.ui_price_feed_rate_limit_reached_try_again);
        return fallback;
    }

    private void verifyJupiterKey() {
        if (uiState.getKeyResult().getStatus() == DiagStatus.Running) return;
        final boolean typed = !uiState.getFeedKey().trim().isEmpty();
        final PriceFeed candidate;
        try {
            String key = typed ? uiState.getFeedKey() : PriceFeedSettings.load(this).jupiterKey;
            candidate = new PriceFeed(PriceFeed.JUPITER, key);
        } catch (Exception failure) {
            uiState.setKeyResult(new DiagResult(DiagStatus.Fail, getString(R.string.ui_enter_your_jupiter_api_key), -1L));
            return;
        }
        final DiagResult pending = new DiagResult(DiagStatus.Running, getString(R.string.ui_checking_with_jupiter), -1L);
        uiState.setKeyResult(pending);
        io.execute(() -> {
            DiagResult result;
            try {
                candidate.verifyJupiterKey();
                result = new DiagResult(DiagStatus.Pass, typed ? getString(R.string.ui_jupiter_accepted_this_key)
                    : getString(R.string.ui_jupiter_accepted_your_saved_key), -1L);
            } catch (Exception failure) {
                result = new DiagResult(DiagStatus.Fail, priceError(failure, getString(R.string.ui_could_not_verify_the_key_check_your)), -1L);
            }
            final DiagResult verified = result;
            ui.post(() -> {
                if (!isDestroyed() && uiState.getKeyResult() == pending) uiState.setKeyResult(verified);
            });
        });
    }

    private void checkPrice(boolean activateJupiter) {
        if (uiState.getDiagPrice().getStatus() == DiagStatus.Running) return;
        final PriceFeed feed;
        try {
            PriceFeedSettings saved = PriceFeedSettings.load(this);
            feed = activateJupiter ? new PriceFeed(PriceFeed.JUPITER, saved.jupiterKey) : saved.activeFeed();
        } catch (Exception failure) {
            uiState.setDiagPrice(new DiagResult(DiagStatus.Fail, getString(R.string.ui_could_not_load_the_saved_price_feed), -1L));
            return;
        }
        uiState.setDiagPrice(new DiagResult(DiagStatus.Running, getString(R.string.ui_checking_the_neiro_price), -1L));
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            try {
                String quote = Engine.verifyPriceFeed(getApplicationContext(), feed);
                ui.post(() -> {
                    if (isDestroyed()) return;
                    if (activateJupiter) {
                        try {
                            PriceFeedSettings latest = PriceFeedSettings.load(this);
                            if (!latest.jupiterKey.equals(feed.apiKey))
                                throw new IllegalStateException(getString(R.string.ui_the_saved_key_changed));
                            PriceFeedSettings next = latest.select(PriceFeed.JUPITER);
                            next.save(this);
                            showPriceSettings(next);
                            reloadOperatorPriceFeed();
                        } catch (Exception failure) {
                            uiState.setDiagPrice(new DiagResult(DiagStatus.Fail, getString(R.string.ui_could_not_switch_to_jupiter_try_again), -1L));
                            return;
                        }
                    }
                    uiState.setDiagPrice(new DiagResult(DiagStatus.Pass, quote, SystemClock.elapsedRealtime() - t0));
                });
            } catch (Exception failure) {
                String message = priceError(failure, getString(R.string.ui_could_not_verify_the_price_check_your));
                ui.post(() -> {
                    if (!isDestroyed()) uiState.setDiagPrice(new DiagResult(DiagStatus.Fail, message, SystemClock.elapsedRealtime() - t0));
                });
            }
        });
    }

    private void quote() {
        if (!wasRunning) {
            note(getString(R.string.ui_start_kora_before_requesting_a_quote));
            return;
        }
        String token = secret;
        uiState.setDiagQuote(new DiagResult(DiagStatus.Running, getString(R.string.ui_simulating_neiro_fee_quote), -1L));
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
                        throw new IOException(getString(R.string.ui_mainnet_simulation_needs_a_funded_fee_payer));
                    }
                    if (reason.contains("rate limit") || reason.contains("429")) {
                        throw new IOException(getString(R.string.ui_pricing_or_rpc_rate_limit_retry_shortly));
                    }
                    throw new IOException(getString(R.string.ui_kora_could_not_price_the_sample_check));
                }
                JSONObject q = res.getJSONObject("result");
                if (!payer.equals(q.getString("signer_pubkey"))) throw new IOException(getString(R.string.ui_fee_payer_changed));
                ok = true;
                value = new BigDecimal(q.getString("fee_in_token")).movePointLeft(6).stripTrailingZeros().toPlainString()
                    + " NEIRO · " + q.getLong("fee_in_lamports") + " lamports (read-only)";
            } catch (Exception e) {
                value = getString(R.string.ui_quote_unavailable) + (e instanceof IOException ? e.getMessage() : getString(R.string.ui_check_the_node_and_retry));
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
        uiState.setDiagRpc(new DiagResult(DiagStatus.Running, getString(R.string.ui_requesting_blockhash_through_kora), -1L));
        String token = secret;
        io.execute(() -> {
            long t0 = SystemClock.elapsedRealtime();
            boolean ok = false;
            String result;
            try {
                result = "Blockhash " + Rpc.call("getBlockhash", token, 15000).getString("blockhash");
                ok = true;
            } catch (Exception e) {
                result = getString(R.string.ui_rpc_check_failed) + e.getMessage();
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
            if (readingStatus) {
                statusDirty = true;
                return;
            }
            readingStatus = true;
            statusDirty = false;
            long change = runChange;
            io.execute(() -> {
                String file = "";
                try { file = new String(Files.readAllBytes(OperatorService.statusFile(MainActivity.this).toPath()), StandardCharsets.UTF_8); } catch (Exception ignored) {}
                final String f = file;
                ui.post(() -> {
                    readingStatus = false;
                    if (statusDirty && resumed) scheduleStatus();
                    if (!resumed || change != runChange) return;
                    boolean present = servicePresent();
                    if (!present) {
                        stopRequested = false;
                        if (restartForSettings) {
                            restartForSettings = false;
                            autoSetup = true;
                            startNode();
                            return;
                        }
                    }
                    boolean stopping = present && (stopRequested || (f.equals("Stopped") && !starting));
                    // The service only writes Running after its native peer listener is ready.
                    boolean ok = present && !stopping && f.equals("Running");
                    if (stopping) ui.postDelayed(tick, 400);
                    boolean waiting = present && !stopping && (f.startsWith("Starting") || f.startsWith("Waiting"));

                    JSONObject info = operatorInfo();
                    String url = info.optString("url"), member = "", link = "";
                    try {
                        if (!ok) throw new IOException();
                        member = new String(Files.readAllBytes(new File(getFilesDir(), "membership-status").toPath()), StandardCharsets.UTF_8);
                        link = new String(Files.readAllBytes(new File(getFilesDir(), "relay-status").toPath()), StandardCharsets.UTF_8);
                    } catch (Exception ignored) {}

                    boolean connected = ok && link.equals("Connected");
                    boolean upgrade = member.startsWith("Upgrade relay · ");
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
                    uiState.setReceiptButtonLabel(pending ? getString(R.string.ui_pending) : getString(R.string.ui_receipt));

                    boolean showUrl = !url.isEmpty() && ((ok && listed) || url.equals(publishedUrl));
                    boolean startupFailed = f.startsWith("Startup failed");

                    String headline = stopping ? getString(R.string.ui_stopping)
                        : !ok ? (waiting ? getString(R.string.ui_starting) : startupFailed ? getString(R.string.ui_unable_to_start) : showUrl ? getString(R.string.ui_offline) : getString(R.string.ui_stopped))
                        : upgrade ? getString(R.string.ui_update_relay)
                        : link.equals("Verify relay") ? getString(R.string.ui_relay_needs_setup)
                        : listed ? (connected ? getString(R.string.ui_running) : link.equals("Reconnecting") ? getString(R.string.ui_reconnecting) : getString(R.string.ui_connecting))
                        : pending ? getString(R.string.ui_submitted)
                        : joined ? getString(R.string.ui_listed)
                        : needsSol ? getString(R.string.ui_add_sol)
                        : repair ? getString(R.string.ui_receive_neiro)
                        : ready ? getString(R.string.ui_review_listing)
                        : getString(R.string.ui_checking);

                    String hint = stopping ? getString(R.string.ui_disconnecting)
                        : !ok ? (waiting ? getString(R.string.ui_connecting_to_mainnet) : startupFailed ? f.replace("Startup failed · ", "") : showUrl ? getString(R.string.ui_start_to_serve_payments) : getString(R.string.ui_press_power_to_check_your_wallet_and))
                        : upgrade ? member.substring("Upgrade relay · ".length())
                        : link.equals("Verify relay") ? getString(R.string.ui_kora_is_running_locally_verify_or_upgrade)
                        : listed ? (connected ? getString(R.string.ui_accepting_payments) : getString(R.string.ui_connecting_operator_url))
                        : pending ? getString(R.string.ui_check_receipt_for_confirmation)
                        : joined ? getString(R.string.ui_checking_operator_listing)
                        : needsSol ? member.replace("Fund SOL · ", "")
                        : repair ? getString(R.string.ui_set_up_this_wallet_to_collect_neiro)
                        : ready ? getString(R.string.ui_check_your_public_address_pricing_and_sol)
                        : getString(R.string.ui_checking_mainnet_listing);

                    if (ok) starting = false;
                    else if (starting && !startupFailed) headline = getString(R.string.ui_starting);

                    uiState.setStatusHeadline(headline);
                    uiState.setStatusSubtitle(hint);
                    uiState.setRunningLive(ok && listed && connected);
                    uiState.setTransitioning(stopping || waiting || starting || (ok && !upgrade && !link.equals("Verify relay") && ((listed && !connected) || (!listed && !pending && !joined && !needsSol && !ready))));
                    uiState.setErrorState(startupFailed && !ok);

                    uiState.setListingUrl(url);
                    uiState.setShowListingUrl(showUrl);
                    uiState.setListingStatusText(publishedUrl == null && !url.isEmpty() ? getString(R.string.ui_checking_listing) : getString(R.string.ui_not_listed_yet));
                    uiState.setListingBadge(showUrl ? "Listed" : pending ? "Pending" : (publishedUrl == null && !url.isEmpty()) ? "Checking" : "Not listed");

                    String payer = info.optString("payer");
                    uiState.setPayerAddress(payer);
                    uiState.setManualSelection(info.optBoolean("manualSelection"));
                    uiState.setStorageProtection(info.optString("storage"));

                    watchBalance(payer, savedRpc());
                    if (info.has("payer") && balanceRefreshRequested) readBalance(false);

                    uiState.setSetupActionNeedsSol(needsSol);
                    boolean showSetup = ok && !pending && !joined && (needsSol || ready);
                    uiState.setRelayNeedsSetup(ok && (upgrade || link.equals("Verify relay")));
                    if (upgrade && !uiState.getApprovedRelay().isEmpty() && url.startsWith(uiState.getApprovedRelay() + "/"))
                        uiState.setLegacyPersonalOrigin(uiState.getApprovedRelay());
                    uiState.setSetupActionLabel(uiState.getRelayNeedsSetup() ? getString(R.string.ui_relay_settings) : showSetup ? (needsSol ? getString(R.string.ui_fund_sol) : repair ? getString(R.string.ui_review_setup) : getString(R.string.ui_review_costs)) : "");

                    if (resumed && ok && ready && !pending && !joined && autoSetup && !isFinishing()) {
                        autoSetup = false;
                        ui.post(() -> { if (resumed && change == runChange && !stopRequested) openListing(false); });
                    }

                    wasRunning = ok;
                    boolean active = ok || waiting || stopping;
                    uiState.setActive(active);
                    uiState.setStartEnabled(!active && !starting);
                    uiState.setStopEnabled(active && !stopping);
                    uiState.setOperatorRunningForProbe(ok);
                    uiState.setRelayConnected(ok && connected);
                });
            });
        }
    };

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        if (uiState != null) b.putInt("tab", uiState.getSelectedTab());
        b.putBoolean("stopRequested", stopRequested);
        b.putBoolean("restartForSettings", restartForSettings);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (uiState == null) return;
        resumed = true;
        statusObserver = new android.os.FileObserver(getFilesDir(), android.os.FileObserver.MOVED_TO | android.os.FileObserver.CLOSE_WRITE) {
            @Override public void onEvent(int event, String path) {
                if ("status".equals(path) || "operator-info.json".equals(path) || "membership-status".equals(path)
                        || "relay-status".equals(path)) ui.post(() -> { if (resumed) scheduleStatus(); });
            }
        };
        statusObserver.startWatching();
        uiState.setHasPersonalSetup(getSharedPreferences("cloudflare-claim", MODE_PRIVATE).contains("protectedSettings"));
        resumeCloudflareClaim();
        refreshSoon();
    }

    @Override
    public void onPause() {
        super.onPause();
        resumed = false;
        if (statusObserver != null) statusObserver.stopWatching();
        statusObserver = null;
        stopBalanceWatch();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(receiptRetry);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }
    private static long positiveUnits(String input, int decimals, String error) {
        try {
            long raw = new BigDecimal(input.trim()).movePointRight(decimals).longValueExact();
            if (raw > 0) return raw;
        } catch (ArithmeticException | NumberFormatException ignored) {}
        throw new IllegalArgumentException(error);
    }

}
