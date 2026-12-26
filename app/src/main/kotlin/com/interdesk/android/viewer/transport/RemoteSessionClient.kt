package com.interdesk.android.viewer.transport

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import com.interdesk.android.viewer.media.RemoteCursorDecoder
import com.interdesk.android.viewer.media.RemoteCursorVisual
import com.interdesk.android.viewer.media.SystemAudioPlayer
import com.interdesk.android.viewer.media.VideoDecoderController
import com.interdesk.android.viewer.media.VoiceUplinkClient
import com.interdesk.protocol.ClipboardFrame
import com.interdesk.protocol.ClipboardMessageType
import com.interdesk.protocol.ClipboardProtocol
import com.interdesk.protocol.ControlCommandEncoder
import com.interdesk.protocol.ControlServerEvent
import com.interdesk.protocol.ControlServerEventParser
import com.interdesk.protocol.DotNetTime
import com.interdesk.protocol.ExtendedMouseWheelPolicy
import com.interdesk.protocol.GamepadCapabilityFlags
import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.LaunchRemoteAppRequest
import com.interdesk.protocol.P2pPacketType
import com.interdesk.protocol.RelayPurpose
import com.interdesk.protocol.RemoteAppEntry
import com.interdesk.protocol.RemoteCursorPacket
import com.interdesk.protocol.RemoteDeviceCertificateIdentity
import com.interdesk.protocol.RemoteDisplayDpiScaleState
import com.interdesk.protocol.RemoteDisplaySwitchMode
import com.interdesk.protocol.RemoteMonitorDescriptor
import com.interdesk.protocol.RemoteNativeCursorPacket
import com.interdesk.protocol.RustQuicChannelProtocol
import com.interdesk.protocol.SecureAuthenticationFailure
import com.interdesk.protocol.SecureChannelPurpose
import com.interdesk.protocol.SecureControlProtocol
import com.interdesk.protocol.SecureSessionMaterial
import com.interdesk.protocol.SecureUdpPacketType
import com.interdesk.protocol.SecureUdpSessionCrypto
import com.interdesk.protocol.SystemAudioProtocol
import com.interdesk.protocol.TcpVideoV1Frame
import com.interdesk.protocol.UdpVideoFrameAssembler
import com.interdesk.protocol.VideoCodecFlag
import com.interdesk.protocol.VideoDecoderMode
import com.interdesk.protocol.VoiceUplinkTargetMode
import com.interdesk.protocol.WindowsVirtualKey
import com.interdesk.rustcore.ChannelKind
import com.interdesk.rustcore.InterDeskCore
import com.interdesk.rustcore.RustCoreRuntime
import com.interdesk.rustcore.RustMediaReceiver
import com.interdesk.rustcore.RustQuicSession
import com.interdesk.rustcore.RustRouteCoordinator
import com.interdesk.rustcore.TransportPathKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class SessionRouteBadge(
    val shortLabel: String,
    val compactLabel: String,
    val detailLabel: String
) {
    LAN_QUIC("局域网·QUIC", "QUIC", "局域网直连 · QUIC"),
    LAN_UDP("局域网·UDP", "局域网", "局域网直连 · UDP"),
    LAN_TCP("局域网·TCP", "局域网", "局域网直连 · TCP"),
    WAN_P2P_PROBING("外网·打洞中", "打洞中", "外网 P2P 打洞中"),
    WAN_P2P_QUIC("P2P·QUIC", "P2P·QUIC", "外网 P2P · QUIC"),
    WAN_P2P("外网·P2P", "P2P", "外网 P2P 直连 · UDP"),
    WAN_RELAY("外网·中继", "中继", "外网中继 · TCP 39711")
}

sealed class SessionPhase {
    data object Idle : SessionPhase()
    data class Connecting(val status: String) : SessionPhase()
    data object Connected : SessionPhase()
    data class Disconnected(val reason: String? = null) : SessionPhase()
}

sealed class RemoteSessionTarget {
    data class Lan(
        val host: String,
        val port: Int = 50002,
        val fallbackDeviceId: String = "",
        val fallbackPublicId: String = "",
        val fallbackDisplayName: String = ""
    ) : RemoteSessionTarget()
    data class WanRelay(val publicId: String, val displayName: String = "") : RemoteSessionTarget()

    val hostKey: String
        get() = when (this) {
            is Lan -> "$host:$port"
            is WanRelay -> "wan:$publicId"
        }

    val displayAddress: String
        get() = when (this) {
            is Lan -> if (port == 50002) host else "$host:$port"
            is WanRelay -> InternetServiceSettings.formatPublicId(publicId)
        }

    val isWanRelay: Boolean get() = this is WanRelay
}

data class PendingPasswordPrompt(
    val targetLabel: String,
    val deviceName: String,
    val errorMessage: String? = null
)

data class PendingTrustPrompt(
    val deviceName: String,
    val targetLabel: String,
    val expectedFingerprint: String,
    val actualFingerprint: String
)

data class RemoteSessionUiState(
    val phase: SessionPhase = SessionPhase.Idle,
    val targetDeviceName: String = "",
    val targetOsInfo: String = "",
    val isWanRelaySession: Boolean = false,
    val routeBadge: SessionRouteBadge = SessionRouteBadge.LAN_UDP,
    val routeDetail: String = "",
    val peerDisplayAddress: String = "",
    val canvasWidth: Int = 1920,
    val canvasHeight: Int = 1080,
    val activeCodecName: String = "等待视频流",
    val currentFps: Int = 0,
    val bandwidthMbps: Double = 0.0,
    val totalTrafficBytes: Long = 0L,
    val latencyMs: Int? = null,
    val monitors: List<RemoteMonitorDescriptor> = emptyList(),
    val activeMonitorSelection: Int = 0,
    val activeDecoderMode: VideoDecoderMode = VideoDecoderMode.H264_HARDWARE,
    val activeQualityPreset: VideoQualityPreset = VideoQualityPreset.AUTO,
    val activeTargetFps: Int = 60,
    val activeTransportMode: VideoTransportMode = VideoTransportMode.SECURE_UDP,
    val localInputBlocked: Boolean = false,
    val remoteDisplayControlSupported: Boolean = false,
    val clipboardConnected: Boolean = false,
    val lastRemoteClipboardText: String = "",
    val hostSupportsSystemAudio: Boolean = false,
    val remoteAudioEnabled: Boolean = false,
    val remoteAudioConnected: Boolean = false,
    val hostSupportsUnicodeText: Boolean = false,
    val hostSupportsPrivacyScreen: Boolean = false,
    val privacyScreenEnabled: Boolean = false,
    val remoteRefreshRateHz: Int? = null,
    val remoteDpiScaleState: RemoteDisplayDpiScaleState? = null,
    val rustQuicActive: Boolean = false,
    val rustMediaFecActive: Boolean = false,
    val isVoiceUplinkActive: Boolean = false,
    val voiceUplinkMuted: Boolean = false,
    val voiceUplinkLevel: Float = 0f,
    val voiceUplinkTargetMode: VoiceUplinkTargetMode = VoiceUplinkTargetMode.AUTO_PREFER_VIRTUAL_MIC,
    val voiceUplinkStatusText: String = "",
    val hostSupportsGamepad: Boolean = false,
    val isSingleCursorModeActive: Boolean = false,
    val remoteCursorEmbeddedInVideo: Boolean? = null,
    val remoteCursorVisual: RemoteCursorVisual = RemoteCursorVisual.DEFAULT_ARROW,
    val isHostUpdating: Boolean = false,
    val pendingPasswordPrompt: PendingPasswordPrompt? = null,
    val pendingTrustPrompt: PendingTrustPrompt? = null,
    val toastMessage: String? = null
) {
    val isMacHost: Boolean get() = targetOsInfo.trim().lowercase().startsWith("macos")

    val formattedTotalTraffic: String
        get() {
            val b = totalTrafficBytes.toDouble()
            return when {
                b < 1024 -> "$totalTrafficBytes B"
                b < 1024 * 1024 -> String.format("%.1f KB", b / 1024.0)
                b < 1024 * 1024 * 1024 -> String.format("%.2f MB", b / (1024.0 * 1024.0))
                else -> String.format("%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            }
        }
}

/**
 * Full-featured Android remote desktop session coordinator:
 * - LAN direct (TCP 50002 TLS + UDP 50001 IDU1/Rust-FEC + LAN UDP 50003 QUIC + TCP 50001 fallback)
 * - WAN (39720 Registry -> 39711 IRL1 Relay + Inner TLS + UDP 39711 P2P IDP1 + Rust-FEC + IDUQ QUIC)
 * - 0ms single-pointer cursor, Unicode text direct input (cmd 188/189), privacy screen, multi-monitor,
 *   resolution/refresh/DPI, bidirectional clipboard (TCP 50004), File Transfer V2 (TCP 50003),
 *   Port Forward (TCP 50004 cmd 33), bidirectional Opus audio (TCP 50006), Gamepad passthrough.
 */
class RemoteSessionClient(
    private val context: Context,
    private val preferences: AppPreferences,
    private val trustStore: TrustStore,
    private val wanRegistry: InternetRegistryClient
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _uiState = MutableStateFlow(RemoteSessionUiState())
    val uiState: StateFlow<RemoteSessionUiState> = _uiState.asStateFlow()

    val videoDecoder = VideoDecoderController()
    val fileTransferClient = RemoteFileTransferClient(appContext)
    val portForwardManager = PortForwardClientManager(trustStore)
    val gamepadManager = AndroidGamepadManager(appContext)
    private val audioPlayer = SystemAudioPlayer()

    @Volatile private var controlConn: TlsFramedConnection? = null
    @Volatile private var videoTcpConn: TlsFramedConnection? = null
    @Volatile private var videoUdpSocket: DatagramSocket? = null
    @Volatile private var activeP2pClient: P2pDirectUdpClient? = null
    @Volatile private var clipboardConn: TlsFramedConnection? = null
    @Volatile private var audioConn: TlsFramedConnection? = null
    @Volatile private var voiceUplinkClient: VoiceUplinkClient? = null
    @Volatile private var rustRuntime: RustCoreRuntime? = null
    @Volatile private var rustQuicSession: RustQuicSession? = null
    @Volatile private var rustRouteCoordinator: RustRouteCoordinator? = null

    private var controlJob: Job? = null
    private var pingJob: Job? = null
    private var videoJob: Job? = null
    private var quicUpgradeJob: Job? = null
    private var clipboardJob: Job? = null
    private var audioJob: Job? = null
    private var toastJob: Job? = null
    private var foregroundProbeJob: Job? = null
    private var autoReconnectJob: Job? = null
    private var hostUpdateWaitJob: Job? = null

    @Volatile private var currentTarget: RemoteSessionTarget? = null
    @Volatile private var currentMaterial: SecureSessionMaterial? = null
    @Volatile private var currentPeerIdentity: RemoteDeviceCertificateIdentity? = null
    @Volatile var onResolveReconnectTarget: ((RemoteSessionTarget, String?, Boolean) -> RemoteSessionTarget?)? = null
    @Volatile private var didInitialRouteFallback: Boolean = false
    private val subchannelRecoveryMutex = Mutex()
    @Volatile private var pendingLaunchApp: RemoteAppEntry? = null
    @Volatile private var hostSupportsInstalledApps: Boolean = false
    @Volatile private var lastPassword: String = ""
    @Volatile private var lastRememberPassword: Boolean = true
    @Volatile private var remoteQuicPort: Int = 0
    @Volatile private var remoteQuicFingerprint: String = ""
    @Volatile private var isAppInBackground: Boolean = false
    @Volatile private var backgroundedAtMs: Long = 0L
    @Volatile private var shouldAutoReconnect: Boolean = false
    @Volatile private var consecutiveAutoReconnects: Int = 0
    @Volatile private var isHostUpdating: Boolean = false
    @Volatile private var hostUpdateStartedElapsedMs: Long = 0L
    @Volatile private var hostUpdateDeadlineElapsedMs: Long = 0L
    @Volatile private var hostWaitKindLabel: String = "更新"
    @Volatile private var pendingHostRebootArmedUntilMs: Long = 0L
    private val sessionGeneration = AtomicLong(0L)
    @Volatile private var lastControlActivityMs: Long = 0L
    @Volatile private var lastVideoFrameMs: Long = 0L
    @Volatile private var hostSupportsCursorSuppression: Boolean = false
    @Volatile private var cursorSyncEnabledSent: Boolean = false
    @Volatile private var suppressCursorSent: Boolean = false
    @Volatile private var isViewOnlyMode: Boolean = false
    @Volatile private var videoAdaptiveSupported: Boolean = false
    @Volatile private var videoTuningSupported: Boolean = false
    @Volatile private var videoFeedbackWindowSupported: Boolean = false
    @Volatile private var bandwidthProbeSupported: Boolean = false
    @Volatile private var didRunInitialProbe: Boolean = false
    @Volatile private var activeProbeSessionId: Int = 0
    @Volatile private var probeFirstChunkMs: Long = 0L
    @Volatile private var probeBytes: Long = 0L
    @Volatile private var macPasteUsesControl: Boolean = true
    @Volatile private var lastPointerX: Float = 0.5f
    @Volatile private var lastPointerY: Float = 0.5f

    private val ticketLock = Any()
    private val videoTicketPool = ArrayDeque<String>()
    private val fileTicketPool = ArrayDeque<String>()
    private val clipboardTicketPool = ArrayDeque<String>()
    private val audioTicketPool = ArrayDeque<String>()
    private val ticketReqSeq = AtomicInteger(1)
    private val displaySwitchSeq = AtomicInteger(1)
    private val pingSeq = AtomicInteger(0)
    private val feedbackSeq = AtomicLong(0)
    private val pendingTicketRequests = ConcurrentHashMap<Int, CompletableDeferred<List<String>>>()
    private val cursorCache = HashMap<ULong, Bitmap>()
    private val rttSamples = ArrayDeque<Int>()
    private val localClipboardSessionId = UUID.randomUUID().toString().replace("-", "")
    @Volatile private var lastSyncedClipboardText: String = ""

    private var passwordDeferred: CompletableDeferred<Pair<String, Boolean>?>? = null
    private var trustDeferred: CompletableDeferred<Boolean>? = null
    private val frameCountWindow = AtomicInteger(0)
    private val byteCountWindow = AtomicLong(0)
    private val totalBytes = AtomicLong(0)
    private var statsWindowStartMs = SystemClock.elapsedRealtime()

    // Trailing-edge mouseMove coalescer (12ms LAN/P2P, 16ms WAN Relay)
    private val mouseMoveLock = Any()
    private var lastMouseMoveMs = 0L
    private var pendingMouseMove: Pair<Float, Float>? = null
    private var mouseMoveFlushJob: Job? = null

    // Strict serialized keyboard dispatch queue (28ms / 30ms / 22ms timing) + manual/automated key tracking
    private data class KeySequenceOp(val modifiers: List<UByte>, val vkCode: UByte)
    private val keyQueueLock = Any()
    private val pendingKeyOps = ArrayDeque<KeySequenceOp>()
    private var keyDrainJob: Job? = null
    private val manualPressedKeys = LinkedHashSet<UByte>()
    private val automatedPressedKeys = LinkedHashSet<UByte>()
    private var cursorReassertJob: Job? = null

    private val systemClipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (preferences.current.autoSyncClipboard && _uiState.value.clipboardConnected && !isAppInBackground) {
            syncLocalClipboardIfChanged(showFeedback = false)
        }
    }
    @Volatile private var clipboardListenerRegistered = false

    init {
        videoDecoder.onRequestKeyFrame = { requestKeyFrame() }
        videoDecoder.onFramePresented = { lastVideoFrameMs = SystemClock.elapsedRealtime() }
        videoDecoder.onFirstFramePresented = {
            reassertSingleCursorAfterFirstFrame()
        }
    }

    fun connectLan(
        host: String,
        port: Int = 50002,
        password: String,
        rememberPassword: Boolean,
        launchApp: RemoteAppEntry? = null,
        fallbackDeviceId: String = "",
        fallbackPublicId: String = "",
        fallbackDisplayName: String = ""
    ) {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) {
            _uiState.update { it.copy(phase = SessionPhase.Disconnected("请输入局域网 IP 地址。")) }
            return
        }
        pendingLaunchApp = launchApp
        didInitialRouteFallback = false
        startConnect(
            RemoteSessionTarget.Lan(
                host = trimmed,
                port = port,
                fallbackDeviceId = fallbackDeviceId,
                fallbackPublicId = fallbackPublicId.filter { it.isDigit() },
                fallbackDisplayName = fallbackDisplayName
            ),
            password,
            rememberPassword,
            useReconnectTicket = false
        )
    }

    fun connectWan(
        publicId: String,
        displayName: String = "",
        password: String,
        rememberPassword: Boolean,
        launchApp: RemoteAppEntry? = null
    ) {
        val digits = publicId.filter { it.isDigit() }
        if (digits.length != 10) {
            _uiState.update { it.copy(phase = SessionPhase.Disconnected("外网设备码需为 10 位数字。")) }
            return
        }
        pendingLaunchApp = launchApp
        didInitialRouteFallback = false
        startConnect(RemoteSessionTarget.WanRelay(digits, displayName), password, rememberPassword, useReconnectTicket = false)
    }

    /**
     * Lightweight silent background probe over TCP 50002 (LAN or WAN Relay) to fetch the remote
     * PC's installed applications (`cmd = 217/218/219`) without starting video or interrupting the UI.
     */
    suspend fun probeRemoteInstalledApps(
        target: RemoteSessionTarget,
        password: String,
        cacheKey: String
    ): Result<List<RemoteAppEntry>> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        var conn: TlsFramedConnection? = null
        try {
            val c = withTimeout(8_000L) {
                openSecureChannel(target, SecureChannelPurpose.CONTROL, expectedIdentity = null)
            }
            conn = c
            val hello = SecureControlProtocol.readServerHello(c)
            if (trustStore.evaluateTrust(c.peerIdentity) is TrustEvaluation.FirstSeen) {
                trustStore.rememberTrustedDevice(c.peerIdentity, hello.deviceName)
            }
            val authRes = if (hello.requiresPasswordAuthentication) {
                if (password.isEmpty()) {
                    return@withContext Result.failure(IllegalStateException("该设备需要连接密码，请先连接一次桌面并记住密码"))
                }
                c.send(SecureControlProtocol.encodePasswordAuthenticate(password))
                SecureControlProtocol.readAuthenticationResult(c)
            } else {
                SecureControlProtocol.readAuthenticationResult(c)
            }
            if (!authRes.success) {
                val msg = authRes.message.ifBlank { "认证失败，无法读取远端应用列表" }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // Send minimal session activation so host emits its initial capability bytes (incl. 217)
            var appsRequested = false
            val resultApps = withTimeout(4_500L) {
                while (true) {
                    val ev = ControlServerEventParser.readNextEvent(c)
                    when (ev) {
                        is ControlServerEvent.Capability -> {
                            if (ev.code.toInt() == 217 && !appsRequested) {
                                appsRequested = true
                                c.send(ControlCommandEncoder.requestInstalledApps())
                            } else if (ev.code.toInt() == 214) {
                                c.sendFireAndForget(ControlCommandEncoder.requestHardwareProfile())
                            }
                        }
                        is ControlServerEvent.HardwareProfile -> {
                            if (!ev.profile.isEmpty) {
                                saveTargetToRecentHosts(target, hello.deviceId, ev.profile.osVersion, ev.profile)
                            }
                        }
                        is ControlServerEvent.InstalledApps -> {
                            return@withTimeout ev.apps
                        }
                        is ControlServerEvent.ServerDisconnected -> {
                            throw IllegalStateException("被控端已断开连接")
                        }
                        else -> Unit
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                emptyList()
            }
            trustStore.saveInstalledAppsCache(cacheKey, resultApps)
            if (hello.deviceId.isNotBlank() && hello.deviceId != cacheKey) {
                trustStore.saveInstalledAppsCache(hello.deviceId, resultApps)
            }
            Result.success(resultApps)
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            Result.failure(IllegalStateException("被控端暂未上报应用列表（需升级支持 RemoteInstalledApps v1 的被控端）"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { conn?.sendFireAndForget(ControlCommandEncoder.gracefulDisconnect()) }
            runCatching { conn?.close() }
        }
    }

    fun reconnectLastSession(markCurrentFailed: Boolean = false) {
        val target = currentTarget ?: return
        val peerDeviceId = currentPeerIdentity?.deviceId
        val updatingNow = isHostUpdating && SystemClock.elapsedRealtime() < hostUpdateDeadlineElapsedMs
        val resolved = onResolveReconnectTarget?.invoke(
            target,
            peerDeviceId,
            markCurrentFailed && !updatingNow
        ) ?: target
        if (resolved != target && !updatingNow) {
            val hint = when (resolved) {
                is RemoteSessionTarget.Lan -> "检测到设备新 IP (${resolved.host})，正在重连…"
                is RemoteSessionTarget.WanRelay -> "局域网不可达，已自动切换外网重连…"
            }
            showToast(hint)
        }
        val pwd = lastPassword.ifEmpty {
            trustStore.loadDevicePassword(
                hostKey = resolved.hostKey,
                deviceId = peerDeviceId.orEmpty(),
                publicId = (resolved as? RemoteSessionTarget.WanRelay)?.publicId.orEmpty()
            )
        }
        if (updatingNow) {
            // Restarted host process drops old in-memory tickets, so authenticate cleanly via password while keeping session context
            startConnect(
                target = resolved,
                password = pwd,
                rememberPassword = lastRememberPassword,
                useReconnectTicket = false,
                preserveSessionContext = true
            )
        } else {
            startConnect(resolved, pwd, lastRememberPassword, useReconnectTicket = currentMaterial != null)
        }
    }

    /** Immediately triggers the next reconnect probe while keeping the active 120s host-update wait budget. */
    fun triggerImmediateUpdateReconnect() {
        if (currentTarget == null) return
        hostUpdateWaitJob?.cancel()
        hostUpdateWaitJob = null
        reconnectLastSession(markCurrentFailed = false)
    }

    private fun beginHostWaitMode(kindLabel: String = "更新", timeoutMs: Long = HOST_UPDATE_WAIT_TIMEOUT_MS) {
        val now = SystemClock.elapsedRealtime()
        isHostUpdating = true
        hostWaitKindLabel = kindLabel
        hostUpdateStartedElapsedMs = now
        hostUpdateDeadlineElapsedMs = now + timeoutMs
        pendingHostRebootArmedUntilMs = 0L
        // Restarted host process invalidates previous in-memory reconnect tickets
        currentMaterial = null
        val remSec = ((timeoutMs + 999L) / 1_000L).toInt()
        _uiState.update {
            it.copy(
                isHostUpdating = true,
                phase = SessionPhase.Connecting("被控端正在${kindLabel}，等待服务重启后自动重连（剩余 ${remSec}s）…")
            )
        }
    }

    private fun buildHostUpdatingStatusText(attempting: Boolean): String {
        val remMs = (hostUpdateDeadlineElapsedMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        val remSec = ((remMs + 999L) / 1_000L).toInt()
        return if (attempting) {
            "被控端正在${hostWaitKindLabel}，正在检测上线并恢复连接（剩余 ${remSec}s）…"
        } else {
            "被控端正在${hostWaitKindLabel}，等待重启完成后自动重连（剩余 ${remSec}s）…"
        }
    }

    private fun enterHostUpdateReconnectLoop(expectedGen: Long) {
        val now = SystemClock.elapsedRealtime()
        if (!isHostUpdating || now >= hostUpdateDeadlineElapsedMs || currentTarget == null) {
            isHostUpdating = false
            hostUpdateDeadlineElapsedMs = 0L
            RemoteSessionForegroundService.stop(appContext)
            _uiState.update {
                it.copy(
                    isHostUpdating = false,
                    phase = SessionPhase.Disconnected("等待被控端${hostWaitKindLabel}超时（120 秒），请稍后手动重连。")
                )
            }
            return
        }

        // Initial 4s grace wait right after host announces update so we don't reconnect to the dying old process
        val elapsedSinceStart = (now - hostUpdateStartedElapsedMs).coerceAtLeast(0L)
        val waitSec = if (elapsedSinceStart < 4_000L) 4 else 3

        hostUpdateWaitJob?.cancel()
        hostUpdateWaitJob = scope.launch {
            for (i in 0 until waitSec) {
                if (!isActive || sessionGeneration.get() != expectedGen || !isHostUpdating) return@launch
                if (SystemClock.elapsedRealtime() >= hostUpdateDeadlineElapsedMs) break
                _uiState.update {
                    it.copy(
                        isHostUpdating = true,
                        phase = SessionPhase.Connecting(buildHostUpdatingStatusText(attempting = false))
                    )
                }
                delay(1_000L)
            }
            if (!isActive || sessionGeneration.get() != expectedGen || !isHostUpdating) return@launch
            if (SystemClock.elapsedRealtime() >= hostUpdateDeadlineElapsedMs) {
                isHostUpdating = false
                hostUpdateDeadlineElapsedMs = 0L
                RemoteSessionForegroundService.stop(appContext)
                _uiState.update {
                    it.copy(
                        isHostUpdating = false,
                        phase = SessionPhase.Disconnected("等待被控端${hostWaitKindLabel}超时（120 秒），请稍后手动重连。")
                    )
                }
                return@launch
            }
            if (currentTarget is RemoteSessionTarget.WanRelay) {
                wanRegistry.refreshDirectoryNow()
            }
            reconnectLastSession(markCurrentFailed = false)
        }
    }

    /**
     * Called by subchannel clients (such as File Transfer V2) when opening a subchannel fails
     * due to a half-dead TLS control session, expired tickets, or a host IP change.
     */
    private suspend fun recoverControlSessionForSubchannel(): Boolean = subchannelRecoveryMutex.withLock {
        val target = currentTarget ?: return@withLock false
        if (isAppInBackground) return@withLock false
        // If not already in the middle of a reconnect, force a fresh reconnect of the dead session
        if (_uiState.value.phase !is SessionPhase.Connecting) {
            reconnectLastSession(markCurrentFailed = true)
        }
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val s = _uiState.value
            if (s.phase is SessionPhase.Connected && controlConn != null) return@withLock true
            if (s.phase is SessionPhase.Idle || s.pendingPasswordPrompt != null || s.pendingTrustPrompt != null) {
                return@withLock false
            }
            if (s.phase is SessionPhase.Disconnected && autoReconnectJob?.isActive != true) {
                // Retry once more if we haven't switched route yet
                val alt = onResolveReconnectTarget?.invoke(target, currentPeerIdentity?.deviceId, true)
                if (alt != null && alt != target) {
                    reconnectLastSession(markCurrentFailed = false)
                } else {
                    return@withLock false
                }
            }
            delay(180L)
        }
        _uiState.value.phase is SessionPhase.Connected && controlConn != null
    }

    /**
     * Called when Android switches networks or local IP addresses (Wi-Fi <-> 5G / DHCP change).
     * Immediately probes an active session to detect half-open sockets or wakes up backoff reconnect.
     */
    fun onNetworkChanged() {
        if (isAppInBackground) return
        val phase = _uiState.value.phase
        if (autoReconnectJob?.isActive == true && currentTarget != null) {
            autoReconnectJob?.cancel()
            autoReconnectJob = null
            reconnectLastSession()
            return
        }
        if (phase !is SessionPhase.Connected) return
        val expectedGen = sessionGeneration.get()
        val probeStartMs = SystemClock.elapsedRealtime()
        sendImmediateProbeAndKeyFrame()
        foregroundProbeJob?.cancel()
        foregroundProbeJob = scope.launch {
            val deadline = probeStartMs + 2_500L
            while (isActive && sessionGeneration.get() == expectedGen && SystemClock.elapsedRealtime() < deadline) {
                if (lastControlActivityMs >= probeStartMs) return@launch
                delay(180L)
            }
            if (!isActive || sessionGeneration.get() != expectedGen || _uiState.value.phase !is SessionPhase.Connected) {
                return@launch
            }
            if (lastControlActivityMs < probeStartMs && currentTarget != null) {
                showToast("网络已切换，正在自动恢复连接…")
                reconnectLastSession(markCurrentFailed = true)
            }
        }
    }

    private fun startConnect(
        target: RemoteSessionTarget,
        password: String,
        rememberPassword: Boolean,
        useReconnectTicket: Boolean,
        preserveSessionContext: Boolean = useReconnectTicket
    ) {
        val prevMaterial = if (useReconnectTicket) currentMaterial else null
        disconnect(sendGracefulClose = false, clearReconnectState = !preserveSessionContext)
        val gen = sessionGeneration.incrementAndGet()

        val prefs = preferences.current
        currentTarget = target
        lastPassword = password
        lastRememberPassword = rememberPassword
        macPasteUsesControl = prefs.macHostMapsControlToCommand
        hostSupportsCursorSuppression = false
        cursorSyncEnabledSent = false
        suppressCursorSent = false
        videoAdaptiveSupported = false
        videoTuningSupported = false
        videoFeedbackWindowSupported = false
        bandwidthProbeSupported = false
        didRunInitialProbe = false
        hostSupportsInstalledApps = false
        cursorCache.clear()
        rttSamples.clear()

        val transportMode = if (target.isWanRelay) VideoTransportMode.TCP_V1 else prefs.defaultTransportMode
        val initBadge = when {
            target.isWanRelay -> SessionRouteBadge.WAN_RELAY
            transportMode == VideoTransportMode.SECURE_UDP -> SessionRouteBadge.LAN_UDP
            else -> SessionRouteBadge.LAN_TCP
        }
        val title = when (target) {
            is RemoteSessionTarget.Lan -> target.fallbackDisplayName.ifEmpty { target.host }
            is RemoteSessionTarget.WanRelay -> target.displayName.ifEmpty { target.displayAddress }
        }

        val updatingActive = isHostUpdating && SystemClock.elapsedRealtime() < hostUpdateDeadlineElapsedMs
        val connectingStatus = when {
            updatingActive -> buildHostUpdatingStatusText(attempting = true)
            target.isWanRelay -> "正在建立外网加密隧道…"
            else -> "正在建立 TLS 1.3 加密连接…"
        }

        _uiState.value = RemoteSessionUiState(
            phase = SessionPhase.Connecting(connectingStatus),
            isHostUpdating = updatingActive,
            targetDeviceName = title,
            isWanRelaySession = target.isWanRelay,
            routeBadge = initBadge,
            routeDetail = if (target.isWanRelay) "外网中继 39711" else "${(target as RemoteSessionTarget.Lan).host}:50001",
            peerDisplayAddress = if (target is RemoteSessionTarget.Lan) target.host else "",
            activeDecoderMode = prefs.defaultDecoderMode,
            activeQualityPreset = prefs.defaultQualityPreset,
            activeTargetFps = prefs.defaultTargetFps,
            activeTransportMode = transportMode,
            remoteAudioEnabled = prefs.remoteAudioEnabled,
            voiceUplinkTargetMode = prefs.voiceUplinkTargetMode
        )
        videoDecoder.setDesiredTargetFps(prefs.defaultTargetFps)

        controlJob = scope.launch {
            runSession(target, password, rememberPassword, prevMaterial, sessionGen = gen)
        }
    }

    fun submitPasswordPrompt(password: String?, remember: Boolean) {
        _uiState.update { it.copy(pendingPasswordPrompt = null) }
        val d = passwordDeferred
        passwordDeferred = null
        d?.complete(if (password != null) password to remember else null)
    }

    fun submitTrustPrompt(accept: Boolean) {
        _uiState.update { it.copy(pendingTrustPrompt = null) }
        val d = trustDeferred
        trustDeferred = null
        d?.complete(accept)
    }

    fun onAppBackgrounded() {
        isAppInBackground = true
        backgroundedAtMs = SystemClock.elapsedRealtime()
        videoDecoder.suspendForBackground()
        audioPlayer.setMuted(true)
        if (_uiState.value.phase is SessionPhase.Connected || _uiState.value.phase is SessionPhase.Connecting) {
            shouldAutoReconnect = true
        }
    }

    fun onAppForegrounded() {
        val bgDurationMs = if (backgroundedAtMs > 0L) (SystemClock.elapsedRealtime() - backgroundedAtMs) else 0L
        isAppInBackground = false
        consecutiveAutoReconnects = 0
        foregroundProbeJob?.cancel()
        val expectedGen = sessionGeneration.get()
        when (_uiState.value.phase) {
            is SessionPhase.Connecting -> {
                videoDecoder.resumeFromBackground()
                if (isHostUpdating && currentTarget != null) {
                    if (SystemClock.elapsedRealtime() >= hostUpdateDeadlineElapsedMs) {
                        isHostUpdating = false
                        hostUpdateDeadlineElapsedMs = 0L
                        reconnectLastSession(markCurrentFailed = false)
                    } else if (controlJob?.isActive != true && hostUpdateWaitJob?.isActive != true) {
                        triggerImmediateUpdateReconnect()
                    }
                }
            }
            is SessionPhase.Disconnected -> {
                videoDecoder.resumeFromBackground()
                if (shouldAutoReconnect && currentTarget != null) {
                    showToast("正在恢复远程连接…")
                    reconnectLastSession()
                }
            }
            is SessionPhase.Connected -> {
                val resumeMs = SystemClock.elapsedRealtime()
                videoDecoder.resumeFromBackground()
                videoDecoder.setDesiredTargetFps(_uiState.value.activeTargetFps)
                if (_uiState.value.remoteAudioEnabled) audioPlayer.setMuted(false)
                sendImmediateProbeAndKeyFrame()
                controlConn?.let { applySingleCursorModeIfReady(it, forceResend = true) }
                if (preferences.current.autoSyncClipboard) {
                    syncLocalClipboardIfChanged(showFeedback = false)
                }
                // Brief focus/dialog flicker (< 1.5s) does not need aggressive 3s reconnect probing
                if (bgDurationMs in 1L..1_500L) return
                foregroundProbeJob = scope.launch {
                    val deadline = resumeMs + 3_500L
                    while (isActive && sessionGeneration.get() == expectedGen && SystemClock.elapsedRealtime() < deadline) {
                        if (lastControlActivityMs >= resumeMs) break
                        delay(180)
                    }
                    if (!isActive || sessionGeneration.get() != expectedGen || _uiState.value.phase !is SessionPhase.Connected) return@launch
                    if (lastControlActivityMs < resumeMs) {
                        showToast("后台连接已断开，正在自动重连…")
                        reconnectLastSession()
                        return@launch
                    }
                    // Control alive; confirm video frames resume within 2.5s
                    requestKeyFrame()
                    val vDeadline = SystemClock.elapsedRealtime() + 2_500L
                    while (isActive && sessionGeneration.get() == expectedGen && SystemClock.elapsedRealtime() < vDeadline) {
                        if (lastVideoFrameMs >= resumeMs) return@launch
                        delay(180)
                    }
                    val t = currentTarget
                    val m = currentMaterial
                    val p = currentPeerIdentity
                    if (isActive && sessionGeneration.get() == expectedGen && lastVideoFrameMs < resumeMs && t != null && m != null && p != null) {
                        startVideoReceiver(t, m, p)
                        requestKeyFrame()
                    }
                }
            }
            else -> videoDecoder.resumeFromBackground()
        }
    }

    fun disconnect(sendGracefulClose: Boolean = true, clearReconnectState: Boolean = true) {
        // Invalidate any in-flight session/auto-reconnect coroutines BEFORE closing sockets so a
        // superseded `input.read()` SocketException can NEVER spawn a zombie reconnect timer!
        sessionGeneration.incrementAndGet()
        val ctrl = controlConn
        controlConn = null
        passwordDeferred?.complete(null)
        passwordDeferred = null
        trustDeferred?.complete(false)
        trustDeferred = null
        unregisterClipboardListener()

        synchronized(mouseMoveLock) {
            pendingMouseMove = null
            mouseMoveFlushJob?.cancel()
            mouseMoveFlushJob = null
        }
        synchronized(keyQueueLock) {
            pendingKeyOps.clear()
            keyDrainJob?.cancel()
            keyDrainJob = null
            manualPressedKeys.clear()
            automatedPressedKeys.clear()
        }
        cursorReassertJob?.cancel()
        cursorReassertJob = null

        foregroundProbeJob?.cancel()
        foregroundProbeJob = null
        autoReconnectJob?.cancel()
        autoReconnectJob = null
        hostUpdateWaitJob?.cancel()
        hostUpdateWaitJob = null
        pingJob?.cancel()
        pingJob = null
        videoJob?.cancel()
        videoJob = null
        quicUpgradeJob?.cancel()
        quicUpgradeJob = null
        clipboardJob?.cancel()
        clipboardJob = null
        audioJob?.cancel()
        audioJob = null
        controlJob?.cancel()
        controlJob = null

        stopVoiceUplink(showToast = false)
        audioPlayer.stop()
        gamepadManager.stop()
        portForwardManager.stopAll()
        if (clearReconnectState) {
            fileTransferClient.disconnect()
        } else {
            fileTransferClient.suspendForSessionReconnect()
        }

        runCatching { rustQuicSession?.close() }
        rustQuicSession = null
        runCatching { rustRouteCoordinator?.close() }
        rustRouteCoordinator = null
        runCatching { rustRuntime?.close() }
        rustRuntime = null

        runCatching { videoUdpSocket?.close() }
        videoUdpSocket = null
        runCatching { activeP2pClient?.close() }
        activeP2pClient = null
        runCatching { videoTcpConn?.close() }
        videoTcpConn = null
        runCatching { clipboardConn?.close() }
        clipboardConn = null
        runCatching { audioConn?.close() }
        audioConn = null

        if (ctrl != null) {
            if (sendGracefulClose) ctrl.sendAndClose(ControlCommandEncoder.gracefulDisconnect())
            else ctrl.close()
        }

        pendingTicketRequests.values.forEach { it.cancel() }
        pendingTicketRequests.clear()
        synchronized(ticketLock) {
            videoTicketPool.clear()
            fileTicketPool.clear()
            clipboardTicketPool.clear()
            audioTicketPool.clear()
        }
        videoDecoder.reset()
        if (clearReconnectState || !isHostUpdating) {
            RemoteSessionForegroundService.stop(appContext)
        }

        if (clearReconnectState) {
            shouldAutoReconnect = false
            consecutiveAutoReconnects = 0
            isHostUpdating = false
            hostUpdateStartedElapsedMs = 0L
            hostUpdateDeadlineElapsedMs = 0L
            pendingHostRebootArmedUntilMs = 0L
            currentMaterial = null
            currentPeerIdentity = null
            totalBytes.set(0)
            _uiState.update {
                it.copy(
                    phase = SessionPhase.Idle,
                    isHostUpdating = false,
                    pendingPasswordPrompt = null,
                    pendingTrustPrompt = null
                )
            }
        }
    }

    // MARK: - Core Session Handshake & Event Loop

    private suspend fun runSession(
        target: RemoteSessionTarget,
        initialPassword: String,
        initialRemember: Boolean,
        reconnectMaterial: SecureSessionMaterial?,
        sessionGen: Long
    ) {
        try {
            if (target.isWanRelay) {
                if (!isHostUpdating) {
                    _uiState.update { it.copy(phase = SessionPhase.Connecting("正在校验外网信令服务…")) }
                }
                if (!wanRegistry.ensureHealthyOnline(if (isHostUpdating) 4_000L else 6_000L)) {
                    throw InterDeskProtocolException.InvalidPayload("外网信令服务器未在线，请先在设置中检查配置。")
                }
                if (!isHostUpdating) {
                    _uiState.update { it.copy(phase = SessionPhase.Connecting("正在建立外网加密中继隧道…")) }
                }
            }

            val control = openSecureChannel(target, SecureChannelPurpose.CONTROL, expectedIdentity = null)
            if (sessionGeneration.get() != sessionGen) {
                runCatching { control.close() }
                return
            }
            controlConn = control
            currentPeerIdentity = control.peerIdentity

            _uiState.update {
                it.copy(
                    phase = SessionPhase.Connecting(
                        if (isHostUpdating) "被控端已重启上线，正在恢复远程会话…" else "正在交换设备证书…"
                    )
                )
            }
            val hello = SecureControlProtocol.readServerHello(control)
            if (!hello.deviceId.equals(control.peerIdentity.deviceId, ignoreCase = true) ||
                RemoteDeviceCertificateIdentity.normalizeFingerprint(hello.fingerprint) != control.peerIdentity.normalizedFingerprint
            ) {
                throw InterDeskProtocolException.CertificateInvalid("ServerHello 声明的身份与 TLS 证书不一致。")
            }

            val deviceName = hello.deviceName.ifEmpty { target.displayAddress }
            _uiState.update { it.copy(targetDeviceName = deviceName) }

            // Silent TOFU on first connect; only alert if an already-trusted device's fingerprint changed.
            when (val trustEval = trustStore.evaluateTrust(control.peerIdentity)) {
                is TrustEvaluation.Trusted -> Unit
                is TrustEvaluation.FirstSeen -> {
                    trustStore.rememberTrustedDevice(control.peerIdentity, deviceName)
                }
                is TrustEvaluation.FingerprintChanged -> {
                    val accepted = requestTrustConfirmationFromUser(
                        deviceName = deviceName,
                        targetLabel = target.displayAddress,
                        expectedFingerprint = trustEval.expected,
                        actualFingerprint = trustEval.actual.formattedFingerprint
                    )
                    if (!accepted) {
                        throw InterDeskProtocolException.CertificateInvalid("已取消连接：设备证书指纹已变更。")
                    }
                    trustStore.rememberTrustedDevice(control.peerIdentity, deviceName)
                }
            }

            if (hello.securityState == com.interdesk.protocol.PasswordSecurityState.NOT_CONFIGURED) {
                throw InterDeskProtocolException.AuthenticationFailed(
                    SecureAuthenticationFailure.PASSWORD_SETUP_REQUIRED,
                    "被控端尚未设置远控连接密码，请先在被控端设置。"
                )
            }

            var pwd = initialPassword
            if (pwd.isEmpty() && hello.requiresPasswordAuthentication) {
                val cachedPwd = trustStore.loadDevicePassword(
                    hostKey = target.hostKey,
                    deviceId = hello.deviceId,
                    publicId = (target as? RemoteSessionTarget.WanRelay)?.publicId.orEmpty()
                )
                if (cachedPwd.isNotEmpty()) pwd = cachedPwd
            }
            var remember = initialRemember
            val authResult = if (hello.requiresPasswordAuthentication) {
                if (reconnectMaterial != null) {
                    _uiState.update { it.copy(phase = SessionPhase.Connecting("正在使用重连票据恢复会话…")) }
                    control.send(
                        SecureControlProtocol.encodeReconnectAuthenticate(
                            reconnectMaterial.sessionId,
                            reconnectMaterial.generation,
                            reconnectMaterial.reconnectTicket
                        )
                    )
                    val recResp = SecureControlProtocol.readAuthenticationResult(control)
                    if (recResp.success) recResp else authenticateWithPassword(control, target, deviceName, pwd, remember).also {
                        pwd = it.second
                        remember = it.third
                    }.first
                } else {
                    authenticateWithPassword(control, target, deviceName, pwd, remember).also {
                        pwd = it.second
                        remember = it.third
                    }.first
                }
            } else {
                SecureControlProtocol.readAuthenticationResult(control)
            }

            if (!authResult.success && authResult.failure == SecureAuthenticationFailure.PASSWORD_INVALID) {
                control.close()
                controlConn = null
                val prompted = requestPasswordFromUser(
                    target.displayAddress,
                    deviceName,
                    authResult.message.ifEmpty { "连接密码不正确，请重新输入。" }
                ) ?: run {
                    disconnect(sendGracefulClose = false, clearReconnectState = true)
                    return
                }
                startConnect(target, prompted.first, prompted.second, useReconnectTicket = false)
                return
            }

            val material = authResult.material
            if (!authResult.success || material == null) {
                throw InterDeskProtocolException.AuthenticationFailed(authResult.failure, authResult.message)
            }

            lastPassword = pwd
            lastRememberPassword = remember
            currentMaterial = material
            remoteQuicPort = authResult.rustQuicPort
            remoteQuicFingerprint = authResult.rustQuicFingerprint

            if (authResult.message.contains("[ctrl2cmd=1]")) macPasteUsesControl = true
            else if (authResult.message.contains("[ctrl2cmd=0]")) macPasteUsesControl = false

            synchronized(ticketLock) {
                videoTicketPool.clear(); videoTicketPool.addAll(material.videoTickets)
                fileTicketPool.clear(); fileTicketPool.addAll(material.fileTickets)
                clipboardTicketPool.clear(); clipboardTicketPool.addAll(material.clipboardTickets)
                audioTicketPool.clear()
            }

            if (remember && hello.requiresPasswordAuthentication && pwd.isNotEmpty()) {
                trustStore.saveDevicePassword(
                    password = pwd,
                    hostKey = target.hostKey,
                    deviceId = hello.deviceId,
                    publicId = (target as? RemoteSessionTarget.WanRelay)?.publicId.orEmpty()
                )
            }
            saveTargetToRecentHosts(target, hello.deviceId, _uiState.value.targetOsInfo)

            portForwardManager.configure(target.hostKey) { openAuthenticatedSubchannel(SecureChannelPurpose.CLIPBOARD) }

            // Coalesced initial 6-command negotiation (matching iOS/macOS/Windows)
            val s = _uiState.value
            val initBatch = ControlCommandEncoder.setCaptureMode(0) +
                ControlCommandEncoder.setHostCursorHidden(false) +
                ControlCommandEncoder.setDecoderMode(s.activeDecoderMode) +
                ControlCommandEncoder.setTargetFps(s.activeTargetFps) +
                ControlCommandEncoder.setTargetSize(s.activeQualityPreset.targetWidth, s.activeQualityPreset.targetHeight) +
                ControlCommandEncoder.activateSession()
            control.send(initBatch)

            val wasHostUpdating = isHostUpdating
            val completedWaitKind = hostWaitKindLabel
            isHostUpdating = false
            hostUpdateStartedElapsedMs = 0L
            hostUpdateDeadlineElapsedMs = 0L
            pendingHostRebootArmedUntilMs = 0L
            lastControlActivityMs = SystemClock.elapsedRealtime()
            lastVideoFrameMs = lastControlActivityMs
            consecutiveAutoReconnects = 0
            shouldAutoReconnect = true

            _uiState.update {
                it.copy(
                    phase = SessionPhase.Connected,
                    isHostUpdating = false,
                    hostSupportsSystemAudio = authResult.supportsSystemAudio,
                    latencyMs = if (!target.isWanRelay) control.initialTcpRttMs else it.latencyMs
                )
            }
            RemoteSessionForegroundService.start(appContext, deviceName)
            fileTransferClient.onSessionRestored()
            if (wasHostUpdating) {
                showToast("被控端${completedWaitKind}完成，已自动恢复连接")
            }

            startPingLoop(control)
            startVideoReceiver(target, material, control.peerIdentity)
            startAuxiliaryChannels(target, material, control.peerIdentity)

            if (sessionGeneration.get() != sessionGen || !currentCoroutineContext().isActive) return
            while (currentCoroutineContext().isActive && sessionGeneration.get() == sessionGen) {
                val event = ControlServerEventParser.readNextEvent(control)
                if (sessionGeneration.get() != sessionGen) break
                lastControlActivityMs = SystemClock.elapsedRealtime()
                handleControlEvent(event, control, target)
                if (event is ControlServerEvent.ServerUpdating) {
                    beginHostWaitMode(kindLabel = "更新", timeoutMs = HOST_UPDATE_WAIT_TIMEOUT_MS)
                    continue
                }
                if (event is ControlServerEvent.ServerUpdateComplete) {
                    if (isHostUpdating) {
                        isHostUpdating = false
                        hostUpdateStartedElapsedMs = 0L
                        hostUpdateDeadlineElapsedMs = 0L
                        _uiState.update { it.copy(isHostUpdating = false, phase = SessionPhase.Connected) }
                        requestKeyFrame()
                        showToast("被控端更新已完成")
                    }
                    continue
                }
                if (event is ControlServerEvent.ServerDisconnected) {
                    if (!isHostUpdating && pendingHostRebootArmedUntilMs > SystemClock.elapsedRealtime()) {
                        beginHostWaitMode(kindLabel = "重启", timeoutMs = HOST_UPDATE_WAIT_TIMEOUT_MS)
                    }
                    if (isHostUpdating) {
                        // Host stops its service right after sending ServerUpdating (253); enter 120s update-wait poll loop!
                        enterHostUpdateReconnectLoop(sessionGen)
                        return
                    }
                    shouldAutoReconnect = false
                    RemoteSessionForegroundService.stop(appContext)
                    _uiState.update { it.copy(phase = SessionPhase.Disconnected("被控端已主动断开连接。")) }
                    break
                }
            }
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Normal cancel
        } catch (e: Exception) {
            // Critical guard: ignore SocketException / EOF from superseded or cancelled sessions!
            if (sessionGeneration.get() != sessionGen || !currentCoroutineContext().isActive) {
                return
            }
            android.util.Log.e("ArcDeckSession", "runSession error (${e::class.java.simpleName}): ${e.message}", e)
            val fatalAuth = e is InterDeskProtocolException.AuthenticationFailed ||
                e is InterDeskProtocolException.CertificateInvalid
            if (!isHostUpdating && !fatalAuth && pendingHostRebootArmedUntilMs > SystemClock.elapsedRealtime()) {
                beginHostWaitMode(kindLabel = "重启", timeoutMs = HOST_UPDATE_WAIT_TIMEOUT_MS)
            }
            if (isHostUpdating) {
                if (!fatalAuth && SystemClock.elapsedRealtime() < hostUpdateDeadlineElapsedMs) {
                    enterHostUpdateReconnectLoop(sessionGen)
                } else {
                    val timedOutKind = hostWaitKindLabel
                    isHostUpdating = false
                    hostUpdateStartedElapsedMs = 0L
                    hostUpdateDeadlineElapsedMs = 0L
                    RemoteSessionForegroundService.stop(appContext)
                    val reason = if (fatalAuth) (e.message ?: "被控端${timedOutKind}后认证失败")
                    else "等待被控端${timedOutKind}超时（120 秒），请稍后手动重连。"
                    _uiState.update { it.copy(isHostUpdating = false, phase = SessionPhase.Disconnected(reason)) }
                }
                return
            }
            if (!fatalAuth && !isAppInBackground && currentMaterial == null && !didInitialRouteFallback &&
                target is RemoteSessionTarget.Lan
            ) {
                val peerDevId = currentPeerIdentity?.deviceId?.ifBlank { null } ?: target.fallbackDeviceId.ifBlank { null }
                val alt = onResolveReconnectTarget?.invoke(target, peerDevId, true)
                if (alt != null && alt != target) {
                    didInitialRouteFallback = true
                    val hint = when (alt) {
                        is RemoteSessionTarget.Lan -> "原 IP 连接失败，自动尝试新 IP (${alt.host})…"
                        is RemoteSessionTarget.WanRelay -> "局域网连接失败，正在自动切换外网连接…"
                    }
                    showToast(hint)
                    val fallbackPwd = lastPassword.ifEmpty {
                        trustStore.loadDevicePassword(
                            hostKey = alt.hostKey,
                            deviceId = peerDevId.orEmpty(),
                            publicId = (alt as? RemoteSessionTarget.WanRelay)?.publicId.orEmpty()
                        )
                    }
                    startConnect(alt, fallbackPwd, lastRememberPassword, useReconnectTicket = false)
                    return
                }
            }
            val canAuto = !fatalAuth && !isAppInBackground && shouldAutoReconnect &&
                currentMaterial != null && currentTarget != null && consecutiveAutoReconnects < 3
            if (canAuto) {
                consecutiveAutoReconnects++
                val attempt = consecutiveAutoReconnects
                val delayMs = when (attempt) {
                    1 -> 1_000L
                    2 -> 2_000L
                    else -> 4_000L
                }
                _uiState.update { it.copy(phase = SessionPhase.Connecting("网络波动，正在自动恢复连接 ($attempt/3)…")) }
                autoReconnectJob?.cancel()
                autoReconnectJob = scope.launch {
                    delay(delayMs)
                    if (sessionGeneration.get() == sessionGen && !isAppInBackground) {
                        reconnectLastSession(markCurrentFailed = true)
                    }
                }
            } else {
                RemoteSessionForegroundService.stop(appContext)
                _uiState.update { it.copy(phase = SessionPhase.Disconnected(e.message ?: "连接已断开")) }
            }
        }
    }

    private suspend fun authenticateWithPassword(
        control: TlsFramedConnection,
        target: RemoteSessionTarget,
        deviceName: String,
        initialPwd: String,
        initialRemember: Boolean
    ): Triple<com.interdesk.protocol.SecureControlAuthenticationResult, String, Boolean> {
        var pwd = initialPwd
        var remember = initialRemember
        if (pwd.isEmpty()) {
            _uiState.update { it.copy(phase = SessionPhase.Connecting("等待输入远控密码…")) }
            val prompted = requestPasswordFromUser(target.displayAddress, deviceName, null)
                ?: throw kotlinx.coroutines.CancellationException("用户取消密码输入")
            pwd = prompted.first
            remember = prompted.second
        }
        _uiState.update { it.copy(phase = SessionPhase.Connecting("正在验证连接密码…")) }
        control.send(SecureControlProtocol.encodePasswordAuthenticate(pwd))
        val res = SecureControlProtocol.readAuthenticationResult(control)
        return Triple(res, pwd, remember)
    }

    private suspend fun requestPasswordFromUser(
        targetLabel: String,
        deviceName: String,
        errorMessage: String?
    ): Pair<String, Boolean>? {
        val deferred = CompletableDeferred<Pair<String, Boolean>?>()
        passwordDeferred = deferred
        _uiState.update {
            it.copy(pendingPasswordPrompt = PendingPasswordPrompt(targetLabel, deviceName, errorMessage))
        }
        return deferred.await()
    }

    private fun handleControlEvent(
        event: ControlServerEvent,
        control: TlsFramedConnection,
        target: RemoteSessionTarget
    ) {
        when (event) {
            is ControlServerEvent.TargetOsInfo -> {
                _uiState.update { it.copy(targetOsInfo = event.osInfo) }
                saveTargetToRecentHosts(target, currentPeerIdentity?.deviceId.orEmpty(), event.osInfo)
            }
            is ControlServerEvent.Capability -> when (event.code.toInt()) {
                107 -> {
                    hostSupportsCursorSuppression = true
                    applySingleCursorModeIfReady(control)
                }
                111 -> {
                    if (!cursorSyncEnabledSent) {
                        cursorSyncEnabledSent = true
                        control.sendFireAndForget(ControlCommandEncoder.setNativeCursorSync(true))
                    }
                    applySingleCursorModeIfReady(control)
                }
                109 -> {
                    if (!cursorSyncEnabledSent) {
                        cursorSyncEnabledSent = true
                        control.sendFireAndForget(ControlCommandEncoder.setRemoteCursorSync(true))
                    }
                    applySingleCursorModeIfReady(control)
                }
                113 -> _uiState.update { it.copy(remoteDisplayControlSupported = true) }
                115 -> {
                    videoAdaptiveSupported = true
                    control.sendFireAndForget(ControlCommandEncoder.setVideoAdaptiveEnabled(target.isWanRelay))
                }
                160 -> if (target.isWanRelay) control.sendFireAndForget(ControlCommandEncoder.enableUdpVideoRepair())
                165 -> videoFeedbackWindowSupported = true
                169 -> {
                    bandwidthProbeSupported = true
                    if (target.isWanRelay && !didRunInitialProbe) {
                        didRunInitialProbe = true
                        activeProbeSessionId = 1
                        probeBytes = 0L
                        probeFirstChunkMs = 0L
                        control.sendFireAndForget(ControlCommandEncoder.bandwidthProbeRequest(1u, activeProbeSessionId))
                    }
                }
                175 -> {
                    videoTuningSupported = true
                    if (target.isWanRelay && _uiState.value.activeTargetFps > 60) {
                        control.sendFireAndForget(ControlCommandEncoder.setVideoTuning(lockTargetFps = true, highRefresh = true))
                    }
                }
                136 -> {
                    val devId = trustStore.localControllerDeviceId()
                    control.sendFireAndForget(ControlCommandEncoder.controllerIdentity(devId, Build.MODEL.ifBlank { "Android" }))
                }
                185 -> control.sendFireAndForget(ControlCommandEncoder.enableDisplayTopology())
                188 -> _uiState.update { it.copy(hostSupportsUnicodeText = true) }
                190 -> control.sendFireAndForget(ControlCommandEncoder.enableRefreshRate())
                193 -> control.sendFireAndForget(ControlCommandEncoder.enableDpiScale())
                199 -> _uiState.update { it.copy(hostSupportsPrivacyScreen = true) }
                214 -> control.sendFireAndForget(ControlCommandEncoder.requestHardwareProfile())
                217 -> {
                    hostSupportsInstalledApps = true
                    control.sendFireAndForget(ControlCommandEncoder.requestInstalledApps())
                    val appToLaunch = pendingLaunchApp
                    if (appToLaunch != null) {
                        pendingLaunchApp = null
                        launchRemoteApp(appToLaunch)
                    }
                }
            }
            is ControlServerEvent.ServerAv1Capability -> {
                if (preferences.current.av1HardwareDecodeEnabled &&
                    com.interdesk.android.viewer.media.AndroidDeviceCapabilities.isAv1HardwareDecodeSupported()
                ) {
                    control.sendFireAndForget(ControlCommandEncoder.enableAv1Decode())
                    android.util.Log.i("ArcDeckSession", "AV1 capability handshake succeeded, sent cmd=222")
                } else {
                    android.util.Log.i("ArcDeckSession", "Host supports AV1, keeping HEVC/H.264 (pref or hardware unsupported)")
                }
            }
            is ControlServerEvent.InstalledApps -> {
                val peerId = currentPeerIdentity?.deviceId.orEmpty()
                if (peerId.isNotBlank()) trustStore.saveInstalledAppsCache(peerId, event.apps)
                trustStore.saveInstalledAppsCache(target.hostKey, event.apps)
            }
            is ControlServerEvent.HardwareProfile -> {
                if (!event.profile.isEmpty) {
                    val osTag = event.profile.osVersion.ifBlank { _uiState.value.targetOsInfo }
                    saveTargetToRecentHosts(
                        target = target,
                        deviceId = currentPeerIdentity?.deviceId.orEmpty(),
                        osVersionTag = osTag,
                        hardwareProfile = event.profile
                    )
                }
            }
            is ControlServerEvent.RefreshRateHz -> _uiState.update { it.copy(remoteRefreshRateHz = event.hz) }
            is ControlServerEvent.DpiScaleState -> _uiState.update { it.copy(remoteDpiScaleState = event.state) }
            is ControlServerEvent.GamepadCapability -> {
                val ready = (event.flags.toInt() and GamepadCapabilityFlags.VIGEM_READY.toInt()) != 0
                _uiState.update { it.copy(hostSupportsGamepad = ready) }
                if (ready && preferences.current.gamepadPassthroughEnabled) {
                    gamepadManager.start { pkt -> controlConn?.sendFireAndForget(pkt) }
                }
            }
            is ControlServerEvent.GamepadRumble -> {
                gamepadManager.handleRumble(event.slot, event.largeMotor, event.smallMotor)
            }
            is ControlServerEvent.CursorPacket -> {
                runCatching {
                    val pkt = RemoteCursorPacket.decode(event.payload)
                    val vis = RemoteCursorDecoder.fromCursorPacket(pkt, cursorCache)
                    _uiState.update {
                        it.copy(
                            remoteCursorEmbeddedInVideo = pkt.isEmbeddedInVideo,
                            remoteCursorVisual = vis ?: it.remoteCursorVisual
                        )
                    }
                }
            }
            is ControlServerEvent.NativeCursorPacket -> {
                runCatching {
                    val pkt = RemoteNativeCursorPacket.decode(event.payload)
                    val vis = RemoteCursorDecoder.fromNativeCursorPacket(pkt, cursorCache)
                    _uiState.update { it.copy(remoteCursorVisual = vis) }
                }
            }
            is ControlServerEvent.Pong -> {
                val rtt = maxOf(1, (SystemClock.elapsedRealtime() - event.clientTimestamp).toInt())
                if (rtt < 10_000) {
                    rttSamples.addLast(rtt)
                    while (rttSamples.size > 3) rttSamples.removeFirst()
                    val median = rttSamples.sorted()[rttSamples.size / 2]
                    _uiState.update { it.copy(latencyMs = median) }
                }
            }
            is ControlServerEvent.TicketResponse -> {
                val d = pendingTicketRequests.remove(event.requestId)
                if (d != null) {
                    d.complete(event.tickets)
                } else if (event.purpose == SecureChannelPurpose.VIDEO && event.tickets.isNotEmpty()) {
                    synchronized(ticketLock) { videoTicketPool.addAll(event.tickets) }
                }
            }
            is ControlServerEvent.CanvasChanged -> {
                if (event.info.width > 0 && event.info.height > 0) {
                    videoDecoder.updateExpectedSize(event.info.width, event.info.height)
                    _uiState.update { it.copy(canvasWidth = event.info.width, canvasHeight = event.info.height) }
                }
            }
            is ControlServerEvent.DisplayTopology -> {
                _uiState.update {
                    it.copy(monitors = event.snapshot.monitors, activeMonitorSelection = event.snapshot.activeSelection)
                }
            }
            is ControlServerEvent.DisplaySwitchResult -> {
                if (event.result.mode != RemoteDisplaySwitchMode.FAILED) {
                    if (event.result.width > 0 && event.result.height > 0) {
                        videoDecoder.updateExpectedSize(event.result.width, event.result.height)
                        _uiState.update { it.copy(canvasWidth = event.result.width, canvasHeight = event.result.height) }
                    }
                    showToast("分辨率已更新：${event.result.width}×${event.result.height}")
                } else {
                    showToast(event.result.message.ifEmpty { "分辨率切换失败" })
                }
            }
            is ControlServerEvent.BandwidthProbeChunk -> {
                if (event.probeSessionId == activeProbeSessionId && activeProbeSessionId > 0) {
                    if (event.chunkIndex.toInt() == 0) {
                        probeFirstChunkMs = SystemClock.elapsedRealtime()
                        probeBytes = (event.payloadLength + 32).toLong()
                    } else {
                        probeBytes += (event.payloadLength + 32).toLong()
                    }
                    if (event.isFinal) {
                        val dur = maxOf(15L, SystemClock.elapsedRealtime() - probeFirstChunkMs)
                        val bps = (probeBytes * 8L * 1000L) / dur
                        val rtt = maxOf(1, _uiState.value.latencyMs ?: 20)
                        activeProbeSessionId = 0
                        control.sendFireAndForget(
                            ControlCommandEncoder.bandwidthProbeResult(event.probeSessionId, bps, dur.toInt(), rtt, 1u)
                        )
                    }
                }
            }
            else -> Unit
        }
    }

    private suspend fun requestTrustConfirmationFromUser(
        deviceName: String,
        targetLabel: String,
        expectedFingerprint: String,
        actualFingerprint: String
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        trustDeferred = deferred
        _uiState.update {
            it.copy(
                pendingTrustPrompt = PendingTrustPrompt(
                    deviceName = deviceName,
                    targetLabel = targetLabel,
                    expectedFingerprint = expectedFingerprint,
                    actualFingerprint = actualFingerprint
                )
            )
        }
        return deferred.await()
    }

    private fun applySingleCursorModeIfReady(control: TlsFramedConnection, forceResend: Boolean = false) {
        if (!hostSupportsCursorSuppression || !cursorSyncEnabledSent) return
        if (isViewOnlyMode) {
            if (suppressCursorSent || forceResend) {
                suppressCursorSent = false
                _uiState.update { it.copy(isSingleCursorModeActive = false, remoteCursorEmbeddedInVideo = true) }
                control.sendFireAndForget(ControlCommandEncoder.setSuppressCapturedCursor(false))
            }
            return
        }
        if (suppressCursorSent && !forceResend) return
        suppressCursorSent = true
        _uiState.update { it.copy(isSingleCursorModeActive = true, remoteCursorEmbeddedInVideo = false) }
        control.sendFireAndForget(ControlCommandEncoder.setSuppressCapturedCursor(true))
    }

    fun setViewOnlyCursorMode(viewOnly: Boolean) {
        isViewOnlyMode = viewOnly
        val ctrl = controlConn ?: return
        applySingleCursorModeIfReady(ctrl, forceResend = true)
    }

    private fun reassertSingleCursorAfterFirstFrame() {
        val ctrl = controlConn ?: return
        if (!hostSupportsCursorSuppression || !cursorSyncEnabledSent || isViewOnlyMode) return
        // Re-assert immediately on first frame + 400ms later to defeat macOS SCStream.startCapture race
        ctrl.sendFireAndForget(ControlCommandEncoder.setSuppressCapturedCursor(true))
        cursorReassertJob?.cancel()
        cursorReassertJob = scope.launch {
            delay(400L)
            val liveCtrl = controlConn
            if (liveCtrl != null && hostSupportsCursorSuppression && cursorSyncEnabledSent && !isViewOnlyMode) {
                liveCtrl.sendFireAndForget(ControlCommandEncoder.setSuppressCapturedCursor(true))
            }
        }
    }

    // MARK: - Video Streaming (LAN Secure UDP + Rust-FEC + LAN QUIC Upgrade + WAN P2P + TCP V1 Fallback)

    private fun startVideoReceiver(
        target: RemoteSessionTarget,
        material: SecureSessionMaterial,
        peerIdentity: RemoteDeviceCertificateIdentity
    ) {
        videoJob?.cancel()
        quicUpgradeJob?.cancel()
        runCatching { videoUdpSocket?.close() }; videoUdpSocket = null
        runCatching { activeP2pClient?.close() }; activeP2pClient = null
        runCatching { videoTcpConn?.close() }; videoTcpConn = null

        val useUdpOnLan = !target.isWanRelay && _uiState.value.activeTransportMode == VideoTransportMode.SECURE_UDP
        if (useUdpOnLan && target is RemoteSessionTarget.Lan) {
            videoJob = scope.launch { runLanSecureUdpVideo(target.host, material, peerIdentity) }
            // Shadow LAN Rust QUIC upgrade if host advertises QUIC & libinterdesk_ffi.so is present
            if (preferences.current.rustQuicEnabled && InterDeskCore.isFfiAvailable &&
                remoteQuicPort > 0 && remoteQuicFingerprint.length == 64
            ) {
                quicUpgradeJob = scope.launch { attemptLanRustQuicUpgrade(target.host, material) }
            }
        } else {
            videoJob = scope.launch { runTcpV1Video(target, peerIdentity) }
            // Background WAN P2P hole-punch upgrade
            if (target is RemoteSessionTarget.WanRelay && wanRegistry.supportsP2pVideoInput.value) {
                quicUpgradeJob = scope.launch { attemptWanP2pVideoUpgrade(target, material) }
            }
        }
    }

    private suspend fun runLanSecureUdpVideo(
        host: String,
        material: SecureSessionMaterial,
        peerIdentity: RemoteDeviceCertificateIdentity
    ) {
        val crypto = SecureUdpSessionCrypto(material.sessionId, material.generation, material.udpNoncePrefix, material.udpKey)
        val assembler = UdpVideoFrameAssembler()
        val rustReceiver = if (InterDeskCore.isFfiAvailable) runCatching { RustMediaReceiver(1200, true) }.getOrNull() else null
        val advertiseRust = rustReceiver != null
        val serverAddr = InetSocketAddress(InetAddress.getByName(host), SecureChannelPurpose.VIDEO.defaultPort)
        val sock = DatagramSocket().apply { soTimeout = 40 }
        videoUdpSocket = sock
        var firstFrameAt = 0L
        var rustFrameReceived = false
        val startedAt = SystemClock.elapsedRealtime()

        val hbJob = scope.launch {
            while (isActive && !sock.isClosed) {
                runCatching {
                    val hb = crypto.encryptClientHeartbeat(advertiseRustMedia = advertiseRust)
                    sock.send(DatagramPacket(hb, hb.size, serverAddr))
                }
                delay(1_000L)
            }
        }

        val pollJob = if (rustReceiver != null) {
            scope.launch {
                var lastFb = SystemClock.elapsedRealtime()
                while (isActive && !sock.isClosed) {
                    delay(6L)
                    val now = SystemClock.elapsedRealtime()
                    val buildFb = (now - lastFb) >= 500L
                    if (buildFb) lastFb = now
                    val rttUs = ((_uiState.value.latencyMs ?: 10).coerceAtLeast(1) * 1000L)
                    runCatching {
                        rustReceiver.poll(rttUs, buildFb, rttUs)
                        while (true) {
                            val ctrl = rustReceiver.popControl() ?: break
                            val pkt = crypto.encryptClientRustMediaControl(ctrl)
                            sock.send(DatagramPacket(pkt, pkt.size, serverAddr))
                        }
                    }
                }
            }
        } else null

        val recvBuf = ByteArray(2048)
        try {
            val dp = DatagramPacket(recvBuf, recvBuf.size)
            while (scope.isActive && !sock.isClosed) {
                try {
                    dp.length = recvBuf.size
                    sock.receive(dp)
                    val pktBytes = recvBuf.copyOf(dp.length)
                    val dec = crypto.decryptServerPacket(pktBytes) ?: continue
                    if (dec.metadata.type == SecureUdpPacketType.RUST_MEDIA_DATA && rustReceiver != null) {
                        val rttUs = ((_uiState.value.latencyMs ?: 10).coerceAtLeast(1) * 1000L)
                        runCatching {
                            rustReceiver.onDatagram(dec.plaintext, rttUs)
                            while (true) {
                                val frame = rustReceiver.popFrame() ?: break
                                rustFrameReceived = true
                                if (firstFrameAt == 0L) {
                                    firstFrameAt = SystemClock.elapsedRealtime()
                                    _uiState.update { it.copy(rustMediaFecActive = true) }
                                }
                                val codecFlag = VideoCodecFlag.fromRaw(frame.meta.codecFlag.toUByte())
                                    ?: VideoCodecFlag.H264_HARDWARE
                                onEncodedFrameReceived(codecFlag, frame.payload)
                            }
                        }
                    } else {
                        val assembled = assembler.ingest(dec.metadata, dec.plaintext)
                        if (assembled != null) {
                            if (firstFrameAt == 0L) firstFrameAt = SystemClock.elapsedRealtime()
                            val codecFlag = VideoCodecFlag.fromRaw(assembled.codecFlag)
                                ?: VideoCodecFlag.H264_HARDWARE
                            onEncodedFrameReceived(codecFlag, assembled.data)
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // 3s zero-frame fallback from UDP to TCP V1
                    if (firstFrameAt == 0L && SystemClock.elapsedRealtime() - startedAt > 3_200L) {
                        break
                    }
                }
            }
        } catch (_: Exception) {
            // fallback below if still connected
        } finally {
            hbJob.cancel()
            pollJob?.cancel()
            runCatching { rustReceiver?.close() }
            runCatching { sock.close() }
        }

        if (firstFrameAt == 0L && !rustFrameReceived && _uiState.value.phase is SessionPhase.Connected && !rustQuicActiveNow()) {
            _uiState.update { it.copy(activeTransportMode = VideoTransportMode.TCP_V1, routeBadge = SessionRouteBadge.LAN_TCP) }
            runTcpV1Video(RemoteSessionTarget.Lan(host, 50002), peerIdentity)
        }
    }

    private suspend fun attemptLanRustQuicUpgrade(host: String, material: SecureSessionMaterial) {
        delay(600L)
        if (_uiState.value.phase !is SessionPhase.Connected) return
        val rt = runCatching { rustRuntime ?: RustCoreRuntime().also { rustRuntime = it } }.getOrNull() ?: return
        val quicHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        val session = runCatching {
            rt.connectQuic("$quicHost:$remoteQuicPort", remoteQuicFingerprint, timeoutMs = 4_000)
        }.getOrNull() ?: return

        try {
            val authPkt = RustQuicChannelProtocol.buildAuthPacket(material.sessionId, material.generation, material.udpKey)
            session.sendChannelMessage(ChannelKind.CONTROL, authPkt)
            val ack = session.waitChannelMessage(timeoutMs = 3_000)
            if (ack == null || !RustQuicChannelProtocol.isAuthAckPacket(ack.payload)) {
                session.close()
                return
            }
            rustQuicSession = session
            videoJob?.cancel()
            runCatching { videoUdpSocket?.close() }
            _uiState.update {
                it.copy(
                    rustQuicActive = true,
                    routeBadge = SessionRouteBadge.LAN_QUIC,
                    routeDetail = "$quicHost:$remoteQuicPort · QUIC"
                )
            }
            session.sendChannelMessage(ChannelKind.CONTROL, byteArrayOf(RustQuicChannelProtocol.CONTROL_KEY_FRAME_REQUEST.toByte()))
            while (scope.isActive && rustQuicSession === session) {
                val frame = session.waitVideoFrame(timeoutMs = 150)
                if (frame != null) {
                    val codecFlag = VideoCodecFlag.fromRaw(frame.meta.codecFlag.toUByte())
                        ?: VideoCodecFlag.H264_HARDWARE
                    onEncodedFrameReceived(codecFlag, frame.payload)
                }
            }
        } catch (_: Exception) {
            runCatching { session.close() }
            if (rustQuicSession === session) {
                rustQuicSession = null
                _uiState.update { it.copy(rustQuicActive = false, routeBadge = SessionRouteBadge.LAN_UDP) }
                val t = currentTarget
                val m = currentMaterial
                val p = currentPeerIdentity
                if (t != null && m != null && p != null && _uiState.value.phase is SessionPhase.Connected) {
                    startVideoReceiver(t, m, p)
                }
            }
        }
    }

    private suspend fun attemptWanP2pVideoUpgrade(
        target: RemoteSessionTarget.WanRelay,
        material: SecureSessionMaterial
    ) {
        delay(800L)
        if (_uiState.value.phase !is SessionPhase.Connected) return
        _uiState.update { it.copy(routeBadge = SessionRouteBadge.WAN_P2P_PROBING) }
        val p2p = runCatching {
            P2pDirectUdpClient.connectAndPunch(wanRegistry, target.publicId, preferences.current.internetSettings)
        }.getOrNull() ?: run {
            _uiState.update { it.copy(routeBadge = SessionRouteBadge.WAN_RELAY) }
            return
        }

        activeP2pClient = p2p
        val crypto = SecureUdpSessionCrypto(material.sessionId, material.generation, material.udpNoncePrefix, material.udpKey)
        val assembler = UdpVideoFrameAssembler()
        val rustReceiver = if (InterDeskCore.isFfiAvailable) runCatching { RustMediaReceiver(1150, true) }.getOrNull() else null
        var gotFirstP2pFrame = false
        val startedAt = SystemClock.elapsedRealtime()

        val hbJob = scope.launch {
            while (isActive && activeP2pClient === p2p) {
                val hb = crypto.encryptClientHeartbeat(advertiseRustMedia = rustReceiver != null)
                p2p.sendPacket(P2pPacketType.VIDEO_DATA, hb)
                delay(800L)
            }
        }

        try {
            while (scope.isActive && activeP2pClient === p2p) {
                val pkt = p2p.receivePacket(timeoutMs = 50)
                if (pkt == null) {
                    if (!gotFirstP2pFrame && SystemClock.elapsedRealtime() - startedAt > 4_000L) break
                    continue
                }
                if (pkt.packetType == P2pPacketType.PROBE) {
                    p2p.sendPacket(P2pPacketType.PROBE_ACK, pkt.payload)
                    continue
                }
                if (pkt.packetType != P2pPacketType.VIDEO_DATA) continue
                val dec = crypto.decryptServerPacket(pkt.payload) ?: continue
                if (dec.metadata.type == SecureUdpPacketType.RUST_MEDIA_DATA && rustReceiver != null) {
                    val rttUs = ((_uiState.value.latencyMs ?: p2p.initialRttMs).coerceAtLeast(1) * 1000L)
                    runCatching {
                        rustReceiver.onDatagram(dec.plaintext, rttUs)
                        while (true) {
                            val frame = rustReceiver.popFrame() ?: break
                            if (!gotFirstP2pFrame) {
                                gotFirstP2pFrame = true
                                videoJob?.cancel()
                                runCatching { videoTcpConn?.close() }
                                _uiState.update {
                                    it.copy(
                                        routeBadge = SessionRouteBadge.WAN_P2P,
                                        routeDetail = p2p.peerEndpointDisplay,
                                        rustMediaFecActive = true
                                    )
                                }
                            }
                            val cf = VideoCodecFlag.fromRaw(frame.meta.codecFlag.toUByte()) ?: VideoCodecFlag.H264_HARDWARE
                            onEncodedFrameReceived(cf, frame.payload)
                        }
                    }
                } else {
                    val assembled = assembler.ingest(dec.metadata, dec.plaintext) ?: continue
                    if (!gotFirstP2pFrame) {
                        gotFirstP2pFrame = true
                        videoJob?.cancel()
                        runCatching { videoTcpConn?.close() }
                        _uiState.update {
                            it.copy(
                                routeBadge = SessionRouteBadge.WAN_P2P,
                                routeDetail = p2p.peerEndpointDisplay
                            )
                        }
                    }
                    val cf = VideoCodecFlag.fromRaw(assembled.codecFlag) ?: VideoCodecFlag.H264_HARDWARE
                    onEncodedFrameReceived(cf, assembled.data)
                }
            }
        } catch (_: Exception) {
            // Fall back to TCP relay if P2P dropped after taking over
        } finally {
            hbJob.cancel()
            runCatching { rustReceiver?.close() }
            runCatching { p2p.close() }
            if (activeP2pClient === p2p) activeP2pClient = null
        }

        if (gotFirstP2pFrame && _uiState.value.phase is SessionPhase.Connected) {
            val peer = currentPeerIdentity ?: return
            _uiState.update { it.copy(routeBadge = SessionRouteBadge.WAN_RELAY, rustMediaFecActive = false) }
            videoJob = scope.launch { runTcpV1Video(target, peer) }
        } else if (!gotFirstP2pFrame && _uiState.value.phase is SessionPhase.Connected) {
            _uiState.update { it.copy(routeBadge = SessionRouteBadge.WAN_RELAY) }
        }
    }

    private suspend fun runTcpV1Video(
        target: RemoteSessionTarget,
        peerIdentity: RemoteDeviceCertificateIdentity
    ) {
        try {
            val conn = openAuthenticatedSubchannel(SecureChannelPurpose.VIDEO)
            videoTcpConn = conn
            requestKeyFrame()
            while (scope.isActive && videoTcpConn === conn) {
                val frame = TcpVideoV1Frame.read(conn)
                onEncodedFrameReceived(frame.codecFlag, frame.payload)
            }
        } catch (_: Exception) {
            // Subchannel closed or superseded by P2P/QUIC
        }
    }

    private fun onEncodedFrameReceived(codecFlag: VideoCodecFlag, payload: ByteArray) {
        lastVideoFrameMs = SystemClock.elapsedRealtime()
        videoDecoder.submitEncodedFrame(codecFlag, payload)

        val frames = frameCountWindow.incrementAndGet()
        val bytes = byteCountWindow.addAndGet(payload.size.toLong())
        val total = totalBytes.addAndGet(payload.size.toLong())

        val now = SystemClock.elapsedRealtime()
        val elapsedMs = now - statsWindowStartMs
        if (elapsedMs >= 1_000L) {
            val fps = ((frames * 1000L) / elapsedMs).toInt()
            val mbps = (bytes * 8.0) / (elapsedMs * 1000.0)
            frameCountWindow.set(0)
            byteCountWindow.set(0)
            statsWindowStartMs = now
            val (decW, decH) = videoDecoder.decodedSize.value
            _uiState.update {
                it.copy(
                    activeCodecName = codecFlag.displayName,
                    currentFps = fps,
                    bandwidthMbps = mbps,
                    totalTrafficBytes = total,
                    canvasWidth = if (decW > 0) decW else it.canvasWidth,
                    canvasHeight = if (decH > 0) decH else it.canvasHeight
                )
            }
            // Report WAN adaptive feedback to host
            if (videoAdaptiveSupported && _uiState.value.isWanRelaySession) {
                val seq = feedbackSeq.incrementAndGet()
                val pkt = ControlCommandEncoder.videoAdaptiveFeedback(
                    peerRttMs = _uiState.value.latencyMs ?: 25,
                    receiveBitrateBps = (mbps * 1_000_000.0).toLong(),
                    presentedFps = fps,
                    packetLossPercent = 0.0,
                    receiverEpoch = if (videoFeedbackWindowSupported) 1L else null,
                    sampleSequence = if (videoFeedbackWindowSupported) seq else null
                )
                controlConn?.sendFireAndForget(pkt)
            }
        }
    }

    private fun rustQuicActiveNow(): Boolean = rustQuicSession != null

    // MARK: - Auxiliary Channels (Clipboard TCP 50004 & System Audio TCP 50006)

    private fun startAuxiliaryChannels(
        target: RemoteSessionTarget,
        material: SecureSessionMaterial,
        peerIdentity: RemoteDeviceCertificateIdentity
    ) {
        clipboardJob = scope.launch {
            if (target.isWanRelay) delay(1_200L)
            runClipboardLoop()
        }
        if (_uiState.value.hostSupportsSystemAudio && _uiState.value.remoteAudioEnabled) {
            startSystemAudioChannel()
        }
    }

    private suspend fun runClipboardLoop() {
        try {
            val conn = openAuthenticatedSubchannel(SecureChannelPurpose.CLIPBOARD)
            clipboardConn = conn
            conn.send(byteArrayOf(ClipboardProtocol.PERSISTENT_CLIPBOARD_COMMAND.toByte()))
            _uiState.update { it.copy(clipboardConnected = true) }
            registerClipboardListener()
            while (scope.isActive && clipboardConn === conn) {
                val frame = ClipboardProtocol.readFrameSkippingOversized(conn)
                if (frame.messageType == ClipboardMessageType.CLIPBOARD_OFFER && frame.payload.isNotEmpty()) {
                    val snap = runCatching { ClipboardProtocol.decodeTextSnapshot(frame.payload) }.getOrNull()
                    val text = snap?.text
                    if (!text.isNullOrEmpty() && snap.originSessionId != localClipboardSessionId) {
                        _uiState.update { it.copy(lastRemoteClipboardText = text) }
                        if (preferences.current.autoSyncClipboard && text != lastSyncedClipboardText) {
                            lastSyncedClipboardText = text
                            runCatching {
                                val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("ArcDeck", text))
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
            _uiState.update { it.copy(clipboardConnected = false) }
        }
    }

    private fun registerClipboardListener() {
        if (clipboardListenerRegistered) return
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.addPrimaryClipChangedListener(systemClipboardListener)
            clipboardListenerRegistered = true
        }
    }

    private fun unregisterClipboardListener() {
        if (!clipboardListenerRegistered) return
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.removePrimaryClipChangedListener(systemClipboardListener)
        }
        clipboardListenerRegistered = false
    }

    fun reconnectClipboardChannel() {
        if (_uiState.value.phase !is SessionPhase.Connected) return
        clipboardJob?.cancel()
        runCatching { clipboardConn?.close() }
        clipboardConn = null
        _uiState.update { it.copy(clipboardConnected = false) }
        clipboardJob = scope.launch { runClipboardLoop() }
        showToast("正在重连剪贴板通道…")
    }

    fun copyRemoteClipboardToLocal() {
        val text = _uiState.value.lastRemoteClipboardText
        if (text.isEmpty()) {
            showToast("暂未收到远端文本剪贴板")
            return
        }
        lastSyncedClipboardText = text
        runCatching {
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("ArcDeck", text))
        }
        showToast("已拉取远端剪贴板到本机")
    }

    fun syncLocalClipboardIfChanged(showFeedback: Boolean = false) {
        if (!preferences.current.autoSyncClipboard || !_uiState.value.clipboardConnected) return
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val text = runCatching { cm.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString() }.getOrNull().orEmpty()
        if (text.isEmpty() || text == lastSyncedClipboardText) return
        sendTextToRemoteClipboard(text, showFeedback = showFeedback)
    }

    fun sendLocalClipboardToRemote() {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(appContext)?.toString() }.getOrNull().orEmpty()
        if (text.isEmpty()) {
            showToast("本机剪贴板为空")
            return
        }
        if (clipboardConn == null || !_uiState.value.clipboardConnected) {
            showToast("剪贴板通道正在重连，请稍候…")
            reconnectClipboardChannel()
            return
        }
        sendTextToRemoteClipboard(text, showFeedback = true)
    }

    private fun sendTextToRemoteClipboard(text: String, showFeedback: Boolean) {
        val conn = clipboardConn
        if (conn == null || !_uiState.value.clipboardConnected) {
            if (showFeedback) showToast("剪贴板通道未就绪")
            return
        }
        val normalized = if (_uiState.value.isMacHost) text.replace("\r\n", "\n")
        else text.replace("\r\n", "\n").replace("\n", "\r\n")
        val payload = ClipboardProtocol.encodeTextSnapshot(normalized, localClipboardSessionId, DotNetTime.utcTicksFromInstant())
        val wire = ClipboardProtocol.encodeFrame(ClipboardFrame(ClipboardMessageType.CLIPBOARD_OFFER, payload = payload))
        lastSyncedClipboardText = text
        conn.sendFireAndForget(wire)
        if (showFeedback) showToast(if (_uiState.value.isMacHost) "已发送剪贴板到 Mac" else "已发送剪贴板到 Windows")
    }

    fun toggleRemoteAudio() {
        val next = !_uiState.value.remoteAudioEnabled
        preferences.update { it.copy(remoteAudioEnabled = next) }
        _uiState.update { it.copy(remoteAudioEnabled = next) }
        if (next) {
            startSystemAudioChannel()
            showToast("已开启远端声音")
        } else {
            audioJob?.cancel()
            audioJob = null
            runCatching { audioConn?.close() }
            audioConn = null
            audioPlayer.stop()
            _uiState.update { it.copy(remoteAudioConnected = false) }
            showToast("已关闭远端声音")
        }
    }

    private fun startSystemAudioChannel() {
        if (!_uiState.value.hostSupportsSystemAudio) return
        audioJob?.cancel()
        audioJob = scope.launch {
            try {
                val conn = openAuthenticatedSubchannel(SecureChannelPurpose.AUDIO)
                audioConn = conn
                SystemAudioProtocol.readFormat(conn)
                audioPlayer.start()
                _uiState.update { it.copy(remoteAudioConnected = true) }
                while (scope.isActive && audioConn === conn) {
                    val pkt = SystemAudioProtocol.readFrame(conn)
                    audioPlayer.enqueueOpusPacket(pkt)
                }
            } catch (_: Exception) {
                audioPlayer.stop()
                _uiState.update { it.copy(remoteAudioConnected = false) }
            }
        }
    }

    fun toggleVoiceUplink(mode: VoiceUplinkTargetMode = _uiState.value.voiceUplinkTargetMode) {
        if (_uiState.value.isVoiceUplinkActive) {
            stopVoiceUplink(showToast = true)
            return
        }
        preferences.update { it.copy(voiceUplinkTargetMode = mode) }
        _uiState.update { it.copy(voiceUplinkTargetMode = mode, voiceUplinkStatusText = "正在建立语音通道…") }
        scope.launch {
            try {
                val conn = openAuthenticatedSubchannel(SecureChannelPurpose.AUDIO)
                val client = VoiceUplinkClient()
                client.onInputLevelChanged = { level -> _uiState.update { it.copy(voiceUplinkLevel = level) } }
                client.onClosed = {
                    if (voiceUplinkClient === client) {
                        voiceUplinkClient = null
                        _uiState.update {
                            it.copy(isVoiceUplinkActive = false, voiceUplinkMuted = false, voiceUplinkLevel = 0f, voiceUplinkStatusText = "")
                        }
                    }
                }
                voiceUplinkClient = client
                val ack = client.start(conn, mode)
                val route = ack.deviceName.ifEmpty { ack.effectiveMode.displayName }
                _uiState.update {
                    it.copy(isVoiceUplinkActive = true, voiceUplinkMuted = false, voiceUplinkStatusText = route)
                }
                showToast("语音通话已开启")
            } catch (e: Exception) {
                stopVoiceUplink(showToast = false)
                showToast("语音开启失败：${e.message}")
            }
        }
    }

    fun setVoiceUplinkMuted(muted: Boolean) {
        voiceUplinkClient?.setMuted(muted)
        _uiState.update { it.copy(voiceUplinkMuted = muted, voiceUplinkLevel = if (muted) 0f else it.voiceUplinkLevel) }
    }

    fun stopVoiceUplink(showToast: Boolean) {
        val wasActive = _uiState.value.isVoiceUplinkActive || voiceUplinkClient != null
        val client = voiceUplinkClient
        voiceUplinkClient = null
        client?.stop()
        _uiState.update {
            it.copy(isVoiceUplinkActive = false, voiceUplinkMuted = false, voiceUplinkLevel = 0f, voiceUplinkStatusText = "")
        }
        if (wasActive && showToast) showToast("已关闭语音通话")
    }

    fun attachFileTransfer() {
        fileTransferClient.attach(
            opener = { openAuthenticatedSubchannel(SecureChannelPurpose.FILE) },
            onRecoverSession = { recoverControlSessionForSubchannel() }
        )
    }

    // MARK: - Subchannel Opener & Tickets

    suspend fun openAuthenticatedSubchannel(purpose: SecureChannelPurpose): TlsFramedConnection {
        val target = currentTarget ?: throw InterDeskProtocolException.InvalidPayload("远控会话未就绪")
        val peer = currentPeerIdentity ?: throw InterDeskProtocolException.InvalidPayload("远端证书未就绪")
        val ticket = nextTicket(purpose)
        val conn = openSecureChannel(target, purpose, expectedIdentity = peer)
        return try {
            conn.send(SecureControlProtocol.encodeChannelHandshakeRequest(purpose, ticket))
            val resp = SecureControlProtocol.readChannelHandshakeResponse(conn)
            if (!resp.accepted) {
                throw InterDeskProtocolException.ChannelRejected(resp.message.ifEmpty { "子通道票据被拒绝" })
            }
            conn
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }

    private suspend fun openSecureChannel(
        target: RemoteSessionTarget,
        purpose: SecureChannelPurpose,
        expectedIdentity: RemoteDeviceCertificateIdentity?
    ): TlsFramedConnection = when (target) {
        is RemoteSessionTarget.Lan -> {
            // Fast dial timeout during host-update polling (2.5s) or when a WAN fallback route exists (3s)
            val hasWanFallback = purpose == SecureChannelPurpose.CONTROL &&
                target.fallbackPublicId.filter { it.isDigit() }.length == 10
            val dialTimeoutMs = when {
                isHostUpdating && purpose == SecureChannelPurpose.CONTROL -> 2_500
                hasWanFallback -> 3_000
                else -> 10_000
            }
            TlsFramedConnection.connect(
                host = target.host,
                port = if (purpose == SecureChannelPurpose.CONTROL) target.port else purpose.defaultPort,
                purpose = purpose,
                expectedIdentity = expectedIdentity,
                timeoutMs = dialTimeoutMs
            )
        }
        is RemoteSessionTarget.WanRelay -> {
            val relayPurpose = when (purpose) {
                SecureChannelPurpose.CONTROL -> RelayPurpose.CONTROL
                SecureChannelPurpose.VIDEO -> RelayPurpose.VIDEO_TCP
                SecureChannelPurpose.FILE -> RelayPurpose.FILE
                SecureChannelPurpose.CLIPBOARD -> RelayPurpose.CLIPBOARD
                SecureChannelPurpose.AUDIO -> RelayPurpose.AUDIO_TCP
            }
            val relayTimeoutMs = if (isHostUpdating && purpose == SecureChannelPurpose.CONTROL) 5_000L else 10_000L
            val tunnel = wanRegistry.openRelayTunnel(target.publicId, relayPurpose, timeoutMs = relayTimeoutMs)
            TlsFramedConnection.connect(
                host = "127.0.0.1",
                port = tunnel.localPort,
                purpose = purpose,
                expectedIdentity = expectedIdentity,
                expectedDeviceId = tunnel.expectedTargetDeviceId.ifEmpty { null },
                onClose = { tunnel.close() }
            )
        }
    }

    private suspend fun nextTicket(purpose: SecureChannelPurpose): String {
        val pool = when (purpose) {
            SecureChannelPurpose.VIDEO -> videoTicketPool
            SecureChannelPurpose.FILE -> fileTicketPool
            SecureChannelPurpose.CLIPBOARD -> clipboardTicketPool
            SecureChannelPurpose.AUDIO -> audioTicketPool
            SecureChannelPurpose.CONTROL -> throw InterDeskProtocolException.InvalidPayload("控制通道不使用票据")
        }
        synchronized(ticketLock) {
            if (pool.isNotEmpty()) return pool.removeFirst()
        }
        val ctrl = controlConn ?: throw InterDeskProtocolException.InvalidPayload("控制通道未连接")
        val reqId = ticketReqSeq.incrementAndGet()
        val deferred = CompletableDeferred<List<String>>()
        pendingTicketRequests[reqId] = deferred
        return try {
            ctrl.send(SecureControlProtocol.encodeTicketRequest(reqId, purpose, 2))
            val tickets = withTimeout(6_000L) { deferred.await() }
            if (tickets.isEmpty()) throw InterDeskProtocolException.InvalidPayload("远端未签发子通道票据")
            synchronized(ticketLock) {
                for (i in 1 until tickets.size) pool.addLast(tickets[i])
            }
            tickets.first()
        } finally {
            pendingTicketRequests.remove(reqId)
        }
    }

    private fun startPingLoop(control: TlsFramedConnection) {
        pingJob?.cancel()
        pingJob = scope.launch {
            while (isActive) {
                if (!isAppInBackground && _uiState.value.phase is SessionPhase.Connected) {
                    val seq = pingSeq.incrementAndGet()
                    control.sendFireAndForget(ControlCommandEncoder.ping(seq, SystemClock.elapsedRealtime()))
                }
                delay(2_500L)
            }
        }
    }

    private fun sendImmediateProbeAndKeyFrame() {
        val ctrl = controlConn ?: return
        ctrl.sendFireAndForget(ControlCommandEncoder.ping(pingSeq.incrementAndGet(), SystemClock.elapsedRealtime()))
        ctrl.sendFireAndForget(
            SecureControlProtocol.encodeTicketRequest(ticketReqSeq.incrementAndGet(), SecureChannelPurpose.VIDEO, 1)
        )
        ctrl.sendFireAndForget(ControlCommandEncoder.requestKeyFrame())
    }

    // MARK: - Input, Display, & Live Session Commands

    fun requestKeyFrame() {
        controlConn?.sendFireAndForget(ControlCommandEncoder.requestKeyFrame())
        rustQuicSession?.let { q ->
            runCatching {
                q.sendChannelMessage(ChannelKind.CONTROL, byteArrayOf(RustQuicChannelProtocol.CONTROL_KEY_FRAME_REQUEST.toByte()))
            }
        }
    }

    fun sendMouseMove(normalizedX: Float, normalizedY: Float) {
        val x = normalizedX.coerceIn(0f, 1f)
        val y = normalizedY.coerceIn(0f, 1f)
        lastPointerX = x
        lastPointerY = y
        val minIntervalMs = if (_uiState.value.isWanRelaySession && _uiState.value.routeBadge == SessionRouteBadge.WAN_RELAY) 16L else 12L
        var sendNow = false
        var delayMs = 0L
        synchronized(mouseMoveLock) {
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - lastMouseMoveMs
            if (elapsed >= minIntervalMs) {
                lastMouseMoveMs = now
                pendingMouseMove = null
                mouseMoveFlushJob?.cancel()
                mouseMoveFlushJob = null
                sendNow = true
            } else {
                pendingMouseMove = x to y
                delayMs = (minIntervalMs - elapsed).coerceAtLeast(2L)
                if (mouseMoveFlushJob == null || mouseMoveFlushJob?.isActive != true) {
                    mouseMoveFlushJob = scope.launch {
                        delay(delayMs)
                        flushPendingMouseMove()
                    }
                }
            }
        }
        if (sendNow) {
            sendLowLatencyControl(ControlCommandEncoder.mouseMove(x, y), 0u, x, y)
        }
    }

    fun flushPendingMouseMove() {
        val toSend: Pair<Float, Float>? = synchronized(mouseMoveLock) {
            val p = pendingMouseMove
            pendingMouseMove = null
            mouseMoveFlushJob?.cancel()
            mouseMoveFlushJob = null
            if (p != null) lastMouseMoveMs = SystemClock.elapsedRealtime()
            p
        }
        if (toSend != null) {
            sendLowLatencyControl(ControlCommandEncoder.mouseMove(toSend.first, toSend.second), 0u, toSend.first, toSend.second)
        }
    }

    fun sendMouseLeftDown(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseLeftDown(x, y), 1u, x, y)
    }

    fun sendMouseLeftUp(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseLeftUp(x, y), 2u, x, y)
    }

    fun sendMouseRightDown(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseRightDown(x, y), 3u, x, y)
    }

    fun sendMouseRightUp(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseRightUp(x, y), 4u, x, y)
    }

    fun sendMouseMiddleDown(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseMiddleDown(x, y), 8u, x, y)
    }

    fun sendMouseMiddleUp(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        sendLowLatencyControl(ControlCommandEncoder.mouseMiddleUp(x, y), 9u, x, y)
    }

    fun sendMouseLeftClick(x: Float = lastPointerX, y: Float = lastPointerY) {
        sendMouseLeftDown(x, y)
        sendMouseLeftUp(x, y)
    }

    fun sendMouseRightClick(x: Float = lastPointerX, y: Float = lastPointerY) {
        sendMouseRightDown(x, y)
        sendMouseRightUp(x, y)
    }

    fun sendMouseMiddleClick(x: Float = lastPointerX, y: Float = lastPointerY) {
        sendMouseMiddleDown(x, y)
        sendMouseMiddleUp(x, y)
    }

    fun sendMouseXButton1Click(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        controlConn?.sendFireAndForget(ControlCommandEncoder.mouseXButton1Down(x, y) + ControlCommandEncoder.mouseXButton1Up(x, y))
    }

    fun sendMouseXButton2Click(x: Float = lastPointerX, y: Float = lastPointerY) {
        flushPendingMouseMove()
        controlConn?.sendFireAndForget(ControlCommandEncoder.mouseXButton2Down(x, y) + ControlCommandEncoder.mouseXButton2Up(x, y))
    }

    fun sendMouseWheel(delta: Int) {
        flushPendingMouseMove()
        val scaled = ExtendedMouseWheelPolicy.scaleWheelDelta(delta, preferences.current.mouseWheelSpeedPercent)
        if (scaled == 0) return
        controlConn?.sendFireAndForget(ControlCommandEncoder.mouseWheel(scaled))
    }

    fun sendMouseHorizontalWheel(delta: Int) {
        flushPendingMouseMove()
        val scaled = ExtendedMouseWheelPolicy.scaleWheelDelta(delta, preferences.current.mouseWheelSpeedPercent)
        if (scaled == 0) return
        controlConn?.sendFireAndForget(ControlCommandEncoder.mouseHorizontalWheel(scaled))
    }

    fun sendKeyDown(vkCode: UByte) {
        synchronized(keyQueueLock) { manualPressedKeys.add(vkCode) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.keyDown(vkCode))
    }

    fun sendKeyUp(vkCode: UByte) {
        synchronized(keyQueueLock) { manualPressedKeys.remove(vkCode) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.keyUp(vkCode))
    }

    /**
     * Releases tracked pressed keys cleanly (reverse order: Win -> Alt -> Shift -> Ctrl).
     * By default `includeAutomated = false` so closing the keyboard does NOT abort an in-flight
     * automated `Ctrl+V` clipboard paste sequence.
     */
    fun releaseAllTrackedKeys(includeAutomated: Boolean = false) {
        val toRelease = ArrayList<UByte>()
        synchronized(keyQueueLock) {
            toRelease.addAll(manualPressedKeys.reversed())
            manualPressedKeys.clear()
            if (includeAutomated) {
                pendingKeyOps.clear()
                keyDrainJob?.cancel()
                keyDrainJob = null
                toRelease.addAll(automatedPressedKeys.reversed())
                automatedPressedKeys.clear()
            }
        }
        val ctrl = controlConn ?: return
        for (vk in toRelease.distinct()) {
            ctrl.sendFireAndForget(ControlCommandEncoder.keyUp(vk))
        }
    }

    /**
     * Strict serialized keyboard dispatch queue matching iOS timing:
     * - Single tap: keyDown(vk) -> 16ms -> keyUp(vk) -> (10ms if queued)
     * - Combo: keyDown(mods) -> 28ms -> keyDown(vk) -> 30ms -> keyUp(vk) -> 22ms -> reverse keyUp(mods) -> (12ms if queued)
     * - Backspace/Delete pile-up cap: max 6 queued entries so lifting finger stops deleting immediately.
     */
    fun sendKeyCombo(modifiers: List<UByte>, vkCode: UByte) {
        if (controlConn == null) return
        synchronized(keyQueueLock) {
            if (modifiers.isEmpty() && (vkCode == WindowsVirtualKey.BACKSPACE || vkCode == WindowsVirtualKey.DELETE)) {
                val queuedDeletes = pendingKeyOps.count {
                    it.modifiers.isEmpty() && (it.vkCode == WindowsVirtualKey.BACKSPACE || it.vkCode == WindowsVirtualKey.DELETE)
                }
                if (queuedDeletes >= 6) return
            }
            pendingKeyOps.addLast(KeySequenceOp(modifiers, vkCode))
            if (keyDrainJob == null || keyDrainJob?.isActive != true) {
                keyDrainJob = scope.launch { drainKeySequenceQueue() }
            }
        }
    }

    private suspend fun drainKeySequenceQueue() {
        while (scope.isActive) {
            val op: KeySequenceOp = synchronized(keyQueueLock) {
                if (pendingKeyOps.isEmpty()) {
                    keyDrainJob = null
                    return
                }
                pendingKeyOps.removeFirst()
            }
            val ctrl = controlConn ?: return
            if (op.modifiers.isEmpty()) {
                ctrl.sendFireAndForget(ControlCommandEncoder.keyDown(op.vkCode))
                delay(16L)
                controlConn?.sendFireAndForget(ControlCommandEncoder.keyUp(op.vkCode))
                val hasMore = synchronized(keyQueueLock) { pendingKeyOps.isNotEmpty() }
                if (hasMore) delay(10L)
            } else {
                synchronized(keyQueueLock) { automatedPressedKeys.addAll(op.modifiers) }
                for (m in op.modifiers) {
                    ctrl.sendFireAndForget(ControlCommandEncoder.keyDown(m))
                }
                delay(28L)
                controlConn?.sendFireAndForget(ControlCommandEncoder.keyDown(op.vkCode))
                delay(30L)
                controlConn?.sendFireAndForget(ControlCommandEncoder.keyUp(op.vkCode))
                delay(22L)
                for (m in op.modifiers.reversed()) {
                    controlConn?.sendFireAndForget(ControlCommandEncoder.keyUp(m))
                    synchronized(keyQueueLock) { automatedPressedKeys.remove(m) }
                }
                val hasMore = synchronized(keyQueueLock) { pendingKeyOps.isNotEmpty() }
                if (hasMore) delay(12L)
            }
        }
    }

    /**
     * Sends arbitrary Unicode/Chinese/English text inline to the remote host:
     * - Splits embedded `\n` / `\r` into hardware `ENTER` keys and `\t` into `TAB` keys
     * - When host advertises capability 188, sends UTF-8 bursts via `cmd = 189` (chunked <= 512 chars)
     * - Automatically falls back to ASCII VK typing (respecting `imePreferDirectInput`) or clipboard paste on older hosts.
     */
    fun sendTextDirect(text: String) {
        if (text.isEmpty() || controlConn == null) return
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        var segStart = 0
        for (i in normalized.indices) {
            val ch = normalized[i]
            if (ch == '\n' || ch == '\t') {
                if (i > segStart) {
                    dispatchPlainTextSegment(normalized.substring(segStart, i))
                }
                sendKeyCombo(emptyList(), if (ch == '\n') WindowsVirtualKey.ENTER else WindowsVirtualKey.TAB)
                segStart = i + 1
            }
        }
        if (segStart < normalized.length) {
            dispatchPlainTextSegment(normalized.substring(segStart))
        }
    }

    private fun dispatchPlainTextSegment(segment: String) {
        if (segment.isEmpty()) return
        val ctrl = controlConn ?: return
        if (_uiState.value.hostSupportsUnicodeText) {
            var start = 0
            while (start < segment.length) {
                val end = minOf(start + 512, segment.length)
                val chunk = segment.substring(start, end)
                ControlCommandEncoder.unicodeText(chunk)?.let { ctrl.sendFireAndForget(it) }
                start = end
            }
            return
        }
        val preferDirect = preferences.current.imePreferDirectInput
        val allAsciiMappable = preferDirect && segment.all { WindowsVirtualKey.keyStrokeFor(it) != null }
        if (allAsciiMappable) {
            for (ch in segment) {
                val ks = WindowsVirtualKey.keyStrokeFor(ch) ?: continue
                val mods = if (ks.requiresShift) listOf(WindowsVirtualKey.SHIFT) else emptyList()
                sendKeyCombo(mods, ks.vkCode)
            }
        } else {
            sendTextToRemoteClipboard(segment, showFeedback = false)
            scope.launch {
                delay(120L)
                val pasteMod = if (_uiState.value.isMacHost && !macPasteUsesControl) WindowsVirtualKey.LEFT_WIN else WindowsVirtualKey.CONTROL
                sendKeyCombo(listOf(pasteMod), 0x56u)
            }
        }
    }

    private fun sendLowLatencyControl(tcpBytes: ByteArray, quicCmd: UByte, x: Float, y: Float) {
        val q = rustQuicSession
        if (q != null) {
            val encoded = RustQuicChannelProtocol.encodeInputControlMessage(quicCmd, x, y)
            if (encoded != null && runCatching { q.sendChannelMessage(ChannelKind.CONTROL, encoded) }.isSuccess) {
                return
            }
        }
        controlConn?.sendFireAndForget(tcpBytes)
    }

    fun switchQualityPreset(preset: VideoQualityPreset) {
        preferences.update { it.copy(defaultQualityPreset = preset) }
        _uiState.update { it.copy(activeQualityPreset = preset) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.setTargetSize(preset.targetWidth, preset.targetHeight))
        requestKeyFrame()
        showToast("画质已切换：${preset.displayName}")
    }

    fun switchDecoderMode(mode: VideoDecoderMode) {
        preferences.update { it.copy(defaultDecoderMode = mode) }
        _uiState.update { it.copy(activeDecoderMode = mode) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.setDecoderMode(mode))
        requestKeyFrame()
        showToast("编码已切换：${mode.displayName}")
    }

    fun switchTargetFps(fps: Int) {
        preferences.update { it.copy(defaultTargetFps = fps) }
        _uiState.update { it.copy(activeTargetFps = fps) }
        videoDecoder.setDesiredTargetFps(fps)
        if (videoAdaptiveSupported) {
            controlConn?.sendFireAndForget(ControlCommandEncoder.setVideoAdaptiveEnabled(_uiState.value.isWanRelaySession))
        }
        if (_uiState.value.isWanRelaySession && videoTuningSupported) {
            controlConn?.sendFireAndForget(ControlCommandEncoder.setVideoTuning(lockTargetFps = fps > 60, highRefresh = fps > 60))
        }
        controlConn?.sendFireAndForget(ControlCommandEncoder.setTargetFps(fps))
        showToast("目标帧率已设为 $fps FPS")
    }

    fun switchTransportMode(mode: VideoTransportMode) {
        if (_uiState.value.isWanRelaySession && mode == VideoTransportMode.SECURE_UDP) {
            showToast("外网中继模式已自动使用 TCP 加密视频隧道")
            return
        }
        if (mode == _uiState.value.activeTransportMode) return
        val target = currentTarget ?: return
        val material = currentMaterial ?: return
        val peer = currentPeerIdentity ?: return
        preferences.update { it.copy(defaultTransportMode = mode) }
        _uiState.update {
            it.copy(
                activeTransportMode = mode,
                routeBadge = if (mode == VideoTransportMode.SECURE_UDP) SessionRouteBadge.LAN_UDP else SessionRouteBadge.LAN_TCP
            )
        }
        videoDecoder.reset()
        startVideoReceiver(target, material, peer)
        requestKeyFrame()
        showToast("视频通路已切换：${mode.displayName}")
    }

    fun selectMonitor(index: Int) {
        _uiState.update { it.copy(activeMonitorSelection = index) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.selectMonitor(index))
        requestKeyFrame()
    }

    fun switchRemoteResolution(width: Int, height: Int, forceVirtual: Boolean = false) {
        controlConn?.sendFireAndForget(
            ControlCommandEncoder.requestDisplaySwitch(displaySwitchSeq.incrementAndGet(), width, height, forceVirtual)
        )
        showToast("正在切换远端分辨率 ${width}×${height}…")
    }

    fun restoreRemoteResolution() {
        controlConn?.sendFireAndForget(ControlCommandEncoder.requestDisplayRestore(displaySwitchSeq.incrementAndGet()))
        showToast("正在恢复原始分辨率…")
    }

    fun setRemoteDpiScale(percent: Int) {
        controlConn?.sendFireAndForget(ControlCommandEncoder.setDpiScale(percent))
        showToast("已请求切换缩放为 $percent%")
    }

    fun togglePrivacyScreen() {
        if (!_uiState.value.hostSupportsPrivacyScreen) {
            showToast("当前被控端不支持隐私黑屏")
            return
        }
        val next = !_uiState.value.privacyScreenEnabled
        _uiState.update { it.copy(privacyScreenEnabled = next) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.setPrivacyScreenEnabled(next))
        showToast(if (next) "已开启隐私黑屏" else "已关闭隐私黑屏")
    }

    fun setLocalInputBlocked(blocked: Boolean) {
        _uiState.update { it.copy(localInputBlocked = blocked) }
        controlConn?.sendFireAndForget(ControlCommandEncoder.setBlockLocalInput(blocked))
        showToast(if (blocked) "已屏蔽远端键鼠" else "已恢复远端键鼠")
    }

    fun sendCtrlAltDel() {
        controlConn?.sendFireAndForget(ControlCommandEncoder.sendCtrlAltDel())
        showToast("已发送 Ctrl+Alt+Del")
    }

    fun lockRemoteComputer() {
        controlConn?.sendFireAndForget(ControlCommandEncoder.lockComputer())
        showToast("已锁定远端电脑")
    }

    fun restartRemoteComputer() {
        pendingHostRebootArmedUntilMs = SystemClock.elapsedRealtime() + 20_000L
        controlConn?.sendFireAndForget(ControlCommandEncoder.restartComputer())
        showToast("已发送重启指令，重启期间将自动等待重连")
    }

    fun shutdownRemoteComputer() {
        controlConn?.sendFireAndForget(ControlCommandEncoder.shutdownComputer())
        showToast("已发送关机指令")
    }

    fun launchRemoteApp(app: RemoteAppEntry) {
        val ctrl = controlConn ?: return
        ctrl.sendFireAndForget(
            ControlCommandEncoder.launchRemoteApp(
                LaunchRemoteAppRequest(
                    id = app.stableId,
                    launchTarget = app.launchTarget,
                    arguments = app.arguments
                )
            )
        )
        showToast("正在启动 ${app.name}…")
    }

    fun showToast(message: String) {
        toastJob?.cancel()
        _uiState.update { it.copy(toastMessage = message) }
        toastJob = scope.launch {
            delay(2_200L)
            _uiState.update { if (it.toastMessage == message) it.copy(toastMessage = null) else it }
        }
    }

    private fun saveTargetToRecentHosts(
        target: RemoteSessionTarget,
        deviceId: String,
        osVersionTag: String,
        hardwareProfile: com.interdesk.protocol.DeviceHardwareProfile? = null
    ) {
        when (target) {
            is RemoteSessionTarget.Lan -> trustStore.upsertRecentHost(
                SavedHostEntry(
                    name = _uiState.value.targetDeviceName.ifEmpty { target.fallbackDisplayName.ifEmpty { target.host } },
                    host = target.host,
                    port = target.port,
                    publicId = target.fallbackPublicId.filter { it.isDigit() },
                    routeKind = HostRouteKind.LAN,
                    deviceId = deviceId.ifBlank { target.fallbackDeviceId },
                    osVersionTag = osVersionTag,
                    hardwareProfile = hardwareProfile,
                    lastConnectedEpochMs = System.currentTimeMillis()
                )
            )
            is RemoteSessionTarget.WanRelay -> trustStore.upsertRecentHost(
                SavedHostEntry(
                    name = _uiState.value.targetDeviceName.ifEmpty { target.publicId },
                    host = "",
                    port = 50002,
                    publicId = target.publicId,
                    routeKind = HostRouteKind.WAN_RELAY,
                    deviceId = deviceId,
                    osVersionTag = osVersionTag,
                    hardwareProfile = hardwareProfile,
                    lastConnectedEpochMs = System.currentTimeMillis()
                )
            )
        }
    }

    companion object {
        private const val HOST_UPDATE_WAIT_TIMEOUT_MS = 120_000L
    }
}
