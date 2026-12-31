@file:OptIn(com.moriafly.salt.ui.UnstableSaltUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.BoundPeer
import com.rainw.mizu.desktop.data.DiscoveredDevice
import com.rainw.mizu.desktop.data.IncomingPair
import com.rainw.mizu.desktop.data.InterconnectManager
import com.rainw.mizu.desktop.data.InterconnectMode
import com.rainw.mizu.desktop.data.LinkState
import com.rainw.mizu.desktop.data.OutgoingPair
import com.rainw.mizu.desktop.data.SyncFilePolicy
import com.rainw.mizu.desktop.data.SyncProgress
import com.rainw.mizu.desktop.data.TrustedDevice

/** 桌面端互联页内部的层级，结构与安卓端保持一致 */
private enum class DesktopInterconnectRoute(val title: String) {
    Home("互联"),
    Search("连接设备"),
    Waiting("等待被发现"),
    Trusted("免密设备")
}

/** 设备互联页面：按安卓端结构移植，保留桌面端已有的同步全部数据 */
@Composable
fun InterconnectPage(
    interconnect: InterconnectManager,
    onMessage: (String) -> Unit
) {
    var route by remember { mutableStateOf(DesktopInterconnectRoute.Home) }
    var syncPolicyOpen by remember { mutableStateOf(false) }
    var unbindConfirmOpen by remember { mutableStateOf(false) }
    var modeDialogOpen by remember { mutableStateOf(false) }
    var outputDialogOpen by remember { mutableStateOf(false) }

    val peer = interconnect.boundPeer
    // 只有真正连上才展示已绑定设备页；仅保留持久化 / 重连中的 boundPeer 但未连接时仍显示选择模式首页
    val connected = peer != null && interconnect.linkState == LinkState.Connected

    // 停留在互联页时允许被局域网内其他设备发现，离开后关闭
    DisposableEffect(interconnect) {
        interconnect.setDiscoverable(true)
        onDispose { interconnect.setDiscoverable(false) }
    }
    LaunchedEffect(interconnect.notice) {
        val message = interconnect.notice ?: return@LaunchedEffect
        onMessage(message)
        interconnect.clearNotice()
    }
    // 与安卓端一致：只有停留在搜索页才主动搜索，离开时停止搜索并取消发起中的配对
    LaunchedEffect(route, connected) {
        if (route == DesktopInterconnectRoute.Search && !connected) {
            interconnect.clearStaleBindingIfDisconnected()
            interconnect.startSearching()
        } else if (route == DesktopInterconnectRoute.Waiting && !connected) {
            interconnect.clearStaleBindingIfDisconnected()
            interconnect.stopSearching()
        } else {
            interconnect.stopSearching()
            if (route != DesktopInterconnectRoute.Search) {
                interconnect.cancelOutgoingPair()
            }
        }
    }
    // 绑定成功且已连接后回到互联首页展示已绑定设置页；设备断开 / 解绑后自动离开当前页面，回到选择模式首页
    var hadConnectedPeer by remember { mutableStateOf(connected) }
    LaunchedEffect(connected, peer) {
        if (connected) {
            hadConnectedPeer = true
            if (route != DesktopInterconnectRoute.Home &&
                route != DesktopInterconnectRoute.Trusted
            ) {
                route = DesktopInterconnectRoute.Home
            }
        } else {
            // 只有真正连接过再断开时才强制回首页，不能把正在进行的搜索 / 等待发现页也重置掉
            val wasConnected = hadConnectedPeer
            hadConnectedPeer = false
            if (wasConnected) {
                route = DesktopInterconnectRoute.Home
                syncPolicyOpen = false
                unbindConfirmOpen = false
                modeDialogOpen = false
                outputDialogOpen = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PageToolbar(
            title = route.title,
            onBack = if (route != DesktopInterconnectRoute.Home) {
                { route = DesktopInterconnectRoute.Home }
            } else {
                null
            }
        ) {
            // 与安卓端一致：免密设备入口放在互联首页标题栏右侧
            if (route == DesktopInterconnectRoute.Home) {
                GlyphButton(
                    glyph = Glyph.Devices,
                    onClick = { route = DesktopInterconnectRoute.Trusted },
                    tint = SaltTheme.colors.subText
                )
            }
        }
        AnimatedContent(
            targetState = route,
            modifier = Modifier.fillMaxWidth().weight(1f),
            transitionSpec = {
                // 与安卓端整页切换一致：进入子页从右滑入，返回首页反向
                val dir = if (targetState == DesktopInterconnectRoute.Home) -1 else 1
                (
                    slideInHorizontally(
                        animationSpec = tween(
                            durationMillis = 320,
                            easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                        )
                    ) { dir * it } + fadeIn(tween(220))
                    ) togetherWith (
                    slideOutHorizontally(
                        animationSpec = tween(
                            durationMillis = 320,
                            easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
                        )
                    ) { -dir * it } + fadeOut(tween(220))
                    )
            },
            label = "interconnectRoute"
        ) { currentRoute ->
            when {
                currentRoute == DesktopInterconnectRoute.Trusted -> TrustedDevicesView(interconnect)
                connected && peer != null -> BoundInterconnectView(
                    manager = interconnect,
                    peer = peer,
                    onOpenMode = { modeDialogOpen = true },
                    onOpenOutput = { outputDialogOpen = true },
                    onSync = { syncPolicyOpen = true },
                    onUnbind = { unbindConfirmOpen = true }
                )
                currentRoute == DesktopInterconnectRoute.Search -> SearchInterconnectView(interconnect)
                currentRoute == DesktopInterconnectRoute.Waiting -> WaitingInterconnectView(interconnect)
                else -> HomeInterconnectView { route = it }
            }
        }
    }

    interconnect.outgoingPair?.let { pair ->
        OutgoingPairDialog(
            pair = pair,
            onCancel = { interconnect.cancelOutgoingPair() },
            onSubmit = { code -> interconnect.submitPairCode(code) }
        )
    }

    interconnect.incomingPair?.let { pair ->
        IncomingPairDialog(
            pair = pair,
            manager = interconnect,
            onCancel = { interconnect.cancelIncomingPair() }
        )
    }

    if (unbindConfirmOpen) {
        val name = interconnect.boundPeer?.name.orEmpty()
        ConfirmDialog(
            title = "断开连接",
            message = "确定要断开与「$name」的连接吗？",
            confirmText = "断开连接",
            destructive = false,
            onConfirm = {
                unbindConfirmOpen = false
                interconnect.unbind()
            },
            onDismiss = { unbindConfirmOpen = false }
        )
    }

    if (syncPolicyOpen) {
        SyncChoiceDialog(
            peerName = interconnect.boundPeer?.name.orEmpty(),
            onDismiss = { syncPolicyOpen = false },
            onStart = { policy ->
                syncPolicyOpen = false
                interconnect.startSyncAll(policy)
            }
        )
    }

    if (modeDialogOpen) {
        OptionSheet(
            title = "连接模式",
            options = InterconnectMode.entries.map { it.name to it.label },
            selected = interconnect.mode.name,
            onPick = { value ->
                modeDialogOpen = false
                InterconnectMode.entries.firstOrNull { it.name == value }
                    ?.let(interconnect::chooseMode)
            },
            onDismiss = { modeDialogOpen = false }
        )
    }

    if (outputDialogOpen && peer != null) {
        OptionSheet(
            title = "当前播放设备",
            options = listOf(
                interconnect.deviceId to interconnect.deviceName,
                peer.deviceId to peer.name
            ),
            selected = interconnect.outputDeviceId,
            onPick = { targetId ->
                outputDialogOpen = false
                interconnect.setOutputDevice(targetId)
            },
            onDismiss = { outputDialogOpen = false }
        )
    }

    interconnect.syncProgress?.let { progress ->
        SyncProgressDialog(
            progress = progress,
            onDismiss = { interconnect.clearSyncProgress() },
            onCancel = { interconnect.cancelSyncAll() }
        )
    }
}

/** 未绑定时的互联首页：与安卓端一致的入口列表 */
@Composable
private fun HomeInterconnectView(onRouteChange: (DesktopInterconnectRoute) -> Unit) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().smoothScroll(listState),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            DesktopItemRow(
                onClick = { onRouteChange(DesktopInterconnectRoute.Search) },
                text = "连接局域网内其他设备上的 Mizu"
            )
        }
        item {
            DesktopItemRow(
                onClick = { onRouteChange(DesktopInterconnectRoute.Waiting) },
                text = "被局域网内其他设备上的 Mizu 发现"
            )
        }
    }
}

/** 免密设备列表页：横三点打开中央菜单，可取消免密或设为（取消设为）我的设备 */
@Composable
private fun TrustedDevicesView(manager: InterconnectManager) {
    val devices = manager.trustedDevices
    var menuDevice by remember { mutableStateOf<TrustedDevice?>(null) }
    var renamingDevice by remember { mutableStateOf<TrustedDevice?>(null) }
    val listState = rememberLazyListState()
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
            state = listState,
            modifier = Modifier.fillMaxSize().smoothScroll(listState),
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
                        text = device.displayName,
                        color = SaltTheme.colors.text,
                        fontSize = 16.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    GlyphButton(
                        glyph = Glyph.More,
                        onClick = { menuDevice = device },
                        tint = SaltTheme.colors.subText
                    )
                }
            }
        }
    }
    menuDevice?.let { device ->
        val isMyDevice = manager.myDevice?.deviceId == device.deviceId
        CenterOptionDialog(
            title = device.displayName,
            options = listOf(
                "rename" to "重命名",
                "my" to if (isMyDevice) "取消设为我的设备" else "设为我的设备",
                "remove" to "取消免密"
            ),
            selected = if (isMyDevice) "my" else null,
            onPick = { value ->
                menuDevice = null
                when (value) {
                    "rename" -> renamingDevice = device
                    "remove" -> manager.removeTrustedDevice(device.deviceId)
                    "my" -> if (isMyDevice) manager.clearMyDevice() else manager.setMyDevice(device)
                }
            },
            onDismiss = { menuDevice = null }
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

/** 搜索页：未发现设备时居中显示提示，发现后列出设备名 */
@Composable
private fun SearchInterconnectView(manager: InterconnectManager) {
    val devices = manager.searchDevices
    val listState = rememberLazyListState()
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
            state = listState,
            modifier = Modifier.fillMaxSize().smoothScroll(listState),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            items(devices, key = { it.deviceId }) { device ->
                DesktopItemRow(
                    onClick = { manager.requestPair(device) },
                    text = device.name
                )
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

/** 绑定后的互联设置页：连接状态、连接模式与同步入口 */
@Composable
private fun BoundInterconnectView(
    manager: InterconnectManager,
    peer: BoundPeer,
    onOpenMode: () -> Unit,
    onOpenOutput: () -> Unit,
    onSync: () -> Unit,
    onUnbind: () -> Unit
) {
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().smoothScroll(listState),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            ConnectedDeviceRow(
                peerName = peer.name,
                linkState = manager.linkState,
                latencyMs = manager.linkLatencyMs,
                onUnbind = onUnbind
            )
        }
        item { ItemSpacer() }
        item {
            DesktopItemRow(
                onClick = onOpenMode,
                text = "连接模式",
                sub = manager.mode.label
            )
        }
        if (manager.mode == InterconnectMode.Flow) {
            item {
                DesktopItemRow(
                    onClick = onOpenOutput,
                    text = "当前播放设备",
                    sub = if (manager.outputDeviceId == manager.deviceId) {
                        manager.deviceName
                    } else {
                        peer.name
                    }
                )
            }
        }
        item {
            val canSync = manager.isConnected && !manager.isSyncing
            DesktopItemRow(
                onClick = onSync,
                text = "同步全部数据",
                sub = when {
                    manager.isSyncing -> "正在同步..."
                    manager.isConnected -> "把本机全部歌单发送给「${peer.name}」"
                    else -> "等待设备连接后可同步"
                },
                enabled = canSync,
                modifier = if (canSync) Modifier else Modifier.alpha(0.35f)
            )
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
                fontSize = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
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
                .clickable(onClick = onUnbind)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        )
    }
}

/** 被连接方弹出的验证码窗口 */
@Composable
private fun IncomingPairDialog(
    pair: IncomingPair,
    manager: InterconnectManager,
    onCancel: () -> Unit
) {
    val rememberMe = manager.trustIncomingPair
    AppDialog(onDismiss = onCancel) { close ->
        Column(
            modifier = Modifier
                .width(400.dp)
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
                    onClick = close
                )
            }
        }
    }
}

/** 发起方输入验证码的窗口 */
@Composable
private fun OutgoingPairDialog(
    pair: OutgoingPair,
    onCancel: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var code by remember(pair.device.deviceId) { mutableStateOf("") }
    val error = pair.error
    val canSubmit = pair.ready && !pair.submitting && code.length == 6

    AppDialog(onDismiss = onCancel) { close ->
        Column(
            modifier = Modifier
                .width(400.dp)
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
                    .background(SaltTheme.colors.subBackground)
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
                        fontFamily = AppFontFamily,
                        letterSpacing = 3.sp
                    ),
                    cursorBrush = SolidColor(SaltTheme.colors.highlight),
                    modifier = Modifier.fillMaxWidth().trackTextInputFocus()
                )
            }
            if (!error.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = error,
                    color = DestructiveColor,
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
                    onClick = close
                )
                Spacer(modifier = Modifier.width(8.dp))
                DialogActionButton(
                    text = if (pair.submitting) "验证中..." else "确定",
                    color = if (canSubmit) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                    fontWeight = if (canSubmit) FontWeight.Medium else FontWeight.Normal,
                    onClick = { if (canSubmit) onSubmit(code) }
                )
            }
        }
    }
}

@Composable
private fun SyncChoiceDialog(
    peerName: String,
    onDismiss: () -> Unit,
    onStart: (SyncFilePolicy) -> Unit
) {
    var selected by remember { mutableStateOf(SyncFilePolicy.LinkOnly) }
    AppDialog(onDismiss = onDismiss) { close ->
        Column(
            modifier = Modifier
                .width(430.dp)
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
                HoverRow(
                    onClick = { selected = policy },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    selected = selected == policy,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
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
                    onClick = close
                )
                Spacer(modifier = Modifier.width(6.dp))
                DialogActionButton(
                    text = "开始同步",
                    color = SaltTheme.colors.highlight,
                    fontWeight = FontWeight.Medium,
                    onClick = { onStart(selected) }
                )
            }
        }
    }
}

@Composable
private fun SyncProgressDialog(
    progress: SyncProgress,
    onDismiss: () -> Unit,
    onCancel: () -> Unit
) {
    AppDialog(onDismiss = { if (progress.finished) onDismiss() }) { close ->
        Column(
            modifier = Modifier
                .width(400.dp)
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
                                    DestructiveColor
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
                    DestructiveColor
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
                        onClick = close
                    )
                } else {
                    DialogActionButton(
                        text = "取消同步",
                        color = SaltTheme.colors.subText,
                        fontWeight = FontWeight.Medium,
                        onClick = onCancel
                    )
                }
            }
        }
    }
}
