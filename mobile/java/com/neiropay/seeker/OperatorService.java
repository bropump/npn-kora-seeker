package com.neiropay.seeker;

import org.json.JSONObject;

import android.app.*;
import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import android.util.AtomicFile;

public class OperatorService extends Service {
    static final String RECHECK = "com.neiropay.seeker.RECHECK";
    static final String CHANGE_PRICE_FEED = "com.neiropay.seeker.CHANGE_PRICE_FEED";
    static final String CHANGE_RELAY = "com.neiropay.seeker.CHANGE_RELAY";
    static final String RELAY_REMOVED = "com.neiropay.seeker.RELAY_REMOVED";
    static final String STOP = "com.neiropay.seeker.STOP";
    static File statusFile(Context c) { return new File(c.getFilesDir(), "status"); }
    static File sessionFile(Context c) { return new File(c.getNoBackupFilesDir(), "operator-session"); }
    static void forget(Context c) { new AtomicFile(sessionFile(c)).delete(); }
    private void saveSession(org.json.JSONObject settings) throws Exception {
        AtomicFile file = new AtomicFile(sessionFile(this)); FileOutputStream stream = file.startWrite();
        try {
            stream.write(SettingsVault.seal(settings).getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (Exception e) { file.failWrite(stream); throw e; }
    }
    private void writeOperatorInfo() throws IOException {
        // The advertised URL may be a custom domain. Device probes always use the authenticated relay.
        if (operatorKey != null && !socketOrigin.isEmpty()) {
            try { node.value.put("probeUrl", publicAddress(socketOrigin)); }
            catch (org.json.JSONException e) { throw new IOException(e); }
        }
        AtomicFile file = new AtomicFile(new File(getFilesDir(), "operator-info.json"));
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(node.value.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(stream);
        } catch (Exception e) {
            file.failWrite(stream);
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        }
    }
    private PowerManager.WakeLock cpu;
    private volatile boolean active, stopping;
    private Thread worker;

    private volatile PeerTls tls;
    private OperatorKey operatorKey;
    private boolean sharedRoutes, nodeRoutes;
    private RelayIdentity identity;
    private String publicAddress(String origin) {
        return nodeRoutes ? RelayIdentity.url(origin, identity.id) : Relay.publicUrl(origin, operatorKey.address, sharedRoutes);
    }
    private String checkedCustomOrigin = "";
    private volatile Intent requestedRelay;
    private String relayOrigin = "", socketOrigin = "", peerToken = "";
    private volatile Relay relay;
    private String sessionRpc;
    private volatile String connectedState = "";
    private final java.util.concurrent.ScheduledExecutorService membership = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
    private synchronized void writeMembership(String value) {
        if (stopping) return;
        try {
            AtomicFile f = new AtomicFile(new File(getFilesDir(), "membership-status")); FileOutputStream stream = f.startWrite();
            try { stream.write(value.getBytes(StandardCharsets.UTF_8)); f.finishWrite(stream); } catch (Exception e) { f.failWrite(stream); }
        } catch (Exception ignored) {}
    }
    private Object readOwnListing() throws Exception {
        String rpc = sessionRpc;
        String payer = MainActivity.base58(operatorKey.address);
        Listing entry = new Listing(this, rpc, publicAddress(relayOrigin), publicAddress(socketOrigin), peerToken, payer);
        Chain.checkMainnet(rpc);
        ListingRecord.Verified current = entry.readRecord();
        return current == null ? JSONObject.NULL : current.account;
    }
    private boolean managedRelay() {
        return Relay.DEFAULT_ORIGIN.equals(relayOrigin);
    }
    private void prewarmHotCaches() {
        Engine.prewarmPrices();
    }
    private synchronized void updateRelay(boolean listed) {
        if (stopping || tls == null || relayOrigin.isEmpty()) return;
        if (!listed && managedRelay() && !nodeRoutes) {
            if (relay != null) { relay.close(); relay = null; }
            relayStatus("Awaiting listing");
        } else if (relay == null) {
            relayStatus("Connecting");
            relay = new Relay(this, socketOrigin, operatorKey, nodeRoutes ? identity : null, peerToken, tls.backend, listed, sharedRoutes, this::relayStatus, this::prewarmHotCaches, this::canServePaidRequest, this::readOwnListing);
        } else { relay.setPayments(listed); }
    }
    // Only the single membership executor accesses localConfig/bootstrapRetry. Settings changes restart Kora.
    private static final long MEMBERSHIP_TTL_MS = 15 * 60_000L;
    private static final long RECONNECT_SKIP_MS = 60_000L;
    private PeerTls configPeer;
    private JSONObject localConfig;
    private java.util.concurrent.ScheduledFuture<?> bootstrapRetry;
    private int bootstrapDelaySec = 15;
    private volatile Relay checkedRelay;
    private volatile long checkedAt;
    private boolean canServePaidRequest(Relay source) throws Exception {
        if (stopping || relay != source || !source.payments) return false;
        if (checkedRelay == source && SystemClock.elapsedRealtime() - checkedAt < MEMBERSHIP_TTL_MS) {
            return true;
        }
        return membership.submit(() -> {
            if (stopping || relay != source || !source.payments) return false;
            if (checkedRelay != source || SystemClock.elapsedRealtime() - checkedAt >= MEMBERSHIP_TTL_MS) {
                syncMembership();
            }
            return !stopping && relay == source && checkedRelay == source && source.payments;
        }).get(20, java.util.concurrent.TimeUnit.SECONDS);
    }
    private void cancelBootstrapRetry() {
        if (bootstrapRetry != null) {
            bootstrapRetry.cancel(false);
            bootstrapRetry = null;
        }
    }
    private void scheduleBootstrapRetry() {
        cancelBootstrapRetry();
        if (stopping || tls == null || relayOrigin.isEmpty() || membership.isShutdown()) return;
        int delay = bootstrapDelaySec;
        bootstrapDelaySec = Math.min(60, bootstrapDelaySec * 2);
        bootstrapRetry = membership.schedule(this::syncMembership, delay, java.util.concurrent.TimeUnit.SECONDS);
    }
    private void syncMembership() {
        cancelBootstrapRetry();
        checkedRelay = null;
        try {
            if (stopping || tls == null || relayOrigin.isEmpty()) return;
            if ((nodeRoutes || !managedRelay()) && !"Connected".equals(connectedState)) {
                writeMembership("Connecting your URL…");
                // The authenticated relay callback resumes membership verification.
                return;
            }
            String key = MainActivity.base58(operatorKey.address), url = publicAddress(relayOrigin);
            Listing entry = new Listing(this, sessionRpc, url, publicAddress(socketOrigin), peerToken, key);
            PeerTls currentPeer = tls;
            entry.prepare(currentPeer == configPeer ? localConfig : null);
            if (tls != currentPeer || currentPeer == null) return;
            configPeer = currentPeer;
            localConfig = entry.localConfig;
            if (stopping || !url.equals(publicAddress(relayOrigin))) return;
            if (entry.unchanged) {
                bootstrapDelaySec = 15;
                long verifiedAt = SystemClock.elapsedRealtime();
                if (relay != null) {
                    checkedRelay = relay;
                    checkedAt = verifiedAt;
                }
                updateRelay(true);
                checkedRelay = relay;
                checkedAt = verifiedAt;
                writeMembership("Listed on mainnet");
                return;
            }
            updateRelay(false);
            long balance = ((org.json.JSONObject) Chain.call(sessionRpc, "getBalance", new org.json.JSONArray().put(key))).getLong("value");
            long reserve = Chain.rentExemption(sessionRpc, 0);
            long needed = Listing.shortfall(balance, entry.setupCost(), reserve);
            writeMembership(needed > 0 ? "Fund SOL · " + entry.fundingTerms(needed, reserve) : entry.recordMatches ? "Set up NEIRO fee account" : "Ready to list · approve setup");
            if (!watchingAccounts) scheduleBootstrapRetry();
        } catch (RelayVerifier.UpgradeRequired upgrade) {
            updateRelay(false);
            writeMembership("Upgrade relay · " + upgrade.getMessage());
        } catch (Exception e) {
            writeMembership("Checking mainnet listing…");
            scheduleBootstrapRetry();
        }
    }

    private volatile AccountWatch accountWatch;
    private volatile boolean watchingAccounts;
    private final java.util.concurrent.atomic.AtomicBoolean recheckQueued = new java.util.concurrent.atomic.AtomicBoolean();

    private void watchMembership() throws Exception {
        String payer = MainActivity.base58(operatorKey.address);
        String feeAccount = Engine.feeAddress(operatorKey.address);
        ListingRecord records = new ListingRecord(identity.id, payer, "");
        accountWatch = new AccountWatch(sessionRpc, "finalized", new AccountWatch.Listener() {
            @Override public void status(boolean ready) {
                boolean previous = watchingAccounts;
                watchingAccounts = ready;
                if (ready || previous) scheduleAccountCheck();
            }
            @Override public void changed(String account, boolean removed) {
                // Routine balance changes on a listed operator need no membership query.
                if (checkedRelay != null && (payer.equals(account) || (feeAccount.equals(account) && !removed))) return;
                checkedRelay = null;
                scheduleAccountCheck();
            }
        }, records.deviceRecord, records.legacyRecord, payer, feeAccount);
    }

    private void scheduleAccountCheck() {
        if (stopping || membership.isShutdown() || !recheckQueued.compareAndSet(false, true)) return;
        try {
            membership.schedule(() -> {
                recheckQueued.set(false);
                syncMembership();
            }, 200, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException stopped) {
            recheckQueued.set(false);
        }
    }

    private boolean publicPayments;
    private synchronized void relayStatus(String value) {
        if (stopping && !"Offline".equals(value)) return;
        boolean reconnected = "Connected".equals(value) && !"Connected".equals(connectedState);
        connectedState = value;
        if (reconnected && !stopping && !membership.isShutdown()
                && (checkedRelay != relay || SystemClock.elapsedRealtime() - checkedAt >= RECONNECT_SKIP_MS)) {
            membership.execute(this::syncMembership);
        }
        try {
            android.util.AtomicFile f = new android.util.AtomicFile(new File(getFilesDir(), "relay-status")); FileOutputStream stream = f.startWrite();
            try { stream.write(value.getBytes(StandardCharsets.UTF_8)); f.finishWrite(stream); } catch (Exception e) { f.failWrite(stream); }
        } catch (Exception ignored) {}
    }
    private JSONObjectHolder node;
    private static class JSONObjectHolder { final org.json.JSONObject value = new org.json.JSONObject(); }
    private void dropRevokedRelay() {
        if (stopping || !PhoneRelay.isWorker(socketOrigin) || PhoneRelay.permitted(this, socketOrigin)
                || (PhoneRelay.customWorker(relayOrigin) && relayOrigin.equals(checkedCustomOrigin))) return;
        if (relay != null) { relay.close(); relay = null; }
        checkedRelay = null;
        relayOrigin = socketOrigin = Relay.DEFAULT_ORIGIN;
        sharedRoutes = true;
        if (node != null && operatorKey != null) {
            try {
                node.value.put("url", publicAddress(relayOrigin));
                writeOperatorInfo();
            } catch (Exception e) { state("Unable to refresh operator address"); }
        }
        if (tls != null && !membership.isShutdown()) {
            updateRelay(false);
            membership.execute(this::syncMembership);
        }
    }

    @SuppressWarnings("unused")
    private synchronized void peerPort(int port) throws Exception {
        if (port == 0) { if (relay != null) { relay.close(); relay = null; } if (tls != null) { tls.close(); tls = null; } return; }
        if (stopping) throw new IOException("Operator stopped");
        dropRevokedRelay();
        tls = new PeerTls(port);
        node.value.put("pem", tls.pem);
        writeOperatorInfo();
        watchMembership();
        prewarmHotCaches();
        relayStatus(relayOrigin.isEmpty() ? "Disabled" : "Awaiting listing");
        updateRelay(false);
        Intent selected = requestedRelay;
        if (selected != null) membership.execute(() -> switchRelay(selected));
        if (managedRelay()) membership.execute(this::syncMembership);
        writeMembership("Checking mainnet listing…");
        state("Running");
        getSystemService(NotificationManager.class).notify(23, notice(getString(R.string.ui_mainnet_operator_started)));
    }
    private synchronized void state(String value) {
        if (stopping && !"Stopped".equals(value)) return;
        AtomicFile file = new AtomicFile(statusFile(this));
        FileOutputStream out = null;
        try {
            out = file.startWrite(); out.write(value.getBytes(StandardCharsets.UTF_8)); file.finishWrite(out);
        } catch (IOException e) { if (out != null) file.failWrite(out); }
    }
    private Notification notice(String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("operator", getString(R.string.ui_kora_operator), NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, OperatorService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "operator").setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("NPN Kora").setContentText(text)
            .setContentIntent(open).setOngoing(true).addAction(0, getString(R.string.ui_stop), stop).build();
    }
    private synchronized void switchRelay(Intent request) {
        if (stopping || request != requestedRelay || operatorKey == null || node == null || tls == null) return;
        try {
            org.json.JSONObject choice = new org.json.JSONObject().put(PhoneRelay.APPROVED, request.getStringExtra(PhoneRelay.APPROVED))
                    .put(PhoneRelay.CUSTOM, request.getStringExtra(PhoneRelay.CUSTOM));
            for (String field : new String[]{"relayChoice",PhoneRelay.PREVIOUS_WORKER,"customRelayWallet",RelayIdentity.NODE})
                choice.put(field, request.getStringExtra(field));
            String origin = Relay.origin(request.getStringExtra("relay"));
            String socket = PhoneRelay.transport(this, choice, origin, MainActivity.base58(operatorKey.address));
            if (!PhoneRelay.allowed(this, choice, origin)) throw new IOException("Unverified relay");
            boolean routes = request.getBooleanExtra("sharedRoutes", true);
            boolean useNode = request.getBooleanExtra(RelayIdentity.NODE_ROUTES, nodeRoutes);
            RelayIdentity.requireIdentity(choice.optString(RelayIdentity.NODE), identity.id);
            if (origin.equals(relayOrigin) && socket.equals(socketOrigin) && routes == sharedRoutes && useNode == nodeRoutes) return;
            checkedRelay = null;
            if (relay != null && (!socket.equals(socketOrigin) || routes != sharedRoutes || useNode != nodeRoutes)) { relay.close(); relay = null; }
            socketOrigin = socket;
            checkedCustomOrigin = choice.optString(PhoneRelay.CUSTOM);
            relayOrigin = origin;
            sharedRoutes = routes;
            nodeRoutes = useNode;
            node.value.put("url", publicAddress(origin));
            writeOperatorInfo();
            writeMembership("Checking mainnet listing…");
            relayStatus("Connecting");
            updateRelay(false);
            if (managedRelay()) membership.execute(this::syncMembership);
        } catch (Exception e) { writeMembership("Could not switch relay. Check relay settings."); }
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && CHANGE_PRICE_FEED.equals(intent.getAction())) {
            if (active && !stopping) {
                try { Engine.reloadPriceFeed(this); }
                catch (Exception failure) { state("Unable to load saved price feed. Restart the operator."); }
            } else if (!active) stopSelf();
            return active ? START_STICKY : START_NOT_STICKY;
        }
        if (intent != null && CHANGE_RELAY.equals(intent.getAction())) {
            requestedRelay = intent;
            if (active && !stopping) membership.execute(() -> switchRelay(intent));
            else if (!active) stopSelf();
            return active ? START_STICKY : START_NOT_STICKY;
        }
        if (intent != null && RELAY_REMOVED.equals(intent.getAction())) {
            synchronized (this) { dropRevokedRelay(); }
            if (!active) stopSelf();
            return active ? START_STICKY : START_NOT_STICKY;
        }
        if (intent != null && RECHECK.equals(intent.getAction())) {
            if (active && !stopping) membership.execute(() -> { bootstrapDelaySec = 15; syncMembership(); }); else if (!active) stopSelf();
            return active ? START_STICKY : START_NOT_STICKY;
        }
        if (intent != null && STOP.equals(intent.getAction())) {
            synchronized (this) { stopping = true; forget(this); relayStatus("Offline"); state("Stopped"); }
            if (active) { Engine.stop(); worker.interrupt(); }
            stopSelf(); return START_NOT_STICKY;
        }
        startForeground(23, notice(getString(R.string.ui_starting_mainnet_operator)));
        if (active) return START_STICKY;
        if ((intent == null || !intent.hasExtra("rpc")) && (!sessionFile(this).exists() || ResumeOperator.userStopped(this))) {
            forget(this); state("Stopped"); stopSelf(); return START_NOT_STICKY;
        }
        active = true; state("Starting mainnet operator…");
        cpu = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NeiroPay:operator");
        cpu.acquire();
        worker = new Thread(() -> runSession(intent), "native-kora");
        worker.start();
        return START_STICKY;
    }
    private void runSession(Intent intent) {
        String rpc = "", token = "";
        try (RandomAccessFile lease = WalletCatalog.serviceLock(this);
             java.nio.channels.FileLock held = lease.getChannel().lock()) {
            org.json.JSONObject settings;
            if (intent != null && intent.hasExtra("rpc")) {
                settings = new org.json.JSONObject().put("rpcChosen", true).put("relay", intent.getStringExtra("relay")).put("sharedRoutes", intent.getBooleanExtra("sharedRoutes", false)).put("publicPayments", intent.getBooleanExtra("publicPayments", false));
                if (intent.hasExtra(RelayIdentity.NODE_ROUTES)) settings.put(RelayIdentity.NODE_ROUTES, intent.getBooleanExtra(RelayIdentity.NODE_ROUTES, false));
                for (String name : new String[]{"rpc", "config", "token", "expectedPayer", PhoneRelay.APPROVED, PhoneRelay.CUSTOM, "relayChoice", PhoneRelay.PREVIOUS_WORKER, "customRelayWallet",RelayIdentity.NODE,RelayIdentity.LEGACY_PAYER}) settings.put(name, intent.getStringExtra(name));
                synchronized (this) { if (stopping) return; saveSession(settings); }
            } else {
                byte[] encrypted = new AtomicFile(sessionFile(this)).readFully();
                settings = SettingsVault.open(new String(encrypted, StandardCharsets.UTF_8));
                org.json.JSONObject chosen = SettingsVault.load(getSharedPreferences("settings", MODE_PRIVATE));
                if (chosen.has("mainnetSchema") || chosen.has("rpc")) {
                    settings.put("rpc", ProviderRpc.savedUrl(chosen.optString("rpc"), chosen.optBoolean("rpcChosen")));
                    settings.put("rpcChosen", true);
                }
                PhoneRelay.discardUnverified(this, chosen);
                if (chosen.has("relayChoice")) {
                    for (String field : new String[]{"relay","sharedRoutes",PhoneRelay.APPROVED,PhoneRelay.CUSTOM,"relayChoice",PhoneRelay.PREVIOUS_WORKER,"customRelayWallet",RelayIdentity.NODE_ROUTES,RelayIdentity.NODE,RelayIdentity.LEGACY_PAYER})
                        settings.put(field, chosen.opt(field));
                }
            }
            if (PhoneRelay.discardUnverified(this, settings)) {
                synchronized (this) { if (stopping) return; saveSession(settings); }
            }
            rpc = ProviderRpc.savedUrl(settings.optString("rpc"), settings.optBoolean("rpcChosen"));
            if (rpc.isEmpty()) throw new IllegalArgumentException(ProviderRpc.REQUIRED);
            Engine.reloadPriceFeed(this);
            token = settings.getString("token");
            if (token.isEmpty()) throw new IllegalArgumentException("Missing local pairing credential. Start again.");
            long delay = 2000;
            while (!stopping) {
                try { Chain.checkMainnet(rpc); break; }
                catch (IllegalArgumentException | SecurityException fatal) {
                    throw fatal;
                }
                catch (IOException unavailable) {
                    state("Waiting for mainnet RPC · retrying");
                    getSystemService(NotificationManager.class).notify(23, notice(getString(R.string.ui_waiting_for_mainnet_rpc)));
                    Thread.sleep(delay); delay = Math.min(delay * 2, 60000);
                }
            }
            if (stopping) return; sessionRpc = rpc; writeMembership("Checking mainnet listing…");
            state("Starting mainnet operator…");
            OperatorKey key = new OperatorKey(this, OperatorKey.MAINNET, true);
            String expectedPayer = settings.optString("expectedPayer");
            if (!expectedPayer.isEmpty() && !expectedPayer.equals(MainActivity.base58(key.address)))
                throw new IllegalStateException("Active wallet changed. Start the operator again.");
            key.earnings = Earnings.get(this);
            identity = RelayIdentity.get(this);
            RelayIdentity.requireIdentity(settings.optString(RelayIdentity.NODE), identity.id);
            AtomicFile previousFile = new AtomicFile(new File(getFilesDir(), "operator-info.json"));
            JSONObject previous;
            try { previous = new JSONObject(new String(previousFile.readFully(), StandardCharsets.UTF_8)); }
            catch (FileNotFoundException firstRun) { previous = new JSONObject(); }
            String payer = MainActivity.base58(key.address);
            String legacy = RelayIdentity.legacyPayer(settings, previous, payer);
            nodeRoutes = legacy.isEmpty() || !payer.equals(legacy);
            node = new JSONObjectHolder();
            node.value.put("node", identity.id);
            node.value.put("payer", MainActivity.base58(key.address)).put("storage", key.protection).put("genesis", OperatorKey.MAINNET);
            checkedCustomOrigin = settings.optString(PhoneRelay.CUSTOM);
            String selected = settings.optString("relay", Relay.DEFAULT_ORIGIN); relayOrigin = Relay.savedOrigin(selected);
            socketOrigin = PhoneRelay.transport(this, settings, relayOrigin, payer);
            sharedRoutes = Relay.DEFAULT_ORIGIN.equals(relayOrigin) || settings.optBoolean("sharedRoutes", false); publicPayments = settings.optBoolean("publicPayments", false); node.value.put("publicPayments", publicPayments); operatorKey = key; peerToken = token;
            if (!relayOrigin.isEmpty()) node.value.put("url", publicAddress(relayOrigin));
            java.util.concurrent.atomic.AtomicBoolean cacheFailed = new java.util.concurrent.atomic.AtomicBoolean();
            try (OperatorRedis cache = OperatorRedis.start(this, () -> {
                cacheFailed.set(true);
                Engine.stop();
            })) {
                if (stopping) return;
                String result = Engine.run(this, settings.getString("config"), rpc, OperatorKey.MAINNET,
                        key, key.address, token, new ListingRecord(identity.id, payer, "").seed, cache.endpoint());
                if (cacheFailed.get()) throw new IllegalStateException("Redis stopped repeatedly. Restart the operator.");
                if (!stopping) throw new IllegalStateException(result == null || result.isEmpty()
                        ? "Kora exited" : result.replace(cache.endpoint(), "[private]"));
            }
        } catch (Throwable failure) {
            if (!stopping) {
                String message = failure.getMessage();
                if (message == null) message = failure.getClass().getSimpleName();
                for (String value : new String[]{rpc, token}) if (!value.isEmpty()) message = message.replace(value, "[private]");
                if (failure instanceof IOException) message = "Unable to read or save the operator session.";
                state("Startup failed · " + message);
            }
        } finally {
            synchronized (this) { forget(this); }
            stopSelf();
        }
    }
    @Override public void onDestroy() {
        stopping = true;
        if (accountWatch != null) accountWatch.close();
        membership.shutdownNow();
        Engine.closeSignatureWs();
        Engine.stop();
        Thread w = worker;
        if (w != null && w.isAlive()) {
            try { w.join(1500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        if (relay != null) relay.close();
        if (tls != null) tls.close();
        if (cpu != null && cpu.isHeld()) cpu.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
        // Kora owns process-wide singletons. A new service gets a fresh runtime.
        android.os.Process.killProcess(android.os.Process.myPid());
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
