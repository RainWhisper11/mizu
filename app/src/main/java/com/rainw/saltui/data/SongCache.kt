package com.rainw.saltui.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 媒体库磁盘缓存：冷启动时先读缓存，避免每次都等完整扫描。
 */
object SongCache {

    private const val FILE_NAME = "song_cache.json"
    // v2：缓存补上 addedAtMs，旧缓存直接重扫
    private const val VERSION = 2

    private fun file(context: Context): File = File(context.filesDir, FILE_NAME)

    fun load(context: Context): List<Song> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val root = JSONObject(f.readText())
            if (root.optInt("version") != VERSION) return emptyList()
            val arr = root.getJSONArray("songs")
            val list = ArrayList<Song>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list += Song(
                    id = o.optLong("id"),
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    album = o.optString("album"),
                    durationMs = o.optLong("durationMs"),
                    uri = o.optString("uri"),
                    lrcUri = if (o.isNull("lrcUri")) null else o.optString("lrcUri"),
                    formatInfo = o.optString("formatInfo"),
                    addedAtMs = o.optLong("addedAtMs")
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, songs: List<Song>) {
        runCatching {
            val arr = JSONArray()
            songs.forEach { song ->
                arr.put(
                    JSONObject().apply {
                        put("id", song.id)
                        put("title", song.title)
                        put("artist", song.artist)
                        put("album", song.album)
                        put("durationMs", song.durationMs)
                        put("uri", song.uri)
                        put("lrcUri", song.lrcUri ?: JSONObject.NULL)
                        put("formatInfo", song.formatInfo)
                        put("addedAtMs", song.addedAtMs)
                    }
                )
            }
            val root = JSONObject().apply {
                put("version", VERSION)
                put("songs", arr)
            }
            file(context).writeText(root.toString())
        }
    }
}
