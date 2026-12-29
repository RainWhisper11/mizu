package com.rainw.mizu.desktop.ui

import androidx.compose.animation.animateColorAsState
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
import java.awt.Frame
import java.awt.MouseInfo
import java.awt.Toolkit
import java.awt.event.WindowStateListener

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

/** 让 Windows 11 为无边框窗口绘制系统圆角与投影；旧系统不支持时静默忽略 */
fun applyRoundedWindowCorners(window: ComposeWindow) {
    val handle = window.windowHandle
    if (handle == 0L) return
    val api = dwmApi ?: return
    runCatching {
        val value = Memory(4).apply { setInt(0, 2) } // 2 = DWMWCP_ROUND
        try {
            // 33 = DWMWA_WINDOW_CORNER_PREFERENCE
            api.DwmSetWindowAttribute(handle, 33, value, 4)
        } finally {
            value.close()
        }
    }
}

private fun isWindowMaximized(window: ComposeWindow): Boolean {
    if ((window.extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH) return true
    return false
}

@Composable
fun rememberWindowMaximized(window: ComposeWindow): Boolean {
    var maximized by remember(window) { mutableStateOf(isWindowMaximized(window)) }
    DisposableEffect(window) {
        val listener = WindowStateListener { maximized = isWindowMaximized(window) }
        window.addWindowStateListener(listener)
        onDispose { window.removeWindowStateListener(listener) }
    }
    return maximized
}

fun minimizeWindow(window: ComposeWindow) {
    window.extendedState = window.extendedState or Frame.ICONIFIED
}

fun toggleMaximizeWindow(window: ComposeWindow) {
    window.extendedState = if (isWindowMaximized(window)) {
        window.extendedState and Frame.MAXIMIZED_BOTH.inv()
    } else {
        window.extendedState or Frame.MAXIMIZED_BOTH
    }
}

/** 自绘标题栏：左侧留空作为拖动区域，右侧最小化 / 最大化 / 关闭，底部一条淡灰分割线 */
@Composable
fun DesktopTitleBar(
    window: ComposeWindow,
    maximized: Boolean,
    onMinimize: () -> Unit,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit
) {
    val currentToggleMaximize by rememberUpdatedState(onToggleMaximize)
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
                    .pointerInput(window) {
                        val doubleClickInterval = (
                            Toolkit.getDefaultToolkit().getDesktopProperty("awt.multiClickInterval") as? Int
                            )?.toLong() ?: 500L
                        var lastClickTime = 0L
                        var lastClickPosition = Offset.Unspecified
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                            down.consume()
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
                                    var restored = !isWindowMaximized(window)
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
                                                    // 最大化状态下拖动：先还原窗口，再以当前位置为基准移动
                                                    window.extendedState =
                                                        window.extendedState and Frame.MAXIMIZED_BOTH.inv()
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
            TitleBarButton(
                icon = TitleBarIcon.Minimize,
                onClick = onMinimize
            )
            TitleBarButton(
                icon = if (maximized) TitleBarIcon.Restore else TitleBarIcon.Maximize,
                onClick = onToggleMaximize
            )
            TitleBarButton(
                icon = TitleBarIcon.Close,
                isClose = true,
                onClick = onClose
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TitleBarDividerHeight)
                .background(SaltTheme.colors.stroke)
        )
    }
}

@Composable
private fun TitleBarButton(
    icon: TitleBarIcon,
    onClick: () -> Unit,
    isClose: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val light = isLightTheme()
    val targetBackground = when {
        !hovered -> Color.Transparent
        isClose -> Color(0xFFE5484D).copy(alpha = 0.55f)
        light -> Color(0x14000000)
        else -> Color(0x1FFFFFFF)
    }
    val targetTint = if (hovered && isClose) Color.White else SaltTheme.colors.text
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
    Box(
        modifier = Modifier
            .padding(horizontal = 2.dp)
            .size(width = 38.dp, height = 28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .hoverable(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        TitleBarIconView(icon = icon, color = tint)
    }
}

private enum class TitleBarIcon { Minimize, Maximize, Restore, Close }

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
