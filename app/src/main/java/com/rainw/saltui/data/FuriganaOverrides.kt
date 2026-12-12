package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * 用户手改的振假名。
 * 编辑时写成「漢字<かんじ>」，保存后按歌曲永久存一份；
 * 播放这首歌时优先用它，不再走离线分词。
 */
object FuriganaOverrides {

    private const val PREFS = "furigana_overrides"

    /** 保存 / 清除后自增，渲染层据此重新取标注 */
    var version by mutableStateOf(0)
        private set

    /** 当前播放歌曲的自定义标注：原文行 → 标注区间 */
    var active: Map<String, List<FuriganaEngine.Span>> = emptyMap()
        private set

    fun setActive(map: Map<String, List<FuriganaEngine.Span>>) {
        active = map
        version++
    }

    /** 渲染层用：这一行有没有自定义标注 */
    fun custom(line: String): List<FuriganaEngine.Span>? =
        if (active.isEmpty()) null else active[line]

    fun saved(context: Context, songKey: String): String? =
        prefs(context).getString(songKey, null)

    fun save(context: Context, songKey: String, marked: String) {
        prefs(context).edit().putString(songKey, marked).apply()
        version++
    }

    fun clear(context: Context, songKey: String) {
        prefs(context).edit().remove(songKey).apply()
        version++
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ==================== 标注文本的读写 ====================

    /** 一行「漢字<かんじ>」→（去掉标注的原文, 标注区间） */
    fun decodeLine(marked: String): Pair<String, List<FuriganaEngine.Span>> {
        val base = StringBuilder()
        val spans = ArrayList<FuriganaEngine.Span>()
        var i = 0
        while (i < marked.length) {
            val c = marked[i]
            if (c == '<') {
                val close = marked.indexOf('>', i + 1)
                if (close > i + 1) {
                    val reading = toHiragana(marked.substring(i + 1, close).trim())
                    // 往前找紧挨着的汉字（中间允许有空格）
                    var end = base.length
                    while (end > 0 && base[end - 1] == ' ') end--
                    var start = end
                    while (start > 0 && isKanji(base[start - 1])) start--
                    if (reading.isNotEmpty() && start < end) {
                        spans += FuriganaEngine.Span(start, end, reading)
                        i = close + 1
                        continue
                    }
                }
            }
            base.append(c)
            i++
        }
        return base.toString() to spans
    }

    /** 原文 + 标注区间 → 「漢字<かんじ>」 */
    fun encodeLine(text: String, spans: List<FuriganaEngine.Span>): String {
        if (spans.isEmpty()) return text
        val out = StringBuilder(text)
        // 从后往前插，前面插入过就不会影响后面的位置
        for (span in spans.sortedByDescending { it.start }) {
            if (span.start < 0 || span.end > text.length || span.start >= span.end) continue
            if (span.reading.isBlank()) continue
            if (!text.substring(span.start, span.end).any { isKanji(it) }) continue
            out.insert(span.end, "<${span.reading}>")
        }
        return out.toString()
    }

    /** 整份歌词 → 带时间轴的标注文本（译文行不标注） */
    fun toLrc(lyrics: Lyrics, spansOf: (LyricLine) -> List<FuriganaEngine.Span>): String {
        val out = StringBuilder()
        for (line in lyrics.lines) {
            val body = encodeLine(line.text, spansOf(line))
            if (line.timeMs < 0) {
                out.append(body).append('\n')
                continue
            }
            val stamp = stamp(line.timeMs)
            out.append(stamp).append(body).append('\n')
            val translation = line.translation
            if (!translation.isNullOrBlank()) out.append(stamp).append(translation).append('\n')
        }
        return out.toString()
    }

    /** 标注文本 →（标准 LRC 文本, 每行原文对应的标注） */
    fun decode(marked: String): Pair<String, Map<String, List<FuriganaEngine.Span>>> {
        val out = StringBuilder()
        val spans = HashMap<String, List<FuriganaEngine.Span>>()
        for (raw in marked.replace("\r\n", "\n").split('\n')) {
            // 行首可能有多个时间戳，原样保留
            var i = 0
            while (i < raw.length && raw[i] == '[') {
                val close = raw.indexOf(']', i)
                if (close < 0) break
                i = close + 1
            }
            val stampPart = raw.substring(0, i)
            val (base, list) = decodeLine(raw.substring(i).trim())
            out.append(stampPart).append(base).append('\n')
            if (list.isNotEmpty()) spans[base] = list
        }
        return out.toString() to spans
    }

    private fun stamp(ms: Long): String = String.format(
        Locale.US,
        "[%02d:%02d.%02d]",
        ms / 60_000,
        (ms % 60_000) / 1_000,
        (ms % 1_000) / 10
    )

    private fun isKanji(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF

    private fun toHiragana(text: String): String = buildString(text.length) {
        for (c in text) {
            append(if (c in '\u30A1'..'\u30F6') (c - 0x60) else c)
        }
    }
}
