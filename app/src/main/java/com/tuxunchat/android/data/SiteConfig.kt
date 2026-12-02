package com.tuxunchat.android.data

import com.tuxunchat.android.R
import com.tuxunchat.android.util.Str
import com.tuxunchat.android.util.UpdateCheckLogic
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The single row of the `site_config` table (schema-v11, §30.3):
 * announcement, registration switches, feature flags, maintenance
 * mode and the force-update floor. Every field defaults to the
 * "no restriction" value, so a server that has not run schema-v11
 * yet (or a failed fetch) reads exactly like the old behaviour —
 * nobody gets locked out by a missing table.
 */
@Serializable
data class SiteConfig(
    val id: Int = 1,
    val announcement: String = "",
    @SerialName("announcement_updated_at") val announcementUpdatedAt: String? = null,
    @SerialName("registration_open") val registrationOpen: Boolean = true,
    @SerialName("invite_required") val inviteRequired: Boolean = true,
    @SerialName("calls_enabled") val callsEnabled: Boolean = true,
    @SerialName("moments_enabled") val momentsEnabled: Boolean = true,
    @SerialName("groups_enabled") val groupsEnabled: Boolean = true,
    val maintenance: Boolean = false,
    @SerialName("maintenance_message") val maintenanceMessage: String = "",
    @SerialName("min_version") val minVersion: String = "",
    /** Media quota warning line in bytes (schema-v15, §59.19); null/absent = built-in default. */
    @SerialName("media_warn_bytes") val mediaWarnBytes: Long? = null,
    /** Media quota red line in bytes (schema-v15, §59.19); null/absent = built-in default. */
    @SerialName("media_limit_bytes") val mediaLimitBytes: Long? = null,
    @SerialName("updated_at") val updatedAt: String? = null
) {
    companion object {
        /** The fail-soft default: everything open, nothing announced. */
        val DEFAULT = SiteConfig()
    }

    val announcementText: String get() = announcement.trim()
    val minVersionText: String get() = minVersion.trim()
}

/** Pure gate/visibility derivations over [SiteConfig]; unit-tested (§30.6). */
object SiteConfigLogic {

    /** Which full-screen block, if any, stands between the user and the app. */
    enum class Block { NONE, DEACTIVATED, MAINTENANCE, FORCE_UPDATE }

    /**
     * Gate order (§30.6): deactivated first, then maintenance,
     * then the version floor. Maintenance only blocks a *confirmed*
     * non-admin: when the admin check itself failed we cannot tell
     * the admin from a regular user, and locking the admin out of
     * his own app (audit U4) is the worse failure — so a failed
     * check passes, exactly like a failed config fetch does.
     */
    fun blockFor(
        deactivated: Boolean,
        config: SiteConfig,
        admin: AdminCheck,
        currentVersion: String
    ): Block = when {
        deactivated -> Block.DEACTIVATED
        config.maintenance && admin == AdminCheck.NotAdmin -> Block.MAINTENANCE
        isBelowMin(currentVersion, config.minVersionText) -> Block.FORCE_UPDATE
        else -> Block.NONE
    }

    /** True when [currentVersion] sits strictly below the [minVersion] floor. */
    fun isBelowMin(currentVersion: String, minVersion: String): Boolean {
        if (minVersion.isBlank()) return false
        // The floor is "newer than current" exactly when the
        // existing update-check comparison says so.
        return UpdateCheckLogic.isNewer(minVersion, currentVersion)
    }

    /** Per-account dismissal key for one announcement text (§30.6). */
    fun announcementKey(uid: String, announcement: String): String =
        uid + "|" + announcement.trim().hashCode().toString(16)

    /** The bar shows when there is text and this account has not dismissed this text. */
    fun announcementVisible(
        config: SiteConfig,
        uid: String?,
        dismissed: Set<String>
    ): Boolean {
        val text = config.announcementText
        if (text.isEmpty()) return false
        val owner = uid ?: return true
        return announcementKey(owner, text) !in dismissed
    }

    /** Registration is blocked only on a *loaded* config that says so. */
    fun registrationBlocked(config: SiteConfig?): Boolean =
        config != null && !config.registrationOpen

    /** The invite field turns optional only on a loaded config that says so. */
    fun inviteOptional(config: SiteConfig?): Boolean =
        config != null && !config.inviteRequired
}

/**
 * Reads `site_config` and holds the latest copy for the whole app.
 *
 * The table is world-readable by design (its contents are shown to
 * every user anyway, and the registration screen needs it before
 * login), so one plain select serves both the signed-out and the
 * signed-in states. All failures collapse to the last known config
 * — [SiteConfig.DEFAULT] until the first successful load.
 */
class SiteConfigRepository {

    private val _state = MutableStateFlow(SiteConfig.DEFAULT)
    val state: StateFlow<SiteConfig> = _state

    val current: SiteConfig get() = _state.value

    /** Refreshes the shared state; returns the best config we have either way. */
    suspend fun refresh(): SiteConfig {
        val outcome = fetch()
        if (outcome is RepoOutcome.Ok) {
            _state.value = outcome.value
        }
        return _state.value
    }

    /** One load with the failure kept, for screens that must tell the user why. */
    suspend fun loadOutcome(): RepoOutcome<SiteConfig> = fetch()

    private suspend fun fetch(): RepoOutcome<SiteConfig> {
        val client = Backend.client ?: return RepoOutcome.NotConfigured
        return try {
            val row = client.from("site_config").select()
                .decodeSingleOrNull<SiteConfig>()
            RepoOutcome.Ok(row ?: SiteConfig.DEFAULT)
        } catch (e: Exception) {
            RepoOutcome.Failed(errorMessage(e))
        }
    }

    private fun errorMessage(e: Exception): String {
        val rest = e as? RestException
        val raw = ((rest?.description ?: e.message) ?: "").lowercase()
        return when {
            rest?.error == "PGRST205" || raw.contains("could not find the table") ||
                raw.contains("site_config") && raw.contains("does not exist") ||
                raw.contains("schema cache") ->
                Str.get(R.string.site_needs_upgrade)
            e is java.io.IOException || raw.contains("unable to resolve host") ||
                raw.contains("timeout") || raw.contains("connection") ||
                raw.contains("network") ->
                Str.get(R.string.common_network_error)
            else -> Str.get(R.string.site_load_failed)
        }
    }
}
