package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Lk21FilterTest {

    @Test
    fun normalizesAbsoluteAndTrailingSlashFilterPaths() {
        assertEquals("/genre/action", Lk21Client.normalizeFilterPath("https://tv13.lk21official.cc/genre/action/"))
        assertEquals("/genre/sci-fi", Lk21Client.normalizeFilterPath("genre/sci-fi?page=2"))
        assertEquals("/year/2025", Lk21Client.normalizeFilterPath("https://tv1.nontondrama.vip/year/2025/#top"))
    }

    @Test
    fun cleansJunkGenresDeduplicatesAndFallsBack() {
        val live = listOf(
            GenreItem("Action", "https://tv13.lk21official.cc/genre/action/"),
            GenreItem("Series", "/category/series"),
            GenreItem("Home", "/genre/home"),
            GenreItem("2026", "/genre/2026"),
            GenreItem("Action Duplicate", "/genre/action"),
            GenreItem("Cyberpunk", "/genre/cyberpunk/")
        )
        val merged = Lk21Client.cleanAndMergeFilters(live, Lk21Client.FALLBACK_GENRES, "genres")
        assertTrue(merged.any { it.url == "/genre/action" })
        assertTrue(merged.any { it.url == "/genre/cyberpunk" })
        assertEquals(1, merged.count { it.url == "/genre/action" })
        assertFalse(merged.any { it.url.contains("/category/") })
        assertFalse(merged.any { it.name.equals("Home", ignoreCase = true) })
        assertTrue(merged.size >= 21)
    }

    @Test
    fun sortsYearsDescendingAndRejectsGarbage() {
        val live = listOf(
            GenreItem("Tahun", "/year/all"),
            GenreItem("2023", "https://tv13.lk21official.cc/year/2023/"),
            GenreItem("2026", "/year/2026/")
        )
        val years = Lk21Client.cleanAndMergeFilters(live, Lk21Client.FALLBACK_YEARS, "years")
        assertEquals("2026", years.first().name)
        assertEquals("/year/2026", years.first().url)
        assertFalse(years.any { it.name == "Tahun" })
        assertEquals(1, years.count { it.name == "2023" })
        assertTrue(years.first().name.toInt() > years.last().name.toInt())
    }

    @Test
    fun countryFilterUsesFallbackWhenLiveIsEmpty() {
        val countries = Lk21Client.cleanAndMergeFilters(emptyList(), Lk21Client.FALLBACK_COUNTRIES, "countries")
        assertTrue(countries.any { it.name == "Indonesia" && it.url == "/country/indonesia" })
        assertTrue(countries.any { it.name == "South Korea" && it.url == "/country/south-korea" })
        assertTrue(countries.any { it.name == "Malaysia" && it.url == "/country/malaysia" })
        assertEquals(Lk21Client.FALLBACK_COUNTRIES.size, countries.size)
    }

    @Test
    fun parsesPlainArticleCardsAndPictureSrcset() {
        val html = """
            <article itemtype="https://schema.org/Movie">
              <figure><a href="/movie-one-2026"><div class="poster"><span class="rating">7.5</span><span class="year">2026</span><span class="label">HD</span><picture><source type="image/webp" srcset="https://poster.assetsy.de/a.webp"><source type="image/jpeg" srcset="https://poster.assetsy.de/a.jpg"><img src=""></picture></div><h3 class="poster-title">Movie One</h3></a></figure>
            </article>
            <article>
              <figure><a href="/plain-home-card-2026"><div class="poster"><span class="rating">6.8</span><span class="year">2026</span><span class="label">HD</span><picture><source type="image/webp" data-srcset="https://poster.assetsy.de/b.webp"><img data-src=""></picture></div><h3 class="poster-title">Plain Home Card</h3></a></figure>
            </article>
        """.trimIndent()
        val parsed = Lk21Client.parseMovieArticles(html, "https://tv13.lk21official.cc/")
        assertEquals(2, parsed.size)
        assertEquals("Movie One", parsed[0].title)
        assertEquals("https://poster.assetsy.de/a.jpg", parsed[0].thumbnail)
        assertEquals("Plain Home Card", parsed[1].title)
        assertEquals("https://poster.assetsy.de/b.webp", parsed[1].thumbnail)
    }

    @Test
    fun extractsStaticSeriesTrailerYoutubeKey() {
        val html = """
            <div class="simple-box"><div class="widget"><div class="header"><h2>Cuplikan Series</h2></div>
            <div class="trailer-series"><iframe src="https://www.youtube.com/embed/VT1HzyQhCro" allowfullscreen></iframe></div>
            </div></div>
        """.trimIndent()
        assertEquals("VT1HzyQhCro", Lk21Client.extractTrailerYoutubeKey(html))
        assertEquals("", Lk21Client.extractTrailerYoutubeKey("<div>no trailer here</div>"))
    }
}
