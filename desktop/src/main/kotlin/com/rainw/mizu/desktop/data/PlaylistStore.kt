package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 用户歌单 */
data class Playlist(
    val id: String,
    val name: String,
    val songs: List<Song> = emptyList()
)

/** 歌单存储：playlists.json */
class PlaylistStore {

    var playlists by mutableStateOf<List<Playlist>>(emptyList())
        private set

    init {
        read()
    }

    private fun read() {
        runCatching {
            if (!AppPaths.playlistsFile.exists()) return
            val array = JSONArray(AppPaths.playlistsFile.readText(Charsets.UTF_8))
            playlists = (0 until array.length()).mapNotNull { index ->
                val obj = array.optJSONObject(index) ?: return@mapNotNull null
                val songs = obj.optJSONArray("songs")?.let { list ->
                    (0 until list.length()).mapNotNull { list.optJSONObject(it)?.toSong() }
                } ?: emptyList()
                Playlist(
                    id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                    name = obj.optString("name").ifBlank { "未命名歌单" },
                    songs = songs
                )
            }
        }
    }

    private fun save() {
        runCatching {
            val array = JSONArray()
            playlists.forEach { playlist ->
                val songs = JSONArray()
                playlist.songs.forEach { songs.put(it.toJson()) }
                array.put(
                    JSONObject()
                        .put("id", playlist.id)
                        .put("name", playlist.name)
                        .put("songs", songs)
                )
            }
            AppPaths.playlistsFile.writeText(array.toString(), Charsets.UTF_8)
        }
    }

    fun find(id: String): Playlist? = playlists.firstOrNull { it.id == id }

    fun create(name: String): Playlist {
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = name.trim().ifBlank { "新建歌单" }
        )
        playlists = playlists + playlist
        save()
        return playlist
    }

    fun rename(id: String, name: String) {
        playlists = playlists.map {
            if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it
        }
        save()
    }

    fun delete(id: String) {
        playlists = playlists.filterNot { it.id == id }
        save()
    }

    fun addSong(id: String, song: Song) {
        playlists = playlists.map { playlist ->
            if (playlist.id != id) return@map playlist
            if (playlist.songs.any { it.key == song.key }) return@map playlist
            playlist.copy(songs = playlist.songs + song)
        }
        save()
    }

    fun addSongs(id: String, songs: List<Song>) {
        playlists = playlists.map { playlist ->
            if (playlist.id != id) return@map playlist
            val existing = playlist.songs.map { it.key }.toSet()
            playlist.copy(songs = playlist.songs + songs.filterNot { it.key in existing })
        }
        save()
    }

    fun removeSong(id: String, key: String) {
        playlists = playlists.map { playlist ->
            if (playlist.id != id) return@map playlist
            playlist.copy(songs = playlist.songs.filterNot { it.key == key })
        }
        save()
    }

    fun removeSongs(id: String, keys: Set<String>) {
        playlists = playlists.map { playlist ->
            if (playlist.id != id) return@map playlist
            playlist.copy(songs = playlist.songs.filterNot { it.key in keys })
        }
        save()
    }

    /**
     * 应用互联同步收到的歌单：同 id 的歌单保留本机原有歌曲，再追加本机没有的歌曲；
     * 新歌单追加到末尾，本机其他歌单保留。按网络 id 或本地 key 去重，取并集。
     */
    fun applySynced(incoming: List<Playlist>) {
        val merged = playlists.toMutableList()
        for (item in incoming) {
            val index = merged.indexOfFirst { it.id == item.id }
            val baseSongs = if (index >= 0) merged[index].songs else emptyList()
            val seen = baseSongs.map { it.songIdentity() }.toMutableSet()
            val additions = ArrayList<Song>()
            for (song in item.songs) {
                if (seen.add(song.songIdentity())) additions += song
            }
            val combined = baseSongs + additions
            if (index >= 0) {
                merged[index] = merged[index].copy(songs = combined)
            } else {
                merged += item.copy(songs = combined)
            }
        }
        playlists = merged
        save()
    }

    /** 歌曲去重标识：网络歌曲按平台 id，本地歌曲按歌曲 key */
    private fun Song.songIdentity(): String =
        onlineId?.let { "online:$it" } ?: key

    /** 删除本地文件后清掉歌单里已失效的本地歌曲；联网歌曲保留 */
    fun pruneMissing(validKeys: Set<String>) {
        var changed = false
        val updated = playlists.map { playlist ->
            val kept = playlist.songs.filter { it.isOnline || it.key in validKeys }
            if (kept.size != playlist.songs.size) {
                changed = true
                playlist.copy(songs = kept)
            } else {
                playlist
            }
        }
        if (changed) {
            playlists = updated
            save()
        }
    }

    /** 拖拽排序：把 from 位置的歌曲移动到 to 位置 */
    fun moveSong(id: String, from: Int, to: Int) {
        playlists = playlists.map { playlist ->
            if (playlist.id != id) return@map playlist
            val songs = playlist.songs.toMutableList()
            if (from !in songs.indices || to !in songs.indices) return@map playlist
            val item = songs.removeAt(from)
            songs.add(to, item)
            playlist.copy(songs = songs)
        }
        save()
    }
}
