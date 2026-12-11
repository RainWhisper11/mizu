package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.Song
import com.rainw.saltui.ui.SongRow

private val demoSongs = listOf(
    Song(-1, "夜に駆ける", "YOASOBI", "THE BOOK", 261_000),
    Song(-2, "Lemon", "米津玄師", "STRAY SHEEP", 255_000),
    Song(-3, "アイドル", "YOASOBI", "アイドル", 213_000),
    Song(-4, "ただ声一つ", "ロクデナシ", "ただ声一つ", 205_000),
    Song(-5, "廻廻奇譚", "Eve", "廻廻奇譚", 208_000),
    Song(-6, "KING", "Kanaria", "KING", 145_000),
    Song(-7, "群青", "YOASOBI", "THE BOOK", 262_000),
    Song(-8, "怪物", "YOASOBI", "怪物", 205_000)
)

@Composable
fun RecentPage() {
    val songs = remember { demoSongs }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 12.dp)
    ) {
        item {
            Text(
                text = "最近播放 · 临时假数据",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub
            )
        }
        items(count = songs.size, key = { index -> songs[index].id }) { index ->
            SongRow(song = songs[index])
        }
    }
}
