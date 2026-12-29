package com.rainw.saltui.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.compose.ui.graphics.asAndroidBitmap
import com.rainw.saltui.MainActivity
import com.rainw.saltui.R
import com.rainw.saltui.ui.ArtCache

/**
 * 把应用内播放状态接入安卓系统媒体管理：
 * MediaSession 负责锁屏、蓝牙耳机与快捷设置里的媒体控制，
 * 通知栏用 MediaStyle 展示封面和上一首 / 播放暂停 / 下一首。
 * 本类不持有播放器，所有控制都通过构造时传入的回调转交给 PlayerController。
 */
class SystemMediaSession(
    context: Context,
    private val onToggleRequest: () -> Unit,
    private val onNextSong: () -> Unit,
    private val onPreviousSong: () -> Unit,
    private val onSeekTo: (Long) -> Unit
) {

    companion object {
        private const val CHANNEL_ID = "saltui_playback"
        const val NOTIFICATION_ID = 2108

        private const val ACTION_TOGGLE = "com.rainw.saltui.media.TOGGLE"
        private const val ACTION_NEXT = "com.rainw.saltui.media.NEXT"
        private const val ACTION_PREVIOUS = "com.rainw.saltui.media.PREVIOUS"

        /** 通知栏按钮由 MediaActionReceiver 转交过来 */
        @Volatile
        private var instance: SystemMediaSession? = null

        /** 前台服务启动时取当前播放通知，保证 startForeground 一定有通知可展示 */
        fun foregroundNotification(): Notification? = instance?.buildNotification()

        fun dispatch(action: String?) {
            val target = instance ?: return
            when (action) {
                ACTION_TOGGLE -> target.onToggleRequest()
                ACTION_NEXT -> target.onNextSong()
                ACTION_PREVIOUS -> target.onPreviousSong()
            }
        }
    }

    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private val session = MediaSession(appContext, "Mizu").apply {
        setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )
        setCallback(object : MediaSession.Callback() {
            // 系统通常按状态发 onPlay / onPause，这里统一交给 toggle，由播放器自己判断
            override fun onPlay() {
                onToggleRequest()
            }

            override fun onPause() {
                onToggleRequest()
            }

            override fun onStop() {
                onToggleRequest()
            }

            override fun onSkipToNext() {
                onNextSong()
            }

            override fun onSkipToPrevious() {
                onPreviousSong()
            }

            override fun onSeekTo(pos: Long) {
                // 必须显式指向外部属性，否则会递归调用当前重写方法导致栈溢出
                this@SystemMediaSession.onSeekTo(pos)
            }
        })
        isActive = false
    }

    private val sessionActivity = PendingIntent.getActivity(
        appContext,
        0,
        Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    // 封面异步加载结果；只对 artSongKey 对应的歌曲有效
    @Volatile
    private var artSongKey: String? = null

    @Volatile
    private var artBitmap: Bitmap? = null

    @Volatile
    private var lastSong: Song? = null

    @Volatile
    private var lastPlaying = false

    @Volatile
    private var lastDurationMs = 0L

    init {
        ensureChannel()
        session.setSessionActivity(sessionActivity)
        instance = this
    }

    /**
     * 切歌时刷新歌曲信息（标题、歌手、专辑、时长、封面）。
     * 封面在后台线程读取，读到后再补一次元数据。
     */
    fun updateMetadata(song: Song, durationMs: Long = song.durationMs) {
        lastSong = song
        lastDurationMs = if (durationMs > 0L) durationMs else song.durationMs
        val cachedArt = if (artSongKey == song.key) artBitmap else null
        session.setMetadata(buildMetadata(song, lastDurationMs, cachedArt))
        if (cachedArt == null) loadArt(song)
    }

    /**
     * 同步播放状态到系统；[repost] 为 false 时只更新状态，不重建通知
     * （进度轮询每秒调用一次，避免无谓的通知刷新）。
     */
    fun update(
        song: Song?,
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        repost: Boolean = true
    ) {
        lastSong = song
        lastPlaying = isPlaying
        if (song == null) {
            session.isActive = false
            PlaybackService.stop(appContext)
            cancelNotification()
            return
        }
        // 只要有当前歌曲就保持前台服务，暂停后从通知栏 / 蓝牙继续播放也能正常运行
        PlaybackService.start(appContext)
        session.isActive = true
        session.setPlaybackState(buildState(isPlaying, positionMs))
        if (repost) postNotification(song, isPlaying)
    }

    fun release() {
        session.isActive = false
        PlaybackService.stop(appContext)
        cancelNotification()
        runCatching {
            session.setCallback(null)
            session.release()
        }
        if (instance === this) instance = null
    }

    private fun ensureChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "播放控制",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "展示正在播放的歌曲并提供播放控制"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        notificationManager.createNotificationChannel(channel)
    }

    private fun loadArt(song: Song) {
        val key = song.key
        artSongKey = key
        artBitmap = null
        Thread {
            val bitmap = runCatching {
                ArtCache.load(appContext, song, 512)?.asAndroidBitmap()
            }.getOrNull() ?: return@Thread
            if (artSongKey != key) return@Thread
            artBitmap = bitmap
            session.setMetadata(buildMetadata(song, lastDurationMs, bitmap))
            lastSong?.let {
                runCatching {
                    buildNotification(it, lastPlaying)?.let { n ->
                        if (canNotify()) notificationManager.notify(NOTIFICATION_ID, n)
                    }
                }
            }
        }.apply {
            name = "saltui-art"
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    private fun buildMetadata(
        song: Song,
        durationMs: Long,
        art: Bitmap?
    ): MediaMetadata {
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, song.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, song.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs.coerceAtLeast(0L))
        if (art != null) {
            builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
            builder.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
        }
        return builder.build()
    }

    private fun buildState(isPlaying: Boolean, positionMs: Long): PlaybackState =
        PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                    PlaybackState.ACTION_SEEK_TO
            )
            .setState(
                if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                positionMs.coerceAtLeast(0L),
                if (isPlaying) 1f else 0f
            )
            .build()

    private fun postNotification(song: Song, isPlaying: Boolean) {
        if (!canNotify()) return
        val notification = buildNotification(song, isPlaying) ?: return
        runCatching { notificationManager.notify(NOTIFICATION_ID, notification) }
    }

    /** 用最近一次播放状态构建通知；前台服务启动时也会调用 */
    private fun buildNotification(
        song: Song? = lastSong,
        isPlaying: Boolean = lastPlaying
    ): Notification? {
        if (song == null) return null
        val builder = Notification.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(AppIconStyle.notificationIcon(appContext))
            .setContentTitle(song.title)
            .setContentText(song.artist.ifBlank { song.album })
            .setContentIntent(sessionActivity)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .addAction(action(R.drawable.ic_previous, "上一首", ACTION_PREVIOUS, 1))
            .addAction(
                action(
                    if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    if (isPlaying) "暂停" else "播放",
                    ACTION_TOGGLE,
                    2
                )
            )
            .addAction(action(R.drawable.ic_next, "下一首", ACTION_NEXT, 3))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
        val art = if (artSongKey == song.key) artBitmap else null
        if (art != null) builder.setLargeIcon(art)
        return builder.build()
    }

    private fun action(iconRes: Int, title: String, action: String, requestCode: Int): Notification.Action {
        val intent = PendingIntent.getBroadcast(
            appContext,
            requestCode,
            Intent(appContext, MediaActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(
            Icon.createWithResource(appContext, iconRes),
            title,
            intent
        ).build()
    }

    private fun canNotify(): Boolean {
        if (!notificationManager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return appContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun cancelNotification() {
        runCatching { notificationManager.cancel(NOTIFICATION_ID) }
    }
}

/** 通知栏按钮的入口；进程被杀后重新创建时会因为没有实例而被安全忽略 */
class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        SystemMediaSession.dispatch(intent.action)
    }
}
