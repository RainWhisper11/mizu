package com.rainw.saltui.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.util.Log
import com.rainw.saltui.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * 在线歌曲下载：解析播放地址 → 写入媒体库目录（SAF）→ 通知栏原生进度条。
 */
object OnlineDownloader {

    private const val TAG = "OnlineDownloader"
    private const val CHANNEL_ID = "saltui_online_download"

    suspend fun download(
        context: Context,
        song: Song,
        target: MediaFolderStore.DownloadTarget
    ): Uri {
        val raw = song.remoteJson
        // 优先 320kbps：插件的 high 档就是「320k mp3 优先，逐级降级」
        val url = withContext(Dispatchers.IO) {
            if (raw.isNullOrBlank()) {
                null
            } else {
                runCatching { OnlineMusic.mediaSource(raw, "high") }.getOrNull()
            }
        } ?: throw IOException("无法获取播放地址")

        val extension = extensionOf(url)
        val mime = when (extension) {
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            else -> "audio/mpeg"
        }
        val fileName = "${sanitize(song.artist)} - ${sanitize(song.title)}.$extension"
        val notificationId = notificationIdOf(song)

        ensureChannel(context)
        notifyProgress(context, notificationId, song.title, 0)

        // 先落到缓存文件：写完内嵌元数据再整体拷进媒体库目录
        val cacheFile = File(context.cacheDir, "online_$notificationId.part")
        var document: Uri? = null
        try {
            val bytes = withContext(Dispatchers.IO) {
                downloadToFile(url, cacheFile) { percent ->
                    notifyProgress(context, notificationId, song.title, percent.coerceIn(0, 95))
                }
            }
            withContext(Dispatchers.IO) {
                val cover = loadCover(song.artworkUrl)
                // 顺带取一次歌词，和内嵌标签一起写进去（原文 + 译文，同时间点两行）
                val lyrics = song.remoteJson?.let { raw ->
                    runCatching {
                        OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(context))?.merged()
                    }.getOrNull()
                }
                AudioTagWriter.apply(cacheFile, song, cover, lyrics)
            }
            notifyProgress(context, notificationId, song.title, 96)

            val created = MediaFolderStore.createDocument(context, target, mime, fileName)
                ?: throw IOException("无法在所选目录创建文件，请到设置里重新添加该文件夹以授予写入权限")
            document = created

            withContext(Dispatchers.IO) {
                val output = context.contentResolver.openOutputStream(created)
                    ?: throw IOException("无法写入文件")
                output.use { out ->
                    FileInputStream(cacheFile).use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                }
            }
            Log.d(TAG, "下载完成 ${song.title}，$bytes 字节")

            if (target.tree == null) {
                // 写入默认目录（MediaStore）：结束 pending 后媒体库会自己收录
                DefaultMusicFolder.finishWriting(context, created)
            } else {
                // 让系统媒体库收录这个新文件，之后刷新列表才看得到
                val path = MediaFolderStore.filePathOf(created)
                if (path != null) {
                    withTimeoutOrNull(8000) { scanFile(context, path) }
                }
            }
        } catch (t: Throwable) {
            // 失败时删掉半成品，避免目录里留下坏文件
            document?.let { created ->
                if (target.tree == null) {
                    runCatching { context.contentResolver.delete(created, null, null) }
                } else {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, created) }
                }
            }
            notifyFailed(context, notificationId, song.title, t.message ?: "下载失败")
            throw t
        } finally {
            runCatching { cacheFile.delete() }
        }

        notifyDone(context, notificationId, song.title)
        return document ?: throw IOException("下载文件不存在")
    }

    /** 通知系统扫描单个文件，等扫描结束再返回（最多等 8 秒） */
    private suspend fun scanFile(context: Context, path: String) {
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine<Unit> { continuation ->
                MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ ->
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
    }

    /** 下载到缓存文件，返回字节数 */
    private fun downloadToFile(url: String, file: File, onProgress: (Int) -> Unit): Long {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            val code = connection.responseCode
            if (code >= 400) throw IOException("下载失败：HTTP $code")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        val percent = if (total > 0) {
                            (written * 95 / total).toInt().coerceIn(0, 95)
                        } else {
                            0
                        }
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                    return written
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun loadCover(url: String?): ByteArray? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 12000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            try {
                val bytes = connection.inputStream.use { it.readBytes() }
                bytes.takeIf { it.size in 1..3_000_000 }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun extensionOf(url: String): String {
        val path = runCatching { URL(url).path }.getOrDefault("")
        val raw = path.substringAfterLast('.', "").lowercase(Locale.US)
        return when (raw) {
            "flac" -> "flac"
            "mp3" -> "mp3"
            "m4a" -> "m4a"
            "ogg" -> "ogg"
            "wav" -> "wav"
            else -> "mp3"
        }
    }

    private fun sanitize(value: String): String {
        val cleaned = value
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .ifBlank { "未知曲目" }
        return cleaned.take(60)
    }

    private fun notificationIdOf(song: Song): Int =
        0x510000 + (song.key.hashCode() and 0xFFFF)

    private fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "在线歌曲下载",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "下载联网搜索里的歌曲"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun notifyProgress(context: Context, id: Int, title: String, percent: Int) {
        if (!canNotify(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(AppIconStyle.notificationIcon(context))
            .setContentTitle("正在下载")
            .setContentText(title)
            .setProgress(100, percent.coerceIn(0, 100), false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun notifyDone(context: Context, id: Int, title: String) {
        if (!canNotify(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(AppIconStyle.notificationIcon(context))
            .setContentTitle("下载完成")
            .setContentText(title)
            .setOngoing(false)
            .build()
        runCatching { manager.notify(id, notification) }
    }

    private fun notifyFailed(context: Context, id: Int, title: String, message: String) {
        if (!canNotify(context)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(AppIconStyle.notificationIcon(context))
            .setContentTitle("下载失败")
            .setContentText("$title：$message")
            .setOngoing(false)
            .build()
        runCatching { manager.notify(id, notification) }
    }
}
