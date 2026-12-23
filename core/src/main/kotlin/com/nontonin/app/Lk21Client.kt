package com.nontonin.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

object Lk21Client {
    @Volatile
    var BASE_URL = "https://lk21.de"
    @Volatile
    var SERIES_BASE_URL = "https://tv1.nontondrama.vip"
    private const val DEFAULT_SEARCH_URL = "https://gudangvape.com/"
    private const val DEFAULT_THUMB_URL = "https://poster.assetsy.de/wp-content/uploads/"
    private const val CATALOG_TTL_MS = 5 * 60_000L
    private const val DETAIL_TTL_MS = 10 * 60_000L
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private val FALLBACK_MIRRORS = listOf(
        "https://lk21.de",
        "https://tv.lk21official.dev"
    )
    private val STALE_LK21_HOST_RE = Regex("""^https?://tv\d*\.lk21official\.cc(?=/|$)""", RegexOption.IGNORE_CASE)
    private val STALE_DRAMA_HOST_RE = Regex("""^https?://tv\d*\.nontondrama\.vip(?=/|$)""", RegexOption.IGNORE_CASE)
    @Volatile private var resolvedSeriesOrigin: String? = null
    @Volatile private var seriesResolvedAt: Long = 0L

    const val API_MODE_DIRECT = "direct"
    const val API_MODE_WORKER = "worker"
    const val API_MODE_REST = "rest"
    const val DEFAULT_LK21_BASE_URL = "https://lk21.de"
    const val DEFAULT_SERIES_BASE_URL = "https://drama.mu"

    @Volatile
    private var apiMode: String = API_MODE_DIRECT
    @Volatile
    private var configuredBaseUrl: String = DEFAULT_LK21_BASE_URL
    @Volatile
    private var configuredSeriesUrl: String = DEFAULT_SERIES_BASE_URL
    @Volatile
    private var customApiUrl: String = ""
    @Volatile
    private var apiBridgeToken: String = ""
    @Volatile
    private var resolvedMirrorOrigin: String? = null
    @Volatile
    private var mirrorResolvedAt: Long = 0L
    @Volatile
    private var sessionUserAgent: String = UA
    @Volatile
    private var lastBlockedUrl: String? = null
    @Volatile
    private var verifiedCookies = ConcurrentHashMap<String, String>()

    fun updateVerifiedSession(finalUrl: String, cookieHeader: String, userAgent: String?) {
        if (!userAgent.isNullOrBlank()) {
            sessionUserAgent = userAgent
        }
        try {
            val uri = URI(finalUrl)
            val host = uri.host
            if (!host.isNullOrBlank() && cookieHeader.isNotBlank()) {
                verifiedCookies[host.lowercase()] = cookieHeader
            }
            if (!uri.scheme.isNullOrBlank() && !host.isNullOrBlank()) {
                val origin = "${uri.scheme}://$host"
                BASE_URL = origin
                resolvedMirrorOrigin = origin
                mirrorResolvedAt = System.currentTimeMillis()
            }
        } catch (_: Exception) {}
        lastBlockedUrl = null
        cache.clear()
    }

    fun consumeBlockedUrl(): String? {
        val u = lastBlockedUrl
        return u
    }

    fun clearBlockedFlag() {
        lastBlockedUrl = null
    }

    fun currentUserAgent(): String = sessionUserAgent

    private fun cookieForUrl(rawUrl: String): String? {
        return try {
            val host = URI(rawUrl).host?.lowercase() ?: return null
            verifiedCookies[host]?.takeIf { it.isNotBlank() }
                ?: NontoninPlatform.cookieProvider(rawUrl).takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    fun configure(
        nextMode: String = API_MODE_DIRECT,
        nextBase: String = DEFAULT_LK21_BASE_URL,
        nextSeries: String = DEFAULT_SERIES_BASE_URL,
        nextApi: String = "",
        nextToken: String = ""
    ) {
        val changed = nextMode != apiMode ||
            nextBase != configuredBaseUrl ||
            nextSeries != configuredSeriesUrl ||
            nextApi != customApiUrl ||
            nextToken != apiBridgeToken
        apiMode = nextMode
        configuredBaseUrl = nextBase
        configuredSeriesUrl = nextSeries
        SERIES_BASE_URL = nextSeries
        customApiUrl = nextApi
        apiBridgeToken = nextToken
        if (changed) {
            resolvedMirrorOrigin = null
            resolvedSeriesOrigin = null
            mirrorResolvedAt = 0L
            searchConfig = null
            cache.clear()
        }
    }

    fun currentApiMode(): String = apiMode

    private fun useWorkerApi(): Boolean =
        apiMode == API_MODE_WORKER && customApiUrl.isNotBlank()

    private fun useRestApi(): Boolean =
        apiMode == API_MODE_REST && customApiUrl.isNotBlank()

    private fun resolveMirrorOrigin(): String {
        val now = System.currentTimeMillis()
        val cached = resolvedMirrorOrigin
        if (!cached.isNullOrBlank() && now - mirrorResolvedAt < 20 * 60_000L) {
            return cached
        }
        val candidates = (listOf(configuredBaseUrl) + FALLBACK_MIRRORS).distinct()
        for (candidate in candidates) {
            val clean = candidate.trimEnd('/')
            var conn: HttpURLConnection? = null
            try {
                conn = NontoninPlatform.connectionOpener("$clean/").apply {
                    instanceFollowRedirects = false
                    requestMethod = "HEAD"
                    connectTimeout = 5_000
                    readTimeout = 6_000
                    setRequestProperty("User-Agent", UA)
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        val target = resolveUrl("$clean/", loc)
                        val uri = URI(target)
                        if (uri.scheme != null && uri.host != null) {
                            val origin = "${uri.scheme}://${uri.host}"
                            BASE_URL = origin
                            resolvedMirrorOrigin = origin
                            mirrorResolvedAt = now
                            return origin
                        }
                    }
                } else if (code in 200..299) {
                    BASE_URL = clean
                    resolvedMirrorOrigin = clean
                    mirrorResolvedAt = now
                    return clean
                }
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }
        return BASE_URL
    }

    private fun resolveSeriesOrigin(): String {
        val now = System.currentTimeMillis()
        val cached = resolvedSeriesOrigin
        if (!cached.isNullOrBlank() && now - seriesResolvedAt < 20 * 60_000L) {
            return cached
        }
        val candidates = listOf(configuredSeriesUrl, DEFAULT_SERIES_BASE_URL, "https://tv.nontondrama.vip", "https://tv1.nontondrama.vip").distinct()
        for (candidate in candidates) {
            var current = candidate.trimEnd('/') + "/"
            for (hop in 0 until 5) {
                var conn: HttpURLConnection? = null
                try {
                    conn = NontoninPlatform.connectionOpener(current).apply {
                        instanceFollowRedirects = false
                        requestMethod = "HEAD"
                        connectTimeout = 5_000
                        readTimeout = 6_000
                        setRequestProperty("User-Agent", UA)
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")
                        if (!loc.isNullOrBlank()) {
                            current = resolveUrl(current, loc)
                            continue
                        }
                        break
                    } else if (code in 200..299) {
                        val uri = URI(current)
                        if (uri.scheme != null && uri.host != null) {
                            val origin = "${uri.scheme}://${uri.host}"
                            SERIES_BASE_URL = origin
                            resolvedSeriesOrigin = origin
                            seriesResolvedAt = now
                            return origin
                        }
                        break
                    }
                    break
                } catch (_: Exception) {
                    break
                } finally {
                    conn?.disconnect()
                }
            }
        }
        return SERIES_BASE_URL
    }

    fun testConnection(): Pair<Boolean, String> {
        return try {
            when {
                useWorkerApi() -> {
                    val (body, _) = httpGetApi("$customApiUrl/health")
                        ?: httpGetApi("$customApiUrl/api/home")
                        ?: return false to "Tidak dapat terhubung ke server katalog."
                    val ok = body.contains("ok", true) || body.contains("categories", true) || body.contains("hero", true)
                    if (ok) true to "Terhubung ke server katalog"
                    else false to "Respons tidak dikenal dari server"
                }
                useRestApi() -> {
                    val (body, _) = httpGetApi("$customApiUrl/popular/movies?page=1")
                        ?: httpGetApi("$customApiUrl/movies?page=1")
                        ?: return false to "Tidak dapat terhubung ke server katalog."
                    val ok = body.trimStart().startsWith("[") || body.contains("title", true)
                    if (ok) true to "Terhubung ke server katalog"
                    else false to "Respons JSON tidak valid dari server"
                }
                else -> {
                    val origin = resolveMirrorOrigin()
                    val code = probeStatus("$origin/")
                    when {
                        code in 200..399 -> true to "Server aktif (HTTP $code)"
                        code == 403 -> false to "Server membalas HTTP 403 (proteksi akses)."
                        code > 0 -> false to "Server membalas HTTP $code"
                        else -> false to "Gagal terhubung ke server katalog."
                    }
                }
            }
        } catch (e: Exception) {
            false to "Error: ${e.message ?: "unknown"}"
        }
    }

    private fun probeStatus(url: String): Int {
        var conn: HttpURLConnection? = null
        return try {
            conn = NontoninPlatform.connectionOpener(url).apply {
                instanceFollowRedirects = true
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", UA)
            }
            conn.responseCode
        } catch (_: Exception) {
            -1
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpGetApi(url: String): Pair<String, String>? {
        val headers = if (apiBridgeToken.isNotBlank()) {
            mapOf("X-Bridge-Token" to apiBridgeToken)
        } else {
            emptyMap()
        }
        val finalUrl = if (apiBridgeToken.isNotBlank() && url.contains("/api/") && !url.contains("token=")) {
            val sep = if (url.contains("?")) "&" else "?"
            "$url${sep}token=${URLEncoder.encode(apiBridgeToken, "UTF-8")}"
        } else url
        return httpGet(finalUrl, extraHeaders = headers)
    }

    private data class CacheEntry(val expiresAt: Long, val value: Any)

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val attrRegexCache = ConcurrentHashMap<String, Regex>()
    val executor = ThreadPoolExecutor(
        8,
        24,
        30L,
        TimeUnit.SECONDS,
        LinkedBlockingQueue(128),
        ThreadPoolExecutor.CallerRunsPolicy()
    ).apply {
        allowCoreThreadTimeOut(true)
    }

    @Volatile
    private var searchConfig: Pair<String, String>? = null

    private val ARTICLE_RE = Regex(
        """<article\b[^>]*>(.*?)</article>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val HREF_RE = Regex("""<a\b[^>]*href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TITLE_H3_RE = Regex("""<h3\b[^>]*class=["'][^"']*poster-title[^"']*["'][^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG_RE = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val SOURCE_JPEG_RE = Regex("""<source\b[^>]*type=["']image/jpe?g["'][^>]*\b(?:data-srcset|srcset)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val SOURCE_ANY_RE = Regex("""<source\b[^>]*\b(?:data-srcset|srcset)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val RATING_RE = Regex("""<span\b[^>]*class=["'][^"']*rating[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val YEAR_RE = Regex("""<span\b[^>]*class=["'][^"']*year[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val LABEL_RE = Regex("""<span\b[^>]*class=["'][^"']*label[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val DURATION_RE = Regex("""<span\b[^>]*class=["'][^"']*duration[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EPISODE_SPAN_RE = Regex("""<span\b[^>]*class=["'][^"']*episode[^"']*["']""", RegexOption.IGNORE_CASE)
    private val GENRE_LINK_RE = Regex("""<a\b[^>]*href=["']([^"']*/genre/[^"'/?#]+/?)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val COUNTRY_LINK_RE = Regex("""<a\b[^>]*href=["']([^"']*/country/[^"'/?#]+/?)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val YEAR_LINK_RE = Regex("""<a\b[^>]*href=["']([^"']*/year/\d{4}/?)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    val FALLBACK_GENRES: List<GenreItem> = listOf(
        "Action" to "action",
        "Adventure" to "adventure",
        "Animation" to "animation",
        "Biography" to "biography",
        "Comedy" to "comedy",
        "Crime" to "crime",
        "Documentary" to "documentary",
        "Drama" to "drama",
        "Family" to "family",
        "Fantasy" to "fantasy",
        "History" to "history",
        "Horror" to "horror",
        "Music" to "music",
        "Mystery" to "mystery",
        "Romance" to "romance",
        "Sci-Fi" to "sci-fi",
        "Sport" to "sport",
        "Thriller" to "thriller",
        "War" to "war",
        "Western" to "western"
    ).map { (n, s) -> GenreItem(n, "/genre/$s") }

    val FALLBACK_COUNTRIES: List<GenreItem> = listOf(
        "Indonesia" to "indonesia",
        "USA" to "usa",
        "South Korea" to "south-korea",
        "Japan" to "japan",
        "China" to "china",
        "Thailand" to "thailand",
        "India" to "india",
        "United Kingdom" to "uk",
        "France" to "france",
        "Germany" to "germany",
        "Italy" to "italy",
        "Spain" to "spain",
        "Hong Kong" to "hong-kong",
        "Taiwan" to "taiwan",
        "Philippines" to "philippines",
        "Malaysia" to "malaysia",
        "Mexico" to "mexico",
        "Romania" to "romania",
        "Russia" to "russia",
        "Canada" to "canada",
        "Australia" to "australia"
    ).map { (n, s) -> GenreItem(n, "/country/$s") }

    val FALLBACK_YEARS: List<GenreItem> = (2026 downTo 2000).map { y ->
        GenreItem(y.toString(), "/year/$y")
    }

    private val JUNK_FILTER_NAMES = setOf(
        "all", "semua", "more", "lainnya", "home", "genre", "genres",
        "country", "negara", "year", "tahun", "series", "film", "movie",
        "movies", "streaming", "terbaru", "populer", "popular", "faq"
    )

    fun normalizeFilterPath(rawHref: String): String {
        val trimmed = rawHref.trim()
        if (trimmed.isEmpty()) return ""
        val pathOnly = try {
            if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                URI(trimmed).path.orEmpty()
            } else {
                trimmed.substringBefore('?').substringBefore('#')
            }
        } catch (_: Throwable) {
            trimmed.substringBefore('?').substringBefore('#')
        }
        val withSlash = if (pathOnly.startsWith("/")) pathOnly else "/$pathOnly"
        return withSlash.trimEnd('/').lowercase()
    }

    fun cleanAndMergeFilters(
        live: List<GenreItem>,
        fallback: List<GenreItem>,
        kind: String
    ): List<GenreItem> {
        val byPath = LinkedHashMap<String, GenreItem>()
        fun accept(item: GenreItem) {
            val normPath = normalizeFilterPath(item.url)
            val name = item.name.trim()
            if (normPath.isBlank() || name.isBlank()) return
            if (kind == "years") {
                val yr = Regex("""\b(19[5-9]\d|20[0-3]\d)\b""").find(normPath)?.value
                    ?: Regex("""\b(19[5-9]\d|20[0-3]\d)\b""").find(name)?.value
                    ?: return
                byPath.putIfAbsent("/year/$yr", GenreItem(yr, "/year/$yr"))
            } else {
                val expectedPrefix = if (kind == "countries") "/country/" else "/genre/"
                if (!normPath.startsWith(expectedPrefix)) return
                if (name.toIntOrNull() != null) return
                if (name.lowercase() in JUNK_FILTER_NAMES) return
                if (name.length > 28) return
                byPath.putIfAbsent(normPath, GenreItem(name, normPath))
            }
        }
        live.forEach(::accept)
        fallback.forEach(::accept)
        return when (kind) {
            "years" -> byPath.values.sortedByDescending { it.name.toIntOrNull() ?: 0 }
            else -> byPath.values.sortedBy { it.name.lowercase() }
        }
    }
    private val SEARCH_ATTR_RE = Regex("""data-search_url=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val THUMB_ATTR_RE = Regex("""data-thumbnail_url=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TITLE_TAG_RE = Regex("""<title>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val H1_RE = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SYNOPSIS_RE = Regex("""<div\b[^>]*class=["'][^"']*(?:synopsis|movie-synopsis)[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val INFOTAG_RE = Regex("""<div\b[^>]*class=["'][^"']*info-tag[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val DETAIL_DIV_RE = Regex("""<div\b[^>]*class=["'][^"']*\bdetail\b[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OG_IMAGE_RE = Regex("""<meta\b[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val SEASON_DATA_RE = Regex("""<script\b[^>]*id=["']season-data["'][^>]*>(.*?)</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val PLAYER_LIST_RE = Regex("""<ul\b[^>]*id=["']player-list["'][^>]*>(.*?)</ul>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val PLAYER_LINK_RE = Regex("""<a\b([^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val MAIN_PLAYER_RE = Regex("""<iframe\b[^>]*id=["']main-player["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val REDIRECT_OPEN_RE = Regex("""<a\b[^>]*id=["']openNow["'][^>]*href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val REDIRECT_DRAMAMU_RE = Regex("""href=["'](https?://[^"']*(?:nontondrama|lk21\.de)[^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TRAILER_BLOCK_RE = Regex("""class=["'][^"']*trailer-(?:series|movie|box)[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TRAILER_YT_EMBED_RE = Regex("""youtube(?:-nocookie)?\.com/embed/([A-Za-z0-9_-]{11})""", RegexOption.IGNORE_CASE)
    private val VIDEONODE_RE = Regex("""https?://(?:[^/]+\.)?videonode\.de/iframe3/([^/]+)/([^/?#]+)""", RegexOption.IGNORE_CASE)
    private val TAG_STRIP_RE = Regex("""<[^>]+>""")

    @Suppress("UNCHECKED_CAST")
    private fun <T> getCached(key: String): T? {
        val e = cache[key] ?: return null
        if (System.currentTimeMillis() > e.expiresAt) {
            cache.remove(key)
            return null
        }
        return e.value as? T
    }

    private fun putCached(key: String, value: Any, ttlMs: Long) {
        if (cache.size > 256) {
            val now = System.currentTimeMillis()
            cache.entries.removeIf { it.value.expiresAt < now }
        }
        cache[key] = CacheEntry(System.currentTimeMillis() + ttlMs, value)
    }

    fun clearCache() {
        cache.clear()
        AnimasuClient.clearCache()
        NontoninPlatform.onClearNetworkCache()
    }

    fun fetchFeatured(): List<MovieItem> {
        getCached<List<MovieItem>>("rec")?.let { return it }
        if (useWorkerApi()) {
            val list = fetchWorkerHome()
            if (list.isNotEmpty()) {
                putCached("rec", list, CATALOG_TTL_MS)
                return list
            }
        }
        if (useRestApi()) {
            val list = fetchRestList("/popular/movies?page=1", isSeriesDefault = false)
                .ifEmpty { fetchRestList("/movies?page=1", isSeriesDefault = false) }
            if (list.isNotEmpty()) {
                putCached("rec", list, CATALOG_TTL_MS)
                return list
            }
        }
        return fetchCatalog("rec", resolveMirrorOrigin())
    }

    fun fetchLatest(page: Int): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        val key = "new:$p"
        getCached<List<MovieItem>>(key)?.let { return it }
        if (useWorkerApi()) {
            val list = fetchWorkerCatalog("/latest", p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val list = fetchRestList("/movies?page=$p", isSeriesDefault = false)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        val base = resolveMirrorOrigin()
        val url = if (p == 1) "$base/latest" else "$base/latest/page/$p"
        return fetchCatalog(key, url)
    }

    fun fetchPopular(page: Int): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        val key = "pop:$p"
        getCached<List<MovieItem>>(key)?.let { return it }
        if (useWorkerApi()) {
            val list = fetchWorkerCatalog("/populer", p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val list = fetchRestList("/popular/movies?page=$p", isSeriesDefault = false)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        val base = resolveMirrorOrigin()
        val url = if (p == 1) "$base/populer" else "$base/populer/page/$p"
        return fetchCatalog(key, url)
    }

    fun fetchSeriesLatest(page: Int): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        val key = "ser_new:$p"
        getCached<List<MovieItem>>(key)?.let { return it }
        if (useWorkerApi()) {
            val list = fetchWorkerCatalog("${SERIES_BASE_URL}/latest", p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val list = fetchRestList("/series?page=$p", isSeriesDefault = true)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        val url = if (p == 1) "$SERIES_BASE_URL/latest" else "$SERIES_BASE_URL/latest/page/$p"
        return fetchCatalog(key, url)
    }

    fun fetchSeriesPopular(page: Int): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        val key = "ser_pop:$p"
        getCached<List<MovieItem>>(key)?.let { return it }
        if (useWorkerApi()) {
            val list = fetchWorkerCatalog("${SERIES_BASE_URL}/populer", p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val list = fetchRestList("/popular/series?page=$p", isSeriesDefault = true)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        val url = if (p == 1) "$SERIES_BASE_URL/populer" else "$SERIES_BASE_URL/populer/page/$p"
        return fetchCatalog(key, url)
    }

    fun fetchGenres(): List<GenreItem> {
        if (useRestApi()) {
            val list = fetchRestFilter("/genres", "/genre")
            if (list.isNotEmpty()) return cleanAndMergeFilters(list, FALLBACK_GENRES, "genres")
        }
        val live = fetchFilterLinks("genres", GENRE_LINK_RE, excludeDigits = true)
        return cleanAndMergeFilters(live, FALLBACK_GENRES, "genres")
    }

    fun fetchCountries(): List<GenreItem> {
        if (useRestApi()) {
            val list = fetchRestFilter("/countries", "/country")
            if (list.isNotEmpty()) return cleanAndMergeFilters(list, FALLBACK_COUNTRIES, "countries")
        }
        val live = fetchFilterLinks("countries", COUNTRY_LINK_RE, excludeDigits = true)
        return cleanAndMergeFilters(live, FALLBACK_COUNTRIES, "countries")
    }

    fun fetchYears(): List<GenreItem> {
        if (useRestApi()) {
            val list = fetchRestFilter("/years", "/year")
            if (list.isNotEmpty()) return cleanAndMergeFilters(list, FALLBACK_YEARS, "years")
        }
        val live = fetchFilterLinks("years", YEAR_LINK_RE, excludeDigits = false)
        return cleanAndMergeFilters(live, FALLBACK_YEARS, "years")
    }

    private fun fetchFilterLinks(cacheKey: String, regex: Regex, excludeDigits: Boolean): List<GenreItem> {
        getCached<List<GenreItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }
        val (html, _) = httpGet(resolveMirrorOrigin()) ?: return emptyList()
        val list = mutableListOf<GenreItem>()
        val seen = HashSet<String>()
        for (m in regex.findAll(html)) {
            val normPath = normalizeFilterPath(m.groupValues[1])
            val name = cleanText(m.groupValues[2])
            if (normPath.isNotEmpty() && name.isNotEmpty() && (!excludeDigits || name.toIntOrNull() == null) && seen.add(normPath)) {
                list.add(GenreItem(name, normPath))
            }
        }
        // Never cache empty list so retries succeed after Cloudflare verify or transient errors!
        if (list.isNotEmpty()) {
            putCached(cacheKey, list, CATALOG_TTL_MS)
        }
        return list
    }

    fun fetchByPath(pathUrl: String, page: Int, seriesMode: Boolean = false): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        val normPath = normalizeFilterPath(pathUrl).ifBlank { pathUrl.trim() }
        val key = "${if (seriesMode) "ser_path" else "path"}:$normPath:$p"
        getCached<List<MovieItem>>(key)?.let { return it }
        if (useWorkerApi()) {
            val workerPath = if (seriesMode && !normPath.startsWith("/series")) "/series$normPath" else normPath
            val list = fetchWorkerCatalog(workerPath, p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val restPath = if (seriesMode) {
                normPath.replace("/genre/", "/series/genres/")
                    .replace("/country/", "/series/countries/")
                    .replace("/year/", "/series/years/")
            } else {
                normPath.replace("/genre/", "/genres/")
                    .replace("/country/", "/countries/")
                    .replace("/year/", "/years/")
            }
            val list = fetchRestList(if (restPath.contains("?")) "$restPath&page=$p" else "$restPath?page=$p", isSeriesDefault = seriesMode)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        val origin = if (seriesMode) resolveSeriesOrigin() else resolveMirrorOrigin()
        val base = resolveUrl(origin, normPath)
        val url = if (p == 1) base else "${base.trimEnd('/')}/page/$p"
        return fetchCatalog(key, url)
    }

    fun fetchGenreMovies(genreUrl: String, page: Int): List<MovieItem> = fetchByPath(genreUrl, page)

    fun search(query: String, page: Int = 1): List<MovieItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val p = page.coerceAtLeast(1)
        val key = "search:${q.lowercase()}:$p"
        getCached<List<MovieItem>>(key)?.let { return it }

        if (useWorkerApi()) {
            val list = fetchWorkerSearch(q, p)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }
        if (useRestApi()) {
            val enc = URLEncoder.encode(q, "UTF-8")
            val list = fetchRestList("/search/$enc?page=$p", isSeriesDefault = false)
            if (list.isNotEmpty()) { putCached(key, list, CATALOG_TTL_MS); return list }
        }

        val (searchUrl, thumbUrl) = getSearchConfig()
        val endpoint = "${searchUrl}search.php?s=${URLEncoder.encode(q, "UTF-8")}&page=$p"
        val (body, _) = httpGet(endpoint, referer = "$BASE_URL/", origin = BASE_URL) ?: return emptyList()

        val root = JSONObject(body)
        if (root.has("error") && root.opt("error") != null && root.optString("error").isNotBlank()) {
            return emptyList()
        }
        val arr = root.optJSONArray("data") ?: root.optJSONArray("items") ?: return emptyList()
        val items = ArrayList<MovieItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            val slug = obj.optString("slug").trim()
            if (title.isEmpty() || slug.isEmpty()) continue
            val poster = obj.optString("poster").trim()
            val season = obj.optInt("season", 0)
            val type = obj.optString("type").trim().lowercase()
            val runtime = obj.optString("runtime").trim()
            val rating = obj.optString("rating").trim().takeIf { it.isNotEmpty() && it != "0" }
            val year = obj.optString("year").trim().takeIf { it.isNotEmpty() && it != "0" }
            val quality = obj.optString("quality").trim().takeIf { it.isNotEmpty() }
            val isSeries = type == "series" || season > 0
            val duration = if (season > 0) "S.$season" else runtime.takeIf { it.isNotEmpty() }
            items.add(
                MovieItem(
                    title = title,
                    link = resolveUrl(BASE_URL, "/" + slug.trimStart('/')),
                    thumbnail = if (poster.isNotEmpty()) resolveUrl(thumbUrl, poster) else null,
                    rating = rating,
                    year = year,
                    quality = quality,
                    duration = duration,
                    isSeries = isSeries
                )
            )
        }
        putCached(key, items, CATALOG_TTL_MS)
        return items
    }

    fun searchAll(query: String, page: Int = 1): List<MovieItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        var lkItems = emptyList<MovieItem>()
        var aniItems = emptyList<MovieItem>()
        var idResult = IdMoviesClient.SearchResult(emptyList())
        val latch = CountDownLatch(3)
        executor.execute {
            try { lkItems = search(q, page) } finally { latch.countDown() }
        }
        executor.execute {
            try { aniItems = AnimasuClient.search(q, page) } finally { latch.countDown() }
        }
        executor.execute {
            try { idResult = IdMoviesClient.searchSmart(q, page) } finally { latch.countDown() }
        }
        latch.await(12, TimeUnit.SECONDS)

        // Smart typo & actor/director expansion (e.g. "Joko answar" -> "Pengepungan di Bukit Duri", "Siksa Kubur", ...)
        // Automatically queries LK21 + Animasu for exact titles suggested by the Worker TMDB resolver!
        val extraLk = ArrayList<MovieItem>()
        val extraAni = ArrayList<MovieItem>()
        fun normTitle(s: String): String =
            s.lowercase().replace(Regex("""\(\d{4}\)"""), "").replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        fun matchesTarget(target: String, candidate: String): Boolean {
            val tn = normTitle(target)
            val cn = normTitle(candidate)
            if (tn.length < 2 || cn.length < 2) return false
            if (cn.contains(tn) || tn.contains(cn)) return true
            val tToks = tn.split(" ").filter { it.length >= 3 }
            if (tToks.isEmpty()) return false
            val cToks = cn.split(" ").toSet()
            val matched = tToks.count { tok -> tok in cToks || cToks.any { it.contains(tok) } }
            return matched.toFloat() / tToks.size >= 0.6f
        }
        if (page == 1 && idResult.suggestedTitles.isNotEmpty() &&
            (lkItems.size < 4 || idResult.personName.isNotEmpty() || idResult.correctedQuery.isNotEmpty())
        ) {
            val expLimit = if (idResult.personName.isNotEmpty()) 8 else 4
            val targets = idResult.suggestedTitles
                .filter { !it.equals(q, ignoreCase = true) }
                .take(expLimit)
            if (targets.isNotEmpty()) {
                val expLatch = CountDownLatch(targets.size * 2)
                for (t in targets) {
                    executor.execute {
                        try {
                            val hits = search(t, 1).filter { matchesTarget(t, it.title) }
                            synchronized(extraLk) { extraLk.addAll(hits.take(3)) }
                        } catch (_: Throwable) {} finally { expLatch.countDown() }
                    }
                    executor.execute {
                        try {
                            val hits = AnimasuClient.search(t, 1).filter { matchesTarget(t, it.title) }
                            synchronized(extraAni) { extraAni.addAll(hits.take(2)) }
                        } catch (_: Throwable) {} finally { expLatch.countDown() }
                    }
                }
                expLatch.await(8, TimeUnit.SECONDS)
            }
        }

        // When searching a person (e.g. "Joko Anwar"), drop unrelated raw LK21/Animasu hits that match neither the person nor any suggested credit!
        val relevantTargets = if (idResult.personName.isNotEmpty()) {
            listOf(idResult.personName) + idResult.suggestedTitles
        } else emptyList()
        val filteredLk = if (relevantTargets.isNotEmpty()) {
            lkItems.filter { it -> relevantTargets.any { tgt -> matchesTarget(tgt, it.title) } }
        } else lkItems
        val filteredAni = if (relevantTargets.isNotEmpty()) {
            aniItems.filter { it -> relevantTargets.any { tgt -> matchesTarget(tgt, it.title) } }
        } else aniItems

        val allLk = (filteredLk + extraLk).distinctBy { it.link }
        val allId = idResult.items.distinctBy { it.link }
        val allAni = (filteredAni + extraAni).distinctBy { it.link }

        val merged = ArrayList<MovieItem>(allLk.size + allId.size + allAni.size)
        val seen = HashSet<String>()
        val seenTitleKey = HashSet<String>()
        fun addDedup(it: MovieItem) {
            if (!seen.add(it.link)) return
            val tKey = it.title.lowercase().replace(Regex("""\(\d{4}\)"""), "").replace(Regex("""[^a-z0-9]"""), "")
            val dedupKey = "${if (it.isSeries) "S" else "M"}:$tKey"
            if (tKey.length >= 4 && !seenTitleKey.add(dedupKey)) return
            merged.add(it)
        }
        val maxLen = maxOf(allLk.size, allId.size, allAni.size)
        for (i in 0 until maxLen) {
            allLk.getOrNull(i)?.let(::addDedup)
            allId.getOrNull(i)?.let(::addDedup)
            allAni.getOrNull(i)?.let(::addDedup)
        }
        return merged
    }

    fun getCachedDetail(rawUrl: String): MovieDetail? {
        if (rawUrl.isBlank() || AnimasuClient.isAnimasuUrl(rawUrl)) return null
        return getCached<MovieDetail>("detail:$rawUrl")
    }

    fun fetchDetail(rawUrl: String): MovieDetail? {
        if (AnimasuClient.isAnimasuUrl(rawUrl)) {
            return AnimasuClient.fetchDetail(rawUrl)
        }
        if (IdMoviesClient.isIdMovieUrl(rawUrl)) {
            return IdMoviesClient.fetchDetail(rawUrl)
        }
        val key = "detail:$rawUrl"
        getCached<MovieDetail>(key)?.let { return it }

        if (useWorkerApi()) {
            val d = fetchWorkerDetail(rawUrl)
            if (d != null) { putCached(key, d, DETAIL_TTL_MS); return d }
        }
        if (useRestApi()) {
            val d = fetchRestDetail(rawUrl)
            if (d != null) { putCached(key, d, DETAIL_TTL_MS); return d }
        }

        var targetDetailUrl = rawUrl
        if (STALE_LK21_HOST_RE.containsMatchIn(targetDetailUrl)) {
            val activeOrigin = resolveMirrorOrigin().trimEnd('/')
            if (activeOrigin.startsWith("http") && !targetDetailUrl.startsWith(activeOrigin, ignoreCase = true)) {
                val rewritten = targetDetailUrl.replaceFirst(STALE_LK21_HOST_RE, activeOrigin)
                NontoninPlatform.logW("Lk21Client", "Rewrite stale mirror: $targetDetailUrl -> $rewritten")
                targetDetailUrl = rewritten
            }
        } else if (STALE_DRAMA_HOST_RE.containsMatchIn(targetDetailUrl)) {
            val activeSeries = resolveSeriesOrigin().trimEnd('/')
            if (activeSeries.startsWith("http") && !targetDetailUrl.startsWith(activeSeries, ignoreCase = true)) {
                val rewritten = targetDetailUrl.replaceFirst(STALE_DRAMA_HOST_RE, activeSeries)
                NontoninPlatform.logW("Lk21Client", "Rewrite stale drama mirror: $targetDetailUrl -> $rewritten")
                targetDetailUrl = rewritten
            }
        }
        var (html, finalUrl) = httpGet(targetDetailUrl) ?: return null
        val pageTitle = TITLE_TAG_RE.find(html)?.groupValues?.get(1)?.let(::cleanText) ?: ""
        if (pageTitle.contains("mengalihkan ke nontondrama", ignoreCase = true) || html.contains("id=\"openNow\"")) {
            val nextHref = REDIRECT_OPEN_RE.find(html)?.groupValues?.get(1)
                ?: REDIRECT_DRAMAMU_RE.find(html)?.groupValues?.get(1)
            if (!nextHref.isNullOrBlank()) {
                val nextUrl = resolveUrl(finalUrl, nextHref)
                val nextResp = httpGet(nextUrl, referer = finalUrl)
                if (nextResp != null) {
                    html = nextResp.first
                    finalUrl = nextResp.second
                }
            }
        }

        val title = H1_RE.find(html)?.groupValues?.get(1)?.let(::cleanText)
            ?: TITLE_TAG_RE.find(html)?.groupValues?.get(1)?.let(::cleanText)
            ?: "Untitled"
        val synopsis = SYNOPSIS_RE.find(html)?.groupValues?.get(1)?.let(::cleanText) ?: ""
        val tags = INFOTAG_RE.find(html)?.groupValues?.get(1)?.let { cleanText(it, " · ") } ?: ""
        val details = DETAIL_DIV_RE.find(html)?.groupValues?.get(1)?.let(::cleanText) ?: ""
        val poster = OG_IMAGE_RE.find(html)?.groupValues?.get(1)?.let { resolveUrl(finalUrl, it) }

        val seasons = LinkedHashMap<String, List<EpisodeItem>>()
        var isSeries = false
        val seasonJson = SEASON_DATA_RE.find(html)?.groupValues?.get(1)?.trim()
        if (!seasonJson.isNullOrEmpty()) {
            try {
                val obj = JSONObject(seasonJson)
                isSeries = true
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val sKey = keys.next()
                    val eps = obj.optJSONArray(sKey) ?: continue
                    val list = ArrayList<EpisodeItem>(eps.length())
                    for (i in 0 until eps.length()) {
                        val ep = eps.optJSONObject(i) ?: continue
                        val slug = ep.optString("slug").trim()
                        if (slug.isEmpty()) continue
                        val epNo = ep.optInt("episode_no", i + 1)
                        val epTitle = ep.optString("title").trim().ifEmpty { "Episode $epNo" }
                        list.add(EpisodeItem(sKey, epNo, epTitle, resolveUrl(finalUrl, "/${slug.trimStart('/')}")))
                    }
                    if (list.isNotEmpty()) seasons[sKey] = list
                }
            } catch (_: Exception) {}
        }

        val players = if (isSeries && seasons.isNotEmpty()) {
            val firstEp = seasons.values.firstOrNull()?.firstOrNull()
            if (firstEp != null) fetchEpisodePlayers(firstEp.url) else emptyList()
        } else {
            extractPlayers(html, finalUrl)
        }

        val trailerYtKey = extractTrailerYoutubeKey(html)
        val detail = MovieDetail(
            title = title,
            poster = poster,
            synopsis = synopsis,
            tags = tags,
            details = details,
            isSeries = isSeries,
            players = players,
            seasons = seasons,
            trailerYoutubeKey = trailerYtKey
        )
        putCached(key, detail, DETAIL_TTL_MS)
        return detail
    }

    /** Extracts static YouTube embed trailer key from detail HTML (used ONLY as fallback when TMDB has none). */
    fun extractTrailerYoutubeKey(html: String): String {
        val block = TRAILER_BLOCK_RE.find(html)?.groupValues?.get(1)
        if (!block.isNullOrBlank()) {
            TRAILER_YT_EMBED_RE.find(block)?.groupValues?.get(1)?.let { return it }
        }
        return TRAILER_YT_EMBED_RE.find(html)?.groupValues?.get(1).orEmpty()
    }

    fun fetchEpisodePlayers(episodeUrl: String): List<PlayerServer> {
        if (AnimasuClient.isAnimasuUrl(episodeUrl)) {
            return AnimasuClient.fetchEpisodePlayers(episodeUrl)
        }
        if (IdMoviesClient.isIdEpisodeUrl(episodeUrl)) {
            return IdMoviesClient.fetchEpisodePlayers(episodeUrl)
        }
        val key = "ep:$episodeUrl"
        getCached<List<PlayerServer>>(key)?.let { return it }
        if (useRestApi() && episodeUrl.startsWith(customApiUrl)) {
            val (body, _) = httpGetApi(episodeUrl) ?: return emptyList()
            val out = mutableListOf<PlayerServer>()
            try {
                val arr = if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body).optJSONArray("data")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        val u = s.optString("url").trim()
                        if (u.isEmpty()) continue
                        val p = s.optString("provider").ifBlank { "STREAM ${i + 1}" }.uppercase()
                        out.add(PlayerServer(p, p.lowercase(), u, "$customApiUrl/"))
                    }
                }
            } catch (_: Exception) {}
            if (out.isNotEmpty()) { putCached(key, out, DETAIL_TTL_MS); return out }
        }
        val (html, finalUrl) = httpGet(episodeUrl, referer = resolveMirrorOrigin()) ?: return emptyList()
        val players = extractPlayers(html, finalUrl)
        putCached(key, players, DETAIL_TTL_MS)
        return players
    }

    private fun extractPlayers(html: String, pageUrl: String): List<PlayerServer> {
        val raw = mutableListOf<Triple<String, String, String>>()
        val seen = HashSet<String>()
        val listHtml = PLAYER_LIST_RE.find(html)?.groupValues?.get(1) ?: ""
        for (m in PLAYER_LINK_RE.findAll(listHtml)) {
            val attrs = m.groupValues[1]
            val u = attr(attrs, "data-url") ?: attr(attrs, "href") ?: continue
            if (u.startsWith("#") || !seen.add(u)) continue
            val name = cleanText(m.groupValues[2]).ifEmpty { attr(attrs, "data-server") ?: "PLAYER" }.uppercase()
            val srv = (attr(attrs, "data-server") ?: name).lowercase()
            raw.add(Triple(name, srv, resolveUrl(pageUrl, u)))
        }
        if (raw.isEmpty()) {
            val iframeAttrs = MAIN_PLAYER_RE.find(html)?.value ?: ""
            val src = attr(iframeAttrs, "src") ?: attr(iframeAttrs, "data-src")
            if (!src.isNullOrBlank()) {
                raw.add(Triple("PLAYER", "player", resolveUrl(pageUrl, src)))
            }
        }
        if (raw.isEmpty()) return emptyList()

        val results = arrayOfNulls<PlayerServer>(raw.size)
        val latch = CountDownLatch(raw.size)
        raw.forEachIndexed { idx, (name, srv, url) ->
            executor.execute {
                try {
                    results[idx] = resolveVideonode(name, srv, url)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(12, TimeUnit.SECONDS)
        val priority = mapOf("p2p" to 0, "hydrax" to 1, "cast" to 2)
        return results.filterNotNull().sortedBy { priority[it.server] ?: 5 }
    }

    fun resolveVideonode(name: String, server: String, iframeUrl: String): PlayerServer {
        val key = "vn:$iframeUrl"
        getCached<PlayerServer>(key)?.let { return it }

        val m = VIDEONODE_RE.find(iframeUrl)
        if (m == null) {
            val direct = PlayerServer(name, server, iframeUrl, BASE_URL)
            putCached(key, direct, DETAIL_TTL_MS)
            return direct
        }
        val host = m.groupValues[1].lowercase()
        val id = m.groupValues[2]
        var embedUrl = iframeUrl
        try {
            val postBody = "host=${URLEncoder.encode(host, "UTF-8")}&id=${URLEncoder.encode(id, "UTF-8")}"
            val resp = httpPost(
                "https://videonode.de/api.php",
                postBody,
                referer = iframeUrl,
                origin = "https://videonode.de"
            )
            if (resp != null) {
                val json = JSONObject(resp)
                val u = json.optString("embedUrl").trim()
                if (u.isNotEmpty()) embedUrl = u
            }
        } catch (_: Exception) {}

        val resolved = PlayerServer(name, host, embedUrl, "https://videonode.de/")
        putCached(key, resolved, DETAIL_TTL_MS)
        return resolved
    }

    private fun fetchCatalog(cacheKey: String, url: String): List<MovieItem> {
        getCached<List<MovieItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }
        val (html, finalUrl) = httpGet(url) ?: return emptyList()
        val items = parseMovieArticles(html, finalUrl)
        if (items.isNotEmpty()) {
            putCached(cacheKey, items, CATALOG_TTL_MS)
        }
        return items
    }

    fun parseMovieArticles(html: String, baseUrl: String): List<MovieItem> {
        val items = mutableListOf<MovieItem>()
        val seen = HashSet<String>()
        for (m in ARTICLE_RE.findAll(html)) {
            val block = m.groupValues[1]
            val title = TITLE_H3_RE.find(block)?.groupValues?.get(1)?.let(::cleanText) ?: continue
            val href = HREF_RE.find(block)?.groupValues?.get(1) ?: continue
            val link = resolveUrl(baseUrl, href)
            if (!seen.add(link)) continue

            val imgTag = IMG_RE.find(block)?.value
            val imgAttrSrc = if (imgTag != null) {
                (attr(imgTag, "src") ?: attr(imgTag, "data-src") ?: attr(imgTag, "data-original"))
                    ?.takeIf { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
            } else null
            val srcsetSrc = (SOURCE_JPEG_RE.find(block)?.groupValues?.get(1)
                ?: SOURCE_ANY_RE.find(block)?.groupValues?.get(1))
                ?.substringBefore(',')
                ?.trim()
                ?.substringBefore(' ')
                ?.takeIf { it.isNotBlank() && !it.startsWith("data:", ignoreCase = true) }
            val imgSrc = imgAttrSrc ?: srcsetSrc
            val thumb = imgSrc?.let { resolveUrl(baseUrl, it) }

            val rating = RATING_RE.find(block)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
            val year = YEAR_RE.find(block)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
            val quality = LABEL_RE.find(block)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
            val duration = DURATION_RE.find(block)?.groupValues?.get(1)?.let(::cleanText)?.takeIf { it.isNotEmpty() }
            val isSeries = baseUrl.contains("nontondrama", ignoreCase = true) ||
                EPISODE_SPAN_RE.containsMatchIn(block) ||
                (duration?.uppercase()?.startsWith("S.") == true)

            items.add(
                MovieItem(
                    title = title,
                    link = link,
                    thumbnail = thumb,
                    rating = rating,
                    year = year,
                    quality = quality,
                    duration = duration,
                    isSeries = isSeries
                )
            )
        }
        return items
    }

    private fun getSearchConfig(): Pair<String, String> {
        searchConfig?.let { return it }
        var sUrl = DEFAULT_SEARCH_URL
        var tUrl = DEFAULT_THUMB_URL
        val (html, _) = httpGet(BASE_URL) ?: return (sUrl to tUrl).also { searchConfig = it }
        SEARCH_ATTR_RE.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { sUrl = it }
        THUMB_ATTR_RE.find(html)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { tUrl = it }
        val cfg = (sUrl.trimEnd('/') + "/") to (tUrl.trimEnd('/') + "/")
        searchConfig = cfg
        return cfg
    }

    private fun fetchWorkerHome(): List<MovieItem> {
        val (body, _) = httpGetApi("$customApiUrl/api/home") ?: return emptyList()
        return try {
            val root = JSONObject(body)
            val merged = mutableListOf<MovieItem>()
            val seen = HashSet<String>()
            fun push(obj: JSONObject?) {
                val item = parseWorkerItem(obj) ?: return
                if (seen.add(item.link)) merged.add(item)
            }
            push(root.optJSONObject("heroFeatured"))
            val pool = root.optJSONArray("heroPool")
            if (pool != null) {
                for (i in 0 until pool.length()) push(pool.optJSONObject(i))
            }
            val cats = root.optJSONArray("categories")
            if (cats != null) {
                for (c in 0 until cats.length()) {
                    val items = cats.optJSONObject(c)?.optJSONArray("items") ?: continue
                    for (i in 0 until items.length()) push(items.optJSONObject(i))
                }
            }
            merged
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchWorkerCatalog(path: String, page: Int): List<MovieItem> {
        val enc = URLEncoder.encode(path, "UTF-8")
        val (body, _) = httpGetApi("$customApiUrl/api/catalog?path=$enc&page=$page") ?: return emptyList()
        return try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("items") ?: root.optJSONArray("results") ?: root.optJSONArray("data") ?: return emptyList()
            val out = ArrayList<MovieItem>(arr.length())
            for (i in 0 until arr.length()) {
                parseWorkerItem(arr.optJSONObject(i))?.let { out.add(it) }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchWorkerSearch(query: String, page: Int): List<MovieItem> {
        val enc = URLEncoder.encode(query, "UTF-8")
        val (body, _) = httpGetApi("$customApiUrl/api/search?q=$enc&page=$page") ?: return emptyList()
        return try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("results") ?: root.optJSONArray("items") ?: root.optJSONArray("data") ?: return emptyList()
            val out = ArrayList<MovieItem>(arr.length())
            for (i in 0 until arr.length()) {
                parseWorkerItem(arr.optJSONObject(i))?.let { out.add(it) }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseWorkerItem(obj: JSONObject?): MovieItem? {
        if (obj == null) return null
        val title = obj.optString("title").trim()
        val link = obj.optString("targetUrl").ifBlank { obj.optString("url") }.trim()
        if (title.isEmpty() || link.isEmpty()) return null
        val poster = obj.optString("poster").ifBlank { obj.optString("posterImg") }.trim().takeIf { it.isNotEmpty() }
        val rating = obj.optString("rating").trim().takeIf { it.isNotEmpty() && it != "0" }
        val year = obj.optString("year").trim().takeIf { it.isNotEmpty() && it != "0" }
        val quality = obj.optString("quality").ifBlank { obj.optString("qualityResolution") }.trim().takeIf { it.isNotEmpty() }
        val duration = obj.optString("duration").trim().takeIf { it.isNotEmpty() }
        val isSeries = obj.optBoolean("isSeries", false) ||
            obj.optString("genre").equals("Series", ignoreCase = true) ||
            link.contains("nontondrama", ignoreCase = true)
        return MovieItem(title, link, poster, rating, year, quality, duration, isSeries)
    }

    private fun fetchWorkerDetail(rawUrl: String): MovieDetail? {
        val enc = URLEncoder.encode(rawUrl, "UTF-8")
        val (body, _) = httpGetApi("$customApiUrl/api/detail?url=$enc") ?: return null
        return try {
            val root = JSONObject(body)
            val title = root.optString("title").trim().ifEmpty { "Untitled" }
            val poster = root.optString("poster").trim().takeIf { it.isNotEmpty() }
            val synopsis = root.optString("synopsis").trim()
            val metaArr = root.optJSONArray("meta")
            val tags = if (metaArr != null) {
                (0 until metaArr.length()).mapNotNull { metaArr.optString(it).trim().takeIf(String::isNotEmpty) }.joinToString(" · ")
            } else ""

            val players = mutableListOf<PlayerServer>()
            val srvs = root.optJSONArray("validServers")
            if (srvs != null) {
                for (i in 0 until srvs.length()) {
                    val s = srvs.optJSONObject(i) ?: continue
                    val u = s.optString("url").ifBlank { s.optString("resolvedUrl") }.trim()
                    if (u.isEmpty()) continue
                    val lbl = s.optString("label").ifBlank { "SERVER ${i + 1}" }.uppercase()
                    val key = s.optString("mode").ifBlank { lbl.lowercase() }
                    val absUrl = resolveUrl(customApiUrl, u)
                    players.add(PlayerServer(lbl, key, absUrl, "$customApiUrl/"))
                }
            }
            if (players.isEmpty()) {
                val iframeSrc = root.optString("iframeSrc").trim()
                if (iframeSrc.isNotEmpty()) {
                    players.add(PlayerServer("PLAYER", "player", resolveUrl(customApiUrl, iframeSrc), "$customApiUrl/"))
                }
            }

            val seasons = LinkedHashMap<String, List<EpisodeItem>>()
            val epsArr = root.optJSONArray("episodes")
            if (epsArr != null && epsArr.length() > 0) {
                val eps = mutableListOf<EpisodeItem>()
                for (i in 0 until epsArr.length()) {
                    val ep = epsArr.optJSONObject(i) ?: continue
                    val u = ep.optString("url").ifBlank { ep.optString("targetUrl") }.trim()
                    if (u.isEmpty()) continue
                    val sKey = ep.optString("season").trim().ifEmpty { "1" }
                    val epNo = ep.optInt("episodeNo", ep.optInt("episode_no", i + 1))
                    val epTitle = ep.optString("title").trim().ifEmpty { "Episode $epNo" }
                    eps.add(EpisodeItem(sKey, epNo, epTitle, u))
                }
                if (eps.isNotEmpty()) {
                    eps.groupBy { it.season }.forEach { (k, v) -> seasons[k] = v }
                }
            }

            MovieDetail(
                title = title,
                poster = poster,
                synopsis = synopsis,
                tags = tags,
                details = "Sumber: Katalog",
                isSeries = seasons.isNotEmpty(),
                players = players,
                seasons = seasons
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchRestList(endpoint: String, isSeriesDefault: Boolean): List<MovieItem> {
        val (body, _) = httpGetApi("$customApiUrl$endpoint") ?: return emptyList()
        return try {
            val trimmed = body.trimStart()
            val arr: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("data") ?: root.optJSONArray("results") ?: root.optJSONArray("movies") ?: return emptyList()
            }
            val out = ArrayList<MovieItem>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("_id").ifBlank { obj.optString("id") }.trim()
                val title = obj.optString("title").trim()
                if (title.isEmpty() || id.isEmpty()) continue
                val type = obj.optString("type").lowercase()
                val isSeries = isSeriesDefault || type == "series" || obj.has("episode")
                val link = if (isSeries) "$customApiUrl/series/$id" else "$customApiUrl/movies/$id"
                val poster = obj.optString("posterImg").ifBlank { obj.optString("poster") }.trim().takeIf { it.isNotEmpty() }
                val rating = obj.optString("rating").trim().takeIf { it.isNotEmpty() && it != "0" }
                val quality = obj.optString("qualityResolution").ifBlank { obj.optString("quality") }.trim().takeIf { it.isNotEmpty() }
                val year = Regex("""\b(19|20)\d{2}\b""").find(obj.optString("year").ifBlank { title })?.value
                out.add(MovieItem(title, link, poster, rating, year, quality, null, isSeries))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchRestFilter(endpoint: String, pathPrefix: String): List<GenreItem> {
        val (body, _) = httpGetApi("$customApiUrl$endpoint") ?: return emptyList()
        return try {
            val trimmed = body.trimStart()
            val arr = if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).optJSONArray("data") ?: return emptyList()
            val out = mutableListOf<GenreItem>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val param = obj.optString("parameter").ifBlank { obj.optString("slug") }.trim()
                val name = obj.optString("name").ifBlank { param }.trim()
                if (param.isEmpty()) continue
                out.add(GenreItem(name, "$pathPrefix/$param"))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun fetchRestDetail(rawUrl: String): MovieDetail? {
        val apiUrl = if (rawUrl.startsWith(customApiUrl)) rawUrl else {
            val slug = rawUrl.trimEnd('/').substringAfterLast('/')
            if (rawUrl.contains("nontondrama", true)) "$customApiUrl/series/$slug" else "$customApiUrl/movies/$slug"
        }
        val (body, _) = httpGetApi(apiUrl) ?: return null
        return try {
            val root = JSONObject(body)
            val title = root.optString("title").trim().ifEmpty { "Untitled" }
            val poster = root.optString("posterImg").ifBlank { root.optString("poster") }.trim().takeIf { it.isNotEmpty() }
            val synopsis = root.optString("synopsis").trim()
            val genres = root.optJSONArray("genres")?.let { a ->
                (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }.joinToString(" · ")
            } ?: ""
            val meta = listOfNotNull(
                root.optString("releaseDate").takeIf(String::isNotBlank),
                root.optString("rating").takeIf { it.isNotBlank() && it != "0" },
                root.optString("quality").takeIf(String::isNotBlank),
                genres.takeIf(String::isNotBlank)
            ).joinToString(" · ")
            val players = mutableListOf<PlayerServer>()
            val streamBody = httpGetApi("$apiUrl/streams")?.first
            if (!streamBody.isNullOrBlank()) {
                val sArr = if (streamBody.trimStart().startsWith("[")) JSONArray(streamBody) else JSONObject(streamBody).optJSONArray("data")
                if (sArr != null) {
                    for (i in 0 until sArr.length()) {
                        val s = sArr.optJSONObject(i) ?: continue
                        val u = s.optString("url").trim()
                        if (u.isEmpty()) continue
                        val p = s.optString("provider").ifBlank { "STREAM ${i + 1}" }.uppercase()
                        players.add(PlayerServer(p, p.lowercase(), u, "$customApiUrl/"))
                    }
                }
            }
            val seasons = LinkedHashMap<String, List<EpisodeItem>>()
            val sArr = root.optJSONArray("seasons")
            if (sArr != null) {
                for (i in 0 until sArr.length()) {
                    val so = sArr.optJSONObject(i) ?: continue
                    val sNo = so.optString("season").ifBlank { "${i + 1}" }
                    val total = so.optInt("totalEpisodes", 0)
                    if (total > 0) {
                        val slug = apiUrl.substringAfterLast('/')
                        seasons[sNo] = (1..total).map { ep ->
                            EpisodeItem(sNo, ep, "Episode $ep", "$customApiUrl/series/$slug/streams?season=$sNo&episode=$ep")
                        }
                    }
                }
            }
            MovieDetail(title, poster, synopsis, meta, "Sumber: Katalog", seasons.isNotEmpty(), players, seasons)
        } catch (_: Exception) {
            null
        }
    }

    data class StreamVariant(
        val label: String,
        val url: String
    )

    data class SubtitleTrack(
        val url: String,
        val label: String,
        val mimeType: String
    )

    data class DirectStream(
        val url: String,
        val mimeType: String,
        val referer: String,
        val sourceLabel: String,
        val variants: List<StreamVariant> = emptyList(),
        val subtitles: List<SubtitleTrack> = emptyList(),
        val r2Specs: Map<String, HydraxExtractor.R2SourceSpec> = emptyMap(),
        val userAgent: String = ""
    )

    fun resolveDirectStream(embedUrl: String, referer: String = ""): DirectStream? {
        val trimmed = embedUrl.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()

        // Already a direct MP4/WebM/HLS stream URL
        if (lower.contains(".m3u8") || lower.contains("/api/stream")) {
            return DirectStream(trimmed, "application/x-mpegurl", referer.ifBlank { BASE_URL }, "HLS")
        }
        if (lower.contains(".mp4") || lower.contains(".webm")) {
            val mime = if (lower.contains(".webm")) "video/webm" else "video/mp4"
            return DirectStream(trimmed, mime, referer.ifBlank { BASE_URL }, "MP4")
        }

        // Unwrap videonode iframe3 URL if not yet unwrapped
        val unwrapped = resolveVideonode("DIRECT", "direct", trimmed).embedUrl
        val uLower = unwrapped.lowercase()
        if (uLower.contains(".m3u8")) {
            return DirectStream(unwrapped, "application/x-mpegurl", "https://videonode.de/", "HLS")
        }
        if (uLower.contains(".mp4")) {
            return DirectStream(unwrapped, "video/mp4", "https://videonode.de/", "MP4")
        }

        // playcdn (P2P server) exposes public /verify/{slug} JSON returning fileUrl (.m3u8 / .mp4)
        if (uLower.contains("playcdn")) {
            return try {
                val uri = URI(unwrapped)
                val origin = "${uri.scheme}://${uri.host}"
                val slug = uri.path.trim('/').split('/').lastOrNull()?.takeIf { it.isNotBlank() } ?: return null
                val (body, _) = httpGet(
                    "$origin/verify/${URLEncoder.encode(slug, "UTF-8")}",
                    referer = unwrapped,
                    origin = origin
                ) ?: return null
                val json = JSONObject(body)
                val fileUrl = json.optString("fileUrl").trim()
                if (fileUrl.isNotEmpty()) {
                    val mime = if (fileUrl.lowercase().contains(".mp4")) "video/mp4" else "application/x-mpegurl"
                    val lbl = if (mime == "video/mp4") "MP4 (P2P)" else "HLS (P2P)"
                    DirectStream(fileUrl, mime, "$origin/", lbl)
                } else null
            } catch (_: Exception) {
                null
            }
        }

        // Mega.nz public file/embed: pure-HTTP API + loopback AES-128-CTR Range proxy (0% WebView!).
        if (MegaExtractor.isMegaUrl(trimmed)) {
            val mega = MegaExtractor.resolve(trimmed)
            if (mega != null) {
                return DirectStream(
                    url = mega.playbackUrl,
                    mimeType = "video/mp4",
                    referer = "https://mega.nz/",
                    sourceLabel = "MP4 (Mega)"
                )
            }
        }

        // Blogger video.g embed: pure-HTTP googlevideo.com progressive MP4 extractor (0% WebView!).
        if (BloggerExtractor.isBloggerUrl(trimmed)) {
            BloggerExtractor.resolve(trimmed, referer) { u, r ->
                httpGet(u, referer = r)
            }?.let { return it }
        }

        // Common direct-MP4 anime/file mirrors (PixelDrain, MP4Upload, YourUpload) — 0% WebView!
        if (AnimeDirectExtractor.canExtract(trimmed)) {
            AnimeDirectExtractor.resolve(trimmed, referer) { u, r ->
                httpGet(u, referer = r)
            }?.let { return it }
        }

        // Streamtape (MP4) & VOE (HLS/MP4) — pure-HTTP client-side extraction (0% WebView!)
        if (StreamtapeVoeExtractor.canExtract(trimmed)) {
            StreamtapeVoeExtractor.resolve(
                rawUrl = trimmed,
                referer = referer,
                fetcher = { u, r -> httpGet(u, referer = r) }
            )?.let { return it }
        }

        // VidHide / EarnVids packed-JS embeds (morencius, peytonepre, vidhidepre, vidhideplus, callistanise) — 0% WebView!
        if (PackedJsExtractor.canExtract(trimmed)) {
            PackedJsExtractor.resolve(trimmed, referer) { u, r ->
                httpGet(u, referer = r)
            }?.let { return it }
        }

        // HYDRAX / AbyssPlayer (abyssplayer.com / abyss.to / abysscdn.com / short.icu):
        // Rewrite dead short.icu (NXDOMAIN) to live abysscdn.com/?v=<slug> before resolving.
        if (HydraxExtractor.isHydraxUrl(unwrapped) || HydraxExtractor.isHydraxUrl(trimmed)) {
            val shortM = Regex("""^https?://(?:www\.)?short\.icu/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE).find(unwrapped)
            val hydraxTarget = if (shortM != null) "https://abysscdn.com/?v=${shortM.groupValues[1]}" else unwrapped
            val effRef = if (unwrapped != trimmed) "https://videonode.de/" else referer.ifBlank { "https://videonode.de/" }
            val extracted = HydraxExtractor.resolve(hydraxTarget, effRef) { u, r, hdrs ->
                httpGet(u, referer = r, extraHeaders = hdrs)
            }
            if (extracted != null) {
                val r2Specs = LinkedHashMap<String, HydraxExtractor.R2SourceSpec>()
                val variants = extracted.variants.map { v ->
                    if (v.r2Spec != null) r2Specs[v.playbackUrl] = v.r2Spec
                    StreamVariant(v.label, v.playbackUrl)
                }
                return DirectStream(
                    url = extracted.defaultVariant.playbackUrl,
                    mimeType = "video/mp4",
                    referer = extracted.referer,
                    sourceLabel = "MP4 (Hydrax ${extracted.defaultVariant.label})",
                    variants = variants,
                    subtitles = extracted.subtitles,
                    r2Specs = r2Specs
                )
            }
        }

        // CAST / Byse (mfw09.org / byse / turkvearab):
        // Attempts pure-HTTP /embed/details + /embed/playback AES-GCM extraction ONLY when
        // captcha_required is false; falls back to WebView if CAPTCHA/PoW is required.
        if (CastExtractor.isCastUrl(unwrapped) || CastExtractor.isCastUrl(trimmed)) {
            val effRef = if (unwrapped != trimmed) "https://videonode.de/" else referer.ifBlank { "https://videonode.de/" }
            CastExtractor.resolve(unwrapped, effRef) { u, r, hdrs ->
                httpGet(u, referer = r, extraHeaders = hdrs)
            }?.let { return it }
        }

        return null
    }

    private val WHITESPACE_RE = Regex("""\s+""")

    fun httpGet(
        rawUrl: String,
        referer: String? = null,
        origin: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): Pair<String, String>? {
        for (attempt in 0..1) {
            var current = rawUrl
            var retryable = false
            for (hop in 0 until 5) {
                var conn: HttpURLConnection? = null
                try {
                    conn = NontoninPlatform.connectionOpener(current).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 7_000
                        readTimeout = 10_000
                        setRequestProperty("User-Agent", sessionUserAgent)
                        setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
                        setRequestProperty("Accept-Encoding", "gzip")
                        cookieForUrl(current)?.let { setRequestProperty("Cookie", it) }
                        if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                        if (!origin.isNullOrBlank()) setRequestProperty("Origin", origin)
                        extraHeaders.forEach { (k, v) -> setRequestProperty(k, v) }
                    }
                    val code = conn.responseCode
                    if (code in 300..399) {
                        val loc = conn.getHeaderField("Location") ?: return null
                        current = resolveUrl(current, loc)
                        conn.disconnect()
                        continue
                    }
                    if (code == 403 || code == 503) {
                        val cfMitigated = conn.getHeaderField("cf-mitigated").orEmpty()
                        val errBody = try {
                            val es = conn.errorStream
                            if (es != null) {
                                val st = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) GZIPInputStream(es) else es
                                BufferedReader(InputStreamReader(st, Charsets.UTF_8)).use { it.readText() }
                            } else ""
                        } catch (_: Throwable) { "" }
                        val isCf = cfMitigated.equals("challenge", ignoreCase = true) ||
                            errBody.contains("Just a moment", true) ||
                            errBody.contains("challenges.cloudflare.com", true) ||
                            errBody.contains("cf-challenge", true) ||
                            errBody.contains("Attention Required", true) ||
                            errBody.contains("Sorry, you have been blocked", true) ||
                            errBody.contains("cf-error-details", true)
                        if (isCf) {
                            NontoninPlatform.logW("Lk21Client", "CF challenge HTTP $code cf=$cfMitigated url=$current")
                            lastBlockedUrl = current
                            return null
                        }
                        NontoninPlatform.logW("Lk21Client", "HTTP $code url=$current errLen=${errBody.length}")
                    }
                    if (code == 502 || code == 503 || code == 504) {
                        NontoninPlatform.logW("Lk21Client", "Retryable HTTP $code url=$current")
                        retryable = true
                        break
                    }
                    if (code !in 200..299) {
                        NontoninPlatform.logW("Lk21Client", "HTTP $code url=$current")
                        return null
                    }
                    val rawStream = conn.inputStream
                    val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                        GZIPInputStream(rawStream)
                    } else {
                        rawStream
                    }
                    val text = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
                    if (text.contains("<title>Just a moment", true) && text.contains("cloudflare", true)) {
                        NontoninPlatform.logW("Lk21Client", "CF challenge body HTTP $code url=$current")
                        lastBlockedUrl = current
                        return null
                    }
                    return text to current
                } catch (e: Exception) {
                    NontoninPlatform.logW("Lk21Client", "httpGet error url=$current: ${e.javaClass.simpleName}: ${e.message}")
                    retryable = true
                    try { NontoninPlatform.onInvalidateHost(URL(current).host) } catch (_: Throwable) {}
                    break
                } finally {
                    conn?.disconnect()
                }
            }
            if (!retryable || attempt == 1) return null
            try { Thread.sleep(350L) } catch (_: InterruptedException) { return null }
        }
        return null
    }

    private fun httpPost(rawUrl: String, formBody: String, referer: String? = null, origin: String? = null): String? {
        for (attempt in 0..1) {
            var conn: HttpURLConnection? = null
            try {
                conn = NontoninPlatform.connectionOpener(rawUrl).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                    if (!origin.isNullOrBlank()) setRequestProperty("Origin", origin)
                }
                conn.outputStream.use { it.write(formBody.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code == 502 || code == 503 || code == 504) {
                    if (attempt == 0) {
                        try { Thread.sleep(300L) } catch (_: InterruptedException) { return null }
                        continue
                    }
                    return null
                }
                if (code !in 200..299) return null
                return BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } catch (_: Exception) {
                try { NontoninPlatform.onInvalidateHost(URL(rawUrl).host) } catch (_: Throwable) {}
                if (attempt == 0) {
                    try { Thread.sleep(300L) } catch (_: InterruptedException) { return null }
                    continue
                }
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    fun attr(tag: String, name: String): String? {
        val r = attrRegexCache.getOrPut(name.lowercase()) {
            Regex("""\b${Regex.escape(name)}=["']([^"']*)["']""", RegexOption.IGNORE_CASE)
        }
        return r.find(tag)?.groupValues?.get(1)?.let(::decodeEntities)
    }

    fun cleanText(raw: String, sep: String = " "): String {
        val noTags = if (raw.indexOf('<') >= 0) TAG_STRIP_RE.replace(raw, sep) else raw
        val decoded = if (noTags.indexOf('&') >= 0) decodeEntities(noTags) else noTags
        return WHITESPACE_RE.replace(decoded, " ").trim()
    }

    private val HEX_ENTITY_RE = Regex("""&#x([0-9a-fA-F]{1,6});""")
    private val DEC_ENTITY_RE = Regex("""&#(\d{1,7});""")

    private fun decodeEntities(s: String): String {
        var out = s
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&#8217;", "'")
            .replace("&#8211;", "-")
        if (out.indexOf("&#x", ignoreCase = true) >= 0) {
            out = HEX_ENTITY_RE.replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull(16)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
        }
        if (out.indexOf("&#") >= 0) {
            out = DEC_ENTITY_RE.replace(out) { m ->
                val cp = m.groupValues[1].toIntOrNull(10)
                if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
            }
        }
        return out
    }

    fun resolveUrl(base: String, rel: String): String {
        if (rel.startsWith("https://", ignoreCase = true) || rel.startsWith("http://", ignoreCase = true)) {
            return rel
        }
        return try {
            URI(base).resolve(rel).toString()
        } catch (_: Exception) {
            rel
        }
    }
}
