package com.nontonin.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class DetailActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var detail: MovieDetail? = null
    private var currentPlayers = emptyList<PlayerServer>()
    private var selectedServerIndex = 0
    private var selectedSeasonKey = ""
    private var selectedEpisodeIndex = 0
    private var loadedEpisodeUrl = ""

    private var mediaLink = ""
    private var mediaTitle = ""
    private var mediaThumb = ""
    private var savedRecord: WatchRecord? = null

    private lateinit var posterView: ImageView
    private lateinit var titleView: TextView
    private lateinit var tagsView: TextView
    private lateinit var favTopPill: LinearLayout
    private lateinit var favTopIcon: ImageView
    private lateinit var favTopText: TextView
    private lateinit var watchBtn: LinearLayout
    private lateinit var watchBtnText: TextView
    private lateinit var startOverBtn: LinearLayout
    private lateinit var watchlistSecBtn: LinearLayout
    private lateinit var watchlistSecIcon: ImageView
    private lateinit var watchlistSecText: TextView
    private lateinit var serverRow: LinearLayout
    private lateinit var seasonSection: LinearLayout
    private lateinit var seasonRow: LinearLayout
    private lateinit var episodeList: LinearLayout
    private lateinit var synopsisView: TextView
    private lateinit var detailsView: TextView
    private lateinit var loader: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DohNetwork.init(this)
        Lk21Client.init(this)
        PosterLoader.init(this)

        val uri = intent?.data
        mediaTitle = intent.getStringExtra("title") ?: uri?.getQueryParameter("title") ?: "Loading…"
        mediaLink = intent.getStringExtra("link") ?: uri?.getQueryParameter("link") ?: ""
        mediaThumb = intent.getStringExtra("thumbnail") ?: uri?.getQueryParameter("thumbnail") ?: ""
        val rating = intent.getStringExtra("rating") ?: uri?.getQueryParameter("rating") ?: ""
        val year = intent.getStringExtra("year") ?: uri?.getQueryParameter("year") ?: ""
        val quality = intent.getStringExtra("quality") ?: uri?.getQueryParameter("quality") ?: ""
        savedRecord = WatchHistoryStore.get(this, mediaLink)

        buildUi(
            mediaTitle,
            mediaThumb,
            listOfNotNull(
                year.takeIf { it.isNotBlank() },
                rating.takeIf { it.isNotBlank() },
                quality.takeIf { it.isNotBlank() }
            ).joinToString("  ·  ")
        )

        if (mediaLink.isNotBlank()) {
            loadDetail(mediaLink, mediaThumb)
        }
    }

    override fun onResume() {
        super.onResume()
        if (mediaLink.isBlank()) return
        savedRecord = WatchHistoryStore.get(this, mediaLink)
        detail?.let { syncStateWithHistory(it) }
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun buildUi(initTitle: String, initThumb: String, initTags: String) {
        val isTv = UiStyle.isTv(this)
        val wide = isTv || resources.configuration.screenWidthDp >= 680
        val padH = if (isTv) dp(36) else dp(16)
        val backdropH = if (wide) dp(300) else dp(264)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(UiStyle.BG))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        // Full-bleed Hero Backdrop fading cleanly into matte #0A0A0B
        val heroStage = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, backdropH)
        }
        posterView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor(UiStyle.SURFACE))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        PosterLoader.load(initThumb, posterView)

        val backdropFade = View(this).apply {
            background = UiStyle.verticalGradient("#550A0A0B", "#990A0A0B", "#FF0A0A0B")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, dp(12), padH, 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        val backBtn = UiStyle.circleIconButton(
            this,
            R.drawable.ic_back,
            fillHex = "#CC0A0A0B",
            strokeHex = UiStyle.BORDER,
            tintHex = UiStyle.INK,
            sizeDp = 36,
            iconSizeDp = 18
        ) { finish() }

        val topSpacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }

        favTopPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setPadding(dp(12), dp(7), dp(12), dp(7))
            UiStyle.attachPressScale(this)
            setOnClickListener { toggleFavorite() }
        }
        favTopIcon = UiStyle.iconView(this, R.drawable.ic_bookmark, 15, UiStyle.INK).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(6)
        }
        favTopText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = UiStyle.fontBody(this@DetailActivity, 600)
        }
        favTopPill.addView(favTopIcon)
        favTopPill.addView(favTopText)

        topOverlay.addView(backBtn)
        topOverlay.addView(topSpacer)
        topOverlay.addView(favTopPill)

        heroStage.addView(posterView)
        heroStage.addView(backdropFade)
        heroStage.addView(topOverlay)

        // Content Body
        val bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(padH, 0, padH, dp(28))
        }

        titleView = TextView(this).apply {
            text = initTitle
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (wide) 26f else 23f)
            typeface = UiStyle.fontDisplayBold(this@DetailActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }

        tagsView = TextView(this).apply {
            text = initTags
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@DetailActivity)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
                bottomMargin = dp(10)
            }
        }

        // Matte Badges Row
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        badgeRow.addView(makeMetaBadge("HD STREAM", highlight = false))
        badgeRow.addView(makeMetaBadge("AD-FREE SHIELD", highlight = false))
        loader = ProgressBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(8) }
        }
        badgeRow.addView(loader)

        // Full-width Crimson Primary Watch/Resume CTA
        watchBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            isEnabled = false
            alpha = 0.65f
            background = UiStyle.roundedBox(this@DetailActivity, UiStyle.ACCENT, UiStyle.ACCENT, 10, 1)
            UiStyle.attachPressScale(this)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46)).apply {
                bottomMargin = dp(10)
            }
            setOnFocusChangeListener { _, hasFocus ->
                background = UiStyle.roundedBox(
                    this@DetailActivity,
                    UiStyle.ACCENT,
                    if (hasFocus) UiStyle.CTA_WHITE else UiStyle.ACCENT,
                    10,
                    if (hasFocus) 2 else 1
                )
            }
            setOnClickListener { onPrimaryWatchClick(forceStartOver = false) }
        }
        val playIco = UiStyle.iconView(this, R.drawable.ic_play, 17, UiStyle.ACCENT_INK).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(8)
        }
        watchBtnText = TextView(this).apply {
            text = "Watch Now"
            setTextColor(Color.parseColor(UiStyle.ACCENT_INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = UiStyle.fontBody(this@DetailActivity, 700)
        }
        watchBtn.addView(playIco)
        watchBtn.addView(watchBtnText)

        // Secondary Row: Start Over + In Watchlist
        val secRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        startOverBtn = UiStyle.iconPillButton(
            this,
            R.drawable.ic_restart,
            "Start Over",
            UiStyle.SURFACE,
            UiStyle.BORDER,
            UiStyle.INK,
            iconSizeDp = 15,
            radiusDp = 9,
            padH = 12,
            padV = 9,
            textSizeSp = 12.5f
        ) {
            onPrimaryWatchClick(forceStartOver = true)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }

        watchlistSecBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(12), dp(9), dp(12), dp(9))
            UiStyle.attachPressScale(this)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { toggleFavorite() }
        }
        watchlistSecIcon = UiStyle.iconView(this, R.drawable.ic_plus, 15, UiStyle.INK_2).apply {
            (layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(6)
        }
        watchlistSecText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(this@DetailActivity, 600)
        }
        watchlistSecBtn.addView(watchlistSecIcon)
        watchlistSecBtn.addView(watchlistSecText)

        secRow.addView(startOverBtn)
        secRow.addView(watchlistSecBtn)

        // Stream Server Row
        val srvWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val srvLabel = TextView(this).apply {
            text = "STREAM SERVER"
            setTextColor(Color.parseColor(UiStyle.MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = UiStyle.fontMono(this@DetailActivity, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        }
        val srvScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        serverRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        srvScroll.addView(serverRow)
        srvWrap.addView(srvLabel)
        srvWrap.addView(srvScroll)

        synopsisView = TextView(this).apply {
            setTextColor(Color.parseColor(UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = UiStyle.fontBody(this@DetailActivity)
            setLineSpacing(dp(4).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        detailsView = TextView(this).apply {
            setTextColor(Color.parseColor(UiStyle.MUTED))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@DetailActivity)
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(18) }
        }

        // Episodes Section (Sleek Full-Width Episode Cards)
        seasonSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val epHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val epHeader = TextView(this).apply {
            text = "Episodes"
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = UiStyle.fontDisplayBold(this@DetailActivity)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val seasonScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        seasonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        seasonScroll.addView(seasonRow)
        epHeaderRow.addView(epHeader)
        epHeaderRow.addView(seasonScroll)

        episodeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        seasonSection.addView(epHeaderRow)
        seasonSection.addView(episodeList)

        bodyCol.addView(titleView)
        bodyCol.addView(tagsView)
        bodyCol.addView(badgeRow)
        bodyCol.addView(watchBtn)
        bodyCol.addView(secRow)
        bodyCol.addView(srvWrap)
        bodyCol.addView(synopsisView)
        bodyCol.addView(detailsView)
        bodyCol.addView(seasonSection)

        root.addView(heroStage)
        root.addView(bodyCol)
        scroll.addView(root)
        setContentView(scroll)

        UiStyle.applySafeInsets(this, topOverlay, padH, dp(12), padH, 0)
        UiStyle.applySafeInsets(this, bodyCol, padH, 0, padH, dp(28))
        syncFavoriteUi(FavoritesStore.isFavorite(this, mediaLink))
    }

    private fun makeMetaBadge(label: String, highlight: Boolean): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(if (highlight) UiStyle.ACCENT_BRIGHT else UiStyle.INK_2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            typeface = UiStyle.fontMono(this@DetailActivity, bold = true)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = UiStyle.roundedBox(
                this@DetailActivity,
                if (highlight) UiStyle.ACCENT_TINT else UiStyle.SURFACE,
                if (highlight) UiStyle.ACCENT else UiStyle.BORDER,
                99,
                1
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
    }

    private fun makeChipButton(label: String, selected: Boolean, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            isFocusable = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@DetailActivity, bold = true)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            minimumHeight = 0
            minHeight = 0
            val fill = if (selected) UiStyle.ACCENT_TINT else UiStyle.SURFACE
            val stroke = if (selected) UiStyle.ACCENT else UiStyle.BORDER
            val fg = if (selected) UiStyle.ACCENT_BRIGHT else UiStyle.INK_2
            setTextColor(Color.parseColor(fg))
            background = UiStyle.roundedBox(this@DetailActivity, fill, stroke, 7, 1)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnFocusChangeListener { _, hasFocus ->
                background = UiStyle.roundedBox(
                    this@DetailActivity,
                    if (hasFocus) UiStyle.ACCENT else fill,
                    if (hasFocus) UiStyle.CTA_WHITE else stroke,
                    7,
                    if (hasFocus) 2 else 1
                )
                setTextColor(Color.parseColor(if (hasFocus) UiStyle.ACCENT_INK else fg))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun syncFavoriteUi(isFav: Boolean) {
        favTopIcon.setImageResource(if (isFav) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
        favTopIcon.setColorFilter(Color.parseColor(if (isFav) UiStyle.ACCENT else UiStyle.INK))
        favTopText.text = if (isFav) "Saved" else "Save"
        favTopText.setTextColor(Color.parseColor(UiStyle.INK))
        favTopPill.background = UiStyle.roundedBox(
            this,
            if (isFav) "#EB2B0B0E" else "#CC0A0A0B",
            if (isFav) UiStyle.ACCENT else UiStyle.BORDER,
            99,
            1
        )

        watchlistSecIcon.setImageResource(if (isFav) R.drawable.ic_check else R.drawable.ic_plus)
        val fg = if (isFav) UiStyle.ACCENT_BRIGHT else UiStyle.INK_2
        watchlistSecIcon.setColorFilter(Color.parseColor(fg))
        watchlistSecText.setTextColor(Color.parseColor(fg))
        watchlistSecText.text = if (isFav) "In Watchlist" else "My List"
        watchlistSecBtn.background = UiStyle.roundedBox(
            this,
            if (isFav) UiStyle.ACCENT_TINT else UiStyle.SURFACE,
            if (isFav) UiStyle.ACCENT else UiStyle.BORDER,
            9,
            1
        )
    }

    private fun loadDetail(url: String, fallbackThumb: String) {
        Lk21Client.executor.execute {
            val d = Lk21Client.fetchDetail(url)
            handler.post {
                loader.visibility = View.GONE
                if (d == null) {
                    Toast.makeText(this, "Failed to load movie details", Toast.LENGTH_SHORT).show()
                    return@post
                }
                detail = d
                mediaTitle = d.title
                d.poster?.takeIf { it.isNotBlank() }?.let { mediaThumb = it }
                titleView.text = d.title
                if (d.tags.isNotBlank()) tagsView.text = d.tags
                if (!d.poster.isNullOrBlank() && fallbackThumb.isBlank()) {
                    PosterLoader.load(d.poster, posterView)
                }
                synopsisView.text = d.synopsis
                detailsView.text = d.details
                detailsView.visibility = if (d.details.isBlank()) View.GONE else View.VISIBLE
                currentPlayers = d.players
                loadedEpisodeUrl = d.seasons.values.firstOrNull()?.firstOrNull()?.url ?: ""

                val rec = if (AppSettings.rememberResumePosition(this)) savedRecord else null
                val prefSrv = AppSettings.preferredServer(this)
                selectedServerIndex = if (rec != null && rec.serverIndex in currentPlayers.indices) {
                    rec.serverIndex
                } else {
                    val prefIdx = currentPlayers.indexOfFirst { it.name.contains(prefSrv, ignoreCase = true) }
                    if (prefIdx >= 0) prefIdx else 0
                }
                renderServers()
                syncStateWithHistory(d)

                if (currentPlayers.isNotEmpty()) {
                    watchBtn.isEnabled = true
                    watchBtn.alpha = 1f
                    watchBtn.requestFocus()
                }
            }
        }
    }

    private fun syncStateWithHistory(d: MovieDetail) {
        val rec = if (AppSettings.rememberResumePosition(this)) savedRecord else null
        if (d.seasons.isNotEmpty()) {
            val targetSeason = rec?.season?.takeIf { d.seasons.containsKey(it) } ?: d.seasons.keys.first()
            selectedSeasonKey = targetSeason
            val eps = d.seasons[targetSeason].orEmpty()
            val savedEpIdx = if (rec != null && rec.episodeNo > 0) {
                eps.indexOfFirst { it.episodeNo == rec.episodeNo || it.url == rec.episodeUrl }
            } else -1
            selectedEpisodeIndex = if (savedEpIdx >= 0) savedEpIdx else 0
            seasonSection.visibility = View.VISIBLE
            renderSeasons(d.seasons)
        }
        updateWatchButtons(d)
    }

    private fun updateWatchButtons(d: MovieDetail) {
        val rec = if (AppSettings.rememberResumePosition(this)) savedRecord else null
        val hasPos = rec != null && rec.positionMs > 10_000L
        if (d.seasons.isNotEmpty()) {
            val eps = d.seasons[selectedSeasonKey].orEmpty()
            val activeEp = eps.getOrNull(selectedEpisodeIndex)
            val epNum = activeEp?.episodeNo ?: 1
            val sLabel = "S${selectedSeasonKey} E${epNum}"
            val matchingSavedPos = rec != null && rec.positionMs > 10_000L &&
                (rec.episodeUrl == activeEp?.url || (rec.season == selectedSeasonKey && rec.episodeNo == epNum))
            watchBtnText.text = if (matchingSavedPos) {
                "Resume $sLabel (${WatchHistoryStore.formatTime(rec!!.positionMs)})"
            } else {
                "Watch $sLabel"
            }
            startOverBtn.visibility = if (matchingSavedPos) View.VISIBLE else View.GONE
            val enabled = activeEp != null || currentPlayers.isNotEmpty()
            watchBtn.isEnabled = enabled
            watchBtn.alpha = if (enabled) 1f else 0.65f
        } else {
            watchBtnText.text = if (hasPos) {
                "Resume (${WatchHistoryStore.formatTime(rec!!.positionMs)})"
            } else {
                "Watch Now"
            }
            startOverBtn.visibility = if (hasPos) View.VISIBLE else View.GONE
            val enabled = currentPlayers.isNotEmpty()
            watchBtn.isEnabled = enabled
            watchBtn.alpha = if (enabled) 1f else 0.65f
        }
    }

    private fun onPrimaryWatchClick(forceStartOver: Boolean) {
        val d = detail ?: return
        val rec = if (AppSettings.rememberResumePosition(this)) savedRecord else null
        if (d.seasons.isNotEmpty()) {
            val eps = d.seasons[selectedSeasonKey].orEmpty()
            val ep = eps.getOrNull(selectedEpisodeIndex) ?: return
            val resumeMs = if (!forceStartOver && rec != null &&
                (rec.episodeUrl == ep.url || (rec.season == selectedSeasonKey && rec.episodeNo == ep.episodeNo))
            ) rec.positionMs else 0L

            if (ep.url == loadedEpisodeUrl && currentPlayers.isNotEmpty()) {
                launchPlayer(selectedServerIndex, ep.title, ep, resumeMs)
            } else {
                loadAndPlayEpisode(ep, resumeMs)
            }
        } else {
            val resumeMs = if (!forceStartOver && rec != null) rec.positionMs else 0L
            launchPlayer(selectedServerIndex, d.title, null, resumeMs)
        }
    }

    private fun renderServers() {
        serverRow.removeAllViews()
        if (currentPlayers.isEmpty()) {
            serverRow.addView(TextView(this).apply {
                text = "No playback servers found"
                setTextColor(Color.parseColor(UiStyle.MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = UiStyle.fontMono(this@DetailActivity)
            })
            watchBtn.isEnabled = false
            watchBtn.alpha = 0.65f
            return
        }
        watchBtn.isEnabled = true
        watchBtn.alpha = 1f
        currentPlayers.forEachIndexed { idx, srv ->
            val btn = makeChipButton(srv.name, idx == selectedServerIndex) {
                selectedServerIndex = idx
                renderServers()
            }
            serverRow.addView(btn)
        }
    }

    private fun renderSeasons(seasons: Map<String, List<EpisodeItem>>) {
        seasonRow.removeAllViews()
        seasons.forEach { (key, list) ->
            val btn = makeChipButton("S$key (${list.size})", key == selectedSeasonKey) {
                selectedSeasonKey = key
                selectedEpisodeIndex = 0
                renderSeasons(seasons)
                detail?.let { updateWatchButtons(it) }
            }
            seasonRow.addView(btn)
        }

        episodeList.removeAllViews()
        val eps = seasons[selectedSeasonKey].orEmpty()
        val rec = if (AppSettings.rememberResumePosition(this)) savedRecord else null

        eps.forEachIndexed { idx, ep ->
            val isCurrent = idx == selectedEpisodeIndex
            val isSavedEp = rec != null && (rec.episodeUrl == ep.url || (rec.season == selectedSeasonKey && rec.episodeNo == ep.episodeNo))
            val hasResumePos = isSavedEp && rec!!.positionMs > 10_000L

            val card = FrameLayout(this).apply {
                isFocusable = true
                isClickable = true
                UiStyle.clipRounded(this, 12)
                UiStyle.attachPressScale(this)
                background = UiStyle.roundedBox(
                    this@DetailActivity,
                    if (isCurrent) UiStyle.ACCENT_TINT else UiStyle.SURFACE,
                    if (isCurrent) UiStyle.ACCENT else UiStyle.BORDER,
                    12,
                    1
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnFocusChangeListener { _, hasFocus ->
                    background = UiStyle.roundedBox(
                        this@DetailActivity,
                        if (hasFocus) UiStyle.SURFACE_FOCUS else if (isCurrent) UiStyle.ACCENT_TINT else UiStyle.SURFACE,
                        if (hasFocus || isCurrent) UiStyle.ACCENT else UiStyle.BORDER,
                        12,
                        if (hasFocus) 2 else 1
                    )
                }
                setOnClickListener {
                    selectedEpisodeIndex = idx
                    renderSeasons(seasons)
                    detail?.let { updateWatchButtons(it) }
                    val resumeMs = if (isSavedEp) rec?.positionMs ?: 0L else 0L
                    loadAndPlayEpisode(ep, resumeMs)
                }
            }

            if (isCurrent) {
                card.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor(UiStyle.ACCENT))
                    layoutParams = FrameLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
                })
            }

            val rowInner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val epNumBox = TextView(this).apply {
                text = "E${ep.episodeNo}"
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor(UiStyle.CTA_WHITE))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = UiStyle.fontMono(this@DetailActivity, bold = true)
                background = UiStyle.roundedBox(
                    this@DetailActivity,
                    if (isCurrent) UiStyle.ACCENT else UiStyle.SURFACE_2,
                    if (isCurrent) UiStyle.ACCENT else UiStyle.BORDER,
                    8,
                    1
                )
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(38)).apply { marginEnd = dp(12) }
            }

            val txtCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            txtCol.addView(TextView(this).apply {
                text = ep.title.ifBlank { "Episode ${ep.episodeNo}" }
                setTextColor(Color.parseColor(UiStyle.INK))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = UiStyle.fontBody(this@DetailActivity, 600)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            })
            val subMsg = when {
                hasResumePos && rec!!.durationMs > 0L ->
                    "${WatchHistoryStore.formatTime(rec.positionMs)} / ${WatchHistoryStore.formatTime(rec.durationMs)}  ·  Resuming"
                hasResumePos ->
                    "Resuming at ${WatchHistoryStore.formatTime(rec!!.positionMs)}"
                isCurrent -> "Selected  ·  Tap to play"
                else -> "Tap to play"
            }
            txtCol.addView(TextView(this).apply {
                text = subMsg
                setTextColor(Color.parseColor(if (hasResumePos || isCurrent) UiStyle.ACCENT_BRIGHT else UiStyle.MUTED))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
                typeface = UiStyle.fontMono(this@DetailActivity)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2) }
            })

            val playIco = UiStyle.iconView(
                this,
                R.drawable.ic_play,
                16,
                if (isCurrent) UiStyle.ACCENT_BRIGHT else UiStyle.INK_2
            ).apply {
                (layoutParams as ViewGroup.MarginLayoutParams).marginStart = dp(10)
            }

            rowInner.addView(epNumBox)
            rowInner.addView(txtCol)
            rowInner.addView(playIco)
            card.addView(rowInner)

            if (hasResumePos) {
                val ratio = if (rec!!.durationMs > 0L) {
                    (rec.positionMs.toFloat() / rec.durationMs.toFloat()).coerceIn(0.08f, 0.96f)
                } else 0.38f
                val progBar = FrameLayout(this).apply {
                    setBackgroundColor(Color.parseColor(UiStyle.BORDER))
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM)
                }
                progBar.addView(View(this).apply {
                    setBackgroundColor(Color.parseColor(UiStyle.ACCENT))
                    layoutParams = FrameLayout.LayoutParams(
                        (resources.displayMetrics.widthPixels * 0.85f * ratio).toInt().coerceAtLeast(dp(12)),
                        dp(3)
                    )
                })
                card.addView(progBar)
            }

            episodeList.addView(card)
        }
    }

    private fun loadAndPlayEpisode(ep: EpisodeItem, resumeMs: Long) {
        loader.visibility = View.VISIBLE
        Lk21Client.executor.execute {
            val players = Lk21Client.fetchEpisodePlayers(ep.url)
            handler.post {
                loader.visibility = View.GONE
                if (players.isEmpty()) {
                    Toast.makeText(this, "No servers found for ${ep.title}", Toast.LENGTH_SHORT).show()
                    return@post
                }
                currentPlayers = players
                loadedEpisodeUrl = ep.url
                val prefSrv = AppSettings.preferredServer(this)
                val prefIdx = players.indexOfFirst { it.name.contains(prefSrv, ignoreCase = true) }
                selectedServerIndex = if (prefIdx >= 0) prefIdx else selectedServerIndex.coerceIn(0, players.lastIndex)
                renderServers()
                launchPlayer(selectedServerIndex, ep.title, ep, resumeMs)
            }
        }
    }

    private fun launchPlayer(index: Int, titleOverride: String?, episode: EpisodeItem?, resumeMs: Long) {
        if (currentPlayers.isEmpty()) return
        val safeIdx = index.coerceIn(0, currentPlayers.lastIndex)
        val eps = detail?.seasons?.get(selectedSeasonKey).orEmpty()
        val i = Intent(this, PlayerActivity::class.java).apply {
            putExtra("title", titleOverride ?: detail?.title ?: titleView.text.toString())
            putExtra("mediaLink", mediaLink)
            putExtra("mediaTitle", mediaTitle)
            putExtra("thumbnail", mediaThumb)
            putExtra("isSeries", detail?.isSeries ?: (eps.isNotEmpty()))
            putExtra("seasonKey", selectedSeasonKey)
            putExtra("episodeNo", episode?.episodeNo ?: 0)
            putExtra("episodeTitle", episode?.title ?: "")
            putExtra("episodeUrl", episode?.url ?: "")
            putExtra("resumePositionMs", resumeMs)
            putStringArrayListExtra("episodeUrls", ArrayList(eps.map { it.url }))
            putStringArrayListExtra("episodeTitles", ArrayList(eps.map { it.title }))
            putIntegerArrayListExtra("episodeNumbers", ArrayList(eps.map { it.episodeNo }))
            putExtra("episodeIndex", selectedEpisodeIndex)
            putStringArrayListExtra("serverNames", ArrayList(currentPlayers.map { it.name }))
            putStringArrayListExtra("serverUrls", ArrayList(currentPlayers.map { it.embedUrl }))
            putStringArrayListExtra("serverReferers", ArrayList(currentPlayers.map { it.referer }))
            putExtra("serverIndex", safeIdx)
        }
        startActivity(i)
    }

    private fun toggleFavorite() {
        if (mediaLink.isBlank()) return
        val uri = intent?.data
        val item = MovieItem(
            title = mediaTitle,
            link = mediaLink,
            thumbnail = mediaThumb.takeIf { it.isNotBlank() },
            rating = (intent.getStringExtra("rating") ?: uri?.getQueryParameter("rating"))?.takeIf { it.isNotBlank() },
            year = (intent.getStringExtra("year") ?: uri?.getQueryParameter("year"))?.takeIf { it.isNotBlank() },
            quality = (intent.getStringExtra("quality") ?: uri?.getQueryParameter("quality"))?.takeIf { it.isNotBlank() },
            duration = null,
            isSeries = detail?.isSeries ?: (intent.getBooleanExtra("isSeries", false) || uri?.getQueryParameter("isSeries") == "true")
        )
        val nowFav = FavoritesStore.toggle(this, item)
        syncFavoriteUi(nowFav)
        Toast.makeText(this, if (nowFav) "Added to Watchlist" else "Removed from Watchlist", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        finish()
    }
}
