package com.nontonin.desktop

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.StandardProtocolFamily
import java.net.URI
import java.net.URLEncoder
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Lightweight native Discord Desktop IPC Rich Presence client (no WebView or token needed!).
 * Safely no-ops if Discord Desktop isn't running locally.
 */
object DesktopDiscordRpc {
    private const val APP_ID = "962990036020756480"
    private const val KIZZY_IMAGE_API = "https://kizzy-api.cjjdxhdjd.workers.dev/image?url="
    private val lock = Any()
    private val imageCache = ConcurrentHashMap<String, String>()
    @Volatile private var channel: SocketChannel? = null
    @Volatile private var enabled = false
    @Volatile private var kizzyCooldownUntil = 0L

    private fun parseKizzyAssetId(jsonStr: String?): String? {
        if (jsonStr.isNullOrBlank()) return null
        return try {
            val id = JSONObject(jsonStr).optString("id", "").trim()
            if (id.startsWith("mp:external/") && !id.contains("9292992/299292")) id else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveLargeImage(imageUrl: String?, fallbackUrl: String?): String? {
        for (raw in listOfNotNull(imageUrl?.trim(), fallbackUrl?.trim()).distinct()) {
            if (raw.isBlank()) continue
            if (raw.startsWith("mp:external/")) return raw
            if (!raw.startsWith("http://") && !raw.startsWith("https://")) continue
            imageCache[raw]?.let { return it }
            if (System.currentTimeMillis() < kizzyCooldownUntil) continue
            val enc = URLEncoder.encode(raw, "UTF-8")
            for (attempt in 0 until 3) {
                var conn: HttpURLConnection? = null
                try {
                    conn = (URI("$KIZZY_IMAGE_API$enc").toURL().openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 6_000
                        readTimeout = 6_000
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/128.0.0.0 Safari/537.36")
                    }
                    val code = conn.responseCode
                    if (code == 429) {
                        kizzyCooldownUntil = System.currentTimeMillis() + 2 * 60_000L
                        return null
                    }
                    if (code !in 200..299) break
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val id = parseKizzyAssetId(body)
                    if (id != null) {
                        if (imageCache.size > 64) imageCache.clear()
                        imageCache[raw] = id
                        return id
                    }
                } catch (_: Throwable) {
                } finally {
                    conn?.disconnect()
                }
                if (attempt < 2) {
                    try { Thread.sleep(750L * (attempt + 1)) } catch (_: InterruptedException) { return null }
                }
            }
        }
        return null
    }

    private fun findSocketPath(): Path? {
        val bases = buildList {
            System.getenv("XDG_RUNTIME_DIR")?.let(::add)
            System.getenv("TMPDIR")?.let(::add)
            add("/tmp")
        }
        for (base in bases) {
            for (i in 0..9) {
                val p = Path.of(base, "discord-ipc-$i")
                if (Files.exists(p)) return p
            }
        }
        return null
    }

    fun updateWatching(
        title: String,
        details: String = "Nontonin Desktop",
        posterUrl: String? = null,
        fallbackPosterUrl: String? = null
    ) {
        if (!enabled) return
        thread(isDaemon = true, name = "discord-ipc") {
            val largeAsset = resolveLargeImage(posterUrl, fallbackPosterUrl)
            synchronized(lock) {
                try {
                    val ch = ensureConnected() ?: return@synchronized
                    val pid = ProcessHandle.current().pid()
                    val payload = JSONObject().apply {
                        put("cmd", "SET_ACTIVITY")
                        put("nonce", System.currentTimeMillis().toString())
                        put(
                            "args",
                            JSONObject().apply {
                                put("pid", pid)
                                put(
                                    "activity",
                                    JSONObject().apply {
                                        put("details", details)
                                        put("state", title.take(120))
                                        if (!largeAsset.isNullOrBlank()) {
                                            put(
                                                "assets",
                                                JSONObject()
                                                    .put("large_image", largeAsset)
                                                    .put("large_text", title.take(120))
                                            )
                                        }
                                        put(
                                            "timestamps",
                                            JSONObject().put("start", System.currentTimeMillis() / 1000L)
                                        )
                                    }
                                )
                            }
                        )
                    }
                    sendPacket(ch, 1, payload.toString())
                } catch (_: Throwable) {
                    closeLocked()
                }
            }
        }
    }

    fun clear() {
        thread(isDaemon = true, name = "discord-ipc-clear") {
            synchronized(lock) {
                val ch = channel ?: return@synchronized
                try {
                    val payload = JSONObject().apply {
                        put("cmd", "SET_ACTIVITY")
                        put("nonce", System.currentTimeMillis().toString())
                        put("args", JSONObject().put("pid", ProcessHandle.current().pid()))
                    }
                    sendPacket(ch, 1, payload.toString())
                } catch (_: Throwable) {
                    closeLocked()
                }
            }
        }
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) clear()
    }

    fun isDiscordSocketPresent(): Boolean = findSocketPath() != null

    private fun ensureConnected(): SocketChannel? {
        channel?.let { if (it.isOpen) return it }
        val path = findSocketPath() ?: return null
        return try {
            val ch = SocketChannel.open(StandardProtocolFamily.UNIX)
            ch.connect(UnixDomainSocketAddress.of(path))
            val handshake = JSONObject().put("v", 1).put("client_id", APP_ID)
            sendPacket(ch, 0, handshake.toString())
            channel = ch
            ch
        } catch (_: Throwable) {
            null
        }
    }

    private fun sendPacket(ch: SocketChannel, opCode: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(8 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(opCode)
        buf.putInt(bytes.size)
        buf.put(bytes)
        buf.flip()
        while (buf.hasRemaining()) ch.write(buf)
    }

    private fun closeLocked() {
        try { channel?.close() } catch (_: Throwable) {}
        channel = null
    }
}
