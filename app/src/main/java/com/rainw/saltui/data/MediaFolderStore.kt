package com.rainw.saltui.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * 临时媒体文件夹白名单：只读取这些目录（含子目录）里的音频文件。
 */
object MediaFolderStore {

    private const val PREFS = "saltui_media_folders"
    private const val KEY = "folders"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun folders(context: Context): List<String> {
        val raw = prefs(context).getString(KEY, "") ?: ""
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun add(context: Context, uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        val list = folders(context).toMutableList()
        val value = uri.toString()
        if (list.none { it == value }) {
            list += value
            prefs(context).edit().putString(KEY, list.joinToString("\n")).apply()
        }
    }

    fun remove(context: Context, uri: String) {
        val list = folders(context).filter { it != uri }
        prefs(context).edit().putString(KEY, list.joinToString("\n")).apply()
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                Uri.parse(uri),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun displayName(uri: String): String {
        val documentId = runCatching {
            DocumentsContract.getTreeDocumentId(Uri.parse(uri))
        }.getOrNull() ?: return uri
        val path = documentId.substringAfter(':', documentId)
        if (path.isBlank()) return "存储根目录"
        return path.substringAfterLast('/')
    }

    /** 下载目标：媒体库里的某个目录（含子目录），用 SAF 文档 Uri 写入；tree 为 null 表示默认目录 */
    data class DownloadTarget(
        val label: String,
        val tree: Uri?,
        val documentId: String
    )

    /**
     * 列出可下载的目录：每个媒体文件夹的根目录 + 它下面的子目录。
     * 一个文件夹都没配时，自动建好默认目录并返回它，保证联网下载始终有地方放。
     */
    fun downloadTargets(context: Context): List<DownloadTarget> {
        val result = ArrayList<DownloadTarget>()
        for (folder in folders(context)) {
            val tree = runCatching { Uri.parse(folder) }.getOrNull() ?: continue
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
                ?: continue
            val rootDir = MediaLibrary.resolveTreeDir(rootId) ?: continue
            val rootName = displayName(folder)
            result += DownloadTarget(rootName, tree, rootId)
            collectSubDirs(rootDir, "", 0) { relative ->
                result += DownloadTarget("$rootName/$relative", tree, "$rootId/$relative")
            }
        }
        if (result.isEmpty() && DefaultMusicFolder.ensure(context)) {
            result += DownloadTarget(DefaultMusicFolder.NAME, null, "")
        }
        return result
    }

    private fun collectSubDirs(
        dir: File,
        relative: String,
        depth: Int,
        onDir: (String) -> Unit
    ) {
        if (depth > 5) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (!child.isDirectory || child.name.startsWith(".")) continue
            val childRelative = if (relative.isEmpty()) child.name else "$relative/${child.name}"
            onDir(childRelative)
            collectSubDirs(child, childRelative, depth + 1, onDir)
        }
    }

    /**
     * 把文件系统路径还原成白名单树下的文档 Uri，供删除文件使用
     * （共享存储里别的应用创建的文件只能通过 SAF 删）。
     * 路径不在任何白名单目录下时返回 null。
     */
    fun documentUriFor(context: Context, path: String): Uri? {
        for (folder in folders(context)) {
            val tree = runCatching { Uri.parse(folder) }.getOrNull() ?: continue
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()
                ?: continue
            val rootDir = MediaLibrary.resolveTreeDir(rootId) ?: continue
            val rootPath = rootDir.absolutePath.trimEnd('/')
            if (!path.startsWith("$rootPath/")) continue
            val relative = path.substring(rootPath.length + 1)
            return runCatching {
                DocumentsContract.buildDocumentUriUsingTree(tree, "$rootId/$relative")
            }.getOrNull()
        }
        return null
    }

    /** 把刚建好的文档 Uri 还原成文件系统路径，供媒体扫描使用 */
    fun filePathOf(document: Uri): String? {
        val id = runCatching { DocumentsContract.getDocumentId(document) }.getOrNull() ?: return null
        return MediaLibrary.resolveTreeDir(id)?.absolutePath
    }

    /** 在指定目录下新建文件，返回可写入的 Uri；失败返回 null */
    fun createDocument(context: Context, target: DownloadTarget, mime: String, fileName: String): Uri? {
        val tree = target.tree ?: return DefaultMusicFolder.createDocument(context, mime, fileName)
        return runCatching {
            // 旧版本只申请了读权限：这里补一次写权限（拿不到就算了，下面会给出失败提示）
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, target.documentId)
            DocumentsContract.createDocument(context.contentResolver, parent, mime, fileName)
        }.getOrNull()
    }
}
