package com.nontonin.app

import android.content.Context
import android.util.Log
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cronet.CronetDataSource
import org.chromium.net.CronetEngine
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Embedded Chromium Cronet network engine (HTTP/2 + HTTP/3 QUIC + Chromium TLS 1.3)
 * for Android Mobile & Android TV (works even without Google Play Services).
 * Follows Android System Private DNS (e.g. dns.adguard.com) directly and falls back
 * gracefully to DohNetwork / DefaultHttpDataSource if initialization fails.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object CronetNetwork {
    private const val TAG = "CronetNetwork"

    @Volatile private var appContext: Context? = null
    @Volatile private var engine: CronetEngine? = null
    @Volatile private var initFailed: Boolean = false
    private val lock = Any()
    private val executor by lazy {
        Executors.newFixedThreadPool(4) { r ->
            Thread(r, "nontonin-cronet").apply { isDaemon = true }
        }
    }

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    fun isAvailable(): Boolean = getEngine() != null

    fun getEngine(): CronetEngine? {
        engine?.let { return it }
        if (initFailed) return null
        val ctx = appContext ?: return null
        synchronized(lock) {
            engine?.let { return it }
            if (initFailed) return null
            return try {
                val storageDir = File(ctx.cacheDir, "cronet_cache").apply { mkdirs() }
                val built = CronetEngine.Builder(ctx)
                    .enableHttp2(true)
                    .enableQuic(true)
                    .enableBrotli(true)
                    .setStoragePath(storageDir.absolutePath)
                    .enableHttpCache(CronetEngine.Builder.HTTP_CACHE_DISK_NO_HTTP, 2L * 1024L * 1024L)
                    .build()
                engine = built
                Log.d(TAG, "Cronet ready (HTTP/2+QUIC+TLS1.3)")
                built
            } catch (t: Throwable) {
                initFailed = true
                Log.w(TAG, "Cronet init failed, fallback to HttpURLConnection: ${t.javaClass.simpleName}: ${t.message}")
                null
            }
        }
    }

    fun openConnection(rawUrl: String): HttpURLConnection? {
        val e = getEngine() ?: return null
        return try {
            e.openConnection(URL(rawUrl)) as? HttpURLConnection
        } catch (t: Throwable) {
            Log.w(TAG, "Cronet openConnection failed for $rawUrl: ${t.message}")
            null
        }
    }

    fun createDataSourceFactory(
        ua: String,
        headers: Map<String, String>
    ): DataSource.Factory {
        val fallback = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)
        val e = getEngine() ?: return fallback
        return try {
            CronetDataSource.Factory(e, executor)
                .setUserAgent(ua)
                .setConnectionTimeoutMs(10_000)
                .setReadTimeoutMs(15_000)
                .setResetTimeoutOnRedirects(true)
                .setDefaultRequestProperties(headers)
                .setFallbackFactory(fallback)
        } catch (t: Throwable) {
            fallback
        }
    }
}
