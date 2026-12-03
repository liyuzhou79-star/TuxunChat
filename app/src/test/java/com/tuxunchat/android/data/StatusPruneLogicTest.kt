package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §135 F3: the prune decision for re-publishing a status — only
 * rows strictly older than the confirmed-live row go, and an
 * unparseable kept timestamp prunes nothing.
 */
class StatusPruneLogicTest {

    private fun row(id: String, createdAt: String?) =
        StatusRow(
            id = id,
            authorId = "me",
            emoji = "",
            body = "",
            imagePath = null,
            createdAt = createdAt,
            expiresAt = null
        )

    @Test
    fun staleRows_onlyStrictlyOlderGo() {
        val keep = row("new", "2026-12-04T06:00:00+00:00")
        val rows = listOf(
            keep,
            row("old-1", "2026-12-03T06:00:00+00:00"),
            row("old-2", "2026-12-04T05:59:59+00:00"),
            row("same-time", "2026-12-04T06:00:00+00:00"),
            row("newer", "2026-12-04T06:00:01+00:00")
        )
        assertEquals(
            listOf("old-1", "old-2"),
            StatusPruneLogic.staleRows(keep, rows).map { it.id }
        )
    }

    @Test
    fun staleRows_newerRowFromAnotherDeviceIsNeverPruned() {
        val keep = row("mine", "2026-12-04T06:00:00+00:00")
        val rows = listOf(
            keep,
            row("theirs", "2026-12-04T06:00:05+00:00")
        )
        assertTrue(StatusPruneLogic.staleRows(keep, rows).isEmpty())
    }

    @Test
    fun staleRows_unparseableKeepTimestampPrunesNothing() {
        val keep = row("new", "not-a-timestamp")
        val rows = listOf(
            keep,
            row("old-1", "2026-12-03T06:00:00+00:00")
        )
        assertTrue(StatusPruneLogic.staleRows(keep, rows).isEmpty())
    }

    @Test
    fun staleRows_unparseableRowTimestampIsSkipped() {
        val keep = row("new", "2026-12-04T06:00:00+00:00")
        val rows = listOf(
            keep,
            row("broken", "not-a-timestamp"),
            row("old-1", "2026-12-03T06:00:00+00:00")
        )
        assertEquals(
            listOf("old-1"),
            StatusPruneLogic.staleRows(keep, rows).map { it.id }
        )
    }

    @Test
    fun staleRows_blankRowIdIsSkipped() {
        val keep = row("new", "2026-12-04T06:00:00+00:00")
        val rows = listOf(
            keep,
            row("", "2026-12-03T06:00:00+00:00")
        )
        assertTrue(StatusPruneLogic.staleRows(keep, rows).isEmpty())
    }
}
