package com.interdesk.protocol

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPrivateKeySpec
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

// MARK: - Self-Signed ECDSA P-256 X.509 Device Identity Certificate

data class GeneratedDeviceIdentityCertificate(
    val deviceId: String,
    val privateKeyRaw: ByteArray,
    val certificateDer: ByteArray,
    val fingerprint: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is GeneratedDeviceIdentityCertificate) return false
        return deviceId == other.deviceId &&
            privateKeyRaw.contentEquals(other.privateKeyRaw) &&
            certificateDer.contentEquals(other.certificateDer) &&
            fingerprint == other.fingerprint
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + privateKeyRaw.contentHashCode()
        result = 31 * result + certificateDer.contentHashCode()
        result = 31 * result + fingerprint.hashCode()
        return result
    }
}

/**
 * Pure-JVM/Android ASN.1 DER X.509 v3 generator for controller identity certificates.
 * Embeds OID `1.3.6.1.4.1.57264.1.1` (UTF8String DeviceId) & KeyUsage(digitalSignature),
 * 100% compatible with Windows `IntraDesk.Internet.InternetIdentity.TryReadDeviceIdentity`.
 */
object DeviceIdentityCertificateGenerator {
    private val secureRandom = SecureRandom()
    private val utcTimeFmt = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC)
    private val genTimeFmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'").withZone(ZoneOffset.UTC)

    internal val secp256r1Params: ECParameterSpec by lazy {
        val params = AlgorithmParameters.getInstance("EC")
        params.init(ECGenParameterSpec("secp256r1"))
        params.getParameterSpec(ECParameterSpec::class.java)
    }

    fun generate(
        deviceId: String,
        commonName: String? = null
    ): GeneratedDeviceIdentityCertificate {
        if (!DeviceCertificateInspector.isValidDeviceId(deviceId)) {
            throw InterDeskProtocolException.CertificateInvalid("DeviceId 格式无效：$deviceId")
        }
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        val kp = kpg.generateKeyPair()
        val priv = kp.private as ECPrivateKey
        val pub = kp.public as ECPublicKey

        val certDer = buildCertificateDer(
            deviceId = deviceId,
            commonName = commonName ?: "ArcDeck-Android-${deviceId.take(8)}",
            privateKey = priv,
            publicKey = pub
        )
        val fp = DeviceCertificateInspector.sha256Fingerprint(certDer)
        return GeneratedDeviceIdentityCertificate(
            deviceId = deviceId,
            privateKeyRaw = bigIntegerToFixedUnsigned(priv.s, 32),
            certificateDer = certDer,
            fingerprint = fp
        )
    }

    fun buildCertificateDer(
        deviceId: String,
        commonName: String,
        privateKey: ECPrivateKey,
        publicKey: ECPublicKey
    ): ByteArray {
        // Serial number: 16 random bytes forced positive
        val serialBytes = ByteArray(16)
        secureRandom.nextBytes(serialBytes)
        serialBytes[0] = ((serialBytes[0].toInt() and 0x7F) or 0x01).toByte()
        val serial = derInteger(serialBytes)

        // Signature algorithm: ecdsa-with-SHA256 (1.2.840.10045.4.3.2)
        val sigAlgId = derSequence(listOf(derOid(longArrayOf(1, 2, 840, 10045, 4, 3, 2))))

        // Subject & Issuer: CN=<commonName>
        val cnAttr = derSequence(listOf(derOid(longArrayOf(2, 5, 4, 3)), derUtf8String(commonName)))
        val name = derSequence(listOf(derSet(listOf(cnAttr))))

        // Validity: now - 1 day .. now + 10 years
        val now = Instant.now()
        val notBefore = now.minusSeconds(86_400L)
        val notAfter = now.plusSeconds(86_400L * 3650L)
        val validity = derSequence(listOf(derCertificateTime(notBefore), derCertificateTime(notAfter)))

        // SubjectPublicKeyInfo: id-ecPublicKey (1.2.840.10045.2.1) + prime256v1 (1.2.840.10045.3.1.7)
        val pubKeyAlg = derSequence(
            listOf(
                derOid(longArrayOf(1, 2, 840, 10045, 2, 1)),
                derOid(longArrayOf(1, 2, 840, 10045, 3, 1, 7))
            )
        )
        val xBytes = bigIntegerToFixedUnsigned(publicKey.w.affineX, 32)
        val yBytes = bigIntegerToFixedUnsigned(publicKey.w.affineY, 32)
        val uncompressedPubKey = ByteArray(65).apply {
            this[0] = 0x04
            System.arraycopy(xBytes, 0, this, 1, 32)
            System.arraycopy(yBytes, 0, this, 33, 32)
        }
        val spki = derSequence(listOf(pubKeyAlg, derBitString(uncompressedPubKey)))

        // Extension 1: BasicConstraints (2.5.29.19, critical = true, cA = false)
        val basicConstraintsExt = derSequence(
            listOf(
                derOid(longArrayOf(2, 5, 29, 19)),
                derBoolean(true),
                derOctetString(derSequence(emptyList()))
            )
        )

        // Extension 2: KeyUsage (2.5.29.15, critical = true, digitalSignature bit 0 = 0x80 with 7 unused bits)
        val keyUsageBitString = derTlv(0x03, byteArrayOf(0x07, 0x80.toByte()))
        val keyUsageExt = derSequence(
            listOf(
                derOid(longArrayOf(2, 5, 29, 15)),
                derBoolean(true),
                derOctetString(keyUsageBitString)
            )
        )

        // Extension 3: ExtendedKeyUsage (2.5.29.37, non-critical, id-kp-serverAuth)
        val ekuExt = derSequence(
            listOf(
                derOid(longArrayOf(2, 5, 29, 37)),
                derOctetString(derSequence(listOf(derOid(longArrayOf(1, 3, 6, 1, 5, 5, 7, 3, 1)))))
            )
        )

        // Extension 4: SubjectAlternativeName (2.5.29.17, dNSName [2] "arcdeck-<deviceId>.local")
        val sanDnsName = derTlv(0x82, "arcdeck-$deviceId.local".toByteArray(StandardCharsets.UTF_8))
        val sanExt = derSequence(
            listOf(
                derOid(longArrayOf(2, 5, 29, 17)),
                derOctetString(derSequence(listOf(sanDnsName)))
            )
        )

        // Extension 5: IntraDesk DeviceId OID (1.3.6.1.4.1.57264.1.1) -> OCTET STRING wrapping DER UTF8String(deviceId)
        val deviceIdExt = derSequence(
            listOf(
                derOid(longArrayOf(1, 3, 6, 1, 4, 1, 57264, 1, 1)),
                derOctetString(derUtf8String(deviceId))
            )
        )

        val extensions = derContextExplicit(
            tagNumber = 3,
            content = derSequence(listOf(basicConstraintsExt, keyUsageExt, ekuExt, sanExt, deviceIdExt))
        )

        val version = derContextExplicit(tagNumber = 0, content = derInteger(byteArrayOf(0x02))) // v3
        val tbs = derSequence(listOf(version, serial, sigAlgId, name, validity, name, spki, extensions))

        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey, secureRandom)
        signer.update(tbs)
        val signatureDer = signer.sign()
        return derSequence(listOf(tbs, sigAlgId, derBitString(signatureDer)))
    }

    internal fun privateKeyFromRaw(privateKeyRaw: ByteArray): ECPrivateKey {
        if (privateKeyRaw.size != 32) {
            throw InterDeskProtocolException.CryptographicFailure("ECDSA P-256 私钥长度必须为 32 字节。")
        }
        val spec = ECPrivateKeySpec(BigInteger(1, privateKeyRaw), secp256r1Params)
        return KeyFactory.getInstance("EC").generatePrivate(spec) as ECPrivateKey
    }

    internal fun bigIntegerToFixedUnsigned(value: BigInteger, size: Int): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(size)
        if (raw.size == size) {
            System.arraycopy(raw, 0, out, 0, size)
        } else if (raw.size > size) {
            // Strip leading 0x00 sign byte(s)
            val srcPos = raw.size - size
            System.arraycopy(raw, srcPos, out, 0, size)
        } else {
            System.arraycopy(raw, 0, out, size - raw.size, raw.size)
        }
        return out
    }

    /** Converts ASN.1 DER ECDSA signature `SEQUENCE { INTEGER r, INTEGER s }` to 64-byte IEEE P1363 `(r || s)`. */
    internal fun derSignatureToP1363(der: ByteArray, componentSize: Int = 32): ByteArray {
        val seq = DerNode.parse(der, 0)
        if (seq.tag != 0x30) {
            throw InterDeskProtocolException.CryptographicFailure("ECDSA DER 签名外层不是 SEQUENCE。")
        }
        val children = seq.children()
        if (children.size != 2 || children[0].tag != 0x02 || children[1].tag != 0x02) {
            throw InterDeskProtocolException.CryptographicFailure("ECDSA DER 签名格式无效。")
        }
        val r = bigIntegerToFixedUnsigned(BigInteger(1, children[0].valueBytes), componentSize)
        val s = bigIntegerToFixedUnsigned(BigInteger(1, children[1].valueBytes), componentSize)
        return r + s
    }

    /** Converts 64-byte IEEE P1363 `(r || s)` ECDSA signature to ASN.1 DER `SEQUENCE { INTEGER r, INTEGER s }`. */
    fun p1363SignatureToDer(p1363: ByteArray): ByteArray {
        if (p1363.size != 64) {
            throw InterDeskProtocolException.CryptographicFailure("IEEE P1363 P-256 签名必须为 64 字节。")
        }
        val r = derInteger(p1363.copyOfRange(0, 32))
        val s = derInteger(p1363.copyOfRange(32, 64))
        return derSequence(listOf(r, s))
    }

    // MARK: - Minimal ASN.1 DER Primitives

    internal fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 6)
        out.write(tag and 0xFF)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    internal fun derSequence(items: List<ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        for (item in items) body.write(item)
        return derTlv(0x30, body.toByteArray())
    }

    private fun derSet(items: List<ByteArray>): ByteArray {
        val body = ByteArrayOutputStream()
        for (item in items) body.write(item)
        return derTlv(0x31, body.toByteArray())
    }

    private fun derContextExplicit(tagNumber: Int, content: ByteArray): ByteArray =
        derTlv(0xA0 or tagNumber, content)

    private fun derBoolean(value: Boolean): ByteArray =
        derTlv(0x01, byteArrayOf(if (value) 0xFF.toByte() else 0x00))

    internal fun derInteger(rawPositive: ByteArray): ByteArray {
        var start = 0
        while (start < rawPositive.size - 1 &&
            rawPositive[start] == 0.toByte() &&
            (rawPositive[start + 1].toInt() and 0x80) == 0
        ) {
            start++
        }
        val trimmed = rawPositive.copyOfRange(start, rawPositive.size)
        val content = if (trimmed.isNotEmpty() && (trimmed[0].toInt() and 0x80) != 0) {
            byteArrayOf(0x00) + trimmed
        } else if (trimmed.isEmpty()) {
            byteArrayOf(0x00)
        } else {
            trimmed
        }
        return derTlv(0x02, content)
    }

    private fun derBitString(raw: ByteArray): ByteArray {
        val content = ByteArray(1 + raw.size)
        content[0] = 0x00 // 0 unused bits
        System.arraycopy(raw, 0, content, 1, raw.size)
        return derTlv(0x03, content)
    }

    private fun derOctetString(raw: ByteArray): ByteArray = derTlv(0x04, raw)

    private fun derUtf8String(value: String): ByteArray =
        derTlv(0x0C, value.toByteArray(StandardCharsets.UTF_8))

    private fun derOid(arcs: LongArray): ByteArray {
        if (arcs.size < 2) return derTlv(0x06, ByteArray(0))
        val body = ByteArrayOutputStream()
        body.write(((arcs[0] * 40L) + arcs[1]).toInt())
        for (i in 2 until arcs.size) {
            var v = arcs[i]
            val encoded = ArrayList<Int>(4)
            encoded.add((v and 0x7FL).toInt())
            v = v ushr 7
            while (v > 0L) {
                encoded.add(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
            for (j in encoded.size - 1 downTo 0) {
                body.write(encoded[j])
            }
        }
        return derTlv(0x06, body.toByteArray())
    }

    private fun derCertificateTime(instant: Instant): ByteArray {
        val year = ZonedDateTime.ofInstant(instant, ZoneOffset.UTC).year
        return if (year in 1950..2049) {
            derTlv(0x17, utcTimeFmt.format(instant).toByteArray(StandardCharsets.US_ASCII))
        } else {
            derTlv(0x18, genTimeFmt.format(instant).toByteArray(StandardCharsets.US_ASCII))
        }
    }
}

// MARK: - Internet Registry Protocol (`ITN1` on TCP 39720)

enum class InternetMessageType(val rawValue: UByte) {
    SERVER_CHALLENGE(1u),
    REGISTER_DEVICE(2u),
    AUTHENTICATE_DEVICE(3u),
    AUTHENTICATION_RESULT(4u),
    HEARTBEAT(5u),
    HEARTBEAT_ACK(6u),
    RELAY_REQUEST(7u),
    RELAY_OFFER(8u),
    RELAY_LEASE_RESULT(9u),
    ERROR(10u),
    DEVICE_DIRECTORY_REQUEST(11u),
    DEVICE_DIRECTORY_RESULT(12u),
    CLIENT_CAPABILITIES(13u),
    CLIENT_CAPABILITIES_ACK(14u),
    RELAY_ENDPOINT_REPORT(15u),
    RELAY_ENDPOINT_REPORT_ACK(16u),
    P2P_RENDEZVOUS_REQUEST(17u),
    P2P_RENDEZVOUS_OFFER(18u),
    P2P_RENDEZVOUS_RESULT(19u),
    P2P_BUSINESS_RENDEZVOUS_REQUEST(20u),
    P2P_BUSINESS_RENDEZVOUS_OFFER(21u),
    P2P_BUSINESS_RENDEZVOUS_RESULT(22u),
    DEVICE_METADATA(23u),
    DEVICE_METADATA_ACK(24u),
    DEVICE_WALLPAPER_UPDATE(25u),
    DEVICE_WALLPAPER_UPDATE_ACK(26u),
    DEVICE_WALLPAPER_REQUEST(27u),
    DEVICE_WALLPAPER_RESULT(28u);

    companion object {
        fun fromRaw(raw: UByte): InternetMessageType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class InternetFrame(
    val messageType: InternetMessageType,
    val requestId: UUID,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InternetFrame) return false
        return messageType == other.messageType &&
            requestId == other.requestId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = messageType.hashCode()
        result = 31 * result + requestId.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

data class InternetAuthResult(
    val success: Boolean,
    val registered: Boolean,
    val message: String,
    val publicId: String
) {
    val supportsDeviceDirectory: Boolean get() = message.contains("[cap:device-directory-v1]")
    val supportsDeviceMetadata: Boolean get() = message.contains("[cap:device-metadata-v1]")
    val supportsDeviceWallpaper: Boolean get() = message.contains("[cap:device-wallpaper-v1]")
    val supportsP2pVideoInput: Boolean get() = message.contains("[cap:p2p-video-input-v1]")
    val supportsRelayAddressFamily: Boolean get() = message.contains("[cap:relay-address-family-v1]")
    val supportsRelayEndpointReport: Boolean get() = message.contains("[cap:relay-endpoint-report-v1]")
}

data class RelayEndpointMetadata(
    val observedLocalAddress: String,
    val observedPeerAddress: String
)

enum class RelayPurpose(val rawValue: UByte) {
    CONTROL(1u),
    VIDEO_TCP(2u),
    FILE(3u),
    CLIPBOARD(4u),
    VIDEO_UDP(5u),
    AUDIO_TCP(6u);

    companion object {
        fun fromRaw(raw: UByte): RelayPurpose? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class RelayRole(val rawValue: UByte) {
    CONTROLLER(1u),
    AGENT(2u);

    companion object {
        fun fromRaw(raw: UByte): RelayRole? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class RelayAddressFamily(val rawValue: UByte) {
    UNSPECIFIED(0u),
    IPV4(1u),
    IPV6(2u);

    companion object {
        fun fromRaw(raw: UByte): RelayAddressFamily? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class P2pRendezvousOfferMessage(
    val leaseIdRaw: ByteArray,
    val agentToken: ByteArray,
    val rendezvousSecret: ByteArray,
    val expiresUtcTicks: Long,
    val addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is P2pRendezvousOfferMessage) return false
        return leaseIdRaw.contentEquals(other.leaseIdRaw) &&
            agentToken.contentEquals(other.agentToken) &&
            rendezvousSecret.contentEquals(other.rendezvousSecret) &&
            expiresUtcTicks == other.expiresUtcTicks &&
            addressFamily == other.addressFamily
    }

    override fun hashCode(): Int {
        var result = leaseIdRaw.contentHashCode()
        result = 31 * result + agentToken.contentHashCode()
        result = 31 * result + rendezvousSecret.contentHashCode()
        result = 31 * result + expiresUtcTicks.hashCode()
        result = 31 * result + addressFamily.hashCode()
        return result
    }
}

data class P2pRendezvousResult(
    val success: Boolean,
    val rendezvousHost: String,
    val rendezvousPort: Int,
    val leaseIdRaw: ByteArray,
    val controllerToken: ByteArray,
    val rendezvousSecret: ByteArray,
    val expiresUtcTicks: Long,
    val message: String,
    val targetDeviceId: String = "",
    val addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is P2pRendezvousResult) return false
        return success == other.success &&
            rendezvousHost == other.rendezvousHost &&
            rendezvousPort == other.rendezvousPort &&
            leaseIdRaw.contentEquals(other.leaseIdRaw) &&
            controllerToken.contentEquals(other.controllerToken) &&
            rendezvousSecret.contentEquals(other.rendezvousSecret) &&
            expiresUtcTicks == other.expiresUtcTicks &&
            message == other.message &&
            targetDeviceId == other.targetDeviceId &&
            addressFamily == other.addressFamily
    }

    override fun hashCode(): Int = leaseIdRaw.contentHashCode()
}

enum class P2pPacketType(val rawValue: UByte) {
    ATTACH(1u),
    ATTACH_ACK(2u),
    PATH_CHALLENGE(3u),
    PATH_RESPONSE(4u),
    CLOSE(5u),
    VIDEO_DATA(6u),
    PROBE(7u),
    PROBE_ACK(8u),
    SECURE_CONTROL_V1(9u),
    SECURE_CLIPBOARD_SNAPSHOT_V1(10u),
    SECURE_FILE_STREAM_V1(11u);

    companion object {
        fun fromRaw(raw: UByte): P2pPacketType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class P2pEndpointAddress(
    val isIPv6: Boolean,
    val addressBytes: ByteArray,
    val port: UShort
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is P2pEndpointAddress) return false
        return isIPv6 == other.isIPv6 && addressBytes.contentEquals(other.addressBytes) && port == other.port
    }

    override fun hashCode(): Int {
        var result = isIPv6.hashCode()
        result = 31 * result + addressBytes.contentHashCode()
        result = 31 * result + port.hashCode()
        return result
    }
}

data class P2pCandidatePayload(
    val observedEndpoint: P2pEndpointAddress,
    val peerEndpoint: P2pEndpointAddress?
)

data class P2pParsedPacket(
    val packetType: P2pPacketType,
    val leaseIdRaw: ByteArray,
    val role: RelayRole,
    val sequence: ULong,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is P2pParsedPacket) return false
        return packetType == other.packetType &&
            leaseIdRaw.contentEquals(other.leaseIdRaw) &&
            role == other.role &&
            sequence == other.sequence &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = packetType.hashCode()
        result = 31 * result + leaseIdRaw.contentHashCode()
        result = 31 * result + role.hashCode()
        result = 31 * result + sequence.hashCode()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

data class DeviceWallpaperResult(
    val publicId: String,
    val hasWallpaper: Boolean,
    val notModified: Boolean,
    val wallpaperHash: String,
    val imageData: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceWallpaperResult) return false
        return publicId == other.publicId &&
            hasWallpaper == other.hasWallpaper &&
            notModified == other.notModified &&
            wallpaperHash == other.wallpaperHash &&
            imageData.contentEquals(other.imageData)
    }

    override fun hashCode(): Int = wallpaperHash.hashCode() * 31 + imageData.contentHashCode()
}

data class DeviceWallpaperUpdatePayload(
    val wallpaperHash: String,
    val imageData: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceWallpaperUpdatePayload) return false
        return wallpaperHash == other.wallpaperHash && imageData.contentEquals(other.imageData)
    }

    override fun hashCode(): Int = wallpaperHash.hashCode() * 31 + imageData.contentHashCode()
}

data class InternetDirectoryEntry(
    val publicId: String,
    val deviceName: String,
    val discoveryKey: String,
    val lastSeenUtcTicks: Long,
    val osVersionTag: String = ""
)

data class RelayLeaseResult(
    val success: Boolean,
    val relayHost: String,
    val relayPort: Int,
    val leaseIdRaw: ByteArray,
    val controllerToken: ByteArray,
    val expiresUtcTicks: Long,
    val message: String,
    val targetDeviceId: String = "",
    val addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RelayLeaseResult) return false
        return success == other.success &&
            relayHost == other.relayHost &&
            relayPort == other.relayPort &&
            leaseIdRaw.contentEquals(other.leaseIdRaw) &&
            controllerToken.contentEquals(other.controllerToken) &&
            expiresUtcTicks == other.expiresUtcTicks &&
            message == other.message &&
            targetDeviceId == other.targetDeviceId &&
            addressFamily == other.addressFamily
    }

    override fun hashCode(): Int = leaseIdRaw.contentHashCode()
}

data class RelayAttachResult(
    val accepted: Boolean,
    val message: String
)

data class RelayOfferMessage(
    val leaseIdRaw: ByteArray,
    val purpose: RelayPurpose,
    val agentToken: ByteArray,
    val expiresUtcTicks: Long,
    val addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RelayOfferMessage) return false
        return leaseIdRaw.contentEquals(other.leaseIdRaw) &&
            purpose == other.purpose &&
            agentToken.contentEquals(other.agentToken) &&
            expiresUtcTicks == other.expiresUtcTicks &&
            addressFamily == other.addressFamily
    }

    override fun hashCode(): Int = leaseIdRaw.contentHashCode()
}

/** Wire-exact codec for `IntraDesk.Server` TCP 39720 (`ITN1`) Registry & TCP 39711 (`IRL1`) Relay protocols. */
object InternetRegistryProtocol {
    val FRAME_MAGIC: UInt = 0x314E5449u // "ITN1"
    val RELAY_MAGIC: UInt = 0x314C5249u // "IRL1"
    val PROTOCOL_VERSION: UShort = 1u
    const val CHALLENGE_BYTES: Int = 32
    const val RELAY_TOKEN_BYTES: Int = 32
    const val MAXIMUM_FRAME_PAYLOAD_BYTES: Int = 1024 * 1024
    const val MAXIMUM_WALLPAPER_BYTES: Int = 96 * 1024
    const val MAXIMUM_WALLPAPER_HASH_BYTES: Int = 64
    const val P2P_TOKEN_BYTES: Int = 32
    const val P2P_RENDEZVOUS_SECRET_BYTES: Int = 32

    val CAPABILITY_RELAY_ADDRESS_FAMILY: UInt = 1u shl 1
    val CAPABILITY_RELAY_ENDPOINT_REPORT: UInt = 1u shl 2
    val CAPABILITY_P2P_VIDEO_INPUT: UInt = 1u shl 3
    val CAPABILITY_DEVICE_METADATA: UInt = 1u shl 8
    val CAPABILITY_AUDIO_TCP_RELAY: UInt = 1u shl 9
    val CAPABILITY_DEVICE_WALLPAPER: UInt = 1u shl 10
    val CAPABILITY_QUIC_TRANSPORT_V1: UInt = 1u shl 11

    fun createDiscoveryKey(deviceId: String): String {
        val normalized = deviceId.trim().uppercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(32)
        for (i in 0 until 16) {
            sb.append(String.format("%02X", digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    fun parseRelayEndpointMetadata(message: String?): RelayEndpointMetadata? {
        if (message == null) return null
        val prefixes = listOf("ARCDECK_RELAY_ENDPOINTS_V1|", "INTRADESK_RELAY_ENDPOINTS_V1|")
        val prefix = prefixes.firstOrNull { message.startsWith(it) } ?: return null
        val body = message.substring(prefix.length)
        val parts = body.split('|')
        if (parts.size != 2) return null
        val localIp = normalizeMappedIPv4(parts[0].trim())
        val peerIp = normalizeMappedIPv4(parts[1].trim())
        if (!isUsableEndpointIp(localIp) || !isUsableEndpointIp(peerIp)) return null
        return RelayEndpointMetadata(localIp, peerIp)
    }

    fun resolvePreferredRelayEndpointMetadata(
        fallbackLeaseMessage: String?,
        preferredAttachMessage: String?
    ): RelayEndpointMetadata? =
        parseRelayEndpointMetadata(preferredAttachMessage) ?: parseRelayEndpointMetadata(fallbackLeaseMessage)

    fun normalizeMappedIPv4(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("::ffff:", ignoreCase = true)) {
            val candidate = trimmed.substring(7)
            if (parseIpv4Literal(candidate) != null) return candidate
        }
        return trimmed
    }

    fun isUsableEndpointIp(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed == "0.0.0.0" || trimmed == "255.255.255.255" || trimmed == "::" || trimmed == "::0") {
            return false
        }
        val ipv4 = parseIpv4Literal(trimmed)
        if (ipv4 != null) {
            val allZero = ipv4.all { it == 0.toByte() }
            val allOnes = ipv4.all { it == 0xFF.toByte() }
            return !allZero && !allOnes
        }
        val ipv6 = parseIpv6Literal(trimmed)
        if (ipv6 != null) {
            return ipv6.any { it != 0.toByte() }
        }
        return false
    }

    private fun parseIpv4Literal(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val p = parts[i]
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            val v = p.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun parseIpv6Literal(text: String): ByteArray? {
        if (!text.contains(':')) return null
        val doubleColonIdx = text.indexOf("::")
        if (doubleColonIdx >= 0 && text.indexOf("::", doubleColonIdx + 2) >= 0) return null

        val leftStr = if (doubleColonIdx >= 0) text.substring(0, doubleColonIdx) else text
        val rightStr = if (doubleColonIdx >= 0) text.substring(doubleColonIdx + 2) else ""

        val leftParts = if (leftStr.isEmpty()) emptyList() else leftStr.split(':')
        val rightParts = if (rightStr.isEmpty()) emptyList() else rightStr.split(':')

        val leftGroups = ArrayList<Int>(8)
        val rightGroups = ArrayList<Int>(8)

        fun parseSide(parts: List<String>, dst: MutableList<Int>, allowTrailingV4: Boolean): Boolean {
            for (idx in parts.indices) {
                val part = parts[idx]
                if (allowTrailingV4 && idx == parts.lastIndex && part.contains('.')) {
                    val v4 = parseIpv4Literal(part) ?: return false
                    dst.add(((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF))
                    dst.add(((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF))
                } else {
                    if (part.isEmpty() || part.length > 4) return false
                    val value = part.toIntOrNull(16) ?: return false
                    if (value !in 0..0xFFFF) return false
                    dst.add(value)
                }
            }
            return true
        }

        if (!parseSide(leftParts, leftGroups, doubleColonIdx < 0)) return null
        if (!parseSide(rightParts, rightGroups, true)) return null

        val totalGroups = leftGroups.size + rightGroups.size
        if (doubleColonIdx >= 0) {
            if (totalGroups > 7) return null
        } else {
            if (totalGroups != 8) return null
        }

        val out = ByteArray(16)
        var pos = 0
        for (g in leftGroups) {
            out[pos++] = ((g ushr 8) and 0xFF).toByte()
            out[pos++] = (g and 0xFF).toByte()
        }
        val missingZeros = 8 - totalGroups
        pos += missingZeros * 2
        for (g in rightGroups) {
            out[pos++] = ((g ushr 8) and 0xFF).toByte()
            out[pos++] = (g and 0xFF).toByte()
        }
        return out
    }

    fun createAuthTranscript(nonce: ByteArray, deviceId: String, fingerprint: String): ByteArray {
        if (nonce.size != CHALLENGE_BYTES) {
            throw InterDeskProtocolException.InvalidPayload("认证挑战长度必须为 32 字节。")
        }
        val normFp = RemoteDeviceCertificateIdentity.normalizeFingerprint(fingerprint)
        val out = ByteArrayOutputStream(128)
        out.write("IntraDesk.Internet.Auth.v1".toByteArray(StandardCharsets.UTF_8))
        out.write(0)
        out.write(nonce)
        out.write(0)
        out.write(deviceId.toByteArray(StandardCharsets.UTF_8))
        out.write(0)
        out.write(normFp.toByteArray(StandardCharsets.UTF_8))
        return out.toByteArray()
    }

    /** IEEE P1363 fixed 64-byte `(r || s)` ECDSA P-256 signature. */
    fun signAuthTranscript(privateKeyRaw: ByteArray, transcript: ByteArray): ByteArray {
        val privateKey = DeviceIdentityCertificateGenerator.privateKeyFromRaw(privateKeyRaw)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(transcript)
        val derSig = signer.sign()
        return DeviceIdentityCertificateGenerator.derSignatureToP1363(derSig, 32)
    }

    // MARK: - Frame Read / Write

    fun encodeFrame(frame: InternetFrame): ByteArray {
        if (frame.payload.size > MAXIMUM_FRAME_PAYLOAD_BYTES) {
            throw InterDeskProtocolException.InvalidLength(frame.payload.size)
        }
        val writer = BinaryDataWriter(27 + frame.payload.size)
        writer.writeUIntLE(FRAME_MAGIC)
        writer.writeUShortLE(PROTOCOL_VERSION)
        writer.writeUByte(frame.messageType.rawValue)
        writer.writeGuid(frame.requestId)
        writer.writeIntLE(frame.payload.size)
        writer.writeBytes(frame.payload)
        return writer.toByteArray()
    }

    suspend fun readFrame(stream: AsyncByteReader): InternetFrame {
        val header = stream.readExactly(27)
        val reader = BinaryDataReader(header)
        val magic = reader.readUIntLE()
        if (magic != FRAME_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val version = reader.readUShortLE()
        if (version != PROTOCOL_VERSION) throw InterDeskProtocolException.UnsupportedVersion(version.toInt())
        val rawType = reader.readUByte()
        val messageType = InternetMessageType.fromRaw(rawType)
            ?: throw InterDeskProtocolException.InvalidPayload("未知外网协议消息类型：$rawType")
        val requestId = reader.readGuid()
        val payloadLen = reader.readIntLE()
        if (payloadLen < 0 || payloadLen > MAXIMUM_FRAME_PAYLOAD_BYTES) {
            throw InterDeskProtocolException.InvalidLength(payloadLen)
        }
        val payload = if (payloadLen > 0) stream.readExactly(payloadLen) else ByteArray(0)
        return InternetFrame(messageType = messageType, requestId = requestId, payload = payload)
    }

    // MARK: - Payload Codecs

    fun decodeServerChallenge(payload: ByteArray): ByteArray {
        if (payload.size != CHALLENGE_BYTES) {
            throw InterDeskProtocolException.InvalidLength(payload.size)
        }
        return payload
    }

    fun encodeDeviceAuth(
        deviceId: String,
        deviceName: String,
        certificateDer: ByteArray,
        signature: ByteArray,
        registrationKey: String
    ): ByteArray {
        if (certificateDer.isEmpty() || certificateDer.size > 64 * 1024) {
            throw InterDeskProtocolException.InvalidLength(certificateDer.size)
        }
        if (signature.isEmpty() || signature.size > 512) {
            throw InterDeskProtocolException.InvalidLength(signature.size)
        }
        val writer = BinaryDataWriter(128 + certificateDer.size + signature.size)
        writer.writeLen32String(deviceId, maxBytes = 128)
        writer.writeLen32String(deviceName, maxBytes = 256)
        writer.writeIntLE(certificateDer.size)
        writer.writeBytes(certificateDer)
        writer.writeIntLE(signature.size)
        writer.writeBytes(signature)
        writer.writeLen32String(registrationKey, maxBytes = 512)
        return writer.toByteArray()
    }

    fun decodeAuthenticationResult(payload: ByteArray): InternetAuthResult {
        val reader = BinaryDataReader(payload)
        val success = reader.readBool()
        val registered = reader.readBool()
        val message = reader.readLen32String(maxBytes = 4096)
        val publicId = if (reader.remainingCount > 0) reader.readLen32String(maxBytes = 32) else ""
        return InternetAuthResult(success, registered, message, publicId)
    }

    fun encodeClientCapabilities(capabilities: UInt): ByteArray {
        val writer = BinaryDataWriter(4)
        writer.writeUIntLE(capabilities)
        return writer.toByteArray()
    }

    fun encodeDeviceMetadata(osVersionTag: String): ByteArray {
        val writer = BinaryDataWriter(68)
        writer.writeLen32String(osVersionTag, maxBytes = 64)
        return writer.toByteArray()
    }

    fun encodeHeartbeat(utcInstant: Instant = Instant.now()): ByteArray {
        val ticks = DotNetTime.utcTicksFromInstant(utcInstant)
        val writer = BinaryDataWriter(8)
        writer.writeLongLE(ticks)
        return writer.toByteArray()
    }

    fun decodeError(payload: ByteArray): String =
        runCatching { BinaryDataReader(payload).readLen32String(maxBytes = 4096) }
            .getOrDefault("外网服务器返回错误。")

    fun decodeDeviceDirectoryResult(payload: ByteArray, includesMetadata: Boolean): List<InternetDirectoryEntry> {
        val reader = BinaryDataReader(payload)
        val count = reader.readIntLE()
        if (count < 0 || count > 512) {
            throw InterDeskProtocolException.InvalidLength(count)
        }
        val entries = ArrayList<InternetDirectoryEntry>(count)
        repeat(count) {
            val publicId = reader.readLen32String(maxBytes = 32).filter { it.isDigit() }
            val deviceName = reader.readLen32String(maxBytes = 256)
            val discoveryKey = reader.readLen32String(maxBytes = 64)
            val lastSeen = reader.readLongLE()
            val osTag = if (includesMetadata) reader.readLen32String(maxBytes = 64) else ""
            entries.add(InternetDirectoryEntry(publicId, deviceName, discoveryKey, lastSeen, osTag))
        }
        return entries
    }

    // MARK: - Relay Lease (`ITN1`) & `IRL1` Attach

    fun normalizeTargetIdentifier(raw: String): String {
        val trimmed = raw.trim()
        val compact = trimmed.filter { !it.isWhitespace() && it != '-' }
        if (compact.length == 10 && compact.all { it.isDigit() } && compact[0] in '1'..'9') {
            return compact
        }
        if (DeviceCertificateInspector.isValidDeviceId(trimmed)) {
            return trimmed
        }
        throw InterDeskProtocolException.InvalidPayload("目标外网设备码或 DeviceId 格式无效：$trimmed")
    }

    fun encodeRelayRequest(
        targetDeviceId: String,
        purpose: RelayPurpose,
        addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
    ): ByteArray {
        val normalized = normalizeTargetIdentifier(targetDeviceId)
        val writer = BinaryDataWriter(64)
        writer.writeLen32String(normalized, maxBytes = 128)
        writer.writeUByte(purpose.rawValue)
        if (addressFamily != RelayAddressFamily.UNSPECIFIED) {
            writer.writeUByte(addressFamily.rawValue)
        }
        return writer.toByteArray()
    }

    fun decodeRelayLeaseResult(payload: ByteArray): RelayLeaseResult {
        val reader = BinaryDataReader(payload)
        val success = reader.readBool()
        val relayHost = reader.readLen32String(maxBytes = 512)
        val relayPort = reader.readIntLE()
        val leaseIdRaw = reader.readBytes(16)
        val tokenLen = reader.readIntLE()
        if (tokenLen < 0 || tokenLen > RELAY_TOKEN_BYTES) {
            throw InterDeskProtocolException.InvalidLength(tokenLen)
        }
        val token = if (tokenLen > 0) reader.readBytes(tokenLen) else ByteArray(0)
        val expiresUtcTicks = reader.readLongLE()
        val message = reader.readLen32String(maxBytes = 4096)
        val targetDeviceId = if (reader.remainingCount > 0) reader.readLen32String(maxBytes = 128) else ""
        val addressFamily = if (reader.remainingCount > 0) {
            RelayAddressFamily.fromRaw(reader.readUByte()) ?: RelayAddressFamily.UNSPECIFIED
        } else {
            RelayAddressFamily.UNSPECIFIED
        }

        if (success && (relayHost.isEmpty() || relayPort !in 1..65535 || token.size != RELAY_TOKEN_BYTES)) {
            throw InterDeskProtocolException.InvalidPayload("外网服务器返回的 Relay 租约字段无效。")
        }

        return RelayLeaseResult(
            success = success,
            relayHost = relayHost,
            relayPort = relayPort,
            leaseIdRaw = leaseIdRaw,
            controllerToken = token,
            expiresUtcTicks = expiresUtcTicks,
            message = message,
            targetDeviceId = targetDeviceId,
            addressFamily = addressFamily
        )
    }

    fun encodeRelayAttach(
        leaseIdRaw: ByteArray,
        role: RelayRole = RelayRole.CONTROLLER,
        purpose: RelayPurpose,
        token: ByteArray
    ): ByteArray {
        if (leaseIdRaw.size != 16) throw InterDeskProtocolException.InvalidLength(leaseIdRaw.size)
        if (token.size != RELAY_TOKEN_BYTES) throw InterDeskProtocolException.InvalidLength(token.size)
        val writer = BinaryDataWriter(56)
        writer.writeUIntLE(RELAY_MAGIC)
        writer.writeUShortLE(PROTOCOL_VERSION)
        writer.writeBytes(leaseIdRaw)
        writer.writeUByte(role.rawValue)
        writer.writeUByte(purpose.rawValue)
        writer.writeBytes(token)
        return writer.toByteArray()
    }

    fun decodeRelayOffer(payload: ByteArray): RelayOfferMessage {
        val reader = BinaryDataReader(payload)
        val leaseIdRaw = reader.readBytes(16)
        val rawPurpose = reader.readUByte()
        val purpose = RelayPurpose.fromRaw(rawPurpose)
            ?: throw InterDeskProtocolException.InvalidPayload("RelayOffer 用途无效。")
        val agentToken = reader.readBytes(RELAY_TOKEN_BYTES)
        val expiresUtcTicks = reader.readLongLE()
        val family = if (reader.remainingCount > 0) {
            RelayAddressFamily.fromRaw(reader.readUByte()) ?: RelayAddressFamily.UNSPECIFIED
        } else {
            RelayAddressFamily.UNSPECIFIED
        }
        if (reader.remainingCount != 0) {
            throw InterDeskProtocolException.InvalidPayload("RelayOffer 包含多余字节。")
        }
        return RelayOfferMessage(leaseIdRaw, purpose, agentToken, expiresUtcTicks, family)
    }

    suspend fun readRelayAttachResult(stream: AsyncByteReader): RelayAttachResult {
        val fixedHeader = stream.readExactly(11) // 4 magic + 2 version + 1 bool + 4 msgLen
        val reader = BinaryDataReader(fixedHeader)
        val magic = reader.readUIntLE()
        if (magic != RELAY_MAGIC) throw InterDeskProtocolException.InvalidMagic(magic)
        val version = reader.readUShortLE()
        if (version != PROTOCOL_VERSION) throw InterDeskProtocolException.UnsupportedVersion(version.toInt())
        val accepted = reader.readBool()
        val msgLen = reader.readIntLE()
        if (msgLen < 0 || msgLen > 4096) throw InterDeskProtocolException.InvalidLength(msgLen)
        val msgData = if (msgLen > 0) stream.readExactly(msgLen) else ByteArray(0)
        return RelayAttachResult(accepted = accepted, message = String(msgData, StandardCharsets.UTF_8))
    }

    // MARK: - Device Wallpaper Thumbnail (`ITN1` 25..28)

    fun encodeDeviceWallpaperUpdate(wallpaperHash: String, imageData: ByteArray): ByteArray {
        val trimmedHash = wallpaperHash.trim()
        val hashUtf8Len = trimmedHash.toByteArray(StandardCharsets.UTF_8).size
        if (hashUtf8Len > MAXIMUM_WALLPAPER_HASH_BYTES) throw InterDeskProtocolException.InvalidLength(hashUtf8Len)
        if (imageData.size > MAXIMUM_WALLPAPER_BYTES) throw InterDeskProtocolException.InvalidLength(imageData.size)
        val writer = BinaryDataWriter(8 + hashUtf8Len + imageData.size)
        writer.writeLen32String(trimmedHash, maxBytes = MAXIMUM_WALLPAPER_HASH_BYTES)
        writer.writeIntLE(imageData.size)
        writer.writeBytes(imageData)
        return writer.toByteArray()
    }

    fun decodeDeviceWallpaperUpdate(payload: ByteArray): DeviceWallpaperUpdatePayload {
        val reader = BinaryDataReader(payload)
        val wallpaperHash = reader.readLen32String(maxBytes = MAXIMUM_WALLPAPER_HASH_BYTES)
        val imgLen = reader.readIntLE()
        if (imgLen < 0 || imgLen > MAXIMUM_WALLPAPER_BYTES) throw InterDeskProtocolException.InvalidLength(imgLen)
        val imageData = if (imgLen > 0) reader.readBytes(imgLen) else ByteArray(0)
        if (reader.remainingCount != 0) {
            throw InterDeskProtocolException.InvalidPayload("DeviceWallpaperUpdate 包含多余尾字节。")
        }
        return DeviceWallpaperUpdatePayload(wallpaperHash, imageData)
    }

    fun encodeDeviceWallpaperRequest(targetDeviceId: String, knownHash: String = ""): ByteArray {
        val normalized = normalizeTargetIdentifier(targetDeviceId)
        val writer = BinaryDataWriter(96)
        writer.writeLen32String(normalized, maxBytes = 128)
        writer.writeLen32String(knownHash, maxBytes = MAXIMUM_WALLPAPER_HASH_BYTES)
        return writer.toByteArray()
    }

    fun decodeDeviceWallpaperResult(payload: ByteArray): DeviceWallpaperResult {
        val reader = BinaryDataReader(payload)
        val publicId = reader.readLen32String(maxBytes = 32).filter { it.isDigit() }
        val hasWallpaper = reader.readBool()
        val notModified = reader.readBool()
        val wallpaperHash = reader.readLen32String(maxBytes = MAXIMUM_WALLPAPER_HASH_BYTES)
        val imgLen = reader.readIntLE()
        if (imgLen < 0 || imgLen > MAXIMUM_WALLPAPER_BYTES) throw InterDeskProtocolException.InvalidLength(imgLen)
        val imageData = if (imgLen > 0) reader.readBytes(imgLen) else ByteArray(0)
        return DeviceWallpaperResult(publicId, hasWallpaper, notModified, wallpaperHash, imageData)
    }

    // MARK: - P2P Rendezvous (`ITN1` 17/19)

    fun encodeP2pRendezvousRequest(
        targetDeviceId: String,
        addressFamily: RelayAddressFamily = RelayAddressFamily.UNSPECIFIED
    ): ByteArray {
        val normalized = normalizeTargetIdentifier(targetDeviceId)
        val writer = BinaryDataWriter(64)
        writer.writeLen32String(normalized, maxBytes = 128)
        if (addressFamily != RelayAddressFamily.UNSPECIFIED) {
            writer.writeUByte(addressFamily.rawValue)
        }
        return writer.toByteArray()
    }

    fun decodeP2pRendezvousOffer(payload: ByteArray): P2pRendezvousOfferMessage {
        val reader = BinaryDataReader(payload)
        val leaseIdRaw = reader.readBytes(16)
        val agentToken = reader.readBytes(P2P_TOKEN_BYTES)
        val rendezvousSecret = reader.readBytes(P2P_RENDEZVOUS_SECRET_BYTES)
        val expiresUtcTicks = reader.readLongLE()
        val addressFamily = if (reader.remainingCount > 0) {
            RelayAddressFamily.fromRaw(reader.readUByte()) ?: RelayAddressFamily.UNSPECIFIED
        } else {
            RelayAddressFamily.UNSPECIFIED
        }
        if (reader.remainingCount != 0 || expiresUtcTicks <= 0L) {
            throw InterDeskProtocolException.InvalidPayload("P2pRendezvousOffer 字段无效。")
        }
        return P2pRendezvousOfferMessage(leaseIdRaw, agentToken, rendezvousSecret, expiresUtcTicks, addressFamily)
    }

    fun decodeP2pRendezvousResult(payload: ByteArray): P2pRendezvousResult {
        val reader = BinaryDataReader(payload)
        val success = reader.readBool()
        val host = reader.readLen32String(maxBytes = 512)
        val port = reader.readIntLE()
        val leaseIdRaw = reader.readBytes(16)
        val tokenLen = reader.readIntLE()
        if (tokenLen < 0 || tokenLen > P2P_TOKEN_BYTES) throw InterDeskProtocolException.InvalidLength(tokenLen)
        val controllerToken = if (tokenLen > 0) reader.readBytes(tokenLen) else ByteArray(0)
        val secretLen = reader.readIntLE()
        if (secretLen < 0 || secretLen > P2P_RENDEZVOUS_SECRET_BYTES) {
            throw InterDeskProtocolException.InvalidLength(secretLen)
        }
        val rendezvousSecret = if (secretLen > 0) reader.readBytes(secretLen) else ByteArray(0)
        val expiresUtcTicks = reader.readLongLE()
        val message = reader.readLen32String(maxBytes = 4096)
        val targetDeviceId = reader.readLen32String(maxBytes = 128)
        val addressFamily = if (reader.remainingCount > 0) {
            RelayAddressFamily.fromRaw(reader.readUByte()) ?: RelayAddressFamily.UNSPECIFIED
        } else {
            RelayAddressFamily.UNSPECIFIED
        }

        if (success && (host.isEmpty() || port !in 1..65535 ||
                controllerToken.size != P2P_TOKEN_BYTES ||
                rendezvousSecret.size != P2P_RENDEZVOUS_SECRET_BYTES)
        ) {
            throw InterDeskProtocolException.InvalidPayload("P2P 会合响应字段无效。")
        }

        return P2pRendezvousResult(
            success = success,
            rendezvousHost = host,
            rendezvousPort = port,
            leaseIdRaw = leaseIdRaw,
            controllerToken = controllerToken,
            rendezvousSecret = rendezvousSecret,
            expiresUtcTicks = expiresUtcTicks,
            message = message,
            targetDeviceId = targetDeviceId,
            addressFamily = addressFamily
        )
    }
}

/** Wire-exact codec & HKDF-SHA256 key derivation for `IDP1` Direct UDP P2P hole-punching & VideoData transport. */
object P2pDatagramProtocol {
    val MAGIC: UInt = 0x31504449u // "IDP1"
    const val VERSION: UByte = 1u
    const val HEADER_LENGTH: Int = 33
    const val AUTH_TAG_LENGTH: Int = 16
    const val MAXIMUM_PACKET_BYTES: Int = 1200
    const val MAXIMUM_PAYLOAD_BYTES: Int = MAXIMUM_PACKET_BYTES - HEADER_LENGTH - AUTH_TAG_LENGTH // 1151
    const val ATTACH_NONCE_BYTES: Int = 16

    fun encodeAttachPayload(nonce: ByteArray, advertisedEndpoint: P2pEndpointAddress? = null): ByteArray {
        if (nonce.size != ATTACH_NONCE_BYTES) throw InterDeskProtocolException.InvalidLength(nonce.size)
        if (advertisedEndpoint == null) return nonce.copyOf()
        val writer = BinaryDataWriter(ATTACH_NONCE_BYTES + 1 + 2 + advertisedEndpoint.addressBytes.size)
        writer.writeBytes(nonce)
        writer.writeUByte(if (advertisedEndpoint.isIPv6) 6u else 4u)
        writer.writeUShortLE(advertisedEndpoint.port)
        writer.writeBytes(advertisedEndpoint.addressBytes)
        return writer.toByteArray()
    }

    fun deriveAttachKey(token: ByteArray, leaseIdRaw: ByteArray, role: RelayRole): ByteArray {
        if (token.size != 32 || leaseIdRaw.size != 16) {
            throw InterDeskProtocolException.InvalidPayload("P2P Attach 密钥派生输入长度无效。")
        }
        val tokenHash = MessageDigest.getInstance("SHA-256").digest(token)
        val infoPrefix = "IntraDesk/P2P/Attach/v1/".toByteArray(StandardCharsets.UTF_8)
        val info = ByteArray(infoPrefix.size + 1)
        System.arraycopy(infoPrefix, 0, info, 0, infoPrefix.size)
        info[infoPrefix.size] = role.rawValue.toByte()
        return hkdfSha256SingleBlock(salt = leaseIdRaw, ikm = tokenHash, info = info)
    }

    fun derivePeerPathKey(rendezvousSecret: ByteArray, leaseIdRaw: ByteArray): ByteArray {
        if (rendezvousSecret.size != 32 || leaseIdRaw.size != 16) {
            throw InterDeskProtocolException.InvalidPayload("P2P Peer 密钥派生输入长度无效。")
        }
        return hkdfSha256SingleBlock(
            salt = leaseIdRaw,
            ikm = rendezvousSecret,
            info = "IntraDesk/P2P/Peer/v1".toByteArray(StandardCharsets.UTF_8)
        )
    }

    private fun hkdfSha256SingleBlock(salt: ByteArray, ikm: ByteArray, info: ByteArray): ByteArray {
        val prk = RustQuicChannelProtocol.hmacSha256(key = salt, data = ikm)
        val expandInput = ByteArray(info.size + 1)
        System.arraycopy(info, 0, expandInput, 0, info.size)
        expandInput[info.size] = 0x01
        return RustQuicChannelProtocol.hmacSha256(key = prk, data = expandInput)
    }

    fun createAuthenticatedPacket(
        key: ByteArray,
        packetType: P2pPacketType,
        leaseIdRaw: ByteArray,
        role: RelayRole,
        sequence: ULong,
        payload: ByteArray
    ): ByteArray {
        if (key.size != 32 || leaseIdRaw.size != 16 || sequence == 0uL) {
            throw InterDeskProtocolException.InvalidPayload("P2P 数据包头参数无效。")
        }
        val writer = BinaryDataWriter(HEADER_LENGTH + payload.size + AUTH_TAG_LENGTH)
        writer.writeUIntLE(MAGIC)
        writer.writeUByte(VERSION)
        writer.writeUByte(packetType.rawValue)
        writer.writeBytes(leaseIdRaw)
        writer.writeUByte(role.rawValue)
        writer.writeULongLE(sequence)
        writer.writeUShortLE(payload.size.toUShort())
        writer.writeBytes(payload)

        val body = writer.toByteArray()
        val fullMac = RustQuicChannelProtocol.hmacSha256(key = key, data = body)
        writer.writeBytes(fullMac, 0, AUTH_TAG_LENGTH)
        return writer.toByteArray()
    }

    fun authenticatePacket(packet: ByteArray, key: ByteArray): P2pParsedPacket? {
        if (key.size != 32 || packet.size < HEADER_LENGTH + AUTH_TAG_LENGTH) return null
        val reader = BinaryDataReader(packet)
        val pktMagic = runCatching { reader.readUIntLE() }.getOrNull() ?: return null
        if (pktMagic != MAGIC) return null
        val pktVer = runCatching { reader.readUByte() }.getOrNull() ?: return null
        if (pktVer != VERSION) return null
        val pktType = P2pPacketType.fromRaw(runCatching { reader.readUByte() }.getOrNull() ?: return null)
            ?: return null
        val leaseIdRaw = runCatching { reader.readBytes(16) }.getOrNull() ?: return null
        val role = RelayRole.fromRaw(runCatching { reader.readUByte() }.getOrNull() ?: return null)
            ?: return null
        val seq = runCatching { reader.readULongLE() }.getOrNull() ?: return null
        if (seq == 0uL) return null
        val payloadLen = runCatching { reader.readUShortLE().toInt() }.getOrNull() ?: return null

        val authLen = HEADER_LENGTH + payloadLen
        if (packet.size != authLen + AUTH_TAG_LENGTH) return null

        val authenticatedRegion = packet.copyOfRange(0, authLen)
        val suppliedTag = packet.copyOfRange(authLen, packet.size)
        val computed = RustQuicChannelProtocol.hmacSha256(key = key, data = authenticatedRegion)
        val expectedTag = computed.copyOfRange(0, AUTH_TAG_LENGTH)
        if (!MessageDigest.isEqual(suppliedTag, expectedTag)) return null

        val payload = packet.copyOfRange(HEADER_LENGTH, HEADER_LENGTH + payloadLen)
        return P2pParsedPacket(pktType, leaseIdRaw, role, seq, payload)
    }

    fun decodeCandidatePayload(payload: ByteArray): P2pCandidatePayload {
        val reader = BinaryDataReader(payload)
        val observed = readEndpoint(reader)
        val hasPeer = reader.readBool()
        val peer = if (hasPeer) readEndpoint(reader) else null
        return P2pCandidatePayload(observed, peer)
    }

    private fun readEndpoint(reader: BinaryDataReader): P2pEndpointAddress {
        val family = reader.readUByte().toInt()
        val port = reader.readUShortLE()
        if (port == 0u.toUShort()) {
            throw InterDeskProtocolException.InvalidPayload("P2P 候选端点端口无效。")
        }
        return when (family) {
            4 -> P2pEndpointAddress(isIPv6 = false, addressBytes = reader.readBytes(4), port = port)
            6 -> P2pEndpointAddress(isIPv6 = true, addressBytes = reader.readBytes(16), port = port)
            else -> throw InterDeskProtocolException.InvalidPayload("P2P 候选端点地址族无效：$family")
        }
    }
}
