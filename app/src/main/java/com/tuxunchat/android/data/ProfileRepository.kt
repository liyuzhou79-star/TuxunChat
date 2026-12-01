package com.tuxunchat.android.data

import com.tuxunchat.android.util.ProfileMediaPaths
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.storage.storage

/**
 * Own-profile editing: display name, avatar and moments cover.
 *
 * Avatar and cover files live in the `moments` bucket (schema-v2):
 * its policies allow writing under your own `<uid>/` folder and
 * reading your own plus accepted friends' folders — exactly the
 * visibility avatars need. Avatars use a fresh file name per upload
 * (the bucket has no UPDATE policy, so no in-place overwrite) and
 * the live path is stored in profiles.avatar_path; the cover uses
 * one fixed path, replaced delete-then-insert. When the bucket is
 * not on the server yet, calls degrade to
 * [MomentsOutcome.NeedsUpgrade] instead of raw errors.
 */
class ProfileRepository {

    fun myId(): String? =
        Backend.client?.auth?.currentUserOrNull()?.id

    /** Updates my display name (RLS: own row only). */
    suspend fun updateDisplayName(name: String): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed("登录状态丢了，重新登录再试")
        return try {
            client.from("profiles").update({
                set("display_name", name)
            }) {
                filter { eq("id", me) }
            }
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, "昵称没存上，检查一下网络再试")
        }
    }

    /**
     * Uploads a new avatar JPEG and points profiles.avatar_path at
     * it. The previous avatar file is removed best-effort.
     * Returns the new bucket path.
     */
    suspend fun uploadAvatar(jpeg: ByteArray, previousPath: String?): MomentsOutcome<String> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed("登录状态丢了，重新登录再试")
        val path = ProfileMediaPaths.avatarPath(me, System.currentTimeMillis())
        return try {
            client.storage.from(MomentsRepository.BUCKET).upload(path, jpeg)
            client.from("profiles").update({
                set("avatar_path", path)
            }) {
                filter { eq("id", me) }
            }
            if (ProfileMediaPaths.isAvatarFileOf(previousPath, me) && previousPath != path) {
                runCatching {
                    client.storage.from(MomentsRepository.BUCKET)
                        .delete(listOf(previousPath!!))
                }
            }
            MomentsOutcome.Ok(path)
        } catch (e: Exception) {
            classify(e, "头像没传上去，检查一下网络再试")
        }
    }

    /**
     * Replaces my moments cover at its fixed path
     * (delete-then-insert; the bucket has no UPDATE policy).
     */
    suspend fun uploadCover(jpeg: ByteArray): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed("登录状态丢了，重新登录再试")
        val path = ProfileMediaPaths.coverPath(me)
        return try {
            runCatching {
                client.storage.from(MomentsRepository.BUCKET).delete(listOf(path))
            }
            client.storage.from(MomentsRepository.BUCKET).upload(path, jpeg)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, "封面没传上去，检查一下网络再试")
        }
    }

    /** Downloads a public-to-friends image (avatar / cover / moment photo). */
    suspend fun downloadPublicImage(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(MomentsRepository.BUCKET).downloadAuthenticated(path)
        }.getOrNull()
    }

    private fun <T> classify(e: Exception, fallback: String): MomentsOutcome<T> {
        val rest = e as? RestException
        val text = ((rest?.description ?: e.message) ?: "").lowercase()
        return when {
            // Bucket missing => schema-v2 storage part has not run yet.
            text.contains("bucket") && text.contains("not found") ->
                MomentsOutcome.NeedsUpgrade
            e is java.io.IOException ||
                text.contains("unable to resolve host") ||
                text.contains("timeout") ||
                text.contains("connection") ||
                text.contains("network") ->
                MomentsOutcome.Failed("网络连不上，检查一下网络再试")
            else -> MomentsOutcome.Failed(fallback)
        }
    }
}
