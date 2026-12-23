package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackedJsExtractorTest {

    @Test
    fun canExtractMatchesVidHideFamilyOnly() {
        assertTrue(PackedJsExtractor.canExtract("https://morencius.com/e/abc123"))
        assertTrue(PackedJsExtractor.canExtract("https://peytonepre.com/embed/7uewwge5qau5"))
        assertTrue(PackedJsExtractor.canExtract("https://vidhidepre.com/embed/4lihdqy163zk"))
        assertTrue(PackedJsExtractor.canExtract("https://vidhideplus.com/embed/118eyebvecju"))
        assertTrue(PackedJsExtractor.canExtract("https://callistanise.com/embed/xyz"))
        assertTrue(PackedJsExtractor.canExtract("https://hgcloud.to/e/secj6zmbtrcq"))
        assertTrue(PackedJsExtractor.canExtract("https://hglink.to/e/hukho9tjg95k"))
        assertTrue(PackedJsExtractor.canExtract("https://dhcplay.com/e/8odb7d2y3a6q"))
        assertFalse(PackedJsExtractor.canExtract("https://voe.sx/e/abc"))
        assertFalse(PackedJsExtractor.canExtract("https://doodstream.com/e/abc"))
    }

    @Test
    fun rewritesHgCloudRotatorToHgPlayCdn() {
        val packed = """
            <script>eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0 1={"2":"3://4.5/6.7"};',8,8,'var|links|hls2|https|cdn|example|master|m3u8'.split('|'),0,{}))</script>
        """.trimIndent()
        var requestedUrl = ""
        val stream = PackedJsExtractor.resolve("https://hgcloud.to/e/secj6zmbtrcq") { u, _ ->
            requestedUrl = u
            packed to u
        }
        assertEquals("https://hgplaycdn.com/e/secj6zmbtrcq", requestedUrl)
        assertNotNull(stream)
        assertEquals("https://cdn.example/master.m3u8", stream!!.url)
        assertEquals("https://hgplaycdn.com/", stream.referer)
    }

    @Test
    fun unpacksDeanEdwardsAndResolvesLinksObject() {
        // Encodes: var links={"hls4":"/stream/tok/master.m3u8","hls2":"https://cdn.example/master.m3u8"};
        val packed = """
            <script>eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c.toString(a)+'\\b','g'),k[c]);return p}('0 1={"2":"/3/4/5.6","7":"8://9.a/5.6"};',11,11,'var|links|hls4|stream|tok|master|m3u8|hls2|https|cdn|example'.split('|'),0,{}))</script>
        """.trimIndent()
        val unpacked = PackedJsExtractor.unpackDeanEdwards(packed)
        assertNotNull(unpacked)
        val stream = PackedJsExtractor.resolve("https://morencius.com/e/abc123") { _, _ ->
            packed to "https://morencius.com/e/abc123"
        }
        assertNotNull(stream)
        assertEquals("https://morencius.com/stream/tok/master.m3u8", stream!!.url)
        assertEquals("application/x-mpegurl", stream.mimeType)
        assertEquals("https://morencius.com/", stream.referer)
        assertEquals(2, stream.variants.size)
        assertEquals("https://cdn.example/master.m3u8", stream.variants[1].url)
    }
}
