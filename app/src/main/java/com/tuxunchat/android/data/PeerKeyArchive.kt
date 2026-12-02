package com.tuxunchat.android.data

import android.content.Context
import java.io.File
import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Every public key ever observed for each peer, and whether this
 * device has AUTHORIZED it (design card §75.3/§75.6).
 *
 * The §74.13 freshness revalidation tells us the peer's CURRENT
 * key; this archive is the memory around it:
 * - the first key ever seen for a peer is the baseline and is
 *   authorized on sight — there is nothing it could be confused
 *   with;
 * - a key seen again (the peer rolled BACK to an old key with
 *   their secret code, §75.3) is recognized and never triggers
 *   the authorization gate;
 * - a never-seen key is recorded UNAUTHORIZED: it joins the
 *   decrypt-candidate set only as a "frozen" era until the owner
 *   authorizes it in that conversation, and it is never used as
 *   a send key before then.
 *
 * Local-only, per-account file, public keys only (not secret).
 * Reads are served from memory — the decrypt path calls this on
 * render threads — writes go through the atomic file helper.
 */
class PeerKeyArchive(context: Context) {

    private val appContext = context.applicationContext
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Any()

    @Volatile
    private var boundUid: String? = null

    @Volatile
    private var entries: Map<String, List<Entry>> = emptyMap()

    @Serializable
    data class Entry(
        val pub: String,
        val authorized: Boolean = true,
        val firstSeenMs: Long = 0L
    )

    @Serializable
    private data class Wire(val peers: Map<String, List<Entry>> = emptyMap())

    fun bindAccount(uid: String?) {
        synchronized(lock) {
            boundUid = uid
            entries = emptyMap()
            if (uid != null) {
                val file = fileFor(uid)
                if (file.exists()) {
                    entries = try {
                        json.decodeFromString<Wire>(file.readText()).peers
                    } catch (e: Exception) {
                        emptyMap()
                    }
                }
            }
        }
    }

    private fun fileFor(uid: String): File =
        AccountScope.scopedFile(
            appContext.filesDir, "peer_key_archive.json", "peer_key_archive_$uid.json"
        )

    private fun persistLocked() {
        val uid = boundUid ?: return
        runCatching {
            com.tuxunchat.android.util.AtomicFiles.writeTextAtomic(
                fileFor(uid), json.encodeToString(Wire(entries))
            )
        }
    }

    fun entriesFor(peerId: String): List<Entry> = entries[peerId] ?: emptyList()

    /** All public keys (Base64) ever seen for [peerId]. */
    fun knownPubs(peerId: String): List<String> = entriesFor(peerId).map { it.pub }

    /** Public keys the owner has authorized (baseline + approved). */
    fun authorizedPubs(peerId: String): List<String> =
        entriesFor(peerId).filter { it.authorized }.map { it.pub }

    /** Public keys recorded but not yet authorized (the frozen eras). */
    fun pendingPubs(peerId: String): List<String> =
        entriesFor(peerId).filter { !it.authorized }.map { it.pub }

    fun isKnown(peerId: String, pubB64: String): Boolean =
        entriesFor(peerId).any { it.pub == pubB64 }

    fun isAuthorized(peerId: String, pubB64: String): Boolean =
        entriesFor(peerId).any { it.pub == pubB64 && it.authorized }

    /**
     * Records an observed key. Returns the record outcome so the
     * caller can drive the gate: BASELINE (first ever — authorized
     * on sight), KNOWN (seen before), or NEW_UNAUTHORIZED (never
     * seen — the gate triggers).
     */
    enum class RecordOutcome { BASELINE, KNOWN, NEW_UNAUTHORIZED }

    fun record(peerId: String, pubB64: String, nowMs: Long): RecordOutcome {
        synchronized(lock) {
            val current = entriesFor(peerId)
            val existing = current.firstOrNull { it.pub == pubB64 }
            if (existing != null) return RecordOutcome.KNOWN
            val outcome = if (current.isEmpty()) {
                RecordOutcome.BASELINE
            } else {
                RecordOutcome.NEW_UNAUTHORIZED
            }
            val entry = Entry(
                pub = pubB64,
                authorized = outcome == RecordOutcome.BASELINE,
                firstSeenMs = nowMs
            )
            entries = entries + (peerId to (current + entry))
            persistLocked()
            return outcome
        }
    }

    /** Marks every recorded key for [peerId] authorized (the gate's approval). */
    fun authorizeAll(peerId: String) {
        synchronized(lock) {
            val current = entriesFor(peerId)
            if (current.isEmpty() || current.all { it.authorized }) return
            entries = entries + (peerId to current.map { it.copy(authorized = true) })
            persistLocked()
        }
    }

    companion object {
        fun encodeKey(bytes: ByteArray): String =
            Base64.getEncoder().encodeToString(bytes)

        fun decodeKey(pubB64: String): ByteArray? = try {
            Base64.getDecoder().decode(pubB64).takeIf { it.size == 32 }
        } catch (e: IllegalArgumentException) {
            null
        }
    }
}
