package com.rainw.saltui.data

import android.content.ContentUris
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs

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

/** 心动模式：当前歌之后剩余不超过这么多首时续拉 */
private const val HEARTBEAT_REFILL_THRESHOLD = 3

/** 需要长期保存的队列状态 */
private data class QueuePersistState(
    val queue: List<Song>,
    val currentKey: String?,
    val playMode: PlayMode,
    val baseQueue: List<Song>?
)

class PlayerController(private val context: Context) {
    private var player: MediaPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lyricJob: Job? = null
    // 联网 / 远端歌曲解析音源并启动播放的任务：独立于歌词加载，刷新歌词时不能把它取消
    private var startJob: Job? = null
    private var lastSaveAt = 0L
    private var restoreTried = false
    // 冷启动恢复完成前不要落盘，避免用空队列覆盖上次保存的队列
    private var persistReady = false
    // 进入随机模式前的原始队列顺序，切回循环模式时恢复
    private var baseQueue: List<Song>? = null
    /** 连续添加模式：上一次「下一首播放」加入的歌曲 key，用于把后续加入按点击顺序接在它后面 */
    private var continuousTailKey: String? = null

    /** 用户主动切歌计数：上一首 / 下一首 / 点歌播放时递增；自动播完与远端同步不递增，供侧栏设备行动画使用 */
    var manualTrackChangeTick by mutableStateOf(0)
        private set

    private fun bumpManualTrackChange() {
        if (!applyingRemoteCommand && !applyingRemote && !applyingTogether) {
            manualTrackChangeTick += 1
        }
    }

    /** 互联控制指令拦截：返回 true 表示已转发给另一台设备，本机不执行 */
    var commandInterceptor: ((PlaybackCommand) -> Boolean)? = null

    /** 网易云一起听同步：本机用户操作拦截（返回 true 表示由一起听接管，本机不执行） */
    var togetherCommandInterceptor: ((PlaybackCommand) -> Boolean)? = null

    /** 本机播放状态 / 队列 / 播放模式变化时回调（应用远端快照时不会触发） */
    var stateChangeListener: (() -> Unit)? = null

    /** 网易云一起听同步：本机播放状态 / 队列 / 播放模式变化时回调 */
    var togetherStateListener: (() -> Unit)? = null

    /** 当前歌曲的本地源（本地文件 / 网络地址）准备完成时回调，用于一起听就绪握手 */
    var sourceReadyListener: ((Song) -> Unit)? = null

    /** 一起听同步下源准备好后是否需要等待对方也准备好（返回 true 表示延迟起播） */
    var syncStartGate: ((Song) -> Boolean)? = null

    /** 一方未准备好时用户点击播放的提示回调 */
    var syncStartBlockedListener: ((Song) -> Unit)? = null

    /** 远程同步播放前对当前歌曲的改写/拦截：返回替代歌曲；返回 null 表示已拦截 */
    var playSongResolver: ((Song) -> Song?)? = null

    /** 远程同步时对队列歌曲的改写：返回替代歌曲；返回 null 表示从同步队列中剔除 */
    var queueSongMapper: ((Song) -> Song?)? = null

    private fun resolvePlaySong(song: Song): Song? {
        val resolver = playSongResolver ?: return song
        return resolver(song)
    }

    private fun mapQueueSong(song: Song): Song? {
        val mapper = queueSongMapper ?: return song
        return mapper(song)
    }

    /** 本地歌曲不在本机时，由互联层取出缓存文件或从对端临时传输 */
    var remoteSongResolver: (suspend (Song) -> Song?)? = null

    /** 当前是否允许本机在播完后自动切下一首（一起听 / 流转时只由一端负责推进） */
    var autoAdvanceAllowed: (() -> Boolean)? = null

    /** 只在流转模式下非当前输出设备时为 true：不创建 MediaPlayer，仅镜像远端状态 */
    var outputSilent by mutableStateOf(false)
        private set

    private var applyingRemote = false
    private var applyingRemoteCommand = false
    private var applyingTogether = false
    private var currentStartSilent = false
    private var autoPlayWhenPrepared = false
    private var deferredStartKey: String? = null

    // MediaPlayer 不是线程安全的：轮询在后台线程，播放控制在主线程，
    // 所有对它的调用都必须串行化，否则 start() 会偶发失败
    private val lock = Any()
    private var prepared = false
    private var pendingResume = false
    // MediaPlayer 的 seekTo 是异步的，完成前 currentPosition 仍是旧位置；
    // 记录目标进度，避免进度轮询把歌词位置短暂拉回旧位置导致高亮行跳动
    private var pendingSeekTargetMs: Long? = null
    private var pendingSeekAtElapsedMs: Long = 0L

    // 系统媒体管理：MediaSession + 播放通知，系统侧的操作转回本控制器
    private val media = SystemMediaSession(
        context,
        onToggleRequest = { toggle() },
        onNextSong = { next() },
        onPreviousSong = { previous() },
        onSeekTo = { seekTo(it) }
    )

    var current by mutableStateOf<Song?>(null)
        private set

    var queue by mutableStateOf<List<Song>>(emptyList())
        private set

    // 心动模式：队列快播完时用这个回调继续拉推荐
    var heartbeatRefill: (suspend () -> List<Song>)? = null
    var heartbeatMode by mutableStateOf(false)
        private set
    private var refilling = false

    var isPlaying by mutableStateOf(false)
        private set

    var positionMs by mutableStateOf(0L)
        private set

    // 歌词专用的高频位置：进度条仍走 positionMs（每秒一次），歌词按 80ms 刷新
    var lyricPositionMs by mutableStateOf(0L)
        private set

    var durationMs by mutableStateOf(0L)
        private set

    var lyrics by mutableStateOf<Lyrics?>(null)
        private set

    /** 联网歌曲正在解析播放地址 / 缓冲，底栏用它显示「正在加载...」 */
    var loading by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
        private set

    // 播放模式：列表循环 / 单曲循环 / 列表随机（随机模式会立即打乱队列顺序）
    var playMode by mutableStateOf(PlayMode.ListRepeat)
        private set

    /** 定时停止的到点时刻（elapsedRealtime），0 表示未开启 */
    var sleepTimerEndsAt by mutableStateOf(0L)
        private set

    /** 本次定时设定的总时长，用于显示剩余时间进度条 */
    var sleepTimerTotalMs by mutableStateOf(0L)
        private set

    private var sleepJob: Job? = null

    /** 统一统计（由 InterconnectManager 注入） */
    var stats: ListenStatsStore? = null
    /** 本机是否负责记录统计：流转非输出端 / 一起听非 leader 为 false，避免共享播放重复记 */
    var statsLocalRecorder: (() -> Boolean)? = null
    private var statsPlayCounted = false
    private var statsLastTickAt = 0L

    init {
        // 队列 / 当前歌曲 / 播放模式变化时自动落盘；合并短时间内的连续改动（如拖动排序）。
        // 必须放在所有被 snapshotFlow 读取的状态属性声明之后，否则构造期间会读到未初始化的委托
        scope.launch {
            snapshotFlow {
                QueuePersistState(queue, current?.key, playMode, baseQueue)
            }.collectLatest { state ->
                if (!persistReady) return@collectLatest
                delay(200)
                withContext(Dispatchers.IO) {
                    PlaybackStore.saveQueue(
                        context,
                        state.queue,
                        state.currentKey,
                        state.playMode,
                        state.baseQueue
                    )
                }
            }
        }
    }

    // 定时到点但勾选了「延长到整首歌播完」：等这首播完再停
    private var stopAtTrackEnd = false

    /** 当前播放器的音频会话号，打开系统均衡器时用 */
    val audioSessionId: Int
        get() = synchronized(lock) { player?.audioSessionId ?: 0 }

    /** 开启定时停止；extendToTrackEnd 为 true 时到点后等当前歌曲播完再停 */
    fun setSleepTimer(minutes: Int, extendToTrackEnd: Boolean) {
        sleepJob?.cancel()
        stopAtTrackEnd = false
        if (minutes <= 0) {
            sleepTimerEndsAt = 0L
            sleepTimerTotalMs = 0L
            return
        }
        sleepTimerEndsAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepTimerTotalMs = minutes * 60_000L
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            sleepTimerEndsAt = 0L
            sleepTimerTotalMs = 0L
            if (extendToTrackEnd && current != null && isPlaying) {
                stopAtTrackEnd = true
            } else {
                pause()
            }
        }
    }

    /** 取消定时停止 */
    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        stopAtTrackEnd = false
        sleepTimerEndsAt = 0L
        sleepTimerTotalMs = 0L
    }

    /** 通知互联层 / 一起听本机播放状态有变化；应用远端状态时不触发，避免回声 */
    private fun notifyChanged() {
        if (applyingRemote) return
        stateChangeListener?.invoke()
        if (!applyingTogether) togetherStateListener?.invoke()
    }

    /** 播放控制指令拦截：流转模式下非输出设备的操作转给对端，一起听模式下按房间规则接管 */
    private fun intercept(cmd: PlaybackCommand): Boolean {
        if (applyingRemote || applyingRemoteCommand || applyingTogether) return false
        if (commandInterceptor?.invoke(cmd) == true) return true
        return togetherCommandInterceptor?.invoke(cmd) == true
    }

    /** 由互联层设置当前是否是流转输出设备（静音但不停止，保持进度与状态同步） */
    fun setPlaybackSilent(silent: Boolean) {
        if (outputSilent == silent) return
        outputSilent = silent
        synchronized(lock) {
            runCatching {
                val v = if (silent) 0f else 1f
                player?.setVolume(v, v)
            }
        }
    }

    /** 获取当前播放状态快照（进度取播放器实时位置） */
    fun currentSnapshot(): PlaybackSnapshot {
        val pos = synchronized(lock) {
            val mp = player
            if (mp != null && prepared && isPlaying) {
                runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
            } else {
                positionMs
            }
        }
        return PlaybackSnapshot(current, queue, isPlaying, pos, playMode)
    }

    fun cyclePlayMode() {
        if (intercept(PlaybackCommand("cyclePlayMode"))) return
        applyPlayMode(
            when (playMode) {
                PlayMode.ListRepeat -> PlayMode.RepeatOne
                PlayMode.RepeatOne -> PlayMode.Shuffle
                PlayMode.Shuffle -> PlayMode.ListRepeat
            }
        )
        notifyChanged()
    }

    private fun applyPlayMode(mode: PlayMode) {
        if (mode == playMode) return
        val previous = playMode
        playMode = mode
        when {
            mode == PlayMode.Shuffle -> {
                baseQueue = queue
                val currentSong = current
                queue = if (currentSong != null && queue.any { it.key == currentSong.key }) {
                    listOf(currentSong) + queue.filter { it.key != currentSong.key }.shuffled()
                } else {
                    queue.shuffled()
                }
            }

            previous == PlayMode.Shuffle -> {
                val base = baseQueue ?: return
                val currentSong = current
                queue = if (currentSong != null && base.none { it.key == currentSong.key }) {
                    base + currentSong
                } else {
                    base
                }
                baseQueue = null
            }
        }
    }

    fun play(song: Song, list: List<Song>) {
        val playable = resolvePlaySong(song) ?: return
        if (current?.key != playable.key) bumpManualTrackChange()
        val rawSource = if (list.isEmpty()) listOf(playable) else list.mapNotNull { item ->
            if (item.key == song.key) playable else mapQueueSong(item)
        }.ifEmpty { listOf(playable) }
        if (intercept(PlaybackCommand("play", song = playable, songs = rawSource))) return
        // 手动开始播放新的内容：退出心动模式的自动续拉
        heartbeatMode = false
        continuousTailKey = null
        val source = rawSource
        // 随机模式下新队列也要立即打乱，并记下原始顺序
        if (playMode == PlayMode.Shuffle) {
            baseQueue = source
            queue = listOf(playable) + source.filter { it.key != playable.key }.shuffled()
        } else {
            baseQueue = null
            queue = source
        }
        val playing = current
        if (playing != null && playing.key == playable.key) {
            if (!isPlaying) {
                if (syncStartGate?.invoke(playable) == true) {
                    syncStartBlockedListener?.invoke(playable)
                    return
                }
                resume()
            }
            return
        }
        start(playable)
        notifyChanged()
    }

    /** 心动模式：保留当前播放这首，从下一首开始接推荐的队列（不打断正在播放的歌） */
    fun replaceQueueKeepingCurrent(songs: List<Song>) {
        continuousTailKey = null
        val playing = current
        if (playing == null) {
            if (songs.isNotEmpty()) play(songs.first(), songs)
            return
        }
        val mapped = songs.mapNotNull { mapQueueSong(it) }
        val rest = mapped.filter { it.key != playing.key }
        if (rest.isEmpty()) return
        if (playMode == PlayMode.Shuffle) {
            baseQueue = listOf(playing) + rest
            queue = listOf(playing) + rest.shuffled()
        } else {
            baseQueue = null
            queue = listOf(playing) + rest
        }
    }

    fun toggle() {
        if (intercept(PlaybackCommand("toggle"))) return
        val cur = current
        if (!isPlaying && cur != null && syncStartGate?.invoke(cur) == true) {
            syncStartBlockedListener?.invoke(cur)
            return
        }
        if (player == null && cur == null) return
        if (isPlaying) pause() else resume()
    }

    /** 外部同步（如网易云一起听）使用：直接暂停，不经过互联指令拦截 */
    fun pauseForSync() {
        if (current != null) pause()
    }

    /** 断开互联时调用：清掉一起听延迟起播状态，避免断开后补起播 */
    fun clearDeferredSyncStart() {
        synchronized(lock) {
            deferredStartKey = null
            pendingResume = false
            autoPlayWhenPrepared = false
        }
    }

    /** 外部同步（如网易云一起听）使用：直接继续播放，不经过互联指令拦截 */
    fun resumeForSync() {
        if (current != null) resume()
    }

    private fun pause() {
        autoPlayWhenPrepared = false
        deferredStartKey = null
        synchronized(lock) {
            pendingResume = false
            runCatching { player?.pause() }
        }
        isPlaying = false
        statsLastTickAt = SystemClock.elapsedRealtime()
        stats?.flush(notify = true)
        saveState()
        publishMedia()
        notifyChanged()
    }

    /** 记录最后播放的歌曲与进度 */
    fun saveState() {
        PlaybackStore.save(context, current?.key, positionMs)
        lastSaveAt = SystemClock.elapsedRealtime()
    }

    /** 把当前歌曲与播放状态推送给系统媒体管理 */
    private fun publishMedia(repost: Boolean = true) {
        media.update(current, isPlaying, positionMs, durationMs, repost)
    }

    /**
     * 冷启动恢复：还原上次的完整队列、当前歌曲、播放模式与进度，只准备音频，保持暂停。
     * 旧版本没有队列存档时退回到只恢复上次歌曲（从传入的媒体库列表里找）。
     */
    fun restore(songs: List<Song>) {
        continuousTailKey = null
        if (restoreTried) return
        if (current != null) {
            // 恢复前用户已经手动播放了新内容，以用户操作为准
            restoreTried = true
            persistReady = true
            return
        }
        val saved = PlaybackStore.loadQueue(context)
        if (saved != null) {
            restoreTried = true
            if (saved.queue.isEmpty()) {
                persistReady = true
                return
            }
            // 本地歌曲如果媒体库里有更新后的条目就优先用媒体库的
            val libraryByKey = songs.associateBy { it.key }
            val restoredQueue = saved.queue.map { song ->
                if (song.onlineId == null) libraryByKey[song.key] ?: song else song
            }
            playMode = saved.playMode
            baseQueue = if (playMode == PlayMode.Shuffle) {
                saved.baseQueue ?: restoredQueue
            } else {
                null
            }
            queue = restoredQueue
            persistReady = true
            val key = PlaybackStore.songKey(context) ?: saved.currentKey
            val song = restoredQueue.firstOrNull { it.key == key }
                ?: restoredQueue.firstOrNull { it.key == saved.currentKey }
                ?: restoredQueue.firstOrNull()
            if (song != null) {
                restoreSong(song, PlaybackStore.position(context))
            }
            return
        }
        // 旧版只有上次播放的歌曲 key：等媒体库加载后再恢复
        val key = PlaybackStore.songKey(context)
        if (key == null) {
            restoreTried = true
            persistReady = true
            return
        }
        if (songs.isEmpty()) return
        restoreTried = true
        persistReady = true
        val song = songs.firstOrNull { it.key == key } ?: return
        queue = songs
        restoreSong(song, PlaybackStore.position(context))
    }

    /**
     * 恢复当前歌曲为暂停状态：
     * 本地歌曲照旧提前准备音频；联网歌曲 / 其他设备的歌曲不主动联网，等用户点播放时再解析。
     */
    private fun restoreSong(song: Song, startAtMs: Long) {
        if (song.onlineId == null && song.ownerId == null) {
            start(song, autoPlay = false, startAtMs = startAtMs)
            return
        }
        persistReady = true
        releasePlayer()
        current = song
        positionMs = startAtMs.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        durationMs = song.durationMs
        isPlaying = false
        error = null
        lyrics = null
        loading = false
        statsPlayCounted = false
        statsLastTickAt = SystemClock.elapsedRealtime()
        saveState()
        media.updateMetadata(song)
        publishMedia()
        FuriganaOverrides.setActive(emptyMap())
    }

    fun seekTo(ms: Long) {
        if (intercept(PlaybackCommand("seek", positionMs = ms))) return
        seekInternal(ms)
        notifyChanged()
    }

    private fun seekInternal(ms: Long) {
        positionMs = ms.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        synchronized(lock) {
            val mp = player
            if (mp != null && prepared) {
                pendingSeekTargetMs = positionMs
                pendingSeekAtElapsedMs = SystemClock.elapsedRealtime()
                runCatching { mp.seekTo(positionMs.toInt()) }.onFailure {
                    pendingSeekTargetMs = null
                }
            }
        }
        saveState()
        publishMedia(repost = false)
    }

    fun next() {
        bumpManualTrackChange()
        if (intercept(PlaybackCommand("next"))) return
        nextInternal()
    }

    private fun nextInternal() {
        val song = current ?: return
        if (queue.isEmpty()) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        // 队列顺序本身就是最终播放顺序（随机模式已在切换时打乱）
        val nextRaw = queue[(index + 1) % queue.size]
        val next = resolvePlaySong(nextRaw) ?: return
        start(next)
        notifyChanged()
        maybeRefillHeartbeat()
    }

    /** 进入 / 退出心动模式（进入后由 maybeRefillHeartbeat 负责续拉） */
    fun useHeartbeatMode(on: Boolean) {
        heartbeatMode = on
    }

    /** 心动模式：当前歌后面只剩几首时，异步再拉一批追加到队尾 */
    private fun maybeRefillHeartbeat() {
        if (!heartbeatMode || refilling) return
        val loader = heartbeatRefill ?: return
        val playing = current ?: return
        val index = queue.indexOfFirst { it.key == playing.key }
        if (index < 0) return
        if (queue.size - index > HEARTBEAT_REFILL_THRESHOLD) return
        refilling = true
        scope.launch {
            val more = runCatching { loader() }.getOrNull().orEmpty()
            if (more.isNotEmpty()) {
                val existing = queue.map { it.key }.toHashSet()
                val add = more.filter { it.key !in existing }
                if (add.isNotEmpty()) {
                    queue = queue + add
                    baseQueue = baseQueue?.let { it + add }
                }
            }
            refilling = false
        }
    }

    fun previous() {
        bumpManualTrackChange()
        if (intercept(PlaybackCommand("previous"))) return
        val song = current ?: return
        if (queue.isEmpty()) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        val prevRaw = queue[(index - 1 + queue.size) % queue.size]
        val prev = resolvePlaySong(prevRaw) ?: return
        start(prev)
        notifyChanged()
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
                resume()
            }
            return
        }
        start(playable)
        notifyChanged()
    }

    /** 普通「下一首播放」：每次插在当前歌曲正后方（等价 addNext(continuous = false)） */
    fun playNext(song: Song): Boolean = addNext(song, continuous = false)

    /**
     * 把歌曲设为下一首播放 / 连续添加：插在当前歌曲之后，不改变其他歌曲的相对顺序。
     * - 普通模式（continuous=false）：每次都插在当前歌曲正后方，连点 1、2、3 → A、B、3、2、1、C
     * - 连续添加（continuous=true）：接在上一首刚添加的歌曲后面，保持点击顺序 → A、B、1、2、3、C
     * 随机模式下同步维护原始顺序，切回循环模式时顺序依然合理。
     */
    fun addNext(song: Song, continuous: Boolean): Boolean {
        val target = mapQueueSong(song) ?: return false
        if (intercept(PlaybackCommand("playNext", song = target))) return false
        val playing = current
        if (playing == null) {
            // 还没有在播放的歌曲：直接开始播放这首歌
            continuousTailKey = null
            play(target, queue.ifEmpty { listOf(target) })
            return true
        }
        if (target.key == playing.key) return true
        // 先在副本里去掉待加入歌曲（重复点击时相当于移动），再找插入位置
        val mutable = queue.filter { it.key != target.key }.toMutableList()
        val currentIdx = mutable.indexOfFirst { it.key == playing.key }
        if (currentIdx < 0) {
            // 当前歌曲不在队列里（异常状态）：兜底放到最前面
            continuousTailKey = null
            queue = listOf(playing, target) + mutable
        } else {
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
        }
        // 随机模式的原始顺序同样把新歌接在对应位置
        baseQueue = baseQueue?.let { base ->
            val list = base.filter { it.key != target.key }.toMutableList()
            val anchor = list.indexOfFirst { it.key == playing.key }
            if (anchor >= 0) {
                val tailIdx = if (continuous) {
                    continuousTailKey
                        ?.takeIf { it != target.key }
                        ?.let { key -> list.indexOfFirst { it.key == key } }
                        ?: -1
                } else {
                    -1
                }
                val at = (if (tailIdx > anchor) tailIdx else anchor) + 1
                list.add(at.coerceIn(0, list.size), target)
                list
            } else {
                list + target
            }
        }
        continuousTailKey = if (continuous) target.key else null
        notifyChanged()
        return true
    }

    fun removeFromQueue(song: Song) {
        if (intercept(PlaybackCommand("removeFromQueue", song = song))) return
        if (queue.size <= 1) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        continuousTailKey = null
        queue = queue.filterIndexed { i, _ -> i != index }
        notifyChanged()
    }

    /** 把歌曲追加到播放队列末尾；已在队列里则移动到末尾 */
    fun enqueue(song: Song) {
        val target = mapQueueSong(song) ?: return
        if (intercept(PlaybackCommand("enqueue", song = target))) return
        continuousTailKey = null
        val playing = current
        if (playing == null) {
            // 还没有在播放的歌曲：直接开始播放这首歌
            play(target, listOf(target))
            return
        }
        queue = queue.filter { it.key != target.key } + target
        baseQueue = baseQueue?.let { base -> base.filter { it.key != target.key } + target }
        notifyChanged()
    }

    /** 长按拖动排序：把 from 位置的歌曲移动到 to 位置 */
    fun moveInQueue(from: Int, to: Int) {
        if (intercept(PlaybackCommand("moveInQueue", from = from, to = to))) return
        if (from == to) return
        if (from !in queue.indices || to !in queue.indices) return
        continuousTailKey = null
        val list = queue.toMutableList()
        val song = list.removeAt(from)
        list.add(to, song)
        queue = list
        notifyChanged()
    }

    /** 清空队列，只保留正在播放的歌曲 */
    fun clearQueue() {
        if (intercept(PlaybackCommand("clearQueue"))) return
        continuousTailKey = null
        val song = current ?: return
        queue = listOf(song)
        notifyChanged()
    }

    /** 调试用：清空当前播放状态，让底栏回到「未在播放」 */
    fun clearPlayback() {
        if (intercept(PlaybackCommand("clearPlayback"))) return
        clearPlaybackInternal()
        notifyChanged()
    }

    private fun clearPlaybackInternal() {
        continuousTailKey = null
        cancelSleepTimer()
        lyricJob?.cancel()
        releasePlayer()
        current = null
        queue = emptyList()
        isPlaying = false
        positionMs = 0L
        lyricPositionMs = 0L
        durationMs = 0L
        lyrics = null
        loading = false
        error = null
        statsPlayCounted = false
        stats?.flush(notify = true)
        // 清掉上次播放记录与队列存档，重启后也不会再恢复
        PlaybackStore.save(context, null, 0L)
        PlaybackStore.saveQueue(context, emptyList(), null, playMode, null)
        publishMedia()
    }

    fun syncPosition() {
        synchronized(lock) {
            val mp = player
            if (mp != null && prepared && isPlaying) {
                runCatching {
                    // seek 完成前继续使用目标进度，不读取旧的 currentPosition
                    val pos = resolvedPlayerPosition(mp)
                    if (pos != null) {
                        positionMs = pos
                        lyricPositionMs = pos
                    }
                    val total = mp.duration.toLong()
                    if (total > 0) durationMs = total
                }
            }
        }
        // 每 2 秒落一次盘，进程被杀也能恢复到大致进度
        val now = SystemClock.elapsedRealtime()
        if (now - lastSaveAt > 2000L) saveState()
        // 每秒把进度同步给系统，保证通知 / 锁屏上的进度准确
        publishMedia(repost = false)
        statsTick()
    }

    /** 听歌时长与「播放过半记一次」统计；只在本机负责记录时累计 */
    private fun statsTick() {
        val store = stats ?: return
        val now = SystemClock.elapsedRealtime()
        val song = current
        val allowed = statsLocalRecorder?.invoke() ?: true
        val playing = synchronized(lock) { player != null && prepared && isPlaying }
        if (song == null || !allowed || !playing) {
            statsLastTickAt = now
            return
        }
        val delta = (now - statsLastTickAt).coerceIn(0L, 2000L)
        statsLastTickAt = now
        if (delta > 0L) store.addListenMs(delta)
        if (!statsPlayCounted) {
            val total = durationMs.takeIf { it > 0L } ?: song.durationMs
            if (total > 0L && positionMs >= total / 2L) {
                statsPlayCounted = true
                store.recordPlay(store.statKey(song))
            }
        }
    }

    /** 播完时兜底记一次（例如时长未知或刚过一半就结束时） */
    private fun statsOnCompletion() {
        val store = stats ?: return
        val song = current ?: return
        val allowed = statsLocalRecorder?.invoke() ?: true
        if (!allowed) return
        if (!statsPlayCounted) {
            statsPlayCounted = true
            store.recordPlay(store.statKey(song))
        }
    }

    /** 高频刷新歌词位置：不落盘，也不影响进度条用的 positionMs */
    fun syncLyricPosition() {
        synchronized(lock) {
            val mp = player
            if (mp != null && prepared && isPlaying) {
                runCatching {
                    resolvedPlayerPosition(mp)?.let { lyricPositionMs = it }
                }
            }
        }
    }

    /**
     * 读取可用于刷新进度条 / 歌词的位置。
     * seek 尚未完成时 currentPosition 仍是旧位置，先返回 null 保持目标进度不动；
     * 直到接近目标或等待超过 1.5 秒（部分音源 seek 落点略有偏差）才接受播放器位置。
     */
    private fun resolvedPlayerPosition(mp: MediaPlayer): Long? {
        val target = pendingSeekTargetMs
        if (target != null) {
            val raw = mp.currentPosition.toLong()
            val settled = kotlin.math.abs(raw - target) <= 1000L ||
                SystemClock.elapsedRealtime() - pendingSeekAtElapsedMs > 1500L
            if (!settled) return null
            pendingSeekTargetMs = null
            return raw
        }
        return mp.currentPosition.toLong()
    }

    /** 当前歌词行，使用高频位置，底栏不受进度条每秒刷新限制 */
    fun currentLyric(leadMs: Long = 0L): LyricLine? {
        val data = lyrics ?: return null
        val index = data.indexAt(lyricPositionMs + leadMs)
        if (index < 0) return null
        return data.lines.getOrNull(index)?.takeIf { it.text.isNotBlank() }
    }

    fun currentLyricLine(leadMs: Long = 0L): String? = currentLyric(leadMs)?.text

    fun release() {
        stats?.flush(notify = true)
        saveState()
        lyricJob?.cancel()
        startJob?.cancel()
        sleepJob?.cancel()
        releasePlayer()
        media.release()
    }

    private fun resume() {
        // 冷启动恢复的联网 / 远端歌曲还没有解析音源：用户点播放时才真正开始
        val restored = current
        if (restored != null && synchronized(lock) { player == null }) {
            start(restored, autoPlay = true, startAtMs = positionMs)
            notifyChanged()
            return
        }
        var started = false
        synchronized(lock) {
            val mp = player ?: return
            if (!prepared) {
                // 还没准备好：先记下来，onPrepared 后自动开始，避免点击被吞掉
                pendingResume = true
                return
            }
            runCatching {
                mp.start()
                isPlaying = true
                started = true
            }
        }
        if (started) {
            statsLastTickAt = SystemClock.elapsedRealtime()
            publishMedia()
            notifyChanged()
        }
    }

    private fun start(song: Song, autoPlay: Boolean = true, startAtMs: Long = 0L) {
        continuousTailKey = null
        stats?.flush(notify = true)
        // 用户已开始播放新内容：之后的队列变化都要落盘
        persistReady = true
        currentStartSilent = applyingRemote || applyingTogether
        releasePlayer()
        current = song
        // 记录最近播放（媒体库的播放记录页）；对端同步来的播放不写入本机历史
        if (!applyingRemote && !applyingTogether && song.ownerId == null) {
            PlayHistoryStore.record(context, song)
        }
        positionMs = startAtMs.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        durationMs = song.durationMs
        isPlaying = false
        error = null
        lyrics = null
        loading = false
        statsPlayCounted = false
        statsLastTickAt = SystemClock.elapsedRealtime()
        saveState()
        media.updateMetadata(song)
        publishMedia()
        // 上一首的自定义标注不能带到下一首
        FuriganaOverrides.setActive(emptyMap())

        lyricJob?.cancel()
        startJob?.cancel()
        startJob = null
        // 联网歌曲：绑定了本地文件就直接播本地文件，否则先解析真实播放地址，再交给 MediaPlayer 流式播放
        if (song.onlineId != null) {
            val boundUri = LocalBindings.uriFor(context, LocalBindings.keyOf(song))
            if (boundUri != null) {
                startBoundLocal(song, boundUri, autoPlay, startAtMs)
            } else {
                startOnline(song, autoPlay, startAtMs)
            }
            return
        }
        // 其他设备的本地歌曲：先取缓存或临时传过来
        if (song.ownerId != null) {
            startRemoteLocal(song, autoPlay, startAtMs)
            return
        }

        lyricJob = scope.launch {
            // 手改过假名标注的歌直接用存档的歌词
            if (useOverride(song)) return@launch
            val text = withContext(Dispatchers.IO) {
                runCatching { TagReader.loadLyricsText(context, song) }.getOrNull()
            }
            if (current?.key == song.key) {
                lyrics = LyricsParser.parse(text)
            }
        }

        preparePlayer(song, autoPlay, startAtMs) { mp ->
            val dataSource = if (song.uri.isNotEmpty()) {
                Uri.parse(song.uri)
            } else {
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
            }
            mp.setDataSource(context, dataSource)
        }
    }

    /** 其他设备的本地歌曲：通过互联层从缓存或临时传输拿到文件后再播放 */
    private fun startRemoteLocal(song: Song, autoPlay: Boolean, startAtMs: Long) {
        val resolver = remoteSongResolver
        if (resolver == null) {
            error = "无法获取歌曲文件"
            publishMedia()
            return
        }
        loading = true
        publishMedia()
        startJob = scope.launch {
            // 互联取文件会发网络请求，必须切到 IO 线程，否则主线程写 socket 会抛 NetworkOnMainThreadException 并断开连接
            val resolved = runCatching {
                withContext(Dispatchers.IO) { resolver(song) }
            }.getOrNull()
            if (current?.key != song.key) return@launch
            if (resolved == null) {
                loading = false
                error = "无法获取歌曲文件"
                Log.w("MizuPlayer", "startRemoteLocal 无法获取歌曲文件 key=${song.key}")
                InterconnectDebug.log(context, "startRemoteLocal 无法获取歌曲文件 key=${song.key}")
                publishMedia()
                return@launch
            }
            loading = false
            publishMedia()
            val lyricText = withContext(Dispatchers.IO) {
                runCatching { TagReader.loadLyricsText(context, resolved) }.getOrNull()
            }
            if (current?.key != song.key) return@launch
            if (!useOverride(song)) {
                lyrics = LyricsParser.parse(lyricText)
            }
            preparePlayer(song, autoPlay, startAtMs) { mp ->
                val dataSource = if (resolved.uri.isNotEmpty()) {
                    Uri.parse(resolved.uri)
                } else {
                    ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        resolved.id
                    )
                }
                mp.setDataSource(context, dataSource)
            }
        }
    }

    /** 联网歌曲绑定了本地文件：直接用本地文件播放，歌词优先读文件内嵌 / 同名 lrc，没有再用在线歌词 */
    private fun startBoundLocal(song: Song, boundUri: String, autoPlay: Boolean, startAtMs: Long) {
        val raw = song.remoteJson?.takeIf { it.isNotBlank() } ?: synthesizeOnlineRaw(song)
        lyricJob = scope.launch {
            val local = withContext(Dispatchers.IO) {
                runCatching { TagReader.loadLyricsText(context, song.copy(uri = boundUri)) }.getOrNull()
            }
            if (current?.key != song.key) return@launch
            if (useOverride(song)) return@launch
            val text = local?.takeIf { it.isNotBlank() } ?: raw?.let { r ->
                withContext(Dispatchers.IO) {
                    runCatching { OnlineMusic.lyric(r, OnlinePrefs.lyricSource(context))?.merged() }.getOrNull()
                }
            }
            if (current?.key == song.key && text != null) {
                lyrics = LyricsParser.parse(text)
            }
        }
        preparePlayer(song, autoPlay, startAtMs) { mp ->
            mp.setDataSource(context, Uri.parse(boundUri))
        }
    }

    /** 联网歌曲：并行解析播放地址与歌词，拿到地址后立刻开播 */
    private fun startOnline(song: Song, autoPlay: Boolean, startAtMs: Long) {
        val raw = song.remoteJson?.takeIf { it.isNotBlank() } ?: synthesizeOnlineRaw(song)
        if (raw.isNullOrBlank()) {
            error = "缺少在线歌曲信息"
            Log.w("MizuPlayer", "startOnline 缺少在线歌曲信息 key=${song.key}")
            InterconnectDebug.log(context, "startOnline 缺少在线歌曲信息 key=${song.key}")
            return
        }
        loading = true
        publishMedia()

        startJob = scope.launch {
            // 局域网对端给这首歌绑定过本地文件时，直接传过来优先用本地文件
            val resolver = remoteSongResolver
            val peer = if (resolver != null) {
                withContext(Dispatchers.IO) {
                    runCatching { resolver(song) }.getOrNull()
                }
            } else {
                null
            }
            if (current?.key != song.key) return@launch
            val peerUri = peer?.uri?.takeIf { it.isNotBlank() }
            if (peerUri != null && peer != null) {
                val local = withContext(Dispatchers.IO) {
                    runCatching { TagReader.loadLyricsText(context, peer) }.getOrNull()
                }
                if (current?.key != song.key) return@launch
                loading = false
                if (!useOverride(song)) {
                    val text = local?.takeIf { it.isNotBlank() } ?: withContext(Dispatchers.IO) {
                        runCatching {
                            OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(context))?.merged()
                        }.getOrNull()
                    }
                    if (current?.key == song.key && text != null) {
                        lyrics = LyricsParser.parse(text, credit = "ONLINE")
                    }
                }
                preparePlayer(song, autoPlay, startAtMs) { mp ->
                    mp.setDataSource(context, Uri.parse(peerUri))
                }
                return@launch
            }
            val resolved = withContext(Dispatchers.IO) {
                val sourceTask = async {
                    runCatching { OnlineMusic.mediaSource(raw, "high") }.getOrNull()
                }
                val lyricTask = async {
                    runCatching { OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(context)) }.getOrNull()
                }
                sourceTask.await() to lyricTask.await()
            }
            if (current?.key != song.key) return@launch

            if (!useOverride(song)) {
                val lyric = resolved.second
                if (lyric != null) {
                    lyrics = LyricsParser.parse(lyric.merged(), credit = "ONLINE")
                }
            }

            val url = resolved.first
            if (url.isNullOrBlank()) {
                loading = false
                error = "无法获取播放地址"
                Log.w("MizuPlayer", "startOnline 无法获取播放地址 key=${song.key} onlineId=${song.onlineId}")
                InterconnectDebug.log(context, "startOnline 无法获取播放地址 key=${song.key} onlineId=${song.onlineId}")
                publishMedia()
                return@launch
            }
            Log.d("MizuPlayer", "startOnline 解析成功 key=${song.key}")
            InterconnectDebug.log(context, "startOnline 解析成功 key=${song.key}")
            // 封面下方信息行不再显示「来自网络源」，在线歌曲也按实际地址推断格式与音质
            val playable = if (song.formatInfo.isBlank()) {
                song.copy(formatInfo = onlineFormatInfo(url, "high"))
            } else {
                song
            }
            if (current?.key == song.key) current = playable
            preparePlayer(playable, autoPlay, startAtMs) { mp -> mp.setDataSource(url) }
        }
    }

    /** 在线歌曲按播放地址后缀推断音质信息，口径与本地歌曲的 formatAudioInfo 一致 */
    private fun onlineFormatInfo(url: String, quality: String): String {
        val path = runCatching { Uri.parse(url).lastPathSegment }.getOrNull().orEmpty()
        val ext = path.substringAfterLast('.', "").lowercase(java.util.Locale.US)
        val codec = when (ext) {
            "flac" -> "FLAC"
            "m4a", "mp4", "m4b" -> "M4A"
            "ogg" -> "OGG"
            "wav" -> "WAV"
            "ape" -> "APE"
            else -> "MP3"
        }
        val bitrate = when (codec) {
            "FLAC", "APE" -> 1000_000
            "M4A" -> 256_000
            "OGG" -> 192_000
            "WAV" -> 1411_000
            else -> if (quality == "high") 320_000 else 128_000
        }
        return String.format(java.util.Locale.US, "%s   %.1f kHz   %d kbps", codec, 44.1f, bitrate / 1000)
    }

    /** 旧版曲库 / 歌单里的在线歌曲可能缺少 remoteJson：按 onlineId 与元数据补最小原始条目 */
    private fun synthesizeOnlineRaw(song: Song): String? {
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() } ?: return null
        val at = onlineId.indexOf('|')
        if (at <= 0 || at == onlineId.length - 1) return null
        val source = onlineId.substring(0, at)
        val sourceId = onlineId.substring(at + 1)
        return JSONObject().apply {
            put("id", onlineId)
            put("platform", "蓝克音乐")
            put("title", song.title)
            put("artist", song.artist)
            put("album", song.album)
            put("artwork", song.artworkUrl.orEmpty())
            put("duration", (song.durationMs / 1000L).toInt().coerceAtLeast(0))
            put("source", source)
            put("sourceId", sourceId)
            put("singer", song.artist)
            put("albumName", song.album)
        }.toString()
    }

    /**
     * 有用户手改过的假名标注时直接用它。
     * 返回 false 表示没有存档（或存档解析不出歌词），仍走原来的歌词来源。
     */
    private fun useOverride(song: Song): Boolean {
        val saved = FuriganaOverrides.saved(context, song.key) ?: return false
        val (base, spans) = FuriganaOverrides.decode(saved)
        val data = LyricsParser.parse(base) ?: return false
        FuriganaOverrides.setActive(spans)
        lyrics = data
        return true
    }

    /** 编辑歌词弹窗按需读取任意歌曲的默认歌词（当前歌曲直接复用已加载的） */
    suspend fun loadLyricsForEdit(song: Song): Lyrics? {
        if (current?.key == song.key) lyrics?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                if (song.onlineId != null) {
                    val raw = song.remoteJson ?: return@runCatching null
                    OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(context))
                        ?.merged()
                        ?.let { LyricsParser.parse(it, credit = "ONLINE") }
                } else {
                    LyricsParser.parse(TagReader.loadLyricsText(context, song))
                }
            }.getOrNull()
        }
    }

    /** 假名编辑保存 / 恢复自动之后，刷新当前歌曲的歌词显示 */
    fun refreshLyrics(song: Song) {
        if (current?.key != song.key) return
        lyricJob?.cancel()
        if (useOverride(song)) return
        // 存档已清掉：回到自动分词，重新读一遍原始歌词
        FuriganaOverrides.setActive(emptyMap())
        if (song.onlineId != null) {
            val raw = song.remoteJson ?: return
            lyricJob = scope.launch {
                val lyric = withContext(Dispatchers.IO) {
                    runCatching { OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(context)) }.getOrNull()
                }
                if (current?.key == song.key && lyric != null) {
                    lyrics = LyricsParser.parse(lyric.merged(), credit = "ONLINE")
                }
            }
        } else {
            lyricJob = scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching { TagReader.loadLyricsText(context, song) }.getOrNull()
                }
                if (current?.key == song.key) lyrics = LyricsParser.parse(text)
            }
        }
    }

    private fun preparePlayer(
        song: Song,
        autoPlay: Boolean,
        startAtMs: Long,
        applyDataSource: (MediaPlayer) -> Unit
    ) {
        val mp = MediaPlayer()
        synchronized(lock) {
            player = mp
            prepared = false
            // 注意不要在这里清 pendingResume：对端快照可能在文件传输 / 解析地址期间
            // 就要求播放，新的 preparePlayer 若把它清掉会让接收方永远不开始播放
            autoPlayWhenPrepared = autoPlay
        }
        try {
            synchronized(lock) {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                val volume = if (outputSilent) 0f else 1f
                mp.setVolume(volume, volume)
                // 播放期间持有唤醒锁，避免息屏后 CPU 休眠导致播完回调延迟
                runCatching {
                    mp.setWakeMode(context.applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                }
                applyDataSource(mp)
                mp.setOnPreparedListener { preparedPlayer ->
                    var stale = true
                    var startedNow = false
                    var wantStart = false
                    synchronized(lock) {
                        // 这类回调可能晚于 start()/release()：对象不是当前的直接放弃
                        if (player !== preparedPlayer) return@synchronized
                        stale = false
                        prepared = true
                        loading = false
                        val total = preparedPlayer.duration.toLong()
                        if (total > 0) durationMs = total
                        if (positionMs > 0L) {
                            runCatching { preparedPlayer.seekTo(positionMs.toInt()) }
                        }
                        wantStart = autoPlayWhenPrepared || pendingResume
                        if (wantStart) {
                            pendingResume = false
                            autoPlayWhenPrepared = false
                        }
                    }
                    if (!stale) {
                        // 本地源已就绪：一起听模式下通知对端，并决定是否等对端也准备好
                        sourceReadyListener?.invoke(song)
                        if (wantStart) {
                            if (syncStartGate?.invoke(song) == true) {
                                synchronized(lock) {
                                    if (player === preparedPlayer && prepared && !isPlaying) {
                                        deferredStartKey = song.key
                                    }
                                }
                            } else {
                                synchronized(lock) {
                                    if (player === preparedPlayer && prepared &&
                                        deferredStartKey != song.key
                                    ) {
                                        runCatching {
                                            preparedPlayer.start()
                                            isPlaying = true
                                            startedNow = true
                                        }
                                    }
                                }
                            }
                        }
                        if (startedNow) statsLastTickAt = SystemClock.elapsedRealtime()
                        // 准备完成后才能拿到真实时长，补一次系统媒体信息
                        media.updateMetadata(song, durationMs)
                        publishMedia()
                        if (startedNow && !currentStartSilent) notifyChanged()
                    }
                }
                mp.setOnCompletionListener {
                    statsOnCompletion()
                    // 定时停止选了「延长到整首歌播完」：这首放完就停，不再切下一首
                    if (stopAtTrackEnd) {
                        stopAtTrackEnd = false
                        positionMs = durationMs
                        lyricPositionMs = durationMs
                        pause()
                        return@setOnCompletionListener
                    }
                    // 单曲循环：直接从头重播当前曲目
                    if (playMode == PlayMode.RepeatOne) {
                        positionMs = 0L
                        lyricPositionMs = 0L
                        statsPlayCounted = false
                        statsLastTickAt = SystemClock.elapsedRealtime()
                        synchronized(lock) {
                            runCatching {
                                player?.seekTo(0)
                                player?.start()
                            }
                            isPlaying = true
                            autoPlayWhenPrepared = false
                        }
                        saveState()
                        publishMedia()
                        if (autoAdvanceAllowed?.invoke() != false) notifyChanged()
                    } else if (autoAdvanceAllowed?.invoke() == false) {
                        // 一起听 / 流转时只由一端负责自动切歌，另一端等同步快照
                        isPlaying = false
                        publishMedia()
                    } else {
                        nextInternal()
                    }
                }
                mp.setOnErrorListener { _, what, extra ->
                    isPlaying = false
                    loading = false
                    Log.w("MizuPlayer", "MediaPlayer 错误 key=${song.key} what=$what extra=$extra")
                    InterconnectDebug.log(context, "MediaPlayer 错误 key=${song.key} what=$what extra=$extra")
                    publishMedia()
                    true
                }
                mp.prepareAsync()
            }
        } catch (t: Throwable) {
            loading = false
            error = t.message ?: "无法播放该文件"
            isPlaying = false
        }
    }

    private fun releasePlayer() {
        synchronized(lock) {
            val mp = player
            player = null
            prepared = false
            pendingResume = false
            pendingSeekTargetMs = null
            pendingSeekAtElapsedMs = 0L
            autoPlayWhenPrepared = false
            deferredStartKey = null
            runCatching {
                mp?.setOnPreparedListener(null)
                mp?.setOnCompletionListener(null)
                mp?.setOnErrorListener(null)
                mp?.reset()
                mp?.release()
            }
        }
        isPlaying = false
    }

    /** 当前歌曲的音频源如果已经准备好，重新通知互联层（切换到一起听或重连后补发就绪握手） */
    fun notifySourceReadyAgain() {
        val song = current ?: return
        val ready = synchronized(lock) { player != null && prepared }
        if (!ready) return
        sourceReadyListener?.invoke(song)
    }

    /** 一起听就绪握手完成后由互联层放行，开始播放当前等待中的歌曲 */
    fun allowDeferredStart(key: String) {
        var started = false
        synchronized(lock) {
            if (deferredStartKey != key) return
            deferredStartKey = null
            val mp = player
            if (mp != null && prepared && !isPlaying) {
                runCatching {
                    mp.start()
                    isPlaying = true
                    started = true
                }
            }
        }
        if (started) {
            publishMedia()
            notifyChanged()
        }
    }

    /** 应用对端同步过来的播放状态与队列（不再触发本机回发） */
    fun applyRemoteSnapshot(snap: PlaybackSnapshot) {
        applyingRemote = true
        try {
            continuousTailKey = null
            playMode = snap.playMode
            baseQueue = if (snap.playMode == PlayMode.Shuffle) snap.queue.toList() else null
            val remoteCurrent = snap.current
            if (remoteCurrent == null) {
                if (current != null) {
                    clearPlaybackInternal()
                } else {
                    queue = snap.queue
                    isPlaying = false
                }
                return
            }
            val localCurrent = current
            if (localCurrent == null || localCurrent.key != remoteCurrent.key) {
                queue = snap.queue
                start(remoteCurrent, autoPlay = snap.isPlaying, startAtMs = snap.positionMs)
            } else {
                // 同一首：保留本机当前对象（可能已经解析了本地文件或在线地址）
                queue = snap.queue.map { if (it.key == localCurrent.key) localCurrent else it }
                val hasPlayer = synchronized(lock) { player != null }
                val targetPos = snap.positionMs.coerceAtLeast(0L)
                if (snap.isPlaying) {
                    if (!isPlaying) {
                        // 先把进度对齐到对端位置，再放行播放，避免从头开始
                        if (abs(positionMs - targetPos) > 300L ||
                            synchronized(lock) { !prepared }
                        ) {
                            seekInternal(targetPos)
                        }
                        if (hasPlayer) {
                            resume()
                        } else {
                            synchronized(lock) { pendingResume = true }
                        }
                    } else {
                        val currentPos = synchronized(lock) {
                            val mp = player
                            if (mp != null && prepared) {
                                runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
                            } else {
                                positionMs
                            }
                        }
                        if (abs(currentPos - targetPos) > 1200L) {
                            seekInternal(targetPos)
                        }
                    }
                } else {
                    deferredStartKey = null
                    if (hasPlayer) {
                        if (isPlaying) pause()
                        else synchronized(lock) { autoPlayWhenPrepared = false; pendingResume = false }
                    } else {
                        synchronized(lock) { autoPlayWhenPrepared = false; pendingResume = false }
                    }
                    seekInternal(targetPos)
                }
            }
        } finally {
            applyingRemote = false
        }
    }

    /**
     * 网易云一起听：应用房间队列与播放状态。
     * 队列按房间顺序原样保存（随机模式下也不重新打乱），currentSong 为空时只更新队列。
     * 应用过程不触发一起听状态回调，避免把远端指令又上报回房间。
     */
    fun applyTogetherPlayback(
        songs: List<Song>,
        currentSong: Song?,
        playing: Boolean,
        targetPositionMs: Long = 0L
    ) {
        applyingTogether = true
        try {
            continuousTailKey = null
            val targetPos = targetPositionMs.coerceAtLeast(0L)
            baseQueue = if (playMode == PlayMode.Shuffle) songs else null
            if (currentSong == null) {
                queue = songs
                return
            }
            val localCurrent = current
            if (localCurrent == null || localCurrent.key != currentSong.key) {
                queue = songs.ifEmpty { listOf(currentSong) }
                start(currentSong, autoPlay = playing, startAtMs = targetPos)
                return
            }
            // 同一首：保留本机当前对象，只更新队列顺序与播放状态
            val merged = songs.map { if (it.key == localCurrent.key) localCurrent else it }
            queue = merged.ifEmpty { listOf(localCurrent) }
            val hasPlayer = synchronized(lock) { player != null }
            if (playing) {
                if (!isPlaying) {
                    if (abs(positionMs - targetPos) > 300L || !hasPlayer) {
                        seekInternal(targetPos)
                    }
                    if (hasPlayer) {
                        resume()
                    } else {
                        synchronized(lock) { pendingResume = true }
                    }
                } else if (abs(positionMs - targetPos) > 1500L) {
                    seekInternal(targetPos)
                }
            } else {
                deferredStartKey = null
                if (hasPlayer) {
                    if (isPlaying) {
                        pause()
                    } else {
                        synchronized(lock) {
                            autoPlayWhenPrepared = false
                            pendingResume = false
                        }
                    }
                } else {
                    synchronized(lock) {
                        autoPlayWhenPrepared = false
                        pendingResume = false
                    }
                }
                if (abs(positionMs - targetPos) > 300L) {
                    seekInternal(targetPos)
                }
            }
        } finally {
            applyingTogether = false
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
        if (current?.key != songKey || !isPlaying) return
        val target = position.coerceAtLeast(0L)
        val now = synchronized(lock) {
            val mp = player
            if (mp != null && prepared) {
                runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
            } else {
                positionMs
            }
        }
        if (abs(now - target) <= 800L) return
        applyingRemote = true
        try {
            positionMs = target
            lyricPositionMs = target
            synchronized(lock) {
                val mp = player
                if (mp != null && prepared) runCatching { mp.seekTo(target.toInt()) }
            }
            publishMedia(repost = false)
        } finally {
            applyingRemote = false
        }
    }
}
