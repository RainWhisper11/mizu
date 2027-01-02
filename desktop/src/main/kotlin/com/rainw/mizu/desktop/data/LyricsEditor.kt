package com.rainw.mizu.desktop.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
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
    suspend fun save(song: Song, marked: String): Boolean {
        FuriganaOverrides.save(song.key, marked)
        if (song.isOnline || song.filePath.isBlank()) return false
        val plain = plainFromMarked(marked)
        if (plain.isEmpty()) return false
        return withContext(Dispatchers.IO) { writeMetadata(song.filePath, plain) }
    }

    private fun writeMetadata(path: String, plain: String): Boolean = runCatching {
        val file = File(path)
        if (!file.isFile || !file.canWrite()) return false
        val audio = AudioFileIO.read(file)
        val tag = audio.tagOrCreateAndSetDefault
        tag.setField(FieldKey.LYRICS, plain)
        AudioFileIO.write(audio)
        true
    }.getOrDefault(false)
}
