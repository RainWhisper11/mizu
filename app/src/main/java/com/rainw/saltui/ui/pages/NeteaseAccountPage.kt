package com.rainw.saltui.ui.pages

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import com.moriafly.salt.ui.ItemButton
import com.moriafly.salt.ui.ItemSpacer
import com.moriafly.salt.ui.ItemSwitcher
import com.moriafly.salt.ui.UnstableSaltUiApi
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.OnlinePrefs
import com.rainw.saltui.ui.PressRippleArea

/**
 * 网易云独立子页面：登录账号、退出登录以及心动模式相关设置。
 * 未登录时点击账号项会进入原来的内置网页登录页。
 */
@OptIn(UnstableSaltUiApi::class)
@Composable
fun NeteaseAccountPage(
    loggedIn: Boolean,
    onLogin: (String) -> Unit,
    onLogout: () -> Unit,
    onHeartbeatEnabledChange: (Boolean) -> Unit
) {
    val context = LocalContext.current
    var showLogin by remember { mutableStateOf(false) }
    var heartbeatEnabled by remember { mutableStateOf(OnlinePrefs.heartbeatEnabled(context)) }
    var heartbeatDedupe by remember { mutableStateOf(OnlinePrefs.heartbeatDedupe(context)) }

    if (showLogin) {
        NeteaseLoginPage(
            onSuccess = { cookie ->
                showLogin = false
                onLogin(cookie)
            }
        )
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item { SectionTitle(text = "账号") }
        item {
            PressRippleArea {
                Item(
                    onClick = { showLogin = true },
                    text = "网易云账号",
                    sub = if (loggedIn) "已登录" else "未登录，点此登录",
                    arrowType = ItemArrowType.Arrow
                )
            }
        }
        if (loggedIn) {
            item {
                PressRippleArea {
                    ItemButton(
                        onClick = onLogout,
                        text = "退出登录"
                    )
                }
            }
            item {
                PressRippleArea {
                    ItemButton(
                        onClick = {
                            val cookie = NeteaseAccountStore.cookie(context)
                            if (cookie.isBlank()) {
                                Toast.makeText(context, "当前没有可复制的 Cookie", Toast.LENGTH_SHORT).show()
                            } else {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("netease_cookie", cookie))
                                Toast.makeText(context, "已复制 Cookie", Toast.LENGTH_SHORT).show()
                            }
                        },
                        text = "复制 Cookie"
                    )
                }
            }
        }
        item { ItemSpacer() }
        item { SectionTitle(text = "心动模式") }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = heartbeatEnabled,
                    onChange = { enabled ->
                        heartbeatEnabled = enabled
                        OnlinePrefs.setHeartbeatEnabled(context, enabled)
                        onHeartbeatEnabledChange(enabled)
                    },
                    text = "心动模式",
                    sub = "在播放队列下方开启"
                )
            }
        }
        item {
            PressRippleArea {
                ItemSwitcher(
                    state = heartbeatDedupe,
                    onChange = { enabled ->
                        heartbeatDedupe = enabled
                        OnlinePrefs.setHeartbeatDedupe(context, enabled)
                    },
                    text = "心动模式去重",
                    sub = "适量去除些在歌单已有的歌"
                )
            }
        }
    }
}
