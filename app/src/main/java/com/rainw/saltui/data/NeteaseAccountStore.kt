package com.rainw.saltui.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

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

/**
 * 网易云登录态的统一清理入口：
 * 手动退出登录与检测到登录失效都走这里，保证 Cookie、WebView 缓存和歌单缓存一起清掉。
 */
object NeteaseSession {

    const val EXPIRED_MESSAGE = "网易云登录状态已失效，请重新登录"

    /** 每次清理登录态 +1，界面侧监听它刷新登录状态 */
    var revision by mutableStateOf(0)
        private set

    fun isExpired(error: Throwable?): Boolean =
        error?.message?.contains("登录状态已失效") == true

    /** 清掉本地保存的登录态、内置登录页的 Cookie 与网络歌单缓存 */
    fun clear(context: Context) {
        val appContext = context.applicationContext
        NeteaseAccountStore.clear(appContext)
        clearWebViewCookies()
        NeteasePlaylists.clear(appContext)
        NeteaseTogether.clearLeftRoom(appContext)
    }

    /** 检测到登录失效：清理登录态并通知界面自动切回未登录 */
    fun expire(context: Context) {
        clear(context)
        revision++
    }

    private fun clearWebViewCookies() {
        val clear = {
            runCatching {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            }
            Unit
        }
        runCatching {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                clear()
            } else {
                Handler(Looper.getMainLooper()).post { clear() }
            }
        }
    }
}
