package com.rainw.saltui.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text

/** 删除 / 移除这类不可逆操作用的红色 */
internal val DestructiveColor = Color(0xFFE5484D)

/** 歌曲操作菜单里的一项：图标 + 文案 + 点击行为 */
data class SongAction(
    val glyph: Glyph,
    val label: String,
    val destructive: Boolean = false,
    val onClick: () -> Unit
)

/**
 * 歌曲的底部操作菜单：每个选项前带图标，高度随选项数量变化。
 * 样式、按压与淡出动画沿用 AppBottomSheetList / AppBottomSheetItem。
 */
@Composable
fun SongActionSheet(
    title: String,
    actions: List<SongAction>,
    onDismiss: () -> Unit
) {
    AppBottomSheetList(
        title = title,
        onDismiss = onDismiss,
        wrapContent = true
    ) {
        actions.forEach { action ->
            AppBottomSheetItem(onClick = action.onClick) {
                GlyphIcon(
                    glyph = action.glyph,
                    color = if (action.destructive) {
                        DestructiveColor
                    } else {
                        SaltTheme.colors.subText
                    },
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(14.dp))
                Text(
                    text = action.label,
                    color = if (action.destructive) {
                        DestructiveColor
                    } else {
                        SaltTheme.colors.text
                    },
                    fontSize = 15.sp
                )
            }
        }
    }
}
