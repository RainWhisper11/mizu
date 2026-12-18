package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.rainw.saltui.data.Song
import com.rainw.saltui.ui.SongRow

/**
 * 匹配失败的歌曲：自动匹配结束后点「查看」进入的临时列表页。
 * 标题由外层 Scaffold 显示，返回后回到进入前的页面。
 */
@Composable
fun MatchFailedPage(
    songs: List<Song>,
    currentKey: String?,
    onPlay: (Song) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp)
    ) {
        items(
            count = songs.size,
            key = { index -> songs[index].key }
        ) { index ->
            val song = songs[index]
            SongRow(
                song = song,
                selected = song.key == currentKey,
                onClick = { onPlay(song) },
                onPlayNext = { onPlayNext(song) },
                onMore = { onShowActions(song, songs) }
            )
        }
    }
}
