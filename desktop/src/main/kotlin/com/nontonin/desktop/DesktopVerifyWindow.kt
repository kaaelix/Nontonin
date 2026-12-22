package com.nontonin.desktop

import java.awt.Desktop
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Persists user-verified browser session cookies + User-Agent per host in `~/.nontonin/desktop_cookies.json`.
 * Never performs automated challenge bypassing — only stores sessions completed visibly by the user.
 */
object DesktopVerifyStore {
    private val dir = File(System.getProperty("user.home"), ".nontonin")
    private val file = File(dir, "desktop_cookies.json")
    private val hostCookies = ConcurrentHashMap<String, String>()
    @Volatile private var userAgent: String = ""

    init {
        load()
    }

    fun getCookieForUrl(url: String): String {
        val host = hostOf(url)
        if (host.isBlank()) return ""
        hostCookies[host]?.let { if (it.isNotBlank()) return it }
        // Match parent domain (e.g. tv14.lk21official.cc -> lk21official.cc)
        val parts = host.split('.')
        if (parts.size >= 3) {
            val parent = parts.takeLast(2).joinToString(".")
            hostCookies[parent]?.let { if (it.isNotBlank()) return it }
        }
        return ""
    }

    fun getUserAgent(): String = userAgent

    fun allCookies(): Map<String, String> = HashMap(hostCookies)

    fun saveSession(url: String, cookieHeader: String, ua: String = "") {
        val host = hostOf(url)
        val cleanCookie = cookieHeader.trim()
        if (host.isNotBlank() && cleanCookie.isNotBlank()) {
            hostCookies[host] = cleanCookie
        }
        if (ua.isNotBlank()) {
            userAgent = ua.trim()
        }
        save()
    }

    fun clearHost(url: String) {
        val host = hostOf(url)
        if (host.isNotBlank()) hostCookies.remove(host)
        save()
    }

    fun clear() {
        hostCookies.clear()
        userAgent = ""
        try { file.delete() } catch (_: Throwable) {}
    }

    private fun hostOf(url: String): String = try {
        URI(url).host.orEmpty().lowercase()
    } catch (_: Throwable) {
        ""
    }

    private fun load() {
        try {
            if (!file.exists()) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            userAgent = root.optString("userAgent", "")
            val cObj = root.optJSONObject("cookies") ?: return
            val keys = cObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = cObj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) hostCookies[k.lowercase()] = v
            }
        } catch (_: Throwable) {}
    }

    private fun save() {
        try {
            if (!dir.exists()) dir.mkdirs()
            val cObj = JSONObject()
            for ((k, v) in hostCookies) cObj.put(k, v)
            val root = JSONObject()
                .put("userAgent", userAgent)
                .put("cookies", cObj)
            file.writeText(root.toString(2), Charsets.UTF_8)
        } catch (_: Throwable) {}
    }
}

/**
 * Launches a visible embedded WebKit2 GTK window (when `python3-gi` + `gir1.2-webkit2-4.1` are available)
 * so the user can complete browser verification or play embed-only mirrors right inside Desktop.
 * Gracefully reports unavailability so UI offers the built-in manual verification dialog / system browser.
 */
object DesktopVerifyWindow {
    private val scriptFile = File(System.getProperty("user.home"), ".nontonin/webkit_verify.py")

    @Volatile private var webkitAvailable: Boolean? = null

    fun isEmbeddedWebKitAvailable(): Boolean {
        webkitAvailable?.let { return it }
        val ok = try {
            val p = ProcessBuilder(
                "python3", "-c",
                "import gi; gi.require_version('Gtk','3.0'); gi.require_version('WebKit2','4.1'); from gi.repository import Gtk, WebKit2"
            ).redirectErrorStream(true).start()
            val done = p.waitFor(3, TimeUnit.SECONDS)
            if (!done) p.destroyForcibly()
            done && p.exitValue() == 0
        } catch (_: Throwable) {
            false
        }
        webkitAvailable = ok
        return ok
    }

    private fun ensureScript(): File {
        if (!scriptFile.parentFile.exists()) scriptFile.parentFile.mkdirs()
        val src = """
            import json, sys, urllib.parse
            import gi
            gi.require_version('Gtk', '3.0')
            gi.require_version('WebKit2', '4.1')
            from gi.repository import Gtk, WebKit2, GLib

            mode = sys.argv[1]
            url = sys.argv[2]
            title = sys.argv[3] if len(sys.argv) > 3 else 'Nontonin Browser'

            win = Gtk.Window(title=title)
            win.set_default_size(1100, 700)
            ctx = WebKit2.WebContext.get_default()
            wv = WebKit2.WebView.new_with_context(ctx)
            settings = wv.get_settings()
            settings.set_enable_javascript(True)
            settings.set_enable_media_stream(False)
            wv.load_uri(url)
            win.add(wv)
            win.connect('destroy', Gtk.main_quit)
            win.show_all()

            if mode == 'verify':
                done = {'sent': False}
                def finish_verified(final_url, cookie_pairs):
                    if done['sent']:
                        return
                    done['sent'] = True
                    out = {'url': final_url or url, 'cookie': '; '.join(cookie_pairs), 'ua': settings.get_user_agent() or ''}
                    print('VERIFIED_JSON:' + json.dumps(out), flush=True)
                    win.destroy()

                def poll():
                    if done['sent']:
                        return False
                    cm = ctx.get_cookie_manager()
                    cur_url = wv.get_uri() or url
                    def on_js_done(wv_obj, res, cookie_pairs):
                        try:
                            js_res = wv_obj.run_javascript_finish(res)
                            val = js_res.get_js_value().to_string() if js_res else ''
                            parts = val.split('|||')
                            title = (parts[0] if len(parts) > 0 else '').lower()
                            html_len = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 0
                            is_chal = ('just a moment' in title) or ('attention required' in title) or ('checking your browser' in title)
                            if not is_chal and html_len > 8000:
                                finish_verified(cur_url, cookie_pairs)
                        except Exception:
                            pass

                    def on_cookies(mgr, res, _data=None):
                        try:
                            cookies = mgr.get_cookies_finish(res)
                            pairs = []
                            has_cf = False
                            for c in cookies:
                                name = c.get_name()
                                val = c.get_value()
                                pairs.append(f'{name}={val}')
                                if name == 'cf_clearance' and val:
                                    has_cf = True
                            if has_cf:
                                finish_verified(cur_url, pairs)
                            else:
                                wv.run_javascript("document.title + '|||' + (document.body ? document.body.innerHTML.length : 0)", None, on_js_done, pairs)
                        except Exception:
                            pass
                    cm.get_cookies(cur_url, None, on_cookies, None)
                    return True
                GLib.timeout_add(1000, poll)

            Gtk.main()
        """.trimIndent()
        scriptFile.writeText(src, Charsets.UTF_8)
        return scriptFile
    }

    /** Opens a visible verification window. Returns true if embedded WebKit2 launched, false if fallback modal should be shown. */
    fun openVerifyWindow(
        url: String,
        title: String = "Verifikasi - Nontonin",
        onVerified: (finalUrl: String, cookieHeader: String, userAgent: String) -> Unit
    ): Boolean {
        if (!isEmbeddedWebKitAvailable()) return false
        val script = ensureScript()
        thread(isDaemon = true, name = "desktop-webkit-verify") {
            try {
                val p = ProcessBuilder("python3", script.absolutePath, "verify", url, title)
                    .redirectErrorStream(true)
                    .start()
                p.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        if (line.startsWith("VERIFIED_JSON:")) {
                            val json = JSONObject(line.removePrefix("VERIFIED_JSON:"))
                            val cookie = json.optString("cookie")
                            val ua = json.optString("ua")
                            val finalUrl = json.optString("url", url)
                            if (cookie.isNotBlank()) {
                                DesktopVerifyStore.saveSession(finalUrl, cookie, ua)
                                onVerified(finalUrl, cookie, ua)
                            }
                        }
                    }
                }
                p.waitFor()
            } catch (_: Throwable) {}
        }
        return true
    }

    /** Opens an embed-only player URL in an embedded WebKit2 window when available, otherwise system browser. */
    fun openEmbedPlayer(url: String, title: String = "Nontonin Player"): Result<String> {
        if (url.isBlank()) return Result.failure(IllegalArgumentException("URL kosong"))
        return try {
            if (isEmbeddedWebKitAvailable()) {
                val script = ensureScript()
                ProcessBuilder("python3", script.absolutePath, "embed", url, title).start()
                Result.success("Membuka player web di jendela Nontonin")
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                Result.success("Membuka player web di browser")
            } else {
                Result.failure(IllegalStateException("WebKit2 maupun browser tidak tersedia"))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
