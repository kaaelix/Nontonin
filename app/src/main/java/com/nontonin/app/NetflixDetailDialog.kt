package com.nontonin.app

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

class NetflixDetailDialog(
    private val activity: Activity,
    private val item: MovieItem,
    private val onFavChanged: () -> Unit,
    private val onOpenVerify: (String) -> Unit,
    private val preloadedMeta: TmdbMeta? = null,
    private val onDismissed: (() -> Unit)? = null,
    private val relatedItems: List<MovieItem> = emptyList(),
    private val onOpenRelated: ((MovieItem) -> Unit)? = null
) {
    private val handler = Handler(Looper.getMainLooper())
    private val dialog = Dialog(activity)
    private var detail: MovieDetail? = null
    private var resume: WatchRecord? = null
    private var blockedUrl: String = ""
    private var selectedServer = 0
    private var userPickedServer = false
    private var selectedSeason = ""
    private var selectedEpPage = 0
    private var epPageInitializedFor = ""
    private var epSortNewestFirst = false
    private var epGridMode = false
    private var epGridModeInitialized = false
    private var relatedSeasons: List<MovieItem> = emptyList()
    private var relatedSeasonsLoaded = false
    private var pendingFocusTag: String? = null
    private var tmdbMeta: TmdbMeta? = preloadedMeta
    private var launchingCurtain: View? = null

    private companion object {
        const val EPISODES_PER_PAGE_LIST = 24
        const val EPISODES_PER_PAGE_GRID = 30
    }

    private lateinit var rootFrame: FrameLayout
    private lateinit var heroBg: ImageView
    private lateinit var detailTrailerTex: TextureView
    private lateinit var rightPoster: ImageView
    private lateinit var titleLogoImg: ImageView
    private lateinit var titleView: TextView
    private lateinit var heroMetaHolder: FrameLayout
    private lateinit var heroSynTv: TextView
    private lateinit var ctaRow: LinearLayout
    private lateinit var bodyContainer: LinearLayout
    private var seasonStills: Map<Int, String> = emptyMap()
    private var loadedStillsKey: String = ""
    private var detailPlayer: MediaPlayer? = null
    private var detailExoPlayer: ExoPlayer? = null
    private var detailSurface: Surface? = null
    private var detailVideoPlaying: Boolean = false
    private var detailTrailerKey: String = ""
    private var detailTrailerRunnable: Runnable? = null
    private var isCompactMode: Boolean = false

    private fun dp(v: Int): Int = UiStyle.dp(activity, v)

    private fun defaultServerIndex(players: List<PlayerServer>, rec: WatchRecord?): Int {
        if (players.isEmpty()) return 0
        if (rec != null && rec.serverIndex in players.indices) return rec.serverIndex
        val prefSrv = AppSettings.preferredServer(activity)
        val prefIdx = players.indexOfFirst { it.name.contains(prefSrv, ignoreCase = true) }
        return if (prefIdx >= 0) prefIdx else 0
    }

    fun show() {
        val isCompact = activity.resources.displayMetrics.widthPixels < dp(600)
        isCompactMode = isCompact
        val isShortTv = !isCompact && activity.resources.displayMetrics.heightPixels < dp(600)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            if (isCompact) {
                setBackgroundDrawable(ColorDrawable(Color.parseColor("#B3000000")))
                val dm = activity.resources.displayMetrics
                setLayout((dm.widthPixels * 0.96f).toInt(), (dm.heightPixels * 0.92f).toInt())
            } else {
                // True full-screen edge-to-edge Smart TV detail experience
                setBackgroundDrawable(ColorDrawable(Color.parseColor("#08080A")))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            attributes?.windowAnimations = android.R.style.Animation_Dialog
        }

        rootFrame = FrameLayout(activity).apply {
            if (isCompact) {
                background = UiStyle.roundedBox(activity, "#181818", "#2B2B30", 10, 1)
                UiStyle.clipRounded(this, 10)
            } else {
                setBackgroundColor(Color.parseColor("#08080A"))
            }
        }

        val scroll = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Hero stage — seamless pure OLED #08080A on TV (ZERO ugly #181818 horizontal seam!)
        val bgHex = if (isCompact) "#181818" else "#08080A"
        val bgAlphaHex = if (isCompact) "#00181818" else "#0008080A"
        val bgMidHex = if (isCompact) "#66181818" else "#6608080A"
        val bgEndHex = if (isCompact) "#FF181818" else "#FF08080A"
        val heroH = if (isCompact) dp(290) else if (isShortTv) dp(345) else dp(410)
        val hero = FrameLayout(activity).apply {
            setBackgroundColor(Color.parseColor(bgHex))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroH)
        }
        heroBg = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.78f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        PosterLoader.load(item.thumbnail, heroBg)
        hero.addView(heroBg)

        detailTrailerTex = TextureView(activity).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        hero.addView(detailTrailerTex)

        rightPoster = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            UiStyle.clipRounded(this, 8)
            val pw = if (isCompact) dp(104) else dp(156)
            val ph = (pw * 1.5f).toInt()
            layoutParams = FrameLayout.LayoutParams(pw, ph, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = if (isCompact) dp(18) else dp(58)
            }
        }
        PosterLoader.load(item.thumbnail, rightPoster)
        hero.addView(rightPoster)

        hero.addView(View(activity).apply {
            background = UiStyle.horizontalGradient("#F208080A", "#9E08080A", "#1408080A")
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        })
        hero.addView(View(activity).apply {
            background = UiStyle.verticalGradient(bgAlphaHex, bgMidHex, bgEndHex)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(if (isCompact) 150 else 210),
                Gravity.BOTTOM
            )
        })

        // Close button
        val closeBtn = FrameLayout(activity).apply {
            val sz = dp(38)
            layoutParams = FrameLayout.LayoutParams(sz, sz, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(16)
                marginEnd = dp(16)
            }
            addView(ImageView(activity).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            })
            setOnClickListener { NetflixMotion.bounceClick(this) { dialog.dismiss() } }
        }
        NetflixMotion.attachTvFocus(
            closeBtn,
            UiStyle.roundedBox(activity, "#DB121214", "#38FFFFFF", 99, 1),
            UiStyle.roundedBox(activity, "#FF000000", "#FFFFFF", 99, 3),
            scale = 1.08f
        )
        hero.addView(closeBtn)

        // Seamless left hero column: Logo/Title + Metadata + Short Synopsis + CTAs all balanced together!
        val padH = if (isCompact) dp(22) else dp(48)
        val heroInfo = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, dp(28), padH, dp(22))
            layoutParams = FrameLayout.LayoutParams(
                if (isCompact) ViewGroup.LayoutParams.MATCH_PARENT else (activity.resources.displayMetrics.widthPixels * 0.58f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        }
        titleLogoImg = ImageView(activity).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                if (isCompact) dp(190) else dp(300),
                if (isCompact) dp(58) else dp(84)
            ).apply { bottomMargin = dp(10) }
        }
        heroInfo.addView(titleLogoImg)

        titleView = TextView(activity).apply {
            text = item.title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isCompact) 22f else 32f)
            typeface = UiStyle.fontBody(activity, 700)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(12f, 0f, 4f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        heroInfo.addView(titleView)

        heroMetaHolder = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            addView(
                NetflixMotion.buildMetaBadgeRow(
                    context = activity,
                    rating = tmdbMeta?.rating?.ifBlank { item.rating } ?: item.rating,
                    year = item.year,
                    quality = item.quality,
                    isSeries = item.isSeries,
                    large = false,
                    certification = tmdbMeta?.certification,
                    runtimeMinutes = tmdbMeta?.runtimeMinutes ?: 0
                )
            )
        }
        heroInfo.addView(heroMetaHolder)

        heroSynTv = TextView(activity).apply {
            text = tmdbMeta?.overview.orEmpty()
            setTextColor(Color.parseColor("#E5E5EC"))
            textSize = if (isCompact) 12.5f else 13.5f
            maxLines = if (isCompact) 2 else 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.35f)
            setShadowLayer(10f, 0f, 2f, Color.BLACK)
            visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        heroInfo.addView(heroSynTv)

        ctaRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroInfo.addView(ctaRow)
        hero.addView(heroInfo)
        content.addView(hero)

        bodyContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor(bgHex))
            setPadding(padH, dp(8), padH, dp(34))
        }
        content.addView(bodyContainer)

        scroll.addView(content)
        rootFrame.addView(scroll)
        dialog.setOnDismissListener {
            stopDetailTrailer()
            onDismissed?.invoke()
        }
        dialog.setContentView(rootFrame)
        dialog.show()
        NetflixMotion.animateModalEntrance(rootFrame)

        // Zero-latency instant hydration from warm RAM/disk caches!
        if (tmdbMeta == null) {
            tmdbMeta = TmdbClient.getCached(activity, item.title, item.year, item.isSeries)
        }
        tmdbMeta?.let { meta ->
            applyTmdbHeroArt(meta)
        }
        val cachedDetail = Lk21Client.getCachedDetail(item.link)
        val cachedResume = WatchHistoryStore.get(activity, item.link)
        if (cachedDetail != null) {
            detail = cachedDetail
            resume = cachedResume
            titleView.text = cachedDetail.title.ifBlank { item.title }
            selectedServer = defaultServerIndex(cachedDetail.players, cachedResume)
            val seasonKeys = cachedDetail.seasons.keys.toList()
            selectedSeason = if (!cachedResume?.season.isNullOrBlank() && cachedDetail.seasons.containsKey(cachedResume!!.season)) {
                cachedResume.season
            } else {
                seasonKeys.firstOrNull().orEmpty()
            }
            if (!cachedDetail.poster.isNullOrBlank() && tmdbMeta?.backdropUrl.isNullOrBlank()) {
                PosterLoader.load(cachedDetail.poster, rightPoster)
            }
            renderCtas(loading = false)
            renderBody()
            // Skip redundant client TMDB request for idmovie:// since Worker /id-movie/detail already bundles TMDB meta!
        if (tmdbMeta == null && !IdMoviesClient.isIdMovieUrl(item.link)) fetchTmdbAsync()
            maybeFetchRelatedAnimeSeasons(cachedDetail.title.ifBlank { item.title })
        } else {
            renderCtas(loading = true)
            renderLoadingBody()
            loadAll()
        }
    }

    private fun maybeFetchRelatedAnimeSeasons(animeTitle: String) {
        if (relatedSeasonsLoaded || !AnimasuClient.isAnimasuUrl(item.link)) return
        relatedSeasonsLoaded = true
        Lk21Client.executor.execute {
            val rel = AnimasuClient.fetchRelatedSeasons(animeTitle, item.link)
            if (rel.isEmpty()) return@execute
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                relatedSeasons = rel
                if (detail != null) renderBody()
            }
        }
    }

    private fun applyTmdbHeroArt(meta: TmdbMeta) {
        if (meta.backdropUrl.isNotBlank()) {
            heroBg.alpha = 0.88f
            rightPoster.visibility = View.GONE
            PosterLoader.loadBackdrop(meta.backdropUrl, heroBg)
        }
        if (meta.logoUrl.isNotBlank()) {
            PosterLoader.loadLogo(meta.logoUrl, titleLogoImg) { loaded ->
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@loadLogo
                if (loaded) {
                    titleLogoImg.visibility = View.VISIBLE
                    titleView.visibility = View.GONE
                } else {
                    titleLogoImg.visibility = View.GONE
                    titleView.visibility = View.VISIBLE
                }
            }
        }
        if (meta.youtubeKey.isNotBlank()) {
            scheduleDetailTrailer(meta.youtubeKey)
        }
    }

    private fun stopDetailTrailer() {
        detailTrailerRunnable?.let { handler.removeCallbacks(it) }
        detailTrailerRunnable = null
        val wasPlaying = detailVideoPlaying
        detailVideoPlaying = false
        detailTrailerKey = ""
        try { if (wasPlaying) detailPlayer?.stop() } catch (_: Throwable) {}
        try { detailPlayer?.reset() } catch (_: Throwable) {}
        try { detailPlayer?.release() } catch (_: Throwable) {}
        detailPlayer = null
        try { detailExoPlayer?.release() } catch (_: Throwable) {}
        detailExoPlayer = null
        try { detailSurface?.release() } catch (_: Throwable) {}
        detailSurface = null
        if (::detailTrailerTex.isInitialized) {
            detailTrailerTex.animate().cancel()
            detailTrailerTex.alpha = 0f
            detailTrailerTex.visibility = View.GONE
        }
        if (::heroBg.isInitialized) {
            heroBg.animate().cancel()
            heroBg.alpha = 0.88f
        }
    }

    private fun applyDetailCenterCrop(tv: TextureView, vw: Int, vh: Int) {
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || vw <= 0 || vh <= 0) return
        val va = vw.toFloat() / vh.toFloat()
        val sa = viewW / viewH
        val sx = if (va > sa) va / sa else 1f
        val sy = if (va > sa) 1f else sa / va
        val m = Matrix()
        m.setScale(sx, sy, viewW / 2f, viewH / 2f)
        tv.setTransform(m)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun playDetailWithExoPlayer(ytKey: String, videoUrl: String, audioUrl: String?) {
        try {
            detailExoPlayer?.release()
            val dsFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(6_000)
                .setReadTimeoutMs(10_000)
            val ep = ExoPlayer.Builder(activity).build()
            detailExoPlayer = ep
            ep.repeatMode = Player.REPEAT_MODE_ONE
            ep.volume = if (AppSettings.heroTrailerAudioOn(activity)) 0.85f else 0f
            val videoSrc = ProgressiveMediaSource.Factory(dsFactory)
                .createMediaSource(MediaItem.fromUri(videoUrl))
            val mediaSrc = if (!audioUrl.isNullOrBlank()) {
                val audioSrc = ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.fromUri(audioUrl))
                MergingMediaSource(videoSrc, audioSrc)
            } else videoSrc
            ep.setMediaSource(mediaSrc)
            ep.setVideoTextureView(detailTrailerTex)
            ep.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (detailExoPlayer === ep && videoSize.width > 0 && videoSize.height > 0) {
                        applyDetailCenterCrop(detailTrailerTex, videoSize.width, videoSize.height)
                    }
                }
                override fun onPlaybackStateChanged(state: Int) {
                    if (detailExoPlayer !== ep || !dialog.isShowing) return
                    if (state == Player.STATE_READY && !detailVideoPlaying) {
                        detailVideoPlaying = true
                        rightPoster.visibility = View.GONE
                        heroBg.animate().cancel()
                        heroBg.animate().alpha(0f).setDuration(300L).start()
                        detailTrailerTex.visibility = View.VISIBLE
                        detailTrailerTex.animate().cancel()
                        detailTrailerTex.animate().alpha(1f).setDuration(360L).start()
                        Log.d("HeroTrailer", "Detail SnapAny ExoPlayer playing $ytKey")
                    }
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (detailExoPlayer !== ep) return
                    Log.w("HeroTrailer", "Detail SnapAny ExoPlayer error for $ytKey: ${error.errorCodeName}")
                    SnapAnyTrailerClient.invalidate(ytKey)
                    stopDetailTrailer()
                }
            })
            detailTrailerTex.visibility = View.VISIBLE
            ep.prepare()
            ep.playWhenReady = true
        } catch (t: Throwable) {
            Log.w("HeroTrailer", "Detail ExoPlayer init failed for $ytKey: ${t.message}")
            stopDetailTrailer()
        }
    }

    private fun scheduleDetailTrailer(ytKey: String) {
        if (ytKey.isBlank() || detailTrailerKey == ytKey) return
        if (!AppSettings.heroVideoBgEnabled(activity)) return
        detailTrailerRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@Runnable
            if (detailTrailerKey == ytKey && detailVideoPlaying) return@Runnable
            detailTrailerKey = ytKey
            heroBg.animate().cancel()
            heroBg.animate().alpha(0.28f).setDuration(300L).start()
            val hint = tmdbMeta?.let { m -> if (m.tmdbId > 0) "tmdb=${if (item.isSeries) "tv" else "movie"}:${m.tmdbId}" else null }
            Lk21Client.executor.execute {
                val src = TrailerStreamResolver.resolveFastPlayback(activity, ytKey, hint)
                handler.post {
                    if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed || detailTrailerKey != ytKey) return@post
                    if (src == null) {
                        detailTrailerKey = ""
                        heroBg.animate().cancel()
                        heroBg.animate().alpha(0.88f).setDuration(260L).start()
                        return@post
                    }
                    if (src.localPath == null && src.remoteUrl != null && src.audioUrl != null) {
                        playDetailWithExoPlayer(ytKey, src.remoteUrl, src.audioUrl)
                        return@post
                    }
                    val playOnSt: (SurfaceTexture) -> Unit = playOnSt@{ st ->
                        if (detailPlayer != null || detailTrailerKey != ytKey) return@playOnSt
                        try {
                            val surf = Surface(st)
                            detailSurface = surf
                            val mp = MediaPlayer()
                            detailPlayer = mp
                            mp.setSurface(surf)
                            mp.isLooping = true
                            when {
                                src.localPath != null -> mp.setDataSource(src.localPath)
                                src.remoteUrl != null && src.headers.isNotEmpty() ->
                                    mp.setDataSource(activity, Uri.parse(src.remoteUrl), src.headers)
                                src.remoteUrl != null ->
                                    mp.setDataSource(activity, Uri.parse(src.remoteUrl))
                                else -> {
                                    stopDetailTrailer()
                                    return@playOnSt
                                }
                            }
                            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                applyDetailCenterCrop(detailTrailerTex, vw, vh)
                            }
                            mp.setOnPreparedListener { p ->
                                if (detailPlayer !== p || !dialog.isShowing) return@setOnPreparedListener
                                val vol = if (AppSettings.heroTrailerAudioOn(activity)) 0.85f else 0f
                                p.setVolume(vol, vol)
                                detailVideoPlaying = true
                                applyDetailCenterCrop(detailTrailerTex, p.videoWidth, p.videoHeight)
                                rightPoster.visibility = View.GONE
                                heroBg.animate().cancel()
                                heroBg.animate().alpha(0.06f).setDuration(360L).start()
                                detailTrailerTex.visibility = View.VISIBLE
                                detailTrailerTex.animate().cancel()
                                detailTrailerTex.animate().alpha(0.90f).setDuration(420L).start()
                                p.start()
                                Log.d("HeroTrailer", "Detail playing $ytKey (${if (src.localPath != null) "local" else "remote"})")
                            }
                            mp.setOnErrorListener { _, what, extra ->
                                Log.w("HeroTrailer", "Detail MediaPlayer error $what/$extra for $ytKey")
                                if (src.localPath != null) TrailerStreamResolver.deleteLocalFile(activity, ytKey)
                                if (src.remoteUrl != null) TrailerStreamResolver.invalidateUrl(ytKey, src.remoteUrl)
                                val wasOmdown = src.remoteUrl?.contains("omdown.site", ignoreCase = true) == true
                                stopDetailTrailer()
                                if (wasOmdown && dialog.isShowing && !activity.isFinishing) {
                                    retryDetailWithFallback(ytKey)
                                }
                                true
                            }
                            mp.prepareAsync()
                            val watchdog = Runnable {
                                if (detailPlayer === mp && !detailVideoPlaying && dialog.isShowing) {
                                    Log.w("HeroTrailer", "Detail prepare timeout (9s) for $ytKey — switching to fallback")
                                    if (src.remoteUrl != null) TrailerStreamResolver.invalidateUrl(ytKey, src.remoteUrl)
                                    stopDetailTrailer()
                                    retryDetailWithFallback(ytKey)
                                }
                            }
                            handler.postDelayed(watchdog, 9_000L)
                        } catch (t: Throwable) {
                            Log.w("HeroTrailer", "Detail start failed for $ytKey: ${t.message}")
                            stopDetailTrailer()
                        }
                    }
                    detailTrailerTex.visibility = View.VISIBLE
                    if (detailTrailerTex.isAvailable && detailTrailerTex.surfaceTexture != null) {
                        playOnSt(detailTrailerTex.surfaceTexture!!)
                    } else {
                        detailTrailerTex.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                if (dialog.isShowing && detailTrailerKey == ytKey) playOnSt(st)
                            }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                detailPlayer?.let { applyDetailCenterCrop(detailTrailerTex, it.videoWidth, it.videoHeight) }
                            }
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                }
            }
        }
        detailTrailerRunnable = r
        handler.postDelayed(r, 1300L)
    }

    private fun retryDetailWithFallback(ytKey: String) {
        if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return
        detailTrailerKey = ytKey
        Lk21Client.executor.execute {
            val fb = TrailerStreamResolver.resolveFallback(activity, ytKey) ?: return@execute
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed || detailTrailerKey != ytKey) return@post
                if (!detailTrailerTex.isAvailable || detailTrailerTex.surfaceTexture == null) return@post
                if (fb.localPath == null && fb.remoteUrl != null && fb.audioUrl != null) {
                    playDetailWithExoPlayer(ytKey, fb.remoteUrl, fb.audioUrl)
                    return@post
                }
                try {
                    val surf = Surface(detailTrailerTex.surfaceTexture!!)
                    detailSurface = surf
                    val mp = MediaPlayer()
                    detailPlayer = mp
                    mp.setSurface(surf)
                    mp.isLooping = true
                    mp.setDataSource(activity, Uri.parse(fb.remoteUrl!!), fb.headers)
                    mp.setOnVideoSizeChangedListener { _, vw, vh -> applyDetailCenterCrop(detailTrailerTex, vw, vh) }
                    mp.setOnPreparedListener { p ->
                        if (detailPlayer !== p || !dialog.isShowing) return@setOnPreparedListener
                        val vol = if (AppSettings.heroTrailerAudioOn(activity)) 0.85f else 0f
                        p.setVolume(vol, vol)
                        detailVideoPlaying = true
                        applyDetailCenterCrop(detailTrailerTex, p.videoWidth, p.videoHeight)
                        rightPoster.visibility = View.GONE
                        heroBg.animate().cancel()
                        heroBg.animate().alpha(0.06f).setDuration(360L).start()
                        detailTrailerTex.visibility = View.VISIBLE
                        detailTrailerTex.animate().cancel()
                        detailTrailerTex.animate().alpha(0.90f).setDuration(420L).start()
                        p.start()
                        Log.d("HeroTrailer", "Detail fallback playing $ytKey")
                    }
                    mp.setOnErrorListener { _, what, extra ->
                        Log.w("HeroTrailer", "Detail fallback error $what/$extra for $ytKey")
                        stopDetailTrailer()
                        true
                    }
                    mp.prepareAsync()
                } catch (_: Throwable) {
                    stopDetailTrailer()
                }
            }
        }
    }

    private fun fetchTmdbAsync() {
        Lk21Client.executor.execute {
            val meta = TmdbClient.fetchMeta(activity, item.title, item.year, item.isSeries) ?: return@execute
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                tmdbMeta = meta
                applyTmdbHeroArt(meta)
                renderCtas(loading = detail == null && blockedUrl.isBlank())
                if (detail != null || blockedUrl.isNotBlank()) {
                    renderBody()
                }
            }
        }
    }

    private fun maybeFetchSeasonStills() {
        val meta = tmdbMeta ?: return
        val sNum = selectedSeason.filter { it.isDigit() }.toIntOrNull() ?: return
        if (meta.tmdbId <= 0) return
        val key = "${meta.tmdbId}|$sNum"
        if (loadedStillsKey == key) return
        TmdbClient.getCachedSeasonStills(meta.tmdbId, sNum)?.let {
            loadedStillsKey = key
            seasonStills = it
            return
        }
        loadedStillsKey = key
        Lk21Client.executor.execute {
            val stills = TmdbClient.fetchSeasonStills(activity, meta.tmdbId, sNum)
            if (stills.isEmpty()) return@execute
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                if (loadedStillsKey == key) {
                    seasonStills = stills
                    renderBody()
                }
            }
        }
    }

    private fun loadAll() {
        Lk21Client.executor.execute {
            Lk21Client.clearBlockedFlag()
            val d = Lk21Client.fetchDetail(item.link)
            val rec = WatchHistoryStore.get(activity, item.link)
            val blocked = Lk21Client.consumeBlockedUrl().orEmpty()
            handler.post {
                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                detail = d
                resume = rec
                blockedUrl = blocked
                if (d != null) {
                    titleView.text = d.title.ifBlank { item.title }
                    selectedServer = defaultServerIndex(d.players, rec)
                    val seasonKeys = d.seasons.keys.toList()
                    selectedSeason = if (!rec?.season.isNullOrBlank() && d.seasons.containsKey(rec!!.season)) {
                        rec.season
                    } else {
                        seasonKeys.firstOrNull().orEmpty()
                    }
                    if (d.backdropUrl.isNotBlank() || d.logoUrl.isNotBlank() || d.tmdbId > 0) {
                        val bundled = TmdbMeta(
                            backdropUrl = d.backdropUrl,
                            youtubeKey = d.trailerYoutubeKey,
                            overview = d.synopsis,
                            rating = d.tmdbRating,
                            logoUrl = d.logoUrl,
                            tmdbId = d.tmdbId
                        )
                        tmdbMeta = bundled
                        applyTmdbHeroArt(bundled)
                    } else if (!d.poster.isNullOrBlank() && tmdbMeta?.backdropUrl.isNullOrBlank()) {
                        PosterLoader.load(d.poster, rightPoster)
                    }
                    if (tmdbMeta == null && IdMoviesClient.isIdMovieUrl(item.link)) {
                        fetchTmdbAsync()
                    }
                }
                renderCtas(loading = false)
                renderBody()
                if (d != null) {
                    // Use HTML static trailer-series YouTube ID ONLY when TMDB has no trailer key!
                    if (tmdbMeta?.youtubeKey.isNullOrBlank() && d.trailerYoutubeKey.isNotBlank()) {
                        scheduleDetailTrailer(d.trailerYoutubeKey)
                    }
                    maybeFetchRelatedAnimeSeasons(d.title.ifBlank { item.title })
                }
                // Prefetch target/resume episode servers in background without blocking the modal!
                if (d != null && d.isSeries && d.players.isEmpty()) {
                    val epsNow = currentEpisodes()
                    val rIdx = findResumeEpIdx(epsNow)
                    val targetEp = epsNow.getOrNull(if (rIdx >= 0) rIdx else 0)
                    if (targetEp != null && targetEp.url.isNotBlank()) {
                        Lk21Client.executor.execute {
                            val fetchedPlayers = Lk21Client.fetchEpisodePlayers(targetEp.url)
                            if (fetchedPlayers.isEmpty()) return@execute
                            handler.post {
                                if (!dialog.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                                val cur = detail ?: return@post
                                if (cur.players.isEmpty()) {
                                    detail = cur.copy(players = fetchedPlayers)
                                    if (!userPickedServer) {
                                        selectedServer = defaultServerIndex(fetchedPlayers, resume)
                                    }
                                    renderBody()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Skip redundant client TMDB request for idmovie:// since Worker /id-movie/detail already bundles TMDB meta!
        if (tmdbMeta == null && !IdMoviesClient.isIdMovieUrl(item.link)) fetchTmdbAsync()
    }

    private fun currentEpisodes(): List<EpisodeItem> =
        if (selectedSeason.isNotBlank()) detail?.seasons?.get(selectedSeason).orEmpty() else emptyList()

    private fun findResumeEpIdx(episodes: List<EpisodeItem>): Int {
        val d = detail ?: return -1
        val r = resume ?: return -1
        if (!d.isSeries) return -1
        if (r.season.isNotBlank() && selectedSeason.isNotBlank() && r.season != selectedSeason) return -1
        return episodes.indexOfFirst {
            (r.episodeUrl.isNotBlank() && it.url == r.episodeUrl) ||
                (r.episodeNo > 0 && it.episodeNo == r.episodeNo)
        }
    }

    private fun cleanSeasonNum(raw: String): String =
        raw.trim().replace(Regex("""^season\s*""", RegexOption.IGNORE_CASE), "").trim()

    private fun renderCtas(loading: Boolean) {
        ctaRow.removeAllViews()
        val d = detail
        val eps = currentEpisodes()
        val resumeIdx = findResumeEpIdx(eps)
        val hasSavedEp = d?.isSeries == true && resumeIdx >= 0
        val posMs = resume?.positionMs ?: 0L
        val hasMoviePos = d?.isSeries == false && posMs > 10_000L
        val hasResume = hasSavedEp || hasMoviePos
        val targetIdx = if (hasSavedEp) resumeIdx else 0

        val inNobarGroup = NobarLobbyManager.isActive
        val lockedGuest = NobarLobbyManager.isLockedForGuest
        val inGroupAndCanControl = inNobarGroup && NobarLobbyManager.canControl
        val primaryLabel = when {
            loading -> "Memuat…"
            lockedGuest -> "Menunggu Host"
            inGroupAndCanControl && hasSavedEp -> {
                val epNo = eps[resumeIdx].episodeNo.takeIf { it > 0 } ?: (resumeIdx + 1)
                val sNum = cleanSeasonNum(selectedSeason)
                val sPrefix = if (sNum.isNotBlank()) "S$sNum " else ""
                "Lanjutkan ${sPrefix}E$epNo di Grup"
            }
            inGroupAndCanControl && hasMoviePos -> "Lanjutkan di Grup"
            inGroupAndCanControl -> "Putar di Grup"
            hasSavedEp -> {
                val epNo = eps[resumeIdx].episodeNo.takeIf { it > 0 } ?: (resumeIdx + 1)
                val sNum = cleanSeasonNum(selectedSeason)
                val sPrefix = if (sNum.isNotBlank()) "S$sNum " else ""
                val tSuffix = if (posMs > 10_000L) " · ${NetflixMotion.formatClock(posMs)}" else ""
                "Resume ${sPrefix}E$epNo$tSuffix"
            }
            hasMoviePos -> "Resume · ${NetflixMotion.formatClock(posMs)}"
            else -> "Play"
        }

        val playBtn = buildPillBtn(primaryLabel, R.drawable.ic_play, "#FFFFFF", "#000000", "#E50914") {
            if (lockedGuest) {
                Toast.makeText(activity, "Mode Host saja — hanya host yang dapat memilih film", Toast.LENGTH_SHORT).show()
                return@buildPillBtn
            }
            if (d != null && !loading) launchPlay(targetIdx, restart = false, triggerView = ctaRow.getChildAt(0))
        }
        playBtn.isEnabled = d != null && !loading
        playBtn.alpha = if (playBtn.isEnabled && !lockedGuest) 1f else 0.5f
        if (hasResume && !loading && isCompactMode) {
            playBtn.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        ctaRow.addView(playBtn)

        if (hasResume && !loading && !lockedGuest) {
            ctaRow.addView(spaceW(dp(8)))
            lateinit var startOverBtn: LinearLayout
            startOverBtn = buildPillBtn("Start Over", R.drawable.ic_restart, "#22FFFFFF", "#FFFFFF", "#FFFFFF") {
                launchPlay(targetIdx, restart = true, triggerView = startOverBtn)
            }
            startOverBtn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            ctaRow.addView(startOverBtn)
        }

        ctaRow.addView(spaceW(dp(10)))
        val favBtn = FrameLayout(activity).apply {
            val sz = dp(40)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            val icon = ImageView(activity).apply {
                setImageResource(if (FavoritesStore.isFavorite(activity, item.link)) R.drawable.ic_check else R.drawable.ic_plus)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            }
            addView(icon)
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    val saved = FavoritesStore.toggle(activity, item)
                    icon.setImageResource(if (saved) R.drawable.ic_check else R.drawable.ic_plus)
                    Toast.makeText(activity, if (saved) "Ditambahkan ke My List" else "Dihapus dari My List", Toast.LENGTH_SHORT).show()
                    onFavChanged()
                }
            }
        }
        NetflixMotion.attachTvFocus(
            favBtn,
            UiStyle.roundedBox(activity, "#CC1E1E24", "#70FFFFFF", 99, 1),
            UiStyle.roundedBox(activity, "#E50914", "#FFFFFF", 99, 3),
            scale = 1.1f
        )
        ctaRow.addView(favBtn)

        // Show separate "Nobar" button only when NOT already inside a Nobar group.
        // Inside a group, the primary button itself is unified ("Putar di Grup" / "Menunggu Host").
        if (!loading && d != null && !inNobarGroup) {
            ctaRow.addView(spaceW(dp(8)))
            val nobarBtn = buildPillBtn("Nobar", 0, "#26262B", "#FFFFFF", "#FFFFFF") {
                val ep = eps.getOrNull(targetIdx)
                val media = NobarMedia(
                    title = d.title.ifBlank { item.title },
                    subtitle = if (d.isSeries && ep != null) "Ep ${ep.episodeNo}" else item.year.orEmpty(),
                    link = item.link,
                    poster = d.poster ?: item.thumbnail.orEmpty(),
                    isSeries = d.isSeries,
                    season = selectedSeason,
                    episode = ep?.episodeNo?.takeIf { it > 0 }?.toString().orEmpty(),
                    episodeTitle = ep?.title.orEmpty(),
                    serverIndex = selectedServer,
                    serverNames = d.players.map { it.name },
                    serverUrls = d.players.map { it.embedUrl },
                    isAnime = item.link.contains("otakudesu", true) || item.link.contains("anime", true)
                )
                NobarDialog.showHubDialog(
                    activity,
                    initialTab = 0,
                    pendingMedia = media,
                    pendingPosMs = posMs,
                    onMediaLaunched = {
                        stopDetailTrailer()
                        dialog.dismiss()
                    }
                )
            }
            ctaRow.addView(nobarBtn)
        }
        if (!loading && d != null) {
            playBtn.post { playBtn.requestFocus() }
        }
    }

    private fun renderLoadingBody() {
        bodyContainer.removeAllViews()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(ProgressBar(activity).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E50914"))
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) }
        })
        row.addView(TextView(activity).apply {
            text = "Memuat detail & server streaming…"
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 13.5f
        })
        bodyContainer.addView(row)
    }

    private fun renderBody() {
        bodyContainer.removeAllViews()
        val d = detail

        // Update seamless Hero metadata & concise 3-line synopsis (no ugly seam/wall of text!)
        heroMetaHolder.removeAllViews()
        heroMetaHolder.addView(
            NetflixMotion.buildMetaBadgeRow(
                context = activity,
                rating = tmdbMeta?.rating?.ifBlank { item.rating } ?: item.rating,
                year = item.year,
                quality = item.quality,
                isSeries = d?.isSeries == true || item.isSeries,
                large = false,
                certification = tmdbMeta?.certification,
                runtimeMinutes = tmdbMeta?.runtimeMinutes ?: 0
            )
        )

        val synText = d?.synopsis?.takeIf { it.isNotBlank() }
            ?: tmdbMeta?.overview?.takeIf { it.isNotBlank() }
            ?: if (blockedUrl.isNotBlank()) {
                "Verifikasi Cloudflare diperlukan."
            } else {
                ""
            }
        heroSynTv.text = synText
        heroSynTv.visibility = if (synText.isNotBlank()) View.VISIBLE else View.GONE

        val castStr = tmdbMeta?.cast.orEmpty()
        val dirStr = tmdbMeta?.director.orEmpty()
        val creditsLine = buildList {
            if (castStr.isNotBlank()) add("Pemeran: $castStr")
            if (dirStr.isNotBlank()) {
                val label = if (d?.isSeries == true || item.isSeries) "Kreator" else "Sutradara"
                add("$label: $dirStr")
            }
        }.joinToString("  •  ")
        if (creditsLine.isNotBlank()) {
            bodyContainer.addView(TextView(activity).apply {
                text = creditsLine
                setTextColor(Color.parseColor("#B4B4BE"))
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, 0, dp(4))
            })
        }

        // Clean stray dots (e.g. "· 11.12.2026 · ·") and comma spacing from scraper metadata
        val cleanTags = d?.tags.orEmpty()
            .split('·', '•', '|')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        val cleanDetails = if (castStr.isBlank() && dirStr.isBlank()) {
            d?.details.orEmpty()
                .replace(Regex("""\s+,\s*"""), ", ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        } else {
            // Keep only non-duplicate concise bits (e.g. Negara / Votes) when TMDB already provides cast & director
            val parts = mutableListOf<String>()
            Regex("""Negara:\s*([^:]+?)(?=\s+(?:Sutradara|Bintang Film|Votes|Durasi|Diterbitkan|Kualitas|Rating):|$)""")
                .find(d?.details.orEmpty())?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
                ?.let { parts.add(it) }
            if (cleanTags.isNotBlank()) parts.add(0, cleanTags)
            parts.joinToString(" · ")
        }
        if (cleanDetails.isNotBlank()) {
            bodyContainer.addView(TextView(activity).apply {
                text = cleanDetails
                setTextColor(Color.parseColor("#8A8A96"))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, 0, dp(8))
            })
        } else if (cleanTags.isNotBlank()) {
            bodyContainer.addView(TextView(activity).apply {
                text = cleanTags
                setTextColor(Color.parseColor("#8A8A96"))
                textSize = 11f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, 0, dp(8))
            })
        }

        if (d == null) {
            val errRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            val primaryBtn = if (blockedUrl.isNotBlank()) {
                val verifyBtn = buildPillBtn("Verifikasi Cloudflare", 0, "#E50914", "#FFFFFF", "#FFFFFF") {
                    dialog.dismiss()
                    onOpenVerify(blockedUrl)
                }
                errRow.addView(verifyBtn)
                errRow.addView(spaceW(dp(10)))
                val retryBtn = buildPillBtn("Coba Lagi", 0, "#2A2A30", "#FFFFFF", "#FFFFFF") {
                    renderCtas(loading = true)
                    renderLoadingBody()
                    loadAll()
                }
                errRow.addView(retryBtn)
                verifyBtn
            } else {
                val retryBtn = buildPillBtn("Coba Lagi", 0, "#E50914", "#FFFFFF", "#FFFFFF") {
                    renderCtas(loading = true)
                    renderLoadingBody()
                    loadAll()
                }
                errRow.addView(retryBtn)
                retryBtn
            }
            bodyContainer.addView(errRow)
            primaryBtn.post { primaryBtn.requestFocus() }
            return
        }

        // Servers
        if (d.players.isNotEmpty()) {
            bodyContainer.addView(sectionLabel("SERVER STREAMING"))
            val hs = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(18) }
            }
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            d.players.forEachIndexed { idx, srv ->
                val active = idx == selectedServer
                val chip = TextView(activity).apply {
                    text = srv.name
                    setTextColor(Color.WHITE)
                    textSize = 12.5f
                    typeface = UiStyle.fontBody(activity, 700)
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(8) }
                    setOnClickListener {
                        NetflixMotion.bounceClick(this) {
                            selectedServer = idx
                            userPickedServer = true
                            renderBody()
                        }
                    }
                }
                NetflixMotion.attachTvFocus(
                    chip,
                    UiStyle.roundedBox(activity, if (active) "#E50914" else "#26262C", if (active) "#FF6B72" else "#3A3A44", 99, 1),
                    UiStyle.roundedBox(activity, if (active) "#E50914" else "#363640", "#FFFFFF", 99, 3),
                    scale = 1.07f
                )
                row.addView(chip)
            }
            hs.addView(row)
            bodyContainer.addView(hs)
        }

        // Related Anime Seasons / Parts / Movies switcher (e.g. Season 1 <-> Season 2)
        if (relatedSeasons.isNotEmpty() && onOpenRelated != null) {
            bodyContainer.addView(sectionLabel("SEASON & SERI TERKAIT"))
            val rsScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(16) }
            }
            val rsRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val baseLbl = AnimasuClient.extractBaseFranchiseTitle(item.title)
            val orderedSeries = (listOf(item) + relatedSeasons)
                .distinctBy { it.link }
                .sortedWith(
                    compareBy<MovieItem>(
                        { AnimasuClient.seasonSortKey(it, baseLbl).first },
                        { AnimasuClient.seasonSortKey(it, baseLbl).second },
                        { AnimasuClient.seasonSortKey(it, baseLbl).third },
                        { it.title }
                    )
                )
            for (rel in orderedSeries) {
                val isCurrent = rel.link == item.link
                val sortKey = AnimasuClient.seasonSortKey(rel, baseLbl)
                val badge = AnimasuClient.formatSeasonBadge(rel.title)
                val trimmed = rel.title
                    .replace(baseLbl, "", ignoreCase = true)
                    .replace(Regex("""^(?:Movie|Film|OVA|ONA|Special)\s*[:\-–—]?\s*""", RegexOption.IGNORE_CASE), "")
                    .trim(' ', ':', '-', '–', '—')
                val shortLbl = when {
                    sortKey.first == 2 && trimmed.isNotBlank() -> "Movie · ${trimmed.take(18)}"
                    sortKey.first == 1 && badge == "OVA" && trimmed.isNotBlank() -> "OVA · ${trimmed.take(18)}"
                    sortKey.first == 0 && badge.isNotBlank() -> badge
                    sortKey.first == 0 -> "S1"
                    trimmed.isNotBlank() -> trimmed.take(22)
                    badge.isNotBlank() -> badge
                    else -> rel.title.take(22)
                } + if (isCurrent) " · Aktif" else ""
                if (isCurrent) {
                    rsRow.addView(TextView(activity).apply {
                        text = shortLbl
                        setTextColor(Color.BLACK)
                        textSize = 11.5f
                        typeface = UiStyle.fontBody(activity, 700)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        background = UiStyle.roundedBox(activity, "#FFFFFF", "#FFFFFF", 99, 1)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(8)
                        }
                    })
                } else {
                    val chip = TextView(activity).apply {
                        text = shortLbl
                        setTextColor(Color.WHITE)
                        textSize = 11.5f
                        typeface = UiStyle.fontBody(activity, 700)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(8)
                        }
                        setOnClickListener {
                            NetflixMotion.bounceClick(this) {
                                dialog.dismiss()
                                onOpenRelated.invoke(rel)
                            }
                        }
                    }
                    NetflixMotion.attachTvFocus(
                        chip,
                        UiStyle.roundedBox(activity, "#26262C", "#44FFFFFF", 99, 1),
                        UiStyle.roundedBox(activity, "#E50914", "#FFFFFF", 99, 3),
                        scale = 1.07f
                    )
                    rsRow.addView(chip)
                }
            }
            rsScroll.addView(rsRow)
            bodyContainer.addView(rsScroll)
        }

        // Seasons & Episodes
        val seasonKeys = d.seasons.keys.toList()
        if (seasonKeys.isNotEmpty()) {
            val epsRaw = currentEpisodes()
            if (!epGridModeInitialized) {
                epGridModeInitialized = true
                epGridMode = epsRaw.size > 36
            }
            val perPage = if (epGridMode) EPISODES_PER_PAGE_GRID else EPISODES_PER_PAGE_LIST
            val compact = activity.resources.displayMetrics.widthPixels < dp(560)
            val resumeOrigIdx = findResumeEpIdx(epsRaw)

            // Header row: "Episodes" + count badge + Sort toggle + List/Grid toggle
            val epHeader = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            epHeader.addView(TextView(activity).apply {
                text = "Episodes"
                setTextColor(Color.WHITE)
                textSize = 18f
                typeface = UiStyle.fontBody(activity, 700)
            })
            epHeader.addView(TextView(activity).apply {
                text = "${epsRaw.size} ep"
                setTextColor(Color.parseColor("#B4B4BE"))
                textSize = 11f
                typeface = UiStyle.fontBody(activity, 700)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = UiStyle.roundedBox(activity, "#25252C", "#38FFFFFF", 99, 1)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
            })
            epHeader.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })

            fun makeToolChip(tagKey: String, label: String, active: Boolean, onTap: () -> Unit): TextView {
                val chip = TextView(activity).apply {
                    tag = tagKey
                    text = label
                    setTextColor(if (active) Color.BLACK else Color.WHITE)
                    textSize = 11f
                    typeface = UiStyle.fontBody(activity, 700)
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(6)
                    }
                    setOnClickListener {
                        pendingFocusTag = tagKey
                        NetflixMotion.bounceClick(this, onTap)
                    }
                }
                NetflixMotion.attachTvFocus(
                    chip,
                    UiStyle.roundedBox(activity, if (active) "#FFFFFF" else "#26262C", if (active) "#FFFFFF" else "#3A3A44", 99, 1),
                    UiStyle.roundedBox(activity, if (active) "#FFFFFF" else "#3A3A44", "#E50914", 99, 3),
                    scale = 1.07f
                )
                return chip
            }

            if (epsRaw.size > 1) {
                epHeader.addView(makeToolChip("ep_sort", if (epSortNewestFirst) "Terbaru ↓" else "Terlama ↑", epSortNewestFirst) {
                    epSortNewestFirst = !epSortNewestFirst
                    selectedEpPage = 0
                    renderBody()
                })
                epHeader.addView(makeToolChip("ep_mode", if (epGridMode) "Grid" else "List", epGridMode) {
                    epGridMode = !epGridMode
                    selectedEpPage = 0
                    renderBody()
                })
            }
            bodyContainer.addView(epHeader)

            // Season chips (when multiple seasons exist in same item OR explicit Season > 1)
            if (seasonKeys.size > 1 || (seasonKeys.size == 1 && cleanSeasonNum(seasonKeys[0]) != "1")) {
                val sScroll = HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(8)
                    }
                }
                val sRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (sk in seasonKeys) {
                    val active = sk == selectedSeason
                    val sNum = cleanSeasonNum(sk)
                    val chip = TextView(activity).apply {
                        tag = "season_$sk"
                        text = if (sNum.isNotBlank()) "Season $sNum" else sk
                        setTextColor(if (active) Color.BLACK else Color.WHITE)
                        textSize = 12f
                        typeface = UiStyle.fontBody(activity, 700)
                        setPadding(dp(12), dp(6), dp(12), dp(6))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            pendingFocusTag = "season_$sk"
                            NetflixMotion.bounceClick(this) {
                                selectedSeason = sk
                                renderCtas(loading = false)
                                renderBody()
                            }
                        }
                    }
                    NetflixMotion.attachTvFocus(
                        chip,
                        UiStyle.roundedBox(activity, if (active) "#FFFFFF" else "#26262C", if (active) "#FFFFFF" else "#3A3A44", 99, 1),
                        UiStyle.roundedBox(activity, if (active) "#FFFFFF" else "#3A3A44", "#E50914", 99, 3),
                        scale = 1.07f
                    )
                    sRow.addView(chip)
                }
                sScroll.addView(sRow)
                bodyContainer.addView(sScroll)
            }

            // Build display list preserving original index for accurate Play/Resume
            val indexedEps = if (epSortNewestFirst) {
                epsRaw.indices.reversed().map { it to epsRaw[it] }
            } else {
                epsRaw.indices.map { it to epsRaw[it] }
            }
            maybeFetchSeasonStills()
            val resumeDisplayIdx = indexedEps.indexOfFirst { it.first == resumeOrigIdx }
            val pageKey = "${item.link}|$selectedSeason"
            val pageCount = if (indexedEps.isEmpty()) 1 else (indexedEps.size + perPage - 1) / perPage
            if (epPageInitializedFor != pageKey) {
                epPageInitializedFor = pageKey
                selectedEpPage = if (resumeDisplayIdx >= 0) (resumeDisplayIdx / perPage).coerceIn(0, pageCount - 1) else 0
            } else {
                selectedEpPage = selectedEpPage.coerceIn(0, pageCount - 1)
            }
            val resumePage = if (resumeDisplayIdx >= 0) resumeDisplayIdx / perPage else -1
            if (pageCount > 1) {
                val rScroll = HorizontalScrollView(activity).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }
                val rRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                for (p in 0 until pageCount) {
                    val sDisp = p * perPage
                    val eDisp = minOf(sDisp + perPage - 1, indexedEps.lastIndex)
                    val firstNo = indexedEps[sDisp].second.episodeNo.takeIf { it > 0 } ?: (indexedEps[sDisp].first + 1)
                    val lastNo = indexedEps[eDisp].second.episodeNo.takeIf { it > 0 } ?: (indexedEps[eDisp].first + 1)
                    val active = p == selectedEpPage
                    val hasResume = p == resumePage
                    val chip = TextView(activity).apply {
                        tag = "range_$p"
                        text = if (hasResume) "$firstNo–$lastNo •" else "$firstNo–$lastNo"
                        setTextColor(if (active) Color.BLACK else if (hasResume) Color.parseColor("#FF7A80") else Color.WHITE)
                        textSize = 11.5f
                        typeface = UiStyle.fontBody(activity, 700)
                        setPadding(dp(11), dp(5), dp(11), dp(5))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(6) }
                        setOnClickListener {
                            pendingFocusTag = "range_$p"
                            NetflixMotion.bounceClick(this) {
                                selectedEpPage = p
                                renderBody()
                            }
                        }
                    }
                    NetflixMotion.attachTvFocus(
                        chip,
                        UiStyle.roundedBox(
                            activity,
                            if (active) "#FFFFFF" else "#26262C",
                            if (hasResume) "#E50914" else if (active) "#FFFFFF" else "#3A3A44",
                            99,
                            if (hasResume) 2 else 1
                        ),
                        UiStyle.roundedBox(activity, if (active) "#FFFFFF" else "#3A3A44", "#E50914", 99, 3),
                        scale = 1.07f
                    )
                    rRow.addView(chip)
                }
                rScroll.addView(rRow)
                bodyContainer.addView(rScroll)
            }
            val sliceStart = selectedEpPage * perPage
            val sliceEnd = minOf(sliceStart + perPage, indexedEps.size)
            val visibleEps = indexedEps.subList(sliceStart, sliceEnd)

            val posMs = resume?.positionMs ?: 0L
            val durMs = resume?.durationMs ?: 0L
            val thumbArt = tmdbMeta?.backdropUrl?.takeIf { it.isNotBlank() } ?: d.poster ?: item.thumbnail
            val thumbW = if (compact) dp(104) else dp(148)
            val thumbH = (thumbW * 9) / 16

            // Top divider matching clean Episodes tray
            bodyContainer.addView(View(activity).apply {
                setBackgroundColor(Color.parseColor("#2E2E36"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    bottomMargin = dp(8)
                }
            })

            if (epGridMode) {
                // Compact episode number grid — ultra-fast & ergonomic on TV remote and mobile touch
                val cols = if (compact) 5 else 6
                val gap = dp(8)
                val grid = GridLayout(activity).apply {
                    columnCount = cols
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                for ((idx, ep) in visibleEps) {
                    val isResumeEp = resumeOrigIdx == idx
                    val epNum = ep.episodeNo.takeIf { it > 0 } ?: (idx + 1)
                    val tile = FrameLayout(activity).apply {
                        val lp = GridLayout.LayoutParams().apply {
                            width = 0
                            height = dp(if (compact) 46 else 52)
                            columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                            setMargins(0, 0, gap, gap)
                        }
                        layoutParams = lp
                        setOnClickListener {
                            val clicked = this
                            NetflixMotion.bounceClick(clicked) {
                                launchPlay(idx, restart = !isResumeEp, triggerView = clicked)
                            }
                        }
                    }
                    tile.addView(TextView(activity).apply {
                        text = epNum.toString()
                        setTextColor(Color.WHITE)
                        textSize = if (compact) 14f else 15.5f
                        typeface = UiStyle.fontBody(activity, 700)
                        gravity = Gravity.CENTER
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    })
                    if (isResumeEp) {
                        val pct = if (durMs > 0L && posMs > 10_000L) ((posMs * 100.0) / durMs).toInt().coerceIn(12, 96) else 100
                        tile.addView(View(activity).apply {
                            setBackgroundColor(Color.parseColor("#FFFFFF"))
                            alpha = 0.85f
                            layoutParams = FrameLayout.LayoutParams(dp((pct * 0.45f).toInt().coerceAtLeast(14)), dp(3), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                                bottomMargin = dp(4)
                            }
                        })
                    }
                    NetflixMotion.attachTvFocus(
                        tile,
                        UiStyle.roundedBox(
                            activity,
                            if (isResumeEp) "#E50914" else "#23232A",
                            if (isResumeEp) "#FF7A80" else "#383844",
                            8,
                            1
                        ),
                        UiStyle.roundedBox(
                            activity,
                            if (isResumeEp) "#E50914" else "#363642",
                            "#FFFFFF",
                            8,
                            3
                        ),
                        scale = 1.07f
                    )
                    grid.addView(tile)
                }
                bodyContainer.addView(grid)
            } else {
                for ((idx, ep) in visibleEps) {
                    val isResumeEp = resumeOrigIdx == idx
                val epNum = ep.episodeNo.takeIf { it > 0 } ?: (idx + 1)
                val cleanTitle = ep.title
                    .ifBlank { "Episode $epNum" }
                    .replace(Regex("^.*Episode\\s*\\d+\\s*[:\\-–]?\\s*", RegexOption.IGNORE_CASE), "")
                    .ifBlank { "Episode $epNum" }

                val epCard = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(14), dp(14), dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setOnClickListener {
                        val clicked = this
                        NetflixMotion.bounceClick(clicked) {
                            launchPlay(idx, restart = !isResumeEp, triggerView = clicked)
                        }
                    }
                }
                val normalBg = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isResumeEp) "#1FE50914" else "#00000000"))
                    cornerRadius = dp(8).toFloat()
                }
                val focusBg = GradientDrawable().apply {
                    setColor(Color.parseColor(if (isResumeEp) "#38E50914" else "#2A2A32"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(3), Color.WHITE)
                }

                // 1. Episode Number
                epCard.addView(TextView(activity).apply {
                    text = epNum.toString()
                    setTextColor(Color.parseColor(if (isResumeEp) "#FF525A" else "#A1A1AA"))
                    textSize = if (compact) 16f else 20f
                    typeface = UiStyle.fontBody(activity, 700)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(if (compact) 28 else 36), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(10)
                    }
                })

                // 2. 16:9 Thumbnail card with circular Play icon & red progress bar
                val thumbFrame = NetflixMotion.roundedFrame(activity, 6).apply {
                    setBackgroundColor(Color.parseColor("#24242C"))
                    layoutParams = LinearLayout.LayoutParams(thumbW, thumbH).apply {
                        marginEnd = dp(16)
                    }
                }
                val thumbIv = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = if (isResumeEp) 0.95f else 0.78f
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                val stillUrl = seasonStills[epNum].orEmpty()
                if (stillUrl.isNotBlank()) {
                    PosterLoader.loadWide(stillUrl, thumbIv)
                } else if (!tmdbMeta?.backdropUrl.isNullOrBlank()) {
                    PosterLoader.loadBackdrop(thumbArt, thumbIv)
                } else {
                    PosterLoader.load(thumbArt, thumbIv)
                }
                thumbFrame.addView(thumbIv)
                thumbFrame.addView(View(activity).apply {
                    setBackgroundColor(Color.parseColor("#38000000"))
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                })
                thumbFrame.addView(FrameLayout(activity).apply {
                    background = UiStyle.roundedBox(activity, if (isResumeEp) "#E6E50914" else "#99000000", "#CCFFFFFF", 99, 1)
                    layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER)
                    addView(ImageView(activity).apply {
                        setImageResource(R.drawable.ic_play)
                        setColorFilter(Color.WHITE)
                        layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                    })
                })
                if (isResumeEp && posMs > 10_000L) {
                    val pct = if (durMs > 0L) ((posMs * 100.0) / durMs).toInt().coerceIn(8, 96) else 40
                    val barBg = FrameLayout(activity).apply {
                        setBackgroundColor(Color.parseColor("#66FFFFFF"))
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM)
                    }
                    barBg.addView(View(activity).apply {
                        setBackgroundColor(Color.parseColor("#E50914"))
                        layoutParams = FrameLayout.LayoutParams((thumbW * pct) / 100, ViewGroup.LayoutParams.MATCH_PARENT)
                    })
                    thumbFrame.addView(barBg)
                }
                epCard.addView(thumbFrame)

                // 3. Episode Title + Metadata + Resume Pill
                val col = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(activity).apply {
                    text = cleanTitle
                    setTextColor(Color.WHITE)
                    textSize = if (compact) 14f else 15.5f
                    typeface = UiStyle.fontBody(activity, 700)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(activity).apply {
                    text = cleanSeasonNum(selectedSeason).let { if (it.isNotBlank()) "Season $it · Episode $epNum" else "Episode $epNum" }
                    setTextColor(Color.parseColor("#A1A1AA"))
                    textSize = 12f
                    typeface = UiStyle.fontBody(activity, 500)
                    setPadding(0, dp(3), 0, 0)
                })
                if (isResumeEp) {
                    col.addView(TextView(activity).apply {
                        text = if (posMs > 10_000L) "LANJUTKAN · ${NetflixMotion.formatClock(posMs)}" else "TERAKHIR DITONTON"
                        setTextColor(Color.WHITE)
                        textSize = 10f
                        typeface = UiStyle.fontBody(activity, 700)
                        setPadding(dp(8), dp(3), dp(8), dp(3))
                        background = UiStyle.roundedBox(activity, "#E50914", "#00000000", 4, 0)
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            topMargin = dp(6)
                        }
                    })
                }
                epCard.addView(col)

                NetflixMotion.attachTvFocus(epCard, normalBg, focusBg, scale = 1.02f, elevationDp = 8)
                bodyContainer.addView(epCard)

                // Hairline Netflix divider between rows
                bodyContainer.addView(View(activity).apply {
                    setBackgroundColor(Color.parseColor("#2A2A32"))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                })
                }
            }
        }

        // More Like This (clickable LK21 recommendations prioritized by TMDB match)
        val filteredRelated = relatedItems
            .filter { it.link != item.link }
            .take(8)
        if (filteredRelated.isNotEmpty() && onOpenRelated != null) {
            bodyContainer.addView(View(activity).apply {
                layoutParams = LinearLayout.LayoutParams(1, dp(22))
            })
            bodyContainer.addView(TextView(activity).apply {
                text = "Lainnya Seperti Ini"
                setTextColor(Color.WHITE)
                textSize = 17f
                typeface = UiStyle.fontBody(activity, 700)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            })
            val rScroll = HorizontalScrollView(activity).apply {
                isHorizontalScrollBarEnabled = false
                clipChildren = false
                clipToPadding = false
            }
            val rRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(2), dp(4), dp(8), dp(10))
                clipChildren = false
                clipToPadding = false
            }
            val rw = dp(122)
            val rh = (rw * 1.48f).toInt()
            for (rel in filteredRelated) {
                val card = NetflixMotion.roundedFrame(activity, 6).apply {
                    setBackgroundColor(Color.parseColor("#222228"))
                    layoutParams = LinearLayout.LayoutParams(rw, rh).apply { marginEnd = dp(10) }
                    setOnClickListener {
                        NetflixMotion.bounceClick(this) {
                            dialog.dismiss()
                            onOpenRelated.invoke(rel)
                        }
                    }
                }
                card.addView(ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    PosterLoader.load(rel.thumbnail, this)
                })
                val ov = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    alpha = 0f
                    setPadding(dp(6), dp(18), dp(6), dp(6))
                    background = UiStyle.verticalGradient("#00000000", "#A8000000", "#F0000000")
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
                }
                ov.addView(TextView(activity).apply {
                    text = rel.title
                    setTextColor(Color.WHITE)
                    textSize = 11f
                    typeface = UiStyle.fontBody(activity, 700)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                card.addView(ov)
                val ring = View(activity).apply {
                    visibility = View.GONE
                    background = NetflixMotion.focusRingDrawable(activity, 6, 3)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                card.addView(ring)
                NetflixMotion.attachPosterFocus(card, ring, scale = 1.06f, overlay = ov)
                rRow.addView(card)
            }
            rScroll.addView(rRow)
            bodyContainer.addView(rScroll)
        }

        // Restore D-pad focus after toggling sort/grid/range/season
        val focusTag = pendingFocusTag
        if (focusTag != null) {
            pendingFocusTag = null
            bodyContainer.findViewWithTag<View>(focusTag)?.let { target ->
                target.post { target.requestFocus() }
            }
        }
    }

    private fun launchPlay(
        epIdx: Int,
        restart: Boolean,
        triggerView: View? = null,
        nobarCode: String = "",
        nobarName: String = "",
        nobarClientId: String = "",
        nobarIsHost: Boolean = false
    ) {
        if (NobarLobbyManager.isLockedForGuest && nobarCode.isBlank()) {
            Toast.makeText(activity, "Mode Host saja — hanya host yang dapat memilih film", Toast.LENGTH_SHORT).show()
            return
        }
        stopDetailTrailer()
        val d = detail ?: return
        val eps = currentEpisodes()
        val ep = eps.getOrNull(epIdx)
        var playersReady: List<PlayerServer>? = null
        var darkDone = false
        var launched = false

        fun tryStart() {
            if (launched || !darkDone) return
            val players = playersReady ?: return
            launched = true
            if (activity.isFinishing || activity.isDestroyed) return
            if (players.isEmpty()) {
                hideCurtain()
                Toast.makeText(activity, "Tidak ada server streaming ditemukan", Toast.LENGTH_SHORT).show()
                return
            }
            val srvIdx = selectedServer.coerceIn(0, players.lastIndex)
            val rec = WatchHistoryStore.get(activity, item.link)
            val sameEpisode = rec != null && (
                !d.isSeries ||
                    (ep != null && ep.url.isNotBlank() && rec.episodeUrl == ep.url) ||
                    (ep != null && ep.episodeNo > 0 && rec.episodeNo == ep.episodeNo &&
                        (selectedSeason.isBlank() || rec.season.isBlank() || rec.season == selectedSeason))
                )
            val resumeMs = if (!restart && sameEpisode) rec!!.positionMs else 0L

            // When already inside a Nobar group (host or MODE_ALL), route Play, Resume, Start Over,
            // AND every episode click (Ep 1, Ep 2, ...) through selectMediaAndLaunch with the
            // resolved episode servers and full episode queue so everyone joins the exact episode.
            if (NobarLobbyManager.isActive && nobarCode.isBlank()) {
                if (!NobarLobbyManager.canControl) {
                    hideCurtain()
                    Toast.makeText(activity, "Mode Host saja — hanya host yang dapat memilih film", Toast.LENGTH_SHORT).show()
                    return
                }
                val media = NobarMedia(
                    title = d.title.ifBlank { item.title },
                    subtitle = if (d.isSeries && ep != null) "Ep ${ep.episodeNo}" else item.year.orEmpty(),
                    link = item.link,
                    poster = d.poster ?: item.thumbnail.orEmpty(),
                    isSeries = d.isSeries,
                    season = selectedSeason,
                    episode = ep?.episodeNo?.takeIf { it > 0 }?.toString().orEmpty(),
                    episodeTitle = ep?.title.orEmpty(),
                    serverIndex = srvIdx,
                    serverNames = players.map { it.name },
                    serverUrls = players.map { it.embedUrl },
                    isAnime = item.link.contains("otakudesu", true) || item.link.contains("anime", true)
                )
                NobarLobbyManager.selectMediaAndLaunch(
                    activity = activity,
                    media = media,
                    positionMs = resumeMs,
                    episodes = eps,
                    episodeIndex = if (ep != null) epIdx else 0
                ) {
                    stopDetailTrailer()
                    hideCurtain()
                    dialog.dismiss()
                }
                return
            }

            val intent = Intent(activity, PlayerActivity::class.java).apply {
                putExtra("title", ep?.title?.takeIf { it.isNotBlank() } ?: d.title.ifBlank { item.title })
                putExtra("mediaLink", item.link)
                putExtra("mediaTitle", d.title.ifBlank { item.title })
                putExtra("thumbnail", d.poster ?: item.thumbnail.orEmpty())
                putExtra("isSeries", d.isSeries)
                putExtra("seasonKey", selectedSeason)
                putExtra("episodeNo", ep?.episodeNo ?: 0)
                putExtra("episodeTitle", ep?.title.orEmpty())
                putExtra("episodeUrl", ep?.url.orEmpty())
                putExtra("resumePositionMs", resumeMs)
                putExtra("startOver", restart)
                if (eps.isNotEmpty()) {
                    // Stage in RAM to avoid Android Binder TransactionTooLargeException on 1000+ ep anime
                    PlayerActivity.stageEpisodes(item.link, eps)
                    putExtra("useStagedEpisodes", true)
                }
                putExtra("episodeIndex", if (ep != null) epIdx else 0)
                putStringArrayListExtra("serverNames", ArrayList(players.map { it.name }))
                putStringArrayListExtra("serverUrls", ArrayList(players.map { it.embedUrl }))
                putStringArrayListExtra("serverReferers", ArrayList(players.map { it.referer }))
                putExtra("serverIndex", srvIdx)
                if (nobarCode.isNotBlank()) {
                    putExtra(NobarDialog.EXTRA_NOBAR_CODE, nobarCode)
                    putExtra(NobarDialog.EXTRA_NOBAR_NAME, nobarName)
                    putExtra(NobarDialog.EXTRA_NOBAR_CLIENT_ID, nobarClientId)
                    putExtra(NobarDialog.EXTRA_NOBAR_IS_HOST, nobarIsHost)
                }
            }
            activity.startActivity(intent)
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            // Wait until PlayerActivity takes focus (hides dialog) so curtain never blinks off early,
            // and never stays stuck when the user presses Back from PlayerActivity.
            val cleanCurtain = Runnable {
                if (!activity.isFinishing && !activity.isDestroyed) hideCurtain()
            }
            handler.postDelayed(cleanCurtain, 520L)
            handler.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed) hideCurtain()
            }, 1800L)
        }

        // Step 1: Zoom straight toward the clicked Play button & darken to pure black
        hideCurtain()
        launchingCurtain = NetflixMotion.zoomIntoPlayAndFade(rootFrame, triggerView) {
            darkDone = true
            tryStart()
        }

        // Step 2: Resolve episode player servers in parallel while zoom animation runs
        Lk21Client.executor.execute {
            val players = mutableListOf<PlayerServer>()
            if (d.isSeries && ep != null && ep.url.isNotBlank()) {
                players.addAll(Lk21Client.fetchEpisodePlayers(ep.url))
            }
            if (players.isEmpty()) players.addAll(d.players)
            handler.post {
                playersReady = players
                tryStart()
            }
        }
    }

    private fun hideCurtain() {
        NetflixMotion.resetZoomState(rootFrame, launchingCurtain)
        launchingCurtain = null
    }

    private fun sectionLabel(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(Color.parseColor("#9999A2"))
        textSize = 11.5f
        typeface = UiStyle.fontBody(activity, 700)
        letterSpacing = 0.08f
        setPadding(0, dp(6), 0, dp(8))
    }

    private fun buildPillBtn(
        label: String,
        iconRes: Int,
        bgHex: String,
        inkHex: String,
        focusStrokeHex: String,
        onClick: () -> Unit
    ): LinearLayout {
        val btn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(9), dp(16), dp(9))
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
        }
        if (iconRes != 0) {
            btn.addView(ImageView(activity).apply {
                setImageResource(iconRes)
                setColorFilter(Color.parseColor(inkHex))
                layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
            })
        }
        btn.addView(TextView(activity).apply {
            text = label
            setTextColor(Color.parseColor(inkHex))
            textSize = 13f
            typeface = UiStyle.fontBody(activity, 700)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        NetflixMotion.attachTvFocus(
            btn,
            UiStyle.roundedBox(activity, bgHex, "#00000000", 6, 0),
            UiStyle.roundedBox(activity, bgHex, focusStrokeHex, 6, 3),
            scale = 1.06f
        )
        return btn
    }

    private fun spaceW(w: Int): View = View(activity).apply {
        layoutParams = LinearLayout.LayoutParams(w, 1)
    }
}
