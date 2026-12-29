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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import kotlinx.coroutines.withContext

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
    LaunchedEffect(pollSession) {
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
                    withContext(Dispatchers.IO) { NeteaseAccount.saveLogin(polled.cookie) }
                    if (!NeteaseAccount.loggedIn) {
                        state = QrUiState.Error("登录成功但未拿到有效 Cookie，请重试")
                        break
                    }
                    val profile = withContext(Dispatchers.IO) {
                        runCatching { NeteaseAccount.fetchProfile() }.getOrNull()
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
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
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
                    DialogFooter(onDismiss = onDismiss)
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
                            text = "刷新二维码",
                            color = SaltTheme.colors.subText,
                            onClick = { refreshKey++ }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = onDismiss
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
                            onClick = onDismiss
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
                            onClick = onDismiss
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
                            text = "重试",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = { refreshKey++ }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "关闭",
                            color = SaltTheme.colors.subText,
                            onClick = onDismiss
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
                                onDismiss()
                            }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        DialogActionButton(
                            text = "完成",
                            color = SaltTheme.colors.highlight,
                            fontWeight = FontWeight.Medium,
                            onClick = onDismiss
                        )
                    }
                }
            }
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
