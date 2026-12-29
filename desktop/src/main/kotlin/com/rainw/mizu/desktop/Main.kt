@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.rainw.mizu.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.rainw.mizu.desktop.ui.DesktopApp
import com.rainw.mizu.desktop.ui.DesktopState
import com.rainw.mizu.desktop.ui.applyRoundedWindowCorners
import java.awt.Dimension

fun main() = application {
    val state = remember { DesktopState() }
    val windowState = rememberWindowState(size = DpSize(1120.dp, 760.dp))
    val closeApp: () -> Unit = {
        state.player.release()
        exitApplication()
    }
    Window(
        onCloseRequest = closeApp,
        title = "Mizu",
        icon = painterResource("mizu.png"),
        state = windowState,
        // 去掉系统标题栏，标题栏由应用自绘
        decoration = WindowDecoration.Undecorated(),
        onKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Window false
            val ctrl = event.isCtrlPressed
            when {
                ctrl && event.key == Key.DirectionLeft -> {
                    state.player.previous()
                    true
                }
                ctrl && event.key == Key.DirectionRight -> {
                    state.player.next()
                    true
                }
                ctrl && event.key == Key.DirectionUp -> {
                    state.player.setVolume(state.player.volume + 0.05f)
                    true
                }
                ctrl && event.key == Key.DirectionDown -> {
                    state.player.setVolume(state.player.volume - 0.05f)
                    true
                }
                else -> false
            }
        }
    ) {
        LaunchedEffect(Unit) {
            window.minimumSize = Dimension(900, 620)
            applyRoundedWindowCorners(window)
        }
        DesktopApp(state, window = window, onCloseWindow = closeApp)
    }
}
