@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.zIndex
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.DesktopPlayer
import com.rainw.mizu.desktop.data.NeteaseAccount
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.SidebarKeyStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/** 设置页的子页面；null 表示停留在设置列表 */
enum class DesktopSettingsSub(val title: String) {
    About("关于"),
    Netease("网易云账号"),
    LyricStyle("歌词样式"),
    SidebarKeys("自定义侧栏按键"),
    Debug("功能调试"),
    Stats("听歌统计"),
    Licenses("开源许可"),
    LicenseDetail("许可证")
}

/** 听歌统计子页面：听歌时长（按小时显示）、互联次数与播放次数 */
@Composable
fun StatsSubPage(stats: com.rainw.mizu.desktop.data.ListenStatsStore) {
    val revision = stats.revision
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SectionTitle("听歌统计")
        SettingRow(
            title = "听歌时长",
            sub = remember(revision) {
                com.rainw.mizu.desktop.data.formatListenHours(stats.totalListenMs())
            },
            onClick = null,
            showArrow = false
        )
        SettingRow(
            title = "互联次数",
            sub = remember(revision) { "${stats.totalConnects()} 次" },
            onClick = null,
            showArrow = false
        )
        SettingRow(
            title = "累计播放",
            sub = remember(revision) { "${stats.totalPlays()} 次" },
            onClick = null,
            showArrow = false
        )
        SettingRow(
            title = "已记录歌曲",
            sub = remember(revision) { "${stats.trackedSongCount()} 首" },
            onClick = null,
            showArrow = false
        )
        SettingTip("将设备设为“我的设备”后，互联时会与其同步并共享数据")
    }
}

/** 网易云账号子页面：登录 / 退出登录 + 心动模式设置（移植自安卓 NeteaseAccountPage） */
@Composable
fun NeteaseAccountSubPage(
    settings: SettingsStore,
    player: DesktopPlayer,
    onMessage: (String) -> Unit
) {
    var loginOpen by remember { mutableStateOf(false) }
    val profile = NeteaseAccount.profile
    val scrollState = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().smoothScroll(scrollState).verticalScroll(scrollState)) {
        SectionTitle("账号")
        SettingRow(
            title = "网易云账号",
            sub = if (NeteaseAccount.loggedIn) {
                "已登录" + (profile?.nickname?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            } else {
                "未登录，点此登录"
            },
            onClick = { loginOpen = true }
        )
        if (NeteaseAccount.loggedIn) {
            SettingRow(
                title = "退出登录",
                onClick = {
                    NeteaseAccount.logout()
                    onMessage("已退出登录")
                }
            )
        }
        SectionTitle("心动模式")
        SettingSwitcherRow(
            state = settings.heartbeatEnabled,
            onChange = { enabled ->
                settings.updateHeartbeatEnabled(enabled)
                if (!enabled && player.heartbeatMode) player.useHeartbeatMode(false)
            },
            text = "心动模式",
            sub = "在播放队列下方开启"
        )
        SettingSwitcherRow(
            state = settings.heartbeatDedupe,
            onChange = { settings.updateHeartbeatDedupe(it) },
            text = "心动模式去重",
            sub = "适量去除些在歌单已有的歌"
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
    if (loginOpen) {
        NeteaseLoginDialog(
            onDismiss = { loginOpen = false },
            onMessage = onMessage
        )
    }
}

/** 侧栏按键设置项 */
private data class DesktopSidebarKeyItem(
    val id: String,
    val defaultLabel: String,
    val glyph: Glyph,
    val isMore: Boolean
)

private val DesktopSidebarPages: List<DesktopSidebarKeyItem> = listOf(
    DesktopSidebarKeyItem("Library", "媒体库", Glyph.Note, false),
    DesktopSidebarKeyItem("Playlists", "歌单", Glyph.LibraryMusic, false),
    DesktopSidebarKeyItem("Ranking", "排行榜", Glyph.Chart, false),
    DesktopSidebarKeyItem("Search", "搜索", Glyph.Search, false),
    DesktopSidebarKeyItem("Queue", "播放队列", Glyph.ListBullet, false),
    DesktopSidebarKeyItem("History", "历史", Glyph.History, false),
    DesktopSidebarKeyItem("Interconnect", "互联", Glyph.Wifi, false),
    DesktopSidebarKeyItem("Settings", "设置", Glyph.Settings, false),
    DesktopSidebarKeyItem("About", "关于", Glyph.Info, false)
)

private val SidebarKeyRowHeight = 60.dp

private fun buildDesktopSidebarItems(order: List<String>): List<DesktopSidebarKeyItem> {
    val pages = DesktopSidebarPages.associateBy { it.id }
    return order.mapNotNull { id ->
        if (id == SidebarKeyStore.MoreId) {
            DesktopSidebarKeyItem(id, "更多", Glyph.More, true)
        } else {
            pages[id]
        }
    }
}

/** 自定义侧栏按键页：长按拖动排序，点击可改名、隐藏或收起到“更多” */
@Composable
fun SidebarKeysSubPage() {
    val config = SidebarKeyStore.config
    val items = remember(config.order) { buildDesktopSidebarItems(config.order) }
    val normalCount = items.count { !it.isMore }
    val hasCollapsed = config.collapsed.any { id -> id != SidebarKeyStore.MoreId }
    val listState = rememberLazyListState()
    val rowHeightPx = with(LocalDensity.current) { SidebarKeyRowHeight.toPx() }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var dragPointerY by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val hotZonePx = with(density) { 72.dp.toPx() }
    val maxAutoScrollSpeed = with(density) { 380.dp.toPx() }
    var editingId by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        autoScrollForDrag(
            listState = listState,
            pointerYProvider = { dragPointerY },
            hotZonePx = hotZonePx,
            maxSpeedPxPerSec = maxAutoScrollSpeed
        ) { actual -> dragOffset += actual }
    }

    // 拖动位移钳在视口内：排序目标用它，指针拖出窗口外时目标停在边界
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
        Text(
            text = "长按拖动可排序，点击可进行更多设置",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).smoothScroll(listState),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(
                count = items.size,
                key = { index -> items[index].id }
            ) { index ->
                val item = items[index]
                val enabled = !item.isMore || hasCollapsed
                val targetIndex = if (dragIndex >= 0) {
                    (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                        .coerceIn(0, (normalCount - 1).coerceAtLeast(0))
                } else {
                    -1
                }
                val shiftTarget = when {
                    dragIndex < 0 || item.isMore || index == dragIndex -> 0f
                    dragIndex < targetIndex && index in (dragIndex + 1)..targetIndex ->
                        -rowHeightPx

                    targetIndex < dragIndex && index in targetIndex until dragIndex ->
                        rowHeightPx

                    else -> 0f
                }
                val shift by animateFloatAsState(
                    targetValue = shiftTarget,
                    animationSpec = tween(160),
                    label = "desktopSidebarKeyShift$index"
                )
                val dragging = dragIndex == index
                val label = config.labelOf(item.id, item.defaultLabel)
                val status = when {
                    config.isHidden(item.id) -> "已隐藏"
                    !item.isMore && config.isCollapsed(item.id) -> "已收起"
                    else -> ""
                }
                val contentColor = if (enabled) {
                    SaltTheme.colors.text
                } else {
                    SaltTheme.colors.subText.copy(alpha = 0.45f)
                }
                HoverRow(
                    onClick = { if (enabled) editingId = item.id },
                    enabled = enabled,
                    corner = 10.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(SidebarKeyRowHeight)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            // 只钳被拖的行；普通行（含边界处半截显示的）保持原样
                            translationY = if (dragging) {
                                clampDragTranslation(listState, index, rowHeightPx, dragOffset)
                            } else {
                                shift
                            }
                        }
                        .background(if (dragging) SaltTheme.colors.subBackground else Color.Transparent)
                        .then(
                            if (!item.isMore) {
                                Modifier.pointerInput(item.id) {
                                    detectShortLongPressDrag(
                                        onDragStart = {
                                            dragIndex = index
                                            dragOffset = 0f
                                            val rowOffset = listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.index == index }?.offset ?: 0
                                            dragPointerY = rowOffset.toFloat()
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount.y
                                            val rowOffset = listState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.index == dragIndex }?.offset
                                            if (rowOffset != null) {
                                                dragPointerY = rowOffset + change.position.y
                                            }
                                        },
                                        onDragEnd = {
                                            if (dragIndex >= 0) {
                                                val target = (dragIndex + (clampedDragOffset / rowHeightPx).roundToInt())
                                                    .coerceIn(0, (normalCount - 1).coerceAtLeast(0))
                                                items.getOrNull(dragIndex)?.let { SidebarKeyStore.move(it.id, target) }
                                            }
                                            dragIndex = -1
                                            dragOffset = 0f
                                        },
                                        onDragCancel = {
                                            dragIndex = -1
                                            dragOffset = 0f
                                        }
                                    )
                                }
                            } else {
                                Modifier
                            }
                        )
                ) {
                    GlyphIcon(glyph = item.glyph, color = contentColor)
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = label,
                        color = contentColor,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (status.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = status, color = SaltTheme.colors.subText, fontSize = 12.sp)
                    }
                }
            }
            item {
                Spacer(modifier = Modifier.height(12.dp))
                SettingsResetButton(onClick = { confirmReset = true })
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = "恢复默认设置",
            message = "确定要把侧栏按键恢复为默认设置吗？",
            onConfirm = {
                SidebarKeyStore.reset()
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }

    val editingItem = editingId?.let { id -> items.firstOrNull { it.id == id } }
    if (editingItem != null) {
        SidebarKeyDetailDialog(
            item = editingItem,
            currentLabel = config.labelOf(editingItem.id, editingItem.defaultLabel),
            hidden = config.isHidden(editingItem.id),
            collapsed = config.isCollapsed(editingItem.id),
            onDismiss = { editingId = null },
            onConfirm = { label, hidden, collapsed ->
                SidebarKeyStore.applyEdit(
                    id = editingItem.id,
                    label = label,
                    defaultLabel = editingItem.defaultLabel,
                    hidden = hidden,
                    collapsed = collapsed
                )
                editingId = null
            }
        )
    }
}

@Composable
private fun SidebarKeyDetailDialog(
    item: DesktopSidebarKeyItem,
    currentLabel: String,
    hidden: Boolean,
    collapsed: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (label: String, hidden: Boolean, collapsed: Boolean) -> Unit
) {
    var labelInput by remember(item.id) { mutableStateOf(currentLabel) }
    var hiddenState by remember(item.id) { mutableStateOf(hidden) }
    var collapsedState by remember(item.id) { mutableStateOf(collapsed) }
    var showSettingsReminder by remember { mutableStateOf(false) }
    // 确认时先记录待提交内容，等 AppDialog 退场动画播完再由 onDismiss 统一提交并关闭
    var pendingConfirm by remember {
        mutableStateOf<Triple<String, Boolean, Boolean>?>(null)
    }
    AppDialog(onDismiss = {
        pendingConfirm?.let { (label, hiddenValue, collapsedValue) ->
            pendingConfirm = null
            onConfirm(label, hiddenValue, collapsedValue)
        }
        onDismiss()
    }) { close ->
        Column(
            modifier = Modifier
                .width(340.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = "按键设置", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = "默认名称：${item.defaultLabel}", color = SaltTheme.colors.subText, fontSize = 12.sp)
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "显示名称（留空恢复默认）",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.background)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (labelInput.isEmpty()) {
                    Text(text = item.defaultLabel, color = SaltTheme.colors.subText, fontSize = 15.sp)
                }
                BasicTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = SaltTheme.colors.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus()
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            ItemSwitcher(
                state = hiddenState,
                onChange = { checked ->
                    hiddenState = checked
                    if (checked) {
                        collapsedState = false
                        if (item.id == "Settings") showSettingsReminder = true
                    }
                },
                text = "隐藏"
            )
            if (!item.isMore) {
                ItemSwitcher(
                    state = collapsedState,
                    onChange = { checked ->
                        collapsedState = checked
                        if (checked) hiddenState = false
                    },
                    text = "收起"
                )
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
                    onClick = {
                        pendingConfirm = null
                        close()
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                DialogActionButton(
                    text = "确定",
                    color = SaltTheme.colors.highlight,
                    onClick = {
                        pendingConfirm = Triple(labelInput, hiddenState, collapsedState)
                        close()
                    }
                )
            }
        }
    }
    if (showSettingsReminder) {
        AppDialog(onDismiss = { showSettingsReminder = false }) { close ->
            Column(
                modifier = Modifier
                    .width(340.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(20.dp)
            ) {
                Text(text = "提示", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SaltTheme.colors.highlight.copy(alpha = 0.14f))
                        .padding(14.dp)
                ) {
                    Text(
                        text = "隐藏设置选项后可通过点击侧栏底部的版本信息进入设置。记好了，不然就回不来了。",
                        color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    DialogActionButton(
                        text = "知道了",
                        color = SaltTheme.colors.highlight,
                        onClick = close
                    )
                }
            }
        }
    }
}

/** 功能调试子页（移植自安卓 DebugPage，省略界面拾取两项） */
@Composable
fun DebugSubPage(
    settings: SettingsStore,
    onTriggerUpdate: () -> Unit,
    onClearPlayback: () -> Unit,
    onDedupeSongs: () -> Unit
) {
    var sheetOpen by remember { mutableStateOf(false) }
    if (sheetOpen) {
        AppBottomSheetList(title = "底部菜单测试", onDismiss = { sheetOpen = false }) {
            repeat(12) { index ->
                AppBottomSheetItem(onClick = { sheetOpen = false }) {
                    Text(
                        text = "测试项 ${index + 1}",
                        color = SaltTheme.colors.text,
                        fontSize = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
    val scrollState = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().smoothScroll(scrollState).verticalScroll(scrollState)) {
        SectionTitle("更新")
        SettingRow(
            title = "手动触发更新弹窗",
            onClick = onTriggerUpdate
        )
        SectionTitle("播放")
        SettingRow(
            title = "清除播放状态",
            onClick = onClearPlayback
        )
        SectionTitle("播放器背景")
        SettingSwitcherRow(
            state = settings.experimentalPlayerBackground,
            onChange = { settings.updateExperimentalPlayerBackground(it) },
            text = "实验性播放器背景优化",
            sub = "还没研究明白背景该怎么做"
        )
        SectionTitle("媒体库")
        SettingRow(
            title = "去除重复歌曲",
            onClick = onDedupeSongs
        )
        SectionTitle("底部菜单")
        SettingRow(
            title = "底部菜单测试",
            onClick = { sheetOpen = true }
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

/** 设置页里的恢复默认按钮：与安卓 ResetDefaultsButton 一致 */
@Composable
private fun SettingsResetButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SaltTheme.colors.subBackground)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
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
