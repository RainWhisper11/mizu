package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.Song
import com.rainw.saltui.ui.SongRow

/**
 * 播放记录：和媒体库列表同一套行样式与顶部操作栏，只展示最近播放的歌曲。
 * 这里不提供排序（记录本身就是时间顺序），多选只有移除。
 */
@Composable
fun HistoryPage(
    songs: List<Song>,
    currentKey: String?,
    selectionMode: Boolean,
    selectedKeys: Set<String>,
    onToggleSelection: (Song) -> Unit,
    onEnterSelection: () -> Unit,
    onExitSelection: () -> Unit,
    allSelected: Boolean = false,
    onToggleSelectAll: () -> Unit = {},
    continuousAdd: Boolean = false,
    onToggleContinuousAdd: () -> Unit = {},
    onContinuousAdd: (Song) -> Unit = {},
    onPlay: (Song) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShufflePlay: () -> Unit,
    // 点右侧竖三点：打开歌曲操作菜单（第二个参数为当前列表，用作播放队列）
    onShowActions: (Song, List<Song>) -> Unit
) {
    val listState = rememberLazyListState()
    AutoHideToolbar(
        listState = listState,
        modifier = Modifier.fillMaxSize(),
        toolbar = {
            SongListToolbar(
                count = songs.size,
                onShufflePlay = onShufflePlay,
                onSort = null,
                selectionMode = selectionMode,
                onToggleSelection = {
                    if (selectionMode) onExitSelection() else onEnterSelection()
                },
                continuousAdd = continuousAdd,
                onToggleContinuousAdd = onToggleContinuousAdd,
                allSelected = allSelected,
                onToggleSelectAll = onToggleSelectAll
            )
        }
    ) {
        if (songs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "还没有播放记录", color = SaltTheme.colors.subText)
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = SongListToolbarHeight,
                    bottom = 12.dp
                )
            ) {
                items(
                    count = songs.size,
                    key = { index -> songs[index].key }
                ) { index ->
                    val song = songs[index]
                    SongRow(
                        song = song,
                        selected = !selectionMode && song.key == currentKey,
                        selectionMode = selectionMode,
                        checked = song.key in selectedKeys,
                        onClick = {
                            when {
                                selectionMode -> onToggleSelection(song)
                                continuousAdd -> onContinuousAdd(song)
                                else -> onPlay(song)
                            }
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, songs) }
                    )
                }
            }
        }
    }
}
