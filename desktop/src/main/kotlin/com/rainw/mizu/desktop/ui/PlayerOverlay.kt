@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.PlayerBackground
import com.rainw.mizu.desktop.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Image as SkiaImage
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect as SkiaRect
import org.jetbrains.skia.Surface
import kotlin.math.roundToInt

/** 通用拖动滑块：用于设置页音量等 */
@Composable
fun DragSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trackColor: Color = SaltTheme.colors.stroke,
    fillColor: Color = SaltTheme.colors.highlight,
    thumbColor: Color = SaltTheme.colors.highlight,
    thumbRadius: Dp = 6.dp,
    trackHeight: Dp = 3.dp,
    onValueChangeFinished: (() -> Unit)? = null
) {
    var widthPx by remember { mutableIntStateOf(0) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    val rPx = with(LocalDensity.current) { thumbRadius.toPx() }

    fun update(x: Float) {
        if (widthPx <= 0) return
        val usable = (widthPx - rPx * 2).coerceAtLeast(1f)
        currentOnChange(((x - rPx) / usable).coerceIn(0f, 1f))
    }

    Box(
        modifier = modifier
            .height(28.dp)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        update(it.x)
                        tryAwaitRelease()
                        currentOnFinished?.invoke()
                    }
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { update(it.x) },
                    onDragEnd = { currentOnFinished?.invoke() },
                    onDragCancel = { currentOnFinished?.invoke() },
                    onDrag = { change, _ ->
                        update(change.position.x)
                        change.consume()
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val th = trackHeight.toPx()
            val r = thumbRadius.toPx()
            val usable = (size.width - r * 2).coerceAtLeast(1f)
            val v = value.coerceIn(0f, 1f)
            val x = r + usable * v
            val corner = CornerRadius(th / 2f)
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(r, cy - th / 2f),
                size = Size(usable, th),
                cornerRadius = corner
            )
            drawRoundRect(
                color = fillColor,
                topLeft = Offset(r, cy - th / 2f),
                size = Size(usable * v, th),
                cornerRadius = corner
            )
            drawCircle(color = thumbColor, radius = r, center = Offset(x, cy))
        }
    }
}

/** 底栏位置度量：用于播放页从底栏顶边开始上滑展开、下滑收起 */
data class MiniMetrics(
    val barTop: Float = 0f,
    val barLeft: Float = 0f
)

/** 播放页面板顶边位置：与安卓一致，展开曲线为 smoothstep(0, 0.9, progress) */
internal fun overlayPanelTop(barTop: Float, progress: Float): Float {
    if (barTop <= 0f) return 0f
    return barTop * (1f - smoothstep(0f, 0.9f, progress))
}

/** 迷你播放条切换歌词行的动画 */
private const val LyricSwitchMs = 450
private val LyricSwitchEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

/** 把封面预模糊成低分辨率位图并缓存：动画期间只需拉伸贴图，避免每帧对全窗口做模糊 */
private suspend fun buildBlurredBackdrop(art: ImageBitmap): ImageBitmap? =
    withContext(Dispatchers.Default) {
        runCatching {
            val source = SkiaImage.makeFromBitmap(art.asSkiaBitmap())
            val width = 256
            val height = 176
            val surface = Surface.makeRasterN32Premul(width, height)
            val paint = Paint().apply {
                isAntiAlias = true
                imageFilter = ImageFilter.makeBlur(14f, 14f, FilterTileMode.CLAMP)
            }
            surface.canvas.drawImageRect(
                source,
                SkiaRect.makeWH(source.width.toFloat(), source.height.toFloat()),
                SkiaRect.makeWH(width.toFloat(), height.toFloat()),
                paint
            )
            val result = surface.makeImageSnapshot().toComposeImageBitmap()
            runCatching { paint.close() }
            runCatching { surface.close() }
            runCatching { source.close() }
            result
        }.getOrNull()
    }

@Composable
private fun rememberBlurredBackdrop(song: Song, art: ImageBitmap?): ImageBitmap? {
    val backdrop by produceState<ImageBitmap?>(initialValue = null, song.key, art) {
        value = if (art == null) null else buildBlurredBackdrop(art)
    }
    return backdrop
}

/**
 * Windows 播放浮层：直接套用手机端 Pad 界面，
 * 左侧专辑封面 + 播放控件，右侧歌词，背景使用封面模糊。
 * 展开/收起进度由外层统一管理，支持鼠标从底栏上拖展开、在面板上拖拽收起。
 */
@Composable
fun PlayerOverlay(
    progress: Animatable<Float, AnimationVector1D>,
    controller: PlayerController,
    barTop: Float,
    barLeft: Float,
    dragging: Boolean,
    background: PlayerBackground,
    showLyricTranslation: Boolean,
    onToggleLyricTranslation: (Boolean) -> Unit,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    onQueue: () -> Unit,
    onMore: () -> Unit,
    onArtistClick: () -> Unit = {},
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit
) {
    val song = controller.current
    if (song == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var lyricStyleOpen by remember { mutableStateOf(false) }

    val art = rememberAlbumArt(song)
    val backdrop = rememberBlurredBackdrop(song, art)
    val density = LocalDensity.current
    val dragState = rememberDraggableState { delta -> onDrag(delta) }
    val dragModifier = Modifier.draggable(
        state = dragState,
        orientation = Orientation.Vertical,
        onDragStarted = { onDragStart() },
        onDragStopped = { velocity -> onDragEnd(velocity) }
    )
    // 只控制底栏副本的挂载阈值，避免进度每帧变化触发整棵界面重组；拖动期间保持挂载，防止手势中途被移除
    val barCopyThreshold by remember {
        derivedStateOf { progress.value < 0.28f }
    }
    val showBarCopy = barCopyThreshold || dragging

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
    ) {
        val screenHeight = constraints.maxHeight.toFloat()
        val panelOffset = { p: Float -> IntOffset(0, overlayPanelTop(barTop, p).roundToInt()) }

        // 面板底色：始终不透明，从底栏顶边向上长出来
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { panelOffset(progress.value) }
                .background(SaltTheme.colors.subBackground)
        )

        // 背景层：封面模糊 + 深色纵向渐变，保证白色文字清晰
        // 裁剪到面板自身边界，避免放大 1.08 的模糊图从面板顶边溢出盖住下层页面
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { panelOffset(progress.value) }
                .graphicsLayer { alpha = smoothstep(0.06f, 0.70f, progress.value) }
                .clipToBounds()
        ) {
            when (background) {
                PlayerBackground.Blur -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF15151C))
                    ) {
                        if (backdrop != null) {
                            Image(
                                bitmap = backdrop,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = 1.08f
                                        scaleY = 1.08f
                                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                                    }
                            )
                        }
                    }
                }
                PlayerBackground.Fluid -> {
                    // 流光背景预留：等与安卓端流光样式同步后再启用此分支
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF15151C))
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color(0xFF15151C).copy(alpha = 0.62f),
                            0.5f to Color(0xFF0C0C12).copy(alpha = 0.72f),
                            1f to Color(0xFF050508).copy(alpha = 0.88f)
                        )
                    )
            )
        }

        // 播放页内容层：去掉圆角，铺满整个窗口；整体跟随面板顶边移动
        Box(
            modifier = Modifier
                .fillMaxSize()
                .offset { panelOffset(progress.value) }
                .graphicsLayer { alpha = smoothstep(0.42f, 0.80f, progress.value) }
                .then(dragModifier)
        ) {
            PlayerScreen(
                p = 1f,
                controller = controller,
                page = 0,
                onPageChange = {},
                onOpenQueue = onQueue,
                onMore = onMore,
                onArtistClick = onArtistClick,
                onOpenLyricStyle = { lyricStyleOpen = true },
                showLyricTranslation = showLyricTranslation,
                onToggleLyricTranslation = { onToggleLyricTranslation(!showLyricTranslation) },
                layoutMode = PlayerLayoutMode.Tablet,
                onClose = onClose,
                lyricDragModifier = dragModifier,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 展开初期在面板顶边显示底栏副本，视觉上就是底栏本身上升
        if (showBarCopy) {
            val startPadding = with(density) { barLeft.coerceAtLeast(0f).toDp() }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { panelOffset(progress.value) }
                    .graphicsLayer { alpha = 1f - smoothstep(0.02f, 0.24f, progress.value) }
                    .padding(start = startPadding)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Vertical,
                            onDragStarted = { onDragStart() },
                            onDragStopped = { velocity -> onDragEnd(velocity) }
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onOpen
                        )
                ) {
                    MiniPlayerBar(
                        controller = controller,
                        onOpen = onOpen,
                        onMore = onMore,
                        interactive = false
                    )
                }
            }
        }
    }

    if (lyricStyleOpen) {
        LyricStyleDialog(onDismiss = { lyricStyleOpen = false })
    }
}

/** 底部迷你播放条：与手机端一致，第二行显示当前歌词，支持鼠标上拖展开播放页 */
@Composable
fun MiniPlayerBar(
    controller: PlayerController,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    onDragStart: () -> Unit = {},
    onDragUp: (Float) -> Unit = {},
    onDragEnd: (Float) -> Unit = {},
    onMetrics: (MiniMetrics) -> Unit = {},
    alpha: Float = 1f,
    interactive: Boolean = true
) {
    val song = controller.current
    val art = song?.let { rememberAlbumArt(it) }
    val duration = controller.durationMs.takeIf { it > 0 } ?: (song?.durationMs ?: 0L)
    val fraction = if (duration > 0) {
        (controller.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    } else {
        0f
    }
    val subtitle = controller.currentLyricLine(LyricStyleHolder.style.leadMs)
        ?: song?.artist
        ?: "从媒体库选择歌曲开始播放"
    val light = isLightTheme()
    val barColor = if (light) Color(0xFFF9F9F9) else SaltTheme.colors.subBackground
    val hasSong = song != null

    val currentOnDragUp by rememberUpdatedState(onDragUp)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnMetrics by rememberUpdatedState(onMetrics)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val dragState = rememberDraggableState { delta -> currentOnDragUp(delta) }
    val interaction = remember { MutableInteractionSource() }

    val gestureModifier = if (hasSong && interactive) {
        Modifier
            .draggable(
                state = dragState,
                orientation = Orientation.Vertical,
                onDragStarted = { currentOnDragStart() },
                onDragStopped = { velocity -> currentOnDragEnd(velocity) }
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = { currentOnOpen() }
            )
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha }
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInRoot()
                currentOnMetrics(MiniMetrics(barTop = bounds.top, barLeft = bounds.left))
            }
            .then(gestureModifier)
            .background(barColor)
    ) {
        // 播放进度细线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(SaltTheme.colors.stroke)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(SaltTheme.colors.highlight)
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AlbumCover(art = art, size = 42.dp, corner = 6.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            controller.loading -> "正在加载..."
                            song != null -> song.title
                            else -> "未在播放"
                        },
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        AnimatedContent(
                            targetState = subtitle,
                            transitionSpec = {
                                (
                                    slideInVertically(
                                        animationSpec = tween(LyricSwitchMs, easing = LyricSwitchEasing)
                                    ) { height -> height } +
                                        fadeIn(tween(LyricSwitchMs / 2))
                                    ) togetherWith (
                                    slideOutVertically(
                                        animationSpec = tween(LyricSwitchMs, easing = LyricSwitchEasing)
                                    ) { height -> -height } +
                                        fadeOut(tween(LyricSwitchMs / 2))
                                    )
                            },
                            label = "miniLyric"
                        ) { text ->
                            Text(
                                text = text,
                                color = SaltTheme.colors.subText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            GlyphButton(
                glyph = if (controller.isPlaying) Glyph.Pause else Glyph.Play,
                onClick = { if (hasSong) controller.toggle() },
                enabled = hasSong,
                size = 38.dp,
                iconSize = 22.dp
            )
            GlyphButton(
                glyph = Glyph.More,
                onClick = { if (hasSong) onMore() },
                enabled = hasSong,
                size = 38.dp,
                iconSize = 20.dp
            )
        }
    }
}
