package com.tuxunchat.android.data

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
            compareBy<Profile> { if (it.username.lowercase() == q) 0 else 1 }
                .thenBy { it.username.lowercase() }
        )
    }
}

/**
 * Friend flows on top of the profiles + friendships tables. The RLS
 * rules (see schema.sql) guarantee a user only ever sees relation rows
 * they take part in, and can only write rows as themselves.
 */
class FriendsRepository {

    fun myId(): String? =
        Backend.client?.auth?.currentUserOrNull()?.id

    /** All relation rows I take part in (RLS keeps it to mine). */
    suspend fun loadFriendships(): RepoOutcome<List<Friendship>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val rows = client.from("friendships").select()
                .decodeList<Friendship>()
            RepoOutcome.Ok(rows)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, "好友列表没加载出来，稍后再试"))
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
            RepoOutcome.Failed(errorMessage(e, "资料没加载出来，稍后再试"))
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
            RepoOutcome.Failed(errorMessage(e, "资料没加载出来，稍后再试"))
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
     * Username search: exact matches plus prefix matches, merged and
     * ordered with the exact hit first. The query is restricted to
     * username characters and LIKE-escaped before it hits PostgREST.
     */
    suspend fun searchUsers(rawQuery: String): RepoOutcome<List<Profile>> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val query = rawQuery.trim().filter { it.isLetterOrDigit() || it == '_' }
        if (query.isEmpty()) return RepoOutcome.Ok(emptyList())
        val pattern = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return try {
            val exact = client.from("profiles").select {
                filter { ilike("username", pattern) }
            }.decodeList<Profile>()
            val prefix = client.from("profiles").select {
                filter { ilike("username", "$pattern%") }
            }.decodeList<Profile>()
            val merged = (exact + prefix).distinctBy { it.id }
            RepoOutcome.Ok(SearchOrdering.order(query, merged))
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e, "搜索没成功，检查一下网络再试"))
        }
    }

    /** Sends a friend request from me to [addresseeId]. */
    suspend fun sendRequest(addresseeId: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed("登录状态丢了，重新登录再试")
        if (addresseeId == me) return RepoOutcome.Failed("不能加自己为好友")
        return try {
            client.from("friendships").insert(
                Friendship(requesterId = me, addresseeId = addresseeId)
            )
            RepoOutcome.Ok(Unit)
        } catch (e: Exception) {
            val raw = rawMessage(e)
            if (raw.contains("duplicate") || raw.contains("unique")) {
                RepoOutcome.Failed("已经发出过申请了，等对方同意就行")
            } else {
                RepoOutcome.Failed(errorMessage(e, "申请没发出去，稍后再试"))
            }
        }
    }

    /** Accepts the pending request [requesterId] sent me. */
    suspend fun acceptRequest(requesterId: String): RepoOutcome<Unit> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        val me = myId() ?: return RepoOutcome.Failed("登录状态丢了，重新登录再试")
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
            RepoOutcome.Failed(errorMessage(e, "没接受成功，稍后再试"))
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
        val me = myId() ?: return RepoOutcome.Failed("登录状态丢了，重新登录再试")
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
            RepoOutcome.Failed(errorMessage(e, "没删成功，稍后再试"))
        }
    }

    // ---- plain-language error mapping ----

    private fun errorMessage(e: Exception, fallback: String): String {
        val raw = rawMessage(e)
        return when {
            // C4: missing table grants (42501) are an admin-side fix;
            // say so instead of blaming the network or the user.
            raw.contains("42501") || raw.contains("permission denied") ->
                "服务器还差一个授权补丁没跑，请联系管理员"
            isNetwork(e) -> "网络连不上，检查一下网络再试"
            else -> fallback
        }
    }

    private fun rawMessage(e: Exception): String =
        ((e as? RestException)?.description ?: e.message ?: "").lowercase()

    private fun isNetwork(e: Exception): Boolean {
        if (e is java.io.IOException) return true
        val raw = rawMessage(e)
        return raw.contains("unable to resolve host") || raw.contains("timeout") ||
            raw.contains("connection") || raw.contains("network")
    }
}
