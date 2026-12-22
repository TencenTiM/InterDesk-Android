package com.interdesk.protocol

import java.nio.charset.StandardCharsets
import java.util.UUID

enum class ClipboardMessageType(val rawValue: UByte) {
    CLIPBOARD_OFFER(1u),
    FILE_READ_REQUEST(2u),
    FILE_READ_RESPONSE(3u),
    RELEASE_CONTENT(4u),
    BULK_TICKET(5u),
    P2P_ACTIVATION_REQUEST(6u),
    P2P_ACTIVATION_RESPONSE(7u),
    P2P_COMMIT_REQUEST(8u),
    P2P_COMMIT_RESPONSE(9u),
    P2P_FALLBACK_REQUEST(10u),
    P2P_FALLBACK_RESPONSE(11u);

    companion object {
        fun fromRaw(raw: UByte): ClipboardMessageType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class ClipboardFrame(
    val messageType: ClipboardMessageType,
    val correlationId: UUID = UUID.randomUUID(),
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ClipboardFrame) return false
        return messageType == other.messageType &&
            correlationId == other.correlationId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = messageType.hashCode()
        result = 31 * result + correlationId.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

data class ClipboardFormatPayload(
    val formatId: UInt,
    val name: String = "",
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ClipboardFormatPayload) return false
        return formatId == other.formatId && name == other.name && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = formatId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class ClipboardTextSnapshot(
    val contentId: UUID,
    val version: Long,
    val originSessionId: String,
    val text: String?
)

/** Implements TCP 50004 persistent clipboard framing (`ICLP`) matching `Network/ClipboardChannel.cs`. */
object ClipboardProtocol {
    const val PERSISTENT_CLIPBOARD_COMMAND: UByte = 40u
    const val MAGIC: Int = 1_347_175_241 // "ICLP"
    const val VERSION: Int = 1
    val CF_TEXT: UInt = 1u
    val CF_UNICODE_TEXT: UInt = 13u
    const val MAX_FRAME_PAYLOAD: Int = 32 * 1024 * 1024
    const val MAX_PROTOCOL_FRAME_PAYLOAD: Int = 268_435_456 // 256 MB

    fun encodeFrame(frame: ClipboardFrame): ByteArray {
        if (frame.payload.size > MAX_FRAME_PAYLOAD) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        val writer = BinaryDataWriter(29 + frame.payload.size)
        writer.writeIntLE(MAGIC)
        writer.writeIntLE(VERSION)
        writer.writeUByte(frame.messageType.rawValue)
        writer.writeGuid(frame.correlationId)
        writer.writeIntLE(frame.payload.size)
        writer.writeBytes(frame.payload)
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): ClipboardFrame =
        readFrameSkippingOversized(stream, maxKeepBytes = MAX_FRAME_PAYLOAD)

    /**
     * Reads an `ICLP` frame up to Windows' 256 MB wire limit. Payloads exceeding `maxKeepBytes`
     * are drained in chunks so the persistent TCP 50004 clipboard stream never disconnects or OOMs.
     */
    suspend fun readFrameSkippingOversized(
        stream: AsyncByteReader,
        maxKeepBytes: Int = 16 * 1024 * 1024
    ): ClipboardFrame {
        val m = stream.readIntLE()
        if (m != MAGIC) {
            throw InterDeskProtocolException.InvalidMagic(m.toUInt())
        }
        val ver = stream.readIntLE()
        if (ver != VERSION) {
            throw InterDeskProtocolException.UnsupportedVersion(ver)
        }
        val rawType = stream.readUByte()
        val msgType = ClipboardMessageType.fromRaw(rawType)
            ?: throw InterDeskProtocolException.InvalidPayload("剪贴板消息类型无效：$rawType")
        val correlationId = stream.readGuid()
        val payloadLength = stream.readIntLE()
        if (payloadLength < 0 || payloadLength > MAX_PROTOCOL_FRAME_PAYLOAD) {
            throw InterDeskProtocolException.InvalidLength(payloadLength)
        }
        if (payloadLength == 0) {
            return ClipboardFrame(msgType, correlationId, ByteArray(0))
        }
        if (payloadLength > maxKeepBytes) {
            var remaining = payloadLength
            val chunkSize = 64 * 1024
            while (remaining > 0) {
                val toRead = minOf(remaining, chunkSize)
                stream.readExactly(toRead)
                remaining -= toRead
            }
            return ClipboardFrame(msgType, correlationId, ByteArray(0))
        }
        val payload = stream.readExactly(payloadLength)
        return ClipboardFrame(msgType, correlationId, payload)
    }

    /** Serializes a UTF-16LE (`CF_UNICODETEXT`) text clipboard snapshot for Windows. */
    fun encodeTextSnapshot(
        text: String,
        originSessionId: String,
        version: Long = DotNetTime.utcTicksFromInstant()
    ): ByteArray {
        val rawUtf16 = text.toByteArray(StandardCharsets.UTF_16LE)
        val utf16Data = ByteArray(rawUtf16.size + 2)
        System.arraycopy(rawUtf16, 0, utf16Data, 0, rawUtf16.size)
        // trailing 0x00, 0x00 null terminator already zero-initialized

        val writer = BinaryDataWriter(64 + utf16Data.size)
        writer.writeGuid(UUID.randomUUID())
        writer.writeLongLE(version)
        writer.writeDotNetString(originSessionId)
        writer.writeIntLE(1) // 1 format
        writer.writeUIntLE(CF_UNICODE_TEXT)
        writer.writeDotNetString("")
        writer.writeIntLE(utf16Data.size)
        writer.writeBytes(utf16Data)
        writer.writeIntLE(0) // 0 files
        return writer.toByteArray()
    }

    /** Parses a `ClipboardOffer` payload and extracts `CF_UNICODETEXT` (or `CF_TEXT` fallback). */
    fun decodeTextSnapshot(payload: ByteArray): ClipboardTextSnapshot {
        val reader = BinaryDataReader(payload)
        val contentId = reader.readGuid()
        val version = reader.readLongLE()
        val originSessionId = reader.readDotNetString(maxBytes = 256)
        val formatCount = reader.readIntLE()
        if (formatCount < 0 || formatCount > 64) {
            throw InterDeskProtocolException.InvalidLength(formatCount)
        }

        var extractedText: String? = null
        var fallbackAnsiText: String? = null
        repeat(formatCount) {
            val formatId = reader.readUIntLE()
            reader.readDotNetString(maxBytes = 1024)
            val dataLen = reader.readIntLE()
            if (dataLen < 0 || dataLen > MAX_PROTOCOL_FRAME_PAYLOAD) {
                throw InterDeskProtocolException.InvalidLength(dataLen)
            }
            val formatData = reader.readBytes(dataLen)
            if (formatId == CF_UNICODE_TEXT && extractedText == null) {
                extractedText = decodeUtf16NullTerminated(formatData)
            } else if (formatId == CF_TEXT && fallbackAnsiText == null) {
                fallbackAnsiText = decodeUtf8NullTerminated(formatData)
            }
        }

        return ClipboardTextSnapshot(
            contentId = contentId,
            version = version,
            originSessionId = originSessionId,
            text = extractedText ?: fallbackAnsiText
        )
    }

    private fun decodeUtf8NullTerminated(data: ByteArray): String {
        if (data.isEmpty()) return ""
        var end = 0
        while (end < data.size && data[end] != 0.toByte()) end++
        return runCatching { decodeStrictUtf8(data, 0, end) }
            .getOrElse { String(data, 0, end, StandardCharsets.ISO_8859_1) }
    }

    private fun decodeUtf16NullTerminated(data: ByteArray): String {
        if (data.isEmpty()) return ""
        var end = data.size - (data.size % 2)
        while (end >= 2 && data[end - 2] == 0.toByte() && data[end - 1] == 0.toByte()) {
            end -= 2
        }
        return String(data, 0, end, StandardCharsets.UTF_16LE)
    }
}
