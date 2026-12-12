package com.neiropay.seeker;

import com.neovisionaries.ws.client.*;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;

/** Checks both halves of the relay protocol without taking over a running operator session. */
final class RelayVerifier {
    enum Route { ONLINE, OFFLINE, UNLISTED, READY, UNKNOWN }

    static final class Result {
        final boolean shared;
        final Route route;
        final boolean nodeRoute;
        Result(boolean shared, Route route, boolean nodeRoute) { this.shared = shared; this.route = route; this.nodeRoute = nodeRoute; }
    }

    static final class LegacyWorker extends IOException {
        LegacyWorker() { super("Upgrade your Cloudflare Worker to support separate device listings."); }
    }

    static boolean legacyWorkerReply(int status, JSONObject body) {
        return status == 404 && "Unknown route".equals(body.opt("error"));
    }

    static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }

    static String origin(String input, String payer) { return origin(input, payer, ""); }

    static String origin(String input, String payer, String node) {
        String text = input.trim();
        URI url = URI.create(text.contains("://") ? text : "https://" + text);
        String path = url.getRawPath();
        if (url.getRawAuthority() == null || !"https".equals(url.getScheme()) || url.getRawUserInfo() != null
                || url.getRawQuery() != null || url.getRawFragment() != null || path == null
                || !(path.isEmpty() || path.equals("/") || path.equals("/" + payer) || (!payer.isEmpty() && path.equals("/kora/" + payer)) || (!node.isEmpty() && path.equals("/n/" + node))))
            throw new IllegalArgumentException("Enter the HTTPS relay address, such as https://relay.example.com.");
        String origin = Relay.origin("https://" + url.getRawAuthority());
        String host = URI.create(origin).getHost();
        if (!host.contains(".") || host.matches("[0-9.]+") || host.endsWith(".local") || host.endsWith(".localhost") || host.endsWith("."))
            throw new IllegalArgumentException("Enter the public HTTPS hostname for your relay.");
        return origin;
    }

    static boolean nodeMetadata(int status, String protocol, String remoteNode, String legacyWallet, String node, String payer) throws Failure {
        if (status == 200 || status == 409) {
            if (!"npn-relay/2".equals(protocol) || !node.equals(remoteNode)) return false;
            if (status == 409 && (payer.isEmpty() || !payer.equals(legacyWallet)))
                throw new Failure("Connect the wallet that originally paired this Worker to finish its relay upgrade.");
            return true;
        }
        if (status == 429) throw new Failure("Relay busy. Try again shortly.");
        if (status >= 500) throw new Failure("Relay temporarily unavailable. Try again.");
        return false;
    }

    static final class UpgradeRequired extends IllegalStateException {
        UpgradeRequired(String origin) {
            super(origin.equals(Relay.DEFAULT_ORIGIN) ? "NPN relay needs support for device listings. Try again after the relay update."
                : PhoneRelay.isWorker(origin) ? "Upgrade your Cloudflare Worker in Relay settings before listing."
                : "Update your custom relay to support device listings before continuing.");
        }
    }

    static boolean supportsDeviceListings(JSONObject metadata) {
        return metadata.opt("listingVersion") instanceof Number && metadata.optDouble("listingVersion") == 7;
    }

    // A wallet-bound Worker can return 409 before its first dual-signed pairing.
    // Only the paired, ready endpoint can authorize a new listing.
    static boolean needsListingUpgrade(int status, JSONObject metadata) {
        return status == 200 && !supportsDeviceListings(metadata);
    }

    static void requireDeviceListings(String url, String node, String payer) throws Exception {
        String origin = origin(url, payer, node);
        if (nodeStatus(origin, node, payer, true) != 200) throw new UpgradeRequired(origin);
    }

    static int nodeStatus(String origin, String node, String payer, boolean requireDeviceListings) throws Exception {
        HttpsURLConnection http = (HttpsURLConnection) new URL(RelayIdentity.url(origin,node)).openConnection();
        try {
            http.setConnectTimeout(6000); http.setReadTimeout(6000); http.setInstanceFollowRedirects(false); http.setUseCaches(false);
            int status = http.getResponseCode();
            if (status == 404) {
                try (InputStream in = http.getErrorStream()) {
                    if (in == null) return 0;
                    byte[] bytes = in.readNBytes(4097);
                    if (bytes.length > 4096) return 0;
                    try {
                        if (legacyWorkerReply(status, new JSONObject(new String(bytes, StandardCharsets.UTF_8)))) throw new LegacyWorker();
                    } catch (org.json.JSONException malformed) { return 0; }
                    return 0;
                }
            }
            if (status != 200 && status != 409) { nodeMetadata(status, "", "", "", node, payer); return 0; }
            try (InputStream in = status == 200 ? http.getInputStream() : http.getErrorStream()) {
                if (in == null) return 0;
                byte[] bytes = in.readNBytes(4097);
                if (bytes.length > 4096) return 0;
                try {
                    JSONObject reply = new JSONObject(new String(bytes,StandardCharsets.UTF_8));
                    if (!nodeMetadata(status, reply.optString("protocol"), reply.optString("node"),
                            reply.optString("requiresLegacyWallet"), node, payer)) return 0;
                    if (needsListingUpgrade(status, reply)) {
                        if (requireDeviceListings) throw new UpgradeRequired(origin);
                        if (PhoneRelay.isWorker(origin)) throw new LegacyWorker();
                    }
                    return status;
                } catch (org.json.JSONException malformed) { return 0; }
            }
        } finally { http.disconnect(); }
    }

    static Result check(String origin, String payer, String node, boolean allowLegacy) throws Exception {
        int status;
        try { status = nodeStatus(origin, node, payer, false); }
        catch (LegacyWorker legacy) {
            if (!allowLegacy) throw legacy;
            status = 0;
        }
        if (status != 0) {
            challenge(origin, "/connect/n/" + node);
            if (status == 409 || payer.isEmpty()) return new Result(true, Route.READY, true);
            Route state = probe(RelayIdentity.url(origin,node),payer);
            if (state == Route.UNKNOWN) throw new Failure("The node URL did not return a valid operator response.");
            return new Result(true, state, true);
        }
        if (!allowLegacy) throw new Failure("This relay does not serve this installation’s node URL. Update the existing relay in place and verify its node binding.");
        // Current NPN deployments use /<wallet>. Earlier VPS deployments use /kora/<wallet>.
        for (boolean shared : new boolean[]{true, false}) {
            String address = Relay.publicUrl(origin, Listing.key(payer), shared);
            Route route = probe(address, payer);
            if (route != Route.UNKNOWN) {
                try { challenge(origin, "/connect" + (shared ? "/" + payer : "")); }
                catch (Exception e) {
                    if (route == Route.UNLISTED)
                        throw new Failure("This relay requires a mainnet listing before it opens the operator tunnel.");
                    throw new Failure("The HTTPS relay responded, but its WebSocket tunnel could not be verified.");
                }
                return new Result(shared, route, false);
            }
        }
        throw new Failure("No relay route was found for this wallet. Check the address and the relay’s operator allowlist.");
    }

    private static Route probe(String address, String payer) throws Exception {
        String id = UUID.randomUUID().toString();
        byte[] body = new JSONObject().put("jsonrpc","2.0").put("id",id).put("method","getPayerSigner")
                .put("params",new JSONObject()).toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection http = (HttpsURLConnection) new URL(address).openConnection();
        try {
            http.setConnectTimeout(6000); http.setReadTimeout(6000);
            http.setInstanceFollowRedirects(false); http.setUseCaches(false);
            http.setRequestMethod("POST"); http.setDoOutput(true);
            http.setRequestProperty("Content-Type","application/json");
            try (OutputStream out = http.getOutputStream()) { out.write(body); }
            int status = http.getResponseCode();
            if (status == 429) throw new Failure("The relay is busy. Try again shortly.");
            if (status == 401 || status == 403) throw new Failure("The relay denied access to this operator.");
            if (status != 200 && status != 404 && status != 503) return Route.UNKNOWN;
            try (InputStream stream = status == 200 ? http.getInputStream() : http.getErrorStream()) {
                if (stream == null) return Route.UNKNOWN;
                byte[] bytes = stream.readNBytes(8193);
                if (bytes.length > 8192) return Route.UNKNOWN;
                JSONObject reply;
                try { reply = new JSONObject(new String(bytes,StandardCharsets.UTF_8)); }
                catch (org.json.JSONException e) { return Route.UNKNOWN; }
                return classify(status, reply, id, payer);
            }
        } finally { http.disconnect(); }
    }

    static Route classify(int status, JSONObject reply, String id, String payer) throws Failure {
        String error = reply.optString("error");
        if (status == 404 && "No active mainnet listing".equals(error)) return Route.UNLISTED;
        if (status == 503 && "Operator offline".equals(error)) return Route.OFFLINE;
        if (status == 503) throw new Failure("Unable to verify mainnet listing".equals(error)
                ? "The relay could not check the mainnet listing. Try again." : "The relay is temporarily unavailable.");
        if (status != 200 || !"2.0".equals(reply.opt("jsonrpc")) || !id.equals(reply.opt("id"))) return Route.UNKNOWN;
        JSONObject result = reply.optJSONObject("result");
        if (result == null) return Route.UNKNOWN;
        if (!payer.equals(result.opt("signer_address")) || !payer.equals(result.opt("payment_address")))
            throw new Failure("This relay returned a different operator wallet.");
        return Route.ONLINE;
    }

    private static void challenge(String origin, String path) throws Exception {
        CountDownLatch received = new CountDownLatch(1);
        AtomicBoolean valid = new AtomicBoolean();
        WebSocket socket = new WebSocketFactory().setConnectionTimeout(6000).setSocketTimeout(6000)
                .createSocket("wss" + origin.substring(5) + path);
        socket.setMaxPayloadSize(2048).addListener(new WebSocketAdapter() {
            @Override public void onTextMessage(WebSocket ws, String text) {
                try {
                    JSONObject msg = new JSONObject(text);
                    valid.set("challenge".equals(msg.opt("type")) && msg.optString("nonce").matches("[A-Za-z0-9_-]{43}"));
                } catch (Exception ignored) {} finally { received.countDown(); }
            }
            @Override public void onDisconnected(WebSocket ws, WebSocketFrame a, WebSocketFrame b, boolean remote) { received.countDown(); }
        });
        try {
            socket.connect();
            if (!received.await(6,TimeUnit.SECONDS) || !valid.get())
                throw new IOException("The relay did not send its operator challenge.");
        } finally { socket.disconnect(); }
    }
    private RelayVerifier() {}
}
