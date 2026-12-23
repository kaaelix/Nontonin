package com.nontonin.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private lateinit var cacheValueView: TextView
    private var discordAccountsContainer: LinearLayout? = null
    private var discordStatusView: TextView? = null
    private var checkingUpdate = false
    private var activeDownload: AppUpdater.DownloadHandle? = null
    private var pendingInstallFile: java.io.File? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DohNetwork.init(this)
        Lk21Client.init(this)
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        if (::cacheValueView.isInitialized) {
            cacheValueView.text = formatBytes(PosterLoader.cacheSizeBytes(this))
        }
        refreshDiscordAccountsUi()
        DiscordPresenceClient.onStatusChanged = { msg ->
            runOnUiThread { discordStatusView?.text = "Status: $msg" }
        }
        discordStatusView?.text = "Status: ${DiscordPresenceClient.lastStatusText}"
        val pending = pendingInstallFile
        if (pending != null && pending.isFile && packageManager.canRequestPackageInstalls()) {
            pendingInstallFile = null
            try {
                AppUpdater.installApk(this, pending)
            } catch (e: Exception) {
                Toast.makeText(this, "Install failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onDestroy() {
        DiscordPresenceClient.onStatusChanged = null
        activeDownload?.cancel()
        activeDownload = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun buildUi() {
        val isTv = UiStyle.isTv(this)
        val padH = if (isTv) dp(32) else dp(16)
        val padV = if (isTv) dp(24) else dp(12)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.BG))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, dp(32))
        }
        UiStyle.applySafeInsets(this, root, padH, padV, padH, dp(32))

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }
        val backBtn = UiStyle.circleIconButton(
            this,
            R.drawable.ic_back,
            fillHex = UiStyle.SURFACE,
            strokeHex = UiStyle.BORDER,
            tintHex = UiStyle.INK,
            sizeDp = 36,
            iconSizeDp = 18
        ) { finish() }.apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(12)
        }
        val titleView = TextView(this).apply {
            text = "Pengaturan"
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = UiStyle.fontDisplayBold(this@SettingsActivity)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val verName = AppUpdater.currentVersion(this)
        val verPill = TextView(this).apply {
            text = "Nontonin v$verName"
            setTextColor(Color.parseColor(UiStyle.ACCENT_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = UiStyle.fontMono(this@SettingsActivity, bold = true)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = UiStyle.roundedBox(this@SettingsActivity, UiStyle.SURFACE, UiStyle.BORDER, 99, 1)
        }
        header.addView(backBtn)
        header.addView(titleView)
        header.addView(verPill)
        root.addView(header)

        // 1. Pemutaran
        addSection(root, "PEMUTARAN") { box ->
            val servers = arrayOf("P2P", "CAST", "HYDRAX")
            addValueRow(box, "Server Utama", null, AppSettings.preferredServer(this), false) { v ->
                val cur = AppSettings.preferredServer(this)
                showChoiceDialog("Server Utama", servers, servers.indexOf(cur).coerceAtLeast(0)) { chosen ->
                    AppSettings.setPreferredServer(this, chosen)
                    v.text = chosen
                }
            }
            addDivider(box)

            val speedVals = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
            val speedLabels = arrayOf("0.75x", "1.0x", "1.25x", "1.5x", "2.0x")
            val curSpeed = AppSettings.defaultSpeed(this)
            val curSpeedIdx = speedVals.indices.minByOrNull { kotlin.math.abs(speedVals[it] - curSpeed) } ?: 1
            addValueRow(box, "Kecepatan Default", null, speedLabels[curSpeedIdx], false) { v ->
                val idxNow = speedVals.indices.minByOrNull { kotlin.math.abs(speedVals[it] - AppSettings.defaultSpeed(this)) } ?: 1
                showChoiceDialog("Kecepatan Default", speedLabels, idxNow) { chosen ->
                    val i = speedLabels.indexOf(chosen).coerceAtLeast(1)
                    AppSettings.setDefaultSpeed(this, speedVals[i])
                    v.text = chosen
                }
            }
            addDivider(box)

            addToggleRow(
                box,
                "Putar Trailer di Banner",
                "Putar otomatis di halaman utama",
                AppSettings.heroVideoBgEnabled(this)
            ) { AppSettings.setHeroVideoBgEnabled(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Suara Trailer",
                "Aktifkan audio trailer banner",
                AppSettings.heroTrailerAudioOn(this)
            ) { AppSettings.setHeroTrailerAudioOn(this, it) }
            addDivider(box)

            val tmdbStatus = if (AppSettings.tmdbApiKey(this).isBlank()) "Default" else "Kustom"
            addValueRow(
                box,
                "Kunci Metadata",
                "Opsional (otomatis jika kosong)",
                tmdbStatus,
                false
            ) { v ->
                showTextInputDialog(
                    "Kunci Metadata",
                    "Kosongkan untuk pakai server bawaan",
                    AppSettings.tmdbApiKey(this)
                ) { next ->
                    AppSettings.setTmdbApiKey(this, next)
                    v.text = if (AppSettings.tmdbApiKey(this).isBlank()) "Default" else "Kustom"
                }
            }
            addDivider(box)

            addToggleRow(
                box,
                "Otomatis Landscape",
                "Putar langsung layar penuh",
                AppSettings.autoLandscapeOnPlay(this)
            ) { AppSettings.setAutoLandscapeOnPlay(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Auto-Next Episode",
                "Lanjut episode berikutnya (5 detik)",
                AppSettings.autoNextEpisode(this)
            ) { AppSettings.setAutoNextEpisode(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Ingat Posisi Tonton",
                "Lanjutkan dari detik terakhir",
                AppSettings.rememberResumePosition(this)
            ) { AppSettings.setRememberResumePosition(this, it) }
        }

        // 2. Kontrol Player
        addSection(root, "KONTROL PLAYER") { box ->
            addToggleRow(
                box,
                "Gestur Geser Layar",
                "Kiri kecerahan · Kanan volume",
                AppSettings.swipeGesturesEnabled(this)
            ) { AppSettings.setSwipeGesturesEnabled(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Ketuk 2× untuk Jeda",
                "Cegah jeda tidak sengaja",
                AppSettings.doubleTapCenterPause(this)
            ) { AppSettings.setDoubleTapCenterPause(this, it) }
            addDivider(box)

            val steps = intArrayOf(5, 10, 15, 30)
            val stepLabels = arrayOf("5 dtk", "10 dtk", "15 dtk", "30 dtk")
            val curStep = AppSettings.seekStepSeconds(this)
            val stepIdx = steps.indexOf(curStep).let { if (it >= 0) it else 1 }
            addValueRow(box, "Lompat Waktu", null, stepLabels[stepIdx], false) { v ->
                val cur = AppSettings.seekStepSeconds(this)
                val idxNow = steps.indexOf(cur).let { if (it >= 0) it else 1 }
                showChoiceDialog("Lompat Waktu", stepLabels, idxNow) { chosen ->
                    val i = stepLabels.indexOf(chosen).coerceAtLeast(1)
                    AppSettings.setSeekStepSeconds(this, steps[i])
                    v.text = chosen
                }
            }
        }

        // 3. Iklan & Jaringan
        addSection(root, "IKLAN & JARINGAN") { box ->
            addToggleRow(
                box,
                "Blokir Popup & Redirect",
                "Cegah tab baru dan link keluar",
                AppSettings.strictPopupShield(this)
            ) { AppSettings.setStrictPopupShield(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Blokir Domain Iklan",
                "Blokir host iklan dan pelacak",
                AppSettings.blockAdHosts(this)
            ) { AppSettings.setBlockAdHosts(this, it) }
            addDivider(box)

            val dohKeys = arrayOf(
                DohNetwork.PROVIDER_ADGUARD,
                DohNetwork.PROVIDER_GOOGLE,
                DohNetwork.PROVIDER_OFF
            )
            val dohLabels = arrayOf("AdGuard (dns.adguard.com)", "Google (8.8.8.8)", "Mati (DNS Sistem)")
            val curDohIdx = dohKeys.indexOf(AppSettings.dohProvider(this)).coerceAtLeast(0)
            addValueRow(
                box,
                "DNS-over-HTTPS (DoH)",
                "Lewati blokir DNS ISP",
                dohLabels[curDohIdx],
                false
            ) { v ->
                val idxNow = dohKeys.indexOf(AppSettings.dohProvider(this)).coerceAtLeast(0)
                showChoiceDialog("DNS-over-HTTPS (DoH)", dohLabels, idxNow) { chosen ->
                    val i = dohLabels.indexOf(chosen).coerceAtLeast(0)
                    val key = dohKeys[i]
                    AppSettings.setDohProvider(this, key)
                    DohNetwork.configure(key, AppSettings.dohProxyWebStreams(this))
                    Lk21Client.clearCache()
                    v.text = chosen
                    Toast.makeText(this, "DNS: $chosen", Toast.LENGTH_SHORT).show()
                }
            }
            addDivider(box)

            addToggleRow(
                box,
                "Proxy Stream via DoH",
                "Pakai DoH untuk embed dan video",
                AppSettings.dohProxyWebStreams(this)
            ) { enabled ->
                AppSettings.setDohProxyWebStreams(this, enabled)
                DohNetwork.configure(AppSettings.dohProvider(this), enabled)
            }
        }

        // 4. Beranda & Pencarian
        addSection(root, "BERANDA & PENCARIAN") { box ->
            addToggleRow(
                box,
                "Saran Pencarian",
                "Tampilkan hasil saat mengetik",
                AppSettings.liveSearchSuggestions(this)
            ) { AppSettings.setLiveSearchSuggestions(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Baris Lanjutkan Menonton",
                "Tampilkan di bagian atas beranda",
                AppSettings.showContinueWatching(this)
            ) { AppSettings.setShowContinueWatching(this, it) }
            addDivider(box)

            addToggleRow(
                box,
                "Simpan Riwayat Pencarian",
                "Tersimpan di perangkat",
                AppSettings.saveSearchHistory(this)
            ) { AppSettings.setSaveSearchHistory(this, it) }
        }

        // 5. Discord
        addSection(root, "DISCORD") { box ->
            addToggleRow(
                box,
                "Status Menonton",
                "Tampilkan status di akun Discord",
                DiscordAccountStore.isEnabled(this)
            ) { enabled ->
                DiscordAccountStore.setEnabled(this, enabled)
                if (!enabled) DiscordPresenceClient.clearPresence()
                refreshDiscordAccountsUi()
            }
            addDivider(box)

            addValueRow(
                box,
                "Login QR Code",
                "Scan dari aplikasi Discord di HP",
                "Masuk",
                true
            ) { _ ->
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(this, DiscordLoginActivity::class.java),
                    DiscordLoginActivity.RESULT_CONNECTED
                )
            }
            addDivider(box)

            addValueRow(
                box,
                "Tambah Token Manual",
                "Tempel token akun Discord",
                "Tambah",
                true
            ) { _ ->
                showManualDiscordTokenDialog()
            }
            addDivider(box)

            addValueRow(
                box,
                "App ID Discord",
                "Opsional, untuk gambar cover",
                DiscordAccountStore.getApplicationId(this),
                false
            ) { v ->
                showTextInputDialog(
                    "App ID Discord",
                    "Kosongkan untuk default (${DiscordAccountStore.DEFAULT_APPLICATION_ID})",
                    DiscordAccountStore.getApplicationId(this)
                ) { next ->
                    DiscordAccountStore.setApplicationId(this, next)
                    v.text = DiscordAccountStore.getApplicationId(this)
                }
            }
            addDivider(box)

            addValueRow(
                box,
                "Tes Status",
                "Kirim percobaan status menonton",
                "Tes",
                true
            ) { _ ->
                DiscordPresenceClient.updateWatching(
                    context = this,
                    title = "Dune: Part Two",
                    details = "Dune: Part Two",
                    playing = true,
                    positionMs = 60_000L,
                    durationMs = 2_400_000L,
                    posterUrl = "https://image.tmdb.org/t/p/w500/1E5baAaEse26fej7uHcjOgEE2t2.jpg",
                    stateLabel = "Movie",
                    isTest = true
                )
                Toast.makeText(this, "Mengirim tes status Discord…", Toast.LENGTH_SHORT).show()
            }
            addDivider(box)

            val statusTv = TextView(this).apply {
                text = "Status: ${DiscordPresenceClient.lastStatusText}"
                setTextColor(Color.parseColor("#46D369"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = UiStyle.fontMono(this@SettingsActivity)
                setPadding(dp(14), dp(8), dp(14), dp(6))
            }
            discordStatusView = statusTv
            box.addView(statusTv)
            addDivider(box)

            val accBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            discordAccountsContainer = accBox
            box.addView(accBox)
            refreshDiscordAccountsUi()
        }

        // 6. Penyimpanan & Info
        addSection(root, "PENYIMPANAN & INFO") { box ->
            cacheValueView = addValueRow(
                box,
                "Bersihkan Cache",
                null,
                formatBytes(PosterLoader.cacheSizeBytes(this)),
                false
            ) { v ->
                PosterLoader.clearCache(this)
                Lk21Client.clearCache()
                v.text = "0 B"
                Toast.makeText(this, "Cache dibersihkan", Toast.LENGTH_SHORT).show()
            }
            addDivider(box)

            addValueRow(box, "Hapus Riwayat", "Tonton & pencarian", "Hapus", true) { _ ->
                AlertDialog.Builder(this)
                    .setTitle("Hapus Riwayat")
                    .setMessage("Hapus semua riwayat tontonan dan pencarian dari perangkat ini?")
                    .setPositiveButton("Hapus") { _, _ ->
                        WatchHistoryStore.clear(this)
                        SearchHistoryStore.clear(this)
                        Toast.makeText(this, "Riwayat dihapus", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Batal", null)
                    .show()
            }
            addDivider(box)

            addValueRow(
                box,
                "Cek Pembaruan",
                "Unduh versi terbaru di aplikasi",
                "v$verName",
                true
            ) { v ->
                if (!checkingUpdate) {
                    runUpdateCheck(v)
                }
            }
            addDivider(box)

            addValueRow(box, "Tentang Aplikasi", "Info versi & kontrol", "v$verName", true) {
                startActivity(Intent(this, AboutActivity::class.java))
            }
        }

        // Footnote
        val footnote = TextView(this).apply {
            text = "Nontonin v$verName"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@SettingsActivity)
            setPadding(0, dp(10), 0, dp(8))
        }
        root.addView(footnote)

        scroll.addView(root)
        setContentView(scroll)
        UiStyle.applySafeInsets(this, root, padH, padV, padH, dp(32))
        NetflixMotion.animateStaggeredChildren(root)
    }

    private fun addSection(parent: LinearLayout, heading: String, populate: (LinearLayout) -> Unit) {
        val hdr = TextView(this).apply {
            text = heading
            setTextColor(Color.parseColor(UiStyle.ACCENT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = UiStyle.fontMono(this@SettingsActivity, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                bottomMargin = dp(6)
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            UiStyle.clipRounded(this, 14)
            background = UiStyle.roundedBox(this@SettingsActivity, UiStyle.SURFACE, UiStyle.BORDER, 14, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        populate(card)
        parent.addView(hdr)
        parent.addView(card)
    }

    private fun addDivider(box: LinearLayout) {
        box.addView(View(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.BORDER))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
            }
        })
    }

    private fun addToggleRow(
        box: LinearLayout,
        title: String,
        subtitle: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        var checked = initial
        val row = makeInteractiveRow()
        val txtCol = makeTextCol(title, subtitle)

        val switchTrack = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(24))
        }
        val knob = View(this).apply {
            background = UiStyle.roundedBox(this@SettingsActivity, UiStyle.CTA_WHITE, UiStyle.CTA_WHITE, 99, 0)
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(2)
            }
        }
        switchTrack.addView(knob)

        fun renderSwitch(animate: Boolean) {
            switchTrack.background = UiStyle.roundedBox(
                this,
                if (checked) UiStyle.ACCENT else "#27272D",
                if (checked) UiStyle.ACCENT else UiStyle.BORDER,
                99,
                1
            )
            val tx = if (checked) dp(20).toFloat() else 0f
            if (animate) {
                knob.animate().translationX(tx).setDuration(140L).start()
            } else {
                knob.translationX = tx
            }
        }
        renderSwitch(animate = false)

        row.setOnClickListener {
            checked = !checked
            renderSwitch(animate = true)
            onToggle(checked)
        }

        row.addView(txtCol)
        row.addView(switchTrack)
        box.addView(row)
    }

    private fun addValueRow(
        box: LinearLayout,
        title: String,
        subtitle: String?,
        valueText: String,
        crimsonValue: Boolean,
        onClick: (TextView) -> Unit
    ): TextView {
        val row = makeInteractiveRow()
        val txtCol = makeTextCol(title, subtitle)
        val valView = TextView(this).apply {
            text = valueText
            setTextColor(Color.parseColor(if (crimsonValue) UiStyle.ACCENT_BRIGHT else UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@SettingsActivity, bold = crimsonValue)
            setPadding(dp(8), 0, dp(4), 0)
        }
        val chev = UiStyle.iconView(
            this,
            R.drawable.ic_chevron_right,
            15,
            if (crimsonValue) UiStyle.ACCENT_BRIGHT else UiStyle.MUTED
        )
        row.setOnClickListener { onClick(valView) }
        row.addView(txtCol)
        row.addView(valView)
        row.addView(chev)
        box.addView(row)
        return valView
    }

    private fun makeInteractiveRow(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setOnFocusChangeListener { v, hasFocus ->
                v.setBackgroundColor(if (hasFocus) Color.parseColor(UiStyle.SURFACE_2) else Color.TRANSPARENT)
            }
        }
    }

    private fun makeTextCol(title: String, subtitle: String?): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@SettingsActivity).apply {
                text = title
                setTextColor(Color.parseColor(UiStyle.INK))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = UiStyle.fontBody(this@SettingsActivity, 600)
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(this@SettingsActivity).apply {
                    text = subtitle
                    setTextColor(Color.parseColor(UiStyle.MUTED))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    typeface = UiStyle.fontBody(this@SettingsActivity)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(2) }
                })
            }
        }
    }

    private fun runUpdateCheck(statusView: TextView) {
        val currentVer = AppUpdater.currentVersion(this)
        checkingUpdate = true
        statusView.text = "Checking..."
        AppUpdater.checkForUpdate(this) { result ->
            if (isFinishing || isDestroyed) return@checkForUpdate
            checkingUpdate = false
            result.onSuccess { info ->
                if (info.isNewer) {
                    statusView.text = "v${info.version}"
                    showUpdateAvailableDialog(info, statusView)
                } else {
                    statusView.text = "Up to date"
                    Toast.makeText(this, "Nontonin v$currentVer is up to date", Toast.LENGTH_SHORT).show()
                }
            }.onFailure { err ->
                statusView.text = "v$currentVer"
                Toast.makeText(
                    this,
                    err.message ?: "Failed to check for updates",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showUpdateAvailableDialog(info: AppUpdater.ReleaseInfo, statusView: TextView) {
        val sizeText = if (info.sizeBytes > 0L) " (${formatBytes(info.sizeBytes)})" else ""
        val notes = info.notes.ifBlank { "New release available." }
        AlertDialog.Builder(this)
            .setTitle("Update available: v${info.version}$sizeText")
            .setMessage(notes)
            .setPositiveButton("Download & Install") { _, _ ->
                startInAppDownload(info, statusView)
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun startInAppDownload(info: AppUpdater.ReleaseInfo, statusView: TextView) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val msgView = TextView(this).apply {
            text = "Preparing download..."
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(this@SettingsActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        wrap.addView(msgView)
        wrap.addView(bar)

        val dlg = AlertDialog.Builder(this)
            .setTitle("Downloading v${info.version}")
            .setView(wrap)
            .setCancelable(false)
            .setNegativeButton("Cancel") { d, _ ->
                activeDownload?.cancel()
                activeDownload = null
                d.dismiss()
            }
            .show()

        statusView.text = "Downloading..."
        activeDownload = AppUpdater.downloadApk(
            this,
            info,
            onProgress = { dl, total ->
                if (isFinishing || isDestroyed) return@downloadApk
                if (total > 0L) {
                    bar.isIndeterminate = false
                    val pct = ((dl * 100L) / total).toInt().coerceIn(0, 100)
                    bar.progress = pct
                    msgView.text = "${formatBytes(dl)} / ${formatBytes(total)} ($pct%)"
                } else {
                    bar.isIndeterminate = true
                    msgView.text = "Downloaded ${formatBytes(dl)}"
                }
            },
            onComplete = { res ->
                activeDownload = null
                if (isFinishing || isDestroyed) return@downloadApk
                if (dlg.isShowing) dlg.dismiss()
                res.onSuccess { file ->
                    statusView.text = "Install v${info.version}"
                    try {
                        val started = AppUpdater.installApk(this, file)
                        if (!started) {
                            pendingInstallFile = file
                            Toast.makeText(
                                this,
                                "Allow installs from Nontonin to continue",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    } catch (e: Exception) {
                        Toast.makeText(this, "Install failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { err ->
                    statusView.text = "v${info.version}"
                    val msg = if (err is InterruptedException) "Download cancelled"
                    else (err.message ?: "Download failed")
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }
        )
    }

    private fun showTextInputDialog(
        title: String,
        hint: String,
        current: String,
        onSave: (String) -> Unit
    ) {
        val input = EditText(this).apply {
            setText(current)
            this.hint = hint
            setSingleLine(true)
            setTextColor(Color.parseColor(UiStyle.INK))
            setHintTextColor(Color.parseColor(UiStyle.MUTED))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setPositiveButton("Simpan") { _, _ -> onSave(input.text?.toString() ?: "") }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showChoiceDialog(
        title: String,
        options: Array<String>,
        checkedIndex: Int,
        onChosen: (String) -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(options, checkedIndex) { dialog, which ->
                onChosen(options[which])
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun refreshDiscordAccountsUi() {
        val box = discordAccountsContainer ?: return
        box.removeAllViews()
        val accounts = DiscordAccountStore.listAccounts(this)
        if (accounts.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "No Discord accounts connected. Uses user token (ToS risk — secondary accounts recommended)."
                setTextColor(Color.parseColor(UiStyle.MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(dp(14), dp(10), dp(14), dp(12))
            })
            return
        }
        accounts.forEachIndexed { idx, acc ->
            if (idx > 0) addDivider(box)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
            }
            val txtCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            txtCol.addView(TextView(this).apply {
                text = "@${acc.username}"
                setTextColor(Color.parseColor(UiStyle.INK))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = UiStyle.fontBody(this@SettingsActivity, 700)
            })
            txtCol.addView(TextView(this).apply {
                text = if (acc.enabled) "${acc.displayName} · Active" else "${acc.displayName} · Paused"
                setTextColor(Color.parseColor(if (acc.enabled) "#46D369" else UiStyle.MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
            row.addView(txtCol)

            val toggleBtn = TextView(this).apply {
                text = if (acc.enabled) "ON" else "OFF"
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = UiStyle.fontBody(this@SettingsActivity, 700)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    val next = !acc.enabled
                    DiscordAccountStore.toggleAccount(this@SettingsActivity, acc.id, next)
                    if (!next) DiscordPresenceClient.clearPresence()
                    refreshDiscordAccountsUi()
                }
            }
            NetflixMotion.attachTvFocus(
                toggleBtn,
                UiStyle.roundedBox(this, if (acc.enabled) "#2E7D32" else "#2A2A32", "#44FFFFFF", 6, 1),
                UiStyle.roundedBox(this, if (acc.enabled) "#43A047" else "#3A3A44", "#FFFFFF", 6, 2),
                scale = 1.06f
            )
            row.addView(toggleBtn)

            val rmBtn = TextView(this).apply {
                text = "Remove"
                setTextColor(Color.parseColor("#FF8086"))
                textSize = 11f
                typeface = UiStyle.fontBody(this@SettingsActivity, 700)
                setPadding(dp(10), dp(5), dp(10), dp(5))
                setOnClickListener {
                    DiscordAccountStore.removeAccount(this@SettingsActivity, acc.id)
                    DiscordPresenceClient.clearPresence()
                    refreshDiscordAccountsUi()
                }
            }
            NetflixMotion.attachTvFocus(
                rmBtn,
                UiStyle.roundedBox(this, "#28E50914", "#55E50914", 6, 1),
                UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 6, 2),
                scale = 1.06f
            )
            row.addView(rmBtn)
            box.addView(row)
        }
        box.addView(TextView(this).apply {
            text = "Uses Discord user token (ToS risk). Secondary accounts recommended."
            setTextColor(Color.parseColor(UiStyle.MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(14), dp(2), dp(14), dp(10))
        })
    }

    private fun showManualDiscordTokenDialog() {
        val input = EditText(this).apply {
            hint = "Paste Discord user token"
            setSingleLine(true)
            setTextColor(Color.parseColor(UiStyle.INK))
            setHintTextColor(Color.parseColor(UiStyle.MUTED))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Add Discord Token")
            .setView(wrap)
            .setPositiveButton("Save") { _, _ ->
                val tok = DiscordAccountStore.sanitizeToken(input.text?.toString())
                if (tok.length < 20) {
                    Toast.makeText(this, "Invalid token", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                Toast.makeText(this, "Verifying Discord token…", Toast.LENGTH_SHORT).show()
                Lk21Client.executor.execute {
                    val profile = fetchDiscordProfile(tok)
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (profile == null) {
                            Toast.makeText(this, "Token rejected by Discord", Toast.LENGTH_SHORT).show()
                        } else {
                            DiscordAccountStore.addOrUpdate(this, profile.first, profile.second, tok)
                            DiscordAccountStore.setEnabled(this, true)
                            refreshDiscordAccountsUi()
                            Toast.makeText(this, "Connected as @${profile.first}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DiscordLoginActivity.RESULT_CONNECTED && resultCode == DiscordLoginActivity.RESULT_CONNECTED) {
            refreshDiscordAccountsUi()
        }
    }

    private fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
            else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
