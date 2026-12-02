package com.tuxunchat.android.data

/**
 * Why a message cannot be opened, as far as this device can
 * actually DETERMINE it (§74.9).
 *
 * Until now every unopenable row carried the same line — "the
 * other side may have changed keys" — including the fresh-install
 * case where it was THIS device that had just minted a new key
 * (the owner's twin-package report: a whole conversation,
 * including his own recent messages, blamed on the peer). The
 * classifier only claims what local evidence supports:
 *
 * - A message created BEFORE the birth of the key this device
 *   now holds was necessarily sealed to a previous key of this
 *   account: [Cause.MY_KEY_CHANGED]. The birth stamp is recorded
 *   by the vault when a pair is freshly generated here; a
 *   restored (original) key and legacy installs carry 0 and never
 *   trigger this branch — no stamp, no self-blame.
 * - An incoming message that fails while this device's key is
 *   not implicated keeps the historical wording:
 *   [Cause.PEER_KEY_CHANGED] (the copy itself hedges with "may").
 * - Anything else — notably my own messages failing under a key
 *   born before them, where the peer's rotation and other causes
 *   cannot be told apart locally — is [Cause.UNKNOWN] and gets
 *   the neutral line with no blame attached.
 */
object UndecryptableLogic {

    enum class Cause {
        MY_KEY_CHANGED,
        PEER_KEY_CHANGED,
        UNKNOWN
    }

    fun cause(
        mine: Boolean,
        messageCreatedMs: Long,
        myKeyBornMs: Long
    ): Cause = when {
        myKeyBornMs > 0L && messageCreatedMs < myKeyBornMs ->
            Cause.MY_KEY_CHANGED
        !mine -> Cause.PEER_KEY_CHANGED
        else -> Cause.UNKNOWN
    }
}
