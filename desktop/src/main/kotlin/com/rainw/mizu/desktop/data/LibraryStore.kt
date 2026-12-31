package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** 去重结果：冗余的本地文件条目 + 与本地重复的联网条目 */
data class DedupeReport(
    val localDuplicates: List<Song> = emptyList(),
    val onlineDuplicates: List<Song> = emptyList()
) {
    val isEmpty: Boolean get() = localDuplicates.isEmpty() && onlineDuplicates.isEmpty()
}

/** 本地曲库：扫描设置里勾选的文件夹，读取标签并缓存结果 */
class LibraryStore(private val settings: SettingsStore) {

    var songs by mutableStateOf<List<Song>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var scannedFiles by mutableIntStateOf(0)
        private set
    var totalFiles by mutableIntStateOf(0)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** 当前配置的音乐文件夹（只读视图，便于界面显示） */
    val folders: List<String> get() = settings.folders

    /** 排序方式（标题 / 艺术家 / 专辑 / 添加时间） */
    enum class Sort(val label: String) {
        Title("标题"),
        Artist("艺术家"),
        Album("专辑"),
        AddedAt("添加时间")
    }

    var sort by mutableStateOf(settings.librarySort)
        private set

    init {
        loadCache()
    }

    fun updateSort(value: Sort) {
        sort = value
        settings.updateLibrarySort(value)
    }

    private var sortedCacheKey: Pair<List<Song>, Sort>? = null
    private var sortedCache: List<Song> = emptyList()

    val sortedSongs: List<Song>
        get() {
            val key = songs to sort
            if (sortedCacheKey != key) {
                sortedCache = when (sort) {
                    Sort.Title -> songs.sortedWith(
                        compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                    )
                    Sort.Artist -> songs.sortedWith(
                        compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.artist }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                    )
                    Sort.Album -> songs.sortedWith(
                        compareBy<Song, String>(String.CASE_INSENSITIVE_ORDER) { it.album }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
                    )
                    Sort.AddedAt -> songs.sortedByDescending { it.addedAtMs }
                }
                sortedCacheKey = key
            }
            return sortedCache
        }

    private fun loadCache() {
        runCatching {
            if (!AppPaths.libraryCacheFile.exists()) return
            val array = JSONArray(AppPaths.libraryCacheFile.readText(Charsets.UTF_8))
            songs = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.toSong()
            }
        }
    }

    private fun saveCache() {
        runCatching {
            val array = JSONArray()
            songs.forEach { array.put(it.toJson()) }
            AppPaths.libraryCacheFile.writeText(array.toString(), Charsets.UTF_8)
        }
    }

    /** 重新扫描全部文件夹；进度状态统一在主线程更新，重活放到 IO 线程 */
    suspend fun scan() {
        if (scanning) return
        scanning = true
        error = null
        scannedFiles = 0
        totalFiles = 0
        val foldersSnapshot = settings.folders
        try {
            val result = withContext(Dispatchers.IO) {
                val roots = foldersSnapshot.map(::File).filter { it.isDirectory }
                val files = ArrayList<File>()
                roots.forEach { root -> collectAudioFiles(root, 0, files) }
                withContext(Dispatchers.Main) { totalFiles = files.size }
                val scanned = ArrayList<Song>(files.size)
                for ((index, file) in files.withIndex()) {
                    val song = runCatching { readSong(file) }.getOrNull()
                    if (song != null) scanned += song
                    // 每 8 个文件回报一次进度，避免过于频繁地切回主线程
                    if ((index + 1) % 8 == 0 || index == files.lastIndex) {
                        val done = index + 1
                        withContext(Dispatchers.Main) { scannedFiles = done }
                    }
                }
                scanned
                    .distinctBy { it.filePath }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
            }
            // 扫描只负责本地文件夹，重新扫描时保留媒体库里的网络歌曲 / 互联同步条目，
            // 否则只有网络歌曲的曲库会在刷新后整库消失
            val preserved = songs.filter { it.filePath.isBlank() }
            songs = (result + preserved).distinctBy { it.key }
            withContext(Dispatchers.IO) { saveCache() }
        } catch (e: Exception) {
            error = e.message ?: "扫描失败"
        } finally {
            scanning = false
        }
    }

    private fun collectAudioFiles(dir: File, depth: Int, out: MutableList<File>) {
        if (depth > 12) return
        val entries = dir.listFiles() ?: return
        for (entry in entries) {
            if (entry.isDirectory) {
                // 跳过隐藏目录与常见系统目录
                if (!entry.name.startsWith(".")) collectAudioFiles(entry, depth + 1, out)
            } else {
                val extension = entry.name.substringAfterLast('.', "").lowercase(Locale.US)
                if (extension in AUDIO_EXTENSIONS) out += entry
            }
        }
    }

    private fun readSong(file: File): Song {
        val tags = TagReader.read(file)
        val baseName = file.name.substringBeforeLast('.')
        val durationMs = tags?.durationMs ?: 0L
        // 用文件大小和时长算平均码率，标签里的码率对 FLAC 等格式并不可靠
        val averageBitrate = if (durationMs > 0) {
            // formatAudioInfo 按 bps 显示（除以 1000 得到 kbps）
            (file.length() * 8000L / durationMs).toInt()
        } else {
            tags?.bitrate ?: 0
        }
        return Song(
            id = file.absolutePath.hashCode().toLong(),
            title = tags?.title ?: baseName.ifBlank { "未知曲目" },
            artist = tags?.artist ?: "未知艺术家",
            album = tags?.album ?: "",
            durationMs = durationMs,
            filePath = file.absolutePath,
            formatInfo = formatAudioInfo(codecOf(file.name), tags?.sampleRate ?: 0, averageBitrate),
            addedAtMs = file.lastModified()
        )
    }

    fun find(key: String): Song? = songs.firstOrNull { it.key == key }

    /**
     * 确保这些歌曲已经进入媒体库（歌单里的歌曲必须都能在媒体库里找到），
     * 返回媒体库中对应的歌曲实体；不存在的本地文件不会加入。
     */
    fun ensureSongs(targets: List<Song>): List<Song> {
        if (targets.isEmpty()) return emptyList()
        val all = songs.toMutableList()
        val existingKeys = all.map { it.key }.toMutableSet()
        var changed = false
        for (song in targets) {
            if (song.key in existingKeys) continue
            val canAdd = if (song.isOnline) true else song.file.isFile
            if (!canAdd) continue
            all += song
            existingKeys += song.key
            changed = true
        }
        if (changed) {
            songs = all
            saveCache()
        }
        val byKey = songs.associateBy { it.key }
        return targets.mapNotNull { byKey[it.key] }
    }

    /**
     * 永久删除选中的歌曲：本地歌曲会删除音频文件，联网条目只从曲库移除。
     * 返回删除失败的文件数量。
     */
    suspend fun deleteSongs(targets: List<Song>): Int {
        if (targets.isEmpty()) return 0
        val keys = targets.map { it.key }.toSet()
        var failed = 0
        withContext(Dispatchers.IO) {
            targets.forEach { song ->
                if (song.isOnline) return@forEach
                val file = song.file
                if (file.isFile && !runCatching { file.delete() }.getOrDefault(false)) {
                    failed++
                }
            }
        }
        songs = songs.filterNot { it.key in keys }
        saveCache()
        return failed
    }

    /**
     * 找出重复歌曲：本地之间按元数据严格匹配；联网条目与本地之间略微保守。
     * 只做查找，真正的删除交给 [applyDedupe]，方便先弹确认框。
     */
    fun findDuplicates(): DedupeReport {
        val kept = ArrayList<Song>()
        val localDuplicates = ArrayList<Song>()
        songs.filter { !it.isOnline }
            .sortedWith(compareBy({ it.addedAtMs }, { it.filePath }))
            .forEach { song ->
                if (kept.any { strictSameSong(it, song) }) localDuplicates += song else kept += song
            }
        val onlineDuplicates = songs.filter { it.isOnline }.filter { online ->
            kept.any { conservativeSameSong(it, online) }
        }
        return DedupeReport(localDuplicates, onlineDuplicates)
    }

    /** 按 [findDuplicates] 的结果清理：删掉冗余本地文件、移除重复的联网条目，返回删除失败的文件数 */
    suspend fun applyDedupe(report: DedupeReport): Int {
        val onlineKeys = report.onlineDuplicates.map { it.key }.toSet()
        if (onlineKeys.isNotEmpty()) {
            songs = songs.filterNot { it.key in onlineKeys }
            saveCache()
        }
        if (report.localDuplicates.isEmpty()) return 0
        return deleteSongs(report.localDuplicates)
    }

    /**
     * 合并互联同步收到的歌曲：本机已有的歌曲（按网络 id、本地 key，或本地/网络同一首歌）保留原条目，
     * 只把本机缺少的歌曲追加进曲库，返回实际新增数量。
     */
    fun mergeSynced(incoming: List<Song>): Int {
        if (incoming.isEmpty()) return 0
        val existingKeys = songs.map { it.key }.toMutableSet()
        val existingOnline = songs.mapNotNull { it.onlineId }.toMutableSet()
        val allSongs = songs.toMutableList()
        val added = ArrayList<Song>()
        for (song in incoming) {
            if (song.isOnline) {
                val onlineId = song.onlineId ?: continue
                if (onlineId in existingOnline || song.key in existingKeys) continue
                if (allSongs.any { !it.isOnline && conservativeSameSong(it, song) }) continue
                existingOnline += onlineId
                existingKeys += song.key
                added += song
                allSongs += song
            } else {
                if (song.key in existingKeys) continue
                if (!File(song.filePath).isFile) continue
                if (allSongs.any { it.isOnline && conservativeSameSong(song, it) }) continue
                existingKeys += song.key
                added += song
                allSongs += song
            }
        }
        if (added.isNotEmpty()) {
            songs = songs + added
            saveCache()
        }
        return added.size
    }
}

/** 歌曲的 JSON 转换（本地歌曲与网络歌曲共用） */
internal fun Song.toJson(): JSONObject {
    val json = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("durationMs", durationMs)
        .put("filePath", filePath)
        .put("formatInfo", formatInfo)
        .put("addedAtMs", addedAtMs)
    onlineId?.takeIf { it.isNotBlank() }?.let { json.put("onlineId", it) }
    artworkUrl?.takeIf { it.isNotBlank() }?.let { json.put("artworkUrl", it) }
    remoteJson?.takeIf { it.isNotBlank() }?.let { json.put("remoteJson", it) }
    keyOverride?.takeIf { it.isNotBlank() }?.let { json.put("keyOverride", it) }
    ownerId?.takeIf { it.isNotBlank() }?.let { json.put("ownerId", it) }
    return json
}

internal fun JSONObject.toSong(): Song? {
    val path = optString("filePath")
    val onlineId = optString("onlineId").takeIf { it.isNotBlank() }
    val ownerId = optString("ownerId").takeIf { it.isNotBlank() }
    if (path.isBlank() && onlineId == null && ownerId == null) return null
    return Song(
        id = optLong("id"),
        title = optString("title"),
        artist = optString("artist"),
        album = optString("album"),
        durationMs = optLong("durationMs"),
        filePath = path,
        formatInfo = optString("formatInfo"),
        addedAtMs = optLong("addedAtMs"),
        onlineId = onlineId,
        artworkUrl = optString("artworkUrl").takeIf { it.isNotBlank() },
        remoteJson = optString("remoteJson").takeIf { it.isNotBlank() },
        keyOverride = optString("keyOverride").takeIf { it.isNotBlank() },
        ownerId = ownerId
    )
}
