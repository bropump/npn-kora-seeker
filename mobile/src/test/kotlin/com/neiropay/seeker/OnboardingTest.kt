package com.neiropay.seeker

import org.junit.Assert.*
import org.junit.Test

class OnboardingTest {
    @Test fun neverOffersWalletCreationWhenAnOperatorIsActiveOrStarting() {
        val state = MainScreenState()
        assertTrue(state.needsProvider)
        state.savedRpcUrl = "https://provider.example/mainnet"
        assertFalse(state.needsProvider)
        assertTrue(state.needsWallet)
        state.isTransitioning = true
        assertFalse(state.needsWallet)
        state.isTransitioning = false
        state.isActive = true
        assertFalse(state.needsWallet)
        state.isActive = false
        state.isErrorState = true
        assertFalse(state.needsWallet)
    }

    @Test fun removedOrUnselectedRemoteWalletNeedsAnExplicitChoice() {
        val state = MainScreenState()
        assertFalse(state.canCreateAndStart)
        state.savedRpcUrl = "https://provider.example/mainnet"
        assertTrue(state.canCreateAndStart)
        state.manualSelection = true
        assertTrue(state.needsWallet)
        assertFalse(state.canCreateAndStart)
    }

    @Test fun missingProviderNeverHidesAnExistingWallet() {
        val state = MainScreenState()
        state.payerAddress = "existing-wallet"
        assertTrue(state.needsProvider)
        assertTrue(state.walletCreated)
        assertFalse(state.needsWallet)
        state.savedRpcUrl = "https://provider.example/mainnet"
        assertFalse(state.needsWallet)
        state.payerAddress = ""
        assertTrue(state.needsWallet)
    }

    @Test fun fundingUsesCurrentCostsAndOnlyRequestsTheDifference() {
        assertEquals(11L, Listing.shortfall(0, 7, 4))
        assertEquals(1L, Listing.shortfall(10, 7, 4))
        assertEquals(0L, Listing.shortfall(11, 7, 4))
        assertEquals(0L, Listing.shortfall(12, 7, 4))
        assertThrows(IllegalArgumentException::class.java) { Listing.shortfall(-1, 7, 4) }
        assertThrows(ArithmeticException::class.java) { Listing.shortfall(50, Long.MAX_VALUE, 1) }
    }
}
