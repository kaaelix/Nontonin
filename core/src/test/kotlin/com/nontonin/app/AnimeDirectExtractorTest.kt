package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimeDirectExtractorTest {

    @Test
    fun resolvesPixelDrainDirectly() {
        assertTrue(AnimeDirectExtractor.canExtract("https://pixeldrain.com/u/abc123XY"))
        val res = AnimeDirectExtractor.resolve("https://pixeldrain.com/u/abc123XY")
        assertNotNull(res)
        assertEquals("https://pixeldrain.com/api/file/abc123XY", res!!.url)
        assertEquals("video/mp4", res.mimeType)
    }

    @Test
    fun parsesMp4UploadEmbed() {
        val html = """<script>player.src({ type: "video/mp4", src: "https://a2.mp4upload.com:183/d/xyz/video.mp4" });</script>"""
        val res = AnimeDirectExtractor.resolve("https://www.mp4upload.com/embed-abc12345.html") { _, _ ->
            html to "https://www.mp4upload.com/embed-abc12345.html"
        }
        assertNotNull(res)
        assertEquals("https://a2.mp4upload.com:183/d/xyz/video.mp4", res!!.url)
        assertEquals("https://www.mp4upload.com/", res.referer)
    }

    @Test
    fun parsesYourUploadAndSkipsCaptchaGate() {
        val okHtml = """<meta property="og:video" content="https://vidcache.net:8161/a/video.mp4">"""
        val ok = AnimeDirectExtractor.resolve("https://www.yourupload.com/embed/76H6a0781T3d") { _, _ ->
            okHtml to "https://www.yourupload.com/embed/76H6a0781T3d"
        }
        assertNotNull(ok)
        assertEquals("https://vidcache.net:8161/a/video.mp4", ok!!.url)

        val gatedHtml = """<script src="https://www.google.com/recaptcha/api.js"></script><title>Error</title>"""
        val gated = AnimeDirectExtractor.resolve("https://www.yourupload.com/embed/76H6a0781T3d") { _, _ ->
            gatedHtml to "https://www.yourupload.com/embed/76H6a0781T3d"
        }
        assertNull(gated)
        assertFalse(AnimeDirectExtractor.canExtract("https://bestx.stream/v/Aoogxzx5t9JL/"))
    }

    @Test
    fun skipsBestxAdRedirectInAnimasuPlayers() {
        val html = """
            <select class="mirror">
              <option value="https://www.blogger.com/video.g?token=abc">480p [1]</option>
              <option value="https://bestx.stream/v/Aoogxzx5t9JL/">1080p [Pakai Google Chrome]</option>
              <option value="https://mega.nz/embed/Jq9SSb6C#key12345678901234567890123456789012">720p [1]</option>
            </select>
        """.trimIndent()
        val players = AnimasuClient.extractPlayers(html, "https://animasu.dog/nonton-boruto-episode-1/")
        assertEquals(2, players.size)
        assertFalse(players.any { it.embedUrl.contains("bestx.stream") })
    }
}
