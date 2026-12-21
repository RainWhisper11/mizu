package com.rainw.saltui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.rainw.saltui.data.NeteaseShareLink
import com.rainw.saltui.data.RemoteConnectLink
import com.rainw.saltui.ui.App
import com.rainw.saltui.ui.ImeState

class MainActivity : ComponentActivity() {

    // 播放通知需要通知权限（Android 13 及以上）
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureNotificationPermission()
        // 冷启动时可能是从网易云分享链接进来的
        handleShareIntent(intent)
        // 读取上次保存的歌词样式
        com.rainw.saltui.ui.LyricStyleHolder.attach(applicationContext)
        enableEdgeToEdge()
        // 输入法可见性以 View 层 insets 为准：Compose 的 isImeVisible 在本机一直是 false
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            ImeState.visible = insets.isVisible(WindowInsetsCompat.Type.ime())
            ViewCompat.onApplyWindowInsets(view, insets)
        }
        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 应用已在后台时又点了一次分享链接
        handleShareIntent(intent)
    }

    /** 网易云分享链接交给 NeteaseShareLink，远程连接二维码交给 RemoteConnectLink */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri = intent.data ?: return
        RemoteConnectLink.handleUri(uri)
        if (NeteaseShareLink.isSupported(uri)) NeteaseShareLink.pending = uri
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
