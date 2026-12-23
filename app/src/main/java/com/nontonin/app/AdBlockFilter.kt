package com.nontonin.app

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlockFilter {
    private val BLOCKED_SUFFIXES = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "popads.net", "popcash.net", "propellerads.com", "propellerclick.com", "exoclick.com", "exosrv.com",
        "juicyads.com", "trafficjunky.net", "hilltopads.net", "clickadu.com", "clickadilla.com",
        "adsterra.com", "highperformanceformat.com", "profitablegate.com", "effectivegatecpm.com",
        "tsyndicate.com", "acscdn.com", "a-ads.com", "adnxs.com", "adsco.re", "adskeeper.co.uk",
        "mgid.com", "taboola.com", "outbrain.com", "revcontent.com", "histats.com",
        "mc.yandex.ru", "onclickalgo.com", "onclkds.com", "pushame.com", "pushwhy.com",
        "dolohen.com", "alwingulla.com", "inpagepush.com", "betteradsystem.com", "bidgear.com",
        "galaksion.com", "monetag.com", "richads.com", "trafficstars.com", "ero-advertising.com",
        "yellowishgather.com", "donasi.assetsy.de", "adcash.com", "bidvertiser.com", "undertone.com",
        "dtscout.com", "realsrv.com", "popunder.net", "admaven.com", "pubfuture.com", "yandex.ru",
        "decafeligiblyhad.com", "pixel.morphify.net", "googletagmanager.com", "google-analytics.com",
        "doubleverify.com", "scorecardresearch.com",
        // Common DoodStream / mirror popunder & banner ad networks
        "magsrv.com", "pemsrv.com", "exdynsrv.com", "adxad.com", "wpushsdk.com", "push-sdk.com",
        "rtmark.net", "opoxv.com", "whoursie.com", "iclickcdn.com", "bebi.com", "plugrush.com",
        "acint.net", "adtng.com", "adspyglass.com", "adxprts.com", "boudja.com", "cobalten.com",
        "deloton.com", "eklps.com", "etahub.com", "fpctra.com", "gleeze.com", "hoptip.com",
        "jdoqocy.com", "nativeads.com", "onclickmax.com", "onclickperformance.com", "onclickpredictiv.com",
        "outpush.com", "popmyads.com", "pushance.com", "pushcrew.com", "pushub.net", "pxf.io",
        "revenuehits.com", "smartadserver.com", "superonclick.com", "trafficforce.com", "trafficpen.com",
        "upskittyan.com", "vntsm.com", "whos.amung.us", "wigetmedia.com", "winads.net", "wpadmngr.com",
        "yllix.com", "1xbet.com", "melbet.com", "mostbet.com", "parimatch.com", "betway.com", "888starz.bet",
        "clcktrck.com", "directrev.com", "propeller-tracking.com", "popunder.ru", "clickaine.com",
        // Exact DoodStream / my3cloud ad & popunder script domains
        "sxlzbz.com", "ozotypealisp.com", "antsyunboned.com", "d2pf0ys5xus6n.cloudfront.net",
        "dnhfi5nn2dt67.cloudfront.net", "blockadsnot.com", "kqulinyfwbkyef.com", "xdnvxrlyylv.com",
        // Donation / promo / floating banner hosts
        "saweria.co", "trakteer.id", "sociabuzz.com", "ko-fi.com", "buymeacoffee.com", "paypal.me",
        "ads.assetsy.de", "banner.assetsy.de", "iklan.assetsy.de", "promo.assetsy.de", "s.assetsy.de"
    )

    fun isCaptchaUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val low = url.lowercase()
        return low.contains("challenges.cloudflare.com") ||
            low.contains("google.com/recaptcha") ||
            low.contains("recaptcha.net") ||
            low.contains("gstatic.com/recaptcha") ||
            low.contains("hcaptcha.com")
    }

    fun isBlockedAdHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val h = host.lowercase()
        for (suffix in BLOCKED_SUFFIXES) {
            if (h == suffix || h.endsWith(".$suffix")) return true
        }
        return false
    }

    fun emptyResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    fun baseDomain(url: String?): String {
        val host = try { Uri.parse(url).host?.lowercase() } catch (_: Exception) { null } ?: return ""
        val parts = host.split('.')
        if (parts.size <= 2) return host
        val tld2 = setOf("co", "com", "net", "org", "ac", "go", "my")
        return if (parts[parts.size - 2] in tld2 && parts.size >= 3) {
            parts.takeLast(3).joinToString(".")
        } else {
            parts.takeLast(2).joinToString(".")
        }
    }

    fun isSameSite(allowedBase: String, targetUrl: String?): Boolean {
        if (allowedBase.isBlank() || targetUrl.isNullOrBlank()) return true
        return baseDomain(targetUrl) == allowedBase
    }

    private const val BANNER_CLEANER_FN = """
            var BANNER_CSS = [
              '#uyeouyeo', 'marquee',
              '[id*="donasi" i]', '[class*="donasi" i]',
              '[id*="donate" i]', '[class*="donate" i]',
              '[id*="diosnisasi" i]', '[class*="diosnisasi" i]',
              '[id*="saweria" i]', '[class*="saweria" i]',
              '[id*="trakteer" i]', '[class*="trakteer" i]',
              '[id*="sociabuzz" i]', '[class*="sociabuzz" i]',
              '[id*="sponsor" i]', '[class*="sponsor" i]',
              '[id*="iklan" i]', '[class*="iklan" i]',
              '[id*="ads-banner" i]', '[class*="ads-banner" i]',
              '[class*="ad-banner" i]', '[class*="ad-overlay" i]',
              '[class*="floating-ad" i]', '[class*="float-banner" i]',
              '[class*="banner-iklan" i]', '[class*="banner-promo" i]',
              '[class*="notif-donasi" i]', '[class*="popup-banner" i]',
              '[class*="promo-banner" i]', '[class*="notice-donate" i]',
              'a[href*="saweria.co"]', 'a[href*="trakteer.id"]', 'a[href*="sociabuzz.com"]',
              'a[href*="ko-fi.com"]', 'a[href*="buymeacoffee.com"]', 'a[href*="donasi"]',
              'a[href*="t.me/"]', 'a[href*="telegram.me"]',
              'iframe[src*="donasi"]', 'iframe[src*="saweria"]', 'iframe[src*="trakteer"]',
              'iframe[src*="sociabuzz"]', 'iframe[src*="adsterra"]', 'iframe[src*="exoclick"]'
            ].join(',') + '{display:none!important;visibility:hidden!important;opacity:0!important;pointer-events:none!important;height:0!important;max-height:0!important;overflow:hidden!important;}';

            var BANNER_TEXT_RE = /\b(donasi|diosnisasi|donate|saweria|trakteer|sociabuzz|ko-fi|buy\s*me\s*a\s*coffee|dukung\s*kami|support\s*server|bantu\s*server|slot\s*gacor|judi\s*online|deposit\s*pulsa|gabung\s*telegram|join\s*telegram|link\s*alternatif|pasang\s*iklan|tutup\s*iklan)\b/i;
            var RESUME_MODAL_RE = /(lanjutkan\s*(menonton|pemutaran|dari)?|ingin\s*melanjutkan|continue\s*watching|resume\s*(playing|watching|playback)?|welcome\s*back|you\s*left\s*off\s*at|terakhir\s*(kali|ditonton)|posisi\s*terakhir|mulai\s*dari\s*(awal|menit)|mulai\s*ulang|start\s*over|restart\s*video|would\s*you\s*like\s*to\s*resume)/i;
            var RESUME_YES_RE = /^(lanjutkan(\s+menonton)?|lanjut|resume(\s+watching|\s+playing)?|continue(\s+watching)?|ya|yes[!,.\s]*(please)?|ok|putar\s+lagi)$/i;
            var RESUME_NO_RE = /^(mulai\s*dari\s*awal|dari\s*awal|mulai\s*ulang|putar\s*ulang|start\s*over|restart|tidak|no[!,.\s]*(thanks|thank\s*you)?|batal|cancel|tutup|close)$/i;
            var PLAYER_ERR_RE = /(gagal\s*memuat\s*video|silah?kan\s*muat\s*ulang|failed\s*to\s*load\s*video|error\s*loading\s*(media|video|stream)|network\s*error[!.\s]*please\s*reload|video\s*not\s*found|file\s*not\s*found|file\s*(?:was|has\s*been)\s*(?:deleted|removed)|could\s*not\s*be\s*found|oops!\s*sorry)/i;
            var RELOAD_BTN_RE = /^(muat\s*ulang|coba\s*lagi|reload|retry|refresh|ulangi)$/i;

            function detectAndRetryPlayerError(root) {
              try {
                if (!root || !root.innerText && !root.textContent) return false;
                var bodyTxt = (root.body ? (root.body.innerText || root.body.textContent || '') : (root.innerText || root.textContent || ''));
                if (!PLAYER_ERR_RE.test(bodyTxt)) return false;
                var btns = root.querySelectorAll('button, [role="button"], a, div[class*="btn" i]');
                for (var i = 0; i < btns.length; i++) {
                  var b = btns[i];
                  if (!b || b.__mErrRetried) continue;
                  var bt = (b.innerText || b.textContent || '').replace(/\s+/g, ' ').trim();
                  if (bt && RELOAD_BTN_RE.test(bt)) {
                    b.__mErrRetried = true;
                    window.__mErrRetries = (window.__mErrRetries || 0) + 1;
                    if (window.__mErrRetries <= 2) {
                      setTimeout(function() { try { b.click(); } catch(e) {} }, 600);
                      return true;
                    }
                  }
                }
                if (window.parent && window.parent !== window && !window.__mErrPosted) {
                  window.__mErrPosted = true;
                  window.parent.postMessage({ __mirunema: 'loadError' }, '*');
                }
                return true;
              } catch(e) { return false; }
            }

            function dismissResumeDialogs(root) {
              try {
                if (!root || !root.querySelectorAll || window.__mCtrlHidden === false) return false;
                var preferRestart = !!window.__mPreferRestart;
                var clicked = false;
                var containers = root.querySelectorAll('div, section, aside, dialog, [role="dialog"], [class*="modal" i], [class*="resume" i], [class*="continue" i], [class*="dialog" i], [class*="popup" i], [class*="overlay" i], [class*="prompt" i]');
                for (var i = 0; i < containers.length; i++) {
                  var box = containers[i];
                  if (!box || box.__mResumeHandled) continue;
                  var tag = (box.tagName || '').toLowerCase();
                  if (tag === 'html' || tag === 'body' || tag === 'video' || tag === 'canvas') continue;
                  if (hasPlayerMedia(box)) continue;
                  var txt = (box.innerText || box.textContent || '').trim();
                  if (txt.length < 4 || txt.length > 360) continue;
                  if (BANNER_TEXT_RE.test(txt)) continue;
                  if (!RESUME_MODAL_RE.test(txt)) continue;
                  var st = window.getComputedStyle(box);
                  var cls = ((box.className || '') + ' ' + (box.id || '')).toLowerCase();
                  var isDialogLike = tag === 'dialog' || box.getAttribute('role') === 'dialog' ||
                    st.position === 'fixed' || st.position === 'absolute' ||
                    /modal|resume|continue|dialog|popup|overlay|prompt|auto-playback|nextup|swal/.test(cls) ||
                    /(welcome\s*back|left\s*off\s*at|would\s*you\s*like\s*to\s*resume)/i.test(txt);
                  if (!isDialogLike) continue;
                  var btns = box.querySelectorAll('button, [role="button"], a, div[class*="btn" i], span[class*="btn" i]');
                  var targetBtn = null;
                  var fallbackBtn = null;
                  for (var j = 0; j < btns.length; j++) {
                    var b = btns[j];
                    if (!b) continue;
                    var bTxt = (b.innerText || b.textContent || '').replace(/\s+/g, ' ').trim();
                    if (!bTxt || bTxt.length > 36) continue;
                    var matchPrimary = preferRestart ? RESUME_NO_RE.test(bTxt) : RESUME_YES_RE.test(bTxt);
                    var matchSecondary = preferRestart ? RESUME_YES_RE.test(bTxt) : RESUME_NO_RE.test(bTxt);
                    if (matchPrimary) { targetBtn = b; break; }
                    if (matchSecondary && !fallbackBtn) { fallbackBtn = b; }
                  }
                  var chosen = targetBtn || fallbackBtn;
                  if (chosen) {
                    box.__mResumeHandled = true;
                    try { chosen.click(); clicked = true; } catch(e) {}
                    try { box.style.setProperty('display', 'none', 'important'); box.style.setProperty('pointer-events', 'none', 'important'); } catch(e) {}
                    try {
                      // Also hide dimmed parent backdrop modal (e.g. DoodStream / Video.js / SweetAlert resume popup)
                      var p = box.parentElement;
                      if (p && !hasPlayerMedia(p) && p.tagName && p.tagName.toLowerCase() !== 'body' && p.tagName.toLowerCase() !== 'html') {
                        var pt = (p.innerText || '').trim();
                        if (pt.length <= 380 && RESUME_MODAL_RE.test(pt)) {
                          p.style.setProperty('display', 'none', 'important');
                          p.style.setProperty('pointer-events', 'none', 'important');
                        }
                      }
                    } catch(e) {}
                  } else if (st.position === 'fixed' || st.position === 'absolute') {
                    box.__mResumeHandled = true;
                    try { box.style.setProperty('display', 'none', 'important'); box.style.setProperty('pointer-events', 'none', 'important'); } catch(e) {}
                    clicked = true;
                  }
                }
                return clicked;
              } catch(e) {
                return false;
              }
            }

            function hasPlayerMedia(el) {
              if (!el) return false;
              var tag = (el.tagName || '').toLowerCase();
              if (tag === 'video' || tag === 'canvas' || tag === 'html' || tag === 'body') return true;
              if (tag === 'iframe') {
                var s = (el.getAttribute('src') || el.getAttribute('data-src') || '').toLowerCase();
                if (/challenges\.cloudflare\.com|recaptcha|hcaptcha|playcdn|videonode|mfw09|abyss|hydrax|blogger|streamwish|swdyu|wishonly|vidhide|filelions|filemoon|dood|ds2play|my3cloud|myvidplay|vide0|mixdrop|streamtape|voe|mp4upload|yourupload|desustream|pixeldrain|ok\.ru|vk\.com|dailymotion|rumble|lulustream|earnvids|vidmoly|vidoza|upstream|sendvid|sibnet|streamlare|gdrive|drive\.google|mega\.nz|f16px|turbovid|player|embed|stream/.test(s)) return true;
                return false;
              }
              return !!(el.querySelector && el.querySelector('video, canvas, iframe[src*="challenges.cloudflare.com"], iframe[src*="recaptcha"], iframe[src*="hcaptcha"], .cf-turnstile, .g-recaptcha, .h-captcha, #turnstile-container'));
            }

            function injectBannerCss(root) {
              try {
                var doc = root.ownerDocument || root;
                if (!doc || doc.getElementById('__mirunema_clean_css')) return;
                var st = doc.createElement('style');
                st.id = '__mirunema_clean_css';
                st.textContent = BANNER_CSS;
                (doc.head || doc.documentElement).appendChild(st);
              } catch(e) {}
            }

            function scrubBanners(root) {
              if (!root || !root.querySelectorAll) return;
              injectBannerCss(root);
              var hijack = root.getElementById ? root.getElementById('uyeouyeo') : null;
              if (hijack) hijack.remove();
              root.querySelectorAll('a[target="_blank"]').forEach(function(a) {
                a.removeAttribute('target');
              });
              root.querySelectorAll('a').forEach(function(a) {
                try {
                  var href = (a.getAttribute('href') || '').toLowerCase();
                  if (/saweria|trakteer|sociabuzz|donasi|ko-fi|buymeacoffee|t\.me\/|telegram\.me|adsterra|exoclick|popads|slot|gacor/.test(href)) {
                    a.remove();
                    return;
                  }
                  var st = window.getComputedStyle(a);
                  if ((st.position === 'fixed' || st.position === 'absolute') &&
                      a.offsetWidth > window.innerWidth * 0.6 &&
                      a.offsetHeight > window.innerHeight * 0.6) {
                    a.remove();
                  }
                } catch(e) {}
              });
              // Remove floating/fixed/marquee donation & promo text banners + transparent click-hijack popunder overlays (never touches <video> or CAPTCHA!)
              root.querySelectorAll('div, section, aside, p, span, header, footer, table').forEach(function(el) {
                try {
                  if (hasPlayerMedia(el)) return;
                  var clsId = ((el.className || '') + ' ' + (el.id || '')).toLowerCase();
                  if (/turnstile|recaptcha|hcaptcha|vjs-/.test(clsId)) return;
                  var st = window.getComputedStyle(el);
                  var isFloat = (st.position === 'fixed' || st.position === 'absolute' || st.position === 'sticky');
                  if (!isFloat) return;
                  var txt = (el.innerText || el.textContent || '').trim();
                  if (txt.length > 0 && txt.length < 280 && BANNER_TEXT_RE.test(txt)) {
                    el.style.setProperty('display', 'none', 'important');
                    el.remove();
                    return;
                  }
                  var z = parseInt(st.zIndex || '0', 10) || 0;
                  var op = parseFloat(st.opacity || '1');
                  var vw = window.innerWidth || 0;
                  var vh = window.innerHeight || 0;
                  if (vw > 100 && vh > 100 && el.offsetWidth > vw * 0.65 && el.offsetHeight > vh * 0.65) {
                    if ((op <= 0.05 || (txt.length === 0 && z >= 999)) && st.pointerEvents !== 'none') {
                      el.style.setProperty('pointer-events', 'none', 'important');
                      el.style.setProperty('display', 'none', 'important');
                    }
                  }
                } catch(e) {}
              });
              // Neutralize window.open popunders cleanly once per page
              try {
                if (!window.__nontoninNoPop) {
                  window.__nontoninNoPop = true;
                  window.open = function() { return null; };
                }
              } catch(e) {}
              dismissResumeDialogs(root);
              detectAndRetryPlayerError(root);
            }
            function clickCenterPlay(doc) {
              try {
                if (!doc) return false;
                var sels = '.jw-display-icon-container, .jw-icon-display, .vjs-big-play-button, .plyr__control--overlaid, .art-state, .dplayer-mobile-play, .fluid_initial_play_button, .fp-playbtn, .mejs__overlay-play, button[aria-label*="Play" i], [class*="play-btn" i], [class*="playBtn" i], [class*="big-play" i], [data-action*="play" i]';
                var btns = doc.querySelectorAll(sels);
                for (var i = 0; i < btns.length; i++) {
                  var el = btns[i];
                  if (!el || (el.closest && el.closest('a[href]'))) continue;
                  var t = (el.innerText || el.textContent || '').trim();
                  if (t && BANNER_TEXT_RE.test(t)) continue;
                  if (el.offsetWidth > 0 || el.offsetHeight > 0) {
                    el.click();
                    return true;
                  }
                }
                if (doc.elementFromPoint && window.innerWidth > 100 && window.innerHeight > 100) {
                  var cx = Math.floor(window.innerWidth / 2);
                  var cy = Math.floor(window.innerHeight / 2);
                  var hit = doc.elementFromPoint(cx, cy);
                  if (hit && !(hit.closest && hit.closest('a[href]'))) {
                    var ht = (hit.innerText || hit.textContent || '').trim();
                    var tag = (hit.tagName || '').toLowerCase();
                    if (tag !== 'html' && tag !== 'body' && !(ht && BANNER_TEXT_RE.test(ht))) {
                      ['pointerdown', 'mousedown', 'mouseup', 'click'].forEach(function(evName) {
                        try {
                          hit.dispatchEvent(new MouseEvent(evName, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy }));
                        } catch(e) {}
                      });
                      return true;
                    }
                  }
                }
              } catch(e) {}
              return false;
            }
    """

    /**
     * Neutralizes target=_blank links, beforeunload traps, donation/promo banners, and invisible clickjacking ad overlays
     * without monkey-patching native globals (so players checking window.open.toString() keep working).
     */
    const val ANTI_POPUP_JS = """
        (function() {
          try {
            window.onbeforeunload = null;
            $BANNER_CLEANER_FN
            scrubBanners(document);
            if (!window.__lk21AntiPopup) {
              window.__lk21AntiPopup = true;
              document.addEventListener('click', function(e) {
                var a = e.target && e.target.closest ? e.target.closest('a') : null;
                if (a && a.getAttribute('target') === '_blank') {
                  a.removeAttribute('target');
                }
              }, true);
              var __lk21MutTimer = 0;
              new MutationObserver(function() {
                if (__lk21MutTimer) return;
                __lk21MutTimer = setTimeout(function() { __lk21MutTimer = 0; scrubBanners(document); }, 1200);
              }).observe(document.documentElement || document, { childList: true, subtree: true });
            }
          } catch(e) {}
        })();
    """

    const val FORCE_FULLSCREEN_JS = """
        (function() {
          if (window.__mSend) { window.__mSend('forceFullscreen'); return true; }
          function tryFs(doc) {
            var vids = Array.from(doc.querySelectorAll('video'));
            vids.sort(function(a,b){ return (b.clientWidth*b.clientHeight) - (a.clientWidth*a.clientHeight); });
            if (vids.length) {
              var v = vids[0];
              if (v.requestFullscreen) { v.requestFullscreen(); return true; }
              if (v.webkitRequestFullscreen) { v.webkitRequestFullscreen(); return true; }
              if (v.webkitEnterFullscreen) { v.webkitEnterFullscreen(); return true; }
            }
            var frames = doc.querySelectorAll('iframe');
            for (var i = 0; i < frames.length; i++) {
              try {
                if (frames[i].contentDocument && tryFs(frames[i].contentDocument)) return true;
              } catch(e) {}
            }
            if (frames.length) {
              var f = Array.from(frames).sort(function(a,b){ return (b.clientWidth*b.clientHeight) - (a.clientWidth*a.clientHeight); })[0];
              if (f && f.requestFullscreen) { f.requestFullscreen(); return true; }
            }
            return false;
          }
          return tryFs(document);
        })();
    """

    private const val FIND_VIDEO_JS = """
        function pickVideo(doc) {
          if (!doc) return null;
          var vids = Array.from(doc.querySelectorAll('video'));
          if (vids.length) {
            vids.sort(function(a, b) {
              var aScore = (a.readyState > 0 ? 1e9 : 0) + (a.duration > 0 ? 1e8 : 0) + ((a.clientWidth || 0) * (a.clientHeight || 0));
              var bScore = (b.readyState > 0 ? 1e9 : 0) + (b.duration > 0 ? 1e8 : 0) + ((b.clientWidth || 0) * (b.clientHeight || 0));
              return bScore - aScore;
            });
            return vids[0];
          }
          var frames = doc.querySelectorAll('iframe');
          for (var i = 0; i < frames.length; i++) {
            try {
              var found = frames[i].contentDocument ? pickVideo(frames[i].contentDocument) : null;
              if (found) return found;
            } catch(e) {}
          }
          return null;
        }
    """

    const val POLL_PLAYER_STATE_JS = """
        (function() {
          try {
              if (window.__mState) {
                if (window.__mLoadError) {
                  var copy = Object.assign({}, window.__mState, { loadError: true });
                  window.__mLoadError = false;
                  return JSON.stringify(copy);
                }
                return JSON.stringify(window.__mState);
              }
              if (window.__mLoadError) {
                window.__mLoadError = false;
                return JSON.stringify({ found: false, loadError: true });
              }
            $FIND_VIDEO_JS
            var v = pickVideo(document);
            if (!v) return JSON.stringify({ found: false });
            var cur = (v.currentTime && isFinite(v.currentTime)) ? Math.floor(v.currentTime * 1000) : 0;
            var dur = (v.duration && isFinite(v.duration)) ? Math.floor(v.duration * 1000) : 0;
            return JSON.stringify({
              found: true,
              playing: !v.paused && !v.ended,
              timeMs: cur,
              durMs: dur,
              rate: v.playbackRate || 1.0,
              ready: (v.readyState || 0) >= 1 || dur > 0 || cur > 0 || !v.paused
            });
          } catch(e) {
            return JSON.stringify({ found: false });
          }
        })();
    """

    private const val HIDE_WEB_CONTROLS_CSS =
        "html,body,video{background:#000!important;background-color:#000!important;}" +
        ".jw-controls,.jw-display,.jw-controlbar,.jw-title,.jw-nextup-container,.jw-rightclick,.jw-icon-display,.jw-overlays," +
        ".vjs-control-bar,.vjs-big-play-button,.vjs-loading-spinner,.vjs-modal-dialog,.vjs-error-display," +
        ".plyr__controls,.plyr__control--overlaid,.plyr__poster," +
        ".art-controls,.art-layer-auto-playback,.art-state,.art-notice,.art-info,.art-contextmenu," +
        ".dplayer-controller,.dplayer-controller-mask,.dplayer-bezel,.dplayer-mobile-play,.dplayer-notice," +
        ".fluid_controls_container,.fluid_initial_play,.fluid_initial_play_button," +
        ".media-control,.fp-controls,.fp-ui,.mejs__controls,.mejs__overlay-button,.vds-controls" +
        "{opacity:0!important;visibility:hidden!important;pointer-events:none!important;display:none!important;}" +
        "video::-webkit-media-controls,video::-webkit-media-controls-enclosure,video::-webkit-media-controls-panel," +
        "video::-webkit-media-controls-overlay-play-button,video::-webkit-media-controls-start-playback-button," +
        "video::-webkit-media-controls-play-button,video::-webkit-media-controls-timeline," +
        "video::-webkit-media-controls-current-time-display,video::-webkit-media-controls-time-remaining-display," +
        "video::-webkit-media-controls-mute-button,video::-webkit-media-controls-volume-slider," +
        "video::-webkit-media-controls-fullscreen-button,video::-webkit-media-controls-toggle-closed-captions-button," +
        "video::-internal-media-controls-overlay-cast-button,video::-internal-media-controls-overflow-button" +
        "{display:none!important;opacity:0!important;visibility:hidden!important;-webkit-appearance:none!important;pointer-events:none!important;}"

    const val PRE_BLACK_STYLE_TAG =
        "<style id=\"mirunema-preblack\">" + HIDE_WEB_CONTROLS_CSS + "</style>"

    const val HIDE_WEB_CONTROLS_JS = """
        (function() {
          if (window.__mSend) { window.__mSend('hideControls'); }
          var css = '$HIDE_WEB_CONTROLS_CSS';
          function stripVideos(doc) {
            try {
              var vs = doc.querySelectorAll ? doc.querySelectorAll('video') : [];
              for (var j = 0; j < vs.length; j++) {
                vs[j].controls = false;
                vs[j].removeAttribute('controls');
                vs[j].setAttribute('controlsList', 'nodownload noplaybackrate noremoteplayback');
                vs[j].setAttribute('disablePictureInPicture', 'true');
              }
            } catch(e) {}
          }
          function apply(doc) {
            if (!doc || !doc.head) return;
            if (!doc.getElementById('mirunema-hide-ctrl')) {
              var st = doc.createElement('style');
              st.id = 'mirunema-hide-ctrl';
              st.textContent = css;
              doc.head.appendChild(st);
            }
            stripVideos(doc);
            if (!doc.__mCtrlObs) {
              try {
                var __mCtrlTimer = 0;
                doc.__mCtrlObs = new MutationObserver(function() {
                  if (__mCtrlTimer) return;
                  __mCtrlTimer = setTimeout(function() { __mCtrlTimer = 0; stripVideos(doc); }, 900);
                });
                doc.__mCtrlObs.observe(doc.documentElement || doc, { childList: true, subtree: true, attributes: true, attributeFilter: ['controls'] });
              } catch(e) {}
            }
            var frames = doc.querySelectorAll('iframe');
            for (var i = 0; i < frames.length; i++) {
              try { if (frames[i].contentDocument) apply(frames[i].contentDocument); } catch(e) {}
            }
          }
          apply(document);
        })();
    """

    const val SHOW_WEB_CONTROLS_JS = """
        (function() {
          if (window.__mSend) { window.__mSend('showControls'); return; }
          function clear(doc) {
            if (!doc) return;
            var el = doc.getElementById ? doc.getElementById('mirunema-hide-ctrl') : null;
            if (el) el.remove();
            var frames = doc.querySelectorAll('iframe');
            for (var i = 0; i < frames.length; i++) {
              try { if (frames[i].contentDocument) clear(frames[i].contentDocument); } catch(e) {}
            }
          }
          clear(document);
        })();
    """

    const val CHECK_CAPTCHA_OR_ERROR_JS = """
        (function() {
          try {
            var title = (document.title || '').toLowerCase();
            // ONLY inspect visible rendered innerText (never textContent, which leaks <script> error templates!).
            var txt = (document.body && typeof document.body.innerText === 'string') ? document.body.innerText : '';
            var lowTxt = txt.toLowerCase().trim();
            var hasActiveVideo = false;
            try {
              var vCheck = document.querySelector('video');
              if (vCheck && ((vCheck.readyState || 0) >= 2 || (vCheck.currentTime || 0) > 0 || (vCheck.duration || 0) > 0)) {
                hasActiveVideo = true;
              }
            } catch(e) {}
            var hasPlayerShell = false;
            try {
              if (document.querySelector('#video_player, .video-js, .vjs-poster, .captcha_l, #turnstile-container, .cf-turnstile, .g-recaptcha, .h-captcha')) {
                hasPlayerShell = true;
              }
            } catch(e) {}
            if (!hasActiveVideo && !hasPlayerShell && (title.length > 0 || (lowTxt.length > 0 && lowTxt.length < 4000))) {
              var combinedErr = (title + ' ' + (lowTxt.length < 4000 ? lowTxt : '')).trim();
              if (document.querySelector('.not_found, img[src*="no_video"]') ||
                  /(video\s*not\s*found|file\s*not\s*found|video\s*you\s*are\s*looking\s*for\s*is\s*not\s*found|file\s*(?:was|has\s*been)\s*(?:deleted|removed)|the\s*file\s*you\s*were\s*looking\s*for\s*could\s*not\s*be\s*found|this\s*video\s*(?:has\s*been|is)\s*(?:removed|deleted|unavailable)|oops!\s*sorry|404\s*not\s*found)/.test(combinedErr)) {
                return JSON.stringify({ state: 'NOT_FOUND', captcha: '', title: title.slice(0, 80) });
              }
              if (/(network\s*error[!.\s]*please\s*reload|error\s*loading\s*(?:media|video|stream)|failed\s*to\s*load\s*video|gagal\s*memuat\s*video)/.test(combinedErr)) {
                return JSON.stringify({ state: 'NETWORK_ERROR', captcha: '', title: title.slice(0, 80) });
              }
            }
            function isVisible(el) {
              if (!el) return false;
              var st = window.getComputedStyle(el);
              if (st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0.05) return false;
              var r = el.getBoundingClientRect();
              return r.width > 12 && r.height > 12;
            }
            // Check Cloudflare interstitial
            if (title.indexOf('just a moment') >= 0 || title.indexOf('attention required') >= 0 || title.indexOf('checking your browser') >= 0) {
              return JSON.stringify({ state: 'CAPTCHA', captcha: 'cf' });
            }
            // Check Cloudflare Turnstile (unsolved only!) — including DoodStream's .captcha-player wrapper once revealed
            var tsEl = document.querySelector('#turnstile-container, .cf-turnstile, .captcha-player, iframe[src*="challenges.cloudflare.com"]');
            var tsResp = document.querySelector('input[name="cf-turnstile-response"], textarea[name="cf-turnstile-response"]');
            if (tsEl && isVisible(tsEl) && !(tsResp && tsResp.value && tsResp.value.length > 10)) {
              return JSON.stringify({ state: 'CAPTCHA', captcha: 'turnstile' });
            }
            // Check Google reCAPTCHA (unsolved only!)
            var rcEl = document.querySelector('.g-recaptcha, iframe[src*="google.com/recaptcha/api2/anchor"], iframe[src*="recaptcha.net/recaptcha/api2/anchor"]');
            var rcResp = document.querySelector('textarea[name="g-recaptcha-response"], input[name="g-recaptcha-response"]');
            if (rcEl && isVisible(rcEl) && !(rcResp && rcResp.value && rcResp.value.length > 10)) {
              return JSON.stringify({ state: 'CAPTCHA', captcha: 'recaptcha' });
            }
            // Check hCaptcha (unsolved only!)
            var hcEl = document.querySelector('.h-captcha, iframe[src*="hcaptcha.com/captcha"]');
            var hcResp = document.querySelector('textarea[name="h-captcha-response"], input[name="h-captcha-response"]');
            if (hcEl && isVisible(hcEl) && !(hcResp && hcResp.value && hcResp.value.length > 10)) {
              return JSON.stringify({ state: 'CAPTCHA', captcha: 'hcaptcha' });
            }
            return JSON.stringify({ state: 'OK', captcha: '' });
          } catch(e) {
            return JSON.stringify({ state: 'OK', captcha: '' });
          }
        })();
    """

    const val AUTO_START_PLAY_JS = """
        (function() {
          try {
            if (window.__mSend) {
              if (window.__mState && window.__mState.playing && (window.__mState.timeMs || 0) > 0) return 'PLAYING';
              window.__mSend('autoStart');
              return 'TRIGGERED';
            }
            $BANNER_CLEANER_FN
            dismissResumeDialogs(document);
            $FIND_VIDEO_JS
            var existing = pickVideo(document);
            if (existing && !existing.paused && !existing.ended && (existing.currentTime || 0) > 0) {
              return 'PLAYING';
            }
            function tryWindow(win) {
              if (!win) return false;
              try {
                if (win.jwplayer && typeof win.jwplayer === 'function') {
                  var p = win.jwplayer();
                  if (p && p.play) {
                    p.play(true);
                    return true;
                  }
                }
              } catch(e) {}
              try {
                var doc = win.document;
                if (doc) {
                  if (clickCenterPlay(doc)) return true;
                  var frames = doc.querySelectorAll('iframe');
                  for (var j = 0; j < frames.length; j++) {
                    try {
                      if (frames[j].contentWindow && tryWindow(frames[j].contentWindow)) return true;
                    } catch(e) {}
                  }
                }
              } catch(e) {}
              return false;
            }
            var triggered = tryWindow(window);
            var vid = pickVideo(document);
            if (vid && (vid.currentSrc || vid.src) && (vid.paused || vid.ended)) {
              try {
                var pr = vid.play();
                if (pr && pr.catch) pr.catch(function(){});
                triggered = true;
              } catch(e) {}
            }
            return triggered ? 'TRIGGERED' : 'NONE';
          } catch(e) { return 'NONE'; }
        })();
    """

    const val TOGGLE_PLAY_JS = """
        (function() {
          try {
            if (window.__mSend) {
              window.__mSend('togglePlay');
              return (window.__mState && window.__mState.playing) ? 'PAUSED' : 'PLAYING';
            }
            function toggleJw(win) {
              if (!win) return '';
              try {
                if (win.jwplayer && typeof win.jwplayer === 'function') {
                  var p = win.jwplayer();
                  if (p && p.getState) {
                    var st = String(p.getState() || '').toLowerCase();
                    if (st === 'playing' || st === 'buffering') {
                      if (p.pause) p.pause(true);
                      return 'PAUSED';
                    } else {
                      if (p.play) p.play(true);
                      return 'PLAYING';
                    }
                  }
                }
              } catch(e) {}
              var frames = win.document ? win.document.querySelectorAll('iframe') : [];
              for (var i = 0; i < frames.length; i++) {
                try {
                  if (frames[i].contentWindow) {
                    var r = toggleJw(frames[i].contentWindow);
                    if (r) return r;
                  }
                } catch(e) {}
              }
              return '';
            }
            var jwRes = toggleJw(window);
            if (jwRes) return jwRes;
            $FIND_VIDEO_JS
            var v = pickVideo(document);
            if (!v) return '';
            if (v.paused || v.ended) {
              var p = v.play();
              if (p && p.catch) p.catch(function(){});
              return 'PLAYING';
            } else {
              v.pause();
              return 'PAUSED';
            }
          } catch(e) { return ''; }
        })();
    """

    fun seekVideoJs(deltaSec: Int): String = """
        (function() {
          try {
            if (window.__mSend) { window.__mSend('seekDelta', $deltaSec); return '1'; }
            $FIND_VIDEO_JS
            var v = pickVideo(document);
            if (!v) return '';
            var wasPlaying = !v.paused && !v.ended;
            var cur = (v.currentTime && isFinite(v.currentTime)) ? v.currentTime : 0;
            var target = Math.max(0, cur + ($deltaSec));
            if (v.duration && isFinite(v.duration) && v.duration > 1) {
              target = Math.min(target, Math.max(0, v.duration - 1));
            }
            v.currentTime = target;
            if (wasPlaying) {
              var resume = function() {
                try {
                  var p = v.play();
                  if (p && p.catch) p.catch(function(){});
                } catch(e) {}
              };
              resume();
              v.addEventListener('seeked', resume, { once: true });
            }
            return Math.floor(target * 1000) + ':' + (wasPlaying ? '1' : '0');
          } catch(e) { return ''; }
        })();
    """

    fun seekToExactJs(sec: Double, preservePlay: Boolean = true): String = """
        (function() {
          try {
            if (window.__mSend) { window.__mSend('seekExact', $sec, $preservePlay); return true; }
            $FIND_VIDEO_JS
            var v = pickVideo(document);
            if (!v) return false;
            var wasPlaying = !v.paused && !v.ended;
            var target = Math.max(0, $sec);
            if (v.duration && isFinite(v.duration) && v.duration > 1) {
              target = Math.min(target, Math.max(0, v.duration - 1));
            }
            v.currentTime = target;
            if ($preservePlay && wasPlaying) {
              var resume = function() {
                try {
                  var p = v.play();
                  if (p && p.catch) p.catch(function(){});
                } catch(e) {}
              };
              resume();
              v.addEventListener('seeked', resume, { once: true });
            }
            return true;
          } catch(e) { return false; }
        })();
    """

    fun setPlaybackRateJs(rate: Float): String = """
        (function() {
          try {
            if (window.__mSend) { window.__mSend('setRate', $rate); return true; }
            $FIND_VIDEO_JS
            var v = pickVideo(document);
            if (!v) return false;
            v.playbackRate = $rate;
            return true;
          } catch(e) { return false; }
        })();
    """

    const val GET_VIDEO_TIME_JS = """
        (function() {
          function findTime(doc) {
            var v = doc.querySelector('video');
            if (v && (v.currentTime > 0 || v.duration > 0)) {
              return Math.floor((v.currentTime || 0) * 1000) + ':' + Math.floor((v.duration || 0) * 1000);
            }
            var frames = doc.querySelectorAll('iframe');
            for (var i = 0; i < frames.length; i++) {
              try {
                if (frames[i].contentDocument) {
                  var r = findTime(frames[i].contentDocument);
                  if (r) return r;
                }
              } catch(e) {}
            }
            return '';
          }
          return findTime(document);
        })();
    """

    fun seekToExactJs(sec: Long): String = """
        (function() {
          function seekTo(doc) {
            var v = doc.querySelector('video');
            if (v) { v.currentTime = $sec; return true; }
            var frames = doc.querySelectorAll('iframe');
            for (var i = 0; i < frames.length; i++) {
              try { if (frames[i].contentDocument && seekTo(frames[i].contentDocument)) return true; } catch(e) {}
            }
            return false;
          }
          seekTo(document);
        })();
    """

    const val JW_GET_QUALITIES_JS = """
        (function() {
          if (window.__mQualities) return window.__mQualities;
          function findLevels(win) {
            try {
              if (win.jwplayer && typeof win.jwplayer === 'function') {
                var p = win.jwplayer();
                if (p && p.getQualityLevels) {
                  var lvls = p.getQualityLevels() || [];
                  var cur = p.getCurrentQuality ? p.getCurrentQuality() : 0;
                  if (lvls.length) {
                    return JSON.stringify({
                      current: cur,
                      levels: lvls.map(function(l, i) { return { index: i, label: l.label || ('Level ' + i) }; })
                    });
                  }
                }
              }
              if (win.hls && win.hls.levels && win.hls.levels.length) {
                return JSON.stringify({
                  current: (typeof win.hls.currentLevel === 'number') ? win.hls.currentLevel : -1,
                  levels: [{ index: -1, label: 'Auto' }].concat(win.hls.levels.map(function(l, i) {
                    return { index: i, label: (l.height ? (l.height + 'p') : ('Level ' + i)) };
                  }))
                });
              }
              if (win.HlsPlayer && win.HlsPlayer.levels && win.HlsPlayer.levels.length) {
                return JSON.stringify({
                  current: (typeof win.HlsPlayer.currentLevel === 'number') ? win.HlsPlayer.currentLevel : -1,
                  levels: [{ index: -1, label: 'Auto' }].concat(win.HlsPlayer.levels.map(function(l, i) {
                    return { index: i, label: (l.height ? (l.height + 'p') : ('Level ' + i)) };
                  }))
                });
              }
            } catch(e) {}
            var frames = win.document ? win.document.querySelectorAll('iframe') : [];
            for (var i = 0; i < frames.length; i++) {
              try {
                if (frames[i].contentWindow) {
                  var res = findLevels(frames[i].contentWindow);
                  if (res) return res;
                }
              } catch(e) {}
            }
            return '';
          }
          return findLevels(window);
        })();
    """

    fun jwSetQualityJs(index: Int): String = """
        (function() {
          if (window.__mSend) { window.__mSend('setQuality', $index); return true; }
          function setLevel(win) {
            try {
              if (win.jwplayer && typeof win.jwplayer === 'function') {
                var p = win.jwplayer();
                if (p && p.setCurrentQuality) { p.setCurrentQuality($index); return true; }
              }
              if (win.hls && typeof win.hls.currentLevel === 'number') {
                win.hls.currentLevel = $index; return true;
              }
              if (win.HlsPlayer && typeof win.HlsPlayer.currentLevel === 'number') {
                win.HlsPlayer.currentLevel = $index; return true;
              }
            } catch(e) {}
            var frames = win.document ? win.document.querySelectorAll('iframe') : [];
            for (var i = 0; i < frames.length; i++) {
              try {
                if (frames[i].contentWindow && setLevel(frames[i].contentWindow)) return true;
              } catch(e) {}
            }
            return false;
          }
          return setLevel(window);
        })();
    """

    /**
     * Injected into wrapped cross-origin embed iframes (CAST/P2P/HYDRAX) via shouldInterceptRequest
     * so Mirunema's OSD, auto-play, seek, speed, quality, and ad-scrubbing work inside the iframe.
     */
    const val IFRAME_BRIDGE_JS = """
        (function() {
          if (window.__mirunemaBridge) return;
          window.__mirunemaBridge = true;
          try {
            window.onbeforeunload = null;
            $BANNER_CLEANER_FN
            window.__mCtrlHidden = true;
            function applyHideCtrlCss(doc) {
              if (!window.__mCtrlHidden || !doc) return;
              var head = doc.head || doc.documentElement;
              if (head && !doc.getElementById('mirunema-hide-ctrl')) {
                var st = doc.createElement('style');
                st.id = 'mirunema-hide-ctrl';
                st.textContent = '$HIDE_WEB_CONTROLS_CSS';
                head.appendChild(st);
              }
              var vs = doc.querySelectorAll ? doc.querySelectorAll('video') : [];
              for (var j = 0; j < vs.length; j++) {
                vs[j].controls = false;
                vs[j].removeAttribute('controls');
              }
            }
            applyHideCtrlCss(document);
            document.addEventListener('DOMContentLoaded', function() {
              scrubBanners(document);
              applyHideCtrlCss(document);
              try {
                var __mBrTimer = 0;
                new MutationObserver(function() {
                  if (__mBrTimer) return;
                  __mBrTimer = setTimeout(function() {
                    __mBrTimer = 0;
                    scrubBanners(document);
                    applyHideCtrlCss(document);
                  }, 1200);
                }).observe(document.documentElement || document, { childList: true, subtree: true, attributes: true, attributeFilter: ['controls'] });
              } catch(e) {}
            });
            scrubBanners(document);
          } catch(e) {}

          $FIND_VIDEO_JS

          function getJw() {
            try {
              if (window.jwplayer && typeof window.jwplayer === 'function') {
                var p = window.jwplayer();
                if (p && (p.play || p.getState)) return p;
              }
            } catch(e) {}
            return null;
          }

          var lastTimeMs = -1;
          var stallSince = 0;
          var stallNudgeLevel = 0;

          function readState() {
            var v = pickVideo(document);
            var jw = getJw();
            if (!v && !jw) return { __mirunema: 'state', found: false };
            var cur = (v && v.currentTime && isFinite(v.currentTime)) ? Math.floor(v.currentTime * 1000) : 0;
            var dur = (v && v.duration && isFinite(v.duration)) ? Math.floor(v.duration * 1000) : 0;
            var playing = v ? (!v.paused && !v.ended) : false;
            var rate = (v && v.playbackRate) ? v.playbackRate : 1.0;
            var buffering = false;
            if (v && playing && (v.readyState || 0) < 3) {
              buffering = true;
            }
            if (jw) {
              try {
                if (dur <= 0 && jw.getDuration) {
                  var jd = jw.getDuration();
                  if (jd && isFinite(jd) && jd > 0) dur = Math.floor(jd * 1000);
                }
                if (cur <= 0 && jw.getPosition) {
                  var jp = jw.getPosition();
                  if (jp && isFinite(jp) && jp > 0) cur = Math.floor(jp * 1000);
                }
                if (jw.getState) {
                  var st = String(jw.getState() || '').toLowerCase();
                  if (st === 'buffering') buffering = true;
                  if (!v) playing = (st === 'playing');
                }
              } catch(e) {}
            }
            var now = Date.now();
            var stalledSec = 0;
            if (playing && (buffering || (cur === lastTimeMs && cur > 0))) {
              if (!stallSince) stallSince = now;
              stalledSec = Math.floor((now - stallSince) / 1000);
              if (stalledSec >= 2) buffering = true;
              if (stalledSec >= 7 && stallNudgeLevel === 0) {
                stallNudgeLevel = 1;
                try {
                  if (jw && jw.play) jw.play(true);
                  else if (v) { var pr1 = v.play(); if (pr1 && pr1.catch) pr1.catch(function(){}); }
                } catch(e) {}
              } else if (stalledSec >= 12 && stallNudgeLevel === 1) {
                stallNudgeLevel = 2;
                try {
                  if (v && isFinite(v.currentTime)) {
                    v.currentTime = v.currentTime + 0.1;
                    var pr2 = v.play(); if (pr2 && pr2.catch) pr2.catch(function(){});
                  } else if (jw && jw.seek && cur > 0) {
                    jw.seek((cur / 1000) + 0.1);
                  }
                } catch(e) {}
              }
            } else {
              stallSince = 0;
              stallNudgeLevel = 0;
            }
            lastTimeMs = cur;
            return {
              __mirunema: 'state',
              found: true,
              playing: playing,
              buffering: buffering,
              stalledSec: stalledSec,
              timeMs: cur,
              durMs: dur,
              rate: rate,
              ready: (v && (v.readyState || 0) >= 1) || dur > 0 || cur > 0 || playing
            };
          }

          var lastQualJson = '';
          window.__mQualRef = null;
          function findHlsInstance() {
            try {
              if (window.hls && window.hls.levels && window.hls.levels.length) return window.hls;
              if (window.HlsPlayer && window.HlsPlayer.levels && window.HlsPlayer.levels.length) return window.HlsPlayer;
              if (window.hlsInstance && window.hlsInstance.levels && window.hlsInstance.levels.length) return window.hlsInstance;
              var keys = Object.keys(window);
              for (var i = 0; i < keys.length; i++) {
                var k = keys[i];
                if (k.indexOf('webkit') === 0 || k.indexOf('__') === 0) continue;
                try {
                  var obj = window[k];
                  if (obj && typeof obj === 'object' && obj.levels && Array.isArray(obj.levels) && obj.levels.length && typeof obj.currentLevel === 'number') {
                    return obj;
                  }
                } catch(e) {}
              }
            } catch(e) {}
            return null;
          }
          function readQualities() {
            // 1. JWPlayer (CAST / HYDRAX / Anime embeds)
            var jw = getJw();
            if (jw && jw.getQualityLevels) {
              try {
                var lvls = jw.getQualityLevels() || [];
                if (lvls.length > 1) {
                  var cur = jw.getCurrentQuality ? jw.getCurrentQuality() : 0;
                  window.__mQualRef = { kind: 'jw', obj: jw };
                  return JSON.stringify({
                    current: cur,
                    levels: lvls.map(function(l, i) { return { index: i, label: l.label || ('Level ' + i) }; })
                  });
                }
              } catch(e) {}
            }
            // 2. HLS.js (P2P / VideoNode / Abyss / HYDRAX / DesuStream)
            var h = findHlsInstance();
            if (h) {
              window.__mQualRef = { kind: 'hls', obj: h };
              return JSON.stringify({
                current: (typeof h.currentLevel === 'number') ? h.currentLevel : -1,
                levels: [{ index: -1, label: 'Auto' }].concat(h.levels.map(function(l, i) {
                  var lbl = l.name || (l.height ? (l.height + 'p') : (l.bitrate ? Math.round(l.bitrate / 1000) + 'k' : ('Level ' + i)));
                  return { index: i, label: lbl };
                }))
              });
            }
            // 3. Video.js qualityLevels plugin
            try {
              if (window.videojs && window.videojs.getPlayers) {
                var ps = window.videojs.getPlayers();
                var pids = Object.keys(ps || {});
                for (var pi = 0; pi < pids.length; pi++) {
                  var vp = ps[pids[pi]];
                  if (vp && vp.qualityLevels) {
                    var ql = vp.qualityLevels();
                    if (ql && ql.length > 1) {
                      var items = [{ index: -1, label: 'Auto' }];
                      var curIdx = -1;
                      for (var qi = 0; qi < ql.length; qi++) {
                        var lv = ql[qi];
                        items.push({ index: qi, label: lv.height ? (lv.height + 'p') : ('Level ' + qi) });
                      }
                      window.__mQualRef = { kind: 'vjs', obj: ql };
                      return JSON.stringify({ current: curIdx, levels: items });
                    }
                  }
                }
              }
            } catch(e) {}
            // 4. DOM quality buttons/selects (common in HYDRAX/abyss & custom P2P players)
            try {
              var els = document.querySelectorAll('select option, [data-quality], [data-resolution], button.jw-settings-content-item, .quality-item');
              var found = [];
              var seenLbl = {};
              for (var ei = 0; ei < els.length; ei++) {
                var el = els[ei];
                var txt = (el.getAttribute('data-quality') || el.getAttribute('data-resolution') || el.textContent || '').trim();
                if (!/^(?:auto|source|hd|fhd|sd|4k|\d{3,4}p)$/i.test(txt)) continue;
                var key = txt.toLowerCase();
                if (seenLbl[key]) continue;
                seenLbl[key] = true;
                found.push({ el: el, label: txt });
              }
              if (found.length > 1) {
                window.__mQualRef = { kind: 'dom', items: found };
                return JSON.stringify({
                  current: 0,
                  levels: found.map(function(x, i) { return { index: i, label: x.label }; })
                });
              }
            } catch(e) {}
            return '';
          }
          function applyQuality(idx) {
            var n = Number(idx);
            var ref = window.__mQualRef;
            try {
              if (ref && ref.kind === 'jw' && ref.obj && ref.obj.setCurrentQuality) {
                ref.obj.setCurrentQuality(n); return true;
              }
              if (ref && ref.kind === 'hls' && ref.obj) {
                ref.obj.currentLevel = n;
                if (n >= 0) ref.obj.nextLevel = n;
                return true;
              }
              if (ref && ref.kind === 'vjs' && ref.obj) {
                for (var i = 0; i < ref.obj.length; i++) {
                  ref.obj[i].enabled = (n < 0 || i === n);
                }
                return true;
              }
              if (ref && ref.kind === 'dom' && ref.items && ref.items[n]) {
                var el = ref.items[n].el;
                if (el.tagName === 'OPTION' && el.parentElement) {
                  el.parentElement.value = el.value;
                  el.parentElement.dispatchEvent(new Event('change', { bubbles: true }));
                } else if (el.click) {
                  el.click();
                }
                return true;
              }
            } catch(e) {}
            var jw = getJw();
            if (jw && jw.setCurrentQuality) { try { jw.setCurrentQuality(n); return true; } catch(e) {} }
            var h = findHlsInstance();
            if (h) { try { h.currentLevel = n; return true; } catch(e) {} }
            return false;
          }
          function pushState() {
            try {
              var s = readState();
              if (window.parent && window.parent !== window) {
                window.parent.postMessage(s, '*');
                var q = readQualities();
                if (q && q !== lastQualJson) {
                  lastQualJson = q;
                  window.parent.postMessage({ __mirunema: 'qualities', data: q }, '*');
                }
              }
            } catch(e) {}
          }

          var autoDone = false;
          var autoTries = 0;
          function tryAutoStart() {
            if (autoDone) return;
            try { dismissResumeDialogs(document); } catch(e) {}
            try { detectAndRetryPlayerError(document); } catch(e) {}
            var v = pickVideo(document);
            if (v && !v.paused && !v.ended && (v.currentTime || 0) > 0) {
              autoDone = true;
              return;
            }
            var jw = getJw();
            if (jw && jw.play) {
              try { jw.play(true); } catch(e) {}
            }
            try { clickCenterPlay(document); } catch(e) {}
            v = pickVideo(document);
            if (v && (v.currentSrc || v.src || v.readyState > 0) && (v.paused || v.ended)) {
              try {
                var pr = v.play();
                if (pr && pr.catch) pr.catch(function(){});
              } catch(e) {}
            }
          }

          var autoTimer = setInterval(function() {
            if (autoDone || autoTries >= 24) { clearInterval(autoTimer); return; }
            autoTries++;
            tryAutoStart();
          }, 550);

          setInterval(pushState, 350);

          window.addEventListener('message', function(e) {
            var d = e && e.data;
            if (!d || !d.__mirunemaCmd) return;
            var cmd = d.__mirunemaCmd;
            try {
              if (cmd === 'autoStart') {
                tryAutoStart();
              } else if (cmd === 'togglePlay') {
                autoDone = true;
                var jw = getJw();
                var handled = false;
                if (jw && jw.getState) {
                  var st = String(jw.getState() || '').toLowerCase();
                  if (st === 'playing' || st === 'buffering') { if (jw.pause) jw.pause(true); }
                  else { if (jw.play) jw.play(true); }
                  handled = true;
                }
                if (!handled) {
                  var v = pickVideo(document);
                  if (v) {
                    if (v.paused || v.ended) { var p = v.play(); if (p && p.catch) p.catch(function(){}); }
                    else { v.pause(); }
                  }
                }
                setTimeout(pushState, 40);
              } else if (cmd === 'seekDelta' || cmd === 'seekExact') {
                var v = pickVideo(document);
                if (v) {
                  var wasPlaying = !v.paused && !v.ended;
                  var cur = (v.currentTime && isFinite(v.currentTime)) ? v.currentTime : 0;
                  var target = (cmd === 'seekDelta') ? Math.max(0, cur + Number(d.a1 || 0)) : Math.max(0, Number(d.a1 || 0));
                  if (v.duration && isFinite(v.duration) && v.duration > 1) {
                    target = Math.min(target, Math.max(0, v.duration - 1));
                  }
                  var preserve = (cmd === 'seekDelta') ? true : (d.a2 !== false);
                  var doSeek = function() {
                    try {
                      var t = target;
                      if (v.duration && isFinite(v.duration) && v.duration > 1) {
                        t = Math.min(t, Math.max(0, v.duration - 1));
                      }
                      v.currentTime = t;
                      var jwSeek = getJw();
                      if (jwSeek && jwSeek.seek) { try { jwSeek.seek(t); } catch(err) {} }
                    } catch(err) {}
                  };
                  if ((v.readyState || 0) >= 1 && v.duration && isFinite(v.duration) && v.duration > 1) {
                    doSeek();
                  } else {
                    doSeek();
                    v.addEventListener('loadedmetadata', doSeek, { once: true });
                    v.addEventListener('canplay', doSeek, { once: true });
                  }
                  if (preserve && wasPlaying) {
                    var resume = function() {
                      try { var pr = v.play(); if (pr && pr.catch) pr.catch(function(){}); } catch(err) {}
                    };
                    resume();
                    v.addEventListener('seeked', resume, { once: true });
                  }
                }
                setTimeout(pushState, 40);
              } else if (cmd === 'setRate') {
                var rate = Number(d.a1 || 1);
                var v = pickVideo(document);
                if (v) v.playbackRate = rate;
                var jw = getJw();
                if (jw && jw.setPlaybackRate) jw.setPlaybackRate(rate);
              } else if (cmd === 'hideControls') {
                window.__mCtrlHidden = true;
                var head = document.head || document.documentElement;
                if (head && !document.getElementById('mirunema-hide-ctrl')) {
                  var st = document.createElement('style');
                  st.id = 'mirunema-hide-ctrl';
                  st.textContent = '$HIDE_WEB_CONTROLS_CSS';
                  head.appendChild(st);
                }
                var vs = document.querySelectorAll ? document.querySelectorAll('video') : [];
                for (var j = 0; j < vs.length; j++) {
                  vs[j].controls = false;
                  vs[j].removeAttribute('controls');
                }
              } else if (cmd === 'showControls') {
                window.__mCtrlHidden = false;
                var el = document.getElementById('mirunema-hide-ctrl');
                if (el) el.remove();
              } else if (cmd === 'setQuality') {
                applyQuality(d.a1);
              } else if (cmd === 'setResumePref') {
                window.__mPreferRestart = !!d.a1;
                dismissResumeDialogs(document);
              } else if (cmd === 'forceFullscreen') {
                var v = pickVideo(document);
                if (v) {
                  if (v.requestFullscreen) v.requestFullscreen();
                  else if (v.webkitRequestFullscreen) v.webkitRequestFullscreen();
                  else if (v.webkitEnterFullscreen) v.webkitEnterFullscreen();
                }
              }
            } catch(err) {}
          });
        })();
    """
}
