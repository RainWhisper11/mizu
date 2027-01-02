package com.rainw.mizu.desktop.ui

import com.rainw.mizu.desktop.data.AppPaths
import com.sun.jna.CallbackReference
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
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
    private var mtaCookie: Pointer? = null
    /** 上一次提交的播放状态（STATUS_*），重复状态不再重复 put_PlaybackStatus，避免刷屏式 PlaybackInfoChanged */
    private var lastPlaybackStatus = -1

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
        // ClearAll 只在初始化时做一次：每首歌都 ClearAll 会让系统/读取方以为媒体被移除再重新加入
        updater?.let { up ->
            checkHr("ClearAll(初始化)", up.callInt(VT_UPDATER_CLEAR_ALL))
            checkHr("put_Type(初始化)", up.callInt(VT_UPDATER_PUT_TYPE, MEDIA_PLAYBACK_TYPE_MUSIC))
        }

        // 时间轴对象（通过 WinRT 激活实例创建）
        val timelineClassH = createHString(api, CLASS_TIMELINE)
        if (timelineClassH != null) {
            val timelineRef = PointerByReference()
            val hrTimeline = api.RoActivateInstance(timelineClassH, timelineRef)
            api.WindowsDeleteString(timelineClassH)
            checkHr("RoActivateInstance(Timeline)", hrTimeline)
            timelineRef.value?.let { timeline = ComPtr(it) }
        }

        // 注册 ButtonPressed 事件：系统媒体面板、音量浮层的上一首 / 下一首 / 播放键
        // 与键盘媒体键都会通过这个委托回调进来（强引用持有，避免被 GC 回收）
        val handler = ButtonHandler({ button -> handleButton(button) })
        buttonHandler = handler
        val token = Memory(8)
        val hrEvent = ctrl.callInt(VT_ADD_BUTTON_PRESSED, handler.thisPtr, token)
        checkHr("add_ButtonPressed", hrEvent)
        if (hrEvent < 0) buttonHandler = null
        initialized = ctrl.callInt(VT_PUT_PLAYBACK_STATUS, STATUS_STOPPED) >= 0
        if (initialized) lastPlaybackStatus = STATUS_STOPPED
        return 0
    }

    /**
     * 更新系统媒体浮层显示的歌曲信息。
     * 不再每首调用 ClearAll（只在初始化时清一次），所有字段显式覆盖（空专辑名也写），
     * 有封面文件时和元数据在同一次 Update 里提交，切歌对外只产生一次属性变更。
     */
    fun updateMetadata(title: String, artist: String, album: String, coverPath: String? = null) {
        val cleanTitle = cleanMeta(title)
        val cleanArtist = cleanMeta(artist)
        val cleanAlbum = cleanMeta(album)
        post {
            val up = updater ?: return@post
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
            } finally {
                musicProps.release()
            }
            val thumbOk = setThumbnail(up, coverPath)
            smtcLog("Update 前: $cleanTitle / $cleanArtist / $cleanAlbum")
            checkHr("DisplayUpdater.Update", up.callInt(VT_UPDATER_UPDATE))
            smtcLog("元数据已提交: $cleanTitle / $cleanArtist / $cleanAlbum")
            if (thumbOk && !coverPath.isNullOrBlank()) smtcLog("封面已提交: ${File(coverPath).name}")
        }
    }

    /** WinRT HSTRING 不接受控制字符，文本过长也会导致系统浮层显示异常 */
    private fun cleanMeta(value: String): String {
        return value.map { if (it.isISOControl()) ' ' else it }.take(512).joinToString("")
    }

    /** 更新播放状态：true 播放中，false 已暂停（状态没变时不重复提交） */
    fun updatePlayback(playing: Boolean) = post {
        val status = if (playing) STATUS_PLAYING else STATUS_PAUSED
        if (status == lastPlaybackStatus) return@post
        val ctrl = controls ?: return@post
        val hr = ctrl.callInt(VT_PUT_PLAYBACK_STATUS, status)
        if (hr < 0) {
            smtcLog("put_PlaybackStatus($playing) 失败 hr=0x${hr.toString(16)}")
        } else {
            lastPlaybackStatus = status
            if (!playbackLogged) { playbackLogged = true; smtcLog("put_PlaybackStatus($playing) 成功") }
        }
    }

    /** 更新系统媒体浮层显示的封面（异步解析完成后的二次提交；封面与元数据同时就绪时走 updateMetadata 一次提交） */
    fun updateThumbnail(coverPath: String?) = post {
        val up = updater ?: return@post
        val ok = setThumbnail(up, coverPath)
        checkHr("DisplayUpdater.Update(Thumbnail)", up.callInt(VT_UPDATER_UPDATE))
        if (ok && !coverPath.isNullOrBlank()) smtcLog("封面已提交: ${File(coverPath).name}")
    }

    /** 设置（或清空）DisplayUpdater 的缩略图属性，只改属性不调用 Update；返回 put_Thumbnail 是否成功 */
    private fun setThumbnail(up: ComPtr, coverPath: String?): Boolean {
        if (coverPath.isNullOrBlank()) {
            val hr = up.callInt(VT_UPDATER_PUT_THUMBNAIL, null)
            checkHr("put_Thumbnail(null)", hr)
            return hr >= 0
        }
        val ref = createThumbnailReference(coverPath)
        if (ref == null) {
            smtcLog("封面引用创建失败: $coverPath")
            val hr = up.callInt(VT_UPDATER_PUT_THUMBNAIL, null)
            return hr >= 0
        }
        return try {
            val hr = up.callInt(VT_UPDATER_PUT_THUMBNAIL, ref.pointer)
            checkHr("put_Thumbnail", hr)
            hr >= 0
        } finally {
            ref.release()
        }
    }

    /**
     * 本地图片文件 → IRandomAccessStreamReference（调用方负责 Release）。
     * 必须走 StorageFile.GetFileFromPathAsync + RandomAccessStreamReference.CreateFromFile：
     * 直接用 file: URI 调 CreateFromUri 虽然返回成功，但系统真正读取时会以 E_NOTIMPL 失败，
     * 媒体浮层和第三方歌词软件都拿不到封面。异步等待在 SMTC 工作线程上进行。
     */
    private fun createThumbnailReference(coverPath: String): ComPtr? {
        val file = File(coverPath)
        if (!file.isFile) return null

        // 1. StorageFile.GetFileFromPathAsync(path) → IAsyncOperation<StorageFile>
        val statics = activationFactory(CLASS_STORAGE_FILE, IID_STORAGE_FILE_STATICS) ?: run {
            smtcLog("封面: 获取 StorageFile 工厂失败")
            return null
        }
        val opRef = PointerByReference()
        val hrOp = try {
            withHString(file.absolutePath) { h ->
                statics.callInt(VT_STORAGE_FILE_GET_FILE_FROM_PATH_ASYNC, h, opRef)
            }
        } finally {
            statics.release()
        }
        checkHr("StorageFile.GetFileFromPathAsync", hrOp)
        val op = opRef.value ?: return null
        val storageFile = try {
            awaitStorageFileResult(op)
        } finally {
            ComPtr(op).release()
        }
        if (storageFile == null) {
            smtcLog("封面: StorageFile 获取失败: ${file.name}")
            return null
        }

        // 2. RandomAccessStreamReference.CreateFromFile(storageFile)
        val rasrFactory = activationFactory(CLASS_RASR, IID_RASR_STATICS)
        if (rasrFactory == null) {
            smtcLog("封面: 获取 RandomAccessStreamReference 工厂失败")
            ComPtr(storageFile).release()
            return null
        }
        val streamRef = PointerByReference()
        val hrRef = try {
            rasrFactory.callInt(VT_RASR_CREATE_FROM_FILE, storageFile, streamRef)
        } finally {
            rasrFactory.release()
            ComPtr(storageFile).release()
        }
        checkHr("RandomAccessStreamReference.CreateFromFile", hrRef)
        return streamRef.value?.let { ComPtr(it) }
    }

    /**
     * 等 IAsyncOperation<StorageFile> 完成并取结果。
     * WinRT 泛型接口的虚表在 IInspectable 的 6 个槽之后只排自身方法：
     * SetCompleted=6、Completed=7、GetResults=8；状态要 QI 到 IAsyncInfo 再读（Status=7）。
     */
    private fun awaitStorageFileResult(op: Pointer): Pointer? {
        val infoRef = PointerByReference()
        val qiHr = ComPtr(op).callInt(VT_QUERY_INTERFACE, guidPtr(IID_ASYNC_INFO), infoRef)
        if (qiHr < 0 || infoRef.value == null) {
            smtcLog("封面: QI IAsyncInfo 失败 hr=0x${qiHr.toString(16)}")
            return null
        }
        val info = ComPtr(infoRef.value!!)
        try {
            val deadline = System.currentTimeMillis() + 2000L
            var status = 0
            while (System.currentTimeMillis() < deadline) {
                val statusMem = Memory(4)
                val hr = info.callInt(VT_ASYNC_INFO_GET_STATUS, statusMem)
                if (hr < 0) {
                    smtcLog("封面: IAsyncInfo.get_Status 失败 hr=0x${hr.toString(16)}")
                    return null
                }
                status = statusMem.getInt(0)
                if (status != 0) break // 0 = Started
                Thread.sleep(5)
            }
            if (status != 1) { // 1 = Completed；Canceled / Error / 超时都算失败
                smtcLog("封面: 等待 StorageFile 失败 status=$status")
                return null
            }
            val result = PointerByReference()
            val hr = ComPtr(op).callInt(VT_ASYNC_OPERATION_GET_RESULTS, result)
            if (hr < 0 || result.value == null) {
                smtcLog("封面: GetResults 失败 hr=0x${hr.toString(16)}")
                return null
            }
            return result.value
        } finally {
            info.release()
        }
    }

    private fun activationFactory(className: String, iid: String): ComPtr? {
        val api = winRtApi ?: return null
        val classH = createHString(api, className) ?: return null
        val factoryRef = PointerByReference()
        val hr = try {
            api.RoGetActivationFactory(classH, guidPtr(iid), factoryRef)
        } finally {
            api.WindowsDeleteString(classH)
        }
        checkHr("RoGetActivationFactory($className)", hr)
        return factoryRef.value?.let { ComPtr(it) }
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
        updater = null
        timeline = null
        controls2 = null
        controls = null
        mediaPlayer = null
        buttonHandler = null
        lastPlaybackStatus = -1
        comApi?.CoDecrementMTAUsage(mtaCookie)
        mtaCookie = null
        initialized = false
    }

    private fun handleButton(button: Int) {
        smtcLog("收到系统媒体按钮: $button")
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
     *
     * WinRT 委托接口（含 ITypedEventHandler<TSender, TResult>）继承的是 IUnknown 而不是
     * IInspectable：虚表只有 QueryInterface / AddRef / Release / Invoke 四个槽位，没有
     * GetIids 等槽位。之前按 IInspectable 排了 7 个槽，系统派发按钮事件时按 IUnknown
     * 布局调用到错误槽位，触发原生访问冲突让整个进程退出。
     * 现在按真实布局实现 4 槽虚表，并只接受 IUnknown / 事件处理器 IID / IAgileObject。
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
            fun callback(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int
        }

        private val queryInterface = object : QueryInterfaceCallback {
            override fun callback(thisPtr: Pointer, riid: Pointer, ppv: Pointer): Int {
                val iid = formatGuid(riid)
                return if (iid in ACCEPTED_IIDS) {
                    referenceCount.incrementAndGet()
                    ppv.setPointer(0, thisPtr)
                    S_OK
                } else {
                    -2147467262 // E_NOINTERFACE
                }
            }
        }
        private val addRef = object : AddRefCallback {
            override fun callback(thisPtr: Pointer): Int = referenceCount.incrementAndGet()
        }
        private val release = object : ReleaseCallback {
            override fun callback(thisPtr: Pointer): Int {
                // 对象长期由 buttonHandler 持有，引用计数只维护数值、不释放内存
                val count = referenceCount.decrementAndGet()
                return count.coerceAtLeast(1)
            }
        }
        private val invoke = object : InvokeCallback {
            override fun callback(thisPtr: Pointer, sender: Pointer?, args: Pointer?): Int {
                try {
                    if (args != null) {
                        val argsCom = ComPtr(args)
                        val buttonRef = IntByReference()
                        val hr = argsCom.callInt(VT_ARGS_GET_BUTTON, buttonRef)
                        if (hr >= 0) onButton(buttonRef.value)
                    }
                } catch (t: Throwable) {
                    // 事件回调里不能抛异常到原生线程
                    smtcLog("按钮事件异常: ${t.javaClass.simpleName}: ${t.message}")
                }
                return S_OK
            }
        }

        private val vtable = Memory(4L * Native.POINTER_SIZE)
        val thisPtr = Memory(Native.POINTER_SIZE.toLong())

        companion object {
            private val referenceCount = java.util.concurrent.atomic.AtomicInteger(1)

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

            // IUnknown / IAgileObject
            private const val IID_IUNKNOWN = "00000000-0000-0000-C000-000000000046"
            private const val IID_IAGILEOBJECT = "94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90"
            // ITypedEventHandler<SystemMediaTransportControls, SystemMediaTransportControlsButtonPressedEventArgs>
            // 系统 add_ButtonPressed(QI) 时实际请求的 pinterface 实例化 IID
            private const val IID_BUTTON_PRESSED_HANDLER = "0557E996-7B23-5BAE-AA81-EA0D671143A4"
            private val ACCEPTED_IIDS = setOf(
                IID_IUNKNOWN,
                IID_IAGILEOBJECT,
                IID_BUTTON_PRESSED_HANDLER
            )
        }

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
        const val VT_UPDATER_PUT_THUMBNAIL = 11
        const val VT_UPDATER_GET_MUSIC_PROPERTIES = 12
        const val VT_UPDATER_CLEAR_ALL = 16
        const val VT_UPDATER_UPDATE = 17

        // 封面缩略图：StorageFile + RandomAccessStreamReference.CreateFromFile
        const val CLASS_STORAGE_FILE = "Windows.Storage.StorageFile"
        const val IID_STORAGE_FILE_STATICS = "5984c710-daf2-43c8-8bb4-a4d3eacfd03f"
        const val VT_STORAGE_FILE_GET_FILE_FROM_PATH_ASYNC = 6
        const val CLASS_RASR = "Windows.Storage.Streams.RandomAccessStreamReference"
        const val IID_RASR_STATICS = "857309dc-3fbf-4e7d-986f-ef3b1a07a964"
        const val VT_RASR_CREATE_FROM_FILE = 6

        // IAsyncInfo / IAsyncOperation<StorageFile>
        const val IID_ASYNC_INFO = "00000036-0000-0000-C000-000000000046"
        const val VT_ASYNC_INFO_GET_STATUS = 7
        const val VT_ASYNC_OPERATION_GET_RESULTS = 8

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

/**
 * Windows 应用身份：显式 AUMID 必须在创建任何窗口之前设置，否则 SMTC 浮层显示“未知应用”。
 * AUMID 直接使用产品名 Mizu（Butterfly Lyrics 等读取 SMTC 的软件会直接展示这个字符串），
 * 同时在 HKCU\Software\Classes\AppUserModelId\Mizu 注册显示名与图标，
 * 让系统媒体浮层等位置也能解析成“Mizu”加图标，而不是“未知应用”。
 */
object WindowsAppIdentity {
    const val AUMID = "Mizu"
    private const val APP_ID_KEY = "Software\\Classes\\AppUserModelId\\$AUMID"

    fun apply() {
        if (!System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) return
        runCatching { registerAppId() }.onFailure { smtcLog("注册 AppUserModelId 失败: ${it.message}") }
        val hr = shellApi?.let {
            runCatching { it.SetCurrentProcessExplicitAppUserModelID(WString(AUMID)) }.getOrDefault(-1)
        } ?: -1
        smtcLog("SetCurrentProcessExplicitAppUserModelID($AUMID) hr=0x${hr.toString(16)}")
    }

    /** 写入当前用户的 AppUserModelId 注册表项：DisplayName 与 IconUri */
    private fun registerAppId() {
        Advapi32Util.registryCreateKey(WinReg.HKEY_CURRENT_USER, APP_ID_KEY)
        Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, APP_ID_KEY, "DisplayName", "Mizu")
        extractIcon()?.let { icon ->
            Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, APP_ID_KEY, "IconUri", icon.absolutePath)
        }
    }

    /** 内置 mizu.ico 释放到数据目录供 IconUri 引用（发布目录里没有单独可引用的图标文件） */
    private fun extractIcon(): File? {
        val target = File(AppPaths.dataDir, "mizu.ico")
        val bytes = runCatching {
            WindowsAppIdentity::class.java.classLoader?.getResourceAsStream("mizu.ico")?.use { it.readBytes() }
        }.getOrNull()
        if (bytes != null && (target.length() != bytes.size.toLong())) {
            runCatching {
                AppPaths.dataDir.mkdirs()
                target.writeBytes(bytes)
            }
        }
        return target.takeIf { it.isFile && it.length() > 0L }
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
            if (file.length() > 256 * 1024) file.writeText("")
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
