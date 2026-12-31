package com.rainw.saltui.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 持久化的播放队列：顺序、当前歌曲、播放模式与随机前的原始队列 */
data class SavedQueue(
    val queue: List<Song>,
    val currentKey: String?,
    val playMode: PlayMode,
    val baseQueue: List<Song>?
)

/**
 * 记录最后播放的歌曲与进度，进程被杀后重新打开可恢复（暂停状态）。
 * 播放队列另外存成 JSON 文件长期保存，和歌单一样升级软件后依然保留。
 */
object PlaybackStore {

    private const val PREF = "playback"
    private const val KEY_SONG = "song_key"
    private const val KEY_POSITION = "position"

    private const val QUEUE_FILE = "playback_queue.json"
    private const val QUEUE_VERSION = 1

    private fun prefs(context: Context) = context.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun queueFile(context: Context): File = File(context.filesDir, QUEUE_FILE)

    fun save(context: Context, songKey: String?, positionMs: Long) {
        prefs(context).edit()
            .putString(KEY_SONG, songKey)
            .putLong(KEY_POSITION, positionMs)
            .apply()
    }

    fun songKey(context: Context): String? = prefs(context).getString(KEY_SONG, null)

    fun position(context: Context): Long = prefs(context).getLong(KEY_POSITION, 0L)

    /** 保存播放队列；队列为空也写文件，用来区分「用户清空了播放」和「旧版本没有队列存档」 */
    @Synchronized
    fun saveQueue(
        context: Context,
        queue: List<Song>,
        currentKey: String?,
        playMode: PlayMode,
        baseQueue: List<Song>?
    ) {
        runCatching {
            val root = JSONObject()
                .put("version", QUEUE_VERSION)
                .put("currentKey", currentKey ?: JSONObject.NULL)
                .put("playMode", playMode.name)
                .put("queue", songArray(queue))
                .put("baseQueue", baseQueue?.let { songArray(it) } ?: JSONObject.NULL)
            val target = queueFile(context)
            val tmp = File(target.parentFile, "$QUEUE_FILE.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    /** 读取队列存档；文件不存在或损坏返回 null，文件存在但队列为空返回空队列 */
    @Synchronized
    fun loadQueue(context: Context): SavedQueue? {
        val file = queueFile(context)
        if (!file.exists()) return null
        return runCatching {
            val root = JSONObject(file.readText())
            if (root.optInt("version") != QUEUE_VERSION) return null
            val queue = readSongs(root.optJSONArray("queue"))
            val base = if (root.isNull("baseQueue")) {
                null
            } else {
                readSongs(root.optJSONArray("baseQueue"))
            }
            val mode = runCatching {
                PlayMode.valueOf(root.optString("playMode"))
            }.getOrDefault(PlayMode.ListRepeat)
            val currentKey = if (root.isNull("currentKey")) {
                null
            } else {
                root.optString("currentKey").takeIf { it.isNotBlank() }
            }
            SavedQueue(queue, currentKey, mode, base)
        }.getOrNull()
    }

    private fun songArray(songs: List<Song>): JSONArray {
        val array = JSONArray()
        songs.forEach { array.put(songToJson(it)) }
        return array
    }

    private fun readSongs(array: JSONArray?): List<Song> {
        if (array == null) return emptyList()
        val list = ArrayList<Song>(array.length())
        for (i in 0 until array.length()) {
            songFromJson(array.optJSONObject(i))?.let { list += it }
        }
        return list
    }

    /** 队列里的歌曲完整落盘：本地歌曲与联网歌曲（含 remoteJson）都能原样恢复 */
    private fun songToJson(song: Song): JSONObject = JSONObject()
        .put("key", song.key)
        .put("id", song.id)
        .put("title", song.title)
        .put("artist", song.artist)
        .put("album", song.album)
        .put("durationMs", song.durationMs)
        .put("uri", song.uri)
        .put("lrcUri", song.lrcUri ?: JSONObject.NULL)
        .put("formatInfo", song.formatInfo)
        .put("addedAtMs", song.addedAtMs)
        .put("onlineId", song.onlineId ?: JSONObject.NULL)
        .put("artworkUrl", song.artworkUrl ?: JSONObject.NULL)
        .put("remoteJson", song.remoteJson ?: JSONObject.NULL)
        .put("keyOverride", song.keyOverride ?: JSONObject.NULL)
        .put("ownerId", song.ownerId ?: JSONObject.NULL)

    private fun songFromJson(item: JSONObject?): Song? {
        if (item == null) return null
        fun nullableString(name: String): String? =
            if (item.isNull(name)) null else item.optString(name).takeIf { it.isNotEmpty() }

        val storedKey = item.optString("key").takeIf { it.isNotBlank() }
        val song = Song(
            id = item.optLong("id"),
            title = item.optString("title").ifBlank { "未知曲目" },
            artist = item.optString("artist").ifBlank { "未知艺术家" },
            album = item.optString("album"),
            durationMs = item.optLong("durationMs"),
            uri = item.optString("uri"),
            lrcUri = nullableString("lrcUri"),
            formatInfo = item.optString("formatInfo"),
            addedAtMs = item.optLong("addedAtMs"),
            onlineId = nullableString("onlineId"),
            artworkUrl = nullableString("artworkUrl"),
            remoteJson = nullableString("remoteJson"),
            keyOverride = nullableString("keyOverride"),
            ownerId = nullableString("ownerId")
        )
        // 保证恢复后的 key 与保存时完全一致，避免本地绑定 / 歌单关联失效
        return if (storedKey != null && storedKey != song.key) {
            song.copy(keyOverride = storedKey)
        } else {
            song
        }
    }
}
