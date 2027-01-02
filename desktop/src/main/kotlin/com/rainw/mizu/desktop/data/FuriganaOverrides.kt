package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.Locale

/**
 * 用户手改的振假名（移植自安卓端 FuriganaOverrides）。
 * 编辑时写成「漢字<かんじ>」，保存后按歌曲永久存一份；
 * 播放这首歌时优先用它，不再走离线分词。
 */
object FuriganaOverrides {

    /** 覆盖内容（保存 / 清除 / 互联同步）变化时自增：App 据此刷新当前歌词，不要在本机切换歌曲标注时改动它 */
    var version by mutableStateOf(0)
        private set

    /** 当前歌曲生效标注切换（setActive）时自增：仅渲染层据此重新取标注，不能触发歌词重载 */
    var activeVersion by mutableStateOf(0)
        private set

    /** 当前播放歌曲的自定义标注：原文行 → 标注区间 */
    var active: Map<String, List<FuriganaEngine.Span>> = emptyMap()
        private set

    /** 本机覆盖内容变化时回调（互联同步用） */
    var onChange: (() -> Unit)? = null

    private val lock = Any()
    private var loaded = false
    private val store = HashMap<String, String>()
    private val times = HashMap<String, Long>()

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val file = AppPaths.furiganaOverridesFile
            if (!file.isFile) return
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = obj.opt(key)
                when (raw) {
                    is JSONObject -> {
                        val text = raw.optString("text")
                        if (text.isNotEmpty()) {
                            store[key] = text
                            times[key] = raw.optLong("ts", 0L)
                        }
                    }
                    is String -> if (raw.isNotEmpty()) store[key] = raw
                }
            }
        }
    }

    private fun persist() {
        runCatching {
            val obj = JSONObject()
            for ((key, value) in store) {
                obj.put(key, JSONObject().put("text", value).put("ts", times[key] ?: 0L))
            }
            val file = AppPaths.furiganaOverridesFile
            file.parentFile?.mkdirs()
            file.writeText(obj.toString(), Charsets.UTF_8)
        }
    }

    /** 导出全部覆盖供互联同步：{key: {text, ts}} */
    fun exportForSync(): JSONObject = synchronized(lock) {
        ensureLoaded()
        JSONObject().also { obj ->
            for ((key, value) in store) {
                obj.put(key, JSONObject().put("text", value).put("ts", times[key] ?: 0L))
            }
        }
    }

    /** 合并互联同步过来的覆盖：同 key 取时间戳更新的一份 */
    fun mergeFromSync(obj: JSONObject) {
        var changed = false
        synchronized(lock) {
            ensureLoaded()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val raw = obj.opt(key) ?: continue
                val text: String
                val ts: Long
                if (raw is JSONObject) {
                    text = raw.optString("text")
                    ts = raw.optLong("ts", 0L)
                } else {
                    text = raw.toString()
                    ts = 0L
                }
                if (text.isEmpty()) continue
                val oldTs = times[key] ?: -1L
                if (store[key] != text && ts >= oldTs) {
                    store[key] = text
                    times[key] = ts
                    changed = true
                }
            }
            if (changed) persist()
        }
        if (changed) version++
    }

    fun setActive(map: Map<String, List<FuriganaEngine.Span>>) {
        active = map
        // 注意：这里只递增 activeVersion，不能递增 version，
        // 否则 App 的 LaunchedEffect(version) -> refreshLyrics -> setActive 会形成死循环
        activeVersion++
    }

    /** 渲染层用：这一行有没有自定义标注 */
    fun custom(line: String): List<FuriganaEngine.Span>? =
        if (active.isEmpty()) null else active[line]

    fun saved(songKey: String): String? = synchronized(lock) {
        ensureLoaded()
        store[songKey]
    }

    fun save(songKey: String, marked: String) {
        synchronized(lock) {
            ensureLoaded()
            store[songKey] = marked
            times[songKey] = System.currentTimeMillis()
            persist()
        }
        version++
        onChange?.invoke()
    }

    fun clear(songKey: String) {
        synchronized(lock) {
            ensureLoaded()
            store.remove(songKey)
            times.remove(songKey)
            persist()
        }
        version++
        onChange?.invoke()
    }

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
