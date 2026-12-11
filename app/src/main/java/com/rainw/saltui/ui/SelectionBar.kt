package com.rainw.saltui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text

/**
 * 多选模式的操作栏，固定在底栏上方。
 * 未选中任何歌曲时三个操作均为灰色且不可点。
 */
@Composable
fun SelectionBar(
    count: Int,
    onDelete: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onPlaySelected: () -> Unit
) {
    val enabled = count > 0
    val activeColor = SaltTheme.colors.text
    val inactiveColor = SaltTheme.colors.subText.copy(alpha = 0.4f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(SaltTheme.colors.stroke)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(SaltTheme.colors.subBackground)
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SelectionAction(
                glyph = Glyph.Delete,
                label = "永久删除",
                color = if (enabled) activeColor else inactiveColor,
                enabled = enabled,
                onClick = onDelete
            )
            SelectionAction(
                glyph = Glyph.PlaylistAdd,
                label = "添加到歌单",
                color = if (enabled) activeColor else inactiveColor,
                enabled = enabled,
                onClick = onAddToPlaylist
            )
            SelectionAction(
                glyph = Glyph.Play,
                label = "播放选中",
                color = if (enabled) activeColor else inactiveColor,
                enabled = enabled,
                onClick = onPlaySelected
            )
        }
    }
}

@Composable
private fun SelectionAction(
    glyph: Glyph,
    label: String,
    color: androidx.compose.ui.graphics.Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        GlyphIcon(
            glyph = glyph,
            color = color,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            color = color,
            fontSize = 10.sp
        )
    }
}
