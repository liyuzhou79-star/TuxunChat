package com.tuxunchat.android.data

/**
 * Temporary-room list order (§118.1): the pure decisions behind
 * which rooms the conversation list shows, and in what order.
 *
 * Destroyed rooms never reappear (the server row lives until its
 * 30-day expiry, but this device has said goodbye); pinned rooms
 * stand first, the rest keep their server order.
 */
object TempRoomListLogic {

    /**
     * The rooms to show: [rooms] minus the [destroyed] ids, with
     * the [pins] first (stable — the rest keep their input order).
     * A room that is both pinned and destroyed is gone, not pinned.
     */
    fun visibleRooms(
        rooms: List<TempConvRow>,
        pins: Set<String>,
        destroyed: Set<String>
    ): List<TempConvRow> {
        val live = rooms.filter { it.id !in destroyed }
        if (pins.isEmpty()) return live
        // sortedByDescending is stable: pinned rooms come first,
        // the rest keep their input order.
        return live.sortedByDescending { it.id in pins }
    }
}
