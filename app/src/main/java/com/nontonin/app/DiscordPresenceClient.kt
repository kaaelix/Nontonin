package com.nontonin.app

import android.content.Context
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLSocketFactory

/**
 * Lightweight zero-dependency Discord Gateway v10 Rich Presence client.
 * Supports multiple concurrent accounts broadcasting English `WATCHING` (type = 3) activity.
 */
object DiscordPresenceClient {
    private const val TAG = "DiscordRPC"
    private const val GATEWAY_HOST = "gateway.discord.gg"
    private const val GATEWAY_PORT = 443
    private const val GATEWAY_PATH = "/?v=10&encoding=json"
    private const val KIZZY_IMAGE_API = "https://kizzy-api.cjjdxhdjd.workers.dev/image?url="

    private val managerExec = Executors.newSingleThreadExecutor { r ->
        Thread(r, "discord-rpc-mgr").apply { isDaemon = true }
    }
    private val sessions = ConcurrentHashMap<String, GatewaySession>()
    private val imageAssetCache = ConcurrentHashMap<String, String>()
    private val presenceEpoch = AtomicLong(0L)
    @Volatile private var isTestSession = false
    @Volatile private var kizzyCooldownUntil = 0L
    @Volatile private var lastPayloadJson: String? = null
    @Volatile private var lastImageTag: String = "no img"
    @Volatile var lastStatusText: String = "Idle"
        private set
    @Volatile var onStatusChanged: ((String) -> Unit)? = null

    private fun setStatus(msg: String) {
        lastStatusText = msg
        Log.d(TAG, msg)
        onStatusChanged?.invoke(msg)
    }

    fun parseKizzyAssetId(jsonStr: String?): String? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            val id = JSONObject(jsonStr).optString("id", "").trim()
            if (id.startsWith("mp:external/") && !id.contains("9292992/299292")) id else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveSingleImageAsset(u: String): String? {
        if (u.startsWith("mp:external/")) return u
        if (!u.startsWith("http://") && !u.startsWith("https://")) return null
        imageAssetCache[u]?.let { return it }
        if (System.currentTimeMillis() < kizzyCooldownUntil) return null

        val enc = URLEncoder.encode(u, "UTF-8")
        // Kizzy cold-misses intermittently return dummy "mp:attachments/9292992/299292/test.png"
        // before Discord finishes caching the URL; reject placeholders and retry briefly.
        for (attempt in 0 until 3) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$KIZZY_IMAGE_API$enc").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/128.0.0.0 Mobile Safari/537.36")
                }
                val code = conn.responseCode
                if (code == 429) {
                    kizzyCooldownUntil = System.currentTimeMillis() + 2 * 60_000L
                    Log.w(TAG, "Kizzy image worker rate-limited (429); cooling down 2m")
                    return null
                }
                if (code !in 200..299) {
                    Log.w(TAG, "Kizzy HTTP $code for $u (attempt ${attempt + 1})")
                    return null
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val assetId = parseKizzyAssetId(body)
                if (assetId != null) {
                    if (imageAssetCache.size > 64) imageAssetCache.clear()
                    imageAssetCache[u] = assetId
                    return assetId
                }
                Log.w(TAG, "Kizzy returned placeholder/invalid id for $u (attempt ${attempt + 1}): ${body.take(120)}")
            } catch (t: Throwable) {
                Log.w(TAG, "Kizzy image resolve failed (attempt ${attempt + 1}): ${t.message}")
            } finally {
                conn?.disconnect()
            }
            if (attempt < 2) {
                try { Thread.sleep(750L * (attempt + 1)) } catch (_: InterruptedException) { return null }
            }
        }
        return null
    }

    private fun resolveLargeImageAsset(imageUrl: String?, fallbackUrl: String? = null): String? {
        val primary = imageUrl?.trim().orEmpty()
        if (primary.isNotBlank()) {
            resolveSingleImageAsset(primary)?.let { return it }
        }
        val fb = fallbackUrl?.trim().orEmpty()
        if (fb.isNotBlank() && fb != primary) {
            resolveSingleImageAsset(fb)?.let { return it }
        }
        return null
    }

    fun buildPresencePayloadJson(
        title: String,
        details: String,
        state: String,
        playing: Boolean,
        positionMs: Long,
        durationMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        largeImageAsset: String? = null,
        largeImageText: String? = null,
        applicationId: String? = null
    ): String {
        val cleanTitle = title.take(120).ifBlank { "Video" }
        val activity = JSONObject()
            .put("name", cleanTitle)
            .put("type", 3) // 3 = WATCHING
        val cleanAppId = applicationId?.trim().orEmpty()
        if (cleanAppId.isNotBlank()) activity.put("application_id", cleanAppId)
        if (details.isNotBlank()) activity.put("details", details.take(120))
        if (state.isNotBlank()) activity.put("state", state.take(120))
        if (!largeImageAsset.isNullOrBlank()) {
            val assets = JSONObject()
                .put("large_image", largeImageAsset)
                .put("large_text", (largeImageText ?: cleanTitle).take(120))
            activity.put("assets", assets)
        }
        if (playing && positionMs >= 0L) {
            val startMs = (nowMs - positionMs).coerceAtLeast(0L)
            val ts = JSONObject().put("start", startMs)
            if (durationMs > positionMs && durationMs > 0L) {
                ts.put("end", startMs + durationMs)
            }
            activity.put("timestamps", ts)
        }
        val d = JSONObject()
            .put("since", if (playing) 0 else nowMs)
            .put("activities", JSONArray().put(activity))
            .put("status", "online")
            .put("afk", false)
        return JSONObject().put("op", 3).put("d", d).toString()
    }

    fun buildClearPayloadJson(): String {
        val d = JSONObject()
            .put("since", 0)
            .put("activities", JSONArray())
            .put("status", "online")
            .put("afk", false)
        return JSONObject().put("op", 3).put("d", d).toString()
    }

    fun updateWatching(
        context: Context,
        title: String,
        details: String,
        playing: Boolean,
        positionMs: Long,
        durationMs: Long,
        posterUrl: String? = null,
        stateLabel: String = "Movie",
        isTest: Boolean = false,
        fallbackPosterUrl: String? = null
    ) {
        val appCtx = context.applicationContext
        val accounts = DiscordAccountStore.listEnabledAccounts(appCtx)
        if (accounts.isEmpty()) {
            setStatus("Disabled or no active accounts")
            clearPresence()
            return
        }
        val myEpoch = presenceEpoch.get()
        isTestSession = isTest
        val cleanState = when {
            stateLabel.isBlank() -> if (playing) "" else "Paused"
            playing -> stateLabel
            else -> "$stateLabel · Paused"
        }
        val appId = DiscordAccountStore.getApplicationId(appCtx)
        setStatus("Connecting (${accounts.size} account(s))…")
        managerExec.execute {
            if (presenceEpoch.get() != myEpoch) return@execute
            val largeAsset = resolveLargeImageAsset(posterUrl, fallbackPosterUrl)
            if (presenceEpoch.get() != myEpoch) return@execute
            val imgTag = if (largeAsset != null) "img ok" else "no img"
            lastImageTag = imgTag
            val payload = buildPresencePayloadJson(
                title = title,
                details = details,
                state = cleanState,
                playing = playing,
                positionMs = positionMs,
                durationMs = durationMs,
                largeImageAsset = largeAsset,
                largeImageText = title,
                applicationId = appId
            )
            if (presenceEpoch.get() != myEpoch) return@execute
            lastPayloadJson = payload
            val activeIds = accounts.map { it.id }.toSet()
            // Close sessions removed or disabled
            sessions.keys.toList().forEach { id ->
                if (id !in activeIds) {
                    sessions.remove(id)?.close()
                }
            }
            for (acc in accounts) {
                if (presenceEpoch.get() != myEpoch) return@execute
                val existing = sessions[acc.id]
                if (existing != null && existing.isAlive() && existing.sessionEpoch == myEpoch) {
                    existing.sendJson(payload)
                    setStatus("Live · $title ($imgTag)")
                } else {
                    existing?.close()
                    val session = GatewaySession(acc.username, acc.token, myEpoch) {
                        if (presenceEpoch.get() == myEpoch) lastPayloadJson else null
                    }
                    sessions[acc.id] = session
                    session.start()
                }
            }
        }
    }

    fun clearPresenceIfNotTest() {
        if (!isTestSession) clearPresence()
    }

    fun clearPresence() {
        // Invalidate all in-flight updateWatching/READY tasks immediately before closing sockets
        presenceEpoch.incrementAndGet()
        isTestSession = false
        lastPayloadJson = null
        val snapshot = sessions.values.toList()
        sessions.clear()
        if (snapshot.isEmpty()) {
            setStatus("Idle")
            return
        }
        setStatus("Disconnecting…")
        managerExec.execute {
            val clearJson = buildClearPayloadJson()
            snapshot.forEach { s ->
                // Send op:3 empty activities synchronously BEFORE closing the socket
                if (s.sendJsonSync(clearJson)) {
                    Log.d(TAG, "Sent op:3 clear activities")
                } else {
                    Log.d(TAG, "Clear skipped (session not yet identified)")
                }
            }
            // Give Discord Gateway time to process op:3 clear before TCP FIN/1000 close
            try { Thread.sleep(400L) } catch (_: InterruptedException) {}
            snapshot.forEach { s -> s.close() }
            if (sessions.isEmpty()) setStatus("Idle")
        }
    }

    private class GatewaySession(
        private val username: String,
        private val token: String,
        val sessionEpoch: Long,
        private val latestPayloadProvider: () -> String?
    ) {
        private val running = AtomicBoolean(true)
        private val identified = AtomicBoolean(false)
        private val writeLock = Any()
        @Volatile private var socket: Socket? = null
        @Volatile private var out: OutputStream? = null
        @Volatile private var lastSeq: Int? = null
        private var readerThread: Thread? = null
        private var heartbeatThread: Thread? = null

        fun isAlive(): Boolean = running.get() && socket != null && socket?.isClosed == false

        fun start() {
            readerThread = Thread({ runLoop() }, "discord-rpc-ws").apply {
                isDaemon = true
                start()
            }
        }

        fun sendJson(json: String) {
            if (!running.get() || !identified.get() || presenceEpoch.get() != sessionEpoch) return
            Thread({
                if (running.get() && presenceEpoch.get() == sessionEpoch) {
                    writeWsFrame(0x1, json.toByteArray(Charsets.UTF_8))
                }
            }, "discord-rpc-tx").apply {
                isDaemon = true
                start()
            }
        }

        fun sendJsonSync(json: String): Boolean {
            if (!running.get() || !identified.get()) return false
            writeWsFrame(0x1, json.toByteArray(Charsets.UTF_8))
            return true
        }

        fun close() {
            if (!running.getAndSet(false)) return
            try { heartbeatThread?.interrupt() } catch (_: Throwable) {}
            try { readerThread?.interrupt() } catch (_: Throwable) {}
            // RFC 6455 normal closure code 1000
            try { writeWsFrame(0x8, byteArrayOf(0x03, 0xE8.toByte())) } catch (_: Throwable) {}
            try { socket?.close() } catch (_: Throwable) {}
            socket = null
            out = null
        }

        private fun runLoop() {
            if (presenceEpoch.get() != sessionEpoch) {
                close()
                return
            }
            try {
                val factory = SSLSocketFactory.getDefault()
                val s = factory.createSocket(GATEWAY_HOST, GATEWAY_PORT).apply {
                    soTimeout = 70_000
                }
                socket = s
                val input = BufferedInputStream(s.getInputStream())
                val output = s.getOutputStream()
                out = output

                // RFC 6455 Handshake matching DiscordLoginActivity's desktop browser origin & UA
                val keyBytes = ByteArray(16)
                SecureRandom().nextBytes(keyBytes)
                val wsKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP)
                val req = buildString {
                    append("GET $GATEWAY_PATH HTTP/1.1\r\n")
                    append("Host: $GATEWAY_HOST\r\n")
                    append("Origin: https://discord.com\r\n")
                    append("User-Agent: Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36\r\n")
                    append("Upgrade: websocket\r\n")
                    append("Connection: Upgrade\r\n")
                    append("Sec-WebSocket-Key: $wsKey\r\n")
                    append("Sec-WebSocket-Version: 13\r\n")
                    append("\r\n")
                }
                output.write(req.toByteArray(Charsets.US_ASCII))
                output.flush()

                // Read HTTP response headers
                val headerBuf = ByteArrayOutputStream()
                var matchState = 0
                while (matchState < 4 && running.get()) {
                    val b = input.read()
                    if (b < 0) return
                    headerBuf.write(b)
                    matchState = when {
                        (matchState == 0 || matchState == 2) && b == '\r'.code -> matchState + 1
                        (matchState == 1 || matchState == 3) && b == '\n'.code -> matchState + 1
                        b == '\r'.code -> 1
                        else -> 0
                    }
                    if (headerBuf.size() > 8192) return
                }
                val statusLine = headerBuf.toString("US-ASCII").lineSequence().firstOrNull().orEmpty()
                if (!statusLine.contains("101")) {
                    setStatus("@$username: Handshake failed ($statusLine)")
                    return
                }

                // RFC 6455 Frame loop WITH fragmentation reassembly (Discord READY is often >64KB & fragmented!)
                var fragOpcode = -1
                val fragBuf = ByteArrayOutputStream()
                while (running.get()) {
                    val b0 = input.read()
                    if (b0 < 0) break
                    val b1 = input.read()
                    if (b1 < 0) break
                    val fin = (b0 and 0x80) != 0
                    val opcode = b0 and 0x0F
                    val masked = (b1 and 0x80) != 0
                    var payloadLen = (b1 and 0x7F).toLong()
                    if (payloadLen == 126L) {
                        val hi = input.read()
                        val lo = input.read()
                        if (hi < 0 || lo < 0) break
                        payloadLen = ((hi shl 8) or lo).toLong()
                    } else if (payloadLen == 127L) {
                        payloadLen = 0L
                        for (i in 0 until 8) {
                            val x = input.read()
                            if (x < 0) return
                            payloadLen = (payloadLen shl 8) or x.toLong()
                        }
                    }
                    if (payloadLen > 8_000_000L) {
                        setStatus("@$username: Payload too large")
                        break
                    }
                    val maskKey = if (masked) readFully(input, 4) ?: break else null
                    val data = readFully(input, payloadLen.toInt()) ?: break
                    if (maskKey != null) {
                        for (i in data.indices) data[i] = (data[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                    }
                    when (opcode) {
                        0x9 -> writeWsFrame(0xA, data) // Ping -> Pong (may interleave fragments)
                        0xA -> {} // Pong
                        0x8 -> {
                            val closeCode = if (data.size >= 2) {
                                ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                            } else 0
                            val reason = if (data.size > 2) String(data, 2, data.size - 2, Charsets.UTF_8) else ""
                            if (closeCode == 4004) {
                                setStatus("@$username: Token rejected (4004) — remove & Login QR again")
                            } else {
                                setStatus("@$username: Closed ($closeCode ${reason.take(40)})")
                            }
                            break
                        }
                        0x0 -> { // Continuation frame
                            if (fragOpcode == 0x1) {
                                fragBuf.write(data)
                                if (fin) {
                                    val fullText = fragBuf.toString("UTF-8")
                                    fragBuf.reset()
                                    fragOpcode = -1
                                    handleGatewayText(fullText)
                                }
                            }
                        }
                        0x1 -> { // Text frame
                            if (fin) {
                                handleGatewayText(String(data, Charsets.UTF_8))
                            } else {
                                fragOpcode = 0x1
                                fragBuf.reset()
                                fragBuf.write(data)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (running.get()) {
                    setStatus("@$username: Error (${t.javaClass.simpleName}: ${t.message})")
                }
            } finally {
                running.set(false)
                try { heartbeatThread?.interrupt() } catch (_: Throwable) {}
                try { socket?.close() } catch (_: Throwable) {}
            }
        }

        private fun handleGatewayText(text: String) {
            val obj = try { JSONObject(text) } catch (_: Throwable) { return }
            if (!obj.isNull("s")) lastSeq = obj.optInt("s")
            val op = obj.optInt("op", -1)
            when (op) {
                10 -> { // HELLO
                    if (presenceEpoch.get() != sessionEpoch) {
                        close()
                        return
                    }
                    val intervalMs = obj.optJSONObject("d")?.optLong("heartbeat_interval", 41250L) ?: 41250L
                    startHeartbeat(intervalMs.coerceAtLeast(10_000L))
                    sendIdentify()
                }
                0 -> { // DISPATCH
                    val event = obj.optString("t", "")
                    if (event == "READY") {
                        identified.set(true)
                        if (presenceEpoch.get() != sessionEpoch) {
                            writeWsFrame(0x1, buildClearPayloadJson().toByteArray(Charsets.UTF_8))
                            close()
                            return
                        }
                        setStatus("@$username: Connected · Sending Watching…")
                        latestPayloadProvider()?.let { payload ->
                            writeWsFrame(0x1, payload.toByteArray(Charsets.UTF_8))
                            setStatus("@$username: Live ($lastImageTag)")
                        }
                    }
                }
                1 -> sendHeartbeat()
                9 -> setStatus("@$username: Invalid session (op 9)")
            }
        }

        private fun sendIdentify() {
            if (presenceEpoch.get() != sessionEpoch) {
                close()
                return
            }
            val cleanToken = DiscordAccountStore.sanitizeToken(token)
            val props = JSONObject()
                .put("os", "Linux")
                .put("browser", "Chrome")
                .put("device", "")
                .put("system_locale", "en-US")
                .put("browser_user_agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36")
                .put("browser_version", "128.0.0.0")
                .put("os_version", "")
                .put("release_channel", "stable")
            val d = JSONObject()
                .put("token", cleanToken)
                .put("properties", props)
                .put("capabilities", 30717)
                .put("compress", false)
            // Include current presence right inside IDENTIFY for instant status appearance!
            latestPayloadProvider()?.let { raw ->
                try {
                    val presenceObj = JSONObject(raw).optJSONObject("d")
                    if (presenceObj != null) d.put("presence", presenceObj)
                } catch (_: Throwable) {}
            }
            val identify = JSONObject().put("op", 2).put("d", d).toString()
            writeWsFrame(0x1, identify.toByteArray(Charsets.UTF_8))
        }

        private fun startHeartbeat(intervalMs: Long) {
            heartbeatThread?.interrupt()
            heartbeatThread = Thread({
                try {
                    while (running.get()) {
                        Thread.sleep(intervalMs)
                        sendHeartbeat()
                    }
                } catch (_: InterruptedException) {}
            }, "discord-rpc-hb").apply {
                isDaemon = true
                start()
            }
        }

        private fun sendHeartbeat() {
            val dVal = lastSeq?.let { it } ?: JSONObject.NULL
            val hb = JSONObject().put("op", 1).put("d", dVal).toString()
            writeWsFrame(0x1, hb.toByteArray(Charsets.UTF_8))
        }

        private fun writeWsFrame(opcode: Int, payload: ByteArray) {
            synchronized(writeLock) {
                val o = out ?: return
                try {
                    val header = ByteArrayOutputStream()
                    header.write(0x80 or (opcode and 0x0F))
                    val len = payload.size
                    when {
                        len <= 125 -> header.write(0x80 or len)
                        len <= 65535 -> {
                            header.write(0x80 or 126)
                            header.write((len shr 8) and 0xFF)
                            header.write(len and 0xFF)
                        }
                        else -> {
                            header.write(0x80 or 127)
                            val l = len.toLong()
                            for (i in 7 downTo 0) header.write(((l shr (i * 8)) and 0xFF).toInt())
                        }
                    }
                    val mask = ByteArray(4)
                    SecureRandom().nextBytes(mask)
                    header.write(mask)
                    val masked = ByteArray(len)
                    for (i in 0 until len) {
                        masked[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
                    }
                    o.write(header.toByteArray())
                    o.write(masked)
                    o.flush()
                } catch (_: Throwable) {}
            }
        }

        private fun readFully(input: BufferedInputStream, len: Int): ByteArray? {
            if (len == 0) return ByteArray(0)
            val buf = ByteArray(len)
            var off = 0
            while (off < len) {
                val n = input.read(buf, off, len - off)
                if (n < 0) return null
                off += n
            }
            return buf
        }
    }
}
