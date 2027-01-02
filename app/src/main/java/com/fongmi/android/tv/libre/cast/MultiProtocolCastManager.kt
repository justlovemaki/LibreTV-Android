package com.fongmi.android.tv.libre.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.TimeUnit

enum class CastProtocol(val label: String) {
    DLNA("DLNA"),
    AIRPLAY("AirPlay"),
    KODI("Kodi"),
    LIBRETV("LibreTV"),
    CHROMECAST("Cast"),
}

data class CastDevice(
    val id: String,
    val friendlyName: String,
    val subtitle: String,
    val host: String,
    val port: Int,
    val protocol: CastProtocol,
    val avTransportControlUrl: String = "",
    val renderingControlUrl: String? = null,
    val pin: String = "",
)

data class CastUiState(
    val scanning: Boolean = false,
    val devices: List<CastDevice> = emptyList(),
    val connectedDevice: CastDevice? = null,
    val castingTitle: String = "",
    val castingUrl: String = "",
    val isPlaying: Boolean = false,
    val positionSec: Int = 0,
    val durationSec: Int = 0,
    val volume: Int = 50,
    val statusText: String = "",
    val error: String? = null,
)

/**
 * 多协议局域网投屏管理器（Strategy 模式，零重型第三方 SDK，API 21~35 全兼容）：
 * 1. DLNA / UPnP AVTransport（SSDP 组播发现 + SOAP 完整播放/进度/音量控制，兼容绝大多数国产电视、盒子与乐播）；
 * 2. AirPlay HTTP 协议（mDNS `_airplay._tcp.` 发现 + `/play` `/rate` `/scrub` `/stop` 控制，兼容 Apple TV/Mac/极米/乐播 AirPlay）；
 * 3. Kodi JSON-RPC 协议（mDNS `_xbmc-jsonrpc-h._tcp.` 发现 + JSON-RPC 推送播放/暂停/进度/音量）；
 * 4. LibreTV 局域网互投协议（mDNS `_libretv._tcp.` 发现或手动 IP，直推电视端 LibreTV-Android 播放 HLS/RTSP/RTMP/AC3/DTS）；
 * 5. Google Cast / Chromecast（mDNS `_googlecast._tcp.` 发现并引导系统无线投屏/外部转发）。
 */
class MultiProtocolCastManager(
    private val context: Context,
    baseOkHttpClient: OkHttpClient,
) {
    companion object {
        private const val TAG = "LibreTV-Cast"
        private const val SSDP_ADDRESS = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val AV_TRANSPORT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1"
        private const val RENDERING_CONTROL_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1"
        private val XML_MEDIA_TYPE = "text/xml; charset=utf-8".toMediaType()
        private val TEXT_MEDIA_TYPE = "text/parameters; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private val httpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var scanJob: Job? = null
    private var pollJob: Job? = null

    private val discoveredMap = LinkedHashMap<String, CastDevice>()
    private val manualDevices = LinkedHashMap<String, CastDevice>()

    private val _state = MutableStateFlow(CastUiState())
    val state: StateFlow<CastUiState> = _state.asStateFlow()

    fun startDiscovery() {
        scanJob?.cancel()
        scanJob = scope.launch {
            _state.update {
                it.copy(
                    scanning = true,
                    error = null,
                    statusText = "正在并行扫描 DLNA / AirPlay / Kodi / LibreTV / Cast 设备...",
                )
            }
            synchronized(discoveredMap) {
                discoveredMap.clear()
                discoveredMap.putAll(manualDevices)
                publishDeviceList()
            }

            val wifiMgr = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val multicastLock = runCatching {
                wifiMgr?.createMulticastLock("LibreTV-CastDiscovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()

            // 并行启动：1) SSDP DLNA 扫描  2) Android NsdManager 多协议 mDNS 扫描
            val nsdListeners = mutableListOf<Pair<NsdManager, NsdManager.DiscoveryListener>>()
            try {
                val nsdMgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
                if (nsdMgr != null) {
                    val mdnsTypes = listOf(
                        "_airplay._tcp." to CastProtocol.AIRPLAY,
                        "_xbmc-jsonrpc-h._tcp." to CastProtocol.KODI,
                        "_libretv._tcp." to CastProtocol.LIBRETV,
                        "_googlecast._tcp." to CastProtocol.CHROMECAST,
                    )
                    mdnsTypes.forEach { (svcType, proto) ->
                        val listener = createNsdDiscoveryListener(nsdMgr, proto)
                        runCatching {
                            nsdMgr.discoverServices(svcType, NsdManager.PROTOCOL_DNS_SD, listener)
                            nsdListeners.add(nsdMgr to listener)
                        }
                    }
                }

                // 执行两轮 SSDP DLNA 探测（约 3.2 秒，同时给 mDNS 足够窗口完成解析）
                runSsdpDiscovery()
                delay(500)

                val count = synchronized(discoveredMap) { discoveredMap.size }
                _state.update {
                    it.copy(
                        scanning = false,
                        statusText = if (count == 0) {
                            "未发现局域网投屏设备，可确认同一 Wi-Fi、使用下方「手动添加」或「系统无线投屏」"
                        } else {
                            "已发现 $count 台多协议投屏设备"
                        },
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Multi-protocol discovery error", t)
                _state.update { it.copy(scanning = false, error = "扫描出错：${t.message}") }
            } finally {
                nsdListeners.forEach { (mgr, listener) ->
                    runCatching { mgr.stopServiceDiscovery(listener) }
                }
                runCatching { if (multicastLock?.isHeld == true) multicastLock.release() }
            }
        }
    }

    /** 手动添加投屏接收端（解决部分路由器屏蔽组播/mDNS 导致搜不到的问题） */
    fun addManualDevice(protocol: CastProtocol, hostInput: String, portInput: String, nameInput: String, pinInput: String = ""): String {
        val host = hostInput.trim().removePrefix("http://").removePrefix("https://").substringBefore('/').substringBefore(':')
        if (host.isBlank()) return "请输入有效局域网 IP 地址"
        val defaultPort = when (protocol) {
            CastProtocol.AIRPLAY -> 7000
            CastProtocol.KODI -> 8080
            CastProtocol.LIBRETV -> 9978
            CastProtocol.DLNA -> 49152
            CastProtocol.CHROMECAST -> 8009
        }
        val port = portInput.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: defaultPort
        val id = "manual_${protocol.name}_${host}_$port"
        val dev = CastDevice(
            id = id,
            friendlyName = nameInput.trim().ifBlank { "${protocol.label} ($host)" },
            subtitle = "手动添加 · $host:$port",
            host = host,
            port = port,
            protocol = protocol,
            pin = pinInput.trim(),
        )
        synchronized(discoveredMap) {
            manualDevices[id] = dev
            discoveredMap[id] = dev
            publishDeviceList()
        }
        return "已添加 ${dev.friendlyName}"
    }

    fun castMedia(device: CastDevice, mediaUrl: String, title: String, isLive: Boolean) {
        if (mediaUrl.startsWith("file://", ignoreCase = true)) {
            _state.update { it.copy(error = "本地离线文件暂不支持直接局域网投屏，请使用「系统无线投屏」或外部播放器") }
            return
        }
        if (device.protocol == CastProtocol.CHROMECAST) {
            _state.update {
                it.copy(
                    error = null,
                    statusText = "${device.friendlyName} 为 Google Cast 设备，请点击下方「系统无线投屏」或「外部投屏」连接",
                )
            }
            return
        }

        scope.launch {
            _state.update {
                it.copy(
                    connectedDevice = device,
                    castingTitle = title,
                    castingUrl = mediaUrl,
                    error = null,
                    statusText = "正在通过 ${device.protocol.label} 推送到 ${device.friendlyName}...",
                )
            }

            val result = when (device.protocol) {
                CastProtocol.DLNA -> dlnaCast(device, mediaUrl, title, isLive)
                CastProtocol.AIRPLAY -> airplayCast(device, mediaUrl)
                CastProtocol.KODI -> kodiCast(device, mediaUrl)
                CastProtocol.LIBRETV -> libretvCast(device, mediaUrl, title)
                CastProtocol.CHROMECAST -> Result.failure(IllegalStateException("请使用系统无线投屏"))
            }

            result.onSuccess {
                _state.update {
                    it.copy(
                        isPlaying = true,
                        error = null,
                        statusText = "已通过 ${device.protocol.label} 投屏到 ${device.friendlyName}",
                    )
                }
                if (device.protocol == CastProtocol.DLNA || device.protocol == CastProtocol.AIRPLAY) {
                    startPositionPolling(device)
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        error = "${device.protocol.label} 投屏失败：${err.message}",
                        statusText = "投屏未成功",
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val dev = _state.value.connectedDevice ?: return
        val currentlyPlaying = _state.value.isPlaying
        scope.launch {
            val res = when (dev.protocol) {
                CastProtocol.DLNA -> if (currentlyPlaying) {
                    sendSoapAction(dev.avTransportControlUrl, AV_TRANSPORT_SERVICE, "Pause", """<u:Pause xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID></u:Pause>""")
                } else {
                    sendSoapAction(dev.avTransportControlUrl, AV_TRANSPORT_SERVICE, "Play", """<u:Play xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID><Speed>1</Speed></u:Play>""")
                }
                CastProtocol.AIRPLAY -> {
                    val rate = if (currentlyPlaying) "0" else "1"
                    simplePost("http://${dev.host}:${dev.port}/rate?value=$rate", "", TEXT_MEDIA_TYPE)
                }
                CastProtocol.KODI -> kodiRpc(dev, """{"jsonrpc":"2.0","id":1,"method":"Player.PlayPause","params":{"playerid":1}}""")
                else -> Result.success("")
            }
            if (res.isSuccess) {
                val next = !currentlyPlaying
                _state.update {
                    it.copy(
                        isPlaying = next,
                        statusText = if (next) "正在 ${dev.friendlyName} 播放" else "已在 ${dev.friendlyName} 暂停",
                    )
                }
            }
        }
    }

    fun seekRelative(deltaSec: Int) {
        val st = _state.value
        val dev = st.connectedDevice ?: return
        val maxDur = st.durationSec.takeIf { it > 0 } ?: Int.MAX_VALUE
        val target = (st.positionSec + deltaSec).coerceIn(0, maxDur)
        scope.launch {
            val res = when (dev.protocol) {
                CastProtocol.DLNA -> {
                    val formatted = String.format("%02d:%02d:%02d", target / 3600, (target % 3600) / 60, target % 60)
                    val body = """<u:Seek xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>$formatted</Target></u:Seek>"""
                    sendSoapAction(dev.avTransportControlUrl, AV_TRANSPORT_SERVICE, "Seek", body)
                }
                CastProtocol.AIRPLAY -> {
                    simplePost("http://${dev.host}:${dev.port}/scrub?position=$target", "", TEXT_MEDIA_TYPE)
                }
                CastProtocol.KODI -> {
                    val step = if (deltaSec >= 0) "smallforward" else "smallbackward"
                    kodiRpc(dev, """{"jsonrpc":"2.0","id":1,"method":"Player.Seek","params":{"playerid":1,"value":"$step"}}""")
                }
                else -> Result.success("")
            }
            if (res.isSuccess) {
                _state.update { it.copy(positionSec = target) }
            }
        }
    }

    fun adjustVolume(delta: Int) {
        val dev = _state.value.connectedDevice ?: return
        val nextVol = (_state.value.volume + delta).coerceIn(0, 100)
        scope.launch {
            val res = when (dev.protocol) {
                CastProtocol.DLNA -> {
                    val ctrlUrl = dev.renderingControlUrl ?: return@launch
                    val body = """<u:SetVolume xmlns:u="$RENDERING_CONTROL_SERVICE"><InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>$nextVol</DesiredVolume></u:SetVolume>"""
                    sendSoapAction(ctrlUrl, RENDERING_CONTROL_SERVICE, "SetVolume", body)
                }
                CastProtocol.KODI -> kodiRpc(dev, """{"jsonrpc":"2.0","id":1,"method":"Application.SetVolume","params":{"volume":$nextVol}}""")
                else -> Result.failure(UnsupportedOperationException())
            }
            if (res.isSuccess) {
                _state.update { it.copy(volume = nextVol) }
            }
        }
    }

    fun stopCasting() {
        val dev = _state.value.connectedDevice
        pollJob?.cancel()
        pollJob = null
        if (dev != null) {
            scope.launch {
                when (dev.protocol) {
                    CastProtocol.DLNA -> sendSoapAction(dev.avTransportControlUrl, AV_TRANSPORT_SERVICE, "Stop", """<u:Stop xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID></u:Stop>""")
                    CastProtocol.AIRPLAY -> simplePost("http://${dev.host}:${dev.port}/stop", "", TEXT_MEDIA_TYPE)
                    CastProtocol.KODI -> kodiRpc(dev, """{"jsonrpc":"2.0","id":1,"method":"Player.Stop","params":{"playerid":1}}""")
                    else -> Unit
                }
            }
        }
        _state.update {
            it.copy(
                connectedDevice = null,
                castingTitle = "",
                castingUrl = "",
                isPlaying = false,
                positionSec = 0,
                durationSec = 0,
                statusText = "已退出投屏",
                error = null,
            )
        }
    }

    // ==================== Protocol Implementations ====================

    private suspend fun dlnaCast(device: CastDevice, mediaUrl: String, title: String, isLive: Boolean): Result<String> {
        val didl = buildDidlLiteMetadata(title = title, url = mediaUrl, isLive = isLive)
        val setUriBody = """
            <u:SetAVTransportURI xmlns:u="$AV_TRANSPORT_SERVICE">
                <InstanceID>0</InstanceID>
                <CurrentURI>${escapeXml(mediaUrl)}</CurrentURI>
                <CurrentURIMetaData>${escapeXml(didl)}</CurrentURIMetaData>
            </u:SetAVTransportURI>
        """.trimIndent()
        val setRes = sendSoapAction(device.avTransportControlUrl, AV_TRANSPORT_SERVICE, "SetAVTransportURI", setUriBody)
        if (setRes.isFailure) return setRes
        delay(220)
        val playBody = """<u:Play xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID><Speed>1</Speed></u:Play>"""
        return sendSoapAction(device.avTransportControlUrl, AV_TRANSPORT_SERVICE, "Play", playBody)
    }

    private suspend fun airplayCast(device: CastDevice, mediaUrl: String): Result<String> {
        val payload = "Content-Location: $mediaUrl\nStart-Position: 0.0\n"
        return simplePost("http://${device.host}:${device.port}/play", payload, TEXT_MEDIA_TYPE)
    }

    private suspend fun kodiCast(device: CastDevice, mediaUrl: String): Result<String> {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", 1)
            put("method", "Player.Open")
            put("params", buildJsonObject {
                put("item", buildJsonObject {
                    put("file", mediaUrl)
                })
            })
        }.toString()
        return kodiRpc(device, body)
    }

    private suspend fun kodiRpc(device: CastDevice, jsonBody: String): Result<String> =
        simplePost("http://${device.host}:${device.port}/jsonrpc", jsonBody, JSON_MEDIA_TYPE)

    private suspend fun libretvCast(device: CastDevice, mediaUrl: String, title: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    put("input", mediaUrl)
                    put("title", title)
                }.toString()
                val rb = Request.Builder()
                    .url("http://${device.host}:${device.port}/api/push/play")
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                if (device.pin.isNotBlank()) rb.header("X-Config-Pin", device.pin)
                httpClient.newCall(rb.build()).execute().use { res ->
                    val txt = res.body?.string().orEmpty()
                    if (res.code == 401) error("目标设备开启了访问码，请手动添加时填写 4 位访问码")
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    txt
                }
            }
        }

    private suspend fun simplePost(url: String, body: String, mediaType: okhttp3.MediaType): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "MediaControl/1.0")
                    .post(body.toRequestBody(mediaType))
                    .build()
                httpClient.newCall(req).execute().use { res ->
                    val txt = res.body?.string().orEmpty()
                    if (!res.isSuccessful) error("HTTP ${res.code}")
                    txt
                }
            }
        }

    // ==================== Discovery (SSDP + mDNS) ====================

    private suspend fun runSsdpDiscovery() = withContext(Dispatchers.IO) {
        val seenLocs = LinkedHashSet<String>()
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                soTimeout = 650
                reuseAddress = true
            }
            val group = InetAddress.getByName(SSDP_ADDRESS)
            val targets = listOf(AV_TRANSPORT_SERVICE, "urn:schemas-upnp-org:device:MediaRenderer:1")
            repeat(2) { round ->
                for (st in targets) {
                    val payload = "M-SEARCH * HTTP/1.1\r\nHOST: $SSDP_ADDRESS:$SSDP_PORT\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $st\r\n\r\n"
                        .toByteArray(Charsets.UTF_8)
                    runCatching { socket.send(DatagramPacket(payload, payload.size, group, SSDP_PORT)) }
                }
                val deadline = System.currentTimeMillis() + (if (round == 0) 1_500L else 1_100L)
                val buf = ByteArray(4096)
                while (isActive && System.currentTimeMillis() < deadline) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        socket.receive(pkt)
                        val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val loc = extractSsdpHeader(raw, "location") ?: continue
                        if (seenLocs.add(loc)) {
                            scope.launch {
                                fetchDlnaDevice(loc)?.let { dev ->
                                    synchronized(discoveredMap) {
                                        discoveredMap[dev.id] = dev
                                        publishDeviceList()
                                    }
                                }
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // 等待本轮窗口结束
                    }
                }
            }
        } finally {
            runCatching { socket?.close() }
        }
    }

    @Suppress("DEPRECATION")
    private fun createNsdDiscoveryListener(
        nsdMgr: NsdManager,
        protocol: CastProtocol,
    ): NsdManager.DiscoveryListener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(regType: String?) = Unit
        override fun onDiscoveryStopped(serviceType: String?) = Unit
        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit
        override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit

        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            runCatching {
                nsdMgr.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(si: NsdServiceInfo?, errorCode: Int) = Unit
                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val host = resolved.host?.hostAddress ?: return
                        val port = resolved.port.takeIf { it > 0 } ?: return
                        val name = resolved.serviceName?.trim().orEmpty().ifBlank { "${protocol.label} ($host)" }
                        val id = "mdns_${protocol.name}_${host}_$port"
                        val dev = CastDevice(
                            id = id,
                            friendlyName = name,
                            subtitle = "${protocol.label} · $host:$port",
                            host = host,
                            port = port,
                            protocol = protocol,
                        )
                        synchronized(discoveredMap) {
                            discoveredMap[id] = dev
                            publishDeviceList()
                        }
                    }
                })
            }
        }
    }

    private fun publishDeviceList() {
        val list = discoveredMap.values.sortedWith(
            compareBy<CastDevice> { it.protocol.ordinal }.thenBy { it.friendlyName }
        )
        _state.update { it.copy(devices = list) }
    }

    private fun startPositionPolling(device: CastDevice) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && _state.value.connectedDevice?.id == device.id) {
                delay(2_500)
                when (device.protocol) {
                    CastProtocol.DLNA -> {
                        val posBody = """<u:GetPositionInfo xmlns:u="$AV_TRANSPORT_SERVICE"><InstanceID>0</InstanceID></u:GetPositionInfo>"""
                        sendSoapAction(device.avTransportControlUrl, AV_TRANSPORT_SERVICE, "GetPositionInfo", posBody)
                            .onSuccess { xml ->
                                val rel = parseXmlTag(xml, "RelTime")?.let { parseHmsToSec(it) }
                                val dur = parseXmlTag(xml, "TrackDuration")?.let { parseHmsToSec(it) }
                                if (rel != null || dur != null) {
                                    _state.update { it.copy(positionSec = rel ?: it.positionSec, durationSec = dur ?: it.durationSec) }
                                }
                            }
                    }
                    CastProtocol.AIRPLAY -> {
                        runCatching {
                            val req = Request.Builder().url("http://${device.host}:${device.port}/scrub").get().build()
                            httpClient.newCall(req).execute().use { res ->
                                if (res.isSuccessful) {
                                    val txt = res.body?.string().orEmpty()
                                    val dur = Regex("duration:\\s*([0-9.]+)").find(txt)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toInt()
                                    val pos = Regex("position:\\s*([0-9.]+)").find(txt)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toInt()
                                    if (dur != null || pos != null) {
                                        _state.update { it.copy(positionSec = pos ?: it.positionSec, durationSec = dur ?: it.durationSec) }
                                    }
                                }
                            }
                        }
                    }
                    else -> break
                }
            }
        }
    }

    private suspend fun fetchDlnaDevice(locationUrl: String): CastDevice? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(locationUrl).get().build()
            httpClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching null
                val xml = res.body?.string().orEmpty()
                if (!xml.contains("AVTransport", ignoreCase = true)) return@runCatching null
                val friendlyName = parseXmlTag(xml, "friendlyName")?.takeIf { it.isNotBlank() } ?: "DLNA 电视设备"
                val manufacturer = parseXmlTag(xml, "manufacturer").orEmpty()
                val udn = parseXmlTag(xml, "UDN")?.takeIf { it.isNotBlank() } ?: locationUrl
                val avCtrlRel = findServiceControlUrl(xml, "AVTransport") ?: return@runCatching null
                val renderCtrlRel = findServiceControlUrl(xml, "RenderingControl")
                val baseUri = URI(locationUrl)
                val host = baseUri.host.orEmpty()
                val port = if (baseUri.port > 0) baseUri.port else 80
                CastDevice(
                    id = "dlna_$udn",
                    friendlyName = friendlyName,
                    subtitle = listOf(manufacturer, host).filter { it.isNotBlank() }.joinToString(" · "),
                    host = host,
                    port = port,
                    protocol = CastProtocol.DLNA,
                    avTransportControlUrl = resolveUrl(baseUri, avCtrlRel),
                    renderingControlUrl = renderCtrlRel?.let { resolveUrl(baseUri, it) },
                )
            }
        }.getOrNull()
    }

    private suspend fun sendSoapAction(
        controlUrl: String,
        serviceType: String,
        action: String,
        innerBody: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val envelope = """<?xml version="1.0" encoding="utf-8"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/"><s:Body>$innerBody</s:Body></s:Envelope>"""
            val req = Request.Builder()
                .url(controlUrl)
                .header("SOAPACTION", "\"$serviceType#$action\"")
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .post(envelope.toRequestBody(XML_MEDIA_TYPE))
                .build()
            httpClient.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                if (!res.isSuccessful) error("HTTP ${res.code}")
                text
            }
        }
    }

    private fun extractSsdpHeader(raw: String, name: String): String? =
        Regex("(?im)^$name\\s*:\\s*(.+)$").find(raw)?.groupValues?.getOrNull(1)?.trim()

    private fun parseXmlTag(xml: String, tag: String): String? =
        Regex("<(?:[a-zA-Z0-9_-]+:)?$tag[^>]*>([^<]*)</(?:[a-zA-Z0-9_-]+:)?$tag>", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.getOrNull(1)?.trim()

    private fun findServiceControlUrl(xml: String, keyword: String): String? {
        val serviceRegex = Regex("<service>(.*?)</service>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        for (m in serviceRegex.findAll(xml)) {
            val block = m.groupValues[1]
            if (block.contains(keyword, ignoreCase = true)) {
                val ctrl = parseXmlTag(block, "controlURL")
                if (!ctrl.isNullOrBlank()) return ctrl
            }
        }
        return null
    }

    private fun resolveUrl(base: URI, relative: String): String =
        if (relative.startsWith("http://", true) || relative.startsWith("https://", true)) relative
        else runCatching { base.resolve(relative).toString() }.getOrDefault(relative)

    private fun parseHmsToSec(text: String): Int? {
        val parts = text.substringBefore('.').split(':')
        if (parts.size != 3) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts[2].toIntOrNull() ?: return null
        return h * 3600 + m * 60 + s
    }

    private fun buildDidlLiteMetadata(title: String, url: String, isLive: Boolean): String {
        val mime = when {
            url.contains(".m3u8", true) -> "application/vnd.apple.mpegurl"
            url.contains(".mp4", true) -> "video/mp4"
            url.contains(".mkv", true) -> "video/x-matroska"
            url.contains(".flv", true) -> "video/x-flv"
            else -> "video/*"
        }
        val upnpClass = if (isLive) "object.item.videoItem.videoBroadcast" else "object.item.videoItem.movie"
        return """<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/"><item id="0" parentID="-1" restricted="1"><dc:title>${escapeXml(title)}</dc:title><upnp:class>$upnpClass</upnp:class><res protocolInfo="http-get:*:$mime:*">${escapeXml(url)}</res></item></DIDL-Lite>"""
    }

    private fun escapeXml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
