package com.nontonin.app

import java.util.Base64
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object AnimasuClient {
    const val BASE_URL = "https://animasu.dog"
    @Volatile private var resolvedBaseUrl: String = BASE_URL
    /** Optional platform hook returning [romajiTitle, englishTitle] aliases (via Worker Kitsu/AniList) when direct search misses. */
    @Volatile var aliasResolver: ((query: String) -> List<String>)? = null
    private const val CATALOG_TTL_MS = 5 * 60_000L
    private const val DETAIL_TTL_MS = 10 * 60_000L
    private const val GENRES_TTL_MS = 30 * 60_000L
    private const val PAGES_PER_BATCH = 3

    private val ENGLISH_GENRE_ALIASES = mapOf(
        "action" to "aksi",
        "adventure" to "petualangan",
        "comedy" to "komedi",
        "fantasy" to "fantasi",
        "mystery" to "misteri",
        "romance" to "romansa",
        "school" to "sekolahan",
        "sports" to "olahraga",
        "sport" to "olahraga",
        "magic" to "sihir",
        "supernatural" to "supranatural",
        "psychological" to "psikologis",
        "historical" to "sejarah",
        "military" to "militer",
        "music" to "musik",
        "police" to "polisi",
        "parody" to "parodi",
        "war" to "perang",
        "vampire" to "vampir",
        "space" to "luar-angkasa",
        "kids" to "anak-anak",
        "demons" to "iblis",
        "cars" to "mobil"
    )

    // Verified live Indonesian genre slugs from v21.animasu.dog/pencarian/
    val FALLBACK_ANIME_GENRES: List<GenreItem> = listOf(
        "Aksi" to "aksi",
        "Anak-Anak" to "anak-anak",
        "Antariksa" to "luar-angkasa",
        "Avant Garde" to "avant-garde",
        "Dimensia" to "dementia",
        "Donghua" to "donghua",
        "Drama" to "drama",
        "Ecchi" to "ecchi",
        "Fantasi" to "fantasi",
        "Fantasi Urban" to "fantasi-urban",
        "Game" to "game",
        "Gourmet" to "gourmet",
        "Harem" to "harem",
        "Horror" to "horror",
        "Iblis" to "iblis",
        "Isekai" to "isekai",
        "Josei" to "josei",
        "Ketegangan" to "suspense",
        "Komedi" to "komedi",
        "Live Action" to "live-action",
        "Makanan" to "makanan",
        "Martial Arts" to "martial-arts",
        "Medis" to "medical",
        "Militer" to "militer",
        "Misteri" to "misteri",
        "Mitologi" to "mitologi",
        "Mobil" to "mobil",
        "Musik" to "musik",
        "Olahraga" to "olahraga",
        "Parodi" to "parodi",
        "Perang" to "perang",
        "Petualangan" to "petualangan",
        "Polisi" to "polisi",
        "Politik" to "politik",
        "Psikologis" to "psikologis",
        "Reinkarnasi" to "reincarnation",
        "Robot" to "mecha",
        "Romansa" to "romansa",
        "Samurai" to "samurai",
        "Sci-Fi" to "sci-fi",
        "Seinen" to "seinen",
        "Sejarah" to "sejarah",
        "Sekolahan" to "sekolahan",
        "Shoujo" to "shoujo",
        "Shoujo Ai" to "shoujo-ai",
        "Shounen" to "shounen",
        "Shounen Ai" to "shounen-ai",
        "Sihir" to "sihir",
        "Slice of Life" to "slice-of-life",
        "Super Power" to "super-power",
        "Supranatural" to "supranatural",
        "Thriller" to "thriller",
        "Time Travel" to "time-travel",
        "Vampir" to "vampir",
        "Wuxia" to "wuxia",
        "Yaoi" to "yaoi"
    ).map { (name, slug) -> GenreItem(name, slug) }

    private val GENRE_CHECKBOX_RE = Regex(
        """name=["']genre\[\]["'][^>]*value=["']([^"']+)["'][^>]*>(.*?)</(?:label|li|div)>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )

    fun normalizeGenreSlug(raw: String): String {
        val clean = raw.trim().trim('/').substringAfterLast('/').lowercase()
        return ENGLISH_GENRE_ALIASES[clean] ?: clean
    }

    fun parseGenres(html: String): List<GenreItem> {
        val out = mutableListOf<GenreItem>()
        val seen = HashSet<String>()
        for (m in GENRE_CHECKBOX_RE.findAll(html)) {
            val slug = m.groupValues[1].trim().lowercase()
            val label = Lk21Client.cleanText(m.groupValues[2])
            if (slug.isNotBlank() && label.isNotBlank() && seen.add(slug)) {
                out.add(GenreItem(label, slug))
            }
        }
        return out
    }

    private fun updateResolvedOrigin(finalUrl: String) {
        try {
            val uri = URI(finalUrl)
            if (!uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank() && uri.host.contains("animasu", ignoreCase = true)) {
                resolvedBaseUrl = "${uri.scheme}://${uri.host}"
            }
        } catch (_: Throwable) {}
    }

    fun fetchGenres(): List<GenreItem> {
        getCached<List<GenreItem>>("ani:genres")?.let { if (it.isNotEmpty()) return it }
        val (html, finalUrl) = Lk21Client.httpGet("$resolvedBaseUrl/pencarian/?urutan=populer", referer = "$resolvedBaseUrl/")
            ?: return FALLBACK_ANIME_GENRES
        updateResolvedOrigin(finalUrl)
        val parsed = parseGenres(html)
        if (parsed.size >= 10) {
            putCached("ani:genres", parsed, GENRES_TTL_MS)
            return parsed
        }
        return FALLBACK_ANIME_GENRES
    }

    private data class CacheEntry(val expiresAt: Long, val value: Any)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val HREF_RE = Regex("""<a\b[^>]*href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val TYPEZ_RE = Regex("""<div\b[^>]*class=["'][^"']*typez[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EPX_RE = Regex("""<span\b[^>]*class=["'][^"']*epx[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val TT_RE = Regex("""<div\b[^>]*class=["'][^"']*tt["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IMG_RE = Regex("""<img\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val H1_RE = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val DESC_RE = Regex("""<span\b[^>]*class=["'][^"']*\bdesc\b[^"']*["'][^>]*>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SINOPSIS_RE = Regex("""<div\b[^>]*class=["'][^"']*sinopsis[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SPE_SPAN_RE = Regex("""<div\b[^>]*class=["'][^"']*\bspe\b[^"']*["'][^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val SPAN_ITEM_RE = Regex("""<span>(.*?)</span>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IME_RE = Regex("""<div\b[^>]*class=["'][^"']*(?:ime|thumb)[^"']*["'][^>]*>.*?<img\b([^>]*)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OG_IMAGE_RE = Regex("""<meta\b[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val EP_LIST_RE = Regex("""<ul\b[^>]*id=["']daftarepisode["'][^>]*>(.*?)</ul>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val EP_LINK_RE = Regex("""<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val DIGITS_RE = Regex("""(\d+)""")
    private val MIRROR_SELECT_RE = Regex("""<select\b[^>]*class=["'][^"']*mirror[^"']*["'][^>]*>(.*?)</select>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val OPTION_RE = Regex("""<option\b[^>]*value=["']([^"']+)["'][^>]*>(.*?)</option>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val IFRAME_SRC_RE = Regex("""<iframe\b[^>]*\b(?:src|data-src)=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val CARD_START_RE = Regex("""<(?:div|article)\b[^>]*class=["'][^"']*\bbs\b[^"']*["'][^>]*>""", RegexOption.IGNORE_CASE)

    fun isAnimasuUrl(url: String?): Boolean =
        url?.contains("animasu.", ignoreCase = true) == true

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
    }

    fun fetchOngoing(page: Int = 1): List<MovieItem> {
        val p = page.coerceAtLeast(1)
        if (p == 1) {
            getCached<List<MovieItem>>("ani:ongoing:1")?.let { if (it.isNotEmpty()) return it }
            val results = arrayOfNulls<List<MovieItem>>(2)
            val latch = CountDownLatch(2)
            Lk21Client.executor.execute {
                try { results[0] = fetchCatalog("ani:home", "$resolvedBaseUrl/") } finally { latch.countDown() }
            }
            Lk21Client.executor.execute {
                try { results[1] = fetchCatalog("ani:upd:raw:2", "$resolvedBaseUrl/pencarian/?urutan=update&halaman=2") } finally { latch.countDown() }
            }
            latch.await(12, TimeUnit.SECONDS)
            val merged = ((results[0].orEmpty()) + (results[1].orEmpty())).distinctBy { it.link }
            if (merged.isNotEmpty()) putCached("ani:ongoing:1", merged, CATALOG_TTL_MS)
            return merged
        }
        return fetchMultiPage("ani:ongoing", p) { sub ->
            "$resolvedBaseUrl/pencarian/?urutan=update&halaman=$sub"
        }
    }

    fun fetchLatest(page: Int = 1): List<MovieItem> =
        fetchMultiPage("ani:new", page.coerceAtLeast(1)) { sub ->
            if (sub == 1) "$resolvedBaseUrl/pencarian/?urutan=baru" else "$resolvedBaseUrl/pencarian/?urutan=baru&halaman=$sub"
        }

    fun fetchPopular(page: Int = 1): List<MovieItem> =
        fetchMultiPage("ani:pop", page.coerceAtLeast(1)) { sub ->
            if (sub == 1) "$resolvedBaseUrl/pencarian/?urutan=populer" else "$resolvedBaseUrl/pencarian/?urutan=populer&halaman=$sub"
        }

    fun fetchTopRated(page: Int = 1): List<MovieItem> =
        fetchMultiPage("ani:rating", page.coerceAtLeast(1)) { sub ->
            if (sub == 1) "$resolvedBaseUrl/pencarian/?urutan=rating" else "$resolvedBaseUrl/pencarian/?urutan=rating&halaman=$sub"
        }

    fun fetchByGenre(genreSlug: String, page: Int = 1): List<MovieItem> {
        val slug = normalizeGenreSlug(genreSlug)
        if (slug.isEmpty()) return fetchPopular(page)
        val enc = URLEncoder.encode(slug, "UTF-8")
        return fetchMultiPage("ani:genre:$slug", page.coerceAtLeast(1)) { sub ->
            if (sub == 1) "$resolvedBaseUrl/pencarian/?genre[]=$enc" else "$resolvedBaseUrl/pencarian/?genre[]=$enc&halaman=$sub"
        }
    }

    private fun fetchMultiPage(prefix: String, batchPage: Int, urlForSubPage: (Int) -> String): List<MovieItem> {
        val p = batchPage.coerceAtLeast(1)
        val batchKey = "$prefix:b$p"
        getCached<List<MovieItem>>(batchKey)?.let { if (it.isNotEmpty()) return it }
        val startSub = (p - 1) * PAGES_PER_BATCH + 1
        val buckets = arrayOfNulls<List<MovieItem>>(PAGES_PER_BATCH)
        val latch = CountDownLatch(PAGES_PER_BATCH)
        for (i in 0 until PAGES_PER_BATCH) {
            val sub = startSub + i
            Lk21Client.executor.execute {
                try {
                    buckets[i] = fetchCatalog("$prefix:raw:$sub", urlForSubPage(sub))
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(14, TimeUnit.SECONDS)
        val out = ArrayList<MovieItem>(PAGES_PER_BATCH * 10)
        val seen = HashSet<String>()
        for (b in buckets) {
            if (b == null) continue
            for (item in b) {
                if (seen.add(item.link)) out.add(item)
            }
        }
        if (out.isNotEmpty()) putCached(batchKey, out, CATALOG_TTL_MS)
        return out
    }

    fun search(query: String, page: Int = 1): List<MovieItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val p = page.coerceAtLeast(1)
        val cacheKey = "ani:search:${q.lowercase()}:$p"
        getCached<List<MovieItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }
        val enc = URLEncoder.encode(q, "UTF-8")
        val url = if (p == 1) "$resolvedBaseUrl/?s=$enc" else "$resolvedBaseUrl/page/$p/?s=$enc"
        val direct = fetchCatalog(cacheKey, url)
        if (direct.isNotEmpty() || p != 1 || q.length < 3) return direct

        // Fallback: English anime titles (e.g. "Tune In to the Midnight Heart") miss on Animasu
        // because Animasu indexes by Japanese romaji ("Mayonaka Heart Tune").
        val resolver = aliasResolver ?: return direct
        val aliases = try {
            resolver(q)
                .map { it.trim() }
                .filter { it.length >= 2 && !it.equals(q, ignoreCase = true) }
                .distinctBy { it.lowercase() }
        } catch (_: Throwable) {
            emptyList()
        }
        for (alias in aliases) {
            val aEnc = URLEncoder.encode(alias, "UTF-8")
            val found = fetchCatalog("ani:search:${alias.lowercase()}:1", "$resolvedBaseUrl/?s=$aEnc")
            if (found.isNotEmpty()) {
                NontoninPlatform.logD("AnimasuClient", "Alias search '$q' -> '$alias' (${found.size} results)")
                putCached(cacheKey, found, CATALOG_TTL_MS)
                return found
            }
        }
        return direct
    }

    fun fetchDetail(url: String): MovieDetail? {
        val key = "ani:detail:$url"
        getCached<MovieDetail>(key)?.let { return it }

        val (html, finalUrl) = Lk21Client.httpGet(url, referer = "$resolvedBaseUrl/") ?: return null
        updateResolvedOrigin(finalUrl)
        val rawTitle = H1_RE.find(html)?.groupValues?.get(1)?.let { Lk21Client.cleanText(it) } ?: "Untitled"
        val title = rawTitle.replace(Regex("""\s+Sub\s+Indo\s*$""", RegexOption.IGNORE_CASE), "").trim()

        val rawSynopsis = (DESC_RE.find(html)?.groupValues?.get(1) ?: SINOPSIS_RE.find(html)?.groupValues?.get(1))
            ?.let { Lk21Client.cleanText(it) } ?: ""
        // Strip scraped wiki/MAL boilerplate occasionally pasted into Animasu synopses
        val synopsis = rawSynopsis
            .replace(Regex("""EditBackground.*$""", RegexOption.IGNORE_CASE), "")
            .trim()

        val speHtml = SPE_SPAN_RE.find(html)?.groupValues?.get(1) ?: ""
        val metaParts = SPAN_ITEM_RE.findAll(speHtml)
            .map { Lk21Client.cleanText(it.groupValues[1]) }
            .filter { it.isNotBlank() && !it.startsWith("Karakter:", ignoreCase = true) }
            .toList()
        val tags = metaParts.take(4).joinToString(" · ")
        val details = metaParts.drop(4).joinToString(" · ")

        val poster = OG_IMAGE_RE.find(html)?.groupValues?.get(1)?.let { Lk21Client.resolveUrl(finalUrl, it) }
            ?: IME_RE.find(html)?.groupValues?.get(1)?.let { attrs ->
                val src = Lk21Client.attr(attrs, "data-src") ?: Lk21Client.attr(attrs, "src")
                src?.takeIf { it.isNotBlank() }?.let { Lk21Client.resolveUrl(finalUrl, it) }
            }

        val epListHtml = extractElementInnerById(html, "daftarepisode")
        val seenEpUrls = HashSet<String>(1024)
        val seenEpKeys = HashSet<String>(1024)
        val rawEps = ArrayList<EpisodeItem>(1024)
        for (m in EP_LINK_RE.findAll(epListHtml)) {
            val rawLabel = m.groupValues[2]
            val label = if (rawLabel.indexOf('<') < 0 && rawLabel.indexOf('&') < 0) {
                rawLabel.trim()
            } else {
                Lk21Client.cleanText(rawLabel)
            }
            // Skip duplicate "Tonton" button links BEFORE resolving URLs (saves half the work on 2,000+ link pages!)
            if (label.equals("Tonton", ignoreCase = true)) continue
            val rawHref = m.groupValues[1].trim()
            if (rawHref.isEmpty()) continue
            val href = Lk21Client.resolveUrl(finalUrl, rawHref)
            if (!seenEpUrls.add(href)) continue
            val epNo = DIGITS_RE.find(label)?.groupValues?.get(1)?.toIntOrNull() ?: (rawEps.size + 1)
            val normLabel = label.ifEmpty { "Episode $epNo" }
            if (!seenEpKeys.add("$epNo|${normLabel.lowercase()}")) continue
            rawEps.add(EpisodeItem(season = "1", episodeNo = epNo, title = normLabel, url = href))
        }
        val orderedEps = rawEps.reversed()
        val detectedSeason = detectSeasonNumber(title)
        val seasons = LinkedHashMap<String, List<EpisodeItem>>()
        if (orderedEps.isNotEmpty()) {
            seasons[detectedSeason] = orderedEps.map { it.copy(season = detectedSeason) }
        }

        // Do NOT block detail display on a second HTTP call for episode #1!
        // For series, NetflixDetailDialog prefetches the target/resume episode asynchronously in parallel.
        val players = if (orderedEps.isNotEmpty()) {
            getCached<List<PlayerServer>>("ani:ep:${orderedEps.first().url}").orEmpty()
        } else {
            extractPlayers(html, finalUrl)
        }

        val detail = MovieDetail(
            title = title,
            poster = poster,
            synopsis = synopsis,
            tags = tags,
            details = details,
            isSeries = orderedEps.isNotEmpty(),
            players = players,
            seasons = seasons
        )
        putCached(key, detail, DETAIL_TTL_MS)
        return detail
    }

    private val SEASON_NUM_RE = Regex(
        """\b(?:season|musim|s)\s*([2-9]\d?|\d{2})\b|\b([2-9])(?:nd|rd|th)\s+season\b""",
        RegexOption.IGNORE_CASE
    )
    private val ROMAN_SEASON_RE = Regex(
        """(?:^|\s)(II|III|IV|V|VI)(?=\s*(?:$|:|-|–|—|part\b|cour\b|sub\b|batch\b|\())""",
        RegexOption.IGNORE_CASE
    )
    private val PART_NUM_RE = Regex("""\b(?:part|cour)\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val FRANCHISE_STRIP_RE = Regex(
        """\b(?:season|musim|part|cour|stage|chapter|arc|movie|film|ova|ona|special|serial|batch|sub\s+indo)\b.*$|\bS\d+\b.*$|\b\d+(?:st|nd|rd|th)\s+season\b.*$|\s+(?:II|III|IV|V|VI)\b.*$""",
        RegexOption.IGNORE_CASE
    )

    fun detectSeasonNumber(title: String): String {
        SEASON_NUM_RE.find(title)?.let { m ->
            val v = m.groupValues[1].ifBlank { m.groupValues[2] }
            if (v.isNotBlank()) return v
        }
        ROMAN_SEASON_RE.find(title)?.let { m ->
            return when (m.groupValues[1].uppercase()) {
                "II" -> "2"
                "III" -> "3"
                "IV" -> "4"
                "V" -> "5"
                "VI" -> "6"
                else -> "1"
            }
        }
        return "1"
    }

    fun detectPartNumber(title: String): Int {
        return PART_NUM_RE.find(title)?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    fun formatSeasonBadge(title: String): String {
        val low = title.lowercase()
        val isOva = low.contains("ova") || low.contains("ona") || low.contains("special")
        val isMovie = low.contains("movie") || low.contains("film")
        val sNum = detectSeasonNumber(title).toIntOrNull() ?: 1
        val pNum = detectPartNumber(title)
        return when {
            isMovie -> "Movie"
            isOva -> "OVA"
            sNum > 1 && pNum > 0 -> "S$sNum · P$pNum"
            sNum > 1 -> "S$sNum"
            pNum > 0 -> "P$pNum"
            else -> ""
        }
    }

    private val MAINLINE_SUFFIX_RE = Regex(
        """^(?:(?:season|musim|s)\s*\d+|\d+(?:st|nd|rd|th)\s+season|part\s*\d+|cour\s*\d+|II|III|IV|V|VI|sub\s+indo|batch|tv|final\s+season|the\s+animation|[\s:\-–—])*$""",
        RegexOption.IGNORE_CASE
    )

    fun isMainlineEntry(title: String, baseTitle: String): Boolean {
        val low = title.lowercase()
        if (low.contains("movie") || low.contains("film") || low.contains("ova") ||
            low.contains("ona") || low.contains("special") || low.contains("nikki") ||
            low.contains("chibi") || low.contains("recap") || low.contains("kanwa")
        ) return false
        val normTitle = title.lowercase().replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        val normBase = baseTitle.lowercase().replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (normTitle == normBase) return true
        if (!normTitle.startsWith(normBase)) return false
        val rest = normTitle.removePrefix(normBase).trim()
        return MAINLINE_SUFFIX_RE.matches(rest)
    }

    fun seasonSortKey(item: MovieItem, baseTitle: String = extractBaseFranchiseTitle(item.title)): Triple<Int, Int, Int> {
        val low = item.title.lowercase()
        val isMovie = low.contains("movie") || low.contains("film") || !item.isSeries
        val isOva = low.contains("ova") || low.contains("ona") || low.contains("special")
        val typeRank = when {
            isMovie -> 2
            isOva -> 1
            isMainlineEntry(item.title, baseTitle) -> 0
            else -> 1 // Spin-offs / side stories (e.g. Tensura Nikki, Coleus no Yume, Kanwa) sort AFTER S1..S4!
        }
        val sNum = detectSeasonNumber(item.title).toIntOrNull() ?: 1
        val pNum = detectPartNumber(item.title)
        return Triple(typeRank, sNum, pNum)
    }

    fun extractBaseFranchiseTitle(title: String): String {
        val stripped = title
            .replace(FRANCHISE_STRIP_RE, "")
            .replace(Regex("""[:\-–—]+\s*$"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return stripped.ifBlank { title.trim() }
    }

    fun fetchRelatedSeasons(title: String, currentUrl: String): List<MovieItem> {
        val base = extractBaseFranchiseTitle(title)
        if (base.length < 3) return emptyList()
        val normBase = base.lowercase().replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        val cacheKey = "ani:rel:v2:${base.lowercase()}"
        val all = getCached<List<MovieItem>>(cacheKey) ?: run {
            val p1 = search(base, 1)
            val combined = ArrayList<MovieItem>(p1)
            if (p1.size >= 12) {
                val p2 = search(base, 2)
                combined.addAll(p2)
                val hasS1 = combined.any { c ->
                    c.title.lowercase().replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim() == normBase
                }
                if (!hasS1 && p2.size >= 8) {
                    combined.addAll(search(base, 3))
                }
            }
            if (combined.isNotEmpty()) putCached(cacheKey, combined, DETAIL_TTL_MS)
            combined
        }
        val baseTokens = normBase.split(' ').filter { it.length >= 2 }.toSet()
        if (baseTokens.isEmpty()) return emptyList()
        val minMatch = kotlin.math.ceil(baseTokens.size * 0.75).toInt().coerceAtLeast(1)
        return all
            .filter { candidate ->
                candidate.link != currentUrl && run {
                    val ct = candidate.title.lowercase().replace(Regex("""[^a-z0-9\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
                    if (ct.startsWith(normBase)) return@run true
                    val cTokens = ct.split(' ').toSet()
                    baseTokens.count { it in cTokens } >= minMatch
                }
            }
            .distinctBy { it.link }
            .sortedWith(
                compareBy<MovieItem>(
                    { seasonSortKey(it, base).first },
                    { seasonSortKey(it, base).second },
                    { seasonSortKey(it, base).third },
                    { it.title }
                )
            )
            .take(12)
    }

    private fun extractElementInnerById(html: String, id: String): String {
        val marker1 = "id=\"$id\""
        val marker2 = "id='$id'"
        var idx = html.indexOf(marker1, ignoreCase = true)
        if (idx < 0) idx = html.indexOf(marker2, ignoreCase = true)
        if (idx < 0) return ""
        val openEnd = html.indexOf('>', idx)
        if (openEnd < 0) return ""
        val closeStart = html.indexOf("</ul>", openEnd + 1, ignoreCase = true)
        return if (closeStart > openEnd) html.substring(openEnd + 1, closeStart) else html.substring(openEnd + 1)
    }

    fun fetchEpisodePlayers(episodeUrl: String): List<PlayerServer> {
        val key = "ani:ep:$episodeUrl"
        getCached<List<PlayerServer>>(key)?.let { return it }
        val (html, finalUrl) = Lk21Client.httpGet(episodeUrl, referer = "$resolvedBaseUrl/") ?: return emptyList()
        updateResolvedOrigin(finalUrl)
        val players = extractPlayers(html, finalUrl)
        putCached(key, players, DETAIL_TTL_MS)
        return players
    }

    private val DATA_EMBED_RE = Regex("""<(?:li|a|button|div)\b[^>]*\b(?:data-video|data-embed|data-player|data-url|data-src)=["']([^"']+)["'][^>]*>([^<]{0,120}(?:<[^>]{1,80}>[^<]{0,80}){0,2})</(?:li|a|button|div)>""", RegexOption.IGNORE_CASE)
    private val VIDEO_SOURCE_RE = Regex("""<(?:video|source)\b[^>]*\bsrc=["']([^"']+(?:\.(?:mp4|m3u8|webm)(?:\?[^"']*)?|googlevideo\.com/videoplayback\?[^"']*))["']""", RegexOption.IGNORE_CASE)

    fun extractPlayers(html: String, pageUrl: String): List<PlayerServer> {
        val mirrorHtml = MIRROR_SELECT_RE.find(html)?.groupValues?.get(1) ?: ""
        val out = mutableListOf<PlayerServer>()
        val seen = HashSet<String>()

        fun addMirror(rawSrc: String, rawLabel: String) {
            var absSrc = MirrorSupport.normalizeEmbedUrl(rawSrc, pageUrl)
            if (absSrc.isBlank()) return
            // Rewrite dead short.icu (NXDOMAIN) to live abysscdn.com/?v=<slug>
            val shortM = Regex("""^https?://(?:www\.)?short\.icu/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE).find(absSrc)
            if (shortM != null) absSrc = "https://abysscdn.com/?v=${shortM.groupValues[1]}"
            val low = absSrc.lowercase()
            if (!low.startsWith("http://") && !low.startsWith("https://")) return
            if (low.contains("youtube.com") || low.contains("facebook.com") || low.contains("cbox.ws") || low.contains("googletagmanager") || low.contains("bestx.stream")) return
            if (!seen.add(absSrc)) return
            val info = MirrorSupport.identify(absSrc)
            val label = rawLabel.trim().ifBlank { info.displayName }
            val ref = MirrorSupport.preferredReferer(absSrc, pageUrl.ifBlank { "$BASE_URL/" })
            out.add(PlayerServer(name = label, server = info.key, embedUrl = absSrc, referer = ref))
        }

        // 1. Classic <select class="mirror"><option value="base64|url">Label</option></select>
        for (m in OPTION_RE.findAll(mirrorHtml)) {
            val rawVal = m.groupValues[1].trim()
            val label = Lk21Client.cleanText(m.groupValues[2])
            if (rawVal.isEmpty()) continue
            val directVal = if (rawVal.startsWith("http", true) || rawVal.startsWith("//")) {
                rawVal
            } else {
                val decoded = try {
                    String(Base64.getMimeDecoder().decode(rawVal), Charsets.UTF_8)
                } catch (_: Exception) {
                    try { String(Base64.getUrlDecoder().decode(rawVal), Charsets.UTF_8) } catch (_: Exception) { "" }
                }
                IFRAME_SRC_RE.find(decoded)?.groupValues?.get(1)?.trim()
                    ?: VIDEO_SOURCE_RE.find(decoded)?.groupValues?.get(1)?.trim()
                    ?: decoded.trim().takeIf { it.startsWith("http", true) || it.startsWith("//") }
                    ?: ""
            }
            if (directVal.isNotBlank()) addMirror(directVal, label)
        }

        // 2. Modern anime theme mirror buttons (ONLY when <select class="mirror"> was absent so download/sidebar widgets never pollute servers!)
        if (out.isEmpty()) {
            for (m in DATA_EMBED_RE.findAll(html)) {
                val raw = m.groupValues[1].trim()
                if (raw.endsWith(".jpg", true) || raw.endsWith(".png", true) || raw.endsWith(".webp", true) || raw.endsWith(".svg", true)) continue
                val isLikelyEmbed = raw.startsWith("http", true) || raw.startsWith("//")
                val candidate = if (isLikelyEmbed) {
                    raw
                } else {
                    val dec = try { String(Base64.getMimeDecoder().decode(raw), Charsets.UTF_8) } catch (_: Exception) { "" }
                    IFRAME_SRC_RE.find(dec)?.groupValues?.get(1)?.trim().orEmpty()
                }
                if (candidate.isNotBlank()) {
                    val lbl = Lk21Client.cleanText(m.groupValues[2]).take(24)
                    addMirror(candidate, lbl)
                }
            }
        }

        // 3. Direct HTML5 <video>/<source> MP4/M3U8 tags
        for (m in VIDEO_SOURCE_RE.findAll(html)) {
            addMirror(m.groupValues[1], "Direct")
        }

        // 4. Fallback: all non-ad <iframe> src / data-src
        if (out.isEmpty()) {
            for (m in IFRAME_SRC_RE.findAll(html)) {
                val src = m.groupValues[1].trim()
                if (src.lowercase().contains("ads")) continue
                addMirror(src, "")
            }
        }

        return out.sortedWith(
            compareBy<PlayerServer> { MirrorSupport.identify(it.embedUrl).priority }
                .thenByDescending { MirrorSupport.resolutionScore(it.name) }
        )
    }

    private fun fetchCatalog(cacheKey: String, url: String): List<MovieItem> {
        getCached<List<MovieItem>>(cacheKey)?.let { if (it.isNotEmpty()) return it }
        val (html, finalUrl) = Lk21Client.httpGet(url, referer = "$resolvedBaseUrl/") ?: return emptyList()
        updateResolvedOrigin(finalUrl)
        val items = parseCards(html, finalUrl)
        if (items.isNotEmpty()) {
            putCached(cacheKey, items, CATALOG_TTL_MS)
        }
        return items
    }

    fun parseCards(html: String, baseUrl: String): List<MovieItem> {
        val starts = CARD_START_RE.findAll(html).map { it.range.last + 1 }.toList()
        if (starts.isEmpty()) return emptyList()
        val items = ArrayList<MovieItem>(starts.size)
        val seen = HashSet<String>()
        for (i in starts.indices) {
            val startIdx = starts[i]
            val endIdx = if (i + 1 < starts.size) starts[i + 1] else html.length
            val block = html.substring(startIdx, minOf(endIdx, startIdx + 3200))
            val href = HREF_RE.find(block)?.groupValues?.get(1) ?: continue
            val link = Lk21Client.resolveUrl(baseUrl, href)
            if (!seen.add(link)) continue

            val title = TT_RE.find(block)?.groupValues?.get(1)?.let { Lk21Client.cleanText(it) } ?: continue
            val imgTag = IMG_RE.find(block)?.value
            val imgSrc = if (imgTag != null) {
                Lk21Client.attr(imgTag, "data-lazy-src")
                    ?: Lk21Client.attr(imgTag, "data-src")
                    ?: Lk21Client.attr(imgTag, "src")
            } else null
            val thumb = imgSrc?.takeIf { it.isNotBlank() }?.let { Lk21Client.resolveUrl(baseUrl, it) }

            val typez = TYPEZ_RE.find(block)?.groupValues?.get(1)?.let { Lk21Client.cleanText(it) }
            val epText = EPX_RE.find(block)?.groupValues?.get(1)?.let { Lk21Client.cleanText(it) }
            val isMovie = typez.equals("Movie", ignoreCase = true)

            items.add(
                MovieItem(
                    title = title,
                    link = link,
                    thumbnail = thumb,
                    rating = null,
                    year = null,
                    quality = typez?.takeIf { it.isNotBlank() } ?: "ANIME",
                    duration = epText?.takeIf { it.isNotBlank() },
                    isSeries = !isMovie
                )
            )
        }
        return items
    }
}
