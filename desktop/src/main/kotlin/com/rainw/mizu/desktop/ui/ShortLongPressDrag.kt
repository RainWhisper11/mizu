
package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** 单个指针事件里位移超过该阈值视为「指针离开窗口后重新进入」的跳变，不参与拖动 */
private const val PointerJumpThresholdPx = 300f

/**
 * 桌面端长按拖动：按下后很短时间（默认 140ms）仍保持不动就视为长按并开始拖动。
 * 系统默认的 500ms 长按等待在鼠标上太慢，这里用更短的等待时间复刻长按拖动手感。
 */
suspend fun PointerInputScope.detectShortLongPressDrag(
    delayMs: Long = 140L,
    onDragStart: (Offset) -> Unit,
    onDrag: (change: PointerInputChange, dragAmount: Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        var aborted = false
        val waitResult = withTimeoutOrNull(delayMs) {
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed) {
                    aborted = true
                    break
                }
                if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                    aborted = true
                    break
                }
            }
            false
        }
        if (waitResult == null && !aborted) {
            onDragStart(down.position)
            down.consume()
            var finished = false
            while (!finished) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null) {
                    onDragCancel()
                    finished = true
                    break
                }
                if (!change.pressed) {
                    onDragEnd()
                    finished = true
                    break
                }
                val amount = change.positionChange()
                if (amount != Offset.Zero) {
                    change.consume()
                    // 指针离开窗口再回来时，两次事件间的位置差会是几百像素的跳变，
                    // 直接累加会让被拖的行瞬间飞出屏幕；这种事件只消费不参与拖动
                    if (amount.getDistance() < PointerJumpThresholdPx) {
                        onDrag(change, amount)
                    }
                }
            }
        }
    }
}

/**
 * 拖动排序到列表上下边缘时的自动滚动。
 * 以指针（而不是被拖行的视觉偏移）相对列表视口的位置为准，上下完全对称；
 * 越贴近边缘越快，但速度有上限，且只按列表实际滚动量补偿 dragging 行，
 * 避免到顶/到底后补偿失控或速度过快。
 */
internal suspend fun autoScrollForDrag(
    listState: LazyListState,
    pointerYProvider: () -> Float,
    hotZonePx: Float,
    maxSpeedPxPerSec: Float,
    onScrolled: (Float) -> Unit
) {
    var lastTimeNs = System.nanoTime()
    while (true) {
        val now = System.nanoTime()
        val dtMs = ((now - lastTimeNs) / 1_000_000f).coerceIn(0f, 48f)
        lastTimeNs = now
        val info = listState.layoutInfo
        val start = info.viewportStartOffset.toFloat()
        val end = info.viewportEndOffset.toFloat()
        // 指针超出列表视口（拖到列表外/窗口外）时钳回边缘继续向该方向滚动，
        // 显示与排序目标由浮动行和 clampDragTranslation 兜底，不会失控
        val y = pointerYProvider().coerceIn(start, end)
        val ratio = when {
            y < start + hotZonePx -> -((start + hotZonePx - y) / hotZonePx).coerceIn(0f, 1f)
            y > end - hotZonePx -> ((y - (end - hotZonePx)) / hotZonePx).coerceIn(0f, 1f)
            else -> 0f
        }
        if (ratio != 0f) {
            // 保号平方缓动：ratio 为负（上边界）时 delta 必须保持负数，
            // 直接 ratio*ratio 会丢掉符号导致上边界反向滚动
            val delta = ratio * abs(ratio) * maxSpeedPxPerSec * (dtMs / 1000f)
            val actual = listState.scrollBy(delta)
            if (actual != 0f) onScrolled(actual)
        }
        delay(16)
    }
}

/**
 * 列表项的布局位置（视口坐标）。行还在可见范围内时直接读布局信息；
 * 被拖行随自动滚动移出可见范围被 LazyColumn 回收时，同高行的列表仍可按行高推算，
 * 浮动拖动行因此能一直显示。
 */
internal fun lazyItemViewportOffset(
    listState: LazyListState,
    itemIndex: Int,
    rowHeightPx: Float
): Float? {
    val info = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == itemIndex }
    if (info != null) return info.offset.toFloat()
    val first = listState.layoutInfo.visibleItemsInfo.firstOrNull() ?: return null
    return first.offset + (itemIndex - first.index) * rowHeightPx
}

/**
 * 把拖动位移钳在列表视口内：显示位置（布局位置 + 位移）不越过视口上下边界。
 * 只应作用于被拖的行；指针在视口内时是恒等变换，不影响正常拖动与长距离自动排序。
 */
internal fun clampDragTranslation(
    listState: LazyListState,
    itemIndex: Int,
    rowHeightPx: Float,
    raw: Float
): Float {
    val offset = lazyItemViewportOffset(listState, itemIndex, rowHeightPx) ?: return raw
    val start = listState.layoutInfo.viewportStartOffset.toFloat()
    val end = listState.layoutInfo.viewportEndOffset.toFloat()
    val min = start - offset
    val max = end - rowHeightPx - offset
    return if (max < min) raw else raw.coerceIn(min, max)
}
