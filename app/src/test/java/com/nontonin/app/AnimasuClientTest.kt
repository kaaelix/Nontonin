package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimasuClientTest {

    @Test
    fun parsesCardsWithDivArticleSingleQuotesAndExtraClasses() {
        val html = """
            <div class="bs">
              <a href="/anime/solo-leveling/"><img data-src="https://img.example.com/solo.jpg"><div class="typez">TV</div><span class="epx">Ep 12</span><div class="tt">Solo Leveling</div></a>
            </div>
            <article class='bs styleegg'>
              <a href="/anime/frieren/"><img src="https://img.example.com/frieren.jpg"><div class="typez">TV</div><span class="epx">Ep 28</span><div class="tt">Frieren</div></a>
            </article>
            <div class="bs item-card">
              <a href="/anime/your-name/"><img src="https://img.example.com/name.jpg"><div class="typez">Movie</div><div class="tt">Your Name</div></a>
            </div>
        """.trimIndent()
        val parsed = AnimasuClient.parseCards(html, "https://animasu.dog/")
        assertEquals(3, parsed.size)
        assertEquals("Solo Leveling", parsed[0].title)
        assertTrue(parsed[0].isSeries)
        assertEquals("Frieren", parsed[1].title)
        assertEquals("Your Name", parsed[2].title)
        assertEquals(false, parsed[2].isSeries)
    }

    @Test
    fun normalizesIndonesianGenreSlugsAndParsesCheckboxes() {
        assertEquals("aksi", AnimasuClient.normalizeGenreSlug("action"))
        assertEquals("komedi", AnimasuClient.normalizeGenreSlug("comedy"))
        assertEquals("fantasi", AnimasuClient.normalizeGenreSlug("fantasy"))
        assertEquals("isekai", AnimasuClient.normalizeGenreSlug("isekai"))
        assertTrue(AnimasuClient.FALLBACK_ANIME_GENRES.size >= 50)
        assertTrue(AnimasuClient.FALLBACK_ANIME_GENRES.any { it.url == "aksi" })

        val sample = """
            <label><input type="checkbox" name="genre[]" value="aksi"> Aksi</label>
            <li><input type="checkbox" name="genre[]" value="komedi"><span>Komedi</span></li>
            <label><input type="checkbox" name="genre[]" value="luar-angkasa"> Antariksa</label>
        """.trimIndent()
        val parsed = AnimasuClient.parseGenres(sample)
        assertEquals(3, parsed.size)
        assertEquals("Aksi", parsed[0].name)
        assertEquals("aksi", parsed[0].url)
        assertEquals("Antariksa", parsed[2].name)
        assertEquals("luar-angkasa", parsed[2].url)
    }

    @Test
    fun detectsSeasonNumberAndExtractsBaseFranchiseTitle() {
        assertEquals("2", AnimasuClient.detectSeasonNumber("Sousou no Frieren Season 2 Sub Indo"))
        assertEquals("3", AnimasuClient.detectSeasonNumber("Demon Slayer S3"))
        assertEquals("2", AnimasuClient.detectSeasonNumber("Boku no Hero Academia 2nd Season"))
        assertEquals("1", AnimasuClient.detectSeasonNumber("One Piece Serial"))
        assertEquals("Sousou no Frieren", AnimasuClient.extractBaseFranchiseTitle("Sousou no Frieren Season 2 Sub Indo"))
        assertEquals("Jujutsu Kaisen", AnimasuClient.extractBaseFranchiseTitle("Jujutsu Kaisen Part 2"))
    }
}
