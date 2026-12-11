package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class RelayVerifierTest {
    private val payer = "11111111111111111111111111111111"
    private val base = "https://relay.example.org"

    @Test fun onlyARecognizedLegacyResponseOffersAnUpgrade() {
        val old = org.json.JSONObject().put("error", "Unknown route")
        assertTrue(RelayVerifier.legacyWorkerReply(404, old))
        assertFalse(RelayVerifier.legacyWorkerReply(503, old))
        assertFalse(RelayVerifier.legacyWorkerReply(404, org.json.JSONObject().put("error", "Unknown node")))
    }

    @Test fun acceptsBaseAndOperatorUrls() {
        for (url in listOf(base, "relay.example.org", "$base/", "$base/$payer", "$base/kora/$payer"))
            assertEquals(base, RelayVerifier.origin(url, payer))
        assertEquals("$base:8443", RelayVerifier.origin("$base:8443", payer))
    }

    @Test fun rejectsCredentialsForeignPathsAndLocalAddresses() {
        for (url in listOf("http://relay.example.org", "$base?key=private", "$base/#x",
                "https://user@relay.example.org", "https://127.0.0.1", "https://host.local",
                "https://[::1]", "$base/OtherOperator", "$base/%2f", "https://localhost")) {
            assertThrows(IllegalArgumentException::class.java) { RelayVerifier.origin(url, payer) }
        }
    }
}
