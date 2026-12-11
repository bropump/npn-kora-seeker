package com.neiropay.seeker;


final class PersonalTunnel {
    static boolean isOrigin(String value) {
        return value != null && value.matches("https://[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.workers\\.dev");
    }

    private PersonalTunnel() {}
}
