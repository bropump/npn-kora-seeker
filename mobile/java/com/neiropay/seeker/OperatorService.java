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
    static final String LINK = "com.neiropay.seeker.LINK";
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
    private String relayOrigin = "", peerToken = "";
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
    private boolean managedRelay() {
        return relayOrigin.equals("https://seeker.neiropay.com") || relayOrigin.equals(Relay.managedOrigin(operatorKey.address));
    }
    private void prewarmHotCaches() {
        Engine.prewarmPrices();
        if (ManagedRpc.URL.equals(sessionRpc)) ManagedRpc.prewarmAsync();
    }
    private synchronized void updateRelay(boolean listed) {
        if (stopping || tls == null || relayOrigin.isEmpty()) return;
        if (!listed && managedRelay()) {
            if (relay != null) { relay.close(); relay = null; }
            relayStatus("Awaiting listing");
        } else if (relay == null) {
            relayStatus("Connecting");
            relay = new Relay(this, relayOrigin, operatorKey, peerToken, tls.backend, listed, this::relayStatus, this::prewarmHotCaches);
        } else { relay.setPayments(listed); relay.policyVerified = true; }
    }
    // Only the single membership executor accesses this cache. Settings changes restart Kora.
    private PeerTls configPeer;
    private JSONObject localConfig;
    private void syncMembership() {
        try {
            if (stopping || tls == null || relayOrigin.isEmpty()) return;
            if (!managedRelay() && !"Connected".equals(connectedState)) { writeMembership("Connecting your URL…"); return; }
            String key = MainActivity.base58(operatorKey.address), url = Relay.publicUrl(relayOrigin, operatorKey.address);
            Listing entry = new Listing(this, sessionRpc, url, peerToken, key);
            PeerTls currentPeer = tls;
            entry.prepare(currentPeer == configPeer ? localConfig : null);
            if (tls != currentPeer || currentPeer == null) return;
            configPeer = currentPeer;
            localConfig = entry.localConfig;
            if (stopping || !url.equals(Relay.publicUrl(relayOrigin, operatorKey.address))) return;
            if (entry.unchanged && managedRelay() && !ManagedRpc.URL.equals(sessionRpc)) ManagedRpc.ensureRelayEnrollment();
            updateRelay(entry.unchanged);
            if (entry.unchanged) { writeMembership("Listed on mainnet"); return; }
            long balance = ((org.json.JSONObject) Chain.call(sessionRpc, "getBalance", new org.json.JSONArray().put(key))).getLong("value");
            long cost = entry.setupCost();
            long reserve = Chain.rentExemption(sessionRpc, 0);
            writeMembership(balance < cost + reserve ? "Fund SOL · " + entry.fundingTerms() : entry.recordMatches ? "Set up NEIRO fee account" : "Ready to list · approve setup");
        } catch (Exception e) {
            Relay current = relay;
            if (current != null) current.policyVerified = false;
            writeMembership("Checking mainnet listing…");
        }
    }

    private boolean publicPayments;
    private synchronized void relayStatus(String value) {
        if (stopping && !"Offline".equals(value)) return;
        connectedState = value;
        try {
            android.util.AtomicFile f = new android.util.AtomicFile(new File(getFilesDir(), "relay-status")); FileOutputStream stream = f.startWrite();
            try { stream.write(value.getBytes(StandardCharsets.UTF_8)); f.finishWrite(stream); } catch (Exception e) { f.failWrite(stream); }
        } catch (Exception ignored) {}
    }
    private JSONObjectHolder node;
    private static class JSONObjectHolder { final org.json.JSONObject value = new org.json.JSONObject(); }
    @SuppressWarnings("unused")
    private synchronized void peerPort(int port) throws Exception {
        if (port == 0) { if (relay != null) { relay.close(); relay = null; } if (tls != null) { tls.close(); tls = null; } return; }
        if (stopping) throw new IOException("Operator stopped");
        tls = new PeerTls(port);
        node.value.put("pem", tls.pem);
        writeOperatorInfo();
        prewarmHotCaches();
        relayStatus(relayOrigin.isEmpty() ? "Disabled" : "Awaiting listing");
        updateRelay(false);
        membership.scheduleWithFixedDelay(this::syncMembership, 2, 20, java.util.concurrent.TimeUnit.SECONDS);
        writeMembership("Checking mainnet listing…");
        state("Running");
        getSystemService(NotificationManager.class).notify(23, notice("Kora is serving mainnet peer requests"));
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
        nm.createNotificationChannel(new NotificationChannel("operator", "Kora operator", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, OperatorService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "operator").setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("NPN Kora").setContentText(text)
            .setContentIntent(open).setOngoing(true).addAction(0, "Stop", stop).build();
    }
    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent != null && RECHECK.equals(intent.getAction())) {
            if (active && !stopping) membership.execute(this::syncMembership); else if (!active) stopSelf();
            return active ? START_STICKY : START_NOT_STICKY;
        }
        if (intent != null && LINK.equals(intent.getAction())) {
            if (!active || stopping || operatorKey == null || tls == null) { if (!active) stopSelf(); return START_NOT_STICKY; }
            try {
                org.json.JSONObject settings = SettingsVault.open(new String(new AtomicFile(sessionFile(this)).readFully(), StandardCharsets.UTF_8));
                synchronized (this) {
                    settings.put("relay", "NeiroPay"); saveSession(settings);
                    relayOrigin = "https://seeker.neiropay.com"; if (relay != null) { relay.close(); relay = null; }
                    node.value.put("url", Relay.publicUrl(relayOrigin, operatorKey.address));
                    writeOperatorInfo();
                    relayStatus("Awaiting listing"); membership.execute(this::syncMembership);
                }
            } catch (Exception e) { relayStatus("Unable to connect"); }
            return START_STICKY;
        }
        if (intent != null && STOP.equals(intent.getAction())) {
            synchronized (this) { stopping = true; forget(this); relayStatus("Offline"); state("Stopped"); }
            if (active) { Engine.stop(); worker.interrupt(); }
            stopSelf(); return START_NOT_STICKY;
        }
        startForeground(23, notice("Starting mainnet operator"));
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
        String rpc = "", jup = "", token = "";
        try {
            org.json.JSONObject settings;
            if (intent != null && intent.hasExtra("rpc")) {
                settings = new org.json.JSONObject().put("rpcChosen", true).put("relay", intent.getStringExtra("relay")).put("publicPayments", intent.getBooleanExtra("publicPayments", false));
                for (String name : new String[]{"rpc", "config", "jupiter", "token"}) settings.put(name, intent.getStringExtra(name));
                synchronized (this) { if (stopping) return; saveSession(settings); }
            } else {
                byte[] encrypted = new AtomicFile(sessionFile(this)).readFully();
                settings = SettingsVault.open(new String(encrypted, StandardCharsets.UTF_8));
            }
            if (!settings.has("rpcChosen") && "https://api.mainnet-beta.solana.com".equals(settings.optString("rpc"))) {
                settings.put("rpc", BuildTrust.defaultRpc(this)); synchronized (this) { if (stopping) return; saveSession(settings); }
            }
            rpc = settings.getString("rpc"); jup = settings.getString("jupiter"); token = settings.getString("token");
            if (token.isEmpty()) throw new IllegalArgumentException("Missing local pairing credential. Start again.");
            long delay = 2000;
            while (!stopping) {
                try { Chain.checkMainnet(rpc); break; }
                catch (ManagedRpc.AuthRejectedException | IllegalArgumentException | SecurityException fatal) {
                    throw fatal;
                }
                catch (IOException unavailable) {
                    state("Waiting for mainnet RPC · retrying");
                    getSystemService(NotificationManager.class).notify(23, notice("Waiting for mainnet RPC"));
                    Thread.sleep(delay); delay = Math.min(delay * 2, 60000);
                }
            }
            if (stopping) return; sessionRpc = rpc; writeMembership("Checking mainnet listing…");
            state("Starting mainnet operator…");
            OperatorKey key = new OperatorKey(OperatorKey.MAINNET); key.earnings = Earnings.get(this);
            node = new JSONObjectHolder();
            node.value.put("payer", MainActivity.base58(key.address)).put("storage", key.protection).put("genesis", OperatorKey.MAINNET);
            String selected = settings.optString("relay", ""); relayOrigin = selected.equals("NeiroPay") ? "https://seeker.neiropay.com" : Relay.origin(selected); publicPayments = settings.optBoolean("publicPayments", false); node.value.put("publicPayments", publicPayments); operatorKey = key; peerToken = token;
            if (!relayOrigin.isEmpty()) node.value.put("url", Relay.publicUrl(relayOrigin, key.address));
            String result = Engine.run(this, settings.getString("config"), rpc, OperatorKey.MAINNET, key, key.address, token, jup);
            if (!stopping) throw new IllegalStateException(result == null || result.isEmpty() ? "Kora exited" : result);
        } catch (Throwable failure) {
            if (!stopping) {
                String message = failure.getMessage();
                if (message == null) message = failure.getClass().getSimpleName();
                if (!(failure instanceof ManagedRpc.AuthRejectedException)) {
                    for (String value : new String[]{rpc, jup, token}) if (!value.isEmpty()) message = message.replace(value, "[private]");
                    if (failure instanceof IOException) message = "Unable to read or save the operator session.";
                }
                state("Startup failed · " + message);
            }
        } finally {
            synchronized (this) { forget(this); }
            stopSelf();
        }
    }
    @Override public void onDestroy() {
        stopping = true;
        membership.shutdownNow();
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
