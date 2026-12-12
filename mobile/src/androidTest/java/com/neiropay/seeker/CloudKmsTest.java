package com.neiropay.seeker;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.UUID;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CloudKmsTest {
    @Test public void registrationContainsOnlyThePublicCertificateAndBindsTheVersion() throws Exception {
        String account = "signer@example-project.iam.gserviceaccount.com";
        String version = "projects/example-project/locations/global/keyRings/test/cryptoKeys/" + UUID.randomUUID() + "/cryptoKeyVersions/1";
        byte[] config = new JSONObject().put("service_account",account).put("key_version",version)
            .toString().getBytes(StandardCharsets.UTF_8);
        try {
            assertFalse(CloudKms.registeredLocally(account,version));
            String pem = CloudKms.enrollment(account,version);
            assertTrue(pem.startsWith("-----BEGIN CERTIFICATE-----"));
            assertTrue(pem.trim().endsWith("-----END CERTIFICATE-----"));
            assertFalse(pem.contains("gcloud"));
            assertTrue(CloudKms.registeredLocally(account,version));
            assertFalse(CloudKms.registeredLocally(account,version+"1"));
            assertEquals("https://console.cloud.google.com/iam-admin/serviceaccounts?project=example-project", CloudKms.iamUrl(account,version));
            assertFalse(pem.contains("PRIVATE KEY"));
            assertEquals(pem,CloudKms.enrollment(account,version));
            int begin = pem.indexOf("-----BEGIN CERTIFICATE-----");
            int end = pem.indexOf("-----END CERTIFICATE-----") + "-----END CERTIFICATE-----".length();
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(pem.substring(begin,end).getBytes(StandardCharsets.US_ASCII)));
            cert.checkValidity();
            cert.verify(cert.getPublicKey());
            android.content.Context ctx=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
            assertTrue(ctx.getPackageName().contains("walletqa"));
            String file = CloudKms.saveCertificate(ctx,account,version);
            android.content.ContentResolver resolver=ctx.getContentResolver();
            android.net.Uri downloads=android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            try (android.database.Cursor row=resolver.query(downloads,new String[]{"_id"},"_display_name=?", new String[]{file},null)) {
                assertTrue(row != null && row.moveToFirst());
                android.net.Uri uri=android.content.ContentUris.withAppendedId(downloads,row.getLong(0));
                try (java.io.InputStream input=resolver.openInputStream(uri)) {
                    assertEquals(pem,new String(input.readAllBytes(),StandardCharsets.US_ASCII));
                } finally { resolver.delete(uri,null,null); }
            }
            assertEquals("RSA",cert.getPublicKey().getAlgorithm());
            assertEquals(3,cert.getVersion());
            assertThrows(GeneralSecurityException.class, () -> CloudKms.identity(account + "'; exit",version));
            assertThrows(GeneralSecurityException.class, () -> CloudKms.identity(account,version + "/extra"));
        } finally { CloudKms.forget(config); }
        assertFalse(CloudKms.registeredLocally(account,version));
    }
}
