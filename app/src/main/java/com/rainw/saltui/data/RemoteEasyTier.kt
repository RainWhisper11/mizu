package com.rainw.saltui.data

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.easytier.jni.EasyTierJNI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.UUID

/** 远程互联使用的公共共享节点（内置默认值，均支持中转；使用 IP 避免手机代理 DNS 干扰） */
val DEFAULT_REMOTE_RELAY_NODES = listOf(
    // easytier.weiai.org.cn：厦门电信 / 可中转
    "tcp://101.251.179.30:11010",
    // et-cn-02.kivotos.online：杭州阿里云 / 限速中转
    "tcp://121.41.118.2:11010",
    // 183.230.36.171：重庆移动跨网专线 / 可中转
    "tcp://183.230.36.171:11010"
)

/** 旧版默认节点（用于升级后迁移已保存的远程绑定） */
val LEGACY_DEFAULT_REMOTE_RELAY_NODES = listOf(
    "tcp://easytier.weiai.org.cn:11010",
    "tcp://et1.fuis.top:11010",
    "tcp://et-cn-02.kivotos.online:11010"
)

/** 连接方本机端口转发监听端口，避免与局域网服务端 45873 冲突 */
const val REMOTE_FORWARD_PORT = 45973

private const val REMOTE_HOST_SERVICE_PORT = 45873
private const val REMOTE_HOST_IP = "10.144.144.1"
private const val REMOTE_CLIENT_IP = "10.144.144.2"
private const val CODE_PREFIX = "MZ1:"
private const val TAG = "MizuRemote"

private val RELAY_SCHEME = Regex("^(tcp|udp|ws|wss|quic|wg|faketcp)://\\S+$", RegexOption.IGNORE_CASE)

/** 远程网络连接信息：主机生成的连接码会完整携带这些字段 */
data class RemoteNetworkProfile(
    val networkName: String,
    val networkSecret: String,
    val hostVirtualIp: String,
    val serverPort: Int = REMOTE_HOST_SERVICE_PORT,
    val relayNodes: List<String> = DEFAULT_REMOTE_RELAY_NODES
)

fun normalizeRelayNodes(raw: String): List<String> =
    raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()

fun isValidRelayNode(node: String): Boolean = RELAY_SCHEME.matches(node.trim())

/** 连接码编解码：前缀 + URL 安全 Base64 的 JSON */
object RemoteCodec {
    fun encode(profile: RemoteNetworkProfile): String {
        val nodes = JSONArray()
        profile.relayNodes.forEach { nodes.put(it) }
        val obj = JSONObject().apply {
            put("v", 1)
            put("n", profile.networkName)
            put("s", profile.networkSecret)
            put("h", profile.hostVirtualIp)
            put("p", profile.serverPort)
            put("r", nodes)
        }
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(obj.toString().toByteArray(Charsets.UTF_8))
        return CODE_PREFIX + encoded
    }

    fun decode(raw: String): RemoteNetworkProfile? {
        val text = raw.filterNot { it.isWhitespace() }
        if (!text.startsWith(CODE_PREFIX)) return null
        if (text.length > 8192) return null
        val json = runCatching {
            val bytes = Base64.getUrlDecoder().decode(text.removePrefix(CODE_PREFIX))
            JSONObject(String(bytes, Charsets.UTF_8))
        }.getOrNull() ?: return null
        if (json.optInt("v", 0) != 1) return null
        val networkName = json.optString("n").trim()
        val networkSecret = json.optString("s").trim()
        val hostIp = json.optString("h").trim()
        val port = json.optInt("p", REMOTE_HOST_SERVICE_PORT)
        if (networkName.isEmpty() || networkSecret.isEmpty()) return null
        if (!isIpv4(hostIp) || port !in 1..65535) return null
        val nodes = json.optJSONArray("r")
        val relayNodes = ArrayList<String>()
        if (nodes != null) {
            for (i in 0 until nodes.length()) {
                val node = nodes.optString(i).trim()
                if (isValidRelayNode(node)) relayNodes += node
            }
        }
        return RemoteNetworkProfile(
            networkName = networkName,
            networkSecret = networkSecret,
            hostVirtualIp = hostIp,
            serverPort = port,
            relayNodes = relayNodes.distinct().ifEmpty { DEFAULT_REMOTE_RELAY_NODES }
        )
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) &&
                part.toIntOrNull() in 0..255
        }
    }
}

/** 远程连接二维码的深链格式：mizu://remote/connect?code=... */
object RemoteConnectLink {
    private const val SCHEME = "mizu"
    private const val HOST = "remote"
    private const val PATH = "connect"

    var pendingCode by mutableStateOf<String?>(null)
        private set

    fun buildUri(code: String): String = Uri.Builder()
        .scheme(SCHEME)
        .authority(HOST)
        .appendPath(PATH)
        .appendQueryParameter("code", code)
        .build()
        .toString()

    /** 从扫码结果或深链中提取连接码：同时接受原始 MZ1: 连接码和 mizu:// 链接 */
    fun extractCode(rawText: String?): String? {
        val text = rawText?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.startsWith("MZ1:")) {
            return text.takeIf { RemoteCodec.decode(it) != null }
        }
        val uri = runCatching { Uri.parse(text) }.getOrNull() ?: return null
        if (!uri.scheme.equals(SCHEME, ignoreCase = true) ||
            !uri.host.equals(HOST, ignoreCase = true)
        ) {
            return null
        }
        val code = uri.getQueryParameter("code")?.trim() ?: return null
        return code.takeIf { RemoteCodec.decode(it) != null }
    }

    fun handleUri(uri: Uri) {
        val code = extractCode(uri.toString()) ?: return
        pendingCode = code
    }

    fun consumePending(): String? {
        val code = pendingCode
        pendingCode = null
        return code
    }
}

/** EasyTier 原生实例管理：只启动无 TUN 实例，通过端口转发承载 Mizu 的 TCP 协议 */
class RemoteTunnel {
    private val mutex = Mutex()

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    private var instanceName: String? = null

    /**
     * 启动无 TUN 实例并等待虚拟网就绪；返回本机在虚拟网内的 IPv4。
     * 连接方额外等待发现对端路由，避免刚启动就发起配对导致超时。
     */
    suspend fun start(profile: RemoteNetworkProfile, isHost: Boolean): Result<String> = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                stopNow()
                val name = "mizu_remote_" + UUID.randomUUID().toString().replace("-", "").take(8)
                val localIp = if (isHost) REMOTE_HOST_IP else REMOTE_CLIENT_IP
                val toml = buildToml(name, profile, isHost, localIp)
                Log.i(TAG, "启动远程中继: host=$isHost nodes=${profile.relayNodes}")
                val rc = EasyTierJNI.runNetworkInstance(toml)
                if (rc != 0) {
                    val err = runCatching { EasyTierJNI.getLastError() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: "EasyTier 启动失败（$rc）"
                    stopNow()
                    return@withContext Result.failure(IllegalStateException(err))
                }
                running = true
                instanceName = name
                val startAt = android.os.SystemClock.elapsedRealtime()
                val ip = awaitReady(name, localIp, startAt, waitForPeer = !isHost)
                Result.success(ip)
            } catch (e: CancellationException) {
                stopNow()
                throw e
            } catch (e: Throwable) {
                stopNow()
                Result.failure(e)
            }
        }
    }

    suspend fun stop() = mutex.withLock {
        withContext(Dispatchers.IO) { stopNow() }
    }

    /** 同步释放原生实例，供生命周期释放时直接调用 */
    fun stopNow() {
        val wasActive = running || instanceName != null
        running = false
        instanceName = null
        if (wasActive) {
            runCatching { EasyTierJNI.retainNetworkInstance(null) }
        }
    }

    private suspend fun awaitReady(
        name: String,
        fallbackIp: String,
        startAt: Long,
        waitForPeer: Boolean
    ): String {
        val readyTimeoutMs = 20_000L
        val peerTimeoutMs = 30_000L
        var peerWaitAt = -1L
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            val raw = runCatching { EasyTierJNI.collectNetworkInfos(1) }.getOrNull()
            val info = raw?.let {
                runCatching { JSONObject(it).optJSONObject("map")?.optJSONObject(name) }.getOrNull()
            }
            if (info != null) {
                val error = info.optString("error_msg")
                if (error.isNotBlank()) {
                    throw IllegalStateException(error)
                }
                val isRunning = info.optBoolean("running", false)
                if (isRunning) {
                    val ip = parseVirtualIpv4(info) ?: fallbackIp
                    if (!waitForPeer) return ip
                    val peers = info.optJSONArray("peer_route_pairs")
                    if (peers != null && peers.length() > 0) {
                        Log.i(TAG, "远程中继已连接，虚拟 IP=$ip，对端路由=${peers.length()}")
                        return ip
                    }
                    if (peerWaitAt < 0) peerWaitAt = now
                    if (now - peerWaitAt >= peerTimeoutMs) {
                        throw IllegalStateException("无法连接到对方设备，请确认连接码有效且对方仍在共享")
                    }
                }
            }
            if (now - startAt >= readyTimeoutMs) {
                if (info != null && info.optBoolean("running", false)) {
                    val ip = parseVirtualIpv4(info) ?: fallbackIp
                    if (!waitForPeer) return ip
                    Log.w(TAG, "等待对方设备路由超时，实例=$name")
                    throw IllegalStateException("未连接上对方设备，请确认两台设备网络正常，或在「中继节点」里更换节点后重试")
                }
                throw IllegalStateException("中继连接超时，请检查网络或更换中继节点")
            }
            delay(300)
        }
    }

    private fun buildToml(
        instanceName: String,
        profile: RemoteNetworkProfile,
        isHost: Boolean,
        localIp: String
    ): String {
        val nodes = profile.relayNodes.ifEmpty { DEFAULT_REMOTE_RELAY_NODES }
        return buildString {
            append("instance_name = \"${instanceName.tomlEscape()}\"\n")
            append("hostname = \"${instanceName.tomlEscape()}\"\n")
            append("dhcp = false\n")
            append("ipv4 = \"${localIp.tomlEscape()}/24\"\n")
            append("\n[network_identity]\n")
            append("network_name = \"${profile.networkName.tomlEscape()}\"\n")
            append("network_secret = \"${profile.networkSecret.tomlEscape()}\"\n")
            nodes.forEach { uri ->
                append("\n[[peer]]\n")
                append("uri = \"${uri.tomlEscape()}\"\n")
            }
            if (!isHost) {
                append("\n[[port_forward]]\n")
                append("bind_addr = \"127.0.0.1:$REMOTE_FORWARD_PORT\"\n")
                append("dst_addr = \"${profile.hostVirtualIp.tomlEscape()}:${profile.serverPort}\"\n")
                append("proto = \"tcp\"\n")
            }
            append("\n[flags]\n")
            append("default_protocol = \"tcp\"\n")
            append("no_tun = true\n")
            append("enable_encryption = true\n")
            append("enable_ipv6 = false\n")
            append("latency_first = true\n")
            append("mtu = 1380\n")
            append("accept_dns = false\n")
            append("bind_device = false\n")
            append("enable_exit_node = false\n")
            append("enable_kcp_proxy = false\n")
            append("disable_kcp_input = true\n")
            append("proxy_forward_by_system = false\n")
            append("\n[console_logger]\n")
            append("level = \"warn\"\n")
        }
    }

    private fun String.tomlEscape() = replace("\\", "\\\\").replace("\"", "\\\"")

    private fun parseVirtualIpv4(info: JSONObject): String? {
        val v4 = info.optJSONObject("my_node_info")?.optJSONObject("virtual_ipv4") ?: return null
        val raw = v4.optJSONObject("address")?.opt("addr") ?: return null
        val addr = when (raw) {
            is Number -> raw.toLong()
            is String -> raw.toLongOrNull()
            else -> null
        } ?: return null
        if (addr <= 0L || addr > 0xFFFFFFFFL) return null
        return "${(addr shr 24) and 0xFF}.${(addr shr 16) and 0xFF}.${(addr shr 8) and 0xFF}.${addr and 0xFF}"
    }
}
