package com.nontonin.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Rational
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

class PlayerActivity : Activity() {
    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

        private data class StagedEpisodeQueue(
            val mediaLink: String,
            val urls: List<String>,
            val titles: List<String>,
            val numbers: List<Int>
        )

        private data class CachedSniff(
            val streamUrl: String,
            val headers: Map<String, String>,
            val expiresAt: Long,
            val variants: List<Lk21Client.StreamVariant> = emptyList(),
            val subtitles: List<Lk21Client.SubtitleTrack> = emptyList(),
            val r2Specs: Map<String, HydraxExtractor.R2SourceSpec> = emptyMap(),
            val mimeType: String = ""
        )

        private const val SNIFF_CACHE_TTL_MS = 15 * 60_000L
        private val sniffCache = java.util.concurrent.ConcurrentHashMap<String, CachedSniff>()

        @Volatile
        private var stagedQueue: StagedEpisodeQueue? = null

        fun stageEpisodes(mediaLink: String, episodes: List<EpisodeItem>) {
            stagedQueue = StagedEpisodeQueue(
                mediaLink = mediaLink,
                urls = episodes.map { it.url },
                titles = episodes.map { it.title },
                numbers = episodes.map { it.episodeNo }
            )
        }
    }

    private lateinit var root: FrameLayout
    private var webView: WebView? = null
    private var nativePlayerView: PlayerView? = null
    private var exoPlayer: ExoPlayer? = null
    @Volatile private var nativeActive = false
    @Volatile private var sniffedForGen = -1
    @Volatile private var sniffedIsMaster = false
    @Volatile private var directApiAttemptedForGen = -1
    @Volatile private var directFallbackDoneForGen = -1
    private var pendingSniffRunnable: Runnable? = null
    private var nativeReconnectRetries = 0
    private var nativeStartupWatchdogRun: Runnable? = null
    private val triedServerIndices = HashSet<Int>()
    private val notFoundServerIndices = HashSet<Int>()
    private var lastNativeUrl = ""
    private var lastNativeEmbedKey = ""
    private var lastNativeHeaders: Map<String, String> = emptyMap()
    private var nativeStreamVariants: List<Lk21Client.StreamVariant> = emptyList()
    private var nativeSubtitles: List<Lk21Client.SubtitleTrack> = emptyList()
    private var nativeR2Specs: Map<String, HydraxExtractor.R2SourceSpec> = emptyMap()
    private val triedVariantUrls = HashSet<String>()
    private var preferredQualityHeight = 0
    private var lastLoggedVideoRes = ""
    private var cfVerifyLaunchedForGen = -1
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var cursor: CursorOverlayView
    private lateinit var progressBar: ProgressBar
    private lateinit var bufferingSpinner: ProgressBar
    private lateinit var pillView: TextView
    private lateinit var hudOverlay: PlayerHudOverlay
    private lateinit var startupCurtain: FrameLayout
    private lateinit var startupStatusTv: TextView
    private lateinit var startupFallbackRow: LinearLayout
    private lateinit var startupShowWebBtn: LinearLayout

    // Pre-playback / Web Touch minimal chrome
    private lateinit var topBackBtn: FrameLayout
    private lateinit var topRightRow: LinearLayout
    private lateinit var exitWebTouchChip: LinearLayout
    private lateinit var controlsChip: LinearLayout
    private lateinit var quickBarScroll: HorizontalScrollView
    private lateinit var quickBar: LinearLayout

    // Active playback Mirunema Frontier OSD
    private lateinit var osdOverlay: FrameLayout
    private lateinit var osdTopBar: LinearLayout
    private lateinit var osdTitleView: TextView
    private lateinit var osdPrevBtn: LinearLayout
    private lateinit var osdNextBtn: LinearLayout
    private lateinit var osdSpeedBtn: LinearLayout
    private lateinit var osdSpeedText: TextView
    private lateinit var osdCenterRow: LinearLayout
    private lateinit var osdPlayPauseBtn: FrameLayout
    private lateinit var osdPlayPauseIcon: ImageView
    private lateinit var osdBottomBar: LinearLayout
    private lateinit var osdStateDot: View
    private lateinit var osdStateText: TextView
    private lateinit var osdTimeView: TextView
    private lateinit var osdSeekBar: SeekBar

    // Auto-next countdown card
    private lateinit var nextEpCard: LinearLayout
    private lateinit var nextEpLabel: TextView

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var movieTitle = "Nontonin"
    private var mediaLink = ""
    private var mediaTitle = ""
    private var mediaThumb = ""
    private var isSeries = false
    private var seasonKey = ""
    private var episodeNo = 0
    private var episodeTitle = ""
    private var episodeUrl = ""
    private var resumePositionMs = 0L
    private var pendingResumeSeek = false
    private var resumeSeekAttempts = 0
    private var lastResumeSeekAt = 0L
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var networkLostWhilePlaying = false

    private var episodeUrls = listOf<String>()
    private var episodeTitles = listOf<String>()
    private var episodeNumbers = listOf<Int>()
    private var episodeIndex = 0

    private var serverNames = listOf<String>()
    private var serverUrls = listOf<String>()
    private var serverReferers = listOf<String>()
    private var serverIndex = 0
    @Volatile private var allowedBaseDomain = ""
    @Volatile private var usingIframeWrapper = false

    private var cursorMode = false
    private var isLandscape = true
    private var blockedCount = 0

    // Player runtime state
    private var hasControllableVideo = false
    private var webTouchPassthrough = false
    private var captchaActive = false
    private var currentCaptchaType = ""
    private var lastCaptchaCheckAt = 0L
    private var loadStartedAt = 0L
    private var notFoundStreak = 0
    private var netErrorReloadedForGen = -1
    private var isVideoPlaying = false
    private var isBuffering = false
    private var stallHintShown = false
    private var currentPosMs = 0L
    private var currentDurMs = 0L
    private var userSeeking = false
    private var lastSaveAt = 0L
    private var lastDiscordPushAt = 0L
    private var lastDiscordPlayingState: Boolean? = null
    @Volatile private var rpcAllowed = false
    private var speedIndex = 1
    private val speeds = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    private var nextEpShowing = false
    private var nextEpCancelled = false
    private var nextEpCountdown = 5
    private var autoStartAttempts = 0
    private var autoReloadCount = 0
    private var readyFrameStreak = 0
    private var loadGeneration = 0

    private val handler = Handler(Looper.getMainLooper())
    private var lastDpadKey = 0
    private var dpadRepeatCount = 0
    private var lastBackDown = 0L

    private lateinit var audioManager: AudioManager
    private lateinit var gestureDetector: GestureDetector
    private var touchSlop = 24
    private var downX = 0f
    private var downY = 0f
    private var lastDragY = 0f
    private var dragMode = 0 // 0=none, 1=brightness, 2=volume (vertical only)
    private var doubleTapConsumed = false
    private var lastSideTapAt = 0L
    private var lastSideRight = false
    private var sideSeekAccumSec = 0
    private var currentBrightness = -1f
    private var volumeAcc = 0f

    private var seekStepSec = 10
    private var swipeGesturesOn = true
    private var doubleTapPauseOn = true
    private var autoNextOn = true
    private var rememberResumeOn = true
    private var strictShieldOn = true
    private var blockAdHostsOn = true
    private var nobarOverlay: NobarPlayerOverlay? = null
    private var osdChatBtn: LinearLayout? = null
    @Volatile private var isApplyingRemoteSync = false
    @Volatile private var hostIsBuffering = false
    @Volatile private var guestPausedForHostBuffer = false
    @Volatile private var reportedSelfBuffering = false
    @Volatile private var lastAutoNobarSeekAt = 0L
    @Volatile private var nobarSpeedAdjusted = false
    @Volatile private var pendingReadySeq = 0L
    private var scheduledPlayAtRun: Runnable? = null
    private val sendReadyFallbackRun = Runnable {
        val seq = pendingReadySeq
        if (seq > 0L && nobarOverlay != null) {
            pendingReadySeq = 0L
            nobarOverlay?.session?.sendReady(seq)
        }
    }
    private val sendSelfBufferingRun = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        if (isBuffering && nobarOverlay != null && !reportedSelfBuffering) {
            reportedSelfBuffering = true
            nobarOverlay?.session?.sendBuffering(true)
        }
    }
    private data class PendingNobarSync(val playing: Boolean, val positionMs: Long, val savedAtMs: Long)
    @Volatile private var pendingNobarSync: PendingNobarSync? = null
    private fun isNobarLockedForGuest(): Boolean = nobarOverlay != null && nobarOverlay?.canControl == false
    private fun refreshNobarLockUi() {
        val locked = isNobarLockedForGuest()
        val dim = if (locked) 0.42f else 1f
        if (::osdPlayPauseBtn.isInitialized) osdPlayPauseBtn.alpha = dim
        if (::osdSeekBar.isInitialized) osdSeekBar.alpha = if (locked) 0.6f else 1f
        if (::osdPrevBtn.isInitialized) osdPrevBtn.alpha = dim
        if (::osdNextBtn.isInitialized) osdNextBtn.alpha = dim
        osdChatBtn?.visibility = if (nobarOverlay != null) View.VISIBLE else View.GONE
    }
    private fun resetNobarSpeed() {
        if (nobarSpeedAdjusted) {
            nobarSpeedAdjusted = false
            try { exoPlayer?.setPlaybackSpeed(speeds[speedIndex]) } catch (_: Throwable) {}
        }
    }
    private val nobarHeartbeatRun = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            val overlay = nobarOverlay
            // Quota-friendly adaptive heartbeat: 12s while playing, 0 messages while paused or buffering!
            if (overlay != null && overlay.session.isHost && overlay.session.isConnected && hasControllableVideo && !isApplyingRemoteSync && !isBuffering) {
                val ep = exoPlayer
                val playing = if (nativeActive && ep != null) ep.playWhenReady else isVideoPlaying
                if (playing) {
                    val posMs = if (nativeActive && ep != null) ep.currentPosition.coerceAtLeast(0L) else currentPosMs.coerceAtLeast(0L)
                    overlay.sendSync("state", true, posMs)
                }
            }
            if (overlay != null) {
                handler.postDelayed(this, 12_000L)
            }
        }
    }

    private val hidePill = Runnable {
        pillView.animate().alpha(0f).setDuration(220).withEndAction {
            pillView.visibility = View.GONE
        }.start()
    }
    private val hidePrePlayChrome = Runnable {
        topBackBtn.animate().alpha(0f).setDuration(220).withEndAction {
            topBackBtn.visibility = View.GONE
        }.start()
        topRightRow.animate().alpha(0f).setDuration(220).withEndAction {
            topRightRow.visibility = View.GONE
        }.start()
    }
    private val hideOsd = Runnable {
        osdOverlay.animate().alpha(0f).setDuration(240).withEndAction {
            osdOverlay.visibility = View.GONE
        }.start()
    }
    private val reconnectRun = Runnable {
        if (isFinishing || isDestroyed || !networkLostWhilePlaying) return@Runnable
        networkLostWhilePlaying = false
        showPill("Koneksi kembali — melanjutkan…")
        val ep = exoPlayer
        if (nativeActive && ep != null && lastNativeUrl.isNotBlank()) {
            val saved = maxOf(currentPosMs, resumePositionMs)
            if (saved > 10_000L) ep.seekTo(saved)
            ep.prepare()
            ep.playWhenReady = true
        } else {
            switchServerPreservePosition(serverIndex)
        }
    }
    private val startupFallbackRun = Runnable {
        if (!hasControllableVideo && !webTouchPassthrough && !captchaActive && !isFinishing && !isDestroyed) {
            val curIsDood = MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key == "dood"
            val hasUntried = serverUrls.indices.any { it !in triedServerIndices }
            if (hasUntried && !nativeActive && !curIsDood) {
                autoFailoverToNextServer("Server lambat")
                return@Runnable
            }
            if (curIsDood) {
                // Keep user on the selected DoodStream server so Turnstile / slow loading never jumps to a dead mirror!
                hideStartupCurtain()
                return@Runnable
            }
            startupStatusTv.text = "Server lambat merespons. Coba ganti server atau buka layar manual."
            startupFallbackRow.visibility = View.VISIBLE
            startupShowWebBtn.visibility = if (isCurrentServerNativeOnly()) View.GONE else View.VISIBLE
            if (UiStyle.isTv(this)) {
                startupShowWebBtn.post { startupShowWebBtn.requestFocus() }
            }
        }
    }
    private val autoStartRetry = object : Runnable {
        override fun run() {
            if (hasControllableVideo || webTouchPassthrough || captchaActive || isFinishing || isDestroyed) return
            if (autoStartAttempts >= 14) return
            autoStartAttempts++
            if (::startupStatusTv.isInitialized) {
                startupStatusTv.text = when {
                    autoStartAttempts <= 2 -> "Menyiapkan player…"
                    autoStartAttempts <= 6 -> "Memulai pemutaran otomatis…"
                    else -> "Menghubungkan stream…"
                }
            }
            webView?.evaluateJavascript(AdBlockFilter.ANTI_POPUP_JS, null)
            webView?.evaluateJavascript(AdBlockFilter.AUTO_START_PLAY_JS) { raw ->
                val res = decodeJsString(raw)
                if (res != "PLAYING" && !hasControllableVideo && !webTouchPassthrough && !captchaActive && !isFinishing && !isDestroyed) {
                    // Trusted center tap unlocks strict autoplay & stubborn Video.js/CAST/P2P/HYDRAX play buttons!
                    // Delay first tap slightly so CAPTCHA/NOT_FOUND detection runs first and never taps over a Turnstile box.
                    if (autoStartAttempts == 2 || autoStartAttempts == 4 || autoStartAttempts == 7 || autoStartAttempts == 10) {
                        dispatchCenterTapToWebView()
                    }
                    if (autoStartAttempts < 14) {
                        val delay = (450L + autoStartAttempts * 180L).coerceAtMost(1600L)
                        handler.postDelayed(this, delay)
                    }
                }
            }
        }
    }
    private val nextEpTick = object : Runnable {
        override fun run() {
            if (!nextEpShowing || nextEpCancelled) return
            if (nextEpCountdown <= 0) {
                nextEpShowing = false
                nextEpCard.visibility = View.GONE
                if (!isNobarLockedForGuest()) switchEpisode(episodeIndex + 1)
                return
            }
            val nextNo = episodeNumbers.getOrNull(episodeIndex + 1) ?: (episodeIndex + 2)
            nextEpLabel.text = "Next Episode (E$nextNo) in ${nextEpCountdown}s"
            nextEpCountdown--
            handler.postDelayed(this, 1000L)
        }
    }
    private val statePoll = object : Runnable {
        override fun run() {
            pollPlayerState()
            val delay = if (osdOverlay.visibility == View.VISIBLE || !hasControllableVideo) 500L else 1100L
            handler.postDelayed(this, delay)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop

        autoLandscapeInit()

        movieTitle = intent.getStringExtra("title") ?: "Nontonin"
        mediaLink = intent.getStringExtra("mediaLink") ?: ""
        mediaTitle = intent.getStringExtra("mediaTitle") ?: movieTitle
        mediaThumb = intent.getStringExtra("thumbnail") ?: ""
        isSeries = intent.getBooleanExtra("isSeries", false)
        seasonKey = (intent.getStringExtra("seasonKey") ?: "")
            .trim()
            .replace(Regex("""^season\s*""", RegexOption.IGNORE_CASE), "")
            .trim()
        episodeNo = intent.getIntExtra("episodeNo", 0)
        episodeTitle = intent.getStringExtra("episodeTitle") ?: ""
        episodeUrl = intent.getStringExtra("episodeUrl") ?: ""
        resumePositionMs = intent.getLongExtra("resumePositionMs", 0L)

        val useStaged = intent.getBooleanExtra("useStagedEpisodes", false)
        val q = stagedQueue
        if (useStaged && q != null && q.mediaLink == mediaLink) {
            episodeUrls = q.urls
            episodeTitles = q.titles
            episodeNumbers = q.numbers
        } else {
            episodeUrls = intent.getStringArrayListExtra("episodeUrls") ?: emptyList()
            episodeTitles = intent.getStringArrayListExtra("episodeTitles") ?: emptyList()
            episodeNumbers = intent.getIntegerArrayListExtra("episodeNumbers") ?: emptyList()
        }
        episodeIndex = intent.getIntExtra("episodeIndex", 0)

        serverNames = intent.getStringArrayListExtra("serverNames") ?: emptyList()
        serverUrls = intent.getStringArrayListExtra("serverUrls") ?: emptyList()
        serverReferers = intent.getStringArrayListExtra("serverReferers") ?: emptyList()
        serverIndex = intent.getIntExtra("serverIndex", 0).coerceIn(0, (serverUrls.size - 1).coerceAtLeast(0))

        cursorMode = UiStyle.isTv(this)
        seekStepSec = AppSettings.seekStepSeconds(this)
        swipeGesturesOn = AppSettings.swipeGesturesEnabled(this)
        doubleTapPauseOn = AppSettings.doubleTapCenterPause(this)
        autoNextOn = AppSettings.autoNextEpisode(this)
        rememberResumeOn = AppSettings.rememberResumePosition(this)
        strictShieldOn = AppSettings.strictPopupShield(this)
        blockAdHostsOn = AppSettings.blockAdHosts(this)
        DohNetwork.init(this)
        DohNetwork.prefetchUrls(serverUrls)

        val defSpeed = AppSettings.defaultSpeed(this)
        speedIndex = speeds.indices.minByOrNull { abs(speeds[it] - defSpeed) } ?: 1

        if (!rememberResumeOn) {
            resumePositionMs = 0L
        }
        pendingResumeSeek = resumePositionMs > 10_000L

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        initGestures()
        buildViews()
        UiStyle.applySystemBarStyle(this)
        applyImmersiveMode()
        saveWatchRecord(resumePositionMs, 0L)
        registerNetworkReconnectCallback()
        initNobarIfRequested()
        ensureNobarEpisodeQueue()
        loadActiveServer()
    }

    private fun ensureNobarEpisodeQueue() {
        if (nobarOverlay == null || !isSeries || episodeUrls.isNotEmpty() || mediaLink.isBlank()) return
        val reqLink = mediaLink
        val wantSeason = seasonKey
        val wantEp = episodeNo
        val wantTitle = episodeTitle
        Lk21Client.executor.execute {
            val detail = try { Lk21Client.fetchDetail(reqLink) } catch (_: Throwable) { null } ?: return@execute
            if (!detail.isSeries || detail.seasons.isEmpty()) return@execute
            val eps = detail.seasons.entries.firstOrNull { (k, _) ->
                wantSeason.isBlank() || k.contains(wantSeason, true)
            }?.value ?: detail.seasons.values.first()
            if (eps.isEmpty()) return@execute
            val foundIdx = eps.indexOfFirst {
                (wantEp > 0 && it.episodeNo == wantEp) || (wantTitle.isNotBlank() && it.title == wantTitle)
            }
            val targetIdx = if (foundIdx >= 0) foundIdx else 0
            val ep = eps[targetIdx]
            handler.post {
                if (isFinishing || isDestroyed || mediaLink != reqLink) return@post
                if (episodeUrls.isNotEmpty()) return@post
                episodeUrls = eps.map { it.url }
                episodeTitles = eps.map { it.title }
                episodeNumbers = eps.map { it.episodeNo }
                episodeIndex = targetIdx
                if (episodeNo <= 0 && ep.episodeNo > 0) episodeNo = ep.episodeNo
                if (episodeUrl.isBlank()) episodeUrl = ep.url
                syncEpisodeButtons()
            }
        }
    }

    private fun initNobarIfRequested() {
        val code = intent.getStringExtra(NobarDialog.EXTRA_NOBAR_CODE).orEmpty().trim()
        if (code.length != 6) return
        NobarLobbyManager.playerActive = true
        val name = intent.getStringExtra(NobarDialog.EXTRA_NOBAR_NAME).orEmpty().ifBlank { "Tamu" }
        val cid = intent.getStringExtra(NobarDialog.EXTRA_NOBAR_CLIENT_ID).orEmpty().ifBlank { NobarDialog.clientId(this) }
        val isHost = intent.getBooleanExtra(NobarDialog.EXTRA_NOBAR_IS_HOST, false)
        nobarOverlay = NobarPlayerOverlay(
            activity = this,
            root = root,
            code = code,
            myName = name,
            myClientId = cid,
            initialIsHost = isHost,
            onApplyRemoteSync = { action, byName, playing, targetPosMs, media, seq, playAt ->
                applyRemoteNobarSync(action, byName, playing, targetPosMs, media, seq, playAt)
            },
            onStatusPill = { msg -> showPill(msg) },
            onLeaveRoom = {
                handler.removeCallbacks(nobarHeartbeatRun)
                handler.removeCallbacks(sendSelfBufferingRun)
                handler.removeCallbacks(sendReadyFallbackRun)
                scheduledPlayAtRun?.let { handler.removeCallbacks(it) }
                scheduledPlayAtRun = null
                pendingReadySeq = 0L
                hostIsBuffering = false
                guestPausedForHostBuffer = false
                reportedSelfBuffering = false
                resetNobarSpeed()
                nobarOverlay = null
                refreshNobarLockUi()
                showPill("Keluar dari Nobar")
            },
            onControlChanged = {
                refreshNobarLockUi()
            },
            onHostBufferingChanged = { buf, hName ->
                hostIsBuffering = buf
                val ep = exoPlayer
                if (buf) {
                    if (nativeActive && ep != null && ep.playWhenReady) {
                        isApplyingRemoteSync = true
                        guestPausedForHostBuffer = true
                        ep.pause()
                        isVideoPlaying = false
                        updateStateUi(false)
                        handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
                    }
                    showPill("$hName (host) buffering...")
                } else {
                    if (guestPausedForHostBuffer && nativeActive && ep != null) {
                        guestPausedForHostBuffer = false
                        isApplyingRemoteSync = true
                        ep.play()
                        isVideoPlaying = true
                        updateStateUi(true)
                        handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
                    }
                    showPill("$hName lanjut memutar")
                }
            }
        )
        refreshNobarLockUi()
        if (::pillView.isInitialized) pillView.elevation = dp(50).toFloat()
        handler.removeCallbacks(nobarHeartbeatRun)
        handler.postDelayed(nobarHeartbeatRun, 12_000L)
    }

    private fun buildCurrentNobarMedia(): NobarMedia = NobarMedia(
        title = mediaTitle.ifBlank { movieTitle },
        subtitle = if (isSeries && episodeNo > 0) "Ep $episodeNo" else "",
        link = mediaLink,
        poster = mediaThumb,
        isSeries = isSeries,
        season = seasonKey,
        episode = episodeNo.takeIf { it > 0 }?.toString().orEmpty(),
        episodeTitle = episodeTitle,
        serverIndex = serverIndex,
        serverNames = serverNames,
        serverUrls = serverUrls,
        isAnime = mediaLink.contains("otakudesu", true) || mediaLink.contains("anime", true)
    )

    private fun applyRemoteNobarSync(
        action: String,
        byName: String,
        playing: Boolean,
        targetPosMs: Long,
        media: NobarMedia?,
        seq: Long = 0L,
        playAt: Long = 0L
    ) {
        if (isFinishing || isDestroyed) return
        if (action == "stop_media") {
            scheduledPlayAtRun?.let { handler.removeCallbacks(it) }
            scheduledPlayAtRun = null
            handler.removeCallbacks(sendReadyFallbackRun)
            pendingReadySeq = 0L
            NobarLobbyManager.playerActive = false
            Toast.makeText(this, "$byName mengakhiri pemutaran", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (action == "host_seed_media") {
            if (mediaLink.isNotBlank()) {
                val ep = exoPlayer
                val pos = if (nativeActive && ep != null) ep.currentPosition.coerceAtLeast(0L) else currentPosMs.coerceAtLeast(0L)
                val playing = if (nativeActive && ep != null) ep.playWhenReady else isVideoPlaying
                nobarOverlay?.sendSync("change_media", playing, pos, buildCurrentNobarMedia())
            }
            return
        }
        if (action == "prepare") {
            scheduledPlayAtRun?.let { handler.removeCallbacks(it) }
            scheduledPlayAtRun = null
            handler.removeCallbacks(sendReadyFallbackRun)
            val ep = exoPlayer
            isApplyingRemoteSync = true
            try {
                if (nativeActive && ep != null) {
                    ep.pause()
                    if (kotlin.math.abs(ep.currentPosition - targetPosMs) > 350L) {
                        ep.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                        ep.seekTo(targetPosMs)
                        currentPosMs = targetPosMs
                    }
                    isVideoPlaying = false
                    updateStateUi(false)
                    if (ep.playbackState == Player.STATE_READY) {
                        pendingReadySeq = 0L
                        nobarOverlay?.session?.sendReady(seq)
                    } else {
                        pendingReadySeq = seq
                        handler.postDelayed(sendReadyFallbackRun, 2500L)
                    }
                } else {
                    pendingNobarSync = PendingNobarSync(false, targetPosMs, System.currentTimeMillis())
                    resumePositionMs = targetPosMs
                    pendingResumeSeek = targetPosMs > 1000L
                    pendingReadySeq = seq
                    handler.postDelayed(sendReadyFallbackRun, 2500L)
                }
                showPill("Menyelaraskan detik dengan $byName...")
            } finally {
                handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
            }
            return
        }
        if (action == "play_at") {
            scheduledPlayAtRun?.let { handler.removeCallbacks(it) }
            handler.removeCallbacks(sendReadyFallbackRun)
            pendingReadySeq = 0L
            val offset = nobarOverlay?.session?.serverTimeOffsetMs ?: 0L
            val serverNow = System.currentTimeMillis() + offset
            val delayMs = if (playAt > 0L) (playAt - serverNow).coerceIn(0L, 4000L) else 0L
            val ep = exoPlayer
            isApplyingRemoteSync = true
            if (nativeActive && ep != null) {
                if (kotlin.math.abs(ep.currentPosition - targetPosMs) > 350L) {
                    ep.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                    ep.seekTo(targetPosMs)
                    currentPosMs = targetPosMs
                }
                resetNobarSpeed()
                ep.pause()
            } else {
                pendingNobarSync = PendingNobarSync(true, targetPosMs, System.currentTimeMillis() + delayMs)
            }
            val startRun = Runnable {
                scheduledPlayAtRun = null
                if (isFinishing || isDestroyed) return@Runnable
                val curEp = exoPlayer
                isApplyingRemoteSync = true
                if (nativeActive && curEp != null) {
                    curEp.play()
                    isVideoPlaying = true
                    updateStateUi(true)
                } else if (hasControllableVideo && webView != null) {
                    webView?.evaluateJavascript(
                        AdBlockFilter.seekToExactJs(targetPosMs / 1000.0, preservePlay = true),
                        null
                    )
                }
                handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
                showPill("Mulai serentak")
            }
            scheduledPlayAtRun = startRun
            handler.postDelayed(startRun, delayMs)
            handler.postDelayed({ isApplyingRemoteSync = false }, 150L)
            return
        }
        if (action == "pause") {
            scheduledPlayAtRun?.let { handler.removeCallbacks(it) }
            scheduledPlayAtRun = null
            handler.removeCallbacks(sendReadyFallbackRun)
            pendingReadySeq = 0L
        }
        if (action == "change_media" && media != null && media.link.isNotBlank()) {
            val incomingEp = media.episode.toIntOrNull() ?: 0
            val diffLink = media.link != mediaLink
            val diffEp = media.isSeries && (
                (incomingEp > 0 && incomingEp != episodeNo) ||
                    (media.episodeTitle.isNotBlank() && media.episodeTitle != episodeTitle)
                )
            if (diffLink || diffEp) {
                showPill("$byName mengganti ke ${media.title.ifBlank { media.episodeTitle }}")
                pendingNobarSync = PendingNobarSync(playing, targetPosMs, System.currentTimeMillis())
                resumePositionMs = targetPosMs
                pendingResumeSeek = targetPosMs > 1000L
                if (!diffLink && isSeries && episodeUrls.isNotEmpty()) {
                    val idx = episodeUrls.indices.firstOrNull { i ->
                        (incomingEp > 0 && episodeNumbers.getOrNull(i) == incomingEp) ||
                            (media.episodeTitle.isNotBlank() && episodeTitles.getOrNull(i) == media.episodeTitle)
                    }
                    if (idx != null) {
                        switchEpisode(idx, fromRemote = true)
                        return
                    }
                }
                if (media.serverUrls.isNotEmpty()) {
                    loadGeneration++
                    triedServerIndices.clear()
                    notFoundServerIndices.clear()
                    releaseNativePlayer()
                    hasControllableVideo = false
                    isVideoPlaying = false
                    mediaLink = media.link
                    mediaTitle = media.title
                    mediaThumb = media.poster.ifBlank { mediaThumb }
                    isSeries = media.isSeries
                    seasonKey = media.season
                    episodeNo = incomingEp
                    episodeTitle = media.episodeTitle
                    movieTitle = media.episodeTitle.ifBlank { media.title }
                    serverNames = media.serverNames.ifEmpty { media.serverUrls.indices.map { "Server ${it + 1}" } }
                    serverUrls = media.serverUrls
                    serverReferers = media.serverUrls.map { "" }
                    serverIndex = media.serverIndex.coerceIn(0, serverUrls.lastIndex)
                    if (diffLink) {
                        episodeUrls = emptyList()
                        episodeTitles = emptyList()
                        episodeNumbers = emptyList()
                        episodeIndex = 0
                        episodeUrl = ""
                    } else if (episodeUrls.isNotEmpty()) {
                        val matchIdx = episodeUrls.indices.firstOrNull { i ->
                            (incomingEp > 0 && episodeNumbers.getOrNull(i) == incomingEp) ||
                                (media.episodeTitle.isNotBlank() && episodeTitles.getOrNull(i) == media.episodeTitle)
                        }
                        if (matchIdx != null) {
                            episodeIndex = matchIdx
                            episodeUrl = episodeUrls[matchIdx]
                        }
                    }
                    DohNetwork.prefetchUrls(serverUrls)
                    syncEpisodeButtons()
                    ensureNobarEpisodeQueue()
                    loadActiveServer()
                    return
                }
                Lk21Client.executor.execute {
                    val detail = try { Lk21Client.fetchDetail(media.link) } catch (_: Throwable) { null } ?: return@execute
                    val players = mutableListOf<PlayerServer>()
                    var epTitle = media.episodeTitle
                    var epNo = incomingEp
                    var epUrl = ""
                    var seasonEps: List<EpisodeItem> = emptyList()
                    var targetIdx = 0
                    if (detail.isSeries && detail.seasons.isNotEmpty()) {
                        val eps = detail.seasons.entries.firstOrNull { (k, _) ->
                            media.season.isBlank() || k.contains(media.season, true)
                        }?.value ?: detail.seasons.values.first()
                        seasonEps = eps
                        val foundIdx = eps.indexOfFirst {
                            (incomingEp > 0 && it.episodeNo == incomingEp) ||
                                (media.episodeTitle.isNotBlank() && it.title == media.episodeTitle)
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
                    handler.post {
                        if (isFinishing || isDestroyed || players.isEmpty()) return@post
                        loadGeneration++
                        triedServerIndices.clear()
                        notFoundServerIndices.clear()
                        releaseNativePlayer()
                        hasControllableVideo = false
                        isVideoPlaying = false
                        mediaLink = media.link
                        mediaTitle = detail.title.ifBlank { media.title }
                        mediaThumb = detail.poster ?: media.poster
                        isSeries = detail.isSeries
                        seasonKey = media.season
                        episodeNo = epNo
                        episodeTitle = epTitle
                        episodeUrl = epUrl
                        episodeUrls = seasonEps.map { it.url }
                        episodeTitles = seasonEps.map { it.title }
                        episodeNumbers = seasonEps.map { it.episodeNo }
                        episodeIndex = targetIdx
                        movieTitle = epTitle.ifBlank { mediaTitle }
                        serverNames = players.map { it.name }
                        serverUrls = players.map { it.embedUrl }
                        serverReferers = players.map { it.referer }
                        serverIndex = media.serverIndex.coerceIn(0, serverUrls.lastIndex)
                        DohNetwork.prefetchUrls(serverUrls)
                        syncEpisodeButtons()
                        loadActiveServer()
                    }
                }
                return
            }
        }
        isApplyingRemoteSync = true
        try {
            val ep = exoPlayer
            var corrected = false
            if (nativeActive && ep != null) {
                val cur = ep.currentPosition.coerceAtLeast(0L)
                val signedDriftMs = targetPosMs - cur // + = behind host, - = ahead of host
                val absDriftMs = kotlin.math.abs(signedDriftMs)
                val nowMs = System.currentTimeMillis()
                val baseSpeed = speeds[speedIndex]

                if (action == "seek") {
                    ep.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                    ep.seekTo(targetPosMs)
                    currentPosMs = targetPosMs
                    lastAutoNobarSeekAt = nowMs
                    resetNobarSpeed()
                    corrected = true
                } else if (action == "state" && playing && !hostIsBuffering && !isBuffering) {
                    when {
                        absDriftMs <= 350L -> {
                            resetNobarSpeed()
                        }
                        absDriftMs <= 2800L -> {
                            // Smooth speed catch-up: zero seek, zero rebuffer stutter!
                            val factor = when {
                                signedDriftMs > 1400L -> 1.10f
                                signedDriftMs > 0L -> 1.06f
                                signedDriftMs < -1400L -> 0.90f
                                else -> 0.94f
                            }
                            ep.setPlaybackSpeed((baseSpeed * factor).coerceIn(0.5f, 2.2f))
                            nobarSpeedAdjusted = true
                        }
                        nowMs - lastAutoNobarSeekAt >= 4000L -> {
                            // Hard resync with 4s cooldown to prevent seek->rebuffer->seek loop
                            ep.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                            ep.seekTo(targetPosMs)
                            currentPosMs = targetPosMs
                            lastAutoNobarSeekAt = nowMs
                            resetNobarSpeed()
                            corrected = true
                        }
                    }
                } else if (absDriftMs > NobarClient.DRIFT_TOLERANCE_MS && (action == "play" || action == "pause" || nowMs - lastAutoNobarSeekAt >= 4000L)) {
                    ep.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
                    ep.seekTo(targetPosMs)
                    currentPosMs = targetPosMs
                    lastAutoNobarSeekAt = nowMs
                    resetNobarSpeed()
                    corrected = true
                }

                if (playing) guestPausedForHostBuffer = false
                if (ep.playWhenReady != playing && !hostIsBuffering) {
                    ep.playWhenReady = playing
                    corrected = true
                }
                if (!hostIsBuffering) {
                    isVideoPlaying = playing
                    updateStateUi(playing)
                }
            } else {
                // Player isn't ready yet: save pending sync so STATE_READY applies exact state
                pendingNobarSync = PendingNobarSync(playing, targetPosMs, System.currentTimeMillis())
                resumePositionMs = targetPosMs
                pendingResumeSeek = targetPosMs > 1000L
                if (hasControllableVideo && webView != null) {
                    val drift = kotlin.math.abs(currentPosMs - targetPosMs)
                    if (action != "state" || drift > NobarClient.DRIFT_TOLERANCE_MS || isVideoPlaying != playing) {
                        corrected = true
                        webView?.evaluateJavascript(
                            AdBlockFilter.seekToExactJs(targetPosMs / 1000.0, preservePlay = playing),
                            null
                        )
                    }
                }
            }
            if (action == "state") {
                if (corrected) showPill("Sinkron ulang ke host (${fmtTime(targetPosMs)})")
            } else {
                val verb = when (action) {
                    "play" -> "Memutar"
                    "pause" -> "Menjeda"
                    "seek" -> "Geser ke ${fmtTime(targetPosMs)}"
                    "change_media" -> "Ganti tontonan"
                    else -> "Sinkron"
                }
                showPill("$byName: $verb")
            }
        } finally {
            handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
        }
    }

    private fun registerNetworkReconnectCallback() {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            connectivityManager = cm
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    handler.post {
                        if (isFinishing || isDestroyed) return@post
                        val activeCaps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (_: Throwable) { null }
                        val stillOnline = activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                        if (!stillOnline) {
                            val saved = maxOf(currentPosMs, resumePositionMs)
                            if (saved > 10_000L) {
                                resumePositionMs = saved
                                pendingResumeSeek = true
                                resumeSeekAttempts = 0
                                if (rememberResumeOn && mediaLink.isNotBlank()) {
                                    WatchHistoryStore.updateProgress(this@PlayerActivity, mediaLink, saved, currentDurMs)
                                }
                            }
                            networkLostWhilePlaying = true
                            handler.removeCallbacks(reconnectRun)
                            if (::startupStatusTv.isInitialized) {
                                startupStatusTv.text = "Koneksi terputus — menunggu jaringan kembali…"
                            }
                            showPill("Koneksi terputus — menunggu jaringan…")
                        }
                    }
                }

                override fun onAvailable(network: Network) {
                    handler.post {
                        nobarOverlay?.session?.reconnectNow()
                        NobarLobbyManager.reconnectIfNeeded()
                        if (isFinishing || isDestroyed || !networkLostWhilePlaying) return@post
                        handler.removeCallbacks(reconnectRun)
                        handler.postDelayed(reconnectRun, 700L)
                    }
                }
            }
            networkCallback = cb
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
        } catch (_: Throwable) {}
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    private fun autoLandscapeInit() {
        if (!UiStyle.isTv(this) && AppSettings.autoLandscapeOnPlay(this)) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            isLandscape = true
        } else if (!UiStyle.isTv(this)) {
            isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
    }

    private fun initGestures() {
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (hasControllableVideo && !webTouchPassthrough) {
                    if (osdOverlay.visibility == View.VISIBLE) {
                        hideOsdNow()
                    } else {
                        showOsd()
                    }
                    return true
                }
                if (topRightRow.visibility == View.VISIBLE) {
                    handler.removeCallbacks(hidePrePlayChrome)
                    hidePrePlayChrome.run()
                } else {
                    showPrePlayChrome(3800L)
                }
                return false
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                doubleTapConsumed = true
                val w = root.width.toFloat().coerceAtLeast(1f)
                val x = e.x
                val now = SystemClock.uptimeMillis()
                when {
                    x < w * 0.28f -> {
                        sideSeekAccumSec = if (!lastSideRight && now - lastSideTapAt < 800L) {
                            sideSeekAccumSec + seekStepSec
                        } else seekStepSec
                        lastSideRight = false
                        lastSideTapAt = now
                        performSeekDelta(-seekStepSec, showSide = true, isRight = false, accumSec = sideSeekAccumSec)
                    }
                    x > w * 0.72f -> {
                        sideSeekAccumSec = if (lastSideRight && now - lastSideTapAt < 800L) {
                            sideSeekAccumSec + seekStepSec
                        } else seekStepSec
                        lastSideRight = true
                        lastSideTapAt = now
                        performSeekDelta(seekStepSec, showSide = true, isRight = true, accumSec = sideSeekAccumSec)
                    }
                    else -> {
                        if (doubleTapPauseOn) {
                            togglePlayPause()
                        }
                    }
                }
                return true
            }
        })
    }

    private fun performSeekDelta(deltaSec: Int, showSide: Boolean, isRight: Boolean, accumSec: Int) {
        if (!isApplyingRemoteSync && isNobarLockedForGuest()) {
            showPill("Mode Host saja — hanya host yang bisa kontrol")
            return
        }
        val ep = exoPlayer
        if (nativeActive && ep != null) {
            val dur = ep.duration.coerceAtLeast(0L)
            val maxPos = if (dur > 1000L) dur - 1000L else Long.MAX_VALUE
            val target = (ep.currentPosition + deltaSec * 1000L).coerceIn(0L, maxPos)
            ep.seekTo(target)
            currentPosMs = target
            if (dur > 0L) {
                currentDurMs = dur
                osdSeekBar.max = dur.toInt()
                osdSeekBar.progress = target.toInt()
                osdTimeView.text = "${fmtTime(target)} / ${fmtTime(dur)}"
            }
            if (showSide) hudOverlay.showSideSeek(isRight, accumSec)
            else hudOverlay.showCenterAction(if (deltaSec >= 0) "+${deltaSec}s" else "${deltaSec}s")
            if (!isApplyingRemoteSync) nobarOverlay?.sendSync("seek", ep.playWhenReady, target)
            return
        }
        if (currentDurMs > 0L) {
            val deltaMs = deltaSec * 1000L
            val maxPos = if (currentDurMs > 1000L) currentDurMs - 1000L else Long.MAX_VALUE
            currentPosMs = (currentPosMs + deltaMs).coerceIn(0L, maxPos)
            osdSeekBar.max = currentDurMs.toInt()
            osdSeekBar.progress = currentPosMs.toInt()
            osdTimeView.text = "${fmtTime(currentPosMs)} / ${fmtTime(currentDurMs)}"
        }
        webView?.evaluateJavascript(AdBlockFilter.seekVideoJs(deltaSec), null)
        if (showSide) {
            hudOverlay.showSideSeek(isRight, accumSec)
        } else {
            hudOverlay.showCenterAction(if (deltaSec >= 0) "+${deltaSec}s" else "${deltaSec}s")
        }
        if (!isApplyingRemoteSync) {
            nobarOverlay?.sendSync("seek", isVideoPlaying, currentPosMs.coerceAtLeast(0L))
        }
    }

    private fun togglePlayPause() {
        if (!isApplyingRemoteSync && isNobarLockedForGuest()) {
            showPill("Mode Host saja — hanya host yang bisa kontrol")
            return
        }
        val ep = exoPlayer
        if (nativeActive && ep != null) {
            val pos = ep.currentPosition.coerceAtLeast(0L)
            if (ep.playWhenReady) {
                ep.pause()
                isVideoPlaying = false
                updateStateUi(playing = false)
                if (hasControllableVideo && !webTouchPassthrough) showOsd()
                if (!isApplyingRemoteSync) nobarOverlay?.sendSync("pause", false, pos)
            } else {
                ep.play()
                isVideoPlaying = true
                updateStateUi(playing = true)
                if (osdOverlay.visibility == View.VISIBLE) showOsd()
                if (!isApplyingRemoteSync) nobarOverlay?.sendSync("play", true, pos)
            }
            return
        }
        webView?.evaluateJavascript(AdBlockFilter.TOGGLE_PLAY_JS) { raw ->
            val state = decodeJsString(raw)
            when (state) {
                "PLAYING" -> {
                    isVideoPlaying = true
                    updateStateUi(playing = true)
                    if (osdOverlay.visibility == View.VISIBLE) showOsd()
                    if (!isApplyingRemoteSync) nobarOverlay?.sendSync("play", true, currentPosMs.coerceAtLeast(0L))
                }
                "PAUSED" -> {
                    isVideoPlaying = false
                    updateStateUi(playing = false)
                    if (hasControllableVideo && !webTouchPassthrough) showOsd()
                    if (!isApplyingRemoteSync) nobarOverlay?.sendSync("pause", false, currentPosMs.coerceAtLeast(0L))
                }
            }
        }
    }

    private fun applyImmersiveMode() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }

    private fun buildViews() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        cursor = CursorOverlayView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP)
        }

        bufferingSpinner = ProgressBar(this, null, android.R.attr.progressBarStyleLarge).apply {
            isIndeterminate = true
            isClickable = false
            isFocusable = false
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(UiStyle.ACCENT))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
        }

        pillView = TextView(this).apply {
            setTextColor(Color.parseColor(UiStyle.INK))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@PlayerActivity, bold = true)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = UiStyle.roundedBox(this@PlayerActivity, "#E60A0A0B", UiStyle.ACCENT, 99, 1)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                topMargin = dp(14)
                marginStart = dp(60)
            }
        }

        hudOverlay = PlayerHudOverlay(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Legacy web-touch chrome — stays HIDDEN during normal Netflix-style playback!
        topBackBtn = UiStyle.circleIconButton(
            this,
            R.drawable.ic_back,
            fillHex = "#CC141416",
            strokeHex = UiStyle.BORDER,
            tintHex = UiStyle.INK,
            sizeDp = 38,
            iconSizeDp = 19
        ) { finish() }.apply {
            isFocusable = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.TOP or Gravity.START).apply {
                topMargin = dp(14)
                marginStart = dp(14)
            }
        }

        topRightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dp(14)
                marginEnd = dp(14)
            }
        }

        exitWebTouchChip = UiStyle.iconPillButton(
            this, R.drawable.ic_sliders, "OSD Mode",
            UiStyle.ACCENT, UiStyle.ACCENT, UiStyle.ACCENT_INK,
            iconSizeDp = 13, radiusDp = 99, padH = 12, padV = 6, textSizeSp = 11.5f, mono = true
        ) { setWebTouchMode(false) }.apply {
            isFocusable = true
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }

        controlsChip = UiStyle.iconPillButton(
            this, R.drawable.ic_sliders, "Controls",
            "#CC141416", UiStyle.BORDER, UiStyle.INK,
            iconSizeDp = 14, radiusDp = 99, padH = 12, padV = 6, textSizeSp = 11.5f, mono = true
        ) { toggleQuickBar(quickBarScroll.visibility != View.VISIBLE) }.apply {
            isFocusable = true
        }

        topRightRow.addView(exitWebTouchChip)
        topRightRow.addView(controlsChip)

        quickBarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            background = UiStyle.roundedBox(this@PlayerActivity, "#F20A0A0B", UiStyle.BORDER, 12, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(14)
                marginStart = dp(12)
                marginEnd = dp(12)
            }
        }
        quickBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickBarScroll.addView(quickBar)
        rebuildQuickBar()

        buildOsdOverlay()
        buildNextEpisodeCard()
        buildStartupCurtain()

        // WebView is created lazily ONLY when a non-native server actually needs it!
        val pv = PlayerView(this).apply {
            useController = false
            setBackgroundColor(Color.BLACK)
            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        nativePlayerView = pv
        root.addView(pv)
        root.addView(fullscreenContainer)
        root.addView(cursor)
        root.addView(progressBar)
        root.addView(bufferingSpinner)
        root.addView(pillView)
        root.addView(topBackBtn)
        root.addView(topRightRow)
        root.addView(quickBarScroll)
        root.addView(startupCurtain)
        root.addView(osdOverlay)
        root.addView(nextEpCard)
        root.addView(hudOverlay)
        setContentView(root)

        UiStyle.applyCutoutMargins(pillView, dp(60), dp(14), 0, 0)
        UiStyle.applyCutoutMargins(topBackBtn, dp(14), dp(14), 0, 0)
        UiStyle.applyCutoutMargins(topRightRow, 0, dp(14), dp(14), 0)
        UiStyle.applyCutoutMargins(quickBarScroll, dp(12), dp(14), dp(12), 0)
        UiStyle.applySafeInsets(this, osdOverlay, 0, 0, 0, 0)
    }

    private fun buildOsdOverlay() {
        osdOverlay = FrameLayout(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Authentic Netflix Top Bar: subtle gradient, clean back arrow, "Anda menonton" + bold Inter title
        osdTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(28), dp(22), dp(28), dp(36))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#E6000000"), Color.parseColor("#66000000"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val osdBack = FrameLayout(this).apply {
            val sz = dp(44)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(14) }
            addView(ImageView(this@PlayerActivity).apply {
                setImageResource(R.drawable.ic_back)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
            })
            setOnClickListener { NetflixMotion.bounceClick(this) { finish() } }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(this@PlayerActivity, "#00000000", "#00000000", 99, 0),
                UiStyle.roundedBox(this@PlayerActivity, "#33FFFFFF", "#FFFFFF", 99, 2),
                scale = 1.08f
            )
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = if (isSeries && episodeNo > 0) {
                "ANDA MENONTON  ·  ${if (seasonKey.isNotBlank()) "SEASON $seasonKey " else ""}EPISODE $episodeNo"
            } else {
                "ANDA MENONTON"
            }
            setTextColor(Color.parseColor("#B3B3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 600)
            letterSpacing = 0.08f
        })
        osdTitleView = TextView(this).apply {
            text = if (isSeries && mediaTitle.isNotBlank()) mediaTitle else movieTitle
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 700)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(12f, 0f, 3f, Color.BLACK)
        }
        titleCol.addView(osdTitleView)

        // Subtle top-right Netflix wordmark
        val miniLogo = NetflixMotion.buildNetflixWordmark(this, 20).apply {
            alpha = 0.85f
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(16)
        }

        osdTopBar.addView(osdBack)
        osdTopBar.addView(titleCol)
        osdTopBar.addView(miniLogo)

        // Clean Netflix Center Transport: -10s, huge Play/Pause ring, +10s
        osdCenterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        val rwBtn = FrameLayout(this).apply {
            val sz = dp(58)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(40) }
            addView(ImageView(this@PlayerActivity).apply {
                setImageResource(R.drawable.ic_rewind)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            })
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    performSeekDelta(-seekStepSec, showSide = true, isRight = false, accumSec = seekStepSec)
                    showOsd()
                }
            }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(this@PlayerActivity, "#40000000", "#55FFFFFF", 99, 1),
                UiStyle.roundedBox(this@PlayerActivity, "#70000000", "#FFFFFF", 99, 3),
                scale = 1.12f
            )
        }

        osdPlayPauseBtn = FrameLayout(this).apply {
            isFocusable = true
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(dp(78), dp(78))
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    togglePlayPause()
                    showOsd()
                }
            }
        }
        osdPlayPauseIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_pause)
            setColorFilter(Color.WHITE)
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
        }
        osdPlayPauseBtn.addView(osdPlayPauseIcon)
        NetflixMotion.attachTvFocus(
            osdPlayPauseBtn,
            UiStyle.roundedBox(this, "#66000000", "#CCFFFFFF", 99, 2),
            UiStyle.roundedBox(this, "#CC141416", "#E50914", 99, 3),
            scale = 1.12f
        )

        val ffBtn = FrameLayout(this).apply {
            val sz = dp(58)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = dp(40) }
            addView(ImageView(this@PlayerActivity).apply {
                setImageResource(R.drawable.ic_fast_forward)
                setColorFilter(Color.WHITE)
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            })
            setOnClickListener {
                NetflixMotion.bounceClick(this) {
                    performSeekDelta(seekStepSec, showSide = true, isRight = true, accumSec = seekStepSec)
                    showOsd()
                }
            }
            NetflixMotion.attachTvFocus(
                this,
                UiStyle.roundedBox(this@PlayerActivity, "#40000000", "#55FFFFFF", 99, 1),
                UiStyle.roundedBox(this@PlayerActivity, "#70000000", "#FFFFFF", 99, 3),
                scale = 1.12f
            )
        }

        osdCenterRow.addView(rwBtn)
        osdCenterRow.addView(osdPlayPauseBtn)
        osdCenterRow.addView(ffBtn)

        // Authentic Netflix Bottom Scrubber + Clean Controls Bar
        osdBottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(38), dp(28), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.parseColor("#F2000000"), Color.parseColor("#99000000"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        }

        val scrubRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        osdSeekBar = SeekBar(this).apply {
            isFocusable = true
            isFocusableInTouchMode = false
            splitTrack = false
            minimumHeight = dp(32)
            progressDrawable = getDrawable(R.drawable.seekbar_mirunema_progress)
            thumb = getDrawable(R.drawable.seekbar_mirunema_thumb)
            setPadding(dp(10), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnFocusChangeListener { v, hasFocus ->
                v.background = if (hasFocus) {
                    UiStyle.roundedBox(this@PlayerActivity, "#26FFFFFF", "#FFFFFF", 99, 2)
                } else null
                v.setPadding(dp(10), dp(10), dp(12), dp(10))
                v.animate().scaleY(if (hasFocus) 1.25f else 1f).setDuration(120L).start()
                if (hasFocus) {
                    handler.removeCallbacks(hideOsd)
                    handler.postDelayed(hideOsd, 7000L)
                }
            }
            setOnKeyListener { _, keyCode, event ->
                if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        if (isNobarLockedForGuest()) {
                            showPill("🔒 Mode Host saja — garis waktu dikunci")
                            return@setOnKeyListener true
                        }
                        performSeekDelta(-seekStepSec, showSide = true, isRight = false, accumSec = seekStepSec)
                        val dur = if (currentDurMs > 0L) currentDurMs else max.toLong()
                        val next = (currentPosMs - seekStepSec * 1000L).coerceAtLeast(0L)
                        if (dur > 0L) {
                            max = dur.toInt()
                            progress = next.toInt().coerceIn(0, dur.toInt())
                            osdTimeView.text = "${fmtTime(next)} / ${fmtTime(dur)}"
                        }
                        showOsd()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        if (isNobarLockedForGuest()) {
                            showPill("🔒 Mode Host saja — garis waktu dikunci")
                            return@setOnKeyListener true
                        }
                        performSeekDelta(seekStepSec, showSide = true, isRight = true, accumSec = seekStepSec)
                        val dur = if (currentDurMs > 0L) currentDurMs else max.toLong()
                        val next = if (dur > 0L) (currentPosMs + seekStepSec * 1000L).coerceAtMost(dur) else currentPosMs + seekStepSec * 1000L
                        if (dur > 0L) {
                            max = dur.toInt()
                            progress = next.toInt().coerceIn(0, dur.toInt())
                            osdTimeView.text = "${fmtTime(next)} / ${fmtTime(dur)}"
                        }
                        showOsd()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (isNobarLockedForGuest()) {
                            showPill("🔒 Mode Host saja — hanya host yang bisa kontrol")
                            return@setOnKeyListener true
                        }
                        togglePlayPause()
                        showOsd()
                        true
                    }
                    else -> false
                }
            }
            setOnTouchListener { _, ev ->
                if (isNobarLockedForGuest()) {
                    if (ev.action == MotionEvent.ACTION_UP) showPill("🔒 Garis waktu dikunci (Host saja)")
                    true
                } else false
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !isNobarLockedForGuest()) {
                        val dur = (sb?.max ?: 0).toLong()
                        osdTimeView.text = "${fmtTime(progress.toLong())} / ${fmtTime(dur)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    if (isNobarLockedForGuest()) {
                        showPill("🔒 Garis waktu dikunci (Host saja)")
                        return
                    }
                    userSeeking = true
                    handler.removeCallbacks(hideOsd)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (isNobarLockedForGuest()) {
                        sb?.progress = currentPosMs.toInt()
                        showPill("🔒 Garis waktu dikunci (Host saja)")
                        return
                    }
                    userSeeking = false
                    val posMs = (sb?.progress ?: 0).toLong()
                    currentPosMs = posMs
                    val ep = exoPlayer
                    if (nativeActive && ep != null) {
                        ep.seekTo(posMs)
                        ep.playWhenReady = true
                        if (!isApplyingRemoteSync) nobarOverlay?.sendSync("seek", true, posMs)
                    } else {
                        webView?.evaluateJavascript(
                            AdBlockFilter.seekToExactJs(posMs / 1000.0, preservePlay = true),
                            null
                        )
                        if (!isApplyingRemoteSync) nobarOverlay?.sendSync("seek", true, posMs)
                    }
                    showOsd()
                }
            })
        }

        osdTimeView = TextView(this).apply {
            text = "00:00 / 00:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 600)
            setPadding(dp(8), 0, 0, 0)
        }

        scrubRow.addView(osdSeekBar)
        scrubRow.addView(osdTimeView)

        // Bottom control row: state left | clean borderless actions right
        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        osdStateDot = View(this).apply {
            background = UiStyle.roundedBox(this@PlayerActivity, "#E50914", "#E50914", 99, 0)
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) }
        }
        osdStateText = TextView(this).apply {
            text = "Playing · ${speeds[speedIndex]}x"
            setTextColor(Color.parseColor("#D4D4D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 600)
        }
        ctrlRow.addView(osdStateDot)
        ctrlRow.addView(osdStateText)

        ctrlRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })

        fun netflixAction(iconRes: Int?, label: String, onClick: () -> Unit): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(4) }
                if (iconRes != null) {
                    addView(ImageView(this@PlayerActivity).apply {
                        setImageResource(iconRes)
                        setColorFilter(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
                    })
                }
                addView(TextView(this@PlayerActivity).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = UiStyle.fontBody(this@PlayerActivity, 600)
                })
                setOnClickListener { NetflixMotion.bounceClick(this, onClick) }
                NetflixMotion.attachTvFocus(
                    this,
                    UiStyle.roundedBox(this@PlayerActivity, "#00000000", "#00000000", 6, 0),
                    UiStyle.roundedBox(this@PlayerActivity, "#2EFFFFFF", "#FFFFFF", 6, 2),
                    scale = 1.06f
                )
            }
        }

        osdPrevBtn = netflixAction(R.drawable.ic_skip_prev, "Prev Ep") {
            if (isNobarLockedForGuest()) {
                showPill("🔒 Hanya host yang bisa ganti episode")
            } else if (episodeIndex > 0) switchEpisode(episodeIndex - 1)
        }
        osdNextBtn = netflixAction(R.drawable.ic_skip_next, "Next Ep") {
            if (isNobarLockedForGuest()) {
                showPill("🔒 Hanya host yang bisa ganti episode")
            } else if (episodeIndex < episodeUrls.lastIndex) switchEpisode(episodeIndex + 1)
        }
        val chatActionBtn = netflixAction(null, "Chat") {
            hideOsdNow()
            nobarOverlay?.openDrawer()
        }.apply {
            visibility = if (nobarOverlay != null) View.VISIBLE else View.GONE
        }
        osdChatBtn = chatActionBtn
        osdSpeedBtn = netflixAction(null, "${speeds[speedIndex]}x") {
            cycleSpeed()
            showOsd()
        }
        osdSpeedText = osdSpeedBtn.getChildAt(0) as TextView

        val osdQualityBtn = netflixAction(R.drawable.ic_sliders, "Quality") {
            openQualitySelector()
            showOsd()
        }
        val osdServerBtn = netflixAction(null, "Server") {
            showServerPickerDialog()
        }.apply {
            visibility = if (serverNames.size > 1) View.VISIBLE else View.GONE
        }
        val osdWebTouchBtn = netflixAction(null, "CC/Touch") {
            setWebTouchMode(true)
        }.apply {
            visibility = if (UiStyle.isTv(this@PlayerActivity)) View.GONE else View.VISIBLE
        }
        val osdPipBtn = netflixAction(R.drawable.ic_pip, "PiP") {
            enterPipMode()
        }.apply {
            visibility = if (UiStyle.isTv(this@PlayerActivity)) View.GONE else View.VISIBLE
        }
        val osdRotateBtn = netflixAction(R.drawable.ic_rotate, "Rotate") {
            toggleOrientation()
        }.apply {
            visibility = if (UiStyle.isTv(this@PlayerActivity)) View.GONE else View.VISIBLE
        }

        ctrlRow.addView(osdPrevBtn)
        ctrlRow.addView(osdNextBtn)
        ctrlRow.addView(chatActionBtn)
        ctrlRow.addView(osdSpeedBtn)
        ctrlRow.addView(osdQualityBtn)
        ctrlRow.addView(osdServerBtn)
        ctrlRow.addView(osdWebTouchBtn)
        ctrlRow.addView(osdPipBtn)
        ctrlRow.addView(osdRotateBtn)
        syncEpisodeButtons()

        osdBottomBar.addView(scrubRow)
        osdBottomBar.addView(ctrlRow)

        osdOverlay.addView(osdTopBar)
        osdOverlay.addView(osdCenterRow)
        osdOverlay.addView(osdBottomBar)
    }

    private fun buildNextEpisodeCard() {
        nextEpCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = UiStyle.roundedBox(this@PlayerActivity, "#EE141416", UiStyle.BORDER, 12, 1)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            ).apply {
                bottomMargin = dp(90)
                marginEnd = dp(24)
            }
        }
        nextEpLabel = TextView(this).apply {
            text = "Next Episode in 5s"
            setTextColor(Color.parseColor(UiStyle.ACCENT_BRIGHT))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = UiStyle.fontMono(this@PlayerActivity, bold = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val nextActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val cancelNextBtn = UiStyle.iconPillButton(
            this, null, "Cancel",
            UiStyle.SURFACE_2, UiStyle.BORDER, UiStyle.INK_2,
            radiusDp = 7, padH = 12, padV = 6, textSizeSp = 11.5f
        ) {
            nextEpCancelled = true
            nextEpShowing = false
            handler.removeCallbacks(nextEpTick)
            nextEpCard.visibility = View.GONE
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        val playNextBtn = UiStyle.iconPillButton(
            this, R.drawable.ic_play, "Play Now",
            UiStyle.ACCENT, UiStyle.ACCENT, UiStyle.ACCENT_INK,
            iconSizeDp = 13, radiusDp = 7, padH = 12, padV = 6, textSizeSp = 11.5f
        ) {
            nextEpShowing = false
            nextEpCard.visibility = View.GONE
            switchEpisode(episodeIndex + 1)
        }
        nextActions.addView(cancelNextBtn)
        nextActions.addView(playNextBtn)
        nextEpCard.addView(nextEpLabel)
        nextEpCard.addView(nextActions)
    }

    private fun syncEpisodeButtons() {
        val osdTitleText = if (isSeries && mediaTitle.isNotBlank()) mediaTitle else movieTitle
        osdTitleView.text = osdTitleText
        osdPrevBtn.visibility = if (episodeUrls.isNotEmpty() && episodeIndex > 0) View.VISIBLE else View.GONE
        osdNextBtn.visibility = if (episodeUrls.isNotEmpty() && episodeIndex < episodeUrls.lastIndex) View.VISIBLE else View.GONE
    }

    private fun loadActiveServer() {
        val url = serverUrls.getOrNull(serverIndex) ?: return
        val ref = serverReferers.getOrNull(serverIndex) ?: "https://videonode.de/"
        val serverName = serverNames.getOrNull(serverIndex) ?: "Server"
        allowedBaseDomain = AdBlockFilter.baseDomain(url)
        val safeUrlInfo = try {
            val u = java.net.URI(url)
            "${u.host.orEmpty()}${u.path.orEmpty().take(36)}"
        } catch (_: Throwable) { url.take(48) }
        val serverSummary = if (triedServerIndices.isEmpty()) {
            serverNames.indices.joinToString(" | ") { idx ->
                val h = try { java.net.URI(serverUrls.getOrNull(idx).orEmpty()).host.orEmpty() } catch (_: Throwable) { "?" }
                "[$idx]${serverNames.getOrNull(idx)}=$h"
            }
        } else ""
        if (serverSummary.isNotEmpty()) {
            android.util.Log.d("NontoninPlayer", "Servers: $serverSummary")
        }
        android.util.Log.d("NontoninPlayer", "Load idx=$serverIndex srv='$serverName' target=$safeUrlInfo")

        hasControllableVideo = false
        webTouchPassthrough = false
        captchaActive = false
        currentCaptchaType = ""
        lastCaptchaCheckAt = 0L
        loadStartedAt = System.currentTimeMillis()
        notFoundStreak = 0
        isVideoPlaying = false
        isBuffering = false
        stallHintShown = false
        bufferingSpinner.visibility = View.GONE
        currentPosMs = 0L
        currentDurMs = 0L
        autoStartAttempts = 0
        readyFrameStreak = 0
        loadGeneration++
        nextEpShowing = false
        nextEpCancelled = false
        handler.removeCallbacks(autoStartRetry)
        handler.removeCallbacks(nextEpTick)
        nextEpCard.visibility = View.GONE
        hideOsdNow()
        exitWebTouchChip.visibility = View.GONE
        syncEpisodeButtons()
        saveWatchRecord(resumePositionMs, 0L)

        // Wrap supported embed hosts (CAST/P2P/HYDRAX/StreamWish/VidHide/Filemoon/Dood/VOE/etc.)
        // inside a clean pre-black iframe so document.referrer is populated and MIRUNEMA OSD works.
        val effectiveRef = MirrorSupport.preferredReferer(url, ref)
        val isDirect = MirrorSupport.isDirectMediaUrl(url)
        val isHydrax = MirrorSupport.isHydraxServer(serverName, url)
        val isMega = MegaExtractor.isMegaUrl(url)
        val isBlogger = BloggerExtractor.isBloggerUrl(url)
        val isAnimeDirect = AnimeDirectExtractor.canExtract(url) || StreamtapeVoeExtractor.canExtract(url) || PackedJsExtractor.canExtract(url)
        val isNativeOnly = isHydrax || isMega || isBlogger
        val cachedSniff = sniffCache[url]?.takeIf { it.expiresAt > System.currentTimeMillis() }
        val needsWrapper = !isDirect && !isNativeOnly && !isAnimeDirect && cachedSniff == null && MirrorSupport.needsIframeWrapper(serverName, url, effectiveRef)
        usingIframeWrapper = needsWrapper
        triedServerIndices.add(serverIndex)
        triedVariantUrls.clear()
        lastLoggedVideoRes = ""
        releaseNativePlayer()
        sniffedForGen = -1
        sniffedIsMaster = false
        directApiAttemptedForGen = -1
        directFallbackDoneForGen = -1
        nativeReconnectRetries = 0
        lastNativeEmbedKey = url
        webView?.visibility = if (isNativeOnly) View.GONE else View.VISIBLE

        if (isDirect) {
            val headers = LinkedHashMap<String, String>()
            headers["Referer"] = effectiveRef
            headers["User-Agent"] = DESKTOP_UA
            if (AndroidWebCookies.active) {
                try {
                    val ck = CookieManager.getInstance().getCookie(url)
                    if (!ck.isNullOrBlank()) headers["Cookie"] = ck
                } catch (_: Throwable) {}
            }
            prepareNativePlayerSurface()
            switchToNativePlayer(url, headers, loadGeneration)
            return
        } else if (cachedSniff != null) {
            prepareNativePlayerSurface()
            switchToNativePlayer(
                cachedSniff.streamUrl,
                cachedSniff.headers,
                loadGeneration,
                cachedSniff.variants,
                cachedSniff.subtitles,
                cachedSniff.r2Specs,
                cachedSniff.mimeType
            )
            return
        }

        // Fast-path HTTP resolution before starting WebView:
        // - P2P (playcdn.de): /verify/{slug} returns direct .m3u8/.mp4 in ~0.45s (0% WebView!).
        // - HYDRAX (abyssplayer/abyss/short.icu): pure-HTTP player-v5 decryption -> ExoPlayer (0% WebView!).
        // - CAST (mfw09/byse): pure-HTTP /embed/playback AES-GCM when no CAPTCHA gate; else WebView + sniffer.
        // - videonode.de/iframe3: unwraps CAST (mfw09) / HYDRAX (abyssplayer) to skip iframe3 + debugger trap.
        val isPlaycdn = url.contains("playcdn", ignoreCase = true) || url.contains("/p2p/", ignoreCase = true)
        val isCast = serverName.equals("CAST", ignoreCase = true) || CastExtractor.isCastUrl(url)
        val isVideonodeIframe = url.contains("videonode.de/iframe", ignoreCase = true)
        if (isPlaycdn || isVideonodeIframe || isHydrax || isCast || isMega || isBlogger || isAnimeDirect) {
            val genSnap = loadGeneration
            if (isPlaycdn || isNativeOnly || isAnimeDirect) {
                prepareNativePlayerSurface()
            } else {
                showStartupCurtain("Menyiapkan $serverName…")
            }
            Thread {
                Lk21Client.clearBlockedFlag()
                val direct = try {
                    if (isPlaycdn || isHydrax || isCast || isVideonodeIframe || isMega || isBlogger || isAnimeDirect) {
                        Lk21Client.resolveDirectStream(url, ref)
                    } else null
                } catch (_: Throwable) { null }
                val unwrapped = if (direct == null && !isNativeOnly && isVideonodeIframe) {
                    try { Lk21Client.resolveVideonode(serverName, serverName.lowercase(), url) } catch (_: Throwable) { null }
                } else null
                val blockedUrl = if (direct == null) Lk21Client.consumeBlockedUrl() else null
                handler.post {
                    if (isFinishing || isDestroyed || genSnap != loadGeneration) return@post
                    if (direct != null) {
                        val resolveMsg = "Direct resolve OK srv=$serverName label=${direct.sourceLabel} mime=${direct.mimeType} variants=${direct.variants.size} host=${try { java.net.URI(direct.url).host } catch (_: Throwable) { "" }}"
                        android.util.Log.d("NontoninPlayer", "$resolveMsg (0% WebView)")
                        val headers = LinkedHashMap<String, String>()
                        headers["Referer"] = direct.referer
                        try {
                            val u = java.net.URI(direct.referer)
                            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) {
                                headers["Origin"] = "${u.scheme}://${u.host}"
                            }
                        } catch (_: Throwable) {}
                        headers["User-Agent"] = direct.userAgent.ifBlank { DESKTOP_UA }
                        if (AndroidWebCookies.active) {
                            try {
                                val ck = CookieManager.getInstance().getCookie(direct.url)
                                if (!ck.isNullOrBlank()) headers["Cookie"] = ck
                            } catch (_: Throwable) {}
                        }
                        sniffCache[url] = CachedSniff(
                            streamUrl = direct.url,
                            headers = headers,
                            expiresAt = System.currentTimeMillis() + SNIFF_CACHE_TTL_MS,
                            variants = direct.variants,
                            subtitles = direct.subtitles,
                            r2Specs = direct.r2Specs,
                            mimeType = direct.mimeType
                        )
                        directApiAttemptedForGen = genSnap
                        prepareNativePlayerSurface()
                        switchToNativePlayer(
                            direct.url,
                            headers,
                            genSnap,
                            direct.variants,
                            direct.subtitles,
                            direct.r2Specs,
                            direct.mimeType
                        )
                    } else if (isHydrax) {
                        if (!blockedUrl.isNullOrBlank() && cfVerifyLaunchedForGen != genSnap) {
                            cfVerifyLaunchedForGen = genSnap
                            showPill("Verifikasi Cloudflare diperlukan untuk $serverName…")
                            val intent = Intent(this, CloudflareVerifyActivity::class.java).apply {
                                putExtra(CloudflareVerifyActivity.EXTRA_URL, blockedUrl)
                            }
                            @Suppress("DEPRECATION")
                            startActivityForResult(intent, CloudflareVerifyActivity.RESULT_VERIFIED)
                        } else {
                            autoFailoverToNextServer("Hydrax stream tidak tersedia")
                        }
                    } else if (isBlogger || isMega) {
                        android.util.Log.w("NontoninPlayer", "Native-only resolve FAILED srv=$serverName url=$url")
                        autoFailoverToNextServer("$serverName tidak tersedia")
                    } else if (isAnimeDirect) {
                        android.util.Log.w("NontoninPlayer", "AnimeDirect resolve FAILED srv=$serverName url=$url")
                        // Prefer failover to another pure-ExoPlayer mirror before ever touching WebView!
                        val hasUntriedNative = serverUrls.indices.any {
                            it !in triedServerIndices && MirrorSupport.identify(serverUrls.getOrNull(it)).priority <= 1
                        }
                        if (hasUntriedNative) {
                            autoFailoverToNextServer("$serverName tidak tersedia")
                        } else {
                            val targetUrl = unwrapped?.embedUrl?.takeIf { it.isNotBlank() } ?: url
                            val targetRef = unwrapped?.referer?.takeIf { it.isNotBlank() } ?: effectiveRef
                            val wrap = MirrorSupport.needsIframeWrapper(serverName, targetUrl, targetRef)
                            loadServerIntoWebView(targetUrl, targetRef, wrap, serverName)
                        }
                    } else {
                        val targetUrl = unwrapped?.embedUrl?.takeIf { it.isNotBlank() } ?: url
                        val targetRef = unwrapped?.referer?.takeIf { it.isNotBlank() } ?: effectiveRef
                        val wrap = MirrorSupport.needsIframeWrapper(serverName, targetUrl, targetRef)
                        loadServerIntoWebView(targetUrl, targetRef, wrap, serverName)
                    }
                }
            }.start()
            return
        }

        loadServerIntoWebView(url, effectiveRef, needsWrapper, serverName)
    }

    private fun ensureWebView(): WebView {
        webView?.let { return it }
        android.util.Log.d("NontoninPlayer", "Lazy-creating WebView (non-native mirror required)")
        AndroidWebCookies.active = true
        val wv = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.BLACK)
        }
        webView = wv
        root.addView(wv, 0)
        setupWebView(wv)
        return wv
    }

    private fun loadServerIntoWebView(url: String, effectiveRef: String, needsWrapper: Boolean, serverName: String) {
        usingIframeWrapper = needsWrapper
        allowedBaseDomain = AdBlockFilter.baseDomain(url)
        ensureWebView()
        webView?.visibility = View.VISIBLE
        if (needsWrapper) {
            val safeUrl = TextUtils.htmlEncode(url)
            val wrapperHtml = """
                <!doctype html>
                <html><head>
                <meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <style>html,body,iframe{margin:0;padding:0;width:100%;height:100%;border:0;background:#000;overflow:hidden;}</style>
                <script>
                window.__mState = null;
                window.__mQualities = '';
                window.__mLoadError = false;
                window.__mPreferRestart = ${if (intent.getBooleanExtra("startOver", false)) "true" else "false"};
                window.__mSend = function(cmd, a1, a2) {
                  try {
                    var f = document.getElementById('mframe');
                    if (f && f.contentWindow) f.contentWindow.postMessage({ __mirunemaCmd: cmd, a1: a1, a2: a2 }, '*');
                  } catch(e) {}
                };
                window.addEventListener('message', function(e) {
                  var d = e && e.data;
                  if (!d || !d.__mirunema) return;
                  if (d.__mirunema === 'state') window.__mState = d;
                  else if (d.__mirunema === 'qualities') window.__mQualities = d.data || '';
                  else if (d.__mirunema === 'loadError') window.__mLoadError = true;
                });
                </script>
                </head><body>
                <iframe id="mframe" src="$safeUrl" allowfullscreen webkitallowfullscreen mozallowfullscreen allow="autoplay; fullscreen; picture-in-picture" referrerpolicy="origin"></iframe>
                </body></html>
            """.trimIndent()
            webView?.loadDataWithBaseURL(effectiveRef, wrapperHtml, "text/html", "UTF-8", null)
        } else {
            webView?.loadUrl(url, mapOf("Referer" to effectiveRef))
        }

        showStartupCurtain("Menyiapkan $serverName…")
    }

    private fun buildStartupCurtain() {
        startupCurtain = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = false
            alpha = 1f
            visibility = View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), 0, dp(28), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        col.addView(ProgressBar(this, null, android.R.attr.progressBarStyleLarge).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#E50914"))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(18) }
        })
        col.addView(TextView(this).apply {
            text = if (isSeries && mediaTitle.isNotBlank()) mediaTitle else movieTitle
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 700)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            }
        })
        startupStatusTv = TextView(this).apply {
            text = "Menyiapkan pemutaran…"
            setTextColor(Color.parseColor("#9A9AA4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(this@PlayerActivity, 500)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(18)
            }
        }
        col.addView(startupStatusTv)

        startupFallbackRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            visibility = View.VISIBLE
        }
        val backCurtainBtn = UiStyle.iconPillButton(
            this, R.drawable.ic_back, "Kembali",
            "#26262C", "#44FFFFFF", "#FFFFFF",
            iconSizeDp = 14, radiusDp = 6, padH = 14, padV = 9, textSizeSp = 12f
        ) {
            finish()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        val reloadCurtainBtn = UiStyle.iconPillButton(
            this, R.drawable.ic_restart, "Muat Ulang",
            "#26262C", "#44FFFFFF", "#FFFFFF",
            iconSizeDp = 14, radiusDp = 6, padH = 14, padV = 9, textSizeSp = 12f
        ) {
            switchServerPreservePosition(serverIndex)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        startupShowWebBtn = UiStyle.iconPillButton(
            this, R.drawable.ic_play, "Buka Layar",
            "#E50914", "#E50914", "#FFFFFF",
            iconSizeDp = 14, radiusDp = 6, padH = 14, padV = 9, textSizeSp = 12f
        ) {
            setWebTouchMode(true)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }
        val switchSrvBtn = UiStyle.iconPillButton(
            this, R.drawable.ic_sliders, "Ganti Server",
            "#26262C", "#44FFFFFF", "#FFFFFF",
            iconSizeDp = 14, radiusDp = 6, padH = 14, padV = 9, textSizeSp = 12f
        ) {
            showServerPickerDialog()
        }
        NetflixMotion.attachTvFocus(
            backCurtainBtn,
            UiStyle.roundedBox(this, "#26262C", "#44FFFFFF", 6, 1),
            UiStyle.roundedBox(this, "#3A3A44", "#FFFFFF", 6, 3),
            scale = 1.07f
        )
        NetflixMotion.attachTvFocus(
            reloadCurtainBtn,
            UiStyle.roundedBox(this, "#26262C", "#44FFFFFF", 6, 1),
            UiStyle.roundedBox(this, "#3A3A44", "#FFFFFF", 6, 3),
            scale = 1.07f
        )
        NetflixMotion.attachTvFocus(
            startupShowWebBtn,
            UiStyle.roundedBox(this, "#E50914", "#00000000", 6, 0),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 6, 3),
            scale = 1.07f
        )
        NetflixMotion.attachTvFocus(
            switchSrvBtn,
            UiStyle.roundedBox(this, "#26262C", "#44FFFFFF", 6, 1),
            UiStyle.roundedBox(this, "#3A3A44", "#FFFFFF", 6, 3),
            scale = 1.07f
        )
        startupFallbackRow.addView(backCurtainBtn)
        startupFallbackRow.addView(reloadCurtainBtn)
        startupFallbackRow.addView(startupShowWebBtn)
        if (serverNames.size > 1) startupFallbackRow.addView(switchSrvBtn)
        col.addView(startupFallbackRow)
        startupCurtain.addView(col)
    }

    private fun prepareNativePlayerSurface() {
        hideStartupCurtainImmediate()
        try {
            webView?.stopLoading()
            webView?.visibility = View.GONE
        } catch (_: Throwable) {}
        nativePlayerView?.let { pv ->
            pv.visibility = View.VISIBLE
            pv.bringToFront()
        }
        if (::osdOverlay.isInitialized) {
            osdOverlay.bringToFront()
            updateStateUi(false)
            showOsd()
        }
        if (::bufferingSpinner.isInitialized) {
            bufferingSpinner.visibility = View.VISIBLE
            bufferingSpinner.bringToFront()
        }
        if (::hudOverlay.isInitialized) hudOverlay.bringToFront()
        if (::nextEpCard.isInitialized) nextEpCard.bringToFront()
        if (::topBackBtn.isInitialized) topBackBtn.bringToFront()
        if (::topRightRow.isInitialized) topRightRow.bringToFront()
        if (::quickBarScroll.isInitialized) quickBarScroll.bringToFront()
        nobarOverlay?.bringToFront()
        if (::pillView.isInitialized) pillView.bringToFront()
    }

    private fun hideStartupCurtainImmediate() {
        if (!::startupCurtain.isInitialized) return
        handler.removeCallbacks(startupFallbackRun)
        startupCurtain.animate().cancel()
        startupCurtain.alpha = 0f
        startupCurtain.visibility = View.GONE
        startupFallbackRow.visibility = View.GONE
    }

    private fun showStartupCurtain(status: String) {
        if (!::startupCurtain.isInitialized) return
        handler.removeCallbacks(startupFallbackRun)
        startupStatusTv.text = status
        // Keep Back / Reload / Switch Server ALWAYS clickable & focusable while waiting for stream
        startupFallbackRow.visibility = View.VISIBLE
        startupShowWebBtn.visibility = View.GONE
        startupCurtain.animate().cancel()
        startupCurtain.alpha = 1f
        startupCurtain.visibility = View.VISIBLE
        val curIsDood = MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key == "dood"
        handler.postDelayed(startupFallbackRun, if (curIsDood) 25_000L else 14_000L)
    }

    private fun hideStartupCurtain() {
        if (!::startupCurtain.isInitialized) return
        handler.removeCallbacks(startupFallbackRun)
        if (startupCurtain.visibility != View.VISIBLE) return
        startupCurtain.animate().cancel()
        startupCurtain.animate()
            .alpha(0f)
            .setDuration(300L)
            .withEndAction {
                startupCurtain.visibility = View.GONE
                startupFallbackRow.visibility = View.GONE
            }
            .start()
    }

    private fun dispatchCenterTapToWebView() {
        val wv = webView ?: return
        if (hasControllableVideo || webTouchPassthrough || isFinishing || isDestroyed) return
        if (quickBarScroll.visibility == View.VISIBLE) return
        val w = wv.width
        val h = wv.height
        if (w < 100 || h < 100) return
        val cx = w / 2f
        val cy = h / 2f
        val now = SystemClock.uptimeMillis()
        try {
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, cx, cy, 0)
            val up = MotionEvent.obtain(now, now + 45L, MotionEvent.ACTION_UP, cx, cy, 0)
            wv.dispatchTouchEvent(down)
            wv.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        } catch (_: Throwable) {}
    }

    private fun setWebTouchMode(enabled: Boolean) {
        webTouchPassthrough = enabled
        if (enabled) {
            hideStartupCurtain()
            hideOsdNow()
            webView?.evaluateJavascript(AdBlockFilter.SHOW_WEB_CONTROLS_JS, null)
            exitWebTouchChip.visibility = View.VISIBLE
            showPrePlayChrome(5000L)
            showPill("Web Touch enabled — tap OSD Mode to return")
        } else {
            exitWebTouchChip.visibility = View.GONE
            if (hasControllableVideo) {
                webView?.evaluateJavascript(AdBlockFilter.HIDE_WEB_CONTROLS_JS, null)
                hidePrePlayChromeNow()
                showOsd()
            }
        }
    }

    private fun showPrePlayChrome(delayMs: Long = 3800L) {
        if (!webTouchPassthrough) return
        handler.post {
            if (quickBarScroll.visibility == View.VISIBLE) return@post
            topBackBtn.animate().cancel()
            topBackBtn.alpha = 1f
            topBackBtn.visibility = View.VISIBLE
            topRightRow.animate().cancel()
            topRightRow.alpha = 1f
            topRightRow.visibility = View.VISIBLE
            handler.removeCallbacks(hidePrePlayChrome)
            handler.postDelayed(hidePrePlayChrome, delayMs)
        }
    }

    private fun hidePrePlayChromeNow() {
        handler.removeCallbacks(hidePrePlayChrome)
        topBackBtn.animate().cancel()
        topBackBtn.visibility = View.GONE
        topRightRow.animate().cancel()
        topRightRow.visibility = View.GONE
    }

    private fun showOsd() {
        if (!hasControllableVideo || webTouchPassthrough) {
            showPrePlayChrome(4000L)
            return
        }
        hidePrePlayChromeNow()
        osdOverlay.animate().cancel()
        osdOverlay.alpha = 1f
        osdOverlay.visibility = View.VISIBLE
        if (UiStyle.isTv(this) && osdOverlay.findFocus() == null) {
            osdCenterRow.getChildAt(1)?.requestFocus() ?: osdTopBar.getChildAt(0)?.requestFocus()
        }
        handler.removeCallbacks(hideOsd)
        handler.postDelayed(hideOsd, 6000L)
    }

    private fun hideOsdNow() {
        handler.removeCallbacks(hideOsd)
        osdOverlay.animate().cancel()
        osdOverlay.visibility = View.GONE
    }

    private fun updateStateUi(playing: Boolean) {
        val srv = serverNames.getOrNull(serverIndex) ?: "STREAM"
        val label = when {
            isBuffering && playing -> "BUFFERING"
            playing -> "PLAYING"
            else -> "PAUSED"
        }
        osdStateText.text = "$label · ${speeds[speedIndex]}x · $srv"
        osdStateDot.background = UiStyle.roundedBox(
            this,
            if (playing) UiStyle.ACCENT_BRIGHT else UiStyle.MUTED,
            if (playing) UiStyle.ACCENT_BRIGHT else UiStyle.MUTED,
            99,
            0
        )
        osdPlayPauseIcon.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
    }

    private fun isCurrentServerHydrax(): Boolean {
        val srvName = serverNames.getOrNull(serverIndex).orEmpty()
        val srvUrl = serverUrls.getOrNull(serverIndex).orEmpty()
        return MirrorSupport.isHydraxServer(srvName, srvUrl)
    }

    private fun isCurrentServerNativeOnly(): Boolean {
        val srvUrl = serverUrls.getOrNull(serverIndex).orEmpty()
        return isCurrentServerHydrax() || MegaExtractor.isMegaUrl(srvUrl) || BloggerExtractor.isBloggerUrl(srvUrl)
    }

    private fun releaseNativePlayer() {
        pendingSniffRunnable?.let { handler.removeCallbacks(it) }
        pendingSniffRunnable = null
        nativeStartupWatchdogRun?.let { handler.removeCallbacks(it) }
        nativeStartupWatchdogRun = null
        nativeActive = false
        lastNativeUrl = ""
        lastNativeHeaders = emptyMap()
        nativeStreamVariants = emptyList()
        nativeSubtitles = emptyList()
        nativeR2Specs = emptyMap()
        try {
            nativePlayerView?.player = null
            nativePlayerView?.visibility = View.GONE
        } catch (_: Throwable) {}
        try {
            exoPlayer?.release()
        } catch (_: Throwable) {}
        exoPlayer = null
    }

    private fun autoFailoverToNextServer(reason: String) {
        if (isFinishing || isDestroyed) return
        val curRes = MirrorSupport.resolutionScore(serverNames.getOrNull(serverIndex).orEmpty())
        val next = serverUrls.indices
            .filter { it !in triedServerIndices }
            .minWithOrNull(
                compareBy<Int>(
                    { MirrorSupport.identify(serverUrls.getOrNull(it)).priority.coerceAtMost(2) },
                    { idx ->
                        if (curRes > 0) {
                            val r = MirrorSupport.resolutionScore(serverNames.getOrNull(idx).orEmpty())
                            if (r == curRes) 0 else if (r > 0) 1 else 2
                        } else 0
                    },
                    { idx -> MirrorSupport.identify(serverUrls.getOrNull(idx)).priority },
                    { it }
                )
            )
        if (next != null) {
            val nextName = serverNames.getOrNull(next) ?: "Server ${next + 1}"
            android.util.Log.d("NontoninPlayer", "Failover: reason='$reason' from='${serverNames.getOrNull(serverIndex)}' to='$nextName'")
            showPill("$reason → pindah ke $nextName…")
            switchServerPreservePosition(next)
        } else {
            val allNotFound = serverUrls.isNotEmpty() && (
                notFoundServerIndices.size >= serverUrls.size ||
                (notFoundServerIndices.isNotEmpty() && reason.contains("tidak ditemukan", ignoreCase = true))
            )
            if (allNotFound) {
                android.util.Log.w("NontoninPlayer", "EXIT Stream mati semua: reason='$reason' tried=$triedServerIndices notFound=$notFoundServerIndices")
                Toast.makeText(this, "Stream mati semua", Toast.LENGTH_LONG).show()
                finish()
                return
            }
            startupCurtain.visibility = View.VISIBLE
            startupStatusTv.text = "$reason. Coba muat ulang atau pilih server lain."
            startupFallbackRow.visibility = View.VISIBLE
            startupShowWebBtn.visibility = if (isCurrentServerNativeOnly()) View.GONE else View.VISIBLE
            startupCurtain.animate().cancel()
            startupCurtain.alpha = 1f
            startupCurtain.bringToFront()
        }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun switchToNativePlayer(
        streamUrl: String,
        headers: Map<String, String>,
        expectedGen: Int,
        variants: List<Lk21Client.StreamVariant> = emptyList(),
        subtitles: List<Lk21Client.SubtitleTrack> = emptyList(),
        r2Specs: Map<String, HydraxExtractor.R2SourceSpec> = emptyMap(),
        mimeType: String = ""
    ) {
        if (isFinishing || isDestroyed || expectedGen != loadGeneration || webTouchPassthrough) return
        if (nativeActive && lastNativeUrl == streamUrl) return
        try {
            releaseNativePlayer()
            hideStartupCurtainImmediate()
            nativeActive = true
            lastNativeUrl = streamUrl
            lastNativeHeaders = headers
            nativeStreamVariants = variants
            nativeSubtitles = subtitles
            nativeR2Specs = r2Specs
            handler.removeCallbacks(autoStartRetry)
            handler.removeCallbacks(startupFallbackRun)

            // Shut down hidden WebView immediately: zero ads, zero popups, huge RAM/CPU savings on TV!
            try {
                webView?.stopLoading()
                webView?.loadUrl("about:blank")
                webView?.visibility = View.GONE
            } catch (_: Throwable) {}

            val pv = nativePlayerView ?: return
            pv.visibility = View.VISIBLE
            pv.bringToFront()
            if (::osdOverlay.isInitialized) osdOverlay.bringToFront()
            if (::bufferingSpinner.isInitialized) bufferingSpinner.bringToFront()
            if (::hudOverlay.isInitialized) hudOverlay.bringToFront()
            if (::startupCurtain.isInitialized) startupCurtain.bringToFront()
            if (::nextEpCard.isInitialized) nextEpCard.bringToFront()
            if (::topBackBtn.isInitialized) topBackBtn.bringToFront()
            if (::topRightRow.isInitialized) topRightRow.bringToFront()
            if (::quickBarScroll.isInitialized) quickBarScroll.bringToFront()
            nobarOverlay?.bringToFront()
            if (::pillView.isInitialized) pillView.bringToFront()

            val ua = headers["User-Agent"] ?: headers["user-agent"] ?: DESKTOP_UA
            val httpFactory = CronetNetwork.createDataSourceFactory(ua, headers)
            val dsFactory = if (r2Specs.isNotEmpty()) {
                HydraxR2DataSource.RoutingFactory(r2Specs, httpFactory)
            } else {
                httpFactory
            }
            val loadControl = if (nobarOverlay != null) {
                // Extra buffer headroom during Nobar to minimize rebuffers & desync
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(20_000, 60_000, 1_500, 2_500)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            } else {
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(15_000, 45_000, 1_500, 3_000)
                    .build()
            }
            val trackSelector = DefaultTrackSelector(this).apply {
                val b = buildUponParameters()
                    .setAllowVideoMixedMimeTypeAdaptiveness(false)
                if (preferredQualityHeight > 0) {
                    val maxW = (preferredQualityHeight * 16 / 9).coerceAtLeast(640)
                    b.setMaxVideoSize(maxW, preferredQualityHeight)
                    b.setMinVideoSize(0, (preferredQualityHeight * 0.85).toInt())
                } else {
                    // Cap Auto at 1080p for smooth Android TV decoding & fewer ABR spikes
                    b.setMaxVideoSize(1920, 1080)
                }
                parameters = b.build()
            }
            val player = ExoPlayer.Builder(this)
                .setTrackSelector(trackSelector)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dsFactory))
                .setLoadControl(loadControl)
                .build()
            triedVariantUrls.add(streamUrl)
            val hostLog = try { java.net.URI(streamUrl).host } catch (_: Throwable) { "" }
            val startMsg = "ExoPlayer start srv='${serverNames.getOrNull(serverIndex)}' host='$hostLog' mime='$mimeType' variants=${variants.size} prefH=$preferredQualityHeight"
            android.util.Log.d("NontoninPlayer", startMsg)
            exoPlayer = player
            pv.player = player
            player.setPlaybackSpeed(speeds[speedIndex])
            player.setMediaItem(buildNativeMediaItem(streamUrl, subtitles, mimeType))

            val savedResume = if (pendingResumeSeek && resumePositionMs > 10_000L) resumePositionMs else 0L
            if (savedResume > 0L) {
                player.seekTo(savedResume)
                pendingResumeSeek = false
            }

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (exoPlayer !== player || isFinishing || isDestroyed) return
                    val buffering = state == Player.STATE_BUFFERING
                    isBuffering = buffering
                    bufferingSpinner.visibility = if (buffering) View.VISIBLE else View.GONE
                    if (nobarOverlay != null) {
                        if (buffering && hasControllableVideo) {
                            handler.removeCallbacks(sendSelfBufferingRun)
                            handler.postDelayed(sendSelfBufferingRun, 500L)
                        } else if (state == Player.STATE_READY) {
                            handler.removeCallbacks(sendSelfBufferingRun)
                            if (reportedSelfBuffering) {
                                reportedSelfBuffering = false
                                nobarOverlay?.session?.sendBuffering(false)
                            }
                            val readySeq = pendingReadySeq
                            if (readySeq > 0L) {
                                pendingReadySeq = 0L
                                handler.removeCallbacks(sendReadyFallbackRun)
                                nobarOverlay?.session?.sendReady(readySeq)
                            }
                        }
                    }
                    if (state == Player.STATE_READY && !hasControllableVideo) {
                        nativeStartupWatchdogRun?.let { handler.removeCallbacks(it) }
                        nativeStartupWatchdogRun = null
                        hasControllableVideo = true
                        nativeReconnectRetries = 0
                        bufferingSpinner.visibility = View.GONE
                        hidePrePlayChromeNow()
                        hideOsdNow()
                        if (savedResume > 0L) showPill("Melanjutkan dari ${fmtTime(savedResume)}")
                        val pSync = pendingNobarSync
                        if (pSync != null) {
                            pendingNobarSync = null
                            val elapsed = if (pSync.playing) (System.currentTimeMillis() - pSync.savedAtMs).coerceIn(0L, 60_000L) else 0L
                            val target = (pSync.positionMs + elapsed).coerceAtLeast(0L)
                            isApplyingRemoteSync = true
                            if (kotlin.math.abs(player.currentPosition - target) > NobarClient.DRIFT_TOLERANCE_MS) {
                                player.seekTo(target)
                                currentPosMs = target
                            }
                            player.playWhenReady = pSync.playing
                            isVideoPlaying = pSync.playing
                            updateStateUi(pSync.playing)
                            handler.postDelayed({ isApplyingRemoteSync = false }, 200L)
                        }
                        hideStartupCurtainImmediate()
                    } else if (state == Player.STATE_ENDED &&
                        autoNextOn && isSeries && episodeUrls.isNotEmpty() &&
                        episodeIndex < episodeUrls.lastIndex && !nextEpCancelled &&
                        !isNobarLockedForGuest()
                    ) {
                        startNextEpisodeCountdown()
                    }
                }

                override fun onIsPlayingChanged(playing: Boolean) {
                    if (exoPlayer !== player) return
                    isVideoPlaying = playing
                    updateStateUi(playing)
                }

                override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                    if (exoPlayer !== player || videoSize.height <= 0) return
                    val label = "${videoSize.width}x${videoSize.height}"
                    if (label != lastLoggedVideoRes) {
                        val vsMsg = "VideoSize srv='${serverNames.getOrNull(serverIndex)}' $lastLoggedVideoRes -> $label"
                        android.util.Log.d("NontoninPlayer", vsMsg)
                        lastLoggedVideoRes = label
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    if (exoPlayer !== player || isFinishing || isDestroyed) return
                    val resumeAt = maxOf(player.currentPosition, currentPosMs, resumePositionMs)
                    if (resumeAt > 10_000L) resumePositionMs = resumeAt
                    val causeTxt = error.cause?.let { c ->
                        if (c is androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                            val h = try { java.net.URI(c.dataSpec.uri.toString()).host.orEmpty() } catch (_: Throwable) { "" }
                            "HTTP ${c.responseCode} host='$h'"
                        } else {
                            "${c.javaClass.simpleName}: ${c.message}"
                        }
                    }.orEmpty()
                    val errMsg = "ERROR srv='${serverNames.getOrNull(serverIndex)}' code=${error.errorCodeName} msg=${error.message} $causeTxt"
                    android.util.Log.w("NontoninPlayer", errMsg)
                    // Try any alternate progressive MP4 variant inside ExoPlayer first (e.g. Blogger 720p -> 360p)
                    val altVariant = nativeStreamVariants.firstOrNull { it.url !in triedVariantUrls }
                    if (altVariant != null) {
                        triedVariantUrls.add(altVariant.url)
                        lastNativeUrl = altVariant.url
                        showPill("Mencoba kualitas ${altVariant.label}…")
                        val altMime = if (altVariant.label.contains("MP4", true) || altVariant.url.contains(".mp4", true)) "video/mp4"
                            else if (altVariant.label.contains("HLS", true) || altVariant.url.contains(".m3u8", true)) "application/x-mpegurl"
                            else ""
                        player.setMediaItem(buildNativeMediaItem(altVariant.url, nativeSubtitles, altMime))
                        if (resumeAt > 10_000L) player.seekTo(resumeAt)
                        player.prepare()
                        player.playWhenReady = true
                        return
                    }
                    if (lastNativeEmbedKey.isNotBlank()) sniffCache.remove(lastNativeEmbedKey)
                    // If direct HTTP playcdn (.pict HLS) failed (e.g. Cloudflare/header mismatch), fall back once to WebView Lean Sniffer.
                    // For native-only servers (HYDRAX, MEGA, BLOGGER), never drop into WebView: retry or fail over cleanly!
                    val hasUntriedNative = serverUrls.indices.any {
                        it !in triedServerIndices && MirrorSupport.identify(serverUrls.getOrNull(it)).priority <= 1
                    }
                    if (!isCurrentServerNativeOnly() && !hasUntriedNative && directApiAttemptedForGen == loadGeneration && directFallbackDoneForGen != loadGeneration) {
                        directFallbackDoneForGen = loadGeneration
                        val embedUrl = serverUrls.getOrNull(serverIndex).orEmpty()
                        val ref = serverReferers.getOrNull(serverIndex).orEmpty().ifBlank { "https://videonode.de/" }
                        val sName = serverNames.getOrNull(serverIndex).orEmpty().ifBlank { "Server" }
                        if (embedUrl.isNotBlank()) {
                            releaseNativePlayer()
                            showPill("$sName gagal — memuat ulang…")
                            val effRef = MirrorSupport.preferredReferer(embedUrl, ref)
                            val wrap = MirrorSupport.needsIframeWrapper(sName, embedUrl, effRef)
                            loadServerIntoWebView(embedUrl, effRef, wrap, sName)
                            return
                        }
                    }
                    if (nativeReconnectRetries < 2) {
                        nativeReconnectRetries++
                        showPill("Koneksi terputus — mencoba lanjut ($nativeReconnectRetries/2)…")
                        handler.postDelayed({
                            if (exoPlayer === player && !isFinishing && !isDestroyed) {
                                if (resumeAt > 10_000L) player.seekTo(resumeAt)
                                player.prepare()
                                player.playWhenReady = true
                            }
                        }, 900L * nativeReconnectRetries)
                    } else {
                        autoFailoverToNextServer("Stream gagal diputar")
                    }
                }
            })

            player.prepare()
            player.playWhenReady = true
            nativeStartupWatchdogRun?.let { handler.removeCallbacks(it) }
            val watchGen = expectedGen
            val watch = Runnable {
                if (exoPlayer === player && watchGen == loadGeneration && !isFinishing && !isDestroyed && !hasControllableVideo) {
                    val srv = serverNames.getOrNull(serverIndex).orEmpty().ifBlank { "Server" }
                    val msg = "Native startup timeout (10s) srv='$srv' state=${player.playbackState} res='$lastLoggedVideoRes'"
                    android.util.Log.w("NontoninPlayer", msg)
                    autoFailoverToNextServer("$srv buffering terlalu lama")
                }
            }
            nativeStartupWatchdogRun = watch
            handler.postDelayed(watch, 10_000L)
        } catch (t: Throwable) {
            releaseNativePlayer()
            if (isCurrentServerNativeOnly()) {
                autoFailoverToNextServer("${serverNames.getOrNull(serverIndex) ?: "Stream"} gagal diputar")
            } else {
                webView?.visibility = View.VISIBLE
            }
        }
    }

    private fun buildNativeMediaItem(
        streamUrl: String,
        subtitles: List<Lk21Client.SubtitleTrack>,
        mimeType: String = ""
    ): MediaItem {
        val builder = MediaItem.Builder().setUri(streamUrl)
        val low = streamUrl.lowercase()
        val resolvedMime = when {
            mimeType.equals("application/x-mpegurl", true) ||
                mimeType.equals("application/vnd.apple.mpegurl", true) ||
                low.contains(".m3u8") ||
                low.contains("/engine/hls") -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
            mimeType.equals("video/mp4", true) || low.contains(".mp4") -> androidx.media3.common.MimeTypes.VIDEO_MP4
            mimeType.equals("video/webm", true) || low.contains(".webm") -> androidx.media3.common.MimeTypes.VIDEO_WEBM
            else -> ""
        }
        if (resolvedMime.isNotEmpty()) builder.setMimeType(resolvedMime)
        if (subtitles.isNotEmpty()) {
            val configs = subtitles.map { sub ->
                MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(sub.mimeType)
                    .setLabel(sub.label)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                    .build()
            }
            builder.setSubtitleConfigurations(configs)
        }
        return builder.build()
    }

    private fun pollPlayerState() {
        val ep = exoPlayer
        if (nativeActive && ep != null) {
            val timeMs = ep.currentPosition.coerceAtLeast(0L)
            val durMs = ep.duration.coerceAtLeast(0L)
            val playing = ep.isPlaying
            val buffering = ep.playbackState == Player.STATE_BUFFERING
            isVideoPlaying = playing
            isBuffering = buffering && hasControllableVideo
            bufferingSpinner.visibility = if (hasControllableVideo && buffering) View.VISIBLE else View.GONE

            if (hasControllableVideo && !userSeeking) {
                currentPosMs = timeMs
                currentDurMs = durMs
                if (durMs > 0L) {
                    osdSeekBar.max = durMs.toInt()
                    osdSeekBar.progress = timeMs.toInt().coerceIn(0, durMs.toInt())
                    osdTimeView.text = "${fmtTime(timeMs)} / ${fmtTime(durMs)}"
                    if (autoNextOn && isSeries && episodeUrls.isNotEmpty() &&
                        episodeIndex < episodeUrls.lastIndex && !nextEpCancelled &&
                        !nextEpShowing && durMs > 60_000L && (durMs - timeMs) <= 12_000L
                    ) {
                        startNextEpisodeCountdown()
                    }
                } else {
                    osdTimeView.text = fmtTime(timeMs)
                }
                updateStateUi(playing)
            }
            val now = System.currentTimeMillis()
            if (rememberResumeOn && mediaLink.isNotBlank() && timeMs > 0L && now - lastSaveAt >= 5000L) {
                lastSaveAt = now
                resumePositionMs = timeMs
                WatchHistoryStore.updateProgress(this, mediaLink, timeMs, durMs)
            }
            if (rpcAllowed && !isFinishing && !isDestroyed && hasControllableVideo &&
                (lastDiscordPlayingState != playing || now - lastDiscordPushAt >= 25_000L)
            ) {
                lastDiscordPlayingState = playing
                lastDiscordPushAt = now
                val rawTitle = if (isSeries && mediaTitle.isNotBlank()) mediaTitle else movieTitle
                val rpcTitle = TmdbClient.cleanTitle(rawTitle).ifBlank { rawTitle.trim() }
                val rpcStateLabel = when {
                    isSeries && episodeNo > 0 && seasonKey.isNotBlank() -> "Series · S$seasonKey E$episodeNo"
                    isSeries && episodeNo > 0 -> "Series · E$episodeNo"
                    isSeries -> "Series"
                    else -> "Movie"
                }
                val tmdbImg = TmdbClient.getCached(this, rpcTitle, null, isSeries)?.backdropUrl?.takeIf { it.isNotBlank() }
                val rawThumb = mediaThumb.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                DiscordPresenceClient.updateWatching(
                    context = this,
                    title = rpcTitle,
                    details = rpcTitle,
                    playing = playing,
                    positionMs = timeMs,
                    durationMs = durMs,
                    posterUrl = tmdbImg ?: rawThumb,
                    stateLabel = rpcStateLabel,
                    fallbackPosterUrl = if (tmdbImg != null) rawThumb else null
                )
            }
            return
        }
        val gen = loadGeneration
        val nowPoll = System.currentTimeMillis()
        if (!hasControllableVideo && (nowPoll - lastCaptchaCheckAt >= 900L)) {
            lastCaptchaCheckAt = nowPoll
            webView?.evaluateJavascript(AdBlockFilter.CHECK_CAPTCHA_OR_ERROR_JS) { capRaw ->
                if (gen != loadGeneration || isFinishing || isDestroyed) return@evaluateJavascript
                val capJson = decodeJsString(capRaw)
                if (capJson.isBlank()) return@evaluateJavascript
                val capObj = try { JSONObject(capJson) } catch (_: Exception) { return@evaluateJavascript }
                val st = capObj.optString("state", "OK")
                val capType = capObj.optString("captcha", "")
                val curSrvName = serverNames.getOrNull(serverIndex).orEmpty().ifBlank { "Server" }
                when (st) {
                    "NOT_FOUND" -> {
                        val elapsed = System.currentTimeMillis() - loadStartedAt
                        notFoundStreak++
                        android.util.Log.w("NontoninPlayer", "NOT_FOUND poll #$notFoundStreak (${elapsed}ms) srv='$curSrvName' title='${capObj.optString("title")}'")
                        // Require 2 consecutive NOT_FOUND polls after initial load settle to prevent false-positive exit!
                        if (elapsed >= 2000L && notFoundStreak >= 2) {
                            captchaActive = false
                            notFoundServerIndices.add(serverIndex)
                            autoFailoverToNextServer("$curSrvName: video tidak ditemukan")
                        }
                        return@evaluateJavascript
                    }
                    "NETWORK_ERROR" -> {
                        notFoundStreak = 0
                        captchaActive = false
                        if (netErrorReloadedForGen != gen) {
                            netErrorReloadedForGen = gen
                            startupStatusTv.text = "Network error — memuat ulang $curSrvName…"
                            handler.postDelayed({ loadActiveServer() }, 900L)
                        } else {
                            autoFailoverToNextServer("$curSrvName: network error")
                        }
                        return@evaluateJavascript
                    }
                    "CAPTCHA" -> {
                        notFoundStreak = 0
                        val label = when (capType) {
                            "turnstile" -> "Cloudflare Turnstile"
                            "recaptcha" -> "Google reCAPTCHA"
                            "hcaptcha" -> "hCaptcha"
                            else -> "Cloudflare"
                        }
                        if (!captchaActive || currentCaptchaType != capType) {
                            captchaActive = true
                            currentCaptchaType = capType
                            handler.removeCallbacks(startupFallbackRun)
                            handler.removeCallbacks(autoStartRetry)
                            webTouchPassthrough = true
                            hideStartupCurtain()
                            hideOsdNow()
                            webView?.evaluateJavascript(AdBlockFilter.SHOW_WEB_CONTROLS_JS, null)
                            exitWebTouchChip.visibility = View.VISIBLE
                            showPrePlayChrome(8000L)
                            if (UiStyle.isTv(this)) {
                                cursorMode = true
                                cursor.bumpVisibility()
                                showPill("Verifikasi $label diperlukan — pakai D-pad & OK untuk centang")
                            } else {
                                showPill("Verifikasi $label diperlukan — selesaikan centang, video otomatis berputar")
                            }
                        }
                        return@evaluateJavascript
                    }
                    else -> {
                        notFoundStreak = 0
                        if (captchaActive) {
                            captchaActive = false
                            currentCaptchaType = ""
                            setWebTouchMode(false)
                            showPill("Verifikasi selesai — memutar video otomatis…")
                            autoStartAttempts = 0
                            handler.removeCallbacks(autoStartRetry)
                            handler.postDelayed(autoStartRetry, 400L)
                            handler.removeCallbacks(startupFallbackRun)
                            handler.postDelayed(startupFallbackRun, 22_000L)
                        }
                    }
                }
            }
        }
        webView?.evaluateJavascript(AdBlockFilter.POLL_PLAYER_STATE_JS) { raw ->
            if (gen != loadGeneration) return@evaluateJavascript
            val jsonStr = decodeJsString(raw)
            if (jsonStr.isBlank()) return@evaluateJavascript
            val obj = try { JSONObject(jsonStr) } catch (_: Exception) { return@evaluateJavascript }
            if (obj.optBoolean("loadError", false) && !hasControllableVideo && !captchaActive) {
                if (autoReloadCount < 1) {
                    autoReloadCount++
                    startupStatusTv.text = "Memuat ulang stream… ($autoReloadCount/1)"
                    handler.postDelayed({ switchServerPreservePosition(serverIndex) }, 800L)
                    return@evaluateJavascript
                } else {
                    autoFailoverToNextServer("Gagal memuat video")
                    return@evaluateJavascript
                }
            }
            if (!obj.optBoolean("found", false)) return@evaluateJavascript

            val playing = obj.optBoolean("playing", false)
            val buffering = obj.optBoolean("buffering", false)
            val stalledSec = obj.optInt("stalledSec", 0)
            val timeMs = obj.optLong("timeMs", 0L).coerceAtLeast(0L)
            val durMs = obj.optLong("durMs", 0L).coerceAtLeast(0L)

            isVideoPlaying = playing
            isBuffering = buffering && playing
            bufferingSpinner.visibility = if (hasControllableVideo && isBuffering) View.VISIBLE else View.GONE
            if (stalledSec >= 14 && !stallHintShown && hasControllableVideo) {
                stallHintShown = true
                // Quiet cinema mode: spinner indicates buffering without spamming floating banner text
            } else if (!isBuffering) {
                stallHintShown = false
            }

            if (playing && (timeMs > 0L || durMs > 0L)) readyFrameStreak++ else readyFrameStreak = 0
            if (!hasControllableVideo && (timeMs >= 250L || (playing && readyFrameStreak >= 2))) {
                hasControllableVideo = true
                autoReloadCount = 0
                handler.removeCallbacks(autoStartRetry)
                webView?.evaluateJavascript(AdBlockFilter.setPlaybackRateJs(speeds[speedIndex]), null)
                if (!webTouchPassthrough) {
                    webView?.evaluateJavascript(AdBlockFilter.HIDE_WEB_CONTROLS_JS, null)
                    hidePrePlayChromeNow()
                    hideOsdNow()
                }
                if (pendingResumeSeek && resumePositionMs > 10_000L) {
                    resumeSeekAttempts = 1
                    lastResumeSeekAt = System.currentTimeMillis()
                    val targetSec = resumePositionMs / 1000.0
                    webView?.evaluateJavascript(
                        AdBlockFilter.seekToExactJs(targetSec, preservePlay = true),
                        null
                    )
                    showPill("Melanjutkan dari ${fmtTime(resumePositionMs)}")
                    handler.postDelayed({ hideStartupCurtain() }, 650L)
                } else {
                    handler.postDelayed({ hideStartupCurtain() }, 220L)
                }
            }

            // Keep retrying resume seek after server switch until playback actually lands near resumePositionMs
            val nowSeek = System.currentTimeMillis()
            if (hasControllableVideo && pendingResumeSeek && resumePositionMs > 10_000L) {
                val landed = kotlin.math.abs(timeMs - resumePositionMs) <= 12_000L || timeMs > resumePositionMs
                if (landed || resumeSeekAttempts >= 8) {
                    pendingResumeSeek = false
                } else if (nowSeek - lastResumeSeekAt >= 1_200L) {
                    resumeSeekAttempts++
                    lastResumeSeekAt = nowSeek
                    webView?.evaluateJavascript(
                        AdBlockFilter.seekToExactJs(resumePositionMs / 1000.0, preservePlay = true),
                        null
                    )
                }
            }

            if (hasControllableVideo && !userSeeking) {
                if (!pendingResumeSeek || timeMs > 10_000L) {
                    currentPosMs = timeMs
                }
                currentDurMs = durMs
                if (durMs > 0L) {
                    osdSeekBar.max = durMs.toInt()
                    val dispPos = if (pendingResumeSeek && resumePositionMs > timeMs) resumePositionMs else timeMs
                    osdSeekBar.progress = dispPos.toInt().coerceIn(0, durMs.toInt())
                    osdTimeView.text = "${fmtTime(dispPos)} / ${fmtTime(durMs)}"
                    if (autoNextOn &&
                        isSeries &&
                        episodeUrls.isNotEmpty() &&
                        episodeIndex < episodeUrls.lastIndex &&
                        !nextEpCancelled &&
                        !nextEpShowing &&
                        durMs > 60_000L &&
                        (durMs - timeMs) <= 12_000L
                    ) {
                        startNextEpisodeCountdown()
                    }
                } else {
                    osdTimeView.text = fmtTime(timeMs)
                }
                updateStateUi(playing)
            }

            val now = System.currentTimeMillis()
            // Never overwrite saved resumePositionMs with 0..5s while waiting for server-switch seek to land!
            if (rememberResumeOn && !pendingResumeSeek && mediaLink.isNotBlank() && timeMs > 0L && now - lastSaveAt >= 5000L) {
                lastSaveAt = now
                resumePositionMs = timeMs
                WatchHistoryStore.updateProgress(this, mediaLink, timeMs, durMs)
            }
            if (rpcAllowed &&
                !isFinishing &&
                !isDestroyed &&
                hasControllableVideo &&
                (lastDiscordPlayingState != playing || now - lastDiscordPushAt >= 25_000L)
            ) {
                lastDiscordPlayingState = playing
                lastDiscordPushAt = now
                val rawTitle = if (isSeries && mediaTitle.isNotBlank()) mediaTitle else movieTitle
                val rpcTitle = TmdbClient.cleanTitle(rawTitle).ifBlank { rawTitle.trim() }
                val rpcStateLabel = when {
                    isSeries && episodeNo > 0 && seasonKey.isNotBlank() -> "Series · S$seasonKey E$episodeNo"
                    isSeries && episodeNo > 0 -> "Series · E$episodeNo"
                    isSeries -> "Series"
                    else -> "Movie"
                }
                val tmdbImg = TmdbClient.getCached(this, rpcTitle, null, isSeries)?.backdropUrl?.takeIf { it.isNotBlank() }
                val rawThumb = mediaThumb.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                DiscordPresenceClient.updateWatching(
                    context = this,
                    title = rpcTitle,
                    details = rpcTitle,
                    playing = playing,
                    positionMs = timeMs,
                    durationMs = durMs,
                    posterUrl = tmdbImg ?: rawThumb,
                    stateLabel = rpcStateLabel,
                    fallbackPosterUrl = if (tmdbImg != null) rawThumb else null
                )
            }
        }
    }

    private fun startNextEpisodeCountdown() {
        if (nextEpShowing || nextEpCancelled || isNobarLockedForGuest()) return
        nextEpShowing = true
        nextEpCountdown = 5
        nextEpCard.visibility = View.VISIBLE
        nextEpCard.bringToFront()
        handler.removeCallbacks(nextEpTick)
        handler.post(nextEpTick)
    }

    private fun cycleSpeed() {
        speedIndex = (speedIndex + 1) % speeds.size
        val rate = speeds[speedIndex]
        val ep = exoPlayer
        if (nativeActive && ep != null) {
            ep.setPlaybackSpeed(rate)
        } else {
            webView?.evaluateJavascript(AdBlockFilter.setPlaybackRateJs(rate), null)
        }
        osdSpeedText.text = "${rate}x"
        updateStateUi(isVideoPlaying)
        hudOverlay.showCenterAction("Speed ${rate}x")
    }

    private fun toggleOrientation() {
        if (UiStyle.isTv(this)) return
        isLandscape = !isLandscape
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        applyImmersiveMode()
    }

    private fun switchServerPreservePosition(nextIdx: Int) {
        val nativePos = if (nativeActive) exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L else 0L
        val savedPos = maxOf(nativePos, currentPosMs, resumePositionMs)
        if (savedPos > 10_000L) {
            resumePositionMs = savedPos
            pendingResumeSeek = true
            resumeSeekAttempts = 0
            lastResumeSeekAt = 0L
            if (rememberResumeOn && mediaLink.isNotBlank()) {
                WatchHistoryStore.updateProgress(this, mediaLink, savedPos, currentDurMs)
            }
        }
        autoReloadCount = 0
        serverIndex = nextIdx.coerceIn(0, (serverNames.size - 1).coerceAtLeast(0))
        loadActiveServer()
    }

    private fun showServerPickerDialog() {
        if (serverNames.size <= 1) {
            showPill("Only one server available")
            return
        }
        val items = serverNames.mapIndexed { idx, name ->
            if (idx == serverIndex) "$name ✓" else name
        }.toTypedArray()
        handler.removeCallbacks(hideOsd)
        AlertDialog.Builder(this)
            .setTitle("Stream Server")
            .setItems(items) { _, which ->
                if (which != serverIndex) {
                    switchServerPreservePosition(which)
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
            .show()
    }

    private fun rebuildQuickBar() {
        quickBar.removeAllViews()
        fun addBtn(label: String, iconResId: Int? = null, accent: Boolean = false, onClick: () -> Unit) {
            val b = UiStyle.iconPillButton(
                this,
                iconResId,
                label,
                if (accent) UiStyle.ACCENT else UiStyle.SURFACE_2,
                if (accent) UiStyle.ACCENT else UiStyle.BORDER,
                if (accent) UiStyle.ACCENT_INK else UiStyle.INK,
                iconSizeDp = 14,
                radiusDp = 8,
                padH = 12,
                padV = 7,
                textSizeSp = 12f,
                mono = false
            ) {
                toggleQuickBar(false)
                onClick()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            }
            quickBar.addView(b)
        }

        addBtn("Back", R.drawable.ic_back) { finish() }

        if (episodeUrls.isNotEmpty()) {
            if (episodeIndex > 0) {
                addBtn("Prev Ep", R.drawable.ic_skip_prev) { switchEpisode(episodeIndex - 1) }
            }
            if (episodeIndex < episodeUrls.lastIndex) {
                addBtn("Next Ep", R.drawable.ic_skip_next, accent = true) { switchEpisode(episodeIndex + 1) }
            }
        }

        serverNames.forEachIndexed { idx, name ->
            addBtn(name, accent = idx == serverIndex) {
                switchServerPreservePosition(idx)
            }
        }

        addBtn("Quality", R.drawable.ic_sliders) { openQualitySelector() }

        addBtn("Web Fullscreen", R.drawable.ic_fullscreen) {
            webView?.evaluateJavascript(AdBlockFilter.FORCE_FULLSCREEN_JS, null)
        }

        if (!UiStyle.isTv(this)) {
            addBtn("PiP", R.drawable.ic_pip) { enterPipMode() }
            addBtn("Rotate", R.drawable.ic_rotate) { toggleOrientation() }
        }

        addBtn(if (cursorMode) "Cursor: ON" else "Cursor: OFF") {
            cursorMode = !cursorMode
            if (!cursorMode) cursor.hideNow() else cursor.bumpVisibility()
            showPill(if (cursorMode) "TV Cursor ON" else "Touch / Scroll ON")
        }

        addBtn("Blokir ($blockedCount)") {
            showPill("$blockedCount iklan & popup diblokir")
        }

        addBtn("Reload", R.drawable.ic_restart) { switchServerPreservePosition(serverIndex) }
        addBtn("Close", R.drawable.ic_close) { toggleQuickBar(false) }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private fun openNativeQualitySelector() {
        val ep = exoPlayer ?: return
        if (nativeStreamVariants.size > 1) {
            val sortedVariants = nativeStreamVariants.sortedByDescending {
                it.label.filter { c -> c.isDigit() }.toIntOrNull() ?: 0
            }
            val labels = sortedVariants.map { v ->
                if (v.url == lastNativeUrl) "${v.label} ✓" else v.label
            }.toTypedArray()
            handler.removeCallbacks(hideOsd)
            AlertDialog.Builder(this)
                .setTitle("Kualitas Video")
                .setItems(labels) { _, which ->
                    val chosen = sortedVariants[which]
                    if (chosen.url != lastNativeUrl) {
                        val pos = maxOf(ep.currentPosition, currentPosMs)
                        lastNativeUrl = chosen.url
                        ep.setMediaItem(buildNativeMediaItem(chosen.url, nativeSubtitles))
                        if (pos > 0L) ep.seekTo(pos)
                        ep.prepare()
                        ep.playWhenReady = true
                        showPill("Quality: ${chosen.label}")
                    }
                }
                .setNegativeButton("Cancel", null)
                .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
                .show()
            return
        }
        val options = mutableListOf<Triple<String, androidx.media3.common.TrackGroup?, Int>>()
        options.add(Triple("Auto (Adaptive)", null, -1))
        val seenHeights = HashSet<Int>()
        for (group in ep.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                val fmt = group.getTrackFormat(i)
                val h = fmt.height
                if (h > 0 && seenHeights.add(h)) {
                    val mark = if (group.isTrackSelected(i)) " ✓" else ""
                    options.add(Triple("${h}p$mark", group.mediaTrackGroup, i))
                }
            }
        }
        if (options.size <= 2) {
            val onlyRes = options.getOrNull(1)?.first?.removeSuffix(" ✓")
            val hasResMirrors = serverNames.any { MirrorSupport.resolutionScore(it) > 0 }
            if (serverNames.size > 1 && hasResMirrors) {
                showMirrorQualityFallback()
            } else if (serverNames.size > 1) {
                val srvName = serverNames.getOrNull(serverIndex) ?: "Server ini"
                val resText = onlyRes ?: "1 kualitas"
                handler.removeCallbacks(hideOsd)
                AlertDialog.Builder(this)
                    .setTitle("Video Quality")
                    .setMessage("$srvName hanya menyediakan 1 resolusi ($resText). Untuk resolusi lain (720p/1080p), silakan ganti server.")
                    .setPositiveButton("Ganti Server") { _, _ -> showServerPickerDialog() }
                    .setNegativeButton("Tutup", null)
                    .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
                    .show()
            } else {
                showPill(if (onlyRes != null) "Hanya tersedia $onlyRes" else "No alternate quality for this server")
            }
            return
        }
        val sorted = listOf(options.first()) + options.drop(1).sortedByDescending {
            it.first.substringBefore("p").toIntOrNull() ?: 0
        }
        val labels = sorted.map { it.first }.toTypedArray()
        handler.removeCallbacks(hideOsd)
        AlertDialog.Builder(this)
            .setTitle("Kualitas Video")
            .setItems(labels) { _, which ->
                val (_, tg, trackIdx) = sorted[which]
                if (tg == null) {
                    preferredQualityHeight = 0
                    ep.trackSelectionParameters = ep.trackSelectionParameters.buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                        .setMaxVideoSize(1920, 1080)
                        .setMinVideoSize(0, 0)
                        .build()
                    showPill("Quality: Auto")
                } else {
                    val chosenH = sorted[which].first.substringBefore("p").toIntOrNull() ?: 0
                    preferredQualityHeight = chosenH
                    ep.trackSelectionParameters = ep.trackSelectionParameters.buildUpon()
                        .setOverrideForType(TrackSelectionOverride(tg, trackIdx))
                        .build()
                    showPill("Quality: ${sorted[which].first.removeSuffix(" ✓")}")
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
            .show()
    }

    private fun openQualitySelector() {
        if (nativeActive && exoPlayer != null) {
            openNativeQualitySelector()
            return
        }
        webView?.evaluateJavascript(AdBlockFilter.JW_GET_QUALITIES_JS) { raw ->
            val unquoted = decodeJsString(raw)
            if (unquoted.isNotBlank()) {
                try {
                    val obj = JSONObject(unquoted)
                    val levels = obj.optJSONArray("levels")
                    val cur = obj.optInt("current", 0)
                    if (levels != null && levels.length() > 0) {
                        val labels = ArrayList<String>(levels.length())
                        val indices = ArrayList<Int>(levels.length())
                        for (i in 0 until levels.length()) {
                            val lv = levels.optJSONObject(i) ?: continue
                            val idx = lv.optInt("index", i)
                            val lbl = lv.optString("label", "Level $i")
                            labels.add(if (idx == cur) "$lbl ✓" else lbl)
                            indices.add(idx)
                        }
                        handler.removeCallbacks(hideOsd)
                        AlertDialog.Builder(this)
                            .setTitle("Video Quality")
                            .setItems(labels.toTypedArray()) { _, which ->
                                val chosenIdx = indices[which]
                                webView?.evaluateJavascript(AdBlockFilter.jwSetQualityJs(chosenIdx), null)
                            }
                            .setNegativeButton("Cancel", null)
                            .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
                            .show()
                        return@evaluateJavascript
                    }
                } catch (_: Exception) {}
            }
            // Fallback for anime/embed sites that expose separate quality mirrors (e.g. 360p/480p/720p/1080p)
            showMirrorQualityFallback()
        }
    }

    private fun showMirrorQualityFallback() {
        if (serverNames.size <= 1) {
            showPill("No alternate quality for this server")
            return
        }
        val ranked = serverNames.mapIndexed { idx, name -> idx to name }
            .sortedWith(
                compareByDescending<Pair<Int, String>> { MirrorSupport.resolutionScore(it.second) }
                    .thenBy { it.first }
            )
        val hasResLabels = ranked.any { MirrorSupport.resolutionScore(it.second) > 0 }
        if (!hasResLabels) {
            val srvName = serverNames.getOrNull(serverIndex) ?: "Server ini"
            handler.removeCallbacks(hideOsd)
            AlertDialog.Builder(this)
                .setTitle("Video Quality")
                .setMessage("$srvName tidak menyediakan pilihan resolusi terpisah. Coba ganti server lain untuk mencari kualitas berbeda.")
                .setPositiveButton("Ganti Server") { _, _ -> showServerPickerDialog() }
                .setNegativeButton("Tutup", null)
                .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
                .show()
            return
        }
        val labels = ranked.map { (idx, name) ->
            if (idx == serverIndex) "$name ✓" else name
        }.toTypedArray()
        handler.removeCallbacks(hideOsd)
        AlertDialog.Builder(this)
            .setTitle("Video Quality (Mirror)")
            .setItems(labels) { _, which ->
                val targetIdx = ranked[which].first
                if (targetIdx != serverIndex) {
                    switchServerPreservePosition(targetIdx)
                }
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { if (osdOverlay.visibility == View.VISIBLE) showOsd() }
            .show()
    }

    private fun switchEpisode(targetIdx: Int, fromRemote: Boolean = false) {
        if (!fromRemote && isNobarLockedForGuest()) {
            showPill("🔒 Hanya host yang bisa ganti episode")
            return
        }
        if (targetIdx !in episodeUrls.indices) return
        val nextUrl = episodeUrls[targetIdx]
        val nextTitle = episodeTitles.getOrNull(targetIdx) ?: "Episode ${targetIdx + 1}"
        val nextNum = episodeNumbers.getOrNull(targetIdx) ?: (targetIdx + 1)

        // Immediately clear previous episode's paused/active OSD so next episode starts clean
        loadGeneration++
        triedServerIndices.clear()
        notFoundServerIndices.clear()
        releaseNativePlayer()
        handler.removeCallbacks(autoStartRetry)
        handler.removeCallbacks(nextEpTick)
        nextEpShowing = false
        nextEpCancelled = false
        nextEpCard.visibility = View.GONE
        hasControllableVideo = false
        isVideoPlaying = false
        webTouchPassthrough = false
        hideOsdNow()
        exitWebTouchChip.visibility = View.GONE
        showPrePlayChrome(4200L)
        webView?.loadUrl("about:blank")

        showPill("Loading E$nextNum…")
        Lk21Client.executor.execute {
            val players = Lk21Client.fetchEpisodePlayers(nextUrl)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (players.isEmpty()) {
                    Toast.makeText(this, "No servers found for $nextTitle", Toast.LENGTH_SHORT).show()
                    return@post
                }
                episodeIndex = targetIdx
                episodeNo = nextNum
                episodeTitle = nextTitle
                episodeUrl = nextUrl
                movieTitle = nextTitle
                resumePositionMs = 0L
                pendingResumeSeek = false
                serverNames = players.map { it.name }
                serverUrls = players.map { it.embedUrl }
                serverReferers = players.map { it.referer }
                serverIndex = serverIndex.coerceIn(0, serverUrls.lastIndex)
                DohNetwork.prefetchUrls(serverUrls)
                if (!fromRemote && !isApplyingRemoteSync) {
                    nobarOverlay?.sendSync("change_media", true, 0L, buildCurrentNobarMedia())
                }
                loadActiveServer()
            }
        }
    }

    private fun toggleQuickBar(show: Boolean) {
        if (show) {
            rebuildQuickBar()
            quickBarScroll.visibility = View.VISIBLE
            quickBarScroll.bringToFront()
            hidePrePlayChromeNow()
            cursor.hideNow()
            quickBar.post {
                val targetIdx = if (quickBar.childCount > 1) 1 else 0
                quickBar.getChildAt(targetIdx)?.requestFocus() ?: quickBar.getChildAt(0)?.requestFocus()
            }
        } else {
            quickBarScroll.visibility = View.GONE
            applyImmersiveMode()
        }
    }

    private fun showPill(msg: String) {
        handler.post {
            pillView.text = msg
            pillView.alpha = 1f
            pillView.visibility = View.VISIBLE
            handler.removeCallbacks(hidePill)
            handler.postDelayed(hidePill, 2200L)
        }
    }

    private fun enterPipMode() {
        if (UiStyle.isTv(this)) return
        try {
            hideOsdNow()
            hidePrePlayChromeNow()
            nextEpCard.visibility = View.GONE
            hudOverlay.hideNow()
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Throwable) {
            hudOverlay.showCenterAction("PiP unavailable")
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            hideOsdNow()
            hidePrePlayChromeNow()
            nextEpCard.visibility = View.GONE
            hudOverlay.hideNow()
        } else {
            applyImmersiveMode()
            if (hasControllableVideo && !webTouchPassthrough) {
                showOsd()
            } else {
                showPrePlayChrome(3500L)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(wv: WebView) {
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        val s = wv.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.useWideViewPort = true
        s.loadWithOverviewMode = true
        s.cacheMode = WebSettings.LOAD_DEFAULT
        s.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.userAgentString = DESKTOP_UA

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url?.toString() ?: return true
                val scheme = request.url?.scheme?.lowercase() ?: ""
                if (scheme != "http" && scheme != "https") {
                    blockedCount++
                    showPill("Blocked external link ($scheme)")
                    return true
                }
                if (blockAdHostsOn && AdBlockFilter.isBlockedAdHost(request.url?.host)) {
                    blockedCount++
                    // Silently blocked ad redirect (no floating banner over video)
                    return true
                }
                if (strictShieldOn &&
                    request.isForMainFrame &&
                    !AdBlockFilter.isSameSite(allowedBaseDomain, url) &&
                    AdBlockFilter.baseDomain(url) != "videonode.de" &&
                    !AdBlockFilter.isCaptchaUrl(url) &&
                    MirrorSupport.identify(url).key != "dood"
                ) {
                    blockedCount++
                    // Silently blocked external redirect
                    return true
                }
                return false
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val reqUrl = request.url?.toString().orEmpty()
                val isCaptchaReq = AdBlockFilter.isCaptchaUrl(reqUrl)
                val isDoodActive = MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key == "dood" ||
                    MirrorSupport.identify(reqUrl).key == "dood"
                if (!isCaptchaReq && blockAdHostsOn && AdBlockFilter.isBlockedAdHost(request.url?.host)) {
                    blockedCount++
                    return AdBlockFilter.emptyResponse()
                }
                // Lean sniffer mode: skip heavy fonts/images/sprites while hunting for .m3u8/.mp4
                // EXCEPT on CAPTCHA & DoodStream pages so Turnstile/reCAPTCHA/hCaptcha assets & session work properly!
                if (!nativeActive && !webTouchPassthrough && !captchaActive && !isCaptchaReq && !isDoodActive && reqUrl.isNotBlank()) {
                    val lowUrl = reqUrl.lowercase()
                    val lowPath = lowUrl.substringBefore('?').substringBefore('#')
                    if (lowPath.endsWith(".woff") || lowPath.endsWith(".woff2") || lowPath.endsWith(".ttf") ||
                        lowPath.endsWith(".otf") || lowPath.endsWith(".eot") || lowPath.endsWith(".ico") ||
                        lowPath.endsWith(".jpg") || lowPath.endsWith(".jpeg") || lowPath.endsWith(".png") ||
                        lowPath.endsWith(".webp") || lowPath.endsWith(".gif") ||
                        lowUrl.contains("googletagmanager.com") ||
                        lowUrl.contains("google-analytics.com") ||
                        lowUrl.contains("cloudflareinsights.com") ||
                        lowUrl.contains("mc.yandex.ru") ||
                        lowUrl.contains("/api/analytics") ||
                        lowUrl.contains("/api/qoe") ||
                        lowUrl.contains("/api/heatmap")
                    ) {
                        return AdBlockFilter.emptyResponse()
                    }
                }
                if (!nativeActive && !webTouchPassthrough && MirrorSupport.isSniffableStreamUrl(reqUrl)) {
                    val isMaster = MirrorSupport.isMasterPlaylist(reqUrl)
                    val genSnap = loadGeneration
                    if (sniffedForGen != genSnap || (isMaster && !sniffedIsMaster)) {
                        sniffedForGen = genSnap
                        sniffedIsMaster = isMaster
                        val hdrs = LinkedHashMap<String, String>()
                        request.requestHeaders?.forEach { (k, v) ->
                            if (!k.isNullOrBlank() && !v.isNullOrBlank()) hdrs[k] = v
                        }
                        if (!hdrs.keys.any { it.equals("Referer", true) }) {
                            val fallbackRef = serverReferers.getOrNull(serverIndex).orEmpty()
                            if (fallbackRef.isNotBlank()) hdrs["Referer"] = fallbackRef
                        }
                        if (!hdrs.keys.any { it.equals("User-Agent", true) }) {
                            hdrs["User-Agent"] = DESKTOP_UA
                        }
                        try {
                            val ck = CookieManager.getInstance().getCookie(reqUrl)
                            if (!ck.isNullOrBlank()) hdrs["Cookie"] = ck
                        } catch (_: Throwable) {}
                        pendingSniffRunnable?.let { handler.removeCallbacks(it) }
                        val embedKeySnap = serverUrls.getOrNull(serverIndex).orEmpty()
                        val cleanStreamUrl = MirrorSupport.cleanSniffedStreamUrl(reqUrl)
                        val r = Runnable {
                            if (embedKeySnap.isNotBlank()) {
                                sniffCache[embedKeySnap] = CachedSniff(
                                    streamUrl = cleanStreamUrl,
                                    headers = hdrs,
                                    expiresAt = System.currentTimeMillis() + SNIFF_CACHE_TTL_MS
                                )
                            }
                            switchToNativePlayer(cleanStreamUrl, hdrs, genSnap)
                        }
                        pendingSniffRunnable = r
                        // Switch immediately for master.m3u8; give 120ms grace for plain playlist/mp4 so master wins!
                        handler.postDelayed(r, if (isMaster) 0L else 120L)
                    }
                }
                if (usingIframeWrapper && !isDoodActive && isEmbedHtmlCandidate(request)) {
                    fetchAndInjectBridge(request)?.let { return it }
                }
                if (!isCaptchaReq && !isDoodActive && DohNetwork.isWebProxyEnabled() && request.method.equals("GET", ignoreCase = true)) {
                    DohNetwork.proxyWebRequest(request, DESKTOP_UA)?.let { return it }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                // Only main-frame errors should trigger reload/failover; subresource errors (favicons, beacons, blocked ads) must NOT switch servers!
                if (request.isForMainFrame && !hasControllableVideo && !captchaActive) {
                    if (autoReloadCount < 1) {
                        autoReloadCount++
                        startupStatusTv.text = "Memuat ulang stream…"
                        handler.postDelayed({ loadActiveServer() }, 800L)
                    } else {
                        autoFailoverToNextServer("Koneksi bermasalah")
                    }
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                if (request.isForMainFrame && !hasControllableVideo && !captchaActive) {
                    val code = errorResponse.statusCode
                    val reqUrl = request.url?.toString().orEmpty()
                    val isDoodUrl = MirrorSupport.identify(reqUrl).key == "dood" ||
                        MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key == "dood"
                    val isSameEmbedHost = allowedBaseDomain.isBlank() ||
                        AdBlockFilter.isSameSite(allowedBaseDomain, reqUrl) ||
                        MirrorSupport.identify(reqUrl).key == MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key
                    if ((code == 404 || code == 410) && isSameEmbedHost) {
                        val curSrvName = serverNames.getOrNull(serverIndex).orEmpty().ifBlank { "Server" }
                        android.util.Log.w("NontoninPlayer", "HTTP $code on main frame srv='$curSrvName' url=$reqUrl isDood=$isDoodUrl")
                        // For DoodStream, never trust a bare HTTP 404 alone (verify DOM via CHECK_CAPTCHA_OR_ERROR_JS first so a live player shell never exits!).
                        if (!isDoodUrl) {
                            notFoundServerIndices.add(serverIndex)
                            autoFailoverToNextServer("$curSrvName: video tidak ditemukan ($code)")
                        }
                    }
                }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                if (!webTouchPassthrough) {
                    view.evaluateJavascript(AdBlockFilter.HIDE_WEB_CONTROLS_JS, null)
                }
                view.evaluateJavascript(AdBlockFilter.ANTI_POPUP_JS, null)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progressBar.visibility = View.GONE
                val restartPref = if (intent.getBooleanExtra("startOver", false)) "true" else "false"
                view.evaluateJavascript("window.__mPreferRestart = $restartPref; if (window.__mSend) window.__mSend('setResumePref', $restartPref);", null)
                if (!webTouchPassthrough) {
                    view.evaluateJavascript(AdBlockFilter.HIDE_WEB_CONTROLS_JS, null)
                }
                view.evaluateJavascript(AdBlockFilter.ANTI_POPUP_JS, null)
                if (url.isNullOrBlank() || url == "about:blank") return
                if (hasControllableVideo && !webTouchPassthrough) {
                    view.evaluateJavascript(AdBlockFilter.HIDE_WEB_CONTROLS_JS, null)
                } else if (!hasControllableVideo && !webTouchPassthrough) {
                    // For DoodStream, hide the black curtain as soon as the page loads so Turnstile / play button is visible immediately
                    // and never gets killed by a slow-loading timeout failover to a dead mirror!
                    if (MirrorSupport.identify(serverUrls.getOrNull(serverIndex)).key == "dood" || MirrorSupport.identify(url).key == "dood") {
                        hideStartupCurtain()
                    }
                    handler.removeCallbacks(autoStartRetry)
                    autoStartAttempts = 0
                    handler.postDelayed(autoStartRetry, 450L)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (blockAdHostsOn || strictShieldOn) {
                    blockedCount++
                    // Silently blocked popup ad window
                    return false
                }
                return super.onCreateWindow(view, isDialog, isUserGesture, resultMsg)
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = View.GONE
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
                fullscreenContainer.visibility = View.VISIBLE
                webView?.visibility = View.GONE
                osdOverlay.bringToFront()
                nextEpCard.bringToFront()
                topBackBtn.bringToFront()
                topRightRow.bringToFront()
                quickBarScroll.bringToFront()
                hudOverlay.bringToFront()
                nobarOverlay?.bringToFront()
                pillView.bringToFront()
                cursor.hideNow()
                applyImmersiveMode()
            }

            override fun onHideCustomView() {
                exitCustomFullscreen()
            }
        }
    }

    private fun isEmbedHtmlCandidate(request: WebResourceRequest): Boolean {
        if (request.isForMainFrame) return false
        if (!request.method.equals("GET", ignoreCase = true)) return false
        val url = request.url?.toString() ?: return false
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val base = allowedBaseDomain
        if (base.isBlank() || !AdBlockFilter.isSameSite(base, url)) return false
        val accept = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value ?: ""
        if (!accept.contains("text/html", ignoreCase = true)) return false
        val path = (request.url?.path ?: "").lowercase()
        if (path.contains("/api/") || path.contains("/assets/")) return false
        return true
    }

    private fun fetchAndInjectBridge(request: WebResourceRequest): WebResourceResponse? {
        val urlStr = request.url?.toString() ?: return null
        var conn: HttpURLConnection? = null
        return try {
            conn = DohNetwork.openConnection(urlStr).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 12_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", DESKTOP_UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Encoding", "identity")
                request.requestHeaders?.forEach { (k, v) ->
                    if (k.equals("Referer", true) ||
                        k.equals("Origin", true) ||
                        k.equals("Accept-Language", true) ||
                        k.equals("Sec-Fetch-Dest", true) ||
                        k.equals("Sec-Fetch-Mode", true) ||
                        k.equals("Sec-Fetch-Site", true)
                    ) {
                        setRequestProperty(k, v)
                    }
                }
                val cookies = CookieManager.getInstance().getCookie(urlStr)
                if (!cookies.isNullOrBlank()) setRequestProperty("Cookie", cookies)
            }
            val code = conn.responseCode
            if (code != 200) return null
            val ct = conn.contentType ?: ""
            if (!ct.contains("text/html", ignoreCase = true)) return null

            val cm = CookieManager.getInstance()
            conn.headerFields?.forEach { (k, vals) ->
                if (k != null && k.equals("Set-Cookie", ignoreCase = true)) {
                    vals?.forEach { c -> if (!c.isNullOrBlank()) cm.setCookie(urlStr, c) }
                }
            }

            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val preStyle = AdBlockFilter.PRE_BLACK_STYLE_TAG
            val tag = "<script>${AdBlockFilter.IFRAME_BRIDGE_JS}</script>"
            val lower = html.lowercase()
            val headEndIdx = lower.indexOf("</head>")
            val withStyle = if (headEndIdx >= 0) {
                html.substring(0, headEndIdx) + preStyle + html.substring(headEndIdx)
            } else {
                preStyle + html
            }
            val lower2 = withStyle.lowercase()
            val bodyIdx = lower2.lastIndexOf("</body>")
            val htmlIdx = lower2.lastIndexOf("</html>")
            val injected = when {
                bodyIdx >= 0 -> withStyle.substring(0, bodyIdx) + tag + withStyle.substring(bodyIdx)
                htmlIdx >= 0 -> withStyle.substring(0, htmlIdx) + tag + withStyle.substring(htmlIdx)
                else -> withStyle + tag
            }

            val respHeaders = LinkedHashMap<String, String>()
            conn.headerFields?.forEach { (k, vals) ->
                if (k == null || vals.isNullOrEmpty()) return@forEach
                val lk = k.lowercase()
                if (lk == "content-security-policy" ||
                    lk == "content-security-policy-report-only" ||
                    lk == "x-frame-options" ||
                    lk == "content-encoding" ||
                    lk == "content-length" ||
                    lk == "transfer-encoding" ||
                    lk == "set-cookie"
                ) return@forEach
                respHeaders[k] = vals.joinToString(", ")
            }

            val bytes = injected.toByteArray(Charsets.UTF_8)
            WebResourceResponse("text/html", "UTF-8", 200, "OK", respHeaders, ByteArrayInputStream(bytes))
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun exitCustomFullscreen() {
        val v = customView ?: return
        fullscreenContainer.removeView(v)
        fullscreenContainer.visibility = View.GONE
        webView?.visibility = View.VISIBLE
        customView = null
        try { customViewCallback?.onCustomViewHidden() } catch (_: Exception) {}
        customViewCallback = null
        applyImmersiveMode()
    }

    private fun handleBackNavigation() {
        when {
            nobarOverlay?.isDrawerOpen() == true -> nobarOverlay?.closeDrawer()
            quickBarScroll.visibility == View.VISIBLE -> toggleQuickBar(false)
            webTouchPassthrough -> setWebTouchMode(false)
            customView != null -> exitCustomFullscreen()
            else -> finish()
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        pillView.requestApplyInsets()
        topBackBtn.requestApplyInsets()
        topRightRow.requestApplyInsets()
        quickBarScroll.requestApplyInsets()
        osdOverlay.requestApplyInsets()
        applyImmersiveMode()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !isInPictureInPictureMode) {
            applyImmersiveMode()
        }
    }

    private fun isPointInView(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val r = Rect()
        view.getGlobalVisibleRect(r)
        return r.contains(x.toInt(), y.toInt())
    }

    private fun isTouchingOsdControl(ev: MotionEvent): Boolean {
        if (nextEpCard.visibility == View.VISIBLE && isPointInChild(nextEpCard, ev.rawX, ev.rawY)) return true
        if (quickBarScroll.visibility == View.VISIBLE) return true
        if (isPointInView(topBackBtn, ev.rawX, ev.rawY) || isPointInView(topRightRow, ev.rawX, ev.rawY)) return true
        if (osdOverlay.visibility != View.VISIBLE) return false
        return isPointInChild(osdTopBar, ev.rawX, ev.rawY) ||
            isPointInChild(osdCenterRow, ev.rawX, ev.rawY) ||
            isPointInChild(osdBottomBar, ev.rawX, ev.rawY)
    }

    private fun isPointInChild(view: View, x: Float, y: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val r = Rect()
        view.getGlobalVisibleRect(r)
        return r.contains(x.toInt(), y.toInt())
    }

    private fun cancelChildTouches(ev: MotionEvent) {
        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (UiStyle.isTv(this)) {
            return super.dispatchTouchEvent(ev)
        }

        // Always let Nobar pill & open Chat drawer receive touches directly
        if (nobarOverlay?.isTouchingNobarUi(ev) == true) {
            return super.dispatchTouchEvent(ev)
        }

        if (isTouchingOsdControl(ev) && dragMode == 0) {
            return super.dispatchTouchEvent(ev)
        }

        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x
            downY = ev.y
            lastDragY = ev.y
            dragMode = 0
            doubleTapConsumed = false
            volumeAcc = 0f
        }

        val absorbVideoTouches = hasControllableVideo && !webTouchPassthrough

        gestureDetector.onTouchEvent(ev)
        if (doubleTapConsumed) {
            if (!absorbVideoTouches && ev.actionMasked == MotionEvent.ACTION_DOWN) {
                cancelChildTouches(ev)
            }
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                doubleTapConsumed = false
            }
            return true
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (swipeGesturesOn) {
                    val dxTotal = ev.x - downX
                    val dyTotal = ev.y - downY
                    if (dragMode == 0 && abs(dyTotal) > touchSlop && abs(dyTotal) > abs(dxTotal) * 1.25f) {
                        dragMode = if (downX < root.width / 2f) 1 else 2
                        if (!absorbVideoTouches) cancelChildTouches(ev)
                        hudOverlay.cancelHide()
                    }
                    if (dragMode != 0) {
                        val h = root.height.toFloat().coerceAtLeast(300f)
                        val deltaY = lastDragY - ev.y
                        lastDragY = ev.y
                        if (dragMode == 1) adjustBrightness(deltaY / h) else adjustVolume(deltaY / h)
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragMode != 0) {
                    dragMode = 0
                    return true
                }
            }
        }

        // In active OSD playback mode, consume raw video-surface touches so WebView never pauses on single tap.
        return if (absorbVideoTouches) true else super.dispatchTouchEvent(ev)
    }

    private fun adjustBrightness(fractionDelta: Float) {
        if (currentBrightness < 0f) {
            val lpB = window.attributes.screenBrightness
            currentBrightness = if (lpB in 0f..1f) lpB else {
                try {
                    Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                } catch (_: Exception) {
                    0.5f
                }
            }
        }
        currentBrightness = (currentBrightness + fractionDelta * 1.3f).coerceIn(0.05f, 1.0f)
        val lp = window.attributes
        lp.screenBrightness = currentBrightness
        window.attributes = lp
        hudOverlay.showBrightness((currentBrightness * 100).toInt())
    }

    private fun adjustVolume(fractionDelta: Float) {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volumeAcc += fractionDelta * max * 1.3f
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (abs(volumeAcc) >= 1f) {
            val steps = volumeAcc.toInt()
            volumeAcc -= steps
            val next = (cur + steps).coerceIn(0, max)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
            hudOverlay.showVolume((next * 100) / max)
        } else {
            hudOverlay.showVolume((cur * 100) / max)
        }
    }

    private fun injectTap(x: Float, y: Float) {
        val downTime = SystemClock.uptimeMillis()
        val targetView: View = if (customView != null) fullscreenContainer else (webView ?: return)
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(downTime, downTime + 45, MotionEvent.ACTION_UP, x, y, 0)
        targetView.dispatchTouchEvent(down)
        targetView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode

        if (quickBarScroll.visibility == View.VISIBLE) {
            if (event.action == KeyEvent.ACTION_DOWN && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU)) {
                toggleQuickBar(false)
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (event.action == KeyEvent.ACTION_DOWN && code == KeyEvent.KEYCODE_MENU) {
            toggleQuickBar(true)
            return true
        }

        if (event.action == KeyEvent.ACTION_DOWN) {
            when (code) {
                KeyEvent.KEYCODE_MEDIA_NEXT,
                KeyEvent.KEYCODE_CHANNEL_UP,
                KeyEvent.KEYCODE_PROG_YELLOW,
                KeyEvent.KEYCODE_BUTTON_R1 -> {
                    if (episodeUrls.isNotEmpty() && episodeIndex + 1 in episodeUrls.indices) {
                        switchEpisode(episodeIndex + 1)
                        return true
                    }
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_BUTTON_L1 -> {
                    if (episodeUrls.isNotEmpty() && episodeIndex - 1 in episodeUrls.indices) {
                        switchEpisode(episodeIndex - 1)
                        return true
                    }
                }
                KeyEvent.KEYCODE_PROG_GREEN,
                KeyEvent.KEYCODE_INFO -> {
                    toggleQuickBar(quickBarScroll.visibility != View.VISIBLE)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    togglePlayPause()
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    performSeekDelta(seekStepSec, showSide = true, isRight = true, accumSec = seekStepSec)
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    performSeekDelta(-seekStepSec, showSide = true, isRight = false, accumSec = seekStepSec)
                    showOsd()
                    return true
                }
            }
        }

        // When OSD controls (Quality, Server, Speed, Next Ep, Play/Pause) are visible,
        // let D-pad & OK/Enter navigate and click buttons normally instead of swallowing keys!
        if (osdOverlay.visibility == View.VISIBLE && event.action == KeyEvent.ACTION_DOWN &&
            code in setOf(
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,
                KeyEvent.KEYCODE_ENTER
            )
        ) {
            handler.removeCallbacks(hideOsd)
            handler.postDelayed(hideOsd, 6000L)
            if (osdOverlay.findFocus() == null) {
                osdCenterRow.getChildAt(1)?.requestFocus() ?: osdTopBar.getChildAt(0)?.requestFocus()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (hasControllableVideo && event.action == KeyEvent.ACTION_DOWN) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    showOsd()
                    osdTopBar.getChildAt(0)?.requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val step = if (event.repeatCount > 2) seekStepSec * 3 else seekStepSec
                    performSeekDelta(step, showSide = true, isRight = true, accumSec = step)
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val step = if (event.repeatCount > 2) seekStepSec * 3 else seekStepSec
                    performSeekDelta(-step, showSide = true, isRight = false, accumSec = step)
                    showOsd()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    togglePlayPause()
                    showOsd()
                    return true
                }
            }
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) lastBackDown = SystemClock.uptimeMillis()
                else if (SystemClock.uptimeMillis() - lastBackDown > 500) {
                    toggleQuickBar(true)
                    return true
                }
                return true
            } else if (event.action == KeyEvent.ACTION_UP) {
                if (SystemClock.uptimeMillis() - lastBackDown <= 500) {
                    handleBackNavigation()
                }
                return true
            }
        }

        if (!cursorMode && event.action == KeyEvent.ACTION_DOWN &&
            code in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        ) {
            cursorMode = true
        }

        if (cursorMode && !hasControllableVideo) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (code == lastDpadKey) dpadRepeatCount++ else { lastDpadKey = code; dpadRepeatCount = 0 }
                val step = (20f + (dpadRepeatCount * 5f)).coerceAtMost(64f)
                when (code) {
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (cursor.cursorY <= dp(120).toFloat()) {
                            toggleQuickBar(true)
                            return true
                        }
                        val (sx, sy) = cursor.moveBy(0f, -step)
                        if (sy != 0) webView?.scrollBy(sx, sy)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        val (sx, sy) = cursor.moveBy(0f, step)
                        if (sy != 0) webView?.scrollBy(sx, sy)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        val (sx, sy) = cursor.moveBy(-step, 0f)
                        if (sx != 0) webView?.scrollBy(sx, sy)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        val (sx, sy) = cursor.moveBy(step, 0f)
                        if (sx != 0) webView?.scrollBy(sx, sy)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        cursor.bumpVisibility()
                        injectTap(cursor.cursorX, cursor.cursorY)
                        return true
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP && code == lastDpadKey) {
                dpadRepeatCount = 0
            }
        }

        return super.dispatchKeyEvent(event)
    }

    private fun saveWatchRecord(posMs: Long, durMs: Long) {
        if (!rememberResumeOn || mediaLink.isBlank()) return
        WatchHistoryStore.save(
            this,
            WatchRecord(
                mediaLink = mediaLink,
                title = mediaTitle.ifBlank { movieTitle },
                thumbnail = mediaThumb,
                isSeries = isSeries,
                positionMs = posMs,
                durationMs = durMs,
                season = seasonKey,
                episodeNo = episodeNo,
                episodeTitle = episodeTitle,
                episodeUrl = episodeUrl,
                serverIndex = serverIndex,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    private fun fmtTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null" || raw == "\"\"") return ""
        return try {
            JSONObject("{\"v\":$raw}").optString("v")
        } catch (_: Exception) {
            ""
        }
    }

    override fun onPause() {
        if (rememberResumeOn && mediaLink.isNotBlank() && currentPosMs > 0L) {
            WatchHistoryStore.updateProgress(this, mediaLink, currentPosMs, currentDurMs)
        }
        if (!isInPictureInPictureMode) {
            rpcAllowed = false
            lastDiscordPlayingState = null
            lastDiscordPushAt = 0L
            handler.removeCallbacks(statePoll)
            handler.removeCallbacks(autoStartRetry)
            handler.removeCallbacks(startupFallbackRun)
            DiscordPresenceClient.clearPresence()
            try { exoPlayer?.pause() } catch (_: Throwable) {}
            try {
                webView?.onPause()
                webView?.pauseTimers()
            } catch (_: Exception) {}
        }
        super.onPause()
    }

    override fun onStop() {
        if (rememberResumeOn && mediaLink.isNotBlank() && currentPosMs > 0L) {
            WatchHistoryStore.updateProgress(this, mediaLink, currentPosMs, currentDurMs)
            TvChannelsHelper.syncWatchNextInBackground(this)
        }
        if (!isInPictureInPictureMode) {
            rpcAllowed = false
            lastDiscordPlayingState = null
            lastDiscordPushAt = 0L
            DiscordPresenceClient.clearPresence()
        }
        handler.removeCallbacks(statePoll)
        handler.removeCallbacks(autoStartRetry)
        handler.removeCallbacks(startupFallbackRun)
        try { exoPlayer?.pause() } catch (_: Throwable) {}
        try {
            webView?.onPause()
            webView?.pauseTimers()
        } catch (_: Exception) {}
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        nobarOverlay?.session?.reconnectNow()
        NobarLobbyManager.reconnectIfNeeded()
        rpcAllowed = true
        lastDiscordPlayingState = null
        lastDiscordPushAt = 0L
        try {
            if (nativeActive && isVideoPlaying) exoPlayer?.play()
            if (!nativeActive) {
                webView?.resumeTimers()
                webView?.onResume()
            }
        } catch (_: Exception) {}
        handler.removeCallbacks(statePoll)
        handler.post(statePoll)
        applyImmersiveMode()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == CloudflareVerifyActivity.RESULT_VERIFIED && resultCode == CloudflareVerifyActivity.RESULT_VERIFIED) {
            showPill("Terverifikasi — memuat stream…")
            loadActiveServer()
        }
    }

    override fun onDestroy() {
        val overlay = nobarOverlay
        if (overlay != null && !isChangingConfigurations && overlay.session.isHost && !overlay.isExplicitLeaveGroup()) {
            // Host left the MP4 player -> pull all group members back to Lobby too
            NobarLobbyManager.stopMediaByHost()
            if (!NobarLobbyManager.isActive) {
                overlay.sendSync("stop_media", false, 0L)
            }
        }
        NobarLobbyManager.playerActive = false
        rpcAllowed = false
        try {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        } catch (_: Throwable) {}
        networkCallback = null
        nobarOverlay?.close()
        nobarOverlay = null
        DiscordPresenceClient.clearPresence()
        handler.removeCallbacksAndMessages(null)
        hudOverlay.hideNow()
        releaseNativePlayer()
        webView?.let { wv ->
            try { wv.stopLoading() } catch (_: Exception) {}
            try { wv.loadUrl("about:blank") } catch (_: Exception) {}
            try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Exception) {}
            try { wv.removeAllViews() } catch (_: Exception) {}
            try { wv.destroy() } catch (_: Exception) {}
        }
        webView = null
        super.onDestroy()
    }
}
