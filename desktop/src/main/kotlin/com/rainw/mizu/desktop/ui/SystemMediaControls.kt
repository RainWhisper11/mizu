package com.rainw.mizu.desktop.ui

import com.rainw.mizu.desktop.data.AppPaths
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.COM.COMInvoker
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Windows 系统媒体控制（SMTC）接入。
 *
 * 桌面 Win32 窗口通过 WinRT 互操作接口 ISystemMediaTransportControlsInterop.GetForWindow
 * 取得当前窗口的 SystemMediaTransportControls，再直接调用虚表方法：
 * - 把正在播放的歌曲信息（标题 / 歌手 / 专辑）同步到系统媒体浮层；
 * - 同步播放状态（播放中 / 已暂停 / 已停止）与进度时间轴；
 * - 注册 ButtonPressed 事件，响应键盘多媒体键、耳机按键与系统媒体面板的播放控制。
 *
 * 参考 mpv/osdep/win32/smtc.cpp 与微软 SMTC 示例：
 * - 进程必须在创建窗口前设置显式 AUMID，否则系统浮层显示“未知应用”（见 [WindowsAppIdentity]）；
 * - WinRT 对象由独立 MTA 线程持有并串行调用，避免与 AWT EDT 的 COM 套间冲突；
 * - 收到按键通知的三个必要条件：注册 ButtonPressed、IsEnabled=true、对应 IsXxxEnabled=true；
 * - 元数据必须依次 ClearAll → Type=Music → 写 MusicProperties → Update 才会提交。
 *
 * 全部通过 JNA 直接调用 COM 虚表实现，不引入额外的 WinRT 依赖；非 Windows 或初始化失败时静默降级，
 * 关键 HRESULT 写入 %APPDATA%\Mizu\smtc.log 便于排查。
 */
class SystemMediaControls(
    private val hwnd: Long,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onNext: () -> Unit,
    private val onPrevious: () -> Unit,
    private val onStop: () -> Unit
) {
    private val tasks = ArrayDeque<() -> Unit>()
    private val taskLock = Object()
    private val initDone = CountDownLatch(1)
    @Volatile
    private var running = true
    @Volatile
    private var initialized = false
    @Volatile
    private var playbackLogged = false
    @Volatile
    private var timelineLogged = false

    // 以下 COM 指针只在 worker 线程访问
    private var controls: ComPtr? = null
    private var controls2: ComPtr? = null
    private var updater: ComPtr? = null
    private var timeline: ComPtr? = null
    private var mediaPlayer: ComPtr? = null
    private var buttonHandler: ButtonHandler? = null
    private var delegateRuntimeClassName: Pointer? = null
    private var mtaCookie: Pointer? = null

    val available: Boolean get() = initialized

    private val worker = Thread({ workerLoop() }, "Mizu-SMTC").apply {
        isDaemon = true
        start()
    }

    init {
        // 等初始化完成再返回，确保调用方第一次 updateMetadata / updatePlayback 时 COM 已就绪
        runCatching { initDone.await(3, TimeUnit.SECONDS) }
    }

    private fun workerLoop() {
        try {
            val hr = initializeOnWorker(hwnd)
            smtcLog("初始化完成 hwnd=$hwnd hr=0x${hr.toString(16)} available=$initialized")
        } catch (t: Throwable) {
            smtcLog("初始化异常: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            initDone.countDown()
        }
        while (running) {
            val task = synchronized(taskLock) {
                if (tasks.isEmpty()) {
                    runCatching { taskLock.wait(300) }
                    null
                } else {
                    tasks.removeFirst()
                }
            }
            if (task != null) {
                runCatching { task() }.onFailure { smtcLog("调用异常: ${it.message}") }
            }
        }
        releaseInternal()
        smtcLog("已释放")
    }

    private fun post(block: () -> Unit) {
        if (!running) return
        synchronized(taskLock) {
            tasks.addLast(block)
            taskLock.notifyAll()
        }
    }

    /**
     * 在独立 MTA 线程上激活 WinRT MediaPlayer 并取它的 SystemMediaTransportControls。
     *
     * 这条路是微软官方推荐做法，也是 C:\ncm\api-enhanced-main\main.py 用 winrt 库的做法：
     * MediaPlayer 一实例化就向系统注册媒体会话，SMTC 浮层、系统媒体键与元数据立刻可用，
     * 不需要 GetForWindow，也不依赖窗口样式。此前用 GetForWindow 拿到的裸 SMTC 会话，
     * get_MusicProperties 与 add_ButtonPressed 均返回 CO_E_NOT_SUPPORTED(0x80004021)。
     */
    private fun initializeOnWorker(hwnd: Long): Int {
        val api = winRtApi ?: run {
            smtcLog("combase 加载失败")
            return -1
        }
        // 显式增加 MTA 使用计数，保持 WinRT 运行环境直到本对象释放
        val cookieRef = PointerByReference()
        var hr = comApi?.CoIncrementMTAUsage(cookieRef) ?: -1
        smtcLog("CoIncrementMTAUsage hr=0x${hr.toString(16)}")
        mtaCookie = cookieRef.value
        val hrInit = runCatching { api.RoInitialize(1) }.getOrDefault(-1) // RO_INIT_MULTITHREADED
        smtcLog("RoInitialize hr=0x${hrInit.toString(16)}")

        val playerClassH = createHString(api, CLASS_MEDIA_PLAYER) ?: run {
            smtcLog("创建 MediaPlayer 类名 HSTRING 失败")
            return -1
        }
        val playerRef = PointerByReference()
        hr = api.RoActivateInstance(playerClassH, playerRef)
        api.WindowsDeleteString(playerClassH)
        smtcLog("RoActivateInstance(MediaPlayer) hr=0x${hr.toString(16)} hwnd=$hwnd")
        if (hr < 0) return hr
        val basePlayer = ComPtr(playerRef.value ?: return -1)
        val player2Ref = PointerByReference()
        val hrQiPlayer = basePlayer.callInt(VT_QUERY_INTERFACE, guidPtr(IID_IMEDIAPLAYER2), player2Ref)
        smtcLog("QueryInterface(IMediaPlayer2) hr=0x${hrQiPlayer.toString(16)}")
        basePlayer.release()
        if (hrQiPlayer < 0) return hrQiPlayer
        val player2 = ComPtr(player2Ref.value ?: return -1)
        mediaPlayer = player2

        val controlsRef = PointerByReference()
        hr = player2.callInt(VT_PLAYER2_GET_SMTC, controlsRef)
        checkHr("get_SystemMediaTransportControls", hr)
        if (hr < 0) return hr
        val ctrl = ComPtr(controlsRef.value ?: return -1)
        controls = ctrl

        // 三个必要条件之一：IsEnabled=true，并为每个要响应的按钮启用 IsXxxEnabled
        checkHr("put_IsEnabled", ctrl.callInt(VT_PUT_IS_ENABLED, 1))
        checkHr("put_IsPlayEnabled", ctrl.callInt(VT_PUT_IS_PLAY_ENABLED, 1))
        checkHr("put_IsStopEnabled", ctrl.callInt(VT_PUT_IS_STOP_ENABLED, 1))
        checkHr("put_IsPauseEnabled", ctrl.callInt(VT_PUT_IS_PAUSE_ENABLED, 1))
        checkHr("put_IsPreviousEnabled", ctrl.callInt(VT_PUT_IS_PREVIOUS_ENABLED, 1))
        checkHr("put_IsNextEnabled", ctrl.callInt(VT_PUT_IS_NEXT_ENABLED, 1))

        // 查询 ISystemMediaTransportControls2，用于更新时间轴
        val ctrl2Ref = PointerByReference()
        val hrQi2 = ctrl.callInt(VT_QUERY_INTERFACE, guidPtr(IID_CONTROLS2), ctrl2Ref)
        smtcLog("QueryInterface(Controls2) hr=0x${hrQi2.toString(16)}")
        if (hrQi2 >= 0) {
            ctrl2Ref.value?.let { controls2 = ComPtr(it) }
        }

        // 显示信息更新器：MusicProperties 必须在 put_Type(Music) 之后再取
        val updaterRef = PointerByReference()
        val hrUpdater = ctrl.callInt(VT_GET_DISPLAY_UPDATER, updaterRef)
        checkHr("get_DisplayUpdater", hrUpdater)
        updaterRef.value?.let { updater = ComPtr(it) }

        // 时间轴对象（通过 WinRT 激活实例创建）
        val timelineClassH = createHString(api, CLASS_TIMELINE)
        if (timelineClassH != null) {
            val timelineRef = PointerByReference()
            val hrTimeline = api.RoActivateInstance(timelineClassH, timelineRef)
            api.WindowsDeleteString(timelineClassH)
            checkHr("RoActivateInstance(Timeline)", hrTimeline)
            timelineRef.value?.let { timeline = ComPtr(it) }
        }

        // 注册 ButtonPressed 事件（强引用持有委托，避免被 GC 回收）。
        // 委托的 GetRuntimeClassName 需要一个常驻 HSTRING，避免系统读取时访问已释放内存。
        val delegateClassName = "Windows.Media.SystemMediaTransportControlsButtonPressedEventHandler"
        val classHForDelegate = createHString(api, delegateClassName)
        delegateRuntimeClassName = classHForDelegate
        val handler = ButtonHandler({ button -> handleButton(button) }, classHForDelegate)
        buttonHandler = handler
        val token = Memory(8)
        val hrEvent = ctrl.callInt(VT_ADD_BUTTON_PRESSED, handler.thisPtr, token)
        checkHr("add_ButtonPressed", hrEvent)
        if (hrEvent < 0) buttonHandler = null
        initialized = ctrl.callInt(VT_PUT_PLAYBACK_STATUS, STATUS_STOPPED) >= 0
        return 0
    }

    /** 更新系统媒体浮层显示的歌曲信息 */
    fun updateMetadata(title: String, artist: String, album: String) {
        val cleanTitle = cleanMeta(title)
        val cleanArtist = cleanMeta(artist)
        val cleanAlbum = cleanMeta(album)
        post {
            val up = updater ?: return@post
            // 与 winrt 脚本一致：先 ClearAll → Type=Music，再取 MusicProperties，最后 Update 提交
            checkHr("ClearAll", up.callInt(VT_UPDATER_CLEAR_ALL))
            checkHr("put_Type", up.callInt(VT_UPDATER_PUT_TYPE, MEDIA_PLAYBACK_TYPE_MUSIC))
            val musicRef = PointerByReference()
            val hrMusic = up.callInt(VT_UPDATER_GET_MUSIC_PROPERTIES, musicRef)
            checkHr("get_MusicProperties", hrMusic)
            val musicPtr = musicRef.value ?: return@post
            val musicProps = ComPtr(musicPtr)
            try {
                checkHr("put_Title", withHString(cleanTitle) { h -> musicProps.callInt(VT_MUSIC_PUT_TITLE, h) })
                checkHr("put_AlbumArtist", withHString(cleanArtist) { h -> musicProps.callInt(VT_MUSIC_PUT_ALBUM_ARTIST, h) })
                checkHr("put_Artist", withHString(cleanArtist) { h -> musicProps.callInt(VT_MUSIC_PUT_ARTIST, h) })
                // AlbumTitle 在 IMusicDisplayProperties2 上（基接口只有 Title/AlbumArtist/Artist）
                if (cleanAlbum.isNotEmpty()) {
                    val props2Ref = PointerByReference()
                    val hrQi = musicProps.callInt(VT_QUERY_INTERFACE, guidPtr(IID_IMUSIC_DISPLAY_PROPERTIES2), props2Ref)
                    checkHr("QI(IMusicDisplayProperties2)", hrQi)
                    props2Ref.value?.let { p2 ->
                        val musicProps2 = ComPtr(p2)
                        try {
                            checkHr("put_AlbumTitle", withHString(cleanAlbum) { h -> musicProps2.callInt(VT_MUSIC2_PUT_ALBUM_TITLE, h) })
                        } finally {
                            musicProps2.release()
                        }
                    }
                }
            } finally {
                musicProps.release()
            }
            smtcLog("Update 前: $cleanTitle / $cleanArtist / $cleanAlbum")
            checkHr("DisplayUpdater.Update", up.callInt(VT_UPDATER_UPDATE))
            smtcLog("元数据已提交: $cleanTitle / $cleanArtist / $cleanAlbum")
        }
    }

    /** WinRT HSTRING 不接受控制字符，文本过长也会导致系统浮层显示异常 */
    private fun cleanMeta(value: String): String {
        return value.map { if (it.isISOControl()) ' ' else it }.take(512).joinToString("")
    }

    /** 更新播放状态：true 播放中，false 已暂停 */
    fun updatePlayback(playing: Boolean) = post {
        val ctrl = controls ?: return@post
        val hr = ctrl.callInt(VT_PUT_PLAYBACK_STATUS, if (playing) STATUS_PLAYING else STATUS_PAUSED)
        if (hr < 0) smtcLog("put_PlaybackStatus($playing) 失败 hr=0x${hr.toString(16)}")
        else if (!playbackLogged) { playbackLogged = true; smtcLog("put_PlaybackStatus($playing) 成功") }
    }

    fun setStopped() = post {
        val ctrl = controls ?: return@post
        val hr = ctrl.callInt(VT_PUT_PLAYBACK_STATUS, STATUS_STOPPED)
        if (hr < 0) smtcLog("put_PlaybackStatus(Stopped) 失败 hr=0x${hr.toString(16)}")
    }

    /** 更新系统媒体控制里的播放进度（毫秒） */
    fun updateTimeline(positionMs: Long, durationMs: Long) = post {
        val tl = timeline ?: return@post
        val ctrl2 = controls2 ?: return@post
        val duration = durationMs.coerceAtLeast(0L) * 10_000L
        val position = positionMs.coerceIn(0L, durationMs.coerceAtLeast(0L)) * 10_000L
        tl.callInt(VT_TIMELINE_PUT_START, 0L)
        tl.callInt(VT_TIMELINE_PUT_END, duration)
        tl.callInt(VT_TIMELINE_PUT_MIN_SEEK, 0L)
        tl.callInt(VT_TIMELINE_PUT_MAX_SEEK, duration)
        tl.callInt(VT_TIMELINE_PUT_POSITION, position)
        val hr = ctrl2.callInt(VT2_UPDATE_TIMELINE, tl.pointer)
        if (hr < 0) smtcLog("UpdateTimelineProperties 失败 hr=0x${hr.toString(16)}")
        else if (!timelineLogged) { timelineLogged = true; smtcLog("UpdateTimelineProperties 首次成功") }
    }

    fun release() {
        running = false
        synchronized(taskLock) { taskLock.notifyAll() }
    }

    private fun releaseInternal() {
        runCatching { updater?.release() }
        runCatching { timeline?.release() }
        runCatching { controls2?.release() }
        runCatching { controls?.release() }
        runCatching { mediaPlayer?.release() }
        winRtApi?.let { api -> delegateRuntimeClassName?.let { runCatching { api.WindowsDeleteString(it) } } }
        updater = null
        timeline = null
        controls2 = null
        controls = null
        mediaPlayer = null
        buttonHandler = null
        delegateRuntimeClassName = null
        comApi?.CoDecrementMTAUsage(mtaCookie)
        mtaCookie = null
        initialized = false
    }

    private fun handleButton(button: Int) {
        // WinRT 事件来自系统线程，统一切回 Swing 线程操作播放器
        javax.swing.SwingUtilities.invokeLater {
            when (button) {
                BUTTON_PLAY -> onPlay()
                BUTTON_PAUSE -> onPause()
                BUTTON_STOP -> onStop()
                BUTTON_NEXT -> onNext()
                BUTTON_PREVIOUS -> onPrevious()
            }
        }
    }

    private fun checkHr(name: String, hr: Int) {
        if (hr < 0) smtcLog("$name 失败 hr=0x${hr.toString(16)}")
    }

    private fun withHString(value: String, block: (Pointer) -> Int): Int {
        val api = winRtApi ?: return -1
        val h = createHString(api, value) ?: return -1
        return try {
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
     * WinRT 委托 ITypedEventHandler 的手写 COM 对象。
     * 虚表必须包含完整 IInspectable（QI/AddRef/Release/GetIids/GetRuntimeClassName/GetTrustLevel），
     * 第 7 个槽位才是 Invoke；缺 IInspectable 槽位时系统按 IInspectable 布局调用会读到野指针。
     */
    private class ButtonHandler(
        private val onButton: (Int) -> Unit,
        runtimeClassNameH: Pointer?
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

        private interface GetIidsCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, iidCount: Pointer, iids: Pointer): Int
        }

        private interface GetRuntimeClassNameCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, value: Pointer): Int
        }

        private interface GetTrustLevelCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, trustLevel: Pointer): Int
        }

        private interface InvokeCallback : StdCallLibrary.StdCallCallback {
            fun callback(thisPtr: Pointer, sender: Pointer, args: Pointer): Int
        }

        private val queryInterface = object : QueryInterfaceCallback {
            override fun callback(thisPtr: Pointer, riid: Pointer, ppv: Pointer): Int {
                // 只承认已知接口；对任意 IID 都返回 S_OK 会让系统在调用 IMarshal 等
                // 我们没有实现的方法时读到错误函数指针，封送失败并返回 CO_E_NOT_SUPPORTED。
                val iid = formatGuid(riid)
                return if (iid in ACCEPTED_IIDS) {
                    ppv.setPointer(0, thisPtr)
                    S_OK
                } else {
                    if (logUnknownIid.compareAndSet(false, true)) smtcLog("委托 QI 未识别 IID: $iid")
                    -2147467262 // E_NOINTERFACE
                }
            }
        }
        private val addRef = object : AddRefCallback {
            override fun callback(thisPtr: Pointer): Int = 1
        }
        private val release = object : ReleaseCallback {
            override fun callback(thisPtr: Pointer): Int = 1
        }
        private val getIids = object : GetIidsCallback {
            override fun callback(thisPtr: Pointer, iidCount: Pointer, iids: Pointer): Int {
                iidCount.setInt(0, 0)
                return S_OK
            }
        }
        private val getRuntimeClassName = object : GetRuntimeClassNameCallback {
            override fun callback(thisPtr: Pointer, value: Pointer): Int {
                if (runtimeClassNameH == null) return -2147467263 // E_POINTER/E_FAIL 兜底
                value.setPointer(0, runtimeClassNameH)
                return S_OK
            }
        }
        private val getTrustLevel = object : GetTrustLevelCallback {
            override fun callback(thisPtr: Pointer, trustLevel: Pointer): Int {
                trustLevel.setInt(0, 0) // BaseTrust
                return S_OK
            }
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

        private val vtable = Memory(7L * Native.POINTER_SIZE)
        val thisPtr = Memory(Native.POINTER_SIZE.toLong())

        companion object {
            private val logUnknownIid = java.util.concurrent.atomic.AtomicBoolean(false)

            /** 16 字节内存布局的 GUID 转标准字符串 */
            private fun formatGuid(p: Pointer): String {
                val b = ByteArray(16)
                p.read(0, b, 0, 16)
                val d1 = ((b[0].toInt() and 0xFF)) or ((b[1].toInt() and 0xFF) shl 8) or
                    ((b[2].toInt() and 0xFF) shl 16) or ((b[3].toInt() and 0xFF) shl 24)
                val d2 = ((b[4].toInt() and 0xFF)) or ((b[5].toInt() and 0xFF) shl 8)
                val d3 = ((b[6].toInt() and 0xFF)) or ((b[7].toInt() and 0xFF) shl 8)
                return "%08X-%04X-%04X-%s-%s".format(
                    d1, d2, d3,
                    b.slice(8..9).joinToString("") { "%02X".format(it) },
                    b.slice(10..15).joinToString("") { "%02X".format(it) }
                )
            }

            // IUnknown / IInspectable / IAgileObject
            private const val IID_IUNKNOWN = "00000000-0000-0000-C000-000000000046"
            private const val IID_IINSPECTABLE = "AF86E2E0-B12D-4C6F-9C73-234CB2AFB6E6"
            private const val IID_IAGILEOBJECT = "94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90"
            // ITypedEventHandler<SMTC, ButtonPressedEventArgs> 的 pinterface 实例化 IID
            // （实测系统 QI 请求值；SHA-1 计算值作兜底）
            private val ACCEPTED_IIDS = setOf(
                IID_IUNKNOWN,
                IID_IINSPECTABLE,
                IID_IAGILEOBJECT,
                "0557E996-7B23-5BAE-AA81-EA0D671143A4",
                "447EC1BA-460D-5B48-848C-391DD6A1A817",
                "04F45CFC-4062-5D62-B5B8-CFC5F55EC599"
            )
        }

        init {
            vtable.setPointer(0L, CallbackReference.getFunctionPointer(queryInterface))
            vtable.setPointer(Native.POINTER_SIZE.toLong(), CallbackReference.getFunctionPointer(addRef))
            vtable.setPointer(2L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(release))
            vtable.setPointer(3L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(getIids))
            vtable.setPointer(4L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(getRuntimeClassName))
            vtable.setPointer(5L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(getTrustLevel))
            vtable.setPointer(6L * Native.POINTER_SIZE, CallbackReference.getFunctionPointer(invoke))
            thisPtr.setPointer(0L, vtable)
        }
    }

    private companion object {
        const val S_OK = 0
        const val VT_QUERY_INTERFACE = 0
        const val VT_RELEASE = 2

        // Windows.Media.Playback.MediaPlayer / IMediaPlayer2（官方推荐的自动 SMTC 会话入口）
        const val CLASS_MEDIA_PLAYER = "Windows.Media.Playback.MediaPlayer"
        const val IID_IMEDIAPLAYER2 = "3c841218-2123-4fc5-9082-2f883f77bdf5"
        const val VT_PLAYER2_GET_SMTC = 6

        // ISystemMediaTransportControls（槽位与 Windows.Media.winmd 元数据声明顺序一致）
        const val IID_CONTROLS = "99fa3ff4-1742-42a6-902e-087d41f965ec"
        const val VT_PUT_PLAYBACK_STATUS = 7
        const val VT_GET_DISPLAY_UPDATER = 8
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
        const val VT_UPDATER_CLEAR_ALL = 16
        const val VT_UPDATER_UPDATE = 17

        // IMusicDisplayProperties（基接口只有 Title/AlbumArtist/Artist）
        const val VT_MUSIC_PUT_TITLE = 7
        const val VT_MUSIC_PUT_ALBUM_ARTIST = 9
        const val VT_MUSIC_PUT_ARTIST = 11
        const val IID_IMUSIC_DISPLAY_PROPERTIES2 = "00368462-97d3-44b9-b00f-008afcefaf18"
        const val VT_MUSIC2_PUT_ALBUM_TITLE = 7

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
    }
}

/** Windows 应用身份：显式 AUMID 必须在创建任何窗口之前设置，否则 SMTC 浮层显示“未知应用” */
object WindowsAppIdentity {
    const val AUMID = "RainWhisper.Mizu.Player"

    fun apply() {
        if (!System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) return
        val hr = shellApi?.let {
            runCatching { it.SetCurrentProcessExplicitAppUserModelID(WString(AUMID)) }.getOrDefault(-1)
        } ?: -1
        smtcLog("SetCurrentProcessExplicitAppUserModelID($AUMID) hr=0x${hr.toString(16)}")
    }

    private interface ShellApi : StdCallLibrary {
        fun SetCurrentProcessExplicitAppUserModelID(appId: WString): Int
    }

    private val shellApi: ShellApi? by lazy {
        runCatching { Native.load("shell32", ShellApi::class.java) }.getOrNull()
    }
}

/** 把 SMTC 初始化与各 HRESULT 写到 %APPDATA%\Mizu\smtc.log，文件超过 32KB 时重置 */
private object SmtcLogLock

internal fun smtcLog(message: String) {
    synchronized(SmtcLogLock) {
        runCatching {
            val file = File(AppPaths.dataDir, "smtc.log")
            if (file.length() > 32 * 1024) file.writeText("")
            val time = SimpleDateFormat("MM-dd HH:mm:ss").format(Date())
            file.appendText("$time $message\n")
        }
    }
}

private interface WinRtApi : StdCallLibrary {
    fun WindowsCreateString(sourceString: WString, length: Int, string: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer): Int
    fun RoGetActivationFactory(classId: Pointer, iid: Pointer, factory: PointerByReference): Int
    fun RoActivateInstance(classId: Pointer, instance: PointerByReference): Int
    fun RoInitialize(initType: Int): Int
}

private interface ComApi : StdCallLibrary {
    fun CoIncrementMTAUsage(cookie: PointerByReference): Int
    fun CoDecrementMTAUsage(cookie: Pointer?): Int
}

private val winRtApi: WinRtApi? by lazy {
    runCatching { Native.load("combase", WinRtApi::class.java) }.getOrNull()
}

private val comApi: ComApi? by lazy {
    runCatching { Native.load("combase", ComApi::class.java) }.getOrNull()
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
