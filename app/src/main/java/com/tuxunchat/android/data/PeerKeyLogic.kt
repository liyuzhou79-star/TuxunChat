package com.tuxunchat.android.data

/**
 * Freshness and rotation rules for the peer public-key cache
 * (§74.13).
 *
 * The field failure this closes: the peer-key cache filled once
 * and was then trusted forever — every send sealed to the first
 * key the peer ever had, so the moment the peer adopted a new
 * identity (new install, key restore gone wrong, adopt flow),
 * everything sent to them became undecryptable on their side
 * with no self-healing path at all. The receive side had a
 * one-shot probe in one screen; the send side had nothing.
 *
 * The rules here are deliberately tiny and pure so the whole
 * chain can be pinned by tests:
 * - a cached key is trusted for [FRESH_MS] from its fetch;
 *   past the window (or on an explicit force) the caller
 *   revalidates against the server and adopts what it finds;
 * - a fetch that REPLACES an existing cached key with a
 *   different one is a rotation — the first fill never is.
 */
object PeerKeyLogic {

    /** How long a fetched peer key is trusted without revalidation. */
    const val FRESH_MS = 5 * 60 * 1000L

    /**
     * True when the caller must go back to the server: forced,
     * nothing cached, no fetch stamp, or the stamp is older
     * than the freshness window.
     */
    fun shouldRevalidate(
        hasCached: Boolean,
        fetchedAtMs: Long,
        nowMs: Long,
        forceRefresh: Boolean
    ): Boolean =
        forceRefresh || !hasCached || fetchedAtMs <= 0L ||
            nowMs - fetchedAtMs >= FRESH_MS

    /** True when [fetched] replaces a DIFFERENT existing key. */
    fun isRotation(previous: ByteArray?, fetched: ByteArray): Boolean =
        previous != null && !previous.contentEquals(fetched)
}
