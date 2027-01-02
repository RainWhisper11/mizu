package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File

/**
 * 网络歌曲绑定的本地文件：key 为在线歌曲 key（online:<onlineId>），值为本地文件绝对路径。
 * 播放、以及局域网把这首歌传给对端时都优先使用这里的本地文件；
 * 文件被删或路径失效时自动视为未绑定，回退到在线播放。
 */
object LocalBindings {

    /** 绑定关系变化时自增，供界面监听（菜单文案「绑定本地文件 / 解除本地文件绑定」） */
    var version by mutableIntStateOf(0)
        private set

    private var map: Map<String, String> = load()

    private fun load(): Map<String, String> {
        return runCatching {
            val file = AppPaths.localBindingsFile
            if (!file.isFile) return emptyMap()
            val json = JSONObject(file.readText(Charsets.UTF_8))
            buildMap {
                json.keys().forEach { key ->
                    val path = json.optString(key)
                    if (path.isNotBlank()) put(key, path)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun save() {
        runCatching {
            val json = JSONObject()
            map.forEach { (key, path) -> json.put(key, path) }
            AppPaths.localBindingsFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    /** 网络歌曲 key 归一化：统一成 online:<onlineId>，兼容其他形式的 key */
    fun keyOf(song: Song): String {
        val key = song.key
        if (key.startsWith("online:")) return key
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() } ?: return key
        return "online:$onlineId"
    }

    fun pathFor(onlineKey: String): String? = map[onlineKey]

    /** 绑定且文件仍然存在的本地文件 */
    fun fileFor(onlineKey: String): File? {
        val path = map[onlineKey] ?: return null
        val file = File(path)
        return file.takeIf { it.isFile }
    }

    fun bind(onlineKey: String, path: String) {
        map = map + (onlineKey to path)
        save()
        version++
    }

    fun unbind(onlineKey: String) {
        if (onlineKey !in map) return
        map = map - onlineKey
        save()
        version++
    }
}
