package com.rainw.saltui.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.OnlineMusic
import com.rainw.saltui.data.OnlineSearchHistory
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 平台顺序固定：网易云放第一位 */
private val OnlinePlatforms = listOf(
    "wy" to "网易云",
    "kw" to "酷我",
    "tx" to "QQ音乐",
    "kg" to "酷狗"
)

/** 单个平台已经加载到的数据 */
private data class PlatformData(
    val songs: List<Song> = emptyList(),
    val nextPage: Int = 1,
    val pagesLoaded: Int = 0,
    val isEnd: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null
)

/**
 * 联网搜索页：只加载当前选中平台的歌曲，切换平台时按需加载，
 * 一边下滑一边预取下一页；支持流媒体播放与下载。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnlineSearchScreen(
    controller: PlayerController,
    currentKey: String?,
    playerOpen: Boolean,
    onClose: () -> Unit,
    onOpenPlayer: () -> Unit,
    onDragUp: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onMetrics: (MiniMetrics) -> Unit,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    continuousAdd: Boolean = false,
    onContinuousAdd: (Song) -> Unit = {},
    onAddToPlaylist: (Song) -> Unit,
    // 点右侧竖三点：打开歌曲操作菜单
    onShowActions: (Song, List<Song>) -> Unit,
    // 底栏横三点：打开当前播放歌曲的操作菜单
    onShowCurrentActions: () -> Unit,
    // 从本地搜索「回车联网搜索」带过来的关键词：进入后直接搜这个内容
    initialQuery: String = ""
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }

    var query by rememberSaveable { mutableStateOf("") }
    // 已提交的关键词：为空表示还没搜索
    var keyword by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(OnlinePrefs.platform(context)) }
    var states by remember { mutableStateOf<Map<String, PlatformData>>(emptyMap()) }
    // 每次新搜索 +1，用于丢弃过期的返回结果
    var token by remember { mutableStateOf(0) }
    val history = OnlineSearchHistory.entries

    LaunchedEffect(Unit) { OnlineSearchHistory.ensureLoaded(context) }

    BackHandler(enabled = !playerOpen) { onClose() }

    // 展开播放页时退出输入焦点，否则光标和拖动水滴会跟到播放页上
    LaunchedEffect(playerOpen) {
        if (playerOpen) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }

    LaunchedEffect(Unit) {
        delay(200)
        // 带着关键词进来时直接停在结果页，不抢焦点、不弹键盘
        if (initialQuery.isBlank()) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
    }

    // 从本地搜索跳过来：用带过来的内容直接开始搜索（后续翻页由 keyword 变化自动触发）
    LaunchedEffect(Unit) {
        val kw = initialQuery.trim()
        if (kw.isNotEmpty()) {
            query = kw
            keyword = kw
            OnlineSearchHistory.record(context, kw)
        }
    }

    fun update(source: String, block: (PlatformData) -> PlatformData) {
        states = states + (source to block(states[source] ?: PlatformData()))
    }

    // 拉取某个平台的下一页；targetPages 用于首屏连拉两页
    fun fetchPage(source: String, kw: String, targetPages: Int) {
        val current = token
        val state = states[source] ?: PlatformData()
        if (state.loading || state.isEnd) return
        update(source) { it.copy(loading = true, error = null) }
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { OnlineMusic.searchPlatform(source, kw, state.nextPage) }
            }
            if (token != current) return@launch
            var needMore = false
            outcome
                .onSuccess { page ->
                    update(source) { data ->
                        val keys = data.songs.map { it.key }.toSet()
                        val added = page.songs.map { it.toSong() }.filter { it.key !in keys }
                        data.copy(
                            songs = data.songs + added,
                            nextPage = data.nextPage + 1,
                            pagesLoaded = data.pagesLoaded + 1,
                            isEnd = page.isEnd || page.songs.isEmpty(),
                            loading = false,
                            loaded = true
                        )
                    }
                    val now = states[source]
                    needMore = now != null && !now.isEnd && now.pagesLoaded < targetPages
                }
                .onFailure { error ->
                    update(source) {
                        it.copy(
                            loading = false,
                            loaded = true,
                            isEnd = true,
                            error = error.message ?: "搜索失败"
                        )
                    }
                }
            if (needMore) fetchPage(source, kw, targetPages)
        }
    }

    // 首次搜索 / 切到没加载过的平台：拉两页
    LaunchedEffect(keyword, selected) {
        if (keyword.isBlank()) return@LaunchedEffect
        val state = states[selected]
        if (state == null || !state.loaded) fetchPage(selected, keyword, targetPages = 2)
    }

    val startSearch: (String) -> Unit = { text ->
        val kw = text.trim()
        if (kw.isNotEmpty()) {
            token += 1
            keyword = kw
            OnlineSearchHistory.record(context, kw)
            states = emptyMap()
            keyboard?.hide()
            fetchPage(selected, kw, targetPages = 2)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
            // 点空白处 / 列表任意位置都退出输入焦点，避免键盘收起后还留着光标和拖动水滴
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlyphButton(glyph = Glyph.Back, onClick = onClose)
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(
                    color = SaltTheme.colors.text,
                    fontSize = 16.sp
                ),
                cursorBrush = SolidColor(SaltTheme.colors.highlight),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { startSearch(query) }),
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
                    .focusRequester(focusRequester)
                    .background(
                        color = SaltTheme.colors.subBackground,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                decorationBox = { innerTextField ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = "联网搜索歌曲、歌手...",
                                color = SaltTheme.colors.subText,
                                fontSize = 16.sp
                            )
                        }
                        innerTextField()
                    }
                }
            )
            // 清除键：与本地搜索一致，淡入淡出 + 横向展开/收起，输入框宽度跟着平滑变化
            AnimatedVisibility(
                visible = query.isNotEmpty(),
                enter = fadeIn(tween(160)) + expandHorizontally(
                    animationSpec = tween(180),
                    expandFrom = Alignment.End
                ),
                exit = fadeOut(tween(120)) + shrinkHorizontally(
                    animationSpec = tween(180),
                    shrinkTowards = Alignment.End
                )
            ) {
                GlyphButton(glyph = Glyph.Close, onClick = { query = "" })
            }
        }

        if (keyword.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnlinePlatforms.forEachIndexed { index, (source, label) ->
                    if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                    PlatformTab(
                        text = label,
                        selected = selected == source,
                        onClick = {
                            if (selected != source) {
                                selected = source
                                OnlinePrefs.setPlatform(context, source)
                            }
                        }
                    )
                }
            }
        }

        AnimatedContent(
            targetState = selected,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                val forward = OnlinePlatforms.indexOfFirst { it.first == targetState } >
                    OnlinePlatforms.indexOfFirst { it.first == initialState }
                (
                    slideInHorizontally(
                        animationSpec = tween(260, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
                    ) { if (forward) it / 3 else -it / 3 } +
                        fadeIn(tween(220))
                    ) togetherWith (
                    slideOutHorizontally(
                        animationSpec = tween(260, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
                    ) { if (forward) -it / 3 else it / 3 } +
                        fadeOut(tween(180))
                    )
            },
            label = "platformSwitch"
        ) { source ->
            val data = states[source] ?: PlatformData()
            Column(modifier = Modifier.fillMaxSize()) {
                when {
                    keyword.isBlank() -> {
                        if (history.isEmpty()) {
                            CenterHint("输入搜索内容后确认，从网络音源搜索")
                        } else {
                            OnlineHistoryList(
                                entries = history,
                                onSelect = { kw ->
                                    query = kw
                                    startSearch(kw)
                                },
                                onRemove = { OnlineSearchHistory.remove(context, it) },
                                onClear = { OnlineSearchHistory.clear(context) }
                            )
                        }
                    }
                    data.loading && data.songs.isEmpty() -> CenterHint("正在搜索…")
                    data.error != null && data.songs.isEmpty() -> CenterHint(data.error ?: "搜索失败")
                    data.songs.isEmpty() -> CenterHint("没有搜索到结果")
                    else -> {
                        Spacer(modifier = Modifier.height(6.dp))
                        val listState = rememberLazyListState()
                        // 距离底部还有 8 条时就开始取下一页，尽量不出现卡住
                        LaunchedEffect(listState, data.songs.size, data.isEnd, data.loading) {
                            snapshotFlow {
                                listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                            }
                                .map { last -> last >= data.songs.size - 8 }
                                .distinctUntilChanged()
                                .collect { nearEnd ->
                                    if (nearEnd && keyword.isNotBlank()) {
                                        val pages = states[source]?.pagesLoaded ?: 0
                                        fetchPage(source, keyword, pages + 1)
                                    }
                                }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .imePadding(),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            items(
                                count = data.songs.size,
                                key = { data.songs[it].key }
                            ) { index ->
                                val song = data.songs[index]
                                SongRow(
                                    song = song,
                                    selected = song.key == currentKey,
                                    onClick = {
                                        focusManager.clearFocus()
                                        keyboard?.hide()
                                        if (continuousAdd) {
                                            onContinuousAdd(song)
                                        } else if (song.key == currentKey) {
                                            // 点正在播放的歌：直接展开播放页，和媒体库一致
                                            onOpenPlayer()
                                        } else {
                                            onPlay(song, data.songs)
                                        }
                                    },
                                    onPlayNext = { onPlayNext(song) },
                                    onAddToPlaylist = { onAddToPlaylist(song) },
                                    onMore = { onShowActions(song, data.songs) }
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

        // 底栏：联网搜索到的歌曲同样可以播放 / 展开播放器
        // 键盘弹起时藏掉，收起时从下方滑入
        ImeAwareBottomBar {
            MiniPlayerBar(
                controller = controller,
                onOpen = onOpenPlayer,
                onDragUp = onDragUp,
                onDragEnd = onDragEnd,
                onMetrics = onMetrics,
                onMore = onShowCurrentActions
            )
        }
    }
}

/** 平台标签：选中时用高亮色调的圆角底（歌单页的本地 / 网易云标签也复用） */
@Composable
internal fun PlatformTab(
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
            .background(
                if (selected) accent.copy(alpha = 0.14f) else SaltTheme.colors.subBackground
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 14.dp, vertical = 7.dp)
    )
}

/** 联网搜索页未输入关键词时展示的历史记录：点条目直接搜索，右侧可单条删除或一键清空 */
@Composable
private fun ColumnScope.OnlineHistoryList(
    entries: List<String>,
    onSelect: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "搜索记录",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "清空",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClear
                )
                .padding(horizontal = 4.dp, vertical = 2.dp)
        )
    }
    LazyColumn(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .imePadding(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(entries, key = { it }) { kw ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelect(kw) }
                    )
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlyphIcon(glyph = Glyph.History, color = SaltTheme.colors.subText)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = kw,
                    color = SaltTheme.colors.text,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { onRemove(kw) }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    GlyphIcon(glyph = Glyph.Close, color = SaltTheme.colors.subText)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.CenterHint(text: String) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            style = SaltTheme.textStyles.sub
        )
    }
}
