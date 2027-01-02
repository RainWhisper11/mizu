package com.rainw.saltui.ui.pages

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.ItemButton
import com.moriafly.salt.ui.ItemTip
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.moriafly.salt.ui.dialog.BottomSheetDialog
import com.rainw.saltui.data.LibraryState
import com.rainw.saltui.data.ListenStatsAccess
import com.rainw.saltui.data.SortMode
import com.rainw.saltui.data.SortSettings
import com.rainw.saltui.data.Song
import com.rainw.saltui.data.sortSongs
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.SongRow

@OptIn(UnstableSaltUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryPage(
    library: LibraryState,
    currentKey: String?,
    sortSettings: SortSettings,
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
    onShowActions: (Song, List<Song>) -> Unit,
    // 空媒体库提示里的三个入口
    onOpenFolderSettings: () -> Unit,
    onLoginNetease: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val context = LocalContext.current
    val permission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }
    var granted by remember {
        mutableStateOf(
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        )
    }
    var requested by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { result ->
        granted = result
    }

    LaunchedEffect(Unit) {
        // 判空看本地歌曲：只有联网歌曲时也要正常扫描本地库
        if (!library.loading && library.localSongs.isEmpty()) library.reload()
        if (library.folders.isEmpty() && !granted && !requested) {
            requested = true
            launcher.launch(permission)
        }
    }

    LaunchedEffect(granted) {
        if (granted && !library.loading && library.localSongs.isEmpty()) library.reload()
    }

    val statsRevision = ListenStatsAccess.store?.revision ?: 0
    val songs = remember(library.songs, sortSettings.mode, statsRevision) {
        sortSongs(library.songs, sortSettings.mode)
    }
    val needsPermission = library.folders.isEmpty() && !granted
    var sortOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    when {
        needsPermission -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(text = "需要读取音频权限", modifier = Modifier.padding(bottom = 8.dp))
                ItemTip(text = "授予 READ_MEDIA_AUDIO 后即可显示本地媒体库。也可在设置中添加媒体文件夹作为白名单。")
                ItemButton(onClick = { launcher.launch(permission) }, text = "授权")
            }
        }

        library.loading && songs.isEmpty() -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(text = "正在扫描媒体库…", color = SaltTheme.colors.subText)
            }
        }

        songs.isEmpty() -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(text = "无文件", color = SaltTheme.colors.subText, fontSize = 15.sp)
                Spacer(modifier = Modifier.height(12.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.Center,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    EmptyHintLink(text = "在设置中添加本地文件夹", onClick = onOpenFolderSettings)
                    Text(text = "、", color = SaltTheme.colors.subText, fontSize = 14.sp)
                    EmptyHintLink(text = "登录网易云账号", onClick = onLoginNetease)
                    Text(text = "或", color = SaltTheme.colors.subText, fontSize = 14.sp)
                    EmptyHintLink(text = "直接搜索歌曲", onClick = onOpenSearch)
                }
                if (library.message.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = library.message,
                        color = SaltTheme.colors.subText,
                        style = SaltTheme.textStyles.sub
                    )
                }
            }
        }

        else -> {
            AutoHideToolbar(
                listState = listState,
                modifier = Modifier.fillMaxSize(),
                toolbar = {
                    SongListToolbar(
                        count = songs.size,
                        onShufflePlay = { onShufflePlay(songs) },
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
                                    else -> onPlay(song, songs)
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

/** 空媒体库提示里的可点击入口：高亮色、无按压背景 */
@Composable
private fun EmptyHintLink(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        color = SaltTheme.colors.highlight,
        fontSize = 14.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 2.dp, vertical = 2.dp)
    )
}

