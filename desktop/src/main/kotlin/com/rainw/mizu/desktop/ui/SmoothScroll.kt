package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.event.MouseWheelEvent
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 滚轮 / 触控板平滑滚动参数（逻辑参考 flutter_web_scroll 的 Lenis 思路并重调）：
 * - 输入阶段用较小的时间常数快速跟随，保证跟手、不拖沓；
 * - 输入停止后改用较大的时间常数慢慢收尾，同时把剩余滑行距离限制在 MAX_COAST_PX 内，
 *   做到「缓缓停下但不滑太远」。
 */
private const val ACTIVE_TAU = 0.040f
// 触控板输入用更大的跟随时间常数，滚动更有阻尼感、不会轻轻一划就滑出去很远
private const val ACTIVE_TAU_PRECISE = 0.115f
// 输入停止后的收尾时间常数：越大尾巴越长；0.08 让触控板松手后柔和减速
private const val IDLE_TAU = 0.08f
private const val IDLE_THRESHOLD_NANOS = 70_000_000L
private const val MAX_COAST_PX = 80f
private const val STOP_EPSILON = 0.5f

/** 普通鼠标一格与高精度触控板（preciseWheelRotation 为小数）的灵敏度倍率 */
private const val MOUSE_SENSITIVITY = 1.35f
// 触控板灵敏度进一步调低，增加滑动阻力（原 1.0 仍偏滑）
private const val PRECISE_SENSITIVITY = 0.55f

/**
 * 滚轮平滑滚动控制器。
 *
 * Compose 桌面端默认对普通鼠标滚轮是「按格瞬移」，松手即停，手感很硬；
 * 这里把每次滚轮换算成像素目标偏移，再逐帧按指数阻尼追赶目标：
 * 连续滚动时目标累加，滚动平滑加速；松手后剩余位移在限定距离内柔和衰减到目标。
 */
private class SmoothWheelController(
    private val state: ScrollableState,
    private val scope: CoroutineScope
) {
    private var target = 0f
    private var current = 0f
    private var lastInputNanos = 0L
    private var coastClamped = false
    private var activeTau = ACTIVE_TAU
    private var job: Job? = null

    fun onWheel(deltaPx: Float, precise: Boolean) {
        if (deltaPx == 0f) return
        activeTau = if (precise) ACTIVE_TAU_PRECISE else ACTIVE_TAU
        if (job?.isActive != true) {
            current = 0f
            target = 0f
            job = scope.launch { run() }
        }
        target += deltaPx
        lastInputNanos = System.nanoTime()
        coastClamped = false
    }

    fun stop() {
        job?.cancel()
        job = null
        target = 0f
        current = 0f
        coastClamped = false
    }

    private suspend fun run() {
        var lastTime = withFrameNanos { it }
        while (true) {
            val time = withFrameNanos { it }
            val dt = ((time - lastTime) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastTime = time

            val idle = System.nanoTime() - lastInputNanos > IDLE_THRESHOLD_NANOS
            if (idle && !coastClamped) {
                // 输入停止后限制剩余滑行距离，避免快速一划就滑出去很远
                val diff = target - current
                if (abs(diff) > MAX_COAST_PX) {
                    target = current + if (diff > 0f) MAX_COAST_PX else -MAX_COAST_PX
                }
                coastClamped = true
            }

            val tau = if (idle) IDLE_TAU else activeTau
            // 以指数阻尼追赶目标，帧间隔变化时速度一致
            val k = 1f - exp(-dt / tau)
            val diff = target - current
            val next = current + diff * k
            val step = next - current

            if (abs(step) < 0.01f) {
                if (abs(diff) >= 0.01f) {
                    current += state.dispatchRawDelta(diff)
                }
                break
            }
            val consumed = state.dispatchRawDelta(step)
            current += consumed
            if (abs(consumed - step) > 0.01f) {
                // 已经滚到边界：丢弃剩余目标，避免继续顶着边界做动画
                break
            }
            if (idle && abs(target - current) < STOP_EPSILON) {
                val rest = target - current
                if (abs(rest) >= 0.01f) {
                    current += state.dispatchRawDelta(rest)
                }
                break
            }
        }
        target = 0f
        current = 0f
        coastClamped = false
        job = null
    }
}

/**
 * 给滚动容器加上滚轮平滑滚动。
 *
 * 用法：`LazyColumn(state = listState, modifier = Modifier.smoothScroll(listState))`，
 * 或 `Modifier.smoothScroll(scrollState).verticalScroll(scrollState)`（smoothScroll 必须写在前面）。
 * 在 Initial 阶段先吃掉滚轮事件，避免 Compose 自带的按格瞬移逻辑再处理一次。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun Modifier.smoothScroll(
    state: ScrollableState,
    onUserScroll: (() -> Unit)? = null
): Modifier {
    val scope = rememberCoroutineScope()
    val controller = remember(state, scope) { SmoothWheelController(state, scope) }
    return this.pointerInput(controller) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Scroll -> {
                        var scrollY = 0f
                        event.changes.forEach { scrollY += it.scrollDelta.y }
                        if (scrollY == 0f) continue
                        // 先通知调用方用户主动滚动（歌词页据此暂停自动跟随并在稍后平滑回归）
                        onUserScroll?.invoke()
                        val awt = event.awtEventOrNull as? MouseWheelEvent
                        // Compose 把 preciseWheelRotation（单位：格）直接作为 scrollDelta，
                        // 触控板每次只发很小的分数值，必须直接按格数换算，不能用滚轮步进再缩一遍。
                        val precise = awt?.preciseWheelRotation?.toFloat()
                        val notches = if (precise != null && precise != 0f) precise else scrollY
                        val isPrecise = abs(notches) < 0.999f ||
                            abs(notches - notches.roundToInt()) > 0.001f
                        // 触控板高精度滚动不拦截，直接交给 Compose 默认处理（按系统原始增量滚动）；
                        // 自定义平滑只用于普通鼠标滚轮
                        if (isPrecise) continue
                        event.changes.forEach { it.consume() }
                        val lines = awt?.scrollAmount?.toFloat()?.takeIf { it > 0f } ?: 3f
                        val step = size.height / 20f * lines
                        controller.onWheel(notches * step * MOUSE_SENSITIVITY, false)
                    }
                    PointerEventType.Press -> controller.stop()
                }
            }
        }
    }
}
