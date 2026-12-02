package com.tuxunchat.android.data

import com.tuxunchat.android.util.VideoLinkLogic
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * Short-video link feed (§59.24): the server stores links and
 * metadata only — playback and bytes stay on YouTube.
 *
 * Fail-soft like every v15 surface: when schema-v15 has not run,
 * the feed reports [FeedOutcome.NeedsUpgrade] and the page shows
 * a plain-language "not open yet" state instead of crashing.
 */
class VideosRepository {

    sealed interface FeedOutcome {
        data class Ok(val videos: List<SharedVideo>) : FeedOutcome
        object NeedsUpgrade : FeedOutcome
        data class Failed(val message: String) : FeedOutcome
    }

    private fun myId(): String? = Backend.client?.auth?.currentUserOrNull()?.id

    suspend fun feed(): FeedOutcome {
        val client = Backend.client ?: return FeedOutcome.Failed("backend")
        return try {
            val rows = client.from("shared_videos").select {
                order("created_at", Order.DESCENDING)
                limit(100)
            }.decodeList<SharedVideo>()
            FeedOutcome.Ok(rows)
        } catch (e: Exception) {
            val rest = e as? io.github.jan.supabase.exceptions.RestException
            val text = ((rest?.description ?: e.message) ?: "").lowercase()
            if (
                // §67 F5: a 42501 is the server-side setup gap
                // (table present, privilege missing) — the same
                // "server not ready" state as a missing table,
                // never the generic black failure page.
                MomentsLogic.isPermissionDenied(rest?.error, text) ||
                "pgrst205" in text || "404" in text ||
                "shared_videos" in text && "not" in text && "found" in text ||
                "does not exist" in text || "42p01" in text
            ) {
                FeedOutcome.NeedsUpgrade
            } else {
                FeedOutcome.Failed(e.message ?: "failed")
            }
        }
    }

    /**
     * Looks up title + cover via YouTube's keyless oEmbed. Any
     * failure falls back to the deterministic cover pattern and an
     * empty title (the page shows the sharer's words / id then) —
     * sharing must not die because a metadata lookup did.
     */
    suspend fun fetchOEmbed(sourceUrl: String, videoId: String): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val fallback = "" to VideoLinkLogic.thumbUrl(videoId)
            try {
                val conn = URL(VideoLinkLogic.oEmbedUrl(sourceUrl))
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 6_000
                conn.readTimeout = 6_000
                conn.setRequestProperty("User-Agent", "TuxunChat")
                val body = conn.inputStream.bufferedReader().readText()
                val root = Json.parseToJsonElement(body).jsonObject
                val title = root["title"]?.jsonPrimitive?.content ?: ""
                val thumb = root["thumbnail_url"]?.jsonPrimitive?.content
                    ?: VideoLinkLogic.thumbUrl(videoId)
                title to thumb
            } catch (e: Exception) {
                fallback
            }
        }

    suspend fun share(parsed: VideoLinkLogic.Parsed.Supported): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        // §69 F11: sharing is idempotent per (author, video). The
        // batch parser only dedupes inside one paste; sharing the
        // same video again on another occasion used to insert a
        // second row — invisible in the merged feed (deduped by
        // video id) until the user deleted "the" video and the
        // hidden copy surfaced on the next load. An existing row
        // counts as landed. The check is best-effort: if the
        // lookup itself fails we still try the insert rather
        // than letting the guard block a share.
        val alreadyMine = runCatching {
            client.from("shared_videos").select {
                filter {
                    eq("author_id", me)
                    eq("video_id", parsed.videoId)
                }
                limit(1)
            }.decodeList<SharedVideo>().isNotEmpty()
        }.getOrDefault(false)
        if (alreadyMine) return true
        val (title, thumb) = fetchOEmbed(parsed.sourceUrl, parsed.videoId)
        return try {
            client.from("shared_videos").insert(
                SharedVideoInsert(
                    authorId = me,
                    platform = parsed.platform,
                    videoId = parsed.videoId,
                    sourceUrl = parsed.sourceUrl,
                    title = title,
                    thumbUrl = thumb
                )
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Shares every link in a batch; returns how many landed. */
    suspend fun shareAll(links: List<VideoLinkLogic.Parsed.Supported>): Int {
        var landed = 0
        for (link in links) {
            if (share(link)) landed++
        }
        return landed
    }

    suspend fun deleteMine(id: String): Boolean {
        val client = Backend.client ?: return false
        val me = myId() ?: return false
        return runCatching {
            client.from("shared_videos").delete {
                filter {
                    eq("id", id)
                    eq("author_id", me)
                }
            }
            true
        }.getOrDefault(false)
    }

    /**
     * One real connectivity probe (§59.24): a light GET to
     * YouTube's generate_204 with short timeouts. The verdict is
     * classified by [com.tuxunchat.android.util.YoutubeProbeLogic]
     * — REACHABLE / UNREACHABLE / ERROR — never by IP geography.
     */
    suspend fun probeYoutube(context: android.content.Context):
        com.tuxunchat.android.util.YoutubeProbeLogic.Verdict =
        withContext(Dispatchers.IO) {
            val hasNetwork = hasUsableNetwork(context)
            var httpCode = -1
            val outcome = try {
                val conn = URL("https://www.youtube.com/generate_204")
                    .openConnection() as HttpURLConnection
                conn.connectTimeout = 4_000
                conn.readTimeout = 4_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "TuxunChat")
                // §67 F5: the code itself is the evidence — only
                // a real 204 proves YouTube answered (see
                // YoutubeProbeLogic.classify).
                httpCode = conn.responseCode
                com.tuxunchat.android.util.YoutubeProbeLogic.Outcome.HTTP_ANSWER
            } catch (e: java.io.IOException) {
                com.tuxunchat.android.util.YoutubeProbeLogic.Outcome.TRANSPORT_FAILURE
            } catch (e: Exception) {
                com.tuxunchat.android.util.YoutubeProbeLogic.Outcome.UNEXPECTED
            }
            com.tuxunchat.android.util.YoutubeProbeLogic
                .classify(hasNetwork, outcome, httpCode)
        }

    private fun hasUsableNetwork(context: android.content.Context): Boolean {
        val cm = context.getSystemService(
            android.content.Context.CONNECTIVITY_SERVICE
        ) as? android.net.ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(
            android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET
        )
    }
}
