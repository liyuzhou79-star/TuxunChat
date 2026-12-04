package com.tuxunchat.android.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Conversation-list preview decryption, off the main thread
 * (design card §36.1). Until v2.2.4 the three conversation rows
 * decrypted their last message synchronously inside `remember(...)`
 * during composition — Lazysodium box opens on the UI thread, once
 * per visible row per (re)composition key change.
 *
 * The split is deliberate: [PreviewLedger] is the pure decision
 * layer (who may compute, whose result may land, what an account
 * switch invalidates) and is unit-tested without coroutines;
 * [PreviewAssembler] is the thin coroutine shell that runs the
 * actual `decryptEnvelope` calls on Dispatchers.Default and
 * publishes ledger snapshots as a StateFlow the rows read.
 */

/** One resolved preview: the [token] it was computed for and the
 * decrypted envelope (null = genuinely undecryptable). [sourceId]
 * (§146 F2) is the visible row the preview actually describes —
 * usually the conversation's newest row, but a data row (an edit
 * row, a group ballot) can sit on top of it, so the source is
 * what the tail scan resolved, and the row reads its flags
 * (recalled / media / notice) off that row, not off `last`. */
data class PreviewEntry(
    val token: String,
    val decoded: TextEnvelope.Decoded?,
    val sourceId: String? = null
)

/** Stable row keys and input tokens for preview requests. */
object PreviewKeys {
    fun peer(messageId: String): String = "peer:$messageId"
    fun self(messageId: String): String = "self:$messageId"
    fun group(messageId: String): String = "group:$messageId"

    /**
     * Identifies one exact decryption input: the ciphertext plus a
     * fingerprint of the key material that opens it. When either
     * changes (new last message, the peer's rotated key arriving,
     * a group key landing late) the token changes and the row
     * re-requests instead of sitting on a stale result.
     * [rowCount] (§146 F2) is the conversation's visible row
     * count: a local delete can change the tail scan's answer
     * without changing `last`, and the token has to notice.
     */
    fun token(ciphertext: String, keyFingerprint: Int, rowCount: Int = -1): String =
        "${ciphertext.hashCode()}:$keyFingerprint:$rowCount"
}

/**
 * Whether a row's preview needs the decrypted envelope at all.
 * Kind labels (video / voice / image / sticker), the recall line,
 * the friend notice and the wipe notice all win over the decoded
 * body in `summaryTextFor`, so those rows never decrypt and never
 * pend — the synchronous version computed them anyway and threw
 * the result away.
 */
fun previewNeedsDecrypt(
    isRecalled: Boolean,
    isVideo: Boolean,
    isVoice: Boolean,
    isImage: Boolean,
    isSticker: Boolean,
    isFriendNotice: Boolean,
    // §142 F1: a wipe notice is an empty-ciphertext synthetic row —
    // decrypting it would land on the "cannot decrypt" label.
    isWipeNotice: Boolean = false
): Boolean =
    !isRecalled && !isVideo && !isVoice && !isImage && !isSticker &&
        !isFriendNotice && !isWipeNotice

/**
 * The pure bookkeeping behind [PreviewAssembler].
 *
 * Two properties are load-bearing and locked by PreviewLedgerTest:
 *
 * 1. **Backfill lands on its own key.** Results are published only
 *    through [complete], which checks that the request is still
 *    the latest one for its key: a request superseded by a newer
 *    token (the row's last message changed mid-flight) can never
 *    overwrite the newer result, and out-of-order completions of
 *    different keys each land under their own key.
 *
 * 2. **An account switch voids everything in flight.**
 *    [invalidateAll] bumps the generation and clears both maps; a
 *    completion stamped with an older generation is dropped, so
 *    the previous account's decryptions can never surface in the
 *    new account's list.
 */
class PreviewLedger(private val maxEntries: Int = MAX_ENTRIES) {

    private val lock = Any()
    private val entries = LinkedHashMap<String, PreviewEntry>()
    private val inFlight = HashMap<String, String>()
    private var generation = 0

    /** The resolved entry for [key] if it was computed for exactly [token]. */
    fun current(key: String, token: String): PreviewEntry? = synchronized(lock) {
        entries[key]?.takeIf { it.token == token }
    }

    /**
     * Asks permission to compute the preview for ([key], [token]).
     * Returns the generation the caller must hand back to
     * [complete], or null when no compute is needed: the result is
     * already on file for this token, or an identical request is
     * already in flight.
     */
    fun begin(key: String, token: String): Int? = synchronized(lock) {
        if (entries[key]?.token == token) return null
        if (inFlight[key] == token) return null
        inFlight[key] = token
        generation
    }

    /**
     * Publishes [decoded] for ([key], [token]) if and only if the
     * request is still current: same generation (no account switch
     * since [begin]) and still the latest token in flight for the
     * key. Returns whether the result landed.
     * [sourceId] (§146 F2) rides along so the row can read the
     * resolved source row's flags; null keeps the old shape (the
     * entry describes `last` itself).
     */
    fun complete(
        key: String,
        token: String,
        generation: Int,
        decoded: TextEnvelope.Decoded?,
        sourceId: String? = null
    ): Boolean = synchronized(lock) {
        if (generation != this.generation) return false
        if (inFlight[key] != token) return false
        inFlight.remove(key)
        // Re-insert so the eviction order tracks recency.
        entries.remove(key)
        entries[key] = PreviewEntry(token, decoded, sourceId)
        while (entries.size > maxEntries) {
            val eldest = entries.keys.firstOrNull() ?: break
            entries.remove(eldest)
        }
        true
    }

    /** Drops every entry and in-flight marker and bumps the generation. */
    fun invalidateAll() {
        synchronized(lock) {
            generation++
            entries.clear()
            inFlight.clear()
        }
    }

    fun currentGeneration(): Int = synchronized(lock) { generation }

    /** A detached copy of the resolved entries, for publication. */
    fun snapshot(): Map<String, PreviewEntry> = synchronized(lock) {
        LinkedHashMap(entries)
    }

    companion object {
        /**
         * Far beyond any small-circle conversation count; the cap
         * exists so a pathological session cannot grow the map
         * without bound, not as a working-set limit.
         */
        const val MAX_ENTRIES = 512
    }
}

/**
 * Coroutine shell over [PreviewLedger]: runs preview decryptions
 * on Dispatchers.Default (same scope shape as the repositories)
 * and republishes the ledger snapshot after every landing result.
 * Owned by the app container; invalidated on every account bind,
 * alongside the repositories' session-state resets (§32.4/§36.1).
 */
class PreviewAssembler(
    private val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            com.tuxunchat.android.util.CrashGuard.backgroundHandler
    )
) {

    private val ledger = PreviewLedger()

    private val _states = MutableStateFlow<Map<String, PreviewEntry>>(emptyMap())
    val states: StateFlow<Map<String, PreviewEntry>> = _states

    /**
     * Requests the preview for ([key], [token]); [compute] runs on
     * a background dispatcher and only when the ledger admits the
     * request. A throwing compute lands as "undecryptable", the
     * same outcome the synchronous path produced for a row that
     * cannot be opened. [compute] resolves the preview (§146 F2:
     * ListPreviewLogic.Resolved — the visible source row plus its
     * decoded envelope), not just a bare decrypt of `last`.
     */
    fun request(key: String, token: String, compute: () -> ListPreviewLogic.Resolved?) {
        val generation = ledger.begin(key, token) ?: return
        scope.launch {
            val resolved = runCatching { compute() }.getOrNull()
            if (ledger.complete(key, token, generation, resolved?.decoded, resolved?.sourceId)) {
                _states.value = ledger.snapshot()
            }
        }
    }

    /** Account switch: void in-flight work and clear the board. */
    fun invalidateAll() {
        ledger.invalidateAll()
        _states.value = emptyMap()
    }

    /** Test seam: the decision layer, without the coroutine shell. */
    internal fun ledgerForTest(): PreviewLedger = ledger
}
