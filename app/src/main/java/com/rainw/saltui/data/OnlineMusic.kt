package com.rainw.saltui.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context as JsContext
import org.mozilla.javascript.Function
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 一条联网搜索结果（保留插件原始条目，取链 / 取词时要原样传回） */
data class OnlineSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val artworkUrl: String,
    /** 插件里的音源标识：kw / wy / tx / kg */
    val source: String,
    val rawJson: String
) {
    fun toSong(): Song = Song(
        id = -id.hashCode().toLong().let { if (it == 0L) -1L else it },
        title = title.ifBlank { "未知曲目" },
        artist = artist.ifBlank { "未知艺术家" },
        album = album,
        durationMs = durationSec.coerceAtLeast(0) * 1000L,
        onlineId = id,
        artworkUrl = artworkUrl.takeIf { it.isNotBlank() },
        remoteJson = rawJson
    )
}

data class OnlinePage(val songs: List<OnlineSong>, val isEnd: Boolean)

/** 联网歌单（目前只有网易云） */
data class OnlineSheet(
    val id: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val count: Int
)

/** 歌单歌曲的一页；title 用来给新建的本地歌单命名 */
data class OnlineSheetPage(
    val songs: List<OnlineSong>,
    val isEnd: Boolean,
    val title: String?
)

/** 在线歌词：原文 + 译文（译文可能没有） */
data class OnlineLyric(val raw: String, val translation: String?) {
    /**
     * 合并成一份 LRC：同一时间点的多行会被歌词解析器归为「正文 + 译文」，
     * 所以直接把译文接在后面即可。
     */
    fun merged(): String {
        val extra = translation?.trim().orEmpty()
        return if (extra.isEmpty()) raw else raw + "\n" + extra
    }
}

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

/**
 * 联网音源：用 Rhino 执行 MusicFree 格式的音源插件（assets/online/lanke.js）。
 * 插件本身是 ES5 + Promise，宿主只需要提供 request(url, options) 这一层网络实现，
 * 以及一个同步结算的 Promise 垫片（见 assets/online/prelude.js）。
 * 所有 JS 调用都串行在同一个后台线程上执行，Rhino 的 Context 也只在该线程内使用。
 */
object OnlineMusic {

    private const val TAG = "OnlineMusic"
    private const val JS_TIMEOUT_SEC = 90L
    private const val DEFAULT_TIMEOUT_MS = 15000

    // 多个 Rhino 引擎并行跑，匹配本地歌曲时可以同时向多个平台发请求
    private const val WORKERS = 3

    private class Engine(
        val cx: JsContext,
        val scope: Scriptable,
        val call: Function
    )

    private val executor = Executors.newFixedThreadPool(WORKERS) { runnable ->
        Thread(runnable, "online-music-js").apply { isDaemon = true }
    }

    private var appContext: Context? = null
    private val localEngine = ThreadLocal<Engine?>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** 只搜某一个平台（kw / wy / tx / kg），首屏更快 */
    fun searchPlatform(source: String, keyword: String, page: Int): OnlinePage {
        val args = JSONArray()
            .put(source)
            .put(keyword)
            .put(page)
            .toString()
        return parsePage(call("__searchSource", args))
    }

    private fun parsePage(result: JSONObject): OnlinePage {
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "搜索失败" })
        }
        val payload = result.optJSONObject("data") ?: return OnlinePage(emptyList(), true)
        val array = payload.optJSONArray("data") ?: JSONArray()
        val songs = ArrayList<OnlineSong>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            songs += OnlineSong(
                id = item.optString("id"),
                title = item.optString("title"),
                artist = item.optString("artist"),
                album = item.optString("album"),
                durationSec = item.optInt("duration"),
                artworkUrl = item.optString("artwork"),
                source = item.optString("source"),
                rawJson = item.toString()
            )
        }
        return OnlinePage(songs, payload.optBoolean("isEnd"))
    }

    /** 取播放地址，quality 直接用插件口径：standard / high / super（=lossless） */
    fun mediaSource(rawJson: String, quality: String = "high"): String? {
        val args = JSONArray()
            .put(JSONObject(rawJson))
            .put(quality)
            .toString()
        val result = call("getMediaSource", args)
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取播放地址失败" })
        }
        val data = result.optJSONObject("data") ?: return null
        return data.optString("url").takeIf { it.startsWith("http") }
    }

    /** 取歌词：原文 + 译文；lyricSource 为「歌词优先源」（auto 表示跟歌曲原平台） */
    fun lyric(rawJson: String, lyricSource: String = "auto"): OnlineLyric? {
        val args = JSONArray().put(JSONObject(rawJson).put("lyricSource", lyricSource)).toString()
        val result = call("getLyric", args)
        if (!result.optBoolean("ok")) return null
        val data = result.optJSONObject("data") ?: return null
        val raw = data.optString("rawLrc")
        if (raw.isBlank()) return null
        val translation = data.optString("translation").takeIf { it.isNotBlank() }
        return OnlineLyric(raw, translation)
    }

    /**
     * 取一页评论（page 从 1 开始，每页 20 条）。
     * 网易云评论已改由 [NeteaseComments] 直接调新版接口获取（能正确拿到楼中楼回复）；
     * 这里现在只用于 QQ 音乐（插件内部对 QQ 评论接口做了适配）。
     */
    fun comments(rawJson: String, page: Int): OnlineCommentPage {
        val args = JSONArray()
            .put(JSONObject(rawJson))
            .put(page)
            .toString()
        val result = call("getMusicComments", args)
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取评论失败" })
        }
        val payload = result.optJSONObject("data") ?: return OnlineCommentPage(emptyList(), true)
        val array = payload.optJSONArray("data") ?: JSONArray()
        val comments = ArrayList<OnlineComment>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val replyArray = item.optJSONArray("replies") ?: JSONArray()
            val replies = ArrayList<OnlineCommentReply>(replyArray.length())
            for (j in 0 until replyArray.length()) {
                val reply = replyArray.optJSONObject(j) ?: continue
                replies += OnlineCommentReply(
                    id = reply.optString("id"),
                    nickName = reply.optString("nickName").ifBlank { "匿名用户" },
                    avatar = reply.optString("avatar"),
                    comment = reply.optString("comment"),
                    like = reply.optInt("like"),
                    createAt = reply.optLong("createAt"),
                    replyTo = reply.optString("replyTo")
                )
            }
            comments += OnlineComment(
                id = item.optString("id"),
                nickName = item.optString("nickName").ifBlank { "匿名用户" },
                avatar = item.optString("avatar"),
                comment = item.optString("comment"),
                like = item.optInt("like"),
                createAt = item.optLong("createAt"),
                location = item.optString("location"),
                replies = replies
            )
        }
        return OnlineCommentPage(comments, payload.optBoolean("isEnd"))
    }

    /** 某个网易云用户公开的歌单列表（免登录，私密歌单拿不到） */
    fun userPlaylists(uid: String): List<OnlineSheet> {
        val result = call("wyUserPlaylists", JSONArray().put(uid).toString())
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取歌单列表失败" })
        }
        val array = result.optJSONArray("data") ?: return emptyList()
        val sheets = ArrayList<OnlineSheet>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            sheets += OnlineSheet(
                id = item.optString("id"),
                title = item.optString("title"),
                artist = item.optString("artist"),
                artworkUrl = item.optString("artwork"),
                count = item.optInt("worksNum")
            )
        }
        return sheets
    }

    /** 取一页歌单歌曲；sheetId 形如 wy|18586762612 */
    fun sheetSongs(sheetId: String, page: Int): OnlineSheetPage {
        val args = JSONArray()
            .put(JSONObject().put("id", sheetId).put("source", "wy"))
            .put(page)
            .toString()
        val result = call("getMusicSheetInfo", args)
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取歌单失败" })
        }
        val data = result.optJSONObject("data") ?: return OnlineSheetPage(emptyList(), true, null)
        val array = data.optJSONArray("musicList") ?: JSONArray()
        val songs = ArrayList<OnlineSong>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            songs += OnlineSong(
                id = item.optString("id"),
                title = item.optString("title"),
                artist = item.optString("artist"),
                album = item.optString("album"),
                durationSec = item.optInt("duration"),
                artworkUrl = item.optString("artwork"),
                source = item.optString("source"),
                rawJson = item.toString()
            )
        }
        val sheet = data.optJSONObject("sheetItem")
        return OnlineSheetPage(
            songs = songs,
            isEnd = data.optBoolean("isEnd"),
            title = sheet?.optString("title")?.takeIf { it.isNotBlank() }
        )
    }

    /** 逐页取完整个歌单（导入 / 同步网络歌曲用），返回歌单名与全部歌曲 */
    fun entireSheet(sheetId: String, maxPages: Int = 20): Pair<String?, List<OnlineSong>> {
        val all = ArrayList<OnlineSong>()
        var title: String? = null
        var page = 1
        while (page <= maxPages) {
            val res = sheetSongs(sheetId, page)
            if (title == null) title = res.title
            if (res.songs.isEmpty()) break
            all += res.songs
            if (res.isEnd) break
            page++
        }
        return title to all
    }

    /** 当前音源文件包含的全部排行榜分组（网易云 / QQ / 酷狗等，由插件现场返回） */
    fun topLists(): List<OnlineChartGroup> {
        val result = call("getTopLists", "[]")
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取排行榜失败" })
        }
        val groupsArray = result.optJSONArray("data") ?: return emptyList()
        val groups = ArrayList<OnlineChartGroup>(groupsArray.length())
        for (i in 0 until groupsArray.length()) {
            val group = groupsArray.optJSONObject(i) ?: continue
            val array = group.optJSONArray("data") ?: continue
            val charts = ArrayList<OnlineChart>(array.length())
            for (j in 0 until array.length()) {
                val item = array.optJSONObject(j) ?: continue
                val id = item.optString("id")
                if (id.isBlank()) continue
                charts += OnlineChart(
                    id = id,
                    title = item.optString("title").ifBlank { "未命名榜单" },
                    source = item.optString("source"),
                    artworkUrl = item.optString("artwork"),
                    rawJson = item.toString()
                )
            }
            if (charts.isNotEmpty()) {
                groups += OnlineChartGroup(
                    title = group.optString("title").ifBlank { "排行榜" },
                    charts = charts
                )
            }
        }
        return groups
    }

    /** 取某个榜单的一页歌曲；chartRawJson 原样传回插件，page 从 1 开始 */
    fun topListDetail(chartRawJson: String, page: Int): OnlineChartPage {
        val args = JSONArray()
            .put(JSONObject(chartRawJson))
            .put(page)
            .toString()
        val result = call("getTopListDetail", args)
        if (!result.optBoolean("ok")) {
            throw IOException(result.optString("error").ifBlank { "获取榜单歌曲失败" })
        }
        val data = result.optJSONObject("data") ?: return OnlineChartPage(emptyList(), true)
        val array = data.optJSONArray("musicList") ?: JSONArray()
        val songs = ArrayList<OnlineSong>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            songs += OnlineSong(
                id = item.optString("id"),
                title = item.optString("title"),
                artist = item.optString("artist"),
                album = item.optString("album"),
                durationSec = item.optInt("duration"),
                artworkUrl = item.optString("artwork"),
                source = item.optString("source"),
                rawJson = item.toString()
            )
        }
        return OnlineChartPage(songs = songs, isEnd = data.optBoolean("isEnd"))
    }

    private fun call(name: String, argsJson: String): JSONObject {
        val raw = runOnJsThread {
            val engine = ensureEngine()
            JsContext.toString(
                engine.call.call(
                    engine.cx,
                    engine.scope,
                    engine.scope,
                    arrayOf<Any>(name, argsJson, 20000.0)
                )
            )
        }
        return runCatching { JSONObject(raw) }
            .getOrElse { JSONObject().put("ok", false).put("error", "音源返回异常：$raw") }
    }

    private fun <T> runOnJsThread(block: () -> T): T {
        return try {
            executor.submit<T> {
                ensureEngine()
                block()
            }.get(JS_TIMEOUT_SEC, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            throw IOException("音源响应超时")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw IOException(e.cause?.message ?: e.message ?: "音源执行失败")
        }
    }

    /** 只在 JS 工作线程内调用；每个线程拥有独立的 Rhino 上下文与插件作用域 */
    private fun ensureEngine(): Engine {
        localEngine.get()?.let { return it }
        val assets = appContext?.assets ?: throw IllegalStateException("OnlineMusic 未初始化")
        val cx = JsContext.enter()
        cx.optimizationLevel = -1
        cx.languageVersion = JsContext.VERSION_ES6
        val newScope = cx.initStandardObjects()

        val requestFn = object : BaseFunction() {
            override fun call(
                cx2: JsContext,
                sc: Scriptable,
                thisObj: Scriptable,
                args: Array<Any?>
            ): Any {
                val url = args.getOrNull(0)?.let { JsContext.toString(it) } ?: ""
                if (url.isEmpty()) throw IllegalArgumentException("缺少请求地址")
                val options = args.getOrNull(1) as? Scriptable
                return fetch(url, options)
            }
        }
        ScriptableObject.putProperty(newScope, "request", requestFn)

        val prelude = assets.open("online/prelude.js").use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
        val plugin = assets.open("online/lanke.js").use { input ->
            input.readBytes().toString(Charsets.UTF_8)
        }
        val started = System.currentTimeMillis()
        cx.evaluateString(newScope, prelude, "prelude.js", 1, null)
        cx.evaluateString(newScope, plugin, "lanke.js", 1, null)
        Log.d(TAG, "音源插件加载完成 ${System.currentTimeMillis() - started}ms")

        val callFn = newScope.get("__call", newScope) as? Function
            ?: throw IllegalStateException("音源插件初始化失败")
        val engine = Engine(cx, newScope, callFn)
        localEngine.set(engine)
        return engine
    }

    /** 插件里 req() 的宿主实现：阻塞式 HTTP，返回响应正文 */
    private fun fetch(url: String, options: Scriptable?): String {
        var method = "GET"
        var body: String? = null
        var timeout = DEFAULT_TIMEOUT_MS
        val headers = LinkedHashMap<String, String>()
        if (options != null) {
            val methodValue = readProperty(options, "method")
            if (methodValue is String && methodValue.isNotBlank()) method = methodValue.uppercase()
            val bodyValue = readProperty(options, "body")
            if (bodyValue is String) body = bodyValue
            val timeoutValue = readProperty(options, "timeout")
            if (timeoutValue is Number) timeout = timeoutValue.toInt().coerceIn(3000, 30000)
            val headerObject = readProperty(options, "headers")
            if (headerObject is Scriptable) {
                for (id in headerObject.ids) {
                    val key = id?.toString() ?: continue
                    val value = ScriptableObject.getProperty(headerObject, key)
                    if (value != null && value !== Scriptable.NOT_FOUND) {
                        headers[key] = JsContext.toString(value)
                    }
                }
            }
        }
        headers["Accept-Encoding"] = "identity"

        var currentUrl = url
        var redirects = 0
        while (true) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeout
                readTimeout = timeout
                instanceFollowRedirects = false
                for ((key, value) in headers) setRequestProperty(key, value)
            }
            try {
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty(
                        "Content-Type",
                        headers["Content-Type"] ?: "application/x-www-form-urlencoded"
                    )
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")
                    if (!location.isNullOrBlank() && redirects < 5) {
                        redirects++
                        currentUrl = if (location.startsWith("http")) {
                            location
                        } else {
                            URL(URL(currentUrl), location).toString()
                        }
                        continue
                    }
                }
                val stream = if (code >= 400) connection.errorStream else connection.inputStream
                val bytes = stream?.use { input ->
                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(chunk)
                        if (read <= 0) break
                        buffer.write(chunk, 0, read)
                        if (buffer.size() > 8 * 1024 * 1024) break
                    }
                    buffer.toByteArray()
                } ?: ByteArray(0)
                val charset = charsetOf(connection.contentType)
                return bytes.toString(charset)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun readProperty(target: Scriptable, name: String): Any? {
        val value = ScriptableObject.getProperty(target, name)
        if (value == null || value === Scriptable.NOT_FOUND) return null
        return JsContext.jsToJava(value, Any::class.java)
    }

    private fun charsetOf(contentType: String?): Charset {
        val match = Regex("charset=([\\w-]+)", RegexOption.IGNORE_CASE).find(contentType ?: "")
        val name = match?.groupValues?.getOrNull(1)
        return runCatching { Charset.forName(name ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
    }
}

/** 联网搜索的本地偏好：记住上次选中的平台 */
object OnlinePrefs {

    private const val PREFS = "saltui_online"
    private const val KEY_PLATFORM = "platform"
    private const val DEFAULT = "wy"

    fun platform(context: Context): String {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PLATFORM, DEFAULT)
        return value?.takeIf { it.isNotBlank() } ?: DEFAULT
    }

    fun setPlatform(context: Context, source: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLATFORM, source)
            .apply()
    }

    // 换 key 让老版本存的 "auto" 失效：默认统一改成网易云，避免「自动」跨源拿到逐句拆分的词
    private const val KEY_LYRIC_SOURCE = "lyric_source_v2"
    private const val LYRIC_DEFAULT = "wy"

    /** 歌词优先源：auto / wy / kw / tx / kg */
    fun lyricSource(context: Context): String {
        val value = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LYRIC_SOURCE, LYRIC_DEFAULT)
        return value?.takeIf { it.isNotBlank() } ?: LYRIC_DEFAULT
    }

    fun setLyricSource(context: Context, source: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LYRIC_SOURCE, source)
            .apply()
    }

    private const val KEY_DEFAULT_ONLINE_SEARCH = "default_online_search"

    /** 点搜索时是否直接进入联网搜索页，默认关 */
    fun defaultOnlineSearch(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEFAULT_ONLINE_SEARCH, false)

    fun setDefaultOnlineSearch(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEFAULT_ONLINE_SEARCH, enabled)
            .apply()
    }

    private const val KEY_PLAYLIST_TAB = "playlist_tab_wy"

    /** 歌单页顶部的标签是否停在「网易云」页，退出后仍然记住 */
    fun playlistTabNetease(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PLAYLIST_TAB, false)

    fun setPlaylistTabNetease(context: Context, netease: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PLAYLIST_TAB, netease)
            .apply()
    }

    private const val KEY_HEARTBEAT = "heartbeat_enabled"

    /** 心动模式：关闭时隐藏播放队列下方的心动模式键，默认开启 */
    fun heartbeatEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HEARTBEAT, true)

    fun setHeartbeatEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HEARTBEAT, enabled)
            .apply()
    }

    private const val KEY_HEARTBEAT_DEDUPE = "heartbeat_dedupe"

    /** 心动模式去重：命中歌单已有歌曲时按概率剔除，默认关闭 */
    fun heartbeatDedupe(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_HEARTBEAT_DEDUPE, false)

    fun setHeartbeatDedupe(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HEARTBEAT_DEDUPE, enabled)
            .apply()
    }
}
