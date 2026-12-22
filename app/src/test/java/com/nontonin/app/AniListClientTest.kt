package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AniListClientTest {

    @Test
    fun cleansAnimeTitleNoise() {
        assertEquals("Frieren", AniListClient.cleanAnimeTitle("Frieren Sub Indo Episode 12 (2024)"))
        assertEquals("One Piece", AniListClient.cleanAnimeTitle("One Piece Batch Subtitle Indonesia"))
        assertEquals("Jujutsu Kaisen", AniListClient.cleanAnimeTitle("Jujutsu Kaisen Season 2 Ongoing"))
    }

    @Test
    fun stripsHtmlFromDescription() {
        val raw = "An elf mage travels north.<br><br><i>New journey</i> &amp; friends."
        val cleaned = AniListClient.stripHtml(raw)
        assertTrue(cleaned.contains("An elf mage travels north."))
        assertTrue(cleaned.contains("New journey & friends."))
        assertTrue(!cleaned.contains("<br>"))
        assertTrue(!cleaned.contains("<i>"))
    }

    @Test
    fun parsesAniListMediaIntoTmdbMeta() {
        val json = """
            {
              "data": {
                "Media": {
                  "id": 154587,
                  "bannerImage": "https://s4.anilist.co/file/anilistcdn/media/anime/banner/154587.jpg",
                  "coverImage": { "extraLarge": "https://s4.anilist.co/cover.jpg" },
                  "description": "Journey after defeating the Demon King.<br><b>Fantasy</b>",
                  "averageScore": 90,
                  "episodes": 28,
                  "duration": 24,
                  "trailer": { "id": "tR8YH0G67Rk", "site": "youtube" }
                }
              }
            }
        """.trimIndent()
        val meta = AniListClient.parseResponse(json)
        assertNotNull(meta)
        assertEquals("tR8YH0G67Rk", meta!!.youtubeKey)
        assertEquals("9.0", meta.rating)
        assertEquals(24, meta.runtimeMinutes)
        assertTrue(meta.backdropUrl.contains("banner/154587.jpg"))
        assertTrue(!meta.overview.contains("<b>"))
        assertNull(AniListClient.parseResponse("""{"data":{"Media":null}}"""))
    }
}
