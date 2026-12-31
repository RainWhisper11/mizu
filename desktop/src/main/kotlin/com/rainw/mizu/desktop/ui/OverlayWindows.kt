package com.rainw.mizu.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.rememberWindowState
import com.moriafly.salt.ui.darkSaltColors
import com.moriafly.salt.ui.lightSaltColors
import com.rainw.mizu.desktop.data.LyricOverlaySettings
import com.rainw.mizu.desktop.data.LyricOverlayStyle
import com.rainw.mizu.desktop.data.ProgressBarSettings
import com.rainw.mizu.desktop.data.ProgressBarStyle
import com.rainw.mizu.desktop.data.SettingsStore
import com.rainw.mizu.desktop.data.ThemeMode
import com.sun.jna.Library
import com.sun.jna.Native
import kotlinx.coroutines.delay
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Window as AwtWindow
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** 悬浮窗在屏幕上的像素位置与大小 */
private data class OverlayBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

/** 顶部进度条每两次刷新之间用缓动补间，看起来是连续增长 */
private val ProgressTickEasing = CubicBezierEasing(0.33f, 0f, 0.25f, 1f)

/** 歌词切行动画缓动 */
private val OverlayLyricEasing = CubicBezierEasing(0.42f, 0f, 0.2f, 1f)

/** 已经登记过的悬浮窗，判断应用是否在前台时排除它们 */
private val overlayWindows: MutableSet<AwtWindow> =
    Collections.newSetFromMap(WeakHashMap())

private interface OverlayUser32 : Library {
    fun GetWindowLong(hWnd: Long, nIndex: Int): Int
    fun SetWindowLong(hWnd: Long, nIndex: Int, dwNewLong: Int): Int
}

private val overlayUser32: OverlayUser32? by lazy {
    runCatching { Native.load("user32", OverlayUser32::class.java) }.getOrNull()
}

/** 以主显示器为准返回屏幕范围（物理像素） */
private fun primaryScreenBounds(): Rectangle =
    GraphicsEnvironment.getLocalGraphicsEnvironment()
        .defaultScreenDevice
        .defaultConfiguration
        .bounds

/** 判断应用窗口（主窗口或应用内的弹窗）当前是否处于激活状态 */
@Composable
fun rememberAppInForeground(): Boolean {
    var foreground by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            foreground = AwtWindow.getWindows().any { window ->
                window.isVisible && window.isActive && window !in overlayWindows
            }
            delay(250)
        }
    }
    return foreground
}

/** 当前主题高亮色（强调色有自定义时用强调色） */
@Composable
private fun rememberThemeHighlight(settings: SettingsStore): Color {
    val systemDark = rememberSystemDarkTheme()
    val isDark = when (settings.themeMode) {
        ThemeMode.System -> systemDark
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val base = if (isDark) darkSaltColors().highlight else lightSaltColors().highlight
    val accent = settings.accentColor
    return if (accent != 0) Color(accent) else base
}

/**
 * 桌面端系统悬浮层：顶部进度条与悬浮窗歌词。
 * 仅在开启对应开关时创建无边框、透明、置顶且鼠标穿透的独立窗口。
 */
@Composable
fun OverlayWindows(state: DesktopState, hidden: Boolean) {
    val highlight = rememberThemeHighlight(state.settings)
    TopProgressBarWindow(
        controller = state.controller,
        settings = state.progressBar,
        hidden = hidden,
        highlightColor = highlight
    )
    LyricOverlayWindow(
        controller = state.controller,
        settings = state.lyricOverlay,
        hidden = hidden,
        highlightColor = highlight
    )
}

/** 通用透明置顶悬浮窗：按像素范围定位，鼠标点击会穿透到下方窗口 */
@Composable
private fun OverlayWindow(
    title: String,
    bounds: @Composable () -> OverlayBounds,
    content: @Composable () -> Unit
) {
    var shown by remember { mutableStateOf(false) }
    val windowState = rememberWindowState()
    Window(
        onCloseRequest = {},
        state = windowState,
        visible = shown,
        title = title,
        undecorated = true,
        transparent = true,
        resizable = false,
        focusable = false,
        alwaysOnTop = true
    ) {
        val currentBounds = bounds()
        LaunchedEffect(window) {
            var attempts = 0
            while (window.windowHandle == 0L && attempts < 100) {
                delay(10)
                attempts++
            }
            configureOverlayWindow(window)
        }
        LaunchedEffect(window, currentBounds) {
            window.setBounds(
                currentBounds.x,
                currentBounds.y,
                currentBounds.width,
                currentBounds.height
            )
            if (!shown) shown = true
        }
        content()
    }
}

/** 设置悬浮窗的透明背景、不抢焦点与 Win32 鼠标穿透样式 */
private fun configureOverlayWindow(window: androidx.compose.ui.awt.ComposeWindow) {
    overlayWindows += window
    runCatching {
        window.background = java.awt.Color(0, 0, 0, 0)
        window.isAutoRequestFocus = false
    }
    val handle = window.windowHandle
    if (handle == 0L) return
    val api = overlayUser32 ?: return
    runCatching {
        // GWL_EXSTYLE = -20；LAYERED | TRANSPARENT | NOACTIVATE | TOOLWINDOW
        val exStyle = api.GetWindowLong(handle, -20)
        val next = exStyle or 0x00080000 or 0x00000020 or 0x08000000 or 0x00000080
        api.SetWindowLong(handle, -20, next)
    }
}

/** 顶部进度条悬浮窗 */
@Composable
private fun TopProgressBarWindow(
    controller: PlayerController,
    settings: ProgressBarSettings,
    hidden: Boolean,
    highlightColor: Color
) {
    val style = settings.style
    if (!style.enabled) return
    OverlayWindow(
        title = "Mizu 顶部进度条",
        bounds = {
            val density = LocalDensity.current
            val screen = remember { primaryScreenBounds() }
            val bandHeightPx = with(density) {
                (if (style.barHeightDp > 0f) style.barHeightDp.dp else style.lineHeightDp.dp)
                    .roundToPx()
            }.coerceAtLeast(1)
            // 高度取负值时整条向上移动
            val offsetYPx = with(density) {
                (if (style.barHeightDp < 0f) style.barHeightDp.dp else 0.dp).roundToPx()
            }
            OverlayBounds(
                x = screen.x,
                y = screen.y + offsetYPx,
                width = screen.width,
                height = bandHeightPx
            )
        }
    ) {
        ProgressBarContent(
            controller = controller,
            settings = settings,
            hidden = hidden,
            highlightColor = highlightColor
        )
    }
}

/** 顶部进度条内容：每秒取一次播放进度，中间用缓动补间 */
@Composable
private fun ProgressBarContent(
    controller: PlayerController,
    settings: ProgressBarSettings,
    hidden: Boolean,
    highlightColor: Color
) {
    val style = settings.style
    val color = (if (style.colorArgb == 0) highlightColor else Color(style.colorArgb))
        .copy(alpha = style.alpha.coerceIn(0f, 1f))
    val visible = !hidden && controller.current != null
    val songKey = controller.current?.key ?: ""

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

    val bandHeight = if (style.barHeightDp > 0f) style.barHeightDp.dp else style.lineHeightDp.dp
    val fade by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 280),
        label = "progressBarFade"
    )

    Box(modifier = Modifier.fillMaxSize()) {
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
                val thickness = style.lineHeightDp.dp.toPx().coerceIn(1f, barHeight)
                val centerY = barHeight / 2f
                val width = size.width * shown
                if (width <= 0f) return@Canvas
                val top = centerY - thickness / 2f
                if (style.roundedEnd) {
                    // 只在生长的一端做圆角：左端贴屏幕边缘保持直角
                    val radius = min(thickness / 2f, width)
                    if (width > radius) {
                        drawRect(
                            color,
                            topLeft = Offset(0f, top),
                            size = Size(width - radius, thickness)
                        )
                    }
                    drawCircle(color, radius = radius, center = Offset(width - radius, centerY))
                } else {
                    drawRect(color, topLeft = Offset(0f, top), size = Size(width, thickness))
                }
            }
        }
    }
}

/** 悬浮窗歌词窗口 */
@Composable
private fun LyricOverlayWindow(
    controller: PlayerController,
    settings: LyricOverlaySettings,
    hidden: Boolean,
    highlightColor: Color
) {
    val style = settings.style
    if (!style.enabled) return
    val lyrics = controller.lyrics
    val index by remember(lyrics, style.hardCut) {
        derivedStateOf {
            // 关闭动画时忽略提前过渡，直接按当前播放位置取行
            val lead = if (style.hardCut) 0L else LyricStyleHolder.style.leadMs
            lyrics?.indexAt(controller.lyricPositionMs + lead) ?: -1
        }
    }
    OverlayWindow(
        title = "Mizu 悬浮窗歌词",
        bounds = {
            val density = LocalDensity.current
            val screen = remember { primaryScreenBounds() }
            val originalHpx = with(density) { (style.originalSizeSp * 1.45f).sp.toPx() }
            val translationHpx = with(density) { (style.translationSizeSp * 1.45f).sp.toPx() }
            val gapPx = with(density) { style.lineGapDp.dp.toPx() }
            val gapEnPx = with(density) { style.lineGapEnDp.dp.toPx() }
            val fadePx = if (style.hardCut) {
                0f
            } else {
                (originalHpx * 0.5f + with(density) { style.fadeOffsetDp.dp.toPx() })
                    .coerceAtLeast(0f)
            }
            val line = lyrics?.lines?.getOrNull(index)
            val gap = when {
                line == null -> gapPx
                isLatinText(line.text) -> gapEnPx
                else -> gapPx
            }
            val lineHeight = (if (line?.translation.isNullOrBlank()) {
                originalHpx
            } else {
                originalHpx + gap + translationHpx
            }).coerceAtLeast(1f)
            // 视口贴合当前行实际高度（无译文时不留空行），上下各留一条淡出带
            val viewportPx = (lineHeight + fadePx * 2f).roundToInt().coerceAtLeast(1)
            // 顶部有一个淡出带，减掉它让歌词正文落在设定的纵向位置
            val yPx = (screen.y + screen.height * style.yFraction - fadePx).roundToInt()
            OverlayBounds(
                x = screen.x,
                y = yPx,
                width = screen.width,
                height = viewportPx
            )
        }
    ) {
        OverlayLyricContent(
            controller = controller,
            settings = settings,
            hidden = hidden,
            highlightColor = highlightColor,
            index = index
        )
    }
}

/** 悬浮窗歌词内容：切行动画与底栏歌词保持一致 */
@Composable
private fun OverlayLyricContent(
    controller: PlayerController,
    settings: LyricOverlaySettings,
    hidden: Boolean,
    highlightColor: Color,
    index: Int
) {
    val style: LyricOverlayStyle = settings.style
    val lyrics = controller.lyrics
    val line = if (index >= 0) lyrics?.lines?.getOrNull(index) else null
    val visible = line != null && !hidden
    val dim by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(320),
        label = "overlayDim"
    )
    // 原文与译文共用同一个色号和透明度
    val baseColor = if (style.colorArgb == 0) highlightColor else Color(style.colorArgb)
    val color = baseColor.copy(alpha = style.alpha.coerceIn(0f, 1f))

    val density = LocalDensity.current
    val screen = remember { primaryScreenBounds() }
    val originalLineHeight = with(density) { (style.originalSizeSp * 1.45f).sp.toDp() }
    val translationLineHeight = with(density) { (style.translationSizeSp * 1.45f).sp.toDp() }
    val gapHeight = style.lineGapDp.dp
    val gapEnPx = with(density) { style.lineGapEnDp.dp.toPx() }
    val textAlign = if (style.alignLeft) TextAlign.Start else TextAlign.Center
    // 水平位移只由相对偏移决定，0 时保持居中（或靠左）不动
    val shift = (screen.width * style.xOffset * 0.5f).roundToInt()

    val originalHpx = with(density) { originalLineHeight.toPx() }
    val translationHpx = with(density) { translationLineHeight.toPx() }
    val gapPx = with(density) { gapHeight.toPx() }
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

    val currentLineHeightPx = if (index >= 0) lineHeightPx(index) else originalHpx
    val viewportHeight = with(density) { (currentLineHeightPx + fadePx * 2).toDp() }

    // 旧行与新行同速滚动：整体向上平移一行，边界处靠遮罩淡出
    val scroll = remember { Animatable(0f) }
    var lastIndex by remember { mutableStateOf(-1) }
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
                        fontFamily = AppFontFamily,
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
                            fontFamily = AppFontFamily,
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

/** 原文是否以拉丁字母为主（英文原文），用来决定用哪一套译文间距 */
private fun isLatinText(text: String): Boolean {
    val letters = text.count { it in 'a'..'z' || it in 'A'..'Z' }
    val visible = text.count { !it.isWhitespace() }
    return visible > 0 && letters >= visible * 0.6f
}
