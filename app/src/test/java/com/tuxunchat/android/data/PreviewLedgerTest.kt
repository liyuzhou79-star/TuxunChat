package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two load-bearing properties of the conversation-preview
 * ledger (design card §36.1):
 *
 * 1. Backfill lands on its own key — out-of-order completions and
 *    superseded requests can never put one conversation's preview
 *    on another's row.
 * 2. An account switch voids everything in flight — a completion
 *    stamped with the old generation is dropped, so the previous
 *    account's plaintext can never surface in the new account's
 *    list.
 */
class PreviewLedgerTest {

    private fun decoded(body: String) = TextEnvelope.Decoded(body)

    @Test
    fun firstBeginAdmitsAndDuplicateBeginIsRefused() {
        val ledger = PreviewLedger()
        val generation = ledger.begin("peer:m1", "tok1")
        assertNotNull(generation)
        // The same request is already in flight: no second compute.
        assertNull(ledger.begin("peer:m1", "tok1"))
    }

    @Test
    fun resolvedTokenNeedsNoRecompute() {
        val ledger = PreviewLedger()
        val generation = ledger.begin("peer:m1", "tok1")!!
        assertTrue(ledger.complete("peer:m1", "tok1", generation, decoded("hi")))
        assertNull(ledger.begin("peer:m1", "tok1"))
        assertEquals("hi", ledger.current("peer:m1", "tok1")?.decoded?.body)
    }

    @Test
    fun outOfOrderCompletionsLandOnTheirOwnKeys() {
        val ledger = PreviewLedger()
        val genA = ledger.begin("peer:a", "tokA")!!
        val genB = ledger.begin("group:b", "tokB")!!
        // B finishes first, A second — each must land on its own key.
        assertTrue(ledger.complete("group:b", "tokB", genB, decoded("B body")))
        assertTrue(ledger.complete("peer:a", "tokA", genA, decoded("A body")))
        assertEquals("A body", ledger.current("peer:a", "tokA")?.decoded?.body)
        assertEquals("B body", ledger.current("group:b", "tokB")?.decoded?.body)
        // And nothing cross-lands under the other key or token.
        assertNull(ledger.current("peer:a", "tokB"))
        assertNull(ledger.current("group:b", "tokA"))
    }

    @Test
    fun supersededTokenCannotOverwriteTheNewerRequest() {
        val ledger = PreviewLedger()
        val genOld = ledger.begin("peer:m1", "tokOld")!!
        // The row's last message changed mid-flight: a newer token
        // supersedes the in-flight request.
        val genNew = ledger.begin("peer:m1", "tokNew")!!
        assertTrue(ledger.complete("peer:m1", "tokNew", genNew, decoded("new")))
        // The stale completion arrives late and must be refused.
        assertFalse(ledger.complete("peer:m1", "tokOld", genOld, decoded("old")))
        assertEquals("new", ledger.current("peer:m1", "tokNew")?.decoded?.body)
        assertNull(ledger.current("peer:m1", "tokOld"))
    }

    @Test
    fun accountSwitchVoidsInFlightWork() {
        val ledger = PreviewLedger()
        val genBefore = ledger.begin("peer:m1", "tok1")!!
        ledger.invalidateAll()
        // The previous account's decryption finishes after the
        // switch: its result must be dropped, never published.
        assertFalse(ledger.complete("peer:m1", "tok1", genBefore, decoded("secret")))
        assertNull(ledger.current("peer:m1", "tok1"))
        assertTrue(ledger.snapshot().isEmpty())
    }

    @Test
    fun accountSwitchClearsResolvedEntries() {
        val ledger = PreviewLedger()
        val generation = ledger.begin("peer:m1", "tok1")!!
        assertTrue(ledger.complete("peer:m1", "tok1", generation, decoded("hi")))
        ledger.invalidateAll()
        assertNull(ledger.current("peer:m1", "tok1"))
        assertTrue(ledger.snapshot().isEmpty())
    }

    @Test
    fun freshRequestsWorkAfterInvalidation() {
        val ledger = PreviewLedger()
        ledger.begin("peer:m1", "tok1")
        ledger.invalidateAll()
        val generation = ledger.begin("peer:m1", "tok1")
        assertNotNull(generation)
        assertTrue(ledger.complete("peer:m1", "tok1", generation!!, decoded("back")))
        assertEquals("back", ledger.current("peer:m1", "tok1")?.decoded?.body)
    }

    @Test
    fun undecryptableIsAResolvedResultNotAnAbsence() {
        val ledger = PreviewLedger()
        val generation = ledger.begin("peer:m1", "tok1")!!
        assertTrue(ledger.complete("peer:m1", "tok1", generation, null))
        val entry = ledger.current("peer:m1", "tok1")
        assertNotNull("a resolved null must be distinguishable from pending", entry)
        assertNull(entry?.decoded)
        // And it does not get recomputed on every frame.
        assertNull(ledger.begin("peer:m1", "tok1"))
    }

    @Test
    fun tokenChangeAfterResolutionRecomputes() {
        val ledger = PreviewLedger()
        val gen1 = ledger.begin("group:g1", "cipher:0")!!
        assertTrue(ledger.complete("group:g1", "cipher:0", gen1, null))
        // A group key landed late: the epoch moved, the token with
        // it, and the row may compute again.
        val gen2 = ledger.begin("group:g1", "cipher:1")
        assertNotNull(gen2)
        assertTrue(ledger.complete("group:g1", "cipher:1", gen2!!, decoded("opened")))
        assertEquals("opened", ledger.current("group:g1", "cipher:1")?.decoded?.body)
    }

    @Test
    fun entriesAreCappedOldestFirst() {
        val ledger = PreviewLedger(maxEntries = 3)
        for (i in 1..5) {
            val generation = ledger.begin("peer:m$i", "tok$i")!!
            assertTrue(ledger.complete("peer:m$i", "tok$i", generation, decoded("b$i")))
        }
        assertEquals(3, ledger.snapshot().size)
        assertNull(ledger.current("peer:m1", "tok1"))
        assertNull(ledger.current("peer:m2", "tok2"))
        assertEquals("b5", ledger.current("peer:m5", "tok5")?.decoded?.body)
    }

    @Test
    fun needsDecryptSkipsKindsWhoseLabelWins() {
        // Recall / video / voice / image / sticker / friend notice
        // / wipe notice previews never read the decrypted body.
        assertFalse(previewNeedsDecrypt(true, false, false, false, false, false))
        assertFalse(previewNeedsDecrypt(false, true, false, false, false, false))
        assertFalse(previewNeedsDecrypt(false, false, true, false, false, false))
        assertFalse(previewNeedsDecrypt(false, false, false, true, false, false))
        assertFalse(previewNeedsDecrypt(false, false, false, false, true, false))
        assertFalse(previewNeedsDecrypt(false, false, false, false, false, true))
        // §142 F1: a wipe notice is an empty-ciphertext synthetic
        // row — decrypting it would land on "cannot decrypt".
        assertFalse(
            previewNeedsDecrypt(
                false, false, false, false, false, false,
                isWipeNotice = true
            )
        )
        // A plain text row is the one case that needs the envelope.
        assertTrue(previewNeedsDecrypt(false, false, false, false, false, false))
    }
}
