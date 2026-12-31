package com.rainw.saltui.ui.pages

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.data.SidebarKeyStore
import com.rainw.saltui.ui.AppCenterDialog
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.PressRippleArea
import com.rainw.saltui.ui.SaltPage
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/** 拖动排序时每行高度，用来换算目标位置 */
private val SidebarKeyRowHeight = 60.dp

/** 侧栏按键设置项 */
private data class SidebarKeyItem(
    val id: String,
    val defaultLabel: String,
    val glyph: Glyph,
    val isMore: Boolean
)

/** 根据当前顺序生成按键列表，“更多”键永远在最后 */
private fun buildSidebarKeyItems(order: List<String>): List<SidebarKeyItem> {
    val pages = SaltPage.entries.associateBy { it.name }
    return order.mapNotNull { id ->
        if (id == SidebarKeyStore.MoreId) {
            SidebarKeyItem(id, "更多", Glyph.More, true)
        } else {
            pages[id]?.let { page ->
                SidebarKeyItem(id, page.label, page.glyph, false)
            }
        }
    }
}

/**
 * 自定义侧栏按键页：展示所有可用按键，长按拖动排序（手感与播放队列一致），
 * 点击按键弹出详情菜单，可改显示名称、隐藏或收起到“更多”。
 */
@OptIn(UnstableSaltUiApi::class)
@Composable
fun SidebarKeysPage() {
    val config = SidebarKeyStore.config
    val items = remember(config.order) { buildSidebarKeyItems(config.order) }
    val normalCount = items.count { !it.isMore }
    val hasCollapsed = config.collapsed.any { id -> id != SidebarKeyStore.MoreId }
    val listState = rememberLazyListState()
    val rowHeightPx = with(LocalDensity.current) { SidebarKeyRowHeight.toPx() }
    val haptic = LocalHapticFeedback.current
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    // 拖到列表上下边缘时自动滚动；列表滚了多少就补偿拖动位移，让手指下的行保持不动
    LaunchedEffect(dragIndex) {
        if (dragIndex < 0) return@LaunchedEffect
        while (isActive) {
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.index == dragIndex }
            if (item != null) {
                val visualTop = item.offset + dragOffset
                val visualBottom = visualTop + item.size
                val edge = rowHeightPx * 1.1f
                val scroll = when {
                    visualTop < info.viewportStartOffset + edge ->
                        -((info.viewportStartOffset + edge - visualTop) / 4f)
                            .coerceIn(-rowHeightPx * 0.8f, 0f)

                    visualBottom > info.viewportEndOffset - edge ->
                        ((visualBottom - info.viewportEndOffset + edge) / 4f)
                            .coerceIn(0f, rowHeightPx * 0.8f)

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
        Text(
            text = "长按拖动可排序，点击可进行更多设置",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            items(
                count = items.size,
                key = { index -> items[index].id }
            ) { index ->
                val item = items[index]
                val enabled = !item.isMore || hasCollapsed
                val targetIndex = if (dragIndex >= 0) {
                    (dragIndex + (dragOffset / rowHeightPx).roundToInt())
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
                    label = "sidebarKeyShift$index"
                )
                val dragging = dragIndex == index
                val label = config.labelOf(item.id, item.defaultLabel)
                val status = when {
                    config.isHidden(item.id) -> "已隐藏"
                    !item.isMore && config.isCollapsed(item.id) -> "已收起"
                    else -> ""
                }
                SidebarKeyRow(
                    item = item,
                    label = label,
                    status = status,
                    enabled = enabled,
                    dragging = dragging,
                    dragOffset = if (dragging) dragOffset else shift,
                    canDrag = !item.isMore,
                    onDragStart = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        dragIndex = index
                        dragOffset = 0f
                    },
                    onDrag = { dragOffset += it },
                    onDragEnd = {
                        if (dragIndex >= 0) {
                            val target = (dragIndex + (dragOffset / rowHeightPx).roundToInt())
                                .coerceIn(0, (normalCount - 1).coerceAtLeast(0))
                            items.getOrNull(dragIndex)?.let { SidebarKeyStore.move(it.id, target) }
                        }
                        dragIndex = -1
                        dragOffset = 0f
                    },
                    onClick = {
                        if (enabled) editingId = item.id
                    }
                )
            }
            item {
                Spacer(modifier = Modifier.height(12.dp))
                ResetDefaultsButton(onClick = { confirmReset = true })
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
private fun SidebarKeyRow(
    item: SidebarKeyItem,
    label: String,
    status: String,
    enabled: Boolean,
    dragging: Boolean,
    dragOffset: Float,
    canDrag: Boolean,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onClick: () -> Unit
) {
    val contentColor = if (enabled) SaltTheme.colors.text else SaltTheme.colors.subText.copy(alpha = 0.45f)
    val interaction = remember { MutableInteractionSource() }
    val rowContent: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(10.dp))
                .background(if (dragging) SaltTheme.colors.subBackground else Color.Transparent)
                .then(
                    if (enabled) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick
                        )
                    } else {
                        Modifier
                    }
                )
                .then(
                    if (canDrag) {
                        Modifier.pointerInput(item.id) {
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
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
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
                Text(
                    text = status,
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
        }
    }
    val rowModifier = Modifier
        .fillMaxWidth()
        .height(SidebarKeyRowHeight)
        .zIndex(if (dragging) 1f else 0f)
        .graphicsLayer { translationY = dragOffset }
    if (enabled) {
        PressRippleArea(modifier = rowModifier) { rowContent() }
    } else {
        Box(modifier = rowModifier) { rowContent() }
    }
}

/** 按键详情菜单：改名、隐藏、收起；“更多”键只能改名和隐藏 */
@OptIn(UnstableSaltUiApi::class)
@Composable
private fun SidebarKeyDetailDialog(
    item: SidebarKeyItem,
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
    AppCenterDialog(onDismissRequest = onDismiss) { close ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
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
                    Text(
                        text = item.defaultLabel,
                        color = SaltTheme.colors.subText,
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = labelInput,
                    onValueChange = { labelInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = SaltTheme.colors.text, fontSize = 15.sp),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            PressRippleArea {
                ItemSwitcher(
                    state = hiddenState,
                    onChange = { checked ->
                        hiddenState = checked
                        if (checked) {
                            collapsedState = false
                            // 隐藏设置键时重点提醒：还可从侧栏标题或底部版本信息进入设置
                            if (item.id == SaltPage.Settings.name) showSettingsReminder = true
                        }
                    },
                    text = "隐藏"
                )
            }
            if (!item.isMore) {
                PressRippleArea {
                    ItemSwitcher(
                        state = collapsedState,
                        onChange = { checked ->
                            collapsedState = checked
                            if (checked) hiddenState = false
                        },
                        text = "收起"
                    )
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
                    fontSize = 15.sp,
                    onClick = { close {} }
                )
                Spacer(modifier = Modifier.width(8.dp))
                DialogActionButton(
                    text = "确定",
                    color = SaltTheme.colors.highlight,
                    fontSize = 15.sp,
                    onClick = { close { onConfirm(labelInput, hiddenState, collapsedState) } }
                )
            }
        }
    }
    if (showSettingsReminder) {
        AppCenterDialog(onDismissRequest = { showSettingsReminder = false }) { close ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(20.dp)
            ) {
                Text(text = "提示", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(12.dp))
                // 高亮提醒文字：浅强调色底块 + 强调色文字，避免用户隐藏设置后找不到入口
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SaltTheme.colors.highlight.copy(alpha = 0.14f))
                        .padding(14.dp)
                ) {
                    Text(
                        text = "隐藏设置选项后可通过点击侧栏的“Mizu”或底部版本信息进入设置。记好了，不然就回不来了。",
                        color = SaltTheme.colors.highlight,
                        fontSize = 15.sp,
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
                        fontSize = 15.sp,
                        onClick = { close {} }
                    )
                }
            }
        }
    }
}
