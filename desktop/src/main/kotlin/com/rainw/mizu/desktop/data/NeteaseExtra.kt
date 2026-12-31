package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/** 评论下的一条回复（楼中楼）；replyTo 非空表示回复的是楼内另一位用户 */
data class OnlineCommentReply(
    val id: String,
    val nickName: String,
    val avatar: String,
    val comment: String,
    val like: Int,
    val createAt: Long,
    val replyTo: String = ""
)

/** 一条歌曲评论 */
data class OnlineComment(
    val id: String,
    val nickName: String,
    val avatar: String,
    val comment: String,
    val like: Int,
    val createAt: Long,
    val location: String,
    val replies: List<OnlineCommentReply>
)

/** 一页评论；isEnd 表示没有更多了 */
data class OnlineCommentPage(
    val comments: List<OnlineComment>,
    val isEnd: Boolean
)

/** 刚发表成功的网易云评论，用于在评论区直接本地渲染 */
data class PostedComment(
    val id: String,
    val nickName: String,
    val avatar: String,
    val comment: String,
    val like: Int,
    val createAt: Long,
    val location: String
)

/**
 * 网易云评论：新版评论接口只取顶层评论，再对有回复的评论按条拉取楼中楼回复。
 * 免登录即可读；登录后带 Cookie 也不会影响读取。
 */
object NeteaseComments {

    private const val PAGE_SIZE = 20
    private const val FLOOR_LIMIT = 50
    private const val FLOOR_CONCURRENCY = 4

    suspend fun page(songId: String, page: Int): OnlineCommentPage = withContext(Dispatchers.IO) {
        val cookie = NeteaseAccount.cookie.ifBlank { "os=pc" }
        val p = page.coerceAtLeast(1)
        val offset = (p - 1) * PAGE_SIZE
        val params = JSONObject()
            .put("threadId", "R_SO_4_$songId")
            .put("offset", offset.toString())
            .put("limit", PAGE_SIZE.toString())
            .put("pageNo", p.toString())
            .put("pageSize", PAGE_SIZE.toString())
            .put("orderType", "2")
        val result = NeteaseAccount.weapi(
            "/weapi/comment/resource/comments/get",
            params,
            cookie
        ).json
        if (result.optInt("code") != 200) {
            throw IOException(result.optString("message").ifBlank { "获取评论失败" })
        }
        val data = result.optJSONObject("data")
            ?: return@withContext OnlineCommentPage(emptyList(), true)
        val totalCount = data.optLong("totalCount", 0L)
        val rawList = data.optJSONArray("comments")

        val seen = HashSet<String>()
        val roots = ArrayList<JSONObject>()
        if (p == 1) collectRoots(data.optJSONArray("hotComments"), seen, roots)
        collectRoots(rawList, seen, roots)

        val semaphore = Semaphore(FLOOR_CONCURRENCY)
        val comments = coroutineScope {
            roots.map { root ->
                async {
                    val id = root.optString("commentId")
                    val replies = if (floorCount(root) > 0 && id.isNotBlank()) {
                        semaphore.withPermit {
                            runCatching { fetchFloor(cookie, songId, id) }.getOrDefault(emptyList())
                        }
                    } else {
                        emptyList()
                    }
                    mapComment(root, replies)
                }
            }.awaitAll()
        }.filter { it.comment.isNotBlank() }

        val isEnd = when {
            rawList == null || rawList.length() < PAGE_SIZE -> true
            totalCount > 0 -> offset + rawList.length() >= totalCount
            else -> false
        }
        OnlineCommentPage(comments, isEnd)
    }

    private fun collectRoots(
        array: JSONArray?,
        seen: MutableSet<String>,
        out: MutableList<JSONObject>
    ) {
        if (array == null) return
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            if (item.optLong("parentCommentId", 0L) != 0L) continue
            val id = item.optString("commentId")
            if (id.isBlank() || !seen.add(id)) continue
            out += item
        }
    }

    private fun floorCount(comment: JSONObject): Int {
        val show = comment.optJSONObject("showFloorComment")
        val fromShow = show?.optInt("replyCount", 0) ?: 0
        return maxOf(fromShow, comment.optInt("replyCount", 0))
    }

    private fun fetchFloor(cookie: String, songId: String, parentId: String): List<OnlineCommentReply> {
        val result = NeteaseExtra.postForm(
            "/api/resource/comment/floor/get",
            mapOf(
                "threadId" to "R_SO_4_$songId",
                "parentCommentId" to parentId,
                "limit" to FLOOR_LIMIT.toString(),
                "offset" to "0",
                "time" to "-1",
                "cursor" to "0"
            ),
            cookie
        )
        if (result.optInt("code") != 200) return emptyList()
        val array = result.optJSONObject("data")?.optJSONArray("comments") ?: return emptyList()
        val out = ArrayList<OnlineCommentReply>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val content = item.optString("content").trim()
            if (content.isBlank()) continue
            val user = item.optJSONObject("user") ?: JSONObject()
            val target = item.optJSONArray("beReplied")?.optJSONObject(0)
            val targetId = target?.optString("beRepliedCommentId").orEmpty()
            val targetNick = target?.optJSONObject("user")?.optString("nickname").orEmpty()
            out += OnlineCommentReply(
                id = item.optString("commentId"),
                nickName = user.optString("nickname").ifBlank { "匿名用户" },
                avatar = httpsUrl(user.optString("avatarUrl")),
                comment = content,
                like = item.optInt("likedCount", 0),
                createAt = toSeconds(item.optLong("time", 0L)),
                replyTo = if (targetNick.isNotBlank() && targetId != parentId) targetNick else ""
            )
        }
        return out
    }

    private fun mapComment(root: JSONObject, replies: List<OnlineCommentReply>): OnlineComment {
        val user = root.optJSONObject("user") ?: JSONObject()
        val location = root.optJSONObject("ipLocation")?.optString("location").orEmpty()
        return OnlineComment(
            id = root.optString("commentId"),
            nickName = user.optString("nickname").ifBlank { "匿名用户" },
            avatar = httpsUrl(user.optString("avatarUrl")),
            comment = root.optString("content"),
            like = root.optInt("likedCount", 0),
            createAt = toSeconds(root.optLong("time", 0L)),
            location = location,
            replies = replies
        )
    }

    private fun toSeconds(time: Long): Long = if (time > 10_000_000_000L) time / 1000L else time

    private fun httpsUrl(url: String): String =
        if (url.startsWith("http://")) "https://" + url.substring("http://".length) else url
}

/**
 * 网易云扩展接口（桌面版）：评论发布、心动模式与相关查询。
 * weapi 复用 NeteaseAccount.weapi，明文表单与 GET 接口在这里补齐。
 */
object NeteaseExtra {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        " (KHTML, like Gecko) Chrome/126.0 Safari/537.36"

    /** 网易云歌曲 id：联网网易云歌曲直接取 onlineId；本地歌曲用绑定的网易云条目 */
    fun wyIdOf(song: Song): Long? {
        val direct = song.onlineId
            ?.takeIf { it.startsWith("wy|") }
            ?.substringAfter('|')
            ?.toLongOrNull()
        if (direct != null) return direct
        if (!song.onlineId.isNullOrBlank()) return null
        val matched = OnlineMatchStore.get(song.key) ?: return null
        return wyIdOfMatched(matched)
    }

    fun wyIdOfMatched(matched: OnlineSong): Long? {
        val isWy = matched.id.startsWith("wy|") ||
            matched.source == "wy" ||
            matched.rawJson.contains("\"source\":\"wy\"")
        if (!isWy) return null
        val idText = if (matched.id.startsWith("wy|")) {
            matched.id.substringAfter('|')
        } else {
            runCatching {
                val json = JSONObject(matched.rawJson)
                val sourceId = json.optString("sourceId")
                if (sourceId.isNotBlank()) sourceId else json.optString("id").substringAfter('|')
            }.getOrNull().orEmpty()
        }
        return idText.toLongOrNull()
    }

    fun getApi(path: String, cookie: String): JSONObject =
        requestJson("https://music.163.com$path", "GET", null, cookie)

    fun postForm(path: String, form: Map<String, String>, cookie: String): JSONObject {
        val body = form.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        return requestJson("https://music.163.com$path", "POST", body, cookie)
    }

    private fun requestJson(url: String, method: String, body: String?, cookie: String): JSONObject {
        val text = requestText(url, method, body, cookie)
        return runCatching { JSONObject(text) }.getOrElse { throw IOException("网易云返回内容异常") }
    }

    private fun requestText(url: String, method: String, body: String?, cookie: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
            if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val stream = if (connection.responseCode >= 400) connection.errorStream else connection.inputStream
            return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    /** 发布歌曲评论 / 回复评论；返回刚发表的评论用于本地插入列表 */
    suspend fun addComment(
        songId: String,
        content: String,
        replyCommentId: String? = null
    ): PostedComment = withContext(Dispatchers.IO) {
        val text = content.trim()
        if (text.isEmpty()) throw IOException("评论内容不能为空")
        val target = replyCommentId?.trim().orEmpty()
        val isReply = target.isNotBlank() && target != "0"
        val cookie = NeteaseAccount.cookie
        if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")
        val params = JSONObject()
            .put("threadId", "R_SO_4_$songId")
            .put("content", text)
            .put("type", 1)
        if (isReply) params.put("commentId", target)
        val json = NeteaseAccount.weapi(
            if (isReply) "/weapi/resource/comments/reply" else "/weapi/resource/comments/add",
            params,
            cookie
        ).json
        val code = json.optInt("code", 0)
        when (code) {
            200 -> Unit
            301, -462 -> {
                NeteaseAccount.invalidate()
                throw IOException("网易云登录已失效，请重新登录")
            }
            502 -> throw IOException("操作太频繁，稍后再试")
            else -> throw IOException("发布评论失败（code=$code）")
        }
        buildPostedComment(json, text, cookie)
    }

    private fun buildPostedComment(json: JSONObject, text: String, cookie: String): PostedComment {
        val candidates = listOfNotNull(
            json.optJSONObject("comment"),
            json.optJSONObject("data")?.optJSONObject("comment"),
            json.optJSONObject("data")
        )
        val item = candidates.firstOrNull {
            it.optString("commentId").isNotBlank() || it.optLong("commentId", 0L) > 0L
        }
        val user = item?.optJSONObject("user")
        var nick = user?.optString("nickname").orEmpty()
        var avatar = user?.optString("avatarUrl").orEmpty()
        if (nick.isBlank()) {
            val profile = runCatching {
                NeteaseAccount.weapi("/weapi/nuser/account/get", JSONObject(), cookie)
                    .json.optJSONObject("profile")
            }.getOrNull()
            nick = profile?.optString("nickname").orEmpty()
            avatar = avatar.ifBlank { profile?.optString("avatarUrl").orEmpty() }
        }
        val rawTime = item?.optLong("time", 0L) ?: 0L
        val seconds = when {
            rawTime > 10_000_000_000L -> rawTime / 1000L
            rawTime > 0L -> rawTime
            else -> System.currentTimeMillis() / 1000L
        }
        val id = item?.optString("commentId").orEmpty().ifBlank { "local-${System.currentTimeMillis()}" }
        return PostedComment(
            id = id,
            nickName = nick.ifBlank { "我" },
            avatar = if (avatar.startsWith("http://")) "https://" + avatar.removePrefix("http://") else avatar,
            comment = item?.optString("content").orEmpty().ifBlank { text },
            like = item?.optInt("likedCount", 0) ?: 0,
            createAt = seconds,
            location = item?.optJSONObject("ipLocation")?.optString("location").orEmpty()
        )
    }

    /** 当前登录账号全部网易云歌单里的歌曲 id，用于心动模式去重 */
    suspend fun myPlaylistTrackIds(cookie: String): Set<Long> = withContext(Dispatchers.IO) {
        val uid = accountId(cookie)
        val playlists = getApi("/api/user/playlist?uid=$uid&limit=1000&offset=0", cookie)
            .optJSONArray("playlist") ?: JSONArray()
        val ids = HashSet<Long>()
        for (i in 0 until playlists.length()) {
            val sheet = playlists.optJSONObject(i) ?: continue
            val id = sheet.optLong("id", 0L)
            if (id <= 0L || sheet.optInt("trackCount", 0) <= 0) continue
            runCatching {
                val detail = getApi("/api/v6/playlist/detail?id=$id&n=1000&s=0", cookie)
                val playlist = detail.optJSONObject("playlist") ?: return@runCatching
                val trackIds = playlist.optJSONArray("trackIds")
                if (trackIds != null) {
                    for (j in 0 until trackIds.length()) {
                        val tid = trackIds.optJSONObject(j)?.optLong("id", 0L) ?: 0L
                        if (tid > 0L) ids += tid
                    }
                }
            }
        }
        ids
    }

    /** 账号 id：登录态下用 nuser 接口拿；检测到登录失效时清理本地登录态 */
    fun accountId(cookie: String): Long {
        val json = NeteaseAccount.weapi("/weapi/nuser/account/get", JSONObject(), cookie).json
        val code = json.optInt("code", 0)
        if (code == 301 || code == -462) {
            NeteaseAccount.invalidate()
            throw IOException("网易云登录已失效，请重新登录")
        }
        json.optJSONObject("account")?.optLong("id", 0L)?.takeIf { it > 0 }?.let { return it }
        json.optJSONObject("profile")?.optLong("userId", 0L)?.takeIf { it > 0 }?.let { return it }
        if (json.optJSONObject("account") == null && json.optJSONObject("profile") == null) {
            NeteaseAccount.invalidate()
            throw IOException("网易云登录已失效，请重新登录")
        }
        throw IOException("读取网易云账号信息失败")
    }

    /** 「我喜欢的音乐」歌单 id（specialType = 5） */
    fun likedPlaylistId(cookie: String, uid: Long): String {
        val json = getApi("/api/user/playlist?uid=$uid&limit=1000&offset=0", cookie)
        val list = json.optJSONArray("playlist") ?: JSONArray()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optInt("specialType", 0) == 5) return item.optLong("id", 0L).toString()
        }
        throw IOException("没找到「我喜欢的音乐」歌单")
    }

    /** 喜欢的音乐里的第一首歌，用作心动模式的起点 */
    fun firstTrackId(cookie: String, playlistId: String): Long? {
        val json = runCatching {
            getApi("/api/v6/playlist/detail?id=$playlistId&n=1000&s=0", cookie)
        }.getOrElse {
            getApi("/api/playlist/detail?id=$playlistId", cookie)
        }
        val playlist = json.optJSONObject("playlist") ?: return null
        val tracks = playlist.optJSONArray("tracks")
        if (tracks != null && tracks.length() > 0) {
            return tracks.optJSONObject(0)?.optLong("id", 0L)?.takeIf { it > 0 }
        }
        val ids = playlist.optJSONArray("trackIds")
        if (ids != null && ids.length() > 0) {
            return ids.optJSONObject(0)?.optLong("id", 0L)?.takeIf { it > 0 }
        }
        return null
    }

    /** 接口歌曲结构 → 桌面 OnlineSong，保证取链 / 取词走原有链路 */
    fun toSong(item: JSONObject): Song? {
        val info = unwrapSong(item)
        val id = sequenceOf(
            info.optLong("id", 0L),
            item.optLong("id", 0L),
            info.optLong("songId", 0L),
            item.optLong("songId", 0L),
            info.optLong("trackId", 0L)
        ).firstOrNull { it > 0 } ?: return null

        val artists = info.optJSONArray("ar") ?: info.optJSONArray("artists")
        val names = ArrayList<String>()
        if (artists != null) {
            for (i in 0 until artists.length()) {
                val obj = artists.optJSONObject(i)
                val name = obj?.optString("name").orEmpty().ifBlank { obj?.optString("nickname").orEmpty() }
                if (name.isNotBlank()) names += name
            }
        }
        val artist = names.joinToString(" / ").ifBlank {
            pickString(info, item, "artist", "artistName", "singer", "singers", "arName")
                .ifBlank { "未知艺术家" }
        }
        val album = info.optJSONObject("al") ?: info.optJSONObject("album")
        val albumName = album?.optString("name").orEmpty().ifBlank {
            pickString(info, item, "album", "albumName", "alName")
        }
        val artwork = album?.optString("picUrl").orEmpty()
            .ifBlank { album?.optString("picUrl_str").orEmpty() }
            .ifBlank {
                pickString(
                    info, item,
                    "artwork", "cover", "coverUrl", "picUrl", "albumPic", "albumPicUrl", "img1v1Url"
                )
            }
            .replace("http://", "https://")
        val durationMs = sequenceOf(
            info.optLong("dt", 0L),
            info.optLong("duration", 0L),
            item.optLong("dt", 0L),
            item.optLong("duration", 0L)
        ).firstOrNull { it > 0 } ?: 0L
        val title = pickString(info, item, "name", "title", "songName")

        val raw = JSONObject()
            .put("id", "wy|$id")
            .put("platform", "蓝克音乐")
            .put("title", title)
            .put("artist", artist)
            .put("album", albumName)
            .put("artwork", artwork)
            .put("duration", (durationMs / 1000.0).roundToInt())
            .put("source", "wy")
            .put("sourceId", id.toString())
            .put("singer", artist)
            .put("albumName", albumName)

        return OnlineSong(
            id = "wy|$id",
            title = title.ifBlank { "未知曲目" },
            artist = artist,
            album = albumName,
            durationMs = durationMs,
            artworkUrl = artwork,
            source = "wy",
            rawJson = raw.toString()
        ).toSong()
    }

    private fun unwrapSong(item: JSONObject): JSONObject {
        for (key in listOf("songInfo", "song", "track", "music", "item", "data")) {
            item.optJSONObject(key)?.let { return it }
        }
        return item
    }

    private fun pickString(primary: JSONObject, fallback: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val a = primary.optString(key)
            if (a.isNotBlank() && a != "null") return a
            val b = fallback.optString(key)
            if (b.isNotBlank() && b != "null") return b
        }
        return ""
    }
}

/** 网易云账号里的一个歌单（桌面版） */
data class DesktopNeteaseSheet(
    val id: Long,
    val name: String,
    val trackCount: Int,
    val special: Boolean,
    val coverUrl: String = ""
)

/** 「我的网易云歌单」缓存：歌单页网易云分类使用 */
object DesktopNeteasePlaylists {

    var items by mutableStateOf<List<DesktopNeteaseSheet>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var loadedCookie = ""

    suspend fun refresh() {
        if (loading) return
        loading = true
        error = null
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val cookie = NeteaseAccount.cookie
                if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")
                if (cookie != loadedCookie) {
                    loadedCookie = cookie
                    items = emptyList()
                }
                val uid = NeteaseExtra.accountId(cookie)
                val json = NeteaseExtra.getApi("/api/user/playlist?uid=$uid&limit=1000&offset=0", cookie)
                val list = json.optJSONArray("playlist") ?: JSONArray()
                buildList {
                    for (i in 0 until list.length()) {
                        val item = list.optJSONObject(i) ?: continue
                        val id = item.optLong("id", 0L)
                        if (id <= 0L) continue
                        add(
                            DesktopNeteaseSheet(
                                id = id,
                                name = item.optString("name").ifBlank { "未命名歌单" },
                                trackCount = item.optInt("trackCount", 0),
                                special = item.optInt("specialType", 0) != 0,
                                coverUrl = item.optString("coverImgUrl").replace("http://", "https://")
                            )
                        )
                    }
                }
            }
        }
        loading = false
        loaded = true
        result
            .onSuccess { items = it }
            .onFailure { error = it.message ?: "获取歌单失败" }
    }

    /** 读取网易云歌单歌曲，转成桌面端可直接播放的网络歌曲 */
    suspend fun songs(sheetId: Long): List<Song> = withContext(Dispatchers.IO) {
        val cookie = NeteaseAccount.cookie
        if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")
        val json = runCatching {
            NeteaseExtra.getApi("/api/v6/playlist/detail?id=$sheetId&n=1000&s=0", cookie)
        }.getOrElse {
            NeteaseExtra.getApi("/api/playlist/detail?id=$sheetId", cookie)
        }
        val playlist = json.optJSONObject("playlist") ?: throw IOException("读取歌单失败")
        val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
        buildList {
            for (i in 0 until tracks.length()) {
                tracks.optJSONObject(i)?.let { item ->
                    NeteaseExtra.toSong(item)?.let(::add)
                }
            }
        }
    }

    fun clear() {
        items = emptyList()
        loaded = false
        error = null
        loading = false
        loadedCookie = ""
    }
}

/** 桌面版心动模式：用登录 Cookie 调官方接口拿推荐歌曲 */
object NeteaseHeartbeat {

    private const val PAGE_SIZE = 10
    private const val MAX_BATCH_ROUNDS = 6

    suspend fun fetch(
        seed: Song?,
        count: Int = 30,
        excludeKeys: Set<String> = emptySet(),
        dedupe: Boolean = false
    ): List<Song> = withContext(Dispatchers.IO) {
        val cookie = NeteaseAccount.cookie
        if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")
        val uid = NeteaseExtra.accountId(cookie)
        val likedId = NeteaseExtra.likedPlaylistId(cookie, uid)
        val seedId = seed?.let { NeteaseExtra.wyIdOf(it) }
            ?: NeteaseExtra.firstTrackId(cookie, likedId)
            ?: throw IOException("没找到可用的种子歌曲")
        val existingIds = if (dedupe) runCatching {
            NeteaseExtra.myPlaylistTrackIds(cookie)
        }.getOrElse { error ->
            if (error.message?.contains("登录已失效") == true) throw error
            emptySet()
        } else emptySet()

        val picked = LinkedHashMap<Long, Song>()
        val pendingSeeds = ArrayList<Long>()
        val seenSeeds = HashSet<Long>()
        pendingSeeds += seedId
        seenSeeds += seedId
        var rounds = 0
        while (rounds < MAX_BATCH_ROUNDS && pendingSeeds.isNotEmpty() && picked.size < count) {
            val pageSeed = pendingSeeds.removeAt(pendingSeeds.lastIndex)
            rounds++
            val page = try {
                requestPage(cookie, likedId, pageSeed)
            } catch (e: Exception) {
                if (picked.isEmpty()) throw e
                break
            }
            for (song in page) {
                val wyId = NeteaseExtra.wyIdOf(song) ?: continue
                if (seenSeeds.add(wyId)) pendingSeeds += wyId
                if (wyId == seedId || wyId in picked) continue
                if (song.key in excludeKeys) continue
                if (dedupe && wyId in existingIds && kotlin.random.Random.nextDouble() < 0.75) continue
                picked[wyId] = song
                if (picked.size >= count) break
            }
        }
        if (picked.isEmpty()) throw IOException("心动模式暂时没有返回歌曲")
        picked.values.toList()
    }

    private fun requestPage(cookie: String, playlistId: String, seedId: Long): List<Song> {
        val params = JSONObject()
            .put("songId", seedId)
            .put("playlistId", playlistId)
            .put("startMusicId", seedId)
            .put("type", "fromPlayOne")
            .put("count", PAGE_SIZE)
        val json = NeteaseAccount.weapi("/weapi/playmode/intelligence/list", params, cookie).json
        val code = json.optInt("code", 0)
        if (code != 200) {
            if (code == 301 || code == -462) {
                NeteaseAccount.invalidate()
                throw IOException("网易云登录已失效，请重新登录")
            }
            throw IOException("心动模式加载失败（code=$code）")
        }
        val data = json.optJSONArray("data") ?: JSONArray()
        val missing = ArrayList<Long>()
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            if (item.optJSONObject("songInfo") == null) {
                item.optLong("id", 0L).takeIf { it > 0 }?.let { missing += it }
            }
        }
        val details = if (missing.isNotEmpty()) songDetails(missing, cookie) else emptyMap()
        val songs = ArrayList<Song>(PAGE_SIZE)
        for (i in 0 until data.length()) {
            val item = data.optJSONObject(i) ?: continue
            val info = item.optJSONObject("songInfo") ?: details[item.optLong("id", 0L)] ?: continue
            NeteaseExtra.toSong(info)?.let { songs += it }
        }
        return songs
    }

    private fun songDetails(ids: List<Long>, cookie: String): Map<Long, JSONObject> {
        val c = JSONArray()
        for (id in ids.take(500)) c.put(JSONObject().put("id", id))
        val json = runCatching {
            NeteaseAccount.weapi("/weapi/v3/song/detail", JSONObject().put("c", c.toString()), cookie).json
        }.getOrNull() ?: return emptyMap()
        val songs = json.optJSONArray("songs") ?: return emptyMap()
        val map = HashMap<Long, JSONObject>(songs.length())
        for (i in 0 until songs.length()) {
            val song = songs.optJSONObject(i) ?: continue
            val id = song.optLong("id", 0L)
            if (id > 0) map[id] = song
        }
        return map
    }
}
