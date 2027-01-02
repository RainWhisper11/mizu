package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.random.Random

/** 心动模式：当前歌后面只剩这么多首时开始续拉 */
private const val HEARTBEAT_REFILL_THRESHOLD = 5

/** 播放模式：列表循环 / 单曲循环 / 列表随机 */
enum class PlayMode(val label: String) {
    ListRepeat("列表循环"),
    RepeatOne("单曲循环"),
    Shuffle("列表随机")
}

/** 流转到另一台设备时，把本机操作转发过去的指令 */
data class PlaybackCommand(
    val action: String,
    val song: Song? = null,
    val songs: List<Song> = emptyList(),
    val from: Int = 0,
    val to: Int = 0,
    val positionMs: Long = 0L
)

/** 互联同步用的播放状态快照：当前歌曲 + 当前队列 + 播放状态 */
data class PlaybackSnapshot(
    val current: Song?,
    val queue: List<Song>,
    val isPlaying: Boolean,
    val positionMs: Long,
    val playMode: PlayMode,
    /** 发送端递增序号，接收端用来丢弃乱序到达的旧快照 */
    val revision: Long = 0L
)

/** 桌面版播放器：管理队列、播放模式、进度，并驱动 PlaybackEngine */
class DesktopPlayer(
    private val settings: SettingsStore,
    private val history: HistoryStore
) {
    var current by mutableStateOf<Song?>(null)
        private set
    var queue by mutableStateOf<List<Song>>(emptyList())
        private set
    var queueIndex by mutableStateOf(-1)
        private set
    /** 连续添加模式：上一次「下一首播放」加入的歌曲 key，用于把后续加入按点击顺序接在它后面 */
    private var continuousTailKey: String? = null
    var isPlaying by mutableStateOf(false)
        private set
    var positionMs by mutableStateOf(0L)
        private set

    /** 歌词专用的高频位置（约 80ms 刷新）；进度条与底栏仍读取每秒刷新一次的 positionMs */
    var lyricPositionMs by mutableStateOf(0L)
        private set
    private var lastPositionUiMs = 0L
    private var lastLyricUiMs = 0L

    var durationMs by mutableStateOf(0L)
        private set
    private var volumeState by mutableStateOf(settings.volume)
    val volume: Float get() = volumeState
    @Volatile
    private var volumeValue = settings.volume

    private var playModeState by mutableStateOf(settings.playMode)
    val playMode: PlayMode get() = playModeState

    /** 心动模式：开启后队列快播完时自动续拉推荐歌曲 */
    var heartbeatMode by mutableStateOf(false)
        private set
    var heartbeatRefill: (suspend () -> List<Song>)? = null
    private var heartbeatRefilling = false

    var error by mutableStateOf<String?>(null)

    /** 网络歌曲或对方设备的本地歌曲正在准备中，期间不应重复触发播放 */
    var loadingOnline by mutableStateOf(false)
        private set

    /** 用户主动切歌计数：上一首 / 下一首 / 点歌播放时递增；自动播完与远端同步不递增，供侧栏设备行动画使用 */
    var manualTrackChangeTick by mutableStateOf(0)
        private set

    private fun bumpManualTrackChange() {
        if (!applyingRemoteCommand && !applyingRemote) manualTrackChangeTick += 1
    }

    /**
     * 给系统媒体控制（SMTC）用的播放状态：加载下一首（网络歌曲 / 对端本地文件）期间仍算“播放中”，
     * 否则切歌时系统媒体浮层与歌词软件会看到一次“暂停/停止 → 开始播放”，看起来像上一首停了再起新歌。
     */
    val smtcPlaying: Boolean get() = isPlaying || loadingOnline

    /** 互联控制指令拦截：返回 true 表示已转发给另一台设备，本机不执行 */
    var commandInterceptor: ((PlaybackCommand) -> Boolean)? = null

    /** 本机播放状态 / 队列 / 播放模式变化时回调（应用远端快照时不会触发） */
    var stateChangeListener: (() -> Unit)? = null

    /** 当前歌曲的本地源（本地文件 / 网络下载）准备完成时回调，用于一起听就绪握手 */
    var sourceReadyListener: ((Song) -> Unit)? = null

    /** 一起听同步下源准备好后是否需要等待对方也准备好（返回 true 表示延迟起播） */
    var syncStartGate: ((Song) -> Boolean)? = null

    /** 一方未准备好时用户点击播放的提示回调 */
    var syncStartBlockedListener: ((Song) -> Unit)? = null

    /** 远程同步播放前对当前歌曲的改写/拦截：返回替代歌曲；返回 null 表示已拦截 */
    var playSongResolver: ((Song) -> Song?)? = null

    /** 远程同步时对队列歌曲的改写：返回替代歌曲；返回 null 表示从同步队列中剔除 */
    var queueSongMapper: ((Song) -> Song?)? = null

    /** 其他设备的本地歌曲：由互联层取出缓存文件或从对端临时传输 */
    var remoteSongResolver: (suspend (Song) -> Song?)? = null

    /** 网络歌曲播放地址解析：由互联层向已连接的手机请求插件解析地址；失败时返回 null 走本机兜底 */
    var onlineUrlResolver: (suspend (Song) -> String?)? = null

    /** 当前是否允许本机在播完后自动切下一首（一起听 / 流转时只由一端负责推进） */
    var autoAdvanceAllowed: (() -> Boolean)? = null

    /** 只在本机不是流转输出设备时为 true：静音播放，保持进度与状态同步 */
    var outputSilent by mutableStateOf(false)
        private set
    @Volatile
    private var silentOutput = false

    private var applyingRemote = false
    private var applyingRemoteCommand = false
    private var currentStartSilent = false
    private var pendingAutoPlay = false
    private var engine: PlaybackEngine? = null
    private var loadJob: Job? = null
    private var loadToken = 0
    private var currentAudioFile: File? = null
    private var deferredStartKey: String? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 随机播放时的历史索引，用于“上一首” */
    private val shuffleHistory = ArrayList<Int>()
    private var lastSessionSaveMs = 0L

    /** 统一统计（由 InterconnectManager 注入） */
    var stats: ListenStatsStore? = null
    /** 本机是否负责记录统计：流转非输出端 / 一起听非 leader 为 false */
    var statsLocalRecorder: (() -> Boolean)? = null
    private var statsPlayCounted = false
    private var statsLastTickNanos = 0L

    /** 跳转后等待音频线程追上目标进度：期间忽略旧位置回调，避免进度条闪回 */
    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekUntilMs = 0L

    init {
        restoreSession()
    }

    /** 启动时恢复上次的播放队列、当前歌曲和进度（暂停状态，不自动播放） */
    private fun restoreSession() {
        runCatching {
            val file = AppPaths.playbackSessionFile
            if (!file.exists()) return
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val array = json.optJSONArray("queue") ?: return
            val songs = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.toSong() }
            if (songs.isEmpty()) return
            val savedIndex = json.optInt("queueIndex", 0).coerceIn(0, songs.lastIndex)
            val currentKey = json.optString("currentKey")
            val index = songs.indexOfFirst { it.key == currentKey }.takeIf { it >= 0 } ?: savedIndex
            queue = songs
            queueIndex = index
            current = songs.getOrNull(index)
            durationMs = current?.durationMs ?: 0L
            val savedPos = json.optLong("positionMs", 0L).coerceAtLeast(0L)
            positionMs = if (durationMs > 0L) savedPos.coerceAtMost(durationMs) else savedPos
            lyricPositionMs = positionMs
        }
    }

    private fun saveSession() {
        lastSessionSaveMs = System.currentTimeMillis()
        runCatching {
            val json = JSONObject()
            val array = JSONArray()
            queue.forEach { array.put(it.toJson()) }
            json.put("queue", array)
            json.put("queueIndex", queueIndex)
            json.put("currentKey", current?.key ?: "")
            json.put("positionMs", positionMs.coerceAtLeast(0L))
            AppPaths.playbackSessionFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    private fun onMain(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    private fun resolvePlaySong(song: Song): Song? {
        val resolver = playSongResolver ?: return song
        return resolver(song)
    }

    private fun mapQueueSong(song: Song): Song? {
        val mapper = queueSongMapper ?: return song
        return mapper(song)
    }

    /** 通知互联层本机播放状态有变化；应用远端快照时不触发，避免回声 */
    private fun notifyChanged() {
        if (applyingRemote) return
        saveSession()
        stateChangeListener?.invoke()
    }

    /** 播放进度每 10 秒落盘一次，避免异常退出时进度丢失太多 */
    private fun saveSessionProgressIfNeeded() {
        if (System.currentTimeMillis() - lastSessionSaveMs < 10_000L) return
        saveSession()
    }

    /** 断开互联时暂停本机播放，不走流转/一起听的指令拦截 */
    fun pauseForSync() {
        if (current == null) return
        pendingAutoPlay = false
        deferredStartKey = null
        engine?.pause()
        isPlaying = false
        statsLastTickNanos = System.nanoTime()
        stats?.flush(notify = true)
        notifyChanged()
    }

    /** 断开互联时调用：清掉一起听延迟起播状态，避免断开后补起播 */
    fun clearDeferredSyncStart() {
        pendingAutoPlay = false
        deferredStartKey = null
    }

    /** 播放控制指令拦截：流转模式下非输出设备的操作转给对端 */
    private fun intercept(cmd: PlaybackCommand): Boolean {
        if (applyingRemote || applyingRemoteCommand) return false
        return commandInterceptor?.invoke(cmd) == true
    }

    /** 由互联层设置当前是否是流转输出设备（静音但不停止，保持进度与状态同步） */
    fun setPlaybackSilent(silent: Boolean) {
        if (outputSilent == silent) return
        outputSilent = silent
        silentOutput = silent
    }

    /** 获取当前播放状态快照 */
    fun currentSnapshot(): PlaybackSnapshot {
        return PlaybackSnapshot(
            current = current,
            queue = queue,
            isPlaying = isPlaying,
            positionMs = positionMs.coerceAtLeast(0L),
            playMode = playModeState
        )
    }

    fun play(song: Song, list: List<Song>? = null) {
        val playable = resolvePlaySong(song) ?: return
        if (current?.key != playable.key) bumpManualTrackChange()
        val rawSource = when {
            list == null -> if (queue.any { it.key == playable.key }) queue else queue + playable
            list.isEmpty() -> listOf(playable)
            else -> {
                val mapped = list.mapNotNull { item ->
                    if (item.key == playable.key) playable else mapQueueSong(item)
                }.ifEmpty { listOf(playable) }
                if (mapped.any { it.key == playable.key }) mapped else mapped + playable
            }
        }
        if (intercept(PlaybackCommand("play", song = playable, songs = rawSource))) return
        // 手动开始播放新的内容：退出心动模式的自动续拉
        heartbeatMode = false
        continuousTailKey = null
        val source = rawSource
        queue = source
        queueIndex = source.indexOfFirst { it.key == playable.key }.coerceAtLeast(0)
        shuffleHistory.clear()
        val playing = current
        if (playing != null && playing.key == playable.key) {
            if (!isPlaying) {
                if (syncStartGate?.invoke(playable) == true) {
                    syncStartBlockedListener?.invoke(playable)
                    return
                }
                resumeOrStart(playable)
            }
            notifyChanged()
            return
        }
        startCurrent(0L, autoPlay = true)
        notifyChanged()
    }

    /** 播放队列里指定位置 */
    fun playAt(index: Int) {
        val song = queue.getOrNull(index) ?: return
        playFromQueue(song)
    }

    /** 从播放队列里点歌：保持当前队列顺序，直接切歌 */
    fun playFromQueue(song: Song) {
        val playable = resolvePlaySong(song) ?: return
        if (current?.key != playable.key) bumpManualTrackChange()
        if (intercept(PlaybackCommand("playFromQueue", song = playable))) return
        if (playable.key == current?.key) {
            if (!isPlaying) {
                if (syncStartGate?.invoke(playable) == true) {
                    syncStartBlockedListener?.invoke(playable)
                    return
                }
                resumeOrStart(playable)
                notifyChanged()
            }
            return
        }
        var idx = queue.indexOfFirst { it.key == playable.key }
        if (idx < 0) {
            queue = queue + playable
            idx = queue.lastIndex
        }
        queueIndex = idx
        startCurrent(0L, autoPlay = true)
        notifyChanged()
    }

    private fun resumeOrStart(song: Song) {
        if (engine == null) {
            val file = currentAudioFile
            if (file != null && file.isFile) {
                deferredStartKey = null
                startEngine(song, file, positionMs, autoPlay = true)
            } else {
                startCurrent(positionMs, autoPlay = true)
            }
        } else {
            engine?.resume()
            isPlaying = true
            statsLastTickNanos = System.nanoTime()
        }
    }

    private fun startCurrent(startMs: Long, autoPlay: Boolean = true) {
        val song = queue.getOrNull(queueIndex) ?: return
        continuousTailKey = null
        stats?.flush(notify = true)
        engine?.release()
        engine = null
        loadJob?.cancel()
        loadJob = null
        val token = ++loadToken
        current = song
        durationMs = song.durationMs
        statsPlayCounted = false
        statsLastTickNanos = System.nanoTime()
        pendingSeekTargetMs = null
        pendingSeekUntilMs = 0L
        positionMs = startMs.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        lastPositionUiMs = System.currentTimeMillis()
        lastLyricUiMs = lastPositionUiMs
        error = null
        loadingOnline = false
        deferredStartKey = null
        currentAudioFile = null
        currentStartSilent = applyingRemote
        pendingAutoPlay = autoPlay
        isPlaying = false
        if (!applyingRemote && !applyingRemoteCommand && song.ownerId == null) {
            history.add(song)
        }
        when {
            song.isOnline -> {
                // 网络歌曲优先用绑定的本地文件（本机绑定，或局域网对端绑定后传过来的文件）；
                // 都没有时才把在线音频下载到本地缓存，下载完成后再启动现有解码器
                loadingOnline = true
                loadJob = ioScope.launch {
                    val localBound = LocalBindings.fileFor(song.key)
                    val resolved: File? = localBound ?: run {
                        val resolver = remoteSongResolver
                        val remote = if (resolver != null) {
                            runCatching { resolver(song) }.getOrNull()
                        } else {
                            null
                        }
                        remote?.file?.takeIf { it.isFile }
                    }
                    val file: File?
                    val errorMessage: String?
                    if (resolved != null) {
                        file = resolved
                        errorMessage = null
                    } else {
                        val result = runCatching {
                            OnlineAudio.resolve(song, remoteUrlProvider = onlineUrlResolver)
                        }
                        file = result.getOrNull()
                        errorMessage = result.exceptionOrNull()?.message
                    }
                    // 缓存文件也读一遍标签，拿到采样率 / 码率，让封面下方显示真实音质信息
                    val tag = file?.let { item ->
                        runCatching { TagReader.read(item) }.getOrNull()
                    }
                    onMain {
                        if (token != loadToken || current?.key != song.key) return@onMain
                        loadingOnline = false
                        if (file == null) {
                            error = errorMessage ?: "网络歌曲加载失败"
                            isPlaying = false
                        } else {
                            onSourcePrepared(song, file, token, tag)
                        }
                    }
                }
            }
            song.ownerId != null -> {
                // 其他设备的本地歌曲：从互联缓存读取或向对端请求传输
                val resolver = remoteSongResolver
                if (resolver == null) {
                    error = "无法获取歌曲文件"
                    isPlaying = false
                    return
                }
                loadingOnline = true
                loadJob = ioScope.launch {
                    val resolved = runCatching { resolver(song) }.getOrNull()
                    val file = resolved?.file?.takeIf { it.isFile }
                    // 标签读取放 IO 线程，避免缓存文件里的大封面 / 长歌词卡住界面
                    val tag = file?.let { item ->
                        runCatching { TagReader.read(item) }.getOrNull()
                    }
                    onMain {
                        if (token != loadToken || current?.key != song.key) return@onMain
                        loadingOnline = false
                        if (file == null) {
                            error = "无法获取歌曲文件"
                            isPlaying = false
                        } else {
                            onSourcePrepared(song, file, token, tag)
                        }
                    }
                }
            }
            else -> onSourcePrepared(song, song.file, token)
        }
    }

    private fun onSourcePrepared(song: Song, audioFile: File, token: Int, tag: TagInfo? = null) {
        if (token != loadToken || current?.key != song.key) return
        currentAudioFile = audioFile
        loadingOnline = false
        // 对端本地歌曲拿到缓存文件后，把实际播放文件与标签里的元数据合并回 current，
        // 这样封面 / 歌词 / 标签读取不再拿到空 filePath；切换前后 key 由 keyOverride / onlineId 保持不变
        val title = song.title.takeIf { it.isNotBlank() && it != "未知曲目" } ?: tag?.title
        val artist = song.artist.takeIf { it.isNotBlank() && it != "未知艺术家" } ?: tag?.artist
        val playable = song.copy(
            title = title ?: song.title,
            artist = artist ?: song.artist,
            album = song.album.ifBlank { tag?.album.orEmpty() },
            durationMs = song.durationMs.takeIf { it > 0L } ?: tag?.durationMs ?: 0L,
            filePath = audioFile.absolutePath,
            formatInfo = song.formatInfo.ifBlank {
                val fromTag = tag?.let {
                    formatAudioInfo(codecOf(audioFile.name), it.sampleRate, it.bitrate)
                }
                fromTag?.takeIf { it.isNotBlank() }
                    ?: if (song.isOnline) formatAudioInfo(codecOf(audioFile.name), 44100, 320_000) else ""
            }
        )
        if (current != playable) current = playable
        // 本地源已就绪：一起听模式下通知对端，并决定是否等对端也准备好
        sourceReadyListener?.invoke(playable)
        val wantStart = pendingAutoPlay
        if (wantStart && syncStartGate?.invoke(playable) == true) {
            deferredStartKey = playable.key
            isPlaying = false
            return
        }
        startEngine(playable, audioFile, positionMs, autoPlay = wantStart)
        if (wantStart && !currentStartSilent) notifyChanged()
    }

    private fun startEngine(song: Song, audioFile: File, startMs: Long, autoPlay: Boolean) {
        statsLastTickNanos = System.nanoTime()
        engine?.release()
        val playable = song.copy(filePath = audioFile.absolutePath)
        val newEngine = PlaybackEngine(
            song = playable,
            startPositionMs = startMs.coerceAtLeast(0L),
            volumeProvider = { if (silentOutput) 0f else volumeValue },
            onPosition = { ms ->
                onMain {
                    if (current?.key == song.key) {
                        val now = System.currentTimeMillis()
                        // 音频线程处理 seek 前还会继续上报旧位置，这段时间先忽略，
                        // 等它追上目标或超时后再恢复正常刷新，避免进度条闪回原进度
                        val pendingTarget = pendingSeekTargetMs
                        if (pendingTarget != null) {
                            if (kotlin.math.abs(ms - pendingTarget) <= 350L || now >= pendingSeekUntilMs) {
                                pendingSeekTargetMs = null
                                pendingSeekUntilMs = 0L
                            } else {
                                return@onMain
                            }
                        }
                        // 歌词位置高频刷新（约 80ms），保证逐句高亮跟手
                        if (now - lastLyricUiMs >= 80L || kotlin.math.abs(ms - lyricPositionMs) > 500L) {
                            lastLyricUiMs = now
                            lyricPositionMs = ms
                        }
                        // 进度条与底栏每秒刷新一次，避免整页每帧重组
                        if (ms < positionMs || ms - positionMs >= 1000L) {
                            lastPositionUiMs = now
                            positionMs = ms
                            saveSessionProgressIfNeeded()
                        }
                        statsTick(ms)
                    }
                }
            },
            onEnded = { onMain { if (current?.key == song.key) onTrackEnded() } },
            onError = { message ->
                onMain {
                    if (current?.key == song.key) {
                        error = message
                        isPlaying = false
                    }
                }
            },
            initialPaused = !autoPlay
        )
        engine = newEngine
        isPlaying = autoPlay
        pendingAutoPlay = autoPlay
        newEngine.start()
    }

    /** 听歌时长与「播放过半记一次」统计；只在本机负责记录时累计 */
    private fun statsTick(position: Long) {
        val store = stats ?: return
        val song = current ?: return
        val now = System.nanoTime()
        val allowed = !silentOutput && (statsLocalRecorder?.invoke() ?: true)
        if (!isPlaying || !allowed) {
            statsLastTickNanos = now
            return
        }
        // 只统计真实播放时间：暂停期间引擎不产生 tick，恢复后首帧的时间隙会很大，
        // 超过 2 秒的隙说明中间经历过暂停/卡顿，直接重新计时而不是保底记 2 秒
        val deltaMs = (now - statsLastTickNanos) / 1_000_000L
        statsLastTickNanos = now
        if (deltaMs in 1..2000L) store.addListenMs(deltaMs)
        if (!statsPlayCounted) {
            val total = durationMs.takeIf { it > 0L } ?: song.durationMs
            if (total > 0L && position >= total / 2L) {
                statsPlayCounted = true
                store.recordPlay(store.statKey(song))
            }
        }
    }

    /** 播完时兜底记一次（例如时长未知或刚过一半就结束时） */
    private fun statsOnCompletion() {
        val store = stats ?: return
        val song = current ?: return
        val allowed = !silentOutput && (statsLocalRecorder?.invoke() ?: true)
        if (!allowed) return
        if (!statsPlayCounted) {
            statsPlayCounted = true
            store.recordPlay(store.statKey(song))
        }
    }

    /** 一起听就绪握手完成后由互联层放行，开始播放当前等待中的歌曲 */
    fun allowDeferredStart(key: String) {
        if (deferredStartKey != key || engine != null) return
        val song = current ?: return
        val file = currentAudioFile ?: return
        deferredStartKey = null
        startEngine(song, file, positionMs, autoPlay = true)
        notifyChanged()
    }

    /** 当前歌曲的音频源如果已经准备好，重新通知互联层（切换到一起听或重连后补发就绪握手） */
    fun notifySourceReadyAgain() {
        val song = current ?: return
        val file = currentAudioFile ?: return
        if (!file.isFile) return
        sourceReadyListener?.invoke(song)
    }

    private fun onTrackEnded() {
        statsOnCompletion()
        if (playModeState == PlayMode.RepeatOne) {
            // 单曲循环：直接从头重播当前曲目
            startCurrent(0L, autoPlay = true)
            if (autoAdvanceAllowed?.invoke() != false) notifyChanged()
            return
        }
        if (autoAdvanceAllowed?.invoke() == false) {
            // 一起听 / 流转时只由一端负责自动切歌，另一端等同步快照
            isPlaying = false
            engine?.release()
            engine = null
            positionMs = durationMs
            lyricPositionMs = durationMs
            statsLastTickNanos = System.nanoTime()
            stats?.flush(notify = true)
            return
        }
        nextInternal()
    }

    fun toggle() {
        if (intercept(PlaybackCommand("toggle"))) return
        val cur = current
        if (cur == null) {
            if (queue.isNotEmpty()) {
                queueIndex = 0
                startCurrent(0L, autoPlay = true)
                notifyChanged()
            }
            return
        }
        if (loadingOnline) {
            pendingAutoPlay = true
            return
        }
        if (isPlaying) {
            engine?.pause()
            isPlaying = false
            pendingAutoPlay = false
            statsLastTickNanos = System.nanoTime()
            stats?.flush(notify = true)
            notifyChanged()
            return
        }
        if (syncStartGate?.invoke(cur) == true) {
            syncStartBlockedListener?.invoke(cur)
            return
        }
        resumeOrStart(cur)
        notifyChanged()
    }

    fun next() {
        bumpManualTrackChange()
        if (intercept(PlaybackCommand("next"))) return
        nextInternal()
    }

    private fun nextInternal() {
        if (queue.isEmpty()) return
        val target = when (playModeState) {
            PlayMode.Shuffle -> {
                if (queue.size == 1) {
                    0
                } else {
                    shuffleHistory += queueIndex
                    var pick = Random.nextInt(queue.size)
                    while (pick == queueIndex) pick = Random.nextInt(queue.size)
                    pick
                }
            }
            else -> (queueIndex + 1).mod(queue.size)
        }
        queueIndex = target
        startCurrent(0L, autoPlay = true)
        notifyChanged()
        maybeRefillHeartbeat()
    }

    /** 心动模式：保留当前播放这首，从下一首开始接推荐的队列（不打断正在播放的歌） */
    fun replaceQueueKeepingCurrent(songs: List<Song>) {
        val playing = current
        if (playing == null) {
            if (songs.isNotEmpty()) play(songs.first(), songs)
            return
        }
        val mapped = songs.mapNotNull { mapQueueSong(it) }
        val rest = mapped.filter { it.key != playing.key }
        if (rest.isEmpty()) return
        queue = listOf(playing) + rest
        queueIndex = 0
        notifyChanged()
    }

    /** 进入 / 退出心动模式 */
    fun useHeartbeatMode(on: Boolean) {
        heartbeatMode = on
    }

    /** 心动模式：当前歌后面只剩几首时，异步再拉一批追加到队尾 */
    private fun maybeRefillHeartbeat() {
        if (!heartbeatMode || heartbeatRefilling) return
        val loader = heartbeatRefill ?: return
        val playing = current ?: return
        val index = queue.indexOfFirst { it.key == playing.key }
        if (index < 0) return
        if (queue.size - index > HEARTBEAT_REFILL_THRESHOLD) return
        heartbeatRefilling = true
        ioScope.launch {
            val more = runCatching { loader() }.getOrNull().orEmpty()
            onMain {
                if (more.isNotEmpty()) {
                    val existing = queue.map { it.key }.toHashSet()
                    val add = more.filter { it.key !in existing }
                    if (add.isNotEmpty()) {
                        queue = queue + add
                        notifyChanged()
                    }
                }
                heartbeatRefilling = false
            }
        }
    }

    fun previous() {
        bumpManualTrackChange()
        if (intercept(PlaybackCommand("previous"))) return
        previousInternal()
    }

    private fun previousInternal() {
        if (queue.isEmpty()) return
        val target = when {
            playModeState == PlayMode.Shuffle && shuffleHistory.isNotEmpty() ->
                shuffleHistory.removeAt(shuffleHistory.lastIndex)
            else -> (queueIndex - 1).mod(queue.size)
        }
        queueIndex = target
        startCurrent(0L, autoPlay = true)
        notifyChanged()
    }

    fun seekTo(ms: Long) {
        if (intercept(PlaybackCommand("seek", positionMs = ms))) return
        val clamped = ms.coerceIn(0L, durationMs.coerceAtLeast(0L))
        seekInternal(clamped)
        notifyChanged()
    }

    private fun seekInternal(ms: Long) {
        val target = ms.coerceAtLeast(0L)
        positionMs = target
        lyricPositionMs = target
        lastPositionUiMs = System.currentTimeMillis()
        lastLyricUiMs = lastPositionUiMs
        pendingSeekTargetMs = target
        pendingSeekUntilMs = lastPositionUiMs + 2000L
        engine?.seekTo(target)
    }

    fun setVolume(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        volumeValue = clamped
        volumeState = clamped
        settings.updateVolume(clamped)
    }

    /** 从当前模式按循环顺序切换到目标模式需要按几次「切换播放模式」 */
    private fun cycleSteps(from: PlayMode, to: PlayMode): Int {
        var currentMode = from
        var steps = 0
        while (currentMode != to && steps < 3) {
            currentMode = when (currentMode) {
                PlayMode.ListRepeat -> PlayMode.RepeatOne
                PlayMode.RepeatOne -> PlayMode.Shuffle
                PlayMode.Shuffle -> PlayMode.ListRepeat
            }
            steps++
        }
        return if (currentMode == to) steps else 0
    }

    fun setPlayMode(mode: PlayMode) {
        if (playModeState == mode) return
        val steps = cycleSteps(playModeState, mode)
        if (steps > 0 && intercept(PlaybackCommand("cyclePlayMode"))) {
            if (steps == 2) intercept(PlaybackCommand("cyclePlayMode"))
            return
        }
        playModeState = mode
        settings.updatePlayMode(mode)
        notifyChanged()
    }

    fun cyclePlayMode() {
        if (intercept(PlaybackCommand("cyclePlayMode"))) return
        val next = when (playModeState) {
            PlayMode.ListRepeat -> PlayMode.RepeatOne
            PlayMode.RepeatOne -> PlayMode.Shuffle
            PlayMode.Shuffle -> PlayMode.ListRepeat
        }
        playModeState = next
        settings.updatePlayMode(next)
        notifyChanged()
    }

    /** 下一首播放：插到当前歌曲后面 */
    fun playNext(song: Song) = addNext(song, continuous = false)

    /**
     * 下一首播放 / 连续添加：插在当前歌曲之后，不改变其他歌曲的相对顺序。
     * - 普通模式（continuous=false）：每次都插在当前歌曲正后方，连点 1、2、3 → A、B、3、2、1、C
     * - 连续添加（continuous=true）：接在上一首刚添加的歌曲后面，保持点击顺序 → A、B、1、2、3、C
     */
    fun addNext(song: Song, continuous: Boolean) {
        val target = mapQueueSong(song) ?: return
        if (intercept(PlaybackCommand("playNext", song = target))) return
        val playing = current
        if (playing == null) {
            continuousTailKey = null
            play(target, queue.ifEmpty { listOf(target) })
            return
        }
        if (target.key == playing.key) return
        // 先在副本里去掉待加入歌曲（重复点击时相当于移动），再找插入位置
        val mutable = queue.filter { it.key != target.key }.toMutableList()
        val currentIdx = mutable.indexOfFirst { it.key == playing.key }
        if (currentIdx < 0) {
            // 当前歌曲不在队列里（异常状态）：兜底放到最前面
            continuousTailKey = null
            queue = listOf(playing, target) + mutable
            queueIndex = 0
            notifyChanged()
            return
        }
        val anchorIdx = if (continuous) {
            val tailIdx = continuousTailKey
                ?.takeIf { it != target.key }
                ?.let { key -> mutable.indexOfFirst { it.key == key } }
                ?: -1
            // 只有在当前歌曲之后的上次连续添加点才继续往后接，否则从当前歌曲后面重新开始
            if (tailIdx > currentIdx) tailIdx else currentIdx
        } else {
            currentIdx
        }
        val insertAt = (anchorIdx + 1).coerceIn(0, mutable.size)
        mutable.add(insertAt, target)
        queue = mutable
        queueIndex = currentIdx
        continuousTailKey = if (continuous) target.key else null
        notifyChanged()
    }

    /** 加入队列末尾 */
    fun enqueue(song: Song) {
        val target = mapQueueSong(song) ?: return
        if (intercept(PlaybackCommand("enqueue", song = target))) return
        continuousTailKey = null
        val playing = current
        if (playing == null) {
            play(target, listOf(target))
            return
        }
        queue = queue.filter { it.key != target.key } + target
        queueIndex = queue.indexOfFirst { it.key == playing.key }.coerceAtLeast(0)
        notifyChanged()
    }

    fun enqueueAll(songs: List<Song>) {
        val mapped = songs.mapNotNull { mapQueueSong(it) }
        val existing = queue.map { it.key }.toSet()
        val added = mapped.filterNot { it.key in existing }
        if (added.isEmpty()) return
        continuousTailKey = null
        queue = queue + added
        if (current == null) {
            queueIndex = queue.size - added.size
            startCurrent(0L, autoPlay = true)
        }
        notifyChanged()
    }

    /** 用新的歌曲列表替换当前队列，并从指定位置开始播放 */
    fun playAll(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        val index = startIndex.coerceIn(songs.indices)
        play(songs[index], songs)
    }

    /** 在播放队列内拖拽排序：把 from 位置的歌曲移动到 to 位置 */
    fun moveInQueue(from: Int, to: Int) {
        if (intercept(PlaybackCommand("moveInQueue", from = from, to = to))) return
        if (from !in queue.indices || to !in queue.indices || from == to) return
        continuousTailKey = null
        val list = queue.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)
        queue = list
        queueIndex = when {
            queueIndex == from -> to
            from < queueIndex && queueIndex <= to -> queueIndex - 1
            to <= queueIndex && queueIndex < from -> queueIndex + 1
            else -> queueIndex
        }
        notifyChanged()
    }

    /** 从队列里移除指定位置；如果移除的是当前歌曲，则播放下一首 */
    fun removeFromQueue(index: Int) {
        val song = queue.getOrNull(index) ?: return
        removeFromQueueSong(song)
    }

    /** 按歌曲移除（互联指令使用） */
    fun removeFromQueue(song: Song) {
        removeFromQueueSong(song)
    }

    private fun removeFromQueueSong(song: Song) {
        if (intercept(PlaybackCommand("removeFromQueue", song = song))) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        continuousTailKey = null
        val list = queue.toMutableList()
        val removingCurrent = index == queueIndex
        list.removeAt(index)
        queue = list
        if (list.isEmpty()) {
            clearPlaybackInternal()
            notifyChanged()
            return
        }
        when {
            removingCurrent -> {
                queueIndex = index.coerceAtMost(list.lastIndex)
                startCurrent(0L, autoPlay = true)
            }
            index < queueIndex -> queueIndex--
        }
        notifyChanged()
    }

    /** 清空队列，只保留正在播放的歌曲（与安卓端 clearQueue 一致） */
    fun clearQueue() {
        if (intercept(PlaybackCommand("clearQueue"))) return
        continuousTailKey = null
        val song = current
        if (song == null) {
            if (queue.isEmpty()) return
            queue = emptyList()
            queueIndex = -1
        } else {
            queue = listOf(song)
            queueIndex = 0
        }
        notifyChanged()
    }

    /** 清空当前播放状态，让底栏回到「未在播放」 */
    fun clearPlayback() {
        if (intercept(PlaybackCommand("clearPlayback"))) return
        clearPlaybackInternal()
        notifyChanged()
    }

    private fun clearPlaybackInternal() {
        continuousTailKey = null
        stats?.flush(notify = true)
        statsPlayCounted = false
        engine?.release()
        engine = null
        loadJob?.cancel()
        loadJob = null
        loadToken++
        loadingOnline = false
        deferredStartKey = null
        currentAudioFile = null
        pendingAutoPlay = false
        current = null
        queue = emptyList()
        queueIndex = -1
        isPlaying = false
        positionMs = 0L
        lyricPositionMs = 0L
        durationMs = 0L
        pendingSeekTargetMs = null
        pendingSeekUntilMs = 0L
        heartbeatMode = false
        error = null
        shuffleHistory.clear()
    }

    /** 停止并清空当前播放 */
    fun stop() {
        clearPlayback()
    }

    /** 应用对端同步过来的播放状态与队列（不再触发本机回发） */
    fun applyRemoteSnapshot(snap: PlaybackSnapshot) {
        applyingRemote = true
        continuousTailKey = null
        try {
            playModeState = snap.playMode
            settings.updatePlayMode(snap.playMode)
            val remoteCurrent = snap.current
            if (remoteCurrent == null) {
                if (current != null) {
                    clearPlaybackInternal()
                } else {
                    queue = snap.queue
                    queueIndex = -1
                    isPlaying = false
                    positionMs = snap.positionMs.coerceAtLeast(0L)
                    lyricPositionMs = positionMs
                }
                return
            }
            val localCurrent = current
            val targetPos = snap.positionMs.coerceAtLeast(0L)
            if (localCurrent == null || localCurrent.key != remoteCurrent.key) {
                val nextQueue = snap.queue.ifEmpty { listOf(remoteCurrent) }
                queue = if (nextQueue.any { it.key == remoteCurrent.key }) nextQueue else listOf(remoteCurrent) + nextQueue
                queueIndex = queue.indexOfFirst { it.key == remoteCurrent.key }.coerceAtLeast(0)
                shuffleHistory.clear()
                startCurrent(targetPos, autoPlay = snap.isPlaying)
            } else {
                // 同一首：保留本机当前对象（可能已经拿到本地文件或网络缓存）
                val merged = snap.queue.map { if (it.key == localCurrent.key) localCurrent else it }
                queue = if (merged.any { it.key == localCurrent.key }) merged else listOf(localCurrent) + merged
                queueIndex = queue.indexOfFirst { it.key == localCurrent.key }.coerceAtLeast(0)
                if (snap.isPlaying) {
                    if (isPlaying) {
                        if (abs(positionMs - targetPos) > 1200L) seekInternal(targetPos)
                    } else if (engine != null) {
                        if (abs(positionMs - targetPos) > 300L) seekInternal(targetPos)
                        engine?.resume()
                        isPlaying = true
                        pendingAutoPlay = true
                    } else if (loadingOnline) {
                        // 音频源还在加载：先记住目标进度和播放意图，加载完成后按快照继续
                        positionMs = targetPos
                        lyricPositionMs = targetPos
                        pendingAutoPlay = true
                    } else {
                        val file = currentAudioFile
                        if (deferredStartKey != null && file != null && file.isFile) {
                            // 对端已开始播放：无需再等一起听握手，直接按目标进度开始
                            deferredStartKey = null
                            positionMs = targetPos
                            lyricPositionMs = targetPos
                            pendingAutoPlay = true
                            startEngine(localCurrent, file, targetPos, autoPlay = true)
                        } else {
                            startCurrent(targetPos, autoPlay = true)
                        }
                    }
                } else {
                    deferredStartKey = null
                    pendingAutoPlay = false
                    if (engine != null) {
                        if (isPlaying) {
                            engine?.pause()
                            isPlaying = false
                            statsLastTickNanos = System.nanoTime()
                            stats?.flush(notify = true)
                        }
                        seekInternal(targetPos)
                    } else {
                        positionMs = targetPos
                        lyricPositionMs = targetPos
                    }
                }
            }
        } finally {
            applyingRemote = false
        }
    }

    /** 流转模式下执行对端转发过来的控制指令，执行结果仍会通过快照回传给对端 */
    fun applyRemoteCommand(cmd: PlaybackCommand) {
        applyingRemoteCommand = true
        try {
            when (cmd.action) {
                "play" -> cmd.song?.let { play(it, cmd.songs) }
                "toggle" -> toggle()
                "seek" -> seekTo(cmd.positionMs)
                "next" -> next()
                "previous" -> previous()
                "playFromQueue" -> cmd.song?.let { playFromQueue(it) }
                "playNext" -> cmd.song?.let { playNext(it) }
                "removeFromQueue" -> cmd.song?.let { removeFromQueue(it) }
                "enqueue" -> cmd.song?.let { enqueue(it) }
                "moveInQueue" -> moveInQueue(cmd.from, cmd.to)
                "clearQueue" -> clearQueue()
                "cyclePlayMode" -> cyclePlayMode()
                "clearPlayback" -> clearPlayback()
            }
        } finally {
            applyingRemoteCommand = false
        }
    }

    /** 应用对端发来的进度校正，仅在偏差较大时微调，避免频繁 seek */
    fun applyRemotePosition(songKey: String, position: Long) {
        val cur = current ?: return
        if (cur.key != songKey || !isPlaying) return
        val target = position.coerceAtLeast(0L)
        if (abs(positionMs - target) <= 800L) return
        applyingRemote = true
        try {
            positionMs = target
            lyricPositionMs = target
            engine?.seekTo(target)
        } finally {
            applyingRemote = false
        }
    }

    /** 窗口关闭时释放声卡 */
    fun release() {
        stats?.flush(notify = true)
        saveSession()
        engine?.release()
        engine = null
        loadJob?.cancel()
        loadJob = null
        loadToken++
        loadingOnline = false
        deferredStartKey = null
        currentAudioFile = null
        pendingAutoPlay = false
        isPlaying = false
    }
}
