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
    val songKeys: List<String>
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

    fun songsOf(playlist: Playlist, library: List<Song>): List<Song> {
        val map = library.associateBy { it.key }
        return playlist.songKeys.mapNotNull { map[it] }
    }

    private fun read(): List<Playlist> {
        val raw = prefs.getString(KEY_DATA, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val keys = item.optJSONArray("keys")
                    add(
                        Playlist(
                            id = item.optString("id"),
                            name = item.optString("name"),
                            songKeys = buildList {
                                if (keys != null) {
                                    for (j in 0 until keys.length()) add(keys.getString(j))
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
