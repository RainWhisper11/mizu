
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
import androidx.compose.foundation.text.selection.SelectionContainer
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

/** 桌面端使用的开源组件与资源：名称 / 许可证 / 项目地址 / 许可证全文文件（resources/licenses/ 下，null 表示无全文仅跳转） */
data class LicenseEntry(val name: String, val license: String, val url: String, val file: String?)

/** 许可详情子页当前展示的组件 */
var licenseDetailEntry by mutableStateOf<LicenseEntry?>(null)

private val DesktopLicenses = listOf(
    LicenseEntry("Kotlin 标准库与协程", "Apache-2.0", "https://github.com/JetBrains/kotlin", "apache-2.0.txt"),
    LicenseEntry("Compose Multiplatform", "Apache-2.0", "https://github.com/JetBrains/compose-multiplatform", "apache-2.0.txt"),
    LicenseEntry("SaltUI", "Apache-2.0", "https://github.com/Moriafly/SaltUI", "apache-2.0.txt"),
    LicenseEntry("JNA (Java Native Access)", "Apache-2.0 / LGPL-2.1 双许可", "https://github.com/java-native-access/jna", "apache-2.0.txt"),
    LicenseEntry("JLayer", "LGPL-2.1", "https://www.javazoom.net/javalayer/javalayer.html", "lgpl-2.1.txt"),
    LicenseEntry("jflac-codec", "LGPL-2.1", "http://jflac.sourceforge.net", "lgpl-2.1.txt"),
    LicenseEntry("Jaudiotagger", "LGPL-2.1", "https://bitbucket.org/ijabz/jaudiotagger", "lgpl-2.1.txt"),
    LicenseEntry("JCodec", "BSD (FreeBSD)", "https://github.com/jcodec/jcodec", "bsd-2.txt"),
    LicenseEntry("JSON-java", "Public Domain", "https://github.com/stleary/JSON-java", "json-license.txt"),
    LicenseEntry("ZXing", "Apache-2.0", "https://github.com/zxing/zxing", "apache-2.0.txt"),
    LicenseEntry("Kuromoji IPADIC", "Apache-2.0", "https://github.com/atilika/kuromoji", "apache-2.0.txt"),
    LicenseEntry("MiSans 字体", "版权归 Xiaomi 所有，免费商用", "https://hyperos.mi.com/font", "misans-NOTICE.txt"),
    LicenseEntry("OpenJDK 运行时", "GPL-2.0 with Classpath Exception", "https://openjdk.org", "gplv2-ce.txt")
)

/** 从 resources/licenses/ 读取许可证全文；失败返回 null */
private fun licenseText(file: String?): String? {
    if (file == null) return null
    return runCatching {
        LicenseEntry::class.java.classLoader
            ?.getResourceAsStream("licenses/$file")
            ?.readBytes()
            ?.toString(Charsets.UTF_8)
    }.getOrNull()
}

/** 关于页内容：与安卓端关于页一致，Windows 上在组件库下方额外显示字体项 */
@Composable
fun AboutPageContent(onOpenLicenses: () -> Unit) {
    var showArtDialog by remember { mutableStateOf(false) }
    // 用系统浏览器打开链接
    val open: (String) -> Unit = { url ->
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
        }
    }
    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    val listState = rememberLazyListState()
    LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().smoothScroll(listState),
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
                        sub = "MiSans",
                        onClick = { open("https://hyperos.mi.com/font") }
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
            item {
                SettingRow(
                    title = "开源许可",
                    onClick = onOpenLicenses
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

/** 开源许可列表内容：点击进入详情子页看许可证全文；标题栏与返回由设置子页容器提供 */
@Composable
fun LicensesContent(onOpenDetail: () -> Unit) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().smoothScroll(listState),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        items(
            count = DesktopLicenses.size,
            key = { DesktopLicenses[it].name }
        ) { index ->
            val entry = DesktopLicenses[index]
            SettingRow(
                title = entry.name,
                sub = entry.license,
                onClick = {
                    licenseDetailEntry = entry
                    onOpenDetail()
                }
            )
        }
    }
}

/** 许可详情子页内容：组件信息 + 许可证全文；标题栏与返回由设置子页容器提供 */
@Composable
fun LicenseDetailContent() {
    val entry = licenseDetailEntry
    val open: (String) -> Unit = { url ->
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI(url))
        }
    }
    if (entry == null) {
        Text(
            text = "未选择组件",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )
        return
    }
    // 全文只在首次进入时读一次资源
    val text = remember(entry.name) { licenseText(entry.file) }
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().smoothScroll(listState),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            Text(
                text = entry.name,
                color = SaltTheme.colors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        item {
            Text(
                text = entry.license,
                color = SaltTheme.colors.subText,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        item {
            SettingRow(
                title = "项目主页",
                sub = entry.url,
                onClick = { open(entry.url) }
            )
        }
        if (text != null) {
            item(key = "license_text") {
                // 许可证原文可选中复制
                SelectionContainer {
                    Text(
                        text = text,
                        color = SaltTheme.colors.subText,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        } else {
            item {
                Text(
                    text = "该组件没有随附标准许可全文，点击上方链接在线查看。",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }
}

/** 侧栏独立关于页：标题栏 + 关于内容；开源许可跳设置子页 */
@Composable
fun AboutPage(onOpenLicenses: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(title = "关于")
        AboutPageContent(onOpenLicenses = onOpenLicenses)
    }
}
