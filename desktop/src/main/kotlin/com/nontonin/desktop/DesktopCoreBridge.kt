package com.nontonin.desktop

import com.nontonin.app.Lk21Client
import com.nontonin.app.NontoninPlatform
import java.net.HttpURLConnection
import java.net.URI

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
            listOf("lk21.de", "drama.mu", "tv.nontondrama.vip", "tv1.nontondrama.vip", "nontonin.sera.ai.id", "v21.animasu.dog")
        )

        Lk21Client.configure(
            nextMode = Lk21Client.API_MODE_DIRECT,
            nextBase = Lk21Client.DEFAULT_LK21_BASE_URL,
            nextSeries = Lk21Client.DEFAULT_SERIES_BASE_URL,
            nextApi = "",
            nextToken = ""
        )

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
