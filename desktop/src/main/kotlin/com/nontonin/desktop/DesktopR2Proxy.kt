package com.nontonin.desktop

import com.nontonin.app.HydraxExtractor
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Loopback-only (`127.0.0.1`) HTTP Range proxy mirroring Android `HydraxR2DataSource` 1:1
 * so `ffmpeg`, `mpv`, and `VLC` on Desktop can stream multi-part / header-encrypted
 * `hydrax-r2://` MP4 sources directly with full seeking and multi-quality variants.
 */
object DesktopR2Proxy {
    private const val HEADER_CRYPT_LIMIT = 65_536

    private val specsByToken = ConcurrentHashMap<String, HydraxExtractor.R2SourceSpec>()
    private val headerCache = ConcurrentHashMap<String, ByteArray>()
    private val tokenByUri = ConcurrentHashMap<String, String>()

    @Volatile private var server: HttpServer? = null
    @Volatile private var port: Int = 0

    private fun ensureStarted(): Int {
        if (server != null && port > 0) return port
        synchronized(this) {
            if (server != null && port > 0) return port
            val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            srv.executor = ThreadPoolExecutor(
                0, 16, 15L, TimeUnit.SECONDS, SynchronousQueue(),
                ThreadFactory { r -> Thread(r, "desktop-r2-proxy").apply { isDaemon = true } },
                ThreadPoolExecutor.AbortPolicy()
            )
            srv.createContext("/r2/") { exchange -> handle(exchange) }
            srv.start()
            server = srv
            port = srv.address.port
            Runtime.getRuntime().addShutdownHook(Thread {
                try { srv.stop(0) } catch (_: Throwable) {}
            })
            return port
        }
    }

    fun register(originalUri: String, spec: HydraxExtractor.R2SourceSpec): String {
        val p = ensureStarted()
        val existing = tokenByUri[originalUri]
        if (existing != null && specsByToken.containsKey(existing)) {
            specsByToken[existing] = spec
            return "http://127.0.0.1:$p/r2/$existing.mp4"
        }
        val token = UUID.randomUUID().toString().replace("-", "")
        tokenByUri[originalUri] = token
        specsByToken[token] = spec
        return "http://127.0.0.1:$p/r2/$token.mp4"
    }

    private fun handle(ex: HttpExchange) {
        try {
            val path = ex.requestURI.path
            val token = path.removePrefix("/r2/").removeSuffix(".mp4").trim()
            val spec = specsByToken[token]
            if (spec == null) {
                ex.sendResponseHeaders(404, -1)
                return
            }
            val totalSize = spec.totalSize
            if (totalSize <= 0L) {
                ex.sendResponseHeaders(502, -1)
                return
            }
            val method = ex.requestMethod.uppercase()
            val rangeHdr = ex.requestHeaders.getFirst("Range").orEmpty()
            val (start, end, isPartial) = parseRange(rangeHdr, totalSize)
            if (start < 0L || start >= totalSize || end < start) {
                ex.responseHeaders.set("Content-Range", "bytes */$totalSize")
                ex.sendResponseHeaders(416, -1)
                return
            }
            val length = (end - start) + 1L
            ex.responseHeaders.set("Content-Type", "video/mp4")
            ex.responseHeaders.set("Accept-Ranges", "bytes")
            ex.responseHeaders.set("Cache-Control", "no-store")
            if (isPartial) {
                ex.responseHeaders.set("Content-Range", "bytes $start-$end/$totalSize")
                ex.sendResponseHeaders(206, if (method == "HEAD") -1 else length)
            } else {
                ex.sendResponseHeaders(200, if (method == "HEAD") -1 else length)
            }
            if (method == "HEAD") return

            ex.responseBody.use { out ->
                var cur = start
                var remaining = length
                // 1) Serve decrypted first 64 KB header when requested range starts below limit
                if (cur < HEADER_CRYPT_LIMIT.toLong()) {
                    val header = ensureDecryptedHeader(spec)
                    val offsetInHdr = cur.toInt()
                    if (offsetInHdr < header.size) {
                        val n = minOf(remaining, (header.size - offsetInHdr).toLong()).toInt()
                        out.write(header, offsetInHdr, n)
                        cur += n
                        remaining -= n
                    }
                }
                // 2) Stream remaining bytes directly across R2 parts via upstream HTTP Range
                val buf = ByteArray(64 * 1024)
                while (remaining > 0L) {
                    val partSize = spec.partSize
                    val partIdx = if (partSize > 0L) cur / partSize else 0L
                    val partStart = if (partSize > 0L) partIdx * partSize else 0L
                    val partEndExcl = if (partSize > 0L) minOf(totalSize, partStart + partSize) else totalSize
                    val partRem = partEndExcl - cur
                    if (partRem <= 0L) break
                    val chunkLen = minOf(remaining, partRem)
                    val partOffset = cur - partStart
                    val partEndIncl = partOffset + chunkLen - 1L
                    val partUrl = if (partIdx <= 0L) spec.baseUrl else "${spec.baseUrl}$partIdx"
                    val copied = streamRange(partUrl, partOffset, partEndIncl, spec.headers, buf) { b, len ->
                        out.write(b, 0, len)
                    }
                    if (copied <= 0L) break
                    cur += copied
                    remaining -= copied
                }
                out.flush()
            }
        } catch (_: IOException) {
            // Client disconnected/seeked mid-stream
        } catch (_: Throwable) {
            try { ex.sendResponseHeaders(502, -1) } catch (_: Throwable) {}
        } finally {
            try { ex.close() } catch (_: Throwable) {}
        }
    }

    private fun parseRange(hdr: String, totalSize: Long): Triple<Long, Long, Boolean> {
        if (!hdr.startsWith("bytes=", ignoreCase = true)) {
            return Triple(0L, totalSize - 1L, false)
        }
        val spec = hdr.substringAfter("=").substringBefore(",").trim()
        val startStr = spec.substringBefore("-").trim()
        val endStr = spec.substringAfter("-", "").trim()
        return try {
            if (startStr.isEmpty() && endStr.isNotEmpty()) {
                val suffix = endStr.toLong()
                val s = (totalSize - suffix).coerceAtLeast(0L)
                Triple(s, totalSize - 1L, true)
            } else {
                val s = startStr.toLong()
                val e = if (endStr.isNotEmpty()) endStr.toLong().coerceAtMost(totalSize - 1L) else totalSize - 1L
                Triple(s, e, true)
            }
        } catch (_: Throwable) {
            Triple(0L, totalSize - 1L, false)
        }
    }

    private fun ensureDecryptedHeader(spec: HydraxExtractor.R2SourceSpec): ByteArray {
        headerCache[spec.baseUrl]?.let { return it }
        synchronized(headerCache) {
            headerCache[spec.baseUrl]?.let { return it }
            val fetchLen = minOf(HEADER_CRYPT_LIMIT.toLong(), spec.totalSize).toInt()
            val raw = ByteArray(fetchLen)
            var totalRead = 0
            streamRange(spec.baseUrl, 0L, (fetchLen - 1).toLong(), spec.headers, ByteArray(16 * 1024)) { b, n ->
                val copy = minOf(n, fetchLen - totalRead)
                if (copy > 0) {
                    System.arraycopy(b, 0, raw, totalRead, copy)
                    totalRead += copy
                }
            }
            if (totalRead <= 0) throw IOException("Empty Hydrax header")
            val trimmed = if (totalRead == fetchLen) raw else raw.copyOf(totalRead)
            val keySeed = spec.baseUrl.substringAfterLast('/')
            val dec = HydraxExtractor.decryptR2HeaderIfEncrypted(trimmed, keySeed)
            headerCache[spec.baseUrl] = dec
            return dec
        }
    }

    private fun streamRange(
        url: String,
        start: Long,
        endIncl: Long,
        headers: Map<String, String>,
        buf: ByteArray,
        onChunk: (ByteArray, Int) -> Unit
    ): Long {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("Range", "bytes=$start-$endIncl")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code !in 200..299) return 0L
            var total = 0L
            conn.inputStream.use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    onChunk(buf, n)
                    total += n
                }
            }
            total
        } finally {
            conn?.disconnect()
        }
    }
}
