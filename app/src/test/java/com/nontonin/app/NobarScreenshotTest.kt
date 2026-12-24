package com.nontonin.app

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NobarScreenshotTest {

    private val outDir: File
        get() = File(
            System.getProperty("nobar.shot.dir")
                ?: "/root/.gemini/antigravity-cli/brain/c3c4cc95-1e7e-49c9-9290-7d708d3c3796"
        ).apply { mkdirs() }

    private fun drawCinemaBackdrop(canvas: Canvas, w: Int, h: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            Color.parseColor("#2E1D16"), Color.parseColor("#0C1322"), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(105, 229, 130, 72)
        canvas.drawCircle(w * 0.34f, h * 0.42f, h * 0.42f, p)
        p.color = Color.argb(70, 229, 9, 20)
        canvas.drawCircle(w * 0.72f, h * 0.65f, h * 0.34f, p)
    }

    private fun savePng(bmp: Bitmap, fileName: String) {
        val target = File(outDir, fileName)
        FileOutputStream(target).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        println("SAVED: ${target.absolutePath} (${target.length()} bytes)")
    }

    private fun renderNobarOverlayOnPlayer(w: Int, h: Int, fileName: String, isTvLabel: String) {
        val intent = Intent().apply {
            putExtra("title", "The Signal Returns")
            putExtra("mediaTitle", "DARK HORIZON")
            putExtra("isSeries", true)
            putExtra("seasonKey", "2")
            putExtra("episodeNo", 3)
            putExtra("episodeIndex", 2)
            putStringArrayListExtra("episodeUrls", arrayListOf("/1", "/2", "/3"))
            putStringArrayListExtra("episodeTitles", arrayListOf("Ep 1", "Ep 2", "The Signal Returns"))
            putIntegerArrayListExtra("episodeNumbers", arrayListOf(1, 2, 3))
            putStringArrayListExtra("serverNames", arrayListOf("P2P", "CAST"))
            putStringArrayListExtra("serverUrls", arrayListOf("https://example.com/1", "https://example.com/2"))
            putStringArrayListExtra("serverReferers", arrayListOf("https://example.com/", "https://example.com/"))
        }
        val act = Robolectric.buildActivity(PlayerActivity::class.java, intent).create().get()

        val rootField = PlayerActivity::class.java.getDeclaredField("root").apply { isAccessible = true }
        val root = rootField.get(act) as FrameLayout

        val osdField = PlayerActivity::class.java.getDeclaredField("osdOverlay").apply { isAccessible = true }
        val osd = osdField.get(act) as FrameLayout
        osd.visibility = View.VISIBLE
        osd.alpha = 1f

        val sbField = PlayerActivity::class.java.getDeclaredField("osdSeekBar").apply { isAccessible = true }
        (sbField.get(act) as SeekBar).apply {
            max = 2700000
            progress = 1104000
            secondaryProgress = 1850000
        }
        val timeField = PlayerActivity::class.java.getDeclaredField("osdTimeView").apply { isAccessible = true }
        (timeField.get(act) as TextView).text = "18:24 / 45:00"

        // Instantiate real NobarPlayerOverlay with realistic demo state (without live WS flicker)
        val overlay = NobarPlayerOverlay(
            activity = act,
            root = root,
            code = "9WFMWR",
            myName = "Raka",
            myClientId = "demo-host",
            initialIsHost = true,
            onApplyRemoteSync = { _, _, _, _, _, _, _ -> },
            onStatusPill = {},
            onLeaveRoom = {}
        )
        // Close real socket attempt immediately, then inject sample connected state
        val sessField = NobarPlayerOverlay::class.java.getDeclaredField("session").apply { isAccessible = true }
        (sessField.get(overlay) as NobarSession).close()

        NobarPlayerOverlay::class.java.getDeclaredField("isConnected").apply { isAccessible = true }.setBoolean(overlay, true)
        NobarPlayerOverlay::class.java.getDeclaredField("controlMode").apply { isAccessible = true }.set(overlay, NobarClient.MODE_HOST)
        NobarPlayerOverlay::class.java.getDeclaredField("members").apply { isAccessible = true }.set(
            overlay,
            listOf(
                NobarMember("demo-host", "Raka", true),
                NobarMember("g1", "Dinda", false),
                NobarMember("g2", "Bima", false)
            )
        )
        @Suppress("UNCHECKED_CAST")
        val chatList = NobarPlayerOverlay::class.java.getDeclaredField("chatMessages").apply { isAccessible = true }
            .get(overlay) as MutableList<NobarChatMessage>
        chatList.addAll(
            listOf(
                NobarChatMessage("1", "demo-host", "Raka", true, "Udah pada siap?", 1L),
                NobarChatMessage("2", "g1", "Dinda", false, "Gas! Audio aman 🔥", 2L),
                NobarChatMessage("3", "g2", "Bima", false, "Adegan ini keren banget woy", 3L),
                NobarChatMessage("4", "demo-host", "Raka", true, "Tunggu menit 19 ada plot twist!", 4L)
            )
        )
        NobarPlayerOverlay::class.java.getDeclaredMethod("refreshUi").apply { isAccessible = true }.invoke(overlay)
        NobarPlayerOverlay::class.java.getDeclaredMethod("renderChat").apply { isAccessible = true }.invoke(overlay)
        overlay.openDrawer()

        // Add floating emoji previews onto the real emojiLayer
        val emojiLayer = NobarPlayerOverlay::class.java.getDeclaredField("emojiLayer").apply { isAccessible = true }
            .get(overlay) as FrameLayout
        listOf(
            Triple("🔥", (w * 0.56f).toInt(), (h * 0.28f).toInt()),
            Triple("😮", (w * 0.62f).toInt(), (h * 0.44f).toInt()),
            Triple("❤️", (w * 0.50f).toInt(), (h * 0.56f).toInt())
        ).forEach { (em, x, y) ->
            emojiLayer.addView(TextView(act).apply {
                text = em
                textSize = 30f
                alpha = 0.92f
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.START
                ).apply {
                    leftMargin = x
                    topMargin = y
                }
            })
        }

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawCinemaBackdrop(canvas, w, h)

        osd.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        osd.layout(0, 0, w, h)
        osd.draw(canvas)

        val backdrop = NobarPlayerOverlay::class.java.getDeclaredField("drawerBackdrop").apply { isAccessible = true }.get(overlay) as View
        val drawer = NobarPlayerOverlay::class.java.getDeclaredField("drawer").apply { isAccessible = true }.get(overlay) as LinearLayout
        val pill = NobarPlayerOverlay::class.java.getDeclaredField("pillBtn").apply { isAccessible = true }.get(overlay) as LinearLayout

        val container = FrameLayout(act).apply {
            (emojiLayer.parent as? ViewGroup)?.removeView(emojiLayer)
            (backdrop.parent as? ViewGroup)?.removeView(backdrop)
            (pill.parent as? ViewGroup)?.removeView(pill)
            (drawer.parent as? ViewGroup)?.removeView(drawer)
            addView(emojiLayer)
            addView(backdrop)
            addView(pill)
            addView(drawer)
        }
        container.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        container.layout(0, 0, w, h)
        container.draw(canvas)

        // Subtle platform watermark corner for comparison clarity
        val wm = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(170, 255, 255, 255)
            textSize = 18f
        }
        canvas.drawText(isTvLabel, 24f, h - 18f, wm)

        savePng(bmp, fileName)
    }

    private fun captureShownDialog(w: Int, h: Int, fileName: String, drawBg: Boolean = true) {
        val dlg: Dialog = ShadowDialog.getLatestDialog()
            ?: error("No dialog shown for $fileName")
        val content = dlg.window?.decorView ?: error("No decorView")
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        if (drawBg) drawCinemaBackdrop(canvas, w, h)
        content.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        content.layout(0, 0, w, h)
        content.draw(canvas)
        savePng(bmp, fileName)
        dlg.dismiss()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w1280dp-h720dp-land-television-mdpi")
    fun captureTvPlayerAndCreateDialog() {
        renderNobarOverlayOnPlayer(1280, 720, "nobar_tv_player.png", "Android TV · 1280×720")

        val act = Robolectric.buildActivity(MainActivity::class.java).create().get()
        NobarDialog.showHubDialog(act, initialTab = 0)
        captureShownDialog(1280, 720, "nobar_tv_create.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w844dp-h390dp-land-mdpi")
    fun captureMobilePlayerLandscape() {
        renderNobarOverlayOnPlayer(844, 390, "nobar_mobile_player.png", "Android Mobile · 844×390")
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp-port-mdpi")
    fun captureMobileJoinDialog() {
        val act = Robolectric.buildActivity(MainActivity::class.java).create().get()
        NobarDialog.showHubDialog(act, initialTab = 1)
        captureShownDialog(412, 915, "nobar_mobile_join.png")

        // Verify Lobby dialog populates immediately on frame 1 (NEVER blank!)
        val mgr = NobarLobbyManager
        NobarLobbyManager::class.java.getDeclaredField("code").apply { isAccessible = true }.set(mgr, "SUVUFS")
        NobarLobbyManager::class.java.getDeclaredField("myName").apply { isAccessible = true }.set(mgr, "Sera")
        NobarLobbyManager::class.java.getDeclaredField("myClientId").apply { isAccessible = true }.set(mgr, "host-1")
        NobarLobbyManager::class.java.getDeclaredField("hostId").apply { isAccessible = true }.set(mgr, "host-1")
        NobarLobbyManager::class.java.getDeclaredField("connected").apply { isAccessible = true }.setBoolean(mgr, true)
        NobarLobbyManager::class.java.getDeclaredField("members").apply { isAccessible = true }.set(
            mgr,
            listOf(NobarMember("host-1", "Sera", true), NobarMember("g1", "Dinda", false))
        )
        NobarLobbyManager::class.java.getDeclaredField("chat").apply { isAccessible = true }.set(
            mgr,
            listOf(NobarChatMessage("c1", "host-1", "Sera", true, "Pilih film apa nih?", 1L))
        )
        val dummySession = NobarSession("SUVUFS", "Sera", "host-1", object : NobarListener {})
        NobarLobbyManager::class.java.getDeclaredField("session").apply { isAccessible = true }.set(mgr, dummySession)
        NobarDialog.showLobbyDialog(act)
        captureShownDialog(412, 915, "nobar_lobby_fixed.png")
        NobarLobbyManager.leave()
    }
}
