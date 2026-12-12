package com.rainw.saltui.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.FuriganaEngine
import com.rainw.saltui.data.FuriganaOverrides
import com.rainw.saltui.data.Lyrics
import com.rainw.saltui.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 假名编辑：把歌词按「漢字<かんじ>」的形式展开，允许手改读音后永久保存。
 * 保存后这首歌以后都用这份歌词与标注，不再走离线分词。
 */
@Composable
internal fun FuriganaEditorDialog(
    song: Song,
    lyrics: Lyrics?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onRestore: () -> Unit
) {
    val context = LocalContext.current
    var text by remember(song.key) { mutableStateOf<String?>(null) }

    LaunchedEffect(song.key) {
        text = withContext(Dispatchers.Default) {
            // 已经存过就直接用存档；否则按当前自动标注展开
            FuriganaOverrides.saved(context, song.key)
                ?: lyrics?.let { data ->
                    FuriganaOverrides.toLrc(data) { line ->
                        if (line.translation.isNullOrBlank()) {
                            emptyList()
                        } else {
                            FuriganaEngine.spans(line.text)
                        }
                    }
                }
                ?: ""
        }
    }

    val value = text
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SaltTheme.colors.background)
                .systemBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Text(text = "假名编辑", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "在汉字后面写 <假名>，例如 笑<わら>。保存后这首歌一直使用你写的标注。",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SaltTheme.colors.subBackground)
                    .padding(12.dp)
            ) {
                if (value == null) {
                    Text(
                        text = "正在整理歌词…",
                        color = SaltTheme.colors.subText,
                        fontSize = 13.sp
                    )
                } else {
                    BasicTextField(
                        value = value,
                        onValueChange = { text = it },
                        textStyle = TextStyle(
                            color = SaltTheme.colors.text,
                            fontSize = 14.sp,
                            lineHeight = 21.sp
                        ),
                        cursorBrush = SolidColor(SaltTheme.colors.highlight),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogAction(text = "恢复自动", color = SaltTheme.colors.subText) {
                    onRestore()
                }
                Spacer(modifier = Modifier.width(4.dp))
                DialogAction(text = "取消", color = SaltTheme.colors.subText) {
                    onDismiss()
                }
                Spacer(modifier = Modifier.width(4.dp))
                DialogAction(text = "保存", color = SaltTheme.colors.highlight) {
                    val current = text
                    if (!current.isNullOrBlank()) onSave(current)
                }
            }
        }
    }
}

@Composable
private fun DialogAction(text: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = 14.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    )
}
