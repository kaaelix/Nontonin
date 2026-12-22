package com.nontonin.app

/**
 * Pure-HTTP extractor for common direct-MP4 anime & file mirrors (0% WebView):
 * - PixelDrain (`pixeldrain.com/u/<id>`)
 * - MP4Upload (`mp4upload.com/embed-<id>.html`)
 * - YourUpload (`yourupload.com/embed/<id>` / `/watch/<id>`, only when no CAPTCHA gate)
 */
object AnimeDirectExtractor {
    private const val TAG = "AnimeDirectExtractor"

    private val PIXELDRAIN_RE = Regex(
        """^https?://(?:www\.)?pixeldrain\.com/(?:u|api/file)/([A-Za-z0-9_-]{4,24})""",
        RegexOption.IGNORE_CASE
    )
    private val MP4UPLOAD_RE = Regex(
        """^https?://(?:www\.)?mp4upload\.com/(?:embed-)?([A-Za-z0-9]{6,20})(?:\.html)?""",
        RegexOption.IGNORE_CASE
    )
    private val YOURUPLOAD_RE = Regex(
        """^https?://(?:www\.)?yourupload\.com/(?:embed|watch)/([A-Za-z0-9_-]{4,24})""",
        RegexOption.IGNORE_CASE
    )

    private val MP4UPLOAD_SRC_RE = Regex(
        """src\s*:\s*["'](https?://[^"']+\.mp4[^"']*)["']""",
        RegexOption.IGNORE_CASE
    )
    private val YOURUPLOAD_OG_RE = Regex(
        """<meta\b[^>]*property=["']og:video["'][^>]*content=["'](https?://[^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val YOURUPLOAD_FILE_RE = Regex(
        """\bfile\s*:\s*["'](https?://[^"']+\.mp4[^"']*)["']""",
        RegexOption.IGNORE_CASE
    )

    fun canExtract(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val s = rawUrl.trim()
        return PIXELDRAIN_RE.containsMatchIn(s) ||
            MP4UPLOAD_RE.containsMatchIn(s) ||
            YOURUPLOAD_RE.containsMatchIn(s)
    }

    internal fun parseMp4UploadHtml(html: String): String? {
        if (html.isBlank()) return null
        val url = MP4UPLOAD_SRC_RE.find(html)?.groupValues?.get(1)?.trim() ?: return null
        return url.takeIf { it.startsWith("http", true) }
    }

    internal fun parseYourUploadHtml(html: String): String? {
        if (html.isBlank()) return null
        // Never attempt to bypass CAPTCHA gates
        if (html.contains("recaptcha/api.js", ignoreCase = true) && !html.contains("og:video", ignoreCase = true)) {
            return null
        }
        val url = YOURUPLOAD_OG_RE.find(html)?.groupValues?.get(1)?.trim()
            ?: YOURUPLOAD_FILE_RE.find(html)?.groupValues?.get(1)?.trim()
            ?: return null
        return url.takeIf { it.startsWith("http", true) }
    }

    fun resolve(
        rawUrl: String,
        referer: String = "",
        fetcher: (url: String, ref: String) -> Pair<String, String>? = { u, r ->
            Lk21Client.httpGet(u, referer = r)
        }
    ): Lk21Client.DirectStream? {
        val s = rawUrl.trim()
        PIXELDRAIN_RE.find(s)?.let { m ->
            val id = m.groupValues[1]
            val direct = "https://pixeldrain.com/api/file/$id"
            NontoninPlatform.logD(TAG, "Resolved PixelDrain $id -> direct MP4")
            return Lk21Client.DirectStream(
                url = direct,
                mimeType = "video/mp4",
                referer = "https://pixeldrain.com/",
                sourceLabel = "MP4 (PixelDrain)",
                userAgent = Lk21Client.currentUserAgent()
            )
        }

        MP4UPLOAD_RE.find(s)?.let { m ->
            val id = m.groupValues[1]
            val embedUrl = "https://www.mp4upload.com/embed-$id.html"
            val (html, _) = fetcher(embedUrl, referer.ifBlank { "https://www.mp4upload.com/" }) ?: return null
            val mp4 = parseMp4UploadHtml(html) ?: run {
                NontoninPlatform.logW(TAG, "MP4Upload src not found for $id")
                return null
            }
            NontoninPlatform.logD(TAG, "Resolved MP4Upload $id -> direct MP4")
            return Lk21Client.DirectStream(
                url = mp4,
                mimeType = "video/mp4",
                referer = "https://www.mp4upload.com/",
                sourceLabel = "MP4 (MP4Upload)",
                userAgent = Lk21Client.currentUserAgent()
            )
        }

        YOURUPLOAD_RE.find(s)?.let { m ->
            val id = m.groupValues[1]
            val embedUrl = "https://www.yourupload.com/embed/$id"
            val (html, _) = fetcher(embedUrl, referer.ifBlank { "https://www.yourupload.com/" }) ?: return null
            val mp4 = parseYourUploadHtml(html) ?: run {
                NontoninPlatform.logW(TAG, "YourUpload direct URL unavailable for $id")
                return null
            }
            NontoninPlatform.logD(TAG, "Resolved YourUpload $id -> direct MP4")
            return Lk21Client.DirectStream(
                url = mp4,
                mimeType = "video/mp4",
                referer = "https://www.yourupload.com/",
                sourceLabel = "MP4 (YourUpload)",
                userAgent = Lk21Client.currentUserAgent()
            )
        }

        return null
    }
}
