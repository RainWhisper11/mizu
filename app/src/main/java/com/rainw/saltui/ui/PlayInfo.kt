package com.rainw.saltui.ui

import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.rainw.saltui.data.ListenStatsAccess
import com.rainw.saltui.data.ListenStatsStore
import com.rainw.saltui.data.OnlineMatchStore
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.TagReader
import com.rainw.saltui.data.formatDuration
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun platformName(prefix: String?): String = when (prefix) {
    "wy" -> "网易云"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "网络"
}

private fun lyricSourcePreference(value: String): String = when (value) {
    "auto" -> "自动（跟随原平台）"
    "wy" -> "网易云"
    "kw" -> "酷我"
    "tx" -> "QQ音乐"
    "kg" -> "酷狗"
    else -> "自动（跟随原平台）"
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatTime(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

private fun songDataUri(song: Song): Uri? = when {
    song.uri.isNotEmpty() -> runCatching { Uri.parse(song.uri) }.getOrNull()
    song.id > 0L -> android.content.ContentUris.withAppendedId(
        android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
        song.id
    )
    else -> null
}

private fun fileSizeBytes(context: Context, song: Song): Long? {
    val uri = songDataUri(song) ?: return null
    if (uri.scheme == "file") {
        return runCatching { File(uri.path ?: return null).length().takeIf { it > 0L } }.getOrNull()
    }
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (index >= 0 && !cursor.isNull(index)) return cursor.getLong(index)
            }
        }
    }
    return runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.takeIf { len -> len > 0L } }
    }.getOrNull()
}

/** 生成「播放信息」弹窗文本（会在 IO 线程调用，读取标签 / 文件大小） */
fun buildPlayInfoText(context: Context, song: Song, stats: ListenStatsStore? = ListenStatsAccess.store): String {
    val store = stats
    val playCount = store?.let { it.totalPlayCount(it.statKey(song)) } ?: 0L
    val onlineId = song.onlineId
    return buildString {
        appendLine("标题：${song.title}")
        appendLine("艺术家：${song.artist}")
        if (song.album.isNotBlank()) appendLine("专辑：${song.album}")
        appendLine("时长：${formatDuration(song.durationMs)}")
        if (onlineId != null) {
            val platform = platformName(onlineId.substringBefore('|'))
            appendLine("来源：$platform 网络歌曲（$onlineId）")
            if (song.formatInfo.isNotBlank()) {
                appendLine("格式：${song.formatInfo}")
            } else {
                appendLine("格式：播放时按实际音源解析")
            }
            appendLine("歌词来源：联网歌词（${lyricSourcePreference(OnlinePrefs.lyricSource(context))}）")
        } else {
            val uri = songDataUri(song)
            val tags = uri?.let { runCatching { TagReader.read(context, it) }.getOrNull() }
            if (song.formatInfo.isNotBlank()) appendLine("格式：${song.formatInfo}")
            val sampleRate = tags?.sampleRate ?: 0
            val bitrate = tags?.bitrate ?: 0
            if (sampleRate > 0 || bitrate > 0) {
                val parts = ArrayList<String>()
                if (sampleRate > 0) parts += "${sampleRate} Hz"
                if (bitrate > 0) parts += "${bitrate / 1000} kbps"
                appendLine("音频参数：${parts.joinToString(" · ")}")
            }
            appendLine("歌词来源：${TagReader.lyricSourceLabel(context, song)}")
            fileSizeBytes(context, song)?.let { appendLine("大小：${formatSize(it)}") }
            if (song.addedAtMs > 0L) appendLine("添加时间：${formatTime(song.addedAtMs)}")
            appendLine("路径：${song.uri.ifBlank { "MediaStore:${song.id}" }}")
            OnlineMatchStore.get(context, song.key)?.let { matched ->
                appendLine("关联网络歌曲：${platformName(matched.source)}（${matched.id}）")
            }
        }
        append("播放次数：$playCount 次")
    }
}


/** 把歌词文本保存到安卓系统 Download 目录（MediaStore，无需存储权限） */
fun saveLyricsToDownloads(context: Context, song: Song, text: String): Boolean = runCatching {
    val rawName = "${song.title} - ${song.artist}".takeIf { it.isNotBlank() } ?: song.title.ifBlank { "歌词" }
    val safe = rawName.map { ch -> if (ch in "\\/:*?\"<>|") '_' else ch }.joinToString("").trim()
        .ifBlank { "歌词" }
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, "$safe.lrc")
        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
    resolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) } ?: return false
    values.clear()
    values.put(MediaStore.Downloads.IS_PENDING, 0)
    resolver.update(uri, values, null, null)
    true
}.getOrDefault(false)

@Composable
private fun BlueCopyIcon(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(13.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        GlyphIcon(
            glyph = Glyph.Copy,
            color = Color(0xFF3B82F6),
            modifier = Modifier.size(17.dp)
        )
    }
}

/** 播放信息弹窗：标题 / 艺术家带蓝色复制键，右下角「保存歌词文件」与「知道了」 */
@Composable
fun PlayInfoDialog(
    title: String,
    artist: String,
    details: List<String>,
    savingLyrics: Boolean = false,
    onSaveLyrics: () -> Unit,
    onDismiss: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    AppCenterDialog(onDismissRequest = onDismiss) { close ->
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "标题：", color = SaltTheme.colors.subText, fontSize = 14.sp)
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                BlueCopyIcon {
                    clipboard.setText(AnnotatedString(title))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "艺术家：", color = SaltTheme.colors.subText, fontSize = 14.sp)
                Text(
                    text = artist,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                BlueCopyIcon {
                    clipboard.setText(AnnotatedString(artist))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                }
            }
            if (details.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = details.joinToString("\n"),
                    modifier = Modifier
                        .height(220.dp)
                        .verticalScroll(rememberScrollState()),
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp,
                    lineHeight = 20.sp
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogActionButton(
                    text = if (savingLyrics) "正在准备…" else "保存歌词文件",
                    color = if (savingLyrics) SaltTheme.colors.subText else SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = { if (!savingLyrics) onSaveLyrics() }
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "知道了",
                    color = SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = { close {} }
                )
            }
        }
    }
}
