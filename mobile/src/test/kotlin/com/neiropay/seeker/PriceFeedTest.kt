package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class PriceFeedTest {
    private val mint = "So11111111111111111111111111111111111111112"

    @Test fun savingAKeyDoesNotActivateJupiterAndReturningToNpnKeepsIt() {
        val saved = PriceFeedSettings(PriceFeed.NPN, "").saveKey("example-test-key")
        assertEquals(PriceFeed.NPN, saved.provider)
        assertTrue(saved.hasKey())
        val jupiter = saved.select(PriceFeed.JUPITER)
        val npn = jupiter.select(PriceFeed.NPN)
        assertEquals("example-test-key", npn.jupiterKey)
        assertEquals("", npn.activeFeed().apiKey)
        assertEquals("example-test-key", npn.select(PriceFeed.JUPITER).activeFeed().apiKey)
    }

    @Test fun deletingTheSavedKeyReleasesJupiterAndLeavesNpnReady() {
        val active = PriceFeedSettings(PriceFeed.JUPITER, "legacy-test-key")
        for (settings in listOf(active, active.select(PriceFeed.NPN))) {
            val deleted = settings.deleteKey()
            assertEquals(PriceFeed.NPN, deleted.provider)
            assertFalse(deleted.hasKey())
            assertThrows(IllegalArgumentException::class.java) { deleted.select(PriceFeed.JUPITER) }
        }
    }

    @Test fun freeFeedNeverSendsAKey() {
        val feed = PriceFeed(PriceFeed.NPN, "unused-previous-key")
        val request = feed.request(mint)
        assertEquals("", feed.apiKey)
        assertEquals("https://price.neiropay.app/price/v3?ids=$mint", request.url.toString())
        assertNull(request.getRequestProperty("x-api-key"))
        assertFalse(request.instanceFollowRedirects)
    }

    @Test fun jupiterUsesOnlyTheDirectV3Header() {
        val request = PriceFeed(PriceFeed.JUPITER, "example-test-value").request(mint)
        assertEquals("https://api.jup.ag/price/v3?ids=$mint", request.url.toString())
        assertEquals("example-test-value", request.getRequestProperty("x-api-key"))
        assertFalse(request.instanceFollowRedirects)
    }

    @Test fun rejectsMissingKeysAndUnsupportedFeeds() {
        for (key in listOf("", " ", "two\nlines"))
            assertThrows(IllegalArgumentException::class.java) { PriceFeed(PriceFeed.JUPITER, key) }
        assertThrows(IllegalArgumentException::class.java) { PriceFeed("unknown", "example") }
    }
}
