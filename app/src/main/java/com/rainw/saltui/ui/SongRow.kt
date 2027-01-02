package com.rainw.saltui.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 列表项点按波浪的填充色（暗色 / 亮色） */
internal val RippleColorDark = Color(0xFF171717)
internal val RippleColorLight = Color(0xFFDFDFDF)

/** 波浪外圈空心光晕的颜色与描边宽度 */
private val HaloColor = Color(0xFF9A9A9A)
private val HaloStroke = 5.dp

/** 小加号的臂长与笔画粗细 */
private val PlusBarLength = 5.7.dp
private val PlusStrokeWidth = 0.9.dp

/** 自绘加号：臂长可控、笔画带圆角，避免 Material 图标自带的留白 */
@Composable
private fun PlusMark(color: Color) {
    Canvas(modifier = Modifier.size(PlusBarLength)) {
        val length = size.width
        val thickness = PlusStrokeWidth.toPx().coerceAtMost(length)
        val radius = CornerRadius(thickness / 2f)
        drawRoundRect(
            color = color,
            topLeft = Offset(0f, (length - thickness) / 2f),
            size = Size(length, thickness),
            cornerRadius = radius
        )
        drawRoundRect(
            color = color,
            topLeft = Offset((length - thickness) / 2f, 0f),
            size = Size(thickness, length),
            cornerRadius = radius
        )
    }
}

/** 右侧竖三点按钮颜色（暗色 / 亮色） */
private val MoreColorDark = Color(0xFFADB0B5)
private val MoreColorLight = Color(0xFFADB0B5)

/** 右侧小加号颜色与圆形底板色（暗色 / 亮色） */
private val PlusColorDark = Color(0xFF959FAB)
private val PlusColorLight = Color(0xFF969EA9)
private val PlusBackgroundDark = Color(0xFF1A1A1A)
private val PlusBackgroundLight = Color(0xFFEDEDED)

/** 波浪压到按钮上时的配色：与波浪拉开对比，避免同色“消失” */
private val PlusBackgroundPressedDark = Color(0xFF2F2F2F)
private val PlusBackgroundPressedLight = Color(0xFFFFFFFF)
private val PlusColorPressedDark = Color(0xFFC7CDD6)
private val PlusColorPressedLight = Color(0xFF6B7280)
private val MoreColorPressedDark = Color(0xFFE8EBEF)
private val MoreColorPressedLight = Color(0xFF6B7280)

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
    // 联网搜索列表：额外的添加到歌单按钮（本地列表不传）
    onAddToPlaylist: (() -> Unit)? = null,
    // 右侧竖三点：点击展开歌曲操作菜单
    onMore: (() -> Unit)? = null
) {
    val art = rememberAlbumArt(song)
    // 按主题背景亮度区分亮/暗配色，波浪与加号按钮各自有独立取值
    val light = SaltTheme.colors.background.luminance() > 0.5f
    val rippleColor = if (light) RippleColorLight else RippleColorDark
    val plusColor = if (light) PlusColorLight else PlusColorDark
    val plusBackground = if (light) PlusBackgroundLight else PlusBackgroundDark
    val plusBackgroundPressed =
        if (light) PlusBackgroundPressedLight else PlusBackgroundPressedDark
    val plusPressedColor = if (light) PlusColorPressedLight else PlusColorPressedDark
    val moreColor = if (light) MoreColorLight else MoreColorDark
    val morePressedColor = if (light) MoreColorPressedLight else MoreColorPressedDark
    val interaction = remember { MutableInteractionSource() }

    // 按下时按钮配色跟着波浪一起变化，松手淡出后恢复
    var pressed by remember { mutableStateOf(false) }
    LaunchedEffect(interaction) {
        interaction.interactions.collect { event ->
            when (event) {
                is PressInteraction.Press -> pressed = true
                is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
            }
        }
    }
    val plusBackgroundNow = animateColorAsState(
        targetValue = if (pressed) plusBackgroundPressed else plusBackground,
        animationSpec = tween(130),
        label = "plusBackground"
    ).value
    val plusColorNow = animateColorAsState(
        targetValue = if (pressed) plusPressedColor else plusColor,
        animationSpec = tween(130),
        label = "plusColor"
    ).value
    val moreColorNow = animateColorAsState(
        targetValue = if (pressed) morePressedColor else moreColor,
        animationSpec = tween(130),
        label = "moreColor"
    ).value
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(71.dp)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                // 长按震动后直接展开操作菜单，和右侧竖三点一致；多选模式下不弹
                onLongClick = { if (!selectionMode) onMore?.invoke() },
                onClick = onClick
            )
    ) {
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
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onPlayNext
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(plusBackgroundNow),
                        contentAlignment = Alignment.Center
                    ) {
                        PlusMark(color = plusColorNow)
                    }
                }
                if (onAddToPlaylist != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = onAddToPlaylist
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            glyph = Glyph.AddCircleOutline,
                            color = plusColorNow,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = onMore != null,
                            onClick = { onMore?.invoke() }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(
                        glyph = Glyph.MoreVert,
                        color = moreColorNow,
                        modifier = Modifier.size(20.dp)
                    )
                }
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

/**
 * 经典安卓点按波浪：按下后圆形从触点扩散铺满整项并保持，
 * 松手后淡出。绘制在内容下方，颜色保持传入原色。
 * 另叠加一圈略滞后、半径更大的空心光晕一起扩散。
 */
@Composable
internal fun PressRipple(
    interactionSource: MutableInteractionSource,
    color: Color,
    modifier: Modifier = Modifier,
    haloColor: Color = HaloColor,
    // true 时忽略触点位置，波浪始终从控件中央生成
    fromCenter: Boolean = false,
    // 淡出时长：quick 为松手时扩散尚未结束（快速点击）的情况
    quickFadeMs: Int = 320,
    fullFadeMs: Int = 480
) {
    val radius = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val haloRadius = remember { Animatable(0f) }
    val haloAlpha = remember { Animatable(0f) }
    var center by remember { mutableStateOf(Offset.Unspecified) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(interactionSource) {
        var spread: Job? = null
        var halo: Job? = null
        var fade: Job? = null

        // 无论按压时长多少，都先让填充扩散完整，再开始淡出
        fun finish(dwellMillis: Long) {
            fade?.cancel()
            // 松手时扩散尚未结束时（快速点击），淡出要更快
            val quick = spread?.isActive == true || halo?.isActive == true
            fade = launch {
                alpha.animateTo(targetValue = 1f, animationSpec = tween(80))
                spread?.join()
                if (dwellMillis > 0) delay(dwellMillis)
                val fadeMs = if (quick) quickFadeMs else fullFadeMs
                alpha.animateTo(targetValue = 0f, animationSpec = tween(fadeMs))
                haloAlpha.animateTo(targetValue = 0f, animationSpec = tween(fadeMs))
                radius.snapTo(0f)
                haloRadius.snapTo(0f)
            }
        }

        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    val box = size
                    if (box.width <= 0 || box.height <= 0) return@collect
                    val point = if (fromCenter) {
                        Offset(box.width / 2f, box.height / 2f)
                    } else {
                        interaction.pressPosition
                    }
                    center = Offset(
                        point.x.coerceIn(0f, box.width.toFloat()),
                        point.y.coerceIn(0f, box.height.toFloat())
                    )
                    spread?.cancel()
                    halo?.cancel()
                    fade?.cancel()
                    radius.snapTo(0f)
                    alpha.snapTo(0f)
                    haloRadius.snapTo(0f)
                    haloAlpha.snapTo(0f)
                    val target = farthestCorner(center, box)
                    // 填充与淡入并行，且不阻塞交互事件收集，避免快速点按时松手被延迟处理
                    fade = launch {
                        alpha.animateTo(targetValue = 1f, animationSpec = tween(80))
                    }
                    spread = launch {
                        radius.animateTo(
                            targetValue = target,
                            animationSpec = tween(durationMillis = 200, easing = LinearOutSlowInEasing)
                        )
                    }
                    halo = launch {
                        // 光晕略微滞后、半径更大、淡入更慢，形成外扩的薄环
                        delay(60)
                        launch {
                            haloAlpha.animateTo(targetValue = 0.22f, animationSpec = tween(120))
                        }
                        haloRadius.animateTo(
                            targetValue = target * 1.9f,
                            animationSpec = tween(durationMillis = 320, easing = LinearOutSlowInEasing)
                        )
                    }
                }

                is PressInteraction.Release -> finish(dwellMillis = 40)

                is PressInteraction.Cancel -> finish(dwellMillis = 0)
            }
        }
    }

    Canvas(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { size = it }
    ) {
        if (!center.isSpecified) return@Canvas
        if (alpha.value > 0f) {
            drawCircle(
                color = color,
                radius = radius.value,
                center = center,
                alpha = alpha.value
            )
        }
        if (haloAlpha.value > 0f) {
            drawCircle(
                color = haloColor,
                radius = haloRadius.value,
                center = center,
                alpha = haloAlpha.value,
                style = Stroke(width = HaloStroke.toPx())
            )
        }
    }
}

/** 触点到最远角的距离，保证圆形能铺满整个列表项 */
private fun farthestCorner(center: Offset, size: IntSize): Float {
    val width = size.width.toFloat()
    val height = size.height.toFloat()
    val dx = maxOf(center.x, width - center.x)
    val dy = maxOf(center.y, height - center.y)
    return kotlin.math.sqrt(dx * dx + dy * dy)
}
