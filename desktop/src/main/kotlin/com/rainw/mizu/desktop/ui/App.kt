@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import com.moriafly.salt.ui.SaltConfigs
import com.moriafly.salt.ui.SaltDynamicColors
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.darkSaltColors
import com.moriafly.salt.ui.lightSaltColors
import com.rainw.mizu.desktop.data.AlbumArt
import com.rainw.mizu.desktop.data.ArtistSongs
import com.rainw.mizu.desktop.data.DedupeReport
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.FuriganaEngine
import com.rainw.mizu.desktop.data.FuriganaOverrides
import com.rainw.mizu.desktop.data.HistoryStore
import com.rainw.mizu.desktop.data.Lyrics
import com.rainw.mizu.desktop.data.LyricsEditor
import com.rainw.mizu.desktop.data.InterconnectManager
import com.rainw.mizu.desktop.data.InterconnectMode
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.LocalBindings
import com.rainw.mizu.desktop.data.LyricOverlaySettings
import com.rainw.mizu.desktop.data.NeteaseHeartbeat
import com.rainw.mizu.desktop.data.OnlineAudio
import com.rainw.mizu.desktop.data.OnlineMatchStore
import com.rainw.mizu.desktop.data.OnlineMatcher
import com.rainw.mizu.desktop.data.OnlineShareLink
import com.rainw.mizu.desktop.data.Playlist
import com.rainw.mizu.desktop.data.ProgressBarSettings
import com.rainw.mizu.desktop.data.PlaylistStore
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.ListenStatsStore
import com.rainw.mizu.desktop.data.SidebarKeyStore
import com.rainw.mizu.desktop.data.TagReader
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.ThemeMode
import com.rainw.mizu.desktop.data.UpdateManager
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.Native
import com.sun.jna.Pointer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.MouseInfo
import java.awt.Toolkit
import kotlin.math.roundToInt
import java.io.File
import javax.swing.SwingUtilities

/** 桌面版全局状态：设置、曲库、歌单、历史与播放器 */
class DesktopState {
    val settings = SettingsStore()
    val library = LibraryStore(settings)
    val playlists = PlaylistStore()
    val history = HistoryStore()
    val player = DesktopPlayer(settings, history)
    val controller = PlayerController(player)
    val interconnect = InterconnectManager(playlists, library, player)
    val stats: ListenStatsStore = interconnect.stats
    val progressBar = ProgressBarSettings()
    val lyricOverlay = LyricOverlaySettings()

    init {
        library.stats = interconnect.stats
        // 心动模式续拉：桌面端通过回调注入，复用网易云推荐接口
        player.heartbeatRefill = {
            NeteaseHeartbeat.fetch(
                seed = player.current,
                excludeKeys = player.queue.map { it.key }.toSet(),
                dedupe = settings.heartbeatDedupe
            )
        }
    }

    /** 窗口级 Esc 处理：播放页展开时收起，返回 true 表示已消费 */
    var escapeHandler: (() -> Boolean)? = null
}

/** 当前显示的页面 */
sealed interface DesktopPage {
    data object Library : DesktopPage
    data object Search : DesktopPage
    data object Playlists : DesktopPage
    data class PlaylistDetail(val id: String) : DesktopPage
    data object Ranking : DesktopPage
    data object History : DesktopPage
    data object Queue : DesktopPage
    data class Artist(val name: String) : DesktopPage
    data object Interconnect : DesktopPage
    data object Settings : DesktopPage
    data object About : DesktopPage
}

/**
 * 跟随 Windows 系统深浅色：Compose 桌面端的 isSystemInDarkTheme 只在启动时取一次值，
 * 系统切换深浅色后不会重组，这里每秒读取注册表 AppsUseLightTheme 并驱动重组。
 */
@Composable
fun rememberSystemDarkTheme(): Boolean {
    val fallback = isSystemInDarkTheme()
    var dark by remember { mutableStateOf(readWindowsDarkTheme() ?: fallback) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            val next = readWindowsDarkTheme() ?: continue
            if (next != dark) dark = next
        }
    }
    return dark
}

private fun readWindowsDarkTheme(): Boolean? {
    if (!System.getProperty("os.name", "").startsWith("Windows", ignoreCase = true)) return null
    return runCatching {
        val light = Advapi32Util.registryGetIntValue(
            WinReg.HKEY_CURRENT_USER,
            "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize",
            "AppsUseLightTheme"
        )
        light == 0
    }.getOrNull()
}

/** 页面切换动画类型：子页面用安卓同款左右滑入，侧栏切换用短距离上下位移 */
private sealed interface PageAnim {
    data object None : PageAnim
    data object QuickFade : PageAnim
    data class SubPage(val forward: Boolean) : PageAnim
    data class Sidebar(val down: Boolean) : PageAnim
}

private data class PageNav(
    val page: DesktopPage,
    val anim: PageAnim,
    val id: Int,
    // 非空时当前显示的是评论区临时页，返回时按子页反向动画滑回原页面
    val commentSong: Song? = null
)

/** 侧栏页面顺序：用来判断上下切换的方向；不在侧栏中的页面返回 null */
private fun sidebarPageIndex(page: DesktopPage): Int? = when (page) {
    DesktopPage.Library -> 0
    DesktopPage.Playlists -> 1
    DesktopPage.Ranking -> 2
    DesktopPage.Search -> 3
    DesktopPage.Queue -> 4
    DesktopPage.History -> 5
    DesktopPage.Interconnect -> 6
    DesktopPage.Settings -> 7
    DesktopPage.About -> 8
    else -> null
}

/** 操作菜单里对歌曲所在列表的上下文 */
private sealed interface SongContext {
    data object Library : SongContext
    data object OnlineSearch : SongContext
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
    val allowBlank: Boolean = false,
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

/** 侧栏设备行临时动画状态：手动切歌时按互联模式显示，5 秒后恢复 */
private enum class SidebarDeviceFx { None, FlowToPeer, FlowLocal, Together }

@Composable
fun DesktopApp(
    state: DesktopState,
    window: ComposeWindow,
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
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
    // 自定义歌词版本变化（本机保存 / 互联同步收到）时刷新当前歌曲歌词；
    // 只响应内容版本变化，首次进入不做无谓刷新
    var lastLyricsVersion by remember { mutableStateOf(FuriganaOverrides.version) }
    LaunchedEffect(FuriganaOverrides.version) {
        val v = FuriganaOverrides.version
        if (v == lastLyricsVersion) return@LaunchedEffect
        lastLyricsVersion = v
        val cur = player.current ?: return@LaunchedEffect
        controller.refreshLyrics(cur)
    }

    // 侧栏设备行动画：仅用户主动切歌时触发；自动播完、远端同步不触发
    var deviceFx by remember { mutableStateOf(SidebarDeviceFx.None) }
    var lastManualTick by remember { mutableStateOf(player.manualTrackChangeTick) }
    LaunchedEffect(player.manualTrackChangeTick) {
        val tick = player.manualTrackChangeTick
        if (tick == lastManualTick) return@LaunchedEffect
        lastManualTick = tick
        if (interconnect.connectedPeer == null) return@LaunchedEffect
        val fx = when (interconnect.mode) {
            InterconnectMode.Together -> SidebarDeviceFx.Together
            InterconnectMode.Flow -> if (interconnect.outputDeviceId == interconnect.deviceId) {
                SidebarDeviceFx.FlowLocal
            } else {
                SidebarDeviceFx.FlowToPeer
            }
            InterconnectMode.Independent -> SidebarDeviceFx.None
        }
        if (fx != SidebarDeviceFx.None) {
            deviceFx = fx
            delay(5000)
            if (deviceFx == fx) deviceFx = SidebarDeviceFx.None
        }
    }
    LaunchedEffect(interconnect.connectedPeer?.deviceId, interconnect.mode) {
        if (interconnect.connectedPeer == null || interconnect.mode == InterconnectMode.Independent) {
            deviceFx = SidebarDeviceFx.None
        }
    }
    val sidebarDeviceName = interconnect.connectedPeerDisplayName ?: interconnect.myDevice?.name
    val sidebarDeviceConnected = interconnect.connectedPeer != null
    val sidebarDeviceConnecting = !sidebarDeviceConnected && interconnect.myDeviceConnecting

    val systemDark = rememberSystemDarkTheme()
    val isDark = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val accentArgb = settings.accentColor
    val lightColors = lightSaltColors()
        .copy(
            // 内容页使用纯白；侧栏、标题栏等用调浅后的灰底，接近 Windows 桌面应用配色
            background = Color.White,
            subBackground = Color(0xFFF8F8F8)
        )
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
    // “我的设备”智能触发：应用启动和窗口重新激活时尝试连接，不做后台常扫
    LaunchedEffect(interconnect) { interconnect.onAppForeground() }
    DisposableEffect(window, interconnect) {
        val listener = object : java.awt.event.WindowAdapter() {
            override fun windowGainedFocus(e: java.awt.event.WindowEvent?) {
                interconnect.onAppForeground()
            }
        }
        window.addWindowFocusListener(listener)
        onDispose { window.removeWindowFocusListener(listener) }
    }

    // Windows 系统媒体控制（SMTC）：同步歌曲信息、播放状态与进度，并响应系统媒体键
    val smtcHolder = remember { arrayOfNulls<SystemMediaControls>(1) }
    DisposableEffect(window) {
        onDispose {
            smtcHolder[0]?.release()
            smtcHolder[0] = null
        }
    }
    LaunchedEffect(window) {
        // 首次组合时窗口 peer 可能还没创建，windowHandle 为 0；等窗口真正显示后再初始化 SMTC，
        // 否则系统媒体控制里既没有歌曲信息也无法响应播放键（互联播放时表现尤其明显）
        var hwnd = 0L
        var attempts = 0
        while (hwnd == 0L && attempts < 100) {
            hwnd = runCatching { window.windowHandle }.getOrDefault(0L)
            if (hwnd == 0L) {
                delay(100)
                attempts++
            }
        }
        if (hwnd == 0L) return@LaunchedEffect
        val smtc = SystemMediaControls(
            hwnd = hwnd,
            onPlay = { SwingUtilities.invokeLater { if (!player.isPlaying) player.toggle() } },
            onPause = { SwingUtilities.invokeLater { if (player.isPlaying) player.toggle() } },
            onNext = { SwingUtilities.invokeLater { player.next() } },
            onPrevious = { SwingUtilities.invokeLater { player.previous() } },
            onStop = { SwingUtilities.invokeLater { if (player.isPlaying) player.toggle() } }
        )
        smtcHolder[0] = smtc
        smtcLog("SMTC 对象已创建 hwnd=$hwnd available=${smtc.available}")
        var lastKey: String? = null
        var lastMeta: Triple<String, String, String>? = null
        // 封面解析可能涉及读标签或下载，异步做；切歌后丢掉旧结果，避免把上一首封面推给新歌
        var coverJob: Job? = null
        fun pushCover(song: Song) {
            coverJob?.cancel()
            coverJob = launch {
                val file = AlbumArt.smtcCoverFile(song)
                if (file != null && player.current?.key == song.key) {
                    smtc.updateThumbnail(file.absolutePath)
                }
            }
        }
        fun syncState() {
            val song = player.current
            if (song == null) {
                smtc.setStopped()
                lastKey = null
                lastMeta = null
            } else {
                val meta = Triple(song.title, song.artist, song.album)
                if (song.key != lastKey || meta != lastMeta) {
                    // 已缓存过封面的歌直接把封面和元数据一起提交（单次 Update）；否则先提交文字，封面解析完再补
                    val cachedCover = AlbumArt.existingSmtcCoverFile(song)?.absolutePath
                    smtc.updateMetadata(song.title, song.artist, song.album, cachedCover)
                    lastKey = song.key
                    lastMeta = meta
                    if (cachedCover == null) pushCover(song)
                }
                smtc.updatePlayback(player.smtcPlaying)
            }
            smtc.updateTimeline(player.positionMs, player.durationMs)
        }
        syncState()
        launch {
            snapshotFlow {
                listOf(
                    player.current?.key,
                    player.isPlaying,
                    player.loadingOnline,
                    player.current?.title,
                    player.current?.artist,
                    player.current?.album
                )
            }.distinctUntilChanged().collect { syncState() }
        }
        launch {
            while (true) {
                delay(1000)
                if (player.current != null) {
                    smtc.updateTimeline(player.positionMs, player.durationMs)
                }
            }
        }
    }

    // 首次打开时若已配置过音乐文件夹则自动扫描
    LaunchedEffect(Unit) {
        if (settings.folders.isNotEmpty() && library.songs.isEmpty() && !library.scanning) {
            library.scan()
            playlists.retainSongs(library.songs)
        } else if (!library.scanning) {
            // 启动时清理历史遗留：歌单里引用但媒体库已不存在的歌曲
            playlists.retainSongs(library.songs)
        }
    }

    // 统计裁剪：媒体库歌曲永久保留，非媒体库歌曲只保留在最近播放记录里的那些
    LaunchedEffect(library.songs, history.entries, com.rainw.mizu.desktop.data.OnlineMatchStore.version) {
        val statsStore = state.stats
        val keep = HashSet<String>()
        library.songs.forEach { keep += statsStore.statKey(it) }
        history.entries.forEach { keep += statsStore.statKey(it) }
        statsStore.prune(keep)
    }

    var page by remember { mutableStateOf<DesktopPage>(DesktopPage.Library) }
    var settingsSub by remember { mutableStateOf<DesktopSettingsSub?>(null) }
    var commentSong by remember { mutableStateOf<Song?>(null) }
    var pageNavId by remember { mutableIntStateOf(0) }
    var pageNav by remember { mutableStateOf(PageNav(DesktopPage.Library, PageAnim.None, 0)) }
    // 侧栏切页动画进行中的方向；动画结束后清空，避免之后新挂载的标题栏误触发补偿位移
    var sidebarTitleDown by remember { mutableStateOf<Boolean?>(null) }
    // 统一处理页面切换动画：子页面前进/后退用安卓同款左右滑动，侧栏之间用上下位移，其他情况快速淡入
    fun navigate(target: DesktopPage, animOverride: PageAnim? = null) {
        if (target != DesktopPage.Settings) settingsSub = null
        val hadComment = commentSong != null || pageNav.commentSong != null
        if (target == page && !hadComment) return
        val anim = animOverride ?: when {
            target is DesktopPage.PlaylistDetail -> PageAnim.SubPage(forward = true)
            page is DesktopPage.PlaylistDetail && target == DesktopPage.Playlists ->
                PageAnim.SubPage(forward = false)
            target is DesktopPage.Artist -> PageAnim.SubPage(forward = true)
            page is DesktopPage.Artist -> PageAnim.SubPage(forward = false)
            else -> {
                val from = sidebarPageIndex(page)
                val to = sidebarPageIndex(target)
                if (from != null && to != null) {
                    if (from == to) PageAnim.QuickFade else PageAnim.Sidebar(down = to > from)
                } else {
                    PageAnim.QuickFade
                }
            }
        }
        sidebarTitleDown = (anim as? PageAnim.Sidebar)?.down
        commentSong = null
        page = target
        pageNavId += 1
        pageNav = PageNav(target, anim, pageNavId, commentSong = null)
    }
    LaunchedEffect(pageNavId) {
        if (sidebarTitleDown != null) {
            delay(260)
            sidebarTitleDown = null
        }
    }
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
    // 首次出现歌曲后在后台隐藏挂载一次播放页，把布局、字体、着色器和离屏层提前热身，
    // 避免用户第一次点底栏展开时才首次渲染造成掉帧；只热身一次，之后不再挂载。
    var overlayWarmed by remember { mutableStateOf(false) }
    var overlayWarming by remember { mutableStateOf(false) }
    val warmupProgress = remember { Animatable(1f) }
    LaunchedEffect(player.current?.key, overlayMounted) {
        if (overlayMounted) {
            overlayWarmed = true
            overlayWarming = false
            return@LaunchedEffect
        }
        if (player.current != null && !overlayWarmed) {
            overlayWarming = true
            try {
                withFrameNanos { }
                withFrameNanos { }
                withFrameNanos { }
                delay(80)
                overlayWarmed = true
            } finally {
                overlayWarming = false
            }
        }
    }
    var actionSheet by remember { mutableStateOf<ActionSheetState?>(null) }
    var inputDialog by remember { mutableStateOf<InputDialogState?>(null) }
    var confirmDialog by remember { mutableStateOf<ConfirmDialogState?>(null) }
    var messageDialog by remember { mutableStateOf<MessageDialogState?>(null) }
    var playInfoSong by remember { mutableStateOf<Song?>(null) }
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
    // 假名编辑：正在编辑标注的那首歌
    var furiganaSong by remember { mutableStateOf<Song?>(null) }
    // 连续添加模式：开启后点加号按点击顺序依次插到队列（A、B、1、2、3、C），点歌曲整行也改为加入队列
    var continuousAdd by remember { mutableStateOf(false) }
    var dedupeReport by remember { mutableStateOf<DedupeReport?>(null) }
    var neteaseLoginOpen by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastId by remember { mutableIntStateOf(0) }
    var toastShown by remember { mutableStateOf(false) }
    // 多人合作歌曲点歌手时先弹窗选一个；进入歌手页后返回原来的页面
    var artistChoices by remember { mutableStateOf<List<String>?>(null) }
    var artistReturnPage by remember { mutableStateOf<DesktopPage>(DesktopPage.Library) }
    // 请求收起正在播放页（从操作菜单直接进歌手页等场景）
    var overlayCloseRequest by remember { mutableIntStateOf(0) }

    LaunchedEffect(toastId) {
        if (toastId > 0) {
            toastShown = true
            delay(1800)
            toastShown = false
            delay(220)
            toast = null
        }
    }

    val showToast: (String) -> Unit = {
        toast = it
        toastId += 1
    }

    // 启动时按设置自动检查更新（无界面，仅在需要时弹 Toast 提示）
    LaunchedEffect(Unit) {
        SidebarKeyStore.normalize(
            listOf("Library", "Playlists", "Search", "Queue", "History", "Interconnect", "Settings")
        )
        if (settings.autoCheckUpdate) {
            UpdateManager.check(manual = false) { message -> message?.let(showToast) }
        }
    }

    // 去除重复歌曲：先扫描，有结果再弹确认框
    val openDedupe: () -> Unit = {
        scope.launch {
            val report = withContext(Dispatchers.IO) { library.findDuplicates() }
            if (report.isEmpty) {
                showToast("没有发现重复歌曲")
            } else {
                dedupeReport = report
            }
        }
    }

    fun pickFolder(): String? = FolderPicker.chooseFolder(window, "选择音乐文件夹")

    val addFolder: () -> Unit = {
        val path = pickFolder()
        if (path != null) {
            settings.addFolder(path)
            scope.launch {
                library.scan()
                playlists.retainSongs(library.songs)
            }
        }
    }

    val rescan: () -> Unit = {
        scope.launch {
            library.scan()
            playlists.retainSongs(library.songs)
        }
    }

    // 自动匹配选中的歌曲（本地与已联网歌曲都可重新匹配更改绑定）；
    // 匹配期间弹进度弹窗，结束后有失败再弹结果弹窗
    val startAutoMatch: (List<Song>) -> Unit = { list ->
        val targets = list
        if (targets.isEmpty()) {
            showToast("没有可匹配的歌曲")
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
        player.addNext(song, continuous = continuousAdd)
        showToast(if (continuousAdd) "已连续加入播放队列" else "已设置为下一首播放")
    }

    // Alt 点击歌曲 / 连续添加模式下点击歌曲：加入播放队列（按连续添加顺序）而不是立即播放
    val continuousAddSong: (Song) -> Unit = { song ->
        player.addNext(song, continuous = true)
        showToast("已加入播放队列")
    }

    val addSongsToPlaylist: (List<Song>, Playlist) -> Unit = { songs, playlist ->
        // 歌单内容必须存在于媒体库：加歌单前先确保歌曲已入库（不存在的本地文件会被忽略）
        val resolved = library.ensureSongs(songs)
        if (resolved.isNotEmpty()) {
            playlists.addSongs(playlist.id, resolved)
            showToast(
                if (resolved.size == 1) {
                    "已添加到「${playlist.name}」"
                } else {
                    "已添加 ${resolved.size} 首到「${playlist.name}」"
                }
            )
        } else {
            showToast("歌曲文件不存在，无法加入歌单")
        }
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
                        // 媒体库删除后，所有歌单同步移除对应歌曲
                        playlists.retainSongs(library.songs)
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
        actions += SongAction(
            glyph = Glyph.Play,
            label = "下一首播放",
            onClick = {
                actionSheet = null
                playNext(song)
            }
        )
        actions += SongAction(
            glyph = Glyph.ListBullet,
            label = "加入播放队列末",
            onClick = {
                actionSheet = null
                player.enqueue(song)
                showToast("已加入播放队列")
            }
        )
        actions += SongAction(
            glyph = Glyph.PlaylistAdd,
            label = "添加到歌单",
            onClick = {
                actionSheet = null
                pickPlaylistFor = listOf(song)
            }
        )
        // 网络搜索结果：三点菜单提供下载，直接弹出 Windows 资源管理器保存对话框
        if (context is SongContext.OnlineSearch && song.isOnline) {
            actions += SongAction(
                glyph = Glyph.Download,
                label = "下载",
                onClick = {
                    actionSheet = null
                    val safeName: (String) -> String = { raw ->
                        raw.map { ch ->
                            if (ch in "\\/:*?\"<>|") '_' else ch
                        }.joinToString("").trim().ifBlank { "未知歌曲" }
                    }
                    val chosenPath = FolderPicker.saveFile(
                        window,
                        "保存歌曲",
                        "${safeName(song.title)} - ${safeName(song.artist)}.mp3",
                        "mp3"
                    )
                    if (!chosenPath.isNullOrBlank()) {
                        val chosen = File(chosenPath)
                        showToast("正在下载…")
                        scope.launch {
                            val result = runCatching {
                                withContext(Dispatchers.IO) {
                                    val cached = OnlineAudio.resolve(
                                        song,
                                        remoteUrlProvider = player.onlineUrlResolver
                                    )
                                    val ext = cached.extension.ifBlank { "mp3" }
                                    val target = if (chosen.extension.equals(ext, ignoreCase = true)) {
                                        chosen
                                    } else {
                                        File(chosen.parentFile, "${chosen.nameWithoutExtension}.$ext")
                                    }
                                    cached.copyTo(target, overwrite = true)
                                    target
                                }
                            }
                            result
                                .onSuccess { showToast("已保存到 ${it.absolutePath}") }
                                .onFailure { showToast("下载失败：${it.message ?: "未知错误"}") }
                        }
                    }
                }
            )
        }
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
                        navigate(DesktopPage.Artist(artistNames.first()))
                    } else {
                        artistChoices = artistNames
                    }
                }
            )
        }
        when (context) {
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
        actions += SongAction(
            glyph = Glyph.Link,
            label = "匹配网络歌曲",
            onClick = {
                actionSheet = null
                matchMenuSong = song
            }
        )
        // 网络歌曲绑定本地文件：播放与局域网流转都优先使用这个本地文件
        if (song.isOnline) {
            val bindingKey = LocalBindings.keyOf(song)
            val bound = LocalBindings.fileFor(bindingKey) != null
            actions += SongAction(
                glyph = if (bound) Glyph.Remove else Glyph.Link,
                label = if (bound) "解除本地文件绑定" else "绑定本地文件",
                onClick = {
                    actionSheet = null
                    if (bound) {
                        LocalBindings.unbind(bindingKey)
                        showToast("已解除本地文件绑定")
                    } else {
                        val path = FolderPicker.pickFile(window, "选择本地文件")
                        if (!path.isNullOrBlank()) {
                            if (File(path).isFile) {
                                LocalBindings.bind(bindingKey, path)
                                showToast("已绑定本地文件")
                            } else {
                                showToast("未找到该文件")
                            }
                        }
                    }
                }
            )
        }
        if (!song.isOnline) {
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
            label = "播放信息",
            onClick = {
                actionSheet = null
                playInfoSong = song
            }
        )
        // 编辑歌词：任何歌曲都可以改，播放时优先使用这里保存的版本
        actions += SongAction(
            glyph = Glyph.Edit,
            label = "编辑歌词",
            onClick = {
                actionSheet = null
                furiganaSong = song
            }
        )
        // 从媒体库移除：联网歌曲在媒体库里时显示（从歌单里打开时由末尾的「从歌单移除」处理）
        if (song.isOnline && context !is SongContext.InPlaylist &&
            library.songs.any { it.key == song.key }
        ) {
            actions += SongAction(
                glyph = Glyph.Remove,
                label = "从媒体库移除",
                destructive = true,
                onClick = {
                    actionSheet = null
                    scope.launch {
                        library.deleteSongs(listOf(song))
                        // 媒体库移除后同步清理所有歌单里的对应条目
                        playlists.retainSongs(library.songs)
                        showToast("已从媒体库移除")
                    }
                }
            )
        }
        // 从歌单移除固定放在菜单最末尾，且不标红
        if (context is SongContext.InPlaylist) {
            actions += SongAction(
                glyph = Glyph.Remove,
                label = "从歌单移除",
                onClick = {
                    actionSheet = null
                    playlists.removeSong(context.playlistId, song.key)
                    showToast("已从歌单移除")
                }
            )
        }
        actionSheet = ActionSheetState(title = "${song.title} · ${song.artist}", actions = actions)
    }

    val openCurrentActions: () -> Unit = {
        val current = player.current
        if (current != null) {
            openSongActions(current, null, SongContext.Current)
        }
    }

    val baseTextStyles = SaltTheme.textStyles
    val appTextStyles = baseTextStyles.copy(
        main = baseTextStyles.main.copy(fontFamily = AppFontFamily),
        sub = baseTextStyles.sub.copy(fontFamily = AppFontFamily),
        paragraph = baseTextStyles.paragraph.copy(fontFamily = AppFontFamily),
        largeTitle = baseTextStyles.largeTitle.copy(fontFamily = AppFontFamily)
    )
    SaltTheme(
        configs = SaltConfigs.default(isDarkTheme = isDark),
        dynamicColors = SaltDynamicColors(light = lightColors, dark = darkColors),
        textStyles = appTextStyles
    ) {
        val density = LocalDensity.current
        val maximizeController = rememberWindowMaximizeController(window, scope)
        val maximized = maximizeController.maximized
        // 播放页铺满整个窗口时，鼠标靠近整个顶部区域就淡入显示右上角窗口控制键
        val windowControlHotHeightPx = with(density) { 88.dp.toPx() }
        var pointerNearWindowControls by remember { mutableStateOf(false) }
        val overlayExpanded by remember {
            derivedStateOf { overlayProgress.value > 0.6f }
        }
        val windowControlsReveal by animateFloatAsState(
            targetValue = if (overlayExpanded && pointerNearWindowControls) 1f else 0f,
            animationSpec = tween(durationMillis = 180),
            label = "播放页窗口控制键显隐"
        )
        LaunchedEffect(overlayMounted) {
            if (!overlayMounted) {
                pointerNearWindowControls = false
                return@LaunchedEffect
            }
            while (true) {
                val pointer = MouseInfo.getPointerInfo()?.location
                val bounds = window.bounds
                val near = pointer != null && bounds.width > 0 && bounds.height > 0 &&
                    bounds.contains(pointer) &&
                    pointer.y <= bounds.y + windowControlHotHeightPx
                pointerNearWindowControls = near
                delay(50)
            }
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(SaltTheme.colors.background)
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
            // 播放页展开时允许按 Esc 收起
            state.escapeHandler = if (overlayMounted && player.current != null) {
                { closeOverlay(); true }
            } else {
                null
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
            Column(modifier = Modifier.fillMaxSize()) {
                // 标题栏随播放页展开原地淡出，收起时恢复
                Box(
                    modifier = Modifier.graphicsLayer {
                        alpha = 1f - smoothstep(0.18f, 0.55f, overlayProgress.value)
                    }
                ) {
                    DesktopTitleBar(
                        window = window,
                        maximized = maximized,
                        onMinimize = { minimizeWindow(window) },
                        onToggleMaximize = { maximizeController.toggle() },
                        onClose = onCloseWindow,
                        fullscreen = fullscreen,
                        onToggleFullscreen = onToggleFullscreen,
                        onRestoreForDrag = { x, y -> maximizeController.restoreForDrag(x, y) }
                    )
                }
                Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Sidebar(
                    page = page,
                    signature = settings.signature,
                    deviceName = sidebarDeviceName,
                    deviceConnected = sidebarDeviceConnected,
                    deviceConnecting = sidebarDeviceConnecting,
                    deviceFx = deviceFx,
                    onConnectMyDevice = {
                        if (interconnect.hasActiveOrConnectingLink) {
                            commentSong = null
                            navigate(DesktopPage.Interconnect)
                        } else {
                            interconnect.connectMyDeviceNow(auto = false)
                        }
                    },
                    onSelect = { target ->
                        commentSong = null
                        navigate(target)
                        closeOverlayImmediately()
                    }
                )
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        val sidebarShiftPx = with(density) { 24.dp.roundToPx() }
                        AnimatedContent(
                            targetState = pageNav,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = {
                                when (val anim = targetState.anim) {
                                    PageAnim.None ->
                                        EnterTransition.None togetherWith ExitTransition.None
                                    PageAnim.QuickFade ->
                                        fadeIn(tween(durationMillis = 140)) togetherWith
                                            fadeOut(tween(durationMillis = 90))
                                    is PageAnim.SubPage -> {
                                        // 与安卓端整页切换一致：前进新页从右滑入、旧页向左退出，返回反向
                                        val dir = if (anim.forward) 1 else -1
                                        (
                                            slideInHorizontally(
                                                animationSpec = tween(
                                                    durationMillis = 320,
                                                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                                                )
                                            ) { dir * it } + fadeIn(tween(220))
                                            ) togetherWith (
                                            slideOutHorizontally(
                                                animationSpec = tween(
                                                    durationMillis = 320,
                                                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                                                )
                                            ) { -dir * it } + fadeOut(tween(220))
                                            )
                                    }
                                    is PageAnim.Sidebar -> {
                                        // 侧栏切换：旧页尽快淡出，新页同时短距离上下位移并淡入
                                        val sign = if (anim.down) 1 else -1
                                        (
                                            slideInVertically(
                                                animationSpec = tween(
                                                    durationMillis = 190,
                                                    delayMillis = 45,
                                                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                                                )
                                            ) { sign * sidebarShiftPx } +
                                                fadeIn(tween(durationMillis = 150, delayMillis = 45))
                                            ) togetherWith (
                                            slideOutVertically(
                                                animationSpec = tween(
                                                    durationMillis = 120,
                                                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                                                )
                                            ) { -sign * sidebarShiftPx } +
                                                fadeOut(tween(durationMillis = 80))
                                            )
                                    }
                                }
                            },
                            label = "pageSwitch"
                        ) { nav ->
                        val current = nav.page
                        val navComment = nav.commentSong
                        if (navComment != null) {
                            // 评论区作为子页面从右侧滑入，与歌词样式跳转保持同一套转场
                            CommentPage(
                                song = navComment,
                                onBack = {
                                    commentSong = null
                                    pageNavId += 1
                                    pageNav = PageNav(
                                        page = page,
                                        anim = PageAnim.SubPage(forward = false),
                                        id = pageNavId,
                                        commentSong = null
                                    )
                                },
                                onMessage = showToast
                            )
                        } else
                        // 侧栏切页时标题栏用反向位移抵消页面滑动，实现无位移的淡入淡出
                        CompositionLocalProvider(
                            LocalPageTitleTransition provides PageTitleTransition(
                                navId = nav.id,
                                currentNavId = pageNav.id,
                                sidebarDown = sidebarTitleDown
                            )
                        ) {
                        when (current) {
                            DesktopPage.Library -> LibraryPage(
                                library = library,
                                currentKey = player.current?.key,
                                continuousAdd = continuousAdd,
                                onToggleContinuousAdd = { continuousAdd = !continuousAdd },
                                onContinuousAdd = continuousAddSong,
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
                                defaultOnlineSearch = settings.defaultOnlineSearch,
                                continuousAdd = continuousAdd,
                                onContinuousAdd = continuousAddSong,
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.OnlineSearch)
                                }
                            )

                            DesktopPage.Playlists -> PlaylistsPage(
                                playlists = playlists.playlists,
                                currentKey = player.current?.key,
                                continuousAdd = continuousAdd,
                                onContinuousAdd = continuousAddSong,
                                onMovePlaylist = { from, to -> playlists.movePlaylist(from, to) },
                                onOpen = { playlist ->
                                    navigate(DesktopPage.PlaylistDetail(playlist.id))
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
                                },
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.Library)
                                }
                            )

                            DesktopPage.Ranking -> RankingPage(
                                currentKey = player.current?.key,
                                continuousAdd = continuousAdd,
                                onContinuousAdd = continuousAddSong,
                                onPlay = { song, songs -> player.play(song, songs) },
                                onPlayNext = playNext,
                                onShowActions = { song, songs ->
                                    openSongActions(song, songs, SongContext.Library)
                                }
                            )

                            is DesktopPage.PlaylistDetail -> {
                                val playlist = playlists.find(current.id)
                                if (playlist == null) {
                                    LaunchedEffect(current.id) { navigate(DesktopPage.Playlists) }
                                } else {
                                    PlaylistDetailPage(
                                        playlist = playlist,
                                        currentKey = player.current?.key,
                                        continuousAdd = continuousAdd,
                                        onToggleContinuousAdd = { continuousAdd = !continuousAdd },
                                        onContinuousAdd = continuousAddSong,
                                        onBack = { navigate(DesktopPage.Playlists) },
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
                                                    navigate(DesktopPage.Playlists)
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
                                continuousAdd = continuousAdd,
                                onToggleContinuousAdd = { continuousAdd = !continuousAdd },
                                onContinuousAdd = continuousAddSong,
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
                                continuousAdd = continuousAdd,
                                onContinuousAdd = continuousAddSong,
                                onBack = { navigate(artistReturnPage) },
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

                            DesktopPage.About -> AboutPage(
                                onOpenLicenses = {
                                    settingsSub = DesktopSettingsSub.Licenses
                                    navigate(DesktopPage.Settings, PageAnim.SubPage(forward = true))
                                }
                            )

                            DesktopPage.Settings -> SettingsPage(
                                settings = settings,
                                library = library,
                                player = player,
                                subPage = settingsSub,
                                onOpenSubPage = { settingsSub = it },
                                onBackSub = {
                                    // 许可详情返回回到许可列表，其它子页返回回设置列表
                                    settingsSub = if (settingsSub == DesktopSettingsSub.LicenseDetail) {
                                        DesktopSettingsSub.Licenses
                                    } else null
                                },
                                onAddFolder = addFolder,
                                onRemoveFolder = { folder ->
                                    settings.removeFolder(folder)
                                    scope.launch {
                                        library.scan()
                                        playlists.retainSongs(library.songs)
                                    }
                                },
                                onRescan = rescan,
                                onEditSignature = {
                                    inputDialog = InputDialogState(
                                        title = "签名",
                                        hint = "请输入签名",
                                        description = "在侧栏下方显示自定义文本",
                                        initial = settings.signature,
                                        allowBlank = true,
                                        onConfirm = { settings.updateSignature(it) }
                                    )
                                },
                                onOpenNeteaseAccount = { neteaseLoginOpen = true },
                                onDedupeSongs = openDedupe,
                                stats = state.stats,
                                onClearPlayback = {
                                    player.clearPlayback()
                                    showToast("已清除播放状态")
                                },
                                onMessage = showToast
                            )
                        }
                        }
                        }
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
                        if (metrics.barTop != miniMetrics.barTop || metrics.barLeft != miniMetrics.barLeft) {
                            miniMetrics = metrics
                        }
                    },
                    alpha = if (overlayMounted) 0f else 1f
                )
            }

            // 隐藏热身：画在主界面下方并消费指针事件，不影响正常操作
            if (overlayWarming && !overlayMounted && player.current != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(-1f)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                        .changes.forEach { it.consume() }
                                }
                            }
                        }
                ) {
                    PlayerOverlay(
                        progress = warmupProgress,
                        controller = controller,
                        barTop = miniMetrics.barTop,
                        barLeft = miniMetrics.barLeft,
                        dragging = false,
                        background = settings.playerBackground,
                        showLyricTranslation = settings.lyricTranslation,
                        onToggleLyricTranslation = {},
                        onClose = {},
                        onOpen = {},
                        onMore = {},
                        onDragStart = {},
                        onDrag = {},
                        onDragEnd = {}
                    )
                    // 用不透明底色把热身画面完全盖住，避免透出或影响主界面
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SaltTheme.colors.background)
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
                    onOpenComments = {
                        // 与安卓 / 歌词样式跳转一致：播放器收起的同一时间，评论区页从右侧滑入
                        val song = player.current
                        if (song != null) {
                            overlayDragTop = -1f
                            overlayDragStartTop = -1f
                            overlayDragging = false
                            commentSong = song
                            pageNavId += 1
                            pageNav = PageNav(
                                page = page,
                                anim = PageAnim.SubPage(forward = true),
                                id = pageNavId,
                                commentSong = song
                            )
                            scope.launch { overlayProgress.animateTo(0f, closeSpec) }
                        }
                    },
                    onOpenLyricStyle = {
                        // 与安卓一致：播放器收起的同时，设置页（歌词样式子页）从右侧滑入
                        overlayDragTop = -1f
                        overlayDragStartTop = -1f
                        overlayDragging = false
                        settingsSub = DesktopSettingsSub.LyricStyle
                        navigate(DesktopPage.Settings, PageAnim.SubPage(forward = true))
                        scope.launch { overlayProgress.animateTo(0f, closeSpec) }
                    },
                    heartbeatEnabled = settings.heartbeatEnabled,
                    heartbeatDedupe = settings.heartbeatDedupe,
                    onMore = openCurrentActions,
                    onArtistClick = {
                        val names = ArtistSongs.split(player.current?.artist.orEmpty())
                        when {
                            names.size == 1 -> {
                                artistReturnPage = page
                                closeOverlayImmediately()
                                navigate(DesktopPage.Artist(names.first()))
                            }
                            names.size > 1 -> artistChoices = names
                        }
                    },
                    // 播放器标题栏互联提示：打开后显示 5 秒，期间点击跳到互联页
                    interconnectHint = interconnect.activeInterconnectHint,
                    onOpenInterconnect = {
                        closeOverlayImmediately()
                        navigate(DesktopPage.Interconnect)
                    },
                    onDragStart = startOverlayDrag,
                    onDrag = dragOverlay,
                    onDragEnd = settleFromPanel
                )
            }

            // 播放页展开后，顶部留白区按住可拖动窗口、双击可最大化/还原；全屏时不挂拖动
            if (overlayExpanded && player.current != null && !fullscreen) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .height(32.dp)
                        .pointerInput(window) {
                            val doubleClickInterval = (
                                Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Int
                                )?.toLong() ?: 500L
                            var lastClickTime = 0L
                            var lastClickPosition = androidx.compose.ui.geometry.Offset.Unspecified
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                                down.consume()
                                val now = System.currentTimeMillis()
                                val isDoubleClick = now - lastClickTime <= doubleClickInterval &&
                                    lastClickPosition != androidx.compose.ui.geometry.Offset.Unspecified &&
                                    (down.position - lastClickPosition).getDistance() <= 8.dp.toPx()
                                if (isDoubleClick) {
                                    lastClickTime = 0L
                                    lastClickPosition = androidx.compose.ui.geometry.Offset.Unspecified
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        change.consume()
                                        if (!change.pressed) break
                                    }
                                    maximizeController.toggle()
                                    return@awaitEachGesture
                                }
                                val startMouse = MouseInfo.getPointerInfo()?.location
                                if (startMouse != null) {
                                    var pendingRestore = true
                                    var originMouseX = startMouse.x
                                    var originMouseY = startMouse.y
                                    var originWindowX = window.x
                                    var originWindowY = window.y
                                    var moved = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            change.consume()
                                            break
                                        }
                                        val mouse = MouseInfo.getPointerInfo()?.location
                                        if (mouse != null) {
                                            val rawDx = mouse.x - originMouseX
                                            val rawDy = mouse.y - originMouseY
                                            if (!moved && (rawDx != 0 || rawDy != 0)) moved = true
                                            if (moved) {
                                                if (pendingRestore) {
                                                    pendingRestore = false
                                                    // 最大化状态下拖动：立即取消最大化（无过渡动画），再以当前位置为基准移动
                                                    if (maximizeController.restoreForDrag(mouse.x, mouse.y)) {
                                                        originMouseX = mouse.x
                                                        originMouseY = mouse.y
                                                        originWindowX = window.x
                                                        originWindowY = window.y
                                                    }
                                                }
                                                val dx = mouse.x - originMouseX
                                                val dy = mouse.y - originMouseY
                                                window.setLocation(
                                                    originWindowX + dx,
                                                    originWindowY + dy
                                                )
                                            }
                                        }
                                        change.consume()
                                    }
                                    if (moved) {
                                        lastClickTime = 0L
                                        lastClickPosition = androidx.compose.ui.geometry.Offset.Unspecified
                                    } else {
                                        lastClickTime = System.currentTimeMillis()
                                        lastClickPosition = down.position
                                    }
                                }
                            }
                        }
                )
            }

            // 播放页展开时，鼠标靠近整个顶部时原地淡入窗口控制键，远离后淡出隐藏
            if (overlayMounted) {
                DesktopOverlayWindowControls(
                    overlayProgress = overlayProgress,
                    reveal = windowControlsReveal,
                    interactive = overlayExpanded && pointerNearWindowControls,
                    maximized = maximized,
                    onMinimize = { minimizeWindow(window) },
                    onToggleMaximize = { maximizeController.toggle() },
                    onClose = onCloseWindow,
                    modifier = Modifier.align(Alignment.TopEnd),
                    fullscreen = fullscreen,
                    onToggleFullscreen = onToggleFullscreen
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
                // 已联网的歌曲也支持查看 / 更改绑定：优先用已保存的绑定，没有则用歌曲自身来源
                val matchedOnline = OnlineMatchStore.get(song.key)
                    ?: if (song.isOnline) OnlineMatchStore.onlineSongOf(song) else null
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
                    allowBlank = dialog.allowBlank,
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

            // 去除重复歌曲的二次确认
            dedupeReport?.let { dedupe ->
                ConfirmDialog(
                    title = "去除重复歌曲",
                    message = buildString {
                        append("将删除 ${dedupe.localDuplicates.size} 个重复的本地文件")
                        if (dedupe.onlineDuplicates.isNotEmpty()) {
                            append("，并移除 ${dedupe.onlineDuplicates.size} 首与本地重复的联网条目")
                        }
                        append("。该操作无法恢复。")
                    },
                    confirmText = "清理",
                    destructive = true,
                    onConfirm = {
                        dedupeReport = null
                        scope.launch {
                            val failed = library.applyDedupe(dedupe)
                            playlists.retainSongs(library.songs)
                            val removed = dedupe.localDuplicates.size + dedupe.onlineDuplicates.size
                            val summary = buildString {
                                append("已清理 $removed 首重复歌曲")
                                if (failed > 0) append("，$failed 个本地文件删除失败")
                            }
                            showToast(summary)
                        }
                    },
                    onDismiss = { dedupeReport = null }
                )
            }

            // 发现新版本时弹出更新内容（没有 Windows 更新包时更新键会置灰）
            UpdateManager.latest?.let { info ->
                UpdateInstallDialog(
                    info = info,
                    onDismiss = { UpdateManager.dismissAvailable() }
                )
            }

            // 播放信息弹窗：标题 / 艺术家带复制键，可保存歌词文件
            playInfoSong?.let { infoSong ->
                val fullInfo = remember(infoSong.key, settings.lyricSource) {
                    songInfoText(infoSong, settings.lyricSource)
                }
                val detailLines = remember(fullInfo) {
                    fullInfo.lines().filterNot {
                        it.startsWith("标题：") || it.startsWith("艺术家：")
                    }.filter { it.isNotBlank() }
                }
                var savingLyrics by remember(infoSong.key) { mutableStateOf(false) }
                PlayInfoDialog(
                    title = infoSong.title,
                    artist = infoSong.artist,
                    details = detailLines,
                    savingLyrics = savingLyrics,
                    onSaveLyrics = {
                        if (!savingLyrics) {
                            savingLyrics = true
                            scope.launch {
                                val lyricsData = controller.loadLyricsForEdit(infoSong)
                                savingLyrics = false
                                if (lyricsData == null) {
                                    showToast("这首歌还没有歌词")
                                    return@launch
                                }
                                val text = FuriganaOverrides.toLrc(lyricsData) { emptyList() }
                                val safe = "${infoSong.title} - ${infoSong.artist}".map { ch ->
                                    if (ch in "\\/:*?\"<>|") '_' else ch
                                }.joinToString("").trim().ifBlank { "歌词" }
                                val picked = FolderPicker.saveFile(window, "保存歌词文件", "$safe.lrc", "lrc")
                                if (!picked.isNullOrBlank()) {
                                    val done = withContext(Dispatchers.IO) {
                                        runCatching {
                                            File(picked).writeText(text, Charsets.UTF_8)
                                        }.isSuccess
                                    }
                                    showToast(if (done) "已保存歌词文件" else "保存歌词失败")
                                }
                            }
                        }
                    },
                    onCopied = { showToast("已复制") },
                    onDismiss = { playInfoSong = null }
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

            // 假名编辑：把歌词按「漢字<かんじ>」展开，手改后永久保存
            furiganaSong?.let { rubySong ->
                FuriganaEditorDialog(
                    song = rubySong,
                    lyrics = controller.lyrics,
                    onDismiss = { furiganaSong = null },
                    loadLyrics = { controller.loadLyricsForEdit(it) },
                    onSave = { marked ->
                        furiganaSong = null
                        scope.launch {
                            val wrote = LyricsEditor.save(rubySong, marked)
                            controller.refreshLyrics(rubySong)
                            val msg = when {
                                wrote -> "已保存歌词并写入文件"
                                rubySong.isOnline -> "已保存歌词"
                                else -> "已保存歌词（仅保存在 Mizu 内）"
                            }
                            showToast(msg)
                        }
                    },
                    onRestore = {
                        FuriganaOverrides.clear(rubySong.key)
                        controller.refreshLyrics(rubySong)
                        showToast("已清除自定义歌词")
                        furiganaSong = null
                    }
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
                        navigate(DesktopPage.Artist(name))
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

            // 轻提示：类安卓土司，灰色底 + 淡入淡出
            AnimatedVisibility(
                visible = toast != null && toastShown,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(220)),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = 92.dp)
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    toast?.let { message ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF4A4A4D).copy(alpha = 0.92f))
                                .padding(horizontal = 18.dp, vertical = 10.dp)
                        ) {
                            Text(text = message, fontSize = 13.sp, color = Color.White)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopOverlayWindowControls(
    overlayProgress: Animatable<Float, AnimationVector1D>,
    reveal: Float,
    interactive: Boolean,
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null
) {
    // 展开完成前先跟随播放页展开进度淡入，完全展开后只受鼠标靠近控制
    val alpha = reveal * smoothstep(0.55f, 0.85f, overlayProgress.value)
    DesktopWindowControls(
        maximized = maximized,
        onMinimize = onMinimize,
        onToggleMaximize = onToggleMaximize,
        onClose = onClose,
        modifier = modifier,
        onDarkBackground = true,
        alpha = alpha,
        interactive = interactive,
        fullscreen = fullscreen,
        onToggleFullscreen = onToggleFullscreen
    )
}

/** 侧栏页面元数据：页面对象、默认名称与图标（顺序 / 改名 / 隐藏由 SidebarKeyStore 决定） */
private data class SidebarPageMeta(
    val id: String,
    val target: DesktopPage,
    val defaultLabel: String,
    val glyph: Glyph
)

private val SidebarPages: List<SidebarPageMeta> = listOf(
    SidebarPageMeta("Library", DesktopPage.Library, "媒体库", Glyph.Note),
    SidebarPageMeta("Playlists", DesktopPage.Playlists, "歌单", Glyph.LibraryMusic),
    SidebarPageMeta("Ranking", DesktopPage.Ranking, "排行榜", Glyph.Chart),
    SidebarPageMeta("Search", DesktopPage.Search, "搜索", Glyph.Search),
    SidebarPageMeta("Queue", DesktopPage.Queue, "播放队列", Glyph.ListBullet),
    SidebarPageMeta("History", DesktopPage.History, "历史", Glyph.History),
    SidebarPageMeta("Interconnect", DesktopPage.Interconnect, "互联", Glyph.Wifi),
    SidebarPageMeta("Settings", DesktopPage.Settings, "设置", Glyph.Settings),
    SidebarPageMeta("About", DesktopPage.About, "关于", Glyph.Info)
)

/** 左侧导航栏：与手机端侧栏同一套风格，支持自定义按键排序、改名、隐藏与收起 */
@Composable
private fun Sidebar(
    page: DesktopPage,
    signature: String,
    deviceName: String?,
    deviceConnected: Boolean,
    deviceConnecting: Boolean,
    deviceFx: SidebarDeviceFx,
    onConnectMyDevice: () -> Unit,
    onSelect: (DesktopPage) -> Unit
) {
    val config = SidebarKeyStore.config
    val defaultOrder = SidebarPages.map { it.id } + SidebarKeyStore.MoreId
    val order = config.order.ifEmpty { defaultOrder }
    val pages = SidebarPages.associateBy { it.id }
    val hasCollapsed = config.collapsed.any { it != SidebarKeyStore.MoreId }
    var moreExpanded by remember { mutableStateOf(false) }
    var moreMounted by remember { mutableStateOf(false) }
    var moreRowWidthPx by remember { mutableIntStateOf(0) }
    var moreRowHeightPx by remember { mutableIntStateOf(0) }
    val settingsHidden = config.isHidden("Settings")
    val moreEntries = order.mapNotNull { collapsedId ->
        if (collapsedId == SidebarKeyStore.MoreId) return@mapNotNull null
        if (config.isHidden(collapsedId) || !config.isCollapsed(collapsedId)) return@mapNotNull null
        pages[collapsedId]
    }

    @Composable
    fun rowFor(meta: SidebarPageMeta) {
        SidebarRow(
            label = config.labelOf(meta.id, meta.defaultLabel),
            glyph = meta.glyph,
            selected = when (meta.target) {
                DesktopPage.Playlists -> page is DesktopPage.Playlists ||
                    page is DesktopPage.PlaylistDetail
                else -> page == meta.target
            },
            onClick = { onSelect(meta.target) }
        )
    }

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
            order.forEach { id ->
                if (id == SidebarKeyStore.MoreId) {
                    if (hasCollapsed) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned {
                                    moreRowWidthPx = it.size.width
                                    moreRowHeightPx = it.size.height
                                }
                        ) {
                            SidebarRow(
                                label = config.labelOf(SidebarKeyStore.MoreId, "更多"),
                                glyph = Glyph.More,
                                selected = false,
                                onClick = {
                                    moreMounted = true
                                    moreExpanded = true
                                }
                            )
                            if (moreMounted && moreEntries.isNotEmpty()) {
                                SidebarMoreMenu(
                                    entries = moreEntries,
                                    labelOf = { meta -> config.labelOf(meta.id, meta.defaultLabel) },
                                    rowWidthPx = moreRowWidthPx,
                                    rowHeightPx = moreRowHeightPx,
                                    visible = moreExpanded,
                                    onDismiss = { moreExpanded = false },
                                    onHidden = { moreMounted = false },
                                    onSelect = { meta ->
                                        moreExpanded = false
                                        onSelect(meta.target)
                                    }
                                )
                            }
                        }
                    }
                } else {
                    if (config.isHidden(id) || config.isCollapsed(id)) return@forEach
                    pages[id]?.let { rowFor(it) }
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // 右侧不设固定内边距：设备行可在侧栏范围内临时收缩右边距让绿灯右移，其余文字各自保留 22dp
                .padding(start = 22.dp, end = 0.dp, top = 16.dp, bottom = 18.dp)
        ) {
            if (deviceName != null) {
                val localOnly = deviceFx == SidebarDeviceFx.FlowLocal
                val flowToPeer = deviceFx == SidebarDeviceFx.FlowToPeer
                val togetherFx = deviceFx == SidebarDeviceFx.Together
                // 可用宽度 = 侧栏宽 - 左侧 22dp；右边距可在 8dp..22dp 之间收缩，给绿灯让位
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val density = LocalDensity.current
                    val measurer = rememberTextMeasurer()
                    val subStyle = SaltTheme.textStyles.sub
                    val availDp = maxWidth.value
                    fun textWidthDp(text: String): Float = with(density) {
                        measurer.measure(
                            text = AnnotatedString(text),
                            style = subStyle,
                            softWrap = false,
                            maxLines = 1
                        ).size.width.toDp().value
                    }
                    val nameDp = remember(measurer, deviceName, subStyle, density) {
                        textWidthDp(deviceName)
                    }
                    val flowLabelDp = remember(measurer, subStyle, density) {
                        textWidthDp("流转至")
                    }
                    val localTextDp = remember(measurer, subStyle, density) {
                        textWidthDp("正在本机上流转")
                    }
                    // 图标 16 + 间距 8；圆点 8；常规文字间距：流转至后 4dp、圆点前 8dp；紧凑 2dp / 4dp
                    val baseDp = 16f + 8f
                    val dotDp = 8f
                    val minEndPadDp = 8f
                    val maxEndPadDp = 22f
                    val flowNeedNormal = baseDp + flowLabelDp + 4f + nameDp + 8f + dotDp
                    val flowNeedCompact = baseDp + flowLabelDp + 2f + nameDp + 4f + dotDp
                    val localNeedNormal = baseDp + localTextDp + 8f + dotDp
                    val localNeedCompact = baseDp + localTextDp + 4f + dotDp
                    var endPadDp = maxEndPadDp
                    var flowGapDp = 4f
                    var dotGapDp = 8f
                    var showDot = true
                    when {
                        togetherFx -> {
                            showDot = false
                        }
                        flowToPeer -> {
                            when {
                                flowNeedNormal <= availDp - minEndPadDp -> {
                                    // 常规间距放得下：右边距按需收缩，绿灯随之右移
                                    endPadDp = (availDp - flowNeedNormal)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                flowNeedCompact <= availDp - minEndPadDp -> {
                                    flowGapDp = 2f
                                    dotGapDp = 4f
                                    endPadDp = (availDp - flowNeedCompact)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                else -> {
                                    // 边距压到最小仍放不下：绿灯淡出（不占位）
                                    showDot = false
                                    endPadDp = maxEndPadDp
                                }
                            }
                        }
                        localOnly -> {
                            when {
                                localNeedNormal <= availDp - minEndPadDp -> {
                                    endPadDp = (availDp - localNeedNormal)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                localNeedCompact <= availDp - minEndPadDp -> {
                                    dotGapDp = 4f
                                    endPadDp = (availDp - localNeedCompact)
                                        .coerceIn(minEndPadDp, maxEndPadDp)
                                }
                                else -> {
                                    showDot = false
                                    endPadDp = maxEndPadDp
                                }
                            }
                        }
                    }
                    // 右边距与文字间距用动画过渡，绿灯右移是滑过去而不是瞬间跳位
                    val animatedEndPad by animateDpAsState(
                        targetValue = endPadDp.dp,
                        animationSpec = tween(260),
                        label = "sidebarDeviceEndPad"
                    )
                    val animatedFlowGap by animateDpAsState(
                        targetValue = flowGapDp.dp,
                        animationSpec = tween(220),
                        label = "sidebarDeviceFlowGap"
                    )
                    val animatedDotGap by animateDpAsState(
                        targetValue = dotGapDp.dp,
                        animationSpec = tween(260),
                        label = "sidebarDeviceDotGap"
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = animatedEndPad)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onConnectMyDevice() }
                            .padding(vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlyphIcon(
                                glyph = Glyph.Devices,
                                color = SaltTheme.colors.subText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            // 中间文字区：本机流转时整段换成“正在本机上流转”，其余状态是“流转至 + 设备名”
                            Crossfade(
                                targetState = localOnly,
                                modifier = Modifier.weight(1f),
                                animationSpec = tween(220),
                                label = "sidebarDeviceLocal"
                            ) { local ->
                                if (local) {
                                    Text(
                                        text = "正在本机上流转",
                                        color = SaltTheme.colors.subText,
                                        style = SaltTheme.textStyles.sub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        // 流转到对端：设备名左侧展开“流转至”，设备名随之右移
                                        AnimatedVisibility(
                                            visible = flowToPeer,
                                            enter = fadeIn(tween(220)) +
                                                expandHorizontally(tween(260), expandFrom = Alignment.Start),
                                            exit = fadeOut(tween(160)) +
                                                shrinkHorizontally(tween(220), shrinkTowards = Alignment.Start)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = "流转至",
                                                    color = SaltTheme.colors.subText,
                                                    style = SaltTheme.textStyles.sub,
                                                    maxLines = 1
                                                )
                                                Spacer(modifier = Modifier.width(animatedFlowGap))
                                            }
                                        }
                                        Text(
                                            text = deviceName,
                                            modifier = Modifier.weight(1f),
                                            color = SaltTheme.colors.subText,
                                            style = SaltTheme.textStyles.sub,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            // 右侧状态槽：连接圆点 / “一起听中”；隐藏的状态不占布局宽度
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                AnimatedVisibility(
                                    visible = showDot,
                                    enter = fadeIn(tween(220)) +
                                        expandHorizontally(tween(220), expandFrom = Alignment.End),
                                    exit = fadeOut(tween(220)) +
                                        shrinkHorizontally(tween(220), shrinkTowards = Alignment.End)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(modifier = Modifier.width(animatedDotGap))
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .background(
                                                    color = when {
                                                        deviceConnecting -> Color(0xFFF2B84B)
                                                        deviceConnected -> Color(0xFF4CD964)
                                                        else -> SaltTheme.colors.subText.copy(alpha = 0.4f)
                                                    },
                                                    shape = CircleShape
                                                )
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = togetherFx,
                                    enter = fadeIn(tween(220)) +
                                        expandHorizontally(tween(220), expandFrom = Alignment.End),
                                    exit = fadeOut(tween(160)) +
                                        shrinkHorizontally(tween(160), shrinkTowards = Alignment.End)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "一起听中",
                                            color = SaltTheme.colors.subText,
                                            style = SaltTheme.textStyles.sub,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
            }
            if (signature.isNotBlank()) {
                Text(
                    text = signature,
                    modifier = Modifier.padding(end = 22.dp),
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            // 设置被隐藏时，点击底部构建号文字仍可进入设置
            Text(
                text = "phase 3 · build 0.5",
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
                modifier = (if (settingsHidden) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(DesktopPage.Settings) }
                } else {
                    Modifier
                }).padding(end = 22.dp)
            )
        }
    }
}

/** 侧栏“更多”弹出菜单：复用安卓端的浮层背景、按压底色与 160ms / 100ms 动画 */
@Composable
private fun SidebarMoreMenu(
    entries: List<SidebarPageMeta>,
    labelOf: (SidebarPageMeta) -> String,
    rowWidthPx: Int,
    rowHeightPx: Int,
    visible: Boolean,
    onDismiss: () -> Unit,
    onHidden: () -> Unit,
    onSelect: (SidebarPageMeta) -> Unit
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 6.dp.toPx() }.roundToInt()
    val light = isLightTheme()
    val fill = if (light) RippleColorLight else Color(0xFF3A3A3C)
    val slidePx = with(density) { 4.dp.toPx() }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(visible) {
        if (visible) {
            progress.animateTo(1f, tween(160, easing = FastOutSlowInEasing))
        } else {
            progress.animateTo(0f, tween(100, easing = FastOutLinearInEasing))
            onHidden()
        }
    }
    Popup(
        alignment = Alignment.TopStart,
        offset = IntOffset(0, rowHeightPx + gapPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true)
    ) {
        Box(
            modifier = Modifier.graphicsLayer {
                val p = progress.value
                alpha = p
                transformOrigin = TransformOrigin(0.5f, 0f)
                scaleX = 0.90f + 0.10f * p
                scaleY = 0.90f + 0.10f * p
                translationY = -(1f - p) * slidePx
            }
        ) {
            Column(
                modifier = Modifier
                    .width(with(density) { rowWidthPx.toDp() })
                    .clip(RoundedCornerShape(14.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(vertical = 6.dp)
            ) {
                entries.forEach { meta ->
                    val interaction = remember(meta.id) { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val pressAlpha by animateFloatAsState(
                        targetValue = if (pressed) 1f else 0f,
                        animationSpec = tween(if (pressed) 240 else 180),
                        label = "moreMenuPress"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(fill.copy(alpha = pressAlpha))
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onSelect(meta) }
                            )
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GlyphIcon(glyph = meta.glyph, color = SaltTheme.colors.text)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = labelOf(meta),
                            color = SaltTheme.colors.text,
                            fontSize = 14.sp,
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
    val scrollState = rememberScrollState()
    AppDialog(onDismiss = onDismiss) { close ->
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
                    .smoothScroll(scrollState)
                    .verticalScroll(scrollState)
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
                    onClick = close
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

private fun infoPlatformName(prefix: String?): String = when (prefix) {
    "wy" -> "网易云"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "网络"
}

private fun infoLyricSourceLabel(value: String): String = when (value) {
    "auto" -> "自动（跟随原平台）"
    "wy" -> "网易云"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "自动（跟随原平台）"
}

/** 这首歌有没有会被自动标注假名的歌词行：有译文且原文含汉字 */
private fun hasFuriganaLines(lyrics: Lyrics?): Boolean =
    lyrics != null && lyrics.lines.any {
        !it.translation.isNullOrBlank() && FuriganaEngine.hasKanji(it.text)
    }

/** 播放信息的展示文本 */
private fun songInfoText(song: Song, lyricSourcePref: String): String {
    val stats = com.rainw.mizu.desktop.data.ListenStatsAccess.store
    val playCount = stats?.let { it.totalPlayCount(it.statKey(song)) } ?: 0L
    if (song.isOnline) {
        val platform = infoPlatformName(song.onlineId?.substringBefore('|'))
        return buildString {
            appendLine("标题：${song.title}")
            appendLine("艺术家：${song.artist}")
            if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
            appendLine("时长：${com.rainw.mizu.desktop.data.formatDuration(song.durationMs)}")
            appendLine("来源：$platform 网络歌曲（${song.onlineId}）")
            appendLine(
                if (song.formatInfo.isNotBlank()) "格式：${song.formatInfo}"
                else "格式：播放时按实际音源读取"
            )
            appendLine("歌词来源：联网歌词（${infoLyricSourceLabel(lyricSourcePref)}）")
            append("播放次数：$playCount 次")
        }
    }
    val file = File(song.filePath)
    val tag = runCatching { TagReader.read(file) }.getOrNull()
    val sizeText = runCatching {
        val length = file.length()
        when {
            length >= 1024 * 1024 -> String.format("%.2f MB", length / 1024.0 / 1024.0)
            length >= 1024 -> String.format("%.1f KB", length / 1024.0)
            else -> "$length B"
        }
    }.getOrDefault("-")
    val format = song.formatInfo.ifBlank {
        if (tag != null) {
            com.rainw.mizu.desktop.data.formatAudioInfo(
                com.rainw.mizu.desktop.data.codecOf(file.name),
                tag.sampleRate,
                tag.bitrate
            )
        } else {
            ""
        }
    }
    val lrc = File(song.filePath.substringBeforeLast('.', song.filePath) + ".lrc")
    val lyricSource = when {
        lrc.isFile -> "外挂 LRC 文件"
        !tag?.lyrics.isNullOrBlank() -> "内嵌歌词"
        com.rainw.mizu.desktop.data.OnlineMatchStore.get(song.key) != null ->
            "联网歌词（${infoLyricSourceLabel(lyricSourcePref)}）"
        else -> "无"
    }
    val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
    return buildString {
        appendLine("标题：${song.title}")
        appendLine("艺术家：${song.artist}")
        if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
        appendLine("时长：${com.rainw.mizu.desktop.data.formatDuration(song.durationMs)}")
        if (format.isNotBlank()) appendLine("格式：$format")
        if (tag != null && (tag.sampleRate > 0 || tag.bitrate > 0)) {
            val parts = ArrayList<String>()
            if (tag.sampleRate > 0) parts += "${tag.sampleRate} Hz"
            if (tag.bitrate > 0) parts += "${tag.bitrate / 1000} kbps"
            appendLine("音频参数：${parts.joinToString(" · ")}")
        }
        appendLine("歌词来源：$lyricSource")
        appendLine("大小：$sizeText")
        if (file.isFile) {
            runCatching { appendLine("修改时间：${dateFormat.format(java.util.Date(file.lastModified()))}") }
        }
        if (song.addedAtMs > 0L) {
            appendLine("添加时间：${dateFormat.format(java.util.Date(song.addedAtMs))}")
        }
        appendLine("路径：${song.filePath}")
        append("播放次数：$playCount 次")
    }
}
