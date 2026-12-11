package com.rainw.saltui.data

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

    fun lineAt(positionMs: Long): String? {
        val index = indexAt(positionMs)
        return if (index >= 0) lines[index].text else null
    }
}

object LyricsParser {

    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

    fun parse(raw: String?, credit: String = "EMBEDDED"): Lyrics? {
        if (raw.isNullOrBlank()) return null
        val text = raw
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace("\uFEFF", "")

        data class Raw(val time: Long, val text: String)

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
            timed = true
            for (match in matches) {
                rawLines += Raw(timeOf(match), content)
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

        val grouped = LinkedHashMap<Long, MutableList<String>>()
        for (raw2 in rawLines.filter { it.time >= 0 }.sortedBy { it.time }) {
            grouped.getOrPut(raw2.time) { ArrayList() } += raw2.text
        }
        val lines = grouped.map { (time, texts) ->
            // 有的源把译文排在原文前面，同一时间点会出现「中文在前、日文/英文在后」，这里纠正回原文在前
            val ordered = if (texts.size > 1 && translationFirst(texts)) {
                texts.drop(1) + texts.first()
            } else {
                texts
            }
            LyricLine(
                timeMs = time,
                text = ordered.first(),
                translation = ordered.drop(1).takeIf { it.isNotEmpty() }?.joinToString(" ")
            )
        }
        if (lines.isEmpty()) return null
        return Lyrics(lines = lines, synced = true, credit = credit)
    }

    private val KANA = '\u3040'..'\u30FF'
    private val HAN = '\u4E00'..'\u9FFF'

    private fun isLatin(c: Char) = c in 'a'..'z' || c in 'A'..'Z'

    /**
     * 判断同一时间点上是否译文在前：
     * 首行是纯中文（不含假名、拉丁字母），而后面的行里有假名或成句的拉丁字母，说明首行是译文。
     */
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
