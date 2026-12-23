package com.interdesk.android.viewer.transport

import android.content.Context
import android.net.wifi.WifiManager
import com.interdesk.protocol.LanDiscoveryProtocol
import com.interdesk.protocol.NetworkAdapterKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

data class DiscoveredLanDevice(
    val deviceName: String,
    val osVersionTag: String,
    val deviceId: String,
    val address: String,
    val adapterKind: NetworkAdapterKind,
    val lastSeenEpochMs: Long = System.currentTimeMillis()
) {
    val id: String get() = if (deviceId.isEmpty()) address else deviceId.lowercase()
}

/**
 * Passive UDP 50000 broadcast listener (with WifiManager MulticastLock) +
 * active concurrent TCP 50002 reachability prober for saved LAN hosts.
 */
class LanDiscoveryMonitor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _devices = MutableStateFlow<List<DiscoveredLanDevice>>(emptyList())
    val devices: StateFlow<List<DiscoveredLanDevice>> = _devices.asStateFlow()

    private val _reachableSavedHostIds = MutableStateFlow<Set<String>>(emptySet())
    val reachableSavedHostIds: StateFlow<Set<String>> = _reachableSavedHostIds.asStateFlow()

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _statusNote = MutableStateFlow("")
    val statusNote: StateFlow<String> = _statusNote.asStateFlow()

    private var socket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var listenJob: Job? = null
    private var pruneJob: Job? = null
    private var probeJob: Job? = null
    private val deviceMapLock = Any()
    private val discoveredMap = LinkedHashMap<String, DiscoveredLanDevice>()

    fun restart() {
        stop()
        start()
    }

    /**
     * Called when Android switches active network or local IP (e.g. Wi-Fi <-> 5G / router change):
     * clears stale broadcasts from the previous LAN, rebinds UDP 50000, and re-probes saved LAN hosts.
     */
    fun onNetworkChanged(savedHosts: List<SavedHostEntry>) {
        synchronized(deviceMapLock) {
            discoveredMap.clear()
            _devices.value = emptyList()
        }
        _reachableSavedHostIds.value = emptySet()
        restart()
        probeSavedLanHosts(savedHosts)
    }

    /**
     * Immediately deprioritizes/evicts a LAN IP that just failed to dial so reconnect and
     * device selection do not keep hitting a stale address during the 12s prune window.
     */
    fun markAddressFailed(address: String) {
        val norm = address.trim().removePrefix("[").removeSuffix("]")
        if (norm.isEmpty()) return
        synchronized(deviceMapLock) {
            val iter = discoveredMap.entries.iterator()
            var changed = false
            while (iter.hasNext()) {
                val curAddr = iter.next().value.address.trim().removePrefix("[").removeSuffix("]")
                if (curAddr.equals(norm, ignoreCase = true)) {
                    iter.remove()
                    changed = true
                }
            }
            if (changed) {
                _devices.value = discoveredMap.values.sortedBy { it.deviceName.lowercase() }
            }
        }
        val currentReachable = _reachableSavedHostIds.value
        val filtered = currentReachable.filterNot { id ->
            id.equals(norm, ignoreCase = true) ||
                id.startsWith("$norm:", ignoreCase = true) ||
                id.startsWith("[$norm]:", ignoreCase = true)
        }.toSet()
        if (filtered.size != currentReachable.size) {
            _reachableSavedHostIds.value = filtered
        }
    }

    fun start() {
        if (_isListening.value) return
        listenJob = scope.launch {
            val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = runCatching {
                wifiManager?.createMulticastLock("InterDeskLanDiscovery")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }.getOrNull()
            multicastLock = lock

            val sock = try {
                DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 1_500
                    bind(InetSocketAddress(LanDiscoveryProtocol.DISCOVERY_PORT))
                }
            } catch (_: Exception) {
                _statusNote.value = "UDP 50000 监听未启用（已使用主动在线探测）"
                releaseMulticastLock()
                return@launch
            }
            socket = sock
            _isListening.value = true
            _statusNote.value = "正在监听局域网 UDP 50000"

            val buffer = ByteArray(2048)
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                while (isActive && !sock.isClosed) {
                    try {
                        packet.length = buffer.size
                        sock.receive(packet)
                        val text = String(packet.data, packet.offset, packet.length, StandardCharsets.UTF_8)
                        val ad = LanDiscoveryProtocol.parse(text) ?: continue
                        if (ad.adapterKind == NetworkAdapterKind.VIRTUAL) continue
                        val ip = packet.address?.hostAddress ?: continue
                        recordDevice(
                            DiscoveredLanDevice(
                                deviceName = ad.deviceName,
                                osVersionTag = ad.osVersionTag,
                                deviceId = ad.deviceId,
                                address = ip,
                                adapterKind = ad.adapterKind,
                                lastSeenEpochMs = System.currentTimeMillis()
                            )
                        )
                    } catch (_: SocketTimeoutException) {
                        // periodic loop tick
                    }
                }
            } catch (_: Exception) {
                // Socket closed cleanly
            } finally {
                _isListening.value = false
                runCatching { sock.close() }
                releaseMulticastLock()
            }
        }

        pruneJob?.cancel()
        pruneJob = scope.launch {
            while (isActive) {
                delay(4_000)
                pruneStaleDevices()
            }
        }
    }

    fun stop() {
        pruneJob?.cancel()
        pruneJob = null
        probeJob?.cancel()
        probeJob = null
        listenJob?.cancel()
        listenJob = null
        runCatching { socket?.close() }
        socket = null
        releaseMulticastLock()
        _isListening.value = false
    }

    fun probeSavedLanHosts(hosts: List<SavedHostEntry>) {
        val candidates = hosts.filter { it.host.trim().isNotEmpty() }
        if (candidates.isEmpty()) {
            _reachableSavedHostIds.value = emptySet()
            return
        }
        probeJob?.cancel()
        probeJob = scope.launch {
            val online = coroutineScope {
                candidates.map { entry ->
                    async(Dispatchers.IO) {
                        val reachable = probeTcpPort(entry.host.trim(), entry.port, timeoutMs = 1500)
                        if (reachable) entry.id else null
                    }
                }.awaitAll().filterNotNull().toSet()
            }
            _reachableSavedHostIds.value = online
        }
    }

    private fun probeTcpPort(host: String, port: Int, timeoutMs: Int): Boolean =
        runCatching {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                true
            }
        }.getOrDefault(false)

    private fun recordDevice(device: DiscoveredLanDevice) {
        synchronized(deviceMapLock) {
            discoveredMap[device.id] = device
            _devices.value = discoveredMap.values.sortedBy { it.deviceName.lowercase() }
        }
    }

    private fun pruneStaleDevices() {
        val cutoff = System.currentTimeMillis() - 12_000L
        synchronized(deviceMapLock) {
            val iter = discoveredMap.entries.iterator()
            var changed = false
            while (iter.hasNext()) {
                if (iter.next().value.lastSeenEpochMs < cutoff) {
                    iter.remove()
                    changed = true
                }
            }
            if (changed) {
                _devices.value = discoveredMap.values.sortedBy { it.deviceName.lowercase() }
            }
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }
}
