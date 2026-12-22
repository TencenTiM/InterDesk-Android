package com.interdesk.android.viewer.transport

import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.PortForwardFrame
import com.interdesk.protocol.PortForwardOp
import com.interdesk.protocol.PortForwardProtocol
import com.interdesk.protocol.PortForwardRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class PortForwardRuleRuntimeState(
    val rule: PortForwardRule,
    val isListening: Boolean = false,
    val activeConnections: Int = 0,
    val bytesSent: Long = 0L,
    val bytesReceived: Long = 0L,
    val statusText: String = "已停止",
    val lastError: String = ""
)

/**
 * Manages local `127.0.0.1:<localPort>` TCP listeners on Android and multiplexes concurrent TCP streams
 * over a single authenticated TCP 50004 (`SecureChannelPurpose.CLIPBOARD` + sub-command `33`) tunnel.
 */
class PortForwardClientManager(private val trustStore: TrustStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tunnelMutex = Mutex()
    private val streamIdGen = AtomicInteger(0)

    private val _ruleStates = MutableStateFlow<List<PortForwardRuleRuntimeState>>(emptyList())
    val ruleStates: StateFlow<List<PortForwardRuleRuntimeState>> = _ruleStates.asStateFlow()

    private val _isTunnelConnected = MutableStateFlow(false)
    val isTunnelConnected: StateFlow<Boolean> = _isTunnelConnected.asStateFlow()

    private var deviceKey: String = ""
    private var rules: MutableList<PortForwardRule> = mutableListOf()
    private var tunnelConnector: (suspend () -> TlsFramedConnection)? = null
    @Volatile private var tunnelConn: TlsFramedConnection? = null
    private var readJob: Job? = null
    private var keepaliveJob: Job? = null

    private val serverSockets = ConcurrentHashMap<String, ServerSocket>()
    private val acceptJobs = ConcurrentHashMap<String, Job>()
    private val activeStreams = ConcurrentHashMap<UInt, LocalStream>()

    private class LocalStream(
        val streamId: UInt,
        val ruleId: String,
        val socket: Socket,
        val openDeferred: CompletableDeferred<Pair<Boolean, String>> = CompletableDeferred()
    )

    fun configure(deviceKey: String, connector: suspend () -> TlsFramedConnection) {
        stopAll()
        this.deviceKey = deviceKey
        this.tunnelConnector = connector
        this.rules = trustStore.loadPortForwardRules(deviceKey).toMutableList()
        rebuildStates()
    }

    fun addRule(name: String, localPort: Int, remoteHost: String, remotePort: Int): String? {
        if (localPort !in 1..65535) return "本地端口必须在 1–65535 之间。"
        if (remotePort !in 1..65535) return "远端端口必须在 1–65535 之间。"
        val normHost = runCatching { PortForwardProtocol.normalizeHost(remoteHost) }.getOrNull()
            ?: return "远端主机地址无效。"
        if (rules.any { it.localPort == localPort }) return "本地端口 $localPort 已被占用。"
        val rule = PortForwardRule(
            name = name.trim().ifEmpty { "端口 $localPort → $remotePort" },
            localBindHost = "127.0.0.1",
            localPort = localPort,
            remoteHost = normHost,
            remotePort = remotePort,
            enabled = false
        )
        rules.add(rule)
        trustStore.savePortForwardRules(deviceKey, rules)
        rebuildStates()
        return null
    }

    fun removeRule(id: String) {
        stopRule(id)
        rules.removeAll { it.id == id }
        trustStore.savePortForwardRules(deviceKey, rules)
        rebuildStates()
    }

    fun setRuleEnabled(id: String, enabled: Boolean) {
        val idx = rules.indexOfFirst { it.id == id }
        if (idx < 0) return
        rules[idx] = rules[idx].copy(enabled = enabled)
        trustStore.savePortForwardRules(deviceKey, rules)
        if (enabled) startRule(rules[idx]) else stopRule(id)
    }

    fun stopAll() {
        acceptJobs.values.forEach { it.cancel() }
        acceptJobs.clear()
        serverSockets.values.forEach { runCatching { it.close() } }
        serverSockets.clear()
        closeTunnelAndStreams()
        rebuildStates()
    }

    private fun startRule(rule: PortForwardRule) {
        stopRule(rule.id)
        updateState(rule.id) { it.copy(statusText = "正在启动监听…", lastError = "") }
        acceptJobs[rule.id] = scope.launch {
            try {
                ensureTunnelConnected()
                val ss = ServerSocket(rule.localPort, 32, InetAddress.getByName(rule.localBindHost))
                serverSockets[rule.id] = ss
                updateState(rule.id) {
                    it.copy(isListening = true, statusText = "监听中 ${rule.localBindHost}:${rule.localPort}", lastError = "")
                }
                while (isActive && !ss.isClosed) {
                    val client = ss.accept()
                    launch { handleIncomingClient(client, rule) }
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // normal stop
            } catch (e: Exception) {
                updateState(rule.id) {
                    it.copy(isListening = false, statusText = "启动失败", lastError = e.message ?: "监听失败")
                }
            } finally {
                serverSockets.remove(rule.id)?.let { runCatching { it.close() } }
            }
        }
    }

    private fun stopRule(id: String) {
        acceptJobs.remove(id)?.cancel()
        serverSockets.remove(id)?.let { runCatching { it.close() } }
        activeStreams.values.filter { it.ruleId == id }.forEach { closeStream(it.streamId, sendReset = true) }
        updateState(id) { it.copy(isListening = false, activeConnections = 0, statusText = "已停止") }
        if (serverSockets.isEmpty()) closeTunnelAndStreams()
    }

    private suspend fun ensureTunnelConnected() = tunnelMutex.withLock {
        if (_isTunnelConnected.value && tunnelConn != null) return@withLock
        val connector = tunnelConnector ?: throw InterDeskProtocolException.InvalidPayload("远控会话未就绪")
        val conn = connector()
        try {
            conn.send(byteArrayOf(PortForwardProtocol.COMMAND.toByte()))
            val helloWire = PortForwardProtocol.encodeFrame(
                PortForwardFrame(0u, PortForwardOp.HELLO, PortForwardProtocol.encodeHello())
            )
            conn.send(helloWire)
            val ackFrame = PortForwardProtocol.readFrame(conn)
            if (ackFrame.op != PortForwardOp.HELLO_ACK) {
                throw InterDeskProtocolException.InvalidPayload("远端端口转发服务未响应握手。")
            }
            val ack = PortForwardProtocol.decodeAck(ackFrame.payload)
            if (!ack.ok) {
                throw InterDeskProtocolException.InvalidPayload(ack.message.ifEmpty { "远端拒绝端口转发握手。" })
            }
            tunnelConn = conn
            _isTunnelConnected.value = true
            startTunnelLoops(conn)
        } catch (e: Exception) {
            conn.close()
            throw e
        }
    }

    private fun startTunnelLoops(conn: TlsFramedConnection) {
        readJob?.cancel()
        readJob = scope.launch {
            try {
                while (isActive) {
                    val frame = PortForwardProtocol.readFrame(conn)
                    when (frame.op) {
                        PortForwardOp.OPEN_ACK -> {
                            val ack = runCatching { PortForwardProtocol.decodeAck(frame.payload) }
                                .getOrElse { com.interdesk.protocol.PortForwardAck(false, "响应格式无效") }
                            activeStreams[frame.streamId]?.openDeferred?.complete(ack.ok to ack.message)
                        }
                        PortForwardOp.DATA -> {
                            val stream = activeStreams[frame.streamId] ?: continue
                            runCatching {
                                stream.socket.outputStream.write(frame.payload)
                                stream.socket.outputStream.flush()
                                updateState(stream.ruleId) { it.copy(bytesReceived = it.bytesReceived + frame.payload.size) }
                            }.onFailure { closeStream(frame.streamId, sendReset = true) }
                        }
                        PortForwardOp.HALF_CLOSE -> {
                            activeStreams[frame.streamId]?.let { runCatching { it.socket.shutdownOutput() } }
                        }
                        PortForwardOp.RESET -> closeStream(frame.streamId, sendReset = false)
                        else -> Unit
                    }
                }
            } catch (_: Exception) {
                closeTunnelAndStreams()
            }
        }
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch {
            while (isActive) {
                delay(25_000L)
                runCatching {
                    conn.send(PortForwardProtocol.encodeFrame(PortForwardFrame(0u, PortForwardOp.KEEPALIVE)))
                }.onFailure {
                    closeTunnelAndStreams()
                    break
                }
            }
        }
    }

    private suspend fun handleIncomingClient(client: Socket, rule: PortForwardRule) {
        val conn = tunnelConn
        if (conn == null || !_isTunnelConnected.value) {
            runCatching { client.close() }
            return
        }
        client.tcpNoDelay = true
        val sid = streamIdGen.incrementAndGet().toUInt()
        val entry = LocalStream(sid, rule.id, client)
        activeStreams[sid] = entry
        updateState(rule.id) { it.copy(activeConnections = it.activeConnections + 1) }

        try {
            val openPayload = PortForwardProtocol.encodeOpen(rule.remoteHost, rule.remotePort)
            conn.send(PortForwardProtocol.encodeFrame(PortForwardFrame(sid, PortForwardOp.OPEN, openPayload)))
            val (ok, _) = withTimeout(8_000L) { entry.openDeferred.await() }
            if (!ok) {
                closeStream(sid, sendReset = false)
                return
            }
            val buf = ByteArray(32 * 1024)
            val input = client.inputStream
            while (true) {
                val n = input.read(buf)
                if (n < 0) {
                    conn.send(PortForwardProtocol.encodeFrame(PortForwardFrame(sid, PortForwardOp.HALF_CLOSE)))
                    break
                }
                if (n > 0) {
                    val slice = if (n == buf.size) buf else buf.copyOf(n)
                    conn.send(PortForwardProtocol.encodeFrame(PortForwardFrame(sid, PortForwardOp.DATA, slice)))
                    updateState(rule.id) { it.copy(bytesSent = it.bytesSent + n) }
                }
            }
        } catch (_: Exception) {
            closeStream(sid, sendReset = true)
        } finally {
            closeStream(sid, sendReset = false)
        }
    }

    private fun closeStream(streamId: UInt, sendReset: Boolean) {
        val entry = activeStreams.remove(streamId) ?: return
        runCatching { entry.socket.close() }
        updateState(entry.ruleId) { it.copy(activeConnections = maxOf(0, it.activeConnections - 1)) }
        if (sendReset) {
            tunnelConn?.sendFireAndForget(
                PortForwardProtocol.encodeFrame(PortForwardFrame(streamId, PortForwardOp.RESET))
            )
        }
    }

    private fun closeTunnelAndStreams() {
        readJob?.cancel()
        readJob = null
        keepaliveJob?.cancel()
        keepaliveJob = null
        activeStreams.keys.toList().forEach { closeStream(it, sendReset = false) }
        runCatching { tunnelConn?.close() }
        tunnelConn = null
        _isTunnelConnected.value = false
    }

    private fun rebuildStates() {
        _ruleStates.value = rules.map { rule ->
            val prev = _ruleStates.value.firstOrNull { it.rule.id == rule.id }
            prev?.copy(rule = rule) ?: PortForwardRuleRuntimeState(rule = rule)
        }
    }

    private fun updateState(ruleId: String, transform: (PortForwardRuleRuntimeState) -> PortForwardRuleRuntimeState) {
        _ruleStates.value = _ruleStates.value.map { if (it.rule.id == ruleId) transform(it) else it }
    }
}
