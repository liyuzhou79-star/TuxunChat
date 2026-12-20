package com.tuxunchat.android.data

import com.tuxunchat.android.util.AppLog

import android.content.Context
import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.storage
import java.io.File

/**
 * The status feature (§59.13, schema-v15): a short-lived mood
 * line — one emoji + up to 12 characters of text + an optional
 * background image — visible to friends until it expires.
 *
 * Image rule (the owner's spec): the server copy lives at most
 * 3 months (schema-side cleanup + the author-side fallback in
 * [sweepExpiredStatusImages]); a LOCAL copy is saved on this
 * device at publish time, so after the server copy goes, the
 * status remains visible on the author's own device only. The
 * text itself is kept permanently (the row stays; only the
 * image file is deleted).
 *
 * Everything here is fail-soft against a pre-v15 server: reads
 * return empty, writes report [StatusOutcome.NeedsUpgrade].
 */
class StatusRepository(context: Context) {

    private val appContext = context.applicationContext

    /**
     * §63 F3: the local copies live in a per-account directory
     * (`status_local_<uid>`, removed with the account by
     * [AccountScope.deleteAccountFiles]) — they used to share one
     * global directory that account removal never cleaned. Copies
     * saved before the move stay readable through the legacy-dir
     * fallback in [downloadImage].
     */
    private fun localDirFor(uid: String) =
        File(appContext.filesDir, "status_local_$uid").apply { mkdirs() }

    private val legacyLocalDir = File(appContext.filesDir, "status_local")

    fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    /** True once a statuses read succeeded this session. */
    @Volatile
    var capable: Boolean = false
        private set

    sealed interface StatusOutcome<out T> {
        data class Ok<T>(val value: T) : StatusOutcome<T>
        data object NeedsUpgrade : StatusOutcome<Nothing>
        data class Failed(val message: String) : StatusOutcome<Nothing>
    }

    /** My current (unexpired) status, or null. */
    suspend fun myStatus(): StatusRow? {
        val me = myId() ?: return null
        return statusOf(me)
    }

    /** [userId]'s current status as visible to me, or null. */
    suspend fun statusOf(userId: String): StatusRow? {
        val client = Backend.client ?: return null
        return runCatching {
            val rows = client.from("statuses").select {
                filter { eq("author_id", userId) }
                order("created_at", Order.DESCENDING)
                limit(1)
            }.decodeList<StatusRow>()
            capable = true
            // §60 F7: an expired status is not a current status —
            // for friends the RLS already hides expired rows, but
            // the author's own rows are all readable, so without
            // this check my long-dead status kept posing as live
            // on my own Me page. A row whose stamp cannot be
            // parsed keeps the benefit of the doubt.
            rows.firstOrNull()?.takeIf { row ->
                val expiresMs = ChatLogic.parseIsoMs(row.expiresAt)
                expiresMs <= 0L || expiresMs > System.currentTimeMillis()
            }
        }.onFailure { AppLog.record("status-read", it) }.getOrNull()
    }

    /**
     * Publishes a status. [imageJpeg] (already through the shared
     * image pipeline) is uploaded as the background and ALSO kept
     * as the local copy; [hours] is one of the five preset
     * durations.
     */
    suspend fun publish(
        emoji: String,
        body: String,
        imageJpeg: ByteArray?,
        hours: Int,
        spoiler: Boolean = false
    ): StatusOutcome<StatusRow> {
        val client = Backend.client
            ?: return StatusOutcome.Failed(Str.get(R.string.common_network_error))
        val me = myId()
            ?: return StatusOutcome.Failed(Str.get(R.string.profile_session_lost))
        var imagePath: String? = null
        if (imageJpeg != null) {
            val name = java.util.UUID.randomUUID().toString() + ".jpg"
            imagePath = "$me/status/$name"
            val uploaded = runCatching {
                client.storage.from(MomentsRepository.BUCKET).upload(imagePath, imageJpeg)
                true
            }.onFailure { AppLog.record("status-upload", it) }
                .getOrDefault(false)
            if (!uploaded) {
                return StatusOutcome.Failed(
                    Str.get(R.string.status_publish_failed)
                )
            }
            // The local copy is what survives the 3-month server
            // deletion (§59.13): saved under the same file name.
            runCatching { File(localDirFor(me), name).writeBytes(imageJpeg) }
        }
        val expiresAt = ChatLogic.isoOf(System.currentTimeMillis() + hours * 3600_000L)
        return try {
            // §73 F3: the insert deliberately does NOT ask for
            // the representation back. PostgREST filters an
            // INSERT's returned rows through the SELECT policy,
            // and an empty representation used to turn a landed
            // insert into a reported failure (rows.first() threw
            // into the generic branch below). Insert plainly —
            // the MomentsRepository.publish shape — then confirm
            // through the ordinary read path; if the fresh row is
            // not visible yet, the submitted values stand in
            // locally (the caller only needs the outcome and
            // refreshes from the read path right after).
            client.from("statuses").insert(
                StatusInsert(
                    authorId = me,
                    emoji = emoji,
                    body = body,
                    imagePath = imagePath,
                    expiresAt = expiresAt,
                    spoiler = spoiler
                )
            )
            capable = true
            val confirmed = statusOf(me)
            if (confirmed != null) {
                // §135 F3: one live status per author — prune the
                // rows this publish superseded, with their images.
                // Best-effort only: a prune failure must never
                // flip a landed publish into a reported failure.
                runCatching { pruneOlderStatuses(confirmed) }
                StatusOutcome.Ok(confirmed)
            } else {
                StatusOutcome.Ok(
                    StatusRow(
                        id = java.util.UUID.randomUUID().toString(),
                        authorId = me,
                        emoji = emoji,
                        body = body,
                        imagePath = imagePath,
                        createdAt = ChatLogic.nowIso(),
                        expiresAt = expiresAt,
                        spoiler = spoiler
                    )
                )
            }
        } catch (e: Exception) {
            if (imagePath != null) {
                runCatching {
                    client.storage.from(MomentsRepository.BUCKET).delete(listOf(imagePath))
                }
            }
            // §67 F1: classify by the error's shape, not by loose
            // text matching. A 42501 means the table exists but
            // this role has no privilege on it (schema-v15 shipped
            // without GRANTs) — the server needs a setup step, and
            // the copy says so. Only a genuinely missing table or
            // column earns NeedsUpgrade; anything else is a plain
            // failure with the honest generic wording.
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                MomentsLogic.isPermissionDenied(rest?.error, text) ->
                    StatusOutcome.Failed(
                        Str.get(R.string.status_publish_permission)
                    )
                rest?.error == "PGRST204" || rest?.error == "PGRST205" ||
                    rest?.error == "42P01" || rest?.error == "42703" ||
                    text.contains("does not exist") ||
                    text.contains("schema cache") ->
                    StatusOutcome.NeedsUpgrade
                // §68 F1: the shared network ruler instead of the
                // hand-matched text subset this branch used to keep.
                NetErrorLogic.isNetworkError(e) ->
                    StatusOutcome.Failed(Str.get(R.string.common_network_error))
                // §73 F3: the generic branch no longer throws the
                // server's error code away — a failure the ruler
                // cannot name carries its PostgREST/Postgres code
                // in the message, so one glance at the toast is
                // enough to tell a permission gap (42501) from a
                // schema-cache miss (PGRST204) from anything else.
                rest?.error != null ->
                    StatusOutcome.Failed(
                        Str.get(
                            R.string.status_publish_failed_code,
                            rest?.error ?: ""
                        )
                    )
                else -> StatusOutcome.Failed(
                    Str.get(R.string.status_publish_failed)
                )
            }
        }
    }

    /** Clears my current status (row delete; RLS: author only). */
    suspend fun clearMine(): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        val current = myStatus() ?: return true
        val imagePath = current.imagePath
        val deleted = runCatching {
            client.from("statuses").delete {
                filter { eq("id", current.id) }
            }
            true
        }.getOrDefault(false)
        if (!deleted) return false
        // §135 F2: the row is gone, so neither the server cron
        // (cleanup_status_images keys off live rows) nor the
        // launch sweep will ever delete this image — remove it
        // here, bucket copy and local copies alike.
        if (imagePath != null) {
            runCatching {
                client.storage.from(MomentsRepository.BUCKET).delete(listOf(imagePath))
            }
            deleteLocalCopy(me, imagePath)
        }
        return true
    }

    /**
     * Best-effort: delete my status rows older than [keep], with
     * their bucket images and local copies (§135 F3). Runs only
     * after the new row is confirmed live, so the kept row is
     * always the newest one this device just published.
     */
    private suspend fun pruneOlderStatuses(keep: StatusRow) {
        val client = Backend.client ?: return
        val me = myId() ?: return
        val rows = runCatching {
            client.from("statuses").select {
                filter { eq("author_id", me) }
                order("created_at", Order.DESCENDING)
                limit(50)
            }.decodeList<StatusRow>()
        }.getOrNull() ?: return
        val stale = StatusPruneLogic.staleRows(keep, rows)
        if (stale.isEmpty()) return
        val paths = stale.mapNotNull { it.imagePath }
        runCatching {
            client.from("statuses").delete {
                filter { isIn("id", stale.map { it.id }) }
            }
        }
        if (paths.isNotEmpty()) {
            runCatching {
                client.storage.from(MomentsRepository.BUCKET).delete(paths)
            }
            for (path in paths) deleteLocalCopy(me, path)
        }
    }

    /** Best-effort delete of one status image's local copies. */
    private fun deleteLocalCopy(uid: String, imagePath: String) {
        val name = imagePath.substringAfterLast('/')
        runCatching { File(localDirFor(uid), name).delete() }
        runCatching { File(legacyLocalDir, name).delete() }
    }

    suspend fun likesOf(statusId: String): List<StatusLike> {
        val client = Backend.client ?: return emptyList()
        return runCatching {
            client.from("status_likes").select {
                filter { eq("status_id", statusId) }
            }.decodeList<StatusLike>()
        }.getOrDefault(emptyList())
    }

    suspend fun commentsOf(statusId: String): List<StatusComment> {
        val client = Backend.client ?: return emptyList()
        return runCatching {
            client.from("status_comments").select {
                filter { eq("status_id", statusId) }
                order("created_at", Order.ASCENDING)
            }.decodeList<StatusComment>()
        }.getOrDefault(emptyList())
    }

    suspend fun setLiked(statusId: String, liked: Boolean): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        return try {
            if (liked) {
                client.from("status_likes").insert(
                    StatusLike(statusId = statusId, userId = me)
                )
            } else {
                client.from("status_likes").delete {
                    filter {
                        eq("status_id", statusId)
                        eq("user_id", me)
                    }
                }
            }
            true
        } catch (e: Exception) {
            // §158 F1: a fast double-tap sends two identical
            // like inserts; the second hits the (status_id,
            // user_id) primary key and used to surface as a
            // failure toast even though the like had landed.
            // A duplicate like is success in disguise — the
            // MomentsRepository.setLiked precedent, same shape.
            val raw = ((e as? RestException)?.description ?: e.message ?: "").lowercase()
            StatusLikeLogic.duplicateLikeIsSuccess(liked, raw)
        }
    }

    suspend fun addComment(statusId: String, body: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        return runCatching {
            client.from("status_comments").insert(
                StatusCommentInsert(statusId = statusId, authorId = me, body = body)
            )
            true
        }.getOrDefault(false)
    }

    /** Downloads a status background image (public-read path via the moments bucket rules). */
    suspend fun downloadImage(path: String): ByteArray? {
        val client = Backend.client ?: return null
        val fileName = path.substringAfterLast('/')
        // My own status images come from the local copy first —
        // it is the copy that outlives the server (§59.13).
        val me = myId()
        if (me != null && path.startsWith("$me/")) {
            runCatching { File(localDirFor(me), fileName).readBytes() }.getOrNull()
                ?.let { return it }
            // §63 F3: copies saved before the per-account move live
            // in the legacy shared directory. The file name is a
            // random UUID only the owner's own status rows ever
            // reference, so this fallback cannot cross accounts.
            runCatching { File(legacyLocalDir, fileName).readBytes() }.getOrNull()
                ?.let { return it }
        }
        return runCatching {
            client.storage.from(MomentsRepository.BUCKET).downloadAuthenticated(path)
        }.getOrNull()
    }

    /**
     * My statuses whose server image is inside the last-3-days
     * window before the 3-month deletion (§59.13): created more
     * than (3 months − 3 days) ago and not yet past 3 months.
     */
    suspend fun myStatusesNearingImageDeletion(): List<StatusRow> {
        val client = Backend.client ?: return emptyList()
        val me = myId() ?: return emptyList()
        val now = System.currentTimeMillis()
        val rows = runCatching {
            client.from("statuses").select {
                filter { eq("author_id", me) }
                order("created_at", Order.DESCENDING)
                limit(50)
            }.decodeList<StatusRow>()
        }.getOrDefault(emptyList())
        return rows.filter { row ->
            if (row.imagePath == null) return@filter false
            val createdMs = ChatLogic.parseIsoMs(row.createdAt)
            if (createdMs <= 0L) return@filter false
            val deleteAt = createdMs + IMAGE_KEEP_MS
            now in (deleteAt - WARN_WINDOW_MS) until deleteAt
        }
    }

    /**
     * Author-side fallback for the 3-month rule (§59.13): deletes
     * MY status images older than 3 months from the bucket (the
     * row and its text stay). Runs on launch; the schema-side
     * cleanup does the same for everyone else.
     */
    suspend fun sweepExpiredStatusImages() {
        val client = Backend.client ?: return
        val me = myId() ?: return
        val now = System.currentTimeMillis()
        val rows = runCatching {
            client.from("statuses").select {
                filter { eq("author_id", me) }
                order("created_at", Order.ASCENDING)
                limit(100)
            }.decodeList<StatusRow>()
        }.getOrDefault(emptyList())
        val doomed = rows.mapNotNull { row ->
            val path = row.imagePath ?: return@mapNotNull null
            val createdMs = ChatLogic.parseIsoMs(row.createdAt)
            if (createdMs > 0L && now - createdMs > IMAGE_KEEP_MS) path else null
        }
        if (doomed.isNotEmpty()) {
            runCatching {
                client.storage.from(MomentsRepository.BUCKET).delete(doomed)
            }
        }
    }

    companion object {
        /** Server keeps a status image 3 months (§59.13). */
        const val IMAGE_KEEP_MS = 90L * 24 * 60 * 60 * 1000

        /** The full-screen reminder window: the last 3 days before deletion. */
        const val WARN_WINDOW_MS = 3L * 24 * 60 * 60 * 1000

        /** The five preset durations in hours (owner's spec). */
        val DURATION_HOURS = listOf(2, 12, 24, 48, 72)
    }
}

/**
 * Pure duplicate-like decision for §158 F1: a like insert that
 * fails only because the (status_id, user_id) row already exists
 * — the fast double-tap racing itself — is success, not failure.
 * Only a like (never an unlike: deletes are idempotent) whose
 * lowercased error text names a duplicate/unique violation
 * counts; anything else stays a real failure.
 */
object StatusLikeLogic {
    fun duplicateLikeIsSuccess(liked: Boolean, rawLowercase: String): Boolean =
        liked && (rawLowercase.contains("duplicate") || rawLowercase.contains("unique"))
}

/**
 * Pure prune decision for §135 F3: which of my status rows are
 * stale once [keep] is confirmed live. Only rows strictly older
 * than the kept row (and not the kept row itself) go — a newer
 * row from another device is never pruned — and when the kept
 * row's timestamp cannot be parsed the answer is empty: prune
 * nothing rather than risk the live row.
 */
object StatusPruneLogic {
    fun staleRows(keep: StatusRow, rows: List<StatusRow>): List<StatusRow> {
        val keepMs = ChatLogic.parseIsoMs(keep.createdAt)
        if (keepMs <= 0L) return emptyList()
        return rows.filter { row ->
            if (row.id == keep.id || row.id.isBlank()) return@filter false
            val ms = ChatLogic.parseIsoMs(row.createdAt)
            ms > 0L && ms < keepMs
        }
    }
}
