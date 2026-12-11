package com.neiropay.seeker

import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.*
import org.junit.Test

class RelayIdentityTest {
    private val origin = "https://relay.example.org"
    private val nonce = "x".repeat(43)
    private fun keys() = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private fun address(key: java.security.KeyPair) = MainActivity.base58(key.public.encoded.takeLast(32).toByteArray())

    @Test fun installationAndWalletSignExactlyTheSameChallenge() {
        val installation = keys()
        val wallet = keys()
        val node = address(installation)
        val payer = address(wallet)
        val msg = RelayIdentity.message(origin, node, payer, nonce)
        assertArrayEquals(byteArrayOf(0xff.toByte()) + "NPN-Relay/2\n$origin\n$node\n$payer\n$nonce".toByteArray(), msg)
        val signatures = listOf(installation, wallet).map {
            Signature.getInstance("Ed25519").run { initSign(it.private); update(msg); sign() }
        }
        for ((key, sig) in listOf(installation, wallet).zip(signatures)) {
            fun matches(input: ByteArray) = Signature.getInstance("Ed25519").run { initVerify(key.public); update(input); verify(sig) }
            assertTrue(matches(msg))
            assertFalse(matches(RelayIdentity.message(origin, node, address(keys()), nonce)))
            assertFalse(matches(RelayIdentity.message(origin, node, payer, "y".repeat(43))))
            assertFalse(matches(RelayIdentity.message("https://other.example.org", node, payer, nonce)))
        }
        assertThrows(IllegalArgumentException::class.java) { RelayIdentity.message(origin, node, node, nonce) }
        assertThrows(IllegalArgumentException::class.java) { RelayIdentity.message(origin, node, payer, "short") }
        assertThrows(IllegalArgumentException::class.java) { RelayIdentity.message("$origin/", node, payer, nonce) }
    }

    @Test fun routeSurvivesAChangeOfPayerButRejectsAnotherNode() {
        val node = address(keys())
        val url = RelayIdentity.url(origin, node)
        assertEquals("$origin/n/$node", url)
        for (payer in listOf(address(keys()), address(keys()), "")) {
            assertEquals(origin, RelayVerifier.origin(url, payer, node))
            assertThrows(IllegalArgumentException::class.java) { RelayVerifier.origin(url, payer, address(keys())) }
        }
        RelayIdentity.requireIdentity(node, node)
        RelayIdentity.requireIdentity("", node)
        assertThrows(GeneralSecurityException::class.java) { RelayIdentity.requireIdentity(node, address(keys())) }
    }

    @Test fun metadataRequiresTheNodeAndTheOriginalWalletForAnUpgrade() {
        val n = address(keys())
        val p = address(keys())
        fun check(status: Int, protocol: String = "npn-relay/2", reportedNode: String = n, original: String = "") =
            RelayVerifier.nodeMetadata(status, protocol, reportedNode, original, n, p)
        assertTrue(check(200))
        assertTrue(check(409, original = p))
        assertFalse(check(200, protocol = "npn-relay/1"))
        assertFalse(check(200, reportedNode = address(keys())))
        assertFalse(check(404))
        assertThrows(RelayVerifier.Failure::class.java) { check(409, original = address(keys())) }
        assertThrows(RelayVerifier.Failure::class.java) { check(409) }
        assertThrows(RelayVerifier.Failure::class.java) { check(429) }
        assertThrows(RelayVerifier.Failure::class.java) { check(503) }
    }

    @Test fun switchingWalletOnLegacyRelayPreservesTheOriginalPayersListing() {
        val original = address(keys())
        val privy = address(keys())
        val oldInfo = org.json.JSONObject().put("url", "$origin/$original").put("payer", original)
        val migrated = org.json.JSONObject().put(RelayIdentity.NODE_ROUTES, false)
        val owner = RelayIdentity.legacyPayer(migrated, oldInfo, privy)
        assertEquals(original, owner)
        assertNotEquals(privy, owner)
        migrated.put(RelayIdentity.LEGACY_PAYER, owner)
        val running = org.json.JSONObject().put("url", RelayIdentity.url(origin, address(keys()))).put("payer", privy)
        assertEquals(original, RelayIdentity.legacyPayer(migrated, running, original))
        migrated.put(RelayIdentity.NODE_ROUTES, true)
        assertEquals("", RelayIdentity.legacyPayer(migrated, running, original))
    }

    @Test fun legacyListingStaysUntilAnExplicitSwitch() {
        val payer = address(keys())
        for (legacyUrl in listOf("$origin/$payer", "$origin/kora/$payer")) {
            assertFalse(RelayIdentity.preferNode(false, false, legacyUrl, payer))
            assertTrue(RelayIdentity.preferNode(true, true, legacyUrl, payer))
        }
        assertTrue(RelayIdentity.preferNode(false, false, "", ""))
        assertTrue(RelayIdentity.preferNode(false, false, RelayIdentity.url(origin, address(keys())), payer))
        assertFalse(RelayIdentity.preferNode(false, false, "bad saved url", payer))
    }
}
