package com.rainw.saltui.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * 拖动排序到列表上下边缘时的自动滚动（与桌面端 ShortLongPressDrag.kt 同款实现）。
 * 以手指（而不是被拖行的视觉偏移）相对列表视口的位置为准，上下完全对称；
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
        // 手指拖出列表（拖到列表外/顶栏/底栏上）时钳回边缘继续向该方向滚动，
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
 * 只应作用于被拖的行；手指在视口内时是恒等变换，不影响正常拖动与长距离自动排序。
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
