package com.nontonin.app

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * Zero-dependency DNS-over-HTTPS (DoH) resolver + loopback HTTP/CONNECT proxy.
 * Bypasses ISP DNS blocking/poisoning for both HttpURLConnection (API/posters)
 * and WebView embed/video requests while preserving full TLS SNI & cert checks.
 */
object DohNetwork {
    const val PROVIDER_ADGUARD = "adguard"
    const val PROVIDER_GOOGLE = "google"
    const val PROVIDER_OFF = "off"

    private data class DnsEntry(val ips: List<InetAddress>, val expiresAt: Long)

    @Volatile private var provider: String = PROVIDER_ADGUARD
    @Volatile private var webProxyEnabled: Boolean = true
    @Volatile private var adguardCooldownUntil: Long = 0L
    @Volatile private var proxyPort: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null

    private val dnsCache = ConcurrentHashMap<String, DnsEntry>()
    private val proxyLock = Any()
    // SynchronousQueue avoids ThreadPoolExecutor queueing CONNECT sockets behind corePoolSize keep-alives!
    private val ioPool = ThreadPoolExecutor(
        0, 48, 15L, TimeUnit.SECONDS, SynchronousQueue(),
        ThreadFactory { r -> Thread(r, "mirunema-doh").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    private val relayPool = ThreadPoolExecutor(
        0, 48, 15L, TimeUnit.SECONDS, SynchronousQueue(),
        ThreadFactory { r -> Thread(r, "mirunema-doh-up").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    private val prefetchPool = ThreadPoolExecutor(
        0, 2, 15L, TimeUnit.SECONDS, LinkedBlockingQueue(64),
        ThreadFactory { r -> Thread(r, "mirunema-doh-pre").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy()
    )

    private val IPV4_RE = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

    fun init(context: Context) {
        configure(
            AppSettings.dohProvider(context),
            AppSettings.dohProxyWebStreams(context)
        )
    }

    fun configure(providerMode: String, proxyWeb: Boolean) {
        val normalized = when (providerMode.lowercase()) {
            PROVIDER_GOOGLE -> PROVIDER_GOOGLE
            PROVIDER_OFF -> PROVIDER_OFF
            else -> PROVIDER_ADGUARD
        }
        val changed = (provider != normalized)
        provider = normalized
        webProxyEnabled = proxyWeb
        if (changed) {
            dnsCache.clear()
        }
        if (provider != PROVIDER_OFF) {
            ensureProxyStarted()
        }
    }

    fun isEnabled(): Boolean = provider != PROVIDER_OFF

    fun isWebProxyEnabled(): Boolean = provider != PROVIDER_OFF && webProxyEnabled

    fun invalidate(host: String?) {
        val h = host?.trim()?.lowercase() ?: return
        if (h.isNotEmpty()) dnsCache.remove(h)
    }

    fun clearCache() {
        dnsCache.clear()
    }

    fun prefetchHosts(hosts: Iterable<String>) {
        if (!isEnabled()) return
        for (raw in hosts) {
            val h = raw.trim().lowercase()
            if (h.isBlank() || isLiteralOrLocal(h)) continue
            prefetchPool.execute {
                try { resolve(h) } catch (_: Throwable) {}
            }
        }
    }

    fun prefetchUrls(urls: Iterable<String>) {
        if (!isEnabled()) return
        val hosts = LinkedHashSet<String>()
        for (u in urls) {
            try {
                val h = URL(u).host?.trim()?.lowercase()
                if (!h.isNullOrBlank()) hosts.add(h)
            } catch (_: Throwable) {}
        }
        prefetchHosts(hosts)
    }

    fun openConnection(rawUrl: String): HttpURLConnection {
        val url = URL(rawUrl)
        val host = url.host?.trim()?.lowercase() ?: ""
        if (isEnabled() && !isLiteralOrLocal(host)) {
            val port = ensureProxyStarted()
            if (port > 0) {
                val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port))
                return url.openConnection(proxy) as HttpURLConnection
            }
        }
        return url.openConnection() as HttpURLConnection
    }

    fun resolve(host: String): List<InetAddress> {
        val clean = host.trim().lowercase().trimEnd('.')
        if (clean.isEmpty()) return emptyList()
        if (isLiteralOrLocal(clean)) {
            return try { InetAddress.getAllByName(clean).toList() } catch (_: Throwable) { emptyList() }
        }

        val now = System.currentTimeMillis()
        dnsCache[clean]?.let { entry ->
            if (now < entry.expiresAt && entry.ips.isNotEmpty()) return entry.ips
        }

        val endpoints = when (provider) {
            PROVIDER_ADGUARD -> {
                val googleFb = listOf(
                    "https://8.8.8.8/resolve?name=%s&type=A",
                    "https://dns.google/resolve?name=%s&type=A"
                )
                // If ISP resets/blocks AdGuard DoH, skip straight to Google DoH for 60s instead of stalling 2x3.5s per host!
                if (now < adguardCooldownUntil) {
                    googleFb
                } else {
                    listOf(
                        "https://dns.adguard.com/resolve?name=%s&type=A",
                        "https://dns.adguard-dns.com/resolve?name=%s&type=A"
                    ) + googleFb
                }
            }
            PROVIDER_GOOGLE -> listOf(
                "https://8.8.8.8/resolve?name=%s&type=A",
                "https://dns.google/resolve?name=%s&type=A",
                "https://8.8.4.4/resolve?name=%s&type=A"
            )
            else -> emptyList()
        }

        for (tpl in endpoints) {
            val res = queryDohJson(tpl, clean)
            if (res != null && res.first.isNotEmpty()) {
                val ttlMs = res.second.coerceIn(60L, 600L) * 1000L
                if (dnsCache.size > 512) {
                    dnsCache.entries.removeIf { it.value.expiresAt < now }
                }
                dnsCache[clean] = DnsEntry(res.first, now + ttlMs)
                return res.first
            } else if (provider == PROVIDER_ADGUARD && tpl.contains("adguard-dns.com")) {
                adguardCooldownUntil = System.currentTimeMillis() + 60_000L
            }
        }

        // System DNS fallback if DoH is unreachable
        return try {
            val all = InetAddress.getAllByName(clean).toList()
            val sorted = all.sortedBy { if (it is Inet4Address) 0 else 1 }
            if (sorted.isNotEmpty()) {
                dnsCache[clean] = DnsEntry(sorted, now + 60_000L)
            }
            sorted
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun queryDohJson(template: String, host: String): Pair<List<InetAddress>, Long>? {
        var conn: HttpURLConnection? = null
        return try {
            val enc = URLEncoder.encode(host, "UTF-8")
            val url = URL(String.format(template, enc))
            conn = (url.openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                connectTimeout = 3_500
                readTimeout = 3_500
                requestMethod = "GET"
                setRequestProperty("Accept", "application/dns-json")
                setRequestProperty("User-Agent", "Mirunema/2.0")
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            if (json.optInt("Status", -1) != 0) return null
            val answers = json.optJSONArray("Answer") ?: return null
            val ips = ArrayList<InetAddress>(answers.length())
            var minTtl = 300L
            for (i in 0 until answers.length()) {
                val ans = answers.optJSONObject(i) ?: continue
                if (ans.optInt("type", 0) != 1) continue // A record (IPv4)
                val data = ans.optString("data").trim()
                if (!IPV4_RE.matches(data)) continue
                try {
                    ips.add(InetAddress.getByName(data))
                    val t = ans.optLong("TTL", 300L)
                    if (t in 30L until minTtl) minTtl = t
                } catch (_: Throwable) {}
            }
            if (ips.isEmpty()) null else (ips to minTtl)
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun isLiteralOrLocal(host: String): Boolean {
        return host == "localhost" ||
            host == "127.0.0.1" ||
            host == "::1" ||
            IPV4_RE.matches(host) ||
            host.contains(':')
    }

    private fun ensureProxyStarted(): Int {
        val current = proxyPort
        if (current > 0 && serverSocket?.isClosed == false) return current
        synchronized(proxyLock) {
            if (proxyPort > 0 && serverSocket?.isClosed == false) return proxyPort
            return try {
                val ss = ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"))
                serverSocket = ss
                proxyPort = ss.localPort
                Thread({ acceptLoop(ss) }, "mirunema-doh-accept").apply {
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
                    ioPool.execute { handleProxyClient(client) }
                } catch (_: Throwable) {
                    try {
                        client.getOutputStream().write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        client.getOutputStream().flush()
                    } catch (_: Throwable) {}
                    try { client.close() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {
                if (ss.isClosed) break
            }
        }
    }

    private fun handleProxyClient(client: Socket) {
        try {
            client.tcpNoDelay = true
            client.soTimeout = 25_000
            val input = BufferedInputStream(client.getInputStream(), 16 * 1024)
            val output = client.getOutputStream()

            val reqLine = readAsciiLine(input) ?: return
            val parts = reqLine.split(' ')
            if (parts.size < 3) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val version = parts[2]

            val headers = ArrayList<String>(12)
            while (true) {
                val line = readAsciiLine(input) ?: break
                if (line.isEmpty()) break
                headers.add(line)
            }

            if (method == "CONNECT") {
                val colon = target.lastIndexOf(':')
                val host = if (colon > 0) target.substring(0, colon) else target
                val port = if (colon > 0) target.substring(colon + 1).toIntOrNull() ?: 443 else 443
                val remote = connectResolved(host, port)
                if (remote == null) {
                    output.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }
                try {
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    output.flush()
                    client.soTimeout = 30_000
                    remote.soTimeout = 30_000
                    relayBidirectional(client, input, output, remote)
                } finally {
                    try { remote.close() } catch (_: Throwable) {}
                }
            } else {
                // Plain HTTP proxy request
                val url = try { URL(target) } catch (_: Throwable) { return }
                val host = url.host ?: return
                val port = if (url.port > 0) url.port else 80
                val path = (url.file ?: "/").ifEmpty { "/" }
                val remote = connectResolved(host, port)
                if (remote == null) {
                    output.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    output.flush()
                    return
                }
                try {
                    val rOut = remote.getOutputStream()
                    val sb = StringBuilder(256)
                    sb.append(method).append(' ').append(path).append(' ').append(version).append("\r\n")
                    for (h in headers) {
                        if (h.startsWith("Proxy-Connection:", ignoreCase = true)) continue
                        sb.append(h).append("\r\n")
                    }
                    sb.append("Connection: close\r\n\r\n")
                    rOut.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                    rOut.flush()
                    client.soTimeout = 30_000
                    remote.soTimeout = 30_000
                    relayBidirectional(client, input, output, remote)
                } finally {
                    try { remote.close() } catch (_: Throwable) {}
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    private fun connectResolved(host: String, port: Int): Socket? {
        val ips = resolve(host)
        if (ips.isEmpty()) return null
        for (ip in ips) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                try {
                    s.receiveBufferSize = 256 * 1024
                    s.sendBufferSize = 128 * 1024
                } catch (_: Throwable) {}
                s.connect(InetSocketAddress(ip, port), 5_500)
                return s
            } catch (_: Throwable) {
                try { s.close() } catch (_: Throwable) {}
            }
        }
        invalidate(host)
        return null
    }

    private fun relayBidirectional(client: Socket, clientIn: InputStream, clientOut: OutputStream, remote: Socket) {
        val remoteIn = remote.getInputStream()
        val remoteOut = remote.getOutputStream()
        val t = try {
            relayPool.submit {
                copyStream(clientIn, remoteOut)
                try { remote.shutdownOutput() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            return
        }
        try {
            copyStream(remoteIn, clientOut)
        } finally {
            // Closing both sockets immediately unblocks the sibling blocking read() thread.
            try { remote.close() } catch (_: Throwable) {}
            try { client.close() } catch (_: Throwable) {}
            try { t.cancel(true) } catch (_: Throwable) {}
        }
    }

    private fun copyStream(src: InputStream, dst: OutputStream) {
        val buf = ByteArray(32 * 1024)
        try {
            while (true) {
                val n = src.read(buf)
                if (n <= 0) break
                dst.write(buf, 0, n)
                dst.flush()
            }
        } catch (_: Throwable) {}
    }

    private fun readAsciiLine(input: InputStream): String? {
        val sb = StringBuilder(64)
        var gotAny = false
        while (true) {
            val b = input.read()
            if (b == -1) return if (gotAny) sb.toString() else null
            gotAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
        return sb.toString()
    }

    /**
     * Streams a WebView GET request through DoH + loopback proxy (preserving Range, CORS, Cookies).
     * Returns null on error so WebView can fall back gracefully.
     */
    fun proxyWebRequest(request: WebResourceRequest, defaultUa: String): WebResourceResponse? {
        val rawUrl = request.url?.toString() ?: return null
        if (!rawUrl.startsWith("http://") && !rawUrl.startsWith("https://")) return null
        if (!request.method.equals("GET", ignoreCase = true)) return null

        val reqHeaders = request.requestHeaders ?: emptyMap()
        val hasRange = reqHeaders.keys.any { it.equals("Range", ignoreCase = true) }

        var current = rawUrl
        repeat(5) {
            var conn: HttpURLConnection? = null
            try {
                conn = openConnection(current).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", defaultUa)
                    if (hasRange) {
                        setRequestProperty("Accept-Encoding", "identity")
                    }
                    reqHeaders.forEach { (k, v) ->
                        val lk = k.lowercase()
                        if (lk != "host" &&
                            lk != "connection" &&
                            lk != "proxy-connection" &&
                            lk != "content-length" &&
                            lk != "transfer-encoding" &&
                            lk != "cookie" &&
                            !(hasRange && lk == "accept-encoding")
                        ) {
                            setRequestProperty(k, v)
                        }
                    }
                    val cookies = CookieManager.getInstance().getCookie(current)
                        ?: reqHeaders.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
                    if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
                }

                val code = conn.responseCode
                val cm = CookieManager.getInstance()
                conn.headerFields?.forEach { (k, vals) ->
                    if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
                        vals?.forEach { c -> if (!c.isNullOrBlank()) cm.setCookie(current, c) }
                    }
                }

                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (loc.isNullOrBlank()) return null
                    current = Lk21Client.resolveUrl(current, loc)
                    return@repeat
                }

                if (code < 200 || code >= 600) {
                    conn.disconnect()
                    return null
                }

                val rawCt = conn.contentType ?: "application/octet-stream"
                val ctParts = rawCt.split(';')
                val mime = ctParts[0].trim().ifEmpty { "application/octet-stream" }
                val charset = ctParts.drop(1)
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("charset=", ignoreCase = true) }
                    ?.substringAfter('=')
                    ?.trim()
                    ?.trim('"')

                val isGzip = "gzip".equals(conn.contentEncoding, ignoreCase = true)
                val respHeaders = LinkedHashMap<String, String>()
                conn.headerFields?.forEach { (k, vals) ->
                    if (k == null || vals.isNullOrEmpty()) return@forEach
                    val lk = k.lowercase()
                    if (lk == "transfer-encoding" ||
                        lk == "connection" ||
                        lk == "keep-alive" ||
                        lk == "set-cookie" ||
                        (isGzip && (lk == "content-encoding" || lk == "content-length"))
                    ) return@forEach
                    respHeaders[k] = vals.joinToString(", ")
                }

                val reason = conn.responseMessage?.takeIf { it.isNotBlank() } ?: defaultReason(code)
                if (code == 204 || code == 304) {
                    conn.disconnect()
                    return WebResourceResponse(mime, charset, code, reason, respHeaders, ByteArrayInputStream(ByteArray(0)))
                }

                val baseStream = if (code >= 400) (conn.errorStream ?: ByteArrayInputStream(ByteArray(0))) else conn.inputStream
                val decoded = if (isGzip) GZIPInputStream(baseStream) else baseStream
                val closingStream = ClosingInputStream(decoded, conn)
                return WebResourceResponse(mime, charset, code, reason, respHeaders, closingStream)
            } catch (_: Throwable) {
                try { conn?.disconnect() } catch (_: Throwable) {}
                return null
            }
        }
        return null
    }

    private fun defaultReason(code: Int): String = when (code) {
        200 -> "OK"
        204 -> "No Content"
        206 -> "Partial Content"
        304 -> "Not Modified"
        400 -> "Bad Request"
        403 -> "Forbidden"
        404 -> "Not Found"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        else -> "OK"
    }

    private class ClosingInputStream(
        input: InputStream,
        private val conn: HttpURLConnection
    ) : FilterInputStream(input) {
        override fun close() {
            try { super.close() } finally {
                try { conn.disconnect() } catch (_: Throwable) {}
            }
        }
    }
}
