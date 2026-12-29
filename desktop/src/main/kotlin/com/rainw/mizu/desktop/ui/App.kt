@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltConfigs
import com.moriafly.salt.ui.SaltDynamicColors
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.darkSaltColors
import com.moriafly.salt.ui.lightSaltColors
import com.rainw.mizu.desktop.data.ArtistSongs
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.HistoryStore
import com.rainw.mizu.desktop.data.InterconnectManager
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.LyricOverlaySettings
import com.rainw.mizu.desktop.data.OnlineMatchStore
import com.rainw.mizu.desktop.data.OnlineMatcher
import com.rainw.mizu.desktop.data.OnlineShareLink
import com.rainw.mizu.desktop.data.Playlist
import com.rainw.mizu.desktop.data.ProgressBarSettings
import com.rainw.mizu.desktop.data.PlaylistStore
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.ThemeMode
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File

/** 桌面版全局状态：设置、曲库、歌单、历史与播放器 */
class DesktopState {
    val settings = SettingsStore()
    val library = LibraryStore(settings)
    val playlists = PlaylistStore()
    val history = HistoryStore()
    val player = DesktopPlayer(settings, history)
    val controller = PlayerController(player)
    val interconnect = InterconnectManager(playlists, library, player)
    val progressBar = ProgressBarSettings()
    val lyricOverlay = LyricOverlaySettings()
}

/** 当前显示的页面 */
sealed interface DesktopPage {
    data object Library : DesktopPage
    data object Search : DesktopPage
    data object Playlists : DesktopPage
    data class PlaylistDetail(val id: String) : DesktopPage
    data object History : DesktopPage
    data object Queue : DesktopPage
    data class Artist(val name: String) : DesktopPage
    data object Interconnect : DesktopPage
    data object Settings : DesktopPage
}

/** 操作菜单里对歌曲所在列表的上下文 */
private sealed interface SongContext {
    data object Library : SongContext
    data class InPlaylist(val playlistId: String) : SongContext
    data object InHistory : SongContext
    data class InQueue(val index: Int) : SongContext
    data object Current : SongContext
}

private data class ActionSheetState(
    val title: String,
    val actions: List<SongAction>
)

private data class InputDialogState(
    val title: String,
    val hint: String,
    val initial: String = "",
    val description: String? = null,
    val confirmText: String = "确定",
    val onConfirm: (String) -> Unit
)

private data class ConfirmDialogState(
    val title: String,
    val message: String,
    val confirmText: String = "确认",
    val destructive: Boolean = false,
    val onConfirm: () -> Unit
)

private data class MessageDialogState(
    val title: String,
    val message: String
)

@Composable
fun DesktopApp(
    state: DesktopState,
    window: ComposeWindow,
    onCloseWindow: () -> Unit
) {
    val settings = state.settings
    val library = state.library
    val playlists = state.playlists
    val history = state.history
    val player = state.player
    val interconnect = state.interconnect
    val controller = state.controller
    val scope = rememberCoroutineScope()

    val systemDark = isSystemInDarkTheme()
    val isDark = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val accentArgb = settings.accentColor
    val lightColors = lightSaltColors()
        .copy(background = Color(0xFFF3F3F3))
        .let { if (accentArgb != 0) it.copy(highlight = Color(accentArgb)) else it }
    val darkColors = darkSaltColors()
        .copy(
            background = Color.Black,
            subBackground = Color(0xFF151515),
            popup = Color(0xFF1E1E1E)
        )
        .let { if (accentArgb != 0) it.copy(highlight = Color(accentArgb)) else it }

    DisposableEffect(player, interconnect) {
        onDispose {
            player.release()
            interconnect.release()
        }
    }

    // 首次打开时若已配置过音乐文件夹则自动扫描
    LaunchedEffect(Unit) {
        if (settings.folders.isNotEmpty() && library.songs.isEmpty() && !library.scanning) {
            library.scan()
        }
    }

    var page by remember { mutableStateOf<DesktopPage>(DesktopPage.Library) }
    // 播放页展开进度与拖拽状态：由底部迷你条和播放页共用，鼠标拖动与触屏展开/收起一致
    val overlayProgress = remember { Animatable(0f) }
    var overlayDragTop by remember { mutableFloatStateOf(-1f) }
    var overlayDragStartTop by remember { mutableFloatStateOf(-1f) }
    var overlayDragStartProgress by remember { mutableFloatStateOf(0f) }
    var overlayDragging by remember { mutableStateOf(false) }
    var miniMetrics by remember { mutableStateOf(MiniMetrics()) }
    val overlayMounted by remember {
        derivedStateOf { overlayDragging || overlayProgress.value > 0.005f }
    }
    var actionSheet by remember { mutableStateOf<ActionSheetState?>(null) }
    var inputDialog by remember { mutableStateOf<InputDialogState?>(null) }
    var confirmDialog by remember { mutableStateOf<ConfirmDialogState?>(null) }
    var messageDialog by remember { mutableStateOf<MessageDialogState?>(null) }
    // 正在选择歌单的歌曲（单曲操作与多选批量添加共用）
    var pickPlaylistFor by remember { mutableStateOf<List<Song>?>(null) }
    // 等新建歌单完成后再加入的歌曲
    var pendingAddSongs by remember { mutableStateOf<List<Song>?>(null) }
    // 匹配网络歌曲：进度、失败数量、选择匹配方式与输入链接的临时状态
    var matchProgress by remember { mutableStateOf<MatchProgress?>(null) }
    var matchResultFailures by remember { mutableStateOf<Int?>(null) }
    var matchMenuSong by remember { mutableStateOf<Song?>(null) }
    var matchLinkSong by remember { mutableStateOf<Song?>(null) }
    var matchFailedSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var neteaseLoginOpen by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    // 多人合作歌曲点歌手时先弹窗选一个；进入歌手页后返回原来的页面
    var artistChoices by remember { mutableStateOf<List<String>?>(null) }
    var artistReturnPage by remember { mutableStateOf<DesktopPage>(DesktopPage.Library) }
    // 请求收起正在播放页（从操作菜单直接进歌手页等场景）
    var overlayCloseRequest by remember { mutableIntStateOf(0) }

    LaunchedEffect(toast) {
        if (toast != null) {
            delay(1800)
            toast = null
        }
    }

    val showToast: (String) -> Unit = { toast = it }

    fun pickFolder(): String? = FolderPicker.chooseFolder(window, "选择音乐文件夹")

    val addFolder: () -> Unit = {
        val path = pickFolder()
        if (path != null) {
            settings.addFolder(path)
            scope.launch { library.scan() }
        }
    }

    val rescan: () -> Unit = {
        scope.launch { library.scan() }
    }

    // 自动匹配选中的本地歌曲；匹配期间弹进度弹窗，结束后有失败再弹结果弹窗
    val startAutoMatch: (List<Song>) -> Unit = { list ->
        val targets = list.filter { it.onlineId == null }
        if (targets.isEmpty()) {
            showToast("选中的歌曲里没有本地歌曲")
        } else {
            matchProgress = MatchProgress(0, targets.size)
            scope.launch {
                val failed = runCatching {
                    OnlineMatcher.matchAll(targets) { done, total ->
                        matchProgress = MatchProgress(done, total)
                    }
                }.getOrElse { targets }
                matchProgress = null
                if (failed.isEmpty()) {
                    showToast("已全部匹配成功")
                } else {
                    matchFailedSongs = failed
                    matchResultFailures = failed.size
                }
            }
        }
    }

    val playNext: (Song) -> Unit = { song ->
        player.playNext(song)
        showToast("已设置为下一首播放")
    }

    val addSongsToPlaylist: (List<Song>, Playlist) -> Unit = { songs, playlist ->
        playlists.addSongs(playlist.id, songs)
        showToast(
            if (songs.size == 1) {
                "已添加到「${playlist.name}」"
            } else {
                "已添加 ${songs.size} 首到「${playlist.name}」"
            }
        )
    }

    // 永久删除选中的歌曲：本地歌曲删除音频文件，联网歌曲只从曲库移除，再清理歌单里失效的本地歌曲
    val requestDeleteSongs: (List<Song>) -> Unit = { targets ->
        if (targets.isNotEmpty()) {
            confirmDialog = ConfirmDialogState(
                title = "永久删除",
                message = "将删除选中的 ${targets.size} 首歌曲，本地音频文件会一并删除，" +
                    "联网歌曲只从媒体库移除。删除后无法恢复。",
                confirmText = "删除",
                destructive = true,
                onConfirm = {
                    scope.launch {
                        val failed = library.deleteSongs(targets)
                        playlists.pruneMissing(library.songs.map { it.key }.toSet())
                        val removed = targets.size - failed
                        if (failed > 0) {
                            showToast("已删除 $removed 首，$failed 首删除失败")
                        } else {
                            showToast("已删除 $removed 首")
                        }
                    }
                }
            )
        }
    }

    val openSongActions: (Song, List<Song>?, SongContext) -> Unit = { song, list, context ->
        val actions = ArrayList<SongAction>()
        if (context !is SongContext.InQueue) {
            actions += SongAction(
                glyph = Glyph.Play,
                label = if (player.current?.key == song.key) "从头播放" else "立即播放",
                onClick = {
                    actionSheet = null
                    player.play(song, list)
                }
            )
        }
        actions += SongAction(
            glyph = Glyph.PlaylistAdd,
            label = "下一首播放",
            onClick = {
                actionSheet = null
                playNext(song)
            }
        )
        actions += SongAction(
            glyph = Glyph.LibraryAdd,
            label = "添加到歌单",
            onClick = {
                actionSheet = null
                pickPlaylistFor = listOf(song)
            }
        )
        val artistNames = ArtistSongs.split(song.artist)
        if (artistNames.isNotEmpty()) {
            actions += SongAction(
                glyph = Glyph.Person,
                label = "查看艺术家",
                onClick = {
                    actionSheet = null
                    if (artistNames.size == 1) {
                        artistReturnPage = page
                        overlayCloseRequest++
                        page = DesktopPage.Artist(artistNames.first())
                    } else {
                        artistChoices = artistNames
                    }
                }
            )
        }
        when (context) {
            is SongContext.InPlaylist -> {
                actions += SongAction(
                    glyph = Glyph.Remove,
                    label = "从歌单移除",
                    destructive = true,
                    onClick = {
                        actionSheet = null
                        playlists.removeSong(context.playlistId, song.key)
                        showToast("已从歌单移除")
                    }
                )
            }
            is SongContext.InHistory -> {
                actions += SongAction(
                    glyph = Glyph.Delete,
                    label = "从播放记录移除",
                    destructive = true,
                    onClick = {
                        actionSheet = null
                        history.remove(song.key)
                    }
                )
            }
            is SongContext.InQueue -> {
                actions += SongAction(
                    glyph = Glyph.Remove,
                    label = "从队列移除",
                    destructive = true,
                    onClick = {
                        actionSheet = null
                        player.removeFromQueue(context.index)
                    }
                )
            }
            else -> Unit
        }
        if (!song.isOnline) {
            actions += SongAction(
                glyph = Glyph.Link,
                label = "匹配网络歌曲",
                onClick = {
                    actionSheet = null
                    matchMenuSong = song
                }
            )
            actions += SongAction(
                glyph = Glyph.Search,
                label = "在资源管理器中显示",
                onClick = {
                    actionSheet = null
                    if (!revealInExplorer(song)) showToast("未找到该歌曲文件")
                }
            )
        }
        actions += SongAction(
            glyph = Glyph.Info,
            label = "歌曲信息",
            onClick = {
                actionSheet = null
                messageDialog = MessageDialogState("歌曲信息", songInfoText(song))
            }
        )
        actionSheet = ActionSheetState(title = "${song.title} · ${song.artist}", actions = actions)
    }

    val openCurrentActions: () -> Unit = {
        val current = player.current
        if (current != null) {
            openSongActions(current, null, SongContext.Current)
        }
    }

    SaltTheme(
        configs = SaltConfigs.default(isDarkTheme = isDark),
        dynamicColors = SaltDynamicColors(light = lightColors, dark = darkColors)
    ) {
        val density = LocalDensity.current
        val titleBarHeightPx = with(density) { TitleBarTotalHeight.toPx() }
        val maximized = rememberWindowMaximized(window)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SaltTheme.colors.background)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                DesktopTitleBar(
                    window = window,
                    maximized = maximized,
                    onMinimize = { minimizeWindow(window) },
                    onToggleMaximize = { toggleMaximizeWindow(window) },
                    onClose = onCloseWindow
                )
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
            val screenHeightPx = constraints.maxHeight.toFloat()
            val openSpec = tween<Float>(
                durationMillis = 1050,
                easing = CubicBezierEasing(0.08f, 0.72f, 0.22f, 1f)
            )
            val closeSpec = tween<Float>(
                durationMillis = 850,
                easing = CubicBezierEasing(0.15f, 0.55f, 0.25f, 1f)
            )
            val animateOverlay: (Float) -> Unit = { target ->
                scope.launch {
                    overlayProgress.animateTo(target, if (target > 0f) openSpec else closeSpec)
                }
            }
            val openOverlay: () -> Unit = {
                overlayDragTop = -1f
                overlayDragStartTop = -1f
                overlayDragging = false
                animateOverlay(1f)
            }
            val closeOverlay: () -> Unit = {
                overlayDragTop = -1f
                overlayDragStartTop = -1f
                overlayDragging = false
                animateOverlay(0f)
            }
            val closeOverlayImmediately: () -> Unit = {
                overlayDragTop = -1f
                overlayDragStartTop = -1f
                overlayDragging = false
                scope.launch { overlayProgress.snapTo(0f) }
            }
            LaunchedEffect(overlayCloseRequest) {
                if (overlayCloseRequest > 0) closeOverlayImmediately()
            }
            val startOverlayDrag: () -> Unit = {
                overlayDragging = true
                overlayDragStartProgress = overlayProgress.value
                val top = overlayPanelTop(miniMetrics.barTop, overlayProgress.value)
                overlayDragTop = top
                overlayDragStartTop = top
            }
            val dragOverlay: (Float) -> Unit = { delta ->
                val bar = miniMetrics.barTop
                if (bar > 0f) {
                    if (overlayDragTop < 0f) {
                        overlayDragTop = overlayPanelTop(bar, overlayProgress.value)
                    }
                    overlayDragTop = (overlayDragTop + delta).coerceIn(0f, bar)
                    val grow = ((bar - overlayDragTop) / bar).coerceIn(0f, 1f)
                    val next = (inverseSmoothstep(grow) * 0.9f).coerceIn(0f, 1f)
                    scope.launch { overlayProgress.snapTo(next) }
                }
            }
            val settleFromBar: (Float) -> Unit = { velocity ->
                val start = overlayDragStartTop
                val current = overlayDragTop
                val draggedUp = if (start >= 0f && current >= 0f) start - current else 0f
                val target = when {
                    velocity < -600f -> 1f
                    velocity > 600f -> 0f
                    draggedUp > screenHeightPx * 0.10f -> 1f
                    overlayDragStartProgress >= 0.5f -> 1f
                    else -> 0f
                }
                overlayDragging = false
                overlayDragTop = -1f
                overlayDragStartTop = -1f
                animateOverlay(target)
            }
            val settleFromPanel: (Float) -> Unit = { velocity ->
                val start = overlayDragStartTop
                val current = overlayDragTop
                val draggedDown = if (start >= 0f && current >= 0f) current - start else 0f
                val target = when {
                    velocity > 600f -> 0f
                    velocity < -600f -> 1f
                    draggedDown > screenHeightPx * 0.16f -> 0f
                    draggedDown < -screenHeightPx * 0.10f -> 1f
                    overlayDragStartProgress >= 0.5f -> 1f
                    else -> 0f
                }
                overlayDragging = false
                overlayDragTop = -1f
                overlayDragStartTop = -1f
                animateOverlay(target)
            }
            Row(modifier = Modifier.fillMaxSize()) {
                Sidebar(
                    page = page,
                    signature = settings.signature,
                    onSelect = { target ->
                        page = target
                        closeOverlayImmediately()
                    }
                )
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (val current = page) {
                            DesktopPage.Library -> LibraryPage(
                                library = library,
                                currentKey = player.current?.key,
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.Library)
                                },
                                onAddToPlaylist = { songs -> pickPlaylistFor = songs },
                                onDeleteSongs = requestDeleteSongs,
                                onMatchOnline = startAutoMatch,
                                onAddFolder = addFolder,
                                onRescan = rescan
                            )

                            DesktopPage.Search -> SearchPage(
                                library = library,
                                currentKey = player.current?.key,
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.Library)
                                }
                            )

                            DesktopPage.Playlists -> PlaylistsPage(
                                playlists = playlists.playlists,
                                onOpen = { playlist ->
                                    page = DesktopPage.PlaylistDetail(playlist.id)
                                },
                                onCreate = {
                                    inputDialog = InputDialogState(
                                        title = "新建歌单",
                                        hint = "请输入歌单名称",
                                        confirmText = "创建",
                                        onConfirm = { name ->
                                            val created = playlists.create(name)
                                            val pending = pendingAddSongs
                                            pendingAddSongs = null
                                            if (pending != null) {
                                                addSongsToPlaylist(pending, created)
                                            }
                                        }
                                    )
                                },
                                onRename = { playlist ->
                                    inputDialog = InputDialogState(
                                        title = "重命名歌单",
                                        hint = "请输入歌单名称",
                                        initial = playlist.name,
                                        confirmText = "保存",
                                        onConfirm = { name -> playlists.rename(playlist.id, name) }
                                    )
                                },
                                onDelete = { playlist ->
                                    confirmDialog = ConfirmDialogState(
                                        title = "删除歌单",
                                        message = "确定要删除歌单「${playlist.name}」吗？歌单里的歌曲文件不会被删除。",
                                        confirmText = "删除",
                                        destructive = true,
                                        onConfirm = {
                                            playlists.delete(playlist.id)
                                            showToast("已删除歌单")
                                        }
                                    )
                                }
                            )

                            is DesktopPage.PlaylistDetail -> {
                                val playlist = playlists.find(current.id)
                                if (playlist == null) {
                                    LaunchedEffect(current.id) { page = DesktopPage.Playlists }
                                } else {
                                    PlaylistDetailPage(
                                        playlist = playlist,
                                        currentKey = player.current?.key,
                                        onBack = { page = DesktopPage.Playlists },
                                        onPlayAll = {
                                            if (playlist.songs.isNotEmpty()) {
                                                player.playAll(playlist.songs, 0)
                                            }
                                        },
                                        onPlayShuffle = {
                                            if (playlist.songs.isNotEmpty()) {
                                                player.playAll(playlist.songs.shuffled(), 0)
                                            }
                                        },
                                        onPlay = { song, songs -> player.play(song, songs) },
                                        onPlayNext = playNext,
                                        onShowActions = { song, songs ->
                                            openSongActions(
                                                song,
                                                songs,
                                                SongContext.InPlaylist(playlist.id)
                                            )
                                        },
                                        onAddToPlaylist = { songs -> pickPlaylistFor = songs },
                                        onRemoveSongs = { keys ->
                                            playlists.removeSongs(playlist.id, keys)
                                            showToast("已移出 ${keys.size} 首")
                                        },
                                        onMatchOnline = startAutoMatch,
                                        onRename = {
                                            inputDialog = InputDialogState(
                                                title = "重命名歌单",
                                                hint = "请输入歌单名称",
                                                initial = playlist.name,
                                                confirmText = "保存",
                                                onConfirm = { name -> playlists.rename(playlist.id, name) }
                                            )
                                        },
                                        onDelete = {
                                            confirmDialog = ConfirmDialogState(
                                                title = "删除歌单",
                                                message = "确定要删除歌单「${playlist.name}」吗？歌单里的歌曲文件不会被删除。",
                                                confirmText = "删除",
                                                destructive = true,
                                                onConfirm = {
                                                    playlists.delete(playlist.id)
                                                    page = DesktopPage.Playlists
                                                    showToast("已删除歌单")
                                                }
                                            )
                                        }
                                    )
                                }
                            }

                            DesktopPage.History -> HistoryPage(
                                songs = history.entries,
                                currentKey = player.current?.key,
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.InHistory)
                                },
                                onRemoveSongs = { keys ->
                                    history.removeAll(keys)
                                    showToast("已移除 ${keys.size} 条播放记录")
                                },
                                onMatchOnline = startAutoMatch,
                                onClear = {
                                    confirmDialog = ConfirmDialogState(
                                        title = "清空播放记录",
                                        message = "确定要清空全部播放记录吗？",
                                        confirmText = "清空",
                                        destructive = true,
                                        onConfirm = {
                                            history.clear()
                                            showToast("已清空播放记录")
                                        }
                                    )
                                }
                            )

                            DesktopPage.Queue -> QueuePage(
                                player = player,
                                onShowActions = { song, index ->
                                    openSongActions(song, null, SongContext.InQueue(index))
                                },
                                onClear = {
                                    confirmDialog = ConfirmDialogState(
                                        title = "清空播放队列",
                                        message = "确定要清空播放队列吗？当前播放会停止。",
                                        confirmText = "清空",
                                        destructive = true,
                                        onConfirm = {
                                            player.clearQueue()
                                            showToast("已清空播放队列")
                                        }
                                    )
                                }
                            )

                            is DesktopPage.Artist -> ArtistPage(
                                artist = current.name,
                                library = library,
                                currentKey = player.current?.key,
                                onBack = { page = artistReturnPage },
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.Library)
                                }
                            )

                            DesktopPage.Interconnect -> InterconnectPage(
                                interconnect = interconnect,
                                onMessage = showToast
                            )

                            DesktopPage.Settings -> SettingsPage(
                                settings = settings,
                                library = library,
                                player = player,
                                onAddFolder = addFolder,
                                onRemoveFolder = { folder ->
                                    settings.removeFolder(folder)
                                    scope.launch { library.scan() }
                                },
                                onRescan = rescan,
                                onEditSignature = {
                                    inputDialog = InputDialogState(
                                        title = "签名",
                                        hint = "请输入签名",
                                        description = "在侧栏下方显示自定义文本",
                                        initial = settings.signature,
                                        onConfirm = { settings.updateSignature(it) }
                                    )
                                },
                                onOpenNeteaseAccount = { neteaseLoginOpen = true }
                            )
                        }
                    }
                    MiniPlayerBar(
                        controller = controller,
                        onOpen = openOverlay,
                        onMore = openCurrentActions,
                        onDragStart = startOverlayDrag,
                        onDragUp = dragOverlay,
                        onDragEnd = settleFromBar,
                        onMetrics = { metrics ->
                            val barTop = (metrics.barTop - titleBarHeightPx).coerceAtLeast(0f)
                            if (barTop != miniMetrics.barTop || metrics.barLeft != miniMetrics.barLeft) {
                                miniMetrics = metrics.copy(barTop = barTop)
                            }
                        },
                        alpha = if (overlayMounted) 0f else 1f
                    )
                }
            }

            // 正在播放页：铺满整个窗口，支持从底栏上拖展开、在面板上拖拽收起
            if (overlayMounted && player.current != null) {
                PlayerOverlay(
                    progress = overlayProgress,
                    controller = controller,
                    barTop = miniMetrics.barTop,
                    barLeft = miniMetrics.barLeft,
                    dragging = overlayDragging,
                    background = settings.playerBackground,
                    showLyricTranslation = settings.lyricTranslation,
                    onToggleLyricTranslation = { settings.updateLyricTranslation(it) },
                    onClose = closeOverlay,
                    onOpen = openOverlay,
                    onQueue = {
                        closeOverlayImmediately()
                        page = DesktopPage.Queue
                    },
                    onMore = openCurrentActions,
                    onArtistClick = {
                        val names = ArtistSongs.split(player.current?.artist.orEmpty())
                        when {
                            names.size == 1 -> {
                                artistReturnPage = page
                                closeOverlayImmediately()
                                page = DesktopPage.Artist(names.first())
                            }
                            names.size > 1 -> artistChoices = names
                        }
                    },
                    onDragStart = startOverlayDrag,
                    onDrag = dragOverlay,
                    onDragEnd = settleFromPanel
                )
            }

            // 底部操作菜单
            actionSheet?.let { sheet ->
                SongActionSheet(
                    title = sheet.title,
                    actions = sheet.actions,
                    onDismiss = { actionSheet = null }
                )
            }

            // 匹配网络歌曲：选择匹配方式（查看匹配结果 / 自动匹配 / 输入分享链接）
            matchMenuSong?.let { song ->
                val matchedOnline = OnlineMatchStore.get(song.key)
                AppBottomSheetList(
                    title = "选择匹配方式",
                    onDismiss = { matchMenuSong = null },
                    wrapContent = true
                ) {
                    if (matchedOnline != null) {
                        AppBottomSheetItem(
                            onClick = {
                                matchMenuSong = null
                                val matched = matchedOnline.toSong()
                                player.play(matched, listOf(matched))
                            }
                        ) {
                            GlyphIcon(
                                glyph = Glyph.Play,
                                color = SaltTheme.colors.subText,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = "查看匹配结果",
                                fontSize = 15.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    AppBottomSheetItem(
                        onClick = {
                            matchMenuSong = null
                            startAutoMatch(listOf(song))
                        }
                    ) {
                        GlyphIcon(
                            glyph = Glyph.Refresh,
                            color = SaltTheme.colors.subText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(text = "自动匹配", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                    AppBottomSheetItem(
                        onClick = {
                            matchMenuSong = null
                            matchLinkSong = song
                        }
                    ) {
                        GlyphIcon(
                            glyph = Glyph.Link,
                            color = SaltTheme.colors.subText,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(text = "输入分享链接", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                }
            }

            // 输入分享链接：解析各平台链接后手动绑定
            matchLinkSong?.let { song ->
                TextInputDialog(
                    title = "输入分享链接",
                    hint = "粘贴网易云 / QQ 音乐 / 酷我 / 酷狗歌曲链接",
                    onDismiss = { matchLinkSong = null },
                    onConfirm = { text ->
                        matchLinkSong = null
                        if (text.isBlank()) {
                            showToast("链接不能为空")
                        } else {
                            scope.launch {
                                val parsed = withContext(Dispatchers.IO) {
                                    runCatching { OnlineShareLink.parse(text) }.getOrNull()
                                }
                                if (parsed == null) {
                                    showToast("无法识别该链接")
                                } else {
                                    OnlineMatchStore.put(
                                        song.key,
                                        OnlineShareLink.manualOnlineSong(song, parsed)
                                    )
                                    showToast("已绑定网络歌曲")
                                }
                            }
                        }
                    }
                )
            }

            // 自动匹配进度弹窗
            matchProgress?.let { progress ->
                MatchProgressDialog(done = progress.done, total = progress.total)
            }

            // 匹配结果弹窗：有失败歌曲时提示，可点「查看」查看失败列表
            matchResultFailures?.let { failedCount ->
                MatchResultDialog(
                    failedCount = failedCount,
                    onDismiss = { matchResultFailures = null },
                    onView = {
                        matchResultFailures = null
                        val detail = matchFailedSongs.joinToString("\n") { song ->
                            "${song.title} - ${song.artist}"
                        }.ifBlank { "无" }
                        messageDialog = MessageDialogState("匹配失败歌曲", detail)
                    }
                )
            }

            // 选择歌单
            pickPlaylistFor?.let { pickingSongs ->
                PlaylistPickerDialog(
                    songs = pickingSongs,
                    playlists = playlists.playlists,
                    onPick = { playlist ->
                        addSongsToPlaylist(pickingSongs, playlist)
                        pickPlaylistFor = null
                    },
                    onCreateNew = {
                        pendingAddSongs = pickingSongs
                        pickPlaylistFor = null
                        inputDialog = InputDialogState(
                            title = "新建歌单",
                            hint = "请输入歌单名称",
                            confirmText = "创建",
                            onConfirm = { name ->
                                val created = playlists.create(name)
                                val pending = pendingAddSongs
                                pendingAddSongs = null
                                if (pending != null) {
                                    addSongsToPlaylist(pending, created)
                                }
                            }
                        )
                    },
                    onDismiss = { pickPlaylistFor = null }
                )
            }

            // 输入弹窗
            inputDialog?.let { dialog ->
                TextInputDialog(
                    title = dialog.title,
                    hint = dialog.hint,
                    initial = dialog.initial,
                    description = dialog.description,
                    confirmText = dialog.confirmText,
                    onDismiss = {
                        inputDialog = null
                        pendingAddSongs = null
                    },
                    onConfirm = { value ->
                        inputDialog = null
                        dialog.onConfirm(value)
                    }
                )
            }

            // 确认弹窗
            confirmDialog?.let { dialog ->
                ConfirmDialog(
                    title = dialog.title,
                    message = dialog.message,
                    confirmText = dialog.confirmText,
                    destructive = dialog.destructive,
                    onConfirm = {
                        confirmDialog = null
                        dialog.onConfirm()
                    },
                    onDismiss = { confirmDialog = null }
                )
            }

            // 提示弹窗
            messageDialog?.let { dialog ->
                MessageDialog(
                    title = dialog.title,
                    message = dialog.message,
                    onDismiss = { messageDialog = null }
                )
            }

            // 一起听模式下有一方未加载完成时点击播放的提示
            state.interconnect.syncBlockedDialog?.let { message ->
                MessageDialog(
                    title = "无法开始播放",
                    message = message,
                    onDismiss = { state.interconnect.dismissSyncBlockedDialog() }
                )
            }

            // 多人合作歌曲：选择要查看的艺术家
            artistChoices?.let { names ->
                ArtistChoiceDialog(
                    names = names,
                    onSelect = { name ->
                        artistChoices = null
                        artistReturnPage = page
                        overlayCloseRequest++
                        page = DesktopPage.Artist(name)
                    },
                    onDismiss = { artistChoices = null }
                )
            }

            // 网易云扫码登录
            if (neteaseLoginOpen) {
                NeteaseLoginDialog(
                    onDismiss = { neteaseLoginOpen = false },
                    onMessage = showToast
                )
            }

            // 轻提示
            toast?.let { message ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = 92.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(SaltTheme.colors.popup)
                            .padding(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Text(text = message, fontSize = 13.sp)
                    }
                }
                }
            }
        }
    }
}
}

/** 左侧导航栏：与手机端侧栏同一套风格 */
@Composable
private fun Sidebar(
    page: DesktopPage,
    signature: String,
    onSelect: (DesktopPage) -> Unit
) {
    // 图标与默认顺序和安卓端侧栏保持一致；搜索页为桌面端特有，放在歌单下方
    val entries = listOf(
        Triple(DesktopPage.Library, "媒体库", Glyph.Note),
        Triple(DesktopPage.Playlists, "歌单", Glyph.LibraryMusic),
        Triple(DesktopPage.Search, "搜索", Glyph.Search),
        Triple(DesktopPage.Queue, "播放队列", Glyph.ListBullet),
        Triple(DesktopPage.History, "播放记录", Glyph.History),
        Triple(DesktopPage.Interconnect, "设备互联", Glyph.Wifi)
    )
    Column(
        modifier = Modifier
            .width(210.dp)
            .fillMaxHeight()
            .background(SaltTheme.colors.subBackground)
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, top = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            entries.forEach { (target, label, glyph) ->
                SidebarRow(
                    label = label,
                    glyph = glyph,
                    selected = when (target) {
                        DesktopPage.Playlists -> page is DesktopPage.Playlists ||
                            page is DesktopPage.PlaylistDetail
                        else -> page == target
                    },
                    onClick = { onSelect(target) }
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SidebarRow(
                label = "设置",
                glyph = Glyph.Settings,
                selected = page == DesktopPage.Settings,
                onClick = { onSelect(DesktopPage.Settings) }
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 18.dp)
        ) {
            if (signature.isNotBlank()) {
                Text(
                    text = signature,
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Text(
                text = "phase 2 · build 0.4",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Windows 预览版 0.4.5",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
        }
    }
}

@Composable
private fun SidebarRow(
    label: String,
    glyph: Glyph,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = SaltTheme.colors.highlight
    val contentColor = if (selected) accent else SaltTheme.colors.text
    // 复用统一的 HoverRow：选中底色、悬停 / 按下动画与设置项、弹窗列表保持一致
    HoverRow(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        selected = selected,
        corner = 12.dp,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
    ) {
        GlyphIcon(glyph = glyph, color = contentColor)
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 添加到歌单时弹出的歌单选择弹窗 */
@Composable
private fun PlaylistPickerDialog(
    songs: List<Song>,
    playlists: List<Playlist>,
    onPick: (Playlist) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(380.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(vertical = 18.dp)
        ) {
            Text(
                text = "添加到歌单",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (songs.size == 1) {
                    "${songs.first().title} · ${songs.first().artist}"
                } else {
                    "已选 ${songs.size} 首歌曲"
                },
                color = SaltTheme.colors.subText,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                if (playlists.isEmpty()) {
                    Text(
                        text = "还没有歌单，先新建一个吧",
                        color = SaltTheme.colors.subText,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                    )
                }
                playlists.forEach { playlist ->
                    HoverRow(
                        onClick = { onPick(playlist) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 1.dp)
                    ) {
                        Spacer(modifier = Modifier.width(12.dp))
                        GlyphIcon(
                            glyph = Glyph.ListBullet,
                            color = SaltTheme.colors.subText,
                            modifier = Modifier.size(19.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f).padding(vertical = 10.dp)) {
                            Text(
                                text = playlist.name,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${playlist.songs.size} 首",
                                color = SaltTheme.colors.subText,
                                fontSize = 12.sp
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                }
                HoverRow(
                    onClick = onCreateNew,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 1.dp)
                ) {
                    Spacer(modifier = Modifier.width(12.dp))
                    GlyphIcon(
                        glyph = Glyph.Plus,
                        color = SaltTheme.colors.highlight,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "新建歌单并添加",
                        color = SaltTheme.colors.highlight,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    onClick = onDismiss
                )
            }
        }
    }
}

/** Windows ShellExecuteW：用于把带空格的路径原样传给资源管理器定位文件 */
private interface ShellApi : Library {
    fun ShellExecuteW(
        hwnd: Pointer?,
        lpOperation: Pointer?,
        lpFile: Pointer?,
        lpParameters: Pointer?,
        lpDirectory: Pointer?,
        nShowCmd: Int
    ): Pointer?
}

private val shellApi: ShellApi? by lazy {
    runCatching { Native.load("shell32", ShellApi::class.java) }.getOrNull()
}

private fun wideString(value: String): Memory {
    val memory = Memory((value.length + 1) * 2L)
    memory.setWideString(0, value)
    return memory
}

/** 在资源管理器里定位歌曲文件，失败时返回 false 由调用方提示 */
private fun revealInExplorer(song: Song): Boolean {
    val file = File(song.filePath)
    if (!file.isFile) return false
    return runCatching {
        if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) {
            val api = shellApi ?: return@runCatching false
            val op = wideString("open")
            val target = wideString("explorer.exe")
            val params = wideString("/select,\"${file.absolutePath}\"")
            try {
                val result = api.ShellExecuteW(null, op, target, params, null, 1)
                result != null && Pointer.nativeValue(result) > 32L
            } finally {
                op.close()
                target.close()
                params.close()
            }
        } else if (Desktop.isDesktopSupported()) {
            Desktop.getDesktop().open(file.parentFile)
            true
        } else {
            false
        }
    }.getOrDefault(false)
}

/** 歌曲信息的展示文本 */
private fun songInfoText(song: Song): String {
    if (song.isOnline) {
        return buildString {
            appendLine("标题：${song.title}")
            appendLine("艺术家：${song.artist}")
            if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
            appendLine("时长：${com.rainw.mizu.desktop.data.formatDuration(song.durationMs)}")
            append("来源：网易云音乐（${song.onlineId}）")
        }
    }
    val sizeText = runCatching {
        val length = File(song.filePath).length()
        when {
            length >= 1024 * 1024 -> String.format("%.2f MB", length / 1024.0 / 1024.0)
            length >= 1024 -> String.format("%.1f KB", length / 1024.0)
            else -> "$length B"
        }
    }.getOrDefault("-")
    return buildString {
        appendLine("标题：${song.title}")
        appendLine("艺术家：${song.artist}")
        if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
        appendLine("时长：${com.rainw.mizu.desktop.data.formatDuration(song.durationMs)}")
        if (song.formatInfo.isNotBlank()) appendLine("格式：${song.formatInfo}")
        appendLine("大小：$sizeText")
        append("路径：${song.filePath}")
    }
}
