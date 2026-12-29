package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * 手动加入媒体库的联网歌曲：只保存在线条目（不下载文件），
 * 与本地歌曲混排显示，播放时再解析流地址。
 */
class OnlineLibraryStore(context: Context) {

    private val prefs = context.getSharedPreferences("online_library", Context.MODE_PRIVATE)

    var songs by mutableStateOf(read())
        private set

    fun contains(key: String): Boolean = songs.any { it.key == key }

    fun add(song: Song): Song {
        if (song.onlineId == null || song.remoteJson == null) return song
        songs.firstOrNull { it.key == song.key }?.let { return it }
        // 记录加入时间，让「添加日期」排序对联网条目也生效
        val stored = song.stampAddedAt()
        songs = songs + stored
        save()
        return stored
    }

    fun remove(key: String) {
        if (songs.none { it.key == key }) return
        songs = songs.filterNot { it.key == key }
        save()
    }

    private fun read(): List<Song> {
        val raw = prefs.getString(KEY_DATA, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    onlineSongFromJson(array.optJSONObject(i))?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun save() {
        val array = JSONArray()
        songs.forEach { array.put(onlineSongToJson(it)) }
        prefs.edit().putString(KEY_DATA, array.toString()).apply()
    }

    private companion object {
        const val KEY_DATA = "data"
    }
}

/** 给尚未记录加入时间的联网歌曲补上时间，已有加入时间则保留 */
internal fun Song.stampAddedAt(now: Long = System.currentTimeMillis()): Song =
    if (addedAtMs > 0L) this else copy(addedAtMs = now)

/** 联网歌曲落盘的公共字段：播放 / 取词时靠 remoteJson 原样传回插件 */
internal fun onlineSongToJson(song: Song): JSONObject = JSONObject()
    .put("onlineId", song.onlineId)
    .put("title", song.title)
    .put("artist", song.artist)
    .put("album", song.album)
    .put("duration", (song.durationMs / 1000L).toInt())
    .put("artwork", song.artworkUrl ?: "")
    .put("added", song.addedAtMs)
    .put("raw", song.remoteJson ?: "")

internal fun onlineSongFromJson(item: JSONObject?): Song? {
    if (item == null) return null
    val onlineId = item.optString("onlineId")
    if (onlineId.isBlank()) return null
    return OnlineSong(
        id = onlineId,
        title = item.optString("title"),
        artist = item.optString("artist"),
        album = item.optString("album"),
        durationSec = item.optInt("duration"),
        artworkUrl = item.optString("artwork"),
        source = "",
        rawJson = item.optString("raw")
    ).toSong().copy(addedAtMs = item.optLong("added"))
}
