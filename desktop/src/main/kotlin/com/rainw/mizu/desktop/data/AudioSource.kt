package com.rainw.mizu.desktop.data

import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.Header
import javazoom.jl.decoder.SampleBuffer
import org.jcodec.codecs.aac.AACDecoder
import org.jcodec.common.io.FileChannelWrapper
import org.jcodec.containers.mp4.demuxer.AbstractMP4DemuxerTrack
import org.jcodec.containers.mp4.demuxer.MP4Demuxer
import org.jcodec.containers.mp4.demuxer.MP4DemuxerTrack
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** 统一的 PCM 音频源：WAV / AIFF / FLAC 走 javax.sound，MP3 走 jlayer，M4A 走 JCodec/JAAD */
interface PcmSource : AutoCloseable {
    val format: AudioFormat

    /** 跳转到指定帧（采样帧，每帧包含全部声道） */
    fun seekTo(frame: Long)

    /** 读取交错 PCM 字节，返回实际读取字节数，-1 表示结束 */
    fun read(buffer: ByteArray): Int
}

/** 通过 javax.sound 读取并转成 16-bit 小端 PCM 的通用源 */
class StreamSource(private val file: File, startFrame: Long = 0L) : PcmSource {

    private var stream: AudioInputStream = openStream(startFrame)

    override val format: AudioFormat = stream.format

    private fun openStream(frame: Long): AudioInputStream {
        val raw = AudioSystem.getAudioInputStream(file)
        val pcmFormat = AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            raw.format.sampleRate,
            16,
            raw.format.channels,
            raw.format.channels * 2,
            raw.format.sampleRate,
            false
        )
        val pcm = if (raw.format.encoding == AudioFormat.Encoding.PCM_SIGNED &&
            raw.format.sampleSizeInBits == 16 &&
            !raw.format.isBigEndian
        ) {
            raw
        } else {
            AudioSystem.getAudioInputStream(pcmFormat, raw)
        }
        if (frame > 0) {
            skipFully(pcm, frame * pcm.format.frameSize)
        }
        return pcm
    }

    private fun skipFully(stream: AudioInputStream, bytes: Long) {
        var remaining = bytes
        while (remaining > 0) {
            // 部分解码器（如 FLAC 的 RingedAudioInputStream）不支持 skip，会抛异常，统一退化为读取丢弃
            val skipped = runCatching { stream.skip(remaining) }.getOrDefault(0L)
            if (skipped <= 0) {
                val chunk = ByteArray(minOf(remaining, 8192L).toInt())
                val read = runCatching { stream.read(chunk) }.getOrDefault(-1)
                if (read <= 0) break
                remaining -= read
            } else {
                remaining -= skipped
            }
        }
    }

    override fun seekTo(frame: Long) {
        runCatching { stream.close() }
        stream = openStream(frame.coerceAtLeast(0))
    }

    override fun read(buffer: ByteArray): Int = stream.read(buffer)

    override fun close() {
        runCatching { stream.close() }
    }
}

/** jlayer 解码 MP3：逐帧解码成 16-bit 小端 PCM */
class Mp3Source(private val file: File, startMs: Long = 0L) : PcmSource {

    private var input: BufferedInputStream = openInput()
    private var bitstream: Bitstream = Bitstream(input)
    private val decoder = Decoder()
    private var pcmBytes: ByteArray = ByteArray(0)
    private var pcmOffset: Int = 0

    override val format: AudioFormat

    init {
        val probe = Bitstream(BufferedInputStream(FileInputStream(file)))
        val header = probe.readFrame() ?: throw IllegalStateException("无法解析 MP3 文件")
        val sampleRate = header.frequency().toFloat()
        // jlayer 的 Header 只提供声道模式，单声道模式之外都按立体声处理
        val channels = if (header.mode() == Header.SINGLE_CHANNEL) 1 else 2
        probe.close()
        format = AudioFormat(sampleRate, 16, channels, true, false)
        if (startMs > 0) {
            skipTo(startMs)
        }
    }

    private fun openInput(): BufferedInputStream =
        BufferedInputStream(FileInputStream(file), 64 * 1024)

    private fun reopen() {
        runCatching { bitstream.close() }
        runCatching { input.close() }
        input = openInput()
        bitstream = Bitstream(input)
        pcmBytes = ByteArray(0)
        pcmOffset = 0
    }

    override fun seekTo(frame: Long) {
        val ms = frame * 1000L / format.sampleRate.toLong()
        skipTo(ms)
    }

    private fun skipTo(ms: Long) {
        reopen()
        if (ms <= 0) return
        val targetFrames = ms * format.sampleRate / 1000L
        var frames = 0L
        // jlayer 必须真实解码跳过的帧：只读出帧头会留下空的解码状态，导致后续帧解出 0 字节被误判为播完而切歌
        while (frames < targetFrames) {
            val header = runCatching { bitstream.readFrame() }.getOrNull() ?: break
            runCatching { decoder.decodeFrame(header, bitstream) }
            frames += header.ms_per_frame().toLong().coerceAtLeast(0) * format.sampleRate.toLong() / 1000L
            bitstream.closeFrame()
        }
    }

    override fun read(buffer: ByteArray): Int {
        var written = 0
        while (written < buffer.size) {
            if (pcmOffset < pcmBytes.size) {
                val available = pcmBytes.size - pcmOffset
                val take = minOf(available, buffer.size - written)
                System.arraycopy(pcmBytes, pcmOffset, buffer, written, take)
                pcmOffset += take
                written += take
                continue
            }
            if (!decodeNextFrame()) break
        }
        return if (written == 0) -1 else written
    }

    private fun decodeNextFrame(): Boolean {
        val header: Header = runCatching { bitstream.readFrame() }.getOrNull() ?: return false
        val sample: SampleBuffer = runCatching {
            decoder.decodeFrame(header, bitstream) as SampleBuffer
        }.getOrNull() ?: run {
            bitstream.closeFrame()
            return true
        }
        bitstream.closeFrame()
        val length = sample.bufferLength
        val shorts = sample.buffer
        val bytes = ByteArray(length * 2)
        for (i in 0 until length) {
            val value = shorts[i].toInt()
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        pcmBytes = bytes
        pcmOffset = 0
        return bytes.isNotEmpty()
    }

    override fun close() {
        runCatching { bitstream.close() }
        runCatching { input.close() }
    }
}

/**
 * JCodec + JAAD 解码 M4A（AAC）：兼容普通 MP4 与分片 MP4（moof/mdat），按需逐帧解码。
 * 分片 MP4 无法被 JCodec 的 MP4Demuxer 直接读出样本，这里自行解析 tfhd/tfdt/trun 建立帧索引。
 */
class M4aSource(private val file: File, startMs: Long = 0L) : PcmSource {

    private data class FragFrame(val offset: Long, val size: Int, val timeMs: Long)

    private val config: ByteArray
    private val timescale: Long
    private val trackId: Int
    private val fragmented: Boolean
    private val fragFrames: List<FragFrame>
    private var fragPos = 0
    private var fragChannel: FileChannel? = null
    private var seqDemuxer: MP4Demuxer? = null
    private var seqChannel: FileChannel? = null
    private var seqTrack: MP4DemuxerTrack? = null
    private var decoder: AACDecoder

    private var pcm: ByteArray = ByteArray(0)
    private var pcmOffset = 0
    private var lastFrameTimeMs = 0L

    override val format: AudioFormat

    init {
        val metaChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
        val metaDemuxer = MP4Demuxer.createMP4Demuxer(FileChannelWrapper(metaChannel))
        val track = metaDemuxer.audioTracks.firstOrNull() as? AbstractMP4DemuxerTrack
            ?: error("M4A 文件中没有音轨")
        val cfgBuffer = track.meta.codecPrivate ?: error("无法读取 M4A 音频配置")
        config = ByteArray(cfgBuffer.remaining()).also { cfgBuffer.get(it) }
        timescale = track.timescale.coerceAtLeast(1L)
        trackId = track.no
        val sampleRate = track.meta.audioCodecMeta?.sampleRate?.takeIf { it > 0 } ?: 44100
        val channels = track.meta.audioCodecMeta?.channelCount?.takeIf { it > 0 } ?: 2
        format = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
        fragmented = hasFragmentBoxes(file) || track.frameCount <= 0L
        if (fragmented) {
            fragFrames = parseFragFrames(file, trackId, timescale)
            runCatching { metaDemuxer.close() }
            runCatching { metaChannel.close() }
            fragChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
        } else {
            fragFrames = emptyList()
            seqDemuxer = metaDemuxer
            seqChannel = metaChannel
            seqTrack = track as? MP4DemuxerTrack
                ?: error("无法解析 M4A 音轨")
        }
        decoder = AACDecoder(ByteBuffer.wrap(config))
        if (startMs > 0) {
            seekToMs(startMs)
        } else {
            // 预解码首帧，播放开始时声卡可以立刻拿到数据
            val first = decodeNextFrame()
            if (first != null) {
                pcm = first
                pcmOffset = 0
            }
        }
    }

    override fun seekTo(frame: Long) {
        seekToMs(frame * 1000L / format.sampleRate.toLong())
    }

    private fun seekToMs(ms: Long) {
        val target = ms.coerceAtLeast(0L)
        pcm = ByteArray(0)
        pcmOffset = 0
        lastFrameTimeMs = 0L
        if (fragmented) {
            fragPos = 0
        } else {
            closeSequential()
            val ch = FileChannel.open(file.toPath(), StandardOpenOption.READ)
            val demuxer = MP4Demuxer.createMP4Demuxer(FileChannelWrapper(ch))
            seqChannel = ch
            seqDemuxer = demuxer
            seqTrack = demuxer.audioTracks.firstOrNull() as? MP4DemuxerTrack
        }
        decoder = AACDecoder(ByteBuffer.wrap(config))
        if (target <= 0L) return
        while (true) {
            val bytes = decodeNextFrame() ?: break
            if (lastFrameTimeMs >= target) {
                pcm = bytes
                pcmOffset = 0
                break
            }
        }
    }

    override fun read(buffer: ByteArray): Int {
        var written = 0
        while (written < buffer.size) {
            if (pcmOffset < pcm.size) {
                val take = minOf(pcm.size - pcmOffset, buffer.size - written)
                System.arraycopy(pcm, pcmOffset, buffer, written, take)
                pcmOffset += take
                written += take
                continue
            }
            val next = decodeNextFrame() ?: break
            pcm = next
            pcmOffset = 0
        }
        return if (written == 0) -1 else written
    }

    private fun decodeNextFrame(): ByteArray? {
        while (true) {
            val encoded = nextEncodedFrame() ?: return null
            val decoded = runCatching {
                decoder.decodeFrame(encoded, ByteBuffer.allocate(16384))
            }.getOrNull() ?: continue
            val data = decoded.data ?: continue
            val bytes = ByteArray(data.remaining())
            data.get(bytes)
            if (bytes.isNotEmpty()) return bytes
        }
    }

    private fun nextEncodedFrame(): ByteBuffer? {
        if (fragmented) {
            if (fragPos >= fragFrames.size) return null
            val frame = fragFrames[fragPos++]
            lastFrameTimeMs = frame.timeMs
            val ch = fragChannel ?: return null
            val buffer = ByteBuffer.wrap(ByteArray(frame.size))
            var read = 0
            while (buffer.hasRemaining()) {
                val count = ch.read(buffer, frame.offset + read)
                if (count <= 0) break
                read += count
            }
            if (read <= 0) return null
            buffer.flip()
            return buffer
        }
        val track = seqTrack ?: return null
        val packet = runCatching { track.nextFrame() }.getOrNull() ?: return null
        lastFrameTimeMs = packet.pts * 1000L / packet.timescale.coerceAtLeast(1)
        return packet.data
    }

    private fun closeSequential() {
        runCatching { seqDemuxer?.close() }
        runCatching { seqChannel?.close() }
        seqDemuxer = null
        seqChannel = null
        seqTrack = null
    }

    override fun close() {
        runCatching { fragChannel?.close() }
        fragChannel = null
        closeSequential()
    }

    companion object {
        private fun readAt(channel: FileChannel, position: Long, length: Int): ByteBuffer {
            val buffer = ByteBuffer.allocate(length)
            var read = 0
            while (buffer.hasRemaining()) {
                val count = channel.read(buffer, position + read)
                if (count <= 0) break
                read += count
            }
            buffer.flip()
            return buffer
        }

        private fun hasFragmentBoxes(file: File): Boolean {
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val fileSize = channel.size()
                var pos = 0L
                while (pos + 8 <= fileSize) {
                    val head = readAt(channel, pos, 8)
                    if (head.remaining() < 8) break
                    var boxSize = head.int.toLong() and 0xFFFFFFFFL
                    val typeBytes = ByteArray(4)
                    head.get(typeBytes)
                    val type = String(typeBytes, Charsets.US_ASCII)
                    if (boxSize == 1L) {
                        val ext = readAt(channel, pos + 8, 8)
                        if (ext.remaining() < 8) break
                        boxSize = ext.long
                    } else if (boxSize == 0L) {
                        boxSize = fileSize - pos
                    }
                    if (type == "moof") return true
                    if (boxSize < 8 || pos + boxSize > fileSize) break
                    pos += boxSize
                }
            }
            return false
        }

        private fun parseFragFrames(file: File, trackId: Int, timescale: Long): List<FragFrame> {
            val frames = ArrayList<FragFrame>()
            FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
                val fileSize = channel.size()
                var pos = 0L
                var ticks = 0L
                while (pos + 8 <= fileSize) {
                    val head = readAt(channel, pos, 8)
                    if (head.remaining() < 8) break
                    var boxSize = head.int.toLong() and 0xFFFFFFFFL
                    val typeBytes = ByteArray(4)
                    head.get(typeBytes)
                    val type = String(typeBytes, Charsets.US_ASCII)
                    if (boxSize == 1L) {
                        val ext = readAt(channel, pos + 8, 8)
                        if (ext.remaining() < 8) break
                        boxSize = ext.long
                    } else if (boxSize == 0L) {
                        boxSize = fileSize - pos
                    }
                    if (boxSize < 8 || pos + boxSize > fileSize) break
                    if (type == "moof" && boxSize <= Int.MAX_VALUE) {
                        val box = readAt(channel, pos, boxSize.toInt())
                        ticks = parseMoof(box, pos, trackId, timescale, ticks, frames)
                    }
                    pos += boxSize
                }
            }
            return frames
        }

        private fun parseMoof(
            box: ByteBuffer,
            moofStart: Long,
            trackId: Int,
            timescale: Long,
            startTicks: Long,
            frames: MutableList<FragFrame>
        ): Long {
            box.position(8)
            var ticks = startTicks
            while (box.remaining() >= 8) {
                val childStart = box.position()
                val childSize = box.int.toLong() and 0xFFFFFFFFL
                val childTypeBytes = ByteArray(4)
                box.get(childTypeBytes)
                val childType = String(childTypeBytes, Charsets.US_ASCII)
                if (childSize < 8) break
                val childEnd = (childStart + childSize).toInt().coerceAtMost(box.limit())
                if (childType == "traf") {
                    var tfTrackId = -1
                    var defaultDuration = 0L
                    var defaultSize = 0L
                    var baseOffset = -1L
                    var tfdtTicks = -1L
                    var trunPos = -1
                    var p = box.position()
                    while (p + 8 <= childEnd) {
                        box.position(p)
                        val sStart = p
                        val sSize = box.int.toLong() and 0xFFFFFFFFL
                        val sTypeBytes = ByteArray(4)
                        box.get(sTypeBytes)
                        val sType = String(sTypeBytes, Charsets.US_ASCII)
                        if (sSize < 8) break
                        when (sType) {
                            "tfhd" -> {
                                val flags = box.int and 0xFFFFFF
                                tfTrackId = box.int
                                if (flags and 0x1 != 0) baseOffset = box.long
                                if (flags and 0x2 != 0) box.int
                                if (flags and 0x8 != 0) {
                                    defaultDuration = box.int.toLong() and 0xFFFFFFFFL
                                }
                                if (flags and 0x10 != 0) {
                                    defaultSize = box.int.toLong() and 0xFFFFFFFFL
                                }
                                if (flags and 0x20 != 0) box.int
                            }
                            "tfdt" -> {
                                val version = box.get().toInt() and 0xFF
                                box.get()
                                box.get()
                                box.get()
                                tfdtTicks = if (version == 1) {
                                    box.long
                                } else {
                                    box.int.toLong() and 0xFFFFFFFFL
                                }
                            }
                            "trun" -> trunPos = sStart
                        }
                        p = sStart + sSize.toInt()
                    }
                    if (trunPos >= 0 && tfTrackId == trackId) {
                        box.position(trunPos + 8)
                        box.get()
                        val flags = ((box.get().toInt() and 0xFF) shl 16) or
                            ((box.get().toInt() and 0xFF) shl 8) or
                            (box.get().toInt() and 0xFF)
                        val count = box.int
                        val dataOffset = if (flags and 0x1 != 0) box.int else 0
                        if (flags and 0x4 != 0) box.int
                        val base = if (baseOffset >= 0) baseOffset else moofStart
                        var curOffset = base + dataOffset
                        var curTicks = if (tfdtTicks >= 0) tfdtTicks else ticks
                        for (i in 0 until count) {
                            val duration = if (flags and 0x100 != 0) {
                                box.int.toLong() and 0xFFFFFFFFL
                            } else {
                                defaultDuration
                            }
                            val size = if (flags and 0x200 != 0) {
                                box.int.toLong() and 0xFFFFFFFFL
                            } else {
                                defaultSize
                            }
                            if (flags and 0x400 != 0) box.int
                            if (flags and 0x800 != 0) box.int
                            if (size > 0 && size <= Int.MAX_VALUE) {
                                frames += FragFrame(
                                    offset = curOffset,
                                    size = size.toInt(),
                                    timeMs = curTicks * 1000L / timescale
                                )
                            }
                            curOffset += size
                            curTicks += duration
                        }
                        ticks = curTicks
                    }
                }
                box.position(childEnd)
            }
            return ticks
        }
    }
}

/** 音频容器类型：按文件头魔数识别，避免扩展名与实际格式不符导致解码失败 */
private enum class AudioKind { MP3, M4A, SOUND }

private fun sniffAudioKind(file: File): AudioKind? {
    val head = ByteArray(16)
    val count = runCatching { FileInputStream(file).use { it.read(head) } }.getOrDefault(-1)
    if (count < 4) return null
    val ascii = { offset: Int, text: String ->
        offset + text.length <= count && text.indices.all { head[offset + it] == text[it].code.toByte() }
    }
    return when {
        ascii(0, "ID3") -> AudioKind.MP3
        // MPEG 帧同步：11 位全 1
        (head[0].toInt() and 0xFF) == 0xFF && (head[1].toInt() and 0xE0) == 0xE0 -> AudioKind.MP3
        ascii(4, "ftyp") -> AudioKind.M4A
        ascii(0, "fLaC") || ascii(0, "RIFF") || ascii(0, "FORM") -> AudioKind.SOUND
        else -> null
    }
}

private fun kindFromExtension(extension: String): AudioKind = when (extension) {
    "mp3" -> AudioKind.MP3
    "m4a", "mp4", "m4b" -> AudioKind.M4A
    else -> AudioKind.SOUND
}

private fun createPcmSource(kind: AudioKind, file: File, startMs: Long): PcmSource = when (kind) {
    AudioKind.MP3 -> Mp3Source(file, startMs)
    AudioKind.M4A -> M4aSource(file, startMs)
    AudioKind.SOUND -> {
        val format = runCatching {
            AudioSystem.getAudioFileFormat(file).format
        }.getOrNull()
        // FLAC 等容器没有 frameRate（返回 -1），用采样率换算，否则跳转帧会变成负数被当成从头播放
        val sampleRate = format?.sampleRate?.takeIf { it > 0f }
            ?: format?.frameRate?.takeIf { it > 0f }
            ?: 44100f
        val startFrame = (startMs * sampleRate / 1000f).toLong()
        StreamSource(file, startFrame)
    }
}

/** 根据文件头识别实际格式创建解码源；识别失败或打开失败时按扩展名兜底/重试其它解码器 */
fun openPcmSource(file: File, startMs: Long): PcmSource {
    val sniffed = sniffAudioKind(file)
    val extension = kindFromExtension(file.extension.lowercase())
    val kinds = listOfNotNull(sniffed, extension).distinct()
    var lastError: Throwable? = null
    for (kind in kinds) {
        runCatching { createPcmSource(kind, file, startMs) }
            .onSuccess { return it }
            .onFailure { lastError = it }
    }
    throw lastError ?: IllegalStateException("无法识别的音频格式")
}

/** 一次播放会话：在独立线程里解码并写入声卡，支持暂停 / 恢复 / 跳转 / 音量 */
class PlaybackEngine(
    private val song: Song,
    private val startPositionMs: Long,
    private val volumeProvider: () -> Float,
    private val onPosition: (Long) -> Unit,
    private val onEnded: () -> Unit,
    private val onError: (String) -> Unit,
    initialPaused: Boolean = false
) {
    @Volatile
    private var paused = initialPaused
    @Volatile
    private var released = false
    @Volatile
    private var seekRequestMs = -1L

    private val lineLock = Any()
    private var line: SourceDataLine? = null
    private var thread: Thread? = null

    fun start() {
        thread = Thread({ run() }, "mizu-audio").apply {
            isDaemon = true
            start()
        }
    }

    fun pause() {
        paused = true
        synchronized(lineLock) {
            runCatching { line?.stop() }
        }
    }

    fun resume() {
        paused = false
        synchronized(lineLock) {
            runCatching { line?.start() }
        }
    }

    fun seekTo(ms: Long) {
        seekRequestMs = ms.coerceAtLeast(0)
    }

    fun release() {
        released = true
        synchronized(lineLock) {
            runCatching {
                line?.flush()
                line?.stop()
                line?.close()
            }
        }
    }

    private fun run() {
        var source: PcmSource? = null
        var output: SourceDataLine? = null
        try {
            var position = startPositionMs.coerceAtLeast(0)
            var src = openPcmSource(song.file, position)
            source = src
            val format = src.format
            output = AudioSystem.getSourceDataLine(format)
            output.open(format, 1 shl 14)
            synchronized(lineLock) { line = output }
            output.start()
            val buffer = ByteArray(4096)
            val bytesPerMs = format.frameRate * format.frameSize / 1000.0
            var playedMs = position.toDouble()
            while (!released) {
                val seek = seekRequestMs
                if (seek >= 0) {
                    seekRequestMs = -1L
                    output.flush()
                    output.stop()
                    runCatching { src.close() }
                    src = openPcmSource(song.file, seek)
                    source = src
                    playedMs = seek.toDouble()
                    if (!paused) output.start()
                }
                if (paused) {
                    Thread.sleep(15)
                    continue
                }
                val read = src.read(buffer)
                if (read <= 0) break
                applyVolume(buffer, read, volumeProvider())
                var offset = 0
                while (offset < read && !released && !paused && seekRequestMs < 0) {
                    val written = output.write(buffer, offset, read - offset)
                    offset += written
                    playedMs += written / bytesPerMs
                    onPosition(playedMs.toLong())
                }
            }
            if (!released) {
                runCatching { output.drain() }
                onEnded()
            }
        } catch (e: Exception) {
            if (!released) onError(e.message ?: "播放失败")
        } finally {
            runCatching { source?.close() }
            runCatching {
                output?.stop()
                output?.close()
            }
        }
    }

    /** 16-bit 小端 PCM 音量缩放 */
    private fun applyVolume(buffer: ByteArray, length: Int, volume: Float) {
        if (volume >= 0.999f) return
        val gain = volume.coerceIn(0f, 1f)
        var i = 0
        while (i + 1 < length) {
            val sample = (buffer[i].toInt() and 0xFF) or (buffer[i + 1].toInt() shl 8)
            val scaled = (sample * gain).toInt().coerceIn(-32768, 32767)
            buffer[i] = (scaled and 0xFF).toByte()
            buffer[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
    }
}
