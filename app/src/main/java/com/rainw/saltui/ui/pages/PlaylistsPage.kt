package com.rainw.saltui.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.Playlist
import com.rainw.saltui.data.PlaylistStore
import com.rainw.saltui.data.Song
import com.rainw.saltui.ui.AlbumArtImage
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.PressRipple
import com.rainw.saltui.ui.RippleColorDark
import com.rainw.saltui.ui.RippleColorLight
import com.rainw.saltui.ui.rememberAlbumArt

@Composable
fun PlaylistsPage(
    store: PlaylistStore,
    library: List<Song>,
    onOpenPlaylist: (Playlist) -> Unit
) {
    var showCreate by remember { mutableStateOf(false) }
    val playlists = store.playlists

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${playlists.size} 个歌单",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
            Spacer(modifier = Modifier.weight(1f))
            // 右上角新建键
            Text(
                text = "新建",
                color = SaltTheme.colors.highlight,
                fontSize = 14.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showCreate = true }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }

        if (playlists.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "还没有歌单，点击右上角「新建」",
                    color = SaltTheme.colors.subText
                )
            }
        } else {
            val light = SaltTheme.colors.background.luminance() > 0.5f
            val rippleColor = if (light) RippleColorLight else RippleColorDark
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(
                    count = playlists.size,
                    key = { index -> playlists[index].id }
                ) { index ->
                    val playlist = playlists[index]
                    PlaylistRow(
                        playlist = playlist,
                        count = store.songsOf(playlist, library).size,
                        // 封面用最后加入的那首歌的专辑封面
                        coverSong = store.songsOf(playlist, library).lastOrNull(),
                        rippleColor = rippleColor,
                        onClick = { onOpenPlaylist(playlist) }
                    )
                }
            }
        }
    }

    if (showCreate) {
        CreatePlaylistDialog(
            onDismiss = { showCreate = false },
            onCreate = { name ->
                store.create(name)
                showCreate = false
            }
        )
    }
}

/** 与媒体库歌曲项相同的行样式：标题位置为歌单名，副标题为歌曲数量 */
@Composable
internal fun PlaylistRow(
    playlist: Playlist,
    count: Int,
    coverSong: Song?,
    rippleColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val art = coverSong?.let { rememberAlbumArt(it) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(71.dp)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = {},
                onClick = onClick
            )
    ) {
        PressRipple(
            interactionSource = interaction,
            color = rippleColor,
            modifier = Modifier.matchParentSize()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(71.dp)
                .padding(start = 16.dp, end = 26.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(RoundedCornerShape(5.dp))
            ) {
                AlbumArtImage(art = art, modifier = Modifier.size(50.dp))
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.name,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "$count 首",
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            GlyphIcon(
                glyph = Glyph.Chevron,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = "新建歌单", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.background)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (name.isEmpty()) {
                    Text(
                        text = "歌单名称",
                        color = SaltTheme.colors.subText,
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = SaltTheme.colors.text,
                        fontSize = 15.sp
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "创建",
                    color = if (name.isBlank()) {
                        SaltTheme.colors.subText.copy(alpha = 0.4f)
                    } else {
                        SaltTheme.colors.highlight
                    },
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = name.isNotBlank()
                        ) { onCreate(name.trim()) }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}
