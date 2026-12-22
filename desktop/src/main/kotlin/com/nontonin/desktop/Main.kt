package com.nontonin.desktop

import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.awt.Dimension
import kotlinx.coroutines.flow.MutableSharedFlow

sealed class DesktopShortcut {
    data object Escape : DesktopShortcut()
    data object FocusSearch : DesktopShortcut()
    data object HeroPrev : DesktopShortcut()
    data object HeroNext : DesktopShortcut()
    data object ToggleFullscreen : DesktopShortcut()
}

fun main() = application {
    val windowState = rememberWindowState(
        size = DpSize(1360.dp, 820.dp),
        position = WindowPosition.PlatformDefault
    )
    val shortcuts = remember { MutableSharedFlow<DesktopShortcut>(extraBufferCapacity = 8) }
    var isFullscreen by remember { mutableStateOf(false) }

    fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        windowState.placement = if (isFullscreen) WindowPlacement.Fullscreen else WindowPlacement.Floating
    }

    Window(
        onCloseRequest = ::exitApplication,
        title = "Nontonin",
        state = windowState,
        onPreviewKeyEvent = { ev ->
            if (ev.type != KeyEventType.KeyDown) return@Window false
            when {
                ev.key == Key.F11 -> {
                    toggleFullscreen()
                    true
                }
                ev.key == Key.Escape -> {
                    shortcuts.tryEmit(DesktopShortcut.Escape)
                    true
                }
                (ev.isCtrlPressed || ev.isMetaPressed) && ev.key == Key.K -> {
                    shortcuts.tryEmit(DesktopShortcut.FocusSearch)
                    true
                }
                ev.key == Key.DirectionLeft && !ev.isCtrlPressed && !ev.isMetaPressed -> {
                    shortcuts.tryEmit(DesktopShortcut.HeroPrev)
                    false
                }
                ev.key == Key.DirectionRight && !ev.isCtrlPressed && !ev.isMetaPressed -> {
                    shortcuts.tryEmit(DesktopShortcut.HeroNext)
                    false
                }
                else -> false
            }
        }
    ) {
        window.minimumSize = Dimension(1024, 640)
        window.background = java.awt.Color(0x08, 0x08, 0x0A)
        NontoninDesktopTheme {
            NontoninDesktopApp(
                shortcuts = shortcuts,
                isFullscreen = isFullscreen,
                onToggleFullscreen = ::toggleFullscreen,
                modifier = Modifier.background(DesktopColors.Bg)
            )
        }
    }
}
