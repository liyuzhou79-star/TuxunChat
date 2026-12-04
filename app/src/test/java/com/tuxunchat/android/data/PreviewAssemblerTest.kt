package com.tuxunchat.android.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Smoke test for the coroutine shell over [PreviewLedger]
 * (§36.1): a request publishes its result under its own key, and
 * an account switch both clears the published board and voids a
 * computation that finishes afterwards. The decision properties
 * themselves are locked exhaustively by PreviewLedgerTest.
 */
class PreviewAssemblerTest {

    private fun assemblerOnSingleThread(): Pair<PreviewAssembler, CoroutineScope> {
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(dispatcher)
        return PreviewAssembler(scope) to scope
    }

    @Test
    fun requestPublishesUnderItsOwnKey() {
        val (assembler, scope) = assemblerOnSingleThread()
        assembler.request("peer:m1", "tok1") {
            ListPreviewLogic.Resolved("m1", TextEnvelope.Decoded("hello"))
        }
        // The single-thread dispatcher drains FIFO: once a marker
        // task queued after the request runs, the publication has
        // happened (the assembler publishes inside its own task).
        val landed = CountDownLatch(1)
        scope.launchWhenIdleProbe(landed)
        assertTrue(landed.await(5, TimeUnit.SECONDS))
        val entry = assembler.states.value["peer:m1"]
        assertEquals("tok1", entry?.token)
        assertEquals("hello", entry?.decoded?.body)
        // §146 F2: the resolved source row rides along with the entry.
        assertEquals("m1", entry?.sourceId)
    }

    @Test
    fun invalidationClearsAndVoidsLateResults() {
        val (assembler, scope) = assemblerOnSingleThread()
        val gate = CountDownLatch(1)
        val finished = CountDownLatch(1)
        // Occupy the single thread so the compute cannot start
        // until the test lets it through.
        scope.occupyUntil(gate)
        assembler.request("peer:m1", "tok1") {
            finished.countDown()
            ListPreviewLogic.Resolved("m1", TextEnvelope.Decoded("old account secret"))
        }
        assembler.invalidateAll()
        assertTrue(assembler.states.value.isEmpty())
        gate.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        // Give the completion step its turn on the thread, then
        // the board must still be empty: the old generation's
        // result was voided, not published.
        val drained = CountDownLatch(1)
        scope.launchWhenIdleProbe(drained)
        assertTrue(drained.await(5, TimeUnit.SECONDS))
        assertNull(assembler.states.value["peer:m1"])
    }

    /** Queues a marker behind everything already submitted. */
    private fun CoroutineScope.launchWhenIdleProbe(latch: CountDownLatch) {
        launch { latch.countDown() }
    }

    /** Queues a blocker that holds the thread until [gate] opens. */
    private fun CoroutineScope.occupyUntil(gate: CountDownLatch) {
        launch { gate.await(5, TimeUnit.SECONDS) }
    }
}
