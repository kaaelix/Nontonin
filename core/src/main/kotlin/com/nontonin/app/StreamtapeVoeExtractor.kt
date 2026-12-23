package com.nontonin.app

import org.json.JSONObject
import java.util.Base64

/**
 * Pure-HTTP extractor for Streamtape (direct MP4) and VOE (1080p HLS/MP4),
 * running client-side so playback URLs stay bound to the viewer's own IP (0% WebView).
 */
object StreamtapeVoeExtractor {
    private const val TAG = "StreamtapeVoe"

    private val STREAMTAPE_RE = Regex(
        """^https?://(?:www\.)?(?:streamtape|strtape|shavetape|tapepops|stapewithadblock)\.[a-z]+/(?:e|v)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val VOE_RE = Regex(
        """^https?://(?:www\.)?(?:voe\.sx|voe-unblock\.[a-z]+|launchreliant\.[a-z]+|nathanfromsubject\.[a-z]+)/e/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )

    private val ST_LINK_RE = Regex(
        """getElementById\(['"](?:robotlink|botlink)['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(\s*['"]([^'"]+)['"]\s*\)((?:\.substring\(\d+\))+)""",
        RegexOption.IGNORE_CASE
    )
    private val SUB_NUM_RE = Regex("""\.substring\((\d+)\)""", RegexOption.IGNORE_CASE)

    private val VOE_REDIRECT_RE = Regex(
        """window\.location\.href\s*=\s*['"](https?://[^'"]+)['"]""",
        RegexOption.IGNORE_CASE
    )
    private val VOE_JSON_RE = Regex(
        """<script[^>]*type=["']application/json["'][^>]*>\s*\[\s*"([^"]+)"\s*\]\s*</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val VOE_TOKENS = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

    fun canExtract(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val s = rawUrl.trim()
        return STREAMTAPE_RE.containsMatchIn(s) || VOE_RE.containsMatchIn(s)
    }

    internal fun parseStreamtapeHtml(html: String): String? {
        if (html.isBlank()) return null
        val m = ST_LINK_RE.find(html) ?: return null
        val prefix = m.groupValues[1]
        val body = m.groupValues[2]
        val skip = SUB_NUM_RE.findAll(m.groupValues[3])
            .sumOf { it.groupValues[1].toIntOrNull() ?: 0 }
        if (skip < 0 || skip >= body.length) return null
        val base = (if (prefix.startsWith("//")) "https:" else "") + prefix + body.substring(skip)
        if (!base.startsWith("http", ignoreCase = true)) return null
        return if (base.contains("stream=1")) base else "$base&stream=1"
    }

    internal fun decodeVoePayload(encoded: String): String? {
        return try {
            // 1. ROT13
            val rot = buildString(encoded.length) {
                for (c in encoded) {
                    append(
                        when {
                            c in 'A'..'Z' -> ('A'.code + (c.code - 'A'.code + 13) % 26).toChar()
                            c in 'a'..'z' -> ('a'.code + (c.code - 'a'.code + 13) % 26).toChar()
                            else -> c
                        }
                    )
                }
            }
            // 2. Strip obfuscation marker tokens
            var stripped = rot
            for (tok in VOE_TOKENS) {
                stripped = stripped.replace(tok, "")
            }
            // 3. Base64 decode #1
            val b1 = String(Base64.getMimeDecoder().decode(padBase64(stripped)), Charsets.UTF_8)
            // 4. Shift char codes -3
            val shifted = buildString(b1.length) {
                for (c in b1) append((c.code - 3).toChar())
            }
            // 5. Reverse
            val rev = shifted.reversed()
            // 6. Base64 decode #2 -> JSON
            String(Base64.getMimeDecoder().decode(padBase64(rev)), Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    private fun padBase64(s: String): String {
        val clean = s.replace("\\s".toRegex(), "")
        val rem = clean.length % 4
        return if (rem == 0) clean else clean + "=".repeat(4 - rem)
    }

    internal fun parseVoeStreamFromHtml(html: String): Pair<String, String>? {
        return parseVoeStreamsFromHtml(html).firstOrNull()?.let { it.second to it.third }
    }

    internal fun parseVoeStreamsFromHtml(html: String): List<Triple<String, String, String>> {
        val raw = VOE_JSON_RE.find(html)?.groupValues?.get(1) ?: return emptyList()
        val decoded = decodeVoePayload(raw) ?: return emptyList()
        return try {
            val obj = JSONObject(decoded)
            val out = ArrayList<Triple<String, String, String>>()
            val hls = obj.optString("source").trim().takeIf { it.startsWith("http") }
            val mp4 = obj.optString("direct_access_url").trim().takeIf { it.startsWith("http") }
            if (hls != null) {
                val mime = if (hls.contains(".mp4", true)) "video/mp4" else "application/x-mpegurl"
                out.add(Triple(if (mime == "video/mp4") "MP4" else "HLS", hls, mime))
            }
            if (mp4 != null && mp4 != hls) {
                out.add(Triple("MP4", mp4, "video/mp4"))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun followSingleRedirect(url: String, ref: String): String? {
        var conn: java.net.HttpURLConnection? = null
        return try {
            conn = NontoninPlatform.connectionOpener(url).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = 7_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", Lk21Client.currentUserAgent())
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Range", "bytes=0-0")
                if (ref.isNotBlank()) setRequestProperty("Referer", ref)
            }
            val code = conn.responseCode
            val loc = conn.getHeaderField("Location")?.trim()
            if (code in 300..399 && !loc.isNullOrBlank()) {
                val resolved = if (loc.startsWith("http", ignoreCase = true)) loc else Lk21Client.resolveUrl(url, loc)
                val host = try { java.net.URI(resolved).host.orEmpty() } catch (_: Throwable) { "" }
                NontoninPlatform.logD(TAG, "Streamtape $code -> host='$host'")
                resolved
            } else {
                NontoninPlatform.logW(TAG, "Streamtape get_video HTTP $code (no redirect)")
                null
            }
        } catch (t: Throwable) {
            NontoninPlatform.logW(TAG, "Streamtape redirect error: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    fun resolve(
        rawUrl: String,
        referer: String = "",
        redirectFollower: (url: String, ref: String) -> String? = { u, r ->
            followSingleRedirect(u, r)
        },
        fetcher: (url: String, ref: String) -> Pair<String, String>? = { u, r ->
            Lk21Client.httpGet(u, referer = r)
        }
    ): Lk21Client.DirectStream? {
        val s = rawUrl.trim()
        if (STREAMTAPE_RE.containsMatchIn(s)) {
            val (html, finalUrl) = fetcher(s, referer.ifBlank { "https://streamtape.com/" }) ?: return null
            val getVideoUrl = parseStreamtapeHtml(html) ?: run {
                NontoninPlatform.logW(TAG, "Streamtape robotlink not found")
                return null
            }
            val origin = try {
                val u = java.net.URI(finalUrl)
                "${u.scheme}://${u.host}/"
            } catch (_: Throwable) { "https://streamtape.com/" }
            // Follow get_video 302 once inside the same Cronet/client session so ExoPlayer hits the final tapecontent CDN directly
            val directCdnUrl = redirectFollower(getVideoUrl, origin) ?: getVideoUrl
            val cdnHost = try { java.net.URI(directCdnUrl).host.orEmpty() } catch (_: Throwable) { "" }
            NontoninPlatform.logD(TAG, "Resolved Streamtape -> MP4 host='$cdnHost'")
            return Lk21Client.DirectStream(
                url = directCdnUrl,
                mimeType = "video/mp4",
                referer = origin,
                sourceLabel = "MP4 (Streamtape)",
                userAgent = Lk21Client.currentUserAgent()
            )
        }

        if (VOE_RE.containsMatchIn(s)) {
            var (html, finalUrl) = fetcher(s, referer.ifBlank { "https://voe.sx/" }) ?: return null
            // Follow 1-hop JS redirect (voe.sx -> rotating mirror domain)
            val redir = VOE_REDIRECT_RE.find(html)?.groupValues?.get(1)
            if (redir != null && redir.startsWith("http")) {
                val hop = fetcher(redir, finalUrl) ?: return null
                html = hop.first
                finalUrl = hop.second
            }
            val streams = parseVoeStreamsFromHtml(html)
            if (streams.isEmpty()) {
                NontoninPlatform.logW(TAG, "VOE stream JSON decode failed")
                return null
            }
            val (pLabel, streamUrl, mime) = streams.first()
            val refOrigin = try {
                val u = java.net.URI(finalUrl)
                "${u.scheme}://${u.host}/"
            } catch (_: Throwable) { "https://voe.sx/" }
            val label = if (mime == "video/mp4") "MP4 (VOE)" else "HLS (VOE)"
            val variants = if (streams.size > 1) {
                streams.map { (vl, vu, _) -> Lk21Client.StreamVariant(vl, vu) }
            } else emptyList()
            NontoninPlatform.logD(TAG, "Resolved VOE -> $label (${streams.size} variant(s))")
            return Lk21Client.DirectStream(
                url = streamUrl,
                mimeType = mime,
                referer = refOrigin,
                sourceLabel = label,
                userAgent = Lk21Client.currentUserAgent(),
                variants = variants
            )
        }
        return null
    }
}
