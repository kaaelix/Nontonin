package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class StreamtapeVoeExtractorTest {

    @Test
    fun parsesStreamtapeRobotLinkAndAppendsStreamFlag() {
        val html = """
            <script>
            document.getElementById('robotlink').innerHTML = '//streamtape.com/ge'+ ('xcdt_video?id=abc123&expires=999&token=xyz').substring(2).substring(1)
            </script>
        """.trimIndent()
        assertTrue(StreamtapeVoeExtractor.canExtract("https://streamtape.com/e/abc123"))
        val res = StreamtapeVoeExtractor.resolve(
            "https://streamtape.com/e/abc123",
            redirectFollower = { _, _ -> null }
        ) { _, _ ->
            html to "https://streamtape.com/e/abc123"
        }
        assertNotNull(res)
        assertEquals("video/mp4", res!!.mimeType)
        assertEquals("https://streamtape.com/get_video?id=abc123&expires=999&token=xyz&stream=1", res.url)
    }

    @Test
    fun decodesVoeSixStepJsonPayload() {
        // Encode reverse of decodeVoePayload() to verify round-trip cleanly
        val json = """{"source":"https://cdn.example/master.m3u8","direct_access_url":"https://cdn.example/v.mp4"}"""
        val b2 = Base64.getEncoder().encodeToString(json.toByteArray(Charsets.UTF_8))
        val rev = b2.reversed()
        val shifted = buildString { for (c in rev) append((c.code + 3).toChar()) }
        val b1 = Base64.getEncoder().encodeToString(shifted.toByteArray(Charsets.UTF_8))
        val withTok = b1.replace("=", "^^=")
        val rot = buildString {
            for (c in withTok) {
                append(
                    when {
                        c in 'A'..'Z' -> ('A'.code + (c.code - 'A'.code + 13) % 26).toChar()
                        c in 'a'..'z' -> ('a'.code + (c.code - 'a'.code + 13) % 26).toChar()
                        else -> c
                    }
                )
            }
        }
        val html = """<script type="application/json">["$rot"]</script>"""
        val parsed = StreamtapeVoeExtractor.parseVoeStreamFromHtml(html)
        assertNotNull(parsed)
        assertEquals("https://cdn.example/master.m3u8", parsed!!.first)
        assertEquals("application/x-mpegurl", parsed.second)
        assertFalse(StreamtapeVoeExtractor.canExtract("https://playmogo.com/e/abc"))
    }
}
