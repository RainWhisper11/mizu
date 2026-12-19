@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.saltui.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.BoundPeer
import com.rainw.saltui.data.IncomingPair
import com.rainw.saltui.data.InterconnectManager
import com.rainw.saltui.data.InterconnectMode
import com.rainw.saltui.data.LinkState
import com.rainw.saltui.data.OutgoingPair
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.PressRippleArea

/** 互联页内部的层级：首页 / 搜索设备 / 等待被发现 / 免密设备列表 */
enum class InterconnectRoute(val title: String) {
    Home("互联"),
    Search("连接设备"),
    Waiting("等待被发现"),
    Trusted("免密设备")
}

@Composable
fun InterconnectPage(
    manager: InterconnectManager,
    route: InterconnectRoute,
    peer: BoundPeer?,
    onRouteChange: (InterconnectRoute) -> Unit
) {
    when {
        route == InterconnectRoute.Trusted -> TrustedDevicesView(manager)
        peer != null -> BoundInterconnectView(manager, peer)
        route == InterconnectRoute.Search -> SearchInterconnectView(manager)
        route == InterconnectRoute.Waiting -> WaitingInterconnectView(manager)
        else -> HomeInterconnectView(onRouteChange)
    }

    manager.incomingPair?.let { pair ->
        IncomingPairDialog(pair = pair, manager = manager)
    }
    manager.outgoingPair?.let { pair ->
        OutgoingPairDialog(pair = pair, manager = manager)
    }
}

/** 未绑定时的互联首页：四个入口，后两项为灰色占位 */
@Composable
private fun HomeInterconnectView(onRouteChange: (InterconnectRoute) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            RippleItem {
                Item(
                    onClick = { onRouteChange(InterconnectRoute.Search) },
                    text = "连接局域网内其他设备上的 Mizu",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { onRouteChange(InterconnectRoute.Waiting) },
                    text = "被局域网内其他设备上的 Mizu 发现",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            Box(modifier = Modifier.alpha(0.35f)) {
                Item(
                    onClick = {},
                    text = "远程与其他设备上的 Mizu 连接",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            Box(modifier = Modifier.alpha(0.35f)) {
                Item(
                    onClick = {},
                    text = "与网易云一起听",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            Text(
                text = "后两个选项正在施工中，Windows 版本的 Mizu 与互联也有计划推出",
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(top = 14.dp, bottom = 6.dp),
                color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                fontSize = 12.sp
            )
        }
    }
}

/** 搜索页：未发现设备时居中显示提示，发现后列出设备名 */
@Composable
private fun SearchInterconnectView(manager: InterconnectManager) {
    val devices = manager.searchDevices
    if (devices.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "正在局域网内寻找...",
                color = SaltTheme.colors.subText,
                fontSize = 14.sp
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(devices) { device ->
                RippleItem {
                    Item(
                        onClick = { manager.requestPair(device) },
                        text = device.name,
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
        }
    }
}

/** 等待被发现页：保持在本页期间才响应局域网发现 */
@Composable
private fun WaitingInterconnectView(manager: InterconnectManager) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "等待局域网内的其他设备发现本机...",
                color = SaltTheme.colors.subText,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "请保持停留在互联页，其他设备才能发现本机",
                color = SaltTheme.colors.subText.copy(alpha = 0.7f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "本机名称：${manager.deviceName}",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 免密设备列表页：展示允许免密连接的设备，可逐个移除授权 */
@Composable
private fun TrustedDevicesView(manager: InterconnectManager) {
    val devices = manager.trustedDevices
    if (devices.isEmpty()) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "暂无允许免密连接的设备",
                color = SaltTheme.colors.subText,
                fontSize = 14.sp
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            items(devices, key = { it.deviceId }) { device ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = device.name,
                        color = SaltTheme.colors.text,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "移除",
                        color = SaltTheme.colors.highlight,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { manager.removeTrustedDevice(device.deviceId) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/** 绑定后的互联设置页 */
@Composable
private fun BoundInterconnectView(manager: InterconnectManager, peer: BoundPeer) {
    var modeDialogOpen by remember { mutableStateOf(false) }
    var outputDialogOpen by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            ConnectedDeviceRow(
                peerName = peer.name,
                linkState = manager.linkState,
                onUnbind = { manager.unbind() }
            )
        }
        item { ItemSpacer() }
        item {
            RippleItem {
                Item(
                    onClick = { modeDialogOpen = true },
                    text = "连接模式",
                    sub = manager.mode.label,
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        if (manager.mode == InterconnectMode.Flow) {
            item {
                RippleItem {
                    Item(
                        onClick = { outputDialogOpen = true },
                        text = "当前播放设备",
                        sub = if (manager.outputDeviceId == manager.deviceId) {
                            manager.deviceName
                        } else {
                            peer.name
                        },
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
        }
        item {
            Box(modifier = Modifier.alpha(0.35f)) {
                Item(
                    onClick = {},
                    text = "同步歌单",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            Box(modifier = Modifier.alpha(0.35f)) {
                Item(
                    onClick = {},
                    text = "同步本地音乐文件",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
    }

    if (modeDialogOpen) {
        AppOptionDialog(
            title = "连接模式",
            options = InterconnectMode.entries.map { it.name to it.label },
            selected = manager.mode.name,
            onDismissRequest = { modeDialogOpen = false },
            onPick = { value ->
                modeDialogOpen = false
                InterconnectMode.entries.firstOrNull { it.name == value }?.let {
                    manager.chooseMode(it)
                }
            }
        )
    }
    if (outputDialogOpen) {
        AppOptionDialog(
            title = "当前播放设备",
            options = listOf(
                manager.deviceId to manager.deviceName,
                peer.deviceId to peer.name
            ),
            selected = manager.outputDeviceId,
            onDismissRequest = { outputDialogOpen = false },
            onPick = { targetId ->
                outputDialogOpen = false
                manager.setOutputDevice(targetId)
            }
        )
    }
}

/** 已连接设备名与右侧解除绑定按钮 */
@Composable
private fun ConnectedDeviceRow(
    peerName: String,
    linkState: LinkState,
    onUnbind: () -> Unit
) {
    val status = when (linkState) {
        LinkState.Connected -> "已连接"
        LinkState.Connecting -> "正在连接..."
        LinkState.Disconnected -> "未连接"
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = peerName,
                color = SaltTheme.colors.text,
                fontSize = 16.sp
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = status,
                color = SaltTheme.colors.subText,
                fontSize = 12.sp
            )
        }
        Text(
            text = "解除连接",
            color = SaltTheme.colors.highlight,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { onUnbind() }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

/** 被连接方弹出的验证码窗口 */
@Composable
private fun IncomingPairDialog(pair: IncomingPair, manager: InterconnectManager) {
    val rememberMe = manager.trustIncomingPair
    Dialog(onDismissRequest = { manager.cancelIncomingPair() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(
                text = "收到连接请求",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "「${pair.initiatorName}」希望连接你的设备，请将以下验证码告诉对方：",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = pair.code,
                modifier = Modifier.align(Alignment.CenterHorizontally),
                color = SaltTheme.colors.highlight,
                fontSize = 30.sp,
                letterSpacing = 8.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { manager.setIncomingTrust(!rememberMe) }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(
                            if (rememberMe) SaltTheme.colors.highlight else Color.Transparent
                        )
                        .border(
                            width = 1.5.dp,
                            color = if (rememberMe) {
                                SaltTheme.colors.highlight
                            } else {
                                SaltTheme.colors.subText.copy(alpha = 0.7f)
                            },
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (rememberMe) {
                        GlyphIcon(
                            glyph = Glyph.Check,
                            color = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "此后无需输入配对码",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { manager.cancelIncomingPair() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/** 发起方输入验证码的窗口 */
@Composable
private fun OutgoingPairDialog(pair: OutgoingPair, manager: InterconnectManager) {
    var code by remember(pair.device.deviceId) { mutableStateOf("") }
    val error = pair.error
    val canSubmit = pair.ready && !pair.submitting && code.length == 6

    Dialog(onDismissRequest = { manager.cancelOutgoingPair() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(
                text = "输入验证码",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (!pair.ready) {
                    "正在等待「${pair.device.name}」显示验证码..."
                } else {
                    "请在「${pair.device.name}」上查看 6 位验证码并输入"
                },
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.background)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (code.isEmpty()) {
                    Text(
                        text = "6 位验证码",
                        color = SaltTheme.colors.subText,
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = code,
                    onValueChange = { raw ->
                        code = raw.uppercase()
                            .filter { it.isLetterOrDigit() }
                            .take(6)
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = SaltTheme.colors.text,
                        fontSize = 18.sp,
                        letterSpacing = 3.sp
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (!error.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = error,
                    color = Color(0xFFE5484D),
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { manager.cancelOutgoingPair() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (pair.submitting) "验证中..." else "确定",
                    color = if (canSubmit) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = canSubmit
                        ) { manager.submitPairCode(code) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun RippleItem(content: @Composable () -> Unit) {
    PressRippleArea { content() }
}
