package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import javax.swing.SwingUtilities

/** Gitee 上查到的一次发行版信息 */
data class UpdateInfo(
    val tagName: String,
    val version: String,
    val body: String,
    val publishedAt: String,
    val commitShort: String = "",
    val releaseUrl: String = "",
    val windowsAssetName: String? = null,
    val windowsAssetUrl: String? = null
)

/**
 * 桌面版联网检查更新：拉取 Gitee 发行版列表，取版本号最大的一个（跳过预发布），
 * 与当前版本比较。发现带 Windows 更新包的新版本时下载 zip 并替换当前程序后重启。
 */
object UpdateManager {

    /**
     * 当前桌面版版本号：由 desktop/build.gradle.kts 通过 -Dmizu.version 注入，
     * 避免像以前那样硬编码后忘了跟着发版更新（否则已是最新版仍反复提示有新版本）。
     */
    val CURRENT_VERSION: String =
        System.getProperty("mizu.version")?.trim()?.takeIf { it.isNotEmpty() } ?: "0.5.3"

    private const val API_URL =
        "https://gitee.com/api/v5/repos/rainwhisper11/mizu/releases?page=1&per_page=20&direction=desc"

    var checking by mutableStateOf(false)
        private set

    var latest by mutableStateOf<UpdateInfo?>(null)
        private set

    var installing by mutableStateOf(false)
        private set

    var installProgress by mutableFloatStateOf(0f)
        private set

    var installMessage by mutableStateOf<String?>(null)
        private set

    var installError by mutableStateOf<String?>(null)
        private set

    fun dismissAvailable() {
        if (!installing) latest = null
    }

    /**
     * 检查更新；manual 为 true 时没有新版本 / 失败也会回调提示。
     * 回调参数为提示文案，null 表示无需提示。
     */
    fun check(
        manual: Boolean,
        // 调试用：即使当前发行版没有 Windows 更新包也弹出内容弹窗（安装键会置灰）
        ignoreWindowsPackage: Boolean = false,
        onResult: (String?) -> Unit
    ) {
        if (checking) return
        checking = true
        Thread({
            val info = runCatching { fetchLatest() }.getOrNull()
            checking = false
            val hasNewVersion = info != null && compareVersion(info.version, CURRENT_VERSION) > 0
            val hasWindowsPackage = info != null && !info.windowsAssetUrl.isNullOrBlank()
            // 只有确实存在更高版本且有 Windows 更新包时才自动弹窗；调试入口允许强制弹出（即使已是最新版本或缺少 Windows 包）
            val showPopup = info != null &&
                ((hasNewVersion && hasWindowsPackage) || ignoreWindowsPackage)
            val message = when {
                info == null -> if (manual) "检查更新失败，请检查网络" else null
                hasNewVersion -> {
                    if (showPopup) {
                        null
                    } else {
                        "发现新版本 ${info.tagName}，当前发行版未提供 Windows 更新包，请前往 Gitee 下载"
                    }
                }
                showPopup -> null
                manual -> "已是最新版本 $CURRENT_VERSION"
                else -> null
            }
            // 回到 Swing 事件线程再更新界面状态
            SwingUtilities.invokeLater {
                if (showPopup) latest = info
                onResult(message)
            }
        }, "Mizu-UpdateCheck").apply {
            isDaemon = true
            start()
        }
    }

    /** 下载并应用 Windows 更新包，成功后自动替换程序目录并重启 */
    fun downloadAndInstall(info: UpdateInfo) {
        val assetUrl = info.windowsAssetUrl ?: return
        if (installing) return
        installing = true
        installProgress = 0f
        installError = null
        installMessage = "正在下载更新…"
        Thread({
            runCatching {
                val updateDir = File(AppPaths.dataDir, "update/${info.version}").apply {
                    deleteRecursively()
                    mkdirs()
                }
                val zipFile = File(updateDir, "package.zip")
                download(assetUrl, zipFile) { progress ->
                    SwingUtilities.invokeLater { installProgress = progress }
                }
                SwingUtilities.invokeLater {
                    installMessage = "正在解压更新…"
                    installProgress = 1f
                }
                val extracted = File(updateDir, "extracted").apply { mkdirs() }
                unzip(zipFile, extracted)
                val newExe = findMizuExe(extracted) ?: error("更新包内未找到 Mizu.exe")
                val newRoot = newExe.parentFile ?: error("更新包目录无效")
                val currentExe = currentExecutable()
                    ?: error("无法定位当前程序位置，仅支持已打包的 Windows 版本")
                val appDir = currentExe.parentFile ?: error("无法定位当前程序目录")
                if (!appDir.canWrite()) error("当前程序目录没有写入权限")
                val script = File(updateDir, "apply_update.bat")
                script.writeText(
                    buildUpdateScript(
                        pid = ProcessHandle.current().pid(),
                        newRoot = newRoot,
                        appDir = appDir,
                        exePath = currentExe,
                        extracted = extracted
                    ),
                    Charsets.UTF_8
                )
                ProcessBuilder("cmd.exe", "/c", script.absolutePath)
                    .directory(updateDir)
                    .start()
                SwingUtilities.invokeLater {
                    installMessage = "即将重启完成更新…"
                }
                Thread.sleep(300L)
                System.exit(0)
            }.onFailure { error ->
                SwingUtilities.invokeLater {
                    installing = false
                    installError = error.message ?: "更新失败"
                    installMessage = null
                }
            }
        }, "Mizu-UpdateInstall").apply {
            isDaemon = true
            start()
        }
    }

    private fun fetchLatest(): UpdateInfo? {
        val connection = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 15000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mizu")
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
            val version = normalizeVersion(tag)
            if (best == null || compareVersion(version, best.version) > 0) {
                var winName: String? = null
                var winUrl: String? = null
                val assets = release.optJSONArray("assets") ?: JSONArray()
                for (j in 0 until assets.length()) {
                    val asset = assets.optJSONObject(j) ?: continue
                    val name = asset.optString("name").trim()
                    val url = asset.optString("browser_download_url").trim()
                    if (name.isEmpty() || url.isEmpty()) continue
                    val lower = name.lowercase()
                    // 约定 Windows 更新包命名包含 win / windows 且为 zip 便携包
                    if (lower.contains("win") && lower.endsWith(".zip")) {
                        winName = name
                        winUrl = url
                        break
                    }
                }
                best = UpdateInfo(
                    tagName = tag,
                    version = version,
                    body = release.optString("body").trim(),
                    publishedAt = release.optString("published_at").trim()
                        .ifBlank { release.optString("created_at").trim() },
                    commitShort = release.optString("target_commitish").trim().take(7),
                    releaseUrl = release.optString("html_url").trim(),
                    windowsAssetName = winName,
                    windowsAssetUrl = winUrl
                )
            }
        }
        return best
    }

    private fun download(url: String, target: File, onProgress: (Float) -> Unit) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mizu")
        }
        try {
            if (connection.responseCode >= 400) error("下载更新失败（HTTP ${connection.responseCode}）")
            val total = connection.contentLengthLong
            var downloaded = 0L
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count <= 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0L) {
                            onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun unzip(zipFile: File, destDir: File) {
        val destPath = destDir.canonicalPath
        ZipInputStream(zipFile.inputStream().buffered()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                // PowerShell Compress-Archive 会把路径分隔符写成反斜杠，这里是 Windows 上
                // 不改的话目录条目会被当成 0 字节文件建出来，后续子目录写入直接报找不到路径
                val entryName = entry.name.replace('\\', '/')
                val outFile = File(destDir, entryName)
                val outPath = outFile.canonicalPath
                if (outPath != destPath && !outPath.startsWith(destPath + File.separator)) {
                    error("更新包目录结构非法")
                }
                if (entry.isDirectory || entryName.endsWith("/")) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { output -> input.copyTo(output) }
                }
                input.closeEntry()
            }
        }
    }

    private fun findMizuExe(dir: File, depth: Int = 0): File? {
        if (depth > 4) return null
        val entries = dir.listFiles() ?: return null
        entries.firstOrNull { it.isFile && it.name.equals("Mizu.exe", ignoreCase = true) }
            ?.let { return it }
        for (entry in entries) {
            if (entry.isDirectory) {
                findMizuExe(entry, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun currentExecutable(): File? {
        val command = ProcessHandle.current().info().command().orElse(null) ?: return null
        val file = File(command)
        return file.takeIf { it.isFile && it.name.equals("Mizu.exe", ignoreCase = true) }
    }

    private fun buildUpdateScript(
        pid: Long,
        newRoot: File,
        appDir: File,
        exePath: File,
        extracted: File
    ): String {
        fun q(file: File) = "\"${file.absolutePath}\""
        return """
            @echo off
            chcp 65001 >nul
            :wait
            tasklist /FI "PID eq $pid" 2>nul | find "$pid" >nul
            if not errorlevel 1 (
              timeout /t 1 /nobreak >nul
              goto wait
            )
            robocopy ${q(newRoot)} ${q(appDir)} /E /IS /IT >nul
            start "" ${q(exePath)}
            timeout /t 2 /nobreak >nul
            rmdir /S /Q ${q(extracted)} 2>nul
            (goto) 2>nul & del "%~f0"
        """.trimIndent() + "\r\n"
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
}
