package com.nontonin.app

import android.animation.ObjectAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : Activity() {
    private enum class Tab { HOME, SERIES, MOVIES, GENRES, ANIME, WATCHLIST, HISTORY, SEARCH }

    private data class HomeBundle(
        val featured: List<MovieItem>,
        val popular: List<MovieItem>,
        val latest: List<MovieItem>,
        val series: List<MovieItem>,
        val anime: List<MovieItem>,
        val history: List<WatchRecord>,
        val blockedUrl: String,
        val idPopular: List<MovieItem> = emptyList()
    )

    private data class FilterChip(val kind: String, val name: String, val url: String)

    private val handler = Handler(Looper.getMainLooper())
    private var lastRootBackMs = 0L

    private var activeTab: Tab = Tab.HOME
    private var subMode: String = "popular"
    private var idMoviesSort: String = "latest"
    private var page: Int = 1
    private var searchQuery: String = ""
    private var searchCategoryFilter: String = "all"
    private var lastSearchResults: List<MovieItem> = emptyList()
    private var suppressSearchWatcher: Boolean = false
    private val searchDebounceRun = Runnable {
        if (isFinishing || isDestroyed || activeTab != Tab.SEARCH || !isCompact()) return@Runnable
        val q = searchInput.text.toString().trim()
        if (q != searchQuery) {
            searchQuery = q
            searchCategoryFilter = "all"
            page = 1
            if (q.length >= 2) {
                SearchHistoryStore.add(this, q)
            }
            loadBrowseGrid()
        }
    }
    private var filterKind: String = "genres"
    private var filterContentType: String = "movies"
    private var activeFilter: FilterChip? = null
    private var tvTopNavBar: FrameLayout? = null
    private var tvTopBarHidden: Boolean = false
    private var primeMiniRail: LinearLayout? = null
    private val primeRailIcons = mutableMapOf<Tab, FrameLayout>()
    private var primeSearchRoot: FrameLayout? = null
    private var primeSearchQueryTv: TextView? = null
    private var primeSearchPreviewTitle: TextView? = null
    private var primeSearchPreviewMeta: FrameLayout? = null
    private var primeSearchCatRow: LinearLayout? = null
    private var primeSearchGridHost: LinearLayout? = null
    private var primeSearchStatusTv: TextView? = null
    private var primeSearchFirstKey: View? = null
    private var primeSearchReqSeq: Int = 0
    private val primeSearchDebounceRun = Runnable {
        if (isFinishing || isDestroyed || activeTab != Tab.SEARCH || isCompact()) return@Runnable
        runPrimeTvSearch()
    }
    private var pinnedHeroHost: FrameLayout? = null
    private var heroPrimeMode: Boolean = false
    private var primeHeightAnim: android.animation.ValueAnimator? = null
    private val tvTopPillBtns = mutableMapOf<Tab, TextView>()
    private val tvTopIconBtns = mutableMapOf<Tab, FrameLayout>()
    private var tvRail: LinearLayout? = null
    private var tvRailExpanded: Boolean = false
    private val tvRailLabels = mutableListOf<TextView>()
    private val tvRailIndicators = mutableMapOf<Tab, View>()
    private val tvRailIcons = mutableMapOf<Tab, ImageView>()
    private var mobileBottomNav: LinearLayout? = null
    private val mobileNavIcons = mutableMapOf<Tab, ImageView>()
    private val mobileNavLabels = mutableMapOf<Tab, TextView>()
    private val mobileNavBars = mutableMapOf<Tab, View>()

    private var cachedGenres: List<GenreItem> = emptyList()
    private var cachedYears: List<GenreItem> = emptyList()
    private var cachedCountries: List<GenreItem> = emptyList()
    private var cachedAnimeGenres: List<GenreItem> = emptyList()

    private var homeBundle: HomeBundle? = null
    private var heroIdx: Int = 0
    private var heroAnim: ObjectAnimator? = null
    private var genrePopup: PopupWindow? = null
    private var prefetchRunnable: Runnable? = null
    private var heroPreviewRunnable: Runnable? = null
    private var heroPreviewTrailerRunnable: Runnable? = null
    private var heroMobileTrailerRunnable: Runnable? = null
    private var activePreviewKey: String = ""
    private var heroPreviewSeq: Long = 0L
    private var heroMobileTrailerSeq: Long = 0L
    private var lastFocusedMediaLink: String? = null
    private var splashOverlay: FrameLayout? = null
    private var splashDone: Boolean = false
    private var detailDialogOpen: Boolean = false
    private val autoVerifiedHosts = HashSet<String>()
    private var heroContainer: FrameLayout? = null
    private var heroBgPrevImgRef: ImageView? = null
    private var heroBgImgRef: ImageView? = null
    private var heroMediaFrameRef: FrameLayout? = null
    private var heroMediaLeftFadeRef: View? = null
    private var heroTitleFallbackRunnable: Runnable? = null
    private var exitingPrimeUntilMs: Long = 0L
    private var heroSlideDir: Int = 1
    private var tabHeroPool: List<MovieItem> = emptyList()
    private var heroActiveItemRef: MovieItem? = null
    private var browseGridRef: GridLayout? = null
    private var browseFooterRef: LinearLayout? = null
    private var browseTopSpacerRef: View? = null
    private var browseNextPage: Int = 2
    private var browseLoadingMore: Boolean = false
    private var browseHasMore: Boolean = false
    private val browseSeenLinks = HashSet<String>()
    private var browseCw: Int = 0
    private var browseCh: Int = 0
    private var browseGap: Int = 0
    private var browseTabDir: Float = 1f
    private var browseInfiniteToken: Long = 0L

    private fun supportsInfiniteScroll(tab: Tab = activeTab): Boolean =
        tab == Tab.MOVIES || tab == Tab.SERIES || tab == Tab.ANIME || tab == Tab.GENRES

    private fun playTabRevealAnimation(target: View, dir: Float, isHero: Boolean = false) {
        target.animate().cancel()
        target.alpha = 0f
        target.translationX = dir * dp(if (isHero) 28 else 44).toFloat()
        target.post {
            target.animate().cancel()
            target.animate()
                .alpha(1f)
                .translationX(0f)
                .setDuration(if (isHero) 340L else 300L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }
    }

    private fun usesHeroShowcaseTab(tab: Tab = activeTab): Boolean =
        !isCompact() && (tab == Tab.HOME || tab == Tab.SERIES || tab == Tab.MOVIES || tab == Tab.ANIME)

    private fun activeHeroPool(): List<MovieItem> = when (activeTab) {
        Tab.HOME -> {
            val hb = homeBundle ?: return emptyList()
            (if (hb.featured.isNotEmpty()) hb.featured else hb.popular).take(6)
        }
        Tab.SERIES, Tab.MOVIES, Tab.ANIME -> tabHeroPool
        else -> emptyList()
    }

    private fun tabOrder(tab: Tab): Int = when (tab) {
        Tab.HOME -> 0
        Tab.SERIES -> 1
        Tab.MOVIES -> 2
        Tab.ANIME -> 3
        Tab.GENRES -> 4
        Tab.WATCHLIST -> 5
        Tab.HISTORY -> 6
        Tab.SEARCH -> 7
    }
    private var heroEyebrowRef: TextView? = null
    private var heroRankTvRef: TextView? = null
    private var heroTitleLogoRef: ImageView? = null
    private var heroTitleTextRef: TextView? = null
    private var heroSynTvRef: TextView? = null
    private var heroMetaHolderRef: FrameLayout? = null
    private var heroRightPosterRef: View? = null
    private var heroLeftScrimRef: View? = null
    private var heroInfoColRef: LinearLayout? = null
    private var heroCtaRowRef: LinearLayout? = null
    private var heroDotRowRef: LinearLayout? = null
    private var heroPrimeBadgeRef: View? = null
    private val cardViewsByLink = mutableMapOf<String, View>()
    private val extraCategoryCache = LinkedHashMap<String, List<MovieItem>>()
    private val addedExtraCatKeys = LinkedHashSet<String>()
    private var extraCategoriesLoading = false
    private var extraRowsContainer: LinearLayout? = null
    private var continueWatchingRowRef: LinearLayout? = null
    private var continueWatchingInsertIdx: Int = -1
    private var extraShimmerRow: View? = null
    private var heroTextureView: TextureView? = null
    private var heroSurface: Surface? = null
    private var heroMediaPlayer: MediaPlayer? = null
    private var heroExoPlayer: ExoPlayer? = null
    private var inlineSpotPlayer: MediaPlayer? = null
    private var inlineSpotSurface: Surface? = null
    private var inlineSpotTexture: TextureView? = null
    private var inlineSpotBadgeRef: TextView? = null
    private var inlineSpotKey: String = ""
    private var inlineSpotRunnable: Runnable? = null
    private var heroVideoPlaying: Boolean = false
    private var heroMuted: Boolean = false
    private var heroTrailerLoadingKey: String = ""
    private var heroTrailerLoadStartedMs: Long = 0L
    private var launchScrim: View? = null
    private var lastScrollResetMs = 0L
    private val heroAutoSlideRun = object : Runnable {
        override fun run() {
            val waitingForTrailer = heroTrailerLoadingKey.isNotBlank() &&
                (SystemClock.elapsedRealtime() - heroTrailerLoadStartedMs) < 18_000L
            val focusedInContent = contentHost.findFocus() != null
            val exoPlaying = try { heroExoPlayer?.isPlaying == true } catch (_: Throwable) { false }
            val heroVisible = mainScroll.scrollY < dp(if (isCompact()) 120 else 60)
            if (waitingForTrailer && usesHeroShowcaseTab() && !detailDialogOpen && !heroVideoPlaying && !exoPlaying && !focusedInContent && heroVisible) {
                scheduleHeroAutoSlide(3_000L)
                return
            }
            if (usesHeroShowcaseTab() &&
                !detailDialogOpen &&
                !heroVideoPlaying &&
                !exoPlaying &&
                !focusedInContent &&
                !isFinishing &&
                !isDestroyed &&
                heroVisible
            ) {
                val pool = activeHeroPool()
                val userBrowsingOther = activePreviewKey.isNotBlank() && pool.none { it.link == activePreviewKey }
                if (pool.size > 1 && !userBrowsingOther) {
                    heroSlideDir = 1
                    heroIdx = (heroIdx + 1) % pool.size
                    val focusedInsideHero = heroContainer?.findFocus() != null
                    replaceHeroSlide(pool, autoFocusPlay = focusedInsideHero)
                }
            }
            scheduleHeroAutoSlide(if (heroVideoPlaying || exoPlaying) 25_000L else 7000L)
        }
    }

    private fun replaceHeroSlide(pool: List<MovieItem>, autoFocusPlay: Boolean) {
        val hc = heroContainer ?: run {
            homeBundle?.let { renderHome(it, autoFocusPlay = autoFocusPlay) }
            return
        }
        heroTrailerLoadingKey = ""
        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable = null
        heroMobileTrailerSeq++
        heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
        activePreviewKey = ""
        NetflixMotion.clearActiveFocusVisual()
        val next = buildHeroSection(pool, autoFocusPlay)
        val slideOffset = (heroSlideDir * dp(if (isCompact()) 48 else 26)).toFloat()
        next.alpha = 0f
        next.translationX = slideOffset
        hc.animate().cancel()
        hc.removeAllViews()
        hc.addView(next)
        next.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(if (isCompact()) 220L else 260L)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .start()
    }

    private fun stopInlineSpotlightVideo() {
        inlineSpotRunnable?.let { handler.removeCallbacks(it) }
        inlineSpotRunnable = null
        inlineSpotKey = ""
        try { inlineSpotPlayer?.stop() } catch (_: Throwable) {}
        try { inlineSpotPlayer?.reset() } catch (_: Throwable) {}
        try { inlineSpotPlayer?.release() } catch (_: Throwable) {}
        inlineSpotPlayer = null
        try { inlineSpotSurface?.release() } catch (_: Throwable) {}
        inlineSpotSurface = null
        try {
            inlineSpotTexture?.animate()?.cancel()
            inlineSpotTexture?.alpha = 0f
            inlineSpotTexture?.visibility = View.GONE
        } catch (_: Throwable) {}
        inlineSpotTexture = null
        try {
            inlineSpotBadgeRef?.text = if (isCompact()) "▶ PREVIEW" else "PREVIEW"
            inlineSpotBadgeRef?.setTextColor(Color.parseColor("#E4E4EA"))
        } catch (_: Throwable) {}
        inlineSpotBadgeRef = null
    }

    private fun pauseHeroVideoPlayback() {
        try { heroMediaPlayer?.let { if (it.isPlaying) it.pause() } } catch (_: Throwable) {}
        try { heroExoPlayer?.let { if (it.isPlaying || it.playWhenReady) it.playWhenReady = false } } catch (_: Throwable) {}
    }

    private fun resumeHeroVideoPlayback() {
        if (detailDialogOpen || activeTab != Tab.HOME || (isCompact() && mainScroll.scrollY > dp(180))) return
        if (!heroVideoPlaying) return
        try { heroMediaPlayer?.let { if (!it.isPlaying) it.start() } } catch (_: Throwable) {}
        try { heroExoPlayer?.let { if (!it.playWhenReady) it.playWhenReady = true } } catch (_: Throwable) {}
    }

    private fun stopHeroVideo() {
        heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable = null
        heroMobileTrailerSeq++
        stopInlineSpotlightVideo()
        val wasPlaying = heroVideoPlaying
        heroVideoPlaying = false
        try { if (wasPlaying) heroMediaPlayer?.stop() } catch (_: Throwable) {}
        try { heroMediaPlayer?.reset() } catch (_: Throwable) {}
        try { heroMediaPlayer?.release() } catch (_: Throwable) {}
        heroMediaPlayer = null
        try { heroExoPlayer?.release() } catch (_: Throwable) {}
        heroExoPlayer = null
        try { heroSurface?.release() } catch (_: Throwable) {}
        heroSurface = null
        try {
            heroTextureView?.animate()?.cancel()
            heroTextureView?.alpha = 0f
            heroTextureView?.visibility = View.GONE
        } catch (_: Throwable) {}
        // IMPORTANT: Keep heroTextureView reference intact so subsequent hovered films can autoplay trailers!
        try {
            heroBgImgRef?.animate()?.cancel()
            heroBgImgRef?.alpha = if (isCompact()) 1f else 0.88f
            heroLeftScrimRef?.animate()?.cancel()
            heroLeftScrimRef?.animate()?.alpha(1f)?.setDuration(260L)?.start()
            if (!heroPrimeMode && heroSynTvRef?.text?.isNotBlank() == true) {
                heroSynTvRef?.animate()?.cancel()
                heroSynTvRef?.animate()?.alpha(1f)?.setDuration(260L)?.start()
            }
            if (!heroPrimeMode && !tvTopBarHidden && usesHeroShowcaseTab()) {
                tvTopNavBar?.animate()?.cancel()
                tvTopNavBar?.animate()?.alpha(1f)?.setDuration(220L)?.start()
            }
        } catch (_: Throwable) {}
    }

    private fun enterFullCinemaTrailerMode() {
        try {
            // Keep movie synopsis & metadata ALWAYS visible while trailer plays — never hide description!
            heroLeftScrimRef?.animate()?.cancel()
            heroLeftScrimRef?.animate()?.alpha(0.68f)?.setDuration(360L)?.start()
            if (heroSynTvRef?.text?.isNotBlank() == true && (heroSynTvRef?.alpha ?: 0f) < 0.99f) {
                heroSynTvRef?.animate()?.cancel()
                heroSynTvRef?.animate()?.alpha(1f)?.setDuration(220L)?.start()
            }
            if (!heroPrimeMode && tvTopNavBar?.findFocus() == null && !tvTopBarHidden) {
                tvTopNavBar?.animate()?.cancel()
                tvTopNavBar?.animate()?.alpha(0.55f)?.setDuration(360L)?.start()
            }
        } catch (_: Throwable) {}
    }

    private fun applyImageTopBias(iv: ImageView, biasY: Float = 0.22f) {
        val d = iv.drawable ?: return
        val vw = iv.width.toFloat()
        val vh = iv.height.toFloat()
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        if (vw <= 0f || vh <= 0f || dw <= 0f || dh <= 0f) return
        val scale = maxOf(vw / dw, vh / dh)
        val dx = (vw - dw * scale) * 0.5f
        val dy = (vh - dh * scale) * biasY
        iv.scaleType = ImageView.ScaleType.MATRIX
        iv.imageMatrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
    }

    private fun applyCenterCropMatrix(tv: TextureView, videoW: Int, videoH: Int) {
        val viewW = tv.width.toFloat()
        val viewH = tv.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || videoW <= 0 || videoH <= 0) return
        val videoAspect = videoW.toFloat() / videoH.toFloat()
        val viewAspect = viewW / viewH
        val scaleX: Float
        val scaleY: Float
        if (videoAspect > viewAspect) {
            scaleX = videoAspect / viewAspect
            scaleY = 1f
        } else {
            scaleX = 1f
            scaleY = viewAspect / videoAspect
        }
        // Bias pivot slightly toward the top (0.22f) so actors' heads/faces are never cropped off!
        val m = Matrix()
        m.setScale(scaleX, scaleY, viewW / 2f, viewH * 0.22f)
        tv.setTransform(m)
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun playHeroWithExoPlayer(
        ytKey: String,
        videoUrl: String,
        audioUrl: String?,
        tvVideo: TextureView,
        bgImg: ImageView,
        onErrorFallback: (() -> Unit)? = null
    ) {
        stopHeroVideo()
        heroTextureView = tvVideo
        val dsFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(6_000)
            .setReadTimeoutMs(12_000)
        // Fast-start trailer buffer: show frame 1 in ~550ms instead of waiting for ExoPlayer's default 2,500ms!
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 4_000,
                /* maxBufferMs = */ 15_000,
                /* bufferForPlaybackMs = */ 550,
                /* bufferForPlaybackAfterRebufferMs = */ 1_200
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val ep = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()
        heroExoPlayer = ep
        ep.repeatMode = Player.REPEAT_MODE_ONE
        ep.volume = if (heroMuted) 0f else 1f
        val videoSrc = ProgressiveMediaSource.Factory(dsFactory)
            .createMediaSource(MediaItem.fromUri(videoUrl))
        val mediaSrc = if (!audioUrl.isNullOrBlank()) {
            val audioSrc = ProgressiveMediaSource.Factory(dsFactory)
                .createMediaSource(MediaItem.fromUri(audioUrl))
            MergingMediaSource(videoSrc, audioSrc)
        } else {
            videoSrc
        }
        ep.setMediaSource(mediaSrc)
        ep.setVideoTextureView(tvVideo)
        val startedAt = SystemClock.elapsedRealtime()
        ep.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (heroExoPlayer === ep && heroTextureView === tvVideo && videoSize.width > 0 && videoSize.height > 0) {
                    applyCenterCropMatrix(tvVideo, videoSize.width, videoSize.height)
                }
            }

            override fun onRenderedFirstFrame() {
                if (heroExoPlayer !== ep || heroTextureView !== tvVideo) return
                heroVideoPlaying = true
                if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                bgImg.animate().cancel()
                bgImg.animate().alpha(0f).setDuration(320L).start()
                tvVideo.visibility = View.VISIBLE
                tvVideo.animate().cancel()
                tvVideo.animate().alpha(1f).setDuration(360L).start()
                enterFullCinemaTrailerMode()
                scheduleHeroAutoSlide(25_000L)
                if (videoUrl.startsWith("http") && audioUrl.isNullOrBlank()) {
                    TrailerStreamResolver.cacheInBackground(this@MainActivity, ytKey, videoUrl)
                }
                Log.d("HeroTrailer", "Trailer ExoPlayer first frame $ytKey (audio=${!audioUrl.isNullOrBlank()}) in ${SystemClock.elapsedRealtime() - startedAt}ms")
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (heroExoPlayer !== ep || heroTextureView !== tvVideo) return
                if (state == Player.STATE_READY) {
                    if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (heroExoPlayer !== ep) return
                Log.w("HeroTrailer", "Trailer ExoPlayer error for $ytKey: ${error.errorCodeName}")
                SnapAnyTrailerClient.invalidate(ytKey)
                if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                stopHeroVideo()
                onErrorFallback?.invoke()
            }
        })
        tvVideo.visibility = View.VISIBLE
        ep.prepare()
        ep.playWhenReady = (!isCompact() || mainScroll.scrollY <= dp(180)) && !detailDialogOpen && activeTab == Tab.HOME
        Log.d("HeroTrailer", "Trailer ExoPlayer prepare $ytKey")
    }

    private fun setHeroAudioMuted(muted: Boolean) {
        heroMuted = muted
        val vol = if (muted) 0f else 1f
        try {
            heroMediaPlayer?.setVolume(vol, vol)
            heroExoPlayer?.volume = vol
        } catch (_: Throwable) {}
    }

    private fun scheduleHeroAutoSlide(delayMs: Long = 7000L) {
        handler.removeCallbacks(heroAutoSlideRun)
        if ((activeTab == Tab.HOME || usesHeroShowcaseTab()) && !detailDialogOpen && !isFinishing && !isDestroyed) {
            handler.postDelayed(heroAutoSlideRun, delayMs)
        }
    }

    private lateinit var rootFrame: FrameLayout
    private lateinit var mainScroll: ScrollView
    private lateinit var contentHost: LinearLayout
    private lateinit var headerBar: LinearLayout
    private lateinit var apiChip: TextView
    private lateinit var searchBarWrap: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var searchHistoryScroll: HorizontalScrollView
    private lateinit var searchHistoryRow: LinearLayout
    private val navTabViews = mutableMapOf<Tab, TextView>()

    private val quickGenres = listOf(
        GenreItem("Action", "/genre/action"),
        GenreItem("Sci-Fi", "/genre/sci-fi"),
        GenreItem("Thriller", "/genre/thriller"),
        GenreItem("Horror", "/genre/horror"),
        GenreItem("Drama", "/genre/drama"),
        GenreItem("Comedy", "/genre/comedy"),
        GenreItem("Crime", "/genre/crime")
    )

    private fun dp(v: Int): Int = UiStyle.dp(this, v)
    private fun isCompact(): Boolean = resources.displayMetrics.widthPixels < dp(680)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DohNetwork.init(this)
        Lk21Client.init(this)
        PosterLoader.init(this)
        DohNetwork.prefetchHosts(
            listOf("lk21.de", "tv14.lk21official.cc", "drama.mu", "tv.nontondrama.vip", "tv1.nontondrama.vip", "api-cdn.sera.ai.id", "nontonin.sera.ai.id", "api.themoviedb.org", "image.tmdb.org")
        )
        TrailerStreamResolver.warmUp(this)
        UiStyle.applySystemBarStyle(this)

        buildShell()
        setupNobarLobbyHooks()
        if (savedInstanceState == null) {
            showIntroSplash()
        }
        loadHome(showSkeleton = true)
        NobarDialog.handleDeepLink(this, intent?.data)
        handler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                AppUpdater.checkAndPrompt(this, !isCompact())
            }
        }, 1500L)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        NobarDialog.handleDeepLink(this, intent?.data)
    }

    private var nobarLobbyBar: LinearLayout? = null
    private var nobarLobbyText: TextView? = null

    private fun setupNobarLobbyHooks() {
        NobarLobbyManager.onStateChanged = {
            runOnUiThread { refreshNobarLobbyBar() }
        }
        NobarLobbyManager.onToast = { msg ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
        NobarLobbyManager.onMediaSelectedByHost = { media, playback, byName ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed && !NobarLobbyManager.playerActive) {
                    Toast.makeText(this, "$byName memilih ${media.title}", Toast.LENGTH_SHORT).show()
                    val info = NobarRoomInfo(
                        code = NobarLobbyManager.code,
                        hostId = NobarLobbyManager.hostId,
                        hostName = NobarLobbyManager.members.firstOrNull { it.isHost }?.name ?: byName,
                        controlMode = NobarLobbyManager.controlMode,
                        memberCount = NobarLobbyManager.members.size,
                        media = media,
                        playback = playback,
                        serverTime = System.currentTimeMillis()
                    )
                    NobarDialog.launchFromRoomInfo(this, info, NobarLobbyManager.myName, NobarLobbyManager.myClientId)
                }
            }
        }
        refreshNobarLobbyBar()
    }

    private fun refreshNobarLobbyBar() {
        if (!NobarLobbyManager.isActive) {
            nobarLobbyBar?.visibility = View.GONE
            return
        }
        var bar = nobarLobbyBar
        if (bar == null) {
            val tv = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 12.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            nobarLobbyText = tv
            fun barBtn(label: String, bgHex: String, fgHex: String, onClick: () -> Unit) = TextView(this).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                textSize = 12f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(6)
                }
                setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
                NetflixMotion.attachTvFocus(
                    this,
                    UiStyle.roundedBox(this@MainActivity, bgHex, "#00000000", 6, 1),
                    UiStyle.roundedBox(this@MainActivity, bgHex, "#FFFFFF", 6, 2),
                    scale = 1.04f
                )
            }
            bar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = UiStyle.roundedBox(this@MainActivity, "#F4161619", "#2E2E34", 10, 1)
                setPadding(dp(14), dp(10), dp(10), dp(10))
                elevation = dp(20).toFloat()
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM
                ).apply {
                    val mH = if (isCompact()) dp(12) else dp(48)
                    val mB = if (isCompact()) dp(68) else dp(20)
                    setMargins(mH, 0, mH, mB)
                }
                addView(tv)
                addView(barBtn("Grup", "#FFFFFF", "#000000") { NobarDialog.showLobbyDialog(this@MainActivity) })
                addView(barBtn("Salin Link", "#27272C", "#FFFFFF") { NobarDialog.copyJoinLink(this@MainActivity, NobarLobbyManager.code) })
                addView(barBtn("Keluar", "#27272C", "#F87171") { NobarLobbyManager.leave() })
            }
            rootFrame.addView(bar)
            nobarLobbyBar = bar
        }
        val count = NobarLobbyManager.members.size.coerceAtLeast(if (NobarLobbyManager.connected) 1 else 0)
        val cm = NobarLobbyManager.currentMedia
        val status = when {
            !NobarLobbyManager.connected -> "Menghubungkan..."
            cm != null -> cm.title
            NobarLobbyManager.isHost -> "Pilih film untuk mulai"
            else -> "Menunggu host"
        }
        nobarLobbyText?.text = "Grup ${NobarLobbyManager.code}  ·  $count orang  ·  $status"
        bar.visibility = View.VISIBLE
        bar.bringToFront()
    }

    private fun showIntroSplash() {
        splashDone = false
        val splash = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0B0D"))
            isClickable = true
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val glow = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(Color.parseColor("#55E50914"), Color.TRANSPARENT)
                gradientType = GradientDrawable.RADIAL_GRADIENT
                gradientRadius = dp(180).toFloat()
            }
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(dp(340), dp(340), Gravity.CENTER)
        }
        val logo = NetflixMotion.buildNetflixWordmark(this, if (isCompact()) 48 else 64).apply {
            alpha = 0.25f
            scaleX = 0.84f
            scaleY = 0.84f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(if (isCompact()) 48 else 64),
                Gravity.CENTER
            )
        }
        splash.addView(glow)
        splash.addView(logo)
        rootFrame.addView(splash)
        splashOverlay = splash

        glow.animate().alpha(0.9f).setDuration(600L).start()
        logo.animate()
            .alpha(1f)
            .scaleX(1.06f)
            .scaleY(1.06f)
            .setDuration(520L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
            .withEndAction {
                logo.animate().scaleX(1f).scaleY(1f).setDuration(240L).start()
            }
            .start()
        // Never keep splash longer than 1.8s even on slow networks
        handler.postDelayed({ dismissIntroSplash() }, 1800L)
    }

    private fun dismissIntroSplash() {
        if (splashDone) return
        splashDone = true
        val splash = splashOverlay ?: return
        splashOverlay = null
        splash.animate()
            .alpha(0f)
            .setDuration(320L)
            .withEndAction {
                try { rootFrame.removeView(splash) } catch (_: Throwable) {}
            }
            .start()
    }

    internal fun dismissIntroSplashNow() {
        splashDone = true
        val splash = splashOverlay ?: return
        splashOverlay = null
        splash.animate().cancel()
        try { rootFrame.removeView(splash) } catch (_: Throwable) {}
    }

    override fun onResume() {
        super.onResume()
        AppUpdater.resumePendingInstall(this)
        NobarLobbyManager.reconnectIfNeeded()
        refreshNobarLobbyBar()
        DiscordPresenceClient.clearPresenceIfNotTest()
        NetflixMotion.resetZoomState(rootFrame, launchScrim)
        launchScrim = null
        Lk21Client.init(this)
        if (::apiChip.isInitialized) apiChip.text = AppSettings.apiModeShortLabel(this)
        // Always refresh Continue Watching row in-place when returning from PlayerActivity (NEVER rebuild the entire Home!)
        val cur = homeBundle
        if (cur != null && activeTab == Tab.HOME) {
            val freshHist = WatchHistoryStore.list(this)
            if (freshHist != cur.history) {
                homeBundle = cur.copy(history = freshHist)
                if (AppSettings.showContinueWatching(this)) {
                    val oldRow = continueWatchingRowRef
                    val parent = oldRow?.parent as? LinearLayout
                    if (oldRow != null && parent != null) {
                        val idx = parent.indexOfChild(oldRow)
                        parent.removeViewAt(idx)
                        val newRow = if (freshHist.isNotEmpty()) buildContinueWatchingRow(freshHist) else null
                        if (newRow != null) parent.addView(newRow, idx)
                        continueWatchingRowRef = newRow
                    } else if (freshHist.isNotEmpty() && continueWatchingInsertIdx in 0..contentHost.childCount) {
                        val newRow = buildContinueWatchingRow(freshHist)
                        contentHost.addView(newRow, continueWatchingInsertIdx)
                        continueWatchingRowRef = newRow
                    }
                }
            }
            resumeHeroVideoPlayback()
            scheduleHeroAutoSlide(7000L)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(heroAutoSlideRun)
        heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable = null
        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
        pauseHeroVideoPlayback()
        stopInlineSpotlightVideo()
        super.onPause()
    }

    override fun onStop() {
        // Reset transition zoom & black scrim cleanly AFTER PlayerActivity fully covers Home.
        if (launchScrim != null) {
            NetflixMotion.resetZoomState(rootFrame, launchScrim)
            launchScrim = null
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacks(searchDebounceRun)
        handler.removeCallbacks(heroAutoSlideRun)
        prefetchRunnable?.let { handler.removeCallbacks(it) }
        heroPreviewRunnable?.let { handler.removeCallbacks(it) }
        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
        stopHeroVideo()
        heroAnim?.cancel()
        genrePopup?.dismiss()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CloudflareVerifyActivity.RESULT_VERIFIED && resultCode == CloudflareVerifyActivity.RESULT_VERIFIED) {
            Toast.makeText(this, "Terverifikasi! Memuat ulang katalog…", Toast.LENGTH_SHORT).show()
            loadHome(showSkeleton = true)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (genrePopup?.isShowing == true) {
            genrePopup?.dismiss()
            return
        }
        if (searchBarWrap.visibility == View.VISIBLE && activeTab != Tab.SEARCH) {
            closeSearchBar()
            return
        }
        // Modern Smart TV UX: Back in TV Search returns straight to Home.
        if (!isCompact() && activeTab == Tab.SEARCH) {
            exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 650L
            primeSearchRoot?.clearFocus()
            switchTab(Tab.HOME)
            return
        }
        // Back while scrolled down in Hero showcase exits Prime Browse smoothly without jitter/focus loops!
        if (!isCompact() && usesHeroShowcaseTab() && (heroPrimeMode || mainScroll.scrollY > dp(24))) {
            exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 650L
            contentHost.clearFocus()
            if (mainScroll.scrollY > dp(900)) {
                mainScroll.scrollTo(0, 0)
            } else {
                mainScroll.smoothScrollTo(0, 0)
            }
            setHeroPrimeBrowseMode(false)
            setTvTopBarVisible(true)
            val heroTarget = heroCtaRowRef?.getChildAt(0) ?: tvTopPillBtns[activeTab]
            heroTarget?.post { heroTarget.requestFocus() }
            return
        }
        if (!isCompact() && !usesHeroShowcaseTab() && mainScroll.scrollY > dp(24)) {
            contentHost.clearFocus()
            if (mainScroll.scrollY > dp(900)) {
                mainScroll.scrollTo(0, 0)
            } else {
                mainScroll.smoothScrollTo(0, 0)
            }
            setTvTopBarVisible(true)
            (tvTopPillBtns[activeTab] ?: tvTopIconBtns[activeTab])?.post {
                (tvTopPillBtns[activeTab] ?: tvTopIconBtns[activeTab])?.requestFocus()
            }
            return
        }
        // On any non-Home tab at the top, 1 press returns directly to Home (no extra focus trap!).
        if (activeTab != Tab.HOME) {
            exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 650L
            switchTab(Tab.HOME)
            return
        }
        val topNav = tvTopNavBar
        if (!isCompact() && topNav != null && topNav.findFocus() == null) {
            setTvTopBarVisible(true)
            (tvTopPillBtns[Tab.HOME] ?: tvTopIconBtns[Tab.HOME] ?: topNav).requestFocus()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastRootBackMs < 2000L) {
            finish()
        } else {
            lastRootBackMs = now
            Toast.makeText(this, "Tekan kembali lagi untuk keluar", Toast.LENGTH_SHORT).show()
        }
    }

    /** True 100% full-bleed cinema hero extending seamlessly top-to-bottom behind the peeking row! */
    private fun pinnedHeroHeight(): Int = resources.displayMetrics.heightPixels

    /** Top edge where Row 1 peeks over the soft bottom fade of the 100% full-bleed hero. */
    private fun heroPeekTopMargin(): Int =
        (resources.displayMetrics.heightPixels * 0.74f).toInt().coerceIn(dp(380), dp(540))

    private fun primeHeroHeight(): Int =
        (resources.displayMetrics.heightPixels * 0.52f).toInt().coerceIn(dp(260), dp(380))

    /** Right-aligned wide 16:9 theater width in browse-down mode so banners & trailers NEVER zoom 2x or crop heads! */
    private fun primeHeroMediaWidth(h: Int): Int =
        (h * (16f / 9f) * 1.15f).toInt().coerceIn(h, resources.displayMetrics.widthPixels)

    private fun setPrimeMiniRailVisible(visible: Boolean) {
        val rail = primeMiniRail ?: return
        val railScrim = rootFrame.findViewWithTag<View>("prime_rail_scrim")
        rail.animate().cancel()
        railScrim?.animate()?.cancel()
        if (visible) {
            rail.visibility = View.VISIBLE
            rail.animate().alpha(1f).translationX(0f).setDuration(180L).start()
            railScrim?.visibility = View.VISIBLE
            railScrim?.animate()?.alpha(1f)?.setDuration(180L)?.start()
        } else {
            railScrim?.animate()?.alpha(0f)?.setDuration(160L)?.withEndAction {
                if (activeTab != Tab.SEARCH && !heroPrimeMode) railScrim.visibility = View.GONE
            }?.start()
            rail.animate().alpha(0f).translationX(-dp(28).toFloat()).setDuration(160L)
                .withEndAction {
                    if (rail.alpha < 0.05f && activeTab != Tab.SEARCH && !heroPrimeMode) {
                        rail.visibility = View.GONE
                    }
                }.start()
        }
        for ((t, holder) in primeRailIcons) {
            val active = t == activeTab
            val iv = holder.getChildAt(0) as? ImageView
            iv?.setColorFilter(if (active) Color.WHITE else Color.parseColor("#B0B0BC"))
            NetflixMotion.attachTvFocus(
                holder,
                UiStyle.roundedBox(this, if (active) "#36FFFFFF" else "#00000000", if (active) "#55FFFFFF" else "#00000000", 8, if (active) 1 else 0),
                UiStyle.roundedBox(this, "#E5FFFFFF", "#FFFFFF", 8, 2),
                scale = 1.08f
            )
            // Keep icon visible on white focus fill
            val prevF = holder.onFocusChangeListener
            holder.setOnFocusChangeListener { v, hasFocus ->
                prevF?.onFocusChange(v, hasFocus)
                iv?.setColorFilter(if (hasFocus) Color.BLACK else if (t == activeTab) Color.WHITE else Color.parseColor("#B0B0BC"))
            }
        }
    }

    private fun setHeroPrimeBrowseMode(active: Boolean) {
        if (!usesHeroShowcaseTab()) return
        if (heroPrimeMode == active) return
        heroPrimeMode = active
        if (active) {
            handler.removeCallbacks(heroAutoSlideRun)
            setTvTopBarVisible(false)
            setPrimeMiniRailVisible(true)
            heroCtaRowRef?.visibility = View.GONE
            heroDotRowRef?.visibility = View.GONE
            heroPrimeBadgeRef?.visibility = View.VISIBLE
            heroInfoColRef?.let { ic ->
                ic.setPadding(dp(60), dp(12), dp(44), dp(14))
                ic.layoutParams = (ic.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                }
            }
            heroTitleLogoRef?.let { lg ->
                lg.layoutParams = (lg.layoutParams as LinearLayout.LayoutParams).apply {
                    height = dp(52)
                    bottomMargin = dp(6)
                }
            }
        } else {
            setTvTopBarVisible(true)
            setPrimeMiniRailVisible(false)
            heroCtaRowRef?.visibility = View.VISIBLE
            heroDotRowRef?.visibility = View.VISIBLE
            heroPrimeBadgeRef?.visibility = View.GONE
            heroInfoColRef?.let { ic ->
                val bottomClear = (pinnedHeroHeight() - heroPeekTopMargin()) + dp(18)
                ic.setPadding(dp(60), dp(60), dp(44), bottomClear)
                ic.layoutParams = (ic.layoutParams as FrameLayout.LayoutParams).apply {
                    gravity = Gravity.BOTTOM or Gravity.START
                }
            }
            heroDotRowRef?.let { dr ->
                val bottomClear = (pinnedHeroHeight() - heroPeekTopMargin()) + dp(26)
                dr.layoutParams = (dr.layoutParams as FrameLayout.LayoutParams).apply {
                    bottomMargin = bottomClear
                }
            }
            heroTitleLogoRef?.let { lg ->
                lg.layoutParams = (lg.layoutParams as LinearLayout.LayoutParams).apply {
                    height = dp(76)
                    bottomMargin = dp(8)
                }
            }
        }
        val ph = pinnedHeroHost ?: return
        val mediaFrame = heroMediaFrameRef
        val mediaFade = heroMediaLeftFadeRef
        val fullW = resources.displayMetrics.widthPixels
        val startH = ph.layoutParams.height
        val targetH = if (active) primeHeroHeight() else pinnedHeroHeight()
        val startMW = mediaFrame?.let { if (it.width > 0) it.width else if (it.layoutParams.width > 0) it.layoutParams.width else fullW } ?: fullW
        val targetMW = if (active) primeHeroMediaWidth(targetH) else fullW
        mediaFade?.animate()?.cancel()
        mediaFade?.let { mf ->
            if (active) {
                mf.visibility = View.VISIBLE
                mf.animate().alpha(1f).setDuration(220L).start()
            } else {
                mf.animate().alpha(0f).setDuration(180L).withEndAction {
                    if (!heroPrimeMode) mf.visibility = View.GONE
                }.start()
            }
        }
        if (!active && activePreviewKey.isNotBlank()) {
            // Returning UP to the top Hero ALWAYS restores the main featured banner!
            val pool = activeHeroPool()
            heroPreviewRunnable?.let { handler.removeCallbacks(it) }
            heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
            heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
            heroPreviewSeq++
            activePreviewKey = ""
            stopHeroVideo()
            if (pool.isNotEmpty()) {
                heroSlideDir = -1
                ph.layoutParams = ph.layoutParams.apply { height = targetH }
                (mainScroll.layoutParams as? FrameLayout.LayoutParams)?.let {
                    it.topMargin = heroPeekTopMargin()
                    mainScroll.layoutParams = it
                }
                replaceHeroSlide(pool, autoFocusPlay = true)
                return
            }
        }
        if (startH != targetH || startMW != targetMW) {
            primeHeightAnim?.cancel()
            val fadeView = rootFrame.findViewWithTag<View>("tv_scroll_fade")
            fadeView?.visibility = View.GONE
            val scLp = mainScroll.layoutParams as? FrameLayout.LayoutParams
            val fadeLp = fadeView?.layoutParams as? FrameLayout.LayoutParams
            val startTopM = scLp?.topMargin ?: startH
            val targetTopM = if (active) targetH else heroPeekTopMargin()
            primeHeightAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 220L
                interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    val h = (startH + (targetH - startH) * f).toInt()
                    val topM = (startTopM + (targetTopM - startTopM) * f).toInt()
                    ph.layoutParams = ph.layoutParams.apply { height = h }
                    if (mediaFrame != null) {
                        val mw = (startMW + (targetMW - startMW) * f).toInt()
                        mediaFrame.layoutParams = (mediaFrame.layoutParams as FrameLayout.LayoutParams).apply {
                            width = if (!active && f >= 0.99f) ViewGroup.LayoutParams.MATCH_PARENT else mw
                        }
                        heroBgImgRef?.let { applyImageTopBias(it) }
                        heroBgPrevImgRef?.let { if (it.visibility == View.VISIBLE) applyImageTopBias(it) }
                        heroMediaPlayer?.let { mp ->
                            val tv = heroTextureView
                            if (tv != null && heroVideoPlaying) applyCenterCropMatrix(tv, mp.videoWidth, mp.videoHeight)
                        }
                    }
                    if (scLp != null) {
                        scLp.topMargin = topM
                        mainScroll.layoutParams = scLp
                    }
                    if (fadeLp != null) {
                        fadeLp.topMargin = topM
                        fadeView.layoutParams = fadeLp
                    }
                }
                start()
            }
        }
    }

    private fun setTvTopBarVisible(visible: Boolean, force: Boolean = false) {
        val bar = tvTopNavBar ?: return
        if (visible && activeTab == Tab.SEARCH) return
        if (!force && visible && !tvTopBarHidden && bar.alpha >= 0.99f && bar.translationY == 0f) return
        if (!force && !visible && tvTopBarHidden) return
        if (!force && !visible && bar.findFocus() != null) return
        tvTopBarHidden = !visible
        bar.animate().cancel()
        if (visible) {
            bar.visibility = View.VISIBLE
            bar.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(200L)
                .start()
        } else {
            if (force) {
                bar.clearFocus()
                bar.translationY = -(if (bar.height > 0) bar.height.toFloat() else dp(62).toFloat())
                bar.alpha = 0f
                bar.visibility = View.GONE
            } else {
                val h = if (bar.height > 0) bar.height.toFloat() else dp(62).toFloat()
                bar.animate()
                    .translationY(-h)
                    .alpha(0f)
                    .setDuration(200L)
                    .start()
            }
        }
    }

    private fun syncTvLayoutForTab(tab: Tab) {
        if (isCompact()) return
        if (tab == Tab.SEARCH) {
            heroPrimeMode = false
            setTvTopBarVisible(false, force = true)
            pinnedHeroHost?.visibility = View.GONE
            mainScroll.visibility = View.GONE
            headerBar.visibility = View.GONE
            rootFrame.findViewWithTag<View>("tv_scroll_fade")?.visibility = View.GONE
            if (primeSearchRoot == null) {
                val ps = buildPrimeTvSearchView()
                primeSearchRoot = ps
                rootFrame.addView(ps)
                primeMiniRail?.bringToFront()
            }
            primeSearchRoot?.visibility = View.VISIBLE
            setPrimeMiniRailVisible(true)
            refreshPrimeSearchView()
            primeSearchFirstKey?.post { primeSearchFirstKey?.requestFocus() }
            return
        }
        primeSearchRoot?.visibility = View.GONE
        mainScroll.visibility = View.VISIBLE
        headerBar.visibility = View.VISIBLE
        tvTopNavBar?.visibility = View.VISIBLE
        if (!usesHeroShowcaseTab(tab)) {
            heroPrimeMode = false
            setPrimeMiniRailVisible(false)
        }
        setTvTopBarVisible(true)
        val lp = mainScroll.layoutParams as? FrameLayout.LayoutParams ?: return
        val desiredTop = if (usesHeroShowcaseTab(tab) && pinnedHeroHost?.childCount ?: 0 > 0) {
            pinnedHeroHost?.visibility = View.VISIBLE
            val h = if (heroPrimeMode) primeHeroHeight() else pinnedHeroHeight()
            pinnedHeroHost?.layoutParams = pinnedHeroHost?.layoutParams?.apply { height = h }
            if (heroPrimeMode) h else heroPeekTopMargin()
        } else {
            pinnedHeroHost?.visibility = View.GONE
            dp(68)
        }
        if (lp.topMargin != desiredTop) {
            lp.topMargin = desiredTop
            mainScroll.layoutParams = lp
        }
        rootFrame.findViewWithTag<View>("tv_scroll_fade")?.visibility = View.GONE
    }

    private fun buildShell() {
        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor(NetflixMotion.BG_HOME))
        }

        val compact = isCompact()

        // Modern TV: fixed pinned top billboard stage (live-updates as you highlight any card below!)
        if (!compact) {
            val ph = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor(NetflixMotion.BG_HOME))
                clipChildren = true
                clipToPadding = true
                visibility = View.GONE
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    pinnedHeroHeight(),
                    Gravity.TOP
                )
            }
            pinnedHeroHost = ph
            rootFrame.addView(ph)
        }

        mainScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            clipChildren = false
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                if (!compact) topMargin = dp(68)
            }
        }
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, if (compact) 0 else dp(12), 0, if (compact) dp(116) else dp(72))
        }
        mainScroll.addView(contentHost)
        rootFrame.addView(mainScroll)

        // Header bar: full top nav on mobile; floating search input under top pill nav on TV
        headerBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = false
            isFocusable = false
            background = if (compact) UiStyle.verticalGradient("#D8000000", "#88000000", "#00000000") else null
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            ).apply {
                if (!compact) topMargin = dp(64)
            }
        }
        if (compact) {
            headerBar.addView(buildTopNavRow())
            headerBar.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#28FFFFFF"))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            })
        }
        headerBar.addView(buildSearchRow())
        headerBar.addView(buildSearchHistoryBar())
        rootFrame.addView(headerBar)
        if (compact) {
            UiStyle.applySafeInsets(this, headerBar, 0, dp(4), 0, 0)
            headerBar.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (!isCompact() || activeTab == Tab.HOME) return@addOnLayoutChangeListener
                val sp = browseTopSpacerRef ?: return@addOnLayoutChangeListener
                val wantH = (v.height + dp(8)).coerceAtLeast(statusBarHeightPx() + dp(60))
                val lp = sp.layoutParams
                if (lp != null && lp.height != wantH) {
                    lp.height = wantH
                    sp.layoutParams = lp
                }
            }
            val bNav = buildMobileBottomNav()
            mobileBottomNav = bNav
            rootFrame.addView(bNav)
        } else {
            val topBar = buildTvFloatingTopBar()
            tvTopNavBar = topBar
            rootFrame.addView(topBar)
        // Make scrollEdgeFade ultra-soft so the full-bleed Hero video melts cleanly behind Row 1!
            val scrollEdgeFade = View(this).apply {
                isClickable = false
                isFocusable = false
                background = UiStyle.verticalGradient("#0008080A", "#6608080A", "#E608080A")
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(32),
                    Gravity.TOP
                ).apply {
                    topMargin = heroPeekTopMargin()
                }
                tag = "tv_scroll_fade"
            }
            rootFrame.addView(scrollEdgeFade)
            // Soft dark fade scrim behind the left mini rail so scrolled cards melt cleanly behind icons
            val railScrim = View(this).apply {
                tag = "prime_rail_scrim"
                visibility = View.GONE
                alpha = 0f
                isClickable = false
                isFocusable = false
                elevation = dp(22).toFloat()
                background = UiStyle.horizontalGradient("#F208080A", "#B808080A", "#0008080A")
                layoutParams = FrameLayout.LayoutParams(
                    dp(58),
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.START
                )
            }
            rootFrame.addView(railScrim)
            val miniRail = buildPrimeMiniRail()
            primeMiniRail = miniRail
            rootFrame.addView(miniRail)
        }

        mainScroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (isCompact()) {
                if (scrollY > dp(32)) {
                    headerBar.setBackgroundColor(Color.parseColor("#FF0A0A0E"))
                } else {
                    headerBar.background = UiStyle.verticalGradient("#D8000000", "#88000000", "#00000000")
                }
            } else {
                // Amazon Prime TV style: top bar auto-hides on scroll down, mini left rail appears; top restores on scroll up!
                val exitingPrime = SystemClock.elapsedRealtime() < exitingPrimeUntilMs
                val topFocused = tvTopNavBar?.findFocus() != null
                if (usesHeroShowcaseTab()) {
                    val contentFocused = contentHost.findFocus() != null
                    if (!exitingPrime && (scrollY > dp(48) || contentFocused)) {
                        setHeroPrimeBrowseMode(true)
                    } else if (scrollY <= dp(18) && !contentFocused) {
                        setHeroPrimeBrowseMode(false)
                    }
                } else {
                    if (!exitingPrime && scrollY > dp(64) && !topFocused && activeTab != Tab.SEARCH) {
                        setTvTopBarVisible(false)
                    } else if (scrollY <= dp(36) || topFocused || activeTab == Tab.SEARCH) {
                        setTvTopBarVisible(true)
                    }
                }
            }
            if (isCompact()) {
                if (scrollY > dp(180)) {
                    pauseHeroVideoPlayback()
                    heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
                    heroMobileTrailerRunnable = null
                    stopInlineSpotlightVideo()
                } else if (!detailDialogOpen && activeTab == Tab.HOME) {
                    resumeHeroVideoPlayback()
                }
            } else if (!detailDialogOpen && activeTab == Tab.HOME) {
                resumeHeroVideoPlayback()
            }
            if (supportsInfiniteScroll() && browseHasMore && !browseLoadingMore && contentHost.height > 0) {
                if (scrollY + mainScroll.height >= contentHost.height - dp(420)) {
                    loadMoreBrowseItems()
                }
            }
        }

        setContentView(rootFrame)
    }

    private fun buildTvFloatingTopBar(): FrameLayout {
        tvTopPillBtns.clear()
        tvTopIconBtns.clear()
        val bar = FrameLayout(this).apply {
            setPadding(dp(36), dp(10), dp(36), dp(6))
            background = UiStyle.verticalGradient("#E608080A", "#7708080A", "#0008080A")
            elevation = dp(20).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58),
                Gravity.TOP
            )
        }

        // Left: Crisp red NONTONIN wordmark sized cleanly to match the pill nav
        val brand = NetflixMotion.buildNetflixWordmark(this, 28).apply {
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(38),
                Gravity.START or Gravity.CENTER_VERTICAL
            )
            setOnClickListener { switchTab(Tab.HOME) }
        }
        bar.addView(brand)

        // Center: Calm translucent glass pill capsule (4 primary tabs only — Search/Filter/My Nontonin live in left rail!)
        val pillHost = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = UiStyle.roundedBox(this@MainActivity, "#8812121A", "#26FFFFFF", 99, 1)
            elevation = dp(8).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val navTabs = listOf(
            "Home" to Tab.HOME,
            "Series" to Tab.SERIES,
            "Film" to Tab.MOVIES,
            "Anime" to Tab.ANIME
        )
        for ((label, tab) in navTabs) {
            val active = tab == activeTab
            val pill = TextView(this).apply {
                text = label
                setTextColor(if (active) Color.WHITE else Color.parseColor("#C8C8D2"))
                textSize = 13f
                typeface = UiStyle.fontBody(this@MainActivity, if (active) 700 else 500)
                setPadding(dp(16), dp(7), dp(16), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(2) }
                setOnClickListener {
                    NetflixMotion.bounceClick(this) { switchTab(tab) }
                }
            }
            NetflixMotion.attachTvFocus(
                pill,
                UiStyle.roundedBox(this, if (active) "#30FFFFFF" else "#00000000", if (active) "#38FFFFFF" else "#00000000", 99, if (active) 1 else 0),
                UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2),
                scale = 1.06f,
                elevationDp = 6
            )
            val prevF = pill.onFocusChangeListener
            pill.setOnFocusChangeListener { fv, hasFocus ->
                prevF?.onFocusChange(fv, hasFocus)
                pill.setTextColor(if (hasFocus) Color.BLACK else if (tab == activeTab) Color.WHITE else Color.parseColor("#C8C8D2"))
                if (hasFocus) setTvTopBarVisible(true)
            }
            tvTopPillBtns[tab] = pill
            pillHost.addView(pill)
        }
        bar.addView(pillHost)

        // Right: Minimal Search & Settings icons only (no redundant History button!)
        val rightWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        }
        val searchIconBtn = FrameLayout(this).apply {
            val sz = dp(34)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(8) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_search)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
            setOnClickListener { NetflixMotion.bounceClick(this) { openSearchScreen() } }
        }
        NetflixMotion.attachTvFocus(
            searchIconBtn,
            UiStyle.roundedBox(this, "#8812121A", "#26FFFFFF", 99, 1),
            UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2),
            scale = 1.08f
        )
        val prevSrchF = searchIconBtn.onFocusChangeListener
        searchIconBtn.setOnFocusChangeListener { fv, hasFocus ->
            prevSrchF?.onFocusChange(fv, hasFocus)
            (searchIconBtn.getChildAt(0) as? ImageView)?.setColorFilter(if (hasFocus) Color.BLACK else Color.WHITE)
            if (hasFocus) setTvTopBarVisible(true)
        }
        // Clean Nobar button for Android TV (vector icon + label, monochrome Netflix style)
        val tvNobarIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_nobar)
            setColorFilter(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
        }
        val tvNobarText = TextView(this).apply {
            text = "Nobar"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = UiStyle.fontBody(this@MainActivity, 600)
        }
        val tvNobarBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(0), dp(14), dp(0))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { marginEnd = dp(8) }
            addView(tvNobarIcon)
            addView(tvNobarText)
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    NobarDialog.showHubDialog(this@MainActivity)
                }
            }
        }
        NetflixMotion.attachTvFocus(
            tvNobarBtn,
            UiStyle.roundedBox(this, "#99141418", "#33FFFFFF", 99, 1),
            UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2),
            scale = 1.07f
        )
        val prevNobarF = tvNobarBtn.onFocusChangeListener
        tvNobarBtn.setOnFocusChangeListener { fv, hasFocus ->
            prevNobarF?.onFocusChange(fv, hasFocus)
            val fg = if (hasFocus) Color.BLACK else Color.WHITE
            tvNobarIcon.setColorFilter(fg)
            tvNobarText.setTextColor(fg)
            if (hasFocus) setTvTopBarVisible(true)
        }
        rightWrap.addView(tvNobarBtn)

        tvTopIconBtns[Tab.SEARCH] = searchIconBtn
        rightWrap.addView(searchIconBtn)

        val setBtn = FrameLayout(this).apply {
            val sz = dp(34)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_settings)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
                }
            }
        }
        NetflixMotion.attachTvFocus(
            setBtn,
            UiStyle.roundedBox(this, "#8812121A", "#26FFFFFF", 99, 1),
            UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2),
            scale = 1.08f
        )
        val prevSetF = setBtn.onFocusChangeListener
        setBtn.setOnFocusChangeListener { fv, hasFocus ->
            prevSetF?.onFocusChange(fv, hasFocus)
            (setBtn.getChildAt(0) as? ImageView)?.setColorFilter(if (hasFocus) Color.BLACK else Color.WHITE)
            if (hasFocus) setTvTopBarVisible(true)
        }
        rightWrap.addView(setBtn)
        bar.addView(rightWrap)
        return bar
    }

    private fun buildTvLeftRail(): LinearLayout {
        tvRailLabels.clear()
        tvRailIndicators.clear()
        tvRailIcons.clear()
        val rail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(22), 0, dp(20))
            background = UiStyle.horizontalGradient("#F7060608", "#E6060608", "#00060608")
            elevation = dp(24).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                dp(58),
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START
            )
        }

        // Crisp Netflix N mark at top of left TV rail
        val logoWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply {
                bottomMargin = dp(18)
            }
            addView(TextView(this@MainActivity).apply {
                text = "N"
                setTextColor(Color.parseColor("#E50914"))
                textSize = 26f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
            })
            setOnClickListener { switchTab(Tab.HOME) }
        }
        rail.addView(logoWrap)

        fun addRailItem(label: String, iconRes: Int, tab: Tab?, onClick: () -> Unit) {
            val active = tab != null && tab == activeTab
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply { bottomMargin = dp(2) }
                setOnClickListener {
                    setTvRailExpanded(false)
                    onClick()
                }
            }
            val indicator = View(this).apply {
                setBackgroundColor(Color.parseColor("#E50914"))
                visibility = if (active) View.VISIBLE else View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(dp(3), dp(26))
            }
            val iconHolder = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val iv = ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(if (active) Color.WHITE else Color.parseColor("#9A9AA4"))
                layoutParams = FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
            }
            iconHolder.addView(iv)
            val tv = TextView(this).apply {
                text = label
                setTextColor(if (active) Color.WHITE else Color.parseColor("#B8B8C2"))
                textSize = 14.5f
                typeface = UiStyle.fontBody(this@MainActivity, if (active) 700 else 500)
                isSingleLine = true
                alpha = 0f
                visibility = View.GONE
                setPadding(dp(2), 0, dp(16), 0)
            }
            item.addView(indicator)
            item.addView(iconHolder)
            item.addView(tv)
            item.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) {
                    NetflixMotion.playNavSound(v)
                    setTvRailExpanded(true)
                    v.setBackgroundColor(Color.parseColor("#26FFFFFF"))
                    iv.setColorFilter(Color.WHITE)
                    tv.setTextColor(Color.WHITE)
                    tv.typeface = UiStyle.fontBody(this@MainActivity, 700)
                } else {
                    v.setBackgroundColor(Color.TRANSPARENT)
                    val isNowActive = tab != null && tab == activeTab
                    iv.setColorFilter(if (isNowActive) Color.WHITE else Color.parseColor("#9A9AA4"))
                    tv.setTextColor(if (isNowActive) Color.WHITE else Color.parseColor("#B8B8C2"))
                    tv.typeface = UiStyle.fontBody(this@MainActivity, if (isNowActive) 700 else 500)
                    v.post {
                        if (tvRail?.findFocus() == null) setTvRailExpanded(false)
                    }
                }
            }
            tvRailLabels.add(tv)
            if (tab != null) {
                tvRailIndicators[tab] = indicator
                tvRailIcons[tab] = iv
            }
            rail.addView(item)
        }

        addRailItem("Cari", R.drawable.ic_search, Tab.SEARCH) {
            openSearchScreen()
        }
        addRailItem("Home", R.drawable.ic_home, Tab.HOME) { switchTab(Tab.HOME) }
        addRailItem("Series", R.drawable.ic_tv, Tab.SERIES) { switchTab(Tab.SERIES) }
        addRailItem("Film", R.drawable.ic_film, Tab.MOVIES) { switchTab(Tab.MOVIES) }
        addRailItem("Filter", R.drawable.ic_sliders, Tab.GENRES) { switchTab(Tab.GENRES) }
        addRailItem("Anime", R.drawable.ic_star, Tab.ANIME) { switchTab(Tab.ANIME) }
        addRailItem("My Nontonin", R.drawable.ic_plus, Tab.WATCHLIST) { switchTab(Tab.WATCHLIST) }
        addRailItem("Riwayat", R.drawable.ic_restart, Tab.HISTORY) { switchTab(Tab.HISTORY) }

        rail.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, 0, 1f) })
        addRailItem("Settings", R.drawable.ic_settings, null) {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        }
        return rail
    }

    private fun setTvRailExpanded(expand: Boolean) {
        val rail = tvRail ?: return
        if (tvRailExpanded == expand) return
        tvRailExpanded = expand
        val targetW = dp(if (expand) 216 else 58)
        rail.background = if (expand) {
            UiStyle.horizontalGradient("#FA050507", "#EB050507", "#00050507")
        } else {
            UiStyle.horizontalGradient("#F7060608", "#E6060608", "#00060608")
        }
        val anim = android.animation.ValueAnimator.ofInt(rail.width.takeIf { it > 0 } ?: dp(58), targetW)
        anim.duration = 180L
        anim.interpolator = android.view.animation.DecelerateInterpolator()
        anim.addUpdateListener { va ->
            val lp = rail.layoutParams
            lp.width = va.animatedValue as Int
            rail.layoutParams = lp
        }
        anim.start()
        for (lbl in tvRailLabels) {
            if (expand) {
                lbl.visibility = View.VISIBLE
                lbl.animate().alpha(1f).setDuration(160L).start()
            } else {
                lbl.animate().alpha(0f).setDuration(100L).withEndAction {
                    if (!tvRailExpanded) lbl.visibility = View.GONE
                }.start()
            }
        }
    }

    private fun buildMobileBottomNav(): LinearLayout {
        mobileNavIcons.clear()
        mobileNavLabels.clear()
        mobileNavBars.clear()
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FF0A0A0E"))
            elevation = dp(24).toFloat()
            isClickable = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }
        // Crisp 1px top border so scrolled content cleanly terminates under bottom bar
        bar.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#2AFFFFFF"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        val items = listOf(
            Triple("Home", Tab.HOME, R.drawable.ic_home),
            Triple("Series", Tab.SERIES, R.drawable.ic_tv),
            Triple("Film", Tab.MOVIES, R.drawable.ic_film),
            Triple("Anime", Tab.ANIME, R.drawable.ic_star),
            Triple("Daftar", Tab.WATCHLIST, R.drawable.ic_bookmark)
        )
        for ((label, tab, iconRes) in items) {
            val active = tab == activeTab
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isBaselineAligned = false
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    NetflixMotion.bounceClick(this) { switchTab(tab) }
                }
            }
            val indicator = View(this).apply {
                background = UiStyle.roundedBox(this@MainActivity, "#E50914", "#E50914", 99, 0)
                visibility = if (active) View.VISIBLE else View.INVISIBLE
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(2)).apply { bottomMargin = dp(5) }
            }
            val iv = ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(if (active) Color.WHITE else Color.parseColor("#8A8A96"))
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { bottomMargin = dp(3) }
            }
            val tv = TextView(this).apply {
                text = label
                setTextColor(if (active) Color.WHITE else Color.parseColor("#8A8A96"))
                textSize = 10.5f
                includeFontPadding = false
                gravity = Gravity.CENTER
                typeface = UiStyle.fontBody(this@MainActivity, if (active) 700 else 500)
                maxLines = 1
            }
            mobileNavBars[tab] = indicator
            mobileNavIcons[tab] = iv
            mobileNavLabels[tab] = tv
            cell.addView(indicator)
            cell.addView(iv)
            cell.addView(tv)
            row.addView(cell)
        }
        bar.addView(row)
        UiStyle.applySafeInsets(this, bar, 0, 0, 0, dp(4))
        return bar
    }

    private fun buildTopNavRow(): LinearLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, if (compact) dp(8) else dp(12), padH, if (compact) dp(8) else dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (compact) dp(54) else dp(68))
        }

        // Official crisp Netflix logo PNG matching HTML reference 1:1
        val logo = NetflixMotion.buildNetflixWordmark(this, if (compact) 22 else 28).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = if (compact) dp(12) else dp(32)
            setOnClickListener { switchTab(Tab.HOME) }
        }
        row.addView(logo)

        if (!compact) {
            val navItems = listOf(
                "Home" to Tab.HOME,
                "TV Shows" to Tab.SERIES,
                "Movies" to Tab.MOVIES,
                "Genres ▾" to Tab.GENRES,
                "Anime" to Tab.ANIME,
                "My List" to Tab.WATCHLIST
            )
            val tabsWrap = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            for ((label, tab) in navItems) {
                val tv = TextView(this).apply {
                    text = label
                    setTextColor(if (tab == activeTab) Color.WHITE else Color.parseColor("#E5E5E5"))
                    textSize = 14f
                    typeface = UiStyle.fontBody(this@MainActivity, if (tab == activeTab) 700 else 500)
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    setOnClickListener {
                        NetflixMotion.bounceClick(this) {
                            if (tab == Tab.GENRES) toggleGenresPopup(this)
                            else switchTab(tab)
                        }
                    }
                }
                NetflixMotion.attachTvFocus(
                    tv,
                    UiStyle.roundedBox(this, "#00000000", "#00000000", 6, 2),
                    UiStyle.roundedBox(this, "#28FFFFFF", "#FFFFFF", 6, 2),
                    scale = 1.07f
                )
                navTabViews[tab] = tv
                tabsWrap.addView(tv)
            }
            row.addView(tabsWrap)
        } else {
            // Mobile: tabs live in the bottom navigation bar; keep top bar clean (logo + search + settings)
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
        }

        // Right actions: Nobar, Search, Settings
        val nobarBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(if (compact) 10 else 12), dp(6), dp(if (compact) 11 else 13), dp(6))
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_nobar)
                setColorFilter(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(dp(if (compact) 15 else 16), dp(if (compact) 15 else 16)).apply {
                    marginEnd = dp(5)
                }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Nobar"
                setTextColor(Color.WHITE)
                textSize = if (compact) 11.5f else 12.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
            })
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    NobarDialog.showHubDialog(this@MainActivity)
                }
            }
        }
        NetflixMotion.attachTvFocus(
            nobarBtn,
            UiStyle.roundedBox(this, "#99141418", "#33FFFFFF", 99, 1),
            UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2),
            scale = 1.06f
        )
        val prevMobNobarF = nobarBtn.onFocusChangeListener
        nobarBtn.setOnFocusChangeListener { fv, hasFocus ->
            prevMobNobarF?.onFocusChange(fv, hasFocus)
            val fg = if (hasFocus) Color.BLACK else Color.WHITE
            (nobarBtn.getChildAt(0) as? ImageView)?.setColorFilter(fg)
            (nobarBtn.getChildAt(1) as? TextView)?.setTextColor(fg)
        }
        row.addView(nobarBtn)
        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        row.addView(buildHeaderIconBtn(R.drawable.ic_search) {
            if (activeTab == Tab.SEARCH) switchTab(Tab.HOME) else openSearchScreen()
        })
        row.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        row.addView(buildHeaderIconBtn(R.drawable.ic_settings) {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        })

        return row
    }

    private fun buildHeaderIconBtn(iconRes: Int, onClick: () -> Unit): FrameLayout {
        return FrameLayout(this).apply {
            val sz = dp(36)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(this@MainActivity, "#00000000", "#00000000", 99, 0),
                UiStyle.roundedBox(this@MainActivity, "#E50914", "#FFFFFF", 99, 2),
                scale = 1.1f
            )
        }
    }

    private fun buildSearchRow(): LinearLayout {
        val padH = if (isCompact()) dp(14) else dp(44)
        searchBarWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(padH, dp(10), padH, dp(10))
            setBackgroundColor(Color.parseColor("#F50A0A0D"))
        }
        val inputShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.roundedBox(this@MainActivity, "#1E1E26", "#44FFFFFF", 10, 1)
            setPadding(dp(12), dp(2), dp(8), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        inputShell.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(Color.parseColor("#A1A1AA"))
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
        })
        searchInput = EditText(this).apply {
            hint = "Cari film, series, anime, atau genre…"
            setHintTextColor(Color.parseColor("#8E8E96"))
            setTextColor(Color.WHITE)
            textSize = 14f
            isSingleLine = true
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(0, dp(9), dp(4), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnEditorActionListener { _, actionId, event ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH || event?.keyCode == KeyEvent.KEYCODE_ENTER) {
                    handler.removeCallbacks(searchDebounceRun)
                    val q = text.toString().trim()
                    searchQuery = q
                    searchCategoryFilter = "all"
                    page = 1
                    if (q.isNotEmpty()) SearchHistoryStore.add(this@MainActivity, q)
                    hideKeyboard()
                    if (activeTab != Tab.SEARCH) switchTab(Tab.SEARCH) else loadBrowseGrid()
                    true
                } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (suppressSearchWatcher) return
                    handler.removeCallbacks(searchDebounceRun)
                    val q = s?.toString()?.trim().orEmpty()
                    if (q.isEmpty()) {
                        if (searchQuery.isNotEmpty()) {
                            searchQuery = ""
                            searchCategoryFilter = "all"
                            lastSearchResults = emptyList()
                            if (activeTab == Tab.SEARCH) loadBrowseGrid()
                        }
                    } else if (q.length >= 2) {
                        handler.postDelayed(searchDebounceRun, 450L)
                    }
                }
            })
        }
        val clearInputBtn = FrameLayout(this).apply {
            val sz = dp(30)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_close)
                setColorFilter(Color.parseColor("#B4B4BE"))
                layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
            })
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    handler.removeCallbacks(searchDebounceRun)
                    suppressSearchWatcher = true
                    searchInput.setText("")
                    suppressSearchWatcher = false
                    searchQuery = ""
                    searchCategoryFilter = "all"
                    lastSearchResults = emptyList()
                    if (activeTab == Tab.SEARCH) loadBrowseGrid()
                }
            }
        }
        NetflixMotion.attachTvFocus(
            clearInputBtn,
            UiStyle.roundedBox(this, "#00000000", "#00000000", 99, 0),
            UiStyle.roundedBox(this, "#33FFFFFF", "#FFFFFF", 99, 2),
            scale = 1.08f
        )
        inputShell.addView(searchInput)
        inputShell.addView(clearInputBtn)

        val goBtn = TextView(this).apply {
            text = "Cari"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                handler.removeCallbacks(searchDebounceRun)
                val q = searchInput.text.toString().trim()
                searchQuery = q
                searchCategoryFilter = "all"
                page = 1
                if (q.isNotEmpty()) SearchHistoryStore.add(this@MainActivity, q)
                hideKeyboard()
                if (activeTab != Tab.SEARCH) switchTab(Tab.SEARCH) else loadBrowseGrid()
            }
        }
        NetflixMotion.attachTvFocus(
            goBtn,
            UiStyle.roundedBox(this, "#E50914", "#00000000", 8, 0),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 8, 2),
            scale = 1.05f
        )
        searchBarWrap.addView(inputShell)
        searchBarWrap.addView(goBtn)
        return searchBarWrap
    }

    private fun buildSearchHistoryBar(): HorizontalScrollView {
        val padH = if (isCompact()) dp(14) else dp(38)
        searchHistoryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, 0, padH, dp(10))
        }
        searchHistoryScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            setBackgroundColor(Color.parseColor("#EB141414"))
            addView(searchHistoryRow)
        }
        return searchHistoryScroll
    }

    private fun refreshSearchHistoryChips() {
        if (!::searchHistoryRow.isInitialized) return
        searchHistoryRow.removeAllViews()
        val items = SearchHistoryStore.list(this)
        if (items.isEmpty() || searchBarWrap.visibility != View.VISIBLE) {
            searchHistoryScroll.visibility = View.GONE
            return
        }
        for (q in items.take(8)) {
            val chip = TextView(this).apply {
                text = q
                setTextColor(Color.parseColor("#E5E5E5"))
                textSize = 11.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
                setPadding(dp(11), dp(5), dp(11), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    searchInput.setText(q)
                    searchQuery = q
                    page = 1
                    hideKeyboard()
                    switchTab(Tab.SEARCH)
                }
            }
            NetflixMotion.attachTvFocus(
                chip,
                UiStyle.roundedBox(this, "#24242C", "#3A3A44", 99, 1),
                UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 99, 2),
                scale = 1.05f
            )
            searchHistoryRow.addView(chip)
        }
        val clearChip = TextView(this).apply {
            text = "Hapus"
            setTextColor(Color.parseColor("#FF6B72"))
            textSize = 11f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                SearchHistoryStore.clear(this@MainActivity)
                refreshSearchHistoryChips()
            }
        }
        NetflixMotion.attachTvFocus(
            clearChip,
            UiStyle.roundedBox(this, "#26E50914", "#55E50914", 99, 1),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 99, 2),
            scale = 1.05f
        )
        searchHistoryRow.addView(clearChip)
        searchHistoryScroll.visibility = View.VISIBLE
    }

    private fun openSearchScreen() {
        if (!isCompact()) {
            handler.removeCallbacks(searchDebounceRun)
            if (activeTab != Tab.SEARCH) {
                switchTab(Tab.SEARCH)
            } else {
                syncTvLayoutForTab(Tab.SEARCH)
            }
            primeSearchFirstKey?.post { primeSearchFirstKey?.requestFocus() }
            return
        }
        searchBarWrap.visibility = View.VISIBLE
        if (::searchHistoryScroll.isInitialized) searchHistoryScroll.visibility = View.GONE
        NetflixMotion.animateSlideDown(searchBarWrap)
        if (activeTab != Tab.SEARCH) {
            switchTab(Tab.SEARCH)
        } else {
            loadBrowseGrid()
        }
        searchInput.post {
            searchInput.requestFocus()
            if (isCompact()) {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun closeSearchBar() {
        handler.removeCallbacks(searchDebounceRun)
        searchBarWrap.visibility = View.GONE
        if (::searchHistoryScroll.isInitialized) searchHistoryScroll.visibility = View.GONE
        hideKeyboard()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    private fun updateNavStyles() {
        for ((t, tv) in navTabViews) {
            val active = t == activeTab
            tv.setTextColor(if (active) Color.WHITE else Color.parseColor("#D4D4D8"))
            tv.typeface = UiStyle.fontBody(this, if (active) 700 else 500)
        }
        for ((t, ind) in tvRailIndicators) {
            ind.visibility = if (t == activeTab) View.VISIBLE else View.INVISIBLE
        }
        for ((t, iv) in tvRailIcons) {
            iv.setColorFilter(if (t == activeTab) Color.WHITE else Color.parseColor("#9A9AA4"))
        }
        for ((t, barV) in mobileNavBars) {
            barV.visibility = if (t == activeTab) View.VISIBLE else View.INVISIBLE
        }
        for ((t, iv) in mobileNavIcons) {
            iv.setColorFilter(if (t == activeTab) Color.WHITE else Color.parseColor("#8A8A96"))
            if (t == Tab.WATCHLIST) {
                iv.setImageResource(if (t == activeTab) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark)
            }
        }
        for ((t, tv) in mobileNavLabels) {
            tv.setTextColor(if (t == activeTab) Color.WHITE else Color.parseColor("#8A8A96"))
            tv.typeface = UiStyle.fontBody(this, if (t == activeTab) 700 else 500)
        }
        for ((t, pill) in tvTopPillBtns) {
            val active = t == activeTab
            pill.setTextColor(if (active) Color.WHITE else Color.parseColor("#C8C8D2"))
            pill.typeface = UiStyle.fontBody(this, if (active) 700 else 500)
            val normalBg = UiStyle.roundedBox(this, if (active) "#30FFFFFF" else "#00000000", if (active) "#38FFFFFF" else "#00000000", 99, if (active) 1 else 0)
            val focusBg = UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2)
            NetflixMotion.attachTvFocus(pill, normalBg, focusBg, scale = 1.06f, elevationDp = 6)
            if (active && pill.hasFocus().not()) {
                pill.animate().cancel()
                pill.scaleX = 0.92f
                pill.scaleY = 0.92f
                pill.alpha = 0.7f
                pill.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220L).start()
            }
            val prevF = pill.onFocusChangeListener
            pill.setOnFocusChangeListener { fv, hasFocus ->
                prevF?.onFocusChange(fv, hasFocus)
                pill.setTextColor(if (hasFocus) Color.BLACK else if (t == activeTab) Color.WHITE else Color.parseColor("#C8C8D2"))
                if (hasFocus) setTvTopBarVisible(true)
            }
        }
        for ((t, holder) in tvTopIconBtns) {
            val active = t == activeTab
            val iv = holder.getChildAt(0) as? ImageView
            iv?.setColorFilter(if (active) Color.BLACK else Color.WHITE)
            val normalBg = UiStyle.roundedBox(this, if (active) "#FFFFFF" else "#8812121A", "#26FFFFFF", 99, 1)
            val focusBg = UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 99, 2)
            NetflixMotion.attachTvFocus(holder, normalBg, focusBg, scale = 1.08f, elevationDp = 6)
            val prevF = holder.onFocusChangeListener
            holder.setOnFocusChangeListener { fv, hasFocus ->
                prevF?.onFocusChange(fv, hasFocus)
                iv?.setColorFilter(if (hasFocus) Color.BLACK else if (t == activeTab) Color.BLACK else Color.WHITE)
                if (hasFocus) setTvTopBarVisible(true)
            }
        }
        syncTvLayoutForTab(activeTab)
    }

    private fun switchTab(tab: Tab) {
        if (activeTab == tab && tab != Tab.SEARCH) return
        val prevTab = activeTab
        val dir = if (tabOrder(tab) >= tabOrder(prevTab)) 1f else -1f
        genrePopup?.dismiss()
        stopHeroVideo()
        heroPreviewRunnable?.let { handler.removeCallbacks(it) }
        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
        heroPreviewSeq++
        activePreviewKey = ""
        heroPrimeMode = false
        tabHeroPool = emptyList()
        if (!isCompact() && tab != Tab.HOME) {
            pinnedHeroHost?.removeAllViews()
            pinnedHeroHost?.visibility = View.GONE
        }
        NetflixMotion.clearActiveFocusVisual()
        if (tab != Tab.SEARCH) {
            closeSearchBar()
        } else {
            searchBarWrap.visibility = View.VISIBLE
            if (::searchHistoryScroll.isInitialized) searchHistoryScroll.visibility = View.GONE
        }
        activeTab = tab
        page = 1
        subMode = "popular"
        browseTabDir = dir
        browseInfiniteToken++
        browseLoadingMore = false
        browseHasMore = false
        browseGridRef = null
        browseFooterRef = null
        updateNavStyles()
        if (tab == Tab.HOME) {
            exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 650L
        }
        mainScroll.scrollTo(0, 0)
        if (tab == Tab.HOME) {
            val hb = homeBundle
            if (hb != null) {
                renderHome(hb.copy(history = WatchHistoryStore.list(this)), autoFocusPlay = false)
                playTabRevealAnimation(mainScroll, dir, isHero = false)
                pinnedHeroHost?.let { if (it.visibility == View.VISIBLE) playTabRevealAnimation(it, dir, isHero = true) }
            } else {
                loadHome(showSkeleton = true)
            }
        } else {
            loadBrowseGrid()
            playTabRevealAnimation(mainScroll, dir, isHero = false)
        }
    }

    private fun showMobileMenuDialog() {
        val labels = arrayOf("Home", "Series", "Film", "Filter", "Anime", "My Nontonin", "Riwayat", "Settings")
        val tabs = arrayOf(Tab.HOME, Tab.SERIES, Tab.MOVIES, Tab.GENRES, Tab.ANIME, Tab.WATCHLIST, Tab.HISTORY, null)
        AlertDialog.Builder(this)
            .setTitle("Menu")
            .setItems(labels) { _, i ->
                val t = tabs[i]
                if (t == null) startActivity(Intent(this, SettingsActivity::class.java))
                else switchTab(t)
            }
            .show()
    }

    private fun toggleGenresPopup(anchor: View) {
        if (genrePopup?.isShowing == true) {
            genrePopup?.dismiss()
            return
        }
        val list = if (cachedGenres.isNotEmpty()) cachedGenres else quickGenres
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiStyle.roundedBox(this@MainActivity, "#F7141418", "#30FFFFFF", 8, 1)
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(360), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val grid = GridLayout(this).apply {
            columnCount = 3
        }
        for (g in list.take(60)) {
            val item = TextView(this).apply {
                text = g.name
                setTextColor(Color.WHITE)
                textSize = 12.5f
                setPadding(dp(10), dp(7), dp(10), dp(7))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = dp(112)
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
                setOnClickListener {
                    genrePopup?.dismiss()
                    filterKind = "genres"
                    activeFilter = FilterChip("genres", g.name, g.url)
                    switchTab(Tab.GENRES)
                }
            }
            NetflixMotion.attachTvFocus(
                item,
                UiStyle.roundedBox(this, "#00000000", "#00000000", 5, 0),
                UiStyle.roundedBox(this, "#55E50914", "#FFFFFF", 5, 2),
                scale = 1.04f
            )
            grid.addView(item)
        }
        scroll.addView(grid)
        box.addView(scroll)

        val allBtn = TextView(this).apply {
            text = "Semua Genre / Tahun / Negara →"
            setTextColor(Color.parseColor("#FF6B72"))
            textSize = 12.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(dp(10), dp(10), dp(10), dp(6))
            setOnClickListener {
                genrePopup?.dismiss()
                switchTab(Tab.GENRES)
            }
        }
        NetflixMotion.attachTvFocus(
            allBtn,
            UiStyle.roundedBox(this, "#00000000", "#00000000", 5, 0),
            UiStyle.roundedBox(this, "#33E50914", "#FFFFFF", 5, 2),
            scale = 1.02f
        )
        box.addView(allBtn)

        genrePopup = PopupWindow(box, dp(380), ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            elevation = dp(16).toFloat()
            showAsDropDown(anchor, 0, dp(6))
        }

        if (cachedGenres.isEmpty()) {
            Lk21Client.executor.execute {
                val gs = Lk21Client.fetchGenres()
                if (gs.isNotEmpty()) {
                    handler.post { cachedGenres = gs }
                }
            }
        }
    }

    private fun loadHome(showSkeleton: Boolean) {
        if (showSkeleton) renderHomeSkeleton()
        Lk21Client.executor.execute {
            Lk21Client.clearBlockedFlag()
            var featured = emptyList<MovieItem>()
            var popular = emptyList<MovieItem>()
            var latest = emptyList<MovieItem>()
            var series = emptyList<MovieItem>()
            var anime = emptyList<MovieItem>()
            var idPopular = emptyList<MovieItem>()
            val latch = CountDownLatch(6)
            Lk21Client.executor.execute { try { featured = Lk21Client.fetchFeatured() } finally { latch.countDown() } }
            Lk21Client.executor.execute { try { popular = Lk21Client.fetchPopular(1) } finally { latch.countDown() } }
            Lk21Client.executor.execute { try { latest = Lk21Client.fetchLatest(1) } finally { latch.countDown() } }
            Lk21Client.executor.execute { try { series = Lk21Client.fetchSeriesPopular(1) } finally { latch.countDown() } }
            Lk21Client.executor.execute { try { anime = AnimasuClient.fetchPopular(1) } finally { latch.countDown() } }
            Lk21Client.executor.execute { try { idPopular = IdMoviesClient.fetchIndonesia(1, "popular") } finally { latch.countDown() } }
            latch.await(16, TimeUnit.SECONDS)
            // Warm Hero #0 HD backdrop + PNG logo in parallel right before exiting skeleton so banner & logo appear INSTANTLY!
            val heroCandidate = featured.firstOrNull() ?: popular.firstOrNull()
            if (heroCandidate != null) {
                val warmLatch = CountDownLatch(2)
                TmdbClient.executor.execute {
                    try {
                        val m = TmdbClient.fetchMeta(this, heroCandidate.title, heroCandidate.year, heroCandidate.isSeries)
                        if (m != null) {
                            val imgLatch = CountDownLatch(2)
                            TmdbClient.executor.execute {
                                try {
                                    if (m.backdropUrl.isNotBlank()) PosterLoader.preloadBackdrop(m.backdropUrl)
                                } finally { imgLatch.countDown() }
                            }
                            TmdbClient.executor.execute {
                                try {
                                    if (m.logoUrl.isNotBlank()) PosterLoader.preloadLogo(m.logoUrl)
                                } finally { imgLatch.countDown() }
                            }
                            imgLatch.await(2500L, TimeUnit.MILLISECONDS)
                            if (m.youtubeKey.isNotBlank()) {
                                Lk21Client.executor.execute {
                                    TrailerStreamResolver.prefetch(this, listOf(m.youtubeKey))
                                }
                            }
                        }
                    } finally { warmLatch.countDown() }
                }
                Lk21Client.executor.execute {
                    try {
                        Lk21Client.fetchDetail(heroCandidate.link)
                    } finally { warmLatch.countDown() }
                }
                // Cap wait so startup never feels stalled on slow connections
                warmLatch.await(3500L, TimeUnit.MILLISECONDS)
            }
            val blocked = Lk21Client.consumeBlockedUrl().orEmpty()
            val hist = WatchHistoryStore.list(this)
            val bundle = HomeBundle(featured, popular, latest, series, anime, hist, blocked, idPopular)

            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (featured.isEmpty() && popular.isEmpty() && latest.isEmpty() && series.isEmpty() && anime.isEmpty()) {
                    homeBundle = null
                    if (activeTab == Tab.HOME) renderErrorState(blocked)
                    dismissIntroSplash()
                    return@post
                }
                homeBundle = bundle
                heroIdx = 0
                if (activeTab == Tab.HOME) renderHome(bundle, autoFocusPlay = true)
                dismissIntroSplash()
            }
            // Warm upcoming spotlight & hero backdrops/logos on dedicated fast pool right away
            val spotlightCandidates = (featured.drop(1).take(3) + popular.drop(2).take(2) + series.take(3))
                .distinctBy { it.link }
            if (spotlightCandidates.isNotEmpty()) {
                TmdbClient.executor.execute {
                    for (cand in spotlightCandidates) {
                        if (isFinishing || isDestroyed) return@execute
                        val m = TmdbClient.fetchMeta(this, cand.title, cand.year, cand.isSeries) ?: continue
                        if (m.backdropUrl.isNotBlank()) PosterLoader.preloadBackdrop(m.backdropUrl)
                        if (m.logoUrl.isNotBlank()) PosterLoader.preloadLogo(m.logoUrl)
                    }
                }
            }
            // Prefetch curated/live filter lists silently so Filter & Genres are always rich & instant
            Lk21Client.executor.execute {
                if (cachedGenres.isEmpty()) cachedGenres = Lk21Client.fetchGenres()
                if (cachedYears.isEmpty()) cachedYears = Lk21Client.fetchYears()
                if (cachedCountries.isEmpty()) cachedCountries = Lk21Client.fetchCountries()
            }
        }
    }

    private fun renderHomeSkeleton() {
        heroAnim?.cancel()
        contentHost.removeAllViews()
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val heroH = if (compact) dp(420) else dp(320)
        val hero = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroH)
        }
        hero.addView(NetflixMotion.buildShimmerBlock(this, 0).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        hero.addView(View(this).apply {
            background = UiStyle.verticalGradient("#0008080A", "#6608080A", "#FF08080A")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(140), Gravity.BOTTOM)
        })
        contentHost.addView(hero)

        if (compact) {
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(padH, dp(12), padH, dp(18))
            }
            repeat(6) {
                chipRow.addView(NetflixMotion.buildShimmerBlock(this, 99).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(76), dp(30)).apply { marginEnd = dp(8) }
                })
            }
            contentHost.addView(chipRow)
        }

        // First row matches landscape 16:9 Continue Watching geometry
        contentHost.addView(NetflixMotion.buildShimmerBlock(this, 4).apply {
            layoutParams = LinearLayout.LayoutParams(dp(170), dp(18)).apply {
                leftMargin = padH
                topMargin = if (compact) 0 else dp(12)
                bottomMargin = dp(10)
            }
        })
        val cwRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, 0, padH, dp(18))
        }
        val cwW = if (compact) dp(186) else dp(188)
        val cwH = (cwW * 9f / 16f).toInt()
        repeat(5) {
            cwRow.addView(NetflixMotion.buildShimmerBlock(this, 7).apply {
                layoutParams = LinearLayout.LayoutParams(cwW, cwH).apply { marginEnd = dp(12) }
            })
        }
        contentHost.addView(cwRow)

        // Second row matches portrait poster rail geometry
        contentHost.addView(NetflixMotion.buildShimmerBlock(this, 4).apply {
            layoutParams = LinearLayout.LayoutParams(dp(180), dp(18)).apply {
                leftMargin = padH
                bottomMargin = dp(10)
            }
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, 0, padH, dp(20))
        }
        val pw = if (compact) dp(108) else dp(132)
        repeat(7) {
            row.addView(NetflixMotion.buildShimmerBlock(this, 6).apply {
                layoutParams = LinearLayout.LayoutParams(pw, (pw * 1.5f).toInt()).apply { marginEnd = dp(10) }
            })
        }
        contentHost.addView(row)
    }

    private fun renderErrorState(blockedUrl: String) {
        heroAnim?.cancel()
        pinnedHeroHost?.visibility = View.GONE
        syncTvLayoutForTab(Tab.MOVIES)
        contentHost.removeAllViews()
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(140), dp(28), dp(80))
        }
        wrap.addView(TextView(this).apply {
            text = if (blockedUrl.isNotBlank()) "Verifikasi Cloudflare Diperlukan" else "Gagal memuat katalog"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })
        wrap.addView(TextView(this).apply {
            text = if (blockedUrl.isNotBlank()) {
                "Verifikasi diperlukan untuk $blockedUrl."
            } else {
                "Server sedang lambat atau koneksi terputus. Coba lagi beberapa saat."
            }
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(22))
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        if (blockedUrl.isNotBlank()) {
            val verifyBtn = buildActionBtn("Verifikasi Cloudflare", 0, "#E50914", "#FFFFFF", "#FFFFFF") {
                openVerify(blockedUrl)
            }
            row.addView(verifyBtn)
            row.addView(spaceW(dp(10)))
            // Mandatory Cloudflare flow: auto-open verification once per blocked host; onActivityResult reloads automatically!
            val host = try { java.net.URI(blockedUrl).host.orEmpty().lowercase() } catch (_: Throwable) { blockedUrl }
            if (autoVerifiedHosts.add(host)) {
                handler.postDelayed({
                    if (!isFinishing && !isDestroyed) openVerify(blockedUrl)
                }, 250L)
            }
        }
        val retryBtn = buildActionBtn("Coba Lagi", 0, "#FFFFFF", "#000000", "#E50914") {
            loadHome(showSkeleton = true)
        }
        row.addView(retryBtn)
        row.addView(spaceW(dp(10)))
        row.addView(buildActionBtn("Settings", 0, "#2A2A32", "#FFFFFF", "#FFFFFF") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        wrap.addView(row)
        contentHost.addView(wrap)
        val firstBtn = row.getChildAt(0) ?: retryBtn
        firstBtn.post { firstBtn.requestFocus() }
    }

    private fun renderHome(bundle: HomeBundle, autoFocusPlay: Boolean) {
        contentHost.removeAllViews()
        cardViewsByLink.clear()
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)

        val heroPool = (if (bundle.featured.isNotEmpty()) bundle.featured else bundle.popular).take(6)
        val heroPrimaryLink = heroPool.firstOrNull()?.link.orEmpty()
        val pinned = pinnedHeroHost
        if (!compact && pinned != null && heroPool.isNotEmpty()) {
            pinned.removeAllViews()
            pinned.addView(buildHeroSection(heroPool, autoFocusPlay))
            heroContainer = pinned
            syncTvLayoutForTab(Tab.HOME)
        } else if (heroPool.isNotEmpty()) {
            val hc = FrameLayout(this).apply {
                clipChildren = true
                clipToPadding = true
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(if (compact) 12 else 6) }
            }
            heroContainer = hc
            hc.addView(buildHeroSection(heroPool, autoFocusPlay))
            contentHost.addView(hc)
        } else {
            pinned?.removeAllViews()
            heroContainer = null
            syncTvLayoutForTab(Tab.MOVIES)
        }

        // Partial Cloudflare Warning Banner (shows even if some rows loaded!)
        if (bundle.blockedUrl.isNotBlank()) {
            val warnWrap = FrameLayout(this).apply {
                setPadding(padH, 0, padH, dp(12))
            }
            val warnBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(10), dp(14), dp(10))
                background = UiStyle.roundedBox(this@MainActivity, "#2AE50914", "#80E50914", 8, 1)
            }
            warnBar.addView(TextView(this).apply {
                text = "Sebagian katalog meminta verifikasi Cloudflare (${bundle.blockedUrl})"
                setTextColor(Color.parseColor("#FFD1D4"))
                textSize = 12.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            warnBar.addView(buildActionBtn("Verifikasi", 0, "#E50914", "#FFFFFF", "#FFFFFF") {
                openVerify(bundle.blockedUrl)
            })
            warnWrap.addView(warnBar)
            contentHost.addView(warnWrap)
            val host = try { java.net.URI(bundle.blockedUrl).host.orEmpty().lowercase() } catch (_: Throwable) { bundle.blockedUrl }
            if (autoVerifiedHosts.add(host)) {
                handler.postDelayed({
                    if (!isFinishing && !isDestroyed) openVerify(bundle.blockedUrl)
                }, 350L)
            }
        }

        // Compact mobile keeps quick genre chips; TV puts Filter cleanly in the left rail (real Netflix TV!)
        if (compact) {
            val gs = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            }
            val gRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(padH, dp(4), padH, dp(4))
            }
            for (g in quickGenres) {
                val chip = TextView(this).apply {
                    text = g.name
                    setTextColor(Color.parseColor("#E5E5E5"))
                    textSize = 12f
                    typeface = UiStyle.fontBody(this@MainActivity, 600)
                    setPadding(dp(13), dp(6), dp(13), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(8) }
                    setOnClickListener {
                        NetflixMotion.bounceClick(this) {
                            filterKind = "genres"
                            activeFilter = FilterChip("genres", g.name, g.url)
                            switchTab(Tab.GENRES)
                        }
                    }
                }
                NetflixMotion.attachTvFocus(
                    chip,
                    UiStyle.roundedBox(this, "#1E1E24", "#28FFFFFF", 99, 1),
                    UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 99, 2),
                    scale = 1.07f
                )
                gRow.addView(chip)
            }
            gs.addView(gRow)
            contentHost.addView(gs)
        }

        // 1. Continue Watching (16:9 widescreen directly beneath Hero fold!)
        continueWatchingInsertIdx = contentHost.childCount
        continueWatchingRowRef = null
        if (bundle.history.isNotEmpty() && AppSettings.showContinueWatching(this)) {
            val cwRow = buildContinueWatchingRow(bundle.history)
            continueWatchingRowRef = cwRow
            contentHost.addView(cwRow)
        }

        // 1b. Daftar Saya (My List) — only shown when user has saved bookmarks
        val myListItems = FavoritesStore.list(this)
        if (myListItems.isNotEmpty()) {
            contentHost.addView(buildPosterRow("Daftar Saya", myListItems.take(20)) {
                switchTab(Tab.WATCHLIST)
            })
        }

        // 2. Top 10 Film Hari Ini di Indonesia (REAL Indonesian movies ranked by TMDB popularity)
        val topGlobalMovies = (if (bundle.popular.isNotEmpty()) bundle.popular else bundle.featured).take(10)
        val topIdMovies = bundle.idPopular.take(10)
        if (topIdMovies.isNotEmpty()) {
            contentHost.addView(buildTop10Row("Top 10 Film di Indonesia", topIdMovies) {
                filterContentType = "movies"; subMode = "indonesia"; idMoviesSort = "popular"; switchTab(Tab.MOVIES)
            })
        }

        // 2b. Top 10 Film Global (distinct from Indonesia #1–#10)
        if (topGlobalMovies.isNotEmpty()) {
            val gTitle = if (topIdMovies.isNotEmpty()) "Top 10 Film Global" else "Top 10 Film Populer"
            contentHost.addView(buildTop10Row(gTitle, topGlobalMovies) {
                filterContentType = "movies"; subMode = "popular"; switchTab(Tab.MOVIES)
            })
        }

        // 3. Rekomendasi Pilihan Untukmu (balanced mix of Global + Indonesia, deduplicated away from Hero & Top 10 head)
        val shownLinks = HashSet<String>()
        if (heroPrimaryLink.isNotBlank()) shownLinks.add(heroPrimaryLink)
        topIdMovies.take(4).forEach { shownLinks.add(it.link) }
        topGlobalMovies.take(4).forEach { shownLinks.add(it.link) }
        val globalRec = (bundle.featured + bundle.popular.drop(4) + bundle.latest.take(6))
            .distinctBy { it.link }
            .filter { it.link !in shownLinks }
        val idRec = bundle.idPopular.drop(4).filter { it.link !in shownLinks }
        val mixedRec = ArrayList<MovieItem>()
        val maxLen = maxOf(globalRec.size, idRec.size)
        for (i in 0 until maxLen) {
            globalRec.getOrNull(i)?.let { mixedRec.add(it) }
            idRec.getOrNull(i)?.let { mixedRec.add(it) }
        }
        val recPool = mixedRec.ifEmpty { (bundle.featured + bundle.popular).distinctBy { it.link } }
        if (recPool.isNotEmpty()) {
            contentHost.addView(buildWideRecRow("Rekomendasi Untukmu", recPool) { switchTab(Tab.MOVIES) })
            recPool.take(6).forEach { shownLinks.add(it.link) }
        }

        // 4. Terbaru (deduplicated where possible)
        val latestDedup = bundle.latest.distinctBy { it.link }.filter { it.link !in shownLinks }
            .ifEmpty { bundle.latest }
        if (latestDedup.isNotEmpty()) {
            contentHost.addView(buildPosterRow("Baru Dirilis", latestDedup) {
                subMode = "latest"; switchTab(Tab.MOVIES)
            })
        }

        // Inline Landscape Spotlight #1 (plays video trailer inline when focused!)
        val spotMovie = (bundle.featured.drop(1) + bundle.popular.drop(2))
            .firstOrNull { it.link !in shownLinks }
            ?: bundle.featured.getOrNull(1)
        if (spotMovie != null) {
            shownLinks.add(spotMovie.link)
            contentHost.addView(buildSpotlightTrailerBanner(spotMovie, "PILIHAN NONTONIN", "#E50914"))
        }

        // 5. Top 10 Serial Hari Ini di Indonesia
        if (bundle.series.isNotEmpty()) {
            contentHost.addView(buildTop10Row("Top 10 Serial di Indonesia", bundle.series.take(10)) {
                filterContentType = "series"; switchTab(Tab.SERIES)
            })
        }

        // Inline Landscape Spotlight #2 — Series
        val spotSeries = bundle.series.firstOrNull { it.link !in shownLinks } ?: bundle.series.firstOrNull()
        if (spotSeries != null) {
            shownLinks.add(spotSeries.link)
            contentHost.addView(buildSpotlightTrailerBanner(spotSeries, "SERIAL WAJIB TONTON", "#2563EB"))
        }

        // 6. Anime Sub Indo
        if (bundle.anime.isNotEmpty()) {
            contentHost.addView(buildPosterRow("Anime Sub Indo", bundle.anime) { switchTab(Tab.ANIME) })
        }

        // Inline Landscape Spotlight #3 — Anime
        val spotAnime = bundle.anime.firstOrNull { it.link !in shownLinks } ?: bundle.anime.firstOrNull()
        if (spotAnime != null) {
            shownLinks.add(spotAnime.link)
            contentHost.addView(buildSpotlightTrailerBanner(spotAnime, "ANIME UNGGULAN", "#EA580C"))
        }

        // 7. Curated Netflix Category Rails (Action, Horror, Drama Korea, Film Jepang, Animasi, Sci-Fi)
        val extraBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        extraRowsContainer = extraBox
        extraShimmerRow = null
        addedExtraCatKeys.clear()
        contentHost.addView(extraBox)
        populateExtraCategoryRails(extraBox)
        if (extraCategoryCache.size < homeCategorySpecs.size) {
            loadExtraCategoriesAsync()
        }

        // Back-to-top footer so TV users don't have to press DPAD_UP 15+ times from the bottom
        val footerWrap = FrameLayout(this).apply {
            setPadding(padH, dp(10), padH, dp(64))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val topBtn = TextView(this).apply {
            text = "↑  Kembali ke Atas"
            setTextColor(Color.parseColor("#E5E5E5"))
            textSize = 13f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    mainScroll.smoothScrollTo(0, 0)
                    if (!compact) setHeroPrimeBrowseMode(false)
                    heroCtaRowRef?.getChildAt(0)?.requestFocus()
                }
            }
        }
        NetflixMotion.attachTvFocus(
            topBtn,
            UiStyle.roundedBox(this, "#1A1A22", "#33FFFFFF", 99, 1),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 99, 2),
            scale = 1.07f
        )
        footerWrap.addView(topBtn)
        contentHost.addView(footerWrap)

        // Smooth Netflix-style staggered entrance for rows below Hero (start at 0 on TV since Hero is in pinnedHeroHost!)
        val staggerStart = if (!compact && pinnedHeroHost != null) 0 else 1
        var stagger = 40L
        for (i in staggerStart until minOf(contentHost.childCount, staggerStart + 5)) {
            NetflixMotion.animateEntrance(contentHost.getChildAt(i), delayMs = stagger, dyDp = 12)
            stagger += 40L
        }

        // Restore focus memory when returning from Detail/Player
        val memLink = lastFocusedMediaLink
        if (!autoFocusPlay && !memLink.isNullOrBlank()) {
            cardViewsByLink[memLink]?.let { savedCard ->
                savedCard.post { savedCard.requestFocus() }
            }
        }
    }

    private data class HomeCatSpec(
        val title: String,
        val path: String,
        val kind: String,
        val seriesMode: Boolean,
        val idSort: String = "",
        val idGenre: String = ""
    )

    // Balanced alternating Indonesian + Global rails
    private val homeCategorySpecs = listOf(
        HomeCatSpec("Horror Indonesia", "", "indonesia", false, idSort = "popular", idGenre = "horror"),
        HomeCatSpec("Film Action", "/genre/action", "genres", false),
        HomeCatSpec("Drama Indonesia", "", "indonesia", false, idSort = "popular", idGenre = "drama"),
        HomeCatSpec("Horror & Thriller", "/genre/horror", "genres", false),
        HomeCatSpec("Action Indonesia", "", "indonesia", false, idSort = "popular", idGenre = "action"),
        HomeCatSpec("Film Indonesia Top Rating", "", "indonesia", false, idSort = "rating"),
        HomeCatSpec("Drama Korea", "/country/south-korea", "region", true),
        HomeCatSpec("Film Jepang", "/country/japan", "region", false),
        HomeCatSpec("Komedi", "/genre/comedy", "genres", false),
        HomeCatSpec("Crime & Misteri", "/genre/crime", "genres", false),
        HomeCatSpec("Animasi & Keluarga", "/genre/animation", "genres", false),
        HomeCatSpec("Sci-Fi & Fantasi", "/genre/sci-fi", "genres", false)
    )

    private fun populateExtraCategoryRails(container: LinearLayout) {
        // Append only newly loaded rows (NEVER removeAllViews!) so TV scroll & D-pad focus stay rock-solid!
        extraShimmerRow?.let { sh ->
            container.removeView(sh)
            extraShimmerRow = null
        }
        for (spec in homeCategorySpecs) {
            if (spec.title in addedExtraCatKeys) continue
            val items = extraCategoryCache[spec.title].orEmpty()
            if (items.isEmpty()) continue
            addedExtraCatKeys.add(spec.title)
            container.addView(buildPosterRow(spec.title, items) {
                if (spec.kind == "indonesia") {
                    filterContentType = "movies"
                    subMode = "indonesia"
                    idMoviesSort = spec.idSort.ifBlank { "popular" }
                    switchTab(Tab.MOVIES)
                } else {
                    filterContentType = if (spec.seriesMode) "series" else "movies"
                    filterKind = spec.kind
                    activeFilter = FilterChip(spec.kind, spec.title, spec.path)
                    switchTab(Tab.GENRES)
                }
            })
        }
        // Keep 1 subtle shimmer placeholder at the very bottom while remaining category rails are still loading
        if (extraCategoriesLoading && extraCategoryCache.size < homeCategorySpecs.size) {
            val compact = isCompact()
            val padH = if (compact) dp(16) else dp(60)
            val shWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(NetflixMotion.buildShimmerBlock(this@MainActivity, 4).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(160), dp(16)).apply {
                        leftMargin = padH
                        bottomMargin = dp(10)
                    }
                })
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(padH, 0, padH, dp(18))
                }
                val pw = if (compact) dp(108) else dp(132)
                repeat(7) {
                    row.addView(NetflixMotion.buildShimmerBlock(this@MainActivity, 6).apply {
                        layoutParams = LinearLayout.LayoutParams(pw, (pw * 1.5f).toInt()).apply { marginEnd = dp(10) }
                    })
                }
                addView(row)
            }
            extraShimmerRow = shWrap
            container.addView(shWrap)
        }
    }

    private fun loadExtraCategoriesAsync() {
        if (extraCategoriesLoading) return
        extraCategoriesLoading = true
        Lk21Client.executor.execute {
            try {
                for (spec in homeCategorySpecs) {
                    if (isFinishing || isDestroyed) return@execute
                    if (extraCategoryCache.containsKey(spec.title)) continue
                    val fetched = if (spec.kind == "indonesia") {
                        IdMoviesClient.fetchIndonesia(1, spec.idSort.ifBlank { "popular" }, spec.idGenre)
                    } else {
                        Lk21Client.fetchByPath(spec.path, 1, seriesMode = spec.seriesMode)
                    }
                    if (fetched.isNotEmpty()) {
                        extraCategoryCache[spec.title] = fetched.take(24)
                        // Render progressively as each rail arrives instead of waiting for all 9!
                        handler.post {
                            if (isFinishing || isDestroyed || activeTab != Tab.HOME) return@post
                            extraRowsContainer?.let { populateExtraCategoryRails(it) }
                        }
                    }
                }
            } finally {
                extraCategoriesLoading = false
                handler.post {
                    if (isFinishing || isDestroyed || activeTab != Tab.HOME) return@post
                    extraRowsContainer?.let { populateExtraCategoryRails(it) }
                }
            }
        }
    }

    private fun statusBarHeightPx(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dp(32)
    }

    /**
     * Dedicated Netflix-Mobile rounded poster Hero card:
     * - Sits cleanly below the status bar + top nav (zero overlap with NONTONIN!)
     * - Bright full-bleed poster/trailer with bottom-only gradient scrim (never crushed dark!)
     * - Centered title logo, concise metadata, equal-width Putar + Info buttons, dots below card.
     */
    private fun buildMobileHeroCard(
        pool: List<MovieItem>,
        safeIdx: Int,
        item: MovieItem,
        autoFocusPlay: Boolean
    ): FrameLayout {
        stopHeroVideo()
        heroAnim?.cancel()
        heroMuted = !AppSettings.heroTrailerAudioOn(this)
        val padH = dp(16)
        val cardH = dp(392)

        val outer = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#08080A"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val stack = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(padH, statusBarHeightPx() + dp(60), padH, dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val card = object : FrameLayout(this) {
            private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
            private val swipeThreshold = dp(48).toFloat()
            private val flingThreshold = 520f * resources.displayMetrics.density
            private var downX = 0f
            private var downY = 0f
            private var dragging = false
            private var velocityTracker: VelocityTracker? = null

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (pool.size <= 1) return false
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        dragging = false
                        velocityTracker?.recycle()
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        velocityTracker?.addMovement(ev)
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        dragging = false
                        velocityTracker?.recycle()
                        velocityTracker = null
                    }
                }
                return false
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (pool.size <= 1) return super.onTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        dragging = false
                        velocityTracker?.recycle()
                        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        velocityTracker?.addMovement(ev)
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f) {
                            dragging = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (dragging) {
                            translationX = dx * 0.30f
                            alpha = (1f - (abs(dx) / (width.coerceAtLeast(1) * 1.8f))).coerceIn(0.68f, 1f)
                            return true
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        if (dragging) {
                            val dx = ev.rawX - downX
                            velocityTracker?.addMovement(ev)
                            velocityTracker?.computeCurrentVelocity(1000)
                            val vx = velocityTracker?.xVelocity ?: 0f
                            velocityTracker?.recycle()
                            velocityTracker = null
                            dragging = false
                            val shouldAdvance = ev.actionMasked == MotionEvent.ACTION_UP &&
                                (abs(dx) > swipeThreshold || abs(vx) > flingThreshold)
                            if (shouldAdvance) {
                                val goNext = if (abs(dx) > dp(12)) dx < 0f else vx < 0f
                                heroSlideDir = if (goNext) 1 else -1
                                heroIdx = if (goNext) {
                                    (safeIdx + 1) % pool.size
                                } else {
                                    (safeIdx - 1 + pool.size) % pool.size
                                }
                                scheduleHeroAutoSlide(10_000L)
                                replaceHeroSlide(pool, autoFocusPlay = false)
                            } else {
                                animate().translationX(0f).alpha(1f).setDuration(180L).start()
                            }
                            return true
                        }
                        velocityTracker?.recycle()
                        velocityTracker = null
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(16).toFloat())
                }
            }
            clipToOutline = true
            setBackgroundColor(Color.parseColor("#14141A"))
            elevation = dp(8).toFloat()
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH)
        }

        val mediaFrame = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        heroMediaFrameRef = mediaFrame
        heroMediaLeftFadeRef = null
        heroLeftScrimRef = null
        heroRightPosterRef = null
        heroPrimeBadgeRef = null

        val bgPrevImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        heroBgPrevImgRef = bgPrevImg
        mediaFrame.addView(bgPrevImg)

        val bgImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 1f
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        PosterLoader.load(item.thumbnail, bgImg)
        mediaFrame.addView(bgImg)

        val tvVideo = TextureView(this).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        heroTextureView = tvVideo
        mediaFrame.addView(tvVideo)
        card.addView(mediaFrame)

        // Subtle crisp border so the rounded poster card pops off the dark canvas
        card.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.roundedBox(this@MainActivity, "#00000000", "#30FFFFFF", 16, 1)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        // Clean bottom-only scrim — keeps top 60% of artwork/trailer 100% BRIGHT & vivid!
        card.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.verticalGradient("#0008080A", "#6608080A", "#F208080A")
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (cardH * 0.56f).toInt(),
                Gravity.BOTTOM
            )
        })

        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), 0, dp(16), dp(18))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        }
        heroInfoColRef = infoCol

        val rankRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        rankRow.addView(TextView(this).apply {
            text = "N"
            setTextColor(Color.parseColor("#E50914"))
            textSize = 14f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(0, 0, dp(5), 0)
        })
        val eyebrowTv = TextView(this).apply {
            text = when {
                AnimasuClient.isAnimasuUrl(item.link) -> "ANIME"
                item.isSeries -> "SERIES"
                else -> "FILM"
            }
            setTextColor(Color.parseColor("#D4D4DE"))
            textSize = 10f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = 0.2f
            setPadding(0, 0, dp(8), 0)
        }
        val rankTv = TextView(this).apply {
            text = "#${safeIdx + 1} Hari Ini"
            setTextColor(Color.parseColor("#F4F4F6"))
            textSize = 11f
            typeface = UiStyle.fontBody(this@MainActivity, 600)
        }
        heroEyebrowRef = eyebrowTv
        heroRankTvRef = rankTv
        rankRow.addView(eyebrowTv)
        rankRow.addView(rankTv)
        infoCol.addView(rankRow)

        val titleLogoImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(220), dp(60)).apply {
                bottomMargin = dp(8)
            }
        }
        val titleTv = TextView(this).apply {
            text = item.title
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = UiStyle.fontDisplayBold(this@MainActivity)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(16f, 0f, 3f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
        infoCol.addView(titleLogoImg)
        infoCol.addView(titleTv)
        heroBgImgRef = bgImg
        heroActiveItemRef = item
        heroTitleLogoRef = titleLogoImg
        heroTitleTextRef = titleTv

        val metaHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
            addView(NetflixMotion.buildMetaBadgeRow(this@MainActivity, item.rating, item.year, item.quality, item.isSeries, large = false))
        }
        infoCol.addView(metaHolder)
        heroMetaHolderRef = metaHolder

        // Keep synopsis off the portrait card so artwork stays vivid (full synopsis lives in Detail Dialog)
        val synTv = TextView(this).apply { visibility = View.GONE }
        heroSynTvRef = synTv
        infoCol.addView(synTv)

        val ctaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val playBtn = buildActionBtn("Putar", R.drawable.ic_play, "#FFFFFF", "#000000", "#E50914", large = false) {
            directPlay(heroActiveItemRef ?: item, ctaRow.getChildAt(0))
        }.apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) }
        }
        val infoBtn = buildActionBtn("Info", R.drawable.ic_info, "#48FFFFFF", "#FFFFFF", "#FFFFFF", large = false) {
            openDetail(heroActiveItemRef ?: item)
        }.apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(6) }
        }
        ctaRow.addView(playBtn)
        ctaRow.addView(infoBtn)
        heroCtaRowRef = ctaRow
        infoCol.addView(ctaRow)
        card.addView(infoCol)
        stack.addView(card)

        // Centered dots right beneath the rounded poster card
        heroDotRowRef = null
        if (pool.size > 1) {
            val dotRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            heroDotRowRef = dotRow
            for (i in pool.indices) {
                val dotHit = FrameLayout(this).apply {
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    setOnClickListener {
                        if (i == safeIdx) return@setOnClickListener
                        heroSlideDir = if (i > safeIdx) 1 else -1
                        heroIdx = i
                        scheduleHeroAutoSlide(10_000L)
                        replaceHeroSlide(pool, autoFocusPlay = false)
                    }
                }
                dotHit.addView(View(this).apply {
                    background = UiStyle.roundedBox(this@MainActivity, if (i == safeIdx) "#E50914" else "#5AFFFFFF", "#00000000", 99, 0)
                    layoutParams = FrameLayout.LayoutParams(dp(if (i == safeIdx) 20 else 6), dp(4), Gravity.CENTER)
                })
                dotRow.addView(dotHit)
            }
            stack.addView(dotRow)
        }

        outer.addView(stack)
        if (autoFocusPlay) playBtn.post { playBtn.requestFocus() }
        scheduleHeroAutoSlide(7000L)
        prewarmNextHeroTrailers(pool, safeIdx)

        // Keep sharp portrait poster on mobile portrait cards (avoid cropping wide 16:9 backdrop sideways).
        val scheduleMobileTrailer: (String) -> Unit = { ytKey ->
            if (ytKey.isNotBlank() && AppSettings.heroVideoBgEnabled(this)) {
                heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
                val mySeq = ++heroMobileTrailerSeq
                val tr = Runnable {
                    if (isFinishing || isDestroyed || mySeq != heroMobileTrailerSeq) return@Runnable
                    if (activeTab != Tab.HOME || detailDialogOpen || mainScroll.scrollY > dp(180)) return@Runnable
                    if (heroActiveItemRef?.link != item.link || heroTextureView !== tvVideo) return@Runnable
                    if (heroTrailerLoadingKey == ytKey) return@Runnable
                    heroTrailerLoadingKey = ytKey
                    heroTrailerLoadStartedMs = SystemClock.elapsedRealtime()
                    Lk21Client.executor.execute {
                        val src = TrailerStreamResolver.resolveFastPlayback(this@MainActivity, ytKey)
                        if (src == null) {
                            handler.post { if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = "" }
                            return@execute
                        }
                        val vUrl = src.localPath?.let { "file://$it" } ?: src.remoteUrl ?: return@execute
                        handler.post {
                            if (mySeq != heroMobileTrailerSeq || isFinishing || isDestroyed ||
                                activeTab != Tab.HOME || detailDialogOpen || mainScroll.scrollY > dp(180) ||
                                heroActiveItemRef?.link != item.link || heroTextureView !== tvVideo
                            ) {
                                if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                                return@post
                            }
                            playHeroWithExoPlayer(ytKey, vUrl, src.audioUrl, tvVideo, bgImg)
                        }
                    }
                }
                heroMobileTrailerRunnable = tr
                handler.postDelayed(tr, 220L)
            }
        }

        val warm = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        if (warm != null) {
            if (warm.logoUrl.isNotBlank()) {
                PosterLoader.loadLogo(warm.logoUrl, titleLogoImg) { ok ->
                    if (ok && !isFinishing && !isDestroyed) {
                        titleLogoImg.visibility = View.VISIBLE
                        titleTv.visibility = View.GONE
                    }
                }
            }
            metaHolder.removeAllViews()
            metaHolder.addView(
                NetflixMotion.buildMetaBadgeRow(
                    context = this,
                    rating = warm.rating.ifBlank { item.rating },
                    year = item.year,
                    quality = item.quality,
                    isSeries = item.isSeries,
                    large = false,
                    certification = warm.certification,
                    runtimeMinutes = warm.runtimeMinutes
                )
            )
            scheduleMobileTrailer(warm.youtubeKey)
        } else {
            TmdbClient.executor.execute {
                val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                handler.post {
                    if (isFinishing || isDestroyed || heroActiveItemRef?.link != item.link) return@post
                    if (m.logoUrl.isNotBlank()) {
                        PosterLoader.loadLogo(m.logoUrl, titleLogoImg) { ok ->
                            if (ok && !isFinishing && !isDestroyed) {
                                titleLogoImg.visibility = View.VISIBLE
                                titleTv.visibility = View.GONE
                            }
                        }
                    }
                    metaHolder.removeAllViews()
                    metaHolder.addView(
                        NetflixMotion.buildMetaBadgeRow(
                            context = this,
                            rating = m.rating.ifBlank { item.rating },
                            year = item.year,
                            quality = item.quality,
                            isSeries = item.isSeries,
                            large = false,
                            certification = m.certification,
                            runtimeMinutes = m.runtimeMinutes
                        )
                    )
                    scheduleMobileTrailer(m.youtubeKey)
                }
            }
        }
        return outer
    }

    private fun prewarmNextHeroTrailers(pool: List<MovieItem>, currentIdx: Int) {
        if (pool.size <= 1) return
        val nextItems = listOf(1, 2, 3)
            .map { step -> pool[(currentIdx + step) % pool.size] }
            .distinctBy { it.link }
            .filter { it.link != pool[currentIdx].link }
        if (nextItems.isEmpty()) return
        val warmTrailers = AppSettings.heroVideoBgEnabled(this)
        TmdbClient.executor.execute {
            for (next in nextItems) {
                if (isFinishing || isDestroyed) return@execute
                val meta = TmdbClient.getCached(this, next.title, next.year, next.isSeries)
                    ?: TmdbClient.fetchMeta(this, next.title, next.year, next.isSeries)
                if (meta != null) {
                    if (meta.backdropUrl.isNotBlank()) PosterLoader.preloadBackdrop(meta.backdropUrl)
                    if (meta.logoUrl.isNotBlank()) PosterLoader.preloadLogo(meta.logoUrl)
                    if (warmTrailers && meta.youtubeKey.isNotBlank()) {
                        val hint = if (meta.tmdbId > 0) "tmdb=${if (next.isSeries) "tv" else "movie"}:${meta.tmdbId}" else null
                        SnapAnyTrailerClient.prewarmEdge(meta.youtubeKey, hint)
                    }
                }
            }
        }
    }

    private fun buildHeroSection(pool: List<MovieItem>, autoFocusPlay: Boolean): FrameLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val safeIdx = heroIdx.coerceIn(0, pool.lastIndex)
        val item = pool[safeIdx]
        val heroH = if (compact) dp(450) else pinnedHeroHeight()

        stopHeroVideo()
        heroAnim?.cancel()
        heroMuted = !AppSettings.heroTrailerAudioOn(this)
        if (compact) {
            return buildMobileHeroCard(pool, safeIdx, item, autoFocusPlay)
        }
        prewarmNextHeroTrailers(pool, safeIdx)
        val hero = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#08080A"))
            clipChildren = true
            clipToPadding = true
            clipToOutline = true
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val mediaFrame = FrameLayout(this).apply {
            clipChildren = true
            clipToPadding = true
            layoutParams = FrameLayout.LayoutParams(
                if (!compact && heroPrimeMode) primeHeroMediaWidth(primeHeroHeight()) else ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.END
            )
        }
        heroMediaFrameRef = mediaFrame

        val bgPrevImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        heroBgPrevImgRef = bgPrevImg
        mediaFrame.addView(bgPrevImg)

        val bgImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.88f
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if ((v as ImageView).drawable != null && !compact) applyImageTopBias(v)
            }
        }
        PosterLoader.load(item.thumbnail, bgImg)
        mediaFrame.addView(bgImg)

        // Native TextureView trailer background (supports ScrollView clipping, alpha fade & gradient scrims ON TOP!)
        val tvVideo = TextureView(this).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        heroTextureView = tvVideo
        mediaFrame.addView(tvVideo)

        // Smooth left-edge melt inside the right-aligned 16:9 theater frame (Amazon Prime browse-down mode!)
        val mediaLeftFade = View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.horizontalGradient("#FF08080A", "#BB08080A", "#0008080A")
            val w = (resources.displayMetrics.widthPixels * 0.24f).toInt()
            alpha = if (!compact && heroPrimeMode) 1f else 0f
            visibility = if (!compact && heroPrimeMode) View.VISIBLE else View.GONE
            layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START)
        }
        heroMediaLeftFadeRef = mediaLeftFade
        mediaFrame.addView(mediaLeftFade)
        hero.addView(mediaFrame)

        // Authentic Netflix TV uses full-bleed widescreen artwork (no boxy right-side poster card on TV!)
        val rightPoster = NetflixMotion.roundedFrame(this, 10).apply {
            setBackgroundColor(Color.parseColor("#18181C"))
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(dp(1), dp(1), Gravity.END)
            visibility = View.GONE
        }
        hero.addView(rightPoster)

        // Full-cinema video scrims: minimal dark left column for text, 100% BRIGHT clear video everywhere else!
        val leftScrim = View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.horizontalGradient("#C808080A", "#2E08080A", "#0008080A")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        heroLeftScrimRef = leftScrim
        hero.addView(leftScrim)
        if (compact) {
            // Soft top scrim so NONTONIN + Search + Settings remain crisp over bright mobile Hero art
            hero.addView(View(this).apply {
                isClickable = false
                isFocusable = false
                background = UiStyle.verticalGradient("#CC08080A", "#5508080A", "#0008080A")
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    statusBarHeightPx() + dp(88),
                    Gravity.TOP
                )
            })
        }
        hero.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.verticalGradient("#0008080A", "#5508080A", "#EB08080A")
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (heroH * 0.34f).toInt().coerceAtLeast(dp(96)),
                Gravity.BOTTOM
            )
        })

        // Text + CTAs (adaptive top/bottom padding for full Hero vs compact Prime Browse mode!)
        val isShortTv = !compact && heroH < dp(380)
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pTop = if (compact) (statusBarHeightPx() + dp(82)) else if (heroPrimeMode) dp(12) else dp(60)
            val pBot = if (compact) dp(38) else if (heroPrimeMode) dp(14) else ((pinnedHeroHeight() - heroPeekTopMargin()) + dp(18))
            setPadding(padH, pTop, if (compact) padH else dp(44), pBot)
            layoutParams = FrameLayout.LayoutParams(
                if (compact) ViewGroup.LayoutParams.MATCH_PARENT else (resources.displayMetrics.widthPixels * 0.56f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                if (!compact && heroPrimeMode) (Gravity.CENTER_VERTICAL or Gravity.START) else (Gravity.BOTTOM or Gravity.START)
            )
        }
        heroInfoColRef = infoCol

        // Authentic N monogram + live FILM / SERIES eyebrow
        val rankRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (isShortTv) 5 else 8)
            }
        }
        rankRow.addView(TextView(this).apply {
            text = "N"
            setTextColor(Color.parseColor("#E50914"))
            textSize = if (isShortTv) 15f else 18f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(0, 0, dp(6), 0)
        })
        val eyebrowTv = TextView(this).apply {
            text = when {
                AnimasuClient.isAnimasuUrl(item.link) -> "ANIME"
                item.isSeries -> "SERIES"
                else -> "FILM"
            }
            setTextColor(Color.parseColor("#B8B8C2"))
            textSize = if (isShortTv) 10f else 11f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = 0.22f
            setPadding(0, 0, dp(12), 0)
        }
        val rankTv = TextView(this).apply {
            text = when (activeTab) {
                Tab.SERIES -> "#${safeIdx + 1} Series ${if (subMode == "latest") "Terbaru" else "Populer"}"
                Tab.MOVIES -> "#${safeIdx + 1} Film ${if (subMode == "latest") "Terbaru" else "Populer"}"
                Tab.ANIME -> "#${safeIdx + 1} Anime ${if (subMode == "ongoing") "Ongoing" else if (subMode == "latest") "Terbaru" else "Populer"}"
                else -> "#${safeIdx + 1} di Indonesia Hari Ini"
            }
            setTextColor(Color.parseColor("#E5E5E5"))
            textSize = if (isShortTv) 11f else 12f
            typeface = UiStyle.fontBody(this@MainActivity, 600)
        }
        heroEyebrowRef = eyebrowTv
        heroRankTvRef = rankTv
        rankRow.addView(eyebrowTv)
        rankRow.addView(rankTv)
        infoCol.addView(rankRow)

        // TMDB official PNG title logo scaled dynamically to heroH so it NEVER overflows on 540dp TVs!
        val logoH = if (compact) dp(64) else (heroH * 0.19f).toInt().coerceIn(dp(44), dp(84))
        val titleLogoImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                if (compact) dp(220) else dp(320),
                logoH
            ).apply { bottomMargin = dp(if (isShortTv) 6 else 10) }
        }
        infoCol.addView(titleLogoImg)

        // Wide bold geometric display font (hidden until we know TMDB has no PNG logo — zero plain-text flash!)
        val titleTv = TextView(this).apply {
            text = item.title
            visibility = View.GONE
            alpha = 0f
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 28f else if (isShortTv) 32f else 44f)
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = -0.02f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(20f, 0f, 5f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (isShortTv) 6 else 10)
            }
        }
        infoCol.addView(titleTv)

        heroBgImgRef = bgImg
        heroActiveItemRef = item
        heroTitleLogoRef = titleLogoImg
        heroTitleTextRef = titleTv
        heroRightPosterRef = rightPoster

        // Colored metadata row: green Match + white Year + bordered [4K] + gray Type!
        val metaHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (isShortTv) 6 else 10)
            }
            addView(NetflixMotion.buildMetaBadgeRow(this@MainActivity, item.rating, item.year, item.quality, item.isSeries, large = !compact && !isShortTv))
        }
        infoCol.addView(metaHolder)

        // Width = MATCH_PARENT so synopsis wraps & ellipsizes cleanly (never clipped mid-letter!)
        val synTv = TextView(this).apply {
            text = ""
            alpha = 0f
            minLines = 1
            maxLines = 2
            setTextColor(Color.parseColor("#E8EBEBF0"))
            textSize = if (isShortTv) 12.5f else 13.5f
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.32f)
            setShadowLayer(10f, 0f, 2f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(if (isShortTv) 10 else 16)
            }
        }
        infoCol.addView(synTv)
        heroMetaHolderRef = metaHolder
        heroSynTvRef = synTv

        val ctaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (isShortTv) 4 else 10)
            }
        }
        // Clean 2-button Smart TV pill CTAs (Play + More Info) — never squished!
        val playBtn = buildActionBtn("Play", R.drawable.ic_play, "#FFFFFF", "#000000", "#E50914", large = !isShortTv) {
            directPlay(heroActiveItemRef ?: item, ctaRow.getChildAt(0))
        }
        // Pressing LEFT on Play smoothly cycles to previous Hero slide (without rebuilding whole page!)
        playBtn.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pool.size > 1) {
                heroSlideDir = -1
                heroIdx = (safeIdx - 1 + pool.size) % pool.size
                scheduleHeroAutoSlide(10_000L)
                replaceHeroSlide(pool, autoFocusPlay = true)
                true
            } else false
        }
        val focusPrev = playBtn.onFocusChangeListener
        playBtn.setOnFocusChangeListener { v, hasFocus ->
            focusPrev?.onFocusChange(v, hasFocus)
            if (hasFocus && usesHeroShowcaseTab()) {
                setHeroPrimeBrowseMode(false)
            }
        }
        ctaRow.addView(playBtn)
        ctaRow.addView(spaceW(dp(12)))
        val moreInfoBtn = buildActionBtn("More Info", R.drawable.ic_info, "#48FFFFFF", "#FFFFFF", "#FFFFFF", large = !isShortTv) {
            openDetail(heroActiveItemRef ?: item)
        }
        ctaRow.addView(moreInfoBtn)
        // Keep billboard clean with 2 full-height buttons (Play + More Info) — trailer autoplays inline!
        val nextOnRight = View.OnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && pool.size > 1) {
                heroSlideDir = 1
                heroIdx = (safeIdx + 1) % pool.size
                scheduleHeroAutoSlide(10_000L)
                replaceHeroSlide(pool, autoFocusPlay = true)
                true
            } else false
        }
        moreInfoBtn.setOnKeyListener(nextOnRight)
        ctaRow.visibility = if (heroPrimeMode) View.GONE else View.VISIBLE
        heroCtaRowRef = ctaRow
        infoCol.addView(ctaRow)

        // Clean Amazon Prime-style availability line shown when browsing cards below!
        val primeBadge = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = if (heroPrimeMode) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_check)
                setColorFilter(Color.parseColor("#38BDF8"))
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
            })
            addView(TextView(this@MainActivity).apply {
                text = "Tersedia di Nontonin · Sub Indo"
                setTextColor(Color.parseColor("#D4E4F7"))
                textSize = 12f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
            })
        }
        heroPrimeBadgeRef = primeBadge
        infoCol.addView(primeBadge)

        hero.addView(infoCol)

        // Subtle Netflix-style slide dots tucked cleanly in bottom-right of Hero
        heroDotRowRef = null
        if (pool.size > 1) {
            val dotRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = if (heroPrimeMode) View.GONE else View.VISIBLE
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.END
                ).apply {
                    marginEnd = padH
                    bottomMargin = if (compact) dp(14) else ((pinnedHeroHeight() - heroPeekTopMargin()) + dp(26))
                }
            }
            heroDotRowRef = dotRow
            for (i in pool.indices) {
                dotRow.addView(View(this).apply {
                    background = UiStyle.roundedBox(this@MainActivity, if (i == safeIdx) "#E50914" else "#4DFFFFFF", "#00000000", 99, 0)
                    layoutParams = LinearLayout.LayoutParams(dp(if (i == safeIdx) 20 else 6), dp(4)).apply {
                        marginStart = dp(5)
                    }
                    setOnClickListener {
                        heroIdx = i
                        scheduleHeroAutoSlide(10_000L)
                        replaceHeroSlide(pool, autoFocusPlay = false)
                    }
                })
            }
            hero.addView(dotRow)
        }
        if (autoFocusPlay) {
            playBtn.post { playBtn.requestFocus() }
        }
        scheduleHeroAutoSlide(7000L)

        // Immediately hydrate from warm RAM/disk TMDB cache (0ms, zero pop-in!)
        val cachedMeta = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
        if (cachedMeta == null) {
            val fb = Runnable {
                if (heroTitleTextRef === titleTv && titleLogoImg.visibility != View.VISIBLE && !isFinishing && !isDestroyed) {
                    titleTv.visibility = View.VISIBLE
                    titleTv.animate().alpha(1f).setDuration(200L).start()
                }
            }
            heroTitleFallbackRunnable = fb
            handler.postDelayed(fb, 1800L)
        }
        fun applyHeroMeta(meta: TmdbMeta) {
            heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
            if (meta.backdropUrl.isNotBlank()) {
                rightPoster.visibility = View.GONE
                PosterLoader.loadBackdropCrossfade(meta.backdropUrl, bgPrevImg, bgImg, targetAlpha = 0.90f) {
                    if (!compact) applyImageTopBias(bgImg)
                }
                heroAnim?.cancel()
                if (compact) heroAnim = NetflixMotion.startKenBurns(bgImg)
            }
            if (meta.logoUrl.isNotBlank()) {
                titleTv.visibility = View.GONE
                val alreadyWarm = PosterLoader.hasCachedLogo(meta.logoUrl)
                PosterLoader.loadLogo(meta.logoUrl, titleLogoImg) { loaded ->
                    if (isFinishing || isDestroyed || heroTitleLogoRef !== titleLogoImg) return@loadLogo
                    if (loaded) {
                        titleTv.visibility = View.GONE
                        titleLogoImg.visibility = View.VISIBLE
                        if (alreadyWarm) {
                            titleLogoImg.alpha = 1f
                        } else {
                            titleLogoImg.alpha = 0f
                            titleLogoImg.animate().alpha(1f).setDuration(200L).start()
                        }
                    } else {
                        titleLogoImg.visibility = View.GONE
                        titleTv.visibility = View.VISIBLE
                        titleTv.animate().alpha(1f).setDuration(200L).start()
                    }
                }
            } else {
                titleLogoImg.visibility = View.GONE
                titleTv.visibility = View.VISIBLE
                titleTv.animate().alpha(1f).setDuration(200L).start()
            }
            if (meta.overview.isNotBlank()) {
                synTv.text = meta.overview
                synTv.animate().alpha(1f).setDuration(220L).start()
            }
            if (meta.rating.isNotBlank() || meta.certification.isNotBlank() || meta.runtimeMinutes > 0) {
                metaHolder.removeAllViews()
                metaHolder.addView(
                    NetflixMotion.buildMetaBadgeRow(
                        context = this@MainActivity,
                        rating = meta.rating.ifBlank { item.rating },
                        year = item.year,
                        quality = item.quality,
                        isSeries = item.isSeries,
                        large = !compact,
                        certification = meta.certification,
                        runtimeMinutes = meta.runtimeMinutes
                    )
                )
            }
            if (meta.youtubeKey.isNotBlank()) {
                // Autoplay MP4 trailer via TextureView + MediaPlayer (TV + Mobile, ScrollView-safe!)
                if (AppSettings.heroVideoBgEnabled(this@MainActivity) &&
                    !detailDialogOpen &&
                    (activeTab == Tab.HOME || usesHeroShowcaseTab())
                ) {
                    val ytKey = meta.youtubeKey
                    val tabSnapHero = activeTab
                    fun startVideo(localPath: String?, fallbackUrl: String?) {
                        val sourceLabel = if (localPath != null) "local" else "remote"
                        val userPreviewingOther = activePreviewKey.isNotBlank() && activePreviewKey != item.link
                        if (!isFinishing && !isDestroyed && activeTab == tabSnapHero && !detailDialogOpen &&
                            !userPreviewingOther &&
                            heroIdx.coerceIn(0, pool.lastIndex) == safeIdx && heroTextureView === tvVideo
                        ) {
                            fun beginPlayback(surfaceTexture: SurfaceTexture) {
                                if (heroTextureView !== tvVideo || heroMediaPlayer != null) return
                                try {
                                    val surface = Surface(surfaceTexture)
                                    heroSurface = surface
                                    val mp = MediaPlayer()
                                    heroMediaPlayer = mp
                                    mp.setSurface(surface)
                                    mp.isLooping = true
                                    if (localPath != null) {
                                        mp.setDataSource(localPath)
                                    } else if (fallbackUrl != null) {
                                        val hdrs = TrailerStreamResolver.getStreamHeaders(fallbackUrl)
                                        if (hdrs.isNotEmpty()) {
                                            mp.setDataSource(this@MainActivity, Uri.parse(fallbackUrl), hdrs)
                                        } else {
                                            mp.setDataSource(this@MainActivity, Uri.parse(fallbackUrl))
                                        }
                                    } else {
                                        stopHeroVideo()
                                        return
                                    }
                                    mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                        if (heroTextureView === tvVideo) applyCenterCropMatrix(tvVideo, vw, vh)
                                    }
                                    mp.setOnPreparedListener { player ->
                                        if (heroTextureView !== tvVideo || heroMediaPlayer !== player) return@setOnPreparedListener
                                        val vol = if (heroMuted) 0f else 1f
                                        player.setVolume(vol, vol)
                                        heroVideoPlaying = true
                                        if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                                        applyCenterCropMatrix(tvVideo, player.videoWidth, player.videoHeight)
                                        rightPoster.visibility = View.GONE
                                        // Smooth Netflix dim-photo -> fade-into-trailer transition!
                                        bgImg.animate().cancel()
                                        bgImg.animate().alpha(0f).setDuration(360L).start()
                                        tvVideo.visibility = View.VISIBLE
                                        tvVideo.animate().cancel()
                                        tvVideo.animate().alpha(1f).setDuration(420L).start()
                                        enterFullCinemaTrailerMode()
                                        if ((!isCompact() || mainScroll.scrollY <= dp(160)) && !detailDialogOpen) {
                                            player.start()
                                        }
                                        scheduleHeroAutoSlide(25_000L)
                                        if (localPath == null && fallbackUrl != null) {
                                            TrailerStreamResolver.cacheInBackground(this@MainActivity, ytKey, fallbackUrl)
                                        }
                                        Log.d("HeroTrailer", "Playing $ytKey ($sourceLabel)")
                                    }
                                    mp.setOnErrorListener { _, what, extra ->
                                        Log.w("HeroTrailer", "MediaPlayer error $what/$extra for $ytKey ($sourceLabel)")
                                        if (localPath != null) {
                                            TrailerStreamResolver.deleteLocalFile(this@MainActivity, ytKey)
                                        }
                                        if (fallbackUrl != null) {
                                            TrailerStreamResolver.markStreamStalled(ytKey, fallbackUrl)
                                        }
                                        if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                                        stopHeroVideo()
                                        true
                                    }
                                    mp.prepareAsync()
                                    val wasOmdown = fallbackUrl?.contains("omdown.site", ignoreCase = true) == true
                                    if (wasOmdown) {
                                        val heroWd = Runnable {
                                            if (heroMediaPlayer === mp && !heroVideoPlaying && !detailDialogOpen && activeTab == tabSnapHero && heroIdx.coerceIn(0, pool.lastIndex) == safeIdx) {
                                                Log.w("HeroTrailer", "Hero prepare timeout (5.5s) for $ytKey — switching to fallback")
                                                TrailerStreamResolver.markStreamStalled(ytKey, fallbackUrl)
                                                stopHeroVideo()
                                                Lk21Client.executor.execute {
                                                    val fb = TrailerStreamResolver.resolveFallback(this@MainActivity, ytKey) ?: return@execute
                                                    handler.post {
                                                        if (activeTab == tabSnapHero && !detailDialogOpen && heroIdx.coerceIn(0, pool.lastIndex) == safeIdx && (activePreviewKey.isBlank() || activePreviewKey == item.link)) {
                                                            if (fb.localPath == null && fb.remoteUrl != null && fb.audioUrl != null) {
                                                                playHeroWithExoPlayer(ytKey, fb.remoteUrl, fb.audioUrl, tvVideo, bgImg)
                                                            } else {
                                                                startVideo(fb.localPath, fb.remoteUrl)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        handler.postDelayed(heroWd, 5_500L)
                                    }
                                } catch (t: Throwable) {
                                    Log.w("HeroTrailer", "Playback start failed for $ytKey: ${t.message}")
                                    if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                                    stopHeroVideo()
                                }
                            }

                            tvVideo.visibility = View.VISIBLE
                            if (tvVideo.isAvailable && tvVideo.surfaceTexture != null) {
                                beginPlayback(tvVideo.surfaceTexture!!)
                            } else {
                                tvVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        beginPlayback(st)
                                    }
                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                                        heroMediaPlayer?.let {
                                            applyCenterCropMatrix(tvVideo, it.videoWidth, it.videoHeight)
                                        }
                                    }
                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                            }
                        }
                    }

                    // Keep banner bright & crisp while trailer resolves/buffers; only dim once onPrepared fires!
                    val localFile = TrailerStreamResolver.getCachedLocalFile(this@MainActivity, ytKey)
                    if (localFile != null) {
                        heroTrailerLoadingKey = ""
                        startVideo(localFile.absolutePath, null)
                        prefetchUpcomingHeroTrailers(pool, safeIdx)
                    } else {
                        heroTrailerLoadingKey = ytKey
                        heroTrailerLoadStartedMs = SystemClock.elapsedRealtime()
                        Lk21Client.executor.execute {
                            val src = TrailerStreamResolver.resolveFastPlayback(this@MainActivity, ytKey)
                            prefetchUpcomingHeroTrailers(pool, safeIdx)
                            handler.post {
                                when {
                                    src?.localPath != null -> startVideo(src.localPath, null)
                                    src?.remoteUrl != null && src.audioUrl != null -> {
                                        val stillHeroSlide = activePreviewKey.isBlank() || activePreviewKey == item.link
                                        if (!isFinishing && !isDestroyed && activeTab == tabSnapHero && !detailDialogOpen &&
                                            stillHeroSlide && heroIdx.coerceIn(0, pool.lastIndex) == safeIdx && heroTextureView === tvVideo
                                        ) {
                                            playHeroWithExoPlayer(ytKey, src.remoteUrl, src.audioUrl, tvVideo, bgImg)
                                        }
                                    }
                                    src?.remoteUrl != null -> startVideo(null, src.remoteUrl)
                                    else -> {
                                        if (heroTrailerLoadingKey == ytKey) heroTrailerLoadingKey = ""
                                        val stillHeroSlide = activePreviewKey.isBlank() || activePreviewKey == item.link
                                        if (activeTab == tabSnapHero && heroIdx.coerceIn(0, pool.lastIndex) == safeIdx && !heroVideoPlaying && stillHeroSlide) {
                                            bgImg.animate().cancel()
                                            bgImg.animate().alpha(0.88f).setDuration(260L).start()
                                        }
                                        Log.w("HeroTrailer", "No trailer video available for $ytKey")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (cachedMeta != null) {
            applyHeroMeta(cachedMeta)
        }

        // Prefetch Detail + TMDB for active slide so pressing More Info opens instantaneously!
        Lk21Client.executor.execute {
            if (Lk21Client.getCachedDetail(item.link) == null) {
                Lk21Client.fetchDetail(item.link)
            }
            if (cachedMeta == null) {
                val meta = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                handler.post {
                    if (isFinishing || isDestroyed || !usesHeroShowcaseTab()) return@post
                    if (heroIdx.coerceIn(0, pool.lastIndex) != safeIdx) return@post
                    applyHeroMeta(meta)
                }
            }
        }

        return hero
    }

    private fun prefetchUpcomingHeroTrailers(pool: List<MovieItem>, currentIdx: Int) {
        if (pool.size <= 1) return
        val upcoming = listOf(1, 2, 3)
            .map { (currentIdx + it) % pool.size }
            .distinct()
            .filter { it != currentIdx }
            .map { pool[it] }
        if (upcoming.isEmpty()) return
        val warmTrailers = AppSettings.heroVideoBgEnabled(this)
        TmdbClient.executor.execute {
            val keys = mutableListOf<String>()
            for (next in upcoming) {
                if (isFinishing || isDestroyed) return@execute
                val meta = TmdbClient.getCached(this, next.title, next.year, next.isSeries)
                    ?: TmdbClient.fetchMeta(this, next.title, next.year, next.isSeries)
                if (meta != null) {
                    if (meta.backdropUrl.isNotBlank()) PosterLoader.preloadBackdrop(meta.backdropUrl)
                    if (meta.logoUrl.isNotBlank()) PosterLoader.preloadLogo(meta.logoUrl)
                    if (warmTrailers && meta.youtubeKey.isNotBlank()) keys.add(meta.youtubeKey)
                }
            }
            if (warmTrailers && keys.isNotEmpty() && !isFinishing && !isDestroyed) {
                TrailerStreamResolver.prefetch(this, keys)
            }
        }
    }

    private fun buildContinueWatchingRow(records: List<WatchRecord>): LinearLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        // Compact Amazon Prime-sized landscape 16:9 Continue Watching cards so 2 rows fit comfortably on 540dp TVs
        val cw = if (compact) dp(186) else dp(188)
        val ch = (cw * 9f / 16f).toInt()
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            translationZ = 1f
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (compact) 22 else 14)
            }
        }
        section.addView(buildRowHeading("Continue Watching", null) { switchTab(Tab.HISTORY) })

        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, dp(4), padH, dp(8))
            clipChildren = false
            clipToPadding = false
        }
        val dedupRecords = LinkedHashMap<String, WatchRecord>()
        for (r in records) {
            val normKey = r.title.lowercase()
                .replace(Regex("""\s*\(\d{4}\)\s*$"""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { r.mediaLink }
            if (!dedupRecords.containsKey(normKey)) dedupRecords[normKey] = r
        }
        for (r in dedupRecords.values.take(16)) {
            val movie = MovieItem(r.title, r.mediaLink, r.thumbnail, null, null, null, null, r.isSeries)
            val card = buildContinueWatchingCard(movie, r, cw, ch, hs)
            cardViewsByLink[movie.link] = card
            row.addView(card)
        }
        hs.addView(row)
        section.addView(hs)
        return section
    }

    private fun buildContinueWatchingCard(
        item: MovieItem,
        r: WatchRecord,
        widthPx: Int,
        heightPx: Int,
        parentHs: HorizontalScrollView
    ): FrameLayout {
        val card = NetflixMotion.roundedFrame(this, 7).apply {
            setBackgroundColor(Color.parseColor("#202026"))
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx).apply { marginEnd = dp(12) }
            setOnClickListener {
                lastFocusedMediaLink = item.link
                NetflixMotion.bounceClick(this) { openDetail(item) }
            }
        }
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val warmMeta = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        if (!warmMeta?.backdropUrl.isNullOrBlank()) {
            PosterLoader.loadWide(warmMeta!!.wideBackdropUrl.ifBlank { warmMeta.backdropUrl }, iv)
        } else {
            PosterLoader.load(item.thumbnail, iv)
            TmdbClient.executor.execute {
                val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                if (m.backdropUrl.isNotBlank()) {
                    handler.post {
                        if (!isFinishing && !isDestroyed) PosterLoader.loadWide(m.wideBackdropUrl.ifBlank { m.backdropUrl }, iv)
                    }
                }
            }
        }
        card.addView(iv)

        // Compact bottom gradient scrim so card art stays bright & crisp (no heavy shadow blanket!)
        card.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.verticalGradient("#00000000", "#55000000", "#DC000000")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), Gravity.BOTTOM)
        })

        // Subtle small play indicator at center
        card.addView(FrameLayout(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.roundedBox(this@MainActivity, "#66000000", "#99FFFFFF", 99, 1)
            layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.ic_play)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER)
            })
        })

        val labelCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = false
            isFocusable = false
            setPadding(dp(10), 0, dp(10), dp(10))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        labelCol.addView(TextView(this).apply {
            text = r.title
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val sub = if (r.episodeNo > 0) {
            val epTag = if (r.season.isNotBlank()) "S${r.season} · E${r.episodeNo}" else "Episode ${r.episodeNo}"
            if (r.positionMs > 10_000L) "$epTag · ${NetflixMotion.formatClock(r.positionMs)}" else epTag
        } else if (r.positionMs > 10_000L) {
            NetflixMotion.formatClock(r.positionMs)
        } else {
            "Lanjutkan"
        }
        labelCol.addView(TextView(this).apply {
            text = sub
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 10.5f
            typeface = UiStyle.fontBody(this@MainActivity, 600)
            maxLines = 1
        })
        card.addView(labelCol)

        val pct = if (r.durationMs > 0L) {
            ((r.positionMs * 100.0) / r.durationMs).toInt().coerceIn(8, 96)
        } else 30
        val barTrack = FrameLayout(this).apply {
            isClickable = false
            isFocusable = false
            setBackgroundColor(Color.parseColor("#4DFFFFFF"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM)
        }
        barTrack.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#E50914"))
            layoutParams = FrameLayout.LayoutParams((widthPx * pct) / 100, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        card.addView(barTrack)

        val ring = View(this).apply {
            visibility = View.GONE
            background = NetflixMotion.focusRingDrawable(this@MainActivity, 7, 2)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        card.addView(ring)
        NetflixMotion.attachPosterFocus(card, ring, scale = 1.055f)
        attachCardFocusHelpers(card, item, parentHs)
        return card
    }

    private fun buildTop10Row(title: String, items: List<MovieItem>, onExplore: () -> Unit): LinearLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val posterW = if (compact) dp(96) else dp(110)
        val cardH = (posterW * 1.48f).toInt()

        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (compact) 22 else 14)
            }
        }
        section.addView(buildRowHeading(title, "TOP 10", onExplore))

        val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, dp(4), padH, dp(8))
            clipChildren = false
            clipToPadding = false
        }
        items.take(10).forEachIndexed { idx, item ->
            val isDoubleDigit = idx + 1 >= 10
            val cellW = posterW + if (isDoubleDigit) dp(if (compact) 68 else 82) else dp(if (compact) 44 else 56)
            val cell = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(cellW, cardH).apply { marginEnd = dp(if (isDoubleDigit) 14 else 12) }
                clipChildren = false
                setOnClickListener { NetflixMotion.bounceClick(this) { openDetail(item) } }
            }
            // Giant outlined vector rank number 1–10 scaled to compact cardH
            val rankView = NetflixRankNumberView(this, idx + 1).apply {
                layoutParams = FrameLayout.LayoutParams(
                    if (isDoubleDigit) dp(if (compact) 76 else 90) else dp(if (compact) 58 else 66),
                    (cardH * 0.94f).toInt(),
                    Gravity.START or Gravity.BOTTOM
                )
            }
            cell.addView(rankView)

            val posterFrame = NetflixMotion.roundedFrame(this, 6).apply {
                setBackgroundColor(Color.parseColor("#222228"))
                layoutParams = FrameLayout.LayoutParams(posterW, cardH, Gravity.END)
                elevation = dp(10).toFloat()
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            PosterLoader.load(item.thumbnail, iv)
            posterFrame.addView(iv)

            item.quality?.takeIf { isCompact() && it.isNotBlank() }?.let { q ->
                posterFrame.addView(buildQualityPill(q))
            }

            val overlay = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                alpha = 0f
                setPadding(dp(7), dp(18), dp(7), dp(7))
                background = UiStyle.verticalGradient("#00000000", "#AA000000", "#F0000000")
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            }
            overlay.addView(TextView(this).apply {
                text = item.title
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            posterFrame.addView(overlay)

            val ring = View(this).apply {
                visibility = View.GONE
                background = NetflixMotion.focusRingDrawable(this@MainActivity, 6, 3)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            posterFrame.addView(ring)
            cell.addView(posterFrame)

            NetflixMotion.attachPosterFocus(cell, ring, scale = 1.06f, overlay = overlay)
            attachCardFocusHelpers(cell, item, hs)
            cardViewsByLink[item.link] = cell
            row.addView(cell)
        }
        hs.addView(row)
        section.addView(hs)
        return section
    }

    private fun buildSpotlightTrailerBanner(item: MovieItem, badgeLabel: String, accentHex: String): FrameLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val cardH = if (compact) dp(292) else dp(264)

        val outer = FrameLayout(this).apply {
            setPadding(padH, 0, padH, dp(28))
            clipChildren = false
            clipToPadding = false
        }
        val card = NetflixMotion.roundedFrame(this, 12).apply {
            setBackgroundColor(Color.parseColor("#111116"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cardH)
            elevation = dp(8).toFloat()
        }

        val warmSpot = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        val bg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.85f
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        // Avoid flashing a cropped vertical poster when the HD 16:9 backdrop is already cached!
        if (!warmSpot?.backdropUrl.isNullOrBlank()) {
            PosterLoader.loadBackdrop(warmSpot!!.backdropUrl, bg)
        } else {
            PosterLoader.load(item.thumbnail, bg)
        }
        card.addView(bg)

        val tex = TextureView(this).apply {
            visibility = View.GONE
            alpha = 0f
            isClickable = false
            isFocusable = false
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        card.addView(tex)

        // Left & bottom dark scrims so title/buttons remain ultra-legible over trailer video
        card.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.horizontalGradient("#F508080A", "#A608080A", "#1208080A")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        card.addView(View(this).apply {
            isClickable = false
            isFocusable = false
            background = UiStyle.verticalGradient("#1208080A", "#0808080A", "#E608080A")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        // Top-right subtle "PREVIEW" badge that toggles inline trailer cleanly on mobile
        val trailerBadge = TextView(this).apply {
            text = if (compact) "▶ PREVIEW" else "PREVIEW"
            setTextColor(Color.parseColor("#E4E4EA"))
            textSize = 9.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = 0.14f
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = UiStyle.roundedBox(this@MainActivity, "#99000000", "#44FFFFFF", 99, 1)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(14)
                marginEnd = dp(16)
            }
        }
        card.addView(trailerBadge)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (compact) 16 else 28), dp(18), dp(if (compact) 16 else 28), dp(if (compact) 16 else 24))
            layoutParams = FrameLayout.LayoutParams(
                if (compact) ViewGroup.LayoutParams.MATCH_PARENT else (resources.displayMetrics.widthPixels * 0.50f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        }
        info.addView(TextView(this).apply {
            text = badgeLabel
            setTextColor(Color.WHITE)
            textSize = 9.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = 0.16f
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = UiStyle.roundedBox(this@MainActivity, accentHex, "#00000000", 4, 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        })
        val logoImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(if (compact) 156 else 240), dp(if (compact) 42 else 64)).apply {
                bottomMargin = dp(if (compact) 6 else 8)
            }
        }
        val titleTv = TextView(this).apply {
            text = item.title
            setTextColor(Color.WHITE)
            textSize = if (compact) 19f else 26f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(10f, 0f, 3f, Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        info.addView(logoImg)
        info.addView(titleTv)

        val metaHolder = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            addView(NetflixMotion.buildMetaBadgeRow(this@MainActivity, item.rating, item.year, item.quality, item.isSeries, large = false))
        }
        info.addView(metaHolder)

        val synTv = TextView(this).apply {
            text = ""
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#E0E0E8"))
            textSize = if (compact) 11.5f else 13f
            setLineSpacing(0f, 1.3f)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        info.addView(synTv)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val playBtn = buildActionBtn(if (compact) "Putar" else "Play", R.drawable.ic_play, "#FFFFFF", "#000000", "#E50914", large = false) {
            directPlay(item, btnRow.getChildAt(0))
        }
        val infoBtn = buildActionBtn(if (compact) "Info" else "More Info", R.drawable.ic_info, "#44FFFFFF", "#FFFFFF", "#FFFFFF", large = false) {
            openDetail(item)
        }
        btnRow.addView(playBtn)
        btnRow.addView(spaceW(dp(10)))
        btnRow.addView(infoBtn)
        info.addView(btnRow)
        card.addView(info)

        val applySpotMeta: (TmdbMeta?) -> Unit = { meta ->
            if (meta != null && !isFinishing && !isDestroyed) {
                if (meta.backdropUrl.isNotBlank()) PosterLoader.loadBackdrop(meta.backdropUrl, bg)
                if (meta.logoUrl.isNotBlank()) {
                    // Reserve logo slot cleanly while PNG decodes so plain text never flashes over it!
                    logoImg.visibility = View.VISIBLE
                    titleTv.visibility = View.GONE
                    PosterLoader.loadLogo(meta.logoUrl, logoImg) { ok ->
                        if (!ok && !isFinishing && !isDestroyed) {
                            logoImg.visibility = View.GONE
                            titleTv.visibility = View.VISIBLE
                        }
                    }
                }
                if (meta.overview.isNotBlank()) {
                    synTv.text = meta.overview
                    synTv.visibility = View.VISIBLE
                }
                metaHolder.removeAllViews()
                metaHolder.addView(
                    NetflixMotion.buildMetaBadgeRow(
                        context = this,
                        rating = meta.rating.ifBlank { item.rating },
                        year = item.year,
                        quality = item.quality,
                        isSeries = item.isSeries,
                        large = false,
                        certification = meta.certification,
                        runtimeMinutes = meta.runtimeMinutes
                    )
                )
            }
        }
        if (warmSpot != null) {
            applySpotMeta(warmSpot)
        } else {
            TmdbClient.executor.execute {
                val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries)
                if (m != null) handler.post { applySpotMeta(m) }
            }
        }

        // Inline trailer autoplay when dwelling on Play/More Info inside this landscape card (1 decoder at a time!)
        val startInlineTrailer = {
            if (AppSettings.heroVideoBgEnabled(this) && !detailDialogOpen && activeTab == Tab.HOME) {
                inlineSpotRunnable?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    if (isFinishing || isDestroyed || detailDialogOpen || activeTab != Tab.HOME) return@Runnable
                    if (!playBtn.hasFocus() && !infoBtn.hasFocus() && !isCompact()) return@Runnable
                    val meta = TmdbClient.getCached(this, item.title, item.year, item.isSeries) ?: return@Runnable
                    val ytKey = meta.youtubeKey
                    if (ytKey.isBlank() || inlineSpotKey == item.link) return@Runnable
                    stopHeroVideo()
                    inlineSpotKey = item.link
                    inlineSpotTexture = tex
                    inlineSpotBadgeRef = trailerBadge
                    trailerBadge.text = "● TRAILER"
                    trailerBadge.setTextColor(Color.parseColor("#FF6B72"))
                    val hint = if (meta.tmdbId > 0) "tmdb=${if (item.isSeries) "tv" else "movie"}:${meta.tmdbId}" else null
                    Lk21Client.executor.execute {
                        val src = TrailerStreamResolver.resolveFastPlayback(this, ytKey, hint)
                        if (src == null) {
                            handler.post { if (inlineSpotKey == item.link) stopInlineSpotlightVideo() }
                            return@execute
                        }
                        handler.post {
                            if (inlineSpotKey != item.link || isFinishing || isDestroyed || detailDialogOpen || activeTab != Tab.HOME) return@post
                            val playOnSt: (SurfaceTexture) -> Unit = playOnSt@{ st ->
                                try {
                                    val surf = Surface(st)
                                    inlineSpotSurface = surf
                                    val mp = MediaPlayer()
                                    inlineSpotPlayer = mp
                                    mp.setSurface(surf)
                                    mp.isLooping = true
                                    if (src.localPath != null) {
                                        mp.setDataSource(src.localPath)
                                    } else if (src.remoteUrl != null && src.headers.isNotEmpty()) {
                                        mp.setDataSource(this@MainActivity, Uri.parse(src.remoteUrl), src.headers)
                                    } else if (src.remoteUrl != null) {
                                        mp.setDataSource(this@MainActivity, Uri.parse(src.remoteUrl))
                                    } else {
                                        stopInlineSpotlightVideo()
                                        return@playOnSt
                                    }
                                    mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                        if (inlineSpotTexture === tex) applyCenterCropMatrix(tex, vw, vh)
                                    }
                                    mp.setOnPreparedListener { p ->
                                        if (inlineSpotPlayer !== p || inlineSpotTexture !== tex) return@setOnPreparedListener
                                        val vol = if (AppSettings.heroTrailerAudioOn(this)) 0.85f else 0f
                                        p.setVolume(vol, vol)
                                        applyCenterCropMatrix(tex, p.videoWidth, p.videoHeight)
                                        tex.visibility = View.VISIBLE
                                        tex.animate().alpha(0.92f).setDuration(350L).start()
                                        p.start()
                                        Log.d("HeroTrailer", "Spotlight playing $ytKey (${if (src.localPath != null) "local" else "stream"})")
                                    }
                                    mp.setOnErrorListener { _, what, extra ->
                                        Log.w("HeroTrailer", "Spotlight error $what/$extra for $ytKey")
                                        TrailerStreamResolver.invalidateUrl(ytKey, src.remoteUrl)
                                        stopInlineSpotlightVideo()
                                        true
                                    }
                                    mp.prepareAsync()
                                } catch (t: Throwable) {
                                    Log.w("HeroTrailer", "Spotlight start failed for $ytKey: ${t.message}")
                                    stopInlineSpotlightVideo()
                                }
                            }
                            if (tex.isAvailable && tex.surfaceTexture != null) {
                                playOnSt(tex.surfaceTexture!!)
                            } else {
                                tex.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                        if (inlineSpotKey == item.link) playOnSt(st)
                                    }
                                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                }
                                tex.visibility = View.VISIBLE
                            }
                        }
                    }
                }
                inlineSpotRunnable = r
                handler.postDelayed(r, if (isCompact()) 0L else 850L)
            }
        }
        val prevPlayFocus = playBtn.onFocusChangeListener
        playBtn.setOnFocusChangeListener { v, hasFocus ->
            prevPlayFocus?.onFocusChange(v, hasFocus)
            if (hasFocus) startInlineTrailer()
        }
        val prevInfoFocus = infoBtn.onFocusChangeListener
        infoBtn.setOnFocusChangeListener { v, hasFocus ->
            prevInfoFocus?.onFocusChange(v, hasFocus)
            if (hasFocus) startInlineTrailer()
        }
        if (compact) {
            // Avoid accidental dual video decoding while scrolling on phones: toggle only via PREVIEW pill.
            trailerBadge.setOnClickListener {
                if (inlineSpotKey == item.link) {
                    stopInlineSpotlightVideo()
                    trailerBadge.text = "▶ PREVIEW"
                    trailerBadge.setTextColor(Color.parseColor("#E4E4EA"))
                } else {
                    startInlineTrailer()
                }
            }
        }

        outer.addView(card)
        return outer
    }

    private fun buildSpotlightBanner(eyebrow: String, item: MovieItem, accentHex: String): FrameLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val wrapper = FrameLayout(this).apply {
            setPadding(padH, 0, padH, 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(28)
            }
        }
        val card = NetflixMotion.roundedFrame(this, 10).apply {
            background = UiStyle.roundedBox(this@MainActivity, "#111114", "#1FFFFFFF", 10, 1)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (compact) dp(210) else dp(256))
        }
        val bg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.42f
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        PosterLoader.load(item.thumbnail, bg)
        card.addView(bg)

        val rightPoster = NetflixMotion.roundedFrame(this, 7).apply {
            val ph = if (compact) dp(170) else dp(216)
            val pw = (ph * 0.66f).toInt()
            layoutParams = FrameLayout.LayoutParams(pw, ph, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = if (compact) dp(14) else dp(38)
            }
            alpha = if (compact) 0.4f else 0.96f
            addView(ImageView(this@MainActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                PosterLoader.load(item.thumbnail, this)
            })
        }
        card.addView(rightPoster)

        card.addView(View(this).apply {
            background = UiStyle.horizontalGradient("#F5101012", "#D9101012", "#28101012")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(26), dp(20), dp(26), dp(20))
            layoutParams = FrameLayout.LayoutParams(
                if (compact) ViewGroup.LayoutParams.MATCH_PARENT else (resources.displayMetrics.widthPixels * 0.56f).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val eyeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        }
        eyeRow.addView(View(this).apply {
            background = UiStyle.roundedBox(this@MainActivity, accentHex, "#00000000", 99, 0)
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(8) }
        })
        eyeRow.addView(TextView(this).apply {
            text = eyebrow
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 10.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = 0.08f
        })
        col.addView(eyeRow)

        col.addView(TextView(this).apply {
            text = item.title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 22f else 32f)
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            letterSpacing = -0.015f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        })
        col.addView(NetflixMotion.buildMetaBadgeRow(this, item.rating, item.year, item.quality, item.isSeries, large = false).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        })
        val ovTv = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#E0E0E6"))
            textSize = 12.5f
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        col.addView(ovTv)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(buildActionBtn("Tonton", R.drawable.ic_play, "#FFFFFF", "#000000", "#E50914") {
            openDetail(item)
        })
        btnRow.addView(spaceW(dp(10)))
        btnRow.addView(buildActionBtn("Detail", R.drawable.ic_info, "#B855555A", "#FFFFFF", "#FFFFFF") {
            openDetail(item)
        })
        col.addView(btnRow)
        card.addView(col)
        wrapper.addView(card)

        // Lazy TMDB 16:9 backdrop for Spotlight Banner
        Lk21Client.executor.execute {
            val meta = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (meta.backdropUrl.isNotBlank()) {
                    rightPoster.visibility = View.GONE
                    bg.alpha = 0.85f
                    PosterLoader.loadBackdrop(meta.backdropUrl, bg)
                }
                if (meta.overview.isNotBlank()) {
                    ovTv.text = meta.overview
                    ovTv.visibility = View.VISIBLE
                }
            }
        }

        return wrapper
    }

    private fun buildWideRecRow(title: String, items: List<MovieItem>, onExplore: () -> Unit): LinearLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val cw = if (compact) dp(186) else dp(188)
        val ch = (cw * 9f / 16f).toInt()
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (compact) 22 else 14)
            }
        }
        section.addView(buildRowHeading(title, null, onExplore))
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, dp(6), padH, dp(10))
            clipChildren = false
            clipToPadding = false
        }
        for (item in items.take(24)) {
            val card = NetflixMotion.roundedFrame(this, 7).apply {
                setBackgroundColor(Color.parseColor("#202026"))
                layoutParams = LinearLayout.LayoutParams(cw, ch).apply { marginEnd = dp(12) }
                setOnClickListener {
                    lastFocusedMediaLink = item.link
                    NetflixMotion.bounceClick(this) { openDetail(item) }
                }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val warm = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
            if (!warm?.backdropUrl.isNullOrBlank()) {
                PosterLoader.loadWide(warm!!.wideBackdropUrl.ifBlank { warm.backdropUrl }, iv)
            } else {
                PosterLoader.load(item.thumbnail, iv)
                TmdbClient.executor.execute {
                    val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                    if (m.backdropUrl.isNotBlank()) {
                        handler.post {
                            if (!isFinishing && !isDestroyed) PosterLoader.loadWide(m.wideBackdropUrl.ifBlank { m.backdropUrl }, iv)
                        }
                    }
                }
            }
            card.addView(iv)
            item.quality?.takeIf { isCompact() && it.isNotBlank() }?.let { card.addView(buildQualityPill(it)) }
            card.addView(View(this).apply {
                isClickable = false
                isFocusable = false
                background = UiStyle.verticalGradient("#00000000", "#55000000", "#EB000000")
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(58), Gravity.BOTTOM)
            })
            val labelCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = false
                isFocusable = false
                setPadding(dp(10), 0, dp(10), dp(8))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            }
            labelCol.addView(TextView(this).apply {
                text = item.title
                setTextColor(Color.WHITE)
                textSize = 12.5f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            labelCol.addView(TextView(this).apply {
                text = "${NetflixMotion.matchPercent(item.rating)}${if (!item.year.isNullOrBlank()) " · ${item.year}" else ""}"
                setTextColor(Color.parseColor("#46D369"))
                textSize = 10f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                maxLines = 1
            })
            card.addView(labelCol)
            val ring = View(this).apply {
                visibility = View.GONE
                background = NetflixMotion.focusRingDrawable(this@MainActivity, 7, 3)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            card.addView(ring)
            NetflixMotion.attachPosterFocus(card, ring, scale = 1.055f)
            attachCardFocusHelpers(card, item, hs)
            cardViewsByLink[item.link] = card
            row.addView(card)
        }
        hs.addView(row)
        section.addView(hs)
        return section
    }

    private fun buildPosterRow(title: String, items: List<MovieItem>, onExplore: () -> Unit): LinearLayout {
        val compact = isCompact()
        val padH = if (compact) dp(16) else dp(60)
        val cw = if (compact) dp(104) else dp(122)
        val ch = (cw * 1.5f).toInt()
        val section = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(if (compact) 22 else 14)
            }
        }
        section.addView(buildRowHeading(title, null, onExplore))

        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, dp(10), padH, dp(12))
            clipChildren = false
            clipToPadding = false
        }
        for (item in items.take(30)) {
            val card = buildPosterCard(item, cw, ch, badgeText = if (isCompact()) item.quality else null, watchRecord = null, parentHs = hs)
            cardViewsByLink[item.link] = card
            row.addView(card)
        }
        hs.addView(row)
        section.addView(hs)
        return section
    }

    private fun buildRowHeading(title: String, tag: String?, onExplore: () -> Unit): LinearLayout {
        val padH = if (isCompact()) dp(16) else dp(60)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((padH - dp(8)).coerceAtLeast(0), 0, padH, dp(4))
        }
        val btn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(10), dp(4))
            setOnClickListener { NetflixMotion.bounceClick(this, onExplore) }
            if (!isCompact()) {
                isFocusable = false
                isFocusableInTouchMode = false
            }
        }
        if (tag != null) {
            btn.addView(TextView(this).apply {
                text = tag
                setTextColor(Color.WHITE)
                textSize = 9.5f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = UiStyle.roundedBox(this@MainActivity, "#E50914", "#00000000", 3, 0)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
            })
        }
        btn.addView(TextView(this).apply {
            text = title
            setTextColor(Color.parseColor("#F0F0F5"))
            textSize = if (isCompact()) 15.5f else 17.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
        })
        val chevron = TextView(this).apply {
            text = "  ›"
            setTextColor(Color.parseColor("#E50914"))
            textSize = if (isCompact()) 16f else 19f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            alpha = 0f
        }
        btn.addView(chevron)
        NetflixMotion.attachTvFocus(
            btn,
            UiStyle.roundedBox(this, "#00000000", "#00000000", 6, 0),
            UiStyle.roundedBox(this, "#1EFFFFFF", "#FFFFFF", 6, 2),
            scale = 1.03f
        ) { hasFocus ->
            chevron.animate().alpha(if (hasFocus) 1f else 0f).setDuration(140L).start()
        }
        wrap.addView(btn)
        return wrap
    }

    private fun buildPosterCard(
        item: MovieItem,
        widthPx: Int,
        heightPx: Int,
        badgeText: String?,
        watchRecord: WatchRecord?,
        parentHs: HorizontalScrollView? = null
    ): FrameLayout {
        val card = NetflixMotion.roundedFrame(this, 6).apply {
            setBackgroundColor(Color.parseColor("#222228"))
            layoutParams = LinearLayout.LayoutParams(widthPx, heightPx).apply { marginEnd = dp(12) }
            setOnClickListener {
                lastFocusedMediaLink = item.link
                NetflixMotion.bounceClick(this) { openDetail(item) }
            }
        }
        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        PosterLoader.load(item.thumbnail, iv)
        card.addView(iv)

        if (!badgeText.isNullOrBlank()) {
            card.addView(buildQualityPill(badgeText))
        }

        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = 0f
            setPadding(dp(8), dp(22), dp(8), dp(10))
            background = UiStyle.verticalGradient("#00000000", "#A8000000", "#F0000000")
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        overlay.addView(TextView(this).apply {
            text = item.title
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        overlay.addView(TextView(this).apply {
            text = "${NetflixMotion.matchPercent(item.rating)}${if (!item.year.isNullOrBlank()) " · ${item.year}" else ""}"
            setTextColor(Color.parseColor("#46D369"))
            textSize = 10f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
        })
        card.addView(overlay)

        if (watchRecord != null) {
            if (watchRecord.episodeNo > 0) {
                card.addView(TextView(this).apply {
                    text = if (watchRecord.season.isNotBlank()) "S${watchRecord.season} · E${watchRecord.episodeNo}" else "E${watchRecord.episodeNo}"
                    setTextColor(Color.WHITE)
                    textSize = 9.5f
                    typeface = UiStyle.fontBody(this@MainActivity, 700)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = UiStyle.roundedBox(this@MainActivity, "#DB0B0B0D", "#40FFFFFF", 3, 1)
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
                        leftMargin = dp(6)
                        bottomMargin = dp(8)
                    }
                })
            }
            val pct = if (watchRecord.durationMs > 0L) {
                ((watchRecord.positionMs * 100.0) / watchRecord.durationMs).toInt().coerceIn(8, 96)
            } else 32
            val barTrack = FrameLayout(this).apply {
                setBackgroundColor(Color.parseColor("#48FFFFFF"))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.BOTTOM)
            }
            barTrack.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#E50914"))
                layoutParams = FrameLayout.LayoutParams((widthPx * pct) / 100, ViewGroup.LayoutParams.MATCH_PARENT)
            })
            card.addView(barTrack)
        }

        val ring = View(this).apply {
            visibility = View.GONE
            background = NetflixMotion.focusRingDrawable(this@MainActivity, 6, 2)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        card.addView(ring)
        NetflixMotion.attachPosterFocus(card, ring, scale = 1.065f, overlay = overlay)
        attachCardFocusHelpers(card, item, parentHs)
        return card
    }

    private fun attachCardFocusHelpers(card: View, item: MovieItem, parentHs: HorizontalScrollView?) {
        // Prevent getting trapped below when Prime Browse Mode hides Play/More Info & top nav!
        card.setOnKeyListener { v, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && usesHeroShowcaseTab()) {
                val parentGrid = v.parent as? GridLayout
                val isTopRow = if (parentGrid != null && parentGrid.columnCount > 0) {
                    false // Let FocusFinder move cleanly from Grid row 0 up to the filter pills bar (Populer/Terbaru/Filter)
                } else {
                    val section = parentHs?.parent as? View
                    val extraBox = extraRowsContainer
                    val inExtraBox = section != null && extraBox != null && section.parent === extraBox
                    if (inExtraBox) {
                        // Never snap to Hero when pressing UP inside lazy category rails!
                        false
                    } else {
                        val sectionIdx = if (section != null) contentHost.indexOfChild(section) else -1
                        if (sectionIdx < 0) {
                            false
                        } else {
                            // Only treat as top row if NO focusable section exists above it in contentHost
                            var hasAbove = false
                            for (i in 0 until sectionIdx) {
                                val sib = contentHost.getChildAt(i)
                                if (sib != null && sib.visibility == View.VISIBLE && sib.height > 0 && sib is ViewGroup && sib.hasFocusable()) {
                                    hasAbove = true
                                    break
                                }
                            }
                            !hasAbove
                        }
                    }
                }
                if (isTopRow && pinnedHeroHost?.visibility == View.VISIBLE) {
                    exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 500L
                    mainScroll.smoothScrollTo(0, 0)
                    setHeroPrimeBrowseMode(false)
                    heroCtaRowRef?.getChildAt(0)?.let { play ->
                        play.requestFocus()
                        play.post { play.requestFocus() }
                    }
                    return@setOnKeyListener true
                }
            }
            false
        }
        val prevFocus = card.onFocusChangeListener
        card.setOnFocusChangeListener { v, hasFocus ->
            prevFocus?.onFocusChange(v, hasFocus)
                if (hasFocus) {
                if (SystemClock.elapsedRealtime() < exitingPrimeUntilMs) return@setOnFocusChangeListener
                lastFocusedMediaLink = item.link
                // Keep row heading visible above the focused card on TV (never clip headings!)
                // Guard with v.hasFocus() inside post so rapid DPAD_DOWN never snaps back to an older row!
                if (usesHeroShowcaseTab()) {
                    if (parentHs != null) {
                        val section = parentHs.parent as? View
                        if (section != null) {
                            section.post {
                                if (!v.hasFocus()) return@post
                                if (SystemClock.elapsedRealtime() < exitingPrimeUntilMs) return@post
                                val extraBox = extraRowsContainer
                                val secTop = if (extraBox != null && section.parent === extraBox) {
                                    extraBox.top + section.top
                                } else {
                                    section.top
                                }
                                if (secTop >= 0 && (secTop < mainScroll.scrollY || secTop > mainScroll.scrollY + dp(40))) {
                                    mainScroll.smoothScrollTo(0, (secTop - dp(8)).coerceAtLeast(0))
                                }
                            }
                        }
                    } else if (v.parent is GridLayout) {
                        val g = v.parent as GridLayout
                        v.post {
                            if (!v.hasFocus()) return@post
                            if (SystemClock.elapsedRealtime() < exitingPrimeUntilMs) return@post
                            val absTop = g.top + v.top
                            if (absTop < mainScroll.scrollY + dp(12)) {
                                mainScroll.smoothScrollTo(0, (absTop - dp(54)).coerceAtLeast(0))
                            }
                        }
                        if (supportsInfiniteScroll() && browseHasMore && !browseLoadingMore && g === browseGridRef && g.columnCount > 0) {
                            val idxInGrid = g.indexOfChild(v)
                            if (idxInGrid >= g.childCount - g.columnCount * 2) {
                                loadMoreBrowseItems()
                            }
                        }
                    }
                }
                // Disable Hero auto-slide & enter clean Amazon Prime browsing mode!
                handler.removeCallbacks(heroAutoSlideRun)
                if (usesHeroShowcaseTab() && pinnedHeroHost?.visibility == View.VISIBLE && !detailDialogOpen) {
                    setHeroPrimeBrowseMode(true)
                }
                // Modern TV: left-pinned carousel (active card locks cleanly to left edge!); mobile centers card
                v.post {
                    if (parentHs != null && parentHs.width > 0) {
                        val targetX = if (isCompact()) {
                            (v.left + v.width / 2) - (parentHs.width / 2)
                        } else {
                            v.left - dp(60)
                        }
                        parentHs.smoothScrollTo(targetX.coerceAtLeast(0), 0)
                    }
                    if (isCompact()) {
                        val loc = IntArray(2)
                        v.getLocationInWindow(loc)
                        val headerBottom = headerBar.bottom
                        if (headerBottom > 0 && loc[1] < headerBottom + dp(8)) {
                            mainScroll.smoothScrollBy(0, loc[1] - headerBottom - dp(18))
                        }
                    }
                }
                // Debounced prefetch for instant More Info hydration
                prefetchRunnable?.let { handler.removeCallbacks(it) }
                val r = Runnable {
                    Lk21Client.executor.execute {
                        if (Lk21Client.getCachedDetail(item.link) == null) {
                            Lk21Client.fetchDetail(item.link)
                        }
                        if (TmdbClient.getCached(this@MainActivity, item.title, item.year, item.isSeries) == null) {
                            val m = TmdbClient.fetchMeta(this@MainActivity, item.title, item.year, item.isSeries)
                            if (m != null) {
                                if (m.backdropUrl.isNotBlank()) PosterLoader.preloadBackdrop(m.backdropUrl)
                                if (m.logoUrl.isNotBlank()) PosterLoader.preloadLogo(m.logoUrl)
                            }
                        }
                    }
                }
                prefetchRunnable = r
                handler.postDelayed(r, 320L)

                // Modern TV: pinned top billboard ALWAYS live-updates on 90ms dwell across Home/Series/Film/Anime!
                heroPreviewRunnable?.let { handler.removeCallbacks(it) }
                heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
                val canPreviewHero = (usesHeroShowcaseTab() && pinnedHeroHost?.visibility == View.VISIBLE) ||
                    (isCompact() && activeTab == Tab.HOME && mainScroll.scrollY <= dp(220))
                if (canPreviewHero && !detailDialogOpen) {
                    val pr = Runnable {
                        if (!v.hasFocus() || detailDialogOpen) return@Runnable
                        previewItemInHero(item)
                    }
                    heroPreviewRunnable = pr
                    handler.postDelayed(pr, if (isCompact()) 450L else 90L)
                }
            }
        }
    }

    private fun previewItemInHero(item: MovieItem) {
        val bg = heroBgImgRef ?: return
        val logoImg = heroTitleLogoRef
        val titleTv = heroTitleTextRef ?: return
        val synTv = heroSynTvRef
        val metaHolder = heroMetaHolderRef
        val rightPoster = heroRightPosterRef

        val prevSeq = ++heroPreviewSeq
        val applyMeta: (TmdbMeta?) -> Unit = { meta ->
            if (heroPreviewSeq == prevSeq && heroTitleTextRef === titleTv && !isFinishing && !isDestroyed) {
                heroActiveItemRef = item
                if (activePreviewKey != item.link) {
                    activePreviewKey = item.link
                    stopHeroVideo()
                }
                titleTv.text = item.title
                heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
                if (meta != null && meta.logoUrl.isNotBlank() && logoImg != null) {
                    // NEVER flash plain text while the TMDB PNG logo loads!
                    titleTv.visibility = View.GONE
                    val warmLogo = PosterLoader.hasCachedLogo(meta.logoUrl)
                    PosterLoader.loadLogo(meta.logoUrl, logoImg) { ok ->
                        if (heroPreviewSeq == prevSeq && heroTitleLogoRef === logoImg && titleTv.text == item.title) {
                            if (ok) {
                                titleTv.visibility = View.GONE
                                logoImg.visibility = View.VISIBLE
                                if (warmLogo) {
                                    logoImg.alpha = 1f
                                } else {
                                    logoImg.alpha = 0f
                                    logoImg.animate().alpha(1f).setDuration(200L).start()
                                }
                            } else {
                                logoImg.visibility = View.GONE
                                titleTv.visibility = View.VISIBLE
                                titleTv.animate().alpha(1f).setDuration(180L).start()
                            }
                        }
                    }
                } else if (meta != null) {
                    logoImg?.visibility = View.GONE
                    titleTv.visibility = View.VISIBLE
                    titleTv.animate().alpha(1f).setDuration(180L).start()
                } else {
                    // TMDB still fetching: keep title invisible briefly so logo can win without plain-text leak!
                    logoImg?.visibility = View.GONE
                    titleTv.visibility = View.GONE
                    titleTv.alpha = 0f
                    val fb = Runnable {
                        if (heroPreviewSeq == prevSeq && heroTitleTextRef === titleTv &&
                            logoImg?.visibility != View.VISIBLE && !isFinishing && !isDestroyed
                        ) {
                            titleTv.visibility = View.VISIBLE
                            titleTv.animate().alpha(1f).setDuration(180L).start()
                        }
                    }
                    heroTitleFallbackRunnable = fb
                    handler.postDelayed(fb, 1800L)
                }
                heroEyebrowRef?.text = when {
                    AnimasuClient.isAnimasuUrl(item.link) -> "ANIME"
                    item.isSeries -> "SERIES"
                    else -> "FILM"
                }
                heroRankTvRef?.text = if (item.isSeries) "Serial Pilihan" else "Film Pilihan"
                if (meta != null) {
                    if (meta.backdropUrl.isNotBlank()) {
                        rightPoster?.visibility = View.GONE
                        PosterLoader.loadBackdropCrossfade(meta.backdropUrl, heroBgPrevImgRef, bg, targetAlpha = 0.90f) {
                            if (!isCompact()) applyImageTopBias(bg)
                        }
                    } else {
                        PosterLoader.load(item.thumbnail, bg)
                    }
                    if (meta.overview.isNotBlank() && synTv != null) {
                        synTv.text = meta.overview
                        synTv.animate().alpha(1f).setDuration(200L).start()
                    } else if (synTv != null) {
                        synTv.text = ""
                        synTv.alpha = 0f
                    }
                    if (metaHolder != null) {
                        metaHolder.removeAllViews()
                        metaHolder.addView(
                            NetflixMotion.buildMetaBadgeRow(
                                context = this,
                                rating = meta.rating.ifBlank { item.rating },
                                year = item.year,
                                quality = item.quality,
                                isSeries = item.isSeries,
                                large = !isCompact(),
                                certification = meta.certification,
                                runtimeMinutes = meta.runtimeMinutes
                            )
                        )
                    }
                    // Autoplay preview trailer inside pinned billboard after dwelling ~1.1s on ANY focused card (TV)!
                    if (meta.youtubeKey.isNotBlank() &&
                        AppSettings.heroVideoBgEnabled(this) &&
                        !detailDialogOpen &&
                        (!isCompact() || mainScroll.scrollY <= dp(220))
                    ) {
                        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
                        val ytKey = meta.youtubeKey
                        val linkSnap = item.link
                    val tr = Runnable {
                            if (heroPreviewSeq != prevSeq || activePreviewKey != linkSnap || !usesHeroShowcaseTab() || detailDialogOpen) return@Runnable
                            val tvVideo = heroTextureView ?: return@Runnable
                            val previewTabSnap = activeTab
                            fun startPreviewSource(src: TrailerStreamResolver.PlaybackSource) {
                                if (heroPreviewSeq == prevSeq && activePreviewKey == linkSnap && !isFinishing && !isDestroyed &&
                                    activeTab == previewTabSnap && !detailDialogOpen && heroTextureView === tvVideo
                                ) {
                                    if (src.localPath == null && src.remoteUrl != null && src.audioUrl != null) {
                                        playHeroWithExoPlayer(ytKey, src.remoteUrl, src.audioUrl, tvVideo, bg)
                                        return
                                    }
                                    stopHeroVideo()
                                    heroTextureView = tvVideo
                                    val srcLabel = if (src.localPath != null) "local" else "stream"
                                    val playOnSt: (SurfaceTexture) -> Unit = playOnSt@{ st ->
                                        try {
                                            val surf = Surface(st)
                                            heroSurface = surf
                                            val mp = MediaPlayer()
                                            heroMediaPlayer = mp
                                            mp.setSurface(surf)
                                            mp.isLooping = true
                                            when {
                                                src.localPath != null -> mp.setDataSource(src.localPath)
                                                src.remoteUrl != null && src.headers.isNotEmpty() -> mp.setDataSource(this@MainActivity, Uri.parse(src.remoteUrl), src.headers)
                                                src.remoteUrl != null -> mp.setDataSource(this@MainActivity, Uri.parse(src.remoteUrl))
                                                else -> {
                                                    stopHeroVideo()
                                                    return@playOnSt
                                                }
                                            }
                                            mp.setOnVideoSizeChangedListener { _, vw, vh ->
                                                if (heroTextureView === tvVideo) applyCenterCropMatrix(tvVideo, vw, vh)
                                            }
                                            mp.setOnPreparedListener { p ->
                                                if (heroTextureView !== tvVideo || heroMediaPlayer !== p) return@setOnPreparedListener
                                                val vol = if (heroMuted) 0f else 1f
                                                p.setVolume(vol, vol)
                                                heroVideoPlaying = true
                                                applyCenterCropMatrix(tvVideo, p.videoWidth, p.videoHeight)
                                                // Smooth Netflix dim-photo -> fade-into-trailer transition!
                                                bg.animate().cancel()
                                                bg.animate().alpha(0f).setDuration(360L).start()
                                                tvVideo.visibility = View.VISIBLE
                                                tvVideo.animate().cancel()
                                                tvVideo.animate().alpha(1f).setDuration(420L).start()
                                                enterFullCinemaTrailerMode()
                                                if ((!isCompact() || mainScroll.scrollY <= dp(220)) && !detailDialogOpen) p.start()
                                                if (src.localPath == null && src.remoteUrl != null) {
                                                    TrailerStreamResolver.cacheInBackground(this@MainActivity, ytKey, src.remoteUrl)
                                                }
                                                Log.d("HeroTrailer", "Preview playing $ytKey ($srcLabel)")
                                            }
                                            mp.setOnErrorListener { _, what, extra ->
                                                Log.w("HeroTrailer", "Preview MediaPlayer error $what/$extra for $ytKey ($srcLabel)")
                                                if (src.localPath != null) TrailerStreamResolver.deleteLocalFile(this@MainActivity, ytKey)
                                                if (src.remoteUrl != null) TrailerStreamResolver.markStreamStalled(ytKey, src.remoteUrl)
                                                stopHeroVideo()
                                                true
                                            }
                                            mp.prepareAsync()
                                            Log.d("HeroTrailer", "Preview prepareAsync $ytKey ($srcLabel)")
                                            val wasOmdown = src.remoteUrl?.contains("omdown.site", ignoreCase = true) == true
                                            if (wasOmdown) {
                                                val wd = Runnable {
                                                    if (heroMediaPlayer === mp && !heroVideoPlaying && heroPreviewSeq == prevSeq && activePreviewKey == linkSnap && !detailDialogOpen) {
                                                        Log.w("HeroTrailer", "Preview prepare timeout (5.5s) for $ytKey — switching to fallback")
                                                        TrailerStreamResolver.markStreamStalled(ytKey, src.remoteUrl)
                                                        stopHeroVideo()
                                                        Lk21Client.executor.execute {
                                                            val fb = TrailerStreamResolver.resolveFallback(this@MainActivity, ytKey) ?: return@execute
                                                            handler.post {
                                                                if (heroPreviewSeq == prevSeq && activePreviewKey == linkSnap && !detailDialogOpen && activeTab == previewTabSnap) {
                                                                    startPreviewSource(fb)
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                                handler.postDelayed(wd, 5_500L)
                                            }
                                        } catch (t: Throwable) {
                                            Log.w("HeroTrailer", "Preview start failed for $ytKey: ${t.message}")
                                            stopHeroVideo()
                                        }
                                    }
                                    tvVideo.visibility = View.VISIBLE
                                    if (tvVideo.isAvailable && tvVideo.surfaceTexture != null) {
                                        playOnSt(tvVideo.surfaceTexture!!)
                                    } else {
                                        tvVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                                if (activePreviewKey == linkSnap && heroTextureView === tvVideo && !detailDialogOpen) {
                                                    playOnSt(st)
                                                }
                                            }
                                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean = true
                                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                        }
                                    }
                                }
                            }
                            // Keep banner photo bright & crisp while trailer resolves/buffers (no stuck dark screen!)
                            val cachedFile = TrailerStreamResolver.getCachedLocalFile(this, ytKey)
                            if (cachedFile != null) {
                                startPreviewSource(TrailerStreamResolver.PlaybackSource(localPath = cachedFile.absolutePath))
                            } else {
                                Lk21Client.executor.execute {
                                    val src = TrailerStreamResolver.resolveFastPlayback(this, ytKey)
                                    handler.post {
                                        if (src != null) {
                                            startPreviewSource(src)
                                        } else if (activePreviewKey == linkSnap && !heroVideoPlaying && !isFinishing && !isDestroyed) {
                                            Log.w("HeroTrailer", "No preview trailer available for $ytKey")
                                        }
                                    }
                                }
                            }
                        }
                        heroPreviewTrailerRunnable = tr
                        handler.postDelayed(tr, if (activeTab == Tab.HOME) 550L else 750L)
                    }
                } else {
                    PosterLoader.load(item.thumbnail, bg)
                    if (synTv != null) {
                        synTv.text = ""
                        synTv.alpha = 0f
                    }
                    if (metaHolder != null) {
                        metaHolder.removeAllViews()
                        metaHolder.addView(
                            NetflixMotion.buildMetaBadgeRow(
                                context = this,
                                rating = item.rating,
                                year = item.year,
                                quality = item.quality,
                                isSeries = item.isSeries,
                                large = !isCompact()
                            )
                        )
                    }
                }
            }
        }

        val cached = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        val changedItem = activePreviewKey != item.link
        activePreviewKey = item.link
        if (changedItem) {
            // Immediately kill previous movie's video & audio (fixes stale trailer staying on e.g. The Cat in the Hat!)
            heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
            heroTitleFallbackRunnable?.let { handler.removeCallbacks(it) }
            heroTrailerLoadingKey = ""
            stopHeroVideo()
            heroInfoColRef?.let { ic ->
                ic.animate().cancel()
                ic.alpha = 0.35f
                ic.translationX = dp(14).toFloat()
                ic.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(240L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            if (!cached?.backdropUrl.isNullOrBlank()) {
                PosterLoader.loadBackdropCrossfade(cached!!.backdropUrl, heroBgPrevImgRef, bg, targetAlpha = 0.90f) {
                    if (!isCompact()) applyImageTopBias(bg)
                }
            } else {
                PosterLoader.load(item.thumbnail, bg)
            }
        }
        applyMeta(cached)
        if (cached == null) {
            val expectedLink = item.link
            val expectedSeq = prevSeq
            TmdbClient.executor.execute {
                val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                handler.post {
                    if (heroPreviewSeq == expectedSeq && activePreviewKey == expectedLink) applyMeta(m)
                }
            }
        }
    }

    private fun buildQualityPill(label: String): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 8.5f
        typeface = UiStyle.fontBody(this@MainActivity, 700)
        setPadding(dp(5), dp(1), dp(5), dp(1))
        background = UiStyle.roundedBox(this@MainActivity, "#D9101014", "#40FFFFFF", 3, 1)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(5)
            marginEnd = dp(5)
        }
    }

    // --- BROWSE GRID (Movies, Series, Anime, Genres/Years/Country, My List, History, Search) ---

    private fun loadBrowseGrid() {
        val compact = isCompact()
        val isTvShowcase = !compact && page == 1 && (activeTab == Tab.MOVIES || activeTab == Tab.SERIES || activeTab == Tab.ANIME)
        val padH = if (compact) dp(16) else if (isTvShowcase) dp(60) else dp(44)
        contentHost.removeAllViews()
        val topSpacerPx = when {
            isTvShowcase -> dp(6)
            compact -> {
                val measured = if (::headerBar.isInitialized && headerBar.height > 0) headerBar.height else 0
                val fallback = statusBarHeightPx() + dp(if (activeTab == Tab.SEARCH) 118 else 64)
                maxOf(measured + dp(8), fallback)
            }
            activeTab == Tab.SEARCH -> dp(74)
            else -> dp(28)
        }
        val topSpacer = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, topSpacerPx) }
        browseTopSpacerRef = topSpacer
        contentHost.addView(topSpacer)

        // Dedicated Netflix Search Discovery Hub when query is empty
        if (activeTab == Tab.SEARCH && searchQuery.isBlank()) {
            renderSearchDiscoveryHub(padH, compact)
            return
        }

        // Unified "My Netflix" Hub (Continue Watching + My List + History in 1 clean screen!)
        if (activeTab == Tab.WATCHLIST) {
            val hist = WatchHistoryStore.list(this)
            val favs = FavoritesStore.list(this)
            contentHost.addView(TextView(this).apply {
                text = "My Nontonin"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                setPadding(padH, 0, padH, dp(16))
            })
            if (hist.isNotEmpty()) {
                contentHost.addView(buildContinueWatchingRow(hist))
            }
            if (favs.isNotEmpty()) {
                contentHost.addView(buildPosterRow("Daftar Saya (${favs.size})", favs) {})
            }
            if (hist.isNotEmpty()) {
                val histItems = hist.map {
                    MovieItem(it.title, it.mediaLink, it.thumbnail, null, null, null, null, it.isSeries)
                }
                contentHost.addView(buildPosterRow("Baru Saja Ditonton", histItems) { switchTab(Tab.HISTORY) })
            }
            if (hist.isEmpty() && favs.isEmpty()) {
                contentHost.addView(TextView(this).apply {
                    text = "Belum ada film di My Nontonin. Tekan + pada detail film untuk menyimpan."
                    setTextColor(Color.parseColor("#A1A1AA"))
                    textSize = 14f
                    setPadding(padH, dp(40), padH, dp(40))
                })
            }
            return
        }

        val headWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, 0, padH, dp(12))
        }
        val titleStr = when (activeTab) {
            Tab.MOVIES -> "Film"
            Tab.SERIES -> "Series"
            Tab.ANIME -> "Anime"
            Tab.GENRES -> {
                val typeLbl = when (filterContentType) {
                    "series" -> "Series"
                    "anime" -> "Anime"
                    else -> "Film"
                }
                activeFilter?.let {
                    val prefix = when (it.kind) { "years" -> "Tahun"; "region" -> "Negara"; else -> "Genre" }
                    "$typeLbl · $prefix: ${it.name}"
                } ?: "Filter $typeLbl"
            }
            Tab.WATCHLIST -> "My Nontonin"
            Tab.HISTORY -> "Riwayat"
            Tab.SEARCH -> if (searchQuery.isNotBlank()) "Hasil \"$searchQuery\"" else "Search"
            Tab.HOME -> ""
        }
        if (!isTvShowcase) {
            headWrap.addView(TextView(this).apply {
                text = titleStr
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                setPadding(0, 0, 0, dp(10))
            })
        }

        // Sub-mode pills + quick Filter shortcut on Movies/Series/Anime tabs
        if (activeTab == Tab.MOVIES || activeTab == Tab.SERIES || activeTab == Tab.ANIME) {
            val modes = when (activeTab) {
                Tab.ANIME -> listOf("popular", "latest", "ongoing")
                Tab.MOVIES -> listOf("popular", "latest", "indonesia")
                else -> listOf("popular", "latest")
            }
            val mRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            if (isTvShowcase) {
                val secLbl = when (activeTab) {
                    Tab.SERIES -> "Series ${if (subMode == "latest") "Terbaru" else "Populer"}"
                    Tab.ANIME -> "Anime ${if (subMode == "ongoing") "Ongoing" else if (subMode == "latest") "Terbaru" else "Populer"}"
                    else -> "Film ${when (subMode) { "latest" -> "Terbaru"; "indonesia" -> "Indonesia"; else -> "Populer" }}"
                }
                mRow.addView(TextView(this).apply {
                    text = secLbl
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = UiStyle.fontBody(this@MainActivity, 700)
                    setPadding(0, 0, dp(20), 0)
                })
            }
            for (m in modes) {
                val active = subMode == m
                val lbl = when (m) {
                    "latest" -> "Terbaru"
                    "ongoing" -> "Ongoing"
                    "indonesia" -> "Indonesia"
                    else -> "Populer"
                }
                val pill = buildChipPill(lbl, active) {
                    subMode = m
                    page = 1
                    loadBrowseGrid()
                }
                if (isTvShowcase) {
                    pill.setOnKeyListener { _, keyCode, event ->
                        if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && pinnedHeroHost?.visibility == View.VISIBLE) {
                            exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 500L
                            mainScroll.smoothScrollTo(0, 0)
                            setHeroPrimeBrowseMode(false)
                            heroCtaRowRef?.getChildAt(0)?.let { play ->
                                play.requestFocus()
                                play.post { play.requestFocus() }
                            }
                            true
                        } else false
                    }
                }
                mRow.addView(pill)
            }
            val filterPill = buildChipPill("Filter Genre ▾", false, activeBg = "#E50914", activeInk = "#FFFFFF") {
                filterContentType = when (activeTab) {
                    Tab.SERIES -> "series"
                    Tab.ANIME -> "anime"
                    else -> "movies"
                }
                filterKind = "genres"
                val list = filterListFor("genres")
                activeFilter = list.firstOrNull()?.let { FilterChip("genres", it.name, it.url) }
                switchTab(Tab.GENRES)
            }
            if (isTvShowcase) {
                filterPill.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && pinnedHeroHost?.visibility == View.VISIBLE) {
                        exitingPrimeUntilMs = SystemClock.elapsedRealtime() + 500L
                        mainScroll.smoothScrollTo(0, 0)
                        setHeroPrimeBrowseMode(false)
                        heroCtaRowRef?.getChildAt(0)?.let { play ->
                            play.requestFocus()
                            play.post { play.requestFocus() }
                        }
                        true
                    } else false
                }
            }
            mRow.addView(filterPill)
            headWrap.addView(mRow)
            if (activeTab == Tab.MOVIES && subMode == "indonesia") {
                val idSortRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    }
                }
                for ((sk, sl) in listOf("latest" to "Terbaru", "popular" to "Terpopuler", "rating" to "Top Rating")) {
                    idSortRow.addView(buildChipPill(sl, idMoviesSort == sk) {
                        if (idMoviesSort != sk) {
                            idMoviesSort = sk
                            page = 1
                            loadBrowseGrid()
                        }
                    })
                }
                headWrap.addView(idSortRow)
            }
        } else if (activeTab == Tab.GENRES) {
            // Single sleek TV row: Content Type (Film / Series / Anime) + Category (Genre / Tahun / Negara)
            val topFilterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            for ((tKey, tLbl) in listOf("movies" to "Film", "series" to "Series", "anime" to "Anime")) {
                topFilterRow.addView(buildChipPill(tLbl, filterContentType == tKey, activeBg = "#FFFFFF", activeInk = "#000000") {
                    if (filterContentType != tKey) {
                        filterContentType = tKey
                        if (tKey == "anime") filterKind = "genres"
                        page = 1
                        val list = filterListFor(filterKind)
                        activeFilter = list.firstOrNull()?.let { FilterChip(filterKind, it.name, it.url) }
                        loadBrowseGrid()
                    }
                })
            }
            if (filterContentType != "anime") {
                topFilterRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(14), 1) })
                for ((k, lbl) in listOf("genres" to "Genre", "years" to "Tahun", "region" to "Negara")) {
                    topFilterRow.addView(buildChipPill(lbl, filterKind == k, activeBg = "#E50914", activeInk = "#FFFFFF") {
                        filterKind = k
                        page = 1
                        val list = filterListFor(k)
                        activeFilter = list.firstOrNull()?.let { FilterChip(k, it.name, it.url) }
                        loadBrowseGrid()
                    })
                }
            }
            headWrap.addView(topFilterRow)
        }
        contentHost.addView(headWrap)

        val progress = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(60), 0, dp(60))
        }
        progress.addView(ProgressBar(this).apply {
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E50914"))
        })
        contentHost.addView(progress)

        val tabSnap = activeTab
        val subSnap = subMode
        val pageSnap = page
        val qSnap = searchQuery
        val kindSnap = filterKind
        val typeSnap = filterContentType
        val filterSnap = activeFilter
        val infToken = ++browseInfiniteToken
        browseLoadingMore = false
        browseHasMore = false
        browseGridRef = null
        browseFooterRef = null
        browseSeenLinks.clear()
        browseNextPage = pageSnap + 1

        Lk21Client.executor.execute {
            if (tabSnap == Tab.GENRES) {
                val latch = CountDownLatch(4)
                if (cachedGenres.isEmpty()) Lk21Client.executor.execute { try { cachedGenres = Lk21Client.fetchGenres() } finally { latch.countDown() } } else latch.countDown()
                if (cachedYears.isEmpty()) Lk21Client.executor.execute { try { cachedYears = Lk21Client.fetchYears() } finally { latch.countDown() } } else latch.countDown()
                if (cachedCountries.isEmpty()) Lk21Client.executor.execute { try { cachedCountries = Lk21Client.fetchCountries() } finally { latch.countDown() } } else latch.countDown()
                if (cachedAnimeGenres.isEmpty()) Lk21Client.executor.execute { try { cachedAnimeGenres = AnimasuClient.fetchGenres() } finally { latch.countDown() } } else latch.countDown()
                latch.await(10, TimeUnit.SECONDS)
            }
            Lk21Client.clearBlockedFlag()
            val effFilter = if (tabSnap == Tab.GENRES && (filterSnap == null || filterSnap.kind != kindSnap)) {
                val list = filterListFor(kindSnap)
                list.firstOrNull()?.let { FilterChip(kindSnap, it.name, it.url) }
            } else filterSnap

            val items: List<MovieItem> = when (tabSnap) {
                Tab.MOVIES -> when (subSnap) {
                    "indonesia" -> IdMoviesClient.fetchIndonesia(pageSnap, idMoviesSort)
                    "popular", "latest" -> {
                        val sortKey = if (subSnap == "popular") "popular" else "latest"
                        val global = if (subSnap == "popular") Lk21Client.fetchPopular(pageSnap) else Lk21Client.fetchLatest(pageSnap)
                        val indo = try { IdMoviesClient.fetchIndonesia(pageSnap, sortKey) } catch (_: Throwable) { emptyList() }
                        if (indo.isEmpty()) global else if (global.isEmpty()) indo else {
                            // Balanced 50:50 interleave (1 Indonesia, 1 Global, ...)
                            val out = ArrayList<MovieItem>(global.size + indo.size)
                            val maxLen = maxOf(global.size, indo.size)
                            for (i in 0 until maxLen) {
                                indo.getOrNull(i)?.let { out.add(it) }
                                global.getOrNull(i)?.let { out.add(it) }
                            }
                            out.distinctBy { it.link }
                        }
                    }
                    else -> Lk21Client.fetchLatest(pageSnap)
                }
                Tab.SERIES -> {
                    val sortKey = if (subSnap == "popular") "popular" else "latest"
                    val global = if (subSnap == "popular") Lk21Client.fetchSeriesPopular(pageSnap) else Lk21Client.fetchSeriesLatest(pageSnap)
                    val indo = try { IdMoviesClient.fetchIndonesiaSeries(pageSnap, sortKey) } catch (_: Throwable) { emptyList() }
                    if (indo.isEmpty()) global else if (global.isEmpty()) indo else {
                        // Balanced 50:50 interleave (1 Indonesia, 1 Global, ...)
                        val out = ArrayList<MovieItem>(global.size + indo.size)
                        val maxLen = maxOf(global.size, indo.size)
                        for (i in 0 until maxLen) {
                            indo.getOrNull(i)?.let { out.add(it) }
                            global.getOrNull(i)?.let { out.add(it) }
                        }
                        out.distinctBy { it.link }
                    }
                }
                Tab.ANIME -> when (subSnap) {
                    "ongoing" -> AnimasuClient.fetchOngoing(pageSnap)
                    "latest" -> AnimasuClient.fetchLatest(pageSnap)
                    else -> AnimasuClient.fetchPopular(pageSnap)
                }
                Tab.GENRES -> when (typeSnap) {
                    "anime" -> AnimasuClient.fetchByGenre(effFilter?.url ?: "aksi", pageSnap)
                    else -> effFilter?.let { Lk21Client.fetchByPath(it.url, pageSnap, seriesMode = typeSnap == "series") }.orEmpty()
                }
                Tab.WATCHLIST -> FavoritesStore.list(this)
                Tab.HISTORY -> WatchHistoryStore.list(this).map {
                    MovieItem(it.title, it.mediaLink, it.thumbnail, null, null, null, null, it.isSeries)
                }
                Tab.SEARCH -> if (qSnap.isNotBlank()) Lk21Client.searchAll(qSnap, pageSnap) else emptyList()
                Tab.HOME -> emptyList()
            }
            val blocked = Lk21Client.consumeBlockedUrl().orEmpty()

            handler.post {
                if (isFinishing || isDestroyed || activeTab != tabSnap || browseInfiniteToken != infToken) return@post
                activeFilter = effFilter
                contentHost.removeView(progress)

                if (tabSnap == Tab.GENRES) {
                    val fList = filterListFor(filterKind)
                    if (fList.isNotEmpty()) {
                        val fhs = HorizontalScrollView(this).apply {
                            isHorizontalScrollBarEnabled = false
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                                bottomMargin = dp(12)
                            }
                        }
                        val fRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            setPadding(padH, dp(2), padH, dp(4))
                        }
                        for (g in fList) {
                            fRow.addView(buildChipPill(g.name, activeFilter?.url == g.url) {
                                activeFilter = FilterChip(filterKind, g.name, g.url)
                                page = 1
                                loadBrowseGrid()
                            })
                        }
                        fhs.addView(fRow)
                        contentHost.addView(fhs)
                    }
                }

                if (items.isEmpty()) {
                    renderEmptyGrid(blocked)
                    return@post
                }

                val cols = if (compact) 3 else 6
                val gap = dp(if (compact) 10 else 12)
                val availW = resources.displayMetrics.widthPixels - (padH * 2) - (gap * (cols - 1))
                val cw = (availW / cols).coerceAtLeast(dp(84))
                val ch = (cw * 1.5f).toInt()

                // Full-bleed TV Cinema Hero Showcase on Series / Film / Anime tabs (same engine as Home!)
                if (isTvShowcase && items.isNotEmpty()) {
                    val pool = items.take(6)
                    tabHeroPool = pool
                    heroIdx = 0
                    activePreviewKey = ""
                    heroPrimeMode = false
                    val pinned = pinnedHeroHost
                    if (pinned != null) {
                        pinned.removeAllViews()
                        pinned.addView(buildHeroSection(pool, autoFocusPlay = false))
                        heroContainer = pinned
                        syncTvLayoutForTab(tabSnap)
                        playTabRevealAnimation(pinned, browseTabDir, isHero = true)
                    }
                } else if (!compact && (tabSnap == Tab.MOVIES || tabSnap == Tab.SERIES || tabSnap == Tab.ANIME)) {
                    tabHeroPool = emptyList()
                    pinnedHeroHost?.removeAllViews()
                    pinnedHeroHost?.visibility = View.GONE
                    syncTvLayoutForTab(tabSnap)
                }

                val displayItems = if (tabSnap == Tab.SEARCH) {
                    lastSearchResults = items
                    val allCount = items.size
                    val animeCount = items.count { AnimasuClient.isAnimasuUrl(it.link) }
                    val seriesCount = items.count { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
                    val movieCount = items.count { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
                    val catRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(padH, dp(2), padH, dp(10))
                    }
                    val catDefs = mutableListOf("all" to "Semua ($allCount)")
                    if (movieCount > 0) catDefs.add("movie" to "Film ($movieCount)")
                    if (seriesCount > 0) catDefs.add("series" to "Series ($seriesCount)")
                    if (animeCount > 0) catDefs.add("anime" to "Anime ($animeCount)")
                    val filtered = when (searchCategoryFilter) {
                        "movie" -> items.filter { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
                        "series" -> items.filter { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
                        "anime" -> items.filter { AnimasuClient.isAnimasuUrl(it.link) }
                        else -> items
                    }
                    for ((key, lbl) in catDefs) {
                        catRow.addView(buildChipPill(lbl, searchCategoryFilter == key) {
                            searchCategoryFilter = key
                            renderSearchFilteredGrid(lastSearchResults, padH, compact)
                        })
                    }
                    val catScroll = HorizontalScrollView(this).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(catRow)
                    }
                    contentHost.addView(catScroll)
                    filtered
                } else {
                    items
                }

                val grid = GridLayout(this).apply {
                    columnCount = cols
                    setPadding(padH, dp(6), padH, dp(16))
                    clipChildren = false
                }
                browseGridRef = grid
                browseCw = cw
                browseCh = ch
                browseGap = gap
                displayItems.forEach { item ->
                    browseSeenLinks.add(item.link)
                    val card = buildPosterCard(item, cw, ch, badgeText = if (compact) item.quality else null, watchRecord = null)
                    if (isTvShowcase || (supportsInfiniteScroll(tabSnap) && !compact)) {
                        attachCardFocusHelpers(card, item, null)
                    }
                    val lp = GridLayout.LayoutParams().apply {
                        width = cw
                        height = ch
                        setMargins(0, 0, gap, gap)
                    }
                    card.layoutParams = lp
                    grid.addView(card)
                }
                contentHost.addView(grid)
                if (browseInfiniteToken == infToken) {
                    playTabRevealAnimation(grid, browseTabDir, isHero = false)
                }
                NetflixMotion.animateStaggeredGrid(grid)

                if (supportsInfiniteScroll(tabSnap)) {
                    browseHasMore = items.size >= 10
                    val footer = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        visibility = View.GONE
                        setPadding(0, dp(14), 0, dp(28))
                        addView(ProgressBar(this@MainActivity).apply {
                            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E50914"))
                            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(10) }
                        })
                        addView(TextView(this@MainActivity).apply {
                            text = "Memuat lebih banyak..."
                            setTextColor(Color.parseColor("#A1A1AA"))
                            textSize = 13f
                            typeface = UiStyle.fontBody(this@MainActivity, 600)
                        })
                    }
                    browseFooterRef = footer
                    contentHost.addView(footer)
                } else if (tabSnap != Tab.WATCHLIST && tabSnap != Tab.HISTORY) {
                    val pag = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        setPadding(0, dp(12), 0, dp(20))
                    }
                    val prev = buildActionBtn("Prev", 0, "#26262C", "#FFFFFF", "#FFFFFF") {
                        if (page > 1) {
                            page -= 1
                            loadBrowseGrid()
                        }
                    }
                    prev.isEnabled = page > 1
                    prev.alpha = if (prev.isEnabled) 1f else 0.4f
                    pag.addView(prev)
                    pag.addView(TextView(this).apply {
                        text = "Page $page"
                        setTextColor(Color.WHITE)
                        textSize = 13.5f
                        typeface = UiStyle.fontBody(this@MainActivity, 700)
                        setPadding(dp(18), 0, dp(18), 0)
                    })
                    val nextBtn = buildActionBtn("Next", 0, "#26262C", "#FFFFFF", "#FFFFFF") {
                        if (items.size >= 12) {
                            page += 1
                            loadBrowseGrid()
                        }
                    }
                    nextBtn.isEnabled = items.size >= 12
                    nextBtn.alpha = if (nextBtn.isEnabled) 1f else 0.4f
                    pag.addView(nextBtn)
                    contentHost.addView(pag)
                }
            }
        }
    }

    private fun loadMoreBrowseItems() {
        val grid = browseGridRef ?: return
        val tabSnap = activeTab
        if (browseLoadingMore || !browseHasMore || !supportsInfiniteScroll(tabSnap)) return
        val subSnap = subMode
        val pageSnap = browseNextPage
        val typeSnap = filterContentType
        val filterSnap = activeFilter
        val tokenSnap = browseInfiniteToken
        val compact = isCompact()
        val isTvShowcase = !compact && (tabSnap == Tab.MOVIES || tabSnap == Tab.SERIES || tabSnap == Tab.ANIME)
        browseLoadingMore = true
        browseFooterRef?.visibility = View.VISIBLE

        Lk21Client.executor.execute {
            val raw: List<MovieItem> = try {
                when (tabSnap) {
                    Tab.MOVIES -> when (subSnap) {
                    "indonesia" -> IdMoviesClient.fetchIndonesia(pageSnap, idMoviesSort)
                    "popular" -> Lk21Client.fetchPopular(pageSnap)
                    else -> Lk21Client.fetchLatest(pageSnap)
                }
                    Tab.SERIES -> if (subSnap == "popular") Lk21Client.fetchSeriesPopular(pageSnap) else Lk21Client.fetchSeriesLatest(pageSnap)
                    Tab.ANIME -> when (subSnap) {
                        "ongoing" -> AnimasuClient.fetchOngoing(pageSnap)
                        "latest" -> AnimasuClient.fetchLatest(pageSnap)
                        else -> AnimasuClient.fetchPopular(pageSnap)
                    }
                    Tab.GENRES -> when (typeSnap) {
                        "anime" -> AnimasuClient.fetchByGenre(filterSnap?.url ?: "aksi", pageSnap)
                        else -> filterSnap?.let { Lk21Client.fetchByPath(it.url, pageSnap, seriesMode = typeSnap == "series") }.orEmpty()
                    }
                    else -> emptyList()
                }
            } catch (_: Throwable) {
                emptyList()
            }
            handler.post {
                if (isFinishing || isDestroyed || browseInfiniteToken != tokenSnap || activeTab != tabSnap || browseGridRef !== grid) return@post
                browseLoadingMore = false
                browseFooterRef?.visibility = View.GONE
                val newItems = raw.filter { browseSeenLinks.add(it.link) }
                if (newItems.isEmpty() || raw.size < 8) {
                    browseHasMore = false
                }
                if (newItems.isNotEmpty()) {
                    browseNextPage = pageSnap + 1
                    val interp = android.view.animation.DecelerateInterpolator()
                    newItems.forEachIndexed { idx, item ->
                        val card = buildPosterCard(item, browseCw, browseCh, badgeText = if (compact) item.quality else null, watchRecord = null)
                        if (isTvShowcase || !compact) {
                            attachCardFocusHelpers(card, item, null)
                        }
                        card.layoutParams = GridLayout.LayoutParams().apply {
                            width = browseCw
                            height = browseCh
                            setMargins(0, 0, browseGap, browseGap)
                        }
                        card.alpha = 0f
                        card.translationY = dp(18).toFloat()
                        grid.addView(card)
                        card.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setStartDelay((idx * 22L).coerceAtMost(240L))
                            .setDuration(260L)
                            .setInterpolator(interp)
                            .start()
                    }
                }
            }
        }
    }

    private fun renderSearchFilteredGrid(source: List<MovieItem>, padH: Int, compact: Boolean) {
        if (activeTab != Tab.SEARCH) return
        val qSnap = searchQuery
        contentHost.removeAllViews()
        val topSpacerDp = if (compact) 196 else 74
        contentHost.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(topSpacerDp)) })
        contentHost.addView(TextView(this).apply {
            text = "Hasil \"$qSnap\""
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(padH, 0, padH, dp(10))
        })
        val allCount = source.size
        val animeCount = source.count { AnimasuClient.isAnimasuUrl(it.link) }
        val seriesCount = source.count { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
        val movieCount = source.count { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(padH, dp(2), padH, dp(10))
        }
        val catDefs = mutableListOf("all" to "Semua ($allCount)")
        if (movieCount > 0) catDefs.add("movie" to "Film ($movieCount)")
        if (seriesCount > 0) catDefs.add("series" to "Series ($seriesCount)")
        if (animeCount > 0) catDefs.add("anime" to "Anime ($animeCount)")
        for ((key, lbl) in catDefs) {
            catRow.addView(buildChipPill(lbl, searchCategoryFilter == key) {
                searchCategoryFilter = key
                renderSearchFilteredGrid(source, padH, compact)
            })
        }
        contentHost.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(catRow)
        })
        val filtered = when (searchCategoryFilter) {
            "movie" -> source.filter { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
            "series" -> source.filter { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
            "anime" -> source.filter { AnimasuClient.isAnimasuUrl(it.link) }
            else -> source
        }
        val cols = if (compact) 3 else 6
        val gap = dp(10)
        val availW = resources.displayMetrics.widthPixels - (padH * 2) - (gap * (cols - 1))
        val cw = (availW / cols).coerceAtLeast(dp(84))
        val ch = (cw * 1.5f).toInt()
        val grid = GridLayout(this).apply {
            columnCount = cols
            setPadding(padH, dp(6), padH, dp(16))
            clipChildren = false
        }
        filtered.forEach { item ->
            val card = buildPosterCard(item, cw, ch, badgeText = item.quality, watchRecord = null)
            card.layoutParams = GridLayout.LayoutParams().apply {
                width = cw
                height = ch
                setMargins(0, 0, gap, gap)
            }
            grid.addView(card)
        }
        contentHost.addView(grid)
        NetflixMotion.animateStaggeredGrid(grid)
    }

    private fun renderSearchDiscoveryHub(padH: Int, compact: Boolean) {
        // 1. Recent Search History chips
        val history = SearchHistoryStore.list(this)
        if (history.isNotEmpty()) {
            contentHost.addView(TextView(this).apply {
                text = "Pencarian Terakhir"
                setTextColor(Color.WHITE)
                textSize = 15f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                setPadding(padH, 0, padH, dp(8))
            })
            val hScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(18)
                }
            }
            val hRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(padH, dp(2), padH, dp(2))
            }
            for (q in history.take(10)) {
                hRow.addView(buildChipPill(q, false) {
                    suppressSearchWatcher = true
                    searchInput.setText(q)
                    suppressSearchWatcher = false
                    searchQuery = q
                    searchCategoryFilter = "all"
                    page = 1
                    hideKeyboard()
                    loadBrowseGrid()
                })
            }
            hRow.addView(buildChipPill("Hapus", false, activeBg = "#E50914", activeInk = "#FFFFFF") {
                SearchHistoryStore.clear(this)
                loadBrowseGrid()
            })
            hScroll.addView(hRow)
            contentHost.addView(hScroll)
        }

        // 2. Netflix-style Gradient Category Tiles
        data class CatTile(val label: String, val sub: String, val c1: String, val c2: String, val onTap: () -> Unit)
        val tiles = listOf(
            CatTile("Action", "Laga & Petualangan", "#B91C1C", "#450A0A") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Action", "/genre/action"); switchTab(Tab.GENRES)
            },
            CatTile("Anime Sub Indo", "Serial & Movie Jepang", "#7C2D12", "#271005") {
                switchTab(Tab.ANIME)
            },
            CatTile("Drama Korea", "Drakor & K-Series", "#1D4ED8", "#0F172A") {
                filterContentType = "series"; filterKind = "region"
                activeFilter = FilterChip("region", "South Korea", "/country/south-korea"); switchTab(Tab.GENRES)
            },
            CatTile("Horror & Thriller", "Misteri & Menegangkan", "#3F3F46", "#09090B") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Horror", "/genre/horror"); switchTab(Tab.GENRES)
            },
            CatTile("Komedi", "Santai & Menghibur", "#A16207", "#2A1803") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Comedy", "/genre/comedy"); switchTab(Tab.GENRES)
            },
            CatTile("Sci-Fi & Fantasi", "Futuristik & Dunia Baru", "#0E7490", "#082F49") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Sci-Fi", "/genre/sci-fi"); switchTab(Tab.GENRES)
            },
            CatTile("Film Jepang", "J-Movie Pilihan", "#9D174D", "#2E071B") {
                filterContentType = "movies"; filterKind = "region"
                activeFilter = FilterChip("region", "Japan", "/country/japan"); switchTab(Tab.GENRES)
            },
            CatTile("Crime & Misteri", "Detektif & Kriminal", "#4338CA", "#1E1B4B") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Crime", "/genre/crime"); switchTab(Tab.GENRES)
            },
            CatTile("Animasi", "Keluarga & Kartun", "#047857", "#022C22") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Animation", "/genre/animation"); switchTab(Tab.GENRES)
            },
            CatTile("Romansa", "Kisah Cinta & Drama", "#BE123C", "#3B0719") {
                filterContentType = "movies"; filterKind = "genres"
                activeFilter = FilterChip("genres", "Romance", "/genre/romance"); switchTab(Tab.GENRES)
            },
            CatTile("Tahun 2026", "Rilis Terbaru", "#4C1D95", "#1E0B3D") {
                filterContentType = "movies"; filterKind = "years"
                activeFilter = FilterChip("years", "2026", "/year/2026"); switchTab(Tab.GENRES)
            },
            CatTile("Semua Filter", "Genre · Tahun · Negara", "#27272A", "#111114") {
                switchTab(Tab.GENRES)
            }
        )

        contentHost.addView(TextView(this).apply {
            text = "Telusuri Kategori"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(padH, 0, padH, dp(10))
        })

        val tCols = if (compact) 2 else 4
        val tGap = dp(10)
        val tAvailW = resources.displayMetrics.widthPixels - (padH * 2) - (tGap * (tCols - 1))
        val tw = (tAvailW / tCols).coerceAtLeast(dp(110))
        val th = dp(if (compact) 74 else 88)
        val tileGrid = GridLayout(this).apply {
            columnCount = tCols
            setPadding(padH, 0, padH, dp(22))
            clipChildren = false
        }
        for (t in tiles) {
            val card = FrameLayout(this).apply {
                layoutParams = GridLayout.LayoutParams().apply {
                    width = tw
                    height = th
                    setMargins(0, 0, tGap, tGap)
                }
                val col = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                col.addView(TextView(this@MainActivity).apply {
                    text = t.label
                    setTextColor(Color.WHITE)
                    textSize = if (compact) 14f else 15.5f
                    typeface = UiStyle.fontBody(this@MainActivity, 700)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(this@MainActivity).apply {
                    text = t.sub
                    setTextColor(Color.parseColor("#D4D4D8"))
                    textSize = 11f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                addView(col)
                setOnClickListener { NetflixMotion.bounceClick(this, t.onTap) }
            }
            val normalBg = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor(t.c1), Color.parseColor(t.c2))
            ).apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#2AFFFFFF"))
            }
            val focusBg = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor(t.c1), Color.parseColor(t.c2))
            ).apply {
                cornerRadius = dp(10).toFloat()
                setStroke(dp(3), Color.WHITE)
            }
            NetflixMotion.attachTvFocus(card, normalBg, focusBg, scale = 1.055f, elevationDp = 12)
            tileGrid.addView(card)
        }
        contentHost.addView(tileGrid)
        NetflixMotion.animateStaggeredGrid(tileGrid, maxItems = 12, stepMs = 26L)

        // 3. Popular titles preview inside Search (like Netflix "Top Searches")
        val popPool = homeBundle?.let { (it.popular + it.anime.take(6)).distinctBy { m -> m.link }.take(12) }.orEmpty()
        if (popPool.isNotEmpty()) {
            contentHost.addView(buildPosterRow("Paling Banyak Dicari", popPool) {
                filterContentType = "movies"; switchTab(Tab.MOVIES)
            })
        }
    }

    private fun renderEmptyGrid(blockedUrl: String) {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(60), dp(28), dp(60))
        }
        wrap.addView(TextView(this).apply {
            text = if (blockedUrl.isNotBlank()) "Verifikasi Cloudflare Diperlukan" else "Tidak ada judul ditemukan"
            setTextColor(Color.WHITE)
            textSize = 18f
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            setPadding(0, 0, 0, dp(8))
        })
        wrap.addView(TextView(this).apply {
            text = if (blockedUrl.isNotBlank()) {
                "Verifikasi diperlukan di $blockedUrl."
            } else {
                "Tidak ada hasil. Cek koneksi atau Settings."
            }
            setTextColor(Color.parseColor("#A1A1AA"))
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        if (blockedUrl.isNotBlank()) {
            row.addView(buildActionBtn("Verifikasi Cloudflare", 0, "#E50914", "#FFFFFF", "#FFFFFF") {
                openVerify(blockedUrl)
            })
            row.addView(spaceW(dp(10)))
        }
        row.addView(buildActionBtn("Coba Lagi", 0, "#FFFFFF", "#000000", "#E50914") {
            loadBrowseGrid()
        })
        row.addView(spaceW(dp(10)))
        row.addView(buildActionBtn("Settings", 0, "#2A2A32", "#FFFFFF", "#FFFFFF") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        wrap.addView(row)
        contentHost.addView(wrap)
    }

    private fun filterListFor(kind: String): List<GenreItem> =
        if (filterContentType == "anime") {
            if (cachedAnimeGenres.isNotEmpty()) cachedAnimeGenres else AnimasuClient.FALLBACK_ANIME_GENRES
        } else when (kind) {
            "years" -> if (cachedYears.isNotEmpty()) cachedYears else Lk21Client.FALLBACK_YEARS
            "region" -> if (cachedCountries.isNotEmpty()) cachedCountries else Lk21Client.FALLBACK_COUNTRIES
            else -> if (cachedGenres.isNotEmpty()) cachedGenres else Lk21Client.FALLBACK_GENRES
        }

    private fun buildChipPill(
        label: String,
        active: Boolean,
        activeBg: String = "#FFFFFF",
        activeInk: String = "#000000",
        onClick: () -> Unit
    ): TextView {
        val chip = TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(if (active) activeInk else "#E5E5E5"))
            textSize = 12f
            typeface = UiStyle.fontBody(this@MainActivity, if (active) 700 else 500)
            setPadding(dp(13), dp(6), dp(13), dp(6))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
        }
        NetflixMotion.attachTvFocus(
            chip,
            UiStyle.roundedBox(this, if (active) activeBg else "#24242A", "#00000000", 99, 0),
            UiStyle.roundedBox(this, if (active) activeBg else "#34343C", "#E50914", 99, 2),
            scale = 1.07f
        )
        return chip
    }

    private fun buildActionBtn(
        label: String,
        iconRes: Int,
        bgHex: String,
        inkHex: String,
        focusStrokeHex: String,
        large: Boolean = false,
        onClick: () -> Unit
    ): LinearLayout {
        val btnH = dp(if (large) 44 else 38)
        val hPad = dp(if (large) 22 else 18)
        val btn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = btnH
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, btnH)
            setPadding(hPad, 0, hPad, 0)
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
        }
        if (iconRes != 0) {
            btn.addView(ImageView(this).apply {
                setImageResource(iconRes)
                setColorFilter(Color.parseColor(inkHex))
                val sz = dp(if (large) 19 else 16)
                layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(8) }
            })
        }
        btn.addView(TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(inkHex))
            textSize = if (large) 15f else 13f
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        NetflixMotion.attachTvFocus(
            btn,
            UiStyle.roundedBox(this, bgHex, "#00000000", 5, 0),
            UiStyle.roundedBox(this, bgHex, focusStrokeHex, 5, 3),
            scale = 1.06f
        )
        return btn
    }

    private fun buildMiniArrow(iconRes: Int, onClick: () -> Unit): FrameLayout {
        return FrameLayout(this).apply {
            val sz = dp(30)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
            })
            setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(this@MainActivity, "#28FFFFFF", "#00000000", 99, 0),
                UiStyle.roundedBox(this@MainActivity, "#E50914", "#FFFFFF", 99, 2),
                scale = 1.1f
            )
        }
    }

    private fun directPlay(item: MovieItem, triggerView: View?) {
        // Pause playback immediately without hiding heroTextureView so there is ZERO blink before the black scrim fades in!
        handler.removeCallbacks(heroAutoSlideRun)
        heroMobileTrailerRunnable?.let { handler.removeCallbacks(it) }
        heroMobileTrailerRunnable = null
        heroMobileTrailerSeq++
        heroPreviewTrailerRunnable?.let { handler.removeCallbacks(it) }
        pauseHeroVideoPlayback()
        stopInlineSpotlightVideo()
        NetflixMotion.clearActiveFocusVisual()

        var detailReady: MovieDetail? = Lk21Client.getCachedDetail(item.link)
        var fetchDone = detailReady != null
        var darkDone = false
        var launched = false

        fun tryLaunch() {
            if (launched || !darkDone || !fetchDone) return
            launched = true
            val d = detailReady
            if (d == null) {
                NetflixMotion.resetZoomState(rootFrame, launchScrim)
                launchScrim = null
                openDetail(item)
                return
            }
            val rec = WatchHistoryStore.get(this, item.link)
            val seasonKey = if (!rec?.season.isNullOrBlank() && d.seasons.containsKey(rec!!.season)) {
                rec.season
            } else {
                d.seasons.keys.firstOrNull().orEmpty()
            }
            val eps = if (seasonKey.isNotBlank()) d.seasons[seasonKey].orEmpty() else emptyList()
            val epIdx = if (d.isSeries && rec != null) {
                eps.indexOfFirst {
                    (rec.episodeUrl.isNotBlank() && it.url == rec.episodeUrl) ||
                        (rec.episodeNo > 0 && it.episodeNo == rec.episodeNo)
                }.coerceAtLeast(0)
            } else 0
            val ep = eps.getOrNull(epIdx)

            Lk21Client.executor.execute {
                val players = mutableListOf<PlayerServer>()
                if (d.isSeries && ep != null && ep.url.isNotBlank()) {
                    players.addAll(Lk21Client.fetchEpisodePlayers(ep.url))
                }
                if (players.isEmpty()) players.addAll(d.players)
                handler.post {
                    if (isFinishing || isDestroyed) return@post
                    if (players.isEmpty()) {
                        NetflixMotion.resetZoomState(rootFrame, launchScrim)
                        launchScrim = null
                        openDetail(item)
                        return@post
                    }
                    // Release hero decoder cleanly while screen is already solid black!
                    stopHeroVideo()
                    val srvIdx = (rec?.serverIndex ?: 0).coerceIn(0, players.lastIndex)
                    val sameEp = rec != null && (
                        !d.isSeries ||
                            (ep != null && ep.url.isNotBlank() && rec.episodeUrl == ep.url) ||
                            (ep != null && ep.episodeNo > 0 && rec.episodeNo == ep.episodeNo)
                        )
                    val resumeMs = if (sameEp) rec!!.positionMs else 0L
                    val intent = Intent(this, PlayerActivity::class.java).apply {
                        putExtra("title", ep?.title?.takeIf { it.isNotBlank() } ?: d.title.ifBlank { item.title })
                        putExtra("mediaLink", item.link)
                        putExtra("mediaTitle", d.title.ifBlank { item.title })
                        putExtra("thumbnail", d.poster ?: item.thumbnail.orEmpty())
                        putExtra("isSeries", d.isSeries)
                        putExtra("seasonKey", seasonKey)
                        putExtra("episodeNo", ep?.episodeNo ?: 0)
                        putExtra("episodeTitle", ep?.title.orEmpty())
                        putExtra("episodeUrl", ep?.url.orEmpty())
                        putExtra("resumePositionMs", resumeMs)
                        putStringArrayListExtra("episodeUrls", ArrayList(eps.map { it.url }))
                        putStringArrayListExtra("episodeTitles", ArrayList(eps.map { it.title }))
                        putIntegerArrayListExtra("episodeNumbers", ArrayList(eps.map { it.episodeNo }))
                        putExtra("episodeIndex", if (ep != null) epIdx else 0)
                        putStringArrayListExtra("serverNames", ArrayList(players.map { it.name }))
                        putStringArrayListExtra("serverUrls", ArrayList(players.map { it.embedUrl }))
                        putStringArrayListExtra("serverReferers", ArrayList(players.map { it.referer }))
                        putExtra("serverIndex", srvIdx)
                    }
                    startActivity(intent)
                    @Suppress("DEPRECATION")
                    overridePendingTransition(0, 0)
                    // Safety reset only if Home somehow stayed focused (normal reset happens cleanly in onStop).
                    handler.postDelayed({
                        if (!isFinishing && !isDestroyed && launchScrim != null && hasWindowFocus()) {
                            NetflixMotion.resetZoomState(rootFrame, launchScrim)
                            launchScrim = null
                        }
                    }, 1800L)
                }
            }
        }

        // Zoom straight into the Play button & darken to pure black!
        NetflixMotion.resetZoomState(rootFrame, launchScrim)
        launchScrim = NetflixMotion.zoomIntoPlayAndFade(rootFrame, triggerView) {
            darkDone = true
            tryLaunch()
        }

        if (!fetchDone) {
            Lk21Client.executor.execute {
                detailReady = Lk21Client.fetchDetail(item.link)
                handler.post {
                    fetchDone = true
                    tryLaunch()
                }
            }
        }
    }

    private fun buildRelatedItems(source: MovieItem, meta: TmdbMeta?): List<MovieItem> {
        val hb = homeBundle
        val extraAll = extraCategoryCache.values.flatten()
        val basePool = buildList {
            if (hb != null) {
                addAll(hb.popular)
                addAll(hb.featured)
                addAll(hb.latest)
                addAll(hb.series)
                addAll(hb.anime)
            }
            addAll(extraAll)
        }
        val all = basePool.distinctBy { it.link }.filter { it.link != source.link }
        if (all.isEmpty()) return emptyList()

        val recClean = meta?.recommendations.orEmpty()
            .map { TmdbClient.cleanTitle(it).lowercase() }
            .filter { it.length >= 2 }
        val srcTokens = TmdbClient.cleanTitle(source.title).lowercase()
            .split(Regex("\\s+")).filter { it.length >= 4 }.toSet()

        val tmdbMatched = if (recClean.isNotEmpty()) {
            all.filter { candidate ->
                val ct = TmdbClient.cleanTitle(candidate.title).lowercase()
                recClean.any { rec -> ct == rec || ct.contains(rec) || rec.contains(ct) }
            }
        } else emptyList()

        val titleMatched = if (srcTokens.isNotEmpty()) {
            all.filter { candidate ->
                if (candidate in tmdbMatched) return@filter false
                val cTokens = TmdbClient.cleanTitle(candidate.title).lowercase().split(Regex("\\s+"))
                cTokens.any { it in srcTokens }
            }
        } else emptyList()

        val sameKind = all.filter {
            it.isSeries == source.isSeries && it !in tmdbMatched && it !in titleMatched
        }
        return (tmdbMatched + titleMatched + sameKind + all.filter {
            it !in tmdbMatched && it !in titleMatched && it !in sameKind
        }).take(10)
    }

    private fun openDetail(item: MovieItem) {
        lastFocusedMediaLink = item.link
        NetflixMotion.resetZoomState(rootFrame, launchScrim)
        launchScrim = null
        detailDialogOpen = true
        handler.removeCallbacks(heroAutoSlideRun)
        heroPreviewRunnable?.let { handler.removeCallbacks(it) }
        stopHeroVideo()
        val warmMeta = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        val related = buildRelatedItems(item, warmMeta)
        NetflixDetailDialog(
            activity = this,
            item = item,
            onFavChanged = {},
            onOpenVerify = { url -> openVerify(url) },
            preloadedMeta = warmMeta,
            onDismissed = {
                detailDialogOpen = false
                if (activeTab == Tab.HOME && heroVideoPlaying && mainScroll.scrollY <= dp(160)) {
                    try { heroMediaPlayer?.start() } catch (_: Throwable) {}
                    try { heroExoPlayer?.play() } catch (_: Throwable) {}
                }
                if (!heroPrimeMode) scheduleHeroAutoSlide(if (heroVideoPlaying) 25_000L else 7000L)
            },
            relatedItems = related,
            onOpenRelated = { rel -> openDetail(rel) }
        ).show()
    }

    private fun buildPrimeMiniRail(): LinearLayout {
        primeRailIcons.clear()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            alpha = 0f
            translationX = -dp(28).toFloat()
            elevation = dp(24).toFloat()
            setPadding(dp(4), dp(8), dp(4), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                dp(38),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.START or Gravity.CENTER_VERTICAL
            ).apply {
                marginStart = dp(8)
            }
            val railItems = listOf(
                Triple(Tab.SEARCH, R.drawable.ic_search, "Cari"),
                Triple(Tab.GENRES, R.drawable.ic_sliders, "Filter"),
                Triple(Tab.WATCHLIST, R.drawable.ic_bookmark, "My Nontonin")
            )
            for ((tab, iconRes, desc) in railItems) {
                val btn = FrameLayout(this@MainActivity).apply {
                    contentDescription = desc
                    val sz = dp(34)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                        bottomMargin = dp(8)
                    }
                    addView(ImageView(this@MainActivity).apply {
                        setImageResource(iconRes)
                        setColorFilter(Color.parseColor("#B0B0BC"))
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                    })
                    setOnClickListener {
                        NetflixMotion.bounceClick(this) {
                            if (tab == Tab.SEARCH) openSearchScreen() else switchTab(tab)
                        }
                    }
                }
                primeRailIcons[tab] = btn
                addView(btn)
            }
        }
    }

    private fun buildPrimeTvSearchView(): FrameLayout {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#05070B"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(64), dp(22), dp(28), dp(16))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // LEFT PANEL: Query display + 6-column custom D-pad keyboard (Amazon Prime TV style!)
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(236), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                marginEnd = dp(28)
            }
        }
        val qTv = TextView(this).apply {
            text = if (searchQuery.isBlank()) "Cari judul…" else searchQuery
            setTextColor(if (searchQuery.isBlank()) Color.parseColor("#788091") else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            setPadding(dp(4), dp(4), dp(4), dp(10))
        }
        primeSearchQueryTv = qTv
        leftCol.addView(qTv)
        leftCol.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#283040"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                bottomMargin = dp(16)
            }
        })

        val keys = listOf(
            "a", "b", "c", "d", "e", "f",
            "g", "h", "i", "j", "k", "l",
            "m", "n", "o", "p", "q", "r",
            "s", "t", "u", "v", "w", "x",
            "y", "z", "1", "2", "3", "4",
            "5", "6", "7", "8", "9", "0"
        )
        val kbGrid = GridLayout(this).apply {
            columnCount = 6
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val onQueryChanged: () -> Unit = {
            val tv = primeSearchQueryTv
            if (tv != null) {
                tv.text = if (searchQuery.isEmpty()) "Cari judul…" else searchQuery
                tv.setTextColor(if (searchQuery.isEmpty()) Color.parseColor("#788091") else Color.WHITE)
            }
            if (::searchInput.isInitialized && searchInput.text?.toString() != searchQuery) {
                suppressSearchWatcher = true
                searchInput.setText(searchQuery)
                suppressSearchWatcher = false
            }
            handler.removeCallbacks(searchDebounceRun)
            handler.removeCallbacks(primeSearchDebounceRun)
            val trimmed = searchQuery.trim()
            if (trimmed.isEmpty()) {
                lastSearchResults = emptyList()
                primeSearchStatusTv?.visibility = View.GONE
                refreshPrimeSearchView()
            } else if (!searchQuery.endsWith(" ") && trimmed.length >= 2) {
                primeSearchStatusTv?.text = "Mencari \"$trimmed\"…"
                primeSearchStatusTv?.visibility = View.VISIBLE
                handler.postDelayed(primeSearchDebounceRun, 550L)
            }
        }
        val keySize = dp(35)
        keys.forEachIndexed { idx, ch ->
            val keyTv = TextView(this).apply {
                text = ch
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#E4E7EE"))
                textSize = 15.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = keySize
                    height = keySize
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
                setOnClickListener {
                    // Instant keypress with zero animation delay for responsive TV D-pad typing!
                    searchQuery += ch
                    onQueryChanged()
                }
            }
            val normalBg = UiStyle.roundedBox(this, "#00000000", "#00000000", 6, 0)
            val focusBg = UiStyle.roundedBox(this, "#FFFFFF", "#FFFFFF", 6, 1)
            NetflixMotion.attachTvFocus(keyTv, normalBg, focusBg, scale = 1.08f)
            val prevF = keyTv.onFocusChangeListener
            keyTv.setOnFocusChangeListener { v, hasFocus ->
                prevF?.onFocusChange(v, hasFocus)
                keyTv.setTextColor(if (hasFocus) Color.BLACK else Color.parseColor("#E4E7EE"))
            }
            if (idx == 0) primeSearchFirstKey = keyTv
            kbGrid.addView(keyTv)
        }
        leftCol.addView(kbGrid)

        // Control row: [Spasi] [⌫] [Hapus]
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val makeCtrlKey: (String, Float, () -> Unit) -> TextView = { label, weight, action ->
            TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                textSize = 12.5f
                typeface = UiStyle.fontBody(this@MainActivity, 600)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, dp(34), weight).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener { action() }
                val nBg = UiStyle.roundedBox(this@MainActivity, "#1E2430", "#2C3546", 6, 1)
                val fBg = UiStyle.roundedBox(this@MainActivity, "#FFFFFF", "#FFFFFF", 6, 1)
                NetflixMotion.attachTvFocus(this, nBg, fBg, scale = 1.05f)
                val prevF = onFocusChangeListener
                setOnFocusChangeListener { v, hasFocus ->
                    prevF?.onFocusChange(v, hasFocus)
                    setTextColor(if (hasFocus) Color.BLACK else Color.WHITE)
                }
            }
        }
        ctrlRow.addView(makeCtrlKey("Spasi", 1.35f) {
            if (searchQuery.isNotEmpty() && !searchQuery.endsWith(" ")) {
                searchQuery += " "
                onQueryChanged()
            }
        })
        ctrlRow.addView(makeCtrlKey("⌫", 0.85f) {
            if (searchQuery.isNotEmpty()) {
                searchQuery = searchQuery.dropLast(1)
                onQueryChanged()
            }
        })
        ctrlRow.addView(makeCtrlKey("Hapus", 1.15f) {
            if (searchQuery.isNotEmpty()) {
                searchQuery = ""
                onQueryChanged()
            }
        })
        leftCol.addView(ctrlRow)
        row.addView(leftCol)

        // RIGHT PANEL: Live preview header + category pills + 3-col 16:9 landscape grid
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        val topHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val previewTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val pTitle = TextView(this).apply {
            text = "Populer di Nontonin"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = UiStyle.fontBody(this@MainActivity, 700)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        primeSearchPreviewTitle = pTitle
        previewTextCol.addView(pTitle)
        val pMeta = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        primeSearchPreviewMeta = pMeta
        previewTextCol.addView(pMeta)
        topHeaderRow.addView(previewTextCol)

        val catRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        primeSearchCatRow = catRow
        topHeaderRow.addView(catRow)
        rightCol.addView(topHeaderRow)

        val statusTv = TextView(this).apply {
            visibility = View.GONE
            setTextColor(Color.parseColor("#9BA3B4"))
            textSize = 12.5f
            setPadding(0, dp(2), 0, dp(8))
        }
        primeSearchStatusTv = statusTv
        rightCol.addView(statusTv)

        val gridScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val gridHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(4), dp(8), dp(24))
        }
        primeSearchGridHost = gridHost
        gridScroll.addView(gridHost)
        rightCol.addView(gridScroll)

        row.addView(rightCol)
        root.addView(row)
        return root
    }

    private fun refreshPrimeSearchView() {
        val tv = primeSearchQueryTv
        if (tv != null) {
            tv.text = if (searchQuery.isBlank()) "Cari judul…" else searchQuery
            tv.setTextColor(if (searchQuery.isBlank()) Color.parseColor("#788091") else Color.WHITE)
        }
        if (searchQuery.isBlank()) {
            primeSearchStatusTv?.visibility = View.GONE
            val hb = homeBundle
            val fallbackItems = if (hb != null) {
                (hb.featured + hb.popular + hb.series + hb.anime).distinctBy { it.link }.take(18)
            } else {
                emptyList()
            }
            renderPrimeSearchResults(fallbackItems, isQueryMode = false)
        } else {
            runPrimeTvSearch()
        }
    }

    private fun runPrimeTvSearch() {
        val q = searchQuery.trim()
        if (q.isBlank()) {
            refreshPrimeSearchView()
            return
        }
        val reqId = ++primeSearchReqSeq
        SearchHistoryStore.add(this, q)
        primeSearchStatusTv?.text = "Mencari \"$q\"…"
        primeSearchStatusTv?.visibility = View.VISIBLE
        Lk21Client.executor.execute {
            val found = Lk21Client.searchAll(q, 1)
            handler.post {
                if (reqId != primeSearchReqSeq || isFinishing || isDestroyed || activeTab != Tab.SEARCH) return@post
                lastSearchResults = found
                renderPrimeSearchResults(found, isQueryMode = true)
            }
        }
    }

    private fun updatePrimeSearchHeader(item: MovieItem) {
        primeSearchPreviewTitle?.text = item.title
        val metaHolder = primeSearchPreviewMeta ?: return
        metaHolder.removeAllViews()
        val warm = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
        metaHolder.addView(
            NetflixMotion.buildMetaBadgeRow(
                context = this,
                rating = warm?.rating?.ifBlank { item.rating } ?: item.rating,
                year = item.year,
                quality = item.quality,
                isSeries = item.isSeries,
                large = false,
                certification = warm?.certification,
                runtimeMinutes = warm?.runtimeMinutes ?: 0
            )
        )
    }

    private fun renderPrimeSearchResults(source: List<MovieItem>, isQueryMode: Boolean) {
        val catRow = primeSearchCatRow ?: return
        val gridHost = primeSearchGridHost ?: return
        catRow.removeAllViews()
        gridHost.removeAllViews()

        if (isQueryMode) {
            val allCount = source.size
            val movieCount = source.count { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
            val seriesCount = source.count { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
            val animeCount = source.count { AnimasuClient.isAnimasuUrl(it.link) }
            val catDefs = mutableListOf("all" to "Semua ($allCount)")
            if (movieCount > 0) catDefs.add("movie" to "Film ($movieCount)")
            if (seriesCount > 0) catDefs.add("series" to "Series ($seriesCount)")
            if (animeCount > 0) catDefs.add("anime" to "Anime ($animeCount)")
            for ((k, lbl) in catDefs) {
                catRow.addView(buildChipPill(lbl, searchCategoryFilter == k) {
                    searchCategoryFilter = k
                    renderPrimeSearchResults(source, isQueryMode = true)
                })
            }
        }

        val filtered = if (!isQueryMode) {
            source
        } else {
            when (searchCategoryFilter) {
                "movie" -> source.filter { !AnimasuClient.isAnimasuUrl(it.link) && !it.isSeries }
                "series" -> source.filter { !AnimasuClient.isAnimasuUrl(it.link) && it.isSeries }
                "anime" -> source.filter { AnimasuClient.isAnimasuUrl(it.link) }
                else -> source
            }
        }

        if (filtered.isEmpty()) {
            primeSearchPreviewTitle?.text = if (isQueryMode) "Tidak ada hasil untuk \"$searchQuery\"" else "Populer di Nontonin"
            primeSearchPreviewMeta?.removeAllViews()
            primeSearchStatusTv?.text = if (isQueryMode) "Coba kata kunci lain atau tekan Hapus." else "Memuat katalog…"
            primeSearchStatusTv?.visibility = View.VISIBLE
            return
        }
        primeSearchStatusTv?.visibility = View.GONE
        updatePrimeSearchHeader(filtered.first())

        val cols = 3
        val gap = dp(10)
        // Left rail/padding (64dp) + keyboard (236dp) + gap (28dp) + right pad (36dp)
        val availW = (resources.displayMetrics.widthPixels - dp(64 + 236 + 28 + 36) - (gap * (cols - 1))).coerceAtLeast(dp(360))
        val cw = availW / cols
        val ch = (cw * 9f / 16f).toInt()
        val grid = GridLayout(this).apply {
            columnCount = cols
            clipChildren = false
            clipToPadding = false
        }

        filtered.take(24).forEachIndexed { idx, item ->
            val card = NetflixMotion.roundedFrame(this, 8).apply {
                setBackgroundColor(Color.parseColor("#181E29"))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = cw
                    height = ch
                    setMargins(0, 0, gap, gap)
                }
                setOnClickListener { NetflixMotion.bounceClick(this) { openDetail(item) } }
            }
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            val warm = TmdbClient.getCached(this, item.title, item.year, item.isSeries)
            if (!warm?.backdropUrl.isNullOrBlank()) {
                PosterLoader.loadWide(warm!!.wideBackdropUrl.ifBlank { warm.backdropUrl }, iv)
            } else {
                PosterLoader.load(item.thumbnail, iv)
                TmdbClient.executor.execute {
                    val m = TmdbClient.fetchMeta(this, item.title, item.year, item.isSeries) ?: return@execute
                    if (m.backdropUrl.isNotBlank()) {
                        handler.post {
                            if (!isFinishing && !isDestroyed && activeTab == Tab.SEARCH) {
                                PosterLoader.loadWide(m.wideBackdropUrl.ifBlank { m.backdropUrl }, iv)
                            }
                        }
                    }
                }
            }
            card.addView(iv)
            card.addView(View(this).apply {
                background = UiStyle.verticalGradient("#00000000", "#18000000", "#D9000000")
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            })
            card.addView(TextView(this).apply {
                text = item.title
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = UiStyle.fontBody(this@MainActivity, 700)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(10), 0, dp(10), dp(8))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            })
            val ring = View(this).apply {
                visibility = View.GONE
                background = NetflixMotion.focusRingDrawable(this@MainActivity, 8, 2)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            card.addView(ring)
            NetflixMotion.attachPosterFocus(card, ring, scale = 1.045f)
            val prevF = card.onFocusChangeListener
            card.setOnFocusChangeListener { v, hasFocus ->
                prevF?.onFocusChange(v, hasFocus)
                if (hasFocus) updatePrimeSearchHeader(item)
            }
            if (idx % cols == 0) {
                card.setOnKeyListener { _, keyCode, event ->
                    if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                        primeSearchFirstKey?.requestFocus()
                        true
                    } else false
                }
            }
            grid.addView(card)
        }
        gridHost.addView(grid)
    }

    private fun openVerify(url: String) {
        val target = url.ifBlank { "${Lk21Client.BASE_URL}/" }
        val intent = Intent(this, CloudflareVerifyActivity::class.java).apply {
            putExtra(CloudflareVerifyActivity.EXTRA_URL, target)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, CloudflareVerifyActivity.RESULT_VERIFIED)
    }

    private fun spaceW(w: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(w, 1)
    }
}
