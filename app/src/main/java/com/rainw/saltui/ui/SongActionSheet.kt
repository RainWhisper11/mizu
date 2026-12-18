package com.rainw.saltui.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.SongShare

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

/** 分享弹窗：分享媒体文件，或复制网络歌曲的分享链接（本地歌曲绑定网易云后也可复制网易云链接） */
@Composable
fun ShareSongDialog(
    song: Song,
    onDismiss: () -> Unit,
    onShareFile: () -> Unit,
    onCopyLink: () -> Unit,
    // 复制链接这一项的文案：联网歌曲默认「分享链接」，本地歌曲绑定网易云后为「复制网易云链接」
    linkLabel: String = "分享链接",
    // 是否可复制链接：联网歌曲按 onlineLink 判断，本地歌曲由调用方根据绑定数据传入
    linkAvailable: Boolean = SongShare.onlineLink(song) != null
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = "分享歌曲", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${song.title} · ${song.artist}",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(14.dp))
            ShareOption(text = "分享媒体文件", onClick = onShareFile)
            ShareOption(text = linkLabel, enabled = linkAvailable, onClick = onCopyLink)
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/** 分享弹窗里的一行选项 */
@Composable
private fun ShareOption(
    text: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Text(
        text = text,
        color = if (enabled) {
            SaltTheme.colors.text
        } else {
            SaltTheme.colors.subText.copy(alpha = 0.5f)
        },
        fontSize = 15.sp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 4.dp, vertical = 12.dp)
    )
}
