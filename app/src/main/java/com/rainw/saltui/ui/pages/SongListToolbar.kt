package com.rainw.saltui.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.SortMode
import com.rainw.saltui.ui.AppBottomSheet
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon

/**
 * 歌曲列表顶部操作栏：随机播放 + 总数、排序、可选的多选键。
 * 媒体库与歌单详情共用，保证两处样式一致。
 */
@Composable
internal fun SongListToolbar(
    count: Int,
    onShufflePlay: () -> Unit,
    onSort: () -> Unit,
    // 传入 null 时不显示多选键（歌单详情页）
    selectionMode: Boolean? = null,
    onToggleSelection: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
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
        Box40(
            onClick = onSort
        ) {
            GlyphIcon(
                glyph = Glyph.Sort,
                color = SaltTheme.colors.text,
                modifier = Modifier.size(20.dp)
            )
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
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(SaltTheme.colors.popup)
                .navigationBarsPadding()
                .padding(vertical = 10.dp)
        ) {
            Text(
                text = "排序方式",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 10.dp),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            SortMode.entries.forEach { mode ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(mode) }
                        .padding(horizontal = 20.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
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
}
