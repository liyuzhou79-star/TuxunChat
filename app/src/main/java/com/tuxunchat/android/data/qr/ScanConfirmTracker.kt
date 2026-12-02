package com.tuxunchat.android.data.qr

/**
 * Cross-frame confirmation for the camera analyzers (§82.2):
 * the single place that decides when a decoded frame hit is
 * believed.
 *
 * Why it exists: a code this app scans is not a casual read —
 * a login code is a bearer credential and a key code is the
 * account's private key, so a one-frame misread must never be
 * enough to act on. A real code held in view decodes to the
 * same text on essentially every frame that can read it at
 * all, while a fluke decode does not repeat. So a hit is only
 * believed once the same text has been seen
 * [REQUIRED_SIGHTINGS] times.
 *
 * The gap between sightings matters too: the two sightings
 * must sit within [MAX_GAP_FRAMES] decoded frames of each
 * other, so two unrelated flukes minutes apart can never add
 * up. Miss frames (frames that decoded nothing) do not reset
 * the candidate — a code at a hard angle reads only on some
 * frames — they only advance the frame counter the gap is
 * measured on. A hit for different text replaces the candidate
 * outright.
 *
 * Once a text is confirmed, further hits for it keep passing
 * through while they stay within the gap (the callers pause
 * on first delivery anyway; this just keeps the tracker
 * honest if a surface ever keeps scanning).
 *
 * "Frames" are decoded frames — frames that actually ran the
 * decoder. Pure JVM, unit-tested with frame sequences.
 */
class ScanConfirmTracker {

    private var framesFed: Long = 0L
    private var candidate: String? = null
    private var sightings: Int = 0
    private var lastSeenFrame: Long = -1L
    private var confirmed: String? = null

    /**
     * Feeds one decoded frame: [text] is the frame's hit, or
     * null when the frame decoded nothing. Returns the text to
     * deliver, or null to keep waiting.
     */
    fun feed(text: String?): String? {
        framesFed++
        if (text == null) return null
        if (text == confirmed) {
            if (framesFed - lastSeenFrame <= MAX_GAP_FRAMES) {
                lastSeenFrame = framesFed
                return text
            }
            // Fell off the gap: the confirmation is stale, this
            // sighting starts over as a fresh candidate below.
            confirmed = null
        }
        if (text == candidate &&
            framesFed - lastSeenFrame <= MAX_GAP_FRAMES
        ) {
            sightings++
        } else {
            candidate = text
            sightings = 1
        }
        lastSeenFrame = framesFed
        if (sightings >= REQUIRED_SIGHTINGS) {
            confirmed = text
            return text
        }
        return null
    }

    companion object {
        const val REQUIRED_SIGHTINGS = 2
        const val MAX_GAP_FRAMES = 10L
    }
}
