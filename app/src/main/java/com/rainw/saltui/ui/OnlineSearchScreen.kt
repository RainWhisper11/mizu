package com.rainw.saltui.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.MediaFolderStore
import com.rainw.saltui.data.OnlineDownloader
import com.rainw.saltui.data.OnlineMusic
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
    onDownloaded: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    var query by rememberSaveable { mutableStateOf("") }
    // 已提交的关键词：为空表示还没搜索
    var keyword by rememberSaveable { mutableStateOf("") }
    var selected by remember { mutableStateOf(OnlinePrefs.platform(context)) }
    var states by remember { mutableStateOf<Map<String, PlatformData>>(emptyMap()) }
    // 每次新搜索 +1，用于丢弃过期的返回结果
    var token by remember { mutableStateOf(0) }
    // 下载目录选择
    var pickingSong by remember { mutableStateOf<Song?>(null) }
    var pickTargets by remember { mutableStateOf<List<MediaFolderStore.DownloadTarget>>(emptyList()) }

    BackHandler(enabled = !playerOpen) { onClose() }

    LaunchedEffect(Unit) {
        delay(200)
        focusRequester.requestFocus()
        keyboard?.show()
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
            states = emptyMap()
            keyboard?.hide()
            fetchPage(selected, kw, targetPages = 2)
        }
    }

    val startDownload: (Song, MediaFolderStore.DownloadTarget) -> Unit = { song, target ->
        scope.launch {
            val outcome = runCatching { OnlineDownloader.download(context, song, target) }
            outcome
                .onSuccess {
                    Toast.makeText(context, "已下载到 ${target.label}", Toast.LENGTH_SHORT).show()
                    onDownloaded()
                }
                .onFailure {
                    Toast.makeText(
                        context,
                        "下载失败：${it.message ?: "未知错误"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
        }
    }

    val requestDownload: (Song) -> Unit = { song ->
        val targets = MediaFolderStore.downloadTargets(context)
        when {
            targets.isEmpty() -> Toast.makeText(
                context,
                "请先在设置里添加媒体文件夹",
                Toast.LENGTH_SHORT
            ).show()

            targets.size == 1 -> startDownload(song, targets.first())
            else -> {
                pickTargets = targets
                pickingSong = song
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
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
            if (query.isNotEmpty()) {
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
                    keyword.isBlank() -> CenterHint("输入搜索内容后确认，从网络音源搜索")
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
                                    onClick = { onPlay(song, data.songs) },
                                    onPlayNext = { onPlayNext(song) },
                                    onDownload = { requestDownload(song) }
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
        MiniPlayerBar(
            controller = controller,
            onOpen = onOpenPlayer,
            onDragUp = onDragUp,
            onDragEnd = onDragEnd,
            onMetrics = onMetrics
        )
    }

    // 多个下载目录（或含子目录）：弹底部菜单选择
    val songToPick = pickingSong
    if (songToPick != null) {
        AppBottomSheet(onDismissRequest = {
            pickingSong = null
            pickTargets = emptyList()
        }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.55f)
                    .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .background(SaltTheme.colors.popup)
                    .navigationBarsPadding()
                    .padding(bottom = 10.dp)
            ) {
                Text(
                    text = "选择下载目录",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .height(1.dp)
                        .background(SaltTheme.colors.stroke)
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 6.dp)
                ) {
                    pickTargets.forEach { target ->
                        Text(
                            text = target.label,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    pickingSong = null
                                    pickTargets = emptyList()
                                    startDownload(songToPick, target)
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 平台标签：选中时用高亮色调的圆角底 */
@Composable
private fun PlatformTab(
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
