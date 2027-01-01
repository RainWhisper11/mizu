package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** 单个统计来源（一台设备）的数据 */
data class StatsOrigin(
    val plays: Map<String, Long> = emptyMap(),
    val listenMs: Long = 0L,
    val connects: Long = 0L
)

/**
 * 桌面端统一统计（JSON 格式、同步规则与安卓端 ListenStats.kt 一致）。
 * - 每台设备只写自己的 origin，连接成功由客户端一侧 connects +1；
 * - 合并对端数据时按 origin 各字段取最大值，重复同步不重复累加；
 * - 流转 / 一起听只由输出端 / leader 记录，独立模式两端各自记录；
 * - 非媒体库歌曲只保留最近播放记录里的条目，媒体库歌曲永久保留。
 */
class ListenStatsStore(private val file: File, val localOriginId: String) {

    private val lock = Any()

    private class MutableOrigin(
        val plays: MutableMap<String, Long> = LinkedHashMap(),
        var listenMs: Long = 0L,
        var connects: Long = 0L
    )

    private val origins = LinkedHashMap<String, MutableOrigin>()
    private var listenDirty = false
    private var lastPersistAt = 0L

    var revision by mutableStateOf(0)
        private set

    /** 数据变化回调：urgent=true 表示播放次数 / 连接次数变化 */
    var onChange: ((Boolean) -> Unit)? = null

    init {
        load()
    }

    fun statKey(song: Song): String {
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() }
        if (onlineId != null) return "online:$onlineId"
        val matched = OnlineMatchStore.get(song.key)?.onlineId?.takeIf { it.isNotBlank() }
        return if (matched != null) "online:$matched" else song.key
    }

    fun statKeyFromRaw(localKey: String, online: Song?): String {
        val onlineId = online?.onlineId?.takeIf { it.isNotBlank() }
        if (onlineId != null) return "online:$onlineId"
        val matched = OnlineMatchStore.get(localKey)?.onlineId?.takeIf { it.isNotBlank() }
        return if (matched != null) "online:$matched" else localKey
    }

    fun recordPlay(songKey: String) {
        if (songKey.isBlank()) return
        synchronized(lock) {
            val origin = localOrigin()
            origin.plays[songKey] = (origin.plays[songKey] ?: 0L) + 1L
        }
        persist()
        bump(true)
    }

    fun addListenMs(deltaMs: Long) {
        if (deltaMs <= 0L) return
        synchronized(lock) {
            localOrigin().listenMs += deltaMs
            listenDirty = true
        }
        val now = System.currentTimeMillis()
        if (now - lastPersistAt >= LISTEN_PERSIST_INTERVAL_MS) {
            persist()
            lastPersistAt = now
            bump(false)
        }
    }

    fun incrementConnect() {
        synchronized(lock) {
            localOrigin().connects += 1L
        }
        persist()
        bump(true)
    }

    fun flush(notify: Boolean = true) {
        val pending: Boolean
        synchronized(lock) {
            pending = listenDirty
            if (!pending) return
            listenDirty = false
        }
        persist()
        lastPersistAt = System.currentTimeMillis()
        bump(notify)
    }

    fun totalPlayCount(songKey: String): Long = synchronized(lock) {
        origins.values.sumOf { it.plays[songKey] ?: 0L }
    }

    fun totalListenMs(): Long = synchronized(lock) {
        origins.values.sumOf { it.listenMs }
    }

    fun totalConnects(): Long = synchronized(lock) {
        origins.values.sumOf { it.connects }
    }

    fun totalPlays(): Long = synchronized(lock) {
        origins.values.sumOf { origin -> origin.plays.values.sum() }
    }

    fun trackedSongCount(): Int = synchronized(lock) {
        origins.values.flatMap { it.plays.keys }.toSet().size
    }

    fun exportOriginsJson(): JSONObject = synchronized(lock) {
        val root = JSONObject()
        for ((id, origin) in origins) {
            val obj = JSONObject()
            val plays = JSONObject()
            for ((key, count) in origin.plays) {
                if (count > 0L) plays.put(key, count)
            }
            obj.put("plays", plays)
            obj.put("listenMs", origin.listenMs)
            obj.put("connects", origin.connects)
            root.put(id, obj)
        }
        root
    }

    fun mergeFromJson(remoteOrigins: JSONObject?): Boolean {
        if (remoteOrigins == null) return false
        var changed = false
        synchronized(lock) {
            for (originId in remoteOrigins.keys()) {
                val item = remoteOrigins.optJSONObject(originId) ?: continue
                if (originId.isBlank()) continue
                val target = origins.getOrPut(originId) { MutableOrigin() }
                val playsJson = item.optJSONObject("plays")
                if (playsJson != null) {
                    for (key in playsJson.keys()) {
                        val count = playsJson.optLong(key, 0L)
                        if (key.isBlank() || count <= 0L) continue
                        if (count > (target.plays[key] ?: 0L)) {
                            target.plays[key] = count
                            changed = true
                        }
                    }
                }
                val listenMs = item.optLong("listenMs", 0L)
                if (listenMs > target.listenMs) {
                    target.listenMs = listenMs
                    changed = true
                }
                val connects = item.optLong("connects", 0L)
                if (connects > target.connects) {
                    target.connects = connects
                    changed = true
                }
            }
        }
        if (changed) {
            persist()
            bump(false)
        }
        return changed
    }

    fun prune(keepKeys: Set<String>) {
        var changed = false
        synchronized(lock) {
            val iterator = origins.entries.iterator()
            while (iterator.hasNext()) {
                val (id, origin) = iterator.next()
                if (id != localOriginId && origin.plays.isEmpty() && origin.listenMs == 0L && origin.connects == 0L) {
                    iterator.remove()
                    changed = true
                    continue
                }
                val remove = origin.plays.keys.filter { it !in keepKeys }
                if (remove.isNotEmpty()) {
                    remove.forEach { origin.plays.remove(it) }
                    changed = true
                }
            }
        }
        if (changed) {
            persist()
            bump(false)
        }
    }

    private fun localOrigin(): MutableOrigin = origins.getOrPut(localOriginId) { MutableOrigin() }

    private fun bump(urgent: Boolean) {
        onChange?.invoke(urgent)
        revision++
    }

    private fun load() {
        runCatching {
            if (!file.isFile) return
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val remote = root.optJSONObject("origins") ?: return
            for (originId in remote.keys()) {
                val item = remote.optJSONObject(originId) ?: continue
                val origin = MutableOrigin()
                val plays = item.optJSONObject("plays")
                if (plays != null) {
                    for (key in plays.keys()) {
                        val count = plays.optLong(key, 0L)
                        if (key.isNotBlank() && count > 0L) origin.plays[key] = count
                    }
                }
                origin.listenMs = item.optLong("listenMs", 0L).coerceAtLeast(0L)
                origin.connects = item.optLong("connects", 0L).coerceAtLeast(0L)
                origins[originId] = origin
            }
        }
    }

    private fun persist() {
        runCatching {
            val root = JSONObject()
            synchronized(lock) {
                val remote = JSONObject()
                for ((id, origin) in origins) {
                    val obj = JSONObject()
                    val plays = JSONObject()
                    for ((key, count) in origin.plays) {
                        if (count > 0L) plays.put(key, count)
                    }
                    obj.put("plays", plays)
                    obj.put("listenMs", origin.listenMs)
                    obj.put("connects", origin.connects)
                    remote.put(id, obj)
                }
                root.put("origins", remote)
                listenDirty = false
            }
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }

    companion object {
        private const val LISTEN_PERSIST_INTERVAL_MS = 5000L
    }
}

/** 统一排序规则（与安卓端 LibrarySort.kt 一致） */
fun sortSongs(songs: List<Song>, sort: LibraryStore.Sort, stats: ListenStatsStore?): List<Song> {
    val byTitle = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.title }
    val byArtist = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.artist }
    val byAlbum = compareBy(String.CASE_INSENSITIVE_ORDER) { song: Song -> song.album }
    val usesPlayCount = sort == LibraryStore.Sort.PlayCountDesc || sort == LibraryStore.Sort.PlayCountAsc
    val counts: Map<Song, Long> = if (stats != null && usesPlayCount) {
        songs.associateWith { song -> stats.totalPlayCount(stats.statKey(song)) }
    } else {
        emptyMap()
    }
    fun playCountOf(song: Song): Long = counts[song] ?: 0L
    return when (sort) {
        LibraryStore.Sort.Title -> songs.sortedWith(byTitle)
        LibraryStore.Sort.TitleDesc -> songs.sortedWith(byTitle.reversed())
        LibraryStore.Sort.Artist -> songs.sortedWith(byArtist.then(byTitle))
        LibraryStore.Sort.Album -> songs.sortedWith(byAlbum.then(byTitle))
        LibraryStore.Sort.Duration -> songs.sortedBy { it.durationMs }
        LibraryStore.Sort.AddedAsc -> songs.sortedWith(compareBy<Song> { it.addedAtMs }.then(byTitle))
        LibraryStore.Sort.AddedAt -> songs.sortedWith(
            compareByDescending<Song> { it.addedAtMs }.then(byTitle)
        )
        LibraryStore.Sort.PlayCountDesc -> songs.sortedWith(
            compareByDescending<Song> { playCountOf(it) }.then(byTitle)
        )
        LibraryStore.Sort.PlayCountAsc -> songs.sortedWith(
            compareBy<Song> { playCountOf(it) }.then(byTitle)
        )
    }
}

/** 供排序 / 页面等拿当前统计存储（由 InterconnectManager 初始化时注入） */
object ListenStatsAccess {
    @Volatile
    var store: ListenStatsStore? = null
}

fun formatListenHours(ms: Long): String {
    val hours = ms.coerceAtLeast(0L) / 3_600_000.0
    return String.format(Locale.US, "%.1f 小时", hours)
}
