package com.rainw.saltui.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 网易云账号登录态：只保存网页登录拿到的 Cookie（MUSIC_U 等），本机存储 */
object NeteaseAccountStore {

    private const val PREFS = "netease_account"
    private const val KEY_COOKIE = "cookie"
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 网易云接口返回登录失效时置 true，UI 层据此自动退出登录 */
    var authExpired by mutableStateOf(false)
        private set

    fun cookie(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COOKIE, "")
            .orEmpty()
    }

    fun set(context: Context, cookie: String) {
        authExpired = false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_COOKIE, cookie)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    fun isLoggedIn(context: Context): Boolean {
        return cookie(context).contains("MUSIC_U=")
    }

    /** 标记登录态已失效；可从任意线程调用 */
    fun markExpired() {
        if (authExpired) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            authExpired = true
        } else {
            mainHandler.post { authExpired = true }
        }
    }

    fun consumeExpired() {
        authExpired = false
    }
}
