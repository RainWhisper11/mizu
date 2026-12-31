@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.saltui.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.moriafly.salt.ui.Item
import com.moriafly.salt.ui.ItemArrowType
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.BoundPeer
import com.rainw.saltui.data.DEFAULT_REMOTE_RELAY_NODES
import com.rainw.saltui.data.IncomingPair
import com.rainw.saltui.data.InterconnectManager
import com.rainw.saltui.data.InterconnectMode
import com.rainw.saltui.data.LinkState
import com.rainw.saltui.data.NeteaseTogetherSession
import com.rainw.saltui.data.OutgoingPair
import com.rainw.saltui.data.RemoteConnectLink
import com.rainw.saltui.data.SyncFilePolicy
import com.rainw.saltui.data.SyncProgress
import com.rainw.saltui.data.TrustedDevice
import com.rainw.saltui.ui.AppOptionDialog
import com.rainw.saltui.ui.DialogActionButton
import com.rainw.saltui.ui.Glyph
import com.rainw.saltui.ui.GlyphButton
import com.rainw.saltui.ui.GlyphIcon
import com.rainw.saltui.ui.PressRippleArea
import com.rainw.saltui.ui.QrScannerDialog

/** 互联页内部的层级：首页 / 搜索设备 / 等待被发现 / 远程连接 / 免密设备列表 / 网易云一起听 */
enum class InterconnectRoute(val title: String) {
    Home("互联"),
    Search("连接设备"),
    Waiting("等待被发现"),
    Remote("远程连接"),
    Trusted("免密设备"),
    Together("加入网易云一起听")
}

@Composable
fun InterconnectPage(
    manager: InterconnectManager,
    route: InterconnectRoute,
    peer: BoundPeer?,
    onRouteChange: (InterconnectRoute) -> Unit,
    togetherSession: NeteaseTogetherSession,
    onOpenNeteaseLogin: () -> Unit
) {
    when {
        route == InterconnectRoute.Together -> NeteaseTogetherView(
            session = togetherSession,
            onOpenNeteaseLogin = onOpenNeteaseLogin
        )
        route == InterconnectRoute.Trusted -> TrustedDevicesView(manager)
        peer != null && manager.linkState == LinkState.Connected ->
            BoundInterconnectView(manager, peer, onRouteChange)
        route == InterconnectRoute.Search -> SearchInterconnectView(manager)
        route == InterconnectRoute.Waiting -> WaitingInterconnectView(manager)
        route == InterconnectRoute.Remote -> RemoteInterconnectView(manager)
        else -> HomeInterconnectView(onRouteChange)
    }

    manager.incomingPair?.let { pair ->
        IncomingPairDialog(pair = pair, manager = manager)
    }
    manager.outgoingPair?.let { pair ->
        OutgoingPairDialog(pair = pair, manager = manager)
    }
    if (manager.remoteScanning) {
        QrScannerDialog(
            onDismiss = { manager.stopRemoteScan() },
            onResult = { text -> manager.handleRemoteScanResult(text) }
        )
    }
}

/** 未绑定时的互联首页：四个入口，最后一项为灰色占位 */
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
            RippleItem {
                Item(
                    onClick = { onRouteChange(InterconnectRoute.Remote) },
                    text = "远程与其他设备上的 Mizu 连接",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        item {
            RippleItem {
                Item(
                    onClick = { onRouteChange(InterconnectRoute.Together) },
                    text = "加入网易云一起听",
                    arrowType = ItemArrowType.Arrow
                )
            }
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

/** 免密设备列表页：展示允许免密连接的设备，横三点菜单可取消免密或设为我的设备 */
@Composable
private fun TrustedDevicesView(manager: InterconnectManager) {
    val devices = manager.trustedDevices
    var menuDevice by remember { mutableStateOf<TrustedDevice?>(null) }
    var renamingDevice by remember { mutableStateOf<TrustedDevice?>(null) }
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
                        .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = device.displayName,
                        color = SaltTheme.colors.text,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f)
                    )
                    GlyphButton(
                        glyph = Glyph.More,
                        onClick = { menuDevice = device }
                    )
                }
            }
        }
    }
    menuDevice?.let { device ->
        val isMyDevice = manager.myDevice?.deviceId == device.deviceId
        AppOptionDialog(
            title = device.displayName,
            options = listOf(
                "rename" to "重命名",
                "my" to if (isMyDevice) "取消设为我的设备" else "设为我的设备",
                "remove" to "取消免密"
            ),
            selected = if (isMyDevice) "my" else null,
            onDismissRequest = { menuDevice = null },
            onPick = { value ->
                menuDevice = null
                when (value) {
                    "rename" -> renamingDevice = device
                    "remove" -> manager.removeTrustedDevice(device.deviceId)
                    "my" -> if (isMyDevice) manager.clearMyDevice() else manager.setMyDevice(device)
                }
            }
        )
    }
    renamingDevice?.let { device ->
        TextInputDialog(
            title = "重命名设备",
            hint = "输入备注名",
            initial = device.remark,
            description = "备注仅在本机显示",
            onDismiss = { renamingDevice = null },
            onConfirm = { remark ->
                manager.renameTrustedDevice(device.deviceId, remark)
                renamingDevice = null
            }
        )
    }
}

/** 绑定后的互联设置页 */
@Composable
private fun BoundInterconnectView(
    manager: InterconnectManager,
    peer: BoundPeer,
    onRouteChange: (InterconnectRoute) -> Unit
) {
    var modeDialogOpen by remember { mutableStateOf(false) }
    var outputDialogOpen by remember { mutableStateOf(false) }
    var syncChoiceOpen by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            ConnectedDeviceRow(
                peerName = peer.name,
                linkState = manager.linkState,
                latencyMs = manager.linkLatencyMs,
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
        if (!manager.isRemoteConnection) {
            item {
                val canSync = manager.linkState == LinkState.Connected && !manager.isSyncing
                RippleItem {
                    Item(
                        onClick = { if (canSync) syncChoiceOpen = true },
                        text = "同步全部数据",
                        sub = when {
                            manager.isSyncing -> "正在同步..."
                            manager.linkState == LinkState.Connected -> "把本机全部歌单发送给「${peer.name}」"
                            else -> "等待设备连接后可同步"
                        },
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
        }
        item { ItemSpacer() }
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
    if (syncChoiceOpen) {
        SyncChoiceDialog(
            peerName = peer.name,
            onDismiss = { syncChoiceOpen = false },
            onStart = { policy ->
                syncChoiceOpen = false
                manager.startSyncAll(policy)
            }
        )
    }
    manager.syncProgress?.let { progress ->
        SyncProgressDialog(
            progress = progress,
            onDismiss = { manager.clearSyncProgress() },
            onCancel = { manager.cancelSyncAll() }
        )
    }
}

/** 同步全部数据前的策略选择弹窗 */
@Composable
private fun SyncChoiceDialog(
    peerName: String,
    onDismiss: () -> Unit,
    onStart: (SyncFilePolicy) -> Unit
) {
    var selected by remember { mutableStateOf(SyncFilePolicy.LinkOnly) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(text = "同步全部数据", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "将本机全部歌单发送给「$peerName」，请选择有本地文件的歌曲如何处理：",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            SyncFilePolicy.entries.forEach { policy ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { selected = policy }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = policy.label,
                            fontSize = 14.sp,
                            color = if (selected == policy) SaltTheme.colors.highlight else SaltTheme.colors.text,
                            fontWeight = if (selected == policy) FontWeight.Medium else FontWeight.Normal
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = policy.description,
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                    if (selected == policy) {
                        Spacer(modifier = Modifier.width(8.dp))
                        GlyphIcon(
                            glyph = Glyph.Check,
                            color = SaltTheme.colors.highlight,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "开始同步",
                    color = SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = { onStart(selected) }
                )
            }
        }
    }
}

/** 同步进度弹窗（歌单与文件传输进度） */
@Composable
private fun SyncProgressDialog(
    progress: SyncProgress,
    onDismiss: () -> Unit,
    onCancel: () -> Unit
) {
    Dialog(onDismissRequest = { if (progress.finished) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(
                text = if (progress.sending) "同步全部数据" else "接收同步数据",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(SaltTheme.colors.subBackground)
            ) {
                val fraction = if (progress.finished && progress.success) 1f else progress.fraction
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                if (progress.finished && !progress.success) {
                                    Color(0xFFE5484D)
                                } else {
                                    SaltTheme.colors.highlight
                                }
                            )
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = progress.message,
                color = if (progress.finished && !progress.success) {
                    Color(0xFFE5484D)
                } else {
                    SaltTheme.colors.subText
                },
                fontSize = 13.sp
            )
            if (progress.totalFiles > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "已传输 ${progress.filesDone} / ${progress.totalFiles} 个文件",
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp
                )
            }
            if (!progress.finished && progress.currentName.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = progress.currentName,
                    color = SaltTheme.colors.subText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                if (progress.finished) {
                    DialogActionButton(
                        text = "关闭",
                        color = SaltTheme.colors.highlight,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                        verticalPadding = 6,
                        onClick = onDismiss
                    )
                } else {
                    DialogActionButton(
                        text = "取消同步",
                        color = SaltTheme.colors.subText,
                        fontWeight = FontWeight.Medium,
                        fontSize = 15.sp,
                        verticalPadding = 6,
                        onClick = onCancel
                    )
                }
            }
        }
    }
}

/** 已连接设备名与右侧解除绑定按钮 */
@Composable
private fun ConnectedDeviceRow(
    peerName: String,
    linkState: LinkState,
    latencyMs: Int?,
    onUnbind: () -> Unit
) {
    val status = when (linkState) {
        LinkState.Connected -> latencyMs?.let { "已连接 · 延迟 ${it} ms" } ?: "已连接 · 正在测速..."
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
            text = "断开连接",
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
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = { manager.cancelIncomingPair() }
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
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = { manager.cancelOutgoingPair() }
                )
                Spacer(modifier = Modifier.width(8.dp))
                DialogActionButton(
                    text = if (pair.submitting) "验证中..." else "确定",
                    color = if (canSubmit) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    enabled = canSubmit,
                    verticalPadding = 6,
                    onClick = { manager.submitPairCode(code) }
                )
            }
        }
    }
}

/** 远程连接页：本机生成连接码共享，或粘贴对方连接码连接 */
@Composable
private fun RemoteInterconnectView(manager: InterconnectManager) {
    var codeInput by remember { mutableStateOf(manager.remoteCodePrefill.orEmpty()) }
    var nodesDialogOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val busy = manager.remoteBusy
    val hosting = manager.remoteHosting
    val code = manager.remoteHostCode

    // 扫码或二维码深链预填：只填充输入框，不自动点击连接
    val prefillCode = manager.remoteCodePrefill
    LaunchedEffect(prefillCode) {
        if (prefillCode != null) {
            codeInput = prefillCode
            manager.consumeRemoteCodePrefill()
        }
    }

    if (hosting && code != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 20.dp)
        ) {
            Text(
                text = "本机已开启远程共享",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "在另一台设备的「互联 → 远程连接 → 加入房间」中粘贴下面的连接码即可加入。",
                color = SaltTheme.colors.subText,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            Spacer(modifier = Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(SaltTheme.colors.background)
                    .padding(14.dp)
            ) {
                Text(
                    text = code,
                    color = SaltTheme.colors.text,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                DialogActionButton(
                    text = "复制连接码",
                    color = SaltTheme.colors.highlight,
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Mizu 连接码", code))
                        Toast.makeText(context, "已复制连接码", Toast.LENGTH_SHORT).show()
                    }
                )
                Spacer(modifier = Modifier.width(8.dp))
                DialogActionButton(
                    text = "停止共享",
                    color = SaltTheme.colors.subText,
                    onClick = { manager.stopRemoteHosting() }
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "连接码包含入网密钥，请只发给信任的人。",
                color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                fontSize = 12.sp
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
        ) {
            item {
                if (busy) {
                    Box(modifier = Modifier.alpha(0.45f)) {
                        Item(
                            onClick = {},
                            text = "创建房间",
                            sub = "正在启动远程中继...",
                            arrowType = ItemArrowType.Arrow
                        )
                    }
                } else {
                    RippleItem {
                        Item(
                            onClick = { manager.startRemoteHosting() },
                            text = "创建房间",
                            arrowType = ItemArrowType.Arrow
                        )
                    }
                }
            }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 12.dp)
                ) {
                    Text(
                        text = "加入房间",
                        color = SaltTheme.colors.subText,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SaltTheme.colors.subBackground)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        if (codeInput.isEmpty()) {
                            Text(
                                text = "在此输入连接码",
                                color = SaltTheme.colors.subText.copy(alpha = 0.75f),
                                fontSize = 14.sp
                            )
                        }
                        BasicTextField(
                            value = codeInput,
                            onValueChange = {
                                codeInput = it.filterNot(Char::isWhitespace)
                            },
                            textStyle = TextStyle(
                                color = SaltTheme.colors.text,
                                fontSize = 13.sp
                            ),
                            cursorBrush = SolidColor(SaltTheme.colors.highlight),
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    val error = manager.remoteError
                    if (!error.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = error,
                            color = Color(0xFFE5484D),
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DialogActionButton(
                            text = if (busy) "正在连接..." else "连接",
                            color = if (codeInput.isNotBlank() && !busy) {
                                SaltTheme.colors.highlight
                            } else {
                                SaltTheme.colors.subText
                            },
                            fontSize = 15.sp,
                            enabled = codeInput.isNotBlank() && !busy,
                            verticalPadding = 6,
                            onClick = { manager.connectRemote(codeInput) }
                        )
                    }
                }
            }
            item { ItemSpacer() }
            item {
                RippleItem {
                    Item(
                        onClick = { nodesDialogOpen = true },
                        text = "中继节点",
                        sub = if (manager.remoteRelayNodes == DEFAULT_REMOTE_RELAY_NODES) {
                            "默认使用 EasyTier 公共共享节点"
                        } else {
                            "已自定义 ${manager.remoteRelayNodes.size} 个节点"
                        },
                        arrowType = ItemArrowType.Arrow
                    )
                }
            }
        }
    }

    if (nodesDialogOpen) {
        RelayNodesDialog(manager = manager, onDismiss = { nodesDialogOpen = false })
    }
}

/** 中继节点编辑弹窗：每行一个 EasyTier 节点地址 */
@Composable
private fun RelayNodesDialog(manager: InterconnectManager, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(manager.remoteRelayNodes.joinToString("\n")) }
    var error by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp)
        ) {
            Text(
                text = "中继节点",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "每行一个 EasyTier 节点地址，例如 tcp://host:11010。两台设备需使用相同节点才能连上。",
                color = SaltTheme.colors.subText,
                fontSize = 12.sp,
                lineHeight = 18.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SaltTheme.colors.background)
                    .padding(10.dp)
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                    },
                    textStyle = TextStyle(
                        color = SaltTheme.colors.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            val relayError = error
            if (!relayError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = relayError,
                    color = Color(0xFFE5484D),
                    fontSize = 12.sp
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DialogActionButton(
                    text = "恢复默认",
                    color = SaltTheme.colors.subText,
                    fontSize = 14.sp,
                    verticalPadding = 6,
                    onClick = {
                        text = DEFAULT_REMOTE_RELAY_NODES.joinToString("\n")
                        error = null
                    }
                )
                Spacer(modifier = Modifier.weight(1f))
                DialogActionButton(
                    text = "取消",
                    color = SaltTheme.colors.subText,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = onDismiss
                )
                Spacer(modifier = Modifier.width(4.dp))
                DialogActionButton(
                    text = "保存",
                    color = SaltTheme.colors.highlight,
                    fontSize = 15.sp,
                    verticalPadding = 6,
                    onClick = {
                        val err = manager.setRemoteRelayNodes(text)
                        if (err != null) error = err else onDismiss()
                    }
                )
            }
        }
    }
}

@Composable
private fun RippleItem(content: @Composable () -> Unit) {
    PressRippleArea { content() }
}
