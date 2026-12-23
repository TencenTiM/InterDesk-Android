package com.interdesk.android.viewer.transport

import android.os.Build
import com.interdesk.protocol.CloudAccountErrorResponse
import com.interdesk.protocol.CloudAccountException
import com.interdesk.protocol.CloudAccountProtocol
import com.interdesk.protocol.CloudAuthCapabilities
import com.interdesk.protocol.CloudAuthTokenResponse
import com.interdesk.protocol.CloudBindEmailRequest
import com.interdesk.protocol.CloudBoundDevice
import com.interdesk.protocol.CloudDeviceBindChallengeResponse
import com.interdesk.protocol.CloudDeviceBindRequest
import com.interdesk.protocol.CloudEmailCodeLoginRequest
import com.interdesk.protocol.CloudInternetBootstrapConfig
import com.interdesk.protocol.CloudLoginRequest
import com.interdesk.protocol.CloudLogoutRequest
import com.interdesk.protocol.CloudRefreshRequest
import com.interdesk.protocol.CloudRegisterRequest
import com.interdesk.protocol.CloudResetPasswordRequest
import com.interdesk.protocol.CloudSendEmailCodeRequest
import com.interdesk.protocol.CloudSendEmailCodeResult
import com.interdesk.protocol.CloudStoredSession
import com.interdesk.protocol.CloudTotpDisableRequest
import com.interdesk.protocol.CloudTotpEnableRequest
import com.interdesk.protocol.CloudTotpSetupResponse
import com.interdesk.protocol.CloudUpdateDeviceAliasRequest
import com.interdesk.protocol.CloudUserProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Full REST client for InterDesk Cloud Account API (`/api/v1/auth/` & `/api/v1/account/`)
 * with serialized Refresh Token rotation and HTTP `Date` server clock-skew compensation.
 */
class CloudAccountClient(
    private val preferences: AppPreferences,
    private val trustStore: TrustStore
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val refreshMutex = Mutex()
    @Volatile private var serverClockOffsetMs: Long = 0L

    private val _session = MutableStateFlow(trustStore.loadCloudAccountSession())
    val session: StateFlow<CloudStoredSession?> = _session.asStateFlow()

    private val _boundDevices = MutableStateFlow<List<CloudBoundDevice>>(emptyList())
    val boundDevices: StateFlow<List<CloudBoundDevice>> = _boundDevices.asStateFlow()

    private val _authCapabilities = MutableStateFlow(CloudAuthCapabilities(emailLoginEnabled = false))
    val authCapabilities: StateFlow<CloudAuthCapabilities> = _authCapabilities.asStateFlow()

    val isSignedIn: Boolean get() = _session.value != null
    val currentUser: CloudUserProfile? get() = _session.value?.user

    val controllableBoundDevices: List<CloudBoundDevice>
        get() {
            val localId = trustStore.localControllerDeviceId()
            return _boundDevices.value.filter { !it.deviceId.equals(localId, ignoreCase = true) }
        }

    fun defaultApiBaseUrl(): String = CloudAccountProtocol.deriveDefaultApiBaseUrl(
        savedSessionUrl = _session.value?.apiBaseUrl,
        serverHost = preferences.current.internetSettings.serverHost
    )

    private fun setSession(newSession: CloudStoredSession?) {
        _session.value = newSession
        trustStore.saveCloudAccountSession(newSession)
        if (newSession == null) {
            _boundDevices.value = emptyList()
        }
    }

    private fun syncedNow(): Instant = Instant.ofEpochMilli(System.currentTimeMillis() + serverClockOffsetMs)

    suspend fun loadAuthCapabilities(apiBaseUrl: String): CloudAuthCapabilities {
        val base = validateBaseUrl(apiBaseUrl)
        val caps = sendJson(
            method = "GET",
            url = "$base/api/v1/auth/capabilities",
            bodyJson = null,
            bearerToken = null,
            responseSerializer = CloudAuthCapabilities.serializer()
        )
        _authCapabilities.value = caps
        return caps
    }

    suspend fun sendEmailCode(apiBaseUrl: String, email: String, purpose: String): CloudSendEmailCodeResult {
        val base = validateBaseUrl(apiBaseUrl)
        val trimmed = email.trim()
        if (trimmed.isEmpty() || !trimmed.contains("@")) {
            throw CloudAccountException.BadRequest("请先填写有效的邮箱地址。")
        }
        val req = CloudSendEmailCodeRequest(email = trimmed, purpose = purpose)
        return sendJson(
            method = "POST",
            url = "$base/api/v1/auth/email/send-code",
            bodyJson = json.encodeToString(CloudSendEmailCodeRequest.serializer(), req),
            bearerToken = null,
            responseSerializer = CloudSendEmailCodeResult.serializer()
        )
    }

    suspend fun login(apiBaseUrl: String, username: String, password: String): CloudStoredSession {
        val base = validateBaseUrl(apiBaseUrl)
        val req = CloudLoginRequest(
            username = username.trim(),
            password = password,
            deviceId = trustStore.localControllerDeviceId(),
            deviceName = Build.MODEL
        )
        val auth = sendJson(
            method = "POST",
            url = "$base/api/v1/auth/login",
            bodyJson = json.encodeToString(CloudLoginRequest.serializer(), req),
            bearerToken = null,
            responseSerializer = CloudAuthTokenResponse.serializer()
        )
        val stored = CloudStoredSession.fromAuthResponse(base, auth)
        setSession(stored)
        runCatching { refreshBoundDevices() }
        return stored
    }

    suspend fun loginWithEmailCode(apiBaseUrl: String, email: String, code: String): CloudStoredSession {
        val base = validateBaseUrl(apiBaseUrl)
        val req = CloudEmailCodeLoginRequest(
            email = email.trim(),
            code = code.trim(),
            deviceId = trustStore.localControllerDeviceId(),
            deviceName = Build.MODEL
        )
        val auth = sendJson(
            method = "POST",
            url = "$base/api/v1/auth/email/login",
            bodyJson = json.encodeToString(CloudEmailCodeLoginRequest.serializer(), req),
            bearerToken = null,
            responseSerializer = CloudAuthTokenResponse.serializer()
        )
        val stored = CloudStoredSession.fromAuthResponse(base, auth)
        setSession(stored)
        runCatching { refreshBoundDevices() }
        return stored
    }

    suspend fun register(
        apiBaseUrl: String,
        username: String,
        password: String,
        displayName: String?
    ): CloudStoredSession {
        val base = validateBaseUrl(apiBaseUrl)
        val req = CloudRegisterRequest(
            username = username.trim(),
            password = password,
            displayName = displayName?.trim()?.ifEmpty { null },
            deviceId = trustStore.localControllerDeviceId(),
            deviceName = Build.MODEL
        )
        val auth = sendJson(
            method = "POST",
            url = "$base/api/v1/auth/register",
            bodyJson = json.encodeToString(CloudRegisterRequest.serializer(), req),
            bearerToken = null,
            responseSerializer = CloudAuthTokenResponse.serializer()
        )
        val stored = CloudStoredSession.fromAuthResponse(base, auth)
        setSession(stored)
        runCatching { refreshBoundDevices() }
        return stored
    }

    suspend fun resetPassword(
        apiBaseUrl: String,
        username: String,
        method: String,
        verificationCode: String,
        newPassword: String
    ) {
        val base = validateBaseUrl(apiBaseUrl)
        val req = CloudResetPasswordRequest(
            username = username.trim(),
            method = method,
            verificationCode = verificationCode.trim(),
            newPassword = newPassword
        )
        sendRaw(
            method = "POST",
            url = "$base/api/v1/auth/reset-password",
            bodyJson = json.encodeToString(CloudResetPasswordRequest.serializer(), req),
            bearerToken = null
        )
        val cur = _session.value
        if (cur != null && cur.user.username.equals(req.username, ignoreCase = true)) {
            setSession(null)
        }
    }

    suspend fun logout() {
        val cur = _session.value ?: return
        setSession(null)
        runCatching {
            val base = validateBaseUrl(cur.apiBaseUrl)
            val req = CloudLogoutRequest(cur.refreshToken)
            sendRaw(
                method = "POST",
                url = "$base/api/v1/auth/logout",
                bodyJson = json.encodeToString(CloudLogoutRequest.serializer(), req),
                bearerToken = null
            )
        }
    }

    suspend fun refreshProfileAndDevices() {
        if (!isSignedIn) return
        runCatching { fetchProfile() }
        runCatching { refreshBoundDevices() }
    }

    suspend fun fetchProfile(): CloudUserProfile {
        val profile = authorizedJson("GET", "api/v1/account/me", null, CloudUserProfile.serializer())
        _session.value?.let { setSession(it.copy(user = profile)) }
        return profile
    }

    suspend fun getInternetBootstrap(): CloudInternetBootstrapConfig =
        authorizedJson("GET", "api/v1/account/internet-bootstrap", null, CloudInternetBootstrapConfig.serializer())

    suspend fun refreshBoundDevices(): List<CloudBoundDevice> {
        val devices = authorizedJson(
            "GET",
            "api/v1/account/devices",
            null,
            ListSerializer(CloudBoundDevice.serializer())
        )
        _boundDevices.value = devices
        return devices
    }

    suspend fun bindCurrentDevice(alias: String? = null) {
        val identity = trustStore.localDeviceIdentityCertificate()
        val challenge = authorizedJson(
            "POST",
            "api/v1/account/devices/bind-challenge",
            "{}",
            CloudDeviceBindChallengeResponse.serializer()
        )
        val sigB64 = CloudAccountProtocol.signBindChallenge(identity, challenge.nonceBase64)
        val req = CloudDeviceBindRequest(
            challengeId = challenge.challengeId,
            certificateBase64 = Base64.getEncoder().encodeToString(identity.certificateDer),
            signatureBase64 = sigB64,
            deviceName = Build.MODEL.ifBlank { "Android" },
            alias = alias?.trim()?.ifEmpty { null }
        )
        authorizedRaw(
            "POST",
            "api/v1/account/devices/bind",
            json.encodeToString(CloudDeviceBindRequest.serializer(), req)
        )
        refreshBoundDevices()
    }

    suspend fun unbindDevice(deviceId: String) {
        val encoded = URLEncoder.encode(deviceId, "UTF-8")
        authorizedRaw("POST", "api/v1/account/devices/$encoded/unbind", "{}")
        refreshBoundDevices()
    }

    suspend fun updateDeviceAlias(deviceId: String, alias: String) {
        val encoded = URLEncoder.encode(deviceId, "UTF-8")
        val req = CloudUpdateDeviceAliasRequest(alias.trim().take(64))
        authorizedRaw(
            "PATCH",
            "api/v1/account/devices/$encoded",
            json.encodeToString(CloudUpdateDeviceAliasRequest.serializer(), req)
        )
        refreshBoundDevices()
    }

    suspend fun bindEmail(email: String, code: String): CloudUserProfile {
        val req = CloudBindEmailRequest(email.trim(), code.trim())
        val profile = authorizedJson(
            "POST",
            "api/v1/account/email/bind",
            json.encodeToString(CloudBindEmailRequest.serializer(), req),
            CloudUserProfile.serializer()
        )
        _session.value?.let { setSession(it.copy(user = profile)) }
        return profile
    }

    suspend fun setupTotp(): CloudTotpSetupResponse =
        authorizedJson("POST", "api/v1/account/totp/setup", "{}", CloudTotpSetupResponse.serializer())

    suspend fun enableTotp(code: String): CloudUserProfile {
        val req = CloudTotpEnableRequest(code.trim())
        val profile = authorizedJson(
            "POST",
            "api/v1/account/totp/enable",
            json.encodeToString(CloudTotpEnableRequest.serializer(), req),
            CloudUserProfile.serializer()
        )
        _session.value?.let { setSession(it.copy(user = profile)) }
        return profile
    }

    suspend fun disableTotp(password: String): CloudUserProfile {
        val req = CloudTotpDisableRequest(password)
        val profile = authorizedJson(
            "POST",
            "api/v1/account/totp/disable",
            json.encodeToString(CloudTotpDisableRequest.serializer(), req),
            CloudUserProfile.serializer()
        )
        _session.value?.let { setSession(it.copy(user = profile)) }
        return profile
    }

    private suspend fun ensureValidSession(forceRefresh: Boolean = false): CloudStoredSession {
        val cur = _session.value ?: throw CloudAccountException.NotSignedIn()
        if (!forceRefresh && !cur.needsAccessTokenRefresh(now = syncedNow())) {
            return cur
        }
        return refreshMutex.withLock {
            val latest = _session.value ?: throw CloudAccountException.NotSignedIn()
            if (!forceRefresh && !latest.needsAccessTokenRefresh(now = syncedNow())) {
                return@withLock latest
            }
            val base = validateBaseUrl(latest.apiBaseUrl)
            try {
                val req = CloudRefreshRequest(latest.refreshToken)
                val refreshed = sendJson(
                    method = "POST",
                    url = "$base/api/v1/auth/refresh",
                    bodyJson = json.encodeToString(CloudRefreshRequest.serializer(), req),
                    bearerToken = null,
                    responseSerializer = CloudAuthTokenResponse.serializer()
                )
                val updated = CloudStoredSession.fromAuthResponse(base, refreshed)
                setSession(updated)
                updated
            } catch (e: CloudAccountException.Unauthorized) {
                setSession(null)
                throw e
            }
        }
    }

    private suspend fun <T> authorizedJson(
        method: String,
        path: String,
        bodyJson: String?,
        serializer: KSerializer<T>
    ): T {
        val raw = authorizedRaw(method, path, bodyJson)
        return try {
            json.decodeFromString(serializer, raw)
        } catch (e: Exception) {
            throw CloudAccountException.Decoding(e.message ?: "JSON 解析失败")
        }
    }

    private suspend fun authorizedRaw(method: String, path: String, bodyJson: String?): String {
        val active = ensureValidSession(forceRefresh = false)
        val base = validateBaseUrl(active.apiBaseUrl)
        return try {
            sendRaw(method, "$base/$path", bodyJson, active.accessToken)
        } catch (_: CloudAccountException.Unauthorized) {
            val refreshed = ensureValidSession(forceRefresh = true)
            val refreshedBase = validateBaseUrl(refreshed.apiBaseUrl)
            sendRaw(method, "$refreshedBase/$path", bodyJson, refreshed.accessToken)
        }
    }

    private fun validateBaseUrl(raw: String): String {
        val normalized = CloudAccountProtocol.normalizeApiBaseUrl(raw)
        if (normalized.isEmpty()) throw CloudAccountException.InvalidBaseUrl(raw)
        val uri = runCatching { URI(normalized) }.getOrNull()
        if (uri == null || uri.host.isNullOrBlank()) throw CloudAccountException.InvalidBaseUrl(raw)
        return normalized
    }

    private suspend fun <T> sendJson(
        method: String,
        url: String,
        bodyJson: String?,
        bearerToken: String?,
        responseSerializer: KSerializer<T>
    ): T {
        val text = sendRaw(method, url, bodyJson, bearerToken)
        return try {
            json.decodeFromString(responseSerializer, text)
        } catch (e: Exception) {
            throw CloudAccountException.Decoding(e.message ?: "JSON 解析失败")
        }
    }

    private suspend fun sendRaw(
        method: String,
        url: String,
        bodyJson: String?,
        bearerToken: String?
    ): String = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection)
        try {
            if (conn is HttpsURLConnection) {
                configureSelfHostedTlsIfNeeded(conn)
            }
            conn.requestMethod = if (method == "PATCH") "POST" else method
            if (method == "PATCH") {
                conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
                runCatching {
                    val f = HttpURLConnection::class.java.getDeclaredField("method")
                    f.isAccessible = true
                    f.set(conn, "PATCH")
                }
            }
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/json")
            if (!bearerToken.isNullOrBlank()) {
                conn.setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            if (bodyJson != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { it.write(bodyJson) }
            }

            // Sync clock skew from HTTP Date header
            conn.getHeaderField("Date")?.let { dateHeader ->
                runCatching {
                    val serverInstant = ZonedDateTime.parse(dateHeader, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                    serverClockOffsetMs = serverInstant.toEpochMilli() - System.currentTimeMillis()
                }
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()

            if (code in 200..299) {
                return@withContext body
            }

            val errMsg = runCatching {
                json.decodeFromString(CloudAccountErrorResponse.serializer(), body).message.orEmpty()
            }.getOrDefault(body.take(200))

            throw when (code) {
                400 -> CloudAccountException.BadRequest(errMsg)
                401 -> CloudAccountException.Unauthorized(errMsg)
                403 -> CloudAccountException.Forbidden(errMsg)
                409 -> CloudAccountException.Conflict(errMsg)
                else -> CloudAccountException.HttpError(code, errMsg)
            }
        } catch (e: CloudAccountException) {
            throw e
        } catch (e: Exception) {
            throw CloudAccountException.Network(e.message ?: "网络连接失败")
        } finally {
            conn.disconnect()
        }
    }

    private fun configureSelfHostedTlsIfNeeded(conn: HttpsURLConnection) {
        val rawHost = conn.url.host.orEmpty().trim().removePrefix("[").removeSuffix("]")
        val pinnedHost = preferences.current.internetSettings.trimmedHost.removePrefix("[").removeSuffix("]")
        val pinnedFp = preferences.current.internetSettings.normalizedFingerprint
        val isIpHost = isIpLiteral(rawHost)
        val matchesPinnedHost = pinnedHost.isNotEmpty() && rawHost.equals(pinnedHost, ignoreCase = true)

        if (matchesPinnedHost && pinnedFp.length == 64) {
            // Known self-hosted server with 64-hex pin: allow exact pinned leaf OR standard CA chain
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    val leaf = chain.firstOrNull() ?: return
                    val actual = com.interdesk.protocol.DeviceCertificateInspector.sha256Fingerprint(leaf.encoded)
                    if (!actual.equals(pinnedFp, ignoreCase = true)) {
                        val defaultTm = javax.net.ssl.TrustManagerFactory
                            .getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
                            .apply { init(null as java.security.KeyStore?) }
                            .trustManagers.filterIsInstance<X509TrustManager>().first()
                        defaultTm.checkServerTrusted(chain, authType)
                    }
                }
            }
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(tm), SecureRandom())
            conn.sslSocketFactory = ctx.socketFactory
            conn.setHostnameVerifier { _, _ -> true }
            return
        }

        // Direct IP login to self-hosted IntraDesk.Server (e.g. https://<IP>:39723) before bootstrap pin is fetched:
        // server certs are often domain-issued (SAN lacks the IP) or self-signed, so bypass IP-SAN mismatch here.
        if (isIpHost) {
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
            }
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(null, arrayOf(tm), SecureRandom())
            conn.sslSocketFactory = ctx.socketFactory
            conn.setHostnameVerifier { _, _ -> true }
        }
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.isEmpty()) return false
        if (host.contains(':')) return true // IPv6 literal
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } && (p.toIntOrNull() in 0..255) }
    }
}
