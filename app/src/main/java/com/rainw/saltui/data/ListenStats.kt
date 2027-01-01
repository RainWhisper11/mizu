package com.rainw.saltui.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.util.Locale

/**
 * 单个统计来源（一台设备）的数据：
 * - plays：按歌曲统计键记录播放次数
 * - listenMs：听歌时长（毫秒，界面按小时显示）
 * - connects：成功建立互联连接的次数
 */
data class StatsOrigin(
    val plays: Map<String, Long> = emptyMap(),
    val listenMs: Long = 0L,
    val connects: Long = 0L
)

/**
 * 统一的听歌 / 互联统计（安卓端与桌面端 JSON 格式一致，通过互联 stats_sync 同步）。
 *
 * 多设备同步规则：
 * - 每台设备只写自己的 origin（originId = 互联 deviceId），每次连接成功属于客户端的一侧 connects +1，
 *   保证一次连接全局只记 1 次；
 * - 收到对端 origins 时按 origin 维度取各字段最大值（播放次数逐 key 取 max），
 *   因此重复同步不会重复累加，离线期间各自新增的数据在连接时会自然相加；
 * - 流转 / 一起听时只由输出端 / 一起听 leader 记录（见 Interconnect.localStatsRecorder），
 *   另一侧不重复记，实现「只产生一份，同步到两台设备」；
 * - 独立模式下两端各自记录自己的播放与时长，同步后两边累加，且同一份数据不会重复记。
 *
 * 非媒体库歌曲：只保留最近播放记录里仍然存在的歌曲统计，避免长期膨胀；媒体库歌曲永久保留。
 */
class ListenStatsStore(context: Context, val localOriginId: String) {

    private val appContext: Context = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    private class MutableOrigin(
        val plays: MutableMap<String, Long> = LinkedHashMap(),
        var listenMs: Long = 0L,
        var connects: Long = 0L
    )

    private val origins = LinkedHashMap<String, MutableOrigin>()
    private var listenDirty = false
    private var lastPersistAt = 0L
    private var cachedMatchVersion = -1
    private var cachedMatches: Map<String, String> = emptyMap()

    /** 数据变化计数，界面读取它触发重组 */
    var revision by mutableStateOf(0)
        private set

    /** 数据变化回调：urgent=true 表示播放次数 / 连接次数变化，尽量立即同步 */
    var onChange: ((Boolean) -> Unit)? = null

    init {
        load()
    }

    /** 在线来源绑定缓存：避免排序 / 清理时对每首歌反复解析 SharedPreferences */
    private fun matchedOnlineId(localKey: String): String? {
        val version = OnlineMatchStore.version
        synchronized(lock) {
            if (cachedMatchVersion != version) {
                cachedMatchVersion = version
                cachedMatches = OnlineMatchStore.all(appContext).mapValues { it.value.id }
            }
            return cachedMatches[localKey]?.takeIf { it.isNotBlank() }
        }
    }

    /** 统计用的歌曲键：在线歌曲或已绑定在线来源的本地歌曲用在线键，跨设备可匹配 */
    fun statKey(song: Song): String {
        val onlineId = song.onlineId?.takeIf { it.isNotBlank() }
        if (onlineId != null) return "online:$onlineId"
        val matched = matchedOnlineId(song.key)
        return if (matched != null) "online:$matched" else song.key
    }

    fun statKeyFromRaw(localKey: String, online: Song?): String {
        val onlineId = online?.onlineId?.takeIf { it.isNotBlank() }
        if (onlineId != null) return "online:$onlineId"
        val matched = matchedOnlineId(localKey)
        return if (matched != null) "online:$matched" else localKey
    }

    fun recordPlay(songKey: String) {
        if (songKey.isBlank()) return
        synchronized(lock) {
            val origin = localOrigin()
            origin.plays[songKey] = (origin.plays[songKey] ?: 0L) + 1L
        }
        persistLocked()
        bump(true)
    }

    fun addListenMs(deltaMs: Long) {
        if (deltaMs <= 0L) return
        synchronized(lock) {
            val origin = localOrigin()
            origin.listenMs += deltaMs
            listenDirty = true
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastPersistAt >= LISTEN_PERSIST_INTERVAL_MS) {
            persistLocked()
            lastPersistAt = now
            bump(false)
        }
    }

    fun incrementConnect() {
        synchronized(lock) {
            localOrigin().connects += 1L
        }
        persistLocked()
        bump(true)
    }

    /** 把内存里尚未落盘的听歌时长写入存储；notify 为 true 时顺带触发一次同步 */
    fun flush(notify: Boolean = true) {
        val hadPending: Boolean
        synchronized(lock) {
            hadPending = listenDirty
            if (!hadPending) return
            listenDirty = false
        }
        persistLocked()
        lastPersistAt = SystemClock.elapsedRealtime()
        if (notify) bump(true) else bump(false)
    }

    fun totalPlayCount(songKey: String): Long = synchronized(lock) {
        originSnapshot().values.sumOf { it.plays[songKey] ?: 0L }
    }

    fun totalListenMs(): Long = synchronized(lock) {
        originSnapshot().values.sumOf { it.listenMs }
    }

    fun totalConnects(): Long = synchronized(lock) {
        originSnapshot().values.sumOf { it.connects }
    }

    fun totalPlays(): Long = synchronized(lock) {
        originSnapshot().values.sumOf { origin -> origin.plays.values.sum() }
    }

    fun trackedSongCount(): Int = synchronized(lock) {
        originSnapshot().values.flatMap { it.plays.keys }.toSet().size
    }

    /** 传给对端的 origins JSON */
    fun exportOriginsJson(): JSONObject = synchronized(lock) {
        val root = JSONObject()
        for ((id, origin) in originSnapshot()) {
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

    /** 合并对端 origins：同一 origin 各字段取最大值，幂等且可累加离线数据 */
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
                        val old = target.plays[key] ?: 0L
                        if (count > old) {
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
            persistLocked()
            bump(false)
        }
        return changed
    }

    /** 清理不在保留集合里的播放次数（媒体库歌曲 + 最近播放记录） */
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
                val keys = origin.plays.keys.filter { it !in keepKeys }
                if (keys.isNotEmpty()) {
                    keys.forEach { origin.plays.remove(it) }
                    changed = true
                }
            }
        }
        if (changed) {
            persistLocked()
            bump(false)
        }
    }

    private fun localOrigin(): MutableOrigin =
        origins.getOrPut(localOriginId) { MutableOrigin() }

    private fun originSnapshot(): Map<String, StatsOrigin> {
        val result = LinkedHashMap<String, StatsOrigin>()
        for ((id, origin) in origins) {
            result[id] = StatsOrigin(
                plays = LinkedHashMap(origin.plays),
                listenMs = origin.listenMs,
                connects = origin.connects
            )
        }
        return result
    }

    private fun bump(urgent: Boolean) {
        onChange?.invoke(urgent)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            revision++
        } else {
            mainHandler.post { revision++ }
        }
    }

    private fun load() {
        val raw = prefs.getString(KEY_DATA, null) ?: return
        runCatching {
            val json = JSONObject(raw)
            val remote = json.optJSONObject("origins") ?: return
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

    private fun persistLocked() {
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
        prefs.edit().putString(KEY_DATA, root.toString()).apply()
    }

    companion object {
        private const val PREF = "listen_stats"
        private const val KEY_DATA = "data"
        private const val LISTEN_PERSIST_INTERVAL_MS = 5000L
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
