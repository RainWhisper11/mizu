package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** 顶部进度条外观，长期保存在 SharedPreferences */
data class ProgressBarStyle(
    val enabled: Boolean = false,
    /** 进度条区域总高度（dp）：消失时收窄到这个高度的 0 */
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
class ProgressBarSettings(context: Context) {

    private val prefs = context.getSharedPreferences("progress_bar", Context.MODE_PRIVATE)

    var style by mutableStateOf(read())
        private set

    fun update(block: (ProgressBarStyle) -> ProgressBarStyle) {
        val next = block(style)
        style = next
        prefs.edit()
            .putBoolean(KEY_ENABLED, next.enabled)
            .putFloat(KEY_BAR_HEIGHT, next.barHeightDp)
            .putFloat(KEY_LINE_HEIGHT, next.lineHeightDp)
            .putBoolean(KEY_ROUNDED, next.roundedEnd)
            .putInt(KEY_COLOR, next.colorArgb)
            .putFloat(KEY_ALPHA, next.alpha)
            .apply()
    }

    private fun read() = ProgressBarStyle(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        barHeightDp = prefs.getFloat(KEY_BAR_HEIGHT, 8f),
        lineHeightDp = prefs.getFloat(KEY_LINE_HEIGHT, 3f),
        roundedEnd = prefs.getBoolean(KEY_ROUNDED, true),
        colorArgb = prefs.getInt(KEY_COLOR, 0),
        alpha = prefs.getFloat(KEY_ALPHA, 1f)
    )

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_BAR_HEIGHT = "bar_height"
        const val KEY_LINE_HEIGHT = "line_height"
        const val KEY_ROUNDED = "rounded"
        const val KEY_COLOR = "color"
        const val KEY_ALPHA = "alpha"
    }
}

@Composable
fun rememberProgressBarSettings(): ProgressBarSettings {
    val context = LocalContext.current
    return remember { ProgressBarSettings(context.applicationContext) }
}
