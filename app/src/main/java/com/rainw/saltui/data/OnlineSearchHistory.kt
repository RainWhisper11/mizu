package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray

/** 联网搜索页的关键词记录：最多 30 条，重复搜索提到最前；仅联网搜索页使用 */
object OnlineSearchHistory {

    private const val PREF = "online_search_history"
    private const val KEY_ITEMS = "items"
    private const val LIMIT = 30

    var entries by mutableStateOf<List<String>>(emptyList())
        private set

    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        entries = read(context)
    }

    fun record(context: Context, keyword: String) {
        ensureLoaded(context)
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        if (entries.firstOrNull() == kw) return
        entries = (listOf(kw) + entries.filterNot { it == kw }).take(LIMIT)
        save(context)
    }

    fun remove(context: Context, keyword: String) {
        ensureLoaded(context)
        val kept = entries.filterNot { it == keyword }
        if (kept.size == entries.size) return
        entries = kept
        save(context)
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        if (entries.isEmpty()) return
        entries = emptyList()
        save(context)
    }

    private fun read(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optString(i)
                    if (item.isNotBlank()) add(item)
                }
            }.take(LIMIT)
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context) {
        val array = JSONArray()
        entries.forEach { array.put(it) }
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, array.toString())
            .apply()
    }
}
