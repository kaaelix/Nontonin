package com.nontonin.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.widget.FrameLayout
import android.widget.SeekBar
import android.widget.TextView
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
class PlayerOsdScreenshotTest {
    @Test
    fun captureNetflixPlayerOsd() {
        val intent = Intent().apply {
            putExtra("title", "The Signal Returns")
            putExtra("mediaTitle", "DARK HORIZON")
            putExtra("isSeries", true)
            putExtra("seasonKey", "2")
            putExtra("episodeNo", 3)
            putExtra("episodeIndex", 2)
            putStringArrayListExtra("episodeUrls", arrayListOf("/1", "/2", "/3", "/4"))
            putStringArrayListExtra("episodeTitles", arrayListOf("Ep 1", "Ep 2", "The Signal Returns", "Ep 4"))
            putIntegerArrayListExtra("episodeNumbers", arrayListOf(1, 2, 3, 4))
            putStringArrayListExtra("serverNames", arrayListOf("P2P", "CAST"))
            putStringArrayListExtra("serverUrls", arrayListOf("https://example.com/1", "https://example.com/2"))
            putStringArrayListExtra("serverReferers", arrayListOf("https://example.com/", "https://example.com/"))
        }
        val ctrl = Robolectric.buildActivity(PlayerActivity::class.java, intent).create()
        val act = ctrl.get()

        val osdField = PlayerActivity::class.java.getDeclaredField("osdOverlay")
        osdField.isAccessible = true
        val osd = osdField.get(act) as FrameLayout
        osd.visibility = View.VISIBLE
        osd.alpha = 1f

        val sbField = PlayerActivity::class.java.getDeclaredField("osdSeekBar")
        sbField.isAccessible = true
        val sb = sbField.get(act) as SeekBar
        sb.max = 2700000
        sb.progress = 1104000
        sb.secondaryProgress = 1850000

        val timeField = PlayerActivity::class.java.getDeclaredField("osdTimeView")
        timeField.isAccessible = true
        (timeField.get(act) as TextView).text = "18:24 / 45:00"

        val w = 1280
        val h = 720
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        // Simulated cinema frame backdrop
        val p = Paint()
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.parseColor("#2A1F18"), Color.parseColor("#0E1420"), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(95, 220, 150, 80)
        canvas.drawCircle(w * 0.52f, h * 0.42f, 260f, p)

        osd.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        osd.layout(0, 0, w, h)
        osd.draw(canvas)

        FileOutputStream(File("/tmp/kt_player_osd.png")).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        println("SAVED: /tmp/kt_player_osd.png")
    }
}
