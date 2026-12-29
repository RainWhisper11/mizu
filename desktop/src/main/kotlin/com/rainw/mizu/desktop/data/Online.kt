package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.max

/** 一条通过网络匹配到的歌曲（目前只接网易云） */
data class OnlineSong(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String,
    val source: String = "wy",
    /** 来源插件返回的原始 JSON，跨设备同步 / 绑定后取链时保留 */
    val rawJson: String = ""
) {
    /** 插件里的完整标识，例如 wy|123456；兼容 id 本身已经是完整标识的旧数据 */
    val onlineId: String
        get() = if (id.startsWith("$source|")) id else "$source|$id"

    /** 插件字段里的时长（秒） */
    val durationSec: Int get() = (durationMs / 1000L).toInt().coerceAtLeast(0)

    /** 转成歌单 / 历史里保存的网络歌曲 */
    fun toSong(): Song = Song(
        id = -onlineId.hashCode().toLong().let { if (it == 0L) -1L else it },
        title = title.ifBlank { "未知曲目" },
        artist = artist.ifBlank { "未知艺术家" },
        album = album,
        durationMs = durationMs,
        filePath = "",
        formatInfo = "",
        addedAtMs = 0L,
        onlineId = onlineId,
        artworkUrl = artworkUrl.takeIf { it.isNotBlank() },
        remoteJson = rawJson.takeIf { it.isNotBlank() }
    )
}

/** 解析 wy|123456 形式的网络歌曲标识 */
internal fun parseOnlineId(onlineId: String?): Pair<String, String>? {
    val raw = onlineId?.trim().orEmpty()
    if (raw.isEmpty()) return null
    val at = raw.indexOf('|')
    if (at <= 0 || at == raw.length - 1) return null
    val source = raw.substring(0, at)
    val id = raw.substring(at + 1)
    if (id.isBlank()) return null
    return source to id
}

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
        val uri = runCatching { URI(expanded) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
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
            id = parsed.id,
            title = local.title,
            artist = local.artist,
            album = local.album,
            durationMs = local.durationMs,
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
            } catch (_: Exception) {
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
            } catch (_: Exception) {
                return current
            } finally {
                connection.disconnect()
            }
        }
        return current
    }

    private fun queryParameter(uri: URI, name: String): String? {
        val rawQuery = uri.rawQuery ?: return null
        for (part in rawQuery.split('&')) {
            if (part.isEmpty()) continue
            val at = part.indexOf('=')
            val rawName = if (at >= 0) part.substring(0, at) else part
            val rawValue = if (at >= 0) part.substring(at + 1) else ""
            if (decode(rawName) == name) return decode(rawValue)
        }
        return null
    }

    private fun decode(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun pathSegments(uri: URI): List<String> =
        uri.path.orEmpty().split('/').filter { it.isNotEmpty() }

    private fun parseNetease(uri: URI): String? {
        val path = uri.path.orEmpty()
        val fragment = uri.fragment.orEmpty()
        // 桌面版分享链接把参数放在 #/song?id=… 里
        if (fragment.isNotBlank()) {
            val inner = runCatching {
                URI("https://music.163.com/" + fragment.trimStart('/'))
            }.getOrNull()
            if (inner != null) {
                queryParameter(inner, "id")?.toLongOrNull()?.let { return it.toString() }
                pathSegments(inner).lastOrNull()?.toLongOrNull()?.let { return it.toString() }
            }
        }
        queryParameter(uri, "id")?.toLongOrNull()?.let { return it.toString() }
        val segments = pathSegments(uri)
        val index = segments.indexOfFirst { it == "song" }
        if (index >= 0) segments.getOrNull(index + 1)?.toLongOrNull()?.let { return it.toString() }
        // 日志里出现过 /song/123 这种路径
        if (path.contains("/song/")) {
            path.substringAfterLast('/').toLongOrNull()?.let { return it.toString() }
        }
        return null
    }

    private fun parseKuwo(uri: URI): String? {
        queryParameter(uri, "musicId")?.toLongOrNull()?.let { return it.toString() }
        queryParameter(uri, "rid")?.toLongOrNull()?.let { return it.toString() }
        queryParameter(uri, "id")?.toLongOrNull()?.let { return it.toString() }
        val segments = pathSegments(uri)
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

    private fun parseTx(uri: URI): String? {
        (queryParameter(uri, "songmid") ?: queryParameter(uri, "mid"))
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val segments = pathSegments(uri)
        val index = segments.indexOfFirst { it == "songDetail" || it == "song" }
        if (index >= 0) {
            segments.getOrNull(index + 1)
                ?.substringBefore('.')
                ?.takeIf { it.isNotBlank() }
                ?.let { return it }
        }
        return null
    }

    private fun parseKg(uri: URI): String? {
        val fragment = uri.fragment.orEmpty()
        Regex("hash=([0-9a-zA-Z]+)").find(fragment)?.groupValues?.getOrNull(1)
            ?.let { return it }
        queryParameter(uri, "hash")?.takeIf { it.isNotBlank() }?.let { return it }
        val segments = pathSegments(uri)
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

/** 在线歌词：原文 + 译文（译文可能没有） */
data class OnlineLyric(val raw: String, val translation: String?) {
    /** 合并成一份 LRC：译文行与原文行时间戳相同，解析时会归为「正文 + 译文」 */
    fun merged(): String {
        val extra = translation?.trim().orEmpty()
        return if (extra.isEmpty()) raw else raw + "\n" + extra
    }
}

/** 网易云公开接口：搜索歌曲、取歌词、下载封面；不需要登录 */
object NeteaseOnline {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"

    /**
     * 按关键词搜索歌曲。使用 cloudsearch 接口，返回结果里带封面地址与时长（毫秒）。
     */
    fun search(keyword: String, limit: Int = 10, offset: Int = 0): List<OnlineSong> {
        val form = "s=" + URLEncoder.encode(keyword, "UTF-8") +
            "&type=1&limit=$limit&offset=$offset"
        val body = request(
            url = "https://music.163.com/api/cloudsearch/pc",
            method = "POST",
            body = form,
            contentType = "application/x-www-form-urlencoded"
        )
        val result = JSONObject(body).optJSONObject("result") ?: return emptyList()
        val songs = result.optJSONArray("songs") ?: return emptyList()
        val list = ArrayList<OnlineSong>(songs.length())
        for (i in 0 until songs.length()) {
            val item = songs.optJSONObject(i) ?: continue
            val id = item.optLong("id").takeIf { it > 0L } ?: continue
            val art = buildString {
                val ar = item.optJSONArray("ar") ?: item.optJSONArray("artists")
                if (ar != null) {
                    val names = ArrayList<String>()
                    for (j in 0 until ar.length()) {
                        val name = ar.optJSONObject(j)?.optString("name").orEmpty()
                        if (name.isNotBlank()) names += name
                    }
                    append(names.joinToString(" / "))
                }
            }
            val albumObj = item.optJSONObject("al") ?: item.optJSONObject("album")
            val album = albumObj?.optString("name").orEmpty()
            val cover = albumObj?.optString("picUrl").orEmpty()
                .let { if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it }
            val durationMs = item.optLong("dt").takeIf { it > 0L }
                ?: (item.optLong("duration") * 1000L)
            val title = item.optString("name")
            val raw = JSONObject()
                .put("id", "wy|$id")
                .put("platform", "网易云音乐")
                .put("title", title)
                .put("artist", art)
                .put("album", album)
                .put("artwork", cover)
                .put("duration", (durationMs / 1000L).toInt().coerceAtLeast(0))
                .put("source", "wy")
                .put("sourceId", id.toString())
                .put("singer", art)
                .put("albumName", album)
            list += OnlineSong(
                id = id.toString(),
                title = title,
                artist = art,
                album = album,
                durationMs = durationMs,
                artworkUrl = cover,
                rawJson = raw.toString()
            )
        }
        return list
    }

    /** 按歌曲 id 取歌词原文与译文 */
    fun lyric(songId: String): OnlineLyric? {
        val body = request(
            url = "https://music.163.com/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1",
            method = "GET"
        )
        val json = JSONObject(body)
        if (json.optBoolean("nolyric") || json.optBoolean("uncollected")) return null
        val raw = json.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (raw.isBlank()) return null
        val translation = json.optJSONObject("tlyric")
            ?.optString("lyric")
            ?.takeIf { it.isNotBlank() }
        return OnlineLyric(raw, translation)
    }

    /** 下载远程图片字节（封面）；失败返回 null */
    fun downloadBytes(url: String): ByteArray? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > 8 * 1024 * 1024) break
                }
                out.toByteArray()
            }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun request(
        url: String,
        method: String,
        body: String? = null,
        contentType: String = "application/x-www-form-urlencoded"
    ): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 6000
            readTimeout = 10000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
            setRequestProperty("Accept-Encoding", "gzip")
        }
        try {
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType)
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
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
            if (code !in 200..299) error("网易云接口返回 $code")
            return bytes.toString(Charsets.UTF_8)
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * 本地歌曲与网络歌曲的绑定关系（平台 + id）。
 * 自动匹配和手动输入分享链接的结果都按本地歌曲 key 存在这里，以后取歌词 / 封面等可以直接复用。
 */
object OnlineMatchStore {

    private val lock = Any()
    private var loaded = false
    private val matches = LinkedHashMap<String, OnlineSong>()

    /** 每次写入 +1：让界面需要时能感知到绑定变化 */
    var version by mutableStateOf(0)
        private set

    fun get(localKey: String): OnlineSong? = synchronized(lock) {
        ensureLoaded()
        matches[localKey]
    }

    fun all(): Map<String, OnlineSong> = synchronized(lock) {
        ensureLoaded()
        LinkedHashMap(matches)
    }

    fun put(localKey: String, online: OnlineSong) = synchronized(lock) {
        ensureLoaded()
        matches[localKey] = online
        saveLocked()
        version++
    }

    /** 批量写入绑定关系，只落盘一次 */
    fun putAll(entries: List<Pair<String, OnlineSong>>) {
        if (entries.isEmpty()) return
        synchronized(lock) {
            ensureLoaded()
            var changed = false
            for ((key, online) in entries) {
                if (key.isBlank()) continue
                matches[key] = online
                changed = true
            }
            if (!changed) return
            saveLocked()
            version++
        }
    }

    /** 在线歌曲对应的来源绑定条目；缺少在线 id 或原始数据时返回 null */
    fun onlineSongOf(song: Song): OnlineSong? {
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() } ?: return null
        val raw = song.remoteJson?.takeIf { it.isNotBlank() } ?: return null
        val source = runCatching { JSONObject(raw).optString("source") }
            .getOrDefault("")
            .ifBlank { onlineId.substringBefore('|') }
        val bareId = if (onlineId.startsWith("$source|")) {
            onlineId.removePrefix("$source|")
        } else {
            onlineId
        }
        return OnlineSong(
            id = bareId,
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = song.durationMs,
            artworkUrl = song.artworkUrl.orEmpty(),
            source = source,
            rawJson = raw
        )
    }

    /** 把联网歌曲本身登记为来源绑定（用于从网易云导入等在线条目） */
    fun rememberSources(songs: List<Song>) {
        val entries = songs.mapNotNull { song ->
            val online = onlineSongOf(song) ?: return@mapNotNull null
            song.key to online
        }
        putAll(entries)
    }

    fun remove(localKey: String) {
        synchronized(lock) {
            ensureLoaded()
            if (matches.remove(localKey) != null) {
                saveLocked()
                version++
            }
        }
    }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        runCatching {
            val file = AppPaths.onlineMatchesFile
            if (!file.isFile) return@runCatching
            val text = file.readText(Charsets.UTF_8).trim()
            if (text.isEmpty()) return@runCatching
            if (text.startsWith("[")) {
                val array = JSONArray(text)
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val key = item.optString("key")
                    if (key.isBlank()) continue
                    val online = onlineFromJson(item.optJSONObject("online")) ?: continue
                    matches[key] = online
                }
            } else {
                // 兼容旧版扁平对象格式：{ "本地key": { id, title, ... } }
                val root = JSONObject(text)
                for (key in root.keys()) {
                    val item = root.optJSONObject(key) ?: continue
                    val id = item.optString("id")
                    if (id.isBlank()) continue
                    val source = item.optString("source").ifBlank { "wy" }
                    val bareId = if (id.startsWith("$source|")) id.removePrefix("$source|") else id
                    val durationMs = item.optLong("durationMs", 0L)
                        .takeIf { it > 0L }
                        ?: (item.optLong("duration", 0L) * 1000L)
                    matches[key] = OnlineSong(
                        id = bareId,
                        title = item.optString("title"),
                        artist = item.optString("artist"),
                        album = item.optString("album"),
                        durationMs = durationMs,
                        artworkUrl = item.optString("artworkUrl").ifBlank { item.optString("artwork") },
                        source = source,
                        rawJson = item.optString("raw").ifBlank { item.optString("remoteJson") }
                    )
                }
            }
        }
    }

    private fun onlineFromJson(item: JSONObject?): OnlineSong? {
        if (item == null) return null
        val rawId = item.optString("id")
        if (rawId.isBlank()) return null
        val source = item.optString("source").ifBlank { rawId.substringBefore('|') }
        val bareId = if (rawId.startsWith("$source|")) rawId.removePrefix("$source|") else rawId
        val durationMs = item.optLong("durationMs", 0L)
            .takeIf { it > 0L }
            ?: (item.optLong("duration", 0L) * 1000L)
        return OnlineSong(
            id = bareId,
            title = item.optString("title"),
            artist = item.optString("artist"),
            album = item.optString("album"),
            durationMs = durationMs,
            artworkUrl = item.optString("artwork").ifBlank { item.optString("artworkUrl") },
            source = source,
            rawJson = item.optString("raw").ifBlank { item.optString("remoteJson") }
        )
    }

    private fun saveLocked() {
        runCatching {
            val array = JSONArray()
            for ((key, online) in matches) {
                val onlineJson = JSONObject()
                    .put("id", online.onlineId)
                    .put("title", online.title)
                    .put("artist", online.artist)
                    .put("album", online.album)
                    .put("duration", online.durationSec)
                    .put("artwork", online.artworkUrl)
                    .put("source", online.source)
                    .put("raw", online.rawJson)
                array.put(
                    JSONObject()
                        .put("key", key)
                        .put("online", onlineJson)
                )
            }
            AppPaths.onlineMatchesFile.writeText(array.toString(), Charsets.UTF_8)
        }
    }
}

/**
 * 在线歌词与封面：本地没有歌词 / 封面时，按保守规则匹配网易云歌曲并补全。
 * 匹配规则与手机端 OnlineMatcher 一致：歌名（去掉 feat. 段落）完全一致、歌手至少一个对上、
 * 两边都有时长时要求时长接近，宁可匹配失败也不乱配。
 */
object OnlineMatcher {

    private val gates = Semaphore(2)
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val noMatch = ConcurrentHashMap.newKeySet<String>()

    private val SPACE = Regex("\\s+")
    private val BRACKET_FEAT = Regex(
        "[（(\\[【]\\s*(feat\\.?|ft\\.?|featuring|with)\\b[^）)\\]】]*[）)\\]】]",
        RegexOption.IGNORE_CASE
    )
    private val BARE_FEAT = Regex(
        "\\s+(feat\\.?|ft\\.?|featuring)\\b.*$",
        RegexOption.IGNORE_CASE
    )
    private val ARTIST_SEPARATOR = Regex(
        """\s*(?:/|,|，|、|&|;|；|\+|×|\bfeat\.?|\bft\.?|\bwith\b|\bx\b)\s*""",
        RegexOption.IGNORE_CASE
    )

    /** 批量匹配并保存成功的结果，返回匹配失败的歌曲（保持传入顺序） */
    suspend fun matchAll(
        songs: List<Song>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }
    ): List<Song> = coroutineScope {
        val targets = songs.filter { it.onlineId == null }
        if (targets.isEmpty()) return@coroutineScope emptyList()
        val total = targets.size
        val done = AtomicInteger(0)
        val gate = Semaphore(6)
        val hits = targets.map { song ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    val hit = runCatching { matchOne(song) }.getOrNull()
                    val now = done.incrementAndGet()
                    withContext(Dispatchers.Main) { onProgress(now, total) }
                    hit
                }
            }
        }.awaitAll()
        val entries = ArrayList<Pair<String, OnlineSong>>()
        val failed = ArrayList<Song>()
        hits.forEachIndexed { index, hit ->
            val song = targets[index]
            if (hit != null) {
                entries += song.key to hit
            } else {
                failed += song
            }
        }
        OnlineMatchStore.putAll(entries)
        failed
    }

    /** 匹配单首歌；找不到可信结果返回 null */
    suspend fun matchOne(song: Song): OnlineSong? = withContext(Dispatchers.IO) {
        if (song.onlineId != null) return@withContext null
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isBlank() || title == "未知曲目") return@withContext null
        if (artist.isBlank() || artist == "未知艺术家") return@withContext null
        runCatching { searchBest(song) }.getOrNull()
    }

    /** 取本地歌曲对应的网易云歌曲：先查已保存的匹配记录，没有就搜索并打分 */
    suspend fun match(song: Song): OnlineSong? {
        // 已绑定关系优先，即使歌曲标题 / 歌手未知也直接复用；避免未知元数据挡住已保存的绑定
        OnlineMatchStore.get(song.key)?.let { return it }
        val title = song.title.trim()
        val artist = song.artist.trim()
        if (title.isBlank() || title == "未知曲目") return null
        if (artist.isBlank() || artist == "未知艺术家") return null
        if (song.key in noMatch) return null
        val mutex = locks.getOrPut(song.key) { Mutex() }
        return mutex.withLock {
            OnlineMatchStore.get(song.key)?.let { return@withLock it }
            if (song.key in noMatch) return@withLock null
            try {
                val hit = withContext(Dispatchers.IO) {
                    gates.withPermit { searchBest(song) }
                }
                if (hit == null) {
                    noMatch += song.key
                } else {
                    OnlineMatchStore.put(song.key, hit)
                }
                hit
            } catch (_: Throwable) {
                // 网络异常不记为“没有匹配”，下次再试
                null
            }
        }
    }

    private fun searchBest(song: Song): OnlineSong? {
        val artists = splitArtists(song.artist)
        val firstArtist = artists.firstOrNull() ?: song.artist.trim()
        val keyword = "${song.title.trim()} $firstArtist".trim()
        val candidates = NeteaseOnline.search(keyword, limit = 10)
        return candidates
            .mapNotNull { candidate -> score(song, candidate)?.let { candidate to it } }
            .maxByOrNull { it.second }
            ?.first
    }

    /** 返回匹配得分；不满足保守规则时返回 null */
    private fun score(local: Song, online: OnlineSong): Int? {
        val localTitle = normalizedTitle(local.title)
        val onlineTitle = normalizedTitle(online.title)
        if (localTitle.isBlank() || onlineTitle.isBlank()) return null
        if (localTitle != onlineTitle) return null

        val localArtists = artistSet(local.artist)
        val onlineArtists = artistSet(online.artist)
        if (localArtists.isEmpty() || onlineArtists.isEmpty()) return null
        if (localArtists.intersect(onlineArtists).isEmpty()) return null

        if (local.durationMs > 0L && online.durationMs > 0L) {
            val diff = abs(local.durationMs - online.durationMs)
            val tolerance = max(3000L, (local.durationMs * 0.03).toLong())
            if (diff > tolerance) return null
        }

        var score = 10
        if (normalize(local.title) == normalize(online.title)) score += 2
        score += if (localArtists == onlineArtists) 5 else 3
        val localAlbum = normalize(local.album)
        if (localAlbum.isNotEmpty() && localAlbum == normalize(online.album)) score += 2
        if (local.durationMs > 0L && online.durationMs > 0L) {
            val diff = abs(local.durationMs - online.durationMs)
            if (diff <= 1500L) score += 2
        }
        return score
    }

    private fun normalize(raw: String): String =
        Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace(SPACE, "")

    /** 歌名归一化：去掉 feat. 段落（括号内外），其余保持原样 */
    private fun normalizedTitle(raw: String): String {
        var text = Normalizer.normalize(raw.trim(), Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
        text = BRACKET_FEAT.replace(text, " ")
        text = BARE_FEAT.replace(text, " ")
        return text.replace(SPACE, "")
    }

    private fun splitArtists(raw: String): List<String> =
        raw.split(ARTIST_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未知艺术家" }
            .distinctBy { it.lowercase(Locale.ROOT) }

    private fun artistSet(raw: String): Set<String> =
        splitArtists(raw)
            .map { normalize(it) }
            .filter { it.isNotBlank() && it != "unknown" }
            .toSet()
}

/** 在线歌词读取：按本地歌曲 key 落盘缓存，离线也能重复显示 */
object OnlineLyrics {

    /**
     * 由互联层注入：向绑定的手机请求插件歌词。
     * 参数为 onlineId 与 remoteJson，返回合并译文后的 LRC 文本；未连接或失败时返回 null。
     */
    var remoteLyricProvider: (suspend (onlineId: String, remoteJson: String?) -> String?)? = null

    suspend fun load(song: Song): Lyrics? {
        readCache(song.key)?.let { cached ->
            LyricsParser.parse(cached, credit = "ONLINE")?.let { return it }
        }
        val parsedId = parseOnlineId(song.onlineId)
        var source: String? = parsedId?.first
        var wyId: String? = parsedId?.takeIf { it.first == "wy" }?.second
        var remoteJson = song.remoteJson
        if (parsedId == null) {
            val matched = OnlineMatcher.match(song) ?: return null
            source = matched.source
            if (matched.source == "wy") {
                wyId = matched.id
            } else {
                remoteJson = matched.rawJson
            }
        }
        var merged: String? = null
        // 网易云直接走公开歌词接口；其它来源或接口失败时向手机插件请求
        if (wyId != null) {
            merged = withContext(Dispatchers.IO) {
                runCatching { NeteaseOnline.lyric(wyId)?.merged() }.getOrNull()
            }
        }
        if (merged.isNullOrBlank() && source != null && source != "wy") {
            val provider = remoteLyricProvider
            if (provider != null) {
                merged = runCatching {
                    provider(song.onlineId ?: "", remoteJson)
                }.getOrNull()
            }
        }
        if (merged.isNullOrBlank() && source == "wy" && wyId != null) {
            // 网易云公开接口无结果时，再兜底尝试手机插件的歌词源设置
            val provider = remoteLyricProvider
            if (provider != null) {
                merged = runCatching {
                    provider(song.onlineId ?: "wy|$wyId", remoteJson)
                }.getOrNull()
            }
        }
        if (merged.isNullOrBlank()) return null
        val parsed = LyricsParser.parse(merged, credit = "ONLINE") ?: return null
        withContext(Dispatchers.IO) {
            runCatching { cacheFile(song.key).writeText(merged, Charsets.UTF_8) }
        }
        return parsed
    }

    private fun cacheFile(songKey: String): File =
        File(AppPaths.onlineLyricsDir, md5Hex(songKey) + ".lrc")

    private fun readCache(songKey: String): String? = runCatching {
        val file = cacheFile(songKey)
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    }.getOrNull()
}

/**
 * 网络歌曲播放：把音频下载到本地缓存再交给现有解码器播放。
 * 优先使用手机通过互联传来的插件解析地址（支持 kw / wy / tx / kg），
 * 没有手机地址时网易云退回外链地址。不支持的歌曲会返回明确的中文错误。
 */
object OnlineAudio {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    private const val MAX_BYTES = 300L * 1024 * 1024
    private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "ogg", "aiff", "aif", "m4a", "mp4")

    private fun cachedFile(source: String, id: String): File? {
        val dir = AppPaths.onlineAudioDir
        val files = dir.listFiles() ?: return null
        return files
            .filter {
                it.isFile && it.name.startsWith("${source}_${id}.") &&
                    !it.name.endsWith(".part") && it.length() > 512L
            }
            .maxByOrNull { it.lastModified() }
    }

    private fun refererFor(source: String): String = when (source) {
        "kw" -> "https://www.kuwo.cn/"
        "tx" -> "https://y.qq.com/"
        "kg" -> "https://www.kugou.com/"
        else -> "https://music.163.com/"
    }

    private fun openFollowing(url: String, source: String): Pair<HttpURLConnection, String> {
        var current = url
        for (step in 0 until 6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                // Java 的 HttpURLConnection 不会自动跟随 https -> http 的跨协议重定向，必须手动跟随
                instanceFollowRedirects = false
                connectTimeout = 8000
                readTimeout = 15000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", refererFor(source))
                setRequestProperty("Accept-Encoding", "identity")
                if (source == "wy") {
                    val cookie = NeteaseAccount.cookie
                    if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
                }
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IllegalStateException("网络歌曲获取失败（$code）")
                current = URL(URL(current), location).toString()
                continue
            }
            return conn to current
        }
        throw IllegalStateException("网络歌曲重定向次数过多")
    }

    private fun extensionOf(url: String, contentType: String): String {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in AUDIO_EXTS) return ext
        val ct = contentType.lowercase(Locale.ROOT)
        return when {
            ct.contains("flac") -> "flac"
            ct.contains("wav") || ct.contains("wave") -> "wav"
            ct.contains("aiff") -> "aiff"
            ct.contains("ogg") -> "ogg"
            ct.contains("m4a") || ct.contains("mp4") -> "m4a"
            else -> "mp3"
        }
    }

    private fun looksLikeAudio(prefix: ByteArray, count: Int, contentType: String): Boolean {
        if (count >= 4) {
            val head = String(prefix, 0, 4, Charsets.US_ASCII)
            if (head == "ID3" || head == "fLaC" || head == "OggS" ||
                head == "RIFF" || head == "FORM"
            ) return true
        }
        if (count >= 8) {
            val box = String(prefix, 4, 4, Charsets.US_ASCII)
            if (box == "ftyp") return true
        }
        if (count > 0 && (prefix[0].toInt() and 0xFF) == 0xFF) return true
        return contentType.startsWith("audio/")
    }

    suspend fun resolve(
        song: Song,
        remoteUrl: String? = null,
        remoteUrlProvider: (suspend (Song) -> String?)? = null
    ): File {
        val (source, id) = parseOnlineId(song.onlineId)
            ?: throw IllegalStateException("网络歌曲标识无效")
        val dir = AppPaths.onlineAudioDir
        dir.mkdirs()
        cachedFile(source, id)?.let { return it }

        val providerUrl = if (!remoteUrl.isNullOrBlank() &&
            (remoteUrl.startsWith("http://") || remoteUrl.startsWith("https://"))
        ) {
            remoteUrl
        } else {
            remoteUrlProvider?.let { provider ->
                runCatching { provider(song) }.getOrNull()
            }
        }
        val url = providerUrl?.takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        } ?: if (source == "wy") {
            "https://music.163.com/song/media/outer/url?id=$id.mp3"
        } else {
            throw IllegalStateException("暂时无法获取该网络歌曲的播放地址")
        }

        val (connection, finalUrl) = openFollowing(url, source)
        val temp = File(dir, "${source}_${id}_${System.nanoTime()}.part")
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("网络歌曲获取失败（$code）")
            }
            val contentType = connection.contentType.orEmpty().lowercase(Locale.ROOT)
            if (contentType.startsWith("text/") || contentType.contains("json")) {
                throw IllegalStateException("该歌曲暂时无法在线播放（可能需要会员或暂无版权）")
            }
            var total = 0L
            val prefix = ByteArray(12)
            var prefixCount = 0
            connection.inputStream.use { input ->
                temp.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        if (prefixCount < prefix.size) {
                            val copy = minOf(read, prefix.size - prefixCount)
                            System.arraycopy(buffer, 0, prefix, prefixCount, copy)
                            prefixCount += copy
                        }
                        total += read
                        if (total > MAX_BYTES) {
                            throw IllegalStateException("网络歌曲文件过大，已取消播放")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            // 外链拿不到音频时经常返回一小段 HTML 或空内容
            if (total < 512L || !looksLikeAudio(prefix, prefixCount, contentType)) {
                throw IllegalStateException("该歌曲暂时无法在线播放（可能需要会员或暂无版权）")
            }
            val ext = extensionOf(finalUrl, contentType)
            val target = File(dir, "${source}_${id}.$ext")
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            // 清理同一首歌旧扩展名的缓存，避免下次命中旧格式
            dir.listFiles()?.forEach { file ->
                if (file != target && file.isFile &&
                    file.name.startsWith("${source}_${id}.") &&
                    !file.name.endsWith(".part")
                ) {
                    runCatching { file.delete() }
                }
            }
            return target
        } catch (e: Exception) {
            temp.delete()
            if (e is IllegalStateException) throw e
            throw IllegalStateException("网络歌曲加载失败：${e.message ?: "网络异常"}")
        } finally {
            connection.disconnect()
        }
    }
}

internal fun md5Hex(text: String): String = runCatching {
    val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
    digest.joinToString("") { "%02x".format(it) }
}.getOrDefault(text.hashCode().toString())
