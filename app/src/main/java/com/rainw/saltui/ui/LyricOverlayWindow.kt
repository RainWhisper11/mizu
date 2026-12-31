package com.rainw.saltui.ui

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.rainw.saltui.data.LyricOverlaySettings
import com.rainw.saltui.data.LyricOverlayStyle
import com.rainw.saltui.data.OverlayPermission
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.ProgressBarSettings
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** 供悬浮窗内部组合读取的易变状态 */
private class OverlayHost {
    var hidden by mutableStateOf(true)
    var highlight by mutableStateOf(Color.White)
    var secondary by mutableStateOf(Color.White)
}

/**
 * 悬浮窗专用的 LifecycleOwner。
 * 不能直接用 Activity 的 lifecycle：应用退到后台时 Activity 会进入 STOPPED，
 * Compose 的 windowRecomposer 会随之暂停，悬浮窗就不再重组（歌词不滚动、该显示时也不显示）。
 * 这里始终保持 RESUMED，让悬浮窗的动画与状态更新与 Activity 生命周期解耦。
 */
private class OverlayLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateController.savedStateRegistry

    init {
        savedStateController.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState != Lifecycle.State.DESTROYED) {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

/** 悬浮窗实例的引用，便于参数变化时更新位置 */
private class OverlayHandle {
    var windowManager: WindowManager? = null
    var view: ComposeView? = null
    var params: WindowManager.LayoutParams? = null
}

/**
 * 系统悬浮窗歌词。需要 SYSTEM_ALERT_WINDOW 权限；未开启或被拒绝时不创建窗口。
 * 内容用 Compose 渲染，切行动画与底栏歌词一致。
 */
@Composable
fun LyricOverlayWindow(
    controller: PlayerController,
    settings: LyricOverlaySettings,
    hidden: Boolean,
    highlightColor: Color,
    secondaryColor: Color
) {
    val context = LocalContext.current
    val style = settings.style
    // 权限只在开关打开时检查一次，避免每帧调用；手动信任后跳过系统检测
    val trusted = OverlayPermission.trusted
    val permitted = remember(style.enabled, trusted) {
        trusted || Settings.canDrawOverlays(context)
    }
    val host = remember { OverlayHost() }
    val handle = remember { OverlayHandle() }
    val density = LocalDensity.current
    // 与窗口内一致：淡出带 = 半个原文行高 + 用户偏移
    val fadePx = with(density) {
        ((settings.style.originalSizeSp * 1.45f).sp.toPx() * 0.5f + settings.style.fadeOffsetDp.dp.toPx())
            .coerceAtLeast(0f)
    }

    SideEffect {
        host.hidden = hidden
        host.highlight = highlightColor
        host.secondary = secondaryColor
    }

    DisposableEffect(style.enabled, permitted) {
        val activity = context as? ComponentActivity
        if (!style.enabled || !permitted || activity == null) {
            onDispose { }
        } else {
            val windowManager =
                context.applicationContext.getSystemService(WindowManager::class.java)
            // 始终 RESUMED 的生命周期，保证退到后台后悬浮窗仍能重组
            val overlayLifecycle = OverlayLifecycleOwner()
            val view = ComposeView(context).apply {
                setViewTreeLifecycleOwner(overlayLifecycle)
                setViewTreeViewModelStoreOwner(activity)
                setViewTreeSavedStateRegistryOwner(overlayLifecycle)
                setContent {
                    OverlayLyricContent(
                        controller = controller,
                        settings = settings,
                        host = host
                    )
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                // 顶部有一个淡出带，减掉它让歌词正文落在设定的纵向位置
                y = (screenHeightPx(context) * settings.style.yFraction - fadePx).roundToInt()
            }
            val added = runCatching { windowManager.addView(view, params) }.isSuccess
            if (added) {
                handle.windowManager = windowManager
                handle.view = view
                handle.params = params
            }
            onDispose {
                handle.windowManager = null
                handle.view = null
                handle.params = null
                if (added) runCatching { windowManager.removeView(view) }
                overlayLifecycle.destroy()
            }
        }
    }

    // 纵向位置滑块变化时同步窗口参数
    LaunchedEffect(style.yFraction, fadePx) {
        val windowManager = handle.windowManager ?: return@LaunchedEffect
        val view = handle.view ?: return@LaunchedEffect
        val params = handle.params ?: return@LaunchedEffect
        params.y = (screenHeightPx(context) * style.yFraction - fadePx).roundToInt()
        runCatching { windowManager.updateViewLayout(view, params) }
    }
}

private fun screenHeightPx(context: Context): Int = context.resources.displayMetrics.heightPixels

private fun screenWidthPx(context: Context): Int = context.resources.displayMetrics.widthPixels

@Composable
private fun OverlayLyricContent(
    controller: PlayerController,
    settings: LyricOverlaySettings,
    host: OverlayHost
) {
    val style = settings.style
    val lyrics = controller.lyrics
    // 用 derivedStateOf 收敛重组：只有行号变化时才重组，位置高频刷新不会带来多余绘制
    val index by remember(lyrics) {
        derivedStateOf {
            // 关闭动画时忽略提前过渡，直接按当前播放位置取行
            val lead = if (settings.style.hardCut) 0L else LyricStyleHolder.style.leadMs
            lyrics?.indexAt(controller.lyricPositionMs + lead) ?: -1
        }
    }
    val line = if (index >= 0) lyrics?.lines?.getOrNull(index) else null

    val visible = line != null && !host.hidden
    val dim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(320),
        label = "overlayDim"
    )
    // 原文与译文共用同一个色号和透明度
    val baseColor = if (style.colorArgb == 0) host.highlight else Color(style.colorArgb)
    val color = baseColor.copy(alpha = style.alpha.coerceIn(0f, 1f))

    val density = LocalDensity.current
    val screenWidth = screenWidthPx(LocalContext.current)
    val originalLineHeight = with(density) { (style.originalSizeSp * 1.45f).sp.toDp() }
    val translationLineHeight = with(density) { (style.translationSizeSp * 1.45f).sp.toDp() }
    val gapHeight = style.lineGapDp.dp
    val gapEnPx = with(density) { style.lineGapEnDp.dp.toPx() }
    val textAlign = if (style.alignLeft) TextAlign.Start else TextAlign.Center
    // 水平位移只由相对偏移决定，0 时保持居中（或靠左）不动
    val shift = (screenWidth * style.xOffset * 0.5f).roundToInt()

    val originalHpx = with(density) { originalLineHeight.toPx() }
    val translationHpx = with(density) { translationLineHeight.toPx() }
    val gapPx = with(density) { gapHeight.toPx() }
    // 淡出带取半个原文行高，随字号自动缩放；关闭动画时不留淡出带，改为硬切
    val fadePx = if (style.hardCut) {
        0f
    } else {
        (originalHpx * 0.5f + with(density) { style.fadeOffsetDp.dp.toPx() })
            .coerceAtLeast(0f)
    }
    val lines = lyrics?.lines.orEmpty()

    // 原文是英文的行用单独的译文间距（英文行更矮，需要收得更紧）
    fun gapPxAt(i: Int): Float {
        val text = lines.getOrNull(i)?.text ?: return gapPx
        return if (isLatinText(text)) gapEnPx else gapPx
    }

    fun lineHeightPx(i: Int): Float {
        // 间距允许为负，但行高本身不能小于 1px，否则布局会崩
        val height = if (lines.getOrNull(i)?.translation.isNullOrBlank()) {
            originalHpx
        } else {
            originalHpx + gapPxAt(i) + translationHpx
        }
        return height.coerceAtLeast(1f)
    }

    fun lineTopPx(i: Int): Float {
        var top = 0f
        for (j in 0 until i.coerceAtMost(lines.size)) top += lineHeightPx(j)
        return top
    }

    // 视口贴合当前行实际高度（无译文时不留空行），上下各留一条淡出带
    val currentLineHeightPx = if (index >= 0) lineHeightPx(index) else originalHpx
    val viewportHeight = with(density) { (currentLineHeightPx + fadePx * 2).toDp() }

    // 旧行与新行同速滚动：整体向上平移一行，边界处靠遮罩淡出
    val scroll = remember { Animatable(0f) }
    var lastIndex by remember { mutableStateOf(-1) }
    // 行号变化时滚动；关闭动画时直接定位，仅字号/间距变化时直接对齐
    LaunchedEffect(index, originalHpx, translationHpx, gapPx, gapEnPx, style.hardCut) {
        if (index < 0) return@LaunchedEffect
        val target = -lineTopPx(index)
        if (!style.hardCut && index != lastIndex) {
            lastIndex = index
            scroll.animateTo(target, tween(450, easing = OverlayLyricEasing))
        } else {
            lastIndex = index
            scroll.snapTo(target)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(shift, 0) }
            .graphicsLayer {
                alpha = dim
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .padding(horizontal = 16.dp)
            .height(viewportHeight)
            .clipToBounds()
            .drawWithContent {
                drawContent()
                if (!style.hardCut) {
                    // 渐变带至少留 1px，避免偏移把淡出距离压成 0 时出现硬边
                    val fade = fadePx.coerceAtLeast(1f)
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black,
                            startY = 0f,
                            endY = fade
                        ),
                        blendMode = BlendMode.DstIn
                    )
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            1f to Color.Transparent,
                            startY = size.height - fade,
                            endY = size.height
                        ),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
    ) {
        // 只绘制当前行附近的几行，滚动过程里上下各留一行做淡入淡出
        val from = (index - 2).coerceAtLeast(0)
        val to = (index + 3).coerceAtMost(lines.size)
        // 行心离视口中心的距离达到一行高时完全透明：切行时新行淡入、旧行淡出
        val fadeRampPx = currentLineHeightPx.coerceAtLeast(1f)
        for (i in from until to) {
            val item = lines[i]
            val top = lineTopPx(i)
            val lineHeight = lineHeightPx(i)
            // 用 Box + 绝对定位代替 Column + padding：间距为负值时 padding 会抛异常
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(with(density) { lineHeight.toDp() })
                    .graphicsLayer {
                        if (style.hardCut) {
                            // 硬切：只显示当前行，其他行完全透明
                            alpha = if (i == index) 1f else 0f
                        } else {
                            // 滚动过程中按偏移量做透明度淡入淡出，消除滑动到边界时的硬切割线
                            val centerY = fadePx + top + scroll.value + lineHeight * 0.5f
                            val viewportCenterY = fadePx + currentLineHeightPx * 0.5f
                            alpha = (1f - abs(centerY - viewportCenterY) / fadeRampPx)
                                .coerceIn(0f, 1f)
                        }
                    }
                    .offset {
                        // 内容整体下移一个淡出带，静止时歌词落在中间的完整显示区
                        IntOffset(0, (fadePx + top + scroll.value).roundToInt())
                    }
            ) {
                val originalJapanese = isJapaneseLyric(item.text, !item.translation.isNullOrBlank())
                BasicText(
                    text = item.text,
                    style = TextStyle(
                        color = color,
                        fontSize = style.originalSizeSp.sp,
                        lineHeight = (style.originalSizeSp * 1.45f).sp,
                        textAlign = textAlign
                    ).asJapaneseLyric(originalJapanese),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
                val translation = item.translation
                if (!translation.isNullOrBlank()) {
                    BasicText(
                        text = translation,
                        style = TextStyle(
                            color = color,
                            fontSize = style.translationSizeSp.sp,
                            lineHeight = (style.translationSizeSp * 1.45f).sp,
                            textAlign = textAlign
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset {
                                IntOffset(0, (originalHpx + gapPxAt(i)).roundToInt())
                            }
                    )
                }
            }
        }
    }
}

private val OverlayLyricEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

/** 每秒刷新一次的进度条：两次刷新之间用 950ms 的缓动补间，看起来是连续增长 */
private val ProgressTickEasing = CubicBezierEasing(0.33f, 0f, 0.25f, 1f)

/**
 * 系统悬浮窗顶部进度条。显示条件与悬浮窗歌词一致：开启开关、有悬浮窗权限、
 * 正在播放且没有展开播放页。宽度铺满屏幕，消失时整体淡出。
 */
@Composable
fun ProgressBarOverlayWindow(
    controller: PlayerController,
    settings: ProgressBarSettings,
    hidden: Boolean,
    highlightColor: Color
) {
    val context = LocalContext.current
    val style = settings.style
    val trusted = OverlayPermission.trusted
    val permitted = remember(style.enabled, trusted) {
        trusted || Settings.canDrawOverlays(context)
    }
    val host = remember { OverlayHost() }
    val handle = remember { OverlayHandle() }
    val density = LocalDensity.current

    SideEffect {
        host.hidden = hidden
        host.highlight = highlightColor
    }

    DisposableEffect(style.enabled, permitted) {
        val activity = context as? ComponentActivity
        if (!style.enabled || !permitted || activity == null) {
            onDispose { }
        } else {
            val windowManager =
                context.applicationContext.getSystemService(WindowManager::class.java)
            val overlayLifecycle = OverlayLifecycleOwner()
            val view = ComposeView(context).apply {
                setViewTreeLifecycleOwner(overlayLifecycle)
                setViewTreeViewModelStoreOwner(activity)
                setViewTreeSavedStateRegistryOwner(overlayLifecycle)
                setContent {
                    ProgressBarContent(
                        controller = controller,
                        settings = settings,
                        host = host
                    )
                }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                // 高度取负值时整条向上移动，可压到状态栏区域
                y = with(density) { style.barHeightDp.dp.roundToPx() }.coerceAtMost(0)
            }
            val added = runCatching { windowManager.addView(view, params) }.isSuccess
            if (added) {
                handle.windowManager = windowManager
                handle.view = view
                handle.params = params
            }
            onDispose {
                handle.windowManager = null
                handle.view = null
                handle.params = null
                if (added) runCatching { windowManager.removeView(view) }
                overlayLifecycle.destroy()
            }
        }
    }

    // 高度滑块变化时同步窗口的纵向位置（负值向上）
    LaunchedEffect(style.barHeightDp, density) {
        val windowManager = handle.windowManager ?: return@LaunchedEffect
        val view = handle.view ?: return@LaunchedEffect
        val params = handle.params ?: return@LaunchedEffect
        params.y = with(density) { style.barHeightDp.dp.roundToPx() }.coerceAtMost(0)
        runCatching { windowManager.updateViewLayout(view, params) }
    }
}

@Composable
private fun ProgressBarContent(
    controller: PlayerController,
    settings: ProgressBarSettings,
    host: OverlayHost
) {
    val style = settings.style
    val density = LocalDensity.current
    val color = (if (style.colorArgb == 0) host.highlight else Color(style.colorArgb))
        .copy(alpha = style.alpha.coerceIn(0f, 1f))
    val visible = !host.hidden && controller.current != null
    val songKey = controller.current?.key ?: ""

    // 一秒刷新一次进度；切歌时 LaunchedEffect 重启，立刻拿到新歌的位置
    var fraction by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(visible, songKey) {
        while (true) {
            val duration = controller.durationMs
            fraction = if (duration > 0L) {
                (controller.positionMs.toFloat() / duration).coerceIn(0f, 1f)
            } else {
                0f
            }
            delay(1000)
        }
    }

    // 条带高度：正值就是条带高度；负值表示整条上移，条带只保留线条高度
    val bandHeight = if (style.barHeightDp > 0f) style.barHeightDp.dp else style.lineHeightDp.dp
    // 出现 / 消失都用透明度淡入淡出
    val fade by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "progressBarFade"
    )

    Box(modifier = Modifier.fillMaxWidth()) {
        // 按歌曲重置动画，避免换歌时进度条从上一首的位置往回收
        key(songKey) {
            val shown by animateFloatAsState(
                targetValue = fraction,
                animationSpec = tween(durationMillis = 950, easing = ProgressTickEasing),
                label = "progressBarFraction"
            )
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(bandHeight)
                    .clipToBounds()
                    .graphicsLayer { alpha = fade }
            ) {
                val barHeight = size.height
                if (barHeight <= 0.5f) return@Canvas
                val thickness = with(density) { style.lineHeightDp.dp.toPx() }
                    .coerceIn(1f, barHeight)
                val centerY = barHeight / 2f
                val width = size.width * shown
                if (width <= 0f) return@Canvas
                val top = centerY - thickness / 2f
                if (style.roundedEnd) {
                    // 只在生长的一端做圆角：左端贴屏幕边缘保持直角
                    val radius = min(thickness / 2f, width)
                    if (width > radius) {
                        drawRect(color, topLeft = Offset(0f, top), size = Size(width - radius, thickness))
                    }
                    drawCircle(color, radius = radius, center = Offset(width - radius, centerY))
                } else {
                    drawRect(color, topLeft = Offset(0f, top), size = Size(width, thickness))
                }
            }
        }
    }
}

/** 原文是否以拉丁字母为主（英文原文），用来决定用哪一套译文间距 */
private fun isLatinText(text: String): Boolean {
    val letters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
    val visible = text.count { !it.isWhitespace() }
    return visible > 0 && letters >= visible * 0.6f
}
