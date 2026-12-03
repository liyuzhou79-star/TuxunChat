package com.tuxunchat.android.data

/**
 * Burn-after-reading gates (§126, v2.3.63) — one home for the
 * "is this row burning" question, so the two chat screens, the
 * two bubbles and the two favorite paths cannot drift apart.
 *
 * A row counts as burning when it carries a live burn snapshot
 * ([burnSeconds] > 0). A 0-second snapshot is not burning — the
 * same boundary `MergeForwardLogic.classify` uses for its BURN
 * block, so a row the merge classifier lets through is never
 * blocked here either.
 *
 * Two gates, because a burn session blocks more than its burning
 * rows: while the conversation timer is on, every new message
 * burns, so the whole session loses its multi-select entry
 * (§112.5⑥ — "阅后即焚会话里没有多选入口"); a row that is
 * still burning after the timer was switched off keeps its own
 * row-level block. Favorites are a permanent local copy, so a
 * burning row must never be favorited — the original would burn
 * on schedule while the favorites copy lived forever.
 */
object BurnGates {

    /** True when this row carries a live burn snapshot (> 0 seconds). */
    fun isBurnRow(burnSeconds: Int?): Boolean =
        burnSeconds != null && burnSeconds > 0

    /**
     * Whether the multi-select entry may be offered for this row:
     * never while the session timer is on, never for a row that is
     * itself still burning.
     */
    fun canMultiSelect(burnSessionActive: Boolean, burnSeconds: Int?): Boolean =
        !burnSessionActive && !isBurnRow(burnSeconds)

    /** Whether this row may be favorited: never while it is burning. */
    fun canFavorite(burnSeconds: Int?): Boolean = !isBurnRow(burnSeconds)
}
