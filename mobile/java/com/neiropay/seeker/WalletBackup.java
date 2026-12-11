package com.neiropay.seeker;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;
import org.bouncycastle.math.ec.rfc8032.Ed25519;
import org.json.JSONObject;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Version 1 of the desktop .npn-wallet format. Only ciphertext leaves app storage. */
final class WalletBackup {
    static final int MAX_FILE = 16384;
    static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz";

    static byte[] publicKey(byte[] seed) {
        if (seed.length != 32) throw new IllegalArgumentException("Invalid signing seed");
        byte[] address = new byte[32];
        Ed25519.generatePublicKey(seed, 0, address, 0);
        return address;
    }

    static String base58(byte[] input) {
        BigInteger number = new BigInteger(1, input);
        BigInteger radix = BigInteger.valueOf(58);
        StringBuilder text = new StringBuilder();
        while (number.signum() > 0) {
            BigInteger[] part = number.divideAndRemainder(radix);
            text.append(ALPHABET.charAt(part[1].intValue()));
            number = part[0];
        }
        for (byte b : input) { if (b != 0) break; text.append('1'); }
        return text.reverse().toString();
    }

    static byte[] newPayload(byte[] seed) throws Exception {
        byte[] pair = Arrays.copyOf(seed, 64);
        try {
            System.arraycopy(publicKey(seed), 0, pair, 32, 32);
            return new JSONObject().put("secret_key_b58", base58(pair)).toString().getBytes(StandardCharsets.UTF_8);
        } finally { Arrays.fill(pair, (byte) 0); }
    }

    static byte[] seed(byte[] payload, String expected) throws Exception {
        String encoded = new JSONObject(new String(payload, StandardCharsets.UTF_8)).getString("secret_key_b58");
        if (encoded.length() < 64 || encoded.length() > 88) throw invalid();
        BigInteger number = BigInteger.ZERO;
        for (int i = 0; i < encoded.length(); i++) {
            int digit = ALPHABET.indexOf(encoded.charAt(i));
            if (digit < 0) throw invalid();
            number = number.multiply(BigInteger.valueOf(58)).add(BigInteger.valueOf(digit));
        }
        byte[] raw = number.toByteArray(), pair = new byte[64];
        try {
            int start = raw[0] == 0 ? 1 : 0;
            int length = raw.length - start;
            if (length > 64) throw invalid();
            System.arraycopy(raw, start, pair, 64 - length, length);
            int leading = 0;
            while (leading < encoded.length() && encoded.charAt(leading) == '1') leading++;
            if (leading + length != 64) throw invalid();
            byte[] seed = Arrays.copyOf(pair, 32);
            byte[] address = publicKey(seed);
            if (!Arrays.equals(pair, 32, 64, address, 0, 32) || !base58(address).equals(expected)) {
                Arrays.fill(seed, (byte) 0);
                throw invalid();
            }
            return seed;
        } finally { Arrays.fill(raw, (byte) 0); Arrays.fill(pair, (byte) 0); }
    }

    private static GeneralSecurityException invalid() { return new GeneralSecurityException("Invalid wallet backup"); }

    private static byte[] crypt(int mode, char[] passphrase, byte[] salt, byte[] nonce, byte[] input) throws Exception {
        if (salt.length != 16 || nonce.length != 12) throw invalid();
        Argon2Parameters params = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13).withSalt(salt)
            .withMemoryAsKB(65536).withIterations(3).withParallelism(1).build();
        byte[] key = new byte[32];
        try {
            Argon2BytesGenerator generator = new Argon2BytesGenerator();
            generator.init(params);
            generator.generateBytes(passphrase, key);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
            return cipher.doFinal(input);
        } finally { Arrays.fill(key, (byte) 0); params.clear(); }
    }

    static byte[] exportFile(String address, byte[] payload, char[] pass) throws Exception {
        if (pass.length < 8) throw new IllegalArgumentException("Use at least eight characters");
        Arrays.fill(seed(payload, address), (byte) 0);
        byte[] salt = new byte[16], nonce = new byte[12];
        RANDOM.nextBytes(salt); RANDOM.nextBytes(nonce);
        Base64.Encoder b64 = Base64.getEncoder();
        return new JSONObject().put("version", 1).put("pubkey", address).put("kdf", "argon2id")
            .put("salt_b64", b64.encodeToString(salt)).put("nonce_b64", b64.encodeToString(nonce))
            .put("ciphertext_b64", b64.encodeToString(crypt(Cipher.ENCRYPT_MODE, pass, salt, nonce, payload)))
            .toString().getBytes(StandardCharsets.UTF_8);
    }

    static byte[] openFile(byte[] document, char[] pass, String address) throws Exception {
        if (document.length > MAX_FILE) throw invalid();
        JSONObject obj = new JSONObject(new String(document, StandardCharsets.UTF_8));
        if (obj.getInt("version") != 1 || !"argon2id".equals(obj.getString("kdf")) || !address.equals(obj.getString("pubkey"))) throw invalid();
        Base64.Decoder b64 = Base64.getDecoder();
        byte[] payload = crypt(Cipher.DECRYPT_MODE, pass, b64.decode(obj.getString("salt_b64")),
            b64.decode(obj.getString("nonce_b64")), b64.decode(obj.getString("ciphertext_b64")));
        try {
            Arrays.fill(seed(payload, address), (byte) 0);
            return payload;
        } catch (Exception failure) { Arrays.fill(payload, (byte) 0); throw failure; }
    }
}
