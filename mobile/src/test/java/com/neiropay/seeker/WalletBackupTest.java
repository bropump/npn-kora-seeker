package com.neiropay.seeker;

import org.junit.Test;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.AEADBadTagException;
import static org.junit.Assert.*;

public class WalletBackupTest {
    private static final char[] PASSPHRASE = "interoperability-🔐".toCharArray();
    private byte[] fixture() throws Exception {
        try (var stream = getClass().getResourceAsStream("/disposable-terminal-fixture.npn-wallet")) { return stream.readAllBytes(); }
    }
    @Test public void opensTerminalBackupAndPreservesItsRecoveryPhrase() throws Exception {
        byte[] file = fixture();
        String address = new JSONObject(new String(file,StandardCharsets.UTF_8)).getString("pubkey");
        byte[] payload = WalletBackup.openFile(file,PASSPHRASE,address);
        assertTrue(new JSONObject(new String(payload,StandardCharsets.UTF_8)).has("mnemonic"));
        assertEquals(address,WalletBackup.base58(WalletBackup.publicKey(WalletBackup.seed(payload,address))));
        byte[] output = WalletBackup.exportFile(address,payload,PASSPHRASE);
        assertFalse(Arrays.equals(file,output));
        assertArrayEquals(payload,WalletBackup.openFile(output,PASSPHRASE,address));
        assertThrows(AEADBadTagException.class, () -> WalletBackup.openFile(file,"wrong passphrase".toCharArray(),address));
        JSONObject swapped = new JSONObject(new String(file,StandardCharsets.UTF_8)).put("pubkey","11111111111111111111111111111111");
        assertThrows(java.security.GeneralSecurityException.class, () -> WalletBackup.openFile(swapped.toString().getBytes(StandardCharsets.UTF_8),PASSPHRASE,swapped.getString("pubkey")));
    }
    @Test public void generatedBackupSupportsLeadingZeroBytesAndRejectsChangedKeys() throws Exception {
        byte[] seed = new byte[32]; seed[31] = 4;
        String address = WalletBackup.base58(WalletBackup.publicKey(seed));
        byte[] payload = WalletBackup.newPayload(seed);
        assertArrayEquals(seed,WalletBackup.seed(payload,address));
        assertThrows(java.security.GeneralSecurityException.class, () -> WalletBackup.seed(payload,"11111111111111111111111111111111"));
        assertThrows(IllegalArgumentException.class, () -> WalletBackup.exportFile(address,payload,"short".toCharArray()));
    }
}
