package com.rainw.saltui.ui.pages

import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemButton
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.ItemTip
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.data.AccentColor
import com.rainw.saltui.data.AppIconStyle
import com.rainw.saltui.data.LibraryState
import com.rainw.saltui.data.ListenStatsStore
import com.rainw.saltui.data.formatListenHours
import com.rainw.saltui.data.LyricOverlaySettings
import com.rainw.saltui.data.MediaFolderStore
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.OverlayPermission
import com.rainw.saltui.data.ProgressBarSettings
import com.rainw.saltui.data.UpdateManager
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.MessageDialog
import com.rainw.saltui.ui.PressRippleArea
import com.rainw.saltui.ui.RippleColorLight
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 设置页的子页面；null 表示停留在设置列表 */
enum class SettingsSub(val title: String) {
    Netease("网易云账号"),
    Overlay("悬浮窗歌词"),
    ProgressBar("顶部进度条"),
    LyricStyle("歌词样式"),
    SidebarKeys("自定义侧栏按键"),
    Debug("功能调试"),
    Licenses("开源许可"),
    LicenseDetail("许可证")
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun SettingsPage(
    isDark: Boolean,
    followSystem: Boolean,
    onDarkChange: (Boolean) -> Unit,
    onFollowSystemChange: (Boolean) -> Unit,
    overlaySettings: LyricOverlaySettings,
    progressSettings: ProgressBarSettings,
    library: LibraryState,
    update: UpdateManager,
    subPage: SettingsSub?,
    onOpenSubPage: (SettingsSub) -> Unit,
    // 侧栏签名：显示在构建号上方的一行自定义文字
    signature: String,
    onSignatureChange: (String) -> Unit,
    // 调试页：清空当前播放状态
    onClearPlayback: () -> Unit,
    // 重新扫描白名单目录并清理失效条目
    onRefreshLibrary: () -> Unit,
    // 调试页：去除重复歌曲（先扫描再确认）
    onDedupeSongs: () -> Unit,
    // 网易云账号：登录态与登录成功 / 退出登录回调
    neteaseLoggedIn: Boolean,
    onNeteaseLogin: (String) -> Unit,
    onNeteaseLogout: () -> Unit,
    // 心动模式开关关闭时同步退出当前的心动模式
    onHeartbeatEnabledChange: (Boolean) -> Unit,
    // 统一统计
    stats: ListenStatsStore
) {
    // 子页面的标题与返回键由外层顶栏承担，这里只渲染内容
    when (subPage) {
        SettingsSub.Netease -> {
            NeteaseAccountPage(
                loggedIn = neteaseLoggedIn,
                onLogin = onNeteaseLogin,
                onLogout = onNeteaseLogout,
                onHeartbeatEnabledChange = onHeartbeatEnabledChange
            )
            return
        }

        SettingsSub.Overlay -> {
            LyricOverlayPage(
                settings = overlaySettings,
                themeHighlight = SaltTheme.colors.highlight
            )
            return
        }

        SettingsSub.LyricStyle -> {
            LyricStylePage()
            return
        }

        SettingsSub.SidebarKeys -> {
            SidebarKeysPage()
            return
        }

        SettingsSub.ProgressBar -> {
            ProgressBarPage(
                settings = progressSettings,
                themeHighlight = SaltTheme.colors.highlight
            )
            return
        }

        SettingsSub.Debug -> {
            DebugPage(
                onTriggerUpdate = { update.showLatestAnyway() },
                onClearPlayback = onClearPlayback,
                onDedupeSongs = onDedupeSongs
            )
            return
        }

        SettingsSub.Licenses -> {
            LicensesPageContent(onOpenDetail = { onOpenSubPage(SettingsSub.LicenseDetail) })
            return
        }

        SettingsSub.LicenseDetail -> {
            LicenseDetailPageContent()
            return
        }

        null -> Unit
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            MediaFolderStore.add(context, uri)
            scope.launch { library.reload() }
        }
    }

    LaunchedEffect(Unit) {
        if (library.songs.isEmpty() && !library.loading) library.reload()
    }

    var lyricSource by remember { mutableStateOf(OnlinePrefs.lyricSource(context)) }
    var lyricSourceOpen by remember { mutableStateOf(false) }
    var defaultOnlineSearch by remember { mutableStateOf(OnlinePrefs.defaultOnlineSearch(context)) }
    var iconStyle by remember { mutableStateOf(AppIconStyle.current(context)) }
    var iconDialogOpen by remember { mutableStateOf(false) }
    var accentDialogOpen by remember { mutableStateOf(false) }
    var signatureDialogOpen by remember { mutableStateOf(false) }
    var statsDialogOpen by remember { mutableStateOf(false) }
    if (statsDialogOpen) {
        val statsRevision = stats.revision
        MessageDialog(
            title = "听歌统计",
            message = remember(statsRevision) {
                buildString {
                    appendLine("听歌时长：${formatListenHours(stats.totalListenMs())}")
                    appendLine("互联次数：${stats.totalConnects()} 次")
                    appendLine("累计播放：${stats.totalPlays()} 次")
                    append("已记录歌曲：${stats.trackedSongCount()} 首")
                }
            },
            onDismiss = { statsDialogOpen = false }
        )
    }
    if (signatureDialogOpen) {
        TextInputDialog(
            title = "签名",
            hint = "请输入签名",
            description = "在侧栏下方显示自定义文本",
            initial = signature,
            onDismiss = { signatureDialogOpen = false },
            onConfirm = {
                onSignatureChange(it)
                signatureDialogOpen = false
            }
        )
    }
    if (iconDialogOpen) {
        AppOptionDialog(
            title = "应用图标",
            options = AppIconStyle.options,
            selected = iconStyle,
            onPick = { value ->
                iconStyle = value
                val applied = AppIconStyle.apply(context, value)
                // 桌面图标缓存很深，切完直接重启进程，让桌面重新读取入口
                if (applied) {
                    scope.launch {
                        delay(600)
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }
            },
            onDismissRequest = { iconDialogOpen = false }
        )
    }
    if (accentDialogOpen) {
        OverlayColorDialog(
            initial = if (AccentColor.customized) {
                Color(AccentColor.argb)
            } else {
                SaltTheme.colors.highlight
            },
            onDismiss = { accentDialogOpen = false },
            onConfirm = { picked ->
                AccentColor.set(context, picked.toArgb() or (0xFF shl 24))
                accentDialogOpen = false
            },
            showAlpha = false,
            onResetDefault = {
                AccentColor.set(context, null)
                accentDialogOpen = false
            }
        )
    }
    if (lyricSourceOpen) {
        AppOptionDialog(
            title = "联网歌词优先源",
            message = "联网歌词时的歌词源。\n「自动」为跟随原平台。",
            options = listOf(
                "auto" to "自动",
                "wy" to "网易云（推荐）",
                "kw" to "酷我",
                "tx" to "QQ音乐",
                "kg" to "酷狗"
            ),
            selected = lyricSource,
            onPick = { value ->
                lyricSource = value
                OnlinePrefs.setLyricSource(context, value)
                lyricSourceOpen = false
            },
            onDismissRequest = { lyricSourceOpen = false }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { SectionTitle(text = "账号") }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.Netease) },
                    text = "网易云",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "媒体文件夹（白名单）") }
        items(
            count = library.folders.size,
            key = { index -> library.folders[index] }
        ) { index ->
            val folder = library.folders[index]
            RippleItem {
                Item(
                    onClick = {
                        MediaFolderStore.remove(context, folder)
                        scope.launch { library.reload() }
                    },
                    text = MediaFolderStore.displayName(folder),
                    sub = "点击移除此文件夹",
                    arrowType = ItemArrowType.None
                )
            }
        }
        item {
            RippleItem {
                ItemButton(
                    onClick = { picker.launch(null) },
                    text = "添加文件夹"
                )
            }
        }
        // 刷新：只有确实选了白名单目录时才出现（默认目录由 MediaStore 自己维护）
        if (library.folders.isNotEmpty()) {
            item {
                RippleItem {
                    ItemButton(
                        onClick = onRefreshLibrary,
                        text = "刷新"
                    )
                }
            }
        }
        // 只在读取中或出错时显示提示，不显示使用说明
        if (library.message.isNotEmpty()) {
            item { ItemTip(text = library.message) }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "悬浮窗") }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.Overlay) },
                    text = "悬浮窗歌词",
                    sub = if (overlaySettings.style.enabled) "已开启" else "未开启",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.ProgressBar) },
                    text = "顶部进度条",
                    sub = if (progressSettings.style.enabled) "已开启" else "未开启",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        // 部分小米机型权限已开但系统检测仍为未授权：只要软件认为没权限就提供手动确认入口
        if (!OverlayPermission.trusted && !Settings.canDrawOverlays(context)) {
            item {
                Text(
                    text = "我已打开权限",
                    color = SaltTheme.colors.highlight,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            OverlayPermission.trust(context)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "歌词") }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.LyricStyle) },
                    text = "歌词样式",
                    sub = "字号、行距、按压动画",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { lyricSourceOpen = true },
                    text = "联网歌词优先源",
                    sub = lyricSourceLabel(lyricSource),
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "搜索") }
        item {
            RippleItem {
                ItemSwitcher(
                    state = defaultOnlineSearch,
                    onChange = {
                        defaultOnlineSearch = it
                        OnlinePrefs.setDefaultOnlineSearch(context, it)
                    },
                    text = "默认使用联网搜索"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "外观") }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.SidebarKeys) },
                    text = "自定义侧栏按键",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                ItemSwitcher(
                    state = followSystem,
                    onChange = onFollowSystemChange,
                    text = "跟随系统深色模式"
                )
            }
        }
        item {
            RippleItem {
                ItemSwitcher(
                    state = isDark,
                    onChange = onDarkChange,
                    text = "深色主题"
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { accentDialogOpen = true },
                    text = "强调色",
                    sub = if (AccentColor.customized) {
                        String.format("#%06X", 0xFFFFFF and AccentColor.argb)
                    } else {
                        "SaltUI 默认"
                    },
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { iconDialogOpen = true },
                    text = "应用图标",
                    sub = "更改后可能会重启",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { signatureDialogOpen = true },
                    text = "签名",
                    sub = signature.ifBlank { "在侧栏下方显示自定义文本" },
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "统计") }
        item {
            val statsRevision = stats.revision
            RippleItem {
                Item(
                    onClick = { statsDialogOpen = true },
                    text = "听歌统计",
                    sub = remember(statsRevision) {
                        "听歌时长 ${formatListenHours(stats.totalListenMs())} · 互联 ${stats.totalConnects()} 次"
                    },
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "更新") }
        item {
            RippleItem {
                ItemSwitcher(
                    state = update.autoCheck,
                    onChange = { update.updateAutoCheck(it) },
                    text = "自动检查更新"
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { update.check(manual = true) },
                    text = "立即检查更新",
                    sub = if (update.checking) "正在检查…" else "当前版本 ${update.currentVersion}",
                    arrowType = ItemArrowType.None
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "调试") }
        item {
            RippleItem {
                Item(
                    onClick = { onOpenSubPage(SettingsSub.Debug) },
                    text = "功能调试",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
    }
}

/** 设置项统一叠一层和媒体列表一致的按压波浪 */
@Composable
private fun RippleItem(content: @Composable () -> Unit) {
    PressRippleArea { content() }
}

/** 分类标题：左侧内边距与 SaltUI 条目的内边距（16dp）对齐，不再额外缩进 */
@Composable
internal fun SectionTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 14.dp, bottom = 6.dp),
        color = SaltTheme.colors.subText,
        fontSize = 13.sp
    )
}

/** 恢复默认按钮：全宽圆角，按下时底色加深 */
@Composable
internal fun ResetDefaultsButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val light = SaltTheme.colors.background.luminance() > 0.5f
    val pressFill = if (light) RippleColorLight else Color(0xFF3A3A3C)
    val background by animateColorAsState(
        targetValue = if (pressed) pressFill else SaltTheme.colors.subBackground,
        animationSpec = tween(120),
        label = "resetBackground"
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "恢复默认设置",
            color = SaltTheme.colors.highlight,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

/** 二次确认弹窗：左侧取消为次要色，右侧确认为高亮色 */
@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确认",
    onConfirm: () -> Unit,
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
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = message,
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
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = confirmText,
                    color = SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = onConfirm
                )
            }
        }
    }
}

/** 歌词优先源的显示名 */
private fun lyricSourceLabel(value: String): String = when (value) {
    "wy" -> "网易云"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "自动（跟歌曲原平台）"
}
