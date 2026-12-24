package com.nontonin.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import java.io.File

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val outDir = File("/root/.gemini/antigravity-cli/brain/c3c4cc95-1e7e-49c9-9290-7d708d3c3796").apply { mkdirs() }

    fun render(fileName: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width = 1280, height = 720, density = Density(1f)) {
            NontoninDesktopTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(Color(0xFF1B1412), Color(0xFF0B0C10))))
                ) { content() }
            }
        }
        try {
            var img = scene.render(0L)
            repeat(4) { i -> img = scene.render((i + 1) * 100_000_000L) }
            val data = img.encodeToData(EncodedImageFormat.PNG, 95) ?: error("encode failed")
            File(outDir, fileName).writeBytes(data.bytes)
            println("SAVED: $fileName")
        } finally { scene.close() }
    }

    render("update_desktop_optional.png") {
        DesktopUpdateModal(
            info = DesktopUpdater.ReleaseInfo(
                version = "2.1.0", tagName = "v2.1.0", notes = "- Menambah fitur Nobar.",
                assetName = "Nontonin-2.1.0.msi", downloadUrl = "", releasePageUrl = "",
                sizeBytes = 68_000_000L, isNewer = true, isMandatory = false
            ),
            onDismiss = {}, onExit = {}, onStartDownload = { _, _ -> }
        )
    }

    render("update_desktop_mandatory.png") {
        DesktopUpdateModal(
            info = DesktopUpdater.ReleaseInfo(
                version = "2.1.0", tagName = "v2.1.0", notes = "- Menambah fitur Nobar.",
                assetName = "Nontonin-2.1.0.msi", downloadUrl = "", releasePageUrl = "",
                sizeBytes = 68_000_000L, isNewer = true, isMandatory = true
            ),
            onDismiss = {}, onExit = {}, onStartDownload = { _, _ -> }
        )
    }
}
