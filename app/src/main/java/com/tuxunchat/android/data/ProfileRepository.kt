package com.tuxunchat.android.data

import com.tuxunchat.android.util.AppLog

import com.tuxunchat.android.R
import com.tuxunchat.android.util.ProfileMediaPaths
import com.tuxunchat.android.util.Str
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

    /**
     * Unified profile cache (§120), wired by the app; null until
     * then. Every successful own-profile mutation below clears my
     * cached row through it, so the next read fetches the live row
     * instead of serving the name/avatar I just replaced.
     */
    var profileCache: ProfileCache? = null

    /** Clears my cached row after a successful own-profile write (§120). */
    private fun noteOwnChanged(me: String) {
        profileCache?.invalidateAsync(me)
    }

    fun myId(): String? =
        Backend.client?.auth?.currentUserOrNull()?.id

    /** Updates my display name (RLS: own row only). */
    suspend fun updateDisplayName(name: String): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("display_name", name)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.profile_name_failed))
        }
    }

    /**
     * Sets my profile description (§23.3). [value] is already
     * normalised by BioRules: trimmed text, or null to clear. On a
     * server that has not run schema-v8 yet the column does not
     * exist — PostgREST answers PGRST204 / a "does not exist"
     * error, which maps to [MomentsOutcome.NeedsUpgrade] so the
     * editor can say the server needs one more step instead of
     * pretending the description was saved.
     */
    suspend fun updateBio(value: String?): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("bio", value)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("bio") && text.contains("does not exist")) ||
                    (text.contains("bio") && text.contains("schema cache")) ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.profile_bio_failed))
            }
        }
    }

    /**
     * Sets my pat-a-pat suffix (§29.3). [value] is already
     * normalised by PatRules: trimmed text, or null to clear. On a
     * server that has not run schema-v10 yet the column does not
     * exist — PostgREST answers PGRST204 / a "does not exist"
     * error, which maps to [MomentsOutcome.NeedsUpgrade] so the
     * editor can say the server needs one more step instead of
     * pretending the suffix was saved.
     */
    suspend fun updatePatSuffix(value: String?): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("pat_suffix", value)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("pat_suffix") && text.contains("does not exist")) ||
                    (text.contains("pat_suffix") && text.contains("schema cache")) ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.profile_pat_failed))
            }
        }
    }

    /**
     * Sets my double-tap-avatar verb (§76.5, schema-v17): a
     * [com.tuxunchat.android.util.PatVerbLogic] key. Same fail-soft
     * shape as [updatePatSuffix] — on a server that has not run
     * schema-v17 the column does not exist, which maps to
     * [MomentsOutcome.NeedsUpgrade] so the editor can say the
     * server needs one more step instead of pretending it saved.
     */
    suspend fun updatePatVerb(value: String?): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("pat_verb", value)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("pat_verb") && text.contains("does not exist")) ||
                    (text.contains("pat_verb") && text.contains("schema cache")) ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.profile_pat_failed))
            }
        }
    }

    /**
     * Writes my homepage song's four columns (§87.2, schema-v20):
     * title, bucket path, cover path (nullable) and duration in
     * seconds. Same fail-soft shape as [updateBio] — on a server
     * that has not run schema-v20 the columns do not exist, which
     * maps to [MomentsOutcome.NeedsUpgrade] so the editor can say
     * the server needs one more step instead of pretending the
     * song was saved.
     */
    suspend fun updateMusicFields(
        title: String,
        path: String,
        coverPath: String?,
        durationSec: Int
    ): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("music_title", title)
                set("music_path", path)
                set("music_cover_path", coverPath)
                set("music_duration_s", durationSec)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("music_") && text.contains("does not exist")) ||
                    (text.contains("music_") && text.contains("schema cache")) ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.music_save_failed))
            }
        }
    }

    /**
     * Clears my homepage song (§87.2): all four columns back to
     * NULL, so every profile page stops rendering the capsule.
     * Same fail-soft shape as [updateMusicFields].
     */
    suspend fun clearMusicFields(): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                // A bare null is ambiguous across the set() overloads
                // — the cast picks the column's type.
                set("music_title", null as String?)
                set("music_path", null as String?)
                set("music_cover_path", null as String?)
                set("music_duration_s", null as Int?)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    (text.contains("music_") && text.contains("does not exist")) ||
                    (text.contains("music_") && text.contains("schema cache")) ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.music_save_failed))
            }
        }
    }

    /**
     * Sets my gender / region (§59.8, schema-v15). Either may be
     * null (not shown). Pre-v15 the columns do not exist, which
     * maps to [MomentsOutcome.NeedsUpgrade] like the other
     * late-schema fields.
     */
    suspend fun updateGenderRegion(gender: String?, region: String?): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("gender", gender)
                set("region", region)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    text.contains("does not exist") || text.contains("schema cache") ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.profile_gender_region_failed))
            }
        }
    }

    /** Sets who may see how far back into my moments (§59.7, schema-v15). */
    suspend fun updateMomentsRange(range: String): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("moments_range", range)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            when {
                rest?.error == "PGRST204" || rest?.error == "42703" ||
                    text.contains("does not exist") || text.contains("schema cache") ->
                    MomentsOutcome.NeedsUpgrade
                else -> classify(e, Str.get(R.string.profile_range_failed))
            }
        }
    }

    /**
     * Stamps (or clears, with null) my media-quota red-line
     * crossing (§59.19). Returns true when the server row now
     * holds the stamp. §68 F2: this used to swallow every error
     * and return Unit — a failed stamp write (offline, or the
     * pre-grants-fix 42501) silently reset the quota grace clock
     * on the next launch, because the server column was the only
     * place the stamp lived. The caller (MediaPolicyRepository)
     * now keeps a persisted local mirror and retries the server
     * write on a later pass; the Boolean is what lets it know
     * the mirror is still ahead of the server.
     */
    suspend fun setMediaOverSince(iso: String?): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        return runCatching {
            client.from("profiles").update({
                set("media_over_since", iso)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            true
        }.onFailure { AppLog.record("profile-media-stamp", it) }
            .getOrDefault(false)
    }

    /**
     * Sets my TChatID (§17.8). The server guard allows this exactly
     * once (while the stored value is still the username default);
     * a unique-index hit means someone else owns the handle. Both
     * refusals are mapped to plain-language messages here.
     */
    suspend fun updateTChatId(
        newId: String,
        changedAtIso: String? = null
    ): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        return try {
            client.from("profiles").update({
                set("tchat_id", newId)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            val rest = e as? RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            val code = rest?.error
            when {
                code == "23505" || text.contains("23505") ||
                    text.contains("profiles_tchat_id_lower_idx") ||
                    text.contains("duplicate key") ->
                    MomentsOutcome.Failed(Str.get(R.string.tchatid_taken))
                text.contains("once a month") ||
                    text.contains("can only be changed once") -> {
                    // Monthly limit (§21.3): name the next date the
                    // change opens again whenever we know it.
                    val nextDate =
                        com.tuxunchat.android.util.TChatIdRules
                            .nextChangeDate(changedAtIso)
                    MomentsOutcome.Failed(
                        if (nextDate != null) {
                            Str.get(R.string.tchatid_monthly_error, nextDate)
                                .ifEmpty { "一个月只能改一次，下次可改：$nextDate" }
                        } else {
                            Str.get(R.string.tchatid_monthly_error_nodate)
                                .ifEmpty { "一个月只能改一次，这个月已经改过了" }
                        }
                    )
                }
                text.contains("format invalid") || text.contains("profiles_tchat_id_format") ->
                    MomentsOutcome.Failed(
                        com.tuxunchat.android.util.TChatIdRules.error(newId)
                            ?: Str.get(R.string.me_tchatid_hint)
                    )
                else -> classify(e, Str.get(R.string.tchatid_failed))
            }
        }
    }

    /**
     * Uploads a new avatar JPEG and points profiles.avatar_path at
     * it. The previous avatar file is removed best-effort.
     * Returns the new bucket path.
     */
    suspend fun uploadAvatar(jpeg: ByteArray, previousPath: String?): MomentsOutcome<String> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        val path = ProfileMediaPaths.avatarPath(me, System.currentTimeMillis())
        return try {
            client.storage.from(MomentsRepository.BUCKET).upload(path, jpeg)
            client.from("profiles").update({
                set("avatar_path", path)
            }) {
                filter { eq("id", me) }
            }
            noteOwnChanged(me)
            if (ProfileMediaPaths.isAvatarFileOf(previousPath, me) && previousPath != path) {
                runCatching {
                    client.storage.from(MomentsRepository.BUCKET)
                        .delete(listOf(previousPath!!))
                }
            }
            MomentsOutcome.Ok(path)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.profile_avatar_failed))
        }
    }

    /**
     * Replaces my moments cover at its fixed path
     * (delete-then-insert; the bucket has no UPDATE policy).
     */
    suspend fun uploadCover(jpeg: ByteArray): MomentsOutcome<Unit> {
        val client = Backend.client ?: return MomentsOutcome.NotConfigured
        val me = myId() ?: return MomentsOutcome.Failed(Str.get(R.string.profile_session_lost))
        val path = ProfileMediaPaths.coverPath(me)
        return try {
            runCatching {
                client.storage.from(MomentsRepository.BUCKET).delete(listOf(path))
            }
            client.storage.from(MomentsRepository.BUCKET).upload(path, jpeg)
            MomentsOutcome.Ok(Unit)
        } catch (e: Exception) {
            classify(e, Str.get(R.string.profile_cover_failed))
        }
    }

    /** Downloads a public-to-friends image (avatar / cover / moment photo). */
    suspend fun downloadPublicImage(path: String): ByteArray? {
        val client = Backend.client ?: return null
        return runCatching {
            client.storage.from(MomentsRepository.BUCKET).downloadAuthenticated(path)
        }.onFailure { AppLog.record("profile-download", it) }.getOrNull()
    }

    private fun <T> classify(e: Exception, fallback: String): MomentsOutcome<T> {
        val rest = e as? RestException
        val text = ((rest?.description ?: e.message) ?: "").lowercase()
        return when {
            // §67 F2: a 42501 is the server missing a setup step
            // (schema-v15 shipped its tables/columns and RLS
            // policies without the matching GRANTs) — say exactly
            // that, never a "not open yet" style fallback.
            MomentsLogic.isPermissionDenied(rest?.error, text) ->
                MomentsOutcome.Failed(Str.get(R.string.profile_save_permission))
            // Bucket missing => schema-v2 storage part has not run yet.
            text.contains("bucket") && text.contains("not found") ->
                MomentsOutcome.NeedsUpgrade
            // §68 F1: the shared network ruler (cause-chain walk,
            // full pattern set) instead of this file's old
            // hand-matched text subset.
            NetErrorLogic.isNetworkError(e) ->
                MomentsOutcome.Failed(Str.get(R.string.common_network_error))
            // §74.3: generic branch keeps the error code (§73
            // status precedent) instead of swallowing it.
            rest?.error != null ->
                MomentsOutcome.Failed(
                    Str.get(R.string.common_failed_code, rest?.error ?: "")
                )
            else -> MomentsOutcome.Failed(fallback)
        }
    }
}
