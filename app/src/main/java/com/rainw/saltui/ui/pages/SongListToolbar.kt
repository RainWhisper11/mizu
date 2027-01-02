package com.rainw.saltui.ui.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.SortMode
import com.rainw.saltui.ui.AppBottomSheetItem
import com.rainw.saltui.ui.AppBottomSheetList
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon

/** 歌曲列表顶部操作栏高度，列表用它预留顶部内边距，收起时内容可直接滑到顶栏区域下方 */
internal val SongListToolbarHeight = 46.dp

/** 顶栏展开 / 收起的动画时长 */
private const val ToolbarSlideMs = 180

/**
 * 随列表滚动自动收起 / 展开的顶栏容器：
 * 顶栏浮在列表上方，只做平移不改变列表高度，所以收起 / 展开与列表滚动同时进行、互不阻塞。
 * 向下滚动（列表内容上移）时收起，向上滚动时展开，回到列表顶部时始终展开。
 */
@Composable
internal fun AutoHideToolbar(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    toolbar: @Composable () -> Unit,
    content: @Composable () -> Unit
) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        var lastIndex = listState.firstVisibleItemIndex
        var lastOffset = listState.firstVisibleItemScrollOffset
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (index, offset) ->
            val atTop = index == 0 && offset == 0
            val movedDown = index > lastIndex || (index == lastIndex && offset > lastOffset)
            val movedUp = index < lastIndex || (index == lastIndex && offset < lastOffset)
            when {
                atTop -> visible = true
                movedDown -> visible = false
                movedUp -> visible = true
            }
            lastIndex = index
            lastOffset = offset
        }
    }
    // 裁剪到自身范围：顶栏收起向上滑出时不会画到上方选项卡栏上面
    Box(modifier = modifier.clipToBounds()) {
        content()
        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(Alignment.TopStart),
            enter = slideInVertically(tween(ToolbarSlideMs)) { -it } + fadeIn(tween(ToolbarSlideMs)),
            exit = slideOutVertically(tween(ToolbarSlideMs)) { -it } + fadeOut(tween(ToolbarSlideMs))
        ) {
            // 不透明底色：顶栏展开时盖住滚到下方的列表内容
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SaltTheme.colors.background)
            ) {
                toolbar()
            }
        }
    }
}

/**
 * 歌曲列表顶部操作栏：随机播放 + 总数、排序、可选的多选键。
 * 媒体库与歌单详情共用，保证两处样式一致。
 */
@Composable
internal fun SongListToolbar(
    count: Int,
    onShufflePlay: () -> Unit,
    // 传入 null 时不显示排序键（播放记录这类顺序固定的列表）
    onSort: (() -> Unit)?,
    // 传入 null 时不显示多选键；媒体库与歌单详情都传当前多选状态
    selectionMode: Boolean? = null,
    onToggleSelection: () -> Unit = {},
    // 连续添加模式：开启后点加号按点击顺序依次插到队列，点歌曲整行改为加入队列
    continuousAdd: Boolean = false,
    onToggleContinuousAdd: (() -> Unit)? = null,
    // 多选时排序键的位置变成全选键（没有排序键的历史记录页同样出现在这个位置）
    allSelected: Boolean = false,
    onToggleSelectAll: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(SongListToolbarHeight)
            .padding(start = 10.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 随机播放：图标和数字整块可点
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(18.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onShufflePlay
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlyphIcon(
                glyph = Glyph.Shuffle,
                color = SaltTheme.colors.text,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = count.toString(),
                fontSize = 14.sp,
                color = SaltTheme.colors.text
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (selectionMode == true && onToggleSelectAll != null) {
            Box40(onClick = onToggleSelectAll) {
                GlyphIcon(
                    glyph = if (allSelected) Glyph.Deselect else Glyph.SelectAll,
                    color = if (allSelected) {
                        SaltTheme.colors.highlight
                    } else {
                        SaltTheme.colors.text
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            onSort?.let { action ->
                Box40(
                    onClick = action
                ) {
                    GlyphIcon(
                        glyph = Glyph.Sort,
                        color = SaltTheme.colors.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        // 连续添加开关：放在多选键左侧，开启时高亮
        if (selectionMode != true) {
            onToggleContinuousAdd?.let { toggle ->
                Box40(onClick = toggle) {
                    GlyphIcon(
                        glyph = Glyph.PlaylistAdd,
                        color = if (continuousAdd) {
                            SaltTheme.colors.highlight
                        } else {
                            SaltTheme.colors.text
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        if (selectionMode != null) {
            Box40(onClick = onToggleSelection) {
                GlyphIcon(
                    glyph = Glyph.Checklist,
                    color = if (selectionMode) {
                        SaltTheme.colors.highlight
                    } else {
                        SaltTheme.colors.text
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun Box40(
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/** 底部弹出的排序方式菜单 */
@Composable
internal fun SortSheet(
    current: SortMode,
    onSelect: (SortMode) -> Unit,
    onDismiss: () -> Unit
) {
    AppBottomSheetList(title = "排序方式", onDismiss = onDismiss) {
        SortMode.entries.forEach { mode ->
            AppBottomSheetItem(onClick = { onSelect(mode) }) {
                Text(
                    text = mode.label,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    color = if (current == mode) {
                        SaltTheme.colors.highlight
                    } else {
                        SaltTheme.colors.text
                    }
                )
                if (current == mode) {
                    GlyphIcon(
                        glyph = Glyph.Check,
                        color = SaltTheme.colors.highlight,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
