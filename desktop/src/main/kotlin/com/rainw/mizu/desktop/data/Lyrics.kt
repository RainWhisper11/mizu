package com.rainw.mizu.desktop.data

import java.io.File

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val translation: String? = null
)

data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val credit: String = "EMBEDDED"
) {
    fun indexAt(positionMs: Long): Int {
        if (!synced || lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var answer = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (lines[mid].timeMs <= positionMs) {
                answer = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return answer
    }
}

/** LRC 解析（与手机端保持一致的规则：支持一行多个时间标签、译文行、窄空格分隔） */
object LyricsParser {

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    private const val INLINE_SEPARATOR = '\u2009'

    fun parse(raw: String?, credit: String = "EMBEDDED"): Lyrics? {
        if (raw.isNullOrBlank()) return null
        val text = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\uFEFF", "")

        data class Raw(val time: Long, val text: String, val inlineTranslation: String? = null)

        val rawLines = ArrayList<Raw>()
        var timed = false
        for (line in text.lines()) {
            val matches = timeTag.findAll(line).toList()
            if (matches.isEmpty()) {
                val plain = line.trim()
                if (plain.isEmpty()) continue
                if (plain.startsWith("[") && plain.endsWith("]")) continue
                rawLines += Raw(-1, plain)
                continue
            }
            val content = line.substring(matches.last().range.last + 1).trim()
            if (content.isEmpty()) continue
            val at = content.indexOf(INLINE_SEPARATOR)
            val original = if (at >= 0) content.substring(0, at).trim() else content
            val translation = if (at >= 0) {
                content.substring(at + 1).trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }
            if (original.isEmpty()) continue
            timed = true
            for (match in matches) {
                rawLines += Raw(timeOf(match), original, translation)
            }
        }
        if (rawLines.isEmpty()) return null

        if (!timed) {
            return Lyrics(
                lines = rawLines.map { LyricLine(-1, it.text) },
                synced = false,
                credit = credit
            )
        }

        val grouped = LinkedHashMap<Long, MutableList<Raw>>()
        for (raw2 in rawLines.filter { it.time >= 0 }.sortedBy { it.time }) {
            grouped.getOrPut(raw2.time) { ArrayList() } += raw2
        }
        val lines = grouped.map { (time, items) ->
            val texts = items.map { it.text }
            val inline = items.firstNotNullOfOrNull { it.inlineTranslation }
            val ordered = if (inline == null && texts.size > 1 && translationFirst(texts)) {
                texts.drop(1) + texts.first()
            } else {
                texts
            }
            LyricLine(
                timeMs = time,
                text = ordered.first(),
                translation = inline ?: ordered.drop(1).takeIf { it.isNotEmpty() }?.joinToString(" ")
            )
        }
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, synced = true, credit = credit)
    }

    private val KANA = '\u3040'..'\u30FF'
    private val HAN = '\u4E00'..'\u9FFF'

    private fun isLatin(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    private fun translationFirst(texts: List<String>): Boolean {
        val first = texts.first()
        if (first.any { it in KANA }) return false
        if (!first.any { it in HAN }) return false
        if (first.any { isLatin(it) }) return false
        return texts.drop(1).any { line ->
            line.any { it in KANA } || run {
                val letters = line.count { isLatin(it) }
                val visible = line.count { !it.isWhitespace() }
                visible > 0 && letters >= visible * 0.6
            }
        }
    }

    private fun timeOf(match: MatchResult): Long {
        val minutes = match.groupValues[1].toLongOrNull() ?: 0
        val seconds = match.groupValues[2].toLongOrNull() ?: 0
        val fracRaw = match.groupValues[3]
        val millis = when (fracRaw.length) {
            0 -> 0L
            1 -> fracRaw.toLong() * 100
            2 -> fracRaw.toLong() * 10
            else -> fracRaw.take(3).toLong()
        }
        return minutes * 60_000 + seconds * 1_000 + millis
    }
}

/** 读取歌曲歌词：优先同目录同名 .lrc，其次音频标签内嵌歌词 */
object LyricsLoader {

    fun load(song: Song): Lyrics? {
        // 在线歌曲只有绑定了本地文件（或已有缓存音频）时 filePath 才非空，才值得从本地文件读歌词
        if (song.isOnline && song.filePath.isBlank()) return null
        // 对端本地歌曲在缓存文件就绪前 filePath 为空，此时直接返回，等 current 带上真实路径再重试
        if (song.filePath.isBlank()) return null
        val lrc = File(song.filePath.substringBeforeLast('.') + ".lrc")
        if (lrc.isFile) {
            runCatching {
                LyricsParser.parse(lrc.readText(Charsets.UTF_8))?.let { return it }
            }
            runCatching {
                LyricsParser.parse(lrc.readText(charset("GBK")))?.let { return it }
            }
        }
        val embedded = runCatching { TagReader.read(song.file)?.lyrics }.getOrNull()
        return LyricsParser.parse(embedded)
    }
}
