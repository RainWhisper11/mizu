@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.AlbumArt
import com.rainw.mizu.desktop.data.InterconnectFileCache
import com.rainw.mizu.desktop.data.Song
import com.rainw.mizu.desktop.data.UpdateInfo
import com.rainw.mizu.desktop.data.UpdateManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 删除 / 移除这类不可逆操作用的红色 */
internal val DestructiveColor = Color(0xFFE5484D)

/** 列表项点按波浪的填充色（暗色 / 亮色） */
internal val RippleColorDark = Color(0xFF171717)
internal val RippleColorLight = Color(0xFFDFDFDF)

private val HaloColor = Color(0xFF9A9A9A)
private val HaloStroke = 5.dp

/** 桌面端悬停高亮色 */
internal fun hoverFill(light: Boolean): Color =
    if (light) Color(0xFFE3E3E3) else Color(0xFF232323)

/** 桌面端按下高亮色 */
internal fun pressFill(light: Boolean): Color =
    if (light) Color(0xFFD6D6D6) else Color(0xFF2F2F2F)

/** 鼠标悬停 / 按下底色的淡入淡出时长（毫秒）：比系统默认更利落 */
internal const val HoverFadeMs = 130

/** 播放页深色背景上的悬停 / 按下高亮色 */
internal fun overlayHoverFill(alpha: Float = 0.12f): Color = Color.White.copy(alpha = alpha)
internal fun overlayPressFill(alpha: Float = 0.18f): Color = Color.White.copy(alpha = alpha)

@Composable
fun isLightTheme(): Boolean = SaltTheme.colors.background.luminance() > 0.5f

@Composable
fun rememberAlbumArt(song: Song): ImageBitmap? {
    val art by produceState<ImageBitmap?>(
        initialValue = AlbumArt.cached(song),
        // 对端本地歌曲的 key 不变，但拿到缓存文件后 filePath 会从空变为真实路径，需要重新读取内嵌封面
        key1 = song.key to song.filePath,
        // 队列 / 列表里的远端歌曲不会回写 filePath，用缓存版本变化触发重读
        key2 = if (song.ownerId != null) InterconnectFileCache.version else 0
    ) {
        value = AlbumArt.load(song)
    }
    return art
}

/** 专辑封面图片：有封面就裁剪填充，没有就用占位底色加音符 */
@Composable
fun AlbumArtImage(
    art: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    if (art != null) {
        Image(
            bitmap = art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = modifier
        )
    } else {
        val light = isLightTheme()
        val placeholderBg = if (light) Color(0xFFEDEDED) else Color(0xFF2C2C2C)
        val placeholderFg = if (light) Color(0xFFBDBDBD) else Color(0xFF4A4A4A)
        Box(
            modifier = modifier.background(placeholderBg),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                glyph = Glyph.Note,
                color = placeholderFg,
                modifier = Modifier.fillMaxSize(0.56f)
            )
        }
    }
}

@Composable
fun AlbumCover(
    art: ImageBitmap?,
    size: Dp = 46.dp,
    corner: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
    ) {
        AlbumArtImage(art = art, modifier = Modifier.fillMaxSize())
    }
}

/** 图标按钮：桌面端带悬停与按下反馈 */
@Composable
fun GlyphButton(
    glyph: Glyph,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    tint: Color = SaltTheme.colors.text,
    enabled: Boolean = true,
    selected: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val accent = SaltTheme.colors.highlight
    val selectedColor = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent
    val hoverAlpha by animateFloatAsState(
        targetValue = if (enabled && hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "glyphHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (enabled && pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "glyphPress"
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(selectedColor)
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
            .hoverable(interactionSource = interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(
            glyph = glyph,
            color = if (!enabled) tint.copy(alpha = 0.35f) else if (selected) accent else tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** 分类标题：左侧内边距与 SaltUI 条目的内边距（16dp）对齐 */
@Composable
fun SectionTitle(text: String) {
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

/** 空状态里的可点击入口：高亮色，悬停淡入圆角底色 */
@Composable
fun EmptyHintLink(text: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "hintHover"
    )
    Text(
        text = text,
        color = SaltTheme.colors.highlight,
        fontSize = 14.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 6.dp, vertical = 4.dp)
    )
}

/** 设置项 / 侧栏项统一样式的可点击行（带悬停与按下底色渐变） */
@Composable
fun HoverRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    corner: Dp = 12.dp,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable RowScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val accent = SaltTheme.colors.highlight
    val selectedColor = if (selected) accent.copy(alpha = 0.14f) else Color.Transparent
    // 已选中项（例如侧栏当前页）保持蓝色高亮，不再叠加悬浮 / 按压灰色反馈
    val feedbackEnabled = enabled && !selected
    val hoverAlpha by animateFloatAsState(
        targetValue = if (feedbackEnabled && hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "rowHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (feedbackEnabled && pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "rowPress"
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(corner))
            .background(selectedColor)
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
            .hoverable(interactionSource = interaction, enabled = feedbackEnabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** 互联页等列表使用的整行矩形条目：悬浮淡入淡出、按压反馈，铺满整行无圆角 */
@Composable
fun DesktopItemRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
    enabled: Boolean = true,
    showArrow: Boolean = true
) {
    HoverRow(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        corner = 0.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = text, fontSize = 15.sp)
            if (!sub.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(text = sub, color = SaltTheme.colors.subText, fontSize = 12.sp)
            }
        }
        if (showArrow) {
            Spacer(modifier = Modifier.width(8.dp))
            GlyphIcon(
                glyph = Glyph.Chevron,
                color = SaltTheme.colors.subText,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 平台分类标签：与安卓端 PlatformTab 同一套样式，用于歌单 / 评论区等顶部切换 */
@Composable
fun PlatformTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = SaltTheme.colors.highlight
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) accent.copy(alpha = 0.14f) else SaltTheme.colors.subBackground
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            color = if (selected) accent else SaltTheme.colors.subText,
            fontSize = 13.sp
        )
    }
}

/** 波浪按压区域：把交互源接到内容上的 PressRipple */
@Composable
fun PressRippleArea(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(modifier = modifier) {
        PressRipple(
            interactionSource = interaction,
            color = if (isLightTheme()) RippleColorLight else RippleColorDark,
            modifier = Modifier.matchParentSize()
        )
        Box(
            modifier = Modifier.clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {}
            )
        ) {
            content()
        }
    }
}

/**
 * 经典点按波浪：按下后圆形从触点扩散铺满整项并保持，松手后淡出。
 * 与手机端 SongRow.kt 中的实现保持一致。
 */
@Composable
fun PressRipple(
    interactionSource: MutableInteractionSource,
    color: Color,
    modifier: Modifier = Modifier,
    haloColor: Color = HaloColor,
    fromCenter: Boolean = false,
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

        fun finish(dwellMillis: Long) {
            fade?.cancel()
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

private fun farthestCorner(center: Offset, size: IntSize): Float {
    val width = size.width.toFloat()
    val height = size.height.toFloat()
    val dx = maxOf(center.x, width - center.x)
    val dy = maxOf(center.y, height - center.y)
    return kotlin.math.sqrt(dx * dx + dy * dy)
}

/** 歌曲操作菜单里的一项：图标 + 文案 + 点击行为 */
data class SongAction(
    val glyph: Glyph,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

/** 松手后到浮层开始淡出的等待时长 */
private const val RELEASE_FADE_DELAY_MS = 50L

/** 浮层与选项淡出时长（两者同步完成） */
private const val SHEET_FADE_MS = 180

/** 面板从屏幕底部外滑入 / 滑出的时长与曲线 */
private const val SHEET_SLIDE_MS = 320
private val SheetSlideEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

/** 宽屏下底部菜单的最大宽度，避免整条菜单横向铺满屏幕 */
private val BottomSheetMaxWidth = 480.dp

/** 宽屏下内容自适应的底部菜单最多占内容区高度的比例 */
private const val BottomSheetWrapMaxHeightFraction = 0.72f

/** 让选项行能触发整块浮层淡出的回调，由 AppBottomSheetList 提供 */
private val LocalSheetFadeOut = compositionLocalOf<() -> Unit> { {} }

/** 侧栏切页时标题栏用的过渡上下文：当前页面与目标页面 id、切换方向（非侧栏切换为 null） */
data class PageTitleTransition(
    val navId: Int,
    val currentNavId: Int,
    val sidebarDown: Boolean?
)

val LocalPageTitleTransition = compositionLocalOf<PageTitleTransition?> { null }

/** 当前是否聚焦在文本输入框：空格键在输入框内照常输入空格，其它时候一律暂停 / 播放 */
object TextInputFocusTracker {
    var activeCount by mutableIntStateOf(0)
        private set

    fun acquire() {
        activeCount += 1
    }

    fun release() {
        if (activeCount > 0) activeCount -= 1
    }
}

/** 给文本输入框挂上焦点跟踪，配合全局空格键拦截使用 */
@Composable
fun Modifier.trackTextInputFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { if (focused) TextInputFocusTracker.release() }
    }
    return this.onFocusChanged { state ->
        if (state.isFocused != focused) {
            focused = state.isFocused
            if (focused) TextInputFocusTracker.acquire() else TextInputFocusTracker.release()
        }
    }
}

/**
 * 底部操作菜单容器：遮罩淡入淡出 + 面板从底部滑入滑出，宽度上限与手机端一致（480dp）。
 * 长按或右键触发，与手机端底栏菜单同一套外观与动画。
 */
@Composable
fun AppBottomSheetList(
    title: String,
    onDismiss: () -> Unit,
    // true 时高度随选项数量变化（歌曲操作菜单用）；false 时占内容区高度 55%（排序、主题等菜单用）
    wrapContent: Boolean = false,
    // false 时点击遮罩不关闭（更新安装过程中禁止关闭）
    dismissible: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    // 进场标记：首帧先放在面板底部外，再整块滑上来
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    // 0 = 完全在屏幕底部外，1 = 完全展开；收起时反向滑出屏幕
    val slide by animateFloatAsState(
        targetValue = if (entered && !closing) 1f else 0f,
        animationSpec = tween(SHEET_SLIDE_MS, easing = SheetSlideEasing),
        label = "sheetSlide"
    )
    // 进场淡入；收起时不淡出，靠整块滑出屏幕消失
    val alpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "sheetAlpha"
    )
    // 遮罩单独淡出，避免面板滑出时遮罩还黑着
    val dim by animateFloatAsState(
        targetValue = if (entered && !closing) 1f else 0f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "sheetScrim"
    )
    // 面板实际高度：滑出时位移一整块面板的高度
    var panelHeight by remember { mutableIntStateOf(0) }
    val scrollState = rememberScrollState()

    fun startClosing() {
        if (!closing) closing = true
    }

    val dismissSheet: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                delay(SHEET_SLIDE_MS.toLong())
                onDismiss()
            }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f * dim))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { if (dismissible) dismissSheet() }
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        val wrapMaxHeight = minOf(520.dp, maxHeight * BottomSheetWrapMaxHeightFraction)
        Box(
            modifier = Modifier
                .widthIn(max = BottomSheetMaxWidth)
                .fillMaxWidth()
                // 吞掉面板区域的点击，避免点菜单时把浮层关掉
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalSheetFadeOut provides ::startClosing) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (wrapContent) {
                                Modifier.heightIn(max = wrapMaxHeight)
                            } else {
                                Modifier.fillMaxHeight(0.55f)
                            }
                        )
                        .onSizeChanged { panelHeight = it.height }
                        .graphicsLayer {
                            this.alpha = alpha
                            translationY = (1f - slide) * panelHeight
                        }
                        .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                        .background(SaltTheme.colors.popup)
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .height(1.dp)
                            .background(SaltTheme.colors.stroke)
                    )
                    Column(
                        modifier = Modifier
                            .then(if (wrapContent) Modifier else Modifier.weight(1f))
                            .fillMaxWidth()
                            .smoothScroll(scrollState)
                            .verticalScroll(scrollState)
                            .padding(top = 12.dp),
                        content = content
                    )
                }
            }
        }
    }
}

/**
 * 底部菜单里的选项行：按压手感沿用手机端列表，按下淡入一层底色；
 * 选中后松手等 50ms → 整块浮层和本行高亮同步淡出 → 面板滑出后再执行 onClick。
 */
@Composable
fun AppBottomSheetItem(
    onClick: () -> Unit,
    // 淡出开始后等多久再执行动作：底部菜单要等面板滑出屏幕，居中弹窗自己还有淡出，给 0
    actionDelayMs: Long = SHEET_SLIDE_MS.toLong(),
    content: @Composable RowScope.() -> Unit
) {
    val scope = rememberCoroutineScope()
    val interaction = remember { MutableInteractionSource() }
    val fadeOutSheet = LocalSheetFadeOut.current
    val light = isLightTheme()
    val fill = if (light) RippleColorLight else RippleColorDark
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    var chosen by remember { mutableStateOf(false) }
    var fadeStarted by remember { mutableStateOf(false) }
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed || chosen) 1f else 0f,
        animationSpec = tween(110),
        label = "sheetItemPress"
    )
    val fadeAlpha by animateFloatAsState(
        targetValue = if (fadeStarted) 0f else 1f,
        animationSpec = tween(SHEET_FADE_MS),
        label = "sheetItemFade"
    )
    val shown = pressAlpha * fadeAlpha
    val hoverFade by animateFloatAsState(
        targetValue = if (hovered && !chosen && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "sheetItemHover"
    )
    val hoverAlpha = hoverFade * fadeAlpha

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(fill.copy(alpha = shown))
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    if (chosen) return@clickable
                    chosen = true
                    scope.launch {
                        delay(RELEASE_FADE_DELAY_MS)
                        fadeStarted = true
                        fadeOutSheet()
                        // 等面板滑出屏幕后再执行动作
                        delay(actionDelayMs)
                        onClick()
                    }
                }
            )
            .padding(horizontal = 10.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content
    )
}

/** 歌曲底部操作菜单 */
@Composable
fun SongActionSheet(
    title: String,
    actions: List<SongAction>,
    onDismiss: () -> Unit
) {
    AppBottomSheetList(title = title, onDismiss = onDismiss, wrapContent = true) {
        actions.forEach { action ->
            AppBottomSheetItem(onClick = action.onClick) {
                GlyphIcon(
                    glyph = action.glyph,
                    color = if (action.destructive) DestructiveColor else SaltTheme.colors.subText,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = action.label,
                    color = if (action.destructive) DestructiveColor else SaltTheme.colors.text,
                    fontSize = 15.sp
                )
            }
        }
    }
}

/** 中央选项菜单（主题模式、关闭键行为等）：居中弹出，交互与安卓端居中选项弹窗一致 */
@Composable
fun CenterOptionDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(onDismiss = onDismiss) { close ->
        val optionScrollState = rememberScrollState()
        Column(
            modifier = Modifier
                .width(320.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(vertical = 12.dp)
        ) {
            Text(
                text = title,
                color = SaltTheme.colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(1.dp)
                    .background(SaltTheme.colors.stroke)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .smoothScroll(optionScrollState)
                    .verticalScroll(optionScrollState)
            ) {
                options.forEach { (value, label) ->
                    val picked = value == selected
                    HoverRow(
                        onClick = {
                            onPick(value)
                            close()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 1.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (picked) SaltTheme.colors.highlight else SaltTheme.colors.text,
                            fontSize = 15.sp,
                            modifier = Modifier.weight(1f)
                        )
                        if (picked) {
                            GlyphIcon(
                                glyph = Glyph.Check,
                                color = SaltTheme.colors.highlight,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

/** 底部选项列表（排序方式、主题模式等） */
@Composable
fun OptionSheet(
    title: String,
    options: List<Pair<String, String>>,
    selected: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AppBottomSheetList(title = title, onDismiss = onDismiss) {
        options.forEach { (value, label) ->
            AppBottomSheetItem(onClick = { onPick(value) }) {
                Text(
                    text = label,
                    color = if (value == selected) SaltTheme.colors.highlight else SaltTheme.colors.text,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                if (value == selected) {
                    GlyphIcon(
                        glyph = Glyph.Check,
                        color = SaltTheme.colors.highlight,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * 多选模式的操作栏，固定在列表底部、迷你播放条上方。
 * 未选中任何歌曲时常规操作置灰且不可点。
 */
@Composable
fun SelectionBar(
    count: Int,
    onDelete: (() -> Unit)?,
    onAddToPlaylist: (() -> Unit)? = null,
    onPlaySelected: (() -> Unit)? = null,
    // 匹配网络歌曲：仅当选中项里含本地歌曲时可用
    onMatchOnline: (() -> Unit)? = null,
    matchOnlineEnabled: Boolean = false,
    deleteLabel: String = "永久删除"
) {
    val enabled = count > 0
    val activeColor = SaltTheme.colors.text
    val inactiveColor = SaltTheme.colors.subText.copy(alpha = 0.4f)
    val matchEnabled = enabled && matchOnlineEnabled
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SaltTheme.colors.stroke)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SaltTheme.colors.subBackground)
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            onDelete?.let { action ->
                SelectionBarAction(
                    glyph = Glyph.Delete,
                    label = deleteLabel,
                    color = if (enabled) activeColor else inactiveColor,
                    enabled = enabled,
                    onClick = action
                )
            }
            onAddToPlaylist?.let { action ->
                SelectionBarAction(
                    glyph = Glyph.PlaylistAdd,
                    label = "添加到歌单",
                    color = if (enabled) activeColor else inactiveColor,
                    enabled = enabled,
                    onClick = action
                )
            }
            onMatchOnline?.let { action ->
                SelectionBarAction(
                    glyph = Glyph.Link,
                    label = "匹配网络歌曲",
                    color = if (matchEnabled) activeColor else inactiveColor,
                    enabled = matchEnabled,
                    onClick = action
                )
            }
            onPlaySelected?.let { action ->
                SelectionBarAction(
                    glyph = Glyph.Play,
                    label = "播放选中",
                    color = if (enabled) activeColor else inactiveColor,
                    enabled = enabled,
                    onClick = action
                )
            }
        }
    }
}

@Composable
private fun SelectionBarAction(
    glyph: Glyph,
    label: String,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (enabled && hovered) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "selectionActionHover"
    )
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .hoverable(interactionSource = interaction, enabled = enabled)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlyphIcon(glyph = glyph, color = color, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.height(3.dp))
        Text(text = label, color = color, fontSize = 11.sp)
    }
}

/** 弹窗里的文字按钮：按下淡入一层与文字同色的背景，松手淡出 */
@Composable
fun DialogActionButton(
    text: String,
    color: Color,
    onClick: () -> Unit,
    fontWeight: FontWeight = FontWeight.Normal
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "dialogActionHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "dialogActionPress"
    )
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(color.copy(alpha = 0.14f * pressAlpha))
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = color, fontSize = 14.sp, fontWeight = fontWeight)
    }
}

/** 弹窗淡入淡出与缩放时长 */
private const val DIALOG_FADE_MS = 160
private const val DIALOG_SCALE_MS = 200
private const val DIALOG_EXIT_MS = 170

/**
 * 通用弹窗容器：统一负责中央弹窗的进场淡入 + 轻微放大、退场淡出 + 轻微缩小。
 * 内容里所有关闭动作都应调用回调传入的 close，这样关闭时也能播放退场动画。
 */
@Composable
fun AppDialog(
    onDismiss: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable (close: () -> Unit) -> Unit
) {
    val scope = rememberCoroutineScope()
    val currentOnDismiss by rememberUpdatedState(onDismiss)
    var visible by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(
        targetValue = if (visible && !closing) 1f else 0f,
        animationSpec = tween(DIALOG_FADE_MS),
        label = "dialogAlpha"
    )
    val scale by animateFloatAsState(
        targetValue = if (visible && !closing) 1f else 0.94f,
        animationSpec = tween(DIALOG_SCALE_MS, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)),
        label = "dialogScale"
    )
    LaunchedEffect(Unit) { visible = true }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                delay(DIALOG_EXIT_MS.toLong())
                currentOnDismiss()
            }
        }
    }
    // 遮罩透明度跟随弹窗主体的 alpha 一起淡入淡出，关闭时两者同步进行
    val animatedProperties = DialogProperties(
        dismissOnBackPress = properties.dismissOnBackPress,
        dismissOnClickOutside = properties.dismissOnClickOutside,
        usePlatformDefaultWidth = properties.usePlatformDefaultWidth,
        usePlatformInsets = properties.usePlatformInsets,
        useSoftwareKeyboardInset = properties.useSoftwareKeyboardInset,
        scrimColor = properties.scrimColor.copy(alpha = properties.scrimColor.alpha * alpha)
    )
    Dialog(onDismissRequest = close, properties = animatedProperties) {
        Box(
            modifier = Modifier.graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            },
            contentAlignment = Alignment.Center
        ) {
            content(close)
        }
    }
}

/** 通用弹窗容器 */
@Composable
private fun DialogCard(
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit
) {
    AppDialog(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            content(close)
        }
    }
}

/** 二次确认弹窗：左侧取消为次要色，右侧确认为高亮色 */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmText: String = "确认",
    destructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    DialogCard(onDismiss = onDismiss) { close ->
        Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(10.dp))
        Text(text = message, color = SaltTheme.colors.subText, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            DialogActionButton(
                text = "取消",
                color = SaltTheme.colors.subText,
                onClick = close
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = confirmText,
                color = if (destructive) DestructiveColor else SaltTheme.colors.highlight,
                fontWeight = FontWeight.Medium,
                onClick = onConfirm
            )
        }
    }
}

/** 纯文字提示弹窗 */
@Composable
fun MessageDialog(
    title: String,
    message: String,
    onDismiss: () -> Unit
) {
    DialogCard(onDismiss = onDismiss) { close ->
        Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(10.dp))
        Text(text = message, color = SaltTheme.colors.subText, fontSize = 14.sp)
        Spacer(modifier = Modifier.height(18.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            DialogActionButton(
                text = "知道了",
                color = SaltTheme.colors.highlight,
                fontWeight = FontWeight.Medium,
                onClick = close
            )
        }
    }
}

/** 蓝色复制键：播放信息里的标题 / 艺术家后方 */
@Composable
private fun BlueCopyButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(13.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(17.dp)) {
            val blue = Color(0xFF3B82F6)
            val corner = CornerRadius(2.dp.toPx())
            val stroke = Stroke(width = 1.5.dp.toPx())
            val w = size.width * 0.68f
            val h = size.height * 0.68f
            drawRoundRect(
                color = blue,
                topLeft = Offset(size.width - w, 0f),
                size = Size(w, h),
                cornerRadius = corner,
                style = stroke
            )
            drawRoundRect(
                color = blue,
                topLeft = Offset(0f, size.height - h),
                size = Size(w, h),
                cornerRadius = corner,
                style = stroke
            )
        }
    }
}

/** 播放信息弹窗：标题 / 艺术家带蓝色复制键，右下角「保存歌词文件」+「知道了」 */
@Composable
fun PlayInfoDialog(
    title: String,
    artist: String,
    details: List<String>,
    savingLyrics: Boolean = false,
    onSaveLyrics: () -> Unit,
    onCopied: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    AppDialog(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "标题：",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp
                )
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                BlueCopyButton {
                    clipboard.setText(AnnotatedString(title))
                    onCopied()
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "艺术家：",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp
                )
                Text(
                    text = artist,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                BlueCopyButton {
                    clipboard.setText(AnnotatedString(artist))
                    onCopied()
                }
            }
            if (details.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = details.joinToString("\n"),
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogActionButton(
                    text = if (savingLyrics) "正在准备…" else "保存歌词文件",
                    color = if (savingLyrics) SaltTheme.colors.subText else SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = { if (!savingLyrics) onSaveLyrics() }
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "知道了",
                    color = SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = close
                )
            }
        }
    }
}

/** 发现新版本且发行版附带 Windows 更新包时的下载安装弹窗（底部菜单样式，与安卓版一致） */
@Composable
fun UpdateInstallDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val installing = UpdateManager.installing
    val progress = UpdateManager.installProgress
    val message = UpdateManager.installMessage
    val error = UpdateManager.installError
    // 没有 Windows 更新包时（调试强制弹出的情况）更新键置灰不可点
    val canInstall = !info.windowsAssetUrl.isNullOrBlank()
    val title = if (info.commitShort.isNotBlank()) {
        "发现新版本（${info.tagName}·${info.commitShort}）"
    } else {
        "发现新版本（${info.tagName}）"
    }
    AppBottomSheetList(
        title = title,
        onDismiss = onDismiss,
        wrapContent = true,
        dismissible = !installing
    ) {
        // 必须在这里取：LocalSheetFadeOut 由 AppBottomSheetList 提供，
        // 在外面读只会拿到默认空实现，取消键就变成等 320ms 后直接消失、没有滑出动画
        val fadeOutSheet = LocalSheetFadeOut.current
        var closing by remember { mutableStateOf(false) }
        val dismissWithAnimation: () -> Unit = {
            if (!closing) {
                closing = true
                fadeOutSheet()
                scope.launch {
                    delay(SHEET_SLIDE_MS.toLong())
                    onDismiss()
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 2.dp)
        ) {
            val publishText = remember(info.publishedAt) { formatUpdatePublishTime(info.publishedAt) }
            if (publishText.isNotBlank()) {
                Text(
                    text = "发布于 $publishText",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
            } else {
                Spacer(modifier = Modifier.height(2.dp))
            }
            // 更新日志视口：16.5 行高，内容超出需要滚动时底部刚好露出半行作为提示
            val logLineHeight = 21.sp
            val logMaxHeight = with(LocalDensity.current) { (logLineHeight * 16.5f).toDp() }
            Text(
                text = info.body.ifBlank { "本次更新没有填写说明" },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = logMaxHeight)
                    .verticalScroll(rememberScrollState()),
                color = SaltTheme.colors.subText,
                fontSize = 14.sp,
                lineHeight = logLineHeight
            )
            if (installing) {
                Spacer(modifier = Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(SaltTheme.colors.stroke)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .background(SaltTheme.colors.highlight)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = message ?: "正在更新…",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp
                )
            }
            if (!error.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = error,
                    color = DestructiveColor,
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val cancelInteraction = remember { MutableInteractionSource() }
                val cancelPressed by cancelInteraction.collectIsPressedAsState()
                val cancelPressAlpha by animateFloatAsState(
                    targetValue = if (cancelPressed) 1f else 0f,
                    animationSpec = tween(110),
                    label = "updateCancelPress"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SaltTheme.colors.text.copy(alpha = 0.08f))
                        .background(SaltTheme.colors.text.copy(alpha = 0.08f * cancelPressAlpha))
                        .clickable(
                            interactionSource = cancelInteraction,
                            indication = null,
                            enabled = !installing,
                            onClick = dismissWithAnimation
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "取消",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                val updateInteraction = remember { MutableInteractionSource() }
                val updatePressed by updateInteraction.collectIsPressedAsState()
                val updatePressAlpha by animateFloatAsState(
                    targetValue = if (updatePressed) 1f else 0f,
                    animationSpec = tween(110),
                    label = "updateConfirmPress"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        // 下载中或缺少 Windows 更新包时蒙一层灰，且不再响应点击
                        .background(
                            if (installing || !canInstall) {
                                SaltTheme.colors.highlight.copy(alpha = 0.35f)
                            } else {
                                SaltTheme.colors.highlight
                            }
                        )
                        .background(Color.White.copy(alpha = 0.18f * updatePressAlpha))
                        .clickable(
                            interactionSource = updateInteraction,
                            indication = null,
                            enabled = !installing && canInstall,
                            onClick = { UpdateManager.downloadAndInstall(info) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = when {
                            installing -> "${(progress * 100).toInt().coerceIn(0, 100)}%"
                            error != null -> "重试"
                            else -> "更新"
                        },
                        color = if (installing || !canInstall) SaltTheme.colors.subText else Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/** 发布时间：两天内显示 今天 / 昨天 / 前天 + 时分秒，超过两天显示完整日期 + 时分 */
private fun formatUpdatePublishTime(raw: String): String {
    if (raw.isBlank()) return ""
    val time = runCatching {
        java.time.OffsetDateTime.parse(raw).atZoneSameInstant(java.time.ZoneId.systemDefault())
    }.getOrNull() ?: return ""
    val now = java.time.ZonedDateTime.now()
    val days = java.time.temporal.ChronoUnit.DAYS.between(time.toLocalDate(), now.toLocalDate())
    val timePart = time.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))
    return when {
        days <= 0L -> "今天 $timePart"
        days == 1L -> "昨天 $timePart"
        days == 2L -> "前天 $timePart"
        else -> time.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
    }
}

/** 自动匹配进度：已完成数 / 总数 */
data class MatchProgress(val done: Int, val total: Int)

/** 匹配进度中央弹窗：匹配期间不可取消，显示进度条与计数 */
@Composable
fun MatchProgressDialog(done: Int, total: Int) {
    AppDialog(onDismiss = {}) { _ ->
        Column(
            modifier = Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = "匹配网络歌曲", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(SaltTheme.colors.stroke)
            ) {
                val fraction = if (total > 0) done.toFloat() / total else 0f
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(fraction.coerceIn(0f, 1f))
                        .background(SaltTheme.colors.highlight)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "正在匹配 $done / $total",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
        }
    }
}

/** 匹配结果中央弹窗：有失败歌曲时提示，「查看」为主题色默认选项 */
@Composable
fun MatchResultDialog(
    failedCount: Int,
    onDismiss: () -> Unit,
    onView: () -> Unit
) {
    DialogCard(onDismiss = onDismiss) { close ->
        Text(text = "匹配网络歌曲", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "有 $failedCount 首歌曲匹配失败。",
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
                text = "确定",
                color = SaltTheme.colors.subText,
                onClick = close
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = "查看",
                color = SaltTheme.colors.highlight,
                fontWeight = FontWeight.SemiBold,
                onClick = onView
            )
        }
    }
}

/** 单行文本输入弹窗（新建歌单、重命名） */
@Composable
fun TextInputDialog(
    title: String,
    hint: String,
    initial: String = "",
    description: String? = null,
    confirmText: String = "确定",
    // true 时允许留空确认（例如清空签名）
    allowBlank: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember { mutableStateOf(initial) }
    DialogCard(onDismiss = onDismiss) { close ->
        Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        if (!description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = description, color = SaltTheme.colors.subText, fontSize = 13.sp)
        }
        Spacer(modifier = Modifier.height(14.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(SaltTheme.colors.subBackground)
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            if (value.isEmpty()) {
                Text(text = hint, color = SaltTheme.colors.subText, fontSize = 15.sp)
            }
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = SaltTheme.colors.text,
                    fontSize = 15.sp,
                    fontFamily = AppFontFamily
                ),
                cursorBrush = SolidColor(SaltTheme.colors.highlight),
                modifier = Modifier.fillMaxWidth().trackTextInputFocus()
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            DialogActionButton(
                text = "取消",
                color = SaltTheme.colors.subText,
                onClick = close
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = confirmText,
                color = if (allowBlank || value.isNotBlank()) {
                    SaltTheme.colors.highlight
                } else {
                    SaltTheme.colors.subText
                },
                fontWeight = FontWeight.Medium,
                onClick = {
                    if (allowBlank) {
                        onConfirm(if (value.isBlank()) "" else value.trim())
                    } else if (value.isNotBlank()) {
                        onConfirm(value.trim())
                    }
                }
            )
        }
    }
}

/** 带加号的小圆形按钮（列表项右侧“下一首播放”） */
@Composable
fun SmallPlusButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val plusColor = if (light) Color(0xFF969EA9) else Color(0xFF959FAB)
    val background by animateColorAsState(
        targetValue = when {
            pressed -> if (light) Color.White else Color(0xFF2F2F2F)
            hovered -> if (light) Color.White else Color(0xFF2A2A2A)
            else -> if (light) Color(0xFFEDEDED) else Color(0xFF1A1A1A)
        },
        animationSpec = tween(HoverFadeMs),
        label = "smallPlusBg"
    )
    Box(
        modifier = modifier
            .size(28.dp)
            .clip(CircleShape)
            .hoverable(interactionSource = interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .background(background),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(5.7.dp)) {
                val length = size.width
                val thickness = 0.9.dp.toPx().coerceAtMost(length)
                val radius = androidx.compose.ui.geometry.CornerRadius(thickness / 2f)
                drawRoundRect(
                    color = plusColor,
                    topLeft = Offset(0f, (length - thickness) / 2f),
                    size = androidx.compose.ui.geometry.Size(length, thickness),
                    cornerRadius = radius
                )
                drawRoundRect(
                    color = plusColor,
                    topLeft = Offset((length - thickness) / 2f, 0f),
                    size = androidx.compose.ui.geometry.Size(thickness, length),
                    cornerRadius = radius
                )
            }
        }
    }
}

/** 悬停高亮的可点击区域（用于卡片、列表行） */
@Composable
fun HoverableBox(
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val light = isLightTheme()
    val hoverAlpha by animateFloatAsState(
        targetValue = if (hovered && !pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "hoverBoxHover"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(HoverFadeMs),
        label = "hoverBoxPress"
    )
    Box(
        modifier = modifier
            .background(hoverFill(light).copy(alpha = hoverAlpha))
            .background(pressFill(light).copy(alpha = pressAlpha))
            .hoverable(interactionSource = interaction)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
        content = content
    )
}
