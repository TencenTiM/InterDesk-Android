package com.interdesk.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

enum class FileTransferFrameType(val rawValue: UByte) {
    AUTHENTICATE(1u),
    AUTHENTICATE_RESULT(2u),
    CLIPBOARD_BULK_AUTHENTICATE(3u),
    LIST_DRIVES(10u),
    LIST_DIRECTORY(11u),
    DIRECTORY_RESULT(12u),
    LIST_QUICK_PATHS(13u),
    QUICK_PATHS_RESULT(14u),
    PROBE_DIRECTORY(15u),
    DIRECTORY_PROBE_RESULT(16u),
    CREATE_DIRECTORY(17u),
    DIRECTORY_OPERATION_RESULT(18u),
    UPLOAD_OPEN(20u),
    DOWNLOAD_OPEN(21u),
    OPEN_RESULT(22u),
    DATA(23u),
    END(24u),
    CANCEL(25u),
    ERROR(26u),
    PACE_HINT(27u),
    UPLOAD_RESUME_OPEN(28u),
    DOWNLOAD_RESUME_OPEN(29u),
    CLIPBOARD_BULK_READ(30u),
    RESUME_OPEN_RESULT(31u);

    companion object {
        fun fromRaw(raw: UByte): FileTransferFrameType? = entries.firstOrNull { it.rawValue == raw }
    }
}

@JvmInline
value class FileTransferCapabilities(val rawValue: Int) {
    fun contains(flag: FileTransferCapabilities): Boolean = (rawValue and flag.rawValue) == flag.rawValue
    operator fun plus(flag: FileTransferCapabilities): FileTransferCapabilities =
        FileTransferCapabilities(rawValue or flag.rawValue)

    companion object {
        val NONE = FileTransferCapabilities(0)
        val RAW_STREAM = FileTransferCapabilities(1 shl 0)
        val RESUME = FileTransferCapabilities(1 shl 1)
        val RESUME_CREDENTIAL = FileTransferCapabilities(1 shl 2)
        val FILE_DRAG_V1 = FileTransferCapabilities(1 shl 3)
        val FILE_DRAG_REPLACE_V1 = FileTransferCapabilities(1 shl 4)
        val REUSE_CONNECTION = FileTransferCapabilities(1 shl 5)
    }
}

data class FileTransferFrame(
    val type: FileTransferFrameType,
    val flags: UByte = 0u,
    val transferId: UUID = DotNetGuid.ZERO,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FileTransferFrame) return false
        return type == other.type &&
            flags == other.flags &&
            transferId == other.transferId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + flags.hashCode()
        result = 31 * result + transferId.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

@Serializable
data class RemoteFileItem(
    @SerialName("FileName") val fileName: String,
    @SerialName("IsFolder") val isFolder: Boolean,
    @SerialName("FileSize") val fileSize: Long,
    @SerialName("ModifiedDate") val modifiedDate: String,
    @SerialName("FileType") val fileType: String
) {
    val id: String get() = "${if (isFolder) "D" else "F"}:$fileName"
}

@Serializable
data class RemoteQuickPathItem(
    @SerialName("Key") val key: String,
    @SerialName("DisplayName") val displayName: String,
    @SerialName("Path") val path: String,
    @SerialName("IsAvailable") val isAvailable: Boolean,
    @SerialName("UnavailableReason") val unavailableReason: String = ""
)

data class FileTransferResultPayload(
    val success: Boolean,
    val length: Long,
    val error: String = ""
)

data class FileTransferOpenPayload(
    val path: String,
    val length: Long
)

data class FileTransferDataChunk(
    val offset: Long,
    val chunk: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FileTransferDataChunk) return false
        return offset == other.offset && chunk.contentEquals(other.chunk)
    }

    override fun hashCode(): Int = 31 * offset.hashCode() + chunk.contentHashCode()
}

/** Wire-exact codec for TCP 50003 File Transfer V2 (`IFT2`) matching `Network/FileTransferProtocolV2.cs`. */
object FileTransferV2Protocol {
    const val MARKER: UByte = 0xF2u
    val MAGIC: UInt = 0x3254_4649u // "IFT2"
    val VERSION: UShort = 2u
    const val RAW_STREAM_FRAME_FLAG: UByte = 0x01u
    const val P2P_TRANSPORT_FRAME_FLAG: UByte = 0x02u
    const val HEADER_LENGTH: Int = 22
    const val MAX_DATA_LENGTH: Int = 1024 * 1024
    const val MAX_PAYLOAD_LENGTH: Int = MAX_DATA_LENGTH + 64 * 1024

    val prefaceData: ByteArray
        get() {
            val writer = BinaryDataWriter(7)
            writer.writeUByte(MARKER)
            writer.writeUIntLE(MAGIC)
            writer.writeUShortLE(VERSION)
            return writer.toByteArray()
        }

    suspend fun readAndValidatePreface(stream: AsyncByteReader) {
        val bytes = stream.readExactly(7)
        val reader = BinaryDataReader(bytes)
        val m = reader.readUByte()
        val mg = reader.readUIntLE()
        val ver = reader.readUShortLE()
        if (m != MARKER || mg != MAGIC || ver != VERSION) {
            throw InterDeskProtocolException.InvalidPayload("文件传输 V2 握手头无效。")
        }
    }

    fun encodeFrame(frame: FileTransferFrame): ByteArray {
        if (frame.payload.size > MAX_PAYLOAD_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        if (frame.type == FileTransferFrameType.DATA && frame.payload.size > MAX_DATA_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        val writer = BinaryDataWriter(HEADER_LENGTH + frame.payload.size)
        writer.writeUByte(frame.type.rawValue)
        writer.writeUByte(frame.flags)
        writer.writeIntLE(frame.payload.size)
        writer.writeGuid(frame.transferId)
        writer.writeBytes(frame.payload)
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): FileTransferFrame {
        val header = stream.readExactly(HEADER_LENGTH)
        val reader = BinaryDataReader(header)
        val rawType = reader.readUByte()
        val flags = reader.readUByte()
        val payloadLength = reader.readIntLE()
        val transferId = reader.readGuid()
        val type = FileTransferFrameType.fromRaw(rawType)
            ?: throw InterDeskProtocolException.InvalidPayload("未知文件传输帧类型：$rawType")
        if (payloadLength < 0 || payloadLength > MAX_PAYLOAD_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(payloadLength)
        }
        if (type == FileTransferFrameType.DATA && payloadLength > MAX_DATA_LENGTH) {
            throw InterDeskProtocolException.InvalidLength(payloadLength)
        }
        val payload = if (payloadLength == 0) ByteArray(0) else stream.readExactly(payloadLength)
        return FileTransferFrame(type = type, flags = flags, transferId = transferId, payload = payload)
    }

    fun decodeCapabilities(payload: ByteArray): FileTransferCapabilities {
        val first = payload.firstOrNull() ?: return FileTransferCapabilities.NONE
        return FileTransferCapabilities(first.toInt() and 0xFF)
    }

    fun encodeStringPayload(value: String): ByteArray {
        val writer = BinaryDataWriter(4 + value.length)
        writer.writeLen32String(value, maxBytes = MAX_PAYLOAD_LENGTH)
        return writer.toByteArray()
    }

    fun decodeStringPayload(payload: ByteArray): String {
        val reader = BinaryDataReader(payload)
        val str = reader.readLen32String(maxBytes = MAX_PAYLOAD_LENGTH)
        if (reader.remainingCount != 0) {
            throw InterDeskProtocolException.InvalidPayload("文件传输字符串载荷存在多余字节。")
        }
        return str
    }

    fun encodeOpenPayload(path: String, length: Long): ByteArray {
        val writer = BinaryDataWriter(12 + path.length)
        writer.writeLen32String(path, maxBytes = MAX_PAYLOAD_LENGTH)
        writer.writeLongLE(length)
        return writer.toByteArray()
    }

    fun decodeOpenPayload(payload: ByteArray): FileTransferOpenPayload {
        val reader = BinaryDataReader(payload)
        val path = reader.readLen32String(maxBytes = MAX_PAYLOAD_LENGTH)
        val length = reader.readLongLE()
        if (reader.remainingCount != 0) {
            throw InterDeskProtocolException.InvalidPayload("文件打开载荷存在多余字节。")
        }
        return FileTransferOpenPayload(path, length)
    }

    fun encodeResultPayload(result: FileTransferResultPayload): ByteArray {
        val writer = BinaryDataWriter(16 + result.error.length)
        writer.writeBool(result.success)
        writer.writeLongLE(result.length)
        writer.writeLen32String(result.error, maxBytes = MAX_PAYLOAD_LENGTH)
        return writer.toByteArray()
    }

    fun decodeResultPayload(payload: ByteArray): FileTransferResultPayload {
        val reader = BinaryDataReader(payload)
        val success = reader.readBool()
        val length = reader.readLongLE()
        val error = reader.readLen32String(maxBytes = MAX_PAYLOAD_LENGTH)
        return FileTransferResultPayload(success, length, error)
    }

    fun encodeDataPayload(offset: Long, chunk: ByteArray): ByteArray {
        if (chunk.size > MAX_DATA_LENGTH - 8) {
            throw InterDeskProtocolException.InvalidLength(chunk.size)
        }
        val writer = BinaryDataWriter(8 + chunk.size)
        writer.writeLongLE(offset)
        writer.writeBytes(chunk)
        return writer.toByteArray()
    }

    fun decodeDataPayload(payload: ByteArray): FileTransferDataChunk {
        if (payload.size < 8) {
            throw InterDeskProtocolException.InvalidLength(payload.size)
        }
        val reader = BinaryDataReader(payload)
        val offset = reader.readLongLE()
        val chunk = reader.readBytes(reader.remainingCount)
        return FileTransferDataChunk(offset, chunk)
    }
}
