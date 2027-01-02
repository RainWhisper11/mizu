@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.AppPaths
import com.rainw.mizu.desktop.data.CloseBehavior
import com.rainw.mizu.desktop.data.DesktopNeteasePlaylists
import com.rainw.mizu.desktop.data.DesktopNeteaseSheet
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.ListenStatsAccess
import com.rainw.mizu.desktop.data.ListenStatsStore
import com.rainw.mizu.desktop.data.formatListenHours
import com.rainw.mizu.desktop.data.sortSongs
import com.rainw.mizu.desktop.data.NeteaseAccount
import com.rainw.mizu.desktop.data.PlayMode
import com.rainw.mizu.desktop.data.PlayerBackground
import com.rainw.mizu.desktop.data.Playlist
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.ThemeMode
import com.rainw.mizu.desktop.data.UpdateManager
import com.rainw.mizu.desktop.data.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.Desktop
import kotlin.math.roundToInt

/**
 * 侧栏切页时页面内容仍保持原有上下位移，标题栏通过反向补偿位移实现「原地淡入淡出」：
 * 父级页面向上/下移动多少，这里就反向移动多少，视觉上标题栏不位移、只跟随淡入淡出。
 */
@Composable
fun Modifier.pageTitleTransition(): Modifier {
    val transition = LocalPageTitleTransition.current
    val density = LocalDensity.current
    val shiftPx = with(density) { 24.dp.toPx() }
    var offsetY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(transition?.navId, transition?.currentNavId, transition?.sidebarDown) {
        val t = transition
        val down = t?.sidebarDown
        if (t == null || down == null) {
            offsetY = 0f
            return@LaunchedEffect
        }
        val sign = if (down) 1f else -1f
        val entering = t.navId == t.currentNavId
        val anim = Animatable(0f)
        if (entering) {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 190,
                    delayMillis = 45,
                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                )
            ) {
                offsetY = -sign * shiftPx * (1f - value)
            }
        } else {
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = 120,
                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                )
            ) {
                offsetY = sign * shiftPx * value
            }
        }
        offsetY = 0f
    }
    return this.graphicsLayer { translationY = offsetY }
}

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
            .pageTitleTransition()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            GlyphButton(glyph = Glyph.Back, onClick = onBack)
            Spacer(modifier = Modifier.width(2.dp))
        } else {
            Spacer(modifier = Modifier.width(10.dp))
        }
        // 标题与数量整体占满左侧剩余宽度，保证右侧操作区始终贴边；
        // 之前用两个 weight 平分宽度，标题 fill=false 时会留下空隙，导致操作按钮停在偏中央的位置
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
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
        }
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
                    textStyle = TextStyle(
                        color = SaltTheme.colors.text,
                        fontSize = 13.sp,
                        fontFamily = AppFontFamily
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus()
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
    continuousAdd: Boolean,
    onToggleContinuousAdd: () -> Unit,
    onContinuousAdd: (Song) -> Unit,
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
                GlyphButton(
                    glyph = Glyph.Check,
                    onClick = {
                        selectedKeys = if (allSelected) {
                            emptySet()
                        } else {
                            songs.map { it.key }.toSet()
                        }
                    },
                    enabled = songs.isNotEmpty(),
                    tint = if (allSelected) SaltTheme.colors.highlight else SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = exitSelection,
                    tint = SaltTheme.colors.subText
                )
            } else {
                SearchField(
                    value = query,
                    onChange = { query = it },
                    modifier = Modifier.width(230.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                GlyphButton(
                    glyph = Glyph.Shuffle,
                    onClick = {
                        if (songs.isNotEmpty()) {
                            val shuffled = songs.shuffled()
                            onPlay(shuffled.first(), shuffled)
                        }
                    },
                    enabled = songs.isNotEmpty(),
                    tint = SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.Sort,
                    onClick = { sortOpen = true },
                    tint = SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.PlaylistAdd,
                    onClick = onToggleContinuousAdd,
                    enabled = songs.isNotEmpty(),
                    tint = if (continuousAdd) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    selected = continuousAdd
                )
                GlyphButton(
                    glyph = Glyph.Checklist,
                    onClick = {
                        selectionMode = true
                        selectedKeys = emptySet()
                    },
                    enabled = songs.isNotEmpty(),
                    tint = SaltTheme.colors.subText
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
                    modifier = Modifier.fillMaxSize().weight(1f).smoothScroll(listState),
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
                                } else if (continuousAdd) {
                                    onContinuousAdd(song)
                                } else {
                                    onPlay(song, songs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) },
                            onAltClick = { onContinuousAdd(song) }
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
                        matchOnlineEnabled = selectedSongs.isNotEmpty(),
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

/** 歌单列表页：顶部与安卓端一致分为本地 / 网易云两类 */
@Composable
fun PlaylistsPage(
    playlists: List<Playlist>,
    currentKey: String? = null,
    continuousAdd: Boolean = false,
    onContinuousAdd: (Song) -> Unit = {},
    onMovePlaylist: (Int, Int) -> Unit = { _, _ -> },
    onOpen: (Playlist) -> Unit,
    onCreate: () -> Unit,
    onRename: (Playlist) -> Unit,
    onDelete: (Playlist) -> Unit,
    onPlay: (Song, List<Song>) -> Unit = { _, _ -> },
    onPlayNext: (Song) -> Unit = {},
    onShowActions: (Song, List<Song>) -> Unit = { _, _ -> }
) {
    val scope = rememberCoroutineScope()
    var actionPlaylist by remember { mutableStateOf<Playlist?>(null) }
    // 长按歌单进入编辑状态：右侧换成移除键，编辑状态下可拖动排序（逻辑同播放队列页）
    var editMode by remember { mutableStateOf(false) }
    var neteaseTab by remember { mutableStateOf(false) }
    var openedSheet by remember { mutableStateOf<DesktopNeteaseSheet?>(null) }
    var sheetSongs by remember { mutableStateOf<List<Song>?>(null) }
    var sheetLoading by remember { mutableStateOf(false) }
    var sheetError by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val neteaseListState = rememberLazyListState()
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val rowHeightPx = with(density) { 71.dp.toPx() }
    val hotZonePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollSpeed = with(density) { 680.dp.toPx() }
    // 拖到列表上下边缘时自动滚动；上下对称、限速，按实际滚动量补偿拖动位移
    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        autoScrollForDrag(
            listState = listState,
            pointerYProvider = { dragPointerY },
            hotZonePx = hotZonePx,
            maxSpeedPxPerSec = maxAutoScrollSpeed
        ) { actual -> dragOffset += actual }
    }
    val clampedDragOffset by remember {
        derivedStateOf {
            if (dragIndex < 0) {
                0f
            } else {
                clampDragTranslation(listState, dragIndex, rowHeightPx, dragOffset)
            }
        }
    }
    LaunchedEffect(editMode) {
        if (!editMode) {
            dragIndex = -1
            dragOffset = 0f
        }
    }

    LaunchedEffect(neteaseTab, NeteaseAccount.loggedIn) {
        if (!NeteaseAccount.loggedIn) {
            DesktopNeteasePlaylists.clear()
        } else if (neteaseTab && !DesktopNeteasePlaylists.loaded) {
            DesktopNeteasePlaylists.refresh()
        }
    }

    fun openNeteaseSheet(sheet: DesktopNeteaseSheet) {
        openedSheet = sheet
        sheetSongs = null
        sheetError = null
        sheetLoading = true
        scope.launch {
            val result = runCatching { DesktopNeteasePlaylists.songs(sheet.id) }
            sheetLoading = false
            result
                .onSuccess { sheetSongs = it }
                .onFailure { sheetError = it.message ?: "读取歌单失败" }
        }
    }

    val opened = openedSheet
    if (opened != null) {
        NeteasePlaylistDetailPage(
            sheet = opened,
            songs = sheetSongs,
            loading = sheetLoading,
            error = sheetError,
            currentKey = currentKey,
            continuousAdd = continuousAdd,
            onBack = { openedSheet = null },
            onRetry = { openNeteaseSheet(opened) },
            onPlay = onPlay,
            onPlayNext = onPlayNext,
            onShowActions = onShowActions,
            onContinuousAdd = onContinuousAdd
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "歌单", count = if (neteaseTab) null else playlists.size) {
            if (neteaseTab) {
                GlyphButton(
                    glyph = Glyph.Refresh,
                    onClick = {
                        if (!DesktopNeteasePlaylists.loading) {
                            scope.launch { DesktopNeteasePlaylists.refresh() }
                        }
                    },
                    enabled = !DesktopNeteasePlaylists.loading,
                    tint = SaltTheme.colors.subText
                )
            } else if (editMode) {
                ToolbarButton(
                    glyph = Glyph.Check,
                    text = "完成",
                    onClick = { editMode = false },
                    tint = SaltTheme.colors.highlight
                )
            } else {
                ToolbarButton(
                    glyph = Glyph.Plus,
                    text = "新建歌单",
                    onClick = onCreate,
                    tint = SaltTheme.colors.highlight
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp)
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlatformTab(
                text = "本地",
                selected = !neteaseTab,
                onClick = { if (neteaseTab) neteaseTab = false }
            )
            Spacer(modifier = Modifier.width(8.dp))
            PlatformTab(
                text = "网易云",
                selected = neteaseTab,
                onClick = { if (!neteaseTab) neteaseTab = true }
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (neteaseTab) {
            val sheets = DesktopNeteasePlaylists.items
            when {
                !NeteaseAccount.loggedIn -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "还没登录网易云账号，在设置 → 网易云账号里登录后即可查看网络歌单",
                        color = SaltTheme.colors.subText,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 32.dp)
                    )
                }
                DesktopNeteasePlaylists.loading && sheets.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "正在加载歌单…", color = SaltTheme.colors.subText, fontSize = 14.sp)
                }
                DesktopNeteasePlaylists.error != null && sheets.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = DesktopNeteasePlaylists.error.orEmpty(),
                            color = SaltTheme.colors.subText,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        EmptyHintLink(
                            text = "重试",
                            onClick = { scope.launch { DesktopNeteasePlaylists.refresh() } }
                        )
                    }
                }
                sheets.isEmpty() -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = "账号里还没有歌单", color = SaltTheme.colors.subText, fontSize = 14.sp)
                }
                else -> LazyColumn(
                    state = neteaseListState,
                    modifier = Modifier.fillMaxSize().smoothScroll(neteaseListState),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${sheets.size} 个歌单",
                                color = SaltTheme.colors.subText,
                                style = SaltTheme.textStyles.sub,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    itemsIndexed(
                        items = sheets,
                        key = { _, sheet -> sheet.id }
                    ) { _, sheet ->
                        NeteasePlaylistRow(
                            sheet = sheet,
                            onClick = { openNeteaseSheet(sheet) }
                        )
                    }
                }
            }
        } else {
            if (playlists.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "还没有歌单", color = SaltTheme.colors.subText)
                        Spacer(modifier = Modifier.height(10.dp))
                        EmptyHintLink(text = "新建歌单", onClick = onCreate)
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .smoothScroll(listState)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    dragPointerY = down.position.y
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        dragPointerY = change.position.y
                                        if (!change.pressed) break
                                    }
                                }
                            },
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        itemsIndexed(
                            items = playlists,
                            key = { _, playlist -> playlist.id }
                        ) { index, playlist ->
                            // 拖动过程中：经过的其它行实时让位（带过渡动画），逻辑同播放队列页
                            val targetIndex = if (dragIndex >= 0) {
                                (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                    .coerceIn(0, playlists.lastIndex)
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
                                label = "desktopPlaylistShift$index"
                            )
                            PlaylistRow(
                                playlist = playlist,
                                editing = editMode,
                                modifier = Modifier
                                    .zIndex(if (dragIndex == index) 1f else 0f)
                                    .graphicsLayer {
                                        if (dragIndex == index) alpha = 0f else translationY = shift
                                    },
                                onDragStart = {
                                    if (!editMode) {
                                        editMode = true
                                    } else {
                                        dragIndex = index
                                        dragOffset = 0f
                                    }
                                },
                                onDrag = { dragOffset += it },
                                onDragEnd = {
                                    if (dragIndex >= 0) {
                                        val target = (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                            .coerceIn(0, playlists.lastIndex)
                                        onMovePlaylist(dragIndex, target)
                                    }
                                    dragIndex = -1
                                    dragOffset = 0f
                                },
                                onClick = { if (!editMode) onOpen(playlist) },
                                onRemove = { if (editMode) onDelete(playlist) },
                                onMore = { actionPlaylist = playlist }
                            )
                        }
                    }
                    // 浮动拖动行：独立于 LazyColumn 渲染，列表滚多远都不会被回收
                    val dragPlaylist = playlists.getOrNull(dragIndex)
                    val dragItemOffset = if (dragIndex >= 0) {
                        lazyItemViewportOffset(listState, dragIndex, rowHeightPx)
                    } else {
                        null
                    }
                    if (dragPlaylist != null && dragItemOffset != null) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset { IntOffset(0, (dragItemOffset + clampedDragOffset).roundToInt()) }
                                .fillMaxWidth()
                        ) {
                            PlaylistRow(
                                playlist = dragPlaylist,
                                editing = editMode,
                                visualOnly = true,
                                onClick = {},
                                onMore = {}
                            )
                        }
                    }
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
    editing: Boolean = false,
    modifier: Modifier = Modifier,
    visualOnly: Boolean = false,
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onClick: () -> Unit,
    onRemove: () -> Unit = {},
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
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .height(71.dp)
            .then(
                if (visualOnly) {
                    Modifier
                } else {
                    Modifier
                        .hoverable(interactionSource = interaction)
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick
                        )
                        .pointerInput(playlist.id) {
                            detectShortLongPressDrag(
                                onDragStart = { onDragStart() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    onDrag(amount.y)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            )
                        }
                }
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
            if (editing) {
                // 编辑状态的移除键：红底白横杠，与安卓端一致
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE5484D))
                        .then(
                            if (visualOnly) Modifier else Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onRemove
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(9.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(Color.White)
                    )
                }
            } else {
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
}

/** 网易云歌单行：封面取歌单封面地址，点击后进入只读歌曲列表 */
@Composable
private fun NeteasePlaylistRow(
    sheet: DesktopNeteaseSheet,
    onClick: () -> Unit
) {
    val coverSong = remember(sheet.id, sheet.coverUrl) {
        Song(
            id = -sheet.id,
            title = sheet.name,
            artist = "",
            album = "",
            durationMs = 0L,
            filePath = "",
            onlineId = "wy|${sheet.id}",
            artworkUrl = sheet.coverUrl.takeIf { it.isNotBlank() }
        )
    }
    val art = rememberAlbumArt(coverSong)
    val light = isLightTheme()
    val rippleColor = if (light) RippleColorLight else RippleColorDark
    val hoverColor = hoverFill(light)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "neteasePlaylistRowHover"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            .height(71.dp)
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
                    text = sheet.name,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "${sheet.trackCount} 首",
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            GlyphIcon(
                glyph = Glyph.Chevron,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 网易云歌单详情页：只读展示歌单歌曲，支持播放、下一首播放与操作菜单 */
@Composable
private fun NeteasePlaylistDetailPage(
    sheet: DesktopNeteaseSheet,
    songs: List<Song>?,
    loading: Boolean,
    error: String?,
    currentKey: String?,
    continuousAdd: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit,
    onContinuousAdd: (Song) -> Unit
) {
    val listState = rememberLazyListState()
    var sort by remember(sheet.id) { mutableStateOf<LibraryStore.Sort?>(null) }
    var sortOpen by remember(sheet.id) { mutableStateOf(false) }
    val statsRevision = ListenStatsAccess.store?.revision ?: 0
    val sortedSongs = remember(songs, sort, statsRevision) {
        songs?.let { sortSongs(it, sort ?: LibraryStore.Sort.Title, ListenStatsAccess.store) }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = sheet.name, count = songs?.size, onBack = onBack) {
            GlyphButton(
                glyph = Glyph.Shuffle,
                onClick = {
                    val list = songs?.takeIf { it.isNotEmpty() } ?: return@GlyphButton
                    val shuffled = list.shuffled()
                    onPlay(shuffled.first(), shuffled)
                },
                enabled = !songs.isNullOrEmpty(),
                tint = SaltTheme.colors.subText
            )
            GlyphButton(
                glyph = Glyph.Sort,
                onClick = { sortOpen = true },
                tint = SaltTheme.colors.subText
            )
        }
        when {
            loading && songs == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "正在加载歌曲…", color = SaltTheme.colors.subText, fontSize = 14.sp)
            }
            error != null && songs == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = error, color = SaltTheme.colors.subText, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(10.dp))
                    EmptyHintLink(text = "重试", onClick = onRetry)
                }
            }
            songs.isNullOrEmpty() -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "这个歌单里还没有歌曲", color = SaltTheme.colors.subText, fontSize = 14.sp)
            }
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().weight(1f).smoothScroll(listState),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
            ) {
                val displaySongs = sortedSongs ?: songs.orEmpty()
                itemsIndexed(
                    items = displaySongs,
                    key = { _, song -> song.key }
                ) { _, song ->
                    SongRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = {
                            if (continuousAdd) onContinuousAdd(song) else onPlay(song, displaySongs)
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, displaySongs) },
                        onAltClick = { onContinuousAdd(song) }
                    )
                }
            }
        }
    }
    if (sortOpen) {
        OptionSheet(
            title = "排序方式",
            options = listOf("Default" to "默认顺序") +
                LibraryStore.Sort.entries.map { it.name to it.label },
            selected = sort?.name ?: "Default",
            onPick = { value ->
                sort = LibraryStore.Sort.entries.firstOrNull { it.name == value }
                sortOpen = false
            },
            onDismiss = { sortOpen = false }
        )
    }
}

/** 歌单详情页 */
@Composable
fun PlaylistDetailPage(
    playlist: Playlist,
    currentKey: String?,
    continuousAdd: Boolean,
    onToggleContinuousAdd: () -> Unit,
    onContinuousAdd: (Song) -> Unit,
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
    var sort by remember(playlist.id) { mutableStateOf<LibraryStore.Sort?>(null) }
    var sortOpen by remember(playlist.id) { mutableStateOf(false) }
    val statsRevision = ListenStatsAccess.store?.revision ?: 0
    val sortValue = sort
    val sortedSongs = remember(songs, sortValue, statsRevision) {
        if (sortValue == null) songs else sortSongs(songs, sortValue, ListenStatsAccess.store)
    }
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
                GlyphButton(
                    glyph = Glyph.Check,
                    onClick = {
                        selectedKeys = if (allSelected) {
                            emptySet()
                        } else {
                            songs.map { it.key }.toSet()
                        }
                    },
                    enabled = songs.isNotEmpty(),
                    tint = if (allSelected) SaltTheme.colors.highlight else SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = exitSelection,
                    tint = SaltTheme.colors.subText
                )
            } else {
                GlyphButton(
                    glyph = Glyph.Shuffle,
                    onClick = onPlayShuffle,
                    enabled = songs.isNotEmpty(),
                    tint = SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.Sort,
                    onClick = { sortOpen = true },
                    tint = SaltTheme.colors.subText
                )
                GlyphButton(
                    glyph = Glyph.PlaylistAdd,
                    onClick = onToggleContinuousAdd,
                    enabled = songs.isNotEmpty(),
                    tint = if (continuousAdd) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    selected = continuousAdd
                )
                GlyphButton(
                    glyph = Glyph.Checklist,
                    onClick = {
                        selectionMode = true
                        selectedKeys = emptySet()
                    },
                    enabled = songs.isNotEmpty(),
                    tint = SaltTheme.colors.subText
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
                    modifier = Modifier.fillMaxSize().weight(1f).smoothScroll(listState),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        bottom = 16.dp
                    )
                ) {
                    itemsIndexed(
                        items = sortedSongs,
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
                                } else if (continuousAdd) {
                                    onContinuousAdd(song)
                                } else {
                                    onPlay(song, sortedSongs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, sortedSongs) },
                            onAltClick = { onContinuousAdd(song) }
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
                        matchOnlineEnabled = selectedSongs.isNotEmpty(),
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
    if (sortOpen) {
        OptionSheet(
            title = "排序方式",
            options = listOf("Default" to "默认顺序") +
                LibraryStore.Sort.entries.map { it.name to it.label },
            selected = sort?.name ?: "Default",
            onPick = { value ->
                sort = LibraryStore.Sort.entries.firstOrNull { it.name == value }
                sortOpen = false
            },
            onDismiss = { sortOpen = false }
        )
    }
}

/** 播放记录页 */
@Composable
fun HistoryPage(
    songs: List<Song>,
    currentKey: String?,
    continuousAdd: Boolean,
    onToggleContinuousAdd: () -> Unit,
    onContinuousAdd: (Song) -> Unit,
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
        PageToolbar(title = "历史", count = songs.size) {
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
                    glyph = Glyph.PlaylistAdd,
                    text = "连续添加",
                    enabled = songs.isNotEmpty(),
                    tint = if (continuousAdd) SaltTheme.colors.highlight else null,
                    onClick = onToggleContinuousAdd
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
                    modifier = Modifier.fillMaxSize().weight(1f).smoothScroll(listState),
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
                                } else if (continuousAdd) {
                                    onContinuousAdd(song)
                                } else {
                                    onPlay(song, songs)
                                }
                            },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) },
                            onAltClick = { onContinuousAdd(song) }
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
    val currentIndex = queue.indexOfFirst { it.key == currentKey }
    // 进入队列页时直接定位到当前歌曲，不再播放一次「从顶部滚到当前行」的动画，
    // 避免切换页面时出现额外的向上位移；之后当前歌曲变化才跟随滚动
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    )
    val rowHeightPx = with(LocalDensity.current) { QueueRowHeight.toPx() }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val hotZonePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollSpeed = with(density) { 680.dp.toPx() }
    var lastScrolledKey by remember { mutableStateOf(currentKey) }

    LaunchedEffect(currentKey) {
        if (currentKey != lastScrolledKey) {
            lastScrolledKey = currentKey
            if (currentIndex >= 0) {
                runCatching { listState.animateScrollToItem(currentIndex) }
            }
        }
    }

    // 拖到列表上下边缘时自动滚动；上下对称、限速，按实际滚动量补偿拖动位移
    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        autoScrollForDrag(
            listState = listState,
            pointerYProvider = { dragPointerY },
            hotZonePx = hotZonePx,
            maxSpeedPxPerSec = maxAutoScrollSpeed
        ) { actual -> dragOffset += actual }
    }

    // 拖动位移钳在视口内：排序目标与浮动行显示都用它，指针拖出窗口外时目标停在边界
    val clampedDragOffset by remember {
        derivedStateOf {
            if (dragIndex < 0) {
                0f
            } else {
                clampDragTranslation(listState, dragIndex, rowHeightPx, dragOffset)
            }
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
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clipToBounds()
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .smoothScroll(listState)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                dragPointerY = down.position.y
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    dragPointerY = change.position.y
                                    if (!change.pressed) break
                                }
                            }
                        },
                    contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
                ) {
                    itemsIndexed(
                        items = queue,
                        key = { index, song -> "${index}_${song.key}" }
                    ) { index, song ->
                        // 拖动过程中：经过的其它行实时让位（带过渡动画）
                        val targetIndex = if (dragIndex >= 0) {
                            (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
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
                                    // 被拖行原位隐藏，由列表上方浮动的视觉副本显示
                                    if (dragIndex == index) alpha = 0f else translationY = shift
                                },
                            onDragStart = {
                                dragIndex = index
                                dragOffset = 0f
                            },
                            onDrag = { delta -> dragOffset += delta },
                            onDragEnd = {
                                if (dragIndex >= 0) {
                                    val target = (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                        .coerceIn(0, queue.lastIndex)
                                    player.moveInQueue(dragIndex, target)
                                }
                                dragIndex = -1
                                dragOffset = 0f
                            }
                        )
                    }
                }
                // 浮动拖动行：独立于 LazyColumn 渲染，列表滚多远都不会被回收而消失；
                // 显示位置 = 行布局位置 + 钳制后的拖动位移，拖出窗口时停在列表边界
                val dragSong = queue.getOrNull(dragIndex)
                val dragItemOffset = if (dragIndex >= 0) {
                    lazyItemViewportOffset(listState, dragIndex, rowHeightPx)
                } else {
                    null
                }
                if (dragSong != null && dragItemOffset != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(horizontal = 10.dp)
                            .offset { IntOffset(0, (dragItemOffset + clampedDragOffset).roundToInt()) }
                            .fillMaxWidth()
                    ) {
                        QueueRow(
                            song = dragSong,
                            selected = dragSong.key == currentKey,
                            onClick = {},
                            onRemove = {},
                            visualOnly = true
                        )
                    }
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
    subPage: DesktopSettingsSub?,
    onOpenSubPage: (DesktopSettingsSub) -> Unit,
    onBackSub: () -> Unit,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onRescan: () -> Unit,
    onEditSignature: () -> Unit,
    onOpenNeteaseAccount: () -> Unit,
    onDedupeSongs: () -> Unit,
    onClearPlayback: () -> Unit,
    onMessage: (String) -> Unit,
    stats: ListenStatsStore
) {
    // 与歌单详情一致的子页过渡：进入子页从右滑入，返回向左滑出
    AnimatedContent(
        targetState = subPage,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            // 子页只会越进越深：目标是子页就是前进方向（关于→开源许可→详情都是前进），null 是返回
            val forward = targetState != null
            val dir = if (forward) 1 else -1
            val spec = tween<IntOffset>(
                durationMillis = 320,
                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
            )
            (slideInHorizontally(spec) { dir * it } + fadeIn(tween(220))) togetherWith
                (slideOutHorizontally(spec) { -dir * it } + fadeOut(tween(220)))
        },
        label = "settingsSubPage"
    ) { currentSub ->
    if (currentSub != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            PageToolbar(title = currentSub.title, onBack = onBackSub)
            when (currentSub) {
                DesktopSettingsSub.Netease -> NeteaseAccountSubPage(settings, player, onMessage)
                DesktopSettingsSub.LyricStyle -> LyricStylePageContent(Modifier.fillMaxSize())
                DesktopSettingsSub.SidebarKeys -> SidebarKeysSubPage()
                DesktopSettingsSub.Stats -> StatsSubPage(stats)
                DesktopSettingsSub.About -> AboutPageContent(onOpenLicenses = { onOpenSubPage(DesktopSettingsSub.Licenses) })
                DesktopSettingsSub.Licenses -> LicensesContent(onOpenDetail = { onOpenSubPage(DesktopSettingsSub.LicenseDetail) })
                DesktopSettingsSub.LicenseDetail -> LicenseDetailContent()
                DesktopSettingsSub.Debug -> DebugSubPage(
                    settings = settings,
                    onTriggerUpdate = {
                        UpdateManager.check(
                            manual = true,
                            ignoreWindowsPackage = true
                        ) { message -> message?.let(onMessage) }
                    },
                    onClearPlayback = onClearPlayback,
                    onDedupeSongs = onDedupeSongs
                )
            }
        }
    } else {
    var themeOpen by remember { mutableStateOf(false) }
    var accentColorOpen by remember { mutableStateOf(false) }
    var playerBackgroundOpen by remember { mutableStateOf(false) }
    var closeBehaviorOpen by remember { mutableStateOf(false) }
    var lyricSourceOpen by remember { mutableStateOf(false) }
    var updateChecking by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "设置")
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().smoothScroll(listState),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item { SectionTitle(text = "账号") }
            item {
                val nickname = NeteaseAccount.profile?.nickname?.takeIf { it.isNotBlank() }
                SettingRow(
                    title = "网易云",
                    sub = if (NeteaseAccount.loggedIn) {
                        "已登录" + (nickname?.let { " · $it" } ?: "")
                    } else {
                        "未登录"
                    },
                    onClick = { onOpenSubPage(DesktopSettingsSub.Netease) }
                )
            }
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
            item {
                SettingRow(
                    title = "播放器背景",
                    sub = settings.playerBackground.label,
                    onClick = { playerBackgroundOpen = true }
                )
            }
            item {
                SettingRow(
                    title = "关闭键行为",
                    sub = settings.closeBehavior.label,
                    onClick = { closeBehaviorOpen = true }
                )
            }
            item {
                SettingRow(
                    title = "自定义侧栏按键",
                    sub = "排序、改名、隐藏与收起",
                    onClick = { onOpenSubPage(DesktopSettingsSub.SidebarKeys) }
                )
            }
            item { SectionTitle(text = "媒体文件夹（白名单）") }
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
                    titleColor = SaltTheme.colors.highlight,
                    showArrow = false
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
            item { SectionTitle(text = "播放") }
            item {
                SettingTip(text = "快捷键：Ctrl + ← / → 上一首 / 下一首，Ctrl + ↑ / ↓ 调节音量；空格键暂停 / 播放。")
            }
            item { SectionTitle(text = "歌词") }
            item {
                SettingRow(
                    title = "歌词样式",
                    sub = "字号、行距、按压动画",
                    onClick = { onOpenSubPage(DesktopSettingsSub.LyricStyle) }
                )
            }
            item {
                SettingRow(
                    title = "联网歌词优先源",
                    sub = desktopLyricSourceLabel(settings.lyricSource),
                    onClick = { lyricSourceOpen = true }
                )
            }
            item { SectionTitle(text = "搜索") }
            item {
                SettingSwitcherRow(
                    state = settings.defaultOnlineSearch,
                    onChange = { settings.updateDefaultOnlineSearch(it) },
                    text = "默认使用联网搜索"
                )
            }
            item { SectionTitle(text = "统计") }
            item {
                val statsRevision = stats.revision
                SettingRow(
                    title = "听歌统计",
                    sub = remember(statsRevision) {
                        "听歌时长 ${formatListenHours(stats.totalListenMs())} · 互联 ${stats.totalConnects()} 次"
                    },
                    onClick = { onOpenSubPage(DesktopSettingsSub.Stats) }
                )
            }
            item { SectionTitle(text = "更新") }
            item {
                SettingSwitcherRow(
                    state = settings.autoCheckUpdate,
                    onChange = { settings.updateAutoCheckUpdate(it) },
                    text = "自动检查更新"
                )
            }
            item {
                SettingRow(
                    title = "立即检查更新",
                    sub = if (updateChecking) "正在检查…" else "当前版本 ${UpdateManager.CURRENT_VERSION}",
                    onClick = {
                        if (!updateChecking) {
                            updateChecking = true
                            UpdateManager.check(manual = true) { message ->
                                updateChecking = false
                                message?.let(onMessage)
                            }
                        }
                    }
                )
            }
            item { SectionTitle(text = "调试") }
            item {
                SettingRow(
                    title = "功能调试",
                    onClick = { onOpenSubPage(DesktopSettingsSub.Debug) }
                )
            }
            item { SectionTitle(text = "关于") }
            item {
                SettingRow(
                    title = "关于",
                    sub = "Mizu 桌面版 ${UpdateManager.CURRENT_VERSION}",
                    onClick = { onOpenSubPage(DesktopSettingsSub.About) }
                )
            }
        }
    }

    if (themeOpen) {
        CenterOptionDialog(
            title = "主题模式",
            options = ThemeMode.entries.map { it.name to it.label },
            selected = settings.themeMode.name,
            onPick = { value ->
                ThemeMode.entries.firstOrNull { it.name == value }?.let(settings::updateThemeMode)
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

    if (playerBackgroundOpen) {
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

    if (closeBehaviorOpen) {
        CenterOptionDialog(
            title = "关闭键行为",
            options = CloseBehavior.entries.map { it.name to it.label },
            selected = settings.closeBehavior.name,
            onPick = { value ->
                CloseBehavior.entries.firstOrNull { it.name == value }
                    ?.let(settings::updateCloseBehavior)
            },
            onDismiss = { closeBehaviorOpen = false }
        )
    }

    if (lyricSourceOpen) {
        OptionSheet(
            title = "联网歌词优先源",
            options = listOf(
                "auto" to "自动",
                "wy" to "网易云（推荐）",
                "kw" to "酷我",
                "tx" to "QQ音乐",
                "kg" to "酷狗"
            ),
            selected = settings.lyricSource,
            onPick = { value ->
                settings.updateLyricSource(value)
                lyricSourceOpen = false
            },
            onDismiss = { lyricSourceOpen = false }
        )
    }
    }
    }
}

/** 歌词优先源的显示名 */
private fun desktopLyricSourceLabel(value: String): String = when (value) {
    "wy" -> "网易云（推荐）"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "自动（跟歌曲原平台）"
}

/** 设置项：标题 + 副标题 + 右侧内容 */
@Composable
fun SettingRow(
    title: String,
    sub: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    titleColor: Color? = null,
    showArrow: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered && !pressed && onClick != null) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "settingRowHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "settingRowPress"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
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
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = titleColor ?: SaltTheme.colors.text,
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
        } else if (onClick != null && showArrow) {
            Spacer(modifier = Modifier.width(8.dp))
            GlyphIcon(
                glyph = Glyph.Chevron,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 设置页开关行：整行矩形悬停 / 按压底色，与 SettingRow 保持一致 */
@Composable
fun SettingSwitcherRow(
    state: Boolean,
    onChange: (Boolean) -> Unit,
    text: String,
    sub: String? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "settingSwitchHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "settingSwitchPress"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (state) 22.dp else 2.dp,
        animationSpec = tween(HoverFadeMs),
        label = "settingSwitchThumb"
    )
    val trackColor by animateColorAsState(
        targetValue = if (state) SaltTheme.colors.highlight else SaltTheme.colors.stroke,
        animationSpec = tween(HoverFadeMs),
        label = "settingSwitchTrack"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = { onChange(!state) }
            )
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = text, fontSize = 15.sp)
            if (!sub.isNullOrBlank()) {
                Text(text = sub, color = SaltTheme.colors.subText, fontSize = 12.sp)
            }
        }
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 24.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(trackColor)
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .padding(top = 2.dp)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color.White)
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
        title = "播放信息",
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
