
package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.OnlineChart
import com.rainw.mizu.desktop.data.OnlineRankings
import com.rainw.mizu.desktop.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 某个榜单已经加载到的数据 */
private data class ChartListData(
    val songs: List<Song> = emptyList(),
    val nextPage: Int = 1,
    val pagesLoaded: Int = 0,
    val isEnd: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null
)

/**
 * 排行榜页（移植自安卓 RankingPage）：两行分页标签（音源分组 + 分组内榜单），
 * 下方是标准媒体列表样式；只提供播放 / 下一首 / 更多，不提供下载键。
 */
@Composable
fun RankingPage(
    currentKey: String?,
    continuousAdd: Boolean,
    onContinuousAdd: (Song) -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit
) {
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { OnlineRankings.ensureLoaded() }

    val groups = OnlineRankings.groups
    var selectedGroupIndex by remember { mutableStateOf(0) }
    var selectedChartIndex by remember { mutableStateOf(0) }
    // 每个榜单的已加载数据按榜单 id 缓存，切回同一个榜单不重新请求
    var chartData by remember { mutableStateOf<Map<String, ChartListData>>(emptyMap()) }

    val safeGroupIndex = selectedGroupIndex.coerceIn(0, (groups.size - 1).coerceAtLeast(0))
    val group = groups.getOrNull(safeGroupIndex)
    val charts = group?.charts.orEmpty()
    val safeChartIndex = selectedChartIndex.coerceIn(0, (charts.size - 1).coerceAtLeast(0))
    val chart = charts.getOrNull(safeChartIndex)

    fun updateChart(id: String, block: (ChartListData) -> ChartListData) {
        val previous = chartData[id] ?: ChartListData()
        chartData = chartData + (id to block(previous))
    }

    fun fetchNextPage(target: OnlineChart) {
        val state = chartData[target.id] ?: ChartListData()
        if (state.loading || state.isEnd) return
        updateChart(target.id) { it.copy(loading = true, error = null) }
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { OnlineRankings.topListDetail(target.rawJson, state.nextPage) }
            }
            outcome.onSuccess { page ->
                val previous = chartData[target.id] ?: ChartListData()
                val keys = previous.songs.map { it.key }.toSet()
                val added = page.songs.map { it.toSong() }.filter { it.key !in keys }
                chartData = chartData + (
                    target.id to previous.copy(
                        songs = previous.songs + added,
                        nextPage = previous.nextPage + 1,
                        pagesLoaded = previous.pagesLoaded + 1,
                        isEnd = page.isEnd || page.songs.isEmpty(),
                        loading = false,
                        loaded = true,
                        error = null
                    )
                    )
            }.onFailure { error ->
                updateChart(target.id) {
                    it.copy(
                        loading = false,
                        loaded = true,
                        error = error.message ?: "加载榜单失败"
                    )
                }
            }
        }
    }

    LaunchedEffect(chart?.id) {
        val target = chart ?: return@LaunchedEffect
        val existing = chartData[target.id]
        if (existing == null || (!existing.loaded && !existing.loading)) {
            fetchNextPage(target)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "排行榜")
        if (groups.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                val hint = when {
                    OnlineRankings.loading -> "正在加载排行榜…"
                    OnlineRankings.error != null -> OnlineRankings.error ?: "获取排行榜失败"
                    OnlineRankings.loaded -> "当前音源没有排行榜"
                    else -> "正在加载排行榜…"
                }
                Text(
                    text = hint,
                    color = SaltTheme.colors.subText,
                    style = SaltTheme.textStyles.sub
                )
            }
        } else {
            // 第一行：音源分组（网易云榜单 / QQ音乐榜单）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp)
                    .padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                groups.forEachIndexed { index, item ->
                    if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                    RankingTab(
                        text = item.title,
                        selected = index == safeGroupIndex,
                        onClick = {
                            if (index != safeGroupIndex) {
                                selectedGroupIndex = index
                                selectedChartIndex = 0
                            }
                        }
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            // 第二行：当前分组下的所有榜单
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                charts.forEachIndexed { index, item ->
                    if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                    RankingTab(
                        text = item.title,
                        selected = index == safeChartIndex,
                        onClick = { selectedChartIndex = index }
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (chart == null) {
                    CenterHint("当前分组没有榜单")
                } else {
                    key(chart.id) {
                        val data = chartData[chart.id] ?: ChartListData()
                        when {
                            data.songs.isEmpty() && (data.loading || !data.loaded) ->
                                CenterHint("正在加载榜单…")
                            data.songs.isEmpty() && data.error != null ->
                                CenterHint(data.error ?: "加载榜单失败")
                            data.songs.isEmpty() ->
                                CenterHint("这个榜单里还没有歌曲")
                            else -> {
                                val listState = rememberLazyListState()
                                LaunchedEffect(
                                    listState,
                                    data.songs.size,
                                    data.isEnd,
                                    data.loading,
                                    chart.id
                                ) {
                                    snapshotFlow {
                                        listState.layoutInfo.visibleItemsInfo
                                            .lastOrNull()?.index ?: -1
                                    }
                                        .map { last -> last >= data.songs.size - 8 }
                                        .distinctUntilChanged()
                                        .collect { nearEnd ->
                                            if (nearEnd && !data.isEnd) fetchNextPage(chart)
                                        }
                                }
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().smoothScroll(listState),
                                    contentPadding = PaddingValues(bottom = 24.dp)
                                ) {
                                    items(
                                        count = data.songs.size,
                                        key = { index -> data.songs[index].key }
                                    ) { index ->
                                        val song = data.songs[index]
                                        SongRow(
                                            song = song,
                                            selected = song.key == currentKey,
                                            onClick = {
                                                if (continuousAdd) onContinuousAdd(song) else onPlay(song, data.songs)
                                            },
                                            onPlayNext = { onPlayNext(song) },
                                            onMore = {
                                                onShowActions(song, data.songs)
                                            },
                                            onAltClick = { onContinuousAdd(song) }
                                        )
                                    }
                                    if (data.loading) {
                                        item(key = "footer-loading") {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 16.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = "正在加载…",
                                                    color = SaltTheme.colors.subText,
                                                    style = SaltTheme.textStyles.sub
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 平台标签：选中项高亮底色 */
@Composable
private fun RankingTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) SaltTheme.colors.highlight.copy(alpha = 0.16f)
                else Color.Transparent
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            color = if (selected) SaltTheme.colors.highlight else SaltTheme.colors.subText,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal
        )
    }
}

@Composable
private fun CenterHint(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            style = SaltTheme.textStyles.sub
        )
    }
}
