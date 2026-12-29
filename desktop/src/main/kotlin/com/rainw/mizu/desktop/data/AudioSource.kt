package com.rainw.mizu.desktop.data

import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.Header
import javazoom.jl.decoder.SampleBuffer
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/** 统一的 PCM 音频源：WAV / AIFF / FLAC 走 javax.sound，MP3 走 jlayer */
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

/** 根据文件扩展名创建解码源 */
fun openPcmSource(file: File, startMs: Long): PcmSource {
    val extension = file.extension.lowercase()
    return if (extension == "mp3") {
        Mp3Source(file, startMs)
    } else {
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
