package com.nontonin.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-mdpi")
class KotlinUiScreenshotTest {

    private fun makePoster(title: String, c1: String, c2: String, w: Int = 280, h: Int = 420): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.parseColor(c1), Color.parseColor(c2), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        // Subtle glow
        p.shader = null
        p.color = Color.argb(60, 255, 220, 180)
        c.drawCircle(w * 0.72f, h * 0.25f, w * 0.55f, p)
        // Bottom fade
        p.shader = LinearGradient(0f, h * 0.55f, 0f, h.toFloat(), Color.TRANSPARENT, Color.argb(230, 0, 0, 0), Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.55f, w.toFloat(), h.toFloat(), p)
        // Title hint
        p.shader = null
        p.color = Color.WHITE
        p.textSize = 24f
        p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        c.drawText(title.take(14), 18f, h - 38f, p)
        return bmp
    }

    private fun makeBackdrop(c1: String, c2: String, w: Int = 1280, h: Int = 720): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.parseColor(c1), Color.parseColor(c2), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(110, 232, 165, 92)
        c.drawCircle(w * 0.74f, h * 0.36f, h * 0.62f, p)
        // Cinematic silhouette
        p.color = Color.argb(200, 18, 14, 16)
        c.drawCircle(w * 0.69f, h * 0.26f, 44f, p)
        c.drawRoundRect(w * 0.61f, h * 0.31f, w * 0.78f, h * 1.05f, 90f, 90f, p)
        return bmp
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedPosterCache(map: Map<String, Bitmap>) {
        val field = PosterLoader::class.java.getDeclaredField("memCache")
        field.isAccessible = true
        val cache = field.get(PosterLoader) as LruCache<String, Bitmap>
        for ((k, v) in map) {
            cache.put(k, v)
        }
    }

    private fun renderViewToPng(view: View, w: Int, h: Int, path: String) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        view.draw(canvas)
        FileOutputStream(File(path)).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    @Test
    fun captureNativeUi() {
        val prefix = System.getProperty("snap.prefix") ?: "kt_before"
        val items = listOf(
            MovieItem("DUNE: AWAKENING", "/dune", "mock://dune", "8.4", "2026", "4K", "148m", false),
            MovieItem("SHADOW PROTOCOL", "/shadow", "mock://shadow", "8.1", "2026", "HD", "122m", false),
            MovieItem("MIDNIGHT TOKYO", "/tokyo", "mock://tokyo", "7.9", "2025", "BLURAY", "114m", false),
            MovieItem("SILENT ECHO", "/echo", "mock://echo", "7.7", "2026", "WEBDL", "105m", false),
            MovieItem("CRIMSON REIGN", "/crimson", "mock://crimson", "8.2", "2025", "HD", "130m", false),
            MovieItem("THE LAST VOYAGE", "/voyage", "mock://voyage", "7.8", "2026", "4K", "126m", false),
            MovieItem("NEBULA DRIFT", "/nebula", "mock://nebula", "8.0", "2025", "HD", "118m", false)
        )
        val series = listOf(
            MovieItem("DARK HORIZON", "/dark", "mock://dark", "8.6", "2026", "4K", "2 Seasons", true),
            MovieItem("GLASS EMPIRE", "/glass", "mock://glass", "8.3", "2025", "HD", "1 Season", true),
            MovieItem("ZERO SIGNAL", "/zero", "mock://zero", "7.9", "2026", "WEBDL", "3 Seasons", true),
            MovieItem("VELVET NIGHT", "/velvet", "mock://velvet", "8.0", "2025", "HD", "1 Season", true),
            MovieItem("IRON ASH", "/iron", "mock://iron", "8.1", "2026", "4K", "2 Seasons", true)
        )
        val history = listOf(
            WatchRecord("/dark", "DARK HORIZON", "mock://dark", true, 1104000L, 2700000L, "2", 3, "The Signal Returns", "/ep/s2e3", 0, System.currentTimeMillis()),
            WatchRecord("/dune", "DUNE: AWAKENING", "mock://dune", false, 2400000L, 8880000L, "", 0, "", "", 0, System.currentTimeMillis() - 1000),
            WatchRecord("/shadow", "SHADOW PROTOCOL", "mock://shadow", false, 3100000L, 7320000L, "", 0, "", "", 0, System.currentTimeMillis() - 2000)
        )

        val artMap = mutableMapOf<String, Bitmap>(
            "mock://dune" to makePoster("DUNE", "#5B3418", "#160F0A"),
            "mock://shadow" to makePoster("SHADOW", "#1E2B42", "#0D111A"),
            "mock://tokyo" to makePoster("TOKYO", "#5A193A", "#120A14"),
            "mock://echo" to makePoster("ECHO", "#253145", "#0E1218"),
            "mock://crimson" to makePoster("CRIMSON", "#6B1618", "#19080A"),
            "mock://voyage" to makePoster("VOYAGE", "#4A3A30", "#14100E"),
            "mock://nebula" to makePoster("NEBULA", "#0F4B52", "#07181B"),
            "mock://dark" to makePoster("DARK", "#1F2A3F", "#090B10"),
            "mock://glass" to makePoster("GLASS", "#3A2D4F", "#120D1A"),
            "mock://zero" to makePoster("ZERO", "#2B3D32", "#0D1410"),
            "mock://velvet" to makePoster("VELVET", "#521E2F", "#140A0E"),
            "mock://iron" to makePoster("IRON", "#424248", "#141418"),
            "bd:mock://bd_dune" to makeBackdrop("#2D2118", "#0E0C0B"),
            "bd:mock://bd_shadow" to makeBackdrop("#162336", "#0A0C12"),
            "bd:mock://bd_dark" to makeBackdrop("#182130", "#090B10")
        )
        seedPosterCache(artMap)

        val controller = Robolectric.buildActivity(MainActivity::class.java).create().start().resume()
        val act = controller.get()

        // Invoke renderHome directly with mock HomeBundle
        val bundleCls = Class.forName("com.nontonin.app.MainActivity\$HomeBundle")
        val bundleCtor = bundleCls.getDeclaredConstructor(
            List::class.java, List::class.java, List::class.java,
            List::class.java, List::class.java, List::class.java, String::class.java
        )
        bundleCtor.isAccessible = true
        val bundle = bundleCtor.newInstance(items, items, items, series, series, history, "")

        val hbField = MainActivity::class.java.getDeclaredField("homeBundle")
        hbField.isAccessible = true
        hbField.set(act, bundle)

        val renderHome = MainActivity::class.java.getDeclaredMethod("renderHome", bundleCls, Boolean::class.javaPrimitiveType)
        renderHome.isAccessible = true
        renderHome.invoke(act, bundle, true)
        act.dismissIntroSplashNow()

        // Force entrance animations visible at t=0ms for static Robolectric screenshot capture
        val hostField = MainActivity::class.java.getDeclaredField("contentHost")
        hostField.isAccessible = true
        val host = hostField.get(act) as android.view.ViewGroup
        for (i in 0 until host.childCount) {
            host.getChildAt(i).animate().cancel()
            host.getChildAt(i).alpha = 1f
            host.getChildAt(i).translationY = 0f
        }

        val rootField = MainActivity::class.java.getDeclaredField("rootFrame")
        rootField.isAccessible = true
        val root = rootField.get(act) as FrameLayout

        val scrollField = MainActivity::class.java.getDeclaredField("mainScroll")
        scrollField.isAccessible = true
        val scroll = scrollField.get(act) as ScrollView

        // 1. Top Hero screenshot
        renderViewToPng(root, 1280, 720, "/tmp/${prefix}_top.png")

        // 2. Scrolled down to Top 10 + Spotlight Banner
        scroll.scrollTo(0, 820)
        renderViewToPng(root, 1280, 720, "/tmp/${prefix}_top10.png")

        // 3. Further down to Spotlight Banner
        scroll.scrollTo(0, 1180)
        renderViewToPng(root, 1280, 720, "/tmp/${prefix}_spotlight.png")

        println("SAVED: /tmp/${prefix}_top.png, /tmp/${prefix}_top10.png, /tmp/${prefix}_spotlight.png")
    }
}
