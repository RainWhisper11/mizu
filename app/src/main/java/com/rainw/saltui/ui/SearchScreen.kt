package com.rainw.saltui.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.PlayerController
import com.rainw.saltui.data.Song
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(
    songs: List<Song>,
    controller: PlayerController,
    currentKey: String?,
    onClose: () -> Unit,
    onPlay: (Song) -> Unit,
    onPlayNext: (Song) -> Unit,
    continuousAdd: Boolean = false,
    onContinuousAdd: (Song) -> Unit = {},
    // 点右侧竖三点：打开歌曲操作菜单
    onShowActions: (Song, List<Song>) -> Unit,
    onDragUp: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onMetrics: (MiniMetrics) -> Unit,
    // 底栏横三点：打开当前播放歌曲的操作菜单
    onShowCurrentActions: () -> Unit,
    // 打开联网搜索：传当前输入内容（空字符串表示只打开页面）
    onOpenOnlineSearch: (String) -> Unit = {},
    // 点正在播放的那首歌：直接展开播放页，和媒体库一致
    onOpenPlayer: () -> Unit = {},
    // 联网搜索页盖在上面时禁用本地搜索的返回键，避免一次返回把两层页面一起关掉
    backEnabled: Boolean = true,
    // 直接进联网搜索时不为本地搜索框抢焦点
    autoFocus: Boolean = true,
    // 搜索框空提示：媒体库/歌单/播放记录会显示各自的范围
    placeholder: String = "搜索歌曲、艺术家、专辑"
) {
    var query by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    BackHandler(enabled = backEnabled) { onClose() }

    LaunchedEffect(Unit) {
        if (!autoFocus) return@LaunchedEffect
        // 等滑入动画开始后再请求焦点，避免输入法被界面切换打断
        delay(200)
        focusRequester.requestFocus()
        keyboard?.show()
    }

    val keyword = normalizeForSearch(query.trim())
    val results = remember(keyword, songs) {
        if (keyword.isEmpty()) {
            emptyList()
        } else {
            songs.filter { song ->
                normalizeForSearch(song.title).contains(keyword) ||
                    normalizeForSearch(song.artist).contains(keyword) ||
                    normalizeForSearch(song.album).contains(keyword)
            }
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
                // 回车：本地没搜到结果时直接跳联网搜索，有结果时什么都不做
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (keyword.isNotEmpty() && results.isEmpty()) {
                            onOpenOnlineSearch(query.trim())
                        }
                    }
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        ) {
                            if (keyword.isNotEmpty() && results.isEmpty()) {
                                onOpenOnlineSearch(query.trim())
                            }
                            true
                        } else {
                            false
                        }
                    }
                    .background(
                        color = SaltTheme.colors.subBackground,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                decorationBox = { innerTextField ->
                    Box {
                        if (query.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = SaltTheme.colors.subText,
                                fontSize = 16.sp
                            )
                        }
                        innerTextField()
                    }
                }
            )
            // 清除键：淡入淡出，并横向展开/收起，让输入框宽度跟着平滑变化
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
                GlyphButton(
                    glyph = Glyph.Close,
                    onClick = { query = "" }
                )
            }
        }
        if (keyword.isEmpty()) {
            // 未输入时不展示任何内容，只在中央提示可搜索的歌曲数
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .imePadding(),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "在 ${songs.size} 首歌曲中搜索",
                        color = SaltTheme.colors.subText,
                        style = SaltTheme.textStyles.sub
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { onOpenOnlineSearch("") }
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "前往联网搜索",
                            color = SaltTheme.colors.highlight,
                            style = SaltTheme.textStyles.sub
                        )
                        GlyphIcon(
                            glyph = Glyph.Chevron,
                            color = SaltTheme.colors.highlight,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        } else {
            Text(
                text = if (results.isEmpty()) {
                    "无结果，回车以在网络中搜索"
                } else {
                    "共 ${results.size} 首"
                },
                color = SaltTheme.colors.subText,
                style = SaltTheme.textStyles.sub,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .imePadding(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(
                    count = results.size,
                    key = { results[it].key }
                ) { index ->
                    val song = results[index]
                    SongRow(
                        song = song,
                        selected = song.key == currentKey,
                        onClick = {
                            focusManager.clearFocus()
                            keyboard?.hide()
                            if (continuousAdd) {
                                onContinuousAdd(song)
                            } else if (song.key == currentKey) {
                                // 正在播放：只展开播放页，不重播、也不关搜索页
                                onOpenPlayer()
                            } else {
                                // 播放后停留在搜索结果，方便连着挑歌
                                onPlay(song)
                            }
                        },
                        onPlayNext = { onPlayNext(song) },
                        onMore = { onShowActions(song, results) }
                    )
                }
            }
        }

        // 底栏：搜索结果页同样可以播放 / 展开播放器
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
private fun normalizeForSearch(text: String): String {
    if (text.isEmpty()) return ""
    val base = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
        .lowercase()
    return buildString(base.length) {
        base.forEach { ch -> append(CjkVariantMap[ch] ?: ch) }
    }
}
