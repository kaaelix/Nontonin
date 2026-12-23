package com.nontonin.app

import org.json.JSONObject
import java.net.URI

/**
 * Pure-HTTP extractor for VidHide / EarnVids embeds that wrap their HLS stream URLs
 * in standard Dean Edwards `eval(function(p,a,c,k,e,d)...)` packed JavaScript (0% WebView).
 * Runs client-side so signed CDN URLs stay bound to the viewer's own IP.
 */
object PackedJsExtractor {
    private const val TAG = "PackedJsExtractor"

    private val HOST_RE = Regex(
        """^https?://(?:www\.)?(?:morencius|peytonepre|vidhide(?:plus|pre|pro|hub|vip)?|callistanise|earnvids|movearnpre|dingtezuni|minochinos|filelions|hgplaycdn|hglamioz|niramirus|playnixes|audinifer|vibuxer|hgcloud|hglink|dhcplay|cybervynx|gradehgplus|strwish|hlswish|streamwish|playerwish|hailindihg|jodwish|iplayerhls|ghbrisk|swhoi)\.[a-z]+/(?:e|v|embed)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )

    // Domains that serve only the `/main.js?v=1.1.9` random domain rotator shell pointing to hgplaycdn.com
    private val HG_ROTATOR_RE = Regex(
        """^https?://(?:www\.)?(?:hgcloud|hglink|dhcplay|cybervynx|gradehgplus|strwish|hlswish|streamwish|playerwish|hailindihg|jodwish|iplayerhls|ghbrisk|swhoi)\.[a-z]+/(?:e|v|embed)/([A-Za-z0-9_-]+)""",
        RegexOption.IGNORE_CASE
    )

    private val HG_MIRROR_DOMAINS = listOf("hgplaycdn.com", "audinifer.com", "hglamioz.com", "niramirus.com", "playnixes.com", "vibuxer.com")

    private val PACKED_RE = Regex(
        """eval\(function\(p,a,c,k,e,(?:d|r)\)\{.*?\}\('((?:\\'|[^'])*)',\s*(\d+),\s*(\d+),\s*'((?:\\'|[^'])*)'\.split\('\|'\)""",
        setOf(RegexOption.DOT_MATCHES_ALL)
    )

    private val WORD_RE = Regex("""\b\w+\b""")
    private val LINKS_OBJ_RE = Regex("""links\s*=\s*(\{[^}]+\})""")
    private val MEDIA_URL_RE = Regex("""["'](https?://[^"']+\.(?:m3u8|mp4)[^"']*)["']""", RegexOption.IGNORE_CASE)
    private const val BASE62 = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    fun canExtract(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        return HOST_RE.containsMatchIn(rawUrl.trim())
    }

    private fun toBase(num: Int, radix: Int): String {
        if (radix < 2 || radix > BASE62.length) return num.toString()
        if (num == 0) return "0"
        var n = num
        val sb = StringBuilder()
        while (n > 0) {
            sb.append(BASE62[n % radix])
            n /= radix
        }
        return sb.reverse().toString()
    }

    internal fun unpackDeanEdwards(html: String): String? {
        val m = PACKED_RE.find(html) ?: return null
        val payload = m.groupValues[1]
            .replace("\\'", "'")
            .replace("\\\\", "\\")
        val radix = m.groupValues[2].toIntOrNull()?.coerceIn(2, 62) ?: return null
        val count = m.groupValues[3].toIntOrNull()?.coerceIn(0, 10_000) ?: return null
        val dictTokens = m.groupValues[4].split('|')
        val table = HashMap<String, String>(count)
        for (i in count - 1 downTo 0) {
            val token = dictTokens.getOrNull(i).orEmpty()
            if (token.isNotEmpty()) {
                table[toBase(i, radix)] = token
            }
        }
        return WORD_RE.replace(payload) { mr -> table[mr.value] ?: mr.value }
    }

    internal fun extractMediaUrls(unpackedJs: String, pageUrl: String): List<Pair<String, String>> {
        val origin = try {
            val u = URI(pageUrl)
            "${u.scheme}://${u.host}"
        } catch (_: Throwable) {
            ""
        }
        val found = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()

        fun addUrl(label: String, raw: String) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return
            val abs = when {
                trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
                trimmed.startsWith("/") && origin.isNotEmpty() -> origin + trimmed
                else -> return
            }
            if (seen.add(abs)) found.add(label to abs)
        }

        // Prefer structured `links={...}` object (hls2 = direct CDN m3u8, hls4 = same-origin /stream m3u8, hls3 = backup txt HLS)
        val linksJson = LINKS_OBJ_RE.find(unpackedJs)?.groupValues?.get(1)
        if (linksJson != null) {
            try {
                val obj = JSONObject(linksJson)
                // Prefer hls4 (same-origin proxy) then hls2 (direct CDN master.m3u8).
                // Skip hls3 (disguised master.txt) because its segments routinely return HTTP 404.
                val order = listOf("hls4" to "HLS", "hls2" to "HLS CDN", "hls" to "HLS")
                for ((key, label) in order) {
                    val v = obj.optString(key).trim()
                    if (v.isNotEmpty()) addUrl(label, v)
                }
            } catch (_: Throwable) {}
        }

        if (found.isEmpty()) {
            for (mr in MEDIA_URL_RE.findAll(unpackedJs)) {
                val u = mr.groupValues[1]
                val lbl = if (u.contains(".mp4", true)) "MP4" else "HLS"
                addUrl(lbl, u)
            }
        }
        return found
    }

    fun resolve(
        rawUrl: String,
        referer: String = "",
        fetcher: (url: String, ref: String) -> Pair<String, String>? = { u, r ->
            Lk21Client.httpGet(u, referer = r)
        }
    ): Lk21Client.DirectStream? {
        val url = rawUrl.trim()
        if (!canExtract(url)) return null

        val rotMatch = HG_ROTATOR_RE.find(url)
        val candidates = if (rotMatch != null) {
            val id = rotMatch.groupValues[1]
            HG_MIRROR_DOMAINS.map { dom -> "https://$dom/e/$id" }
        } else {
            listOf(url)
        }

        var html = ""
        var effPage = url
        var ref = referer
        for (target in candidates) {
            val tRef = if (rotMatch != null) {
                try {
                    val u = URI(target)
                    "${u.scheme}://${u.host}/"
                } catch (_: Throwable) {
                    referer
                }
            } else {
                referer.ifBlank {
                    try {
                        val u = URI(target)
                        "${u.scheme}://${u.host}/"
                    } catch (_: Throwable) {
                        ""
                    }
                }
            }
            val resp = fetcher(target, tRef) ?: continue
            val candidateHtml = resp.first
            if (unpackDeanEdwards(candidateHtml) != null) {
                html = candidateHtml
                effPage = resp.second.ifBlank { target }
                ref = tRef
                break
            }
            // If hgplaycdn explicitly reports deleted, no need to retry mirror clones
            val low = candidateHtml.lowercase()
            if (low.contains("file was deleted") || low.contains("video not found") || low.contains("has been removed")) {
                NontoninPlatform.logW(TAG, "Stream deleted on mirror: $target")
                return null
            }
        }
        if (html.isEmpty()) {
            NontoninPlatform.logW(TAG, "No packed JS found for $url")
            return null
        }
        val unpacked = unpackDeanEdwards(html) ?: return null
        val urls = extractMediaUrls(unpacked, effPage)
        if (urls.isEmpty()) {
            NontoninPlatform.logW(TAG, "No media URLs extracted from packed JS for $url")
            return null
        }
        val outRef = try {
            val u = URI(effPage)
            "${u.scheme}://${u.host}/"
        } catch (_: Throwable) {
            ref
        }
        val (primaryLabel, primaryUrl) = urls.first()
        val mime = if (primaryUrl.contains(".mp4", true)) "video/mp4" else "application/x-mpegurl"
        val variants = if (urls.size > 1) urls.map { Lk21Client.StreamVariant(it.first, it.second) } else emptyList()
        NontoninPlatform.logD(TAG, "Resolved VidHide/PackedJS ($primaryLabel, ${urls.size} variant(s)) for $effPage")
        return Lk21Client.DirectStream(
            url = primaryUrl,
            mimeType = mime,
            referer = outRef,
            sourceLabel = "$primaryLabel (VidHide)",
            userAgent = Lk21Client.currentUserAgent(),
            variants = variants
        )
    }
}
