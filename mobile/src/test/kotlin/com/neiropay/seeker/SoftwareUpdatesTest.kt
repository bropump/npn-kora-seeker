package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class SoftwareUpdatesTest {
    @Test fun onlyOfferNewerStableVersions() {
        assertTrue(newerVersion("0.30.0", "0.9.9"))
        for (tag in listOf("0.26.0", "0.25.4", "0.27.0-beta.1", "../1.0.0", "1.0", "99999999999.0.0"))
            assertFalse(newerVersion(tag, "0.26.0"))
    }
}
