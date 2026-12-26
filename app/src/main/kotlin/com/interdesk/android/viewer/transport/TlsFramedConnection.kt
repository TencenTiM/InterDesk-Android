package com.interdesk.android.viewer.transport

import android.os.Build
import com.interdesk.protocol.AsyncByteReader
import com.interdesk.protocol.DeviceCertificateInspector
import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.RemoteDeviceCertificateIdentity
import com.interdesk.protocol.SecureChannelPurpose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * TLS 1.2/1.3 framed byte connection for InterDesk peer channels (50002/50001/50003/50004/50006)
 * with X.509 ECDSA DeviceId extension validation & strict subchannel certificate pinning.
 */
class TlsFramedConnection private constructor(
    private val socket: SSLSocket,
    private val input: InputStream,
    private val output: OutputStream,
    val purpose: SecureChannelPurpose,
    val peerIdentity: RemoteDeviceCertificateIdentity,
    val initialTcpRttMs: Int?,
    private val onClose: (() -> Unit)?
) : AsyncByteReader, AutoCloseable {

    private val writeLock = Any()
    private val readLock = Any()
    private val closed = AtomicBoolean(false)
    private val sendScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun readExactly(count: Int): ByteArray = withContext(Dispatchers.IO) {
        if (count < 0) throw InterDeskProtocolException.InvalidLength(count)
        if (count == 0) return@withContext ByteArray(0)
        val buf = ByteArray(count)
        synchronized(readLock) {
            var offset = 0
            while (offset < count) {
                val n = input.read(buf, offset, count - offset)
                if (n < 0) throw InterDeskProtocolException.UnexpectedEof()
                offset += n
            }
        }
        buf
    }

    suspend fun send(data: ByteArray) = withContext(Dispatchers.IO) {
        if (data.isEmpty() || closed.get()) return@withContext
        synchronized(writeLock) {
            output.write(data)
            output.flush()
        }
    }

    fun sendFireAndForget(data: ByteArray) {
        if (data.isEmpty() || closed.get()) return
        sendScope.launch {
            runCatching {
                synchronized(writeLock) {
                    if (!closed.get()) {
                        output.write(data)
                        output.flush()
                    }
                }
            }
        }
    }

    fun sendAndClose(data: ByteArray) {
        if (closed.get()) return
        sendScope.launch {
            runCatching {
                if (data.isNotEmpty()) {
                    synchronized(writeLock) {
                        output.write(data)
                        output.flush()
                    }
                }
            }
            close()
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        sendScope.cancel()
        runCatching { socket.close() }
        runCatching { onClose?.invoke() }
    }

    companion object {
        suspend fun connect(
            host: String,
            port: Int,
            purpose: SecureChannelPurpose,
            expectedIdentity: RemoteDeviceCertificateIdentity? = null,
            expectedDeviceId: String? = null,
            timeoutMs: Int = 10_000,
            onClose: (() -> Unit)? = null
        ): TlsFramedConnection = withContext(Dispatchers.IO) {
            val capturedIdentity = AtomicReference<RemoteDeviceCertificateIdentity?>(null)
            val capturedError = AtomicReference<String?>(null)

            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    val leaf = chain.firstOrNull() ?: run {
                        capturedError.set("远端未提供 X.509 设备证书。")
                        throw CertificateException("Missing server certificate")
                    }
                    try {
                        val inspected = DeviceCertificateInspector.inspect(leaf.encoded, requireEcdsaKey = true)
                        if (expectedIdentity != null) {
                            if (!inspected.deviceId.equals(expectedIdentity.deviceId, ignoreCase = true) ||
                                inspected.normalizedFingerprint != expectedIdentity.normalizedFingerprint
                            ) {
                                val msg = "${purpose.alpn} 通道证书与 50002 主会话设备身份不一致。"
                                capturedError.set(msg)
                                throw CertificateException(msg)
                            }
                        } else if (!expectedDeviceId.isNullOrBlank()) {
                            if (!inspected.deviceId.equals(expectedDeviceId, ignoreCase = true)) {
                                val msg = "目标 DeviceId 与内层 TLS 设备身份不一致。"
                                capturedError.set(msg)
                                throw CertificateException(msg)
                            }
                        }
                        capturedIdentity.set(inspected)
                    } catch (e: InterDeskProtocolException) {
                        capturedError.set(e.message)
                        throw CertificateException(e.message, e)
                    } catch (e: CertificateException) {
                        throw e
                    } catch (e: Exception) {
                        capturedError.set(e.message ?: "证书校验失败")
                        throw CertificateException(e.message, e)
                    }
                }
            }

            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustManager), SecureRandom())

            val trimmedHost = host.trim().removePrefix("[").removeSuffix("]")
            val isLoopback = trimmedHost == "127.0.0.1" || trimmedHost == "::1" || trimmedHost.equals("localhost", true)

            val rawSocket = Socket()
            var sslSocket: SSLSocket? = null
            try {
                rawSocket.tcpNoDelay = true
                rawSocket.keepAlive = true
                applyAggressiveTcpKeepAlive(rawSocket)
                val connectStartNs = System.nanoTime()
                rawSocket.connect(InetSocketAddress(trimmedHost, port), timeoutMs)
                val tcpRttMs = if (isLoopback) null else {
                    maxOf(1, ((System.nanoTime() - connectStartNs) / 1_000_000L).toInt())
                }

                val created = sslContext.socketFactory.createSocket(
                    rawSocket,
                    purpose.targetHost,
                    port,
                    true
                ) as SSLSocket
                sslSocket = created
                created.tcpNoDelay = true
                created.keepAlive = true
                created.soTimeout = timeoutMs

                val params = created.sslParameters
                params.serverNames = listOf(SNIHostName(purpose.targetHost))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    params.applicationProtocols = purpose.supportedAlpns
                }
                created.sslParameters = params
                created.enabledProtocols = created.supportedProtocols.filter {
                    it == "TLSv1.3" || it == "TLSv1.2"
                }.toTypedArray().ifEmpty { created.enabledProtocols }

                created.startHandshake()
                created.soTimeout = 0 // Blocking stream reads after handshake

                val peerId = capturedIdentity.get()
                    ?: throw InterDeskProtocolException.CertificateInvalid(
                        capturedError.get() ?: "未能获取远端设备身份证书。"
                    )

                TlsFramedConnection(
                    socket = created,
                    input = created.inputStream,
                    output = created.outputStream,
                    purpose = purpose,
                    peerIdentity = peerId,
                    initialTcpRttMs = tcpRttMs,
                    onClose = onClose
                )
            } catch (e: Exception) {
                runCatching { sslSocket?.close() }
                runCatching { rawSocket.close() }
                runCatching { onClose?.invoke() }
                val certErr = capturedError.get()
                if (certErr != null) {
                    throw InterDeskProtocolException.CertificateInvalid(certErr)
                }
                throw e
            }
        }
    }
}

/**
 * SHA-256 certificate-pinned TLS 1.2/1.3 connection to `IntraDesk.Server` (TCP 39720 Registry / TCP 39711 Relay).
 */
class PinnedTlsByteConnection private constructor(
    internal val socket: SSLSocket,
    internal val input: InputStream,
    internal val output: OutputStream
) : AsyncByteReader, AutoCloseable {

    private val writeLock = Any()
    private val readLock = Any()
    private val closed = AtomicBoolean(false)

    override suspend fun readExactly(count: Int): ByteArray = withContext(Dispatchers.IO) {
        if (count < 0) throw InterDeskProtocolException.InvalidLength(count)
        if (count == 0) return@withContext ByteArray(0)
        val buf = ByteArray(count)
        synchronized(readLock) {
            var offset = 0
            while (offset < count) {
                val n = input.read(buf, offset, count - offset)
                if (n < 0) throw InterDeskProtocolException.UnexpectedEof()
                offset += n
            }
        }
        buf
    }

    suspend fun send(data: ByteArray) = withContext(Dispatchers.IO) {
        if (data.isEmpty() || closed.get()) return@withContext
        synchronized(writeLock) {
            output.write(data)
            output.flush()
        }
    }

    fun setReadTimeout(timeoutMs: Int) {
        if (closed.get()) return
        runCatching { socket.soTimeout = timeoutMs.coerceAtLeast(0) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { socket.close() }
    }

    companion object {
        suspend fun connect(
            host: String,
            port: Int,
            expectedServerFingerprintHex: String,
            addressFamily: InternetAddressFamilyMode = InternetAddressFamilyMode.PREFER_IPV6,
            timeoutMs: Int = 10_000
        ): PinnedTlsByteConnection = withContext(Dispatchers.IO) {
            val expectedFp = InternetServiceSettings.normalizeHexFingerprint(expectedServerFingerprintHex)
            val certError = AtomicReference<String?>(null)

            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    val leaf = chain.firstOrNull() ?: run {
                        certError.set("外网服务器未提供证书。")
                        throw CertificateException("Missing server cert")
                    }
                    val actualFp = DeviceCertificateInspector.sha256Fingerprint(leaf.encoded)
                    if (expectedFp.length == 64 && !actualFp.equals(expectedFp, ignoreCase = true)) {
                        val msg = "外网服务器证书指纹不匹配（实际：${actualFp.take(16)}…）。"
                        certError.set(msg)
                        throw CertificateException(msg)
                    }
                }
            }

            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf(trustManager), SecureRandom())

            val candidates = resolveCandidateAddresses(host.trim(), addressFamily)
            val hasV4Fallback = candidates.any { it is Inet4Address }
            var lastError: Exception? = null

            for ((idx, resolved) in candidates.withIndex()) {
                val rawSocket = Socket()
                var sslSocket: SSLSocket? = null
                try {
                    rawSocket.tcpNoDelay = true
                    rawSocket.keepAlive = true
                    applyAggressiveTcpKeepAlive(rawSocket)
                    val dialTimeout = if (resolved is Inet6Address && hasV4Fallback && idx < candidates.lastIndex) {
                        minOf(timeoutMs, 2_800)
                    } else {
                        timeoutMs
                    }
                    rawSocket.connect(InetSocketAddress(resolved, port), dialTimeout)

                    val created = sslContext.socketFactory.createSocket(rawSocket, host.trim(), port, true) as SSLSocket
                    sslSocket = created
                    created.tcpNoDelay = true
                    created.keepAlive = true
                    created.soTimeout = timeoutMs
                    created.enabledProtocols = created.supportedProtocols.filter {
                        it == "TLSv1.3" || it == "TLSv1.2"
                    }.toTypedArray().ifEmpty { created.enabledProtocols }
                    created.startHandshake()
                    created.soTimeout = 0

                    return@withContext PinnedTlsByteConnection(created, created.inputStream, created.outputStream)
                } catch (e: Exception) {
                    runCatching { sslSocket?.close() }
                    runCatching { rawSocket.close() }
                    val ce = certError.get()
                    if (ce != null) throw InterDeskProtocolException.CertificateInvalid(ce)
                    lastError = e
                }
            }
            throw lastError ?: InterDeskProtocolException.InvalidPayload("无法连接到外网服务器 $host:$port")
        }

        private fun resolveCandidateAddresses(host: String, mode: InternetAddressFamilyMode): List<InetAddress> {
            val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
            val all = InetAddress.getAllByName(cleanHost).toList()
            val v6 = all.filterIsInstance<Inet6Address>()
            val v4 = all.filterIsInstance<Inet4Address>()
            return when (mode) {
                InternetAddressFamilyMode.PREFER_IPV6 -> (v6 + v4).ifEmpty { all }
                InternetAddressFamilyMode.IPV6_ONLY -> v6.ifEmpty { v4 }.ifEmpty { all }
                InternetAddressFamilyMode.IPV4_ONLY -> v4.ifEmpty { v6 }.ifEmpty { all }
            }
        }
    }
}

/**
 * Best-effort kernel TCP KeepAlive tuning (15s idle / 5s interval / 3 probes) matching Windows/macOS,
 * avoiding Linux's 2-hour default when NAT entries silently expire on mobile/Wi-Fi networks.
 */
private fun applyAggressiveTcpKeepAlive(socket: Socket) {
    runCatching {
        val extOpts = Class.forName("jdk.net.ExtendedSocketOptions")
        val setOption = Socket::class.java.getMethod("setOption", java.net.SocketOption::class.java, Any::class.java)
        val idle = extOpts.getField("TCP_KEEPIDLE").get(null)
        val interval = extOpts.getField("TCP_KEEPINTERVAL").get(null)
        val count = extOpts.getField("TCP_KEEPCOUNT").get(null)
        setOption.invoke(socket, idle, 15)
        setOption.invoke(socket, interval, 5)
        setOption.invoke(socket, count, 3)
    }
}

/**
 * Ephemeral `127.0.0.1` loopback TCP bridge wrapping an authenticated `39711` Outer TLS + `IRL1` stream,
 * allowing `TlsFramedConnection` to establish full Inner TLS 1.3 directly to the target host.
 */
class RelayLoopbackTunnel private constructor(
    val localPort: Int,
    val expectedTargetDeviceId: String,
    val observedLocalPublicAddress: String?,
    val observedPeerPublicAddress: String?,
    private val outer: PinnedTlsByteConnection,
    private val serverSocket: ServerSocket
) : AutoCloseable {

    private val closed = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var localSocket: Socket? = null

    init {
        scope.launch {
            try {
                val accepted = serverSocket.accept()
                runCatching { serverSocket.close() }
                if (closed.get()) {
                    runCatching { accepted.close() }
                    return@launch
                }
                accepted.tcpNoDelay = true
                localSocket = accepted
                val localIn = accepted.inputStream
                val localOut = accepted.outputStream

                val outerToLocal = launch {
                    val buf = ByteArray(65_536)
                    try {
                        while (!closed.get()) {
                            val n = outer.input.read(buf)
                            if (n < 0) break
                            if (n > 0) {
                                localOut.write(buf, 0, n)
                                localOut.flush()
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        close()
                    }
                }
                val localToOuter = launch {
                    val buf = ByteArray(65_536)
                    try {
                        while (!closed.get()) {
                            val n = localIn.read(buf)
                            if (n < 0) break
                            if (n > 0) {
                                outer.output.write(buf, 0, n)
                                outer.output.flush()
                            }
                        }
                    } catch (_: Exception) {
                    } finally {
                        close()
                    }
                }
                outerToLocal.join()
                localToOuter.join()
            } catch (_: Exception) {
                close()
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { serverSocket.close() }
        runCatching { localSocket?.close() }
        runCatching { outer.close() }
    }

    companion object {
        fun wrap(
            outer: PinnedTlsByteConnection,
            expectedTargetDeviceId: String,
            observedLocalPublicAddress: String?,
            observedPeerPublicAddress: String?
        ): RelayLoopbackTunnel {
            val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            return RelayLoopbackTunnel(
                localPort = server.localPort,
                expectedTargetDeviceId = expectedTargetDeviceId,
                observedLocalPublicAddress = observedLocalPublicAddress,
                observedPeerPublicAddress = observedPeerPublicAddress,
                outer = outer,
                serverSocket = server
            )
        }
    }
}
