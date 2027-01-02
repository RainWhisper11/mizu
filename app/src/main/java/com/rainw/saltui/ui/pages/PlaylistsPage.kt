package com.rainw.saltui.ui.pages

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import com.rainw.saltui.ui.autoScrollForDrag
import com.rainw.saltui.ui.clampDragTranslation
import com.rainw.saltui.ui.lazyItemViewportOffset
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.NeteaseApi
import com.rainw.saltui.data.NeteasePlaylists
import com.rainw.saltui.data.NeteaseSheet
import com.rainw.saltui.data.OnlineMusic
import com.rainw.saltui.data.OnlineSheet
import com.rainw.saltui.data.Playlist
import com.rainw.saltui.data.PlaylistStore
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.stampAddedAt
import com.rainw.saltui.ui.AlbumArtImage
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.PressRipple
import com.rainw.saltui.ui.PlatformTab
import com.rainw.saltui.ui.RippleColorDark
import com.rainw.saltui.ui.RippleColorLight
import com.rainw.saltui.ui.SongAction
import com.rainw.saltui.ui.SongActionSheet
import com.rainw.saltui.ui.rememberAlbumArt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun PlaylistsPage(
    store: PlaylistStore,
    library: List<Song>,
    onOpenPlaylist: (Playlist) -> Unit,
    // 从联网歌单导入成功后回调（用来判断是否是「第一条歌单」）
    onNeteaseImported: () -> Unit = {},
    // 空媒体库里的「从网易云导入歌单」入口：由外层置 true 直接打开导入弹窗
    startImport: Boolean = false,
    onImportStarted: () -> Unit = {},
    // 导入网易云歌单时，把歌单里的歌曲一并加入媒体库
    onAddOnlineToLibrary: (List<Song>) -> Unit = {},
    // 绑定网络歌单：交给外层打开选择弹窗
    onRequestBind: (Playlist) -> Unit = {},
    // 顶部标签是否停在「网易云」页（选项由外层记忆在本地偏好里）
    neteaseTab: Boolean = false,
    onTabChange: (Boolean) -> Unit = {},
    neteaseLoggedIn: Boolean = false,
    // 点开一个网易云歌单：交给外层拉歌曲并展示
    onOpenNeteaseSheet: (NeteaseSheet) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showNewMenu by remember { mutableStateOf(false) }
    var showCreate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    // 长按任意歌单进入编辑状态：右侧换成移除键，并允许拖动排序
    var editMode by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<Playlist?>(null) }
    val listState = rememberLazyListState()
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { PlaylistRowHeight.toPx() }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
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
    // 右侧横三点打开的歌单菜单 / 正在重命名的歌单
    var actionSheetPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var renamingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    val playlists = store.playlists

    // 网易云页的横三点菜单 / 正在改名 / 正在删除 / 正在复制 / 正在新建
    var neteaseMenu by remember { mutableStateOf<NeteaseSheet?>(null) }
    var neteaseRenaming by remember { mutableStateOf<NeteaseSheet?>(null) }
    var neteaseDeleting by remember { mutableStateOf<NeteaseSheet?>(null) }
    var neteaseBusy by remember { mutableStateOf(false) }
    var neteaseCreating by remember { mutableStateOf(false) }

    // 编辑状态下返回键先退出编辑
    BackHandler(enabled = editMode) { editMode = false }

    // 从空媒体库的入口进来：直接打开导入弹窗
    LaunchedEffect(startImport) {
        if (startImport) {
            onImportStarted()
            showImport = true
        }
    }

    // 切到网易云页时先读回上次缓存的封面，再按需拉歌单列表
    LaunchedEffect(neteaseTab, neteaseLoggedIn) {
        if (neteaseTab && neteaseLoggedIn) {
            NeteasePlaylists.loadCachedCovers(context)
            if (!NeteasePlaylists.loaded) {
                NeteasePlaylists.refresh(context)
            }
        }
    }

    /** 把网易云歌单整份复制成本地歌单，并顺手绑定（之后可同步） */
    fun copySheetToLocal(sheet: NeteaseSheet) {
        if (neteaseBusy) return
        neteaseBusy = true
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    OnlineMusic.entireSheet("wy|${sheet.id}", MAX_IMPORT_PAGES)
                }
            }
            neteaseBusy = false
            result.onSuccess { (title, songs) ->
                if (songs.isEmpty()) {
                    Toast.makeText(context, "这个歌单里没有可复制的歌曲", Toast.LENGTH_SHORT).show()
                } else {
                    val now = System.currentTimeMillis()
                    val converted = songs.map { it.toSong().stampAddedAt(now) }
                    onAddOnlineToLibrary(converted)
                    store.createWithSongs(
                        title ?: sheet.name,
                        converted,
                        "wy|${sheet.id}"
                    )
                    Toast.makeText(context, "已复制到本地歌单", Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(
                    context,
                    "复制失败：${it.message ?: "未知错误"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 顶部标签：本地 / 网易云，样式与联网搜索页的平台标签一致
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
                onClick = { if (neteaseTab) onTabChange(false) }
            )
            Spacer(modifier = Modifier.width(8.dp))
            PlatformTab(
                text = "网易云",
                selected = neteaseTab,
                onClick = { if (!neteaseTab) onTabChange(true) }
            )
        }

        if (neteaseTab) {
            val sheets = NeteasePlaylists.items
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${sheets.size} 个歌单",
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub
                )
                Spacer(modifier = Modifier.weight(1f))
                // 与本地页一致的新建键：直接在网易云账号里建歌单
                if (neteaseLoggedIn) {
                    Text(
                        text = "新建",
                        color = SaltTheme.colors.highlight,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { neteaseCreating = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
            when {
                !neteaseLoggedIn -> HintBox("还没登录网易云账号，在设置 → 网易云账号里登录后即可管理网络歌单")
                NeteasePlaylists.loading && sheets.isEmpty() -> HintBox("正在加载歌单…")
                sheets.isEmpty() && NeteasePlaylists.error != null ->
                    HintBox(NeteasePlaylists.error ?: "获取歌单失败")
                sheets.isEmpty() -> HintBox("账号里还没有歌单")
                else -> {
                    val light = SaltTheme.colors.background.luminance() > 0.5f
                    val rippleColor = if (light) RippleColorLight else RippleColorDark
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 12.dp)
                    ) {
                        items(
                            count = sheets.size,
                            key = { index -> sheets[index].id }
                        ) { index ->
                            val sheet = sheets[index]
                            NeteaseSheetRow(
                                sheet = sheet,
                                rippleColor = rippleColor,
                                onClick = { onOpenNeteaseSheet(sheet) },
                                onMore = { neteaseMenu = sheet }
                            )
                        }
                    }
                }
            }
        } else {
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
                // 右上角新建键；编辑状态下换成「完成」
                Text(
                    text = if (editMode) "完成" else "新建",
                    color = SaltTheme.colors.highlight,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { if (editMode) editMode = false else showNewMenu = true }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }

            if (playlists.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "还没有歌单( ′ 3`)",
                        color = SaltTheme.colors.subText
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "在右上角新建或导入吧~",
                        color = SaltTheme.colors.subText,
                        style = SaltTheme.textStyles.sub
                    )
                }
            } else {
                val light = SaltTheme.colors.background.luminance() > 0.5f
                val rippleColor = if (light) RippleColorLight else RippleColorDark
                Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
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
                        contentPadding = PaddingValues(bottom = 12.dp)
                    ) {
                        items(
                            count = playlists.size,
                            key = { index -> playlists[index].id }
                        ) { index ->
                            val playlist = playlists[index]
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
                                label = "playlistShift$index"
                            )
                            PlaylistRow(
                                playlist = playlist,
                                count = store.songsOf(playlist, library).size,
                                // 封面用最后加入的那首歌的专辑封面
                                coverSong = store.songsOf(playlist, library).lastOrNull(),
                                rippleColor = rippleColor,
                                editing = editMode,
                                modifier = Modifier
                                    .zIndex(if (dragIndex == index) 1f else 0f)
                                    .graphicsLayer {
                                        if (dragIndex == index) alpha = 0f else translationY = shift
                                    },
                                onDragStart = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dragIndex = index
                                    dragOffset = 0f
                                },
                                onDrag = { dragOffset += it },
                                onDragEnd = {
                                    if (dragIndex >= 0) {
                                        val target = (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                            .coerceIn(0, playlists.lastIndex)
                                        store.movePlaylist(dragIndex, target)
                                    }
                                    dragIndex = -1
                                    dragOffset = 0f
                                },
                                onClick = { if (!editMode) onOpenPlaylist(playlist) },
                                onLongPress = { editMode = true },
                                onRemove = { pendingRemove = playlist },
                                onMore = { actionSheetPlaylist = playlist }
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
                                count = store.songsOf(dragPlaylist, library).size,
                                coverSong = store.songsOf(dragPlaylist, library).lastOrNull(),
                                rippleColor = rippleColor,
                                editing = editMode,
                                visualOnly = true,
                                onClick = {}
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewMenu) {
        AppOptionDialog(
            title = "新建歌单",
            options = listOf(
                "empty" to "创建空歌单",
                "wy" to "从网易云导入"
            ),
            onPick = { value ->
                showNewMenu = false
                if (value == "empty") showCreate = true else showImport = true
            },
            onDismissRequest = { showNewMenu = false }
        )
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

    if (showImport) {
        NeteaseImportDialog(
            store = store,
            onDismiss = { showImport = false },
            onImported = { playlist ->
                showImport = false
                onNeteaseImported()
                onOpenPlaylist(playlist)
            },
            onSongsImported = onAddOnlineToLibrary
        )
    }

    pendingRemove?.let { playlist ->
        ConfirmDialog(
            title = "移除歌单",
            message = "确认移除「${playlist.name}」吗？该操作不影响本地文件与媒体库。",
            onConfirm = {
                store.remove(playlist.id)
                pendingRemove = null
                if (store.playlists.isEmpty()) editMode = false
            },
            onDismiss = { pendingRemove = null }
        )
    }

    // 歌单右侧横三点菜单：重命名 / 绑定（解绑）/ 复制 / 删除
    actionSheetPlaylist?.let { playlist ->
        val bound = playlist.onlineSheetId != null
        SongActionSheet(
            title = playlist.name,
            actions = listOf(
                SongAction(Glyph.Edit, "重命名") {
                    actionSheetPlaylist = null
                    renamingPlaylist = playlist
                },
                SongAction(
                    Glyph.Link,
                    if (bound) "解绑网络歌单" else "绑定网络歌单"
                ) {
                    actionSheetPlaylist = null
                    if (bound) store.unbindSheet(playlist.id) else onRequestBind(playlist)
                },
                SongAction(Glyph.Copy, "复制") {
                    actionSheetPlaylist = null
                    store.duplicate(playlist.id)
                },
                SongAction(Glyph.Delete, "删除", destructive = true) {
                    actionSheetPlaylist = null
                    pendingRemove = playlist
                }
            ),
            onDismiss = { actionSheetPlaylist = null }
        )
    }

    renamingPlaylist?.let { playlist ->
        TextInputDialog(
            title = "重命名歌单",
            hint = "歌单名称",
            initial = playlist.name,
            onDismiss = { renamingPlaylist = null },
            onConfirm = { name ->
                if (name.isNotBlank()) store.rename(playlist.id, name)
                renamingPlaylist = null
            }
        )
    }

    // 网易云歌单的横三点菜单：重命名 / 复制到本地 / 删除（系统歌单只能复制）
    neteaseMenu?.let { sheet ->
        SongActionSheet(
            title = sheet.name,
            actions = buildList {
                if (!sheet.special) {
                    add(
                        SongAction(Glyph.Edit, "重命名") {
                            neteaseMenu = null
                            neteaseRenaming = sheet
                        }
                    )
                }
                add(
                    SongAction(Glyph.Copy, "复制到本地") {
                        neteaseMenu = null
                        copySheetToLocal(sheet)
                    }
                )
                if (!sheet.special) {
                    add(
                        SongAction(Glyph.Delete, "删除", destructive = true) {
                            neteaseMenu = null
                            neteaseDeleting = sheet
                        }
                    )
                }
            },
            onDismiss = { neteaseMenu = null }
        )
    }

    neteaseRenaming?.let { sheet ->
        TextInputDialog(
            title = "重命名网络歌单",
            hint = "歌单名称",
            initial = sheet.name,
            onDismiss = { neteaseRenaming = null },
            onConfirm = { name ->
                if (name.isNotBlank()) {
                    scope.launch {
                        val result = runCatching {
                            NeteaseApi.renamePlaylist(context, sheet.id, name.trim())
                        }
                        result
                            .onSuccess { NeteasePlaylists.refresh(context) }
                            .onFailure {
                                Toast.makeText(
                                    context,
                                    "改名失败：${it.message ?: "未知错误"}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                    }
                }
                neteaseRenaming = null
            }
        )
    }

    neteaseDeleting?.let { sheet ->
        ConfirmDialog(
            title = "删除网络歌单",
            message = "确认从网易云账号里删除「${sheet.name}」吗？歌单里的歌曲不会被删除。",
            onConfirm = {
                neteaseDeleting = null
                scope.launch {
                    val result = runCatching {
                        NeteaseApi.deletePlaylist(context, sheet.id)
                    }
                    result
                        .onSuccess { NeteasePlaylists.refresh(context) }
                        .onFailure {
                            Toast.makeText(
                                context,
                                "删除失败：${it.message ?: "未知错误"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                }
            },
            onDismiss = { neteaseDeleting = null }
        )
    }

    // 与本地「创建新歌单」同一个弹窗，只是建到网易云账号里
    if (neteaseCreating) {
        CreatePlaylistDialog(
            onDismiss = { neteaseCreating = false },
            onCreate = { name ->
                neteaseCreating = false
                scope.launch {
                    val result = runCatching {
                        NeteaseApi.createPlaylist(context, name.trim())
                    }
                    result
                        .onSuccess {
                            NeteasePlaylists.refresh(context)
                            Toast.makeText(
                                context,
                                "已在网易云创建歌单「$name」",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        .onFailure {
                            Toast.makeText(
                                context,
                                "创建失败：${it.message ?: "未知错误"}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                }
            }
        )
    }
}

/** 居中提示文字：空账号 / 加载中 / 出错 */
@Composable
private fun HintBox(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            style = SaltTheme.textStyles.sub,
            modifier = Modifier.padding(horizontal = 32.dp)
        )
    }
}

/** 网易云歌单行：与本地歌单行同样的高度与右侧横三点，封面取歌单里最新一首歌 */
@Composable
private fun NeteaseSheetRow(
    sheet: NeteaseSheet,
    rippleColor: Color,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    val context = LocalContext.current
    val coverUrl = NeteasePlaylists.cover(sheet.id)
    // 封面缺失（刚刷新清空 / 新歌单）时补拉；已有缓存就不再请求
    LaunchedEffect(sheet.id, coverUrl) {
        if (coverUrl == null) NeteasePlaylists.loadCover(context, sheet)
    }
    // 用封面地址伪造一个 Song 交给统一的封面加载链路（联网封面按 URL 下载）
    val coverSong = remember(coverUrl) {
        coverUrl?.takeIf { it.isNotBlank() }?.let { url ->
            Song(
                id = url.hashCode().toLong(),
                title = "",
                artist = "",
                album = "",
                durationMs = 0L,
                artworkUrl = url
            )
        }
    }
    val art = if (coverSong != null) rememberAlbumArt(coverSong) else null
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(71.dp)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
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
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onMore
                    ),
                contentAlignment = Alignment.Center
            ) {
                GlyphIcon(
                    glyph = Glyph.More,
                    color = SaltTheme.colors.subText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/** 与媒体库歌曲项相同的行样式：标题位置为歌单名，副标题为歌曲数量 */
private val PlaylistRowHeight = 71.dp

@Composable
internal fun PlaylistRow(
    playlist: Playlist,
    count: Int,
    coverSong: Song?,
    rippleColor: androidx.compose.ui.graphics.Color,
    editing: Boolean = false,
    modifier: Modifier = Modifier,
    visualOnly: Boolean = false,
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit = {},
    onDragEnd: () -> Unit = {},
    onClick: () -> Unit,
    onLongPress: () -> Unit = {},
    onRemove: () -> Unit = {},
    onMore: () -> Unit = {}
) {
    val interaction = remember { MutableInteractionSource() }
    val art = coverSong?.let { rememberAlbumArt(it) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(PlaylistRowHeight)
            .then(
                if (editing && !visualOnly) {
                    Modifier
                        .pointerInput(playlist.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { onDragStart() },
                                onDrag = { change, amount ->
                                    change.consume()
                                    onDrag(amount.y)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            )
                        }
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick
                        )
                } else if (visualOnly) {
                    Modifier
                } else {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        onLongClick = onLongPress,
                        onClick = onClick
                    )
                }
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
                .height(PlaylistRowHeight)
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
            if (editing) {
                // 编辑状态的移除键：红底白横杠，尺寸与多选模式的圆形复选框一致
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE5484D))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onRemove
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
                // 与媒体库竖列表一致：28dp 圆形点击区的横三点
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onMore
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        glyph = Glyph.More,
                        color = SaltTheme.colors.subText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CreatePlaylistDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit
) {    var name by remember { mutableStateOf("") }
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
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(4.dp))
                DialogActionButton(
                    text = "创建",
                    color = if (name.isBlank()) {
                        SaltTheme.colors.subText.copy(alpha = 0.4f)
                    } else {
                        SaltTheme.colors.highlight
                    },
                    enabled = name.isNotBlank(),
                    onClick = { onCreate(name.trim()) }
                )
            }
        }
    }
}

/** 一次导入最多翻多少页（每页 100 首） */
private const val MAX_IMPORT_PAGES = 20

/**
 * 从网易云导入歌单：
 * 填用户 ID（个人主页链接里的数字）→ 列出该账号的公开歌单；
 * 粘歌单链接 → 直接导入那个歌单。
 * bindMode 为 true 时不新建歌单，只把选中的网络歌单回调给外层（用于绑定）。
 */
@Composable
internal fun NeteaseImportDialog(
    store: PlaylistStore,
    onDismiss: () -> Unit,
    onImported: (Playlist) -> Unit,
    // 导入成功时把歌单里的歌曲交给外层（用于自动加入媒体库）
    onSongsImported: (List<Song>) -> Unit = {},
    bindMode: Boolean = false,
    onBindSheet: (sheetId: String, title: String?) -> Unit = { _, _ -> }
) {
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf<String?>(null) }
    var sheets by remember { mutableStateOf<List<OnlineSheet>>(emptyList()) }

    fun importSheet(id: String, name: String?) {
        if (busy) return
        busy = true
        tip = if (name.isNullOrBlank()) "正在导入…" else "正在导入《$name》…"
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { OnlineMusic.entireSheet("wy|$id", MAX_IMPORT_PAGES) }
            }
            busy = false
            result.onSuccess { (title, songs) ->
                if (bindMode) {
                    onBindSheet("wy|$id", name ?: title)
                } else if (songs.isEmpty()) {
                    tip = "这个歌单没有可导入的歌曲（私密歌单无法导入）"
                } else {
                    val now = System.currentTimeMillis()
                    val converted = songs.map { it.toSong().stampAddedAt(now) }
                    // 导入的歌单歌曲同时加入媒体库
                    onSongsImported(converted)
                    onImported(
                        store.createWithSongs(
                            name ?: title ?: "网易云歌单",
                            converted,
                            "wy|$id"
                        )
                    )
                }
            }.onFailure { tip = it.message ?: "导入失败" }
        }
    }

    fun load() {
        if (busy) return
        val text = input.trim()
        if (text.isEmpty()) {
            tip = "请输入网易云用户 ID 或歌单链接"
            return
        }
        val playlistId = parseNeteasePlaylistId(text)
        if (playlistId != null) {
            importSheet(playlistId, null)
            return
        }
        if (!text.matches(Regex("\\d+"))) {
            tip = "请输入网易云用户 ID 或歌单链接"
            return
        }
        busy = true
        tip = null
        sheets = emptyList()
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { OnlineMusic.userPlaylists(text) }
            }
            busy = false
            result.onSuccess { list ->
                sheets = list
                if (list.isEmpty()) tip = "这个账号没有公开歌单（私密歌单无法导入）"
            }.onFailure { tip = it.message ?: "获取歌单失败" }
        }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(
                text = if (bindMode) "绑定网络歌单" else "从网易云导入",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "使用网易云用户 ID：「我的」→ 右上角「···」→「编辑资料」→「用户 ID」→ 点击复制\n" +
                    "该方法需要用户的个人隐私设置里把自己的歌单设为“所有人”\n\n" +
                    "使用歌单链接：进入一个歌单页面 →「分享」→「复制链接」\n" +
                    "该方法只需确保歌单不是私密歌单，个人隐私设置无影响\n\n" +
                    "若个人隐私设置中“我喜欢的音乐”不公开且需导入该歌单，上述两种方法都受影响\n\n" +
                    "软件会自动处理前后跟随的广告文案",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.background)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (input.isEmpty()) {
                    Text(
                        text = "用户 ID 或歌单链接",
                        color = SaltTheme.colors.subText,
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = SaltTheme.colors.text,
                        fontSize = 15.sp
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (!tip.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = tip.orEmpty(), color = SaltTheme.colors.subText, fontSize = 13.sp)
            }
            if (sheets.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                    items(count = sheets.size, key = { sheets[it].id }) { index ->
                        val sheet = sheets[index]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    enabled = !busy
                                ) { importSheet(sheet.id, sheet.title) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = sheet.title,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${sheet.count} 首",
                                    color = SaltTheme.colors.subText,
                                    style = SaltTheme.textStyles.sub,
                                    maxLines = 1
                                )
                            }
                            GlyphIcon(
                                glyph = Glyph.Chevron,
                                color = SaltTheme.colors.subText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    enabled = !busy,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(4.dp))
                DialogActionButton(
                    text = if (busy) "处理中…" else "获取歌单",
                    color = if (busy) {
                        SaltTheme.colors.subText.copy(alpha = 0.4f)
                    } else {
                        SaltTheme.colors.highlight
                    },
                    enabled = !busy,
                    onClick = { load() }
                )
            }
        }
    }
}

/** 从分享文案里抠歌单 id：先取出链接本体，忽略「分享歌单: 歌名 歌手」这类前后文字 */
private fun parseNeteasePlaylistId(text: String): String? {
    val url = Regex("(?:https?://)?[\\w.-]*music\\.163\\.com/\\S+", RegexOption.IGNORE_CASE)
        .find(text)?.value
    val source = url ?: text
    if (!source.contains("playlist", ignoreCase = true)) return null
    Regex("[?&#]id=(\\d+)").find(source)?.let { return it.groupValues[1] }
    Regex("/playlist/(\\d+)").find(source)?.let { return it.groupValues[1] }
    return null
}
