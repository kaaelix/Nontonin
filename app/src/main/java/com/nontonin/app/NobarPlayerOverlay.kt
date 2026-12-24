package com.nontonin.app

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.random.Random

class NobarPlayerOverlay(
    private val activity: Activity,
    private val root: FrameLayout,
    val code: String,
    val myName: String,
    val myClientId: String,
    initialIsHost: Boolean,
    private val onApplyRemoteSync: (action: String, byName: String, playing: Boolean, targetPosMs: Long, media: NobarMedia?, seq: Long, playAt: Long) -> Unit,
    private val onStatusPill: (String) -> Unit,
    private val onLeaveRoom: () -> Unit,
    private val onControlChanged: (canControl: Boolean) -> Unit = {},
    private val onHostBufferingChanged: (hostBuffering: Boolean, hostName: String) -> Unit = { _, _ -> }
) {
    private val handler = Handler(Looper.getMainLooper())
    private val chatMessages = mutableListOf<NobarChatMessage>()
    private var members: List<NobarMember> = emptyList()
    private var controlMode: String = NobarClient.MODE_HOST
    private var isHost: Boolean = initialIsHost
    private var isConnected: Boolean = false
    private var drawerOpen: Boolean = false
    private var unreadCount: Int = 0

    val session: NobarSession
    private val reusedLobbySession: Boolean
    private val overlayListener: NobarListener
    private var explicitLeaveGroup: Boolean = false

    private val emojiLayer: FrameLayout
    private val pillBtn: LinearLayout
    private val pillDot: View
    private val pillText: TextView
    private val drawerBackdrop: View
    private val drawer: LinearLayout
    private val membersLine: TextView
    private val modeBtn: TextView
    private val lockHintLine: TextView
    private val chatScroll: ScrollView
    private val chatList: LinearLayout
    private val chatInput: EditText

    val canControl: Boolean get() = session.canControl

    init {
        fun dp(v: Int) = UiStyle.dp(activity, v)

        emojiLayer = FrameLayout(activity).apply {
            isClickable = false
            isFocusable = false
            elevation = dp(48).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        pillDot = View(activity).apply {
            visibility = View.GONE
        }
        pillText = TextView(activity).apply {
            text = "Chat · $code"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = UiStyle.fontBody(activity, 600)
            letterSpacing = 0.02f
        }
        pillBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            elevation = dp(42).toFloat()
            setPadding(dp(13), dp(7), dp(13), dp(7))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(16)
                marginEnd = dp(18)
            }
            addView(pillDot)
            addView(pillText)
            setOnClickListener {
                NetflixMotion.bounceClick(this) { toggleDrawer() }
            }
        }
        NetflixMotion.attachTvFocus(
            pillBtn,
            UiStyle.roundedBox(activity, "#E6141416", "#3A3A40", 99, 1),
            UiStyle.roundedBox(activity, "#25252A", "#FFFFFF", 99, 2),
            scale = 1.05f
        )

        drawerBackdrop = View(activity).apply {
            visibility = View.GONE
            isClickable = true
            elevation = dp(44).toFloat()
            setBackgroundColor(Color.parseColor("#66000000"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { closeDrawer() }
        }

        val drawerWidth = if (UiStyle.isTv(activity)) dp(330) else dp(290)
        drawer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
            elevation = dp(46).toFloat()
            background = UiStyle.roundedBox(activity, "#FC121218", "#33FFFFFF", 14, 1)
            setPadding(dp(14), dp(14), dp(14), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                drawerWidth,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END
            ).apply {
                topMargin = dp(12)
                bottomMargin = dp(12)
                marginEnd = dp(12)
            }
        }

        // Header
        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val codeTitle = TextView(activity).apply {
            text = "NOBAR · $code"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = android.graphics.Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val copyBtn = miniBtn("Link", "#27272C") {
            NobarDialog.copyJoinLink(activity, code)
        }
        val closeBtn = miniBtn("Tutup", "#27272C") { closeDrawer() }
        hdr.addView(codeTitle)
        hdr.addView(copyBtn)
        hdr.addView(View(activity).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        hdr.addView(closeBtn)
        drawer.addView(hdr)

        // Control mode row
        modeBtn = TextView(activity).apply {
            textSize = 11.5f
            setTextColor(Color.WHITE)
            typeface = UiStyle.fontBody(activity, 700)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                if (!isHost) {
                    Toast.makeText(activity, "Hanya host yang bisa mengubah mode", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val next = if (controlMode == NobarClient.MODE_HOST) NobarClient.MODE_ALL else NobarClient.MODE_HOST
                session.sendSetMode(next)
            }
        }
        NetflixMotion.attachTvFocus(
            modeBtn,
            UiStyle.roundedBox(activity, "#23232C", "#44FFFFFF", 8, 1),
            UiStyle.roundedBox(activity, "#E50914", "#FFFFFF", 8, 2),
            scale = 1.02f
        )
        drawer.addView(modeBtn)

        lockHintLine = TextView(activity).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#D4D4DC"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        drawer.addView(lockHintLine)

        // Members summary
        membersLine = TextView(activity).apply {
            text = "Anggota: menghubungkan…"
            setTextColor(Color.parseColor("#B4B4BE"))
            textSize = 11.5f
            setPadding(0, dp(8), 0, dp(8))
        }
        drawer.addView(membersLine)

        // Divider
        drawer.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#26FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        // Live Chat list
        chatList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        chatScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(chatList)
        }
        drawer.addView(chatScroll)

        // Emoji quick reaction row — clean neutral Netflix-dark chips
        val emojiRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(8))
        }
        for (em in NobarClient.EMOJIS) {
            val tv = TextView(activity).apply {
                text = em
                textSize = 17f
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(0, dp(6), 0, dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(3)
                }
                setOnClickListener {
                    NetflixMotion.bounceClick(this) {
                        // Instant 0ms local visual feedback + broadcast to everyone else
                        spawnFloatingEmoji(em)
                        session.sendReaction(em)
                    }
                }
            }
            NetflixMotion.attachTvFocus(
                tv,
                UiStyle.roundedBox(activity, "#1E1E24", "#2E2E34", 6, 1),
                UiStyle.roundedBox(activity, "#2F2F36", "#FFFFFF", 6, 1),
                scale = 1.12f
            )
            emojiRow.addView(tv)
        }
        drawer.addView(emojiRow)

        // Chat input row
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chatInput = EditText(activity).apply {
            hint = "Tulis pesan..."
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#5F5F68"))
            textSize = 12.5f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            background = UiStyle.roundedBox(activity, "#101012", "#2F2F36", 6, 1)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    submitChat()
                    true
                } else false
            }
        }
        val sendBtn = miniBtn("Kirim", "#FFFFFF") { submitChat() }.apply {
            setTextColor(Color.BLACK)
        }
        inputRow.addView(chatInput)
        inputRow.addView(sendBtn)
        drawer.addView(inputRow)

        // Leave room button
        val leaveBtn = TextView(activity).apply {
            text = "Keluar Grup"
            setTextColor(Color.parseColor("#F87171"))
            textSize = 12f
            gravity = Gravity.CENTER
            typeface = UiStyle.fontBody(activity, 600)
            setPadding(dp(8), dp(8), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            setOnClickListener {
                explicitLeaveGroup = true
                if (reusedLobbySession) NobarLobbyManager.leave()
                close()
                onLeaveRoom()
            }
        }
        NetflixMotion.attachTvFocus(
            leaveBtn,
            UiStyle.roundedBox(activity, "#232328", "#2E2E34", 6, 1),
            UiStyle.roundedBox(activity, "#2F2F36", "#FFFFFF", 6, 2),
            scale = 1.03f
        )
        drawer.addView(leaveBtn)

        root.addView(emojiLayer)
        root.addView(pillBtn)
        root.addView(drawerBackdrop)
        root.addView(drawer)
        UiStyle.applyCutoutMargins(pillBtn, 0, dp(14), dp(16), 0)
        refreshUi()

        overlayListener = object : NobarListener {
            override fun onConnected(welcome: NobarWelcome) {
                handler.post {
                    isConnected = true
                    isHost = welcome.isHost
                    controlMode = welcome.controlMode
                    members = welcome.members
                    chatMessages.clear()
                    chatMessages.addAll(welcome.chat)
                    renderChat()
                    refreshUi()
                    onControlChanged(canControl)
                    if (!welcome.isHost) {
                        val target = welcome.playback.estimatedPositionMs(session.serverTimeOffsetMs)
                        val action = if (welcome.playback.playing) "play" else "pause"
                        onApplyRemoteSync(action, "Host", welcome.playback.playing, target, welcome.media, welcome.playback.seq, welcome.playback.playAt)
                    } else {
                        val srvEmpty = welcome.media.link.isBlank() && welcome.media.serverUrls.isEmpty()
                        if (srvEmpty) {
                            onApplyRemoteSync("host_seed_media", "Host", false, 0L, null, 0L, 0L)
                        }
                        onStatusPill("Grup $code terhubung")
                    }
                }
            }

            override fun onMembers(hostId: String, members: List<NobarMember>) {
                handler.post {
                    val prevIds = this@NobarPlayerOverlay.members.associateBy { it.id }
                    val newIds = members.associateBy { it.id }
                    val joined = members.filter { it.id !in prevIds && it.id != myClientId }
                    val left = this@NobarPlayerOverlay.members.filter { it.id !in newIds && it.id != myClientId }
                    isHost = hostId == myClientId
                    this@NobarPlayerOverlay.members = members
                    refreshUi()
                    onControlChanged(canControl)
                    if (joined.isNotEmpty()) onStatusPill("${joined.first().name} bergabung")
                    else if (left.isNotEmpty()) onStatusPill("${left.first().name} keluar")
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
                if (byId == myClientId && action != "prepare" && action != "play_at") return
                handler.post {
                    val target = playback.estimatedPositionMs(session.serverTimeOffsetMs)
                    onApplyRemoteSync(action, byName, playback.playing, target, media, playback.seq, playback.playAt)
                }
            }

            override fun onChat(message: NobarChatMessage) {
                handler.post {
                    chatMessages.add(message)
                    if (chatMessages.size > 60) chatMessages.removeAt(0)
                    if (!drawerOpen && message.fromId != myClientId) {
                        unreadCount++
                        onStatusPill("${message.fromName}: ${message.text.take(36)}")
                    }
                    renderChat()
                    refreshUi()
                }
            }

            override fun onReaction(emoji: String, fromId: String, fromName: String) {
                // Local user already spawned optimistically at 0ms on click
                if (fromId == myClientId) return
                handler.post { spawnFloatingEmoji(emoji) }
            }

            override fun onModeChanged(controlMode: String, by: String) {
                handler.post {
                    this@NobarPlayerOverlay.controlMode = controlMode
                    refreshUi()
                    onControlChanged(canControl)
                    val label = if (controlMode == NobarClient.MODE_ALL) "Semua anggota boleh kontrol" else "Hanya host yang kontrol"
                    onStatusPill("$by: $label")
                }
            }

            override fun onBuffering(
                fromId: String,
                fromName: String,
                isHostBuffering: Boolean,
                buffering: Boolean,
                bufferingNames: List<String>
            ) {
                handler.post {
                    val bufSet = bufferingNames.toSet()
                    members = members.map { m ->
                        val isBuf = if (m.id == fromId) buffering else m.name in bufSet
                        m.copy(buffering = isBuf)
                    }
                    refreshUi()
                    if (isHostBuffering && fromId != myClientId) {
                        onHostBufferingChanged(buffering, fromName)
                    } else if (buffering && fromId != myClientId) {
                        onStatusPill("$fromName buffering...")
                    }
                }
            }

            override fun onError(message: String) {
                handler.post { onStatusPill(message) }
            }

            override fun onDisconnected(reason: String, willReconnect: Boolean) {
                handler.post {
                    isConnected = false
                    refreshUi()
                    if (willReconnect) onStatusPill("Menyambung ulang...")
                    else onStatusPill("Koneksi berakhir: $reason")
                }
            }
        }

        // Reuse the single Lobby WebSocket session (-50% connections & Cloudflare quota!)
        val existing = if (NobarLobbyManager.isActive && NobarLobbyManager.code == code) NobarLobbyManager.session else null
        if (existing != null) {
            reusedLobbySession = true
            session = existing
            isConnected = NobarLobbyManager.connected
            isHost = NobarLobbyManager.isHost
            controlMode = NobarLobbyManager.controlMode
            members = NobarLobbyManager.members
            chatMessages.clear()
            chatMessages.addAll(NobarLobbyManager.chat)
            existing.addListener(overlayListener)
            renderChat()
            refreshUi()
            onControlChanged(canControl)
            if (isHost && isConnected) {
                val cm = NobarLobbyManager.currentMedia
                if (cm == null) {
                    handler.post { onApplyRemoteSync("host_seed_media", "Host", false, 0L, null, 0L, 0L) }
                }
            }
            existing.reconnectNow()
        } else {
            reusedLobbySession = false
            session = NobarSession(code, myName, myClientId, overlayListener)
            session.connect()
        }
    }

    private fun miniBtn(label: String, bgHex: String, onClick: () -> Unit): TextView {
        val dp = { v: Int -> UiStyle.dp(activity, v) }
        return TextView(activity).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = UiStyle.fontBody(activity, 700)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(activity, bgHex, "#00000000", 8, 1),
                UiStyle.roundedBox(activity, bgHex, "#FFFFFF", 8, 2),
                scale = 1.05f
            )
        }
    }

    private fun submitChat() {
        val txt = chatInput.text?.toString()?.trim().orEmpty()
        if (txt.isEmpty()) return
        session.sendChat(txt)
        chatInput.setText("")
    }

    private fun refreshUi() {
        val count = members.size.coerceAtLeast(if (isConnected) 1 else 0)
        val unreadSuffix = if (unreadCount > 0) " · +$unreadCount" else ""
        val connSuffix = if (!isConnected) " (memuat)" else ""
        pillText.text = "Chat · $code · $count$unreadSuffix$connSuffix"
        val names = members.joinToString(", ") { m ->
            val role = if (m.isHost) " (Host)" else ""
            val buf = if (m.buffering) " (buffer)" else ""
            "${m.name}$role$buf"
        }
        membersLine.text = if (names.isBlank()) "Anggota: $count" else "Anggota ($count): $names"
        val modeLabel = if (controlMode == NobarClient.MODE_ALL) "Semua anggota" else "Host saja"
        modeBtn.text = if (isHost) "Kontrol: $modeLabel (ubah)" else "Kontrol: $modeLabel"
        lockHintLine.text = when {
            isHost -> "Kamu host — kontrol penuh"
            controlMode == NobarClient.MODE_ALL -> "Semua anggota dapat mengontrol pemutaran"
            else -> "Kontrol mengikuti host"
        }
    }

    private fun renderChat() {
        val dp = { v: Int -> UiStyle.dp(activity, v) }
        chatList.removeAllViews()
        if (chatMessages.isEmpty()) {
            chatList.addView(TextView(activity).apply {
                text = "Belum ada pesan."
                setTextColor(Color.parseColor("#6B6B74"))
                textSize = 12f
                setPadding(dp(2), dp(6), dp(2), dp(6))
            })
            return
        }
        for (m in chatMessages) {
            val tv = TextView(activity).apply {
                val role = if (m.isHost) " (Host)" else ""
                text = "${m.fromName}$role: ${m.text}"
                setTextColor(if (m.fromId == myClientId) Color.WHITE else Color.parseColor("#CFCFD6"))
                textSize = 12f
                setPadding(dp(2), dp(3), dp(2), dp(3))
            }
            chatList.addView(tv)
        }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun spawnFloatingEmoji(emoji: String) {
        val w = emojiLayer.width.takeIf { it > 0 } ?: root.width.coerceAtLeast(600)
        val h = emojiLayer.height.takeIf { it > 0 } ?: root.height.coerceAtLeast(400)
        // Spawn on the visible left area when drawer is open so emojis are never hidden underneath!
        val startX = if (drawerOpen) {
            (w * (0.14f + Random.nextFloat() * 0.34f)).toInt()
        } else {
            (w * (0.62f + Random.nextFloat() * 0.24f)).toInt()
        }
        val tv = TextView(activity).apply {
            text = emoji
            textSize = 30f + Random.nextFloat() * 8f
            alpha = 0.95f
            elevation = UiStyle.dp(activity, 49).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                leftMargin = startX
                topMargin = (h * 0.72f).toInt()
            }
        }
        emojiLayer.bringToFront()
        emojiLayer.addView(tv)
        tv.animate()
            .translationY(-h * 0.52f)
            .translationX((Random.nextFloat() - 0.5f) * 70f)
            .alpha(0f)
            .setDuration(2000L)
            .withEndAction {
                try { emojiLayer.removeView(tv) } catch (_: Throwable) {}
            }
            .start()
    }

    fun toggleDrawer() {
        if (drawerOpen) closeDrawer() else openDrawer()
    }

    fun openDrawer() {
        drawerOpen = true
        unreadCount = 0
        refreshUi()
        pillBtn.visibility = View.GONE
        drawerBackdrop.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE
        bringToFront()
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        if (UiStyle.isTv(activity)) chatInput.post { chatInput.requestFocus() }
    }

    fun closeDrawer() {
        drawerOpen = false
        pillBtn.visibility = View.VISIBLE
        drawerBackdrop.visibility = View.GONE
        drawer.visibility = View.GONE
        bringToFront()
    }

    fun bringToFront() {
        try {
            if (drawerOpen) {
                drawerBackdrop.bringToFront()
                drawer.bringToFront()
            } else {
                pillBtn.bringToFront()
            }
            // Keep floating emoji layer above drawer so reactions are always visible
            emojiLayer.bringToFront()
        } catch (_: Throwable) {}
    }

    fun isTouchingNobarUi(ev: android.view.MotionEvent): Boolean {
        if (drawerOpen) return true
        if (pillBtn.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        pillBtn.getLocationOnScreen(loc)
        val x = ev.rawX
        val y = ev.rawY
        val pad = UiStyle.dp(activity, 10)
        return x >= loc[0] - pad && x <= loc[0] + pillBtn.width + pad &&
            y >= loc[1] - pad && y <= loc[1] + pillBtn.height + pad
    }

    fun isDrawerOpen(): Boolean = drawerOpen

    fun sendSync(action: String, playing: Boolean, positionMs: Long, media: NobarMedia? = null) {
        if (!canControl) return
        session.sendSync(action, playing, positionMs, media)
    }

    fun isExplicitLeaveGroup(): Boolean = explicitLeaveGroup

    fun close() {
        if (reusedLobbySession) {
            try { session.removeListener(overlayListener) } catch (_: Throwable) {}
        } else {
            try { session.close() } catch (_: Throwable) {}
        }
        try {
            (emojiLayer.parent as? ViewGroup)?.removeView(emojiLayer)
            (pillBtn.parent as? ViewGroup)?.removeView(pillBtn)
            (drawerBackdrop.parent as? ViewGroup)?.removeView(drawerBackdrop)
            (drawer.parent as? ViewGroup)?.removeView(drawer)
        } catch (_: Throwable) {}
    }
}
