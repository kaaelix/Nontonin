package com.nontonin.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.http.SslError
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Kizzy-style fast Discord login screen:
 * Opens official `https://discord.com/login` with desktop UA so Android TV shows Discord's QR Code.
 * Scan with Discord mobile app -> token is read locally, verified via `/users/@me`,
 * stored encrypted with Android Keystore, and WebView cookies are wiped for adding more accounts.
 */
class DiscordLoginActivity : Activity() {
    companion object {
        const val RESULT_CONNECTED = 4201
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
        private const val LOGIN_URL = "https://discord.com/login"
        private const val TOKEN_EXTRACT_JS = """
            (function() {
              try {
                var t = null;
                try { t = window.localStorage && window.localStorage.getItem('token'); } catch(e) {}
                if (!t && document.body && document.createElement) {
                  var f = null;
                  try {
                    f = document.createElement('iframe');
                    f.style.display = 'none';
                    document.body.appendChild(f);
                    t = f.contentWindow && f.contentWindow.localStorage && f.contentWindow.localStorage.getItem('token');
                  } catch(e) {} finally {
                    try { if (f && f.parentNode) f.parentNode.removeChild(f); } catch(e) {}
                  }
                }
                return t || '';
              } catch(e) { return ''; }
            })();
        """
    }

    private val handler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private lateinit var rootLayout: LinearLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var loadingBar: ProgressBar
    private lateinit var loadingOverlay: LinearLayout
    private lateinit var loadingTextTv: TextView
    private lateinit var statusTv: TextView
    private var verifying = false
    private var finishedOk = false
    private var pageLoadedOnce = false
    private var mainFrameError = false
    @Volatile private var webViewAlive = false

    private val loadTimeoutRun = Runnable {
        if (!webViewAlive || isFinishing || isDestroyed || finishedOk || pageLoadedOnce) return@Runnable
        Log.w("DiscordLogin", "Timed out waiting for Discord login page to finish loading")
        statusTv.text = "Loading timeout — check internet/DNS or retry"
        loadingOverlay.visibility = View.GONE
        showWebViewFallback("Discord login timed out while loading. Check your internet/VPN/DNS connection and tap Retry.")
    }

    private val tokenPollRun = object : Runnable {
        override fun run() {
            val wv = webView ?: return
            if (!webViewAlive || isFinishing || isDestroyed || verifying || finishedOk) return
            try {
                wv.evaluateJavascript(TOKEN_EXTRACT_JS) { raw ->
                    if (!webViewAlive || isFinishing || isDestroyed || verifying || finishedOk) return@evaluateJavascript
                    val token = DiscordAccountStore.sanitizeToken(decodeJsString(raw))
                    if (token.length >= 24) {
                        verifying = true
                        statusTv.text = "Verifying Discord account…"
                        verifyAndSave(token)
                    } else {
                        handler.postDelayed(this, 1200L)
                    }
                }
            } catch (_: Throwable) {
                handler.postDelayed(this, 2000L)
            }
        }
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0B0D"))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setBackgroundColor(Color.parseColor("#141418"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        UiStyle.applySafeInsets(this, header, dp(18), dp(10), dp(18), dp(10))
        val txtCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        txtCol.addView(TextView(this).apply {
            text = "Login with Discord (QR Code)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 700)
        })
        statusTv = TextView(this).apply {
            text = "Open Discord on phone → Settings → Scan QR Code"
            setTextColor(Color.parseColor("#B4B4BE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 500)
        }
        txtCol.addView(statusTv)
        header.addView(txtCol)

        val cancelBtn = TextView(this).apply {
            text = "Cancel"
            setTextColor(Color.WHITE)
            textSize = 12.5f
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 700)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { finish() }
        }
        NetflixMotion.attachTvFocus(
            cancelBtn,
            UiStyle.roundedBox(this, "#282830", "#44FFFFFF", 6, 1),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 6, 2),
            scale = 1.06f
        )
        header.addView(cancelBtn)
        rootLayout.addView(header)

        loadingBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 5
            isIndeterminate = false
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#5865F2"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3)
            )
        }
        rootLayout.addView(loadingBar)

        contentFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0B0D"))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        loadingOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0B0D"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        loadingOverlay.addView(ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#5865F2"))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { bottomMargin = dp(12) }
        })
        loadingTextTv = TextView(this).apply {
            text = "Loading Discord login…"
            setTextColor(Color.parseColor("#D4D4D8"))
            textSize = 13.5f
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 600)
        }
        loadingOverlay.addView(loadingTextTv)
        contentFrame.addView(loadingOverlay)
        rootLayout.addView(contentFrame)
        setContentView(rootLayout)

        initWebView()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView() {
        handler.removeCallbacks(loadTimeoutRun)
        pageLoadedOnce = false
        mainFrameError = false
        contentFrame.findViewWithTag<LinearLayout>("wv_fallback")?.let { contentFrame.removeView(it) }
        loadingBar.visibility = View.VISIBLE
        loadingBar.progress = 5
        loadingOverlay.visibility = View.VISIBLE
        loadingOverlay.bringToFront()
        loadingTextTv.text = "Loading Discord login…"
        statusTv.text = "Connecting to discord.com…"
        destroyWebViewSafely()
        val wv = try {
            WebView(this).apply {
                setBackgroundColor(Color.parseColor("#1E1F22"))
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        } catch (t: Throwable) {
            Log.e("DiscordLogin", "WebView init failed", t)
            loadingOverlay.visibility = View.GONE
            loadingBar.visibility = View.GONE
            showWebViewFallback("WebView unavailable on this device. Use \"Add Token Manually\" in Settings.")
            return
        }

        try {
            val s = wv.settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            @Suppress("DEPRECATION")
            s.databaseEnabled = true
            s.useWideViewPort = true
            s.loadWithOverviewMode = true
            s.cacheMode = WebSettings.LOAD_DEFAULT
            s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            s.mediaPlaybackRequiresUserGesture = true
            // Match actual installed Chromium major version so Discord serves compatible bundles
            val defaultUa = s.userAgentString.orEmpty()
            val chromeVer = Regex("""Chrome/([\d.]+)""").find(defaultUa)?.groupValues?.get(1) ?: "128.0.0.0"
            s.userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVer Safari/537.36"
            Log.i("DiscordLogin", "Init WebView UA=${s.userAgentString}")

            try {
                val cm = CookieManager.getInstance()
                cm.setAcceptCookie(true)
                cm.setAcceptThirdPartyCookies(wv, true)
            } catch (_: Throwable) {}

            wv.webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (!webViewAlive || isFinishing || isDestroyed) return
                    loadingBar.progress = newProgress.coerceIn(0, 100)
                    if (!pageLoadedOnce) {
                        loadingTextTv.text = "Loading Discord login… $newProgress%"
                    }
                    if (newProgress >= 90 && !mainFrameError) {
                        loadingOverlay.visibility = View.GONE
                    }
                    if (newProgress >= 100) {
                        loadingBar.visibility = View.GONE
                    }
                }

                override fun onConsoleMessage(cm: ConsoleMessage): Boolean {
                    Log.w("DiscordLogin", "JS [${cm.messageLevel()}] ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})")
                    return true
                }
            }
            wv.webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    Log.i("DiscordLogin", "onPageStarted: $url")
                    if (!webViewAlive || isFinishing || isDestroyed) return
                    loadingBar.visibility = View.VISIBLE
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    Log.i("DiscordLogin", "onPageFinished: $url mainErr=$mainFrameError")
                    if (!webViewAlive || isFinishing || isDestroyed) return
                    handler.removeCallbacks(loadTimeoutRun)
                    pageLoadedOnce = true
                    loadingBar.visibility = View.GONE
                    if (!mainFrameError) {
                        loadingOverlay.visibility = View.GONE
                        statusTv.text = "Open Discord on phone → Settings → Scan QR Code"
                    }
                    handler.removeCallbacks(tokenPollRun)
                    handler.postDelayed(tokenPollRun, 1200L)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    val isMain = request?.isForMainFrame == true
                    Log.e("DiscordLogin", "onReceivedError main=$isMain url=${request?.url} code=${error?.errorCode} desc=${error?.description}")
                    if (isMain && webViewAlive && !isFinishing && !isDestroyed) {
                        mainFrameError = true
                        handler.removeCallbacks(loadTimeoutRun)
                        loadingOverlay.visibility = View.GONE
                        loadingBar.visibility = View.GONE
                        val msg = error?.description?.toString().orEmpty().ifBlank { "Network error" }
                        statusTv.text = "Failed to load Discord login ($msg)"
                        showWebViewFallback("Could not load Discord login ($msg). Check internet/VPN/DNS and tap Retry.")
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    val isMain = request?.isForMainFrame == true
                    val code = errorResponse?.statusCode ?: 0
                    Log.w("DiscordLogin", "onReceivedHttpError main=$isMain url=${request?.url} code=$code")
                    if (isMain && code >= 400 && webViewAlive && !isFinishing && !isDestroyed) {
                        mainFrameError = true
                        handler.removeCallbacks(loadTimeoutRun)
                        loadingOverlay.visibility = View.GONE
                        loadingBar.visibility = View.GONE
                        showWebViewFallback("Discord returned HTTP $code. Tap Retry or use \"Add Token Manually\" in Settings.")
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handlerSsl: SslErrorHandler?,
                    error: SslError?
                ) {
                    Log.e("DiscordLogin", "onReceivedSslError url=${error?.url} primary=${error?.primaryError}")
                    handlerSsl?.cancel()
                    if (webViewAlive && !isFinishing && !isDestroyed) {
                        mainFrameError = true
                        handler.removeCallbacks(loadTimeoutRun)
                        loadingOverlay.visibility = View.GONE
                        loadingBar.visibility = View.GONE
                        showWebViewFallback("SSL error loading Discord login. Check TV date/time or network/VPN and tap Retry.")
                    }
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    Log.e("DiscordLogin", "onRenderProcessGone crashed=${detail?.didCrash()}")
                    // Prevent renderer OOM/crash on TV/low-RAM phones from killing the whole app!
                    handler.removeCallbacks(tokenPollRun)
                    handler.removeCallbacks(loadTimeoutRun)
                    loadingOverlay.visibility = View.GONE
                    loadingBar.visibility = View.GONE
                    destroyWebViewSafely()
                    if (!isFinishing && !isDestroyed) {
                        showWebViewFallback("Discord login ran out of memory in WebView. Tap Retry or use \"Add Token Manually\" in Settings.")
                    }
                    return true
                }
            }

            webView = wv
            webViewAlive = true
            contentFrame.addView(wv, 0)
            loadingOverlay.bringToFront()

            handler.postDelayed(loadTimeoutRun, 20_000L)

            // Wipe session first so adding a 2nd/3rd Discord account always displays a fresh QR Code!
            wipeWebSession {
                if (webViewAlive && !isFinishing && !isDestroyed) {
                    try {
                        Log.i("DiscordLogin", "loadUrl: $LOGIN_URL")
                        webView?.loadUrl(LOGIN_URL)
                    } catch (t: Throwable) {
                        Log.e("DiscordLogin", "loadUrl threw", t)
                        loadingOverlay.visibility = View.GONE
                        showWebViewFallback("Could not open Discord login page.")
                    }
                }
            }
        } catch (t: Throwable) {
            Log.e("DiscordLogin", "WebView setup threw", t)
            destroyWebViewSafely()
            loadingOverlay.visibility = View.GONE
            loadingBar.visibility = View.GONE
            showWebViewFallback("WebView failed to initialize. Use \"Add Token Manually\" in Settings.")
        }
    }

    private fun showWebViewFallback(message: String) {
        statusTv.text = "Login page error"
        loadingOverlay.visibility = View.GONE
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0B0D"))
            setPadding(dp(28), dp(28), dp(28), dp(28))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            tag = "wv_fallback"
        }
        // Remove previous fallback if present
        contentFrame.findViewWithTag<LinearLayout>("wv_fallback")?.let { contentFrame.removeView(it) }
        wrap.addView(TextView(this).apply {
            text = message
            setTextColor(Color.parseColor("#D4D4D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val retryBtn = TextView(this).apply {
            text = "Retry"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 700)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(10) }
            setOnClickListener {
                contentFrame.findViewWithTag<LinearLayout>("wv_fallback")?.let { contentFrame.removeView(it) }
                initWebView()
            }
        }
        val closeBtn = TextView(this).apply {
            text = "Back to Settings"
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = UiStyle.fontBody(this@DiscordLoginActivity, 700)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            setOnClickListener { finish() }
        }
        NetflixMotion.attachTvFocus(
            retryBtn,
            UiStyle.roundedBox(this, "#E50914", "#00000000", 6, 0),
            UiStyle.roundedBox(this, "#E50914", "#FFFFFF", 6, 2),
            scale = 1.06f
        )
        NetflixMotion.attachTvFocus(
            closeBtn,
            UiStyle.roundedBox(this, "#282830", "#44FFFFFF", 6, 1),
            UiStyle.roundedBox(this, "#3A3A44", "#FFFFFF", 6, 2),
            scale = 1.06f
        )
        row.addView(retryBtn)
        row.addView(closeBtn)
        wrap.addView(row)
        contentFrame.addView(wrap)
        retryBtn.post { retryBtn.requestFocus() }
    }

    private fun wipeWebSession(onDone: (() -> Unit)? = null) {
        val fired = AtomicBoolean(false)
        val proceed = {
            if (fired.compareAndSet(false, true)) {
                handler.post { onDone?.invoke() }
            }
        }
        handler.postDelayed({ proceed() }, 700L)
        try {
            // Avoid WebStorage.deleteAllData() during early Chromium NetworkService boot (32-bit ARM Android 11 SIGTRAP)
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
                handler.postDelayed({ proceed() }, 100L)
            }
        } catch (_: Throwable) {
            proceed()
        }
    }

    private fun verifyAndSave(token: String) {
        Lk21Client.executor.execute {
            val profile = fetchDiscordProfile(token)
            handler.post {
                if (isFinishing || isDestroyed) return@post
                if (profile == null) {
                    verifying = false
                    statusTv.text = "Token invalid or expired — please try scanning again"
                    if (webViewAlive) handler.postDelayed(tokenPollRun, 1500L)
                    return@post
                }
                val (username, displayName) = profile
                DiscordAccountStore.addOrUpdate(this, username, displayName, token)
                DiscordAccountStore.setEnabled(this, true)
                finishedOk = true
                // Clear cookies safely without racing WebView teardown
                try { CookieManager.getInstance().removeAllCookies(null) } catch (_: Throwable) {}
                Toast.makeText(this, "Connected as @$username", Toast.LENGTH_SHORT).show()
                setResult(RESULT_CONNECTED)
                finish()
            }
        }
    }

    private fun destroyWebViewSafely() {
        webViewAlive = false
        val wv = webView ?: return
        webView = null
        try { wv.stopLoading() } catch (_: Throwable) {}
        try { wv.loadUrl("about:blank") } catch (_: Throwable) {}
        try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Throwable) {}
        try { wv.removeAllViews() } catch (_: Throwable) {}
        try { wv.destroy() } catch (_: Throwable) {}
    }

    private fun decodeJsString(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return try {
            JSONObject("{\"v\":$raw}").optString("v", "")
        } catch (_: Throwable) {
            raw.trim('"')
        }
    }

    override fun onPause() {
        try { webView?.onPause() } catch (_: Throwable) {}
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        try { webView?.onResume() } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        destroyWebViewSafely()
        super.onDestroy()
    }
}

internal fun fetchDiscordProfile(rawToken: String): Pair<String, String>? {
    val token = DiscordAccountStore.sanitizeToken(rawToken)
    if (token.length < 20) return null
    var conn: HttpURLConnection? = null
    return try {
        conn = (URL("https://discord.com/api/v9/users/@me").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8_000
            readTimeout = 8_000
            setRequestProperty("Authorization", token)
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/128.0.0.0 Safari/537.36")
        }
        if (conn.responseCode !in 200..299) return null
        val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
        val o = JSONObject(body)
        val username = o.optString("username", "").trim()
        if (username.isEmpty()) return null
        val display = o.optString("global_name", "").trim().ifBlank { username }
        username to display
    } catch (_: Throwable) {
        null
    } finally {
        conn?.disconnect()
    }
}
