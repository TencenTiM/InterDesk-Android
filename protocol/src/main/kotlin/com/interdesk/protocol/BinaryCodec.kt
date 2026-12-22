package com.interdesk.protocol

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID

sealed class InterDeskProtocolException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnexpectedEof : InterDeskProtocolException("连接流提前结束（数据不完整）。")
    class InvalidMagic(val value: UInt) :
        InterDeskProtocolException(String.format("协议 Magic 无效：0x%08X。", value.toInt()))
    class UnsupportedVersion(val version: Int) :
        InterDeskProtocolException("协议版本不受支持：$version。")
    class InvalidLength(val length: Int) :
        InterDeskProtocolException("协议字段长度无效：$length。")
    class InvalidUtf8 : InterDeskProtocolException("字符串不是有效的 UTF-8 编码。")
    class InvalidPayload(val detail: String) : InterDeskProtocolException("协议载荷无效：$detail")
    class AuthenticationFailed(val failure: SecureAuthenticationFailure, val detail: String) :
        InterDeskProtocolException(detail.ifEmpty { "身份认证失败。" })
    class ChannelRejected(val detail: String) :
        InterDeskProtocolException(detail.ifEmpty { "子通道票据被远端拒绝。" })
    class CertificateInvalid(val reason: String) :
        InterDeskProtocolException("设备证书校验失败：$reason")
    class CryptographicFailure(val detail: String, cause: Throwable? = null) :
        InterDeskProtocolException("加密/解密操作失败：$detail", cause)
}

object DotNetGuid {
    val ZERO: UUID = UUID(0L, 0L)

    /** Serializes to .NET `Guid.ToByteArray()` (Data1 LE, Data2 LE, Data3 LE, Data4 BE). */
    fun toDotNetBytes(uuid: UUID): ByteArray {
        val msb = uuid.mostSignificantBits
        val lsb = uuid.leastSignificantBits
        val u0 = (msb ushr 56).toByte()
        val u1 = (msb ushr 48).toByte()
        val u2 = (msb ushr 40).toByte()
        val u3 = (msb ushr 32).toByte()
        val u4 = (msb ushr 24).toByte()
        val u5 = (msb ushr 16).toByte()
        val u6 = (msb ushr 8).toByte()
        val u7 = msb.toByte()
        return byteArrayOf(
            u3, u2, u1, u0,
            u5, u4,
            u7, u6,
            (lsb ushr 56).toByte(),
            (lsb ushr 48).toByte(),
            (lsb ushr 40).toByte(),
            (lsb ushr 32).toByte(),
            (lsb ushr 24).toByte(),
            (lsb ushr 16).toByte(),
            (lsb ushr 8).toByte(),
            lsb.toByte()
        )
    }

    /** Parses 16 bytes produced by .NET `Guid.ToByteArray()`. */
    fun fromDotNetBytes(bytes: ByteArray, offset: Int = 0): UUID? {
        if (offset < 0 || offset + 16 > bytes.size) return null
        val b0 = bytes[offset].toLong() and 0xFF
        val b1 = bytes[offset + 1].toLong() and 0xFF
        val b2 = bytes[offset + 2].toLong() and 0xFF
        val b3 = bytes[offset + 3].toLong() and 0xFF
        val b4 = bytes[offset + 4].toLong() and 0xFF
        val b5 = bytes[offset + 5].toLong() and 0xFF
        val b6 = bytes[offset + 6].toLong() and 0xFF
        val b7 = bytes[offset + 7].toLong() and 0xFF

        val msb = (b3 shl 56) or (b2 shl 48) or (b1 shl 40) or (b0 shl 32) or
            (b5 shl 24) or (b4 shl 16) or (b7 shl 8) or b6

        var lsb = 0L
        for (i in 8..15) {
            lsb = (lsb shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return UUID(msb, lsb)
    }
}

fun UUID.toDotNetBytes(): ByteArray = DotNetGuid.toDotNetBytes(this)

fun UUID.isZero(): Boolean = this == DotNetGuid.ZERO

object DotNetTime {
    /** Ticks between 0001-01-01T00:00:00Z and 1970-01-01T00:00:00Z (100ns units). */
    const val UNIX_EPOCH_TICKS: Long = 621_355_968_000_000_000L
    const val TICKS_PER_SECOND: Long = 10_000_000L
    const val TICKS_PER_MILLI: Long = 10_000L

    fun instantFromUtcTicks(ticks: Long): Instant {
        val diff = ticks - UNIX_EPOCH_TICKS
        val seconds = Math.floorDiv(diff, TICKS_PER_SECOND)
        val remTicks = Math.floorMod(diff, TICKS_PER_SECOND)
        return Instant.ofEpochSecond(seconds, remTicks * 100L)
    }

    fun utcTicksFromInstant(instant: Instant = Instant.now()): Long {
        return UNIX_EPOCH_TICKS + instant.epochSecond * TICKS_PER_SECOND + (instant.nano / 100L)
    }

    fun utcTicksFromEpochMillis(epochMillis: Long = System.currentTimeMillis()): Long {
        return UNIX_EPOCH_TICKS + epochMillis * TICKS_PER_MILLI
    }
}

internal fun decodeStrictUtf8(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
    if (length == 0) return ""
    val decoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        decoder.decode(ByteBuffer.wrap(bytes, offset, length)).toString()
    } catch (_: CharacterCodingException) {
        throw InterDeskProtocolException.InvalidUtf8()
    }
}

/** Little-endian binary buffer writer matching .NET `BinaryWriter`. */
class BinaryDataWriter(initialCapacity: Int = 64) {
    private val out = ByteArrayOutputStream(initialCapacity.coerceAtLeast(16))

    fun toByteArray(): ByteArray = out.toByteArray()

    val size: Int get() = out.size()

    fun writeUByte(value: UByte) {
        out.write(value.toInt() and 0xFF)
    }

    fun writeByte(value: Int) {
        out.write(value and 0xFF)
    }

    fun writeBool(value: Boolean) {
        out.write(if (value) 1 else 0)
    }

    fun writeUShortLE(value: UShort) {
        val v = value.toInt()
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    fun writeShortLE(value: Short) {
        val v = value.toInt()
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    fun writeIntLE(value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    fun writeUIntLE(value: UInt) = writeIntLE(value.toInt())

    fun writeLongLE(value: Long) {
        for (i in 0 until 8) {
            out.write(((value ushr (i * 8)) and 0xFFL).toInt())
        }
    }

    fun writeULongLE(value: ULong) = writeLongLE(value.toLong())

    fun writeFloatLE(value: Float) = writeIntLE(java.lang.Float.floatToRawIntBits(value))

    fun writeDoubleLE(value: Double) = writeLongLE(java.lang.Double.doubleToRawLongBits(value))

    fun writeGuid(uuid: UUID) {
        out.write(uuid.toDotNetBytes())
    }

    fun writeBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        if (length > 0) {
            out.write(bytes, offset, length)
        }
    }

    /** Writes `Int32 LE` byte length + UTF-8 bytes (used by ISC1, ICH1, ITN1, IFT2, etc.). */
    fun writeLen32String(value: String, maxBytes: Int = 65_536) {
        val utf8 = value.toByteArray(StandardCharsets.UTF_8)
        if (utf8.size > maxBytes) {
            throw InterDeskProtocolException.InvalidLength(utf8.size)
        }
        writeIntLE(utf8.size)
        writeBytes(utf8)
    }

    /** Writes .NET `BinaryWriter.Write(string)` (7-bit ULEB128 length + UTF-8 bytes). */
    fun writeDotNetString(value: String) {
        val utf8 = value.toByteArray(StandardCharsets.UTF_8)
        var length = utf8.size
        while (length >= 0x80) {
            out.write((length and 0x7F) or 0x80)
            length = length ushr 7
        }
        out.write(length)
        writeBytes(utf8)
    }
}

/** Little-endian cursor reader over `ByteArray`. */
class BinaryDataReader(private val data: ByteArray, startOffset: Int = 0) {
    var offset: Int = startOffset
        private set

    val remainingCount: Int
        get() = data.size - offset

    fun readBytes(count: Int): ByteArray {
        if (count < 0 || remainingCount < count) {
            throw InterDeskProtocolException.UnexpectedEof()
        }
        val slice = data.copyOfRange(offset, offset + count)
        offset += count
        return slice
    }

    fun readUByte(): UByte {
        if (remainingCount < 1) throw InterDeskProtocolException.UnexpectedEof()
        return data[offset++].toUByte()
    }

    fun readByte(): Byte {
        if (remainingCount < 1) throw InterDeskProtocolException.UnexpectedEof()
        return data[offset++]
    }

    fun readBool(): Boolean = readUByte().toInt() != 0

    fun readUShortLE(): UShort {
        if (remainingCount < 2) throw InterDeskProtocolException.UnexpectedEof()
        val b0 = data[offset++].toInt() and 0xFF
        val b1 = data[offset++].toInt() and 0xFF
        return (b0 or (b1 shl 8)).toUShort()
    }

    fun readIntLE(): Int {
        if (remainingCount < 4) throw InterDeskProtocolException.UnexpectedEof()
        val b0 = data[offset++].toInt() and 0xFF
        val b1 = data[offset++].toInt() and 0xFF
        val b2 = data[offset++].toInt() and 0xFF
        val b3 = data[offset++].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun readUIntLE(): UInt = readIntLE().toUInt()

    fun readLongLE(): Long {
        if (remainingCount < 8) throw InterDeskProtocolException.UnexpectedEof()
        var value = 0L
        for (i in 0 until 8) {
            value = value or ((data[offset++].toLong() and 0xFFL) shl (i * 8))
        }
        return value
    }

    fun readULongLE(): ULong = readLongLE().toULong()

    fun readFloatLE(): Float = java.lang.Float.intBitsToFloat(readIntLE())

    fun readDoubleLE(): Double = java.lang.Double.longBitsToDouble(readLongLE())

    fun readGuid(): UUID {
        val bytes = readBytes(16)
        return DotNetGuid.fromDotNetBytes(bytes)
            ?: throw InterDeskProtocolException.InvalidPayload("无法解析 16 字节 Guid。")
    }

    fun readLen32String(maxBytes: Int = 65_536): String {
        val length = readIntLE()
        if (length < 0 || length > maxBytes) {
            throw InterDeskProtocolException.InvalidLength(length)
        }
        val bytes = readBytes(length)
        return decodeStrictUtf8(bytes)
    }

    fun read7BitEncodedInt(): Int {
        var result = 0
        var shift = 0
        while (true) {
            val byte = readUByte().toInt()
            result = result or ((byte and 0x7F) shl shift)
            if ((byte and 0x80) == 0) {
                return result
            }
            shift += 7
            if (shift >= 35) {
                throw InterDeskProtocolException.InvalidLength(result)
            }
        }
    }

    fun readDotNetString(maxBytes: Int = 65_536): String {
        val length = read7BitEncodedInt()
        if (length < 0 || length > maxBytes) {
            throw InterDeskProtocolException.InvalidLength(length)
        }
        val bytes = readBytes(length)
        return decodeStrictUtf8(bytes)
    }
}

/** Suspend stream reader abstraction used by handshake and control-loop parsers. */
interface AsyncByteReader {
    suspend fun readExactly(count: Int): ByteArray
}

suspend fun AsyncByteReader.readUByte(): UByte = readExactly(1)[0].toUByte()

suspend fun AsyncByteReader.readBool(): Boolean = readUByte().toInt() != 0

suspend fun AsyncByteReader.readUShortLE(): UShort = BinaryDataReader(readExactly(2)).readUShortLE()

suspend fun AsyncByteReader.readIntLE(): Int = BinaryDataReader(readExactly(4)).readIntLE()

suspend fun AsyncByteReader.readUIntLE(): UInt = BinaryDataReader(readExactly(4)).readUIntLE()

suspend fun AsyncByteReader.readLongLE(): Long = BinaryDataReader(readExactly(8)).readLongLE()

suspend fun AsyncByteReader.readULongLE(): ULong = BinaryDataReader(readExactly(8)).readULongLE()

suspend fun AsyncByteReader.readGuid(): UUID {
    val bytes = readExactly(16)
    return DotNetGuid.fromDotNetBytes(bytes)
        ?: throw InterDeskProtocolException.InvalidPayload("无法解析 16 字节 Guid。")
}

suspend fun AsyncByteReader.readLen32String(maxBytes: Int = 65_536): String {
    val length = readIntLE()
    if (length < 0 || length > maxBytes) {
        throw InterDeskProtocolException.InvalidLength(length)
    }
    val bytes = if (length == 0) ByteArray(0) else readExactly(length)
    return decodeStrictUtf8(bytes)
}

suspend fun AsyncByteReader.readDotNetString(maxBytes: Int = 65_536): String {
    var length = 0
    var shift = 0
    while (true) {
        val byte = readUByte().toInt()
        length = length or ((byte and 0x7F) shl shift)
        if ((byte and 0x80) == 0) break
        shift += 7
        if (shift >= 35) {
            throw InterDeskProtocolException.InvalidLength(length)
        }
    }
    if (length < 0 || length > maxBytes) {
        throw InterDeskProtocolException.InvalidLength(length)
    }
    val bytes = if (length == 0) ByteArray(0) else readExactly(length)
    return decodeStrictUtf8(bytes)
}
