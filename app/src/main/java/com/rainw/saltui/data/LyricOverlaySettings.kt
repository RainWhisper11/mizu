package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** 悬浮窗歌词外观，长期保存在 SharedPreferences */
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

/** 悬浮窗设置的状态持有者，改动立即落盘 */
class LyricOverlaySettings(context: Context) {

    private val prefs = context.getSharedPreferences("lyric_overlay", Context.MODE_PRIVATE)

    var style by mutableStateOf(read())
        private set

    fun update(block: (LyricOverlayStyle) -> LyricOverlayStyle) {
        val next = block(style)
        style = next
        prefs.edit()
            .putBoolean(KEY_ENABLED, next.enabled)
            .putFloat(KEY_ORIGINAL_SIZE, next.originalSizeSp)
            .putFloat(KEY_TRANSLATION_SIZE, next.translationSizeSp)
            .putFloat(KEY_LINE_GAP, next.lineGapDp)
            .putFloat(KEY_LINE_GAP_EN, next.lineGapEnDp)
            .putFloat(KEY_FADE_OFFSET, next.fadeOffsetDp)
            .putBoolean(KEY_ALIGN_LEFT, next.alignLeft)
            .putFloat(KEY_X_OFFSET, next.xOffset)
            .putFloat(KEY_Y, next.yFraction)
            .putInt(KEY_COLOR, next.colorArgb)
            .putFloat(KEY_ALPHA, next.alpha)
            .putBoolean(KEY_HARD_CUT, next.hardCut)
            .apply()
    }

    private fun read() = LyricOverlayStyle(
        enabled = prefs.getBoolean(KEY_ENABLED, true),
        originalSizeSp = prefs.getFloat(KEY_ORIGINAL_SIZE, 9.4f),
        translationSizeSp = prefs.getFloat(KEY_TRANSLATION_SIZE, 7.5f),
        lineGapDp = prefs.getFloat(KEY_LINE_GAP, 0f),
        lineGapEnDp = prefs.getFloat(KEY_LINE_GAP_EN, -1.5f),
        fadeOffsetDp = prefs.getFloat(KEY_FADE_OFFSET, -6f),
        alignLeft = prefs.getBoolean(KEY_ALIGN_LEFT, false),
        xOffset = prefs.getFloat(KEY_X_OFFSET, 0f),
        yFraction = prefs.getFloat(KEY_Y, 0.001f),
        colorArgb = prefs.getInt(KEY_COLOR, 0xFF0088FF.toInt()),
        alpha = prefs.getFloat(KEY_ALPHA, 1f),
        hardCut = prefs.getBoolean(KEY_HARD_CUT, false)
    )

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_ORIGINAL_SIZE = "original_size"
        const val KEY_TRANSLATION_SIZE = "translation_size"
        const val KEY_LINE_GAP = "line_gap"
        const val KEY_LINE_GAP_EN = "line_gap_en"
        const val KEY_FADE_OFFSET = "fade_offset"
        const val KEY_ALIGN_LEFT = "align_left"
        const val KEY_X_OFFSET = "x_offset"
        const val KEY_Y = "y_fraction"
        const val KEY_COLOR = "color"
        const val KEY_ALPHA = "alpha"
        const val KEY_HARD_CUT = "hard_cut"
    }
}

@Composable
fun rememberLyricOverlaySettings(): LyricOverlaySettings {
    val context = LocalContext.current
    return remember { LyricOverlaySettings(context.applicationContext) }
}
