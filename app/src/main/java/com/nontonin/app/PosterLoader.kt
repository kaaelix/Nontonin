package com.nontonin.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object PosterLoader {
    private const val MAX_DISK_BYTES = 40L * 1024L * 1024L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pool = ThreadPoolExecutor(6, 6, 30L, TimeUnit.SECONDS, LinkedBlockingQueue()).apply {
        allowCoreThreadTimeOut(true)
    }
    private val inFlight = ConcurrentHashMap<String, MutableList<WeakReference<ImageView>>>()

    private val memCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 8L).toInt().coerceAtLeast(8 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    @Volatile
    private var cacheDir: File? = null

    fun init(context: Context) {
        if (cacheDir == null) {
            val dir = File(context.applicationContext.cacheDir, "posters").apply { mkdirs() }
            cacheDir = dir
            pool.execute { trimDiskCache(dir) }
        }
    }

    fun cacheSizeBytes(context: Context): Long {
        val dir = cacheDir ?: File(context.applicationContext.cacheDir, "posters")
        if (!dir.exists()) return 0L
        return (dir.listFiles() ?: return 0L).sumOf { it.length() }
    }

    fun clearCache(context: Context) {
        memCache.evictAll()
        val dir = cacheDir ?: File(context.applicationContext.cacheDir, "posters")
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    fun load(url: String?, target: ImageView) {
        loadSized(url, target, 280, 420)
    }

    fun loadBackdrop(url: String?, target: ImageView) {
        loadSized(url, target, 1280, 720, "bd")
    }

    fun loadWide(url: String?, target: ImageView) {
        loadSized(url, target, 640, 360, "wd")
    }

    fun hasCachedLogo(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return memCache.get("lg:$url") != null
    }

    fun preloadLogo(url: String?) {
        if (url.isNullOrBlank()) return
        val cacheKey = "lg:$url"
        if (memCache.get(cacheKey) != null) return
        val bmp = fetchOrReadDisk(url, 500, 220)
        if (bmp != null) memCache.put(cacheKey, bmp)
    }

    fun loadLogo(url: String?, target: ImageView, onLoaded: ((Boolean) -> Unit)? = null) {
        val cacheKey = "lg:${url ?: ""}"
        target.tag = cacheKey
        if (url.isNullOrBlank()) {
            target.setImageDrawable(null)
            onLoaded?.invoke(false)
            return
        }
        memCache.get(cacheKey)?.let {
            target.setImageBitmap(it)
            onLoaded?.invoke(true)
            return
        }
        target.setImageDrawable(null)
        pool.execute {
            val bmp = fetchOrReadDisk(url, 500, 220)
            if (bmp == null) {
                mainHandler.post { onLoaded?.invoke(false) }
                return@execute
            }
            memCache.put(cacheKey, bmp)
            mainHandler.post {
                if (target.tag == cacheKey) {
                    target.setImageBitmap(bmp)
                    onLoaded?.invoke(true)
                }
            }
        }
    }

    fun loadBackdropCrossfade(
        url: String?,
        prevTarget: ImageView?,
        target: ImageView,
        targetAlpha: Float = 0.90f,
        onApplied: (() -> Unit)? = null
    ) {
        val cacheKey = "bd:${url ?: ""}"
        target.tag = cacheKey
        if (url.isNullOrBlank()) return
        val currentDraw = target.drawable
        if (prevTarget != null && currentDraw != null) {
            prevTarget.setImageDrawable(currentDraw)
            prevTarget.alpha = target.alpha
            prevTarget.visibility = android.view.View.VISIBLE
        }
        memCache.get(cacheKey)?.let { bmp ->
            target.animate().cancel()
            target.setImageBitmap(bmp)
            onApplied?.invoke()
            if (prevTarget != null && currentDraw != null) {
                target.alpha = 0f
                target.animate().alpha(targetAlpha).setDuration(280L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .withEndAction {
                        if (target.tag == cacheKey) {
                            prevTarget.visibility = android.view.View.GONE
                            prevTarget.setImageDrawable(null)
                        }
                    }.start()
            } else {
                target.alpha = targetAlpha
            }
            return
        }
        pool.execute {
            val bmp = fetchOrReadDisk(url, 1280, 720) ?: return@execute
            memCache.put(cacheKey, bmp)
            mainHandler.post {
                if (target.tag != cacheKey) return@post
                target.animate().cancel()
                target.setImageBitmap(bmp)
                onApplied?.invoke()
                if (prevTarget != null && prevTarget.drawable != null) {
                    target.alpha = 0f
                    target.animate().alpha(targetAlpha).setDuration(300L)
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                        .withEndAction {
                            if (target.tag == cacheKey) {
                                prevTarget.visibility = android.view.View.GONE
                                prevTarget.setImageDrawable(null)
                            }
                        }.start()
                } else {
                    target.alpha = targetAlpha
                }
            }
        }
    }

    fun preloadBackdrop(url: String?) {
        if (url.isNullOrBlank()) return
        val cacheKey = "bd:$url"
        if (memCache.get(cacheKey) != null) return
        val bmp = fetchOrReadDisk(url, 1280, 720)
        if (bmp != null) {
            memCache.put(cacheKey, bmp)
        }
    }

    private fun loadSized(url: String?, target: ImageView, reqW: Int, reqH: Int, prefix: String = "") {
        val cacheKey = if (prefix.isNotEmpty()) "$prefix:$url" else (url ?: "")
        target.tag = cacheKey
        if (url.isNullOrBlank()) {
            target.setImageDrawable(null)
            return
        }

        memCache.get(cacheKey)?.let {
            target.setImageBitmap(it)
            return
        }
        if (reqW <= 400) target.setImageDrawable(null)

        val shouldStart: Boolean
        synchronized(inFlight) {
            val waiters = inFlight[cacheKey]
            if (waiters != null) {
                waiters.add(WeakReference(target))
                shouldStart = false
            } else {
                inFlight[cacheKey] = mutableListOf(WeakReference(target))
                shouldStart = true
            }
        }
        if (!shouldStart) return

        pool.execute {
            val bmp = fetchOrReadDisk(url, reqW, reqH)
            val targets = synchronized(inFlight) {
                inFlight.remove(cacheKey) ?: emptyList()
            }
            if (bmp == null) return@execute
            memCache.put(cacheKey, bmp)
            mainHandler.post {
                for (ref in targets) {
                    val iv = ref.get() ?: continue
                    if (iv.tag == cacheKey) {
                        iv.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    private fun trimDiskCache(dir: File) {
        try {
            val files = dir.listFiles() ?: return
            var total = files.sumOf { it.length() }
            if (total <= MAX_DISK_BYTES) return
            files.sortBy { it.lastModified() }
            for (f in files) {
                if (total <= MAX_DISK_BYTES * 3 / 4) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        } catch (_: Exception) {}
    }

    private fun fetchOrReadDisk(url: String, reqW: Int = 280, reqH: Int = 420): Bitmap? {
        val dir = cacheDir
        val file = if (dir != null) File(dir, sha1(url) + ".jpg") else null
        if (file != null && file.exists() && file.length() > 0L) {
            decodeSampled(file.readBytes(), reqW, reqH)?.let { return it }
        }

        for (attempt in 0..1) {
            var conn: HttpURLConnection? = null
            try {
                conn = DohNetwork.openConnection(url).apply {
                    connectTimeout = 8_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                    val ref = if (url.contains("animasu", ignoreCase = true)) {
                        "${AnimasuClient.BASE_URL}/"
                    } else {
                        "${Lk21Client.BASE_URL}/"
                    }
                    setRequestProperty("Referer", ref)
                }
                if (conn.responseCode !in 200..299) return null
                val bytes = conn.inputStream.use { it.readBytes() }
                if (file != null && bytes.isNotEmpty()) {
                    try {
                        FileOutputStream(file).use { it.write(bytes) }
                    } catch (_: Exception) {}
                }
                return decodeSampled(bytes, reqW, reqH)
            } catch (_: Exception) {
                try { DohNetwork.invalidate(URL(url).host) } catch (_: Throwable) {}
                if (attempt == 1) return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun decodeSampled(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        var sample = 1
        val h = opts.outHeight
        val w = opts.outWidth
        if (h > reqH || w > reqW) {
            val halfH = h / 2
            val halfW = w / 2
            while ((halfH / sample) >= reqH && (halfW / sample) >= reqW) {
                sample *= 2
            }
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
    }

    private fun sha1(s: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
