package com.neiropay.seeker;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import java.security.MessageDigest;

/** Verifies whether this APK is the official signed NPN release and resolves build defaults. */
public final class BuildTrust {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static volatile String cachedSigner;

    private BuildTrust() {}

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    public static String apkSignerSha256(Context ctx) {
        String existing = cachedSigner;
        if (existing != null) return existing;
        if (ctx == null) return "";
        try {
            PackageInfo info = ctx.getPackageManager().getPackageInfo(
                ctx.getPackageName(),
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES));
            SigningInfo signing = info.signingInfo;
            if (signing == null) return "";
            Signature[] certs = signing.getApkContentsSigners();
            Signature active;
            if (certs != null && certs.length > 0) {
                active = certs[0];
            } else {
                Signature[] history = signing.getSigningCertificateHistory();
                if (history == null || history.length == 0) return "";
                active = history[history.length - 1];
            }
            String digest = toHex(MessageDigest.getInstance("SHA-256").digest(active.toByteArray()));
            cachedSigner = digest;
            return digest;
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean isOfficialRelease(Context ctx) {
        if (ctx == null || !BuildConfig.OFFICIAL_PACKAGE_ID.equals(ctx.getPackageName())) return false;
        String expected = BuildConfig.OFFICIAL_SIGNER_SHA256;
        if (expected == null || expected.isEmpty()) return true;
        String actual = apkSignerSha256(ctx);
        return !actual.isEmpty() && actual.equalsIgnoreCase(expected);
    }

    public static boolean isCustomPackage(Context ctx) {
        return ctx != null && !BuildConfig.OFFICIAL_PACKAGE_ID.equals(ctx.getPackageName());
    }

    public static String defaultRpc(Context ctx) {
        String configured = BuildConfig.DEFAULT_RPC_URL;
        return (configured != null && !configured.isEmpty()) ? configured : ManagedRpc.URL;
    }
}
