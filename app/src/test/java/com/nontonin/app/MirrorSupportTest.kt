package com.nontonin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorSupportTest {

    @Test
    fun identifiesMajorMovieAndAnimeMirrors() {
        assertEquals("streamwish", MirrorSupport.identify("https://streamwish.to/e/abc123").key)
        assertEquals("vidhide", MirrorSupport.identify("https://vidhidepro.com/v/xyz").key)
        assertEquals("filemoon", MirrorSupport.identify("https://filemoon.sx/e/999").key)
        assertEquals("dood", MirrorSupport.identify("https://ds2play.com/e/111").key)
        assertEquals("mixdrop", MirrorSupport.identify("https://mixdrop.ag/e/222").key)
        assertEquals("streamtape", MirrorSupport.identify("https://streamtape.com/e/333").key)
        assertEquals("voe", MirrorSupport.identify("https://voe.sx/e/444").key)
        assertEquals("mp4upload", MirrorSupport.identify("https://www.mp4upload.com/embed-abc.html").key)
        assertEquals("desustream", MirrorSupport.identify("https://desustream.info/otakudesu/1").key)
        assertEquals("okru", MirrorSupport.identify("https://ok.ru/videoembed/12345").key)
        assertEquals("abyss", MirrorSupport.identify("https://abyssplayer.com/BR2j5YfDM").key)
        assertEquals("mega", MirrorSupport.identify("https://mega.nz/embed/abc").key)
    }

    @Test
    fun choosesIframeWrappingAndOwnRefererCorrectly() {
        assertTrue(MirrorSupport.needsIframeWrapper("StreamWish", "https://streamwish.to/e/1", "https://animasu.dog/"))
        assertTrue(MirrorSupport.needsIframeWrapper("CAST", "https://mfw09.org/e/1", "https://videonode.de/"))
        assertFalse(MirrorSupport.needsIframeWrapper("Mega", "https://mega.nz/embed/1", "https://animasu.dog/"))
        assertFalse(MirrorSupport.needsIframeWrapper("Direct", "https://cdn.example.com/ep1.mp4", "https://animasu.dog/"))
        assertEquals("https://www.mp4upload.com/", MirrorSupport.preferredReferer("https://www.mp4upload.com/embed-1.html", "https://animasu.dog/"))
        assertTrue(MirrorSupport.isDirectMediaUrl("https://cdn.example.com/movie.m3u8?token=abc"))
    }

    @Test
    fun detectsSniffableStreamsAndSkipsSegmentsAndAds() {
        assertTrue(MirrorSupport.isSniffableStreamUrl("https://cdn1.example.com/hls/master.m3u8?t=abc"))
        assertTrue(MirrorSupport.isMasterPlaylist("https://cdn1.example.com/hls/master.m3u8?t=abc"))
        assertTrue(MirrorSupport.isSniffableStreamUrl("https://cdn2.example.com/video/1080p.mp4"))
        assertFalse(MirrorSupport.isSniffableStreamUrl("https://cdn1.example.com/hls/seg_001.ts"))
        assertFalse(MirrorSupport.isSniffableStreamUrl("https://cdn1.example.com/hls/chunk.m4s"))
        assertFalse(MirrorSupport.isSniffableStreamUrl("https://cdn1.example.com/thumb/preview.mp4"))
        assertFalse(MirrorSupport.isSniffableStreamUrl("https://googleads.g.doubleclick.net/video.mp4"))
        assertFalse(MirrorSupport.isSniffableStreamUrl("https://cdn1.example.com/subs/id.vtt"))
    }

    @Test
    fun supportsBloggerGoogleVideoDirectPlaybackAndStripsRangeParams() {
        val gvUrl = "https://rr2---sn-uxa3vhnxa-2ahz.googlevideo.com/videoplayback?expire=1797901077&itag=18&source=blogger&mime=video/mp4&dur=1420.248&range=0-65535&rn=2&rbuf=0&sig=abc"
        assertEquals("googlevideo", MirrorSupport.identify(gvUrl).key)
        assertEquals(0, MirrorSupport.identify(gvUrl).priority)
        assertTrue(MirrorSupport.isDirectMediaUrl(gvUrl))
        assertTrue(MirrorSupport.isSniffableStreamUrl(gvUrl))
        assertFalse(MirrorSupport.needsIframeWrapper("Blogger", gvUrl, "https://v21.animasu.dog/"))
        assertEquals("https://www.blogger.com/", MirrorSupport.preferredReferer(gvUrl, "https://videonode.de/"))
        val cleaned = MirrorSupport.cleanSniffedStreamUrl(gvUrl)
        assertFalse(cleaned.contains("range="))
        assertFalse(cleaned.contains("rn="))
        assertFalse(cleaned.contains("rbuf="))
        assertTrue(cleaned.contains("itag=18"))
        assertTrue(cleaned.contains("sig=abc"))
        assertFalse(MirrorSupport.isDirectMediaUrl("https://rr2.googlevideo.com/videoplayback?itag=140&mime=audio/mp4"))
    }
}
