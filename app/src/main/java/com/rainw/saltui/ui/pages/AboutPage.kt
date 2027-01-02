package com.rainw.saltui.ui.pages

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.R
import com.rainw.saltui.ui.AppCenterDialog
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.PressRippleArea

/** 安卓端使用的开源组件与资源：名称 / 许可证 / 项目地址 / 许可证全文文件（assets/licenses/ 下，null 表示无全文仅跳转） */
data class LicenseEntry(val name: String, val license: String, val url: String, val file: String?)

/** 许可详情子页当前展示的组件 */
var licenseDetailEntry by mutableStateOf<LicenseEntry?>(null)

private val AndroidLicenses = listOf(
    LicenseEntry("Kotlin", "Apache-2.0", "https://github.com/JetBrains/kotlin", "apache-2.0.txt"),
    LicenseEntry("Jetpack Compose / AndroidX", "Apache-2.0", "https://developer.android.com/jetpack", "apache-2.0.txt"),
    LicenseEntry("SaltUI", "Apache-2.0", "https://github.com/Moriafly/SaltUI", "apache-2.0.txt"),
    LicenseEntry("Rhino", "MPL-2.0", "https://github.com/mozilla/rhino", "mpl-2.0.txt"),
    LicenseEntry("Kuromoji IPADIC", "Apache-2.0", "https://github.com/atilika/kuromoji", "apache-2.0.txt"),
    LicenseEntry("material-kolor", "MIT", "https://github.com/jordond/materialkolor", "mit.txt"),
    LicenseEntry("ZXing", "Apache-2.0", "https://github.com/zxing/zxing", "apache-2.0.txt"),
    LicenseEntry("EasyTier", "LGPL-3.0", "https://github.com/EasyTier/EasyTier", "easytier-LGPL-3.0.txt"),
    LicenseEntry("ML Kit Barcode Scanning", "Google ML Kit 条款", "https://developers.google.com/ml-kit/terms", null)
)

/** 从 assets/licenses/ 读取许可证全文；失败返回 null */
private fun licenseText(context: Context, file: String?): String? {
    if (file == null) return null
    return runCatching {
        context.assets.open("licenses/$file").readBytes().toString(Charsets.UTF_8)
    }.getOrNull()
}

/** 开源许可子页内容：点击进入详情子页看许可证全文；标题与返回键由外层设置子页顶栏承担 */
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun LicensesPageContent(onOpenDetail: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        AndroidLicenses.forEach { entry ->
            item(key = "spacer_${entry.name}") { ItemSpacer() }
            item(key = entry.name) {
                PressRippleArea {
                    Item(
                        onClick = {
                            licenseDetailEntry = entry
                            onOpenDetail()
                        },
                        text = entry.name,
                        sub = entry.license,
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
        }
    }
}

/** 许可详情子页内容：组件信息 + 许可证全文；标题与返回键由外层设置子页顶栏承担 */
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun LicenseDetailPageContent() {
    val context = LocalContext.current
    val open: (String) -> Unit = { url ->
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
    val entry = licenseDetailEntry
    if (entry == null) {
        Text(
            text = "未选择组件",
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        return
    }
    // 全文只在首次进入时读一次资源
    val text = remember(entry.name) { licenseText(context, entry.file) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { ItemSpacer() }
        item {
            Text(
                text = entry.name,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        item { ItemSpacer() }
        item {
            Text(
                text = entry.license,
                fontSize = 13.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open(entry.url) },
                    text = "项目主页",
                    sub = entry.url,
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        if (text != null) {
            item { ItemSpacer() }
            item(key = "license_text") {
                // 许可证原文可选中复制
                SelectionContainer {
                    Text(
                        text = text,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
            }
        } else {
            item { ItemSpacer() }
            item {
                Text(
                    text = "该组件没有随附标准许可全文，点击上方链接在线查看。",
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }
        }
    }
}

/** 关于页：常规设置项样式，右侧灰字是附注，点击打开对应链接；开源许可跳设置子页 */
@OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)
@Composable
fun AboutPage(onOpenLicenses: () -> Unit) {
    val context = LocalContext.current
    var showContactDialog by remember { mutableStateOf(false) }
    var pendingQr by remember { mutableStateOf<Int?>(null) }
    var qrDialog by remember { mutableStateOf<Int?>(null) }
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
                    onClick = { showContactDialog = true },
                    text = "作者",
                    sub = "望霂",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://space.bilibili.com/1148655874") },
                    text = "高级首席美术总监设计师",
                    sub = "lcl",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
        item {
            PressRippleArea {
                Item(
                    onClick = { open("https://space.bilibili.com/3493078392375995") },
                    text = "一些图标",
                    sub = "WY",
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
        item {
            PressRippleArea {
                Item(
                    onClick = onOpenLicenses,
                    text = "开源许可",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item { ItemSpacer() }
    }

    if (showContactDialog) {
        AppOptionDialog(
            title = "联系作者",
            options = listOf(
                "bilibili" to "Bilibili",
                "qq" to "QQ",
                "wechat" to "微信"
            ),
            onDismissRequest = {
                showContactDialog = false
                pendingQr?.let {
                    qrDialog = it
                    pendingQr = null
                }
            },
            onPick = { key ->
                when (key) {
                    "bilibili" -> open("https://space.bilibili.com/1204994206")
                    "qq" -> pendingQr = R.drawable.qq_qr
                    "wechat" -> pendingQr = R.drawable.wechat_qr
                }
            }
        )
    }

    qrDialog?.let { res ->
        val isQq = res == R.drawable.qq_qr
        val aspect = if (isQq) 1107f / 2007f else 968f / 1433f
        AppCenterDialog(onDismissRequest = { qrDialog = null }) { close ->
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(SaltTheme.colors.popup)
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (isQq) "QQ" else "微信",
                    color = SaltTheme.colors.text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(12.dp))
                Image(
                    painter = painterResource(res),
                    contentDescription = if (isQq) "QQ 二维码" else "微信二维码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(360.dp)
                        .width((360f * aspect).dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, SaltTheme.colors.stroke, RoundedCornerShape(12.dp))
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    DialogActionButton(
                        text = "关闭",
                        color = SaltTheme.colors.highlight,
                        fontWeight = FontWeight.Medium,
                        onClick = { close {} }
                    )
                }
            }
        }
    }
}
