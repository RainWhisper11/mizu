package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * 本地歌曲与网络歌曲的绑定关系（平台 + id）。
 * 自动匹配和手动输入分享链接的结果都按本地歌曲 key 存在这里，以后取歌词 / 封面等可以直接复用。
 */
object OnlineMatchStore {

    private const val PREFS = "online_matches"
    private const val KEY_DATA = "data"

    /** 每次写入 +1：让界面需要时能感知到绑定变化 */
    var version by mutableStateOf(0)
        private set

    @Synchronized
    fun get(context: Context, localKey: String): OnlineSong? {
        val array = read(context)
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optString("key") == localKey) {
                return onlineFromJson(item.optJSONObject("online"))
            }
        }
        return null
    }

    @Synchronized
    fun all(context: Context): Map<String, OnlineSong> {
        val array = read(context)
        val map = LinkedHashMap<String, OnlineSong>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val key = item.optString("key")
            val online = onlineFromJson(item.optJSONObject("online"))
            if (key.isNotBlank() && online != null) map[key] = online
        }
        return map
    }

    @Synchronized
    fun put(context: Context, localKey: String, online: OnlineSong) {
        val array = read(context)
        val next = JSONArray()
        var replaced = false
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optString("key") == localKey) {
                next.put(entry(localKey, online))
                replaced = true
            } else {
                next.put(item)
            }
        }
        if (!replaced) next.put(entry(localKey, online))
        write(context, next)
        version++
    }

    /** 批量写入绑定关系，只落盘一次；用于一次导入很多首歌时避免反复写文件 */
    @Synchronized
    fun putAll(context: Context, entries: List<Pair<String, OnlineSong>>) {
        if (entries.isEmpty()) return
        val array = read(context)
        val merged = LinkedHashMap<String, JSONObject>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val key = item.optString("key")
            if (key.isNotBlank()) merged[key] = item
        }
        var changed = false
        for ((key, online) in entries) {
            if (key.isBlank()) continue
            merged[key] = entry(key, online)
            changed = true
        }
        if (!changed) return
        val next = JSONArray()
        for (item in merged.values) next.put(item)
        write(context, next)
        version++
    }

    /** 在线歌曲对应的来源绑定条目；缺少在线 id 或原始数据时返回 null */
    fun onlineSongOf(song: Song): OnlineSong? {
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() } ?: return null
        val raw = song.remoteJson?.takeIf { it.isNotBlank() } ?: return null
        val source = runCatching { JSONObject(raw).optString("source") }
            .getOrDefault("")
            .ifBlank { onlineId.substringBefore('|') }
        return OnlineSong(
            id = onlineId,
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationSec = (song.durationMs / 1000L).toInt().coerceAtLeast(0),
            artworkUrl = song.artworkUrl.orEmpty(),
            source = source,
            rawJson = raw
        )
    }

    /** 把联网歌曲本身登记为来源绑定（用于从网易云导入等在线条目） */
    fun rememberSources(context: Context, songs: List<Song>) {
        val entries = songs.mapNotNull { song ->
            val online = onlineSongOf(song) ?: return@mapNotNull null
            song.key to online
        }
        putAll(context, entries)
    }

    @Synchronized
    fun remove(context: Context, localKey: String) {
        val array = read(context)
        val next = JSONArray()
        var changed = false
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optString("key") == localKey) {
                changed = true
            } else {
                next.put(item)
            }
        }
        if (changed) {
            write(context, next)
            version++
        }
    }

    private fun entry(localKey: String, online: OnlineSong): JSONObject = JSONObject()
        .put("key", localKey)
        .put("online", toJson(online))

    private fun toJson(online: OnlineSong): JSONObject = JSONObject()
        .put("id", online.id)
        .put("title", online.title)
        .put("artist", online.artist)
        .put("album", online.album)
        .put("duration", online.durationSec)
        .put("artwork", online.artworkUrl)
        .put("source", online.source)
        .put("raw", online.rawJson)

    private fun onlineFromJson(item: JSONObject?): OnlineSong? {
        if (item == null) return null
        val id = item.optString("id")
        if (id.isBlank()) return null
        return OnlineSong(
            id = id,
            title = item.optString("title"),
            artist = item.optString("artist"),
            album = item.optString("album"),
            durationSec = item.optInt("duration"),
            artworkUrl = item.optString("artwork"),
            source = item.optString("source").ifBlank { id.substringBefore('|') },
            rawJson = item.optString("raw")
        )
    }

    private fun read(context: Context): JSONArray {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DATA, null) ?: return JSONArray()
        return runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
    }

    private fun write(context: Context, array: JSONArray) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DATA, array.toString())
            .apply()
    }
}
