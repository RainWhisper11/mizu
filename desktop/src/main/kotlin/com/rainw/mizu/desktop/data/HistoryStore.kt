package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray

/** 播放记录：最多保留 300 条，最近播放的在前 */
class HistoryStore {

    var entries by mutableStateOf<List<Song>>(emptyList())
        private set

    init {
        read()
    }

    private fun read() {
        runCatching {
            if (!AppPaths.historyFile.exists()) return
            val array = JSONArray(AppPaths.historyFile.readText(Charsets.UTF_8))
            entries = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.toSong() }
        }
    }

    private fun save() {
        runCatching {
            val array = JSONArray()
            entries.forEach { array.put(it.toJson()) }
            AppPaths.historyFile.writeText(array.toString(), Charsets.UTF_8)
        }
    }

    fun add(song: Song) {
        entries = (listOf(song) + entries.filterNot { it.key == song.key }).take(300)
        save()
    }

    fun remove(key: String) {
        entries = entries.filterNot { it.key == key }
        save()
    }

    fun removeAll(keys: Set<String>) {
        if (keys.isEmpty()) return
        entries = entries.filterNot { it.key in keys }
        save()
    }

    fun clear() {
        entries = emptyList()
        save()
    }
}
