package com.nontonin.app

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class TmdbMeta(
    val backdropUrl: String,
    val youtubeKey: String,
    val overview: String,
    val rating: String,
    val logoUrl: String = "",
    val certification: String = "",
    val runtimeMinutes: Int = 0,
    val cast: String = "",
    val director: String = "",
    val tmdbId: Int = 0,
    val recommendations: List<String> = emptyList(),
    val wideBackdropUrl: String = backdropUrl.replace("/w1280/", "/w780/")
)

object TmdbClient {
    private const val API_BASE = "https://api.themoviedb.org/3"
    private const val IMG_BACKDROP = "https://image.tmdb.org/t/p/w1280"
    private const val IMG_WIDE = "https://image.tmdb.org/t/p/w780"
    private const val IMG_LOGO = "https://image.tmdb.org/t/p/w500"
    private const val IMG_STILL = "https://image.tmdb.org/t/p/w300"
    private const val TTL_MS = 24 * 60 * 60_000L
    private const val MISS_TTL_MS = 30 * 60_000L
    private const val PREFS_NAME = "tmdb_meta_cache_v3"
    private const val MAX_DISK_ENTRIES = 400

    /** Dedicated fast thread pool so TMDB art never waits behind LK21 scraping or trailer resolution. */
    val executor: ThreadPoolExecutor = ThreadPoolExecutor(6, 6, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }

    private data class CacheEntry(val expiresAt: Long, val meta: TmdbMeta?)
    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val inFlight = ConcurrentHashMap<String, CountDownLatch>()
    private val seasonStillsCache = ConcurrentHashMap<String, Map<Int, String>>()
    @Volatile
    private var diskLoaded = false

    private val CLEAN_PATTERNS = listOf(
        Regex("\\[[^\\]]*\\]"),
        Regex("\\(\\d{4}\\)"),
        Regex("\\b(sub(?:title)?\\s*indo(?:nesia)?|full\\s*movie|bluray|web-?dl|webrip|hdrip|hdcam|camrip|dvdrip|4k|uhd|1080p|720p|480p|hd|batch|ongoing|completed?|ova|ona|specials?|the\\s+animation)\\b", RegexOption.IGNORE_CASE),
        Regex("\\b\\d+(?:st|nd|rd|th)\\s*season\\b", RegexOption.IGNORE_CASE),
        Regex("\\b(?:final\\s*season|season\\s*\\d+|s\\d+|part\\s*\\d+|cour\\s*\\d+|chapter\\s*\\d+)\\b", RegexOption.IGNORE_CASE),
        Regex("\\beps?\\.?\\s*\\d+(?:\\s*[-–]\\s*\\d+)?\\b", RegexOption.IGNORE_CASE),
        Regex("\\s+[-–:]\\s*$")
    )

    private fun buildCacheKey(rawTitle: String, year: String?, isSeries: Boolean): Pair<String, String>? {
        val cleaned = cleanTitle(rawTitle)
        if (cleaned.length < 2) return null
        val y = (year ?: "").filter { it.isDigit() }.take(4)
        val kind = if (isSeries) "tv" else "movie"
        return "$kind|${cleaned.lowercase()}|$y" to cleaned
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
                    val meta = if (o.optBoolean("hit", false)) {
                        val recsArr = o.optJSONArray("rec")
                        val recs = mutableListOf<String>()
                        if (recsArr != null) {
                            for (i in 0 until recsArr.length()) {
                                val r = recsArr.optString(i).trim()
                                if (r.isNotEmpty()) recs.add(r)
                            }
                        }
                        TmdbMeta(
                            backdropUrl = o.optString("bd", ""),
                            youtubeKey = o.optString("yt", ""),
                            overview = o.optString("ov", ""),
                            rating = o.optString("rt", ""),
                            logoUrl = o.optString("lg", ""),
                            certification = o.optString("ct", ""),
                            runtimeMinutes = o.optInt("rm", 0),
                            cast = o.optString("cs", ""),
                            director = o.optString("dr", ""),
                            tmdbId = o.optInt("id", 0),
                            recommendations = recs
                        )
                    } else null
                    cache[k] = CacheEntry(exp, meta)
                }
                if (pruned) editor.apply()
            } catch (_: Throwable) {}
        }
    }

    private fun persistEntry(context: Context, key: String, entry: CacheEntry) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val json = JSONObject().put("exp", entry.expiresAt)
            if (entry.meta != null) {
                val recArr = org.json.JSONArray()
                entry.meta.recommendations.forEach { recArr.put(it) }
                json.put("hit", true)
                    .put("bd", entry.meta.backdropUrl)
                    .put("yt", entry.meta.youtubeKey)
                    .put("ov", entry.meta.overview)
                    .put("rt", entry.meta.rating)
                    .put("lg", entry.meta.logoUrl)
                    .put("ct", entry.meta.certification)
                    .put("rm", entry.meta.runtimeMinutes)
                    .put("cs", entry.meta.cast)
                    .put("dr", entry.meta.director)
                    .put("id", entry.meta.tmdbId)
                    .put("rec", recArr)
            } else {
                json.put("hit", false)
            }
            val editor = prefs.edit()
            if (prefs.all.size > MAX_DISK_ENTRIES) {
                val keys = prefs.all.keys.take(prefs.all.size - MAX_DISK_ENTRIES + 10)
                keys.forEach { editor.remove(it) }
            }
            editor.putString(key, json.toString()).apply()
        } catch (_: Throwable) {}
    }

    fun clearCache() {
        cache.clear()
        seasonStillsCache.clear()
        diskLoaded = false
    }

    fun getCachedSeasonStills(tmdbId: Int, seasonNumber: Int): Map<Int, String>? {
        if (tmdbId <= 0 || seasonNumber < 0) return null
        return seasonStillsCache["$tmdbId|$seasonNumber"]
    }

    fun fetchSeasonStills(context: Context, tmdbId: Int, seasonNumber: Int): Map<Int, String> {
        if (tmdbId <= 0 || seasonNumber < 0) return emptyMap()
        val key = "$tmdbId|$seasonNumber"
        seasonStillsCache[key]?.let { return it }
        val apiKey = AppSettings.tmdbApiKey(context)
        val base = if (apiKey.isNotBlank()) API_BASE else AppSettings.DEFAULT_TMDB_PROXY_BASE
        if (base.isBlank()) return emptyMap()
        val keyParam = if (apiKey.isNotBlank()) "api_key=$apiKey&" else ""
        val json = getJson("$base/tv/$tmdbId/season/$seasonNumber?${keyParam}language=en-US")
            ?: return emptyMap()
        val eps = json.optJSONArray("episodes") ?: return emptyMap()
        val map = LinkedHashMap<Int, String>()
        for (i in 0 until eps.length()) {
            val ep = eps.optJSONObject(i) ?: continue
            val no = ep.optInt("episode_number", 0)
            val still = ep.optString("still_path", "").trim()
            if (no > 0 && still.isNotBlank() && still != "null") {
                map[no] = "$IMG_STILL$still"
            }
        }
        seasonStillsCache[key] = map
        return map
    }

    fun cleanTitle(raw: String): String {
        var s = raw.trim()
        for (re in CLEAN_PATTERNS) {
            s = s.replace(re, " ")
        }
        return s.replace(Regex("\\s+"), " ").trim(' ', '-', ':', '|', '/')
    }

    fun getCached(context: Context, rawTitle: String, year: String?, isSeries: Boolean): TmdbMeta? {
        ensureDiskLoaded(context)
        val (cacheKey, _) = buildCacheKey(rawTitle, year, isSeries) ?: return null
        val entry = cache[cacheKey] ?: return null
        return if (entry.expiresAt > System.currentTimeMillis()) entry.meta else null
    }

    fun fetchMeta(context: Context, rawTitle: String, year: String?, isSeries: Boolean): TmdbMeta? {
        val apiKey = AppSettings.tmdbApiKey(context)

        ensureDiskLoaded(context)
        val (cacheKey, cleaned) = buildCacheKey(rawTitle, year, isSeries) ?: return null
        val y = (year ?: "").filter { it.isDigit() }.take(4)
        val kind = if (isSeries) "tv" else "movie"

        val now = System.currentTimeMillis()
        cache[cacheKey]?.let { entry ->
            if (entry.expiresAt > now) return entry.meta
        }

        // In-flight dedupe: concurrent callers for the same title share 1 HTTP round-trip
        val myLatch = CountDownLatch(1)
        val existing = inFlight.putIfAbsent(cacheKey, myLatch)
        if (existing != null) {
            return try {
                existing.await(10L, TimeUnit.SECONDS)
                cache[cacheKey]?.meta
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }

        return try {
            cache[cacheKey]?.let { if (it.expiresAt > System.currentTimeMillis()) return it.meta }
            val tmdbMeta = try {
                resolve(apiKey, cleaned, y, kind)
                    ?: if (kind == "movie") resolve(apiKey, cleaned, y, "tv")
                    else resolve(apiKey, cleaned, y, "movie")
            } catch (_: Throwable) {
                null
            }

            // Fallback to keyless AniList/Kitsu (via Worker proxy -> direct GraphQL).
            // When TMDB misses (or lacks logoUrl) because of a romaji/subtitle title like "Part 2",
            // retry TMDB using Kitsu/AniList's canonical English/Romaji title so transparent PNG logos hit!
            val meta = when {
                tmdbMeta == null -> {
                    val aniRes = AniListClient.fetchResult(rawTitle, y)
                    if (aniRes != null) {
                        val aliases = listOf(aniRes.englishTitle, aniRes.romajiTitle)
                            .map { cleanTitle(it) }
                            .filter { it.length >= 2 && !it.equals(cleaned, ignoreCase = true) }
                            .distinctBy { it.lowercase() }
                        var aliasTmdb: TmdbMeta? = null
                        for (alias in aliases) {
                            aliasTmdb = try {
                                resolve(apiKey, alias, y, kind)
                                    ?: if (kind == "movie") resolve(apiKey, alias, y, "tv")
                                    else resolve(apiKey, alias, y, "movie")
                            } catch (_: Throwable) { null }
                            if (aliasTmdb != null) break
                        }
                        if (aliasTmdb != null) {
                            val ani = aniRes.meta
                            aliasTmdb.copy(
                                backdropUrl = aliasTmdb.backdropUrl.ifBlank { ani.backdropUrl },
                                wideBackdropUrl = aliasTmdb.wideBackdropUrl.ifBlank { ani.wideBackdropUrl },
                                youtubeKey = aliasTmdb.youtubeKey.ifBlank { ani.youtubeKey },
                                overview = aliasTmdb.overview.ifBlank { ani.overview },
                                rating = aliasTmdb.rating.ifBlank { ani.rating },
                                runtimeMinutes = if (aliasTmdb.runtimeMinutes > 0) aliasTmdb.runtimeMinutes else ani.runtimeMinutes
                            )
                        } else {
                            aniRes.meta
                        }
                    } else null
                }
                tmdbMeta.youtubeKey.isBlank() || tmdbMeta.backdropUrl.isBlank() || tmdbMeta.logoUrl.isBlank() -> {
                    val aniRes = AniListClient.fetchResult(rawTitle, y)
                    if (aniRes != null) {
                        val ani = aniRes.meta
                        var bestLogo = tmdbMeta.logoUrl
                        if (bestLogo.isBlank()) {
                            val eng = cleanTitle(aniRes.englishTitle)
                            if (eng.length >= 2 && !eng.equals(cleaned, ignoreCase = true)) {
                                val engTmdb = try {
                                    resolve(apiKey, eng, y, kind)
                                } catch (_: Throwable) { null }
                                if (engTmdb != null && engTmdb.logoUrl.isNotBlank()) {
                                    bestLogo = engTmdb.logoUrl
                                }
                            }
                        }
                        tmdbMeta.copy(
                            backdropUrl = tmdbMeta.backdropUrl.ifBlank { ani.backdropUrl },
                            wideBackdropUrl = tmdbMeta.wideBackdropUrl.ifBlank { ani.wideBackdropUrl },
                            youtubeKey = tmdbMeta.youtubeKey.ifBlank { ani.youtubeKey },
                            overview = tmdbMeta.overview.ifBlank { ani.overview },
                            rating = tmdbMeta.rating.ifBlank { ani.rating },
                            logoUrl = bestLogo,
                            runtimeMinutes = if (tmdbMeta.runtimeMinutes > 0) tmdbMeta.runtimeMinutes else ani.runtimeMinutes
                        )
                    } else tmdbMeta
                }
                else -> tmdbMeta
            }
            val entry = CacheEntry(
                expiresAt = System.currentTimeMillis() + if (meta != null) TTL_MS else MISS_TTL_MS,
                meta = meta
            )
            cache[cacheKey] = entry
            persistEntry(context, cacheKey, entry)
            meta
        } finally {
            myLatch.countDown()
            inFlight.remove(cacheKey, myLatch)
        }
    }

    private fun resolve(apiKey: String, title: String, year: String, kind: String): TmdbMeta? {
        val q = URLEncoder.encode(title, "UTF-8")
        val yearParam = if (year.length == 4) {
            if (kind == "tv") "&first_air_date_year=$year" else "&year=$year"
        } else ""
        val base = if (apiKey.isNotBlank()) API_BASE else AppSettings.DEFAULT_TMDB_PROXY_BASE
        if (base.isBlank()) return null
        val keyParam = if (apiKey.isNotBlank()) "api_key=$apiKey&" else ""
        var json = getJson("$base/search/$kind?${keyParam}query=$q&include_adult=false$yearParam")
        var results = json?.optJSONArray("results")
        if ((results == null || results.length() == 0) && yearParam.isNotEmpty()) {
            json = getJson("$base/search/$kind?${keyParam}query=$q&include_adult=false")
            results = json?.optJSONArray("results")
        }
        if ((results == null || results.length() == 0) && (title.contains(':') || title.contains(" - "))) {
            val shortTitle = title.substringBefore(':').substringBefore(" - ").trim()
            if (shortTitle.length >= 4 && !shortTitle.equals(title, ignoreCase = true)) {
                val sq = URLEncoder.encode(shortTitle, "UTF-8")
                json = getJson("$base/search/$kind?${keyParam}query=$sq&include_adult=false")
                results = json?.optJSONArray("results")
            }
        }
        if (results == null || results.length() == 0) return null

        var chosen: JSONObject? = null
        for (i in 0 until minOf(results.length(), 5)) {
            val item = results.optJSONObject(i) ?: continue
            if (!item.optString("backdrop_path").isNullOrBlank()) {
                chosen = item
                break
            }
        }
        if (chosen == null) chosen = results.optJSONObject(0) ?: return null

        val id = chosen.optInt("id", 0)
        if (id <= 0) return null

        // Single fast detail request including translations (Indonesian overview + English assets in 1 call!)
        val append = "videos,images,credits,release_dates,content_ratings,translations,recommendations"
        val detail = getJson("$base/$kind/$id?${keyParam}language=en-US&append_to_response=$append&include_image_language=en,id,null")

        val backdropPath = detail?.optString("backdrop_path").orEmpty()
            .ifBlank { chosen.optString("backdrop_path").orEmpty() }

        val overview = pickIndonesianTranslationOverview(detail)
            .ifBlank { detail?.optString("overview").orEmpty() }
            .ifBlank { chosen.optString("overview").orEmpty() }

        val vote = detail?.optDouble("vote_average", 0.0)?.takeIf { it > 0 }
            ?: chosen.optDouble("vote_average", 0.0).takeIf { it > 0 }
        val rating = if (vote != null) String.format("%.1f", vote) else ""

        val ytKey = pickBestYoutubeKey(detail) ?: ""
        val logoUrl = pickBestLogoUrl(detail)
        val certification = pickCertification(detail, kind)
        val runtimeMinutes = pickRuntimeMinutes(detail, kind)
        val cast = pickCast(detail)
        val director = pickDirector(detail, kind)
        val recs = pickRecommendations(detail)

        if (backdropPath.isBlank() && ytKey.isBlank() && logoUrl.isBlank()) return null

        val hasBackdrop = backdropPath.isNotBlank() && backdropPath != "null"
        return TmdbMeta(
            backdropUrl = if (hasBackdrop) "$IMG_BACKDROP$backdropPath" else "",
            youtubeKey = ytKey,
            overview = if (overview != "null") overview else "",
            rating = rating,
            logoUrl = logoUrl,
            certification = certification,
            runtimeMinutes = runtimeMinutes,
            cast = cast,
            director = director,
            tmdbId = id,
            recommendations = recs,
            wideBackdropUrl = if (hasBackdrop) "$IMG_WIDE$backdropPath" else ""
        )
    }

    private fun pickIndonesianTranslationOverview(detail: JSONObject?): String {
        val arr = detail?.optJSONObject("translations")?.optJSONArray("translations") ?: return ""
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            if (t.optString("iso_639_1").equals("id", ignoreCase = true)) {
                val ov = t.optJSONObject("data")?.optString("overview", "").orEmpty().trim()
                if (ov.isNotBlank() && ov != "null") return ov
            }
        }
        return ""
    }

    private fun pickBestLogoUrl(detail: JSONObject?): String {
        val logos = detail?.optJSONObject("images")?.optJSONArray("logos") ?: return ""
        var bestPath = ""
        var bestScore = -1.0
        for (i in 0 until logos.length()) {
            val l = logos.optJSONObject(i) ?: continue
            val path = l.optString("file_path", "").trim()
            if (path.isBlank() || path == "null" || path.endsWith(".svg", ignoreCase = true)) continue
            val lang = l.optString("iso_639_1", "").lowercase()
            val voteAvg = l.optDouble("vote_average", 0.0)
            val width = l.optInt("width", 0)
            var score = voteAvg * 2.0 + (width / 1000.0)
            if (lang == "en") score += 20.0
            else if (lang == "id") score += 18.0
            else if (lang.isBlank() || lang == "null") score += 10.0
            if (path.endsWith(".png", ignoreCase = true)) score += 3.0
            if (score > bestScore) {
                bestScore = score
                bestPath = path
            }
        }
        return if (bestPath.isNotBlank()) "$IMG_LOGO$bestPath" else ""
    }

    private fun pickCertification(detail: JSONObject?, kind: String): String {
        if (detail == null) return ""
        if (kind == "tv") {
            val arr = detail.optJSONObject("content_ratings")?.optJSONArray("results") ?: return ""
            var idCert = ""
            var usCert = ""
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cc = o.optString("iso_3166_1", "")
                val r = o.optString("rating", "").trim()
                if (r.isBlank()) continue
                if (cc == "ID") idCert = r
                else if (cc == "US") usCert = r
            }
            return normalizeCert(idCert.ifBlank { usCert })
        } else {
            val arr = detail.optJSONObject("release_dates")?.optJSONArray("results") ?: return ""
            var idCert = ""
            var usCert = ""
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val cc = o.optString("iso_3166_1", "")
                if (cc != "ID" && cc != "US") continue
                val rels = o.optJSONArray("release_dates") ?: continue
                for (j in 0 until rels.length()) {
                    val r = rels.optJSONObject(j)?.optString("certification", "")?.trim().orEmpty()
                    if (r.isNotBlank()) {
                        if (cc == "ID") idCert = r else usCert = r
                        break
                    }
                }
            }
            return normalizeCert(idCert.ifBlank { usCert })
        }
    }

    private fun normalizeCert(raw: String): String {
        val c = raw.trim().uppercase()
        return when (c) {
            "SU", "G", "TV-G", "TV-Y" -> "SU"
            "PG", "TV-PG", "TV-Y7" -> "7+"
            "PG-13", "13+", "TV-14", "14+" -> "13+"
            "16+", "17+" -> "16+"
            "R", "NC-17", "TV-MA", "18+", "21+" -> "18+"
            else -> c.take(6)
        }
    }

    private fun pickRuntimeMinutes(detail: JSONObject?, kind: String): Int {
        if (detail == null) return 0
        if (kind == "tv") {
            val arr = detail.optJSONArray("episode_run_time")
            if (arr != null && arr.length() > 0) return arr.optInt(0, 0).coerceAtLeast(0)
            return detail.optJSONObject("last_episode_to_air")?.optInt("runtime", 0) ?: 0
        }
        return detail.optInt("runtime", 0).coerceAtLeast(0)
    }

    private fun pickCast(detail: JSONObject?): String {
        val cast = detail?.optJSONObject("credits")?.optJSONArray("cast") ?: return ""
        val names = mutableListOf<String>()
        for (i in 0 until minOf(cast.length(), 4)) {
            val n = cast.optJSONObject(i)?.optString("name", "")?.trim().orEmpty()
            if (n.isNotBlank()) names.add(n)
        }
        return names.joinToString(", ")
    }

    private fun pickDirector(detail: JSONObject?, kind: String): String {
        if (detail == null) return ""
        if (kind == "tv") {
            val creators = detail.optJSONArray("created_by")
            if (creators != null && creators.length() > 0) {
                val n = creators.optJSONObject(0)?.optString("name", "")?.trim().orEmpty()
                if (n.isNotBlank()) return n
            }
        }
        val crew = detail.optJSONObject("credits")?.optJSONArray("crew") ?: return ""
        for (i in 0 until crew.length()) {
            val o = crew.optJSONObject(i) ?: continue
            if (o.optString("job").equals("Director", ignoreCase = true)) {
                return o.optString("name", "").trim()
            }
        }
        return ""
    }

    private fun pickRecommendations(detail: JSONObject?): List<String> {
        val res = detail?.optJSONObject("recommendations")?.optJSONArray("results") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(res.length(), 14)) {
            val o = res.optJSONObject(i) ?: continue
            val t = o.optString("title").ifBlank { o.optString("name") }.trim()
            if (t.isNotBlank() && t != "null") out.add(t)
        }
        return out
    }

    private fun pickBestYoutubeKey(detail: JSONObject?): String? {
        val vids = detail?.optJSONObject("videos")?.optJSONArray("results") ?: return null
        var bestKey: String? = null
        var bestScore = -1
        for (i in 0 until vids.length()) {
            val v = vids.optJSONObject(i) ?: continue
            if (!v.optString("site").equals("YouTube", ignoreCase = true)) continue
            val key = v.optString("key").trim()
            if (key.isEmpty()) continue
            val type = v.optString("type")
            val official = v.optBoolean("official", false)
            var score = 0
            if (type.equals("Trailer", ignoreCase = true)) score += 10
            else if (type.equals("Teaser", ignoreCase = true)) score += 7
            else if (type.equals("Clip", ignoreCase = true)) score += 3
            if (official) score += 4
            if (score > bestScore) {
                bestScore = score
                bestKey = key
            }
        }
        return bestKey
    }

    private fun getJson(urlStr: String): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_500
                readTimeout = 6_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            JSONObject(body)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
