package com.interdesk.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.security.SecureRandom

enum class TerminalMessageType(val rawValue: UByte) {
    OPEN(1u),
    INPUT(2u),
    OUTPUT(3u),
    RESIZE(4u),
    EXIT(5u),
    ERROR(6u),
    OPENED(7u),
    DETACH(8u);

    companion object {
        fun fromRaw(raw: UByte): TerminalMessageType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class TerminalFrame(
    val type: TerminalMessageType,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TerminalFrame) return false
        return type == other.type && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * type.hashCode() + payload.contentHashCode()
}

@Serializable
data class TerminalOpenRequest(
    @SerialName("Version") val version: Int = RemoteTerminalProtocol.VERSION,
    @SerialName("ResumeKey") val resumeKey: String = RemoteTerminalProtocol.generateResumeKey(),
    @SerialName("Columns") val columns: Int = 100,
    @SerialName("Rows") val rows: Int = 30
)

data class TerminalSize(val columns: UShort, val rows: UShort)

/** Wire-exact codec for TCP 50004 Remote Terminal (`cmd = 32`) matching `Network/RemoteTerminalProtocol.cs`. */
object RemoteTerminalProtocol {
    const val DISPATCH_COMMAND: UByte = 32u
    const val VERSION: Int = 1
    const val MAXIMUM_PAYLOAD: Int = 64 * 1024

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val secureRandom = SecureRandom()

    fun generateResumeKey(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(64)
        for (b in bytes) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun encodeFrame(frame: TerminalFrame): ByteArray {
        if (frame.payload.size > MAXIMUM_PAYLOAD) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        val writer = BinaryDataWriter(5 + frame.payload.size)
        writer.writeUByte(frame.type.rawValue)
        writer.writeIntLE(frame.payload.size)
        writer.writeBytes(frame.payload)
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): TerminalFrame {
        val header = stream.readExactly(5)
        val reader = BinaryDataReader(header)
        val rawType = reader.readUByte()
        val length = reader.readIntLE()
        val type = TerminalMessageType.fromRaw(rawType)
            ?: throw InterDeskProtocolException.InvalidPayload("终端帧类型无效：$rawType")
        if (length < 0 || length > MAXIMUM_PAYLOAD) {
            throw InterDeskProtocolException.InvalidLength(length)
        }
        val payload = if (length == 0) ByteArray(0) else stream.readExactly(length)
        return TerminalFrame(type = type, payload = payload)
    }

    fun encodeResize(columns: UShort, rows: UShort): ByteArray {
        val writer = BinaryDataWriter(4)
        writer.writeUShortLE(columns)
        writer.writeUShortLE(rows)
        return writer.toByteArray()
    }

    fun decodeResize(payload: ByteArray): TerminalSize {
        if (payload.size != 4) throw InterDeskProtocolException.InvalidLength(payload.size)
        val reader = BinaryDataReader(payload)
        val cols = reader.readUShortLE()
        val rows = reader.readUShortLE()
        if (cols < 2u || cols > 512u || rows < 2u || rows > 256u) {
            throw InterDeskProtocolException.InvalidPayload("终端尺寸超出范围：${cols}x${rows}")
        }
        return TerminalSize(cols, rows)
    }

    fun encodeOpen(request: TerminalOpenRequest): ByteArray =
        json.encodeToString(TerminalOpenRequest.serializer(), request).toByteArray(StandardCharsets.UTF_8)

    fun decodeOpen(payload: ByteArray): TerminalOpenRequest {
        val req = json.decodeFromString(TerminalOpenRequest.serializer(), decodeStrictUtf8(payload))
        val hexOk = req.resumeKey.length == 64 && req.resumeKey.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
        if (req.version != VERSION || !hexOk || req.columns !in 2..512 || req.rows !in 2..256) {
            throw InterDeskProtocolException.InvalidPayload("终端打开请求参数无效。")
        }
        return req
    }
}
