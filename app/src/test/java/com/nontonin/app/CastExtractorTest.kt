package com.nontonin.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
class CastExtractorTest {

    private fun b64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    @Test
    fun decryptsAesGcmPlaybackWhenCaptchaNotRequired() {
        val partA = ByteArray(16) { (it + 1).toByte() }
        val partB = ByteArray(16) { (it + 17).toByte() }
        val fullKey = partA + partB
        val iv = ByteArray(12) { (it + 40).toByte() }

        val configJson = JSONObject().apply {
            put(
                "sources",
                JSONArray()
                    .put(JSONObject().put("label", "720p").put("url", "/api/videos/stream/tok720.m3u8"))
                    .put(JSONObject().put("label", "1080p").put("url", "https://edge.mfw09.org/hls/1080.m3u8"))
            )
            put(
                "tracks",
                JSONArray().put(
                    JSONObject()
                        .put("kind", "captions")
                        .put("title", "Indonesian")
                        .put("url", "https://cdn.example.com/sub.vtt")
                )
            )
        }.toString()

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(fullKey, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(configJson.toByteArray(Charsets.UTF_8))

        // version "2" selects 1-based indices [2, 29] -> fake out with 30 dummy parts so version="2" works too
        val keyParts = MutableList(30) { b64Url(ByteArray(16)) }
        keyParts[1] = b64Url(partA)  // index 2 (1-based)
        keyParts[28] = b64Url(partB) // index 29 (1-based = 31 - 2)

        val playbackJson = JSONObject().apply {
            put("version", "2")
            put("key_parts", JSONArray(keyParts))
            put("iv", b64Url(iv))
            put("payload", b64Url(encrypted))
        }
        val detailsJson = JSONObject().put("captcha_required", false).toString()
        val pbResp = JSONObject().put("playback", playbackJson).toString()

        val resolved = CastExtractor.resolve("https://mfw09.org/e/AbCdEf12") { url, _, hdrs ->
            assertEquals("https://videonode.de", hdrs["X-Embed-Origin"])
            when (url) {
                "https://mfw09.org/api/videos/AbCdEf12/embed/details" -> detailsJson to url
                "https://mfw09.org/api/videos/AbCdEf12/embed/playback" -> pbResp to url
                else -> null
            }
        }

        assertNotNull(resolved)
        resolved!!
        assertEquals("https://edge.mfw09.org/hls/1080.m3u8", resolved.url)
        assertEquals(2, resolved.variants.size)
        assertEquals("https://mfw09.org/api/videos/stream/tok720.m3u8", resolved.variants[0].url)
        assertEquals(1, resolved.subtitles.size)
        assertEquals("Indonesian", resolved.subtitles[0].label)
    }

    @Test
    fun abortsCleanlyWithoutBypassWhenCaptchaRequired() {
        var playbackCalled = false
        val detailsJson = JSONObject().put("captcha_required", true).toString()

        val resolved = CastExtractor.resolve("https://mfw09.org/e/AbCdEf12") { url, _, _ ->
            if (url.endsWith("/embed/playback")) playbackCalled = true
            if (url.endsWith("/embed/details")) detailsJson to url else null
        }

        assertNull(resolved)
        assertTrue(!playbackCalled)
    }
}
