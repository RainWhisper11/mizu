package com.rainw.saltui.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Gitee 上查到的一次发行版信息 */
data class UpdateInfo(
    /** 原始 tag，例如 v0.2 */
    val tagName: String,
    /** 去掉前缀 v 的版本号，用于比较 */
    val version: String,
    /** 发行版对应的提交短哈希 */
    val commitShort: String,
    /** Gitee 上填写的发行版说明 */
    val body: String,
    /** 发行版发布时间（ISO 8601 带时区） */
    val publishedAt: String,
    val apkUrl: String,
    val apkName: String
)

/**
 * 联网检查更新：
 * 1. 拉取 Gitee 发行版列表，取版本号最大的一个（跳过预发布、没有 apk 附件的）
 * 2. 与当前安装包的 versionName 比较，只有更新才提示
 * 3. 下载 apk 到应用的外部私有目录，完成后拉起系统安装器
 * 下载跑在独立作用域里，弹窗关掉也不会中断。
 */
class UpdateManager(private val context: Context) {

    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** 自动检查更新开关，默认打开，改动立即落盘 */
    var autoCheck by mutableStateOf(prefs.getBoolean(KEY_AUTO_CHECK, true))
        private set

    fun updateAutoCheck(value: Boolean) {
        autoCheck = value
        prefs.edit().putBoolean(KEY_AUTO_CHECK, value).apply()
    }

    /** 待提示的版本；null 表示还没有查到 */
    var latest by mutableStateOf<UpdateInfo?>(null)
        private set

    var dialogVisible by mutableStateOf(false)

    /** 下载进度 0..100；-1 表示尚未开始 */
    var progress by mutableStateOf(-1)
        private set

    var downloading by mutableStateOf(false)
        private set

    var checking by mutableStateOf(false)
        private set

    /** 一次性提示文案，界面弹完 Toast 后清空 */
    var toast by mutableStateOf<String?>(null)

    val currentVersion: String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty().ifBlank { "0" }

    /** 等待用户授予「安装未知应用」权限后再安装的文件 */
    private var pendingInstall: File? = null

    /** 检查更新；manual 为 true 时没有新版本也会给出提示 */
    fun check(manual: Boolean) {
        if (checking) return
        checking = true
        scope.launch {
            // 网络请求必须切到 IO 线程，主线程发请求会被系统直接抛 NetworkOnMainThreadException
            val info = runCatching { withContext(Dispatchers.IO) { fetchLatest() } }.getOrNull()
            checking = false
            if (info == null) {
                if (manual) toast = "检查更新失败，请检查网络"
                return@launch
            }
            if (compareVersion(info.version, currentVersion) > 0) {
                latest = info
                dialogVisible = true
            } else if (manual) {
                toast = "已是最新版本 $currentVersion"
            }
        }
    }

    /** 功能调试用：不比较版本，直接把最新发行版弹出来 */
    fun showLatestAnyway() {
        if (checking) return
        checking = true
        scope.launch {
            val info = runCatching { withContext(Dispatchers.IO) { fetchLatest() } }.getOrNull()
            checking = false
            if (info == null) {
                toast = "获取发行版失败，请检查网络"
                return@launch
            }
            latest = info
            dialogVisible = true
        }
    }

    /** 开始下载；途中关掉弹窗也会继续下载并安装 */
    fun download() {
        val info = latest ?: return
        if (downloading) return
        downloading = true
        progress = 0
        scope.launch {
            val file = runCatching { downloadApk(info) }.getOrNull()
            downloading = false
            if (file == null) {
                progress = -1
                toast = "更新包下载失败，请稍后重试"
                return@launch
            }
            progress = 100
            install(file)
        }
    }

    /** 用户从系统设置授权返回后重试安装 */
    fun retryPendingInstall() {
        val file = pendingInstall ?: return
        if (!context.packageManager.canRequestPackageInstalls()) return
        pendingInstall = null
        startInstaller(file)
    }

    private fun install(file: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            pendingInstall = file
            toast = "请允许安装未知来源应用，返回后自动安装"
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
                .onFailure { toast = "无法打开安装权限设置" }
            return
        }
        startInstaller(file)
    }

    private fun startInstaller(file: File) {
        if (!file.exists()) {
            toast = "更新包已不存在，请重新下载"
            return
        }
        runCatching {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure { toast = "无法启动安装器：${it.message.orEmpty()}" }
    }

    /** 下载到外部私有目录，FileProvider 只暴露这一个子目录 */
    private suspend fun downloadApk(info: UpdateInfo): File = withContext(Dispatchers.IO) {
        val dir = File(context.getExternalFilesDir(null), UPDATE_DIR)
        dir.mkdirs()
        // 清掉上一版的残留
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, info.apkName.ifBlank { "saltui-update.apk" })
        val connection = (URL(info.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SaltUI")
        }
        try {
            val code = connection.responseCode
            if (code >= 400) throw IOException("下载失败：HTTP $code")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var last = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        if (total > 0) {
                            val percent = (written * 100 / total).toInt().coerceIn(0, 100)
                            if (percent != last) {
                                last = percent
                                scope.launch { progress = percent }
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (target.length() <= 0L) throw IOException("下载内容为空")
        target
    }

    /** 拉取发行版列表，挑出可用的最新版本 */
    private fun fetchLatest(): UpdateInfo? {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "SaltUI")
            setRequestProperty("Accept", "application/json")
        }
        val text = try {
            if (connection.responseCode >= 400) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val array = JSONArray(text)
        var best: UpdateInfo? = null
        for (i in 0 until array.length()) {
            val release = array.optJSONObject(i) ?: continue
            if (release.optBoolean("prerelease")) continue
            val tag = release.optString("tag_name").trim()
            if (tag.isEmpty()) continue
            val assets = release.optJSONArray("assets") ?: continue
            var apkUrl: String? = null
            var apkName: String? = null
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                apkUrl = asset.optString("browser_download_url")
                apkName = name
                break
            }
            if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) continue
            val version = normalizeVersion(tag)
            if (best == null || compareVersion(version, best.version) > 0) {
                best = UpdateInfo(
                    tagName = tag,
                    version = version,
                    commitShort = release.optString("target_commitish").take(7),
                    body = release.optString("body").trim(),
                    publishedAt = release.optString("published_at").trim()
                        .ifBlank { release.optString("created_at").trim() },
                    apkUrl = apkUrl,
                    apkName = apkName
                )
            }
        }
        return best
    }

    private fun normalizeVersion(tag: String): String =
        tag.trim().removePrefix("v").removePrefix("V")

    /** 逐段比较版本号，缺位按 0 处理 */
    private fun compareVersion(a: String, b: String): Int {
        val left = versionParts(a)
        val right = versionParts(b)
        val size = maxOf(left.size, right.size)
        for (i in 0 until size) {
            val l = left.getOrElse(i) { 0 }
            val r = right.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    private fun versionParts(version: String): List<Int> =
        version.split('.', '-', '_').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }

    private companion object {
        const val KEY_AUTO_CHECK = "auto_check"
        const val UPDATE_DIR = "update"
        const val API_URL =
            "https://gitee.com/api/v5/repos/rainwhisper11/mizu/releases?page=1&per_page=20&direction=desc"
    }
}

@Composable
fun rememberUpdateManager(): UpdateManager {
    val context = LocalContext.current
    return remember { UpdateManager(context.applicationContext) }
}
