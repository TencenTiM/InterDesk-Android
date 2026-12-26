package com.interdesk.protocol

import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

enum class SecureUdpPacketType(val rawValue: UByte) {
    HEARTBEAT(1u),
    VIDEO_SLICE(2u),
    FEC_SLICE(3u),
    RUST_MEDIA_DATA(4u),
    RUST_MEDIA_CONTROL(5u);

    companion object {
        fun fromRaw(raw: UByte): SecureUdpPacketType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class SecureUdpPacketMetadata(
    val type: SecureUdpPacketType,
    val sessionId: UUID,
    val generation: Int,
    val sequence: ULong,
    val frameId: Int,
    val totalSlices: UShort,
    val sliceIndex: UShort,
    val codecFlag: UByte,
    val cursorId: UByte,
    val payloadLength: Int
)

data class DecryptedUdpPacket(
    val metadata: SecureUdpPacketMetadata,
    val plaintext: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecryptedUdpPacket) return false
        return metadata == other.metadata && plaintext.contentEquals(other.plaintext)
    }

    override fun hashCode(): Int = 31 * metadata.hashCode() + plaintext.contentHashCode()
}

/** 512-packet sliding replay window (8 x 64 bits) to tolerate WAN UDP bursts & reordering on large 2K/4K keyframes. */
class SecureReplayWindow {
    private val lock = Any()
    private var highestSequence: ULong = 0uL
    private var words = LongArray(8)

    fun tryAccept(sequence: ULong): Boolean {
        if (sequence == 0uL) return false
        synchronized(lock) {
            if (highestSequence == 0uL) {
                highestSequence = sequence
                words.fill(0L)
                words[0] = 1L
                return true
            }
            if (sequence > highestSequence) {
                val shift = sequence - highestSequence
                if (shift >= 512uL) {
                    words.fill(0L)
                    words[0] = 1L
                } else {
                    shiftWindowLeft(shift.toInt())
                    words[0] = words[0] or 1L
                }
                highestSequence = sequence
                return true
            }
            val distance = highestSequence - sequence
            if (distance >= 512uL) return false
            val wordIndex = (distance / 64uL).toInt()
            val bit = 1L shl (distance % 64uL).toInt()
            if ((words[wordIndex] and bit) != 0L) return false
            words[wordIndex] = words[wordIndex] or bit
            return true
        }
    }

    private fun shiftWindowLeft(shift: Int) {
        val wordShift = shift / 64
        val bitShift = shift % 64
        val next = LongArray(8)
        for (idx in 0 until 8) {
            val dest = idx + wordShift
            if (dest < 8) {
                next[dest] = next[dest] or (words[idx] shl bitShift)
            }
            if (bitShift > 0 && dest + 1 < 8) {
                next[dest + 1] = next[dest + 1] or (words[idx] ushr (64 - bitShift))
            }
        }
        words = next
    }
}

/** Implements `IDU1` AES-256-GCM UDP video packet codec matching `Network/SecureUdpProtocol.cs`. */
class SecureUdpSessionCrypto(
    val sessionId: UUID,
    val generation: Int,
    val baseNoncePrefix: UInt,
    udpKey: ByteArray
) {
    private val keySpec: SecretKeySpec
    private val replayWindow = SecureReplayWindow()
    private val sendLock = Any()
    private var sendSequence: ULong = 0uL

    init {
        if (sessionId.isZero() || generation <= 0 || udpKey.size != 32) {
            throw InterDeskProtocolException.CryptographicFailure("UDP 会话密钥材料无效。")
        }
        keySpec = SecretKeySpec(udpKey.copyOf(), "AES")
    }

    fun nextSendSequence(): ULong = synchronized(sendLock) {
        sendSequence = sendSequence + 1uL
        if (sendSequence == 0uL) sendSequence = 1uL
        sendSequence
    }

    fun encryptClientHeartbeat(advertiseRustMedia: Boolean = false): ByteArray =
        encryptPacket(
            type = SecureUdpPacketType.HEARTBEAT,
            noncePrefix = baseNoncePrefix xor CLIENT_DIRECTION_MASK,
            sequence = nextSendSequence(),
            frameId = 0,
            totalSlices = 0u,
            sliceIndex = if (advertiseRustMedia) RUST_MEDIA_CAPABILITY_FLAG else 0u,
            codecFlag = 0u,
            cursorId = 0u,
            payload = ByteArray(0)
        )

    fun encryptClientRustMediaControl(controlDatagram: ByteArray): ByteArray =
        encryptPacket(
            type = SecureUdpPacketType.RUST_MEDIA_CONTROL,
            noncePrefix = baseNoncePrefix xor CLIENT_DIRECTION_MASK,
            sequence = nextSendSequence(),
            frameId = 0,
            totalSlices = 1u,
            sliceIndex = 0u,
            codecFlag = 0u,
            cursorId = 0u,
            payload = controlDatagram
        )

    fun encryptServerRustMediaData(
        frameId: Int,
        codecFlag: UByte,
        cursorId: UByte = 0u,
        datagram: ByteArray
    ): ByteArray =
        encryptPacket(
            type = SecureUdpPacketType.RUST_MEDIA_DATA,
            noncePrefix = baseNoncePrefix xor SERVER_DIRECTION_MASK,
            sequence = nextSendSequence(),
            frameId = frameId,
            totalSlices = 1u,
            sliceIndex = 0u,
            codecFlag = codecFlag,
            cursorId = cursorId,
            payload = datagram
        )

    fun encryptServerPacket(
        type: SecureUdpPacketType = SecureUdpPacketType.VIDEO_SLICE,
        sequence: ULong,
        frameId: Int,
        totalSlices: UShort,
        sliceIndex: UShort,
        codecFlag: UByte,
        cursorId: UByte,
        payload: ByteArray
    ): ByteArray =
        encryptPacket(
            type = type,
            noncePrefix = baseNoncePrefix xor SERVER_DIRECTION_MASK,
            sequence = sequence,
            frameId = frameId,
            totalSlices = totalSlices,
            sliceIndex = sliceIndex,
            codecFlag = codecFlag,
            cursorId = cursorId,
            payload = payload
        )

    fun decryptServerPacket(packet: ByteArray): DecryptedUdpPacket? {
        if (packet.size < HEADER_LENGTH + TAG_LENGTH) return null
        val headerData = packet.copyOfRange(0, HEADER_LENGTH)
        val metadata = parseHeader(headerData) ?: return null
        if (metadata.sessionId != sessionId ||
            metadata.generation != generation ||
            (metadata.type != SecureUdpPacketType.VIDEO_SLICE &&
                metadata.type != SecureUdpPacketType.FEC_SLICE &&
                metadata.type != SecureUdpPacketType.RUST_MEDIA_DATA) ||
            metadata.payloadLength > MAXIMUM_PAYLOAD_LENGTH ||
            packet.size != HEADER_LENGTH + metadata.payloadLength + TAG_LENGTH
        ) {
            return null
        }

        val nonce = makeNonce(baseNoncePrefix xor SERVER_DIRECTION_MASK, metadata.sequence)
        val plaintext = aesGcmDecrypt(
            headerAad = headerData,
            nonce = nonce,
            ciphertextWithTag = packet,
            offset = HEADER_LENGTH,
            length = metadata.payloadLength + TAG_LENGTH
        ) ?: return null

        if (!replayWindow.tryAccept(metadata.sequence)) return null
        return DecryptedUdpPacket(metadata, plaintext)
    }

    fun decryptClientPacket(packet: ByteArray): DecryptedUdpPacket? {
        if (packet.size < HEADER_LENGTH + TAG_LENGTH) return null
        val headerData = packet.copyOfRange(0, HEADER_LENGTH)
        val metadata = parseHeader(headerData) ?: return null
        if (metadata.sessionId != sessionId ||
            metadata.generation != generation ||
            (metadata.type != SecureUdpPacketType.HEARTBEAT &&
                metadata.type != SecureUdpPacketType.RUST_MEDIA_CONTROL) ||
            metadata.payloadLength > MAXIMUM_PAYLOAD_LENGTH ||
            packet.size != HEADER_LENGTH + metadata.payloadLength + TAG_LENGTH
        ) {
            return null
        }

        val nonce = makeNonce(baseNoncePrefix xor CLIENT_DIRECTION_MASK, metadata.sequence)
        val plaintext = aesGcmDecrypt(
            headerAad = headerData,
            nonce = nonce,
            ciphertextWithTag = packet,
            offset = HEADER_LENGTH,
            length = metadata.payloadLength + TAG_LENGTH
        ) ?: return null

        if (!replayWindow.tryAccept(metadata.sequence)) return null
        return DecryptedUdpPacket(metadata, plaintext)
    }

    fun encryptServerVideoFrame(
        frameId: Int,
        codecFlag: UByte,
        cursorId: UByte = 0u,
        frameData: ByteArray,
        sliceSize: Int = 1280
    ): List<ByteArray> {
        if (frameData.isEmpty()) return emptyList()
        val effectiveSlice = sliceSize.coerceIn(256, MAXIMUM_PAYLOAD_LENGTH)
        val totalSlices = (frameData.size + effectiveSlice - 1) / effectiveSlice
        if (totalSlices <= 0 || totalSlices > 4096) {
            throw InterDeskProtocolException.InvalidLength(frameData.size)
        }
        val packets = ArrayList<ByteArray>(totalSlices)
        var offset = 0
        for (idx in 0 until totalSlices) {
            val end = minOf(offset + effectiveSlice, frameData.size)
            val chunk = frameData.copyOfRange(offset, end)
            packets.add(
                encryptServerPacket(
                    type = SecureUdpPacketType.VIDEO_SLICE,
                    sequence = nextSendSequence(),
                    frameId = frameId,
                    totalSlices = totalSlices.toUShort(),
                    sliceIndex = idx.toUShort(),
                    codecFlag = codecFlag,
                    cursorId = cursorId,
                    payload = chunk
                )
            )
            offset = end
        }
        return packets
    }

    private fun encryptPacket(
        type: SecureUdpPacketType,
        noncePrefix: UInt,
        sequence: ULong,
        frameId: Int,
        totalSlices: UShort,
        sliceIndex: UShort,
        codecFlag: UByte,
        cursorId: UByte,
        payload: ByteArray
    ): ByteArray {
        if (payload.size > MAXIMUM_PAYLOAD_LENGTH || sequence == 0uL) {
            throw InterDeskProtocolException.InvalidLength(payload.size)
        }
        val headerWriter = BinaryDataWriter(HEADER_LENGTH)
        headerWriter.writeUIntLE(MAGIC)
        headerWriter.writeUByte(VERSION)
        headerWriter.writeUByte(type.rawValue)
        headerWriter.writeGuid(sessionId)
        headerWriter.writeIntLE(generation)
        headerWriter.writeULongLE(sequence)
        headerWriter.writeIntLE(frameId)
        headerWriter.writeUShortLE(totalSlices)
        headerWriter.writeUShortLE(sliceIndex)
        headerWriter.writeUByte(codecFlag)
        headerWriter.writeUByte(cursorId)
        headerWriter.writeUShortLE(payload.size.toUShort())
        val header = headerWriter.toByteArray()

        val nonce = makeNonce(noncePrefix, sequence)
        val ciphertextAndTag = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(TAG_LENGTH * 8, nonce))
            cipher.updateAAD(header)
            cipher.doFinal(payload)
        } catch (e: Exception) {
            throw InterDeskProtocolException.CryptographicFailure("AES-GCM 加密失败", e)
        }

        val packet = ByteArray(HEADER_LENGTH + ciphertextAndTag.size)
        System.arraycopy(header, 0, packet, 0, HEADER_LENGTH)
        System.arraycopy(ciphertextAndTag, 0, packet, HEADER_LENGTH, ciphertextAndTag.size)
        return packet
    }

    private fun aesGcmDecrypt(
        headerAad: ByteArray,
        nonce: ByteArray,
        ciphertextWithTag: ByteArray,
        offset: Int,
        length: Int
    ): ByteArray? = try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(TAG_LENGTH * 8, nonce))
        cipher.updateAAD(headerAad)
        cipher.doFinal(ciphertextWithTag, offset, length)
    } catch (_: Exception) {
        null
    }

    companion object {
        val MAGIC: UInt = 0x3155_4449u // "IDU1"
        const val VERSION: UByte = 1u
        const val HEADER_LENGTH: Int = 46
        const val TAG_LENGTH: Int = 16
        const val MAXIMUM_PAYLOAD_LENGTH: Int = 1300
        const val MAXIMUM_PACKET_LENGTH: Int = HEADER_LENGTH + MAXIMUM_PAYLOAD_LENGTH + TAG_LENGTH

        val CLIENT_DIRECTION_MASK: UInt = 0x434C_4E54u // "CLNT"
        val SERVER_DIRECTION_MASK: UInt = 0x5352_5652u // "SRVR"
        const val RUST_MEDIA_CAPABILITY_FLAG: UShort = 1u

        private fun makeNonce(prefix: UInt, sequence: ULong): ByteArray {
            val writer = BinaryDataWriter(12)
            writer.writeUIntLE(prefix)
            writer.writeULongLE(sequence)
            return writer.toByteArray()
        }

        fun parseHeader(header: ByteArray): SecureUdpPacketMetadata? {
            if (header.size != HEADER_LENGTH) return null
            val reader = BinaryDataReader(header)
            return try {
                val magic = reader.readUIntLE()
                if (magic != MAGIC) return null
                val ver = reader.readUByte()
                if (ver != VERSION) return null
                val type = SecureUdpPacketType.fromRaw(reader.readUByte()) ?: return null
                val sessionId = reader.readGuid()
                if (sessionId.isZero()) return null
                val generation = reader.readIntLE()
                if (generation <= 0) return null
                val sequence = reader.readULongLE()
                if (sequence == 0uL) return null
                val frameId = reader.readIntLE()
                val totalSlices = reader.readUShortLE()
                val sliceIndex = reader.readUShortLE()
                val codecFlag = reader.readUByte()
                val cursorId = reader.readUByte()
                val payloadLength = reader.readUShortLE().toInt()
                SecureUdpPacketMetadata(
                    type = type,
                    sessionId = sessionId,
                    generation = generation,
                    sequence = sequence,
                    frameId = frameId,
                    totalSlices = totalSlices,
                    sliceIndex = sliceIndex,
                    codecFlag = codecFlag,
                    cursorId = cursorId,
                    payloadLength = payloadLength
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class AssembledUdpVideoFrame(
    val frameId: Int,
    val codecFlag: UByte,
    val cursorId: UByte,
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AssembledUdpVideoFrame) return false
        return frameId == other.frameId &&
            codecFlag == other.codecFlag &&
            cursorId == other.cursorId &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = frameId
        result = 31 * result + codecFlag.hashCode()
        result = 31 * result + cursorId.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

data class UdpNackRequest(
    val frameId: Int,
    val slices: List<UShort>
)

/** 64-slot UDP video frame reassembler with 1D XOR parity FEC recovery (`Core/UdpVideoFec.cs`). */
class UdpVideoFrameAssembler {
    private class Slot {
        var frameId: Int = -1
        var totalSlices: Int = 0
        var codecFlag: UByte = 0u
        var cursorId: UByte = 0u
        var slices: Array<ByteArray?> = emptyArray()
        var receivedCount: Int = 0
        var nackSent: Boolean = false

        fun reset(frameId: Int, totalSlices: Int, codecFlag: UByte, cursorId: UByte) {
            this.frameId = frameId
            this.totalSlices = totalSlices
            this.codecFlag = codecFlag
            this.cursorId = cursorId
            this.slices = arrayOfNulls(totalSlices)
            this.receivedCount = 0
            this.nackSent = false
        }

        fun discard() {
            frameId = -1
            totalSlices = 0
            slices = emptyArray()
            receivedCount = 0
            nackSent = false
        }

        val isComplete: Boolean
            get() = totalSlices > 0 && receivedCount == totalSlices
    }

    private val slots = Array(64) { Slot() }
    private var maxFrameId: Int = -1
    private var lastDeliveredFrameId: Int = -1
    private val statsLock = Any()
    private var periodExpectedSlices: Int = 0
    private var periodReceivedSlices: Int = 0
    private var periodCompletedFrames: Int = 0
    private var periodDroppedFrames: Int = 0
    private var lastCompleteFrameSlices: Int = 1

    fun reset() {
        for (slot in slots) slot.discard()
        maxFrameId = -1
        lastDeliveredFrameId = -1
        synchronized(statsLock) {
            periodExpectedSlices = 0
            periodReceivedSlices = 0
            periodCompletedFrames = 0
            periodDroppedFrames = 0
            lastCompleteFrameSlices = 1
        }
    }

    /** Returns the estimated UDP slice loss percentage (`0.0..100.0`) since the previous drain call, then resets counters. */
    fun drainPacketLossPercent(): Double {
        val expected: Int
        val received: Int
        synchronized(statsLock) {
            expected = periodExpectedSlices
            received = periodReceivedSlices
            periodExpectedSlices = 0
            periodReceivedSlices = 0
        }
        val denom = maxOf(expected, received)
        if (denom <= 0) return 0.0
        val dropped = maxOf(0, denom - received)
        return (dropped.toDouble() / denom.toDouble() * 100.0).coerceIn(0.0, 100.0)
    }

    /** Returns the final unrecovered frame loss percentage (`0.0..100.0`) for Windows `VideoAdaptiveFeedback`. */
    fun drainFinalFrameLossPercent(): Double {
        val completed: Int
        val dropped: Int
        synchronized(statsLock) {
            completed = periodCompletedFrames
            dropped = periodDroppedFrames
            periodCompletedFrames = 0
            periodDroppedFrames = 0
        }
        val total = completed + dropped
        if (total <= 0) return 0.0
        return (dropped.toDouble() / total.toDouble() * 100.0).coerceIn(0.0, 100.0)
    }

    /** Scans incomplete frames that already have a newer frame (`maxFrameId > slot.frameId`) and returns missing slice indices. */
    fun collectMissingSlicesForNack(maxSlicesPerFrame: Int = 12): List<UdpNackRequest> {
        if (maxFrameId <= 0) return emptyList()
        val requests = ArrayList<UdpNackRequest>()
        val oldestEligible = maxOf(lastDeliveredFrameId + 1, maxFrameId - 16)
        for (slot in slots) {
            val fid = slot.frameId
            if (fid < oldestEligible ||
                fid >= maxFrameId ||
                slot.nackSent ||
                slot.totalSlices <= 1 ||
                slot.receivedCount <= 0 ||
                slot.receivedCount >= slot.totalSlices
            ) {
                continue
            }
            val missingCount = slot.totalSlices - slot.receivedCount
            if (missingCount > maxSlicesPerFrame) continue
            val missing = ArrayList<UShort>(missingCount)
            for (s in 0 until slot.totalSlices) {
                if (slot.slices[s] == null) {
                    missing.add(s.toUShort())
                }
            }
            if (missing.isNotEmpty()) {
                slot.nackSent = true
                requests.add(UdpNackRequest(frameId = fid, slices = missing))
            }
        }
        return requests
    }

    fun ingest(metadata: SecureUdpPacketMetadata, payload: ByteArray): AssembledUdpVideoFrame? {
        val frameId = metadata.frameId
        val totalSlices = metadata.totalSlices.toInt()
        if (frameId <= 0 || VideoCodecFlag.fromRaw(metadata.codecFlag) == null || totalSlices <= 0 || totalSlices > 4096) {
            return null
        }
        if (maxFrameId >= 0 && frameId < maxFrameId - 24) return null
        if (frameId <= lastDeliveredFrameId) return null

        val slot = slots[frameId % 64]
        if (slot.frameId != frameId) {
            if (slot.frameId >= 0 && slot.totalSlices > 0) {
                val lostExpected = slot.totalSlices
                val lostReceived = slot.receivedCount
                synchronized(statsLock) {
                    periodExpectedSlices += lostExpected
                    periodReceivedSlices += lostReceived
                    periodDroppedFrames += 1
                }
            }
            if (maxFrameId >= 0 && frameId > maxFrameId + 1) {
                val skippedFrames = frameId - maxFrameId - 1
                if (skippedFrames in 1..60) {
                    synchronized(statsLock) {
                        periodExpectedSlices += skippedFrames * maxOf(lastCompleteFrameSlices, 1)
                        periodDroppedFrames += skippedFrames
                    }
                }
            }
            if (frameId > maxFrameId) maxFrameId = frameId
            slot.reset(frameId, totalSlices, metadata.codecFlag, metadata.cursorId)
        }

        when (metadata.type) {
            SecureUdpPacketType.VIDEO_SLICE -> {
                val sliceIdx = metadata.sliceIndex.toInt()
                if (sliceIdx >= slot.totalSlices || payload.isEmpty()) return null
                if (slot.slices[sliceIdx] == null) {
                    slot.slices[sliceIdx] = payload
                    slot.receivedCount += 1
                }
            }

            SecureUdpPacketType.FEC_SLICE -> {
                if (payload.size < 8) return null
                val reader = BinaryDataReader(payload)
                val groupStart = reader.readUShortLE().toInt()
                val groupCount = reader.readUShortLE().toInt()
                val maxSliceLen = reader.readUShortLE().toInt()
                val lastSliceLen = reader.readUShortLE().toInt()
                if (groupCount <= 0 || maxSliceLen <= 0) return null
                val parityLen = payload.size - 8
                if (parityLen < maxSliceLen) return null
                val end = minOf(groupStart + groupCount, slot.totalSlices)
                if (groupStart >= end) return null

                var missingIndex = -1
                for (idx in groupStart until end) {
                    if (slot.slices[idx] == null) {
                        if (missingIndex >= 0) return null // > 1 missing in group
                        missingIndex = idx
                    }
                }
                if (missingIndex < 0) return null

                val recovered = payload.copyOfRange(8, 8 + maxSliceLen)
                for (idx in groupStart until end) {
                    if (idx == missingIndex) continue
                    val present = slot.slices[idx] ?: continue
                    val limit = minOf(recovered.size, present.size)
                    for (b in 0 until limit) {
                        recovered[b] = (recovered[b].toInt() xor present[b].toInt()).toByte()
                    }
                }
                val finalLength = if (missingIndex == slot.totalSlices - 1 && lastSliceLen > 0) {
                    minOf(lastSliceLen, recovered.size)
                } else {
                    recovered.size
                }
                slot.slices[missingIndex] = recovered.copyOf(finalLength)
                slot.receivedCount += 1
            }

            SecureUdpPacketType.HEARTBEAT,
            SecureUdpPacketType.RUST_MEDIA_DATA,
            SecureUdpPacketType.RUST_MEDIA_CONTROL -> return null
        }

        if (!slot.isComplete) return null

        if (frameId > maxFrameId) maxFrameId = frameId
        val staleThreshold = maxFrameId - 24
        for (other in slots) {
            if (other.frameId >= 0 && other.frameId < staleThreshold) {
                if (other.totalSlices > 0) {
                    val staleExpected = other.totalSlices
                    val staleReceived = other.receivedCount
                    synchronized(statsLock) {
                        periodExpectedSlices += staleExpected
                        periodReceivedSlices += staleReceived
                        periodDroppedFrames += 1
                    }
                }
                other.discard()
            }
        }

        val completedSlices = slot.totalSlices
        synchronized(statsLock) {
            periodExpectedSlices += completedSlices
            periodReceivedSlices += completedSlices
            periodCompletedFrames += 1
            lastCompleteFrameSlices = maxOf(completedSlices, 1)
        }

        var totalBytes = 0
        for (slice in slot.slices) {
            if (slice != null) totalBytes += slice.size
        }
        val assembled = ByteArray(totalBytes)
        var pos = 0
        for (slice in slot.slices) {
            if (slice != null) {
                System.arraycopy(slice, 0, assembled, pos, slice.size)
                pos += slice.size
            }
        }

        val result = AssembledUdpVideoFrame(
            frameId = frameId,
            codecFlag = slot.codecFlag,
            cursorId = slot.cursorId,
            data = assembled
        )
        slot.discard()
        lastDeliveredFrameId = frameId
        return result
    }
}
