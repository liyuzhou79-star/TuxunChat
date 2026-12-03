package com.tuxunchat.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** §118.1: temporary-room list order — destroyed out, pinned first. */
class TempRoomListLogicTest {

    private fun room(id: String) = TempConvRow(id = id, userA = "me", userB = "peer-$id")

    @Test
    fun destroyedRoomsAreFiltered() {
        val rooms = listOf(room("a"), room("b"), room("c"))
        assertEquals(
            listOf(room("a"), room("c")),
            TempRoomListLogic.visibleRooms(rooms, emptySet(), setOf("b"))
        )
    }

    @Test
    fun pinnedRoomsComeFirstKeepingOrder() {
        val rooms = listOf(room("a"), room("b"), room("c"), room("d"))
        assertEquals(
            listOf(room("c"), room("a"), room("b"), room("d")),
            TempRoomListLogic.visibleRooms(rooms, setOf("c"), emptySet())
        )
    }

    @Test
    fun noPinsKeepsInputOrder() {
        val rooms = listOf(room("a"), room("b"), room("c"))
        assertEquals(
            rooms,
            TempRoomListLogic.visibleRooms(rooms, emptySet(), emptySet())
        )
    }

    @Test
    fun pinnedAndDestroyedRoomIsGoneNotPinned() {
        val rooms = listOf(room("a"), room("b"))
        assertEquals(
            listOf(room("a")),
            TempRoomListLogic.visibleRooms(rooms, setOf("b"), setOf("b"))
        )
    }
}
