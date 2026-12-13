package com.neiropay.seeker;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.Future;
import android.view.WindowManager;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Builds a single, owner-reviewed transfer. This activity has no exported entry point. */
public class OwnerActivity extends androidx.appcompat.app.AppCompatActivity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private OwnerScreenState uiState;
    private boolean depositOnly;
    private boolean token;
    private TransferQuote shown;
    private TransferQuote pendingConfirmQuote;
    private long pendingConfirmRaw;
    private long unquotedNeiro = -1;
    private int generation;
    private String rpc, genesis, payer;
    private SharedPreferences history;
    private boolean busy, fund;
    private String connected = "";
    private CancellationSignal activeAuth;
    private final androidx.activity.result.ActivityResultLauncher<Intent> depositLauncher =
        registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) {
                setResult(RESULT_OK);
                finish();
            }
        });

    private String source() { return fund ? connected : payer; }
    private String dest() { return fund ? payer : connected; }
    private String unit() { return token ? "NEIRO" : "SOL"; }

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);
        fund = getIntent().getBooleanExtra("fund", false);
        token = getIntent().getBooleanExtra("neiro", false);
        connected = "";
        depositOnly = getIntent().getBooleanExtra("depositOnly", false);
        if (b != null) {
            connected = b.getString("source", "");
            token = b.getBoolean("token", false);
        }
        if (!connected.isEmpty()) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);

        uiState = new OwnerScreenState();
        uiState.setTitle(depositOnly ? getString(R.string.ui_deposit_address) : fund ? getString(R.string.ui_fund_wallet) : getString(R.string.ui_withdraw));
        uiState.setDepositOnly(depositOnly);
        uiState.setFund(fund);
        uiState.setToken(token);
        uiState.setConnectedAddress(connected);

        OwnerScreen.attach(this, uiState, new OwnerScreenCallbacks() {
            @Override public void onBack() { finish(); }
            @Override public void onSelectToken(boolean isNeiro) {
                if (busy || (history != null && history.contains("pending"))) return;
                token = isNeiro;
                uiState.setToken(isNeiro);
                uiState.setAmount("");
                uiState.setAmountError("");
                refresh();
            }
            @Override public void onAmountChanged(String value) {
                uiState.setAmount(value);
                uiState.setAmountError("");
                if (value != null && !value.isEmpty()) {
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                }
                validateInput();
            }
            @Override public void onChangeWallet() { chooseAccount(false); }
            @Override public void onShowDepositQr() {
                if (!busy) {
                    depositLauncher.launch(new Intent(OwnerActivity.this, OwnerActivity.class)
                        .putExtra("fund", true)
                        .putExtra("depositOnly", true));
                }
            }
            @Override public void onReview() { review(); }
            @Override public void onConfirmDialogApprove() {
                TransferQuote q = pendingConfirmQuote;
                long raw = pendingConfirmRaw;
                pendingConfirmQuote = null;
                pendingConfirmRaw = 0L;
                uiState.setConfirmDialog(null);
                if (q == null) return;
                if (fund) requestWallet(q, raw);
                else authorize(q.wire, q.expiry, raw, q);
            }
            @Override public void onConfirmDialogDismiss() {
                pendingConfirmQuote = null;
                pendingConfirmRaw = 0L;
                uiState.setConfirmDialog(null);
            }
            @Override public void onCheckTransferStatus() { reconcile(false); }
            @Override public void onResendTransfer() { reconcile(true); }
            @Override public void onCopyDepositAddress() { copyDeposit(); }
            @Override public void onRefreshDeposit() { readDeposit(); }
            @Override public void onCheckLatestDeposit() { finish(); }
        });

        try {
            JSONObject info = new WalletCatalog(this).info();
            payer = info.getString("payer");
            walletSuffix = new WalletCatalog(this).isOriginal(payer) ? "" : "-" + payer;
            genesis = info.getString("genesis");
            if (!OperatorKey.MAINNET.equals(genesis)) throw new Exception();
            rpc = SettingsVault.load(getSharedPreferences("settings", MODE_PRIVATE)).getString("rpc");
        } catch (Exception e) {
            uiState.setReady(false);
            uiState.setStatusText(getString(R.string.ui_start_the_operator_with_the_intended_rpc));
            return;
        }

        uiState.setPayerAddress(payer);
        if (depositOnly) {
            setupDepositPage();
            return;
        }
        String pendingSource = getSharedPreferences("settings", 0).getString(fundingPrefKey(), "");
        if (fund && !pendingSource.isEmpty() && getSharedPreferences(historyName(true, pendingSource), 0).contains("pending")) {
            connected = pendingSource;
        }
        setHistory();

        String prefill = b != null ? b.getString("amount", "") : getIntent().getStringExtra("amount");
        if (prefill != null && !prefill.isEmpty()) {
            uiState.setAmount(prefill);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        refresh();
    }

    private String walletSuffix = "";
    private String fundingPrefKey() { return "pendingFundingSource" + walletSuffix; }
    private String historyName(boolean funding, String source) {
        return (funding ? "fund-history-" + source : "owner-history-") + genesis + walletSuffix;
    }
    private void setHistory() {
        history = getSharedPreferences(historyName(fund, connected), 0);
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("source", connected);
        state.putBoolean("token", token);
        if (uiState != null) state.putString("amount", uiState.getAmount());
    }

    private void chooseAccount(boolean continueTransfer) {
        if (busy || history.contains("pending")) return;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        busy = true;
        validateInput();
        uiState.setStatusText(fund ? getString(R.string.ui_choose_the_wallet_to_fund_from) : getString(R.string.ui_choose_the_receiving_account_in_your_wallet));
        WalletLink.connect(this, (key, msg) -> {
            if (isDestroyed()) return;
            busy = false;
            if (key == null) {
                validateInput();
                uiState.setStatusText(msg);
                return;
            }
            String address = MainActivity.base58(key);
            if (address.equals(payer)) {
                validateInput();
                uiState.setStatusText(getString(R.string.ui_choose_a_wallet_other_than_this_operator));
                return;
            }
            connected = address;
            uiState.setConnectedAddress(connected);
            setHistory();
            if (continueTransfer) prepareReview();
            else refresh();
        });
    }

    private void setupDepositPage() {
        uiState.setDepositBalanceText(getString(R.string.ui_checking_operator_balance));
        String prior = getSharedPreferences("settings", 0).getString(fundingPrefKey(), "");
        uiState.setShowCheckLatestDeposit(!prior.isEmpty() && getSharedPreferences(historyName(true, prior), 0).contains("pending"));
        io.execute(() -> {
            try {
                com.google.zxing.common.BitMatrix qr = new com.google.zxing.qrcode.QRCodeWriter()
                    .encode(payer, com.google.zxing.BarcodeFormat.QR_CODE, 512, 512);
                int[] pixels = new int[512 * 512];
                for (int y = 0; y < 512; y++) {
                    for (int x = 0; x < 512; x++) {
                        pixels[y * 512 + x] = qr.get(x, y) ? Color.BLACK : Color.WHITE;
                    }
                }
                Bitmap bitmap = Bitmap.createBitmap(pixels, 512, 512, Bitmap.Config.ARGB_8888);
                runOnUiThread(() -> { if (!isDestroyed()) uiState.setQrBitmap(bitmap); });
            } catch (Exception ignored) {}
        });
    }

    private void copyDeposit() {
        getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("NPN Kora deposit address", payer));
        uiState.setStatusText(getString(R.string.ui_operator_address_copied));
    }

    private final Handler updates = new Handler(Looper.getMainLooper());
    private boolean foreground, readingDeposit, depositDirty, depositConnected;
    private long firstBalance = -1;
    private AccountWatch depositWatch;
    private Future<?> signatureWait;
    private int watchGeneration;
    private int fallbackDelay = 1500;
    private final Runnable recoverTransfer = () -> {
        if (foreground && !busy && history != null && history.contains("pending")) reconcile(false);
    };

    private void readDeposit() {
        if (!foreground || isDestroyed()) return;
        // A notification arriving during the baseline snapshot must not be lost.
        if (readingDeposit) {
            depositDirty = true;
            return;
        }
        readingDeposit = true;
        io.execute(() -> {
            try {
                Chain.checkMainnet(rpc);
                long sol = ((JSONObject) Chain.call(rpc, "getBalance",
                    new JSONArray().put(payer).put(new JSONObject().put("commitment", "confirmed")))).getLong("value");
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    uiState.setDepositBalanceLive(depositConnected);
                    uiState.setDepositBalanceText(getString(R.string.ui_operator_balance) + TransferQuote.units(sol, 9) + " SOL");
                    if (firstBalance >= 0 && sol > firstBalance && foreground) {
                        setResult(RESULT_OK);
                        finish();
                    }
                    firstBalance = sol;
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        uiState.setDepositBalanceLive(false);
                        if (firstBalance < 0) uiState.setDepositBalanceText(getString(R.string.ui_balance_unavailable));
                    }
                });
            } finally {
                runOnUiThread(() -> {
                    readingDeposit = false;
                    if (depositDirty) {
                        depositDirty = false;
                        readDeposit();
                    }
                });
            }
        });
    }

    private void cancelWatch() {
        watchGeneration++;
        updates.removeCallbacks(recoverTransfer);
        if (signatureWait != null) signatureWait.cancel(true);
        signatureWait = null;
    }

    private void watchTransfer() {
        cancelWatch();
        if (!foreground || busy || history == null || !history.contains("pending")) return;
        String saved = history.getString("pending", "");
        String signature;
        try {
            signature = new JSONObject(saved).optString("signature");
        } catch (Exception malformed) {
            uiState.setStatusText(getString(R.string.ui_transfer_receipt_is_unreadable_check_your_wallet));
            return;
        }
        if (signature.isEmpty()) {
            // The external wallet may have submitted without returning its signature.
            scheduleRecovery();
            return;
        }
        int generation = watchGeneration;
        signatureWait = Chain.IO.submit(() -> {
            String result = Engine.waitSignature(rpc, signature, "finalized", 45_000);
            updates.post(() -> {
                if (!foreground || generation != watchGeneration || isDestroyed()) return;
                if (!saved.equals(history.getString("pending", ""))) return;
                if (result.startsWith("fallback:")) scheduleRecovery();
                else recoverTransfer.run();
            });
        });
    }

    private void scheduleRecovery() {
        updates.removeCallbacks(recoverTransfer);
        updates.postDelayed(recoverTransfer, fallbackDelay);
        fallbackDelay = Math.min(fallbackDelay * 2, 30_000);
    }

    @Override public void onResume() {
        super.onResume();
        foreground = true;
        if (depositOnly && payer != null && !ProviderRpc.savedUrl(rpc, true).isEmpty()) {
            readDeposit();
            int generation = watchGeneration;
            depositWatch = new AccountWatch(rpc, "confirmed", new AccountWatch.Listener() {
                @Override public void status(boolean ready) {
                    updates.post(() -> {
                        if (!foreground || watchGeneration != generation) return;
                        depositConnected = ready;
                        uiState.setDepositBalanceLive(ready && firstBalance >= 0);
                        if (ready) readDeposit();
                    });
                }
                @Override public void changed(String account, boolean removed) {
                    updates.post(() -> { if (watchGeneration == generation) readDeposit(); });
                }
            }, payer);
        } else {
            recoverTransfer.run();
        }
    }

    @Override public void onPause() {
        foreground = false;
        depositConnected = false;
        if (depositOnly) uiState.setDepositBalanceLive(false);
        cancelWatch();
        if (depositWatch != null) depositWatch.close();
        depositWatch = null;
        super.onPause();
    }

    private boolean legacyReceipt() {
        try {
            return new JSONObject(history.getString("pending", "{}")).has("wire");
        } catch (Exception e) {
            return false;
        }
    }

    private long rawAmount() {
        try {
            return new BigDecimal(uiState.getAmount().trim()).movePointRight(token ? 6 : 9).longValueExact();
        } catch (Exception e) {
            return -1;
        }
    }

    private void validateInput() {
        if (history == null) return;
        boolean pending = history.contains("pending");
        uiState.setBusy(busy);
        uiState.setHasPending(pending);
        uiState.setShowResend(!fund || legacyReceipt());
        long maxRaw = 0L;
        if (!busy && !pending) {
            if (shown != null && shown.maximum() > 0) maxRaw = shown.maximum();
            else if (!fund && token && unquotedNeiro > 0) maxRaw = unquotedNeiro;
        }
        uiState.setMaxRawAmount(maxRaw);
        if (pending && uiState.getStatusText().isEmpty()) {
            uiState.setStatusText(getString(R.string.ui_waiting_for_your_previous_transfer));
        }
    }

    private long operatorSol() throws Exception {
        Chain.checkMainnet(rpc);
        return ((JSONObject) Chain.call(rpc, "getBalance", new JSONArray().put(payer))).getLong("value");
    }

    private void refresh() {
        final int request = ++generation;
        final boolean selected = token;
        shown = null;
        unquotedNeiro = -1;
        uiState.setStatusText("");
        uiState.setAvailableHeadline("—");
        uiState.setAvailableFeeSol("");
        uiState.setNetworkFeeText("");
        uiState.setAccountRentText("");
        validateInput();

        if (connected.isEmpty() && fund) {
            uiState.setAvailableSummary(getString(R.string.ui_your_wallet_will_show_the_exact_transfer));
            return;
        }
        uiState.setAvailableSummary(getString(R.string.ui_checking_balance));
        io.execute(() -> {
            try {
                if (connected.isEmpty()) {
                    long sol = operatorSol();
                    long neiro = selected ? TransferQuote.operatorNeiro(rpc, payer) : 0;
                    runOnUiThread(() -> {
                        if (!isDestroyed() && request == generation) {
                            unquotedNeiro = selected ? neiro : -1;
                            uiState.setAvailableHeadline(selected
                                ? TransferQuote.units(neiro, 6) + " NEIRO"
                                : TransferQuote.units(sol, 9) + " SOL");
                            uiState.setAvailableFeeSol(selected ? TransferQuote.units(sol, 9) + " SOL" : "");
                            uiState.setAvailableSummary("");
                            validateInput();
                            if (sol == 0) uiState.setStatusText(getString(R.string.ui_fund_the_operator_with_sol_before_withdrawing));
                        }
                    });
                    return;
                }
                TransferQuote q = TransferQuote.load(rpc, source(), dest(), 1, selected);
                runOnUiThread(() -> {
                    if (isDestroyed() || generation != request) return;
                    showQuote(q);
                    validateInput();
                    if (q.maximum() == 0) uiState.setStatusText(q.problem(OwnerActivity.this, 1));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed() && generation == request) {
                        uiState.setAvailableSummary(getString(R.string.ui_balance_unavailable_confirm_to_retry));
                    }
                });
            }
        });
    }

    private void showQuote(TransferQuote q) {
        shown = q;
        uiState.setAvailableHeadline(TransferQuote.units(token ? q.neiro : q.maximum(), token ? 6 : 9) + " " + unit());
        uiState.setAvailableFeeSol("");
        uiState.setNetworkFeeText(TransferQuote.units(q.fee, 9) + " SOL");
        uiState.setAccountRentText(q.rent > 0 ? TransferQuote.units(q.rent, 9) + " SOL" : "");
        uiState.setAvailableSummary("");
    }

    private void review() {
        if (busy || history.contains("pending")) return;
        if (rawAmount() <= 0) {
            uiState.setAmountError(getString(R.string.ui_positive_amount, unit()));
            return;
        }
        ++generation;
        if (!connected.isEmpty()) {
            prepareReview();
            return;
        }
        if (fund) {
            chooseAccount(true);
            return;
        }
        busy = true;
        validateInput();
        uiState.setStatusText(getString(R.string.ui_checking_operator_funds));
        io.execute(() -> {
            try {
                long sol = operatorSol();
                long neiro = token ? TransferQuote.operatorNeiro(rpc, payer) : 0;
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    validateInput();
                    if (token && rawAmount() > neiro) {
                        uiState.setAmountError(getString(R.string.ui_amount_exceeds_your_available_neiro));
                        return;
                    }
                    if (sol == 0 || (!token && sol <= rawAmount())) {
                        uiState.setStatusText(getString(R.string.ui_insufficient_operator_sol_for_this_amount_and));
                        return;
                    }
                    chooseAccount(true);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        busy = false;
                        validateInput();
                        uiState.setStatusText(getString(R.string.ui_unable_to_verify_funds_tap_confirm_to));
                    }
                });
            }
        });
    }

    private void prepareReview() {
        final long raw = rawAmount();
        final boolean selected = token;
        busy = true;
        validateInput();
        uiState.setStatusText(getString(R.string.ui_checking_amount_and_network_fee));
        io.execute(() -> {
            try {
                TransferQuote q = TransferQuote.load(rpc, source(), dest(), raw, selected);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    busy = false;
                    showQuote(q);
                    validateInput();
                    String problem = q.problem(OwnerActivity.this, raw);
                    if (!problem.isEmpty()) {
                        uiState.setStatusText(problem);
                        return;
                    }
                    uiState.setStatusText("");
                    if (fund && q.rent == 0) {
                        requestWallet(q, raw);
                        return;
                    }
                    pendingConfirmQuote = q;
                    pendingConfirmRaw = raw;
                    uiState.setConfirmDialog(new OwnerConfirmDialogData(
                        fund ? getString(R.string.ui_confirm_token_account_rent) : getString(R.string.ui_confirm_withdrawal),
                        TransferQuote.units(raw, selected ? 6 : 9) + " " + unit(),
                        fund ? getString(R.string.ui_to_your_operator_wallet) : getString(R.string.ui_to_your_receiving_wallet),
                        dest(),
                        TransferQuote.units(q.fee, 9) + " SOL",
                        q.rent > 0 ? TransferQuote.units(q.rent, 9) + " SOL" : "",
                        fund ? getString(R.string.ui_approve_in_wallet) : getString(R.string.ui_approve_on_phone)
                    ));
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isDestroyed()) {
                        busy = false;
                        shown = null;
                        validateInput();
                        uiState.setStatusText(getString(R.string.ui_unable_to_verify_the_transfer_tap_confirm));
                    }
                });
            }
        });
    }

    private void verifyBeforeSigning(long raw, TransferQuote approved) throws Exception {
        TransferQuote fresh = TransferQuote.load(rpc, source(), dest(), raw, approved.token);
        String problem = fresh.problem(OwnerActivity.this, raw);
        if (!problem.isEmpty()) throw new IllegalStateException(problem);
        if (fresh.fee > approved.fee || fresh.rent > approved.rent) {
            throw new IllegalStateException(getString(R.string.ui_the_fee_or_rent_changed_review_again));
        }
    }

    private void requestWallet(TransferQuote q, long raw) {
        busy = true;
        validateInput();
        uiState.setStatusText(getString(R.string.ui_approve_deposit, unit()));
        final JSONObject intent = new JSONObject();
        WalletLink.sendFunding(this, Listing.key(connected), q.wire, () -> {
            getSharedPreferences("settings", 0).edit().putString(fundingPrefKey(), connected).commit();
            intent.put("draft", Listing.b64(q.wire)).put("expiry", q.expiry).put("slot", q.slot);
            synchronized (OwnerActivity.class) {
                if (history.contains("pending") || !history.edit().putString("pending", intent.toString()).commit()) {
                    throw new Exception(getString(R.string.ui_check_your_previous_transfer));
                }
            }
        }, (sig, message) -> {
            if (sig != null) {
                try {
                    byte[] spki = Arrays.copyOf(android.util.Base64.decode("MCowBQYDK2VwAyEA", 0), 44);
                    System.arraycopy(Listing.key(connected), 0, spki, 12, 32);
                    Signature verify = Signature.getInstance("Ed25519");
                    verify.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(spki)));
                    verify.update(q.wire, 65, q.wire.length - 65);
                    if (verify.verify(sig)) {
                        synchronized (OwnerActivity.class) {
                            String before = intent.toString();
                            if (before.equals(history.getString("pending", ""))) {
                                history.edit().putString("pending", intent.put("signature", MainActivity.base58(sig)).toString()).commit();
                            }
                        }
                    }
                } catch (Exception ignored) {} // Recover from the exact unsigned message if the wallet reply is unavailable.
            }
            if (isDestroyed()) return;
            busy = false;
            validateInput();
            uiState.setStatusText(history.contains("pending") ? getString(R.string.ui_waiting_for_mainnet_confirmation) : message);
            if (history.contains("pending")) watchTransfer();
        });
    }

    private String locateDeposit(JSONObject p) throws Exception {
        byte[] reviewed = android.util.Base64.decode(p.getString("draft"), 0);
        String before = "";
        for (int page = 0; page < 20; page++) {
            JSONObject cfg = new JSONObject().put("limit", 50).put("commitment", "finalized");
            if (!before.isEmpty()) cfg.put("before", before);
            JSONArray rows = (JSONArray) Chain.call(rpc, "getSignaturesForAddress", new JSONArray().put(payer).put(cfg));
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.getJSONObject(i);
                if (row.getLong("slot") < p.getLong("slot")) return "";
                before = row.getString("signature");
                JSONObject opts = new JSONObject().put("encoding", "base64").put("commitment", "finalized").put("maxSupportedTransactionVersion", 0);
                Object found = Chain.call(rpc, "getTransaction", new JSONArray().put(before).put(opts));
                if (!(found instanceof JSONObject)) throw new java.io.IOException(getString(R.string.ui_wallet_history_unavailable));
                byte[] actual = android.util.Base64.decode(((JSONObject) found).getJSONArray("transaction").getString(0), 0);
                if (actual.length == reviewed.length && actual[0] == 1
                    && Arrays.equals(actual, 65, actual.length, reviewed, 65, reviewed.length)) {
                    return before;
                }
            }
            if (rows.length() < 50) return "";
        }
        throw new java.io.IOException(getString(R.string.ui_unable_to_verify_wallet_history));
    }

    private void authorize(byte[] draft, long expiry, long raw, TransferQuote approved) {
        busy = true;
        validateInput();
        int types = BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        CancellationSignal cancel = new CancellationSignal();
        activeAuth = cancel;
        new BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.ui_approve_operator_withdrawal))
            .setAllowedAuthenticators(types)
            .build()
            .authenticate(cancel, getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationError(int code, CharSequence message) {
                    if (isDestroyed()) return;
                    busy = false;
                    validateInput();
                    uiState.setStatusText(message.toString());
                }

                @Override
                public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                    if (isDestroyed() || isFinishing()) return;
                    busy = false;
                    execute(() -> {
                        if (history.contains("pending")) throw new Exception(getString(R.string.ui_check_the_previous_withdrawal_first));
                        verifyBeforeSigning(raw, approved);
                        OperatorKey key = new OperatorKey(OwnerActivity.this, genesis);
                        if (!MainActivity.base58(key.address).equals(payer)) throw new Exception(getString(R.string.ui_operator_key_changed));
                        byte[] sig = key.signTransaction(draft);
                        byte[] wire = draft.clone();
                        System.arraycopy(sig, 0, wire, 1, 64);
                        JSONObject pending = new JSONObject()
                            .put("signature", MainActivity.base58(sig))
                            .put("wire", Listing.b64(wire))
                            .put("expiry", expiry);
                        synchronized (OwnerActivity.class) {
                            if (history.contains("pending") || !history.edit().putString("pending", pending.toString()).commit()) {
                                throw new Exception(getString(R.string.ui_check_your_previous_transfer_first));
                            }
                        }
                        broadcast(pending);
                        return getString(R.string.ui_submitted_waiting_for_solana);
                    });
                }
            });
    }

    private void checkCluster() throws Exception {
        Chain.checkMainnet(rpc);
    }

    private void broadcast(JSONObject p) throws Exception {
        Object sig = Chain.call(rpc, "sendTransaction", new JSONArray()
            .put(p.getString("wire"))
            .put(new JSONObject().put("encoding", "base64").put("skipPreflight", false).put("preflightCommitment", "confirmed")));
        if (!sig.equals(p.getString("signature"))) {
            throw new Exception(getString(R.string.ui_submission_uncertain_check_the_saved_signature));
        }
    }

    // Keep saved states and confirmation checks independent of the UI language.
    private String displayReceipt(String result) {
        int split = result.indexOf(" · ");
        if (split < 0) return result;
        String suffix = result.substring(split);
        return switch (result.substring(0, split)) {
            case "Confirmed" -> getString(R.string.ui_confirmed) + suffix;
            case "Failed on chain" -> getString(R.string.ui_chain_failed) + suffix;
            case "Expired with no transaction found by this RPC" -> getString(R.string.ui_transfer_expired) + suffix;
            default -> result;
        };
    }

    private void reconcile(boolean retry) {
        if (busy) return;
        cancelWatch();
        execute(() -> {
            String saved = history.getString("pending", null);
            if (saved == null) return history.getString("last", getString(R.string.ui_no_withdrawal_pending));
            checkCluster();
            JSONObject p = new JSONObject(saved);
            String sig = p.optString("signature");
            if (sig.isEmpty() && p.has("draft")) {
                long height = ((Number) Chain.call(rpc, "getBlockHeight",
                    new JSONArray().put(new JSONObject().put("commitment", "finalized")))).longValue();
                sig = locateDeposit(p);
                if (sig.isEmpty()) {
                    if (height <= p.getLong("expiry")) return getString(R.string.ui_waiting_for_wallet_confirmation);
                    history.edit().remove("pending").commit();
                    return getString(R.string.ui_deposit_expired_no_matching_transfer_was_found);
                }
                p.put("signature", sig);
                history.edit().putString("pending", p.toString()).commit();
            }
            JSONObject config = new JSONObject().put("searchTransactionHistory", true);
            JSONArray args = new JSONArray().put(new JSONArray().put(sig)).put(config);
            JSONObject record = ((JSONObject) Chain.call(rpc, "getSignatureStatuses", args)).getJSONArray("value").optJSONObject(0);
            String outcome;
            if (record != null) {
                String state = record.optString("confirmationStatus");
                if (!state.equals("finalized")) return getString(R.string.ui_awaiting_confirmation_2) + sig;
                outcome = record.isNull("err") ? "Confirmed" : "Failed on chain";
            } else {
                long height = ((Number) Chain.call(rpc, "getBlockHeight",
                    new JSONArray().put(new JSONObject().put("commitment", "finalized")))).longValue();
                if (height <= p.getLong("expiry")) {
                    if (retry && p.has("wire")) broadcast(p);
                    return getString(R.string.ui_awaiting_confirmation_2) + sig;
                }
                // Recheck history after observing finalized expiry.
                if (((JSONObject) Chain.call(rpc, "getSignatureStatuses", args)).getJSONArray("value").optJSONObject(0) != null) {
                    return getString(R.string.ui_check_confirmation_again) + sig;
                }
                outcome = "Expired with no transaction found by this RPC";
            }
            String text = outcome + " · " + sig;
            if (!history.edit().remove("pending").putString("last", text).commit()) {
                throw new Exception(getString(R.string.ui_unable_to_save_status));
            }
            return text;
        });
    }

    private void execute(Callable<String> action) {
        if (busy) return;
        busy = true;
        validateInput();
        uiState.setStatusText(getString(R.string.ui_checking_the_operator_account));
        io.execute(() -> {
            String value;
            try {
                value = action.call();
            } catch (Exception e) {
                value = getString(R.string.ui_transfer_status) + (e instanceof java.io.IOException
                    ? getString(R.string.ui_rpc_unavailable_check_the_saved_transfer_status)
                    : e.getMessage());
            }
            final String result = value;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                busy = false;
                validateInput();
                uiState.setStatusText(displayReceipt(result));
                if (history.contains("pending")) {
                    watchTransfer();
                    return;
                }
                fallbackDelay = 1500;
                if ((fund || getIntent().getBooleanExtra("neiro", false)) && result.startsWith("Confirmed · ")) {
                    setResult(RESULT_OK);
                    finish();
                } else if (!history.contains("pending") && (result.startsWith("Confirmed") || result.startsWith("Failed") || result.startsWith("Expired"))) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected void onDestroy() {
        if (activeAuth != null) activeAuth.cancel();
        if (isFinishing()) WalletLink.temporaryAuth = "";
        io.shutdown();
        super.onDestroy();
    }
}
