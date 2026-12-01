package com.tuxunchat.android.data

import com.tuxunchat.android.crypto.IdentityKeyPair
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit D3 (§32.3): regenerating the identity key used to
 * overwrite the local vault BEFORE the server confirmed the new
 * public key — a failure in between stranded the account (the
 * server pointed at a key the device no longer held, and history
 * stayed locked). These tests pin the safe order: generate in
 * memory → publish to the server → only then store locally →
 * clear the old key's backups. Any step's failure must leave
 * every later step uncalled.
 */
class IdentityAdoptionFlowTest {

    private val newPair = IdentityKeyPair(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6))

    private class Recorder {
        val calls = mutableListOf<String>()
        var publishResult = true
        var clearResult = true
        var generateResult: IdentityKeyPair? = null
        var storeThrows = false
        var publishThrows = false
        var clearThrows = false

        fun flow() = IdentityAdoptionFlow(
            generate = {
                calls += "generate"
                generateResult
            },
            publish = {
                calls += "publish"
                if (publishThrows) throw RuntimeException("offline")
                publishResult
            },
            storeLocal = {
                calls += "store"
                if (storeThrows) throw RuntimeException("disk full")
            },
            clearBackups = {
                calls += "clear"
                if (clearThrows) throw RuntimeException("io")
                clearResult
            }
        )
    }

    @Test
    fun happyPathRunsAllStepsInSafeOrder() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        val outcome = r.flow().run()
        assertEquals(
            IdentityAdoptionFlow.Outcome.Adopted(newPair, backupCleared = true),
            outcome
        )
        assertEquals(listOf("generate", "publish", "store", "clear"), r.calls)
    }

    @Test
    fun publishFailureLeavesLocalVaultUntouched() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        r.publishResult = false
        val outcome = r.flow().run()
        assertEquals(IdentityAdoptionFlow.Outcome.PublishFailed, outcome)
        // The whole point of D3: store and clear never ran.
        assertEquals(listOf("generate", "publish"), r.calls)
    }

    @Test
    fun publishExceptionCountsAsPublishFailure() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        r.publishThrows = true
        val outcome = r.flow().run()
        assertEquals(IdentityAdoptionFlow.Outcome.PublishFailed, outcome)
        assertEquals(listOf("generate", "publish"), r.calls)
    }

    @Test
    fun generationFailureTouchesNothing() = runBlocking {
        val r = Recorder()
        r.generateResult = null
        val outcome = r.flow().run()
        assertEquals(IdentityAdoptionFlow.Outcome.GenerationFailed, outcome)
        assertEquals(listOf("generate"), r.calls)
    }

    @Test
    fun storeFailureSkipsBackupClearing() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        r.storeThrows = true
        val outcome = r.flow().run()
        assertEquals(IdentityAdoptionFlow.Outcome.StoreFailed, outcome)
        assertEquals(listOf("generate", "publish", "store"), r.calls)
    }

    @Test
    fun backupClearFailureStillAdoptsButReportsIt() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        r.clearResult = false
        val outcome = r.flow().run()
        assertTrue(outcome is IdentityAdoptionFlow.Outcome.Adopted)
        assertEquals(
            false,
            (outcome as IdentityAdoptionFlow.Outcome.Adopted).backupCleared
        )
        assertEquals(listOf("generate", "publish", "store", "clear"), r.calls)
    }

    @Test
    fun backupClearExceptionStillAdoptsButReportsIt() = runBlocking {
        val r = Recorder()
        r.generateResult = newPair
        r.clearThrows = true
        val outcome = r.flow().run()
        assertTrue(outcome is IdentityAdoptionFlow.Outcome.Adopted)
        assertEquals(
            false,
            (outcome as IdentityAdoptionFlow.Outcome.Adopted).backupCleared
        )
    }
}
