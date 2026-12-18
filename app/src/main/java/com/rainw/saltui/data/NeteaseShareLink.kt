package com.rainw.saltui.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 网易云分享链接的接管：能解析出歌曲就直接交给播放器，解析不了就还给网易云客户端。
 * 支持完整链接（music.163.com/song?id=…、桌面版 #/song?id=…）和 163cn.tv 短链。
 */
object NeteaseShareLink {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    private const val NETEASE_PKG = "com.netease.cloudmusic"

    private val hosts = setOf("163cn.tv", "music.163.com", "y.music.163.com", "m.music.163.com")

    /** 待处理的分享链接：MainActivity 收到外部 Intent 后写进来，App 消费后清空 */
    var pending: Uri? by mutableStateOf(null)

    fun isSupported(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        return uri.host?.lowercase() in hosts
    }

    /** 解析成可直接播放的歌曲，失败抛 IOException（消息可直接展示给用户） */
    suspend fun resolve(context: Context, uri: Uri): Song = withContext(Dispatchers.IO) {
        val finalUrl = followRedirects(uri.toString())
        val id = songId(Uri.parse(finalUrl)) ?: throw IOException("这个链接里没有歌曲")
        fetchSong(id)
    }

    /** 交回网易云客户端打开；没装客户端就用浏览器 */
    fun openInNetease(context: Context, uri: Uri) {
        val view = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(Intent(view).setPackage(NETEASE_PKG)) }
            .recoverCatching { context.startActivity(view) }
    }

    /** 短链先跟着 302 走到底，拿到带歌曲 id 的完整地址 */
    private fun followRedirects(url: String): String {
        var current = url
        repeat(5) {
            val connection = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", "https://music.163.com/")
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: return current
                    current = URL(URL(current), location).toString()
                } else {
                    return current
                }
            } finally {
                connection.disconnect()
            }
        }
        return current
    }

    /** 从各种形态的链接里取歌曲 id；不是歌曲类的链接返回 null */
    private fun songId(uri: Uri): Long? {
        val path = uri.path.orEmpty()
        val fragment = uri.fragment.orEmpty()
        val isSongLink = listOf(path, fragment).any {
            it.contains("song") || it.contains("track")
        }
        if (!isSongLink) return null

        uri.getQueryParameter("id")?.toLongOrNull()?.let { return it }

        // 桌面分享链接把参数放在 #/song?id=… 里
        if (fragment.isNotBlank()) {
            val inner = Uri.parse("https://music.163.com/" + fragment.trimStart('/'))
            inner.getQueryParameter("id")?.toLongOrNull()?.let { return it }
            inner.pathSegments.lastOrNull()?.toLongOrNull()?.let { return it }
        }

        // /song/123 这种路径形态
        val segments = uri.pathSegments
        val index = segments.indexOfFirst { it == "song" || it == "track" }
        if (index >= 0) segments.getOrNull(index + 1)?.toLongOrNull()?.let { return it }

        return null
    }

    /** 匿名歌曲详情接口足够给出标题 / 歌手 / 专辑 / 封面 */
    private fun fetchSong(id: Long): Song {
        val ids = URLEncoder.encode("[$id]", "UTF-8")
        val url = "https://music.163.com/api/song/detail?ids=$ids"
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
        }
        val text = try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: IOException) {
            throw IOException("访问网易云失败")
        } finally {
            connection.disconnect()
        }
        val json = runCatching { org.json.JSONObject(text) }
            .getOrElse { throw IOException("网易云返回内容异常") }
        val song = json.optJSONArray("songs")?.optJSONObject(0)
            ?: throw IOException("这首歌可能已下架")
        return NeteaseHeartbeat.toSong(song) ?: throw IOException("没取到歌曲信息")
    }
}
