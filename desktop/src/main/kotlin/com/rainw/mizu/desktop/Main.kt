@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.rainw.mizu.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowDecoration
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.rainw.mizu.desktop.data.AppPaths
import com.rainw.mizu.desktop.data.CloseBehavior
import com.rainw.mizu.desktop.ui.DesktopApp
import com.rainw.mizu.desktop.ui.DesktopState
import com.rainw.mizu.desktop.ui.TextInputFocusTracker
import com.rainw.mizu.desktop.ui.NativeWindowFrame
import com.rainw.mizu.desktop.ui.PlayerShortcutAction
import com.rainw.mizu.desktop.ui.PlayerShortcutFeedback
import com.rainw.mizu.desktop.ui.applyFullscreenWindowAppearance
import com.rainw.mizu.desktop.ui.applyRoundedWindowCorners
import com.rainw.mizu.desktop.ui.WindowsAppIdentity
import com.sun.jna.Library
import com.sun.jna.Native
import kotlinx.coroutines.delay
import java.awt.Dimension
import java.awt.Frame
import java.awt.Rectangle
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.StandardOpenOption
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.swing.SwingUtilities

private interface FocusApi : Library {
    fun ShowWindow(hWnd: Long, nCmdShow: Int): Int
    fun SetForegroundWindow(hWnd: Long): Int
    fun BringWindowToTop(hWnd: Long): Int
    fun AllowSetForegroundWindow(dwProcessId: Long): Int
}

private val focusApi: FocusApi? by lazy {
    runCatching { Native.load("user32", FocusApi::class.java) }.getOrNull()
}

private const val INSTANCE_LOCK_FILE = "instance.lock"
private const val INSTANCE_PORT_FILE = "instance.port"

private fun startActivationServer(onActivate: () -> Unit): ServerSocket? {
    val socket = runCatching {
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    }.getOrNull() ?: return null
    val portFile = File(AppPaths.dataDir, INSTANCE_PORT_FILE)
    runCatching {
        portFile.writeText("${socket.localPort}\n${ProcessHandle.current().pid()}\n")
    }
    Thread({
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            client.use { conn ->
                runCatching {
                    conn.soTimeout = 1000
                    val line = conn.getInputStream().bufferedReader().readLine()
                    if (line?.trim() == "show") onActivate()
                }
            }
        }
    }, "Mizu-SingleInstance").apply {
        isDaemon = true
        start()
    }
    return socket
}

private fun activateRunningInstance() {
    val portFile = File(AppPaths.dataDir, INSTANCE_PORT_FILE)
    val deadline = System.currentTimeMillis() + 3000L
    while (System.currentTimeMillis() < deadline) {
        val lines = runCatching { portFile.readLines() }.getOrNull()
        val port = lines?.getOrNull(0)?.trim()?.toIntOrNull()
        val pid = lines?.getOrNull(1)?.trim()?.toLongOrNull()
        if (port != null && port > 0) {
            if (pid != null && pid > 0L) {
                runCatching { focusApi?.AllowSetForegroundWindow(pid) }
            }
            val ok = runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 500)
                    socket.getOutputStream().write("show\n".toByteArray(Charsets.UTF_8))
                    socket.getOutputStream().flush()
                }
                true
            }.getOrDefault(false)
            if (ok) return
        }
        runCatching { Thread.sleep(100) }
    }
}

private fun focusMainWindow(window: ComposeWindow) {
    runCatching {
        if ((window.extendedState and Frame.ICONIFIED) != 0) {
            window.extendedState = window.extendedState and Frame.ICONIFIED.inv()
        }
        window.isVisible = true
        window.toFront()
        window.requestFocus()
        if (System.getProperty("os.name", "").startsWith("Windows")) {
            val handle = window.windowHandle
            if (handle != 0L) {
                focusApi?.let { api ->
                    api.ShowWindow(handle, 9) // SW_RESTORE
                    api.BringWindowToTop(handle)
                    api.SetForegroundWindow(handle)
                }
            }
            window.repaint()
        }
    }
}

fun main() {
    // 必须在创建任何窗口之前设置显式 AUMID，否则 Windows 媒体浮层显示“未知应用”
    WindowsAppIdentity.apply()
    // 单实例：已有进程在运行时把激活请求发给它并退出，避免出现多个主窗口
    val clientChannel = runCatching {
        FileChannel.open(
            File(AppPaths.dataDir, INSTANCE_LOCK_FILE).toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE
        )
    }.getOrNull()
    val lock: FileLock? = try {
        clientChannel?.tryLock()
    } catch (_: Throwable) {
        null
    }
    if (clientChannel == null || lock == null) {
        runCatching { clientChannel?.close() }
        activateRunningInstance()
        return
    }
    val primaryWindow = AtomicReference<ComposeWindow?>(null)
    val pendingActivate = AtomicBoolean(false)
    val activationServer = startActivationServer {
        SwingUtilities.invokeLater {
            val existing = primaryWindow.get()
            if (existing == null) {
                pendingActivate.set(true)
            } else {
                focusMainWindow(existing)
            }
        }
    }
    try {
        application {
            val state = remember { DesktopState() }
            val windowState = rememberWindowState(size = DpSize(1120.dp, 760.dp))
            // 自管全屏（不交给 Compose 的 WindowPlacement.Fullscreen）：保存进入前的窗口位置/状态，
            // 覆盖整个显示器（含任务栏区域）并关闭 DWM 圆角与边框，避免全屏时四周留缝和圆角。
            var fullscreen by remember { mutableStateOf(false) }
            val fullscreenSaved = remember { arrayOfNulls<Any>(2) }
            val toggleFullscreen: () -> Unit = {
                val win = primaryWindow.get()
                if (win != null) {
                    if (!fullscreen) {
                        val monitorBounds = runCatching { win.graphicsConfiguration?.bounds }.getOrNull()
                            ?: Rectangle(0, 0, 1920, 1080)
                        val wasMaximized = (win.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
                        // 最大化状态下进全屏：记住最大化前的普通窗口大小，
                        // 退出全屏时直接回到该大小，而不是回退到最大化状态
                        val preFullscreenBounds = if (wasMaximized) {
                            com.rainw.mizu.desktop.ui.WindowStateBridge.peekNormalBounds?.invoke()
                                ?: Rectangle(win.bounds)
                        } else {
                            Rectangle(win.bounds)
                        }
                        fullscreenSaved[0] = preFullscreenBounds
                        fullscreenSaved[1] = win.extendedState
                        // 全屏期间挂起普通边界记录，避免全屏尺寸被 WindowMaximizeController 记成普通窗口大小
                        com.rainw.mizu.desktop.ui.WindowStateBridge.boundsTrackingSuppressed = true
                        com.rainw.mizu.desktop.ui.WindowStateBridge.fullscreenActive = true
                        // 关掉 resizable：Compose 的 UndecoratedWindowResizer 缩放热区随之停用
                        win.isResizable = false
                        com.rainw.mizu.desktop.ui.NativeFrameLog.log("全屏进入 saved=$preFullscreenBounds wasMaximized=$wasMaximized monitor=$monitorBounds")
                        if (wasMaximized) {
                            win.extendedState = win.extendedState and Frame.MAXIMIZED_BOTH.inv()
                        }
                        applyFullscreenWindowAppearance(win, true)
                        com.rainw.mizu.desktop.ui.NativeWindowFrame.setResizeLocked(win.windowHandle, true)
                        win.isAlwaysOnTop = true
                        win.bounds = monitorBounds
                        win.toFront()
                        win.requestFocus()
                        fullscreen = true
                    } else {
                        applyFullscreenWindowAppearance(win, false)
                        com.rainw.mizu.desktop.ui.NativeWindowFrame.setResizeLocked(win.windowHandle, false)
                        win.isAlwaysOnTop = false
                        com.rainw.mizu.desktop.ui.WindowStateBridge.fullscreenActive = false
                        // 退出全屏一律回到普通窗口：最大化前进的全屏，回到最大化前的普通窗口大小
                        val savedBounds = fullscreenSaved[0] as? Rectangle
                        com.rainw.mizu.desktop.ui.NativeFrameLog.log("全屏退出 saved=$savedBounds current=${win.bounds}")
                        if (savedBounds != null) win.bounds = savedBounds
                        win.isResizable = true
                        win.toFront()
                        win.requestFocus()
                        com.rainw.mizu.desktop.ui.WindowStateBridge.boundsTrackingSuppressed = false
                        fullscreen = false
                    }
                }
            }
            val trayIconRef = remember { AtomicReference<NativeTrayHandle?>(null) }
            val quitApp: () -> Unit = {
                runCatching { state.player.release() }
                runCatching { trayIconRef.getAndSet(null)?.remove() }
                exitApplication()
            }
            val handleClose: (ComposeWindow?) -> Unit = { win ->
                val target = win ?: primaryWindow.get()
                if (state.settings.closeBehavior == CloseBehavior.Tray &&
                    trayIconRef.get() != null && target != null
                ) {
                    // 关闭到系统托盘：只隐藏窗口，播放与互联继续在后台运行
                    target.isVisible = false
                } else {
                    quitApp()
                }
            }
            Window(
                onCloseRequest = { handleClose(primaryWindow.get()) },
                title = "Mizu",
                icon = painterResource("mizu.png"),
                state = windowState,
                // 去掉系统标题栏，标题栏由应用自绘
                decoration = WindowDecoration.Undecorated(),
                // 空格键全局暂停 / 播放：在预览阶段拦截，避免被当前聚焦的按钮或列表项当成“选中”
                onPreviewKeyEvent = { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        event.key == Key.F11 &&
                        !event.isCtrlPressed &&
                        !event.isAltPressed &&
                        !event.isMetaPressed
                    ) {
                        toggleFullscreen()
                        true
                    } else if (event.type == KeyEventType.KeyDown &&
                        event.key == Key.Spacebar &&
                        !event.isCtrlPressed &&
                        !event.isAltPressed &&
                        !event.isMetaPressed &&
                        TextInputFocusTracker.activeCount == 0
                    ) {
                        state.player.toggle()
                        PlayerShortcutFeedback.emit(PlayerShortcutAction.Toggle)
                        true
                    } else {
                        false
                    }
                },
                onKeyEvent = { event ->
                    if (event.type != KeyEventType.KeyDown) return@Window false
                    val ctrl = event.isCtrlPressed
                    when {
                        ctrl && event.key == Key.DirectionLeft -> {
                            state.player.previous()
                            PlayerShortcutFeedback.emit(PlayerShortcutAction.Previous)
                            true
                        }
                        ctrl && event.key == Key.DirectionRight -> {
                            state.player.next()
                            PlayerShortcutFeedback.emit(PlayerShortcutAction.Next)
                            true
                        }
                        ctrl && event.key == Key.DirectionUp -> {
                            state.player.setVolume((state.player.volume + 0.01f).coerceIn(0f, 1f))
                            true
                        }
                        ctrl && event.key == Key.DirectionDown -> {
                            state.player.setVolume((state.player.volume - 0.01f).coerceIn(0f, 1f))
                            true
                        }
                        !ctrl && event.key == Key.Escape -> state.escapeHandler?.invoke() ?: false
                        else -> false
                    }
                }
            ) {
                LaunchedEffect(Unit) {
                    primaryWindow.set(window)
                    window.minimumSize = Dimension(900, 620)
                    // 补齐原生标题栏样式位并接管 WndProc，使最大化/还原/最小化/双击标题栏走 Windows 原生动画
                    var attempts = 0
                    while (!NativeWindowFrame.isInstalled(window.windowHandle) && attempts < 50) {
                        if (NativeWindowFrame.install(window.windowHandle)) break
                        delay(50)
                        attempts++
                    }
                    applyRoundedWindowCorners(window)
                    if (pendingActivate.getAndSet(false)) {
                        focusMainWindow(window)
                    }
                    trayIconRef.set(
                        NativeTrayIcon.install(
                            onShow = { focusMainWindow(window) },
                            onQuit = { SwingUtilities.invokeLater { quitApp() } }
                        )
                    )
                }
                DisposableEffect(Unit) {
                    onDispose {
                        runCatching { trayIconRef.getAndSet(null)?.remove() }
                    }
                }
                DesktopApp(
                    state,
                    window = window,
                    fullscreen = fullscreen,
                    onToggleFullscreen = toggleFullscreen,
                    onCloseWindow = { handleClose(window) }
                )
            }
        }
    } finally {
        runCatching { activationServer?.close() }
        runCatching { File(AppPaths.dataDir, INSTANCE_PORT_FILE).delete() }
        runCatching { lock.release() }
        runCatching { clientChannel?.close() }
    }
}
