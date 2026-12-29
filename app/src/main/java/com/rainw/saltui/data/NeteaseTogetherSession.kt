package com.rainw.saltui.data

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs

/**
 * 网易云一起听会话：脱离页面存在，进入房间后持续轮询房间状态与指令，
 * 把房间队列同步到原生播放器队列，并把原生播放器的切歌 / 上一曲 / 下一曲 /
 * 播放暂停 / 拖动进度等操作上报回网易云房间。
 */
class NeteaseTogetherSession(
    context: Context,
    private val player: PlayerController,
    private val librarySongs: () -> List<Song>
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val reportMutex = Mutex()

    var room by mutableStateOf<TogetherRoom?>(null)
        private set
    var playback by mutableStateOf(TogetherPlayback(emptyList(), null))
        private set
    var songCache by mutableStateOf<Map<Long, Song>>(emptyMap())
        private set
    var selfUid by mutableStateOf(0L)
        private set
    /** 连续轮询失败时的提示文案 */
    var message by mutableStateOf<String?>(null)
        private set
    /** 网易云 id → 可用于展示 / 播放的歌曲（优先本机已绑定的本地文件） */
    var resolvedSongs by mutableStateOf<Map<Long, Song>>(emptyMap())
        private set

    /** 当前一起听歌曲：优先看原生播放器正在播放的歌，没有时退回房间指令目标 */
    val currentId: Long?
        get() = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
            ?: playback.command?.targetSongId

    val currentSong: Song?
        get() {
            val cur = player.current
            val id = currentId ?: return null
            if (cur != null && NeteasePlaylists.wyIdOf(appContext, cur) == id) return cur
            return resolvedSongs[id] ?: songCache[id]
        }

    val playing: Boolean
        get() = player.isPlaying

    private var pollJob: Job? = null
    private var released = false
    private var clientSeq = 0L
    private var playlistVersion = 0L
    private var lastSeq = 0L

    // 最近一次与房间同步后的队列，用于判断房间队列或本机队列是否变化
    private var syncedIds: List<Long> = emptyList()
    private var syncedSongs: List<Song> = emptyList()

    // 本机最近一次同步给房间的播放状态，用于区分变化类型、避免重复上报
    private var lastReportedSongId: Long? = null
    private var lastReportedPlaying = false
    private var lastReportedPositionMs = 0L
    private var pendingSeekMs: Long? = null

    init {
        player.togetherCommandInterceptor = { cmd -> onInterceptCommand(cmd) }
        player.togetherStateListener = { onPlayerStateChanged() }
    }

    fun release() {
        released = true
        pollJob?.cancel()
        pollJob = null
        player.togetherCommandInterceptor = null
        player.togetherStateListener = null
        scope.cancel()
    }

    /** 进入一起听页时检查是否已经在房间里；刚点过退出的房间不自动接回 */
    suspend fun refreshStatus() {
        if (room != null) return
        val cookie = NeteaseAccountStore.cookie(appContext)
        if (cookie.isBlank()) return
        val status = runCatching { NeteaseTogether.status(appContext) }.getOrNull() ?: return
        val found = status.room
        if (status.inRoom && found != null && found.roomId != NeteaseTogether.leftRoom(appContext)) {
            val uid = withContext(Dispatchers.IO) {
                runCatching { NeteaseHeartbeat.accountId(cookie) }.getOrDefault(0L)
            }
            withContext(Dispatchers.Main.immediate) { activate(found, uid) }
        }
    }

    /** 接受邀请并开始同步；失败抛出可直接展示的异常 */
    suspend fun join(roomId: String, inviterId: Long): TogetherRoom {
        val cookie = NeteaseTogether.requireCookie(appContext)
        val check = NeteaseTogether.checkRoom(appContext, roomId)
        if (!check.joinable) {
            throw IOException(check.message.ifBlank { "房间已失效或无法加入" })
        }
        val joined = NeteaseTogether.acceptInvitation(appContext, roomId, inviterId)
        val uid = withContext(Dispatchers.IO) {
            runCatching { NeteaseHeartbeat.accountId(cookie) }.getOrDefault(0L)
        }
        withContext(Dispatchers.Main.immediate) { activate(joined, uid) }
        return joined
    }

    /** 退出一起听：先本地立即退出并持久化记录，再通知服务端结束房间 */
    suspend fun leaveRoom(): String {
        val current = room ?: throw IOException("当前没有加入一起听")
        val host = selfUid != 0L && current.creatorId == selfUid
        // 先清本地会话：停止轮询与队列覆盖，并持久化记下已退出房间，重启后不会自动接回
        withContext(Dispatchers.Main.immediate) { clearRoom() }
        val failure = runCatching {
            withContext(Dispatchers.IO) { NeteaseTogether.endRoom(appContext, current.roomId) }
        }.exceptionOrNull()
        if (host) {
            if (failure != null) throw failure
            return "已结束一起听"
        }
        // 成员退出：服务端可能不接受 end，但本地已持久化记录退出
        return if (failure == null) "已退出一起听" else "已退出一起听同步"
    }

    /** 点击房间播放列表里的某首歌：立即本机切歌并上报房间 */
    fun selectRoomSong(wyId: Long) {
        val roomId = room?.roomId ?: return
        val currentId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        if (currentId == wyId) return
        val ids = playback.songIds
        if (wyId !in ids) return
        val localByWy = localBoundSongs()
        val queueSongs = ids.mapNotNull { id -> localByWy[id] ?: songCache[id] }
        val target = localByWy[wyId] ?: songCache[wyId]
        if (target == null) {
            // 目标歌曲详情还没拉到：异步补齐后再切
            scope.launch {
                val fetched = withContext(Dispatchers.IO) {
                    runCatching { NeteaseTogether.songsByIds(appContext, listOf(wyId)) }
                        .getOrDefault(emptyList())
                }
                val song = fetched.firstOrNull() ?: return@launch
                if (released || room?.roomId != roomId || wyId !in playback.songIds) {
                    return@launch
                }
                songCache = songCache + (wyId to song)
                resolvedSongs = songCache + localBoundSongs()
                val refreshedIds = playback.songIds
                val map = localBoundSongs()
                val queue = refreshedIds.mapNotNull { id -> map[id] ?: songCache[id] }
                switchToRoomSong(
                    roomId = roomId,
                    wyId = wyId,
                    target = song,
                    songIds = refreshedIds,
                    queueSongs = queue,
                    formerId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) } ?: -1L
                )
            }
            return
        }
        switchToRoomSong(
            roomId = roomId,
            wyId = wyId,
            target = target,
            songIds = ids,
            queueSongs = queueSongs,
            formerId = currentId ?: -1L
        )
    }

    private fun activate(newRoom: TogetherRoom, uid: Long) {
        pollJob?.cancel()
        pollJob = null
        NeteaseTogether.clearLeftRoom(appContext)
        selfUid = uid
        room = newRoom
        playback = TogetherPlayback(emptyList(), null)
        songCache = emptyMap()
        resolvedSongs = emptyMap()
        message = null
        clientSeq = 0L
        playlistVersion = 0L
        lastSeq = 0L
        syncedIds = emptyList()
        syncedSongs = emptyList()
        pendingSeekMs = null
        val currentId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        lastReportedSongId = currentId
        lastReportedPlaying = player.isPlaying
        lastReportedPositionMs = player.positionMs
        startPolling(newRoom.roomId)
    }

    private fun clearRoom() {
        // 记下已退出的房间，避免重启或再次进入页面时被服务端残留状态自动接回
        room?.roomId?.let { NeteaseTogether.markLeftRoom(appContext, it) }
        pollJob?.cancel()
        pollJob = null
        room = null
        playback = TogetherPlayback(emptyList(), null)
        songCache = emptyMap()
        resolvedSongs = emptyMap()
        message = null
        syncedIds = emptyList()
        syncedSongs = emptyList()
        pendingSeekMs = null
    }

    private fun startPolling(roomId: String) {
        pollJob = scope.launch {
            var tick = 0
            var lastHeartbeatAt = 0L
            var failures = 0
            var statusFailures = 0
            while (isActive && room?.roomId == roomId) {
                val cookie = NeteaseAccountStore.cookie(appContext)
                if (cookie.isBlank()) {
                    clearRoom()
                    return@launch
                }
                try {
                    // 每两轮（约 6 秒）核对一次房间状态：房间被结束 / 关闭 / 只剩自己时自动退出，
                    // 避免旧房间的播放列表继续覆盖本机队列；状态接口报错时也重试后自动退出
                    if (tick % 2 == 0 || statusFailures > 0) {
                        var expired = false
                        val status = try {
                            withContext(Dispatchers.IO) { NeteaseTogether.status(appContext) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            expired = NeteaseSession.isExpired(e)
                            null
                        }
                        if (status == null) {
                            if (expired) {
                                clearRoom()
                                return@launch
                            }
                            statusFailures++
                            if (statusFailures >= 2) {
                                Toast.makeText(appContext, "一起听房间已结束", Toast.LENGTH_SHORT).show()
                                clearRoom()
                                return@launch
                            }
                            tick++
                            delay(3_000L)
                            continue
                        }
                        statusFailures = 0
                        val latest = status.room
                        val alone = selfUid != 0L && latest != null &&
                            latest.members.isNotEmpty() &&
                            latest.members.none { it.userId != selfUid }
                        if (!status.inRoom || latest == null || alone) {
                            Toast.makeText(appContext, "一起听房间已结束", Toast.LENGTH_SHORT).show()
                            clearRoom()
                            return@launch
                        }
                        room = latest
                    }
                    val pb = withContext(Dispatchers.IO) { NeteaseTogether.playback(appContext, roomId) }
                    playback = pb
                    syncRoomPlayback(pb)
                    val now = System.currentTimeMillis()
                    if (now - lastHeartbeatAt >= 15_000L) {
                        lastHeartbeatAt = now
                        val songId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
                            ?: pb.command?.targetSongId
                            ?: 0L
                        val playing = player.isPlaying
                        val pos = player.positionMs
                        val ended = withContext(Dispatchers.IO) {
                            try {
                                NeteaseTogether.heartbeat(appContext, roomId, songId, playing, pos)
                                false
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: TogetherRoomEndedException) {
                                true
                            } catch (e: Exception) {
                                // 登录失效也要结束同步
                                NeteaseSession.isExpired(e)
                            }
                        }
                        if (ended) {
                            Toast.makeText(appContext, "一起听房间已结束", Toast.LENGTH_SHORT).show()
                            clearRoom()
                            return@launch
                        }
                    }
                    message = null
                    failures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    if (failures >= 5) {
                        Toast.makeText(
                            appContext,
                            "一起听同步中断：${e.message ?: "网络异常"}",
                            Toast.LENGTH_SHORT
                        ).show()
                        clearRoom()
                        return@launch
                    }
                }
                tick++
                delay(3_000L)
            }
        }
    }

    /** 把房间队列与播放指令同步到原生播放器 */
    private suspend fun syncRoomPlayback(pb: TogetherPlayback) {
        val targetId = pb.command?.targetSongId
        var localByWy = localBoundSongs()
        val needed = (pb.songIds + listOfNotNull(targetId))
            .distinct()
            .filter { it !in songCache && it !in localByWy }
        var fetchedAny = false
        if (needed.isNotEmpty()) {
            val fetched = withContext(Dispatchers.IO) {
                runCatching { NeteaseTogether.songsByIds(appContext, needed) }
                    .getOrDefault(emptyList())
            }
            val added = fetched.mapNotNull { song ->
                NeteasePlaylists.wyIdOf(appContext, song)?.let { it to song }
            }.toMap()
            if (added.isNotEmpty()) {
                songCache = songCache + added
                fetchedAny = true
            }
        }
        localByWy = localBoundSongs()
        val merged = songCache + localByWy
        if (resolvedSongs != merged) resolvedSongs = merged

        val desired = pb.songIds.mapNotNull { id -> localByWy[id] ?: songCache[id] }
        val idsChanged = pb.songIds != syncedIds
        val songsChanged = desired.map { it.key } != syncedSongs.map { it.key }
        if (fetchedAny || idsChanged || songsChanged ||
            (pb.songIds.isNotEmpty() && syncedSongs.isEmpty())
        ) {
            syncedSongs = desired
            syncedIds = pb.songIds
        }
        val queueChanged = player.queue.map { it.key } != syncedSongs.map { it.key }
        if (syncedSongs.isNotEmpty() && (fetchedAny || idsChanged || songsChanged || queueChanged)) {
            val cur = player.current
            val curInQueue = cur != null && syncedSongs.any { it.key == cur.key }
            player.applyTogetherPlayback(
                songs = syncedSongs,
                currentSong = if (curInQueue) cur else null,
                playing = player.isPlaying,
                targetPositionMs = player.positionMs
            )
        }

        val command = pb.command
        if (command != null && command.serverSeq > lastSeq) {
            lastSeq = command.serverSeq
            followRoomCommand(command, pb.songIds)
        }
    }

    /** 跟随房间播放指令：切歌 / 播放 / 暂停 / 校正进度 */
    private suspend fun followRoomCommand(command: TogetherCommand, roomIds: List<Long>) {
        val targetId = command.targetSongId
        var localByWy = localBoundSongs()
        val currentId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        if (targetId != null && targetId > 0L && targetId != currentId) {
            val target = localByWy[targetId] ?: songCache[targetId] ?: runCatching {
                withContext(Dispatchers.IO) {
                    NeteaseTogether.songsByIds(appContext, listOf(targetId)).firstOrNull()
                }
            }.getOrNull() ?: return
            if (targetId !in songCache) {
                songCache = songCache + (targetId to target)
                resolvedSongs = songCache + localByWy
            }
            var songs = roomIds.mapNotNull { id -> localByWy[id] ?: songCache[id] }
            if (songs.none { it.key == target.key }) songs = songs + target
            val playing = command.playing ?: true
            val progress = command.progressMs.coerceAtLeast(0L)
            syncedIds = roomIds
            syncedSongs = songs
            player.applyTogetherPlayback(
                songs = songs,
                currentSong = target,
                playing = playing,
                targetPositionMs = progress
            )
            lastReportedSongId = targetId
            lastReportedPlaying = playing
            lastReportedPositionMs = progress
            return
        }
        if (targetId == null || targetId == currentId) {
            val cur = player.current ?: return
            localByWy = localBoundSongs()
            var songs = roomIds.mapNotNull { id -> localByWy[id] ?: songCache[id] }
            if (songs.isEmpty()) songs = listOf(cur)
            if (songs.none { it.key == cur.key }) songs = songs + cur
            val wantPlaying = command.playing ?: player.isPlaying
            val desiredPos = if (command.progressMs > 0L &&
                abs(player.positionMs - command.progressMs) > 10_000L
            ) {
                command.progressMs
            } else {
                player.positionMs
            }
            syncedIds = roomIds
            syncedSongs = songs
            player.applyTogetherPlayback(
                songs = songs,
                currentSong = cur,
                playing = wantPlaying,
                targetPositionMs = desiredPos
            )
            if (targetId != null) {
                lastReportedSongId = targetId
                lastReportedPlaying = wantPlaying
                lastReportedPositionMs = desiredPos
            }
        }
    }

    /** 本地歌曲 key 绑定到网易云 id 的映射：房间队列优先用本机已绑定的本地文件播放 */
    private fun localBoundSongs(): Map<Long, Song> {
        val local = librarySongs().filter { it.onlineId == null && it.ownerId == null }
        if (local.isEmpty()) return emptyMap()
        val matches = OnlineMatchStore.all(appContext)
        if (matches.isEmpty()) return emptyMap()
        val result = HashMap<Long, Song>()
        for (song in local) {
            val matched = matches[song.key] ?: continue
            val id = NeteasePlaylists.wyIdOfMatched(matched) ?: continue
            if (id !in result) result[id] = song
        }
        return result
    }

    /**
     * 本机在房间里的操作拦截：
     * 点歌（play）改为向房间追加歌曲并同步切歌；
     * 修改队列的操作不直接改本机队列，避免和房间队列脱节。
     */
    private fun onInterceptCommand(cmd: PlaybackCommand): Boolean {
        if (released || room == null) return false
        return when (cmd.action) {
            "play", "playFromQueue" -> handleUserPlay(cmd)
            "playNext", "enqueue", "removeFromQueue", "moveInQueue", "clearQueue" -> {
                Toast.makeText(
                    appContext,
                    "网易云一起听时不支持此操作",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
            "seek" -> {
                pendingSeekMs = cmd.positionMs
                false
            }
            else -> false
        }
    }

    /** 本机从媒体库 / 歌单 / 搜索里点歌：只支持网易云歌曲或已绑定网易云链接的本地歌曲 */
    private fun handleUserPlay(cmd: PlaybackCommand): Boolean {
        val roomId = room?.roomId ?: return false
        val song = cmd.song ?: return false
        val wyId = NeteasePlaylists.wyIdOf(appContext, song)
        if (wyId == null) {
            Toast.makeText(
                appContext,
                "一起听仅支持网易云歌曲，本地歌曲请先绑定网易云链接后再切歌",
                Toast.LENGTH_SHORT
            ).show()
            return true
        }
        val localByWy = localBoundSongs()
        val target = localByWy[wyId] ?: songCache[wyId] ?: song
        val currentId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        val former = currentId ?: -1L
        val currentIds = playback.songIds
        val inQueue = wyId in currentIds
        val newIds = if (inQueue) currentIds else currentIds + wyId
        val anchor = newIds.indexOf(wyId)
        var playlistUpdate: PlaylistUpdate? = null
        if (!inQueue) {
            val version = playlistVersion + 1
            playlistVersion = version
            playlistUpdate = PlaylistUpdate(version, newIds, anchor)
            playback = playback.copy(songIds = newIds)
            if (wyId !in songCache) {
                songCache = songCache + (wyId to target)
                resolvedSongs = songCache + localByWy
            }
        }
        val queueSongs = newIds.mapNotNull { id ->
            localByWy[id] ?: songCache[id] ?: if (id == wyId) target else null
        }
        switchToRoomSong(
            roomId = roomId,
            wyId = wyId,
            target = target,
            songIds = newIds,
            queueSongs = queueSongs,
            formerId = former,
            playlistUpdate = playlistUpdate
        )
        return true
    }

    /** 本机切到房间里的某首歌：立即应用本机播放并上报 GOTO / PLAY */
    private fun switchToRoomSong(
        roomId: String,
        wyId: Long,
        target: Song,
        songIds: List<Long>,
        queueSongs: List<Song>,
        formerId: Long,
        playlistUpdate: PlaylistUpdate? = null
    ) {
        val currentId = player.current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        val sameSong = currentId == wyId
        if (sameSong && player.isPlaying && playlistUpdate == null) return
        val progress = if (sameSong) player.positionMs.coerceAtLeast(0L) else 0L
        val fullQueue = if (queueSongs.any { it.key == target.key }) queueSongs else queueSongs + target
        syncedIds = songIds
        syncedSongs = fullQueue
        resolvedSongs = songCache + localBoundSongs()
        player.applyTogetherPlayback(
            songs = fullQueue,
            currentSong = target,
            playing = true,
            targetPositionMs = progress
        )
        lastReportedSongId = wyId
        lastReportedPlaying = true
        lastReportedPositionMs = progress

        val seqGoto = if (sameSong) null else clientSeq + 1
        if (seqGoto != null) clientSeq = seqGoto
        val seqPlay = clientSeq + 1
        clientSeq = seqPlay
        scope.launch {
            reportMutex.withLock {
                val failure = withContext(Dispatchers.IO) {
                    runCatching {
                        playlistUpdate?.let { update ->
                            val ok = NeteaseTogether.reportPlaylist(
                                appContext,
                                roomId,
                                selfUid,
                                update.version,
                                update.songIds,
                                update.anchorIndex
                            )
                            if (!ok) throw IOException("网易云没有接受歌单更新")
                        }
                        if (seqGoto != null) {
                            val goto = NeteaseTogether.reportCommand(
                                appContext, roomId, "GOTO", wyId, 0L, true, formerId, seqGoto
                            )
                            if (!goto) throw IOException("网易云没有接受切歌指令")
                        }
                        val play = NeteaseTogether.reportCommand(
                            appContext, roomId, "PLAY", wyId, progress, true, -1L, seqPlay
                        )
                        if (!play) throw IOException("网易云没有接受播放指令")
                    }.exceptionOrNull()
                }
                if (failure != null) {
                    Toast.makeText(
                        appContext,
                        failure.message ?: "切歌失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    /** 原生播放器状态变化：切歌 / 播放暂停 / 进度调整同步回网易云房间 */
    private fun onPlayerStateChanged() {
        if (released || room == null) return
        val current = player.current
        val currentId = current?.let { NeteasePlaylists.wyIdOf(appContext, it) }
        val seek = pendingSeekMs
        pendingSeekMs = null
        if (currentId == null) return
        val playing = player.isPlaying
        val pos = player.positionMs

        if (currentId != lastReportedSongId) {
            val former = lastReportedSongId ?: -1L
            lastReportedSongId = currentId
            lastReportedPlaying = true
            lastReportedPositionMs = 0L
            reportSongSwitch(currentId, former)
            return
        }
        if (seek != null) {
            lastReportedPositionMs = seek
            reportSeek(currentId, seek, playing)
            return
        }
        if (playing != lastReportedPlaying) {
            lastReportedPlaying = playing
            lastReportedPositionMs = pos
            reportPlayState(currentId, playing, pos)
        }
    }

    private fun reportSongSwitch(targetId: Long, formerId: Long) {
        val roomId = room?.roomId ?: return
        val seqGoto = clientSeq + 1
        val seqPlay = seqGoto + 1
        clientSeq = seqPlay
        scope.launch {
            reportMutex.withLock {
                val failure = withContext(Dispatchers.IO) {
                    runCatching {
                        val goto = NeteaseTogether.reportCommand(
                            appContext, roomId, "GOTO", targetId, 0L, true, formerId, seqGoto
                        )
                        val play = NeteaseTogether.reportCommand(
                            appContext, roomId, "PLAY", targetId, 0L, true, -1L, seqPlay
                        )
                        if (!goto && !play) throw IOException("网易云没有接受切歌指令")
                    }.exceptionOrNull()
                }
                if (failure != null) {
                    Toast.makeText(
                        appContext,
                        failure.message ?: "切歌失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun reportPlayState(targetId: Long, playing: Boolean, progressMs: Long) {
        val roomId = room?.roomId ?: return
        val seq = clientSeq + 1
        clientSeq = seq
        scope.launch {
            reportMutex.withLock {
                val failure = withContext(Dispatchers.IO) {
                    runCatching {
                        val ok = NeteaseTogether.reportCommand(
                            appContext,
                            roomId,
                            if (playing) "PLAY" else "PAUSE",
                            targetId,
                            progressMs,
                            playing,
                            -1L,
                            seq
                        )
                        if (!ok) throw IOException("网易云没有接受播放指令")
                    }.exceptionOrNull()
                }
                if (failure != null) {
                    Toast.makeText(
                        appContext,
                        failure.message ?: "操作失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun reportSeek(targetId: Long, progressMs: Long, playing: Boolean) {
        val roomId = room?.roomId ?: return
        val seq = clientSeq + 1
        clientSeq = seq
        scope.launch {
            reportMutex.withLock {
                val failure = withContext(Dispatchers.IO) {
                    runCatching {
                        // 网易云一起听没有单独的 seek 指令，带新进度重发 PLAY / PAUSE
                        val ok = NeteaseTogether.reportCommand(
                            appContext,
                            roomId,
                            if (playing) "PLAY" else "PAUSE",
                            targetId,
                            progressMs,
                            playing,
                            -1L,
                            seq
                        )
                        if (!ok) throw IOException("网易云没有接受进度指令")
                    }.exceptionOrNull()
                }
                if (failure != null) {
                    Toast.makeText(
                        appContext,
                        failure.message ?: "操作失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private data class PlaylistUpdate(
        val version: Long,
        val songIds: List<Long>,
        val anchorIndex: Int
    )
}
