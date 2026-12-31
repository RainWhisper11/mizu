package com.rainw.mizu.desktop.ui

import com.sun.jna.CallbackReference
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMInvoker
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary

/**
 * Windows 系统媒体控制（SMTC）接入。
 *
 * 桌面 Win32 窗口通过 WinRT 互操作接口 ISystemMediaTransportControlsInterop.GetForWindow
 * 取得当前窗口的 SystemMediaTransportControls，再直接调用虚表方法：
 * - 把正在播放的歌曲信息（标题 / 歌手 / 专辑）同步到系统媒体浮层；
 * - 同步播放状态（播放中 / 已暂停 / 已停止）与进度时间轴；
 * - 注册 ButtonPressed 事件，响应键盘多媒体键、耳机按键与系统媒体面板的播放控制。
 *
 * 全部通过 JNA 直接调用 COM 虚表实现，不引入额外的 WinRT 依赖；非 Windows 或初始化失败时静默降级。
 */
class SystemMediaControls(
    hwnd: Long,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onStop: () -> Unit
) {
    private var controls: ComPtr? = null
    private var controls2: ComPtr? = null
    private var updater: ComPtr? = null
    private var music: ComPtr? = null
    private var timeline: ComPtr? = null
    private var buttonHandler: ButtonHandler? = null
    private var initialized = false

    val available: Boolean get() = initialized

    init {
        if (isWindows() && hwnd != 0L) {
            runCatching { init(hwnd) }
        }
    }

    private fun init(hwnd: Long) {
        val api = winRtApi ?: return
        // 确保当前线程已初始化 WinRT；已以其它套间模式初始化时忽略失败继续调用
        winRtInitialized
        val classH = createHString(api, CLASS_SMTC) ?: return
        val factoryRef = PointerByReference()
        val hrFactory = api.RoGetActivationFactory(classH, guidPtr(IID_INTEROP), factoryRef)
        api.WindowsDeleteString(classH)
        if (hrFactory < 0) return
        val factory = ComPtr(factoryRef.value ?: return)
        try {
            val controlsRef = PointerByReference()
            val hr = factory.callInt(
                VT_INTEROP_GET_FOR_WINDOW,
                Pointer(hwnd),
                guidPtr(IID_CONTROLS),
                controlsRef
            )
            if (hr < 0) return
            val ctrl = ComPtr(controlsRef.value ?: return)
            controls = ctrl

            // 播放控制按钮全部启用
            ctrl.callInt(VT_PUT_IS_ENABLED, 1)
            ctrl.callInt(VT_PUT_IS_PLAY_ENABLED, 1)
            ctrl.callInt(VT_PUT_IS_STOP_ENABLED, 1)
            ctrl.callInt(VT_PUT_IS_PAUSE_ENABLED, 1)
            ctrl.callInt(VT_PUT_IS_PREVIOUS_ENABLED, 1)
            ctrl.callInt(VT_PUT_IS_NEXT_ENABLED, 1)

            // 查询 ISystemMediaTransportControls2，用于更新时间轴
            val ctrl2Ref = PointerByReference()
            val hrQi2 = ctrl.callInt(VT_QUERY_INTERFACE, guidPtr(IID_CONTROLS2), ctrl2Ref)
            if (hrQi2 >= 0) {
                ctrl2Ref.value?.let { controls2 = ComPtr(it) }
            }

            // 显示信息更新器
            val updaterRef = PointerByReference()
            val hrUpdater = ctrl.callInt(VT_GET_DISPLAY_UPDATER, updaterRef)
            if (hrUpdater >= 0) {
                val upPtr = updaterRef.value
                if (upPtr != null) {
                    val up = ComPtr(upPtr)
                    updater = up
                    val musicRef = PointerByReference()
                    if (up.callInt(VT_UPDATER_GET_MUSIC_PROPERTIES, musicRef) >= 0) {
                        musicRef.value?.let { music = ComPtr(it) }
                    }
                }
            }

            // 时间轴对象（通过 WinRT 激活实例创建）
            val timelineClassH = createHString(api, CLASS_TIMELINE) ?: return
            val timelineRef = PointerByReference()
            val hrTimeline = api.RoActivateInstance(timelineClassH, timelineRef)
            api.WindowsDeleteString(timelineClassH)
            if (hrTimeline >= 0) {
                timelineRef.value?.let { timeline = ComPtr(it) }
            }

            // 注册 ButtonPressed 事件
            val handler = ButtonHandler { button -> handleButton(button) }
            buttonHandler = handler
            val token = Memory(8)
            val hrEvent = ctrl.callInt(VT_ADD_BUTTON_PRESSED, handler.thisPtr, token)
            if (hrEvent < 0) {
                buttonHandler = null
            }
            initialized = true
        } finally {
            factory.release()
        }
    }

    /** 更新系统媒体浮层显示的歌曲信息 */
    fun updateMetadata(title: String, artist: String, album: String) {
        val up = updater ?: return
        val musicProps = music ?: return
        runCatching {
            up.callInt(VT_UPDATER_PUT_TYPE, MEDIA_PLAYBACK_TYPE_MUSIC)
            withHString(title) { h -> musicProps.callInt(VT_MUSIC_PUT_TITLE, h) }
            withHString(artist) { h ->
                musicProps.callInt(VT_MUSIC_PUT_ALBUM_ARTIST, h)
                musicProps.callInt(VT_MUSIC_PUT_ARTIST, h)
            }
            withHString(album) { h -> musicProps.callInt(VT_MUSIC_PUT_ALBUM_TITLE, h) }
            up.callInt(VT_UPDATER_UPDATE)
        }
    }

    /** 更新播放状态：true 播放中，false 已暂停 */
    fun updatePlayback(playing: Boolean) {
        val ctrl = controls ?: return
        runCatching {
            ctrl.callInt(VT_PUT_PLAYBACK_STATUS, if (playing) STATUS_PLAYING else STATUS_PAUSED)
        }
    }

    fun setStopped() {
        val ctrl = controls ?: return
        runCatching { ctrl.callInt(VT_PUT_PLAYBACK_STATUS, STATUS_STOPPED) }
    }

    /** 更新系统媒体控制里的播放进度（毫秒） */
    fun updateTimeline(positionMs: Long, durationMs: Long) {
        val tl = timeline ?: return
        val ctrl2 = controls2 ?: return
        runCatching {
            val duration = durationMs.coerceAtLeast(0L) * 10_000L
            val position = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)) * 10_000L
            tl.callInt(VT_TIMELINE_PUT_START, 0L)
            tl.callInt(VT_TIMELINE_PUT_END, duration)
            tl.callInt(VT_TIMELINE_PUT_MIN_SEEK, 0L)
            tl.callInt(VT_TIMELINE_PUT_MAX_SEEK, duration)
            tl.callInt(VT_TIMELINE_PUT_POSITION, position)
            ctrl2.callInt(VT2_UPDATE_TIMELINE, tl.pointer)
        }
    }

    fun release() {
        runCatching { updater?.release() }
        runCatching { music?.release() }
        runCatching { timeline?.release() }
        runCatching { controls2?.release() }
        runCatching { controls?.release() }
        updater = null
        music = null
        timeline = null
        controls2 = null
        controls = null
        buttonHandler = null
        initialized = false
    }

    private fun handleButton(button: Int) {
        when (button) {
            BUTTON_PLAY -> onPlay()
            BUTTON_PAUSE -> onPause()
            BUTTON_STOP -> onStop()
            BUTTON_NEXT -> onNext()
            BUTTON_PREVIOUS -> onPrevious()
        }
    }

    private fun withHString(value: String, block: (Pointer) -> Unit) {
        val api = winRtApi ?: return
        val h = createHString(api, value) ?: return
        try {
            block(h)
        } finally {
            api.WindowsDeleteString(h)
        }
    }

    /** 调用 COM 虚表方法的最小封装；release 才会真正调用 Release */
    private class ComPtr(ptr: Pointer) : COMInvoker() {
        init {
            pointer = ptr
        }

        fun callInt(index: Int, vararg args: Any?): Int {
            // COM 虚表方法第一个参数是 this 指针，JNA 的 COMInvoker 不会自动补，需要手动放在最前面
            val all = arrayOfNulls<Any?>(args.size + 1)
            all[0] = pointer
            System.arraycopy(args, 0, all, 1, args.size)
            return _invokeNativeInt(index, all)
        }

        fun release() {
            callInt(VT_RELEASE)
        }
    }

    /**
     * WinRT 委托 ITypedEventHandler 的手写 COM 对象：
     * 只需要实现 IUnknown 的 QueryInterface/AddRef/Release 与 Invoke 四个虚表槽位。
     */
    private class ButtonHandler(
        private val onButton: (Int) -> Unit
    ) {
        private interface QueryInterfaceCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, riid: Pointer, ppv: Pointer): Int
        }

        private interface AddRefCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer): Int
        }

        private interface ReleaseCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer): Int
        }

        private interface InvokeCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, sender: Pointer, args: Pointer): Int
        }

        private val queryInterface = object : QueryInterfaceCallback {
            override fun callback(thisPtr: Pointer, riid: Pointer, ppv: Pointer): Int {
                ppv.setPointer(0, thisPtr)
                return S_OK
            }
        }
        private val addRef = object : AddRefCallback {
            override fun callback(thisPtr: Pointer): Int = 1
        }
        private val release = object : ReleaseCallback {
            override fun callback(thisPtr: Pointer): Int = 1
        }
        private val invoke = object : InvokeCallback {
            override fun callback(thisPtr: Pointer, sender: Pointer, args: Pointer): Int {
                try {
                    if (args != null) {
                        val argsCom = ComPtr(args)
                        val buttonRef = IntByReference()
                        val hr = argsCom.callInt(VT_ARGS_GET_BUTTON, buttonRef)
                        if (hr >= 0) onButton(buttonRef.value)
                    }
                } catch (_: Throwable) {
                    // 事件回调里不能抛异常到原生线程
                }
                return S_OK
            }
        }

        private val vtable = Memory(4L * Native.POINTER_SIZE)
        val thisPtr = Memory(Native.POINTER_SIZE.toLong())

        init {
            vtable.setPointer(0L, CallbackReference.getFunctionPointer(queryInterface))
            vtable.setPointer(Native.POINTER_SIZE.toLong(), CallbackReference.getFunctionPointer(addRef))
            vtable.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(release))
            vtable.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke))
            thisPtr.setPointer(0L, vtable)
        }
    }

    private companion object {
        const val S_OK = 0
        const val VT_QUERY_INTERFACE = 0
        const val VT_RELEASE = 2

        // ISystemMediaTransportControlsInterop
        const val IID_INTEROP = "ddb0472d-c911-4a1f-86d9-dc3d71a95f5a"
        const val VT_INTEROP_GET_FOR_WINDOW = 6

        // ISystemMediaTransportControls
        const val IID_CONTROLS = "99fa3ff4-1742-42a6-902e-087d41f965ec"
        const val VT_PUT_PLAYBACK_STATUS = 7
        const val VT_GET_DISPLAY_UPDATER = 8
        // 注意：运行时实际虚表里 SoundLevel 只有 getter，IsEnabled 的 get/put 从 10/11 开始，
        // 因此后续 get/put 成对后移一位（以真机实测为准，不要按反射方法列表顺序推算）。
        const val VT_PUT_IS_ENABLED = 11
        const val VT_PUT_IS_PLAY_ENABLED = 13
        const val VT_PUT_IS_STOP_ENABLED = 15
        const val VT_PUT_IS_PAUSE_ENABLED = 17
        const val VT_PUT_IS_PREVIOUS_ENABLED = 25
        const val VT_PUT_IS_NEXT_ENABLED = 27
        const val VT_ADD_BUTTON_PRESSED = 32

        // ISystemMediaTransportControls2
        const val IID_CONTROLS2 = "ea98d2f6-7f3c-4af2-a586-72889808efb1"
        const val VT2_UPDATE_TIMELINE = 12

        // ISystemMediaTransportControlsDisplayUpdater
        const val VT_UPDATER_PUT_TYPE = 7
        const val VT_UPDATER_GET_MUSIC_PROPERTIES = 12
        const val VT_UPDATER_UPDATE = 17

        // IMusicDisplayProperties
        const val VT_MUSIC_PUT_TITLE = 7
        const val VT_MUSIC_PUT_ALBUM_ARTIST = 9
        const val VT_MUSIC_PUT_ARTIST = 11
        const val VT_MUSIC_PUT_ALBUM_TITLE = 13

        // ISystemMediaTransportControlsTimelineProperties
        const val VT_TIMELINE_PUT_START = 7
        const val VT_TIMELINE_PUT_END = 9
        const val VT_TIMELINE_PUT_MIN_SEEK = 11
        const val VT_TIMELINE_PUT_MAX_SEEK = 13
        const val VT_TIMELINE_PUT_POSITION = 15

        // ISystemMediaTransportControlsButtonPressedEventArgs
        const val VT_ARGS_GET_BUTTON = 6

        const val CLASS_SMTC = "Windows.Media.SystemMediaTransportControls"
        const val CLASS_TIMELINE = "Windows.Media.SystemMediaTransportControlsTimelineProperties"

        const val MEDIA_PLAYBACK_TYPE_MUSIC = 1
        const val STATUS_STOPPED = 2
        const val STATUS_PLAYING = 3
        const val STATUS_PAUSED = 4

        const val BUTTON_PLAY = 0
        const val BUTTON_PAUSE = 1
        const val BUTTON_STOP = 2
        const val BUTTON_NEXT = 6
        const val BUTTON_PREVIOUS = 7

        fun isWindows(): Boolean =
            System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)
    }
}

private interface WinRtApi : StdCallLibrary {
    fun WindowsCreateString(sourceString: WString, length: Int, string: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer): Int
    fun RoGetActivationFactory(classId: Pointer, iid: Pointer, factory: PointerByReference): Int
    fun RoActivateInstance(classId: Pointer, instance: PointerByReference): Int
    fun RoInitialize(initType: Int): Int
}

private val winRtApi: WinRtApi? by lazy {
    runCatching { Native.load("combase", WinRtApi::class.java) }.getOrNull()
}

private val winRtInitialized: Unit by lazy {
    runCatching { winRtApi?.RoInitialize(1) } // RO_INIT_MULTITHREADED
    Unit
}

private fun createHString(api: WinRtApi, value: String): Pointer? {
    val ref = PointerByReference()
    val hr = api.WindowsCreateString(WString(value), value.length, ref)
    return if (hr >= 0) ref.value else null
}

/** 构造 REFIID 指向的 16 字节 GUID 内存 */
private fun guidPtr(iid: String): Memory {
    val parts = iid.split("-")
    val d1 = parts[0].toLong(16).toInt()
    val d2 = parts[1].toLong(16).toInt()
    val d3 = parts[2].toLong(16).toInt()
    val rest = (parts[3] + parts[4]).chunked(2).map { it.toInt(16).toByte() }
    val memory = Memory(16)
    memory.setInt(0, d1)
    memory.setShort(4, d2.toShort())
    memory.setShort(6, d3.toShort())
    for (i in rest.indices) {
        memory.setByte(8L + i, rest[i])
    }
    return memory
}
