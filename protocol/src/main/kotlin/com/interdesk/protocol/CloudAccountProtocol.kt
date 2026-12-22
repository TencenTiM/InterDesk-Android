package com.interdesk.protocol

import kotlinx.serialization.Serializable
import java.net.URI
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Base64

// MARK: - Cloud Account REST DTOs

@Serializable
data class CloudAccountErrorResponse(val message: String? = null)

@Serializable
data class CloudHealthResponse(
    val status: String,
    val version: String? = null
)

@Serializable
data class CloudUserProfile(
    val userId: String,
    val username: String,
    val displayName: String,
    val totpEnabled: Boolean,
    val createdUtc: String,
    val lastLoginUtc: String? = null,
    val email: String? = null
) {
    val effectiveDisplayName: String
        get() = displayName.trim().ifEmpty { username }

    val effectiveEmail: String
        get() = email?.trim().orEmpty()
}

@Serializable
data class CloudAuthCapabilities(
    val emailLoginEnabled: Boolean,
    val emailCodeCooldownSeconds: Int = 60
)

@Serializable
data class CloudSendEmailCodeRequest(
    val email: String,
    val purpose: String
)

@Serializable
data class CloudSendEmailCodeResult(
    val sent: Boolean,
    val cooldownSeconds: Int,
    val expiresMinutes: Int,
    val message: String
)

@Serializable
data class CloudEmailCodeLoginRequest(
    val email: String,
    val code: String,
    val deviceId: String? = null,
    val deviceName: String? = null
)

@Serializable
data class CloudBindEmailRequest(
    val email: String,
    val code: String
)

@Serializable
data class CloudInternetBootstrapConfig(
    val serverHost: String = "",
    val registryPort: Int = 39720,
    val relayPort: Int = 39711,
    val serverFingerprint: String = "",
    val registrationKey: String? = null
)

enum class CloudPasswordResetMethod(
    val rawValue: String,
    val label: String,
    val placeholder: String
) {
    TOTP_CODE("totp_code", "动态口令 (TOTP)", "6 位数字动态口令"),
    EMAIL_CODE("email_code", "邮箱验证码", "6 位邮箱数字验证码"),
    ADMIN_RECOVERY_CODE("admin_recovery_code", "后台恢复码", "如 1234-5678")
}

@Serializable
data class CloudAuthTokenResponse(
    val accessToken: String,
    val accessTokenExpiresUtc: String,
    val refreshToken: String,
    val refreshTokenExpiresUtc: String,
    val user: CloudUserProfile
)

@Serializable
data class CloudStoredSession(
    val apiBaseUrl: String,
    val accessToken: String,
    val accessTokenExpiresUtc: String,
    val refreshToken: String,
    val refreshTokenExpiresUtc: String,
    val user: CloudUserProfile
) {
    val normalizedApiBaseUrl: String
        get() = CloudAccountProtocol.normalizeApiBaseUrl(apiBaseUrl)

    val accessTokenExpiresInstant: Instant?
        get() = CloudAccountProtocol.parseIso8601Instant(accessTokenExpiresUtc)

    val refreshTokenExpiresInstant: Instant?
        get() = CloudAccountProtocol.parseIso8601Instant(refreshTokenExpiresUtc)

    fun needsAccessTokenRefresh(now: Instant = Instant.now(), leewaySeconds: Long = 60L): Boolean {
        val expires = accessTokenExpiresInstant ?: return true
        return !expires.isAfter(now.plusSeconds(leewaySeconds))
    }

    companion object {
        fun fromAuthResponse(apiBaseUrl: String, authResponse: CloudAuthTokenResponse): CloudStoredSession =
            CloudStoredSession(
                apiBaseUrl = CloudAccountProtocol.normalizeApiBaseUrl(apiBaseUrl),
                accessToken = authResponse.accessToken,
                accessTokenExpiresUtc = authResponse.accessTokenExpiresUtc,
                refreshToken = authResponse.refreshToken,
                refreshTokenExpiresUtc = authResponse.refreshTokenExpiresUtc,
                user = authResponse.user
            )
    }
}

@Serializable
data class CloudRegisterRequest(
    val username: String,
    val password: String,
    val displayName: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null
)

@Serializable
data class CloudLoginRequest(
    val username: String,
    val password: String,
    val deviceId: String? = null,
    val deviceName: String? = null
)

@Serializable
data class CloudRefreshRequest(val refreshToken: String)

@Serializable
data class CloudLogoutRequest(val refreshToken: String)

@Serializable
data class CloudResetPasswordRequest(
    val username: String,
    val method: String,
    val verificationCode: String,
    val newPassword: String
)

@Serializable
data class CloudTotpSetupResponse(
    val secret: String,
    val otpAuthUri: String,
    val accountLabel: String
)

@Serializable
data class CloudTotpEnableRequest(val code: String)

@Serializable
data class CloudTotpDisableRequest(val accountPassword: String)

@Serializable
data class CloudDeviceBindChallengeResponse(
    val challengeId: String,
    val nonceBase64: String,
    val expiresUtc: String
)

@Serializable
data class CloudDeviceBindRequest(
    val challengeId: String,
    val certificateBase64: String,
    val signatureBase64: String,
    val deviceName: String,
    val alias: String? = null
)

@Serializable
data class CloudBoundDevice(
    val deviceId: String,
    val publicId: String,
    val deviceName: String,
    val alias: String? = null,
    val fingerprint: String,
    val enabled: Boolean = true,
    val online: Boolean = false,
    val createdUtc: String? = null,
    val lastSeenUtc: String? = null,
    val boundUtc: String? = null,
    val discoveryKey: String? = null,
    val osVersionTag: String? = null,
    val motherboard: String? = null,
    val processor: String? = null,
    val macAddress: String? = null,
    val totalMemoryMb: Long? = null,
    val gpu: String? = null,
    val hardwareProfile: DeviceHardwareProfile? = null
) {
    val effectiveHardwareProfile: DeviceHardwareProfile?
        get() {
            val topLevel = DeviceHardwareProfile(
                motherboard = motherboard?.trim().orEmpty(),
                cpu = processor?.trim().orEmpty(),
                nicMac = macAddress?.trim().orEmpty(),
                totalMemoryMb = totalMemoryMb ?: 0L,
                osVersion = osVersionTag?.trim().orEmpty(),
                gpus = gpu?.trim().orEmpty()
            )
            val merged = topLevel.merging(hardwareProfile)
            return if (merged.isEmpty) null else merged
        }

    val trimmedAlias: String get() = alias?.trim().orEmpty()

    val effectiveDisplayName: String
        get() {
            if (trimmedAlias.isNotEmpty()) return trimmedAlias
            val name = deviceName.trim()
            if (name.isNotEmpty()) return name
            return if (publicId.isEmpty()) deviceId else "设备 $publicId"
        }
}

@Serializable
data class CloudUpdateDeviceAliasRequest(val alias: String)

sealed class CloudAccountException(message: String) : Exception(message) {
    class InvalidBaseUrl(val raw: String) : CloudAccountException("无效的云端服务地址：$raw")
    class NotSignedIn : CloudAccountException("尚未登录云端账号。")
    class Unauthorized(msg: String) : CloudAccountException(msg.ifEmpty { "登录凭证已失效，请重新登录。" })
    class Forbidden(msg: String) : CloudAccountException(msg.ifEmpty { "当前操作被服务端拒绝。" })
    class Conflict(msg: String) : CloudAccountException(msg.ifEmpty { "请求存在冲突，请检查后重试。" })
    class BadRequest(msg: String) : CloudAccountException(msg.ifEmpty { "请求参数不合法。" })
    class HttpError(val code: Int, msg: String) :
        CloudAccountException(msg.ifEmpty { "服务端返回错误（HTTP $code）。" })
    class Network(msg: String) : CloudAccountException(msg)
    class Decoding(msg: String) : CloudAccountException("解析服务端响应失败：$msg")
}

object CloudAccountProtocol {
    const val DEFAULT_PUBLIC_PORT: Int = 39723
    const val DEFAULT_LAN_PORT: Int = 39713
    const val FALLBACK_SERVER_HOST: String = "ccvcv.top"

    fun deriveDefaultApiBaseUrl(savedSessionUrl: String?, serverHost: String?): String {
        if (!savedSessionUrl.isNullOrBlank()) {
            val normalized = normalizeApiBaseUrl(savedSessionUrl)
            if (normalized.isNotEmpty()) return normalized
        }
        var host = (serverHost ?: "").trim()
        if (host.startsWith("https://", ignoreCase = true)) {
            host = host.substring(8)
        } else if (host.startsWith("http://", ignoreCase = true)) {
            host = host.substring(7)
        }
        host = host.trim('/')
        if (host.isNotEmpty()) {
            return if (host.contains(':')) {
                "https://$host"
            } else {
                "https://$host:$DEFAULT_PUBLIC_PORT"
            }
        }
        return "https://$FALLBACK_SERVER_HOST:$DEFAULT_PUBLIC_PORT"
    }

    fun normalizeApiBaseUrl(raw: String): String {
        val trimmed = raw.trim().trim('/')
        if (trimmed.isEmpty()) return ""

        val lower = trimmed.lowercase()
        val candidate = if (lower.startsWith("http://") || lower.startsWith("https://")) {
            trimmed
        } else {
            var explicitPort: Int? = null
            if (trimmed.startsWith("[")) {
                val closeIdx = trimmed.indexOf(']')
                if (closeIdx > 0 && closeIdx + 1 < trimmed.length && trimmed[closeIdx + 1] == ':') {
                    explicitPort = trimmed.substring(closeIdx + 2).toIntOrNull()
                }
            } else {
                val firstColon = trimmed.indexOf(':')
                val lastColon = trimmed.lastIndexOf(':')
                if (firstColon >= 0 && firstColon == lastColon) {
                    explicitPort = trimmed.substring(lastColon + 1).toIntOrNull()
                }
            }

            when {
                explicitPort != null -> {
                    val scheme = if (explicitPort == DEFAULT_LAN_PORT) "http" else "https"
                    "$scheme://$trimmed"
                }
                trimmed.contains('/') -> "https://$trimmed"
                else -> {
                    val hostPart = if (trimmed.contains(':') && !trimmed.startsWith("[")) "[$trimmed]" else trimmed
                    "https://$hostPart:$DEFAULT_PUBLIC_PORT"
                }
            }
        }

        return candidate.trimEnd('/')
    }

    fun extractServerHost(apiBaseUrl: String): String {
        val normalized = normalizeApiBaseUrl(apiBaseUrl)
        if (normalized.isEmpty()) return ""
        return runCatching { URI(normalized).host.orEmpty().trim() }.getOrDefault("")
    }

    fun formatServerAddressForInput(apiBaseUrl: String): String {
        val normalized = normalizeApiBaseUrl(apiBaseUrl)
        if (normalized.isEmpty()) return apiBaseUrl.trim()
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return apiBaseUrl.trim()
        val host = uri.host
        if (host.isNullOrEmpty()) return apiBaseUrl.trim()
        val path = uri.path.orEmpty()
        if (uri.scheme.equals("https", ignoreCase = true) &&
            uri.port == DEFAULT_PUBLIC_PORT &&
            (path.isEmpty() || path == "/")
        ) {
            return host
        }
        return normalized
    }

    fun isValidUsername(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length !in 3..32) return false
        return trimmed.all { ch ->
            (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '_' || ch == '.' || ch == '-'
        }
    }

    fun isValidPassword(raw: String): Boolean = raw.length in 8..128

    fun parseIso8601Instant(raw: String): Instant? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching { Instant.parse(trimmed) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
    }

    /**
     * Signs a device-bind challenge nonce using ECDSA P-256 + IEEE P1363 64-byte `(r || s)` format,
     * matching `IntraDesk.Internet.InternetIdentity.CreateAuthTranscript`.
     */
    fun signBindChallenge(
        identity: GeneratedDeviceIdentityCertificate,
        nonceBase64: String
    ): String {
        val nonce = try {
            Base64.getDecoder().decode(nonceBase64)
        } catch (_: IllegalArgumentException) {
            throw InterDeskProtocolException.InvalidPayload("绑定挑战 Nonce 不是有效的 Base64。")
        }
        val transcript = InternetRegistryProtocol.createAuthTranscript(
            nonce = nonce,
            deviceId = identity.deviceId,
            fingerprint = identity.fingerprint
        )
        val signature = InternetRegistryProtocol.signAuthTranscript(
            privateKeyRaw = identity.privateKeyRaw,
            transcript = transcript
        )
        return Base64.getEncoder().encodeToString(signature)
    }
}
