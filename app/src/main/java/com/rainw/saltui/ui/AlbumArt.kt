package com.rainw.saltui.ui

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.moriafly.salt.ui.SaltTheme
import com.rainw.saltui.data.InterconnectFileCache
import com.rainw.saltui.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object ArtCache {

    private val cache = object : LruCache<String, ImageBitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            value.width * value.height * 4
    }

    private fun keyOf(song: Song, sizePx: Int) = "${song.key}@$sizePx"

    fun peek(song: Song, sizePx: Int): ImageBitmap? = cache.get(keyOf(song, sizePx))

    fun load(context: Context, song: Song, sizePx: Int): ImageBitmap? {
        val key = keyOf(song, sizePx)
        cache.get(key)?.let { return it }
        val bitmap = decode(context, song, sizePx) ?: return null
        val image = bitmap.asImageBitmap()
        cache.put(key, image)
        return image
    }

    /** 加载任意远程图片（评论头像等），与封面共用磁盘缓存 */
    fun loadImage(context: Context, url: String, sizePx: Int): ImageBitmap? {
        if (url.isBlank()) return null
        val key = "img:$url@$sizePx"
        cache.get(key)?.let { return it }
        val bitmap = loadFromUrl(context, url, sizePx) ?: return null
        val image = bitmap.asImageBitmap()
        cache.put(key, image)
        return image
    }

    private fun decode(context: Context, song: Song, sizePx: Int): Bitmap? {
        // 联网歌曲：封面是远程地址，先查磁盘缓存再下载，冷启动不用每次重下
        song.artworkUrl?.let { url ->
            if (url.isNotBlank()) return loadFromUrl(context, url, sizePx)
        }
        // 来自其他设备的本地歌曲：文件还没落到本机时 URI 为空，封面要去互联缓存里找
        if (song.ownerId != null) {
            val cached = InterconnectFileCache.resolve(song.key)
            val uri = when {
                cached != null && cached.isFile -> Uri.fromFile(cached)
                song.uri.isNotEmpty() -> Uri.parse(song.uri)
                else -> null
            }
            if (uri != null) {
                return runCatching {
                    val retriever = MediaMetadataRetriever()
                    try {
                        retriever.setDataSource(context, uri)
                        retriever.embeddedPicture?.let { decodeScaled(it, sizePx) }
                    } finally {
                        runCatching { retriever.release() }
                    }
                }.getOrNull()
            }
        }
        if (song.uri.isNotEmpty()) {
            return runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, Uri.parse(song.uri))
                    retriever.embeddedPicture?.let { decodeScaled(it, sizePx) }
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
        }
        return runCatching {
            context.contentResolver.loadThumbnail(
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id),
                Size(sizePx, sizePx),
                null
            )
        }.getOrNull()
    }

    private fun loadFromUrl(context: Context, url: String, target: Int): Bitmap? {
        val bytes = coverBytes(context, url) ?: return null
        return decodeScaled(bytes, target)
    }

    /** 封面原始字节：优先读磁盘缓存，没有就下载后落盘 */
    private fun coverBytes(context: Context, url: String): ByteArray? {
        val dir = File(context.cacheDir, "art")
        val file = File(dir, url.hashCode().toString())
        if (file.length() > 0L) {
            runCatching { file.readBytes() }.getOrNull()?.let { return it }
        }
        val bytes = download(url) ?: return null
        runCatching {
            dir.mkdirs()
            file.writeBytes(bytes)
            // 磁盘缓存简单限个量：超过 600 张就删掉最旧的一半
            val files = dir.listFiles() ?: return@runCatching
            if (files.size > 600) {
                files.sortedBy { it.lastModified() }
                    .take(files.size / 2)
                    .forEach { it.delete() }
            }
        }
        return bytes
    }

    private fun download(url: String): ByteArray? = runCatching {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }.getOrNull()

    private fun decodeScaled(bytes: ByteArray, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxDimension = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDimension / sample > target * 2 && sample < 16) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val currentMax = maxOf(bitmap.width, bitmap.height)
        if (currentMax <= target) return bitmap
        val scale = target.toFloat() / currentMax
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, width, height, true)
    }
}

@Composable
fun rememberAlbumArt(song: Song, sizePx: Int = 256): ImageBitmap? {
    val context = LocalContext.current
    // 对端本地歌曲在缓存文件传输完成后递增版本号，触发重新读取内嵌封面
    val cacheVersion = if (song.ownerId != null) InterconnectFileCache.version else 0
    val art by produceState<ImageBitmap?>(
        initialValue = ArtCache.peek(song, sizePx),
        key1 = "${song.key}@$sizePx",
        key2 = cacheVersion
    ) {
        // 换歌时必须重新读取，不能因为旧封面非空就跳过
        value = withContext(Dispatchers.IO) { ArtCache.load(context, song, sizePx) }
    }
    return art
}

@Composable
fun rememberUrlImage(url: String, sizePx: Int = 96): ImageBitmap? {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(
        initialValue = null,
        key1 = url,
        key2 = sizePx
    ) {
        value = if (url.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { ArtCache.loadImage(context, url, sizePx) }
        }
    }
    return image
}

@Composable
fun AlbumArtImage(
    art: ImageBitmap?,
    modifier: Modifier = Modifier
) {
    if (art != null) {
        Image(
            bitmap = art,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.Medium,
            modifier = modifier
        )
    } else {
        // 无封面占位：淡灰底 + 稍深一点的灰色音符，不再用高亮渐变
        val light = SaltTheme.colors.background.luminance() > 0.5f
        val placeholderBg = if (light) Color(0xFFEDEDED) else Color(0xFF2C2C2C)
        val placeholderFg = if (light) Color(0xFFBDBDBD) else Color(0xFF4A4A4A)
        Box(
            modifier = modifier.background(placeholderBg),
            contentAlignment = Alignment.Center
        ) {
            GlyphIcon(
                glyph = Glyph.Note,
                color = placeholderFg,
                modifier = Modifier.fillMaxSize(0.56f)
            )
        }
    }
}

@Composable
fun AlbumCover(
    art: ImageBitmap?,
    size: Dp = 46.dp,
    corner: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
    ) {
        AlbumArtImage(art = art, modifier = Modifier.size(size))
    }
}
