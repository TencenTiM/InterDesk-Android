package com.interdesk.protocol

import java.util.UUID

enum class SecureChannelPurpose(
    val rawValue: UByte,
    val alpn: String,
    val arcDeckAlpn: String,
    val targetHost: String,
    val defaultPort: Int
) {
    CONTROL(1u, "intradesk-control/1", "arcdeck-control/1", "intradesk-control", 50002),
    VIDEO(2u, "intradesk-video/1", "arcdeck-video/1", "intradesk-video", 50001),
    FILE(3u, "intradesk-file/1", "arcdeck-file/1", "intradesk-file", 50003),
    CLIPBOARD(4u, "intradesk-clipboard/1", "arcdeck-clipboard/1", "intradesk-clipboard", 50004),
    AUDIO(5u, "intradesk-audio/1", "arcdeck-audio/1", "intradesk-audio", 50006);

    /** Dual-stack ordered ALPN list offered in TLS ClientHello (`arcdeck` preferred, `intradesk` fallback). */
    val supportedAlpns: Array<String>
        get() = arrayOf(arcDeckAlpn, alpn)

    companion object {
        fun fromRaw(raw: UByte): SecureChannelPurpose? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class PasswordSecurityState(val rawValue: UByte) {
    NOT_CONFIGURED(0u),
    PASSWORD_REQUIRED(1u),
    AUTHORIZATION_DISABLED(2u);

    companion object {
        fun fromRaw(raw: UByte): PasswordSecurityState? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class SecureControlHandshakeType(val rawValue: UByte) {
    SERVER_HELLO(1u),
    PASSWORD_AUTHENTICATE(2u),
    RECONNECT_AUTHENTICATE(3u),
    AUTHENTICATION_RESULT(4u)
}

enum class SecureAuthenticationFailure(val rawValue: UByte) {
    NONE(0u),
    PASSWORD_SETUP_REQUIRED(1u),
    PASSWORD_INVALID(2u),
    RECONNECT_INVALID(3u),
    TOO_MANY_ATTEMPTS(4u),
    PROTOCOL_ERROR(5u);

    companion object {
        fun fromRaw(raw: UByte): SecureAuthenticationFailure? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class SecureControlServerHello(
    val deviceId: String,
    val deviceName: String,
    val fingerprint: String,
    val securityState: PasswordSecurityState
) {
    val requiresPasswordAuthentication: Boolean
        get() = securityState != PasswordSecurityState.AUTHORIZATION_DISABLED
}

data class SecureSessionMaterial(
    val sessionId: UUID,
    val generation: Int,
    val expiresUtcTicks: Long,
    val reconnectTicket: String,
    val videoTickets: List<String>,
    val fileTickets: List<String>,
    val clipboardTickets: List<String>,
    val udpNoncePrefix: UInt,
    val udpKey: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SecureSessionMaterial) return false
        return sessionId == other.sessionId &&
            generation == other.generation &&
            expiresUtcTicks == other.expiresUtcTicks &&
            reconnectTicket == other.reconnectTicket &&
            videoTickets == other.videoTickets &&
            fileTickets == other.fileTickets &&
            clipboardTickets == other.clipboardTickets &&
            udpNoncePrefix == other.udpNoncePrefix &&
            udpKey.contentEquals(other.udpKey)
    }

    override fun hashCode(): Int {
        var result = sessionId.hashCode()
        result = 31 * result + generation
        result = 31 * result + expiresUtcTicks.hashCode()
        result = 31 * result + reconnectTicket.hashCode()
        result = 31 * result + videoTickets.hashCode()
        result = 31 * result + fileTickets.hashCode()
        result = 31 * result + clipboardTickets.hashCode()
        result = 31 * result + udpNoncePrefix.hashCode()
        result = 31 * result + udpKey.contentHashCode()
        return result
    }
}

data class SecureControlAuthenticationResult(
    val success: Boolean,
    val failure: SecureAuthenticationFailure = SecureAuthenticationFailure.NONE,
    val message: String = "",
    val supportsSystemAudio: Boolean = false,
    val supportsMiddleMouseButton: Boolean = false,
    val supportsFileDragInputBarrier: Boolean = false,
    val supportsNestedKeyboardForwarding: Boolean = false,
    val rustQuicPort: Int = 0,
    val rustQuicFingerprint: String = "",
    val material: SecureSessionMaterial? = null
) {
    val supportsRustQuic: Boolean
        get() = rustQuicPort > 0 && rustQuicFingerprint.length == 64
}

data class SecureChannelHandshakeResponse(
    val accepted: Boolean,
    val sessionId: UUID,
    val generation: Int,
    val message: String = ""
)

sealed class SecureControlClientHandshake {
    data class PasswordAuthenticate(val password: String) : SecureControlClientHandshake()
    data class ReconnectAuthenticate(
        val sessionId: UUID,
        val generation: Int,
        val reconnectTicket: String
    ) : SecureControlClientHandshake()
}

/** Implements `ISC1` (50002 control authentication) and `ICH1` (50001/50003/50004/50006 ticket handshake). */
object SecureControlProtocol {
    val CONTROL_MAGIC: UInt = 0x3143_5349u // "ISC1"
    val CHANNEL_MAGIC: UInt = 0x3148_4349u // "ICH1"
    val VERSION: UShort = 1u

    const val CLIENT_TICKET_REQUEST_COMMAND: UByte = 120u
    const val SERVER_TICKET_RESPONSE_COMMAND: UByte = 121u
    const val MAXIMUM_TICKET_COUNT_PER_PURPOSE: Int = 128

    const val SYSTEM_AUDIO_CAPABILITY_MARKER = "[cap:system-audio-v1]"
    const val MIDDLE_MOUSE_BUTTON_CAPABILITY_MARKER = "[cap:middle-mouse-v1]"
    const val FILE_DRAG_INPUT_BARRIER_CAPABILITY_MARKER = "[cap:file-drag-input-v2]"
    const val NESTED_KEYBOARD_FORWARDING_CAPABILITY_MARKER = "[cap:nested-keyboard-v1]"

    // MARK: - ISC1 Client Encoders

    fun encodePasswordAuthenticate(password: String): ByteArray {
        val writer = BinaryDataWriter()
        writer.writeUIntLE(CONTROL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(SecureControlHandshakeType.PASSWORD_AUTHENTICATE.rawValue)
        writer.writeLen32String(password, maxBytes = 1024)
        return writer.toByteArray()
    }

    fun encodeReconnectAuthenticate(
        sessionId: UUID,
        generation: Int,
        reconnectTicket: String
    ): ByteArray {
        val writer = BinaryDataWriter()
        writer.writeUIntLE(CONTROL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(SecureControlHandshakeType.RECONNECT_AUTHENTICATE.rawValue)
        writer.writeGuid(sessionId)
        writer.writeIntLE(generation)
        writer.writeLen32String(reconnectTicket, maxBytes = 1024)
        return writer.toByteArray()
    }

    fun encodeTicketRequest(
        requestId: Int,
        purpose: SecureChannelPurpose,
        count: Int
    ): ByteArray {
        if (purpose == SecureChannelPurpose.CONTROL || count <= 0 || count > MAXIMUM_TICKET_COUNT_PER_PURPOSE) {
            throw InterDeskProtocolException.InvalidPayload("子通道票据请求参数无效。")
        }
        val writer = BinaryDataWriter(10)
        writer.writeUByte(CLIENT_TICKET_REQUEST_COMMAND)
        writer.writeIntLE(requestId)
        writer.writeUByte(purpose.rawValue)
        writer.writeIntLE(count)
        return writer.toByteArray()
    }

    // MARK: - ISC1 Async Stream Readers

    suspend fun readServerHello(stream: AsyncByteReader): SecureControlServerHello {
        expectControlHeader(stream, SecureControlHandshakeType.SERVER_HELLO)
        val deviceId = stream.readLen32String(maxBytes = 256)
        val deviceName = stream.readLen32String(maxBytes = 512)
        val fingerprint = stream.readLen32String(maxBytes = 256)
        val rawState = stream.readUByte()
        val state = PasswordSecurityState.fromRaw(rawState)
            ?: throw InterDeskProtocolException.InvalidPayload("远端密码安全状态无效：$rawState")
        return SecureControlServerHello(
            deviceId = deviceId,
            deviceName = deviceName,
            fingerprint = fingerprint,
            securityState = state
        )
    }

    suspend fun readAuthenticationResult(stream: AsyncByteReader): SecureControlAuthenticationResult {
        expectControlHeader(stream, SecureControlHandshakeType.AUTHENTICATION_RESULT)
        val success = stream.readBool()
        val rawFailure = stream.readUByte()
        val failure = SecureAuthenticationFailure.fromRaw(rawFailure)
            ?: throw InterDeskProtocolException.InvalidPayload("认证失败码无效：$rawFailure")
        val rawMessage = stream.readLen32String(maxBytes = 4096)

        val material = if (success) {
            if (failure != SecureAuthenticationFailure.NONE) {
                throw InterDeskProtocolException.InvalidPayload("认证成功却包含非零失败码。")
            }
            readSessionMaterial(stream)
        } else {
            null
        }

        val quicParsed = RustQuicChannelProtocol.parseAndStripCapabilityMarker(rawMessage)
        val cleanedMessage = quicParsed.cleanedMessage
            .replace(SYSTEM_AUDIO_CAPABILITY_MARKER, "")
            .replace(MIDDLE_MOUSE_BUTTON_CAPABILITY_MARKER, "")
            .replace(FILE_DRAG_INPUT_BARRIER_CAPABILITY_MARKER, "")
            .replace(NESTED_KEYBOARD_FORWARDING_CAPABILITY_MARKER, "")
            .trim()

        return SecureControlAuthenticationResult(
            success = success,
            failure = failure,
            message = cleanedMessage,
            supportsSystemAudio = success && rawMessage.contains(SYSTEM_AUDIO_CAPABILITY_MARKER),
            supportsMiddleMouseButton = success && rawMessage.contains(MIDDLE_MOUSE_BUTTON_CAPABILITY_MARKER),
            supportsFileDragInputBarrier = success && rawMessage.contains(FILE_DRAG_INPUT_BARRIER_CAPABILITY_MARKER),
            supportsNestedKeyboardForwarding = success && rawMessage.contains(NESTED_KEYBOARD_FORWARDING_CAPABILITY_MARKER),
            rustQuicPort = if (success) quicParsed.port else 0,
            rustQuicFingerprint = if (success) quicParsed.fingerprint else "",
            material = material
        )
    }

    // MARK: - ICH1 Subchannel Handshake

    fun encodeChannelHandshakeRequest(
        purpose: SecureChannelPurpose,
        ticket: String
    ): ByteArray {
        if (ticket.trim().isEmpty()) {
            throw InterDeskProtocolException.InvalidPayload("安全通道票据不能为空。")
        }
        val writer = BinaryDataWriter()
        writer.writeUIntLE(CHANNEL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(purpose.rawValue)
        writer.writeLen32String(ticket, maxBytes = 256)
        return writer.toByteArray()
    }

    suspend fun readChannelHandshakeResponse(stream: AsyncByteReader): SecureChannelHandshakeResponse {
        val magic = stream.readUIntLE()
        if (magic != CHANNEL_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val ver = stream.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        val accepted = stream.readBool()
        val sessionId = stream.readGuid()
        val generation = stream.readIntLE()
        val message = stream.readLen32String(maxBytes = 4096)
        if (accepted && (sessionId.isZero() || generation <= 0)) {
            throw InterDeskProtocolException.InvalidPayload("安全附属通道会话信息无效。")
        }
        return SecureChannelHandshakeResponse(
            accepted = accepted,
            sessionId = sessionId,
            generation = generation,
            message = message
        )
    }

    // MARK: - ISC1 / ICH1 Server (Host) Codecs

    fun encodeServerHello(hello: SecureControlServerHello): ByteArray {
        val writer = BinaryDataWriter(128)
        writer.writeUIntLE(CONTROL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(SecureControlHandshakeType.SERVER_HELLO.rawValue)
        writer.writeLen32String(hello.deviceId, maxBytes = 256)
        writer.writeLen32String(hello.deviceName, maxBytes = 512)
        writer.writeLen32String(hello.fingerprint, maxBytes = 256)
        writer.writeUByte(hello.securityState.rawValue)
        return writer.toByteArray()
    }

    suspend fun readClientHandshake(stream: AsyncByteReader): SecureControlClientHandshake {
        val magic = stream.readUIntLE()
        if (magic != CONTROL_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val ver = stream.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        return when (val rawType = stream.readUByte()) {
            SecureControlHandshakeType.PASSWORD_AUTHENTICATE.rawValue -> {
                SecureControlClientHandshake.PasswordAuthenticate(stream.readLen32String(maxBytes = 1024))
            }
            SecureControlHandshakeType.RECONNECT_AUTHENTICATE.rawValue -> {
                val sessionId = stream.readGuid()
                val generation = stream.readIntLE()
                val ticket = stream.readLen32String(maxBytes = 1024)
                if (sessionId.isZero() || generation <= 0 || ticket.isEmpty()) {
                    throw InterDeskProtocolException.InvalidPayload("安全重连请求无效。")
                }
                SecureControlClientHandshake.ReconnectAuthenticate(sessionId, generation, ticket)
            }
            else -> throw InterDeskProtocolException.InvalidPayload("客户端控制握手类型无效：$rawType")
        }
    }

    fun encodeAuthenticationResult(result: SecureControlAuthenticationResult): ByteArray {
        val writer = BinaryDataWriter(256)
        writer.writeUIntLE(CONTROL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeUByte(SecureControlHandshakeType.AUTHENTICATION_RESULT.rawValue)
        writer.writeBool(result.success)
        writer.writeUByte(result.failure.rawValue)

        var msg = result.message
        if (result.success) {
            if (result.supportsSystemAudio) msg += " $SYSTEM_AUDIO_CAPABILITY_MARKER"
            if (result.supportsMiddleMouseButton) msg += " $MIDDLE_MOUSE_BUTTON_CAPABILITY_MARKER"
            if (result.supportsFileDragInputBarrier) msg += " $FILE_DRAG_INPUT_BARRIER_CAPABILITY_MARKER"
            if (result.supportsNestedKeyboardForwarding) msg += " $NESTED_KEYBOARD_FORWARDING_CAPABILITY_MARKER"
            val quicMarker = RustQuicChannelProtocol.buildCapabilityMarker(
                port = result.rustQuicPort,
                fingerprintSha256 = result.rustQuicFingerprint
            )
            if (quicMarker.isNotEmpty()) msg += " $quicMarker"
        }
        writer.writeLen32String(msg, maxBytes = 4096)

        if (result.success) {
            val material = result.material
            if (material == null || material.sessionId.isZero() || material.generation <= 0 || material.udpKey.size != 32) {
                throw InterDeskProtocolException.InvalidPayload("认证成功结果缺少有效的会话材料。")
            }
            writer.writeGuid(material.sessionId)
            writer.writeIntLE(material.generation)
            writer.writeLongLE(material.expiresUtcTicks)
            writer.writeLen32String(material.reconnectTicket, maxBytes = 1024)
            writeTicketArray(material.videoTickets, writer)
            writeTicketArray(material.fileTickets, writer)
            writeTicketArray(material.clipboardTickets, writer)
            writer.writeUIntLE(material.udpNoncePrefix)
            writer.writeIntLE(material.udpKey.size)
            writer.writeBytes(material.udpKey)
        }
        return writer.toByteArray()
    }

    fun encodeTicketResponse(
        requestId: Int,
        purpose: SecureChannelPurpose,
        tickets: List<String>
    ): ByteArray {
        if (tickets.size > MAXIMUM_TICKET_COUNT_PER_PURPOSE) {
            throw InterDeskProtocolException.InvalidLength(tickets.size)
        }
        val writer = BinaryDataWriter(32 + tickets.size * 48)
        writer.writeUByte(SERVER_TICKET_RESPONSE_COMMAND)
        writer.writeIntLE(requestId)
        writer.writeUByte(purpose.rawValue)
        writeTicketArray(tickets, writer)
        return writer.toByteArray()
    }

    suspend fun readChannelHandshakeRequest(stream: AsyncByteReader): Pair<SecureChannelPurpose, String> {
        val magic = stream.readUIntLE()
        if (magic != CHANNEL_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val ver = stream.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        val rawPurpose = stream.readUByte()
        val purpose = SecureChannelPurpose.fromRaw(rawPurpose)
            ?: throw InterDeskProtocolException.InvalidPayload("安全子通道用途无效：$rawPurpose")
        val ticket = stream.readLen32String(maxBytes = 256)
        return purpose to ticket
    }

    fun encodeChannelHandshakeResponse(response: SecureChannelHandshakeResponse): ByteArray {
        val writer = BinaryDataWriter(64)
        writer.writeUIntLE(CHANNEL_MAGIC)
        writer.writeUShortLE(VERSION)
        writer.writeBool(response.accepted)
        writer.writeGuid(response.sessionId)
        writer.writeIntLE(response.generation)
        writer.writeLen32String(response.message, maxBytes = 4096)
        return writer.toByteArray()
    }

    private fun writeTicketArray(tickets: List<String>, writer: BinaryDataWriter) {
        if (tickets.size > MAXIMUM_TICKET_COUNT_PER_PURPOSE) {
            throw InterDeskProtocolException.InvalidLength(tickets.size)
        }
        writer.writeIntLE(tickets.size)
        for (ticket in tickets) {
            writer.writeLen32String(ticket, maxBytes = 1024)
        }
    }

    private suspend fun expectControlHeader(
        stream: AsyncByteReader,
        expectedType: SecureControlHandshakeType
    ) {
        val magic = stream.readUIntLE()
        if (magic != CONTROL_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val ver = stream.readUShortLE()
        if (ver != VERSION) throw InterDeskProtocolException.UnsupportedVersion(ver.toInt())
        val rawType = stream.readUByte()
        if (rawType != expectedType.rawValue) {
            throw InterDeskProtocolException.InvalidPayload(
                "控制握手消息类型不匹配：期望 ${expectedType.rawValue}，实际 $rawType"
            )
        }
    }

    private suspend fun readSessionMaterial(stream: AsyncByteReader): SecureSessionMaterial {
        val sessionId = stream.readGuid()
        val generation = stream.readIntLE()
        val expiresUtcTicks = stream.readLongLE()
        val reconnectTicket = stream.readLen32String(maxBytes = 1024)
        val videoTickets = readTicketArray(stream)
        val fileTickets = readTicketArray(stream)
        val clipboardTickets = readTicketArray(stream)
        val udpNoncePrefix = stream.readUIntLE()
        val udpKeyLength = stream.readIntLE()
        if (sessionId.isZero() ||
            generation <= 0 ||
            expiresUtcTicks <= DotNetTime.UNIX_EPOCH_TICKS ||
            reconnectTicket.isEmpty() ||
            udpKeyLength != 32
        ) {
            throw InterDeskProtocolException.InvalidPayload("安全会话材料无效。")
        }
        val udpKey = stream.readExactly(32)
        return SecureSessionMaterial(
            sessionId = sessionId,
            generation = generation,
            expiresUtcTicks = expiresUtcTicks,
            reconnectTicket = reconnectTicket,
            videoTickets = videoTickets,
            fileTickets = fileTickets,
            clipboardTickets = clipboardTickets,
            udpNoncePrefix = udpNoncePrefix,
            udpKey = udpKey
        )
    }

    private suspend fun readTicketArray(stream: AsyncByteReader): List<String> {
        val count = stream.readIntLE()
        if (count < 0 || count > MAXIMUM_TICKET_COUNT_PER_PURPOSE) {
            throw InterDeskProtocolException.InvalidLength(count)
        }
        val tickets = ArrayList<String>(count)
        repeat(count) {
            val ticket = stream.readLen32String(maxBytes = 1024)
            if (ticket.isEmpty()) {
                throw InterDeskProtocolException.InvalidPayload("票据不能为空。")
            }
            tickets.add(ticket)
        }
        return tickets
    }
}
