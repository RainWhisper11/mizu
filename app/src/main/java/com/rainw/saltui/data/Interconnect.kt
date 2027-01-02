package com.rainw.saltui.data

import android.content.ContentUris
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** 互联连接模式 */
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

/** 允许免密配对的设备（被连接方保存） */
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

/** 本机作为被连接方时，正在等待发起方输入验证码的请求 */
data class IncomingPair(
    val initiatorName: String,
    val code: String
)

/** 本机作为发起方时的配对进度 */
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

private const val PREFS = "interconnect"
private const val DISCOVERY_PORT = 45874
private const val SERVER_PORT = 45873
/** 用户手动断开“我的设备”后，12 小时内不自动重连，除非期间主动尝试手动连接 */
private const val MY_DEVICE_AUTO_MUTE_MS = 12L * 60 * 60 * 1000
private const val MAX_CACHE_COUNT = 20
private const val MAX_CACHE_BYTES = 1024L * 1024L * 1024L
private const val CHUNK_SIZE = 64 * 1024
private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private const val TAG = "MizuInterconnect"

/**
 * 供封面读取等 UI 层访问互联缓存文件：
 * 对端本地歌曲的封面信息在收到的缓存文件里，文件到位后 version 递增触发重载。
 */
object InterconnectFileCache {
    @Volatile
    var resolver: ((String) -> File?)? = null

    var version by mutableStateOf(0)
        private set

    fun resolve(key: String): File? = resolver?.invoke(key)

    fun notifyFileAvailable() {
        version += 1
    }
}

private fun JSONObject.strOrNull(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name)

private class Connection(val socket: Socket) {
    val input = DataInputStream(socket.getInputStream().buffered())
    val output = DataOutputStream(socket.getOutputStream().buffered())
    private val writeLock = Any()

    @Volatile
    var closed: Boolean = false

    fun sendJson(obj: JSONObject) {
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        synchronized(writeLock) {
            output.writeByte(1)
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }
    }

    fun sendFileChunk(transferId: Int, data: ByteArray, offset: Int, length: Int) {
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
        } catch (t: Throwable) {
            null
        }
    }

    fun close() {
        closed = true
        runCatching { socket.close() }
    }
}

private sealed class Frame {
    data class Json(val obj: JSONObject) : Frame()
    data class Chunk(val transferId: Int, val data: ByteArray) : Frame()
}

private class PendingFile(
    val song: Song,
    val deferred: CompletableDeferred<Boolean>
)

private class IncomingTransfer(
    val key: String,
    val transferId: Int,
    val tempFile: File,
    val out: FileOutputStream,
    val song: Song?,
    val ext: String
) {
    var received: Long = 0L
}

private data class CacheEntry(
    val key: String,
    val fileName: String,
    val size: Long,
    var lastAccess: Long
)

private data class PositionTick(
    val connection: Connection,
    val key: String,
    val positionMs: Long
)

private class OutgoingSyncFile(
    val fileId: Int,
    val uri: Uri,
    val size: Long,
    val name: String,
    val title: String
)

/**
 * 局域网互联管理器：UDP 发现 + TCP 配对/长连接 + 播放状态同步 + 本地歌曲临时传输缓存。
 */
class InterconnectManager(context: Context, player: PlayerController) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val rng = SecureRandom()

    val deviceId: String = resolveDeviceId()
    val deviceName: String = resolveDeviceName()

    /** 统一统计（听歌时长 / 播放次数 / 互联次数），通过 stats_sync 在设备间同步 */
    val stats: ListenStatsStore = ListenStatsStore(appContext, deviceId)

    var boundPeer by mutableStateOf<BoundPeer?>(null)
        private set

    var mode by mutableStateOf(InterconnectMode.Independent)
        private set

    var outputDeviceId by mutableStateOf(deviceId)
        private set

    var linkState by mutableStateOf(LinkState.Disconnected)
        private set

    /** 当前互联连接的应用层往返延迟（毫秒） */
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
    /** 当前已连接的对方设备（仅已连接时非空） */
    val connectedPeer: BoundPeer?
        get() = boundPeer?.takeIf { linkState == LinkState.Connected }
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

    /** 竖屏顶栏空间不足时的简略提示：设备名替换为“其他设备”，且与前后文字不空格隔开 */
    val activeInterconnectHintCompact: String?
        get() {
            connectedPeerDisplayName ?: return null
            return when (mode) {
                InterconnectMode.Independent -> null
                InterconnectMode.Together -> "与其他设备一起听"
                InterconnectMode.Flow -> if (outputDeviceId == deviceId) {
                    "正在当前设备上流转"
                } else {
                    "播放流转至其他设备"
                }
            }
        }

    var trustIncomingPair by mutableStateOf(false)
        private set

    /** 远程共享：已生成连接码，等待其他设备连接 */
    var remoteHosting by mutableStateOf(false)
        private set

    /** 本机作为远程被连接方生成的连接码 */
    var remoteHostCode by mutableStateOf<String?>(null)
        private set

    /** 远程中继启动或连接中 */
    var remoteBusy by mutableStateOf(false)
        private set

    /** 远程连接错误提示 */
    var remoteError by mutableStateOf<String?>(null)
        private set

    /** 当前使用的中继节点（默认 EasyTier 公共共享节点） */
    var remoteRelayNodes by mutableStateOf(DEFAULT_REMOTE_RELAY_NODES)
        private set

    /** 扫码页是否打开 */
    var remoteScanning by mutableStateOf(false)
        private set

    /** 待填入连接码输入框的连接码（扫码或二维码深链触发） */
    var remoteCodePrefill by mutableStateOf<String?>(null)
        private set

    /** 一起听无法开始播放时的提示弹窗文案 */
    var syncBlockedDialog by mutableStateOf<String?>(null)
        private set

    /** 同步全部数据的进度，null 表示未在同步且没有待关闭的结果 */
    var syncProgress by mutableStateOf<SyncProgress?>(null)
        private set

    /** 整库同步数据源：由 App 注入歌单（已解析出歌曲）与本机曲库 */
    var syncPlaylistsProvider: (() -> List<Pair<Playlist, List<Song>>>)? = null
    var syncLibrarySongsProvider: (() -> List<Song>)? = null

    val isSyncing: Boolean get() = syncProgress?.finished == false

    /** 当前绑定是否为远程中继连接（非局域网时不允许整库同步） */
    val isRemoteConnection: Boolean get() = boundRemote

    private var syncJob: Job? = null

    @Volatile
    private var pendingSyncInventory: CompletableDeferred<JSONObject>? = null

    @Volatile
    private var pendingSyncResult: CompletableDeferred<JSONObject>? = null

    @Volatile
    private var currentSyncId: String? = null

    private var player: PlayerController = player

    @Volatile
    private var discoverable = false
    // 启动后临时开放局域网发现的截止时间戳（0 表示未开放）：
    // “我的设备”未连接时一边找对方，一边短暂允许局域网内任意设备发现本机
    @Volatile
    private var tempDiscoverUntil = 0L
    private var tempDiscoverJob: Job? = null
    private var lastDiscoveryTargets = ""

    @Volatile
    private var searchingActive = false

    @Volatile
    private var activeSession: Connection? = null

    @Volatile
    private var protectedKey: String? = null

    @Volatile
    private var pairConnection: Connection? = null

    @Volatile
    private var incomingPairConnection: Connection? = null

    // 播放快照序号与一起听就绪握手
    private var outgoingRevision = 0L
    private var lastRemoteRevision = -1L
    private var trackedCurrentKey: String? = null
    private var localReadyKey: String? = null
    private var localReadySongKey: String? = null
    private var peerReadyKey: String? = null

    private var pairJob: Job? = null
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var responderJob: Job? = null
    private var responderSocket: DatagramSocket? = null
    private var searchJob: Job? = null
    private var searchSocket: DatagramSocket? = null
    private var reconnectJob: Job? = null
    private var myDeviceJob: Job? = null
    private var networkWatchJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var lastNetworkSignature: String? = null
    private var lastMyDeviceAutoAttemptAt = 0L
    private var myDeviceAutoMutedUntil = prefs.getLong("my_device_auto_muted_until", 0L)
    private var positionTickerJob: Job? = null
    private var pingJob: Job? = null
    @Volatile
    private var pingSeq = 0L
    @Volatile
    private var pendingPingSeq = -1L
    @Volatile
    private var pendingPingSentAt = 0L
    @Volatile
    private var pendingPingAt = 0L

    // 远程连接（EasyTier 无 TUN 实例）
    private val remoteTunnel = RemoteTunnel()
    private var remoteStartJob: Job? = null
    private var remoteTunnelProfile: RemoteNetworkProfile? = null
    private var pairingRemote = false
    private var boundRemote = false
    private var remotePendingConnect = false

    private val fileServeMutex = Mutex()
    private val transferSeq = AtomicInteger(1)
    private val pendingFiles = ConcurrentHashMap<String, PendingFile>()
    private val incomingTransfers = ConcurrentHashMap<Int, IncomingTransfer>()
    private val abortedServeKeys = ConcurrentHashMap.newKeySet<String>()

    private val cacheDir = File(appContext.filesDir, "interconnect_cache")
    private val cacheIndexFile = File(cacheDir, "index.json")
    private val cacheLock = Any()
    private val cache = HashMap<String, CacheEntry>()

    init {
        ListenStatsAccess.store = stats
        cacheDir.mkdirs()
        loadCacheIndex()
        InterconnectFileCache.resolver = { key -> cacheFile(key) }
        loadTrustedDevices()
        loadMyDevice()
        loadRelayNodes()
        loadBinding()
        bindPlayer()
        startServer()
        startPositionTicker()
        if (boundRemote) startRestoredRemoteTunnel()
        if (boundPeer?.isClient == true) startReconnectLoop()
        if (myDevice != null) {
            startResponder()
            startNetworkWatch()
            ioScope.launch {
                delay(1500)
                connectMyDeviceNow(auto = true)
            }
        }
    }

    private fun resolveDeviceId(): String {
        val fromSystem = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()
        if (!fromSystem.isNullOrBlank()) return fromSystem
        val saved = prefs.getString("device_id", null)
        if (!saved.isNullOrBlank()) return saved
        return UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
    }

    private fun resolveDeviceName(): String {
        // 优先读取系统设置里 WLAN / 蓝牙界面改过的“设备名称”，读不到再退回厂商 + 型号
        val systemName = runCatching {
            android.provider.Settings.Secure.getString(appContext.contentResolver, "bluetooth_name")
        }.getOrNull()?.trim().orEmpty().ifEmpty {
            runCatching {
                android.provider.Settings.Global.getString(appContext.contentResolver, "device_name")
            }.getOrNull()?.trim().orEmpty()
        }
        if (systemName.isNotEmpty()) return systemName
        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        val raw = when {
            model.isBlank() -> manufacturer.ifBlank { "Android 设备" }
            manufacturer.isBlank() || model.contains(manufacturer, ignoreCase = true) -> model
            else -> "$manufacturer $model"
        }
        return raw.trim().ifBlank { "Android 设备" }
    }

    private fun loadBinding() {
        val peerId = prefs.getString("peer_id", null)?.takeIf { it.isNotBlank() } ?: return
        val peer = BoundPeer(
            deviceId = peerId,
            name = prefs.getString("peer_name", null)?.takeIf { it.isNotBlank() } ?: "Android 设备",
            host = prefs.getString("peer_host", null).orEmpty(),
            port = prefs.getInt("peer_port", SERVER_PORT),
            isClient = prefs.getBoolean("peer_is_client", false),
            secret = prefs.getString("peer_secret", null).orEmpty()
        )
        boundPeer = peer
        mode = InterconnectMode.entries.firstOrNull {
            it.name == prefs.getString("mode", null)
        } ?: InterconnectMode.Independent
        val savedOutput = prefs.getString("output_device", null)
        outputDeviceId = when (savedOutput) {
            deviceId, peer.deviceId -> savedOutput
            else -> deviceId
        }
        val remote = loadRemoteProfileFromPrefs()
        if (remote != null) {
            boundRemote = true
            remoteTunnelProfile = remote
        }
    }

    private fun persistBinding() {
        val peer = boundPeer ?: return
        prefs.edit()
            .putString("peer_id", peer.deviceId)
            .putString("peer_name", peer.name)
            .putString("peer_host", peer.host)
            .putInt("peer_port", peer.port)
            .putBoolean("peer_is_client", peer.isClient)
            .putString("peer_secret", peer.secret)
            .putString("mode", mode.name)
            .putString("output_device", outputDeviceId)
            .apply()
    }

    private fun persistMode() {
        if (boundPeer == null) return
        prefs.edit()
            .putString("mode", mode.name)
            .putString("output_device", outputDeviceId)
            .apply()
    }

    private fun clearBindingPrefs() {
        prefs.edit()
            .remove("peer_id")
            .remove("peer_name")
            .remove("peer_host")
            .remove("peer_port")
            .remove("peer_is_client")
            .remove("peer_secret")
            .remove("mode")
            .remove("output_device")
            .apply()
    }

    // ---------------- 远程连接 ----------------

    private fun loadRelayNodes() {
        val raw = prefs.getString("remote_relay_nodes", null)?.takeIf { it.isNotBlank() }
        val parsed = raw?.let {
            runCatching { JSONArray(it) }.getOrNull()?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optString(i).trim().takeIf(::isValidRelayNode)
                }
            }
        }.orEmpty()
        remoteRelayNodes = parsed.distinct().ifEmpty { DEFAULT_REMOTE_RELAY_NODES }
    }

    fun setRemoteRelayNodes(raw: String): String? {
        val nodes = normalizeRelayNodes(raw)
        if (nodes.isEmpty()) return "至少填写一个中继节点"
        val invalid = nodes.firstOrNull { !isValidRelayNode(it) }
        if (invalid != null) return "节点格式无效：$invalid"
        remoteRelayNodes = nodes
        prefs.edit().putString("remote_relay_nodes", JSONArray(nodes).toString()).apply()
        remoteError = null
        return null
    }

    private fun loadRemoteProfileFromPrefs(): RemoteNetworkProfile? {
        if (!prefs.getBoolean("peer_remote", false)) return null
        val name = prefs.getString("remote_network_name", null)?.takeIf { it.isNotBlank() } ?: return null
        val secret = prefs.getString("remote_network_secret", null)?.takeIf { it.isNotBlank() } ?: return null
        val hostIp = prefs.getString("remote_host_ip", null)?.takeIf { it.isNotBlank() } ?: return null
        val port = prefs.getInt("remote_server_port", 45873)
        val nodesRaw = prefs.getString("remote_relay_nodes_cache", null)
        val nodes = nodesRaw?.let {
            runCatching { JSONArray(it) }.getOrNull()?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optString(i).trim().takeIf(::isValidRelayNode)
                }
            }
        }.orEmpty().ifEmpty { remoteRelayNodes }
        val migratedNodes = if (nodes == LEGACY_DEFAULT_REMOTE_RELAY_NODES) {
            DEFAULT_REMOTE_RELAY_NODES
        } else {
            nodes
        }
        return RemoteNetworkProfile(name, secret, hostIp, port, migratedNodes)
    }

    private fun persistRemoteBinding(profile: RemoteNetworkProfile) {
        prefs.edit()
            .putBoolean("peer_remote", true)
            .putString("remote_network_name", profile.networkName)
            .putString("remote_network_secret", profile.networkSecret)
            .putString("remote_host_ip", profile.hostVirtualIp)
            .putInt("remote_server_port", profile.serverPort)
            .putString(
                "remote_relay_nodes_cache",
                JSONArray(profile.relayNodes).toString()
            )
            .apply()
    }

    private fun clearRemoteBindingPrefs() {
        prefs.edit()
            .remove("peer_remote")
            .remove("remote_network_name")
            .remove("remote_network_secret")
            .remove("remote_host_ip")
            .remove("remote_server_port")
            .remove("remote_relay_nodes_cache")
            .apply()
    }

    private fun startRestoredRemoteTunnel() {
        val peer = boundPeer ?: return
        val profile = remoteTunnelProfile ?: return
        remoteStartJob = ioScope.launch {
            val result = remoteTunnel.start(profile, isHost = !peer.isClient)
            if (result.isFailure) {
                val message = "远程中继启动失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                onMain { remoteError = message }
            }
        }
    }

    /** 作为被连接方生成连接码：启动无 TUN 的 EasyTier 实例并进入可配对状态 */
    fun startRemoteHosting() {
        if (boundPeer != null || remoteBusy || remoteHosting) return
        remoteError = null
        remoteBusy = true
        remoteStartJob?.cancel()
        remoteStartJob = ioScope.launch {
            val profile = RemoteNetworkProfile(
                networkName = randomHex(12),
                networkSecret = randomHex(24),
                hostVirtualIp = "10.144.144.1",
                serverPort = 45873,
                relayNodes = remoteRelayNodes
            )
            val result = remoteTunnel.start(profile, isHost = true)
            val actualIp = result.getOrNull()
            onMain {
                remoteBusy = false
                if (actualIp != null) {
                    val effective = profile.copy(hostVirtualIp = actualIp)
                    remoteTunnelProfile = effective
                    remoteHosting = true
                    remoteHostCode = RemoteCodec.encode(effective)
                } else {
                    val message = "启动远程共享失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                    remoteError = message
                    toast(message)
                }
            }
        }
    }

    fun stopRemoteHosting() {
        if (!remoteHosting && !remoteBusy) return
        remoteStartJob?.cancel()
        remoteHosting = false
        remoteHostCode = null
        remoteBusy = false
        if (boundPeer == null) remoteTunnelProfile = null
        ioScope.launch { remoteTunnel.stop() }
    }

    /** 作为连接方粘贴连接码：启动中继并复用现有验证码配对流程 */
    fun connectRemote(rawCode: String) {
        if (boundPeer != null || remoteBusy || remoteHosting || pairingRemote || remotePendingConnect || outgoingPair != null) return
        val profile = RemoteCodec.decode(rawCode) ?: run {
            remoteError = "连接码无效，请检查是否复制完整"
            toast(remoteError.orEmpty())
            return
        }
        remoteError = null
        remoteBusy = true
        remotePendingConnect = true
        remoteStartJob?.cancel()
        remoteStartJob = ioScope.launch {
            val result = remoteTunnel.start(profile, isHost = false)
            if (result.isFailure) {
                val message = "连接失败：${result.exceptionOrNull()?.message ?: "未知错误"}"
                remotePendingConnect = false
                remoteTunnelProfile = null
                onMain {
                    remoteBusy = false
                    remoteError = message
                    toast(message)
                }
                return@launch
            }
            delay(1200)
            onMain { remoteBusy = false }
            remoteTunnelProfile = profile
            requestPair(
                DiscoveredDevice(
                    deviceId = "remote:${profile.networkName}",
                    name = "远程设备",
                    host = "127.0.0.1",
                    port = REMOTE_FORWARD_PORT
                ),
                remote = true
            )
        }
    }

    /** 离开远程页时取消尚未完成的中继连接尝试；已绑定或正在共享不受影响 */
    fun cancelPendingRemoteConnect() {
        if (!remotePendingConnect || pairingRemote) return
        remoteStartJob?.cancel()
        remotePendingConnect = false
        remoteTunnelProfile = null
        onMain { remoteBusy = false }
        ioScope.launch { remoteTunnel.stop() }
    }

    /** 预填连接码（来自二维码深链），只填充不自动发起连接 */
    fun prefillRemoteCode(code: String) {
        val trimmed = code.trim()
        if (RemoteCodec.decode(trimmed) == null) return
        remoteCodePrefill = trimmed
        remoteError = null
    }

    fun consumeRemoteCodePrefill(): String? {
        val code = remoteCodePrefill
        remoteCodePrefill = null
        return code
    }

    fun startRemoteScan() {
        if (remoteHosting) {
            toast("请先停止共享")
            return
        }
        if (remoteBusy || pairingRemote) return
        remoteScanning = true
    }

    fun stopRemoteScan() {
        remoteScanning = false
    }

    /** 处理扫码结果：识别成功则填充连接码并关闭扫码页，无效结果返回 false 继续扫 */
    fun handleRemoteScanResult(rawText: String): Boolean {
        val code = RemoteConnectLink.extractCode(rawText) ?: return false
        remoteCodePrefill = code
        remoteError = null
        remoteScanning = false
        toast("已填入连接码")
        return true
    }

    private fun cleanupRemoteConnect() {
        pairingRemote = false
        remotePendingConnect = false
        remoteTunnelProfile = null
        onMain { remoteBusy = false }
        ioScope.launch { remoteTunnel.stop() }
    }

    private fun randomHex(length: Int): String {
        val chars = "0123456789abcdef"
        return buildString(length) {
            repeat(length) { append(chars[rng.nextInt(chars.length)]) }
        }
    }

    private fun loadTrustedDevices() {
        val raw = prefs.getString("trusted_devices", null)?.takeIf { it.isNotBlank() }
            ?: return
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return
        val list = ArrayList<TrustedDevice>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("deviceId")
            if (id.isBlank()) continue
            val name = o.optString("name").ifBlank { "Android 设备" }
            if (list.none { it.deviceId == id }) {
                list += TrustedDevice(id, name, o.optString("remark"))
            }
        }
        trustedDevices = list
    }

    private fun saveTrustedDevices() {
        val arr = JSONArray()
        trustedDevices.forEach { device ->
            arr.put(JSONObject().apply {
                put("deviceId", device.deviceId)
                put("name", device.name)
                put("remark", device.remark)
            })
        }
        prefs.edit().putString("trusted_devices", arr.toString()).apply()
    }

    private fun addTrustedDevice(deviceId: String, name: String) {
        val existing = trustedDevices.firstOrNull { it.deviceId == deviceId }
        if (existing != null && existing.name == name) return
        trustedDevices = trustedDevices.filter { it.deviceId != deviceId } +
            TrustedDevice(deviceId, name, existing?.remark.orEmpty())
        saveTrustedDevices()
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
            myDevice = mine.copy(name = trimmed.ifBlank { target.name })
            saveMyDevice()
        }
        saveTrustedDevices()
    }

    /** 取“我的设备”的显示名：优先本地备注 */
    private fun myDeviceDisplayName(deviceId: String, fallback: String): String =
        trustedDevices.firstOrNull { it.deviceId == deviceId }?.remark?.takeIf { it.isNotBlank() }
            ?: fallback

    fun setIncomingTrust(trust: Boolean) {
        if (incomingPair != null) trustIncomingPair = trust
    }

    private fun loadMyDevice() {
        val raw = prefs.getString("my_device", null)?.takeIf { it.isNotBlank() } ?: return
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val id = o.optString("deviceId").trim()
        if (id.isBlank()) return
        myDevice = MyDevice(
            deviceId = id,
            name = o.optString("name").ifBlank { "Android 设备" },
            host = o.optString("host"),
            port = o.optInt("port", SERVER_PORT)
        )
    }

    private fun saveMyDevice() {
        val device = myDevice
        if (device == null) {
            prefs.edit().remove("my_device").apply()
            return
        }
        val json = JSONObject().apply {
            put("deviceId", device.deviceId)
            put("name", device.name)
            put("host", device.host)
            put("port", device.port)
        }
        prefs.edit().putString("my_device", json.toString()).apply()
    }

    /** 从「允许免密连接」列表中移除设备，取消其免密资格 */
    fun removeTrustedDevice(deviceId: String) {
        if (trustedDevices.none { it.deviceId == deviceId }) return
        trustedDevices = trustedDevices.filter { it.deviceId != deviceId }
        if (myDevice?.deviceId == deviceId) {
            myDevice = null
            saveMyDevice()
            stopNetworkWatch()
            if (!discoverable) stopResponder()
            val conn = activeSession
            if (conn != null && boundPeer?.deviceId == deviceId) {
                ioScope.launch {
                    runCatching {
                        conn.sendJson(JSONObject().apply {
                            put("type", "my_device_clear")
                            put("deviceId", deviceId)
                        })
                    }
                }
            }
        }
        saveTrustedDevices()
    }

    /** 设为我的设备：只记录并同步状态，不打断当前已有连接 */
    fun setMyDevice(device: TrustedDevice) {
        onMain {
            if (myDevice?.deviceId == device.deviceId) return@onMain
            myDevice = MyDevice(device.deviceId, device.displayName)
            saveMyDevice()
            startNetworkWatch()
            toast("已设为我的设备")
            val conn = activeSession
            val peer = boundPeer
            if (conn != null && peer?.deviceId == device.deviceId) {
                ioScope.launch {
                    runCatching {
                        conn.sendJson(JSONObject().apply {
                            put("type", "my_device_set")
                            put("deviceId", deviceId)
                            put("name", deviceName)
                        })
                    }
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
            saveMyDevice()
            stopNetworkWatch()
            if (!discoverable) stopResponder()
            toast("已取消设为我的设备")
            val conn = activeSession
            if (conn != null && boundPeer?.deviceId == old.deviceId) {
                ioScope.launch {
                    runCatching {
                        conn.sendJson(JSONObject().apply {
                            put("type", "my_device_clear")
                            put("deviceId", deviceId)
                        })
                    }
                }
            }
        }
    }

    /** 应用启动 / 回到前台时调用：智能触发一次我的设备连接 */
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
                prefs.edit().putLong("my_device_auto_muted_until", 0L).apply()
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
     * “我的设备”未连接时临时开放一小段局域网可发现窗口：拉起源码应答，到期自动失效。
     * 不修改 discoverable（那是“停在互联页”的持久状态），窗口过期后回落到原有规则（仅应答我的设备）。
     */
    private fun openTempDiscovery(durationMs: Long) {
        if (myDevice == null) return
        if (activeSession != null || boundPeer != null) return
        tempDiscoverUntil = System.currentTimeMillis() + durationMs
        startResponder()
        tempDiscoverJob?.cancel()
        tempDiscoverJob = ioScope.launch {
            delay(durationMs)
            tempDiscoverUntil = 0L
        }
    }

    /**
     * 网络变化监听：事件驱动（ConnectivityManager 默认网络回调），不再每 5 秒轮询唤醒；
     * 仍只在本机 IP 签名真正变化时触发一次自动连接。注册失败时退回 15 秒低频轮询兜底。
     */
    private fun startNetworkWatch() {
        if (myDevice == null) return
        if (networkCallback != null || networkWatchJob?.isActive == true) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) return
        lastNetworkSignature = localNetworkSignature()
        val callback = object : ConnectivityManager.NetworkCallback() {
            private fun checkChange() {
                if (myDevice == null) return
                val current = localNetworkSignature()
                val previous = lastNetworkSignature
                lastNetworkSignature = current
                if (previous != null && current != previous) {
                    dbg("network signature changed, retry my device")
                    connectMyDeviceNow(auto = true)
                }
            }

            override fun onAvailable(network: Network) {
                checkChange()
            }

            override fun onLost(network: Network) {
                checkChange()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                // 仅网络能力变化，IP 未变时不触发扫描
            }
        }
        val ok = runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess
        if (ok) {
            networkCallback = callback
        } else {
            networkWatchJob?.cancel()
            networkWatchJob = ioScope.launch {
                var last = localNetworkSignature()
                while (isActive) {
                    delay(15_000)
                    if (myDevice == null) break
                    val current = localNetworkSignature()
                    if (current != last) {
                        last = current
                        connectMyDeviceNow(auto = true)
                    }
                }
            }
        }
    }

    private fun stopNetworkWatch() {
        networkWatchJob?.cancel()
        networkWatchJob = null
        val callback = networkCallback
        networkCallback = null
        if (callback != null) {
            runCatching {
                (appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                    ?.unregisterNetworkCallback(callback)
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
            val probe = JSONObject().apply {
                put("type", "discover")
                put("deviceId", deviceId)
            }.toString().toByteArray(Charsets.UTF_8)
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

    private fun dbg(message: String) {
        Log.d(TAG, message)
        InterconnectDebug.log(appContext, message)
    }

    private fun dbgWarn(message: String) {
        Log.w(TAG, message)
        InterconnectDebug.log(appContext, "WARN $message")
    }

    private fun bindPlayer() {
        player.stateChangeListener = {
            protectedKey = player.current?.key
            if (syncActive()) {
                val snap = player.currentSnapshot()
                trackCurrentKey(snap.current?.key)
                sendSnapshotAsync(snap)
                schedulePrefetch(snap)
            }
        }
        player.sourceReadyListener = { song -> onLocalSourceReady(song) }
        player.syncStartGate = { song -> shouldDeferTogetherStart(song) }
        player.syncStartBlockedListener = { syncBlockedDialog = togetherBlockedMessage() }
        player.playSongResolver = { song -> resolvePlayableSongForRemote(song) }
        player.queueSongMapper = { song -> mapSongForRemoteQueue(song) }
        player.commandInterceptor = { cmd ->
            val conn = activeSession
            if (mode == InterconnectMode.Flow &&
                boundPeer != null &&
                conn != null &&
                outputDeviceId != deviceId
            ) {
                ioScope.launch { sendCommand(conn, cmd) }
                true
            } else {
                false
            }
        }
        player.remoteSongResolver = { song -> resolveRemoteSong(song) }
        player.autoAdvanceAllowed = { autoAdvanceAllowed() }
        player.stats = stats
        player.statsLocalRecorder = { localStatsRecorder() }
        stats.onChange = { urgent -> sendStatsAsync(urgent) }
        FuriganaOverrides.onChange = { sendLyricsSyncAsync() }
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

    /** 把本机统计（含已合并的其他设备记录）发给当前对端；非紧急消息稍作延迟合并发送 */
    private fun sendStatsAsync(urgent: Boolean) {
        val conn = activeSession ?: return
        if (conn.closed) return
        ioScope.launch {
            if (!urgent) delay(1200)
            if (conn.closed || activeSession !== conn) return@launch
            runCatching {
                conn.sendJson(statsMessage())
            }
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
        put("overrides", FuriganaOverrides.exportForSync(appContext))
    }

    private fun togetherSyncActive(): Boolean {
        return boundPeer != null &&
            activeSession != null &&
            linkState == LinkState.Connected &&
            mode == InterconnectMode.Together
    }

    private fun isRemoteSyncMode(): Boolean =
        boundRemote && mode != InterconnectMode.Independent

    /** 远程同步队列里的歌曲：已绑定网络链接的本地歌曲改为在线源，未绑定或对端本地歌曲剔除 */
    private fun mapSongForRemoteQueue(song: Song): Song? {
        if (!isRemoteSyncMode()) return song
        if (song.onlineId != null) return song
        if (song.ownerId != null) return null
        return OnlineMatchStore.get(appContext, song.key)?.toSong()
    }

    /** 远程同步时用户点歌：绑定了网络链接的本地歌曲改用在线源，未绑定则拦截并提示 */
    private fun resolvePlayableSongForRemote(song: Song): Song? {
        if (!isRemoteSyncMode()) return song
        if (song.onlineId != null) return song
        if (song.ownerId != null) return null
        val matched = OnlineMatchStore.get(appContext, song.key)
        if (matched != null) return matched.toSong()
        syncBlockedDialog = "远程连接不支持同步本地歌曲。可在菜单中给它绑定网络链接来同步"
        return null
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

    fun dismissSyncBlockedDialog() {
        syncBlockedDialog = null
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
        dbg("本机源就绪 key=$key raw=${song.key} together=${togetherSyncActive()}")
        if (!togetherSyncActive()) return
        val conn = activeSession ?: return
        ioScope.launch {
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "source_ready")
                    put("key", key)
                })
            }.onFailure {
                dbgWarn("发送 source_ready 失败: ${it.message}")
                handleConnWriteFailure(conn, "发送 source_ready 失败: ${it.message}")
            }
        }
    }

    private fun shouldDeferTogetherStart(song: Song): Boolean {
        if (!togetherSyncActive()) return false
        val key = syncKey(song)
        val localReady = localReadyKey == key
        val peerReady = peerReadyKey == key
        val defer = !(localReady && peerReady)
        dbg("syncStartGate key=$key localReady=$localReadyKey peerReady=$peerReadyKey defer=$defer")
        return defer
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
        if (linkState != LinkState.Connected) return true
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

    // ---------------- 对外操作 ----------------

    /** 当前没有建立连接时清掉重启恢复出来的旧绑定，让设备重新可被发现 / 搜索 */
    fun clearStaleBindingIfDisconnected() {
        if (boundPeer == null) return
        if (linkState == LinkState.Connected || activeSession != null) return
        resetBoundState(closeConnection = null)
    }

    /** 停在互联页时设为 true，才响应局域网发现和配对请求 */
    fun setDiscoverable(value: Boolean) {
        dbg("discover setDiscoverable called value=$value current=$discoverable boundPeer=${boundPeer?.deviceId} link=$linkState active=${activeSession != null}")
        if (discoverable == value) return
        discoverable = value
        if (value) {
            clearStaleBindingIfDisconnected()
            startResponder()
        } else {
            stopResponder()
            cancelIncomingPair()
            cancelOutgoingPair()
            stopSearching()
            // 绑定了“我的设备”时保留发现应答，方便对方在同一局域网自动连接
            if (myDevice != null) startResponder()
        }
    }

    fun startSearching() {
        if (searchingActive) return
        dbg("discover search start deviceId=$deviceId")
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
                DatagramSocket().apply { broadcast = true; soTimeout = 250 }
            } catch (t: Throwable) {
                dbg("discover search socket create failed: ${t.message}")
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
                        val probe = JSONObject().apply {
                            put("type", "discover")
                            put("deviceId", deviceId)
                        }.toString().toByteArray(Charsets.UTF_8)
                        probeBytes = probe
                        sendDiscovery(socket, probe)
                    }
                    // 部分路由器会隔离广播包或设备上有 VPN 干扰广播，额外用同网段单播探测兜底
                    if (now - lastUnicastSend > 4000L) {
                        lastUnicastSend = now
                        val probe = probeBytes ?: JSONObject().apply {
                            put("type", "discover")
                            put("deviceId", deviceId)
                        }.toString().toByteArray(Charsets.UTF_8)
                        sendUnicastDiscovery(socket, probe)
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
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
                    } catch (e: Throwable) {
                        if (!isActive || !searchingActive) break else continue
                    }
                    val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                    val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                    val type = obj.optString("type")
                    if (type != "offer") {
                        dbg("discover search ignore type=$type from=${packet.address?.hostAddress}:${packet.port}")
                        continue
                    }
                    val id = obj.optString("deviceId")
                    if (id.isBlank() || id == deviceId) {
                        dbg("discover search skip offer id=$id self=$deviceId")
                        continue
                    }
                    val host = packet.address?.hostAddress ?: continue
                    val port = obj.optInt("port", SERVER_PORT)
                    val name = obj.optString("name").ifBlank { "Android 设备" }
                    dbg("discover search offer id=$id name=$name host=$host port=$port")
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
            dbg("discover search targets=$targetText")
        }
        for (target in targets) {
            runCatching {
                socket.send(DatagramPacket(bytes, bytes.size, target, DISCOVERY_PORT))
            }.onFailure {
                dbg("discover search send -> ${target.hostAddress} failed: ${it.message}")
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
            dbg("discover search unicast probe sent=$sent failed=$failed")
        }
    }

    fun requestPair(
        device: DiscoveredDevice,
        remote: Boolean = false,
        asMyDevice: Boolean = false,
        silent: Boolean = false
    ) {
        if (boundPeer != null || outgoingPair != null || pairJob?.isActive == true) return
        pairingRemote = remote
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
            } catch (t: Throwable) {
                if (!silent) {
                    onMain {
                        if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                    }
                    if (remote) {
                        remoteError = "无法连接对方设备"
                        cleanupRemoteConnect()
                    }
                    if (isActive) toast("无法连接对方设备")
                }
                return@launch
            }
            val conn = Connection(socket)
            pairConnection = conn
            var verified = false
            var endedReason: String? = null
            try {
                conn.sendJson(JSONObject().apply {
                    put("type", "pair_request")
                    put("deviceId", deviceId)
                    put("name", deviceName)
                    put("port", SERVER_PORT)
                    put("secret", secret)
                    put("myDevice", asMyDevice)
                })
                while (isActive && !verified) {
                    val frame = conn.readFrame() ?: break
                    val msg = (frame as? Frame.Json)?.obj ?: break
                    when (msg.optString("type")) {
                        "pair_ready" -> {
                            if (silent) {
                                endedReason = "对方未允许免密连接"
                                break
                            }
                            socket.soTimeout = 0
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
                                dbg("requestPair result ok peer=$peerName id=$peerId")
                                withContext(Dispatchers.Main.immediate) {
                                    outgoingPair = null
                                    if (pairConnection === conn) pairConnection = null
                                    boundPeer = BoundPeer(
                                        deviceId = peerId,
                                        name = peerName,
                                        host = host,
                                        port = device.port,
                                        isClient = true,
                                        secret = secret
                                    )
                                    if (remote) {
                                        val profile = remoteTunnelProfile
                                        if (profile != null) {
                                            boundRemote = true
                                            persistRemoteBinding(profile)
                                        }
                                        pairingRemote = false
                                        remotePendingConnect = false
                                        remoteError = null
                                        mode = InterconnectMode.Together
                                    } else {
                                        boundRemote = false
                                        pairingRemote = false
                                        remotePendingConnect = false
                                        mode = InterconnectMode.Flow
                                    }
                                    outputDeviceId = if (remote) deviceId else peerId
                                    persistBinding()
                                    toast("已与「$peerName」互联")
                                    dbg("requestPair bound done peer=$peerName mode=$mode")
                                }
                                verified = true
                                socket.soTimeout = 0
                                dbg("requestPair attach start")
                                attachSession(conn, clientSide = true)
                                dbg("requestPair attach done")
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
                    }
                }
            } catch (t: Throwable) {
                if (isActive) endedReason = "连接失败：${t.message ?: "未知错误"}"
                dbgWarn("requestPair error: ${t.javaClass.simpleName}: ${t.message}")
            } finally {
                if (!verified) {
                    runCatching { conn.close() }
                    if (pairConnection === conn) pairConnection = null
                    val wasRemote = pairingRemote
                    if (!silent) {
                        onMain {
                            if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                        }
                        if (wasRemote) {
                            if (endedReason != null) remoteError = endedReason
                            cleanupRemoteConnect()
                        }
                        if (isActive && endedReason != null) toast(endedReason)
                    }
                    pairingRemote = false
                }
            }
        }
    }

    fun submitPairCode(code: String) {
        val current = outgoingPair ?: return
        val trimmed = code.trim().uppercase()
        if (!current.ready || current.submitting) {
            onMain { outgoingPair = current.copy(error = "请输入 6 位验证码") }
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
                conn.sendJson(JSONObject().apply {
                    put("type", "pair_verify")
                    put("code", trimmed)
                })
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
        // 只取消“用户可见的发起配对”或远程配对；静默的“我的设备”自动连接没有 outgoingPair，
        // 不能在页面/状态变化时被误取消（会打断 attachSession 导致刚连上就断开）
        if (outgoingPair == null && !pairingRemote) return
        val wasRemote = pairingRemote
        onMain { outgoingPair = null }
        pairJob?.cancel()
        pairJob = null
        val conn = pairConnection
        pairConnection = null
        if (wasRemote) cleanupRemoteConnect()
        if (conn != null) {
            ioScope.launch {
                runCatching { conn.sendJson(JSONObject().put("type", "pair_cancel")) }
                conn.close()
            }
        }
    }

    fun cancelIncomingPair() {
        onMain {
            incomingPair = null
            trustIncomingPair = false
        }
        val conn = incomingPairConnection
        incomingPairConnection = null
        if (conn != null) {
            ioScope.launch {
                runCatching {
                    conn.sendJson(JSONObject().apply {
                        put("type", "pair_result")
                        put("ok", false)
                        put("error", "cancelled")
                    })
                }
                conn.close()
            }
        }
    }

    fun chooseMode(newMode: InterconnectMode) {
        val peer = boundPeer ?: return
        if (mode == newMode) return
        val oldMode = mode
        mode = newMode
        peerReadyKey = null
        if (newMode == InterconnectMode.Flow && oldMode != InterconnectMode.Flow) {
            outputDeviceId = deviceId
        }
        if (newMode != InterconnectMode.Flow) {
            outputDeviceId = deviceId
        }
        persistMode()
        updateOutputSilent()
        val conn = activeSession
        val snapshot = if (newMode != InterconnectMode.Independent && conn != null) {
            player.currentSnapshot().copy(revision = ++outgoingRevision)
        } else {
            null
        }
        if (snapshot != null) schedulePrefetch(snapshot)
        if (conn != null) {
            ioScope.launch {
                runCatching {
                    val msg = JSONObject().apply {
                        put("type", "mode_changed")
                        put("mode", newMode.name)
                        put("outputDeviceId", outputDeviceId)
                    }
                    if (snapshot != null) msg.put("snapshot", encodeSnapshot(snapshot))
                    conn.sendJson(msg)
                }.onFailure {
                    handleConnWriteFailure(conn, "发送 mode_changed 失败: ${it.message}")
                    return@launch
                }
                // 必须等 mode_changed 发完再补发 source_ready，否则对方可能还在旧模式而忽略
                if (newMode == InterconnectMode.Together) {
                    withContext(Dispatchers.Main.immediate) {
                        if (activeSession === conn && mode == InterconnectMode.Together) {
                            player.notifySourceReadyAgain()
                        }
                    }
                }
            }
        } else if (newMode == InterconnectMode.Together) {
            player.notifySourceReadyAgain()
        }
    }

    fun setOutputDevice(targetId: String) {
        val peer = boundPeer ?: return
        if (mode != InterconnectMode.Flow) return
        if (targetId != deviceId && targetId != peer.deviceId) return
        if (outputDeviceId == targetId) return
        outputDeviceId = targetId
        persistMode()
        updateOutputSilent()
        val conn = activeSession ?: return
        val snapshot = player.currentSnapshot().copy(revision = ++outgoingRevision)
        schedulePrefetch(snapshot)
        ioScope.launch {
            runCatching {
                val msg = JSONObject().apply {
                    put("type", "output_changed")
                    put("outputDeviceId", targetId)
                    put("snapshot", encodeSnapshot(snapshot))
                }
                conn.sendJson(msg)
            }
        }
    }

    /** 用户主动断开连接：随后 12 小时内不自动重连「我的设备」 */
    fun unbind() {
        if (boundPeer == null) return
        val conn = activeSession
        myDeviceAutoMutedUntil = System.currentTimeMillis() + MY_DEVICE_AUTO_MUTE_MS
        prefs.edit().putLong("my_device_auto_muted_until", myDeviceAutoMutedUntil).apply()
        resetBoundState(closeConnection = null)
        if (conn != null) {
            ioScope.launch {
                runCatching { conn.sendJson(JSONObject().put("type", "unbind")) }
                delay(80)
                conn.close()
            }
        }
        toast("已断开连接")
    }

    private fun resetBoundState(closeConnection: Connection?) {
        // 流转/一起听模式下真正断开已建立的会话时，两侧都自动暂停；独立模式不干涉播放
        val pauseOnDisconnect = activeSession != null &&
            (mode == InterconnectMode.Flow || mode == InterconnectMode.Together)
        // 断开前先暂停：此刻连接仍在，本机暂停会顺带发出一次 isPlaying=false 的快照，
        // 让对端即使还没收到 unbind 也能立刻停住，避免断开瞬间两边同时出声
        if (pauseOnDisconnect) player.pauseForSync()
        activeSession = null
        linkState = LinkState.Disconnected
        linkLatencyMs = null
        pingJob?.cancel()
        pingJob = null
        pendingPingSeq = -1L
        boundPeer = null
        mode = InterconnectMode.Independent
        outputDeviceId = deviceId
        clearBindingPrefs()
        clearRemoteBindingPrefs()
        boundRemote = false
        remoteTunnelProfile = null
        pairingRemote = false
        remotePendingConnect = false
        remoteStartJob?.cancel()
        remoteStartJob = null
        ioScope.launch { remoteTunnel.stop() }
        onMain {
            remoteHosting = false
            remoteHostCode = null
            remoteBusy = false
            remoteError = null
        }
        reconnectJob?.cancel()
        reconnectJob = null
        pairJob?.cancel()
        pairJob = null
        pairConnection?.close()
        pairConnection = null
        incomingPairConnection?.close()
        incomingPairConnection = null
        onMain {
            incomingPair = null
            outgoingPair = null
            trustIncomingPair = false
        }
        searchingActive = false
        searchJob?.cancel()
        searchJob = null
        runCatching { searchSocket?.close() }
        searchSocket = null
        onMain {
            searching = false
            searchDevices = emptyList()
        }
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
        peerReadyKey = null
        syncJob?.cancel()
        syncJob = null
        pendingSyncInventory?.let {
            if (!it.isCompleted) it.complete(JSONObject().put("ok", false))
        }
        pendingSyncInventory = null
        pendingSyncResult?.let {
            if (!it.isCompleted) {
                it.complete(JSONObject().put("ok", false).put("message", "连接已断开"))
            }
        }
        pendingSyncResult = null
        onMain { syncProgress = null }
        failAllPendingFiles()
        clearIncomingTransfers()
        clearCache()
        if (closeConnection != null) {
            ioScope.launch { closeConnection.close() }
        }
    }

    fun release() {
        discoverable = false
        stopResponder()
        stopNetworkWatch()
        searchingActive = false
        searchJob?.cancel()
        runCatching { searchSocket?.close() }
        pairJob?.cancel()
        pairConnection?.close()
        incomingPairConnection?.close()
        reconnectJob?.cancel()
        positionTickerJob?.cancel()
        pingJob?.cancel()
        pingJob = null
        linkLatencyMs = null
        pendingPingSeq = -1L
        remoteStartJob?.cancel()
        remoteStartJob = null
        syncJob?.cancel()
        syncJob = null
        pendingSyncResult?.let {
            if (!it.isCompleted) {
                it.complete(JSONObject().put("ok", false).put("message", "连接已断开"))
            }
        }
        pendingSyncResult = null
        pendingSyncInventory?.let {
            if (!it.isCompleted) it.complete(JSONObject().put("ok", false))
        }
        pendingSyncInventory = null
        runCatching { remoteTunnel.stopNow() }
        serverJob?.cancel()
        runCatching { serverSocket?.close() }
        activeSession?.close()
        failAllPendingFiles()
        clearIncomingTransfers()
        player.stateChangeListener = null
        player.sourceReadyListener = null
        player.syncStartGate = null
        player.commandInterceptor = null
        player.remoteSongResolver = null
        player.autoAdvanceAllowed = null
        stats.onChange = null
        FuriganaOverrides.onChange = null
        stats.flush(notify = false)
        player.statsLocalRecorder = null
        player.syncStartBlockedListener = null
        player.playSongResolver = null
        player.queueSongMapper = null
        player.setPlaybackSilent(false)
        InterconnectFileCache.resolver = null
        ioScope.cancel()
    }

    // ---------------- 网络服务端 ----------------

    private fun startServer() {
        if (serverJob?.isActive == true) return
        serverJob = ioScope.launch {
            while (isActive) {
                val socket = try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(SERVER_PORT))
                    }
                } catch (t: Throwable) {
                    delay(1500)
                    continue
                }
                serverSocket = socket
                try {
                    while (isActive) {
                        val client = try {
                            socket.accept()
                        } catch (t: Throwable) {
                            if (!isActive) break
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
        attachSession(conn, clientSide = false)
    }

    private fun handleRemoteHostBound(socket: Socket): Boolean {
        val isRemote = remoteHosting && socket.inetAddress?.isLoopbackAddress == true
        if (isRemote) {
            remoteTunnelProfile?.let { persistRemoteBinding(it) }
            boundRemote = true
            remoteError = null
        } else {
            boundRemote = false
            clearRemoteBindingPrefs()
            if (remoteHosting) {
                remoteTunnelProfile = null
                ioScope.launch { remoteTunnel.stop() }
            }
        }
        if (remoteHosting) {
            remoteHosting = false
            remoteHostCode = null
        }
        return isRemote
    }

    private suspend fun handlePairAsServer(conn: Connection, socket: Socket, obj: JSONObject) {
        val reqDeviceId = obj.optString("deviceId")
        val reqName = obj.optString("name").ifBlank { "Android 设备" }
        val reqPort = obj.optInt("port", SERVER_PORT)
        val secret = obj.optString("secret")
        if (reqDeviceId.isBlank() || secret.isBlank()) {
            conn.close()
            return
        }
        val allowedByMyDevice = myDevice != null && reqDeviceId == myDevice?.deviceId
        if ((!discoverable && !remoteHosting && !allowedByMyDevice && !tempDiscoveryActive()) || boundPeer != null) {
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "pair_result")
                    put("ok", false)
                    put("error", "declined")
                })
            }
            conn.close()
            return
        }
        // 远程连接：双方都经过同一 EasyTier 中继隧道，直接完成配对，不再输入 6 位验证码
        val isRemotePair = remoteHosting && socket.inetAddress?.isLoopbackAddress == true
        if (isRemotePair) {
            val host = socket.inetAddress?.hostAddress.orEmpty()
            withContext(Dispatchers.Main.immediate) {
                boundPeer = BoundPeer(
                    deviceId = reqDeviceId,
                    name = reqName,
                    host = host,
                    port = reqPort,
                    isClient = false,
                    secret = secret
                )
                mode = InterconnectMode.Together
                outputDeviceId = deviceId
                handleRemoteHostBound(socket)
                persistBinding()
                toast("已与「$reqName」互联")
            }
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "pair_result")
                    put("ok", true)
                    put("deviceId", deviceId)
                    put("name", deviceName)
                })
            }
            socket.soTimeout = 0
            attachSession(conn, clientSide = false)
            return
        }
        // 已允许免密连接的设备，或对方明确发起“我的设备”绑定：不弹验证码，直接完成配对
        val wantsMyDevice = obj.optBoolean("myDevice", false)
        val currentMyDevice = myDevice
        val canBindMyDevice = wantsMyDevice &&
            (currentMyDevice == null || currentMyDevice.deviceId == reqDeviceId)
        if (trustedDevices.any { it.deviceId == reqDeviceId } || canBindMyDevice) {
            val host = socket.inetAddress?.hostAddress.orEmpty()
            withContext(Dispatchers.Main.immediate) {
                boundPeer = BoundPeer(
                    deviceId = reqDeviceId,
                    name = reqName,
                    host = host,
                    port = reqPort,
                    isClient = false,
                    secret = secret
                )
                outputDeviceId = deviceId
                addTrustedDevice(reqDeviceId, reqName)
                if (canBindMyDevice) {
                    myDevice = MyDevice(
                        reqDeviceId,
                        myDeviceDisplayName(reqDeviceId, reqName),
                        host,
                        reqPort
                    )
                    saveMyDevice()
                    startNetworkWatch()
                }
                val remote = handleRemoteHostBound(socket)
                mode = if (remote) InterconnectMode.Together else InterconnectMode.Flow
                persistBinding()
                toast("已与「$reqName」互联")
            }
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "pair_result")
                    put("ok", true)
                    put("deviceId", deviceId)
                    put("name", deviceName)
                })
            }
            socket.soTimeout = 0
            attachSession(conn, clientSide = false)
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
        var success = false
        try {
            while (currentCoroutineContext().isActive && !success) {
                val frame = conn.readFrame() ?: break
                val msg = (frame as? Frame.Json)?.obj ?: break
                when (msg.optString("type")) {
                    "pair_verify" -> {
                        val given = msg.optString("code").trim().uppercase()
                        if (given == code) {
                            val host = socket.inetAddress?.hostAddress.orEmpty()
                            val peerName = deviceName
                            withContext(Dispatchers.Main.immediate) {
                                val remember = trustIncomingPair
                                incomingPair = null
                                trustIncomingPair = false
                                incomingPairConnection = null
                                boundPeer = BoundPeer(
                                    deviceId = reqDeviceId,
                                    name = reqName,
                                    host = host,
                                    port = reqPort,
                                    isClient = false,
                                    secret = secret
                                )
                                outputDeviceId = deviceId
                                if (remember) addTrustedDevice(reqDeviceId, reqName)
                                val remote = handleRemoteHostBound(socket)
                                mode = if (remote) InterconnectMode.Together else InterconnectMode.Flow
                                persistBinding()
                                toast("已与「$reqName」互联")
                            }
                            runCatching {
                                conn.sendJson(JSONObject().apply {
                                    put("type", "pair_result")
                                    put("ok", true)
                                    put("deviceId", deviceId)
                                    put("name", peerName)
                                })
                            }
                            success = true
                            socket.soTimeout = 0
                            attachSession(conn, clientSide = false)
                        } else {
                            runCatching {
                                conn.sendJson(JSONObject().apply {
                                    put("type", "pair_result")
                                    put("ok", false)
                                    put("error", "wrong_code")
                                })
                            }
                        }
                    }

                    "pair_cancel" -> break
                    else -> {}
                }
            }
        } finally {
            if (!success) {
                if (incomingPairConnection === conn) incomingPairConnection = null
                onMain {
                    incomingPair = null
                    trustIncomingPair = false
                }
                runCatching {
                    conn.sendJson(JSONObject().apply {
                        put("type", "pair_result")
                        put("ok", false)
                        put("error", "cancelled")
                    })
                }
                conn.close()
            }
        }
    }

    private fun generateCode(): String {
        val sb = StringBuilder(6)
        repeat(6) {
            sb.append(CODE_CHARS[rng.nextInt(CODE_CHARS.length)])
        }
        return sb.toString()
    }

    private suspend fun attachSession(conn: Connection, clientSide: Boolean) {
        dbg("attachSession enter clientSide=$clientSide peer=${boundPeer?.name} link=$linkState")
        // 一次成功连接全局只记 1 次：只由发起连接的客户端一侧计数
        if (clientSide) stats.incrementConnect()
        val snapshotToSend: PlaybackSnapshot? = withContext(Dispatchers.Main.immediate) {
            val old = activeSession
            if (old != null && old !== conn) old.close()
            activeSession = conn
            linkState = LinkState.Connected
            linkLatencyMs = null
            pendingPingSeq = -1L
            if (pairConnection === conn) pairConnection = null
            if (incomingPairConnection === conn) incomingPairConnection = null
            incomingPair = null
            outgoingPair = null
            protectedKey = player.current?.key
            lastRemoteRevision = -1L
            trackedCurrentKey = player.current?.key
            localReadyKey = null
            peerReadyKey = null
            updateOutputSilent()
            // 流转/一起听连接时两端都发初始快照，由接收端按模式与双方状态决定采用哪一端
            val send = mode != InterconnectMode.Independent
            if (send) player.currentSnapshot().copy(revision = ++outgoingRevision) else null
        }
        dbg("attachSession state set active=${activeSession === conn} link=$linkState peer=${boundPeer?.name}")
        ioScope.launch { readActiveLoop(conn) }
        startPingLoop(conn)
        // 断线/解绑会取消位置轮询，每次建立连接后都要重新启动
        startPositionTicker()
        // 连上“我的设备”时更新地址并同步双向绑定状态
        val myPeer = withContext(Dispatchers.Main.immediate) {
            val peer = boundPeer
            val mine = myDevice
            if (peer != null && mine != null && peer.deviceId == mine.deviceId) {
                val displayName = myDeviceDisplayName(mine.deviceId, peer.name)
                if (mine.host != peer.host || mine.port != peer.port || mine.name != displayName) {
                    myDevice = mine.copy(host = peer.host, port = peer.port, name = displayName)
                    saveMyDevice()
                }
                peer
            } else null
        }
        if (myPeer != null) {
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "my_device_set")
                    put("deviceId", deviceId)
                    put("name", deviceName)
                })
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
        dbg("readActiveLoop start")
        try {
            while (true) {
                val frame = conn.readFrame()
                if (frame == null) {
                    dbg("readActiveLoop EOF closed=${conn.closed}")
                    break
                }
                try {
                    when (frame) {
                        is Frame.Json -> handleActiveMessage(conn, frame.obj)
                        is Frame.Chunk -> handleFileChunk(frame)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    dbgWarn("handleActiveMessage error type=${(frame as? Frame.Json)?.obj?.optString("type")}: ${t.message}")
                }
            }
        } finally {
            val wasActive = withContext(Dispatchers.Main.immediate) {
                if (activeSession === conn) {
                    dbg("readActiveLoop exit active=true")
                    onConnectionLost(conn)
                    true
                } else {
                    false
                }
            }
            if (wasActive) {
                // onConnectionLost 已处理状态
            }
            conn.close()
        }
    }

    private fun onConnectionLost(conn: Connection) {
        if (activeSession !== conn) return
        // 意外断开与对方主动断开行为一致：自动解除绑定并清理远程中继
        resetBoundState(closeConnection = null)
        toast("连接已断开")
    }

    private fun startReconnectLoop() {
        if (reconnectJob?.isActive == true) return
        reconnectJob = ioScope.launch {
            while (isActive) {
                val peer = withContext(Dispatchers.Main.immediate) { boundPeer }
                if (peer == null || !peer.isClient) return@launch
                if (activeSession != null) {
                    delay(1000)
                    continue
                }
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession == null && boundPeer != null) {
                        linkState = LinkState.Connecting
                    }
                }
                val ok = tryConnect(peer)
                delay(if (ok) 1000 else 2500)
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
        } catch (t: Throwable) {
            return false
        }
        val conn = Connection(socket)
        return try {
            conn.sendJson(JSONObject().apply {
                put("type", "hello")
                put("deviceId", deviceId)
                put("secret", peer.secret)
            })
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
            attachSession(conn, clientSide = true)
            true
        } catch (t: Throwable) {
            conn.close()
            false
        }
    }

    // ---------------- 发现应答 ----------------

    private fun startResponder() {
        if (responderJob?.isActive == true) return
        dbg("discover responder start deviceId=$deviceId")
        responderJob = ioScope.launch {
            while (isActive && (discoverable || myDevice != null)) {
                val socket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress(DISCOVERY_PORT))
                    }
                } catch (t: Throwable) {
                    dbg("discover responder bind port=$DISCOVERY_PORT failed: ${t.message}")
                    delay(1200)
                    continue
                }
                dbg("discover responder bind ok port=$DISCOVERY_PORT")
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
                        } catch (e: SocketTimeoutException) {
                            continue
                        } catch (e: Throwable) {
                            break
                        }
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        val obj = runCatching { JSONObject(text) }.getOrNull() ?: continue
                        val type = obj.optString("type")
                        if (type != "discover") {
                            dbg("discover responder ignore type=$type from=${packet.address?.hostAddress}:${packet.port}")
                            continue
                        }
                        val senderId = obj.optString("deviceId")
                        if (boundPeer != null) {
                            dbg("discover responder skip discover from=$senderId boundPeer=${boundPeer?.deviceId}")
                            continue
                        }
                        if (senderId == deviceId) {
                            dbg("discover responder skip self discover")
                            continue
                        }
                        if (!discoverable && !tempDiscoveryActive() && senderId != myDevice?.deviceId) {
                            dbg("discover responder skip discover from=$senderId not my device")
                            continue
                        }
                        val reply = JSONObject().apply {
                            put("type", "offer")
                            put("deviceId", deviceId)
                            put("name", deviceName)
                            put("port", SERVER_PORT)
                        }.toString().toByteArray(Charsets.UTF_8)
                        runCatching {
                            socket.send(
                                DatagramPacket(reply, reply.size, packet.address, packet.port)
                            )
                        }.onSuccess {
                            dbg("discover responder offer sent to=${packet.address?.hostAddress}:${packet.port} for=$senderId")
                        }.onFailure {
                            dbg("discover responder offer send failed: ${it.message}")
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

    // ---------------- 连接消息处理 ----------------

    private suspend fun handleActiveMessage(conn: Connection, msg: JSONObject) {
        when (msg.optString("type")) {
            "sync_state" -> {
                val snapshot = decodeSnapshot(msg)
                if (snapshot.revision <= lastRemoteRevision) {
                    dbg("忽略旧 sync_state rev=${snapshot.revision} last=$lastRemoteRevision")
                    return
                }
                val initial = msg.optBoolean("initial", false)
                var applied = false
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn && mode != InterconnectMode.Independent) {
                        val accept = if (initial) {
                            // 连接时的初始快照：正在播放 > 有当前歌曲 > 优选的同步端（流转输出端 / 一起听客户端）
                            val localSnap = player.currentSnapshot()
                            val localPreferred: Boolean
                            if (mode == InterconnectMode.Flow) {
                                localPreferred = outputDeviceId == deviceId
                            } else {
                                localPreferred = boundPeer?.isClient == true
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
                            dbg("初始 sync_state 比较 rev=${snapshot.revision} local=$localRank remote=$remoteRank mode=$mode preferred=$localPreferred")
                            remoteRank > localRank
                        } else {
                            true
                        }
                        if (accept && snapshot.revision > lastRemoteRevision) {
                            lastRemoteRevision = snapshot.revision
                            trackCurrentKey(snapshot.current?.key)
                            applied = true
                            protectedKey = snapshot.current?.key
                            dbg("应用 sync_state rev=${snapshot.revision} key=${snapshot.current?.key} playing=${snapshot.isPlaying} mode=$mode initial=$initial")
                            player.applyRemoteSnapshot(snapshot)
                        }
                    } else {
                        dbg("未应用 sync_state mode=$mode active=${activeSession === conn}")
                    }
                }
                if (applied) schedulePrefetch(snapshot)
            }

            "source_ready" -> {
                val key = msg.optString("key")
                if (key.isBlank()) return
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn && mode == InterconnectMode.Together) {
                        peerReadyKey = key
                        dbg("收到 source_ready key=$key localReady=$localReadyKey")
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
                    runCatching {
                        conn.sendJson(JSONObject().apply {
                            put("type", "pong")
                            put("seq", seq)
                            put("t", sentAt)
                        })
                    }.onFailure { handleConnWriteFailure(conn, "发送 pong 失败: ${it.message}") }
                }
            }

            "pong" -> {
                val seq = msg.optLong("seq", -1L)
                val sentAt = msg.optLong("t", 0L)
                if (seq == pendingPingSeq && sentAt == pendingPingSentAt) {
                    val rtt = (SystemClock.elapsedRealtime() - sentAt)
                        .coerceIn(0L, 9999L)
                        .toInt()
                    pendingPingSeq = -1L
                    withContext(Dispatchers.Main.immediate) {
                        if (activeSession === conn) linkLatencyMs = rtt
                    }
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
                        persistMode()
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
                if (appliedSnapshot != null) schedulePrefetch(appliedSnapshot!!)
            }

            "output_changed" -> {
                val newOutput = msg.optString("outputDeviceId")
                val snapshot = msg.optJSONObject("snapshot")?.let { decodeSnapshot(it) }
                var appliedSnapshot: PlaybackSnapshot? = null
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        outputDeviceId = resolveOutputDevice(newOutput)
                        persistMode()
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
                if (appliedSnapshot != null) schedulePrefetch(appliedSnapshot!!)
            }

            "my_device_set" -> {
                val id = msg.optString("deviceId")
                val name = msg.optString("name").ifBlank { "Android 设备" }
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
                                saveMyDevice()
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
                            saveMyDevice()
                            stopNetworkWatch()
                            if (!discoverable) stopResponder()
                        }
                    }
                }
            }

            "unbind" -> {
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        resetBoundState(closeConnection = conn)
                        toast("对方已断开连接")
                    }
                }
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
                    FuriganaOverrides.mergeFromSync(appContext, overrides)
                }
            }

            "online_url_request" -> {
                val reqId = msg.optInt("id", -1)
                if (reqId < 0) return
                val raw = if (msg.isNull("remoteJson")) "" else msg.optString("remoteJson")
                val onlineId = msg.optString("onlineId")
                if (raw.isBlank()) {
                    ioScope.launch {
                        sendOnlineResult(conn, "online_url_result", reqId, "url", null)
                    }
                    return
                }
                ioScope.launch {
                    val url = runCatching { OnlineMusic.mediaSource(raw, "high") }.getOrNull()
                    dbg("online_url_request id=$reqId onlineId=$onlineId ok=${!url.isNullOrBlank()}")
                    sendOnlineResult(conn, "online_url_result", reqId, "url", url)
                }
            }

            "online_lyric_request" -> {
                val reqId = msg.optInt("id", -1)
                if (reqId < 0) return
                val raw = if (msg.isNull("remoteJson")) "" else msg.optString("remoteJson")
                val onlineId = msg.optString("onlineId")
                if (raw.isBlank()) {
                    ioScope.launch {
                        sendOnlineResult(conn, "online_lyric_result", reqId, "lyric", null)
                    }
                    return
                }
                ioScope.launch {
                    val lyric = runCatching {
                        OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(appContext))?.merged()
                    }.getOrNull()
                    dbg("online_lyric_request id=$reqId onlineId=$onlineId ok=${!lyric.isNullOrBlank()}")
                    sendOnlineResult(conn, "online_lyric_result", reqId, "lyric", lyric)
                }
            }

            "file_request" -> {
                val key = msg.optString("key")
                if (key.isBlank()) return
                dbg("收到 file_request key=$key")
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

            "sync_inventory" -> {
                val deferred = pendingSyncInventory
                if (deferred != null && !deferred.isCompleted) deferred.complete(msg)
            }

            "sync_result" -> {
                val deferred = pendingSyncResult
                if (deferred != null && !deferred.isCompleted) deferred.complete(msg)
            }

            "sync_abort" -> {
                val deferred = pendingSyncResult
                if (deferred != null && !deferred.isCompleted) {
                    deferred.complete(JSONObject().put("ok", false).put("message", "对方已取消同步"))
                }
            }
        }
    }

    private fun resolveOutputDevice(raw: String): String {
        val peer = boundPeer
        return if (raw == deviceId || (peer != null && raw == peer.deviceId)) raw else deviceId
    }

    private fun sendSnapshotAsync(snapshot: PlaybackSnapshot) {
        val conn = activeSession ?: return
        val stamped = snapshot.copy(revision = ++outgoingRevision)
        dbg("发送 sync_state rev=${stamped.revision} key=${stamped.current?.key} playing=${stamped.isPlaying} mode=$mode")
        ioScope.launch {
            runCatching { conn.sendJson(encodeSnapshot(stamped)) }
                .onFailure {
                    dbgWarn("发送 sync_state 失败: ${it.message}")
                    handleConnWriteFailure(conn, "发送 sync_state 失败: ${it.message}")
                }
        }
    }

    private fun handleConnWriteFailure(conn: Connection, reason: String) {
        dbgWarn("连接异常(${boundPeer?.name.orEmpty()}): $reason")
        onMain {
            if (activeSession === conn) {
                onConnectionLost(conn)
                conn.close()
            }
        }
    }

    /** 回复桌面端的在线歌曲解析请求（播放地址 / 歌词） */
    private fun sendOnlineResult(conn: Connection, type: String, id: Int, field: String, value: String?) {
        if (conn.closed) return
        runCatching {
            conn.sendJson(JSONObject().apply {
                put("type", type)
                put("id", id)
                put(field, value ?: JSONObject.NULL)
            })
        }.onFailure {
            handleConnWriteFailure(conn, "发送 $type 失败: ${it.message}")
        }
    }

    private fun startPingLoop(conn: Connection) {
        pingJob?.cancel()
        pingJob = null
        pendingPingSeq = -1L
        pingJob = ioScope.launch {
            while (isActive) {
                if (activeSession !== conn) break
                val now = SystemClock.elapsedRealtime()
                if (pendingPingSeq < 0) {
                    val seq = ++pingSeq
                    val t = SystemClock.elapsedRealtime()
                    pendingPingSeq = seq
                    pendingPingSentAt = t
                    pendingPingAt = t
                    runCatching {
                        conn.sendJson(JSONObject().apply {
                            put("type", "ping")
                            put("seq", seq)
                            put("t", t)
                        })
                    }.onFailure {
                        handleConnWriteFailure(conn, "发送 ping 失败: ${it.message}")
                        break
                    }
                } else if (now - pendingPingAt > 8000L) {
                    handleConnWriteFailure(conn, "连接心跳超时")
                    break
                }
                delay(1000L)
            }
        }
    }

    private suspend fun sendCommand(conn: Connection, cmd: PlaybackCommand) {
        runCatching { conn.sendJson(encodeCommand(cmd)) }
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = ioScope.launch {

            while (isActive) {
                delay(1500)
                val tick: PositionTick? = withContext(Dispatchers.Main.immediate) {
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
                    PositionTick(conn, syncKey(cur), snap.positionMs)
                }
                if (tick != null) {
                    runCatching {
                        tick.connection.sendJson(JSONObject().apply {
                            put("type", "sync_position")
                            put("key", tick.key)
                            put("positionMs", tick.positionMs)
                        })
                    }
                }
            }
        }
    }

    // ---------------- 歌曲编解码 ----------------

    /** 旧数据可能缺少插件原始条目：按 onlineId 与已有元数据补一份最小 remoteJson */
    private fun synthesizeOnlineRaw(
        onlineId: String,
        title: String,
        artist: String,
        album: String,
        artworkUrl: String?,
        durationMs: Long
    ): String {
        val at = onlineId.indexOf('|')
        val source = if (at > 0) onlineId.substring(0, at) else ""
        val sourceId = if (at > 0 && at < onlineId.length - 1) onlineId.substring(at + 1) else onlineId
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
        val online = song.onlineId != null
        val encodedKey = if (online) {
            song.key
        } else {
            val owner = song.ownerId ?: deviceId
            val prefix = "local:$owner:"
            // 本机原始歌曲补上所属设备前缀；对端歌曲已是共享 key，原样带回
            if (song.ownerId != null && song.key.startsWith(prefix)) {
                song.key
            } else {
                prefix + song.key
            }
        }
        o.put("key", encodedKey)
        o.put("title", song.title)
        o.put("artist", song.artist)
        o.put("album", song.album)
        o.put("durationMs", song.durationMs)
        if (song.onlineId != null) {
            o.put("kind", "online")
            o.put("onlineId", song.onlineId)
            o.put("artworkUrl", song.artworkUrl ?: JSONObject.NULL)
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
            // 自己设备上的本地歌曲：去掉跨设备前缀，还原成本机原来的 key
            val nativeKey = if (key.startsWith("local:$deviceId:")) {
                key.removePrefix("local:$deviceId:")
            } else {
                key
            }
            val uri = if (nativeKey.startsWith("file://") || nativeKey.startsWith("content://")) {
                nativeKey
            } else {
                ""
            }
            val id = when {
                uri.isNotEmpty() -> nativeKey.hashCode().toLong()
                nativeKey.startsWith("ms:") ->
                    nativeKey.removePrefix("ms:").toLongOrNull() ?: nativeKey.hashCode().toLong()
                else -> nativeKey.hashCode().toLong()
            }
            Song(
                id = id,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                uri = uri,
                formatInfo = formatInfo,
                addedAtMs = addedAtMs,
                keyOverride = nativeKey,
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
                uri = "",
                formatInfo = formatInfo,
                addedAtMs = addedAtMs,
                keyOverride = sharedKey,
                ownerId = resolvedOwner
            )
        }
    }

    private fun encodeSnapshot(snap: PlaybackSnapshot): JSONObject {
        val arr = JSONArray()
        val remoteSync = isRemoteSyncMode()
        val current = if (remoteSync) {
            snap.current?.let { mapSongForRemoteQueue(it) }
        } else {
            snap.current
        }
        val queue = if (remoteSync) {
            snap.queue.mapNotNull { mapSongForRemoteQueue(it) }
        } else {
            snap.queue
        }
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
        val remoteSync = isRemoteSyncMode()
        val o = JSONObject().apply {
            put("type", "playback_command")
            put("action", cmd.action)
            put("from", cmd.from)
            put("to", cmd.to)
            put("positionMs", cmd.positionMs)
        }
        val song = if (remoteSync) cmd.song?.let { mapSongForRemoteQueue(it) } else cmd.song
        val songs = if (remoteSync) cmd.songs.mapNotNull { mapSongForRemoteQueue(it) } else cmd.songs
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

    // ---------------- 本地文件传输 ----------------

    private suspend fun resolveRemoteSong(song: Song): Song? = withContext(Dispatchers.IO) {
        // 远程连接禁止通过公益中继传输本地歌曲文件
        if (boundRemote) return@withContext null
        val key = song.key
        val cached = cacheFile(key)
        if (cached != null) {
            touchCache(key)
            return@withContext song.copy(uri = Uri.fromFile(cached).toString())
        }
        val ok = ensureCached(song)
        if (!ok) return@withContext null
        val file = cacheFile(key) ?: return@withContext null
        touchCache(key)
        song.copy(uri = Uri.fromFile(file).toString())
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
            dbgWarn("发送 file_request 失败: ${it.message} key=$key")
            handleConnWriteFailure(conn, "发送 file_request 失败: ${it.message}")
        }.isSuccess
        if (!sent) {
            completePending(key, false)
            return false
        }
        dbg("请求传输本地文件 key=$key")
        val result = withTimeoutOrNull(180_000L) { pending.deferred.await() } ?: false
        dbg("文件传输结果 key=$key ok=$result")
        if (!result) completePending(key, false)
        return result
    }

    private fun schedulePrefetch(snap: PlaybackSnapshot) {
        if (boundRemote) return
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
        if (boundRemote) {
            dbgWarn("远程连接拒绝发送本地文件 key=$key")
            sendFileError(conn, key)
            return
        }
        val uri = keyToLocalUri(key)
        if (uri == null) {
            dbgWarn("serveFile 无法解析本地 uri key=$key")
            sendFileError(conn, key)
            return
        }
        abortedServeKeys.remove(key)
        dbg("serveFile 开始 key=$key uri=$uri")
        var input: java.io.InputStream? = null
        try {
            var size = -1L
            runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    size = afd.length
                }
            }
            input = appContext.contentResolver.openInputStream(uri)
            if (input == null) {
                sendFileError(conn, key)
                return
            }
            val transferId = transferSeq.getAndIncrement()
            conn.sendJson(JSONObject().apply {
                put("type", "file_start")
                put("transferId", transferId)
                put("key", key)
                put("size", size)
                put("ext", extensionForUri(uri, key))
            })
            val buffer = ByteArray(CHUNK_SIZE)
            while (true) {
                if (conn.closed || abortedServeKeys.remove(key)) break
                val read = input.read(buffer)
                if (read <= 0) break
                conn.sendFileChunk(transferId, buffer, 0, read)
            }
            conn.sendJson(JSONObject().put("type", "file_end").put("transferId", transferId))
        } catch (t: Throwable) {
            sendFileError(conn, key)
        } finally {
            runCatching { input?.close() }
        }
    }

    private fun sendFileError(conn: Connection, key: String) {
        runCatching {
            conn.sendJson(JSONObject().apply {
                put("type", "file_error")
                put("key", key)
            })
        }
    }

    private fun keyToLocalUri(key: String): Uri? {
        val localKey = if (key.startsWith("local:$deviceId:")) {
            key.removePrefix("local:$deviceId:")
        } else {
            key
        }
        if (localKey.startsWith("online:")) {
            // 网络歌曲绑定了本地文件时，对端请求这首歌直接传绑定文件
            return LocalBindings.uriFor(appContext, localKey)?.let { raw ->
                runCatching { Uri.parse(raw) }.getOrNull()
            }
        }
        return when {
            localKey.startsWith("file://") || localKey.startsWith("content://") ->
                runCatching { Uri.parse(localKey) }.getOrNull()

            localKey.startsWith("ms:") -> localKey.removePrefix("ms:").toLongOrNull()?.let {
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it)
            }

            else -> null
        }
    }

    private fun handleFileStart(msg: JSONObject) {
        val transferId = msg.optInt("transferId", -1)
        val key = msg.optString("key")
        val size = msg.optLong("size", -1L)
        val pending = pendingFiles[key]
        if (transferId < 0 || key.isBlank() || pending == null || size > MAX_CACHE_BYTES) {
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
        } catch (t: Throwable) {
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
            dbgWarn("文件接收校验失败 key=$key received=${transfer.received} temp=${transfer.tempFile.length()}")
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
        if (ok) {
            dbg("文件接收完成 key=$key size=${transfer.received}")
            onMain { InterconnectFileCache.notifyFileAvailable() }
        }
        completePending(key, ok)
    }

    private fun completePending(key: String, ok: Boolean) {
        val pending = pendingFiles.remove(key) ?: return
        pending.deferred.complete(ok)
    }

    private fun failAllPendingFiles() {
        val keys = pendingFiles.keys.toList()
        for (key in keys) {
            completePending(key, false)
        }
    }

    private fun clearIncomingTransfers() {
        for (transfer in incomingTransfers.values) {
            runCatching { transfer.out.close() }
            runCatching { transfer.tempFile.delete() }
        }
        incomingTransfers.clear()
    }

    private fun sanitizeExtension(raw: String): String {
        val ext = raw.trim().removePrefix(".").lowercase().filter { it.isLetterOrDigit() }
        return if (ext.length in 1..5) ".$ext" else ""
    }

    private fun extensionForUri(uri: Uri, key: String): String {
        val fromPath = sanitizeExtension(uri.lastPathSegment.orEmpty().substringAfterLast('.', ""))
        if (fromPath.isNotEmpty()) return fromPath
        val mime = runCatching { appContext.contentResolver.getType(uri) }
            .getOrNull().orEmpty().lowercase()
        val fromMime = when {
            mime.contains("mpeg") || mime == "audio/mp3" -> "mp3"
            mime.contains("flac") -> "flac"
            mime.contains("mp4") || mime.contains("m4a") -> "m4a"
            mime.contains("aac") -> "aac"
            mime.contains("ogg") -> "ogg"
            mime.contains("opus") -> "opus"
            mime.contains("wav") -> "wav"
            mime.contains("wma") -> "wma"
            mime.contains("ape") -> "ape"
            mime.contains("dsf") -> "dsf"
            else -> ""
        }
        if (fromMime.isNotEmpty()) return ".$fromMime"
        val localKey = if (key.startsWith("local:$deviceId:")) {
            key.removePrefix("local:$deviceId:")
        } else {
            key
        }
        if (localKey.startsWith("file://")) {
            val fromKey = runCatching { Uri.parse(localKey).lastPathSegment }
                .getOrNull().orEmpty().substringAfterLast('.', "")
            val sanitized = sanitizeExtension(fromKey)
            if (sanitized.isNotEmpty()) return sanitized
        }
        return ".audio"
    }

    private fun extensionForKey(key: String, song: Song?): String {
        val raw = when {
            !song?.uri.isNullOrBlank() -> song?.uri.orEmpty()
            key.startsWith("local:") -> key.substringAfterLast(':')
            key.startsWith("file://") -> key
            else -> ""
        }
        val path = if (raw.startsWith("file://")) {
            runCatching { Uri.parse(raw).lastPathSegment }.getOrNull() ?: raw
        } else {
            raw
        }
        val ext = path.substringAfterLast('.', "").lowercase().filter { it.isLetterOrDigit() }
        return if (ext.length in 1..5) ".$ext" else ".audio"
    }

    private fun hashName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // ---------------- 同步全部数据：发送端 ----------------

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
        if (syncJob?.isActive == true) {
            toast("正在同步中，请等待本次同步完成")
            return
        }
        val snapshot = syncPlaylistsProvider?.invoke().orEmpty()
        val librarySongs = syncLibrarySongsProvider?.invoke().orEmpty()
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
        snapshot: List<Pair<Playlist, List<Song>>>,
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
            val files = ArrayList<OutgoingSyncFile>()
            var skipped = 0
            var nextFileId = 1

            // 同一首歌在多个歌单或曲库里重复出现时只准备一份条目和一次文件传输
            suspend fun prepareEntry(song: Song): JSONObject? {
                currentCoroutineContext().ensureActive()
                val onlineId = song.onlineId
                val identity = if (!onlineId.isNullOrBlank()) {
                    "online:$onlineId"
                } else {
                    "local:${song.key}"
                }
                preparedEntries[identity]?.let { return it }
                val entry: JSONObject? = when {
                    !onlineId.isNullOrBlank() -> {
                        if (!isValidOnlineId(onlineId)) {
                            skipped += 1
                            null
                        } else {
                            onlineEntryJson(
                                onlineId = onlineId,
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
                        // 同步整理阶段只读取已有绑定，不在歌单里逐首发起在线搜索；
                        // 仅传链接时未绑定直接跳过，折中策略则回退为传本地文件
                        val binding = OnlineMatchStore.get(appContext, song.key)
                        when {
                            binding != null -> onlineEntryJson(
                                onlineId = binding.id,
                                title = binding.title,
                                artist = binding.artist,
                                album = binding.album,
                                durationMs = binding.durationSec * 1000L,
                                artworkUrl = binding.artworkUrl,
                                remoteJson = binding.rawJson,
                                addedAtMs = song.addedAtMs
                            ).put("sourceKey", song.key)
                            policy == SyncFilePolicy.LinkOnly -> {
                                skipped += 1
                                null
                            }
                            else -> {
                                val uri = keyToLocalUri(song.uri.ifBlank { song.key })
                                val inspected = uri?.let { inspectLocalUri(it) }
                                if (uri == null || inspected == null) {
                                    skipped += 1
                                    null
                                } else {
                                    val (size, hash) = inspected
                                    val fileName = syncFileNameFor(song, uri)
                                    val fileId = nextFileId++
                                    files += OutgoingSyncFile(
                                        fileId = fileId,
                                        uri = uri,
                                        size = size,
                                        name = fileName,
                                        title = song.title
                                    )
                                    JSONObject()
                                        .put("kind", "local")
                                        .put("fileId", fileId)
                                        .put("fileName", fileName)
                                        .put("size", size)
                                        .put("hash", hash)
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
                        val uri = keyToLocalUri(song.uri.ifBlank { song.key })
                        val inspected = uri?.let { inspectLocalUri(it) }
                        if (uri == null || inspected == null) {
                            skipped += 1
                            null
                        } else {
                            val (size, hash) = inspected
                            val fileName = syncFileNameFor(song, uri)
                            val fileId = nextFileId++
                            files += OutgoingSyncFile(
                                fileId = fileId,
                                uri = uri,
                                size = size,
                                name = fileName,
                                title = song.title
                            )
                            JSONObject()
                                .put("kind", "local")
                                .put("fileId", fileId)
                                .put("fileName", fileName)
                                .put("size", size)
                                .put("hash", hash)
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
                if (entry != null) preparedEntries[identity] = entry
                return entry
            }

            for ((playlist, songs) in snapshot) {
                val songsJson = JSONArray()
                for (song in songs) {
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
                        currentName = item.name,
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
                        .put("name", item.name)
                )
                val input = appContext.contentResolver.openInputStream(item.uri)
                    ?: throw IllegalStateException("无法读取文件：${item.name}")
                var lastReport = bytesDone
                input.buffered().use { stream ->
                    val buffer = ByteArray(CHUNK_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = stream.read(buffer)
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
                                    currentName = item.name,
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
                        currentName = item.name,
                        finished = false,
                        success = true,
                        message = if (index + 1 >= sendFiles.size) "等待对方写入歌单…" else "正在发送：${item.title}"
                    )
                )
            }
            session.sendJson(JSONObject().put("type", "sync_end").put("syncId", syncId))
            val result = withTimeoutOrNull(60_000L) { deferred.await() }
            // 连接已断开/已解绑时 resetBoundState 已清理进度，不再写回过期结果
            if (activeSession !== session) return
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
            if (activeSession === session) {
                publishSync(
                    SyncProgress(true, 0, 0, 0L, 0L, "", true, false, "同步已取消")
                )
            }
            throw e
        } catch (e: Exception) {
            if (activeSession === session) {
                val message = "同步失败：${e.message ?: "连接已断开"}"
                publishSync(
                    syncProgress?.copy(finished = true, success = false, message = message)
                        ?: SyncProgress(true, 0, 0, 0L, 0L, "", true, false, message)
                )
                toast(message)
            }
        } finally {
            if (currentSyncId == syncId) currentSyncId = null
            if (pendingSyncResult === deferred) pendingSyncResult = null
        }
    }

    private fun isValidOnlineId(onlineId: String): Boolean {
        val at = onlineId.indexOf('|')
        return at > 0 && at < onlineId.length - 1 && onlineId.substring(at + 1).isNotBlank()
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

    /** 读取本地歌曲的文件大小与 MD5（用于同步去重），读取失败返回 null */
    private suspend fun inspectLocalUri(uri: Uri): Pair<Long, String>? {
        return try {
            var declared = -1L
            runCatching {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    declared = afd.length
                }
            }
            val digest = MessageDigest.getInstance("MD5")
            var counted = 0L
            val input = appContext.contentResolver.openInputStream(uri) ?: return null
            input.use { stream ->
                val buffer = ByteArray(CHUNK_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    counted += read
                }
            }
            if (counted <= 0L) return null
            val size = if (declared > 0L) declared else counted
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (hash.isBlank()) return null
            size to hash
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    private fun syncFileNameFor(song: Song, uri: Uri): String {
        val fromQuery = runCatching {
            appContext.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        if (!fromQuery.isNullOrBlank()) return fromQuery
        val fromPath = runCatching { uri.lastPathSegment }
            .getOrNull()
            .orEmpty()
            .substringAfterLast('/')
            .substringAfterLast(':')
        if (fromPath.isNotBlank()) return fromPath
        val ext = extensionForUri(uri, song.key)
        val base = song.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
            .ifBlank { "audio" }
        return base + ext
    }

    // ---------------- 缓存索引 ----------------

    private fun loadCacheIndex() {
        synchronized(cacheLock) {
            cache.clear()
            if (!cacheIndexFile.exists()) return
            runCatching {
                val root = JSONObject(cacheIndexFile.readText())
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
            cacheIndexFile.writeText(JSONObject().put("entries", arr).toString())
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

    // ---------------- 线程工具 ----------------

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun toast(message: String) {
        onMain {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}

