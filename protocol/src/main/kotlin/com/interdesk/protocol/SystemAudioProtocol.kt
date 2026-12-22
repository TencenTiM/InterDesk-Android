package com.interdesk.protocol

/** Single 20ms Opus audio packet over authenticated TCP 50006 (`IAS1`). */
data class SystemAudioPacket(
    val sequence: UInt,
    val samplePosition: Long,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SystemAudioPacket) return false
        return sequence == other.sequence &&
            samplePosition == other.samplePosition &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = sequence.hashCode()
        result = 31 * result + samplePosition.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/** Implements TCP 50006 (`IAS1`) 48kHz Stereo 20ms Opus audio stream protocol matching `Network/SystemAudioProtocol.cs`. */
object SystemAudioProtocol {
    const val PORT: Int = 50006
    const val SAMPLE_RATE: Int = 48_000
    const val CHANNELS: Int = 2
    const val SAMPLES_PER_FRAME: Long = 960L
    const val MAXIMUM_PACKET_BYTES: Int = 1275

    /** 16-byte format header: "IAS1", version=1 (u16 LE), channels=2 (u16 LE), sampleRate=48000 (u32 LE), frameSamples=960 (u32 LE). */
    val FORMAT_HEADER: ByteArray = byteArrayOf(
        0x49, 0x41, 0x53, 0x31,
        1, 0,
        2, 0,
        0x80.toByte(), 0xBB.toByte(), 0, 0,
        0xC0.toByte(), 3, 0, 0
    )

    suspend fun readFormat(stream: AsyncByteReader) {
        val bytes = stream.readExactly(FORMAT_HEADER.size)
        if (!bytes.contentEquals(FORMAT_HEADER)) {
            throw InterDeskProtocolException.InvalidPayload("远端系统声音格式头不受支持。")
        }
    }

    fun encodeFrame(packet: SystemAudioPacket): ByteArray {
        validate(packet.samplePosition, packet.payload.size)
        val writer = BinaryDataWriter(16 + packet.payload.size)
        writer.writeUIntLE(packet.sequence)
        writer.writeLongLE(packet.samplePosition)
        writer.writeIntLE(packet.payload.size)
        writer.writeBytes(packet.payload)
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): SystemAudioPacket {
        val header = stream.readExactly(16)
        val reader = BinaryDataReader(header)
        val sequence = reader.readUIntLE()
        val position = reader.readLongLE()
        val length = reader.readIntLE()
        validate(position, length)
        val payload = stream.readExactly(length)
        return SystemAudioPacket(sequence = sequence, samplePosition = position, payload = payload)
    }

    private fun validate(position: Long, length: Int) {
        if (position < 0L || position % SAMPLES_PER_FRAME != 0L || length < 1 || length > MAXIMUM_PACKET_BYTES) {
            throw InterDeskProtocolException.InvalidPayload("系统声音数据包元数据无效。")
        }
    }
}
