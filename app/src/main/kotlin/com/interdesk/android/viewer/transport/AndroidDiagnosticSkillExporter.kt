package com.interdesk.android.viewer.transport

import android.content.Context
import android.os.Process
import com.interdesk.android.viewer.AppCoordinator
import com.interdesk.android.viewer.BuildConfig
import com.interdesk.android.viewer.media.AndroidDeviceCapabilities
import com.interdesk.android.viewer.media.AndroidDeviceCapabilitySnapshot
import com.interdesk.rustcore.InterDeskCore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One-click redacted Diagnostic Skill ZIP exporter (`InterDesk-Diagnostic-Skill-yyyyMMdd-HHmmss.zip`),
 * matching the cross-platform InterDesk Diagnostic Skill bundle structure and redaction rules.
 */
object AndroidDiagnosticSkillExporter {
    private val emailRegex = Regex("""\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b""")
    private val bearerRegex = Regex("""(?i)\bBearer\s+[A-Za-z0-9\-._~+/]+=*""")
    private val secretKvRegex = Regex(
        """(?i)\b(password|passwd|pwd|token|secret|cookie|authorization|apikey|api_key|clientpassword|connectionpwd|privatekey|registrationkey)\s*([=:])\s*([^\s,;&|"']+)"""
    )

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    @Serializable
    private data class PreferencesDiagSnapshot(
        val defaultDecoderMode: String,
        val av1HardwareDecodePreferred: Boolean,
        val defaultQualityPreset: String,
        val defaultTargetFps: Int,
        val defaultTransportMode: String,
        val rustQuicEnabled: Boolean,
        val remoteAudioEnabled: Boolean
    )

    @Serializable
    private data class InternetDiagSnapshot(
        val enabled: Boolean,
        val configured: Boolean,
        val statusLabel: String,
        val serverHost: String,
        val registryPort: Int,
        val relayPort: Int,
        val onlineDeviceCount: Int,
        val localPublicIdPresent: Boolean
    )

    @Serializable
    private data class EnvironmentDiagSnapshot(
        val exportedAtIso8601: String,
        val platform: String,
        val appVersion: String,
        val versionCode: Int,
        val rustCoreAvailable: Boolean,
        val rustProtocolVersion: Int,
        val device: AndroidDeviceCapabilitySnapshot,
        val preferences: PreferencesDiagSnapshot,
        val internetState: InternetDiagSnapshot,
        val cloudAccountSignedIn: Boolean,
        val trustedDeviceCount: Int
    )

    fun scrubSensitiveText(input: String): String {
        var text = emailRegex.replace(input, "[REDACTED_EMAIL]")
        text = bearerRegex.replace(text, "Bearer [REDACTED_TOKEN]")
        text = secretKvRegex.replace(text) { m ->
            "${m.groupValues[1]}${m.groupValues[2]}[REDACTED]"
        }
        return text
    }

    fun exportDiagnosticSkillZip(context: Context, coordinator: AppCoordinator): File {
        val now = Date()
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
        val isoUtc = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(now)

        val caps = AndroidDeviceCapabilities.probe(context)
        val prefs = coordinator.preferences.current
        val wan = prefs.internetSettings
        val wanState = coordinator.wanRegistry.state.value
        val wanStatusLabel = when (wanState) {
            is WanRegistryConnectionState.Online -> "Online"
            is WanRegistryConnectionState.Connecting -> "Connecting"
            is WanRegistryConnectionState.Failed -> "Failed(${wanState.message})"
            is WanRegistryConnectionState.Disabled -> "Disabled"
            is WanRegistryConnectionState.Unconfigured -> "Unconfigured"
        }
        val onlineCount = coordinator.wanRegistry.onlineDevices.value.size
        val cloudSignedIn = coordinator.cloudAccount.session.value != null
        val trustedCount = coordinator.trustStore.trustedDevices.value.size

        val env = EnvironmentDiagSnapshot(
            exportedAtIso8601 = isoUtc,
            platform = "Android",
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            rustCoreAvailable = InterDeskCore.isFfiAvailable,
            rustProtocolVersion = if (InterDeskCore.isFfiAvailable) InterDeskCore.protocolVersion else 0,
            device = caps,
            preferences = PreferencesDiagSnapshot(
                defaultDecoderMode = prefs.defaultDecoderMode.name,
                av1HardwareDecodePreferred = prefs.av1HardwareDecodeEnabled,
                defaultQualityPreset = prefs.defaultQualityPreset.displayName,
                defaultTargetFps = prefs.defaultTargetFps,
                defaultTransportMode = prefs.defaultTransportMode.displayName,
                rustQuicEnabled = prefs.rustQuicEnabled,
                remoteAudioEnabled = prefs.remoteAudioEnabled
            ),
            internetState = InternetDiagSnapshot(
                enabled = wan.enabled,
                configured = wan.isConfigured,
                statusLabel = wanStatusLabel,
                serverHost = wan.trimmedHost,
                registryPort = wan.registryPort,
                relayPort = wan.relayPort,
                onlineDeviceCount = onlineCount,
                localPublicIdPresent = wan.assignedPublicId.isNotBlank()
            ),
            cloudAccountSignedIn = cloudSignedIn,
            trustedDeviceCount = trustedCount
        )

        val cleanEnvJson = scrubSensitiveText(prettyJson.encodeToString(env))
        val cleanLogTail = scrubSensitiveText(captureOwnProcessLogcatTail(maxLines = 400))

        val rawMarkdown = buildString {
            appendLine("# ArcDeck Android Diagnostic Skill Bundle")
            appendLine()
            appendLine("> Generated at `$isoUtc` — Sensitive credentials, emails, and tokens have been automatically redacted.")
            appendLine()
            appendLine("## 1. Client & Device Environment")
            appendLine("- **App Version**: `${BuildConfig.VERSION_NAME}` (versionCode `${BuildConfig.VERSION_CODE}`)")
            appendLine("- **Device / SoC**: `${caps.manufacturer} ${caps.model}` · `${caps.socModel}`")
            appendLine("- **Android OS**: `Android ${caps.androidVersion}` (API `${caps.sdkInt}`)")
            appendLine("- **CPU / RAM**: `${caps.processorCount}` cores · `${caps.physicalMemoryGb} GB`")
            appendLine("- **Display**: `${caps.screenWidthPixels}×${caps.screenHeightPixels}` @ `${caps.maxRefreshRateHz}Hz`")
            appendLine("- **Rust Core FFI**: `${if (env.rustCoreAvailable) "Available (v${env.rustProtocolVersion})" else "Unavailable"}`")
            appendLine()
            appendLine("## 2. MediaCodec Hardware Decode Matrix")
            appendLine("- **H.264 Hardware Decode**: `${caps.h264HardwareDecode}` (`${caps.h264DecoderName.ifBlank { "none" }}`)")
            appendLine("- **HEVC (H.265) Hardware Decode**: `${caps.hevcHardwareDecode}` (`${caps.hevcDecoderName.ifBlank { "none" }}`)")
            appendLine("- **AV1 (`CodecFlag = 9`) Hardware Decode**: `${caps.av1HardwareDecode}` (`${caps.av1DecoderName.ifBlank { "none" }}`)")
            appendLine("- **AV1 Handshake Preference (`cmd = 221/222`)**: `${if (prefs.av1HardwareDecodeEnabled) "Enabled" else "Disabled"}`")
            appendLine("- **Default Decoder / Quality / FPS / Transport**: `${prefs.defaultDecoderMode.name}` · `${prefs.defaultQualityPreset.displayName}` · `${prefs.defaultTargetFps} FPS` · `${prefs.defaultTransportMode.displayName}`")
            appendLine()
            appendLine("## 3. Signaling & Network Status")
            appendLine("- **WAN Service**: `$wanStatusLabel`")
            appendLine("- **Server Endpoint**: `${if (wan.trimmedHost.isBlank()) "(none)" else "${wan.trimmedHost}:${wan.registryPort}/${wan.relayPort}"}`")
            appendLine("- **Online Directory Count**: `$onlineCount`")
            appendLine("- **Cloud Account Signed In**: `$cloudSignedIn`")
            appendLine("- **TOFU Trusted Devices**: `$trustedCount`")
            appendLine()
            appendLine("## 4. Files Included")
            appendLine("- `DIAGNOSTIC_SKILL.md` — Structured overview for rapid AI/engineering triage.")
            appendLine("- `environment.json` — Machine-readable snapshot of device, codec capabilities, and preferences.")
            appendLine("- `logs/app-logcat-tail.log` — Redacted last 400 lines of current ArcDeck process logs.")
        }
        val cleanMarkdown = scrubSensitiveText(rawMarkdown)

        val diagDir = File(context.cacheDir, "diagnostics").apply { mkdirs() }
        diagDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name.endsWith(".zip")) old.delete()
        }
        val outFile = File(diagDir, "ArcDeck-Diagnostic-Skill-$stamp.zip")
        ZipOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { zos ->
            fun writeEntry(name: String, content: String) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
            writeEntry("DIAGNOSTIC_SKILL.md", cleanMarkdown)
            writeEntry("environment.json", cleanEnvJson)
            writeEntry("logs/app-logcat-tail.log", cleanLogTail)
        }
        return outFile
    }

    private fun captureOwnProcessLogcatTail(maxLines: Int): String {
        return runCatching {
            val pid = Process.myPid()
            val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-t", maxLines.toString(), "--pid=$pid")
                .redirectErrorStream(true)
                .start()
            val text = proc.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
            proc.waitFor()
            text.ifBlank { "(no recent process logs captured)" }
        }.getOrElse { err ->
            "(failed to capture process logcat: ${err.message})"
        }
    }
}
