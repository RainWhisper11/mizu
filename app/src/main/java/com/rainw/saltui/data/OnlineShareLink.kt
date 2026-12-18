package com.rainw.saltui.data

import android.net.Uri
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 音源平台的歌曲分享链接解析：从链接里取出平台与歌曲 id。
 * 支持网易云、QQ 音乐、酷我、酷狗，短链会先跟随重定向拿到完整地址。
 */
object OnlineShareLink {

    data class Parsed(val source: String, val id: String) {
        val onlineId: String get() = "$source|$id"
    }

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private val URL_REGEX = Regex("https?://[^\\s]+")

    /**
     * 解析分享文本（可以整段粘贴分享文案，只取其中的链接）；
     * 短链会发一次网络请求跟随重定向。无法识别时返回 null。
     */
    fun parse(raw: String): Parsed? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val link = URL_REGEX.find(text)?.value
            ?.trimEnd(')', '）', ']', '】', ',', '，', '。', '；', ';', '"', '\'', '》', '>')
            ?: return null
        val expanded = expand(link)
        val uri = runCatching { Uri.parse(expanded) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        return when {
            host == "163cn.tv" || host == "music.163.com" ||
                host.endsWith(".music.163.com") -> parseNetease(uri)?.let { Parsed("wy", it) }

            host.endsWith("kuwo.cn") -> parseKuwo(uri)?.let { Parsed("kw", it) }

            host == "y.qq.com" || host.endsWith(".y.qq.com") ->
                parseTx(uri)?.let { Parsed("tx", it) }

            host.endsWith("kugou.com") -> parseKg(uri)?.let { Parsed("kg", it) }

            else -> null
        }
    }

    /** 按解析结果把本地歌曲绑定到对应网络歌曲（元数据先沿用本地，取链 / 取词时再按 id 请求） */
    fun manualOnlineSong(local: Song, parsed: Parsed): OnlineSong {
        val duration = (local.durationMs / 1000L).toInt().coerceAtLeast(0)
        val raw = JSONObject()
            .put("id", parsed.onlineId)
            .put("platform", "蓝克音乐")
            .put("title", local.title)
            .put("artist", local.artist)
            .put("album", local.album)
            .put("artwork", "")
            .put("duration", duration)
            .put("source", parsed.source)
            .put("sourceId", parsed.id)
            .put("singer", local.artist)
            .put("albumName", local.album)
        return OnlineSong(
            id = parsed.onlineId,
            title = local.title,
            artist = local.artist,
            album = local.album,
            durationSec = duration,
            artworkUrl = "",
            source = parsed.source,
            rawJson = raw.toString()
        )
    }

    /** 短链先跟着 302 走到底；网络失败时返回原链接 */
    private fun expand(url: String): String {
        var current = url
        repeat(5) {
            val connection = try {
                (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    setRequestProperty("User-Agent", UA)
                }
            } catch (e: Exception) {
                return current
            }
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location") ?: return current
                    current = runCatching { URL(URL(current), location).toString() }
                        .getOrDefault(current)
                } else {
                    return current
                }
            } catch (e: Exception) {
                return current
            } finally {
                connection.disconnect()
            }
        }
        return current
    }

    private fun parseNetease(uri: Uri): String? {
        val path = uri.path.orEmpty()
        val fragment = uri.fragment.orEmpty()
        // 桌面版分享链接把参数放在 #/song?id=… 里
        if (fragment.isNotBlank()) {
            val inner = Uri.parse("https://music.163.com/" + fragment.trimStart('/'))
            inner.getQueryParameter("id")?.toLongOrNull()?.let { return it.toString() }
            inner.pathSegments.lastOrNull()?.toLongOrNull()?.let { return it.toString() }
        }
        uri.getQueryParameter("id")?.toLongOrNull()?.let { return it.toString() }
        val segments = uri.pathSegments
        val index = segments.indexOfFirst { it == "song" }
        if (index >= 0) segments.getOrNull(index + 1)?.toLongOrNull()?.let { return it.toString() }
        // 日志里出现过 /song/123 这种路径
        if (path.contains("/song/")) {
            path.substringAfterLast('/').toLongOrNull()?.let { return it.toString() }
        }
        return null
    }

    private fun parseKuwo(uri: Uri): String? {
        uri.getQueryParameter("musicId")?.toLongOrNull()?.let { return it.toString() }
        uri.getQueryParameter("rid")?.toLongOrNull()?.let { return it.toString() }
        uri.getQueryParameter("id")?.toLongOrNull()?.let { return it.toString() }
        val segments = uri.pathSegments
        val index = segments.indexOfFirst { it == "play_detail" || it == "playdetail" }
        if (index >= 0) {
            segments.getOrNull(index + 1)
                ?.takeWhile { it.isDigit() }
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        segments.lastOrNull { it.isNotBlank() }
            ?.takeIf { it.all(Char::isDigit) }
            ?.let { return it }
        return null
    }

    private fun parseTx(uri: Uri): String? {
        (uri.getQueryParameter("songmid") ?: uri.getQueryParameter("mid"))
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val segments = uri.pathSegments
        val index = segments.indexOfFirst { it == "songDetail" || it == "song" }
        if (index >= 0) {
            segments.getOrNull(index + 1)
                ?.substringBefore('.')
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return null
    }

    private fun parseKg(uri: Uri): String? {
        val fragment = uri.fragment.orEmpty()
        Regex("hash=([0-9a-zA-Z]+)").find(fragment)?.groupValues?.getOrNull(1)
            ?.let { return it }
        uri.getQueryParameter("hash")?.takeIf { it.isNotBlank() }?.let { return it }
        val segments = uri.pathSegments
        val index = segments.indexOfFirst { it == "mixsong" || it == "songDetail" }
        if (index >= 0) {
            segments.getOrNull(index + 1)
                ?.substringBefore('.')
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        segments.lastOrNull()
            ?.substringBefore('.')
            ?.takeIf { Regex("[0-9a-fA-F]{32}").matches(it) }
            ?.let { return it }
        return null
    }
}
