package com.nontonin.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.FloatControl
import javax.sound.sampled.SourceDataLine
import kotlin.concurrent.thread
import kotlin.math.log10
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo

/**
 * Pure-JVM stereo PCM audio player piped from `ffmpeg` into `javax.sound.sampled.SourceDataLine`.
 * Works on Windows, Linux, and macOS with zero native audio library dependencies.
 * Gracefully no-ops on headless environments with no audio output device.
 */
class DesktopPcmAudioPlayer {
    @Volatile private var stopped = false
    @Volatile private var muted = false
    @Volatile private var volume = 0.85f
    @Volatile private var process: Process? = null
    @Volatile private var line: SourceDataLine? = null
    @Volatile private var worker: Thread? = null

    fun setMuted(isMuted: Boolean) {
        muted = isMuted
        applyGain()
    }

    fun setVolume(vol: Float) {
        volume = vol.coerceIn(0f, 1f)
        applyGain()
    }

    private fun applyGain() {
        val sdl = line ?: return
        try {
            if (sdl.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                val ctrl = sdl.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl
                val linear = if (muted || volume <= 0.001f) 0.0001f else volume
                val dB = (20.0 * log10(linear.toDouble())).toFloat().coerceIn(ctrl.minimum, ctrl.maximum)
                ctrl.value = dB
            }
        } catch (_: Throwable) {}
    }

    fun start(
        streamUrl: String,
        referer: String = "",
        seekSec: Int = 0,
        speed: Float = 1.0f,
        loop: Boolean = false
    ) {
        stop()
        if (!DesktopTrailerDecoder.isFfmpegAvailable() || streamUrl.isBlank()) return
        stopped = false
        val running = AtomicBoolean(true)
        worker = thread(isDaemon = true, name = "desktop-pcm-audio") {
            val fmt = AudioFormat(44100f, 16, 2, true, false)
            val sdl = try {
                AudioSystem.getSourceDataLine(fmt).apply {
                    open(fmt, 32768)
                    start()
                }
            } catch (_: Throwable) {
                // Headless server or busy audio device — keep video playing silently.
                return@thread
            }
            line = sdl
            applyGain()
            val buf = ByteArray(8192)
            try {
                do {
                    if (stopped || !running.get()) break
                    val cmd = buildList {
                        add("ffmpeg")
                        add("-loglevel"); add("error")
                        add("-re")
                        if (loop) {
                            add("-stream_loop"); add("-1")
                        }
                        if (referer.isNotBlank()) {
                            add("-headers"); add("Referer: $referer\r\n")
                        }
                        if (seekSec > 0 && !loop) {
                            add("-ss"); add(seekSec.toString())
                        }
                        add("-i"); add(streamUrl)
                        add("-vn")
                        if (speed != 1.0f) {
                            add("-af"); add("atempo=${speed.coerceIn(0.5f, 2.0f)}")
                        }
                        add("-f"); add("s16le")
                        add("-ar"); add("44100")
                        add("-ac"); add("2")
                        add("-")
                    }
                    val proc = ProcessBuilder(cmd).start()
                    process = proc
                    val inp = proc.inputStream
                    while (!stopped) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        if (muted || volume <= 0.001f) {
                            // Keep stream timing accurate while outputting silence
                            java.util.Arrays.fill(buf, 0, n, 0.toByte())
                        }
                        sdl.write(buf, 0, n)
                    }
                    proc.destroyForcibly()
                    if (loop && !stopped) Thread.sleep(250L)
                } while (loop && !stopped)
            } catch (_: Throwable) {
            } finally {
                running.set(false)
                try { process?.destroyForcibly() } catch (_: Throwable) {}
                try { sdl.stop(); sdl.close() } catch (_: Throwable) {}
                if (line === sdl) line = null
            }
        }
    }

    fun stop() {
        stopped = true
        try { process?.destroyForcibly() } catch (_: Throwable) {}
        process = null
        try { line?.stop(); line?.close() } catch (_: Throwable) {}
        line = null
        worker?.interrupt()
        worker = null
    }
}

/**
 * Lightweight automatic background trailer player for Compose Desktop.
 * Decodes `https://nontonin.sera.ai.id/trailer/<ytKey>.mp4` via `ffmpeg` raw RGBA pipe
 * straight into a Skia `ImageBitmap` + optional synced PCM audio via `DesktopPcmAudioPlayer`.
 */
object DesktopTrailerDecoder {
    private const val WIDTH = 854
    private const val HEIGHT = 480
    private const val FRAME_BYTES = WIDTH * HEIGHT * 4
    private val IMAGE_INFO = ImageInfo(WIDTH, HEIGHT, ColorType.RGBA_8888, ColorAlphaType.PREMUL)

    @Volatile private var ffmpegAvailable: Boolean? = null

    fun isFfmpegAvailable(): Boolean {
        ffmpegAvailable?.let { return it }
        val ok = try {
            val p = ProcessBuilder("ffmpeg", "-version").redirectErrorStream(true).start()
            val finished = p.waitFor(2, TimeUnit.SECONDS)
            if (!finished) p.destroyForcibly()
            finished && p.exitValue() == 0
        } catch (_: Throwable) {
            false
        }
        ffmpegAvailable = ok
        return ok
    }

    /** Decodes a single sharp video frame (used for preview verification). */
    fun grabSingleFrame(streamUrl: String, seekSec: Int = 6): ImageBitmap? {
        if (!isFfmpegAvailable() || streamUrl.isBlank()) return null
        return try {
            val proc = ProcessBuilder(
                "ffmpeg", "-loglevel", "error",
                "-ss", seekSec.toString(),
                "-i", streamUrl,
                "-frames:v", "1",
                "-vf", "scale=$WIDTH:$HEIGHT:force_original_aspect_ratio=increase,crop=$WIDTH:$HEIGHT",
                "-f", "rawvideo",
                "-pix_fmt", "rgba",
                "-"
            ).start()
            val buf = readFully(proc.inputStream, FRAME_BYTES)
            proc.waitFor(8, TimeUnit.SECONDS)
            proc.destroyForcibly()
            if (buf == null) return null
            bytesToBitmap(buf)
        } catch (_: Throwable) {
            null
        }
    }

    fun bytesToBitmap(rgba: ByteArray): ImageBitmap {
        val skBmp = Bitmap()
        skBmp.allocPixels(IMAGE_INFO)
        skBmp.installPixels(IMAGE_INFO, rgba, WIDTH * 4)
        return skBmp.asComposeImageBitmap()
    }

    private fun readFully(stream: InputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val n = stream.read(out, offset, count - offset)
            if (n <= 0) return null
            offset += n
        }
        return out
    }

    fun startLoop(
        streamUrl: String,
        onFrame: (ImageBitmap) -> Unit,
        onState: (playing: Boolean) -> Unit
    ): TrailerSession {
        val session = TrailerSession()
        if (!isFfmpegAvailable() || streamUrl.isBlank()) {
            onState(false)
            return session
        }
        session.worker = thread(isDaemon = true, name = "desktop-hero-trailer") {
            val frameBuf = ByteArray(FRAME_BYTES)
            try {
                while (!session.stopped) {
                    val proc = ProcessBuilder(
                        "ffmpeg", "-loglevel", "error",
                        "-re",
                        "-stream_loop", "-1",
                        "-i", streamUrl,
                        "-an",
                        "-vf", "scale=$WIDTH:$HEIGHT:force_original_aspect_ratio=increase,crop=$WIDTH:$HEIGHT,fps=20",
                        "-f", "rawvideo",
                        "-pix_fmt", "rgba",
                        "-"
                    ).start()
                    session.process = proc
                    val input = proc.inputStream
                    var firstFrame = true
                    while (!session.stopped) {
                        var offset = 0
                        while (offset < FRAME_BYTES && !session.stopped) {
                            val n = input.read(frameBuf, offset, FRAME_BYTES - offset)
                            if (n <= 0) break
                            offset += n
                        }
                        if (offset < FRAME_BYTES || session.stopped) break
                        if (firstFrame) {
                            firstFrame = false
                            onState(true)
                        }
                        onFrame(bytesToBitmap(frameBuf.copyOf()))
                    }
                    proc.destroyForcibly()
                    if (!session.stopped) Thread.sleep(300L)
                }
            } catch (_: Throwable) {
            } finally {
                session.process?.destroyForcibly()
                onState(false)
            }
        }
        return session
    }

    class TrailerSession {
        @Volatile var stopped = false
        @Volatile var process: Process? = null
        @Volatile var worker: Thread? = null

        fun stop() {
            stopped = true
            try { process?.destroyForcibly() } catch (_: Throwable) {}
            worker?.interrupt()
        }
    }
}

@Composable
fun rememberBackgroundTrailerFrame(
    streamUrl: String,
    enabled: Boolean,
    muted: Boolean = false,
    preloadedFrame: ImageBitmap? = null,
    audioStreamUrl: String? = null
): Pair<ImageBitmap?, Boolean> {
    var frame by remember(streamUrl, preloadedFrame) { mutableStateOf(preloadedFrame) }
    var playing by remember(streamUrl, preloadedFrame) { mutableStateOf(preloadedFrame != null) }
    val audio = remember { DesktopPcmAudioPlayer() }
    val effectiveAudioUrl = audioStreamUrl?.takeIf { it.isNotBlank() } ?: streamUrl

    // Video decode lifecycle (kept separate so toggling mute never restarts the video!)
    DisposableEffect(streamUrl, enabled, preloadedFrame) {
        if (!enabled || streamUrl.isBlank() || preloadedFrame != null) {
            onDispose {}
        } else {
            val session = DesktopTrailerDecoder.startLoop(
                streamUrl = streamUrl,
                onFrame = { bmp -> frame = bmp },
                onState = { isPlaying -> playing = isPlaying }
            )
            onDispose {
                session.stop()
                playing = false
            }
        }
    }

    // Audio lifecycle (single owner — starts exactly once when unmuted, stops immediately on mute/dispose!)
    DisposableEffect(effectiveAudioUrl, enabled, muted, preloadedFrame) {
        audio.setMuted(muted)
        if (!muted && enabled && effectiveAudioUrl.isNotBlank() && preloadedFrame == null) {
            audio.setVolume(0.75f)
            audio.start(streamUrl = effectiveAudioUrl, loop = true)
        } else {
            audio.stop()
        }
        onDispose { audio.stop() }
    }

    return frame to playing
}
