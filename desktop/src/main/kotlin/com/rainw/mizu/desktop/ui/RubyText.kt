
package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.FuriganaEngine
import com.rainw.mizu.desktop.data.FuriganaOverrides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** 读取一行歌词的假名标注（移植自安卓端 rememberFuriganaSpans）；手改标注后会自动重新取 */
@Composable
internal fun rememberFuriganaSpans(text: String): List<FuriganaEngine.Span>? {
    val overrideVersion = FuriganaOverrides.activeVersion
    val spans by produceState(
        initialValue = FuriganaEngine.peek(text),
        key1 = text,
        key2 = overrideVersion
    ) {
        value = withContext(Dispatchers.Default) { FuriganaEngine.spans(text) }
    }
    return spans
}

/**
 * 带假名标注的歌词文本（移植自安卓端 RubyText）。
 * 汉字词上方画出小号假名，读音来自离线 Kuromoji；没有假名行（中文歌词）或解析失败时就是普通文本。
 *
 * 折行时会先量一次换行位置，再把每个视觉行拆成独立的块渲染：
 * 每块上方都有同样的预留区，所以第一行和第二行的假名与原文距离完全一致。
 */
@Composable
fun RubyText(
    text: String,
    hasTranslation: Boolean,
    color: Color,
    fontSizeSp: Float,
    lineHeightSp: Float,
    rubySizeSp: Float,
    rubyGapDp: Float,
    rubyGapWrapDp: Float,
    rubyLineSpacingDp: Float,
    modifier: Modifier = Modifier
) {
    val list = rememberFuriganaSpans(text).orEmpty()
    // 日文歌词判定：含假名，或带译文的含汉字原文（针对整行只有汉字的日文歌）
    val japanese = isJapaneseLyric(text, hasTranslation)
    // 有译文才认为是日文歌词（中文歌一般没有译文），避免中文汉字被标假名
    val withRuby = hasTranslation && rubySizeSp > 0f && list.isNotEmpty()
    if (!withRuby) {
        // 不显示假名标注时也要按日文区域设置渲染，避免假名是日文字形而同行汉字落成中文字形
        Text(
            text = text,
            color = color,
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            style = SaltTheme.textStyles.main.asJapaneseLyric(japanese),
            modifier = modifier
        )
        return
    }

    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    // 实测字面高度：居中排版时字面可能比行高更高，预留区要把它算进去
    var fontHeightDp by remember(text) { mutableStateOf(0f) }
    // 折行后的每个视觉行的字符范围
    var ranges by remember(text) { mutableStateOf<List<IntRange>>(emptyList()) }

    val rubyHeight = rubySizeSp * 1.3f
    val rubyPx = with(density) { rubyHeight.dp.toPx() }
    val gapPx = with(density) { rubyGapDp.dp.toPx() }
    val overflowDp = max(fontHeightDp - lineHeightSp, 0f) / 2f
    val reserveDp = max(rubyHeight + rubyGapDp, 0f) + overflowDp
    val rubyLayouts = remember(list, rubySizeSp, color) {
        list.map { span ->
            measurer.measure(
                AnnotatedString(span.reading),
                // 假名固定按日文排版，汉字也走日文字体，避免同一行里中文字形和假名字形基线不一致
                TextStyle(
                    fontSize = rubySizeSp.sp,
                    color = color,
                    fontFamily = JapaneseLyricFontFamily,
                    localeList = LocaleList("ja-JP")
                )
            )
        }
    }
    // 日文歌词用日文字体渲染汉字，和假名的字形/度量保持一致
    val japaneseStyle = TextStyle(
        fontFamily = JapaneseLyricFontFamily,
        localeList = JapaneseLocale
    )

    if (ranges.isEmpty()) {
        // 单行（或还没量出换行）：整段渲染，顺带记录换行位置
        Box(modifier = modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(reserveDp.dp))
                Text(
                    text = text,
                    color = color,
                    fontSize = fontSizeSp.sp,
                    lineHeight = lineHeightSp.sp,
                    style = japaneseStyle,
                    modifier = Modifier.fillMaxWidth(),
                    onTextLayout = {
                        layout = it
                        val box = runCatching { it.getBoundingBox(0) }.getOrNull()
                        if (box != null && box.bottom > box.top) {
                            fontHeightDp = with(density) { (box.bottom - box.top).toDp().value }
                        }
                        if (it.lineCount > 1 && ranges.isEmpty()) {
                            ranges = (0 until it.lineCount).map { line ->
                                val start = it.getLineStart(line)
                                val end = (it.getLineEnd(line) - 1).coerceAtLeast(start)
                                start..end
                            }
                        }
                    }
                )
            }
            RubyCanvas(
                modifier = Modifier.matchParentSize(),
                layout = layout,
                list = list,
                rubyLayouts = rubyLayouts,
                offsetY = with(density) { reserveDp.dp.toPx() },
                range = 0 until text.length,
                rubyPx = rubyPx,
                gapPx = gapPx,
                paddingTopPx = 0f,
                contentOffset = 0
            )
        }
    } else {
        // 折行：逐行拆块，每块都有同样的预留区和间距，假名位置保持一致
        Column(modifier = modifier.fillMaxWidth()) {
            ranges.forEachIndexed { index, range ->
                var lineLayout by remember(text, index) { mutableStateOf<TextLayoutResult?>(null) }
                val lineText = text.substring(range.first, range.last + 1)
                // 折行后的视觉行可以单独调节假名间距；这一行没有假名时不预留空间，保持正常行距
                val lineGapDp = if (index == 0) rubyGapDp else rubyGapWrapDp
                val lineHasRuby = list.any { it.start >= range.first && it.end - 1 <= range.last }
                val lineReserveDp = if (lineHasRuby) max(rubyHeight + lineGapDp, 0f) + overflowDp else 0f
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(lineReserveDp.dp))
                        Text(
                            text = lineText,
                            color = color,
                            fontSize = fontSizeSp.sp,
                            lineHeight = lineHeightSp.sp,
                            style = japaneseStyle,
                            modifier = Modifier.fillMaxWidth(),
                            onTextLayout = { lineLayout = it }
                        )
                    }
                    RubyCanvas(
                        modifier = Modifier.matchParentSize(),
                        layout = lineLayout,
                        list = list,
                        rubyLayouts = rubyLayouts,
                        offsetY = with(density) { lineReserveDp.dp.toPx() },
                        range = range,
                        rubyPx = rubyPx,
                        gapPx = with(density) { lineGapDp.dp.toPx() },
                        paddingTopPx = 0f,
                        contentOffset = range.first
                    )
                }
                if (index != ranges.lastIndex && rubyLineSpacingDp > 0f) {
                    Spacer(modifier = Modifier.height(rubyLineSpacingDp.dp))
                }
            }
        }
    }
}

/** 在一段文字（可以是整行，也可以是折行后的单个视觉行）上画出假名 */
@Composable
private fun RubyCanvas(
    modifier: Modifier,
    layout: TextLayoutResult?,
    list: List<FuriganaEngine.Span>,
    rubyLayouts: List<TextLayoutResult>,
    offsetY: Float,
    range: IntRange,
    rubyPx: Float,
    gapPx: Float,
    paddingTopPx: Float,
    contentOffset: Int
) {
    Canvas(modifier = modifier) {
        val result = layout ?: return@Canvas
        val textLength = result.layoutInput.text.length
        if (textLength == 0) return@Canvas

        class Placement(val ruby: TextLayoutResult, var x: Float, val y: Float) {
            val width: Float = ruby.size.width.toFloat()
        }

        val placements = mutableListOf<Placement>()
        list.forEachIndexed { index, span ->
            // 只处理完全落在本行内的标注，跨行的词不标，避免假名被摊到两行中间
            if (span.start < range.first || span.end - 1 > range.last) return@forEachIndexed
            val start = span.start - contentOffset
            val end = span.end - contentOffset
            if (start < 0 || end > textLength) return@forEachIndexed
            val ruby = rubyLayouts[index]
            var left = Float.MAX_VALUE
            var right = -Float.MAX_VALUE
            for (i in start until min(end, textLength)) {
                val box = runCatching { result.getBoundingBox(i) }.getOrNull() ?: continue
                left = min(left, box.left)
                right = max(right, box.right)
            }
            if (left > right) return@forEachIndexed
            // 纵向锚点统一用行框位置，不用单个字的墨迹框：
            // 汉字和假名的墨迹上下边界不同，按字取框会让不同行的假名高低不一
            val lineIndex = result.getLineForOffset(start.coerceIn(0, textLength - 1))
            val y = max(offsetY + result.getLineTop(lineIndex) - rubyPx - gapPx, paddingTopPx)
            placements.add(
                Placement(ruby = ruby, x = (left + right) / 2f - ruby.size.width / 2f, y = y)
            )
        }

        // 假名比汉字多很多时（如「八百万」三个字七个假名），居中对齐会和相邻假名重叠：
        // 此时把互相压住的假名各向外推开一半，极端情况允许超出汉字范围
        if (placements.size > 1) {
            val pad = 1f * density
            repeat(4) {
                for (i in 0 until placements.size - 1) {
                    val a = placements[i]
                    val b = placements[i + 1]
                    val overlap = (a.x + a.width + pad) - b.x
                    if (overlap > 0f) {
                        a.x -= overlap / 2f
                        b.x += overlap / 2f
                    }
                }
            }
            // 对称推开后若还压着（左侧被边界挡住或链条太长），优先让左边那个继续往左让
            repeat(2) {
                for (i in 0 until placements.size - 1) {
                    val a = placements[i]
                    val b = placements[i + 1]
                    val overlap = (a.x + a.width + pad) - b.x
                    if (overlap > 0f) {
                        val moveLeft = min(overlap, max(a.x, 0f))
                        a.x -= moveLeft
                        val remain = overlap - moveLeft
                        if (remain > 0f) b.x += remain
                    }
                }
            }
            placements.forEach {
                it.x = it.x.coerceIn(0f, (size.width - it.width).coerceAtLeast(0f))
            }
        }

        placements.forEach { drawText(textLayoutResult = it.ruby, topLeft = Offset(it.x, it.y)) }
    }
}
