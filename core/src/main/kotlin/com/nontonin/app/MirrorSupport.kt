package com.nontonin.app

import java.net.URI

/**
 * Central registry for recognizing, ranking, labeling, and configuring
 * all common movie & anime streaming embed mirror hosts.
 */
object MirrorSupport {

    data class MirrorInfo(
        val key: String,
        val displayName: String,
        val priority: Int,
        val wrapInIframe: Boolean,
        val preferOwnReferer: Boolean = false
    )

    private val RULES: List<Pair<Regex, MirrorInfo>> = listOf(
        // Direct / fast reliable hosts
        Regex("""\.mp4(\?|$)|\.m3u8(\?|$)""", RegexOption.IGNORE_CASE) to
            MirrorInfo("direct", "Direct", 0, wrapInIframe = false),
        Regex("""blogger\.com|blogspot\.com|googleusercontent\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("blogger", "Blogger", 0, wrapInIframe = false),
        Regex("""googlevideo\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("googlevideo", "GoogleVideo", 0, wrapInIframe = false),
        Regex("""videonode\.de|playcdn|mfw09|byse|turkvearab""", RegexOption.IGNORE_CASE) to
            MirrorInfo("videonode", "CAST/P2P", 0, wrapInIframe = true),
        Regex("""abyss\.to|abysscdn|abyssplayer|hydrax|playhydrax|short\.icu""", RegexOption.IGNORE_CASE) to
            MirrorInfo("abyss", "Abyss", 1, wrapInIframe = false),
        Regex("""pixeldrain\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("pixeldrain", "PixelDrain", 1, wrapInIframe = false),
        Regex("""drive\.google\.com|docs\.google\.com|gdriveplayer""", RegexOption.IGNORE_CASE) to
            MirrorInfo("gdrive", "Google Drive", 1, wrapInIframe = false),
        Regex("""desustream|otakudesu|kuramanime|samehadaku|anoboy|acefile""", RegexOption.IGNORE_CASE) to
            MirrorInfo("desustream", "DesuStream", 1, wrapInIframe = true),
        Regex("""streamwish|swdyu|wishonly|wishfast|strwish|sfastwish|awish|dwish|mwish|hgcloud|hglink|hgplaycdn|hglamioz|niramirus|playnixes|audinifer|vibuxer|dhcplay|cybervynx|gradehgplus|hlswish|playerwish|hailindihg|jodwish|iplayerhls|ghbrisk|swhoi""", RegexOption.IGNORE_CASE) to
            MirrorInfo("streamwish", "StreamWish", 1, wrapInIframe = true),
        Regex("""vidhide|filelions|ryderjet|dhtpre""", RegexOption.IGNORE_CASE) to
            MirrorInfo("vidhide", "VidHide", 1, wrapInIframe = true),
        Regex("""filemoon|moonmov|kerapoxy|fmoonembed""", RegexOption.IGNORE_CASE) to
            MirrorInfo("filemoon", "Filemoon", 1, wrapInIframe = true),
        Regex("""mp4upload\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("mp4upload", "MP4Upload", 1, wrapInIframe = true, preferOwnReferer = true),
        Regex("""yourupload\.com|yucache""", RegexOption.IGNORE_CASE) to
            MirrorInfo("yourupload", "YourUpload", 2, wrapInIframe = true, preferOwnReferer = true),
        Regex("""dood|d0000d|d000d|ds2play|dooood|myvidplay|my3cloud|vide0\.net|vvide0|do7go|vidply|dooodster|playmogo""", RegexOption.IGNORE_CASE) to
            MirrorInfo("dood", "DoodStream", 3, wrapInIframe = false, preferOwnReferer = true),
        Regex("""mixdrop|mdfx9dc8n|mxdrop|mixdrp""", RegexOption.IGNORE_CASE) to
            MirrorInfo("mixdrop", "MixDrop", 2, wrapInIframe = true),
        Regex("""streamtape|strtape|shavetape|tapepops|stapewithadblock""", RegexOption.IGNORE_CASE) to
            MirrorInfo("streamtape", "Streamtape", 2, wrapInIframe = true),
        Regex("""voe\.sx|voe-unblock|launchreliant|nathanfromsubject""", RegexOption.IGNORE_CASE) to
            MirrorInfo("voe", "VOE", 0, wrapInIframe = true),
        Regex("""lulustream|luluvdo|luluvid""", RegexOption.IGNORE_CASE) to
            MirrorInfo("lulustream", "LuluStream", 2, wrapInIframe = true),
        Regex("""morencius|peytonepre|vidhide(?:plus|pre|pro|hub|vip)?|callistanise|earnvids|movearnpre|dingtezuni|minochinos|filelions""", RegexOption.IGNORE_CASE) to
            MirrorInfo("earnvids", "VidHide", 0, wrapInIframe = true),
        Regex("""vidmoly\.(to|me)""", RegexOption.IGNORE_CASE) to
            MirrorInfo("vidmoly", "VidMoly", 2, wrapInIframe = true),
        Regex("""ok\.ru|odnoklassniki""", RegexOption.IGNORE_CASE) to
            MirrorInfo("okru", "OK.ru", 2, wrapInIframe = true),
        Regex("""vk\.com|vkvideo\.ru""", RegexOption.IGNORE_CASE) to
            MirrorInfo("vk", "VK", 2, wrapInIframe = true),
        Regex("""dailymotion\.com|dai\.ly""", RegexOption.IGNORE_CASE) to
            MirrorInfo("dailymotion", "Dailymotion", 2, wrapInIframe = false),
        Regex("""rumble\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("rumble", "Rumble", 2, wrapInIframe = false),
        Regex("""krakenfiles\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("krakenfiles", "KrakenFiles", 3, wrapInIframe = false),
        Regex("""gofile\.io""", RegexOption.IGNORE_CASE) to
            MirrorInfo("gofile", "GoFile", 3, wrapInIframe = false),
        Regex("""vidoza\.net|videzz\.net""", RegexOption.IGNORE_CASE) to
            MirrorInfo("vidoza", "Vidoza", 3, wrapInIframe = true),
        Regex("""upstream\.to""", RegexOption.IGNORE_CASE) to
            MirrorInfo("upstream", "Upstream", 3, wrapInIframe = true),
        Regex("""sendvid\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("sendvid", "Sendvid", 3, wrapInIframe = true),
        Regex("""sibnet\.ru""", RegexOption.IGNORE_CASE) to
            MirrorInfo("sibnet", "Sibnet", 3, wrapInIframe = true),
        Regex("""streamlare\.com|sltube""", RegexOption.IGNORE_CASE) to
            MirrorInfo("streamlare", "Streamlare", 3, wrapInIframe = true),
        Regex("""f16px|turbovid|rpmvid""", RegexOption.IGNORE_CASE) to
            MirrorInfo("turbo", "TurboVid", 3, wrapInIframe = true),
        Regex("""mega\.nz|mega\.co\.nz""", RegexOption.IGNORE_CASE) to
            MirrorInfo("mega", "Mega", 1, wrapInIframe = false),
        Regex("""bestx\.stream""", RegexOption.IGNORE_CASE) to
            MirrorInfo("bestx", "BestX", 6, wrapInIframe = true),
        Regex("""terabox\.com|teraboxapp\.com|1024terabox\.com""", RegexOption.IGNORE_CASE) to
            MirrorInfo("terabox", "Terabox", 6, wrapInIframe = false)
    )

    private val DEFAULT_INFO = MirrorInfo("embed", "Mirror", 3, wrapInIframe = true)

    fun identify(url: String?): MirrorInfo {
        if (url.isNullOrBlank()) return DEFAULT_INFO
        for ((re, info) in RULES) {
            if (re.containsMatchIn(url)) return info
        }
        return DEFAULT_INFO
    }

    private val PROGRESSIVE_ITAG_RE = Regex("""[?&]itag=(18|22|37|59|78)(?:&|$)""", RegexOption.IGNORE_CASE)
    private val STRIP_GV_PARAMS_RE = Regex("""([?&])(?:range|rn|rbuf)=[^&]*(&?)""", RegexOption.IGNORE_CASE)

    fun isDirectMediaUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val low = url.lowercase()
        val path = low.substringBefore('?').substringBefore('#')
        if (path.endsWith(".mp4") || path.endsWith(".m3u8") || path.endsWith(".webm")) return true
        // Blogger / Google Video direct progressive MP4 stream (no .mp4 extension on /videoplayback)
        if (low.contains("googlevideo.com/videoplayback") && !low.contains("mime=audio")) {
            return low.contains("mime=video") || PROGRESSIVE_ITAG_RE.containsMatchIn(low)
        }
        return false
    }

    /**
     * Strips chunked range/buffer params from sniffed googlevideo.com/videoplayback URLs
     * so ExoPlayer streams the full episode instead of stopping after a single byte chunk.
     */
    fun cleanSniffedStreamUrl(url: String): String {
        if (!url.contains("googlevideo.com/videoplayback", ignoreCase = true)) return url
        var cleaned = url
        while (true) {
            val next = STRIP_GV_PARAMS_RE.replace(cleaned) { m ->
                val prefix = m.groupValues[1]
                val suffix = m.groupValues[2]
                when {
                    prefix == "?" && suffix == "&" -> "?"
                    prefix == "&" && suffix == "&" -> "&"
                    else -> ""
                }
            }
            if (next == cleaned) break
            cleaned = next
        }
        return cleaned.trimEnd('?', '&')
    }

    /**
     * Detects real playable stream manifests/videos sniffed from embed WebViews (CAST/P2P/HYDRAX/etc.),
     * skipping chunks (.ts/.m4s), images, fonts, subtitles, and obvious tiny preview clips.
     */
    fun isSniffableStreamUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) return false
        val low = url.lowercase()
        val path = low.substringBefore('?').substringBefore('#')
        if (path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".jpg") ||
            path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") ||
            path.endsWith(".gif") || path.endsWith(".svg") || path.endsWith(".vtt") ||
            path.endsWith(".srt") || path.endsWith(".css") || path.endsWith(".js") ||
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".json")
        ) return false
        if (low.contains("doubleclick") || low.contains("googlesyndication") ||
            low.contains("favicon") || low.contains("/thumb") || low.contains("/preview") ||
            low.contains("sprite") || low.contains("vast") || low.contains("analytics") ||
            low.contains("ping.") || low.contains("/ads/")
        ) return false
        return path.endsWith(".m3u8") ||
            path.endsWith(".mp4") ||
            path.endsWith(".webm") ||
            path.endsWith(".mkv") ||
            low.contains("mime=video") ||
            low.contains("type=hls") ||
            low.contains("/master.m3u8") ||
            low.contains("/playlist.m3u8") ||
            low.contains("/index.m3u8") ||
            low.contains("/api/videos/stream/") ||
            low.contains("/hls/") && !path.endsWith(".key")
    }

    fun isMasterPlaylist(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val low = url.lowercase()
        return low.contains("master.m3u8") || low.contains("playlist.m3u8")
    }

    fun normalizeEmbedUrl(raw: String, pageUrl: String): String {
        val t = raw.trim()
        if (t.isEmpty()) return ""
        return when {
            t.startsWith("//") -> "https:$t"
            t.startsWith("http://", true) || t.startsWith("https://", true) -> t
            else -> Lk21Client.resolveUrl(pageUrl, t)
        }
    }

    fun isHydraxServer(serverName: String, url: String): Boolean {
        if (serverName.equals("HYDRAX", true)) return true
        return identify(url).key == "abyss" ||
            url.contains("/hydrax/", true) ||
            url.contains("host=hydrax", true)
    }

    fun needsIframeWrapper(serverName: String, url: String, referer: String): Boolean {
        if (isDirectMediaUrl(url)) return false
        if (isHydraxServer(serverName, url)) return false
        if (serverName.equals("CAST", true) ||
            serverName.equals("P2P", true) ||
            referer.contains("videonode.de", true)
        ) return true
        return identify(url).wrapInIframe
    }

    fun preferredReferer(url: String, fallbackReferer: String): String {
        val info = identify(url)
        if (info.preferOwnReferer) {
            try {
                val u = URI(url)
                if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                    return "${u.scheme}://${u.host}/"
                }
            } catch (_: Throwable) {}
        }
        if (url.contains("googlevideo.com", ignoreCase = true) && url.contains("source=blogger", ignoreCase = true)) {
            return "https://www.blogger.com/"
        }
        return fallbackReferer.ifBlank { "https://videonode.de/" }
    }

    fun resolutionScore(label: String): Int = when {
        "4k" in label.lowercase() || "2160" in label -> 2160
        "1080" in label -> 1080
        "720" in label -> 720
        "480" in label -> 480
        "360" in label -> 360
        else -> 0
    }
}
