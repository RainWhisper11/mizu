package com.rainw.saltui.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 编辑歌词保存：Mizu 内部始终保留带假名标记的版本；
 * 本地歌曲同时把去掉假名标记的纯 LRC 尽量写回文件元数据，写失败则只保存在 Mizu 内。
 */
object LyricsEditor {

    fun plainFromMarked(marked: String): String =
        FuriganaOverrides.decode(marked).first.trim()

    fun hasFuriganaMarkers(marked: String): Boolean {
        var i = 0
        while (i < marked.length) {
            if (marked[i] == '<') {
                val close = marked.indexOf('>', i + 1)
                if (close > i + 1 && marked.substring(i + 1, close).trim().isNotEmpty()) return true
            }
            i++
        }
        return false
    }

    /** 返回是否成功写入了本地文件元数据；在线歌曲 / 写入失败返回 false */
    suspend fun save(context: Context, song: Song, marked: String): Boolean {
        FuriganaOverrides.save(context, song.key, marked)
        if (song.onlineId != null) return false
        val plain = plainFromMarked(marked)
        if (plain.isEmpty()) return false
        return withContext(Dispatchers.IO) { writeMetadata(context, song, plain) }
    }

    private fun writeMetadata(context: Context, song: Song, plain: String): Boolean = runCatching {
        val file = resolveAudioFile(context, song) ?: return false
        if (!file.isFile || !file.canWrite()) return false
        val cover = readArtworkBytes(context, song)
        AudioTagWriter.apply(file, song, cover, plain)
    }.getOrDefault(false)

    private fun resolveAudioFile(context: Context, song: Song): File? {
        val uri = if (song.uri.isNotEmpty()) {
            runCatching { Uri.parse(song.uri) }.getOrNull()
        } else {
            android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                song.id
            )
        } ?: return null
        if (uri.scheme == "file") return uri.path?.let { File(it) }
        // 媒体库 content:// 条目：通过 DATA 列拿真实路径
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Audio.Media.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                    if (index >= 0) cursor.getString(index)?.takeIf { it.isNotBlank() }?.let(::File) else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun readArtworkBytes(context: Context, song: Song): ByteArray? = runCatching {
        val uri = if (song.uri.isNotEmpty()) {
            Uri.parse(song.uri)
        } else {
            android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                song.id
            )
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            retriever.embeddedPicture
        } finally {
            runCatching { retriever.release() }
        }
    }.getOrNull()
}
