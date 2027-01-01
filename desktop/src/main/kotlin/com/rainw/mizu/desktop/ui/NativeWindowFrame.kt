package com.rainw.mizu.desktop.ui

import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.win32.StdCallLibrary

/**
 * 桌面端无边框窗口的原生样式补丁。
 *
 * Windows 只有在窗口带有 WS_CAPTION / WS_THICKFRAME / WS_MINIMIZEBOX / WS_MAXIMIZEBOX
 * 这些标题栏样式位时，DWM 才会播放系统原生的最大化、还原、最小化动画（QQ、VS Code 等
 * 自定义标题栏窗口都是这么做的）。这里在窗口创建后把这些样式补回去，再用 WndProc 子类化：
 * - WM_NCCALCSIZE 返回 0：让客户区铺满整个窗口，系统不绘制原生标题栏和边框；
 * - WM_GETMINMAXINFO：把最大化范围限制在当前显示器的可用工作区（扣除任务栏），
 *   避免无边框窗口最大化后盖住任务栏变成全屏；
 * - WM_NCHITTEST：全屏 / 最大化时强制返回 HTCLIENT，连 Compose 的 SunAwtCanvas 子窗口
 *   一起接管，彻底屏蔽屏幕四边的缩放热区；标题栏拖动和双击最大化交给自绘标题栏处理。
 *
 * 仅 Windows 生效；非 Windows 或安装失败时返回 false，由上层回退到手动边界动画。
 */
/**
 * 窗口行为诊断日志（%APPDATA%\Mizu\frame.log）：
 * 记录窗口过程拦截、最大化/全屏状态与边界恢复，用于排查贴边缩放、全屏往返等问题。
 */
object NativeFrameLog {
    private val lock = Any()

    fun log(msg: String) {
        try {
            val appData = System.getenv("APPDATA") ?: return
            val dir = java.nio.file.Path.of(appData, "Mizu")
            java.nio.file.Files.createDirectories(dir)
            val stamp = java.time.LocalTime.now().toString().take(8)
            synchronized(lock) {
                java.nio.file.Files.writeString(
                    dir.resolve("frame.log"),
                    "$stamp $msg\n",
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND
                )
            }
        } catch (_: Throwable) {
        }
    }
}

object NativeWindowFrame {
    private const val GWL_STYLE = -16
    private const val GWLP_WNDPROC = -4
    private const val WS_CAPTION = 0x00C00000
    private const val WS_SYSMENU = 0x00080000
    private const val WS_THICKFRAME = 0x00040000
    private const val WS_MINIMIZEBOX = 0x00020000
    private const val WS_MAXIMIZEBOX = 0x00010000
    private const val WM_GETMINMAXINFO = 0x0024
    private const val WM_NCCALCSIZE = 0x0083
    private const val WM_NCHITTEST = 0x0084
    private const val WM_SETCURSOR = 0x0020
    private const val HTCLIENT = 1
    private const val HTLEFT = 10
    private const val HTBORDER = 18
    private const val WM_SYSKEYDOWN = 0x0104
    private const val WM_SYSKEYUP = 0x0105
    private const val WM_SYSCOMMAND = 0x0112
    private const val VK_MENU = 0x12
    private const val SC_KEYMENU = 0xF100
    private const val MONITOR_DEFAULTTONEAREST = 2
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOACTIVATE = 0x0010
    private const val SWP_FRAMECHANGED = 0x0020
    private const val DWMWA_TRANSITIONS_FORCEDISABLED = 3

    private interface ChildEnumCallback : StdCallLibrary.StdCallCallback {
        fun callback(hWnd: Long, lParam: Pointer): Int
    }

    private interface FrameWinApi : Library {
        fun GetWindowLongPtrW(hWnd: Long, nIndex: Int): Long
        fun SetWindowLongPtrW(hWnd: Long, nIndex: Int, newValue: Long): Long
        fun CallWindowProcW(previous: Long, hWnd: Long, msg: Int, wParam: Long, lParam: Long): Long
        fun DefWindowProcW(hWnd: Long, msg: Int, wParam: Long, lParam: Long): Long
        fun SetWindowPos(
            hWnd: Long,
            insertAfter: Long,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            flags: Int
        ): Int

        fun MonitorFromWindow(hWnd: Long, flags: Int): Long
        fun GetMonitorInfoW(hMonitor: Long, lpmi: Pointer): Int
        fun IsZoomed(hWnd: Long): Int
        fun EnumChildWindows(hWnd: Long, lpEnumFunc: ChildEnumCallback, lParam: Pointer): Int
        fun LoadCursorW(hInstance: Long, lpCursorName: Long): Long
        fun SetCursor(hCursor: Long): Long
    }

    private interface WndProcCallback : StdCallLibrary.StdCallCallback {
        fun callback(hWnd: Long, msg: Int, wParam: Long, lParam: Long): Long
    }

    private interface DwmApi : Library {
        fun DwmSetWindowAttribute(hWnd: Long, dwAttribute: Int, pvAttribute: Pointer, cbAttribute: Int): Int
    }

    private val api: FrameWinApi? by lazy {
        if (!isWindows()) return@lazy null
        runCatching { Native.load("user32", FrameWinApi::class.java) }.getOrNull()
    }

    private val dwmApi: DwmApi? by lazy {
        if (!isWindows()) return@lazy null
        runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
    }

    /** 临时禁用/恢复该窗口的 DWM 过渡动画（取消最大化时直接切换，不播放还原动画） */
    fun setTransitionsDisabled(hwnd: Long, disabled: Boolean) {
        if (hwnd == 0L) return
        val dwm = dwmApi ?: return
        runCatching {
            val value = Memory(4)
            value.setInt(0, if (disabled) 1 else 0)
            dwm.DwmSetWindowAttribute(hwnd, DWMWA_TRANSITIONS_FORCEDISABLED, value, 4)
        }
    }

    private var installedHwnd = 0L
    private var originalProc = 0L
    /** 全屏时锁定边框缩放命中测试（最大化由 IsZoomed 自动判断） */
    @Volatile
    private var resizeLocked = false

    /** 全屏期间的边框抑制请求（与最大化抑制取或，避免 AWT 异步事件与全屏开关互相覆盖） */
    @Volatile
    private var fullscreenLock = false

    /** 最大化期间的边框抑制请求（由 WindowStateListener 维护） */
    @Volatile
    private var maximizedSuppressed = false

    /** 两种抑制合并后的实际样式状态 */
    @Volatile
    private var thickFrameRemoved = false
    private var callbackAddress = 0L
    /** 系统箭头光标句柄（懒加载，供 WM_SETCURSOR 拦截使用） */
    @Volatile
    private var arrowCursor = 0L
    /** 子窗口原始 WndProc 与回调强引用，防止 GC 后原生崩溃 */
    private val childOriginals = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val childCallbacks = java.util.concurrent.CopyOnWriteArrayList<Pair<ChildEnumCallback, WndProcCallback>>()
    private val hookLock = Any()

    private var hitTestLogCount = 0
    private var setCursorLogCount = 0

    private fun isWindows(): Boolean {
        return System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
    }

    private val windowProc = object : WndProcCallback {
        override fun callback(hWnd: Long, msg: Int, wParam: Long, lParam: Long): Long {
            val winApi = api
            try {
                // 拦截单独按下的 Alt：无边框窗口补了 WS_SYSMENU 后，Alt 会触发系统菜单循环，
                // 鼠标移动全被菜单循环吃掉，导致所有悬停效果消失直到下一次点击才恢复。
                // 只吞掉 Alt 本身，Alt+F4 等组合键仍然交给系统处理。
                if (msg == WM_SYSKEYDOWN || msg == WM_SYSKEYUP) {
                    if ((wParam and 0xFFL).toInt() == VK_MENU) return 0L
                }
                if (msg == WM_SYSCOMMAND && (wParam.toInt() and 0xFFF0) == SC_KEYMENU) {
                    return 0L
                }
                if (msg == WM_SETCURSOR && (fullscreenLock || maximizedSuppressed || isZoomed())) {
                    // 最大化 / 全屏时贴边仍可能出现缩放光标：实测 WM_NCHITTEST 已返回 HTCLIENT
                    // 仍挡不住（Compose 的 UndecoratedWindowResizer 用 Java 层光标绕过原生命中测试）。
                    // 这里在 WM_SETCURSOR 层兜底：命中码是缩放类（HTLEFT..HTBORDER，lParam 低 16 位）
                    // 时直接固定为箭头；HTCLIENT 等其余命中码照常交给 AWT，不影响文本框的 I 形光标。
                    val hitTest = (lParam.toInt() and 0xFFFF)
                    if (setCursorLogCount < 10) {
                        setCursorLogCount++
                        NativeFrameLog.log(
                            "WM_SETCURSOR hwnd=0x${hWnd.toString(16)} under=0x${wParam.toString(16)} hitTest=$hitTest zoomed=${isZoomed()}"
                        )
                    }
                    if (winApi != null && hitTest in HTLEFT..HTBORDER) {
                        if (arrowCursor == 0L) {
                            arrowCursor = winApi.LoadCursorW(0L, 32512L) // IDC_ARROW
                        }
                        if (arrowCursor != 0L) {
                            winApi.SetCursor(arrowCursor)
                            return 1L
                        }
                    }
                }
                if (msg == WM_NCHITTEST && (resizeLocked || isZoomed())) {
                    if (hitTestLogCount < 10) {
                        hitTestLogCount++
                        NativeFrameLog.log("WM_NCHITTEST 强制 HTCLIENT hwnd=0x${hWnd.toString(16)} locked=$resizeLocked zoomed=${isZoomed()}")
                    }
                    // 全屏 / 最大化时不允许拖边框改变窗口大小：命中测试一律按客户区处理，
                    // 鼠标到边缘不再出现缩放光标，也拖不动窗口大小。
                    // Compose 的 SunAwtCanvas 子窗口也要一并处理，否则系统只问子窗口，
                    // 最大化时贴左 / 贴上边缘仍会出现原生缩放热区。
                    return HTCLIENT.toLong()
                }
                if (msg == WM_NCCALCSIZE && wParam != 0L) {
                    // 普通状态：客户区等于窗口整个矩形，不保留系统标题栏。
                    // 最大化状态：窗口矩形会被系统按不可见缩放边框向外扩一圈，
                    // 这里把客户区钳制到显示器工作区，避免内容盖住任务栏。
                    if (winApi != null && lParam != 0L && winApi.IsZoomed(installedHwnd) != 0) {
                        val work = workArea(winApi, installedHwnd)
                        if (work != null) {
                            // NCCALCSIZE_PARAMS.rgrc[0]
                            val params = Pointer(lParam)
                            params.setInt(0, work[0])
                            params.setInt(4, work[1])
                            params.setInt(8, work[2])
                            params.setInt(12, work[3])
                        }
                    }
                    return 0L
                }
                if (msg == WM_GETMINMAXINFO && lParam != 0L) {
                    // 先让 AWT 自己的窗口过程处理最小/最大尺寸约束，再覆盖最大化位置与大小
                    var result = 0L
                    val previous = previousProc(hWnd)
                    if (winApi != null && previous != 0L) {
                        result = winApi.CallWindowProcW(previous, hWnd, msg, wParam, lParam)
                    }
                    applyWorkAreaMaxInfo(winApi, installedHwnd, Pointer(lParam))
                    return result
                }
                val previous = previousProc(hWnd)
                if (winApi != null && previous != 0L) {
                    return winApi.CallWindowProcW(previous, hWnd, msg, wParam, lParam)
                }
                // 未挂钩或未知的窗口（如刚创建、尚未被扫描到的子窗口）交给系统默认处理
                if (winApi != null) {
                    return winApi.DefWindowProcW(hWnd, msg, wParam, lParam)
                }
            } catch (_: Throwable) {
                // 原生回调里不能抛出异常，失败时交给系统默认处理
            }
            return 0L
        }
    }

    private fun isZoomed(): Boolean {
        val winApi = api ?: return false
        val hwnd = installedHwnd
        return hwnd != 0L && winApi.IsZoomed(hwnd) != 0
    }

    private fun previousProc(hWnd: Long): Long {
        return if (hWnd == installedHwnd) originalProc else childOriginals[hWnd] ?: 0L
    }

    /** 返回当前窗口所在显示器的工作区以及显示器原点：[workLeft, workTop, workRight, workBottom, monitorLeft, monitorTop] */
    private fun monitorRects(winApi: FrameWinApi, hWnd: Long): IntArray? {
        val hMonitor = winApi.MonitorFromWindow(hWnd, MONITOR_DEFAULTTONEAREST)
        if (hMonitor == 0L) return null
        val monitorInfo = Memory(40)
        monitorInfo.setInt(0, 40) // MONITORINFO.cbSize
        if (winApi.GetMonitorInfoW(hMonitor, monitorInfo) == 0) return null
        return intArrayOf(
            monitorInfo.getInt(20),
            monitorInfo.getInt(24),
            monitorInfo.getInt(28),
            monitorInfo.getInt(32),
            monitorInfo.getInt(4),
            monitorInfo.getInt(8)
        )
    }

    private fun workArea(winApi: FrameWinApi, hWnd: Long): IntArray? {
        val rects = monitorRects(winApi, hWnd) ?: return null
        return intArrayOf(rects[0], rects[1], rects[2], rects[3])
    }

    private fun applyWorkAreaMaxInfo(winApi: FrameWinApi?, hWnd: Long, info: Pointer) {
        if (winApi == null) return
        val rects = monitorRects(winApi, hWnd) ?: return
        val workLeft = rects[0]
        val workTop = rects[1]
        val workRight = rects[2]
        val workBottom = rects[3]
        val monitorLeft = rects[4]
        val monitorTop = rects[5]
        // MINMAXINFO：ptMaxSize 偏移 8，ptMaxPosition 偏移 16
        info.setInt(8, workRight - workLeft)
        info.setInt(12, workBottom - workTop)
        info.setInt(16, workLeft - monitorLeft)
        info.setInt(20, workTop - monitorTop)
    }

    /** 给窗口补上原生标题栏样式位并接管消息；成功后系统最大化动画与工作区限制由 Windows 负责 */
    fun install(hwnd: Long): Boolean {
        if (hwnd == 0L) return false
        val winApi = api ?: return false
        if (installedHwnd == hwnd && originalProc != 0L) return true
        return runCatching {
            if (callbackAddress == 0L) {
                callbackAddress = Pointer.nativeValue(CallbackReference.getFunctionPointer(windowProc))
            }
            // 先挂钩 WndProc，再改样式，避免样式变化触发的消息绕过我们的客户区处理
            val oldProc = winApi.SetWindowLongPtrW(hwnd, GWLP_WNDPROC, callbackAddress)
            if (oldProc == 0L) return false
            originalProc = oldProc
            installedHwnd = hwnd
            val oldStyle = winApi.GetWindowLongPtrW(hwnd, GWL_STYLE)
            val newStyle = oldStyle or
                WS_CAPTION.toLong() or
                WS_SYSMENU.toLong() or
                WS_THICKFRAME.toLong() or
                WS_MINIMIZEBOX.toLong() or
                WS_MAXIMIZEBOX.toLong()
            if (newStyle != oldStyle) {
                winApi.SetWindowLongPtrW(hwnd, GWL_STYLE, newStyle)
            }
            winApi.SetWindowPos(
                hwnd,
                0L,
                0,
                0,
                0,
                0,
                SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED
            )
            NativeFrameLog.log(
                "install hwnd=0x${hwnd.toString(16)} oldProc=0x${oldProc.toString(16)} cb=0x${callbackAddress.toString(16)} " +
                    "procNow=0x${winApi.GetWindowLongPtrW(hwnd, GWLP_WNDPROC).toString(16)}"
            )
            hookChildren(hwnd)
            // Compose 的 SkiaLayer 子窗口可能稍晚创建，补扫几轮
            for (delay in longArrayOf(80, 250, 800, 1800)) {
                Thread({
                    try { Thread.sleep(delay) } catch (_: InterruptedException) { return@Thread }
                    if (installedHwnd == hwnd) hookChildren(hwnd)
                }, "Mizu-WindowChildScan").apply { isDaemon = true; start() }
            }
            true
        }.getOrDefault(false)
    }

    /** 给顶层窗口的所有子 HWND 挂钩，保证最大化/全屏时边缘缩放命中测试也被屏蔽 */
    private fun hookChildren(topHwnd: Long) {
        val winApi = api ?: return
        val enumProc = object : ChildEnumCallback {
            override fun callback(child: Long, lParam: Pointer): Int {
                try {
                    // 多轮补扫线程并发执行，必须串行检查+挂钩，避免两个线程都拿到
                    // 对方刚写入的 callbackAddress 当作 originalProc，形成 CallWindowProc 自递归栈溢出
                    synchronized(hookLock) {
                        if (!childOriginals.containsKey(child)) {
                            val prev = winApi.SetWindowLongPtrW(child, GWLP_WNDPROC, callbackAddress)
                            if (prev != 0L && prev != callbackAddress) {
                                childOriginals[child] = prev
                            } else if (prev == callbackAddress) {
                                // 已被本次或并发扫描挂钩过；还原为未知处理即可
                                childOriginals[child] = 0L
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // 子窗口可能正在销毁，忽略
                }
                return 1
            }
        }
        runCatching { winApi.EnumChildWindows(topHwnd, enumProc, Pointer.NULL) }
    }

    fun isInstalled(hwnd: Long): Boolean {
        return hwnd != 0L && installedHwnd == hwnd && originalProc != 0L
    }

    /** 全屏进入 / 退出时锁定或恢复边框缩放 */
    fun setResizeLocked(hwnd: Long, locked: Boolean) {
        if (hwnd != 0L && hwnd == installedHwnd) {
            resizeLocked = locked
            fullscreenLock = locked
            applyEdgeResizeSuppression(hwnd)
        }
    }

    /** 最大化状态变化时更新边框抑制请求 */
    fun setMaximized(hwnd: Long, maximized: Boolean) {
        if (hwnd == 0L || hwnd != installedHwnd) return
        maximizedSuppressed = maximized
        applyEdgeResizeSuppression(hwnd)
    }

    /**
     * 最大化 / 全屏时摘掉 WS_THICKFRAME（缩放边框样式位）：
     * 没有 THICKFRAME，DefWindowProc 不会返回任何缩放命中码，Windows 11 的
     * 「贴屏边缘拖动改窗口大小」手势也没有样式入口，双保险屏蔽边缘缩放；
     * 还原普通窗口时补回样式，恢复正常拖边缩放。
     * 全屏与最大化两条抑制请求取或：AWT 状态事件可能异步到达，先进入全屏
     * 再触发状态回调时不会把全屏期间的样式又加回来。
     */
    private fun applyEdgeResizeSuppression(hwnd: Long) {
        val winApi = api ?: return
        val suppressed = fullscreenLock || maximizedSuppressed
        if (suppressed == thickFrameRemoved) return
        runCatching {
            val style = winApi.GetWindowLongPtrW(hwnd, GWL_STYLE)
            val target = if (suppressed) {
                style and WS_THICKFRAME.inv().toLong()
            } else {
                style or WS_THICKFRAME.toLong()
            }
            if (target != style) {
                winApi.SetWindowLongPtrW(hwnd, GWL_STYLE, target)
                winApi.SetWindowPos(
                    hwnd,
                    0L,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE or SWP_NOSIZE or SWP_NOZORDER or SWP_NOACTIVATE or SWP_FRAMECHANGED
                )
            }
            thickFrameRemoved = suppressed
        }
    }
}
