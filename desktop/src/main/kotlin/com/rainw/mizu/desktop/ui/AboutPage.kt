
package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import java.awt.Desktop
import java.net.URI

/** 关于页内容：与安卓端关于页一致，Windows 上在组件库下方额外显示字体项 */
@Composable
fun AboutPageContent() {
    var showArtDialog by remember { mutableStateOf(false) }
    // 用系统浏览器打开链接
    val open: (String) -> Unit = { url ->
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
        }
    }
    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    LazyColumn(
            modifier = Modifier.fillMaxSize().smoothScroll(rememberLazyListState()),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            item {
                SettingRow(
                    title = "作者",
                    sub = "望霂",
                    onClick = { open("https://space.bilibili.com/1204994206") }
                )
            }
            item {
                SettingRow(
                    title = "原画",
                    sub = "WY & lcl",
                    onClick = { showArtDialog = true }
                )
            }
            item {
                SettingRow(
                    title = "音源",
                    sub = "glory",
                    onClick = { open("https://pd.qq.com/hs/dif60lzrti?b=29&b=29") }
                )
            }
            item {
                SettingRow(
                    title = "组件库",
                    sub = "SaltUI",
                    onClick = { open("https://github.com/Moriafly/SaltUI") }
                )
            }
            if (isWindows) {
                item {
                    SettingRow(
                        title = "字体",
                        sub = "MiSans（小米字体，免费商用）",
                        onClick = null
                    )
                }
            }
            item {
                SettingRow(
                    title = "抄袭目标",
                    sub = "Salt Player",
                    onClick = { open("https://github.com/Moriafly/SaltPlayerSource") }
                )
            }
            item {
                SettingRow(
                    title = "Gitee",
                    sub = "https://gitee.com/rainwhisper11/mizu",
                    onClick = { open("https://gitee.com/rainwhisper11/mizu") }
                )
            }
            item {
                SettingRow(
                    title = "GitHub",
                    sub = "https://github.com/RainWhisper11/mizu",
                    onClick = { open("https://github.com/RainWhisper11/mizu") }
                )
            }
        }
    if (showArtDialog) {
        AppDialog(onDismiss = { showArtDialog = false }) { close ->
            Column(
                modifier = Modifier
                    .width(300.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(vertical = 16.dp)
            ) {
                Text(
                    text = "负责了一些作画",
                    color = SaltTheme.colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Spacer(modifier = Modifier.height(8.dp))
                listOf(
                    "https://space.bilibili.com/3493078392375995" to "WY",
                    "https://space.bilibili.com/1148655874" to "lcl"
                ).forEach { (url, label) ->
                    HoverRow(
                        onClick = {
                            open(url)
                            close()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = label,
                            color = SaltTheme.colors.text,
                            fontSize = 15.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 侧栏独立关于页：标题栏 + 关于内容 */
@Composable
fun AboutPage() {
    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "关于")
        AboutPageContent()
    }
}
