
package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.withTimeoutOrNull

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
                    onDrag(change, amount)
                }
            }
        }
    }
}
