package com.nontonin.app

import android.content.Context
import android.util.Log
import android.webkit.CookieManager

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
    NontoninPlatform.connectionOpener = { rawUrl ->
        if (rawUrl.contains("streamtape.", ignoreCase = true)) {
            CronetNetwork.openConnection(rawUrl) ?: DohNetwork.openConnection(rawUrl)
        } else {
            DohNetwork.openConnection(rawUrl)
        }
    }
    NontoninPlatform.onClearNetworkCache = { DohNetwork.clearCache() }
    NontoninPlatform.onInvalidateHost = { host -> DohNetwork.invalidate(host) }
    AniListClient.proxyBaseUrl = AppSettings.DEFAULT_TMDB_PROXY_BASE.removeSuffix("/3").trimEnd('/')
    IdMoviesClient.proxyBaseUrl = AppSettings.DEFAULT_TMDB_PROXY_BASE.removeSuffix("/3").trimEnd('/')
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
