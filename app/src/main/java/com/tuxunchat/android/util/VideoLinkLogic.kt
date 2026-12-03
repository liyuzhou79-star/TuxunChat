package com.tuxunchat.android.util

/**
 * Video link parsing for the short-video page (§59.24).
 *
 * The data shape is platform-extensible from day one — platform +
 * video id + original URL — but this version RECOGNISES YouTube
 * only. Bilibili / Douyin links are detected so the UI can say
 * "not supported yet" in plain words instead of a generic
 * failure; anything else is simply not a video link we know.
 *
 * Pure logic, sample-table tested.
 */
object VideoLinkLogic {

    const val PLATFORM_YOUTUBE = "youtube"
    const val PLATFORM_BILIBILI = "bilibili"
    const val PLATFORM_DOUYIN = "douyin"

    sealed interface Parsed {
        /** A recognised, supported link. */
        data class Supported(
            val platform: String,
            val videoId: String,
            val sourceUrl: String
        ) : Parsed

        /** A known platform this version does not carry yet. */
        data class Unsupported(val platform: String) : Parsed

        /** Not a video link we can place at all. */
        object Invalid : Parsed
    }

    private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

    /** First 11-char id-shaped token in [text], if any. */
    private fun idIn(text: String): String? =
        VIDEO_ID.find(text)?.value

    fun parse(raw: String): Parsed {
        val url = raw.trim()
        if (url.isEmpty()) return Parsed.Invalid
        val lower = url.lowercase()

        // Known-but-unsupported platforms first, so their links
        // get the honest "not yet" answer rather than "invalid".
        if ("bilibili.com" in lower || "b23.tv" in lower) {
            return Parsed.Unsupported(PLATFORM_BILIBILI)
        }
        if ("douyin.com" in lower || "iesdouyin.com" in lower ||
            "tiktok.com" in lower
        ) {
            return Parsed.Unsupported(PLATFORM_DOUYIN)
        }

        val isYoutube = "youtube.com" in lower || "youtu.be" in lower ||
            "youtube-nocookie.com" in lower
        if (!isYoutube) return Parsed.Invalid

        val id: String? = when {
            // youtu.be/<id>
            "youtu.be/" in lower ->
                idIn(url.substringAfter("youtu.be/"))
            // /shorts/<id>, /live/<id>, /embed/<id>, /v/<id>
            "/shorts/" in lower -> idIn(url.substringAfter("/shorts/"))
            "/live/" in lower -> idIn(url.substringAfter("/live/"))
            "/embed/" in lower -> idIn(url.substringAfter("/embed/"))
            "/v/" in lower -> idIn(url.substringAfter("/v/"))
            // watch?v=<id> (also music.youtube.com)
            "watch" in lower && "v=" in url ->
                idIn(url.substringAfter("v="))
            else -> null
        }
        return if (id != null) {
            Parsed.Supported(PLATFORM_YOUTUBE, id, url)
        } else {
            Parsed.Invalid
        }
    }

    /** One URL-looking token inside a larger blob of text. */
    private val URL_TOKEN =
        Regex("https?://[^\\s<>\"'）】」]+")

    /**
     * The result of scanning a whole blob of pasted/shared text
     * (§59.24 batch intake): every YouTube link found is collected
     * (deduped by video id, order preserved); known-but-unsupported
     * platform links and unrecognisable URL tokens are COUNTED so
     * the UI can report them in plain words — a blob is never
     * rejected wholesale because part of it did not parse.
     */
    data class BatchResult(
        val supported: List<Parsed.Supported>,
        val unsupportedCount: Int,
        val unrecognizedCount: Int
    )

    fun extractBatch(text: String): BatchResult {
        val tokens = URL_TOKEN.findAll(text).map { it.value }.toList()
        // A bare single link without scheme still deserves a try.
        val candidates = if (tokens.isEmpty() && text.isNotBlank()) {
            listOf(text.trim())
        } else {
            tokens
        }
        val supported = mutableListOf<Parsed.Supported>()
        val seen = mutableSetOf<String>()
        var unsupported = 0
        var unrecognized = 0
        for (candidate in candidates) {
            when (val parsed = parse(candidate)) {
                is Parsed.Supported -> {
                    if (seen.add(parsed.videoId)) supported += parsed
                }
                is Parsed.Unsupported -> unsupported++
                Parsed.Invalid -> unrecognized++
            }
        }
        return BatchResult(supported, unsupported, unrecognized)
    }

    /** The canonical watch URL stored/shown for a YouTube id. */
    fun canonicalUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=$videoId"

    /** Deterministic cover image for a YouTube id (YouTube's own CDN). */
    fun thumbUrl(videoId: String): String =
        "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    /** oEmbed endpoint (keyless) for title + cover lookup. */
    fun oEmbedUrl(sourceUrl: String): String =
        "https://www.youtube.com/oembed?url=" +
            java.net.URLEncoder.encode(sourceUrl, "UTF-8") +
            "&format=json"

    /**
     * The embed page URL the controlled WebView iframe points at.
     * Privacy-enhanced mode (§65 F2): the youtube-nocookie host,
     * so the embed does not plant YouTube tracking cookies for
     * merely being displayed; the player itself also runs with
     * cookies disabled (see VideosScreen).
     */
    fun embedUrl(videoId: String): String =
        "https://www.youtube-nocookie.com/embed/$videoId" +
            "?autoplay=1&playsinline=1&rel=0"

    /**
     * Headers the embed document is loaded with (§74.11).
     *
     * Since §73 F4 the embed URL is loaded directly with
     * WebView.loadUrl, and a bare loadUrl sends no Referer at
     * all — the old loadDataWithBaseURL wrapper carried its
     * baseUrl as the request's origin, the direct load carries
     * nothing. YouTube's tightened embed checks answer a
     * referer-less embed request with error 153 ("video player
     * configuration error"), rendering YouTube's own error page
     * where the player should be (owner's field report on
     * v2.3.16). The fix is to state a qualified origin
     * explicitly: the youtube.com origin shape YouTube itself
     * documents for embeds.
     */
    fun embedHeaders(): Map<String, String> =
        mapOf("Referer" to "https://www.youtube.com/")

    /**
     * DOM probe for the configuration-error page (§74.11):
     * evaluates to "true" when the loaded embed document is
     * showing YouTube's player error surface carrying error
     * 153. This exists so the app's own fallback copy can tell
     * the truth about the failure — a configuration error is
     * not a deleted video, and the standing hint must not say
     * it is.
     */
    fun embedErrorProbeJs(): String =
        "(function(){var e=document.querySelector('.ytp-error');" +
            "if(e===null)return 'false';" +
            "var t=document.body?document.body.innerText:'';" +
            "return (t.indexOf('153')>=0).toString()})()"

    /**
     * What the in-player error is, by YouTube's code (§127.9 ⑥).
     * BLOCKED is the owner-disabled-embedding family (101/150/152)
     * — retrying never helps, only "watch on YouTube" does. GONE
     * is a deleted or private video. 153 stays with the §74.11
     * probe and never reaches this classifier.
     */
    enum class PlayerErrorKind { BLOCKED, GONE, OTHER }

    fun playerErrorKind(code: String): PlayerErrorKind = when (code) {
        "101", "150", "152" -> PlayerErrorKind.BLOCKED
        "100" -> PlayerErrorKind.GONE
        else -> PlayerErrorKind.OTHER
    }

    /**
     * DOM probe for the in-player error surface (§127.9 ⑥):
     * evaluates to the three-digit error code (e.g. "152") when
     * YouTube's own error page is showing inside the player, or
     * "true" when the surface is there but no code parses, or
     * "false" when there is no error surface. Error 153 returns
     * "false" here on purpose — the §74.11 probe owns it, so the
     * two fallbacks never fight over the same page. The probe
     * only reads the error element's own text, never the whole
     * body, so stray numbers elsewhere on the page cannot fake
     * a code.
     */
    fun embedPlayerErrorProbeJs(): String =
        "(function(){var e=document.querySelector('.ytp-error');" +
            "if(e===null)return 'false';" +
            "var t=e.innerText||'';" +
            "var m=t.match(/\\b(\\d{3})\\b/);" +
            "if(m===null)return 'true';" +
            "if(m[1]==='153')return 'false';" +
            "return m[1]})()"

    /**
     * The single-page HTML wrapper for the embed (§59.24).
     * Retained for reference and its unit tests: since §73 F4
     * the player loads [embedUrl] directly instead — the
     * cross-origin wrapper plus a total cookie refusal could
     * stall the player's initialisation silently.
     */
    fun embedHtml(videoId: String): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<style>html,body{margin:0;padding:0;background:#000;height:100%}" +
            "iframe{position:absolute;inset:0;width:100%;height:100%;border:0}</style>" +
            "</head><body>" +
            "<iframe src=\"" + embedUrl(videoId) + "\" " +
            "allow=\"autoplay; encrypted-media; picture-in-picture\" " +
            "allowfullscreen></iframe>" +
            "</body></html>"
}

/**
 * Connectivity-probe classification for the video page gate
 * (§59.24). The probe itself is a real request — never an IP
 * guess. Three outcomes, three different pages/copies:
 * REACHABLE goes to the feed; UNREACHABLE (device online, the
 * request itself failed/timed out) lands on the "cannot reach
 * YouTube" page; ERROR (the device has no usable network at all,
 * or the probe machinery itself failed) lands on the separate
 * "network seems down" page with its own copy and retry.
 */
object YoutubeProbeLogic {

    enum class Verdict { REACHABLE, UNREACHABLE, ERROR }

    /** What one probe attempt observed, in transport terms. */
    enum class Outcome {
        /** An HTTP response arrived; its code is judged separately. */
        HTTP_ANSWER,

        /** Timed out / DNS failed / connection refused or reset. */
        TRANSPORT_FAILURE,

        /** Something else entirely (should not happen). */
        UNEXPECTED
    }

    /**
     * §67 F5: only YouTube's own 204 counts as reachable. The
     * probe target is generate_204, which answers 204 and nothing
     * else when YouTube itself answers; a 200/403 page means a
     * filtering middlebox answered instead — that is precisely
     * the "cannot reach YouTube" case and must land on the
     * explanation page, not inside a feed that will never load.
     */
    fun classify(
        hasUsableNetwork: Boolean,
        outcome: Outcome,
        httpCode: Int = -1
    ): Verdict = when {
        !hasUsableNetwork -> Verdict.ERROR
        outcome == Outcome.HTTP_ANSWER && httpCode == 204 -> Verdict.REACHABLE
        outcome == Outcome.HTTP_ANSWER -> Verdict.UNREACHABLE
        outcome == Outcome.TRANSPORT_FAILURE -> Verdict.UNREACHABLE
        else -> Verdict.ERROR
    }
}

/**
 * Session cache for the probe verdict (§69 F1). The gate used to
 * live only in the video page's composition, so every trip into
 * the page — and every return from the subscriptions page —
 * paid a full probe (seconds of spinner) before anything moved.
 *
 * The cache is deliberately one-sided:
 * - Only REACHABLE is ever stored, and only for
 *   [REACHABLE_TTL_MS]. A stale "reachable" must never wave the
 *   user into a dead feed, so the window is short and expiry
 *   always re-probes.
 * - UNREACHABLE / ERROR are NEVER stored: the moment the
 *   network recovers, a retry must really re-probe — a cached
 *   "cannot reach" would keep the user locked out of a working
 *   feed.
 *
 * Process-scoped on purpose: a cold start always probes.
 */
object VideoGateCache {

    const val REACHABLE_TTL_MS = 120_000L

    @Volatile
    private var reachableAtMs: Long = 0L

    /** Records a fresh REACHABLE verdict. Other verdicts clear nothing and store nothing. */
    fun stamp(verdict: YoutubeProbeLogic.Verdict, nowMs: Long) {
        if (verdict == YoutubeProbeLogic.Verdict.REACHABLE) {
            reachableAtMs = nowMs
        }
    }

    /** True only while a stamped REACHABLE verdict is still inside its window. */
    fun freshReachable(nowMs: Long): Boolean {
        val stamped = reachableAtMs
        return stamped > 0L && nowMs - stamped in 0 until REACHABLE_TTL_MS
    }

    /** Test/maintenance hook: forget any stamped verdict. */
    fun clear() {
        reachableAtMs = 0L
    }
}
