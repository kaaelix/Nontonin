package com.nontonin.desktop

import com.nontonin.app.AnimasuClient
import com.nontonin.app.Lk21Client
import com.nontonin.app.MirrorSupport
import com.nontonin.app.MovieDetail
import com.nontonin.app.PlayerServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class DesktopEpisode(
    val season: String,
    val number: Int,
    val title: String,
    val url: String
)

data class DesktopServer(
    val label: String,
    val serverKey: String,
    val embedUrl: String,
    val referer: String,
    val streamType: String = "Embed"
)

data class DesktopPlayableStream(
    val url: String,
    val referer: String,
    val isDirect: Boolean,
    val label: String,
    val variants: List<DesktopQualityVariant> = emptyList()
)

data class DesktopScrapedDetail(
    val title: String,
    val sourceUrl: String,
    val synopsis: String,
    val posterUrl: String,
    val isSeries: Boolean,
    val seasons: Map<String, List<DesktopEpisode>>,
    val players: List<DesktopServer>,
    val trailerKey: String = ""
)

data class DesktopSearchHit(
    val title: String,
    val url: String,
    val isSeries: Boolean,
    val isAnime: Boolean
)

enum class DesktopSourceStatus {
    LOADING, FOUND, BLOCKED, NOT_FOUND, ERROR
}

data class DesktopSourceResult(
    val status: DesktopSourceStatus,
    val detail: DesktopScrapedDetail? = null,
    val blockedUrl: String = "",
    val message: String = ""
)

/**
 * Thin wrapper delegating 100% of scraping, search, episodes, server priority,
 * and stream resolution directly to the shared `:core` engine (`Lk21Client`, `AnimasuClient`,
 * `MirrorSupport`, `CastExtractor`, `HydraxExtractor`).
 * Zero duplicated scraper logic!
 */
object DesktopScraper {

    fun isAnimeUrl(url: String): Boolean = AnimasuClient.isAnimasuUrl(url)

    suspend fun checkBlockedMirrorUrl(): String? = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        Lk21Client.clearBlockedFlag()
        Lk21Client.fetchPopular(1)
        Lk21Client.consumeBlockedUrl()?.takeIf { it.isNotBlank() }
    }

    private fun normalizeQueries(title: String): List<String> {
        val clean = title.replace(Regex("""\(\d{4}\)"""), "").trim()
        val list = linkedSetOf<String>()
        if (clean.isNotBlank()) list.add(clean)
        if (clean.contains(":")) {
            val before = clean.substringBefore(":").trim()
            if (before.length >= 3) list.add(before)
            val after = clean.substringAfter(":").trim()
            if (after.length >= 4) list.add(after)
        }
        val words = clean.split(Regex("""\s+""")).filter { it.isNotBlank() }
        if (words.size > 3) list.add(words.take(3).joinToString(" "))
        return list.toList()
    }

    private fun mapServer(s: PlayerServer): DesktopServer {
        val info = MirrorSupport.identify(s.embedUrl)
        val low = s.embedUrl.lowercase()
        val streamType = when {
            s.server == "p2p" || low.contains("playcdn") || low.contains(".m3u8") -> "HLS Direct"
            s.server == "hydrax" || s.server == "cast" -> "Direct / Web"
            low.contains(".mp4") || low.contains(".webm") || low.contains("googlevideo.com/videoplayback") -> "MP4 Direct"
            else -> info.displayName
        }
        return DesktopServer(
            label = s.name,
            serverKey = s.server,
            embedUrl = s.embedUrl,
            referer = s.referer,
            streamType = streamType
        )
    }

    private fun mapDetail(sourceUrl: String, d: MovieDetail): DesktopScrapedDetail {
        val seasons = LinkedHashMap<String, List<DesktopEpisode>>()
        for ((sk, list) in d.seasons) {
            seasons[sk] = list.map { ep ->
                DesktopEpisode(
                    season = ep.season.ifBlank { sk },
                    number = ep.episodeNo,
                    title = ep.title,
                    url = ep.url
                )
            }
        }
        return DesktopScrapedDetail(
            title = d.title,
            sourceUrl = sourceUrl,
            synopsis = d.synopsis,
            posterUrl = d.poster.orEmpty(),
            isSeries = d.isSeries,
            seasons = seasons,
            players = d.players.map(::mapServer),
            trailerKey = d.trailerYoutubeKey
        )
    }

    suspend fun searchSourceHits(query: String, isSeries: Boolean, isAnime: Boolean): Pair<List<DesktopSearchHit>, String> =
        withContext(Dispatchers.IO) {
            DesktopCoreBridge.ensureInit()
            Lk21Client.clearBlockedFlag()
            val clean = query.trim()
            if (clean.isBlank()) return@withContext emptyList<DesktopSearchHit>() to ""
            val items = if (isAnime) {
                AnimasuClient.search(clean, 1)
            } else {
                Lk21Client.searchAll(clean, 1)
            }
            val blocked = Lk21Client.consumeBlockedUrl().orEmpty()
            val hits = items.map { m ->
                DesktopSearchHit(
                    title = m.title,
                    url = m.link,
                    isSeries = m.isSeries,
                    isAnime = AnimasuClient.isAnimasuUrl(m.link)
                )
            }.take(12)
            hits to blocked
        }

    suspend fun resolveItemSource(item: DesktopMediaItem): DesktopSourceResult = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        if (item.id.startsWith("http://") || item.id.startsWith("https://")) {
            val detail = fetchDetail(item.id)
            if (detail != null) {
                return@withContext DesktopSourceResult(
                    status = if (detail.players.isNotEmpty() || detail.seasons.isNotEmpty()) DesktopSourceStatus.FOUND else DesktopSourceStatus.NOT_FOUND,
                    detail = detail,
                    message = if (detail.players.isNotEmpty() || detail.seasons.isNotEmpty()) "" else "Stream belum tersedia"
                )
            }
            val blocked = Lk21Client.consumeBlockedUrl().orEmpty()
            if (blocked.isNotBlank()) {
                return@withContext DesktopSourceResult(
                    status = DesktopSourceStatus.BLOCKED,
                    blockedUrl = blocked,
                    message = "Verifikasi diperlukan"
                )
            }
        }
        resolveSourceWithStatus(item.title, item.isSeries, item.isAnime)
    }

    suspend fun resolveSourceWithStatus(title: String, isSeries: Boolean, isAnime: Boolean): DesktopSourceResult =
        withContext(Dispatchers.IO) {
            DesktopCoreBridge.ensureInit()
            var blocked = ""
            for (q in normalizeQueries(title)) {
                val (hits, bUrl) = searchSourceHits(q, isSeries, isAnime)
                if (bUrl.isNotBlank() && blocked.isBlank()) blocked = bUrl
                if (hits.isEmpty()) continue
                val low = q.lowercase()
                val best = hits.maxByOrNull { h ->
                    val ht = h.title.lowercase()
                    when {
                        ht == low && h.isSeries == isSeries -> 100
                        ht == low -> 85
                        ht.contains(low) && h.isSeries == isSeries -> 70
                        low.contains(ht) && ht.length >= 4 -> 60
                        h.isSeries == isSeries -> 30
                        else -> 10
                    }
                } ?: continue
                val detail = fetchDetail(best.url)
                if (detail != null) {
                    return@withContext DesktopSourceResult(
                        status = if (detail.players.isNotEmpty() || detail.seasons.isNotEmpty()) DesktopSourceStatus.FOUND else DesktopSourceStatus.NOT_FOUND,
                        detail = detail,
                        message = if (detail.players.isNotEmpty() || detail.seasons.isNotEmpty()) "" else "Stream belum tersedia"
                    )
                }
                val bAfter = Lk21Client.consumeBlockedUrl().orEmpty()
                if (bAfter.isNotBlank()) {
                    return@withContext DesktopSourceResult(
                        status = DesktopSourceStatus.BLOCKED,
                        blockedUrl = bAfter,
                        message = "Verifikasi diperlukan"
                    )
                }
            }
            if (blocked.isNotBlank()) {
                DesktopSourceResult(
                    status = DesktopSourceStatus.BLOCKED,
                    blockedUrl = blocked,
                    message = "Verifikasi diperlukan"
                )
            } else {
                DesktopSourceResult(
                    status = DesktopSourceStatus.NOT_FOUND,
                    message = "Judul belum ditemukan"
                )
            }
        }

    suspend fun fetchDetail(sourceUrl: String): DesktopScrapedDetail? = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        Lk21Client.clearBlockedFlag()
        val d = Lk21Client.fetchDetail(sourceUrl) ?: return@withContext null
        mapDetail(sourceUrl, d)
    }

    suspend fun fetchEpisodePlayers(episodeUrl: String): List<DesktopServer> = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        Lk21Client.fetchEpisodePlayers(episodeUrl).map(::mapServer)
    }

    /** Calls the EXACT same `:core` `Lk21Client.resolveDirectStream` (P2P, Hydrax R2 via loopback proxy, Cast, MP4/HLS)! */
    suspend fun resolvePlayableStream(server: DesktopServer): DesktopPlayableStream = withContext(Dispatchers.IO) {
        DesktopCoreBridge.ensureInit()
        val direct = Lk21Client.resolveDirectStream(server.embedUrl, server.referer)
        if (direct != null) {
            val mappedUrl: (String) -> String = { rawUrl ->
                val r2 = direct.r2Specs[rawUrl]
                if (r2 != null) DesktopR2Proxy.register(rawUrl, r2) else rawUrl
            }
            val defaultUrl = mappedUrl(direct.url)
            val variants = direct.variants.map { v ->
                DesktopQualityVariant(label = v.label, url = mappedUrl(v.url))
            }
            val isR2Proxied = direct.r2Specs.isNotEmpty()
            DesktopPlayableStream(
                url = defaultUrl,
                referer = if (isR2Proxied) "" else direct.referer.ifBlank { server.referer },
                isDirect = true,
                label = direct.sourceLabel.ifBlank { server.label },
                variants = variants
            )
        } else {
            DesktopPlayableStream(
                url = server.embedUrl,
                referer = server.referer,
                isDirect = false,
                label = server.label
            )
        }
    }
}
