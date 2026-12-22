package com.nontonin.app

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-HTTP extractor for CAST / Byse embed hosts (`mfw09.org`, `byse`, `turkvearab`, `videonode.de/iframe3/cast/...`).
 *
 * Strictly respects anti-bot boundaries:
 * - Checks `/api/videos/{code}/embed/details` first.
 * - If `captcha_required` is true (PoW / image CAPTCHA / reCAPTCHA), aborts direct extraction
 *   immediately and returns `null` so the caller falls back to the interactive WebView flow.
 * - Otherwise fetches `/api/videos/{code}/embed/playback`, decrypts the AES-GCM `playback`
 *   payload, and returns direct HLS/MP4 variants + subtitle tracks for ExoPlayer.
 */
object CastExtractor {

    private val EMBED_CODE_RE = Regex("""/(?:e|d|download|dwn)/([a-zA-Z0-9_-]{4,32})""")

    fun isCastUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (MirrorSupport.identify(url).key == "videonode") return true
        val low = url.lowercase()
        return low.contains("/cast/") || low.contains("host=cast")
    }

    fun extractCode(url: String?): String? {
        if (url.isNullOrBlank()) return null
        EMBED_CODE_RE.find(url)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return try {
            val seg = URI(url).path.trim('/').split('/').lastOrNull()?.trim().orEmpty()
            if (seg.isNotBlank() && !seg.contains('.')) seg else null
        } catch (_: Throwable) {
            null
        }
    }

    internal fun base64UrlDecode(input: String): ByteArray {
        val norm = input.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - norm.length % 4) % 4
        val padded = if (pad == 0) norm else norm + "=".repeat(pad)
        return Base64.getDecoder().decode(padded)
    }

    internal fun selectKeyParts(version: String, keyParts: List<String>): List<String> {
        val v = version.trim().toIntOrNull()
        if (v != null && v in 1..20) {
            val i = v
            val a = 31 - v
            if (i in 1..keyParts.size && a in 1..keyParts.size) {
                return listOf(keyParts[i - 1], keyParts[a - 1])
            }
        }
        return keyParts
    }

    internal fun decryptPlayback(playback: JSONObject): JSONObject? {
        val arr = playback.optJSONArray("key_parts") ?: return null
        if (arr.length() == 0) return null
        val parts = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) parts.add(s)
        }
        if (parts.isEmpty()) return null

        val selected = selectKeyParts(playback.optString("version"), parts)
        val keyStream = ByteArrayOutputStream()
        for (p in selected) {
            keyStream.write(base64UrlDecode(p))
        }
        val keyBytes = keyStream.toByteArray()
        if (keyBytes.isEmpty()) return null

        val ivStr = playback.optString("iv").trim()
        val payloadStr = playback.optString("payload").trim()
        if (ivStr.isEmpty() || payloadStr.isEmpty()) return null

        val ivBytes = base64UrlDecode(ivStr)
        val cipherBytes = base64UrlDecode(payloadStr)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(128, ivBytes))
        val plain = cipher.doFinal(cipherBytes)
        return JSONObject(String(plain, Charsets.UTF_8))
    }

    internal fun parseDecryptedConfig(
        decrypted: JSONObject,
        embedOrigin: String
    ): Lk21Client.DirectStream? {
        val sourcesArr = decrypted.optJSONArray("sources") ?: return null
        val variants = mutableListOf<Lk21Client.StreamVariant>()
        for (i in 0 until sourcesArr.length()) {
            val s = sourcesArr.optJSONObject(i) ?: continue
            val rawUrl = s.optString("url").trim()
            if (rawUrl.isEmpty()) continue
            val fullUrl = when {
                rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true) -> rawUrl
                rawUrl.startsWith("//") -> "https:$rawUrl"
                rawUrl.startsWith("/") -> "${embedOrigin.trimEnd('/')}$rawUrl"
                else -> "${embedOrigin.trimEnd('/')}/$rawUrl"
            }
            val label = s.optString("label").trim()
                .ifBlank { s.optString("quality").trim() }
                .ifBlank {
                    val h = s.optInt("height", 0)
                    if (h > 0) "${h}p" else "Auto"
                }
            variants.add(Lk21Client.StreamVariant(label = label, url = fullUrl))
        }
        if (variants.isEmpty()) return null

        val tracksArr = decrypted.optJSONArray("tracks")
        val subtitles = mutableListOf<Lk21Client.SubtitleTrack>()
        if (tracksArr != null) {
            for (i in 0 until tracksArr.length()) {
                val t = tracksArr.optJSONObject(i) ?: continue
                val kind = t.optString("kind").trim().lowercase()
                if (kind.isNotEmpty() && kind != "captions" && kind != "subtitles") continue
                val subUrl = t.optString("url").trim()
                if (subUrl.isEmpty()) continue
                val label = t.optString("title").trim()
                    .ifBlank { t.optString("label").trim() }
                    .ifBlank { t.optString("language").trim() }
                    .ifBlank { "Subtitle ${i + 1}" }
                val mime = t.optString("mime_type").trim().ifBlank {
                    if (subUrl.lowercase().contains(".srt")) "application/x-subrip" else "text/vtt"
                }
                subtitles.add(Lk21Client.SubtitleTrack(url = subUrl, label = label, mimeType = mime))
            }
        }

        val best = variants.maxByOrNull { v ->
            val digits = v.label.filter { it.isDigit() }.toIntOrNull() ?: 0
            if (digits in 1..1080) digits else 0
        } ?: variants.first()

        val mime = if (best.url.lowercase().contains(".mp4")) "video/mp4" else "application/x-mpegurl"
        val ref = "${embedOrigin.trimEnd('/')}/"
        return Lk21Client.DirectStream(
            url = best.url,
            mimeType = mime,
            referer = ref,
            sourceLabel = if (mime == "video/mp4") "MP4 (CAST)" else "HLS (CAST)",
            variants = variants,
            subtitles = subtitles
        )
    }

    fun resolve(
        embedUrl: String,
        referer: String = "https://videonode.de/",
        httpGet: (url: String, referer: String?, extraHeaders: Map<String, String>) -> Pair<String, String>?
    ): Lk21Client.DirectStream? {
        val code = extractCode(embedUrl) ?: return null
        val origin = originOf(embedUrl) ?: return null
        val parentRef = referer.ifBlank { "https://videonode.de/" }
        val parentOrigin = originOf(parentRef) ?: "https://videonode.de"

        val headers = mapOf(
            "Accept" to "application/json, text/plain, */*",
            "X-Embed-Origin" to parentOrigin,
            "X-Embed-Referer" to parentRef,
            "X-Embed-Parent" to embedUrl
        )

        val detailsRes = httpGet("$origin/api/videos/$code/embed/details", embedUrl, headers) ?: return null
        val detailsJson = try {
            JSONObject(detailsRes.first)
        } catch (_: Throwable) {
            return null
        }

        // Respect anti-bot gate: never bypass CAPTCHA / proof-of-work.
        if (detailsJson.optBoolean("captcha_required", false)) {
            return null
        }

        val playbackObj = detailsJson.optJSONObject("playback") ?: run {
            val pbRes = httpGet("$origin/api/videos/$code/embed/playback", embedUrl, headers) ?: return null
            val pbJson = try {
                JSONObject(pbRes.first)
            } catch (_: Throwable) {
                return null
            }
            if (pbJson.optBoolean("captcha_required", false)) return null
            pbJson.optJSONObject("playback")
        } ?: return null

        val decrypted = try {
            decryptPlayback(playbackObj)
        } catch (_: Throwable) {
            null
        } ?: return null

        return parseDecryptedConfig(decrypted, origin)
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
