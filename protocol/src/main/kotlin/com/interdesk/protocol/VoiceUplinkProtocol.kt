package com.interdesk.protocol

import kotlinx.serialization.Serializable
import java.nio.charset.StandardCharsets

/** Target output route on remote host for controller microphone uplink (`Network/VoiceUplinkProtocol.cs`). */
@Serializable
enum class VoiceUplinkTargetMode(val rawValue: UByte, val displayName: String) {
    AUTO_PREFER_VIRTUAL_MIC(0u, "自动（优先虚拟麦克风）"),
    VIRTUAL_MIC_ONLY(1u, "仅虚拟麦克风"),
    SPEAKER_TALK(2u, "扬声器实时通话");

    companion object {
        fun fromRaw(raw: UByte): VoiceUplinkTargetMode? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class VoiceUplinkAckStatus(val rawValue: UByte) {
    ACCEPTED(0u),
    VIRTUAL_MIC_MISSING(1u),
    PERMISSION_DENIED(2u),
    DEVICE_INIT_FAILED(3u),
    UNSUPPORTED_VERSION(4u);

    companion object {
        fun fromRaw(raw: UByte): VoiceUplinkAckStatus? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class VoiceUplinkHello(
    val targetMode: VoiceUplinkTargetMode,
    val gainPercent: Int = 100
) {
    val clampedGainPercent: Int = gainPercent.coerceIn(0, 200)
}

data class VoiceUplinkAck(
    val status: VoiceUplinkAckStatus,
    val effectiveMode: VoiceUplinkTargetMode,
    val deviceName: String,
    val message: String
)

/**
 * Implements TCP 50006 (`SecureChannelPurpose.AUDIO`) voice uplink handshake matching Windows `VoiceUplinkProtocol.cs`.
 * - Downlink client: silent (60–80ms auto-compat) or `"IAD1"` -> server streams `"IAS1"` + Opus packets.
 * - Uplink client: immediately sends 16-byte `"IAU1"` hello -> server replies `"IAUA"` ack -> client streams Opus packets.
 */
object VoiceUplinkProtocol {
    val UPLINK_MAGIC: ByteArray = byteArrayOf(0x49, 0x41, 0x55, 0x31)   // "IAU1"
    val DOWNLINK_MAGIC: ByteArray = byteArrayOf(0x49, 0x41, 0x44, 0x31) // "IAD1"
    val ACK_MAGIC: ByteArray = byteArrayOf(0x49, 0x41, 0x55, 0x41)      // "IAUA"

    val VERSION: UShort = 1u
    const val UPLINK_HELLO_LENGTH: Int = 16
    const val MAX_ACK_TEXT_BYTES: Int = 512

    fun encodeUplinkHello(hello: VoiceUplinkHello): ByteArray {
        val writer = BinaryDataWriter(UPLINK_HELLO_LENGTH)
        writer.writeBytes(UPLINK_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(hello.targetMode.rawValue)
        writer.writeUByte(0u)
        writer.writeIntLE(hello.clampedGainPercent)
        writer.writeIntLE(SystemAudioProtocol.SAMPLES_PER_FRAME.toInt())
        return writer.toByteArray()
    }

    fun decodeUplinkHelloTail(tail12: ByteArray): VoiceUplinkHello {
        if (tail12.size != UPLINK_HELLO_LENGTH - 4) {
            throw InterDeskProtocolException.InvalidLength(tail12.size)
        }
        val reader = BinaryDataReader(tail12)
        val ver = reader.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        val rawMode = reader.readUByte()
        reader.readUByte() // reserved
        val mode = VoiceUplinkTargetMode.fromRaw(rawMode)
            ?: throw InterDeskProtocolException.InvalidPayload("语音上行目标模式无效：$rawMode")
        val gain = reader.readIntLE()
        val frameSamples = reader.readIntLE()
        if (gain !in 0..200 || frameSamples.toLong() != SystemAudioProtocol.SAMPLES_PER_FRAME) {
            throw InterDeskProtocolException.InvalidPayload("语音上行音频格式参数无效。")
        }
        return VoiceUplinkHello(targetMode = mode, gainPercent = gain)
    }

    fun encodeAck(ack: VoiceUplinkAck): ByteArray {
        var devBytes = ack.deviceName.toByteArray(StandardCharsets.UTF_8)
        var msgBytes = ack.message.toByteArray(StandardCharsets.UTF_8)
        if (devBytes.size > MAX_ACK_TEXT_BYTES) devBytes = devBytes.copyOf(MAX_ACK_TEXT_BYTES)
        if (msgBytes.size > MAX_ACK_TEXT_BYTES) msgBytes = msgBytes.copyOf(MAX_ACK_TEXT_BYTES)

        val writer = BinaryDataWriter(12 + devBytes.size + msgBytes.size)
        writer.writeBytes(ACK_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(ack.status.rawValue)
        writer.writeUByte(ack.effectiveMode.rawValue)
        writer.writeUShortLE(devBytes.size.toUShort())
        writer.writeUShortLE(msgBytes.size.toUShort())
        if (devBytes.isNotEmpty()) writer.writeBytes(devBytes)
        if (msgBytes.isNotEmpty()) writer.writeBytes(msgBytes)
        return writer.toByteArray()
    }

    suspend fun readAck(stream: AsyncByteReader): VoiceUplinkAck {
        val header = stream.readExactly(12)
        val reader = BinaryDataReader(header)
        val magic = reader.readBytes(4)
        if (!magic.contentEquals(ACK_MAGIC)) {
            throw InterDeskProtocolException.InvalidPayload("语音上行响应标识无效（对端版本可能过旧）。")
        }
        val ver = reader.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        val rawStatus = reader.readUByte()
        val rawMode = reader.readUByte()
        val devLen = reader.readUShortLE().toInt()
        val msgLen = reader.readUShortLE().toInt()
        if (devLen > MAX_ACK_TEXT_BYTES || msgLen > MAX_ACK_TEXT_BYTES) {
            throw InterDeskProtocolException.InvalidLength(maxOf(devLen, msgLen))
        }
        val devBytes = if (devLen > 0) stream.readExactly(devLen) else ByteArray(0)
        val msgBytes = if (msgLen > 0) stream.readExactly(msgLen) else ByteArray(0)
        return VoiceUplinkAck(
            status = VoiceUplinkAckStatus.fromRaw(rawStatus) ?: VoiceUplinkAckStatus.DEVICE_INIT_FAILED,
            effectiveMode = VoiceUplinkTargetMode.fromRaw(rawMode) ?: VoiceUplinkTargetMode.SPEAKER_TALK,
            deviceName = String(devBytes, StandardCharsets.UTF_8),
            message = String(msgBytes, StandardCharsets.UTF_8)
        )
    }
}
