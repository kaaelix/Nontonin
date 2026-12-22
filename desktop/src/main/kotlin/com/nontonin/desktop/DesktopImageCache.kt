package com.nontonin.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image as SkiaImage

object DesktopImageCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    fun clear() {
        cache.clear()
    }

    suspend fun load(url: String): ImageBitmap? {
        val clean = url.trim()
        if (clean.isBlank()) return null
        cache[clean]?.let { return it }
        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(clean).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6_000
                    readTimeout = 9_000
                    setRequestProperty("User-Agent", "Mozilla/5.0 NontoninDesktop/1.0")
                }
                if (conn.responseCode !in 200..299) return@withContext null
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.isEmpty()) return@withContext null
                val bmp = SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
                if (cache.size > 240) cache.clear()
                cache[clean] = bmp
                bmp
            } catch (_: Throwable) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }
}

@Composable
fun rememberRemoteImage(url: String): ImageBitmap? {
    var bmp by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        bmp = DesktopImageCache.load(url)
    }
    return bmp
}
