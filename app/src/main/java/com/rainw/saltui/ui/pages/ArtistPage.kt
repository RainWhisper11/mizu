package com.rainw.saltui.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.ArtistSongs
import com.rainw.saltui.data.OnlineMatchStore
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.SortSettings
import com.rainw.saltui.data.sortSongs
import com.rainw.saltui.ui.PlatformTab
import com.rainw.saltui.ui.SongRow
import kotlinx.coroutines.launch

/** 单个音源标签已经加载到的内容 */
private data class ArtistTab(
    val songs: List<Song> = emptyList(),
    val nextPage: Int = 1,
    val end: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null
)

/**
 * 艺术家页：标题为歌手名，标签为本地 / 网易云 / QQ / 酷我 / 酷狗，
 * 下面是该歌手参与演唱的歌曲，行样式与媒体库完全一致。
 */
@Composable
fun ArtistPage(
    artist: String,
    localSongs: List<Song>,
    sortSettings: SortSettings,
    currentKey: String?,
    // 当前播放歌曲：打开页面时按它的来源自动选中对应标签
    currentSong: Song? = null,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val tabs = remember {
        listOf(
            "local" to "本地",
            "wy" to "网易云",
            "tx" to "QQ",
            "kw" to "酷我",
            "kg" to "酷狗"
        )
    }
    // 只在打开艺术家页时按当前歌曲来源决定初始标签：
    // 网络歌曲取自身来源；本地歌曲若绑定了网络链接，优先跳到绑定链接的来源平台
    val initialSource = remember(artist) {
        val song = currentSong
        val source = when {
            song == null -> null
            !song.onlineId.isNullOrBlank() -> {
                OnlineMatchStore.onlineSongOf(song)?.source
                    ?: song.onlineId.substringBefore('|')
            }
            else -> OnlineMatchStore.get(context, song.key)?.let { online ->
                online.source.ifBlank { online.id.substringBefore('|') }
            }
        }
        if (tabs.any { it.first == source }) source!! else "local"
    }
    // 不用 rememberSaveable：重新打开同一歌手页时也要按当前歌曲来源重新选中
    var selected by remember(artist) { mutableStateOf(initialSource) }
    var states by remember(artist) { mutableStateOf<Map<String, ArtistTab>>(emptyMap()) }
    var sortOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun loadMore(source: String, reset: Boolean) {
        val state = if (reset) ArtistTab() else states[source] ?: ArtistTab()
        if (state.loading || state.end) return
        states = states + (source to state.copy(loading = true, error = null))
        scope.launch {
            val outcome = runCatching { ArtistSongs.onlineSongs(source, artist, state.nextPage) }
            val now = states[source] ?: ArtistTab()
            outcome
                .onSuccess { page ->
                    val keys = now.songs.map { it.key }.toSet()
                    states = states + (
                        source to now.copy(
                            songs = now.songs + page.songs.map { it.toSong() }
                                .filter { it.key !in keys },
                            nextPage = now.nextPage + 1,
                            end = page.isEnd || page.songs.isEmpty(),
                            loading = false,
                            loaded = true
                        )
                        )
                }
                .onFailure { error ->
                    states = states + (
                        source to now.copy(
                            loading = false,
                            loaded = true,
                            end = true,
                            error = error.message ?: "获取失败"
                        )
                        )
                }
        }
    }

    // 首次切到某个音源标签时拉第一页
    LaunchedEffect(artist, selected) {
        if (selected == "local") return@LaunchedEffect
        val state = states[selected]
        if (state == null || !state.loaded) loadMore(selected, reset = true)
    }

    val localSorted = remember(localSongs, sortSettings.mode) { sortSongs(localSongs, sortSettings.mode) }
    val tab = states[selected]
    val songs = if (selected == "local") {
        localSorted
    } else {
        val raw = tab?.songs.orEmpty()
        remember(raw, sortSettings.mode) { sortSongs(raw, sortSettings.mode) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, (source, label) ->
                if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                PlatformTab(
                    text = label,
                    selected = selected == source,
                    onClick = { if (selected != source) selected = source }
                )
            }
        }
        // 顶栏收起后列表内容会贴到标签栏下方，底部留一点背景空白，避免挤在一起
        Spacer(modifier = Modifier.height(8.dp))
        AutoHideToolbar(
            listState = listState,
            modifier = Modifier.weight(1f),
            toolbar = {
                SongListToolbar(
                    count = songs.size,
                    onShufflePlay = {
                        val pool = songs.filter { it.key != currentKey }
                        val pick = pool.randomOrNull() ?: songs.randomOrNull()
                        if (pick != null) onPlay(pick, songs)
                    },
                    onSort = { sortOpen = true },
                    selectionMode = false,
                    onToggleSelection = {}
                )
            }
        ) {
            when {
                selected != "local" && tab != null && tab.loading && tab.songs.isEmpty() ->
                    ArtistHint("正在获取…")
                selected != "local" && tab != null && tab.songs.isEmpty() && tab.error != null ->
                    ArtistHint(tab.error ?: "获取失败")
                songs.isEmpty() ->
                    ArtistHint(if (selected == "local") "本地没有这位歌手的歌曲" else "没有找到这位歌手的歌曲")
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = SongListToolbarHeight,
                        bottom = 24.dp
                    )
                ) {
                    items(count = songs.size, key = { songs[it].key }) { index ->
                        val song = songs[index]
                        SongRow(
                            song = song,
                            selected = song.key == currentKey,
                            selectionMode = false,
                            checked = false,
                            onClick = { onPlay(song, songs) },
                            onPlayNext = { onPlayNext(song) },
                            onMore = { onShowActions(song, songs) }
                        )
                    }
                    if (selected != "local" && tab != null && !tab.end) {
                        item {
                            // 滚到底自动接着拉下一页
                            LaunchedEffect(tab.songs.size) { loadMore(selected, reset = false) }
                            ArtistHint("正在加载更多…")
                        }
                    }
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

@Composable
private fun ArtistHint(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(80.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text = text, color = SaltTheme.colors.subText, fontSize = 13.sp)
    }
}

/**
 * 「查看艺术家主页」：多人合作时先选一个歌手。
 * 复用中央弹窗样式：圆角浮层 + 一行一个歌手名。
 */
@Composable
fun ArtistChoiceDialog(
    names: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(280.dp)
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
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                names.forEach { name ->
                    Text(
                        text = name,
                        color = SaltTheme.colors.text,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSelect(name) }
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}
