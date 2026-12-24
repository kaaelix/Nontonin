package com.nontonin.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

data class NobarMedia(
    val title: String,
    val subtitle: String = "",
    val link: String = "",
    val poster: String = "",
    val isSeries: Boolean = false,
    val season: String = "",
    val episode: String = "",
    val episodeTitle: String = "",
    val serverIndex: Int = 0,
    val serverNames: List<String> = emptyList(),
    val serverUrls: List<String> = emptyList(),
    val isAnime: Boolean = false
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title.take(160))
        put("subtitle", subtitle.take(160))
        put("link", link.take(1024))
        put("poster", poster.take(1024))
        put("isSeries", isSeries)
        put("season", season.take(32))
        put("episode", episode.take(32))
        put("episodeTitle", episodeTitle.take(160))
        put("serverIndex", serverIndex.coerceAtLeast(0))
        put("serverNames", JSONArray(serverNames.take(16).map { it.take(64) }))
        put("serverUrls", JSONArray(serverUrls.take(16).map { it.take(1024) }))
        put("isAnime", isAnime)
    }

    companion object {
        fun fromJson(obj: JSONObject?): NobarMedia {
            if (obj == null) return NobarMedia(title = "Nobar")
            val sNames = mutableListOf<String>()
            obj.optJSONArray("serverNames")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) sNames.add(v)
                }
            }
            val sUrls = mutableListOf<String>()
            obj.optJSONArray("serverUrls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) sUrls.add(v)
                }
            }
            return NobarMedia(
                title = obj.optString("title", "Nobar"),
                subtitle = obj.optString("subtitle", ""),
                link = obj.optString("link", ""),
                poster = obj.optString("poster", ""),
                isSeries = obj.optBoolean("isSeries", false),
                season = obj.optString("season", ""),
                episode = obj.optString("episode", ""),
                episodeTitle = obj.optString("episodeTitle", ""),
                serverIndex = obj.optInt("serverIndex", 0).coerceAtLeast(0),
                serverNames = sNames,
                serverUrls = sUrls,
                isAnime = obj.optBoolean("isAnime", false)
            )
        }
    }
}

data class NobarPlayback(
    val playing: Boolean = false,
    val positionMs: Long = 0L,
    val updatedAt: Long = 0L,
    val seq: Long = 0L,
    val playAt: Long = 0L
) {
    fun estimatedPositionMs(serverTimeOffsetMs: Long = 0L): Long {
        if (!playing || updatedAt <= 0L) return positionMs.coerceAtLeast(0L)
        val serverNow = System.currentTimeMillis() + serverTimeOffsetMs
        if (playAt > 0L && serverNow < playAt) return positionMs.coerceAtLeast(0L)
        val elapsed = (serverNow - updatedAt).coerceIn(0L, 120_000L)
        return (positionMs + elapsed).coerceAtLeast(0L)
    }

    companion object {
        fun fromJson(obj: JSONObject?, topPlayAt: Long = 0L): NobarPlayback {
            if (obj == null) return NobarPlayback(playAt = topPlayAt)
            return NobarPlayback(
                playing = obj.optBoolean("playing", false),
                positionMs = obj.optLong("positionMs", 0L).coerceAtLeast(0L),
                updatedAt = obj.optLong("updatedAt", 0L),
                seq = obj.optLong("seq", 0L),
                playAt = if (topPlayAt > 0L) topPlayAt else obj.optLong("playAt", 0L)
            )
        }
    }
}

data class NobarMember(
    val id: String,
    val name: String,
    val isHost: Boolean,
    val buffering: Boolean = false
) {
    companion object {
        fun listFromJson(arr: JSONArray?): List<NobarMember> {
            if (arr == null) return emptyList()
            val out = ArrayList<NobarMember>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isEmpty()) continue
                out.add(
                    NobarMember(
                        id = id,
                        name = o.optString("name", "Tamu").ifBlank { "Tamu" },
                        isHost = o.optBoolean("isHost", false),
                        buffering = o.optBoolean("buffering", false)
                    )
                )
            }
            return out
        }
    }
}

data class NobarChatMessage(
    val id: String,
    val fromId: String,
    val fromName: String,
    val isHost: Boolean,
    val text: String,
    val at: Long
) {
    companion object {
        fun fromJson(o: JSONObject?): NobarChatMessage? {
            if (o == null) return null
            val text = o.optString("text", "").trim()
            if (text.isEmpty()) return null
            return NobarChatMessage(
                id = o.optString("id", UUID.randomUUID().toString().take(8)),
                fromId = o.optString("fromId", ""),
                fromName = o.optString("fromName", "Tamu").ifBlank { "Tamu" },
                isHost = o.optBoolean("isHost", false),
                text = text,
                at = o.optLong("at", System.currentTimeMillis())
            )
        }

        fun listFromJson(arr: JSONArray?): List<NobarChatMessage> {
            if (arr == null) return emptyList()
            val out = ArrayList<NobarChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                fromJson(arr.optJSONObject(i))?.let { out.add(it) }
            }
            return out
        }
    }
}

data class NobarCreatedRoom(
    val code: String,
    val hostId: String,
    val controlMode: String,
    val media: NobarMedia,
    val wsUrl: String,
    val serverTime: Long
)

data class NobarRoomInfo(
    val code: String,
    val hostId: String,
    val hostName: String,
    val controlMode: String,
    val memberCount: Int,
    val media: NobarMedia,
    val playback: NobarPlayback,
    val serverTime: Long
)

data class NobarWelcome(
    val code: String,
    val yourId: String,
    val hostId: String,
    val isHost: Boolean,
    val controlMode: String,
    val media: NobarMedia,
    val playback: NobarPlayback,
    val members: List<NobarMember>,
    val chat: List<NobarChatMessage>,
    val serverTime: Long
)

interface NobarListener {
    fun onConnected(welcome: NobarWelcome) {}
    fun onMembers(hostId: String, members: List<NobarMember>) {}
    fun onSync(action: String, byId: String, byName: String, playback: NobarPlayback, media: NobarMedia?, serverTime: Long) {}
    fun onChat(message: NobarChatMessage) {}
    fun onReaction(emoji: String, fromId: String, fromName: String) {}
    fun onModeChanged(controlMode: String, by: String) {}
    fun onBuffering(fromId: String, fromName: String, isHost: Boolean, buffering: Boolean, bufferingNames: List<String>) {}
    fun onError(message: String) {}
    fun onDisconnected(reason: String, willReconnect: Boolean) {}
}

object NobarClient {
    const val BASE_URL = "https://nontonin.sera.ai.id"
    const val WS_HOST = "nontonin.sera.ai.id"
    const val WS_PORT = 443
    const val MODE_HOST = "host"
    const val MODE_ALL = "all"
    const val DRIFT_TOLERANCE_MS = 900L

    val EMOJIS: List<String> = listOf("❤️", "😂", "😮", "🔥", "👏", "😭", "👍")

    fun joinUrl(code: String): String = "$BASE_URL/nobar/join/${normalizeCode(code)}"

    fun deepLinkUrl(code: String): String = "nontonin://nobar/${normalizeCode(code)}"

    fun normalizeCode(raw: String): String {
        val t = raw.trim()
        // Support pasting full redirect links (https://.../nobar/join/XXXXXX or nontonin://nobar/XXXXXX)
        val linkMatch = Regex("""(?:nobar/(?:join|j)/|nobar/|\bcode=)([A-Za-z0-9]{6})\b""", RegexOption.IGNORE_CASE).find(t)
        if (linkMatch != null) return linkMatch.groupValues[1].uppercase()
        return t.uppercase().filter { it.isLetterOrDigit() }.take(6)
    }

    fun randomClientId(): String =
        UUID.randomUUID().toString().replace("-", "").take(16)

    fun createRoom(
        hostName: String,
        controlMode: String,
        media: NobarMedia? = null,
        positionMs: Long = 0L,
        hostId: String = randomClientId()
    ): Result<NobarCreatedRoom> = runCatching {
        val url = URL("$BASE_URL/nobar/create")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            val body = JSONObject().apply {
                put("hostName", hostName.trim().ifBlank { "Host" }.take(24))
                put("controlMode", if (controlMode == MODE_ALL) MODE_ALL else MODE_HOST)
                if (media != null && (media.title.isNotBlank() || media.link.isNotBlank())) {
                    put("media", media.toJson())
                }
                put("positionMs", positionMs.coerceAtLeast(0L))
                put("hostId", hostId)
            }
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = JSONObject(text.ifBlank { "{}" })
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                error(json.optString("error", "Gagal membuat room ($code)"))
            }
            NobarCreatedRoom(
                code = json.getString("code"),
                hostId = json.optString("hostId", hostId),
                controlMode = json.optString("controlMode", MODE_HOST),
                media = NobarMedia.fromJson(json.optJSONObject("media")),
                wsUrl = json.optString("wsUrl", ""),
                serverTime = json.optLong("serverTime", System.currentTimeMillis())
            )
        } finally {
            conn.disconnect()
        }
    }

    fun fetchRoomInfo(rawCode: String): Result<NobarRoomInfo> = runCatching {
        val clean = normalizeCode(rawCode)
        require(clean.length == 6) { "Kode room harus 6 karakter" }
        val url = URL("$BASE_URL/nobar/info?code=${URLEncoder.encode(clean, "UTF-8")}")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = JSONObject(text.ifBlank { "{}" })
            if (code !in 200..299 || !json.optBoolean("ok", false)) {
                error(json.optString("error", "Room tidak ditemukan ($code)"))
            }
            NobarRoomInfo(
                code = json.optString("code", clean),
                hostId = json.optString("hostId", ""),
                hostName = json.optString("hostName", "Host"),
                controlMode = json.optString("controlMode", MODE_HOST),
                memberCount = json.optInt("memberCount", 0),
                media = NobarMedia.fromJson(json.optJSONObject("media")),
                playback = NobarPlayback.fromJson(json.optJSONObject("playback")),
                serverTime = json.optLong("serverTime", System.currentTimeMillis())
            )
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Pure Kotlin RFC 6455 WebSocket session for Nontonin Nobar rooms.
 * Zero extra dependencies: works identically on Android API 26+ and Desktop JVM 17+.
 */
class NobarSession(
    val code: String,
    val name: String,
    val clientId: String,
    private val listener: NobarListener
) {
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val connected = AtomicBoolean(false)
    private val writeLock = Any()
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "nobar-tx-$code").apply { isDaemon = true }
    }
    private val random = SecureRandom()
    private val extraListeners = CopyOnWriteArraySet<NobarListener>()

    fun addListener(l: NobarListener) {
        extraListeners.add(l)
    }

    fun removeListener(l: NobarListener) {
        extraListeners.remove(l)
    }

    private inline fun dispatchListener(block: (NobarListener) -> Unit) {
        try { block(listener) } catch (_: Throwable) {}
        for (l in extraListeners) {
            try { block(l) } catch (_: Throwable) {}
        }
    }

    @Volatile private var socket: SSLSocket? = null
    @Volatile private var out: BufferedOutputStream? = null
    @Volatile private var wsThread: Thread? = null
    @Volatile private var wakeLock = Object()
    @Volatile var hostId: String = ""
        private set
    @Volatile var controlMode: String = NobarClient.MODE_HOST
        private set
    @Volatile var serverTimeOffsetMs: Long = 0L
        private set
    @Volatile private var bestRttMs: Long = Long.MAX_VALUE
    @Volatile private var bestRttAtMs: Long = 0L

    val isConnected: Boolean get() = connected.get()
    val isHost: Boolean get() = hostId.isNotEmpty() && hostId == clientId
    val canControl: Boolean get() = controlMode == NobarClient.MODE_ALL || isHost

    fun connect() {
        if (!started.compareAndSet(false, true)) return
        wsThread = thread(isDaemon = true, name = "nobar-ws-$code") {
            var attempt = 0
            while (!closed.get()) {
                attempt++
                val (failReason, didConnect) = runSingleConnection()
                connected.set(false)
                if (closed.get()) break
                if (didConnect) attempt = 0
                val fatal = failReason.contains("404") || failReason.contains("429")
                val willRetry = !fatal
                dispatchListener { it.onDisconnected(failReason, willRetry) }
                if (!willRetry) break
                val waitMs = when {
                    attempt <= 1 -> 1000L
                    attempt == 2 -> 2000L
                    attempt == 3 -> 3500L
                    attempt == 4 -> 5000L
                    attempt == 5 -> 8000L
                    else -> 10_000L
                }
                try {
                    synchronized(wakeLock) { wakeLock.wait(waitMs) }
                } catch (_: InterruptedException) {
                    // Interrupted by reconnectNow() -> retry immediately if not closed
                    if (closed.get()) break
                }
            }
        }
    }

    /**
     * Trigger an immediate reconnect attempt (e.g. when network returns or Activity resumes).
     */
    fun reconnectNow() {
        if (closed.get() || connected.get()) return
        if (!started.get()) {
            connect()
            return
        }
        try {
            synchronized(wakeLock) { wakeLock.notifyAll() }
        } catch (_: Throwable) {}
    }

    private fun runSingleConnection(): Pair<String, Boolean> {
        var ssl: SSLSocket? = null
        val pingStop = AtomicBoolean(false)
        var didConnect = false
        try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            ssl = (factory.createSocket() as SSLSocket).apply {
                soTimeout = 60_000
                tcpNoDelay = true
                val params = SSLParameters().apply {
                    serverNames = listOf(SNIHostName(NobarClient.WS_HOST))
                }
                sslParameters = params
                connect(InetSocketAddress(NobarClient.WS_HOST, NobarClient.WS_PORT), 12_000)
                startHandshake()
            }
            socket = ssl
            val inp = BufferedInputStream(ssl.inputStream, 16 * 1024)
            val bos = BufferedOutputStream(ssl.outputStream, 8 * 1024)
            out = bos

            val keyBytes = ByteArray(16)
            random.nextBytes(keyBytes)
            val wsKey = Base64.getEncoder().encodeToString(keyBytes)
            val encName = URLEncoder.encode(name.trim().ifBlank { "Tamu" }.take(24), "UTF-8")
            val encId = URLEncoder.encode(clientId, "UTF-8")
            val cleanCode = NobarClient.normalizeCode(code)

            val handshake = buildString {
                append("GET /nobar/ws?code=").append(cleanCode)
                append("&name=").append(encName)
                append("&clientId=").append(encId)
                append(" HTTP/1.1\r\n")
                append("Host: ").append(NobarClient.WS_HOST).append("\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Key: ").append(wsKey).append("\r\n")
                append("Sec-WebSocket-Version: 13\r\n")
                append("User-Agent: Nontonin-Nobar/2.0\r\n\r\n")
            }
            synchronized(writeLock) {
                bos.write(handshake.toByteArray(Charsets.ISO_8859_1))
                bos.flush()
            }

            val statusLine = readHttpHeaders(inp)
            if (!statusLine.contains(" 101")) {
                return "Handshake gagal: $statusLine" to false
            }
            didConnect = true
            connected.set(true)

            // Keepalive ping thread: raw "ping" is answered FREE at Cloudflare edge (0 DO wake-ups!)
            thread(isDaemon = true, name = "nobar-ping-$code") {
                while (!closed.get() && !pingStop.get() && connected.get()) {
                    try {
                        Thread.sleep(55_000L)
                        if (closed.get() || pingStop.get() || !connected.get()) break
                        sendRawKeepalivePing()
                    } catch (_: InterruptedException) {
                        break
                    }
                }
            }

            val fragBuf = ByteArrayOutputStream()
            var fragOpcode = -1
            while (!closed.get()) {
                val b0 = inp.read()
                if (b0 == -1) return "Koneksi terputus" to didConnect
                val b1 = inp.read()
                if (b1 == -1) return "Koneksi terputus" to didConnect

                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var len = (b1 and 0x7F).toLong()
                if (len == 126L) {
                    len = ((readByte(inp) shl 8) or readByte(inp)).toLong()
                } else if (len == 127L) {
                    len = 0L
                    for (i in 0 until 8) len = (len shl 8) or readByte(inp).toLong()
                }
                if (len < 0 || len > 4L * 1024L * 1024L) return "Frame tidak valid" to didConnect

                val maskKey = if (masked) readExact(inp, 4) else null
                val payload = readExact(inp, len.toInt())
                if (maskKey != null) {
                    for (i in payload.indices) payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }

                when (opcode) {
                    0x0 -> { // continuation
                        fragBuf.write(payload)
                        if (fin && fragOpcode == 0x1) {
                            handleTextMessage(fragBuf.toString("UTF-8"))
                            fragBuf.reset()
                            fragOpcode = -1
                        }
                    }
                    0x1 -> { // text
                        if (fin) {
                            handleTextMessage(String(payload, Charsets.UTF_8))
                        } else {
                            fragBuf.reset()
                            fragBuf.write(payload)
                            fragOpcode = 0x1
                        }
                    }
                    0x8 -> { // close
                        return "Room ditutup" to didConnect
                    }
                    0x9 -> { // ping -> pong
                        sendFrame(0xA, payload)
                    }
                    0xA -> { // pong
                    }
                }
            }
            return "Ditutup" to didConnect
        } catch (e: Throwable) {
            return (e.message ?: e.javaClass.simpleName) to didConnect
        } finally {
            pingStop.set(true)
            connected.set(false)
            try { out = null } catch (_: Throwable) {}
            try { ssl?.close() } catch (_: Throwable) {}
            socket = null
        }
    }

    private fun handleTextMessage(raw: String) {
        if (raw == "pong") return // Edge auto-response keepalive reply
        val json = try { JSONObject(raw) } catch (_: Throwable) { return }
        when (json.optString("type")) {
            "welcome" -> {
                val st = json.optLong("serverTime", System.currentTimeMillis())
                serverTimeOffsetMs = st - System.currentTimeMillis()
                hostId = json.optString("hostId", "")
                controlMode = json.optString("controlMode", NobarClient.MODE_HOST)
                val welcome = NobarWelcome(
                    code = json.optString("code", code),
                    yourId = json.optString("yourId", clientId),
                    hostId = hostId,
                    isHost = json.optBoolean("isHost", isHost),
                    controlMode = controlMode,
                    media = NobarMedia.fromJson(json.optJSONObject("media")),
                    playback = NobarPlayback.fromJson(json.optJSONObject("playback")),
                    members = NobarMember.listFromJson(json.optJSONArray("members")),
                    chat = NobarChatMessage.listFromJson(json.optJSONArray("chat")),
                    serverTime = st
                )
                bestRttMs = Long.MAX_VALUE
                bestRttAtMs = 0L
                dispatchListener { it.onConnected(welcome) }
                // 3-ping NTP burst (quota-friendly, picks lowest-RTT clock offset)
                thread(isDaemon = true, name = "nobar-ntp-$code") {
                    for (i in 0 until 3) {
                        if (closed.get() || !connected.get()) break
                        sendPing()
                        try { Thread.sleep(120L) } catch (_: InterruptedException) { break }
                    }
                }
            }
            "members" -> {
                hostId = json.optString("hostId", hostId)
                val mList = NobarMember.listFromJson(json.optJSONArray("members"))
                dispatchListener { it.onMembers(hostId, mList) }
            }
            "sync" -> {
                val st = json.optLong("serverTime", System.currentTimeMillis())
                val playAt = json.optLong("playAt", 0L)
                val mediaObj = json.optJSONObject("media")
                val action = json.optString("action", "state")
                val byId = json.optString("byId", "")
                val byName = json.optString("byName", "Seseorang")
                val pb = NobarPlayback.fromJson(json.optJSONObject("playback"), topPlayAt = playAt)
                val media = mediaObj?.let { NobarMedia.fromJson(it) }
                if (System.currentTimeMillis() - bestRttAtMs > 60_000L) {
                    serverTimeOffsetMs = st - System.currentTimeMillis()
                }
                dispatchListener { it.onSync(action, byId, byName, pb, media, st) }
            }
            "chat" -> {
                NobarChatMessage.fromJson(json.optJSONObject("message"))?.let { msg ->
                    dispatchListener { it.onChat(msg) }
                }
            }
            "reaction" -> {
                val emoji = json.optString("emoji", "")
                if (emoji.isNotEmpty()) {
                    val fid = json.optString("fromId", "")
                    val fname = json.optString("fromName", "Tamu")
                    dispatchListener { it.onReaction(emoji, fid, fname) }
                }
            }
            "mode" -> {
                controlMode = json.optString("controlMode", NobarClient.MODE_HOST)
                val by = json.optString("by", "Host")
                dispatchListener { it.onModeChanged(controlMode, by) }
            }
            "buffering" -> {
                val names = mutableListOf<String>()
                json.optJSONArray("bufferingNames")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i).trim()
                        if (s.isNotEmpty()) names.add(s)
                    }
                }
                val fid = json.optString("fromId", "")
                val fname = json.optString("fromName", "Tamu")
                val isH = json.optBoolean("isHost", false)
                val buf = json.optBoolean("buffering", false)
                dispatchListener { it.onBuffering(fid, fname, isH, buf, names) }
            }
            "pong" -> {
                val st = json.optLong("serverTime", 0L)
                val sentTs = json.optLong("ts", 0L)
                if (st > 0L) {
                    val now = System.currentTimeMillis()
                    val rtt = if (sentTs > 0L) (now - sentTs).coerceIn(0L, 4000L) else 4000L
                    if (rtt <= bestRttMs || now - bestRttAtMs > 60_000L) {
                        bestRttMs = rtt
                        bestRttAtMs = now
                        serverTimeOffsetMs = (st + rtt / 2L) - now
                    }
                }
            }
            "error" -> {
                val msg = json.optString("message", "")
                if (msg.isNotEmpty()) dispatchListener { it.onError(msg) }
            }
        }
    }

    fun sendSync(action: String, playing: Boolean, positionMs: Long, media: NobarMedia? = null) {
        val obj = JSONObject().apply {
            put("type", "sync")
            put("action", action)
            put("playing", playing)
            put("positionMs", positionMs.coerceAtLeast(0L))
            if (media != null) put("media", media.toJson())
        }
        sendJson(obj)
    }

    fun sendChat(text: String) {
        val clean = text.trim().take(240)
        if (clean.isEmpty()) return
        sendJson(JSONObject().apply {
            put("type", "chat")
            put("text", clean)
        })
    }

    fun sendReaction(emoji: String) {
        if (!NobarClient.EMOJIS.contains(emoji)) return
        sendJson(JSONObject().apply {
            put("type", "reaction")
            put("emoji", emoji)
        })
    }

    fun sendSetMode(mode: String) {
        val m = if (mode == NobarClient.MODE_ALL) NobarClient.MODE_ALL else NobarClient.MODE_HOST
        sendJson(JSONObject().apply {
            put("type", "set_mode")
            put("controlMode", m)
        })
    }

    fun sendBuffering(buffering: Boolean) {
        sendJson(JSONObject().apply {
            put("type", "buffering")
            put("buffering", buffering)
        })
    }

    fun sendReady(seq: Long) {
        sendJson(JSONObject().apply {
            put("type", "ready")
            put("seq", seq)
        })
    }

    fun sendHello(newName: String) {
        val clean = newName.trim().take(24)
        if (clean.isEmpty()) return
        sendJson(JSONObject().apply {
            put("type", "hello")
            put("name", clean)
        })
    }

    fun sendPing() {
        sendJson(JSONObject().apply {
            put("type", "ping")
            put("ts", System.currentTimeMillis())
        })
    }

    private fun sendRawKeepalivePing() {
        if (closed.get() || !connected.get()) return
        val bytes = "ping".toByteArray(Charsets.UTF_8)
        try {
            sendExecutor.execute {
                if (!closed.get() && connected.get()) sendFrame(0x1, bytes)
            }
        } catch (_: Throwable) {}
    }

    private fun sendJson(obj: JSONObject) {
        if (closed.get() || !connected.get()) return
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        try {
            sendExecutor.execute {
                if (!closed.get() && connected.get()) sendFrame(0x1, bytes)
            }
        } catch (_: Throwable) {}
    }

    private fun sendFrame(opcode: Int, payload: ByteArray) {
        val bos = out ?: return
        val mask = ByteArray(4)
        random.nextBytes(mask)
        try {
            synchronized(writeLock) {
                bos.write(0x80 or (opcode and 0x0F))
                val len = payload.size
                when {
                    len < 126 -> bos.write(0x80 or len)
                    len <= 65535 -> {
                        bos.write(0x80 or 126)
                        bos.write((len shr 8) and 0xFF)
                        bos.write(len and 0xFF)
                    }
                    else -> {
                        bos.write(0x80 or 127)
                        val l = len.toLong()
                        for (i in 7 downTo 0) bos.write(((l shr (i * 8)) and 0xFFL).toInt())
                    }
                }
                bos.write(mask)
                val masked = ByteArray(len)
                for (i in 0 until len) masked[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
                bos.write(masked)
                bos.flush()
            }
        } catch (_: Throwable) {
            connected.set(false)
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        connected.set(false)
        try {
            synchronized(wakeLock) { wakeLock.notifyAll() }
        } catch (_: Throwable) {}
        try {
            sendFrame(0x8, ByteArray(0))
        } catch (_: Throwable) {}
        try {
            sendExecutor.shutdownNow()
        } catch (_: Throwable) {}
        try {
            socket?.close()
        } catch (_: Throwable) {}
        out = null
        socket = null
    }

    private fun readHttpHeaders(inp: BufferedInputStream): String {
        val sb = StringBuilder()
        var state = 0
        while (sb.length < 16_384) {
            val ch = inp.read()
            if (ch == -1) break
            sb.append(ch.toChar())
            state = when {
                state == 0 && ch == '\r'.code -> 1
                state == 1 && ch == '\n'.code -> 2
                state == 2 && ch == '\r'.code -> 3
                state == 3 && ch == '\n'.code -> 4
                else -> 0
            }
            if (state == 4) break
        }
        return sb.toString().substringBefore("\r\n").trim()
    }

    private fun readByte(inp: BufferedInputStream): Int {
        val b = inp.read()
        if (b == -1) throw EOFException("EOF")
        return b and 0xFF
    }

    private fun readExact(inp: BufferedInputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = inp.read(buf, off, count - off)
            if (n <= 0) throw EOFException("EOF")
            off += n
        }
        return buf
    }
}
