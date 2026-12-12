package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException

class CloudPathTest {
    @Test fun normalizesGoogleResourceNames() {
        val key = "projects/example/locations/global/keyRings/test/cryptoKeys/sol/cryptoKeyVersions/3"
        for (source in listOf(key, "example/global/test/sol/3", "//cloudkms.googleapis.com/$key", "https://cloudkms.googleapis.com/v1/$key/publicKey"))
            assertEquals(key,CloudKms.resourceName(source))
    }

    @Test fun rejectsUnknownOriginsAndAmbiguousKeys() {
        for (bad in listOf("https://example.com/v1/key", "p/global/../key/2","p/global/ring/key/0","p/global/ring/key/latest","p/global/ring/key/2?auth=t","p/global/ring/key/01"))
            assertThrows(GeneralSecurityException::class.java) { CloudKms.resourceName(bad) }
    }
}
