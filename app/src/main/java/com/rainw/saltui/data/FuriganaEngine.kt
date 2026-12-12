package com.rainw.saltui.data

import android.util.LruCache
import com.atilika.kuromoji.ipadic.Tokenizer

/**
 * 离线假名标注：用 Kuromoji + IPADIC 做形态素分析，取每个词的读音。
 * 词典只在第一次遇到日文歌词时初始化，初始化失败就静默退回「不标注」。
 */
object FuriganaEngine {

    /** 一行歌词里的一段假名标注：base 文本的 [start, end) 区间对应读音 reading（平假名） */
    data class Span(val start: Int, val end: Int, val reading: String)

    private val cache = object : LruCache<String, List<Span>>(256) {
        override fun sizeOf(key: String, value: List<Span>): Int = 1
    }

    private var tokenizer: Tokenizer? = null
    private var initFailed = false
    private val initLock = Any()

    /** 已经解析过的行直接返回，供 Composable 首帧使用，避免闪一下再出现假名 */
    fun peek(text: String): List<Span>? = FuriganaOverrides.custom(text) ?: cache.get(text)

    fun hasKanji(text: String): Boolean = text.any { isKanji(it) }

    /** 含有平假名/片假名：用来区分日文与中文歌词，纯汉字的中文行不标注 */
    fun hasKana(text: String): Boolean = text.any { it in '\u3040'..'\u30FF' }

    private fun isKanji(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF

    /** 阻塞调用，必须放到后台线程；结果会缓存 */
    fun spans(text: String): List<Span> {
        // 用户手改过的标注优先，改过之后不再走分词
        FuriganaOverrides.custom(text)?.let { return it }
        if (text.isEmpty() || !hasKanji(text)) return emptyList()
        cache.get(text)?.let { return it }
        val engine = engineOrNull() ?: return emptyList()
        val spans = runCatching {
            val result = ArrayList<Span>()
            var offset = 0
            for (token in engine.tokenize(text)) {
                val surface = token.surface ?: ""
                val reading = token.reading
                // 只给含汉字的词标假名；未知词没有读音，宁可不标也不瞎猜
                if (surface.isNotEmpty() && hasKanji(surface) && !reading.isNullOrBlank() && reading != "*") {
                    val hiragana = katakanaToHiragana(reading)
                    val parts = splitToken(surface, hiragana)
                    if (parts != null) {
                        for (part in parts) {
                            result.add(
                                Span(offset + part.start, offset + part.end, part.reading)
                            )
                        }
                    } else {
                        result.add(Span(offset, offset + surface.length, hiragana))
                    }
                }
                offset += surface.length
            }
            result
        }.getOrElse { emptyList() }
        cache.put(text, spans)
        return spans
    }

    private class Part(val start: Int, val end: Int, val reading: String)

    private class Run(val start: Int, val end: Int, val kanji: Boolean)

    /**
     * 按汉字/假名把词切成若干段，分别标注读音，假名部分本身不标。
     * 例：逃げ出（にげだ）→「逃」にげ、「出」だ；笑う（わらう）→「笑」わら；
     * 立ち止まる（たちどまる）→「立ち止」たちど。
     * 读音和词面无法对齐时返回 null，交给调用方整词标注。
     */
    private fun splitToken(surface: String, hiragana: String): List<Part>? {
        val runs = ArrayList<Run>()
        var i = 0
        while (i < surface.length) {
            val kanji = isKanji(surface[i])
            var j = i + 1
            while (j < surface.length && isKanji(surface[j]) == kanji) j++
            runs.add(Run(i, j, kanji))
            i = j
        }
        val parts = ArrayList<Part>()
        var r = 0
        for ((index, run) in runs.withIndex()) {
            if (run.kanji) {
                val next = runs.getOrNull(index + 1)
                if (next == null) {
                    if (r >= hiragana.length) return null
                    parts.add(Part(run.start, run.end, hiragana.substring(r)))
                    r = hiragana.length
                } else {
                    val kana = katakanaToHiragana(surface.substring(next.start, next.end))
                    val at = hiragana.indexOf(kana, r)
                    if (at <= r) return null
                    parts.add(Part(run.start, run.end, hiragana.substring(r, at)))
                    // 后面那段假名留给下一轮自己消耗，这里只推进到它的起点
                    r = at
                }
            } else {
                val kana = katakanaToHiragana(surface.substring(run.start, run.end))
                if (!hiragana.startsWith(kana, r)) return null
                r += kana.length
            }
        }
        return parts.ifEmpty { null }
    }

    private fun engineOrNull(): Tokenizer? {
        tokenizer?.let { return it }
        synchronized(initLock) {
            tokenizer?.let { return it }
            if (initFailed) return null
            return runCatching { Tokenizer.Builder().build() }
                .onFailure { initFailed = true }
                .getOrNull()
                ?.also { tokenizer = it }
        }
    }

    private fun katakanaToHiragana(text: String): String = buildString(text.length) {
        for (c in text) {
            append(if (c in '\u30A1'..'\u30F6') (c - 0x60) else c)
        }
    }
}
