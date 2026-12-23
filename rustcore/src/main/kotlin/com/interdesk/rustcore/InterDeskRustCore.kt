package com.interdesk.rustcore

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// MARK: - Status & Errors

internal object FfiStatus {
    const val OK = 0
    const val INVALID_ARGUMENT = -1
    const val BUFFER_TOO_SMALL = -2
    const val PROTOCOL_ERROR = -3
    const val NOT_READY = -4
    const val TIMEOUT = -5
    const val DISCONNECTED = -6
    const val INTERNAL_ERROR = -7
}

sealed class InterDeskCoreException(message: String) : Exception(message) {
    class InitializationFailed(detail: String) : InterDeskCoreException(detail)
    class Closed : InterDeskCoreException("Rust FFI 句柄已关闭。")
    class InvalidArgument(op: String) : InterDeskCoreException("参数无效：$op")
    class ProtocolError(op: String) : InterDeskCoreException("协议错误：$op")
    class NotReady(op: String) : InterDeskCoreException("通道背压或未就绪：$op")
    class Timeout(op: String) : InterDeskCoreException("操作超时：$op")
    class Disconnected(op: String) : InterDeskCoreException("连接已断开：$op")
    class InternalError(val code: Int, op: String) : InterDeskCoreException("内部错误($code)：$op")

    companion object {
        fun fromStatus(status: Int, operation: String): InterDeskCoreException = when (status) {
            FfiStatus.INVALID_ARGUMENT -> InvalidArgument(operation)
            FfiStatus.PROTOCOL_ERROR -> ProtocolError(operation)
            FfiStatus.NOT_READY -> NotReady(operation)
            FfiStatus.TIMEOUT -> Timeout(operation)
            FfiStatus.DISCONNECTED -> Disconnected(operation)
            else -> InternalError(status, operation)
        }
    }
}

enum class TransportPathKind(val rawValue: Int) {
    QUIC_DIRECT(1),
    QUIC_RELAY(2),
    LEGACY_P2P_UDP(3),
    LEGACY_UDP_RELAY(4),
    LEGACY_TCP_RELAY(5);

    companion object {
        fun fromRaw(raw: Int): TransportPathKind =
            entries.firstOrNull { it.rawValue == raw } ?: LEGACY_TCP_RELAY
    }
}

enum class ChannelKind(val rawValue: Int) {
    CONTROL(1),
    CURSOR(2),
    CLIPBOARD(3),
    FILE_V2(4),
    TERMINAL(5),
    AUDIO(6);

    companion object {
        fun fromRaw(raw: Int): ChannelKind? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class RouteSwitchOutcome(val rawValue: Int) {
    SWITCHED(1),
    STALE_GENERATION(2),
    REJECTED(3);

    companion object {
        fun fromRaw(raw: Int): RouteSwitchOutcome =
            entries.firstOrNull { it.rawValue == raw } ?: REJECTED
    }
}

enum class RouteRejectReason(val rawValue: Int) {
    NONE(0),
    SAME_PATH(1),
    THROUGHPUT_BELOW_MINIMUM(2),
    THROUGHPUT_REGRESSION(3),
    PACKET_LOSS_TOO_HIGH(4),
    JITTER_TOO_HIGH(5),
    INSUFFICIENT_SCORE_IMPROVEMENT(6),
    IN_COOLDOWN(7);

    companion object {
        fun fromRaw(raw: Int): RouteRejectReason =
            entries.firstOrNull { it.rawValue == raw } ?: NONE
    }
}

// MARK: - DTOs

data class VideoFrameMeta(
    val frameId: Long,
    val captureTimestampUs: Long,
    val width: Int,
    val height: Int,
    val codecFlag: Int,
    val isKeyFrame: Boolean
) {
    internal companion object {
        fun fromArray(a: LongArray): VideoFrameMeta = VideoFrameMeta(
            frameId = a[0],
            captureTimestampUs = a[1],
            width = a[2].toInt(),
            height = a[3].toInt(),
            codecFlag = a[4].toInt(),
            isKeyFrame = a[5] != 0L
        )
    }
}

data class ReceivedVideoFrame(
    val meta: VideoFrameMeta,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReceivedVideoFrame) return false
        return meta == other.meta && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * meta.hashCode() + payload.contentHashCode()
}

data class ReceivedChannelMessage(
    val channel: ChannelKind,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReceivedChannelMessage) return false
        return channel == other.channel && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * channel.hashCode() + payload.contentHashCode()
}

data class QuicStats(
    val rttUs: Long,
    val cwndBytes: Long,
    val lostPackets: Long,
    val sentPackets: Long,
    val sentBytes: Long,
    val recvBytes: Long,
    val maxDatagramSize: Int
)

data class MediaEncodingTarget(
    val targetBitrateKbps: Int,
    val targetFps: Int,
    val requestIdr: Boolean,
    val recommendedFecRatio: Float
)

data class MediaPipelineStats(
    val framesSubmitted: Long,
    val dataDatagramsSent: Long,
    val fecDatagramsSent: Long,
    val retransmitDatagramsSent: Long,
    val nacksReceived: Long,
    val feedbacksReceived: Long,
    val keyFrameRequestsReceived: Long,
    val framesDeliveredDirect: Long,
    val framesDeliveredFec: Long,
    val framesDeliveredNack: Long,
    val framesDropped: Long,
    val nacksSent: Long,
    val keyFrameRequestsSent: Long
) {
    internal companion object {
        fun fromArray(a: LongArray): MediaPipelineStats = MediaPipelineStats(
            framesSubmitted = a[0],
            dataDatagramsSent = a[1],
            fecDatagramsSent = a[2],
            retransmitDatagramsSent = a[3],
            nacksReceived = a[4],
            feedbacksReceived = a[5],
            keyFrameRequestsReceived = a[6],
            framesDeliveredDirect = a[7],
            framesDeliveredFec = a[8],
            framesDeliveredNack = a[9],
            framesDropped = a[10],
            nacksSent = a[11],
            keyFrameRequestsSent = a[12]
        )
    }
}

data class PathMetrics(
    val rttMs: Double,
    val jitterMs: Double,
    val packetLossRate: Double,
    val throughputKbps: Long
)

data class RouteUpgradePolicy(
    val minThroughputKbps: Long = 8_000L,
    val minThroughputRatioVsActive: Double = 0.80,
    val maxPacketLossRate: Double = 0.03,
    val maxJitterMs: Double = 25.0,
    val minScoreImprovement: Double = 8.0,
    val upgradeCooldownMs: Long = 5_000L
)

data class RouteSwitchDecision(
    val outcome: RouteSwitchOutcome,
    val rejectReason: RouteRejectReason,
    val newPath: TransportPathKind,
    val newGeneration: Long,
    val activeScore: Double,
    val candidateScore: Double
)

data class RouteState(
    val generation: Long,
    val activePath: TransportPathKind
)

// MARK: - JNI Native Declarations

internal object NativeBridge {
    val jniLoaded: Boolean

    init {
        // Attempt to preload Rust library if bundled; interdesk_jni also resolves via dlopen.
        runCatching { System.loadLibrary("interdesk_ffi") }
        jniLoaded = runCatching {
            System.loadLibrary("interdesk_jni")
            true
        }.getOrDefault(false)
    }

    @JvmStatic external fun nativeIsFfiLoaded(): Boolean
    @JvmStatic external fun nativeLastLoadError(): String
    @JvmStatic external fun nativeProtocolVersion(): Int
    @JvmStatic external fun nativeNegotiatePath(
        localCaps: Int, remoteCaps: Int, allowQuic: Boolean, allowP2p: Boolean
    ): Int

    @JvmStatic external fun nativeRuntimeCreate(): Long
    @JvmStatic external fun nativeRuntimeDestroy(rt: Long)

    @JvmStatic external fun nativeQuicServerStart(
        rt: Long, bindAddr: String, outPort: IntArray, outFp: Array<String?>
    ): Long
    @JvmStatic external fun nativeQuicServerAccept(rt: Long, server: Long, timeoutMs: Int): Long
    @JvmStatic external fun nativeQuicServerDestroy(server: Long)
    @JvmStatic external fun nativeQuicConnect(
        rt: Long, addr: String, expectedFp: String, timeoutMs: Int
    ): Long
    @JvmStatic external fun nativeQuicSessionDestroy(session: Long)

    @JvmStatic external fun nativeQuicSendVideoFrame(
        session: Long,
        frameId: Long, captureTsUs: Long, width: Int, height: Int, codecFlag: Int, isKeyFrame: Boolean,
        data: ByteArray, dataLen: Int
    ): Int
    @JvmStatic external fun nativeQuicTryRecvVideoFrame(
        session: Long, outMeta: LongArray, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeQuicWaitVideoFrame(
        session: Long, timeoutMs: Int, outMeta: LongArray, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeQuicSendChannelMsg(
        session: Long, channelKind: Int, data: ByteArray, dataLen: Int
    ): Int
    @JvmStatic external fun nativeQuicTryRecvChannelMsg(
        session: Long, outChannel: IntArray, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeQuicWaitChannelMsg(
        session: Long, timeoutMs: Int, outChannel: IntArray, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeQuicGetStats(session: Long, outStats: LongArray): Int
    @JvmStatic external fun nativeQuicGetMediaTarget(
        session: Long, outInts: IntArray, outFloat: FloatArray
    ): Int
    @JvmStatic external fun nativeQuicGetMediaStats(session: Long, outStats: LongArray): Int

    @JvmStatic external fun nativeMediaSenderCreate(
        maxDatagramSize: Int, enableFec: Boolean, enableNack: Boolean
    ): Long
    @JvmStatic external fun nativeMediaSenderDestroy(sender: Long)
    @JvmStatic external fun nativeMediaSenderSubmitFrame(
        sender: Long,
        frameId: Long, captureTsUs: Long, width: Int, height: Int, codecFlag: Int, isKeyFrame: Boolean,
        data: ByteArray, dataLen: Int, outCount: IntArray
    ): Int
    @JvmStatic external fun nativeMediaSenderOnControl(
        sender: Long, data: ByteArray, dataLen: Int, outKfr: BooleanArray
    ): Int
    @JvmStatic external fun nativeMediaSenderPopDatagram(
        sender: Long, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeMediaSenderUpdateMetrics(
        sender: Long, rttUs: Long, lossPpm: Int, estBwKbps: Int, outInts: IntArray, outFloat: FloatArray
    ): Int
    @JvmStatic external fun nativeMediaSenderSetFecSuppressed(sender: Long, suppressed: Boolean): Int
    @JvmStatic external fun nativeMediaSenderGetStats(sender: Long, outStats: LongArray): Int
    @JvmStatic external fun nativeMediaSenderGetTarget(
        sender: Long, outInts: IntArray, outFloat: FloatArray
    ): Int

    @JvmStatic external fun nativeMediaReceiverCreate(maxDatagramSize: Int, enableNack: Boolean): Long
    @JvmStatic external fun nativeMediaReceiverDestroy(receiver: Long)
    @JvmStatic external fun nativeMediaReceiverOnDatagram(
        receiver: Long, data: ByteArray, dataLen: Int, estimatedRttUs: Long
    ): Int
    @JvmStatic external fun nativeMediaReceiverPoll(
        receiver: Long, estimatedRttUs: Long, buildFeedback: Boolean, minRttUs: Long
    ): Int
    @JvmStatic external fun nativeMediaReceiverPopFrame(
        receiver: Long, outMeta: LongArray, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeMediaReceiverPopControl(
        receiver: Long, outBuf: ByteArray, outWritten: IntArray
    ): Int
    @JvmStatic external fun nativeMediaReceiverGetStats(receiver: Long, outStats: LongArray): Int

    @JvmStatic external fun nativeRouteCoordinatorCreate(
        initialPath: Int, hasPolicy: Boolean,
        minTpKbps: Long, minTpRatio: Double, maxLoss: Double,
        maxJitterMs: Double, minScoreImp: Double, cooldownMs: Long
    ): Long
    @JvmStatic external fun nativeRouteCoordinatorDestroy(coord: Long)
    @JvmStatic external fun nativeRouteCoordinatorGetState(
        coord: Long, outGen: LongArray, outPath: IntArray
    ): Int
    @JvmStatic external fun nativeRouteCoordinatorUpdateActiveMetrics(
        coord: Long, rttMs: Double, jitterMs: Double, lossRate: Double, tpKbps: Long
    ): Int
    @JvmStatic external fun nativeRouteCoordinatorBeginShadowProbe(
        coord: Long, candidatePath: Int, outProbeGen: LongArray
    ): Int
    @JvmStatic external fun nativeRouteCoordinatorTryCommitUpgrade(
        coord: Long, probeGen: Long, candidatePath: Int,
        rttMs: Double, jitterMs: Double, lossRate: Double, tpKbps: Long,
        outInts: IntArray, outGen: LongArray, outScores: DoubleArray
    ): Int
    @JvmStatic external fun nativeRouteCoordinatorForceFailover(
        coord: Long, fallbackPath: Int, outNewGen: LongArray
    ): Int
}

// MARK: - Top-level Entry Point

object InterDeskCore {
    val isJniLoaded: Boolean
        get() = NativeBridge.jniLoaded

    val isFfiAvailable: Boolean
        get() = NativeBridge.jniLoaded && NativeBridge.nativeIsFfiLoaded()

    val lastLoadError: String
        get() = if (!NativeBridge.jniLoaded) "libinterdesk_jni.so 未加载" else NativeBridge.nativeLastLoadError()

    val protocolVersion: Int
        get() = if (isFfiAvailable) NativeBridge.nativeProtocolVersion() else 0

    fun negotiatePreferredPath(
        localCapabilities: UInt,
        remoteCapabilities: UInt,
        allowQuic: Boolean = true,
        allowP2p: Boolean = true
    ): TransportPathKind {
        if (!isFfiAvailable) return TransportPathKind.LEGACY_TCP_RELAY
        val raw = NativeBridge.nativeNegotiatePath(
            localCapabilities.toInt(),
            remoteCapabilities.toInt(),
            allowQuic,
            allowP2p
        )
        return TransportPathKind.fromRaw(raw)
    }
}

// MARK: - Thread-safe Handle Guard (concurrent borrow + wait-on-close)

private class SafeFfiHandle(
    initialPtr: Long,
    private val destroyFn: (Long) -> Unit
) : AutoCloseable {
    private val lock = ReentrantLock()
    private val drained = lock.newCondition()
    private var ptr: Long = initialPtr
    private var isClosing: Boolean = false
    private var inFlight: Int = 0

    fun <T> withPointer(body: (Long) -> T): T {
        val raw = lock.withLock {
            if (isClosing || ptr == 0L) throw InterDeskCoreException.Closed()
            inFlight++
            ptr
        }
        return try {
            body(raw)
        } finally {
            lock.withLock {
                inFlight--
                if (inFlight == 0 && isClosing) {
                    drained.signalAll()
                }
            }
        }
    }

    override fun close() {
        val rawToDestroy = lock.withLock {
            if (isClosing) return
            isClosing = true
            while (inFlight > 0) {
                drained.awaitUninterruptibly()
            }
            val r = ptr
            ptr = 0L
            r
        }
        if (rawToDestroy != 0L) {
            destroyFn(rawToDestroy)
        }
    }
}

// MARK: - QUIC Runtime, Server & Session

class RustCoreRuntime : AutoCloseable {
    private val handleGuard: SafeFfiHandle

    init {
        if (!InterDeskCore.isFfiAvailable) {
            throw InterDeskCoreException.InitializationFailed("Rust Core FFI 未就绪：${InterDeskCore.lastLoadError}")
        }
        val ptr = NativeBridge.nativeRuntimeCreate()
        if (ptr == 0L) {
            throw InterDeskCoreException.InitializationFailed("interdesk_runtime_create returned NULL")
        }
        handleGuard = SafeFfiHandle(ptr) { NativeBridge.nativeRuntimeDestroy(it) }
    }

    override fun close() = handleGuard.close()

    internal fun <T> withHandle(body: (Long) -> T): T = handleGuard.withPointer(body)

    fun startQuicServer(bindAddress: String = "0.0.0.0:0"): RustQuicServer = withHandle { rt ->
        val outPort = IntArray(1)
        val outFp = arrayOfNulls<String>(1)
        val srvPtr = NativeBridge.nativeQuicServerStart(rt, bindAddress, outPort, outFp)
        if (srvPtr == 0L) {
            throw InterDeskCoreException.InitializationFailed("启动 QUIC 服务端失败: $bindAddress")
        }
        RustQuicServer(
            runtime = this,
            handle = srvPtr,
            listenPort = outPort[0],
            certFingerprintSha256 = outFp[0].orEmpty()
        )
    }

    fun connectQuic(
        address: String,
        expectedFingerprintSha256: String,
        timeoutMs: Int = 10_000
    ): RustQuicSession = withHandle { rt ->
        val sessionPtr = NativeBridge.nativeQuicConnect(rt, address, expectedFingerprintSha256, timeoutMs)
        if (sessionPtr == 0L) {
            throw InterDeskCoreException.Disconnected("QUIC 建连失败或指纹校验未通过: $address")
        }
        RustQuicSession(runtime = this, handle = sessionPtr)
    }
}

class RustQuicServer internal constructor(
    private val runtime: RustCoreRuntime,
    handle: Long,
    val listenPort: Int,
    val certFingerprintSha256: String
) : AutoCloseable {
    private val handleGuard = SafeFfiHandle(handle) { NativeBridge.nativeQuicServerDestroy(it) }

    override fun close() = handleGuard.close()

    fun accept(timeoutMs: Int = 15_000): RustQuicSession? = handleGuard.withPointer { serverPtr ->
        runtime.withHandle { rt ->
            val sessionPtr = NativeBridge.nativeQuicServerAccept(rt, serverPtr, timeoutMs)
            if (sessionPtr == 0L) null else RustQuicSession(runtime, sessionPtr)
        }
    }
}

class RustQuicSession internal constructor(
    private val runtime: RustCoreRuntime,
    handle: Long
) : AutoCloseable {
    private val handleGuard = SafeFfiHandle(handle) { NativeBridge.nativeQuicSessionDestroy(it) }
    private val videoRecvLock = Any()
    private val videoMetaScratch = LongArray(6)
    private val videoWrittenScratch = IntArray(1)
    private var videoRecvScratch = ByteArray(65_536)

    private val channelRecvLock = Any()
    private val channelKindScratch = IntArray(1)
    private val channelWrittenScratch = IntArray(1)
    private var channelRecvScratch = ByteArray(16_384)

    override fun close() = handleGuard.close()

    fun sendVideoFrame(meta: VideoFrameMeta, payload: ByteArray) {
        handleGuard.withPointer { session ->
            val st = NativeBridge.nativeQuicSendVideoFrame(
                session, meta.frameId, meta.captureTimestampUs,
                meta.width, meta.height, meta.codecFlag, meta.isKeyFrame,
                payload, payload.size
            )
            if (st != FfiStatus.OK) {
                throw InterDeskCoreException.fromStatus(st, "interdesk_quic_send_video_frame")
            }
        }
    }

    fun tryReceiveVideoFrame(initialBufferCapacity: Int = 65_536): ReceivedVideoFrame? =
        handleGuard.withPointer { session ->
            recvVideoFrameInternal(initialBufferCapacity) { outMeta, outBuf, outWritten ->
                NativeBridge.nativeQuicTryRecvVideoFrame(session, outMeta, outBuf, outWritten)
            }
        }

    fun waitVideoFrame(timeoutMs: Int = 50, initialBufferCapacity: Int = 65_536): ReceivedVideoFrame? =
        handleGuard.withPointer { session ->
            recvVideoFrameInternal(initialBufferCapacity) { outMeta, outBuf, outWritten ->
                NativeBridge.nativeQuicWaitVideoFrame(session, timeoutMs, outMeta, outBuf, outWritten)
            }
        }

    /**
     * Non-blocking channel send returning `false` when Rust FFI bounded outbound queue reports `NOT_READY`.
     */
    fun trySendChannelMessage(channel: ChannelKind, payload: ByteArray): Boolean =
        handleGuard.withPointer { session ->
            val st = NativeBridge.nativeQuicSendChannelMsg(session, channel.rawValue, payload, payload.size)
            when (st) {
                FfiStatus.OK -> true
                FfiStatus.NOT_READY -> false
                else -> throw InterDeskCoreException.fromStatus(st, "interdesk_quic_send_channel_msg")
            }
        }

    /**
     * Sends a channel message with bounded-queue backpressure retry (`FfiStatus.NOT_READY`, 2ms backoff,
     * up to `maxBackpressureRetries` attempts) to stay compatible with bounded `interdesk-ffi` channels.
     */
    fun sendChannelMessage(
        channel: ChannelKind,
        payload: ByteArray,
        maxBackpressureRetries: Int = 50
    ) {
        var attempt = 0
        while (true) {
            val st = handleGuard.withPointer { session ->
                NativeBridge.nativeQuicSendChannelMsg(session, channel.rawValue, payload, payload.size)
            }
            if (st == FfiStatus.OK) return
            if (st == FfiStatus.NOT_READY && attempt < maxBackpressureRetries) {
                attempt++
                try {
                    Thread.sleep(2L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterDeskCoreException.NotReady("interdesk_quic_send_channel_msg(interrupted)")
                }
                continue
            }
            throw InterDeskCoreException.fromStatus(st, "interdesk_quic_send_channel_msg")
        }
    }

    fun tryReceiveChannelMessage(initialBufferCapacity: Int = 16_384): ReceivedChannelMessage? =
        handleGuard.withPointer { session ->
            recvChannelMsgInternal(initialBufferCapacity) { outCh, outBuf, outWritten ->
                NativeBridge.nativeQuicTryRecvChannelMsg(session, outCh, outBuf, outWritten)
            }
        }

    fun waitChannelMessage(timeoutMs: Int = 50, initialBufferCapacity: Int = 16_384): ReceivedChannelMessage? =
        handleGuard.withPointer { session ->
            recvChannelMsgInternal(initialBufferCapacity) { outCh, outBuf, outWritten ->
                NativeBridge.nativeQuicWaitChannelMsg(session, timeoutMs, outCh, outBuf, outWritten)
            }
        }

    fun stats(): QuicStats = handleGuard.withPointer { session ->
        val out = LongArray(7)
        val st = NativeBridge.nativeQuicGetStats(session, out)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_quic_get_stats")
        QuicStats(out[0], out[1], out[2], out[3], out[4], out[5], out[6].toInt())
    }

    fun mediaEncodingTarget(): MediaEncodingTarget = handleGuard.withPointer { session ->
        val outInts = IntArray(3)
        val outFloat = FloatArray(1)
        val st = NativeBridge.nativeQuicGetMediaTarget(session, outInts, outFloat)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_quic_get_media_target")
        MediaEncodingTarget(outInts[0], outInts[1], outInts[2] != 0, outFloat[0])
    }

    fun mediaPipelineStats(): MediaPipelineStats = handleGuard.withPointer { session ->
        val out = LongArray(13)
        val st = NativeBridge.nativeQuicGetMediaStats(session, out)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_quic_get_media_stats")
        MediaPipelineStats.fromArray(out)
    }

    private inline fun recvVideoFrameInternal(
        initialCap: Int,
        call: (LongArray, ByteArray, IntArray) -> Int
    ): ReceivedVideoFrame? = synchronized(videoRecvLock) {
        val minCap = maxOf(1024, initialCap)
        if (videoRecvScratch.size < minCap) {
            videoRecvScratch = ByteArray(minCap)
        }
        val first = call(videoMetaScratch, videoRecvScratch, videoWrittenScratch)
        if (first == FfiStatus.NOT_READY || first == FfiStatus.TIMEOUT) return@synchronized null
        if (first == FfiStatus.OK) {
            return@synchronized ReceivedVideoFrame(
                VideoFrameMeta.fromArray(videoMetaScratch),
                videoRecvScratch.copyOf(videoWrittenScratch[0])
            )
        }
        if (first == FfiStatus.BUFFER_TOO_SMALL && videoWrittenScratch[0] > 0) {
            videoRecvScratch = ByteArray(videoWrittenScratch[0])
            val second = call(videoMetaScratch, videoRecvScratch, videoWrittenScratch)
            if (second != FfiStatus.OK) {
                throw InterDeskCoreException.fromStatus(second, "quic_recv_video_frame(retry)")
            }
            return@synchronized ReceivedVideoFrame(
                VideoFrameMeta.fromArray(videoMetaScratch),
                videoRecvScratch.copyOf(videoWrittenScratch[0])
            )
        }
        throw InterDeskCoreException.fromStatus(first, "quic_recv_video_frame")
    }

    private inline fun recvChannelMsgInternal(
        initialCap: Int,
        call: (IntArray, ByteArray, IntArray) -> Int
    ): ReceivedChannelMessage? = synchronized(channelRecvLock) {
        val minCap = maxOf(256, initialCap)
        if (channelRecvScratch.size < minCap) {
            channelRecvScratch = ByteArray(minCap)
        }
        val first = call(channelKindScratch, channelRecvScratch, channelWrittenScratch)
        if (first == FfiStatus.NOT_READY || first == FfiStatus.TIMEOUT) return@synchronized null
        if (first == FfiStatus.OK) {
            val ch = ChannelKind.fromRaw(channelKindScratch[0])
                ?: throw InterDeskCoreException.ProtocolError("未知通道类型: ${channelKindScratch[0]}")
            return@synchronized ReceivedChannelMessage(ch, channelRecvScratch.copyOf(channelWrittenScratch[0]))
        }
        if (first == FfiStatus.BUFFER_TOO_SMALL && channelWrittenScratch[0] > 0) {
            channelRecvScratch = ByteArray(channelWrittenScratch[0])
            val second = call(channelKindScratch, channelRecvScratch, channelWrittenScratch)
            if (second != FfiStatus.OK) {
                throw InterDeskCoreException.fromStatus(second, "quic_recv_channel_msg(retry)")
            }
            val ch = ChannelKind.fromRaw(channelKindScratch[0])
                ?: throw InterDeskCoreException.ProtocolError("未知通道类型: ${channelKindScratch[0]}")
            return@synchronized ReceivedChannelMessage(ch, channelRecvScratch.copyOf(channelWrittenScratch[0]))
        }
        throw InterDeskCoreException.fromStatus(first, "quic_recv_channel_msg")
    }
}

// MARK: - Pure-Byte Media Transport Pipeline (FEC/NACK)

class RustMediaSender(
    maxDatagramSize: Int = 1200,
    enableFec: Boolean = true,
    enableNack: Boolean = true
) : AutoCloseable {
    private val lock = Any()
    private var handle: Long

    init {
        if (!InterDeskCore.isFfiAvailable) {
            throw InterDeskCoreException.InitializationFailed("Rust Core FFI 未就绪：${InterDeskCore.lastLoadError}")
        }
        val ptr = NativeBridge.nativeMediaSenderCreate(maxDatagramSize, enableFec, enableNack)
        if (ptr == 0L) throw InterDeskCoreException.InitializationFailed("interdesk_media_sender_create returned NULL")
        handle = ptr
    }

    override fun close() {
        val ptr = synchronized(lock) {
            val p = handle
            handle = 0L
            p
        }
        if (ptr != 0L) NativeBridge.nativeMediaSenderDestroy(ptr)
    }

    private inline fun <T> withHandle(body: (Long) -> T): T = synchronized(lock) {
        if (handle == 0L) throw InterDeskCoreException.Closed()
        body(handle)
    }

    fun submitFrame(meta: VideoFrameMeta, payload: ByteArray): Int = withHandle { sender ->
        val outCount = IntArray(1)
        val st = NativeBridge.nativeMediaSenderSubmitFrame(
            sender, meta.frameId, meta.captureTimestampUs,
            meta.width, meta.height, meta.codecFlag, meta.isKeyFrame,
            payload, payload.size, outCount
        )
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_submit_frame")
        outCount[0]
    }

    fun onControl(controlPacket: ByteArray): Boolean = withHandle { sender ->
        val outKfr = BooleanArray(1)
        val st = NativeBridge.nativeMediaSenderOnControl(sender, controlPacket, controlPacket.size, outKfr)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_on_control")
        outKfr[0]
    }

    fun popDatagram(initialBufferCapacity: Int = 1500): ByteArray? = withHandle { sender ->
        popBytePacket(initialBufferCapacity) { buf, outWritten ->
            NativeBridge.nativeMediaSenderPopDatagram(sender, buf, outWritten)
        }
    }

    fun updateMetrics(rttUs: Long, lossRatePpm: Int, estimatedBandwidthKbps: Int): MediaEncodingTarget =
        withHandle { sender ->
            val outInts = IntArray(3)
            val outFloat = FloatArray(1)
            val st = NativeBridge.nativeMediaSenderUpdateMetrics(
                sender, rttUs, lossRatePpm, estimatedBandwidthKbps, outInts, outFloat
            )
            if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_update_metrics")
            MediaEncodingTarget(outInts[0], outInts[1], outInts[2] != 0, outFloat[0])
        }

    fun setFecSuppressed(suppressed: Boolean) = withHandle { sender ->
        val st = NativeBridge.nativeMediaSenderSetFecSuppressed(sender, suppressed)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_set_fec_suppressed")
    }

    fun encodingTarget(): MediaEncodingTarget = withHandle { sender ->
        val outInts = IntArray(3)
        val outFloat = FloatArray(1)
        val st = NativeBridge.nativeMediaSenderGetTarget(sender, outInts, outFloat)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_get_target")
        MediaEncodingTarget(outInts[0], outInts[1], outInts[2] != 0, outFloat[0])
    }

    fun stats(): MediaPipelineStats = withHandle { sender ->
        val out = LongArray(13)
        val st = NativeBridge.nativeMediaSenderGetStats(sender, out)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_sender_get_stats")
        MediaPipelineStats.fromArray(out)
    }
}

class RustMediaReceiver(
    maxDatagramSize: Int = 1200,
    enableNack: Boolean = true
) : AutoCloseable {
    private val lock = Any()
    private var handle: Long
    private val frameMetaScratch = LongArray(6)
    private val frameWrittenScratch = IntArray(1)
    private var frameRecvScratch = ByteArray(65_536)
    private val controlWrittenScratch = IntArray(1)
    private var controlRecvScratch = ByteArray(512)

    init {
        if (!InterDeskCore.isFfiAvailable) {
            throw InterDeskCoreException.InitializationFailed("Rust Core FFI 未就绪：${InterDeskCore.lastLoadError}")
        }
        val ptr = NativeBridge.nativeMediaReceiverCreate(maxDatagramSize, enableNack)
        if (ptr == 0L) throw InterDeskCoreException.InitializationFailed("interdesk_media_receiver_create returned NULL")
        handle = ptr
    }

    override fun close() {
        val ptr = synchronized(lock) {
            val p = handle
            handle = 0L
            p
        }
        if (ptr != 0L) NativeBridge.nativeMediaReceiverDestroy(ptr)
    }

    private inline fun <T> withHandle(body: (Long) -> T): T = synchronized(lock) {
        if (handle == 0L) throw InterDeskCoreException.Closed()
        body(handle)
    }

    fun onDatagram(datagram: ByteArray, estimatedRttUs: Long) = withHandle { receiver ->
        val st = NativeBridge.nativeMediaReceiverOnDatagram(receiver, datagram, datagram.size, estimatedRttUs)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_receiver_on_datagram")
    }

    fun poll(estimatedRttUs: Long, buildFeedback: Boolean, minRttUs: Long) = withHandle { receiver ->
        val st = NativeBridge.nativeMediaReceiverPoll(receiver, estimatedRttUs, buildFeedback, minRttUs)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_receiver_poll")
    }

    fun popFrame(initialBufferCapacity: Int = 65_536): ReceivedVideoFrame? = withHandle { receiver ->
        val minCap = maxOf(1024, initialBufferCapacity)
        if (frameRecvScratch.size < minCap) {
            frameRecvScratch = ByteArray(minCap)
        }
        val first = NativeBridge.nativeMediaReceiverPopFrame(receiver, frameMetaScratch, frameRecvScratch, frameWrittenScratch)
        if (first == FfiStatus.NOT_READY) return@withHandle null
        if (first == FfiStatus.OK) {
            return@withHandle ReceivedVideoFrame(
                VideoFrameMeta.fromArray(frameMetaScratch),
                frameRecvScratch.copyOf(frameWrittenScratch[0])
            )
        }
        if (first == FfiStatus.BUFFER_TOO_SMALL && frameWrittenScratch[0] > 0) {
            frameRecvScratch = ByteArray(frameWrittenScratch[0])
            val second = NativeBridge.nativeMediaReceiverPopFrame(receiver, frameMetaScratch, frameRecvScratch, frameWrittenScratch)
            if (second != FfiStatus.OK) {
                throw InterDeskCoreException.fromStatus(second, "interdesk_media_receiver_pop_frame(retry)")
            }
            return@withHandle ReceivedVideoFrame(
                VideoFrameMeta.fromArray(frameMetaScratch),
                frameRecvScratch.copyOf(frameWrittenScratch[0])
            )
        }
        throw InterDeskCoreException.fromStatus(first, "interdesk_media_receiver_pop_frame")
    }

    fun popControl(initialBufferCapacity: Int = 512): ByteArray? = withHandle { receiver ->
        val minCap = maxOf(128, initialBufferCapacity)
        if (controlRecvScratch.size < minCap) {
            controlRecvScratch = ByteArray(minCap)
        }
        val first = NativeBridge.nativeMediaReceiverPopControl(receiver, controlRecvScratch, controlWrittenScratch)
        if (first == FfiStatus.NOT_READY) return@withHandle null
        if (first == FfiStatus.OK) return@withHandle controlRecvScratch.copyOf(controlWrittenScratch[0])
        if (first == FfiStatus.BUFFER_TOO_SMALL && controlWrittenScratch[0] > 0) {
            controlRecvScratch = ByteArray(controlWrittenScratch[0])
            val second = NativeBridge.nativeMediaReceiverPopControl(receiver, controlRecvScratch, controlWrittenScratch)
            if (second != FfiStatus.OK) {
                throw InterDeskCoreException.fromStatus(second, "interdesk_media_receiver_pop_control(retry)")
            }
            return@withHandle controlRecvScratch.copyOf(controlWrittenScratch[0])
        }
        throw InterDeskCoreException.fromStatus(first, "interdesk_media_receiver_pop_control")
    }

    fun stats(): MediaPipelineStats = withHandle { receiver ->
        val out = LongArray(13)
        val st = NativeBridge.nativeMediaReceiverGetStats(receiver, out)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_media_receiver_get_stats")
        MediaPipelineStats.fromArray(out)
    }
}

private inline fun popBytePacket(
    capacity: Int,
    call: (ByteArray, IntArray) -> Int
): ByteArray? {
    val writtenArr = IntArray(1)
    var buf = ByteArray(maxOf(128, capacity))
    val first = call(buf, writtenArr)
    if (first == FfiStatus.NOT_READY) return null
    if (first == FfiStatus.OK) return buf.copyOf(writtenArr[0])
    if (first == FfiStatus.BUFFER_TOO_SMALL && writtenArr[0] > 0) {
        buf = ByteArray(writtenArr[0])
        val second = call(buf, writtenArr)
        if (second != FfiStatus.OK) {
            throw InterDeskCoreException.fromStatus(second, "popBytePacket(retry)")
        }
        return buf.copyOf(writtenArr[0])
    }
    throw InterDeskCoreException.fromStatus(first, "popBytePacket")
}

// MARK: - Unified Multi-Path Route Coordinator

class RustRouteCoordinator(
    initialPath: TransportPathKind,
    policy: RouteUpgradePolicy? = null
) : AutoCloseable {
    private val lock = Any()
    private var handle: Long

    init {
        if (!InterDeskCore.isFfiAvailable) {
            throw InterDeskCoreException.InitializationFailed("Rust Core FFI 未就绪：${InterDeskCore.lastLoadError}")
        }
        val ptr = if (policy != null) {
            NativeBridge.nativeRouteCoordinatorCreate(
                initialPath.rawValue, true,
                policy.minThroughputKbps, policy.minThroughputRatioVsActive,
                policy.maxPacketLossRate, policy.maxJitterMs,
                policy.minScoreImprovement, policy.upgradeCooldownMs
            )
        } else {
            NativeBridge.nativeRouteCoordinatorCreate(
                initialPath.rawValue, false, 0L, 0.0, 0.0, 0.0, 0.0, 0L
            )
        }
        if (ptr == 0L) {
            throw InterDeskCoreException.InitializationFailed("interdesk_route_coordinator_create returned NULL")
        }
        handle = ptr
    }

    override fun close() {
        val ptr = synchronized(lock) {
            val p = handle
            handle = 0L
            p
        }
        if (ptr != 0L) NativeBridge.nativeRouteCoordinatorDestroy(ptr)
    }

    private inline fun <T> withHandle(body: (Long) -> T): T = synchronized(lock) {
        if (handle == 0L) throw InterDeskCoreException.Closed()
        body(handle)
    }

    fun state(): RouteState = withHandle { coord ->
        val outGen = LongArray(1)
        val outPath = IntArray(1)
        val st = NativeBridge.nativeRouteCoordinatorGetState(coord, outGen, outPath)
        if (st != FfiStatus.OK) throw InterDeskCoreException.fromStatus(st, "interdesk_route_coordinator_get_state")
        RouteState(outGen[0], TransportPathKind.fromRaw(outPath[0]))
    }

    fun updateActiveMetrics(metrics: PathMetrics) = withHandle { coord ->
        val st = NativeBridge.nativeRouteCoordinatorUpdateActiveMetrics(
            coord, metrics.rttMs, metrics.jitterMs, metrics.packetLossRate, metrics.throughputKbps
        )
        if (st != FfiStatus.OK) {
            throw InterDeskCoreException.fromStatus(st, "interdesk_route_coordinator_update_active_metrics")
        }
    }

    fun beginShadowProbe(candidatePath: TransportPathKind): Long = withHandle { coord ->
        val outGen = LongArray(1)
        val st = NativeBridge.nativeRouteCoordinatorBeginShadowProbe(coord, candidatePath.rawValue, outGen)
        if (st != FfiStatus.OK) {
            throw InterDeskCoreException.fromStatus(st, "interdesk_route_coordinator_begin_shadow_probe")
        }
        outGen[0]
    }

    fun tryCommitShadowUpgrade(
        probeGeneration: Long,
        candidatePath: TransportPathKind,
        candidateMetrics: PathMetrics
    ): RouteSwitchDecision = withHandle { coord ->
        val outInts = IntArray(3)
        val outGen = LongArray(1)
        val outScores = DoubleArray(2)
        val st = NativeBridge.nativeRouteCoordinatorTryCommitUpgrade(
            coord, probeGeneration, candidatePath.rawValue,
            candidateMetrics.rttMs, candidateMetrics.jitterMs,
            candidateMetrics.packetLossRate, candidateMetrics.throughputKbps,
            outInts, outGen, outScores
        )
        if (st != FfiStatus.OK) {
            throw InterDeskCoreException.fromStatus(st, "interdesk_route_coordinator_try_commit_upgrade")
        }
        RouteSwitchDecision(
            outcome = RouteSwitchOutcome.fromRaw(outInts[0]),
            rejectReason = RouteRejectReason.fromRaw(outInts[1]),
            newPath = TransportPathKind.fromRaw(outInts[2]),
            newGeneration = outGen[0],
            activeScore = outScores[0],
            candidateScore = outScores[1]
        )
    }

    fun forceFailover(fallbackPath: TransportPathKind): Long = withHandle { coord ->
        val outGen = LongArray(1)
        val st = NativeBridge.nativeRouteCoordinatorForceFailover(coord, fallbackPath.rawValue, outGen)
        if (st != FfiStatus.OK) {
            throw InterDeskCoreException.fromStatus(st, "interdesk_route_coordinator_force_failover")
        }
        outGen[0]
    }
}
