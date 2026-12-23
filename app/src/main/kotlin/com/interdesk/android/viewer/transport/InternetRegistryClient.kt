package com.interdesk.android.viewer.transport

import android.os.Build
import android.os.SystemClock
import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.InternetAuthResult
import com.interdesk.protocol.InternetDirectoryEntry
import com.interdesk.protocol.InternetFrame
import com.interdesk.protocol.InternetMessageType
import com.interdesk.protocol.InternetRegistryProtocol
import com.interdesk.protocol.P2pDatagramProtocol
import com.interdesk.protocol.P2pEndpointAddress
import com.interdesk.protocol.P2pPacketType
import com.interdesk.protocol.P2pParsedPacket
import com.interdesk.protocol.P2pRendezvousResult
import com.interdesk.protocol.RelayAddressFamily
import com.interdesk.protocol.RelayLeaseResult
import com.interdesk.protocol.RelayPurpose
import com.interdesk.protocol.RelayRole
import com.interdesk.protocol.SecureReplayWindow
import com.interdesk.rustcore.InterDeskCore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed class WanRegistryConnectionState {
    data object Disabled : WanRegistryConnectionState()
    data object Unconfigured : WanRegistryConnectionState()
    data object Connecting : WanRegistryConnectionState()
    data class Online(val publicId: String) : WanRegistryConnectionState()
    data class Failed(val message: String) : WanRegistryConnectionState()

    val isOnline: Boolean get() = this is Online

    val statusLabel: String
        get() = when (this) {
            Disabled -> "未开启"
            Unconfigured -> "待配置"
            Connecting -> "连接中"
            is Online -> "已在线"
            is Failed -> "连接异常"
        }
}

/**
 * Live client for self-hosted `IntraDesk.Server` TCP 39720 (`ITN1`) Registry, Online Device Directory,
 * Desktop Wallpaper sync, `39711` Relay lease acquisition, and `IDP1` P2P rendezvous/hole-punching.
 */
class InternetRegistryClient(
    private val preferences: AppPreferences,
    private val trustStore: TrustStore,
    private val wallpaperStore: DeviceWallpaperStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<WanRegistryConnectionState>(WanRegistryConnectionState.Disabled)
    val state: StateFlow<WanRegistryConnectionState> = _state.asStateFlow()

    private val _onlineDevices = MutableStateFlow<List<InternetDirectoryEntry>>(emptyList())
    val onlineDevices: StateFlow<List<InternetDirectoryEntry>> = _onlineDevices.asStateFlow()

    private val _supportsP2pVideoInput = MutableStateFlow(false)
    val supportsP2pVideoInput: StateFlow<Boolean> = _supportsP2pVideoInput.asStateFlow()

    @Volatile private var activeConnection: PinnedTlsByteConnection? = null
    @Volatile private var supportsDeviceDirectory: Boolean = false
    @Volatile private var supportsDeviceMetadata: Boolean = false
    @Volatile private var supportsDeviceWallpaper: Boolean = false
    @Volatile private var currentAssignedPublicId: String = ""
    @Volatile private var lastFrameReceivedMs: Long = 0L

    private var runnerJob: Job? = null
    private var heartbeatJob: Job? = null
    private var directoryJob: Job? = null
    private val pendingRelayRequests = ConcurrentHashMap<UUID, CompletableDeferred<RelayLeaseResult>>()
    private val pendingP2pRequests = ConcurrentHashMap<UUID, CompletableDeferred<P2pRendezvousResult>>()
    private val lastWallpaperQueryMs = ConcurrentHashMap<String, Long>()
    private val backoffSec = longArrayOf(1, 2, 4, 8, 15)

    fun reconnectUsingCurrentPreferences() {
        val settings = preferences.current.internetSettings
        val regKey = trustStore.loadInternetRegistrationKey()
        stop()

        if (trustStore.loadCloudAccountSession() == null) {
            _state.value = WanRegistryConnectionState.Disabled
            _onlineDevices.value = emptyList()
            return
        }
        if (!settings.enabled) {
            _state.value = WanRegistryConnectionState.Disabled
            _onlineDevices.value = emptyList()
            return
        }
        if (!settings.isConfigured) {
            _state.value = WanRegistryConnectionState.Unconfigured
            _onlineDevices.value = emptyList()
            return
        }
        if (!settings.isFingerprintValid) {
            _state.value = WanRegistryConnectionState.Failed("请填写 64 位服务器证书 SHA-256 指纹。")
            _onlineDevices.value = emptyList()
            return
        }

        _state.value = WanRegistryConnectionState.Connecting
        runnerJob = scope.launch {
            runLifecycleLoop(settings, regKey)
        }
    }

    fun stop() {
        runnerJob?.cancel()
        runnerJob = null
        cleanupActiveTransport()
    }

    fun onForegroundResume() {
        if (trustStore.loadCloudAccountSession() == null) {
            stop()
            _state.value = WanRegistryConnectionState.Disabled
            _onlineDevices.value = emptyList()
            return
        }
        val settings = preferences.current.internetSettings
        if (!settings.enabled || !settings.isConfigured || !settings.isFingerprintValid) return
        if (runnerJob == null || !runnerJob!!.isActive) {
            reconnectUsingCurrentPreferences()
            return
        }
        val conn = activeConnection ?: return
        val age = SystemClock.elapsedRealtime() - lastFrameReceivedMs
        if (age > 15_000L) {
            forceRecycleConnection()
        } else {
            scope.launch {
                runCatching {
                    val hb = InternetFrame(
                        InternetMessageType.HEARTBEAT,
                        UUID.randomUUID(),
                        InternetRegistryProtocol.encodeHeartbeat()
                    )
                    conn.send(InternetRegistryProtocol.encodeFrame(hb))
                    if (supportsDeviceDirectory) requestDirectory(conn)
                }.onFailure { forceRecycleConnection() }
            }
        }
    }

    fun forceRecycleConnection() {
        val conn = activeConnection
        activeConnection = null
        if (conn != null) {
            _state.value = WanRegistryConnectionState.Connecting
            conn.close()
        } else {
            val s = preferences.current.internetSettings
            if (s.enabled && s.isConfigured && s.isFingerprintValid && (runnerJob == null || !runnerJob!!.isActive)) {
                reconnectUsingCurrentPreferences()
            }
        }
    }

    /**
     * Immediately breaks any half-open TCP 39720 socket and resets backoff when Android
     * switches networks or local IP addresses (e.g. Wi-Fi <-> 5G), avoiding the 25-45s zombie window.
     */
    fun onNetworkChanged() {
        if (trustStore.loadCloudAccountSession() == null) return
        val s = preferences.current.internetSettings
        if (!s.enabled || !s.isConfigured || !s.isFingerprintValid) return
        reconnectUsingCurrentPreferences()
    }

    fun refreshDirectoryNow() {
        val conn = activeConnection ?: return
        if (!_state.value.isOnline || !supportsDeviceDirectory) return
        lastWallpaperQueryMs.clear()
        scope.launch { requestDirectory(conn) }
    }

    suspend fun ensureHealthyOnline(timeoutMs: Long = 6_000L): Boolean {
        if (trustStore.loadCloudAccountSession() == null) return false
        val s = preferences.current.internetSettings
        if (!s.enabled || !s.isConfigured || !s.isFingerprintValid) return false
        if (_state.value.isOnline && activeConnection != null) {
            if (SystemClock.elapsedRealtime() - lastFrameReceivedMs > 25_000L) {
                forceRecycleConnection()
            } else {
                return true
            }
        } else if (runnerJob == null || !runnerJob!!.isActive) {
            reconnectUsingCurrentPreferences()
        }
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (_state.value.isOnline && activeConnection != null) return true
            delay(120)
        }
        return _state.value.isOnline && activeConnection != null
    }

    suspend fun acquireRelayLease(
        targetIdentifier: String,
        purpose: RelayPurpose,
        timeoutMs: Long = 10_000L
    ): RelayLeaseResult {
        if (trustStore.loadCloudAccountSession() == null) {
            throw InterDeskProtocolException.InvalidPayload("请先登录云端账号后再使用外网连接。")
        }
        var conn = activeConnection ?: run {
            if (!ensureHealthyOnline(6_000L)) {
                throw InterDeskProtocolException.InvalidPayload("外网服务未在线，请在云账号页同步状态。")
            }
            activeConnection ?: throw InterDeskProtocolException.InvalidPayload("外网信令通道不可用。")
        }
        val payload = InternetRegistryProtocol.encodeRelayRequest(
            targetDeviceId = targetIdentifier,
            purpose = purpose,
            addressFamily = RelayAddressFamily.UNSPECIFIED
        )
        val reqId = UUID.randomUUID()
        val deferred = CompletableDeferred<RelayLeaseResult>()
        pendingRelayRequests[reqId] = deferred
        return try {
            val frameData = InternetRegistryProtocol.encodeFrame(
                InternetFrame(InternetMessageType.RELAY_REQUEST, reqId, payload)
            )
            try {
                conn.send(frameData)
            } catch (_: Exception) {
                // Socket may be half-open right after an IP/network change; recycle and retry once.
                forceRecycleConnection()
                if (!ensureHealthyOnline(6_000L)) {
                    throw InterDeskProtocolException.InvalidPayload("网络切换后外网重连超时，请重试。")
                }
                conn = activeConnection ?: throw InterDeskProtocolException.InvalidPayload("外网信令通道不可用。")
                conn.send(frameData)
            }
            try {
                withTimeout(timeoutMs) { deferred.await() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                // Parity with Windows: if RPC times out and no frame was heard for >15s,
                // tear down the half-open zombie TCP 39720 socket immediately.
                if (SystemClock.elapsedRealtime() - lastFrameReceivedMs > 15_000L) {
                    forceRecycleConnection()
                }
                throw e
            }
        } finally {
            pendingRelayRequests.remove(reqId)
        }
    }

    suspend fun openRelayTunnel(
        targetIdentifier: String,
        purpose: RelayPurpose,
        timeoutMs: Long = 10_000L
    ): RelayLoopbackTunnel {
        val maxAttempts = if (purpose == RelayPurpose.CONTROL) 2 else 1
        var lastError: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                return openRelayTunnelOnce(targetIdentifier, purpose, timeoutMs)
            } catch (e: kotlinx.coroutines.CancellationException) {
                if (e is kotlinx.coroutines.TimeoutCancellationException && attempt < maxAttempts) {
                    lastError = InterDeskProtocolException.InvalidPayload("外网中继建连超时，正在重试…")
                    delay(350L)
                    ensureHealthyOnline(4_000L)
                    continue
                }
                throw e
            } catch (e: Exception) {
                lastError = e
                val nonRetryable = e is InterDeskProtocolException.CertificateInvalid ||
                    isTerminalRelayRejection(e.message)
                if (attempt >= maxAttempts || nonRetryable) throw e
                delay(350L)
                ensureHealthyOnline(4_000L)
            }
        }
        throw lastError ?: InterDeskProtocolException.InvalidPayload("外网中继隧道建立失败。")
    }

    private fun isTerminalRelayRejection(message: String?): Boolean {
        val m = message?.lowercase().orEmpty()
        if (m.isEmpty()) return false
        return m.contains("请先登录") || m.contains("离线") || m.contains("offline") ||
            m.contains("不存在") || m.contains("not found") || m.contains("指纹")
    }

    private suspend fun openRelayTunnelOnce(
        targetIdentifier: String,
        purpose: RelayPurpose,
        timeoutMs: Long
    ): RelayLoopbackTunnel {
        val settings = preferences.current.internetSettings
        val lease = acquireRelayLease(targetIdentifier, purpose, timeoutMs)
        if (!lease.success) {
            throw InterDeskProtocolException.InvalidPayload(
                lease.message.ifEmpty { "外网中继申请失败，目标设备可能已离线。" }
            )
        }
        val relayHost = lease.relayHost.trim().ifEmpty { settings.trimmedHost }
        val relayPort = if (lease.relayPort in 1..65535) lease.relayPort else settings.relayPort

        val outer = PinnedTlsByteConnection.connect(
            host = relayHost,
            port = relayPort,
            expectedServerFingerprintHex = settings.normalizedFingerprint,
            addressFamily = InternetAddressFamilyMode.PREFER_IPV6,
            timeoutMs = minOf(timeoutMs.toInt(), 6_000)
        )
        return try {
            outer.setReadTimeout(minOf(timeoutMs.toInt(), 4_500))
            val attach = InternetRegistryProtocol.encodeRelayAttach(
                leaseIdRaw = lease.leaseIdRaw,
                role = RelayRole.CONTROLLER,
                purpose = purpose,
                token = lease.controllerToken
            )
            outer.send(attach)
            val attachResult = InternetRegistryProtocol.readRelayAttachResult(outer)
            outer.setReadTimeout(0)
            if (!attachResult.accepted) {
                throw InterDeskProtocolException.InvalidPayload(
                    attachResult.message.ifEmpty { "中继服务器拒绝配对。" }
                )
            }
            val meta = InternetRegistryProtocol.resolvePreferredRelayEndpointMetadata(
                fallbackLeaseMessage = lease.message,
                preferredAttachMessage = attachResult.message
            )
            RelayLoopbackTunnel.wrap(
                outer = outer,
                expectedTargetDeviceId = lease.targetDeviceId,
                observedLocalPublicAddress = meta?.observedLocalAddress,
                observedPeerPublicAddress = meta?.observedPeerAddress
            )
        } catch (e: Exception) {
            outer.close()
            throw e
        }
    }

    suspend fun acquireP2pRendezvous(
        targetIdentifier: String,
        addressFamily: RelayAddressFamily = RelayAddressFamily.IPV4,
        timeoutMs: Long = 4_000L
    ): P2pRendezvousResult {
        val conn = activeConnection
            ?: throw InterDeskProtocolException.InvalidPayload("当前外网信令连接未在线。")
        if (!_supportsP2pVideoInput.value) {
            throw InterDeskProtocolException.InvalidPayload("当前服务器未启用 P2P 会合能力。")
        }
        val payload = InternetRegistryProtocol.encodeP2pRendezvousRequest(targetIdentifier, addressFamily)
        val reqId = UUID.randomUUID()
        val deferred = CompletableDeferred<P2pRendezvousResult>()
        pendingP2pRequests[reqId] = deferred
        return try {
            val frameData = InternetRegistryProtocol.encodeFrame(
                InternetFrame(InternetMessageType.P2P_RENDEZVOUS_REQUEST, reqId, payload)
            )
            conn.send(frameData)
            try {
                withTimeout(timeoutMs) { deferred.await() }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                if (SystemClock.elapsedRealtime() - lastFrameReceivedMs > 15_000L) {
                    forceRecycleConnection()
                }
                throw e
            }
        } finally {
            pendingP2pRequests.remove(reqId)
        }
    }

    private suspend fun runLifecycleLoop(settings: InternetServiceSettings, registrationKey: String) {
        var attempt = 0
        while (scope.isActive) {
            try {
                _state.value = WanRegistryConnectionState.Connecting
                connectAndRunSession(settings, registrationKey)
                attempt = 0
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = WanRegistryConnectionState.Failed(e.message ?: "外网信令连接失败")
                cleanupActiveTransport()
            }
            val delaySec = backoffSec[minOf(attempt, backoffSec.lastIndex)]
            attempt++
            delay(delaySec * 1_000L)
        }
    }

    private suspend fun connectAndRunSession(settings: InternetServiceSettings, registrationKey: String) {
        val identity = trustStore.localDeviceIdentityCertificate()
        val conn = PinnedTlsByteConnection.connect(
            host = settings.trimmedHost,
            port = settings.registryPort,
            expectedServerFingerprintHex = settings.normalizedFingerprint,
            addressFamily = InternetAddressFamilyMode.PREFER_IPV6
        )
        activeConnection = conn

        val challengeFrame = InternetRegistryProtocol.readFrame(conn)
        if (challengeFrame.messageType != InternetMessageType.SERVER_CHALLENGE) {
            throw InterDeskProtocolException.InvalidPayload("外网服务器未返回有效认证挑战。")
        }
        val nonce = InternetRegistryProtocol.decodeServerChallenge(challengeFrame.payload)
        val transcript = InternetRegistryProtocol.createAuthTranscript(nonce, identity.deviceId, identity.fingerprint)
        val signature = InternetRegistryProtocol.signAuthTranscript(identity.privateKeyRaw, transcript)

        val trimmedKey = registrationKey.trim()
        val isRegistration = trimmedKey.isNotEmpty()
        val authPayload = InternetRegistryProtocol.encodeDeviceAuth(
            deviceId = identity.deviceId,
            deviceName = Build.MODEL.ifBlank { "Android" },
            certificateDer = identity.certificateDer,
            signature = signature,
            registrationKey = if (isRegistration) trimmedKey else ""
        )
        val authFrame = InternetFrame(
            messageType = if (isRegistration) InternetMessageType.REGISTER_DEVICE else InternetMessageType.AUTHENTICATE_DEVICE,
            requestId = challengeFrame.requestId,
            payload = authPayload
        )
        conn.send(InternetRegistryProtocol.encodeFrame(authFrame))

        val resultFrame = InternetRegistryProtocol.readFrame(conn)
        if (resultFrame.messageType == InternetMessageType.ERROR) {
            throw InterDeskProtocolException.InvalidPayload(InternetRegistryProtocol.decodeError(resultFrame.payload))
        }
        if (resultFrame.messageType != InternetMessageType.AUTHENTICATION_RESULT) {
            throw InterDeskProtocolException.InvalidPayload("外网服务器认证响应类型无效。")
        }
        val authResult: InternetAuthResult = InternetRegistryProtocol.decodeAuthenticationResult(resultFrame.payload)
        if (!authResult.success) {
            throw InterDeskProtocolException.InvalidPayload(authResult.message.ifEmpty { "外网服务器拒绝设备认证。" })
        }

        supportsDeviceDirectory = authResult.supportsDeviceDirectory
        supportsDeviceMetadata = authResult.supportsDeviceMetadata
        supportsDeviceWallpaper = authResult.supportsDeviceWallpaper
        _supportsP2pVideoInput.value = authResult.supportsP2pVideoInput
        currentAssignedPublicId = authResult.publicId
        lastFrameReceivedMs = SystemClock.elapsedRealtime()
        _state.value = WanRegistryConnectionState.Online(authResult.publicId)

        if (authResult.publicId.isNotEmpty() && preferences.current.internetSettings.assignedPublicId != authResult.publicId) {
            preferences.update { it.copy(internetSettings = it.internetSettings.copy(assignedPublicId = authResult.publicId)) }
        }

        var declaredCaps: UInt = InternetRegistryProtocol.CAPABILITY_AUDIO_TCP_RELAY
        if (authResult.supportsRelayAddressFamily) declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_RELAY_ADDRESS_FAMILY
        if (authResult.supportsRelayEndpointReport) declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_RELAY_ENDPOINT_REPORT
        if (authResult.supportsP2pVideoInput) declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_P2P_VIDEO_INPUT
        if (authResult.supportsDeviceMetadata) declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_DEVICE_METADATA
        if (authResult.supportsDeviceWallpaper) declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_DEVICE_WALLPAPER
        if (preferences.current.rustQuicEnabled && InterDeskCore.isFfiAvailable) {
            declaredCaps = declaredCaps or InternetRegistryProtocol.CAPABILITY_QUIC_TRANSPORT_V1
        }
        if (declaredCaps != 0u) {
            val capFrame = InternetFrame(
                InternetMessageType.CLIENT_CAPABILITIES,
                UUID.randomUUID(),
                InternetRegistryProtocol.encodeClientCapabilities(declaredCaps)
            )
            conn.send(InternetRegistryProtocol.encodeFrame(capFrame))
        }
        if (authResult.supportsDeviceMetadata) {
            val metaFrame = InternetFrame(
                InternetMessageType.DEVICE_METADATA,
                UUID.randomUUID(),
                InternetRegistryProtocol.encodeDeviceMetadata("Android")
            )
            conn.send(InternetRegistryProtocol.encodeFrame(metaFrame))
        }

        startBackgroundLoops(conn)
        if (authResult.supportsDeviceDirectory) {
            requestDirectory(conn)
        }

        while (scope.isActive) {
            val frame = InternetRegistryProtocol.readFrame(conn)
            lastFrameReceivedMs = SystemClock.elapsedRealtime()
            when (frame.messageType) {
                InternetMessageType.DEVICE_DIRECTORY_RESULT -> {
                    val entries = runCatching {
                        InternetRegistryProtocol.decodeDeviceDirectoryResult(frame.payload, supportsDeviceMetadata)
                    }.getOrNull() ?: continue
                    val filtered = entries.filter { currentAssignedPublicId.isEmpty() || it.publicId != currentAssignedPublicId }
                    _onlineDevices.value = filtered
                    if (supportsDeviceWallpaper) {
                        scope.launch { syncWallpapers(filtered, conn) }
                    }
                }
                InternetMessageType.DEVICE_WALLPAPER_RESULT -> {
                    val wp = runCatching {
                        InternetRegistryProtocol.decodeDeviceWallpaperResult(frame.payload)
                    }.getOrNull() ?: continue
                    if (wp.publicId.isNotEmpty()) {
                        if (wp.hasWallpaper && !wp.notModified && wp.imageData.isNotEmpty()) {
                            wallpaperStore.saveWallpaper(wp.publicId, wp.wallpaperHash, wp.imageData)
                        } else if (!wp.hasWallpaper) {
                            wallpaperStore.clearWallpaper(wp.publicId)
                        }
                    }
                }
                InternetMessageType.RELAY_LEASE_RESULT -> {
                    pendingRelayRequests.remove(frame.requestId)?.let { deferred ->
                        runCatching { InternetRegistryProtocol.decodeRelayLeaseResult(frame.payload) }
                            .onSuccess { deferred.complete(it) }
                            .onFailure { deferred.completeExceptionally(it) }
                    }
                }
                InternetMessageType.P2P_RENDEZVOUS_RESULT -> {
                    pendingP2pRequests.remove(frame.requestId)?.let { deferred ->
                        runCatching { InternetRegistryProtocol.decodeP2pRendezvousResult(frame.payload) }
                            .onSuccess { deferred.complete(it) }
                            .onFailure { deferred.completeExceptionally(it) }
                    }
                }
                InternetMessageType.ERROR -> {
                    val err = InterDeskProtocolException.InvalidPayload(InternetRegistryProtocol.decodeError(frame.payload))
                    pendingRelayRequests.remove(frame.requestId)?.completeExceptionally(err)
                    pendingP2pRequests.remove(frame.requestId)?.completeExceptionally(err)
                }
                else -> Unit
            }
        }
    }

    private fun startBackgroundLoops(conn: PinnedTlsByteConnection) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(15_000L)
                if (SystemClock.elapsedRealtime() - lastFrameReceivedMs > 35_000L) {
                    conn.close()
                    break
                }
                runCatching {
                    val hb = InternetFrame(
                        InternetMessageType.HEARTBEAT,
                        UUID.randomUUID(),
                        InternetRegistryProtocol.encodeHeartbeat()
                    )
                    conn.send(InternetRegistryProtocol.encodeFrame(hb))
                }.onFailure {
                    conn.close()
                    break
                }
            }
        }

        directoryJob?.cancel()
        if (supportsDeviceDirectory) {
            directoryJob = scope.launch {
                while (isActive) {
                    delay(10_000L)
                    requestDirectory(conn)
                }
            }
        }
    }

    private suspend fun requestDirectory(conn: PinnedTlsByteConnection) {
        runCatching {
            val req = InternetFrame(InternetMessageType.DEVICE_DIRECTORY_REQUEST, UUID.randomUUID())
            conn.send(InternetRegistryProtocol.encodeFrame(req))
        }
    }

    private suspend fun syncWallpapers(devices: List<InternetDirectoryEntry>, conn: PinnedTlsByteConnection) {
        val now = SystemClock.elapsedRealtime()
        for (entry in devices) {
            val last = lastWallpaperQueryMs[entry.publicId] ?: 0L
            if (now - last < 60_000L) continue
            lastWallpaperQueryMs[entry.publicId] = now
            val knownHash = wallpaperStore.cachedHash(entry.publicId)
            runCatching {
                val payload = InternetRegistryProtocol.encodeDeviceWallpaperRequest(entry.publicId, knownHash)
                val frame = InternetFrame(InternetMessageType.DEVICE_WALLPAPER_REQUEST, UUID.randomUUID(), payload)
                conn.send(InternetRegistryProtocol.encodeFrame(frame))
            }
        }
    }

    private fun cleanupActiveTransport() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        directoryJob?.cancel()
        directoryJob = null
        activeConnection?.close()
        activeConnection = null
        val err = InterDeskProtocolException.UnexpectedEof()
        pendingRelayRequests.values.forEach { it.completeExceptionally(err) }
        pendingRelayRequests.clear()
        pendingP2pRequests.values.forEach { it.completeExceptionally(err) }
        pendingP2pRequests.clear()
    }
}

/**
 * Direct UDP P2P hole-punching & authenticated `IDP1` packet transport over a single `DatagramSocket`.
 */
class P2pDirectUdpClient private constructor(
    private val socket: DatagramSocket,
    val leaseIdRaw: ByteArray,
    val peerPathKey: ByteArray,
    @Volatile var peerAddress: InetSocketAddress,
    initialSequence: Long,
    val initialRttMs: Int
) : AutoCloseable {
    private val seqGen = AtomicLong(initialSequence)
    private val replayWindow = SecureReplayWindow()
    private val closed = AtomicBoolean(false)

    val peerEndpointDisplay: String
        get() = "${peerAddress.address.hostAddress}:${peerAddress.port}"

    fun sendPacket(type: P2pPacketType, payload: ByteArray): Boolean {
        if (closed.get()) return false
        return runCatching {
            val pkt = P2pDatagramProtocol.createAuthenticatedPacket(
                key = peerPathKey,
                packetType = type,
                leaseIdRaw = leaseIdRaw,
                role = RelayRole.CONTROLLER,
                sequence = seqGen.incrementAndGet().toULong(),
                payload = payload
            )
            socket.send(DatagramPacket(pkt, pkt.size, peerAddress))
            true
        }.getOrDefault(false)
    }

    fun receivePacket(timeoutMs: Int = 50): P2pParsedPacket? {
        if (closed.get()) return null
        val buf = ByteArray(2048)
        val dp = DatagramPacket(buf, buf.size)
        return try {
            socket.soTimeout = timeoutMs
            socket.receive(dp)
            val data = buf.copyOfRange(0, dp.length)
            val parsed = P2pDatagramProtocol.authenticatePacket(data, peerPathKey) ?: return null
            if (!parsed.leaseIdRaw.contentEquals(leaseIdRaw)) return null
            if (!replayWindow.tryAccept(parsed.sequence)) return null
            val sender = dp.socketAddress as? InetSocketAddress
            if (sender != null && sender != peerAddress) {
                peerAddress = sender
            }
            parsed
        } catch (_: SocketTimeoutException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { sendPacket(P2pPacketType.CLOSE, ByteArray(0)) }
        runCatching { socket.close() }
    }

    companion object {
        suspend fun connectAndPunch(
            registry: InternetRegistryClient,
            targetIdentifier: String,
            settings: InternetServiceSettings,
            timeoutMs: Long = 3_500L
        ): P2pDirectUdpClient = withContext(Dispatchers.IO) {
            val families = listOf(RelayAddressFamily.IPV6, RelayAddressFamily.IPV4)
            var lastError: Throwable = InterDeskProtocolException.InvalidPayload("P2P 打洞超时")
            for (family in families) {
                try {
                    return@withContext attemptFamily(registry, targetIdentifier, settings, family, timeoutMs)
                } catch (e: Exception) {
                    lastError = e
                }
            }
            throw lastError
        }

        private suspend fun attemptFamily(
            registry: InternetRegistryClient,
            targetIdentifier: String,
            settings: InternetServiceSettings,
            family: RelayAddressFamily,
            timeoutMs: Long
        ): P2pDirectUdpClient {
            val lease = registry.acquireP2pRendezvous(targetIdentifier, family, timeoutMs = 3_000L)
            if (!lease.success) {
                throw InterDeskProtocolException.InvalidPayload(lease.message.ifEmpty { "P2P 会合失败" })
            }
            val host = lease.rendezvousHost.trim().ifEmpty { settings.trimmedHost }
            val port = if (lease.rendezvousPort in 1..65535) lease.rendezvousPort else settings.relayPort
            val allAddrs = InetAddress.getAllByName(host)
            val serverIp = when (family) {
                RelayAddressFamily.IPV6 -> allAddrs.firstOrNull { it is Inet6Address }
                    ?: throw InterDeskProtocolException.InvalidPayload("服务器未解析到 IPv6 地址")
                else -> allAddrs.firstOrNull { it is Inet4Address } ?: allAddrs.first()
            }
            val serverAddr = InetSocketAddress(serverIp, port)

            val attachKey = P2pDatagramProtocol.deriveAttachKey(lease.controllerToken, lease.leaseIdRaw, RelayRole.CONTROLLER)
            val peerKey = P2pDatagramProtocol.derivePeerPathKey(lease.rendezvousSecret, lease.leaseIdRaw)

            val sock = DatagramSocket()
            sock.soTimeout = 120
            var seq = 0L
            val random = SecureRandom()
            val attachNonce = ByteArray(16).also { random.nextBytes(it) }
            val attachPayload = P2pDatagramProtocol.encodeAttachPayload(attachNonce)

            try {
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                var peerAddr: InetSocketAddress? = null
                val challengeToken = ByteArray(16).also { random.nextBytes(it) }
                var challengeSentAt = 0L
                val buf = ByteArray(2048)

                while (SystemClock.elapsedRealtime() < deadline) {
                    if (peerAddr == null) {
                        val attachPkt = P2pDatagramProtocol.createAuthenticatedPacket(
                            key = attachKey,
                            packetType = P2pPacketType.ATTACH,
                            leaseIdRaw = lease.leaseIdRaw,
                            role = RelayRole.CONTROLLER,
                            sequence = (++seq).toULong(),
                            payload = attachPayload
                        )
                        sock.send(DatagramPacket(attachPkt, attachPkt.size, serverAddr))
                    } else {
                        if (challengeSentAt == 0L) challengeSentAt = SystemClock.elapsedRealtime()
                        val chPkt = P2pDatagramProtocol.createAuthenticatedPacket(
                            key = peerKey,
                            packetType = P2pPacketType.PATH_CHALLENGE,
                            leaseIdRaw = lease.leaseIdRaw,
                            role = RelayRole.CONTROLLER,
                            sequence = (++seq).toULong(),
                            payload = challengeToken
                        )
                        sock.send(DatagramPacket(chPkt, chPkt.size, peerAddr))
                    }

                    val dp = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(dp)
                        val data = buf.copyOfRange(0, dp.length)
                        val fromServer = P2pDatagramProtocol.authenticatePacket(data, attachKey)
                        if (fromServer != null && fromServer.packetType == P2pPacketType.ATTACH_ACK) {
                            val cand = P2pDatagramProtocol.decodeCandidatePayload(fromServer.payload)
                            cand.peerEndpoint?.let { ep: P2pEndpointAddress ->
                                peerAddr = InetSocketAddress(InetAddress.getByAddress(ep.addressBytes), ep.port.toInt())
                            }
                            continue
                        }
                        val fromPeer = P2pDatagramProtocol.authenticatePacket(data, peerKey)
                        if (fromPeer != null && fromPeer.leaseIdRaw.contentEquals(lease.leaseIdRaw)) {
                            val sender = dp.socketAddress as InetSocketAddress
                            if (fromPeer.packetType == P2pPacketType.PATH_CHALLENGE) {
                                val resp = P2pDatagramProtocol.createAuthenticatedPacket(
                                    key = peerKey,
                                    packetType = P2pPacketType.PATH_RESPONSE,
                                    leaseIdRaw = lease.leaseIdRaw,
                                    role = RelayRole.CONTROLLER,
                                    sequence = (++seq).toULong(),
                                    payload = fromPeer.payload
                                )
                                sock.send(DatagramPacket(resp, resp.size, sender))
                                peerAddr = sender
                            } else if (fromPeer.packetType == P2pPacketType.PATH_RESPONSE &&
                                fromPeer.payload.contentEquals(challengeToken)
                            ) {
                                val rtt = maxOf(1, (SystemClock.elapsedRealtime() - challengeSentAt).toInt())
                                return P2pDirectUdpClient(sock, lease.leaseIdRaw, peerKey, sender, seq, rtt)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // retry punch burst
                    }
                }
                throw InterDeskProtocolException.InvalidPayload("P2P UDP 打洞超时")
            } catch (e: Exception) {
                runCatching { sock.close() }
                throw e
            }
        }
    }
}
