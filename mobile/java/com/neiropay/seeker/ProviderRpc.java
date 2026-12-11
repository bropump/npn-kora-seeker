package com.neiropay.seeker;

import java.net.URI;
import java.net.URISyntaxException;

final class ProviderRpc {
    static final String REQUIRED = "Add your provider’s HTTPS Solana mainnet URL in Settings.";

    static String savedUrl(String value, boolean chosen) {
        if (value == null || value.trim().isEmpty()) return "";
        String url = value.trim();
        if (!chosen && url.equals("https://api.mainnet-beta.solana.com")) return "";
        try {
            requireHttps(url);
            return url;
        } catch (IllegalArgumentException invalid) {
            return "";
        }
    }

    static void requireHttps(String url) {
        try {
            URI uri = new URI(url == null ? "" : url);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null || uri.getPort() > 65535) throw new IllegalArgumentException(REQUIRED);
            if ("rpc.neiropay.app".equalsIgnoreCase(host) || "rpc.neiropay.app.".equalsIgnoreCase(host))
                throw new IllegalArgumentException("NPN’s shared RPC is retired. Add your provider’s URL in Settings.");
        } catch (URISyntaxException invalid) {
            throw new IllegalArgumentException(REQUIRED);
        }
    }
}
