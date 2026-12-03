package com.tuxunchat.android.util

/**
 * The offer-resend rules for calls (§119, FCM): a single broadcast
 * invite is lost whenever the callee's process is dead at that
 * moment, so the caller re-sends its invite every
 * [RESEND_INTERVAL_MS] while the callee is still ringing — and a
 * callee woken by a push asks once for a fresh offer
 * ([OFFER_PLEASE_DELAY_MS] after ringing starts) instead of waiting
 * for the next 5s tick. Share sessions never re-send: the viewer
 * already agreed in chat and the session is not a call.
 * Pure JVM, unit-tested.
 */
object CallResendLogic {

    /** How often an unanswered Outgoing call re-sends its invite. */
    const val RESEND_INTERVAL_MS = 5_000L

    /** How long after ringing starts the callee asks for a fresh offer. */
    const val OFFER_PLEASE_DELAY_MS = 1_500L

    /** True when an Outgoing call should re-send its invite (never share sessions). */
    fun shouldResend(shareOnly: Boolean): Boolean = !shareOnly

    /** True when an Incoming call should adopt a re-sent offer (only while it has none). */
    fun shouldAdoptOffer(pendingOfferSdp: String?): Boolean = pendingOfferSdp == null
}
