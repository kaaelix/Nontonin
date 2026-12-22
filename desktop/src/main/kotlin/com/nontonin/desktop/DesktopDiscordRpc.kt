package com.nontonin.desktop

import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Lightweight native Discord Desktop IPC Rich Presence client (no WebView or token needed!).
 * Safely no-ops if Discord Desktop isn't running locally.
 */
object DesktopDiscordRpc {
    private const val APP_ID = "1319999999999999999" // Placeholder — replace with real Discord Application ID if desired
    private val lock = Any()
    @Volatile private var channel: SocketChannel? = null
    @Volatile private var enabled = false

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

    fun updateWatching(title: String, details: String = "Nontonin Desktop") {
        if (!enabled) return
        thread(isDaemon = true, name = "discord-ipc") {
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
