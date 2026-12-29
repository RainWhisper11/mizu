package com.rainw.saltui.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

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

/** 网易云账号里的一个歌单 */
data class NeteaseSheet(
    val id: Long,
    val name: String,
    val trackCount: Int,
    /** 「我喜欢的音乐」这类系统歌单，不允许改名 / 删除 */
    val special: Boolean
)

/**
 * 网易云歌单的读写接口（weapi）。
 * 只在用户主动操作时调用，频率很低；写失败最多是当次不生效或短暂限流，不影响账号。
 */
object NeteaseApi {

    private fun cookie(context: Context): String {
        val cookie = NeteaseAccountStore.cookie(context)
        if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")
        return cookie
    }

    /** 统一处理 code：200 正常，301 / -462 是登录失效，502 是操作太频繁 */
    private fun checkCode(json: JSONObject, what: String, context: Context) {
        when (val code = json.optInt("code", 0)) {
            200 -> Unit
            301, -462 -> {
                NeteaseSession.expire(context)
                throw IOException(NeteaseSession.EXPIRED_MESSAGE)
            }
            502 -> throw IOException("操作太频繁，稍后再试")
            else -> throw IOException("${what}失败（code=$code）")
        }
    }

    /** 当前账号的歌单列表（含「我喜欢的音乐」） */
    suspend fun myPlaylists(context: Context): List<NeteaseSheet> = withContext(Dispatchers.IO) {
        val cookie = cookie(context)
        val uid = NeteaseHeartbeat.accountId(cookie, context)
        val json = NeteaseHeartbeat.getApi(
            "/api/user/playlist?uid=$uid&limit=1000&offset=0",
            cookie
        )
        val list = json.optJSONArray("playlist") ?: JSONArray()
        buildList {
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                if (id <= 0L) continue
                add(
                    NeteaseSheet(
                        id = id,
                        name = item.optString("name").ifBlank { "未命名歌单" },
                        trackCount = item.optInt("trackCount", 0),
                        special = item.optInt("specialType", 0) != 0
                    )
                )
            }
        }
    }

    /** 歌单里的歌曲（最多取前 1000 首） */
    suspend fun sheetSongs(context: Context, sheetId: Long): List<Song> =
        withContext(Dispatchers.IO) {
            val cookie = cookie(context)
            val json = runCatching {
                NeteaseHeartbeat.getApi("/api/v6/playlist/detail?id=$sheetId&n=1000&s=0", cookie)
            }.getOrElse {
                NeteaseHeartbeat.getApi("/api/playlist/detail?id=$sheetId", cookie)
            }
            val code = json.optInt("code", 0)
            if (code == 301 || code == -462) {
                NeteaseSession.expire(context)
                throw IOException(NeteaseSession.EXPIRED_MESSAGE)
            }
            val playlist = json.optJSONObject("playlist") ?: throw IOException("读取歌单失败")
            val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
            buildList {
                for (i in 0 until tracks.length()) {
                    tracks.optJSONObject(i)?.let { item ->
                        NeteaseHeartbeat.toSong(item)?.let { add(it) }
                    }
                }
            }
        }

    /** 单个网易云歌单里所有歌曲的 id（用 trackIds 避免拉整首歌曲详情） */
    suspend fun playlistTrackIds(context: Context, sheetId: Long): Set<Long> =
        withContext(Dispatchers.IO) {
            val cookie = cookie(context)
            val json = runCatching {
                NeteaseHeartbeat.getApi("/api/v6/playlist/detail?id=$sheetId&n=1000&s=0", cookie)
            }.getOrElse {
                NeteaseHeartbeat.getApi("/api/playlist/detail?id=$sheetId", cookie)
            }
            val code = json.optInt("code", 0)
            if (code == 301 || code == -462) {
                NeteaseSession.expire(context)
                throw IOException(NeteaseSession.EXPIRED_MESSAGE)
            }
            val playlist = json.optJSONObject("playlist") ?: return@withContext emptySet()
            val ids = HashSet<Long>()
            val trackIds = playlist.optJSONArray("trackIds")
            if (trackIds != null) {
                for (i in 0 until trackIds.length()) {
                    val id = trackIds.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                    if (id > 0L) ids += id
                }
            }
            if (ids.isEmpty()) {
                val tracks = playlist.optJSONArray("tracks")
                if (tracks != null) {
                    for (i in 0 until tracks.length()) {
                        val id = tracks.optJSONObject(i)?.optLong("id", 0L) ?: 0L
                        if (id > 0L) ids += id
                    }
                }
            }
            ids
        }

    /** 当前登录账号全部网易云歌单里的歌曲 id，用于心动模式去重 */
    suspend fun myPlaylistTrackIds(context: Context): Set<Long> {
        val appContext = context.applicationContext
        val sheets = myPlaylists(appContext).filter { it.trackCount > 0 }
        if (sheets.isEmpty()) return emptySet()
        return coroutineScope {
            val tasks = sheets.map { sheet ->
                async {
                    runCatching { playlistTrackIds(appContext, sheet.id) }
                }
            }
            val ids = HashSet<Long>()
            for (task in tasks) {
                val result = task.await()
                result
                    .onSuccess { ids += it }
                    .onFailure { error ->
                        if (NeteaseSession.isExpired(error)) throw error
                    }
            }
            ids
        }
    }

    /** 新建歌单，返回新歌单 id */
    suspend fun createPlaylist(context: Context, name: String): Long =
        withContext(Dispatchers.IO) {
            val json = NeteaseHeartbeat.postWeapi(
                "/weapi/playlist/create",
                JSONObject().put("name", name),
                cookie(context)
            )
            checkCode(json, "新建歌单", context)
            json.optLong("id", 0L).takeIf { it > 0L } ?: throw IOException("新建歌单失败")
        }

    /** 批量加歌：只接受网易云来源的歌曲 id */
    suspend fun addTracks(context: Context, sheetId: Long, songIds: List<Long>) {
        if (songIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            val json = NeteaseHeartbeat.postWeapi(
                "/weapi/playlist/manipulate/tracks",
                JSONObject()
                    .put("op", "add")
                    .put("pid", sheetId)
                    .put("trackIds", JSONArray(songIds).toString())
                    .put("imme", "true"),
                cookie(context)
            )
            checkCode(json, "添加歌曲", context)
        }
    }

    /** 从歌单里移除歌曲（只动网络歌单，不影响本地文件） */
    suspend fun removeTracks(context: Context, sheetId: Long, songIds: List<Long>) {
        if (songIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            val json = NeteaseHeartbeat.postWeapi(
                "/weapi/playlist/manipulate/tracks",
                JSONObject()
                    .put("op", "del")
                    .put("pid", sheetId)
                    .put("trackIds", JSONArray(songIds).toString()),
                cookie(context)
            )
            checkCode(json, "移除歌曲", context)
        }
    }

    /** 改名 */
    suspend fun renamePlaylist(context: Context, sheetId: Long, name: String) {
        withContext(Dispatchers.IO) {
            val json = NeteaseHeartbeat.postWeapi(
                "/weapi/playlist/update/name",
                JSONObject()
                    .put("id", sheetId)
                    .put("name", name),
                cookie(context)
            )
            checkCode(json, "重命名歌单", context)
        }
    }

    /**
     * 发布歌曲评论：songId 是网易云歌曲 id（纯数字）。
     * replyCommentId 不为空时表示回复某条评论 / 楼中楼回复，走回复接口并带上被回复评论的 id。
     * 返回刚发表的评论，供评论区直接渲染到列表里，不必整页重新加载。
     */
    suspend fun addComment(
        context: Context,
        songId: String,
        content: String,
        replyCommentId: String? = null
    ): PostedComment {
        val text = content.trim()
        if (text.isEmpty()) throw IOException("评论内容不能为空")
        val target = replyCommentId?.trim().orEmpty()
        val isReply = target.isNotBlank() && target != "0"
        return withContext(Dispatchers.IO) {
            val params = JSONObject()
                .put("threadId", "R_SO_4_$songId")
                .put("content", text)
                .put("type", 1)
            if (isReply) params.put("commentId", target)
            val cookie = cookie(context)
            val json = NeteaseHeartbeat.postWeapi(
                if (isReply) "/weapi/resource/comments/reply" else "/weapi/resource/comments/add",
                params,
                cookie
            )
            checkCode(json, if (isReply) "回复评论" else "发布评论", context)
            buildPostedComment(json, text, cookie)
        }
    }

    /** 从发布接口返回里取刚发表的评论；接口没带用户信息时补拉一次账号资料 */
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
                NeteaseHeartbeat.postWeapi("/weapi/nuser/account/get", JSONObject(), cookie)
                    .optJSONObject("profile")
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
        val id = item?.optString("commentId").orEmpty()
            .ifBlank { "local-${System.currentTimeMillis()}" }
        return PostedComment(
            id = id,
            nickName = nick.ifBlank { "我" },
            avatar = if (avatar.startsWith("http://")) {
                "https://" + avatar.removePrefix("http://")
            } else {
                avatar
            },
            comment = item?.optString("content").orEmpty().ifBlank { text },
            like = item?.optInt("likedCount", 0) ?: 0,
            createAt = seconds,
            location = item?.optJSONObject("ipLocation")?.optString("location").orEmpty()
        )
    }

    /** 删除歌单（歌单里的歌不会从账号里消失） */
    suspend fun deletePlaylist(context: Context, sheetId: Long) {
        withContext(Dispatchers.IO) {
            val json = NeteaseHeartbeat.postWeapi(
                "/weapi/playlist/remove",
                JSONObject().put("ids", "[$sheetId]"),
                cookie(context)
            )
            checkCode(json, "删除歌单", context)
        }
    }
}

/**
 * 「我的网易云歌单」缓存：歌单页、加入歌单菜单与顶栏刷新键共用同一份数据。
 */
object NeteasePlaylists {

    var items by mutableStateOf<List<NeteaseSheet>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    /** 至少成功拉取过一次（失败后切页不必反复自动重试） */
    var loaded by mutableStateOf(false)
        private set

    // 歌单封面：用歌单里最新一首歌的专辑封面，按歌单缓存，刷新列表时清空。
    // 地址落盘保存，冷启动不用为每个歌单重拉一遍歌曲列表。
    private val covers = mutableStateMapOf<Long, String?>()
    // 封面要逐个拉取，串行化避免一次点开就并发几十个请求
    private val coverMutex = Mutex()
    private var coverPrefs: android.content.SharedPreferences? = null
    private var coversLoaded = false

    private fun prefs(context: Context): android.content.SharedPreferences =
        coverPrefs ?: context.applicationContext
            .getSharedPreferences(COVER_PREFS, Context.MODE_PRIVATE)
            .also { coverPrefs = it }

    /** 启动后第一次进网易云页时调用：把上次存的封面地址读回内存 */
    fun loadCachedCovers(context: Context) {
        if (coversLoaded) return
        coversLoaded = true
        val raw = prefs(context).getString(KEY_COVERS, null) ?: return
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return
        json.keys().forEach { key ->
            val id = key.toLongOrNull() ?: return@forEach
            covers[id] = json.optString(key).takeIf { it.isNotBlank() }
        }
    }

    private fun putCover(context: Context, sheetId: Long, url: String?) {
        covers[sheetId] = url
        val p = prefs(context)
        val json = runCatching { JSONObject(p.getString(KEY_COVERS, null) ?: "{}") }
            .getOrDefault(JSONObject())
        if (url.isNullOrBlank()) {
            json.remove(sheetId.toString())
        } else {
            json.put(sheetId.toString(), url)
        }
        p.edit().putString(KEY_COVERS, json.toString()).apply()
    }

    private fun clearCovers(context: Context) {
        covers.clear()
        prefs(context).edit().remove(KEY_COVERS).apply()
    }

    fun cover(sheetId: Long): String? = covers[sheetId]

    suspend fun loadCover(context: Context, sheet: NeteaseSheet) {
        if (covers.containsKey(sheet.id)) return
        coverMutex.withLock {
            if (covers.containsKey(sheet.id)) return
            val url = runCatching {
                val songs = NeteaseApi.sheetSongs(context.applicationContext, sheet.id)
                // 我喜欢的音乐按收藏时间倒序（最新在最前），自建歌单按添加顺序（最新在最后）
                if (sheet.special) songs.firstOrNull()?.artworkUrl else songs.lastOrNull()?.artworkUrl
            }.getOrNull()
            putCover(context, sheet.id, url)
        }
    }

    /** 拉取歌单列表；只有顶栏手动刷新才清封面（新建 / 改名后封面没变，清了会短暂空图） */
    suspend fun refresh(context: Context, resetCovers: Boolean = false) {
        if (loading) return
        loading = true
        error = null
        val result = runCatching {
            NeteaseApi.myPlaylists(context.applicationContext)
        }
        loading = false
        loaded = true
        result
            .onSuccess {
                items = it
                // 最新一首歌可能变了，封面重新取
                if (resetCovers) clearCovers(context)
            }
            .onFailure { error = it.message ?: "获取歌单失败" }
    }

    /** 退出登录时清空，避免下一个账号看到上一个账号的歌单与封面 */
    fun clear(context: Context) {
        items = emptyList()
        loaded = false
        error = null
        loading = false
        coversLoaded = false
        clearCovers(context)
    }

    /**
     * 网易云歌曲的 id：联网网易云歌曲直接取 onlineId；
     * 本地歌曲绑定了网易云歌曲时用绑定条目的 id；其它平台歌曲没有。
     */
    fun wyIdOf(context: Context, song: Song): Long? {
        val direct = song.onlineId
            ?.takeIf { it.startsWith("wy|") }
            ?.substringAfter('|')
            ?.toLongOrNull()
        if (direct != null) return direct
        if (!song.onlineId.isNullOrBlank()) return null
        val matched = OnlineMatchStore.get(context, song.key) ?: return null
        return wyIdOfMatched(matched)
    }

    /** 从一条绑定记录里取网易云歌曲 id；不是网易云来源时返回 null */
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

    private const val COVER_PREFS = "netease_playlist_covers"
    private const val KEY_COVERS = "covers"
}
