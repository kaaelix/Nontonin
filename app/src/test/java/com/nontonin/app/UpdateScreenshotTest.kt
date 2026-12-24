package com.nontonin.app

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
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
class UpdateScreenshotTest {
    private val outDir = File("/root/.gemini/antigravity-cli/brain/c3c4cc95-1e7e-49c9-9290-7d708d3c3796").apply { mkdirs() }

    private fun renderDialog(isTv: Boolean, info: AppUpdater.ReleaseInfo, fileName: String) {
        val act = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val w = act.resources.displayMetrics.widthPixels
        val h = act.resources.displayMetrics.heightPixels
        // Dismiss any splash/dialogs created during onCreate
        ShadowDialog.reset()
        AppUpdater.showUpdateDialog(act, info, isTv)
        val dlg: Dialog = ShadowDialog.getLatestDialog() ?: error("Dialog not shown")
        val content = dlg.window?.decorView ?: error("No decorView")

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            Color.parseColor("#1B1412"), Color.parseColor("#0B0C10"), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = Color.argb(180, 0, 0, 0)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)

        val dw = dlg.window?.attributes?.width ?: (w - 80)
        val wSpec = View.MeasureSpec.makeMeasureSpec(dw.coerceAtLeast(1), View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.AT_MOST)
        content.measure(wSpec, hSpec)
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
        val dx = ((w - content.measuredWidth) / 2f).coerceAtLeast(0f)
        val dy = ((h - content.measuredHeight) / 2f).coerceAtLeast(0f)
        canvas.save()
        canvas.translate(dx, dy)
        content.draw(canvas)
        canvas.restore()

        val target = File(outDir, fileName)
        FileOutputStream(target).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SAVED: ${target.absolutePath}")
        dlg.dismiss()
    }

    @Test
    @Config(qualifiers = "w1280dp-h720dp-land-xhdpi", sdk = [34])
    fun tvOptionalUpdate() {
        renderDialog(
            true,
            AppUpdater.ReleaseInfo(
                version = "2.1.0",
                tagName = "v2.1.0",
                notes = "- Menambah fitur Nobar.",
                apkName = "app-release.apk",
                downloadUrl = "https://example.com/app-release.apk",
                sizeBytes = 32_500_000L,
                isNewer = true,
                isMandatory = false
            ),
            "update_tv_optional.png"
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port-xxhdpi", sdk = [34])
    fun mobileMandatoryUpdate() {
        renderDialog(
            false,
            AppUpdater.ReleaseInfo(
                version = "2.1.0",
                tagName = "v2.1.0",
                notes = "- Menambah fitur Nobar.",
                apkName = "app-release.apk",
                downloadUrl = "https://example.com/app-release.apk",
                sizeBytes = 32_500_000L,
                isNewer = true,
                isMandatory = true
            ),
            "update_mobile_mandatory.png"
        )
    }
}
