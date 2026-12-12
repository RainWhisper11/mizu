package com.rainw.saltui.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        if (localSongs.isEmpty() && cached.isNotEmpty()) localSongs = cached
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

    /** 永久删除选中的歌曲：联网条目只从媒体库移除，本地歌曲删除文件后重新扫描 */
    suspend fun deleteSongs(songs: List<Song>) {
        val onlineKeys = songs.filter { it.onlineId != null }.map { it.key }
        onlineKeys.forEach { onlineStore.remove(it) }
        val local = songs.filter { it.onlineId == null }
        if (local.isEmpty()) return
        withContext(Dispatchers.IO) {
            local.forEach { song ->
                runCatching {
                    if (song.uri.startsWith("file://")) {
                        val path = Uri.parse(song.uri).path
                        if (!path.isNullOrEmpty()) java.io.File(path).delete()
                    } else {
                        context.contentResolver.delete(Uri.parse(song.uri), null, null)
                    }
                }
            }
        }
        reload()
    }

    /** 把联网歌曲加入媒体库（只存条目，不下载文件） */
    fun addOnlineSong(song: Song) {
        onlineStore.add(song)
    }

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
