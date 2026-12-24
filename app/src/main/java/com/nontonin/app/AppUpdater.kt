package com.nontonin.app

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

object AppUpdater {
    private const val REPO = "kaaelix/Nontonin"
    private const val LATEST_RELEASE_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val UPDATES_DIR = "updates"
    private const val MAX_REDIRECTS = 5
    private const val PREFS_NAME = "nontonin_update"
    private const val KEY_DISMISSED_TAG = "dismissed_tag"

    private val MANDATORY_MARKER_RE = Regex(
        """(?i)(?:<!--\s*mandatory\s*-->|\[(?:wajib|force|mandatory)\])"""
    )
    private val MIN_VERSION_RE = Regex(
        """(?im)^\s*min[-_ ]?version\s*:\s*v?([0-9]+(?:\.[0-9]+){0,3})\s*$"""
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile var pendingInstallFile: File? = null
    @Volatile private var activeDialog: Dialog? = null

    data class ReleaseInfo(
        val version: String,
        val tagName: String,
        val notes: String,
        val apkName: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val isNewer: Boolean,
        val isMandatory: Boolean = false,
        val minVersion: String = ""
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

    fun isDismissed(context: Context, tagName: String): Boolean {
        if (tagName.isBlank()) return false
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_DISMISSED_TAG, "") == tagName
    }

    fun dismiss(context: Context, tagName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_TAG, tagName)
            .apply()
    }

    internal fun parseReleasePolicy(title: String, rawBody: String, localVer: String): Triple<Boolean, String, String> {
        var mandatory = MANDATORY_MARKER_RE.containsMatchIn(title) || MANDATORY_MARKER_RE.containsMatchIn(rawBody)
        var minVer = ""
        val minMatch = MIN_VERSION_RE.find(rawBody)
        if (minMatch != null) {
            minVer = minMatch.groupValues[1].trim()
            if (compareVersions(minVer, localVer) > 0) {
                mandatory = true
            }
        }
        val cleanedNotes = rawBody
            .replace(MANDATORY_MARKER_RE, "")
            .replace(MIN_VERSION_RE, "")
            .lines()
            .map { it.trimEnd() }
            .dropWhile { it.isBlank() }
            .dropLastWhile { it.isBlank() }
            .joinToString("\n")
            .trim()
        return Triple(mandatory, minVer, cleanedNotes)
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
                    "User-Agent" to "Nontonin/$localVer"
                ))
                val code = conn.responseCode
                if (code == 404) {
                    throw IllegalStateException("Belum ada release publik di GitHub")
                }
                if (code !in 200..299) {
                    throw IllegalStateException("GitHub API mengembalikan HTTP $code")
                }
                val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val title = json.optString("name", "").trim()
                val remoteVer = tag.removePrefix("v").removePrefix("V").trim()
                val rawNotes = json.optString("body", "").trim()
                val (isMandatory, minVersion, cleanNotes) = parseReleasePolicy(title, rawNotes, localVer)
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
                    throw IllegalStateException("Release terbaru belum punya file APK")
                }

                val info = ReleaseInfo(
                    version = remoteVer.ifBlank { tag },
                    tagName = tag.ifBlank { "v$remoteVer" },
                    notes = cleanNotes,
                    apkName = apkName,
                    downloadUrl = dlUrl,
                    sizeBytes = apkSize,
                    isNewer = compareVersions(remoteVer, localVer) > 0,
                    isMandatory = isMandatory,
                    minVersion = minVersion
                )
                mainHandler.post { onResult(Result.success(info)) }
            } catch (e: Exception) {
                mainHandler.post { onResult(Result.failure(e)) }
            } finally {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }, "nontonin-update-check").start()
    }

    fun checkAndPrompt(activity: Activity, isTv: Boolean) {
        checkForUpdate(activity) { result ->
            if (activity.isFinishing || activity.isDestroyed) return@checkForUpdate
            val info = result.getOrNull() ?: return@checkForUpdate
            if (!info.isNewer) return@checkForUpdate
            if (!info.isMandatory && isDismissed(activity, info.tagName)) return@checkForUpdate
            showUpdateDialog(activity, info, isTv)
        }
    }

    fun resumePendingInstall(activity: Activity) {
        val file = pendingInstallFile ?: return
        if (!file.exists()) {
            pendingInstallFile = null
            return
        }
        if (activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallFile = null
            try {
                installApk(activity, file)
            } catch (e: Exception) {
                Toast.makeText(activity, "Gagal membuka installer: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun showUpdateDialog(activity: Activity, info: ReleaseInfo, isTv: Boolean) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (activeDialog?.isShowing == true) return

        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCancelable(!info.isMandatory)
            setCanceledOnTouchOutside(!info.isMandatory)
        }
        activeDialog = dialog
        dialog.setOnDismissListener {
            if (activeDialog === dialog) activeDialog = null
        }

        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(20))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141414"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#2A2A2A"))
            }
        }

        val titleText = if (info.isMandatory) "Update wajib v${info.version}" else "Update tersedia v${info.version}"
        card.addView(TextView(activity).apply {
            text = titleText
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTv) 19f else 17f)
            typeface = UiStyle.fontBody(activity, 700)
        })

        val sizeMb = if (info.sizeBytes > 0L) String.format("%.1f MB", info.sizeBytes / (1024f * 1024f)) else ""
        val metaLine = buildString {
            append("Versi v${currentVersion(activity)} terpasang")
            if (sizeMb.isNotBlank()) append(" · $sizeMb")
        }
        card.addView(TextView(activity).apply {
            text = metaLine
            setTextColor(Color.parseColor("#8C8C8C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(activity)
            setPadding(0, dp(4), 0, dp(16))
        })

        card.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#262626"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        val notesText = info.notes.ifBlank { "Pembaruan tersedia." }
        card.addView(TextView(activity).apply {
            text = notesText
            setTextColor(Color.parseColor("#E5E5E5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isTv) 15f else 14f)
            typeface = UiStyle.fontBody(activity)
            setLineSpacing(0f, 1.35f)
            setPadding(0, dp(14), 0, dp(14))
        })

        card.addView(View(activity).apply {
            setBackgroundColor(Color.parseColor("#262626"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        })

        val progressWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(14), 0, 0)
        }
        val progressLabel = TextView(activity).apply {
            text = "Menyiapkan unduhan..."
            setTextColor(Color.parseColor("#B3B3B3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = UiStyle.fontBody(activity)
            setPadding(0, 0, 0, dp(6))
        }
        val progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
            val trackBg = GradientDrawable().apply {
                setColor(Color.parseColor("#2A2A2A"))
                cornerRadius = dp(3).toFloat()
            }
            val fillBg = ClipDrawable(
                GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(3).toFloat()
                },
                Gravity.START,
                ClipDrawable.HORIZONTAL
            )
            progressDrawable = LayerDrawable(arrayOf(trackBg, fillBg)).apply {
                setId(0, android.R.id.background)
                setId(1, android.R.id.progress)
            }
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(4)
            )
        }
        progressWrap.addView(progressLabel)
        progressWrap.addView(progressBar)
        card.addView(progressWrap)

        val btnRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(18), 0, 0)
        }

        var dlHandle: DownloadHandle? = null

        fun makeBtn(label: String, primary: Boolean): Button {
            return Button(activity).apply {
                text = label
                isAllCaps = false
                isFocusable = true
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = UiStyle.fontBody(activity)
                setPadding(dp(18), dp(10), dp(18), dp(10))
                minHeight = dp(42)
                setTextColor(if (primary) Color.BLACK else Color.parseColor("#E5E5E5"))
                val normalBg = GradientDrawable().apply {
                    setColor(if (primary) Color.WHITE else Color.parseColor("#222222"))
                    cornerRadius = dp(6).toFloat()
                    if (!primary) setStroke(dp(1), Color.parseColor("#383838"))
                }
                val focusedBg = GradientDrawable().apply {
                    setColor(if (primary) Color.WHITE else Color.parseColor("#333333"))
                    cornerRadius = dp(6).toFloat()
                    setStroke(dp(2), Color.WHITE)
                }
                background = normalBg
                setOnFocusChangeListener { _, hasFocus ->
                    background = if (hasFocus) focusedBg else normalBg
                }
            }
        }

        val secondaryLabel = if (info.isMandatory) "Keluar" else "Nanti"
        val secondaryBtn = makeBtn(secondaryLabel, primary = false).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
        }
        val updateBtn = makeBtn("Update", primary = true).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        secondaryBtn.setOnClickListener {
            val h = dlHandle
            if (h != null) {
                h.cancel()
                dlHandle = null
                if (info.isMandatory) {
                    progressWrap.visibility = View.GONE
                    updateBtn.isEnabled = true
                    updateBtn.text = "Update"
                    secondaryBtn.text = "Keluar"
                } else {
                    dialog.dismiss()
                }
                return@setOnClickListener
            }
            if (info.isMandatory) {
                dialog.dismiss()
                activity.finishAffinity()
            } else {
                dismiss(activity, info.tagName)
                dialog.dismiss()
            }
        }

        updateBtn.setOnClickListener {
            if (dlHandle != null) return@setOnClickListener
            updateBtn.isEnabled = false
            updateBtn.text = "Mengunduh..."
            secondaryBtn.text = "Batal"
            progressWrap.visibility = View.VISIBLE
            progressBar.isIndeterminate = true
            progressLabel.text = "Menghubungkan ke GitHub..."

            dlHandle = downloadApk(
                activity,
                info,
                onProgress = { dl, total ->
                    if (activity.isFinishing || activity.isDestroyed) return@downloadApk
                    if (total > 0L) {
                        progressBar.isIndeterminate = false
                        val pct = ((dl * 100L) / total).toInt().coerceIn(0, 100)
                        progressBar.progress = pct
                        progressLabel.text = String.format(
                            "%.1f / %.1f MB (%d%%)",
                            dl / (1024f * 1024f),
                            total / (1024f * 1024f),
                            pct
                        )
                    } else {
                        progressLabel.text = String.format("%.1f MB diunduh", dl / (1024f * 1024f))
                    }
                },
                onComplete = { res ->
                    dlHandle = null
                    if (activity.isFinishing || activity.isDestroyed) return@downloadApk
                    res.onSuccess { file ->
                        progressLabel.text = "Membuka installer..."
                        updateBtn.isEnabled = true
                        updateBtn.text = "Pasang ulang"
                        secondaryBtn.text = if (info.isMandatory) "Keluar" else "Tutup"
                        try {
                            val started = installApk(activity, file)
                            if (!started) {
                                pendingInstallFile = file
                                progressLabel.text = "Aktifkan izin sumber tidak dikenal untuk Nontonin, lalu kembali."
                                Toast.makeText(
                                    activity,
                                    "Aktifkan izin sumber tidak dikenal untuk lanjut pasang",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else if (!info.isMandatory) {
                                dialog.dismiss()
                            }
                        } catch (e: Exception) {
                            progressLabel.text = "Gagal memasang: ${e.message}"
                        }
                    }.onFailure { err ->
                        updateBtn.isEnabled = true
                        updateBtn.text = "Coba lagi"
                        secondaryBtn.text = if (info.isMandatory) "Keluar" else "Nanti"
                        progressLabel.text = if (err is InterruptedException) "Unduhan dibatalkan." else (err.message ?: "Gagal mengunduh")
                    }
                }
            )
        }

        btnRow.addView(secondaryBtn)
        btnRow.addView(updateBtn)
        card.addView(btnRow)

        val widthPx = if (isTv) dp(480) else (activity.resources.displayMetrics.widthPixels - dp(48)).coerceAtMost(dp(400))
        dialog.setContentView(card)
        dialog.window?.apply {
            setGravity(Gravity.CENTER)
            setLayout(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        updateBtn.post { updateBtn.requestFocus() }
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
                    "User-Agent" to "Nontonin/$localVer"
                ))
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Download gagal (HTTP $code)")
                }
                val total = conn.contentLengthLong.let { if (it > 0L) it else release.sizeBytes }
                var downloaded = 0L
                var lastReportMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(target).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            if (handle.cancelled.get()) {
                                throw InterruptedException("Download dibatalkan")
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
        }, "nontonin-update-dl").start()

        return handle
    }

    fun installApk(activity: Activity, apkFile: File): Boolean {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            try {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
                activity.startActivity(permIntent)
            } catch (_: Throwable) {
                try {
                    activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                } catch (_: Throwable) {}
            }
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
