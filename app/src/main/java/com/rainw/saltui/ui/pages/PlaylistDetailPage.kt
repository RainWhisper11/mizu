package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.ListenStatsAccess
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.SortSettings
import com.rainw.saltui.data.sortSongs
import com.rainw.saltui.ui.SongRow

/**
 * 歌单详情：和媒体库列表同一套行样式与顶部操作栏，只显示歌单内的歌曲。
 * 顶栏标题由外层 Scaffold 显示歌单名，返回用系统返回键，搜索也只搜歌单内歌曲。
 */
@Composable
fun PlaylistDetailPage(
    songs: List<Song>,
    sortSettings: SortSettings,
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
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShufflePlay: (List<Song>) -> Unit,
    // 点右侧竖三点：打开歌曲操作菜单（第二个参数为当前列表，用作播放队列）
    onShowActions: (Song, List<Song>) -> Unit
) {
    var sortOpen by remember { mutableStateOf(false) }
    val statsRevision = ListenStatsAccess.store?.revision ?: 0
    val sorted = remember(songs, sortSettings.mode, statsRevision) {
        sortSongs(songs, sortSettings.mode)
    }
    val listState = rememberLazyListState()

    AutoHideToolbar(
        listState = listState,
        modifier = Modifier.fillMaxSize(),
        toolbar = {
            SongListToolbar(
                count = sorted.size,
                onShufflePlay = { onShufflePlay(sorted) },
                onSort = { sortOpen = true },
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
        if (sorted.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "歌单里还没有歌曲", color = SaltTheme.colors.subText)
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
                    count = sorted.size,
                    key = { index -> sorted[index].key }
                ) { index ->
                    val song = sorted[index]
                    SongRow(
                        song = song,
                        selected = !selectionMode && song.key == currentKey,
                        selectionMode = selectionMode,
                        checked = song.key in selectedKeys,
                        onClick = {
                            when {
                                selectionMode -> onToggleSelection(song)
                                continuousAdd -> onContinuousAdd(song)
                                else -> onPlay(song, sorted)
                            }
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, sorted) }
                    )
                }
            }
        }
    }

    if (sortOpen) {
        SortSheet(
            current = sortSettings.mode,
            onSelect = { mode ->
                sortSettings.update(mode)
                sortOpen = false
            },
            onDismiss = { sortOpen = false }
        )
    }
}
