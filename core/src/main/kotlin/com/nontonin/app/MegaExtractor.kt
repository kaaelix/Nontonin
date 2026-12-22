package com.nontonin.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.nio.ByteBuffer
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-HTTP Mega.nz public file extractor + loopback AES-128-CTR HTTP Range proxy.
 * Plays `mega.nz/embed/<id>#<key>` and `mega.nz/file/<id>#<key>` directly in ExoPlayer / ffmpeg
 * with full seeking support and 0% WebView.
 */
object MegaExtractor {
    private const val TAG = "MegaExtractor"
    private const val MEGA_API = "https://g.api.mega.co.nz/cs?id=0"
    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private val MEGA_EMBED_RE = Regex(
        """^https?://(?:www\.)?mega\.(?:nz|co\.nz)/(?:embed|file)/([A-Za-z0-9_-]{6,16})#([A-Za-z0-9_-]{32,64})""",
        RegexOption.IGNORE_CASE
    )
    private val MEGA_LEGACY_RE = Regex(
        """^https?://(?:www\.)?mega\.(?:nz|co\.nz)/#!([A-Za-z0-9_-]{6,16})!([A-Za-z0-9_-]{32,64})""",
        RegexOption.IGNORE_CASE
    )
    private val MEGA_ROUTE_RE = Regex("""^/mega/([A-Za-z0-9_-]+)\.mp4$""")
    private val RANGE_RE = Regex("""^bytes=(\d*)-(\d*)$""", RegexOption.IGNORE_CASE)

    data class MegaStreamSpec(
        val downloadUrl: String,
        val sizeBytes: Long,
        val aesKey: ByteArray,
        val nonce8: ByteArray,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    data class ResolvedMega(
        val playbackUrl: String,
        val sizeBytes: Long,
        val directDownloadUrl: String
    )

    private val specs = ConcurrentHashMap<String, MegaStreamSpec>()
    private val proxyLock = Any()
    private val ioPool = ThreadPoolExecutor(
        0, 16, 15L, TimeUnit.SECONDS, SynchronousQueue(),
        ThreadFactory { r -> Thread(r, "nontonin-mega-proxy").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    @Volatile private var proxyPort: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null

    fun isMegaUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val s = rawUrl.trim()
        return MEGA_EMBED_RE.containsMatchIn(s) || MEGA_LEGACY_RE.containsMatchIn(s)
    }

    fun parseHandleAndKey(rawUrl: String): Pair<String, String>? {
        val s = rawUrl.trim()
        val m = MEGA_EMBED_RE.find(s) ?: MEGA_LEGACY_RE.find(s) ?: return null
        return m.groupValues[1] to m.groupValues[2]
    }

    fun deriveKeyAndNonce(base64UrlKey: String): Pair<ByteArray, ByteArray>? {
        return try {
            val padLen = (4 - base64UrlKey.length % 4) % 4
            val padded = base64UrlKey + "=".repeat(padLen)
            val raw = Base64.getUrlDecoder().decode(padded)
            if (raw.size < 32) return null
            val key = ByteArray(16)
            for (i in 0 until 16) {
                key[i] = (raw[i].toInt() xor raw[i + 16].toInt()).toByte()
            }
            val nonce8 = raw.copyOfRange(16, 24)
            key to nonce8
        } catch (_: Throwable) {
            null
        }
    }

    fun resolve(rawUrl: String): ResolvedMega? {
        val (handle, keyStr) = parseHandleAndKey(rawUrl) ?: return null
        val (aesKey, nonce8) = deriveKeyAndNonce(keyStr) ?: return null

        var conn: HttpURLConnection? = null
        val apiResp = try {
            val body = JSONArray().put(JSONObject().put("a", "g").put("g", 1).put("p", handle)).toString()
            conn = (URI(MEGA_API).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 7_000
                readTimeout = 8_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", UA)
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) {
                NontoninPlatform.logW(TAG, "Mega API HTTP ${conn.responseCode} for $handle")
                return null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (t: Throwable) {
            NontoninPlatform.logW(TAG, "Mega API error for $handle: ${t.message}")
            return null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }

        val item = try {
            val arr = JSONArray(apiResp)
            arr.optJSONObject(0) ?: return null
        } catch (_: Throwable) {
            NontoninPlatform.logW(TAG, "Mega API unexpected payload for $handle")
            return null
        }
        val gUrl = item.optString("g").trim()
        val size = item.optLong("s", 0L)
        if (!gUrl.startsWith("http") || size <= 0L) return null

        val port = ensureProxyStarted()
        if (port <= 0) return null

        // Evict stale tokens
        val now = System.currentTimeMillis()
        if (specs.size > 24) {
            specs.entries.removeIf { now - it.value.createdAtMs > 60 * 60_000L }
        }
        val token = UUID.randomUUID().toString().replace("-", "").take(16)
        specs[token] = MegaStreamSpec(gUrl, size, aesKey, nonce8, now)
        val localUrl = "http://127.0.0.1:$port/mega/$token.mp4"
        NontoninPlatform.logD(TAG, "Resolved Mega $handle -> ${size / 1_048_576} MB via loopback proxy")
        return ResolvedMega(localUrl, size, gUrl)
    }

    private fun buildCounterIv(nonce8: ByteArray, blockIndex: Long): ByteArray {
        val buf = ByteBuffer.allocate(16)
        buf.put(nonce8, 0, 8)
        buf.putLong(blockIndex)
        return buf.array()
    }

    private fun ensureProxyStarted(): Int {
        val cur = proxyPort
        if (cur > 0 && serverSocket?.isClosed == false) return cur
        synchronized(proxyLock) {
            if (proxyPort > 0 && serverSocket?.isClosed == false) return proxyPort
            return try {
                val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
                serverSocket = ss
                proxyPort = ss.localPort
                Thread({ acceptLoop(ss) }, "nontonin-mega-accept").apply {
                    isDaemon = true
                    start()
                }
                proxyPort
            } catch (_: Throwable) {
                0
            }
        }
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            try {
                val client = ss.accept()
                try {
                    ioPool.execute { handleClient(client) }
                } catch (_: Throwable) {
                    try { client.close() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
                if (ss.isClosed) break
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder(64)
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
        return sb.toString()
    }

    private fun handleClient(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = 30_000
            val input = BufferedInputStream(client.getInputStream(), 8192)
            val output = client.getOutputStream()

            val reqLine = readLine(input) ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val path = parts[1].substringBefore('?')

            var rangeHeader: String? = null
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }

            val m = MEGA_ROUTE_RE.find(path)
            val spec = m?.let { specs[it.groupValues[1]] }
            if (spec == null) {
                output.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }

            val total = spec.sizeBytes
            var start = 0L
            var end = total - 1L
            var isPartial = false
            if (!rangeHeader.isNullOrBlank()) {
                val rm = RANGE_RE.find(rangeHeader)
                if (rm != null) {
                    val sStr = rm.groupValues[1]
                    val eStr = rm.groupValues[2]
                    if (sStr.isNotEmpty() && eStr.isNotEmpty()) {
                        start = sStr.toLong().coerceIn(0L, total - 1L)
                        end = eStr.toLong().coerceIn(start, total - 1L)
                        isPartial = true
                    } else if (sStr.isNotEmpty()) {
                        start = sStr.toLong().coerceIn(0L, total - 1L)
                        end = total - 1L
                        isPartial = true
                    } else if (eStr.isNotEmpty()) {
                        val suffix = eStr.toLong().coerceAtLeast(1L)
                        start = (total - suffix).coerceAtLeast(0L)
                        end = total - 1L
                        isPartial = true
                    }
                }
            }

            val respLen = end - start + 1L
            val headers = buildString {
                if (isPartial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$total\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: video/mp4\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $respLen\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(headers.toByteArray(Charsets.ISO_8859_1))
            output.flush()
            if (method == "HEAD") return

            // Align upstream Range request to 16-byte AES-CTR block boundary
            val blockIndex = start / 16L
            val alignedStart = blockIndex * 16L
            var skipBytes = (start - alignedStart).toInt()

            var upConn: HttpURLConnection? = null
            try {
                upConn = (URI(spec.downloadUrl).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Range", "bytes=$alignedStart-$end")
                }
                if (upConn.responseCode !in 200..299) return
                val cipher = Cipher.getInstance("AES/CTR/NoPadding").apply {
                    init(
                        Cipher.DECRYPT_MODE,
                        SecretKeySpec(spec.aesKey, "AES"),
                        IvParameterSpec(buildCounterIv(spec.nonce8, blockIndex))
                    )
                }
                val inStream = upConn.inputStream
                val buf = ByteArray(64 * 1024)
                var remaining = respLen
                while (remaining > 0L) {
                    val n = inStream.read(buf)
                    if (n <= 0) break
                    val dec = cipher.update(buf, 0, n) ?: continue
                    var off = 0
                    var len = dec.size
                    if (skipBytes > 0) {
                        val drop = minOf(skipBytes, len)
                        off += drop
                        len -= drop
                        skipBytes -= drop
                    }
                    if (len <= 0) continue
                    val toWrite = minOf(len.toLong(), remaining).toInt()
                    output.write(dec, off, toWrite)
                    remaining -= toWrite
                }
                output.flush()
            } finally {
                try { upConn?.disconnect() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }
}
