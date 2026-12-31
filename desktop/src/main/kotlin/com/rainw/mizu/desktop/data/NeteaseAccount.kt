package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 网易云账号资料 */
data class NeteaseProfile(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String
)

/** 一次扫码登录会话：key 用于轮询，cookie 用于在创建与轮询请求之间保持会话 */
data class QrLoginSession(
    val unikey: String,
    val qrUrl: String,
    var cookie: String
)

/** 扫码轮询结果：code 与网易云接口一致，800 过期 / 801 等待扫码 / 802 已扫码 / 803 登录成功 */
data class QrPollResult(
    val code: Int,
    val message: String,
    val cookie: String = ""
)

/**
 * 桌面版网易云账号：扫码登录、Cookie 持久化与账号资料缓存。
 * 登录接口使用 weapi（AES + RSA），加密方式与安卓端 NeteaseHeartbeat 一致。
 */
object NeteaseAccount {

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    private const val PRESET_KEY = "0CoJUm6Qyw8W8jud"
    private const val IV = "0102030405060708"
    private const val PUB_KEY = "010001"
    private const val MODULUS =
        "00e0b509f6259df8642dbc35662901477df22677ec152b5ff68ace615bb7b725152b3ab17a876aea8a5aa76d2" +
            "e417629ec4ee341f56135fccf695280104e0312ecbda92557c93870114af6c9d05c4f7f0c3685b7a46bee2" +
            "55932575cce10b424d813cfe4875d3e82047b97ddef52741d546b8e289dc6935b3ece0462db0a22b8e7"
    private const val BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"

    private val rng = SecureRandom()
    private val lock = Any()

    /** 当前登录 Cookie，未登录时为空 */
    var cookie by mutableStateOf("")
        private set

    /** 账号资料；登录成功但还没拉到资料时为空 */
    var profile by mutableStateOf<NeteaseProfile?>(null)
        private set

    val loggedIn: Boolean get() = cookie.contains("MUSIC_U=")

    init {
        load()
    }

    private fun load() {
        runCatching {
            val file = AppPaths.neteaseAccountFile
            if (!file.isFile) return
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val savedCookie = json.optString("cookie")
            if (!savedCookie.contains("MUSIC_U=")) return
            cookie = savedCookie
            val userId = json.optLong("userId", 0L)
            val nickname = json.optString("nickname")
            val avatarUrl = json.optString("avatarUrl")
            if (userId > 0L || nickname.isNotBlank()) {
                profile = NeteaseProfile(userId, nickname, avatarUrl)
            }
        }
    }

    private fun saveLocked() {
        runCatching {
            val json = JSONObject()
                .put("cookie", cookie)
                .put("userId", profile?.userId ?: 0L)
                .put("nickname", profile?.nickname.orEmpty())
                .put("avatarUrl", profile?.avatarUrl.orEmpty())
            AppPaths.neteaseAccountFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    /** 退出登录：清掉 Cookie 与账号资料 */
    fun logout() {
        synchronized(lock) {
            cookie = ""
            profile = null
            runCatching { AppPaths.neteaseAccountFile.delete() }
        }
    }

    /** 保存登录成功后的 Cookie（自动补齐 name=value 格式），返回实际保存的 Cookie，失败返回 null */
    internal fun saveLogin(rawCookie: String): String? {
        val merged = mergeCookies(cookie, rawCookie)
        if (!merged.contains("MUSIC_U=")) return null
        synchronized(lock) {
            cookie = merged
            saveLocked()
        }
        return merged
    }

    /** 登录失效时由接口层调用，清空本地登录态 */
    fun invalidate() {
        logout()
    }

    /** 更新账号资料并落盘 */
    fun updateProfile(value: NeteaseProfile) {
        synchronized(lock) {
            if (!loggedIn) return
            profile = value
            saveLocked()
        }
    }

    /** 第一步：申请二维码登录的 unikey，返回二维码内容与初始 Cookie */
    fun createQrSession(): QrLoginSession {
        val result = weapi("/weapi/login/qrcode/unikey", JSONObject().put("type", 1), "")
        val unikey = result.json.optString("unikey")
        if (unikey.isBlank()) {
            throw IllegalStateException("获取登录二维码失败，请稍后重试")
        }
        return QrLoginSession(
            unikey = unikey,
            qrUrl = "https://music.163.com/login?codekey=$unikey",
            cookie = result.cookie
        )
    }

    /** 第二步：轮询扫码状态；code=803 时把返回的 Cookie 合并进结果 */
    fun pollQr(session: QrLoginSession): QrPollResult {
        val payload = JSONObject()
            .put("key", session.unikey)
            .put("type", 1)
        val result = weapi("/weapi/login/qrcode/client/login", payload, session.cookie)
        val code = result.json.optInt("code", 0)
        val message = result.json.optString("message")
        // 每一轮轮询返回的 Cookie 都要带回下一轮，否则扫码/确认后可能一直停在已扫码状态
        val sessionCookie = mergeCookies(session.cookie, result.cookie)
        session.cookie = sessionCookie
        if (code != 803) {
            return QrPollResult(code, message, sessionCookie)
        }
        // 成功时 Cookie 可能出现在 Set-Cookie 里，也可能放在响应体的 cookie 字段
        val bodyCookie = result.json.optString("cookie")
        val merged = mergeCookies(sessionCookie, bodyCookie)
        session.cookie = merged
        return QrPollResult(code, message, merged)
    }

    /** 拉取当前登录账号资料；接口判定登录失效时返回 null 并清理登录态 */
    fun fetchProfile(targetCookie: String = cookie): NeteaseProfile? {
        if (!targetCookie.contains("MUSIC_U=")) return null
        val result = weapi("/weapi/nuser/account/get", JSONObject(), targetCookie)
        val json = result.json
        val profileObj = json.optJSONObject("profile")
            ?: json.optJSONObject("account")?.optJSONObject("profile")
        if (profileObj == null) {
            // 接口正常返回但 profile / account 为空，说明 Cookie 已失效
            if (json.optInt("code", 200) == 200) invalidate()
            return null
        }
        return NeteaseProfile(
            userId = profileObj.optLong("userId", 0L),
            nickname = profileObj.optString("nickname"),
            avatarUrl = profileObj.optString("avatarUrl").let {
                if (it.startsWith("http://")) "https://" + it.removePrefix("http://") else it
            }
        )
    }

    internal data class WeapiResult(
        val json: JSONObject,
        val cookie: String
    )

    /** 通用 weapi 请求（供桌面端其他网易云接口复用） */
    internal fun weapi(path: String, params: JSONObject, requestCookie: String): WeapiResult {
        val payload = JSONObject(params.toString())
        csrfFrom(requestCookie).takeIf { it.isNotBlank() }?.let { payload.put("csrf_token", it) }
        val secret = randomKey()
        val first = aesEncrypt(payload.toString(), PRESET_KEY)
        val encrypted = aesEncrypt(first, secret)
        val body = "params=" + URLEncoder.encode(encrypted, "UTF-8") +
            "&encSecKey=" + rsaEncrypt(secret)
        val raw = request(
            url = "https://music.163.com$path",
            body = body,
            cookie = requestCookie
        )
        val json = runCatching { JSONObject(raw.text) }
            .getOrElse { throw IllegalStateException("网易云返回内容异常") }
        return WeapiResult(json, raw.cookie)
    }

    private data class HttpResult(val text: String, val cookie: String)

    private fun request(url: String, body: String, cookie: String): HttpResult {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 8000
            readTimeout = 12000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://music.163.com/")
            setRequestProperty("Origin", "https://music.163.com")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            if (cookie.isNotBlank()) setRequestProperty("Cookie", cookie)
            doOutput = true
        }
        try {
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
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
            if (code !in 200..299) throw IllegalStateException("网易云接口返回 $code")
            val responseCookie = collectSetCookies(connection)
            return HttpResult(bytes.toString(Charsets.UTF_8), responseCookie)
        } finally {
            connection.disconnect()
        }
    }

    private fun collectSetCookies(connection: HttpURLConnection): String {
        val parts = ArrayList<String>()
        for ((name, values) in connection.headerFields) {
            if (name.equals("Set-Cookie", ignoreCase = true)) {
                values?.forEach { parts += it }
            }
        }
        return parts.joinToString("; ")
    }

    /** 合并 Cookie 字符串，同名 Cookie 以后出现的为准 */
    internal fun mergeCookies(vararg sources: String): String {
        val map = LinkedHashMap<String, String>()
        for (source in sources) {
            for (part in source.split(';')) {
                val trimmed = part.trim()
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val name = trimmed.substring(0, eq).trim()
                val value = trimmed.substring(eq + 1).trim()
                if (name.isEmpty()) continue
                if (name.startsWith("$")) continue
                // Set-Cookie 里的属性不是真正的 Cookie，不能继续写进 Cookie 请求头
                if (name.lowercase() in setOf(
                        "path", "domain", "expires", "max-age",
                        "httponly", "secure", "samesite", "priority"
                    )
                ) continue
                map[name] = value
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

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
        return Base64.getEncoder().encodeToString(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }

    private fun rsaEncrypt(secret: String): String {
        val reversed = secret.reversed()
        val value = java.math.BigInteger(1, reversed.toByteArray(Charsets.UTF_8))
        val exponent = java.math.BigInteger(PUB_KEY, 16)
        val modulus = java.math.BigInteger(MODULUS, 16)
        return value.modPow(exponent, modulus).toString(16).padStart(256, '0')
    }

    private fun randomKey(): String {
        val chars = CharArray(16) { BASE62[rng.nextInt(BASE62.length)] }
        return String(chars)
    }
}
