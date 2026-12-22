package com.interdesk.protocol

import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class QuicCapabilityMarkerResult(
    val cleanedMessage: String,
    val port: Int,
    val fingerprint: String
)

data class QuicAuthVerifiedIdentity(
    val sessionId: UUID,
    val generation: Int
)

data class QuicAudioDatagram(
    val sequence: UInt,
    val samplePosition: Long,
    val opusPayload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QuicAudioDatagram) return false
        return sequence == other.sequence &&
            samplePosition == other.samplePosition &&
            opusPayload.contentEquals(other.opusPayload)
    }

    override fun hashCode(): Int {
        var result = sequence.hashCode()
        result = 31 * result + samplePosition.hashCode()
        result = 31 * result + opusPayload.contentHashCode()
        return result
    }
}

/**
 * Wire-compatible Kotlin implementation of Windows `Network/RustCore/RustQuicChannelProtocol.cs`:
 * capability marker (`[cap:rust-quic-v1:<port>:<fp>]`), `IDQ1`/`IDQK` HMAC-SHA256 session-binding auth,
 * `IDUQ` WAN UDP tunnel framing, control sub-commands, and QUIC audio datagram header codec.
 */
object RustQuicChannelProtocol {
    const val DEFAULT_LISTEN_PORT: Int = 50003
    const val CAPABILITY_PREFIX: String = "[cap:rust-quic-v1:"
    val AUTH_MAGIC: UInt = 0x3151_4449u      // "IDQ1"
    val AUTH_ACK_MAGIC: UInt = 0x4B51_4449u  // "IDQK"
    val TUNNEL_MAGIC: UInt = 0x5155_4449u    // "IDUQ"
    const val TUNNEL_HEADER_LENGTH: Int = 4
    const val MAX_TUNNEL_QUIC_PACKET_BYTES: Int = 1340
    const val AUTH_PACKET_LENGTH: Int = 56   // 4 + 16 + 4 + 32
    const val AUTH_ACK_LENGTH: Int = 4

    const val CONTROL_KEY_FRAME_REQUEST: UByte = 0x01u
    const val CONTROL_KEEPALIVE: UByte = 0x02u
    const val CONTROL_INPUT_COMMAND: UByte = 0x03u
    const val CONTROL_AUDIO_DATAGRAM_READY: UByte = 0x06u

    const val AUDIO_DATAGRAM_HEADER_LENGTH: Int = 12
    const val MUX_HEADER_LENGTH: Int = 5
    const val MUX_MAX_CHUNK_BYTES: Int = 64 * 1024
    const val MUX_OP_OPEN: UByte = 0x01u
    const val MUX_OP_DATA: UByte = 0x02u
    const val MUX_OP_CLOSE: UByte = 0x03u

    private fun isHexString(value: String): Boolean =
        value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    fun buildCapabilityMarker(port: Int, fingerprintSha256: String): String {
        val fp = fingerprintSha256.trim().lowercase()
        if (port !in 1..65535 || fp.length != 64 || !isHexString(fp)) {
            return ""
        }
        return "$CAPABILITY_PREFIX$port:$fp]"
    }

    fun parseAndStripCapabilityMarker(message: String): QuicCapabilityMarkerResult {
        val startIdx = message.indexOf(CAPABILITY_PREFIX)
        if (startIdx < 0) return QuicCapabilityMarkerResult(message, 0, "")
        val bodyStart = startIdx + CAPABILITY_PREFIX.length
        val endIdx = message.indexOf(']', bodyStart)
        if (endIdx < 0) return QuicCapabilityMarkerResult(message, 0, "")

        val body = message.substring(bodyStart, endIdx)
        val cleaned = (message.substring(0, startIdx) + message.substring(endIdx + 1)).trim()

        val sep = body.indexOf(':')
        if (sep < 0) return QuicCapabilityMarkerResult(cleaned, 0, "")
        val port = body.substring(0, sep).toIntOrNull()
        val fp = body.substring(sep + 1).lowercase()
        if (port == null || port !in 1..65535 || fp.length != 64 || !isHexString(fp)) {
            return QuicCapabilityMarkerResult(cleaned, 0, "")
        }
        return QuicCapabilityMarkerResult(cleaned, port, fp)
    }

    fun buildAuthPacket(sessionId: UUID, generation: Int, udpKey: ByteArray): ByteArray {
        if (sessionId.isZero() || generation <= 0 || udpKey.size != 32) {
            throw InterDeskProtocolException.CryptographicFailure("无效的 QUIC 认证会话材料。")
        }
        val writer = BinaryDataWriter(AUTH_PACKET_LENGTH)
        writer.writeUIntLE(AUTH_MAGIC)
        writer.writeGuid(sessionId)
        writer.writeIntLE(generation)
        val body = writer.toByteArray()
        val mac = hmacSha256(key = udpKey, data = body)
        writer.writeBytes(mac)
        return writer.toByteArray()
    }

    fun verifyAuthPacket(
        packet: ByteArray,
        lookupUdpKey: (UUID, Int) -> ByteArray?
    ): QuicAuthVerifiedIdentity? {
        if (packet.size != AUTH_PACKET_LENGTH) return null
        val reader = BinaryDataReader(packet)
        val magic = runCatching { reader.readUIntLE() }.getOrNull() ?: return null
        if (magic != AUTH_MAGIC) return null
        val sid = runCatching { reader.readGuid() }.getOrNull() ?: return null
        if (sid.isZero()) return null
        val gen = runCatching { reader.readIntLE() }.getOrNull() ?: return null
        if (gen <= 0) return null

        val udpKey = lookupUdpKey(sid, gen) ?: return null
        if (udpKey.size != 32) return null

        val body = packet.copyOfRange(0, 24)
        val receivedTag = packet.copyOfRange(24, AUTH_PACKET_LENGTH)
        val expectedTag = hmacSha256(key = udpKey, data = body)
        if (!MessageDigest.isEqual(expectedTag, receivedTag)) return null
        return QuicAuthVerifiedIdentity(sid, gen)
    }

    fun buildAuthAckPacket(): ByteArray {
        val writer = BinaryDataWriter(AUTH_ACK_LENGTH)
        writer.writeUIntLE(AUTH_ACK_MAGIC)
        return writer.toByteArray()
    }

    fun isAuthAckPacket(packet: ByteArray): Boolean {
        if (packet.size != AUTH_ACK_LENGTH) return false
        return runCatching { BinaryDataReader(packet).readUIntLE() == AUTH_ACK_MAGIC }.getOrDefault(false)
    }

    fun isTunnelPacket(payload: ByteArray): Boolean {
        if (payload.size <= TUNNEL_HEADER_LENGTH) return false
        return runCatching { BinaryDataReader(payload).readUIntLE() == TUNNEL_MAGIC }.getOrDefault(false)
    }

    fun wrapTunnelPacket(quicDatagram: ByteArray): ByteArray {
        val writer = BinaryDataWriter(TUNNEL_HEADER_LENGTH + quicDatagram.size)
        writer.writeUIntLE(TUNNEL_MAGIC)
        writer.writeBytes(quicDatagram)
        return writer.toByteArray()
    }

    fun unwrapTunnelPacket(tunnelPayload: ByteArray): ByteArray? {
        if (!isTunnelPacket(tunnelPayload)) return null
        return tunnelPayload.copyOfRange(TUNNEL_HEADER_LENGTH, tunnelPayload.size)
    }

    /** Encodes a low-latency input control command for the QUIC `Control` stream (`0x03` prefix). */
    fun encodeInputControlMessage(
        command: UByte,
        normalizedX: Float = 0f,
        normalizedY: Float = 0f,
        key: UByte = 0u,
        wheelDelta: Int = 0
    ): ByteArray? {
        val c = command.toInt()
        if (c <= 4 || c == 8 || c == 9 || c == 15) {
            val writer = BinaryDataWriter(10)
            writer.writeUByte(CONTROL_INPUT_COMMAND)
            writer.writeUByte(command)
            writer.writeFloatLE(normalizedX)
            writer.writeFloatLE(normalizedY)
            return writer.toByteArray()
        }
        if (c == 5 || c == 6 || c == 33 || c == 34) {
            return byteArrayOf(CONTROL_INPUT_COMMAND.toByte(), command.toByte(), key.toByte())
        }
        if (c == 7) {
            val writer = BinaryDataWriter(6)
            writer.writeUByte(CONTROL_INPUT_COMMAND)
            writer.writeUByte(command)
            writer.writeIntLE(wheelDelta)
            return writer.toByteArray()
        }
        return null
    }

    fun decodeAudioDatagramPayload(packet: ByteArray): QuicAudioDatagram? {
        if (packet.size <= AUDIO_DATAGRAM_HEADER_LENGTH) return null
        val reader = BinaryDataReader(packet)
        val seq = runCatching { reader.readUIntLE() }.getOrNull() ?: return null
        val pos = runCatching { reader.readLongLE() }.getOrNull() ?: return null
        return QuicAudioDatagram(
            sequence = seq,
            samplePosition = pos,
            opusPayload = packet.copyOfRange(AUDIO_DATAGRAM_HEADER_LENGTH, packet.size)
        )
    }

    internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}
