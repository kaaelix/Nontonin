package com.nontonin.app

import android.content.Context
import android.media.MediaCodecList
import android.os.Build
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Resolves and buffers a local MP4 trailer file (video + audio) for instant, lag-free Hero playback:
 *   0. Local buffered cache: `cacheDir/trailers/<ytKey>.mp4` (0ms playback, zero stream header errors)
 *   1. PRIMARY (fastest, ~2.2s resolve, universal H.264 Main + AAC LC): omdown.site (auto-discovered
 *      Next.js Server Action hash + om_sec session cookie; auto re-scans on HTTP 404)
 *   2. Fallback race (only when omdown fails or cools down):
 *        - Embedded yt-dlp (prefers universal H.264 avc1)
 *        - YouTubeToolkit (video:720 H.264 avc1)
 *        - ytdlpyton.nvlgroup.my.id/download/ytmp4 (AV1 720p, HW-AV1 devices or SW-AV1 last resort)
 *        - User custom URL in Settings (Invidious / Piped / custom JSON)
 *   3. Downloads resolved MP4 directly to local cacheDir/trailers/<ytKey>.mp4 before playback.
 */
object TrailerStreamResolver {
    private const val TAG = "TrailerResolver"
    private const val PREFS_NAME = "trailer_mp4_cache"
    private const val VIDEO_CACHE_DIR = "trailers"
    private const val TTL_MS = 20 * 60_000L
    private const val MAX_TTL_MS = 6 * 60 * 60_000L
    private const val EXPIRY_MARGIN_MS = 10 * 60_000L
    private const val MISS_TTL_MS = 2 * 60_000L
    private const val SESSION_TTL_MS = 15 * 60_000L
    private const val YTT_429_COOLDOWN_MS = 30 * 60_000L
    private const val MAX_DISK_ENTRIES = 40
    private const val MIN_VIDEO_FILE_BYTES = 16 * 1024L
    private const val MAX_VIDEO_FILE_BYTES = 35 * 1024 * 1024L
    private const val MAX_CACHED_FILES = 16
    private const val MAX_TOTAL_CACHE_BYTES = 220 * 1024 * 1024L
    private const val DOWNLOAD_DEADLINE_MS = 45_000L
    private const val RACE_TIMEOUT_MS = 32_000L
    private const val DOWNLOAD_UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    private val EXPIRE_PARAM_REGEX = Regex("""[?&]expire=(\d{9,12})(?:&|$)""")
    private val SAFE_KEY_REGEX = Regex("""[^A-Za-z0-9_-]""")

    private const val YTT_PAGE_URL = "https://youtubetoolkit.com/tools/video-downloader-1080p"
    private const val YTT_ORIGIN = "https://youtubetoolkit.com"
    private const val YTT_UA =
        "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    private const val OMDOWN_BASE_URL = "https://www.omdown.site"
    private const val OMDOWN_PAGE_URL = "https://www.omdown.site/id"
    private const val OMDOWN_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private const val OMDOWN_COOLDOWN_MS = 2 * 60_000L
    private const val OMDOWN_TIMEOUT_COOLDOWN_MS = 20_000L
    private const val OMDOWN_MIN_GAP_MS = 350L
    private const val OMDOWN_KEY_STALL_COOLDOWN_MS = 4 * 60_000L
    private const val BG_CACHE_MAX_BYTES = 16 * 1024 * 1024L
    private const val DEFAULT_OMDOWN_ACTION_HASH = "70b6099d8c2707e51cbe673d182dc951591280b368"
    private const val KEY_OMDOWN_ACTION_HASH = "omdown_action_hash"
    private const val OMDOWN_ROUTER_TREE =
        "[\"\",{\"children\":[[\"locale\",\"id\",\"d\",[\"api\"]],{\"children\":[\"__PAGE__\",{},\"\$undefined\",\"\$undefined\",4096]},\"\$undefined\",\"\$undefined\",4112]},\"\$undefined\",\"\$undefined\",4112]"
    private val OMDOWN_CHUNK_RE = Regex("""/_next/static/chunks/[^"'\\]+\.js""")
    private val OMDOWN_ACTION_RE = Regex("""createServerReference\)\("([a-f0-9]{40,42})"[^)]*?"([^"]+)"\)""")
    private val OMDOWN_DPL_RE = Regex("""dpl=([A-Za-z0-9_-]+)""")
    private val OMDOWN_FORMATS_RE = Regex(""""formats":(\[.*?\]),"profile"""")
    private val OMDOWN_SKIP_COOKIES = setOf("path", "expires", "max-age", "domain", "samesite", "secure", "httponly")

    data class PlaybackSource(
        val localPath: String? = null,
        val remoteUrl: String? = null,
        val audioUrl: String? = null,
        val headers: Map<String, String> = emptyMap()
    )

    private data class CacheEntry(val expiresAt: Long, val mp4Url: String?)
    private data class HttpResp(val code: Int, val body: String?)
    private data class StreamAuth(val cookieHeader: String, val referer: String, val userAgent: String)
    private data class OmdownSession(
        val cookieHeader: String,
        val actionHash: String,
        val deploymentId: String,
        val expiresAt: Long
    )
    private class InFlightSlot {
        val latch = CountDownLatch(1)
        @Volatile var result: String? = null
    }
    private data class YttSession(
        val csrf: String,
        val downloadApi: String,
        val analyzeUrl: String,
        val resolveUrl: String,
        val cookieHeader: String,
        val expiresAt: Long
    )

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val stalledOmdownKeys = ConcurrentHashMap<String, Long>()
    private val bgCachingKeys = ConcurrentHashMap.newKeySet<String>()
    private val omdownLock = Any()
    @Volatile private var lastOmdownPostMs: Long = 0L
    @Volatile private var omdownConsecutiveFails: Int = 0
    private val streamAuthCache = ConcurrentHashMap<String, StreamAuth>()
    private val inFlight = ConcurrentHashMap<String, InFlightSlot>()
    private val downloadInFlight = ConcurrentHashMap<String, InFlightSlot>()
    private val queuedPrefetchKeys = ConcurrentHashMap.newKeySet<String>()
    private val warmUpStarted = AtomicBoolean(false)
    private val warmupExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "trailer-cache-warmup").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val prefetchExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "trailer-prefetch").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    private val raceExecutor = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "trailer-race").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }
    @Volatile
    private var diskLoaded = false
    @Volatile
    private var cachedYttSession: YttSession? = null
    @Volatile
    private var cachedOmdownSession: OmdownSession? = null
    @Volatile
    private var cachedOmdownActionHash: String = DEFAULT_OMDOWN_ACTION_HASH
    @Volatile
    private var omdownCooldownUntil = 0L
    @Volatile
    private var primaryCooldownUntil = 0L
    @Volatile
    private var yttCooldownUntil = 0L
    @Volatile
    private var av1DecoderCheckResult: Int = -1 // -1=unchecked, 0=none, 1=sw-only, 2=hw

    private fun checkAv1DecoderCapability(): Int {
        val cached = av1DecoderCheckResult
        if (cached != -1) return cached
        val result = try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            var foundAny = false
            var foundHw = false
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                if (info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }) {
                    foundAny = true
                    val isSw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        info.isSoftwareOnly
                    } else {
                        val n = info.name.lowercase()
                        n.startsWith("omx.google.") || n.startsWith("c2.android.")
                    }
                    if (!isSw) {
                        foundHw = true
                        break
                    }
                }
            }
            when {
                foundHw -> 2
                foundAny -> 1
                else -> 0
            }
        } catch (_: Throwable) {
            0
        }
        av1DecoderCheckResult = result
        Log.d(TAG, "AV1 decoder capability=$result (0=none, 1=sw, 2=hw)")
        return result
    }

    fun hasHardwareAv1Decoder(): Boolean = checkAv1DecoderCapability() == 2

    fun isAv1FtypHeader(bytes: ByteArray, length: Int): Boolean {
        if (length < 16) return false
        val limit = minOf(length - 4, 44)
        for (i in 0..limit) {
            if (bytes[i] == 'a'.code.toByte() &&
                bytes[i + 1] == 'v'.code.toByte() &&
                bytes[i + 2] == '0'.code.toByte() &&
                bytes[i + 3] == '1'.code.toByte()
            ) return true
        }
        return false
    }

    private fun videoCacheDir(context: Context): File =
        File(context.applicationContext.cacheDir, VIDEO_CACHE_DIR).apply { if (!exists()) mkdirs() }

    private fun videoCacheFile(context: Context, youtubeKey: String): File {
        val safe = youtubeKey.trim().replace(SAFE_KEY_REGEX, "_")
        return File(videoCacheDir(context), "$safe.mp4")
    }

    fun isValidMp4Header(bytes: ByteArray, length: Int): Boolean {
        if (length < 12) return false
        val limit = minOf(length - 4, 32)
        for (i in 0..limit) {
            if (bytes[i] == 'f'.code.toByte() &&
                bytes[i + 1] == 't'.code.toByte() &&
                bytes[i + 2] == 'y'.code.toByte() &&
                bytes[i + 3] == 'p'.code.toByte()
            ) return true
        }
        return false
    }

    fun getCachedLocalFile(context: Context, youtubeKey: String): File? {
        if (youtubeKey.isBlank()) return null
        val file = videoCacheFile(context, youtubeKey)
        if (!file.exists()) return null
        val ageMs = System.currentTimeMillis() - file.lastModified()
        if (ageMs > MAX_TTL_MS || file.length() < MIN_VIDEO_FILE_BYTES) {
            try { file.delete() } catch (_: Throwable) {}
            return null
        }
        return file
    }

    fun deleteLocalFile(context: Context, youtubeKey: String) {
        if (youtubeKey.isBlank()) return
        try { videoCacheFile(context, youtubeKey).delete() } catch (_: Throwable) {}
    }

    private fun pruneVideoCache(context: Context) {
        try {
            val dir = videoCacheDir(context)
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp4") }?.toMutableList() ?: return
            // Clean leftover .part files immediately on startup/prune
            dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }
                ?.forEach { try { it.delete() } catch (_: Throwable) {} }
            files.sortBy { it.lastModified() }
            var totalBytes = files.sumOf { it.length() }
            while (files.size > MAX_CACHED_FILES || totalBytes > MAX_TOTAL_CACHE_BYTES) {
                val oldest = files.removeAt(0)
                totalBytes -= oldest.length()
                try { oldest.delete() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {}
    }

    /**
     * Pre-extracts and initializes the embedded yt-dlp runtime in the background
     * once on app launch without blocking fast HTTP trailer APIs.
     */
    fun warmUp(context: Context) {
        val appCtx = context.applicationContext
        if (!AppSettings.heroVideoBgEnabled(appCtx)) return
        if (!warmUpStarted.compareAndSet(false, true)) return
        warmupExecutor.execute {
            ensureDiskLoaded(appCtx)
            pruneVideoCache(appCtx)
        }
    }

    /**
     * Lightweight URL prefetch (JSON only — NO multi-MB .mp4.part downloads competing with active playback!).
     */
    fun prefetch(context: Context, youtubeKeys: List<String>) {
        val appCtx = context.applicationContext
        if (!AppSettings.heroVideoBgEnabled(appCtx)) return
        ensureDiskLoaded(appCtx)
        for (rawKey in youtubeKeys.distinct()) {
            val key = rawKey.trim()
            if (key.isBlank()) continue
            if (getCachedLocalFile(appCtx, key) != null) continue
            val cachedUrl = getCached(appCtx, key)
            if (!cachedUrl.isNullOrBlank() && isStreamReady(cachedUrl)) continue
            if (inFlight.containsKey(key)) continue
            if (!queuedPrefetchKeys.add(key)) continue
            prefetchExecutor.execute {
                try {
                    if (!AppSettings.heroVideoBgEnabled(appCtx)) return@execute
                    if (System.currentTimeMillis() < omdownCooldownUntil) return@execute
                    Thread.sleep(600L)
                    resolve(appCtx, key)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } finally {
                    queuedPrefetchKeys.remove(key)
                }
            }
        }
    }

    fun isStreamReady(url: String): Boolean =
        !url.contains("omdown.site", ignoreCase = true) || streamAuthCache.containsKey(url)

    /**
     * Instant playback resolver:
     *   1. Cached local MP4 file (0ms)
     *   2. Direct faststart MP4 stream URL via omdown.site (~1.3-2.0s resolve, starts playing at byte ~142KB!)
     */
    fun resolveFastPlayback(context: Context, youtubeKey: String, sourceHint: String? = null): PlaybackSource? {
        val key = youtubeKey.trim()
        if (key.isBlank()) return null
        getCachedLocalFile(context, key)?.let { return PlaybackSource(localPath = it.absolutePath) }
        // #1 PRIMARY (175-910ms, HTTP 206 H.264 + audio/mp4, zero remux stall, zero bot check!): SnapAny
        if (!SnapAnyTrailerClient.isCoolingDown()) {
            val pair = SnapAnyTrailerClient.extract(key, sourceHint)
            if (pair != null) {
                return PlaybackSource(remoteUrl = pair.videoUrl, audioUrl = pair.audioUrl)
            }
        }
        var url = resolve(context, key) ?: return null
        if (!isStreamReady(url)) {
            cache.remove("mp4|$key")
            url = resolve(context, key) ?: return null
        }
        return PlaybackSource(remoteUrl = url, headers = getStreamHeaders(url))
    }

    fun invalidateUrl(youtubeKey: String, url: String?) {
        cache.remove("mp4|${youtubeKey.trim()}")
        if (!url.isNullOrBlank()) streamAuthCache.remove(url)
    }

    /**
     * Silently caches an actively playing remote trailer (<16 MB) to local disk so repeat plays
     * launch in ~50ms straight from cacheDir with zero proxy requests or throttling.
     */
    fun cacheInBackground(context: Context, youtubeKey: String, remoteUrl: String?) {
        val key = youtubeKey.trim()
        val url = remoteUrl?.trim().orEmpty()
        if (key.isBlank() || !url.startsWith("http")) return
        val appCtx = context.applicationContext
        if (getCachedLocalFile(appCtx, key) != null) return
        if (!bgCachingKeys.add(key)) return
        prefetchExecutor.execute {
            try {
                if (getCachedLocalFile(appCtx, key) != null) return@execute
                val file = downloadToLocalCache(appCtx, key, url, maxBytes = BG_CACHE_MAX_BYTES)
                if (file != null) {
                    pruneVideoCache(appCtx)
                }
            } finally {
                bgCachingKeys.remove(key)
            }
        }
    }

    /** Marks a stalled/errored omdown stream so subsequent hovers jump straight to the fast fallback CDN! */
    fun markStreamStalled(youtubeKey: String, url: String?) {
        val key = youtubeKey.trim()
        if (key.isBlank()) return
        invalidateUrl(key, url)
        if (url.isNullOrBlank() || url.contains("omdown.site", ignoreCase = true)) {
            stalledOmdownKeys[key] = System.currentTimeMillis() + OMDOWN_KEY_STALL_COOLDOWN_MS
        }
    }

    private fun isOmdownStalledForKey(key: String, now: Long): Boolean {
        val until = stalledOmdownKeys[key] ?: return false
        if (until <= now) {
            stalledOmdownKeys.remove(key)
            return false
        }
        return true
    }

    /**
     * Fallback resolver when omdown.site's /api/media/stream stalls or throws Error (1, -2147483648).
     * Races YouTubeToolkit (H.264) and ytdlpyton (Cloudflare CDN AV1 when device has HW AV1).
     */
    fun resolveFallback(context: Context, youtubeKey: String): PlaybackSource? {
        val key = youtubeKey.trim()
        if (key.isBlank()) return null
        val av1Cap = checkAv1DecoderCapability()
        val hwAv1 = av1Cap == 2
        val startedMs = System.currentTimeMillis()
        if (!NewPipeTrailerExtractor.isCoolingDown()) {
            val npUrl = NewPipeTrailerExtractor.extractBestUrl(key)
            if (!npUrl.isNullOrBlank()) {
                val saveNow = System.currentTimeMillis()
                val entry = CacheEntry(extractExpiryMs(npUrl, saveNow), npUrl)
                cache["mp4|$key"] = entry
                persistEntry(context, "mp4|$key", entry)
                Log.d(TAG, "Fallback resolved $key via newpipe in ${saveNow - startedMs}ms")
                return PlaybackSource(remoteUrl = npUrl, headers = getStreamHeaders(npUrl))
            }
        }
        // URL-cache-only direct fallback: client plays directly from user IP & merges MP4+audio via ExoPlayer MergingMediaSource
        if (!SnapAnyTrailerClient.isCoolingDown()) {
            val direct = SnapAnyTrailerClient.extractDirectViaWorker(key)
            if (direct != null) {
                Log.d(TAG, "Fallback resolved $key via worker-direct (${direct.quality}, audio=${direct.audioUrl != null}) in ${System.currentTimeMillis() - startedMs}ms")
                return PlaybackSource(remoteUrl = direct.videoUrl, audioUrl = direct.audioUrl)
            }
        }
        val winner = AtomicReference<String?>(null)
        val winnerSrc = AtomicReference<String>("")
        val tasks = mutableListOf<Pair<String, () -> String?>>()
        if (hwAv1 && startedMs >= primaryCooldownUntil) {
            tasks.add("ytdlpyton" to {
                val (code, url) = resolveViaYtdlPyton(key)
                if (url.isNullOrBlank() && (code == 429 || code == 503 || code == 403)) {
                    primaryCooldownUntil = System.currentTimeMillis() + 2 * 60_000L
                }
                url
            })
        }
        if (startedMs >= yttCooldownUntil) {
            tasks.add("youtubetoolkit" to { resolveViaYouTubeToolkit(key, "video:720") })
        }
        if (tasks.isEmpty()) return null
        val latch = CountDownLatch(1)
        val remaining = AtomicInteger(tasks.size)
        for ((src, task) in tasks) {
            raceExecutor.execute {
                try {
                    if (winner.get() != null) return@execute
                    val u = task()
                    if (!u.isNullOrBlank() && winner.compareAndSet(null, u)) {
                        winnerSrc.set(src)
                        latch.countDown()
                    }
                } finally {
                    if (remaining.decrementAndGet() == 0) latch.countDown()
                }
            }
        }
        try {
            latch.await(26_000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        val url = winner.get() ?: return null
        val saveNow = System.currentTimeMillis()
        val entry = CacheEntry(extractExpiryMs(url, saveNow), url)
        cache["mp4|$key"] = entry
        persistEntry(context, "mp4|$key", entry)
        Log.d(TAG, "Fallback resolved $key via ${winnerSrc.get()} in ${saveNow - startedMs}ms")
        return PlaybackSource(remoteUrl = url, headers = getStreamHeaders(url))
    }

    /**
     * Reads `expire=<unix_sec>` from googlevideo.com stream URLs and subtracts a 10-minute margin
     * (clamped between 20m fallback and 6h max) so valid links aren't re-extracted every 20 minutes.
     */
    fun extractExpiryMs(mp4Url: String, nowMs: Long = System.currentTimeMillis()): Long {
        val match = EXPIRE_PARAM_REGEX.find(mp4Url) ?: return nowMs + TTL_MS
        val rawSec = match.groupValues[1].toLongOrNull() ?: return nowMs + TTL_MS
        val adjusted = (rawSec * 1000L) - EXPIRY_MARGIN_MS
        return when {
            adjusted <= nowMs + 60_000L -> nowMs + TTL_MS
            adjusted > nowMs + MAX_TTL_MS -> nowMs + MAX_TTL_MS
            else -> adjusted
        }
    }

    fun clearCache() {
        cache.clear()
        stalledOmdownKeys.clear()
        streamAuthCache.clear()
        queuedPrefetchKeys.clear()
        cachedYttSession = null
        cachedOmdownSession = null
        cachedOmdownActionHash = ""
        omdownCooldownUntil = 0L
        omdownConsecutiveFails = 0
        NewPipeTrailerExtractor.resetCooldown()
        SnapAnyTrailerClient.clearCache()
        primaryCooldownUntil = 0L
        yttCooldownUntil = 0L
        diskLoaded = false
    }

    fun getStreamHeaders(url: String): Map<String, String> {
        val auth = streamAuthCache[url] ?: return emptyMap()
        val map = LinkedHashMap<String, String>()
        if (auth.cookieHeader.isNotBlank()) map["Cookie"] = auth.cookieHeader
        if (auth.referer.isNotBlank()) map["Referer"] = auth.referer
        if (auth.userAgent.isNotBlank()) map["User-Agent"] = auth.userAgent
        return map
    }

    private fun ensureDiskLoaded(context: Context) {
        if (diskLoaded) return
        synchronized(cache) {
            if (diskLoaded) return
            diskLoaded = true
            try {
                val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val editor = prefs.edit()
                var pruned = false
                for ((k, raw) in prefs.all) {
                    val str = raw as? String ?: continue
                    val o = try { JSONObject(str) } catch (_: Throwable) { continue }
                    val exp = o.optLong("exp", 0L)
                    if (exp <= now) {
                        editor.remove(k)
                        pruned = true
                        continue
                    }
                    val u = o.optString("url", "").takeIf { it.startsWith("http") }
                    cache[k] = CacheEntry(exp, u)
                }
                if (pruned) editor.apply()
            } catch (_: Throwable) {}
        }
    }

    private fun persistEntry(context: Context, key: String, entry: CacheEntry) {
        // Never persist cookie-bound omdown.site stream URLs across process restarts (local MP4 cache handles persistence)
        if (entry.mp4Url?.contains("omdown.site", ignoreCase = true) == true) return
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val editor = prefs.edit()
            if (prefs.all.size > MAX_DISK_ENTRIES) {
                prefs.all.keys.take(prefs.all.size - MAX_DISK_ENTRIES + 8).forEach { editor.remove(it) }
            }
            val json = JSONObject()
                .put("exp", entry.expiresAt)
                .put("url", entry.mp4Url.orEmpty())
            editor.putString(key, json.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun getCached(context: Context, youtubeKey: String): String? {
        if (youtubeKey.isBlank()) return null
        ensureDiskLoaded(context)
        val entry = cache["mp4|$youtubeKey"] ?: return null
        return if (entry.expiresAt > System.currentTimeMillis()) entry.mp4Url else null
    }

    /**
     * Resolves AND downloads the trailer MP4 directly into `cacheDir/trailers/<ytKey>.mp4`.
     * Playing from a local buffered file avoids MediaPlayer streaming stalls and googlevideo header failures.
     */
    fun resolveLocalVideo(context: Context, youtubeKey: String): File? {
        val key = youtubeKey.trim()
        if (key.isBlank()) return null
        getCachedLocalFile(context, key)?.let { return it }

        val mySlot = InFlightSlot()
        val existingSlot = downloadInFlight.putIfAbsent(key, mySlot)
        if (existingSlot != null) {
            return try {
                existingSlot.latch.await(60L, TimeUnit.SECONDS)
                getCachedLocalFile(context, key)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }

        try {
            getCachedLocalFile(context, key)?.let { return it }
            var remoteUrl = resolve(context, key) ?: return null
            // Guard against stale omdown URLs missing their required om_sec session cookie
            if (remoteUrl.contains("omdown.site", ignoreCase = true) && !streamAuthCache.containsKey(remoteUrl)) {
                cache.remove("mp4|$key")
                remoteUrl = resolve(context, key) ?: return null
            }
            val downloaded = downloadToLocalCache(context, key, remoteUrl)
            if (downloaded != null) {
                pruneVideoCache(context)
                return downloaded
            }
            // Clear stale/unplayable URL so the next retry resolves a fresh link immediately
            cache.remove("mp4|$key")
            streamAuthCache.remove(remoteUrl)
            return null
        } finally {
            mySlot.latch.countDown()
            downloadInFlight.remove(key, mySlot)
        }
    }

    private fun downloadToLocalCache(
        context: Context,
        youtubeKey: String,
        remoteUrl: String,
        maxBytes: Long = MAX_VIDEO_FILE_BYTES
    ): File? {
        val target = videoCacheFile(context, youtubeKey)
        val part = File(target.parentFile, "${target.name}.part")
        val deadline = System.currentTimeMillis() + DOWNLOAD_DEADLINE_MS
        var currentUrl = remoteUrl
        var redirects = 0
        while (redirects <= 5 && System.currentTimeMillis() < deadline) {
            var conn: HttpURLConnection? = null
            val auth = streamAuthCache[remoteUrl]
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", auth?.userAgent?.ifBlank { DOWNLOAD_UA } ?: DOWNLOAD_UA)
                    setRequestProperty("Accept", "*/*")
                    if (auth != null && currentUrl.contains("omdown.site", ignoreCase = true)) {
                        if (auth.cookieHeader.isNotBlank()) setRequestProperty("Cookie", auth.cookieHeader)
                        if (auth.referer.isNotBlank()) setRequestProperty("Referer", auth.referer)
                    } else if (currentUrl.contains("googlevideo.com", ignoreCase = true)) {
                        setRequestProperty("Origin", "https://www.youtube.com")
                        setRequestProperty("Referer", "https://www.youtube.com/")
                    }
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location").orEmpty().trim()
                    if (loc.isBlank()) return null
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    redirects++
                    continue
                }
                if (code !in 200..299) {
                    Log.w(TAG, "MP4 download HTTP $code for $youtubeKey")
                    return null
                }
                val ct = conn.contentType.orEmpty().lowercase()
                if (ct.contains("text/html") || ct.contains("application/json")) {
                    Log.w(TAG, "MP4 download returned non-video Content-Type: $ct for $youtubeKey")
                    return null
                }
                val len = conn.contentLengthLong
                if (len > maxBytes) {
                    Log.w(TAG, "MP4 too large ($len bytes) for $youtubeKey")
                    return null
                }
                if (len in 1L until MIN_VIDEO_FILE_BYTES) {
                    Log.w(TAG, "MP4 too small ($len bytes) for $youtubeKey")
                    return null
                }
                var total = 0L
                val headBuf = ByteArray(48)
                var headLen = 0
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            if (System.currentTimeMillis() >= deadline) {
                                Log.w(TAG, "MP4 download deadline exceeded for $youtubeKey")
                                try { part.delete() } catch (_: Throwable) {}
                                return null
                            }
                            val n = input.read(buf)
                            if (n <= 0) break
                            if (headLen < headBuf.size) {
                                val take = minOf(n, headBuf.size - headLen)
                                System.arraycopy(buf, 0, headBuf, headLen, take)
                                headLen += take
                            }
                            total += n
                            if (total > MAX_VIDEO_FILE_BYTES) {
                                Log.w(TAG, "MP4 exceeded max size during stream for $youtubeKey")
                                try { part.delete() } catch (_: Throwable) {}
                                return null
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                if (total < MIN_VIDEO_FILE_BYTES || !isValidMp4Header(headBuf, headLen)) {
                    Log.w(TAG, "Invalid MP4 downloaded ($total bytes) for $youtubeKey")
                    try { part.delete() } catch (_: Throwable) {}
                    return null
                }
                if (isAv1FtypHeader(headBuf, headLen) && !hasHardwareAv1Decoder()) {
                    Log.w(TAG, "Downloaded MP4 for $youtubeKey uses AV1 (av01) on device without HW AV1 decoder")
                }
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }
                target.setLastModified(System.currentTimeMillis())
                Log.d(TAG, "Buffered trailer $youtubeKey (${total / 1024} KB)")
                return target
            } catch (t: Throwable) {
                Log.w(TAG, "MP4 download error for $youtubeKey: ${t.javaClass.simpleName}: ${t.message}")
                try { part.delete() } catch (_: Throwable) {}
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    fun resolve(context: Context, youtubeKey: String): String? {
        return resolveWithLoader(context, youtubeKey) { key ->
            val startedMs = System.currentTimeMillis()
            val winnerSrc = AtomicReference<String>("")

            // 1. FAST PROXY FALLBACK (runs on device IP, universal H.264 480p/720p): omdown.site
            if (System.currentTimeMillis() >= omdownCooldownUntil && !isOmdownStalledForKey(key, System.currentTimeMillis())) {
                val omUrl = resolveViaOmdown(key, context)
                if (!omUrl.isNullOrBlank()) {
                    Log.d(TAG, "Resolved $key via omdown in ${System.currentTimeMillis() - startedMs}ms")
                    return@resolveWithLoader omUrl
                }
            }

            // 2. On-device fallback (zero API limits, residential Wi-Fi IP): NewPipeExtractor v0.26.5
            if (!NewPipeTrailerExtractor.isCoolingDown()) {
                val npUrl = NewPipeTrailerExtractor.extractBestUrl(key)
                if (!npUrl.isNullOrBlank()) {
                    Log.d(TAG, "Resolved $key via newpipe in ${System.currentTimeMillis() - startedMs}ms")
                    return@resolveWithLoader npUrl
                }
            }

            // 2. Fallbacks when omdown fails or is cooling down
            val now = System.currentTimeMillis()
            val av1Cap = checkAv1DecoderCapability()
            val hwAv1 = av1Cap == 2
            val winner = AtomicReference<String?>(null)
            val tasks = mutableListOf<Pair<String, () -> String?>>()

            if (hwAv1 && now >= primaryCooldownUntil) {
                tasks.add("ytdlpyton" to {
                    val (code, url) = resolveViaYtdlPyton(key)
                    if (url.isNullOrBlank() && (code == 429 || code == 503 || code == 403)) {
                        primaryCooldownUntil = System.currentTimeMillis() + 2 * 60_000L
                        Log.w(TAG, "ytdlpyton HTTP $code cooldown set for $key")
                    }
                    url
                })
            } else if (!hwAv1 && now >= yttCooldownUntil) {
                // Live-verified universal H.264 (avc1) MP4 fallback
                tasks.add("youtubetoolkit" to { resolveViaYouTubeToolkit(key, "video:720") })
            }

            // Custom user API URL if configured
            val customBase = AppSettings.trailerApiUrl(context)
            if (customBase.isNotBlank()) {
                tasks.add("custom" to { resolveWithBase(customBase, key) })
            }

            var found: String? = null
            if (tasks.isNotEmpty()) {
                val winLatch = CountDownLatch(1)
                val remaining = AtomicInteger(tasks.size)
                for ((src, task) in tasks) {
                    raceExecutor.execute {
                        try {
                            if (winner.get() != null) return@execute
                            val u = task()
                            if (!u.isNullOrBlank() && winner.compareAndSet(null, u)) {
                                winnerSrc.set(src)
                                winLatch.countDown()
                            }
                        } finally {
                            if (remaining.decrementAndGet() == 0) {
                                winLatch.countDown()
                            }
                        }
                    }
                }
                try {
                    winLatch.await(RACE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                found = winner.get()
            }

            // Last-resort fallback when fallback race missed
            if (found.isNullOrBlank()) {
                if (hwAv1 && System.currentTimeMillis() >= yttCooldownUntil) {
                    found = resolveViaYouTubeToolkit(key, "video:720")
                    if (!found.isNullOrBlank()) winnerSrc.set("youtubetoolkit-fallback")
                } else if (!hwAv1 && av1Cap == 1 && System.currentTimeMillis() >= primaryCooldownUntil) {
                    val (code, url) = resolveViaYtdlPyton(key)
                    if (url.isNullOrBlank() && (code == 429 || code == 503 || code == 403)) {
                        primaryCooldownUntil = System.currentTimeMillis() + 2 * 60_000L
                    }
                    found = url
                    if (!found.isNullOrBlank()) winnerSrc.set("ytdlpyton-sw-av1-fallback")
                }
            }
            val elapsed = System.currentTimeMillis() - startedMs
            if (!found.isNullOrBlank()) {
                Log.d(TAG, "Resolved $key via ${winnerSrc.get()} in ${elapsed}ms")
            } else {
                Log.w(TAG, "Failed to resolve trailer $key after ${elapsed}ms (av1Cap=$av1Cap)")
            }
            found
        }
    }

    fun resolveViaOmdown(youtubeKey: String, context: Context? = null): String? {
        val watchUrl = "https://www.youtube.com/watch?v=$youtubeKey"
        // Serialize & pace omdown POSTs (max 1 in-flight + 350ms gap) to avoid burst throttling!
        synchronized(omdownLock) {
            if (System.currentTimeMillis() < omdownCooldownUntil) return null
            val waitMs = OMDOWN_MIN_GAP_MS - (System.currentTimeMillis() - lastOmdownPostMs)
            if (waitMs > 0) {
                try { Thread.sleep(waitMs) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return null
                }
            }
            for (attempt in 0..1) {
                val session = getOrInitOmdownSession(forceRefresh = attempt > 0, context = context) ?: return null
                var conn: HttpURLConnection? = null
                lastOmdownPostMs = System.currentTimeMillis()
                try {
                val payload = org.json.JSONArray()
                    .put(watchUrl)
                    .put("YouTube")
                    .put("id")
                    .toString()
                conn = (URL(OMDOWN_PAGE_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 4_000
                    readTimeout = 5_500
                    setRequestProperty("User-Agent", OMDOWN_UA)
                    setRequestProperty("Accept", "text/x-component")
                    setRequestProperty("Next-Action", session.actionHash)
                    setRequestProperty("Content-Type", "text/plain;charset=UTF-8")
                    setRequestProperty("Cookie", session.cookieHeader)
                    setRequestProperty("Origin", OMDOWN_BASE_URL)
                    setRequestProperty("Referer", OMDOWN_PAGE_URL)
                    setRequestProperty("Next-Router-State-Tree", URLEncoder.encode(OMDOWN_ROUTER_TREE, "UTF-8"))
                    if (session.deploymentId.isNotBlank()) {
                        setRequestProperty("x-deployment-id", session.deploymentId)
                    }
                    setRequestProperty("sec-fetch-dest", "empty")
                    setRequestProperty("sec-fetch-mode", "cors")
                    setRequestProperty("sec-fetch-site", "same-origin")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
                val code = conn.responseCode
                if (code == 429 || code == 503) {
                    omdownCooldownUntil = System.currentTimeMillis() + OMDOWN_COOLDOWN_MS
                    Log.w(TAG, "omdown HTTP $code cooldown set for 2m")
                    return null
                }
                if (code == 404 || code == 403 || code == 401) {
                    Log.w(TAG, "omdown HTTP $code (attempt $attempt); refreshing session & action hash")
                    cachedOmdownSession = null
                    if (code == 404) {
                        cachedOmdownActionHash = ""
                        try {
                            context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                ?.edit()?.remove(KEY_OMDOWN_ACTION_HASH)?.apply()
                        } catch (_: Throwable) {}
                    }
                    continue
                }
                if (code !in 200..299) {
                    Log.w(TAG, "omdown HTTP $code for $youtubeKey")
                    return null
                }
                val rawFlight = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val streamUrl = parseOmdownStreamUrl(rawFlight)
                if (!streamUrl.isNullOrBlank()) {
                    omdownConsecutiveFails = 0
                    streamAuthCache[streamUrl] = StreamAuth(
                        cookieHeader = session.cookieHeader,
                        referer = OMDOWN_PAGE_URL,
                        userAgent = OMDOWN_UA
                    )
                    return streamUrl
                }
                Log.w(TAG, "omdown returned no playable MP4 for $youtubeKey")
                return null
            } catch (t: Throwable) {
                omdownConsecutiveFails++
                Log.w(TAG, "omdown error for $youtubeKey (fail#$omdownConsecutiveFails): ${t.javaClass.simpleName}: ${t.message}")
                if (omdownConsecutiveFails >= 2) {
                    omdownCooldownUntil = System.currentTimeMillis() + OMDOWN_TIMEOUT_COOLDOWN_MS
                    omdownConsecutiveFails = 0
                    Log.w(TAG, "omdown cooling down 20s after repeated timeouts")
                    return null
                }
                if (attempt == 1) return null
            } finally {
                conn?.disconnect()
            }
            }
        }
        return null
    }

    @Synchronized
    private fun getOrInitOmdownSession(forceRefresh: Boolean, context: Context? = null): OmdownSession? {
        val now = System.currentTimeMillis()
        val existing = cachedOmdownSession
        if (!forceRefresh && existing != null && existing.expiresAt > now && existing.actionHash.isNotBlank()) {
            return existing
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(OMDOWN_PAGE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", OMDOWN_UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7")
            }
            if (conn.responseCode !in 200..299) return null
            val jar = LinkedHashMap<String, String>()
            conn.headerFields?.forEach { (k, vals) ->
                if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
                    vals?.forEach { c ->
                        c.split(',').forEach { part ->
                            val trimmed = part.trim()
                            val eq = trimmed.indexOf('=')
                            if (eq > 0) {
                                val name = trimmed.substring(0, eq).trim()
                                val value = trimmed.substring(eq + 1).substringBefore(';').trim()
                                if (name.isNotBlank() && value.isNotBlank() && name.lowercase() !in OMDOWN_SKIP_COOKIES) {
                                    jar[name] = value
                                }
                            }
                        }
                    }
                }
            }
            if (!jar.containsKey("om_sec")) {
                Log.w(TAG, "omdown session missing om_sec cookie")
                // Keep existing unexpired session instead of throwing away a working cookie!
                return existing?.takeIf { it.expiresAt > now && it.actionHash.isNotBlank() }
            }
            val html = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val deploymentId = OMDOWN_DPL_RE.find(html)?.groupValues?.get(1).orEmpty()
            var actionHash = cachedOmdownActionHash
            if (actionHash.isBlank() && !forceRefresh) {
                actionHash = try {
                    context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        ?.getString(KEY_OMDOWN_ACTION_HASH, "").orEmpty()
                } catch (_: Throwable) { "" }
            }
            if (actionHash.isBlank()) {
                val chunks = OMDOWN_CHUNK_RE.findAll(html).map { it.value }.distinct().toList()
                for (chunkPath in chunks) {
                    val jsResp = httpGetResp(
                        "$OMDOWN_BASE_URL$chunkPath",
                        mapOf("User-Agent" to OMDOWN_UA, "Accept" to "*/*"),
                        connectMs = 4_000,
                        readMs = 6_000
                    )
                    val hash = jsResp.body?.let { extractOmdownActionHash(it) }
                    if (!hash.isNullOrBlank()) {
                        actionHash = hash
                        cachedOmdownActionHash = hash
                        try {
                            context?.applicationContext?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                                ?.edit()?.putString(KEY_OMDOWN_ACTION_HASH, hash)?.apply()
                        } catch (_: Throwable) {}
                        break
                    }
                }
            }
            if (actionHash.isBlank()) {
                Log.w(TAG, "omdown resolveMediaAction hash not found")
                return null
            }
            val cookieHeader = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
            val session = OmdownSession(cookieHeader, actionHash, deploymentId, now + SESSION_TTL_MS)
            cachedOmdownSession = session
            session
        } catch (t: Throwable) {
            Log.w(TAG, "omdown initSession failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun extractOmdownActionHash(jsSource: String): String? {
        var fallback: String? = null
        for (m in OMDOWN_ACTION_RE.findAll(jsSource)) {
            val hash = m.groupValues[1]
            val name = m.groupValues[2]
            if (name == "resolveMediaAction") return hash
            if (fallback == null && name.contains("resolveMedia", ignoreCase = true)) fallback = hash
        }
        return fallback
    }

    fun parseOmdownFlight(text: String): Map<String, String> {
        val chunks = LinkedHashMap<String, String>()
        var offset = 0
        val lenTotal = text.length
        while (offset < lenTotal) {
            val colonIdx = text.indexOf(':', offset)
            if (colonIdx == -1) break
            val id = text.substring(offset, colonIdx).trim()
            if (colonIdx + 1 < lenTotal && text[colonIdx + 1] == 'T') {
                val commaIdx = text.indexOf(',', colonIdx + 2)
                if (commaIdx == -1) break
                val hexLen = text.substring(colonIdx + 2, commaIdx)
                val chunkLen = hexLen.toIntOrNull(16) ?: break
                val dataStart = commaIdx + 1
                val dataEnd = (dataStart + chunkLen).coerceAtMost(lenTotal)
                chunks[id] = text.substring(dataStart, dataEnd)
                offset = dataEnd
                while (offset < lenTotal && (text[offset] == '\n' || text[offset] == '\r')) offset++
            } else {
                val newlineIdx = text.indexOf('\n', colonIdx + 1)
                val dataEnd = if (newlineIdx == -1) lenTotal else newlineIdx
                chunks[id] = text.substring(colonIdx + 1, dataEnd).trimEnd('\r')
                offset = if (newlineIdx == -1) lenTotal else newlineIdx + 1
            }
        }
        return chunks
    }

    fun parseOmdownStreamUrl(rawFlight: String): String? {
        if (rawFlight.isBlank() || rawFlight.contains("\"success\":false")) return null
        val chunks = parseOmdownFlight(rawFlight)
        val fm = OMDOWN_FORMATS_RE.find(rawFlight) ?: return null
        val arr = try {
            org.json.JSONArray(fm.groupValues[1])
        } catch (_: Throwable) {
            return null
        }
        var bestUrl: String? = null
        var bestScore = -1
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val kind = obj.optString("kind", "").lowercase()
            if (kind != "video") continue
            val ext = obj.optString("ext", "mp4").lowercase()
            if (ext.isNotBlank() && ext != "mp4") continue
            var sp = obj.optString("downloadUrl", "").trim()
            if (sp.startsWith("$")) {
                val refId = sp.substring(1)
                sp = chunks[refId]?.trim() ?: ""
            }
            if (sp.isBlank() || sp.startsWith("$")) continue
            val fullUrl = when {
                sp.startsWith("/") -> "$OMDOWN_BASE_URL$sp"
                sp.startsWith("http://") || sp.startsWith("https://") -> sp
                else -> continue
            }
            val id = obj.optString("id", "").lowercase()
            val label = obj.optString("label", "").lowercase()
            val q = obj.optString("quality", "").lowercase()
            val tag = "$id $label $q"
            // Prefer lightweight fast H.264 itag 135 (480p — sharp on 765x374 preview, ~55% lighter) -> 136 (720p HD) -> 134 (360p) -> 137 (1080p)
            val score = when {
                tag.contains("135") || tag.contains("480") -> 100
                tag.contains("136") || tag.contains("720") -> 95
                tag.contains("134") || tag.contains("360") -> 80
                tag.contains("137") || tag.contains("1080") -> 60
                tag.contains("240") -> 40
                else -> 30
            }
            if (score > bestScore) {
                bestScore = score
                bestUrl = fullUrl
            }
        }
        return bestUrl
    }

    internal fun resolveWithLoader(
        context: Context,
        youtubeKey: String,
        loader: (String) -> String?
    ): String? {
        val key = youtubeKey.trim()
        if (key.isBlank()) return null
        ensureDiskLoaded(context)
        val cacheKey = "mp4|$key"
        val now = System.currentTimeMillis()
        cache[cacheKey]?.let { if (it.expiresAt > now) return it.mp4Url }

        val mySlot = InFlightSlot()
        val existingSlot = inFlight.putIfAbsent(key, mySlot)
        if (existingSlot != null) {
            return try {
                existingSlot.latch.await(45L, TimeUnit.SECONDS)
                existingSlot.result
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }

        var found: String? = null
        try {
            // Double-check cache in case a previous worker finished just before putIfAbsent
            cache[cacheKey]?.let { if (it.expiresAt > System.currentTimeMillis()) return it.mp4Url }

            found = loader(key)
            val saveNow = System.currentTimeMillis()
            val expiresAt = if (found != null) extractExpiryMs(found, saveNow) else saveNow + MISS_TTL_MS
            val entry = CacheEntry(expiresAt, found)
            cache[cacheKey] = entry
            persistEntry(context, cacheKey, entry)
            return found
        } finally {
            mySlot.result = found ?: cache[cacheKey]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.mp4Url
            mySlot.latch.countDown()
            inFlight.remove(key, mySlot)
        }
    }

    private fun resolveViaYtdlPyton(youtubeKey: String): Pair<Int, String?> {
        if (AppSettings.DEFAULT_YTDLP_API_KEY.isBlank()) return 401 to null
        val watchUrl = URLEncoder.encode("https://www.youtube.com/watch?v=$youtubeKey", "UTF-8")
        val endpoint = "${AppSettings.DEFAULT_YTDLP_API_URL}?url=$watchUrl&resolution=720&mode=url"
        val resp = httpGetResp(
            endpoint,
            mapOf(
                "accept" to "*/*",
                "X-API-Key" to AppSettings.DEFAULT_YTDLP_API_KEY
            ),
            connectMs = 4_000,
            readMs = 12_000
        )
        val parsed = resp.body?.let { parseMp4UrlFromJson(it) }
        return resp.code to parsed
    }

    fun resolveWithBase(baseUrl: String, youtubeKey: String): String? {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || youtubeKey.isBlank()) return null
        val encoded = URLEncoder.encode(youtubeKey, "UTF-8")
        val candidates = listOf(
            "$base/api/v1/videos/$encoded",
            "$base/streams/$encoded",
            if (base.contains("?")) "$base&id=$encoded" else "$base?id=$encoded"
        )
        for (url in candidates) {
            val resp = httpGetResp(url)
            val parsed = resp.body?.let { parseMp4UrlFromJson(it) }
            if (!parsed.isNullOrBlank()) return parsed
        }
        return null
    }

    fun resolveViaYouTubeToolkit(youtubeKey: String, mode: String = "video:720"): String? {
        val watchUrl = "https://www.youtube.com/watch?v=$youtubeKey"
        for (attempt in 0..1) {
            val session = getOrInitYttSession(forceRefresh = attempt > 0) ?: return null
            val analyzeBody = JSONObject()
                .put("url", watchUrl)
                .put("download_api", session.downloadApi)
                .toString()
            val analyzeResp = httpPostJson(session.analyzeUrl, analyzeBody, session)
            if (analyzeResp == null) {
                cachedYttSession = null
                continue
            }
            val data = try {
                JSONObject(analyzeResp).optJSONObject("data")
            } catch (_: Throwable) {
                null
            } ?: continue

            val videoId = data.optString("video_id", youtubeKey).ifBlank { youtubeKey }
            val title = data.optString("title", "trailer")
            val resolveBody = JSONObject()
                .put("video_id", videoId)
                .put("download_mode", mode)
                .put("download_api", session.downloadApi)
                .put("title", title)
                .put("status_url", JSONObject.NULL)
                .toString()
            val resolveResp = httpPostJson(session.resolveUrl, resolveBody, session) ?: continue
            val dlUrl = parseYouTubeToolkitResolve(resolveResp)
            if (!dlUrl.isNullOrBlank()) return dlUrl
        }
        return null
    }

    fun parseYouTubeToolkitConfig(html: String): Pair<String, String>? {
        val re = Regex("""(\{"tool":\{[\s\S]*?"routes":\{[^}]+\}\})""")
        val m = re.find(html) ?: return null
        return try {
            val cfg = JSONObject(m.groupValues[1])
            val csrf = cfg.optString("csrf", "")
            val routes = cfg.optJSONObject("routes") ?: return null
            if (csrf.isBlank() || routes.optString("analyze").isBlank() || routes.optString("resolve").isBlank()) null
            else csrf to m.groupValues[1]
        } catch (_: Throwable) {
            null
        }
    }

    fun parseYouTubeToolkitResolve(jsonStr: String): String? {
        return try {
            val root = JSONObject(jsonStr)
            val data = root.optJSONObject("data") ?: return null
            val u = data.optString("download_url", "").trim()
            if (u.startsWith("http://") || u.startsWith("https://")) u else null
        } catch (_: Throwable) {
            null
        }
    }

    @Synchronized
    private fun getOrInitYttSession(forceRefresh: Boolean): YttSession? {
        val now = System.currentTimeMillis()
        val existing = cachedYttSession
        if (!forceRefresh && existing != null && existing.expiresAt > now) {
            return existing
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(YTT_PAGE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", YTT_UA)
            }
            if (conn.responseCode !in 200..299) return null
            val cookies = mutableListOf<String>()
            conn.headerFields?.forEach { (k, vals) ->
                if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
                    vals?.forEach { c ->
                        val kv = c.substringBefore(';').trim()
                        if (kv.contains("=")) cookies.add(kv)
                    }
                }
            }
            val html = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val (_, cfgJson) = parseYouTubeToolkitConfig(html) ?: return null
            val cfg = JSONObject(cfgJson)
            val routes = cfg.getJSONObject("routes")
            val session = YttSession(
                csrf = cfg.getString("csrf"),
                downloadApi = cfg.optJSONObject("tool")?.optString("download_api", "video_fast").orEmpty().ifBlank { "video_fast" },
                analyzeUrl = routes.getString("analyze"),
                resolveUrl = routes.getString("resolve"),
                cookieHeader = cookies.joinToString("; "),
                expiresAt = now + SESSION_TTL_MS
            )
            cachedYttSession = session
            session
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    fun parseMp4UrlFromJson(jsonStr: String): String? {
        val root = try {
            JSONObject(jsonStr)
        } catch (_: Throwable) {
            return null
        }

        // 1. Direct fields (ytdlpyton download_url + custom JSON url/mp4/previewUrl)
        for (k in listOf("download_url", "previewUrl", "mp4", "url")) {
            val direct = root.optString(k, "").trim()
            if (direct.startsWith("http://") || direct.startsWith("https://")) {
                return direct
            }
        }

        // 2. YouTubeToolkit nested data.download_url
        parseYouTubeToolkitResolve(jsonStr)?.let { return it }

        // 3. Invidious formatStreams[]
        root.optJSONArray("formatStreams")?.let { arr ->
            var bestUrl: String? = null
            var bestScore = -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url", "").trim()
                val type = o.optString("type", "").lowercase()
                val container = o.optString("container", "").lowercase()
                val quality = o.optString("qualityLabel", o.optString("quality", "")).lowercase()
                if (!u.startsWith("http")) continue
                val isMp4 = container.contains("mp4") || type.contains("video/mp4")
                if (!isMp4) continue
                val score = when {
                    quality.contains("720") -> 100
                    quality.contains("480") -> 80
                    quality.contains("360") -> 60
                    quality.contains("1080") -> 50
                    else -> 40
                }
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = u
                }
            }
            if (bestUrl != null) return bestUrl
        }

        // 4. Piped videoStreams[] (skip videoOnly == true so audio is always present)
        root.optJSONArray("videoStreams")?.let { arr ->
            var bestUrl: String? = null
            var bestScore = -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optBoolean("videoOnly", true)) continue
                val u = o.optString("url", "").trim()
                val fmt = o.optString("format", "").lowercase()
                val quality = o.optString("quality", "").lowercase()
                if (!u.startsWith("http")) continue
                if (!fmt.contains("mpeg") && !fmt.contains("mp4")) continue
                val score = when {
                    quality.contains("720") -> 100
                    quality.contains("480") -> 80
                    quality.contains("360") -> 60
                    quality.contains("1080") -> 50
                    else -> 40
                }
                if (score > bestScore) {
                    bestScore = score
                    bestUrl = u
                }
            }
            if (bestUrl != null) return bestUrl
        }

        return null
    }

    private fun httpGetResp(
        urlStr: String,
        headers: Map<String, String> = emptyMap(),
        connectMs: Int = 5_000,
        readMs: Int = 8_000
    ): HttpResp {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = connectMs
                readTimeout = readMs
                setRequestProperty("Accept", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code !in 200..299) return HttpResp(code, null)
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            HttpResp(code, body)
        } catch (_: Throwable) {
            HttpResp(-1, null)
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPostJson(urlStr: String, body: String, session: YttSession): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8_000
                readTimeout = 26_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-CSRF-TOKEN", session.csrf)
                if (session.cookieHeader.isNotBlank()) setRequestProperty("Cookie", session.cookieHeader)
                setRequestProperty("Origin", YTT_ORIGIN)
                setRequestProperty("Referer", YTT_PAGE_URL)
                setRequestProperty("User-Agent", YTT_UA)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val code = conn.responseCode
            if (code == 429) {
                yttCooldownUntil = System.currentTimeMillis() + YTT_429_COOLDOWN_MS
                Log.w(TAG, "YouTubeToolkit HTTP 429 daily limit; cooling down 30m")
                return null
            }
            if (code !in 200..299) return null
            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
