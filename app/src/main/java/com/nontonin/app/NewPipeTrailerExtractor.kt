package com.nontonin.app

import android.util.Log
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Pure JVM/Kotlin YouTube trailer extractor powered by NewPipeExtractor (v0.26.5).
 * Runs directly on the device's own residential Wi-Fi IP — zero third-party API limits,
 * zero proxy remux queues, and vastly lighter than spawning Python yt-dlp on 32-bit TVs.
 */
object NewPipeTrailerExtractor {
    private const val TAG = "NewPipeTrailer"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0"
    private const val BOT_COOLDOWN_MS = 3 * 60_000L

    @Volatile private var initialized = false
    @Volatile private var cooldownUntilMs = 0L

    private val httpDownloader = object : Downloader() {
        override fun execute(request: Request): Response {
            val url = request.url()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = request.httpMethod()
                connectTimeout = 6_000
                readTimeout = 8_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", USER_AGENT)
                request.headers().forEach { (k, values) ->
                    if (!k.equals("User-Agent", ignoreCase = true) && values.isNotEmpty()) {
                        setRequestProperty(k, values.joinToString(", "))
                    }
                }
                val body = request.dataToSend()
                if (body != null && body.isNotEmpty()) {
                    doOutput = true
                    outputStream.use { it.write(body) }
                }
            }
            return try {
                val code = conn.responseCode
                if (code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", url)
                }
                val stream = if (code in 200..399) conn.inputStream else conn.errorStream
                val bodyStr = if (stream != null) {
                    BufferedInputStream(stream).use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                        out.toString(Charsets.UTF_8.name())
                    }
                } else ""
                val headers = LinkedHashMap<String, List<String>>()
                conn.headerFields?.forEach { (k, v) ->
                    if (k != null && v != null) headers[k] = v
                }
                Response(code, conn.responseMessage.orEmpty(), headers, bodyStr, conn.url.toString())
            } finally {
                conn.disconnect()
            }
        }
    }

    @Synchronized
    private fun ensureInit() {
        if (initialized) return
        NewPipe.init(httpDownloader, Localization("id", "ID"), ContentCountry("ID"))
        initialized = true
    }

    fun isCoolingDown(): Boolean = System.currentTimeMillis() < cooldownUntilMs

    fun resetCooldown() {
        cooldownUntilMs = 0L
    }

    /**
     * Returns direct playable MP4 stream URL (combined video+audio) or HLS URL as fallback.
     * Prefers lightweight sharp resolutions: 480p -> 720p -> 360p -> 1080p.
     */
    fun extractBestUrl(youtubeKey: String): String? {
        val key = youtubeKey.trim()
        if (key.isBlank() || isCoolingDown()) return null
        val startMs = System.currentTimeMillis()
        return try {
            ensureInit()
            val watchUrl = "https://www.youtube.com/watch?v=$key"
            val info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl)
            val combined = info.videoStreams
                .filter { !it.isVideoOnly && !it.content.isNullOrBlank() }

            val best = combined.maxByOrNull { s ->
                val res = s.resolution.orEmpty().lowercase()
                val fmt = s.format?.suffix.orEmpty().lowercase()
                val mp4Bonus = if (fmt == "mp4") 20 else 0
                val resScore = when {
                    "480" in res -> 100
                    "720" in res -> 95
                    "360" in res -> 85
                    "1080" in res -> 60
                    "240" in res -> 40
                    else -> 30
                }
                resScore + mp4Bonus
            }

            val chosenUrl = best?.content?.takeIf { it.startsWith("http") }
                ?: info.hlsUrl.takeIf { !it.isNullOrBlank() && it.startsWith("http") }

            val elapsed = System.currentTimeMillis() - startMs
            if (!chosenUrl.isNullOrBlank()) {
                val label = best?.let { "${it.resolution} ${it.format?.suffix.orEmpty()}" } ?: "hls"
                Log.d(TAG, "Extracted $key ($label) in ${elapsed}ms [combined=${combined.size}]")
            } else {
                Log.w(TAG, "No playable stream found for $key in ${elapsed}ms (combined=${combined.size})")
            }
            chosenUrl
        } catch (t: ReCaptchaException) {
            cooldownUntilMs = System.currentTimeMillis() + BOT_COOLDOWN_MS
            Log.w(TAG, "YouTube challenge/429 for $key — cooling down 3m")
            null
        } catch (t: Throwable) {
            val msg = t.message.orEmpty()
            if (msg.contains("Sign in", true) || msg.contains("bot", true)) {
                cooldownUntilMs = System.currentTimeMillis() + BOT_COOLDOWN_MS
            }
            Log.w(TAG, "Extract failed for $key in ${System.currentTimeMillis() - startMs}ms: ${t.javaClass.simpleName}: $msg")
            null
        }
    }
}
