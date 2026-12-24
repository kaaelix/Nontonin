package com.nontonin.desktop

import com.nontonin.app.AnimasuClient
import com.nontonin.app.IdMoviesClient
import com.nontonin.app.Lk21Client
import com.nontonin.app.NontoninPlatform
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

/**
 * Desktop JVM adapter wiring `:core` (`Lk21Client`, `AnimasuClient`, `MirrorSupport`,
 * `CastExtractor`, `HydraxExtractor`, `SnapAnyTrailerClient`) to `DesktopVerifyStore`.
 * Ensures Desktop runs 100% the exact same catalog, filter, and stream logic as Android Mobile & TV!
 */
object DesktopCoreBridge {
    @Volatile private var initialized = false

    fun ensureInit() {
        if (initialized) return
        initialized = true
        NontoninPlatform.logger = { level, tag, msg ->
            if (level == "W" || level == "E") System.err.println("[$level/$tag] $msg")
        }
        NontoninPlatform.cookieProvider = { rawUrl ->
            DesktopVerifyStore.getCookieForUrl(rawUrl)
        }
        NontoninPlatform.connectionOpener = { rawUrl ->
            DesktopDohNetwork.openConnection(rawUrl)
        }
        NontoninPlatform.onClearNetworkCache = { DesktopDohNetwork.clearCache() }
        NontoninPlatform.onInvalidateHost = { host -> DesktopDohNetwork.invalidate(host) }
        DesktopDohNetwork.prefetchHosts(
            listOf("lk21.de", "drama.mu", "tv.nontondrama.vip", "tv1.nontondrama.vip", "api-cdn.sera.ai.id", "nontonin.sera.ai.id", "v21.animasu.dog")
        )

        Lk21Client.configure(
            nextMode = Lk21Client.API_MODE_DIRECT,
            nextBase = Lk21Client.DEFAULT_LK21_BASE_URL,
            nextSeries = Lk21Client.DEFAULT_SERIES_BASE_URL,
            nextApi = "",
            nextToken = ""
        )

        // Route read-only API calls through Gcore CDN (api-cdn.sera.ai.id) so cache HITs use 0 Worker quota.
        IdMoviesClient.proxyBaseUrl = "https://api-cdn.sera.ai.id"
        AnimasuClient.aliasResolver = { q ->
            var conn: HttpURLConnection? = null
            try {
                val enc = URLEncoder.encode(q, "UTF-8")
                conn = (URI("https://api-cdn.sera.ai.id/anilist?q=$enc").toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_000
                    readTimeout = 5_000
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode !in 200..299) emptyList()
                else {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val t = JSONObject(body).optJSONObject("data")?.optJSONObject("Media")?.optJSONObject("title")
                    listOf(
                        t?.optString("romaji").orEmpty().takeIf { it != "null" }.orEmpty(),
                        t?.optString("english").orEmpty().takeIf { it != "null" }.orEmpty()
                    ).filter { it.isNotBlank() }.distinct()
                }
            } catch (_: Throwable) {
                emptyList()
            } finally {
                try { conn?.disconnect() } catch (_: Throwable) {}
            }
        }

        // Hydrate saved WebKit2 cookies + User-Agent so Cloudflare cf_clearance matches the exact UA on startup!
        val savedUa = DesktopVerifyStore.getUserAgent().ifBlank { null }
        for ((host, cookie) in DesktopVerifyStore.allCookies()) {
            if (host.isNotBlank() && cookie.isNotBlank()) {
                Lk21Client.updateVerifiedSession("https://$host/", cookie, savedUa)
            }
        }
    }

    fun onVerified(url: String, cookieHeader: String, userAgent: String) {
        ensureInit()
        DesktopVerifyStore.saveSession(url, cookieHeader, userAgent)
        Lk21Client.updateVerifiedSession(url, cookieHeader, userAgent.ifBlank { null })
        Lk21Client.clearCache()
    }
}
