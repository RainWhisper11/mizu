package com.rainw.saltui.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 音源里的一个排行榜条目；rawJson 原样保存，用于取榜单歌曲 */
data class OnlineChart(
    val id: String,
    val title: String,
    val source: String,
    val artworkUrl: String,
    val rawJson: String
)

/** 一个排行榜分组（如网易云榜单 / QQ音乐榜单 / 酷狗榜单） */
data class OnlineChartGroup(
    val title: String,
    val charts: List<OnlineChart>
)

/** 某个榜单的一页歌曲 */
data class OnlineChartPage(
    val songs: List<OnlineSong>,
    val isEnd: Boolean
)

/**
 * 当前音源文件的排行榜分组缓存：排行榜页与切换页面共用一份数据，
 * 只在首次进入或加载失败后重试时请求插件。
 */
object OnlineRankings {

    var groups by mutableStateOf<List<OnlineChartGroup>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set

    suspend fun ensureLoaded() {
        if (loading) return
        if (loaded && error == null) return
        loading = true
        error = null
        val result = runCatching {
            withContext(Dispatchers.IO) { OnlineMusic.topLists() }
        }
        loading = false
        loaded = true
        result
            .onSuccess { groups = it }
            .onFailure { error = it.message ?: "获取排行榜失败" }
    }
}
