package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PinnedFoldLogicTest {

    @Test
    fun pinnedUnread_sumsUnmuted() {
        assertEquals(
            5,
            PinnedFoldLogic.pinnedUnread(
                listOf(
                    PinnedFoldLogic.PinnedRow(unread = 2, muted = false),
                    PinnedFoldLogic.PinnedRow(unread = 3, muted = false)
                )
            )
        )
    }

    @Test
    fun pinnedUnread_mutedLeftOut() {
        assertEquals(
            2,
            PinnedFoldLogic.pinnedUnread(
                listOf(
                    PinnedFoldLogic.PinnedRow(unread = 2, muted = false),
                    PinnedFoldLogic.PinnedRow(unread = 7, muted = true)
                )
            )
        )
    }

    @Test
    fun pinnedUnread_emptyIsZero() {
        assertEquals(0, PinnedFoldLogic.pinnedUnread(emptyList()))
    }

    @Test
    fun pinnedUnread_allMutedIsZero() {
        assertEquals(
            0,
            PinnedFoldLogic.pinnedUnread(
                listOf(
                    PinnedFoldLogic.PinnedRow(unread = 4, muted = true),
                    PinnedFoldLogic.PinnedRow(unread = 1, muted = true)
                )
            )
        )
    }

    @Test
    fun pinnedUnread_markedUnreadCountedOnce() {
        // §99.1: a marked-unread flag is already inside unread (1
        // with no real unread), so it must not be added again.
        assertEquals(
            1,
            PinnedFoldLogic.pinnedUnread(
                listOf(PinnedFoldLogic.PinnedRow(unread = 1, muted = false))
            )
        )
    }
}
