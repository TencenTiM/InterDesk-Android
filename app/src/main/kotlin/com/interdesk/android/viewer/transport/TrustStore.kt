package com.interdesk.android.viewer.transport

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.interdesk.protocol.CloudStoredSession
import com.interdesk.protocol.DeviceCertificateInspector
import com.interdesk.protocol.DeviceHardwareProfile
import com.interdesk.protocol.DeviceIdentityCertificateGenerator
import com.interdesk.protocol.GeneratedDeviceIdentityCertificate
import com.interdesk.protocol.PortForwardRule
import com.interdesk.protocol.RemoteAppEntry
import com.interdesk.protocol.RemoteDeviceCertificateIdentity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.Base64
import java.util.UUID

@Serializable
enum class HostRouteKind(val badgeLabel: String) {
    LAN("局域网"),
    WAN_P2P("外网 P2P"),
    WAN_RELAY("外网中继")
}

@Serializable
data class SavedHostEntry(
    val name: String,
    val host: String = "",
    val port: Int = 50002,
    val publicId: String = "",
    val routeKind: HostRouteKind = HostRouteKind.LAN,
    val deviceId: String = "",
    val osVersionTag: String = "",
    val hardwareProfile: DeviceHardwareProfile? = null,
    val isFavorite: Boolean = false,
    val lastConnectedEpochMs: Long = System.currentTimeMillis()
) {
    val id: String
        get() = if (publicId.isNotEmpty() && host.isEmpty()) "wan:$publicId" else "$host:$port"
}

@Serializable
data class TrustedDeviceRecord(
    val deviceId: String,
    val deviceName: String,
    val fingerprint: String,
    val trustedAtEpochMs: Long = System.currentTimeMillis()
) {
    val id: String get() = deviceId.lowercase()
    val formattedFingerprint: String
        get() = RemoteDeviceCertificateIdentity.create(deviceId, fingerprint).formattedFingerprint
}

sealed class TrustEvaluation {
    data object Trusted : TrustEvaluation()
    data class FirstSeen(val identity: RemoteDeviceCertificateIdentity) : TrustEvaluation()
    data class FingerprintChanged(val expected: String, val actual: RemoteDeviceCertificateIdentity) : TrustEvaluation()
}

/**
 * Local secure store for TOFU peer fingerprints, ECDSA P-256 local identity certificate,
 * saved hosts, optional saved passwords, WAN registration key, cloud session, and port-forward rules.
 */
class TrustStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences("arcdeck_trust_store_v1", Context.MODE_PRIVATE).also { current ->
            if (current.all.isEmpty()) {
                val legacy = appContext.getSharedPreferences("interdesk_trust_store_v1", Context.MODE_PRIVATE)
                if (legacy.all.isNotEmpty()) {
                    val editor = current.edit()
                    for ((k, v) in legacy.all) {
                        when (v) {
                            is Boolean -> editor.putBoolean(k, v)
                            is Int -> editor.putInt(k, v)
                            is Long -> editor.putLong(k, v)
                            is Float -> editor.putFloat(k, v)
                            is String -> editor.putString(k, v)
                            is Set<*> -> @Suppress("UNCHECKED_CAST") editor.putStringSet(k, v as Set<String>)
                        }
                    }
                    editor.apply()
                }
            }
        }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()

    private val _recentHosts = MutableStateFlow(loadRecentHosts())
    val recentHosts: StateFlow<List<SavedHostEntry>> = _recentHosts.asStateFlow()

    private val _trustedDevices = MutableStateFlow(loadTrustedDevices())
    val trustedDevices: StateFlow<List<TrustedDeviceRecord>> = _trustedDevices.asStateFlow()

    // MARK: - Local Controller Identity (ECDSA P-256 X.509)

    fun localControllerDeviceId(): String = synchronized(lock) {
        val existing = prefs.getString(KEY_LOCAL_DEVICE_ID, null)
        if (existing != null && DeviceCertificateInspector.isValidDeviceId(existing)) {
            return@synchronized existing
        }
        val generated = (UUID.randomUUID().toString() + UUID.randomUUID().toString())
            .replace("-", "")
            .take(32)
            .lowercase()
        prefs.edit().putString(KEY_LOCAL_DEVICE_ID, generated).apply()
        generated
    }

    fun localDeviceIdentityCertificate(): GeneratedDeviceIdentityCertificate = synchronized(lock) {
        val deviceId = localControllerDeviceId()
        val keyB64 = prefs.getString(KEY_LOCAL_PRIV_KEY, null)
        val certB64 = prefs.getString(KEY_LOCAL_CERT_DER, null)
        if (!keyB64.isNullOrEmpty() && !certB64.isNullOrEmpty()) {
            val cached = runCatching {
                val keyRaw = Base64.getDecoder().decode(keyB64)
                val certDer = Base64.getDecoder().decode(certB64)
                val parsed = DeviceCertificateInspector.inspect(certDer, requireEcdsaKey = true)
                if (keyRaw.size == 32 && parsed.deviceId.equals(deviceId, ignoreCase = true)) {
                    GeneratedDeviceIdentityCertificate(
                        deviceId = deviceId,
                        privateKeyRaw = keyRaw,
                        certificateDer = certDer,
                        fingerprint = parsed.fingerprint
                    )
                } else null
            }.getOrNull()
            if (cached != null) return@synchronized cached
        }

        val generated = DeviceIdentityCertificateGenerator.generate(deviceId = deviceId)
        prefs.edit()
            .putString(KEY_LOCAL_PRIV_KEY, Base64.getEncoder().encodeToString(generated.privateKeyRaw))
            .putString(KEY_LOCAL_CERT_DER, Base64.getEncoder().encodeToString(generated.certificateDer))
            .apply()
        generated
    }

    // MARK: - WAN Registration Key & Cloud Account Session

    fun saveInternetRegistrationKey(key: String) = synchronized(lock) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) prefs.edit().remove(KEY_WAN_REG_KEY).apply()
        else prefs.edit().putString(KEY_WAN_REG_KEY, trimmed).apply()
    }

    fun loadInternetRegistrationKey(): String = synchronized(lock) {
        prefs.getString(KEY_WAN_REG_KEY, "").orEmpty()
    }

    fun saveCloudAccountSession(session: CloudStoredSession?) = synchronized(lock) {
        if (session == null) {
            prefs.edit().remove(KEY_CLOUD_SESSION).apply()
        } else {
            prefs.edit().putString(KEY_CLOUD_SESSION, json.encodeToString(session)).apply()
        }
    }

    fun loadCloudAccountSession(): CloudStoredSession? = synchronized(lock) {
        val raw = prefs.getString(KEY_CLOUD_SESSION, null) ?: return@synchronized null
        runCatching { json.decodeFromString<CloudStoredSession>(raw) }.getOrNull()
    }

    // MARK: - TOFU Certificate Trust

    fun evaluateTrust(identity: RemoteDeviceCertificateIdentity): TrustEvaluation = synchronized(lock) {
        val key = "trust:${identity.deviceId.lowercase()}"
        val stored = prefs.getString(key, null) ?: return@synchronized TrustEvaluation.FirstSeen(identity)
        return if (RemoteDeviceCertificateIdentity.normalizeFingerprint(stored) == identity.normalizedFingerprint) {
            TrustEvaluation.Trusted
        } else {
            TrustEvaluation.FingerprintChanged(stored, identity)
        }
    }

    fun rememberTrustedDevice(identity: RemoteDeviceCertificateIdentity, deviceName: String = "") = synchronized(lock) {
        val key = "trust:${identity.deviceId.lowercase()}"
        prefs.edit().putString(key, identity.normalizedFingerprint).apply()
        val records = loadTrustedDevices().toMutableList()
        records.removeAll { it.id == identity.deviceId.lowercase() }
        records.add(
            0,
            TrustedDeviceRecord(
                deviceId = identity.deviceId,
                deviceName = deviceName.ifEmpty { identity.deviceId },
                fingerprint = identity.normalizedFingerprint,
                trustedAtEpochMs = System.currentTimeMillis()
            )
        )
        prefs.edit().putString(KEY_TRUSTED_INDEX, json.encodeToString(records)).apply()
        _trustedDevices.value = records
    }

    fun loadTrustedDevices(): List<TrustedDeviceRecord> = synchronized(lock) {
        val raw = prefs.getString(KEY_TRUSTED_INDEX, null) ?: return@synchronized emptyList()
        runCatching { json.decodeFromString<List<TrustedDeviceRecord>>(raw) }
            .getOrDefault(emptyList())
            .sortedByDescending { it.trustedAtEpochMs }
    }

    fun removeTrustedDevice(deviceId: String) = synchronized(lock) {
        prefs.edit().remove("trust:${deviceId.lowercase()}").apply()
        val records = loadTrustedDevices().filterNot { it.id == deviceId.lowercase() }
        prefs.edit().putString(KEY_TRUSTED_INDEX, json.encodeToString(records)).apply()
        _trustedDevices.value = records
    }

    // MARK: - Passwords & Recent Hosts

    fun savePassword(password: String, hostKey: String) = synchronized(lock) {
        val key = "pwd:${hostKey.lowercase()}"
        if (password.isEmpty()) prefs.edit().remove(key).apply()
        else prefs.edit().putString(key, password).apply()
    }

    fun loadPassword(hostKey: String): String = synchronized(lock) {
        prefs.getString("pwd:${hostKey.lowercase()}", "").orEmpty()
    }

    /**
     * Saves password under the route key plus stable deviceId / WAN publicId keys so
     * DHCP or manual LAN IP changes do not lose the remembered password.
     */
    fun saveDevicePassword(
        password: String,
        hostKey: String,
        deviceId: String = "",
        publicId: String = ""
    ) = synchronized(lock) {
        if (hostKey.isNotBlank()) savePassword(password, hostKey)
        if (deviceId.isNotBlank()) savePassword(password, "dev:${deviceId.trim().lowercase()}")
        val digits = publicId.filter { it.isDigit() }
        if (digits.length == 10) savePassword(password, "wan:$digits")
    }

    fun loadDevicePassword(
        hostKey: String = "",
        deviceId: String = "",
        publicId: String = ""
    ): String = synchronized(lock) {
        if (hostKey.isNotBlank()) {
            loadPassword(hostKey).takeIf { it.isNotEmpty() }?.let { return@synchronized it }
        }
        if (deviceId.isNotBlank()) {
            loadPassword("dev:${deviceId.trim().lowercase()}").takeIf { it.isNotEmpty() }?.let { return@synchronized it }
        }
        val digits = publicId.filter { it.isDigit() }
        if (digits.length == 10) {
            loadPassword("wan:$digits").takeIf { it.isNotEmpty() }?.let { return@synchronized it }
        }
        ""
    }

    fun clearAllSavedPasswords() = synchronized(lock) {
        val editor = prefs.edit()
        for (key in prefs.all.keys) {
            if (key.startsWith("pwd:")) editor.remove(key)
        }
        editor.apply()
    }

    fun loadRecentHosts(): List<SavedHostEntry> = synchronized(lock) {
        val raw = prefs.getString(KEY_RECENT_HOSTS, null) ?: return@synchronized emptyList()
        val entries = runCatching { json.decodeFromString<List<SavedHostEntry>>(raw) }.getOrDefault(emptyList())
        deduplicateSavedHosts(entries).sortedWith(
            compareByDescending<SavedHostEntry> { it.isFavorite }
                .thenByDescending { it.lastConnectedEpochMs }
        )
    }

    fun upsertRecentHost(entry: SavedHostEntry) = synchronized(lock) {
        val hosts = loadRecentHosts().toMutableList()
        val deduped = deduplicateSavedHosts(listOf(entry) + hosts)
        saveRecentHostsInternal(deduped.take(64))
    }

    fun updateHost(updated: SavedHostEntry) = synchronized(lock) {
        val hosts = loadRecentHosts().toMutableList()
        val matching = hosts.filter { it.id == updated.id || isSameDevice(it, updated) }
        val merged = if (matching.isNotEmpty()) {
            matching.fold(updated) { acc, prev -> mergeSavedEntry(primary = acc, secondary = prev) }
        } else {
            updated
        }
        hosts.removeAll { it.id == updated.id || isSameDevice(it, updated) }
        hosts.add(0, merged)
        saveRecentHostsInternal(hosts)
    }

    private fun deduplicateSavedHosts(entries: List<SavedHostEntry>): List<SavedHostEntry> {
        val out = ArrayList<SavedHostEntry>()
        for (entry in entries) {
            val matchIndices = out.indices.filter { isSameDevice(out[it], entry) }
            if (matchIndices.isEmpty()) {
                out.add(entry)
            } else {
                var merged = entry
                for (i in matchIndices) {
                    merged = mergeSavedEntry(primary = merged, secondary = out[i])
                }
                val firstIdx = matchIndices.first()
                for (i in matchIndices.asReversed()) {
                    out.removeAt(i)
                }
                out.add(firstIdx, merged)
            }
        }
        return out
    }

    private fun mergeSavedEntry(primary: SavedHostEntry, secondary: SavedHostEntry): SavedHostEntry {
        val mergedHw = primary.hardwareProfile?.merging(secondary.hardwareProfile) ?: secondary.hardwareProfile
        return primary.copy(
            name = primary.name.ifBlank { secondary.name },
            host = primary.host.ifBlank { secondary.host },
            port = if (primary.host.isNotBlank()) primary.port else secondary.port,
            publicId = primary.publicId.filter { it.isDigit() }.ifEmpty { secondary.publicId.filter { it.isDigit() } },
            deviceId = primary.deviceId.ifBlank { secondary.deviceId },
            osVersionTag = primary.osVersionTag.ifBlank { secondary.osVersionTag },
            hardwareProfile = if (mergedHw != null && !mergedHw.isEmpty) mergedHw else null,
            isFavorite = primary.isFavorite || secondary.isFavorite,
            lastConnectedEpochMs = maxOf(primary.lastConnectedEpochMs, secondary.lastConnectedEpochMs)
        )
    }

    fun removeHost(id: String) = synchronized(lock) {
        val hosts = loadRecentHosts().filterNot { it.id == id }
        prefs.edit().remove("pwd:${id.lowercase()}").apply()
        saveRecentHostsInternal(hosts)
    }

    private fun saveRecentHostsInternal(hosts: List<SavedHostEntry>) {
        val sorted = hosts.sortedWith(
            compareByDescending<SavedHostEntry> { it.isFavorite }
                .thenByDescending { it.lastConnectedEpochMs }
        )
        prefs.edit().putString(KEY_RECENT_HOSTS, json.encodeToString(sorted)).apply()
        _recentHosts.value = sorted
    }

    private fun isSameDevice(a: SavedHostEntry, b: SavedHostEntry): Boolean {
        if (a.id.equals(b.id, ignoreCase = true)) return true
        if (a.deviceId.isNotEmpty() && b.deviceId.isNotEmpty() && a.deviceId.equals(b.deviceId, ignoreCase = true)) return true
        val pubA = a.publicId.filter { it.isDigit() }
        val pubB = b.publicId.filter { it.isDigit() }
        if (pubA.length == 10 && pubA == pubB) return true
        if (a.host.isNotBlank() && a.host.equals(b.host, ignoreCase = true) && a.port == b.port) {
            val conflictDev = a.deviceId.isNotEmpty() && b.deviceId.isNotEmpty() && !a.deviceId.equals(b.deviceId, ignoreCase = true)
            val conflictPub = pubA.length == 10 && pubB.length == 10 && pubA != pubB
            if (!conflictDev && !conflictPub) return true
        }
        return false
    }

    // MARK: - Port Forward Rules

    fun loadPortForwardRules(deviceKey: String): List<PortForwardRule> = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized emptyList()
        val raw = prefs.getString("pf_rules:${deviceKey.lowercase()}", null) ?: return@synchronized emptyList()
        runCatching { json.decodeFromString<List<PortForwardRule>>(raw) }.getOrDefault(emptyList())
    }

    fun savePortForwardRules(deviceKey: String, rules: List<PortForwardRule>) = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized
        prefs.edit().putString("pf_rules:${deviceKey.lowercase()}", json.encodeToString(rules)).apply()
    }

    // MARK: - Remote Installed Apps Cache & Pinned Quick-Launch Apps

    private val installedAppsDir = File(appContext.cacheDir, "RemoteInstalledApps").apply { mkdirs() }
    private val quickLaunchDir = File(appContext.filesDir, "QuickLaunchApps").apply { mkdirs() }

    private val _installedAppsByDevice = MutableStateFlow<Map<String, List<RemoteAppEntry>>>(emptyMap())
    val installedAppsByDevice: StateFlow<Map<String, List<RemoteAppEntry>>> = _installedAppsByDevice.asStateFlow()

    private val _quickLaunchAppsByDevice = MutableStateFlow<Map<String, List<RemoteAppEntry>>>(emptyMap())
    val quickLaunchAppsByDevice: StateFlow<Map<String, List<RemoteAppEntry>>> = _quickLaunchAppsByDevice.asStateFlow()

    private fun safeFileName(deviceKey: String): String =
        deviceKey.lowercase().replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }

    fun loadInstalledAppsCache(deviceKey: String): List<RemoteAppEntry> = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized emptyList()
        val key = safeFileName(deviceKey)
        _installedAppsByDevice.value[key]?.let { return@synchronized it }
        val f = File(installedAppsDir, "$key.json")
        val parsed = if (f.exists()) {
            runCatching { json.decodeFromString<List<RemoteAppEntry>>(f.readText()) }.getOrDefault(emptyList())
        } else emptyList()
        if (parsed.isNotEmpty()) {
            _installedAppsByDevice.value = _installedAppsByDevice.value + (key to parsed)
        }
        parsed
    }

    fun saveInstalledAppsCache(deviceKey: String, apps: List<RemoteAppEntry>) = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized
        val key = safeFileName(deviceKey)
        val sorted = apps.filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() }
        runCatching { File(installedAppsDir, "$key.json").writeText(json.encodeToString(sorted)) }
        _installedAppsByDevice.value = _installedAppsByDevice.value + (key to sorted)
    }

    fun loadQuickLaunchApps(deviceKey: String): List<RemoteAppEntry> = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized emptyList()
        val key = safeFileName(deviceKey)
        _quickLaunchAppsByDevice.value[key]?.let { return@synchronized it }
        val f = File(quickLaunchDir, "$key.json")
        val parsed = if (f.exists()) {
            runCatching { json.decodeFromString<List<RemoteAppEntry>>(f.readText()) }.getOrDefault(emptyList())
        } else emptyList()
        _quickLaunchAppsByDevice.value = _quickLaunchAppsByDevice.value + (key to parsed)
        parsed
    }

    fun saveQuickLaunchApps(deviceKey: String, apps: List<RemoteAppEntry>) = synchronized(lock) {
        if (deviceKey.isBlank()) return@synchronized
        val key = safeFileName(deviceKey)
        val deduped = apps.distinctBy { it.stableId.lowercase() }
        runCatching { File(quickLaunchDir, "$key.json").writeText(json.encodeToString(deduped)) }
        _quickLaunchAppsByDevice.value = _quickLaunchAppsByDevice.value + (key to deduped)
    }

    companion object {
        private const val KEY_LOCAL_DEVICE_ID = "local_device_id"
        private const val KEY_LOCAL_PRIV_KEY = "local_p256_priv_b64"
        private const val KEY_LOCAL_CERT_DER = "local_x509_der_b64"
        private const val KEY_WAN_REG_KEY = "wan_registration_key"
        private const val KEY_CLOUD_SESSION = "cloud_account_session_v1"
        private const val KEY_TRUSTED_INDEX = "trusted_devices_v1"
        private const val KEY_RECENT_HOSTS = "recent_hosts_v1"
    }
}

/** Local disk & memory cache for remote desktop wallpaper thumbnails. */
class DeviceWallpaperStore(context: Context) {
    private val cacheDir = File(context.applicationContext.cacheDir, "DeviceWallpapers").apply { mkdirs() }
    private val _imagesByPublicId = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val imagesByPublicId: StateFlow<Map<String, Bitmap>> = _imagesByPublicId.asStateFlow()

    init {
        preload()
    }

    fun cachedHash(publicId: String): String {
        val norm = publicId.filter { it.isDigit() }
        if (norm.isEmpty()) return ""
        val f = File(cacheDir, "$norm.hash")
        return if (f.exists()) runCatching { f.readText().trim() }.getOrDefault("") else ""
    }

    fun saveWallpaper(publicId: String, hash: String, imageData: ByteArray) {
        val norm = publicId.filter { it.isDigit() }
        if (norm.isEmpty() || imageData.isEmpty()) return
        val bmp = BitmapFactory.decodeByteArray(imageData, 0, imageData.size) ?: return
        runCatching {
            File(cacheDir, "$norm.jpg").writeBytes(imageData)
            File(cacheDir, "$norm.hash").writeText(hash)
        }
        _imagesByPublicId.value = _imagesByPublicId.value + (norm to bmp)
    }

    fun clearWallpaper(publicId: String) {
        val norm = publicId.filter { it.isDigit() }
        if (norm.isEmpty()) return
        runCatching {
            File(cacheDir, "$norm.jpg").delete()
            File(cacheDir, "$norm.hash").delete()
        }
        _imagesByPublicId.value = _imagesByPublicId.value - norm
    }

    private fun preload() {
        val map = mutableMapOf<String, Bitmap>()
        cacheDir.listFiles { _, name -> name.endsWith(".jpg") }?.forEach { file ->
            val key = file.nameWithoutExtension
            runCatching {
                val bytes = file.readBytes()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { map[key] = it }
            }
        }
        _imagesByPublicId.value = map
    }
}
