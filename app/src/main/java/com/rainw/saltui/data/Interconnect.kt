package com.rainw.saltui.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
    val name: String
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

private const val PREFS = "interconnect"
private const val DISCOVERY_PORT = 45874
private const val SERVER_PORT = 45873
private const val MAX_CACHE_COUNT = 20
private const val MAX_CACHE_BYTES = 1024L * 1024L * 1024L
private const val CHUNK_SIZE = 64 * 1024
private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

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

    var boundPeer by mutableStateOf<BoundPeer?>(null)
        private set

    var mode by mutableStateOf(InterconnectMode.Independent)
        private set

    var outputDeviceId by mutableStateOf(deviceId)
        private set

    var linkState by mutableStateOf(LinkState.Disconnected)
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

    var trustIncomingPair by mutableStateOf(false)
        private set

    private var player: PlayerController = player

    @Volatile
    private var discoverable = false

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
    private var peerReadyKey: String? = null

    private var pairJob: Job? = null
    private var serverJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var responderJob: Job? = null
    private var responderSocket: DatagramSocket? = null
    private var searchJob: Job? = null
    private var searchSocket: DatagramSocket? = null
    private var reconnectJob: Job? = null
    private var positionTickerJob: Job? = null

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
        cacheDir.mkdirs()
        loadCacheIndex()
        InterconnectFileCache.resolver = { key -> cacheFile(key) }
        loadTrustedDevices()
        loadBinding()
        bindPlayer()
        startServer()
        startPositionTicker()
        if (boundPeer?.isClient == true) startReconnectLoop()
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
            if (list.none { it.deviceId == id }) list += TrustedDevice(id, name)
        }
        trustedDevices = list
    }

    private fun saveTrustedDevices() {
        val arr = JSONArray()
        trustedDevices.forEach { device ->
            arr.put(JSONObject().apply {
                put("deviceId", device.deviceId)
                put("name", device.name)
            })
        }
        prefs.edit().putString("trusted_devices", arr.toString()).apply()
    }

    private fun addTrustedDevice(deviceId: String, name: String) {
        val existing = trustedDevices.firstOrNull { it.deviceId == deviceId }
        if (existing != null && existing.name == name) return
        trustedDevices = trustedDevices.filter { it.deviceId != deviceId } +
            TrustedDevice(deviceId, name)
        saveTrustedDevices()
    }

    fun setIncomingTrust(trust: Boolean) {
        if (incomingPair != null) trustIncomingPair = trust
    }

    /** 从「允许免密连接」列表中移除设备，取消其免密资格 */
    fun removeTrustedDevice(deviceId: String) {
        if (trustedDevices.none { it.deviceId == deviceId }) return
        trustedDevices = trustedDevices.filter { it.deviceId != deviceId }
        saveTrustedDevices()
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
        updateOutputSilent()
    }

    private fun togetherSyncActive(): Boolean {
        return boundPeer != null &&
            activeSession != null &&
            linkState == LinkState.Connected &&
            mode == InterconnectMode.Together
    }

    private fun trackCurrentKey(key: String?) {
        if (key != trackedCurrentKey) {
            trackedCurrentKey = key
            localReadyKey = null
            peerReadyKey = null
        }
    }

    private fun onLocalSourceReady(song: Song) {
        localReadyKey = song.key
        if (!togetherSyncActive()) return
        val conn = activeSession ?: return
        ioScope.launch {
            runCatching {
                conn.sendJson(JSONObject().apply {
                    put("type", "source_ready")
                    put("key", song.key)
                })
            }
        }
    }

    private fun shouldDeferTogetherStart(song: Song): Boolean {
        if (!togetherSyncActive()) return false
        return peerReadyKey != song.key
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

    /** 停在互联页时设为 true，才响应局域网发现和配对请求 */
    fun setDiscoverable(value: Boolean) {
        if (discoverable == value) return
        discoverable = value
        if (value) {
            startResponder()
        } else {
            stopResponder()
            cancelIncomingPair()
            cancelOutgoingPair()
            stopSearching()
        }
    }

    fun startSearching() {
        if (searchingActive) return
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
                searchingActive = false
                onMain { searching = false }
                return@launch
            }
            searchSocket = socket
            val buffer = ByteArray(2048)
            try {
                var lastSend = 0L
                while (isActive && searchingActive) {
                    val now = System.currentTimeMillis()
                    if (now - lastSend > 1500L) {
                        lastSend = now
                        val probe = JSONObject().apply {
                            put("type", "discover")
                            put("deviceId", deviceId)
                        }.toString().toByteArray(Charsets.UTF_8)
                        sendDiscovery(socket, probe)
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
                    if (obj.optString("type") != "offer") continue
                    val id = obj.optString("deviceId")
                    if (id.isBlank() || id == deviceId) continue
                    val host = packet.address?.hostAddress ?: continue
                    val port = obj.optInt("port", SERVER_PORT)
                    val name = obj.optString("name").ifBlank { "Android 设备" }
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
        for (target in targets) {
            runCatching {
                socket.send(DatagramPacket(bytes, bytes.size, target, DISCOVERY_PORT))
            }
        }
    }

    fun requestPair(device: DiscoveredDevice) {
        if (boundPeer != null || outgoingPair != null) return
        val secret = UUID.randomUUID().toString()
        onMain { outgoingPair = OutgoingPair(device, ready = false) }
        pairJob?.cancel()
        pairJob = ioScope.launch {
            val socket = try {
                Socket().apply {
                    connect(InetSocketAddress(device.host, device.port), 5000)
                    soTimeout = 15_000
                    tcpNoDelay = true
                }
            } catch (t: Throwable) {
                onMain {
                    if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                }
                if (isActive) toast("无法连接对方设备")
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
                })
                while (isActive && !verified) {
                    val frame = conn.readFrame() ?: break
                    val msg = (frame as? Frame.Json)?.obj ?: break
                    when (msg.optString("type")) {
                        "pair_ready" -> {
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
                                onMain {
                                    outgoingPair = null
                                    if (pairConnection === conn) pairConnection = null
                                    boundPeer = BoundPeer(
                                        deviceId = device.deviceId,
                                        name = peerName,
                                        host = host,
                                        port = device.port,
                                        isClient = true,
                                        secret = secret
                                    )
                                    mode = InterconnectMode.Independent
                                    outputDeviceId = deviceId
                                    persistBinding()
                                    toast("已与「$peerName」互联")
                                }
                                verified = true
                                socket.soTimeout = 0
                                attachSession(conn, clientSide = true)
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
            } finally {
                if (!verified) {
                    runCatching { conn.close() }
                    if (pairConnection === conn) pairConnection = null
                    onMain {
                        if (outgoingPair?.device?.deviceId == device.deviceId) outgoingPair = null
                    }
                    if (isActive && endedReason != null) toast(endedReason)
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
        localReadyKey = null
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
                }
            }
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

    fun unbind() {
        if (boundPeer == null) return
        val conn = activeSession
        resetBoundState(closeConnection = null)
        if (conn != null) {
            ioScope.launch {
                runCatching { conn.sendJson(JSONObject().put("type", "unbind")) }
                delay(80)
                conn.close()
            }
        }
        toast("已解除绑定")
    }

    private fun resetBoundState(closeConnection: Connection?) {
        activeSession = null
        linkState = LinkState.Disconnected
        boundPeer = null
        mode = InterconnectMode.Independent
        outputDeviceId = deviceId
        clearBindingPrefs()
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
        player.setPlaybackSilent(false)
        protectedKey = null
        outgoingRevision = 0L
        lastRemoteRevision = -1L
        trackedCurrentKey = null
        localReadyKey = null
        peerReadyKey = null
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
        searchingActive = false
        searchJob?.cancel()
        runCatching { searchSocket?.close() }
        pairJob?.cancel()
        pairConnection?.close()
        incomingPairConnection?.close()
        reconnectJob?.cancel()
        positionTickerJob?.cancel()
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

    private suspend fun handlePairAsServer(conn: Connection, socket: Socket, obj: JSONObject) {
        if (!discoverable || boundPeer != null) {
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
        val reqDeviceId = obj.optString("deviceId")
        val reqName = obj.optString("name").ifBlank { "Android 设备" }
        val reqPort = obj.optInt("port", SERVER_PORT)
        val secret = obj.optString("secret")
        if (reqDeviceId.isBlank() || secret.isBlank()) {
            conn.close()
            return
        }
        // 已允许免密连接的设备：不弹验证码，直接完成配对
        if (trustedDevices.any { it.deviceId == reqDeviceId }) {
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
                mode = InterconnectMode.Independent
                outputDeviceId = deviceId
                addTrustedDevice(reqDeviceId, reqName)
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
                                mode = InterconnectMode.Independent
                                outputDeviceId = deviceId
                                if (remember) addTrustedDevice(reqDeviceId, reqName)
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
        val snapshotToSend: PlaybackSnapshot? = withContext(Dispatchers.Main.immediate) {
            val old = activeSession
            if (old != null && old !== conn) old.close()
            activeSession = conn
            linkState = LinkState.Connected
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
            val connectedMode = mode
            val send = when (connectedMode) {
                InterconnectMode.Independent -> false
                InterconnectMode.Flow -> outputDeviceId == deviceId
                InterconnectMode.Together -> clientSide
            }
            if (send) player.currentSnapshot().copy(revision = ++outgoingRevision) else null
        }
        ioScope.launch { readActiveLoop(conn) }
        if (snapshotToSend != null) {
            runCatching { conn.sendJson(encodeSnapshot(snapshotToSend)) }
            schedulePrefetch(snapshotToSend)
        }
    }

    private suspend fun readActiveLoop(conn: Connection) {
        try {
            while (true) {
                val frame = conn.readFrame() ?: break
                when (frame) {
                    is Frame.Json -> handleActiveMessage(conn, frame.obj)
                    is Frame.Chunk -> handleFileChunk(frame)
                }
            }
        } finally {
            val wasActive = withContext(Dispatchers.Main.immediate) {
                if (activeSession === conn) {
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
        activeSession = null
        linkState = LinkState.Disconnected
        localReadyKey = null
        peerReadyKey = null
        player.setPlaybackSilent(false)
        failAllPendingFiles()
        clearIncomingTransfers()
        val peer = boundPeer
        if (peer != null && peer.isClient) startReconnectLoop()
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
        responderJob = ioScope.launch {
            while (isActive && discoverable) {
                val socket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress(DISCOVERY_PORT))
                    }
                } catch (t: Throwable) {
                    delay(1200)
                    continue
                }
                responderSocket = socket
                try {
                    val buffer = ByteArray(2048)
                    while (isActive && discoverable) {
                        socket.soTimeout = 500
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
                        if (obj.optString("type") != "discover") continue
                        if (boundPeer != null) continue
                        if (obj.optString("deviceId") == deviceId) continue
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
                if (snapshot.revision <= lastRemoteRevision) return
                var applied = false
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn && mode != InterconnectMode.Independent) {
                        if (snapshot.revision > lastRemoteRevision) {
                            lastRemoteRevision = snapshot.revision
                            trackCurrentKey(snapshot.current?.key)
                            applied = true
                            protectedKey = snapshot.current?.key
                            player.applyRemoteSnapshot(snapshot)
                        }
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
                        if (localReadyKey == key) {
                            player.allowDeferredStart(key)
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
                    if (activeSession === conn) {
                        player.applyRemotePosition(key, pos)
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
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        mode = newMode
                        if (newMode != InterconnectMode.Together) {
                            localReadyKey = null
                            peerReadyKey = null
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

            "unbind" -> {
                withContext(Dispatchers.Main.immediate) {
                    if (activeSession === conn) {
                        resetBoundState(closeConnection = conn)
                        toast("对方已解除绑定")
                    }
                }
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
        }
    }

    private fun resolveOutputDevice(raw: String): String {
        val peer = boundPeer
        return if (raw == deviceId || (peer != null && raw == peer.deviceId)) raw else deviceId
    }

    private fun sendSnapshotAsync(snapshot: PlaybackSnapshot) {
        val conn = activeSession ?: return
        val stamped = snapshot.copy(revision = ++outgoingRevision)
        ioScope.launch {
            runCatching { conn.sendJson(encodeSnapshot(stamped)) }
        }
    }

    private suspend fun sendCommand(conn: Connection, cmd: PlaybackCommand) {
        runCatching { conn.sendJson(encodeCommand(cmd)) }
    }

    private fun startPositionTicker() {
        positionTickerJob = ioScope.launch {
            while (isActive) {
                delay(3000)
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
                    PositionTick(conn, cur.key, snap.positionMs)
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
            o.put("remoteJson", song.remoteJson ?: JSONObject.NULL)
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
        val title = o.optString("title", "未知曲目")
        val artist = o.optString("artist", "未知艺术家")
        val album = o.optString("album", "")
        val durationMs = o.optLong("durationMs", 0L)
        if (o.optString("kind") == "online") {
            val onlineId = o.optString("onlineId").ifBlank { key.removePrefix("online:") }
            val fallbackKey = key.ifBlank { "online:$onlineId" }
            val id = -onlineId.hashCode().toLong().let { if (it == 0L) -1L else it }
            return Song(
                id = id,
                title = title,
                artist = artist,
                album = album,
                durationMs = durationMs,
                onlineId = onlineId,
                artworkUrl = o.strOrNull("artworkUrl"),
                remoteJson = o.strOrNull("remoteJson"),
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
        snap.queue.forEach { arr.put(encodeSong(it)) }
        return JSONObject().apply {
            put("type", "sync_state")
            put("current", snap.current?.let { encodeSong(it) } ?: JSONObject.NULL)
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
        cmd.song?.let { o.put("song", encodeSong(it)) }
        if (cmd.songs.isNotEmpty()) {
            val arr = JSONArray()
            cmd.songs.forEach { arr.put(encodeSong(it)) }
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

    private suspend fun resolveRemoteSong(song: Song): Song? {
        val key = song.key
        val cached = cacheFile(key)
        if (cached != null) {
            touchCache(key)
            return song.copy(uri = Uri.fromFile(cached).toString())
        }
        val ok = ensureCached(song)
        if (!ok) return null
        val file = cacheFile(key) ?: return null
        touchCache(key)
        return song.copy(uri = Uri.fromFile(file).toString())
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
        val uri = keyToLocalUri(key)
        if (uri == null) {
            sendFileError(conn, key)
            return
        }
        abortedServeKeys.remove(key)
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
        if (ok) onMain { InterconnectFileCache.notifyFileAvailable() }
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

