package com.rainw.saltui.ui.pages

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

// 网易云手机版网页登录页：自带手机端排版，竖屏直接用
private const val LOGIN_URL = "https://music.163.com/m/login"

/**
 * 内置网页登录：打开网易云官方登录页，用户登录成功后网页会写入 MUSIC_U，
 * 这里轮询 Cookie 拿到登录态就回调，外层负责保存并关闭页面。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NeteaseLoginPage(onSuccess: (String) -> Unit) {
    val context = LocalContext.current
    // 不用 State 保存 WebView：销毁时直接拿同一个实例，避免触发重组
    val holder = remember { arrayOfNulls<WebView>(1) }

    LaunchedEffect(Unit) {
        while (true) {
            val cookie = runCatching {
                CookieManager.getInstance().getCookie("https://music.163.com")
            }.getOrNull().orEmpty()
            if (cookie.contains("MUSIC_U=")) {
                onSuccess(cookie)
                break
            }
            delay(800)
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                // 保持 WebView 默认的手机 UA，手机版页面按竖屏排版
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportZoom(true)
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                CookieManager.getInstance().setAcceptCookie(true)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        val host = request.url.host ?: return false
                        // 站内链接留在网页里，外部链接交给系统浏览器
                        if (host.endsWith("music.163.com")) return false
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, request.url))
                        }
                        return true
                    }
                }
                loadUrl(LOGIN_URL)
                holder[0] = this
            }
        }
    )

    DisposableEffect(Unit) {
        onDispose {
            holder[0]?.apply {
                stopLoading()
                destroy()
            }
            holder[0] = null
        }
    }
}
