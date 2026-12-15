package com.rainw.saltui.data

import android.content.ContentUris
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 播放模式：列表循环 / 单曲循环 / 列表随机 */
enum class PlayMode(val label: String) {
    ListRepeat("列表循环"),
    RepeatOne("单曲循环"),
    Shuffle("列表随机")
}

/** 心动模式：当前歌之后剩余不超过这么多首时续拉 */
private const val HEARTBEAT_REFILL_THRESHOLD = 3

class PlayerController(private val context: Context) {
    private var player: MediaPlayer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lyricJob: Job? = null
    private var lastSaveAt = 0L
    private var restoreTried = false

    // MediaPlayer 不是线程安全的：轮询在后台线程，播放控制在主线程，
    // 所有对它的调用都必须串行化，否则 start() 会偶发失败
    private val lock = Any()
    private var prepared = false
    private var pendingResume = false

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

    // 进入随机模式前的原始队列顺序，切回循环模式时恢复
    private var baseQueue: List<Song>? = null

    fun cyclePlayMode() {
        applyPlayMode(
            when (playMode) {
                PlayMode.ListRepeat -> PlayMode.RepeatOne
                PlayMode.RepeatOne -> PlayMode.Shuffle
                PlayMode.Shuffle -> PlayMode.ListRepeat
            }
        )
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
        // 手动开始播放新的内容：退出心动模式的自动续拉
        heartbeatMode = false
        val source = if (list.isEmpty()) listOf(song) else list
        // 随机模式下新队列也要立即打乱，并记下原始顺序
        if (playMode == PlayMode.Shuffle) {
            baseQueue = source
            queue = listOf(song) + source.filter { it.key != song.key }.shuffled()
        } else {
            baseQueue = null
            queue = source
        }
        val playing = current
        if (playing != null && playing.key == song.key) {
            if (!isPlaying) resume()
            return
        }
        start(song)
    }

    /** 心动模式：保留当前播放这首，从下一首开始接推荐的队列（不打断正在播放的歌） */
    fun replaceQueueKeepingCurrent(songs: List<Song>) {
        val playing = current
        if (playing == null) {
            if (songs.isNotEmpty()) play(songs.first(), songs)
            return
        }
        val rest = songs.filter { it.key != playing.key }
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
        if (player == null) return
        if (isPlaying) pause() else resume()
    }

    private fun pause() {
        synchronized(lock) {
            runCatching { player?.pause() }
        }
        isPlaying = false
        saveState()
        publishMedia()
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

    /** 冷启动恢复：只准备音频并定位到上次进度，保持暂停 */
    fun restore(songs: List<Song>) {
        if (restoreTried || current != null || songs.isEmpty()) return
        restoreTried = true
        val key = PlaybackStore.songKey(context) ?: return
        val song = songs.firstOrNull { it.key == key } ?: return
        queue = songs
        start(song, autoPlay = false, startAtMs = PlaybackStore.position(context))
    }

    fun seekTo(ms: Long) {
        positionMs = ms.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        synchronized(lock) {
            if (player == null || !prepared) return
            runCatching { player?.seekTo(positionMs.toInt()) }
        }
        saveState()
        publishMedia(repost = false)
    }

    fun next() {
        val song = current ?: return
        if (queue.isEmpty()) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        // 队列顺序本身就是最终播放顺序（随机模式已在切换时打乱）
        val next = queue[(index + 1) % queue.size]
        start(next)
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
        val song = current ?: return
        if (queue.isEmpty()) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        val prev = queue[(index - 1 + queue.size) % queue.size]
        start(prev)
    }

    /** 从播放队列里点歌：保持当前队列顺序，直接切歌 */
    fun playFromQueue(song: Song) {
        if (song.key == current?.key) {
            if (!isPlaying) resume()
            return
        }
        start(song)
    }

    /**
     * 把歌曲设为下一首播放：若已在队列中则移动到当前歌曲之后，否则插入到其后。
     * 随机模式下同步维护原始顺序，切回循环模式时顺序依然合理。
     */
    fun playNext(song: Song) {
        val playing = current
        if (playing == null) {
            // 还没有在播放的歌曲：直接开始播放这首歌
            play(song, queue.ifEmpty { listOf(song) })
            return
        }
        val rest = queue.filter { it.key != song.key && it.key != playing.key }
        queue = listOf(playing, song) + rest
        baseQueue = baseQueue?.let { base ->
            val anchor = base.indexOfFirst { it.key == playing.key }
            val without = base.filter { it.key != song.key }
            if (anchor >= 0) {
                without.toMutableList().apply { add(anchor + 1, song) }
            } else {
                without + song
            }
        }
    }

    fun removeFromQueue(song: Song) {
        if (queue.size <= 1) return
        val index = queue.indexOfFirst { it.key == song.key }
        if (index < 0) return
        queue = queue.filterIndexed { i, _ -> i != index }
    }

    /** 把歌曲追加到播放队列末尾；已在队列里则移动到末尾 */
    fun enqueue(song: Song) {
        val playing = current
        if (playing == null) {
            // 还没有在播放的歌曲：直接开始播放这首歌
            play(song, listOf(song))
            return
        }
        queue = queue.filter { it.key != song.key } + song
        baseQueue = baseQueue?.let { base -> base.filter { it.key != song.key } + song }
    }

    /** 长按拖动排序：把 from 位置的歌曲移动到 to 位置 */
    fun moveInQueue(from: Int, to: Int) {
        if (from == to) return
        if (from !in queue.indices || to !in queue.indices) return
        val list = queue.toMutableList()
        val song = list.removeAt(from)
        list.add(to, song)
        queue = list
    }

    /** 清空队列，只保留正在播放的歌曲 */
    fun clearQueue() {
        val song = current ?: return
        queue = listOf(song)
    }

    /** 调试用：清空当前播放状态，让底栏回到「未在播放」 */
    fun clearPlayback() {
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
        // 清掉上次播放记录，重启后也不会再恢复这首歌
        PlaybackStore.save(context, null, 0L)
        publishMedia()
    }

    fun syncPosition() {
        synchronized(lock) {
            val mp = player
            if (mp != null && prepared && isPlaying) {
                runCatching {
                    positionMs = mp.currentPosition.toLong()
                    lyricPositionMs = positionMs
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
    }

    /** 高频刷新歌词位置：不落盘，也不影响进度条用的 positionMs */
    fun syncLyricPosition() {
        synchronized(lock) {
            val mp = player
            if (mp != null && prepared && isPlaying) {
                runCatching { lyricPositionMs = mp.currentPosition.toLong() }
            }
        }
    }

    /** 当前歌词行，使用高频位置，底栏不受进度条每秒刷新限制 */
    fun currentLyricLine(leadMs: Long = 0L): String? {
        val data = lyrics ?: return null
        return data.lineAt(lyricPositionMs + leadMs)
    }

    fun release() {
        saveState()
        lyricJob?.cancel()
        sleepJob?.cancel()
        releasePlayer()
        media.release()
    }

    private fun resume() {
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
            }
        }
        publishMedia()
    }

    private fun start(song: Song, autoPlay: Boolean = true, startAtMs: Long = 0L) {
        releasePlayer()
        current = song
        // 记录最近播放（媒体库的播放记录页）
        PlayHistoryStore.record(context, song)
        positionMs = startAtMs.coerceAtLeast(0L)
        lyricPositionMs = positionMs
        durationMs = song.durationMs
        isPlaying = false
        error = null
        lyrics = null
        loading = false
        saveState()
        media.updateMetadata(song)
        publishMedia()
        // 上一首的自定义标注不能带到下一首
        FuriganaOverrides.setActive(emptyMap())

        lyricJob?.cancel()
        // 联网歌曲：先解析真实播放地址，再交给 MediaPlayer 流式播放
        if (song.onlineId != null) {
            startOnline(song, autoPlay, startAtMs)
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

    /** 联网歌曲：并行解析播放地址与歌词，拿到地址后立刻开播 */
    private fun startOnline(song: Song, autoPlay: Boolean, startAtMs: Long) {
        val raw = song.remoteJson
        if (raw.isNullOrBlank()) {
            error = "缺少在线歌曲信息"
            return
        }
        loading = true
        publishMedia()

        lyricJob = scope.launch {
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
                publishMedia()
                return@launch
            }
            preparePlayer(song, autoPlay, startAtMs) { mp -> mp.setDataSource(url) }
        }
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
            pendingResume = false
        }
        try {
            synchronized(lock) {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                applyDataSource(mp)
                mp.setOnPreparedListener { preparedPlayer ->
                    var stale = true
                    synchronized(lock) {
                        if (player !== preparedPlayer) return@synchronized
                        stale = false
                        prepared = true
                        loading = false
                        val total = preparedPlayer.duration.toLong()
                        if (total > 0) durationMs = total
                        if (startAtMs > 0L) {
                            runCatching { preparedPlayer.seekTo(startAtMs.toInt()) }
                        }
                        if (autoPlay || pendingResume) {
                            pendingResume = false
                            runCatching {
                                preparedPlayer.start()
                                isPlaying = true
                            }
                        }
                    }
                    if (!stale) {
                        // 准备完成后才能拿到真实时长，补一次系统媒体信息
                        media.updateMetadata(song, durationMs)
                        publishMedia()
                    }
                }
                mp.setOnCompletionListener {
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
                        synchronized(lock) {
                            runCatching {
                                player?.seekTo(0)
                                player?.start()
                            }
                            isPlaying = true
                        }
                        saveState()
                        publishMedia()
                    } else {
                        next()
                    }
                }
                mp.setOnErrorListener { _, _, _ ->
                    isPlaying = false
                    loading = false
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
}
