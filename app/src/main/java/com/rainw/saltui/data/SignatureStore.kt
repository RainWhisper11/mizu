package com.rainw.saltui.data

import android.content.Context

/** 侧栏签名：显示在构建号上方的一行自定义文字 */
object SignatureStore {
    private const val PREFS = "signature"
    private const val KEY = "text"

    fun get(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "")
            .orEmpty()

    fun set(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, value)
            .apply()
    }
}
