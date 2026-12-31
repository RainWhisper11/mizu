package com.rainw.mizu.desktop.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream

/**
 * 桌面版 QQ 音乐直连接口：搜索歌曲与读取评论（对应安卓端音源插件里的 searchQQ / getQQComments）。
 * 只用于评论区匹配与 QQ 评论展示，不需要登录。
 */
object QqOnline {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        " (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    private const val PAGE_SIZE = 20

    fun search(keyword: String, page: Int = 1): List<OnlineSong> {
        val query = "w=${URLEncoder.encode(keyword, "UTF-8")}" +
            "&format=json&n=20&p=$page&cr=1&g_tk=5381&t=0&aggr=1&lossless=1&flag_qc=0&platform=yqq"
        val text = request("https://c.y.qq.com/soso/fcgi-bin/client_search_cp?$query")
        val d = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val list = d.optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
            ?: return emptyList()
        val out = ArrayList<OnlineSong>(list.length())
        for (i in 0 until list.length()) {
            val s = list.optJSONObject(i) ?: continue
            val mid = s.optString("songmid")
            if (mid.isBlank()) continue
            val singers = ArrayList<String>()
            val singerArr = s.optJSONArray("singer")
            if (singerArr != null) {
                for (j in 0 until singerArr.length()) {
                    val name = singerArr.optJSONObject(j)?.optString("name").orEmpty()
                    if (name.isNotBlank()) singers += name
                }
            }
            val artist = singers.joinToString(" / ")
            val albumMid = s.optString("albummid")
            val album = s.optString("albumname")
            val artwork = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
            val durationMs = (s.optInt("interval", 0) * 1000L).coerceAtLeast(0L)
            val title = s.optString("songname").trim()
            val raw = JSONObject()
                .put("id", "tx|$mid")
                .put("platform", "蓝克音乐")
                .put("title", title)
                .put("artist", artist)
                .put("album", album)
                .put("artwork", artwork)
                .put("duration", s.optInt("interval", 0))
                .put("source", "tx")
                .put("sourceId", mid)
                .put("singer", artist)
                .put("albumName", album)
                .put("songIdNum", s.optLong("songid", 0L))
            out += OnlineSong(
                id = "tx|$mid",
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                artworkUrl = artwork,
                source = "tx",
                rawJson = raw.toString()
            )
        }
        return out
    }

    /** 取 QQ 歌曲数字 id（评论接口只认数字 id）；没有就用歌名 + 歌手再搜一次 */
    private fun resolveSongIdNum(song: OnlineSong): Long {
        val raw = runCatching { JSONObject(song.rawJson) }.getOrNull()
        val direct = raw?.optLong("songIdNum", 0L) ?: 0L
        if (direct > 0L) return direct
        val mid = song.id.substringAfter('|').ifBlank { song.id }
        val keyword = "${song.title.trim()} ${song.artist.trim()}".trim()
        if (keyword.isBlank()) return 0L
        val hit = search(keyword, 1).firstOrNull { it.id.substringAfter('|') == mid }
            ?: search(keyword, 1).firstOrNull()
        val hitRaw = hit?.rawJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        return hitRaw?.optLong("songIdNum", 0L) ?: 0L
    }

    suspend fun comments(song: OnlineSong, page: Int): OnlineCommentPage = withContext(Dispatchers.IO) {
        val p = page.coerceAtLeast(1)
        val sid = resolveSongIdNum(song)
        if (sid <= 0L) return@withContext OnlineCommentPage(emptyList(), true)
        val url = "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg?g_tk=5381&format=json" +
            "&hostuin=0&biztype=1&topid=$sid&cmd=8&pagenum=${p - 1}&pagesize=$PAGE_SIZE&reqtype=2"
        val text = request(url)
        val d = runCatching { JSONObject(text) }.getOrNull()
            ?: throw IOException("QQ 音乐接口返回异常")
        val data = ArrayList<OnlineComment>()
        if (p == 1) {
            val hot = d.optJSONObject("hot_comment")?.optJSONArray("commentlist")
            if (hot != null) {
                for (i in 0 until hot.length()) {
                    val item = hot.optJSONObject(i) ?: continue
                    val mapped = mapComment(item)
                    if (mapped.comment.isNotBlank()) data += mapped
                }
            }
        }
        val list = d.optJSONObject("comment")?.optJSONArray("commentlist")
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val mapped = mapComment(item)
                if (mapped.comment.isNotBlank()) data += mapped
            }
        }
        val total = d.optJSONObject("comment")?.optLong("commenttotal", 0L) ?: 0L
        val isEnd = if (total > 0L) p * PAGE_SIZE >= total else (list?.length() ?: 0) < PAGE_SIZE
        OnlineCommentPage(data, isEnd)
    }

    private fun mapComment(c: JSONObject): OnlineComment {
        val text = stripEm(c.optString("rootcommentcontent").ifBlank { c.optString("commentcontent") }).trim()
        val replies = ArrayList<OnlineCommentReply>()
        val mids = c.optJSONArray("middlecommentcontent")
        if (mids != null) {
            for (i in 0 until mids.length()) {
                val m = mids.optJSONObject(i) ?: continue
                val rc = stripEm(m.optString("subcommentcontent")).trim()
                if (rc.isBlank()) continue
                replies += OnlineCommentReply(
                    id = m.optString("subcommentid"),
                    nickName = m.optString("replynick").removePrefix("@").ifBlank { "匿名用户" },
                    avatar = "",
                    comment = rc,
                    like = 0,
                    createAt = 0L,
                    replyTo = m.optString("replyednick").removePrefix("@")
                )
            }
        } else {
            // 有些返回里 middlecommentcontent 是单个对象
            val m = c.optJSONObject("middlecommentcontent")
            if (m != null) {
                val rc = stripEm(m.optString("subcommentcontent")).trim()
                if (rc.isNotBlank()) {
                    replies += OnlineCommentReply(
                        id = m.optString("subcommentid"),
                        nickName = m.optString("replynick").removePrefix("@").ifBlank { "匿名用户" },
                        avatar = "",
                        comment = rc,
                        like = 0,
                        createAt = 0L,
                        replyTo = m.optString("replyednick").removePrefix("@")
                    )
                }
            }
        }
        return OnlineComment(
            id = c.optString("commentid"),
            nickName = c.optString("nick").ifBlank { "匿名用户" },
            avatar = httpsPic(c.optString("avatarurl")),
            comment = text,
            like = c.optInt("praisenum", 0),
            createAt = c.optLong("time", 0L),
            location = "",
            replies = replies
        )
    }

    private fun stripEm(text: String): String =
        Regex("\\[em\\][^\\[]*\\[/em\\]").replace(text, "")

    private fun httpsPic(url: String): String = when {
        url.isBlank() -> ""
        url.startsWith("http://") -> "https://" + url.removePrefix("http://")
        url.startsWith("//") -> "https:" + url
        url.startsWith("http") -> url
        else -> "https://" + url
    }

    private fun request(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 12000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://y.qq.com/")
            setRequestProperty("Accept-Encoding", "gzip")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("QQ 音乐接口返回 $code")
            val stream = connection.inputStream
            val decoded = if (connection.contentEncoding.equals("gzip", ignoreCase = true)) {
                GZIPInputStream(stream)
            } else {
                stream
            }
            return decoded.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > 4 * 1024 * 1024) break
                }
                out.toString("UTF-8")
            }
        } finally {
            connection.disconnect()
        }
    }
}
