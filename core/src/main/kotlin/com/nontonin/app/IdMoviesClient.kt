package com.nontonin.app

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Worker-backed client for Indonesian movies (`idmovie://<slug>`).
 * All upstream catalog & detail scraping runs exclusively inside the private Cloudflare Worker
 * (`/id-movies` & `/id-movie/detail`) so no upstream domain lives in the public client repo.
 * Final stream extraction (Streamtape/VOE) runs client-side in `StreamtapeVoeExtractor`
 * so playback URLs stay bound to the viewer's own IP (no 403 IP-lock).
 */
object IdMoviesClient {
    private const val TAG = "IdMoviesClient"
    private const val SCHEME = "idmovie://"
    private const val CATALOG_TTL_MS = 5 * 60_000L
    private const val DETAIL_TTL_MS = 15 * 60_000L

    @Volatile
    var proxyBaseUrl: String = ""

    private data class CacheEntry(val expiresAt: Long, val value: Any)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    fun isIdMovieUrl(url: String?): Boolean =
        url?.startsWith(SCHEME, ignoreCase = true) == true

    fun isIdSeriesUrl(url: String?): Boolean =
        url?.startsWith("${SCHEME}series/", ignoreCase = true) == true

    fun isIdEpisodeUrl(url: String?): Boolean =
        url?.startsWith("${SCHEME}episode/", ignoreCase = true) == true

    private const val STREAM_PROBE_TTL_MS = 30 * 60_000L
    private const val STREAM_PROBE_TIMEOUT_MS = 3_000
    private val streamAliveCache = ConcurrentHashMap<String, CacheEntry>()

    private fun isStreamtapeUrl(url: String): Boolean =
        url.contains("streamtape.", ignoreCase = true)

    private fun probeStreamtapeAlive(url: String): Boolean {
        val now = System.currentTimeMillis()
        streamAliveCache[url]?.takeIf { now <= it.expiresAt }?.let {
            return (it.value as? Boolean) ?: true
        }
        var conn: HttpURLConnection? = null
        var definitive = false
        val alive = try {
            conn = NontoninPlatform.connectionOpener(url).apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = true
                connectTimeout = STREAM_PROBE_TIMEOUT_MS
                readTimeout = STREAM_PROBE_TIMEOUT_MS
                setRequestProperty("User-Agent", Lk21Client.currentUserAgent())
                setRequestProperty("Accept", "text/html,*/*")
            }
            val code = conn.responseCode
            definitive = (code in 200..299) || code == 404 || code == 410
            // Only drop confirmed 404/410; keep 200 and transient 429/403/5xx so flakiness never hides live links
            code != 404 && code != 410
        } catch (_: Throwable) {
            true
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
        if (definitive) {
            streamAliveCache[url] = CacheEntry(now + STREAM_PROBE_TTL_MS, alive)
        }
        return alive
    }

    /**
     * Filters out dead (HTTP 404/410) Streamtape mirrors directly from the viewer's own IP,
     * since Streamtape sits behind Cloudflare and blocks/throttles Worker-edge probes.
     */
    internal fun filterLiveStreamtapePlayers(players: List<PlayerServer>): List<PlayerServer> {
        val targets = players.filter { isStreamtapeUrl(it.embedUrl) }
        if (targets.isEmpty()) return players

        val results = ConcurrentHashMap<String, Boolean>()
        val uncached = targets.map { it.embedUrl }.distinct().filter { url ->
            val cached = streamAliveCache[url]?.takeIf { System.currentTimeMillis() <= it.expiresAt }
            if (cached != null) {
                results[url] = (cached.value as? Boolean) ?: true
                false
            } else true
        }

        if (uncached.isNotEmpty()) {
            val batch = uncached.take(6)
            val latch = CountDownLatch(batch.size)
            for (u in batch) {
                Thread {
                    try {
                        results[u] = probeStreamtapeAlive(u)
                    } finally {
                        latch.countDown()
                    }
                }.apply { isDaemon = true; name = "id-st-probe"; start() }
            }
            try { latch.await(4_500L, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {}
        }

        return players.filter { p ->
            !isStreamtapeUrl(p.embedUrl) || (results[p.embedUrl] ?: true)
        }
    }

    fun clearCache() {
        cache.clear()
        streamAliveCache.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> getCached(key: String): T? {
        val e = cache[key] ?: return null
        if (System.currentTimeMillis() > e.expiresAt) {
            cache.remove(key)
            return null
        }
        return e.value as? T
    }

    private fun getJson(urlStr: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = NontoninPlatform.connectionOpener(urlStr).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 9_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Nontonin/2.1")
            }
            if (conn.responseCode !in 200..299) {
                NontoninPlatform.logW(TAG, "Worker HTTP ${conn.responseCode} for $urlStr")
                return null
            }
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            JSONObject(body)
        } catch (t: Throwable) {
            NontoninPlatform.logW(TAG, "Worker error: ${t.message}")
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    data class SearchResult(
        val items: List<MovieItem>,
        val correctedQuery: String = "",
        val personName: String = "",
        val suggestedTitles: List<String> = emptyList()
    )

    fun searchSmart(query: String, page: Int = 1): SearchResult {
        val base = proxyBaseUrl.trim().trimEnd('/')
        val q = query.trim()
        if (base.isEmpty() || q.length < 2) return SearchResult(emptyList())
        val p = page.coerceAtLeast(1)
        val cacheKey = "id:search:${q.lowercase()}:$p"
        getCached<SearchResult>(cacheKey)?.let { return it }

        val enc = URLEncoder.encode(q, "UTF-8")
        val json = getJson("$base/id-movies/search?q=$enc&page=$p") ?: return SearchResult(emptyList())
        val arr = json.optJSONArray("items")
        val out = ArrayList<MovieItem>(arr?.length() ?: 0)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                val link = o.optString("link").trim()
                if (title.isEmpty() || !isIdMovieUrl(link)) continue
                out.add(
                    MovieItem(
                        title = title,
                        link = link,
                        thumbnail = o.optString("thumbnail").takeIf { it.startsWith("http") },
                        rating = o.optString("rating").takeIf { it.isNotBlank() && it != "null" },
                        year = o.optString("year").takeIf { it.isNotBlank() && it != "null" },
                        quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                        duration = null,
                        isSeries = o.optBoolean("isSeries", isIdSeriesUrl(link))
                    )
                )
            }
        }
        val sugArr = json.optJSONArray("suggestedTitles")
        val suggested = ArrayList<String>(sugArr?.length() ?: 0)
        if (sugArr != null) {
            for (i in 0 until sugArr.length()) {
                val s = sugArr.optString(i).trim()
                if (s.isNotEmpty()) suggested.add(s)
            }
        }
        val res = SearchResult(
            items = out,
            correctedQuery = json.optString("correctedQuery").trim(),
            personName = json.optString("personName").trim(),
            suggestedTitles = suggested
        )
        if (res.items.isNotEmpty() || res.suggestedTitles.isNotEmpty()) {
            cache[cacheKey] = CacheEntry(System.currentTimeMillis() + CATALOG_TTL_MS, res)
        }
        return res
    }

    fun fetchIndonesia(page: Int = 1, sort: String = "latest", genre: String = ""): List<MovieItem> {
        val base = proxyBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return emptyList()
        val p = page.coerceAtLeast(1)
        val s = when (sort.lowercase()) {
            "popular", "views" -> "popular"
            "rating", "top" -> "rating"
            else -> "latest"
        }
        val g = genre.trim().lowercase().takeIf { it in setOf("horror", "action", "drama", "comedy", "thriller") }.orEmpty()
        val cacheKey = "id:list:$s:$g:$p"
        getCached<List<MovieItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }

        val gParam = if (g.isNotEmpty()) "&genre=$g" else ""
        val json = getJson("$base/id-movies?sort=$s&page=$p$gParam") ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<MovieItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            val link = o.optString("link").trim()
            if (title.isEmpty() || !isIdMovieUrl(link)) continue
            out.add(
                MovieItem(
                    title = title,
                    link = link,
                    thumbnail = o.optString("thumbnail").takeIf { it.startsWith("http") },
                    rating = o.optString("rating").takeIf { it.isNotBlank() && it != "null" },
                    year = o.optString("year").takeIf { it.isNotBlank() && it != "null" },
                    quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                    duration = null,
                    isSeries = false
                )
            )
        }
        if (out.isNotEmpty()) {
            cache[cacheKey] = CacheEntry(System.currentTimeMillis() + CATALOG_TTL_MS, out)
        }
        return out
    }

    fun fetchIndonesiaSeries(page: Int = 1, sort: String = "latest"): List<MovieItem> {
        val base = proxyBaseUrl.trim().trimEnd('/')
        if (base.isEmpty() || page > 1) return emptyList()
        val s = when (sort.lowercase()) {
            "popular", "views" -> "popular"
            "rating", "top" -> "rating"
            else -> "latest"
        }
        val cacheKey = "id:series:$s:$page"
        getCached<List<MovieItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }

        val json = getJson("$base/id-series?sort=$s&page=$page") ?: return emptyList()
        val arr = json.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<MovieItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            val link = o.optString("link").trim()
            if (title.isEmpty() || !isIdMovieUrl(link)) continue
            out.add(
                MovieItem(
                    title = title,
                    link = link,
                    thumbnail = o.optString("thumbnail").takeIf { it.startsWith("http") },
                    rating = o.optString("rating").takeIf { it.isNotBlank() && it != "null" },
                    year = o.optString("year").takeIf { it.isNotBlank() && it != "null" },
                    quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                    duration = null,
                    isSeries = true
                )
            )
        }
        if (out.isNotEmpty()) {
            cache[cacheKey] = CacheEntry(System.currentTimeMillis() + CATALOG_TTL_MS, out)
        }
        return out
    }

    fun fetchEpisodePlayers(rawUrl: String): List<PlayerServer> {
        val base = proxyBaseUrl.trim().trimEnd('/')
        if (base.isEmpty() || !isIdEpisodeUrl(rawUrl)) return emptyList()
        val epSlug = rawUrl.removePrefix("${SCHEME}episode/").trim('/')
        if (epSlug.isEmpty()) return emptyList()
        val cacheKey = "id:ep:$epSlug"
        getCached<List<PlayerServer>>(cacheKey)?.let { return it }

        val enc = URLEncoder.encode(epSlug, "UTF-8")
        val json = getJson("$base/id-episode?slug=$enc") ?: return emptyList()
        val playersArr = json.optJSONArray("players") ?: return emptyList()
        val players = ArrayList<PlayerServer>()
        for (i in 0 until playersArr.length()) {
            val p = playersArr.optJSONObject(i) ?: continue
            val embed = p.optString("embedUrl").trim()
            if (!embed.startsWith("http")) continue
            val info = MirrorSupport.identify(embed)
            players.add(
                PlayerServer(
                    name = p.optString("name").ifBlank { info.displayName },
                    server = p.optString("server").ifBlank { info.key },
                    embedUrl = embed,
                    referer = p.optString("referer").ifBlank { MirrorSupport.preferredReferer(embed, "") }
                )
            )
        }
        val livePlayers = filterLiveStreamtapePlayers(players)
        val sortedPlayers = livePlayers.sortedBy { MirrorSupport.identify(it.embedUrl).priority }
        if (sortedPlayers.isNotEmpty()) {
            cache[cacheKey] = CacheEntry(System.currentTimeMillis() + DETAIL_TTL_MS, sortedPlayers)
        }
        return sortedPlayers
    }

    fun fetchDetail(rawUrl: String): MovieDetail? {
        val base = proxyBaseUrl.trim().trimEnd('/')
        if (base.isEmpty() || !isIdMovieUrl(rawUrl)) return null
        val slug = rawUrl.removePrefix(SCHEME).trim('/')
        if (slug.isEmpty()) return null
        val cacheKey = "id:detail:$slug"
        getCached<MovieDetail>(cacheKey)?.let { return it }

        val enc = URLEncoder.encode(slug, "UTF-8")
        val json = getJson("$base/id-movie/detail?slug=$enc") ?: return null
        if (!json.optBoolean("ok", false)) return null

        val playersArr = json.optJSONArray("players")
        val players = ArrayList<PlayerServer>()
        if (playersArr != null) {
            for (i in 0 until playersArr.length()) {
                val p = playersArr.optJSONObject(i) ?: continue
                val embed = p.optString("embedUrl").trim()
                if (!embed.startsWith("http")) continue
                val info = MirrorSupport.identify(embed)
                players.add(
                    PlayerServer(
                        name = p.optString("name").ifBlank { info.displayName },
                        server = p.optString("server").ifBlank { info.key },
                        embedUrl = embed,
                        referer = p.optString("referer").ifBlank { MirrorSupport.preferredReferer(embed, "") }
                    )
                )
            }
        }
        val livePlayers = filterLiveStreamtapePlayers(players)
        val sortedPlayers = livePlayers.sortedBy { MirrorSupport.identify(it.embedUrl).priority }
        val rawSyn = json.optString("synopsis").trim()
        val cleanSyn = if (
            rawSyn.matches(Regex("""^.*\(\d{4}\)\s*trailer\.?$""", RegexOption.IGNORE_CASE)) ||
            rawSyn.equals("trailer", ignoreCase = true)
        ) "" else rawSyn
        val isSeries = json.optBoolean("isSeries", isIdSeriesUrl(rawUrl))
        val seasonsMap = linkedMapOf<String, List<EpisodeItem>>()
        val seasonsObj = json.optJSONObject("seasons")
        if (seasonsObj != null) {
            val keys = seasonsObj.keys()
            while (keys.hasNext()) {
                val sName = keys.next()
                val arr = seasonsObj.optJSONArray(sName) ?: continue
                val eps = ArrayList<EpisodeItem>(arr.length())
                for (i in 0 until arr.length()) {
                    val eo = arr.optJSONObject(i) ?: continue
                    val eUrl = eo.optString("url").trim()
                    if (eUrl.isEmpty()) continue
                    eps.add(
                        EpisodeItem(
                            season = eo.optString("season").ifBlank { sName },
                            episodeNo = eo.optInt("episodeNo", i + 1),
                            title = eo.optString("title").ifBlank { "Episode ${i + 1}" },
                            url = eUrl
                        )
                    )
                }
                if (eps.isNotEmpty()) seasonsMap[sName] = eps
            }
        }
        val detail = MovieDetail(
            title = json.optString("title").ifBlank { slug },
            poster = json.optString("poster").takeIf { it.startsWith("http") },
            synopsis = cleanSyn,
            tags = json.optString("tags").orEmpty(),
            details = json.optString("details").orEmpty(),
            isSeries = isSeries,
            players = sortedPlayers,
            seasons = seasonsMap,
            trailerYoutubeKey = json.optString("trailerYoutubeKey").orEmpty(),
            tmdbId = json.optInt("tmdbId", 0),
            backdropUrl = json.optString("backdropUrl").orEmpty(),
            logoUrl = json.optString("logoUrl").orEmpty(),
            tmdbRating = json.optString("rating").orEmpty()
        )
        if (sortedPlayers.isNotEmpty() || seasonsMap.isNotEmpty()) {
            cache[cacheKey] = CacheEntry(System.currentTimeMillis() + DETAIL_TTL_MS, detail)
        }
        return detail
    }
}
