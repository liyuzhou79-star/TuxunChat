package com.tuxunchat.android.data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import io.github.jan.supabase.storage.storage

/**
 * Homepage music storage (§87.2): the `avatars` bucket (created
 * by schema-v20 — see §87.0 for why it is a new bucket rather
 * than the `moments` bucket the avatars actually live in).
 * One song per person; replacing uploads the new files first,
 * points the profile row at them, and only then deletes the old
 * files — any step failing leaves the old song playable.
 */
class MusicRepository(
    private val profiles: ProfileRepository = ProfileRepository()
) {

    companion object {
        /** The bucket schema-v20 creates (§87.1). */
        const val BUCKET = "avatars"

        /** Fresh-name paths (§87.2): no UPDATE policy, so a new upload gets a new name. */
        fun musicPath(userId: String, epochMs: Long): String =
            "$userId/music-$epochMs.mp3"

        fun coverPath(userId: String, epochMs: Long): String =
            "$userId/music-cover-$epochMs.jpg"

        /** True for files produced by [musicPath] (safe to clean up). */
        fun isMusicFileOf(path: String?, userId: String): Boolean {
            if (path == null) return false
            val prefix = "$userId/music-"
            return path.startsWith(prefix) && path.endsWith(".mp3")
        }

        /** True for files produced by [coverPath] (safe to clean up). */
        fun isMusicCoverFileOf(path: String?, userId: String): Boolean {
            if (path == null) return false
            val prefix = "$userId/music-cover-"
            return path.startsWith(prefix) && path.endsWith(".jpg")
        }
    }

    fun myId(): String? = profiles.myId()

    /**
     * What a successful save hands back: just the four new
     * column values, so the caller can `profile.copy(...)` them
     * onto the full profile it already holds. (Returning a
     * half-built Profile here would corrupt the caller's copy.)
     */
    data class MusicSaved(
        val title: String,
        val path: String,
        val coverPath: String?,
        val durationSec: Int
    )

    /**
     * Saves a song: upload audio, then the cover when there is
     * one, then point the profile row at the new files, then
     * delete the previous files best-effort. Returns the new
     * column values on success. A failure before the row write leaves
     * the old song untouched (the newly uploaded files are
     * orphaned in the bucket — one song's worth, cleaned up by
     * the next successful replace).
     */
    suspend fun saveSong(
        audio: ByteArray,
        title: String,
        durationSec: Int,
        coverJpeg: ByteArray?,
        previousMusicPath: String?,
        previousCoverPath: String?
    ): MomentsOutcome<MusicSaved> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        val now = System.currentTimeMillis()
        val newPath = musicPath(me, now)
        val newCoverPath = if (coverJpeg != null) coverPath(me, now) else null
        return try {
            client.storage.from(BUCKET).upload(newPath, audio)
            if (coverJpeg != null && newCoverPath != null) {
                client.storage.from(BUCKET).upload(newCoverPath, coverJpeg)
            }
            when (val row = profiles.updateMusicFields(title, newPath, newCoverPath, durationSec)) {
                is MomentsOutcome.Ok -> {
                    deleteQuietly(previousMusicPath)
                    deleteQuietly(previousCoverPath)
                    MomentsOutcome.Ok(
                        MusicSaved(
                            title = title,
                            path = newPath,
                            coverPath = newCoverPath,
                            durationSec = durationSec
                        )
                    )
                }
                MomentsOutcome.NeedsUpgrade -> {
                    // The row write found no columns (pre-v20
                    // server): the new files stay orphaned, the
                    // old song is untouched — say the server needs
                    // one more step, never fake a save.
                    deleteQuietly(newPath)
                    deleteQuietly(newCoverPath)
                    MomentsOutcome.NeedsUpgrade
                }
                MomentsOutcome.NotConfigured -> MomentsOutcome.NotConfigured
                is MomentsOutcome.Failed -> {
                    deleteQuietly(newPath)
                    deleteQuietly(newCoverPath)
                    MomentsOutcome.Failed(row.message)
                }
            }
        } catch (e: Exception) {
            deleteQuietly(newPath)
            deleteQuietly(newCoverPath)
            classify(e)
        }
    }

    /**
     * Deletes my song: the profile row first, then the bucket
     * files (§88 F-M3). If the row clear fails the files stay put
     * and the old song keeps playing — the same rule as a failed
     * replace. (Files first would strand a row pointing at deleted
     * files: a capsule that can never play.)
     */
    suspend fun deleteSong(
        previousMusicPath: String?,
        previousCoverPath: String?
    ): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        if (myId() == null) return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            when (val cleared = profiles.clearMusicFields()) {
                is MomentsOutcome.Ok -> {
                    deleteQuietly(previousMusicPath)
                    deleteQuietly(previousCoverPath)
                    MomentsOutcome.Ok(Unit)
                }
                MomentsOutcome.NeedsUpgrade -> MomentsOutcome.NeedsUpgrade
                MomentsOutcome.NotConfigured -> MomentsOutcome.NotConfigured
                is MomentsOutcome.Failed -> MomentsOutcome.Failed(cleared.message)
            }
        } catch (e: Exception) {
            classify(e)
        }
    }

    /** Downloads one song's bytes (private cache file playback, §87.5), or null. */
    suspend fun downloadMusicBytes(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(BUCKET).downloadAuthenticated(path)
        }.getOrNull()
    }

    /** Downloads one cover's bytes, or null. */
    suspend fun downloadCoverBytes(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(BUCKET).downloadAuthenticated(path)
        }.getOrNull()
    }

    /** Decodes a cover to a bitmap for the capsule / player / notification. */
    suspend fun coverBitmap(path: String): ImageBitmap? {
        val bytes = downloadCoverBytes(path) ?: return null
        return runCatching {
            com.tuxunchat.android.util.ImageShrink.decodeBounded(bytes, targetEdge = 1024)
                ?.asImageBitmap()
        }.getOrNull()
    }

    private suspend fun deleteQuietly(path: String?) {
        if (path == null) return
        val client = Backend.client ?: return
        runCatching { client.storage.from(BUCKET).delete(listOf(path)) }
    }

    private fun <T> classify(e: Exception): MomentsOutcome<T> {
        val text = (e.message ?: "").lowercase()
        return when {
            MomentsLogic.isPermissionDenied(null, text) ->
                MomentsOutcome.Failed(Str.get(R.string.profile_save_permission))
            text.contains("bucket") && text.contains("not found") ->
                MomentsOutcome.NeedsUpgrade
            NetErrorLogic.isNetworkError(e) ->
                MomentsOutcome.Failed(Str.get(R.string.common_network_error))
            else -> MomentsOutcome.Failed(Str.get(R.string.music_save_failed))
        }
    }
}
