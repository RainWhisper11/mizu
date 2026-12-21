package com.rainw.saltui.ui.pages

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.NeteaseHeartbeat
import com.rainw.saltui.data.NeteasePlaylists
import com.rainw.saltui.data.NeteaseTogether
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.TogetherCommand
import com.rainw.saltui.data.TogetherMember
import com.rainw.saltui.data.TogetherRoom
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.rememberUrlImage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.abs

private fun songWyId(song: Song?): Long? =
    song?.onlineId
        ?.takeIf { it.startsWith("wy|") }
        ?.substringAfter('|')
        ?.toLongOrNull()

/**
 * 与网易云一起听：只支持加入已有房间（创建房间需要主机端能力，暂未开放）。
 * 加入后轮询房间状态与播放指令，跟随房间切歌 / 播放 / 暂停；
 * 本机点歌时只允许网易云歌曲或已绑定网易云链接的本地歌曲。
 */
@Composable
fun NeteaseTogetherView(
    player: PlayerController,
    librarySongs: List<Song>,
    onOpenNeteaseLogin: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loggedIn = remember { NeteaseAccountStore.isLoggedIn(context) }

    if (!loggedIn) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = "需要登录网易云账号", fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "登录后才能加入网易云一起听。",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            DialogActionButton(
                text = "去登录",
                color = SaltTheme.colors.highlight,
                fontSize = 15.sp,
                verticalPadding = 6,
                onClick = onOpenNeteaseLogin
            )
        }
        return
    }

    var inviteText by remember { mutableStateOf("") }
    var joining by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var room by remember { mutableStateOf<TogetherRoom?>(null) }
    var playback by remember { mutableStateOf(com.rainw.saltui.data.TogetherPlayback(emptyList(), null)) }
    var songCache by remember { mutableStateOf<Map<Long, Song>>(emptyMap()) }
    var selfUid by remember { mutableStateOf(0L) }
    var roomMessage by remember { mutableStateOf<String?>(null) }
    var pickerOpen by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var clientSeq by remember { mutableStateOf(0L) }
    var playlistVersion by remember { mutableStateOf(0L) }

    // 进入页面时检查是否已经在房间里；刚点过退出的房间不自动接回
    LaunchedEffect(loggedIn) {
        if (!loggedIn) return@LaunchedEffect
        val cookie = NeteaseAccountStore.cookie(context)
        if (cookie.isBlank()) return@LaunchedEffect
        val status = runCatching {
            withContext(Dispatchers.IO) { NeteaseTogether.status(context) }
        }.getOrNull() ?: return@LaunchedEffect
        if (status.inRoom && status.room != null && status.room.roomId != NeteaseTogether.leftRoom()) {
            room = status.room
            selfUid = runCatching {
                withContext(Dispatchers.IO) { NeteaseHeartbeat.accountId(cookie) }
            }.getOrDefault(0L)
        }
    }

    fun joinRoom() {
        if (joining) return
        val invite = NeteaseTogether.parseInvite(inviteText)
        if (invite == null) {
            error = "请粘贴网易云一起听邀请链接（需包含 roomId 和 inviterId）"
            return
        }
        joining = true
        error = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val cookie = NeteaseTogether.requireCookie(context)
                    val check = NeteaseTogether.checkRoom(context, invite.roomId)
                    if (!check.joinable) {
                        throw IOException(check.message.ifBlank { "房间已失效或无法加入" })
                    }
                    val joined = NeteaseTogether.acceptInvitation(context, invite.roomId, invite.inviterId)
                    val uid = runCatching { NeteaseHeartbeat.accountId(cookie) }.getOrDefault(0L)
                    joined to uid
                }
            }
            joining = false
            result.onSuccess { (joined, uid) ->
                selfUid = uid
                room = joined
                roomMessage = null
                playback = com.rainw.saltui.data.TogetherPlayback(emptyList(), null)
                songCache = emptyMap()
                Toast.makeText(context, "已加入一起听", Toast.LENGTH_SHORT).show()
            }.onFailure {
                error = it.message ?: "加入失败"
            }
        }
    }

    fun leaveRoom() {
        val current = room ?: return
        val host = selfUid != 0L && current.creatorId == selfUid
        scope.launch {
            if (host) {
                runCatching {
                    withContext(Dispatchers.IO) { NeteaseTogether.endRoom(context, current.roomId) }
                }.onSuccess {
                    Toast.makeText(context, "已结束一起听", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, it.message ?: "结束一起听失败", Toast.LENGTH_SHORT).show()
                }
            } else {
                NeteaseTogether.markLeftRoom(current.roomId)
                Toast.makeText(context, "已退出一起听同步", Toast.LENGTH_SHORT).show()
            }
            room = null
            playback = com.rainw.saltui.data.TogetherPlayback(emptyList(), null)
            songCache = emptyMap()
            roomMessage = null
        }
    }

    fun switchToRoomSong(wyId: Long, song: Song?) {
        val roomId = room?.roomId ?: return
        val currentIds = playback.songIds
        val nextVersion = playlistVersion + 1
        playlistVersion = nextVersion
        val seqGoto = clientSeq + 1
        val seqPlay = seqGoto + 1
        clientSeq = seqPlay
        val former = songWyId(player.current) ?: -1L
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val cookie = NeteaseTogether.requireCookie(context)
                    if (wyId !in currentIds) {
                        val newIds = currentIds + wyId
                        runCatching {
                            NeteaseTogether.reportPlaylist(
                                context, roomId, selfUid, nextVersion, newIds, newIds.indexOf(wyId)
                            )
                        }
                    }
                    val goto = NeteaseTogether.reportCommand(
                        context, roomId, "GOTO", wyId, 0L, true, former, seqGoto
                    )
                    val play = NeteaseTogether.reportCommand(
                        context, roomId, "PLAY", wyId, 0L, true, -1L, seqPlay
                    )
                    if (!goto && !play) throw IOException("网易云没有接受切歌指令")
                }
                val target = song ?: NeteaseTogether.songsByIds(context, listOf(wyId)).firstOrNull()
                if (target != null) {
                    player.play(target, listOf(target))
                    Toast.makeText(context, "已切歌：${target.title}", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(context, it.message ?: "切歌失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun pickSong(song: Song) {
        val wyId = NeteasePlaylists.wyIdOf(context, song)
        if (wyId == null) {
            notice = "一起听仅支持网易云歌曲，本地歌曲请先绑定网易云链接后再切歌。"
            return
        }
        switchToRoomSong(wyId, song)
    }

    fun toggleRoomPlayback() {
        val roomId = room?.roomId ?: return
        val targetId = playback.command?.targetSongId ?: songWyId(player.current)
        if (targetId == null) {
            notice = "房间里还没有正在播放的歌曲"
            return
        }
        val nextPlaying = !player.isPlaying
        val progress = player.positionMs.coerceAtLeast(0L)
        val seq = clientSeq + 1
        clientSeq = seq
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val ok = NeteaseTogether.reportCommand(
                        context,
                        roomId,
                        if (nextPlaying) "PLAY" else "PAUSE",
                        targetId,
                        progress,
                        nextPlaying,
                        -1L,
                        seq
                    )
                    if (!ok) throw IOException("网易云没有接受播放指令")
                }
                if (nextPlaying) player.resumeForSync() else player.pauseForSync()
            }.onFailure {
                Toast.makeText(context, it.message ?: "操作失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 房间轮询：同步成员 / 队列 / 当前播放指令，并定时发送心跳
    val activeRoomId = room?.roomId
    LaunchedEffect(activeRoomId) {
        val roomId = activeRoomId ?: return@LaunchedEffect
        var tick = 0
        var lastSeq = 0L
        var lastHeartbeatAt = 0L
        var failures = 0
        while (isActive) {
            val cookie = NeteaseAccountStore.cookie(context)
            if (cookie.isBlank()) break
            try {
                if (tick % 4 == 0) {
                    val status = withContext(Dispatchers.IO) { NeteaseTogether.status(context) }
                    if (!status.inRoom) {
                        Toast.makeText(context, "一起听房间已结束", Toast.LENGTH_SHORT).show()
                        room = null
                        return@LaunchedEffect
                    }
                    status.room?.let { room = it }
                }
                val pb = withContext(Dispatchers.IO) { NeteaseTogether.playback(context, roomId) }
                playback = pb
                val needed = (pb.songIds + listOfNotNull(pb.command?.targetSongId))
                    .distinct()
                    .filter { it !in songCache }
                if (needed.isNotEmpty()) {
                    val fetched = withContext(Dispatchers.IO) {
                        runCatching { NeteaseTogether.songsByIds(context, needed) }.getOrDefault(emptyList())
                    }
                    if (fetched.isNotEmpty()) {
                        songCache = songCache + fetched
                            .mapNotNull { song -> songWyId(song)?.let { it to song } }
                            .toMap()
                    }
                }
                val command = pb.command
                if (command != null && command.serverSeq > lastSeq) {
                    lastSeq = command.serverSeq
                    followRoomCommand(player, command, songCache, context)
                }
                val now = System.currentTimeMillis()
                if (now - lastHeartbeatAt >= 15_000L) {
                    lastHeartbeatAt = now
                    val songId = command?.targetSongId ?: songWyId(player.current) ?: 0L
                    val status = if (player.isPlaying) "PLAY" else "PAUSE"
                    withContext(Dispatchers.IO) {
                        runCatching {
                            NeteaseTogether.heartbeat(context, roomId, songId, status == "PLAY", player.positionMs)
                        }
                    }
                }
                roomMessage = null
                failures = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                if (failures >= 5) {
                    roomMessage = "一起听同步中断：${e.message ?: "网络异常"}"
                    break
                }
            }
            tick++
            delay(3_000L)
        }
    }

    val activeRoom = room
    if (activeRoom == null) {
        JoinTogetherView(
            inviteText = inviteText,
            onInviteChange = {
                inviteText = it
                error = null
            },
            joining = joining,
            error = error,
            onJoin = { joinRoom() }
        )
    } else {
        RoomTogetherView(
            room = activeRoom,
            playback = playback,
            songCache = songCache,
            currentSong = (playback.command?.targetSongId ?: songWyId(player.current))
                ?.let { songCache[it] ?: player.current?.takeIf { song -> songWyId(song) == it } },
            currentId = playback.command?.targetSongId ?: songWyId(player.current),
            playing = player.isPlaying,
            message = roomMessage,
            onTogglePlay = { toggleRoomPlayback() },
            onPickSong = { pickerOpen = true },
            onSelectRoomSong = { id, song -> switchToRoomSong(id, song) },
            onLeave = { leaveRoom() }
        )
    }

    if (pickerOpen) {
        SongPickerDialog(
            songs = (librarySongs + player.queue).distinctBy { it.key },
            onDismiss = { pickerOpen = false },
            onPick = { song ->
                pickerOpen = false
                pickSong(song)
            }
        )
    }

    notice?.let { message ->
        NoticeDialog(
            title = "无法切歌",
            message = message,
            onDismiss = { notice = null }
        )
    }
}

/** 一起听加入页：粘贴邀请链接 */
@Composable
private fun JoinTogetherView(
    inviteText: String,
    onInviteChange: (String) -> Unit,
    joining: Boolean,
    error: String?,
    onJoin: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp)
            ) {
                Text(
                    text = "加入网易云一起听",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "暂不支持创建网易云一起听",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(SaltTheme.colors.subBackground)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    if (inviteText.isEmpty()) {
                        Text(
                            text = "粘贴邀请链接",
                            color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                            fontSize = 13.sp
                        )
                    }
                    BasicTextField(
                        value = inviteText,
                        onValueChange = onInviteChange,
                        textStyle = TextStyle(
                            color = SaltTheme.colors.text,
                            fontSize = 13.sp
                        ),
                        cursorBrush = SolidColor(SaltTheme.colors.highlight),
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (!error.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = error,
                        color = Color(0xFFE5484D),
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DialogActionButton(
                        text = if (joining) "正在加入..." else "加入",
                        color = if (inviteText.isNotBlank() && !joining) {
                            SaltTheme.colors.highlight
                        } else {
                            SaltTheme.colors.subText
                        },
                        fontSize = 15.sp,
                        enabled = inviteText.isNotBlank() && !joining,
                        verticalPadding = 6,
                        onClick = onJoin
                    )
                }
            }
        }
    }
}

/** 一起听房间页：成员、当前歌曲、播放列表与点歌 */
@Composable
private fun RoomTogetherView(
    room: TogetherRoom,
    playback: com.rainw.saltui.data.TogetherPlayback,
    songCache: Map<Long, Song>,
    currentSong: Song?,
    currentId: Long?,
    playing: Boolean,
    message: String?,
    onTogglePlay: () -> Unit,
    onPickSong: () -> Unit,
    onSelectRoomSong: (Long, Song?) -> Unit,
    onLeave: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "一起听中",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${room.members.size} 人",
                        color = SaltTheme.colors.subText,
                        fontSize = 12.sp
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    room.members.forEach { member ->
                        TogetherMemberItem(member)
                    }
                }
                if (!message.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(text = message, color = Color(0xFFE5484D), fontSize = 12.sp)
                }
                Spacer(modifier = Modifier.height(16.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SaltTheme.colors.subBackground.copy(alpha = 0.6f))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = if (playing) "正在播放" else "当前歌曲",
                        color = SaltTheme.colors.subText,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = currentSong?.title ?: "等待房间开始播放",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!currentSong?.artist.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = currentSong?.artist.orEmpty(),
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DialogActionButton(
                            text = if (playing) "暂停" else "播放",
                            color = SaltTheme.colors.highlight,
                            fontSize = 14.sp,
                            verticalPadding = 4,
                            onClick = onTogglePlay
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        DialogActionButton(
                            text = "点歌 / 切歌",
                            color = SaltTheme.colors.highlight,
                            fontSize = 14.sp,
                            verticalPadding = 4,
                            onClick = onPickSong
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        DialogActionButton(
                            text = "退出",
                            color = SaltTheme.colors.subText,
                            fontSize = 14.sp,
                            verticalPadding = 4,
                            onClick = onLeave
                        )
                    }
                }
                Spacer(modifier = Modifier.height(18.dp))
                Text(
                    text = "房间播放列表",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
        }
        if (playback.songIds.isEmpty()) {
            item {
                Text(
                    text = "房间里还没有歌曲",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp)
                )
            }
        } else {
            items(playback.songIds) { id ->
                val song = songCache[id]
                val isCurrent = currentId == id
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isCurrent) { onSelectRoomSong(id, song) }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = song?.title ?: "网易云歌曲 #$id",
                        color = if (isCurrent) SaltTheme.colors.highlight else SaltTheme.colors.text,
                        fontSize = 14.sp,
                        fontWeight = if (isCurrent) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!song?.artist.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = song?.artist.orEmpty(),
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TogetherMemberItem(member: TogetherMember) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(64.dp)
    ) {
        val image = rememberUrlImage(member.avatarUrl, 96)
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(SaltTheme.colors.subBackground),
            contentAlignment = Alignment.Center
        ) {
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().clip(CircleShape)
                )
            } else {
                Text(
                    text = member.nickname.take(1).ifBlank { "?" },
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = member.nickname,
            color = SaltTheme.colors.text,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 点歌弹窗：列出媒体库与当前播放队列里的歌，选择后再校验是否网易云歌曲 */
@Composable
private fun SongPickerDialog(
    songs: List<Song>,
    onDismiss: () -> Unit,
    onPick: (Song) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(16.dp)
        ) {
            Text(
                text = "选择要切换的歌曲",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "仅支持网易云歌曲或已绑定网易云链接的本地歌曲",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (songs.isEmpty()) {
                Text(
                    text = "媒体库和播放队列里还没有歌曲",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 18.dp)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                ) {
                    items(songs, key = { it.key }) { song ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(song) }
                                .padding(vertical = 9.dp)
                        ) {
                            Text(
                                text = song.title,
                                color = SaltTheme.colors.text,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = song.artist,
                                color = SaltTheme.colors.subText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = onDismiss
                )
            }
        }
    }
}

@Composable
private fun NoticeDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(10.dp))
            Text(text = message, color = SaltTheme.colors.subText, fontSize = 13.sp, lineHeight = 19.sp)
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                DialogActionButton(
                    text = "知道了",
                    color = SaltTheme.colors.highlight,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = onDismiss
                )
            }
        }
    }
}

/** 跟随房间播放指令：切歌 / 播放 / 暂停 / 校正进度 */
private suspend fun followRoomCommand(
    player: PlayerController,
    command: TogetherCommand,
    songCache: Map<Long, Song>,
    context: android.content.Context
) {
    val target = command.targetSongId
    val currentId = songWyId(player.current)
    if (target != null && target > 0L && target != currentId) {
        val song = songCache[target] ?: runCatching {
            NeteaseTogether.songsByIds(context, listOf(target)).firstOrNull()
        }.getOrNull() ?: return
        player.play(song, listOf(song))
        if (command.progressMs > 0L) player.seekTo(command.progressMs)
        if (command.playing == false) player.pauseForSync()
        return
    }
    if (target == null || target == currentId) {
        when (command.playing) {
            true -> {
                if (!player.isPlaying) player.resumeForSync()
                if (command.progressMs > 0L && abs(player.positionMs - command.progressMs) > 10_000L) {
                    player.seekTo(command.progressMs)
                }
            }
            false -> player.pauseForSync()
            null -> Unit
        }
    }
}
