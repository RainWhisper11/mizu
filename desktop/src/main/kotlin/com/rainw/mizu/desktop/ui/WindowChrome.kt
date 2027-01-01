package com.rainw.mizu.desktop.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowStateListener
import kotlin.math.roundToInt

/** 自绘标题栏高度 */
val TitleBarHeight = 40.dp

/** 标题栏与页面之间的分割线高度 */
val TitleBarDividerHeight = 1.dp

/** 标题栏加上分割线的总高度：内容区坐标换算时需要扣除 */
val TitleBarTotalHeight = TitleBarHeight + TitleBarDividerHeight

private interface DwmApi : Library {
    fun DwmSetWindowAttribute(hWnd: Long, attribute: Int, value: Memory, size: Int): Int
}

private val dwmApi: DwmApi? by lazy {
    runCatching { Native.load("dwmapi", DwmApi::class.java) }.getOrNull()
}

/** 切换无边框窗口的 DWM 圆角偏好：2 = 圆角，1 = 直角（最大化时使用） */
private fun setWindowCornerPreference(window: ComposeWindow, preference: Int) {
    val handle = window.windowHandle
    if (handle == 0L) return
    val api = dwmApi ?: return
    runCatching {
        val value = Memory(4).apply { setInt(0, preference) }
        try {
            // 33 = DWMWA_WINDOW_CORNER_PREFERENCE
            api.DwmSetWindowAttribute(handle, 33, value, 4)
        } finally {
            value.close()
        }
    }
}

/** 让 Windows 11 为无边框窗口绘制系统圆角与投影；旧系统不支持时静默忽略 */
fun applyRoundedWindowCorners(window: ComposeWindow) {
    setWindowCornerPreference(window, 2) // 2 = DWMWCP_ROUND
}

/**
 * 全屏时关闭 DWM 圆角与窗口描边，退出全屏时恢复：
 * 否则无边框窗口贴满显示器时四角会被 DWM 裁成圆角、边缘还会保留一圈窗口描边/空隙。
 */
fun applyFullscreenWindowAppearance(window: ComposeWindow, fullscreen: Boolean) {
    setWindowCornerPreference(window, if (fullscreen) 1 else 2) // 1 = DWMWCP_DONOTROUND
    val handle = window.windowHandle
    if (handle == 0L) return
    val api = dwmApi ?: return
    runCatching {
        val value = Memory(4).apply {
            // DWMWA_BORDER_COLOR(34)：0xFFFFFFFE = 不绘制边框，0xFFFFFFFF = 恢复默认
            setInt(0, if (fullscreen) -2 else -1)
        }
        try {
            api.DwmSetWindowAttribute(handle, 34, value, 4)
        } finally {
            value.close()
        }
    }
}

private val WindowBoundsEasing = CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f)

/**
 * 全屏切换（Main.kt）与 WindowMaximizeController 之间的桥：
 * 全屏期间挂起普通窗口边界的记录，并向全屏逻辑暴露「最大化前的普通窗口大小」。
 */
object WindowStateBridge {
    /** 全屏期间为 true：挂起普通窗口边界的记录与清除，避免全屏尺寸被当成普通窗口大小 */
    @Volatile
    var boundsTrackingSuppressed: Boolean = false

    /** 全屏期间为 true：窗口处于自管全屏，最大化状态监听据此保持 resizable=false */
    @Volatile
    var fullscreenActive: Boolean = false

    /** 读取控制器当前记录的普通窗口边界（最大化前的窗口大小）；无记录时返回 null */
    @Volatile
    var peekNormalBounds: (() -> java.awt.Rectangle?)? = null
}

private fun isWindowMaximized(window: ComposeWindow): Boolean {
    return (window.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
}

/**
 * 自绘标题栏的最大化/还原控制。
 * Windows 上由 NativeWindowFrame 补齐标题栏样式位后，直接走系统原生最大化和还原动画，
 * 最大化的位置与大小由 WM_GETMINMAXINFO 限制在显示器工作区内；
 * 非 Windows 或原生安装失败时，回退到手动工作区边界动画。
 */
class WindowMaximizeController internal constructor(
    private val window: ComposeWindow,
    private val scope: CoroutineScope
) {
    var maximized by mutableStateOf(isWindowMaximized(window))
        private set
    private var normalBounds: Rectangle? = null
    private var animationJob: Job? = null
    private var transitionResetJob: Job? = null
    private var animating = false

    private val stateListener = WindowStateListener { event ->
        val nowMaximized = (event.newState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH
        maximized = nowMaximized
        setWindowCornerPreference(window, if (nowMaximized) 1 else 2)
        // 最大化时摘掉缩放边框样式位，屏蔽贴屏幕边缘的拖动改大小；还原时补回
        NativeWindowFrame.setMaximized(window.windowHandle, nowMaximized)
        // Compose 的 UndecoratedWindowResizer 在内容边缘放缩放热区、用 Java 层光标并直接改窗口
        // bounds，完全绕过原生 WndProc 拦截；最大化 / 全屏时关掉 resizable 停用整个 resizer
        val targetResizable = !nowMaximized && !WindowStateBridge.fullscreenActive
        if (window.isResizable != targetResizable) {
            window.isResizable = targetResizable
            NativeFrameLog.log("resizable -> $targetResizable (maximized=$nowMaximized fullscreen=${WindowStateBridge.fullscreenActive})")
        }
        if (!nowMaximized && !animating && !WindowStateBridge.boundsTrackingSuppressed) normalBounds = null
    }

    private val componentListener = object : ComponentAdapter() {
        override fun componentMoved(e: ComponentEvent) {
            updateNormalBounds()
        }

        override fun componentResized(e: ComponentEvent) {
            updateNormalBounds()
        }
    }

    private var normalBoundsLogCount = 0

    private fun updateNormalBounds() {
        if (!WindowStateBridge.boundsTrackingSuppressed &&
            !maximized && !animating && !isWindowMaximized(window) &&
            (window.extendedState and Frame.ICONIFIED) == 0 && window.isVisible
        ) {
            normalBounds = Rectangle(window.bounds)
            if (normalBoundsLogCount < 15) {
                normalBoundsLogCount++
                NativeFrameLog.log("记录普通边界 normalBounds=$normalBounds")
            }
        }
    }

    init {
        window.addWindowStateListener(stateListener)
        window.addComponentListener(componentListener)
        WindowStateBridge.peekNormalBounds = { normalBounds }
    }

    private fun workArea(): Rectangle {
        val gc = window.graphicsConfiguration
            ?: return GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val screen = gc.bounds
        val insets = Toolkit.getDefaultToolkit().getScreenInsets(gc)
        return Rectangle(
            screen.x + insets.left,
            screen.y + insets.top,
            (screen.width - insets.left - insets.right).coerceAtLeast(1),
            (screen.height - insets.top - insets.bottom).coerceAtLeast(1)
        )
    }

    fun toggle() {
        NativeFrameLog.log("toggle maximized=$maximized zoomed=${isWindowMaximized(window)} installed=${NativeWindowFrame.isInstalled(window.windowHandle)} normalBounds=$normalBounds")
        if (NativeWindowFrame.isInstalled(window.windowHandle)) {
            animationJob?.cancel()
            animationJob = null
            animating = false
            val maximizing = !isWindowMaximized(window)
            if (maximizing) normalBounds = Rectangle(window.bounds)
            maximized = maximizing
            window.extendedState = if (maximizing) {
                window.extendedState or Frame.MAXIMIZED_BOTH
            } else {
                window.extendedState and Frame.MAXIMIZED_BOTH.inv()
            }
            return
        }
        if (maximized) restoreAnimated() else maximizeAnimated()
    }

    private fun maximizeAnimated() {
        animationJob?.cancel()
        val from = Rectangle(window.bounds)
        // 还原动画中途再次最大化时沿用原来的普通窗口边界
        val targetNormal = normalBounds ?: from
        normalBounds = targetNormal
        maximized = true
        animateBounds(from, workArea()) {
            // 最大化后去掉圆角，避免四角露出桌面
            setWindowCornerPreference(window, 1)
        }
    }

    private fun restoreAnimated() {
        animationJob?.cancel()
        val target = normalBounds
        if (target == null) {
            maximized = false
            return
        }
        val from = Rectangle(window.bounds)
        maximized = false
        animateBounds(from, target) {
            normalBounds = null
            setWindowCornerPreference(window, 2)
        }
    }

    /**
     * 最大化状态下拖动标题栏：取消动画并立刻回到普通窗口尺寸，由标题栏继续拖动。
     * 传入当前鼠标坐标时，会把还原后的窗口摆到鼠标下方（保持光标在标题栏上的相对位置），
     * 否则窗口会跳回最大化前的位置，出现鼠标按着标题栏却像在拖空气的错位。
     */
    fun restoreForDrag(cursorX: Int = -1, cursorY: Int = -1): Boolean {
        if (!isWindowMaximized(window) && !maximized) return false
        animationJob?.cancel()
        animationJob = null
        animating = false
        val target = normalBounds
        maximized = false
        val hwnd = window.windowHandle
        val native = NativeWindowFrame.isInstalled(hwnd)
        val maximizedBounds = Rectangle(window.bounds)
        if (native) {
            // 直接切换为普通窗口，不播放系统还原动画，随后由拖动逻辑接管窗口位置
            transitionResetJob?.cancel()
            NativeWindowFrame.setTransitionsDisabled(hwnd, true)
            window.extendedState = window.extendedState and Frame.MAXIMIZED_BOTH.inv()
        }
        var restored: Rectangle? = null
        if (target != null) {
            restored = if (cursorX >= 0 && cursorY >= 0 &&
                maximizedBounds.width > 0 && maximizedBounds.height > 0
            ) {
                val ratioX = ((cursorX - maximizedBounds.x).toFloat() / maximizedBounds.width)
                    .coerceIn(0f, 1f)
                // 保持光标在标题栏内的高度偏移（不超过标题栏高度）
                val offsetY = (cursorY - maximizedBounds.y).coerceIn(0, 40)
                val work = workArea()
                var nx = (cursorX - ratioX * target.width).roundToInt()
                var ny = cursorY - offsetY
                if (target.width <= work.width) {
                    nx = nx.coerceIn(work.x, work.x + work.width - target.width)
                }
                if (target.height <= work.height) {
                    ny = ny.coerceIn(work.y, work.y + work.height - target.height)
                }
                Rectangle(nx, ny, target.width, target.height)
            } else {
                target
            }
        }
        if (restored != null) window.bounds = restored
        normalBounds = restored
        setWindowCornerPreference(window, 2)
        if (native) {
            transitionResetJob = scope.launch {
                delay(250)
                NativeWindowFrame.setTransitionsDisabled(hwnd, false)
            }
        }
        return true
    }

    private fun animateBounds(from: Rectangle, to: Rectangle, onEnd: (() -> Unit)? = null) {
        if (from == to) {
            onEnd?.invoke()
            return
        }
        animating = true
        animationJob = scope.launch(Dispatchers.Swing) {
            val durationMs = 220L
            val start = System.nanoTime()
            while (true) {
                val elapsed = (System.nanoTime() - start) / 1_000_000.0
                val fraction = (elapsed / durationMs).coerceIn(0.0, 1.0)
                val t = WindowBoundsEasing.transform(fraction.toFloat())
                if (fraction >= 1.0) {
                    window.bounds = to
                    break
                }
                window.bounds = Rectangle(
                    (from.x + (to.x - from.x) * t).roundToInt(),
                    (from.y + (to.y - from.y) * t).roundToInt(),
                    (from.width + (to.width - from.width) * t).roundToInt(),
                    (from.height + (to.height - from.height) * t).roundToInt()
                )
                delay(15)
            }
            animating = false
            onEnd?.invoke()
        }
    }

    fun dispose() {
        animationJob?.cancel()
        transitionResetJob?.cancel()
        window.removeWindowStateListener(stateListener)
        window.removeComponentListener(componentListener)
        if (WindowStateBridge.peekNormalBounds != null) {
            WindowStateBridge.peekNormalBounds = null
        }
    }
}

@Composable
fun rememberWindowMaximizeController(
    window: ComposeWindow,
    scope: CoroutineScope
): WindowMaximizeController {
    val controller = remember(window, scope) { WindowMaximizeController(window, scope) }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    return controller
}

fun minimizeWindow(window: ComposeWindow) {
    window.extendedState = window.extendedState or Frame.ICONIFIED
}

/** 自绘标题栏：左侧留空作为拖动区域，右侧最小化 / 最大化 / 关闭，底部一条淡灰分割线 */
@Composable
fun DesktopTitleBar(
    window: ComposeWindow,
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null,
    onRestoreForDrag: (Int, Int) -> Boolean = { _, _ -> false }
) {
    val currentToggleMaximize by rememberUpdatedState(onToggleMaximize)
    val currentMaximized by rememberUpdatedState(maximized)
    val currentFullscreen by rememberUpdatedState(fullscreen)
    val currentRestoreForDrag by rememberUpdatedState(onRestoreForDrag)
    val captionDragModifier = Modifier.pointerInput(window) {
            val doubleClickInterval = (
                Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Int
                )?.toLong() ?: 500L
            var lastClickTime = 0L
            var lastClickPosition = Offset.Unspecified
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                down.consume()
                if (currentFullscreen) {
                    // 全屏时标题栏不能拖动窗口，也不响应双击最大化
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                    }
                    return@awaitEachGesture
                }
                val now = System.currentTimeMillis()
                val isDoubleClick = now - lastClickTime <= doubleClickInterval &&
                    lastClickPosition != Offset.Unspecified &&
                    (down.position - lastClickPosition).getDistance() <= 8.dp.toPx()
                if (isDoubleClick) {
                    lastClickTime = 0L
                    lastClickPosition = Offset.Unspecified
                    // 等松开再切换，避免切换瞬间丢失抬起事件
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        change.consume()
                        if (!change.pressed) break
                    }
                    currentToggleMaximize()
                } else {
                    val startMouse = MouseInfo.getPointerInfo()?.location
                    if (startMouse != null) {
                        var restored = !currentMaximized
                        var originMouseX = startMouse.x
                        var originMouseY = startMouse.y
                        var originWindowX = window.x
                        var originWindowY = window.y
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                break
                            }
                            val mouse = MouseInfo.getPointerInfo()?.location
                            if (mouse != null) {
                                val dx = mouse.x - originMouseX
                                val dy = mouse.y - originMouseY
                                if (!moved && (dx != 0 || dy != 0)) moved = true
                                if (moved) {
                                    if (!restored) {
                                        // 最大化状态下拖动：先还原窗口并让标题栏留在鼠标下方，再以当前位置为基准移动
                                        currentRestoreForDrag(mouse.x, mouse.y)
                                        restored = true
                                        originMouseX = mouse.x
                                        originMouseY = mouse.y
                                        originWindowX = window.x
                                        originWindowY = window.y
                                    } else {
                                        window.setLocation(
                                            originWindowX + dx,
                                            originWindowY + dy
                                        )
                                    }
                                }
                            }
                            change.consume()
                        }
                        if (moved) {
                            lastClickTime = 0L
                            lastClickPosition = Offset.Unspecified
                        } else {
                            lastClickTime = System.currentTimeMillis()
                            lastClickPosition = down.position
                        }
                    }
                }
            }
        }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SaltTheme.colors.subBackground)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(TitleBarHeight),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(captionDragModifier)
                    .padding(start = 22.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "Mizu",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = SaltTheme.colors.text,
                    maxLines = 1
                )
            }
            DesktopWindowControls(
                maximized = maximized,
                onMinimize = onMinimize,
                onToggleMaximize = onToggleMaximize,
                onClose = onClose,
                fullscreen = fullscreen,
                onToggleFullscreen = onToggleFullscreen
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TitleBarDividerHeight)
                .background(SaltTheme.colors.stroke)
        )
    }
}

/** 最小化 / 最大化 / 关闭三个窗口控制键；播放页展开时也复用这套布局浮在右上角 */
@Composable
fun DesktopWindowControls(
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onDarkBackground: Boolean = false,
    alpha: Float = 1f,
    interactive: Boolean = true,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .height(TitleBarHeight)
            .graphicsLayer { this.alpha = alpha },
        verticalAlignment = Alignment.CenterVertically
    ) {
        TitleBarButton(
            icon = TitleBarIcon.Minimize,
            onClick = onMinimize,
            onDarkBackground = onDarkBackground,
            enabled = interactive
        )
        // 全屏时中间键固定显示为退出全屏，不做最大化/还原切换
        if (fullscreen && onToggleFullscreen != null) {
            TitleBarButton(
                icon = TitleBarIcon.ExitFullscreen,
                onClick = onToggleFullscreen,
                onDarkBackground = onDarkBackground,
                enabled = interactive
            )
        } else {
            TitleBarButton(
                icon = if (maximized) TitleBarIcon.Restore else TitleBarIcon.Maximize,
                onClick = onToggleMaximize,
                onDarkBackground = onDarkBackground,
                enabled = interactive
            )
        }
        TitleBarButton(
            icon = TitleBarIcon.Close,
            onClick = onClose,
            onDarkBackground = onDarkBackground,
            enabled = interactive
        )
        Spacer(modifier = Modifier.width(6.dp))
    }
}

@Composable
private fun TitleBarButton(
    icon: TitleBarIcon,
    onClick: () -> Unit,
    onDarkBackground: Boolean = false,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val targetBackground = when {
        !hovered -> Color.Transparent
        onDarkBackground -> Color(0x1FFFFFFF)
        light -> Color(0x14000000)
        else -> Color(0x1FFFFFFF)
    }
    val targetTint = when {
        onDarkBackground -> Color.White.copy(alpha = 0.9f)
        else -> SaltTheme.colors.text
    }
    val background by animateColorAsState(
        targetValue = targetBackground,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "标题栏按钮背景"
    )
    val tint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
        label = "标题栏按钮图标"
    )
    val pointerModifier = if (enabled) {
        Modifier
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
    } else {
        Modifier
    }
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .size(width = 38.dp, height = 28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .then(pointerModifier),
        contentAlignment = Alignment.Center
    ) {
        TitleBarIconView(icon = icon, color = tint)
    }
}

private enum class TitleBarIcon { Minimize, Maximize, Restore, Close, ExitFullscreen }

@Composable
private fun TitleBarIconView(icon: TitleBarIcon, color: Color) {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.4.dp.toPx()
        when (icon) {
            TitleBarIcon.Minimize -> {
                drawLine(
                    color = color,
                    start = Offset(3.5.dp.toPx(), size.height / 2f),
                    end = Offset(size.width - 3.5.dp.toPx(), size.height / 2f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
            TitleBarIcon.Maximize -> {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.5.dp.toPx(), 3.5.dp.toPx()),
                    size = Size(size.width - 7.dp.toPx(), size.height - 7.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = Stroke(stroke)
                )
            }
            TitleBarIcon.Restore -> {
                val path = Path().apply {
                    moveTo(5.5.dp.toPx(), 5.5.dp.toPx())
                    lineTo(5.5.dp.toPx(), 3.5.dp.toPx())
                    lineTo(12.5.dp.toPx(), 3.5.dp.toPx())
                    lineTo(12.5.dp.toPx(), 10.5.dp.toPx())
                    lineTo(10.5.dp.toPx(), 10.5.dp.toPx())
                }
                drawPath(
                    path = path,
                    color = color,
                    style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawRoundRect(
                    color = color,
                    topLeft = Offset(3.5.dp.toPx(), 5.5.dp.toPx()),
                    size = Size(7.dp.toPx(), 7.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx()),
                    style = Stroke(stroke)
                )
            }
            TitleBarIcon.ExitFullscreen -> {
                // 退出全屏：四边箭头指向中心（Material fullscreen_exit 同款语义）
                val c = size.width / 2f
                val inset = 2.5.dp.toPx()
                val len = 3.5.dp.toPx()
                val cap = StrokeCap.Round
                // 上、下、左、右各一条指向中心的短线
                drawLine(color, Offset(c, inset), Offset(c, inset + len), stroke, cap = cap)
                drawLine(color, Offset(c, size.height - inset), Offset(c, size.height - inset - len), stroke, cap = cap)
                drawLine(color, Offset(inset, c), Offset(inset + len, c), stroke, cap = cap)
                drawLine(color, Offset(size.width - inset, c), Offset(size.width - inset - len, c), stroke, cap = cap)
            }
            TitleBarIcon.Close -> {
                drawLine(
                    color = color,
                    start = Offset(4.dp.toPx(), 4.dp.toPx()),
                    end = Offset(12.dp.toPx(), 12.dp.toPx()),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = color,
                    start = Offset(12.dp.toPx(), 4.dp.toPx()),
                    end = Offset(4.dp.toPx(), 12.dp.toPx()),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
