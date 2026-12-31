package com.nontonin.app

import android.app.Activity
import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Process-wide active Nobar group lobby state so users can create/join a group
 * FIRST, browse movies freely, share the redirect link, and automatically jump
 * into PlayerActivity the moment the host picks a film.
 */
object NobarLobbyManager {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile var code: String = ""
        private set
    @Volatile var myName: String = ""
        private set
    @Volatile var myClientId: String = ""
        private set
    @Volatile var hostId: String = ""
        private set
    @Volatile var controlMode: String = NobarClient.MODE_HOST
        private set
    @Volatile var connected: Boolean = false
        private set
    @Volatile var currentMedia: NobarMedia? = null
        private set
    @Volatile var members: List<NobarMember> = emptyList()
        private set
    @Volatile var chat: List<NobarChatMessage> = emptyList()
        private set
    @Volatile var session: NobarSession? = null
        private set
    @Volatile var playerActive: Boolean = false
    @Volatile private var pendingChangeMedia: Pair<NobarMedia, Long>? = null
    private val pendingChats = java.util.concurrent.ConcurrentLinkedQueue<String>()
    private val stateListeners = CopyOnWriteArraySet<() -> Unit>()

    fun addStateListener(l: () -> Unit) {
        stateListeners.add(l)
    }

    fun removeStateListener(l: () -> Unit) {
        stateListeners.remove(l)
    }

    private fun notifyStateChanged() {
        onStateChanged?.invoke()
        for (l in stateListeners) {
            try { l() } catch (_: Throwable) {}
        }
    }

    val isActive: Boolean get() = code.length == 6 && session != null
    val isHost: Boolean get() = hostId.isNotEmpty() && hostId == myClientId
    val canControl: Boolean get() = controlMode == NobarClient.MODE_ALL || isHost
    val isLockedForGuest: Boolean get() = isActive && !canControl

    fun reconnectIfNeeded() {
        val s = session ?: return
        if (!s.isConnected) s.reconnectNow()
    }

    var onStateChanged: (() -> Unit)? = null
    var onMediaSelectedByHost: ((media: NobarMedia, playback: NobarPlayback, byName: String) -> Unit)? = null
    var onToast: ((String) -> Unit)? = null

    fun startGroup(
        code: String,
        myName: String,
        myClientId: String,
        initialIsHost: Boolean,
        initialControlMode: String = NobarClient.MODE_HOST
    ) {
        val clean = NobarClient.normalizeCode(code)
        if (clean.length != 6) return
        if (this.code == clean && this.myClientId == myClientId && session != null) {
            reconnectIfNeeded()
            notifyStateChanged()
            return
        }
        leave()
        this.code = clean
        this.myName = myName.trim().ifBlank { "Tamu" }
        this.myClientId = myClientId
        this.hostId = if (initialIsHost) myClientId else ""
        this.controlMode = initialControlMode
        this.connected = false
        this.members = emptyList()
        this.chat = emptyList()
        this.currentMedia = null

        val s = NobarSession(clean, this.myName, myClientId, object : NobarListener {
            override fun onConnected(welcome: NobarWelcome) {
                mainHandler.post {
                    connected = true
                    hostId = welcome.hostId
                    controlMode = welcome.controlMode
                    members = welcome.members
                    chat = welcome.chat
                    val m = welcome.media
                    val serverHasMedia = m.link.isNotBlank() || m.serverUrls.isNotEmpty()
                    val pending = pendingChangeMedia
                    if (pending != null && (welcome.isHost || welcome.controlMode == NobarClient.MODE_ALL)) {
                        pendingChangeMedia = null
                        currentMedia = pending.first
                        session?.sendSync("change_media", true, pending.second, pending.first)
                    } else {
                        currentMedia = if (serverHasMedia) m else null
                    }
                    // Flush any chat messages queued while reconnecting
                    while (true) {
                        val queued = pendingChats.poll() ?: break
                        session?.sendChat(queued)
                    }
                    notifyStateChanged()
                    val cm = currentMedia
                    if (!welcome.isHost && cm != null && !playerActive) {
                        onMediaSelectedByHost?.invoke(cm, welcome.playback, "Host")
                    }
                }
            }

            override fun onMembers(hostId: String, members: List<NobarMember>) {
                mainHandler.post {
                    this@NobarLobbyManager.hostId = hostId
                    this@NobarLobbyManager.members = members
                    notifyStateChanged()
                }
            }

            override fun onSync(
                action: String,
                byId: String,
                byName: String,
                playback: NobarPlayback,
                media: NobarMedia?,
                serverTime: Long
            ) {
                if (action == "stop_media") {
                    mainHandler.post {
                        currentMedia = null
                        pendingChangeMedia = null
                        notifyStateChanged()
                    }
                    return
                }
                if (action == "change_media" && media != null && (media.link.isNotBlank() || media.serverUrls.isNotEmpty())) {
                    mainHandler.post {
                        currentMedia = media
                        notifyStateChanged()
                        if (byId != myClientId && !playerActive) {
                            onMediaSelectedByHost?.invoke(media, playback, byName)
                        }
                    }
                }
            }

            override fun onChat(message: NobarChatMessage) {
                mainHandler.post {
                    chat = (chat + message).takeLast(60)
                    notifyStateChanged()
                }
            }

            override fun onModeChanged(controlMode: String, by: String) {
                mainHandler.post {
                    this@NobarLobbyManager.controlMode = controlMode
                    notifyStateChanged()
                }
            }

            override fun onDisconnected(reason: String, willReconnect: Boolean) {
                mainHandler.post {
                    connected = false
                    notifyStateChanged()
                }
            }

            override fun onError(message: String) {
                mainHandler.post { onToast?.invoke(message) }
            }
        })
        session = s
        s.connect()
        notifyStateChanged()
    }

    fun selectMediaAndLaunch(
        activity: Activity,
        media: NobarMedia,
        positionMs: Long = 0L,
        episodes: List<EpisodeItem> = emptyList(),
        episodeIndex: Int = 0,
        onLaunched: () -> Unit = {}
    ) {
        if (!isActive) return
        if (!canControl) {
            onToast?.invoke("Mode Host saja — hanya host yang dapat memilih film")
            return
        }
        reconnectIfNeeded()
        currentMedia = media
        val s = session
        if (s != null && s.isConnected) {
            pendingChangeMedia = null
            s.sendSync("change_media", true, positionMs, media)
        } else {
            // Queue so it flushes the instant WebSocket connects instead of silently dropping!
            pendingChangeMedia = media to positionMs
        }
        onStateChanged?.invoke()
        if (episodes.isNotEmpty() && media.link.isNotBlank()) {
            PlayerActivity.stageEpisodes(media.link, episodes)
        }
        val info = NobarRoomInfo(
            code = code,
            hostId = hostId,
            hostName = members.firstOrNull { it.isHost }?.name ?: myName,
            controlMode = controlMode,
            memberCount = members.size,
            media = media,
            playback = NobarPlayback(playing = true, positionMs = positionMs, updatedAt = System.currentTimeMillis(), seq = 0L),
            serverTime = System.currentTimeMillis()
        )
        NobarDialog.launchFromRoomInfo(
            activity = activity,
            info = info,
            name = myName,
            clientId = myClientId,
            useStagedEpisodes = episodes.isNotEmpty(),
            episodeIndex = episodeIndex
        )
        mainHandler.postDelayed({ onLaunched() }, 250L)
    }

    fun sendChat(text: String) {
        val clean = text.trim().take(240)
        if (clean.isEmpty()) return
        val s = session
        if (s != null && s.isConnected) {
            s.sendChat(clean)
        } else {
            pendingChats.add(clean)
            reconnectIfNeeded()
            onToast?.invoke("Menyambung ulang, pesan diantrekan...")
        }
    }

    fun toggleMode() {
        if (!isHost) return
        val next = if (controlMode == NobarClient.MODE_HOST) NobarClient.MODE_ALL else NobarClient.MODE_HOST
        session?.sendSetMode(next)
    }

    fun stopMediaByHost() {
        if (!isHost) return
        currentMedia = null
        pendingChangeMedia = null
        session?.sendSync("stop_media", false, 0L)
        notifyStateChanged()
    }

    fun leave() {
        try { session?.close() } catch (_: Throwable) {}
        session = null
        code = ""
        hostId = ""
        controlMode = NobarClient.MODE_HOST
        connected = false
        currentMedia = null
        pendingChangeMedia = null
        pendingChats.clear()
        members = emptyList()
        chat = emptyList()
        notifyStateChanged()
    }
}
