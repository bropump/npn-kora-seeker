package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class ProviderRpcTest {
    @Test fun upgradeKeepsChosenProvidersAndNeverSilentlySelectsOne() {
        val privateUrl = "https://provider.example/mainnet/path?api-key=test"
        assertEquals(privateUrl, ProviderRpc.savedUrl(privateUrl, false))
        val historicalDefault = "https://api.mainnet-beta.solana.com"
        assertEquals("", ProviderRpc.savedUrl(historicalDefault, false))
        assertEquals(historicalDefault, ProviderRpc.savedUrl(historicalDefault, true))
        for (url in listOf("", "https://RPC.NEIROPAY.APP.:443/old?key=test", "http://example.org", "https://user:test@example.org")) {
            assertEquals("", ProviderRpc.savedUrl(url, true))
        }
    }
}
