package com.rainw.saltui.ui.pages

import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moriafly.salt.ui.SaltTheme
import com.moriafly.salt.ui.Text
import com.rainw.saltui.data.NeteaseAccountStore
import com.rainw.saltui.data.NeteaseApi
import com.rainw.saltui.data.NeteaseComments
import com.rainw.saltui.data.OnlineComment
import com.rainw.saltui.data.OnlineCommentPage
import com.rainw.saltui.data.OnlineCommentReply
import com.rainw.saltui.data.OnlineMatchStore
import com.rainw.saltui.data.OnlineMusic
import com.rainw.saltui.data.OnlineSong
import com.rainw.saltui.data.Song
import com.rainw.saltui.ui.PlatformTab
import com.rainw.saltui.ui.rememberUrlImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 正在回复的评论或楼中楼回复 */
private data class ReplyTarget(
    val commentId: String,
    val nickName: String,
    /** 所属主评论 id，回复成功后挂回这条主评论下面 */
    val rootId: String
)

/** 单个音源标签已经加载到的评论 */
private data class CommentTab(
    val comments: List<OnlineComment> = emptyList(),
    val nextPage: Int = 1,
    val end: Boolean = false,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    /** 解析后的插件歌曲条目，翻页时复用 */
    val rawJson: String? = null,
    /** 网易云歌曲 id（纯数字），发布评论时用 */
    val wySongId: String? = null
)

/**
 * 评论区页：顶部用平台标签切换网易云 / QQ，下面是对应平台的评论列表。
 * 网易云的回复挂在评论下方展示；已登录网易云账号时底部可以发布评论。
 */
@Composable
fun CommentPage(song: Song) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 酷我 / 酷狗插件自身没有评论接口（官方接口风控 / 需要签名），之前会回退去网易云搜，
    // 导致标题不同但内容完全一样，这里只保留能拿到各自评论的网易云和 QQ
    val tabs = remember {
        listOf("wy" to "网易云", "tx" to "QQ")
    }
    var selected by rememberSaveable(song.key) { mutableStateOf("wy") }
    var states by remember(song.key) { mutableStateOf<Map<String, CommentTab>>(emptyMap()) }
    var draft by remember(song.key) { mutableStateOf("") }
    var posting by remember(song.key) { mutableStateOf(false) }
    var replyTarget by remember(song.key) { mutableStateOf<ReplyTarget?>(null) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // 点某条评论或回复后聚焦输入框并弹出输入法，发送时带上这条评论的 id
    fun startReply(commentId: String, nickName: String, rootId: String) {
        if (commentId.isBlank()) return
        replyTarget = ReplyTarget(
            commentId = commentId,
            nickName = nickName.ifBlank { "匿名用户" },
            rootId = rootId.ifBlank { commentId }
        )
        inputFocus.requestFocus()
        keyboard?.show()
    }

    // 本地歌曲可能绑定了网络歌曲，直接用绑定的条目；没绑定就按歌名 + 歌手去平台搜
    val matched = remember(song.key, song.onlineId, song.remoteJson, OnlineMatchStore.version) {
        if (song.onlineId.isNullOrBlank()) OnlineMatchStore.get(context, song.key) else null
    }
    val loggedIn = remember(context) { NeteaseAccountStore.isLoggedIn(context) }

    fun loadMore(source: String, reset: Boolean) {
        val current = states[source] ?: CommentTab()
        if (current.loading || (!reset && current.end)) return
        val base = if (reset) {
            current.copy(
                comments = emptyList(),
                nextPage = 1,
                end = false,
                loading = false,
                loaded = false,
                error = null
            )
        } else {
            current
        }
        if (base.loading || (!reset && base.end)) return
        states = states + (source to base.copy(loading = true, error = null))
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    if (source == "wy") {
                        // 网易云走原生接口：主列表只保留顶层评论，楼中楼回复挂在评论下方
                        val wyId = base.wySongId ?: resolveWyIdFor(song, matched)
                        val page = NeteaseComments.page(context, wyId, base.nextPage)
                        Triple<String?, OnlineCommentPage, String?>(base.rawJson, page, wyId)
                    } else {
                        val raw = base.rawJson ?: resolveRawFor(source, song, matched)
                        val page = OnlineMusic.comments(raw, base.nextPage)
                        Triple<String?, OnlineCommentPage, String?>(raw, page, null)
                    }
                }
            }
            val now = states[source] ?: CommentTab()
            outcome
                .onSuccess { (raw, page, wyId) ->
                    states = states + (
                        source to now.copy(
                            comments = if (reset) page.comments else now.comments + page.comments,
                            nextPage = base.nextPage + 1,
                            end = page.isEnd || page.comments.isEmpty(),
                            loading = false,
                            loaded = true,
                            error = null,
                            rawJson = raw,
                            wySongId = wyId ?: now.wySongId
                        )
                        )
                }
                .onFailure { error ->
                    states = states + (
                        source to now.copy(
                            loading = false,
                            loaded = true,
                            end = true,
                            error = error.message ?: "获取评论失败"
                        )
                        )
                }
        }
    }

    // 切到某个平台时拉第一页
    LaunchedEffect(song.key, selected) {
        val state = states[selected]
        if (state == null || !state.loaded) loadMore(selected, reset = true)
    }

    fun submitComment() {
        val text = draft.trim()
        val wyId = states["wy"]?.wySongId
        val target = replyTarget
        if (text.isEmpty() || posting || wyId.isNullOrBlank()) return
        posting = true
        scope.launch {
            val outcome = runCatching {
                withContext(Dispatchers.IO) {
                    NeteaseApi.addComment(context, wyId, text, target?.commentId)
                }
            }
            posting = false
            outcome
                .onSuccess { posted ->
                    draft = ""
                    replyTarget = null
                    Toast.makeText(
                        context,
                        if (target != null) "回复已发布" else "评论已发布",
                        Toast.LENGTH_SHORT
                    ).show()
                    // 直接把刚发表的评论 / 回复插到对应位置，不再整页重新加载，避免列表跳动
                    val now = states["wy"] ?: CommentTab(loaded = true, wySongId = wyId)
                    val updated = if (target == null) {
                        val item = OnlineComment(
                            id = posted.id,
                            nickName = posted.nickName,
                            avatar = posted.avatar,
                            comment = posted.comment,
                            like = posted.like,
                            createAt = posted.createAt,
                            location = posted.location,
                            replies = emptyList()
                        )
                        now.copy(
                            comments = listOf(item) + now.comments.filterNot { it.id == item.id },
                            loaded = true,
                            wySongId = now.wySongId ?: wyId,
                            error = null
                        )
                    } else {
                        val reply = OnlineCommentReply(
                            id = posted.id,
                            nickName = posted.nickName,
                            avatar = posted.avatar,
                            comment = posted.comment,
                            like = posted.like,
                            createAt = posted.createAt,
                            replyTo = if (target.commentId == target.rootId) "" else target.nickName
                        )
                        now.copy(
                            comments = now.comments.map { item ->
                                if (item.id == target.rootId) {
                                    item.copy(replies = item.replies + reply)
                                } else {
                                    item
                                }
                            },
                            loaded = true,
                            wySongId = now.wySongId ?: wyId,
                            error = null
                        )
                    }
                    states = states + ("wy" to updated)
                }
                .onFailure { error ->
                    Toast.makeText(context, error.message ?: "发布失败", Toast.LENGTH_SHORT).show()
                }
        }
    }

    val tab = states[selected]
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SaltTheme.colors.background)
            .imePadding()
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, (source, label) ->
                if (index > 0) Spacer(modifier = Modifier.width(8.dp))
                PlatformTab(
                    text = label,
                    selected = selected == source,
                    onClick = {
                        if (selected != source) {
                            selected = source
                            replyTarget = null
                        }
                    }
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Box(modifier = Modifier.weight(1f)) {
            when {
                tab == null || (tab.loading && tab.comments.isEmpty()) ->
                    CommentHint("正在获取评论…")
                tab.comments.isEmpty() && tab.error != null ->
                    CommentHint(
                        text = "${tab.error}\n点击重试",
                        onClick = { loadMore(selected, reset = true) }
                    )
                tab.loaded && tab.comments.isEmpty() ->
                    CommentHint("还没有评论")
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(count = tab.comments.size) { index ->
                        CommentRow(
                            comment = tab.comments[index],
                            onReply = if (selected == "wy" && loggedIn) {
                                { id, nick, rootId -> startReply(id, nick, rootId) }
                            } else {
                                null
                            }
                        )
                    }
                    if (!tab.end) {
                        item {
                            // 滚到底自动接着拉下一页
                            LaunchedEffect(tab.comments.size) { loadMore(selected, reset = false) }
                            CommentFooter("正在加载更多…")
                        }
                    } else if (tab.error != null && tab.comments.isNotEmpty()) {
                        item { CommentFooter("加载失败：${tab.error}\n点击重试", onClick = {
                            loadMore(selected, reset = true)
                        }) }
                    }
                }
            }
        }
        if (selected == "wy") {
            if (loggedIn) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    replyTarget?.let { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "回复 @${target.nickName}",
                                color = SaltTheme.colors.subText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "取消回复",
                                color = SaltTheme.colors.highlight,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { replyTarget = null }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BasicTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            textStyle = TextStyle(
                                color = SaltTheme.colors.text,
                                fontSize = 14.sp
                            ),
                            cursorBrush = SolidColor(SaltTheme.colors.highlight),
                            maxLines = 4,
                            modifier = Modifier
                                .weight(1f)
                                .focusRequester(inputFocus)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SaltTheme.colors.subBackground)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            decorationBox = { innerTextField ->
                                Box {
                                    if (draft.isEmpty()) {
                                        Text(
                                            text = if (replyTarget != null) "写回复…" else "写评论…",
                                            color = SaltTheme.colors.subText,
                                            fontSize = 14.sp
                                        )
                                    }
                                    innerTextField()
                                }
                            }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val canSend = draft.isNotBlank() && !posting && !tab?.wySongId.isNullOrBlank()
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (canSend) {
                                        SaltTheme.colors.highlight.copy(alpha = 0.16f)
                                    } else {
                                        SaltTheme.colors.subBackground
                                    }
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    enabled = canSend,
                                    onClick = { submitComment() }
                                )
                                .padding(horizontal = 16.dp, vertical = 9.dp)
                        ) {
                            Text(
                                text = if (posting) "发布中…" else "发布",
                                color = if (canSend) SaltTheme.colors.highlight else SaltTheme.colors.subText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "登录网易云账号后可发布评论",
                        color = SaltTheme.colors.subText,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun CommentRow(
    comment: OnlineComment,
    onReply: ((String, String, String) -> Unit)? = null
) {
    var repliesExpanded by remember(comment.id) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onReply != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onReply(comment.id, comment.nickName, comment.id) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Avatar(url = comment.avatar, name = comment.nickName)
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = comment.nickName,
                    color = SaltTheme.colors.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (comment.location.isNotBlank()) {
                    Text(
                        text = " · ${comment.location}",
                        color = SaltTheme.colors.subText,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = comment.comment,
                color = SaltTheme.colors.text,
                fontSize = 14.sp,
                lineHeight = 20.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val time = formatCommentTime(comment.createAt)
                if (time.isNotBlank()) {
                    Text(
                        text = time,
                        color = SaltTheme.colors.subText,
                        fontSize = 11.sp
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                if (comment.like > 0) {
                    Text(
                        text = "赞 ${comment.like}",
                        color = SaltTheme.colors.subText,
                        fontSize = 11.sp
                    )
                }
            }
            if (comment.replies.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SaltTheme.colors.subBackground.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val shown = if (repliesExpanded) comment.replies else comment.replies.take(3)
                    shown.forEach { reply -> ReplyRow(reply, comment.id, onReply) }
                    if (comment.replies.size > 3) {
                        Text(
                            text = if (repliesExpanded) {
                                "收起回复"
                            } else {
                                "展开全部 ${comment.replies.size} 条回复"
                            },
                            color = SaltTheme.colors.highlight,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { repliesExpanded = !repliesExpanded }
                        )
                    }
                }
            }
        }
    }
}

/** 楼中楼里的一条回复：头像 + 昵称（回复 @某人）：内容 + 时间 / 赞 */
@Composable
private fun ReplyRow(
    reply: OnlineCommentReply,
    rootId: String,
    onReply: ((String, String, String) -> Unit)? = null
) {
    val colors = SaltTheme.colors
    val content = buildAnnotatedString {
        pushStyle(SpanStyle(color = colors.text, fontWeight = FontWeight.Medium))
        append(reply.nickName)
        pop()
        if (reply.replyTo.isNotBlank()) {
            pushStyle(SpanStyle(color = colors.subText))
            append(" 回复 ")
            pop()
            pushStyle(SpanStyle(color = colors.highlight))
            append("@${reply.replyTo}")
            pop()
        }
        pushStyle(SpanStyle(color = colors.subText))
        append("：")
        pop()
        append(reply.comment)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onReply != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onReply(reply.id, reply.nickName, rootId) }
                } else {
                    Modifier
                }
            )
    ) {
        Avatar(url = reply.avatar, name = reply.nickName, size = 24.dp, imageSizePx = 48)
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = content,
                color = colors.text,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            val time = formatCommentTime(reply.createAt)
            if (time.isNotBlank() || reply.like > 0) {
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (time.isNotBlank()) {
                        Text(
                            text = time,
                            color = colors.subText,
                            fontSize = 10.sp
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    if (reply.like > 0) {
                        Text(
                            text = "赞 ${reply.like}",
                            color = colors.subText,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Avatar(
    url: String,
    name: String,
    size: Dp = 36.dp,
    imageSizePx: Int = 96
) {
    val image = rememberUrlImage(url, imageSizePx)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(SaltTheme.colors.subBackground),
        contentAlignment = Alignment.Center
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = name.take(1),
                color = SaltTheme.colors.highlight,
                fontSize = if (size < 30.dp) 10.sp else 15.sp
            )
        }
    }
}

@Composable
private fun CommentHint(text: String, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            fontSize = 13.sp
        )
    }
}

@Composable
private fun CommentFooter(text: String, onClick: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = SaltTheme.colors.subText,
            fontSize = 12.sp
        )
    }
}

private fun platformName(source: String): String = when (source) {
    "wy" -> "网易云"
    "tx" -> "QQ"
    "kw" -> "酷我"
    "kg" -> "酷狗"
    else -> source
}

/** 当前歌曲直接带有的指定平台条目（联网歌曲本身，或本地歌曲绑定的网络歌曲） */
private fun directRaw(source: String, song: Song, matched: OnlineSong?): String? {
    val onlineId = song.onlineId
    if (!onlineId.isNullOrBlank() && onlineId.startsWith("$source|")) {
        val remote = song.remoteJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (remote != null && (remote.optString("id").isNotBlank() || remote.optString("sourceId").isNotBlank())) {
            return remote.toString()
        }
        return JSONObject()
            .put("id", onlineId)
            .put("source", source)
            .put("sourceId", onlineId.substringAfter('|'))
            .put("title", song.title)
            .put("artist", song.artist)
            .toString()
    }
    if (matched != null) {
        val matchedSource = matched.source.ifBlank { matched.id.substringBefore('|') }
        if (matchedSource == source) {
            if (matched.rawJson.isNotBlank()) return matched.rawJson
            return JSONObject()
                .put("id", matched.id)
                .put("source", matchedSource)
                .put("sourceId", matched.id.substringAfter('|'))
                .put("title", matched.title.ifBlank { song.title })
                .put("artist", matched.artist.ifBlank { song.artist })
                .toString()
        }
    }
    return null
}

/** 取指定平台的评论所需条目：有现成的直接用，没有就用歌名 + 歌手去该平台搜第一条 */
private fun resolveRawFor(source: String, song: Song, matched: OnlineSong?): String {
    directRaw(source, song, matched)?.let { return it }
    val keyword = keywordOf(song)
    if (keyword.isBlank()) throw IOException("歌曲信息不足，找不到${platformName(source)}的对应歌曲")
    val hit = searchHit(source, keyword)
        ?: throw IOException("没有找到这首歌在${platformName(source)}的对应歌曲")
    if (hit.rawJson.isNotBlank()) return hit.rawJson
    return JSONObject()
        .put("id", hit.id)
        .put("source", hit.source.ifBlank { source })
        .put("sourceId", hit.id.substringAfter('|'))
        .put("title", hit.title.ifBlank { song.title })
        .put("artist", hit.artist.ifBlank { song.artist })
        .toString()
}

/** 网易云评论只需要纯数字歌曲 id，优先用歌曲自带 / 本地绑定的条目，否则按歌名 + 歌手搜第一条 */
private fun resolveWyIdFor(song: Song, matched: OnlineSong?): String {
    directRaw("wy", song, matched)?.let { raw -> wyIdOfRaw(raw)?.let { return it } }
    val keyword = keywordOf(song)
    if (keyword.isBlank()) throw IOException("歌曲信息不足，找不到网易云的对应歌曲")
    val hit = searchHit("wy", keyword)
        ?: throw IOException("没有找到这首歌在网易云的对应歌曲")
    return wyIdOfRaw(hit.rawJson)
        ?: hit.id.substringAfter('|').takeIf { it.isNotBlank() }
        ?: throw IOException("没有找到这首歌在网易云的对应歌曲")
}

private fun keywordOf(song: Song): String {
    val title = song.title.trim().takeUnless { it.isBlank() || it == "未知曲目" }.orEmpty()
    val artist = song.artist.trim().takeUnless { it.isBlank() || it == "未知艺术家" }.orEmpty()
    return listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
}

private fun searchHit(source: String, keyword: String): OnlineSong? {
    val songs = OnlineMusic.searchPlatform(source, keyword, 1).songs
    return songs.firstOrNull { it.source == source || it.id.startsWith("$source|") }
        ?: songs.firstOrNull()
}

private fun wyIdOfRaw(raw: String): String? {
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val id = json.optString("id")
    if (id.startsWith("wy|")) return id.substringAfter('|').takeIf { it.isNotBlank() }
    if (json.optString("source") == "wy") {
        return json.optString("sourceId").takeIf { it.isNotBlank() }
    }
    return null
}

private fun formatCommentTime(seconds: Long): String {
    if (seconds <= 0L) return ""
    val now = System.currentTimeMillis() / 1000
    val diff = now - seconds
    return when {
        diff in 0..59 -> "刚刚"
        diff in 60..3599 -> "${diff / 60} 分钟前"
        diff in 3600..86399 -> "${diff / 3600} 小时前"
        diff in 86400..2591999 -> "${diff / 86400} 天前"
        else -> SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date(seconds * 1000))
    }
}
