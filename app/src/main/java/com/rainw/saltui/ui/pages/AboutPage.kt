package com.rainw.saltui.ui.pages

import android.content.Intent
import android.net.Uri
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
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.PressRippleArea

/** 关于页：常规设置项样式，右侧灰字是附注，点击打开对应链接 */
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun AboutPage() {
    val context = LocalContext.current
    var showArtDialog by remember { mutableStateOf(false) }
    // 用浏览器打开链接
    val open: (String) -> Unit = { url ->
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://space.bilibili.com/1204994206") },
                    text = "开发者",
                    sub = "望霂",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { showArtDialog = true },
                    text = "原画",
                    sub = "WY & lcl",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://github.com/Moriafly/SaltPlayerSource") },
                    text = "抄袭目标",
                    sub = "Salt Player",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://github.com/Moriafly/SaltUI") },
                    text = "组件库",
                    sub = "SaltUI",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://pd.qq.com/hs/dif60lzrti?b=29&b=29") },
                    text = "音源",
                    sub = "glory",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://gitee.com/rainwhisper11/mizu") },
                    text = "Gitee",
                    sub = "https://gitee.com/rainwhisper11/mizu",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://github.com/RainWhisper11/mizu") },
                    text = "GitHub",
                    sub = "https://github.com/RainWhisper11/mizu",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
    }

    if (showArtDialog) {
        AppOptionDialog(
            title = "负责了一些作画",
            options = listOf(
                "https://space.bilibili.com/3493078392375995" to "WY",
                "https://space.bilibili.com/1148655874" to "lcl"
            ),
            onDismissRequest = { showArtDialog = false },
            onPick = { url -> open(url) }
        )
    }
}
