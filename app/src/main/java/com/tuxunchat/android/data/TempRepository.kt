package com.tuxunchat.android.data

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Screenshot-blocked temporary conversations (§59.17,
 * schema-v15): a side room next to an ordinary one-to-one chat.
 * Inside, the window is FLAG_SECURE (no screenshots), the room
 * lives 30 days and then the server deletes it wholesale, and a
 * sender's images may only be saved by the peer when the sender
 * turned "allow saving" on for this room.
 *
 * The messages themselves are ordinary `messages` rows carrying
 * temp_id — they ride the existing encrypted pipeline and the
 * existing local store; this repository only manages the room
 * rows. Fail-soft against a pre-v15 server throughout.
 */
class TempRepository {

    fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    private val _rooms = MutableStateFlow<List<TempConvRow>>(emptyList())
    val rooms: StateFlow<List<TempConvRow>> = _rooms

    /** True once a temp_convs read succeeded this session. */
    @Volatile
    var capable: Boolean = false
        private set

    /** Reloads my rooms (both sides). Expired rooms are filtered out. */
    suspend fun refresh(): List<TempConvRow> {
        val client = Backend.client ?: return _rooms.value
        val me = myId() ?: return _rooms.value
        val now = System.currentTimeMillis()
        val rows = runCatching {
            val mine = mutableListOf<TempConvRow>()
            mine += client.from("temp_convs").select {
                filter { eq("user_a", me) }
                order("created_at", Order.DESCENDING)
            }.decodeList<TempConvRow>()
            mine += client.from("temp_convs").select {
                filter { eq("user_b", me) }
                order("created_at", Order.DESCENDING)
            }.decodeList<TempConvRow>()
            capable = true
            mine
        }.getOrDefault(_rooms.value)
        val live = rows.filter { row ->
            val expires = ChatLogic.parseIsoMs(row.expiresAt)
            expires <= 0L || expires > now
        }
        // §62 F3: never publish one account's room list into
        // another account's session — if the binding moved on
        // while the queries were in flight, keep the previously
        // published list (the new account's own refresh follows
        // at its main-screen entry).
        if (!SyncOwnership.isCurrent(me, AccountScope.currentUid)) {
            return _rooms.value
        }
        _rooms.value = live
        return live
    }

    /** The live room with [peerId], if one exists. */
    fun roomWith(peerId: String): TempConvRow? {
        val me = myId() ?: return null
        return _rooms.value.firstOrNull { it.peerId(me) == peerId }
    }

    /**
     * Opens (or reuses) the room with [peerId]: an existing live
     * room is returned as-is; otherwise a new 30-day room is
     * created. Null when v15 is not live yet.
     */
    suspend fun openRoom(peerId: String): TempConvRow? {
        refresh()
        roomWith(peerId)?.let { return it }
        val client = Backend.client ?: return null
        val me = myId() ?: return null
        val expiresAt = ChatLogic.isoOf(System.currentTimeMillis() + ROOM_LIFE_MS)
        return runCatching {
            // §73 F3 family: same trap as the status publish —
            // an INSERT's returned representation is filtered
            // through the SELECT policy, and an empty one made a
            // landed room read as "could not open" (a retry then
            // inserted a second row). Insert plainly, then find
            // the room through the ordinary refresh/read path.
            client.from("temp_convs").insert(
                TempConvInsert(userA = me, userB = peerId, expiresAt = expiresAt)
            )
            capable = true
            refresh()
            roomWith(peerId)
        }.getOrNull()
    }

    /**
     * Flips MY allow-save switch for a room (§59.17): the schema
     * guard only ever lets a user change their own column.
     */
    suspend fun setMyAllowSave(room: TempConvRow, allow: Boolean): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val column = if (room.userA == me) "allow_save_a" else "allow_save_b"
        val ok = runCatching {
            client.from("temp_convs").update({
                set(column, allow)
            }) {
                filter { eq("id", room.id) }
            }
            true
        }.getOrDefault(false)
        if (ok) {
            _rooms.value = _rooms.value.map {
                if (it.id == room.id) {
                    if (room.userA == me) it.copy(allowSaveA = allow)
                    else it.copy(allowSaveB = allow)
                } else {
                    it
                }
            }
        }
        return ok
    }

    companion object {
        /** A temp room lives 30 days (§59.17). */
        const val ROOM_LIFE_MS = 30L * 24 * 60 * 60 * 1000
    }
}
