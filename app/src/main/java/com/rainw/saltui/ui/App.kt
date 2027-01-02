package com.rainw.saltui.ui

import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.moriafly.salt.ui.SaltConfigs
import com.moriafly.salt.ui.SaltDynamicColors
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.darkSaltColors
import com.moriafly.salt.ui.dialog.BottomSheetDialog
import com.moriafly.salt.ui.lightSaltColors
import com.rainw.saltui.data.AccentColor
import com.rainw.saltui.data.DedupeReport
import com.rainw.saltui.data.DeleteReport
import com.rainw.saltui.data.FuriganaEngine
import com.rainw.saltui.data.FuriganaOverrides
import com.rainw.saltui.data.InterconnectManager
import com.rainw.saltui.data.InterconnectMode
import com.rainw.saltui.data.LinkState
import com.rainw.saltui.data.LocalBindings
import com.rainw.saltui.data.BoundPeer
import com.rainw.saltui.data.Lyrics
import com.rainw.saltui.data.LyricsEditor
import com.rainw.saltui.data.OnlineMusic
import com.rainw.saltui.data.OverlayPermission
import com.rainw.saltui.data.OnlineSong
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.MediaFolderStore
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.NeteaseApi
import com.rainw.saltui.data.NeteaseHeartbeat
import com.rainw.saltui.data.NeteasePlaylists
import com.rainw.saltui.data.NeteaseSession
import com.rainw.saltui.data.NeteaseSheet
import com.rainw.saltui.data.NeteaseTogetherSession
import com.rainw.saltui.data.OnlineDownloader
import com.rainw.saltui.data.OnlineMatcher
import com.rainw.saltui.data.OnlineMatchStore
import com.rainw.saltui.data.OnlineShareLink
import com.rainw.saltui.data.RemoteConnectLink
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.NeteaseShareLink
import com.rainw.saltui.data.ArtistSongs
import com.rainw.saltui.data.PlayHistoryStore
import com.rainw.saltui.data.SidebarKeyStore
import com.rainw.saltui.data.SignatureStore
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.SongShare
import com.rainw.saltui.data.rememberLibraryState
import com.rainw.saltui.data.rememberLyricOverlaySettings
import com.rainw.saltui.data.rememberProgressBarSettings
import com.rainw.saltui.data.rememberPlaylistStore
import com.rainw.saltui.data.rememberSortSettings
import com.rainw.saltui.data.sortSongs
import com.rainw.saltui.data.rememberUpdateManager
import com.rainw.saltui.ui.pages.AboutPage
import com.rainw.saltui.ui.pages.ArtistChoiceDialog
import com.rainw.saltui.ui.pages.ArtistPage
import com.rainw.saltui.ui.pages.CommentPage
import com.rainw.saltui.ui.pages.resolveCommentMatchedSong
import com.rainw.saltui.ui.pages.CreatePlaylistDialog
import com.rainw.saltui.ui.pages.ConfirmDialog
import com.rainw.saltui.ui.pages.FuriganaEditorDialog
import com.rainw.saltui.ui.pages.HistoryPage
import com.rainw.saltui.ui.pages.InterconnectPage
import com.rainw.saltui.ui.pages.InterconnectRoute
import com.rainw.saltui.ui.pages.LibraryPage
import com.rainw.saltui.ui.pages.MatchFailedPage
import com.rainw.saltui.ui.pages.NeteaseImportDialog
import com.rainw.saltui.ui.pages.PlaylistDetailPage
import com.rainw.saltui.ui.pages.PlaylistRow
import com.rainw.saltui.ui.pages.PlaylistsPage
import com.rainw.saltui.ui.pages.RankingPage
import com.rainw.saltui.ui.pages.SettingsPage
import com.rainw.saltui.ui.pages.SettingsSub
import com.rainw.saltui.ui.pages.TextInputDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class SaltPage(val label: String, val glyph: Glyph) {
    Library("媒体库", Glyph.Note),
    Playlists("歌单", Glyph.LibraryMusic),
    Ranking("排行榜", Glyph.Chart),
    History("历史", Glyph.History),
    Interconnect("互联", Glyph.Wifi),
    Settings("设置", Glyph.Settings),
    About("关于", Glyph.Info)
}

/** 整页切换用的状态：页面 + 当前打开的歌单 / 设置子页 + 是否为返回操作 */
private data class PageState(
    val page: SaltPage,
    val playlistId: String?,
    val neteaseSheetId: Long?,
    val settingsSub: String?,
    val artist: String?,
    val backward: Boolean,
    // 匹配失败的歌曲临时页
    val matchFailed: Boolean = false,
    // 评论区临时页
    val comment: Boolean = false,
    // 互联子页面与已绑定设备（驱动互联页内部切换动画）
    val interconnectRoute: String = InterconnectRoute.Home.name,
    val interconnectPeer: BoundPeer? = null
)

/** 当前状态是否停在某个页面内部子页/浮层上 */
private fun PageState.hasSubPage(): Boolean =
    playlistId != null ||
        neteaseSheetId != null ||
        settingsSub != null ||
        artist != null ||
        matchFailed ||
        comment ||
        interconnectRoute != InterconnectRoute.Home.name

/** 歌曲操作菜单的来源：列表 / 底栏横三点 / 播放页横三点 */
private enum class ActionSource { List, BottomBar, Player }

/** 网易云歌单详情的居中提示：加载中 / 出错 / 空歌单 */
@Composable
private fun NeteaseSheetHint(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            style = SaltTheme.textStyles.sub
        )
    }
}

/** 加入歌单菜单里的灰色提示文字 */
@Composable
private fun PickerHint(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
        color = SaltTheme.colors.subText,
        fontSize = 14.sp
    )
}

/** 歌曲操作菜单：playlistId 不为空表示从歌单里打开；searchResult 表示联网搜索结果 */
private data class SongActionTarget(
    val song: Song,
    val queue: List<Song>,
    val playlistId: String?,
    val searchResult: Boolean = false,
    val source: ActionSource = ActionSource.List,
    // 从网络歌单详情打开时的歌单 id（用于「移出此歌单」）
    val neteaseSheetId: Long? = null
)

/** 下载完成后在刷新过的媒体库里找到刚生成的本地歌曲，用于恢复来源绑定 */
private fun findDownloadedLocalSong(
    localSongs: List<Song>,
    source: Song,
    createdUri: Uri,
    target: MediaFolderStore.DownloadTarget
): Song? {
    val local = localSongs.filter { it.onlineId == null && it.ownerId == null }
    if (target.tree == null) {
        val mediaId = runCatching { ContentUris.parseId(createdUri) }.getOrNull()
        if (mediaId != null && mediaId > 0L) {
            local.firstOrNull { it.id == mediaId && it.uri.isEmpty() }?.let { return it }
        }
    } else {
        val path = MediaFolderStore.filePathOf(createdUri)
        if (!path.isNullOrBlank()) {
            val expected = Uri.fromFile(File(path)).toString()
            local.firstOrNull { it.uri == expected }?.let { return it }
        }
    }
    // 兜底按内嵌标签写入的标题与歌手匹配，取最新的一首
    return local
        .filter { it.title == source.title && it.artist == source.artist }
        .maxByOrNull { it.addedAtMs }
}

/** 这首歌有没有会被自动标注假名的歌词行：有译文且原文含汉字 */
private fun hasFuriganaLines(lyrics: Lyrics?): Boolean =
    lyrics != null && lyrics.lines.any {
        !it.translation.isNullOrBlank() && FuriganaEngine.hasKanji(it.text)
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun App() {
    // 跟随系统深浅色；手动切换后改为自定义
    val systemDark = isSystemInDarkTheme()
    var followSystem by rememberSaveable { mutableStateOf(true) }
    var darkPref by rememberSaveable { mutableStateOf(systemDark) }
    val isDark = if (followSystem) systemDark else darkPref

    val context = LocalContext.current
    remember(context) { AccentColor.init(context) }
    val accentArgb = AccentColor.argb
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

    SaltTheme(
        configs = SaltConfigs.default(isDarkTheme = isDark),
        dynamicColors = SaltDynamicColors(
            light = lightColors,
            dark = darkColors
        )
    ) {
        // 联网音源插件只需要一次应用级 Context（assets 里的 JS 在后台线程懒加载）
        remember(context) { OnlineMusic.init(context) }
        // 调试浮窗开关：从本地配置读回一次
        remember(context) { DebugFlags.init(context) }
        // 悬浮窗权限兜底状态（是否已跳转过权限页 / 是否手动信任）
        remember(context) { OverlayPermission.init(context) }
        // 自定义侧栏按键：读回本地配置并补齐新版本新增的页面
        remember(context) {
            SidebarKeyStore.init(context)
            SidebarKeyStore.normalize(SaltPage.entries.map { it.name })
        }
        val library = rememberLibraryState()
        val player = remember(context) { PlayerController(context) }
        val interconnect = remember(context) { InterconnectManager(context, player) }
        val togetherSession = remember(context) {
            NeteaseTogetherSession(context, player) { library.songs }
        }
        val overlaySettings = rememberLyricOverlaySettings()
        val progressSettings = rememberProgressBarSettings()
        val update = rememberUpdateManager()
        // 侧栏签名：构建号上方的一行自定义文字
        var signature by rememberSaveable { mutableStateOf(SignatureStore.get(context)) }
        // 网易云账号 Cookie：网页登录成功后写入，检测到登录失效时自动清空
        var neteaseCookie by rememberSaveable { mutableStateOf(NeteaseAccountStore.cookie(context)) }
        LaunchedEffect(NeteaseSession.revision) {
            neteaseCookie = NeteaseAccountStore.cookie(context)
        }
        // 心动模式续拉：用当前播放歌曲作种子，并排除队列里已有的歌
        DisposableEffect(player) {
            player.heartbeatRefill = {
                NeteaseHeartbeat.fetch(
                    context = context,
                    seed = player.current,
                    excludeKeys = player.queue.map { it.key }.toSet()
                )
            }
            onDispose { player.heartbeatRefill = null }
        }

        // 连续添加模式：开启后点加号按点击顺序依次插到队列（A、B、1、2、3、C），点歌曲整行也改为加入队列
        var continuousAdd by remember { mutableStateOf(false) }
        val toggleContinuousAdd: () -> Unit = { continuousAdd = !continuousAdd }
        // 列表项「+」：把歌曲设为下一首播放（连续添加模式下按点击顺序接在上次添加之后）并给出提示
        val playNextWithToast: (Song) -> Unit = { song ->
            player.addNext(song, continuous = continuousAdd)
            Toast.makeText(
                context,
                if (continuousAdd) "已连续加入播放队列" else "已设置为下一首播放",
                Toast.LENGTH_SHORT
            ).show()
        }
        // 连续添加模式下点歌曲整行：不播放，直接按连续添加顺序加入播放队列
        val continuousAddSong: (Song) -> Unit = { song ->
            player.addNext(song, continuous = true)
            Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
        }

        // 是否在前台：退到后台时即使播放页展开，悬浮窗也要显示出来
        var inForeground by remember { mutableStateOf(true) }
        DisposableEffect(context) {
            val activity = context as? ComponentActivity
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        inForeground = true
                        // 回到前台时智能尝试连接“我的设备”
                        interconnect.onAppForeground()
                    }
                    Lifecycle.Event.ON_STOP -> inForeground = false
                    // 从「安装未知应用」授权页返回后接着装
                    Lifecycle.Event.ON_RESUME -> update.retryPendingInstall()
                    else -> Unit
                }
            }
            activity?.lifecycle?.addObserver(observer)
            onDispose { activity?.lifecycle?.removeObserver(observer) }
        }

        DisposableEffect(player) {
            onDispose { player.release() }
        }
        DisposableEffect(interconnect) {
            onDispose { interconnect.release() }
        }
        DisposableEffect(togetherSession) {
            onDispose { togetherSession.release() }
        }
        // 登录网易云后尝试接回仍在一听房间里的会话，离开一起听页也能继续同步
        LaunchedEffect(neteaseCookie) {
            if (neteaseCookie.isNotBlank()) {
                togetherSession.refreshStatus()
            } else {
                // 退出 / 失效后心动模式也无法继续拉取推荐
                player.useHeartbeatMode(false)
            }
        }

        // 位置轮询放在后台线程，不依赖界面帧调度，退到后台也能继续推进
        LaunchedEffect(player.isPlaying) {
            if (!player.isPlaying) return@LaunchedEffect
            withContext(Dispatchers.Default) {
                while (isActive) {
                    player.syncPosition()
                    // 正常播放时每秒刷新一次进度，减少重绘
                    delay(1000)
                }
            }
        }

        // 歌词单独用高频时钟驱动（80ms），切行不会慢半拍
        LaunchedEffect(player.isPlaying) {
            if (!player.isPlaying) return@LaunchedEffect
            withContext(Dispatchers.Default) {
                while (isActive) {
                    player.syncLyricPosition()
                    delay(80)
                }
            }
        }

        // 媒体库就绪后恢复上次播放的队列、歌曲与进度（暂停状态）；联网歌曲不主动联网，点播放时才解析
        LaunchedEffect(library.songs) {
            player.restore(library.songs)
        }

        // 打开软件时自动检查一次更新（开关关闭时不做任何请求）
        LaunchedEffect(Unit) {
            if (update.autoCheck) update.check(manual = false)
        }

        // 检查结果的一次性提示
        LaunchedEffect(update.toast) {
            val message = update.toast ?: return@LaunchedEffect
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            update.toast = null
        }

        var pageName by rememberSaveable { mutableStateOf(SaltPage.Library.name) }
        // 版本升级后旧页面名可能已不存在（如「最近播放」被移除），回退到媒体库
        val current = SaltPage.entries.firstOrNull { it.name == pageName } ?: SaltPage.Library
        var interconnectRouteName by rememberSaveable { mutableStateOf(InterconnectRoute.Home.name) }
        val interconnectRoute = InterconnectRoute.entries.firstOrNull {
            it.name == interconnectRouteName
        } ?: InterconnectRoute.Home
        // 停在互联页时才能被局域网内其他设备发现；搜索页才主动搜索
        LaunchedEffect(current, interconnectRoute, interconnect, interconnect.boundPeer, interconnect.linkState) {
            val onPage = current == SaltPage.Interconnect
            if (onPage) interconnect.clearStaleBindingIfDisconnected()
            interconnect.setDiscoverable(onPage)
            if (onPage && interconnectRoute == InterconnectRoute.Search &&
                interconnect.boundPeer == null
            ) {
                interconnect.startSearching()
            } else {
                interconnect.stopSearching()
                if (interconnectRoute != InterconnectRoute.Search) {
                    interconnect.cancelOutgoingPair()
                }
            }
            if (!onPage || interconnectRoute != InterconnectRoute.Remote) {
                interconnect.cancelPendingRemoteConnect()
            }
        }
        // 曾真正连接成功；之后断开（手动解绑或掉线）时强制回到选择模式首页，避免停留在旧子页
        var interconnectWasConnected by remember { mutableStateOf(false) }
        LaunchedEffect(interconnect.boundPeer, interconnect.linkState) {
            val connected = interconnect.boundPeer != null &&
                interconnect.linkState == LinkState.Connected
            if (connected) {
                interconnectWasConnected = true
                if (interconnectRouteName != InterconnectRoute.Home.name) {
                    interconnectRouteName = InterconnectRoute.Home.name
                }
            } else if (interconnectWasConnected) {
                interconnectWasConnected = false
                interconnectRouteName = InterconnectRoute.Home.name
            } else if (interconnect.boundPeer == null &&
                interconnectRouteName != InterconnectRoute.Home.name &&
                interconnectRouteName != InterconnectRoute.Search.name &&
                interconnectRouteName != InterconnectRoute.Waiting.name &&
                interconnectRouteName != InterconnectRoute.Remote.name
            ) {
                interconnectRouteName = InterconnectRoute.Home.name
            }
        }
        var searchOpen by rememberSaveable { mutableStateOf(false) }
        // 联网搜索页：从搜索页里的「前往联网搜索」进入
        var onlineSearchOpen by rememberSaveable { mutableStateOf(false) }
        // 跳到联网搜索时带过去的关键词：空表示只打开页面
        var onlineSearchQuery by rememberSaveable { mutableStateOf("") }
        // 是否由「默认使用联网搜索」直接进入：此时返回应退回原页面，而不是残留一个空的本地搜索页
        var searchOpenedDirectly by remember { mutableStateOf(false) }
        var playerPage by rememberSaveable { mutableStateOf(0) }
        var metrics by remember { mutableStateOf(MiniMetrics()) }
        val progress = remember { Animatable(0f) }
        // 是否处于收起过程：用于让底栏区域在收起动画中仍能点击/上扫打断
        var closing by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        // 自定义歌词版本变化（本机保存 / 互联同步收到）时刷新当前歌曲歌词；
        // 只响应内容版本变化，首次进入不做无谓刷新
        var lastLyricsVersion by remember { mutableStateOf(FuriganaOverrides.version) }
        LaunchedEffect(FuriganaOverrides.version) {
            val v = FuriganaOverrides.version
            if (v == lastLyricsVersion) return@LaunchedEffect
            lastLyricsVersion = v
            val cur = player.current ?: return@LaunchedEffect
            player.refreshLyrics(cur)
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
        // 自定义侧栏按键：只保留未隐藏、未收起的普通按键显示在侧栏
        val sidebarKeyConfig = SidebarKeyStore.config
        val sidebarPages = remember { SaltPage.entries.associateBy { it.name } }
        val entries = remember(sidebarKeyConfig) {
            sidebarKeyConfig.order
                .filter { it != SidebarKeyStore.MoreId }
                .mapNotNull { id ->
                    val page = sidebarPages[id] ?: return@mapNotNull null
                    if (sidebarKeyConfig.isHidden(id) || sidebarKeyConfig.isCollapsed(id)) {
                        return@mapNotNull null
                    }
                    NavEntry(
                        label = sidebarKeyConfig.labelOf(id, page.label),
                        glyph = page.glyph,
                        id = id
                    )
                }
        }
        val collapsedEntries = remember(sidebarKeyConfig) {
            sidebarKeyConfig.order
                .filter { it != SidebarKeyStore.MoreId }
                .mapNotNull { id ->
                    val page = sidebarPages[id] ?: return@mapNotNull null
                    if (sidebarKeyConfig.isHidden(id) || !sidebarKeyConfig.isCollapsed(id)) {
                        return@mapNotNull null
                    }
                    NavEntry(
                        label = sidebarKeyConfig.labelOf(id, page.label),
                        glyph = page.glyph,
                        id = id
                    )
                }
        }
        val moreEntry = remember(sidebarKeyConfig, collapsedEntries) {
            if (collapsedEntries.isEmpty() ||
                sidebarKeyConfig.isHidden(SidebarKeyStore.MoreId)
            ) {
                null
            } else {
                NavEntry(
                    label = sidebarKeyConfig.labelOf(SidebarKeyStore.MoreId, "更多"),
                    glyph = Glyph.More,
                    id = SidebarKeyStore.MoreId
                )
            }
        }

        val sortSettings = rememberSortSettings()
        val playlists = rememberPlaylistStore()
        // 安卓端整库同步只做发送端：歌单与曲库数据源在这里注入互联管理器
        interconnect.syncPlaylistsProvider = {
            playlists.playlists.map { playlist -> playlist to playlists.songsOf(playlist, library.songs) }
        }
        interconnect.syncLibrarySongsProvider = { library.songs }
        // 整页切换方向：false 为前进（新页面从右往左滑入），true 为返回（从左往右）
        var navBackward by remember { mutableStateOf(false) }
        // 扫描远程连接二维码后打开本应用：跳到远程连接页并预填连接码，不自动发起连接
        val pendingRemoteCode = RemoteConnectLink.pendingCode
        LaunchedEffect(pendingRemoteCode) {
            if (pendingRemoteCode == null) return@LaunchedEffect
            val code = RemoteConnectLink.consumePending() ?: return@LaunchedEffect
            if (interconnect.boundPeer == null) {
                navBackward = false
                interconnectRouteName = InterconnectRoute.Remote.name
                pageName = SaltPage.Interconnect.name
                interconnect.prefillRemoteCode(code)
                Toast.makeText(context, "已填入连接码", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "请先解除当前互联", Toast.LENGTH_SHORT).show()
            }
        }
        // 打开的歌单（歌单页内部二级页面）：空表示停留在歌单列表
        var openedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
        // 艺术家页：当前查看的歌手名；多人合作时先弹选择弹窗
        var artistName by rememberSaveable { mutableStateOf<String?>(null) }
        var artistChoices by remember { mutableStateOf<List<String>?>(null) }
        val openedPlaylist = playlists.playlists.firstOrNull { it.id == openedPlaylistId }
        val openedPlaylistSongs = remember(openedPlaylist, library.songs) {
            openedPlaylist?.let { playlists.songsOf(it, library.songs) } ?: emptyList()
        }
        // 歌单列表顶部标签：是否停在「网易云」页，记忆在本地偏好里
        var playlistTabNetease by remember {
            mutableStateOf(OnlinePrefs.playlistTabNetease(context))
        }
        // 打开的网易云歌单（只读查看）：歌曲由接口现场拉取
        var openedNeteaseSheet by remember { mutableStateOf<NeteaseSheet?>(null) }
        var neteaseSheetSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
        var neteaseSheetLoading by remember { mutableStateOf(false) }
        var neteaseSheetError by remember { mutableStateOf<String?>(null) }
        val openNeteaseSheet: (NeteaseSheet) -> Unit = { sheet ->
            openedPlaylistId = null
            // 进入二级页面统一算前进：不清掉上一次返回留下的方向，动画会反着播
            navBackward = false
            openedNeteaseSheet = sheet
            neteaseSheetSongs = emptyList()
            neteaseSheetError = null
            neteaseSheetLoading = true
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) { NeteaseApi.sheetSongs(context, sheet.id) }
                }
                neteaseSheetLoading = false
                result
                    .onSuccess { neteaseSheetSongs = it }
                    .onFailure { neteaseSheetError = it.message ?: "读取歌单失败" }
            }
        }
        // 重新读取当前打开的网络歌单（移除歌曲后刷新列表）
        val reloadNeteaseSheet: () -> Unit = {
            val sheet = openedNeteaseSheet
            if (sheet != null) {
                neteaseSheetError = null
                neteaseSheetLoading = true
                scope.launch {
                    val result = runCatching {
                        withContext(Dispatchers.IO) { NeteaseApi.sheetSongs(context, sheet.id) }
                    }
                    neteaseSheetLoading = false
                    result
                        .onSuccess { neteaseSheetSongs = it }
                        .onFailure { neteaseSheetError = it.message ?: "读取歌单失败" }
                }
            }
        }
        // 播放记录：最近 300 首，随播放实时更新
        remember(context) { PlayHistoryStore.ensureLoaded(context) }
        val historySongs = remember(PlayHistoryStore.entries, library.songs) {
            PlayHistoryStore.resolve(library.songs)
        }
        // 统计裁剪：媒体库歌曲永久保留，非媒体库歌曲只保留在最近播放记录里的那些
        LaunchedEffect(library.songs, PlayHistoryStore.entries, OnlineMatchStore.version) {
            val store = interconnect.stats
            val keep = HashSet<String>()
            library.songs.forEach { keep += store.statKey(it) }
            PlayHistoryStore.entries.forEach { entry ->
                keep += store.statKeyFromRaw(entry.key, entry.online)
            }
            store.prune(keep)
        }
        // 去除重复歌曲：扫描出结果后弹出确认框
        var dedupeReport by remember { mutableStateOf<DedupeReport?>(null) }
        // 删除时 MediaStore 里别人的文件必须由系统弹窗确认，删完再刷新一次
        val mediaDeleteLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                scope.launch { library.reload() }
            }
        }
        // 网络歌曲绑定本地文件：系统文件选择器选完后记录 uri（并申请持久读权限）
        var pendingBindSong by remember { mutableStateOf<Song?>(null) }
        val bindingPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument()
        ) { uri ->
            val song = pendingBindSong
            pendingBindSong = null
            if (uri != null && song != null) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                LocalBindings.bind(context, LocalBindings.keyOf(song), uri.toString())
                Toast.makeText(context, "已绑定本地文件", Toast.LENGTH_SHORT).show()
            }
        }
        val requestSystemDelete: (List<Uri>) -> Unit = { uris ->
            if (uris.isNotEmpty()) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    Toast.makeText(context, "系统版本过低，无法批量删除", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching {
                        val pending = MediaStore.createDeleteRequest(context.contentResolver, uris)
                        mediaDeleteLauncher.launch(
                            IntentSenderRequest.Builder(pending.intentSender).build()
                        )
                    }.onFailure {
                        Toast.makeText(
                            context,
                            "删除失败：${it.message.orEmpty()}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
        // 删除完成后顺手清掉歌单里失效的本地 key，并按结果给提示
        val afterDelete: (DeleteReport) -> Unit = { report ->
            playlists.pruneMissing(library.songs.map { it.key }.toSet())
            requestSystemDelete(report.systemConfirm)
            if (report.deletedFiles > 0) {
                Toast.makeText(context, "已删除 ${report.deletedFiles} 首", Toast.LENGTH_SHORT)
                    .show()
            }
            if (report.failedFiles > 0) {
                Toast.makeText(context, "${report.failedFiles} 首删除失败", Toast.LENGTH_SHORT)
                    .show()
            }
        }
        // 调试入口：先扫一遍重复，有结果再弹确认
        val openDedupe: () -> Unit = {
            scope.launch {
                val report = withContext(Dispatchers.IO) { library.findDuplicates() }
                if (report.isEmpty) {
                    Toast.makeText(context, "没有发现重复歌曲", Toast.LENGTH_SHORT).show()
                } else {
                    dedupeReport = report
                }
            }
        }
        // 媒体库刷新：重扫白名单目录并清掉歌单里失效的本地 key
        val refreshLibrary: () -> Unit = {
            scope.launch {
                library.reload()
                playlists.pruneMissing(library.songs.map { it.key }.toSet())
                Toast.makeText(context, "媒体库已刷新", Toast.LENGTH_SHORT).show()
            }
        }
        // 设置页子页面（悬浮窗歌词 / 歌词样式）：空表示停留在设置列表
        var settingsSubName by rememberSaveable { mutableStateOf<String?>(null) }
        val settingsSubPage = settingsSubName?.let {
            SettingsSub.entries.firstOrNull { sub -> sub.name == it }
        }
        // 多选模式与选中集合
        var selectionMode by remember { mutableStateOf(false) }
        var selectedKeys by remember { mutableStateOf(setOf<String>()) }
        // 添加到歌单：待加入的歌曲（多选操作栏或单曲「添加到歌单」都会填这里）
        var pickerSongs by remember { mutableStateOf<List<Song>?>(null) }
        var deleteConfirmOpen by remember { mutableStateOf(false) }
        // 单曲操作菜单：当前打开的那一首（含来源歌单，用于「移除」）
        var actionTarget by remember { mutableStateOf<SongActionTarget?>(null) }
        // 单曲删除的二次确认
        var pendingDeleteSong by remember { mutableStateOf<Song?>(null) }
        var playInfoMessage by remember { mutableStateOf<String?>(null) }
        var playInfoSong by remember { mutableStateOf<Song?>(null) }
        // 联网歌曲的分享弹窗：分享媒体文件 / 复制分享链接
        var shareDialogSong by remember { mutableStateOf<Song?>(null) }
        // 绑定过网易云数据的本地歌曲分享弹窗：分享媒体文件 / 复制网易云链接
        var localShareDialogSong by remember { mutableStateOf<Song?>(null) }
        // 假名编辑：当前正在编辑标注的那首歌
        var furiganaSong by remember { mutableStateOf<Song?>(null) }
        // 联网歌曲下载：多个目录时先选目录
        var downloadSong by remember { mutableStateOf<Song?>(null) }
        var downloadTargets by remember {
            mutableStateOf<List<MediaFolderStore.DownloadTarget>>(emptyList())
        }
        // 绑定网络歌单：正在绑定哪个歌单（不为空时显示选择弹窗）
        var bindSheetPlaylistId by remember { mutableStateOf<String?>(null) }
        // 匹配网络歌曲：进度、失败数量、选择匹配方式与输入链接的临时状态
        var matchProgress by remember { mutableStateOf<MatchProgress?>(null) }
        var matchResultFailures by remember { mutableStateOf<Int?>(null) }
        var matchMenuSong by remember { mutableStateOf<Song?>(null) }
        var matchLinkSong by remember { mutableStateOf<Song?>(null) }
        var matchFailedSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
        var matchFailedOpen by remember { mutableStateOf(false) }
        // 评论区页：当前歌曲与是否打开
        var commentOpen by remember { mutableStateOf(false) }
        var commentSong by remember { mutableStateOf<Song?>(null) }
        // 评论区各平台抓取评论时实际选中的歌曲（wy / tx），供标题栏三点菜单查看
        var commentMatchedSongs by remember { mutableStateOf<Map<String, OnlineSong>>(emptyMap()) }
        var commentMenuOpen by remember { mutableStateOf(false) }
        // 匹配失败页右上角导出键：是否弹保存为歌单的确认弹窗
        var saveFailedPlaylistOpen by remember { mutableStateOf(false) }
        val exitSelection: () -> Unit = {
            selectionMode = false
            selectedKeys = emptySet()
        }
        // 多选的对象跟随页面：媒体库 / 歌单详情 / 网络歌单 / 播放记录分别取各自的歌曲
        val selectedSongs = when {
            current == SaltPage.Playlists && openedPlaylist != null ->
                openedPlaylistSongs.filter { it.key in selectedKeys }

            current == SaltPage.Playlists && openedNeteaseSheet != null ->
                neteaseSheetSongs.filter { it.key in selectedKeys }

            current == SaltPage.History ->
                historySongs.filter { it.key in selectedKeys }

            current == SaltPage.Playlists || current == SaltPage.Ranking ||
                current == SaltPage.Interconnect ||
                current == SaltPage.Settings || current == SaltPage.About -> emptyList()

            else -> library.songs.filter { it.key in selectedKeys }
        }
        // 自动匹配选中的本地歌曲；匹配期间弹进度弹窗，结束后有失败再弹结果弹窗
        val startAutoMatch: (List<Song>) -> Unit = { list ->
            val targets = list.filter { it.onlineId == null }
            if (targets.isEmpty()) {
                Toast.makeText(context, "选中的歌曲里没有本地歌曲", Toast.LENGTH_SHORT).show()
            } else {
                matchProgress = MatchProgress(0, targets.size)
                scope.launch {
                    val failed = runCatching {
                        OnlineMatcher.matchAll(context, targets) { done, total ->
                            matchProgress = MatchProgress(done, total)
                        }
                    }.getOrElse { targets }
                    matchProgress = null
                    if (failed.isEmpty()) {
                        Toast.makeText(context, "已全部匹配成功", Toast.LENGTH_SHORT).show()
                    } else {
                        matchFailedSongs = failed
                        matchResultFailures = failed.size
                    }
                }
            }
        }
        // 同步网络歌单：用最新的网络内容整体替换歌单里的联网歌曲，本地歌曲不动
        val syncOnlineSheet: (String, String) -> Unit = { playlistId, sheetId ->
            Toast.makeText(context, "正在同步网络歌曲…", Toast.LENGTH_SHORT).show()
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) { OnlineMusic.entireSheet(sheetId) }
                }
                result
                    .onSuccess { (_, songs) ->
                        val converted = songs.map { it.toSong() }
                        // 歌单里的歌一定在媒体库里：同步进来的也补进媒体库，并记下来源绑定
                        OnlineMatchStore.rememberSources(context, converted)
                        converted.forEach { library.addOnlineSong(it) }
                        playlists.replaceOnlineSongs(playlistId, converted)
                        Toast.makeText(
                            context,
                            "已同步网络歌曲，共 ${songs.size} 首",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            "同步失败：${it.message ?: "未知错误"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }
        val downloadTo: (Song, MediaFolderStore.DownloadTarget) -> Unit = { song, target ->
            scope.launch {
                val outcome = runCatching { OnlineDownloader.download(context, song, target) }
                outcome
                    .onSuccess { createdUri ->
                        // 下载前记下来源（歌单里的在线条目移除后原对象还在）
                        val sourceOnline = OnlineMatchStore.onlineSongOf(song)
                        // 已经下载成本地文件：媒体库里同一首的联网条目要移除，避免出现两条
                        library.removeOnlineSong(song.key)
                        library.reload()
                        // 自动把新下载的本地歌曲绑定回原来的网络来源
                        if (sourceOnline != null) {
                            val downloaded = findDownloadedLocalSong(
                                library.localSongs, song, createdUri, target
                            )
                            if (downloaded != null) {
                                OnlineMatchStore.put(context, downloaded.key, sourceOnline)
                            }
                        }
                        Toast.makeText(context, "已下载到 ${target.label}", Toast.LENGTH_SHORT)
                            .show()
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            "下载失败：${it.message ?: "未知错误"}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
        }
        // 一个下载目录就直接下，多个目录先弹菜单选
        val requestDownload: (Song) -> Unit = { song ->
            val targets = MediaFolderStore.downloadTargets(context)
            when {
                targets.isEmpty() -> Toast.makeText(
                    context,
                    "请先在设置里添加媒体文件夹",
                    Toast.LENGTH_SHORT
                ).show()

                targets.size == 1 -> downloadTo(song, targets.first())
                else -> {
                    downloadTargets = targets
                    downloadSong = song
                }
            }
        }

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(SaltTheme.colors.background)
        ) {
            val screenHeightPx = constraints.maxHeight.toFloat()
            // 拖动期间累积的目标顶边（-1 表示尚未开始拖动）
            var dragTop by remember { mutableFloatStateOf(-1f) }

            val openPlayer: (Int) -> Unit = { target ->
                if (player.current != null) {
                    playerPage = target
                    closing = false
                    dragTop = -1f
                    scope.launch {
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = 1320,
                                // 起步更快、收尾保持缓慢
                                easing = CubicBezierEasing(0.08f, 0.72f, 0.22f, 1f)
                            )
                        )
                    }
                }
            }
            val closePlayer: () -> Unit = {
                closing = true
                dragTop = -1f
                scope.launch {
                    progress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = 720,
                            // 一按下就立刻有反馈，收尾仍偏缓
                            easing = CubicBezierEasing(0.15f, 0.55f, 0.25f, 1f)
                        )
                    )
                }
            }
            // 外部进来的网易云分享链接：能解析出歌曲就直接播放并展开播放器，否则还给网易云
            val shareUri = NeteaseShareLink.pending
            LaunchedEffect(shareUri) {
                val uri = shareUri ?: return@LaunchedEffect
                NeteaseShareLink.pending = null
                runCatching { NeteaseShareLink.resolve(context, uri) }
                    .onSuccess { song ->
                        searchOpen = false
                        onlineSearchOpen = false
                        searchOpenedDirectly = false
                        player.play(song, listOf(song))
                        openPlayer(0)
                    }
                    .onFailure { error ->
                        Toast.makeText(
                            context,
                            "${error.message ?: "链接解析失败"}，已交给网易云打开",
                            Toast.LENGTH_SHORT
                        ).show()
                        NeteaseShareLink.openInNetease(context, uri)
                    }
            }
            // 拖动期间累积的目标顶边（-1 表示尚未开始拖动）。
            // 不能每次都从 progress 反算，否则同一帧里连续到达的位移会互相覆盖，表现为拖不动。
            val currentDragProgress: () -> Float = {
                val barTop = metrics.barTop
                if (dragTop >= 0f && barTop > 0f) {
                    val grow = ((barTop - dragTop) / barTop).coerceIn(0f, 1f)
                    (inverseSmoothstep(grow) * 0.90f).coerceIn(0f, 1f)
                } else {
                    progress.value
                }
            }
            // 按住拖动时 1:1 跟手：手指移动多少像素，面板顶边就移动多少像素。
            // 面板顶边 = barTop * (1 - smoothstep(0, 0.9, p))，所以先算目标顶边，再反推进度。
            val dragProgress: (Float) -> Unit = { delta ->
                val barTop = metrics.barTop
                if (barTop <= 0f) {
                    scope.launch {
                        progress.snapTo(
                            (progress.value - delta / screenHeightPx).coerceIn(0f, 1f)
                        )
                    }
                } else {
                    if (dragTop < 0f) {
                        dragTop = barTop * (1f - smoothstep(0f, 0.90f, progress.value))
                    }
                    // delta 向下为正：面板顶边跟着手指同向移动（上滑 delta<0，顶边上移）
                    dragTop = (dragTop + delta).coerceIn(0f, barTop)
                    val grow = ((barTop - dragTop) / barTop).coerceIn(0f, 1f)
                    val next = (inverseSmoothstep(grow) * 0.90f).coerceIn(0f, 1f)
                    scope.launch { progress.snapTo(next) }
                }
            }
            // 覆盖层与底栏的显示/隐藏共用同一个阈值，避免两者错开导致闪烁
            val overlayMounted = progress.value > 0.005f
            // 状态栏图标颜色跟随应用内深浅色主题；播放浮层展开后背景是深色，图标切回浅色
            val view = LocalView.current
            val lightStatusIcons = !isDark && !(overlayMounted && progress.value > 0.8f)
            SideEffect {
                val window = (context as? Activity)?.window
                if (window != null) {
                    WindowCompat.getInsetsController(window, view)
                        .isAppearanceLightStatusBars = lightStatusIcons
                }
            }
            // 侧栏展开进度：浮层要和页面内容同步右移，否则收起动画中的底栏会错位
            var drawerProgress by remember { mutableStateOf(0f) }
            val drawer = remember { DrawerController() }
            val drawerPx = with(LocalDensity.current) { SidebarPanelWidth.toPx() }
            val settleOpen: (Float) -> Unit = { velocity ->
                // 轻扫（速度）或已经滑出一段距离（进度）都直接完成过渡
                val now = currentDragProgress()
                val target = when {
                    velocity < -600f -> 1f
                    velocity > 600f -> 0f
                    now > 0.10f -> 1f
                    else -> 0f
                }
                closing = target <= 0f
                dragTop = -1f
                scope.launch {
                    progress.animateTo(
                        targetValue = target,
                        animationSpec = tween(
                            durationMillis = if (target > 0f) 1050 else 620,
                            easing = if (target > 0f) {
                                CubicBezierEasing(0.08f, 0.72f, 0.22f, 1f)
                            } else {
                                CubicBezierEasing(0.15f, 0.55f, 0.25f, 1f)
                            }
                        )
                    )
                }
            }
            val settleClose: (Float) -> Unit = { velocity ->
                val now = currentDragProgress()
                val target = when {
                    velocity > 600f -> 0f
                    velocity < -600f -> 1f
                    now < 0.90f -> 0f
                    else -> 1f
                }
                closing = target <= 0f
                dragTop = -1f
                scope.launch {
                    progress.animateTo(
                        targetValue = target,
                        animationSpec = tween(
                            durationMillis = if (target > 0f) 740 else 850,
                            easing = if (target > 0f) {
                                CubicBezierEasing(0.08f, 0.72f, 0.22f, 1f)
                            } else {
                                CubicBezierEasing(0.15f, 0.55f, 0.25f, 1f)
                            }
                        )
                    )
                }
            }

            // 非媒体库页面按返回：回到媒体库
            BackHandler(enabled = current != SaltPage.Library) {
                exitSelection()
                navBackward = true
                openedPlaylistId = null
                settingsSubName = null
                artistName = null
                pageName = SaltPage.Library.name
            }
            // 歌单详情按返回：先回到歌单列表
            BackHandler(enabled = current == SaltPage.Playlists && openedPlaylist != null) {
                navBackward = true
                openedPlaylistId = null
            }
            // 网易云歌单详情按返回：先回到歌单列表
            BackHandler(enabled = current == SaltPage.Playlists && openedNeteaseSheet != null) {
                navBackward = true
                openedNeteaseSheet = null
            }
            // 设置子页面按返回：许可详情回到许可列表，其余回到设置列表；
            // 开源许可列表是从关于页进入的，返回直接回关于页
            BackHandler(enabled = current == SaltPage.Settings && settingsSubPage != null) {
                navBackward = true
                when (settingsSubName) {
                    SettingsSub.LicenseDetail.name -> settingsSubName = SettingsSub.Licenses.name
                    SettingsSub.Licenses.name -> {
                        settingsSubName = null
                        pageName = SaltPage.About.name
                    }
                    else -> settingsSubName = null
                }
            }
            // 艺术家页按返回：回到进入前的页面
            BackHandler(enabled = artistName != null) {
                navBackward = true
                artistName = null
            }
            // 匹配失败的歌曲临时页按返回：回到进入前的页面
            BackHandler(enabled = matchFailedOpen) {
                navBackward = true
                matchFailedOpen = false
            }
            // 评论区按返回：回到进入前的页面
            BackHandler(enabled = commentOpen) {
                navBackward = true
                commentOpen = false
            }
            // 互联子页按返回：回到互联首页
            BackHandler(
                enabled = current == SaltPage.Interconnect &&
                    interconnectRoute != InterconnectRoute.Home
            ) {
                navBackward = true
                interconnectRouteName = InterconnectRoute.Home.name
            }
            // 多选模式：返回键先退出多选
            BackHandler(enabled = selectionMode) { exitSelection() }

            // 打开搜索：默认目录为空、且没有任何本地歌曲时，顺手打开「默认使用联网搜索」，
            // 因为这种情况下用户很可能不是纯本地播放器用户
            // 歌单详情 / 播放记录里的搜索只作用于当前列表：无视这个设置，直接进本地搜索
            val openSearch: () -> Unit = {
                val scoped = current == SaltPage.History ||
                    (current == SaltPage.Playlists && openedPlaylist != null)
                if (!scoped && library.folders.isEmpty() && library.localSongs.isEmpty()) {
                    OnlinePrefs.setDefaultOnlineSearch(context, true)
                }
                val direct = !scoped && OnlinePrefs.defaultOnlineSearch(context)
                searchOpenedDirectly = direct
                searchOpen = true
                // 从入口直接进来时没有关键词，避免沿用上一次的记忆
                onlineSearchQuery = ""
                onlineSearchOpen = direct
            }

            // 底栏右侧横三点：打开当前播放歌曲的操作菜单（底栏来源不带「立即播放」，换成「下一曲」）
            val openBarActions: () -> Unit = {
                val song = player.current
                if (song != null) {
                    actionTarget = SongActionTarget(
                        song = song,
                        queue = player.queue,
                        playlistId = null,
                        source = ActionSource.BottomBar
                    )
                }
            }
            // 播放页右下角横三点：同样不显示「立即播放」
            val openPlayerActions: () -> Unit = {
                val song = player.current
                if (song != null) {
                    actionTarget = SongActionTarget(
                        song = song,
                        queue = player.queue,
                        playlistId = null,
                        source = ActionSource.Player
                    )
                }
            }

            // 点击侧栏按键跳转：普通按键和“更多”菜单里的收起项共用
            val selectSidebarPage: (String) -> Unit = { pageId ->
                exitSelection()
                navBackward = false
                openedPlaylistId = null
                openedNeteaseSheet = null
                settingsSubName = null
                artistName = null
                matchFailedOpen = false
                commentOpen = false
                interconnectRouteName = InterconnectRoute.Home.name
                pageName = pageId
            }
            // 平板（≥600dp，侧栏常驻）沿用 Windows 侧栏切页的上下微移距离
            val isWideLayout = LocalConfiguration.current.screenWidthDp >= 600
            val sidebarShiftPx = with(LocalDensity.current) { 24.dp.roundToPx() }

            SidebarScaffold(
                title = when {
                    commentOpen -> "评论区"
                    matchFailedOpen -> "匹配失败的歌曲"
                    artistName != null -> artistName ?: ""
                    current == SaltPage.Interconnect -> interconnectRoute.title
                    current == SaltPage.Playlists && openedNeteaseSheet != null ->
                        openedNeteaseSheet?.name ?: ""
                    current == SaltPage.Playlists && openedPlaylist != null -> openedPlaylist.name
                    current == SaltPage.Settings && settingsSubPage != null -> settingsSubPage.title
                    else -> sidebarKeyConfig.labelOf(current.name, current.label)
                },
                entries = entries,
                selectedIndex = entries.indexOfFirst { it.id == current.name },
                onSelect = { index ->
                    entries.getOrNull(index)?.let { selectSidebarPage(it.id) }
                },
                moreEntry = moreEntry,
                moreEntries = collapsedEntries,
                onSelectMore = { index ->
                    collapsedEntries.getOrNull(index)?.let { selectSidebarPage(it.id) }
                },
                // 设置键被隐藏后，点“Mizu”标题或底部版本信息仍可进入设置
                onOpenSettings = if (sidebarKeyConfig.isHidden(SaltPage.Settings.name)) {
                    { selectSidebarPage(SaltPage.Settings.name) }
                } else {
                    null
                },
                // 设置子页面 / 艺术家页 / 匹配失败页：顶栏左侧换成返回键
                onBack = when {
                    commentOpen -> {
                        {
                            navBackward = true
                            commentOpen = false
                        }
                    }
                    matchFailedOpen -> {
                        {
                            navBackward = true
                            matchFailedOpen = false
                        }
                    }
                    artistName != null -> {
                        {
                            navBackward = true
                            artistName = null
                        }
                    }
                    current == SaltPage.Settings && settingsSubPage != null -> {
                        {
                            navBackward = true
                            when (settingsSubName) {
                                SettingsSub.LicenseDetail.name ->
                                    settingsSubName = SettingsSub.Licenses.name
                                // 开源许可列表从关于页进入，返回回关于页
                                SettingsSub.Licenses.name -> {
                                    settingsSubName = null
                                    pageName = SaltPage.About.name
                                }
                                else -> settingsSubName = null
                            }
                        }
                    }
                    current == SaltPage.Interconnect &&
                        interconnectRoute != InterconnectRoute.Home -> {
                        {
                            navBackward = true
                            interconnectRouteName = InterconnectRoute.Home.name
                        }
                    }
                    else -> null
                },
                onSearch = openSearch,
                // 搜索键只在歌曲列表页出现：媒体库、歌单详情、播放记录；歌单列表与匹配失败页无搜索
                showSearch = !commentOpen && !matchFailedOpen && (current == SaltPage.Library ||
                    current == SaltPage.History ||
                    (current == SaltPage.Playlists && openedPlaylist != null)),
                // 歌单列表的网易云页：顶栏右上角显示刷新键
                onRefresh = if (current == SaltPage.Playlists &&
                    openedPlaylist == null &&
                    openedNeteaseSheet == null &&
                    playlistTabNetease
                ) {
                    {
                        Toast.makeText(context, "正在刷新网络歌单…", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            NeteasePlaylists.refresh(context, resetCovers = true)
                            // 刷新结束给个明确结果，失败时把原因带出来
                            val failure = NeteasePlaylists.error
                            if (failure != null) {
                                Toast.makeText(
                                    context,
                                    "刷新失败：$failure",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "已刷新，共 ${NeteasePlaylists.items.size} 个歌单",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }
                } else {
                    null
                },
                // 匹配失败页：右上角导出键，把未匹配到的歌曲保存为歌单
                onExport = if (matchFailedOpen) {
                    { saveFailedPlaylistOpen = true }
                } else {
                    null
                },
                // 评论区页 / 互联页：右上角三点菜单
                onMore = when {
                    commentOpen -> {
                        { commentMenuOpen = true }
                    }
                    current == SaltPage.Interconnect &&
                        interconnectRoute == InterconnectRoute.Home -> {
                        {
                            navBackward = false
                            interconnectRouteName = InterconnectRoute.Trusted.name
                        }
                    }
                    else -> null
                },
                // 互联页最表层右上角菜单改为设备图标，其余用三点
                moreGlyph = if (!commentOpen && current == SaltPage.Interconnect &&
                    interconnectRoute == InterconnectRoute.Home
                ) {
                    Glyph.Devices
                } else {
                    Glyph.MoreVert
                },
                miniPlayer = {
                    // 多选操作栏固定在底栏上方；键盘弹起时整组藏掉，收起时滑入
                    ImeAwareBottomBar {
                        Column {
                            if (selectionMode) {
                                val playSelected: () -> Unit = {
                                    // 播放记录顺序固定，其余列表按当前排序方式生成队列
                                    val queued = if (current == SaltPage.History) {
                                        selectedSongs
                                    } else {
                                        sortSongs(selectedSongs, sortSettings.mode)
                                    }
                                    if (queued.isNotEmpty()) {
                                        player.play(queued.first(), queued)
                                        exitSelection()
                                    }
                                }
                                if (current == SaltPage.Playlists && openedPlaylist != null) {
                                    // 歌单多选：绑定的歌单多一个同步入口（绑定/解绑已移到歌单右侧菜单）
                                    val sheetId = openedPlaylist.onlineSheetId
                                    SelectionBar(
                                        count = selectedKeys.size,
                                        // 歌单多选：把选中的歌移出歌单，不影响本地文件
                                        onDelete = {
                                            val keys = selectedKeys
                                            if (keys.isNotEmpty()) {
                                                keys.forEach { playlists.removeSong(openedPlaylist.id, it) }
                                                Toast.makeText(
                                                    context,
                                                    "已移出 ${keys.size} 首",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                exitSelection()
                                            }
                                        },
                                        onAddToPlaylist = { pickerSongs = selectedSongs },
                                        onPlaySelected = playSelected,
                                        deleteLabel = "移出歌单",
                                        onBindOnline = {
                                            startAutoMatch(selectedSongs)
                                            exitSelection()
                                        },
                                        bindOnlineEnabled = selectedSongs.any { it.onlineId == null },
                                        extras = if (sheetId != null) {
                                            listOf(
                                                SelectionExtra(Glyph.Refresh, "同步网络歌曲") {
                                                    syncOnlineSheet(openedPlaylist.id, sheetId)
                                                }
                                            )
                                        } else {
                                            emptyList()
                                        }
                                    )
                                } else if (current == SaltPage.Playlists && openedNeteaseSheet != null) {
                                    // 网络歌单多选：只有「移出歌单」和播放，不涉及本地文件
                                    val neteaseSelected =
                                        neteaseSheetSongs.filter { it.key in selectedKeys }
                                    SelectionBar(
                                        count = selectedKeys.size,
                                        onDelete = {
                                            val sheetId = openedNeteaseSheet?.id
                                            val ids = neteaseSelected.mapNotNull {
                                                NeteasePlaylists.wyIdOf(context, it)
                                            }
                                            if (sheetId != null && ids.isNotEmpty()) {
                                                scope.launch {
                                                    runCatching {
                                                        NeteaseApi.removeTracks(context, sheetId, ids)
                                                    }.onSuccess {
                                                        Toast.makeText(
                                                            context,
                                                            "已移出 ${ids.size} 首",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        reloadNeteaseSheet()
                                                        exitSelection()
                                                    }.onFailure {
                                                        Toast.makeText(
                                                            context,
                                                            "移除失败：${it.message}",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                }
                                            }
                                        },
                                        onAddToPlaylist = null,
                                        onPlaySelected = {
                                            if (neteaseSelected.isNotEmpty()) {
                                                player.play(neteaseSelected.first(), neteaseSelected)
                                                exitSelection()
                                            }
                                        },
                                        deleteLabel = "移出歌单",
                                        onBindOnline = {
                                            startAutoMatch(selectedSongs)
                                            exitSelection()
                                        },
                                        bindOnlineEnabled = selectedSongs.any { it.onlineId == null }
                                    )
                                } else if (current == SaltPage.History) {
                                    // 播放记录多选：只能移除记录，不删文件
                                    SelectionBar(
                                        count = selectedKeys.size,
                                        onDelete = {
                                            PlayHistoryStore.remove(context, selectedKeys)
                                            exitSelection()
                                        },
                                        onAddToPlaylist = null,
                                        onPlaySelected = null,
                                        deleteLabel = "移除",
                                        onBindOnline = {
                                            startAutoMatch(selectedSongs)
                                            exitSelection()
                                        },
                                        bindOnlineEnabled = selectedSongs.any { it.onlineId == null }
                                    )
                                } else {
                                    SelectionBar(
                                        count = selectedKeys.size,
                                        onDelete = { deleteConfirmOpen = true },
                                        onAddToPlaylist = { pickerSongs = selectedSongs },
                                        onPlaySelected = playSelected,
                                        onBindOnline = {
                                            startAutoMatch(selectedSongs)
                                            exitSelection()
                                        },
                                        bindOnlineEnabled = selectedSongs.any { it.onlineId == null }
                                    )
                                }
                            }
                            MiniPlayerBar(
                                controller = player,
                                onOpen = { openPlayer(playerPage) },
                                onDragUp = dragProgress,
                                onDragEnd = settleOpen,
                                onMetrics = { metrics = it },
                                // 转场期间由播放页内的底栏副本接管（它从面板顶边随面板落回原位）
                                alpha = if (overlayMounted) 0f else 1f,
                                onMore = openBarActions
                            )
                        }
                    }
                },
                onDrawerProgress = { drawerProgress = it },
                drawerController = drawer,
                // 浮层在上面压了同款遮罩，这里把自带的关掉，避免叠成双倍
                scrimScale = if (overlayMounted) 0f else 1f,
                signature = signature,
                myDeviceName = sidebarDeviceName,
                myDeviceConnected = sidebarDeviceConnected,
                myDeviceConnecting = sidebarDeviceConnecting,
                deviceFx = deviceFx,
                connectHint = interconnect.activeInterconnectHint,
                connectHintCompact = interconnect.activeInterconnectHintCompact,
                connectHintTick = player.manualTrackChangeTick,
                onConnectHintClick = {
                    exitSelection()
                    navBackward = false
                    openedPlaylistId = null
                    openedNeteaseSheet = null
                    settingsSubName = null
                    artistName = null
                    matchFailedOpen = false
                    commentOpen = false
                    interconnectRouteName = InterconnectRoute.Home.name
                    pageName = SaltPage.Interconnect.name
                },
                onConnectMyDevice = {
                    if (interconnect.hasActiveOrConnectingLink) {
                        navBackward = false
                        interconnectRouteName = InterconnectRoute.Home.name
                        pageName = SaltPage.Interconnect.name
                    } else {
                        interconnect.connectMyDeviceNow(auto = false)
                    }
                },
                // 内置网页登录页需要横向手势，临时关掉侧栏拖动；
                // 播放页浮在侧栏之上，标题栏等区域没有消费横向手势时会穿透到下层，
                // 展开播放页期间用挂起开关忽略侧栏拖动（不能删 draggable，否则会打断底栏上滑展开的手势），
                // 避免在播放页顶部横滑意外拉出侧栏
                drawerGesturesEnabled = settingsSubPage != SettingsSub.Netease,
                drawerGestureSuspended = overlayMounted
            ) {
                // 整页切换：前进时新页面从右往左滑入，返回时从左往右
                AnimatedContent(
                    targetState = PageState(
                        current,
                        openedPlaylistId,
                        openedNeteaseSheet?.id,
                        settingsSubName,
                        artistName,
                        navBackward,
                        matchFailedOpen,
                        commentOpen,
                        interconnectRouteName.takeIf { name ->
                            interconnect.boundPeer == null ||
                                interconnect.linkState != LinkState.Connected ||
                                name == InterconnectRoute.Trusted.name
                        } ?: InterconnectRoute.Home.name,
                        interconnect.boundPeer?.takeIf {
                            interconnect.linkState == LinkState.Connected
                        }
                    ),
                    // 侧栏切页：手机恢复整页左右滑入；平板常驻侧栏（与 Windows 相同布局）
                    // 在根页面之间切换时沿用 Windows 侧栏切页的上下微移 + 淡入淡出。
                    // 页面内子页面（设置子页、歌单详情/网易云歌单、艺术家页、评论/匹配失败页、
                    // 互联子路由）进入与返回仍用左右位移动画
                    transitionSpec = {
                        val samePage = initialState.page == targetState.page
                        val routeChanged = initialState.playlistId != targetState.playlistId ||
                            initialState.neteaseSheetId != targetState.neteaseSheetId ||
                            initialState.settingsSub != targetState.settingsSub ||
                            initialState.artist != targetState.artist ||
                            initialState.matchFailed != targetState.matchFailed ||
                            initialState.comment != targetState.comment ||
                            initialState.interconnectRoute != targetState.interconnectRoute
                        val targetHasSubPage = targetState.hasSubPage()
                        // 同页子路由切换：进入子页或按返回退出都做位移动画
                        val samePageSubSwitch = samePage && routeChanged &&
                            (targetHasSubPage || targetState.backward)
                        // 从其它页面直接进入设置子页（如关于页 → 开源许可）或互联子路由（扫码直达远程页）
                        val enterSubPage = !samePage && when (targetState.page) {
                            SaltPage.Settings -> targetState.settingsSub != null
                            SaltPage.Interconnect ->
                                targetState.interconnectRoute != InterconnectRoute.Home.name
                            else -> false
                        }
                        val licensesBackToAbout = initialState.page == SaltPage.Settings &&
                            initialState.settingsSub == SettingsSub.Licenses.name &&
                            targetState.page == SaltPage.About
                        // 从其它页面按返回回到媒体库列表
                        val backToLibrary = targetState.page == SaltPage.Library &&
                            initialState.page != SaltPage.Library &&
                            targetState.backward
                        val horizontalSwitch = samePageSubSwitch || enterSubPage ||
                            licensesBackToAbout || backToLibrary
                        val pageSwitch = !samePage && !horizontalSwitch
                        // 平板常驻侧栏根页面切换：只在两边都不在子页/浮层时使用上下微移动画
                        val padSidebarSwitch = pageSwitch && isWideLayout &&
                            !initialState.hasSubPage() && !targetHasSubPage
                        when {
                            padSidebarSwitch -> {
                                val from = SaltPage.entries.indexOf(initialState.page)
                                val to = SaltPage.entries.indexOf(targetState.page)
                                val sign = if (to > from) 1 else -1
                                (
                                    slideInVertically(
                                        animationSpec = tween(
                                            durationMillis = 190,
                                            delayMillis = 45,
                                            easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                                        )
                                    ) { sign * sidebarShiftPx } +
                                        fadeIn(
                                            tween(durationMillis = 150, delayMillis = 45)
                                        )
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
                            horizontalSwitch || pageSwitch -> {
                                // 与旧版整页切换一致：前进时新页从右滑入、旧页向左让开，返回反过来
                                val dir = if (targetState.backward) -1 else 1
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
                            else -> EnterTransition.None togetherWith ExitTransition.None
                        }
                    },
                    label = "pageSwitch"
                ) { state ->
                    // 评论区临时页：盖在进入前的页面之上，同样使用整页切换动画
                    val commentSongOfState = commentSong
                    if (state.comment && commentSongOfState != null) {
                        CommentPage(
                            song = commentSongOfState,
                            onMatched = { source, onlineSong ->
                                commentMatchedSongs = commentMatchedSongs + (source to onlineSong)
                            }
                        )
                    } else if (state.matchFailed) {
                        // 匹配失败的歌曲临时页：盖在进入前的页面之上，同样使用整页切换动画
                        MatchFailedPage(
                            songs = matchFailedSongs,
                            currentKey = player.current?.key,
                            onPlay = { song -> player.play(song, matchFailedSongs) },
                            onPlayNext = playNextWithToast,
                            onShowActions = { song, list ->
                                actionTarget = SongActionTarget(song, list, null)
                            }
                        )
                    } else {
                    // 艺术家页是当前页面之上的一层：和歌单详情 / 设置子页共用整页切换动画
                    val artistOfState = state.artist
                    if (artistOfState != null) {
                        ArtistPage(
                            artist = artistOfState,
                            localSongs = remember(artistOfState, library.songs) {
                                ArtistSongs.localSongs(artistOfState, library.songs)
                            },
                            sortSettings = sortSettings,
                            currentKey = player.current?.key,
                            currentSong = player.current,
                            continuousAdd = continuousAdd,
                            onContinuousAdd = continuousAddSong,
                            onPlay = { song, list -> player.play(song, list) },
                            onPlayNext = playNextWithToast,
                            onShowActions = { song, list ->
                                actionTarget = SongActionTarget(song, list, null)
                            }
                        )
                    } else when (state.page) {
                        SaltPage.Library -> LibraryPage(
                            library = library,
                            currentKey = player.current?.key,
                            sortSettings = sortSettings,
                            selectionMode = selectionMode,
                            selectedKeys = selectedKeys,
                            onToggleSelection = { song ->
                                selectedKeys = if (song.key in selectedKeys) {
                                    selectedKeys - song.key
                                } else {
                                    selectedKeys + song.key
                                }
                            },
                            onEnterSelection = {
                                selectionMode = true
                                selectedKeys = emptySet()
                            },
                            onExitSelection = exitSelection,
                            allSelected = library.songs.isNotEmpty() &&
                                library.songs.all { it.key in selectedKeys },
                            continuousAdd = continuousAdd,
                            onToggleContinuousAdd = toggleContinuousAdd,
                            onContinuousAdd = continuousAddSong,
                            onToggleSelectAll = {
                                selectedKeys = if (library.songs.isNotEmpty() &&
                                    library.songs.all { it.key in selectedKeys }
                                ) {
                                    emptySet()
                                } else {
                                    library.songs.map { it.key }.toSet()
                                }
                            },
                            onPlay = { song, list ->
                                // 点正在播放的歌：直接展开播放界面，而不是从头重播
                                if (song.key == player.current?.key) {
                                    openPlayer(playerPage)
                                } else {
                                    // 队列顺序与当前列表排序保持一致
                                    player.play(song, list)
                                }
                            },
                            // 随机播放一首，不展开播放页
                            onShufflePlay = { list ->
                                val pool = list.filter { it.key != player.current?.key }
                                val pick = pool.randomOrNull() ?: list.randomOrNull()
                                if (pick != null) player.play(pick, list)
                            },
                            onPlayNext = playNextWithToast,
                            onShowActions = { song, list ->
                                actionTarget = SongActionTarget(song, list, null)
                            },
                            onOpenFolderSettings = {
                                exitSelection()
                                navBackward = false
                                openedPlaylistId = null
                                settingsSubName = null
                                pageName = SaltPage.Settings.name
                            },
                            onLoginNetease = {
                                exitSelection()
                                navBackward = false
                                openedPlaylistId = null
                                openedNeteaseSheet = null
                                artistName = null
                                commentOpen = false
                                // 直接进入设置里的网易云账号登录子页
                                settingsSubName = SettingsSub.Netease.name
                                pageName = SaltPage.Settings.name
                            },
                            onOpenSearch = openSearch
                        )

                        SaltPage.Playlists -> {
                            val playlist = playlists.playlists.firstOrNull {
                                it.id == state.playlistId
                            }
                            // 分支只认 state 里的快照：退场动画里 state 仍是旧值，
                            // 若改读外层的当前歌单，两个槽位会同时渲染列表，动画就乱了
                            if (state.neteaseSheetId != null) {
                                val songs = neteaseSheetSongs
                                when {
                                    neteaseSheetLoading -> NeteaseSheetHint("正在读取歌单…")
                                    neteaseSheetError != null ->
                                        NeteaseSheetHint(neteaseSheetError ?: "读取歌单失败")
                                    songs.isEmpty() -> NeteaseSheetHint("这个歌单里还没有歌曲")
                                    else -> PlaylistDetailPage(
                                        songs = songs,
                                        sortSettings = sortSettings,
                                        currentKey = player.current?.key,
                                        selectionMode = selectionMode,
                                        selectedKeys = selectedKeys,
                                        onToggleSelection = { song ->
                                            selectedKeys = if (song.key in selectedKeys) {
                                                selectedKeys - song.key
                                            } else {
                                                selectedKeys + song.key
                                            }
                                        },
                                        onEnterSelection = {
                                            selectionMode = true
                                            selectedKeys = emptySet()
                                        },
                                        onExitSelection = exitSelection,
                                        allSelected = songs.isNotEmpty() &&
                                            songs.all { it.key in selectedKeys },
                                        continuousAdd = continuousAdd,
                                        onToggleContinuousAdd = toggleContinuousAdd,
                                        onContinuousAdd = continuousAddSong,
                                        onToggleSelectAll = {
                                            selectedKeys = if (songs.isNotEmpty() &&
                                                songs.all { it.key in selectedKeys }
                                            ) {
                                                emptySet()
                                            } else {
                                                songs.map { it.key }.toSet()
                                            }
                                        },
                                        onPlay = { song, list -> player.play(song, list) },
                                        onPlayNext = playNextWithToast,
                                        onShufflePlay = { list ->
                                            val pool = list.filter {
                                                it.key != player.current?.key
                                            }
                                            val pick = pool.randomOrNull() ?: list.randomOrNull()
                                            if (pick != null) player.play(pick, list)
                                        },
                                        // 网络歌单里同样提供「移出此歌单」
                                        onShowActions = { song, list ->
                                            actionTarget = SongActionTarget(
                                                song = song,
                                                queue = list,
                                                playlistId = null,
                                                neteaseSheetId = state.neteaseSheetId
                                            )
                                        }
                                    )
                                }
                            } else if (playlist != null) {
                                val songs = playlists.songsOf(playlist, library.songs)
                                PlaylistDetailPage(
                                    songs = songs,
                                    sortSettings = sortSettings,
                                    currentKey = player.current?.key,
                                    selectionMode = selectionMode,
                                    selectedKeys = selectedKeys,
                                    onToggleSelection = { song ->
                                        selectedKeys = if (song.key in selectedKeys) {
                                            selectedKeys - song.key
                                        } else {
                                            selectedKeys + song.key
                                        }
                                    },
                                    onEnterSelection = {
                                        selectionMode = true
                                        selectedKeys = emptySet()
                                    },
                                    onExitSelection = exitSelection,
                                    allSelected = songs.isNotEmpty() &&
                                        songs.all { it.key in selectedKeys },
                                    continuousAdd = continuousAdd,
                                    onToggleContinuousAdd = toggleContinuousAdd,
                                    onContinuousAdd = continuousAddSong,
                                    onToggleSelectAll = {
                                        selectedKeys = if (songs.isNotEmpty() &&
                                            songs.all { it.key in selectedKeys }
                                        ) {
                                            emptySet()
                                        } else {
                                            songs.map { it.key }.toSet()
                                        }
                                    },
                                    onPlay = { song, list -> player.play(song, list) },
                                    onPlayNext = playNextWithToast,
                                    onShufflePlay = { list ->
                                        val pool = list.filter {
                                            it.key != player.current?.key
                                        }
                                        val pick = pool.randomOrNull() ?: list.randomOrNull()
                                        if (pick != null) player.play(pick, list)
                                    },
                                    onShowActions = { song, list ->
                                        actionTarget = SongActionTarget(song, list, playlist.id)
                                    }
                                )
                            } else {
                                PlaylistsPage(
                                    store = playlists,
                                    library = library.songs,
                                    onOpenPlaylist = { target ->
                                        exitSelection()
                                        navBackward = false
                                        openedPlaylistId = target.id
                                    },
                                    // 第一条歌单就是从网易云导入、且本地为空：认为用户不是纯本地用户
                                    onNeteaseImported = {
                                        if (playlists.playlists.size == 1 &&
                                            library.folders.isEmpty() &&
                                            library.localSongs.isEmpty()
                                        ) {
                                            OnlinePrefs.setDefaultOnlineSearch(context, true)
                                        }
                                    },
                                    // 从网易云导入的歌单歌曲自动加入媒体库，并绑定来源网络链接
                                    onAddOnlineToLibrary = { songs ->
                                        OnlineMatchStore.rememberSources(context, songs)
                                        songs.forEach { library.addOnlineSong(it) }
                                    },
                                    // 右侧菜单里的「绑定网络歌单」：打开外层的选择弹窗
                                    onRequestBind = { target ->
                                        bindSheetPlaylistId = target.id
                                    },
                                    // 顶部标签：本地 / 网易云
                                    neteaseTab = playlistTabNetease,
                                    onTabChange = { netease ->
                                        playlistTabNetease = netease
                                        OnlinePrefs.setPlaylistTabNetease(context, netease)
                                        openedPlaylistId = null
                                        openedNeteaseSheet = null
                                    },
                                    neteaseLoggedIn = neteaseCookie.contains("MUSIC_U="),
                                    onOpenNeteaseSheet = openNeteaseSheet
                                )
                            }
                        }
                        SaltPage.Ranking -> RankingPage(
                            currentKey = player.current?.key,
                            continuousAdd = continuousAdd,
                            onContinuousAdd = continuousAddSong,
                            onPlay = { song, list ->
                                if (song.key == player.current?.key) {
                                    openPlayer(playerPage)
                                } else {
                                    player.play(song, list)
                                }
                            },
                            onPlayNext = playNextWithToast,
                            onShowActions = { song, list ->
                                actionTarget = SongActionTarget(song, list, null)
                            }
                        )
                        SaltPage.History -> HistoryPage(
                            songs = historySongs,
                            currentKey = player.current?.key,
                            selectionMode = selectionMode,
                            selectedKeys = selectedKeys,
                            onToggleSelection = { song ->
                                selectedKeys = if (song.key in selectedKeys) {
                                    selectedKeys - song.key
                                } else {
                                    selectedKeys + song.key
                                }
                            },
                            onEnterSelection = {
                                selectionMode = true
                                selectedKeys = emptySet()
                            },
                            onExitSelection = exitSelection,
                            allSelected = historySongs.isNotEmpty() &&
                                historySongs.all { it.key in selectedKeys },
                            continuousAdd = continuousAdd,
                            onToggleContinuousAdd = toggleContinuousAdd,
                            onContinuousAdd = continuousAddSong,
                            onToggleSelectAll = {
                                selectedKeys = if (historySongs.isNotEmpty() &&
                                    historySongs.all { it.key in selectedKeys }
                                ) {
                                    emptySet()
                                } else {
                                    historySongs.map { it.key }.toSet()
                                }
                            },
                            onPlay = { song -> player.play(song, historySongs) },
                            onPlayNext = playNextWithToast,
                            onShufflePlay = {
                                val pool = historySongs.filter { it.key != player.current?.key }
                                val pick = pool.randomOrNull() ?: historySongs.randomOrNull()
                                if (pick != null) player.play(pick, historySongs)
                            },
                            onShowActions = { song, list ->
                                actionTarget = SongActionTarget(song, list, null)
                            }
                        )
                        SaltPage.Interconnect -> InterconnectPage(
                            manager = interconnect,
                            route = InterconnectRoute.entries.firstOrNull {
                                it.name == state.interconnectRoute
                            } ?: InterconnectRoute.Home,
                            peer = state.interconnectPeer,
                            onRouteChange = {
                                navBackward = false
                                interconnectRouteName = it.name
                            },
                            togetherSession = togetherSession,
                            onOpenNeteaseLogin = {
                                navBackward = false
                                interconnectRouteName = InterconnectRoute.Home.name
                                settingsSubName = SettingsSub.Netease.name
                                pageName = SaltPage.Settings.name
                            }
                        )
                        SaltPage.Settings -> SettingsPage(
                            isDark = isDark,
                            followSystem = followSystem,
                            onDarkChange = {
                                darkPref = it
                                followSystem = false
                            },
                            // 重新开启跟随后，深色开关回到系统当前值
                            onFollowSystemChange = {
                                followSystem = it
                                darkPref = systemDark
                            },
                            overlaySettings = overlaySettings,
                            progressSettings = progressSettings,
                            library = library,
                            update = update,
                            subPage = state.settingsSub?.let { name ->
                                SettingsSub.entries.firstOrNull { it.name == name }
                            },
                            onOpenSubPage = { sub ->
                                navBackward = false
                                settingsSubName = sub.name
                            },
                            onClearPlayback = { player.clearPlayback() },
                            onRefreshLibrary = refreshLibrary,
                            onDedupeSongs = openDedupe,
                            signature = signature,
                            onSignatureChange = {
                                signature = it
                                SignatureStore.set(context, it)
                            },
                            neteaseLoggedIn = neteaseCookie.contains("MUSIC_U="),
                            onNeteaseLogin = { cookie ->
                                NeteaseAccountStore.set(context, cookie)
                                neteaseCookie = cookie
                                Toast.makeText(context, "网易云已登录", Toast.LENGTH_SHORT).show()
                            },
                            onNeteaseLogout = {
                                NeteaseSession.clear(context)
                                neteaseCookie = ""
                                Toast.makeText(context, "已退出网易云账号", Toast.LENGTH_SHORT).show()
                            },
                            onHeartbeatEnabledChange = { enabled ->
                                if (!enabled) player.useHeartbeatMode(false)
                            },
                            stats = interconnect.stats
                        )

                        SaltPage.About -> AboutPage(
                            onOpenLicenses = {
                                // 与歌词样式入口一致：切到设置页并直接落在开源许可子页
                                navBackward = false
                                settingsSubName = SettingsSub.Licenses.name
                                pageName = SaltPage.Settings.name
                            }
                        )
                    }
                    }
                }
            }

            // 侧栏展开时，系统返回优先收起侧栏
            BackHandler(enabled = drawerProgress > 0.001f) { drawer.close() }

            // 搜索页：从右侧滑入，滑出收起
            AnimatedVisibility(
                visible = searchOpen,
                modifier = Modifier.fillMaxSize(),
                enter = slideInHorizontally(
                    animationSpec = tween(
                        durationMillis = 320,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                ) { it },
                exit = slideOutHorizontally(
                    animationSpec = tween(
                        durationMillis = 240,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                ) { it }
            ) {
                SearchScreen(
                    // 歌单详情 / 播放记录里的搜索只作用于当前列表
                    songs = when {
                        current == SaltPage.Playlists && openedPlaylist != null -> openedPlaylistSongs
                        current == SaltPage.History -> historySongs
                        else -> library.songs
                    },
                    controller = player,
                    currentKey = player.current?.key,
                    onClose = {
                        searchOpen = false
                        onlineSearchOpen = false
                    },
                    onPlay = { song ->
                        val scope = when {
                            current == SaltPage.Playlists && openedPlaylist != null -> openedPlaylistSongs
                            current == SaltPage.History -> historySongs
                            else -> library.songs
                        }
                        player.play(song, scope)
                    },
                    onPlayNext = playNextWithToast,
                    continuousAdd = continuousAdd,
                    onContinuousAdd = continuousAddSong,
                    onShowActions = { song, list ->
                        actionTarget = SongActionTarget(song, list, null, searchResult = true)
                    },
                    onDragUp = dragProgress,
                    onDragEnd = settleOpen,
                    onMetrics = { metrics = it },
                    onShowCurrentActions = openBarActions,
                    onOpenOnlineSearch = { keyword ->
                        onlineSearchQuery = keyword
                        onlineSearchOpen = true
                    },
                    onOpenPlayer = { openPlayer(playerPage) },
                    backEnabled = !onlineSearchOpen,
                    // 直接进联网搜索时，底下的本地搜索页不抢焦点、不弹输入法
                    autoFocus = !searchOpenedDirectly,
                    placeholder = when {
                        current == SaltPage.History ->
                            "在历史记录中的 ${historySongs.size} 首歌曲中搜索"
                        current == SaltPage.Playlists && openedPlaylist != null ->
                            "在歌单中的 ${openedPlaylistSongs.size} 首歌曲中搜索"
                        else -> "搜索歌曲、艺术家、专辑"
                    }
                )
            }

            // 联网搜索页：压在搜索页之上，从右侧滑入
            AnimatedVisibility(
                visible = onlineSearchOpen,
                modifier = Modifier.fillMaxSize(),
                enter = slideInHorizontally(
                    animationSpec = tween(
                        durationMillis = 320,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                ) { it },
                exit = slideOutHorizontally(
                    animationSpec = tween(
                        durationMillis = 240,
                        easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                    )
                ) { it }
            ) {
                OnlineSearchScreen(
                    controller = player,
                    currentKey = player.current?.key,
                    playerOpen = overlayMounted,
                    onClose = {
                        onlineSearchOpen = false
                        // 由「默认使用联网搜索」直接进来时，返回要回到原页面
                        if (searchOpenedDirectly) searchOpen = false
                    },
                    onOpenPlayer = { openPlayer(playerPage) },
                    onDragUp = dragProgress,
                    onDragEnd = settleOpen,
                    onMetrics = { metrics = it },
                    onPlay = { song, list -> player.play(song, list) },
                    onPlayNext = playNextWithToast,
                    continuousAdd = continuousAdd,
                    onContinuousAdd = continuousAddSong,
                    onAddToPlaylist = { pickerSongs = listOf(it) },
                    onShowActions = { song, list ->
                        actionTarget = SongActionTarget(song, list, null, searchResult = true)
                    },
                    onShowCurrentActions = openBarActions,
                    initialQuery = onlineSearchQuery
                )
            }

            // 播放浮层画在搜索页之上：联网搜索里点底栏可以直接展开播放器
            // 返回键注册在搜索页之后：浮层展开时优先收起浮层，回到联网搜索结果，而不是退回本地搜索
            BackHandler(enabled = progress.value > 0.001f) { closePlayer() }
            // 这里不能加进入/退出动画：拖拽展开时浮层是「挂载即有」，
            // 任何自下而上的进入动画都会在拖拽起始处顿一下。
            // 键盘上方那块深色是输入法自己的工具条，不是这一层，不需要为此隐藏。
            if (overlayMounted && player.current != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { translationX = drawerPx * drawerProgress }
                ) {
                    PlayerOverlay(
                        p = progress.value,
                        mini = metrics,
                        page = playerPage,
                        controller = player,
                        closing = closing,
                        onPageChange = { playerPage = it },
                        onVerticalDrag = dragProgress,
                        onDragEnd = settleClose,
                        onBarDragEnd = settleOpen,
                        onReopen = { openPlayer(playerPage) },
                        onMore = openPlayerActions,
                        // 点歌手名：和 Aa 一样先收起播放页再进艺术家页；多人先选一个
                        onArtistClick = {
                            val names = ArtistSongs.split(player.current?.artist.orEmpty())
                            when {
                                names.size == 1 -> {
                                    settleClose(900f)
                                    commentOpen = false
                                    matchFailedOpen = false
                                    artistName = names.first()
                                }
                                names.size > 1 -> artistChoices = names
                            }
                        },
                        // 播放器标题栏互联提示：打开后显示 5 秒，期间点击收起播放页跳到互联页
                        interconnectHint = interconnect.activeInterconnectHint,
                        onOpenInterconnect = {
                            settleClose(900f)
                            exitSelection()
                            searchOpen = false
                            onlineSearchOpen = false
                            searchOpenedDirectly = false
                            navBackward = false
                            openedPlaylistId = null
                            openedNeteaseSheet = null
                            settingsSubName = null
                            artistName = null
                            commentOpen = false
                            matchFailedOpen = false
                            interconnectRouteName = InterconnectRoute.Home.name
                            pageName = SaltPage.Interconnect.name
                        },
                        // 评论区键：收起播放页并进入评论区页
                        onOpenComments = {
                            val song = player.current
                            if (song != null) {
                                commentSong = song
                                commentMatchedSongs = emptyMap()
                                settleClose(900f)
                                searchOpen = false
                                onlineSearchOpen = false
                                navBackward = false
                                commentOpen = true
                            }
                        },
                        // Aa：收起播放页并跳到设置的歌词样式页
                        onOpenLyricStyle = {
                            settleClose(900f)
                            // 搜索结果页 / 联网搜索页压在上面时先关掉，否则停在搜索页看不到设置
                            searchOpen = false
                            onlineSearchOpen = false
                            navBackward = false
                            openedPlaylistId = null
                            // 从评论区或匹配失败页展开播放器再点 Aa：清掉临时页，否则设置页会被它挡住
                            commentOpen = false
                            matchFailedOpen = false
                            artistName = null
                            settingsSubName = SettingsSub.LyricStyle.name
                            pageName = SaltPage.Settings.name
                        }
                    )
                }
            }

            // 浮层画在 scaffold 之上，会盖掉侧栏自带的遮罩：这里补一层同位移、同圆角的遮罩压在最上面
            if (overlayMounted && drawerProgress > 0.001f) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = drawerPx * drawerProgress
                            shape = RoundedCornerShape(28.dp * drawerProgress)
                            clip = true
                        }
                        .background(Color.Black.copy(alpha = 0.35f * drawerProgress))
                )
            }

            artistChoices?.let { names ->
                ArtistChoiceDialog(
                    names = names,
                    onSelect = {
                        artistChoices = null
                        settleClose(900f)
                        commentOpen = false
                        matchFailedOpen = false
                        artistName = it
                    },
                    onDismiss = { artistChoices = null }
                )
            }

            // 评论区标题栏三点菜单：查看并播放抓取评论时匹配到的平台歌曲
            if (commentMenuOpen) {
                val playMatched: (String) -> Unit = { source ->
                    val cached = commentMatchedSongs[source]
                    if (cached != null) {
                        val converted = cached.toSong()
                        player.play(converted, listOf(converted))
                        openPlayer(0)
                    } else {
                        val base = commentSong
                        if (base == null) {
                            Toast.makeText(context, "还没有进入评论区", Toast.LENGTH_SHORT).show()
                        } else {
                            scope.launch {
                                val hit = withContext(Dispatchers.IO) {
                                    runCatching {
                                        resolveCommentMatchedSong(context, base, source)
                                    }.getOrNull()
                                }
                                if (hit == null) {
                                    val name = if (source == "wy") "网易云" else "QQ"
                                    Toast.makeText(
                                        context,
                                        "没有找到这首歌在${name}的对应歌曲",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    commentMatchedSongs = commentMatchedSongs + (source to hit)
                                    val converted = hit.toSong()
                                    player.play(converted, listOf(converted))
                                    openPlayer(0)
                                }
                            }
                        }
                    }
                }
                AppOptionDialog(
                    title = "评论区",
                    options = listOf(
                        "wy" to "查看匹配到的网易云歌曲",
                        "tx" to "查看匹配到的QQ歌曲"
                    ),
                    selected = null,
                    onDismissRequest = { commentMenuOpen = false },
                    onPick = { source -> playMatched(source) }
                )
            }

            // 匹配失败页导出：把未匹配到的歌曲保存为本地歌单
            if (saveFailedPlaylistOpen) {
                ConfirmDialog(
                    title = "保存为歌单",
                    message = "将未匹配到的歌曲保存为歌单？",
                    confirmText = "确定",
                    onConfirm = {
                        saveFailedPlaylistOpen = false
                        if (matchFailedSongs.isEmpty()) {
                            Toast.makeText(context, "没有未匹配到的歌曲", Toast.LENGTH_SHORT).show()
                        } else {
                            val created = playlists.createWithSongs(
                                "未匹配到的歌曲",
                                matchFailedSongs
                            )
                            Toast.makeText(
                                context,
                                "已保存为歌单「${created.name}」",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    onDismiss = { saveFailedPlaylistOpen = false }
                )
            }

            // 添加到歌单：多选操作栏或单曲菜单都会走到这里
            val addingSongs = pickerSongs
            if (addingSongs != null) {
                var showCreatePlaylist by remember { mutableStateOf(false) }
                // 底栏菜单里的本地 / 网易云切换
                var pickerNetease by remember { mutableStateOf(false) }
                // 这批歌里能推到网易云的 id（含已绑定网易云歌曲的本地歌曲）
                val wyIds = addingSongs.mapNotNull { NeteasePlaylists.wyIdOf(context, it) }
                val pickerLoggedIn = neteaseCookie.contains("MUSIC_U=")
                LaunchedEffect(pickerNetease) {
                    if (pickerNetease && pickerLoggedIn && !NeteasePlaylists.loaded) {
                        NeteasePlaylists.refresh(context)
                    }
                }
                AppBottomSheet(onDismissRequest = { pickerSongs = null }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            // 固定高度：歌单再少也保持同样的高度，下方留白
                            .fillMaxHeight(0.55f)
                            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                            .background(SaltTheme.colors.popup)
                            .navigationBarsPadding()
                            .padding(vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 20.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "添加到歌单",
                                modifier = Modifier.weight(1f),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            // 直接在菜单里新建歌单
                            GlyphButton(
                                glyph = Glyph.Plus,
                                onClick = { showCreatePlaylist = true },
                                indication = null
                            )
                        }
                        // 与歌单列表一致：本地 / 网易云两个标签
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp)
                                .padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PlatformTab(
                                text = "本地",
                                selected = !pickerNetease,
                                onClick = { pickerNetease = false }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            PlatformTab(
                                text = "网易云",
                                selected = pickerNetease,
                                onClick = { pickerNetease = true }
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        val light = SaltTheme.colors.background.luminance() > 0.5f
                        val rippleColor = if (light) RippleColorLight else RippleColorDark
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                        ) {
                            if (!pickerNetease) {
                                if (playlists.playlists.isEmpty()) {
                                    Text(
                                        text = "还没有歌单，点右上角「+」新建",
                                        modifier = Modifier.padding(
                                            horizontal = 20.dp,
                                            vertical = 14.dp
                                        ),
                                        color = SaltTheme.colors.subText,
                                        fontSize = 14.sp
                                    )
                                } else {
                                    playlists.playlists.forEach { playlist ->
                                        val songs = playlists.songsOf(playlist, library.songs)
                                        PlaylistRow(
                                            playlist = playlist,
                                            count = songs.size,
                                            // 与歌单列表一致：封面取最后加入的歌曲
                                            coverSong = songs.lastOrNull(),
                                            rippleColor = rippleColor,
                                            onClick = {
                                                // 本地歌曲存 key，联网歌曲存整条记录
                                                playlists.addSongs(
                                                    playlist.id,
                                                    addingSongs.filter { it.onlineId == null }
                                                        .map { it.key }
                                                )
                                                playlists.addOnlineSongs(
                                                    playlist.id,
                                                    addingSongs.filter { it.onlineId != null }
                                                )
                                                // 歌单里的歌一定在媒体库里：联网歌曲顺带补进媒体库并记下来源绑定
                                                addingSongs.filter { it.onlineId != null }
                                                    .forEach {
                                                        OnlineMatchStore.rememberSources(context, listOf(it))
                                                        library.addOnlineSong(it)
                                                    }
                                                Toast.makeText(
                                                    context,
                                                    "已添加到「${playlist.name}」",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                // 绑定了网络歌单时，顺手把网易云歌曲推过去
                                                val boundSheetId = playlist.onlineSheetId
                                                    ?.removePrefix("wy|")
                                                    ?.toLongOrNull()
                                                if (boundSheetId != null && wyIds.isNotEmpty()) {
                                                    scope.launch {
                                                        runCatching {
                                                            withContext(Dispatchers.IO) {
                                                                NeteaseApi.addTracks(
                                                                    context,
                                                                    boundSheetId,
                                                                    wyIds
                                                                )
                                                            }
                                                        }.onFailure {
                                                            Toast.makeText(
                                                                context,
                                                                "同步到网易云失败：${it.message ?: "未知错误"}",
                                                                Toast.LENGTH_LONG
                                                            ).show()
                                                        }
                                                        NeteasePlaylists.refresh(context)
                                                    }
                                                }
                                                pickerSongs = null
                                                exitSelection()
                                            }
                                        )
                                    }
                                }
                            } else {
                                val sheets = NeteasePlaylists.items
                                when {
                                    !pickerLoggedIn -> PickerHint("还没登录网易云账号，去设置里登录吧")
                                    wyIds.isEmpty() -> PickerHint("暂时不能将非网易云歌曲添加到网络歌单")
                                    NeteasePlaylists.loading && sheets.isEmpty() ->
                                        PickerHint("正在加载歌单…")
                                    sheets.isEmpty() ->
                                        PickerHint(NeteasePlaylists.error ?: "账号里还没有歌单")
                                    else -> sheets.forEach { sheet ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(
                                                    interactionSource = remember {
                                                        MutableInteractionSource()
                                                    },
                                                    indication = null
                                                ) {
                                                    scope.launch {
                                                        val result = runCatching {
                                                            withContext(Dispatchers.IO) {
                                                                NeteaseApi.addTracks(
                                                                    context,
                                                                    sheet.id,
                                                                    wyIds
                                                                )
                                                            }
                                                        }
                                                        result
                                                            .onSuccess {
                                                                Toast.makeText(
                                                                    context,
                                                                    if (wyIds.size == 1) {
                                                                        "已添加至「${sheet.name}」"
                                                                    } else {
                                                                        "已把 ${wyIds.size} 首添加到网易云歌单「${sheet.name}」"
                                                                    },
                                                                    Toast.LENGTH_SHORT
                                                                ).show()
                                                                pickerSongs = null
                                                                exitSelection()
                                                            }
                                                            .onFailure {
                                                                Toast.makeText(
                                                                    context,
                                                                    "添加失败：${it.message ?: "未知错误"}",
                                                                    Toast.LENGTH_LONG
                                                                ).show()
                                                            }
                                                        NeteasePlaylists.refresh(context)
                                                    }
                                                }
                                                .padding(horizontal = 20.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = sheet.name,
                                                    fontSize = 15.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${sheet.trackCount} 首",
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
                    }
                }
                if (showCreatePlaylist) {
                    CreatePlaylistDialog(
                        onDismiss = { showCreatePlaylist = false },
                        onCreate = { name ->
                            showCreatePlaylist = false
                            if (pickerNetease) {
                                // 停在网易云页时，新建键建到网易云账号里
                                scope.launch {
                                    val result = runCatching {
                                        withContext(Dispatchers.IO) {
                                            NeteaseApi.createPlaylist(context, name.trim())
                                        }
                                    }
                                    result
                                        .onSuccess {
                                            Toast.makeText(
                                                context,
                                                "已在网易云创建歌单「$name」",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            NeteasePlaylists.refresh(context)
                                        }
                                        .onFailure {
                                            Toast.makeText(
                                                context,
                                                "创建失败：${it.message ?: "未知错误"}",
                                                Toast.LENGTH_LONG
                                            ).show()
                                        }
                                }
                            } else {
                                playlists.create(name)
                            }
                        }
                    )
                }
            }

            // 绑定网络歌单：选好网络歌单后绑定并立即同步一次（本地歌曲不受影响）
            val bindingId = bindSheetPlaylistId
            if (bindingId != null) {
                NeteaseImportDialog(
                    store = playlists,
                    onDismiss = { bindSheetPlaylistId = null },
                    onImported = {},
                    bindMode = true,
                    onBindSheet = { sheetId, _ ->
                        playlists.bindSheet(bindingId, sheetId)
                        bindSheetPlaylistId = null
                        syncOnlineSheet(bindingId, sheetId)
                    }
                )
            }

            // 永久删除确认
            if (deleteConfirmOpen) {
                Dialog(onDismissRequest = { deleteConfirmOpen = false }) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(SaltTheme.colors.popup)
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "永久删除",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "将删除选中的 ${selectedKeys.size} 首歌曲，本地音频文件会一并删除，" +
                                "联网歌曲只从媒体库移除。删除后无法恢复。",
                            color = SaltTheme.colors.subText,
                            fontSize = 14.sp
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DialogActionButton(
                                text = "取消",
                                color = SaltTheme.colors.subText,
                                onClick = { deleteConfirmOpen = false }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            DialogActionButton(
                                text = "删除",
                                color = Color(0xFFE5484D),
                                onClick = {
                                    deleteConfirmOpen = false
                                    val targets = selectedSongs
                                    exitSelection()
                                    scope.launch { afterDelete(library.deleteSongs(targets)) }
                                }
                            )
                        }
                    }
                }
            }

            // 单曲删除的二次确认（不经过多选）
            val deletingSong = pendingDeleteSong
            if (deletingSong != null) {
                ConfirmDialog(
                    title = "永久删除",
                    message = "确认删除「${deletingSong.title}」吗？该操作会删除本地音频文件，无法恢复。",
                    onConfirm = {
                        pendingDeleteSong = null
                        scope.launch { afterDelete(library.deleteSongs(listOf(deletingSong))) }
                    },
                    onDismiss = { pendingDeleteSong = null }
                )
            }

            // 去除重复歌曲的二次确认
            val dedupe = dedupeReport
            if (dedupe != null) {
                ConfirmDialog(
                    title = "去除重复歌曲",
                    message = buildString {
                        append("将删除 ${dedupe.localDuplicates.size} 个重复的本地文件")
                        if (dedupe.onlineDuplicates.isNotEmpty()) {
                            append("，并移除 ${dedupe.onlineDuplicates.size} 首与本地重复的联网条目")
                        }
                        append("。该操作无法恢复。")
                    },
                    onConfirm = {
                        dedupeReport = null
                        scope.launch { afterDelete(library.applyDedupe(dedupe)) }
                    },
                    onDismiss = { dedupeReport = null }
                )
            }

            // 联网歌曲的分享弹窗
            val sharingSong = shareDialogSong
            if (sharingSong != null) {
                ShareSongDialog(
                    song = sharingSong,
                    onDismiss = { shareDialogSong = null },
                    onShareFile = {
                        shareDialogSong = null
                        Toast.makeText(context, "正在准备文件…", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            runCatching { SongShare.shareOnlineFile(context, sharingSong) }
                                .onFailure {
                                    Toast.makeText(
                                        context,
                                        "分享失败：${it.message.orEmpty()}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                        }
                    },
                    onCopyLink = {
                        shareDialogSong = null
                        val copied = SongShare.copyLink(context, sharingSong)
                        Toast.makeText(
                            context,
                            if (copied) "分享链接已复制" else "这首歌暂时没有可分享的链接",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }

            // 有网易云对应数据的本地歌曲分享弹窗
            val localSharing = localShareDialogSong
            if (localSharing != null) {
                val wyId = OnlineMatchStore.get(context, localSharing.key)
                    ?.takeIf { it.source == "wy" }?.id
                val wyLink = SongShare.linkOf(wyId)
                ShareSongDialog(
                    song = localSharing,
                    linkLabel = "复制网易云链接",
                    linkAvailable = wyLink != null,
                    onDismiss = { localShareDialogSong = null },
                    onShareFile = {
                        localShareDialogSong = null
                        runCatching { SongShare.shareLocal(context, localSharing) }
                            .onFailure {
                                Toast.makeText(
                                    context,
                                    "分享失败：${it.message.orEmpty()}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    },
                    onCopyLink = {
                        localShareDialogSong = null
                        val copied = wyLink != null &&
                            SongShare.copyText(context, localSharing.title, wyLink)
                        Toast.makeText(
                            context,
                            if (copied) "网易云链接已复制" else "这首歌暂时没有可分享的链接",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                )
            }

            // 歌曲操作菜单：列表右侧竖三点打开
            val target = actionTarget
            if (target != null) {
                val song = target.song
                val online = song.onlineId != null
                val inPlaylist = target.playlistId != null
                val inLibrary = online && library.onlineSongs.any { it.key == song.key }
                val removable = online && !inPlaylist && inLibrary
                val actions = buildList {
                    // 底栏横三点打开时换成「下一曲」；播放页横三点不额外加首项
                    when (target.source) {
                        ActionSource.BottomBar -> add(
                            SongAction(Glyph.SkipNext, "下一曲") {
                                player.next()
                                actionTarget = null
                            }
                        )

                        ActionSource.List, ActionSource.Player -> Unit
                    }
                    // 底栏菜单打开的就是当前播放歌曲，自己给自己「设为下一首 / 加队列」没有意义
                    if (target.source != ActionSource.BottomBar) {
                        add(
                            SongAction(Glyph.Play, "设为下一首播放") {
                                player.playNext(song)
                                Toast.makeText(context, "已设置为下一首播放", Toast.LENGTH_SHORT).show()
                                actionTarget = null
                            }
                        )
                        add(
                            SongAction(Glyph.ListBullet, "加入播放队列末") {
                                player.enqueue(song)
                                Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                                actionTarget = null
                            }
                        )
                    }
                    add(
                        SongAction(Glyph.PlaylistAdd, "添加到歌单") {
                            pickerSongs = listOf(song)
                            actionTarget = null
                        }
                    )
                    // 查看艺术家：多人合作时先选一个歌手（与桌面端一致）
                    val artistNames = ArtistSongs.split(song.artist)
                    if (artistNames.isNotEmpty()) {
                        add(
                            SongAction(Glyph.Person, "查看艺术家") {
                                actionTarget = null
                                if (artistNames.size == 1) {
                                    settleClose(900f)
                                    commentOpen = false
                                    matchFailedOpen = false
                                    artistName = artistNames.first()
                                } else {
                                    artistChoices = artistNames
                                }
                            }
                        )
                    }
                    // 分享：联网歌曲弹中央弹窗；有网易云对应数据的本地歌曲弹窗并支持复制网易云链接；其余本地歌曲直接弹系统分享
                    add(
                        SongAction(Glyph.Share, "分享") {
                            actionTarget = null
                            if (online) {
                                shareDialogSong = song
                            } else {
                                val wyMatch = OnlineMatchStore.get(context, song.key)
                                    ?.takeIf { it.source == "wy" }
                                if (wyMatch != null) {
                                    localShareDialogSong = song
                                } else {
                                    runCatching { SongShare.shareLocal(context, song) }
                                        .onFailure {
                                            Toast.makeText(
                                                context,
                                                "分享失败：${it.message.orEmpty()}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                }
                            }
                        }
                    )
                    // 本地歌曲：打开「选择匹配方式」弹窗，手动绑定网络歌曲
                    if (!online) {
                        add(
                            SongAction(Glyph.Link, "匹配网络歌曲") {
                                actionTarget = null
                                matchMenuSong = song
                            }
                        )
                    }
                    // 网络歌曲绑定本地文件：播放和局域网流转都优先使用这个本地文件
                    if (online) {
                        val bindingKey = LocalBindings.keyOf(song)
                        val bound = LocalBindings.uriFor(context, bindingKey) != null
                        add(
                            SongAction(
                                if (bound) Glyph.Remove else Glyph.Link,
                                if (bound) "解除本地文件绑定" else "绑定本地文件"
                            ) {
                                actionTarget = null
                                if (bound) {
                                    LocalBindings.unbind(context, bindingKey)
                                    Toast.makeText(context, "已解除本地文件绑定", Toast.LENGTH_SHORT)
                                        .show()
                                } else {
                                    pendingBindSong = song
                                    bindingPicker.launch(arrayOf("*/*"))
                                }
                            }
                        )
                    }
                    add(
                        SongAction(Glyph.Info, "播放信息") {
                            actionTarget = null
                            val infoSong = song
                            scope.launch {
                                val text = withContext(Dispatchers.IO) {
                                    buildPlayInfoText(context, infoSong, interconnect.stats)
                                }
                                playInfoMessage = text
                                playInfoSong = infoSong
                            }
                        }
                    )
                    // 编辑歌词：任何歌曲都可以改，播放时优先使用这里保存的版本
                    add(
                        SongAction(Glyph.Edit, "编辑歌词") {
                            actionTarget = null
                            furiganaSong = song
                        }
                    )
                    if (online && target.searchResult) {
                        add(
                            SongAction(Glyph.Download, "下载") {
                                actionTarget = null
                                requestDownload(song)
                            }
                        )
                        add(
                            SongAction(
                                Glyph.LibraryAdd,
                                if (inLibrary) "已在媒体库中" else "添加到媒体库"
                            ) {
                                if (inLibrary) {
                                    Toast.makeText(
                                        context,
                                        "这首歌已在媒体库中",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    OnlineMatchStore.rememberSources(context, listOf(song))
                                    library.addOnlineSong(song)
                                    Toast.makeText(context, "已添加到媒体库", Toast.LENGTH_SHORT)
                                        .show()
                                }
                                actionTarget = null
                            }
                        )
                    }
                    if (!online) {
                        add(
                            SongAction(Glyph.Delete, "删除", destructive = true) {
                                pendingDeleteSong = song
                                actionTarget = null
                            }
                        )
                    } else if (removable) {
                        add(
                            SongAction(Glyph.Remove, "移除", destructive = true) {
                                val playlistId = target.playlistId
                                if (playlistId != null) {
                                    playlists.removeSong(playlistId, song.key)
                                    Toast.makeText(context, "已从歌单移除", Toast.LENGTH_SHORT).show()
                                } else {
                                    library.removeOnlineSong(song.key)
                                    Toast.makeText(context, "已从媒体库移除", Toast.LENGTH_SHORT)
                                        .show()
                                }
                                actionTarget = null
                            }
                        )
                    }
                    // 从歌单详情打开（本地或网易云）：多一个「移出此歌单」，只动歌单不动文件。
                    // 固定放在菜单最末尾，且不标红
                    val neteaseSheetId = target.neteaseSheetId
                    if (inPlaylist || neteaseSheetId != null) {
                        add(
                            SongAction(Glyph.Remove, "移出此歌单") {
                                val playlistId = target.playlistId
                                actionTarget = null
                                when {
                                    neteaseSheetId != null -> {
                                        val trackId = NeteasePlaylists.wyIdOf(context, song)
                                        if (trackId == null) {
                                            Toast.makeText(
                                                context,
                                                "这首歌没有网易云 id，无法移除",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            scope.launch {
                                                runCatching {
                                                    NeteaseApi.removeTracks(
                                                        context,
                                                        neteaseSheetId,
                                                        listOf(trackId)
                                                    )
                                                }.onSuccess {
                                                    Toast.makeText(
                                                        context,
                                                        "已从歌单移除",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                    reloadNeteaseSheet()
                                                }.onFailure {
                                                    Toast.makeText(
                                                        context,
                                                        "移除失败：${it.message}",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                            }
                                        }
                                    }

                                    playlistId != null -> {
                                        playlists.removeSong(playlistId, song.key)
                                        Toast.makeText(context, "已从歌单移除", Toast.LENGTH_SHORT)
                                            .show()
                                    }
                                }
                            }
                        )
                    }
                }
                SongActionSheet(
                    title = song.title,
                    actions = actions,
                    onDismiss = { actionTarget = null }
                )
            }

            // 编辑歌词：手改后永久保存，本地歌曲尽量写入文件元数据，播放时优先使用
            val rubySong = furiganaSong
            if (rubySong != null) {
                FuriganaEditorDialog(
                    song = rubySong,
                    lyrics = player.lyrics,
                    onDismiss = { furiganaSong = null },
                    loadLyrics = { player.loadLyricsForEdit(it) },
                    onSave = { marked ->
                        furiganaSong = null
                        scope.launch {
                            val wrote = withContext(Dispatchers.IO) {
                                LyricsEditor.save(context, rubySong, marked)
                            }
                            player.refreshLyrics(rubySong)
                            val msg = when {
                                wrote -> "已保存歌词并写入文件"
                                rubySong.onlineId != null -> "已保存歌词"
                                else -> "已保存歌词（仅保存在 Mizu 内）"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRestore = {
                        FuriganaOverrides.clear(context, rubySong.key)
                        player.refreshLyrics(rubySong)
                        Toast.makeText(context, "已清除自定义歌词", Toast.LENGTH_SHORT).show()
                        furiganaSong = null
                    }
                )
            }

            // 多个下载目录：先选目录
            val downloadPick = downloadSong
            if (downloadPick != null) {
                AppBottomSheetList(
                    title = "选择下载目录",
                    onDismiss = {
                        downloadSong = null
                        downloadTargets = emptyList()
                    }
                ) {
                    downloadTargets.forEach { downloadTarget ->
                        AppBottomSheetItem(
                            onClick = {
                                downloadSong = null
                                downloadTargets = emptyList()
                                downloadTo(downloadPick, downloadTarget)
                            }
                        ) {
                            Text(
                                text = downloadTarget.label,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 匹配网络歌曲：选择匹配方式（查看匹配结果 / 自动匹配 / 输入分享链接）
            val matchingSong = matchMenuSong
            if (matchingSong != null) {
                val matchedOnline = OnlineMatchStore.get(context, matchingSong.key)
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
                                openPlayer(0)
                            }
                        ) {
                            GlyphIcon(glyph = Glyph.Play, color = SaltTheme.colors.subText)
                            Spacer(modifier = Modifier.width(12.dp))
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
                            startAutoMatch(listOf(matchingSong))
                        }
                    ) {
                        GlyphIcon(glyph = Glyph.Refresh, color = SaltTheme.colors.subText)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(text = "自动匹配", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                    AppBottomSheetItem(
                        onClick = {
                            matchMenuSong = null
                            matchLinkSong = matchingSong
                        }
                    ) {
                        GlyphIcon(glyph = Glyph.Link, color = SaltTheme.colors.subText)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(text = "输入分享链接", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    }
                }
            }

            // 输入分享链接：解析各平台链接后手动绑定
            val linkingSong = matchLinkSong
            if (linkingSong != null) {
                TextInputDialog(
                    title = "输入分享链接",
                    hint = "粘贴网易云 / QQ 音乐 / 酷我 / 酷狗歌曲链接",
                    onDismiss = { matchLinkSong = null },
                    onConfirm = { text ->
                        matchLinkSong = null
                        if (text.isBlank()) {
                            Toast.makeText(context, "链接不能为空", Toast.LENGTH_SHORT).show()
                        } else {
                            scope.launch {
                                val parsed = withContext(Dispatchers.IO) {
                                    runCatching { OnlineShareLink.parse(text) }.getOrNull()
                                }
                                if (parsed == null) {
                                    Toast.makeText(context, "无法识别该链接", Toast.LENGTH_LONG).show()
                                } else {
                                    OnlineMatchStore.put(
                                        context,
                                        linkingSong.key,
                                        OnlineShareLink.manualOnlineSong(linkingSong, parsed)
                                    )
                                    Toast.makeText(context, "已绑定网络歌曲", Toast.LENGTH_SHORT)
                                        .show()
                                }
                            }
                        }
                    }
                )
            }

            // 自动匹配进度弹窗
            matchProgress?.let { p ->
                MatchProgressDialog(done = p.done, total = p.total)
            }

            // 匹配结果弹窗：有失败歌曲时提示，可点「查看」进入失败列表
            val failedCount = matchResultFailures
            if (failedCount != null) {
                MatchResultDialog(
                    failedCount = failedCount,
                    onDismiss = { matchResultFailures = null },
                    onView = {
                        matchResultFailures = null
                        exitSelection()
                        searchOpen = false
                        onlineSearchOpen = false
                        navBackward = false
                        matchFailedOpen = true
                    }
                )
            }

            val infoText = playInfoMessage
            val infoTarget = playInfoSong
            if (infoText != null && infoTarget != null) {
                val detailLines = remember(infoText) {
                    infoText.lines().filterNot {
                        it.startsWith("标题：") || it.startsWith("艺术家：")
                    }.filter { it.isNotBlank() }
                }
                var savingLyrics by remember(infoTarget.key) { mutableStateOf(false) }
                PlayInfoDialog(
                    title = infoTarget.title,
                    artist = infoTarget.artist,
                    details = detailLines,
                    savingLyrics = savingLyrics,
                    onSaveLyrics = {
                        if (!savingLyrics) {
                            savingLyrics = true
                            scope.launch {
                                val currentLyrics = if (player.current?.key == infoTarget.key) player.lyrics else null
                                val lyricsData = currentLyrics ?: player.loadLyricsForEdit(infoTarget)
                                savingLyrics = false
                                if (lyricsData == null) {
                                    Toast.makeText(context, "这首歌还没有歌词", Toast.LENGTH_SHORT).show()
                                } else {
                                    val text = FuriganaOverrides.toLrc(lyricsData) { emptyList() }
                                    val ok = withContext(Dispatchers.IO) {
                                        saveLyricsToDownloads(context, infoTarget, text)
                                    }
                                    Toast.makeText(
                                        context,
                                        if (ok) "已保存到 Download 目录" else "保存歌词文件失败",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    },
                    onDismiss = {
                        playInfoMessage = null
                        playInfoSong = null
                    }
                )
            }

            // 系统悬浮窗歌词：展开播放页或暂停时淡出
            // 一起听模式下有一方未加载完成时点击播放的提示
            interconnect.syncBlockedDialog?.let { message ->
                MessageDialog(
                    title = "无法开始播放",
                    message = message,
                    onDismiss = { interconnect.dismissSyncBlockedDialog() }
                )
            }

            LyricOverlayWindow(
                controller = player,
                settings = overlaySettings,
                hidden = (overlayMounted && inForeground) || !player.isPlaying,
                highlightColor = SaltTheme.colors.highlight,
                secondaryColor = SaltTheme.colors.subText
            )

            // 顶部进度条：与悬浮窗歌词同样的出现条件
            ProgressBarOverlayWindow(
                controller = player,
                settings = progressSettings,
                hidden = (overlayMounted && inForeground) || !player.isPlaying,
                highlightColor = SaltTheme.colors.highlight
            )

            // 更新提示：下载途中允许关掉，下载与安装由 UpdateManager 自己接着做
            val updateInfo = update.latest
            if (update.dialogVisible && updateInfo != null) {
                UpdateDialog(
                    info = updateInfo,
                    progress = update.progress,
                    downloading = update.downloading,
                    onDismiss = { update.dialogVisible = false },
                    onUpdate = { update.download() }
                )
            }

            // 组件边框调试层：淡红细框描出所有 Composable 节点
            DebugLayoutBoundsOverlay()

            // 界面拾取浮窗：排查某些可疑遮挡层时用，默认关闭
            val density = LocalDensity.current
            val imeBottom = with(density) { WindowInsets.ime.getBottom(this) }
            val imeByCompose = WindowInsets.isImeVisible
            DebugPickOverlay(
                info = {
                    listOf(
                        "页面：${current.label}" +
                            (openedPlaylist?.let { " / 歌单《${it.name}》" } ?: "") +
                            (settingsSubPage?.let { " / ${it.title}" } ?: ""),
                        "搜索页：$searchOpen　联网搜索页：$onlineSearchOpen",
                        "播放浮层挂载：$overlayMounted　进度：${progress.value}",
                        "底栏顶边 barTop：${metrics.barTop}",
                        "键盘 Compose：$imeByCompose　View：${ImeState.visible}" +
                            "　imeBottom：${imeBottom}px",
                        "系统悬浮歌词：启用=${overlaySettings.style.enabled}"
                    )
                },
                onDisable = { DebugFlags.setBubbleEnabled(context, false) }
            )
        }
    }
}
