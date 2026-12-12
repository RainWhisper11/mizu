package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class Playlist(
    val id: String,
    val name: String,
    val songKeys: List<String>,
    /** 从联网歌单导入的歌曲：本地媒体库里没有，整条记录存在歌单里 */
    val onlineSongs: List<Song> = emptyList()
)

/** 用户歌单，长期保存在 SharedPreferences（JSON） */
class PlaylistStore(context: Context) {

    private val prefs = context.getSharedPreferences("playlists", Context.MODE_PRIVATE)

    var playlists by mutableStateOf(read())
        private set

    fun create(name: String): Playlist {
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            songKeys = emptyList()
        )
        playlists = playlists + playlist
        save()
        return playlist
    }

    /** 直接用一批歌曲建歌单（从联网歌单导入） */
    fun createWithSongs(name: String, songs: List<Song>): Playlist {
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            songKeys = songs.filter { it.onlineId == null }.map { it.key }.distinct(),
            onlineSongs = songs.filter { it.onlineId != null && it.remoteJson != null }
        )
        playlists = playlists + playlist
        save()
        return playlist
    }

    fun remove(id: String) {
        playlists = playlists.filterNot { it.id == id }
        save()
    }

    fun addSongs(id: String, keys: List<String>) {
        if (keys.isEmpty()) return
        playlists = playlists.map { playlist ->
            if (playlist.id == id) {
                playlist.copy(songKeys = (playlist.songKeys + keys).distinct())
            } else {
                playlist
            }
        }
        save()
    }

    /** 把联网歌曲加入歌单：只存条目，播放时再解析流地址 */
    fun addOnlineSongs(id: String, songs: List<Song>) {
        val targets = songs.filter { it.onlineId != null && it.remoteJson != null }
        if (targets.isEmpty()) return
        playlists = playlists.map { playlist ->
            if (playlist.id == id) {
                playlist.copy(
                    onlineSongs = (playlist.onlineSongs + targets).distinctBy { it.key }
                )
            } else {
                playlist
            }
        }
        save()
    }

    /** 从歌单里移除一首联网歌曲（本地歌曲只按 key 移除，不影响文件） */
    fun removeSong(id: String, key: String) {
        playlists = playlists.map { playlist ->
            if (playlist.id == id) {
                playlist.copy(
                    songKeys = playlist.songKeys.filterNot { it == key },
                    onlineSongs = playlist.onlineSongs.filterNot { it.key == key }
                )
            } else {
                playlist
            }
        }
        save()
    }

    fun songsOf(playlist: Playlist, library: List<Song>): List<Song> {
        val map = library.associateBy { it.key }
        return playlist.songKeys.mapNotNull { map[it] } + playlist.onlineSongs
    }

    private fun read(): List<Playlist> {
        val raw = prefs.getString(KEY_DATA, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val keys = item.optJSONArray("keys")
                    val online = item.optJSONArray("online")
                    add(
                        Playlist(
                            id = item.optString("id"),
                            name = item.optString("name"),
                            songKeys = buildList {
                                if (keys != null) {
                                    for (j in 0 until keys.length()) add(keys.getString(j))
                                }
                            },
                            onlineSongs = buildList {
                                if (online != null) {
                                    for (j in 0 until online.length()) {
                                        val song = onlineSongFromJson(online.optJSONObject(j))
                                        if (song != null) add(song)
                                    }
                                }
                            }
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun save() {
        val array = JSONArray()
        playlists.forEach { playlist ->
            val item = JSONObject()
            item.put("id", playlist.id)
            item.put("name", playlist.name)
            item.put("keys", JSONArray(playlist.songKeys))
            val online = JSONArray()
            playlist.onlineSongs.forEach { online.put(onlineSongToJson(it)) }
            item.put("online", online)
            array.put(item)
        }
        prefs.edit().putString(KEY_DATA, array.toString()).apply()
    }

    private companion object {
        const val KEY_DATA = "data"
    }
}

@Composable
fun rememberPlaylistStore(): PlaylistStore {
    val context = LocalContext.current
    return remember { PlaylistStore(context.applicationContext) }
}
