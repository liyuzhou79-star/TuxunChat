package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from

/** Result of a friends-backend call, with plain-language failures. */
sealed interface RepoOutcome<out T> {
    data class Ok<T>(val value: T) : RepoOutcome<T>
    data class Failed(val message: String) : RepoOutcome<Nothing>
    data object NotConfigured : RepoOutcome<Nothing>
}

/** Orders search hits: exact username match first, then the rest A–Z. */
object SearchOrdering {
    fun order(query: String, hits: List<Profile>): List<Profile> {
        val q = query.trim().lowercase()
        return hits.sortedWith(
            compareBy<Profile> {
                if (it.username.lowercase() == q ||
                    it.shownTChatId.lowercase() == q
                ) {
                    0
                } else {
                    1
                }
            }.thenBy { it.username.lowercase() }
        )
    }
}

/**
 * Friend flows on top of the profiles + friendships tables. The RLS
 * rules (see schema.sql) guarantee a user only ever sees relation rows
 * they take part in, and can only write rows as themselves.
 */
class FriendsRepository {

    /**
     * §28.8 hook, wired by the app: every successful friendships
     * load is an observation for friend-establishment detection
     * (the local "new friend" conversation). Best-effort — a
     * failing observer must never fail the load itself.
     */
    var onFriendshipsLoaded: (suspend (List<Friendship>) -> Unit)? = null

    fun myId(): String? =
        Backend.client?.auth?.currentUserOrNull()?.id

    /** All relation rows I take part in (RLS keeps it to mine). */
    suspend fun loadFriendships(): RepoOutcome<List<Friendship>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val rows = client.from("friendships").select()
                .decodeList<Friendship>()
            runCatching { onFriendshipsLoaded?.invoke(rows) }
            RepoOutcome.Ok(rows)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_list_failed)))
        }
    }

    /** Profiles for a set of ids, as a lookup map. */
    suspend fun loadProfiles(ids: Collection<String>): RepoOutcome<Map<String, Profile>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val wanted = ids.filter { it.isNotBlank() }.distinct()
        if (wanted.isEmpty()) return RepoOutcome.Ok(emptyMap())
        return try {
            val rows = client.from("profiles").select {
                filter { isIn("id", wanted) }
            }.decodeList<Profile>()
            RepoOutcome.Ok(rows.associateBy { it.id })
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_profile_failed)))
        }
    }

    suspend fun profileById(id: String): RepoOutcome<Profile?> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val row = client.from("profiles").select {
                filter { eq("id", id) }
            }.decodeSingleOrNull<Profile>()
            RepoOutcome.Ok(row)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_profile_failed)))
        }
    }

    /** Exact profile lookup by username (scan flow). Null when absent. */
    suspend fun profileByUsername(username: String): Profile? {
        val client = Backend.client ?: return null
        return try {
            client.from("profiles").select {
                filter { ilike("username", username.trim()) }
            }.decodeList<Profile>()
                .firstOrNull { it.username.equals(username.trim(), ignoreCase = true) }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * People search: exact matches plus prefix matches over BOTH
     * the username and the TChatID (§17.8), merged and ordered with
     * exact hits first. The query is restricted to username/TChatID
     * characters and LIKE-escaped before it hits PostgREST. The
     * TChatID half quietly yields nothing on a server that has not
     * run schema-v6 yet (the column does not exist there).
     */
    suspend fun searchUsers(rawQuery: String): RepoOutcome<List<Profile>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        // §56 F4: fold full-width input to half-width before the
        // character filter, so an IME in full-width mode still finds
        // ASCII usernames / TChatIDs.
        val query = SearchLogic.normalizeForSearch(rawQuery).trim()
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        if (query.isEmpty()) return RepoOutcome.Ok(emptyList())
        val pattern = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return try {
            val exact = client.from("profiles").select {
                filter { ilike("username", pattern) }
            }.decodeList<Profile>()
            val prefix = client.from("profiles").select {
                filter { ilike("username", "$pattern%") }
            }.decodeList<Profile>()
            val byTChatId = runCatching {
                val tExact = client.from("profiles").select {
                    filter { ilike("tchat_id", pattern) }
                }.decodeList<Profile>()
                val tPrefix = client.from("profiles").select {
                    filter { ilike("tchat_id", "$pattern%") }
                }.decodeList<Profile>()
                tExact + tPrefix
            }.getOrDefault(emptyList())
            val merged = (exact + prefix + byTChatId).distinctBy { it.id }
            RepoOutcome.Ok(SearchOrdering.order(query, merged))
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_search_failed)))
        }
    }

    /** Sends a friend request from me to [addresseeId]. */
    suspend fun sendRequest(addresseeId: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed(Str.get(R.string.friends_session_lost))
        if (addresseeId == me) return RepoOutcome.Failed(Str.get(R.string.friends_cannot_add_self))
        return try {
            client.from("friendships").insert(
                FriendshipInsert(requesterId = me, addresseeId = addresseeId)
            )
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            val raw = rawMessage(e)
            if (raw.contains("duplicate") || raw.contains("unique")) {
                RepoOutcome.Failed(Str.get(R.string.friends_request_duplicate))
            } else {
                RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_request_failed)))
            }
        }
    }

    /** Accepts the pending request [requesterId] sent me. */
    suspend fun acceptRequest(requesterId: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed(Str.get(R.string.friends_session_lost))
        return try {
            client.from("friendships").update({
                set("status", Friendship.STATUS_ACCEPTED)
            }) {
                filter {
                    eq("requester_id", requesterId)
                    eq("addressee_id", me)
                }
            }
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_accept_failed)))
        }
    }

    /**
     * Saves my Moments permissions toward [peerId] (§29.4): only
     * the two columns of MY role on the shared friendships row are
     * written — "don't let them see mine" and "don't see theirs".
     * On a server that has not run schema-v10 yet the columns do
     * not exist; that failure maps to a dedicated plain message
     * instead of a generic one, and nothing is silently dropped.
     */
    suspend fun setMomentsAccess(
        peerId: String,
        blockPeerView: Boolean,
        hidePeerMoments: Boolean
    ): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed(Str.get(R.string.friends_session_lost))
        return try {
            val row = when (val loaded = loadFriendships()) {
                is RepoOutcome.Ok -> loaded.value.firstOrNull {
                    it.otherId(me) == peerId &&
                        it.status == Friendship.STATUS_ACCEPTED
                }
                else -> null
            } ?: return RepoOutcome.Failed(Str.get(R.string.friends_perm_no_relation))
            val iAmRequester = row.requesterId == me
            client.from("friendships").update({
                if (iAmRequester) {
                    set("moments_block_by_requester", blockPeerView)
                    set("moments_hide_by_requester", hidePeerMoments)
                } else {
                    set("moments_block_by_addressee", blockPeerView)
                    set("moments_hide_by_addressee", hidePeerMoments)
                }
            }) {
                filter {
                    eq("requester_id", row.requesterId)
                    eq("addressee_id", row.addresseeId)
                }
            }
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("moments_") && text.contains("does not exist")) ||
                    (text.contains("moments_") && text.contains("schema cache")) ->
                    RepoOutcome.Failed(Str.get(R.string.friends_perm_needs_upgrade))
                else -> RepoOutcome.Failed(
                    errorMessage(e, Str.get(R.string.friends_perm_failed))
                )
            }
        }
    }

    /**
     * Removes the relation between me and [otherId] in both directions.
     * One call covers rejecting a request, withdrawing mine, and
     * deleting a friend — the table holds at most one row per ordered
     * pair, and deleting both directions leaves nothing behind.
     */
    suspend fun removeRelation(otherId: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed(Str.get(R.string.friends_session_lost))
        return try {
            client.from("friendships").delete {
                filter {
                    eq("requester_id", me)
                    eq("addressee_id", otherId)
                }
            }
            client.from("friendships").delete {
                filter {
                    eq("requester_id", otherId)
                    eq("addressee_id", me)
                }
            }
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, Str.get(R.string.friends_remove_failed)))
        }
    }

    // ---- plain-language error mapping ----

    private fun errorMessage(e: Exception, fallback: String): String {
        val raw = rawMessage(e)
        return when {
            // C4: missing table grants (42501) are an admin-side fix;
            // say so instead of blaming the network or the user.
            // §68 F1: judge by the error CODE as well as the text —
            // a RestException's description does not always carry
            // the "42501" digits the old check relied on.
            MomentsLogic.isPermissionDenied((e as? RestException)?.error, raw) ||
                raw.contains("42501") ->
                Str.get(R.string.friends_grant_patch)
            NetErrorLogic.isNetworkError(e) -> Str.get(R.string.common_network_error)
            // §74.3: the generic branch keeps the server's error
            // code (§73 status precedent) instead of swallowing it.
            (e as? RestException)?.error != null ->
                Str.get(R.string.common_failed_code, (e as? RestException)?.error ?: "")
            else -> fallback
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

}
