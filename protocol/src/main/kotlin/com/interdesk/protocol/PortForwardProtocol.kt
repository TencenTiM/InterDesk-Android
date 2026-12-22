package com.interdesk.protocol

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class PortForwardOp(val rawValue: UByte) {
    HELLO(1u),
    HELLO_ACK(2u),
    OPEN(3u),
    OPEN_ACK(4u),
    DATA(5u),
    HALF_CLOSE(6u),
    RESET(7u),
    KEEPALIVE(8u);

    companion object {
        fun fromRaw(raw: UByte): PortForwardOp? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class PortForwardFrame(
    val streamId: UInt,
    val op: PortForwardOp,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PortForwardFrame) return false
        return streamId == other.streamId && op == other.op && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = streamId.hashCode()
        result = 31 * result + op.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

@Serializable
data class PortForwardRule(
    val id: String = UUID.randomUUID().toString().replace("-", "").take(12),
    val name: String,
    val localBindHost: String = "127.0.0.1",
    val localPort: Int,
    val remoteHost: String = "127.0.0.1",
    val remotePort: Int,
    val enabled: Boolean = true
) {
    val summary: String get() = "$localBindHost:$localPort → $remoteHost:$remotePort"
}

data class PortForwardAck(val ok: Boolean, val message: String)
data class PortForwardOpenTarget(val remoteHost: String, val remotePort: Int)

/**
 * Wire-compatible Kotlin implementation of Windows `Network/PortForwardProtocol.cs`.
 * Reuses authenticated TCP 50004 (`SecureChannelPurpose.CLIPBOARD` + sub-command byte `33`).
 * Frame format: `[u32 LE StreamId][u8 Op][i32 LE Length][byte[Length] Payload]`.
 */
object PortForwardProtocol {
    const val COMMAND: UByte = 33u
    val VERSION: UShort = 1u
    const val HEADER_LENGTH: Int = 9
    const val MAX_PAYLOAD_BYTES: Int = 64 * 1024
    const val MAX_HOST_LENGTH: Int = 255
    const val MAX_CONCURRENT_STREAMS_PER_TUNNEL: Int = 64

    fun encodeFrame(frame: PortForwardFrame): ByteArray {
        if (frame.payload.size > MAX_PAYLOAD_BYTES) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        val writer = BinaryDataWriter(HEADER_LENGTH + frame.payload.size)
        writer.writeUIntLE(frame.streamId)
        writer.writeUByte(frame.op.rawValue)
        writer.writeIntLE(frame.payload.size)
        if (frame.payload.isNotEmpty()) {
            writer.writeBytes(frame.payload)
        }
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): PortForwardFrame {
        val header = stream.readExactly(HEADER_LENGTH)
        val reader = BinaryDataReader(header)
        val streamId = reader.readUIntLE()
        val rawOp = reader.readUByte()
        val length = reader.readIntLE()
        val op = PortForwardOp.fromRaw(rawOp)
        if (op == null || length < 0 || length > MAX_PAYLOAD_BYTES) {
            throw InterDeskProtocolException.InvalidPayload("端口转发帧头类型或长度无效。")
        }
        val payload = if (length > 0) stream.readExactly(length) else ByteArray(0)
        return PortForwardFrame(streamId = streamId, op = op, payload = payload)
    }

    fun encodeHello(): ByteArray {
        val writer = BinaryDataWriter(2)
        writer.writeUShortLE(VERSION)
        return writer.toByteArray()
    }

    fun decodeHello(payload: ByteArray): UShort {
        if (payload.size != 2) throw InterDeskProtocolException.InvalidLength(payload.size)
        return BinaryDataReader(payload).readUShortLE()
    }

    fun encodeAck(ok: Boolean, message: String = ""): ByteArray {
        var text = message.toByteArray(StandardCharsets.UTF_8)
        if (text.size > 512) text = text.copyOf(512)
        val writer = BinaryDataWriter(1 + text.size)
        writer.writeUByte(if (ok) 1u else 0u)
        if (text.isNotEmpty()) writer.writeBytes(text)
        return writer.toByteArray()
    }

    fun decodeAck(payload: ByteArray): PortForwardAck {
        if (payload.isEmpty()) {
            throw InterDeskProtocolException.InvalidPayload("端口转发响应载荷为空。")
        }
        val ok = payload[0] != 0.toByte()
        val msg = if (payload.size > 1) String(payload, 1, payload.size - 1, StandardCharsets.UTF_8) else ""
        return PortForwardAck(ok, msg)
    }

    fun encodeOpen(remoteHost: String, remotePort: Int): ByteArray {
        val normalized = normalizeHost(remoteHost)
        if (remotePort !in 1..65535) {
            throw InterDeskProtocolException.InvalidPayload("远端端口必须在 1-65535 之间。")
        }
        val hostBytes = normalized.toByteArray(StandardCharsets.UTF_8)
        if (hostBytes.isEmpty() || hostBytes.size > MAX_HOST_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(hostBytes.size)
        }
        val writer = BinaryDataWriter(4 + hostBytes.size)
        writer.writeUShortLE(hostBytes.size.toUShort())
        writer.writeBytes(hostBytes)
        writer.writeUShortLE(remotePort.toUShort())
        return writer.toByteArray()
    }

    fun decodeOpen(payload: ByteArray): PortForwardOpenTarget {
        if (payload.size < 4) throw InterDeskProtocolException.InvalidLength(payload.size)
        val reader = BinaryDataReader(payload)
        val hostLen = reader.readUShortLE().toInt()
        if (hostLen <= 0 || hostLen > MAX_HOST_LENGTH || payload.size != 4 + hostLen) {
            throw InterDeskProtocolException.InvalidPayload("端口转发目标打开请求格式无效。")
        }
        val hostBytes = reader.readBytes(hostLen)
        val host = normalizeHost(String(hostBytes, StandardCharsets.UTF_8))
        val port = reader.readUShortLE().toInt()
        if (port !in 1..65535) {
            throw InterDeskProtocolException.InvalidPayload("端口转发目标端口无效。")
        }
        return PortForwardOpenTarget(host, port)
    }

    fun normalizeHost(host: String): String {
        val trimmed = host.trim()
        if (trimmed.isEmpty()) return "127.0.0.1"
        val utf8Len = trimmed.toByteArray(StandardCharsets.UTF_8).size
        if (utf8Len > MAX_HOST_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(utf8Len)
        }
        for (ch in trimmed) {
            if (ch.isISOControl() || ch.isWhitespace()) {
                throw InterDeskProtocolException.InvalidPayload("目标主机地址包含非法字符。")
            }
        }
        return trimmed
    }
}
