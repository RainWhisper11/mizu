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
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.NeteaseTogether
import com.rainw.saltui.data.NeteaseTogetherSession
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.TogetherMember
import com.rainw.saltui.data.TogetherPlayback
import com.rainw.saltui.data.TogetherRoom
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.rememberUrlImage
import kotlinx.coroutines.launch

/**
 * 与网易云一起听：只支持加入已有房间（创建房间需要主机端能力，暂未开放）。
 * 房间队列与播放状态由 [NeteaseTogetherSession] 持续同步到原生播放器；
 * 本机在播放器里的切歌 / 上一曲 / 下一曲 / 播放暂停 / 拖动进度都会同步回房间。
 */
@Composable
fun NeteaseTogetherView(
    session: NeteaseTogetherSession,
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

    // 进入页面时检查是否已经在房间里；刚点过退出的房间不自动接回
    LaunchedEffect(loggedIn) {
        if (loggedIn) session.refreshStatus()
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
            val result = runCatching { session.join(invite.roomId, invite.inviterId) }
            joining = false
            result
                .onSuccess {
                    Toast.makeText(context, "已加入一起听", Toast.LENGTH_SHORT).show()
                }
                .onFailure {
                    error = it.message ?: "加入失败"
                }
        }
    }

    fun leaveRoom() {
        scope.launch {
            runCatching { session.leaveRoom() }
                .onSuccess { message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
                .onFailure {
                    Toast.makeText(
                        context,
                        it.message ?: "退出一起听失败",
                        Toast.LENGTH_SHORT
                    ).show()
                }
        }
    }

    val activeRoom = session.room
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
            playback = session.playback,
            songs = session.resolvedSongs,
            currentSong = session.currentSong,
            currentId = session.currentId,
            playing = session.playing,
            message = session.message,
            onSelectRoomSong = { id -> session.selectRoomSong(id) },
            onLeave = { leaveRoom() }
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

/** 一起听房间页：成员、当前歌曲与房间播放列表 */
@Composable
private fun RoomTogetherView(
    room: TogetherRoom,
    playback: TogetherPlayback,
    songs: Map<Long, Song>,
    currentSong: Song?,
    currentId: Long?,
    playing: Boolean,
    message: String?,
    onSelectRoomSong: (Long) -> Unit,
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
                val song = songs[id]
                val isCurrent = currentId == id
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isCurrent) { onSelectRoomSong(id) }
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
