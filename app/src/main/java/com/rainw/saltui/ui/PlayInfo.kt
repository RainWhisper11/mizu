package com.rainw.saltui.ui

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
