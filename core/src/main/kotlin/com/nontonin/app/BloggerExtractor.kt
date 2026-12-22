package com.nontonin.app

/**
 * Pure-HTTP Blogger (`blogger.com/video.g?token=...`) progressive MP4 extractor.
 * Extracts direct `googlevideo.com/videoplayback` MP4 streams (`itag` 37/22/59/78/18)
 * while skipping `itag=13` (3gpp) and `serverAbrStreamingUrl` (SABR/UMP).
 * Runs identically on Android TV, Android Mobile, and Desktop JVM with 0% WebView.
 */
object BloggerExtractor {
    private const val TAG = "BloggerExtractor"

    private val BLOGGER_URL_RE = Regex(
        """^https?://(?:www\.)?(?:blogger\.com/video\.g|blogspot\.com/[^"'?\s]*/video\.g)""",
        RegexOption.IGNORE_CASE
    )
    private val GV_URL_RE = Regex(
        """https://[A-Za-z0-9.-]*googlevideo\.com/videoplayback\?[A-Za-z0-9_%=&.,;:/+\-~]+""",
        RegexOption.IGNORE_CASE
    )
    private val ITAG_RE = Regex("""[?&]itag=(\d+)(?:&|$)""", RegexOption.IGNORE_CASE)
    private val MIME_RE = Regex("""[?&]mime=([^&]+)""", RegexOption.IGNORE_CASE)

    private val MP4_ITAG_LABELS = mapOf(
        37 to "1080p",
        22 to "720p",
        59 to "480p",
        78 to "480p",
        18 to "360p"
    )

    private val MP4_ITAG_HEIGHT = mapOf(
        37 to 1080,
        22 to 720,
        59 to 480,
        78 to 480,
        18 to 360
    )

    fun isBloggerUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return BLOGGER_URL_RE.containsMatchIn(rawUrl.trim())
    }

    internal fun unescapeHtmlAndJson(raw: String): String {
        var s = raw
        // Blogger often double-escapes JSON inside HTML attributes (\&quot;, \\u003d, \\u0026).
        repeat(2) {
            s = s
                .replace("&quot;", "\"")
                .replace("&amp;", "&")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                // Double-escaped sequences MUST run before single-escaped sequences so `\\u0026` doesn't become `\&`.
                .replace("\\\\u0026", "&")
                .replace("\\\\u003d", "=")
                .replace("\\\\u003D", "=")
                .replace("\\\\u002f", "/")
                .replace("\\\\u002F", "/")
                .replace("\\\\u0025", "%")
                .replace("\\u0026", "&")
                .replace("\\u003d", "=")
                .replace("\\u003D", "=")
                .replace("\\u002f", "/")
                .replace("\\u002F", "/")
                .replace("\\u0025", "%")
                .replace("\\/", "/")
        }
        return s
    }

    fun parseStreamsFromHtml(html: String): List<Lk21Client.StreamVariant> {
        if (html.isBlank()) return emptyList()
        val unescaped = unescapeHtmlAndJson(html)
        val byItag = LinkedHashMap<Int, Pair<String, String>>() // itag -> (label, url)

        for (m in GV_URL_RE.findAll(unescaped)) {
            val candidate = m.value.trimEnd('\\', '"', '\'', ',', ']', '}')
            val low = candidate.lowercase()
            if (low.contains("mime=audio") || low.contains("video/3gpp") || low.contains("video%2f3gpp")) continue
            if (low.contains("sabr=") || low.contains("ump=1") || low.contains("source=yt_sabr")) continue

            val itag = ITAG_RE.find(candidate)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val label = MP4_ITAG_LABELS[itag] ?: continue
            // If mime is explicitly specified, require video/mp4
            val mimeVal = MIME_RE.find(candidate)?.groupValues?.get(1)?.lowercase()
            if (mimeVal != null && !mimeVal.contains("mp4")) continue

            if (!byItag.containsKey(itag)) {
                val cleaned = MirrorSupport.cleanSniffedStreamUrl(candidate)
                byItag[itag] = label to cleaned
            }
        }

        return byItag.entries
            .sortedByDescending { MP4_ITAG_HEIGHT[it.key] ?: 0 }
            .map { Lk21Client.StreamVariant(label = it.value.first, url = it.value.second) }
    }

    fun resolve(
        rawUrl: String,
        referer: String = "",
        fetcher: (url: String, ref: String) -> Pair<String, String>? = { u, r ->
            Lk21Client.httpGet(u, referer = r)
        }
    ): Lk21Client.DirectStream? {
        if (!isBloggerUrl(rawUrl)) return null
        val effRef = referer.ifBlank { "https://www.blogger.com/" }
        val (html, _) = fetcher(rawUrl.trim(), effRef) ?: run {
            NontoninPlatform.logW(TAG, "Failed to fetch Blogger embed HTML")
            return null
        }
        val variants = parseStreamsFromHtml(html)
        if (variants.isEmpty()) {
            NontoninPlatform.logW(TAG, "No progressive MP4 streams found in Blogger HTML (len=${html.length})")
            return null
        }
        val best = variants.first()
        NontoninPlatform.logD(TAG, "Resolved Blogger -> ${variants.joinToString { it.label }} (picked ${best.label})")
        return Lk21Client.DirectStream(
            url = best.url,
            mimeType = "video/mp4",
            referer = "https://www.blogger.com/",
            sourceLabel = "MP4 (Blogger ${best.label})",
            variants = variants,
            userAgent = Lk21Client.currentUserAgent()
        )
    }
}
