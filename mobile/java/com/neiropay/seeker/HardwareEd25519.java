package com.neiropay.seeker;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import java.security.*;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;

/** Android Keystore Ed25519 key. Its private bytes may never leave secure hardware. */
final class HardwareEd25519 {
    static final class UnsupportedHardware extends GeneralSecurityException {
        UnsupportedHardware() { super("This device cannot provide a hardware-backed signing key. Choose a recoverable wallet."); }
    }
    final byte[] address;
    final String protection;
    private final PrivateKey key;

    HardwareEd25519(String alias) throws Exception {
        this(alias, true);
    }
    HardwareEd25519(String alias, boolean create) throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(alias)) {
            if (!create) throw new GeneralSecurityException("Device wallet key unavailable");
            KeyPairGenerator generator=KeyPairGenerator.getInstance("Ed25519","AndroidKeyStore");
            generator.initialize(new KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("ed25519"))
                .setDigests(KeyProperties.DIGEST_NONE).setUserAuthenticationRequired(false).build());
            generator.generateKeyPair();
        }
        key=(PrivateKey)store.getKey(alias,null);
        KeyInfo info=KeyFactory.getInstance("Ed25519","AndroidKeyStore").getKeySpec(key,KeyInfo.class);
        int level=info.getSecurityLevel();
        boolean hardware=level==KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT || level==KeyProperties.SECURITY_LEVEL_STRONGBOX;
        if(!hardware)
            throw new UnsupportedHardware();
        protection=level==KeyProperties.SECURITY_LEVEL_STRONGBOX?"StrongBox":"Trusted Execution Environment";
        byte[] spki=store.getCertificate(alias).getPublicKey().getEncoded();
        byte[] prefix={0x30,0x2a,0x30,0x05,0x06,0x03,0x2b,0x65,0x70,0x03,0x21,0x00};
        if(spki.length!=44 || !Arrays.equals(Arrays.copyOf(spki,12),prefix) || key.getEncoded()!=null)
            throw new GeneralSecurityException("Unrecognized hardware signing key");
        address=Arrays.copyOfRange(spki,12,44);
    }
    byte[] sign(byte[] message)throws GeneralSecurityException {
        Signature signer=Signature.getInstance("Ed25519");
        signer.initSign(key);signer.update(message);return signer.sign();
    }
}
