package com.rainw.mizu.desktop.data

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

/** 互联连接模式（与安卓端协议保持一致的取值） */
enum class InterconnectMode(val label: String) {
    Flow("流转"),
    Together("一起听"),
    Independent("独立")
}

/** 局域网搜索到的设备 */
data class DiscoveredDevice(
    val deviceId: String,
    val name: String,
    val host: String,
    val port: Int
)

/** 已绑定的设备信息 */
data class BoundPeer(
    val deviceId: String,
    val name: String,
    val host: String,
    val port: Int,
    val isClient: Boolean,
    val secret: String
)

/** 作为被连接方时等待对方输入验证码的请求 */
data class IncomingPair(
    val initiatorName: String,
    val code: String
)

/** 允许免密连接的其他设备 */
data class TrustedDevice(
    val deviceId: String,
    val name: String,
    /** 本机备注名，仅本地显示，不参与配对同步 */
    val remark: String = ""
) {
    val displayName: String get() = remark.ifBlank { name }
}

/** 绑定的“我的设备”：双向状态，同一时间只允许一个 */
data class MyDevice(
    val deviceId: String,
    val name: String,
    val host: String = "",
    val port: Int = 45873
)

/** 作为发起方时的配对进度 */
data class OutgoingPair(
    val device: DiscoveredDevice,
    val ready: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null
)

enum class LinkState {
    Disconnected,
    Connecting,
    Connected
}

/** 同步全部数据时对本地文件的处理方式 */
enum class SyncFilePolicy(val label: String, val description: String) {
    LinkOnly(
        "仅传输绑定的网络链接",
        "已绑定网易云链接的本地歌曲转为网络歌曲发送；未绑定的本地歌曲会被跳过"
    ),
    LinkFirst(
        "有链接传链接，无链接传文件",
        "已绑定网易云链接的本地歌曲只发送链接；没有链接的本地歌曲连同音频文件、元数据和属性一起发送"
    ),
    WithFiles(
        "连本地文件一起传输",
        "发送歌单、歌曲信息和本地音频文件，接收方保存到同步文件夹"
    )
}

/** 同步进度（发送端与接收端共用同一份结构用于界面展示） */
data class SyncProgress(
    val sending: Boolean,
    val filesDone: Int,
    val totalFiles: Int,
    val bytesDone: Long,
    val totalBytes: Long,
    val currentName: String,
    val finished: Boolean,
    val success: Boolean,
    val message: String
) {
    val fraction: Float
        get() = when {
            totalBytes > 0L -> (bytesDone.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
            totalFiles > 0 -> (filesDone.toFloat() / totalFiles).coerceIn(0f, 1f)
            else -> 0f
        }
}

private const val DISCOVERY_PORT = 45874
private const val SERVER_PORT = 45873
private const val CHUNK_SIZE = 64 * 1024
private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private const val MAX_CACHE_COUNT = 20
private const val MAX_CACHE_BYTES = 1024L * 1024L * 1024L
/** 用户手动断开“我的设备”后，12 小时内不自动重连，除非期间主动尝试手动连接 */
private const val MY_DEVICE_AUTO_MUTE_MS = 12L * 60 * 60 * 1000

private fun JSONObject.strOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name)

private sealed class Frame {
    data class Json(val obj: JSONObject) : Frame()
    data class Chunk(val transferId: Int, val data: ByteArray) : Frame()
}

/** 二进制帧连接：类型 1 为 JSON，类型 2 为文件分块（与安卓端互联完全一致） */
private class Connection(val socket: Socket) {
    val input = DataInputStream(socket.getInputStream().buffered())
    val output = DataOutputStream(socket.getOutputStream().buffered())
    private val writeLock = Any()

    @Volatile
    var closed: Boolean = false

    fun sendJson(obj: JSONObject) {
        if (closed) throw IllegalStateException("连接已关闭")
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        synchronized(writeLock) {
            output.writeByte(1)
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }
    }

    fun sendFileChunk(transferId: Int, data: ByteArray, offset: Int, length: Int) {
        if (closed) throw IllegalStateException("连接已关闭")
        synchronized(writeLock) {
            output.writeByte(2)
            output.writeInt(4 + length)
            output.writeInt(transferId)
            output.write(data, offset, length)
            output.flush()
        }
    }

    fun readFrame(): Frame? {
        return try {
            val type = input.readUnsignedByte()
            val length = input.readInt()
            if (length < 0 || length > 32 * 1024 * 1024) return null
            when (type) {
                1 -> {
                    val bytes = ByteArray(length)
                    input.readFully(bytes)
                    Frame.Json(JSONObject(String(bytes, Charsets.UTF_8)))
                }
                2 -> {
                    if (length < 4) return null
                    val transferId = input.readInt()
                    val data = ByteArray(length - 4)
                    input.readFully(data)
                    Frame.Chunk(transferId, data)
                }
                else -> {
                    var remaining = length
                    while (remaining > 0) {
                        val skipped = input.skipBytes(remaining)
                        if (skipped <= 0) return null
                        remaining -= skipped
                    }
                    null
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun close() {
        closed = true
        runCatching { socket.close() }
    }
}

private class OutgoingFile(
    val fileId: Int,
    val file: File,
    val title: String,
    val size: Long
)

private class IncomingFile(
    val fileId: Int,
    val name: String,
    val expectedSize: Long,
    val tempFile: File
) {
    var out: FileOutputStream? = null
    var received: Long = 0L
    var completed: Boolean = false
    var finalFile: File? = null
}

private class IncomingSync(
    val syncId: String,
    val playlistsJson: JSONArray,
    val songsJson: JSONArray,
    val skipped: Int,
    val manifest: Map<Int, JSONObject>,
    val dir: File
) {
    val files = HashMap<Int, IncomingFile>()
    var totalFiles: Int = 0
    var totalBytes: Long = 0L
    var filesDone: Int = 0
    var bytesDone: Long = 0L
}

/** 等待对端发送的远程本地歌曲文件 */
private class PendingFile(
    val song: Song,
    val deferred: CompletableDeferred<Boolean>
)

/** 正在接收中的远程本地歌曲文件 */
private class IncomingTransfer(
    val key: String,
    val transferId: Int,
    val tempFile: File,
    val out: FileOutputStream,
    val song: Song,
    val ext: String
) {
    var received: Long = 0L
}

/** 互联音频文件缓存条目 */
private class CacheEntry(
    val key: String,
    val fileName: String,
    val size: Long,
    var lastAccess: Long
)

/**
 * 桌面版局域网互联：UDP 发现 + TCP 配对/长连接 + 同步全部数据（歌单 + 可选本地音频文件）。
 * 握手与配对流程与安卓端 Interconnect 兼容，并支持连接模式切换、流转播放同步与一起听。
 */
class InterconnectManager(
    private val playlists: PlaylistStore,
    private val library: LibraryStore,
    private val player: DesktopPlayer
) {

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rng = SecureRandom()
    private val syncLock = Any()

    val deviceId: String = loadOrCreateDeviceId()
    val deviceName: String = resolveDeviceName()

    /** 统一统计（听歌时长 / 播放次数 / 互联次数），通过 stats_sync 在设备间同步 */
    val stats: ListenStatsStore = ListenStatsStore(AppPaths.statsFile, deviceId)

    var boundPeer by mutableStateOf<BoundPeer?>(null)
        private set
    var mode by mutableStateOf(InterconnectMode.Independent)
        private set
    var outputDeviceId by mutableStateOf(deviceId)
        private set
    var linkState by mutableStateOf(LinkState.Disconnected)
        private set
    /** 最近一次测得的连接延迟（毫秒），未测出前为 null */
    var linkLatencyMs by mutableStateOf<Int?>(null)
        private set
    var searchDevices by mutableStateOf<List<DiscoveredDevice>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var incomingPair by mutableStateOf<IncomingPair?>(null)
        private set
    var outgoingPair by mutableStateOf<OutgoingPair?>(null)
        private set
    /** 允许免密连接的其他设备列表 */
    var trustedDevices by mutableStateOf<List<TrustedDevice>>(emptyList())
        private set
    /** 当前绑定的“我的设备”，同一时间只允许一个 */
    var myDevice by mutableStateOf<MyDevice?>(null)
        private set
    /** “我的设备”是否正在短时扫描/连接中（侧栏圆点显示黄色） */
    var myDeviceConnecting by mutableStateOf(false)
        private set
    /** 当前是否已与“我的设备”建立连接（侧栏圆点显示绿色） */
    val isMyDeviceConnected: Boolean
        get() = myDevice != null && boundPeer?.deviceId == myDevice?.deviceId &&
            linkState == LinkState.Connected
    /** 当前是否已有连接或正在连接（点击“我的设备”时直接跳到互联页，不再弹提示） */
    val hasActiveOrConnectingLink: Boolean
        get() = activeSession != null || outgoingPair != null ||
            pairJob?.isActive == true || linkState == LinkState.Connecting
    /** 当前弹出的验证码窗口是否勾选了「此后无需输入配对码」 */
    var trustIncomingPair by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    /** 一起听无法开始播放时的提示弹窗文案 */
    var syncBlockedDialog by mutableStateOf<String?>(null)
        private set
    var syncProgress by mutableStateOf<SyncProgress?>(null)
        private set
    /** 当前是否处于互联页、允许被局域网内其他设备发现 */
    var discoverableEnabled by mutableStateOf(false)
        private set

    val isConnected: Boolean get() = linkState == LinkState.Connected
    /** 当前已连接的对方设备（仅已连接时非空） */
    val connectedPeer: BoundPeer? get() = boundPeer?.takeIf { linkState == LinkState.Connected }
    /** 当前已连接设备的显示名：是我的设备时优先用本地备注名 */
    val connectedPeerDisplayName: String?
        get() {
            val peer = connectedPeer ?: return null
            return myDevice?.takeIf { it.deviceId == peer.deviceId }?.name?.takeIf { it.isNotBlank() }
                ?: peer.name
        }
    /** 播放器 / 顶栏的互联提示文案：仅已连接且处于一起听 / 流转时非空，独立模式返回 null */
    val activeInterconnectHint: String?
        get() {
            val name = connectedPeerDisplayName ?: return null
            return when (mode) {
                InterconnectMode.Independent -> null
                InterconnectMode.Together -> "与 $name 一起听"
                InterconnectMode.Flow -> if (outputDeviceId == deviceId) {
                    "正在当前设备上流转"
                } else {
                    "播放流转至 $name"
                }
            }
        }
    val isSyncing: Boolean get() = syncProgress?.finished == false

    @Volatile
    private var discoverable = false
    // 启动后临时开放局域网发现的截止时间戳（0 表示未开放）：
    // “我的设备”未连接时一边找对方，一边短暂允许局域网内任意设备发现本机
    @Volatile
    private var tempDiscoverUntil = 0L
    private var tempDiscoverJob: Job? = null
    @Volatile
    private var searchingActive = false
    @Volatile
    private var activeSession: Connection? = null
    @Volatile
    private var pairConnection: Connection? = null
    @Volatile
    private var incomingPairConnection: Connection? = null
    @Volatile
    private var serverWanted = false
    @Volatile
    private var incomingSync: IncomingSync? = null
    @Volatile
    private var pendingSyncResult: CompletableDeferred<JSONObject>? = null
    @Volatile
    private var pendingSyncInventory: CompletableDeferred<JSONObject>? = null
    @Volatile
    private var currentSyncId: String? = null
    private val discoveryLogLock = Any()
    private var lastDiscoveryTargets = ""

    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var responderJob: Job? = null
    private var responderSocket: DatagramSocket? = null
    private var searchJob: Job? = null
    private var searchSocket: DatagramSocket? = null
    private var pairJob: Job? = null
    private var reconnectJob: Job? = null
    private var myDeviceJob: Job? = null
    private var networkWatchJob: Job? = null
    private var lastMyDeviceAutoAttemptAt = 0L
    private var myDeviceAutoMutedUntil = 0L
    private var syncJob: Job? = null
    private var pingJob: Job? = null
    private var positionTickerJob: Job? = null

    @Volatile
    private var protectedKey: String? = null
    private var outgoingRevision = 0L
    private var lastRemoteRevision = -1L
    private var trackedCurrentKey: String? = null
    private var localReadyKey: String? = null
    private var localReadySongKey: String? = null
    private var peerReadyKey: String? = null
    @Volatile
    private var pendingPingSeq = -1L
    @Volatile
    private var pendingPingSentAt = 0L

    private val commandQueue = Channel<PlaybackCommand>(Channel.UNLIMITED)

    private val fileServeMutex = Mutex()
    private val transferSeq = AtomicInteger(1_000_000)
    private val onlineRequestSeq = AtomicInteger(1)
    private val pendingOnlineUrls = ConcurrentHashMap<Int, CompletableDeferred<String?>>()
    private val pendingOnlineLyrics = ConcurrentHashMap<Int, CompletableDeferred<String?>>()
    private val pendingFiles = ConcurrentHashMap<String, PendingFile>()
    private val incomingTransfers = ConcurrentHashMap<Int, IncomingTransfer>()
    private val abortedServeKeys = ConcurrentHashMap.newKeySet<String>()
    private val cacheDir: File = AppPaths.interconnectCacheDir
    private val cacheIndexFile = File(cacheDir, "index.json")
    private val cacheLock = Any()
    private val cache = HashMap<String, CacheEntry>()

    init {
        ListenStatsAccess.store = stats
        cacheDir.mkdirs()
        loadCacheIndex()
        InterconnectFileCache.resolver = { key -> cacheFile(key) }
        loadBinding()
        bindPlayer()
        if (boundPeer?.isClient == false || myDevice != null) ensureServer()
        if (boundPeer?.isClient == true) startReconnectLoop()
        if (myDevice != null) {
            startResponder()
            startNetworkWatch()
            ioScope.launch {
                delay(1500)
                connectMyDeviceNow(auto = true)
            }
        }
        startPositionTicker()
        ioScope.launch {
            for (cmd in commandQueue) {
                val conn = activeSession ?: continue
                if (boundPeer == null || conn.closed) continue
                sendCommand(conn, cmd)
            }
        }
    }

    // ---------------- 配置持久化 ----------------

    private fun loadOrCreateDeviceId(): String {
        val existing = runCatching {
            if (!AppPaths.interconnectFile.isFile) return@runCatching null
            JSONObject(AppPaths.interconnectFile.readText(Charsets.UTF_8))
                .optString("deviceId")
                .takeIf { it.isNotBlank() }
        }.getOrNull()
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        runCatching {
            val json = if (AppPaths.interconnectFile.isFile) {
                JSONObject(AppPaths.interconnectFile.readText(Charsets.UTF_8))
            } else {
                JSONObject()
            }
            json.put("deviceId", created)
            AppPaths.interconnectFile.writeText(json.toString(), Charsets.UTF_8)
        }
        return created
    }

    private fun resolveDeviceName(): String {
        // 优先用系统设置（WLAN / 蓝牙界面）里改过的设备名称，也就是计算机名；
        // 立即生效的是 ActiveComputerName，其次 ComputerName；都读不到再退回环境变量与主机名。
        val registryPaths = listOf(
            "SYSTEM\\CurrentControlSet\\Control\\ComputerName\\ActiveComputerName",
            "SYSTEM\\CurrentControlSet\\Control\\ComputerName\\ComputerName"
        )
        for (path in registryPaths) {
            val name = runCatching {
                com.sun.jna.platform.win32.Advapi32Util.registryGetStringValue(
                    com.sun.jna.platform.win32.WinReg.HKEY_LOCAL_MACHINE,
                    path,
                    "ComputerName"
                )?.trim().orEmpty()
            }.getOrNull().orEmpty()
            if (name.isNotEmpty()) return name
        }
        val env = System.getenv("COMPUTERNAME")?.trim().orEmpty()
        if (env.isNotEmpty()) return env
        val host = runCatching { InetAddress.getLocalHost().hostName }.getOrNull()?.trim().orEmpty()
        if (host.isNotEmpty()) return host
        return "Windows 设备"
    }

    private fun loadBinding() {
        val json = runCatching {
            if (!AppPaths.interconnectFile.isFile) return@runCatching null
            JSONObject(AppPaths.interconnectFile.readText(Charsets.UTF_8))
        }.getOrNull() ?: return
        myDeviceAutoMutedUntil = json.optLong("myDeviceAutoMutedUntil", 0L)
        // 免密设备列表与是否绑定无关，先读取
        val trustedList = ArrayList<TrustedDevice>()
        val trustedArr = json.optJSONArray("trustedDevices")
        if (trustedArr != null) {
            for (i in 0 until trustedArr.length()) {
                val item = trustedArr.optJSONObject(i) ?: continue
                val id = item.optString("deviceId").trim()
                if (id.isBlank()) continue
                val name = item.optString("name").ifBlank { "其他设备" }
                if (trustedList.none { it.deviceId == id }) {
                    trustedList += TrustedDevice(id, name, item.optString("remark"))
                }
            }
        }
        trustedDevices = trustedList
        json.optJSONObject("myDevice")?.let { item ->
            val id = item.optString("deviceId").trim()
            if (id.isNotBlank()) {
                myDevice = MyDevice(
                    deviceId = id,
                    name = item.optString("name").ifBlank { "其他设备" },
                    host = item.optString("host"),
                    port = item.optInt("port", SERVER_PORT)
                )
            }
        }
        val peer = json.optJSONObject("boundPeer") ?: return
        val peerId = peer.optString("deviceId").takeIf { it.isNotBlank() } ?: return
        val loaded = BoundPeer(
            deviceId = peerId,
            name = peer.optString("name").ifBlank { "其他设备" },
            host = peer.optString("host"),
            port = peer.optInt("port", SERVER_PORT),
            isClient = peer.optBoolean("isClient", false),
            secret = peer.optString("secret")
        )
        boundPeer = loaded
        mode = InterconnectMode.entries.firstOrNull { it.name == json.optString("mode") }
            ?: InterconnectMode.Independent
        val savedOutput = json.optString("outputDeviceId")
        outputDeviceId = when (savedOutput) {
            deviceId, loaded.deviceId -> savedOutput
            else -> deviceId
        }
    }

    private fun persistConfig() {
        runCatching {
            val json = JSONObject().put("deviceId", deviceId)
            val trusted = JSONArray()
            trustedDevices.forEach { device ->
                trusted.put(
                    JSONObject()
                        .put("deviceId", device.deviceId)
                        .put("name", device.name)
                        .put("remark", device.remark)
                )
            }
            json.put("trustedDevices", trusted)
            myDevice?.let { device ->
                json.put(
                    "myDevice",
                    JSONObject()
                        .put("deviceId", device.deviceId)
                        .put("name", device.name)
                        .put("host", device.host)
                        .put("port", device.port)
                )
            }
            val peer = boundPeer
            if (peer != null) {
                json.put(
                    "boundPeer",
                    JSONObject()
                        .put("deviceId", peer.deviceId)
                        .put("name", peer.name)
                        .put("host", peer.host)
                        .put("port", peer.port)
                        .put("isClient", peer.isClient)
                        .put("secret", peer.secret)
                )
                json.put("mode", mode.name)
                json.put("outputDeviceId", outputDeviceId)
            }
            json.put("myDeviceAutoMutedUntil", myDeviceAutoMutedUntil)
            AppPaths.interconnectFile.writeText(json.toString(), Charsets.UTF_8)
        }
    }

    /** 记住允许免密连接的设备（已存在时更新名称或移到末尾） */
    private fun addTrustedDevice(deviceId: String, name: String) {
        val id = deviceId.trim()
        if (id.isBlank()) return
        val trimmedName = name.trim().ifBlank { "其他设备" }
        val existing = trustedDevices.firstOrNull { it.deviceId == id }
        if (existing != null && existing.name == trimmedName) return
        trustedDevices = trustedDevices.filter { it.deviceId != id } +
            TrustedDevice(id, trimmedName, existing?.remark.orEmpty())
        persistConfig()
    }

    /** 重命名免密设备：只写本地备注，不改对方真实设备名 */
    fun renameTrustedDevice(deviceId: String, remark: String) {
        val trimmed = remark.trim()
        val target = trustedDevices.firstOrNull { it.deviceId == deviceId } ?: return
        if (target.remark == trimmed) return
        trustedDevices = trustedDevices.map {
            if (it.deviceId == deviceId) it.copy(remark = trimmed) else it
        }
        val mine = myDevice
        if (mine != null && mine.deviceId == deviceId) {
            val display = trimmed.ifBlank { target.name }
            myDevice = mine.copy(name = display)
        }
        persistConfig()
    }

    /** 取“我的设备”的显示名：优先本地备注 */
    private fun myDeviceDisplayName(deviceId: String, fallback: String): String =
        trustedDevices.firstOrNull { it.deviceId == deviceId }?.remark?.takeIf { it.isNotBlank() }
            ?: fallback

    /** 设置当前验证码窗口是否记住对方设备（仅弹窗存在时有效） */
    fun setIncomingTrust(trust: Boolean) {
        if (incomingPair != null) trustIncomingPair = trust
    }

    /** 从免密设备列表移除并取消其免密资格 */
    fun removeTrustedDevice(deviceId: String) {
        if (trustedDevices.none { it.deviceId == deviceId }) return
        trustedDevices = trustedDevices.filter { it.deviceId != deviceId }
        if (myDevice?.deviceId == deviceId) {
            myDevice = null
            networkWatchJob?.cancel()
            networkWatchJob = null
            if (!discoverable) stopResponder()
            val conn = activeSession
            if (conn != null && boundPeer?.deviceId == deviceId) {
                ioScope.launch {
                    safeSend(conn, JSONObject().put("type", "my_device_clear").put("deviceId", deviceId))
                }
            }
        }
        persistConfig()
    }

    /** 设为我的设备：只记录并同步状态，不打断当前已有连接 */
    fun setMyDevice(device: TrustedDevice) {
        onMain {
            if (myDevice?.deviceId == device.deviceId) return@onMain
            myDevice = MyDevice(device.deviceId, device.displayName)
            persistConfig()
            startNetworkWatch()
            toast("已设为我的设备")
            val conn = activeSession
            val peer = boundPeer
            if (conn != null && peer?.deviceId == device.deviceId) {
                ioScope.launch {
                    safeSend(
                        conn,
                        JSONObject()
                            .put("type", "my_device_set")
                            .put("deviceId", deviceId)
                            .put("name", deviceName)
                    )
                }
            } else if (conn == null) {
                connectMyDeviceNow(auto = false)
            }
        }
    }

    /** 取消我的设备绑定，并通知当前已连接的对方 */
    fun clearMyDevice() {
        onMain {
            val old = myDevice ?: return@onMain
            myDevice = null
            persistConfig()
            networkWatchJob?.cancel()
            networkWatchJob = null
            if (!discoverable) stopResponder()
            toast("已取消设为我的设备")
            val conn = activeSession
            if (conn != null && boundPeer?.deviceId == old.deviceId) {
                ioScope.launch {
                    safeSend(conn, JSONObject().put("type", "my_device_clear").put("deviceId", deviceId))
                }
            }
        }
    }

    /** 应用启动 / 窗口重新激活时调用：智能触发一次我的设备连接 */
    fun onAppForeground() {
        connectMyDeviceNow(auto = true)
    }

    /** 尝试连接“我的设备”：有连接时直接返回，不打断现有连接 */
    fun connectMyDeviceNow(auto: Boolean = false) {
        onMain {
            val target = myDevice ?: return@onMain
            if (activeSession != null || outgoingPair != null || pairJob?.isActive == true) {
                return@onMain
            }
            val now = System.currentTimeMillis()
            // 手动断开后的 12 小时静默期内不自动连接；期间任意手动连接尝试立即解除静默
            if (auto && now < myDeviceAutoMutedUntil) return@onMain
            if (!auto && myDeviceAutoMutedUntil != 0L) {
                myDeviceAutoMutedUntil = 0L
                persistConfig()
            }
            if (auto && now - lastMyDeviceAutoAttemptAt < 8000L) return@onMain
            if (boundPeer != null) clearStaleBindingIfDisconnected()
            if (boundPeer != null) {
                return@onMain
            }
            if (myDeviceJob?.isActive == true) return@onMain
            lastMyDeviceAutoAttemptAt = now
            // 在尝试寻找“我的设备”的同时，开放 15 秒局域网可发现窗口，方便两端同时开软件时互相发现
            openTempDiscovery(15_000L)
            if (!auto) toast("正在连接「${target.name}」…")
            myDeviceConnecting = true
            myDeviceJob = ioScope.launch {
                try {
                    val found = discoverMyDevice(target, timeoutMs = if (target.host.isNotBlank()) 2500L else 4000L)
                    if (found != null) {
                        requestPair(found, asMyDevice = true, silent = auto)
                    } else if (!auto) {
                        toast("未找到「${target.name}」，请确认两台设备在同一局域网")
                    }
                } finally {
                    myDeviceConnecting = false
                }
            }
        }
    }

    /** 临时开放窗口是否生效中 */
    private fun tempDiscoveryActive(): Boolean = System.currentTimeMillis() < tempDiscoverUntil

    /**
     * “我的设备”未连接时临时开放一小段局域网可发现窗口：确保服务端监听并拉起发现应答，到期自动失效。
     * 不修改 discoverable（那是“停在互联页”的持久状态），窗口过期后回落到原有规则（仅应答我的设备）。
     */
    private fun openTempDiscovery(durationMs: Long) {
        if (myDevice == null) return
        if (activeSession != null || boundPeer != null) return
        tempDiscoverUntil = System.currentTimeMillis() + durationMs
        ensureServer()
        startResponder()
        tempDiscoverJob?.cancel()
        tempDiscoverJob = ioScope.launch {
            delay(durationMs)
            tempDiscoverUntil = 0L
        }
    }

    /** 网络变化监听：只检查本机 IP 是否变化，不持续发包 */
    private fun startNetworkWatch() {
        if (networkWatchJob?.isActive == true) return
        networkWatchJob = ioScope.launch {
            var last = localNetworkSignature()
            while (isActive) {
                delay(5000)
                if (myDevice == null) break
                val current = localNetworkSignature()
                if (current != last) {
                    last = current
                    connectMyDeviceNow(auto = true)
                }
            }
        }
    }

    private fun localNetworkSignature(): String = runCatching {
        val parts = ArrayList<String>()
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            for (address in iface.interfaceAddresses) {
                val addr = address.address
                if (addr is Inet4Address) parts += "${iface.name}=${addr.hostAddress}"
            }
        }
        parts.sorted().joinToString("|")
    }.getOrDefault("")

    /** 短时局域网发现“我的设备”，找到就立即返回，不做后台常扫 */
    private suspend fun discoverMyDevice(target: MyDevice, timeoutMs: Long): DiscoveredDevice? {
        val socket = try {
            DatagramSocket().apply {
                broadcast = true
                soTimeout = 300
            }
        } catch (_: Throwable) {
            return null
        }
        try {
            val deadline = System.currentTimeMillis() + timeoutMs
            var lastSend = 0L
            val buffer = ByteArray(2048)
            val probe = JSONObject()
                .put("type", "discover")
                .put("deviceId", deviceId)
                .toString()
                .toByteArray(Charsets.UTF_8)
            while (currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (now - lastSend > 500L) {
                    lastSend = now
                    sendDiscovery(socket, probe)
                    if (target.host.isNotBlank()) {
                        runCatching {
                            socket.send(
                                DatagramPacket(
                                    probe,
                                    probe.size,
                                    InetAddress.getByName(target.host),
                                    DISCOVERY_PORT
                                )
                            )
                        }
                    }
                }
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Throwable) {
                    break
                }
                val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                if (obj.optString("type") != "offer") continue
                val id = obj.optString("deviceId")
                if (id != target.deviceId) continue
                val host = packet.address?.hostAddress ?: continue
                val port = obj.optInt("port", SERVER_PORT)
                val name = obj.optString("name").ifBlank { target.name }
                return DiscoveredDevice(id, name, host, port)
            }
        } finally {
            runCatching { socket.close() }
        }
        return null
    }

    // ---------------- 工具 ----------------

    private fun onMain(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
    }

    private fun toast(message: String) {
        onMain { notice = message }
    }

    fun clearNotice() {
        notice = null
    }

    /** 切换连接模式，并记住选择（与安卓端同一套配置字段） */
    fun chooseMode(next: InterconnectMode) {
        onMain {
            if (boundPeer == null || mode == next) return@onMain
            val oldMode = mode
            mode = next
            peerReadyKey = null
            if (next == InterconnectMode.Flow && oldMode != InterconnectMode.Flow) {
                outputDeviceId = deviceId
            }
            if (next != InterconnectMode.Flow) {
                outputDeviceId = deviceId
            }
            persistConfig()
            updateOutputSilent()
            val conn = activeSession
            val snapshot = if (next != InterconnectMode.Independent && conn != null) {
                player.currentSnapshot().copy(revision = ++outgoingRevision)
            } else null
            if (snapshot != null) schedulePrefetch(snapshot)
            val outId = outputDeviceId
            if (conn != null) {
                val msg = JSONObject().apply {
                    put("type", "mode_changed")
                    put("mode", next.name)
                    put("outputDeviceId", outId)
                    if (snapshot != null) put("snapshot", encodeSnapshot(snapshot))
                }
                ioScope.launch {
                    val result = runCatching { conn.sendJson(msg) }
                    if (result.isFailure) {
                        handleConnWriteFailure(conn, "发送 mode_changed 失败: ${result.exceptionOrNull()?.message}")
                        return@launch
                    }
                    // 必须等 mode_changed 发完再补发 source_ready，否则对方可能还在旧模式而忽略
                    if (next == InterconnectMode.Together) {
                        withContext(Dispatchers.Main.immediate) {
                            if (activeSession === conn && mode == InterconnectMode.Together) {
                                player.notifySourceReadyAgain()
                            }
                        }
                    }
                }
            } else if (next == InterconnectMode.Together) {
                player.notifySourceReadyAgain()
            }
        }
    }

    /** 切换当前播放设备：只允许选本机或已绑定的对方设备（仅流转模式可用） */
    fun setOutputDevice(targetId: String) {
        onMain {
            val peer = boundPeer ?: return@onMain
            if (mode != InterconnectMode.Flow) return@onMain
            if (targetId != deviceId && targetId != peer.deviceId) return@onMain
            if (outputDeviceId == targetId) return@onMain
            outputDeviceId = targetId
            persistConfig()
            updateOutputSilent()
            val conn = activeSession ?: return@onMain
            val snapshot = player.currentSnapshot().copy(revision = ++outgoingRevision)
            schedulePrefetch(snapshot)
            val msg = JSONObject().apply {
                put("type", "output_changed")
                put("outputDeviceId", targetId)
                put("snapshot", encodeSnapshot(snapshot))
            }
            ioScope.launch {
                runCatching { conn.sendJson(msg) }
                    .onFailure { handleConnWriteFailure(conn, "发送 output_changed 失败: ${it.message}") }
            }
        }
    }

    fun clearSyncProgress() {
        if (syncProgress?.finished == true) syncProgress = null
    }

    /** 取消正在进行的整库同步（整理歌单 / 计算哈希 / 传输文件阶段均可取消） */
    fun cancelSyncAll() {
        val job = syncJob
        if (job == null || !job.isActive) return
        val conn = activeSession
        val syncId = currentSyncId
        job.cancel()
        if (conn != null && !conn.closed && !syncId.isNullOrBlank()) {
            ioScope.launch {
                runCatching {
                    conn.sendJson(JSONObject().put("type", "sync_abort").put("syncId", syncId))
                }
            }
        }
    }

    fun dismissSyncBlockedDialog() {
        syncBlockedDialog = null
    }

    // ---------------- 播放同步 ----------------

    private fun bindPlayer() {
        player.stateChangeListener = {
            onMain {
                protectedKey = player.current?.key
                if (syncActive()) {
                    val snap = player.currentSnapshot()
                    trackCurrentKey(snap.current?.key)
                    sendSnapshotAsync(snap)
                    schedulePrefetch(snap)
                }
            }
        }
        player.sourceReadyListener = { song -> onLocalSourceReady(song) }
        player.syncStartGate = { song -> shouldDeferTogetherStart(song) }
        player.syncStartBlockedListener = { syncBlockedDialog = togetherBlockedMessage() }
        player.playSongResolver = { song -> resolvePlayableSongForRemote(song) }
        player.queueSongMapper = { song -> mapSongForRemoteQueue(song) }
        player.remoteSongResolver = { song -> resolveRemoteSong(song) }
        player.onlineUrlResolver = { song -> requestOnlineUrl(song) }
        OnlineLyrics.remoteLyricProvider = { onlineId, remoteJson ->
            requestOnlineLyric(onlineId, remoteJson)
        }
        player.autoAdvanceAllowed = { autoAdvanceAllowed() }
        player.stats = stats
        player.statsLocalRecorder = { localStatsRecorder() }
        stats.onChange = { urgent -> sendStatsAsync(urgent) }
        FuriganaOverrides.onChange = { sendLyricsSyncAsync() }
        player.commandInterceptor = { cmd ->
            val conn = activeSession
            if (mode == InterconnectMode.Flow &&
                boundPeer != null &&
                conn != null &&
                outputDeviceId != deviceId
            ) {
                commandQueue.trySend(cmd)
                true
            } else {
                false
            }
        }
        updateOutputSilent()
    }

    /** 共享播放只由一端记录统计：流转看输出端，一起听看 leader（deviceId 字典序小的一侧） */
    private fun localStatsRecorder(): Boolean {
        val peer = boundPeer ?: return true
        val conn = activeSession ?: return true
        if (linkState != LinkState.Connected) return true
        return when (mode) {
            InterconnectMode.Independent -> true
            InterconnectMode.Flow -> outputDeviceId == deviceId
            InterconnectMode.Together -> deviceId < peer.deviceId
        }
    }

    private fun sendStatsAsync(urgent: Boolean) {
        val conn = activeSession ?: return
        if (conn.closed) return
        ioScope.launch {
            if (!urgent) delay(1200)
            if (conn.closed || activeSession !== conn) return@launch
            runCatching { conn.sendJson(statsMessage()) }
        runCatching { conn.sendJson(lyricsSyncMessage()) }
        runCatching { conn.sendJson(lyricsSyncMessage()) }
        }
    }

    private fun statsMessage(): JSONObject = JSONObject().apply {
        put("type", "stats_sync")
        put("origins", stats.exportOriginsJson())
    }

    /** 把本机编辑过的歌词覆盖发给当前对端；稍作延迟合并连续保存 */
    private fun sendLyricsSyncAsync() {
        val conn = activeSession ?: return
        if (conn.closed) return
        ioScope.launch {
            delay(300)
            if (conn.closed || activeSession !== conn) return@launch
            runCatching { conn.sendJson(lyricsSyncMessage()) }
        }
    }

    private fun lyricsSyncMessage(): JSONObject = JSONObject().apply {
        put("type", "lyrics_sync")
        put("overrides", FuriganaOverrides.exportForSync())
    }

    private fun togetherSyncActive(): Boolean {
        return boundPeer != null &&
            activeSession != null &&
            linkState == LinkState.Connected &&
            mode == InterconnectMode.Together
    }

    /** 桌面端连接都是局域网，本地歌曲可直接传给对端，无需改写在同步队列中剔除 */
    private fun mapSongForRemoteQueue(song: Song): Song {
        return song
    }

    /** 桌面端没有远程中继，局域网下所有本地歌曲都可以直接同步播放 */
    private fun resolvePlayableSongForRemote(song: Song): Song {
        return song
    }

    private fun trackCurrentKey(key: String?) {
        // 就绪 key 自带歌曲身份，旧 key 不会匹配新歌；这里只记录当前 key，
        // 不能在切歌时清空就绪状态，否则会把刚触发的 source_ready 抹掉
        trackedCurrentKey = key
    }

    private fun togetherBlockedMessage(): String {
        val peerName = boundPeer?.name?.trim().orEmpty().ifBlank { "对方设备" }
        val song = player.current
        val key = song?.let { syncKey(it) }
        val localReady = key != null && localReadyKey == key
        val peerReady = key != null && peerReadyKey == key
        return when {
            !localReady -> "当前设备未完成加载，无法开始播放"
            !peerReady -> "${peerName}未完成加载，无法开始播放"
            else -> "当前设备/对方设备未完成加载，无法开始播放"
        }
    }

    /** 初始快照优先级：正在播放 > 有当前歌曲 > 本端为该模式优选的同步端（Flow 输出端 / Together 客户端） */
    private fun snapshotInitialRank(playing: Boolean, hasCurrent: Boolean, preferred: Boolean): Int =
        (if (playing) 4 else 0) + (if (hasCurrent) 2 else 0) + (if (preferred) 1 else 0)

    private fun syncKey(song: Song): String {
        if (song.onlineId != null) return song.key
        val owner = song.ownerId ?: deviceId
        val prefix = "local:$owner:"
        return if (song.ownerId != null && song.key.startsWith(prefix)) {
            song.key
        } else {
            prefix + song.key
        }
    }

    private fun onLocalSourceReady(song: Song) {
        val key = syncKey(song)
        localReadyKey = key
        localReadySongKey = song.key
        if (!togetherSyncActive()) return
        val conn = activeSession ?: return
        ioScope.launch {
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "source_ready")
                    put("key", key)
                })
            }.onFailure {
                handleConnWriteFailure(conn, "发送 source_ready 失败: ${it.message}")
            }
        }
    }

    private fun shouldDeferTogetherStart(song: Song): Boolean {
        if (!togetherSyncActive()) return false
        val key = syncKey(song)
        return !(localReadyKey == key && peerReadyKey == key)
    }

    private fun syncActive(): Boolean {
        return boundPeer != null &&
            activeSession != null &&
            linkState == LinkState.Connected &&
            mode != InterconnectMode.Independent
    }

    private fun autoAdvanceAllowed(): Boolean {
        val peer = boundPeer ?: return true
        val conn = activeSession ?: return true
        if (conn.closed || linkState != LinkState.Connected) return true
        return when (mode) {
            InterconnectMode.Independent -> true
            InterconnectMode.Flow -> outputDeviceId == deviceId
            InterconnectMode.Together -> deviceId < peer.deviceId
        }
    }

    private fun updateOutputSilent() {
        val peer = boundPeer
        val silent = peer != null &&
            activeSession != null &&
            mode == InterconnectMode.Flow &&
            outputDeviceId != deviceId
        player.setPlaybackSilent(silent)
    }

    private fun sendSnapshotAsync(snapshot: PlaybackSnapshot) {
        val conn = activeSession ?: return
        val stamped = snapshot.copy(revision = ++outgoingRevision)
        ioScope.launch {
            runCatching { conn.sendJson(encodeSnapshot(stamped)) }
                .onFailure { handleConnWriteFailure(conn, "发送 sync_state 失败: ${it.message}") }
        }
    }

    private suspend fun sendCommand(conn: Connection, cmd: PlaybackCommand) {
        runCatching { conn.sendJson(encodeCommand(cmd)) }
    }

    private fun handleConnWriteFailure(conn: Connection, reason: String) {
        discoveryLog("conn write failure: $reason")
        onMain {
            if (activeSession === conn) {
                resetBoundStateSync(null)
                toast("连接已断开")
            }
            conn.close()
        }
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = ioScope.launch {
            while (isActive) {
                delay(1500)
                val tick: Triple<Connection, String, Long>? = withContext(Dispatchers.Main.immediate) {
                    val conn = activeSession ?: return@withContext null
                    val peer = boundPeer ?: return@withContext null
                    if (linkState != LinkState.Connected || mode == InterconnectMode.Independent) {
                        return@withContext null
                    }
                    val leader = when (mode) {
                        InterconnectMode.Flow -> outputDeviceId == deviceId
                        InterconnectMode.Together -> deviceId < peer.deviceId
                        InterconnectMode.Independent -> false
                    }
                    if (!leader) return@withContext null
                    val snap = player.currentSnapshot()
                    val cur = snap.current ?: return@withContext null
                    if (!snap.isPlaying) return@withContext null
                    Triple(conn, syncKey(cur), snap.positionMs)
                }
                if (tick != null) {
                    runCatching {
                        tick.first.sendJson(JSONObject().apply {
                            put("type", "sync_position")
                            put("key", tick.second)
                            put("positionMs", tick.third)
                        })
                    }
                }
            }
        }
    }

    /** 解除绑定后的统一清理（需在主线程调用） */
    private fun resetBoundStateSync(closeConnection: Connection?) {
        discoveryLog("resetBoundState active=${activeSession != null} link=$linkState bound=${boundPeer?.deviceId}")
        // 流转/一起听模式下真正断开已建立的会话时，两侧都自动暂停；独立模式不干涉播放
        val pauseOnDisconnect = activeSession != null &&
            (mode == InterconnectMode.Flow || mode == InterconnectMode.Together)
        // 断开前先暂停：此刻连接仍在，本机暂停会顺带发出一次 isPlaying=false 的快照，
        // 让对端即使还没收到 unbind 也能立刻停住，避免断开瞬间两边同时出声
        if (pauseOnDisconnect) player.pauseForSync()
        activeSession = null
        linkState = LinkState.Disconnected
        linkLatencyMs = null
        pendingPingSeq = -1L
        pingJob?.cancel()
        pingJob = null
        boundPeer = null
        mode = InterconnectMode.Independent
        outputDeviceId = deviceId
        persistConfig()
        reconnectJob?.cancel()
        reconnectJob = null
        pairJob?.cancel()
        pairJob = null
        pairConnection?.close()
        pairConnection = null
        incomingPairConnection?.close()
        incomingPairConnection = null
        incomingPair = null
        outgoingPair = null
        searchingActive = false
        searchJob?.cancel()
        searchJob = null
        runCatching { searchSocket?.close() }
        searchSocket = null
        searching = false
        searchDevices = emptyList()
        // 清理完成后再确保一次暂停状态（防止清理期间有延迟回调把播放重新拉起来）
        if (pauseOnDisconnect) {
            player.pauseForSync()
            player.clearDeferredSyncStart()
        }
        player.setPlaybackSilent(false)
        protectedKey = null
        outgoingRevision = 0L
        lastRemoteRevision = -1L
        trackedCurrentKey = null
        localReadyKey = null
        localReadySongKey = null
        peerReadyKey = null
        syncBlockedDialog = null
        trustIncomingPair = false
        failPendingOnlineRequests()
        abortIncomingSync(null)
        pendingSyncResult?.let {
            if (!it.isCompleted) it.complete(JSONObject().put("ok", false).put("message", "连接已断开"))
        }
        pendingSyncResult = null
        pendingSyncInventory?.let {
            if (!it.isCompleted) it.complete(JSONObject().put("ok", false))
        }
        pendingSyncInventory = null
        syncProgress = null
        failAllPendingFiles()
        clearIncomingTransfers()
        clearCache()
        if (closeConnection != null) {
            ioScope.launch { closeConnection.close() }
        }
    }

    private fun safeSend(conn: Connection, obj: JSONObject): Boolean {
        return try {
            conn.sendJson(obj)
            true
        } catch (_: Throwable) {
            conn.close()
            false
        }
    }

    private fun generateCode(): String {
        val builder = StringBuilder(6)
        repeat(6) { builder.append(CODE_CHARS[rng.nextInt(CODE_CHARS.length)]) }
        return builder.toString()
    }

    // ---------------- 服务端 ----------------

    private fun ensureServer() {
        if (serverJob?.isActive == true) return
        serverWanted = true
        serverJob = ioScope.launch {
            while (isActive && serverWanted) {
                val socket = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(SERVER_PORT))
                    }
                } catch (_: Throwable) {
                    delay(1500)
                    continue
                }
                serverSocket = socket
                try {
                    while (isActive && serverWanted) {
                        val client = try {
                            socket.accept()
                        } catch (_: Throwable) {
                            if (!isActive || !serverWanted) break
                            continue
                        }
                        ioScope.launch { handleIncoming(client) }
                    }
                } finally {
                    runCatching { socket.close() }
                    if (serverSocket === socket) serverSocket = null
                }
            }
        }
    }

    private fun stopServer() {
        serverWanted = false
        serverJob?.cancel()
        serverJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private suspend fun handleIncoming(socket: Socket) {
        val conn = Connection(socket)
        try {
            socket.soTimeout = 15_000
            val frame = conn.readFrame() ?: run {
                conn.close()
                return
            }
            val obj = (frame as? Frame.Json)?.obj ?: run {
                conn.close()
                return
            }
            when (obj.optString("type")) {
                "hello" -> handleHello(conn, socket, obj)
                "pair_request" -> handlePairAsServer(conn, socket, obj)
                else -> conn.close()
            }
            } catch (t: Throwable) {
                discoveryLog("handleIncoming error: ${t.message}")
                conn.close()
            }
        }

    private suspend fun handleHello(conn: Connection, socket: Socket, obj: JSONObject) {
        val peer = boundPeer
        val senderId = obj.optString("deviceId")
        val secret = obj.optString("secret")
        if (peer == null || peer.isClient || senderId != peer.deviceId || secret != peer.secret) {
            runCatching { conn.sendJson(JSONObject().put("type", "hello_fail")) }
            conn.close()
            return
        }
        socket.soTimeout = 0
        runCatching { conn.sendJson(JSONObject().put("type", "hello_ok")) }
        attachSession(conn, clientSide = false, newBinding = null)
    }

    private suspend fun handlePairAsServer(conn: Connection, socket: Socket, obj: JSONObject) {
        val reqDeviceId = obj.optString("deviceId")
        val reqName = obj.optString("name").ifBlank { "其他设备" }
        val reqPort = obj.optInt("port", SERVER_PORT)
        val secret = obj.optString("secret")
        if (reqDeviceId.isBlank() || secret.isBlank()) {
            conn.close()
            return
        }
        val allowedByMyDevice = myDevice != null && reqDeviceId == myDevice?.deviceId
        if ((!discoverable && !allowedByMyDevice && !tempDiscoveryActive()) || boundPeer != null) {
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "pair_result")
                        .put("ok", false)
                        .put("error", "declined")
                )
            }
            conn.close()
            return
        }
        // 已允许免密连接的设备，或对方明确发起“我的设备”绑定：不弹验证码，直接完成配对
        val isTrusted = withContext(Dispatchers.Main.immediate) {
            trustedDevices.any { it.deviceId == reqDeviceId }
        }
        val wantsMyDevice = obj.optBoolean("myDevice", false)
        val currentMyDevice = withContext(Dispatchers.Main.immediate) { myDevice }
        val canBindMyDevice = wantsMyDevice &&
            (currentMyDevice == null || currentMyDevice.deviceId == reqDeviceId)
        if (isTrusted || canBindMyDevice) {
            val host = socket.inetAddress?.hostAddress.orEmpty()
            val binding = BoundPeer(
                deviceId = reqDeviceId,
                name = reqName,
                host = host,
                port = reqPort,
                isClient = false,
                secret = secret
            )
            withContext(Dispatchers.Main.immediate) {
                addTrustedDevice(reqDeviceId, reqName)
                if (canBindMyDevice) {
                    myDevice = MyDevice(
                        reqDeviceId,
                        myDeviceDisplayName(reqDeviceId, reqName),
                        host,
                        reqPort
                    )
                    persistConfig()
                    startNetworkWatch()
                }
            }
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "pair_result")
                        .put("ok", true)
                        .put("deviceId", deviceId)
                        .put("name", deviceName)
                )
            }
            socket.soTimeout = 0
            attachSession(conn, clientSide = false, newBinding = binding)
            return
        }
        val code = generateCode()
        incomingPairConnection = conn
        onMain {
            trustIncomingPair = false
            incomingPair = IncomingPair(reqName, code)
        }
        runCatching { conn.sendJson(JSONObject().put("type", "pair_ready")) }
        socket.soTimeout = 120_000
        var verified = false
        try {
            while (currentCoroutineContext().isActive && !verified) {
                val frame = conn.readFrame() ?: break
                val msg = (frame as? Frame.Json)?.obj ?: break
                when (msg.optString("type")) {
                    "pair_verify" -> {
                        val given = msg.optString("code").trim().uppercase(Locale.ROOT)
                        if (given == code) {
                            val host = socket.inetAddress?.hostAddress.orEmpty()
                            val binding = BoundPeer(
                                deviceId = reqDeviceId,
                                name = reqName,
                                host = host,
                                port = reqPort,
                                isClient = false,
                                secret = secret
                            )
                            withContext(Dispatchers.Main.immediate) {
                                val remember = trustIncomingPair
                                trustIncomingPair = false
                                incomingPair = null
                                if (incomingPairConnection === conn) incomingPairConnection = null
                                if (remember) addTrustedDevice(reqDeviceId, reqName)
                            }
                            runCatching {
                                conn.sendJson(
                                    JSONObject()
                                        .put("type", "pair_result")
                                        .put("ok", true)
                                        .put("deviceId", deviceId)
                                        .put("name", deviceName)
                                )
                            }
                            socket.soTimeout = 0
                            verified = true
                            attachSession(conn, clientSide = false, newBinding = binding)
                        } else {
                            runCatching {
                                conn.sendJson(
                                    JSONObject()
                                        .put("type", "pair_result")
                                        .put("ok", false)
                                        .put("error", "wrong_code")
                                )
                            }
                        }
                    }
                    "pair_cancel" -> break
                    else -> Unit
                }
            }
        } finally {
            if (!verified) {
                if (incomingPairConnection === conn) incomingPairConnection = null
                onMain {
                    incomingPair = null
                    trustIncomingPair = false
                }
                runCatching {
                    conn.sendJson(
                        JSONObject()
                            .put("type", "pair_result")
                            .put("ok", false)
                            .put("error", "cancelled")
                    )
                }
                conn.close()
            }
        }
    }

    // ---------------- 发现与配对（对外操作） ----------------

    /** 进入互联页时设为 true，离开时设为 false */
    private fun discoveryLog(message: String) {
        runCatching {
            synchronized(discoveryLogLock) {
                val file = File(AppPaths.dataDir, "interconnect_debug.log")
                if (file.length() > 512L * 1024L) file.writeText("")
                file.appendText("${System.currentTimeMillis()} desktop $message\n")
            }
        }
    }

    fun setDiscoverable(value: Boolean) {
        discoveryLog("setDiscoverable called value=$value current=$discoverable boundPeer=${boundPeer?.deviceId} link=$linkState active=${activeSession != null}")
        if (discoverable == value) return
        discoverable = value
        onMain { discoverableEnabled = value }
        if (value) {
            // 重启恢复出来但实际未连接的旧绑定会阻塞局域网发现和配对，进入互联页先清掉
            clearStaleBindingIfDisconnected()
            ensureServer()
            startResponder()
        } else {
            stopResponder()
            cancelIncomingPair()
            cancelOutgoingPair()
            stopSearching()
            if (myDevice != null) {
                // 绑定了“我的设备”时保留服务端和发现应答，方便对方在同一局域网自动连接
                ensureServer()
                startResponder()
            } else if (boundPeer?.isClient != false) {
                // 作为服务端绑定时保留监听，供对方重连；客户端或未绑定时不再占用端口
                stopServer()
            }
        }
    }

    fun startSearching() {
        if (searchingActive) return
        discoveryLog("search start deviceId=$deviceId")
        searchingActive = true
        onMain {
            searching = true
            searchDevices = emptyList()
        }
        val discovered = LinkedHashMap<String, DiscoveredDevice>()
        val lastSeen = HashMap<String, Long>()
        searchJob?.cancel()
        searchJob = ioScope.launch {
            val socket = try {
                DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 250
                }
            } catch (t: Throwable) {
                discoveryLog("search socket create failed: ${t.message}")
                searchingActive = false
                onMain { searching = false }
                return@launch
            }
            searchSocket = socket
            val buffer = ByteArray(2048)
            var lastUnicastSend = 0L
            try {
                var lastSend = 0L
                while (isActive && searchingActive) {
                    val now = System.currentTimeMillis()
                    var probeBytes: ByteArray? = null
                    if (now - lastSend > 1500L) {
                        lastSend = now
                        val probe = JSONObject()
                            .put("type", "discover")
                            .put("deviceId", deviceId)
                            .toString()
                            .toByteArray(Charsets.UTF_8)
                        probeBytes = probe
                        sendDiscovery(socket, probe)
                    }
                    // 部分路由器会隔离广播包或设备上有 VPN 干扰广播，额外用同网段单播探测兜底
                    if (now - lastUnicastSend > 4000L) {
                        lastUnicastSend = now
                        val probe = probeBytes ?: JSONObject()
                            .put("type", "discover")
                            .put("deviceId", deviceId)
                            .toString()
                            .toByteArray(Charsets.UTF_8)
                        sendUnicastDiscovery(socket, probe)
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        val stale = lastSeen.filterValues { now - it > 10_000L }.keys
                        if (stale.isNotEmpty()) {
                            stale.forEach {
                                discovered.remove(it)
                                lastSeen.remove(it)
                            }
                            val list = discovered.values.sortedBy { it.name }
                            onMain { if (searchingActive) searchDevices = list }
                        }
                        continue
                    } catch (_: Throwable) {
                        if (!isActive || !searchingActive) break else continue
                    }
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    val type = obj.optString("type")
                    if (type != "offer") {
                        discoveryLog("search ignore type=$type from=${packet.address?.hostAddress}:${packet.port}")
                        continue
                    }
                    val id = obj.optString("deviceId")
                    if (id.isBlank() || id == deviceId) {
                        discoveryLog("search skip offer id=$id self=$deviceId")
                        continue
                    }
                    val host = packet.address?.hostAddress ?: continue
                    val port = obj.optInt("port", SERVER_PORT)
                    val name = obj.optString("name").ifBlank { "其他设备" }
                    discoveryLog("search offer id=$id name=$name host=$host port=$port")
                    lastSeen[id] = System.currentTimeMillis()
                    val prev = discovered[id]
                    if (prev == null || prev.name != name || prev.host != host || prev.port != port) {
                        discovered[id] = DiscoveredDevice(id, name, host, port)
                        val list = discovered.values.sortedBy { it.name }
                        onMain { if (searchingActive) searchDevices = list }
                    }
                }
            } finally {
                runCatching { socket.close() }
                if (searchSocket === socket) searchSocket = null
            }
        }
    }

    fun stopSearching() {
        if (!searchingActive && searchJob == null) return
        searchingActive = false
        searchJob?.cancel()
        searchJob = null
        runCatching { searchSocket?.close() }
        searchSocket = null
        onMain {
            searching = false
            searchDevices = emptyList()
        }
    }

    private fun sendDiscovery(socket: DatagramSocket, bytes: ByteArray) {
        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets.add(InetAddress.getByName("255.255.255.255")) }
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (address in iface.interfaceAddresses) {
                    address.broadcast?.let { targets.add(it) }
                }
            }
        }
        val targetText = targets.joinToString(",") { it.hostAddress.orEmpty() }
        if (targetText != lastDiscoveryTargets) {
            lastDiscoveryTargets = targetText
            discoveryLog("search targets=$targetText")
        }
        for (target in targets) {
            runCatching {
                socket.send(DatagramPacket(bytes, bytes.size, target, DISCOVERY_PORT))
            }.onFailure {
                discoveryLog("search send -> ${target.hostAddress} failed: ${it.message}")
            }
        }
    }

    /** 发送同网段单播发现包，绕过路由器对局域网广播的隔离 */
    private fun sendUnicastDiscovery(socket: DatagramSocket, bytes: ByteArray) {
        val targets = LinkedHashSet<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val addr = ia.address
                    if (addr !is Inet4Address) continue
                    val ip = addr.address.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) }.toInt()
                    val prefix = ia.networkPrefixLength.toInt().coerceIn(0, 32)
                    val start: Long
                    val end: Long
                    if (prefix >= 24) {
                        val mask = if (prefix == 32) -1 else (-1 shl (32 - prefix))
                        val network = ip and mask
                        val broadcast = network or mask.inv()
                        start = (network.toLong() and 0xFFFFFFFFL) + 1L
                        end = (broadcast.toLong() and 0xFFFFFFFFL) - 1L
                    } else {
                        val base = (ip and -256).toLong() and 0xFFFFFFFFL
                        start = base + 1L
                        end = base + 254L
                    }
                    val own = ip.toLong() and 0xFFFFFFFFL
                    var value = start
                    while (value <= end) {
                        if (value != own && value <= 0xFFFFFFFFL) {
                            val raw = byteArrayOf(
                                (value ushr 24).toByte(),
                                (value ushr 16).toByte(),
                                (value ushr 8).toByte(),
                                value.toByte()
                            )
                            runCatching { InetAddress.getByAddress(raw) }.getOrNull()?.let { targets.add(it) }
                        }
                        value += 1L
                    }
                }
            }
        }
        var sent = 0
        var failed = 0
        for (target in targets) {
            runCatching {
                socket.send(DatagramPacket(bytes, bytes.size, target, DISCOVERY_PORT))
                sent += 1
            }.onFailure { failed += 1 }
        }
        if (targets.isNotEmpty()) {
            discoveryLog("search unicast probe sent=$sent failed=$failed")
        }
    }

    private fun startResponder() {
        if (responderJob?.isActive == true) return
        discoveryLog("responder start deviceId=$deviceId")
        responderJob = ioScope.launch {
            while (isActive && (discoverable || myDevice != null)) {
                val socket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress(DISCOVERY_PORT))
                    }
                } catch (t: Throwable) {
                    discoveryLog("responder bind port=$DISCOVERY_PORT failed: ${t.message}")
                    delay(1200)
                    continue
                }
                discoveryLog("responder bind ok port=$DISCOVERY_PORT")
                responderSocket = socket
                // 取消/条件失效可能发生在 bind 与赋值之间，补偿关闭避免泄漏阻塞的协程
                if (!isActive || (!discoverable && myDevice == null)) {
                    runCatching { socket.close() }
                    if (responderSocket === socket) responderSocket = null
                    break
                }
                try {
                    val buffer = ByteArray(2048)
                    while (isActive && (discoverable || myDevice != null)) {
                        // 阻塞等待：不再用 500ms 超时轮询唤醒；退出时由 stopResponder 关闭 socket 打断
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        } catch (_: Throwable) {
                            break
                        }
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                        val type = obj.optString("type")
                        if (type != "discover") {
                            discoveryLog("responder ignore type=$type from=${packet.address?.hostAddress}:${packet.port}")
                            continue
                        }
                        val senderId = obj.optString("deviceId")
                        if (boundPeer != null) {
                            discoveryLog("responder skip discover from=$senderId boundPeer=${boundPeer?.deviceId}")
                            continue
                        }
                        if (senderId == deviceId) {
                            discoveryLog("responder skip self discover")
                            continue
                        }
                        if (!discoverable && !tempDiscoveryActive() && senderId != myDevice?.deviceId) {
                            discoveryLog("responder skip discover from=$senderId not my device")
                            continue
                        }
                        val reply = JSONObject()
                            .put("type", "offer")
                            .put("deviceId", deviceId)
                            .put("name", deviceName)
                            .put("port", SERVER_PORT)
                            .toString()
                            .toByteArray(Charsets.UTF_8)
                        runCatching {
                            socket.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
                        }.onSuccess {
                            discoveryLog("responder offer sent to=${packet.address?.hostAddress}:${packet.port} for=$senderId")
                        }.onFailure {
                            discoveryLog("responder offer send failed: ${it.message}")
                        }
                    }
                } finally {
                    runCatching { socket.close() }
                    if (responderSocket === socket) responderSocket = null
                }
            }
        }
    }

    private fun stopResponder() {
        responderJob?.cancel()
        responderJob = null
        runCatching { responderSocket?.close() }
        responderSocket = null
    }

    fun requestPair(
        device: DiscoveredDevice,
        asMyDevice: Boolean = false,
        silent: Boolean = false
    ) {
        if (boundPeer != null || outgoingPair != null || pairJob?.isActive == true) return
        val secret = UUID.randomUUID().toString()
        if (!silent) onMain { outgoingPair = OutgoingPair(device, ready = false) }
        pairJob?.cancel()
        pairJob = ioScope.launch {
            val socket = try {
                Socket().apply {
                    connect(InetSocketAddress(device.host, device.port), if (silent) 2000 else 5000)
                    soTimeout = 15_000
                    tcpNoDelay = true
                }
            } catch (_: Throwable) {
                if (!silent) {
                    onMain {
                        if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                    }
                    toast("无法连接对方设备")
                }
                return@launch
            }
            val conn = Connection(socket)
            pairConnection = conn
            var verified = false
            var endedReason: String? = null
            try {
                conn.sendJson(
                    JSONObject()
                        .put("type", "pair_request")
                        .put("deviceId", deviceId)
                        .put("name", deviceName)
                        .put("port", SERVER_PORT)
                        .put("secret", secret)
                        .put("myDevice", asMyDevice)
                )
                while (isActive && !verified) {
                    val frame = conn.readFrame() ?: break
                    val msg = (frame as? Frame.Json)?.obj ?: break
                    when (msg.optString("type")) {
                        "pair_ready" -> {
                            if (silent) {
                                endedReason = "对方未允许免密连接"
                                break
                            }
                            runCatching { socket.soTimeout = 0 }
                            onMain {
                                if (outgoingPair?.device?.deviceId == device.deviceId) {
                                    outgoingPair = outgoingPair?.copy(
                                        ready = true,
                                        submitting = false,
                                        error = null
                                    )
                                }
                            }
                        }
                        "pair_result" -> {
                            if (msg.optBoolean("ok", false)) {
                                val host = socket.inetAddress?.hostAddress ?: device.host
                                val peerName = msg.optString("name").ifBlank { device.name }
                                val peerId = msg.optString("deviceId").ifBlank { device.deviceId }
                                val binding = BoundPeer(
                                    deviceId = peerId,
                                    name = peerName,
                                    host = host,
                                    port = device.port,
                                    isClient = true,
                                    secret = secret
                                )
                                socket.soTimeout = 0
                                verified = true
                                attachSession(conn, clientSide = true, newBinding = binding)
                            } else {
                                when (msg.optString("error")) {
                                    "wrong_code" -> onMain {
                                        if (outgoingPair?.device?.deviceId == device.deviceId) {
                                            outgoingPair = outgoingPair?.copy(
                                                submitting = false,
                                                error = "验证码不正确，请重新输入"
                                            )
                                        }
                                    }
                                    "declined" -> endedReason = "对方设备不在互联页或拒绝连接"
                                    "cancelled" -> endedReason = "对方已取消连接"
                                    else -> endedReason = "连接失败"
                                }
                                if (endedReason != null) break
                            }
                        }
                        "pair_cancel" -> {
                            endedReason = "对方已取消连接"
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                if (isActive) endedReason = "连接失败：${t.message ?: "未知错误"}"
            } finally {
                if (pairConnection === conn) pairConnection = null
                if (!verified) {
                    runCatching { conn.close() }
                    if (!silent) {
                        onMain {
                            if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                        }
                        if (endedReason != null) toast(endedReason)
                    }
                }
            }
        }
    }

    fun submitPairCode(code: String) {
        val current = outgoingPair ?: return
        val trimmed = code.trim().uppercase(Locale.ROOT)
        if (!current.ready || current.submitting) {
            onMain {
                if (outgoingPair?.device?.deviceId == current.device.deviceId) {
                    outgoingPair = outgoingPair?.copy(error = "请输入 6 位验证码")
                }
            }
            return
        }
        if (trimmed.length != 6) {
            onMain {
                if (outgoingPair?.device?.deviceId == current.device.deviceId) {
                    outgoingPair = outgoingPair?.copy(error = "请输入 6 位验证码")
                }
            }
            return
        }
        onMain {
            if (outgoingPair?.device?.deviceId == current.device.deviceId) {
                outgoingPair = outgoingPair?.copy(submitting = true, error = null)
            }
        }
        val conn = pairConnection
        if (conn == null) {
            onMain { outgoingPair = current.copy(error = "连接已断开") }
            return
        }
        ioScope.launch {
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "pair_verify")
                        .put("code", trimmed)
                )
            }.onFailure {
                onMain {
                    if (outgoingPair?.device?.deviceId == current.device.deviceId) {
                        outgoingPair = null
                    }
                }
            }
        }
    }

    fun cancelOutgoingPair() {
        // 只取消“用户可见的发起配对”；静默的“我的设备”自动连接没有 outgoingPair，
        // 不能在页面/状态变化时被误取消（会打断 attachSession 导致刚连上就断开）
        if (outgoingPair == null) return
        onMain { outgoingPair = null }
        pairJob?.cancel()
        pairJob = null
        val conn = pairConnection
        pairConnection = null
        if (conn != null) {
            ioScope.launch {
                runCatching { conn.sendJson(JSONObject().put("type", "pair_cancel")) }
                conn.close()
            }
        }
    }

    fun cancelIncomingPair() {
        val had = incomingPair != null
        onMain {
            incomingPair = null
            trustIncomingPair = false
        }
        val conn = incomingPairConnection
        incomingPairConnection = null
        if (conn != null) {
            ioScope.launch {
                if (had) {
                    runCatching {
                        conn.sendJson(
                            JSONObject()
                                .put("type", "pair_result")
                                .put("ok", false)
                                .put("error", "cancelled")
                        )
                    }
                }
                conn.close()
            }
        }
    }

    // ---------------- 连接会话 ----------------

    private suspend fun attachSession(conn: Connection, clientSide: Boolean, newBinding: BoundPeer?) {
        discoveryLog("attachSession clientSide=$clientSide peer=${newBinding?.name ?: boundPeer?.name}")
        // 一次成功连接全局只记 1 次：只由发起连接的客户端一侧计数
        if (clientSide) stats.incrementConnect()
        val snapshotToSend: PlaybackSnapshot? = withContext(Dispatchers.Main.immediate) {
            if (newBinding != null) {
                boundPeer = newBinding
                mode = InterconnectMode.Flow
                // 与安卓端一致：显示验证码的服务端用本机输出，发起连接的客户端默认输出到对方
                outputDeviceId = if (newBinding.isClient) newBinding.deviceId else deviceId
                persistConfig()
                toast("已与「${newBinding.name}」互联")
            }
            val old = activeSession
            if (old != null && old !== conn) old.close()
            activeSession = conn
            linkState = LinkState.Connected
            linkLatencyMs = null
            pendingPingSeq = -1L
            outgoingPair = null
            incomingPair = null
            trustIncomingPair = false
            if (pairConnection === conn) pairConnection = null
            if (incomingPairConnection === conn) incomingPairConnection = null
            protectedKey = player.current?.key
            lastRemoteRevision = -1L
            trackedCurrentKey = player.current?.key
            localReadyKey = null
            localReadySongKey = null
            peerReadyKey = null
            updateOutputSilent()
            // 流转/一起听连接时两端都发初始快照，由接收端按模式与双方状态决定采用哪一端
            val send = mode != InterconnectMode.Independent
            if (send) player.currentSnapshot().copy(revision = ++outgoingRevision) else null
        }
        ioScope.launch { readActiveLoop(conn) }
        startPingLoop(conn)
        startPositionTicker()
        // 连上“我的设备”时更新地址并同步双向绑定状态
        val myPeer = withContext(Dispatchers.Main.immediate) {
            val peer = boundPeer
            val mine = myDevice
            if (peer != null && mine != null && peer.deviceId == mine.deviceId) {
                val displayName = myDeviceDisplayName(mine.deviceId, peer.name)
                if (mine.host != peer.host || mine.port != peer.port || mine.name != displayName) {
                    myDevice = mine.copy(host = peer.host, port = peer.port, name = displayName)
                    persistConfig()
                }
                peer
            } else null
        }
        if (myPeer != null) {
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "my_device_set")
                        .put("deviceId", deviceId)
                        .put("name", deviceName)
                )
            }
        }
        if (snapshotToSend != null) {
            runCatching { conn.sendJson(encodeSnapshot(snapshotToSend).put("initial", true)) }
            schedulePrefetch(snapshotToSend)
        }
        // 连接成功后交换统计数据：离线期间的记录按 origin 合并，幂等不重复
        runCatching { conn.sendJson(statsMessage()) }
        runCatching { conn.sendJson(lyricsSyncMessage()) }
        // 以 Together 重连/新连上时双方都需要重新完成一次就绪握手
        withContext(Dispatchers.Main.immediate) {
            if (activeSession === conn && mode == InterconnectMode.Together) {
                player.notifySourceReadyAgain()
            }
        }
    }

    private suspend fun readActiveLoop(conn: Connection) {
        try {
            while (currentCoroutineContext().isActive) {
                val frame = conn.readFrame()
                if (frame == null) {
                    discoveryLog("readActiveLoop EOF closed=${conn.closed}")
                    break
                }
                // 单条消息处理失败只忽略该条，避免一条异常消息直接断开整条连接
                try {
                    when (frame) {
                        is Frame.Json -> handleActiveMessage(conn, frame.obj)
                        is Frame.Chunk -> {
                            // 区分远程歌曲文件传输与桌面端旧版整库同步的分块
                            if (incomingTransfers.containsKey(frame.transferId)) {
                                handleFileChunk(frame)
                            } else {
                                handleSyncChunk(conn, frame)
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    discoveryLog("handleActiveMessage error type=${(frame as? Frame.Json)?.obj?.optString("type")}: ${t.message}")
                }
            }
        } finally {
            discoveryLog("readActiveLoop exit closed=${conn.closed} active=${activeSession === conn}")
            conn.close()
            onMain {
                if (activeSession === conn) {
                    resetBoundStateSync(null)
                    toast("连接已断开")
                }
            }
        }
    }

    private suspend fun handleActiveMessage(conn: Connection, msg: JSONObject) {
        when (msg.optString("type")) {
            "sync_state" -> {
                val snapshot = decodeSnapshot(msg)
                if (snapshot.revision <= lastRemoteRevision) return
                val initial = msg.optBoolean("initial", false)
                var applied = false
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn && mode != InterconnectMode.Independent) {
                        val accept = if (initial) {
                            // 连接时的初始快照：正在播放 > 有当前歌曲 > 优选的同步端（流转输出端 / 一起听客户端）
                            val localSnap = player.currentSnapshot()
                            val localPreferred = if (mode == InterconnectMode.Flow) {
                                outputDeviceId == deviceId
                            } else {
                                boundPeer?.isClient == true
                            }
                            val localRank = snapshotInitialRank(
                                localSnap.isPlaying,
                                localSnap.current != null,
                                localPreferred
                            )
                            val remoteRank = snapshotInitialRank(
                                snapshot.isPlaying,
                                snapshot.current != null,
                                !localPreferred
                            )
                            discoveryLog(
                                "sync_state initial compare rev=${snapshot.revision} local=$localRank remote=$remoteRank mode=$mode preferred=$localPreferred"
                            )
                            remoteRank > localRank
                        } else {
                            true
                        }
                        if (accept && snapshot.revision > lastRemoteRevision) {
                            lastRemoteRevision = snapshot.revision
                            trackCurrentKey(snapshot.current?.key)
                            protectedKey = snapshot.current?.key
                            player.applyRemoteSnapshot(snapshot)
                            applied = true
                            discoveryLog(
                                "sync_state apply rev=${snapshot.revision} key=${snapshot.current?.key} playing=${snapshot.isPlaying} mode=$mode initial=$initial"
                            )
                        }
                    }
                }
                if (applied) schedulePrefetch(snapshot)
            }

            "stats_sync" -> {
                val origins = msg.optJSONObject("origins") ?: return
                withContext(Dispatchers.Main.immediate) {
                    stats.mergeFromJson(origins)
                }
            }

            "lyrics_sync" -> {
                val overrides = msg.optJSONObject("overrides") ?: return
                withContext(Dispatchers.Main.immediate) {
                    FuriganaOverrides.mergeFromSync(overrides)
                }
            }

            "source_ready" -> {
                val key = msg.optString("key")
                if (key.isBlank()) return
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn && mode == InterconnectMode.Together) {
                        peerReadyKey = key
                        if (localReadyKey == key) {
                            localReadySongKey?.let { player.allowDeferredStart(it) }
                        }
                    }
                }
            }

            "playback_command" -> {
                val cmd = decodeCommand(msg)
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn &&
                        mode == InterconnectMode.Flow &&
                        outputDeviceId == deviceId
                    ) {
                        player.applyRemoteCommand(cmd)
                    }
                }
            }

            "sync_position" -> {
                val key = msg.optString("key")
                val pos = msg.optLong("positionMs")
                withContext(Dispatchers.Main.immediate) {
                    val current = player.current
                    if (activeSession === conn && current != null && syncKey(current) == key) {
                        player.applyRemotePosition(current.key, pos)
                    }
                }
            }

            "ping" -> {
                val seq = msg.optLong("seq", -1L)
                val sentAt = msg.optLong("t", 0L)
                ioScope.launch {
                    safeSend(
                        conn,
                        JSONObject()
                            .put("type", "pong")
                            .put("seq", seq)
                            .put("t", sentAt)
                    )
                }
            }

            "pong" -> {
                val seq = msg.optLong("seq", -1L)
                val sentAt = msg.optLong("t", 0L)
                if (seq == pendingPingSeq && sentAt == pendingPingSentAt) {
                    val latency = (System.currentTimeMillis() - sentAt)
                        .coerceIn(0L, 9999L)
                        .toInt()
                    pendingPingSeq = -1L
                    onMain { if (activeSession === conn) linkLatencyMs = latency }
                }
            }

            "mode_changed" -> {
                val newMode = InterconnectMode.entries.firstOrNull {
                    it.name == msg.optString("mode")
                } ?: InterconnectMode.Independent
                val newOutput = msg.optString("outputDeviceId")
                val snapshot = msg.optJSONObject("snapshot")?.let { decodeSnapshot(it) }
                var appliedSnapshot: PlaybackSnapshot? = null
                var notifyReady = false
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        mode = newMode
                        if (newMode != InterconnectMode.Together) {
                            localReadyKey = null
                            localReadySongKey = null
                            peerReadyKey = null
                        } else {
                            peerReadyKey = null
                            notifyReady = true
                        }
                        outputDeviceId = resolveOutputDevice(newOutput)
                        persistConfig()
                        updateOutputSilent()
                        if (snapshot != null && snapshot.revision > lastRemoteRevision) {
                            lastRemoteRevision = snapshot.revision
                            trackCurrentKey(snapshot.current?.key)
                            protectedKey = snapshot.current?.key
                            player.applyRemoteSnapshot(snapshot)
                            appliedSnapshot = snapshot
                        }
                        // 本地源可能早已加载好但就绪 key 在切模式时被清过，这里重新通知并补发
                        if (notifyReady) player.notifySourceReadyAgain()
                    }
                }
                if (appliedSnapshot != null) schedulePrefetch(appliedSnapshot)
            }

            "output_changed" -> {
                val newOutput = msg.optString("outputDeviceId")
                val snapshot = msg.optJSONObject("snapshot")?.let { decodeSnapshot(it) }
                var appliedSnapshot: PlaybackSnapshot? = null
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        outputDeviceId = resolveOutputDevice(newOutput)
                        persistConfig()
                        updateOutputSilent()
                        if (snapshot != null && snapshot.revision > lastRemoteRevision) {
                            lastRemoteRevision = snapshot.revision
                            trackCurrentKey(snapshot.current?.key)
                            protectedKey = snapshot.current?.key
                            player.applyRemoteSnapshot(snapshot)
                            appliedSnapshot = snapshot
                        }
                    }
                }
                if (appliedSnapshot != null) schedulePrefetch(appliedSnapshot)
            }

            "my_device_set" -> {
                val id = msg.optString("deviceId")
                val name = msg.optString("name").ifBlank { "其他设备" }
                if (id.isNotBlank()) {
                    withContext(Dispatchers.Main.immediate) {
                        if (activeSession === conn) {
                            addTrustedDevice(id, name)
                            val current = myDevice
                            if (current == null || current.deviceId == id) {
                                val peer = boundPeer
                                myDevice = MyDevice(
                                    deviceId = id,
                                    name = if (current?.deviceId == id) current.name else myDeviceDisplayName(id, name),
                                    host = if (peer?.deviceId == id) peer.host else current?.host.orEmpty(),
                                    port = if (peer?.deviceId == id) peer.port else current?.port ?: SERVER_PORT
                                )
                                persistConfig()
                                startNetworkWatch()
                            }
                        }
                    }
                }
            }

            "my_device_clear" -> {
                val id = msg.optString("deviceId")
                if (id.isNotBlank()) {
                    withContext(Dispatchers.Main.immediate) {
                        if (activeSession === conn && myDevice?.deviceId == id) {
                            myDevice = null
                            persistConfig()
                            networkWatchJob?.cancel()
                            networkWatchJob = null
                            if (!discoverable) stopResponder()
                        }
                    }
                }
            }

            "unbind" -> {
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        resetBoundStateSync(null)
                        toast("对方已断开连接")
                    }
                }
                conn.close()
            }

            "online_url_result" -> {
                val id = msg.optInt("id", -1)
                val url = if (msg.isNull("url")) null else msg.optString("url").takeIf { it.isNotBlank() }
                pendingOnlineUrls.remove(id)?.let { if (!it.isCompleted) it.complete(url) }
            }

            "online_lyric_result" -> {
                val id = msg.optInt("id", -1)
                val lyric = if (msg.isNull("lyric")) null else msg.optString("lyric").takeIf { it.isNotBlank() }
                pendingOnlineLyrics.remove(id)?.let { if (!it.isCompleted) it.complete(lyric) }
            }

            "file_request" -> {
                val key = msg.optString("key")
                if (key.isBlank()) return
                ioScope.launch {
                    fileServeMutex.withLock { serveFile(conn, key) }
                }
            }

            "file_abort" -> {
                val key = msg.optString("key")
                if (key.isNotBlank()) abortedServeKeys.add(key)
            }

            "file_error" -> {
                val key = msg.optString("key")
                if (key.isNotBlank()) completePending(key, false)
            }

            "file_start" -> handleFileStart(msg)
            "file_end" -> handleFileEnd(msg)

            "sync_query" -> handleSyncQuery(conn, msg)
            "sync_inventory" -> {
                val deferred = pendingSyncInventory
                if (deferred != null && !deferred.isCompleted) deferred.complete(msg)
            }
            "sync_begin" -> handleSyncBegin(msg)
            "sync_file_begin" -> handleSyncFileBegin(msg)
            "sync_file_end" -> handleSyncFileEnd(msg)
            "sync_end" -> handleSyncEnd(conn, msg)
            "sync_result" -> {
                val deferred = pendingSyncResult
                if (deferred != null && !deferred.isCompleted) deferred.complete(msg)
            }
            "sync_abort" -> abortIncomingSync("对方已取消同步")
            else -> Unit
        }
    }

    private fun startPingLoop(conn: Connection) {
        pendingPingSeq = -1L
        pingJob?.cancel()
        pingJob = ioScope.launch {
            var seq = 0L
            while (isActive && !conn.closed && activeSession === conn) {
                delay(1000)
                if (conn.closed || activeSession !== conn) break
                if (pendingPingSeq < 0) {
                    seq += 1
                    val now = System.currentTimeMillis()
                    pendingPingSeq = seq
                    pendingPingSentAt = now
                    val ok = safeSend(
                        conn,
                        JSONObject()
                            .put("type", "ping")
                            .put("seq", seq)
                            .put("t", now)
                    )
                    if (!ok) break
                } else if (System.currentTimeMillis() - pendingPingSentAt > 8000L) {
                    handleConnWriteFailure(conn, "连接心跳超时")
                    break
                }
            }
        }
    }

    private fun startReconnectLoop() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = ioScope.launch {
            while (isActive) {
                val peer = boundPeer
                if (peer == null || !peer.isClient) return@launch
                if (activeSession != null) {
                    delay(1000)
                    continue
                }
                onMain {
                    if (activeSession == null && boundPeer != null) {
                        linkState = LinkState.Connecting
                    }
                }
                val ok = tryConnect(peer)
                if (!ok) {
                    onMain {
                        if (activeSession == null && boundPeer != null) {
                            linkState = LinkState.Disconnected
                        }
                    }
                }
                delay(if (ok) 1000 else 3000)
            }
        }
    }

    private suspend fun tryConnect(peer: BoundPeer): Boolean {
        if (peer.host.isBlank()) return false
        val socket = try {
            Socket().apply {
                connect(InetSocketAddress(peer.host, peer.port), 3000)
                soTimeout = 5000
                tcpNoDelay = true
            }
        } catch (_: Throwable) {
            return false
        }
        val conn = Connection(socket)
        return try {
            conn.sendJson(
                JSONObject()
                    .put("type", "hello")
                    .put("deviceId", deviceId)
                    .put("secret", peer.secret)
            )
            val frame = conn.readFrame() ?: run {
                conn.close()
                return false
            }
            val msg = (frame as? Frame.Json)?.obj ?: run {
                conn.close()
                return false
            }
            if (msg.optString("type") != "hello_ok") {
                conn.close()
                return false
            }
            socket.soTimeout = 0
            attachSession(conn, clientSide = true, newBinding = null)
            true
        } catch (_: Throwable) {
            conn.close()
            false
        }
    }

    /** 当前没有建立连接时清掉重启恢复出来的旧绑定，让用户重新进入搜索 / 等待被发现 */
    fun clearStaleBindingIfDisconnected() {
        if (boundPeer == null) return
        if (linkState == LinkState.Connected || activeSession != null) return
        resetBoundStateSync(null)
    }

    /** 用户主动解除绑定并关闭连接：随后 12 小时内不自动重连「我的设备」 */
    fun unbind() {
        if (boundPeer == null) return
        val conn = activeSession
        onMain {
            resetBoundStateSync(null)
            myDeviceAutoMutedUntil = System.currentTimeMillis() + MY_DEVICE_AUTO_MUTE_MS
            persistConfig()
            toast("已断开连接")
        }
        if (conn != null) {
            ioScope.launch {
                runCatching { conn.sendJson(JSONObject().put("type", "unbind")) }
                delay(80)
                conn.close()
            }
        }
    }

    // ---------------- 播放同步协议编解码（与安卓端字段一致） ----------------

    /** 旧数据可能缺少插件原始条目：按 onlineId 与已有元数据补一份最小 remoteJson */
    private fun synthesizeOnlineRaw(
        onlineId: String,
        title: String,
        artist: String,
        album: String,
        artworkUrl: String?,
        durationMs: Long
    ): String {
        val parsed = parseOnlineId(onlineId)
        val source = parsed?.first.orEmpty()
        val sourceId = parsed?.second ?: onlineId
        return JSONObject().apply {
            put("id", onlineId)
            put("platform", "蓝克音乐")
            put("title", title)
            put("artist", artist)
            put("album", album)
            put("artwork", artworkUrl.orEmpty())
            put("duration", (durationMs / 1000L).toInt().coerceAtLeast(0))
            put("source", source)
            put("sourceId", sourceId)
            put("singer", artist)
            put("albumName", album)
        }.toString()
    }

    private fun encodeSong(song: Song): JSONObject {
        val o = JSONObject()
        o.put("key", syncKey(song))
        o.put("title", song.title)
        o.put("artist", song.artist)
        o.put("album", song.album)
        o.put("durationMs", song.durationMs)
        if (song.onlineId != null) {
            o.put("kind", "online")
            o.put("onlineId", song.onlineId)
            o.put("artworkUrl", song.artworkUrl ?: JSONObject.NULL)
            // 旧版曲库 / 歌单里的在线条目可能没有 remoteJson，补一份最小原始条目，
            // 否则安卓 startOnline 会因缺少在线歌曲信息无法解析播放地址
            val remoteJson = song.remoteJson?.takeIf { it.isNotBlank() }
                ?: synthesizeOnlineRaw(
                    onlineId = song.onlineId,
                    title = song.title,
                    artist = song.artist,
                    album = song.album,
                    artworkUrl = song.artworkUrl,
                    durationMs = song.durationMs
                )
            o.put("remoteJson", remoteJson)
        } else {
            o.put("kind", "local")
            o.put("ownerId", song.ownerId ?: deviceId)
            o.put("formatInfo", song.formatInfo)
            o.put("addedAtMs", song.addedAtMs)
        }
        return o
    }

    private fun decodeSong(o: JSONObject?): Song? {
        if (o == null) return null
        val key = o.optString("key")
        val rawRemoteJson = o.strOrNull("remoteJson")?.takeIf { it.isNotBlank() }
        // 在线歌曲的元数据优先取顶层字段，缺失时再解析 remoteJson（插件原始条目）
        val meta = rawRemoteJson?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()
        }
        fun metaText(vararg names: String): String =
            names.firstNotNullOfOrNull { name ->
                meta?.optString(name)?.takeIf { it.isNotBlank() && it != "null" }
            }.orEmpty()
        val title = o.optString("title").ifBlank { metaText("title", "name") }.ifBlank { "未知曲目" }
        val artist = o.optString("artist").ifBlank { metaText("artist", "singer") }.ifBlank { "未知艺术家" }
        val album = o.optString("album").ifBlank { metaText("album", "albumName") }
        val metaDurationMs = meta?.optLong("durationMs", 0L)?.takeIf { it > 0L }
            ?: (meta?.optLong("duration", 0L)?.takeIf { it > 0L }?.times(1000L))
        val durationMs = o.optLong("durationMs", 0L).takeIf { it > 0L } ?: metaDurationMs ?: 0L
        if (o.optString("kind") == "online") {
            val onlineId = o.optString("onlineId").ifBlank { key.removePrefix("online:") }
            if (onlineId.isBlank()) return null
            val fallbackKey = key.ifBlank { "online:$onlineId" }
            val id = -onlineId.hashCode().toLong().let { if (it == 0L) -1L else it }
            val artworkUrl = o.strOrNull("artworkUrl")?.takeIf { it.isNotBlank() }
                ?: metaText("artwork", "artworkUrl", "picUrl").takeIf { it.isNotBlank() }
            val remoteJson = rawRemoteJson ?: synthesizeOnlineRaw(
                onlineId = onlineId,
                title = title,
                artist = artist,
                album = album,
                artworkUrl = artworkUrl,
                durationMs = durationMs
            )
            return Song(
                id = id,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                filePath = "",
                onlineId = onlineId,
                artworkUrl = artworkUrl,
                remoteJson = remoteJson,
                keyOverride = fallbackKey
            )
        }
        val owner = o.optString("ownerId")
        val formatInfo = o.optString("formatInfo")
        val addedAtMs = o.optLong("addedAtMs", 0L)
        return if (owner == deviceId) {
            // 自己设备上的本地歌曲：去掉跨设备前缀，还原成本机文件路径（桌面版本机 key 即文件路径）
            val nativeKey = if (key.startsWith("local:$deviceId:")) {
                key.removePrefix("local:$deviceId:")
            } else {
                key
            }
            if (nativeKey.isBlank()) return null
            Song(
                id = nativeKey.hashCode().toLong(),
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                filePath = nativeKey,
                formatInfo = formatInfo,
                addedAtMs = addedAtMs,
                ownerId = null
            )
        } else {
            val resolvedOwner = owner.ifBlank { boundPeer?.deviceId ?: "peer" }
            val prefix = "local:$resolvedOwner:"
            val sharedKey = if (key.startsWith(prefix)) key else prefix + key
            Song(
                id = -(sharedKey.hashCode().toLong()) - 1L,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                filePath = "",
                formatInfo = formatInfo,
                addedAtMs = addedAtMs,
                keyOverride = sharedKey,
                ownerId = resolvedOwner
            )
        }
    }

    private fun encodeSnapshot(snap: PlaybackSnapshot): JSONObject {
        val arr = JSONArray()
        val current = snap.current
        val queue = snap.queue
        queue.forEach { arr.put(encodeSong(it)) }
        return JSONObject().apply {
            put("type", "sync_state")
            put("current", current?.let { encodeSong(it) } ?: JSONObject.NULL)
            put("queue", arr)
            put("isPlaying", snap.isPlaying)
            put("positionMs", snap.positionMs)
            put("playMode", snap.playMode.name)
            put("revision", snap.revision)
        }
    }

    private fun decodeSnapshot(o: JSONObject): PlaybackSnapshot {
        val queueArr = o.optJSONArray("queue") ?: JSONArray()
        val queue = ArrayList<Song>(queueArr.length())
        for (i in 0 until queueArr.length()) {
            decodeSong(queueArr.optJSONObject(i))?.let { queue += it }
        }
        val current = decodeSong(o.optJSONObject("current"))
        val playMode = PlayMode.entries.firstOrNull {
            it.name == o.optString("playMode")
        } ?: PlayMode.ListRepeat
        return PlaybackSnapshot(
            current = current,
            queue = queue,
            isPlaying = o.optBoolean("isPlaying", false),
            positionMs = o.optLong("positionMs", 0L),
            playMode = playMode,
            revision = o.optLong("revision", 0L)
        )
    }

    private fun encodeCommand(cmd: PlaybackCommand): JSONObject {
        val o = JSONObject().apply {
            put("type", "playback_command")
            put("action", cmd.action)
            put("from", cmd.from)
            put("to", cmd.to)
            put("positionMs", cmd.positionMs)
        }
        val song = cmd.song
        val songs = cmd.songs
        song?.let { o.put("song", encodeSong(it)) }
        if (songs.isNotEmpty()) {
            val arr = JSONArray()
            songs.forEach { arr.put(encodeSong(it)) }
            o.put("songs", arr)
        }
        return o
    }

    private fun decodeCommand(o: JSONObject): PlaybackCommand {
        val arr = o.optJSONArray("songs")
        val songs = ArrayList<Song>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                decodeSong(arr.optJSONObject(i))?.let { songs += it }
            }
        }
        return PlaybackCommand(
            action = o.optString("action"),
            song = decodeSong(o.optJSONObject("song")),
            songs = songs,
            from = o.optInt("from", 0),
            to = o.optInt("to", 0),
            positionMs = o.optLong("positionMs", 0L)
        )
    }

    private fun resolveOutputDevice(raw: String): String {
        val peer = boundPeer
        return if (raw == deviceId || (peer != null && raw == peer.deviceId)) raw else deviceId
    }

    // ---------------- 网络歌曲播放地址 / 歌词解析（向手机插件请求） ----------------

    /** 向已连接的手机请求在线歌曲播放地址；桌面端自身只兜底解析网易云外链 */
    private suspend fun requestOnlineUrl(song: Song): String? {
        val conn = activeSession ?: return null
        if (conn.closed) return null
        val raw = song.remoteJson?.takeIf { it.isNotBlank() } ?: return null
        val id = onlineRequestSeq.getAndIncrement()
        val deferred = CompletableDeferred<String?>()
        pendingOnlineUrls[id] = deferred
        return try {
            val result = runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "online_url_request")
                    put("id", id)
                    put("onlineId", song.onlineId ?: "")
                    put("remoteJson", raw)
                })
            }
            if (result.isFailure) {
                handleConnWriteFailure(conn, "发送 online_url_request 失败: ${result.exceptionOrNull()?.message}")
                return null
            }
            withTimeoutOrNull(20_000L) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            pendingOnlineUrls.remove(id)
        }
    }

    /** 向已连接的手机请求在线歌词（含插件歌词源与译文）；手机未连接或失败返回 null */
    private suspend fun requestOnlineLyric(onlineId: String, remoteJson: String?): String? {
        val conn = activeSession ?: return null
        if (conn.closed) return null
        val raw = remoteJson?.takeIf { it.isNotBlank() } ?: return null
        val id = onlineRequestSeq.getAndIncrement()
        val deferred = CompletableDeferred<String?>()
        pendingOnlineLyrics[id] = deferred
        return try {
            val result = runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "online_lyric_request")
                    put("id", id)
                    put("onlineId", onlineId)
                    put("remoteJson", raw)
                })
            }
            if (result.isFailure) {
                handleConnWriteFailure(conn, "发送 online_lyric_request 失败: ${result.exceptionOrNull()?.message}")
                return null
            }
            withTimeoutOrNull(20_000L) { deferred.await() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            pendingOnlineLyrics.remove(id)
        }
    }

    private fun failPendingOnlineRequests() {
        pendingOnlineUrls.values.forEach { if (!it.isCompleted) it.complete(null) }
        pendingOnlineUrls.clear()
        pendingOnlineLyrics.values.forEach { if (!it.isCompleted) it.complete(null) }
        pendingOnlineLyrics.clear()
    }

    // ---------------- 本地文件传输与缓存 ----------------

    private suspend fun resolveRemoteSong(song: Song): Song? {
        val key = song.key
        val cached = cacheFile(key)
        if (cached != null) {
            touchCache(key)
            return song.copy(filePath = cached.absolutePath)
        }
        if (!ensureCached(song)) return null
        val file = cacheFile(key) ?: return null
        touchCache(key)
        return song.copy(filePath = file.absolutePath)
    }

    private suspend fun ensureCached(song: Song): Boolean {
        val key = song.key
        if (cacheHas(key)) {
            touchCache(key)
            return true
        }
        val existing = pendingFiles[key]
        if (existing != null) return existing.deferred.await()
        if (!syncActive()) return false
        val conn = activeSession ?: return false
        val pending = PendingFile(song, CompletableDeferred())
        val raced = pendingFiles.putIfAbsent(key, pending)
        if (raced != null) return raced.deferred.await()
        val sent = runCatching {
            conn.sendJson(JSONObject().apply {
                put("type", "file_request")
                put("key", key)
            })
        }.onFailure {
            handleConnWriteFailure(conn, "发送 file_request 失败: ${it.message}")
        }.isSuccess
        if (!sent) {
            completePending(key, false)
            return false
        }
        val result = withTimeoutOrNull(180_000L) { pending.deferred.await() } ?: false
        if (!result) completePending(key, false)
        return result
    }

    private fun schedulePrefetch(snap: PlaybackSnapshot) {
        val upcoming = upcomingRemoteSongs(snap)
        if (upcoming.isEmpty()) return
        ioScope.launch {
            for (song in upcoming) {
                if (boundPeer == null || activeSession == null) break
                if (cacheHas(song.key)) {
                    touchCache(song.key)
                    continue
                }
                if (pendingFiles.containsKey(song.key)) continue
                ensureCached(song)
            }
        }
    }

    private fun upcomingRemoteSongs(snap: PlaybackSnapshot): List<Song> {
        val current = snap.current ?: return emptyList()
        val queue = snap.queue
        if (queue.isEmpty()) return emptyList()
        val index = queue.indexOfFirst { it.key == current.key }
        val result = ArrayList<Song>()
        for (step in 1..3) {
            val pos = if (index >= 0) (index + step) % queue.size else step - 1
            if (pos !in queue.indices) continue
            val song = queue[pos]
            if (song.key == current.key) continue
            if (song.onlineId == null && song.ownerId != null &&
                result.none { it.key == song.key }
            ) {
                result += song
            }
        }
        return result
    }

    private suspend fun serveFile(conn: Connection, key: String) {
        val file = keyToLocalFile(key)
        if (file == null || !file.isFile) {
            sendFileError(conn, key)
            return
        }
        abortedServeKeys.remove(key)
        var input: java.io.InputStream? = null
        try {
            input = file.inputStream()
            val transferId = transferSeq.getAndIncrement()
            conn.sendJson(JSONObject().apply {
                put("type", "file_start")
                put("transferId", transferId)
                put("key", key)
                put("size", file.length())
                put("ext", extensionForFile(file))
            })
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                if (conn.closed || abortedServeKeys.remove(key)) break
                val read = input.read(buffer)
                if (read <= 0) break
                conn.sendFileChunk(transferId, buffer, 0, read)
            }
            conn.sendJson(JSONObject().put("type", "file_end").put("transferId", transferId))
        } catch (_: Throwable) {
            sendFileError(conn, key)
        } finally {
            runCatching { input?.close() }
        }
    }

    private fun keyToLocalFile(key: String): File? {
        val localKey = if (key.startsWith("local:$deviceId:")) {
            key.removePrefix("local:$deviceId:")
        } else {
            key
        }
        if (localKey.startsWith("online:")) {
            // 网络歌曲绑定了本地文件时，对端请求这首歌直接传绑定文件
            return LocalBindings.fileFor(localKey)
        }
        if (localKey.startsWith("local:")) return null
        val file = File(localKey)
        return if (file.isFile) file else null
    }

    private fun sendFileError(conn: Connection, key: String) {
        runCatching {
            conn.sendJson(JSONObject().apply {
                put("type", "file_error")
                put("key", key)
            })
        }
    }

    private fun handleFileStart(msg: JSONObject) {
        val transferId = msg.optInt("transferId", -1)
        val key = msg.optString("key")
        val size = msg.optLong("size", -1L)
        val pending = pendingFiles[key]
        if (transferId < 0 || key.isBlank() || pending == null || size < 0L || size > MAX_CACHE_BYTES) {
            if (key.isNotBlank()) {
                completePending(key, false)
                activeSession?.let { conn ->
                    ioScope.launch {
                        runCatching {
                            conn.sendJson(JSONObject().apply {
                                put("type", "file_abort")
                                put("key", key)
                            })
                        }
                    }
                }
            }
            return
        }
        cacheDir.mkdirs()
        val temp = File(cacheDir, "${hashName(key)}.part")
        runCatching { if (temp.exists()) temp.delete() }
        val out = try {
            FileOutputStream(temp)
        } catch (_: Throwable) {
            completePending(key, false)
            return
        }
        incomingTransfers[transferId] = IncomingTransfer(
            key,
            transferId,
            temp,
            out,
            pending.song,
            sanitizeExtension(msg.optString("ext"))
        )
    }

    private fun handleFileChunk(frame: Frame.Chunk) {
        val transfer = incomingTransfers[frame.transferId] ?: return
        if (transfer.received + frame.data.size > MAX_CACHE_BYTES) {
            runCatching { transfer.out.close() }
            runCatching { transfer.tempFile.delete() }
            incomingTransfers.remove(transfer.transferId)
            completePending(transfer.key, false)
            return
        }
        runCatching { transfer.out.write(frame.data) }.onFailure {
            runCatching { transfer.out.close() }
            runCatching { transfer.tempFile.delete() }
            incomingTransfers.remove(transfer.transferId)
            completePending(transfer.key, false)
            return
        }
        transfer.received += frame.data.size
    }

    private fun handleFileEnd(msg: JSONObject) {
        val transferId = msg.optInt("transferId", -1)
        val transfer = incomingTransfers.remove(transferId) ?: return
        runCatching {
            transfer.out.flush()
            transfer.out.close()
        }
        val key = transfer.key
        if (transfer.received <= 0L || transfer.tempFile.length() != transfer.received) {
            runCatching { transfer.tempFile.delete() }
            completePending(key, false)
            return
        }
        val fileName = hashName(key) +
            transfer.ext.ifBlank { extensionForKey(key, transfer.song) }
        val finalFile = File(cacheDir, fileName)
        val ok = synchronized(cacheLock) {
            if (finalFile.exists()) finalFile.delete()
            if (!transfer.tempFile.renameTo(finalFile)) {
                runCatching { transfer.tempFile.delete() }
                false
            } else {
                cache[key] = CacheEntry(
                    key = key,
                    fileName = fileName,
                    size = transfer.received,
                    lastAccess = System.currentTimeMillis()
                )
                enforceCacheLimitLocked(protectedKey)
                saveCacheIndexLocked()
                true
            }
        }
        if (ok) onMain { InterconnectFileCache.version++ }
        completePending(key, ok)
    }

    private fun completePending(key: String, ok: Boolean) {
        val pending = pendingFiles.remove(key) ?: return
        pending.deferred.complete(ok)
    }

    private fun failAllPendingFiles() {
        val keys = pendingFiles.keys.toList()
        for (key in keys) completePending(key, false)
    }

    private fun clearIncomingTransfers() {
        for (transfer in incomingTransfers.values) {
            runCatching { transfer.out.close() }
            runCatching { transfer.tempFile.delete() }
        }
        incomingTransfers.clear()
    }

    private fun sanitizeExtension(raw: String): String {
        val ext = raw.trim().removePrefix(".").lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        return if (ext.length in 1..5) ".$ext" else ""
    }

    private fun extensionForKey(key: String, song: Song?): String {
        val raw = when {
            !song?.filePath.isNullOrBlank() -> song?.filePath.orEmpty()
            key.startsWith("local:") -> key.substringAfterLast(':')
            else -> key
        }
        val name = raw.substringAfterLast('/').substringAfterLast('\\')
        val fromName = sanitizeExtension(name.substringAfterLast('.', ""))
        return fromName.ifBlank { ".audio" }
    }

    private fun extensionForFile(file: File): String {
        val ext = sanitizeExtension(file.name.substringAfterLast('.', ""))
        return ext.ifBlank { ".audio" }
    }

    private fun hashName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun loadCacheIndex() {
        synchronized(cacheLock) {
            cache.clear()
            if (!cacheIndexFile.exists()) return
            runCatching {
                val root = JSONObject(cacheIndexFile.readText(Charsets.UTF_8))
                val arr = root.optJSONArray("entries") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val key = o.optString("key")
                    val fileName = o.optString("file")
                    if (key.isBlank() || fileName.isBlank()) continue
                    val file = File(cacheDir, fileName)
                    if (!file.isFile) continue
                    cache[key] = CacheEntry(
                        key = key,
                        fileName = fileName,
                        size = o.optLong("size", file.length()),
                        lastAccess = o.optLong("lastAccess", 0L)
                    )
                }
            }
        }
    }

    private fun saveCacheIndexLocked() {
        runCatching {
            cacheDir.mkdirs()
            val arr = JSONArray()
            cache.values.forEach { entry ->
                arr.put(JSONObject().apply {
                    put("key", entry.key)
                    put("file", entry.fileName)
                    put("size", entry.size)
                    put("lastAccess", entry.lastAccess)
                })
            }
            cacheIndexFile.writeText(JSONObject().put("entries", arr).toString(), Charsets.UTF_8)
        }
    }

    private fun cacheHas(key: String): Boolean {
        return synchronized(cacheLock) {
            val entry = cache[key] ?: return@synchronized false
            val file = File(cacheDir, entry.fileName)
            if (file.isFile) true else {
                cache.remove(key)
                false
            }
        }
    }

    private fun cacheFile(key: String): File? {
        return synchronized(cacheLock) {
            val entry = cache[key] ?: return@synchronized null
            val file = File(cacheDir, entry.fileName)
            if (file.isFile) file else {
                cache.remove(key)
                null
            }
        }
    }

    private fun touchCache(key: String) {
        synchronized(cacheLock) {
            val entry = cache[key] ?: return
            entry.lastAccess = System.currentTimeMillis()
            saveCacheIndexLocked()
        }
    }

    private fun enforceCacheLimitLocked(protectedKey: String?) {
        var total = cache.values.sumOf { it.size.coerceAtLeast(0L) }
        val removeKeys = ArrayList<String>()
        for (entry in cache.values.sortedBy { it.lastAccess }) {
            if (cache.size - removeKeys.size <= MAX_CACHE_COUNT && total <= MAX_CACHE_BYTES) break
            if (entry.key == protectedKey) continue
            total -= entry.size
            removeKeys += entry.key
        }
        for (key in removeKeys) {
            val removed = cache.remove(key) ?: continue
            runCatching { File(cacheDir, removed.fileName).delete() }
        }
    }

    private fun clearCache() {
        synchronized(cacheLock) {
            cache.values.forEach { entry ->
                runCatching { File(cacheDir, entry.fileName).delete() }
            }
            cache.clear()
            runCatching { cacheIndexFile.delete() }
            runCatching {
                cacheDir.listFiles()?.forEach { file ->
                    if (file.name.endsWith(".part")) file.delete()
                }
            }
        }
    }

    // ---------------- 同步全部数据：发送端 ----------------

    fun startSyncAll(policy: SyncFilePolicy) {
        if (boundPeer == null) {
            toast("请先与对方设备配对")
            return
        }
        val session = activeSession
        if (session == null) {
            toast("对方设备未连接，请稍后再试")
            return
        }
        if (syncJob?.isActive == true || incomingSync != null) {
            toast("正在同步中，请等待本次同步完成")
            return
        }
        val snapshot = playlists.playlists
        val librarySongs = library.songs
        val deferred = CompletableDeferred<JSONObject>()
        pendingSyncResult = deferred
        syncJob = ioScope.launch {
            runSyncAll(session, snapshot, librarySongs, policy, deferred)
        }
    }

    private fun publishSync(progress: SyncProgress) {
        onMain { syncProgress = progress }
    }

    private suspend fun runSyncAll(
        session: Connection,
        snapshot: List<Playlist>,
        librarySongs: List<Song>,
        policy: SyncFilePolicy,
        deferred: CompletableDeferred<JSONObject>
    ) {
        val syncId = UUID.randomUUID().toString()
        currentSyncId = syncId
        try {
            publishSync(
                SyncProgress(
                    sending = true,
                    filesDone = 0,
                    totalFiles = 0,
                    bytesDone = 0L,
                    totalBytes = 0L,
                    currentName = "",
                    finished = false,
                    success = true,
                    message = when (policy) {
                        SyncFilePolicy.LinkOnly -> "正在整理歌单与网络链接…"
                        SyncFilePolicy.LinkFirst -> "正在整理歌单、网络链接与文件…"
                        SyncFilePolicy.WithFiles -> "正在整理歌单与文件…"
                    }
                )
            )
            val preparedPlaylists = JSONArray()
            val preparedLibrarySongs = JSONArray()
            val preparedEntries = LinkedHashMap<String, JSONObject>()
            val files = ArrayList<OutgoingFile>()
            var skipped = 0
            var songCount = 0
            var nextFileId = 1

            // 同一首歌在多个歌单或曲库里重复出现时只准备一份条目和一次文件传输
            suspend fun prepareEntry(song: Song): JSONObject? {
                currentCoroutineContext().ensureActive()
                val identity = if (song.isOnline) {
                    "online:${song.onlineId.orEmpty()}"
                } else {
                    "local:${song.key}"
                }
                preparedEntries[identity]?.let { return it }
                val entry: JSONObject? = when {
                    song.isOnline -> {
                        if (parseOnlineId(song.onlineId) == null) {
                            skipped += 1
                            null
                        } else {
                            onlineEntryJson(
                                onlineId = song.onlineId.orEmpty(),
                                title = song.title,
                                artist = song.artist,
                                album = song.album,
                                durationMs = song.durationMs,
                                artworkUrl = song.artworkUrl.orEmpty(),
                                remoteJson = song.remoteJson.orEmpty(),
                                addedAtMs = song.addedAtMs
                            ).put("key", song.key)
                        }
                    }
                    policy != SyncFilePolicy.WithFiles -> {
                        // 同步整理阶段只读取已有绑定，不在歌单里逐首发起在线搜索（否则几十上百首会卡很久）；
                        // 仅传链接时未绑定直接跳过，折中策略则回退为传本地文件
                        val binding = OnlineMatchStore.get(song.key)
                        when {
                            binding != null -> onlineEntryJson(
                                onlineId = binding.onlineId,
                                title = binding.title,
                                artist = binding.artist,
                                album = binding.album,
                                durationMs = binding.durationMs,
                                artworkUrl = binding.artworkUrl,
                                remoteJson = binding.rawJson,
                                addedAtMs = song.addedAtMs
                            ).put("sourceKey", song.key)
                            policy == SyncFilePolicy.LinkOnly -> {
                                skipped += 1
                                null
                            }
                            else -> {
                                val file = song.file
                                if (!file.isFile) {
                                    skipped += 1
                                    null
                                } else {
                                    val fileId = nextFileId++
                                    files += OutgoingFile(fileId, file, song.title, file.length())
                                    JSONObject()
                                        .put("kind", "local")
                                        .put("fileId", fileId)
                                        .put("fileName", file.name)
                                        .put("size", file.length())
                                        .put("hash", hashFile(file))
                                        .put("sourceKey", song.key)
                                        .put("title", song.title)
                                        .put("artist", song.artist)
                                        .put("album", song.album)
                                        .put("durationMs", song.durationMs)
                                        .put("formatInfo", song.formatInfo)
                                        .put("addedAtMs", song.addedAtMs)
                                }
                            }
                        }
                    }
                    else -> {
                        val file = song.file
                        if (!file.isFile) {
                            skipped += 1
                            null
                        } else {
                            val fileId = nextFileId++
                            files += OutgoingFile(fileId, file, song.title, file.length())
                            JSONObject()
                                .put("kind", "local")
                                .put("fileId", fileId)
                                .put("fileName", file.name)
                                .put("size", file.length())
                                .put("hash", hashFile(file))
                                .put("sourceKey", song.key)
                                .put("title", song.title)
                                .put("artist", song.artist)
                                .put("album", song.album)
                                .put("durationMs", song.durationMs)
                                .put("formatInfo", song.formatInfo)
                                .put("addedAtMs", song.addedAtMs)
                        }
                    }
                }
                if (entry != null) {
                    preparedEntries[identity] = entry
                    songCount += 1
                }
                return entry
            }

            for (playlist in snapshot) {
                val songsJson = JSONArray()
                for (song in playlist.songs) {
                    prepareEntry(song)?.let { songsJson.put(it) }
                }
                preparedPlaylists.put(
                    JSONObject()
                        .put("id", playlist.id)
                        .put("name", playlist.name)
                        .put("songs", songsJson)
                )
            }
            // 曲库里不在任何歌单中的歌曲也一并同步
            for (song in librarySongs) {
                prepareEntry(song)?.let { preparedLibrarySongs.put(it) }
            }

            // 先问对方已有那些本地文件内容，已有的不重复传输
            val localEntries = preparedEntries.values.filter { it.optString("kind") == "local" }
            val hashItems = localEntries.mapNotNull { entry ->
                val hash = entry.optString("hash")
                if (hash.isBlank()) {
                    null
                } else {
                    JSONObject()
                        .put("hash", hash)
                        .put("size", entry.optLong("size", -1L))
                }
            }
            var receiverInventory: JSONObject? = null
            if (hashItems.isNotEmpty()) {
                val inventoryDeferred = CompletableDeferred<JSONObject>()
                pendingSyncInventory = inventoryDeferred
                try {
                    val hashArr = JSONArray()
                    hashItems.forEach { hashArr.put(it) }
                    session.sendJson(
                        JSONObject()
                            .put("type", "sync_query")
                            .put("syncId", syncId)
                            .put("hashes", hashArr)
                    )
                    receiverInventory = withTimeoutOrNull(30_000L) { inventoryDeferred.await() }
                } finally {
                    if (pendingSyncInventory === inventoryDeferred) pendingSyncInventory = null
                }
            }
            val receiverHashes = receiverInventory?.optJSONArray("hashes")?.let { arr ->
                (0 until arr.length()).mapNotNull { index ->
                    arr.optString(index).takeIf { it.isNotBlank() }
                }.toSet()
            }.orEmpty()
            if (receiverHashes.isNotEmpty()) {
                for (entry in localEntries) {
                    if (entry.optString("hash") in receiverHashes) {
                        entry.put("existing", true)
                        entry.remove("fileId")
                    }
                }
            }
            val sendFiles = files.filter { file ->
                localEntries.any { it.optInt("fileId", -1) == file.fileId }
            }
            val totalBytes = sendFiles.sumOf { it.size }
            publishSync(
                SyncProgress(
                    sending = true,
                    filesDone = 0,
                    totalFiles = sendFiles.size,
                    bytesDone = 0L,
                    totalBytes = totalBytes,
                    currentName = "",
                    finished = false,
                    success = true,
                    message = if (sendFiles.isEmpty()) "正在同步歌单…" else "正在准备同步 ${sendFiles.size} 个文件…"
                )
            )
            session.sendJson(
                JSONObject()
                    .put("type", "sync_begin")
                    .put("syncId", syncId)
                    .put("policy", policy.name)
                    .put("playlists", preparedPlaylists)
                    .put("songs", preparedLibrarySongs)
                    .put("skipped", skipped)
            )
            var bytesDone = 0L
            for ((index, item) in sendFiles.withIndex()) {
                currentCoroutineContext().ensureActive()
                publishSync(
                    SyncProgress(
                        sending = true,
                        filesDone = index,
                        totalFiles = sendFiles.size,
                        bytesDone = bytesDone,
                        totalBytes = totalBytes,
                        currentName = item.file.name,
                        finished = false,
                        success = true,
                        message = "正在发送：${item.title}"
                    )
                )
                session.sendJson(
                    JSONObject()
                        .put("type", "sync_file_begin")
                        .put("syncId", syncId)
                        .put("fileId", item.fileId)
                        .put("size", item.size)
                        .put("name", item.file.name)
                )
                var lastReport = bytesDone
                item.file.inputStream().buffered().use { input ->
                    val buffer = ByteArray(CHUNK_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        session.sendFileChunk(item.fileId, buffer, 0, read)
                        bytesDone += read
                        if (bytesDone - lastReport >= 256 * 1024L) {
                            lastReport = bytesDone
                            publishSync(
                                SyncProgress(
                                    sending = true,
                                    filesDone = index,
                                    totalFiles = sendFiles.size,
                                    bytesDone = bytesDone,
                                    totalBytes = totalBytes,
                                    currentName = item.file.name,
                                    finished = false,
                                    success = true,
                                    message = "正在发送：${item.title}"
                                )
                            )
                        }
                    }
                }
                session.sendJson(
                    JSONObject()
                        .put("type", "sync_file_end")
                        .put("syncId", syncId)
                        .put("fileId", item.fileId)
                        .put("size", item.size)
                )
                publishSync(
                    SyncProgress(
                        sending = true,
                        filesDone = index + 1,
                        totalFiles = sendFiles.size,
                        bytesDone = bytesDone,
                        totalBytes = totalBytes,
                        currentName = item.file.name,
                        finished = false,
                        success = true,
                        message = if (index + 1 >= sendFiles.size) "等待对方写入歌单…" else "正在发送：${item.title}"
                    )
                )
            }
            session.sendJson(JSONObject().put("type", "sync_end").put("syncId", syncId))
            val result = withTimeoutOrNull(60_000) { deferred.await() }
            val ok = result?.optBoolean("ok", false) ?: false
            val message = result?.optString("message").orEmpty()
                .ifBlank { if (ok) "同步完成" else "等待对方确认超时" }
            publishSync(
                SyncProgress(
                    sending = true,
                    filesDone = sendFiles.size,
                    totalFiles = sendFiles.size,
                    bytesDone = totalBytes,
                    totalBytes = totalBytes,
                    currentName = "",
                    finished = true,
                    success = ok,
                    message = message
                )
            )
            toast(message)
        } catch (e: CancellationException) {
            val message = "同步已取消"
            publishSync(
                SyncProgress(true, 0, 0, 0L, 0L, "", true, false, message)
            )
            throw e
        } catch (e: Exception) {
            val message = "同步失败：${e.message ?: "连接已断开"}"
            publishSync(
                syncProgress?.copy(finished = true, success = false, message = message)
                    ?: SyncProgress(true, 0, 0, 0L, 0L, "", true, false, message)
            )
            toast(message)
        } finally {
            if (currentSyncId == syncId) currentSyncId = null
            if (pendingSyncResult === deferred) pendingSyncResult = null
        }
    }

    private fun onlineEntryJson(
        onlineId: String,
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
        artworkUrl: String,
        remoteJson: String,
        addedAtMs: Long = 0L
    ): JSONObject = JSONObject()
        .put("kind", "online")
        .put("onlineId", onlineId)
        .put("title", title)
        .put("artist", artist)
        .put("album", album)
        .put("durationMs", durationMs)
        .put("artworkUrl", artworkUrl)
        .put(
            "remoteJson",
            remoteJson.takeIf { it.isNotBlank() }
                ?: synthesizeOnlineRaw(onlineId, title, artist, album, artworkUrl, durationMs)
        )
        .put("addedAtMs", addedAtMs)

    /** 流式计算文件内容的 MD5，用于同步时判断两台设备是否已有同一文件 */
    private suspend fun hashFile(file: File): String {
        return try {
            val digest = MessageDigest.getInstance("MD5")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ""
        }
    }

    // ---------------- 同步全部数据：接收端 ----------------

    /** 回复发送方本机已有哪些内容：只对大小相符的本地文件计算 hash 后比对 */
    private fun handleSyncQuery(conn: Connection, msg: JSONObject) {
        val syncId = msg.optString("syncId")
        val hashArr = msg.optJSONArray("hashes") ?: JSONArray()
        if (hashArr.length() == 0) return
        val wanted = HashMap<String, Long>()
        for (i in 0 until hashArr.length()) {
            val item = hashArr.optJSONObject(i) ?: continue
            val hash = item.optString("hash")
            if (hash.isNotBlank()) wanted[hash] = item.optLong("size", -1L)
        }
        if (wanted.isEmpty()) return
        ioScope.launch {
            // 本机曲库与歌单里出现过的歌曲都算已有内容
            val localSongs = withContext(Dispatchers.Main.immediate) {
                library.songs + playlists.playlists.flatMap { it.songs }
            }.distinctBy { if (it.isOnline) "online:${it.onlineId}" else it.filePath }
            val candidatesBySize = localSongs
                .filter { !it.isOnline && it.filePath.isNotBlank() }
                .groupBy { song ->
                    runCatching { File(song.filePath).length() }.getOrDefault(-1L)
                }
            val present = ArrayList<String>()
            val neededSizes = wanted.values.toSet()
            val computed = HashMap<String, String>()
            for (size in neededSizes) {
                val songs = candidatesBySize[size].orEmpty()
                for (song in songs) {
                    val file = File(song.filePath)
                    if (!file.isFile) continue
                    val hash = computed.getOrPut(file.absolutePath) { hashFile(file) }
                    if (hash.isNotBlank() && hash in wanted && hash !in present) {
                        present += hash
                    }
                }
            }
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "sync_inventory")
                        .put("syncId", syncId)
                        .put("hashes", JSONArray(present))
                )
            }
        }
    }

    private fun handleSyncBegin(msg: JSONObject) {
        val syncId = msg.optString("syncId").ifBlank { UUID.randomUUID().toString() }
        val playlistsJson = msg.optJSONArray("playlists") ?: JSONArray()
        val songsJson = msg.optJSONArray("songs") ?: JSONArray()
        val skipped = msg.optInt("skipped", 0)
        abortIncomingSync(null)
        val manifest = HashMap<Int, JSONObject>()
        var totalFiles = 0
        var totalBytes = 0L
        fun collectLocalSongs(songs: JSONArray) {
            for (j in 0 until songs.length()) {
                val entry = songs.optJSONObject(j) ?: continue
                if (entry.optString("kind") != "local") continue
                val fileId = entry.optInt("fileId", -1)
                if (fileId < 0) continue
                if (manifest.containsKey(fileId)) continue
                manifest[fileId] = entry
                totalFiles += 1
                totalBytes += entry.optLong("size", 0L).coerceAtLeast(0L)
            }
        }
        for (i in 0 until playlistsJson.length()) {
            val playlist = playlistsJson.optJSONObject(i) ?: continue
            collectLocalSongs(playlist.optJSONArray("songs") ?: JSONArray())
        }
        collectLocalSongs(songsJson)
        val dir = File(AppPaths.syncTempDir, syncId)
        runCatching { dir.mkdirs() }
        val sync = IncomingSync(syncId, playlistsJson, songsJson, skipped, manifest, dir)
        sync.totalFiles = totalFiles
        sync.totalBytes = totalBytes
        synchronized(syncLock) { incomingSync = sync }
        publishSync(
            SyncProgress(
                sending = false,
                filesDone = 0,
                totalFiles = totalFiles,
                bytesDone = 0L,
                totalBytes = totalBytes,
                currentName = "",
                finished = false,
                success = true,
                message = if (totalFiles > 0) "对方正在发送歌单与文件…" else "对方正在发送歌单…"
            )
        )
    }

    private fun handleSyncFileBegin(msg: JSONObject) {
        val sync = incomingSync ?: return
        if (msg.optString("syncId") != sync.syncId) return
        val fileId = msg.optInt("fileId", -1)
        if (fileId < 0) return
        val manifestEntry = sync.manifest[fileId] ?: return
        val fileName = msg.optString("name").ifBlank { manifestEntry.optString("fileName") }
        val expectedSize = msg.optLong("size", manifestEntry.optLong("size", 0L))
            .coerceAtLeast(manifestEntry.optLong("size", 0L))
        val tempFile = File(sync.dir, "$fileId.part")
        runCatching { tempFile.parentFile?.mkdirs() }
        val outgoing = IncomingFile(fileId, fileName, expectedSize, tempFile)
        try {
            outgoing.out = FileOutputStream(tempFile)
        } catch (t: Throwable) {
            synchronized(syncLock) { sync.files[fileId] = outgoing }
            publishSync(
                syncProgress?.copy(
                    finished = true,
                    success = false,
                    message = "无法写入同步文件：${t.message ?: "磁盘错误"}"
                ) ?: SyncProgress(false, 0, 0, 0L, 0L, "", true, false, "无法写入同步文件")
            )
            return
        }
        synchronized(syncLock) { sync.files[fileId] = outgoing }
        publishSync(
            syncProgress?.copy(
                currentName = fileName,
                message = "正在接收：$fileName"
            ) ?: SyncProgress(false, 0, 0, 0L, 0L, fileName, false, true, "正在接收：$fileName")
        )
    }

    private fun handleSyncChunk(conn: Connection, frame: Frame.Chunk) {
        val sync = incomingSync ?: return
        var notifyProgress: SyncProgress? = null
        synchronized(syncLock) {
            val file = sync.files[frame.transferId] ?: return
            val out = file.out ?: return
            if (file.completed) return
            if (file.expectedSize > 0 && file.received + frame.data.size > file.expectedSize) {
                // 收到超出预期大小的数据，放弃这个文件
                runCatching { out.close() }
                file.out = null
                file.completed = false
                file.received = -1L
                return
            }
            try {
                out.write(frame.data)
                val prevBucket = sync.bytesDone / (256 * 1024L)
                file.received += frame.data.size
                sync.bytesDone += frame.data.size
                val nextBucket = sync.bytesDone / (256 * 1024L)
                if (nextBucket != prevBucket) {
                    notifyProgress = syncProgress?.copy(
                        sending = false,
                        filesDone = sync.filesDone,
                        totalFiles = sync.totalFiles,
                        bytesDone = sync.bytesDone,
                        totalBytes = sync.totalBytes,
                        currentName = file.name,
                        message = "正在接收：${file.name}"
                    )
                }
            } catch (_: Throwable) {
                // 写入失败会在 file_end 时按文件缺失处理
            }
        }
        notifyProgress?.let { publishSync(it) }
    }

    private fun handleSyncFileEnd(msg: JSONObject) {
        val sync = incomingSync ?: return
        if (msg.optString("syncId") != sync.syncId) return
        val fileId = msg.optInt("fileId", -1)
        var progress: SyncProgress? = null
        val fileName = synchronized(syncLock) {
            val file = sync.files[fileId] ?: return
            runCatching { file.out?.close() }
            file.out = null
            val expected = manifestSize(sync, fileId)
            if (file.received < 0L || (expected > 0L && file.received != expected)) {
                file.completed = false
            } else {
                file.completed = true
                sync.filesDone += 1
            }
            progress = syncProgress?.copy(
                sending = false,
                filesDone = sync.filesDone,
                totalFiles = sync.totalFiles,
                bytesDone = sync.bytesDone,
                totalBytes = sync.totalBytes,
                currentName = file.name,
                message = "正在接收：${file.name}"
            )
            file.name
        }
        progress?.let { publishSync(it) }
    }

    private fun manifestSize(sync: IncomingSync, fileId: Int): Long =
        sync.manifest[fileId]?.optLong("size", 0L) ?: 0L

    private suspend fun handleSyncEnd(conn: Connection, msg: JSONObject) {
        val sync = synchronized(syncLock) {
            val current = incomingSync ?: return
            if (msg.optString("syncId") != current.syncId) return
            incomingSync = null
            current
        }
        try {
            val peerId = boundPeer?.deviceId ?: "peer"
            val targetDir = AppPaths.syncedFilesDir
            targetDir.mkdirs()

            // 本机现有曲库与歌单快照：用于按网络 id 或文件内容 hash 去重
            val localSongs = withContext(Dispatchers.Main.immediate) {
                library.songs + playlists.playlists.flatMap { it.songs }
            }.distinctBy { if (it.isOnline) "online:${it.onlineId}" else it.filePath }
            val existingOnline = HashMap<String, Song>()
            localSongs.forEach { song ->
                song.onlineId?.takeIf { it.isNotBlank() }?.let { id ->
                    existingOnline.putIfAbsent(id, song)
                }
            }
            val neededHashes = HashSet<String>()
            val neededSizes = HashSet<Long>()
            fun collectNeeded(songs: JSONArray) {
                for (i in 0 until songs.length()) {
                    val entry = songs.optJSONObject(i) ?: continue
                    if (entry.optString("kind") != "local") continue
                    val hash = entry.optString("hash")
                    if (hash.isNotBlank()) {
                        neededHashes += hash
                        neededSizes += entry.optLong("size", -1L)
                    }
                }
            }
            for (i in 0 until sync.playlistsJson.length()) {
                val playlist = sync.playlistsJson.optJSONObject(i) ?: continue
                collectNeeded(playlist.optJSONArray("songs") ?: JSONArray())
            }
            collectNeeded(sync.songsJson)
            val existingByHash = HashMap<String, Song>()
            if (neededHashes.isNotEmpty()) {
                val bySize = localSongs
                    .filter { !it.isOnline && it.filePath.isNotBlank() }
                    .groupBy { song ->
                        runCatching { File(song.filePath).length() }.getOrDefault(-1L)
                    }
                for (size in neededSizes) {
                    for (song in bySize[size].orEmpty()) {
                        val file = File(song.filePath)
                        if (!file.isFile) continue
                        val hash = hashFile(file)
                        if (hash.isNotBlank() && hash in neededHashes) {
                            existingByHash.putIfAbsent(hash, song)
                        }
                    }
                }
            }

            // 先把接收完成的临时文件移动到同步文件夹
            for (file in sync.files.values) {
                val entry = sync.manifest[file.fileId]
                if (!file.completed) {
                    runCatching { file.tempFile.delete() }
                    continue
                }
                val safeName = sanitizeFileName(file.name).ifBlank {
                    val fallback = sanitizeFileName(entry?.optString("fileName").orEmpty())
                    fallback.ifBlank { "audio_${file.fileId}.bin" }
                }
                val sourceKey = entry?.optString("sourceKey").orEmpty()
                val hash = entry?.optString("hash").orEmpty().ifBlank { hashFile(file.tempFile) }
                if (hash.isNotBlank() && existingByHash.containsKey(hash)) {
                    // 曲库里已经有相同内容的文件，不再重复保存
                    runCatching { file.tempFile.delete() }
                    continue
                }
                val prefix = if (hash.isNotBlank()) {
                    hash.take(24)
                } else {
                    md5Hex("$peerId:$sourceKey:${file.fileId}")
                }
                val target = File(targetDir, "$prefix-$safeName")
                try {
                    if (target.isFile && target.length() == file.tempFile.length()) {
                        runCatching { file.tempFile.delete() }
                    } else {
                        Files.move(
                            file.tempFile.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                    file.finalFile = target
                } catch (_: Throwable) {
                    try {
                        file.tempFile.copyTo(target, overwrite = true)
                        file.tempFile.delete()
                        file.finalFile = target
                    } catch (_: Throwable) {
                        // 移动失败时留到下面按文件缺失统计
                    }
                }
            }

            var skippedSongs = sync.skipped
            var duplicateSongs = 0
            var newSongs = 0
            val addedLibrarySongs = ArrayList<Song>()
            val addedLibraryKeys = HashSet<String>()
            val resolvedEntries = HashMap<String, Song?>()
            val seenEntries = HashSet<String>()

            fun resolveEntry(entry: JSONObject): Song? {
                if (entry.optString("kind") == "online") {
                    val onlineId = entry.optString("onlineId")
                    val identity = "online:$onlineId"
                    if (identity in seenEntries) return resolvedEntries[identity]
                    seenEntries += identity
                    if (parseOnlineId(onlineId) == null) {
                        skippedSongs += 1
                        resolvedEntries[identity] = null
                        return null
                    }
                    val existing = existingOnline[onlineId]
                    if (existing != null) {
                        duplicateSongs += 1
                        resolvedEntries[identity] = existing
                        return existing
                    }
                    val title = entry.optString("title").ifBlank { "未知曲目" }
                    val artist = entry.optString("artist").ifBlank { "未知艺术家" }
                    val album = entry.optString("album")
                    val durationMs = entry.optLong("durationMs", 0L)
                    val artwork = entry.strOrNull("artworkUrl")?.takeIf { it.isNotBlank() }
                    val remoteJson = entry.strOrNull("remoteJson")?.takeIf { it.isNotBlank() }
                        ?: synthesizeOnlineRaw(onlineId, title, artist, album, artwork, durationMs)
                    val song = Song(
                        id = -onlineId.hashCode().toLong().let { if (it == 0L) -1L else it },
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durationMs,
                        filePath = "",
                        formatInfo = "",
                        addedAtMs = entry.optLong("addedAtMs", 0L),
                        onlineId = onlineId,
                        artworkUrl = artwork,
                        remoteJson = remoteJson
                    )
                    existingOnline[onlineId] = song
                    if (addedLibraryKeys.add(identity)) {
                        addedLibrarySongs += song
                        newSongs += 1
                    }
                    resolvedEntries[identity] = song
                    return song
                }
                val hash = entry.optString("hash")
                val fileId = entry.optInt("fileId", -1)
                val identity = when {
                    hash.isNotBlank() -> "hash:$hash"
                    fileId >= 0 -> "file:$fileId"
                    else -> "key:${entry.optString("sourceKey")}"
                }
                if (identity in seenEntries) return resolvedEntries[identity]
                seenEntries += identity
                val existing = if (hash.isNotBlank()) existingByHash[hash] else null
                if (existing != null) {
                    duplicateSongs += 1
                    resolvedEntries[identity] = existing
                    return existing
                }
                val incoming = if (fileId >= 0) sync.files[fileId] else null
                val finalFile = incoming?.finalFile?.takeIf { it.isFile }
                if (finalFile == null) {
                    skippedSongs += 1
                    resolvedEntries[identity] = null
                    return null
                }
                val song = Song(
                    id = finalFile.absolutePath.hashCode().toLong(),
                    title = entry.optString("title").ifBlank { "未知曲目" },
                    artist = entry.optString("artist").ifBlank { "未知艺术家" },
                    album = entry.optString("album"),
                    durationMs = entry.optLong("durationMs", 0L),
                    filePath = finalFile.absolutePath,
                    formatInfo = entry.optString("formatInfo"),
                    addedAtMs = entry.optLong("addedAtMs", 0L)
                )
                if (hash.isNotBlank()) existingByHash[hash] = song
                if (addedLibraryKeys.add(finalFile.absolutePath)) {
                    addedLibrarySongs += song
                    newSongs += 1
                }
                resolvedEntries[identity] = song
                return song
            }

            val imported = ArrayList<Playlist>()
            val playlistsJson = sync.playlistsJson
            for (i in 0 until playlistsJson.length()) {
                val playlistObj = playlistsJson.optJSONObject(i) ?: continue
                val playlistName = playlistObj.optString("name").ifBlank { "未命名歌单" }
                val playlistId = playlistObj.optString("id").ifBlank { UUID.randomUUID().toString() }
                val songs = ArrayList<Song>()
                val songsJson = playlistObj.optJSONArray("songs") ?: JSONArray()
                for (j in 0 until songsJson.length()) {
                    val entry = songsJson.optJSONObject(j) ?: continue
                    val song = resolveEntry(entry) ?: continue
                    songs += song
                }
                imported += Playlist(playlistId, playlistName, songs)
            }
            for (i in 0 until sync.songsJson.length()) {
                val entry = sync.songsJson.optJSONObject(i) ?: continue
                resolveEntry(entry)
            }
            withContext(Dispatchers.Main.immediate) {
                if (addedLibrarySongs.isNotEmpty()) library.mergeSynced(addedLibrarySongs)
                playlists.applySynced(imported, library.songs)
            }
            var message = "已同步 ${imported.size} 个歌单，新增 $newSongs 首歌曲"
            if (duplicateSongs > 0) message += "，跳过 $duplicateSongs 首已有歌曲"
            if (skippedSongs > 0) message += "，跳过 $skippedSongs 首无法传输的歌曲"
            val ok = true
            safeSend(
                conn,
                JSONObject()
                    .put("type", "sync_result")
                    .put("syncId", sync.syncId)
                    .put("ok", ok)
                    .put("message", message)
                    .put("playlists", imported.size)
                    .put("songs", newSongs)
            )
            publishSync(
                SyncProgress(
                    sending = false,
                    filesDone = sync.totalFiles,
                    totalFiles = sync.totalFiles,
                    bytesDone = sync.totalBytes,
                    totalBytes = sync.totalBytes,
                    currentName = "",
                    finished = true,
                    success = true,
                    message = message
                )
            )
            toast(message)
        } catch (t: Throwable) {
            val message = "同步失败：${t.message ?: "处理数据时出错"}"
            runCatching {
                conn.sendJson(
                    JSONObject()
                        .put("type", "sync_result")
                        .put("syncId", sync.syncId)
                        .put("ok", false)
                        .put("message", message)
                )
            }
            publishSync(
                SyncProgress(
                    sending = false,
                    filesDone = 0,
                    totalFiles = sync.totalFiles,
                    bytesDone = 0L,
                    totalBytes = sync.totalBytes,
                    currentName = "",
                    finished = true,
                    success = false,
                    message = message
                )
            )
            toast(message)
        } finally {
            runCatching { sync.dir.deleteRecursively() }
        }
    }

    private fun abortIncomingSync(message: String?) {
        val sync = synchronized(syncLock) {
            val current = incomingSync ?: return
            incomingSync = null
            current
        }
        for (file in sync.files.values) {
            runCatching { file.out?.close() }
        }
        runCatching { sync.dir.deleteRecursively() }
        if (message != null) {
            onMain {
                syncProgress = syncProgress?.let {
                    if (!it.finished && !it.sending) {
                        it.copy(finished = true, success = false, message = message)
                    } else {
                        it
                    }
                }
            }
            toast(message)
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        if (base.isEmpty()) return ""
        val cleaned = base.replace(Regex("""[\\/:*?"<>|]"""), "_")
        return cleaned.take(120)
    }

    fun release() {
        stats.onChange = null
        FuriganaOverrides.onChange = null
        stats.flush(notify = false)
        player.statsLocalRecorder = null
        searchingActive = false
        discoverable = false
        serverWanted = false
        reconnectJob?.cancel()
        pairJob?.cancel()
        searchJob?.cancel()
        stopResponder()
        serverJob?.cancel()
        syncJob?.cancel()
        positionTickerJob?.cancel()
        pingJob?.cancel()
        pendingPingSeq = -1L
        pendingSyncResult?.let {
            if (!it.isCompleted) it.complete(JSONObject().put("ok", false).put("message", "应用已关闭"))
        }
        failPendingOnlineRequests()
        abortIncomingSync(null)
        failAllPendingFiles()
        clearIncomingTransfers()
        runCatching { activeSession?.close() }
        runCatching { pairConnection?.close() }
        runCatching { incomingPairConnection?.close() }
        runCatching { serverSocket?.close() }
        runCatching { responderSocket?.close() }
        runCatching { searchSocket?.close() }
        player.stateChangeListener = null
        player.sourceReadyListener = null
        player.syncStartGate = null
        player.syncStartBlockedListener = null
        player.playSongResolver = null
        player.queueSongMapper = null
        player.remoteSongResolver = null
        player.onlineUrlResolver = null
        OnlineLyrics.remoteLyricProvider = null
        InterconnectFileCache.resolver = null
        player.autoAdvanceAllowed = null
        player.commandInterceptor = null
        player.setPlaybackSilent(false)
        ioScope.cancel()
    }
}
