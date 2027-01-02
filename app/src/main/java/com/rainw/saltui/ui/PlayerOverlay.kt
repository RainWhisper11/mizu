package com.rainw.saltui.ui

import android.content.Context
import android.os.Build
import android.view.RoundedCorner
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// 队列页动画：整体提速，起步迅速、结尾干脆（末端斜率大，不再拖尾）
private val QueueOpenSpec = tween<Float>(
    durationMillis = 340,
    easing = CubicBezierEasing(0.12f, 0.80f, 0.20f, 1f)
)
private val QueueCloseSpec = tween<Float>(
    durationMillis = 280,
    easing = CubicBezierEasing(0.20f, 0.75f, 0.25f, 1f)
)

/**
 * 读取屏幕物理 R 角半径（像素）。
 * 依次尝试 WindowInsets 与 Display 两条路径；都拿不到（部分 ROM 不暴露）时用 50dp 兜底。
 */
@Composable
private fun rememberScreenCornerRadiusPx(): Float {
    val context = LocalContext.current
    val fallbackPx = with(LocalDensity.current) { 50.dp.toPx() }
    return remember(context, fallbackPx) {
        val measured = readCornerRadiusPx(context)
        if (measured > 0f) measured else fallbackPx
    }
}

private fun readCornerRadiusPx(context: Context): Float {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return 0f
    val fromWindow = runCatching {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val insets = wm.currentWindowMetrics.windowInsets
        maxOf(
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0,
            insets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
        ).toFloat()
    }.getOrDefault(0f)
    if (fromWindow > 0f) return fromWindow
    return runCatching {
        val display = context.display ?: return 0f
        maxOf(
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: 0,
            display.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)?.radius ?: 0
        ).toFloat()
    }.getOrDefault(0f)
}

@Composable
fun PlayerOverlay(
    p: Float,
    mini: MiniMetrics,
    page: Int,
    controller: PlayerController,
    closing: Boolean,
    onPageChange: (Int) -> Unit,
    onVerticalDrag: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onBarDragEnd: (Float) -> Unit,
    onReopen: () -> Unit,
    // 播放页右下角横三点：打开当前歌曲的操作菜单
    onMore: () -> Unit = {},
    // 歌词页 Aa：跳到设置的歌词样式页
    onOpenLyricStyle: () -> Unit = {},
    // 点歌手名：进入艺术家页
    onArtistClick: () -> Unit = {},
    // 播放器打开时的互联提示：显示 5 秒后恢复歌手行，期间点击跳转互联页
    interconnectHint: String? = null,
    onOpenInterconnect: () -> Unit = {},
    // 底部评论区键：进入评论区
    onOpenComments: () -> Unit = {}
) {
    val song = controller.current ?: return
    // 播放页完全展开后，歌手行显示互联提示 5 秒，再用动画过渡回歌手名
    var headerHintText by remember { mutableStateOf<String?>(null) }
    var headerHintVisible by remember { mutableStateOf(false) }
    var headerHintStarted by remember { mutableStateOf(false) }
    val overlayOpened = p > 0.95f
    LaunchedEffect(overlayOpened) {
        if (overlayOpened && !headerHintStarted) {
            headerHintStarted = true
            val text = interconnectHint?.takeIf { it.isNotBlank() }
            if (text != null) {
                headerHintText = text
                headerHintVisible = true
                delay(5000)
                headerHintVisible = false
            }
        }
    }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val backdropArt = rememberAlbumArt(song, 160)

    // 播放队列：位于播放页下方的一页，和底栏展开/收起同一套手势（1:1 跟手）
    val queueProgress = remember { Animatable(0f) }
    val queueScope = rememberCoroutineScope()
    val queueVisible = queueProgress.value > 0.001f
    // 记录上一次停稳的位置，松手时据此判断"已经滑了一段距离"
    var queueDragFrom by remember { mutableFloatStateOf(0f) }
    // 本次手势是否已经结算过（列表滚动与 draggable 可能同时回调结束事件）
    var queueSettled by remember { mutableStateOf(true) }
    var queueJob by remember { mutableStateOf<Job?>(null) }
    val openQueue: () -> Unit = {
        queueDragFrom = 1f
        queueSettled = true
        queueJob?.cancel()
        queueJob = queueScope.launch { queueProgress.animateTo(1f, QueueOpenSpec) }
    }
    val closeQueue: () -> Unit = {
        queueDragFrom = 0f
        queueSettled = true
        queueJob?.cancel()
        queueJob = queueScope.launch { queueProgress.animateTo(0f, QueueCloseSpec) }
    }
    // 收起播放页时队列一起消失
    LaunchedEffect(p) {
        if (p < 0.99f) queueProgress.snapTo(0f)
    }
    BackHandler(enabled = queueVisible) { closeQueue() }

    val cornerPx = rememberScreenCornerRadiusPx()
    val cornerDp = with(LocalDensity.current) { cornerPx.toDp() }
    // 手势只在播放页完全展开后生效（或正在拖动时保持），
    // 否则收起动画期间全屏会被这个手势拦截，媒体库列表无法滑动
    var dragging by remember { mutableStateOf(false) }
    val canDrag = dragging || p > 0.995f

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
    ) {
        val screenWidth = constraints.maxWidth.toFloat()
        val screenHeight = constraints.maxHeight.toFloat()
        // 最小宽度 >= 600dp 判定为平板，避免把手机横屏（宽度同样超过 600dp）误判成平板
        val layoutMode = when {
            configuration.smallestScreenWidthDp >= 600 -> PlayerLayoutMode.Tablet
            constraints.maxWidth > constraints.maxHeight -> PlayerLayoutMode.PhoneLandscape
            else -> PlayerLayoutMode.PhonePortrait
        }
        val landscapePhone = layoutMode == PlayerLayoutMode.PhoneLandscape
        val tablet = layoutMode == PlayerLayoutMode.Tablet
        // 手机横屏忽略左右安全区，按全屏宽度排布，队列页也与播放页右侧控件区对齐
        val landscapeContentWidth = screenWidth

        // 队列页手势：1:1 跟手，松手时按速度或已滑动的距离决定完成还是回退
        // 拖动期间累积进度（-1 表示尚未开始拖动），避免同一帧里的多次位移互相覆盖
        var queueDragValue by remember { mutableFloatStateOf(-1f) }
        val queueDrag: (Float) -> Unit = { delta ->
            if (queueDragValue < 0f) queueDragValue = queueProgress.value
            queueDragValue = (queueDragValue - delta / screenHeight).coerceIn(0f, 1f)
            val target = queueDragValue
            queueSettled = false
            queueJob?.cancel()
            queueJob = queueScope.launch { queueProgress.snapTo(target) }
        }
        val queueSettle: (Float) -> Unit = settle@{ velocity ->
            if (queueSettled) return@settle
            queueSettled = true
            val currentValue = if (queueDragValue >= 0f) queueDragValue else queueProgress.value
            val moved = currentValue - queueDragFrom
            val target = when {
                velocity > 600f -> 0f
                velocity < -600f -> 1f
                // 上滑进入队列：滑出一小段即可
                moved > 0.12f -> 1f
                // 下滑回播放页：要滑到播放页的进度条露出来（约 22% 屏高）才算完成
                moved < -0.22f -> 0f
                // 距离不够：回到原来那一页
                queueDragFrom >= 0.5f -> 1f
                else -> 0f
            }
            queueDragFrom = target
            queueDragValue = -1f
            queueJob?.cancel()
            queueJob = queueScope.launch {
                queueProgress.animateTo(
                    targetValue = target,
                    animationSpec = if (target > 0f) QueueOpenSpec else QueueCloseSpec
                )
            }
        }
        // 0 未定，1 播放页（展开/收起），2 队列页
        var dragMode by remember { mutableIntStateOf(0) }
        val verticalDragState = rememberDraggableState { delta ->
            if (!canDrag) return@rememberDraggableState
            if (dragMode == 0 && delta != 0f) {
                dragMode = if (queueProgress.value > 0.001f || (delta < 0f && p > 0.995f)) {
                    2
                } else {
                    1
                }
                queueDragFrom = queueProgress.value
                queueDragValue = -1f
                queueSettled = false
            }
            if (dragMode == 2) queueDrag(delta) else onVerticalDrag(delta)
        }

        // 歌词页的歌词列表占满宽度，会先把竖向手势吃掉；
        // 左右留白单独挂一层拖动：上滑开队列、下滑收起播放器（和封面页一致）。
        // 手机横屏下同一份 modifier 只挂在右侧控件区，封面不响应队列手势。
        val sideDragModifier = if (canDrag) {
            Modifier.draggable(
                state = verticalDragState,
                orientation = Orientation.Vertical,
                onDragStarted = { dragging = true },
                onDragStopped = { velocity ->
                    dragging = false
                    if (dragMode == 2) queueSettle(velocity) else onDragEnd(velocity)
                    dragMode = 0
                }
            )
        } else {
            Modifier
        }
        // 面板顶边从底栏顶端一路推到屏幕顶端：视觉上就是底栏在变高
        val grow = smoothstep(0f, 0.90f, p)
        // 收尾阶段把圆角收掉：展开动画结束后应为完整矩形，不被屏幕圆角裁切
        val cornerFactor = grow * (1f - smoothstep(0.82f, 0.995f, p))
        val surfaceTop = lerpF(mini.barTop, 0f, grow)
        val surfaceHeight = (screenHeight - surfaceTop).coerceAtLeast(1f)
        // 面板从底栏矩形开始、全程不透明（与底栏同色），视觉上就是底栏本身在变高
        val surfaceAlpha = 1f
        // 新界面整体跟着面板顶边走（顶部始终与面板顶边重合）
        // 展开与收起共用同一条淡出曲线：色块一直撑到面板贴近底栏才消失
        val imageAlpha = smoothstep(0.06f, 0.70f, p)
        val contentAlpha = smoothstep(0.42f, 0.80f, p)

        Box(
            modifier = Modifier
                .offset { IntOffset(0, surfaceTop.roundToInt()) }
                .fillMaxWidth()
                .height(with(density) { surfaceHeight.toDp() })
                .clip(RoundedCornerShape(cornerDp * cornerFactor))
                .background(SaltTheme.colors.subBackground.copy(alpha = surfaceAlpha))
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(0, surfaceTop.roundToInt()) }
                .fillMaxWidth()
                .height(with(density) { surfaceHeight.toDp() })
                // 流体背景在队列切换时保持不动，只有上层的页面内容在移动
                .graphicsLayer { alpha = imageAlpha }
                .clip(RoundedCornerShape(cornerDp * cornerFactor))
                // 交叉淡入淡出期间两层半透明叠加，底下的浅色主题页面底色会透上来发白，
                // 所以先垫一层深色底，保证换色过程只在暗色之间过渡
                .background(FluidBaseColor)
        ) {
            Crossfade(
                targetState = backdropArt,
                animationSpec = tween(900),
                label = "backdrop"
            ) { image ->
                FluidBackdrop(
                    image = image,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.06f),
                            0.45f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.18f)
                        )
                    )
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = contentAlpha
                    // 队列页在播放页下方：上滑时播放页整体上移出屏，队列从底部跟进；
                    // 手机横屏 / 平板只有右侧区域移动（在 PlayerScreen 内处理），封面保持不动
                    translationY = if (landscapePhone || tablet) surfaceTop else surfaceTop - queueProgress.value * screenHeight
                }
                .clip(RoundedCornerShape(cornerDp * cornerFactor))
                // 手势挂在这一层：随面板移动，收起面板上方露出媒体库的区域不再拦截触摸
                .then(
                    if (canDrag && !landscapePhone) {
                        Modifier
                            .draggable(
                                state = verticalDragState,
                                orientation = Orientation.Vertical,
                                onDragStarted = { dragging = true },
                                onDragStopped = { velocity ->
                                    dragging = false
                                    if (dragMode == 2) {
                                        queueSettle(velocity)
                                    } else {
                                        onDragEnd(velocity)
                                    }
                                    dragMode = 0
                                }
                            )
                    } else {
                        Modifier
                    }
                )
        ) {
            PlayerScreen(
                p = p,
                controller = controller,
                page = page,
                onPageChange = onPageChange,
                onOpenQueue = openQueue,
                onMore = onMore,
                onOpenLyricStyle = onOpenLyricStyle,
                onArtistClick = onArtistClick,
                onOpenComments = onOpenComments,
                interconnectHint = headerHintText,
                showInterconnectHint = headerHintVisible,
                onOpenInterconnect = onOpenInterconnect,
                lyricDragModifier = if (landscapePhone) Modifier else sideDragModifier,
                layoutMode = layoutMode,
                queueProgress = { queueProgress.value },
                paneDragModifier = if (landscapePhone) sideDragModifier else Modifier,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 底栏元素：先出现在播放页顶部（与面板顶边重合），随面板一起下降/上升，最终落回底栏原位
        if (p < 0.28f && mini.barTop > 0f) {
            val barAlpha = 1f - smoothstep(0.02f, 0.24f, p)
            if (barAlpha > 0.001f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset { IntOffset(0, surfaceTop.roundToInt()) }
                        .clip(RoundedCornerShape(cornerDp * cornerFactor))
                        .graphicsLayer { alpha = barAlpha }
                        .pointerInput(Unit) {}
                ) {
                    MiniPlayerBar(
                        controller = controller,
                        onOpen = {},
                        onDragUp = {},
                        onDragEnd = {},
                        onMetrics = {}
                    )
                }
            }
        }

        // 收起动画进行中，底栏区域仍可点击或上扫打断收起，直接重新展开
        if (closing && mini.barTop > 0f) {
            Box(
                modifier = Modifier
                    .offset { IntOffset(0, mini.barTop.roundToInt()) }
                    .fillMaxWidth()
                    .height(
                        with(density) {
                            (screenHeight - mini.barTop).coerceAtLeast(1f).toDp()
                        }
                    )
                    .draggable(
                        state = rememberDraggableState { delta -> onVerticalDrag(delta) },
                        orientation = Orientation.Vertical,
                        onDragStopped = { velocity -> onBarDragEnd(velocity) }
                    )
                    .pointerInput(Unit) {
                        detectTapGestures { onReopen() }
                    }
            )
        }

        // 播放队列：播放器下方的独立页面，上滑时跟随手指 1:1 从底部推入；
        // 手机横屏下队列只占右侧控件区，左侧专辑封面保持可见
        if (queueVisible) {
            val queueModifier = if (landscapePhone) {
                Modifier
                    .fillMaxHeight()
                    .width(with(density) { (landscapeContentWidth * PlayerLandscapePaneWeight).toDp() })
                    .offset {
                        IntOffset(
                            (landscapeContentWidth * PlayerLandscapeCoverWeight).roundToInt(),
                            ((1f - queueProgress.value) * screenHeight).roundToInt()
                        )
                    }
            } else if (tablet) {
                // 平板队列只占右侧歌词区：封面区保持可见，列表从右侧面板底部滑入
                Modifier
                    .fillMaxHeight()
                    .width(with(density) { (screenWidth * PlayerTabletRightWeight).toDp() })
                    .offset {
                        IntOffset(
                            (screenWidth * PlayerTabletLeftWeight).roundToInt(),
                            ((1f - queueProgress.value) * screenHeight).roundToInt()
                        )
                    }
            } else {
                Modifier
                    .fillMaxSize()
                    .offset {
                        IntOffset(
                            0,
                            ((1f - queueProgress.value) * screenHeight).roundToInt()
                        )
                    }
            }
            QueuePage(
                controller = controller,
                onDragStarted = {
                    queueDragFrom = queueProgress.value
                    queueDragValue = -1f
                    queueSettled = false
                },
                onVerticalDrag = queueDrag,
                onDragEnd = queueSettle,
                modifier = queueModifier
            )
        }
    }
}
