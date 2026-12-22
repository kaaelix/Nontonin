package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BloggerExtractorTest {

    @Test
    fun recognizesBloggerVideoUrls() {
        assertTrue(BloggerExtractor.isBloggerUrl("https://www.blogger.com/video.g?token=AD6v5dwMO1"))
        assertTrue(BloggerExtractor.isBloggerUrl("https://blogger.com/video.g?token=abc"))
        assertFalse(BloggerExtractor.isBloggerUrl("https://mega.nz/embed/abc#def"))
        assertFalse(BloggerExtractor.isBloggerUrl("https://bestx.stream/v/Aoogxzx5t9JL/"))
    }

    @Test
    fun parsesDoubleEscapedHtmlAndSkips3gppAndSabr() {
        val sampleHtml = """
            <script>
            [1,null,[[&quot;https://rr4---sn-test.googlevideo.com/videoplayback?expire\u003d123\u0026itag\u003d13\u0026mime\u003dvideo/3gpp\u0026sig\u003da&quot;,[13]],
            [\&quot;https://rr4---sn-test.googlevideo.com/videoplayback?expire\\u003d123\\u0026itag\\u003d18\\u0026mime\\u003dvideo/mp4\\u0026range\\u003d0-100\\u0026rn\\u003d1\\u0026sig\\u003db\&quot;],
            [\&quot;https://rr4---sn-test.googlevideo.com/videoplayback?expire\\u003d123\\u0026itag\\u003d22\\u0026mime\\u003dvideo/mp4\\u0026sig\\u003dc\&quot;],
            \&quot;serverAbrStreamingUrl\&quot;:\&quot;https://rr4---sn-test.googlevideo.com/videoplayback?expire\\u003d123\\u0026sabr\\u003d1\\u0026sig\\u003dd\&quot;]
            </script>
        """.trimIndent()

        val variants = BloggerExtractor.parseStreamsFromHtml(sampleHtml)
        assertEquals(2, variants.size)
        assertEquals("720p", variants[0].label)
        assertEquals("360p", variants[1].label)
        assertTrue(variants[0].url.contains("itag=22"))
        assertTrue(variants[1].url.contains("itag=18"))
        assertFalse(variants[1].url.contains("range="))
        assertFalse(variants[1].url.contains("rn="))

        val resolved = BloggerExtractor.resolve("https://www.blogger.com/video.g?token=abc") { _, _ ->
            sampleHtml to "https://www.blogger.com/video.g?token=abc"
        }
        assertNotNull(resolved)
        assertEquals("video/mp4", resolved!!.mimeType)
        assertEquals("https://www.blogger.com/", resolved.referer)
        assertEquals("MP4 (Blogger 720p)", resolved.sourceLabel)
        assertEquals(variants[0].url, resolved.url)
    }

    @Test
    fun mirrorPrioritiesPreferNativeOverBrokenSsl() {
        assertEquals(0, MirrorSupport.identify("https://www.blogger.com/video.g?token=abc").priority)
        assertEquals(1, MirrorSupport.identify("https://mega.nz/embed/Jq9SSb6C#abcdef").priority)
        assertEquals(6, MirrorSupport.identify("https://bestx.stream/v/Aoogxzx5t9JL/").priority)
        assertEquals("BestX", MirrorSupport.identify("https://bestx.stream/v/Aoogxzx5t9JL/").displayName)
    }
}
