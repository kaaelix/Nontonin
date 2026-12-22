package com.nontonin.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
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
class DetailEpisodesScreenshotTest {
    @Suppress("UNCHECKED_CAST")
    @Test
    fun captureEpisodesList() {
        val bd = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            val p = Paint()
            p.shader = LinearGradient(0f, 0f, 1280f, 720f, Color.parseColor("#2A3B55"), Color.parseColor("#10141E"), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, 1280f, 720f, p)
            p.shader = null
            p.color = Color.argb(120, 229, 130, 80)
            c.drawCircle(920f, 260f, 280f, p)
        }
        val cacheField = PosterLoader::class.java.getDeclaredField("memCache")
        cacheField.isAccessible = true
        val cache = cacheField.get(PosterLoader) as LruCache<String, Bitmap>
        cache.put("bd:mock://ep_bd", bd)
        cache.put("mock://ep_bd", bd)

        val act = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val item = MovieItem("DARK HORIZON", "/dark", "mock://ep_bd", "8.6", "2026", "4K", "2 Seasons", true)
        val meta = TmdbMeta("mock://ep_bd", "", "Dua dekade setelah sinyal hilang, kru stasiun luar angkasa menemukan pesan baru.", "8.6")
        val dlg = NetflixDetailDialog(act, item, {}, {}, preloadedMeta = meta)
        dlg.show()

        val detail = MovieDetail(
            title = "DARK HORIZON",
            poster = "mock://ep_bd",
            synopsis = "Dua dekade setelah sinyal hilang, kru stasiun luar angkasa menemukan pesan baru.",
            tags = "Sci-Fi · Thriller · Mystery",
            details = "2026 · 2 Seasons · Sub Indo",
            isSeries = true,
            players = listOf(PlayerServer("P2P", "p2p", "https://example.com/1", ""), PlayerServer("CAST", "cast", "https://example.com/2", "")),
            seasons = mapOf(
                "1" to listOf(EpisodeItem("1", 1, "Awakening", "/s1e1")),
                "2" to listOf(
                    EpisodeItem("2", 1, "Season 2 Episode 1: Echoes", "/s2e1"),
                    EpisodeItem("2", 2, "Season 2 Episode 2: Fracture", "/s2e2"),
                    EpisodeItem("2", 3, "Season 2 Episode 3: The Signal Returns", "/s2e3"),
                    EpisodeItem("2", 4, "Season 2 Episode 4: Zero Hour", "/s2e4")
                )
            )
        )
        val rec = WatchRecord("/dark", "DARK HORIZON", "mock://ep_bd", true, 1104000L, 2700000L, "2", 3, "The Signal Returns", "/s2e3", 0, System.currentTimeMillis())

        val dField = NetflixDetailDialog::class.java.getDeclaredField("detail").apply { isAccessible = true }
        val rField = NetflixDetailDialog::class.java.getDeclaredField("resume").apply { isAccessible = true }
        val sField = NetflixDetailDialog::class.java.getDeclaredField("selectedSeason").apply { isAccessible = true }
        dField.set(dlg, detail)
        rField.set(dlg, rec)
        sField.set(dlg, "2")

        val rc = NetflixDetailDialog::class.java.getDeclaredMethod("renderCtas", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        val rb = NetflixDetailDialog::class.java.getDeclaredMethod("renderBody").apply { isAccessible = true }
        rc.invoke(dlg, false)
        rb.invoke(dlg)

        val rf = NetflixDetailDialog::class.java.getDeclaredField("rootFrame").apply { isAccessible = true }.get(dlg) as FrameLayout
        val sv = rf.getChildAt(0) as ScrollView

        val w = 820
        val h = 660
        rf.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        rf.layout(0, 0, w, h)
        sv.scrollTo(0, 560)
        val outBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        rf.draw(Canvas(outBmp))
        FileOutputStream(File("/tmp/kt_detail_episodes.png")).use { out -> outBmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        println("SAVED: /tmp/kt_detail_episodes.png")
    }
}
