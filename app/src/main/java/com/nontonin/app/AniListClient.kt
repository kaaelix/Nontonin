package com.nontonin.app

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Keyless AniList GraphQL client used as an anime metadata & trailer source.
 * Tries optional Cloudflare Worker edge-cache proxy (`/anilist?q=...`) first,
 * then automatically falls back to direct `https://graphql.anilist.co`.
 */
object AniListClient {
    private const val DIRECT_GRAPHQL_URL = "https://graphql.anilist.co"
    private const val TTL_MS = 6 * 60 * 60_000L
    private const val MISS_TTL_MS = 30 * 60_000L

    @Volatile
    var proxyBaseUrl: String = ""

    private data class CacheEntry(val expiresAt: Long, val result: AniListResult?)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val ANIME_NOISE_RE = Regex(
        """\b(?:sub(?:title)?\s*indo(?:nesia)?|batch|ongoing|complete|completed|episode\s*\d+|eps?\s*\d+|ova|ona|specials?|movie|the\s+animation|final\s*season|part\s*\d+|cour\s*\d+)\b""",
        RegexOption.IGNORE_CASE
    )
    private val YEAR_PAREN_RE = Regex("""\s*\(\d{4}\)\s*""")
    private val BRACKET_TAG_RE = Regex("""\s*\[[^\]]*\]\s*""")
    private val SEASON_RE = Regex("""\s*[-:]?\s*(?:\d+(?:st|nd|rd|th)\s*season|(?:season|s)\s*\d+)\b""", RegexOption.IGNORE_CASE)
    private val HTML_TAG_RE = Regex("""<[^>]+>""")
    private val MULTI_SPACE_RE = Regex("""\s+""")

    private const val GRAPHQL_QUERY =
        "query (\$search: String, \$year: Int) { " +
            "Media(search: \$search, type: ANIME, seasonYear: \$year, sort: [SEARCH_MATCH, POPULARITY_DESC]) { " +
            "id title { romaji english native } bannerImage coverImage { extraLarge large } " +
            "description(asHtml: false) averageScore episodes duration genres status seasonYear trailer { id site } } }"

    data class AniListResult(
        val meta: TmdbMeta,
        val englishTitle: String = "",
        val romajiTitle: String = ""
    )

    internal fun cleanAnimeTitle(raw: String): String {
        return raw
            .replace(BRACKET_TAG_RE, " ")
            .replace(YEAR_PAREN_RE, " ")
            .replace(SEASON_RE, " ")
            .replace(ANIME_NOISE_RE, " ")
            .replace(MULTI_SPACE_RE, " ")
            .trim(' ', '-', ':', '|')
    }

    internal fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(HTML_TAG_RE, "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .trim()
    }

    internal fun parseResponse(jsonBody: String): TmdbMeta? = parseResult(jsonBody)?.meta

    internal fun parseResult(jsonBody: String): AniListResult? {
        return try {
            val root = JSONObject(jsonBody)
            val media = root.optJSONObject("data")?.optJSONObject("Media") ?: return null
            val banner = media.optString("bannerImage").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
            val coverObj = media.optJSONObject("coverImage")
            val cover = coverObj?.optString("extraLarge")?.takeIf { it.isNotBlank() && it != "null" }
                ?: coverObj?.optString("large")?.takeIf { it.isNotBlank() && it != "null" }
                ?: ""
            val backdrop = banner.ifBlank { cover }
            val trailerObj = media.optJSONObject("trailer")
            val ytKey = if (trailerObj?.optString("site").equals("youtube", ignoreCase = true)) {
                trailerObj?.optString("id")?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
            } else ""
            val overview = stripHtml(media.optString("description").takeIf { it != "null" }.orEmpty())
            val score = media.optInt("averageScore", 0)
            val rating = if (score > 0) String.format(java.util.Locale.US, "%.1f", score / 10.0) else ""
            val runtime = media.optInt("duration", 0).coerceAtLeast(0)
            val titleObj = media.optJSONObject("title")
            val english = titleObj?.optString("english")?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()
            val romaji = titleObj?.optString("romaji")?.takeIf { it.isNotBlank() && it != "null" }.orEmpty()

            if (backdrop.isBlank() && ytKey.isBlank() && overview.isBlank()) return null

            AniListResult(
                meta = TmdbMeta(
                    backdropUrl = backdrop,
                    youtubeKey = ytKey,
                    overview = overview,
                    rating = rating,
                    logoUrl = "",
                    certification = "",
                    runtimeMinutes = runtime,
                    cast = "",
                    director = "",
                    tmdbId = 0,
                    recommendations = emptyList(),
                    wideBackdropUrl = backdrop
                ),
                englishTitle = english,
                romajiTitle = romaji
            )
        } catch (_: Throwable) {
            null
        }
    }

    fun fetchMeta(rawTitle: String, year: String? = null): TmdbMeta? = fetchResult(rawTitle, year)?.meta

    fun fetchResult(rawTitle: String, year: String? = null): AniListResult? {
        val cleaned = cleanAnimeTitle(rawTitle)
        if (cleaned.length < 2) return null
        val y = (year ?: "").filter { it.isDigit() }.take(4).takeIf { it.length == 4 }
        val key = "${cleaned.lowercase()}|${y.orEmpty()}"
        val now = System.currentTimeMillis()
        cache[key]?.let { if (it.expiresAt > now) return it.result }

        val result = fetchViaProxy(cleaned, y)
            ?: fetchDirect(cleaned, y)
            ?: if (y != null) fetchViaProxy(cleaned, null) ?: fetchDirect(cleaned, null) else null

        cache[key] = CacheEntry(
            expiresAt = System.currentTimeMillis() + if (result != null) TTL_MS else MISS_TTL_MS,
            result = result
        )
        return result
    }

    private fun fetchViaProxy(title: String, year: String?): AniListResult? {
        val base = proxyBaseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return null
        var conn: HttpURLConnection? = null
        return try {
            val qEnc = URLEncoder.encode(title, "UTF-8")
            val yParam = if (year != null) "&year=$year" else ""
            conn = (URL("$base/anilist?q=$qEnc$yParam").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_500
                readTimeout = 5_500
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            parseResult(body)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchDirect(title: String, year: String?): AniListResult? {
        var conn: HttpURLConnection? = null
        return try {
            val vars = JSONObject().put("search", title)
            if (year != null) vars.put("year", year.toInt())
            val payload = JSONObject()
                .put("query", GRAPHQL_QUERY)
                .put("variables", vars)
                .toString()

            conn = (URL(DIRECT_GRAPHQL_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Nontonin/2.1")
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            parseResult(body)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
