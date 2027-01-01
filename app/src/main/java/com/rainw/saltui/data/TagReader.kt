package com.rainw.saltui.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.InputStream
import kotlin.math.min

data class AudioTags(
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val sampleRate: Int,
    val bitrate: Int
)

object TagReader {

    private const val MAX_TAG_BYTES = 6 * 1024 * 1024

    fun read(context: Context, uri: Uri): AudioTags {
        val meta = readWithRetriever(context, uri)
        return AudioTags(
            title = meta?.title?.cleanTag(),
            artist = meta?.artist?.cleanTag(),
            album = meta?.album?.cleanTag(),
            durationMs = meta?.durationMs ?: 0L,
            sampleRate = meta?.sampleRate ?: 0,
            bitrate = meta?.bitrate ?: 0
        )
    }

    fun readMediaStore(context: Context, songId: Long): AudioTags? {
        val uri = android.content.ContentUris.withAppendedId(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            songId
        )
        return readWithRetriever(context, uri)?.let {
            AudioTags(
                title = it.title?.cleanTag(),
                artist = it.artist?.cleanTag(),
                album = it.album?.cleanTag(),
                durationMs = it.durationMs,
                sampleRate = it.sampleRate,
                bitrate = it.bitrate
            )
        }
    }

    /** 歌词来源说明：外挂 LRC 文件 / 内嵌歌词 / 无 */
    fun lyricSourceLabel(context: Context, song: Song): String {
        val lrcUri = song.lrcUri
        if (!lrcUri.isNullOrEmpty()) {
            val text = runCatching {
                context.contentResolver.openInputStream(Uri.parse(lrcUri))?.use { input ->
                    readAtMost(input, MAX_TAG_BYTES).toString(Charsets.UTF_8)
                }
            }.getOrNull()
            if (!text.isNullOrBlank()) return "外挂 LRC 文件"
            if (siblingLrcText(song.uri) != null) return "外挂 LRC 文件"
        } else if (siblingLrcText(song.uri) != null) {
            return "外挂 LRC 文件"
        }
        if (song.uri.isEmpty() && song.id < 0L) return "无"
        val source = if (song.uri.isNotEmpty()) {
            Uri.parse(song.uri)
        } else {
            android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                song.id
            )
        }
        val embedded = runCatching { readEmbeddedLyrics(context, source) }.getOrNull()
        return if (!embedded.isNullOrBlank()) "内嵌歌词" else "无"
    }

    /**
     * 读取歌词：优先同目录同名 .lrc，其次解析文件内嵌标签（ID3 USLT / FLAC / MP4）。
     */
    fun loadLyricsText(context: Context, song: Song): String? {
        val lrcUri = song.lrcUri
        if (!lrcUri.isNullOrEmpty()) {
            val text = runCatching {
                context.contentResolver.openInputStream(Uri.parse(lrcUri))?.use { input ->
                    readAtMost(input, MAX_TAG_BYTES).toString(Charsets.UTF_8)
                }
            }.getOrNull()
            if (!text.isNullOrBlank()) return text
            // SAF 文档读不到时，退回同名文件的直读路径
            siblingLrcText(song.uri)?.let { return it }
        }
        if (song.uri.isEmpty() && song.id < 0L) return null
        val source = if (song.uri.isNotEmpty()) {
            Uri.parse(song.uri)
        } else {
            android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                song.id
            )
        }
        return runCatching { readEmbeddedLyrics(context, source) }.getOrNull()
    }

    private class RawMeta(
        val title: String?,
        val artist: String?,
        val album: String?,
        val durationMs: Long,
        val sampleRate: Int,
        val bitrate: Int
    )

    private fun readWithRetriever(context: Context, uri: Uri): RawMeta? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val sampleRate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
            } else {
                0
            }
            RawMeta(
                title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L,
                sampleRate = sampleRate,
                bitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                    ?.toIntOrNull() ?: 0
            )
        } catch (t: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 读取与音频同目录、同名的 .lrc 文件；路径被 scoped storage 拒绝时返回 null */
    private fun siblingLrcText(songUri: String): String? {
        if (!songUri.startsWith("file://")) return null
        val audioPath = runCatching { Uri.parse(songUri).path }.getOrNull() ?: return null
        val lrcFile = java.io.File(audioPath.substringBeforeLast('.', audioPath) + ".lrc")
        if (!lrcFile.isFile) return null
        return runCatching { lrcFile.readText(Charsets.UTF_8) }.getOrNull()?.ifBlank { null }
    }

    private fun String.cleanTag(): String? {
        val value = trim()
        if (value.isEmpty()) return null
        if (value == "<unknown>" || value.equals("unknown", true)) return null
        return value
    }

    private fun readAtMost(input: InputStream, limit: Int): ByteArray {
        val buffer = ByteArray(64 * 1024)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (total < limit) {
            val read = input.read(buffer)
            if (read <= 0) break
            val take = min(read, limit - total)
            out.write(buffer, 0, take)
            total += take
        }
        return out.toByteArray()
    }

    private fun readEmbeddedLyrics(context: Context, uri: Uri): String? {
        val bytes = context.contentResolver.openInputStream(uri)?.use {
            readAtMost(it, MAX_TAG_BYTES)
        } ?: return null
        if (bytes.size < 12) return null
        return when {
            bytes[0] == 'I'.code.toByte() &&
                bytes[1] == 'D'.code.toByte() &&
                bytes[2] == '3'.code.toByte() -> parseId3(bytes)

            bytes[0] == 'f'.code.toByte() &&
                bytes[1] == 'L'.code.toByte() &&
                bytes[2] == 'a'.code.toByte() &&
                bytes[3] == 'C'.code.toByte() -> parseFlac(bytes)

            isMp4(bytes) -> parseMp4(bytes)

            else -> null
        }
    }

    private fun isMp4(bytes: ByteArray): Boolean =
        bytes.size > 8 &&
            bytes[4] == 'f'.code.toByte() &&
            bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() &&
            bytes[7] == 'p'.code.toByte()

    // ---------------- ID3v2 ----------------

    private fun parseId3(bytes: ByteArray): String? {
        val version = bytes[3].toInt() and 0xFF
        val flags = bytes[5].toInt() and 0xFF
        val tagSize = syncSafe(bytes, 6)
        if (tagSize <= 0) return null
        val end = min(bytes.size, 10 + tagSize)
        var pos = 10
        if (flags and 0x40 != 0) {
            pos += if (version >= 4) syncSafe(bytes, pos) else 4 + beInt(bytes, pos)
        }
        while (pos + 10 <= end) {
            val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
            if (id[0] == '\u0000') break
            if (!id.all { it.isLetterOrDigit() }) break
            val frameSize = if (version >= 4) syncSafe(bytes, pos + 4) else beInt(bytes, pos + 4)
            if (frameSize <= 0) break
            val bodyStart = pos + 10
            val bodyEnd = bodyStart + frameSize
            if (bodyEnd > end) break
            when (id) {
                "USLT" -> decodeUslt(bytes, bodyStart, frameSize)?.let { return it }
                "TXXX" -> decodeTxxx(bytes, bodyStart, frameSize)?.let { return it }
            }
            pos = bodyEnd
        }
        return null
    }

    private fun decodeUslt(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length < 5) return null
        val encoding = bytes[offset].toInt() and 0xFF
        var pos = offset + 4
        val end = offset + length
        val wide = encoding == 1 || encoding == 2
        while (pos + (if (wide) 2 else 1) <= end) {
            if (wide && bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte()) {
                pos += 2
                break
            }
            if (!wide && bytes[pos] == 0.toByte()) {
                pos += 1
                break
            }
            pos += if (wide) 2 else 1
        }
        if (pos >= end) return null
        return decodeText(bytes, pos, end - pos, encoding)
    }

    private fun decodeTxxx(bytes: ByteArray, offset: Int, length: Int): String? {
        if (length < 2) return null
        val encoding = bytes[offset].toInt() and 0xFF
        val end = offset + length
        val wide = encoding == 1 || encoding == 2
        var pos = offset + 1
        val descStart = pos
        while (pos + (if (wide) 2 else 1) <= end) {
            if (wide && bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte()) break
            if (!wide && bytes[pos] == 0.toByte()) break
            pos += if (wide) 2 else 1
        }
        val desc = String(bytes, descStart, pos - descStart, Charsets.ISO_8859_1).lowercase()
        pos += if (wide) 2 else 1
        if (!desc.contains("lyric")) return null
        if (pos >= end) return null
        return decodeText(bytes, pos, end - pos, encoding)
    }

    private fun decodeText(bytes: ByteArray, offset: Int, length: Int, encoding: Int): String? {
        if (length <= 0) return null
        val charset = when (encoding) {
            1, 2 -> Charsets.UTF_16
            3 -> Charsets.UTF_8
            else -> Charsets.ISO_8859_1
        }
        val text = String(bytes, offset, length, charset)
            .replace("\u0000", "")
            .trim()
        return text.ifEmpty { null }
    }

    // ---------------- FLAC ----------------

    private fun parseFlac(bytes: ByteArray): String? {
        var pos = 4
        var guard = 0
        while (pos + 4 <= bytes.size && guard++ < 128) {
            val header = bytes[pos].toInt() and 0xFF
            val type = header and 0x7F
            val last = header and 0x80 != 0
            val length = ((bytes[pos + 1].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 8) or
                (bytes[pos + 3].toInt() and 0xFF)
            val start = pos + 4
            val end = start + length
            if (end > bytes.size) break
            if (type == 4) {
                parseVorbisComment(bytes, start, end)?.let { return it }
            }
            if (last) break
            pos = end
        }
        return null
    }

    private fun parseVorbisComment(bytes: ByteArray, start: Int, end: Int): String? {
        var pos = start
        fun readInt(): Int {
            if (pos + 4 > end) return -1
            val value = (bytes[pos].toInt() and 0xFF) or
                ((bytes[pos + 1].toInt() and 0xFF) shl 8) or
                ((bytes[pos + 2].toInt() and 0xFF) shl 16) or
                ((bytes[pos + 3].toInt() and 0xFF) shl 24)
            pos += 4
            return value
        }
        val vendorLength = readInt()
        if (vendorLength < 0 || pos + vendorLength > end) return null
        pos += vendorLength
        val count = readInt()
        if (count < 0) return null
        for (i in 0 until min(count, 256)) {
            val length = readInt()
            if (length < 0 || pos + length > end) break
            val entry = String(bytes, pos, length, Charsets.UTF_8)
            pos += length
            val eq = entry.indexOf('=')
            if (eq <= 0) continue
            val key = entry.substring(0, eq).uppercase()
            if (key == "LYRICS" || key == "UNSYNCEDLYRICS" || key == "LYRIC") {
                val value = entry.substring(eq + 1).trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    // ---------------- MP4 ----------------

    private fun parseMp4(bytes: ByteArray): String? {
        val marker = byteArrayOf(
            0xA9.toByte(),
            'l'.code.toByte(),
            'y'.code.toByte(),
            'r'.code.toByte()
        )
        var index = 0
        while (index + 16 < bytes.size) {
            if (matches(bytes, index, marker)) {
                var cursor = index + 4
                val limit = min(bytes.size - 12, index + 4096)
                while (cursor < limit) {
                    if (matches(bytes, cursor, DATA_MARKER)) {
                        // 按 data box 自身长度截取正文，避免把后面其它 atom 的二进制数据当成歌词尾部
                        val boxSize = beInt(bytes, cursor - 4)
                        val start = cursor + 12
                        val payload = boxSize - 16
                        if (payload <= 0) break
                        val end = min(bytes.size, start + payload)
                        if (end <= start) break
                        // data box 的 type indicator：1 = UTF-8，2 = UTF-16BE
                        val textType = beInt(bytes, cursor + 4) and 0xFFFFFF
                        val charset = if (textType == 2) Charsets.UTF_16BE else Charsets.UTF_8
                        val text = String(bytes, start, end - start, charset)
                            .replace("\u0000", "")
                            .trim()
                        if (text.isNotEmpty()) return text
                        break
                    }
                    cursor++
                }
            }
            index++
        }
        return null
    }

    private val DATA_MARKER = byteArrayOf(
        'd'.code.toByte(),
        'a'.code.toByte(),
        't'.code.toByte(),
        'a'.code.toByte()
    )

    private fun matches(bytes: ByteArray, offset: Int, marker: ByteArray): Boolean {
        if (offset < 0 || offset + marker.size > bytes.size) return false
        for (i in marker.indices) {
            if (bytes[offset + i] != marker[i]) return false
        }
        return true
    }

    private fun syncSafe(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0x7F) shl 21) or
            ((bytes[offset + 1].toInt() and 0x7F) shl 14) or
            ((bytes[offset + 2].toInt() and 0x7F) shl 7) or
            (bytes[offset + 3].toInt() and 0x7F)
    }

    private fun beInt(bytes: ByteArray, offset: Int): Int {
        if (offset + 4 > bytes.size) return 0
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }
}
