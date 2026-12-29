package com.rainw.saltui.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** 一起听房间成员 */
data class TogetherMember(
    val userId: Long,
    val nickname: String,
    val avatarUrl: String
)

/** 一起听房间 */
data class TogetherRoom(
    val roomId: String,
    val creatorId: Long,
    val members: List<TogetherMember>
)

/** 房间是否可加入 */
data class TogetherCheck(
    val joinable: Boolean,
    val message: String
)

/** 房间里的播放指令 */
data class TogetherCommand(
    val commandType: String?,
    val targetSongId: Long?,
    val progressMs: Long,
    val playing: Boolean?,
    val serverSeq: Long,
    val userId: Long
)

/** 房间队列与当前播放指令 */
data class TogetherPlayback(
    val songIds: List<Long>,
    val command: TogetherCommand?
)

data class TogetherStatus(
    val inRoom: Boolean,
    val room: TogetherRoom?
)

/** 从邀请链接 / 邀请文本中解析出的房间信息 */
data class TogetherInvite(
    val roomId: String,
    val inviterId: Long
)

/** 房间已被对方结束 / 关闭（心跳返回 488） */
class TogetherRoomEndedException(message: String) : IOException(message)

/**
 * 网易云「一起听」接口：只实现加入与房间同步相关部分。
 * 全部走 eapi 加密，需要已登录网易云账号的 Cookie。
 */
object NeteaseTogether {
    private const val PREFS = "netease_together"
    private const val KEY_LEFT_ROOM = "left_room_id"

    private val roomIdPattern = Regex("""roomId=([0-9A-Za-z_-]+)""")
    private val inviterIdPattern = Regex("""inviterId=(\d+)""")

    /** 已经退出过的房间号（本地持久化，重启后也不自动接回） */
    fun leftRoom(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LEFT_ROOM, null)
            ?.takeIf { it.isNotBlank() }

    fun markLeftRoom(context: Context, roomId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LEFT_ROOM, roomId)
            .apply()
    }

    fun clearLeftRoom(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LEFT_ROOM)
            .apply()
    }

    /** 解析网易云一起听邀请链接，或包含 roomId / inviterId 的文本 */
    fun parseInvite(text: String): TogetherInvite? {
        if (text.isBlank()) return null
        val roomId = roomIdPattern.find(text)?.groupValues?.get(1) ?: return null
        val inviterId = inviterIdPattern.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return TogetherInvite(roomId, inviterId)
    }

    fun requireCookie(context: Context): String {
        if (!NeteaseAccountStore.isLoggedIn(context)) throw IOException("请先登录网易云账号")
        val cookie = NeteaseAccountStore.cookie(context)
        if (cookie.isBlank()) throw IOException("请先登录网易云账号")
        return cookie
    }

    suspend fun status(context: Context): TogetherStatus = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val json = NeteaseHeartbeat.eapi("/api/listen/together/status/get", JSONObject(), cookie)
        checkCode(json, "获取一起听状态失败", context)
        val data = json.optJSONObject("data")
        val inRoom = data?.optBoolean("inRoom", false) == true
        TogetherStatus(inRoom, if (inRoom) parseRoom(data?.optJSONObject("roomInfo")) else null)
    }

    suspend fun checkRoom(context: Context, roomId: String): TogetherCheck = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/room/check",
            JSONObject().put("roomId", roomId),
            cookie
        )
        checkCode(json, "检查房间失败", context)
        val data = json.optJSONObject("data")
        TogetherCheck(
            joinable = data?.optBoolean("joinable", false) == true,
            message = data?.optString("copywriting").orEmpty().ifBlank { data?.optString("message").orEmpty() }
        )
    }

    suspend fun acceptInvitation(context: Context, roomId: String, inviterId: Long): TogetherRoom =
        withContext(Dispatchers.IO) {
            val cookie = requireCookie(context)
            val json = NeteaseHeartbeat.eapi(
                "/api/listen/together/play/invitation/accept",
                JSONObject()
                    .put("refer", "inbox_invite")
                    .put("roomId", roomId)
                    .put("inviterId", inviterId),
                cookie
            )
            checkCode(json, "加入一起听失败", context)
            val room = parseRoom(json.optJSONObject("data")?.optJSONObject("roomInfo"))
                ?: throw IOException("加入一起听失败：房间信息为空")
            clearLeftRoom(context)
            room
        }

    suspend fun playback(context: Context, roomId: String): TogetherPlayback = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/sync/playlist/get",
            JSONObject().put("roomId", roomId),
            cookie
        )
        checkCode(json, "获取房间播放列表失败", context)
        parsePlayback(json.optJSONObject("data"))
    }

    suspend fun heartbeat(
        context: Context,
        roomId: String,
        songId: Long,
        playing: Boolean,
        progressMs: Long
    ): Int = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/heartbeat",
            JSONObject()
                .put("roomId", roomId)
                .put("songId", songId)
                .put("playStatus", if (playing) "PLAY" else "PAUSE")
                .put("progress", progressMs.coerceAtLeast(0L)),
            cookie
        )
        val code = json.optInt("code", 0)
        // 488：房间已被对方结束 / 关闭
        if (code == 488) throw TogetherRoomEndedException("一起听房间已结束")
        if (code != 200) checkCode(json, "一起听心跳失败", context)
        json.optJSONObject("data")?.optInt("timeSpan", 30) ?: 30
    }

    suspend fun reportCommand(
        context: Context,
        roomId: String,
        commandType: String,
        targetSongId: Long,
        progressMs: Long,
        playing: Boolean,
        formerSongId: Long,
        clientSeq: Long
    ): Boolean = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val info = JSONObject()
            .put("commandType", commandType)
            .put("progress", progressMs.coerceAtLeast(0L))
            .put("playStatus", if (playing) "PLAY" else "PAUSE")
            .put("formerSongId", formerSongId.toString())
            .put("targetSongId", targetSongId.toString())
            .put("clientSeq", clientSeq)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/play/command/report",
            JSONObject()
                .put("roomId", roomId)
                .put("commandInfo", info.toString()),
            cookie
        )
        checkCode(json, "发送播放指令失败", context)
        json.optJSONObject("data")?.optBoolean("result", false) == true
    }

    suspend fun reportPlaylist(
        context: Context,
        roomId: String,
        userId: Long,
        version: Long,
        songIds: List<Long>,
        anchorIndex: Int
    ): Boolean = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val versionArray = JSONArray().put(
            JSONObject()
                .put("userId", userId)
                .put("version", version)
        )
        val display = JSONArray()
        val random = JSONArray()
        for (id in songIds) {
            display.put(id.toString())
            random.put(id.toString())
        }
        val param = JSONObject()
            .put("commandType", "REPLACE")
            .put("version", versionArray)
            .put("anchorSongId", songIds.getOrNull(anchorIndex)?.toString().orEmpty())
            .put("anchorPosition", anchorIndex)
            .put("randomList", random)
            .put("displayList", display)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/sync/list/command/report",
            JSONObject()
                .put("roomId", roomId)
                .put("playlistParam", param.toString()),
            cookie
        )
        checkCode(json, "更新房间播放列表失败", context)
        json.optJSONObject("data")?.optBoolean("result", false) == true
    }

    suspend fun endRoom(context: Context, roomId: String): Boolean = withContext(Dispatchers.IO) {
        val cookie = requireCookie(context)
        val json = NeteaseHeartbeat.eapi(
            "/api/listen/together/end/v2",
            JSONObject().put("roomId", roomId),
            cookie
        )
        checkCode(json, "结束一起听失败", context)
        json.optJSONObject("data")?.optBoolean("success", false) == true
    }

    /** 用歌曲详情接口把房间里的网易云歌曲 id 换成可播放的 Song */
    suspend fun songsByIds(context: Context, ids: List<Long>): List<Song> = withContext(Dispatchers.IO) {
        val wanted = ids.filter { it > 0L }.distinct()
        if (wanted.isEmpty()) return@withContext emptyList()
        val cookie = NeteaseAccountStore.cookie(context)
        val details = runCatching { NeteaseHeartbeat.songDetails(wanted, cookie) }.getOrDefault(emptyMap())
        wanted.mapNotNull { id -> details[id]?.let { NeteaseHeartbeat.toSong(it) } }
    }

    private fun checkCode(json: JSONObject, fallback: String, context: Context) {
        val code = json.optInt("code", 0)
        if (code != 200) {
            if (code == 301 || code == -462 || code == 302) {
                NeteaseSession.expire(context)
                throw IOException(NeteaseSession.EXPIRED_MESSAGE)
            }
            val message = json.optString("message").ifBlank { json.optString("msg") }
            throw IOException(if (message.isNotBlank()) "$fallback：$message（code=$code）" else "$fallback（code=$code）")
        }
    }

    private fun parseRoom(roomInfo: JSONObject?): TogetherRoom? {
        if (roomInfo == null) return null
        val roomId = roomInfo.optString("roomId")
        if (roomId.isBlank()) return null
        val members = ArrayList<TogetherMember>()
        val users = roomInfo.optJSONArray("roomUsers")
        if (users != null) {
            for (i in 0 until users.length()) {
                val user = users.optJSONObject(i) ?: continue
                val userId = optLong(user, "userId") ?: continue
                members += TogetherMember(
                    userId = userId,
                    nickname = user.optString("nickname").ifBlank { "未知用户" },
                    avatarUrl = user.optString("avatarUrl").replace("http://", "https://")
                )
            }
        }
        return TogetherRoom(
            roomId = roomId,
            creatorId = optLong(roomInfo, "creatorId") ?: 0L,
            members = members
        )
    }

    private fun parsePlayback(data: JSONObject?): TogetherPlayback {
        if (data == null) return TogetherPlayback(emptyList(), null)
        val playlist = data.optJSONObject("playlist")
        val ids = ArrayList<Long>()
        if (playlist != null) {
            val mode = playlist.optString("playMode").uppercase()
            val random = "RANDOM" in mode || "SHUFFLE" in mode
            val listObj = playlist.optJSONObject(if (random) "randomList" else "displayList")
            val array = listObj?.optJSONArray("result")
                ?: playlist.optJSONArray(if (random) "randomList" else "displayList")
                ?: listObj?.optJSONArray("list")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val value = array.opt(i)
                    val id = when (value) {
                        is Number -> value.toLong()
                        is String -> value.toLongOrNull()
                        else -> null
                    }
                    if (id != null && id > 0L && id !in ids) ids += id
                }
            }
        }
        val command = data.optJSONObject("playCommand")?.let { raw ->
            val playStatus = raw.optString("playStatus").uppercase()
            TogetherCommand(
                commandType = raw.optString("commandType").uppercase().ifBlank { null },
                targetSongId = optLong(raw, "targetSongId")?.takeIf { it > 0L },
                progressMs = (optLong(raw, "progress") ?: 0L).coerceAtLeast(0L),
                playing = when (playStatus) {
                    "" -> null
                    "PLAY", "PLAYING" -> true
                    else -> false
                },
                serverSeq = optLong(raw, "serverSeq") ?: 0L,
                userId = optLong(raw, "userId") ?: 0L
            )
        }
        return TogetherPlayback(ids, command)
    }

    private fun optLong(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val value = obj.opt(key)
        return when (value) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull()
            else -> null
        }
    }
}
