package com.rainw.saltui.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * 歌曲分享：本地文件直接交给系统分享；
 * 联网歌曲可选择下载到缓存后分享文件，或复制所属平台的分享链接。
 */
object SongShare {

    /** 分享本地歌曲的媒体文件 */
    fun shareLocal(context: Context, song: Song) {
        val uri = localUri(context, song)
        send(context, uri, mimeOf(uri), "${song.artist} - ${song.title}")
    }

    /** 按「平台|id」拼接分享链接；未知平台返回 null */
    fun linkOf(onlineId: String?): String? {
        if (onlineId == null) return null
        val source = onlineId.substringBefore('|')
        val id = onlineId.substringAfter('|', "")
        if (id.isBlank()) return null
        return when (source) {
            "wy" -> "https://music.163.com/song?id=$id"
            "kw" -> "https://www.kuwo.cn/play_detail/$id"
            "tx" -> "https://y.qq.com/n/ryqq/songDetail/$id"
            "kg" -> "https://www.kugou.com/song/#hash=$id"
            else -> null
        }
    }

    /** 联网歌曲的分享链接，按音源平台拼接；未知平台返回 null */
    fun onlineLink(song: Song): String? = linkOf(song.onlineId)

    /** 复制联网歌曲的分享链接 */
    fun copyLink(context: Context, song: Song): Boolean {
        val link = onlineLink(song) ?: return false
        return copyText(context, song.title, link)
    }

    /** 复制一段文本到剪贴板 */
    fun copyText(context: Context, label: String, text: String): Boolean {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        return true
    }

    /** 联网歌曲：解析播放地址、下载到缓存，再交给系统分享 */
    suspend fun shareOnlineFile(context: Context, song: Song) {
        val raw = song.remoteJson
        if (raw.isNullOrBlank()) throw IOException("这首歌没有可用的播放地址")
        val url = withContext(Dispatchers.IO) {
            OnlineMusic.mediaSource(raw, "high")
        } ?: throw IOException("无法获取播放地址")
        val extension = extensionOf(url)
        val mime = when (extension) {
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> "audio/mpeg"
        }
        val name = "${sanitize(song.artist)} - ${sanitize(song.title)}.$extension"
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val target = File(dir, name)
            if (!target.exists() || target.length() == 0L) {
                download(url, target)
            }
            target
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        send(context, uri, mime, name)
    }

    /** 本地歌曲对应的内容 Uri：文件路径走 FileProvider，媒体库条目直接查 MediaStore */
    private fun localUri(context: Context, song: Song): Uri {
        if (song.uri.isEmpty()) {
            return android.content.ContentUris.withAppendedId(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                song.id
            )
        }
        val uri = Uri.parse(song.uri)
        if (uri.scheme == "file" && !uri.path.isNullOrEmpty()) {
            return FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                File(uri.path!!)
            )
        }
        return uri
    }

    private fun mimeOf(uri: Uri): String {
        val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        return when (extension) {
            "flac" -> "audio/flac"
            "m4a", "mp4", "m4b" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            "opus" -> "audio/opus"
            "wav" -> "audio/wav"
            "aac" -> "audio/aac"
            "ape" -> "audio/x-ape"
            else -> "audio/*"
        }
    }

    private fun send(context: Context, uri: Uri, mime: String, name: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, name)
            clipData = ClipData.newRawUri(name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "分享歌曲"))
    }

    private fun download(url: String, target: File) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            val code = connection.responseCode
            if (code >= 400) throw IOException("下载失败：HTTP $code")
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (target.length() == 0L) throw IOException("下载失败：文件为空")
        } finally {
            connection.disconnect()
        }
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

    private fun sanitize(value: String): String = value
        .replace(Regex("""[\\/:*?"<>|]"""), "_")
        .trim()
        .ifBlank { "未知曲目" }
        .take(60)
}
