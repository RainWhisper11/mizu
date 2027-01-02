# 互联与网络歌曲备忘

这份文档只记录代码里不直观、排查时容易重新踩坑的约定。构建、安装、发版流程见本机 `AGENTS.md`。

## 代码入口

- 安卓端协议实现（权威参考）：`app/src/main/java/com/rainw/saltui/data/Interconnect.kt`
  - 远程中继与连接码：`data/RemoteEasyTier.kt`（`RemoteTunnel` / `RemoteCodec` / `RemoteConnectLink`）
  - 播放侧接入：`data/PlayerController.kt`
  - 页面与配对弹窗：`ui/pages/InterconnectPage.kt`（含扫码 / 二维码 `QrScannerDialog`、远程连接页）
  - 网络歌曲绑定与匹配：`data/OnlineMatchStore.kt`、`data/OnlineMatcher.kt`、`data/OnlineShareLink.kt`
- 桌面端独立实现（`:desktop` 模块，包名 `com.rainw.mizu.desktop`）：
  - 协议与同步：`desktop/src/main/kotlin/com/rainw/mizu/desktop/data/Interconnect.kt`
  - 播放器与同步回调：`data/Player.kt`、`data/AudioSource.kt`
  - 网络歌曲/匹配/分享链接：`data/Online.kt`
  - 互联页面：`ui/InterconnectPage.kt`、`ui/App.kt`
  - 曲库与歌单：`data/LibraryStore.kt`、`data/PlaylistStore.kt`

## 互联模式

- 局域网：UDP `45874` 发现 + TCP `45873` 端口，JSON 帧与二进制分块混合传输，每 1 秒 `ping/pong`，约 8 秒无响应判定掉线。
- 远程（仅安卓端）：EasyTier 无 TUN 中继打通虚拟网，经本地端口转发后**复用同一套 TCP 配对与播放协议**；桌面端没有 EasyTier / 连接码 / 远程共享实现，所以远程互联目前只能安卓 ↔ 安卓。
- 配对后默认模式：
  - 局域网：`Flow`，输出设备为主动发起方（客户端 `outputDeviceId = peerId`，服务端 `outputDeviceId = 本机`；免密配对服务端同样进 `Flow`）。
  - 远程：两端都强制 `Together`，`outputDeviceId = 各自本机`。
- 三种模式的职责：
  - `Flow`：由 `outputDeviceId` 指向的一端实际发声，另一端执行 `playback_command` 并跟随 `sync_state`；后到的快照要求 `revision` 更大才应用。
  - `Together`：两端各自本地播放，通过 `source_ready` 握手都就绪后才开始，`sync_position` 对齐进度。
  - `Independent`：仅保持连接，不互相同步播放。
- 协议消息：`hello`/`hello_ok`/`hello_fail`、`pair_request`/`pair_ready`/`pair_verify`/`pair_result`/`pair_cancel`、`sync_state`、`playback_command`、`sync_position`、`source_ready`、`mode_changed`、`output_changed`、`unbind`、`ping`/`pong`、`file_request`/`file_start`/`file_end`/`file_error`/`file_abort`（数据分块用 `Chunk` 帧）、`online_url_request`/`online_url_result`、`online_lyric_request`/`online_lyric_result`；整库同步另有 `sync_query`/`sync_inventory`/`sync_begin`/`sync_file_begin`/`sync_file_end`/`sync_end`/`sync_result`/`sync_abort`（桌面端发送/接收齐全，安卓端已实现发送端，接收端尚未实现，见下文）。
- 修改共享协议字段时，安卓端与桌面端必须同步改；桌面新增字段保持缺省兼容。安卓端 `handleActiveMessage` 对不认识的类型直接忽略；本轮已接入 `sync_inventory`/`sync_result`/`sync_abort` 供发送端等待，但还没有 `sync_query`/`sync_begin`/`sync_file_*`/`sync_end` 接收处理，因此安卓 ↔ 安卓整库同步暂不可用。

## 帧格式与端口

- 固定端口：TCP `45873`（配对与长连接，服务端绑定 `0.0.0.0`）、UDP `45874`（局域网发现）、远程连接方本地转发 `127.0.0.1:45973`（`REMOTE_FORWARD_PORT`）。
- `Connection` 帧格式（两端一致，`Connection` 类）：首字节类型 `1` = JSON、`2` = 分块；紧接 4 字节大端长度（JSON 上限 32MB，长 4 字节的 Chunk 载荷 = `transferId: Int` + 数据）。写 socket 用 `writeLock` 串行化；`closed` 后不再写。
- 桌面端 `readActiveLoop` 收到 `Chunk` 时，若 `incomingTransfers` 含该 `transferId` 走文件传输，否则按桌面旧版整库同步分块处理（`handleSyncChunk`）。
- 配对前 socket 超时 15 秒；等待验证码时服务端 `soTimeout = 120_000`，验证成功或 `pair_result ok` 后置 `0`。
- 超时参数：连接超时 3~5 秒、`hello` 读超时 5 秒、`ping` 间隔 1 秒、8 秒无 `pong` 判定掉线、`pair_request` 无响应 15 秒。

## 局域网发现与配对流程

- 发现：
  - 只有停在互联页才 `setDiscoverable(true)`：安卓此时才启动 UDP 应答（`startResponder`），并且 `boundPeer != null` 时不回应；桌面在 `discoverable` 为 true 时 `ensureServer()` + `startResponder()`。
  - 例外：绑定了“我的设备”（`myDevice != null`）后，即使离开互联页（`setDiscoverable(false)`）也保留服务端与 UDP 应答（`startResponder` 循环条件为 `discoverable || myDevice != null`），但非 discoverable 时只回应 `senderId == myDevice.deviceId` 的 `discover`，且 `boundPeer != null` 时仍不回应。`setDiscoverable(false)` 会调用 `ensureServer()` 保证端口在监听。
  - **启动临时发现窗口**：`connectMyDeviceNow` 真正开始寻找“我的设备”时（启动/回到前台的 `auto` 触发、手动点连接、网络变化重试都走这里），调用 `openTempDiscovery(15000)`：`tempDiscoverUntil = now + 15s`，安卓 `startResponder()`、桌面 `ensureServer() + startResponder()`（调用前已清掉陈旧绑定，`boundPeer != null` 不会进入）。窗口期内 `tempDiscoveryActive() == true`，应答对**任意**局域网设备的 `discover` 回 `offer`，`handlePairAsServer` 的第一次拦截 `(!discoverable && !remoteHosting && !allowedByMyDevice && !tempDiscoveryActive())` 也放行；15 秒到期 `tempDiscoverUntil = 0` 回落到原有规则（仅 `senderId == myDevice` 应答）。`tempDiscoverUntil` 两端都是 `@Volatile`，`discoverable`（停留在互联页的持久状态）不受影响；手动断开后的 12 小时静默期会挡在 `connectMyDeviceNow` 开头，不会开窗口。目的：两台设备同时开软件时，双方都在找对方的同时也能被对方发现，直接配对连接。
  - 搜索 `startSearching`：每 1.5 秒向 `255.255.255.255` 和各网卡广播地址发 `{"type":"discover","deviceId":...}`；另外每 4 秒用 `sendUnicastDiscovery` 向各非 loopback IPv4 网卡所在网段（/24 扫 1..254，排除本机 IP）发一轮单播 `discover`，兜底路由器隔离广播或设备带 VPN/虚拟网卡的情况；对方回 `{"type":"offer","deviceId":...,"name":...,"port":45873}`。结果按名称排序，10 秒没再收到同设备 `offer` 判定过期移除。
  - 安卓作为服务端初始化时就 `startServer()` 常驻监听 45873；桌面只在未绑定或作为服务端（`boundPeer?.isClient == false`）时 `ensureServer()`，客户端不占端口。
- 配对（发起方 `requestPair`，服务端 `handlePairAsServer`）：
  1. 发起方生成随机 `secret = UUID.randomUUID()`，TCP 连上后发 `pair_request {deviceId, name, port: 45873, secret, myDevice}`；`myDevice` 为布尔值，只有“我的设备”自动/手动连接时为 `true`，普通配对为 `false`。
  2. 服务端若 `(!discoverable && !remoteHosting && !allowedByMyDevice && !tempDiscoveryActive())` 或已绑定，回 `pair_result {ok:false, error:"declined"}` 并断开；`deviceId`/`secret` 为空直接断。`allowedByMyDevice = myDevice != null && reqDeviceId == myDevice?.deviceId`。
  2.1 “我的设备”免密：`wantsMyDevice = pair_request.myDevice`，`canBindMyDevice = wantsMyDevice && (myDevice == null || myDevice.deviceId == reqDeviceId)`；若对方已在 `trustedDevices` 或 `canBindMyDevice`，跳过验证码直接回 `pair_result ok` 并建会话；`canBindMyDevice` 时服务端同时写入 `myDevice = MyDevice(reqDeviceId, reqName, host, reqPort)`、持久化并 `startNetworkWatch()`。若发起方带了 `myDevice=true` 但服务端 `myDevice` 是别的设备（`canBindMyDevice == false` 且不在免密列表），走普通验证码流程（`pair_ready`）；发起方 `silent` 模式收到 `pair_ready` 会直接结束并提示「对方未允许免密连接」，不弹配对界面。
  3. 服务端生成 6 位验证码（`CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"`，无 `I/O/0/1`），回 `pair_ready`，界面弹 `IncomingPair(initiatorName, code)`；进入读循环最多 120 秒。
  4. 发起方收到 `pair_ready` 后界面可输入；`submitPairCode` 校验 6 位并转大写发 `pair_verify {code}`；验证码错服务端回 `pair_result {ok:false, error:"wrong_code"}` 但**保持连接可重输**；发起方界面显示「验证码不正确，请重新输入」。
  5. 验证码正确：服务端记录 `boundPeer(deviceId=请求方, name, host=socket 对端 IP, port=请求方声明的 45873, isClient=false, secret)`，回 `pair_result {ok:true, deviceId, name}`，`attachSession(clientSide=false)`；发起方收到 `ok` 后记录 `boundPeer(deviceId=服务端回传, host=socket 对端 IP, port=已发现端口, isClient=true, secret=自己生成的 secret)`，`attachSession(clientSide=true)`。
  6. 取消：发起方 `cancelOutgoingPair` 发 `pair_cancel` 并断开；服务端 `cancelIncomingPair` 或循环退出时回 `pair_result {ok:false, error:"cancelled"}` 并清理 `incomingPair`、`trustIncomingPair`。
  7. **静默自动配对保护**：`connectMyDeviceNow(auto = true)` 发起的 `requestPair(silent = true)` 不创建 `outgoingPair`，两端 `cancelOutgoingPair()` 都加了保护（桌面 `outgoingPair == null`、安卓 `outgoingPair == null && !pairingRemote` 直接 return），避免页面 `LaunchedEffect(…, boundPeer, linkState)` 重跑或离开互联页时把整在 `attachSession` 的 `pairJob` 取消，否则会出现“刚变绿就连上又立刻断开”；安卓 `requestPair` 收到 `pair_result ok` 后用 `withContext(Dispatchers.Main.immediate)` 同步写入 `boundPeer`/`mode`/`outputDeviceId` 并 `persistBinding()` 后再 `attachSession`，不能用异步 `onMain`（`Handler.post`）以免状态写入与 `attachSession` 交错。
- 成本说明：常驻的只有 UDP 发现**应答**（`startResponder` 只阻塞监听 `DISCOVERY_PORT`，不主动发包；阻塞 `receive` 不再 500ms 超时轮询唤醒，需要退出时由 `stopResponder()` 关闭 `responderSocket` 打断）；主动广播/单播扫描只发生在 `connectMyDeviceNow`（每次 2.5~4 秒，受 8 秒自动节流）、停在互联搜索页 `startSearching` 和网络变化时。电脑端未打开互联页也不会持续扫描，手机端开启时能找到电脑是因为电脑作为“我的设备”绑定端保留了应答（`discoverable || myDevice != null` 且 `senderId == myDevice.deviceId`）。
- 网络变化监听（省电）：安卓 `startNetworkWatch` 使用 `ConnectivityManager.registerDefaultNetworkCallback`（`onAvailable`/`onLost` 时对比 `localNetworkSignature()`，仅本机 IP 签名变化才 `connectMyDeviceNow(auto = true)`），需 `ACCESS_NETWORK_STATE` 权限；注册失败时退回 15 秒低频轮询兜底。`stopNetworkWatch()` 在清空/取消“我的设备”与 `release()` 时注销回调并取消轮询；桌面仍为 5 秒轮询（无移动耗电顾虑）。清除“我的设备”后若 `discoverable == false` 会同步 `stopResponder()`，避免阻塞应答循环滞留。
- 已绑定后的重连：客户端 `startReconnectLoop` → `tryConnect` 发 `hello {deviceId, secret}`；服务端 `handleHello` 校验 `boundPeer` 存在、`peer.isClient == false`、`senderId == peer.deviceId`、`secret == peer.secret`，失败回 `hello_fail` 并断开，成功回 `hello_ok` 后 `attachSession(clientSide=false)`。
- 已知行为：**连接意外断开与对方主动解绑行为一致**——安卓 `onConnectionLost`、桌面 `readActiveLoop` 的 `finally` 都会调用 `resetBoundState` / `resetBoundStateSync(null)` 直接解除绑定并提示「连接已断开」。因此 `startReconnectLoop` 主要服务于「App/桌面重启后恢复客户端绑定」；已经建立过的会话一旦掉线会被解除，不会原地无限重连（远程中继也会一并停掉）。
- 断开时的播放与页面行为：
  - 两端 `resetBoundState` / `resetBoundStateSync` 在清理前先判断 `pauseOnDisconnect = activeSession != null && (mode == Flow || mode == Together)`；满足时在清会话**之前**先 `player.pauseForSync()` 一次（此时连接仍在，会顺带发出一次 `isPlaying=false` 的 `sync_state` 让对端立即暂停），清理完成后再次 `pauseForSync()` 并调用 `clearDeferredSyncStart()` 清掉一起听延迟起播状态，因此流转/一起听模式下无论是点「断开连接」发送 `unbind`、收到对方 `unbind`，还是心跳/连接意外断开，两侧都会各自暂停并保留当前歌曲与队列。`Independent` 模式不会触发暂停，互不干涉；`clearStaleBindingIfDisconnected` 这类没有活动会话（`activeSession == null`）的陈旧绑定清理不会误暂停。
  - 桌面与安卓界面：连接成功后子路由归 `Home`；断开（`boundPeer == null`）时安卓 `App.kt` 用 `interconnectWasConnected` 记录「曾真正 Connected」，从连接态掉线/解绑时无条件把 `interconnectRouteName` 重置回 `Home`（选择模式首页），避免停在搜索/等待/远程等旧子页；桌面 `InterconnectPage.kt` 用 `LaunchedEffect(connected, peer)` 的 `wasConnected` 做同样处理，且未连接时不会把正在进行的搜索/等待发现页弹回。

## 远程互联（EasyTier 中继，仅安卓端）

- 依赖：`com.easytier.jni.EasyTierJNI`，只启动 `no_tun = true` 的无 TUN 实例，靠端口转发承载原有 TCP 协议；桌面端无对应实现。
- 默认公共中继节点（`DEFAULT_REMOTE_RELAY_NODES`，写死 IP 避免手机代理 DNS 干扰，均支持中转）：
  - `tcp://101.251.179.30:11010`（厦门电信）
  - `tcp://121.41.118.2:11010`（杭州阿里云 / 限速中转）
  - `tcp://183.230.36.171:11010`（重庆移动跨网专线）
  - 旧版域名节点 `LEGACY_DEFAULT_REMOTE_RELAY_NODES` 读回时会迁移成上面的新 IP 列表；用户可在远程页「中继节点」里修改（每行一个，按 `^(tcp|udp|ws|wss|quic|wg|faketcp)://\S+$` 校验，存 SharedPreferences `remote_relay_nodes`）。
- 连接码 `RemoteCodec`：`MZ1:` + URL 安全 Base64（无填充）的 JSON `{v:1, n:网络名, s:网络密钥, h:主机虚拟 IP, p:服务端口, r:[中继节点...]}`。解码限制：原文长度 ≤ 8192，`v` 必须为 1，`n`/`s` 非空，`h` 必须是合法 IPv4，`p` 在 1..65535，`r` 过滤非法项后为空则回退默认节点。连接码含入网密钥，UI 提示只发给信任的人。
- 二维码 / 深链：`RemoteConnectLink` 生成 `mizu://remote/connect?code=<MZ1:...>`；`extractCode` 同时接受原始 `MZ1:` 连接码和该深链；扫码结果或深链只**填充输入框**（`prefillRemoteCode` / `pendingCode`）不自动连接，成功提示「已填入连接码」。
- `RemoteTunnel.start(profile, isHost)`（互斥锁串行）：
  - 生成 `instance_name = "mizu_remote_<8位>"`；主机虚拟 IP `10.144.144.1`、连接方 `10.144.144.2`（均 `/24`）。
  - TOML 关键项：`no_tun = true`、`dhcp = false`、`network_identity.network_name/secret`、每个节点一个 `[[peer]] uri`；连接方额外加 `[[port_forward]] bind_addr="127.0.0.1:45973" dst_addr="<h>:<p>" proto="tcp"`；flags 含 `default_protocol="tcp"`、`enable_encryption=true`、`enable_ipv6=false`、`latency_first=true`、`mtu=1380` 等。
  - 就绪等待 `awaitReady`：每 300ms 查 `collectNetworkInfos(1)`；总 20 秒内必须 `running`，主机拿到虚拟 IP 即成功；连接方还要等到 `peer_route_pairs` 非空，最多再等 30 秒，超时报「无法连接到对方设备…」/「未连接上对方设备…」。
- 主机共享 `startRemoteHosting`：随机 `networkName`(12 位 hex) + `networkSecret`(24 位 hex)，`hostVirtualIp=10.144.144.1`、`serverPort=45873`；启动成功后用实际虚拟 IP 写回 profile，`remoteHosting=true`、`remoteHostCode=RemoteCodec.encode(profile)`；服务端 socket 始终监听 45873。`stopRemoteHosting` 清连接码并停隧道（未绑定时清 profile）。
- 连接方加入 `connectRemote(rawCode)`：解码后启动隧道（客户端），等 `awaitReady` 通过后再 `delay(1200)` 让路由稳定，随后 `requestPair(DiscoveredDevice(deviceId="remote:<网络名>", name="远程设备", host="127.0.0.1", port=45973), remote=true)`；失败会写入 `remoteError` 并弹 Toast，`cancelPendingRemoteConnect` 可在离开页面时取消未完成尝试。
- 远程配对**免验证码**：主机 `handlePairAsServer` 判断 `remoteHosting && socket.inetAddress.isLoopbackAddress`（经本地端口转发进来）即直接回 `pair_result ok` 并建会话；客户端收到 `ok` 后置 `boundRemote=true`、持久化远程 profile（`peer_remote` 等字段）、`mode=Together`、`outputDeviceId=本机`、`isClient=true`，同时清 `remoteHosting/remoteHostCode`。
- 远程绑定持久化与重启恢复：`persistRemoteBinding` 保存网络名/密钥/主机 IP/端口/节点列表；下次启动 `loadBinding` 读回 `boundRemote=true`，`startRestoredRemoteTunnel()` 按 `isHost = !peer.isClient` 重启隧道；客户端如果 `peer.isClient` 还会由 `startReconnectLoop` 重连 `boundPeer.host:port`——远程客户端保存的 host 是 `127.0.0.1`、port 是 `45973`（本地转发），主机端保存的是请求方声明的 `45873`（经隧道访问）。
- 远程模式限制（协议里没有额外标记，靠 `boundRemote`）：
  - `isRemoteSyncMode() = boundRemote && mode != Independent`：同步快照/指令时本地歌曲必须已在 `OnlineMatchStore` 绑定网络链接，否则被剔除或拦截；未绑定弹窗固定文案「远程连接不支持同步本地歌曲。可在菜单中给它绑定网络链接来同步」。
  - 远程禁止文件传输：`resolveRemoteSong` 直接返回 null、`schedulePrefetch` 直接 return、`serveFile` 直接回 `file_error`（避免经公益中继传本地音频）。
  - 因此远程会话实质是「只同步在线歌曲的一起听」；两端都 `Together`，进度由 `deviceId` 较小的一端当 leader。

## 播放同步时序与字段

- 状态与持久化：`boundPeer`、`mode`、`outputDeviceId`、`linkState`；`linkLatencyMs` 为最近一次 `ping/pong` RTT（安卓用 `SystemClock.elapsedRealtime()`，桌面用 `System.currentTimeMillis()`；`seq` 与 `t` 都对上才计算，限 0..9999ms）。`chooseMode` / `setOutputDevice` 持久化后发消息；`mode != Flow` 时强制 `outputDeviceId=本机`；从别的模式切到 `Flow` 也会把 `outputDeviceId` 重置为本机。
- 初始快照：`attachSession` 时重置 `lastRemoteRevision = -1`、清 `localReadyKey/peerReadyKey`、`protectedKey = player.current?.key`；`Flow` / `Together` 连接时**两端都发**初始 `sync_state`（带 `"initial": true`），`Independent` 不发也不应用。
  - 接收端对 `initial` 快照按优先级比较：`(isPlaying, 有当前歌曲, 本端是否为该模式优选端)`，高者胜；优选端在 `Flow` 是输出端（`outputDeviceId == 本机`），在 `Together` 是客户端（`boundPeer.isClient == true`）。只有对端优先级更高才应用并更新 `lastRemoteRevision` / `schedulePrefetch`，否则忽略对端的初始快照。
  - 效果：正在播放的一端连接后一定会把播放状态同步到另一端（`Flow` 中若输出端在播放则输出端胜出，非输出端只跟随静音；若输出端没在播放而非输出端在播放，则输出端接手该播放状态并实际发声；`Together` 谁在播放就采用谁的状态）；两端都没在播放时同步优选端（`Flow` 输出端 / `Together` 客户端）的当前歌曲与队列。两端同时播放时 `Flow` 输出端胜出、`Together` 客户端胜出，双方按同一规则比较因此不会互相覆盖。
  - 已绑定的重连/重启恢复走同一逻辑，解决原先只有一端发快照导致另一端正在播放被空白快照清空的问题。
- `sync_state` 字段：`type/current/queue/isPlaying/positionMs/playMode/revision`，初始快照额外带 `initial: true`（旧版忽略该字段，兼容）。每次发送前 `revision = ++outgoingRevision`；接收端 `snapshot.revision <= lastRemoteRevision` 直接忽略。
- 发送时机：`player.stateChangeListener` 只在本机状态变化时触发（播放/暂停/切歌/seek/模式或队列变化等），**播放过程中不会周期性重发完整 `sync_state`**；连续进度靠 `sync_position`。
- 歌曲编码 `encodeSong`：公共字段 `key/title/artist/album/durationMs`；在线 `kind="online"` + `onlineId/artworkUrl/remoteJson`；本地 `kind="local"` + `ownerId/formatInfo/addedAtMs`。本地 `key` 统一带所属设备前缀 `local:<ownerId>:<本机 key>`（自己的新歌补前缀，对端歌曲原样带回）。`decodeSong`：`owner == 自己` 去掉前缀还原本机 key（安卓 `file://`/`content://` 还原成 uri，`ms:<id>` 还原 id；桌面还原成 filePath），`owner` 为对端则保留 `local:<owner>:...` 并设 `ownerId`、id 取负；在线歌 `id` 用 `-onlineId.hashCode()`。在线歌的 `title/artist/album/durationMs/artworkUrl` 顶层字段为空时，两端 `decodeSong` 都会解析 `remoteJson` 的 `title/name`、`artist/singer`、`album/albumName`、`duration`（秒）与 `artwork/artworkUrl/picUrl` 兜底。
- `playback_command` 字段：`action/from/to/positionMs`，可选 `song`、`songs`（同样走 `encodeSong`/`decodeSong`）。`Flow` 非输出端的本地播放操作会被 `commandInterceptor` 拦下（安卓 `ioScope.launch { sendCommand }`，桌面放 `commandQueue` + 后台循环消费）再发出去，本端不执行；输出端收到时只有 `activeSession` 是当前连接且 `mode == Flow && outputDeviceId == 本机` 才 `applyRemoteCommand`。
- `source_ready`（`Together`）：歌曲 key 用 `syncKey`。`onLocalSourceReady` 记 `localReadyKey`/`localReadySongKey`，若 `Together` 且已连接就发 `{"type":"source_ready","key":...}`；收到对方 `source_ready` 记 `peerReadyKey`，若 `localReadyKey == key` 立即 `player.allowDeferredStart(localReadySongKey)`。
  - `shouldDeferTogetherStart`：`!(localReadyKey == key && peerReadyKey == key)` 时拦住开播；被拦时弹窗文案由 `togetherBlockedMessage` 区分「当前设备未完成加载…」「<对方名>未完成加载…」「当前设备/对方设备未完成加载…」。
  - `allowDeferredStart(key)` 的前置条件：桌面要求 `deferredStartKey == key && engine == null`，安卓要求 `deferredStartKey == key && prepared && !isPlaying`；`deferredStartKey` 在 `onSourcePrepared` / `onPrepared` 被 gate 拦下时写入，值为歌曲原始 `song.key`（不是 `syncKey`）。
  - 一起听就绪修复（两端相同）：`trackCurrentKey` 只更新 `trackedCurrentKey`，**不再清空** `localReadyKey/localReadySongKey/peerReadyKey`（就绪 key 自带歌曲身份，旧 key 不会匹配新歌）。
  - `source_ready` 与 `mode_changed` 顺序修复：`chooseMode` 在 `mode_changed` 发送成功后才于主线程调用 `player.notifySourceReadyAgain()`；桌面/安卓 `notifySourceReadyAgain()` 仅在当前有歌且 `player != null && prepared` 时重新触发 `sourceReadyListener`。接收端收到 `mode_changed` 切到 `Together` 后会调用 `notifySourceReadyAgain()` 补发 `source_ready`；原 `sendSourceReadyIfReady` 已删除。
- `sync_position`：安卓 `startPositionTicker` / 桌面 `startPositionTicker` 每 1500ms 执行；只在 `Connected` 且非 `Independent` 时由 **leader** 发送，字段 `key/positionMs`，且只在正在播放时发。leader 规则（`startPositionTicker` 与 `autoAdvanceAllowed` 相同）：
  - `Flow`：`outputDeviceId == 本机`；
  - `Together`：`deviceId < peer.deviceId`（字符串字典序小的那端）。
  - 位置来源：桌面 `currentSnapshot()` 取 `positionMs`（`PlaybackEngine.onPosition` 持续回调更新，`positionMs` 是 Compose state 驱动 UI）；安卓 `currentSnapshot()` 在 `player != null && prepared && isPlaying` 时读 `MediaPlayer.currentPosition`，否则用 `positionMs` 状态（由 `PlayerController.syncPosition()` 每秒轮询更新）。
  - 接收端：只有当前歌 `syncKey(current) == key` 才处理；桌面 `applyRemotePosition(current.key, pos)` 要求 `isPlaying` 且 `abs(positionMs - target) > 800ms` 才更新 `positionMs` 并 `engine?.seekTo(target)`；安卓要求 `current?.key == songKey && isPlaying`，读取当前播放器位置后偏差 `>800ms` 才 `seekTo` 并更新 `positionMs/lyricPositionMs`。偏差小则不校正，接收端靠自己的播放器继续推进进度。
  - 安卓位置轮询修复：`startPositionTicker()` 开头先 `positionTickerJob?.cancel()` 再启动；除 `init` 外，`attachSession` 也会重新调用 `startPositionTicker()`，经历解绑/掉线/重连后仍能继续发送 `sync_position`。桌面同样在 `attachSession` 调用并在函数开头取消旧 job。
  - 局域网本地歌曲过滤修复：桌面已去掉 `syncActive()` 过滤，`mapSongForRemoteQueue`/`resolvePlayableSongForRemote` 直接返回 `song`，`encodeSnapshot`/`encodeCommand` 不再剔除或映射本地歌曲；Flow/Together 下 Windows 本地歌能进入快照/指令，安卓端可正常收到当前歌、播放状态与进度并触发 `file_request`。
- `applyRemoteSnapshot`（同歌/切歌规则）：`applyingRemote = true` 期间不触发本机回发；`remoteCurrent == null` 清空/停播；切歌时重置队列并 `start(..., autoPlay = snap.isPlaying, startAtMs = snap.positionMs)`。同一首歌时保留本机当前 `Song` 对象（可能已解析本地文件或网络缓存）：
  - 桌面：`isPlaying` 且仍在播时偏差 `>1200ms` 才 `seekInternal`；暂停状态恢复时偏差 `>300ms` 先 seek 再 resume；若源还在加载则记 `positionMs + pendingAutoPlay`；若 `loadingOnline` 则先记目标进度与播放意图。
  - 安卓：`isPlaying` 且本机在播时偏差 `>1200ms` 才 `seekInternal`；本机未播则有 `player` 时偏差 `>300ms` 先 seek 再 `resume()`，无 `player` 时置 `pendingResume`；正在 `loadingOnline` 时记 `pendingAutoPlay`；`snap.isPlaying=false` 时清 `deferredStartKey` 并暂停。安卓把进度同步到 `lyricPositionMs`。
- 自动切下一首：非 leader 返回 false（`autoAdvanceAllowed`），由 leader 推进后靠 `sync_state` 带过去；非 leader 播完只把 `isPlaying` 置 false、不触发 `notifyChanged`，避免反向覆盖 leader 状态。
- 静音播放：`Flow` 且 `outputDeviceId != 本机` 时 `updateOutputSilent()` 调 `player.setPlaybackSilent(true)`；只有本机输出时有声；解绑/重置时恢复 false。安卓的静音恢复需注意 `PlayerController` 内部状态，勿只改 `outputDeviceId` 不调 `updateOutputSilent`。
- `mode_changed {mode, outputDeviceId, snapshot?}` / `output_changed {outputDeviceId, snapshot}`：切换端会把当前快照加新 `revision` 一起发；接收端更新模式/输出设备、清一起听就绪键（非 `Together` 清全部，`Together` 清 `peerReadyKey`）、`persistConfig`/`persistMode`、`updateOutputSilent`，再按 `revision > lastRemoteRevision` 应用 snapshot 并 `schedulePrefetch`；若切到 `Together`，接收端处理完会调用 `player.notifySourceReadyAgain()` 补发 `source_ready`。`chooseMode` 本地切到 `Together` 时清 `peerReadyKey`，并在 `mode_changed` 发送成功后于主线程调用 `player.notifySourceReadyAgain()`（两端一致）。`attachSession` 重连时在 `Together` 下会重新握手（`notifySourceReadyAgain`）。
- `unbind`：发起方先本地 `resetBoundState` 再发 `unbind`、延迟 80ms 关连接；接收方收到后重置并提示「对方已解除绑定」。
- `hello` / 重连逻辑见上一节；桌面和安卓的 `readActiveLoop`/`handleActiveMessage` 都把单条消息异常包起来只忽略该条，避免一条坏消息断开整条连接。

## 本地文件传输与缓存

- 触发：对端本地歌曲（`onlineId == null && ownerId != null`）在 `resolveRemoteSong(song)` 时本地缓存没有就 `ensureCached`；`schedulePrefetch(snap)` 在每次 `sync_state` 应用后预取队列中当前歌之后的 3 首（`upcomingRemoteSongs`，跳过在线歌、自己本地歌和当前歌，去重）。
- 流程字段：
  - 请求方 `file_request {key}`；服务端 `serveFile`（`fileServeMutex` 串行）找不到文件回 `file_error {key}`，找到先发 `file_start {transferId, key, size, ext}`，然后循环 `Chunk` 帧（`transferId` + 数据，64KB/块），结束发 `file_end {transferId}`；发送前检查 `abortedServeKeys`（收到 `file_abort {key}` 会中途停止）。
  - 接收方 `handleFileStart` 要求 `pendingFiles` 里存在该 key 且 `size <= 1GB`，否则回 `file_abort {key}` 并失败；临时文件 `interconnect_cache/<SHA-256(key)>.part`；`handleFileEnd` 校验 `received > 0` 且临时文件长度 == 已收字节数后重命名为 `<SHA-256(key)><ext>` 并写入索引。
  - 单次等待上限 180 秒（`withTimeoutOrNull(180_000L)`）；失败会 `completePending(key,false)`。
- 缓存策略（两端基本一致）：目录 `interconnect_cache/`，索引 `index.json {entries:[{key,file,size,lastAccess}]}`；上限 `MAX_CACHE_COUNT = 20` 个文件、`MAX_CACHE_BYTES = 1GB`；超限时按 `lastAccess` 升序淘汰，跳过 `protectedKey`（当前播放歌），被淘汰文件直接删；解绑/重置或断连时 `clearCache()` 删掉全部缓存和 `.part`。每次命中都会 `touchCache` 更新 `lastAccess` 并落盘索引。
- 扩展名：安卓 `serveFile` 优先用 uri 路径后缀，其次按 `contentResolver.getType` 映射常见音频 MIME（mp3/flac/m4a/aac/ogg/opus/wav/wma/ape/dsf），再不行从 key 的 `file://` 取，最后 `.audio`；接收端 `sanitizeExtension` 只保留 1~5 位字母数字，没有则按 `key`/`song` 推断。桌面从文件名取，默认 `.audio`。
- 安卓本地 key 解析 `keyToLocalUri`：`local:<自己>:...` 去前缀；支持 `file://`、`content://` 和 `ms:<MediaStore id>`（拼 `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI`），其他 `local:`/`online:` 前缀返回 null；桌面 `keyToLocalFile` 仅接受去前缀后不含 `local:`/`online:` 前缀的本机路径，文件不存在返回 null。
- 局域网 Windows ↔ 安卓本地歌曲完整链路（排查“Windows 无法向安卓发送本地文件”按这个顺序看）：
  1. Windows 播放/队列里的本机歌曲 `song.key` 是文件路径（如 `D:\Music\a.mp3`），`encodeSong` 给 key 加前缀 `local:<windowsDeviceId>:D:\Music\a.mp3`，`ownerId=<windowsDeviceId>`，并放进 `sync_state`/`playback_command`。
  2. 安卓 `decodeSong` 发现 `owner != 自己`，保留 `keyOverride = local:<windowsDeviceId>:...`、`ownerId = <windowsDeviceId>`；歌曲条目 `uri=""`，播放时走 `PlayerController.start` 的 `song.ownerId != null` 分支 → `startRemoteLocal` → `remoteSongResolver` → `Interconnect.resolveRemoteSong`（已切 IO）。
  3. 安卓 `ensureCached` 发 `file_request {key:"local:<windowsDeviceId>:D:\Music\a.mp3"}`；桌面 `handleActiveMessage` 收到后 `ioScope.launch { fileServeMutex.withLock { serveFile(conn, key) } }`，`keyToLocalFile` 判断前缀 `local:$deviceId:`（桌面自己的 id）一致后去掉前缀得到真实路径，存在则回 `file_start` + 分块 + `file_end`；不存在回 `file_error`。
  4. 安卓 `handleFileStart/Chunk/FileEnd` 收完后 `cacheFile(key)` 返回本地缓存文件 `file://` 路径，`startRemoteLocal` 用 `MediaPlayer` 播放。
  - **反向（安卓 → Windows）**：安卓本机歌曲 key 通常是 `content://...`/`file://...`/`ms:<id>`，`encodeSong` 加 `local:<androidDeviceId>:` 前缀；Windows `decodeSong` 还原为 `ownerId=<androidDeviceId>`、`keyOverride=local:<androidDeviceId>:<nativeKey>`；Windows 播放走 `startCurrent` 的 `song.ownerId != null` 分支 → `resolveRemoteSong` → `ensureCached` → `file_request`；安卓 `serveFile` 通过 `keyToLocalUri` 解析并 `contentResolver.openInputStream` 读取；桌面 `keyToLocalFile` 也可兼容 `local:<自己>:` 前缀。
  - Windows 局域网发送本地歌曲已修复：桌面已删除 `mapSongForRemoteQueue`/`resolvePlayableSongForRemote` 的本地歌映射与 `encodeSnapshot`/`encodeCommand` 的 `remoteSync` 过滤分支，局域网下不再拦截/剔除本地歌曲。`PlayerController.startRemoteLocal` 的 resolver 仍必须在 IO 线程调用，否则主线程写 socket 抛 `NetworkOnMainThreadException` 导致 `发送 file_request 失败: null` 并断连。
- 安卓额外：`InterconnectFileCache.resolver = { key -> cacheFile(key) }` 供封面等 UI 读取缓存文件；`handleFileEnd` 成功后 `InterconnectFileCache.notifyFileAvailable()` 递增 `version` 触发封面重读。桌面缓存文件名同样是 `SHA-256(key)`，`transferSeq` 从 `1_000_000` 起（安卓从 1 起）避免与整库同步的 `fileId` 冲突。
- 远程绑定（`boundRemote`，仅安卓）下整条链路被禁用：不请求、不预取、不发送文件，全部按失败处理。这是有意的限制；桌面端没有 `boundRemote`，局域网会话不应套用此限制。
- 调试：安卓 `dbg/dbgWarn` 写 `context.filesDir/interconnect_debug.log`（`InterconnectDebug`），会记录 `收到 file_request`、`serveFile 开始`、`文件接收完成`、`请求传输本地文件`、`文件传输结果`、旧 `sync_state` 被忽略、`syncStartGate` 判定等。

## 线程约定（重点）

- 安卓 `PlayerController.scope` 是 `Dispatchers.Main.immediate`。**任何 socket 写入都不能在主线程执行**：会抛 `NetworkOnMainThreadException`（`message == null`），被 `runCatching` 吞掉后表现为 `发送 file_request 失败: null`，随后 `handleConnWriteFailure` 直接断开连接。
  - `PlayerController.startRemoteLocal` 的 `resolver(song)` 已用 `withContext(Dispatchers.IO)` 包裹。
  - `Interconnect.resolveRemoteSong` 内部也切到 `Dispatchers.IO`，预取原本就在 `ioScope`。
  - 后续新增从 UI/播放回调取远程文件的入口，必须同样切 IO。
- 安卓 `bindPlayer` 里 `commandInterceptor` 收到指令时，安卓是通过 `ioScope.launch { sendCommand(conn, cmd) }` 异步发（桌面用 `commandQueue` + 后台循环消费）；所有状态修改走 `onMain` / `withContext(Dispatchers.Main.immediate)`，`PlayerController` 操作不要放到 IO 线程。
- 安卓 `startPingLoop` 的 `t` 用 `SystemClock.elapsedRealtime()`（单调时钟），桌面用 `System.currentTimeMillis()`；两端各自只校验自己发的 `seq/t` 回包，不跨端比较时钟。
- 桌面端：会话读取循环在 `ioScope`，所有 Compose 状态修改通过 `withContext(Dispatchers.Main.immediate)` 或 `onMain` 回到主线程；`Connection` 写入有互斥锁与 `closed` 检查；`readActiveLoop` 对单条消息异常逐条捕获，避免一条坏消息断掉整条连接。

## 网络歌曲绑定本地文件（两端一致）

- 数据：key 统一为在线歌曲 key `online:<onlineId>`。
  - 桌面 `data/LocalBindings.kt`：`%APPDATA%\Mizu\online_local_bindings.json`（JSON 对象 `{"online:wy|123":"D:\\music\\a.flac"}`）；`fileFor(onlineKey)` 只在文件仍存在时返回。
  - 安卓 `data/LocalBindings.kt`：SharedPreferences `online_local_bindings` 的 `bindings` 键（JSON 对象，value 为 SAF `content://` uri）；选完文件后调 `takePersistableUriPermission(READ)`；`uriFor(context, onlineKey)` 返回 uri 字符串。
  - 文件被删 / 路径失效时自动视为未绑定，回退在线播放。
- 菜单：两端单曲菜单对在线歌曲显示「绑定本地文件」（已绑定时为「解除本地文件绑定」）。桌面用 AWT `FileDialog(LOAD)` 取绝对路径；安卓用 `ActivityResultContracts.OpenDocument`（`*/*`）取 uri。
- 播放优先级（在线歌曲）：
  1. 本机绑定文件：桌面 `DesktopPlayer.startCurrent` 的 `song.isOnline` 分支先查 `LocalBindings.fileFor(song.key)`；安卓 `PlayerController.start` 的 `song.onlineId != null` 分支先查 `LocalBindings.uriFor`，命中走 `startBoundLocal`（本地文件直接 `preparePlayer`，歌词优先 `TagReader.loadLyricsText` 读文件内嵌 / 同名 lrc，没有再用在线歌词）。
  2. 局域网对端绑定的文件：`remoteSongResolver(song)`（两端 `Interconnect.resolveRemoteSong` 已支持在线 key：命中 `interconnect_cache` 直接返回，否则 `file_request {key:"online:<onlineId>"}` 拉取，缓存/淘汰规则与本地歌曲完全一致）。桌面在在线音频解析前先试；安卓在 `startOnline` 的协程开头先试，拿到 `uri` 就播传过来的本地文件，失败立即回退在线解析。
  3. 原有在线播放：桌面 `OnlineAudio.resolve`（`online_audio` 缓存 / 向手机 `online_url_request` 取地址下载）；安卓 `startOnline` 原逻辑（`OnlineMusic.mediaSource` + `online_url_request`）。
- 服务端优先传绑定文件：两端 `serveFile` 解析 key 时，`online:` 前缀不再一律拒绝——桌面 `keyToLocalFile` 查 `LocalBindings.fileFor(localKey)`、安卓 `keyToLocalUri` 查 `LocalBindings.uriFor(appContext, localKey)`，找到就按普通文件传输（`file_start` + `Chunk` + `file_end`）；没绑定/文件丢失就回 `file_error`，请求端立刻失败回退在线（旧版本对 `online:` key 同样回 `file_error`，天然兼容）。
- 远程中继（安卓 `boundRemote`）仍然禁止文件传输：`resolveRemoteSong` 直接返回 null，`serveFile` 回 `file_error`，不会经公益中继传绑定文件。
- 歌词：桌面 `LyricsLoader.load(song)` 对在线歌只在 `filePath` 非空（绑定文件或 `online_audio` 缓存）时尝试读本地 `.lrc` / 内嵌歌词，否则返回 null 继续走 `OnlineLyrics.load`。
- 预取 `upcomingRemoteSongs` 仍只预取本地歌曲（在线歌曲不主动发 `file_request`，首次播放时才尝试拉对端绑定文件）。

## 网络歌曲绑定与远程播放

- 绑定关系存在 `online_matches.json`（安卓 SharedPreferences `online_matches`）。新格式是数组：
  `[{ "key": "本地歌曲key", "online": { "id": "...", "title": "...", "source": "wy", "raw": "{...}" } }]`。
  桌面端仍兼容旧版扁平对象格式，下次写入会转成数组。
- 安卓 `OnlineMatcher.matchAll` 并发 6、成功自动写入；`matchOne` 优先 `wy`，再遍历 `wy/tx/kw/kg`。桌面端自动匹配只走网易云搜索。
- `OnlineShareLink` 支持 `wy`（163cn.tv / music.163.com）、`tx`（y.qq.com）、`kw`（kuwo.cn）、`kg`（kugou.com）分享链接，短链最多跟 5 次 302。
- 歌曲 key 与拦截范围（重要，两端不同）：
  - 歌曲 key：在线为 `online:<onlineId>`，本地为文件路径（安卓为 `content://`/`file://`/`ms:<id>` 或 `keyOverride`），跨设备本地 key 为 `local:<ownerId>:<nativeKey>`。`Song` 的 `remoteJson`、`ownerId`、`keyOverride` 会随缓存读写（安卓还带 `uri`）。`syncKey(song)`：在线歌用 `song.key`，本地歌补 `local:<ownerId 或 自己>:<song.key>` 前缀，供 `source_ready`、`sync_position`、传输缓存 key 使用，不要混用 `song.key`。
  - 安卓：只有远程中继才限制本地歌曲，判定 `isRemoteSyncMode() = boundRemote && mode != Independent`。生效时 `mapSongForRemoteQueue`/`resolvePlayableSongForRemote`：在线歌曲原样；带 `ownerId` 的对方本地歌曲剔除/拦截；本地歌曲查询 `OnlineMatchStore`，有绑定转在线歌曲，没有绑定阻断播放并弹固定文案「远程连接不支持同步本地歌曲。可在菜单中给它绑定网络链接来同步」。`encodeSnapshot`/`encodeCommand` 同样走映射。**局域网（boundRemote=false）不拦截，本地歌曲走文件传输。**
  - 桌面：当前没有远程中继/EasyTier，只有局域网连接，行为与安卓局域网一致，**不拦截任何本地歌曲**；`mapSongForRemoteQueue`/`resolvePlayableSongForRemote` 直接返回原歌曲，`encodeSnapshot`/`encodeCommand` 不剔除本地歌曲。
  - 远程中继桌面完全未实现（无连接码、无 EasyTier、无 `boundRemote`）；不要把安卓的远程分支直接照搬到桌面。
  - 网络歌曲绑定入口：安卓多选栏是 `onBindOnline`/`bindOnlineEnabled`（文案「绑定网络歌曲」，仅选中项含本地歌曲时可点）；桌面多选栏 `SelectionBar` 已补「匹配网络歌曲」（`onMatchOnline`/`matchOnlineEnabled`，图标 `Glyph.Link`），`LibraryPage`/`PlaylistDetailPage`/`HistoryPage` 三页都已接入 `App.kt` 的 `startAutoMatch`，仅选中项含本地歌曲时可点，点击后退出多选；单曲菜单两端都有「匹配网络歌曲」。绑定数据由自动匹配和手动分享链接写入 `OnlineMatchStore`。

## 手机 → 电脑流转歌曲（三类：已绑定本地 / 未绑定本地 / 纯网络）

局域网 `Flow`（手机为控制端、电脑为输出端）时，手机通过 `sync_state` / `playback_command` 把歌曲发到电脑。三类歌曲的完整链路如下，排查时按类型对号入座。

### 1. 歌曲分类与发送

- **已绑定网络链接的本地歌曲**：安卓 `Song.onlineId == null`，绑定关系只在 `OnlineMatchStore`（`online_matches`）里。局域网 `isRemoteSyncMode() == false`，`mapSongForRemoteQueue` / `resolvePlayableSongForRemote` 直接返回原本地歌曲，`encodeSong` 发 `kind="local"` + `ownerId=<安卓 deviceId>`，和未绑定本地歌曲走同一套文件传输；只有远程中继（`boundRemote=true`）才会映射成在线歌曲。桌面端没有远程中继，不要套用远程映射。
- **未绑定网络链接的本地歌曲**：同样发 `kind="local"`，并带上 `title/artist/album/durationMs/formatInfo/addedAtMs`（来自安卓媒体库）；电脑收到后通过 `file_request` 拉取音频文件。
- **纯网络歌曲（本地无文件）**：安卓 `Song.onlineId` 非空（如 `wy|123`、`kw|456`），`encodeSong` 发 `kind="online"` + `onlineId/artworkUrl/remoteJson`；电脑没有 JS 插件，不能直接解析非网易云地址，需要向手机请求播放地址。
  - **旧数据缺 `remoteJson` 的坑**：`%APPDATA%\Mizu\playlists.json` / 曲库里早期在线条目可能只有 `onlineId`、没有 `remoteJson`，桌面 `encodeSong` 会补一份最小插件条目（`id/platform/title/artist/album/artwork/duration/source/sourceId/singer/albumName`）；安卓 `PlayerController.startOnline` 也会用 `synthesizeOnlineRaw(song)` 兜底。否则会报 `startOnline 缺少在线歌曲信息`，表现为 Windows → 安卓流转时始终无法准备好。

### 2. 本地歌曲：文件传输后的元数据 / 封面 / 歌词

1. 电脑 `decodeSong` 对 `owner != 自己` 的本地歌曲生成 `filePath=""`、`ownerId=<安卓 deviceId>`、`keyOverride="local:<安卓deviceId>:<原生key>"`；`song.key` 始终返回 `keyOverride`，后续即便改写 `filePath` 也不会改变歌曲身份。
2. `DesktopPlayer.startCurrent` 命中 `song.ownerId != null` → `remoteSongResolver`（`Interconnect.resolveRemoteSong`）→ 缓存未命中走 `file_request` / `ensureCached` 接收文件；缓存目录 `interconnect_cache/`，文件名 `<SHA-256(key)>.<ext>`，key 是带设备前缀的 `local:...`。
3. 收到文件后在 `onSourcePrepared(song, audioFile, token, tag)` 把实际缓存文件回写到 `current`：
   - `current = song.copy(filePath = audioFile.absolutePath, ...)`，同时保留 `keyOverride` / `ownerId`；标签在 IO 线程通过 `TagReader.read(audioFile)` 读取，标题/歌手为「未知曲目 / 未知艺术家」或为空时用标签补全，专辑、时长、格式信息也做补齐。
   - **旧 bug 根因**：`startEngine` 只把 `song.copy(filePath=audioFile)` 传给 `PlaybackEngine`，但 `player.current` 仍是 `filePath=""` 的原始远端歌曲；结果能出声，但 `AlbumArt` 读 `TagReader.read(File(""))` 拿不到内嵌封面/标签，`LyricsLoader` 读不到同目录 `.lrc` 与内嵌歌词，表现为“能放但没有任何元数据”。现在 `current` 带真实缓存路径。
4. 封面：`rememberAlbumArt(song)` 的 `produceState` key 是 `song.key to song.filePath`（不能只用 `song.key`，否则 key 不变但 filePath 从空变为缓存路径时不会重新加载）；`AlbumArt.load` 对远端歌曲在 `filePath` 为空时先查 `InterconnectFileCache.resolve(song.key)`（桌面端由 `InterconnectManager` 注入 `cacheFile`，`handleFileEnd` 成功后 `InterconnectFileCache.version++` 触发队列/列表重读；对应安卓的 `InterconnectFileCache.resolver` / `version`），都没有才返回 null 且**不写入 `missing`**（避免提前把 key 永久标记为无封面），文件就绪后读内嵌封面，没有内嵌再查 `OnlineMatchStore` / 网易云匹配；磁盘封面缓存 `art/<md5(url)>`。
5. 歌词：`PlayerController` 监听 `player.current?.let { it.key to it.filePath }`（同样不能只听 key），先用 `LyricsLoader.load(song)` 读缓存文件同目录 `.lrc` 与内嵌歌词，失败再走 `OnlineLyrics.load(song)`。`LyricsLoader.load` 对 `filePath` 为空的歌曲应直接返回 null。
6. 注意：`interconnect_cache` 解绑/断连会清空，缓存文件只在本次会话内可用；`current` 的 `key` 必须保持稳定，`encodeSong`/`syncKey` 依赖 `keyOverride` 与 `ownerId`。

### 3. 纯网络歌曲：播放地址、歌词、封面

- 桌面 `DesktopPlayer.startCurrent` 对 `song.isOnline` 调 `OnlineAudio.resolve(song, remoteUrlProvider = player.onlineUrlResolver)`：
  1. 先查 `online_audio/` 下是否已有 ` <source>_<id>.* `（非 `.part`、长度 >512，取最新）；命中直接播放。
  2. 未命中时 `InterconnectManager.requestOnlineUrl(song)`：要求 `activeSession` 未关闭且 `song.remoteJson` 非空，发
     `{"type":"online_url_request","id":<自增int>,"onlineId":"...","remoteJson":"..."}`，在 `pendingOnlineUrls[id]` 上等最多 20 秒。
  3. 安卓 `handleActiveMessage` 收到后在 `ioScope` 调 `OnlineMusic.mediaSource(raw, "high")`，回 `{"type":"online_url_result","id":...,"url": "..." | null}`；桌面 `handleActiveMessage` 取出 deferred 完成请求。
  4. 拿到地址（或网易云回退外链 `https://music.163.com/song/media/outer/url?id=<id>.mp3`）后 `OnlineAudio.openFollowing` **手动跟随 30x 重定向**（最多 6 跳，处理 https → http 跨协议）；`HttpURLConnection.instanceFollowRedirects=true` 不会跟随跨协议重定向，这是旧版“纯网络歌曲获取失败（302）”的直接原因。请求带 UA、按来源设置 Referer（wy/kw/tx/kg），wy 带桌面 `NeteaseAccount.cookie`。
  5. 校验状态码 200..299、Content-Type 不是 text/json、下载大小 ≤300MB、文件头魔数（`ID3`/`fLaC`/`OggS`/`RIFF`/`FORM`/`ftyp`/首字节 `0xFF` 或 `audio/*`）；临时文件下完校验通过后改名为 `online_audio/<source>_<id>.<ext>`（扩展名按最终 URL 路径 / Content-Type 推断，清理同歌旧扩展名缓存）。
  6. 非 `wy` 来源且拿不到手机解析地址时抛「暂时无法获取该网络歌曲的播放地址」；桌面没有 JS 插件，不要试图在桌面执行 `lanke.js`。
- 在线歌词：桌面 `OnlineLyrics.load(song)` 先查 `online_lyrics/<md5(song.key)>.lrc`；`wy` 先走 `NeteaseOnline.lyric(id)`，任何来源在无结果/非 wy 时通过 `OnlineLyrics.remoteLyricProvider` → `InterconnectManager.requestOnlineLyric(onlineId, remoteJson)` 发 `{"type":"online_lyric_request","id":...,"onlineId":"...","remoteJson":"..."}`；安卓回 `online_lyric_result {id, lyric}`，安卓侧实现为 `OnlineMusic.lyric(raw, OnlinePrefs.lyricSource(appContext))?.merged()`（含译文）；桌面解析成 `Lyrics` 并写缓存。请求同样 20 秒超时，响应与请求共用 `onlineRequestSeq` 自增 id。
- 在线封面：`decodeSong` 已用 `artworkUrl` 或 `remoteJson.artwork` 兜底；`AlbumArt.load` 对在线歌再按 `song.artworkUrl → OnlineMatchStore[song.key].artworkUrl → remoteJson.artwork` 顺序取地址，下载后缓存 `art/<md5(url)>`。
- 断连/重置：`InterconnectManager.resetBoundStateSync` 与 `release()` 调用 `failPendingOnlineRequests()`，把所有等待中的 URL/歌词请求以 null 完成并清空，避免请求卡 20 秒；`release()` 同时清空 `player.onlineUrlResolver` 与 `OnlineLyrics.remoteLyricProvider`。
- 已知边界：手机未连接或 `remoteJson` 缺失时，纯 `wy` 仍可用桌面外链兜底，其他来源只能显示错误；请求/响应都在 IO 线程，socket 写入仍受 `Connection.writeLock` 保护；安卓解析日志在 `interconnect_debug.log` 中看 `online_url_request ... ok=true/false`、`online_lyric_request ... ok=true/false`。

## 同步全部数据（整库同步）

当前状态：**桌面端已实现发送端与接收端；安卓端已实现发送端（安卓发起、Windows 接收）**，安卓接收端仍未实现，所以安卓 ↔ 安卓整库同步暂不可用。安卓发送端严格按桌面接收端现有 `sync_*` 协议实现，未改动桌面接收端去迁就旧协议。

### 桌面端发送端与接收端协议

1. 发送端 `startSyncAll(policy)`（`SyncFilePolicy`：`LinkOnly` 仅链接 / `LinkFirst` 有链接传链接、无链接传文件 / `WithFiles` 连文件一起传）把歌单与曲库（`library.songs`）的歌曲按身份去重后准备条目：在线歌 `online:<onlineId>`；本地歌 `local:<key>`。`WithFiles` 为本地文件附 `fileId`、`size` 与流式 MD5 `hash`（循环中检查协程取消）；`LinkOnly` 与 `LinkFirst` **只读取 `OnlineMatchStore` 已有绑定**，不再在整理阶段逐首调用 `OnlineMatcher` 搜索（旧实现会让“正在整理歌单与网络链接”卡很久）：有绑定就转成 `online` 链接条目（带 `sourceKey`），没有绑定时 `LinkOnly` 计入 `skipped`，`LinkFirst` 回退为传本地文件（条目字段与 `WithFiles` 相同，带齐标题/歌手/专辑/时长/格式/添加时间等元数据和属性）。`parseOnlineId` 失败的在线歌也计入跳过。两端进度弹窗在同步进行中都有「取消同步」按钮：`cancelSyncAll()` 取消 `syncJob`、发送 `sync_abort`，进度弹窗显示「同步已取消」。
2. 发送 `sync_query {syncId, hashes:[{hash,size}]}`，接收端 `handleSyncQuery` 只对本机曲库与歌单中同大小的本地文件算 MD5，回 `sync_inventory {syncId, hashes:[...]}`。发送端等待上限 30 秒，超时按没有命中处理。
3. 发送端把命中 hash 的条目标记 `existing: true` 并移除 `fileId`，不再传文件；歌单条目与库条目共用同一份 prepared entry（`preparedEntries`），重复歌曲只准备一次。
4. `sync_begin {syncId, policy, playlists:[{id,name,songs:[...]}], songs:[...], skipped}` 后逐个发送 `sync_file_begin {syncId, fileId, size, name}` / `Chunk`（`sendFileChunk(fileId, ...)`，每 256KB 刷新一次 `SyncProgress`）/ `sync_file_end {syncId, fileId, size}`，最后 `sync_end {syncId}`，等待 `sync_result` 上限 60 秒。`sync_abort` 收到即 `abortIncomingSync("对方已取消同步")`（两端发送端都还没接出取消入口，仅协议支持）。
5. 接收端 `handleSyncBegin` 建 `sync_tmp/<syncId>` 和 manifest，`handleSyncFileBegin/Chunk/FileEnd` 按 `expectedSize` 校验，失败文件删除；`handleSyncEnd` 逐条按 `onlineId` 或内容 `hash` 匹配已有歌曲，保留本机原歌曲对象不重复新增。新文件落到 `%APPDATA%\Mizu\synced_files\<hash前24位>-<文件名>`（无 hash 时用 `md5(peerId:sourceKey:fileId)`），内容相同不会重复生成文件。
6. 歌单并集 `playlists.applySynced(imported)`：同 id 歌单保留本机原有顺序，只追加本机缺失歌曲；曲库 `library.mergeSynced(added)` 合并并写回缓存。结果 `sync_result {syncId, ok, message, playlists, songs}`；提示文案统计新增 / 跳过已有 / 无法传输数量。
7. 接收端进度条文件状态在 `IncomingFile` 里维护：`received < 0` 或长度不符计为未完成；只有 `completed` 的文件才会移动落盘。`abortIncomingSync(message)` 会关流、删 `sync_tmp/<syncId>`；`resetBoundStateSync` 时未完成的 `pendingSyncResult` / `pendingSyncInventory` 都会以失败完成，避免 UI 卡死在进度条。
8. 新文件同步接收后只进曲库与歌单，不保证自动加入本地扫描文件夹；本地扫描范围由设置里的文件夹决定。

- 歌单与曲库去重口径：桌面端 `PlaylistStore.applySynced` 与 `LibraryStore.mergeSynced` 除了按网络 `onlineId` / 本地 `key` 判重，还会用 `localOnlineSameSong`（标题归一化相同、时长差 ≤3 秒、歌手一致）把“本地一份 + 网络一份”视为同一首，保留本机已有条目（或先到条目），避免同步歌单后出现本地与网络重复。手动删除歌曲时 `PlaylistStore.removeKeys` 会同时清掉歌单里的本地与联网条目。
- 桌面设置页「媒体文件夹」下方新增「去除重复歌曲」（从安卓调试页移植）：`LibraryStore.findDuplicates` 本地之间用 `strictSameSong`（标题、歌手、时长差 ≤2 秒），本地与联网条目之间用 `conservativeSameSong`（标题相同、时长差 ≤3 秒、歌手一致）；确认后 `applyDedupe` 删除冗余本地文件、移除重复联网条目并清理歌单。
- 桌面歌单与媒体库关系对齐安卓：歌单里的歌曲必须存在于媒体库。加歌单前 `LibraryStore.ensureSongs` 先把歌曲加入媒体库（联网歌曲直接入库，本地歌曲要求文件存在）；媒体库删除、去重、重扫文件夹后调用 `PlaylistStore.retainSongs(library.songs)` 移除歌单里已不在媒体库的歌曲，并用媒体库中的最新歌曲对象刷新歌单条目；互联同步歌单时 `applySynced(imported, library.songs)` 也会把条目对齐到媒体库。

### 安卓发送端（已实现，按桌面接收端协议对齐）

- 代码位置：`app/src/main/java/com/rainw/saltui/data/Interconnect.kt` 的 `startSyncAll` / `runSyncAll` / `publishSync` / `inspectLocalUri` / `syncFileNameFor` / `isValidOnlineId` / `onlineEntryJson`；数据结构 `SyncFilePolicy`、`SyncProgress`、`OutgoingSyncFile`。
- 数据来源注入：`InterconnectManager` 新增 `syncPlaylistsProvider: (() -> List<Pair<Playlist, List<Song>>>)?` 与 `syncLibrarySongsProvider: (() -> List<Song>)?`；`App.kt` 拿到 `rememberPlaylistStore()` 后注入：
  - 歌单：`playlists.playlists` 每项用 `playlists.songsOf(playlist, library.songs)` 解析成 `(Playlist, List<Song>)`；
  - 曲库：`library.songs`（本地 + `onlineStore.songs`）。
- 绑定关系：`OnlineMatchStore.get(appContext, song.key)`；`LinkOnly` 没有缓存时调用 `OnlineMatcher.matchOne(song)` 并写回 `OnlineMatchStore.put`，失败计入 `skipped`。
- 条目格式与桌面一致：
  - 在线歌：`{kind:"online", onlineId, title, artist, album, durationMs, artworkUrl, remoteJson, addedAtMs, key}`；`onlineId` 需为 `<source>|<id>` 形式，否则跳过。桌面发送端同样带 `remoteJson/addedAtMs`；两端缺 `remoteJson` 时都会用 `synthesizeOnlineRaw` 生成最小插件条目，桌面接收端 `handleSyncEnd` 会存进歌曲，避免同步后在线歌曲无法解析播放地址。
  - `LinkOnly` / `LinkFirst` 已绑定本地歌转网络条目：`{kind:"online", onlineId, title, artist, album, durationMs, artworkUrl, remoteJson, addedAtMs, sourceKey}`（`remoteJson` 取绑定条目的 `rawJson`）。
  - `WithFiles` 以及 `LinkFirst` 中未绑定的本地歌：`{kind:"local", fileId, fileName, size, hash, sourceKey, title, artist, album, durationMs, formatInfo, addedAtMs}`。安卓没有桌面 `File` 字段，文件通过 `keyToLocalUri(song.uri.ifBlank { song.key })` 解析：`inspectLocalUri(uri)` 用 `ContentResolver.openAssetFileDescriptor` 取 `length`（无效时按实际读取字节数），同时用 `ContentResolver.openInputStream` 流式算 MD5，读取失败或空内容计入 `skipped`；`fileName` 优先 `OpenableColumns.DISPLAY_NAME` 查询，其次 `uri.lastPathSegment`，兜底清洗后的歌名 + `extensionForUri`。
  - 桌面接收端按 `kind/onlineId/fileId/hash/size/sourceKey/title/artist/album/durationMs/artworkUrl/remoteJson/formatInfo/addedAtMs/fileName` 解析，不依赖安卓内部字段；本地文件条目的标题/歌手等直接取条目字段，音频内嵌封面/歌词由接收后播放时从文件读取。
- 发送流程（与桌面逐字段对齐）：
  1. 检查 `boundPeer`、`activeSession`，已有发送任务运行时提示「正在同步中，请等待本次同步完成」；生成 `syncId = UUID.randomUUID()`；准备条目并按身份去重（在线 `online:<onlineId>`，本地 `local:<key>`，同曲多歌单只准备一次）。
  2. 有本地文件条目时发 `sync_query {syncId, hashes:[{hash,size}]}`，等待 `sync_inventory`（30 秒超时）；命中 hash 的条目标记 `existing=true` 并移除 `fileId`。
  3. 发 `sync_begin {syncId, policy, playlists, songs, skipped}`；逐个发 `sync_file_begin {syncId, fileId, size, name}`、按 64KB 分块发 `Chunk`（`transferId = fileId`，`Connection.sendFileChunk` 内部带 `writeLock`，不能与文件传输的 `transferSeq` 冲突）、`sync_file_end {syncId, fileId, size}`；最后发 `sync_end {syncId}` 并等待 `sync_result`（60 秒）。
  4. 每 256KB 刷新一次 `SyncProgress`（`publishSync` 通过 `onMain` 写 Compose state）；成功/失败/超时结果展示在进度弹窗并 `toast`。
- `handleActiveMessage` 已接：`sync_inventory` → 完成 `pendingSyncInventory`；`sync_result` → 完成 `pendingSyncResult`；`sync_abort` → 以 `ok=false, message="对方已取消同步"` 完成 `pendingSyncResult`。
- 断连清理：安卓 `resetBoundState` 与 `release` 会取消 `syncJob`、以失败完成 `pendingSyncInventory`/`pendingSyncResult`，`resetBoundState` 同时 `onMain { syncProgress = null }`，避免进度弹窗卡住；`finally` 里仅当仍是本次 deferred 时才清空 `pendingSyncResult`。
- 线程：`runSyncAll` 在 `ioScope`（`Dispatchers.IO`）执行，socket 写入和文件哈希/读取都不在主线程。
- 界面入口：`InterconnectPage.kt` 的 `BoundInterconnectView` 已删除两个置灰占位项与多余的「加入网易云一起听」，替换为「同步全部数据」入口（`sub` 显示同步状态/目标设备，`canSync = linkState == Connected && !isSyncing`）；点击弹出 `SyncChoiceDialog` 选择 `SyncFilePolicy.LinkOnly` / `LinkFirst` / `WithFiles`（默认 `LinkOnly`），同步中/完成展示 `SyncProgressDialog`（进度条、文件计数、当前文件名、成功/失败文案与「关闭」）。「同步全部数据」入口只在局域网连接时显示，远程中继绑定（`manager.isRemoteConnection`，即 `boundRemote`）时隐藏。
- 尚未实现接收端：安卓未实现 `handleSyncQuery/Begin/FileBegin/Chunk/FileEnd/End`，若以后要支持安卓 ↔ 安卓整库同步，需要把桌面接收端对应逻辑移植到安卓并接入 `PlaylistStore.applySynced`/`LibraryState.mergeSynced`。

## 页面入口约束（最近需求）

- 「加入网易云一起听」只保留在互联首页（安卓 `HomeInterconnectView` / 桌面 `HomeInterconnectView`）；安卓 `BoundInterconnectView` 的多余入口已删除，连接后/已绑定页不再显示。
- 桌面互联页「同步全部数据」入口在已绑定页（桌面无远程中继，始终为局域网）；安卓 `BoundInterconnectView` 的「同步全部数据」入口带策略选择弹窗 `SyncChoiceDialog` 与进度弹窗 `SyncProgressDialog`，远程连接时入口隐藏。
- 桌面多选操作栏 `SelectionBar` 已完成「匹配网络歌曲」（`onMatchOnline`/`matchOnlineEnabled`，图标 `Glyph.Link`），`LibraryPage`/`PlaylistDetailPage`/`HistoryPage` 均已接入 `App.kt` 的 `startAutoMatch`。

## 免密设备

- 桌面持久化在 `%APPDATA%\Mizu\interconnect.json` 的 `trustedDevices` 数组；安卓在 SharedPreferences `trusted_devices`，默认名「其他设备 / Android 设备」。
- 服务端收到 `pair_request` 时，若对方 `deviceId` 已在免密列表，跳过验证码与配对弹窗，直接回 `pair_result ok` 并建立会话（`addTrustedDevice` 会更新名称或移到列表末尾）。
- 普通配对弹窗的「此后无需输入配对码」对应临时状态 `trustIncomingPair`，不持久化；仅验证码正确且勾选时才把对方加入免密列表。弹窗取消、配对失败或连接重置时清空该临时状态与免密列表的当前勾选。
- 桌面端 `setIncomingTrust` 只在 `incomingPair != null` 时生效；远程配对不走免密检查（直接免码），两端 `Together`。
- 免密设备列表交互（两端一致）：每行右侧显示横三点（`Glyph.More`），点击弹出中央菜单（桌面 `CenterOptionDialog` / 安卓 `AppOptionDialog`），选项为「重命名」「设为我的设备 / 取消设为我的设备」「取消免密」，当前已是我的设备时高亮该项。桌面入口在互联首页与已绑定页的「免密设备」，安卓在互联页「免密设备」层级。
- 重命名：`TrustedDevice` 新增 `remark`（本地备注名，默认空，持久化字段 `remark`；安卓 `trusted_devices` 数组项同样含 `remark`）。`displayName = remark.ifBlank { name }`，列表、菜单标题、侧栏“我的设备”和 `myDevice.name` 都显示 `displayName`；`addTrustedDevice` 更新真实设备名时保留已有 `remark`，`renameTrustedDevice(deviceId, remark)` 只改本地备注并同步更新 `myDevice.name`，不通过网络发给对方。侧栏“我的设备”入口直接显示 `myDevice.name`，不加前缀。
- `removeTrustedDevice(deviceId)`：从 `trustedDevices` 移除并持久化；若移除的正是当前 `myDevice`，同时清空 `myDevice`、停掉网络监听，并向仍连接的对方发 `my_device_clear`。

### 我的设备（双向绑定）

- 数据：`MyDevice {deviceId, name, host, port}`，两端同一时间只允许一个。桌面持久化在 `interconnect.json` 的 `myDevice` 对象；安卓在 SharedPreferences `interconnect` 的 `my_device`（JSON 字符串）。
- 设为 / 取消：
  - `setMyDevice(device)`：写入 `myDevice` 并持久化、启动网络监听、toast「已设为我的设备」；**不关闭现有连接**。若当前连接的正是该设备则发 `my_device_set {deviceId, name}`（本机 id/名称）；若当前没有任何连接则立刻 `connectMyDeviceNow(auto = false)` 尝试一次；若连接的是别的设备则只记录状态，不打断当前连接。
  - `clearMyDevice()`：清空 `myDevice`、停网络监听、toast「已取消设为我的设备」；若当前连接的正是它则发 `my_device_clear {deviceId}`。
- 双向同步（`handleActiveMessage`，只在 `activeSession === conn` 时生效）：
  - `my_device_set {deviceId, name}`：把对方加入 `trustedDevices`；若本机 `myDevice == null` 或就是对方，则写入 `myDevice`（host/port 取当前 `boundPeer`，名称取消息里的 name）并启动网络监听。
  - `my_device_clear {deviceId}`：若本机 `myDevice.deviceId == deviceId` 则清空并停网络监听。
  - `attachSession` 建会话后：若 `boundPeer.deviceId == myDevice.deviceId`，更新 `myDevice` 的 host/port/name 并持久化，然后发送 `my_device_set`，保证双方状态一致。
- 智能触发（不常驻扫描，节省资源）：
  - 应用启动后延迟 1.5 秒 `connectMyDeviceNow(auto = true)`；
  - 应用回到前台 / 桌面窗口重新获得焦点（安卓 `Lifecycle.Event.ON_START`，桌面 `LaunchedEffect` + `windowGainedFocus`）调用 `onAppForeground()` → `connectMyDeviceNow(auto = true)`；
  - 网络变化监听 `startNetworkWatch()`：每 5 秒只比较 `localNetworkSignature()`（本机非 loopback IPv4 网卡 + IP 列表，不发任何网络包），签名变化才自动尝试连接；
  - 侧栏底部入口：绑定后显示设备名字（`Glyph.Devices`，不显示“我的设备”前缀），点击 `connectMyDeviceNow(auto = false)` 立即尝试；右侧 8dp 状态圆点：绿色 `isMyDeviceConnected`（与 myDevice 处于 Connected），黄色 `myDeviceConnecting`（正在短时扫描/连接），灰色为未连接；点击时若 `hasActiveOrConnectingLink` 为真（已有会话、正在配对/连接）则不弹任何提示，直接跳到互联页；
  - `connectMyDeviceNow`：已存在 `activeSession` / `outgoingPair` / `pairJob` 时直接返回（不打断现有连接）；**手动断开静默期**：`myDeviceAutoMutedUntil`（桌面 `interconnect.json` 字段 `myDeviceAutoMutedUntil`；安卓 SharedPreferences `interconnect` 的 `my_device_auto_muted_until`）未过期时所有 `auto = true` 触发直接返回，任意 `auto = false` 手动连接尝试会清零该时间戳并持久化；自动触发另有 8 秒节流 `lastMyDeviceAutoAttemptAt`；若 `boundPeer` 是陈旧绑定先 `clearStaleBindingIfDisconnected()`；随后 `discoverMyDevice(target, timeoutMs)` 短时发 UDP `discover`（广播 + 若记录过 `host` 则单播到该地址，2.5s/4s 超时），只接受 `deviceId == target.deviceId` 的 `offer`，找到后再 `requestPair(found, asMyDevice = true, silent = auto)`。手动触发无响应时 toast「未找到「名称」，请确认两台设备在同一局域网」；自动触发静默失败。
  - `unbind()`（互联页确认「断开连接」）：解除绑定并关闭连接的同时把 `myDeviceAutoMutedUntil` 设为 `now + 12h`（两端常量均为 `MY_DEVICE_AUTO_MUTE_MS`）并持久化；只有用户在 12 小时内主动点过一次手动连接（含 `connectMyDeviceNow(auto = false)`、`setMyDevice` 触发的立即连接）才提前解除静默。`clearMyDevice()` / 收到 `my_device_clear` 不设静默期。

## 数据文件与排查

- 桌面数据目录：`%APPDATA%\Mizu`
  - `interconnect.json`：`deviceId`（UUID，首次生成）、`boundPeer`、`mode`、`outputDeviceId`、`trustedDevices`、`myDevice`、`myDeviceAutoMutedUntil`（手动断开后 12 小时自动重连静默截止毫秒时间戳）；设备名取 `COMPUTERNAME` / hostname，兜底「Windows 设备」
  - `interconnect_cache/`：远程歌曲文件缓存（`index.json` 索引 + `<SHA-256(key)>.<ext>` 文件 + `.part` 临时文件）
  - `synced_files/`：整库同步收到的音频
  - `sync_tmp/`：同步中的临时分块（`<syncId>/<fileId>.part`），完成后清理
  - `online_matches.json`、`settings.json`、`library.json`、`playlists.json`
  - `online_audio/`：纯网络歌曲下载缓存 `<source>_<id>.<ext>`（旧版只有 `wy_<id>.mp3`）
  - `online_lyrics/`：在线歌词缓存 `<md5(song.key)>.lrc`
  - `art/`：远程封面缓存 `<md5(封面URL)>`
- 安卓数据：
  - SharedPreferences `interconnect`：
    - 绑定：`peer_id`、`peer_name`、`peer_host`、`peer_port`、`peer_is_client`、`peer_secret`、`mode`、`output_device`（`persistBinding` / `persistMode` / `clearBindingPrefs`）
    - 免密：`trusted_devices`（JSON 数组）
    - 我的设备：`my_device`（JSON 对象 `{deviceId, name, host, port}`，`loadMyDevice` / `saveMyDevice`）
    - 远程：`remote_relay_nodes`（用户自定义节点）、`peer_remote`、`remote_network_name`、`remote_network_secret`、`remote_host_ip`、`remote_server_port`、`remote_relay_nodes_cache`（绑定时的节点快照，`persistRemoteBinding` / `clearRemoteBindingPrefs`）
    - `device_id` 仅在 `Settings.Secure.ANDROID_ID` 为空时作为兜底；设备名由 `Build.MANUFACTURER` / `MODEL` 拼出，兜底「Android 设备」
  - `filesDir/interconnect_cache/`：同桌面结构（含 `index.json`）；`filesDir/interconnect_debug.log` 调试日志
  - `release()` 只在应用真正退出时调用：停服务端、取消所有 loop、停远程隧道 `stopNow`、清监听器；中途离开互联页只 `setDiscoverable(false)`，不会释放内存里的 `boundPeer`/会话。
- 安卓调试日志：`context.filesDir/interconnect_debug.log`（`InterconnectDebug`），记录文件请求失败、在线解析失败、MediaPlayer 错误及初始 `sync_state` 比较（`初始 sync_state 比较 rev=... local=... remote=... mode=... preferred=...`）等；桌面日志在 `%APPDATA%\Mizu\interconnect_debug.log`（含 `sync_state initial compare ...` / `sync_state apply ...` 等）。发现相关日志以 `discover` / `discovery` 开头，记录 `setDiscoverable`、responder 绑定/收到 `discover`/被 `boundPeer` 或自身过滤/发出 `offer`、搜索目标地址、单播探测发送数与失败数、收到的 `offer`，用于判断是广播被隔离、端口被占用还是被旧绑定拦下。常见判断：
  - `发送 file_request 失败: null` → 主线程写 socket，检查调用链是否切到 IO。
  - `startRemoteLocal 无法获取歌曲文件` → 缓存与临时传输都失败，结合上一行判断是断连还是对方拒绝/文件不存在。
  - `收到 file_request` 后没有 `serveFile 开始` → 对端 key 解析不到本地 URI 或远程绑定被拒绝（远程下 `serveFile 会直接回 file_error`）。
- 安卓真机验证前先构建安装；桌面端日志目前直接看启动控制台输出。
- 局域网双机联调、跨设备播放、远程连接和整库同步效果需真机实测，静态排查不要凭空推断。

## 听歌 / 互联统计（stats_sync）

- 两端实现：安卓 `app/.../data/ListenStats.kt`（`ListenStatsStore`），桌面 `desktop/.../data/ListenStats.kt`（同名），JSON 结构与合并规则完全一致。
- 存储位置：安卓 SharedPreferences `listen_stats` 的 `data` 键；桌面 `%APPDATA%\Mizu\listen_stats.json`。
- 格式：
  ```json
  {"origins":{"<deviceId>":{"plays":{"<歌曲统计键>":3},"listenMs":123456,"connects":2}}}
  ```
  - originId 固定使用互联 `deviceId`（安卓 `ANDROID_ID`，桌面 `interconnect.json` 里的 `deviceId`），每台设备只写自己的 origin。
  - 歌曲统计键：在线歌曲或已绑定在线来源（`OnlineMatchStore`）的本地歌曲用 `online:<onlineId>`，其余本地歌曲用本机 `song.key`。
  - 播放次数：歌曲实际播放到一半（`positionMs >= duration/2`）时记 1 次；单曲循环每轮重置后重新计；播放结束时若还没记过则兜底记 1 次。同一首歌在一次播放中只记 1 次。
  - 听歌时长 `listenMs` 累计实际播放时间（毫秒，界面 `formatListenHours` 按小时显示，保留 1 位小数）；只在真正 `isPlaying` 且本机是记录方时累计，暂停 / 切歌会 `flush`。
  - 互联次数 `connects`：每次成功建立连接只在**客户端一侧**（`attachSession(clientSide = true)`，包括局域网配对、免密“我的设备”、远程连接与重连）加 1，服务端侧不加，保证一次连接全局只 +1。
- 共享播放记录规则：`localStatsRecorder()`（两端 Interconnect 内）决定本机是否记录统计——
  - 无连接 / `Independent`：本机记录自己的播放与时长（两端各自记录，同步后累加）；
  - `Flow`：仅输出端（`outputDeviceId == 本机`）记录；
  - `Together`：仅 leader（`deviceId < peer.deviceId`）记录。
  非记录端不累计，避免流转 / 一起听时同一份播放重复记。
- 同步协议：`stats_sync {type:"stats_sync", origins:{...}}`。两端在 `attachSession` 成功后都会立即发送一次完整 `origins`；本地播放次数 / 连接次数变化和听歌时长每 5 秒落盘时，通过 `ListenStatsStore.onChange` 触发 `sendStatsAsync`（非紧急延迟 1.2 秒合并发送，连接会话失效则丢弃）。
- 合并规则：收到 `stats_sync` 时按 originId 维度合并，`plays` 逐 key 取 `max`，`listenMs`、`connects` 取 `max`。该合并幂等、可累加离线数据，重复同步 / 两端互发不会重复计数；`Independent` 下两端的 `listenMs` 是各自 origin 的 max 后求和，同样不会因为同步多记一份。
- 非媒体库歌曲清理：`prune(keepKeys)` 在媒体库或最近播放记录变化时调用（两端 App 的 `LaunchedEffect`）；`keepKeys` = 媒体库所有歌曲统计键 + 最近播放记录（安卓 `PlayHistoryStore.entries`、桌面 `history.entries`，最多 300 首）的统计键。媒体库歌曲永久保留，非媒体库歌曲只保留仍在最近播放里的，超出即从所有 origin 的 `plays` 中删除；空 origin 也会被移除。
- 排序：两端排序方式统一为 标题 A→Z / Z→A、歌手、专辑、时长（短→长）、添加日期（早→晚 / 晚→早）、播放次数（高→低 / 低→高）；播放次数排序按 `totalPlayCount(statKey(song))` 排序，统计 `revision` 变化会触发列表重排。桌面 `LibraryStore.Sort` 保留旧枚举名 `Title/Artist/Album/AddedAt` 以兼容旧设置。
- 互联消息为新增类型，旧版本会忽略 `stats_sync`，不影响原有连接流程。

## 互联状态 UI 提示（两端一致）

- 统一文案来源：互联管理器 `activeInterconnectHint`（桌面 / 安卓同名属性）。仅当 `connectedPeer != null`（`boundPeer != null && linkState == Connected`）且模式非 `Independent` 时非空：
  - `Together` → `与 <设备名> 一起听`
  - `Flow` 且 `outputDeviceId != deviceId` → `播放流转至 <设备名>`
  - `Flow` 且 `outputDeviceId == deviceId` → `正在当前设备上流转`
  - 设备名取 `connectedPeerDisplayName`：若连接对象是 `myDevice` 则优先用其本地备注名，否则用 `boundPeer.name`。
- 播放器标题栏（桌面 `PadPlayerScreen.kt` 的 `PlayerHeader`、安卓 `PlayerScreen.kt` 的 `PlayerHeader`）：打开播放页时（`PlayerOverlay` 挂载）抓取初始提示，歌手行位置叠加同字号/同行高/同颜色的提示文字并隐藏原歌手名 5 秒，随后 320ms 淡入淡出恢复原歌手名；提示显示期间点击歌手行触发 `onOpenInterconnect` 跳到互联页，恢复后点击仍进艺术家页。提示文字复用歌手行的 `lineHeight`/字号，避免字形切换导致行高跳动。
- 侧栏“我的设备”位置（桌面 `App.kt` 的 `Sidebar`、安卓 `SidebarScaffold.kt` 的 `SidebarPanel`）：显示条件为 `connectedPeer != null || myDevice != null`。已连接时优先显示已连接设备（`connectedPeerDisplayName`）并把圆点置为绿色；未连接时仍显示 `myDevice`（黄点连接中 / 灰点未连接）；其他设备只在已连接时替换该位置。
- 手动切歌侧栏动画：Player / PlayerController 新增 `manualTrackChangeTick`，仅在用户主动 `play` / `playFromQueue`（不同歌曲）、`next`、`previous` 时递增；自动播完 `nextInternal`、`applyRemoteCommand`、远端快照与一起听同步不递增。App 监听 tick 变化，已连接且模式非独立时按模式设置 `deviceFx` 5 秒后清空：
  - 空心文字区尺寸判定（两端一致）：侧栏底部 Column 不设右内边距（`end = 0`，其余文字各自留 22dp），设备行外层用 `BoxWithConstraints` 拿到“侧栏宽 - 左侧 22dp”的可用宽度，再用 `rememberTextMeasurer` 按 `SaltTheme.textStyles.sub` 量出设备名、`流转至`、`正在本机上流转` 的真实宽度。保留圆点的优先级：① 常规间距（流转至后 4dp、圆点前 8dp）放得下 → 右边距在 22dp..8dp 间按需收缩（`endPad = avail - need`，最少留 8dp），圆点右移；② 右边距压到 8dp 仍放不下 → 改紧凑间距（2dp / 4dp）并继续收缩右边距；③ 紧凑间距 + 8dp 最小边距也放不下 → 淡出圆点（右侧状态槽宽度变 0，右边距恢复 22dp）。圆点在合适时始终保留，不再无条件淡出。
  - `Flow` 且输出为对端：`FlowToPeer` —— 设备名左侧展开灰色“流转至”（`expandHorizontally` + 淡入），设备名随之右移；5 秒后收起恢复。按上面的规则决定圆点保留或淡出。
  - `Flow` 且输出为本机：`FlowLocal` —— 中间文字区淡出切换为“正在本机上流转”，设备图标与圆点保留在两侧（圆点同样按宽度判定保留/淡出）。
  - `Together`：`Together` —— 右侧同字形灰色“一起听中”展开淡入、圆点淡出；未激活的状态不参与布局测量，不再挤压设备名。
  - `Independent`：保持绿灯，不播动画。
  连接断开或切到独立模式时立即清空动画状态。
- 安卓竖屏列表顶栏（`SidebarScaffold.kt` 的 `TopBar`）：仅窄屏（`maxWidth < 600.dp`）且 `showSearch` 的列表页（媒体库、歌单详情、历史等），在搜索键左侧显示 `activeInterconnectHint`（12sp、`subText` 灰色、最大宽 160dp，内容区 148dp），进入页面 5 秒后淡出，手动切歌（`connectHintTick = manualTrackChangeTick` 变化）时也会重新显示 5 秒；点击跳转互联页（`App.kt` 的 `onConnectHintClick`）。完整文案量宽超过 148dp 时改用 `activeInterconnectHintCompact`（设备名替换为“其他设备”，且与前后文字不留空格：`与其他设备一起听` / `播放流转至其他设备`；`正在当前设备上流转` 无设备名保持不变），优先避免省略号。宽屏 / 平板 / 桌面不显示顶栏提示，只在侧栏“我的设备”位置体现。侧栏设备名仍允许省略号。


## 编辑歌词与歌词覆盖同步（lyrics_sync）

- 入口：歌曲操作菜单「编辑歌词」（原名「假名编辑」，现在对任意歌曲显示，不要求正在播放）。弹窗直接编辑 LRC 文本；汉字后可写 `<假名>` 标注读音，`FuriganaOverrides.toLrc` / `decode` 负责标记与解析，`Edit` 保存后 `FuriganaOverrides.save` 存一份带标记的覆盖，播放时 `PlayerController.useOverride` 永远优先使用这份覆盖（本地 / 在线歌曲一致）。
- 保存实现（`LyricsEditor.save`）：
  - 两端都先把带标记的文本存进 `FuriganaOverrides`（桌面 `furigana_overrides.json`，安卓 SharedPreferences `furigana_overrides`，每个 key 另存 `ts:<key>` 时间戳；桌面新格式值为 `{text, ts}`，读取兼容旧字符串值）。
  - 本地歌曲再把去掉假名标记的纯 LRC 尽量写回音频文件元数据：桌面 `LyricsEditor.writeMetadata` 用 jaudiotagger 写 `FieldKey.LYRICS`；安卓 `LyricsEditor.writeMetadata` 解析本地真实路径（`file://` 或 MediaStore `DATA` 列），用 `AudioTagWriter.apply` 重写 mp3/flac/m4a 标签并保留已有封面。文件不可写、格式不支持或写失败时不报错，仅保留 Mizu 内部覆盖。
  - 在线歌曲不写文件，只存内部覆盖，播放时优先使用。
- 互联同步：`lyrics_sync {type:"lyrics_sync", overrides:{<songKey>:{text:"带<假名>的LRC", ts:毫秒时间戳}}}`。
  - `FuriganaOverrides.onChange` 在本地 save/clear 后触发，互联管理器延迟 300ms 合并发送完整 `overrides`；`attachSession` 建立会话后也会立即发一份（和 `stats_sync` 一起）。
  - 收到后按 key 合并：仅当 `ts >= 本机该 key 的时间戳` 且内容不同才覆盖；不触发回发，避免循环。`FuriganaOverrides.version` 自增后 App 的 `LaunchedEffect` 刷新当前歌曲歌词。
  - 旧版本忽略未知类型 `lyrics_sync`，不影响连接。
- 互联设备名：桌面 `resolveDeviceName` 读注册表 `HKLM\SYSTEM\CurrentControlSet\Control\ComputerName\ActiveComputerName`（其次 `ComputerName`）的 `ComputerName`，失败再退回环境变量 / 主机名；安卓优先读 `Settings.Secure "bluetooth_name"`（系统 WLAN/蓝牙界面改过的设备名称），其次 `Settings.Global "device_name"`，最后才退回厂商 + `Build.MODEL`。两端 `deviceName` 在启动时解析一次，配对 / 发现 / 消息里的 `name` 均使用该值。
