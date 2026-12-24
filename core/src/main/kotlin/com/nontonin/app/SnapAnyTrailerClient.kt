package com.nontonin.app

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Fast YouTube trailer resolver using Nontonin edge-cached endpoint (`api-cdn.sera.ai.id/trailer`, Gcore CDN in front of Worker).
 * All upstream signing secrets stay strictly inside Cloudflare Worker Secrets (zero secrets in APK).
 */
object SnapAnyTrailerClient {
    private const val TAG = "TrailerClient"
    private const val WORKER_TRAILER_URL = "https://api-cdn.sera.ai.id/trailer?v="
    private const val WORKER_TRAILER_DIRECT_URL = "https://api-cdn.sera.ai.id/trailer/direct?v="
    private const val WORKER_TRAILER_MP4_BASE = "https://api-cdn.sera.ai.id/trailer/"
    private const val CACHE_TTL_MS = 20 * 60_000L
    private const val COOLDOWN_MS = 2 * 60_000L
    private const val DIRECT_FAIL_COOLDOWN_MS = 90_000L
    private val YT_KEY_RE = Regex("^[A-Za-z0-9_-]{8,16}$")

    data class StreamPair(
        val videoUrl: String,
        val audioUrl: String? = null,
        val quality: String = ""
    )

    private data class CacheItem(val expiresAt: Long, val pair: StreamPair)

    private val pairCache = ConcurrentHashMap<String, CacheItem>()
    private val failedDirectKeys = ConcurrentHashMap<String, Long>()
    private val warmedEdgeKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var cooldownUntilMs = 0L

    fun computeFooter(link: String, locale: String, timestamp: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal((link + locale + timestamp).toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    fun clearCache() {
        pairCache.clear()
        directCache.clear()
        failedDirectKeys.clear()
        warmedEdgeKeys.clear()
        cooldownUntilMs = 0L
    }

    fun invalidate(youtubeKey: String) {
        val key = youtubeKey.trim()
        pairCache.remove(key)
        if (key.isNotBlank()) {
            failedDirectKeys[key] = System.currentTimeMillis() + DIRECT_FAIL_COOLDOWN_MS
        }
    }

    fun isCoolingDown(): Boolean = System.currentTimeMillis() < cooldownUntilMs

    /**
     * Fires a zero-byte background pre-warm (`?warm=1`) so the next hero slides hit R2 warm (~130ms)
     * instead of cold omdown (~5s) when the user swipes or auto-slides.
     */
    fun prewarmEdge(youtubeKey: String, sourceHint: String? = null) {
        val key = youtubeKey.trim()
        if (!YT_KEY_RE.matches(key) || isCoolingDown()) return
        if (!warmedEdgeKeys.add(key)) return
        val hintQs = sourceHint?.trim()?.takeIf { it.isNotBlank() }?.let { "&$it" }.orEmpty()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL("$WORKER_TRAILER_MP4_BASE$key.mp4?warm=1$hintQs").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2_500
                readTimeout = 3_000
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            NontoninPlatform.logD(TAG, "Edge prewarm $key HTTP $code")
            if (code !in 200..299) warmedEdgeKeys.remove(key)
        } catch (_: Throwable) {
            warmedEdgeKeys.remove(key)
        } finally {
            conn?.disconnect()
        }
    }

    fun extract(youtubeKey: String, sourceHint: String? = null): StreamPair? {
        val key = youtubeKey.trim()
        if (key.isBlank() || isCoolingDown()) return null
        val now = System.currentTimeMillis()
        pairCache[key]?.let { if (it.expiresAt > now) return it.pair }
        val failedUntil = failedDirectKeys[key] ?: 0L
        if (failedUntil > now) return null
        // Verify via `/trailer?v=` first (~120ms): instant R2 HIT/MISS confirmation & fast-fail on 403/502
        // so MediaPlayer never hangs 38s on a blocked or unreachable edge trailer URL.
        return extractViaWorker(key, now, sourceHint)
    }

    private fun extractViaWorker(key: String, startMs: Long, sourceHint: String? = null): StreamPair? {
        val hintQs = sourceHint?.trim()?.takeIf { it.isNotBlank() }?.let { "&$it" }.orEmpty()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$WORKER_TRAILER_URL$key$hintQs").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 6_500
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code == 401 || code == 429 || code == 503) {
                cooldownUntilMs = System.currentTimeMillis() + (if (code == 401) 60_000L else COOLDOWN_MS)
                NontoninPlatform.logW(TAG, "Trailer endpoint HTTP $code — cooling down")
                return null
            }
            if (code !in 200..299) {
                NontoninPlatform.logW(TAG, "Trailer endpoint HTTP $code for $key")
                return null
            }
            val cacheHdr = conn.getHeaderField("X-Proxy-Cache").orEmpty()
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val pair = parseResponse(body)
            if (pair != null) {
                pairCache[key] = CacheItem(System.currentTimeMillis() + CACHE_TTL_MS, pair)
                NontoninPlatform.logD(TAG, "Resolved $key ($cacheHdr, ${pair.quality}, audio=${pair.audioUrl != null}) in ${System.currentTimeMillis() - startMs}ms")
            }
            pair
        } catch (t: Throwable) {
            NontoninPlatform.logW(TAG, "Trailer endpoint error for $key: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private val directCache = ConcurrentHashMap<String, CacheItem>()

    /**
     * URL-cache-only resolver via Worker `/trailer/direct` (`ytstream` -> `yt-api`).
     * Worker caches only the googlevideo URL JSON (no video proxied through Worker/Vercel);
     * each client player streams directly from the user's own IP (and merges video+audio if separate).
     */
    fun extractDirectViaWorker(youtubeKey: String, sourceHint: String? = null): StreamPair? {
        val key = youtubeKey.trim()
        if (!YT_KEY_RE.matches(key) || isCoolingDown()) return null
        val now = System.currentTimeMillis()
        directCache[key]?.let { if (it.expiresAt > now) return it.pair }
        val hintQs = sourceHint?.trim()?.takeIf { it.isNotBlank() }?.let { "&$it" }.orEmpty()
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$WORKER_TRAILER_DIRECT_URL$key$hintQs").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                NontoninPlatform.logW(TAG, "Direct trailer endpoint HTTP $code for $key")
                return null
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val root = JSONObject(body)
            if (!root.optBoolean("ok", false)) return null
            val videoUrl = root.optString("videoUrl", "").trim()
            if (!videoUrl.startsWith("http")) return null
            val audioUrl = root.optString("audioUrl", "").trim().takeIf { it.startsWith("http") }
            val quality = root.optString("quality", "mp4")
            val pair = StreamPair(videoUrl = videoUrl, audioUrl = audioUrl, quality = quality)
            directCache[key] = CacheItem(now + 15 * 60_000L, pair)
            pair
        } catch (t: Throwable) {
            NontoninPlatform.logW(TAG, "Direct trailer endpoint error for $key: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** Parses Nontonin trailer JSON (single muxed R2 MP4 OR H.264 MP4 proxy + audio proxy). */
    fun parseResponse(jsonStr: String): StreamPair? {
        return try {
            val root = JSONObject(jsonStr)
            if (root.optString("source").equals("r2", ignoreCase = true)) {
                val r2Url = root.optString("url", "").trim()
                if (r2Url.startsWith("http")) {
                    return StreamPair(videoUrl = r2Url, audioUrl = null, quality = root.optString("quality", "mp4"))
                }
            }
            val medias = root.optJSONArray("medias") ?: return null
            var bestVideoUrl: String? = null
            var bestQuality = ""
            var bestScore = -1
            var audioUrl: String? = null

            for (i in 0 until medias.length()) {
                val m = medias.optJSONObject(i) ?: continue
                val type = m.optString("media_type", "").lowercase()
                if (type == "audio" && audioUrl == null) {
                    val ap = m.optString("resource_proxy_url", "").trim()
                    if (ap.startsWith("http")) audioUrl = ap
                } else if (type == "video") {
                    val variants = m.optJSONArray("variants")
                    if (variants != null) {
                        for (j in 0 until variants.length()) {
                            val v = variants.optJSONObject(j) ?: continue
                            val ext = v.optString("video_ext", "").lowercase()
                            val codec = v.optString("video_codec", "").lowercase()
                            val qLabel = v.optString("quality_label", "").ifBlank { v.optString("quality", "") }.lowercase()
                            val proxyUrl = v.optString("video_proxy_url", "").trim()
                            if (!proxyUrl.startsWith("http")) continue
                            // Prefer H.264 MP4 proxy streams (universal HW decode on budget Android TV!)
                            val mp4Bonus = if (ext == "mp4") 40 else 0
                            val h264Bonus = if (codec.contains("h264") || codec.contains("avc")) 25 else 0
                            val resScore = when {
                                qLabel.contains("480") -> 100
                                qLabel.contains("720") -> 95
                                qLabel.contains("360") -> 80
                                qLabel.contains("1080") -> 60
                                qLabel.contains("240") -> 40
                                else -> 20
                            }
                            val score = resScore + mp4Bonus + h264Bonus
                            if (score > bestScore) {
                                bestScore = score
                                bestVideoUrl = proxyUrl
                                bestQuality = qLabel.ifBlank { ext }
                            }
                        }
                    }
                    if (bestVideoUrl == null) {
                        val fallback = m.optString("resource_proxy_url", "").trim()
                        if (fallback.startsWith("http")) {
                            bestVideoUrl = fallback
                            bestQuality = "default"
                        }
                    }
                }
            }
            val finalVideo = bestVideoUrl ?: return null
            StreamPair(videoUrl = finalVideo, audioUrl = audioUrl, quality = bestQuality)
        } catch (_: Throwable) {
            null
        }
    }
}
