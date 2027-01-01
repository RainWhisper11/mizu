package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** 媒体库排序方式，长期保存在 SharedPreferences */
enum class SortMode(val label: String) {
    TitleAsc("标题 A → Z"),
    TitleDesc("标题 Z → A"),
    ArtistAsc("歌手"),
    AlbumAsc("专辑"),
    DurationAsc("时长（短 → 长）"),
    AddedAsc("添加日期（早 → 晚）"),
    AddedDesc("添加日期（晚 → 早）"),
    PlayCountDesc("播放次数（高 → 低）"),
    PlayCountAsc("播放次数（低 → 高）")
}

fun sortSongs(songs: List<Song>, mode: SortMode): List<Song> {
    val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.title }
    val byArtist = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.artist }
    val byAlbum = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.album }
    val stats = ListenStatsAccess.store
    val playCounts: Map<Song, Long> = if (stats != null &&
        (mode == SortMode.PlayCountDesc || mode == SortMode.PlayCountAsc)
    ) {
        songs.associateWith { song -> stats.totalPlayCount(stats.statKey(song)) }
    } else {
        emptyMap()
    }
    fun playCountOf(song: Song): Long = playCounts[song] ?: 0L
    return when (mode) {
        SortMode.TitleAsc -> songs.sortedWith(byTitle)
        SortMode.TitleDesc -> songs.sortedWith(byTitle.reversed())
        SortMode.ArtistAsc -> songs.sortedWith(byArtist.then(byTitle))
        SortMode.AlbumAsc -> songs.sortedWith(byAlbum.then(byTitle))
        SortMode.DurationAsc -> songs.sortedBy { it.durationMs }
        // 按文件日期排序，同日期的按标题
        SortMode.AddedAsc -> songs.sortedWith(compareBy<Song> { it.addedAtMs }.then(byTitle))
        SortMode.AddedDesc -> songs.sortedWith(
            compareByDescending<Song> { it.addedAtMs }.then(byTitle)
        )
        SortMode.PlayCountDesc -> songs.sortedWith(
            compareByDescending<Song> { playCountOf(it) }.then(byTitle)
        )
        SortMode.PlayCountAsc -> songs.sortedWith(
            compareBy<Song> { playCountOf(it) }.then(byTitle)
        )
    }
}

class SortSettings(context: Context) {

    private val prefs = context.getSharedPreferences("library_sort", Context.MODE_PRIVATE)

    var mode by mutableStateOf(
        // 默认按加入时间晚 → 早排序
        SortMode.entries.getOrElse(prefs.getInt(KEY_MODE, SortMode.AddedDesc.ordinal)) {
            SortMode.AddedDesc
        }
    )
        private set

    fun update(mode: SortMode) {
        this.mode = mode
        prefs.edit().putInt(KEY_MODE, mode.ordinal).apply()
    }

    private companion object {
        const val KEY_MODE = "mode"
    }
}

@Composable
fun rememberSortSettings(): SortSettings {
    val context = LocalContext.current
    return remember { SortSettings(context.applicationContext) }
}
