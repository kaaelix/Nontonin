package com.nontonin.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
class TvFocusAuditTest {

    private fun makePoster(c1: String, c2: String): Bitmap {
        val bmp = Bitmap.createBitmap(280, 420, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint()
        p.shader = LinearGradient(0f, 0f, 280f, 420f, Color.parseColor(c1), Color.parseColor(c2), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 280f, 420f, p)
        return bmp
    }

    @Suppress("UNCHECKED_CAST")
    @Test
    fun focusNeverReordersLinearLayoutChildrenOrChangesPadding() {
        val cacheField = PosterLoader::class.java.getDeclaredField("memCache").apply { isAccessible = true }
        val cache = cacheField.get(PosterLoader) as LruCache<String, Bitmap>
        cache.put("mock://a", makePoster("#5B3418", "#160F0A"))
        cache.put("mock://b", makePoster("#1E2B42", "#0D111A"))

        val act = Robolectric.buildActivity(MainActivity::class.java).create().start().resume().get()
        val items = listOf(
            MovieItem("DUNE: AWAKENING", "/dune", "mock://a", "8.4", "2026", "4K", "148m", false),
            MovieItem("SHADOW PROTOCOL", "/shadow", "mock://b", "8.1", "2026", "HD", "122m", false)
        )
        val bundleCls = Class.forName("com.nontonin.app.MainActivity\$HomeBundle")
        val ctor = bundleCls.getDeclaredConstructor(
            List::class.java, List::class.java, List::class.java,
            List::class.java, List::class.java, List::class.java, String::class.java
        ).apply { isAccessible = true }
        val bundle = ctor.newInstance(items, items, items, items, items, emptyList<WatchRecord>(), "")
        MainActivity::class.java.getDeclaredField("homeBundle").apply { isAccessible = true }.set(act, bundle)
        MainActivity::class.java.getDeclaredMethod("renderHome", bundleCls, Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(act, bundle, false)
        act.dismissIntroSplashNow()

        // Check Hero container & focus order stability
        val hc = MainActivity::class.java.getDeclaredField("heroContainer").apply { isAccessible = true }.get(act) as FrameLayout
        val root = MainActivity::class.java.getDeclaredField("rootFrame").apply { isAccessible = true }.get(act) as FrameLayout

        // Test NetflixMotion.attachTvFocus directly inside LinearLayout
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val b1 = View(act).apply { setPadding(20, 10, 20, 10) }
        val b2 = View(act).apply { setPadding(20, 10, 20, 10) }
        val b3 = View(act).apply { setPadding(20, 10, 20, 10) }
        val normalBg1 = UiStyle.roundedBox(act, "#222228", "#00000000", 6, 0)
        val focusBg1 = UiStyle.roundedBox(act, "#33333A", "#FFFFFF", 6, 3)
        NetflixMotion.attachTvFocus(b1, normalBg1, focusBg1)
        NetflixMotion.attachTvFocus(b2, UiStyle.roundedBox(act, "#222228", "#00000000", 6, 0), UiStyle.roundedBox(act, "#33333A", "#FFFFFF", 6, 3))
        NetflixMotion.attachTvFocus(b3, UiStyle.roundedBox(act, "#222228", "#00000000", 6, 0), UiStyle.roundedBox(act, "#33333A", "#FFFFFF", 6, 3))
        row.addView(b1); row.addView(b2); row.addView(b3)
        // Simulate focusing first child -> MUST stay at index 0 with exact same padding!
        b1.onFocusChangeListener.onFocusChange(b1, true)
        assertSame("Focused child must NOT reorder inside LinearLayout!", b1, row.getChildAt(0))
        assertEquals(20, b1.paddingLeft)
        assertEquals(10, b1.paddingTop)
        assertEquals(20, b1.paddingRight)
        assertEquals(10, b1.paddingBottom)
        // Simulate moving focus to b2 without firing b1 blur -> b1 MUST still be reset to normalBg1!
        b2.onFocusChangeListener.onFocusChange(b2, true)
        assertSame("Stuck white focus ring on previous view MUST clear automatically!", normalBg1, b1.background)

        // Regression test: tab with normalBg = null (like Top Bar Home/Genres) MUST clear background to null on blur!
        val homeTab = View(act)
        val genreTab = View(act)
        val whiteRing = UiStyle.roundedBox(act, "#28FFFFFF", "#FFFFFF", 6, 2)
        NetflixMotion.attachTvFocus(homeTab, null, whiteRing)
        NetflixMotion.attachTvFocus(genreTab, null, UiStyle.roundedBox(act, "#28FFFFFF", "#FFFFFF", 6, 2))
        homeTab.onFocusChangeListener.onFocusChange(homeTab, true)
        assertSame(whiteRing, homeTab.background)
        genreTab.onFocusChangeListener.onFocusChange(genreTab, true)
        assertEquals("Home tab white background MUST clear when moving to Genres!", null, homeTab.background)
        homeTab.onFocusChangeListener.onFocusChange(homeTab, true)
        homeTab.onFocusChangeListener.onFocusChange(homeTab, false)
        assertEquals("Home tab white background MUST clear on blur!", null, homeTab.background)

        // Test focus visual screenshot of Hero + Genres + Top 10
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1280, 720)
        val bmp = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File("/tmp/kt_audit_focus.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        assertEquals(1, hc.childCount)
        println("AUDIT PASSED: no reorder, stable padding, saved /tmp/kt_audit_focus.png")
    }
}
