package com.rainw.saltui.data

import android.content.Context

/** 网易云账号登录态：只保存网页登录拿到的 Cookie（MUSIC_U 等），本机存储 */
object NeteaseAccountStore {

    private const val PREFS = "netease_account"
    private const val KEY_COOKIE = "cookie"

    fun cookie(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_COOKIE, "")
            .orEmpty()
    }

    fun set(context: Context, cookie: String) {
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
}
