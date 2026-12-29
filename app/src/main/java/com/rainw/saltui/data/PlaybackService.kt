package com.rainw.saltui.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * 播放前台服务：
 * 不息屏时应用处于前台，切歌自然没问题；息屏后应用退到后台，
 * 一首歌播完释放播放器的瞬间容易被系统当成缓存进程冻结或限制联网，
 * 下一首的准备 / 在线取地址就会卡住，直到重新亮屏回到前台。
 * 这里用 mediaPlayback 前台服务把进程保持在活跃状态，配合 MediaPlayer 的唤醒锁，
 * 保证息屏后也能继续自动续播下一首。
 */
class PlaybackService : Service() {

    companion object {
        /** 当前是否已经启动前台服务；避免重复调用 startForegroundService */
        @Volatile
        private var started = false

        fun start(context: Context) {
            if (started) return
            started = true
            val appContext = context.applicationContext
            val intent = Intent(appContext, PlaybackService::class.java)
            val ok = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appContext.startForegroundService(intent)
                } else {
                    appContext.startService(intent)
                }
            }.isSuccess
            if (!ok) started = false
        }

        fun stop(context: Context) {
            if (!started) return
            started = false
            val appContext = context.applicationContext
            runCatching { appContext.stopService(Intent(appContext, PlaybackService::class.java)) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        started = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = SystemMediaSession.foregroundNotification() ?: fallbackNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SystemMediaSession.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(SystemMediaSession.NOTIFICATION_ID, notification)
        }
        // 播放状态保存在进程内的 PlayerController 中，进程若被回收无法单独恢复
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        started = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** 极端情况下通知还没准备好时的兜底通知，避免 startForeground 超时崩溃 */
    private fun fallbackNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    "saltui_playback",
                    "播放控制",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, "saltui_playback")
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(AppIconStyle.notificationIcon(this))
            .setContentTitle("正在播放")
            .setContentText("Mizu")
            .build()
    }
}
