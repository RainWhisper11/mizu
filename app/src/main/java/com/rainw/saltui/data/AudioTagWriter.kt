package com.rainw.saltui.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * 给下载好的音频文件补内嵌元数据。
 * 支持 mp3（ID3v2.3）、flac（Vorbis Comment + Picture）、m4a（moov/udta/meta/ilst）。
 * 其余格式不处理，原样保留。
 */
internal object AudioTagWriter {

    private enum class Format { MP3, FLAC, M4A, UNKNOWN }

    fun apply(file: File, song: Song, cover: ByteArray?, lyrics: String?): Boolean {
        val text = lyrics?.takeIf { it.isNotBlank() }
        return when (detect(file)) {
            Format.MP3 -> {
                writeMp3(file, song, cover, text)
                true
            }
            Format.FLAC -> {
                writeFlac(file, song, cover, text)
                true
            }
            Format.M4A -> {
                writeMp4(file, song, cover, text)
                true
            }
            Format.UNKNOWN -> false
        }
    }

    private fun detect(file: File): Format {
        val head = ByteArray(12)
        val read = FileInputStream(file).use { it.read(head) }
        if (read < 4) return Format.UNKNOWN
        return when {
            head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() &&
                head[2] == '3'.code.toByte() -> Format.MP3
            head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
                head[2] == 'a'.code.toByte() -> Format.FLAC
            read >= 8 && String(head, 4, 4, StandardCharsets.US_ASCII) == "ftyp" -> Format.M4A
            read >= 2 && (head[0].toInt() and 0xFF) == 0xFF &&
                (head[1].toInt() and 0xE0) == 0xE0 -> Format.MP3
            else -> Format.UNKNOWN
        }
    }

    // ==================== MP3：ID3v2.3 ====================

    private fun writeMp3(file: File, song: Song, cover: ByteArray?, lyrics: String?) {
        val head = ByteArray(10)
        FileInputStream(file).use { it.read(head) }
        val existing = if (head.size >= 10 &&
            head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() &&
            head[2] == '3'.code.toByte()
        ) {
            // 同步安全整数：每字节 7 位
            10L + (((head[6].toLong() and 0x7F) shl 21) or
                ((head[7].toLong() and 0x7F) shl 14) or
                ((head[8].toLong() and 0x7F) shl 7) or
                (head[9].toLong() and 0x7F))
        } else {
            0L
        }
        rewrite(file, existing) { out -> out.write(buildId3(song, cover, lyrics)) }
    }

    private fun buildId3(song: Song, cover: ByteArray?, lyrics: String?): ByteArray {
        val frames = ArrayList<ByteArray>()
        frames += textFrame("TIT2", song.title)
        frames += textFrame("TPE1", song.artist)
        frames += textFrame("TALB", song.album)
        if (cover != null && cover.isNotEmpty()) frames += pictureFrame(cover)
        if (!lyrics.isNullOrBlank()) frames += lyricsFrame(lyrics)

        val body = ByteArrayOutputStream()
        frames.forEach { body.write(it) }
        val size = body.size()
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, 0,
            ((size ushr 21) and 0x7F).toByte(),
            ((size ushr 14) and 0x7F).toByte(),
            ((size ushr 7) and 0x7F).toByte(),
            (size and 0x7F).toByte()
        )
        return header + body.toByteArray()
    }

    private fun textFrame(id: String, value: String): ByteArray {
        // 编码 1 = UTF-16（带 BOM），中文日文都不会乱码
        val data = ByteArrayOutputStream()
        data.write(1)
        data.write(0xFF)
        data.write(0xFE)
        data.write((value.ifBlank { " " }).toByteArray(Charsets.UTF_16LE))
        return frame(id, data.toByteArray())
    }

    /** 非同步歌词（带时间轴的 LRC 原文） */
    private fun lyricsFrame(text: String): ByteArray {
        val data = ByteArrayOutputStream()
        data.write(1) // UTF-16
        data.write('c'.code)
        data.write('h'.code)
        data.write('i'.code)
        data.write(0xFF) // 空描述符也要带 BOM，再以 0x0000 结束
        data.write(0xFE)
        data.write(0)
        data.write(0)
        data.write(0xFF) // 正文 BOM
        data.write(0xFE)
        data.write(text.toByteArray(Charsets.UTF_16LE))
        return frame("USLT", data.toByteArray())
    }

    private fun pictureFrame(image: ByteArray): ByteArray {
        val data = ByteArrayOutputStream()
        data.write(0) // ISO-8859-1
        data.write(mimeOf(image).toByteArray(StandardCharsets.US_ASCII))
        data.write(0)
        data.write(3) // 正面封面
        data.write(0) // 空描述
        data.write(image)
        return frame("APIC", data.toByteArray())
    }

    private fun frame(id: String, data: ByteArray): ByteArray {
        val out = ByteArray(10 + data.size)
        id.toByteArray(StandardCharsets.US_ASCII).copyInto(out, 0)
        val size = data.size
        // v2.3 帧长度是普通 32 位整数
        out[4] = ((size ushr 24) and 0xFF).toByte()
        out[5] = ((size ushr 16) and 0xFF).toByte()
        out[6] = ((size ushr 8) and 0xFF).toByte()
        out[7] = (size and 0xFF).toByte()
        data.copyInto(out, 10)
        return out
    }

    // ==================== FLAC：Vorbis Comment + Picture ====================

    private fun writeFlac(file: File, song: Song, cover: ByteArray?, lyrics: String?) {
        val random = RandomAccessFile(file, "r")
        val blocks = ArrayList<Pair<Int, ByteArray>>()
        var audioStart = 4L
        try {
            val magic = ByteArray(4)
            random.readFully(magic)
            var last = false
            while (!last) {
                val header = ByteArray(4)
                random.readFully(header)
                last = (header[0].toInt() and 0x80) != 0
                val type = header[0].toInt() and 0x7F
                val length = ((header[1].toInt() and 0xFF) shl 16) or
                    ((header[2].toInt() and 0xFF) shl 8) or
                    (header[3].toInt() and 0xFF)
                val data = ByteArray(length)
                if (length > 0) random.readFully(data)
                blocks += type to data
                audioStart += 4L + length
            }
        } finally {
            random.close()
        }
        if (blocks.isEmpty()) return

        val rebuilt = ArrayList<Pair<Int, ByteArray>>()
        rebuilt += blocks.first() // STREAMINFO 必须是第一个
        rebuilt += 4 to vorbisComment(song, lyrics)
        if (cover != null && cover.isNotEmpty()) {
            rebuilt += 6 to flacPicture(cover)
        }
        for (i in 1 until blocks.size) {
            val type = blocks[i].first
            if (type == 4 || type == 6) continue
            rebuilt += blocks[i]
        }

        rewrite(file, audioStart) { out ->
            out.write("fLaC".toByteArray(StandardCharsets.US_ASCII))
            rebuilt.forEachIndexed { index, (type, data) ->
                val isLast = index == rebuilt.lastIndex
                val header = byteArrayOf(
                    ((if (isLast) 0x80 else 0x00) or type).toByte(),
                    ((data.size ushr 16) and 0xFF).toByte(),
                    ((data.size ushr 8) and 0xFF).toByte(),
                    (data.size and 0xFF).toByte()
                )
                out.write(header)
                out.write(data)
            }
        }
    }

    private fun vorbisComment(song: Song, lyrics: String?): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeLe(value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }
        val vendor = "SaltUI".toByteArray(StandardCharsets.UTF_8)
        writeLe(vendor.size)
        out.write(vendor)
        val comments = ArrayList<String>()
        if (song.title.isNotBlank()) comments += "TITLE=${song.title}"
        if (song.artist.isNotBlank()) comments += "ARTIST=${song.artist}"
        if (song.album.isNotBlank()) comments += "ALBUM=${song.album}"
        if (!lyrics.isNullOrBlank()) comments += "LYRICS=$lyrics"
        writeLe(comments.size)
        comments.forEach { entry ->
            val bytes = entry.toByteArray(StandardCharsets.UTF_8)
            writeLe(bytes.size)
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun flacPicture(image: ByteArray): ByteArray {
        val (width, height) = imageSize(image)
        val mime = mimeOf(image).toByteArray(StandardCharsets.US_ASCII)
        val out = ByteArrayOutputStream()
        fun writeBe(value: Int) {
            out.write((value ushr 24) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write(value and 0xFF)
        }
        writeBe(3) // 正面封面
        writeBe(mime.size)
        out.write(mime)
        writeBe(0) // 空描述
        writeBe(width)
        writeBe(height)
        writeBe(24)
        writeBe(0)
        writeBe(image.size)
        out.write(image)
        return out.toByteArray()
    }

    // ==================== M4A：moov/udta/meta/ilst ====================

    private fun writeMp4(file: File, song: Song, cover: ByteArray?, lyrics: String?) {
        val data = file.readBytes()
        if (data.size < 16) return

        var offset = 0
        var moovStart = -1
        var moovSize = 0
        var mdatStart = -1
        while (offset + 8 <= data.size) {
            val size = readU32(data, offset)
            if (size < 8 || offset + size > data.size) break
            when (String(data, offset + 4, 4, StandardCharsets.US_ASCII)) {
                "moov" -> {
                    moovStart = offset
                    moovSize = size
                }
                "mdat" -> {
                    if (mdatStart < 0) mdatStart = offset
                }
            }
            offset += size
        }
        if (moovStart < 0) return

        val moov = data.copyOfRange(moovStart, moovStart + moovSize)
        val children = parseBoxes(moov, 8, moov.size)
        val kept = ByteArrayOutputStream()
        children.forEach { child ->
            if (child.type == "udta") return@forEach
            kept.write(moov, child.start, child.size)
        }
        kept.write(buildUdta(song, cover, lyrics))

        val newMoovBody = kept.toByteArray()
        val newMoov = ByteArray(8 + newMoovBody.size)
        writeU32(newMoov, 0, newMoov.size)
        "moov".toByteArray(StandardCharsets.US_ASCII).copyInto(newMoov, 4)
        newMoovBody.copyInto(newMoov, 8)

        val delta = newMoov.size - moovSize
        val moovBeforeMedia = mdatStart < 0 || moovStart < mdatStart
        if (moovBeforeMedia && delta != 0) {
            shiftChunkOffsets(newMoov, 8, newMoov.size, delta.toLong())
        }

        val out = ByteArrayOutputStream(data.size + delta)
        offset = 0
        while (offset + 8 <= data.size) {
            val size = readU32(data, offset)
            if (size < 8 || offset + size > data.size) break
            if (offset == moovStart) out.write(newMoov) else out.write(data, offset, size)
            offset += size
        }
        if (offset < data.size) out.write(data, offset, data.size - offset)

        val temp = File(file.parentFile, file.name + ".tag")
        FileOutputStream(temp).use { it.write(out.toByteArray()) }
        if (temp.renameTo(file)) {
            // rename 成功
        } else {
            FileOutputStream(file).use { it.write(out.toByteArray()) }
            temp.delete()
        }
    }

    private fun buildUdta(song: Song, cover: ByteArray?, lyrics: String?): ByteArray {
        val items = ByteArrayOutputStream()
        textItem("©nam", song.title)?.let { items.write(it) }
        textItem("©ART", song.artist)?.let { items.write(it) }
        textItem("©alb", song.album)?.let { items.write(it) }
        lyrics?.let { textItem("©lyr", it)?.let { item -> items.write(item) } }
        if (cover != null && cover.isNotEmpty()) items.write(coverItem(cover))

        val ilst = box("ilst", items.toByteArray())
        val hdlrPayload = ByteArray(25).also {
            "mdir".toByteArray(StandardCharsets.US_ASCII).copyInto(it, 8)
        }
        val meta = box("meta", ByteArray(4) + box("hdlr", hdlrPayload) + ilst)
        return box("udta", meta)
    }

    private fun textItem(name: String, value: String): ByteArray? {
        if (value.isBlank()) return null
        val payload = ByteArray(8) + value.toByteArray(StandardCharsets.UTF_8)
        payload[3] = 1 // data 类型 1 = UTF-8 文本
        return box(name, box("data", payload))
    }

    private fun coverItem(image: ByteArray): ByteArray {
        val payload = ByteArray(8) + image
        payload[3] = if (mimeOf(image) == "image/png") 14 else 13
        return box("covr", box("data", payload))
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        writeU32(out, 0, out.size)
        type.toByteArray(StandardCharsets.ISO_8859_1).copyInto(out, 4)
        payload.copyInto(out, 8)
        return out
    }

    private data class Box(val type: String, val start: Int, val size: Int)

    private fun parseBoxes(data: ByteArray, from: Int, until: Int): List<Box> {
        val boxes = ArrayList<Box>()
        var offset = from
        while (offset + 8 <= until) {
            val size = readU32(data, offset)
            if (size < 8 || offset + size > until) break
            boxes += Box(String(data, offset + 4, 4, StandardCharsets.ISO_8859_1), offset, size)
            offset += size
        }
        return boxes
    }

    /** 递归把 stco / co64 里的绝对偏移整体平移 */
    private fun shiftChunkOffsets(data: ByteArray, from: Int, until: Int, delta: Long) {
        val containers = setOf(
            "moov", "trak", "mdia", "minf", "stbl", "edts", "udta", "meta",
            "ilst", "dinf", "mvex", "moof", "traf", "mfra"
        )
        var offset = from
        while (offset + 8 <= until) {
            val size = readU32(data, offset)
            if (size < 8 || offset + size > until) break
            val type = String(data, offset + 4, 4, StandardCharsets.ISO_8859_1)
            when {
                type == "stco" -> patchStco(data, offset + 8, offset + size, delta)
                type == "co64" -> patchCo64(data, offset + 8, offset + size, delta)
                type in containers -> {
                    // meta 是 full box，子 box 从 +12 开始
                    val childFrom = if (type == "meta") offset + 12 else offset + 8
                    if (childFrom < offset + size) shiftChunkOffsets(data, childFrom, offset + size, delta)
                }
            }
            offset += size
        }
    }

    private fun patchStco(data: ByteArray, from: Int, until: Int, delta: Long) {
        var offset = from + 4
        if (offset + 4 > until) return
        val count = readU32(data, offset)
        offset += 4
        for (i in 0 until count) {
            if (offset + 4 > until) return
            val value = readU32(data, offset).toLong() + delta
            writeU32(data, offset, value.toInt())
            offset += 4
        }
    }

    private fun patchCo64(data: ByteArray, from: Int, until: Int, delta: Long) {
        var offset = from + 4
        if (offset + 4 > until) return
        val count = readU32(data, offset)
        offset += 4
        for (i in 0 until count) {
            if (offset + 8 > until) return
            var value = 0L
            for (b in 0 until 8) value = (value shl 8) or (data[offset + b].toLong() and 0xFF)
            value += delta
            for (b in 0 until 8) data[offset + b] = ((value ushr (56 - b * 8)) and 0xFF).toByte()
            offset += 8
        }
    }

    // ==================== 公共工具 ====================

    /** 用 [skip] 之后的数据替换文件内容，头部由 [prefix] 写入 */
    private fun rewrite(file: File, skip: Long, prefix: (FileOutputStream) -> Unit) {
        val temp = File(file.parentFile, file.name + ".tag")
        FileInputStream(file).use { input ->
            var remaining = skip
            val discard = ByteArray(16 * 1024)
            while (remaining > 0) {
                val read = input.read(discard, 0, minOf(remaining, discard.size.toLong()).toInt())
                if (read <= 0) break
                remaining -= read
            }
            FileOutputStream(temp).use { output ->
                prefix(output)
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
            }
        }
        if (!temp.renameTo(file)) {
            FileInputStream(temp).use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            }
            temp.delete()
        }
    }

    private fun readU32(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun writeU32(data: ByteArray, offset: Int, value: Int) {
        data[offset] = ((value ushr 24) and 0xFF).toByte()
        data[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        data[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        data[offset + 3] = (value and 0xFF).toByte()
    }

    private fun mimeOf(image: ByteArray): String = if (image.size > 4 &&
        image[0] == 0x89.toByte() && image[1] == 'P'.code.toByte() &&
        image[2] == 'N'.code.toByte() && image[3] == 'G'.code.toByte()
    ) {
        "image/png"
    } else {
        "image/jpeg"
    }

    /** 取图片宽高，仅用于 FLAC Picture 块；解析失败给 0 */
    private fun imageSize(image: ByteArray): Pair<Int, Int> {
        if (mimeOf(image) == "image/png" && image.size >= 24) {
            val width = ((image[16].toInt() and 0xFF) shl 24) or
                ((image[17].toInt() and 0xFF) shl 16) or
                ((image[18].toInt() and 0xFF) shl 8) or (image[19].toInt() and 0xFF)
            val height = ((image[20].toInt() and 0xFF) shl 24) or
                ((image[21].toInt() and 0xFF) shl 16) or
                ((image[22].toInt() and 0xFF) shl 8) or (image[23].toInt() and 0xFF)
            return width to height
        }
        var offset = 2
        while (offset + 9 < image.size) {
            if ((image[offset].toInt() and 0xFF) != 0xFF) {
                offset++
                continue
            }
            val marker = image[offset + 1].toInt() and 0xFF
            if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                val height = ((image[offset + 5].toInt() and 0xFF) shl 8) or
                    (image[offset + 6].toInt() and 0xFF)
                val width = ((image[offset + 7].toInt() and 0xFF) shl 8) or
                    (image[offset + 8].toInt() and 0xFF)
                return width to height
            }
            val length = ((image[offset + 2].toInt() and 0xFF) shl 8) or
                (image[offset + 3].toInt() and 0xFF)
            if (length < 2) return 0 to 0
            offset += 2 + length
        }
        return 0 to 0
    }
}
