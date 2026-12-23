package com.nontonin.desktop

import com.nontonin.app.AnimasuClient
import com.nontonin.app.IdMoviesClient
import com.nontonin.app.Lk21Client
import com.nontonin.app.MovieItem
import com.nontonin.app.SnapAnyTrailerClient
import java.awt.Desktop
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class DesktopTab(val label: String) {
    HOME("Home"),
    SERIES("Series"),
    MOVIES("Film"),
    ANIME("Anime"),
    WATCHLIST("Daftar Saya"),
    HISTORY("Riwayat")
}

data class DesktopMediaItem(
    val id: String,
    val title: String,
    val overview: String,
    val posterUrl: String,
    val backdropUrl: String,
    val year: String,
    val rating: String,
    val isSeries: Boolean,
    val isAnime: Boolean = false,
    val trailerKey: String = "",
    val logoUrl: String = "",
    val certification: String = "",
    val genres: List<String> = emptyList(),
    val genreIds: List<Int> = emptyList(),
    val quality: String = ""
)

data class DesktopMediaDetail(
    val item: DesktopMediaItem,
    val runtimeMinutes: Int = 0,
    val cast: List<String> = emptyList(),
    val trailerKey: String = "",
    val trailerMp4Url: String = "",
    val certification: String = "",
    val recommendations: List<DesktopMediaItem> = emptyList(),
    val scraped: DesktopScrapedDetail? = null,
    val sourceStatus: DesktopSourceStatus = DesktopSourceStatus.LOADING,
    val sourceMessage: String = "",
    val sourceBlockedUrl: String = ""
)

data class DesktopWatchRecord(
    val item: DesktopMediaItem,
    val seasonKey: String = "",
    val episodeNo: Int = 0,
    val episodeLabel: String = "",
    val episodeUrl: String = "",
    val positionSec: Int = 0,
    val durationSec: Int = 0,
    val serverLabel: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class DesktopHomeData(
    val hero: List<DesktopMediaItem>,
    val topTrending: List<DesktopMediaItem>,
    val topSeries: List<DesktopMediaItem>,
    val trendingMovies: List<DesktopMediaItem>,
    val trendingSeries: List<DesktopMediaItem>,
    val anime: List<DesktopMediaItem>,
    val indonesian: List<DesktopMediaItem>,
    val categories: List<Pair<String, List<DesktopMediaItem>>> = emptyList()
)

object DesktopStateStore {
    private val dir = File(System.getProperty("user.home"), ".nontonin")
    private val file = File(dir, "desktop_state.json")

    var preferredPlayer: String = "auto"
        private set

    var autoTrailerEnabled: Boolean = true
        private set

    var heroTrailerMuted: Boolean = false
        private set

    private val watchlist = LinkedHashMap<String, DesktopMediaItem>()
    private val history = LinkedHashMap<String, DesktopWatchRecord>()
    private val searchHistory = ArrayList<String>()

    init {
        load()
    }

    fun listSearchHistory(): List<String> = synchronized(searchHistory) {
        searchHistory.toList()
    }

    fun addSearchHistory(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        synchronized(searchHistory) {
            searchHistory.removeAll { it.equals(clean, ignoreCase = true) }
            searchHistory.add(0, clean)
            while (searchHistory.size > 12) searchHistory.removeAt(searchHistory.lastIndex)
        }
        save()
    }

    fun clearSearchHistory() {
        synchronized(searchHistory) { searchHistory.clear() }
        save()
    }

    fun listHistory(): List<DesktopWatchRecord> = synchronized(history) {
        history.values.sortedByDescending { it.updatedAtMs }.take(20)
    }

    fun clearHistory() {
        synchronized(history) { history.clear() }
        save()
    }

    fun getHistory(itemId: String): DesktopWatchRecord? = synchronized(history) {
        history[itemId]
    }

    fun recordWatch(
        item: DesktopMediaItem,
        seasonKey: String = "",
        episodeNo: Int = 0,
        episodeLabel: String = "",
        episodeUrl: String = "",
        positionSec: Int = 0,
        durationSec: Int = 0,
        serverLabel: String = ""
    ) {
        synchronized(history) {
            val prev = history[item.id]
            history[item.id] = DesktopWatchRecord(
                item = item,
                seasonKey = seasonKey.ifBlank { prev?.seasonKey.orEmpty() },
                episodeNo = if (episodeNo > 0) episodeNo else (prev?.episodeNo ?: 0),
                episodeLabel = episodeLabel.ifBlank { prev?.episodeLabel.orEmpty() },
                episodeUrl = episodeUrl.ifBlank { prev?.episodeUrl.orEmpty() },
                positionSec = if (positionSec > 0) positionSec else (prev?.positionSec ?: 0),
                durationSec = if (durationSec > 0) durationSec else (prev?.durationSec ?: 0),
                serverLabel = serverLabel.ifBlank { prev?.serverLabel.orEmpty() },
                updatedAtMs = System.currentTimeMillis()
            )
        }
        save()
    }

    fun updateProgress(itemId: String, positionSec: Int, durationSec: Int) {
        synchronized(history) {
            val prev = history[itemId] ?: return
            history[itemId] = prev.copy(
                positionSec = positionSec.coerceAtLeast(0),
                durationSec = durationSec.coerceAtLeast(prev.durationSec),
                updatedAtMs = System.currentTimeMillis()
            )
        }
        save()
    }

    fun setAutoTrailer(enabled: Boolean) {
        autoTrailerEnabled = enabled
        save()
    }

    fun setHeroTrailerMuted(muted: Boolean) {
        heroTrailerMuted = muted
        save()
    }

    fun listWatchlist(): List<DesktopMediaItem> = synchronized(watchlist) {
        watchlist.values.toList().reversed()
    }

    fun isInWatchlist(id: String): Boolean = synchronized(watchlist) {
        watchlist.containsKey(id)
    }

    fun toggleWatchlist(item: DesktopMediaItem): Boolean {
        val added = synchronized(watchlist) {
            if (watchlist.containsKey(item.id)) {
                watchlist.remove(item.id)
                false
            } else {
                watchlist[item.id] = item
                true
            }
        }
        save()
        return added
    }

    fun updatePreferredPlayer(player: String) {
        preferredPlayer = player.trim().ifBlank { "auto" }
        save()
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            preferredPlayer = root.optString("preferredPlayer", "auto")
            autoTrailerEnabled = root.optBoolean("autoTrailerEnabled", true)
            heroTrailerMuted = root.optBoolean("heroTrailerMuted", false)
            val arr = root.optJSONArray("watchlist")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = decodeItem(arr.optJSONObject(i) ?: continue)
                    if (item.id.isNotBlank() && item.title.isNotBlank()) {
                        watchlist[item.id] = item
                    }
                }
            }
            val harr = root.optJSONArray("history")
            if (harr != null) {
                for (i in 0 until harr.length()) {
                    val ho = harr.optJSONObject(i) ?: continue
                    val itemObj = ho.optJSONObject("item") ?: continue
                    val item = decodeItem(itemObj)
                    if (item.id.isNotBlank() && item.title.isNotBlank()) {
                        history[item.id] = DesktopWatchRecord(
                            item = item,
                            seasonKey = ho.optString("seasonKey"),
                            episodeNo = ho.optInt("episodeNo", 0),
                            episodeLabel = ho.optString("episodeLabel"),
                            episodeUrl = ho.optString("episodeUrl"),
                            positionSec = ho.optInt("positionSec", 0),
                            durationSec = ho.optInt("durationSec", 0),
                            serverLabel = ho.optString("serverLabel"),
                            updatedAtMs = ho.optLong("updatedAtMs", System.currentTimeMillis())
                        )
                    }
                }
            }
            val sarr = root.optJSONArray("searchHistory")
            if (sarr != null) {
                searchHistory.clear()
                for (i in 0 until sarr.length()) {
                    val q = sarr.optString(i).trim()
                    if (q.isNotBlank()) searchHistory.add(q)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun decodeItem(o: JSONObject): DesktopMediaItem {
        val genres = buildList {
            val ga = o.optJSONArray("genres")
            if (ga != null) {
                for (g in 0 until ga.length()) add(ga.optString(g))
            }
        }
        return DesktopMediaItem(
            id = o.optString("id"),
            title = o.optString("title"),
            overview = o.optString("overview"),
            posterUrl = o.optString("posterUrl"),
            backdropUrl = o.optString("backdropUrl"),
            year = o.optString("year"),
            rating = o.optString("rating"),
            isSeries = o.optBoolean("isSeries"),
            isAnime = o.optBoolean("isAnime"),
            trailerKey = o.optString("trailerKey"),
            logoUrl = o.optString("logoUrl"),
            certification = o.optString("certification"),
            genres = genres
        )
    }

    private fun encodeItem(item: DesktopMediaItem): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("title", item.title)
        put("overview", item.overview)
        put("posterUrl", item.posterUrl)
        put("backdropUrl", item.backdropUrl)
        put("year", item.year)
        put("rating", item.rating)
        put("isSeries", item.isSeries)
        put("isAnime", item.isAnime)
        put("trailerKey", item.trailerKey)
        put("logoUrl", item.logoUrl)
        put("certification", item.certification)
        put("genres", JSONArray(item.genres))
    }

    private fun save() {
        try {
            if (!dir.exists()) dir.mkdirs()
            val root = JSONObject()
            root.put("preferredPlayer", preferredPlayer)
            root.put("autoTrailerEnabled", autoTrailerEnabled)
            root.put("heroTrailerMuted", heroTrailerMuted)
            val arr = JSONArray()
            synchronized(watchlist) {
                for (item in watchlist.values) arr.put(encodeItem(item))
            }
            root.put("watchlist", arr)
            val harr = JSONArray()
            synchronized(history) {
                for (rec in history.values) {
                    harr.put(
                        JSONObject().apply {
                            put("item", encodeItem(rec.item))
                            put("seasonKey", rec.seasonKey)
                            put("episodeNo", rec.episodeNo)
                            put("episodeLabel", rec.episodeLabel)
                            put("episodeUrl", rec.episodeUrl)
                            put("positionSec", rec.positionSec)
                            put("durationSec", rec.durationSec)
                            put("serverLabel", rec.serverLabel)
                            put("updatedAtMs", rec.updatedAtMs)
                        }
                    )
                }
            }
            root.put("history", harr)
            synchronized(searchHistory) {
                root.put("searchHistory", JSONArray(searchHistory))
            }
            file.writeText(root.toString(2), Charsets.UTF_8)
        } catch (_: Throwable) {}
    }
}

object NontoninDesktopApi {
    private const val META_BASE = "https://nontonin.sera.ai.id/3"
    private const val HEALTH_URL = "https://nontonin.sera.ai.id/health"
    private const val TRAILER_MP4_BASE = "https://nontonin.sera.ai.id/trailer/"
    private const val ANILIST_URL = "https://graphql.anilist.co"
    private const val IMG_POSTER = "https://image.tmdb.org/t/p/w500"
    private const val IMG_BACKDROP = "https://image.tmdb.org/t/p/w1280"
    private const val IMG_LOGO = "https://image.tmdb.org/t/p/w500"

    fun trailerMp4Url(ytKey: String): String {
        val clean = ytKey.trim()
        if (clean.isBlank()) return ""
        return SnapAnyTrailerClient.extract(clean)?.videoUrl ?: "$TRAILER_MP4_BASE$clean.mp4"
    }

    suspend fun prewarmEdgeTrailer(ytKey: String) = withContext(Dispatchers.IO) {
        SnapAnyTrailerClient.prewarmEdge(ytKey)
    }

    private val metaIdCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val enrichedCache = java.util.concurrent.ConcurrentHashMap<String, DesktopMediaItem>()

    private fun resolveNumericMetaId(item: DesktopMediaItem): String {
        val candidate = item.id.substringAfter(":", "")
        if (candidate.isNotBlank() && candidate.all { it.isDigit() } && !item.id.startsWith("http")) {
            return candidate
        }
        val cacheKey = "${if (item.isSeries) "tv" else "movie"}|${item.title.lowercase().trim()}|${item.year}"
        metaIdCache[cacheKey]?.let { return it }
        val kind = if (item.isSeries) "tv" else "movie"
        val cleanTitle = item.title.replace(Regex("""\(\d{4}\)"""), "").trim()
        val qEnc = URLEncoder.encode(cleanTitle, "UTF-8")
        val yearParam = if (item.year.length == 4) {
            if (item.isSeries) "&first_air_date_year=${item.year}" else "&year=${item.year}"
        } else ""
        val body = httpGet("$META_BASE/search/$kind?query=$qEnc&language=en-US&page=1$yearParam", timeoutMs = 4_500)
            ?: httpGet("$META_BASE/search/$kind?query=$qEnc&language=en-US&page=1", timeoutMs = 4_500)
            ?: return ""
        val found = try {
            val results = JSONObject(body).optJSONArray("results") ?: return ""
            val best = results.optJSONObject(0) ?: return ""
            val idInt = best.optInt("id", 0)
            if (idInt > 0) idInt.toString() else ""
        } catch (_: Throwable) { "" }
        if (found.isNotBlank()) metaIdCache[cacheKey] = found
        return found
    }

    private fun cleanAnimeTitle(raw: String): String =
        raw.replace(Regex("""\(\d{4}\)"""), "")
            .replace(Regex("""\b(?:serial|sub\s+indo|subtitle\s+indonesia|batch|complete|tamat|bd|ova|ona)\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    suspend fun enrichItem(item: DesktopMediaItem): DesktopMediaItem = withContext(Dispatchers.IO) {
        if (item.backdropUrl.isNotBlank() && item.overview.isNotBlank() && item.logoUrl.isNotBlank() && item.trailerKey.isNotBlank()) {
            return@withContext item
        }
        enrichedCache[item.id]?.let { return@withContext it }
        if (item.isAnime) {
            val q = cleanAnimeTitle(item.title).ifBlank { item.title }
            val hit = fetchAnimeCatalog(search = q, page = 1).firstOrNull()
                ?: fetchAnimeCatalog(search = item.title, page = 1).firstOrNull()
            val merged = if (hit != null) {
                item.copy(
                    overview = item.overview.ifBlank { hit.overview },
                    backdropUrl = item.backdropUrl.ifBlank { hit.backdropUrl },
                    rating = item.rating.ifBlank { hit.rating },
                    year = item.year.ifBlank { hit.year },
                    genres = item.genres.ifEmpty { hit.genres },
                    trailerKey = item.trailerKey.ifBlank { hit.trailerKey }
                )
            } else item
            enrichedCache[item.id] = merged
            return@withContext merged
        }
        val kind = if (item.isSeries) "tv" else "movie"
        val rawId = resolveNumericMetaId(item)
        if (rawId.isBlank()) return@withContext item
        val extra = if (item.isSeries) "content_ratings" else "release_dates"
        val body = httpGet("$META_BASE/$kind/$rawId?language=en-US&append_to_response=videos,images,$extra&include_image_language=en,null", timeoutMs = 5_000)
            ?: return@withContext item
        val enriched = try {
            val o = JSONObject(body)
            val bp = o.optString("backdrop_path").takeIf { it.isNotBlank() && it != "null" }?.let { "$IMG_BACKDROP$it" }.orEmpty()
            val logo = o.optJSONObject("images")?.let(::pickBestLogoUrl).orEmpty()
            val ov = o.optString("overview").trim()
            val vote = o.optDouble("vote_average", 0.0)
            val rating = if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else item.rating
            val cert = pickCertification(o, item.isSeries).ifBlank { item.certification }
            val genres = buildList {
                val ga = o.optJSONArray("genres")
                if (ga != null) for (i in 0 until ga.length()) {
                    ga.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
            var ytKey = item.trailerKey
            val vids = o.optJSONObject("videos")?.optJSONArray("results")
            if (vids != null) {
                var fallback = ""
                for (i in 0 until vids.length()) {
                    val v = vids.optJSONObject(i) ?: continue
                    if (!v.optString("site").equals("YouTube", ignoreCase = true)) continue
                    val k = v.optString("key").trim()
                    if (k.isBlank()) continue
                    if (v.optString("type").equals("Trailer", ignoreCase = true)) { ytKey = k; break }
                    if (fallback.isBlank()) fallback = k
                }
                if (ytKey.isBlank()) ytKey = fallback
            }
            item.copy(
                title = item.title.ifBlank { o.optString("title").ifBlank { o.optString("name") } },
                overview = item.overview.ifBlank { ov },
                backdropUrl = bp.ifBlank { item.backdropUrl },
                logoUrl = logo.ifBlank { item.logoUrl },
                rating = rating,
                certification = cert,
                genres = genres.ifEmpty { item.genres },
                trailerKey = ytKey
            )
        } catch (_: Throwable) {
            item
        }
        enrichedCache[item.id] = enriched
        enriched
    }

    suspend fun resolveTrailerKey(item: DesktopMediaItem): String = withContext(Dispatchers.IO) {
        if (item.trailerKey.isNotBlank()) return@withContext item.trailerKey
        if (item.isAnime) return@withContext ""
        val kind = if (item.isSeries) "tv" else "movie"
        val rawId = resolveNumericMetaId(item)
        if (rawId.isBlank()) return@withContext ""
        val body = httpGet("$META_BASE/$kind/$rawId/videos?language=en-US", timeoutMs = 5_000) ?: return@withContext ""
        try {
            val vids = JSONObject(body).optJSONArray("results") ?: return@withContext ""
            var fallback = ""
            for (i in 0 until vids.length()) {
                val v = vids.optJSONObject(i) ?: continue
                if (!v.optString("site").equals("YouTube", ignoreCase = true)) continue
                val key = v.optString("key").trim()
                if (key.isBlank()) continue
                if (v.optString("type").equals("Trailer", ignoreCase = true)) return@withContext key
                if (fallback.isBlank()) fallback = key
            }
            fallback
        } catch (_: Throwable) {
            ""
        }
    }

    fun openStreamPlayer(
        stream: DesktopPlayableStream,
        title: String,
        preferred: String = DesktopStateStore.preferredPlayer,
        startSec: Int = 0
    ): Result<String> {
        val url = stream.url.trim()
        if (url.isBlank()) return Result.failure(IllegalArgumentException("Stream URL kosong"))
        return try {
            val wantExternal = stream.isDirect && preferred.lowercase() != "browser"
            if (wantExternal) {
                val mpvCmd = buildList {
                    add("mpv")
                    add("--force-window=yes")
                    add("--title=$title")
                    if (startSec > 10) add("--start=$startSec")
                    if (stream.referer.isNotBlank()) add("--referrer=${stream.referer}")
                    add(url)
                }
                val vlcCmd = buildList {
                    add("vlc")
                    if (startSec > 10) add("--start-time=$startSec")
                    if (stream.referer.isNotBlank()) add("--http-referrer=${stream.referer}")
                    add("--meta-title=$title")
                    add(url)
                }
                val candidates = when (preferred.lowercase()) {
                    "mpv" -> listOf(mpvCmd)
                    "vlc" -> listOf(vlcCmd)
                    else -> listOf(mpvCmd, vlcCmd)
                }
                for (cmd in candidates) {
                    try {
                        ProcessBuilder(cmd).start()
                        return Result.success("Memutar \"$title\" via ${cmd.first()}")
                    } catch (_: Throwable) {}
                }
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                Result.success("Membuka stream di browser")
            } else {
                Result.failure(IllegalStateException("Install mpv atau VLC untuk memutar langsung"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun checkHealth(): String = withContext(Dispatchers.IO) {
        val body = httpGet(HEALTH_URL, timeoutMs = 5_000) ?: return@withContext "Tidak dapat terhubung"
        try {
            val o = JSONObject(body)
            val ok = o.optBoolean("ok")
            val r2 = o.optBoolean("r2")
            if (ok) "Online${if (r2) " · R2" else ""}" else "Offline"
        } catch (_: Throwable) {
            "Respons tidak valid"
        }
    }

    suspend fun resolveLogoUrl(item: DesktopMediaItem): String = withContext(Dispatchers.IO) {
        if (item.logoUrl.isNotBlank()) return@withContext item.logoUrl
        if (item.isAnime) return@withContext ""
        val kind = if (item.isSeries) "tv" else "movie"
        val rawId = resolveNumericMetaId(item)
        if (rawId.isBlank()) return@withContext ""
        val body = httpGet("$META_BASE/$kind/$rawId/images?include_image_language=en,null", timeoutMs = 5_000)
            ?: return@withContext ""
        try {
            pickBestLogoUrl(JSONObject(body))
        } catch (_: Throwable) {
            ""
        }
    }

    private fun pickBestLogoUrl(imagesRoot: JSONObject): String {
        val logos = imagesRoot.optJSONArray("logos") ?: return ""
        var bestPath = ""
        var bestScore = -1.0
        for (i in 0 until logos.length()) {
            val o = logos.optJSONObject(i) ?: continue
            val path = o.optString("file_path").trim()
            if (path.isBlank() || path == "null") continue
            val lang = o.optString("iso_639_1").lowercase()
            val langBonus = when (lang) {
                "en" -> 100.0
                "null", "" -> 50.0
                else -> 0.0
            }
            val pngBonus = if (path.endsWith(".png", ignoreCase = true)) 20.0 else 0.0
            val votes = o.optDouble("vote_average", 0.0)
            val width = o.optDouble("width", 0.0)
            val score = langBonus + pngBonus + votes + (width / 1000.0)
            if (score > bestScore) {
                bestScore = score
                bestPath = path
            }
        }
        return if (bestPath.isNotBlank()) "$IMG_LOGO$bestPath" else ""
    }

    private fun fromCoreMovie(m: MovieItem, forceAnime: Boolean = false): DesktopMediaItem =
        DesktopMediaItem(
            id = m.link,
            title = m.title,
            overview = "",
            posterUrl = m.thumbnail.orEmpty(),
            backdropUrl = "",
            year = m.year.orEmpty(),
            rating = m.rating.orEmpty(),
            isSeries = m.isSeries,
            isAnime = forceAnime || AnimasuClient.isAnimasuUrl(m.link),
            quality = m.quality.orEmpty()
        )

    private data class CatSpec(
        val title: String,
        val path: String,
        val seriesMode: Boolean,
        val idSort: String = "",
        val idGenre: String = ""
    )

    private val desktopCategorySpecs = listOf(
        CatSpec("Horror Indonesia", "", false, idSort = "popular", idGenre = "horror"),
        CatSpec("Film Action", "/genre/action", false),
        CatSpec("Drama Indonesia", "", false, idSort = "popular", idGenre = "drama"),
        CatSpec("Horror & Thriller", "/genre/horror", false),
        CatSpec("Action Indonesia", "", false, idSort = "popular", idGenre = "action"),
        CatSpec("Film Indonesia Top Rating", "", false, idSort = "rating"),
        CatSpec("Drama Korea", "/country/south-korea", true),
        CatSpec("Film Jepang", "/country/japan", false),
        CatSpec("Komedi", "/genre/comedy", false),
        CatSpec("Crime & Misteri", "/genre/crime", false),
        CatSpec("Animasi & Keluarga", "/genre/animation", false),
        CatSpec("Sci-Fi & Fantasi", "/genre/sci-fi", false)
    )

    /**
     * Exact same `loadHome()` order as Android `MainActivity.kt`:
     *   1. Fetch real catalog from shared `:core` (`Lk21Client` + `AnimasuClient`) first!
     *   2. Enrich Hero items in parallel with HD 16:9 backdrop, transparent PNG logo, synopsis, cert & trailerKey.
     *   3. Only fall back to edge trending metadata if the current IP is blocked/offline.
     */
    suspend fun loadHome(): DesktopHomeData = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        Lk21Client.clearBlockedFlag()

        var coreFeatured = emptyList<MovieItem>()
        var corePopular = emptyList<MovieItem>()
        var coreLatest = emptyList<MovieItem>()
        var coreSeries = emptyList<MovieItem>()
        var coreAnime = emptyList<MovieItem>()
        var coreIndoPop = emptyList<MovieItem>()
        val catMap = java.util.concurrent.ConcurrentHashMap<String, List<DesktopMediaItem>>()
        val latch = java.util.concurrent.CountDownLatch(6 + desktopCategorySpecs.size)
        Lk21Client.executor.execute { try { coreFeatured = Lk21Client.fetchFeatured() } finally { latch.countDown() } }
        Lk21Client.executor.execute { try { corePopular = Lk21Client.fetchPopular(1) } finally { latch.countDown() } }
        Lk21Client.executor.execute { try { coreLatest = Lk21Client.fetchLatest(1) } finally { latch.countDown() } }
        Lk21Client.executor.execute { try { coreSeries = Lk21Client.fetchSeriesPopular(1) } finally { latch.countDown() } }
        Lk21Client.executor.execute { try { coreAnime = AnimasuClient.fetchPopular(1) } finally { latch.countDown() } }
        Lk21Client.executor.execute { try { coreIndoPop = IdMoviesClient.fetchIndonesia(1, "popular") } finally { latch.countDown() } }
        for (spec in desktopCategorySpecs) {
            Lk21Client.executor.execute {
                try {
                    val rows = if (spec.idSort.isNotEmpty() || spec.idGenre.isNotEmpty()) {
                        IdMoviesClient.fetchIndonesia(1, spec.idSort.ifBlank { "popular" }, spec.idGenre)
                    } else {
                        Lk21Client.fetchByPath(spec.path, 1, seriesMode = spec.seriesMode)
                    }
                    if (rows.isNotEmpty()) catMap[spec.title] = rows.take(20).map { fromCoreMovie(it) }
                } catch (_: Throwable) {} finally { latch.countDown() }
            }
        }
        latch.await(14, java.util.concurrent.TimeUnit.SECONDS)

        val coreMovies = (coreFeatured + corePopular + coreLatest).distinctBy { it.link }
        if (coreMovies.isNotEmpty() || coreSeries.isNotEmpty() || coreAnime.isNotEmpty()) {
            val heroSource = when {
                coreFeatured.isNotEmpty() -> coreFeatured
                corePopular.isNotEmpty() -> corePopular
                coreSeries.isNotEmpty() -> coreSeries
                else -> coreAnime
            }
            val rawHero = heroSource.take(6).map { fromCoreMovie(it, forceAnime = coreMovies.isEmpty() && coreSeries.isEmpty()) }
            val heroLatch = java.util.concurrent.CountDownLatch(rawHero.size)
            val heroArr = arrayOfNulls<DesktopMediaItem>(rawHero.size)
            rawHero.forEachIndexed { idx, it ->
                Lk21Client.executor.execute {
                    try {
                        heroArr[idx] = kotlinx.coroutines.runBlocking { enrichItem(it) }
                    } catch (_: Throwable) {
                        heroArr[idx] = it
                    } finally {
                        heroLatch.countDown()
                    }
                }
            }
            heroLatch.await(6, java.util.concurrent.TimeUnit.SECONDS)
            val heroList = heroArr.mapIndexed { idx, v -> v ?: rawHero[idx] }

            val trendSource = (corePopular + coreFeatured + coreSeries.take(6) + coreAnime.take(4)).distinctBy { it.link }
            val topTrending = trendSource.take(10).map { fromCoreMovie(it) }
            val topSeries = coreSeries.take(10).map { fromCoreMovie(it) }
            val latestMovies = coreLatest.map { fromCoreMovie(it) }
            val animeList = coreAnime.map { fromCoreMovie(it, forceAnime = true) }
            val indonesian = coreIndoPop.take(10).map { fromCoreMovie(it) }
            val categories = desktopCategorySpecs.mapNotNull { spec ->
                catMap[spec.title]?.takeIf { it.isNotEmpty() }?.let { spec.title to it }
            }

            return@withContext DesktopHomeData(
                hero = heroList,
                topTrending = topTrending,
                topSeries = topSeries,
                trendingMovies = latestMovies,
                trendingSeries = coreSeries.map { fromCoreMovie(it) },
                anime = animeList,
                indonesian = indonesian,
                categories = categories
            )
        }

        // Clean fallback when IP is currently blocked (e.g., headless VPS before Cloudflare verify)
        val trendingAllDay = fetchCatalog("/trending/all/day?language=en-US", isSeries = false)
        val trendingMovies = fetchCatalog("/trending/movie/week?language=en-US", isSeries = false)
        val trendingSeries = fetchCatalog("/trending/tv/week?language=en-US", isSeries = true)
        val anime = fetchAnimeCatalog(sort = "TRENDING_DESC")
        val indonesian = fetchCatalog("/search/movie?query=indonesia&language=en-US&page=1", isSeries = false)
            .ifEmpty { trendingMovies.shuffled().take(12) }

        val hero = (trendingMovies.filter { it.backdropUrl.isNotBlank() }.take(4) +
            trendingSeries.filter { it.backdropUrl.isNotBlank() }.take(2))
            .distinctBy { it.id }
            .take(6)

        val topTrending = trendingAllDay
            .ifEmpty { trendingMovies.take(6) + trendingSeries.take(4) }
            .distinctBy { it.id }
            .take(10)

        val topSeries = trendingSeries
            .distinctBy { it.id }
            .take(10)

        DesktopHomeData(
            hero = hero,
            topTrending = topTrending,
            topSeries = topSeries,
            trendingMovies = trendingMovies,
            trendingSeries = trendingSeries,
            anime = anime,
            indonesian = indonesian
        )
    }

    val genreNames = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy",
        80 to "Crime", 99 to "Documentary", 18 to "Drama", 10751 to "Family",
        14 to "Fantasy", 36 to "History", 27 to "Horror", 10402 to "Music",
        9648 to "Mystery", 10749 to "Romance", 878 to "Sci-Fi", 53 to "Thriller",
        10752 to "War", 37 to "Western", 10759 to "Action", 10765 to "Sci-Fi"
    )

    suspend fun loadBrowsePage(
        tab: DesktopTab,
        query: String = "",
        page: Int = 1,
        genreFilter: String = "Semua",
        yearFilter: String = "Semua"
    ): List<DesktopMediaItem> = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        val p = page.coerceAtLeast(1)
        val cleanQ = query.trim()
        if (cleanQ.isNotEmpty()) {
            val coreHits = try {
                when (tab) {
                    DesktopTab.ANIME -> AnimasuClient.search(cleanQ, p).map { fromCoreMovie(it, forceAnime = true) }
                    else -> (Lk21Client.searchAll(cleanQ, p).map { fromCoreMovie(it) } +
                        if (p == 1) AnimasuClient.search(cleanQ, 1).map { fromCoreMovie(it, forceAnime = true) } else emptyList())
                }.distinctBy { it.id }
            } catch (_: Throwable) { emptyList() }
            if (coreHits.isNotEmpty()) return@withContext coreHits
            val qEnc = URLEncoder.encode(cleanQ, "UTF-8")
            val movies = fetchCatalog("/search/movie?query=$qEnc&language=en-US&page=$p", isSeries = false)
            val tv = fetchCatalog("/search/tv?query=$qEnc&language=en-US&page=$p", isSeries = true)
            val anime = if (p == 1) fetchAnimeCatalog(search = cleanQ) else emptyList()
            return@withContext (movies + tv + anime).distinctBy { it.id }
        }
        if (genreFilter != "Semua" && tab != DesktopTab.WATCHLIST && tab != DesktopTab.HISTORY) {
            val slug = genreFilter.lowercase().replace(Regex("""[^a-z0-9]+"""), "-").trim('-')
            val filteredCore = try {
                when (tab) {
                    DesktopTab.ANIME -> AnimasuClient.fetchByGenre(slug, p).map { fromCoreMovie(it, forceAnime = true) }
                    DesktopTab.SERIES -> Lk21Client.fetchByPath("/genre/$slug", p, seriesMode = true).map { fromCoreMovie(it) }
                    else -> Lk21Client.fetchByPath("/genre/$slug", p, seriesMode = false).map { fromCoreMovie(it) }
                }
            } catch (_: Throwable) { emptyList() }
            if (filteredCore.isNotEmpty()) return@withContext filteredCore.distinctBy { it.id }
        }
        if (yearFilter != "Semua" && yearFilter.length == 4 && (tab == DesktopTab.MOVIES || tab == DesktopTab.SERIES)) {
            val yearCore = try {
                Lk21Client.fetchByPath("/year/$yearFilter", p, seriesMode = tab == DesktopTab.SERIES).map { fromCoreMovie(it) }
            } catch (_: Throwable) { emptyList() }
            if (yearCore.isNotEmpty()) return@withContext yearCore.distinctBy { it.id }
        }
        when (tab) {
            DesktopTab.MOVIES -> {
                val global = try { Lk21Client.fetchPopular(p).map { fromCoreMovie(it) } } catch (_: Throwable) { emptyList() }
                val indo = try { IdMoviesClient.fetchIndonesia(p, "popular").map { fromCoreMovie(it) } } catch (_: Throwable) { emptyList() }
                val merged = if (global.isEmpty()) indo else if (indo.isEmpty()) global else {
                    // Balanced 50:50 interleave (1 Indonesia, 1 Global, ...)
                    val out = ArrayList<DesktopMediaItem>(global.size + indo.size)
                    val maxLen = maxOf(global.size, indo.size)
                    for (i in 0 until maxLen) {
                        indo.getOrNull(i)?.let { out.add(it) }
                        global.getOrNull(i)?.let { out.add(it) }
                    }
                    out
                }
                merged.ifEmpty { fetchCatalog("/trending/movie/week?language=en-US&page=$p", isSeries = false) }
            }
            DesktopTab.SERIES -> {
                val global = try { Lk21Client.fetchSeriesPopular(p).map { fromCoreMovie(it) } } catch (_: Throwable) { emptyList() }
                val indo = try { IdMoviesClient.fetchIndonesiaSeries(p, "popular").map { fromCoreMovie(it) } } catch (_: Throwable) { emptyList() }
                val merged = if (global.isEmpty()) indo else if (indo.isEmpty()) global else {
                    // Balanced 50:50 interleave (1 Indonesia, 1 Global, ...)
                    val out = ArrayList<DesktopMediaItem>(global.size + indo.size)
                    val maxLen = maxOf(global.size, indo.size)
                    for (i in 0 until maxLen) {
                        indo.getOrNull(i)?.let { out.add(it) }
                        global.getOrNull(i)?.let { out.add(it) }
                    }
                    out
                }
                merged.ifEmpty { fetchCatalog("/trending/tv/week?language=en-US&page=$p", isSeries = true) }
            }
            DesktopTab.ANIME -> {
                val core = try { AnimasuClient.fetchPopular(p).map { fromCoreMovie(it, forceAnime = true) } } catch (_: Throwable) { emptyList() }
                core.ifEmpty { fetchAnimeCatalog(sort = "POPULARITY_DESC", page = p) }
            }
            DesktopTab.WATCHLIST -> if (p == 1) DesktopStateStore.listWatchlist() else emptyList()
            DesktopTab.HISTORY -> if (p == 1) DesktopStateStore.listHistory().map { it.item } else emptyList()
            DesktopTab.HOME -> {
                val core = try { Lk21Client.fetchPopular(p).map { fromCoreMovie(it) } } catch (_: Throwable) { emptyList() }
                core.ifEmpty { fetchCatalog("/trending/all/week?language=en-US&page=$p", isSeries = false) }
            }
        }.distinctBy { it.id }
    }

    suspend fun loadBrowse(tab: DesktopTab, query: String = ""): List<DesktopMediaItem> = loadBrowsePage(tab, query, 1)

    private fun pickCertification(root: JSONObject, isSeries: Boolean): String {
        return try {
            if (isSeries) {
                val arr = root.optJSONObject("content_ratings")?.optJSONArray("results") ?: return ""
                var fallback = ""
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val iso = o.optString("iso_3166_1").uppercase()
                    val r = o.optString("rating").trim()
                    if (r.isBlank()) continue
                    if (iso == "ID" || iso == "US") return r
                    if (fallback.isBlank()) fallback = r
                }
                fallback
            } else {
                val arr = root.optJSONObject("release_dates")?.optJSONArray("results") ?: return ""
                var fallback = ""
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val iso = o.optString("iso_3166_1").uppercase()
                    val rels = o.optJSONArray("release_dates") ?: continue
                    for (j in 0 until rels.length()) {
                        val cert = rels.optJSONObject(j)?.optString("certification")?.trim().orEmpty()
                        if (cert.isBlank()) continue
                        if (iso == "ID" || iso == "US") return cert
                        if (fallback.isBlank()) fallback = cert
                    }
                }
                fallback
            }
        } catch (_: Throwable) {
            ""
        }
    }

    suspend fun loadDetail(item: DesktopMediaItem): DesktopMediaDetail = withContext(Dispatchers.IO) {
        if (item.isAnime) {
            val enriched = enrichItem(item)
            return@withContext DesktopMediaDetail(
                item = enriched,
                trailerKey = enriched.trailerKey,
                trailerMp4Url = trailerMp4Url(enriched.trailerKey)
            )
        }
        val kind = if (item.isSeries) "tv" else "movie"
        val rawId = resolveNumericMetaId(item)
        if (rawId.isBlank()) {
            return@withContext DesktopMediaDetail(item = item, trailerKey = item.trailerKey, trailerMp4Url = trailerMp4Url(item.trailerKey))
        }
        val extra = if (item.isSeries) "content_ratings" else "release_dates"
        val url = "$META_BASE/$kind/$rawId?language=en-US&append_to_response=videos,credits,images,recommendations,$extra&include_image_language=en,null"
        val body = httpGet(url) ?: return@withContext DesktopMediaDetail(item = item)
        try {
            val o = JSONObject(body)
            val logoUrl = o.optJSONObject("images")?.let(::pickBestLogoUrl).orEmpty().ifBlank { item.logoUrl }
            val title = o.optString("title").ifBlank { o.optString("name") }.ifBlank { item.title }
            val enOverview = o.optString("overview").ifBlank { item.overview }
            val idOverview = try {
                val idBody = httpGet("$META_BASE/$kind/$rawId?language=id-ID", timeoutMs = 4_000)
                if (idBody != null) JSONObject(idBody).optString("overview").trim() else ""
            } catch (_: Throwable) { "" }
            val overview = idOverview.ifBlank { enOverview }
            val cert = pickCertification(o, item.isSeries).ifBlank { item.certification }
            val recs = buildList {
                val rArr = o.optJSONObject("recommendations")?.optJSONArray("results")
                if (rArr != null) {
                    for (i in 0 until minOf(rArr.length(), 12)) {
                        val ro = rArr.optJSONObject(i) ?: continue
                        val rid = ro.optInt("id", 0)
                        if (rid <= 0) continue
                        val rSeries = when (ro.optString("media_type").lowercase()) {
                            "tv" -> true
                            "movie" -> false
                            else -> item.isSeries
                        }
                        val rt = ro.optString("title").ifBlank { ro.optString("name") }.trim()
                        if (rt.isBlank()) continue
                        val pp = ro.optString("poster_path").takeIf { it.isNotBlank() && it != "null" }
                        val bp = ro.optString("backdrop_path").takeIf { it.isNotBlank() && it != "null" }
                        val rv = ro.optDouble("vote_average", 0.0)
                        val ry = ro.optString("release_date").ifBlank { ro.optString("first_air_date") }.take(4)
                        add(
                            DesktopMediaItem(
                                id = "${if (rSeries) "tv" else "movie"}:$rid",
                                title = rt,
                                overview = ro.optString("overview").trim(),
                                posterUrl = pp?.let { "$IMG_POSTER$it" }.orEmpty(),
                                backdropUrl = bp?.let { "$IMG_BACKDROP$it" }.orEmpty(),
                                year = ry.takeIf { it.length == 4 }.orEmpty(),
                                rating = if (rv > 0.0) String.format(Locale.US, "%.1f", rv) else "",
                                isSeries = rSeries
                            )
                        )
                    }
                }
            }
            val runtime = if (item.isSeries) {
                o.optJSONArray("episode_run_time")?.optInt(0, 0) ?: 0
            } else {
                o.optInt("runtime", 0)
            }
            val genres = buildList {
                val ga = o.optJSONArray("genres")
                if (ga != null) {
                    for (i in 0 until ga.length()) {
                        val n = ga.optJSONObject(i)?.optString("name").orEmpty()
                        if (n.isNotBlank()) add(n)
                    }
                }
            }
            val cast = buildList {
                val ca = o.optJSONObject("credits")?.optJSONArray("cast")
                if (ca != null) {
                    for (i in 0 until minOf(ca.length(), 8)) {
                        val n = ca.optJSONObject(i)?.optString("name").orEmpty()
                        if (n.isNotBlank()) add(n)
                    }
                }
            }
            var ytKey = item.trailerKey
            val vids = o.optJSONObject("videos")?.optJSONArray("results")
            if (vids != null) {
                var fallbackKey = ""
                for (i in 0 until vids.length()) {
                    val v = vids.optJSONObject(i) ?: continue
                    if (!v.optString("site").equals("YouTube", ignoreCase = true)) continue
                    val key = v.optString("key").trim()
                    if (key.isBlank()) continue
                    if (v.optString("type").equals("Trailer", ignoreCase = true)) {
                        ytKey = key
                        break
                    } else if (fallbackKey.isBlank()) {
                        fallbackKey = key
                    }
                }
                if (ytKey.isBlank()) ytKey = fallbackKey
            }
            val updated = item.copy(
                title = title,
                overview = overview,
                genres = genres.ifEmpty { item.genres },
                trailerKey = ytKey,
                logoUrl = logoUrl,
                certification = cert,
                backdropUrl = o.optString("backdrop_path").takeIf { it.isNotBlank() && it != "null" }?.let { "$IMG_BACKDROP$it" }
                    ?: item.backdropUrl
            )
            DesktopMediaDetail(
                item = updated,
                runtimeMinutes = runtime,
                cast = cast,
                trailerKey = ytKey,
                trailerMp4Url = trailerMp4Url(ytKey),
                certification = cert,
                recommendations = recs
            )
        } catch (_: Throwable) {
            DesktopMediaDetail(item = item)
        }
    }

    fun openExternalPlayer(url: String, preferred: String = DesktopStateStore.preferredPlayer): Result<String> {
        if (url.isBlank()) return Result.failure(IllegalArgumentException("URL video kosong"))
        return try {
            val candidates = when (preferred.lowercase()) {
                "mpv" -> listOf(listOf("mpv", "--force-window=yes", url))
                "vlc" -> listOf(listOf("vlc", url))
                "browser" -> emptyList()
                else -> listOf(listOf("mpv", "--force-window=yes", url), listOf("vlc", url))
            }
            for (cmd in candidates) {
                try {
                    ProcessBuilder(cmd).start()
                    return Result.success("Membuka dengan ${cmd.first()}")
                } catch (_: Throwable) {}
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                Result.success("Membuka di browser")
            } else {
                Result.failure(IllegalStateException("Tidak menemukan mpv, vlc, atau browser"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun fetchCatalog(pathWithQuery: String, isSeries: Boolean): List<DesktopMediaItem> {
        val body = httpGet("$META_BASE$pathWithQuery") ?: return emptyList()
        return try {
            val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val idNum = o.optInt("id", 0)
                    if (idNum <= 0) continue
                    val mediaType = o.optString("media_type").lowercase()
                    val rowSeries = when (mediaType) {
                        "tv" -> true
                        "movie" -> false
                        else -> isSeries
                    }
                    val title = o.optString("title").ifBlank { o.optString("name") }.trim()
                    if (title.isBlank()) continue
                    val posterPath = o.optString("poster_path").takeIf { it.isNotBlank() && it != "null" }
                    val backdropPath = o.optString("backdrop_path").takeIf { it.isNotBlank() && it != "null" }
                    val date = o.optString("release_date").ifBlank { o.optString("first_air_date") }
                    val year = date.take(4).takeIf { it.length == 4 }.orEmpty()
                    val vote = o.optDouble("vote_average", 0.0)
                    val rating = if (vote > 0.0) String.format(Locale.US, "%.1f", vote) else ""
                    val gIds = buildList {
                        val ga = o.optJSONArray("genre_ids")
                        if (ga != null) for (g in 0 until ga.length()) add(ga.optInt(g))
                    }
                    val gNames = gIds.mapNotNull { genreNames[it] }.distinct()
                    add(
                        DesktopMediaItem(
                            id = "${if (rowSeries) "tv" else "movie"}:$idNum",
                            title = title,
                            overview = o.optString("overview").trim(),
                            posterUrl = posterPath?.let { "$IMG_POSTER$it" }.orEmpty(),
                            backdropUrl = backdropPath?.let { "$IMG_BACKDROP$it" }.orEmpty(),
                            year = year,
                            rating = rating,
                            isSeries = rowSeries,
                            genres = gNames,
                            genreIds = gIds
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun fetchAnimeCatalog(search: String? = null, sort: String = "TRENDING_DESC", page: Int = 1): List<DesktopMediaItem> {
        val query = if (!search.isNullOrBlank()) {
            """
            query (${'$'}search: String) {
              Page(page: $page, perPage: 20) {
                media(search: ${'$'}search, type: ANIME, sort: [SEARCH_MATCH, POPULARITY_DESC]) {
                  id title { romaji english } description(asHtml: false)
                  coverImage { extraLarge large } bannerImage averageScore seasonYear genres
                  trailer { id site }
                }
              }
            }
            """.trimIndent()
        } else {
            """
            query {
              Page(page: $page, perPage: 20) {
                media(type: ANIME, sort: [$sort]) {
                  id title { romaji english } description(asHtml: false)
                  coverImage { extraLarge large } bannerImage averageScore seasonYear genres
                  trailer { id site }
                }
              }
            }
            """.trimIndent()
        }
        val payload = JSONObject().apply {
            put("query", query)
            if (!search.isNullOrBlank()) put("variables", JSONObject().put("search", search))
        }
        val body = httpPostJson(ANILIST_URL, payload.toString()) ?: return emptyList()
        return try {
            val arr = JSONObject(body)
                .optJSONObject("data")
                ?.optJSONObject("Page")
                ?.optJSONArray("media") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optInt("id", 0)
                    if (id <= 0) continue
                    val tObj = o.optJSONObject("title")
                    val title = tObj?.optString("english").takeIf { !it.isNullOrBlank() && it != "null" }
                        ?: tObj?.optString("romaji").orEmpty()
                    if (title.isBlank()) continue
                    val cover = o.optJSONObject("coverImage")
                    val poster = cover?.optString("extraLarge").takeIf { !it.isNullOrBlank() && it != "null" }
                        ?: cover?.optString("large").orEmpty()
                    val banner = o.optString("bannerImage").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                    val desc = o.optString("description").replace(Regex("<[^>]+>"), "").trim()
                    val score = o.optInt("averageScore", 0)
                    val rating = if (score > 0) String.format(Locale.US, "%.1f", score / 10.0) else ""
                    val year = o.optInt("seasonYear", 0).takeIf { it > 0 }?.toString().orEmpty()
                    val trObj = o.optJSONObject("trailer")
                    val ytKey = if (trObj?.optString("site").equals("youtube", ignoreCase = true)) {
                        trObj?.optString("id").orEmpty()
                    } else ""
                    val genres = buildList {
                        val ga = o.optJSONArray("genres")
                        if (ga != null) {
                            for (g in 0 until ga.length()) add(ga.optString(g))
                        }
                    }
                    add(
                        DesktopMediaItem(
                            id = "anime:$id",
                            title = title,
                            overview = desc,
                            posterUrl = poster,
                            backdropUrl = banner.ifBlank { poster },
                            year = year,
                            rating = rating,
                            isSeries = true,
                            isAnime = true,
                            trailerKey = ytKey,
                            genres = genres
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun httpGet(url: String, timeoutMs: Int = 8_000): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36")
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPostJson(url: String, jsonBody: String, timeoutMs: Int = 8_000): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36")
            }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
