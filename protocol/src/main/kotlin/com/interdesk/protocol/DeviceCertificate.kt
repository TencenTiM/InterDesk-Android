package com.interdesk.protocol

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.ECPublicKey

data class RemoteDeviceCertificateIdentity(
    val deviceId: String,
    val fingerprint: String
) {
    val normalizedFingerprint: String = normalizeFingerprint(fingerprint)

    val formattedFingerprint: String
        get() = normalizedFingerprint.chunked(4).joinToString(":")

    companion object {
        fun create(deviceId: String, fingerprint: String): RemoteDeviceCertificateIdentity =
            RemoteDeviceCertificateIdentity(deviceId = deviceId, fingerprint = normalizeFingerprint(fingerprint))

        fun normalizeFingerprint(value: String): String =
            value.replace("-", "").replace(":", "").trim().uppercase()
    }
}

/**
 * Extracts and validates InterDesk peer X.509 certificates (ECDSA P-256 + OID 1.3.6.1.4.1.57264.1.1).
 */
object DeviceCertificateInspector {
    const val DEVICE_ID_EXTENSION_OID_STRING = "1.3.6.1.4.1.57264.1.1"

    /** OID 1.3.6.1.4.1.57264.1.1 in ASN.1 DER value bytes (without 0x06 tag/length). */
    val DEVICE_ID_EXTENSION_OID_DER_BYTES = byteArrayOf(
        0x2B, 0x06, 0x01, 0x04, 0x01, 0x83.toByte(), 0xBF.toByte(), 0x30, 0x01, 0x01
    )

    fun isValidDeviceId(value: String): Boolean {
        val utf8 = value.toByteArray(Charsets.UTF_8)
        if (utf8.size < 16 || utf8.size > 128) return false
        for (ch in value) {
            val valid = (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '-' || ch == '_'
            if (!valid) return false
        }
        return true
    }

    fun sha256Fingerprint(derData: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(derData)
        val sb = StringBuilder(64)
        for (b in digest) {
            sb.append(String.format("%02X", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    /**
     * Validates an X.509 DER certificate against InterDesk's peer identity requirements:
     * 1. Valid ECDSA public key (>= 256-bit) when `requireEcdsaKey == true`
     * 2. Contains X.509 v3 extension OID `1.3.6.1.4.1.57264.1.1` whose value is a DER `UTF8String`
     * 3. Valid `DeviceId` format and SHA-256 certificate fingerprint.
     */
    fun inspect(
        derData: ByteArray,
        requireEcdsaKey: Boolean = true
    ): RemoteDeviceCertificateIdentity {
        if (requireEcdsaKey) {
            val cert = try {
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(derData)) as X509Certificate
            } catch (_: Exception) {
                throw InterDeskProtocolException.CertificateInvalid("无法解析 X.509 证书。")
            }
            val pubKey = cert.publicKey
            if (pubKey !is ECPublicKey || pubKey.params.order.bitLength() < 256) {
                throw InterDeskProtocolException.CertificateInvalid("证书公钥必须为 >= 256 位 ECDSA。")
            }
        }

        val deviceId = extractDeviceIdExtension(derData)
            ?: throw InterDeskProtocolException.CertificateInvalid("证书缺少或无法解析 IntraDesk DeviceId 扩展。")
        if (!isValidDeviceId(deviceId)) {
            throw InterDeskProtocolException.CertificateInvalid("证书内 DeviceId 格式无效：$deviceId")
        }

        return RemoteDeviceCertificateIdentity.create(
            deviceId = deviceId,
            fingerprint = sha256Fingerprint(derData)
        )
    }

    /** Parses the X.509 TBSCertificate -> [3] Extensions -> Extension SEQUENCE matching OID 1.3.6.1.4.1.57264.1.1. */
    fun extractDeviceIdExtension(derData: ByteArray): String? {
        val certNode = runCatching { DerNode.parse(derData, 0) }.getOrNull() ?: return null
        if (certNode.tag != 0x30) return null
        val certChildren = runCatching { certNode.children() }.getOrNull() ?: return null
        val tbsNode = certChildren.firstOrNull() ?: return null
        if (tbsNode.tag != 0x30) return null
        val tbsChildren = runCatching { tbsNode.children() }.getOrNull() ?: return null

        // X.509 v3 extensions live under context-specific constructed tag [3] (0xA3).
        val extWrapper = tbsChildren.firstOrNull { it.tag == 0xA3 } ?: return null
        val extSeq = runCatching { extWrapper.children().firstOrNull() }.getOrNull() ?: return null
        if (extSeq.tag != 0x30) return null

        val extensions = runCatching { extSeq.children() }.getOrNull() ?: return null
        for (ext in extensions) {
            if (ext.tag != 0x30) continue
            val fields = runCatching { ext.children() }.getOrNull() ?: continue
            if (fields.size < 2 || fields[0].tag != 0x06) continue
            if (!fields[0].valueBytes.contentEquals(DEVICE_ID_EXTENSION_OID_DER_BYTES)) continue

            // Extension ::= SEQUENCE { extnID OBJECT IDENTIFIER, critical BOOLEAN OPTIONAL, extnValue OCTET STRING }
            val octetString = fields.lastOrNull() ?: return null
            if (octetString.tag != 0x04) return null
            val innerBytes = octetString.valueBytes
            val utf8Node = runCatching { DerNode.parse(innerBytes, 0) }.getOrNull() ?: return null
            if (utf8Node.tag != 0x0C || utf8Node.nextOffset != innerBytes.size) return null
            return runCatching { decodeStrictUtf8(utf8Node.valueBytes) }.getOrNull()
        }
        return null
    }
}

/** Minimal strict ASN.1 DER TLV parser sufficient for X.509 v3 extension extraction. */
internal class DerNode(
    val tag: Int,
    val valueStart: Int,
    val valueEnd: Int,
    val nextOffset: Int,
    private val source: ByteArray
) {
    val valueBytes: ByteArray
        get() = source.copyOfRange(valueStart, valueEnd)

    fun children(): List<DerNode> {
        val result = mutableListOf<DerNode>()
        var cursor = valueStart
        while (cursor < valueEnd) {
            val child = parse(source, cursor)
            if (child.nextOffset > valueEnd) {
                throw InterDeskProtocolException.CertificateInvalid("DER 子节点越界。")
            }
            result.add(child)
            cursor = child.nextOffset
        }
        return result
    }

    companion object {
        fun parse(bytes: ByteArray, start: Int): DerNode {
            if (start + 2 > bytes.size) {
                throw InterDeskProtocolException.CertificateInvalid("DER 截断。")
            }
            val tag = bytes[start].toInt() and 0xFF
            var cursor = start + 1
            val firstLen = bytes[cursor++].toInt() and 0xFF

            val length = if ((firstLen and 0x80) == 0) {
                firstLen
            } else {
                val lenByteCount = firstLen and 0x7F
                if (lenByteCount <= 0 || lenByteCount > 4 || cursor + lenByteCount > bytes.size) {
                    throw InterDeskProtocolException.CertificateInvalid("DER 长度字段无效。")
                }
                var acc = 0
                repeat(lenByteCount) {
                    acc = (acc shl 8) or (bytes[cursor++].toInt() and 0xFF)
                }
                acc
            }

            if (length < 0 || cursor + length > bytes.size) {
                throw InterDeskProtocolException.CertificateInvalid("DER 节点越界。")
            }
            return DerNode(
                tag = tag,
                valueStart = cursor,
                valueEnd = cursor + length,
                nextOffset = cursor + length,
                source = bytes
            )
        }
    }
}
