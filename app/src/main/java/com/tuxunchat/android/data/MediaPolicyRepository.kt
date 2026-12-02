package com.tuxunchat.android.data

import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The media & server-storage policy (§59.19) at runtime:
 *
 *  - the 7-day rule's client fallback: on launch, MY chat files
 *    and moment media older than 7 days are deleted from the
 *    server (the schema-side cleanup does the same for everyone;
 *    avatars, covers and status images are exempt here exactly
 *    as there — status images have their own 3-month rule);
 *  - the quota state machine: my usage is totalled from the
 *    storage listing, the red-line crossing is stamped on my
 *    profile, an expired grace triggers the oldest-first
 *    auto-clean, and the resulting state is published for the
 *    home banner / full-screen notice / send gates.
 *
 * Everything is fail-soft: any failure leaves the state NORMAL
 * and tries again next launch — policy enforcement must never
 * break the app, and the server-side cleanup keeps the 7-day
 * rule itself honest even if a client never runs this.
 */
class MediaPolicyRepository(
    private val serverFiles: ServerFilesRepository,
    private val profiles: ProfileRepository
) {

    data class QuotaSnapshot(
        val state: MediaQuotaLogic.State = MediaQuotaLogic.State.NORMAL,
        val usageBytes: Long = 0,
        val warnBytes: Long = MediaQuotaLogic.Defaults.WARN_BYTES,
        val limitBytes: Long = MediaQuotaLogic.Defaults.LIMIT_BYTES,
        val overSinceMs: Long = 0,
        /** Paths deleted by the most recent auto-clean (for the summary notice). */
        val autoCleanedCount: Int = 0
    )

    private val _quota = MutableStateFlow(QuotaSnapshot())
    val quota: StateFlow<QuotaSnapshot> = _quota

    /**
     * "An auto-clean already ran for this crossing" marker.
     * Seeded from the per-account settings key at startup and
     * persisted through [onAutoCleanedStamp] on every change
     * (§60 F9 — the grace month must survive process death: an
     * in-memory-only stamp reset at every cold start, so a user
     * still over the line after an auto-clean just got cleaned
     * again forever and the BLOCKED state was unreachable).
     */
    @Volatile
    private var autoCleanedForStamp: Long = 0

    /** Wired by the app container to persist the stamp. */
    @Volatile
    var onAutoCleanedStamp: ((Long) -> Unit)? = null

    /** Seeds the stamp from durable storage before a policy pass. */
    fun seedAutoCleanedStamp(stampMs: Long) {
        if (stampMs > 0L) autoCleanedForStamp = stampMs
    }

    /**
     * Local mirror of the red-line crossing stamp (§68 F2).
     * The server column is the shared record, but its write used
     * to fail silently (ProfileRepository.setMediaOverSince
     * swallowed every error), and the pass below took the stamp
     * from the server alone — one failed write and the grace
     * month restarted from zero at the next launch, forever.
     * The mirror is persisted per account through the hook; a
     * pass prefers the server value when it has one, falls back
     * to the mirror when it does not, and retries the server
     * write whenever the mirror is ahead.
     */
    @Volatile
    private var localOverSinceStamp: Long = 0

    /** Wired by the app container to persist the mirror. */
    @Volatile
    var onOverSinceStamp: ((Long) -> Unit)? = null

    /** Seeds the mirror from durable storage before a policy pass. */
    fun seedOverSinceStamp(stampMs: Long) {
        if (stampMs > 0L) localOverSinceStamp = stampMs
    }

    private fun persistOverSinceLocal(stampMs: Long) {
        localOverSinceStamp = stampMs
        onOverSinceStamp?.let { hook -> runCatching { hook(stampMs) } }
    }

    private fun setAutoCleanedStamp(stampMs: Long) {
        autoCleanedForStamp = stampMs
        onAutoCleanedStamp?.let { hook -> runCatching { hook(stampMs) } }
    }

    fun mediaSendAllowed(): Boolean =
        MediaQuotaLogic.mediaSendAllowed(_quota.value.state)

    /**
     * One full policy pass for [me]. [myProfile] supplies the
     * persisted over_since stamp; [warnBytes]/[limitBytes] come
     * from site_config (defaults when unread).
     */
    suspend fun runPolicyPass(
        me: String,
        myProfile: Profile?,
        warnBytes: Long = MediaQuotaLogic.Defaults.WARN_BYTES,
        limitBytes: Long = MediaQuotaLogic.Defaults.LIMIT_BYTES
    ) {
        val listed = serverFiles.listMyFiles(me, emptyMap())
        val entries = (listed as? ServerFilesRepository.ListOutcome.Ok)?.entries
            ?: return
        val now = System.currentTimeMillis()

        // ① 7-day fallback: my expired files go (exemptions as in
        // the schema cleanup: avatar-*, cover.jpg, status/ paths).
        val expired = entries.filter { entry ->
            entry.createdMs > 0L &&
                now - entry.createdMs > SEVEN_DAYS_MS &&
                !isExemptFromSevenDay(entry.path)
        }
        // §74.3: the deletion outcome used to be discarded and
        // EVERY expired entry subtracted below as if deleted —
        // a failed sweep understated the usage and could delay
        // the over-quota warning by a full pass. Subtract only
        // what the server confirms deleted.
        val actuallyExpired = if (expired.isNotEmpty()) {
            serverFiles.deleteFiles(expired, me).deleted
        } else {
            emptyList()
        }

        // ② Quota: total what remains (approximately — the listing
        // was taken before the deletions; close enough for a
        // warning system, and next launch re-totals exactly).
        val remaining = entries - actuallyExpired.toSet()
        val usage = ServerFilesLogic.knownSizeTotal(remaining)
        // §68 F2: the effective stamp is the server's when it has
        // one, else the persisted local mirror — and the two are
        // reconciled here: server value flows into the mirror,
        // a mirror ahead of the server earns a write retry.
        var overSinceMs = ChatLogic.parseIsoMs(myProfile?.mediaOverSince)
        if (overSinceMs > 0L && overSinceMs != localOverSinceStamp) {
            persistOverSinceLocal(overSinceMs)
        }
        if (overSinceMs <= 0L && localOverSinceStamp > 0L) {
            overSinceMs = localOverSinceStamp
            profiles.setMediaOverSince(ChatLogic.isoOf(overSinceMs))
        }
        val wasOver = usage >= limitBytes
        if (wasOver && overSinceMs <= 0L) {
            overSinceMs = now
            // Local first (survives even if the server write
            // fails), then the server record.
            persistOverSinceLocal(now)
            profiles.setMediaOverSince(ChatLogic.isoOf(now))
        }
        if (!wasOver && overSinceMs > 0L && usage < warnBytes) {
            // Cleaned well below the line: the crossing is over.
            overSinceMs = 0
            setAutoCleanedStamp(0)
            persistOverSinceLocal(0)
            profiles.setMediaOverSince(null)
        }

        var state = MediaQuotaLogic.state(
            usageBytes = usage,
            warnBytes = warnBytes,
            limitBytes = limitBytes,
            overSinceMs = overSinceMs,
            autoCleaned = autoCleanedForStamp == overSinceMs && overSinceMs > 0L,
            nowMs = now
        )

        // ③ Grace expired while still over: delete oldest-first
        // until back under the red line, then re-evaluate.
        var cleanedCount = 0
        if (state == MediaQuotaLogic.State.AUTO_CLEAN_DUE) {
            val oldestFirst = remaining
                .filter { it.sizeBytes > 0 }
                .sortedBy { it.createdMs }
                .map { it.path to it.sizeBytes }
            val victims = MediaQuotaLogic.pickAutoCleanVictims(oldestFirst, usage, limitBytes)
            if (victims.isNotEmpty()) {
                val victimEntries = remaining.filter { it.path in victims }
                val outcome = serverFiles.deleteFiles(victimEntries, me)
                cleanedCount = outcome.deleted.size
            }
            setAutoCleanedStamp(overSinceMs)
            val newUsage = usage - remaining
                .filter { it.path in victims }
                .sumOf { maxOf(0L, it.sizeBytes) }
            state = MediaQuotaLogic.state(
                usageBytes = newUsage,
                warnBytes = warnBytes,
                limitBytes = limitBytes,
                overSinceMs = overSinceMs,
                autoCleaned = true,
                nowMs = now
            )
            _quota.value = QuotaSnapshot(
                state = state,
                usageBytes = newUsage,
                warnBytes = warnBytes,
                limitBytes = limitBytes,
                overSinceMs = overSinceMs,
                autoCleanedCount = cleanedCount
            )
            return
        }

        _quota.value = QuotaSnapshot(
            state = state,
            usageBytes = usage,
            warnBytes = warnBytes,
            limitBytes = limitBytes,
            overSinceMs = overSinceMs,
            autoCleanedCount = 0
        )
    }

    companion object {
        const val SEVEN_DAYS_MS = 7L * 24 * 60 * 60 * 1000

        /** Paths the 7-day rule never touches (mirrors the schema cleanup). */
        fun isExemptFromSevenDay(path: String): Boolean {
            val name = path.substringAfterLast('/')
            return name.startsWith("avatar-") || name == "cover.jpg" ||
                path.contains("/status/")
        }

        /** The 10 MB pre-send prompt threshold (§59.19②). */
        const val BIG_FILE_BYTES = 10L * 1024 * 1024
    }
}
