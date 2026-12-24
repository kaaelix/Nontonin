package com.nontonin.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Button
import androidx.compose.material.ButtonDefaults
import androidx.compose.material.LinearProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.util.prefs.Preferences

object DesktopUpdater {
    const val CURRENT_VERSION = "2.1.0"
    private const val REPO = "kaaelix/Nontonin"
    private const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val PREF_DISMISSED_TAG = "dismissed_update_tag"

    private val MANDATORY_MARKER_RE = Regex(
        """(?i)(?:<!--\s*mandatory\s*-->|\[(?:wajib|force|mandatory)\])"""
    )
    private val MIN_VERSION_RE = Regex(
        """(?im)^\s*min[-_ ]?version\s*:\s*v?([0-9]+(?:\.[0-9]+){0,3})\s*$"""
    )

    private val prefs: Preferences = Preferences.userNodeForPackage(DesktopUpdater::class.java)

    data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val notes: String,
        val assetName: String,
        val downloadUrl: String,
        val releasePageUrl: String,
        val sizeBytes: Long,
        val isNewer: Boolean,
        val isMandatory: Boolean
    )

    fun isDismissed(tagName: String): Boolean =
        tagName.isNotBlank() && prefs.get(PREF_DISMISSED_TAG, "") == tagName

    fun dismiss(tagName: String) {
        prefs.put(PREF_DISMISSED_TAG, tagName)
    }

    private fun preferredExt(): String {
        val os = System.getProperty("os.name").lowercase()
        return when {
            os.contains("win") -> ".msi"
            os.contains("mac") -> ".dmg"
            else -> ".deb"
        }
    }

    suspend fun checkForUpdate(): ReleaseInfo? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = (URI(LATEST_RELEASE_URL).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "NontoninDesktop/$CURRENT_VERSION")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").trim()
            val title = json.optString("name", "").trim()
            val htmlUrl = json.optString("html_url", "https://github.com/$REPO/releases/latest").trim()
            val remoteVer = tag.removePrefix("v").removePrefix("V").trim()
            val rawNotes = json.optString("body", "").trim()

            var mandatory = MANDATORY_MARKER_RE.containsMatchIn(title) || MANDATORY_MARKER_RE.containsMatchIn(rawNotes)
            MIN_VERSION_RE.find(rawNotes)?.groupValues?.getOrNull(1)?.trim()?.let { mv ->
                if (compareVersions(mv, CURRENT_VERSION) > 0) mandatory = true
            }
            val cleanNotes = rawNotes
                .replace(MANDATORY_MARKER_RE, "")
                .replace(MIN_VERSION_RE, "")
                .lines()
                .map { it.trimEnd() }
                .dropWhile { it.isBlank() }
                .dropLastWhile { it.isBlank() }
                .joinToString("\n")
                .trim()

            val ext = preferredExt()
            var assetName = ""
            var dlUrl = ""
            var size = 0L
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val n = a.optString("name", "")
                    val u = a.optString("browser_download_url", "")
                    if (n.endsWith(ext, ignoreCase = true) && u.isNotBlank()) {
                        assetName = n
                        dlUrl = u
                        size = a.optLong("size", 0L)
                        break
                    }
                }
            }

            ReleaseInfo(
                version = remoteVer.ifBlank { tag },
                tagName = tag.ifBlank { "v$remoteVer" },
                notes = cleanNotes,
                assetName = assetName,
                downloadUrl = dlUrl,
                releasePageUrl = htmlUrl,
                sizeBytes = size,
                isNewer = compareVersions(remoteVer, CURRENT_VERSION) > 0,
                isMandatory = mandatory
            )
        } catch (_: Throwable) {
            null
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    suspend fun downloadAndOpen(
        info: ReleaseInfo,
        onProgress: (Float, String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (info.downloadUrl.isBlank()) {
            openUrl(info.releasePageUrl)
            return@withContext true
        }
        var conn: HttpURLConnection? = null
        try {
            val dir = File(System.getProperty("java.io.tmpdir"), "nontonin-updates").apply { mkdirs() }
            val safeName = info.assetName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "nontonin-update" + preferredExt() }
            val target = File(dir, safeName)

            var current = info.downloadUrl
            for (hop in 0..5) {
                conn = (URI(current).toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "NontoninDesktop/$CURRENT_VERSION")
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val loc = conn.getHeaderField("Location") ?: break
                    conn.disconnect()
                    current = URI(current).resolve(loc).toString()
                    continue
                }
                break
            }
            val active = conn ?: return@withContext false
            if (active.responseCode !in 200..299) {
                openUrl(info.releasePageUrl)
                return@withContext false
            }
            val total = active.contentLengthLong.let { if (it > 0L) it else info.sizeBytes }
            var downloaded = 0L
            var lastMs = 0L
            active.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastMs >= 100L || (total > 0L && downloaded >= total)) {
                            lastMs = now
                            val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                            val label = if (total > 0L) {
                                String.format("%.1f / %.1f MB", downloaded / (1024f * 1024f), total / (1024f * 1024f))
                            } else {
                                String.format("%.1f MB", downloaded / (1024f * 1024f))
                            }
                            onProgress(frac, label)
                        }
                    }
                    output.flush()
                }
            }
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(target)
            } else {
                openUrl(target.parentFile.toURI().toString())
            }
            true
        } catch (_: Throwable) {
            openUrl(info.releasePageUrl)
            false
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun openUrl(url: String) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            }
        } catch (_: Throwable) {}
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }
        val pb = b.split(Regex("[^0-9]+")).filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}

@Composable
fun DesktopUpdateModal(
    info: DesktopUpdater.ReleaseInfo,
    onDismiss: () -> Unit,
    onExit: () -> Unit,
    onStartDownload: (onProgress: (Float, String) -> Unit, onDone: (Boolean) -> Unit) -> Unit
) {
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0f) }
    var statusText by remember { mutableStateOf("") }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8000000))
            .clickable(enabled = !info.isMandatory && !downloading) { onDismiss() }
    ) {
        Column(
            modifier = Modifier
                .width(440.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0xFF141414))
                .border(1.dp, Color(0xFF2A2A2A), RoundedCornerShape(10.dp))
                .clickable(enabled = false) {}
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (info.isMandatory) "Update wajib v${info.version}" else "Update tersedia v${info.version}",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            val sizeMb = if (info.sizeBytes > 0L) String.format("%.1f MB", info.sizeBytes / (1024f * 1024f)) else ""
            Text(
                text = buildString {
                    append("Versi v${DesktopUpdater.CURRENT_VERSION} terpasang")
                    if (sizeMb.isNotBlank()) append(" · $sizeMb")
                },
                color = Color(0xFF8C8C8C),
                fontSize = 12.sp
            )

            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF262626)))

            Text(
                text = info.notes.ifBlank { "Pembaruan tersedia." },
                color = Color(0xFFE5E5E5),
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(vertical = 2.dp)
            )

            Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF262626)))

            if (downloading || statusText.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (statusText.isNotBlank()) {
                        Text(statusText, color = Color(0xFFB3B3B3), fontSize = 12.sp)
                    }
                    if (downloading) {
                        LinearProgressIndicator(
                            progress = progress,
                            color = Color.White,
                            backgroundColor = Color(0xFF2A2A2A),
                            modifier = Modifier.fillMaxWidth().height(4.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        if (info.isMandatory) onExit() else {
                            DesktopUpdater.dismiss(info.tagName)
                            onDismiss()
                        }
                    },
                    enabled = !downloading,
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = Color(0xFF222222),
                        contentColor = Color(0xFFE5E5E5)
                    ),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.padding(end = 10.dp)
                ) {
                    Text(if (info.isMandatory) "Keluar" else "Nanti", fontSize = 13.sp)
                }

                Button(
                    onClick = {
                        if (downloading) return@Button
                        downloading = true
                        statusText = "Mengunduh dari GitHub..."
                        onStartDownload(
                            { p, lbl ->
                                progress = p
                                statusText = lbl
                            },
                            { ok ->
                                downloading = false
                                statusText = if (ok) "Installer dibuka." else "Membuka halaman release di browser."
                            }
                        )
                    },
                    enabled = !downloading,
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(if (downloading) "Mengunduh..." else "Update", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
