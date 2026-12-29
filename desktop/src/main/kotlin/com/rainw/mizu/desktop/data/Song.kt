package com.rainw.mizu.desktop.data

import java.io.File
import java.util.Locale

/**
 * 一首歌曲：本地歌曲以文件路径作为唯一标识；
 * 网络歌曲没有音频文件路径，以 onlineId（例如 wy|123456）作为唯一标识。
 */
data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val filePath: String,
    val formatInfo: String = "",
    val addedAtMs: Long = 0L,
    /** 联网歌曲的标识，例如 wy|123456；本地歌曲为空 */
    val onlineId: String? = null,
    /** 联网歌曲的封面地址 */
    val artworkUrl: String? = null,
    /** 联网歌曲的插件原始条目，跨设备同步时保留 */
    val remoteJson: String? = null,
    /** 互联同步时沿用的原设备歌曲 key（为空时按本机规则计算） */
    val keyOverride: String? = null,
    /** 互联快照里本地文件所属设备 id；本机原始歌曲为空，来自其他设备的本地歌曲为该设备 id */
    val ownerId: String? = null
) {
    val isOnline: Boolean get() = !onlineId.isNullOrBlank()

    val key: String get() = keyOverride ?: when {
        isOnline -> "online:$onlineId"
        else -> filePath
    }

    val file: File get() = File(filePath)
}

fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

/** 按扩展名判断是否为桌面版可解码播放的音频文件（MP3 / FLAC / WAV / AIFF） */
internal val AUDIO_EXTENSIONS = setOf(
    "mp3", "flac", "wav", "aiff", "aif"
)

internal fun codecOf(fileName: String): String {
    val extension = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return when (extension) {
        "mp3" -> "MP3"
        "flac" -> "FLAC"
        "m4a", "mp4", "m4b" -> "M4A"
        "aac" -> "AAC"
        "ogg" -> "OGG"
        "opus" -> "OPUS"
        "wav" -> "WAV"
        "ape" -> "APE"
        "wma" -> "WMA"
        "aiff", "aif" -> "AIFF"
        else -> extension.uppercase(Locale.US)
    }
}

internal fun formatAudioInfo(codec: String, sampleRate: Int, bitrate: Int): String {
    val parts = ArrayList<String>()
    if (codec.isNotEmpty()) parts += codec
    if (sampleRate > 0) parts += String.format(Locale.US, "%.1f kHz", sampleRate / 1000f)
    if (bitrate > 0) parts += "${bitrate / 1000} kbps"
    return parts.joinToString("   ")
}
