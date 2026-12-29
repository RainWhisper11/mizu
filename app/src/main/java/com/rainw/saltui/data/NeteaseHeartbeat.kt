package com.rainw.saltui.data

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 网易云「心动模式」：用网页登录留下的 Cookie 调官方接口拿一组推荐歌曲。
 * 接口要求 weapi 加密，这里在本地做 AES + RSA，不依赖脚本引擎。
 */
object NeteaseHeartbeat {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    private const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val PUB_KEY = "010001"
    private const val MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2" +
            "e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee2" +
            "55932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    /** 接口单次最多返回的歌曲数 */
    private const val PAGE_SIZE = 10

    /** 一次批量取歌最多请求几轮，避免为凑数量无限请求 */
    private const val MAX_BATCH_ROUNDS = 6

    /**
     * 拉取心动模式歌曲：seed 是起点歌曲，excludeKeys 是当前队列已有的歌。
     * 接口单次最多给 10 首，用返回的歌曲轮流作为下一页起点继续取，
     * 并过滤种子歌、已选歌曲、当前队列歌曲，尽量凑够 count 首不重复的歌。
     * 任何一步失败且一首都没拿到时抛出带中文说明的 IOException。
     */
    suspend fun fetch(
        context: Context,
        seed: Song?,
        count: Int = 30,
        excludeKeys: Set<String> = emptySet()
    ): List<Song> = withContext(Dispatchers.IO) {
        val cookie = NeteaseAccountStore.cookie(context)
        if (!cookie.contains("MUSIC_U=")) throw IOException("还没登录网易云账号")

        val uid = accountId(cookie, context)
        val likedId = likedPlaylistId(cookie, uid)
        // 种子优先用当前歌曲本身：网易云歌曲直接取 id，本地歌曲用绑定的网易云链接
        val seedId = seed?.let { NeteasePlaylists.wyIdOf(context, it) }
            ?: firstTrackId(cookie, likedId)
            ?: throw IOException("没找到可用的种子歌曲")

        val dedupe = OnlinePrefs.heartbeatDedupe(context)
        val existingIds = if (dedupe) existingPlaylistIds(context) else emptySet()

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
                requestPage(context, cookie, likedId, pageSeed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 已经拿到一些推荐就先返回；一首都没有则把错误抛给界面
                if (picked.isEmpty()) throw e
                break
            }
            for (song in page) {
                val wyId = NeteasePlaylists.wyIdOf(context, song) ?: continue
                // 返回的每首歌都作为候选起点，即使它已被过滤（可能继续带出新歌）
                if (seenSeeds.add(wyId)) pendingSeeds += wyId
                if (wyId == seedId || wyId in picked) continue
                if (song.key in excludeKeys) continue
                if (dedupe && wyId in existingIds &&
                    kotlin.random.Random.nextDouble() < 0.75
                ) {
                    continue
                }
                picked[wyId] = song
                if (picked.size >= count) break
            }
        }
        if (picked.isEmpty()) throw IOException("心动模式暂时没有返回歌曲")
        picked.values.toList()
    }

    /** 请求一页心动推荐并补全歌曲详情 */
    private fun requestPage(
        context: Context,
        cookie: String,
        playlistId: String,
        seedId: Long
    ): List<Song> {
        val params = JSONObject()
            .put("songId", seedId)
            .put("playlistId", playlistId)
            .put("startMusicId", seedId)
            .put("type", "fromPlayOne")
            .put("count", PAGE_SIZE)
        val json = postWeapi("/weapi/playmode/intelligence/list", params, cookie)
        val code = json.optInt("code", 0)
        if (code != 200) {
            if (code == 301 || code == -462) {
                NeteaseSession.expire(context)
                throw IOException(NeteaseSession.EXPIRED_MESSAGE)
            }
            throw IOException("心动模式加载失败（code=$code）")
        }
        val data = json.optJSONArray("data") ?: JSONArray()
        // 返回的条目里有一部分 songInfo 是 null，只剩一个 id：
        // 先收集这些 id，再用 song/detail 批量补齐标题 / 歌手 / 专辑 / 封面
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
            val info = item.optJSONObject("songInfo")
                ?: details[item.optLong("id", 0L)]
                ?: continue
            toSong(info)?.let { songs += it }
        }
        return songs
    }

    /**
     * 心动模式去重用的已有歌曲 id：本地歌单（含网易云绑定）与已登录的网易云歌单。
     * 网易云歌单读取失败（例如网络异常）不影响心动模式，登录失效则照常向上抛。
     */
    private suspend fun existingPlaylistIds(context: Context): Set<Long> {
        val appContext = context.applicationContext
        val existingIds = HashSet<Long>()
        val playlists = PlaylistStore(appContext).playlists
        val matches = OnlineMatchStore.all(appContext)
        for (playlist in playlists) {
            for (key in playlist.songKeys) {
                matches[key]?.let { matched ->
                    NeteasePlaylists.wyIdOfMatched(matched)?.let { existingIds += it }
                }
            }
            for (song in playlist.onlineSongs) {
                NeteasePlaylists.wyIdOf(appContext, song)?.let { existingIds += it }
            }
        }
        val remoteIds = runCatching { NeteaseApi.myPlaylistTrackIds(appContext) }
            .getOrElse { error ->
                if (NeteaseSession.isExpired(error)) throw error
                emptySet()
            }
        existingIds += remoteIds
        return existingIds
    }

    /** 批量取歌曲详情：心动模式里只有 id 的条目靠它补元数据 */
    internal fun songDetails(ids: List<Long>, cookie: String): Map<Long, JSONObject> {
        val c = JSONArray()
        for (id in ids.take(500)) c.put(JSONObject().put("id", id))
        val json = runCatching {
            postWeapi("/weapi/v3/song/detail", JSONObject().put("c", c.toString()), cookie)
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

    /** 账号 id：登录态下用 nuser 接口拿；检测到登录失效时顺带清理本地登录态 */
    internal fun accountId(cookie: String, context: Context? = null): Long {
        val json = postWeapi("/weapi/nuser/account/get", JSONObject(), cookie)
        val code = json.optInt("code", 0)
        if (code == 301 || code == -462) {
            context?.let { NeteaseSession.expire(it) }
            throw IOException(NeteaseSession.EXPIRED_MESSAGE)
        }
        json.optJSONObject("account")?.optLong("id", 0L)?.takeIf { it > 0 }?.let { return it }
        json.optJSONObject("profile")?.optLong("userId", 0L)?.takeIf { it > 0 }?.let { return it }
        // 接口正常返回 200 但 account / profile 均为 null：Cookie 里的登录态已过期
        if (json.optJSONObject("account") == null && json.optJSONObject("profile") == null) {
            context?.let { NeteaseSession.expire(it) }
            throw IOException(NeteaseSession.EXPIRED_MESSAGE)
        }
        throw IOException("读取网易云账号信息失败")
    }

    /** 「我喜欢的音乐」歌单 id（specialType = 5） */
    private fun likedPlaylistId(cookie: String, uid: Long): String {
        val json = getApi("/api/user/playlist?uid=$uid&limit=1000&offset=0", cookie)
        val list = json.optJSONArray("playlist") ?: JSONArray()
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            if (item.optInt("specialType", 0) == 5) {
                return item.optLong("id", 0L).toString()
            }
        }
        throw IOException("没找到「我喜欢的音乐」歌单")
    }

    /** 喜欢的音乐里的第一首歌，用作心动模式的起点 */
    private fun firstTrackId(cookie: String, playlistId: String): Long? {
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

    /** 接口歌曲结构 → 音源插件的 OnlineSong，保证取链 / 取词走原有链路 */
    internal fun toSong(item: JSONObject): Song? {
        // 心动模式把歌曲包在 songInfo / song / track 这类字段里，先拆一层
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
            pickString(
                info, item,
                "artist", "artistName", "singer", "singers", "arName"
            ).ifBlank { "未知艺术家" }
        }
        val album = info.optJSONObject("al") ?: info.optJSONObject("album")
        val albumName = album?.optString("name").orEmpty().ifBlank {
            pickString(info, item, "album", "albumName", "alName")
        }
        val albumId = album?.optLong("id", 0L) ?: 0L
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
        val artistId = artists?.optJSONObject(0)?.optLong("id", 0L) ?: 0L

        val raw = JSONObject()
            .put("id", "wy|$id")
            .put("platform", "蓝克音乐")
            .put("title", title)
            .put("artist", artist)
            .put("album", albumName)
            .put("artwork", artwork)
            .put("duration", Math.round(durationMs / 1000.0))
            .put("source", "wy")
            .put("sourceId", id.toString())
            .put("singer", artist)
            .put("albumName", albumName)
            .put("albumId", if (albumId > 0) albumId.toString() else "")
            .put("artistId", if (artistId > 0) artistId.toString() else "")

        return OnlineSong(
            id = "wy|$id",
            title = title.ifBlank { "未知曲目" },
            artist = artist,
            album = albumName,
            durationSec = Math.round(durationMs / 1000.0).toInt(),
            artworkUrl = artwork,
            source = "wy",
            rawJson = raw.toString()
        ).toSong()
    }

    internal fun getApi(path: String, cookie: String): JSONObject =
        request("https://music.163.com$path", "GET", null, cookie)

    /** 心动模式可能把歌曲包一层：songInfo / song / track 之类 */
    private fun unwrapSong(item: JSONObject): JSONObject {
        for (key in listOf("songInfo", "song", "track", "music", "item", "data")) {
            item.optJSONObject(key)?.let { return it }
        }
        return item
    }

    /** 依次尝试多个字段名，主对象取不到时再看外层对象 */
    private fun pickString(primary: JSONObject, fallback: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val a = primary.optString(key)
            if (a.isNotBlank() && a != "null") return a
            val b = fallback.optString(key)
            if (b.isNotBlank() && b != "null") return b
        }
        return ""
    }

    internal fun postWeapi(path: String, params: JSONObject, cookie: String): JSONObject {
        // weapi 的写操作（新建 / 改名 / 删歌单等）要求 csrf_token 与 cookie 里的 __csrf 一致，
        // 缺了会被 403；读接口带上也没有副作用，所以统一注入
        val payload = JSONObject(params.toString())
        csrfFrom(cookie).takeIf { it.isNotBlank() }?.let { payload.put("csrf_token", it) }
        val secret = randomKey()
        val first = aesEncrypt(payload.toString(), PRESET_KEY)
        val encrypted = aesEncrypt(first, secret)
        val body = "params=" + URLEncoder.encode(encrypted, "UTF-8") +
            "&encSecKey=" + rsaEncrypt(secret)
        return request("https://music.163.com$path", "POST", body, cookie)
    }

    /** 明文表单 POST，用于不需要 weapi 加密的接口（例如楼中楼回复列表） */
    internal fun postForm(path: String, form: Map<String, String>, cookie: String): JSONObject {
        val body = form.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        return request("https://music.163.com$path", "POST", body, cookie)
    }

    /**
     * eapi 加密请求：一起听等接口只接受 eapi。
     * 加密内容里要带上设备 header，请求发到 interface.music.163.com/eapi/...，
     * 返回体是 AES-ECB 加密后的十六进制串，需要再解密成 JSON。
     */
    internal fun eapi(path: String, data: JSONObject, cookie: String): JSONObject {
        val apiPath = if (path.startsWith("/api/")) path else "/api$path"
        val payload = JSONObject(data.toString())
        val cookieMap = parseCookie(cookie)
        val now = System.currentTimeMillis()
        val header = JSONObject()
            .put("osver", "17,1,2")
            .put("appver", "8.9.70")
            .put("versioncode", "140")
            .put("buildver", (now / 1000L).toString())
            .put("resolution", "1920x1080")
            .put("__csrf", csrfFrom(cookie))
            .put("os", "ios")
            .put("channel", "")
            .put("requestId", "${now}_${(1000..9999).random()}")
        cookieMap["MUSIC_U"]?.let { header.put("MUSIC_U", it) }
        cookieMap["MUSIC_A"]?.let { header.put("MUSIC_A", it) }
        payload.put("header", header)

        val text = payload.toString()
        val digest = md5Hex("nobody${apiPath}use${text}md5forencrypt")
        val plain = "$apiPath-36cd479b6b5-$text-36cd479b6b5-$digest"
        val params = aesEcbHexEncrypt(plain, "e82ckenh8dichen8")
        val body = "params=" + URLEncoder.encode(params, "UTF-8")
        val endpoint = "https://interface.music.163.com/eapi" + apiPath.removePrefix("/api")
        val headerCookie = buildString {
            for (key in header.keys()) {
                val value = header.optString(key)
                if (value.isNotBlank()) {
                    if (isNotEmpty()) append("; ")
                    append(key).append('=').append(value)
                }
            }
        }
        val response = requestText(endpoint, "POST", body, headerCookie.ifBlank { cookie })
        val jsonText = runCatching {
            decryptEapi(response)
        }.getOrElse { response }
        return runCatching { JSONObject(jsonText) }
            .getOrElse { throw IOException("网易云返回内容异常") }
    }

    private fun parseCookie(cookie: String): Map<String, String> =
        cookie.split(';')
            .mapNotNull { part ->
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) null else trimmed.substring(0, eq).trim() to trimmed.substring(eq + 1).trim()
            }
            .toMap()

    private fun md5Hex(text: String): String =
        MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    private fun aesEcbHexEncrypt(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES")
        )
        return cipher.doFinal(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase() }
    }

    private fun decryptEapi(response: String): String {
        val hex = response.trim()
        val bytes = ByteArray(hex.length / 2) { i ->
            hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec("e82ckenh8dichen8".toByteArray(Charsets.UTF_8), "AES")
        )
        return String(cipher.doFinal(bytes), Charsets.UTF_8)
    }

    /** 从登录 cookie 里取 __csrf */
    private fun csrfFrom(cookie: String): String =
        cookie.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("__csrf=") }
            ?.substringAfter('=')
            ?.trim()
            .orEmpty()

    private fun aesEncrypt(text: String, key: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(IV.toByteArray(Charsets.UTF_8))
        )
        return Base64.encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun rsaEncrypt(secret: String): String {
        val reversed = secret.reversed()
        val value = BigInteger(1, reversed.toByteArray(Charsets.UTF_8))
        val exponent = BigInteger(PUB_KEY, 16)
        val modulus = BigInteger(MODULUS, 16)
        return value.modPow(exponent, modulus).toString(16).padStart(256, '0')
    }

    private fun randomKey(): String {
        val chars = CharArray(16) { BASE62.random() }
        return String(chars)
    }

    private fun request(
        url: String,
        method: String,
        body: String?,
        cookie: String
    ): JSONObject {
        val text = requestText(url, method, body, cookie)
        return runCatching { JSONObject(text) }
            .getOrElse { throw IOException("网易云返回内容异常") }
    }

    private fun requestText(
        url: String,
        method: String,
        body: String?,
        cookie: String
    ): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
            setRequestProperty("Cookie", cookie)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val stream = if (connection.responseCode >= 400) {
                connection.errorStream
            } else {
                connection.inputStream
            }
            return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }
}
