package com.nontonin.app

import java.net.HttpURLConnection
import java.net.URI

/**
 * Thin platform adapter so `:core` runs 100% identically on Android Mobile, Android TV, and Desktop JVM.
 * Android injects `Log`, `CookieManager`, and `DohNetwork`; Desktop injects `DesktopVerifyStore`.
 */
object NontoninPlatform {
    @Volatile var logger: (level: String, tag: String, msg: String) -> Unit = { level, tag, msg ->
        if (level == "W" || level == "E") System.err.println("[$level/$tag] $msg")
    }
    @Volatile var cookieProvider: (url: String) -> String = { "" }
    @Volatile var connectionOpener: (url: String) -> HttpURLConnection = { rawUrl ->
        URI(rawUrl).toURL().openConnection() as HttpURLConnection
    }
    @Volatile var onClearNetworkCache: () -> Unit = {}
    @Volatile var onInvalidateHost: (host: String) -> Unit = {}

    fun logD(tag: String, msg: String) = logger("D", tag, msg)
    fun logW(tag: String, msg: String) = logger("W", tag, msg)
}
