package com.neiropay.seeker;

import android.os.SystemClock;
import com.neovisionaries.ws.client.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** A single secure Solana subscription connection per lifecycle. Reconcile after every reconnect. */
final class AccountWatch implements AutoCloseable {
    interface Listener {
        void status(boolean ready);
        void changed(String account, boolean removed);
    }
    private final String url;
    private final String commitment;
    private final String[] accounts;
    private final Listener listener;
    private final Thread worker;
    private volatile WebSocket current;
    private volatile boolean closed;

    AccountWatch(String rpc, String commitment, Listener listener, String... accounts) {
        ProviderRpc.requireHttps(rpc);
        this.url = "wss://" + rpc.substring(8);
        this.commitment = commitment;
        this.listener = listener;
        this.accounts = accounts;
        worker = new Thread(this::run, "npn-account-watch");
        worker.start();
    }

    private void run() {
        int delaySeconds = 2;
        while (!closed) {
            CountDownLatch ended = new CountDownLatch(1);
            CountDownLatch subscribed = new CountDownLatch(accounts.length);
            AtomicLong lastPong = new AtomicLong(SystemClock.elapsedRealtime());
            try {
                WebSocket socket = new WebSocketFactory().setConnectionTimeout(6000).setSocketTimeout(60_000).createSocket(url);
                current = socket;
                if (closed) return;
                socket.setPingInterval(20_000).setFrameQueueSize(32).setMaxPayloadSize(65536);
                socket.addListener(new WebSocketAdapter() {
                    final HashMap<Long,String> ids = new HashMap<>();
                    @Override public void onTextMessage(WebSocket ws, String text) {
                        if (closed || current != ws) return;
                        try {
                            JSONObject msg = new JSONObject(text);
                            if (msg.has("id")) {
                                int index = msg.getInt("id") - 1;
                                long subscription = msg.getLong("result");
                                if (index < 0 || index >= accounts.length || subscription < 0 || ids.containsKey(subscription)
                                        || ids.containsValue(accounts[index])) throw new IllegalStateException();
                                ids.put(subscription, accounts[index]);
                                subscribed.countDown();
                                return;
                            }
                            if (!"accountNotification".equals(msg.optString("method"))) return;
                            JSONObject params = msg.getJSONObject("params");
                            String account = ids.get(params.getLong("subscription"));
                            if (account == null) return;
                            JSONObject result = params.getJSONObject("result");
                            if (result.has("value")) listener.changed(account, result.isNull("value"));
                        } catch (Exception malformed) { ended.countDown(); }
                    }
                    @Override public void onPongFrame(WebSocket ws, WebSocketFrame frame) {
                        lastPong.set(SystemClock.elapsedRealtime());
                    }
                    @Override public void onDisconnected(WebSocket ws, WebSocketFrame a, WebSocketFrame b, boolean remote) {
                        ended.countDown();
                    }
                    @Override public void onError(WebSocket ws, WebSocketException e) { ended.countDown(); }
                });
                socket.connect();
                for (int i = 0; i < accounts.length; i++) {
                    JSONObject options = new JSONObject().put("commitment", commitment).put("encoding", "base64");
                    socket.sendText(new JSONObject().put("jsonrpc","2.0").put("id", i + 1).put("method","accountSubscribe")
                        .put("params", new JSONArray().put(accounts[i]).put(options)).toString());
                }
                if (!subscribed.await(8, TimeUnit.SECONDS) || ended.getCount() == 0) throw new IllegalStateException();
                delaySeconds = 2;
                if (!closed) listener.status(true);
                while (!closed && !ended.await(15, TimeUnit.SECONDS)) {
                    if (SystemClock.elapsedRealtime() - lastPong.get() > 55_000) break;
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception unavailable) {
                // A failed subscription triggers a bounded reconnect. Never log the provider URL.
            } finally {
                WebSocket ws = current;
                current = null;
                if (ws != null) ws.disconnect();
            }
            if (closed) return;
            listener.status(false);
            try { TimeUnit.SECONDS.sleep(delaySeconds); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return; }
            delaySeconds = Math.min(120, delaySeconds * 2);
        }
    }

    @Override public void close() {
        closed = true;
        worker.interrupt();
        WebSocket ws = current;
        if (ws != null) ws.disconnect();
    }
}
