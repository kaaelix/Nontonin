package com.nontonin.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

object AppUpdater {
    private const val REPO = "smlghtr/mirunema-android"
    private const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val UPDATES_DIR = "updates"
    private const val MAX_REDIRECTS = 5

    private val mainHandler = Handler(Looper.getMainLooper())

    data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val notes: String,
        val apkName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val isNewer: Boolean
    )

    class DownloadHandle {
        internal val cancelled = AtomicBoolean(false)
        fun cancel() {
            cancelled.set(true)
        }
    }

    fun currentVersion(context: Context): String {
        return try {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0"
        } catch (_: Exception) {
            "0.0.0"
        }
    }

    fun checkForUpdate(
        context: Context,
        onResult: (Result<ReleaseInfo>) -> Unit
    ) {
        DohNetwork.init(context)
        val localVer = currentVersion(context)
        Thread({
            var conn: HttpURLConnection? = null
            try {
                conn = openWithRedirects(LATEST_RELEASE_URL, mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "Mirunema/$localVer"
                ))
                val code = conn.responseCode
                if (code == 404) {
                    throw IllegalStateException("No public release found (repo may be private or have no releases)")
                }
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub API returned HTTP $code")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val remoteVer = tag.removePrefix("v").removePrefix("V").trim()
                val notes = json.optString("body", "").trim()
                val assets = json.optJSONArray("assets")

                var bestName = ""
                var bestUrl = ""
                var bestSize = 0L
                var fallbackName = ""
                var fallbackUrl = ""
                var fallbackSize = 0L

                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        val url = a.optString("browser_download_url", "")
                        val size = a.optLong("size", 0L)
                        if (!name.endsWith(".apk", ignoreCase = true) || url.isBlank()) continue
                        if (fallbackUrl.isBlank()) {
                            fallbackName = name
                            fallbackUrl = url
                            fallbackSize = size
                        }
                        val lower = name.lowercase()
                        if (lower.contains("release") && !lower.contains("unsigned")) {
                            bestName = name
                            bestUrl = url
                            bestSize = size
                            break
                        }
                    }
                }

                val apkName = bestName.ifBlank { fallbackName }
                val dlUrl = bestUrl.ifBlank { fallbackUrl }
                val apkSize = if (bestUrl.isNotBlank()) bestSize else fallbackSize
                if (dlUrl.isBlank()) {
                    throw IllegalStateException("Latest release has no APK asset")
                }

                val info = ReleaseInfo(
                    version = remoteVer.ifBlank { tag },
                    tagName = tag.ifBlank { "v$remoteVer" },
                    notes = notes,
                    apkName = apkName,
                    downloadUrl = dlUrl,
                    sizeBytes = apkSize,
                    isNewer = compareVersions(remoteVer, localVer) > 0
                )
                mainHandler.post { onResult(Result.success(info)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }, "mirunema-update-check").start()
    }

    fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
        onComplete: (Result<File>) -> Unit
    ): DownloadHandle {
        DohNetwork.init(context)
        val appCtx = context.applicationContext
        val localVer = currentVersion(appCtx)
        val handle = DownloadHandle()

        Thread({
            var conn: HttpURLConnection? = null
            var outFile: File? = null
            try {
                val dir = File(appCtx.cacheDir, UPDATES_DIR)
                if (!dir.exists()) dir.mkdirs()
                dir.listFiles()?.forEach { old ->
                    if (old.isFile) old.delete()
                }
                val safeName = release.apkName
                    .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .let { if (it.endsWith(".apk", ignoreCase = true)) it else "$it.apk" }
                val target = File(dir, safeName)
                outFile = target

                conn = openWithRedirects(release.downloadUrl, mapOf(
                    "Accept" to "application/octet-stream",
                    "User-Agent" to "Mirunema/$localVer"
                ))
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Download failed (HTTP $code)")
                }
                val total = conn.contentLengthLong.let { if (it > 0L) it else release.sizeBytes }
                var downloaded = 0L
                var lastReportMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(target).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            if (handle.cancelled.get()) {
                                throw InterruptedException("Download cancelled")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 100L || (total > 0L && downloaded >= total)) {
                                lastReportMs = now
                                val snap = downloaded
                                mainHandler.post { onProgress(snap, total) }
                            }
                        }
                        output.flush()
                    }
                }
                mainHandler.post { onComplete(Result.success(target)) }
            } catch (e: Exception) {
                try { outFile?.delete() } catch (_: Exception) {}
                mainHandler.post { onComplete(Result.failure(e)) }
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }, "mirunema-update-dl").start()

        return handle
    }

    fun installApk(activity: Activity, apkFile: File): Boolean {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${activity.packageName}")
            )
            activity.startActivity(permIntent)
            return false
        }
        val uri = ApkFileProvider.uriForFile(apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
        return true
    }

    private fun openWithRedirects(
        startUrl: String,
        headers: Map<String, String>
    ): HttpURLConnection {
        var current = startUrl
        for (hop in 0..MAX_REDIRECTS) {
            val conn = DohNetwork.openConnection(current).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                requestMethod = "GET"
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) {
                    throw IllegalStateException("Redirect missing Location header")
                }
                current = java.net.URL(java.net.URL(current), loc).toString()
                continue
            }
            return conn
        }
        throw IllegalStateException("Too many redirects")
    }

    internal fun compareVersions(a: String, b: String): Int {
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
