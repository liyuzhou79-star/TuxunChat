package com.tuxunchat.android.data

import com.tuxunchat.android.util.FcmTokenLogic
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Uploads this device's FCM registration token to push_tokens
 * (§119, schema-v26): one row per account, upserted on the
 * user_id key, so the server's push sender can find the device
 * when a message or call arrives while the app is dead.
 *
 * A failed upload is silent by design — the table does not exist
 * until the stationmaster runs v26, and a token that cannot be
 * stored must never pop up or crash anything. The failure is
 * simply a false return; the next token refresh tries again.
 * Nothing here touches payments.
 */
class PushRepository(private val tokenStore: PushTokenStore) {

    /**
     * Stores [token] locally and uploads it. Returns true when the
     * server accepted the row. False covers every failure mode
     * (unusable token, no session, table missing, network down) —
     * all silent.
     */
    suspend fun uploadToken(token: String): Boolean {
        val cleaned = FcmTokenLogic.cleaned(token) ?: return false
        tokenStore.saveToken(cleaned)
        val client = Backend.client ?: return false
        val uid = client.auth.currentUserOrNull()?.id ?: return false
        return runCatching {
            client.from("push_tokens").upsert(
                PushTokenRow(userId = uid, token = cleaned)
            ) {
                onConflict = "user_id"
            }
            true
        }.getOrDefault(false)
    }

    /** Re-uploads the stored token, if any (cold start / account bind). */
    suspend fun reuploadStoredToken(): Boolean {
        val stored = tokenStore.token.value ?: return false
        return uploadToken(stored)
    }

    @Serializable
    data class PushTokenRow(
        @SerialName("user_id") val userId: String,
        @SerialName("token") val token: String,
        @SerialName("platform") val platform: String = "android",
        @SerialName("updated_at")
        val updatedAt: String = java.time.Instant.now().toString()
    )
}
