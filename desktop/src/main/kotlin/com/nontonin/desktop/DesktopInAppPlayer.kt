package com.nontonin.desktop

import androidx.compose.runtime.rememberCoroutineScope
import com.nontonin.app.NobarChatMessage
import com.nontonin.app.NobarClient
import com.nontonin.app.NobarListener
import com.nontonin.app.NobarMedia
import com.nontonin.app.NobarMember
import com.nontonin.app.NobarPlayback
import com.nontonin.app.NobarSession
import com.nontonin.app.NobarWelcome
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.IconButton
import androidx.compose.material.Slider
import androidx.compose.material.SliderDefaults
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class DesktopQualityVariant(
    val label: String,
    val url: String
)

private val RES_RE = Regex("""RESOLUTION=\d+x(\d+)""", RegexOption.IGNORE_CASE)

private suspend fun probeHlsVariants(masterUrl: String, referer: String): List<DesktopQualityVariant> = withContext(Dispatchers.IO) {
    if (!masterUrl.contains(".m3u8", ignoreCase = true)) {
        return@withContext listOf(DesktopQualityVariant("Auto", masterUrl))
    }
    var conn: HttpURLConnection? = null
    try {
        conn = (URI(masterUrl).toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = 5_000
            if (referer.isNotBlank()) setRequestProperty("Referer", referer)
            setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36")
        }
        if (conn.responseCode !in 200..299) {
            return@withContext listOf(DesktopQualityVariant("Auto", masterUrl))
        }
        val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val baseUri = URI(masterUrl)
        val lines = body.lines().map { it.trim() }
        val found = LinkedHashMap<String, String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF")) {
                val h = RES_RE.find(line)?.groupValues?.get(1)?.toIntOrNull()
                val nextUrl = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (h != null && nextUrl != null) {
                    val abs = try { baseUri.resolve(nextUrl).toString() } catch (_: Throwable) { nextUrl }
                    found["${h}p"] = abs
                }
            }
            i++
        }
        if (found.isEmpty()) {
            listOf(DesktopQualityVariant("Auto", masterUrl))
        } else {
            val sorted = found.entries
                .sortedByDescending { it.key.removeSuffix("p").toIntOrNull() ?: 0 }
                .map { DesktopQualityVariant(it.key, it.value) }
            listOf(DesktopQualityVariant("Auto", masterUrl)) + sorted
        }
    } catch (_: Throwable) {
        listOf(DesktopQualityVariant("Auto", masterUrl))
    } finally {
        conn?.disconnect()
    }
}

/**
 * Integrated Nontonin Desktop Player Overlay.
 * Plays direct HLS/MP4 streams with ffmpeg video + synced PCM audio, HLS resolution switcher,
 * fullscreen toggle, resume saving, and 5s auto-next episode countdown.
 */
@Composable
fun DesktopInAppPlayerOverlay(
    title: String,
    stream: DesktopPlayableStream,
    servers: List<DesktopServer>,
    activeServerIdx: Int,
    startSec: Int,
    hasNextEpisode: Boolean,
    isFullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onBack: (positionSec: Int) -> Unit,
    onSwitchServer: (Int) -> Unit,
    onNextEpisode: () -> Unit,
    onOpenExternal: (positionSec: Int) -> Unit,
    nobar: DesktopNobarLaunch? = null,
    nextEpisodeNobarMedia: NobarMedia? = null,
    onNobarChangeMedia: (NobarMedia, Boolean, Int) -> Unit = { _, _, _ -> },
    onNobarStopMedia: (byName: String) -> Unit = {},
    onLeaveNobar: () -> Unit = {},
    onToast: (String) -> Unit = {}
) {
    val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    var speedIdx by remember { mutableIntStateOf(1) }
    var paused by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(0.85f) }
    var frame by remember(stream.url) { mutableStateOf<ImageBitmap?>(null) }
    var currentSec by remember(stream.url) { mutableIntStateOf(startSec.coerceAtLeast(0)) }
    var seekNonce by remember(stream.url) { mutableIntStateOf(0) }
    var showOsd by remember { mutableStateOf(true) }
    var osdTick by remember { mutableIntStateOf(0) }
    var scrubbingPos by remember { mutableFloatStateOf(-1f) }
    var qualityVariants by remember(stream.url, stream.variants) {
        mutableStateOf(
            if (stream.variants.isNotEmpty()) stream.variants
            else listOf(DesktopQualityVariant("Auto", stream.url))
        )
    }
    var qualityIdx by remember(stream.url, stream.variants) {
        val defaultIdx = stream.variants.indexOfFirst { it.url == stream.url }.coerceAtLeast(0)
        mutableIntStateOf(defaultIdx)
    }
    var showQualityMenu by remember { mutableStateOf(false) }
    var autoNextCountdown by remember(stream.url) { mutableIntStateOf(0) }

    // Nobar watch-party state
    var nobarConnected by remember(nobar?.code) { mutableStateOf(false) }
    var nobarIsHost by remember(nobar?.code) { mutableStateOf(nobar?.isHost == true) }
    var nobarMode by remember(nobar?.code) { mutableStateOf(NobarClient.MODE_HOST) }
    var nobarMembers by remember(nobar?.code) { mutableStateOf<List<NobarMember>>(emptyList()) }
    var nobarChat by remember(nobar?.code) { mutableStateOf<List<NobarChatMessage>>(emptyList()) }
    var nobarDrawerOpen by remember(nobar?.code) { mutableStateOf(false) }
    var nobarUnread by remember(nobar?.code) { mutableIntStateOf(0) }
    var nobarEmojis by remember(nobar?.code) { mutableStateOf<List<DesktopFloatingEmoji>>(emptyList()) }
    var nobarSessionRef by remember(nobar?.code) { mutableStateOf<NobarSession?>(null) }
    var hostIsBuffering by remember(nobar?.code) { mutableStateOf(false) }
    var guestPausedForHostBuffer by remember(nobar?.code) { mutableStateOf(false) }
    var lastAutoSeekMs by remember(nobar?.code) { mutableStateOf(0L) }
    var playAtJob by remember(nobar?.code) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var emojiSeq by remember { mutableStateOf(0L) }
    val applyingRemote = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val uiScope = rememberCoroutineScope()
    val nobarLocked = nobar != null && nobarMode == NobarClient.MODE_HOST && !nobarIsHost

    DisposableEffect(nobar?.code, nobar?.clientId) {
        if (nobar == null) {
            nobarSessionRef = null
            onDispose {}
        } else {
            val session = NobarSession(nobar.code, nobar.name, nobar.clientId, object : NobarListener {
                override fun onConnected(welcome: NobarWelcome) {
                    javax.swing.SwingUtilities.invokeLater {
                        nobarConnected = true
                        nobarIsHost = welcome.isHost
                        nobarMode = welcome.controlMode
                        nobarMembers = welcome.members
                        nobarChat = welcome.chat
                        if (!welcome.isHost) {
                            applyingRemote.set(true)
                            val targetSec = (welcome.playback.estimatedPositionMs(nobarSessionRef?.serverTimeOffsetMs ?: 0L) / 1000L).toInt()
                            if (kotlin.math.abs(currentSec - targetSec) > 1) {
                                currentSec = targetSec
                                seekNonce++
                            }
                            paused = !welcome.playback.playing
                            uiScope.launch { delay(200L); applyingRemote.set(false) }
                        } else {
                            onToast("Nobar ${nobar.code} siap")
                        }
                    }
                }
                override fun onMembers(hostId: String, members: List<NobarMember>) {
                    javax.swing.SwingUtilities.invokeLater {
                        val prevIds = nobarMembers.map { it.id }.toSet()
                        val newIds = members.map { it.id }.toSet()
                        val joined = members.firstOrNull { it.id !in prevIds && it.id != nobar.clientId }
                        val left = nobarMembers.firstOrNull { it.id !in newIds && it.id != nobar.clientId }
                        nobarIsHost = hostId == nobar.clientId
                        nobarMembers = members
                        if (joined != null) onToast("${joined.name} bergabung")
                        else if (left != null) onToast("${left.name} keluar")
                    }
                }
                override fun onSync(action: String, byId: String, byName: String, playback: NobarPlayback, media: NobarMedia?, serverTime: Long) {
                    if (byId == nobar.clientId && action != "prepare" && action != "play_at") return
                    javax.swing.SwingUtilities.invokeLater {
                        val targetSec = (playback.estimatedPositionMs(nobarSessionRef?.serverTimeOffsetMs ?: 0L) / 1000L).toInt()
                        if (action == "stop_media") {
                            playAtJob?.cancel()
                            onNobarStopMedia(byName)
                            return@invokeLater
                        }
                        if (action == "prepare") {
                            playAtJob?.cancel()
                            applyingRemote.set(true)
                            paused = true
                            if (kotlin.math.abs(currentSec - targetSec) > 1) {
                                currentSec = targetSec
                                seekNonce++
                            }
                            onToast("Menyelaraskan detik dengan $byName…")
                            val readySeq = playback.seq
                            uiScope.launch {
                                delay(250L)
                                applyingRemote.set(false)
                                nobarSessionRef?.sendReady(readySeq)
                            }
                            return@invokeLater
                        }
                        if (action == "play_at") {
                            playAtJob?.cancel()
                            val offset = nobarSessionRef?.serverTimeOffsetMs ?: 0L
                            val delayMs = if (playback.playAt > 0L) {
                                (playback.playAt - (System.currentTimeMillis() + offset)).coerceIn(0L, 4000L)
                            } else 0L
                            applyingRemote.set(true)
                            paused = true
                            if (kotlin.math.abs(currentSec - targetSec) > 1) {
                                currentSec = targetSec
                                seekNonce++
                            }
                            playAtJob = uiScope.launch {
                                delay(delayMs)
                                paused = false
                                onToast("Mulai serentak")
                                delay(200L)
                                applyingRemote.set(false)
                            }
                            return@invokeLater
                        }
                        if (action == "pause") {
                            playAtJob?.cancel()
                        }
                        if (action == "change_media" && media != null && media.link.isNotBlank()) {
                            onToast("$byName mengganti ke ${media.title.ifBlank { media.episodeTitle }}")
                            onNobarChangeMedia(media, playback.playing, targetSec)
                            return@invokeLater
                        }
                        applyingRemote.set(true)
                        var corrected = false
                        val nowMs = System.currentTimeMillis()
                        val absDrift = kotlin.math.abs(currentSec - targetSec)
                        if (action == "seek") {
                            currentSec = targetSec
                            seekNonce++
                            lastAutoSeekMs = nowMs
                            corrected = true
                        } else if (action == "state") {
                            // 3s threshold + 4s cooldown avoids ffmpeg restart/rebuffer loops
                            if (absDrift > 3 && nowMs - lastAutoSeekMs >= 4000L) {
                                currentSec = targetSec
                                seekNonce++
                                lastAutoSeekMs = nowMs
                                corrected = true
                            }
                        } else if (absDrift > 2) {
                            currentSec = targetSec
                            seekNonce++
                            lastAutoSeekMs = nowMs
                            corrected = true
                        }
                        if (playback.playing) guestPausedForHostBuffer = false
                        if (!hostIsBuffering && paused != !playback.playing) {
                            paused = !playback.playing
                            corrected = true
                        }
                        if (action == "state") {
                            if (corrected) onToast("Sinkron ulang ke host (${formatSec(targetSec)})")
                        } else {
                            val verb = when (action) {
                                "play" -> "Memutar"
                                "pause" -> "Menjeda"
                                "seek" -> "Geser ke ${formatSec(targetSec)}"
                                "change_media" -> "Ganti tontonan"
                                else -> "Sinkron"
                            }
                            onToast("$byName: $verb")
                        }
                        uiScope.launch { delay(200L); applyingRemote.set(false) }
                    }
                }
                override fun onChat(message: NobarChatMessage) {
                    javax.swing.SwingUtilities.invokeLater {
                        nobarChat = (nobarChat + message).takeLast(60)
                        if (!nobarDrawerOpen && message.fromId != nobar.clientId) {
                            nobarUnread++
                            onToast("${message.fromName}: ${message.text.take(40)}")
                        }
                    }
                }
                override fun onReaction(emoji: String, fromId: String, fromName: String) {
                    if (fromId == nobar.clientId) return
                    javax.swing.SwingUtilities.invokeLater {
                        val id = ++emojiSeq
                        val item = DesktopFloatingEmoji(id, emoji, randomEmojiX())
                        nobarEmojis = (nobarEmojis + item).takeLast(14)
                        uiScope.launch {
                            delay(2400L)
                            nobarEmojis = nobarEmojis.filterNot { it.id == id }
                        }
                    }
                }
                override fun onModeChanged(controlMode: String, by: String) {
                    javax.swing.SwingUtilities.invokeLater {
                        nobarMode = controlMode
                        val label = if (controlMode == NobarClient.MODE_ALL) "Semua boleh kontrol" else "Host saja"
                        onToast("$by: $label")
                    }
                }
                override fun onBuffering(fromId: String, fromName: String, isHostBuf: Boolean, buffering: Boolean, bufferingNames: List<String>) {
                    javax.swing.SwingUtilities.invokeLater {
                        val bufSet = bufferingNames.toSet()
                        nobarMembers = nobarMembers.map { m ->
                            m.copy(buffering = if (m.id == fromId) buffering else m.name in bufSet)
                        }
                        if (isHostBuf && fromId != nobar.clientId) {
                            hostIsBuffering = buffering
                            if (buffering) {
                                if (!paused) {
                                    guestPausedForHostBuffer = true
                                    paused = true
                                }
                                onToast("$fromName (host) sedang buffering…")
                            } else {
                                if (guestPausedForHostBuffer) {
                                    guestPausedForHostBuffer = false
                                    paused = false
                                }
                                onToast("$fromName lanjut memutar")
                            }
                        } else if (buffering && fromId != nobar.clientId) {
                            onToast("$fromName sedang buffering…")
                        }
                    }
                }
                override fun onError(message: String) {
                    javax.swing.SwingUtilities.invokeLater { onToast(message) }
                }
                override fun onDisconnected(reason: String, willReconnect: Boolean) {
                    javax.swing.SwingUtilities.invokeLater {
                        nobarConnected = false
                    }
                }
            })
            nobarSessionRef = session
            session.connect()
            onDispose {
                session.close()
                nobarSessionRef = null
            }
        }
    }

    fun emitNobarSync(action: String, isPlaying: Boolean, posSec: Int) {
        val s = nobarSessionRef ?: return
        if (applyingRemote.get() || !s.canControl) return
        s.sendSync(action, isPlaying, posSec.coerceAtLeast(0) * 1000L)
    }

    // Quota-friendly adaptive heartbeat: 12s while playing, 0 messages while paused!
    LaunchedEffect(nobar?.code, nobarIsHost, nobarConnected, stream.isDirect) {
        if (nobar == null || !nobarIsHost || !nobarConnected || !stream.isDirect) return@LaunchedEffect
        while (true) {
            delay(12_000L)
            val s = nobarSessionRef
            if (s != null && s.isHost && s.isConnected && !paused && !applyingRemote.get()) {
                s.sendSync("state", true, currentSec.coerceAtLeast(0) * 1000L)
            }
        }
    }

    val activeStreamUrl = qualityVariants.getOrNull(qualityIdx.coerceIn(0, (qualityVariants.size - 1).coerceAtLeast(0)))?.url
        ?: stream.url
    val activeQualityLabel = qualityVariants.getOrNull(qualityIdx.coerceIn(0, (qualityVariants.size - 1).coerceAtLeast(0)))?.label
        ?: "Auto"

    val audioPlayer = remember { DesktopPcmAudioPlayer() }
    val width = 1024
    val height = 576
    val frameBytes = width * height * 4

    LaunchedEffect(stream.url, stream.isDirect, stream.variants) {
        if (stream.isDirect && stream.variants.isEmpty()) {
            qualityVariants = probeHlsVariants(stream.url, stream.referer)
            qualityIdx = 0
        }
    }

    LaunchedEffect(autoNextCountdown) {
        if (autoNextCountdown > 0) {
            delay(1000L)
            if (autoNextCountdown == 1) {
                autoNextCountdown = 0
                if (nextEpisodeNobarMedia != null && nobarSessionRef?.canControl == true && !applyingRemote.get()) {
                    nobarSessionRef?.sendSync("change_media", true, 0L, nextEpisodeNobarMedia)
                }
                onNextEpisode()
            } else {
                autoNextCountdown -= 1
            }
        }
    }

    // Decode direct streams (video + synced PCM audio) inside the window using ffmpeg
    DisposableEffect(activeStreamUrl, stream.isDirect, paused, speedIdx, seekNonce) {
        if (!stream.isDirect || paused || !DesktopTrailerDecoder.isFfmpegAvailable()) {
            audioPlayer.stop()
            onDispose { audioPlayer.stop() }
        } else {
            val stopFlag = java.util.concurrent.atomic.AtomicBoolean(false)
            var proc: Process? = null
            val seekStart = currentSec
            val speed = speeds[speedIdx]
            audioPlayer.setVolume(volume)
            audioPlayer.setMuted(muted)
            audioPlayer.start(
                streamUrl = activeStreamUrl,
                referer = stream.referer,
                seekSec = seekStart,
                speed = speed,
                loop = false
            )
            val t = thread(isDaemon = true, name = "desktop-main-player") {
                val buf = ByteArray(frameBytes)
                var playedAny = false
                try {
                    val cmd = buildList {
                        add("ffmpeg")
                        add("-loglevel"); add("error")
                        add("-re")
                        if (stream.referer.isNotBlank()) {
                            add("-headers"); add("Referer: ${stream.referer}\r\n")
                        }
                        if (seekStart > 0) {
                            add("-ss"); add(seekStart.toString())
                        }
                        add("-i"); add(activeStreamUrl)
                        add("-an")
                        add("-vf"); add("setpts=${1f / speed}*PTS,scale=$width:$height:force_original_aspect_ratio=decrease,pad=$width:$height:(ow-iw)/2:(oh-ih)/2,fps=24")
                        add("-f"); add("rawvideo")
                        add("-pix_fmt"); add("rgba")
                        add("-")
                    }
                    proc = ProcessBuilder(cmd).start()
                    val inp = proc!!.inputStream
                    var frameCount = 0
                    while (!stopFlag.get()) {
                        var off = 0
                        while (off < frameBytes && !stopFlag.get()) {
                            val n = inp.read(buf, off, frameBytes - off)
                            if (n <= 0) break
                            off += n
                        }
                        if (off < frameBytes || stopFlag.get()) break
                        playedAny = true
                        frameCount++
                        if (frameCount % 24 == 0) currentSec += 1
                        frame = DesktopTrailerDecoder.bytesToBitmap(buf.copyOf())
                    }
                    // Trigger 5s auto-next countdown on natural episode completion (skip for locked guests)
                    if (playedAny && !stopFlag.get() && hasNextEpisode && !nobarLocked) {
                        autoNextCountdown = 5
                    }
                } catch (_: Throwable) {
                } finally {
                    try { proc?.destroyForcibly() } catch (_: Throwable) {}
                }
            }
            onDispose {
                stopFlag.set(true)
                audioPlayer.stop()
                try {
                    proc?.destroyForcibly()
                    proc?.waitFor(200, TimeUnit.MILLISECONDS)
                } catch (_: Throwable) {}
                t.interrupt()
            }
        }
    }

    LaunchedEffect(muted, volume) {
        audioPlayer.setMuted(muted)
        audioPlayer.setVolume(volume)
    }

    LaunchedEffect(osdTick, paused) {
        if (!paused) {
            delay(4500L)
            showOsd = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) {
                showOsd = !showOsd
                osdTick++
            }
    ) {
        when {
            !stream.isDirect -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp)
                ) {
                    Text("Server ini memakai player web", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = { DesktopVerifyWindow.openEmbedPlayer(stream.url, title) },
                            colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (DesktopVerifyWindow.isEmbeddedWebKitAvailable()) "Buka Player Web" else "Buka di Browser",
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = { onBack(currentSec) },
                            colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                            border = BorderStroke(1.dp, DesktopColors.BorderStrong),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                        ) {
                            Text("Kembali")
                        }
                    }
                }
            }
            frame != null -> {
                Image(
                    bitmap = frame!!,
                    contentDescription = title,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    CircularProgressIndicator(color = DesktopColors.Accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (DesktopTrailerDecoder.isFfmpegAvailable()) "Memuat ${stream.label}…" else "Install ffmpeg atau buka player eksternal",
                        color = DesktopColors.TextSecondary,
                        fontSize = 13.sp
                    )
                }
            }
        }

        // Auto-next episode 5s countdown card
        if (autoNextCountdown > 0 && hasNextEpisode) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 28.dp, bottom = 112.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xF0121218))
                    .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(10.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column {
                    Text("Episode berikutnya", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("Mulai dalam ${autoNextCountdown}d", color = DesktopColors.TextSecondary, fontSize = 11.5.sp)
                }
                Button(
                    onClick = {
                        autoNextCountdown = 0
                        if (nobarLocked) {
                            onToast("Hanya host yang bisa ganti episode")
                            return@Button
                        }
                        if (nextEpisodeNobarMedia != null && nobarSessionRef?.canControl == true && !applyingRemote.get()) {
                            nobarSessionRef?.sendSync("change_media", true, 0L, nextEpisodeNobarMedia)
                        }
                        onNextEpisode()
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color.White, contentColor = Color.Black),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text("Putar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { autoNextCountdown = 0 },
                    colors = ButtonDefaults.buttonColors(backgroundColor = DesktopColors.Elevated, contentColor = Color.White),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                ) {
                    Text("Batal", fontSize = 12.sp)
                }
            }
        }

        if (showOsd || !stream.isDirect) {
            // Top bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color(0xD8000000), Color.Transparent)))
                    .padding(horizontal = 24.dp, vertical = 18.dp)
            ) {
                IconButton(onClick = { onBack(currentSec) }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Kembali", tint = Color.White)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(stream.label, color = DesktopColors.TextSecondary, fontSize = 11.sp)
                }
                if (stream.isDirect) {
                    Box {
                        Box(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (qualityVariants.size > 1) Color(0x88181822) else Color(0x44181822))
                                .border(1.dp, if (showQualityMenu) DesktopColors.Accent else DesktopColors.BorderStrong, RoundedCornerShape(6.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    if (qualityVariants.size > 1) showQualityMenu = !showQualityMenu
                                    osdTick++
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = if (qualityVariants.size > 1) "$activeQualityLabel ▾" else activeQualityLabel,
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (showQualityMenu && qualityVariants.size > 1) {
                            androidx.compose.material.DropdownMenu(
                                expanded = showQualityMenu,
                                onDismissRequest = { showQualityMenu = false },
                                modifier = Modifier.background(DesktopColors.Elevated)
                            ) {
                                qualityVariants.forEachIndexed { idx, v ->
                                    androidx.compose.material.DropdownMenuItem(
                                        onClick = {
                                            qualityIdx = idx
                                            showQualityMenu = false
                                            seekNonce++
                                            osdTick++
                                        }
                                    ) {
                                        Text(
                                            text = v.label,
                                            color = if (idx == qualityIdx) DesktopColors.Accent else Color.White,
                                            fontSize = 12.sp,
                                            fontWeight = if (idx == qualityIdx) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                servers.take(4).forEachIndexed { idx, srv ->
                    val selected = idx == activeServerIdx
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) Color(0x44E50914) else Color(0x66181822))
                            .border(1.dp, if (selected) DesktopColors.Accent else DesktopColors.BorderStrong, RoundedCornerShape(6.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable { onSwitchServer(idx) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(srv.label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                IconButton(onClick = onToggleFullscreen, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(
                        imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                        contentDescription = "Fullscreen (F11)",
                        tint = Color.White
                    )
                }
                IconButton(onClick = { onOpenExternal(currentSec) }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Buka di mpv/VLC", tint = Color.White)
                }
            }

            // Bottom OSD controls
            if (stream.isDirect) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000))))
                        .padding(horizontal = 28.dp, vertical = 18.dp)
                ) {
                    val sliderVal = if (scrubbingPos >= 0f) scrubbingPos else currentSec.toFloat()
                    val sliderMax = maxOf(currentSec + 120, 600).toFloat()
                    Slider(
                        value = sliderVal.coerceIn(0f, sliderMax),
                        valueRange = 0f..sliderMax,
                        enabled = !nobarLocked,
                        onValueChange = {
                            if (nobarLocked) return@Slider
                            scrubbingPos = it
                            osdTick++
                        },
                        onValueChangeFinished = {
                            if (nobarLocked) {
                                onToast("Mode Host saja — garis waktu dikunci")
                                return@Slider
                            }
                            if (scrubbingPos >= 0f) {
                                currentSec = scrubbingPos.toInt()
                                scrubbingPos = -1f
                                seekNonce++
                                emitNobarSync("seek", !paused, currentSec)
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = DesktopColors.Accent,
                            activeTrackColor = DesktopColors.Accent,
                            inactiveTrackColor = Color(0x55FFFFFF)
                        )
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconButton(
                            onClick = {
                                if (nobarLocked) { onToast("Mode Host saja — hanya host yang bisa kontrol"); return@IconButton }
                                currentSec = (currentSec - 10).coerceAtLeast(0); seekNonce++; osdTick++; emitNobarSync("seek", !paused, currentSec)
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).alpha(if (nobarLocked) 0.45f else 1f)
                        ) {
                            Icon(Icons.Rounded.Replay10, contentDescription = "-10s", tint = Color.White)
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(if (nobarLocked) Color(0x88FFFFFF) else Color.White)
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable {
                                    if (nobarLocked) { onToast("Mode Host saja — hanya host yang bisa kontrol"); return@clickable }
                                    paused = !paused
                                    osdTick++
                                    emitNobarSync(if (paused) "pause" else "play", !paused, currentSec)
                                }
                        ) {
                            Icon(
                                imageVector = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = "Play/Pause",
                                tint = Color.Black,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                if (nobarLocked) { onToast("Mode Host saja — hanya host yang bisa kontrol"); return@IconButton }
                                currentSec += 10; seekNonce++; osdTick++; emitNobarSync("seek", !paused, currentSec)
                            },
                            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).alpha(if (nobarLocked) 0.45f else 1f)
                        ) {
                            Icon(Icons.Rounded.Forward10, contentDescription = "+10s", tint = Color.White)
                        }
                        Text(formatSec(currentSec), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(10.dp))
                        IconButton(onClick = { muted = !muted; osdTick++ }, modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)) {
                            Icon(
                                imageVector = if (muted || volume <= 0.01f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                contentDescription = "Mute/Unmute",
                                tint = Color.White
                            )
                        }
                        Slider(
                            value = if (muted) 0f else volume,
                            onValueChange = { v ->
                                volume = v
                                if (v > 0.01f) muted = false
                                osdTick++
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = DesktopColors.Accent,
                                inactiveTrackColor = Color(0x44FFFFFF)
                            ),
                            modifier = Modifier.width(96.dp)
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0x66181822))
                                .border(1.dp, DesktopColors.BorderStrong, RoundedCornerShape(6.dp))
                                .pointerHoverIcon(PointerIcon.Hand)
                                .clickable { speedIdx = (speedIdx + 1) % speeds.size; osdTick++ }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text("${speeds[speedIdx]}×", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        if (hasNextEpisode) {
                            Button(
                                onClick = {
                                    if (nobarLocked) {
                                        onToast("Hanya host yang bisa ganti episode")
                                        return@Button
                                    }
                                    if (nextEpisodeNobarMedia != null && nobarSessionRef?.canControl == true && !applyingRemote.get()) {
                                        nobarSessionRef?.sendSync("change_media", true, 0L, nextEpisodeNobarMedia)
                                    }
                                    onNextEpisode()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    backgroundColor = if (nobarLocked) Color(0x66FFFFFF) else Color.White,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand)
                            ) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Ep Berikutnya", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        // Nobar pill, side drawer, and floating emoji layer
        if (nobar != null) {
            DesktopNobarPlayerPanel(
                code = nobar.code,
                connected = nobarConnected,
                isHost = nobarIsHost,
                controlMode = nobarMode,
                myClientId = nobar.clientId,
                members = nobarMembers,
                chat = nobarChat,
                drawerOpen = nobarDrawerOpen,
                unreadCount = nobarUnread,
                floatingEmojis = nobarEmojis,
                onToggleDrawer = {
                    nobarDrawerOpen = !nobarDrawerOpen
                    if (nobarDrawerOpen) nobarUnread = 0
                },
                onCopyCode = {
                    DesktopNobarPrefs.copyCode(nobar.code)
                    onToast("Kode ${nobar.code} disalin")
                },
                onToggleMode = {
                    val next = if (nobarMode == NobarClient.MODE_HOST) NobarClient.MODE_ALL else NobarClient.MODE_HOST
                    nobarSessionRef?.sendSetMode(next)
                },
                onSendChat = { nobarSessionRef?.sendChat(it) },
                onSendReaction = { em ->
                    val id = ++emojiSeq
                    val item = DesktopFloatingEmoji(id, em, randomEmojiX())
                    nobarEmojis = (nobarEmojis + item).takeLast(14)
                    uiScope.launch {
                        delay(2400L)
                        nobarEmojis = nobarEmojis.filterNot { it.id == id }
                    }
                    nobarSessionRef?.sendReaction(em)
                },
                onLeave = {
                    nobarSessionRef?.close()
                    nobarSessionRef = null
                    onLeaveNobar()
                }
            )
        }
    }
}

private fun formatSec(totalSec: Int): String {
    val s = totalSec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%02d:%02d", m, sec)
}
