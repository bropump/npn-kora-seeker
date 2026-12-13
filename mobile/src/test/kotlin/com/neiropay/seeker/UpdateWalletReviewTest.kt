package com.neiropay.seeker

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateWalletReviewTest {
    @Test fun distinguishesWalletsWithoutReadingSecrets() {
        val rows = reviewWallets(JSONArray("""[
          {"name":"one","address":"a"}, {"name":"two","address":"b","hasMnemonic":true},
          {"name":"old","alias":"legacy"}, {"name":"cloud","provider":"gcp"},
          {"name":"remote","provider":"privy"}, {"removed":true}
        ]""")) { it == "a" }
        assertEquals(listOf(R.string.up_exported, R.string.up_unknown, R.string.up_bound,
            R.string.up_remote, R.string.up_remote), rows.map { it.label })
        assertEquals(0, reviewWallets(JSONArray()) { true }.size)
    }
}
