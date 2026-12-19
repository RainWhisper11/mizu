package com.rainw.saltui.data

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.util.Locale

data class Song(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val uri: String = "",
    val lrcUri: String? = null,
    val formatInfo: String = "",
    /** 文件日期（毫秒），用于「添加日期」排序 */
    val addedAtMs: Long = 0L,
    /** 联网歌曲的插件 id（如 kw|1090336），本地歌曲为 null */
    val onlineId: String? = null,
    /** 联网歌曲的封面地址 */
    val artworkUrl: String? = null,
    /** 联网歌曲的插件原始条目，取链 / 取词时原样传回 */
    val remoteJson: String? = null,
    /** 互联同步时沿用的原设备歌曲 key（为空时按本机规则计算） */
    val keyOverride: String? = null,
    /** 互联快照里本地文件所属设备 id；本机原始歌曲为空，来自其他设备的本地歌曲为该设备 id */
    val ownerId: String? = null
) {
    val key: String
        get() = keyOverride ?: when {
            onlineId != null -> "online:$onlineId"
            uri.isNotEmpty() -> uri
            else -> "ms:$id"
        }
}

object MediaLibrary {

    private const val TAG = "SaltUIScan"

    private val AUDIO_EXTENSIONS = setOf(
        "mp3", "flac", "m4a", "mp4", "m4b", "aac", "ogg", "opus",
        "wav", "ape", "wma", "aiff", "aif", "dsf", "dff", "mka"
    )

    /** 读媒体库；目录名不为空时只取该目录（含其子目录）里的音频 */
    fun loadSongs(context: Context, relativeDir: String? = null): List<Song> {
        val songs = ArrayList<Song>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.DATE_MODIFIED
        )
        val selection = if (relativeDir.isNullOrBlank()) {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        } else {
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        }
        val selectionArgs = if (relativeDir.isNullOrBlank()) {
            null
        } else {
            arrayOf("$relativeDir/%")
        }
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)

            while (cursor.moveToNext()) {
                val artist = cursor.getString(artistColumn)
                val mime = cursor.getString(mimeColumn) ?: ""
                songs += Song(
                    id = cursor.getLong(idColumn),
                    title = cursor.getString(titleColumn) ?: "未知曲目",
                    artist = if (artist.isNullOrBlank() || artist == "<unknown>") {
                        "未知艺术家"
                    } else {
                        artist
                    },
                    album = cursor.getString(albumColumn) ?: "",
                    durationMs = cursor.getLong(durationColumn),
                    formatInfo = formatAudioInfo(codecOf("", mime), 0, 0),
                    // DATE_MODIFIED 单位是秒
                    addedAtMs = cursor.getLong(dateColumn) * 1000L
                )
            }
        }
        return songs
    }

    /** 判断已保存的白名单目录是否仍可访问（被重命名、删除或授权丢失时返回 false）。 */
    fun canReadTree(tree: Uri): Boolean {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
            ?: return false
        return resolveTreeDir(docId)?.isDirectory == true
    }

    /** 把 SAF 树根文档 id 映射为文件系统目录：primary:RainW/Music_Lib → /storage/emulated/0/RainW/Music_Lib */
    internal fun resolveTreeDir(docId: String): File? {
        val volume = docId.substringBefore(':', "")
        if (volume.isEmpty()) return null
        val relative = docId.substringAfter(':', "")
        val root = if (volume.equals("primary", true) || volume.equals("home", true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage/$volume")
        }
        return if (relative.isBlank()) root else File(root, relative)
    }

    fun loadFolderSongs(context: Context, trees: List<Uri>): List<Song> {
        val songs = ArrayList<Song>()
        for (tree in trees) {
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: continue
            val dir = resolveTreeDir(rootId) ?: continue
            runCatching { scanDirectory(context, tree, rootId, dir, 0, songs) }
                .onFailure { Log.w(TAG, "扫描失败 $rootId", it) }
        }
        return songs
            .distinctBy { it.uri }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
    }

    /**
     * 枚举目录。部分 ROM 的 SAF 子项查询会返回空游标（实测该机 ExternalStorageProvider 即如此），
     * 所以改用文件系统直读；SAF 只用于生成 .lrc 的文档 Uri（文本文件无法按路径读取）。
     */
    private fun scanDirectory(
        context: Context,
        tree: Uri,
        dirDocId: String,
        dir: File,
        depth: Int,
        out: MutableList<Song>
    ) {
        if (depth > 12) return
        val entries = dir.listFiles() ?: return
        val audioFiles = ArrayList<File>()
        val lyricFiles = HashMap<String, String>() // 基础名 to 歌词文件名

        for (entry in entries) {
            if (entry.isDirectory) continue
            val extension = entry.name.substringAfterLast('.', "").lowercase(Locale.US)
            when {
                extension == "lrc" -> {
                    lyricFiles[entry.name.substringBeforeLast('.').lowercase(Locale.US)] = entry.name
                }

                extension in AUDIO_EXTENSIONS -> {
                    audioFiles += entry
                }
            }
        }

        for (file in audioFiles) {
            val tags = runCatching { TagReader.read(context, Uri.fromFile(file)) }.getOrNull()
            val baseName = file.name.substringBeforeLast('.')
            val lrcUri = lyricFiles[baseName.lowercase(Locale.US)]?.let { lrcName ->
                runCatching {
                    DocumentsContract.buildDocumentUriUsingTree(tree, "$dirDocId/$lrcName")
                }.getOrNull()
            }
            val formatInfo = formatAudioInfo(
                codecOf(file.name, ""),
                tags?.sampleRate ?: 0,
                tags?.bitrate ?: 0
            )
            out += Song(
                id = file.absolutePath.hashCode().toLong(),
                title = tags?.title ?: baseName.ifBlank { "未知曲目" },
                artist = tags?.artist ?: "未知艺术家",
                album = tags?.album ?: "",
                durationMs = tags?.durationMs ?: 0L,
                uri = Uri.fromFile(file).toString(),
                lrcUri = lrcUri?.toString(),
                formatInfo = formatInfo,
                addedAtMs = file.lastModified()
            )
        }

        for (entry in entries) {
            if (!entry.isDirectory) continue
            scanDirectory(context, tree, "$dirDocId/${entry.name}", entry, depth + 1, out)
        }
    }

    private fun codecOf(name: String, mime: String): String {
        val extension = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (extension) {
            "mp3" -> "MP3"
            "flac" -> "FLAC"
            "m4a", "mp4", "m4b" -> "M4A"
            "aac" -> "AAC"
            "ogg" -> "OGG"
            "opus" -> "OPUS"
            "wav" -> "WAV"
            "ape" -> "APE"
            "wma" -> "WMA"
            "aiff", "aif" -> "AIFF"
            "dsf", "dff" -> "DSD"
            "mka" -> "MKA"
            else -> when (mime) {
                "audio/mpeg" -> "MP3"
                "audio/flac", "audio/x-flac" -> "FLAC"
                "audio/mp4", "audio/m4a" -> "M4A"
                "audio/aac" -> "AAC"
                "audio/ogg" -> "OGG"
                "audio/wav", "audio/x-wav" -> "WAV"
                else -> ""
            }
        }
    }

    private fun formatAudioInfo(codec: String, sampleRate: Int, bitrate: Int): String {
        val parts = ArrayList<String>()
        if (codec.isNotEmpty()) parts += codec
        if (sampleRate > 0) {
            parts += String.format(Locale.US, "%.1f kHz", sampleRate / 1000f)
        }
        if (bitrate > 0) {
            parts += "${bitrate / 1000} kbps"
        }
        return parts.joinToString("   ")
    }
}

fun formatDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}
