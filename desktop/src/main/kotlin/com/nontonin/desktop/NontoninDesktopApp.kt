package com.nontonin.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Surface
import androidx.compose.material.Text
import androidx.compose.material.darkColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.jetbrains.skia.Font as SkiaFont
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.Typeface
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas

object DesktopColors {
    val Bg = Color(0xFF08080A)
    val Surface = Color(0xFF121218)
    val Elevated = Color(0xFF181822)
    val Border = Color(0x18FFFFFF)
    val BorderStrong = Color(0x40FFFFFF)
    val Accent = Color(0xFFE50914)
    val TextPrimary = Color(0xFFF4F4F6)
    val TextSecondary = Color(0xFFA1A1AA)
    val TextMuted = Color(0xFF71717A)
}

@Composable
fun NontoninDesktopTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colors = darkColors(
            primary = DesktopColors.Accent,
            background = DesktopColors.Bg,
            surface = DesktopColors.Surface,
            onPrimary = Color.White,
            onBackground = DesktopColors.TextPrimary,
            onSurface = DesktopColors.TextPrimary
        ),
        content = content
    )
}

@Composable
fun NontoninDesktopApp(
    shortcuts: Flow<DesktopShortcut>,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    initialHomeData: DesktopHomeData? = null,
    initialSelectedDetail: DesktopMediaDetail? = null,
    preloadedHeroTrailerFrame: ImageBitmap? = null
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(DesktopTab.HOME) }
    var searchQuery by remember { mutableStateOf("") }
    var searchActive by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }

    var homeData by remember { mutableStateOf(initialHomeData) }
    var homeLoading by remember { mutableStateOf(initialHomeData == null) }
    var homeError by remember { mutableStateOf("") }

    var browseItems by remember { mutableStateOf<List<DesktopMediaItem>>(emptyList()) }
    var browseLoading by remember { mutableStateOf(false) }
    var browsePage by remember { mutableIntStateOf(1) }
    var browseLoadingMore by remember { mutableStateOf(false) }
    var browseGenre by remember { mutableStateOf("Semua") }
    var browseYear by remember { mutableStateOf("Semua") }
    var searchHistoryVersion by remember { mutableIntStateOf(0) }
    var watchlistVersion by remember { mutableIntStateOf(0) }
    var historyVersion by remember { mutableIntStateOf(0) }
    var autoTrailerOn by remember { mutableStateOf(DesktopStateStore.autoTrailerEnabled) }
    var discordRpcOn by remember { mutableStateOf(false) }
    var heroTrailerPaused by remember { mutableStateOf(false) }
    var heroTrailerMuted by remember { mutableStateOf(DesktopStateStore.heroTrailerMuted) }
    var heroTrailerKey by remember { mutableStateOf("") }
    var heroLogoUrl by remember { mutableStateOf(initialHomeData?.hero?.firstOrNull()?.logoUrl.orEmpty()) }
    var heroEnrichedMap by remember { mutableStateOf<Map<String, DesktopMediaItem>>(emptyMap()) }
    var verifyModalUrl by remember { mutableStateOf<String?>(null) }
    val autoPromptedHosts = remember { mutableSetOf<String>() }
    var startupChecking by remember { mutableStateOf(initialHomeData == null) }
    var startupBlockedUrl by remember { mutableStateOf("") }

    var heroIdx by remember { mutableIntStateOf(0) }
    var heroHovered by remember { mutableStateOf(false) }

    var selectedItem by remember { mutableStateOf(initialSelectedDetail?.item) }
    var selectedDetail by remember { mutableStateOf(initialSelectedDetail) }
    var detailLoading by remember { mutableStateOf(false) }
    var playingStatus by remember { mutableStateOf(false) }
    var launchCurtainVisible by remember { mutableStateOf(false) }
    var launchCurtainTitle by remember { mutableStateOf("") }

    // Active In-App Player session state
    data class ActivePlayback(
        val item: DesktopMediaItem,
        val stream: DesktopPlayableStream,
        val servers: List<DesktopServer>,
        val serverIdx: Int,
        val episode: DesktopEpisode?,
        val episodes: List<DesktopEpisode>,
        val seasonKey: String,
        val startSec: Int,
        val nobar: DesktopNobarLaunch? = null
    )
    var activePlayback by remember { mutableStateOf<ActivePlayback?>(null) }

    var showSettings by remember { mutableStateOf(false) }
    var showNobarHub by remember { mutableStateOf(false) }
    var showNobarLobby by remember { mutableStateOf(false) }
    var nobarGroup by remember { mutableStateOf<DesktopNobarLaunch?>(null) }
    var lobbyConnected by remember { mutableStateOf(false) }
    var lobbyIsHost by remember { mutableStateOf(false) }
    var lobbyMode by remember { mutableStateOf(com.nontonin.app.NobarClient.MODE_HOST) }
    var lobbyMediaTitle by remember { mutableStateOf("") }
    var lobbyMembers by remember { mutableStateOf<List<com.nontonin.app.NobarMember>>(emptyList()) }
    var lobbyChat by remember { mutableStateOf<List<com.nontonin.app.NobarChatMessage>>(emptyList()) }
    var lobbySessionRef by remember { mutableStateOf<com.nontonin.app.NobarSession?>(null) }
    var showNobarJoin by remember { mutableStateOf(false) }
    var nobarCreateTarget by remember { mutableStateOf<Triple<com.nontonin.app.NobarMedia, Long, (DesktopNobarLaunch) -> Unit>?>(null) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    val homeListState = rememberLazyListState()
    val isScrolled by remember {
        derivedStateOf {
            homeListState.firstVisibleItemIndex > 0 || homeListState.firstVisibleItemScrollOffset > 36
        }
    }

    fun showToast(msg: String) {
        toastMsg = msg
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2600L)
            toastMsg = null
        }
    }

    fun refreshHome() {
        scope.launch {
            homeLoading = true
            homeError = ""
            try {
                homeData = NontoninDesktopApi.loadHome()
                heroIdx = 0
            } catch (t: Throwable) {
                homeError = t.message ?: "Gagal memuat katalog"
            } finally {
                homeLoading = false
            }
        }
    }

    fun refreshBrowse(tab: DesktopTab, query: String, genre: String = browseGenre, year: String = browseYear) {
        scope.launch {
            browseLoading = true
            browsePage = 1
            if (query.trim().length >= 2) {
                DesktopStateStore.addSearchHistory(query.trim())
                searchHistoryVersion++
            }
            browseItems = NontoninDesktopApi.loadBrowsePage(tab, query, 1, genre, year)
            browseLoading = false
        }
    }

    fun loadMoreBrowse() {
        if (browseLoadingMore || activeTab == DesktopTab.WATCHLIST) return
        scope.launch {
            browseLoadingMore = true
            val nextPage = browsePage + 1
            val more = NontoninDesktopApi.loadBrowsePage(activeTab, searchQuery, nextPage, browseGenre, browseYear)
            if (more.isNotEmpty()) {
                browseItems = (browseItems + more).distinctBy { it.id }
                browsePage = nextPage
            }
            browseLoadingMore = false
        }
    }

    fun retrySourceLookup(item: DesktopMediaItem, manualQuery: String = "") {
        val targetQ = manualQuery.trim().ifBlank { item.title }
        detailLoading = true
        selectedDetail = (selectedDetail ?: DesktopMediaDetail(item = item)).copy(
            sourceStatus = DesktopSourceStatus.LOADING,
            sourceMessage = ""
        )
        scope.launch {
            val srcRes = DesktopScraper.resolveSourceWithStatus(targetQ, item.isSeries, item.isAnime)
            if (selectedItem?.id == item.id) {
                selectedDetail = (selectedDetail ?: DesktopMediaDetail(item = item)).copy(
                    scraped = srcRes.detail,
                    sourceStatus = srcRes.status,
                    sourceMessage = srcRes.message,
                    sourceBlockedUrl = srcRes.blockedUrl,
                    trailerKey = (selectedDetail?.trailerKey).orEmpty().ifBlank { srcRes.detail?.trailerKey.orEmpty() }
                )
                detailLoading = false
            }
        }
    }

    fun triggerVerify(url: String, force: Boolean = false) {
        if (url.isBlank()) return
        val host = try { java.net.URI(url).host.orEmpty().lowercase() } catch (_: Throwable) { url }
        if (!force && !autoPromptedHosts.add(host)) return
        val launched = DesktopVerifyWindow.openVerifyWindow(url) { verifiedUrl, cookie, ua ->
            scope.launch {
                DesktopCoreBridge.onVerified(verifiedUrl, cookie, ua)
                autoPromptedHosts.remove(host)
                startupBlockedUrl = ""
                showToast("Terverifikasi — memuat katalog…")
                if (homeData == null || activeTab == DesktopTab.HOME) refreshHome()
                else refreshBrowse(activeTab, searchQuery)
                selectedItem?.let { retrySourceLookup(it) }
            }
        }
        if (!launched) {
            verifyModalUrl = url
        } else {
            showToast("Selesaikan verifikasi Cloudflare — app akan otomatis lanjut!")
        }
    }

    fun openDetail(item: DesktopMediaItem) {
        selectedItem = item
        selectedDetail = DesktopMediaDetail(
            item = item,
            trailerKey = item.trailerKey,
            trailerMp4Url = NontoninDesktopApi.trailerMp4Url(item.trailerKey),
            sourceStatus = DesktopSourceStatus.LOADING
        )
        detailLoading = true
        scope.launch {
            val loaded = NontoninDesktopApi.loadDetail(item)
            if (selectedItem?.id == item.id) {
                selectedDetail = loaded.copy(sourceStatus = DesktopSourceStatus.LOADING)
            }
            val srcRes = DesktopScraper.resolveItemSource(item)
            if (selectedItem?.id == item.id) {
                val baseDetail = selectedDetail ?: loaded
                val patchedItem = if (baseDetail.item.overview.isBlank() && !srcRes.detail?.synopsis.isNullOrBlank()) {
                    baseDetail.item.copy(overview = srcRes.detail!!.synopsis)
                } else baseDetail.item
                selectedDetail = baseDetail.copy(
                    item = patchedItem,
                    scraped = srcRes.detail,
                    sourceStatus = srcRes.status,
                    sourceMessage = srcRes.message,
                    sourceBlockedUrl = srcRes.blockedUrl,
                    trailerKey = baseDetail.trailerKey.ifBlank { srcRes.detail?.trailerKey.orEmpty() }
                )
                detailLoading = false
                if (srcRes.status == DesktopSourceStatus.BLOCKED && srcRes.blockedUrl.isNotBlank()) {
                    triggerVerify(srcRes.blockedUrl, force = false)
                }
            }
        }
    }

    fun toggleWatchlist(item: DesktopMediaItem) {
        val added = DesktopStateStore.toggleWatchlist(item)
        watchlistVersion++
        if (activeTab == DesktopTab.WATCHLIST && searchQuery.isBlank()) {
            browseItems = DesktopStateStore.listWatchlist()
        }
        showToast(if (added) "Ditambahkan ke Daftar Saya" else "Dihapus dari Daftar Saya")
    }

    fun playMedia(
        item: DesktopMediaItem,
        chosenServer: DesktopServer? = null,
        episode: DesktopEpisode? = null,
        knownScraped: DesktopScrapedDetail? = null,
        nobar: DesktopNobarLaunch? = null,
        overrideStartSec: Int? = null,
        overrideSeasonKey: String? = null,
        overrideEpisodeNo: Int? = null,
        broadcastNobar: Boolean = false
    ) {
        if (playingStatus) return
        playingStatus = true
        launchCurtainTitle = if (episode != null) "${item.title} — Ep ${episode.number}" else item.title
        launchCurtainVisible = true
        val startedAt = System.currentTimeMillis()
        scope.launch {
            try {
                val sc = knownScraped ?: DesktopScraper.resolveItemSource(item).detail
                val rec = DesktopStateStore.getHistory(item.id)
                val seasonKey = episode?.season
                    ?: overrideSeasonKey?.takeIf { k -> k.isNotBlank() && sc?.seasons?.containsKey(k) == true }
                    ?: overrideSeasonKey?.takeIf { it.isNotBlank() }?.let { want ->
                        sc?.seasons?.keys?.firstOrNull { it.contains(want, ignoreCase = true) }
                    }
                    ?: rec?.seasonKey?.takeIf { sc?.seasons?.containsKey(it) == true }
                    ?: sc?.seasons?.keys?.firstOrNull().orEmpty()
                val episodes = if (seasonKey.isNotBlank()) sc?.seasons?.get(seasonKey).orEmpty() else emptyList()
                val targetEp = episode ?: if (sc?.isSeries == true && episodes.isNotEmpty()) {
                    when {
                        overrideEpisodeNo != null && overrideEpisodeNo > 0 ->
                            episodes.firstOrNull { it.number == overrideEpisodeNo } ?: episodes.first()
                        rec != null ->
                            episodes.firstOrNull { it.number == rec.episodeNo } ?: episodes.first()
                        else -> episodes.first()
                    }
                } else null
                val serverList = if (targetEp != null) {
                    DesktopScraper.fetchEpisodePlayers(targetEp.url).ifEmpty { sc?.players.orEmpty() }
                } else {
                    sc?.players.orEmpty()
                }
                val targetServer = chosenServer ?: serverList.firstOrNull()
                if (targetServer == null) {
                    launchCurtainVisible = false
                    showToast("Sumber stream belum tersedia — coba buka Detail")
                    return@launch
                }
                val srvIdx = serverList.indexOfFirst { it.embedUrl == targetServer.embedUrl }.coerceAtLeast(0)
                val playable = DesktopScraper.resolvePlayableStream(targetServer)
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 240L) delay(240L - elapsed)
                val startSec = overrideStartSec ?: if (rec != null && (targetEp == null || rec.episodeNo == targetEp.number)) rec.positionSec else 0
                if (broadcastNobar && nobar != null && (lobbyIsHost || lobbyMode == com.nontonin.app.NobarClient.MODE_ALL)) {
                    val media = com.nontonin.app.NobarMedia(
                        title = item.title,
                        subtitle = if (targetEp != null) "Ep ${targetEp.number}" else item.year,
                        link = item.id,
                        poster = item.posterUrl,
                        isSeries = sc?.isSeries == true || targetEp != null,
                        season = seasonKey,
                        episode = targetEp?.number?.takeIf { it > 0 }?.toString().orEmpty(),
                        episodeTitle = targetEp?.title.orEmpty(),
                        serverIndex = srvIdx,
                        serverNames = serverList.map { it.label },
                        serverUrls = serverList.map { it.embedUrl },
                        isAnime = item.isAnime
                    )
                    lobbyMediaTitle = media.title
                    lobbySessionRef?.sendSync("change_media", true, startSec * 1000L, media)
                }
                DesktopStateStore.recordWatch(
                    item = item,
                    seasonKey = seasonKey,
                    episodeNo = targetEp?.number ?: 0,
                    episodeLabel = targetEp?.title.orEmpty(),
                    episodeUrl = targetEp?.url.orEmpty(),
                    positionSec = startSec,
                    serverLabel = targetServer.label
                )
                historyVersion++
                DesktopDiscordRpc.updateWatching(
                    title = if (targetEp != null) "${item.title} · Ep ${targetEp.number}" else item.title,
                    posterUrl = item.backdropUrl.ifBlank { item.posterUrl },
                    fallbackPosterUrl = item.posterUrl
                )
                activePlayback = ActivePlayback(
                    item = item,
                    stream = playable,
                    servers = serverList,
                    serverIdx = srvIdx,
                    episode = targetEp,
                    episodes = episodes,
                    seasonKey = seasonKey,
                    startSec = startSec,
                    nobar = nobar
                )
                delay(80L)
                launchCurtainVisible = false
            } catch (t: Throwable) {
                launchCurtainVisible = false
                showToast(t.message ?: "Gagal menyiapkan stream")
            } finally {
                playingStatus = false
            }
        }
    }

    DisposableEffect(nobarGroup?.code, nobarGroup?.clientId) {
        val grp = nobarGroup
        if (grp == null) {
            lobbySessionRef = null
            lobbyConnected = false
            lobbyMembers = emptyList()
            lobbyChat = emptyList()
            lobbyMediaTitle = ""
            onDispose {}
        } else {
            lobbyIsHost = grp.isHost
            val s = com.nontonin.app.NobarSession(grp.code, grp.name, grp.clientId, object : com.nontonin.app.NobarListener {
                override fun onConnected(welcome: com.nontonin.app.NobarWelcome) {
                    javax.swing.SwingUtilities.invokeLater {
                        lobbyConnected = true
                        lobbyIsHost = welcome.isHost
                        lobbyMode = welcome.controlMode
                        lobbyMembers = welcome.members
                        lobbyChat = welcome.chat
                        val hasMedia = welcome.media.link.isNotBlank() || welcome.media.serverUrls.isNotEmpty()
                        lobbyMediaTitle = if (hasMedia) welcome.media.title else ""
                        if (!welcome.isHost && hasMedia && activePlayback == null) {
                            val startSec = (welcome.playback.estimatedPositionMs(lobbySessionRef?.serverTimeOffsetMs ?: 0L) / 1000L).toInt()
                            val pItem = DesktopMediaItem(
                                id = welcome.media.link.ifBlank { welcome.media.title },
                                title = welcome.media.title,
                                overview = "",
                                posterUrl = welcome.media.poster,
                                backdropUrl = welcome.media.poster,
                                year = "",
                                rating = "",
                                isSeries = welcome.media.isSeries,
                                isAnime = welcome.media.isAnime
                            )
                            showNobarLobby = false
                            playMedia(pItem, nobar = grp, overrideStartSec = startSec, overrideSeasonKey = welcome.media.season.ifBlank { null }, overrideEpisodeNo = welcome.media.episode.toIntOrNull())
                        }
                    }
                }
                override fun onMembers(hostId: String, members: List<com.nontonin.app.NobarMember>) {
                    javax.swing.SwingUtilities.invokeLater {
                        lobbyIsHost = hostId == grp.clientId
                        lobbyMembers = members
                    }
                }
                override fun onSync(action: String, byId: String, byName: String, playback: com.nontonin.app.NobarPlayback, media: com.nontonin.app.NobarMedia?, serverTime: Long) {
                    if (action == "change_media" && media != null && (media.link.isNotBlank() || media.serverUrls.isNotEmpty())) {
                        javax.swing.SwingUtilities.invokeLater {
                            lobbyMediaTitle = media.title
                            if (byId != grp.clientId && activePlayback == null) {
                                val startSec = (playback.estimatedPositionMs(lobbySessionRef?.serverTimeOffsetMs ?: 0L) / 1000L).toInt()
                                val pItem = DesktopMediaItem(
                                    id = media.link.ifBlank { media.title },
                                    title = media.title,
                                    overview = "",
                                    posterUrl = media.poster,
                                    backdropUrl = media.poster,
                                    year = "",
                                    rating = "",
                                    isSeries = media.isSeries,
                                    isAnime = media.isAnime
                                )
                                showNobarLobby = false
                                showToast("$byName memilih ${media.title}")
                                playMedia(pItem, nobar = grp, overrideStartSec = startSec, overrideSeasonKey = media.season.ifBlank { null }, overrideEpisodeNo = media.episode.toIntOrNull())
                            }
                        }
                    }
                }
                override fun onChat(message: com.nontonin.app.NobarChatMessage) {
                    javax.swing.SwingUtilities.invokeLater {
                        lobbyChat = (lobbyChat + message).takeLast(60)
                    }
                }
                override fun onModeChanged(controlMode: String, by: String) {
                    javax.swing.SwingUtilities.invokeLater { lobbyMode = controlMode }
                }
                override fun onDisconnected(reason: String, willReconnect: Boolean) {
                    javax.swing.SwingUtilities.invokeLater { lobbyConnected = false }
                }
            })
            lobbySessionRef = s
            s.connect()
            onDispose {
                s.close()
                lobbySessionRef = null
            }
        }
    }

    var availableUpdate by remember { mutableStateOf<DesktopUpdater.ReleaseInfo?>(null) }

    LaunchedEffect(Unit) {
        scope.launch {
            val info = DesktopUpdater.checkForUpdate()
            if (info != null && info.isNewer && (info.isMandatory || !DesktopUpdater.isDismissed(info.tagName))) {
                availableUpdate = info
            }
        }
        if (initialHomeData == null) {
            // 1. Check Cloudflare verification FIRST before fetching categories/trending!
            startupChecking = true
            val blocked = DesktopScraper.checkBlockedMirrorUrl()
            startupChecking = false
            if (!blocked.isNullOrBlank()) {
                startupBlockedUrl = blocked
                triggerVerify(blocked, force = false)
            } else {
                startupBlockedUrl = ""
                refreshHome()
            }
        }
    }

    LaunchedEffect(activeTab, watchlistVersion) {
        if (activeTab != DesktopTab.HOME && searchQuery.isBlank()) {
            refreshBrowse(activeTab, "")
        }
    }

    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.isNotEmpty()) {
            delay(320L)
            refreshBrowse(activeTab, q)
        } else if (activeTab != DesktopTab.HOME) {
            refreshBrowse(activeTab, "")
        }
    }

    LaunchedEffect(homeData?.hero) {
        val pool = homeData?.hero ?: return@LaunchedEffect
        pool.forEach { raw ->
            launch {
                val enr = NontoninDesktopApi.enrichItem(raw)
                if (enr != raw) {
                    heroEnrichedMap = heroEnrichedMap + (raw.id to enr)
                }
                if (enr.backdropUrl.isNotBlank()) DesktopImageCache.load(enr.backdropUrl)
                if (enr.logoUrl.isNotBlank()) DesktopImageCache.load(enr.logoUrl)
            }
        }
    }

    LaunchedEffect(homeData?.hero, heroIdx) {
        val pool = homeData?.hero ?: return@LaunchedEffect
        if (pool.isEmpty()) return@LaunchedEffect
        val safe = heroIdx.coerceIn(0, pool.lastIndex)
        val activeItem = heroEnrichedMap[pool[safe].id] ?: pool[safe]
        heroLogoUrl = activeItem.logoUrl
        heroTrailerKey = activeItem.trailerKey
        val enriched = NontoninDesktopApi.enrichItem(activeItem)
        if (enriched != activeItem) {
            heroEnrichedMap = heroEnrichedMap + (activeItem.id to enriched)
        }
        if (heroIdx.coerceIn(0, pool.lastIndex) == safe) {
            if (enriched.logoUrl.isNotBlank()) heroLogoUrl = enriched.logoUrl
            if (enriched.trailerKey.isNotBlank()) heroTrailerKey = enriched.trailerKey
        }
        // Silently pre-warm next 2 hero trailers on R2 edge (zero-byte ?warm=1)
        listOf(1, 2).forEach { step ->
            val next = pool[(safe + step) % pool.size]
            if (next.id != activeItem.id) {
                val nk = (heroEnrichedMap[next.id]?.trailerKey).orEmpty().ifBlank { NontoninDesktopApi.resolveTrailerKey(next) }
                if (nk.isNotBlank()) NontoninDesktopApi.prewarmEdgeTrailer(nk)
            }
        }
    }

    LaunchedEffect(homeData?.hero?.size, heroHovered, selectedItem, showSettings, activeTab, searchQuery, heroTrailerKey) {
        val count = homeData?.hero?.size ?: 0
        if (count > 1 && !heroHovered && selectedItem == null && !showSettings && activeTab == DesktopTab.HOME && searchQuery.isBlank()) {
            while (true) {
                delay(if (heroTrailerKey.isNotBlank() && autoTrailerOn && !heroTrailerPaused) 20_000L else 7_500L)
                heroIdx = (heroIdx + 1) % count
            }
        }
    }

    LaunchedEffect(Unit) {
        shortcuts.collect { sc ->
            when (sc) {
                DesktopShortcut.Escape -> {
                    when {
                        activePlayback != null -> {
                            activePlayback = null
                            DesktopDiscordRpc.clear()
                        }
                        selectedItem != null -> selectedItem = null
                        showSettings -> showSettings = false
                        searchActive || searchQuery.isNotBlank() -> {
                            searchQuery = ""
                            searchActive = false
                        }
                    }
                }
                DesktopShortcut.FocusSearch -> {
                    searchActive = true
                    delay(40L)
                    try { searchFocus.requestFocus() } catch (_: Throwable) {}
                }
                DesktopShortcut.HeroPrev -> {
                    val count = homeData?.hero?.size ?: 0
                    if (count > 1 && selectedItem == null && !showSettings && !searchActive && activeTab == DesktopTab.HOME) {
                        heroIdx = (heroIdx - 1 + count) % count
                    }
                }
                DesktopShortcut.HeroNext -> {
                    val count = homeData?.hero?.size ?: 0
                    if (count > 1 && selectedItem == null && !showSettings && !searchActive && activeTab == DesktopTab.HOME) {
                        heroIdx = (heroIdx + 1) % count
                    }
                }
                DesktopShortcut.ToggleFullscreen -> {
                    onToggleFullscreen()
                }
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().background(DesktopColors.Bg)) {
        if (startupChecking && homeData == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(14.dp))
                    Text("Memeriksa koneksi…", color = DesktopColors.TextSecondary, fontSize = 14.sp)
                }
            }
            return@Box
        }
        if (startupBlockedUrl.isNotBlank() && homeData == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("NONTONIN", color = DesktopColors.Accent, fontSize = 26.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
                    Text("Verifikasi diperlukan", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { triggerVerify(startupBlockedUrl, force = true) },
                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Accent, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text("Verifikasi", fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = {
                                startupBlockedUrl = ""
                                refreshHome()
                            },
                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text("Lanjut")
                        }
                    }
                }
            }
            return@Box
        }
        val isSearchView = searchQuery.isNotBlank()
        if (activeTab == DesktopTab.HOME && !isSearchView) {
            when {
                homeLoading && homeData == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 3.dp)
                            Spacer(Modifier.height(14.dp))
                            Text("Memuat katalog Nontonin…", color = DesktopColors.TextSecondary, fontSize = 14.sp)
                        }
                    }
                }
                homeData == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(homeError.ifBlank { "Katalog tidak dapat dimuat" }, color = DesktopColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = { refreshHome() },
                                colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Accent, contentColor = Color.White),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Coba Lagi")
                            }
                        }
                    }
                }
                else -> {
                    val data = homeData!!
                    val histRecords = remember(historyVersion) { DesktopStateStore.listHistory() }
                    val enrichedHero = remember(data.hero, heroEnrichedMap) {
                        data.hero.map { heroEnrichedMap[it.id] ?: it }
                    }
                    val shownIds = remember(enrichedHero, data.topTrending) {
                        buildSet {
                            enrichedHero.firstOrNull()?.id?.let(::add)
                            data.topTrending.take(4).forEach { add(it.id) }
                        }
                    }
                    val recWideItems = remember(data, shownIds) {
                        (data.hero.drop(1) + data.trendingMovies + data.trendingSeries.take(4))
                            .distinctBy { it.id }
                            .filter { it.id !in shownIds }
                            .take(16)
                    }
                    val spotMovie = remember(data, shownIds) {
                        (data.hero.drop(1) + data.trendingMovies.drop(2)).firstOrNull { it.id !in shownIds }
                            ?: data.hero.getOrNull(1)
                    }
                    LazyColumn(
                        state = homeListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = if (enrichedHero.isEmpty()) 84.dp else 0.dp, bottom = 56.dp)
                    ) {
                        if (enrichedHero.isNotEmpty()) {
                            item(key = "hero") {
                                val safeHeroIdx = heroIdx.coerceIn(0, enrichedHero.lastIndex)
                                val trailerUrl = if (autoTrailerOn && !heroTrailerPaused && selectedItem == null && !showSettings && !isScrolled) {
                                    NontoninDesktopApi.trailerMp4Url(heroTrailerKey)
                                } else ""
                                DesktopHeroBanner(
                                    pool = enrichedHero,
                                    currentIndex = safeHeroIdx,
                                    logoUrl = heroLogoUrl.ifBlank { enrichedHero[safeHeroIdx].logoUrl },
                                    trailerUrl = trailerUrl,
                                    trailerPaused = heroTrailerPaused || !autoTrailerOn,
                                    trailerMuted = heroTrailerMuted,
                                    preloadedTrailerFrame = if (safeHeroIdx == 0) preloadedHeroTrailerFrame else null,
                                    onToggleTrailerPause = { heroTrailerPaused = !heroTrailerPaused },
                                    onToggleTrailerMute = {
                                        heroTrailerMuted = !heroTrailerMuted
                                        DesktopStateStore.setHeroTrailerMuted(heroTrailerMuted)
                                    },
                                    onSelectIndex = { heroIdx = it },
                                    onHoverChange = { heroHovered = it },
                                    inWatchlist = DesktopStateStore.isInWatchlist(enrichedHero[safeHeroIdx].id),
                                    onPlay = { playMedia(it) },
                                    onInfo = { openDetail(it) },
                                    onToggleWatchlist = { toggleWatchlist(it) }
                                )
                            }
                        }
                        if (histRecords.isNotEmpty()) {
                            item(key = "history") {
                                Spacer(Modifier.height(14.dp))
                                DesktopContinueRow(
                                    title = "Lanjutkan Menonton",
                                    records = histRecords,
                                    onPlay = { playMedia(it.item) },
                                    onInfo = { openDetail(it.item) }
                                )
                            }
                        }
                        if (data.indonesian.isNotEmpty()) {
                            item(key = "top_indonesia") {
                                Spacer(Modifier.height(18.dp))
                                DesktopTop10Row(
                                    title = "Top 10 Film di Indonesia",
                                    items = data.indonesian,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) }
                                )
                            }
                        }
                        if (data.topTrending.isNotEmpty()) {
                            item(key = "top_trending") {
                                Spacer(Modifier.height(if (data.indonesian.isNotEmpty()) 26.dp else 18.dp))
                                DesktopTop10Row(
                                    title = "Top 10 Trending",
                                    items = data.topTrending,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) }
                                )
                            }
                        }
                        if (data.topSeries.isNotEmpty()) {
                            item(key = "top_series") {
                                Spacer(Modifier.height(26.dp))
                                DesktopTop10Row(
                                    title = "Top 10 Series",
                                    items = data.topSeries,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) }
                                )
                            }
                        }
                        if (recWideItems.isNotEmpty()) {
                            item(key = "wide_rec") {
                                Spacer(Modifier.height(26.dp))
                                DesktopWideRecRow(
                                    title = "Rekomendasi Untukmu",
                                    items = recWideItems,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) }
                                )
                            }
                        }
                        val movieRowItems = data.trendingMovies.filter { m -> data.topTrending.take(5).none { it.id == m.id } }
                            .ifEmpty { data.trendingMovies }
                        if (movieRowItems.isNotEmpty()) {
                            item(key = "movies") {
                                Spacer(Modifier.height(28.dp))
                                DesktopPosterRow(
                                    title = "Baru Dirilis",
                                    items = movieRowItems,
                                    watchlistVersion = watchlistVersion,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) },
                                    onToggleWatchlist = { toggleWatchlist(it) }
                                )
                            }
                        }
                        if (spotMovie != null) {
                            item(key = "spot_movie") {
                                Spacer(Modifier.height(24.dp))
                                DesktopSpotlightBanner(
                                    item = spotMovie,
                                    badgeLabel = "PILIHAN NONTONIN",
                                    accentColor = DesktopColors.Accent,
                                    onPlay = { playMedia(it) },
                                    onInfo = { openDetail(it) }
                                )
                            }
                        }
                        val seriesRowItems = data.trendingSeries.drop(5).ifEmpty { data.trendingSeries }
                        if (seriesRowItems.isNotEmpty()) {
                            item(key = "series") {
                                Spacer(Modifier.height(28.dp))
                                DesktopPosterRow(
                                    title = "Series Populer",
                                    items = seriesRowItems,
                                    watchlistVersion = watchlistVersion,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) },
                                    onToggleWatchlist = { toggleWatchlist(it) }
                                )
                            }
                        }
                        val spotSeries = data.trendingSeries.firstOrNull()
                        if (spotSeries != null) {
                            item(key = "spot_series") {
                                Spacer(Modifier.height(24.dp))
                                DesktopSpotlightBanner(
                                    item = spotSeries,
                                    badgeLabel = "SERIAL WAJIB TONTON",
                                    accentColor = Color(0xFF2563EB),
                                    onPlay = { playMedia(it) },
                                    onInfo = { openDetail(it) }
                                )
                            }
                        }
                        if (data.anime.isNotEmpty()) {
                            item(key = "anime") {
                                Spacer(Modifier.height(28.dp))
                                DesktopPosterRow(
                                    title = "Anime Sub Indo",
                                    items = data.anime,
                                    watchlistVersion = watchlistVersion,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) },
                                    onToggleWatchlist = { toggleWatchlist(it) }
                                )
                            }
                        }
                        val spotAnime = data.anime.firstOrNull()
                        if (spotAnime != null) {
                            item(key = "spot_anime") {
                                Spacer(Modifier.height(24.dp))
                                DesktopSpotlightBanner(
                                    item = spotAnime,
                                    badgeLabel = "ANIME UNGGULAN",
                                    accentColor = Color(0xFFEA580C),
                                    onPlay = { playMedia(it) },
                                    onInfo = { openDetail(it) }
                                )
                            }
                        }
                        // Film Indonesia category removed (upstream tag mixes non-Indonesian films)
                        data.categories.forEach { (catTitle, catItems) ->
                            item(key = "cat_$catTitle") {
                                Spacer(Modifier.height(28.dp))
                                DesktopPosterRow(
                                    title = catTitle,
                                    items = catItems,
                                    watchlistVersion = watchlistVersion,
                                    onCardClick = { openDetail(it) },
                                    onPlayClick = { playMedia(it) },
                                    onToggleWatchlist = { toggleWatchlist(it) }
                                )
                            }
                        }
                    }
                }
            }
        } else if (activeTab == DesktopTab.HISTORY && !isSearchView) {
            val histRecords = remember(historyVersion) { DesktopStateStore.listHistory() }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 86.dp, start = 48.dp, end = 48.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Riwayat", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                    if (histRecords.isNotEmpty()) {
                        Button(
                            onClick = {
                                DesktopStateStore.clearHistory()
                                historyVersion++
                                showToast("Riwayat dihapus")
                            },
                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text("Hapus Semua", fontSize = 12.5.sp)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                if (histRecords.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Belum ada riwayat tontonan.", color = DesktopColors.TextSecondary, fontSize = 14.sp)
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 240.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        contentPadding = PaddingValues(bottom = 44.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(histRecords, key = { "hgrid_${it.item.id}" }) { rec ->
                            val bmp = rememberRemoteImage(rec.item.backdropUrl.ifBlank { rec.item.posterUrl })
                            val progress = if (rec.durationSec > 0) (rec.positionSec.toFloat() / rec.durationSec).coerceIn(0.05f, 1f) else 0.12f
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(DesktopColors.Elevated)
                                    .border(1.dp, DesktopColors.Border, RoundedCornerShape(10.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { playMedia(rec.item) }
                            ) {
                                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(DesktopColors.Surface)) {
                                    if (bmp != null) {
                                        Image(bitmap = bmp, contentDescription = rec.item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    }
                                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC08080A)))))
                                    if (rec.episodeNo > 0) {
                                        Box(
                                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                                                .clip(RoundedCornerShape(4.dp)).background(Color(0xCC08080A))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text("Ep ${rec.episodeNo}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color(0x55FFFFFF))) {
                                        Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(DesktopColors.Accent))
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)
                                ) {
                                    Text(rec.item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    Icon(Icons.Rounded.Info, contentDescription = "Detail", tint = DesktopColors.TextSecondary, modifier = Modifier.size(16.dp).clickable { openDetail(rec.item) })
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val recentSearches = remember(searchHistoryVersion) { DesktopStateStore.listSearchHistory() }
            val browseGenres = remember(activeTab) {
                if (activeTab == DesktopTab.ANIME) {
                    listOf("Semua", "Aksi", "Petualangan", "Komedi", "Drama", "Fantasi", "Horror", "Isekai", "Misteri", "Romansa", "Sci-Fi", "Sekolahan", "Olahraga", "Supranatural", "Thriller")
                } else {
                    listOf("Semua", "Action", "Comedy", "Drama", "Horror", "Sci-Fi", "Thriller", "Romance", "Animation", "Crime", "Fantasy")
                }
            }
            DesktopBrowseGrid(
                heading = if (isSearchView) "Hasil pencarian \"$searchQuery\"" else activeTab.label,
                items = browseItems,
                loading = browseLoading,
                loadingMore = browseLoadingMore,
                canLoadMore = activeTab != DesktopTab.WATCHLIST && browseItems.isNotEmpty(),
                genreOptions = browseGenres,
                selectedGenre = browseGenre,
                selectedYear = browseYear,
                recentSearches = if (searchActive || isSearchView) recentSearches else emptyList(),
                onSearchShortcut = { q ->
                    searchQuery = q
                    refreshBrowse(activeTab, q, browseGenre, browseYear)
                },
                onClearSearchHistory = {
                    DesktopStateStore.clearSearchHistory()
                    searchHistoryVersion++
                },
                onGenreChange = { g ->
                    browseGenre = g
                    refreshBrowse(activeTab, searchQuery, g, browseYear)
                },
                onYearChange = { y ->
                    browseYear = y
                    refreshBrowse(activeTab, searchQuery, browseGenre, y)
                },
                onLoadMore = { loadMoreBrowse() },
                watchlistVersion = watchlistVersion,
                emptyMessage = if (activeTab == DesktopTab.WATCHLIST && !isSearchView) {
                    "Belum ada judul tersimpan."
                } else {
                    "Tidak ada hasil."
                },
                onCardClick = { openDetail(it) },
                onPlayClick = { playMedia(it) },
                onToggleWatchlist = { toggleWatchlist(it) }
            )
        }

        // Sticky Desktop Glass Navbar
        DesktopTopNavbar(
            activeTab = activeTab,
            solid = isScrolled || activeTab != DesktopTab.HOME || isSearchView,
            searchActive = searchActive,
            searchQuery = searchQuery,
            searchFocus = searchFocus,
            onTabClick = { tab ->
                activeTab = tab
                browseGenre = "Semua"
                browseYear = "Semua"
                if (tab != DesktopTab.WATCHLIST && searchQuery.isNotBlank()) {
                    searchQuery = ""
                }
            },
            onSearchToggle = {
                searchActive = !searchActive
                if (!searchActive) {
                    searchQuery = ""
                } else {
                    scope.launch {
                        delay(40L)
                        try { searchFocus.requestFocus() } catch (_: Throwable) {}
                    }
                }
            },
            onSearchChange = { searchQuery = it },
            onRefresh = {
                if (activeTab == DesktopTab.HOME && searchQuery.isBlank()) refreshHome()
                else refreshBrowse(activeTab, searchQuery)
                showToast("Memuat ulang katalog…")
            },
            isFullscreen = isFullscreen,
            onToggleFullscreen = onToggleFullscreen,
            onOpenSettings = { showSettings = true },
            onOpenNobar = {
                if (nobarGroup != null) showNobarLobby = true else showNobarHub = true
            },
            nobarActiveCount = if (nobarGroup != null) lobbyMembers.size.coerceAtLeast(1) else 0
        )

        // Centered Detail Modal
        selectedItem?.let { current ->
            DesktopDetailModal(
                detail = selectedDetail ?: DesktopMediaDetail(item = current),
                loading = detailLoading,
                inWatchlist = DesktopStateStore.isInWatchlist(current.id),
                autoTrailerOn = autoTrailerOn,
                initialMuted = heroTrailerMuted,
                onClose = { selectedItem = null },
                onPlay = { srv, ep ->
                    val grp = nobarGroup
                    if (grp != null) {
                        if (!(lobbyIsHost || lobbyMode == com.nontonin.app.NobarClient.MODE_ALL)) {
                            showToast("Mode Host saja — hanya host yang dapat memilih film")
                        } else {
                            val targetItem = selectedDetail?.item ?: current
                            val sc = selectedDetail?.scraped
                            selectedItem = null
                            playMedia(targetItem, srv, ep, sc, nobar = grp, broadcastNobar = true)
                        }
                    } else {
                        playMedia(selectedDetail?.item ?: current, srv, ep, selectedDetail?.scraped)
                    }
                },
                onRetrySource = { q -> retrySourceLookup(selectedDetail?.item ?: current, q) },
                onOpenVerify = { url -> triggerVerify(url, force = true) },
                onOpenRecommendation = { rel -> openDetail(rel) },
                onToggleWatchlist = { toggleWatchlist(selectedDetail?.item ?: current) },
                onWatchTrailer = { tUrl, tTitle ->
                    if (tUrl.isNotBlank()) {
                        activePlayback = ActivePlayback(
                            item = selectedDetail?.item ?: current,
                            stream = DesktopPlayableStream(tUrl, "", isDirect = true, label = "Trailer"),
                            servers = emptyList(),
                            serverIdx = 0,
                            episode = null,
                            episodes = emptyList(),
                            seasonKey = "",
                            startSec = 0
                        )
                    } else {
                        showToast("Trailer belum tersedia")
                    }
                },
                onShare = { itemToShare ->
                    try {
                        val payload = if (itemToShare.id.startsWith("http")) "${itemToShare.title}\n${itemToShare.id}" else itemToShare.title
                        val sel = java.awt.datatransfer.StringSelection(payload)
                        java.awt.Toolkit.getDefaultToolkit().systemClipboard.setContents(sel, sel)
                        showToast("Link disalin")
                    } catch (_: Throwable) {
                        showToast("Gagal menyalin link")
                    }
                },
                onStartNobar = { srv, ep, sc ->
                    val grp = nobarGroup
                    if (grp == null) {
                        showNobarHub = true
                        return@DesktopDetailModal
                    }
                    if (!(lobbyIsHost || lobbyMode == com.nontonin.app.NobarClient.MODE_ALL)) {
                        showToast("Hanya host yang dapat memilih film")
                        return@DesktopDetailModal
                    }
                    val targetItem = selectedDetail?.item ?: current
                    selectedItem = null
                    playMedia(targetItem, srv, ep, sc, nobar = grp, broadcastNobar = true)
                },
                inNobarGroup = nobarGroup != null,
                canControlNobar = lobbyIsHost || lobbyMode == com.nontonin.app.NobarClient.MODE_ALL
            )
        }

        // In-App Browser Verification Modal (fallback when WebKit2 GTK isn't installed)
        verifyModalUrl?.let { vUrl ->
            DesktopVerifyModal(
                url = vUrl,
                onClose = { verifyModalUrl = null },
                onSaveAndRetry = { cookie, ua ->
                    DesktopCoreBridge.onVerified(vUrl, cookie, ua)
                    startupBlockedUrl = ""
                    verifyModalUrl = null
                    showToast("Terverifikasi — memuat katalog…")
                    selectedItem?.let { retrySourceLookup(it) }
                    if (homeData == null || activeTab == DesktopTab.HOME) refreshHome() else refreshBrowse(activeTab, searchQuery)
                }
            )
        }

        // Settings Modal
        if (showSettings) {
            DesktopSettingsModal(
                autoTrailerOn = autoTrailerOn,
                discordRpcOn = discordRpcOn,
                onAutoTrailerChanged = { enabled ->
                    autoTrailerOn = enabled
                    heroTrailerPaused = !enabled
                    DesktopStateStore.setAutoTrailer(enabled)
                    showToast(if (enabled) "Trailer otomatis aktif" else "Trailer otomatis dimatikan")
                },
                onDiscordRpcChanged = { enabled ->
                    discordRpcOn = enabled
                    DesktopDiscordRpc.setEnabled(enabled)
                    showToast(if (enabled) "Discord IPC diaktifkan" else "Discord IPC dimatikan")
                },
                onClose = { showSettings = false },
                onClearCache = {
                    DesktopImageCache.clear()
                    showToast("Cache gambar dibersihkan")
                },
                onPlayerChanged = { p ->
                    DesktopStateStore.updatePreferredPlayer(p)
                    showToast("Player default: $p")
                }
            )
        }

        // Full-window integrated Player Overlay
        activePlayback?.let { pb ->
            val nextEp = pb.episode?.let { cur ->
                val idx = pb.episodes.indexOfFirst { it.url == cur.url }
                if (idx >= 0 && idx + 1 < pb.episodes.size) pb.episodes[idx + 1] else null
            }
            val titleText = if (pb.episode != null) "${pb.item.title} — Ep ${pb.episode.number}" else pb.item.title
            DesktopInAppPlayerOverlay(
                title = titleText,
                stream = pb.stream,
                servers = pb.servers,
                activeServerIdx = pb.serverIdx,
                startSec = pb.startSec,
                hasNextEpisode = nextEp != null,
                isFullscreen = isFullscreen,
                onToggleFullscreen = onToggleFullscreen,
                onBack = { posSec ->
                    DesktopStateStore.updateProgress(pb.item.id, posSec, 0)
                    historyVersion++
                    if (pb.nobar != null && lobbyIsHost) {
                        lobbyMediaTitle = ""
                        lobbySessionRef?.sendSync("stop_media", false, 0L)
                    }
                    activePlayback = null
                    DesktopDiscordRpc.clear()
                },
                onSwitchServer = { idx ->
                    val nextSrv = pb.servers.getOrNull(idx) ?: return@DesktopInAppPlayerOverlay
                    scope.launch {
                        val nextPlayable = DesktopScraper.resolvePlayableStream(nextSrv)
                        activePlayback = pb.copy(stream = nextPlayable, serverIdx = idx)
                    }
                },
                onNextEpisode = {
                    if (nextEp != null) {
                        val matchScraped = selectedDetail?.takeIf { it.item.id == pb.item.id }?.scraped
                        playMedia(pb.item, null, nextEp, matchScraped, nobar = pb.nobar, overrideStartSec = 0)
                    }
                },
                onOpenExternal = { posSec ->
                    DesktopStateStore.updateProgress(pb.item.id, posSec, 0)
                    val res = NontoninDesktopApi.openStreamPlayer(pb.stream, titleText, startSec = posSec)
                    res.onSuccess { showToast(it) }.onFailure { showToast(it.message ?: "Gagal membuka player") }
                },
                nobar = pb.nobar,
                nextEpisodeNobarMedia = nextEp?.let { ne ->
                    com.nontonin.app.NobarMedia(
                        title = pb.item.title,
                        subtitle = "Ep ${ne.number}",
                        link = pb.item.id,
                        poster = pb.item.posterUrl,
                        isSeries = true,
                        season = ne.season.ifBlank { pb.seasonKey },
                        episode = ne.number.takeIf { it > 0 }?.toString().orEmpty(),
                        episodeTitle = ne.title,
                        isAnime = pb.item.isAnime
                    )
                },
                onNobarChangeMedia = { media, _, targetSec ->
                    val curLaunch = pb.nobar ?: return@DesktopInAppPlayerOverlay
                    val pseudoItem = DesktopMediaItem(
                        id = media.link.ifBlank { media.title },
                        title = media.title,
                        overview = "",
                        posterUrl = media.poster,
                        backdropUrl = media.poster,
                        year = "",
                        rating = "",
                        isSeries = media.isSeries,
                        isAnime = media.isAnime
                    )
                    if (media.link == pb.item.id && media.isSeries && pb.episodes.isNotEmpty()) {
                        val wantNo = media.episode.toIntOrNull() ?: 0
                        val matchEp = pb.episodes.firstOrNull {
                            (wantNo > 0 && it.number == wantNo) ||
                                (media.episodeTitle.isNotBlank() && it.title == media.episodeTitle)
                        }
                        if (matchEp != null) {
                            val matchScraped = selectedDetail?.takeIf { it.item.id == pb.item.id }?.scraped
                            playMedia(
                                pb.item,
                                null,
                                matchEp,
                                matchScraped,
                                nobar = curLaunch,
                                overrideStartSec = targetSec
                            )
                            return@DesktopInAppPlayerOverlay
                        }
                    }
                    playMedia(
                        pseudoItem,
                        nobar = curLaunch,
                        overrideStartSec = targetSec,
                        overrideSeasonKey = media.season.ifBlank { null },
                        overrideEpisodeNo = media.episode.toIntOrNull()
                    )
                },
                onNobarStopMedia = { byName ->
                    lobbyMediaTitle = ""
                    activePlayback = null
                    DesktopDiscordRpc.clear()
                    showToast("$byName mengakhiri pemutaran")
                },
                onLeaveNobar = {
                    activePlayback = pb.copy(nobar = null)
                    showToast("Keluar dari Nobar")
                },
                onToast = { showToast(it) }
            )
        }

        // Nobar Hub / Lobby / Bar (Lobby-first: create group first, then pick movie)
        val activeGrp = nobarGroup
        if (activeGrp != null && activePlayback == null) {
            DesktopNobarLobbyBar(
                code = activeGrp.code,
                connected = lobbyConnected,
                memberCount = lobbyMembers.size.coerceAtLeast(if (lobbyConnected) 1 else 0),
                mediaTitle = lobbyMediaTitle,
                isHost = lobbyIsHost,
                onOpenLobby = { showNobarLobby = true },
                onCopyLink = {
                    DesktopNobarPrefs.copyJoinLink(activeGrp.code)
                    showToast("Link undangan disalin")
                },
                onLeave = {
                    nobarGroup = null
                    showNobarLobby = false
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(0.72f)
                    .padding(bottom = 20.dp)
            )
        }
        if (showNobarHub) {
            DesktopNobarHubModal(
                initialTab = 0,
                onClose = { showNobarHub = false },
                onGroupReady = { launch, info ->
                    showNobarHub = false
                    nobarGroup = launch
                    val hasMedia = info != null && (info.media.link.isNotBlank() || info.media.serverUrls.isNotEmpty())
                    if (hasMedia && info != null) {
                        val m = info.media
                        val startSec = (info.playback.estimatedPositionMs(info.serverTime - System.currentTimeMillis()) / 1000L).toInt()
                        val pseudoItem = DesktopMediaItem(
                            id = m.link.ifBlank { m.title },
                            title = m.title,
                            overview = "",
                            posterUrl = m.poster,
                            backdropUrl = m.poster,
                            year = "",
                            rating = "",
                            isSeries = m.isSeries,
                            isAnime = m.isAnime
                        )
                        playMedia(
                            pseudoItem,
                            nobar = launch,
                            overrideStartSec = startSec,
                            overrideSeasonKey = m.season.ifBlank { null },
                            overrideEpisodeNo = m.episode.toIntOrNull()
                        )
                    } else {
                        showNobarLobby = true
                    }
                }
            )
        }
        if (showNobarLobby && activeGrp != null) {
            DesktopNobarLobbyModal(
                code = activeGrp.code,
                connected = lobbyConnected,
                isHost = lobbyIsHost,
                controlMode = lobbyMode,
                myClientId = activeGrp.clientId,
                currentMediaTitle = lobbyMediaTitle,
                members = lobbyMembers,
                chat = lobbyChat,
                onClose = { showNobarLobby = false },
                onCopyLink = {
                    DesktopNobarPrefs.copyJoinLink(activeGrp.code)
                    showToast("Link undangan disalin")
                },
                onCopyCode = {
                    DesktopNobarPrefs.copyCode(activeGrp.code)
                    showToast("Kode ${activeGrp.code} disalin")
                },
                onToggleMode = {
                    val next = if (lobbyMode == com.nontonin.app.NobarClient.MODE_HOST) com.nontonin.app.NobarClient.MODE_ALL else com.nontonin.app.NobarClient.MODE_HOST
                    lobbySessionRef?.sendSetMode(next)
                },
                onSendChat = { lobbySessionRef?.sendChat(it) },
                onLeave = {
                    nobarGroup = null
                    showNobarLobby = false
                }
            )
        }

        availableUpdate?.let { upd ->
            DesktopUpdateModal(
                info = upd,
                onDismiss = { availableUpdate = null },
                onExit = { kotlin.system.exitProcess(0) },
                onStartDownload = { onProg, onDone ->
                    scope.launch {
                        val ok = DesktopUpdater.downloadAndOpen(upd) { frac, lbl ->
                            javax.swing.SwingUtilities.invokeLater { onProg(frac, lbl) }
                        }
                        onDone(ok)
                    }
                }
            )
        }

        // Smooth fade-to-black Play transition curtain (matching TV & Mobile NetflixMotion.zoomIntoPlayAndFade)
        val curtainAlpha by animateFloatAsState(
            targetValue = if (launchCurtainVisible) 1f else 0f,
            animationSpec = tween(durationMillis = if (launchCurtainVisible) 220 else 260)
        )
        if (curtainAlpha > 0.01f) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(curtainAlpha)
                    .background(Color(0xF5000000))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {}
                    )
            ) {
                if (launchCurtainVisible) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                        if (launchCurtainTitle.isNotBlank()) {
                            Text(launchCurtainTitle, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        // Subtle floating toast
        toastMsg?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 26.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0xEE181822))
                    .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(99.dp))
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(msg, color = DesktopColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun DesktopTopNavbar(
    activeTab: DesktopTab,
    solid: Boolean,
    searchActive: Boolean,
    searchQuery: String,
    searchFocus: FocusRequester,
    onTabClick: (DesktopTab) -> Unit,
    onSearchToggle: () -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNobar: () -> Unit = {},
    nobarActiveCount: Int = 0
) {
    val bgColor by animateColorAsState(
        targetValue = if (solid) Color(0xF008080A) else Color.Transparent,
        animationSpec = tween(220)
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .background(
                if (solid) {
                    Brush.verticalGradient(listOf(bgColor, bgColor))
                } else {
                    Brush.verticalGradient(listOf(Color(0xCC08080A), Color.Transparent))
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 40.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "NONTONIN",
                color = DesktopColors.Accent,
                fontSize = 23.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.6.sp,
                modifier = Modifier
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onTabClick(DesktopTab.HOME) }
            )
            Spacer(Modifier.weight(1f))

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0x9912121A))
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(99.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                for (tab in DesktopTab.entries) {
                    val selected = tab == activeTab
                    val interact = remember { MutableInteractionSource() }
                    val hovered by interact.collectIsHoveredAsState()
                    val textColor = when {
                        selected -> Color.White
                        hovered -> Color(0xFFE4E4EA)
                        else -> DesktopColors.TextSecondary
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                when {
                                    selected -> Color(0x36FFFFFF)
                                    hovered -> Color(0x18FFFFFF)
                                    else -> Color.Transparent
                                }
                            )
                            .hoverable(interact)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onTabClick(tab) }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = tab.label,
                            color = textColor,
                            fontSize = 13.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (searchActive || searchQuery.isNotBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .width(260.dp)
                        .height(38.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xD814141C))
                        .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(99.dp))
                        .padding(horizontal = 12.dp)
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = DesktopColors.TextSecondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (searchQuery.isEmpty()) {
                            Text("Cari film, series, anime…", color = DesktopColors.TextMuted, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchChange,
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                            cursorBrush = SolidColor(DesktopColors.Accent),
                            modifier = Modifier.fillMaxWidth().focusRequester(searchFocus)
                        )
                    }
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Tutup pencarian",
                        tint = DesktopColors.TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSearchToggle() }
                    )
                }
            } else {
                IconButton(onClick = onSearchToggle, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.Rounded.Search, contentDescription = "Cari (Ctrl+K)", tint = Color.White)
                }
            }

            Spacer(Modifier.width(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color(0x99141418))
                    .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(99.dp))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { onOpenNobar() }
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Icon(Icons.Rounded.Groups, contentDescription = "Nobar", tint = Color.White, modifier = Modifier.size(16.dp))
                Text(
                    text = if (nobarActiveCount > 0) "Nobar · $nobarActiveCount" else "Nobar",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = onToggleFullscreen, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(
                    imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = "Fullscreen (F11)",
                    tint = DesktopColors.TextSecondary
                )
            }
            IconButton(onClick = onRefresh, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Muat ulang", tint = DesktopColors.TextSecondary)
            }
            IconButton(onClick = onOpenSettings, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                Icon(Icons.Rounded.Settings, contentDescription = "Pengaturan", tint = DesktopColors.TextSecondary)
            }
        }
        if (solid) {
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(DesktopColors.Border)
            )
        }
    }
}

@Composable
private fun DesktopHeroBanner(
    pool: List<DesktopMediaItem>,
    currentIndex: Int,
    logoUrl: String,
    trailerUrl: String,
    trailerPaused: Boolean,
    trailerMuted: Boolean,
    preloadedTrailerFrame: ImageBitmap?,
    onToggleTrailerPause: () -> Unit,
    onToggleTrailerMute: () -> Unit,
    onSelectIndex: (Int) -> Unit,
    onHoverChange: (Boolean) -> Unit,
    inWatchlist: Boolean,
    onPlay: (DesktopMediaItem) -> Unit,
    onInfo: (DesktopMediaItem) -> Unit,
    onToggleWatchlist: (DesktopMediaItem) -> Unit
) {
    val interact = remember { MutableInteractionSource() }
    val hovered by interact.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHoverChange(hovered) }

    val (trailerFrame, trailerPlaying) = rememberBackgroundTrailerFrame(
        streamUrl = trailerUrl,
        enabled = trailerUrl.isNotBlank() && !trailerPaused,
        muted = trailerMuted,
        preloadedFrame = preloadedTrailerFrame
    )

    val item = pool[currentIndex]
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(520.dp)
            .hoverable(interact)
            .background(DesktopColors.Surface)
    ) {
        AnimatedContent(
            targetState = item,
            transitionSpec = { fadeIn(tween(340)) togetherWith fadeOut(tween(240)) }
        ) { active ->
            val hasWideBackdrop = active.backdropUrl.isNotBlank() && active.backdropUrl != active.posterUrl
            val bgBmp = rememberRemoteImage(if (hasWideBackdrop) active.backdropUrl else "")
            val posterBmp = rememberRemoteImage(active.posterUrl)
            Box(Modifier.fillMaxSize()) {
                if (bgBmp != null) {
                    Image(
                        bitmap = bgBmp,
                        contentDescription = active.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    // Never stretch a vertical poster blurry across 1360px — show clean dark cinematic gradient + framed poster on the right!
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color(0xFF0A0A0E), Color(0xFF15151E), Color(0xFF101016))
                                )
                            )
                    )
                    if (posterBmp != null) {
                        Image(
                            bitmap = posterBmp,
                            contentDescription = active.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 72.dp, top = 74.dp, bottom = 36.dp)
                                .width(230.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(14.dp))
                        )
                    }
                }
                if (trailerFrame != null && trailerPlaying) {
                    Image(
                        bitmap = trailerFrame,
                        contentDescription = "Trailer latar",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                // Balanced left + bottom scrims keep artwork & live trailer vivid while text stays readable
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to Color(0xCC08080A),
                                0.34f to Color(0x7008080A),
                                0.62f to Color(0x0D08080A),
                                1.0f to Color.Transparent
                            )
                        )
                )
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color(0x1E08080A),
                                0.58f to Color.Transparent,
                                0.86f to Color(0x9E08080A),
                                1.0f to DesktopColors.Bg
                            )
                        )
                )
            }
        }

        // Hero Copy + CTAs
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 48.dp, bottom = 58.dp, end = 48.dp)
                .widthIn(max = 560.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("N", color = DesktopColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Black)
                Text(
                    text = if (item.isSeries) "SERIES" else "FILM",
                    color = DesktopColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 2.sp
                )
                Text(
                    text = "• #${currentIndex + 1} Hari Ini",
                    color = DesktopColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(10.dp))
            val logoBmp = rememberRemoteImage(logoUrl)
            if (logoBmp != null) {
                Image(
                    bitmap = logoBmp,
                    contentDescription = item.title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier
                        .height(86.dp)
                        .widthIn(max = 420.dp)
                )
            } else if (logoUrl.isNotBlank()) {
                // Reserve logo space so plain text title never flashes briefly before PNG logo finishes decoding
                Spacer(Modifier.height(86.dp))
            } else {
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 42.sp,
                    lineHeight = 46.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sub Indo", color = Color(0xFF46D369), fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                if (item.year.isNotBlank()) {
                    Text(item.year, color = Color(0xFFE5E5E5), fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                }
                if (item.certification.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0x22FFFFFF))
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(item.certification, color = Color(0xFFE5E5E5), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (item.rating.isNotBlank()) {
                    Text("★ ${item.rating}", color = Color(0xFFD4D4D8), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                if (item.quality.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0x22FFFFFF))
                            .border(1.dp, Color(0x66FFFFFF), RoundedCornerShape(3.dp))
                            .padding(horizontal = 6.dp, vertical = 1.dp)
                    ) {
                        Text(item.quality.uppercase(), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = if (item.isAnime) "Anime" else if (item.isSeries) "Series" else "Movie",
                    color = Color(0xFFD4D4D8),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
            if (item.overview.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = item.overview,
                    color = Color(0xFFE0E0E8),
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(22.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { onPlay(item) },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Putar", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onInfo(item) },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0x6627272E), contentColor = Color.White),
                    border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                    shape = RoundedCornerShape(8.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Detail", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0x5527272E))
                        .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onToggleWatchlist(item) }
                ) {
                    Icon(
                        imageVector = if (inWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                        contentDescription = "Daftar Saya",
                        tint = if (inWatchlist) DesktopColors.Accent else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Hover Prev / Next Chevrons
        if (pool.size > 1) {
            val chevronAlpha by animateFloatAsState(if (hovered) 0.92f else 0f, tween(180))
            if (chevronAlpha > 0.02f) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 16.dp)
                        .alpha(chevronAlpha)
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0x9908080A))
                        .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelectIndex((currentIndex - 1 + pool.size) % pool.size) }
                ) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "Sebelumnya", tint = Color.White)
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 16.dp)
                        .alpha(chevronAlpha)
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color(0x9908080A))
                        .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onSelectIndex((currentIndex + 1) % pool.size) }
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "Berikutnya", tint = Color.White)
                }
            }

            // Bottom-right trailer status pill + slide indicators
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 48.dp, bottom = 54.dp)
            ) {
                if (trailerPlaying || trailerUrl.isNotBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(0x9908080A))
                                .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onToggleTrailerMute)
                        ) {
                            Icon(
                                imageVector = if (trailerMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Mute/Unmute trailer",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color(0x9908080A))
                                .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable(onClick = onToggleTrailerPause)
                        ) {
                            Icon(
                                imageVector = if (trailerPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = "Toggle preview",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (i in pool.indices) {
                        val active = i == currentIndex
                        Box(
                            modifier = Modifier
                                .height(5.dp)
                                .width(if (active) 24.dp else 8.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(if (active) DesktopColors.Accent else Color(0x66FFFFFF))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onSelectIndex(i) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopContinueRow(
    title: String,
    records: List<DesktopWatchRecord>,
    onPlay: (DesktopWatchRecord) -> Unit,
    onInfo: (DesktopWatchRecord) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 48.dp, vertical = 10.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(records, key = { "hist_${it.item.id}" }) { rec ->
                val bmp = rememberRemoteImage(rec.item.backdropUrl.ifBlank { rec.item.posterUrl })
                val progress = if (rec.durationSec > 0) (rec.positionSec.toFloat() / rec.durationSec).coerceIn(0.05f, 1f) else 0.12f
                Box(
                    modifier = Modifier
                        .width(244.dp)
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(DesktopColors.Surface)
                        .border(1.dp, DesktopColors.Border, RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onPlay(rec) }
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = rec.item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x2808080A), Color(0xE008080A))))
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(0x99000000))
                            .border(1.dp, Color(0xAAFFFFFF), CircleShape)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Lanjutkan", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, bottom = 9.dp)
                    ) {
                        Text(
                            text = rec.item.title,
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = buildString {
                            if (rec.episodeNo > 0) append("S${rec.seasonKey.ifBlank { "1" }} · E${rec.episodeNo}")
                            if (rec.positionSec > 0) {
                                if (isNotEmpty()) append(" · ")
                                val m = rec.positionSec / 60
                                val s = rec.positionSec % 60
                                append(String.format("%02d:%02d", m, s))
                            }
                        }
                        if (sub.isNotBlank()) {
                            Text(sub, color = Color(0xFFD4D4DE), fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(Color(0x55FFFFFF))
                    ) {
                        Box(
                            Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress)
                                .background(DesktopColors.Accent)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopTop10Row(
    title: String,
    items: List<DesktopMediaItem>,
    onCardClick: (DesktopMediaItem) -> Unit,
    onPlayClick: (DesktopMediaItem) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val rowInteract = remember { MutableInteractionSource() }
    val rowHover by rowInteract.collectIsHoveredAsState()

    Column(Modifier.fillMaxWidth().hoverable(rowInteract)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 48.dp, vertical = 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(DesktopColors.Accent)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text("TOP 10", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.8.sp)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth()) {
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                itemsIndexed(items, key = { _, it -> "top_${it.id}" }) { index, item ->
                    DesktopTop10Card(
                        rank = index + 1,
                        item = item,
                        onClick = { onCardClick(item) },
                        onPlay = { onPlayClick(item) }
                    )
                }
            }
            RowScrollArrows(
                visible = rowHover,
                onPrev = {
                    scope.launch { listState.animateScrollToItem((listState.firstVisibleItemIndex - 3).coerceAtLeast(0)) }
                },
                onNext = {
                    scope.launch { listState.animateScrollToItem((listState.firstVisibleItemIndex + 3).coerceAtMost(items.lastIndex)) }
                }
            )
        }
    }
}

@Composable
private fun DesktopTop10Card(
    rank: Int,
    item: DesktopMediaItem,
    onClick: () -> Unit,
    onPlay: () -> Unit
) {
    val interact = remember { MutableInteractionSource() }
    val hovered by interact.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (hovered) 1.05f else 1f, tween(160))
    val bmp = rememberRemoteImage(item.posterUrl)

    Box(
        modifier = Modifier
            .width(if (rank >= 10) 222.dp else 198.dp)
            .height(216.dp)
            .scale(scale)
            .hoverable(interact)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
    ) {
        // Crisp cross-platform outlined rank number (works identically on Windows, Linux & macOS!)
        val rankText = rank.toString()
        val rankFontSize = if (rank >= 10) 98.sp else 128.sp
        val rankStrokeColor = if (hovered) DesktopColors.Accent else Color(0xFF8B8B96)
        Box(
            contentAlignment = Alignment.BottomStart,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .offset(x = if (rank >= 10) (-6).dp else 0.dp, y = 10.dp)
        ) {
            Text(
                text = rankText,
                fontSize = rankFontSize,
                fontWeight = FontWeight.Black,
                lineHeight = rankFontSize,
                letterSpacing = if (rank >= 10) (-8).sp else 0.sp,
                style = TextStyle(
                    color = Color(0xFF0A0A0E)
                )
            )
            Text(
                text = rankText,
                fontSize = rankFontSize,
                fontWeight = FontWeight.Black,
                lineHeight = rankFontSize,
                letterSpacing = if (rank >= 10) (-8).sp else 0.sp,
                style = TextStyle(
                    color = rankStrokeColor,
                    drawStyle = Stroke(width = 3.2f, join = StrokeJoin.Round)
                )
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(138.dp)
                .height(206.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(DesktopColors.Elevated)
                .border(
                    width = if (hovered) 1.5.dp else 1.dp,
                    color = if (hovered) DesktopColors.BorderStrong else DesktopColors.Border,
                    shape = RoundedCornerShape(10.dp)
                )
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (hovered) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xD908080A))))
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xE6FFFFFF))
                        .clickable(onClick = onPlay)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Putar", tint = Color.Black, modifier = Modifier.size(22.dp))
                }
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp)
                )
            }
        }
    }
}

@Composable
private fun DesktopPosterRow(
    title: String,
    items: List<DesktopMediaItem>,
    watchlistVersion: Int,
    onCardClick: (DesktopMediaItem) -> Unit,
    onPlayClick: (DesktopMediaItem) -> Unit,
    onToggleWatchlist: (DesktopMediaItem) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val rowInteract = remember { MutableInteractionSource() }
    val rowHover by rowInteract.collectIsHoveredAsState()

    Column(Modifier.fillMaxWidth().hoverable(rowInteract)) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 48.dp, vertical = 10.dp)
        )
        Box(Modifier.fillMaxWidth()) {
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(horizontal = 48.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(items, key = { it.id }) { item ->
                    DesktopPosterCard(
                        item = item,
                        inWatchlist = remember(watchlistVersion, item.id) { DesktopStateStore.isInWatchlist(item.id) },
                        onClick = { onCardClick(item) },
                        onPlay = { onPlayClick(item) },
                        onToggleWatchlist = { onToggleWatchlist(item) },
                        modifier = Modifier.width(166.dp)
                    )
                }
            }
            RowScrollArrows(
                visible = rowHover,
                onPrev = {
                    scope.launch { listState.animateScrollToItem((listState.firstVisibleItemIndex - 4).coerceAtLeast(0)) }
                },
                onNext = {
                    scope.launch { listState.animateScrollToItem((listState.firstVisibleItemIndex + 4).coerceAtMost(items.lastIndex)) }
                }
            )
        }
    }
}

@Composable
private fun RowScrollArrows(
    visible: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(160))
    if (alpha < 0.02f) return
    Box(Modifier.fillMaxWidth().height(216.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 10.dp)
                .alpha(alpha)
                .size(38.dp)
                .clip(CircleShape)
                .background(Color(0xCC08080A))
                .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onPrev)
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Geser kiri", tint = Color.White)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp)
                .alpha(alpha)
                .size(38.dp)
                .clip(CircleShape)
                .background(Color(0xCC08080A))
                .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(onClick = onNext)
        ) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = "Geser kanan", tint = Color.White)
        }
    }
}

@Composable
private fun DesktopPosterCard(
    item: DesktopMediaItem,
    inWatchlist: Boolean,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onToggleWatchlist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interact = remember { MutableInteractionSource() }
    val hovered by interact.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (hovered) 1.06f else 1f, tween(160))
    val bmp = rememberRemoteImage(item.posterUrl)

    Box(
        modifier = modifier
            .aspectRatio(2f / 3f)
            .scale(scale)
            .hoverable(interact)
            .clip(RoundedCornerShape(10.dp))
            .background(DesktopColors.Elevated)
            .border(
                width = if (hovered) 1.5.dp else 1.dp,
                color = if (hovered) Color(0xAAFFFFFF) else DesktopColors.Border,
                shape = RoundedCornerShape(10.dp)
            )
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClick = onClick)
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                Text(item.title, color = DesktopColors.TextMuted, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }

        // Top-right rating pill
        if (item.rating.isNotBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xB808080A))
                    .padding(horizontal = 6.dp, vertical = 3.dp)
            ) {
                Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFFC107), modifier = Modifier.size(11.dp))
                Spacer(Modifier.width(3.dp))
                Text(item.rating, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
        }

        // Desktop hover overlay with quick actions
        if (hovered) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.42f to Color(0x4008080A),
                            1.0f to Color(0xF008080A)
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                Text(
                    text = item.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (item.year.isNotBlank()) {
                    Text(item.year, color = DesktopColors.TextSecondary, fontSize = 11.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(onClick = onPlay)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Putar", tint = Color.Black, modifier = Modifier.size(18.dp))
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(Color(0x9920202A))
                            .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                            .clickable(onClick = onToggleWatchlist)
                    ) {
                        Icon(
                            imageVector = if (inWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                            contentDescription = "Daftar Saya",
                            tint = if (inWatchlist) DesktopColors.Accent else Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopWideRecRow(
    title: String,
    items: List<DesktopMediaItem>,
    onCardClick: (DesktopMediaItem) -> Unit,
    onPlayClick: (DesktopMediaItem) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 48.dp, vertical = 10.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 48.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            items(items, key = { "wide_${it.id}" }) { rawItem ->
                var item by remember(rawItem.id) { mutableStateOf(rawItem) }
                LaunchedEffect(rawItem.id) {
                    if (item.backdropUrl.isBlank()) {
                        item = NontoninDesktopApi.enrichItem(rawItem)
                    }
                }
                val interact = remember { MutableInteractionSource() }
                val hovered by interact.collectIsHoveredAsState()
                val scale by animateFloatAsState(if (hovered) 1.045f else 1f, tween(150))
                val bmp = rememberRemoteImage(item.backdropUrl.ifBlank { item.posterUrl })
                Box(
                    modifier = Modifier
                        .width(268.dp)
                        .aspectRatio(16f / 9f)
                        .scale(scale)
                        .hoverable(interact)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DesktopColors.Elevated)
                        .border(1.dp, if (hovered) DesktopColors.BorderStrong else DesktopColors.Border, RoundedCornerShape(10.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onCardClick(item) }
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0x6608080A), Color(0xEE08080A))))
                    )
                    if (hovered) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xE6FFFFFF))
                                .clickable { onPlayClick(item) }
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Putar", tint = Color.Black, modifier = Modifier.size(22.dp))
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(item.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.rating.isNotBlank()) {
                                Text("★ ${item.rating}", color = Color(0xFF46D369), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                            if (item.year.isNotBlank()) {
                                Text(item.year, color = DesktopColors.TextSecondary, fontSize = 10.5.sp)
                            }
                            if (item.quality.isNotBlank()) {
                                Text(item.quality.uppercase(), color = Color(0xFFD4D4DE), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSpotlightBanner(
    item: DesktopMediaItem,
    badgeLabel: String,
    accentColor: Color,
    onPlay: (DesktopMediaItem) -> Unit,
    onInfo: (DesktopMediaItem) -> Unit
) {
    var enriched by remember(item.id) { mutableStateOf(item) }
    LaunchedEffect(item.id) {
        if (enriched.backdropUrl.isBlank() || enriched.overview.isBlank() || enriched.logoUrl.isBlank()) {
            enriched = NontoninDesktopApi.enrichItem(item)
        }
    }
    val hasWide = enriched.backdropUrl.isNotBlank() && enriched.backdropUrl != enriched.posterUrl
    val bgBmp = rememberRemoteImage(if (hasWide) enriched.backdropUrl else "")
    val sideBmp = rememberRemoteImage(enriched.posterUrl)
    val logoBmp = rememberRemoteImage(enriched.logoUrl)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 48.dp)
            .height(262.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(DesktopColors.Elevated)
            .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(14.dp))
    ) {
        if (bgBmp != null) {
            Image(
                bitmap = bgBmp,
                contentDescription = enriched.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (sideBmp != null) {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xFF0E0E14), Color(0xFF1A1A26)))))
            Image(
                bitmap = sideBmp,
                contentDescription = enriched.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 36.dp, top = 18.dp, bottom = 18.dp)
                    .width(152.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(10.dp))
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.horizontalGradient(listOf(Color(0xF508080A), Color(0xB808080A), Color(0x1808080A))))
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0x1808080A), Color.Transparent, Color(0xE008080A))))
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 28.dp, vertical = 22.dp)
                .widthIn(max = 560.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(accentColor)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(badgeLabel, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
            }
            Spacer(Modifier.height(8.dp))
            if (logoBmp != null) {
                Image(
                    bitmap = logoBmp,
                    contentDescription = enriched.title,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier.height(52.dp).widthIn(max = 260.dp)
                )
            } else if (enriched.logoUrl.isNotBlank()) {
                Spacer(Modifier.height(52.dp))
            } else {
                Text(enriched.title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (enriched.rating.isNotBlank()) MetaPill("★ ${enriched.rating}", accent = true)
                if (enriched.certification.isNotBlank()) MetaPill(enriched.certification)
                if (enriched.year.isNotBlank()) MetaPill(enriched.year)
                if (enriched.quality.isNotBlank()) MetaPill(enriched.quality.uppercase())
            }
            if (enriched.overview.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = enriched.overview,
                    color = Color(0xFFE0E0E8),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { onPlay(enriched) },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                    shape = RoundedCornerShape(7.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Putar", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { onInfo(enriched) },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0x6627272E), contentColor = Color.White),
                    border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                    shape = RoundedCornerShape(7.dp),
                    elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Detail", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun DesktopBrowseGrid(
    heading: String,
    items: List<DesktopMediaItem>,
    loading: Boolean,
    loadingMore: Boolean,
    canLoadMore: Boolean,
    genreOptions: List<String>,
    selectedGenre: String,
    selectedYear: String,
    recentSearches: List<String>,
    onSearchShortcut: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onGenreChange: (String) -> Unit,
    onYearChange: (String) -> Unit,
    onLoadMore: () -> Unit,
    watchlistVersion: Int,
    emptyMessage: String,
    onCardClick: (DesktopMediaItem) -> Unit,
    onPlayClick: (DesktopMediaItem) -> Unit,
    onToggleWatchlist: (DesktopMediaItem) -> Unit
) {
    val years = listOf("Semua", "2026", "2025", "2024", "2023", "2022")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 86.dp, start = 48.dp, end = 48.dp)
    ) {
        Text(heading, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        if (recentSearches.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                item {
                    Text("Terakhir:", color = DesktopColors.TextMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
                items(recentSearches) { q ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color(0xFF1A1A24))
                            .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(99.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSearchShortcut(q) }
                            .padding(horizontal = 11.dp, vertical = 4.dp)
                    ) {
                        Text(q, color = Color(0xFFE4E4EA), fontSize = 11.5.sp)
                    }
                }
                item {
                    Text(
                        "Hapus",
                        color = DesktopColors.Accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onClearSearchHistory)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(genreOptions) { g ->
                val active = g == selectedGenre
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (active) DesktopColors.Accent else DesktopColors.Elevated)
                        .border(1.dp, if (active) DesktopColors.Accent else DesktopColors.Border, RoundedCornerShape(99.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onGenreChange(g) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(g, color = Color.White, fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
            item { Spacer(Modifier.width(8.dp)) }
            items(years) { y ->
                val active = y == selectedYear
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(99.dp))
                        .background(if (active) Color(0x33FFFFFF) else DesktopColors.Surface)
                        .border(1.dp, if (active) Color.White else DesktopColors.Border, RoundedCornerShape(99.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onYearChange(y) }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    Text(y, color = Color.White, fontSize = 12.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        when {
            loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 3.dp)
                }
            }
            items.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(emptyMessage, color = DesktopColors.TextSecondary, fontSize = 14.sp)
                }
            }
            else -> {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 175.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    contentPadding = PaddingValues(bottom = 44.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items, key = { it.id }) { item ->
                        DesktopPosterCard(
                            item = item,
                            inWatchlist = remember(watchlistVersion, item.id) { DesktopStateStore.isInWatchlist(item.id) },
                            onClick = { onCardClick(item) },
                            onPlay = { onPlayClick(item) },
                            onToggleWatchlist = { onToggleWatchlist(item) }
                        )
                    }
                    if (canLoadMore) {
                        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                            ) {
                                Button(
                                    onClick = onLoadMore,
                                    enabled = !loadingMore,
                                    colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                                    border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                                ) {
                                    Text(if (loadingMore) "Memuat…" else "Muat Lebih Banyak", fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopDetailModal(
    detail: DesktopMediaDetail,
    loading: Boolean,
    inWatchlist: Boolean,
    autoTrailerOn: Boolean,
    initialMuted: Boolean,
    onClose: () -> Unit,
    onPlay: (DesktopServer?, DesktopEpisode?) -> Unit,
    onRetrySource: (manualQuery: String) -> Unit,
    onOpenVerify: (url: String) -> Unit,
    onOpenRecommendation: (DesktopMediaItem) -> Unit,
    onToggleWatchlist: () -> Unit,
    onWatchTrailer: (trailerUrl: String, title: String) -> Unit = { _, _ -> },
    onShare: (DesktopMediaItem) -> Unit = {},
    onStartNobar: (DesktopServer?, DesktopEpisode?, DesktopScrapedDetail?) -> Unit = { _, _, _ -> },
    inNobarGroup: Boolean = false,
    canControlNobar: Boolean = true
) {
    val item = detail.item
    val scraped = detail.scraped
    val hasWideBackdrop = item.backdropUrl.isNotBlank() && item.backdropUrl != item.posterUrl
    val backdrop = rememberRemoteImage(if (hasWideBackdrop) item.backdropUrl else "")
    val sidePoster = rememberRemoteImage(item.posterUrl)
    val seasonKeys = remember(scraped) { scraped?.seasons?.keys?.toList().orEmpty() }
    var activeSeason by remember(seasonKeys) { mutableStateOf(seasonKeys.firstOrNull().orEmpty()) }
    var selectedServerIdx by remember(scraped) { mutableIntStateOf(0) }
    var manualQuery by remember(item.id) { mutableStateOf(item.title) }
    var detailMuted by remember(item.id) { mutableStateOf(initialMuted) }
    var detailPaused by remember(item.id) { mutableStateOf(false) }
    val activeEpisodes = remember(scraped, activeSeason) {
        if (activeSeason.isNotBlank()) scraped?.seasons?.get(activeSeason).orEmpty() else emptyList()
    }
    val servers = scraped?.players.orEmpty()
    val activeServer = servers.getOrNull(selectedServerIdx.coerceIn(0, (servers.size - 1).coerceAtLeast(0)))
    val detailTrailerUrl = remember(detail.trailerKey) {
        if (detail.trailerKey.isNotBlank()) NontoninDesktopApi.trailerMp4Url(detail.trailerKey) else ""
    }
    val (detailTrailerFrame, detailTrailerPlaying) = rememberBackgroundTrailerFrame(
        streamUrl = detailTrailerUrl,
        enabled = autoTrailerOn && !detailPaused && detailTrailerUrl.isNotBlank(),
        muted = detailMuted
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose
            )
    ) {
        Surface(
            color = DesktopColors.Surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
            modifier = Modifier
                .widthIn(max = 880.dp)
                .fillMaxWidth(0.88f)
                .padding(vertical = 28.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(340.dp).background(DesktopColors.Elevated)) {
                    if (backdrop != null) {
                        Image(
                            bitmap = backdrop,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else if (sidePoster != null) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(Brush.horizontalGradient(listOf(Color(0xFF101016), Color(0xFF1A1A26))))
                        )
                        Image(
                            bitmap = sidePoster,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 56.dp, top = 28.dp, bottom = 28.dp)
                                .width(176.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(10.dp))
                        )
                    }
                    if (detailTrailerFrame != null && detailTrailerPlaying) {
                        Image(
                            bitmap = detailTrailerFrame,
                            contentDescription = "Trailer",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(listOf(Color(0x1808080A), Color(0x66121218), DesktopColors.Surface)))
                    )
                    if (detailTrailerUrl.isNotBlank()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 24.dp, bottom = 20.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xAA08080A))
                                    .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { detailMuted = !detailMuted }
                            ) {
                                Icon(
                                    imageVector = if (detailMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                    contentDescription = "Mute",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xAA08080A))
                                    .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable { detailPaused = !detailPaused }
                            ) {
                                Icon(
                                    imageVector = if (detailPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                    contentDescription = "Pause",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0xBB08080A))
                            .border(1.dp, DesktopColors.BorderStrong, CircleShape)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(onClick = onClose)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(horizontal = 28.dp, vertical = 20.dp)
                    ) {
                        val detailLogo = rememberRemoteImage(item.logoUrl)
                        if (detailLogo != null) {
                            Image(
                                bitmap = detailLogo,
                                contentDescription = item.title,
                                contentScale = ContentScale.Fit,
                                alignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .height(68.dp)
                                    .widthIn(max = 360.dp)
                            )
                        } else {
                            Text(item.title, color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (item.rating.isNotBlank()) MetaPill("★ ${item.rating}", accent = true)
                            if (detail.certification.isNotBlank()) MetaPill(detail.certification)
                            if (item.year.isNotBlank()) MetaPill(item.year)
                            if (detail.runtimeMinutes > 0) MetaPill("${detail.runtimeMinutes} mnt")
                            MetaPill(if (item.isAnime) "Anime" else if (item.isSeries) "Series" else "Film")
                        }
                    }
                }

                Column(Modifier.padding(horizontal = 28.dp, vertical = 18.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val lockedGuest = inNobarGroup && !canControlNobar
                        val primaryBtnLabel = when {
                            lockedGuest -> "Menunggu Host"
                            inNobarGroup && activeEpisodes.isNotEmpty() -> "Putar Ep ${activeEpisodes.first().number} di Grup"
                            inNobarGroup -> "Putar di Grup"
                            activeEpisodes.isNotEmpty() -> "Putar Ep ${activeEpisodes.first().number}"
                            else -> "Putar"
                        }
                        Button(
                            onClick = { onPlay(activeServer, activeEpisodes.firstOrNull()) },
                            enabled = !lockedGuest,
                            colors = ButtonDefaults.buttonColors(
                                backgroundColor = if (lockedGuest) Color(0x66FFFFFF) else Color.White,
                                contentColor = Color.Black,
                                disabledBackgroundColor = Color(0x44FFFFFF),
                                disabledContentColor = Color(0xAA000000)
                            ),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 11.dp),
                            modifier = Modifier.pointerHoverIcon(if (lockedGuest) PointerIcon.Default else PointerIcon.Hand)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = primaryBtnLabel,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = onToggleWatchlist,
                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 11.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(
                                imageVector = if (inWatchlist) Icons.Rounded.Check else Icons.Rounded.Add,
                                contentDescription = null,
                                tint = if (inWatchlist) DesktopColors.Accent else Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (inWatchlist) "Tersimpan" else "Daftar Saya")
                        }
                        if (detailTrailerUrl.isNotBlank()) {
                            Button(
                                onClick = { onWatchTrailer(detailTrailerUrl, "${item.title} — Trailer") },
                                colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                                border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Text("Trailer", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(DesktopColors.Elevated)
                                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(8.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { onShare(item) }
                        ) {
                            Icon(Icons.Rounded.Share, contentDescription = "Salin Link", tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                        if (!loading && scraped != null && !inNobarGroup) {
                            Button(
                                onClick = { onStartNobar(activeServer, activeEpisodes.firstOrNull(), scraped) },
                                colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                                border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                                shape = RoundedCornerShape(8.dp),
                                elevation = ButtonDefaults.elevation(0.dp, 0.dp),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Text("Nobar", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (loading) {
                            CircularProgressIndicator(
                                color = DesktopColors.Accent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // TV-parity Server selector + list
                    Spacer(Modifier.height(18.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Server", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        if (servers.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Color(0x33E50914))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("${servers.size}", color = Color(0xFFFFB4B8), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    when {
                        loading && detail.sourceStatus == DesktopSourceStatus.LOADING -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(DesktopColors.Elevated)
                                    .border(1.dp, DesktopColors.Border, RoundedCornerShape(10.dp))
                                    .padding(14.dp)
                            ) {
                                CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                Text("Memuat server…", color = DesktopColors.TextSecondary, fontSize = 13.sp)
                            }
                        }
                        servers.isNotEmpty() -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                servers.forEachIndexed { idx, srv ->
                                    val selected = idx == selectedServerIdx
                                    val isDirect = srv.streamType.endsWith("Direct")
                                    val hostLabel = try {
                                        java.net.URI(srv.embedUrl).host.orEmpty().ifBlank { "stream" }
                                    } catch (_: Throwable) { "stream" }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) Color(0x28E50914) else DesktopColors.Elevated)
                                            .border(1.dp, if (selected) DesktopColors.Accent else DesktopColors.Border, RoundedCornerShape(10.dp))
                                            .pointerHoverIcon(PointerIcon.Hand)
                                            .clickable { selectedServerIdx = idx }
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Text(srv.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(if (isDirect) Color(0x3316A34A) else Color(0x332563EB))
                                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                                ) {
                                                    Text(
                                                        text = srv.streamType.uppercase(),
                                                        color = if (isDirect) Color(0xFF86EFAC) else Color(0xFF93C5FD),
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                }
                                            }
                                            Text(hostLabel, color = DesktopColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Button(
                                            onClick = { onPlay(srv, activeEpisodes.firstOrNull()) },
                                            colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.height(30.dp).pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(Modifier.width(3.dp))
                                            Text("Putar", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0x26E50914))
                                    .border(1.dp, Color(0x55E50914), RoundedCornerShape(10.dp))
                                    .padding(14.dp)
                            ) {
                                Text(
                                    text = detail.sourceMessage.ifBlank { "Stream belum tersedia." },
                                    color = Color(0xFFFFD1D4),
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(34.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xAA0C0C10))
                                            .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(6.dp))
                                            .padding(horizontal = 10.dp),
                                        contentAlignment = Alignment.CenterStart
                                    ) {
                                        BasicTextField(
                                            value = manualQuery,
                                            onValueChange = { manualQuery = it },
                                            singleLine = true,
                                            textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                                            cursorBrush = SolidColor(DesktopColors.Accent),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                    Button(
                                        onClick = { onRetrySource(manualQuery) },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                                        shape = RoundedCornerShape(6.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp).pointerHoverIcon(PointerIcon.Hand)
                                    ) {
                                        Text("Cari Ulang", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                    if (detail.sourceBlockedUrl.isNotBlank()) {
                                        Button(
                                            onClick = { onOpenVerify(detail.sourceBlockedUrl) },
                                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Accent, contentColor = Color.White),
                                            shape = RoundedCornerShape(6.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp).pointerHoverIcon(PointerIcon.Hand)
                                        ) {
                                            Text("Verifikasi", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (item.overview.isNotBlank()) {
                        Spacer(Modifier.height(16.dp))
                        Text(item.overview, color = Color(0xFFDCDCE4), fontSize = 14.sp, lineHeight = 22.sp)
                    }

                    if (item.genres.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = "Genre: ${item.genres.joinToString(" · ")}",
                            color = DesktopColors.TextSecondary,
                            fontSize = 13.sp
                        )
                    }
                    if (detail.cast.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("Pemeran", color = DesktopColors.TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(detail.cast) { actor ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(DesktopColors.Elevated)
                                        .border(1.dp, DesktopColors.Border, RoundedCornerShape(99.dp))
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text(actor, color = Color(0xFFE4E4EA), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }

                    if (seasonKeys.isNotEmpty()) {
                        Spacer(Modifier.height(18.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Episode", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            seasonKeys.forEach { sk ->
                                val active = sk == activeSeason
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (active) DesktopColors.Accent else DesktopColors.Elevated)
                                        .pointerHoverIcon(PointerIcon.Hand)
                                        .clickable { activeSeason = sk }
                                        .padding(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Text("Season $sk", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            activeEpisodes.take(24).chunked(6).forEach { rowEps ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowEps.forEach { ep ->
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(DesktopColors.Elevated)
                                                .border(1.dp, DesktopColors.Border, RoundedCornerShape(8.dp))
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable { onPlay(null, ep) }
                                                .padding(vertical = 10.dp)
                                        ) {
                                            Text("Ep ${ep.number}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    repeat(6 - rowEps.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                    if (detail.recommendations.isNotEmpty()) {
                        Spacer(Modifier.height(20.dp))
                        Text("Serupa", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(detail.recommendations, key = { "rec_${it.id}" }) { rec ->
                                DesktopPosterCard(
                                    item = rec,
                                    inWatchlist = DesktopStateStore.isInWatchlist(rec.id),
                                    onClick = { onOpenRecommendation(rec) },
                                    onPlay = { onOpenRecommendation(rec) },
                                    onToggleWatchlist = {},
                                    modifier = Modifier.width(126.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}

@Composable
private fun DesktopVerifyModal(
    url: String,
    onClose: () -> Unit,
    onSaveAndRetry: (cookieHeader: String, userAgent: String) -> Unit
) {
    var cookieInput by remember { mutableStateOf(DesktopVerifyStore.getCookieForUrl(url)) }
    var uaInput by remember { mutableStateOf(DesktopVerifyStore.getUserAgent()) }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xC8000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose
            )
    ) {
        Surface(
            color = DesktopColors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
            modifier = Modifier
                .width(520.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Verifikasi Sumber", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = DesktopColors.TextSecondary)
                    }
                }
                Text(
                    "Verifikasi diperlukan untuk memuat katalog.",
                    color = DesktopColors.TextSecondary,
                    fontSize = 12.5.sp
                )
                Text(url, color = Color(0xFFFFB4B8), fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Button(
                    onClick = {
                        try {
                            if (java.awt.Desktop.isDesktopSupported()) {
                                java.awt.Desktop.getDesktop().browse(java.net.URI(url))
                            }
                        } catch (_: Throwable) {}
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                    border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text("Buka di Browser", fontSize = 12.5.sp)
                }
                Text("Cookie (mis. cf_clearance=...)", color = DesktopColors.TextSecondary, fontSize = 11.5.sp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xAA0C0C10))
                        .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(8.dp))
                        .padding(10.dp)
                ) {
                    BasicTextField(
                        value = cookieInput,
                        onValueChange = { cookieInput = it },
                        textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                        cursorBrush = SolidColor(DesktopColors.Accent),
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Text("User-Agent (opsional)", color = DesktopColors.TextSecondary, fontSize = 11.5.sp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xAA0C0C10))
                        .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BasicTextField(
                        value = uaInput,
                        onValueChange = { uaInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                        cursorBrush = SolidColor(DesktopColors.Accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = onClose,
                        colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Text("Batal", fontSize = 12.5.sp)
                    }
                    Button(
                        onClick = { onSaveAndRetry(cookieInput, uaInput) },
                        colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Accent, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Text("Simpan & Cari Ulang", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopSettingsModal(
    autoTrailerOn: Boolean,
    discordRpcOn: Boolean,
    onAutoTrailerChanged: (Boolean) -> Unit,
    onDiscordRpcChanged: (Boolean) -> Unit,
    onClose: () -> Unit,
    onClearCache: () -> Unit,
    onPlayerChanged: (String) -> Unit
) {
    var healthText by remember { mutableStateOf("Memeriksa…") }
    var selectedPlayer by remember { mutableStateOf(DesktopStateStore.preferredPlayer) }

    LaunchedEffect(Unit) {
        healthText = NontoninDesktopApi.checkHealth()
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose
            )
    ) {
        Surface(
            color = DesktopColors.Surface,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
            modifier = Modifier
                .width(480.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(Modifier.padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Pengaturan", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = DesktopColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(DesktopColors.Elevated)
                        .border(1.dp, DesktopColors.Border, RoundedCornerShape(8.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("Server", color = DesktopColors.TextSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(healthText, color = DesktopColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(DesktopColors.Elevated)
                        .border(1.dp, DesktopColors.Border, RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onAutoTrailerChanged(!autoTrailerOn) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("Trailer latar", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(
                        text = if (autoTrailerOn) "ON" else "OFF",
                        color = if (autoTrailerOn) DesktopColors.Accent else DesktopColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(DesktopColors.Elevated)
                        .border(1.dp, DesktopColors.Border, RoundedCornerShape(8.dp))
                        .pointerHoverIcon(PointerIcon.Hand)
                        .clickable { onDiscordRpcChanged(!discordRpcOn) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Text("Discord RPC", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(
                        text = if (discordRpcOn) "ON" else "OFF",
                        color = if (discordRpcOn) DesktopColors.Accent else DesktopColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(16.dp))
                Text("Player", color = DesktopColors.TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((value, label) in listOf("auto" to "Auto", "mpv" to "mpv", "vlc" to "VLC", "browser" to "Browser")) {
                        val active = value == selectedPlayer
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) Color(0x33E50914) else DesktopColors.Elevated)
                                .border(1.dp, if (active) DesktopColors.Accent else DesktopColors.Border, RoundedCornerShape(8.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    selectedPlayer = value
                                    onPlayerChanged(value)
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (active) {
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = DesktopColors.Accent, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onClearCache,
                        colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                        border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                    ) {
                        Text("Bersihkan Cache", fontSize = 12.5.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Text("Nontonin Desktop · v1.0", color = DesktopColors.TextMuted, fontSize = 11.5.sp)
                }
            }
        }
    }
}

@Composable
private fun MetaPill(text: String, accent: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (accent) Color(0x33E50914) else Color(0x33FFFFFF))
            .border(1.dp, if (accent) Color(0x88E50914) else Color(0x33FFFFFF), RoundedCornerShape(6.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            color = if (accent) Color(0xFFFFB4B8) else Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
