package com.rainw.saltui.data

import android.content.Context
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

/**
 * 网易云评论：用新版评论接口只取顶层评论（回复不会平铺到主列表），
 * 再对有回复的评论按条拉取楼中楼回复，挂在对应评论下方展示。
 * 免登录即可读；登录后带 Cookie 也不会影响读取。
 */
object NeteaseComments {

    private const val PAGE_SIZE = 20

    /** 每条评论最多先拉这么多条回复，超过的在界面上提示还有回复 */
    private const val FLOOR_LIMIT = 50

    /** 同时拉取楼中楼的并发数，避免一次请求过多 */
    private const val FLOOR_CONCURRENCY = 4

    suspend fun page(context: Context, songId: String, page: Int): OnlineCommentPage =
        withContext(Dispatchers.IO) {
            val cookie = cookieOf(context)
            val p = page.coerceAtLeast(1)
            val offset = (p - 1) * PAGE_SIZE
            val params = JSONObject()
                .put("threadId", "R_SO_4_$songId")
                .put("offset", offset.toString())
                .put("limit", PAGE_SIZE.toString())
                .put("pageNo", p.toString())
                .put("pageSize", PAGE_SIZE.toString())
                .put("orderType", "2")
            val result = NeteaseHeartbeat.postWeapi(
                "/weapi/comment/resource/comments/get",
                params,
                cookie
            )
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

    private fun cookieOf(context: Context): String {
        val cookie = NeteaseAccountStore.cookie(context)
        return if (cookie.isBlank()) "os=pc" else cookie
    }

    /** 主列表只收顶层评论，回复条目（parentCommentId 非 0）留到楼中楼里展示 */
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

    private fun fetchFloor(
        cookie: String,
        songId: String,
        parentId: String
    ): List<OnlineCommentReply> {
        val result = NeteaseHeartbeat.postForm(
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
        val array = result.optJSONObject("data")?.optJSONArray("comments")
            ?: return emptyList()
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
                // 直接回复主评论时不带「回复 @谁」，回复楼内其他人才带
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

    /** 新版接口时间戳是毫秒，旧接口是秒，统一成秒 */
    private fun toSeconds(time: Long): Long = if (time > 10_000_000_000L) time / 1000L else time

    private fun httpsUrl(url: String): String =
        if (url.startsWith("http://")) "https://" + url.substring("http://".length) else url
}
