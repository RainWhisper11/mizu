package com.rainw.saltui.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

/** 删除结果：真正删掉的文件数、失败数、需要交给系统确认的 MediaStore 条目 */
data class DeleteReport(
    val removedEntries: Int = 0,
    val deletedFiles: Int = 0,
    val failedFiles: Int = 0,
    val systemConfirm: List<Uri> = emptyList(),
    /** 从媒体库移除的联网歌曲 key，用于同步清理歌单里的对应条目 */
    val removedOnlineKeys: Set<String> = emptySet()
)

/** 去重结果：冗余的本地文件条目 + 与本地重复的联网条目 */
data class DedupeReport(
    val localDuplicates: List<Song> = emptyList(),
    val onlineDuplicates: List<Song> = emptyList()
) {
    val isEmpty: Boolean get() = localDuplicates.isEmpty() && onlineDuplicates.isEmpty()
}

class LibraryState(private val context: Context) {

    /** 手动加入媒体库的联网歌曲：不下载文件，与本地歌曲混排 */
    private val onlineStore = OnlineLibraryStore(context)

    /** 本地扫描到的歌曲 */
    var localSongs by mutableStateOf<List<Song>>(emptyList())
        private set

    /** 列表展示用：本地歌曲 + 联网歌曲 */
    val songs: List<Song>
        get() = localSongs + onlineStore.songs

    /** 媒体库里的联网歌曲 */
    val onlineSongs: List<Song>
        get() = onlineStore.songs

    var loading by mutableStateOf(false)
        private set

    var folders by mutableStateOf<List<String>>(emptyList())
        private set

    var message by mutableStateOf("")
        private set

    /** 冷启动先用磁盘缓存秒开，完整扫描交给页面按需触发 */
    suspend fun hydrate() {
        if (localSongs.isNotEmpty()) return
        val cached = withContext(Dispatchers.IO) { SongCache.load(context) }
        // 缓存里的文件可能已被外部删掉：按路径快速校验一遍，避免启动后还显示幽灵条目
        val alive = withContext(Dispatchers.IO) {
            cached.filter { it.uri.isEmpty() || fileExists(it) }
        }
        if (localSongs.isEmpty() && alive.isNotEmpty()) localSongs = alive
        if (folders.isEmpty()) folders = MediaFolderStore.folders(context)
        // 没有白名单时以默认目录 /sdcard/wymusic 为准：目录不存在就建一个空的，
        // 缓存里的整库扫描结果不再适用，丢掉后按默认目录重扫
        if (folders.isEmpty()) {
            val ready = withContext(Dispatchers.IO) { DefaultMusicFolder.ensure(context) }
            if (ready) {
                localSongs = emptyList()
                reload()
            }
        }
    }

    suspend fun reload() {
        loading = true
        message = "正在扫描…"
        try {
            // 校验白名单：目录被重命名/删除或授权丢失后无法访问，直接清理并回退，避免静默得到空列表
            val stored = MediaFolderStore.folders(context)
            val invalid = withContext(Dispatchers.IO) {
                stored.filterNot { MediaLibrary.canReadTree(Uri.parse(it)) }
            }
            invalid.forEach { MediaFolderStore.remove(context, it) }
            val whitelist = stored.filterNot { it in invalid }
            folders = whitelist

            val result = withContext(Dispatchers.IO) {
                if (whitelist.isNotEmpty()) {
                    MediaLibrary.loadFolderSongs(context, whitelist.map { Uri.parse(it) })
                } else {
                    // 没配白名单时用默认目录 /sdcard/wymusic：没有就自己建一个空目录，
                    // 所以首次打开是空的，把歌放进去就能看到
                    DefaultMusicFolder.ensure(context)
                    MediaLibrary.loadSongs(context, DefaultMusicFolder.RELATIVE_PATH)
                }
            }
            localSongs = result
            message = buildString {
                if (whitelist.isNotEmpty()) {
                    append("白名单 ${whitelist.size} 个文件夹 · ${result.size} 首")
                } else {
                    append("默认目录 ${DefaultMusicFolder.NAME} · ${result.size} 首")
                }
                if (invalid.isNotEmpty()) {
                    append("\n已移除 ${invalid.size} 个失效文件夹（可能被重命名或删除）")
                }
            }
            withContext(Dispatchers.IO) { SongCache.save(context, result) }
        } catch (t: Throwable) {
            message = "读取失败：${t.message ?: "未知错误"}"
        } finally {
            loading = false
        }
    }

    /**
     * 永久删除选中的歌曲：联网条目只从媒体库移除，本地歌曲删文件后重新扫描。
     * 共享存储里别的应用创建的文件无法直接删，会回传到 [DeleteReport.systemConfirm] 交给系统确认。
     */
    suspend fun deleteSongs(songs: List<Song>): DeleteReport {
        val onlineKeys = songs.filter { it.onlineId != null }.map { it.key }.toSet()
        onlineKeys.forEach { onlineStore.remove(it) }
        val local = songs.filter { it.onlineId == null }
        if (local.isEmpty()) {
            return DeleteReport(
                removedEntries = onlineKeys.size,
                removedOnlineKeys = onlineKeys
            )
        }

        var deleted = 0
        var failed = 0
        val confirm = ArrayList<Uri>()
        withContext(Dispatchers.IO) {
            local.forEach { song ->
                when (deleteLocalSong(song)) {
                    DeleteOutcome.Deleted -> deleted++
                    DeleteOutcome.NeedsSystemConfirm -> confirm += mediaStoreUriOf(song)!!
                    DeleteOutcome.Failed -> failed++
                }
            }
        }
        reload()
        return DeleteReport(
            removedEntries = onlineKeys.size,
            deletedFiles = deleted,
            failedFiles = failed,
            systemConfirm = confirm,
            removedOnlineKeys = onlineKeys
        )
    }

    private enum class DeleteOutcome { Deleted, NeedsSystemConfirm, Failed }

    private fun deleteLocalSong(song: Song): DeleteOutcome {
        val path = if (song.uri.startsWith("file://")) Uri.parse(song.uri).path else null
        if (!path.isNullOrEmpty()) {
            // 白名单目录有持久化写权限：优先走 SAF 删除，能够删掉别的应用创建的文件
            MediaFolderStore.documentUriFor(context, path)?.let { document ->
                val ok = runCatching {
                    DocumentsContract.deleteDocument(context.contentResolver, document)
                }.getOrDefault(false)
                if (ok) return DeleteOutcome.Deleted
            }
            // 兜底：文件路径直删（自己创建的文件在部分系统上仍可成功）
            if (runCatching { File(path).delete() }.getOrDefault(false)) {
                return DeleteOutcome.Deleted
            }
            return DeleteOutcome.Failed
        }
        val mediaUri = mediaStoreUriOf(song) ?: return DeleteOutcome.Failed
        // 默认目录（MediaStore）里自己下载的文件可以直接删，别人的文件会失败
        val direct = runCatching {
            context.contentResolver.delete(mediaUri, null, null) > 0
        }.getOrDefault(false)
        return if (direct) DeleteOutcome.Deleted else DeleteOutcome.NeedsSystemConfirm
    }

    /** 本地歌曲对应的 MediaStore 条目 Uri（用于系统确认删除） */
    private fun mediaStoreUriOf(song: Song): Uri? = when {
        song.uri.startsWith("content://") -> Uri.parse(song.uri)
        song.uri.isEmpty() && song.id != 0L ->
            ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
        else -> null
    }

    private fun fileExists(song: Song): Boolean = runCatching {
        val path = Uri.parse(song.uri).path ?: return@runCatching false
        File(path).exists()
    }.getOrDefault(false)

    /**
     * 找出重复歌曲：本地之间按元数据严格匹配；联网条目与本地之间略微保守。
     * 只做查找，真正的删除交给 [applyDedupe]，方便先弹确认框。
     */
    fun findDuplicates(): DedupeReport {
        val kept = ArrayList<Song>()
        val localDuplicates = ArrayList<Song>()
        localSongs
            .sortedWith(compareBy({ it.addedAtMs }, { it.uri }))
            .forEach { song ->
                if (kept.any { strictSame(it, song) }) localDuplicates += song else kept += song
            }
        val onlineDuplicates = onlineStore.songs.filter { online ->
            kept.any { conservativeSame(it, online) }
        }
        return DedupeReport(localDuplicates, onlineDuplicates)
    }

    /** 按 [findDuplicates] 的结果清理：删掉冗余本地文件、移除重复的联网条目 */
    suspend fun applyDedupe(report: DedupeReport): DeleteReport {
        val onlineKeys = report.onlineDuplicates.map { it.key }.toSet()
        onlineKeys.forEach { onlineStore.remove(it) }
        if (report.localDuplicates.isEmpty()) {
            return DeleteReport(
                removedEntries = report.onlineDuplicates.size,
                removedOnlineKeys = onlineKeys
            )
        }
        val local = deleteSongs(report.localDuplicates)
        return local.copy(
            removedEntries = local.removedEntries + report.onlineDuplicates.size,
            removedOnlineKeys = local.removedOnlineKeys + onlineKeys
        )
    }

    /** 本地之间：标题、歌手、时长都要对上才算同一首 */
    private fun strictSame(a: Song, b: Song): Boolean {
        if (normalizeTitle(a.title) != normalizeTitle(b.title)) return false
        if (normalizeTitle(a.artist) != normalizeTitle(b.artist)) return false
        return durationClose(a.durationMs, b.durationMs, 2000L)
    }

    /** 本地与联网之间：标题完全相同 + 时长接近 + 歌手一致（缺歌手信息时只看前两项） */
    private fun conservativeSame(local: Song, online: Song): Boolean {
        if (normalizeTitle(local.title) != normalizeTitle(online.title)) return false
        if (!durationClose(local.durationMs, online.durationMs, 3000L)) return false
        return sameArtist(local.artist, online.artist)
    }

    private fun normalizeTitle(value: String): String =
        value.lowercase(Locale.US).replace(Regex("\\s+"), "")

    private fun sameArtist(a: String, b: String): Boolean {
        val left = normalizeTitle(a)
        val right = normalizeTitle(b)
        val unknown = setOf("", "未知艺术家", "unknown")
        if (left in unknown || right in unknown) return true
        return left == right || left.contains(right) || right.contains(left)
    }

    private fun durationClose(a: Long, b: Long, tolerance: Long): Boolean =
        a <= 0L || b <= 0L || abs(a - b) <= tolerance

    /** 把联网歌曲加入媒体库（只存条目，不下载文件），返回带加入时间的入库条目 */
    fun addOnlineSong(song: Song): Song = onlineStore.add(song)

    fun removeOnlineSong(key: String) {
        onlineStore.remove(key)
    }
}

@Composable
fun rememberLibraryState(): LibraryState {
    val context = LocalContext.current
    val state = remember(context) { LibraryState(context) }
    LaunchedEffect(state) { state.hydrate() }
    return state
}
