package com.tuxunchat.android.util

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** One published release, as the About page needs it (design card §14.3). */
data class ReleaseInfo(
    val tag: String,
    val name: String,
    val body: String,
    val url: String
)

@Serializable
private data class GithubReleaseDto(
    val tag_name: String = "",
    val name: String = "",
    val body: String = "",
    val html_url: String = ""
)

/**
 * Pure version arithmetic for the manual update check: parsing,
 * comparing and reading the GitHub release JSON. Unit-tested.
 */
object UpdateCheckLogic {

    private val json = Json { ignoreUnknownKeys = true }

    /** "v1.9.0" / "1.9" → [1, 9, 0] / [1, 9]; null when it is not a version. */
    fun parseVersion(text: String): List<Int>? {
        val cleaned = text.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split(".")
        if (parts.any { it.isEmpty() }) return null
        return parts.map { it.toIntOrNull() ?: return null }
    }

    /** True when [remoteTag] names a strictly newer version than [currentVersion]. */
    fun isNewer(remoteTag: String, currentVersion: String): Boolean {
        val remote = parseVersion(remoteTag) ?: return false
        val current = parseVersion(currentVersion) ?: return false
        val length = maxOf(remote.size, current.size)
        for (i in 0 until length) {
            val r = remote.getOrElse(i) { 0 }
            val c = current.getOrElse(i) { 0 }
            if (r != c) return r > c
        }
        return false
    }

    /** Reads the GitHub "latest release" JSON; null when unusable. */
    fun parseLatestRelease(jsonText: String): ReleaseInfo? {
        val dto = try {
            json.decodeFromString<GithubReleaseDto>(jsonText)
        } catch (e: Exception) {
            return null
        }
        if (dto.tag_name.isBlank() || dto.html_url.isBlank()) return null
        return ReleaseInfo(
            tag = dto.tag_name,
            name = dto.name,
            body = dto.body,
            url = dto.html_url
        )
    }

    /** First non-blank lines of the release notes, for the summary card. */
    fun summaryLines(body: String, maxLines: Int = 6): String =
        body.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .take(maxLines)
            .joinToString("\n")
}

/**
 * The network side of the update check, dual-channel since v2.0.0
 * (design card §17.5): the CDN copy of the release manifest first
 * (fast and reachable where api.github.com is not), the public
 * GitHub API as the fallback; only when both fail does the caller
 * see null. Only ever fired when the user taps "check for updates"
 * — nothing polls in the background (§14.3).
 */
object UpdateChecker {

    /** CDN manifest, refreshed together with every GitHub Release. */
    private const val CDN_LATEST_URL =
        "https://cdn.jsdelivr.net/gh/liyuzhou79-star/TuxunChat@main/latest.json"

    private const val GITHUB_LATEST_URL =
        "https://api.github.com/repos/liyuzhou79-star/TuxunChat/releases/latest"

    /** The latest release, or null when both channels fail. */
    suspend fun fetchLatest(): ReleaseInfo? =
        fetchFrom(CDN_LATEST_URL) ?: fetchFrom(GITHUB_LATEST_URL)

    private suspend fun fetchFrom(url: String): ReleaseInfo? =
        withContext(Dispatchers.IO) {
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("Accept", "application/json")
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        return@withContext null
                    }
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    // The CDN manifest carries the same field names
                    // as the GitHub release JSON, so one parser
                    // serves both channels.
                    UpdateCheckLogic.parseLatestRelease(text)
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                null
            }
        }
}
