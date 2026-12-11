package com.neiropay.seeker;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;

final class RelayOwnership {
    private static String normalize(String value) { return value.trim().toLowerCase(Locale.ROOT); }
    static boolean validInput(String value) { return value != null && normalize(value).matches("[a-f0-9]{24}"); }
    enum Status { PENDING, CLAIMED, UNKNOWN }

    static Status claimStatus(int http, JSONObject body, String account) {
        if (http == 200 && Boolean.TRUE.equals(body.opt("success"))) {
            JSONObject result = body.optJSONObject("result");
            if (result != null && account.equals(result.optString("accountId"))) return Status.PENDING;
        }
        if (http == 409 && Boolean.FALSE.equals(body.opt("success"))) {
            JSONArray errors = body.optJSONArray("errors");
            JSONObject error = errors != null && errors.length() == 1 ? errors.optJSONObject(0) : null;
            if (error != null && Integer.valueOf(1008).equals(error.opt("code"))
                    && "claim_already_claimed".equals(error.opt("message"))) return Status.CLAIMED;
        }
        return Status.UNKNOWN;
    }

    static boolean servesNode(int http, JSONObject reply, String node) {
        return http == 200 && node.equals(reply.opt("node")) && "npn-relay/2".equals(reply.opt("protocol"));
    }

    static boolean servesWallet(int http, JSONObject reply, String wallet) {
        return http == 200 && wallet.equals(reply.opt("operator")) && "npn-relay/1".equals(reply.opt("protocol"));
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) text.append(Character.forDigit((b & 255) >>> 4,16)).append(Character.forDigit(b & 15,16));
        return text.toString();
    }
    static String digest(String value) {
        try {
            return hex(MessageDigest.getInstance("SHA-256").digest(normalize(value).getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    static boolean matches(String expected, String entered) {
        return expected != null && expected.matches("[a-f0-9]{64}") && validInput(entered)
            && MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),digest(entered).getBytes(StandardCharsets.US_ASCII));
    }
    private RelayOwnership() {}
}
