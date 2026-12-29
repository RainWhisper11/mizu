package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 桌面版的配置与缓存目录：%APPDATA%\Mizu */
object AppPaths {
    val dataDir: File by lazy {
        val appData = System.getenv("APPDATA")
        val base = if (!appData.isNullOrBlank()) {
            File(appData)
        } else {
            File(System.getProperty("user.home"), ".config")
        }
        File(base, "Mizu").apply { mkdirs() }
    }

    val settingsFile: File get() = File(dataDir, "settings.json")
    val libraryCacheFile: File get() = File(dataDir, "library.json")
    val playlistsFile: File get() = File(dataDir, "playlists.json")
    val historyFile: File get() = File(dataDir, "history.json")
    val onlineMatchesFile: File get() = File(dataDir, "online_matches.json")
    val onlineLyricsDir: File get() = File(dataDir, "online_lyrics").apply { mkdirs() }
    val neteaseAccountFile: File get() = File(dataDir, "netease_account.json")
    val interconnectFile: File get() = File(dataDir, "interconnect.json")
    val progressBarFile: File get() = File(dataDir, "progress_bar.json")
    val lyricOverlayFile: File get() = File(dataDir, "lyric_overlay.json")
    val onlineAudioDir: File get() = File(dataDir, "online_audio").apply { mkdirs() }
    val interconnectCacheDir: File get() = File(dataDir, "interconnect_cache").apply { mkdirs() }
    val syncedFilesDir: File get() = File(dataDir, "synced_files").apply { mkdirs() }
    val syncTempDir: File get() = File(dataDir, "sync_tmp").apply { mkdirs() }
}

/** 主题模式：跟随系统 / 深色 / 浅色 */
enum class ThemeMode(val label: String) {
    System("跟随系统"),
    Dark("深色"),
    Light("浅色")
}

/** 播放页背景：流光（安卓原样式）/ 模糊（Windows 当前样式） */
enum class PlayerBackground(val label: String) {
    Fluid("流光"),
    Blur("模糊")
}

/** 应用设置，保存在 settings.json */
class SettingsStore {
    var folders by mutableStateOf<List<String>>(emptyList())
        private set
    var themeMode by mutableStateOf(ThemeMode.System)
        private set
    var volume by mutableStateOf(0.8f)
        private set
    var playMode by mutableStateOf(PlayMode.ListRepeat)
        private set
    var playerBackground by mutableStateOf(PlayerBackground.Blur)
        private set
    /** 播放页歌词译文开关，与手机端一样长期记住 */
    var lyricTranslation by mutableStateOf(true)
        private set
    /** 强调色：0 表示使用 SaltUI 默认高亮色 */
    var accentColor by mutableStateOf(0)
        private set
    /** 侧栏签名：显示在侧栏底部的自定义文本 */
    var signature by mutableStateOf("")
        private set

    val accentCustomized: Boolean get() = accentColor != 0

    init {
        read()
    }

    private fun read() {
        runCatching {
            if (!AppPaths.settingsFile.exists()) return
            val json = JSONObject(AppPaths.settingsFile.readText(Charsets.UTF_8))
            folders = json.optJSONArray("folders")?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }
            } ?: emptyList()
            themeMode = ThemeMode.entries.firstOrNull { it.name == json.optString("theme") }
                ?: ThemeMode.System
            volume = json.optDouble("volume", 0.8).toFloat().coerceIn(0f, 1f)
            playMode = PlayMode.entries.firstOrNull { it.name == json.optString("playMode") }
                ?: PlayMode.ListRepeat
            playerBackground = PlayerBackground.entries
                .firstOrNull { it.name == json.optString("playerBackground") }
                ?: PlayerBackground.Blur
            lyricTranslation = json.optBoolean("lyricTranslation", true)
            accentColor = json.optInt("accentColor", 0)
            signature = json.optString("signature", "")
        }
    }

    private fun save() {
        runCatching {
            val json = JSONObject()
                .put("folders", JSONArray(folders))
                .put("theme", themeMode.name)
                .put("volume", volume.toDouble())
                .put("playMode", playMode.name)
                .put("playerBackground", playerBackground.name)
                .put("lyricTranslation", lyricTranslation)
                .put("accentColor", accentColor)
                .put("signature", signature)
            AppPaths.settingsFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    fun updateFolders(value: List<String>) {
        folders = value.distinct()
        save()
    }

    fun addFolder(path: String) {
        updateFolders(folders + path)
    }

    fun removeFolder(path: String) {
        updateFolders(folders - path)
    }

    fun updateThemeMode(mode: ThemeMode) {
        themeMode = mode
        save()
    }

    fun updateVolume(value: Float) {
        volume = value.coerceIn(0f, 1f)
        save()
    }

    fun updatePlayMode(mode: PlayMode) {
        playMode = mode
        save()
    }

    fun updatePlayerBackground(background: PlayerBackground) {
        playerBackground = background
        save()
    }

    fun updateLyricTranslation(enabled: Boolean) {
        lyricTranslation = enabled
        save()
    }

    /** 传 0 表示恢复 SaltUI 默认高亮色 */
    fun updateAccentColor(argb: Int) {
        accentColor = argb
        save()
    }

    fun updateSignature(text: String) {
        signature = text
        save()
    }
}
