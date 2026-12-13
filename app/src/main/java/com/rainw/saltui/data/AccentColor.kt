package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 强调色：未自定义时值为 0，此时完全沿用 SaltUI 默认高亮色，
 * 保证默认状态下开关、进度条、侧栏选中标签等效果与原来一致。
 */
object AccentColor {

    private const val PREFS = "accent_color"
    private const val KEY = "color"

    /** 0 表示使用 SaltUI 默认 */
    var argb by mutableStateOf(0)
        private set

    val customized: Boolean get() = argb != 0

    fun init(context: Context) {
        argb = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY, 0)
    }

    /** 传 null 表示恢复默认 */
    fun set(context: Context, value: Int?) {
        argb = value ?: 0
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY, argb)
            .apply()
    }
}
