package com.nontonin.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-HTTP extractor for Hydrax / AbyssPlayer (abyssplayer.com / abyss.to / abysscdn.com / short.icu).
 *
 * Mirrors the player-v5 protocol (`abyssplayer.stream.js` & `abyssplayer.sw.js`) without WebView
 * or ServiceWorker:
 * 1. Fetches the embed HTML (or `/info/{slug}`) and parses `datas` / inline stream JSON.
 * 2. Decrypts `media` using AES-CTR with key/IV derived from `MD5("${user_id}:${slug}:${md5_id}")`.
 * 3. Extracts R2 direct/multi-part MP4 variants (and subtitles / legacy `/sora/` fallback) for
 *    direct ExoPlayer playback via [HydraxR2DataSource].
 */
object HydraxExtractor {

    private val SLUG_PATH_RE = Regex("""^https?://[^/]+/([a-zA-Z0-9_-]{7,17})(?:[?#].*)?/?$""")
    private val QUERY_V_RE = Regex("""[?&]v=([a-zA-Z0-9_-]{4,32})""")
    private val DATAS_RE = Regex("""(?:const|let|var)\s+datas\s*=\s*["']([A-Za-z0-9+/=]+)["']""")
    private val INLINE_CALL_RE = Regex("""(?:abyssplayer\.stream|SoTrym)\s*\(\s*(\{)""")
    private val TRACKER_DEFAULT_ORIGIN = "https://abyssplayer.com"

    data class R2SourceSpec(
        val label: String,
        val baseUrl: String,
        val totalSize: Long,
        val partSize: Long,
        val headers: Map<String, String>
    )

    data class ExtractedVariant(
        val label: String,
        val playbackUrl: String,
        val r2Spec: R2SourceSpec? = null
    )

    data class ExtractedStream(
        val defaultVariant: ExtractedVariant,
        val variants: List<ExtractedVariant>,
        val subtitles: List<Lk21Client.SubtitleTrack>,
        val referer: String
    )

    fun isHydraxUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (MirrorSupport.identify(url).key == "abyss") return true
        val low = url.lowercase()
        return low.contains("/hydrax/") || low.contains("host=hydrax")
    }

    fun extractSlug(url: String?): String? {
        if (url.isNullOrBlank()) return null
        QUERY_V_RE.find(url)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        SLUG_PATH_RE.find(url.trim())?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val seg = URI(url).path.trim('/').split('/').lastOrNull()?.trim().orEmpty()
            if (seg.isNotBlank() && !seg.contains('.') && seg != "embed" && seg != "watch") seg else null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(32)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            if (v < 16) sb.append('0')
            sb.append(Integer.toHexString(v))
        }
        return sb.toString()
    }

    internal fun aesCtrTransform(input: ByteArray, secret: String, mode: Int): ByteArray {
        val keyBytes = md5Hex(secret).toByteArray(Charsets.UTF_8)
        val ivBytes = keyBytes.copyOfRange(0, 16)
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(mode, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
        return cipher.doFinal(input)
    }

    internal fun decryptMediaString(
        encryptedMedia: String,
        userId: String,
        slug: String,
        md5Id: String
    ): String {
        val cipherBytes = encryptedMedia.toByteArray(Charsets.ISO_8859_1)
        val plainBytes = aesCtrTransform(cipherBytes, "$userId:$slug:$md5Id", Cipher.DECRYPT_MODE)
        return String(plainBytes, Charsets.UTF_8)
    }

    internal fun encryptSoraToken(path: String, sizeStr: String): String {
        val cipherBytes = aesCtrTransform(path.toByteArray(Charsets.UTF_8), sizeStr, Cipher.ENCRYPT_MODE)
        val b1 = Base64.getEncoder().withoutPadding().encodeToString(cipherBytes)
        return Base64.getEncoder().withoutPadding().encodeToString(b1.toByteArray(Charsets.ISO_8859_1))
    }

    /**
     * Decrypts the first 64 KB header block of an Abyss R2 MP4 file if encrypted
     * (verified via ISO-BMFF `ftypisom` / `ftypmp42` signature, matching `abyssplayer.sw.js`).
     */
    fun decryptR2HeaderIfEncrypted(rawHeader: ByteArray, keySeed: String): ByteArray {
        if (rawHeader.isEmpty() || keySeed.isBlank()) return rawHeader
        return try {
            val decrypted = aesCtrTransform(rawHeader, keySeed, Cipher.DECRYPT_MODE)
            val probeLen = minOf(decrypted.size, 1024)
            val probe = String(decrypted, 0, probeLen, Charsets.ISO_8859_1)
            if (probe.contains("ftypisom") || probe.contains("ftypmp42") || probe.contains("ftypiso")) {
                decrypted
            } else {
                rawHeader
            }
        } catch (_: Throwable) {
            rawHeader
        }
    }

    internal fun decodeDatasBase64(b64: String): JSONObject? {
        return try {
            val raw = Base64.getDecoder().decode(b64.trim())
            // Browser `atob(datas)` yields Latin-1 chars so byte values in encrypted `media` stay 0..255.
            val latin1Json = String(raw, Charsets.ISO_8859_1)
            JSONObject(latin1Json)
        } catch (_: Throwable) {
            null
        }
    }

    internal fun parsePayloadFromHtml(html: String): JSONObject? {
        DATAS_RE.find(html)?.groupValues?.get(1)?.let { b64 ->
            decodeDatasBase64(b64)?.let { return it }
        }
        val callMatch = INLINE_CALL_RE.find(html)
        if (callMatch != null) {
            val startIdx = callMatch.range.last
            extractBalancedJsonObject(html, startIdx)?.let { jsonText ->
                try {
                    val obj = JSONObject(jsonText)
                    if (obj.has("media")) return obj
                } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun extractBalancedJsonObject(text: String, openBraceIdx: Int): String? {
        if (openBraceIdx !in text.indices || text[openBraceIdx] != '{') return null
        var depth = 0
        var inString = false
        var quoteChar = '"'
        var escaped = false
        for (i in openBraceIdx until text.length) {
            val c = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inString) {
                if (c == '\\') {
                    escaped = true
                } else if (c == quoteChar) {
                    inString = false
                }
                continue
            }
            when (c) {
                '"', '\'' -> {
                    inString = true
                    quoteChar = c
                }
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(openBraceIdx, i + 1)
                }
            }
        }
        return null
    }

    internal fun parseStreamFromPayload(
        payload: JSONObject,
        embedOrigin: String,
        fallbackSlug: String? = null
    ): ExtractedStream? {
        val slug = payload.optString("slug").trim().ifBlank { fallbackSlug.orEmpty() }
        val md5Id = payload.opt("md5_id")?.toString()?.takeIf { it != "null" }.orEmpty()
        val userId = payload.opt("user_id")?.toString()?.takeIf { it != "null" }.orEmpty()
        if (slug.isBlank()) return null

        val rawMedia = payload.opt("media") ?: return null
        val mediaObj: JSONObject = when (rawMedia) {
            is JSONObject -> rawMedia
            is String -> {
                if (userId.isBlank() || md5Id.isBlank()) return null
                try {
                    JSONObject(decryptMediaString(rawMedia, userId, slug, md5Id))
                } catch (_: Throwable) {
                    return null
                }
            }
            else -> return null
        }

        val originClean = embedOrigin.trimEnd('/').ifBlank { TRACKER_DEFAULT_ORIGIN }
        val cdnHeaders = linkedMapOf(
            "Referer" to "$originClean/",
            "Origin" to originClean
        )

        val variants = buildVariants(mediaObj, md5Id, slug, originClean, cdnHeaders)
        if (variants.isEmpty()) return null

        val defaultVariant = pickPreferredVariant(variants)
        val subtitles = parseSubtitles(payload.optJSONObject("config"), md5Id)
        return ExtractedStream(
            defaultVariant = defaultVariant,
            variants = variants,
            subtitles = subtitles,
            referer = "$originClean/"
        )
    }

    private fun buildVariants(
        mediaObj: JSONObject,
        md5Id: String,
        slug: String,
        embedOrigin: String,
        cdnHeaders: Map<String, String>
    ): List<ExtractedVariant> {
        val mp4 = mediaObj.optJSONObject("mp4") ?: return emptyList()
        val domains = mutableListOf<String>()
        mp4.optJSONArray("domains")?.let { arr ->
            for (i in 0 until arr.length()) {
                val d = arr.optString(i).trim()
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .trimEnd('/')
                if (d.isNotEmpty()) domains.add(d)
            }
        }

        val rawSources = mutableListOf<JSONObject>()
        when (val s = mp4.opt("sources")) {
            is JSONArray -> {
                for (i in 0 until s.length()) {
                    s.optJSONObject(i)?.let { rawSources.add(it) }
                }
            }
            is JSONObject -> {
                if (s.has("url") || s.has("size") || s.has("res_id") || s.has("file")) {
                    rawSources.add(s)
                } else {
                    val keys = s.keys()
                    while (keys.hasNext()) {
                        s.optJSONObject(keys.next())?.let { rawSources.add(it) }
                    }
                }
            }
        }
        if (rawSources.isEmpty()) return emptyList()

        // Prefer non-AV1 codecs (H.264) for universal Android TV ExoPlayer compatibility.
        val nonAv1 = rawSources.filter { !it.optString("codec").equals("av1", ignoreCase = true) }
        val pool = nonAv1.ifEmpty { rawSources }

        val grouped = LinkedHashMap<String, MutableList<JSONObject>>()
        for (src in pool) {
            val label = src.optString("label").trim()
            if (label.isEmpty()) continue
            grouped.getOrPut(label) { mutableListOf() }.add(src)
        }
        val hasNonOrigin = grouped.keys.any { !it.equals("origin", ignoreCase = true) }

        val selected = mutableListOf<JSONObject>()
        for ((label, list) in grouped) {
            if (hasNonOrigin && label.equals("origin", ignoreCase = true)) continue
            val best = list.maxByOrNull { s ->
                val hasPathUrl = s.optString("path").isNotBlank() && s.optString("url").isNotBlank()
                val hasStatus = s.optBoolean("status", false) || s.optInt("status", 0) == 1
                when {
                    hasPathUrl -> 2
                    hasStatus -> 1
                    else -> 0
                }
            }
            if (best != null) selected.add(best)
        }

        val variants = mutableListOf<ExtractedVariant>()
        for ((idx, src) in selected.withIndex()) {
            val label = src.optString("label").trim()
            val urlBase = src.optString("url").trim().trimEnd('/')
            val path = src.optString("path").trim().trimStart('/')
            val size = src.optLong("size", 0L)
            val partSize = src.optLong("partSize", 0L)
            val fileUrl = src.optString("file").trim()

            if (urlBase.isNotBlank() && path.isNotBlank() && size > 0L) {
                val r2BaseUrl = "$urlBase/$path"
                val key = "hydrax-r2://${slug}/${label.lowercase()}/$idx"
                variants.add(
                    ExtractedVariant(
                        label = label,
                        playbackUrl = key,
                        r2Spec = R2SourceSpec(
                            label = label,
                            baseUrl = r2BaseUrl,
                            totalSize = size,
                            partSize = partSize,
                            headers = cdnHeaders
                        )
                    )
                )
            } else if (fileUrl.isNotBlank()) {
                val norm = if (fileUrl.startsWith("//")) "https:$fileUrl" else fileUrl
                variants.add(ExtractedVariant(label = label, playbackUrl = norm))
            } else if (size > 0L && domains.isNotEmpty() && md5Id.isNotBlank()) {
                val sub = src.optString("sub").trim()
                val resId = src.opt("res_id")?.toString()?.takeIf { it != "null" }.orEmpty()
                if (resId.isNotBlank()) {
                    val domain = domains.firstOrNull { sub.isNotEmpty() && it.contains(sub, ignoreCase = true) }
                        ?: domains.first()
                    val token = encryptSoraToken("/mp4/$md5Id/$resId/$size?v=$slug", size.toString())
                    variants.add(
                        ExtractedVariant(
                            label = label,
                            playbackUrl = "https://$domain/sora/$size/$token"
                        )
                    )
                }
            }
        }

        // Prioritize direct R2 sources first, sorted by resolution ascending.
        return variants.sortedWith(
            compareBy<ExtractedVariant> { if (it.r2Spec != null) 0 else 1 }
                .thenBy { resolutionValue(it.label) }
        )
    }

    private fun pickPreferredVariant(variants: List<ExtractedVariant>): ExtractedVariant {
        val r2Variants = variants.filter { it.r2Spec != null }
        val pool = r2Variants.ifEmpty { variants }
        val upTo1080 = pool.filter { resolutionValue(it.label) in 1..1080 }
        return if (upTo1080.isNotEmpty()) {
            upTo1080.maxByOrNull { resolutionValue(it.label) } ?: pool.last()
        } else {
            pool.first()
        }
    }

    private fun resolutionValue(label: String): Int {
        val digits = label.filter { it.isDigit() }
        return digits.toIntOrNull() ?: 0
    }

    private fun parseSubtitles(config: JSONObject?, md5Id: String): List<Lk21Client.SubtitleTrack> {
        if (config == null || md5Id.isBlank()) return emptyList()
        val subs = config.optJSONArray("subtitles") ?: return emptyList()
        val out = mutableListOf<Lk21Client.SubtitleTrack>()
        for (i in 0 until subs.length()) {
            val item = subs.optJSONObject(i) ?: continue
            val subSlug = item.optString("slug").trim()
            val type = item.optString("type").trim().ifBlank { "vtt" }
            if (subSlug.isEmpty()) continue
            val rawLang = item.optString("lang").trim().ifBlank { "Subtitle ${i + 1}" }
            val label = try {
                URLDecoder.decode(rawLang, "UTF-8")
            } catch (_: Throwable) {
                rawLang
            }
            val mime = when (type.lowercase()) {
                "srt" -> "application/x-subrip"
                "ass", "ssa" -> "text/x-ssa"
                else -> "text/vtt"
            }
            out.add(
                Lk21Client.SubtitleTrack(
                    url = "https://cdn.iamcdn.net/subtitle/$md5Id/$subSlug.$type",
                    label = label,
                    mimeType = mime
                )
            )
        }
        return out
    }

    fun resolve(
        embedUrl: String,
        referer: String = "https://videonode.de/",
        httpGet: (url: String, referer: String?, extraHeaders: Map<String, String>) -> Pair<String, String>?
    ): ExtractedStream? {
        val effectiveRef = referer.ifBlank { "https://videonode.de/" }
        val pageRes = httpGet(embedUrl, effectiveRef, emptyMap())
        if (pageRes != null) {
            val (html, finalUrl) = pageRes
            val finalOrigin = originOf(finalUrl) ?: originOf(embedUrl) ?: TRACKER_DEFAULT_ORIGIN
            val slug = extractSlug(finalUrl) ?: extractSlug(embedUrl)
            parsePayloadFromHtml(html)?.let { payload ->
                parseStreamFromPayload(payload, finalOrigin, slug)?.let { parsed ->
                    return parsed
                }
            }
            if (!slug.isNullOrBlank()) {
                val infoHeaders = mapOf(
                    "x-client-screen" to "1920x1080",
                    "x-referer" to effectiveRef,
                    "Accept" to "application/json, text/plain, */*"
                )
                val infoRes = httpGet("$finalOrigin/info/$slug", finalUrl, infoHeaders)
                if (infoRes != null) {
                    try {
                        val payload = JSONObject(infoRes.first)
                        parseStreamFromPayload(payload, finalOrigin, slug)?.let { return it }
                    } catch (_: Throwable) {}
                }
            }
        }
        return null
    }

    private fun originOf(url: String): String? {
        return try {
            val u = URI(url)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else null
        } catch (_: Throwable) {
            null
        }
    }
}
