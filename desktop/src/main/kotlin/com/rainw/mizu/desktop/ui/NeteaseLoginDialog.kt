@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.rainw.mizu.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.mizu.desktop.data.NeteaseAccount
import com.rainw.mizu.desktop.data.NeteaseProfile
import com.rainw.mizu.desktop.data.QrLoginSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.net.URI

/** 二维码登录弹窗的界面状态 */
private sealed interface QrUiState {
    data object Loading : QrUiState
    data class Code(val session: QrLoginSession, val hint: String) : QrUiState
    data class Scanned(val session: QrLoginSession) : QrUiState
    data class Expired(val message: String) : QrUiState
    data class Error(val message: String) : QrUiState
    data class Success(val profile: NeteaseProfile?) : QrUiState
}

/** 网易云扫码登录弹窗：展示二维码并轮询登录状态 */
@Composable
fun NeteaseLoginDialog(
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit = {}
) {
    var state by remember { mutableStateOf<QrUiState>(QrUiState.Loading) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var cookieMode by remember { mutableStateOf(false) }

    // 打开弹窗时：已登录就刷新资料，否则申请新的二维码
    LaunchedEffect(refreshKey) {
        if (NeteaseAccount.loggedIn) {
            state = QrUiState.Loading
            val profile = withContext(Dispatchers.IO) {
                runCatching { NeteaseAccount.fetchProfile() }.getOrNull()
            }
            if (NeteaseAccount.loggedIn) {
                if (profile != null) NeteaseAccount.updateProfile(profile)
                state = QrUiState.Success(profile ?: NeteaseAccount.profile)
            } else {
                state = QrUiState.Error("登录已失效，请重新扫码")
            }
            return@LaunchedEffect
        }
        state = QrUiState.Loading
        val session = withContext(Dispatchers.IO) {
            runCatching { NeteaseAccount.createQrSession() }
        }
        state = session.fold(
            onSuccess = { QrUiState.Code(it, "请使用网易云音乐 App 扫码登录") },
            onFailure = { QrUiState.Error(it.message ?: "获取登录二维码失败") }
        )
    }

    // 二维码展示期间每 2 秒轮询一次扫码状态
    val pollSession = when (val current = state) {
        is QrUiState.Code -> current.session
        is QrUiState.Scanned -> current.session
        else -> null
    }
    LaunchedEffect(pollSession?.unikey) {
        val session = pollSession ?: return@LaunchedEffect
        while (isActive) {
            delay(2000)
            val result = withContext(Dispatchers.IO) {
                runCatching { NeteaseAccount.pollQr(session) }
            }
            val polled = result.getOrNull()
            if (polled == null) {
                state = QrUiState.Error(result.exceptionOrNull()?.message ?: "网络异常，请重试")
                break
            }
            when (polled.code) {
                800 -> {
                    state = QrUiState.Expired(polled.message.ifBlank { "二维码已过期" })
                    break
                }
                801 -> {
                    if (state is QrUiState.Scanned) {
                        state = QrUiState.Code(session, "请使用网易云音乐 App 扫码登录")
                    }
                }
                802 -> {
                    state = QrUiState.Scanned(session)
                }
                803 -> {
                    val savedCookie = withContext(Dispatchers.IO) {
                        NeteaseAccount.saveLogin(polled.cookie)
                    }
                    if (savedCookie == null) {
                        state = QrUiState.Error("登录成功但未拿到有效 Cookie，请重试")
                        break
                    }
                    val profile = withContext(Dispatchers.IO) {
                        runCatching { NeteaseAccount.fetchProfile(savedCookie) }.getOrNull()
                    }
                    if (profile != null) NeteaseAccount.updateProfile(profile)
                    state = QrUiState.Success(profile ?: NeteaseAccount.profile)
                    onMessage("已登录网易云账号")
                    break
                }
                else -> {
                    val msg = polled.message
                    if (msg.contains("过期")) {
                        state = QrUiState.Expired(msg)
                        break
                    }
                    // 风控、接口异常等非正常状态不能静默忽略，否则界面会一直停在“已扫码”
                    state = QrUiState.Error(
                        msg.ifBlank { "扫码登录失败（错误码 ${polled.code}）" }
                    )
                    break
                }
            }
        }
    }

    AppDialog(onDismiss = onDismiss) { close ->
        if (cookieMode) {
            CookieLoginPanel(
                onBack = { cookieMode = false },
                onClose = close,
                onLoggedIn = { profile ->
                    cookieMode = false
                    state = QrUiState.Success(profile)
                    onMessage("已登录网易云账号")
                }
            )
            return@AppDialog
        }
        Column(
            modifier = Modifier
                .width(400.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(SaltTheme.colors.popup)
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "网易云账号",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(14.dp))
            when (val current = state) {
                QrUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = "正在获取二维码…", color = SaltTheme.colors.subText, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    DialogFooter(onDismiss = close)
                }

                is QrUiState.Code -> {
                    QrCodeImage(content = current.session.qrUrl)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(text = current.hint, color = SaltTheme.colors.subText, fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        DialogActionButton(
                            text = "Cookie 登录",
                            color = SaltTheme.colors.highlight,
                            onClick = { cookieMode = true }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "刷新二维码",
                            color = SaltTheme.colors.subText,
                            onClick = { refreshKey++ }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.subText,
                            onClick = close
                        )
                    }
                }

                is QrUiState.Scanned -> {
                    QrCodeImage(content = current.session.qrUrl)
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "已扫码，请在手机上确认登录",
                        color = SaltTheme.colors.highlight,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.subText,
                            onClick = close
                        )
                    }
                }

                is QrUiState.Expired -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = current.message.ifBlank { "二维码已过期" },
                            color = SaltTheme.colors.subText,
                            fontSize = 14.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        DialogActionButton(
                            text = "刷新二维码",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = { refreshKey++ }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.subText,
                            onClick = close
                        )
                    }
                }

                is QrUiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(text = current.message, color = DestructiveColor, fontSize = 14.sp)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        DialogActionButton(
                            text = "Cookie 登录",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = { cookieMode = true }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "重试",
                            color = SaltTheme.colors.highlight,
                            onClick = { refreshKey++ }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.subText,
                            onClick = close
                        )
                    }
                }

                is QrUiState.Success -> {
                    Spacer(modifier = Modifier.height(10.dp))
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(32.dp))
                            .background(SaltTheme.colors.subBackground),
                        contentAlignment = Alignment.Center
                    ) {
                        GlyphIcon(
                            glyph = Glyph.Check,
                            color = SaltTheme.colors.highlight,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = current.profile?.nickname?.takeIf { it.isNotBlank() } ?: "已登录网易云账号",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                    if ((current.profile?.userId ?: 0L) > 0L) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "UID ${current.profile?.userId}",
                            color = SaltTheme.colors.subText,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        DialogActionButton(
                            text = "退出登录",
                            color = DestructiveColor,
                            onClick = {
                                NeteaseAccount.logout()
                                onMessage("已退出网易云账号")
                                close()
                            }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "完成",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = close
                        )
                    }
                }
            }
        }
    }
}

/** Cookie 登录：扫码被风控拦截时的备用方式，粘贴网页版登录后的 MUSIC_U 或整段 Cookie */
@Composable
private fun CookieLoginPanel(
    onBack: () -> Unit,
    onClose: () -> Unit,
    onLoggedIn: (NeteaseProfile?) -> Unit
) {
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val openWebLogin: () -> Unit = {
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("https://music.163.com/"))
        }
        Unit
    }
    val pasteFromClipboard = {
        val text = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as? String
        }.getOrNull()
        if (!text.isNullOrBlank()) {
            input = text.trim()
            error = null
        }
    }
    Column(
        modifier = Modifier
            .width(420.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(SaltTheme.colors.popup)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Cookie 登录",
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "1. 点击下方按钮打开网易云网页版并登录",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "2. 登录后按 F12，在 Application / 存储 → Cookies → https://music.163.com 里找到 MUSIC_U，复制它的值或整段 Cookie",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "3. 把复制的内容粘贴到下面",
            color = SaltTheme.colors.subText,
            fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            DialogActionButton(
                text = "打开网页版",
                color = SaltTheme.colors.highlight,
                fontWeight = FontWeight.Medium,
                onClick = openWebLogin
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = "粘贴剪贴板",
                color = SaltTheme.colors.highlight,
                onClick = pasteFromClipboard
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(SaltTheme.colors.subBackground)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (input.isEmpty()) {
                Text(
                    text = "在这里粘贴 MUSIC_U 的值或整段 Cookie",
                    color = SaltTheme.colors.subText,
                    fontSize = 13.sp
                )
            }
            BasicTextField(
                value = input,
                onValueChange = {
                    input = it
                    error = null
                },
                textStyle = TextStyle(
                    color = SaltTheme.colors.text,
                    fontSize = 13.sp,
                    fontFamily = AppFontFamily
                ),
                cursorBrush = SolidColor(SaltTheme.colors.highlight),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(76.dp)
                    .trackTextInputFocus()
            )
        }
        if (!error.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = error.orEmpty(),
                color = DestructiveColor,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            DialogActionButton(
                text = "返回",
                color = SaltTheme.colors.subText,
                onClick = onBack
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = "关闭",
                color = SaltTheme.colors.subText,
                onClick = onClose
            )
            Spacer(modifier = Modifier.width(6.dp))
            DialogActionButton(
                text = if (loading) "登录中…" else "登录",
                color = if (input.isBlank() || loading) SaltTheme.colors.subText else SaltTheme.colors.highlight,
                fontWeight = FontWeight.Medium,
                onClick = {
                    if (input.isBlank() || loading) return@DialogActionButton
                    loading = true
                    error = null
                    val raw = input.trim()
                    val normalized = if (raw.contains("MUSIC_U=")) raw else "MUSIC_U=$raw"
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val saved = NeteaseAccount.saveLogin(normalized)
                                    ?: throw IllegalStateException("没有找到有效的 MUSIC_U")
                                val profile = NeteaseAccount.fetchProfile(saved)
                                    ?: throw IllegalStateException("Cookie 无效或已过期，请重新复制")
                                NeteaseAccount.updateProfile(profile)
                                profile
                            }
                        }
                        loading = false
                        result
                            .onSuccess { onLoggedIn(it) }
                            .onFailure {
                                NeteaseAccount.logout()
                                error = it.message ?: "登录失败，请检查 Cookie 是否正确"
                            }
                    }
                }
            )
        }
    }
}

@Composable
private fun DialogFooter(onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        DialogActionButton(
            text = "关闭",
            color = SaltTheme.colors.highlight,
            fontWeight = FontWeight.Medium,
            onClick = onDismiss
        )
    }
}

/** 用 ZXing 生成二维码矩阵并绘制到画布上 */
@Composable
private fun QrCodeImage(content: String) {
    val matrix = remember(content) {
        runCatching {
            val hints = mapOf(
                EncodeHintType.CHARACTER_SET to "UTF-8",
                EncodeHintType.MARGIN to 1
            )
            QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        }.getOrNull()
    }
    Box(
        modifier = Modifier
            .size(236.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .padding(14.dp),
        contentAlignment = Alignment.Center
    ) {
        if (matrix == null) {
            Text(text = "二维码生成失败", color = Color.Black, fontSize = 13.sp)
            return@Box
        }
        Canvas(modifier = Modifier.size(208.dp)) {
            val modules = matrix.width
            if (modules <= 0) return@Canvas
            val cell = size.width / modules
            drawRect(color = Color.White, size = size)
            for (y in 0 until matrix.height) {
                for (x in 0 until modules) {
                    if (matrix.get(x, y)) {
                        drawRect(
                            color = Color.Black,
                            topLeft = Offset(x * cell, y * cell),
                            size = Size(cell + 0.5f, cell + 0.5f)
                        )
                    }
                }
            }
        }
    }
}
