package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/** 一条播放记录：本地歌曲只记 key，联网歌曲整条存下来（媒体库里可能没有） */
data class HistoryEntry(
    val key: String,
    val online: Song?
)

/** 最近播放：最多保留 100 首，重复歌曲提到最前 */
object PlayHistoryStore {

    private const val PREF = "play_history"
    private const val KEY_DATA = "data"
    private const val LIMIT = 100

    var entries by mutableStateOf<List<HistoryEntry>>(emptyList())
        private set

    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        entries = read(context)
    }

    fun record(context: Context, song: Song) {
        ensureLoaded(context)
        if (entries.firstOrNull()?.key == song.key) return
        val kept = entries.filterNot { it.key == song.key }
        val online = song.takeIf { it.onlineId != null }
        entries = (listOf(HistoryEntry(song.key, online)) + kept).take(LIMIT)
        save(context)
    }

    fun remove(context: Context, keys: Set<String>) {
        ensureLoaded(context)
        if (keys.isEmpty()) return
        entries = entries.filterNot { it.key in keys }
        save(context)
    }

    /** 按记录顺序还原成歌曲：本地歌从媒体库取，联网歌用存下来的条目 */
    fun resolve(library: List<Song>): List<Song> {
        val map = library.associateBy { it.key }
        return entries.mapNotNull { map[it.key] ?: it.online }
    }

    private fun read(context: Context): List<HistoryEntry> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_DATA, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val key = item.optString("key")
                    if (key.isBlank()) continue
                    add(HistoryEntry(key, item.optJSONObject("online")?.let { onlineSongFromJson(it) }))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context) {
        val array = JSONArray()
        entries.forEach { entry ->
            val item = JSONObject()
            item.put("key", entry.key)
            entry.online?.let { item.put("online", onlineSongToJson(it)) }
            array.put(item)
        }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putString(KEY_DATA, array.toString()).apply()
    }
}
