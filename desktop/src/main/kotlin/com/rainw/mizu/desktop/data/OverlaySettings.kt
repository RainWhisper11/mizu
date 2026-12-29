package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject

/** 顶部进度条外观，与手机端一致，长期保存在 progress_bar.json */
data class ProgressBarStyle(
    val enabled: Boolean = false,
    /** 进度条区域总高度（dp）：负值表示整条向上移动 */
    val barHeightDp: Float = 8f,
    /** 进度线条粗细（dp） */
    val lineHeightDp: Float = 3f,
    /** 线条末尾是否做圆角 */
    val roundedEnd: Boolean = true,
    /** 线条颜色，0 表示跟随主题高亮色 */
    val colorArgb: Int = 0,
    /** 线条透明度（0..1） */
    val alpha: Float = 1f
)

/** 顶部进度条设置的状态持有者，改动立即落盘 */
class ProgressBarSettings {
    var style by mutableStateOf(read())
        private set

    fun update(block: (ProgressBarStyle) -> ProgressBarStyle) {
        val next = block(style)
        style = next
        runCatching {
            val json = JSONObject()
                .put("enabled", next.enabled)
                .put("barHeightDp", next.barHeightDp.toDouble())
                .put("lineHeightDp", next.lineHeightDp.toDouble())
                .put("roundedEnd", next.roundedEnd)
                .put("colorArgb", next.colorArgb)
                .put("alpha", next.alpha.toDouble())
            AppPaths.progressBarFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    private fun read(): ProgressBarStyle {
        val fallback = ProgressBarStyle()
        return runCatching {
            if (!AppPaths.progressBarFile.isFile) return fallback
            val json = JSONObject(AppPaths.progressBarFile.readText(Charsets.UTF_8))
            ProgressBarStyle(
                enabled = json.optBoolean("enabled", fallback.enabled),
                barHeightDp = json.optDouble("barHeightDp", fallback.barHeightDp.toDouble()).toFloat(),
                lineHeightDp = json.optDouble("lineHeightDp", fallback.lineHeightDp.toDouble()).toFloat(),
                roundedEnd = json.optBoolean("roundedEnd", fallback.roundedEnd),
                colorArgb = json.optInt("colorArgb", fallback.colorArgb),
                alpha = json.optDouble("alpha", fallback.alpha.toDouble()).toFloat()
            )
        }.getOrDefault(fallback)
    }
}

/** 悬浮窗歌词外观，与手机端一致，长期保存在 lyric_overlay.json */
data class LyricOverlayStyle(
    val enabled: Boolean = true,
    /** 原文 / 译文字号（sp） */
    val originalSizeSp: Float = 9.4f,
    val translationSizeSp: Float = 7.5f,
    /** 原文与译文之间的间距（dp） */
    val lineGapDp: Float = 0f,
    /** 原文是英文时的译文间距（dp）：英文行高比日文矮，间距要单独收一点 */
    val lineGapEnDp: Float = -1.5f,
    /** 在自动算出的淡出距离上叠加的偏移（dp），可为负 */
    val fadeOffsetDp: Float = -6f,
    /** 是否靠左对齐；关闭时为居中 */
    val alignLeft: Boolean = false,
    /** 相对偏移（-1..1），0 表示保持默认锚点（居中或靠左），不会产生位移 */
    val xOffset: Float = 0f,
    /** 相对屏幕的纵向位置（0..1） */
    val yFraction: Float = 0.001f,
    /** 原文与译文共用的色号，0 表示跟随主题高亮色 */
    val colorArgb: Int = 0xFF0088FF.toInt(),
    /** 原文 / 译文共用的透明度（0..1） */
    val alpha: Float = 1f,
    /** 关闭切行动画：直接硬切，并忽略提前过渡值 */
    val hardCut: Boolean = false
)

/** 悬浮窗歌词设置的状态持有者，改动立即落盘 */
class LyricOverlaySettings {
    var style by mutableStateOf(read())
        private set

    fun update(block: (LyricOverlayStyle) -> LyricOverlayStyle) {
        val next = block(style)
        style = next
        runCatching {
            val json = JSONObject()
                .put("enabled", next.enabled)
                .put("originalSizeSp", next.originalSizeSp.toDouble())
                .put("translationSizeSp", next.translationSizeSp.toDouble())
                .put("lineGapDp", next.lineGapDp.toDouble())
                .put("lineGapEnDp", next.lineGapEnDp.toDouble())
                .put("fadeOffsetDp", next.fadeOffsetDp.toDouble())
                .put("alignLeft", next.alignLeft)
                .put("xOffset", next.xOffset.toDouble())
                .put("yFraction", next.yFraction.toDouble())
                .put("colorArgb", next.colorArgb)
                .put("alpha", next.alpha.toDouble())
                .put("hardCut", next.hardCut)
            AppPaths.lyricOverlayFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    private fun read(): LyricOverlayStyle {
        val fallback = LyricOverlayStyle()
        return runCatching {
            if (!AppPaths.lyricOverlayFile.isFile) return fallback
            val json = JSONObject(AppPaths.lyricOverlayFile.readText(Charsets.UTF_8))
            LyricOverlayStyle(
                enabled = json.optBoolean("enabled", fallback.enabled),
                originalSizeSp = json.optDouble("originalSizeSp", fallback.originalSizeSp.toDouble()).toFloat(),
                translationSizeSp = json.optDouble("translationSizeSp", fallback.translationSizeSp.toDouble()).toFloat(),
                lineGapDp = json.optDouble("lineGapDp", fallback.lineGapDp.toDouble()).toFloat(),
                lineGapEnDp = json.optDouble("lineGapEnDp", fallback.lineGapEnDp.toDouble()).toFloat(),
                fadeOffsetDp = json.optDouble("fadeOffsetDp", fallback.fadeOffsetDp.toDouble()).toFloat(),
                alignLeft = json.optBoolean("alignLeft", fallback.alignLeft),
                xOffset = json.optDouble("xOffset", fallback.xOffset.toDouble()).toFloat(),
                yFraction = json.optDouble("yFraction", fallback.yFraction.toDouble()).toFloat(),
                colorArgb = json.optInt("colorArgb", fallback.colorArgb),
                alpha = json.optDouble("alpha", fallback.alpha.toDouble()).toFloat(),
                hardCut = json.optBoolean("hardCut", fallback.hardCut)
            )
        }.getOrDefault(fallback)
    }
}
