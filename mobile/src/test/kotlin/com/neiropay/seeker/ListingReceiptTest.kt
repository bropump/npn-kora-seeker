package com.neiropay.seeker

import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class ListingReceiptTest {
    private val pending = Review(stage = Stage.Pending, signature = "same-signature")

    @Test fun followsOriginalSignatureThroughOutageAndDelayedFinality() = runTest {
        var calls = 0
        val states = listingReceiptUpdates(pending) {
            when (++calls) {
                1, 38 -> throw IOException("offline")
                39 -> pending.copy(stage = Stage.Done, receiptTitle = "Listing finalized")
                else -> pending
            }
        }.toList()
        assertTrue(states.first().message.contains("Retrying automatically"))
        assertEquals(39, calls)
        assertTrue(states.all { it.signature == pending.signature })
        assertEquals(Stage.Done, states.last().stage)
    }

    @Test fun aPendingReceiptSwitchesToItsSignatureSubscriptionAfterOneSnapshot() = runTest {
        var snapshots = 0
        var notifications = 0
        val confirmed = pending.copy(stage = Stage.Done, receiptTitle = "Listing finalized")
        val states = listingReceiptUpdates(pending, waitForChange = {
            notifications++
            confirmed
        }) { snapshots++; pending }.toList()
        assertEquals(1, snapshots)
        assertEquals(1, notifications)
        assertEquals(listOf(pending, confirmed), states)
    }

    @Test fun cancellationStopsChecksAndTerminalFailuresStopPolling() = runTest {
        var calls = 0
        listingReceiptUpdates(pending) { calls++; pending }.first()
        testScheduler.advanceUntilIdle()
        assertEquals(1, calls)
        val expired = pending.copy(stage = Stage.Retry, receiptTitle = "Expired")
        assertEquals(listOf(expired), listingReceiptUpdates(pending) { expired }.toList())
    }
}
