package com.rainw.saltui.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/**
 * 默认音乐目录：`/sdcard/Music/wymusic`。
 * 放在系统的 Music 目录下，App 才有权限通过 MediaStore 自动创建并写入；
 * 根目录下的自定义目录（如 /sdcard/wymusic）系统不允许 App 创建。
 */
object DefaultMusicFolder {

    const val NAME = "wymusic"

    /** MediaStore 的相对路径，末尾不带斜杠 */
    const val RELATIVE_PATH = "Music/$NAME"

    private const val PLACEHOLDER_NAME = "wymusic_placeholder.mp3"

    fun dir(): File = File(File(Environment.getExternalStorageDirectory(), "Music"), NAME)

    fun exists(): Boolean = dir().isDirectory

    /** 目录不存在就建一个空目录；返回是否可用 */
    fun ensure(context: Context): Boolean {
        if (exists()) return true
        val resolver = context.contentResolver
        val uri = runCatching {
            resolver.insert(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, PLACEHOLDER_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                }
            )
        }.getOrNull() ?: return exists()
        runCatching { resolver.delete(uri, null, null) }
        return exists()
    }

    /** 在默认目录里建一个待写入的文件；失败返回 null */
    fun createDocument(context: Context, mime: String, fileName: String): Uri? = runCatching {
        context.contentResolver.insert(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
                // 写完再置为 0，避免半成品被其它应用/媒体库看到
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
        )
    }.getOrNull()

    /** 写入完成后结束 pending 状态，让媒体库收录 */
    fun finishWriting(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.update(
                uri,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null
            )
        }
    }
}
