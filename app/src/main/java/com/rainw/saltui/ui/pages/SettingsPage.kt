package com.rainw.saltui.ui.pages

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
import com.rainw.saltui.data.LibraryState
import com.rainw.saltui.data.LyricOverlaySettings
import com.rainw.saltui.data.MediaFolderStore
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.UpdateManager
import kotlinx.coroutines.launch

/** 设置页的子页面；null 表示停留在设置列表 */
enum class SettingsSub(val title: String) {
    Overlay("悬浮窗歌词"),
    LyricStyle("歌词样式"),
    Debug("功能调试")
}

@OptIn(UnstableSaltUiApi::class)
@Composable
fun SettingsPage(
    isDark: Boolean,
    followSystem: Boolean,
    onDarkChange: (Boolean) -> Unit,
    onFollowSystemChange: (Boolean) -> Unit,
    overlaySettings: LyricOverlaySettings,
    library: LibraryState,
    update: UpdateManager,
    subPage: SettingsSub?,
    onOpenSubPage: (SettingsSub) -> Unit
) {
    // 子页面的标题与返回键由外层顶栏承担，这里只渲染内容
    when (subPage) {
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

        SettingsSub.Debug -> {
            DebugPage(onTriggerUpdate = { update.showLatestAnyway() })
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
    if (lyricSourceOpen) {
        LyricSourceDialog(
            current = lyricSource,
            onPick = { value ->
                lyricSource = value
                OnlinePrefs.setLyricSource(context, value)
                lyricSourceOpen = false
            },
            onDismiss = { lyricSourceOpen = false }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { SectionTitle(text = "媒体文件夹（白名单）") }
        items(
            count = library.folders.size,
            key = { index -> library.folders[index] }
        ) { index ->
            val folder = library.folders[index]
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
        item {
            ItemButton(
                onClick = { picker.launch(null) },
                text = "添加文件夹"
            )
        }
        // 只在读取中或出错时显示提示，不显示使用说明
        if (library.message.isNotEmpty()) {
            item { ItemTip(text = library.message) }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "悬浮窗") }
        item {
            Item(
                onClick = { onOpenSubPage(SettingsSub.Overlay) },
                text = "悬浮窗歌词",
                sub = if (overlaySettings.style.enabled) "已开启" else "未开启",
                arrowType = ItemArrowType.Arrow
            )
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "歌词") }
        item {
            Item(
                onClick = { onOpenSubPage(SettingsSub.LyricStyle) },
                text = "歌词样式",
                sub = "字号、行距、按压动画",
                arrowType = ItemArrowType.Arrow
            )
        }
        item {
            Item(
                onClick = { lyricSourceOpen = true },
                text = "联网歌词优先源",
                sub = lyricSourceLabel(lyricSource),
                arrowType = ItemArrowType.Arrow
            )
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "外观") }
        item {
            ItemSwitcher(
                state = followSystem,
                onChange = onFollowSystemChange,
                text = "跟随系统深色模式"
            )
        }
        item {
            ItemSwitcher(
                state = isDark,
                onChange = onDarkChange,
                text = "深色主题"
            )
        }
        item {
            Item(
                onClick = {},
                text = "强调色",
                sub = "SaltUI 默认",
                arrowType = ItemArrowType.None
            )
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "更新") }
        item {
            ItemSwitcher(
                state = update.autoCheck,
                onChange = { update.updateAutoCheck(it) },
                text = "自动检查更新"
            )
        }
        item {
            Item(
                onClick = { update.check(manual = true) },
                text = "立即检查更新",
                sub = if (update.checking) "正在检查…" else "当前版本 ${update.currentVersion}",
                arrowType = ItemArrowType.None
            )
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "调试") }
        item {
            Item(
                onClick = { onOpenSubPage(SettingsSub.Debug) },
                text = "功能调试",
                sub = "调试用功能",
                arrowType = ItemArrowType.Arrow
            )
        }
    }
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
    val background by animateColorAsState(
        targetValue = if (pressed) SaltTheme.colors.stroke else SaltTheme.colors.subBackground,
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
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "确认",
                    color = SaltTheme.colors.highlight,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onConfirm
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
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

/** 歌词优先源选择弹窗 */
@Composable
private fun LyricSourceDialog(
    current: String,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        "auto" to "自动（跟歌曲原平台）",
        "wy" to "网易云",
        "kw" to "酷我",
        "tx" to "QQ音乐",
        "kg" to "酷狗"
    )
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(vertical = 12.dp)
        ) {
            Text(
                text = "联网歌词优先源",
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "联网播放时只从这个平台找同一首歌的歌词；「自动」跟歌曲原来的平台取词。",
                modifier = Modifier.padding(horizontal = 20.dp),
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            options.forEach { (value, label) ->
                val picked = value == current
                Text(
                    text = if (picked) "$label（当前）" else label,
                    color = if (picked) SaltTheme.colors.highlight else SaltTheme.colors.text,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onPick(value) }
                        )
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }
        }
    }
}
