package com.rainw.saltui.data

import android.content.Context

/**
 * 网络歌曲绑定的本地文件：key 为在线歌曲 key（online:<onlineId>），值为系统文件选择器返回的 uri 字符串。
 * 播放、以及局域网把这首歌传给对端时都优先使用这里的本地文件；
 * 文件被删或 uri 失效时自动视为未绑定，回退到在线播放。
 */
object LocalBindings {

    private const val PREFS = "online_local_bindings"
    private const val KEY_DATA = "bindings"

    /** 绑定关系变化时自增，供界面监听（菜单文案「绑定本地文件 / 解除本地文件绑定」） */
    @Volatile
    var version: Int = 0
        private set

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(context: Context): Map<String, String> {
        val raw = prefs(context).getString(KEY_DATA, null) ?: return emptyMap()
        return runCatching {
            val json = org.json.JSONObject(raw)
            buildMap {
                json.keys().forEach { key ->
                    val uri = json.optString(key)
                    if (uri.isNotBlank()) put(key, uri)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun save(context: Context, map: Map<String, String>) {
        val json = org.json.JSONObject()
        map.forEach { (key, uri) -> json.put(key, uri) }
        prefs(context).edit().putString(KEY_DATA, json.toString()).apply()
    }

    /** 网络歌曲 key 归一化：统一成 online:<onlineId>，兼容其他形式的 key */
    fun keyOf(song: Song): String {
        val key = song.key
        if (key.startsWith("online:")) return key
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() } ?: return key
        return "online:$onlineId"
    }

    /** 已绑定的本地文件 uri，未绑定返回 null */
    fun uriFor(context: Context, onlineKey: String): String? =
        load(context)[onlineKey]?.takeIf { it.isNotBlank() }

    fun bind(context: Context, onlineKey: String, uri: String) {
        save(context, load(context) + (onlineKey to uri))
        version++
    }

    fun unbind(context: Context, onlineKey: String) {
        val current = load(context)
        if (onlineKey !in current) return
        save(context, current - onlineKey)
        version++
    }
}
