package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class SettingsSectionsTest {
    @Test fun changingLimitsLeavesTheQuotedFeeAndPricingDraftIndependent() {
        val state = MainScreenState()
        state.priceMode = "fixed"
        state.fixedNeiro = "3"
        state.rateLimit = "25"

        state.savedLimits = state.limitInputs()
        assertEquals("25", state.savedLimits.rate)
        assertEquals("50% markup", state.pricingBadge())
        assertNotEquals(state.feeInputs(), state.savedFees)
        state.savedFees = state.feeInputs()
        assertEquals("3 NEIRO", state.pricingBadge())
    }
}
