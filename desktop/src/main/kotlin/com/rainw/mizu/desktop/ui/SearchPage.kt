@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.LibraryStore
import com.rainw.mizu.desktop.data.NeteaseOnline
import com.rainw.mizu.desktop.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 联网搜索每页条数 */
private const val OnlineSearchPageSize = 30

/**
 * 独立搜索页：顶部搜索框自动聚焦，输入时在本地曲库中搜索；
 * 本地没有结果（或在结果区点联网搜索）时请求网易云接口并展示网络歌曲。
 */
@Composable
fun SearchPage(
    library: LibraryStore,
    currentKey: String?,
    defaultOnlineSearch: Boolean = false,
    continuousAdd: Boolean = false,
    onContinuousAdd: (Song) -> Unit = {},
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onShowActions: (Song, List<Song>) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focusRequester.requestFocus() }
    }

    val all = library.sortedSongs
    val keyword = normalizeForSearch(query.trim())
    // 预先归一化一遍，避免每次输入都重新处理整库文本
    val indexed = remember(all) {
        all.map { song ->
            song to normalizeForSearch("${song.title}\n${song.artist}\n${song.album}")
        }
    }
    val results = remember(keyword, indexed) {
        if (keyword.isEmpty()) emptyList() else indexed.filter { it.second.contains(keyword) }.map { it.first }
    }

    // 联网搜索结果：onlineQuery 非空表示当前展示的是网络结果
    var onlineQuery by remember { mutableStateOf<String?>(null) }
    var onlineSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var onlineLoading by remember { mutableStateOf(false) }
    var onlineLoadingMore by remember { mutableStateOf(false) }
    var onlineError by remember { mutableStateOf<String?>(null) }
    var onlineEnd by remember { mutableStateOf(false) }
    var onlineOffset by remember { mutableIntStateOf(0) }
    var onlineRequest by remember { mutableIntStateOf(0) }

    fun resetOnline() {
        onlineRequest++
        onlineQuery = null
        onlineSongs = emptyList()
        onlineLoading = false
        onlineLoadingMore = false
        onlineError = null
        onlineEnd = false
        onlineOffset = 0
    }

    fun searchOnline(keywordText: String) {
        val trimmed = keywordText.trim()
        if (trimmed.isEmpty()) return
        val request = ++onlineRequest
        focusManager.clearFocus()
        onlineQuery = trimmed
        onlineSongs = emptyList()
        onlineLoading = true
        onlineLoadingMore = false
        onlineError = null
        onlineEnd = false
        onlineOffset = 0
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    NeteaseOnline.search(trimmed, limit = OnlineSearchPageSize, offset = 0)
                }
            }
            if (request != onlineRequest) return@launch
            outcome
                .onSuccess { list ->
                    onlineSongs = list.map { it.toSong() }
                    onlineOffset = list.size
                    onlineEnd = list.size < OnlineSearchPageSize
                }
                .onFailure { error ->
                    onlineError = error.message ?: "搜索失败"
                }
            onlineLoading = false
        }
    }

    fun loadMoreOnline() {
        val keywordText = onlineQuery ?: return
        if (onlineLoading || onlineLoadingMore || onlineEnd) return
        val request = onlineRequest
        onlineLoadingMore = true
        onlineError = null
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    NeteaseOnline.search(
                        keywordText,
                        limit = OnlineSearchPageSize,
                        offset = onlineOffset
                    )
                }
            }
            if (request != onlineRequest) return@launch
            outcome
                .onSuccess { list ->
                    val known = onlineSongs.map { it.key }.toSet()
                    onlineSongs = onlineSongs + list.map { it.toSong() }.filter { it.key !in known }
                    onlineOffset += list.size
                    onlineEnd = list.size < OnlineSearchPageSize
                }
                .onFailure { error ->
                    onlineError = error.message ?: "加载失败"
                }
            onlineLoadingMore = false
        }
    }

    val clearAndReset: (String) -> Unit = { value ->
        query = value
        if (onlineQuery != null) resetOnline()
    }

    val submit: () -> Unit = {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            if (defaultOnlineSearch || onlineQuery != null || results.isEmpty()) {
                searchOnline(trimmed)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { focusManager.clearFocus() }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .pageTitleTransition()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.subBackground)
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlyphIcon(
                        glyph = Glyph.Search,
                        color = SaltTheme.colors.subText,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                text = "搜索歌曲、艺术家、专辑",
                                color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                                fontSize = 14.sp,
                                maxLines = 1
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = clearAndReset,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = SaltTheme.colors.text,
                                fontSize = 14.sp,
                                fontFamily = AppFontFamily
                            ),
                            cursorBrush = SolidColor(SaltTheme.colors.highlight),
                            modifier = Modifier
                                .fillMaxWidth()
                                .trackTextInputFocus()
                                .focusRequester(focusRequester)
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown &&
                                        (event.key == Key.Enter || event.key == Key.NumPadEnter)
                                    ) {
                                        submit()
                                        true
                                    } else {
                                        false
                                    }
                                }
                        )
                    }
                    if (query.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        GlyphButton(
                            glyph = Glyph.Close,
                            onClick = { clearAndReset("") },
                            size = 24.dp,
                            iconSize = 14.dp,
                            tint = SaltTheme.colors.subText
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            ToolbarButton(
                glyph = Glyph.Search,
                text = "联网搜索",
                enabled = keyword.isNotEmpty() && !onlineLoading,
                onClick = { searchOnline(query) }
            )
        }

        val showingOnline = onlineQuery != null
        if (!showingOnline && keyword.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "在 ${all.size} 首歌曲中搜索",
                        color = SaltTheme.colors.subText,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "按回车可在网易云音乐中联网搜索",
                        color = SaltTheme.colors.subText.copy(alpha = 0.7f),
                        fontSize = 12.sp
                    )
                }
            }
        } else if (showingOnline) {
            val activeQuery = onlineQuery.orEmpty()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        onlineLoading -> "正在网易云音乐中搜索「$activeQuery」…"
                        onlineError != null -> "搜索失败：$onlineError"
                        onlineSongs.isEmpty() -> "网易云音乐没有找到「$activeQuery」相关歌曲"
                        else -> "网易云音乐 · 共 ${onlineSongs.size} 首"
                    },
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(10.dp))
                if (onlineError != null && !onlineLoading) {
                    GlyphButton(
                        glyph = Glyph.Refresh,
                        onClick = { searchOnline(activeQuery) },
                        size = 26.dp,
                        iconSize = 16.dp,
                        tint = SaltTheme.colors.highlight
                    )
                }
                if (!onlineLoading && onlineSongs.isEmpty()) {
                    Text(
                        text = "返回本地结果",
                        color = SaltTheme.colors.highlight,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { resetOnline() }
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }
            val listState = rememberLazyListState()
            val nearEnd by remember(listState) {
                androidx.compose.runtime.derivedStateOf {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                    last >= onlineSongs.lastIndex - 2
                }
            }
            LaunchedEffect(nearEnd, onlineSongs.size) {
                if (nearEnd && onlineSongs.isNotEmpty() && !onlineEnd) loadMoreOnline()
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f).smoothScroll(listState),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = onlineSongs,
                    key = { _, song -> song.key }
                ) { _, song ->
                    SongRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = {
                            if (continuousAdd) onContinuousAdd(song) else onPlay(song, onlineSongs)
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, onlineSongs) },
                        onAltClick = { onContinuousAdd(song) }
                    )
                }
                if (onlineLoadingMore) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "正在加载更多…", color = SaltTheme.colors.subText, fontSize = 12.sp)
                        }
                    }
                } else if (!onlineEnd && onlineSongs.isNotEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "加载更多",
                                color = SaltTheme.colors.highlight,
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = { loadMoreOnline() }
                                    )
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (results.isEmpty()) {
                        "无结果，回车以在网络中搜索"
                    } else {
                        "共 ${results.size} 首"
                    },
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                if (results.isNotEmpty()) {
                    Text(
                        text = "在网易云中搜索",
                        color = SaltTheme.colors.highlight,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { searchOnline(query) }
                            )
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    )
                }
            }
            val listState = rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f).smoothScroll(listState),
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 16.dp)
            ) {
                itemsIndexed(
                    items = results,
                    key = { _, song -> song.key }
                ) { _, song ->
                    SongRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = {
                            focusManager.clearFocus()
                            if (continuousAdd) onContinuousAdd(song) else onPlay(song, results)
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, results) },
                        onAltClick = { onContinuousAdd(song) }
                    )
                }
            }
        }
    }
}

/**
 * 中日同字异形对照表：每组两个字符，第二个是日文字形，搜索时归一成第一个（中文写法）。
 * 例如输入「乐」能搜到标题写作「楽」的歌。
 */
private val CjkVariantGroups = listOf(
    "乐楽 气気 图図 广広 卖売 读読 驿駅 圆円 艺芸 举挙 稻稲 步歩 边辺 变変 发発 对対 经経 续続 单単 战戦",
    "龙竜 铁鉄 钱銭 传伝 佛仏 假仮 价価 归帰 围囲 德徳 惠恵 恶悪 压圧 团団 转転 曾曽 增増 藏蔵 每毎",
    "岁歳 两両 户戸 观観 权権 释釈 择択 泽沢 译訳 说説 强強 专専 脑脳 劳労 荣栄 营営 为為 无無 处処",
    "儿児 剑剣 验験 险険 检検 劝勧 欢歓 听聴 质質 买買 员員 损損 报報 执執 势勢 热熱 认認 让譲 讲講",
    "谈談 话話 语語 门門 问問 闻聞 间間 关関 开開 东東 车車 鸟鳥 鱼魚 黑黒 类類 历歴 杀殺 杂雑 册冊",
    "净浄 凉涼 况況 泪涙 涩渋 满満 滨浜 烧焼 场場 伤傷 严厳 丧喪 个個 丰豊 临臨 丽麗 业業 丝糸 乔喬"
)

private val CjkVariantMap: Map<Char, Char> = buildMap {
    CjkVariantGroups.forEach { line ->
        line.trim().split(" ").forEach { pair ->
            if (pair.length == 2) put(pair[1], pair[0])
        }
    }
}

/** 搜索归一：先做 NFKC（全角、兼容汉字），再把常见日文字形换成中文写法，最后转小写 */
internal fun normalizeForSearch(text: String): String {
    if (text.isEmpty()) return ""
    val base = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
        .lowercase()
    return buildString(base.length) {
        base.forEach { ch -> append(CjkVariantMap[ch] ?: ch) }
    }
}
