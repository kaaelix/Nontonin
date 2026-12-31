package com.nontonin.app

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

object NobarDialog {
    const val EXTRA_NOBAR_CODE = "nobarCode"
    const val EXTRA_NOBAR_NAME = "nobarName"
    const val EXTRA_NOBAR_CLIENT_ID = "nobarClientId"
    const val EXTRA_NOBAR_IS_HOST = "nobarIsHost"

    private const val PREFS = "nontonin_nobar"
    private const val KEY_NAME = "nickname"
    private const val KEY_CLIENT_ID = "client_id"

    private val mainHandler = Handler(Looper.getMainLooper())

    fun savedName(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_NAME, "")?.trim().orEmpty()
    }

    fun saveName(ctx: Context, name: String) {
        val clean = name.trim().take(24)
        if (clean.isNotEmpty()) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_NAME, clean).apply()
        }
    }

    fun clientId(ctx: Context): String {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_CLIENT_ID, "")?.trim().orEmpty()
        if (existing.length >= 8) return existing
        val created = NobarClient.randomClientId()
        prefs.edit().putString(KEY_CLIENT_ID, created).apply()
        return created
    }

    fun copyText(ctx: Context, label: String, value: String, toast: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, value))
            Toast.makeText(ctx, toast, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {}
    }

    fun copyCode(ctx: Context, code: String) {
        copyText(ctx, "Kode Nobar", code, "Kode $code disalin")
    }

    fun copyJoinLink(ctx: Context, code: String) {
        val url = NobarClient.joinUrl(code)
        copyText(ctx, "Link Nobar", url, "Link undangan disalin")
    }

    /**
     * Handle incoming deep links:
     *   nontonin://nobar/XXXXXX
     *   https://nontonin.sera.ai.id/nobar/join/XXXXXX
     */
    fun handleDeepLink(activity: Activity, uri: Uri?) {
        if (uri == null) return
        val raw = uri.toString()
        if (!raw.contains("nobar", ignoreCase = true)) return
        val code = NobarClient.normalizeCode(raw)
        if (code.length != 6) return
        val nick = savedName(activity).ifBlank { "Tamu" }
        val cid = clientId(activity)
        Toast.makeText(activity, "Membuka grup $code...", Toast.LENGTH_SHORT).show()
        Lk21Client.executor.execute {
            val res = NobarClient.fetchRoomInfo(code)
            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                res.onSuccess { info ->
                    NobarLobbyManager.startGroup(
                        code = info.code,
                        myName = nick,
                        myClientId = cid,
                        initialIsHost = info.hostId == cid,
                        initialControlMode = info.controlMode
                    )
                    val hasMedia = info.media.link.isNotBlank() || info.media.serverUrls.isNotEmpty()
                    if (hasMedia) {
                        launchFromRoomInfo(activity, info, nick, cid)
                    } else {
                        showLobbyDialog(activity)
                    }
                }.onFailure { err ->
                    Toast.makeText(activity, err.message ?: "Grup tidak ditemukan", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /**
     * Clean Netflix-dark Hub: Buat Grup (tanpa pilih film dulu) atau Gabung Grup (kode/link).
     */
    fun showHubDialog(activity: Activity, initialTab: Int = 0, pendingMedia: NobarMedia? = null, pendingPosMs: Long = 0L, onMediaLaunched: () -> Unit = {}) {
        if (NobarLobbyManager.isActive) {
            if (pendingMedia != null && NobarLobbyManager.canControl) {
                NobarLobbyManager.selectMediaAndLaunch(activity, pendingMedia, pendingPosMs, onLaunched = onMediaLaunched)
            } else {
                showLobbyDialog(activity)
            }
            return
        }
        fun dp(v: Int) = UiStyle.dp(activity, v)
        val dialog = buildBaseDialog(activity)
        val card = buildCard(activity)
        val cid = clientId(activity)
        var tab = initialTab // 0 = Buat Grup, 1 = Gabung Grup
        var mode = NobarClient.MODE_HOST
        var loadedInfo: NobarRoomInfo? = null

        card.addView(TextView(activity).apply {
            text = "Nobar"
            setTextColor(Color.WHITE)
            textSize = 21f
            typeface = UiStyle.fontBody(activity, 700)
        })
        card.addView(TextView(activity).apply {
            text = "Buat grup dulu, lalu pilih film bersama."
            setTextColor(Color.parseColor("#9C9CA5"))
            textSize = 13f
            setPadding(0, dp(3), 0, dp(16))
        })

        // Segmented tabs
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            background = UiStyle.roundedBox(activity, "#101012", "#2A2A30", 8, 1)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val createPanel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val joinPanel = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }

        lateinit var tabCreate: TextView
        lateinit var tabJoin: TextView
        fun refreshTabs() {
            val isCreate = tab == 0
            tabCreate.setTextColor(if (isCreate) Color.BLACK else Color.parseColor("#B3B3BC"))
            tabCreate.background = UiStyle.roundedBox(activity, if (isCreate) "#FFFFFF" else "#00000000", "#00000000", 6, 0)
            tabJoin.setTextColor(if (!isCreate) Color.BLACK else Color.parseColor("#B3B3BC"))
            tabJoin.background = UiStyle.roundedBox(activity, if (!isCreate) "#FFFFFF" else "#00000000", "#00000000", 6, 0)
            createPanel.visibility = if (isCreate) View.VISIBLE else View.GONE
            joinPanel.visibility = if (!isCreate) View.VISIBLE else View.GONE
        }
        tabCreate = TextView(activity).apply {
            text = "Buat Grup"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = UiStyle.fontBody(activity, 700)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { tab = 0; refreshTabs() }
        }
        tabJoin = TextView(activity).apply {
            text = "Gabung Grup"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = UiStyle.fontBody(activity, 700)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { tab = 1; refreshTabs() }
        }
        tabBar.addView(tabCreate)
        tabBar.addView(tabJoin)
        card.addView(tabBar)

        // --- TAB 0: Buat Grup (tanpa film dulu) ---
        createPanel.addView(label(activity, "NAMA"))
        val hostNameInput = buildInput(activity, "Nama tampilan", savedName(activity).ifBlank { "Host" })
        createPanel.addView(hostNameInput)
        createPanel.addView(spaceH(activity, dp(14)))
        createPanel.addView(label(activity, "KONTROL PEMUTARAN"))

        val modeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        lateinit var modeHostBtn: TextView
        lateinit var modeAllBtn: TextView
        fun refreshMode() {
            val h = mode == NobarClient.MODE_HOST
            modeHostBtn.setTextColor(if (h) Color.WHITE else Color.parseColor("#9C9CA5"))
            modeHostBtn.background = UiStyle.roundedBox(activity, if (h) "#2A2A30" else "#121215", if (h) "#FFFFFF" else "#2E2E34", 6, 1)
            modeAllBtn.setTextColor(if (!h) Color.WHITE else Color.parseColor("#9C9CA5"))
            modeAllBtn.background = UiStyle.roundedBox(activity, if (!h) "#2A2A30" else "#121215", if (!h) "#FFFFFF" else "#2E2E34", 6, 1)
        }
        modeHostBtn = TextView(activity).apply {
            text = "Host saja"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = UiStyle.fontBody(activity, 600)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
            setOnClickListener { mode = NobarClient.MODE_HOST; refreshMode() }
        }
        modeAllBtn = TextView(activity).apply {
            text = "Semua anggota"
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = UiStyle.fontBody(activity, 600)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { mode = NobarClient.MODE_ALL; refreshMode() }
        }
        refreshMode()
        modeRow.addView(modeHostBtn)
        modeRow.addView(modeAllBtn)
        createPanel.addView(modeRow)

        val createErr = TextView(activity).apply {
            setTextColor(Color.parseColor("#F87171"))
            textSize = 12f
            visibility = View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        createPanel.addView(createErr)

        val createActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        val createSpin = ProgressBar(activity).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
        }
        val cancelBtn1 = buildBtn(activity, "Tutup", "#25252A", "#FFFFFF") { dialog.dismiss() }
        lateinit var doCreateBtn: TextView
        doCreateBtn = buildBtn(activity, "Buat Grup", "#FFFFFF", "#000000") {
            val nick = hostNameInput.text?.toString()?.trim().orEmpty().ifBlank { "Host" }
            saveName(activity, nick)
            createErr.visibility = View.GONE
            createSpin.visibility = View.VISIBLE
            doCreateBtn.isEnabled = false
            doCreateBtn.alpha = 0.6f
            Lk21Client.executor.execute {
                val res = NobarClient.createRoom(
                    hostName = nick,
                    controlMode = mode,
                    media = pendingMedia,
                    positionMs = pendingPosMs,
                    hostId = cid
                )
                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return@post
                    createSpin.visibility = View.GONE
                    doCreateBtn.isEnabled = true
                    doCreateBtn.alpha = 1f
                    res.onSuccess { created ->
                        dialog.dismiss()
                        NobarLobbyManager.startGroup(
                            code = created.code,
                            myName = nick,
                            myClientId = cid,
                            initialIsHost = true,
                            initialControlMode = created.controlMode
                        )
                        if (pendingMedia != null) {
                            NobarLobbyManager.selectMediaAndLaunch(activity, pendingMedia, pendingPosMs, onLaunched = onMediaLaunched)
                        } else {
                            showLobbyDialog(activity)
                        }
                    }.onFailure { err ->
                        createErr.text = err.message ?: "Gagal membuat grup"
                        createErr.visibility = View.VISIBLE
                    }
                }
            }
        }
        createActions.addView(createSpin)
        createActions.addView(cancelBtn1)
        createActions.addView(spaceW(activity, dp(8)))
        createActions.addView(doCreateBtn)
        createPanel.addView(createActions)

        // --- TAB 1: Gabung Grup (kode atau link redirect) ---
        joinPanel.addView(label(activity, "KODE ATAU LINK UNDANGAN"))
        val codeInput = buildInput(activity, "9WFMWR atau tempel link", "").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            typeface = Typeface.MONOSPACE
        }
        joinPanel.addView(codeInput)
        joinPanel.addView(spaceH(activity, dp(12)))
        joinPanel.addView(label(activity, "NAMA"))
        val guestNameInput = buildInput(activity, "Nama tampilan", savedName(activity).ifBlank { "Tamu" })
        joinPanel.addView(guestNameInput)

        val previewCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = UiStyle.roundedBox(activity, "#101012", "#2F2F36", 8, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val previewTitle = TextView(activity).apply {
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = UiStyle.fontBody(activity, 700)
        }
        val previewMeta = TextView(activity).apply {
            setTextColor(Color.parseColor("#9C9CA5"))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        }
        previewCard.addView(previewTitle)
        previewCard.addView(previewMeta)
        joinPanel.addView(previewCard)

        val joinErr = TextView(activity).apply {
            setTextColor(Color.parseColor("#F87171"))
            textSize = 12f
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        joinPanel.addView(joinErr)

        val joinActions = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) }
        }
        val joinSpin = ProgressBar(activity).apply {
            visibility = View.GONE
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(10) }
        }
        val cancelBtn2 = buildBtn(activity, "Tutup", "#25252A", "#FFFFFF") { dialog.dismiss() }
        lateinit var doJoinBtn: TextView
        doJoinBtn = buildBtn(activity, "Lanjut", "#FFFFFF", "#000000") {
            val nick = guestNameInput.text?.toString()?.trim().orEmpty().ifBlank { "Tamu" }
            saveName(activity, nick)
            val code = NobarClient.normalizeCode(codeInput.text?.toString().orEmpty())
            val existing = loadedInfo
            if (existing != null && existing.code == code) {
                dialog.dismiss()
                NobarLobbyManager.startGroup(
                    code = existing.code,
                    myName = nick,
                    myClientId = cid,
                    initialIsHost = existing.hostId == cid,
                    initialControlMode = existing.controlMode
                )
                val hasMedia = existing.media.link.isNotBlank() || existing.media.serverUrls.isNotEmpty()
                if (hasMedia) {
                    launchFromRoomInfo(activity, existing, nick, cid)
                } else {
                    showLobbyDialog(activity)
                }
                return@buildBtn
            }
            if (code.length != 6) {
                joinErr.text = "Masukkan kode 6 karakter atau link undangan valid."
                joinErr.visibility = View.VISIBLE
                return@buildBtn
            }
            joinErr.visibility = View.GONE
            previewCard.visibility = View.GONE
            joinSpin.visibility = View.VISIBLE
            doJoinBtn.isEnabled = false
            doJoinBtn.alpha = 0.6f
            Lk21Client.executor.execute {
                val res = NobarClient.fetchRoomInfo(code)
                mainHandler.post {
                    if (activity.isFinishing || activity.isDestroyed || !dialog.isShowing) return@post
                    joinSpin.visibility = View.GONE
                    doJoinBtn.isEnabled = true
                    doJoinBtn.alpha = 1f
                    res.onSuccess { info ->
                        loadedInfo = info
                        val hasMedia = info.media.link.isNotBlank() || info.media.serverUrls.isNotEmpty()
                        previewTitle.text = if (hasMedia) info.media.title else "Menunggu host memilih film"
                        val modeTxt = if (info.controlMode == NobarClient.MODE_ALL) "Semua kontrol" else "Host saja"
                        previewMeta.text = "Host: ${info.hostName}  ·  ${info.memberCount} anggota  ·  $modeTxt"
                        previewCard.visibility = View.VISIBLE
                        doJoinBtn.text = "Masuk Grup"
                    }.onFailure { err ->
                        joinErr.text = err.message ?: "Grup tidak ditemukan"
                        joinErr.visibility = View.VISIBLE
                    }
                }
            }
        }
        joinActions.addView(joinSpin)
        joinActions.addView(cancelBtn2)
        joinActions.addView(spaceW(activity, dp(8)))
        joinActions.addView(doJoinBtn)
        joinPanel.addView(joinActions)

        card.addView(createPanel)
        card.addView(joinPanel)
        refreshTabs()

        dialog.setContentView(wrapCard(card))
        dialog.show()
        if (tab == 0) doCreateBtn.post { doCreateBtn.requestFocus() } else codeInput.post { codeInput.requestFocus() }
    }

    /**
     * Clean Lobby Sheet: shows group code, redirect link, members, live chat,
     * and mode toggle before/while picking a movie.
     */
    fun showLobbyDialog(activity: Activity) {
        if (!NobarLobbyManager.isActive) return
        fun dp(v: Int) = UiStyle.dp(activity, v)
        val dialog = buildBaseDialog(activity)
        val card = buildCard(activity)
        val code = NobarLobbyManager.code

        val hdr = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(activity).apply {
            text = "Grup Nobar"
            setTextColor(Color.parseColor("#9C9CA5"))
            textSize = 11.5f
            letterSpacing = 0.08f
            typeface = UiStyle.fontBody(activity, 700)
        })
        titleCol.addView(TextView(activity).apply {
            text = code
            setTextColor(Color.WHITE)
            textSize = 26f
            letterSpacing = 0.2f
            typeface = Typeface.MONOSPACE
        })
        val copyLinkBtn = buildBtn(activity, "Salin Link", "#27272C", "#FFFFFF") {
            copyJoinLink(activity, code)
        }
        val copyCodeBtn = buildBtn(activity, "Kode", "#27272C", "#FFFFFF") {
            copyCode(activity, code)
        }
        hdr.addView(titleCol)
        hdr.addView(copyLinkBtn)
        hdr.addView(spaceW(activity, dp(6)))
        hdr.addView(copyCodeBtn)
        card.addView(hdr)

        val statusTv = TextView(activity).apply {
            setTextColor(Color.parseColor("#B3B3BC"))
            textSize = 12.5f
            setPadding(0, dp(10), 0, dp(4))
        }
        card.addView(statusTv)

        val modeBtn = TextView(activity).apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            typeface = UiStyle.fontBody(activity, 600)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = UiStyle.roundedBox(activity, "#101012", "#2F2F36", 6, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
            setOnClickListener {
                if (NobarLobbyManager.isHost) {
                    NobarLobbyManager.toggleMode()
                } else {
                    Toast.makeText(activity, "Hanya host yang dapat mengubah mode", Toast.LENGTH_SHORT).show()
                }
            }
        }
        card.addView(modeBtn)

        val membersTv = TextView(activity).apply {
            setTextColor(Color.parseColor("#9C9CA5"))
            textSize = 12f
            setPadding(0, dp(10), 0, dp(8))
        }
        card.addView(membersTv)

        card.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#2A2A30"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        val chatList = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val chatScroll = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(140))
            addView(chatList)
        }
        card.addView(chatScroll)

        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val chatInput = buildInput(activity, "Tulis pesan...", "").apply {
            imeOptions = EditorInfo.IME_ACTION_SEND
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val sendAction = {
            val txt = chatInput.text?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                NobarLobbyManager.sendChat(txt)
                chatInput.setText("")
            }
        }
        chatInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEND) { sendAction(); true } else false
        }
        inputRow.addView(chatInput)
        inputRow.addView(buildBtn(activity, "Kirim", "#27272C", "#FFFFFF") { sendAction() })
        card.addView(inputRow)

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val leaveBtn = buildBtn(activity, "Keluar Grup", "#25252A", "#F87171") {
            NobarLobbyManager.leave()
            dialog.dismiss()
        }
        val browseBtn = buildBtn(activity, if (NobarLobbyManager.isHost) "Pilih Film" else "Tutup", "#FFFFFF", "#000000") {
            dialog.dismiss()
        }
        footer.addView(leaveBtn)
        footer.addView(spaceW(activity, dp(8)))
        footer.addView(browseBtn)
        card.addView(footer)

        var dialogClosed = false
        fun refresh() {
            if (dialogClosed || activity.isFinishing || activity.isDestroyed) return
            val cm = NobarLobbyManager.currentMedia
            val stateTxt = when {
                !NobarLobbyManager.connected -> "Menghubungkan..."
                cm != null -> "Sedang dipilih: ${cm.title}"
                NobarLobbyManager.isHost -> "Silakan pilih film dari beranda."
                else -> "Menunggu host memilih film."
            }
            statusTv.text = stateTxt
            val modeLabel = if (NobarLobbyManager.controlMode == NobarClient.MODE_ALL) "Semua anggota" else "Host saja"
            modeBtn.text = if (NobarLobbyManager.isHost) "Kontrol: $modeLabel  (ketuk untuk ubah)" else "Kontrol: $modeLabel"
            val mList = NobarLobbyManager.members
            val shownCount = mList.size.coerceAtLeast(1)
            val names = if (mList.isEmpty()) {
                "${NobarLobbyManager.myName.ifBlank { "Host" }}${if (NobarLobbyManager.isHost) " (Host)" else ""} (menghubungkan...)"
            } else {
                mList.joinToString(", ") { if (it.isHost) "${it.name} (Host)" else it.name }
            }
            membersTv.text = "Anggota ($shownCount): $names"

            chatList.removeAllViews()
            if (NobarLobbyManager.chat.isEmpty()) {
                chatList.addView(TextView(activity).apply {
                    text = "Belum ada pesan."
                    setTextColor(Color.parseColor("#6B6B74"))
                    textSize = 12f
                    setPadding(0, dp(4), 0, dp(4))
                })
            } else {
                for (m in NobarLobbyManager.chat) {
                    chatList.addView(TextView(activity).apply {
                        text = "${m.fromName}: ${m.text}"
                        setTextColor(if (m.fromId == NobarLobbyManager.myClientId) Color.WHITE else Color.parseColor("#CFCFD6"))
                        textSize = 12.5f
                        setPadding(0, dp(2), 0, dp(2))
                    })
                }
            }
            chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
        }
        val stateListener: () -> Unit = {
            mainHandler.post { refresh() }
        }
        NobarLobbyManager.addStateListener(stateListener)
        dialog.setOnDismissListener {
            dialogClosed = true
            NobarLobbyManager.removeStateListener(stateListener)
        }

        // Render initial state BEFORE and AFTER show() so Lobby is NEVER blank!
        NobarLobbyManager.reconnectIfNeeded()
        dialog.setContentView(wrapCard(card))
        refresh()
        dialog.show()
        refresh()
        browseBtn.post { browseBtn.requestFocus() }
    }

    fun launchFromRoomInfo(
        activity: Activity,
        info: NobarRoomInfo,
        name: String,
        clientId: String,
        useStagedEpisodes: Boolean = false,
        episodeIndex: Int = 0
    ) {
        val m = info.media
        val startPos = info.playback.estimatedPositionMs(info.serverTime - System.currentTimeMillis())

        if (m.serverUrls.isNotEmpty()) {
            val intent = Intent(activity, PlayerActivity::class.java).apply {
                putExtra("title", m.episodeTitle.ifBlank { m.title })
                putExtra("mediaLink", m.link)
                putExtra("mediaTitle", m.title)
                putExtra("thumbnail", m.poster)
                putExtra("isSeries", m.isSeries)
                putExtra("seasonKey", m.season)
                putExtra("episodeNo", m.episode.toIntOrNull() ?: 0)
                putExtra("episodeTitle", m.episodeTitle)
                putExtra("resumePositionMs", startPos)
                if (useStagedEpisodes) {
                    putExtra("useStagedEpisodes", true)
                    putExtra("episodeIndex", episodeIndex)
                }
                putStringArrayListExtra("serverNames", ArrayList(m.serverNames.ifEmpty { m.serverUrls.indices.map { "Server ${it + 1}" } }))
                putStringArrayListExtra("serverUrls", ArrayList(m.serverUrls))
                putStringArrayListExtra("serverReferers", ArrayList(m.serverUrls.map { "" }))
                putExtra("serverIndex", m.serverIndex.coerceIn(0, m.serverUrls.lastIndex))
                putExtra(EXTRA_NOBAR_CODE, info.code)
                putExtra(EXTRA_NOBAR_NAME, name)
                putExtra(EXTRA_NOBAR_CLIENT_ID, clientId)
                putExtra(EXTRA_NOBAR_IS_HOST, info.hostId == clientId)
            }
            activity.startActivity(intent)
            return
        }

        if (m.link.isBlank()) {
            showLobbyDialog(activity)
            return
        }

        Toast.makeText(activity, "Memuat ${m.title}...", Toast.LENGTH_SHORT).show()
        Lk21Client.executor.execute {
            val detail = try { Lk21Client.fetchDetail(m.link) } catch (_: Throwable) { null }
            val players = mutableListOf<PlayerServer>()
            var epTitle = m.episodeTitle
            var epNo = m.episode.toIntOrNull() ?: 0
            var epUrl = ""
            var seasonEps: List<EpisodeItem> = emptyList()
            var targetIdx = 0
            if (detail != null) {
                if (detail.isSeries && detail.seasons.isNotEmpty()) {
                    val eps = detail.seasons.entries.firstOrNull { (k, _) ->
                        m.season.isBlank() || k.contains(m.season, true)
                    }?.value ?: detail.seasons.values.first()
                    seasonEps = eps
                    val foundIdx = eps.indexOfFirst {
                        (epNo > 0 && it.episodeNo == epNo) || (m.episodeTitle.isNotBlank() && it.title == m.episodeTitle)
                    }
                    targetIdx = if (foundIdx >= 0) foundIdx else 0
                    val ep = eps.getOrNull(targetIdx)
                    if (ep != null) {
                        epTitle = ep.title
                        epNo = ep.episodeNo
                        epUrl = ep.url
                        players.addAll(Lk21Client.fetchEpisodePlayers(ep.url))
                    }
                }
                if (players.isEmpty()) players.addAll(detail.players)
            }
            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (players.isEmpty()) {
                    Toast.makeText(activity, "Gagal memuat server untuk grup ini", Toast.LENGTH_LONG).show()
                    return@post
                }
                if (seasonEps.isNotEmpty()) {
                    PlayerActivity.stageEpisodes(m.link, seasonEps)
                }
                val intent = Intent(activity, PlayerActivity::class.java).apply {
                    putExtra("title", epTitle.ifBlank { detail?.title ?: m.title })
                    putExtra("mediaLink", m.link)
                    putExtra("mediaTitle", detail?.title ?: m.title)
                    putExtra("thumbnail", detail?.poster ?: m.poster)
                    putExtra("isSeries", detail?.isSeries ?: m.isSeries)
                    putExtra("seasonKey", m.season)
                    putExtra("episodeNo", epNo)
                    putExtra("episodeTitle", epTitle)
                    putExtra("episodeUrl", epUrl)
                    putExtra("resumePositionMs", startPos)
                    if (seasonEps.isNotEmpty()) {
                        putExtra("useStagedEpisodes", true)
                        putExtra("episodeIndex", targetIdx)
                    }
                    putStringArrayListExtra("serverNames", ArrayList(players.map { it.name }))
                    putStringArrayListExtra("serverUrls", ArrayList(players.map { it.embedUrl }))
                    putStringArrayListExtra("serverReferers", ArrayList(players.map { it.referer }))
                    putExtra("serverIndex", m.serverIndex.coerceIn(0, players.lastIndex))
                    putExtra(EXTRA_NOBAR_CODE, info.code)
                    putExtra(EXTRA_NOBAR_NAME, name)
                    putExtra(EXTRA_NOBAR_CLIENT_ID, clientId)
                    putExtra(EXTRA_NOBAR_IS_HOST, info.hostId == clientId)
                }
                activity.startActivity(intent)
            }
        }
    }

    private fun buildBaseDialog(activity: Activity): Dialog = Dialog(activity).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(false)
        window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun buildCard(activity: Activity): LinearLayout {
        val dp = { v: Int -> UiStyle.dp(activity, v) }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = false
            background = UiStyle.roundedBox(activity, "#F7161619", "#2E2E34", 12, 1)
            setPadding(dp(22), dp(20), dp(22), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                if (UiStyle.isTv(activity)) dp(460) else dp(350),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
    }

    private fun wrapCard(card: LinearLayout): FrameLayout = FrameLayout(card.context).apply {
        setBackgroundColor(Color.parseColor("#B8000000"))
        addView(card)
    }

    private fun label(activity: Activity, text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(Color.parseColor("#8A8A94"))
        textSize = 11f
        letterSpacing = 0.08f
        typeface = UiStyle.fontBody(activity, 600)
    }

    private fun buildInput(activity: Activity, hint: String, value: String): EditText {
        val dp = { v: Int -> UiStyle.dp(activity, v) }
        return EditText(activity).apply {
            this.hint = hint
            setText(value)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#5F5F68"))
            textSize = 14f
            isSingleLine = true
            background = UiStyle.roundedBox(activity, "#101012", "#2F2F36", 6, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
    }

    private fun buildBtn(
        activity: Activity,
        text: String,
        bgHex: String,
        fgHex: String,
        onClick: () -> Unit
    ): TextView {
        val dp = { v: Int -> UiStyle.dp(activity, v) }
        return TextView(activity).apply {
            this.text = text
            setTextColor(Color.parseColor(fgHex))
            textSize = 13f
            typeface = UiStyle.fontBody(activity, 700)
            setPadding(dp(15), dp(9), dp(15), dp(9))
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(activity, bgHex, "#00000000", 6, 1),
                UiStyle.roundedBox(activity, bgHex, "#FFFFFF", 6, 2),
                scale = 1.04f
            )
        }
    }

    private fun spaceW(ctx: Context, w: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(w, 1) }
    private fun spaceH(ctx: Context, h: Int) = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(1, h) }
}
