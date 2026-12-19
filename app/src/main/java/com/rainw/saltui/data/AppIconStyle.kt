package com.rainw.saltui.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.rainw.saltui.MainActivity
import com.rainw.saltui.R

/**
 * 应用图标样式：每个样式对应一个 activity-alias，切换时只启用其中一个。
 * 存储值沿用旧版 key（style1/2/3 对应的图标资源没变），只调整菜单顺序与默认项：
 * 新版「样式1」= 旧版样式2 图标并作为默认；「样式2」= 旧版样式1；「样式3」= 旧版样式3。
 * 旧版选过的值原样保留，因此升级后图标不会被改变。
 */
object AppIconStyle {

    /** 默认样式：旧版样式2 图标，也是新版「样式1」 */
    private const val DEFAULT_STYLE = "style2"

    /** 选项：值 → 显示名（中央菜单按这个顺序列出） */
    val options: List<Pair<String, String>> = listOf(
        "style2" to "样式1",
        "style1" to "样式2",
        "style3" to "样式3"
    )

    private const val PREFS = "app_icon"
    private const val KEY = "style"

    fun current(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, DEFAULT_STYLE)
            ?: DEFAULT_STYLE

    /** 通知栏小图标：跟随当前选择的应用图标样式（白色剪影） */
    fun notificationIcon(context: Context): Int = when (current(context)) {
        "style1" -> R.drawable.ic_stat_style1
        "style2" -> R.drawable.ic_stat_style2
        "style3" -> R.drawable.ic_stat_style3
        else -> R.drawable.ic_stat_music
    }

    /** 切换桌面入口组件；成功后调用方可以重启进程，让桌面重新读取图标 */
    fun apply(context: Context, value: String): Boolean {
        val pm = context.packageManager
        val selected = alias(context, value)
        options.forEach { (key, _) ->
            val component = alias(context, key)
            runCatching {
                pm.setComponentEnabledSetting(
                    component,
                    if (component == selected) {
                        PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    } else {
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    },
                    PackageManager.DONT_KILL_APP
                )
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, value)
            .apply()
        // 回读一次，确认系统里确实切换成功
        return runCatching {
            pm.getComponentEnabledSetting(selected) ==
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }.getOrDefault(false)
    }

    /**
     * 组件名的包名必须是 applicationId，类名才是 manifest 包名（namespace）下的别名。
     * 两者不同（com.rainw.rainwy / com.rainw.saltui），拼错就找不到组件。
     */
    private fun alias(context: Context, value: String): ComponentName {
        val classPackage = MainActivity::class.java.packageName
        val simple = when (value) {
            "style1" -> "LauncherStyle1"
            "style2" -> "LauncherStyle2"
            "style3" -> "LauncherStyle3"
            else -> "LauncherDefault"
        }
        return ComponentName(context.packageName, "$classPackage.$simple")
    }
}
