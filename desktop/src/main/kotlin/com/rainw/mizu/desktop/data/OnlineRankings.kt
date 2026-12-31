
package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/** 音源里的一个排行榜条目；rawJson 原样保存，用于取榜单歌曲 */
data class OnlineChart(
    val id: String,
    val title: String,
    val source: String,
    val artworkUrl: String,
    val rawJson: String
)

/** 一个排行榜分组（网易云榜单 / QQ音乐榜单） */
data class OnlineChartGroup(
    val title: String,
    val charts: List<OnlineChart>
)

/** 某个榜单的一页歌曲 */
data class OnlineChartPage(
    val songs: List<OnlineSong>,
    val isEnd: Boolean
)

/**
 * 桌面端排行榜数据源：无 Rhino 插件，直接请求网易云与 QQ 音乐公开接口。
 * 结构与安卓端 OnlineRankings 保持一致，页面层可以共用同一套分页逻辑。
 */
object OnlineRankings {

    var groups by mutableStateOf<List<OnlineChartGroup>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set

    suspend fun ensureLoaded() {
        if (loading) return
        if (loaded && error == null) return
        loading = true
        error = null
        val result = runCatching {
            withContext(Dispatchers.IO) { fetchGroups() }
        }
        loading = false
        loaded = true
        result
            .onSuccess { groups = it }
            .onFailure { error = it.message ?: "获取排行榜失败" }
    }

    private fun fetchGroups(): List<OnlineChartGroup> {
        val groups = ArrayList<OnlineChartGroup>()
        var lastError: Throwable? = null
        runCatching { fetchNeteaseCharts() }
            .onSuccess { charts ->
                if (charts.isNotEmpty()) groups += OnlineChartGroup("网易云榜单", charts)
            }
            .onFailure { lastError = it }
        runCatching { fetchQqCharts() }
            .onSuccess { charts ->
                if (charts.isNotEmpty()) groups += OnlineChartGroup("QQ音乐榜单", charts)
            }
            .onFailure { lastError = it }
        if (groups.isEmpty()) throw lastError ?: IOException("获取排行榜失败")
        return groups
    }

    suspend fun topListDetail(rawJson: String, page: Int): OnlineChartPage = withContext(Dispatchers.IO) {
        val json = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: throw IOException("榜单信息无效")
        val source = json.optString("source")
        val id = json.optString("id")
        when (source) {
            "tx" -> qqTopListDetail(id, page)
            else -> neteaseTopListDetail(id, page)
        }
    }

    // ---------------- 网易云 ----------------

    private fun fetchNeteaseCharts(): List<OnlineChart> {
        val body = request("https://music.163.com/api/toplist", referer = "https://music.163.com/")
        val root = runCatching { JSONObject(body) }.getOrNull()
        val list = root?.optJSONArray("list") ?: root?.optJSONArray("data")
        val charts = ArrayList<OnlineChart>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val id = item.optLong("id").takeIf { it > 0L } ?: continue
                val title = item.optString("name").ifBlank { "榜单" }
                val cover = normalizeUrl(item.optString("coverImgUrl"))
                charts += OnlineChart(
                    id = "wy|$id",
                    title = title,
                    source = "wy",
                    artworkUrl = cover,
                    rawJson = JSONObject()
                        .put("source", "wy")
                        .put("id", id.toString())
                        .put("title", title)
                        .put("artwork", cover)
                        .toString()
                )
            }
        }
        if (charts.isEmpty()) {
            // 接口结构变化时兜底常用的四个官方榜单
            listOf(
                19723756L to "飙升榜",
                3779629L to "新歌榜",
                2884035L to "原创榜",
                3778678L to "热歌榜"
            ).forEach { (id, title) ->
                charts += OnlineChart(
                    id = "wy|$id",
                    title = title,
                    source = "wy",
                    artworkUrl = "",
                    rawJson = JSONObject()
                        .put("source", "wy")
                        .put("id", id.toString())
                        .put("title", title)
                        .toString()
                )
            }
        }
        return charts
    }

    private fun neteaseTopListDetail(chartId: String, page: Int): OnlineChartPage {
        val id = chartId.removePrefix("wy|")
        val p = page.coerceAtLeast(1)
        val offset = (p - 1) * 100
        val body = request(
            "https://music.163.com/api/playlist/track/all?id=$id&limit=100&offset=$offset",
            referer = "https://music.163.com/"
        )
        val root = runCatching { JSONObject(body) }.getOrNull()
        val songsArr = root?.optJSONArray("songs")
        val songs = ArrayList<OnlineSong>()
        if (songsArr != null) {
            for (i in 0 until songsArr.length()) {
                songsArr.optJSONObject(i)?.let { parseNeteaseSong(it) }?.let(songs::add)
            }
        }
        if (songs.isEmpty() && p == 1) {
            val detail = request(
                "https://music.163.com/api/playlist/detail?id=$id",
                referer = "https://music.163.com/"
            )
            val tracks = runCatching { JSONObject(detail) }
                .getOrNull()?.optJSONObject("result")?.optJSONArray("tracks")
            if (tracks != null) {
                for (i in 0 until tracks.length()) {
                    tracks.optJSONObject(i)?.let { parseNeteaseSong(it) }?.let(songs::add)
                }
            }
        }
        return OnlineChartPage(songs, songs.size < 100)
    }

    private fun parseNeteaseSong(item: JSONObject): OnlineSong? {
        val id = item.optLong("id").takeIf { it > 0L } ?: return null
        val names = ArrayList<String>()
        val ar = item.optJSONArray("ar") ?: item.optJSONArray("artists")
        if (ar != null) {
            for (j in 0 until ar.length()) {
                val name = ar.optJSONObject(j)?.optString("name").orEmpty()
                if (name.isNotBlank()) names += name
            }
        }
        val artist = names.joinToString(" / ")
        val albumObj = item.optJSONObject("al") ?: item.optJSONObject("album")
        val album = albumObj?.optString("name").orEmpty()
        val cover = normalizeUrl(albumObj?.optString("picUrl").orEmpty())
        val durationMs = item.optLong("dt").takeIf { it > 0L }
            ?: (item.optLong("duration") * 1000L)
        val title = item.optString("name")
        val raw = JSONObject()
            .put("id", "wy|$id")
            .put("platform", "网易云音乐")
            .put("title", title)
            .put("artist", artist)
            .put("album", album)
            .put("artwork", cover)
            .put("duration", (durationMs / 1000L).toInt().coerceAtLeast(0))
            .put("source", "wy")
            .put("sourceId", id.toString())
            .put("singer", artist)
            .put("albumName", album)
        return OnlineSong(
            id = id.toString(),
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = cover,
            rawJson = raw.toString()
        )
    }

    // ---------------- QQ 音乐 ----------------

    private fun fetchQqCharts(): List<OnlineChart> {
        val url = "https://c.y.qq.com/v8/fcg-bin/fcg_myqq_toplist.fcg?g_tk=5381&format=json" +
            "&inCharset=utf8&outCharset=utf-8&notice=0&platform=h5&needNewCode=1"
        val body = request(url, referer = "https://y.qq.com/")
        val root = runCatching { JSONObject(body) }.getOrNull()
        val list = root?.optJSONObject("data")?.optJSONArray("topList")
        val charts = ArrayList<OnlineChart>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val id = item.optLong("id").takeIf { it > 0L } ?: continue
                val title = item.optString("topTitle").ifBlank { item.optString("title") }.ifBlank { "榜单" }
                val cover = normalizeUrl(item.optString("picUrl").ifBlank { item.optString("frontPicUrl") })
                charts += OnlineChart(
                    id = "tx|$id",
                    title = title,
                    source = "tx",
                    artworkUrl = cover,
                    rawJson = JSONObject()
                        .put("source", "tx")
                        .put("id", id.toString())
                        .put("title", title)
                        .put("artwork", cover)
                        .toString()
                )
            }
        }
        if (charts.isEmpty()) {
            listOf(
                4L to "巅峰榜·流行指数",
                26L to "热歌",
                27L to "新歌",
                62L to "飙升"
            ).forEach { (id, title) ->
                charts += OnlineChart(
                    id = "tx|$id",
                    title = title,
                    source = "tx",
                    artworkUrl = "",
                    rawJson = JSONObject()
                        .put("source", "tx")
                        .put("id", id.toString())
                        .put("title", title)
                        .toString()
                )
            }
        }
        return charts
    }

    private fun qqTopListDetail(chartId: String, page: Int): OnlineChartPage {
        val id = chartId.removePrefix("tx|")
        val p = page.coerceAtLeast(1)
        val begin = (p - 1) * 30
        val url = "https://c.y.qq.com/v8/fcg-bin/fcg_v8_toplist_cp.fcg?g_tk=5381&format=json" +
            "&inCharset=utf8&outCharset=utf-8&notice=0&platform=h5&needNewCode=1" +
            "&tpl=3&page=detail&type=top&topid=$id&song_begin=$begin&song_num=30"
        val body = request(url, referer = "https://y.qq.com/")
        val root = runCatching { JSONObject(body) }.getOrNull()
        val list = root?.optJSONArray("songlist")
        val songs = ArrayList<OnlineSong>()
        if (list != null) {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val data = item.optJSONObject("data") ?: item
                parseQqSong(data, item)?.let(songs::add)
            }
        }
        return OnlineChartPage(songs, songs.size < 30)
    }

    private fun parseQqSong(data: JSONObject, wrapper: JSONObject): OnlineSong? {
        val mid = data.optString("songmid").ifBlank { wrapper.optString("songmid") }
        if (mid.isBlank()) return null
        val singers = ArrayList<String>()
        val singerArr = data.optJSONArray("singer")
        if (singerArr != null) {
            for (j in 0 until singerArr.length()) {
                val name = singerArr.optJSONObject(j)?.optString("name").orEmpty()
                if (name.isNotBlank()) singers += name
            }
        }
        val artist = singers.joinToString(" / ")
        val albumMid = data.optString("albummid")
        val album = data.optString("albumname")
        val artwork = if (albumMid.isNotBlank()) {
            "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg"
        } else {
            ""
        }
        val interval = data.optInt("interval", 0)
        val title = data.optString("songname").trim()
        val songIdNum = data.optLong("songid", 0L).takeIf { it > 0L }
            ?: wrapper.optLong("songid", 0L)
        val raw = JSONObject()
            .put("id", "tx|$mid")
            .put("platform", "蓝克音乐")
            .put("title", title)
            .put("artist", artist)
            .put("album", album)
            .put("artwork", artwork)
            .put("duration", interval)
            .put("source", "tx")
            .put("sourceId", mid)
            .put("singer", artist)
            .put("albumName", album)
        if (songIdNum > 0L) raw.put("songIdNum", songIdNum)
        return OnlineSong(
            id = "tx|$mid",
            title = title,
            artist = artist,
            album = album,
            durationMs = interval * 1000L,
            artworkUrl = artwork,
            source = "tx",
            rawJson = raw.toString()
        )
    }

    private fun normalizeUrl(url: String): String =
        if (url.startsWith("http://")) "https://" + url.removePrefix("http://") else url

    private fun request(url: String, referer: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
            )
            setRequestProperty("Referer", referer)
            setRequestProperty("Accept-Encoding", "gzip")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val decoded = if (connection.contentEncoding.equals("gzip", ignoreCase = true)) {
                    GZIPInputStream(input)
                } else {
                    input
                }
                decoded.use { raw ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = raw.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        if (out.size() > 4 * 1024 * 1024) break
                    }
                    out.toByteArray()
                }
            } ?: ByteArray(0)
            if (code !in 200..299) throw IOException("排行榜接口返回 $code")
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}
