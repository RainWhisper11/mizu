package com.rainw.saltui.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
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
    // 点右侧竖三点：打开歌曲操作菜单
    onShowActions: (Song, List<Song>) -> Unit,
    onDragUp: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    onMetrics: (MiniMetrics) -> Unit,
    // 底栏横三点：打开当前播放歌曲的操作菜单
    onShowCurrentActions: () -> Unit,
    onOpenOnlineSearch: () -> Unit = {},
    // 点正在播放的那首歌：直接展开播放页，和媒体库一致
    onOpenPlayer: () -> Unit = {},
    // 联网搜索页盖在上面时禁用本地搜索的返回键，避免一次返回把两层页面一起关掉
    backEnabled: Boolean = true,
    // 直接进联网搜索时不为本地搜索框抢焦点
    autoFocus: Boolean = true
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

    val keyword = query.trim().lowercase()
    val results = remember(keyword, songs) {
        if (keyword.isEmpty()) {
            emptyList()
        } else {
            songs.filter { song ->
                song.title.lowercase().contains(keyword) ||
                    song.artist.lowercase().contains(keyword) ||
                    song.album.lowercase().contains(keyword)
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
                                text = "搜索歌曲、艺术家、专辑",
                                color = SaltTheme.colors.subText,
                                fontSize = 16.sp
                            )
                        }
                        innerTextField()
                    }
                }
            )
            if (query.isNotEmpty()) {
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
                                onClick = onOpenOnlineSearch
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
                text = if (results.isEmpty()) "无结果" else "共 ${results.size} 首",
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
                            if (song.key == currentKey) {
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
