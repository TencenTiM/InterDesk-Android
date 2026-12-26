package com.interdesk.protocol

import java.io.ByteArrayOutputStream

enum class VideoCodecFlag(val rawValue: UByte, val displayName: String) {
    JPEG(0u, "JPEG"),
    H264_HARDWARE(1u, "H.264"),
    H264_SOFTWARE(2u, "H.264 SW"),
    H265_HARDWARE(3u, "H.265"),
    JPEG_FALLBACK(4u, "JPEG Fallback"),
    HEVC_444_HARDWARE(5u, "HEVC 4:4:4"),
    H264_444_SOFTWARE(6u, "H.264 4:4:4"),
    PACKED_444(7u, "Packed 4:4:4"),
    AV1_HARDWARE(9u, "AV1 4:2:0");

    val isH264: Boolean get() = this == H264_HARDWARE || this == H264_SOFTWARE
    val isH265: Boolean get() = this == H265_HARDWARE
    val isAv1: Boolean get() = this == AV1_HARDWARE
    val isJpeg: Boolean get() = this == JPEG || this == JPEG_FALLBACK

    companion object {
        fun fromRaw(raw: UByte): VideoCodecFlag? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class TcpVideoV1Frame(
    val codecFlag: VideoCodecFlag,
    val cursorId: UByte = 0u,
    val payload: ByteArray
) {
    fun encode(): ByteArray {
        if (payload.isEmpty() || payload.size > MAX_ENCODED_FRAME_BYTES) {
            throw InterDeskProtocolException.InvalidLength(payload.size)
        }
        val writer = BinaryDataWriter(6 + payload.size)
        writer.writeIntLE(2 + payload.size)
        writer.writeUByte(codecFlag.rawValue)
        writer.writeUByte(cursorId)
        writer.writeBytes(payload)
        return writer.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TcpVideoV1Frame) return false
        return codecFlag == other.codecFlag &&
            cursorId == other.cursorId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = codecFlag.hashCode()
        result = 31 * result + cursorId.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        const val MAX_ENCODED_FRAME_BYTES: Int = 32 * 1024 * 1024

        suspend fun read(stream: AsyncByteReader): TcpVideoV1Frame {
            val header = stream.readExactly(6)
            val reader = BinaryDataReader(header)
            val totalLength = reader.readIntLE()
            val rawFlag = reader.readUByte()
            val cursorId = reader.readUByte()
            val codec = VideoCodecFlag.fromRaw(rawFlag)
                ?: throw InterDeskProtocolException.InvalidPayload("不支持的视频编码标志：$rawFlag")
            val dataLength = totalLength - 2
            if (dataLength <= 0 || dataLength > MAX_ENCODED_FRAME_BYTES) {
                throw InterDeskProtocolException.InvalidLength(dataLength)
            }
            val payload = stream.readExactly(dataLength)
            return TcpVideoV1Frame(codecFlag = codec, cursorId = cursorId, payload = payload)
        }
    }
}

/** Parsed Annex-B access unit split into parameter sets and length-prefixed AVCC/HVCC sample payload. */
data class ParsedVideoAccessUnit(
    val isHevc: Boolean,
    val vps: List<ByteArray>,
    val sps: List<ByteArray>,
    val pps: List<ByteArray>,
    val isKeyFrame: Boolean,
    val lengthPrefixedSampleData: ByteArray
) {
    /** Builds an Annex-B CSD buffer (`00 00 00 01` prefixed VPS/SPS/PPS) suitable for Android `MediaCodec`. */
    fun buildAnnexBConfigData(): ByteArray {
        val out = ByteArrayOutputStream()
        val startCode = byteArrayOf(0x00, 0x00, 0x00, 0x01)
        for (n in vps) {
            out.write(startCode)
            out.write(n)
        }
        for (n in sps) {
            out.write(startCode)
            out.write(n)
        }
        for (n in pps) {
            out.write(startCode)
            out.write(n)
        }
        return out.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ParsedVideoAccessUnit) return false
        return isHevc == other.isHevc &&
            isKeyFrame == other.isKeyFrame &&
            vps.size == other.vps.size && vps.zip(other.vps).all { (a, b) -> a.contentEquals(b) } &&
            sps.size == other.sps.size && sps.zip(other.sps).all { (a, b) -> a.contentEquals(b) } &&
            pps.size == other.pps.size && pps.zip(other.pps).all { (a, b) -> a.contentEquals(b) } &&
            lengthPrefixedSampleData.contentEquals(other.lengthPrefixedSampleData)
    }

    override fun hashCode(): Int {
        var result = isHevc.hashCode()
        result = 31 * result + isKeyFrame.hashCode()
        result = 31 * result + lengthPrefixedSampleData.contentHashCode()
        return result
    }
}

/** Parses Annex-B H.264 / H.265 bitstreams into NAL units, parameter sets, and keyframe metadata. */
object AnnexBParser {
    fun splitNalUnits(data: ByteArray): List<ByteArray> {
        val count = data.size
        if (count < 3) return emptyList()
        val ranges = ArrayList<Pair<Int, Int>>(8)
        var currentStart: Int? = null
        var i = 0

        while (i + 3 <= count) {
            if (data[i] == 0x00.toByte() && data[i + 1] == 0x00.toByte()) {
                if (data[i + 2] == 0x01.toByte()) {
                    currentStart?.let { start -> if (start < i) ranges.add(start to i) }
                    currentStart = i + 3
                    i += 3
                    continue
                } else if (i + 4 <= count && data[i + 2] == 0x00.toByte() && data[i + 3] == 0x01.toByte()) {
                    currentStart?.let { start -> if (start < i) ranges.add(start to i) }
                    currentStart = i + 4
                    i += 4
                    continue
                }
            }
            i++
        }

        currentStart?.let { start -> if (start < count) ranges.add(start to count) }
        if (ranges.isEmpty()) return emptyList()

        return ranges.map { (start, end) -> data.copyOfRange(start, end) }
    }

    fun parseAccessUnit(annexB: ByteArray, isHevc: Boolean): ParsedVideoAccessUnit {
        val units = splitNalUnits(annexB)
        val vps = ArrayList<ByteArray>(1)
        val sps = ArrayList<ByteArray>(1)
        val pps = ArrayList<ByteArray>(1)
        var isKeyFrame = false
        val sample = ByteArrayOutputStream(annexB.size + units.size * 4)

        for (nalu in units) {
            if (nalu.isEmpty()) continue
            val firstByte = nalu[0].toInt() and 0xFF
            if (isHevc) {
                val nalType = (firstByte ushr 1) and 0x3F
                when (nalType) {
                    32 -> {
                        vps.add(nalu)
                        continue
                    }
                    33 -> {
                        sps.add(nalu)
                        continue
                    }
                    34 -> {
                        pps.add(nalu)
                        continue
                    }
                    35, 39, 40 -> continue // AUD / SEI
                    in 16..21 -> isKeyFrame = true // BLA / IDR / CRA IRAP
                }
            } else {
                val nalType = firstByte and 0x1F
                when (nalType) {
                    7 -> {
                        sps.add(nalu)
                        continue
                    }
                    8 -> {
                        pps.add(nalu)
                        continue
                    }
                    6, 9 -> continue // SEI / AUD
                    5 -> isKeyFrame = true // IDR
                }
            }

            val len = nalu.size
            sample.write((len ushr 24) and 0xFF)
            sample.write((len ushr 16) and 0xFF)
            sample.write((len ushr 8) and 0xFF)
            sample.write(len and 0xFF)
            sample.write(nalu)
        }

        return ParsedVideoAccessUnit(
            isHevc = isHevc,
            vps = vps,
            sps = sps,
            pps = pps,
            isKeyFrame = isKeyFrame,
            lengthPrefixedSampleData = sample.toByteArray()
        )
    }
}

/**
 * Low-Overhead AV1 OBU parser for cross-platform FFmpeg -> Android MediaCodec decoding.
 */
object Av1ObuParser {
    private const val OBU_TYPE_SEQUENCE_HEADER = 1

    fun extractSequenceHeaderObu(data: ByteArray): ByteArray? {
        if (data.isEmpty()) return null
        var offset = 0
        while (offset < data.size) {
            val obuStart = offset
            val header = data[offset].toInt() and 0xFF
            offset++
            if ((header and 0x80) != 0) return null // obu_forbidden_bit must be 0

            val obuType = (header ushr 3) and 0x0F
            val hasExtension = (header and 0x04) != 0
            val hasSizeField = (header and 0x02) != 0

            if (hasExtension) {
                if (offset >= data.size) return null
                offset++
            }
            if (!hasSizeField) return null

            var payloadSize = 0L
            var lebOk = false
            for (i in 0 until 8) {
                if (offset >= data.size) return null
                val b = data[offset].toInt() and 0xFF
                offset++
                payloadSize = payloadSize or ((b and 0x7F).toLong() shl (i * 7))
                if ((b and 0x80) == 0) {
                    lebOk = true
                    break
                }
            }
            if (!lebOk || payloadSize < 0L || payloadSize > (data.size - offset).toLong()) return null
            val obuEnd = offset + payloadSize.toInt()
            if (obuType == OBU_TYPE_SEQUENCE_HEADER) {
                return data.copyOfRange(obuStart, obuEnd)
            }
            offset = obuEnd
        }
        return null
    }

    fun containsSequenceHeader(data: ByteArray): Boolean = extractSequenceHeaderObu(data) != null

    fun buildAv1CConfigurationRecord(sequenceHeaderObu: ByteArray): ByteArray {
        val out = ByteArray(4 + sequenceHeaderObu.size)
        out[0] = 0x81.toByte()
        out[1] = 0x08.toByte()
        out[2] = 0x0C.toByte()
        out[3] = 0x00.toByte()
        System.arraycopy(sequenceHeaderObu, 0, out, 4, sequenceHeaderObu.size)
        return out
    }
}
