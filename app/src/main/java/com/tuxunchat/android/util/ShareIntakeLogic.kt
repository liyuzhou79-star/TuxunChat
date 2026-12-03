package com.tuxunchat.android.util

/**
 * System-share intake merge (§138.3 F1/F2): what one ACTION_SEND
 * delivery adds to the pending video batch.
 *
 * The old shape kept a process-lifetime set of text hash codes
 * (`handledTextKeys`) and a plain overwrite (`pending.value =
 * batch.supported`) — two bugs in one place:
 *
 *  - F1: sharing the SAME link twice in one process was silently
 *    swallowed — the dedup could not tell "the user shared again"
 *    from "the activity was recreated with the same intent" — and
 *    a hashCode collision (however unlikely) would swallow an
 *    unrelated share too.
 *  - F2: sharing a second batch while the first was still
 *    unconsumed (e.g. from inside a chat, where MainScreen's
 *    auto-navigation does not run) overwrote the first batch —
 *    the first links were lost with no feedback at all.
 *
 * The merge is append + dedupe by (platform, videoId): a
 * re-delivered intent merges into an identical pending list
 * (StateFlow does not re-emit an equal value, so nothing is
 * filed or toasted twice), a genuine repeat share merges the
 * same way and still files once (the repository is idempotent
 * per (author, video), §69 F11), and two different batches
 * accumulate instead of clobbering each other.
 */
object ShareIntakeLogic {

    fun mergeBatches(
        existing: List<VideoLinkLogic.Parsed.Supported>,
        incoming: List<VideoLinkLogic.Parsed.Supported>
    ): List<VideoLinkLogic.Parsed.Supported> =
        (existing + incoming).distinctBy { it.platform to it.videoId }
}
