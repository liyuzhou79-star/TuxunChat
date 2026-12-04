package com.tuxunchat.android.data

/**
 * Burn-timer follow (§160 F1): the pure set-difference behind
 * "a burn-set line I have not seen yet means the other side
 * changed the timer while this chat sat open".
 *
 * A chat screen reads its burn timer once on entry and only its
 * own sheet picks move it after that — the peer's change arrives
 * as a burn-set system line that renders in the timeline but
 * never re-reads the timer, so the sends that follow keep
 * stamping the stale timer. The fix watches the burn-set rows
 * the screen already decrypts and re-reads from the server when
 * a row it has never seen appears. The value always comes from
 * the server, never from the row, so a stale history row can
 * never win.
 *
 * [seen] == null means "not seeded yet": the entry refresh
 * already synced from the server, so the rows already on screen
 * are history and must not trigger a re-read. Anything after
 * that is new.
 */
object BurnSyncLogic {

    /** The burn-set ids in [current] that [seen] never reported. */
    fun newBurnSetIds(seen: Set<String>?, current: Set<String>): Set<String> =
        if (seen == null) emptySet() else current - seen
}
