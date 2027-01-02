@file:OptIn(
    com.moriafly.salt.ui.UnstableSaltUiApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.ui.ExperimentalComposeUiApi::class
)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.formatDuration

/** 右侧竖三点按钮颜色（暗色 / 亮色） */
private val MoreColorDark = Color(0xFFADB0B5)
private val MoreColorLight = Color(0xFFADB0B5)

/**
 * 桌面版歌曲列表行：与手机端同一套样式（封面 + 标题 + 艺术家 + 加号 + 竖三点），
 * 长按和鼠标右键都会弹出底部操作菜单；额外保留桌面端悬停底色。
 */
@Composable
fun SongRow(
    song: Song,
    selected: Boolean = false,
    onClick: () -> Unit = {},
    // 右侧加号：添加/移动到下一首播放
    onPlayNext: () -> Unit = {},
    // 多选模式：右侧两个按钮换成复选框，点按整行由上层切换选中状态
    selectionMode: Boolean = false,
    checked: Boolean = false,
    // 右侧竖三点：点击展开歌曲操作菜单
    onMore: (() -> Unit)? = null,
    // 按住 Alt 左键点击整行：不开始播放，改为按连续添加模式加入播放队列
    onAltClick: (() -> Unit)? = null
) {
    val art = rememberAlbumArt(song)
    val light = isLightTheme()
    val rippleColor = if (light) RippleColorLight else RippleColorDark
    val moreColor = if (light) MoreColorLight else MoreColorDark
    // 按下瞬间记录是否按着 Alt：松开时 combinedClickable 的 onClick 读取这个值
    var altAtPress by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "songRowHover"
    )
    val hoverFillColor = hoverFill(light)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(71.dp)
            .hoverable(interactionSource = interaction)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                // 长按和右键都会直接展开操作菜单；多选模式下不再弹出
                onLongClick = { if (!selectionMode) onMore?.invoke() },
                onClick = {
                    if (!selectionMode && altAtPress && onAltClick != null) {
                        onAltClick()
                    } else {
                        onClick()
                    }
                }
            )
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press && event.button == PointerButton.Primary) {
                            altAtPress = event.keyboardModifiers.isAltPressed
                        }
                    }
                }
            }
            .then(
                if (onMore != null && !selectionMode) {
                    Modifier.pointerInput(song.key) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press &&
                                    event.button == PointerButton.Secondary
                                ) {
                                    event.changes.forEach { it.consume() }
                                    onMore()
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
    ) {
        // 鼠标悬停底色在波浪下方，快速淡入淡出
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(hoverFillColor.copy(alpha = hoverAlpha))
        )
        // 波浪绘制在内容下方，保证是纯色而不是与背景混合后的暗色
        PressRipple(
            interactionSource = interaction,
            color = rippleColor,
            modifier = Modifier.matchParentSize()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(71.dp)
                // 竖三点按钮的可点区域比图标大，右侧少留一点内边距抵消，保持内容更靠右
                .padding(start = 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumCover(art = art, size = 50.dp, corner = 5.dp)
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = if (selected) SaltTheme.colors.highlight else SaltTheme.colors.text,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                // 日文行盒本身更高（CJK 字体 ascent/descent 更大），两行都是日文时收紧间距
                Spacer(
                    modifier = Modifier.height(
                        if (isJapaneseText(song.title) && isJapaneseText(song.artist)) 0.dp else 3.dp
                    )
                )
                Text(
                    text = song.artist,
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            if (selectionMode) {
                SelectionCheck(checked = checked)
            } else {
                // 复用统一的圆形加号按钮与图标按钮，自带悬停 / 按下渐变动画
                SmallPlusButton(onClick = onPlayNext)
                Spacer(modifier = Modifier.width(12.dp))
                GlyphButton(
                    glyph = Glyph.MoreVert,
                    onClick = { onMore?.invoke() },
                    enabled = onMore != null,
                    size = 28.dp,
                    iconSize = 20.dp,
                    tint = moreColor
                )
            }
        }
    }
}

/**
 * 多选复选框：未选中为灰色空心圆；选中为高亮色实心圆，
 * 中间的勾用混合模式挖空，露出底下的列表背景。
 */
@Composable
private fun SelectionCheck(checked: Boolean) {
    val accent = SaltTheme.colors.highlight
    val border = SaltTheme.colors.subText.copy(alpha = 0.7f)
    Canvas(
        modifier = Modifier
            .size(20.dp)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    ) {
        val stroke = 1.6.dp.toPx()
        if (!checked) {
            drawCircle(
                color = border,
                radius = size.minDimension / 2f - stroke / 2f,
                style = Stroke(width = stroke)
            )
            return@Canvas
        }
        drawCircle(color = accent, radius = size.minDimension / 2f)
        // 勾形用 Clear 混合模式挖掉，形成透明镂空
        val path = Path().apply {
            moveTo(size.width * 0.28f, size.height * 0.52f)
            lineTo(size.width * 0.43f, size.height * 0.67f)
            lineTo(size.width * 0.73f, size.height * 0.34f)
        }
        drawPath(
            path = path,
            color = Color.Transparent,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            blendMode = BlendMode.Clear
        )
    }
}

/** 判断文本是否为日文：出现平假名或片假名即视为日文 */
private fun isJapaneseText(text: String): Boolean =
    text.any { it in '\u3040'..'\u30FF' }

/** 队列页用的精简行：封面 + 标题 + 艺术家 + 移除按钮；支持长按拖拽排序 */
@Composable
fun QueueRow(
    song: Song,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    onMore: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onDragStart: (() -> Unit)? = null,
    onDrag: ((Float) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    /** 纯视觉副本（长按拖动时浮在列表上方显示）：不带点击/右键/拖动等任何交互 */
    visualOnly: Boolean = false
) {
    val art = rememberAlbumArt(song)
    val light = isLightTheme()
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val accent = SaltTheme.colors.highlight
    val selectAlpha by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "queueSelect"
    )
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "queueHover"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .background(accent.copy(alpha = 0.10f * selectAlpha))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .then(
                if (visualOnly) {
                    Modifier
                } else {
                    Modifier.hoverable(interactionSource = interaction)
                }
            )
            .then(
                if (visualOnly) {
                    Modifier
                } else {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        onLongClick = { if (onDragStart == null) onMore?.invoke() },
                        onClick = onClick
                    )
                }
            )
            .then(
                if (!visualOnly && onMore != null && onDragStart == null) {
                    Modifier.pointerInput(song.key) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.type == PointerEventType.Press &&
                                    event.button == PointerButton.Secondary
                                ) {
                                    event.changes.forEach { it.consume() }
                                    onMore()
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (!visualOnly && onDragStart != null && onDrag != null && onDragEnd != null) {
                    Modifier.pointerInput(song.key) {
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
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AlbumCover(art = art, size = 40.dp, corner = 6.dp)
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    color = if (selected) accent else SaltTheme.colors.text,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = song.artist,
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = formatDuration(song.durationMs),
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.width(4.dp))
            if (visualOnly) {
                GlyphIcon(
                    glyph = Glyph.Close,
                    color = SaltTheme.colors.subText,
                    modifier = Modifier.size(16.dp)
                )
            } else {
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = onRemove,
                    size = 30.dp,
                    iconSize = 16.dp,
                    tint = SaltTheme.colors.subText
                )
            }
        }
    }
}

/** 列表分隔用的细线 */
@Composable
fun ThinDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(SaltTheme.colors.stroke)
    )
}
