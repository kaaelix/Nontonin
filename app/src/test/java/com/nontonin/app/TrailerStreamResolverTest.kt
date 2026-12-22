package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@Config(sdk = [34])
class TrailerStreamResolverTest {

    @Test
    fun parsesCustomDirectMp4Json() {
        val json = """{"url":"https://cdn.example.com/trailer_720.mp4"}"""
        assertEquals("https://cdn.example.com/trailer_720.mp4", TrailerStreamResolver.parseMp4UrlFromJson(json))
    }

    @Test
    fun parsesInvidiousFormatStreamsPreferring720pMp4() {
        val json = """
            {
              "formatStreams": [
                {"url":"https://inv.example.com/v360.mp4","type":"video/mp4; codecs=\"avc1\"","qualityLabel":"360p","container":"mp4"},
                {"url":"https://inv.example.com/v720.webm","type":"video/webm","qualityLabel":"720p","container":"webm"},
                {"url":"https://inv.example.com/v720.mp4","type":"video/mp4; codecs=\"avc1\"","qualityLabel":"720p","container":"mp4"},
                {"url":"https://inv.example.com/v1080.mp4","type":"video/mp4; codecs=\"avc1\"","qualityLabel":"1080p","container":"mp4"}
              ]
            }
        """.trimIndent()
        assertEquals("https://inv.example.com/v720.mp4", TrailerStreamResolver.parseMp4UrlFromJson(json))
    }

    @Test
    fun parsesPipedVideoStreamsSkippingVideoOnly() {
        val json = """
            {
              "videoStreams": [
                {"url":"https://piped.example.com/1080_silent.mp4","format":"MPEG_4","quality":"1080p","videoOnly":true},
                {"url":"https://piped.example.com/720_silent.mp4","format":"MPEG_4","quality":"720p","videoOnly":true},
                {"url":"https://piped.example.com/360_audio.mp4","format":"MPEG_4","quality":"360p","videoOnly":false},
                {"url":"https://piped.example.com/720_audio.mp4","format":"MPEG_4","quality":"720p","videoOnly":false}
              ]
            }
        """.trimIndent()
        assertEquals("https://piped.example.com/720_audio.mp4", TrailerStreamResolver.parseMp4UrlFromJson(json))
    }

    @Test
    fun returnsNullWhenOnlyVideoOnlyOrInvalidJson() {
        val silentOnly = """{"videoStreams":[{"url":"https://p.example.com/noaudio.mp4","format":"MPEG_4","quality":"720p","videoOnly":true}]}"""
        assertNull(TrailerStreamResolver.parseMp4UrlFromJson(silentOnly))
        assertNull(TrailerStreamResolver.parseMp4UrlFromJson("not-json"))
    }

    @Test
    fun parsesYouTubeToolkitResolveResponse() {
        val json = """
            {"success":true,"data":{"status":"redirect","download_url":"https://sophia28.savenow.to/api/v2/download/abc123","mode_type":"video","mode_quality":"720"}}
        """.trimIndent()
        assertEquals(
            "https://sophia28.savenow.to/api/v2/download/abc123",
            TrailerStreamResolver.parseYouTubeToolkitResolve(json)
        )
        assertEquals(
            "https://sophia28.savenow.to/api/v2/download/abc123",
            TrailerStreamResolver.parseMp4UrlFromJson(json)
        )
    }

    @Test
    fun parsesYtdlPytonPrimaryResponse() {
        val json = """
            {"title":"Dune","resolution":720,"duration":13,"download_url":"https://ytdlpyton.nvlgroup.my.id/download/file/rUHW3qSdP9M_720p.mp4"}
        """.trimIndent()
        assertEquals(
            "https://ytdlpyton.nvlgroup.my.id/download/file/rUHW3qSdP9M_720p.mp4",
            TrailerStreamResolver.parseMp4UrlFromJson(json)
        )
    }

    @Test
    fun parsesYouTubeToolkitPageConfig() {
        val html = """<script>window.cfg = {"tool":{"download_api":"video_fast"},"csrf":"tok123","routes":{"analyze":"https://youtubetoolkit.com/analyze","resolve":"https://youtubetoolkit.com/resolve"}};</script>"""
        val parsed = TrailerStreamResolver.parseYouTubeToolkitConfig(html)
        assertEquals("tok123", parsed?.first)
    }

    @Test
    fun extractsExpiryFromGooglevideoUrlWithSafetyMarginAndClamps() {
        val nowMs = 1_700_000_000_000L
        val fourHoursLaterSec = (nowMs + 4 * 60 * 60_000L) / 1000L
        val url4h = "https://rr1---sn.googlevideo.com/videoplayback?itag=22&expire=$fourHoursLaterSec&sig=abc"
        assertEquals(nowMs + 4 * 60 * 60_000L - 10 * 60_000L, TrailerStreamResolver.extractExpiryMs(url4h, nowMs))

        val twelveHoursLaterSec = (nowMs + 12 * 60 * 60_000L) / 1000L
        val url12h = "https://rr1---sn.googlevideo.com/videoplayback?expire=$twelveHoursLaterSec"
        assertEquals(nowMs + 6 * 60 * 60_000L, TrailerStreamResolver.extractExpiryMs(url12h, nowMs))

        val urlNoExpire = "https://cdn.example.com/trailer_720.mp4"
        assertEquals(nowMs + 20 * 60_000L, TrailerStreamResolver.extractExpiryMs(urlNoExpire, nowMs))

        val pastSec = (nowMs - 60_000L) / 1000L
        val urlPast = "https://rr1---sn.googlevideo.com/videoplayback?expire=$pastSec"
        assertEquals(nowMs + 20 * 60_000L, TrailerStreamResolver.extractExpiryMs(urlPast, nowMs))
    }

    @Test
    fun deduplicatesConcurrentInFlightResolutionForSameKey() {
        val ctx = RuntimeEnvironment.getApplication()
        TrailerStreamResolver.clearCache()
        val calls = AtomicInteger(0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val results = arrayOfNulls<String>(2)
        val done = CountDownLatch(2)
        val key = "dedupKey123"
        val loader: (String) -> String? = {
            calls.incrementAndGet()
            started.countDown()
            release.await(5L, TimeUnit.SECONDS)
            "https://cdn.example.com/dedup_720.mp4"
        }

        pool.execute {
            results[0] = TrailerStreamResolver.resolveWithLoader(ctx, key, loader)
            done.countDown()
        }
        started.await(5L, TimeUnit.SECONDS)
        pool.execute {
            results[1] = TrailerStreamResolver.resolveWithLoader(ctx, key, loader)
            done.countDown()
        }
        Thread.sleep(80L)
        release.countDown()
        done.await(5L, TimeUnit.SECONDS)
        pool.shutdownNow()

        assertEquals(1, calls.get())
        assertEquals("https://cdn.example.com/dedup_720.mp4", results[0])
        assertEquals("https://cdn.example.com/dedup_720.mp4", results[1])
        assertEquals("https://cdn.example.com/dedup_720.mp4", TrailerStreamResolver.getCached(ctx, key))
    }

    @Test
    fun validatesMp4FtypHeaderAndRejectsHtmlOrGarbage() {
        val validMp4 = byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        assertTrue(TrailerStreamResolver.isValidMp4Header(validMp4, validMp4.size))

        val htmlBytes = "<!doctype html><html>error</html>".toByteArray()
        assertFalse(TrailerStreamResolver.isValidMp4Header(htmlBytes, htmlBytes.size))

        val shortBytes = byteArrayOf(0, 0, 0, 4)
        assertFalse(TrailerStreamResolver.isValidMp4Header(shortBytes, shortBytes.size))
    }

    @Test
    fun detectsAv1FtypHeaderAccurately() {
        val av1Header = byteArrayOf(
            0, 0, 0, 32,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0, 0, 2, 0,
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            'a'.code.toByte(), 'v'.code.toByte(), '0'.code.toByte(), '1'.code.toByte()
        )
        assertTrue(TrailerStreamResolver.isAv1FtypHeader(av1Header, av1Header.size))

        val h264Header = byteArrayOf(
            0, 0, 0, 28,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), '5'.code.toByte(),
            0, 0, 2, 0,
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), '5'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), '6'.code.toByte(),
            'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '1'.code.toByte()
        )
        assertFalse(TrailerStreamResolver.isAv1FtypHeader(h264Header, h264Header.size))
    }

    @Test
    fun localVideoCacheReturnsValidFileAndRejectsTinyFile() {
        val ctx = RuntimeEnvironment.getApplication()
        val key = "localCacheTestKey"
        val dir = File(ctx.cacheDir, "trailers").apply { mkdirs() }
        val file = File(dir, "$key.mp4")

        // Tiny corrupt file must be ignored & deleted
        file.writeBytes(ByteArray(1024))
        assertNull(TrailerStreamResolver.getCachedLocalFile(ctx, key))
        assertFalse(file.exists())

        // Valid-sized file must be returned immediately
        file.writeBytes(ByteArray(24 * 1024))
        assertNotNull(TrailerStreamResolver.getCachedLocalFile(ctx, key))
        TrailerStreamResolver.deleteLocalFile(ctx, key)
        assertNull(TrailerStreamResolver.getCachedLocalFile(ctx, key))
    }

    @Test
    fun extractsOmdownActionHashAndPrefers720pH264Stream() {
        val js = """
            var a=(0,e.createServerReference)("00e80003fc4c355c43d66bda1a38904bc2d1927491",e.callServer,void 0,e.findSourceMapURL,"getStatsAction");
            var b=(0,e.createServerReference)("70b6099d8c2707e51cbe673d182dc951591280b368",e.callServer,void 0,e.findSourceMapURL,"resolveMediaAction");
        """.trimIndent()
        assertEquals(
            "70b6099d8c2707e51cbe673d182dc951591280b368",
            TrailerStreamResolver.extractOmdownActionHash(js)
        )

        val stream720 = "/api/media/stream?token=abc.def.ghi"
        val hexLen = stream720.length.toString(16)
        val flight = """
            0:{"a":"$@1","b":"build"}
            1:{"success":true,"data":{"title":"Dune","formats":[{"id":"yt_adaptive_137_1080p","label":"Video MP4 · 1080p","kind":"video","ext":"mp4","downloadUrl":"$10"},{"id":"yt_adaptive_136_720p","label":"Video MP4 · 720p","kind":"video","ext":"mp4","downloadUrl":"$11"},{"id":"yt_native_audio_139","label":"Audio MP3","kind":"audio","ext":"mp3","downloadUrl":"$12"}],"profile":"x"}}
            10:/api/media/stream?token=1080
            11:T$hexLen,$stream720
            12:/api/media/stream?token=audio
        """.trimIndent()
        assertEquals(
            "https://www.omdown.site/api/media/stream?token=abc.def.ghi",
            TrailerStreamResolver.parseOmdownStreamUrl(flight)
        )
        assertNull(TrailerStreamResolver.parseOmdownStreamUrl("""1:{"success":false,"error":"blocked"}"""))

        val flightWith480 = """
            0:{"a":"$@1","b":"build"}
            1:{"success":true,"data":{"title":"Dune","formats":[{"id":"yt_adaptive_136_720p","label":"Video MP4 · 720p","kind":"video","ext":"mp4","downloadUrl":"$10"},{"id":"yt_adaptive_135_480p","label":"Video MP4 · 480p","kind":"video","ext":"mp4","downloadUrl":"$11"}],"profile":"x"}}
            10:/api/media/stream?token=720
            11:/api/media/stream?token=480
        """.trimIndent()
        assertEquals(
            "https://www.omdown.site/api/media/stream?token=480",
            TrailerStreamResolver.parseOmdownStreamUrl(flightWith480)
        )
    }

    @Test
    fun parsesSnapAnyJsonAndSignsHmacFooter() {
        val footer = SnapAnyTrailerClient.computeFooter("https://www.youtube.com/watch?v=abc", "en", "1700000000000", "test-secret")
        assertEquals(64, footer.length)

        val json = """
            {
              "medias": [
                {
                  "media_type": "video",
                  "resource_proxy_url": "https://proxy.example.com/fallback.webm",
                  "variants": [
                    {"quality_label": "4K", "video_ext": "webm", "video_codec": "vp9", "video_proxy_url": "https://proxy.example.com/4k.webm"},
                    {"quality_label": "720p", "video_ext": "mp4", "video_codec": "h264", "video_proxy_url": "https://proxy.example.com/720.mp4"},
                    {"quality_label": "480p", "video_ext": "mp4", "video_codec": "h264", "video_proxy_url": "https://proxy.example.com/480.mp4"}
                  ]
                },
                {
                  "media_type": "audio",
                  "resource_proxy_url": "https://proxy.example.com/audio.m4a"
                }
              ]
            }
        """.trimIndent()
        val pair = SnapAnyTrailerClient.parseResponse(json)
        assertNotNull(pair)
        assertEquals("https://proxy.example.com/480.mp4", pair?.videoUrl)
        assertEquals("https://proxy.example.com/audio.m4a", pair?.audioUrl)
        assertEquals("480p", pair?.quality)
    }
}
