package com.rainw.saltui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.rainw.saltui.ui.App
import com.rainw.saltui.ui.ImeState

class MainActivity : ComponentActivity() {

    // 播放通知需要通知权限（Android 13 及以上）
    private val requestNotificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ensureNotificationPermission()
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
