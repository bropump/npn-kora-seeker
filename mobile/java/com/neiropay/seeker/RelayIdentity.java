package com.neiropay.seeker;

import android.content.Context;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import org.json.JSONObject;

/** Stable installation identity for the public route. The operator wallet remains the payer. */
final class RelayIdentity {
    static final String NODE_ROUTES = "relayNodeRoutes";
    static final String NODE = "relayNode";
    static final String LEGACY_PAYER = "legacyRelayPayer";
    private static volatile RelayIdentity cached;
    private final HardwareEd25519 key;
    final String id;

    private RelayIdentity(HardwareEd25519 key) {
        this.key = key;
        id = MainActivity.base58(key.address);
    }

    static synchronized RelayIdentity get(Context ctx) throws Exception {
        if (cached != null) return cached;
        // The Activity and foreground service run in separate processes; never race key generation.
        try (RandomAccessFile file = new RandomAccessFile(new File(ctx.getNoBackupFilesDir(), "relay-identity.lock"), "rw");
             FileLock lock = file.getChannel().lock()) {
            cached = new RelayIdentity(new HardwareEd25519("npn.installation.relay.ed25519.v2"));
            return cached;
        }
    }

    static String url(String origin, String node) { return origin + "/n/" + node; }

    static byte[] message(String origin, String node, String payer, String nonce) {
        if (!Relay.origin(origin).equals(origin) || origin.isEmpty() || !nonce.matches("[A-Za-z0-9_-]{43}"))
            throw new IllegalArgumentException("Invalid relay challenge.");
        Listing.key(node);
        Listing.key(payer);
        if (node.equals(payer)) throw new IllegalArgumentException("Relay identity must be independent of the operator wallet.");
        byte[] bytes = ("\0NPN-Relay/2\n" + origin + "\n" + node + "\n" + payer + "\n" + nonce).getBytes(StandardCharsets.UTF_8);
        bytes[0] = (byte) 0xff;
        return bytes;
    }

    JSONObject authenticate(String origin, OperatorKey wallet, String nonce, boolean payments) throws Exception {
        String payer = MainActivity.base58(wallet.address);
        byte[] bytes = message(origin, id, payer, nonce);
        return new JSONObject().put("type","auth").put("node",id).put("payer",payer)
                .put("nodeSignature",Base64.getEncoder().encodeToString(key.sign(bytes)))
                .put("walletSignature",Base64.getEncoder().encodeToString(wallet.sign(bytes))).put("payments",payments);
    }

    static boolean preferNode(boolean hasSetting, boolean setting, String previousUrl, String previousWallet) {
        if (hasSetting) return setting;
        if (previousUrl.isEmpty() || previousWallet.isEmpty()) return true;
        // An update must leave an existing wallet-based listing reachable until its owner chooses migration.
        try {
            String path = java.net.URI.create(previousUrl).getRawPath();
            return path != null && path.startsWith("/n/");
        } catch (IllegalArgumentException malformed) {
            return false;
        }
    }

    // A wallet-based listing belongs to its original payer. Other wallets use this installation's route.
    static String legacyPayer(JSONObject settings, JSONObject previous, String active) {
        if (preferNode(settings.has(NODE_ROUTES), settings.optBoolean(NODE_ROUTES),
                previous.optString("url"), previous.optString("payer"))) return "";
        String owner = settings.optString(LEGACY_PAYER);
        if (!owner.isEmpty()) return owner;
        return previous.optString("payer", active);
    }

    private static final String WRONG = "Saved relay identity does not match this installation. Review your relay settings.";
    static void requireIdentity(String savedNode, String actual) throws GeneralSecurityException {
        if (!savedNode.isEmpty() && !savedNode.equals(actual)) throw new GeneralSecurityException(WRONG);
    }
}
