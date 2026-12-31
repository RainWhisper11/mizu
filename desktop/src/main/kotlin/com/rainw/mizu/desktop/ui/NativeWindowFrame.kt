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
 *   避免无边框窗口最大化后盖住任务栏变成全屏。
 *
 * 仅 Windows 生效；非 Windows 或安装失败时返回 false，由上层回退到手动边界动画。
 */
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

    private interface FrameWinApi : Library {
        fun GetWindowLongPtrW(hWnd: Long, nIndex: Int): Long
        fun SetWindowLongPtrW(hWnd: Long, nIndex: Int, newValue: Long): Long
        fun CallWindowProcW(previous: Long, hWnd: Long, msg: Int, wParam: Long, lParam: Long): Long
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
    private var callbackAddress = 0L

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
                if (msg == WM_NCCALCSIZE && wParam != 0L) {
                    // 普通状态：客户区等于窗口整个矩形，不保留系统标题栏。
                    // 最大化状态：窗口矩形会被系统按不可见缩放边框向外扩一圈，
                    // 这里把客户区钳制到显示器工作区，避免内容盖住任务栏。
                    if (winApi != null && lParam != 0L && winApi.IsZoomed(hWnd) != 0) {
                        val work = workArea(winApi, hWnd)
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
                    val previous = originalProc
                    if (winApi != null && previous != 0L) {
                        result = winApi.CallWindowProcW(previous, hWnd, msg, wParam, lParam)
                    }
                    applyWorkAreaMaxInfo(winApi, hWnd, Pointer(lParam))
                    return result
                }
                val previous = originalProc
                if (winApi != null && previous != 0L) {
                    return winApi.CallWindowProcW(previous, hWnd, msg, wParam, lParam)
                }
            } catch (_: Throwable) {
                // 原生回调里不能抛出异常，失败时交给系统默认处理
            }
            return 0L
        }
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

    /** 给窗口补上原生标题栏样式并接管消息；成功后系统最大化动画与工作区限制由 Windows 负责 */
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
            true
        }.getOrDefault(false)
    }

    fun isInstalled(hwnd: Long): Boolean {
        return hwnd != 0L && installedHwnd == hwnd && originalProc != 0L
    }
}
