package com.nontonin.app

import android.content.Context
import android.util.Log
import android.webkit.CookieManager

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
        try { CookieManager.getInstance().getCookie(rawUrl).orEmpty() } catch (_: Throwable) { "" }
    }
    NontoninPlatform.connectionOpener = { rawUrl -> DohNetwork.openConnection(rawUrl) }
    NontoninPlatform.onClearNetworkCache = { DohNetwork.clearCache() }
    NontoninPlatform.onInvalidateHost = { host -> DohNetwork.invalidate(host) }
    AniListClient.proxyBaseUrl = AppSettings.DEFAULT_TMDB_PROXY_BASE.removeSuffix("/3").trimEnd('/')

    configure(
        nextMode = AppSettings.apiMode(context),
        nextBase = AppSettings.lk21BaseUrl(context),
        nextSeries = AppSettings.seriesBaseUrl(context),
        nextApi = AppSettings.customApiBaseUrl(context),
        nextToken = AppSettings.apiBridgeToken(context)
    )
}
