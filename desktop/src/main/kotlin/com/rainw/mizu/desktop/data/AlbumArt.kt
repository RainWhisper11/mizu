package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.json.JSONObject
import java.io.File
import java.util.Collections
import kotlin.math.roundToInt

/** 对端本地歌曲的互联缓存文件查询（由 InterconnectManager 注入） */
object InterconnectFileCache {
    var resolver: ((String) -> File?)? = null

    /** 缓存文件接收完成后递增，触发列表 / 队列里的远端歌曲封面重新读取 */
    var version by mutableStateOf(0)

    fun resolve(key: String): File? = resolver?.invoke(key)?.takeIf { it.isFile }
}

/** 专辑封面：从音频标签里取内嵌封面，按歌曲缓存 */
object AlbumArt {

    private const val MAX_CACHE = 48

    /** 内嵌封面常有 3000～4000 像素原图，解码时统一缩到这个边长，避免原图占满内存与显存 */
    private const val MAX_SIZE = 640

    private val cache = Collections.synchronizedMap(
        object : LinkedHashMap<String, ImageBitmap>(MAX_CACHE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean =
                size > MAX_CACHE
        }
    )

    private val missing = Collections.synchronizedSet(HashSet<String>())

    /** 本轮运行里已经尝试过在线封面的歌曲，网络失败也不反复重试 */
    private val onlineTried = Collections.synchronizedSet(HashSet<String>())

    /** 最多两路同时解码，避免列表首次加载时多张 4000 像素原图同时占用大块临时内存 */
    private val decodePermits = Semaphore(2)

    fun cached(song: Song): ImageBitmap? = cache[song.key]

    suspend fun load(song: Song): ImageBitmap? = withContext(Dispatchers.IO) {
        // 对端本地歌曲刚切歌时 filePath 还是空的：此时是“源还没准备好”，返回 null 但不写 missing，
        // 等缓存文件就绪、current 带上真实 filePath 或 InterconnectFileCache 命中后还会重新读取内嵌封面
        if (!song.isOnline && song.filePath.isBlank() && song.ownerId == null) return@withContext null
        cache[song.key]?.let { return@withContext it }
        decodePermits.withPermit {
            cache[song.key]?.let { return@withPermit it }
            var bitmap: ImageBitmap? = null
            if (song.isOnline) {
                // 网络歌曲优先使用同步时带来的封面地址；缺地址时从匹配记录 / remoteJson 兜底
                val url = song.artworkUrl.orEmpty().ifBlank {
                    OnlineMatchStore.get(song.key)?.artworkUrl.orEmpty()
                }.ifBlank {
                    runCatching {
                        JSONObject(song.remoteJson.orEmpty()).optString("artwork")
                    }.getOrDefault("")
                }
                if (url.isNotBlank()) {
                    val remoteBytes = loadRemoteCover(url)
                    if (remoteBytes != null) bitmap = decode(remoteBytes)
                }
            } else {
                // 对端本地歌曲：current 以外的队列行没有 filePath，但缓存文件可能已经预取完成
                val localFile = song.file.takeIf { it.isFile }
                    ?: song.ownerId?.let { InterconnectFileCache.resolve(song.key) }
                val localBytes = localFile?.let { file ->
                    runCatching { TagReader.read(file)?.artwork }.getOrNull()
                }
                bitmap = localBytes?.let { decode(it) }
                // 没有可读的本地文件（对端歌曲音频还没缓存）或文件里没有内嵌封面时，
                // 与常规列表一样按网易云匹配结果主动下载封面（带磁盘缓存）
                if (bitmap == null && song.key !in missing) {
                    var url = OnlineMatchStore.get(song.key)?.artworkUrl.orEmpty()
                    // 还没匹配过才搜索；已经匹配过（封面缓存被淘汰）直接按记录的地址重新下载
                    if (url.isBlank() && onlineTried.add(song.key)) {
                        url = runCatching { OnlineMatcher.match(song)?.artworkUrl }.getOrNull().orEmpty()
                    }
                    if (url.isNotBlank()) {
                        val remoteBytes = loadRemoteCover(url)
                        if (remoteBytes != null) bitmap = decode(remoteBytes)
                    }
                }
            }
            if (bitmap == null) {
                // 在线歌曲没有封面地址且没有 remoteJson 才确定无封面；有地址但下载失败下次仍可重试
                if (!song.isOnline || (song.artworkUrl.isNullOrBlank() && song.remoteJson.isNullOrBlank())) {
                    missing += song.key
                }
            } else {
                // 匹配成功或后来拿到了带内嵌封面的缓存文件：解除失败标记，下次直接命中缓存
                missing -= song.key
                cache[song.key] = bitmap
            }
            bitmap
        }
    }

    /** 已经生成过的 SMTC 封面文件（同一首歌再次播放时可直接随元数据一起提交，避免多一次 Update） */
    fun existingSmtcCoverFile(song: Song): File? {
        val file = File(File(AppPaths.dataDir, "art"), "smtc_" + md5Hex(song.key))
        return file.takeIf { it.length() > 0L }
    }

    /**
     * 系统媒体控制（SMTC）用的封面文件：复用 [load] 的封面解析与内存缓存，把封面重编码成 JPEG 落到
     * `art/smtc_<key>.jpg` 供 WinRT 按文件 URI 读取；没有封面时返回 null。
     * 每次解析到封面都会覆盖写入，保证封面更换后系统浮层能拿到最新图片。
     */
    suspend fun smtcCoverFile(song: Song): File? = withContext(Dispatchers.IO) {
        val bitmap = load(song) ?: return@withContext null
        val dir = File(AppPaths.dataDir, "art")
        val file = File(dir, "smtc_" + md5Hex(song.key))
        val bytes = runCatching {
            val image = Image.makeFromBitmap(bitmap.asSkiaBitmap())
            try {
                image.encodeToData(EncodedImageFormat.JPEG, 88)?.bytes
            } finally {
                image.close()
            }
        }.getOrNull()
        if (bytes == null || bytes.isEmpty()) return@withContext null
        runCatching {
            dir.mkdirs()
            file.writeBytes(bytes)
        }.getOrNull()
        file.takeIf { it.length() > 0L }
    }

    /** 远程封面：先读磁盘缓存，没有就下载后落盘；超过 600 张清理最旧的一半 */
    private fun loadRemoteCover(url: String): ByteArray? {
        val dir = File(AppPaths.dataDir, "art")
        val file = File(dir, md5Hex(url))
        if (file.length() > 0L) {
            runCatching { file.readBytes() }.getOrNull()?.let { return it }
        }
        val bytes = NeteaseOnline.downloadBytes(url) ?: return null
        runCatching {
            dir.mkdirs()
            file.writeBytes(bytes)
            val files = dir.listFiles() ?: return@runCatching
            if (files.size > 600) {
                files.sortedBy { it.lastModified() }
                    .take(files.size / 2)
                    .forEach { it.delete() }
            }
        }
        return bytes
    }

    private fun decode(bytes: ByteArray): ImageBitmap? = runCatching {
        val source = Image.makeFromEncoded(bytes)
        try {
            val width = source.width
            val height = source.height
            if (width <= 0 || height <= 0) return@runCatching null
            val scale = minOf(1f, MAX_SIZE.toFloat() / maxOf(width, height))
            val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
            val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
            val surface = Surface.makeRasterN32Premul(targetWidth, targetHeight)
            val paint = Paint()
            try {
                surface.canvas.drawImageRect(
                    source,
                    Rect.makeWH(width.toFloat(), height.toFloat()),
                    Rect.makeWH(targetWidth.toFloat(), targetHeight.toFloat()),
                    SamplingMode.LINEAR,
                    paint,
                    true
                )
                surface.makeImageSnapshot().toComposeImageBitmap()
            } finally {
                paint.close()
                surface.close()
            }
        } finally {
            source.close()
        }
    }.getOrNull()
}
