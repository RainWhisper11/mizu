package com.rainw.saltui.ui.pages

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.ItemButton
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.ui.AppBottomSheetItem
import com.rainw.saltui.ui.AppBottomSheetList
import com.rainw.saltui.ui.DebugFlags
import com.rainw.saltui.ui.PressRippleArea

/** 功能调试：放一些只在排查问题时才用的入口 */
@OptIn(UnstableSaltUiApi::class)
@Composable
fun DebugPage(
    onTriggerUpdate: () -> Unit,
    onClearPlayback: () -> Unit,
    onDedupeSongs: () -> Unit
) {
    val context = LocalContext.current
    var sheetOpen by remember { mutableStateOf(false) }
    if (sheetOpen) {
        BottomSheetTest { sheetOpen = false }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { SectionTitle(text = "更新") }
        item {
            PressRippleArea {
                ItemButton(
                    onClick = onTriggerUpdate,
                    text = "手动触发更新弹窗"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "播放") }
        item {
            PressRippleArea {
                ItemButton(
                    onClick = onClearPlayback,
                    text = "清除播放状态"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "播放器背景") }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = DebugFlags.experimentalPlayerBackground,
                    onChange = { DebugFlags.setExperimentalPlayerBackground(context, it) },
                    text = "实验性播放器背景优化",
                    sub = "还没研究明白背景该怎么做"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "媒体库") }
        item {
            PressRippleArea {
                ItemButton(
                    onClick = onDedupeSongs,
                    text = "去除重复歌曲"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "底部菜单") }
        item {
            PressRippleArea {
                ItemButton(
                    onClick = { sheetOpen = true },
                    text = "底部菜单测试"
                )
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "界面拾取") }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = DebugFlags.showBounds,
                    onChange = { DebugFlags.setShowBounds(context, it) },
                    text = "显示组件边框",
                    sub = "用淡红色细框描出当前所有 Composable 节点"
                )
            }
        }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = DebugFlags.bubbleEnabled,
                    onChange = { DebugFlags.setBubbleEnabled(context, it) },
                    text = "显示拾取浮窗",
                    sub = "灰块→点击变蓝进入拾取，之后点任意位置把界面信息复制到剪贴板"
                )
            }
        }
        item { ItemSpacer() }
    }
}

/** 底部菜单测试：验证标题下的分割线、锁定高度与内容区滚动 */
@Composable
private fun BottomSheetTest(onDismiss: () -> Unit) {
    AppBottomSheetList(title = "底部菜单测试", onDismiss = onDismiss) {
        repeat(12) { index ->
            AppBottomSheetItem(onClick = onDismiss) {
                Text(
                    text = "测试项 ${index + 1}",
                    fontSize = 15.sp,
                    color = SaltTheme.colors.text,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
