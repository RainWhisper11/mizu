package com.rainw.mizu.desktop

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/** 托盘句柄：退出时移除托盘图标并销毁隐藏窗口 */
class NativeTrayHandle internal constructor(
    private val removeAction: () -> Unit
) {
    fun remove() = removeAction()
}

/**
 * 原生 Windows 托盘图标：
 * 用 Shell_NotifyIconW 注册自己的隐藏窗口，右键直接弹 Win32 TrackPopupMenu，
 * 中文使用系统字体，外观与系统普通右键菜单一致（不是 Win11 XAML 大菜单），也不依赖 AWT 的旧 PopupMenu。
 */
object NativeTrayIcon {

    private const val WM_DESTROY = 0x0002
    private const val WM_CLOSE = 0x0010
    private const val WM_LBUTTONUP = 0x0202
    private const val WM_LBUTTONDBLCLK = 0x0203
    private const val WM_RBUTTONUP = 0x0205
    private const val WM_APP = 0x8000
    private const val WM_TRAY = WM_APP + 1
    private const val WM_TRAY_REMOVE = WM_APP + 2
    private const val NIM_ADD = 0
    private const val NIM_DELETE = 2
    private const val NIF_MESSAGE = 0x01
    private const val NIF_ICON = 0x02
    private const val NIF_TIP = 0x04
    private const val SM_CXSMICON = 49

    @Structure.FieldOrder(
        "cbSize", "style", "lpfnWndProc", "cbClsExtra", "cbWndExtra",
        "hInstance", "hIcon", "hCursor", "hbrBackground",
        "lpszMenuName", "lpszClassName", "hIconSm"
    )
    class WNDCLASSEXW : Structure() {
        @JvmField var cbSize: Int = 0
        @JvmField var style: Int = 0
        @JvmField var lpfnWndProc: Pointer? = null
        @JvmField var cbClsExtra: Int = 0
        @JvmField var cbWndExtra: Int = 0
        @JvmField var hInstance: Pointer? = null
        @JvmField var hIcon: Pointer? = null
        @JvmField var hCursor: Pointer? = null
        @JvmField var hbrBackground: Pointer? = null
        @JvmField var lpszMenuName: WString? = null
        @JvmField var lpszClassName: WString? = null
        @JvmField var hIconSm: Pointer? = null

        init {
            cbSize = size()
        }
    }

    @Structure.FieldOrder("x", "y")
    class POINT : Structure() {
        @JvmField var x: Int = 0
        @JvmField var y: Int = 0
    }

    @Structure.FieldOrder("hWnd", "message", "wParam", "lParam", "time", "pt")
    class MSG : Structure() {
        @JvmField var hWnd: Pointer? = null
        @JvmField var message: Int = 0
        @JvmField var wParam: Long = 0
        @JvmField var lParam: Long = 0
        @JvmField var time: Int = 0
        @JvmField var pt: POINT = POINT()
    }

    @Structure.FieldOrder(
        "cbSize", "hWnd", "uID", "uFlags", "uCallbackMessage", "hIcon", "szTip"
    )
    class NOTIFYICONDATAW : Structure() {
        @JvmField var cbSize: Int = 0
        @JvmField var hWnd: Pointer? = null
        @JvmField var uID: Int = 0
        @JvmField var uFlags: Int = 0
        @JvmField var uCallbackMessage: Int = 0
        @JvmField var hIcon: Pointer? = null
        @JvmField var szTip: ByteArray = ByteArray(128)

        init {
            cbSize = size()
        }
    }

    @Structure.FieldOrder("fIcon", "xHotspot", "yHotspot", "hbmMask", "hbmColor")
    class ICONINFO : Structure() {
        @JvmField var fIcon: Int = 1
        @JvmField var xHotspot: Int = 0
        @JvmField var yHotspot: Int = 0
        @JvmField var hbmMask: Pointer? = null
        @JvmField var hbmColor: Pointer? = null
    }

    @Structure.FieldOrder(
        "biSize", "biWidth", "biHeight", "biPlanes", "biBitCount", "biCompression",
        "biSizeImage", "biXPelsPerMeter", "biYPelsPerMeter", "biClrUsed", "biClrImportant"
    )
    class BITMAPINFOHEADER : Structure() {
        @JvmField var biSize: Int = 0
        @JvmField var biWidth: Int = 0
        @JvmField var biHeight: Int = 0
        @JvmField var biPlanes: Short = 0
        @JvmField var biBitCount: Short = 0
        @JvmField var biCompression: Int = 0
        @JvmField var biSizeImage: Int = 0
        @JvmField var biXPelsPerMeter: Int = 0
        @JvmField var biYPelsPerMeter: Int = 0
        @JvmField var biClrUsed: Int = 0
        @JvmField var biClrImportant: Int = 0

        init {
            biSize = size()
        }
    }

    interface WndProc : Callback {
        fun callback(hWnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long
    }

    private interface User32Tray : Library {
        fun RegisterClassExW(lpWndClass: WNDCLASSEXW): Short
        fun CreateWindowExW(
            dwExStyle: Int,
            lpClassName: WString?,
            lpWindowName: WString?,
            dwStyle: Int,
            x: Int,
            y: Int,
            nWidth: Int,
            nHeight: Int,
            hWndParent: Pointer?,
            hMenu: Pointer?,
            hInstance: Pointer?,
            lpParam: Pointer?
        ): Pointer?

        fun DefWindowProcW(hWnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long
        fun GetMessageW(lpMsg: MSG, hWnd: Pointer?, wMsgFilterMin: Int, wMsgFilterMax: Int): Int
        fun TranslateMessage(lpMsg: MSG): Int
        fun DispatchMessageW(lpMsg: MSG): Long
        fun PostQuitMessage(nExitCode: Int)
        fun DestroyWindow(hWnd: Pointer?): Int
        fun CreatePopupMenu(): Pointer?
        fun AppendMenuW(hMenu: Pointer, uFlags: Int, uIDNewItem: Long, lpNewItem: WString): Int
        fun TrackPopupMenu(
            hMenu: Pointer,
            uFlags: Int,
            x: Int,
            y: Int,
            nReserved: Int,
            hWnd: Pointer?,
            prcRect: Pointer?
        ): Int

        fun DestroyMenu(hMenu: Pointer): Int
        fun SetForegroundWindow(hWnd: Pointer?): Int
        fun PostMessageW(hWnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Int
        fun GetDC(hWnd: Pointer?): Pointer?
        fun ReleaseDC(hWnd: Pointer?, hdc: Pointer?): Int
        fun GetCursorPos(lpPoint: POINT): Int
        fun CreateIconIndirect(piconinfo: ICONINFO): Pointer?
        fun DestroyIcon(hIcon: Pointer?): Int
        fun GetSystemMetrics(nIndex: Int): Int
    }

    private interface Kernel32Tray : Library {
        fun GetModuleHandleW(lpModuleName: WString?): Pointer?
    }

    private interface Shell32Tray : Library {
        fun Shell_NotifyIconW(dwMessage: Int, lpData: NOTIFYICONDATAW): Int
    }

    private interface Gdi32Tray : Library {
        fun CreateDIBSection(
            hdc: Pointer?,
            pbmi: BITMAPINFOHEADER,
            usage: Int,
            ppvBits: PointerByReference,
            hSection: Pointer?,
            offset: Int
        ): Pointer?

        fun CreateBitmap(
            nWidth: Int,
            nHeight: Int,
            nPlanes: Int,
            nBitCount: Int,
            lpBits: Pointer?
        ): Pointer?

        fun DeleteObject(ho: Pointer?): Int
    }

    private val user32: User32Tray? by lazy {
        runCatching { Native.load("user32", User32Tray::class.java) }.getOrNull()
    }
    private val gdi32: Gdi32Tray? by lazy {
        runCatching { Native.load("gdi32", Gdi32Tray::class.java) }.getOrNull()
    }
    private val kernel32: Kernel32Tray? by lazy {
        runCatching { Native.load("kernel32", Kernel32Tray::class.java) }.getOrNull()
    }
    private val shell32: Shell32Tray? by lazy {
        runCatching { Native.load("shell32", Shell32Tray::class.java) }.getOrNull()
    }

    private class TrayHolder(
        val user32: User32Tray,
        val hwnd: Pointer,
        val hIcon: Pointer,
        val nid: NOTIFYICONDATAW,
        val wndProc: WndProc
    ) {
        @Volatile
        var removed = false
    }

    fun install(onShow: () -> Unit, onQuit: () -> Unit): NativeTrayHandle? {
        val u32 = user32 ?: return null
        val g32 = gdi32 ?: return null
        val k32 = kernel32 ?: return null
        val s32 = shell32 ?: return null
        if (!System.getProperty("os.name", "").startsWith("Windows")) return null
        val source = loadIconSource() ?: return null
        val metricsSize = runCatching { u32.GetSystemMetrics(SM_CXSMICON) }.getOrDefault(16)
        val targetSize = metricsSize.takeIf { it in 12..64 } ?: 16
        val iconImage = runCatching { renderTrayImage(source, targetSize) }.getOrNull() ?: return null
        val hIcon = runCatching { createHIcon(u32, g32, iconImage) }.getOrNull() ?: return null

        val ready = CountDownLatch(1)
        val holderRef = AtomicReference<TrayHolder?>()
        val thread = Thread({
            var holder: TrayHolder? = null
            try {
                val wndProc = object : WndProc {
                    override fun callback(hWnd: Pointer?, msg: Int, wParam: Long, lParam: Long): Long {
                        val current = holderRef.get()
                        if (msg == WM_TRAY) {
                            val event = (lParam and 0xFFFFL).toInt()
                            when (event) {
                                WM_LBUTTONUP, WM_LBUTTONDBLCLK -> {
                                    SwingUtilities.invokeLater { onShow() }
                                }
                                WM_RBUTTONUP -> {
                                    if (current != null) {
                                        showMenu(u32, current, onShow, onQuit)
                                    }
                                }
                            }
                            return 0L
                        }
                        if (msg == WM_TRAY_REMOVE) {
                            if (current != null && !current.removed) {
                                current.removed = true
                                s32.Shell_NotifyIconW(NIM_DELETE, current.nid)
                                u32.DestroyIcon(current.hIcon)
                            }
                            u32.DestroyWindow(hWnd)
                            return 0L
                        }
                        if (msg == WM_CLOSE) {
                            u32.DestroyWindow(hWnd)
                            return 0L
                        }
                        if (msg == WM_DESTROY) {
                            u32.PostQuitMessage(0)
                            return 0L
                        }
                        return u32.DefWindowProcW(hWnd, msg, wParam, lParam)
                    }
                }
                val hInstance = k32.GetModuleHandleW(null)
                val className = WString("MizuNativeTrayWindow")
                val wc = WNDCLASSEXW().apply {
                    lpfnWndProc = CallbackReference.getFunctionPointer(wndProc)
                    this.hInstance = hInstance
                    lpszClassName = className
                }
                u32.RegisterClassExW(wc)
                val hwnd = u32.CreateWindowExW(
                    0, className, WString("MizuTray"), 0, 0, 0, 0, 0,
                    null, null, hInstance, null
                )
                if (hwnd == null) return@Thread
                val nid = NOTIFYICONDATAW().apply {
                    this.hWnd = hwnd
                    uID = 1
                    uFlags = NIF_MESSAGE or NIF_ICON or NIF_TIP
                    uCallbackMessage = WM_TRAY
                    this.hIcon = hIcon
                    writeTip("Mizu")
                }
                if (s32.Shell_NotifyIconW(NIM_ADD, nid) == 0) {
                    u32.DestroyWindow(hwnd)
                    return@Thread
                }
                holder = TrayHolder(u32, hwnd, hIcon, nid, wndProc)
                holderRef.set(holder)
                ready.countDown()
                val msg = MSG()
                while (u32.GetMessageW(msg, null, 0, 0) > 0) {
                    u32.TranslateMessage(msg)
                    u32.DispatchMessageW(msg)
                }
            } catch (_: Throwable) {
                // 初始化失败时由 ready 超时兜底
            } finally {
                ready.countDown()
                val current = holderRef.getAndSet(null)
                if (current != null && !current.removed) {
                    current.removed = true
                    runCatching { s32.Shell_NotifyIconW(NIM_DELETE, current.nid) }
                    runCatching { u32.DestroyIcon(current.hIcon) }
                }
            }
        }, "Mizu-NativeTray")
        thread.isDaemon = true
        thread.start()
        ready.await(2, TimeUnit.SECONDS)
        val holder = holderRef.get() ?: return null
        return NativeTrayHandle {
            if (!holder.removed) {
                runCatching { holder.user32.PostMessageW(holder.hwnd, WM_TRAY_REMOVE, 0L, 0L) }
            }
        }
    }

    private fun showMenu(
        u32: User32Tray,
        holder: TrayHolder,
        onShow: () -> Unit,
        onQuit: () -> Unit
    ) {
        val menu = u32.CreatePopupMenu() ?: return
        try {
            u32.AppendMenuW(menu, 0, 1L, WString("显示主窗口"))
            u32.AppendMenuW(menu, 0, 2L, WString("退出"))
            val pt = POINT()
            u32.GetCursorPos(pt)
            u32.SetForegroundWindow(holder.hwnd)
            // TPM_RETURNCMD | TPM_NONOTIFY | TPM_RIGHTBUTTON
            val cmd = u32.TrackPopupMenu(menu, 0x0100 or 0x0080 or 0x0002, pt.x, pt.y, 0, holder.hwnd, null)
            u32.PostMessageW(holder.hwnd, 0, 0L, 0L)
            when (cmd) {
                1 -> SwingUtilities.invokeLater { onShow() }
                2 -> SwingUtilities.invokeLater { onQuit() }
            }
        } finally {
            u32.DestroyMenu(menu)
        }
    }

    private fun NOTIFYICONDATAW.writeTip(text: String) {
        val bytes = text.toByteArray(Charsets.UTF_16LE)
        val max = szTip.size - 2
        val length = minOf(bytes.size, max)
        System.arraycopy(bytes, 0, szTip, 0, length)
        szTip[length] = 0
        szTip[length + 1] = 0
    }

    private fun loadIconSource(): java.awt.Image? {
        return runCatching {
            val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("mizu.png")
                ?: ClassLoader.getSystemResourceAsStream("mizu.png")
            stream?.use { ImageIO.read(it) }
        }.getOrNull()
    }

    private fun renderTrayImage(source: java.awt.Image, size: Int): BufferedImage {
        val ss = 4
        val hiSize = size * ss
        val hi = BufferedImage(hiSize, hiSize, BufferedImage.TYPE_INT_ARGB)
        val g = hi.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.drawImage(source, 0, 0, hiSize, hiSize, null)
        g.dispose()
        val hiPixels = hi.getRGB(0, 0, hiSize, hiSize, null, 0, hiSize)
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val outPixels = IntArray(size * size)
        val count = ss * ss
        for (y in 0 until size) {
            for (x in 0 until size) {
                var sumA = 0
                var sumR = 0
                var sumG = 0
                var sumB = 0
                for (dy in 0 until ss) {
                    val row = (y * ss + dy) * hiSize + x * ss
                    for (dx in 0 until ss) {
                        val p = hiPixels[row + dx]
                        val a = (p ushr 24) and 0xFF
                        sumA += a
                        sumR += ((p shr 16) and 0xFF) * a
                        sumG += ((p shr 8) and 0xFF) * a
                        sumB += (p and 0xFF) * a
                    }
                }
                val outA = (sumA + count / 2) / count
                outPixels[y * size + x] = if (outA == 0) {
                    0
                } else {
                    val outR = (sumR + sumA / 2) / sumA
                    val outG = (sumG + sumA / 2) / sumA
                    val outB = (sumB + sumA / 2) / sumA
                    (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
                }
            }
        }
        out.setRGB(0, 0, size, size, outPixels, 0, size)
        return out
    }

    private fun createHIcon(u32: User32Tray, g32: Gdi32Tray, image: BufferedImage): Pointer? {
        val w = image.width
        val h = image.height
        val hdc = u32.GetDC(null)
        val bmi = BITMAPINFOHEADER().apply {
            biWidth = w
            biHeight = -h
            biPlanes = 1
            biBitCount = 32
            biCompression = 0
        }
        val bitsRef = PointerByReference()
        val hbmColor = g32.CreateDIBSection(hdc, bmi, 0, bitsRef, null, 0)
        u32.ReleaseDC(null, hdc)
        val bits = bitsRef.value
        if (hbmColor == null || bits == null) return null
        val pixels = IntArray(w * h)
        image.getRGB(0, 0, w, h, pixels, 0, w)
        val bytes = ByteArray(w * h * 4)
        for (i in pixels.indices) {
            val p = pixels[i]
            bytes[i * 4] = (p and 0xFF).toByte()
            bytes[i * 4 + 1] = ((p shr 8) and 0xFF).toByte()
            bytes[i * 4 + 2] = ((p shr 16) and 0xFF).toByte()
            bytes[i * 4 + 3] = ((p ushr 24) and 0xFF).toByte()
        }
        bits.write(0, bytes, 0, bytes.size)
        val hbmMask = g32.CreateBitmap(w, h, 1, 1, null)
        val info = ICONINFO().apply {
            fIcon = 1
            this.hbmMask = hbmMask
            this.hbmColor = hbmColor
        }
        val hIcon = u32.CreateIconIndirect(info)
        g32.DeleteObject(hbmColor)
        if (hbmMask != null) g32.DeleteObject(hbmMask)
        return hIcon
    }
}