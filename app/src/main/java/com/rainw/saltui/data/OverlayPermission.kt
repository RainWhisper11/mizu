package com.rainw.saltui.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 悬浮窗权限兜底：部分小米机型在系统设置里已打开权限，但 Settings.canDrawOverlays 仍返回 false。
 * 记录是否已经因为权限检测失败跳到过系统设置页；用户在设置页点击“我已打开权限”后跳过权限检测。
 */
object OverlayPermission {

    private const val PREFS = "overlay_permission"
    private const val KEY_REDIRECTED = "redirected"
    private const val KEY_TRUSTED = "trusted"

    private var prefs: SharedPreferences? = null

    /** 是否已经点击开关并跳转过一次系统权限页 */
    var redirected by mutableStateOf(false)
        private set
    /** 用户是否已手动确认“我已打开权限”，后续不再用系统权限检测拦截 */
    var trusted by mutableStateOf(false)
        private set

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        redirected = p.getBoolean(KEY_REDIRECTED, false)
        trusted = p.getBoolean(KEY_TRUSTED, false)
    }

    private fun prefs(context: Context): SharedPreferences {
        init(context)
        return prefs ?: context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** 权限检测未通过、即将跳转系统权限页 */
    fun markRedirected(context: Context) {
        redirected = true
        prefs(context).edit().putBoolean(KEY_REDIRECTED, true).apply()
    }

    /** 用户点击“我已打开权限” */
    fun trust(context: Context) {
        trusted = true
        prefs(context).edit().putBoolean(KEY_TRUSTED, true).apply()
    }
}
