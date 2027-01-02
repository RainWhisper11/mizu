package com.rainw.mizu.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.FuriganaOverrides
import com.rainw.mizu.desktop.data.Lyrics
import com.rainw.mizu.desktop.data.LyricsLoader
import com.rainw.mizu.desktop.data.LyricsParser
import com.rainw.mizu.desktop.data.OnlineLyrics
import com.rainw.mizu.desktop.data.PlayMode
import com.rainw.mizu.desktop.data.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 桌面端播放控制器适配层：把 DesktopPlayer 包装成与手机端播放页一致的接口，
 * 让 Windows 版可以直接复用手机端的 pad 播放页和歌词界面。
 */
class PlayerController(val player: DesktopPlayer) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val current: Song? get() = player.current
    val queue: List<Song> get() = player.queue
    val isPlaying: Boolean get() = player.isPlaying
    val positionMs: Long get() = player.positionMs
    val lyricPositionMs: Long get() = player.lyricPositionMs
    val durationMs: Long get() = player.durationMs
    val playMode: PlayMode get() = player.playMode

    var lyrics by mutableStateOf<Lyrics?>(null)
        private set

    var loading by mutableStateOf(false)
        private set

    /** 定时停止的到期时间戳（毫秒），0 表示未开启 */
    var sleepTimerEndsAt by mutableStateOf(0L)
        private set

    /** 本次定时设置的总时长（毫秒），用于显示剩余时间进度 */
    var sleepTimerTotalMs by mutableStateOf(0L)
        private set

    private var lyricsJob: Job? = null
    private var sleepJob: Job? = null

    init {
        scope.launch {
            // key 不变时 filePath 也可能从空变成互联缓存文件，必须一起监听才能重新读取内嵌歌词 / .lrc
            var lastKey: String? = null
            snapshotFlow { player.current?.let { it.key to it.filePath } }
                .distinctUntilChanged()
                .collect { _ ->
                    val song = player.current
                    val key = song?.key
                    // 联网歌曲只是拿到了缓存文件路径：已加载的歌词仍然有效，不重新走网络、不闪「正在加载...」；
                    // 对端本地歌曲仍需按新拿到的缓存文件重新读内嵌歌词 / 同名 .lrc
                    if (song != null && song.isOnline && key == lastKey) return@collect
                    lastKey = key
                    lyricsJob?.cancel()
                    if (song == null) {
                        lyrics = null
                        loading = false
                        FuriganaOverrides.setActive(emptyMap())
                        return@collect
                    }
                    lyrics = null
                    loading = true
                    // 有用户手改过的假名标注时直接用它，不再走自动分词
                    if (useOverride(song)) {
                        loading = false
                        return@collect
                    }
                    FuriganaOverrides.setActive(emptyMap())
                    lyricsJob = launch { loadDefaultLyrics(song) }
                }
        }
    }

    /** 有用户手改过的假名标注时直接用它；返回 false 表示没有存档（或存档解析不出歌词） */
    private fun useOverride(song: Song): Boolean {
        val saved = FuriganaOverrides.saved(song.key) ?: return false
        val (base, spans) = FuriganaOverrides.decode(saved)
        val data = LyricsParser.parse(base) ?: return false
        FuriganaOverrides.setActive(spans)
        lyrics = data
        return true
    }

    /** 编辑歌词弹窗按需读取任意歌曲的默认歌词（当前歌曲直接复用已加载的） */
    suspend fun loadLyricsForEdit(song: Song): Lyrics? {
        if (player.current?.key == song.key) lyrics?.let { return it }
        val local = withContext(Dispatchers.IO) {
            runCatching { LyricsLoader.load(song) }.getOrNull()
        }
        if (local != null) return local
        return withContext(Dispatchers.IO) {
            runCatching { OnlineLyrics.load(song) }.getOrNull()
        }
    }

    /** 假名编辑保存 / 恢复自动之后，刷新当前歌曲的歌词显示 */
    fun refreshLyrics(song: Song) {
        if (player.current?.key != song.key) return
        lyricsJob?.cancel()
        lyrics = null
        loading = true
        if (useOverride(song)) {
            loading = false
            return
        }
        // 存档已清掉：回到自动分词，重新读一遍原始歌词
        FuriganaOverrides.setActive(emptyMap())
        lyricsJob = scope.launch { loadDefaultLyrics(song) }
    }

    /** 默认歌词加载：先读本地 .lrc / 内嵌歌词；本地没有时再匹配网易云取在线歌词（带缓存） */
    private suspend fun loadDefaultLyrics(song: Song) {
        val local = withContext(Dispatchers.IO) {
            runCatching { LyricsLoader.load(song) }.getOrNull()
        }
        if (player.current?.key != song.key) return
        if (local != null) {
            lyrics = local
            loading = false
            return
        }
        val online = withContext(Dispatchers.IO) {
            runCatching { OnlineLyrics.load(song) }.getOrNull()
        }
        if (player.current?.key == song.key) {
            lyrics = online
            loading = false
        }
    }

    fun toggle() = player.toggle()
    fun next() = player.next()
    fun previous() = player.previous()
    fun seekTo(ms: Long) = player.seekTo(ms)
    fun cyclePlayMode() = player.cyclePlayMode()

    val heartbeatMode: Boolean get() = player.heartbeatMode
    fun useHeartbeatMode(on: Boolean) = player.useHeartbeatMode(on)
    fun replaceQueueKeepingCurrent(songs: List<Song>) = player.replaceQueueKeepingCurrent(songs)
    fun clearQueue() = player.clearQueue()
    fun playFromQueue(song: Song) = player.playFromQueue(song)
    fun playAt(index: Int) = player.playAt(index)
    fun moveInQueue(from: Int, to: Int) = player.moveInQueue(from, to)
    fun removeFromQueue(index: Int) = player.removeFromQueue(index)
    fun removeFromQueue(song: Song) = player.removeFromQueue(song)

    /** 当前正在唱的那一行（用于迷你播放条滚动歌词） */
    fun currentLyric(leadMs: Long): com.rainw.mizu.desktop.data.LyricLine? {
        val data = lyrics ?: return null
        if (!data.synced) return null
        val index = data.indexAt(lyricPositionMs + leadMs)
        if (index < 0) return null
        return data.lines.getOrNull(index)?.takeIf { it.text.isNotBlank() }
    }

    fun currentLyricLine(leadMs: Long): String? = currentLyric(leadMs)?.text

    /** 设置定时停止，extendToTrackEnd 为 true 时表示播完当前歌曲后停止 */
    fun setSleepTimer(minutes: Int, extendToTrackEnd: Boolean) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            sleepTimerEndsAt = 0L
            sleepTimerTotalMs = 0L
            return
        }
        val total = minutes * 60_000L
        sleepTimerEndsAt = System.currentTimeMillis() + total
        sleepTimerTotalMs = total
        sleepJob = scope.launch {
            delay(total)
            sleepTimerEndsAt = 0L
            sleepTimerTotalMs = 0L
            if (player.isPlaying) player.toggle()
        }
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        sleepTimerEndsAt = 0L
        sleepTimerTotalMs = 0L
    }
}
