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
            settings.set_media_playback_requires_user_gesture(False)

            AD_HOSTS = (
                'doubleclick.net', 'googlesyndication.com', 'popads.net', 'popcash.net',
                'propellerads.com', 'exoclick.com', 'adsterra.com', 'highperformanceformat.com',
                'profitablegate.com', 'effectivegatecpm.com', 'tsyndicate.com', 'magsrv.com',
                'pemsrv.com', 'realsrv.com', 'exdynsrv.com', 'adxad.com', 'wpushsdk.com',
                'push-sdk.com', 'rtmark.net', 'opoxv.com', 'whoursie.com', 'iclickcdn.com',
                'onclickalgo.com', 'onclkds.com', 'onclickmax.com', 'monetag.com', 'adcash.com',
                'admaven.com', 'juicyads.com', 'trafficjunky.net', 'hilltopads.net', 'clickadu.com',
                '1xbet.com', 'melbet.com', 'mostbet.com', 'parimatch.com', 'betway.com', 'histats.com',
                'sxlzbz.com', 'ozotypealisp.com', 'antsyunboned.com', 'd2pf0ys5xus6n.cloudfront.net',
                'dnhfi5nn2dt67.cloudfront.net', 'blockadsnot.com', 'kqulinyfwbkyef.com', 'xdnvxrlyylv.com'
            )

            def is_ad_uri(uri):
                low = (uri or '').lower()
                return any(h in low for h in AD_HOSTS)

            # Block popup windows / ad redirects
            def on_create(wv_obj, nav_action):
                return None
            wv.connect('create', on_create)

            def on_decide_policy(wv_obj, decision, dec_type):
                if dec_type == WebKit2.PolicyDecisionType.NEW_WINDOW_ACTION:
                    decision.ignore()
                    return True
                if dec_type == WebKit2.PolicyDecisionType.NAVIGATION_ACTION:
                    req = decision.get_navigation_action().get_request()
                    if req and is_ad_uri(req.get_uri()):
                        decision.ignore()
                        return True
                return False
            wv.connect('decide-policy', on_decide_policy)

            CAPTCHA_AND_ERR_JS = r'''
            (function() {
              try {
                var title = (document.title || '').toLowerCase();
                var txt = (document.body && typeof document.body.innerText === 'string') ? document.body.innerText.toLowerCase().trim() : '';
                var vEl = document.querySelector('video');
                var hasVid = !!(vEl && ((vEl.readyState || 0) >= 2 || (vEl.currentTime || 0) > 0 || (vEl.duration || 0) > 0));
                if (!hasVid && (title.length > 0 || (txt.length > 0 && txt.length < 4000))) {
                  var comb = (title + ' ' + (txt.length < 4000 ? txt : '')).trim();
                  if (document.querySelector('.not_found, img[src*="no_video"]') ||
                      /(video\s*not\s*found|file\s*not\s*found|video\s*you\s*are\s*looking\s*for\s*is\s*not\s*found|is\s*not\s*found|file\s*(?:was|has\s*been)\s*(?:deleted|removed)|could\s*not\s*be\s*found|oops!\s*sorry|404\s*not\s*found|^\s*not\s*found\b)/.test(comb)) {
                    return JSON.stringify({ state: 'NOT_FOUND', captcha: '' });
                  }
                  if (/(network\s*error[!.\s]*please\s*reload|error\s*loading\s*(?:media|video|stream)|failed\s*to\s*load\s*video)/.test(comb)) {
                    return JSON.stringify({ state: 'NETWORK_ERROR', captcha: '' });
                  }
                }
                function vis(el) {
                  if (!el) return false;
                  var st = window.getComputedStyle(el);
                  if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0.05) return false;
                  var r = el.getBoundingClientRect();
                  return r.width > 12 && r.height > 12;
                }
                if (title.indexOf('just a moment') >= 0 || title.indexOf('attention required') >= 0 || title.indexOf('checking your browser') >= 0) {
                  return JSON.stringify({ state: 'CAPTCHA', captcha: 'cf' });
                }
                var ts = document.querySelector('#turnstile-container, .cf-turnstile, iframe[src*="challenges.cloudflare.com"]');
                var tsr = document.querySelector('input[name="cf-turnstile-response"], textarea[name="cf-turnstile-response"]');
                if (ts && vis(ts) && !(tsr && tsr.value && tsr.value.length > 10)) return JSON.stringify({ state: 'CAPTCHA', captcha: 'turnstile' });
                var rc = document.querySelector('.g-recaptcha, iframe[src*="google.com/recaptcha/api2/anchor"], iframe[src*="recaptcha.net/recaptcha/api2/anchor"]');
                var rcr = document.querySelector('textarea[name="g-recaptcha-response"], input[name="g-recaptcha-response"]');
                if (rc && vis(rc) && !(rcr && rcr.value && rcr.value.length > 10)) return JSON.stringify({ state: 'CAPTCHA', captcha: 'recaptcha' });
                var hc = document.querySelector('.h-captcha, iframe[src*="hcaptcha.com/captcha"]');
                var hcr = document.querySelector('textarea[name="h-captcha-response"], input[name="h-captcha-response"]');
                if (hc && vis(hc) && !(hcr && hcr.value && hcr.value.length > 10)) return JSON.stringify({ state: 'CAPTCHA', captcha: 'hcaptcha' });
                return JSON.stringify({ state: 'OK', captcha: '' });
              } catch(e) { return JSON.stringify({ state: 'OK', captcha: '' }); }
            })();
            '''

            CLEAN_AND_AUTOPLAY_JS = r'''
            (function() {
              try {
                window.open = function() { return null; };
                document.querySelectorAll('a[target="_blank"]').forEach(function(a) { a.removeAttribute('target'); });
                document.querySelectorAll('div, section, aside, span, a').forEach(function(el) {
                  if (el.querySelector && el.querySelector('video, iframe[src*="challenges.cloudflare.com"], iframe[src*="recaptcha"], iframe[src*="hcaptcha"], .cf-turnstile, .g-recaptcha, .h-captcha, #turnstile-container')) return;
                  var st = window.getComputedStyle(el);
                  if (st.position !== 'fixed' && st.position !== 'absolute') return;
                  var vw = window.innerWidth || 0, vh = window.innerHeight || 0;
                  var txt = (el.innerText || el.textContent || '').trim();
                  if (vw > 100 && vh > 100 && el.offsetWidth > vw * 0.65 && el.offsetHeight > vh * 0.65) {
                    if (parseFloat(st.opacity || '1') <= 0.05 || (txt.length === 0 && (parseInt(st.zIndex || '0', 10) || 0) >= 999)) {
                      el.style.setProperty('display', 'none', 'important');
                      el.style.setProperty('pointer-events', 'none', 'important');
                    }
                  }
                });
                // Auto-dismiss "Resume playing? / Welcome back! You left off at ..." dialogs
                var resumeRe = /(resume\s*(playing|watching)|welcome\s*back|you\s*left\s*off\s*at|would\s*you\s*like\s*to\s*resume|lanjutkan\s*menonton)/i;
                var yesRe = /^(yes[!,.\s]*(please)?|resume(\s+playing|\s+watching)?|continue(\s+watching)?|lanjutkan(\s+menonton)?|lanjut)$/i;
                var noRe = /^(no[!,.\s]*(thanks|thank\s*you)?|start\s*over|restart|mulai\s*dari\s*awal)$/i;
                document.querySelectorAll('div, section, dialog, [role="dialog"]').forEach(function(box) {
                  if (box.__mResDone || (box.querySelector && box.querySelector('video, iframe[src*="challenges.cloudflare.com"], iframe[src*="recaptcha"], iframe[src*="hcaptcha"]'))) return;
                  var bt = (box.innerText || box.textContent || '').trim();
                  if (bt.length < 10 || bt.length > 360 || !resumeRe.test(bt)) return;
                  var btns = box.querySelectorAll('button, [role="button"], a');
                  var pick = null;
                  for (var i = 0; i < btns.length; i++) {
                    var t = (btns[i].innerText || btns[i].textContent || '').replace(/\s+/g, ' ').trim();
                    if (yesRe.test(t)) { pick = btns[i]; break; }
                    if (noRe.test(t) && !pick) pick = btns[i];
                  }
                  if (pick) {
                    box.__mResDone = true;
                    try { pick.click(); } catch(e) {}
                    box.style.setProperty('display', 'none', 'important');
                    box.style.setProperty('pointer-events', 'none', 'important');
                  }
                });
                var v = document.querySelector('video');
                if (v && (v.paused || v.ended)) {
                  var btn = document.querySelector('.vjs-big-play-button, .jw-icon-display, .plyr__control--overlaid, [class*="big-play" i]');
                  if (btn && (btn.offsetWidth > 0 || btn.offsetHeight > 0)) btn.click();
                  else if (v.currentSrc || v.src) { var pr = v.play(); if (pr && pr.catch) pr.catch(function(){}); }
                }
              } catch(e) {}
            })();
            '''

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
                    def on_cap_done(wv_obj, res, cookie_pairs):
                        try:
                            js_res = wv_obj.run_javascript_finish(res)
                            raw = js_res.get_js_value().to_string() if js_res else '{}'
                            data = json.loads(raw)
                            if data.get('state') == 'CAPTCHA':
                                label = {'turnstile': 'Cloudflare Turnstile', 'recaptcha': 'Google reCAPTCHA', 'hcaptcha': 'hCaptcha'}.get(data.get('captcha'), 'Cloudflare')
                                win.set_title(f'Verifikasi diperlukan ({label}) - Nontonin')
                                return
                        except Exception:
                            pass
                        def on_js_done(wv2, res2, cp2):
                            try:
                                js_res2 = wv2.run_javascript_finish(res2)
                                val = js_res2.get_js_value().to_string() if js_res2 else ''
                                parts = val.split('|||')
                                html_len = int(parts[1]) if len(parts) > 1 and parts[1].isdigit() else 0
                                if html_len > 8000:
                                    finish_verified(cur_url, cp2)
                            except Exception:
                                pass
                        wv_obj.run_javascript("document.title + '|||' + (document.body ? document.body.innerHTML.length : 0)", None, on_js_done, cookie_pairs)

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
                                wv.run_javascript(CAPTCHA_AND_ERR_JS, None, lambda wv_o, r_o, cp: (
                                    finish_verified(cur_url, cp) if json.loads(wv_o.run_javascript_finish(r_o).get_js_value().to_string()).get('state') != 'CAPTCHA' else None
                                ), pairs)
                            else:
                                wv.run_javascript(CAPTCHA_AND_ERR_JS, None, on_cap_done, pairs)
                        except Exception:
                            pass
                    cm.get_cookies(cur_url, None, on_cookies, None)
                    return True
                GLib.timeout_add(1000, poll)
            else:
                # Embed player mode: detect CAPTCHA (update title), NOT_FOUND/NETWORK_ERROR, kill ads, auto-play!
                err_sent = {'flag': False}
                def poll_embed():
                    def on_cap(wv_obj, res, _d=None):
                        try:
                            js_res = wv_obj.run_javascript_finish(res)
                            data = json.loads(js_res.get_js_value().to_string() if js_res else '{}')
                            st = data.get('state', 'OK')
                            if st in ('NOT_FOUND', 'NETWORK_ERROR') and not err_sent['flag']:
                                err_sent['flag'] = True
                                print(f'EMBED_ERROR:{st}', flush=True)
                                win.set_title(f'Video tidak tersedia ({st}) - Nontonin')
                                return
                            if st == 'CAPTCHA':
                                label = {'turnstile': 'Cloudflare Turnstile', 'recaptcha': 'Google reCAPTCHA', 'hcaptcha': 'hCaptcha'}.get(data.get('captcha'), 'Cloudflare')
                                win.set_title(f'Verifikasi diperlukan ({label}) - Nontonin')
                                return
                            win.set_title(title)
                            wv_obj.run_javascript(CLEAN_AND_AUTOPLAY_JS, None, None, None)
                        except Exception:
                            pass
                    wv.run_javascript(CAPTCHA_AND_ERR_JS, None, on_cap, None)
                    return True
                GLib.timeout_add(1200, poll_embed)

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
