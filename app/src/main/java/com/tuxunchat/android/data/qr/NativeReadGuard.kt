package com.tuxunchat.android.data.qr

/**
 * Fault bookkeeping for the native QR reader (§82.2), carrying
 * the rules TuxunQR's engine guard settled on after its
 * real-device audit — written fresh for this repo:
 *
 *  - A library that will not load, or a reader that will not
 *    construct, is fundamental: latch off immediately.
 *  - A single read that throws voids that read only. An engine
 *    that has already read successfully once is never latched
 *    by later failures — a transient hiccup must not cost the
 *    session its fast engine.
 *  - Only an engine that has NEVER read successfully and fails
 *    [LATCH_AFTER_CONSECUTIVE_FAILURES] reads in a row is
 *    treated as fundamentally broken (corrupt .so, wrong ABI)
 *    and latched off.
 *
 * Latched off is not an error state for the user: the Java
 * decode ladder takes over every surface, exactly the
 * degradation contract the scan pages have always run.
 * Pure JVM, unit-tested branch by branch.
 */
class NativeReadGuard {

    /** True once the engine is latched off for the session. */
    var latched: Boolean = false
        private set

    /** Total read calls that threw, over the session. */
    var readFailures: Int = 0
        private set

    /** Read failures since the last successful read. */
    var consecutiveReadFailures: Int = 0
        private set

    private var everSucceeded: Boolean = false

    /** The native library would not load or a reader would not
     *  construct: fundamental, latch immediately. */
    fun onConstructionFailure() {
        latched = true
    }

    /** A native read call completed (an empty result list is a
     *  perfectly good success — the call itself worked). */
    fun onReadSuccess() {
        everSucceeded = true
        consecutiveReadFailures = 0
    }

    /** A native read call threw. Voids that call only; latches
     *  solely in the never-succeeded streak case above. */
    fun onReadFailure() {
        readFailures++
        consecutiveReadFailures++
        if (!everSucceeded &&
            consecutiveReadFailures >= LATCH_AFTER_CONSECUTIVE_FAILURES
        ) {
            latched = true
        }
    }

    companion object {
        const val LATCH_AFTER_CONSECUTIVE_FAILURES = 5
    }
}
