package com.interdesk.protocol

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

enum class NetworkAdapterKind(val rawValue: String) {
    UNKNOWN("Unknown"),
    ETHERNET("Ethernet"),
    WIFI("WiFi"),
    VPN("Vpn"),
    VIRTUAL("Virtual");

    companion object {
        fun parseCaseInsensitive(value: String): NetworkAdapterKind? =
            when (value.lowercase()) {
                "unknown" -> UNKNOWN
                "ethernet" -> ETHERNET
                "wifi" -> WIFI
                "vpn" -> VPN
                "virtual" -> VIRTUAL
                else -> null
            }
    }
}

data class LanDiscoveryAdvertisement(
    val deviceName: String,
    val osVersionTag: String,
    val deviceId: String,
    val adapterId: String,
    val adapterKind: NetworkAdapterKind,
    val discoveryKey: String = ""
)

/** Parses and serializes UDP 50000 LAN advertisements (dual-stack: `ARC_DECK:` / `ARCDECK:` and legacy `INTRA_DESK:`). */
object LanDiscoveryProtocol {
    const val DISCOVERY_PORT: Int = 50000
    const val ARCDECK_PREFIX: String = "ARC_DECK:"
    const val LEGACY_PREFIX: String = "INTRA_DESK:"
    const val PREFIX: String = LEGACY_PREFIX
    val SUPPORTED_PREFIXES: List<String> = listOf(ARCDECK_PREFIX, "ARCDECK:", LEGACY_PREFIX)

    fun serialize(advertisement: LanDiscoveryAdvertisement): String {
        val parts = listOf(
            PREFIX + percentEscape(advertisement.deviceName),
            percentEscape(advertisement.osVersionTag),
            "3",
            percentEscape(advertisement.deviceId),
            percentEscape(advertisement.adapterId),
            advertisement.adapterKind.rawValue,
            percentEscape(advertisement.discoveryKey)
        )
        return parts.joinToString("|")
    }

    fun parse(message: String): LanDiscoveryAdvertisement? {
        val matchedPrefix = SUPPORTED_PREFIXES.firstOrNull { message.startsWith(it) } ?: return null
        val body = message.substring(matchedPrefix.length)
        val parts = body.split('|')
        val rawName = parts.firstOrNull() ?: return null
        if (rawName.isEmpty()) return null

        val name = percentUnescape(rawName)
        val osTag = if (parts.size > 1) percentUnescape(parts[1]) else ""
        var deviceId = ""
        var adapterId = ""
        var adapterKind = NetworkAdapterKind.UNKNOWN
        var discoveryKey = ""

        if (parts.size >= 6 && (parts[2] == "2" || parts[2] == "3")) {
            deviceId = percentUnescape(parts[3])
            adapterId = percentUnescape(parts[4])
            NetworkAdapterKind.parseCaseInsensitive(parts[5])?.let { adapterKind = it }
            if (parts.size >= 7 && parts[2] == "3") {
                discoveryKey = percentUnescape(parts[6])
            }
        }

        return LanDiscoveryAdvertisement(
            deviceName = name,
            osVersionTag = osTag,
            deviceId = deviceId,
            adapterId = adapterId,
            adapterKind = adapterKind,
            discoveryKey = discoveryKey
        )
    }

    private fun percentEscape(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder(bytes.size)
        for (b in bytes) {
            val c = b.toInt() and 0xFF
            val isUnreserved = (c in 'A'.code..'Z'.code) ||
                (c in 'a'.code..'z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isUnreserved) {
                sb.append(c.toChar())
            } else {
                sb.append(String.format("%%%02X", c))
            }
        }
        return sb.toString()
    }

    private fun percentUnescape(value: String): String {
        if (!value.contains('%')) return value
        val out = ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val ch = value[i]
            if (ch == '%' && i + 2 < value.length) {
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            val utf8 = ch.toString().toByteArray(StandardCharsets.UTF_8)
            out.write(utf8)
            i++
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }
}
