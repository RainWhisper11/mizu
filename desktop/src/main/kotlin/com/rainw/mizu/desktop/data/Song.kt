package com.rainw.mizu.desktop.data

import java.io.File
import java.util.Locale
import kotlin.math.abs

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

/** 按扩展名判断是否为桌面版可解码播放的音频文件（MP3 / FLAC / M4A / WAV / AIFF） */
internal val AUDIO_EXTENSIONS = setOf(
    "mp3", "flac", "m4a", "mp4", "m4b", "wav", "aiff", "aif"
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

// ---------------- 歌曲去重（与安卓 LibraryState / PlaylistStore 口径一致） ----------------

internal fun normalizeSongTitle(value: String): String =
    value.lowercase(Locale.US).replace(Regex("\\s+"), "")

internal fun sameArtistName(a: String, b: String): Boolean {
    val left = normalizeSongTitle(a)
    val right = normalizeSongTitle(b)
    val unknown = setOf("", "未知艺术家", "unknown")
    if (left in unknown || right in unknown) return true
    return left == right || left.contains(right) || right.contains(left)
}

internal fun durationClose(a: Long, b: Long, tolerance: Long): Boolean =
    a <= 0L || b <= 0L || abs(a - b) <= tolerance

/** 本地之间：标题、歌手、时长都要对上才算同一首 */
internal fun strictSameSong(a: Song, b: Song): Boolean {
    if (normalizeSongTitle(a.title) != normalizeSongTitle(b.title)) return false
    if (normalizeSongTitle(a.artist) != normalizeSongTitle(b.artist)) return false
    return durationClose(a.durationMs, b.durationMs, 2000L)
}

/** 本地与网络之间：标题完全相同 + 时长接近 + 歌手一致（缺歌手信息时只看前两项） */
internal fun conservativeSameSong(local: Song, online: Song): Boolean {
    if (normalizeSongTitle(local.title) != normalizeSongTitle(online.title)) return false
    if (!durationClose(local.durationMs, online.durationMs, 3000L)) return false
    return sameArtistName(local.artist, online.artist)
}

/** 一份本地、一份网络指向同一首歌；用于歌单同步 / 曲库合并去重 */
internal fun localOnlineSameSong(a: Song, b: Song): Boolean {
    if (a.isOnline == b.isOnline) return false
    val local = if (a.isOnline) b else a
    val online = if (a.isOnline) a else b
    return conservativeSameSong(local, online)
}
