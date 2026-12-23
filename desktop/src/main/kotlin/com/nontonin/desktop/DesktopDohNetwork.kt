package com.nontonin.desktop

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Pure-JVM DNS-over-HTTPS (AdGuard dns.adguard.com -> dns.adguard-dns.com -> Google 8.8.8.8) + loopback
 * HTTP/CONNECT proxy for Nontonin Desktop, matching Android `DohNetwork.kt` so catalog and
 * mirror requests don't depend on ISP DNS filtering (e.g. internetbaik).
 */
object DesktopDohNetwork {
    private data class DnsEntry(val ips: List<InetAddress>, val expiresAt: Long)

    private val ENDPOINTS = listOf(
        "https://dns.adguard.com/resolve?name=%s&type=A",
        "https://dns.adguard-dns.com/resolve?name=%s&type=A",
        "https://8.8.8.8/resolve?name=%s&type=A"
    )
    private val IPV4_RE = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")
    private val dnsCache = ConcurrentHashMap<String, DnsEntry>()
    private val proxyLock = Any()
    private val ioPool = ThreadPoolExecutor(
        0, 48, 15L, TimeUnit.SECONDS, SynchronousQueue(),
        ThreadFactory { r -> Thread(r, "nontonin-desktop-doh").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    private val relayPool = ThreadPoolExecutor(
        0, 48, 15L, TimeUnit.SECONDS, SynchronousQueue(),
        ThreadFactory { r -> Thread(r, "nontonin-desktop-doh-up").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy()
    )
    private val prefetchPool = ThreadPoolExecutor(
        0, 2, 15L, TimeUnit.SECONDS, LinkedBlockingQueue(64),
        ThreadFactory { r -> Thread(r, "nontonin-desktop-doh-pre").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy()
    )

    @Volatile private var proxyPort: Int = 0
    @Volatile private var serverSocket: ServerSocket? = null

    fun clearCache() {
        dnsCache.clear()
    }

    fun invalidate(host: String?) {
        val h = host?.trim()?.lowercase() ?: return
        if (h.isNotEmpty()) dnsCache.remove(h)
    }

    fun prefetchHosts(hosts: Iterable<String>) {
        for (raw in hosts) {
            val h = raw.trim().lowercase()
            if (h.isBlank() || isLiteralOrLocal(h)) continue
            prefetchPool.execute {
                try { resolve(h) } catch (_: Throwable) {}
            }
        }
    }

    fun openConnection(rawUrl: String): HttpURLConnection {
        val url = URI(rawUrl).toURL()
        val host = url.host?.trim()?.lowercase().orEmpty()
        if (!isLiteralOrLocal(host)) {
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
        for (tpl in ENDPOINTS) {
            val res = queryDohJson(tpl, clean)
            if (res != null && res.first.isNotEmpty()) {
                val ttlMs = res.second.coerceIn(60L, 600L) * 1000L
                if (dnsCache.size > 512) {
                    dnsCache.entries.removeIf { it.value.expiresAt < now }
                }
                dnsCache[clean] = DnsEntry(res.first, now + ttlMs)
                return res.first
            }
        }
        return try {
            val all = InetAddress.getAllByName(clean).sortedBy { if (it is Inet4Address) 0 else 1 }
            if (all.isNotEmpty()) dnsCache[clean] = DnsEntry(all, now + 60_000L)
            all
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun queryDohJson(template: String, host: String): Pair<List<InetAddress>, Long>? {
        var conn: HttpURLConnection? = null
        return try {
            val enc = URLEncoder.encode(host, "UTF-8")
            val url = URI(String.format(template, enc)).toURL()
            conn = (url.openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                connectTimeout = 3_500
                readTimeout = 3_500
                requestMethod = "GET"
                setRequestProperty("Accept", "application/dns-json")
                setRequestProperty("User-Agent", "Nontonin/1.0")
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
                if (ans.optInt("type", 0) != 1) continue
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
                Thread({ acceptLoop(ss) }, "nontonin-desktop-doh-accept").apply {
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

    private fun handleClient(client: Socket) {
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
                val url = try { URI(target).toURL() } catch (_: Throwable) { return }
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
                    copyStream(remote.getInputStream(), output)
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
        for (ip in ips) {
            val s = Socket()
            try {
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(ip, port), 5_000)
                return s
            } catch (_: Throwable) {
                try { s.close() } catch (_: Throwable) {}
            }
        }
        return null
    }

    private fun relayBidirectional(client: Socket, cIn: InputStream, cOut: OutputStream, remote: Socket) {
        val rIn = remote.getInputStream()
        val rOut = remote.getOutputStream()
        val t = try {
            relayPool.submit {
                try {
                    copyStream(cIn, rOut)
                    try { remote.shutdownOutput() } catch (_: Throwable) {}
                } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            return
        }
        try {
            copyStream(rIn, cOut)
        } catch (_: Throwable) {
        } finally {
            try { remote.close() } catch (_: Throwable) {}
            try { client.close() } catch (_: Throwable) {}
            try { t.cancel(true) } catch (_: Throwable) {}
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            output.write(buf, 0, n)
            output.flush()
        }
    }

    private fun readAsciiLine(input: InputStream): String? {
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
}
