package com.nontonin.app

import android.content.Context
import android.net.http.HttpResponseCache
import android.util.Log
import android.webkit.CookieManager
import java.io.File

/**
 * Tracks whether a WebView has actually been instantiated in this process.
 * Calling CookieManager.getInstance() before any WebView exists loads the full
 * Chromium engine (~100-150 MB RAM on 32-bit Android TV) during MainActivity startup!
 */
object AndroidWebCookies {
    @Volatile var active: Boolean = false
}

/**
 * Android adapter connecting `:core` (`Lk21Client`, `AnimasuClient`, `SnapAnyTrailerClient`)
 * to Android `Log`, `WebView` `CookieManager`, and `DohNetwork`.
 */
fun Lk21Client.init(context: Context) {
    NontoninPlatform.logger = { level, tag, msg ->
        when (level) {
            "W" -> Log.w(tag, msg)
            "E" -> Log.e(tag, msg)
            else -> Log.d(tag, msg)
        }
    }
    NontoninPlatform.cookieProvider = { rawUrl ->
        if (!AndroidWebCookies.active) ""
        else try { CookieManager.getInstance().getCookie(rawUrl).orEmpty() } catch (_: Throwable) { "" }
    }
    CronetNetwork.init(context)
    try {
        if (HttpResponseCache.getInstalled() == null) {
            val cacheDir = File(context.applicationContext.cacheDir, "http_api_cache")
            HttpResponseCache.install(cacheDir, 16L * 1024L * 1024L)
        }
    } catch (_: Throwable) {}
    NontoninPlatform.connectionOpener = { rawUrl ->
        if (rawUrl.contains("streamtape.", ignoreCase = true)) {
            CronetNetwork.openConnection(rawUrl) ?: DohNetwork.openConnection(rawUrl)
        } else {
            DohNetwork.openConnection(rawUrl)
        }
    }
    NontoninPlatform.onClearNetworkCache = { DohNetwork.clearCache() }
    NontoninPlatform.onInvalidateHost = { host -> DohNetwork.invalidate(host) }
    // Route read-only API calls through Gcore CDN (api-cdn.sera.ai.id) so cache HITs use 0 Worker quota.
    // Nobar WebSocket/create/join stays direct on nontonin.sera.ai.id.
    AniListClient.proxyBaseUrl = "https://api-cdn.sera.ai.id"
    IdMoviesClient.proxyBaseUrl = "https://api-cdn.sera.ai.id"
    AnimasuClient.aliasResolver = { q ->
        val res = AniListClient.fetchResult(q)
        if (res != null) {
            listOf(res.romajiTitle, res.englishTitle).filter { it.isNotBlank() }.distinct()
        } else emptyList()
    }

    configure(
        nextMode = AppSettings.apiMode(context),
        nextBase = AppSettings.lk21BaseUrl(context),
        nextSeries = AppSettings.seriesBaseUrl(context),
        nextApi = AppSettings.customApiBaseUrl(context),
        nextToken = AppSettings.apiBridgeToken(context)
    )
}
