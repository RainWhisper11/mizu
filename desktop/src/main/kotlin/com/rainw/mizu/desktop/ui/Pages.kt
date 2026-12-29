@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.AppPaths
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.NeteaseAccount
import com.rainw.mizu.desktop.data.PlayMode
import com.rainw.mizu.desktop.data.PlayerBackground
import com.rainw.mizu.desktop.data.Playlist
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.ThemeMode
import com.rainw.mizu.desktop.data.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.awt.Desktop
import kotlin.math.roundToInt

/** 页面顶部工具栏：标题 + 数量 + 右侧操作 */
@Composable
fun PageToolbar(
    title: String,
    count: Int? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            GlyphButton(glyph = Glyph.Back, onClick = onBack)
            Spacer(modifier = Modifier.width(2.dp))
        } else {
            Spacer(modifier = Modifier.width(10.dp))
        }
        Text(
            text = title,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (count != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "$count 首",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            actions()
        }
    }
}

/** 带图标和文字的工具栏按钮（悬停 / 按下底色淡入淡出） */
@Composable
fun ToolbarButton(
    glyph: Glyph,
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    tint: Color? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val color = tint ?: if (enabled) SaltTheme.colors.text else SaltTheme.colors.subText.copy(alpha = 0.5f)
    val hoverAlpha by animateFloatAsState(
        targetValue = if (enabled && hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "toolbarHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (enabled && pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "toolbarPress"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
            .hoverable(interactionSource = interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlyphIcon(glyph = glyph, color = color, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = text, color = color, fontSize = 13.sp)
    }
}

/** 搜索框：圆角底、左侧放大镜、右侧清除 */
@Composable
fun SearchField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String = "搜索歌曲、艺术家、专辑",
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SaltTheme.colors.subBackground)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(
                glyph = Glyph.Search,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = TextStyle(color = SaltTheme.colors.text, fontSize = 13.sp),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                Spacer(modifier = Modifier.width(4.dp))
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = { onChange("") },
                    size = 24.dp,
                    iconSize = 14.dp,
                    tint = SaltTheme.colors.subText
                )
            }
        }
    }
}

/** 媒体库页面 */
@Composable
fun LibraryPage(
    library: LibraryStore,
    currentKey: String?,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit,
    onAddToPlaylist: (List<Song>) -> Unit,
    onDeleteSongs: (List<Song>) -> Unit,
    onMatchOnline: (List<Song>) -> Unit,
    onAddFolder: () -> Unit,
    onRescan: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    var sortOpen by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    val all = library.sortedSongs
    val songs = remember(all, query) {
        val q = query.trim()
        if (q.isEmpty()) {
            all
        } else {
            all.filter { song ->
                song.title.contains(q, ignoreCase = true) ||
                    song.artist.contains(q, ignoreCase = true) ||
                    song.album.contains(q, ignoreCase = true)
            }
        }
    }
    val selectedSongs = remember(songs, selectedKeys) {
        songs.filter { it.key in selectedKeys }
    }
    val allSelected = songs.isNotEmpty() && songs.all { it.key in selectedKeys }
    val exitSelection = {
        selectionMode = false
        selectedKeys = emptySet()
    }

    val listState = rememberLazyListState()
    val toolbar: @Composable () -> Unit = {
        PageToolbar(title = "媒体库", count = all.size) {
            if (selectionMode) {
                ToolbarButton(
                    glyph = Glyph.Check,
                    text = if (allSelected) "取消全选" else "全选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectedKeys = if (allSelected) {
                            emptySet()
                        } else {
                            songs.map { it.key }.toSet()
                        }
                    }
                )
                ToolbarButton(
                    glyph = Glyph.Close,
                    text = "取消",
                    onClick = exitSelection
                )
            } else {
                SearchField(
                    value = query,
                    onChange = { query = it },
                    modifier = Modifier.width(230.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                ToolbarButton(
                    glyph = Glyph.Play,
                    text = "全部播放",
                    enabled = songs.isNotEmpty(),
                    onClick = { if (songs.isNotEmpty()) onPlay(songs.first(), songs) }
                )
                ToolbarButton(
                    glyph = Glyph.Shuffle,
                    text = "随机播放",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        if (songs.isNotEmpty()) {
                            val shuffled = songs.shuffled()
                            onPlay(shuffled.first(), shuffled)
                        }
                    }
                )
                ToolbarButton(
                    glyph = Glyph.Sort,
                    text = library.sort.label,
                    onClick = { sortOpen = true }
                )
                ToolbarButton(
                    glyph = Glyph.Checklist,
                    text = "多选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectionMode = true
                        selectedKeys = emptySet()
                    }
                )
                GlyphButton(
                    glyph = Glyph.Refresh,
                    onClick = onRescan,
                    enabled = !library.scanning,
                    tint = SaltTheme.colors.subText
                )
            }
        }
    }
    val hasList = all.isNotEmpty() && songs.isNotEmpty()

    Box(modifier = Modifier.fillMaxSize()) {
        if (hasList) {
            // Windows 桌面端顶栏固定显示，不随列表滚动收起，避免鼠标操作时目标位置跳动
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().weight(1f),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        bottom = 16.dp
                    )
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { _, song -> song.key }
                    ) { _, song ->
                        SongRow(
                            song = song,
                            selected = song.key == currentKey,
                            selectionMode = selectionMode,
                            checked = song.key in selectedKeys,
                            onClick = {
                                if (selectionMode) {
                                    selectedKeys = if (song.key in selectedKeys) {
                                        selectedKeys - song.key
                                    } else {
                                        selectedKeys + song.key
                                    }
                                } else {
                                    onPlay(song, songs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) }
                        )
                    }
                }
                if (selectionMode) {
                    SelectionBar(
                        count = selectedSongs.size,
                        onDelete = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onDeleteSongs(targets)
                            }
                        },
                        onAddToPlaylist = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onAddToPlaylist(targets)
                            }
                        },
                        onMatchOnline = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onMatchOnline(targets)
                            }
                        },
                        matchOnlineEnabled = selectedSongs.any { it.onlineId == null },
                        onPlaySelected = {
                            val queued = selectedSongs
                            if (queued.isNotEmpty()) {
                                exitSelection()
                                onPlay(queued.first(), queued)
                            }
                        }
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                when {
                    library.scanning && all.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(text = "正在扫描媒体库…", color = SaltTheme.colors.subText)
                                if (library.totalFiles > 0) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = "已扫描 ${library.scannedFiles} / ${library.totalFiles}",
                                        color = SaltTheme.colors.subText,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }

                    all.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(text = "无文件", color = SaltTheme.colors.subText, fontSize = 15.sp)
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = if (library.error != null) {
                                        "扫描出错：${library.error}"
                                    } else {
                                        "在设置中添加本地音乐文件夹后会自动扫描"
                                    },
                                    color = SaltTheme.colors.subText,
                                    fontSize = 13.sp
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    EmptyHintLink(text = "添加音乐文件夹", onClick = onAddFolder)
                                    if (library.error != null) {
                                        EmptyHintLink(text = "重试", onClick = onRescan)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(text = "没有找到匹配的歌曲", color = SaltTheme.colors.subText)
                        }
                    }
                }
            }
        }
    }

    if (sortOpen) {
        OptionSheet(
            title = "排序方式",
            options = LibraryStore.Sort.entries.map { it.name to it.label },
            selected = library.sort.name,
            onPick = { value ->
                LibraryStore.Sort.entries.firstOrNull { it.name == value }?.let(library::updateSort)
                sortOpen = false
            },
            onDismiss = { sortOpen = false }
        )
    }
}

/** 歌单列表页 */
@Composable
fun PlaylistsPage(
    playlists: List<Playlist>,
    onOpen: (Playlist) -> Unit,
    onCreate: () -> Unit,
    onRename: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit
) {
    var actionPlaylist by remember { mutableStateOf<Playlist?>(null) }
    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "歌单", count = null) {
            ToolbarButton(
                glyph = Glyph.Plus,
                text = "新建歌单",
                onClick = onCreate,
                tint = SaltTheme.colors.highlight
            )
        }
        if (playlists.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = "还没有歌单", color = SaltTheme.colors.subText)
                    Spacer(modifier = Modifier.height(10.dp))
                    EmptyHintLink(text = "新建歌单", onClick = onCreate)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = playlists,
                    key = { _, playlist -> playlist.id }
                ) { _, playlist ->
                    PlaylistRow(
                        playlist = playlist,
                        onClick = { onOpen(playlist) },
                        onMore = { actionPlaylist = playlist }
                    )
                }
            }
        }
    }

    actionPlaylist?.let { playlist ->
        SongActionSheet(
            title = playlist.name,
            actions = listOf(
                SongAction(Glyph.Edit, "重命名") {
                    actionPlaylist = null
                    onRename(playlist)
                },
                SongAction(Glyph.Delete, "删除", destructive = true) {
                    actionPlaylist = null
                    onDelete(playlist)
                }
            ),
            onDismiss = { actionPlaylist = null }
        )
    }
}

/** 歌单行：与手机端 PlaylistRow 同一套样式（封面取歌单里最后一首歌，右侧横三点） */
@Composable
private fun PlaylistRow(
    playlist: Playlist,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val art = playlist.songs.lastOrNull()?.let { rememberAlbumArt(it) }
    val light = isLightTheme()
    val rippleColor = if (light) RippleColorLight else RippleColorDark
    val hoverColor = hoverFill(light)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "playlistRowHover"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .height(71.dp)
            .clip(RoundedCornerShape(10.dp))
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(hoverColor.copy(alpha = hoverAlpha))
        )
        PressRipple(
            interactionSource = interaction,
            color = rippleColor,
            modifier = Modifier.matchParentSize()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(71.dp)
                .padding(start = 10.dp, end = 10.dp),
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
                    text = "${playlist.songs.size} 首",
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            GlyphButton(
                glyph = Glyph.More,
                onClick = onMore,
                size = 28.dp,
                iconSize = 20.dp,
                tint = SaltTheme.colors.subText
            )
        }
    }
}

/** 歌单详情页 */
@Composable
fun PlaylistDetailPage(
    playlist: Playlist,
    currentKey: String?,
    onBack: () -> Unit,
    onPlayAll: () -> Unit,
    onPlayShuffle: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit,
    onAddToPlaylist: (List<Song>) -> Unit,
    onRemoveSongs: (Set<String>) -> Unit,
    onMatchOnline: (List<Song>) -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val songs = playlist.songs
    var selectionMode by remember(playlist.id) { mutableStateOf(false) }
    var selectedKeys by remember(playlist.id) { mutableStateOf(setOf<String>()) }
    val selectedSongs = remember(songs, selectedKeys) {
        songs.filter { it.key in selectedKeys }
    }
    val allSelected = songs.isNotEmpty() && songs.all { it.key in selectedKeys }
    val exitSelection = {
        selectionMode = false
        selectedKeys = emptySet()
    }
    val listState = rememberLazyListState()
    val toolbar: @Composable () -> Unit = {
        PageToolbar(title = playlist.name, count = songs.size, onBack = onBack) {
            if (selectionMode) {
                ToolbarButton(
                    glyph = Glyph.Check,
                    text = if (allSelected) "取消全选" else "全选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectedKeys = if (allSelected) {
                            emptySet()
                        } else {
                            songs.map { it.key }.toSet()
                        }
                    }
                )
                ToolbarButton(
                    glyph = Glyph.Close,
                    text = "取消",
                    onClick = exitSelection
                )
            } else {
                ToolbarButton(
                    glyph = Glyph.Play,
                    text = "播放全部",
                    enabled = songs.isNotEmpty(),
                    onClick = onPlayAll
                )
                ToolbarButton(
                    glyph = Glyph.Shuffle,
                    text = "随机播放",
                    enabled = songs.isNotEmpty(),
                    onClick = onPlayShuffle
                )
                ToolbarButton(
                    glyph = Glyph.Checklist,
                    text = "多选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectionMode = true
                        selectedKeys = emptySet()
                    }
                )
                GlyphButton(
                    glyph = Glyph.Edit,
                    onClick = onRename,
                    tint = SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.Delete,
                    onClick = onDelete,
                    tint = SaltTheme.colors.subText
                )
            }
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (songs.isEmpty()) {
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "歌单里还没有歌曲", color = SaltTheme.colors.subText)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "在媒体库列表里右键歌曲，即可添加到歌单",
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().weight(1f),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        bottom = 16.dp
                    )
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { _, song -> song.key }
                    ) { _, song ->
                        SongRow(
                            song = song,
                            selected = song.key == currentKey,
                            selectionMode = selectionMode,
                            checked = song.key in selectedKeys,
                            onClick = {
                                if (selectionMode) {
                                    selectedKeys = if (song.key in selectedKeys) {
                                        selectedKeys - song.key
                                    } else {
                                        selectedKeys + song.key
                                    }
                                } else {
                                    onPlay(song, songs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) }
                        )
                    }
                }
                if (selectionMode) {
                    SelectionBar(
                        count = selectedSongs.size,
                        deleteLabel = "移出歌单",
                        onDelete = {
                            val keys = selectedSongs.map { it.key }.toSet()
                            if (keys.isNotEmpty()) {
                                exitSelection()
                                onRemoveSongs(keys)
                            }
                        },
                        onAddToPlaylist = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onAddToPlaylist(targets)
                            }
                        },
                        onMatchOnline = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onMatchOnline(targets)
                            }
                        },
                        matchOnlineEnabled = selectedSongs.any { it.onlineId == null },
                        onPlaySelected = {
                            val queued = selectedSongs
                            if (queued.isNotEmpty()) {
                                exitSelection()
                                onPlay(queued.first(), queued)
                            }
                        }
                    )
                }
            }
        }
    }
}

/** 播放记录页 */
@Composable
fun HistoryPage(
    songs: List<Song>,
    currentKey: String?,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit,
    onRemoveSongs: (Set<String>) -> Unit,
    onMatchOnline: (List<Song>) -> Unit,
    onClear: () -> Unit
) {
    var selectionMode by remember { mutableStateOf(false) }
    var selectedKeys by remember { mutableStateOf(setOf<String>()) }
    val selectedSongs = remember(songs, selectedKeys) {
        songs.filter { it.key in selectedKeys }
    }
    val allSelected = songs.isNotEmpty() && songs.all { it.key in selectedKeys }
    val exitSelection = {
        selectionMode = false
        selectedKeys = emptySet()
    }
    val listState = rememberLazyListState()
    val toolbar: @Composable () -> Unit = {
        PageToolbar(title = "播放记录", count = songs.size) {
            if (selectionMode) {
                ToolbarButton(
                    glyph = Glyph.Check,
                    text = if (allSelected) "取消全选" else "全选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectedKeys = if (allSelected) {
                            emptySet()
                        } else {
                            songs.map { it.key }.toSet()
                        }
                    }
                )
                ToolbarButton(
                    glyph = Glyph.Close,
                    text = "取消",
                    onClick = exitSelection
                )
            } else {
                ToolbarButton(
                    glyph = Glyph.Checklist,
                    text = "多选",
                    enabled = songs.isNotEmpty(),
                    onClick = {
                        selectionMode = true
                        selectedKeys = emptySet()
                    }
                )
                ToolbarButton(
                    glyph = Glyph.Delete,
                    text = "清空记录",
                    enabled = songs.isNotEmpty(),
                    onClick = onClear
                )
            }
        }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (songs.isEmpty()) {
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(text = "还没有播放记录", color = SaltTheme.colors.subText)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                toolbar()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().weight(1f),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        bottom = 16.dp
                    )
                ) {
                    itemsIndexed(
                        items = songs,
                        key = { _, song -> song.key }
                    ) { _, song ->
                        SongRow(
                            song = song,
                            selected = song.key == currentKey,
                            selectionMode = selectionMode,
                            checked = song.key in selectedKeys,
                            onClick = {
                                if (selectionMode) {
                                    selectedKeys = if (song.key in selectedKeys) {
                                        selectedKeys - song.key
                                    } else {
                                        selectedKeys + song.key
                                    }
                                } else {
                                    onPlay(song, songs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) }
                        )
                    }
                }
                if (selectionMode) {
                    SelectionBar(
                        count = selectedSongs.size,
                        deleteLabel = "移除",
                        onDelete = {
                            val keys = selectedSongs.map { it.key }.toSet()
                            if (keys.isNotEmpty()) {
                                exitSelection()
                                onRemoveSongs(keys)
                            }
                        },
                        onMatchOnline = {
                            val targets = selectedSongs
                            if (targets.isNotEmpty()) {
                                exitSelection()
                                onMatchOnline(targets)
                            }
                        },
                        matchOnlineEnabled = selectedSongs.any { it.onlineId == null }
                    )
                }
            }
        }
    }
}

/** 队列行高，长按拖拽时按它换算目标位置 */
private val QueueRowHeight = 60.dp

/** 播放队列页（移植手机端长按拖拽排序） */
@Composable
fun QueuePage(
    player: DesktopPlayer,
    onShowActions: (Song, Int) -> Unit,
    onClear: () -> Unit
) {
    val queue = player.queue
    val currentKey = player.current?.key
    val listState = rememberLazyListState()
    val currentIndex = queue.indexOfFirst { it.key == currentKey }
    val rowHeightPx = with(LocalDensity.current) { QueueRowHeight.toPx() }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(currentKey) {
        if (currentIndex >= 0) {
            runCatching { listState.animateScrollToItem(currentIndex) }
        }
    }

    // 拖到列表上下边缘时自动滚动；列表滚了多少就补偿拖动位移，让鼠标下的行保持不动
    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        while (isActive) {
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == dragIndex }
            if (item != null) {
                val visualTop = item.offset + dragOffset
                val visualBottom = visualTop + item.size
                val edge = rowHeightPx * 0.7f
                val scroll = when {
                    visualTop < info.viewportStartOffset + edge ->
                        -((info.viewportStartOffset + edge - visualTop) / 6f)
                            .coerceIn(-rowHeightPx * 0.5f, 0f)

                    visualBottom > info.viewportEndOffset - edge ->
                        ((visualBottom - info.viewportEndOffset + edge) / 6f)
                            .coerceIn(0f, rowHeightPx * 0.5f)

                    else -> 0f
                }
                if (scroll != 0f) {
                    listState.scrollBy(scroll)
                    dragOffset += scroll
                }
            }
            delay(16)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "播放队列", count = queue.size) {
            ToolbarButton(
                glyph = Glyph.Delete,
                text = "清空队列",
                enabled = queue.isNotEmpty(),
                onClick = onClear
            )
        }
        if (queue.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "播放队列是空的", color = SaltTheme.colors.subText)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = queue,
                    key = { index, song -> "${index}_${song.key}" }
                ) { index, song ->
                    // 拖动过程中：经过的其它行实时让位（带过渡动画）
                    val targetIndex = if (dragIndex >= 0) {
                        (dragIndex + (dragOffset / rowHeightPx).roundToInt())
                            .coerceIn(0, queue.lastIndex)
                    } else {
                        -1
                    }
                    val shiftTarget = when {
                        dragIndex < 0 || index == dragIndex -> 0f
                        dragIndex < targetIndex && index in (dragIndex + 1)..targetIndex -> -rowHeightPx
                        targetIndex < dragIndex && index in targetIndex until dragIndex -> rowHeightPx
                        else -> 0f
                    }
                    val shift by animateFloatAsState(
                        targetValue = shiftTarget,
                        animationSpec = tween(160),
                        label = "queueShift$index"
                    )
                    QueueRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = { player.playAt(index) },
                        onRemove = { player.removeFromQueue(index) },
                        onMore = { onShowActions(song, index) },
                        modifier = Modifier
                            .zIndex(if (dragIndex == index) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (dragIndex == index) dragOffset else shift
                            },
                        onDragStart = {
                            dragIndex = index
                            dragOffset = 0f
                        },
                        onDrag = { delta -> dragOffset += delta },
                        onDragEnd = {
                            if (dragIndex >= 0) {
                                val target = (dragIndex + (dragOffset / rowHeightPx).roundToInt())
                                    .coerceIn(0, queue.lastIndex)
                                player.moveInQueue(dragIndex, target)
                            }
                            dragIndex = -1
                            dragOffset = 0f
                        }
                    )
                }
            }
        }
    }
}

/** 设置页 */
@Composable
fun SettingsPage(
    settings: SettingsStore,
    library: LibraryStore,
    player: DesktopPlayer,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRescan: () -> Unit,
    onEditSignature: () -> Unit,
    onOpenNeteaseAccount: () -> Unit
) {
    var themeOpen by remember { mutableStateOf(false) }
    var accentColorOpen by remember { mutableStateOf(false) }
    var playModeOpen by remember { mutableStateOf(false) }
    var playerBackgroundOpen by remember { mutableStateOf(false) }
    var lyricStyleOpen by remember { mutableStateOf(false) }
    // 播放器背景设置：入口代码已预留，等安卓端流光样式同步后再显示
    val showPlayerBackgroundSetting = false

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "设置")
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item { SectionTitle(text = "外观") }
            item {
                SettingRow(
                    title = "主题模式",
                    sub = settings.themeMode.label,
                    onClick = { themeOpen = true }
                )
            }
            item {
                SettingRow(
                    title = "强调色",
                    sub = if (settings.accentCustomized) {
                        String.format("#%06X", 0xFFFFFF and settings.accentColor)
                    } else {
                        "SaltUI 默认"
                    },
                    onClick = { accentColorOpen = true }
                )
            }
            item {
                SettingRow(
                    title = "签名",
                    sub = settings.signature.ifBlank { "在侧栏下方显示自定义文本" },
                    onClick = onEditSignature
                )
            }
            if (showPlayerBackgroundSetting) {
                item {
                    SettingRow(
                        title = "播放器背景",
                        sub = settings.playerBackground.label,
                        onClick = { playerBackgroundOpen = true }
                    )
                }
            }
            item { SectionTitle(text = "媒体文件夹") }
            if (library.folders.isEmpty()) {
                item {
                    SettingTip(text = "还没有添加音乐文件夹。桌面版会递归扫描文件夹里的 MP3 / FLAC / WAV / AIFF 音频文件。")
                }
            }
            items(
                count = library.folders.size,
                key = { index -> library.folders[index] }
            ) { index ->
                val folder = library.folders[index]
                SettingRow(
                    title = folder,
                    sub = "点击右侧按钮移除",
                    onClick = null,
                    trailing = {
                        GlyphButton(
                            glyph = Glyph.Delete,
                            onClick = { onRemoveFolder(folder) },
                            size = 32.dp,
                            iconSize = 17.dp,
                            tint = SaltTheme.colors.subText
                        )
                    }
                )
            }
            item {
                SettingRow(
                    title = "添加文件夹",
                    onClick = onAddFolder,
                    trailing = { GlyphIcon(glyph = Glyph.Plus, color = SaltTheme.colors.highlight, modifier = Modifier.size(20.dp)) }
                )
            }
            item {
                SettingRow(
                    title = "重新扫描曲库",
                    sub = if (library.scanning) {
                        "正在扫描 ${library.scannedFiles} / ${library.totalFiles}"
                    } else {
                        "当前共 ${library.songs.size} 首歌曲"
                    },
                    onClick = if (library.scanning) null else onRescan,
                    trailing = {
                        GlyphIcon(
                            glyph = Glyph.Refresh,
                            color = if (library.scanning) SaltTheme.colors.subText.copy(alpha = 0.5f) else SaltTheme.colors.subText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                )
            }
            item { SectionTitle(text = "播放") }
            item {
                SettingRow(
                    title = "播放模式",
                    sub = player.playMode.label,
                    onClick = { playModeOpen = true }
                )
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "音量", fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = "${(player.volume * 100).toInt()}%",
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    DragSlider(
                        value = player.volume,
                        onValueChange = { player.setVolume(it) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            item {
                SettingTip(text = "快捷键：Ctrl + ← / → 上一首 / 下一首，Ctrl + ↑ / ↓ 调节音量。")
            }
            item { SectionTitle(text = "歌词") }
            item {
                SettingRow(
                    title = "歌词样式",
                    sub = "字号、行距、按压动画",
                    onClick = { lyricStyleOpen = true }
                )
            }
            item {
                ItemSwitcher(
                    state = settings.lyricTranslation,
                    onChange = { settings.updateLyricTranslation(it) },
                    text = "显示歌词译文"
                )
            }
            item { SectionTitle(text = "账号") }
            item {
                val nickname = NeteaseAccount.profile?.nickname?.takeIf { it.isNotBlank() }
                SettingRow(
                    title = "网易云账号",
                    sub = if (NeteaseAccount.loggedIn) {
                        "已登录" + (nickname?.let { " · $it" } ?: " · 点击查看")
                    } else {
                        "未登录 · 点击扫码登录"
                    },
                    onClick = onOpenNeteaseAccount
                )
            }
            item { SectionTitle(text = "关于") }
            item {
                SettingRow(
                    title = "版本",
                    sub = "Mizu 桌面版 0.4.5（Windows 预览）",
                    onClick = null
                )
            }
            item {
                SettingRow(
                    title = "数据目录",
                    sub = AppPaths.dataDir.absolutePath,
                    onClick = {
                        runCatching {
                            if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(AppPaths.dataDir)
                        }
                    },
                    trailing = {
                        GlyphIcon(glyph = Glyph.Chevron, color = SaltTheme.colors.subText, modifier = Modifier.size(20.dp))
                    }
                )
            }
            item { SectionTitle(text = "说明") }
            item {
                SettingTip(
                    text = "桌面版当前支持本地媒体库、歌单、播放记录、播放队列、歌词显示与网易云扫码登录。" +
                        "悬浮窗歌词、顶部进度条与在线搜索暂未移植。"
                )
            }
        }
    }

    if (themeOpen) {
        OptionSheet(
            title = "主题模式",
            options = ThemeMode.entries.map { it.name to it.label },
            selected = settings.themeMode.name,
            onPick = { value ->
                ThemeMode.entries.firstOrNull { it.name == value }?.let(settings::updateThemeMode)
                themeOpen = false
            },
            onDismiss = { themeOpen = false }
        )
    }

    if (accentColorOpen) {
        AccentColorDialog(
            initial = if (settings.accentCustomized) {
                Color(settings.accentColor)
            } else {
                SaltTheme.colors.highlight
            },
            onDismiss = { accentColorOpen = false },
            onConfirm = { picked ->
                settings.updateAccentColor(picked.toArgb() or (0xFF shl 24))
                accentColorOpen = false
            },
            onResetDefault = {
                settings.updateAccentColor(0)
                accentColorOpen = false
            }
        )
    }

    if (playerBackgroundOpen && showPlayerBackgroundSetting) {
        OptionSheet(
            title = "播放器背景",
            options = PlayerBackground.entries.map { it.name to it.label },
            selected = settings.playerBackground.name,
            onPick = { value ->
                PlayerBackground.entries.firstOrNull { it.name == value }
                    ?.let(settings::updatePlayerBackground)
                playerBackgroundOpen = false
            },
            onDismiss = { playerBackgroundOpen = false }
        )
    }

    if (playModeOpen) {
        OptionSheet(
            title = "播放模式",
            options = PlayMode.entries.map { it.name to it.label },
            selected = player.playMode.name,
            onPick = { value ->
                PlayMode.entries.firstOrNull { it.name == value }?.let(player::setPlayMode)
                playModeOpen = false
            },
            onDismiss = { playModeOpen = false }
        )
    }

    if (lyricStyleOpen) {
        LyricStyleDialog(onDismiss = { lyricStyleOpen = false })
    }
}

/** 设置项：标题 + 副标题 + 右侧内容 */
@Composable
fun SettingRow(
    title: String,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered && onClick != null) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "settingRowHover"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .hoverable(interactionSource = interaction, enabled = onClick != null)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!sub.isNullOrBlank()) {
                Text(
                    text = sub,
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        } else if (onClick != null) {
            Spacer(modifier = Modifier.width(8.dp))
            GlyphIcon(
                glyph = Glyph.Chevron,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 设置页里的灰色说明文字 */
@Composable
fun SettingTip(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp),
        color = SaltTheme.colors.subText,
        fontSize = 13.sp,
        lineHeight = 19.sp
    )
}

/** 歌曲信息弹窗 */
@Composable
fun SongInfoDialog(song: Song, onDismiss: () -> Unit) {
    val sizeText = remember(song.filePath) {
        runCatching {
            val length = song.file.length()
            when {
                length >= 1024 * 1024 -> String.format("%.2f MB", length / 1024.0 / 1024.0)
                length >= 1024 -> String.format("%.1f KB", length / 1024.0)
                else -> "$length B"
            }
        }.getOrDefault("-")
    }
    MessageDialog(
        title = "歌曲信息",
        message = buildString {
            appendLine("标题：${song.title}")
            appendLine("艺术家：${song.artist}")
            if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
            appendLine("时长：${formatDuration(song.durationMs)}")
            if (song.formatInfo.isNotBlank()) appendLine("格式：${song.formatInfo}")
            appendLine("大小：$sizeText")
            append("路径：${song.filePath}")
        },
        onDismiss = onDismiss
    )
}
