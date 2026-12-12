package com.neiropay.seeker

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ListingRecordTest {
    private val wallet = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val payer = MainActivity.base58(wallet.public.encoded.takeLast(32).toByteArray())
    private val phone = "So11111111111111111111111111111111111111112"
    private val desktop = "11111111111111111111111111111111"
    private fun route(node: String) = "https://relay.example.org/n/$node"
    private fun pair(device: Any?, legacy: Any?) = JSONArray().put(device ?: JSONObject.NULL).put(legacy ?: JSONObject.NULL)
    private fun signed(record: String, node: String, version: Int = 7, url: String = route(node)): JSONObject {
        val terms = JSONObject().put("v", version).put("operator", payer).put("payment", payer).put("url", url)
            .put("mint", Chain.NEIRO).put("genesis", OperatorKey.MAINNET).put("oracle", "Jupiter")
            .put("price", JSONObject().put("type", "free"))
        if (version == 7) terms.put("node", node)
        if (version == 5) terms.put("anchor_slot", 100).put("anchor_blockhash", desktop)
        val message = terms.toString().toByteArray()
        val signature = Signature.getInstance("Ed25519").run {
            initSign(wallet.private)
            update("NEIRO069-MSG1\u0000".toByteArray())
            update(Listing.key(record))
            update(Listing.key(OperatorKey.MAINNET))
            update(message)
            sign()
        }
        val raw = ByteBuffer.allocate(733).order(ByteOrder.LITTLE_ENDIAN).put(1).put(Listing.key(payer))
            .put("NEIRO069".toByteArray()).putShort(message.size.toShort()).put(message).put(signature).array()
        return JSONObject().put("owner", Listing.PROGRAM).put("lamports", 5_992_560).put("executable", false)
            .put("data", JSONArray().put(Base64.getEncoder().encodeToString(raw)).put("base64"))
    }

    @Test fun installationSeedMatchesRelayGoldenVector() {
        val records = ListingRecord(phone, desktop, route(phone))
        assertEquals("2dc7865b18c98c0cf845c1e47dfcb55f", records.seed)
        assertEquals("EqG5AcXhEo1RgyLcVCSAvSkj17R3YNvp4Yai9yzxpQyP", records.deviceRecord)
    }

    @Test fun sharedSignerCanListBothDevicesAndRemoveOneWithoutSelectingItsSibling() {
        val a = ListingRecord(phone, payer, route(phone))
        val b = ListingRecord(desktop, payer, route(desktop))
        assertNotEquals(a.deviceRecord, b.deviceRecord)
        assertEquals(a.legacyRecord, b.legacyRecord)
        val first = signed(a.deviceRecord, phone)
        val second = signed(b.deviceRecord, desktop)
        for (v in listOf(5, 6)) {
            val oldMac = signed(b.legacyRecord, desktop, v)
            assertNull(a.select(pair(null, oldMac), 0))
            assertEquals(b.legacyRecord, b.select(pair(null, oldMac), 0).record)
            assertEquals(a.deviceRecord, a.select(pair(first, oldMac), 0).record)
            assertEquals(b.deviceRecord, b.select(pair(second, oldMac), 0).record)
        }
    }

    @Test fun wrongDeviceAndCrossRecordReplayFailClosed() {
        val a = ListingRecord(phone, payer, route(phone))
        val b = ListingRecord(desktop, payer, route(desktop))
        val old = signed(a.legacyRecord, phone, 6)
        for (invalid in listOf(signed(b.deviceRecord, desktop), signed(a.deviceRecord, desktop),
                signed(a.deviceRecord, phone, url = route(desktop)), signed(a.deviceRecord, phone, 6))) {
            assertThrows(IllegalStateException::class.java) { a.select(pair(invalid, old), 0) }
        }
        assertThrows(IllegalStateException::class.java) { a.select(JSONArray().put(JSONObject.NULL), 0) }
    }

    @Test fun originalWalletCanFinishPairingBeforeCheckingTheReadyWorkerVersion() {
        val pairing = JSONObject().put("protocol", "npn-relay/2").put("node", phone).put("requiresLegacyWallet", payer)
        assertTrue(RelayVerifier.nodeMetadata(409, "npn-relay/2", phone, payer, phone, payer))
        assertFalse(RelayVerifier.needsListingUpgrade(409, pairing))
        assertTrue(RelayVerifier.needsListingUpgrade(200, pairing))
        assertFalse(RelayVerifier.needsListingUpgrade(200, pairing.put("listingVersion", 7)))
        assertThrows(RelayVerifier.Failure::class.java) {
            RelayVerifier.nodeMetadata(409, "npn-relay/2", phone, payer, phone, desktop)
        }
    }

    @Test fun newListingRequiresExplicitRelaySupport() {
        assertFalse(RelayVerifier.supportsDeviceListings(JSONObject()))
        assertFalse(RelayVerifier.supportsDeviceListings(JSONObject().put("listingVersion", "7")))
        assertTrue(RelayVerifier.supportsDeviceListings(JSONObject().put("listingVersion", 7)))
    }
}
