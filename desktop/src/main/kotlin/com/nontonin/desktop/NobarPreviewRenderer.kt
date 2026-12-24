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
import com.nontonin.app.NobarChatMessage
import com.nontonin.app.NobarClient
import com.nontonin.app.NobarMedia
import com.nontonin.app.NobarMember
import java.io.File
import org.jetbrains.skia.EncodedImageFormat

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val outDir = File(
        args.firstOrNull() ?: "/root/.gemini/antigravity-cli/brain/c3c4cc95-1e7e-49c9-9290-7d708d3c3796"
    ).apply { mkdirs() }

    fun renderScene(fileName: String, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(width = 1360, height = 820, density = Density(1f)) {
            NontoninDesktopTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF2E1D16), Color(0xFF1A1423), Color(0xFF0C1322))
                            )
                        )
                ) {
                    content()
                }
            }
        }
        try {
            var img = scene.render(nanoTime = 0L)
            repeat(8) { step ->
                img = scene.render(nanoTime = (step + 1) * 110_000_000L)
            }
            val data = img.encodeToData(EncodedImageFormat.PNG, 95)
                ?: error("Failed to encode $fileName")
            val target = File(outDir, fileName)
            target.writeBytes(data.bytes)
            println("Saved ${target.absolutePath} (${target.length()} bytes)")
        } finally {
            scene.close()
        }
    }

    val sampleMembers = listOf(
        NobarMember("demo-host", "Raka", true),
        NobarMember("g1", "Dinda", false),
        NobarMember("g2", "Bima", false)
    )
    val sampleChat = listOf(
        NobarChatMessage("1", "demo-host", "Raka", true, "Udah pada siap?", 1L),
        NobarChatMessage("2", "g1", "Dinda", false, "Gas! Audio aman", 2L),
        NobarChatMessage("3", "g2", "Bima", false, "Adegan ini keren banget woy", 3L),
        NobarChatMessage("4", "demo-host", "Raka", true, "Tunggu menit 19 ada plot twist!", 4L)
    )
    val sampleEmojis = listOf(
        DesktopFloatingEmoji(1L, "🔥", 0.56f),
        DesktopFloatingEmoji(2L, "😮", 0.63f),
        DesktopFloatingEmoji(3L, "❤️", 0.49f)
    )

    renderScene("nobar_desktop_player.png") {
        DesktopNobarPlayerPanel(
            code = "9WFMWR",
            connected = true,
            isHost = true,
            controlMode = NobarClient.MODE_HOST,
            myClientId = "demo-host",
            members = sampleMembers,
            chat = sampleChat,
            drawerOpen = true,
            floatingEmojis = sampleEmojis,
            onToggleDrawer = {},
            onCopyCode = {},
            onToggleMode = {},
            onSendChat = {},
            onSendReaction = {},
            onLeave = {}
        )
    }

    renderScene("nobar_desktop_create.png") {
        DesktopNobarHubModal(
            initialTab = 0,
            onClose = {},
            onGroupReady = { _, _ -> }
        )
    }
}
