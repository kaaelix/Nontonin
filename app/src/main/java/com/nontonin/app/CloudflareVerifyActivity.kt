package com.nontonin.app

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast

/**
 * Visible WebView screen allowing the USER to manually complete Cloudflare
 * verification in their own browser session. Once the target page finishes
 * loading normally, its standard session cookies and User-Agent are shared
 * with Lk21Client so subsequent catalog requests work cleanly.
 */
class CloudflareVerifyActivity : Activity() {
    companion object {
        const val EXTRA_URL = "verify_url"
        const val RESULT_VERIFIED = 1001
    }

    private lateinit var webView: WebView
    private lateinit var statusView: TextView
    private lateinit var progressBar: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private var targetUrl = "https://lk21.de/"
    private var verified = false
    private var checkRunnable: Runnable? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        targetUrl = intent.getStringExtra(EXTRA_URL)?.takeIf { it.isNotBlank() }
            ?: AppSettings.lk21BaseUrl(this)
        UiStyle.applySystemBarStyle(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#141414"))
        }

        // Top Header Bar
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0B0B0D"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        UiStyle.applySafeInsets(this, bar, dp(12), dp(10), dp(12), dp(10))
        val closeBtn = TextView(this).apply {
            text = "Tutup"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isFocusable = true
            isClickable = true
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = UiStyle.roundedBox(this@CloudflareVerifyActivity, "#242428", "#444444", 6, 1)
            setOnClickListener { finish() }
        }
        statusView = TextView(this).apply {
            text = "Selesaikan verifikasi Cloudflare jika muncul…"
            setTextColor(Color.parseColor("#E5E5E5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(dp(12), 0, dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val doneBtn = TextView(this).apply {
            text = "Selesai"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isFocusable = true
            isClickable = true
            setPadding(dp(14), dp(6), dp(14), dp(6))
            background = UiStyle.roundedBox(this@CloudflareVerifyActivity, "#E50914", "#E50914", 6, 0)
            setOnClickListener { saveSessionAndFinish(force = true) }
        }
        bar.addView(closeBtn)
        bar.addView(statusView)
        bar.addView(doneBtn)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        }

        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        webView = buildWebView()
        frame.addView(
            webView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        root.addView(bar)
        root.addView(progressBar)
        root.addView(frame)
        setContentView(root)

        webView.loadUrl(targetUrl)
    }

    private fun dp(v: Int): Int = UiStyle.dp(this, v)

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(): WebView {
        return WebView(this).apply {
            setBackgroundColor(Color.parseColor("#141414"))
            isFocusable = true
            isFocusableInTouchMode = true
            AndroidWebCookies.active = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progressBar.progress = newProgress
                    progressBar.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    statusView.text = "Memuat ${url?.take(42) ?: ""}…"
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    scheduleVerificationCheck(url ?: targetUrl)
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    checkRunnable?.let { handler.removeCallbacks(it) }
                    destroyWebViewSafely()
                    if (!isFinishing && !isDestroyed) {
                        Toast.makeText(this@CloudflareVerifyActivity, "WebView kehabisan memori. Coba lagi.", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                    return true
                }
            }
        }
    }

    private fun destroyWebViewSafely() {
        val wv = if (::webView.isInitialized) webView else return
        try { wv.stopLoading() } catch (_: Throwable) {}
        try { wv.loadUrl("about:blank") } catch (_: Throwable) {}
        try { (wv.parent as? ViewGroup)?.removeView(wv) } catch (_: Throwable) {}
        try { wv.removeAllViews() } catch (_: Throwable) {}
        try { wv.destroy() } catch (_: Throwable) {}
    }

    private fun scheduleVerificationCheck(currentUrl: String) {
        checkRunnable?.let { handler.removeCallbacks(it) }
        val r = Runnable {
            if (isFinishing || isDestroyed || verified) return@Runnable
            webView.evaluateJavascript(AdBlockFilter.CHECK_CAPTCHA_OR_ERROR_JS) { raw ->
                val clean = raw?.trim()?.let {
                    if (it.startsWith("\"") && it.endsWith("\"")) {
                        it.substring(1, it.length - 1).replace("\\\"", "\"").replace("\\\\", "\\")
                    } else it
                }.orEmpty()
                val obj = try { org.json.JSONObject(clean) } catch (_: Throwable) { null }
                val st = obj?.optString("state") ?: "OK"
                val cap = obj?.optString("captcha").orEmpty()
                if (st == "CAPTCHA") {
                    val label = when (cap) {
                        "turnstile" -> "Cloudflare Turnstile"
                        "recaptcha" -> "Google reCAPTCHA"
                        "hcaptcha" -> "hCaptcha"
                        else -> "Cloudflare"
                    }
                    val hint = if (UiStyle.isTv(this@CloudflareVerifyActivity)) " (pakai D-pad & OK)" else ""
                    statusView.text = "Selesaikan verifikasi $label di bawah$hint."
                    scheduleVerificationCheck(currentUrl)
                    return@evaluateJavascript
                }
                webView.evaluateJavascript("document.title + '|||' + (document.body ? document.body.innerHTML.length : 0)") { raw2 ->
                    val text = raw2?.trim('"') ?: ""
                    val parts = text.split("|||")
                    val title = parts.getOrNull(0)?.lowercase() ?: ""
                    val len = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val isChallenge = title.contains("just a moment") ||
                        title.contains("attention required") ||
                        title.contains("checking your browser")
                    val cookie = try { CookieManager.getInstance().getCookie(currentUrl) ?: "" } catch (_: Throwable) { "" }

                    if (!isChallenge && len > 2500) {
                        statusView.text = "Terverifikasi! Menyimpan sesi…"
                        saveSessionAndFinish(force = false, finalUrl = currentUrl, cookie = cookie)
                    } else {
                        if (isChallenge) statusView.text = "Silakan centang verifikasi Cloudflare di bawah."
                        scheduleVerificationCheck(currentUrl)
                    }
                }
            }
        }
        checkRunnable = r
        handler.postDelayed(r, 900L)
    }

    private fun saveSessionAndFinish(force: Boolean, finalUrl: String = webView.url ?: targetUrl, cookie: String? = null) {
        if (verified) return
        val cm = CookieManager.getInstance()
        try { cm.flush() } catch (_: Throwable) {}
        val savedCookie = cookie ?: try { cm.getCookie(finalUrl).orEmpty() } catch (_: Throwable) { "" }
        val ua = webView.settings.userAgentString
        Lk21Client.updateVerifiedSession(finalUrl, savedCookie, ua)
        if (!force || savedCookie.isNotBlank()) {
            verified = true
            setResult(RESULT_VERIFIED)
            Toast.makeText(this, "Sesi diperbarui, memuat ulang katalog…", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            finish()
        }
    }

    override fun onDestroy() {
        checkRunnable?.let { handler.removeCallbacks(it) }
        destroyWebViewSafely()
        super.onDestroy()
    }
}
