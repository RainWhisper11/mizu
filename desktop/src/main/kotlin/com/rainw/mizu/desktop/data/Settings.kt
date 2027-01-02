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
    val statsFile: File get() = File(dataDir, "listen_stats.json")
    val playbackSessionFile: File get() = File(dataDir, "playback_session.json")
    val onlineMatchesFile: File get() = File(dataDir, "online_matches.json")
    val onlineLyricsDir: File get() = File(dataDir, "online_lyrics").apply { mkdirs() }
    val neteaseAccountFile: File get() = File(dataDir, "netease_account.json")
    val interconnectFile: File get() = File(dataDir, "interconnect.json")
    val sidebarKeysFile: File get() = File(dataDir, "sidebar_keys.json")
    val progressBarFile: File get() = File(dataDir, "progress_bar.json")
    val lyricOverlayFile: File get() = File(dataDir, "lyric_overlay.json")
    val furiganaOverridesFile: File get() = File(dataDir, "furigana_overrides.json")
    val localBindingsFile: File get() = File(dataDir, "online_local_bindings.json")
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

/** 关闭主窗口时的行为：保留任务栏托盘继续播放，或直接退出进程 */
enum class CloseBehavior(val label: String) {
    Tray("保留任务栏托盘"),
    Quit("关闭进程")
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
    var playerBackground by mutableStateOf(PlayerBackground.Fluid)
        private set
    var closeBehavior by mutableStateOf(CloseBehavior.Tray)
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
    /** 媒体列表排序方式，长期记住 */
    var librarySort by mutableStateOf(LibraryStore.Sort.Title)
        private set
    /** 联网歌词优先源：auto / wy / kw / tx / kg */
    var lyricSource by mutableStateOf("wy")
        private set
    /** 点搜索时是否直接进入联网搜索 */
    var defaultOnlineSearch by mutableStateOf(false)
        private set
    /** 自动检查更新，默认打开 */
    var autoCheckUpdate by mutableStateOf(true)
        private set
    /** 心动模式开关：关闭后隐藏播放队列下方的心动模式键 */
    var heartbeatEnabled by mutableStateOf(true)
        private set
    /** 心动模式去重：适量去除歌单里已有的歌 */
    var heartbeatDedupe by mutableStateOf(false)
        private set
    /** 功能调试：实验性播放器背景优化 */
    var experimentalPlayerBackground by mutableStateOf(false)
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
                ?: PlayerBackground.Fluid
            closeBehavior = CloseBehavior.entries
                .firstOrNull { it.name == json.optString("closeBehavior") }
                ?: CloseBehavior.Tray
            lyricTranslation = json.optBoolean("lyricTranslation", true)
            accentColor = json.optInt("accentColor", 0)
            signature = json.optString("signature", "")
            librarySort = LibraryStore.Sort.entries
                .firstOrNull { it.name == json.optString("librarySort") }
                ?: LibraryStore.Sort.Title
            lyricSource = json.optString("lyricSource", "wy").ifBlank { "wy" }
            defaultOnlineSearch = json.optBoolean("defaultOnlineSearch", false)
            autoCheckUpdate = json.optBoolean("autoCheckUpdate", true)
            heartbeatEnabled = json.optBoolean("heartbeatEnabled", true)
            heartbeatDedupe = json.optBoolean("heartbeatDedupe", false)
            experimentalPlayerBackground = json.optBoolean("experimentalPlayerBackground", false)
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
                .put("closeBehavior", closeBehavior.name)
                .put("lyricTranslation", lyricTranslation)
                .put("accentColor", accentColor)
                .put("signature", signature)
                .put("librarySort", librarySort.name)
                .put("lyricSource", lyricSource)
                .put("defaultOnlineSearch", defaultOnlineSearch)
                .put("autoCheckUpdate", autoCheckUpdate)
                .put("heartbeatEnabled", heartbeatEnabled)
                .put("heartbeatDedupe", heartbeatDedupe)
                .put("experimentalPlayerBackground", experimentalPlayerBackground)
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

    fun updateCloseBehavior(behavior: CloseBehavior) {
        closeBehavior = behavior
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

    fun updateLibrarySort(value: LibraryStore.Sort) {
        librarySort = value
        save()
    }

    fun updateLyricSource(value: String) {
        lyricSource = value.ifBlank { "wy" }
        save()
    }

    fun updateDefaultOnlineSearch(enabled: Boolean) {
        defaultOnlineSearch = enabled
        save()
    }

    fun updateAutoCheckUpdate(enabled: Boolean) {
        autoCheckUpdate = enabled
        save()
    }

    fun updateHeartbeatEnabled(enabled: Boolean) {
        heartbeatEnabled = enabled
        save()
    }

    fun updateHeartbeatDedupe(enabled: Boolean) {
        heartbeatDedupe = enabled
        save()
    }

    fun updateExperimentalPlayerBackground(enabled: Boolean) {
        experimentalPlayerBackground = enabled
        save()
    }
}
