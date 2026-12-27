package com.example.voicenotes.billing

import com.example.voicenotes.util.AppError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class PurchaseCoordinatorTest {
    @Test
    fun `a purchase callback waits for an older sync snapshot before activating`() = runTest {
        val coordinator = PurchaseCoordinator()
        val started = CompletableDeferred<Unit>()
        val finishQuery = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val sync = launch {
            coordinator.run {
                started.complete(Unit)
                finishQuery.await()
                events += "clear old session"
            }
        }
        started.await()
        val purchase = launch { coordinator.run { events += "activate purchase" } }
        runCurrent()
        assertTrue(events.isEmpty())
        finishQuery.complete(Unit)
        sync.join()
        purchase.join()
        assertEquals(listOf("clear old session", "activate purchase"), events)
    }

    @Test
    fun `empty snapshot cannot clear while user purchase is pending or being activated`() {
        assertTrue(canClearAfterEmptyPlayQuery(false, PurchaseStatus.Idle))
        assertFalse(canClearAfterEmptyPlayQuery(true, PurchaseStatus.Idle))
        assertFalse(canClearAfterEmptyPlayQuery(false, PurchaseStatus.Working))
        assertFalse(canClearAfterEmptyPlayQuery(false, PurchaseStatus.Activating))
        assertFalse(canClearAfterEmptyPlayQuery(false, PurchaseStatus.Pending))
        assertFalse(canClearAfterEmptyPlayQuery(false, PurchaseStatus.PurchaseUncertain))
        assertFalse(canClearAfterEmptyPlayQuery(false, PurchaseStatus.ActivationFailed(AppError.NoInternet)))
    }
}
