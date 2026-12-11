package com.neiropay.seeker;

import android.content.Context;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.json.JSONException;
import org.json.JSONObject;

/** Shares the on-device approval decision with the background operator process. */
final class PhoneRelay {
    static final String APPROVED = "phoneVerifiedWorker";
    static final String UNVERIFIED = "unverifiedSavedWorker";

    static boolean isWorker(String input) {
        try {
            String host = URI.create(input).getHost();
            return host != null && host.toLowerCase(java.util.Locale.ROOT).replaceFirst("\\.$", "").endsWith(".workers.dev");
        } catch (IllegalArgumentException e) { return false; }
    }

    private static File decision(Context c) { return new File(c.getNoBackupFilesDir(), "personal-relay-decision"); }

    static void remember(Context c, String origin) throws IOException {
        if (!origin.isEmpty() && !PersonalTunnel.isOrigin(origin)) throw new IllegalArgumentException("Invalid relay");
        AtomicFile file = new AtomicFile(decision(c));
        FileOutputStream out = file.startWrite();
        try {
            out.write(origin.getBytes(StandardCharsets.US_ASCII));
            file.finishWrite(out);
        } catch (IOException e) { file.failWrite(out); throw e; }
    }

    static boolean permitted(Context c, String origin) {
        if (!isWorker(origin)) return true;
        File path = decision(c);
        // Earlier phone-authorized, directly deployed Workers used another script name.
        // Version 35 accepted every npn-seeker preview based only on public liveness.
        if (!path.exists()) return !origin.startsWith("https://npn-seeker.");
        try { return origin.equals(new String(new AtomicFile(path).readFully(), StandardCharsets.US_ASCII)); }
        catch (IOException e) { return false; }
    }

    static final String CUSTOM = "checkedCustomRelay";

    // Existing installations can keep using their previously approved socket until the owner applies a relay.
    static final String PREVIOUS_WORKER = "previousRelayWorker";

    static String transport(Context c, JSONObject settings, String publicOrigin, String wallet) {
        String worker = settings.optString(PREVIOUS_WORKER);
        if (worker.isEmpty() || !"Custom".equals(settings.optString("relayChoice"))) return publicOrigin;
        if (!publicOrigin.equals(settings.optString(CUSTOM)) || !worker.equals(settings.optString(APPROVED))
                || !wallet.equals(settings.optString("customRelayWallet")) || !PersonalTunnel.isOrigin(worker) || !permitted(c, worker))
            throw new IllegalArgumentException("Verify your saved custom relay before starting.");
        return worker;
    }

    private static boolean migrateSavedDomain(JSONObject settings) throws JSONException {
        boolean selected = "Domain".equals(settings.optString("relayChoice"));
        String domain = settings.optString("verifiedCloudflareDomain");
        if (!selected && domain.isEmpty() && !settings.has("cloudflareDomainWorker") && !settings.has("cloudflareDomainWallet")) return false;
        if (selected) {
            String worker = settings.optString("cloudflareDomainWorker");
            String wallet = settings.optString("cloudflareDomainWallet");
            if (!domain.isEmpty() && domain.equals(settings.optString("relay")) && PersonalTunnel.isOrigin(worker)
                    && worker.equals(settings.optString(APPROVED)) && !wallet.isEmpty()) {
                settings.put("relayChoice", "Custom").put(CUSTOM, domain).put("customRelayWallet", wallet)
                    .put("customSharedRoutes", true).put("sharedRoutes", true).put(PREVIOUS_WORKER, worker);
            } else {
                settings.put("relay", Relay.DEFAULT_ORIGIN).put("relayChoice", "Npn").put("sharedRoutes", true);
            }
        }
        settings.remove("verifiedCloudflareDomain");
        settings.remove("cloudflareDomainWorker");
        settings.remove("cloudflareDomainWallet");
        return true;
    }

    static boolean customWorker(String origin) {
        return isWorker(origin) && !URI.create(origin).getHost().toLowerCase(java.util.Locale.ROOT).startsWith("npn-seeker.");
    }

    static boolean allowed(Context c, JSONObject settings, String origin) {
        return !isWorker(origin) || (origin.equals(settings.optString(APPROVED)) && permitted(c, origin))
            || (customWorker(origin) && origin.equals(settings.optString(CUSTOM)));
    }

    static void remove(JSONObject settings) throws JSONException {
        if (!settings.optString(PREVIOUS_WORKER).isEmpty()) {
            settings.remove(PREVIOUS_WORKER);
            settings.put("relay", Relay.DEFAULT_ORIGIN).put("relayChoice", "Npn").put("sharedRoutes", true);
        }
        settings.remove(APPROVED);
        settings.remove(UNVERIFIED);
        if (isWorker(settings.optString("pendingTunnel"))) settings.remove("pendingTunnel");
        if (isWorker(settings.optString("relay")) && !(customWorker(settings.optString("relay")) && settings.optString("relay").equals(settings.optString(CUSTOM)))) settings.put("relay", Relay.DEFAULT_ORIGIN).put("sharedRoutes", true);
    }

    static boolean discardUnverified(Context c, JSONObject settings) throws JSONException {
        boolean changed = false;
        for (String old : new String[]{"cfSetupName", "cfSetupWallet", "cfSetupUntil"}) {
            if (settings.has(old)) { settings.remove(old); changed = true; }
        }
        String approved = settings.optString(APPROVED);
        if (isWorker(approved) && !permitted(c, approved)) {
            settings.remove(APPROVED);
            // Retain a label only, so the owner can see and remove an old unchecked choice.
            if (!decision(c).exists()) settings.put(UNVERIFIED, approved);
            changed = true;
        }
        if (migrateSavedDomain(settings)) changed = true;
        if (!settings.optString(PREVIOUS_WORKER).isEmpty() && !settings.optString(PREVIOUS_WORKER).equals(settings.optString(APPROVED))) {
            settings.remove(PREVIOUS_WORKER);
            settings.put("relay", Relay.DEFAULT_ORIGIN).put("relayChoice", "Npn").put("sharedRoutes", true);
            changed = true;
        }
        if (!allowed(c, settings, settings.optString("pendingTunnel"))) {
            settings.remove("pendingTunnel");
            changed = true;
        }
        if (!allowed(c, settings, settings.optString("relay"))) {
            settings.put("relay", Relay.DEFAULT_ORIGIN).put("sharedRoutes", true);
            changed = true;
        }
        return changed;
    }

    private PhoneRelay() {}
}
