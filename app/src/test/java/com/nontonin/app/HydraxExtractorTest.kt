package com.nontonin.app

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher

@RunWith(RobolectricTestRunner::class)
class HydraxExtractorTest {

    @Test
    fun extractsSlugsAndIdentifiesHydraxUrls() {
        assertTrue(HydraxExtractor.isHydraxUrl("https://abyssplayer.com/BR2j5YfDM"))
        assertTrue(HydraxExtractor.isHydraxUrl("https://videonode.de/iframe3/hydrax/_TDl4He11wlVtlvBJL4TUQ"))
        assertTrue(MirrorSupport.isHydraxServer("HYDRAX", "https://abyssplayer.com/BR2j5YfDM"))
        assertEquals("BR2j5YfDM", HydraxExtractor.extractSlug("https://abyssplayer.com/BR2j5YfDM"))
        assertEquals("BR2j5YfDM", HydraxExtractor.extractSlug("https://abysscdn.com/?v=BR2j5YfDM"))
        assertEquals("abc_123-XY", HydraxExtractor.extractSlug("https://short.icu/abc_123-XY"))
    }

    @Test
    fun parsesHtmlDatasDecryptsMediaAndExtractsR2AndSubtitles() {
        val mediaJson = """
            {
              "mp4": {
                "sources": [
                  {
                    "label": "480p",
                    "res_id": 3,
                    "size": 343232629,
                    "codec": "h264",
                    "status": true,
                    "path": "9/e/8/f1dbbb3461d8ff31ee78fd55d1361.343232629.3",
                    "url": "https://g98ooid4p28.sssrr.org",
                    "partSize": 0,
                    "sub": "9yn1pxsqy0"
                  },
                  {
                    "label": "720p",
                    "res_id": 4,
                    "size": 671443632,
                    "codec": "h264",
                    "status": true,
                    "path": "0/3/a/9ff5748f4ef44dc0d289e5de6036c.671443632.4",
                    "url": "https://pxqg0b5k1i0.sssrr.org",
                    "partSize": 336592896,
                    "sub": "gi7owxbf32"
                  },
                  {
                    "label": "1080p",
                    "res_id": 5,
                    "size": 863587124,
                    "codec": "av1",
                    "status": true,
                    "sub": "cqndlnxcq36"
                  }
                ],
                "domains": ["gi7owxbf32.sssrr.org", "cqndlnxcq36.sssrr.org"]
              }
            }
        """.trimIndent()

        val userId = "216492"
        val slug = "BR2j5YfDM"
        val md5Id = "31520435"
        val aesMethod = HydraxExtractor::class.java.declaredMethods.first { it.name.startsWith("aesCtrTransform") }.apply { isAccessible = true }
        val encBytes = aesMethod.invoke(
            HydraxExtractor,
            mediaJson.toByteArray(Charsets.UTF_8),
            "$userId:$slug:$md5Id",
            Cipher.ENCRYPT_MODE
        ) as ByteArray
        val mediaLatin1 = String(encBytes, Charsets.ISO_8859_1)

        val payloadJson = JSONObject().apply {
            put("slug", slug)
            put("md5_id", 31520435)
            put("user_id", 216492)
            put("media", mediaLatin1)
            put(
                "config",
                JSONObject().put(
                    "subtitles",
                    org.json.JSONArray().put(
                        JSONObject()
                            .put("lang", "Indonesian")
                            .put("slug", "id-sub")
                            .put("type", "vtt")
                    )
                )
            )
        }.toString()

        val datasB64 = Base64.getEncoder().encodeToString(payloadJson.toByteArray(Charsets.ISO_8859_1))
        val html = """
            <!DOCTYPE html><html><body>
            <script>const datas = "$datasB64";abyssplayer.stream(JSON.parse(atob(datas)), {});</script>
            </body></html>
        """.trimIndent()

        val extracted = HydraxExtractor.resolve("https://abyssplayer.com/BR2j5YfDM") { url, _, _ ->
            if (url == "https://abyssplayer.com/BR2j5YfDM") html to url else null
        }

        assertNotNull(extracted)
        extracted!!
        assertEquals("720p", extracted.defaultVariant.label)
        assertEquals(2, extracted.variants.size) // 480p and 720p (av1 skipped)
        val v720 = extracted.defaultVariant
        assertNotNull(v720.r2Spec)
        assertEquals(
            "https://pxqg0b5k1i0.sssrr.org/0/3/a/9ff5748f4ef44dc0d289e5de6036c.671443632.4",
            v720.r2Spec!!.baseUrl
        )
        assertEquals(671443632L, v720.r2Spec!!.totalSize)
        assertEquals(336592896L, v720.r2Spec!!.partSize)
        assertEquals("https://abyssplayer.com/", extracted.referer)
        assertEquals(1, extracted.subtitles.size)
        assertEquals("https://cdn.iamcdn.net/subtitle/31520435/id-sub.vtt", extracted.subtitles[0].url)
        assertEquals("Indonesian", extracted.subtitles[0].label)
    }

    @Test
    fun fallsBackToInfoEndpointWhenHtmlHasNoInlineDatas() {
        val infoJson = """
            {
              "slug": "XYZ9876",
              "md5_id": "999",
              "user_id": "111",
              "media": {
                "mp4": {
                  "sources": [
                    {
                      "label": "720p",
                      "size": 1048576,
                      "codec": "h264",
                      "path": "a/b/c.1048576.4",
                      "url": "https://cdn.example.org",
                      "partSize": 0
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        var infoCalled = false
        val extracted = HydraxExtractor.resolve("https://short.icu/XYZ9876") { url, _, hdrs ->
            when (url) {
                "https://short.icu/XYZ9876" -> "<html><div id='player'></div></html>" to "https://abysscdn.com/?v=XYZ9876"
                "https://abysscdn.com/info/XYZ9876" -> {
                    infoCalled = true
                    assertEquals("1920x1080", hdrs["x-client-screen"])
                    infoJson to url
                }
                else -> null
            }
        }

        assertTrue(infoCalled)
        assertNotNull(extracted)
        assertEquals("https://cdn.example.org/a/b/c.1048576.4", extracted!!.defaultVariant.r2Spec!!.baseUrl)
    }

    @Test
    fun r2DataSourceDecryptsHeaderAndStitchesMultiPartStreams() {
        // Construct a synthetic 150 KB MP4 split into part 0 (100 KB) and part 1 (50 KB),
        // with the first 65536 bytes encrypted via AES-CTR using MD5("testfile.153600.4").
        val partSize = 100_000L
        val totalSize = 150_000
        val plain = ByteArray(totalSize) { i -> (i * 31 + 7).toByte() }
        val sig = "\u0000\u0000\u0000\u0018ftypmp42\u0000\u0000\u0000\u0000mp42isom".toByteArray(Charsets.ISO_8859_1)
        System.arraycopy(sig, 0, plain, 0, sig.size)

        val baseUrl = "https://cdn.example.org/0/1/2/testfile.153600.4"
        val keySeed = "testfile.153600.4"
        val aesMethod2 = HydraxExtractor::class.java.declaredMethods.first { it.name.startsWith("aesCtrTransform") }.apply { isAccessible = true }
        val encryptedHeader = aesMethod2.invoke(
            HydraxExtractor,
            plain.copyOfRange(0, HydraxR2DataSource.HEADER_CRYPT_LIMIT),
            keySeed,
            Cipher.ENCRYPT_MODE
        ) as ByteArray
        val part0Remote = encryptedHeader + plain.copyOfRange(HydraxR2DataSource.HEADER_CRYPT_LIMIT, partSize.toInt())
        val part1Remote = plain.copyOfRange(partSize.toInt(), totalSize)

        val fakeFactory = DataSource.Factory {
            object : BaseDataSource(false) {
                private var data: ByteArray = ByteArray(0)
                private var pos = 0
                private var rem = 0
                private var uri: Uri? = null

                override fun open(dataSpec: DataSpec): Long {
                    uri = dataSpec.uri
                    data = when (dataSpec.uri.toString()) {
                        baseUrl -> part0Remote
                        "${baseUrl}1" -> part1Remote
                        else -> throw IllegalStateException("Unexpected URI: ${dataSpec.uri}")
                    }
                    pos = dataSpec.position.toInt()
                    val avail = data.size - pos
                    rem = if (dataSpec.length != C.LENGTH_UNSET.toLong()) minOf(dataSpec.length.toInt(), avail) else avail
                    return rem.toLong()
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    if (rem <= 0) return C.RESULT_END_OF_INPUT
                    val n = minOf(length, rem)
                    System.arraycopy(data, pos, buffer, offset, n)
                    pos += n
                    rem -= n
                    return n
                }

                override fun getUri(): Uri? = uri
                override fun close() {}
            }
        }

        val spec = HydraxExtractor.R2SourceSpec(
            label = "720p",
            baseUrl = baseUrl,
            totalSize = totalSize.toLong(),
            partSize = partSize,
            headers = mapOf("Referer" to "https://abyssplayer.com/")
        )
        val ds = HydraxR2DataSource(spec, fakeFactory, ConcurrentHashMap())

        // 1) Read full stream from 0 across both 64 KB header boundary and 100 KB part boundary.
        val openedLen = ds.open(DataSpec(Uri.parse("hydrax-r2://test/720p")))
        assertEquals(totalSize.toLong(), openedLen)
        val out = ByteArray(totalSize)
        var readTotal = 0
        val chunk = ByteArray(16_384)
        while (true) {
            val n = ds.read(chunk, 0, chunk.size)
            if (n == C.RESULT_END_OF_INPUT) break
            System.arraycopy(chunk, 0, out, readTotal, n)
            readTotal += n
        }
        ds.close()
        assertEquals(totalSize, readTotal)
        assertArrayEquals(plain, out)

        // 2) Seek directly across part 0 -> part 1 boundary (99,900 .. 100,199).
        ds.open(DataSpec.Builder().setUri(Uri.parse("hydrax-r2://test/720p")).setPosition(99_900L).setLength(300L).build())
        val seekBuf = ByteArray(300)
        var sRead = 0
        while (sRead < 300) {
            val n = ds.read(seekBuf, sRead, 300 - sRead)
            if (n == C.RESULT_END_OF_INPUT) break
            sRead += n
        }
        ds.close()
        assertEquals(300, sRead)
        assertArrayEquals(plain.copyOfRange(99_900, 100_200), seekBuf)

        // 3) Out-of-range seek throws standard DataSourceException.
        try {
            ds.open(DataSpec.Builder().setUri(Uri.parse("hydrax-r2://test/720p")).setPosition(totalSize + 1L).build())
            fail("Expected DataSourceException for out-of-range position")
        } catch (e: DataSourceException) {
            assertEquals(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, e.reason)
        }
    }
}
