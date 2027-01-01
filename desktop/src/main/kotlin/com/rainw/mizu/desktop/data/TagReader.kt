package com.rainw.mizu.desktop.data

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File

/** 从音频文件里读出的标签信息 */
data class TagInfo(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val sampleRate: Int,
    val bitrate: Int,
    val artwork: ByteArray?,
    val lyrics: String?
)

/** 用 jaudiotagger 读取标签（支持 mp3 / flac / m4a / ogg / wav / wma 等） */
object TagReader {

    fun read(file: File): TagInfo? = runCatching {
        // 扩展名与实际容器不一致时按文件头魔数兜底识别
        val audio = runCatching { AudioFileIO.read(file) }.getOrElse { AudioFileIO.readMagic(file) }
        val tag = runCatching { audio.tag }.getOrNull()
        val header = runCatching { audio.audioHeader }.getOrNull()
        val title = runCatching { tag?.getFirst(FieldKey.TITLE) }.getOrNull()?.trim()?.ifBlank { null }
        val artist = runCatching { tag?.getFirst(FieldKey.ARTIST) }.getOrNull()
            ?.trim()
            ?.ifBlank { null }
            ?.takeIf { it != "<unknown>" }
        val album = runCatching { tag?.getFirst(FieldKey.ALBUM) }.getOrNull()?.trim()?.ifBlank { null }
        val artwork = runCatching { tag?.firstArtwork?.binaryData }.getOrNull()
        val lyrics = runCatching { tag?.getFirst(FieldKey.LYRICS) }.getOrNull()?.trim()?.ifBlank { null }
        TagInfo(
            title = title,
            artist = artist,
            album = album,
            durationMs = (runCatching { header?.trackLength }.getOrNull() ?: 0) * 1000L,
            sampleRate = runCatching { header?.sampleRateAsNumber }.getOrNull() ?: 0,
            // jaudiotagger 的 getBitRateAsNumber() 单位是 kbps（如 320），这里统一转成 bps
            bitrate = (runCatching { header?.bitRateAsNumber?.toInt() }.getOrNull() ?: 0)
                .coerceAtLeast(0) * 1000,
            artwork = artwork,
            lyrics = lyrics
        )
    }.getOrNull()
}
