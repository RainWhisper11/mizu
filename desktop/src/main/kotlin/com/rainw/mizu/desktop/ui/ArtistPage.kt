@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.ArtistSongs
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.Song
import kotlinx.coroutines.launch

/** 歌手页网易云标签已加载的内容 */
private data class ArtistTabState(
    val songs: List<Song> = emptyList(),
    val nextOffset: Int = 0,
    val end: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null
)

/** 歌手页每页获取条数 */
private const val ArtistPageSize = 30

/**
 * 艺术家页：顶部标题为歌手名，标签为本地 / 网易云，
 * 下方是该歌手参与演唱的歌曲，行样式与媒体库一致。
 */
@Composable
fun ArtistPage(
    artist: String,
    library: LibraryStore,
    currentKey: String?,
    onBack: () -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit
) {
    val scope = rememberCoroutineScope()
    var selected by remember(artist) { mutableStateOf("local") }
    var states by remember(artist) { mutableStateOf<Map<String, ArtistTabState>>(emptyMap()) }
    var sortOpen by remember { mutableStateOf(false) }

    val localSongs = remember(library.songs, artist) {
        ArtistSongs.localSongs(artist, library.songs)
    }

    fun loadMore(reset: Boolean) {
        if (selected == "local") return
        val source = selected
        val state = if (reset) ArtistTabState() else states[source] ?: ArtistTabState()
        if (state.loading || state.end) return
        states = states + (source to state.copy(loading = true, error = null))
        scope.launch {
            val outcome = runCatching {
                ArtistSongs.onlineSongs(artist, offset = state.nextOffset, limit = ArtistPageSize)
            }
            val now = states[source] ?: ArtistTabState()
            outcome
                .onSuccess { page ->
                    val known = now.songs.map { it.key }.toSet()
                    states = states + (source to now.copy(
                        songs = now.songs + page.songs.filter { it.key !in known },
                        nextOffset = state.nextOffset + ArtistPageSize,
                        end = page.isEnd,
                        loading = false,
                        loaded = true
                    ))
                }
                .onFailure { error ->
                    states = states + (source to now.copy(
                        loading = false,
                        loaded = true,
                        end = true,
                        error = error.message ?: "获取失败"
                    ))
                }
        }
    }

    // 首次切到网易云标签时拉第一页
    LaunchedEffect(artist, selected) {
        if (selected == "local") return@LaunchedEffect
        val state = states[selected]
        if (state == null || !state.loaded) loadMore(reset = true)
    }

    val tab = states[selected]
    val listState = rememberLazyListState()
    val songs = when (selected) {
        "local" -> remember(localSongs, library.sort) {
            sortArtistSongs(localSongs, library.sort)
        }
        else -> {
            val raw = tab?.songs.orEmpty()
            remember(raw, library.sort) { sortArtistSongs(raw, library.sort) }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = artist, count = songs.size, onBack = onBack) {
            ToolbarButton(
                glyph = Glyph.Play,
                text = "播放全部",
                enabled = songs.isNotEmpty(),
                onClick = { if (songs.isNotEmpty()) onPlay(songs.first(), songs) }
            )
            ToolbarButton(
                glyph = Glyph.Shuffle,
                text = "随机播放",
                enabled = songs.isNotEmpty(),
                onClick = {
                    if (songs.isNotEmpty()) {
                        val shuffled = songs.shuffled()
                        onPlay(shuffled.first(), shuffled)
                    }
                }
            )
            ToolbarButton(
                glyph = Glyph.Sort,
                text = library.sort.label,
                onClick = { sortOpen = true }
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ArtistTabChip(text = "本地", selected = selected == "local") {
                if (selected != "local") selected = "local"
            }
            Spacer(modifier = Modifier.width(8.dp))
            ArtistTabChip(text = "网易云", selected = selected == "wy") {
                if (selected != "wy") selected = "wy"
            }
        }
        Spacer(modifier = Modifier.height(4.dp))

        val loadingFirstPage = selected != "local" && tab != null && tab.loading && tab.songs.isEmpty()
        val errorText = if (selected != "local" && tab != null && tab.songs.isEmpty() && !tab.loading) {
            tab.error
        } else {
            null
        }
        when {
            loadingFirstPage -> ArtistHint("正在获取…")
            errorText != null -> ArtistHint(errorText)
            songs.isEmpty() -> ArtistHint(
                if (selected == "local") "本地没有这位歌手的歌曲" else "没有找到这位歌手的歌曲"
            )
            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().weight(1f).smoothScroll(listState),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = songs,
                    key = { _, song -> song.key }
                ) { _, song ->
                    SongRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = { onPlay(song, songs) },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, songs) }
                    )
                }
                if (selected != "local" && tab != null && !tab.end) {
                    item {
                        // 滚动到底部时自动接着加载下一页
                        LaunchedEffect(tab.songs.size, tab.nextOffset) {
                            if (!tab.loading) loadMore(reset = false)
                        }
                        Box(
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (tab.loading) "正在加载更多…" else "加载更多",
                                color = if (tab.loading) SaltTheme.colors.subText else SaltTheme.colors.highlight,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { loadMore(reset = false) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (sortOpen) {
        OptionSheet(
            title = "排序方式",
            options = LibraryStore.Sort.entries.map { it.name to it.label },
            selected = library.sort.name,
            onPick = { value ->
                LibraryStore.Sort.entries.firstOrNull { it.name == value }?.let(library::updateSort)
                sortOpen = false
            },
            onDismiss = { sortOpen = false }
        )
    }
}

@Composable
private fun ArtistTabChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = SaltTheme.colors.highlight
    Text(
        text = text,
        color = if (selected) accent else SaltTheme.colors.subText,
        fontSize = 13.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) accent.copy(alpha = 0.14f) else SaltTheme.colors.subBackground)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

@Composable
private fun ColumnScope.ArtistHint(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().weight(1f),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = SaltTheme.colors.subText, fontSize = 13.sp)
    }
}

/** 多人合作时先选一个歌手进入主页 */
@Composable
fun ArtistChoiceDialog(
    names: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(onDismiss = onDismiss) { _ ->
        Column(
            modifier = Modifier
                .width(300.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(vertical = 16.dp)
        ) {
            Text(
                text = "查看艺术家主页",
                color = SaltTheme.colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Column {
                names.forEach { name ->
                    HoverRow(
                        onClick = { onSelect(name) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 1.dp)
                    ) {
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = name,
                            color = SaltTheme.colors.text,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(vertical = 12.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                    }
                }
            }
        }
    }
}

private fun sortArtistSongs(songs: List<Song>, sort: LibraryStore.Sort): List<Song> =
    when (sort) {
        LibraryStore.Sort.Title -> songs.sortedWith(
            compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
        )
        LibraryStore.Sort.Artist -> songs.sortedWith(
            compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        )
        LibraryStore.Sort.Album -> songs.sortedWith(
            compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.album }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        )
        LibraryStore.Sort.AddedAt -> songs.sortedByDescending { it.addedAtMs }
    }
