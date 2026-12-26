package com.interdesk.android.viewer.transport

import android.content.Context
import android.content.SharedPreferences
import com.interdesk.protocol.VideoDecoderMode
import com.interdesk.protocol.VoiceUplinkTargetMode
import com.interdesk.protocol.WindowsVirtualKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

enum class AppAppearanceMode(val rawValue: Int, val displayName: String) {
    SYSTEM(0, "跟随系统"),
    LIGHT(1, "浅色模式"),
    DARK(2, "深色模式");

    companion object {
        fun fromRaw(raw: Int): AppAppearanceMode =
            entries.firstOrNull { it.rawValue == raw } ?: SYSTEM
    }
}

enum class InternetAddressFamilyMode(val rawValue: Int, val displayName: String) {
    IPV4_ONLY(0, "仅 IPv4"),
    IPV6_ONLY(1, "仅 IPv6"),
    PREFER_IPV6(2, "IPv6 优先");

    companion object {
        fun fromRaw(raw: Int): InternetAddressFamilyMode =
            entries.firstOrNull { it.rawValue == raw } ?: PREFER_IPV6
    }
}

@Serializable
data class InternetServiceSettings(
    val enabled: Boolean = false,
    val serverHost: String = "",
    val registryPort: Int = 39720,
    val relayPort: Int = 39711,
    val addressFamilyModeRaw: Int = 2,
    val serverFingerprint: String = "",
    val assignedPublicId: String = ""
) {
    val trimmedHost: String get() = serverHost.trim()
    val addressFamilyMode: InternetAddressFamilyMode get() = InternetAddressFamilyMode.fromRaw(addressFamilyModeRaw)
    val normalizedFingerprint: String get() = normalizeHexFingerprint(serverFingerprint)
    val isConfigured: Boolean get() = trimmedHost.isNotEmpty() && registryPort in 1..65535 && relayPort in 1..65535
    val isFingerprintValid: Boolean
        get() {
            val hex = normalizedFingerprint
            return hex.length == 64 && hex.all { it in '0'..'9' || it in 'A'..'F' }
        }

    val formattedPublicId: String get() = formatPublicId(assignedPublicId)

    companion object {
        fun normalizeHexFingerprint(raw: String): String =
            raw.filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }.uppercase()

        fun formatColonFingerprint(raw: String): String =
            normalizeHexFingerprint(raw).chunked(2).joinToString(":")

        fun formatPublicId(raw: String): String {
            val digits = raw.filter { it.isDigit() }
            return when {
                digits.length == 10 -> "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6)}"
                digits.length <= 3 -> digits
                digits.length <= 6 -> "${digits.substring(0, 3)} ${digits.substring(3)}"
                else -> "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6)}"
            }
        }
    }
}

enum class VideoQualityPreset(
    val rawValue: Int,
    val displayName: String,
    val shortLabel: String,
    val targetWidth: Int,
    val targetHeight: Int
) {
    AUTO(0, "自动", "自动", 0, 0),
    ORIGINAL(1, "原画", "原画", 4096, 4096),
    ULTRA_4K(2, "极清 4K", "4K", 3840, 2160),
    QHD_2K(3, "超清 2K", "2K", 2560, 1440),
    FHD_1080P(4, "高清 1080P", "1080P", 1920, 1080),
    SMOOTH_900P(5, "流畅 900P", "900P", 1600, 900),
    FAST_768P(6, "极速 768P", "768P", 1366, 768),
    BASIC_XGA(7, "基础 XGA", "XGA", 1024, 768),
    LOW_SVGA(8, "低带宽", "低带宽", 800, 600);

    companion object {
        fun fromRaw(raw: Int): VideoQualityPreset = entries.firstOrNull { it.rawValue == raw } ?: AUTO
    }
}

enum class VideoTransportMode(val displayName: String) {
    SECURE_UDP("安全 UDP"),
    TCP_V1("TCP 视频流")
}

enum class TouchInteractionMode(val displayName: String) {
    TRACKPAD("触控板"),
    DIRECT_TOUCH("屏幕触控")
}

enum class VideoFillMode(val displayName: String) {
    ASPECT_FIT("完整显示"),
    ASPECT_FILL("铺满全屏")
}

enum class ScreenOrientationPreference(val displayName: String) {
    AUTO("跟随系统"),
    LANDSCAPE("横屏"),
    PORTRAIT("竖屏")
}

@Serializable
data class NormalizedPoint(val x: Float, val y: Float)

@Serializable
data class VirtualMouseButtonLayout(
    val leftButton: NormalizedPoint = NormalizedPoint(0.38f, 0.88f),
    val rightButton: NormalizedPoint = NormalizedPoint(0.60f, 0.88f),
    val middleButton: NormalizedPoint = NormalizedPoint(0.80f, 0.72f),
    val scrollSlider: NormalizedPoint = NormalizedPoint(0.92f, 0.72f)
)

@Serializable
data class CustomShortcutItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val modifiers: List<Int>,
    val vkCode: Int
) {
    val comboDescription: String
        get() {
            val parts = ArrayList<String>()
            if (WindowsVirtualKey.CONTROL.toInt() in modifiers) parts.add("Ctrl")
            if (WindowsVirtualKey.ALT.toInt() in modifiers) parts.add("Alt")
            if (WindowsVirtualKey.SHIFT.toInt() in modifiers) parts.add("Shift")
            if (WindowsVirtualKey.LEFT_WIN.toInt() in modifiers) parts.add("Win")
            parts.add(shortcutKeyLabel(vkCode))
            return parts.joinToString("+")
        }

    companion object {
        fun defaultItems(): List<CustomShortcutItem> = listOf(
            CustomShortcutItem("copy", "复制", listOf(WindowsVirtualKey.CONTROL.toInt()), 0x43),
            CustomShortcutItem("paste", "粘贴", listOf(WindowsVirtualKey.CONTROL.toInt()), 0x56),
            CustomShortcutItem("select_all", "全选", listOf(WindowsVirtualKey.CONTROL.toInt()), 0x41),
            CustomShortcutItem("undo", "撤销", listOf(WindowsVirtualKey.CONTROL.toInt()), 0x5A),
            CustomShortcutItem("save", "保存", listOf(WindowsVirtualKey.CONTROL.toInt()), 0x53),
            CustomShortcutItem("alt_tab", "Alt+Tab", listOf(WindowsVirtualKey.ALT.toInt()), WindowsVirtualKey.TAB.toInt()),
            CustomShortcutItem("win_d", "Win+D", listOf(WindowsVirtualKey.LEFT_WIN.toInt()), 0x44),
            CustomShortcutItem(
                "task_mgr",
                "任务管理器",
                listOf(WindowsVirtualKey.CONTROL.toInt(), WindowsVirtualKey.SHIFT.toInt()),
                WindowsVirtualKey.ESCAPE.toInt()
            )
        )

        fun shortcutKeyLabel(vkCode: Int): String = when (vkCode) {
            WindowsVirtualKey.ESCAPE.toInt() -> "Esc"
            WindowsVirtualKey.TAB.toInt() -> "Tab"
            WindowsVirtualKey.ENTER.toInt() -> "Enter"
            WindowsVirtualKey.SPACE.toInt() -> "Space"
            WindowsVirtualKey.BACKSPACE.toInt() -> "Backspace"
            WindowsVirtualKey.DELETE.toInt() -> "Del"
            WindowsVirtualKey.INSERT.toInt() -> "Ins"
            WindowsVirtualKey.HOME.toInt() -> "Home"
            WindowsVirtualKey.END.toInt() -> "End"
            WindowsVirtualKey.PAGE_UP.toInt() -> "PgUp"
            WindowsVirtualKey.PAGE_DOWN.toInt() -> "PgDn"
            WindowsVirtualKey.UP.toInt() -> "↑"
            WindowsVirtualKey.DOWN.toInt() -> "↓"
            WindowsVirtualKey.LEFT.toInt() -> "←"
            WindowsVirtualKey.RIGHT.toInt() -> "→"
            in 0x70..0x7B -> "F${vkCode - 0x6F}"
            in 0x41..0x5A -> vkCode.toChar().toString()
            in 0x30..0x39 -> vkCode.toChar().toString()
            else -> String.format("0x%02X", vkCode)
        }
    }
}

data class PreferencesSnapshot(
    val appearanceMode: AppAppearanceMode = AppAppearanceMode.SYSTEM,
    val internetSettings: InternetServiceSettings = InternetServiceSettings(),
    val defaultDecoderMode: VideoDecoderMode = VideoDecoderMode.H264_HARDWARE,
    val av1HardwareDecodeEnabled: Boolean = true,
    val defaultTargetFps: Int = 60,
    val defaultQualityPreset: VideoQualityPreset = VideoQualityPreset.AUTO,
    val defaultTransportMode: VideoTransportMode = VideoTransportMode.SECURE_UDP,
    val touchInteractionMode: TouchInteractionMode = TouchInteractionMode.TRACKPAD,
    val videoFillMode: VideoFillMode = VideoFillMode.ASPECT_FIT,
    val screenOrientation: ScreenOrientationPreference = ScreenOrientationPreference.AUTO,
    val showVirtualMouseControls: Boolean = true,
    val virtualMouseLayout: VirtualMouseButtonLayout = VirtualMouseButtonLayout(),
    val trackpadSensitivity: Float = 1.25f,
    val trackpadAccelerationEnabled: Boolean = true,
    val scrollSensitivity: Float = 1.0f,
    val mouseWheelSpeedPercent: Int = 100,
    val naturalScrollDirection: Boolean = true,
    val cursorScale: Float = 1.0f,
    val showLocalTrackpadCursor: Boolean = false,
    val autoSyncClipboard: Boolean = true,
    val imePreferDirectInput: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val remoteAudioEnabled: Boolean = false,
    val voiceUplinkTargetMode: VoiceUplinkTargetMode = VoiceUplinkTargetMode.AUTO_PREFER_VIRTUAL_MIC,
    val gamepadPassthroughEnabled: Boolean = true,
    val rustQuicEnabled: Boolean = true,
    val macHostMapsControlToCommand: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val ignoredUpdateTag: String = "",
    val customShortcuts: List<CustomShortcutItem> = CustomShortcutItem.defaultItems()
)

class AppPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("arcdeck_prefs_v1", Context.MODE_PRIVATE).also { current ->
            if (current.all.isEmpty()) {
                val legacy = context.applicationContext.getSharedPreferences("interdesk_prefs_v1", Context.MODE_PRIVATE)
                if (legacy.all.isNotEmpty()) {
                    copySharedPreferences(legacy, current)
                }
            }
        }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _state = MutableStateFlow(loadInitial())
    val state: StateFlow<PreferencesSnapshot> = _state.asStateFlow()

    val current: PreferencesSnapshot get() = _state.value

    private fun loadInitial(): PreferencesSnapshot {
        val wanJson = prefs.getString(KEY_INTERNET_SETTINGS, null)
        val wan = wanJson?.let { runCatching { json.decodeFromString<InternetServiceSettings>(it) }.getOrNull() }
            ?: InternetServiceSettings()
        val layoutJson = prefs.getString(KEY_VIRTUAL_MOUSE_LAYOUT, null)
        val layout = layoutJson?.let { runCatching { json.decodeFromString<VirtualMouseButtonLayout>(it) }.getOrNull() }
            ?: VirtualMouseButtonLayout()
        val shortcutsJson = prefs.getString(KEY_SHORTCUTS, null)
        val shortcuts = shortcutsJson?.let {
            runCatching { json.decodeFromString<List<CustomShortcutItem>>(it) }.getOrNull()
        } ?: CustomShortcutItem.defaultItems()

        return PreferencesSnapshot(
            appearanceMode = AppAppearanceMode.fromRaw(prefs.getInt(KEY_APPEARANCE_MODE, AppAppearanceMode.SYSTEM.rawValue)),
            internetSettings = wan,
            defaultDecoderMode = VideoDecoderMode.fromRaw(prefs.getInt(KEY_DECODER_MODE, VideoDecoderMode.H264_HARDWARE.rawValue))
                ?: VideoDecoderMode.H264_HARDWARE,
            av1HardwareDecodeEnabled = prefs.getBoolean(KEY_AV1_HW_DECODE, true),
            defaultTargetFps = prefs.getInt(KEY_TARGET_FPS, 60),
            defaultQualityPreset = VideoQualityPreset.fromRaw(prefs.getInt(KEY_QUALITY_PRESET, 0)),
            defaultTransportMode = VideoTransportMode.entries.getOrElse(prefs.getInt(KEY_TRANSPORT_MODE, 0)) {
                VideoTransportMode.SECURE_UDP
            },
            touchInteractionMode = TouchInteractionMode.entries.getOrElse(prefs.getInt(KEY_TOUCH_MODE, 0)) {
                TouchInteractionMode.TRACKPAD
            },
            videoFillMode = VideoFillMode.entries.getOrElse(prefs.getInt(KEY_FILL_MODE, 0)) {
                VideoFillMode.ASPECT_FIT
            },
            screenOrientation = ScreenOrientationPreference.entries.getOrElse(prefs.getInt(KEY_ORIENTATION, 0)) {
                ScreenOrientationPreference.AUTO
            },
            showVirtualMouseControls = prefs.getBoolean(KEY_SHOW_VIRTUAL_MOUSE, true),
            virtualMouseLayout = layout,
            trackpadSensitivity = prefs.getFloat(KEY_TRACKPAD_SENSITIVITY, 1.25f).coerceIn(0.5f, 2.5f),
            trackpadAccelerationEnabled = prefs.getBoolean(KEY_TRACKPAD_ACCEL, true),
            scrollSensitivity = prefs.getFloat(KEY_SCROLL_SENSITIVITY, 1.0f).coerceIn(0.5f, 2.5f),
            mouseWheelSpeedPercent = prefs.getInt(KEY_WHEEL_SPEED_PERCENT, 100).coerceIn(50, 200),
            naturalScrollDirection = prefs.getBoolean(KEY_NATURAL_SCROLL, true),
            cursorScale = prefs.getFloat(KEY_CURSOR_SCALE, 1.0f).coerceIn(0.5f, 1.6f),
            showLocalTrackpadCursor = prefs.getBoolean(KEY_SHOW_LOCAL_CURSOR, false),
            autoSyncClipboard = prefs.getBoolean(KEY_AUTO_SYNC_CLIPBOARD, true),
            imePreferDirectInput = prefs.getBoolean(KEY_IME_PREFER_DIRECT, true),
            hapticFeedbackEnabled = prefs.getBoolean(KEY_HAPTIC, true),
            remoteAudioEnabled = prefs.getBoolean(KEY_REMOTE_AUDIO, false),
            voiceUplinkTargetMode = VoiceUplinkTargetMode.fromRaw(prefs.getInt(KEY_VOICE_MODE, 0).toUByte())
                ?: VoiceUplinkTargetMode.AUTO_PREFER_VIRTUAL_MIC,
            gamepadPassthroughEnabled = prefs.getBoolean(KEY_GAMEPAD, true),
            rustQuicEnabled = prefs.getBoolean(KEY_RUST_QUIC, true),
            macHostMapsControlToCommand = prefs.getBoolean(KEY_MAC_CTRL_TO_CMD, true),
            autoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
            ignoredUpdateTag = prefs.getString(KEY_IGNORED_UPDATE_TAG, "").orEmpty(),
            customShortcuts = shortcuts
        )
    }

    fun update(transform: (PreferencesSnapshot) -> PreferencesSnapshot) {
        val next = transform(_state.value)
        _state.value = next
        persist(next)
    }

    private fun persist(s: PreferencesSnapshot) {
        prefs.edit()
            .putInt(KEY_APPEARANCE_MODE, s.appearanceMode.rawValue)
            .putString(KEY_INTERNET_SETTINGS, json.encodeToString(s.internetSettings))
            .putInt(KEY_DECODER_MODE, s.defaultDecoderMode.rawValue)
            .putBoolean(KEY_AV1_HW_DECODE, s.av1HardwareDecodeEnabled)
            .putInt(KEY_TARGET_FPS, s.defaultTargetFps)
            .putInt(KEY_QUALITY_PRESET, s.defaultQualityPreset.rawValue)
            .putInt(KEY_TRANSPORT_MODE, s.defaultTransportMode.ordinal)
            .putInt(KEY_TOUCH_MODE, s.touchInteractionMode.ordinal)
            .putInt(KEY_FILL_MODE, s.videoFillMode.ordinal)
            .putInt(KEY_ORIENTATION, s.screenOrientation.ordinal)
            .putBoolean(KEY_SHOW_VIRTUAL_MOUSE, s.showVirtualMouseControls)
            .putString(KEY_VIRTUAL_MOUSE_LAYOUT, json.encodeToString(s.virtualMouseLayout))
            .putFloat(KEY_TRACKPAD_SENSITIVITY, s.trackpadSensitivity)
            .putBoolean(KEY_TRACKPAD_ACCEL, s.trackpadAccelerationEnabled)
            .putFloat(KEY_SCROLL_SENSITIVITY, s.scrollSensitivity)
            .putInt(KEY_WHEEL_SPEED_PERCENT, s.mouseWheelSpeedPercent)
            .putBoolean(KEY_NATURAL_SCROLL, s.naturalScrollDirection)
            .putFloat(KEY_CURSOR_SCALE, s.cursorScale)
            .putBoolean(KEY_SHOW_LOCAL_CURSOR, s.showLocalTrackpadCursor)
            .putBoolean(KEY_AUTO_SYNC_CLIPBOARD, s.autoSyncClipboard)
            .putBoolean(KEY_IME_PREFER_DIRECT, s.imePreferDirectInput)
            .putBoolean(KEY_HAPTIC, s.hapticFeedbackEnabled)
            .putBoolean(KEY_REMOTE_AUDIO, s.remoteAudioEnabled)
            .putInt(KEY_VOICE_MODE, s.voiceUplinkTargetMode.rawValue.toInt())
            .putBoolean(KEY_GAMEPAD, s.gamepadPassthroughEnabled)
            .putBoolean(KEY_RUST_QUIC, s.rustQuicEnabled)
            .putBoolean(KEY_MAC_CTRL_TO_CMD, s.macHostMapsControlToCommand)
            .putBoolean(KEY_AUTO_CHECK_UPDATES, s.autoCheckUpdates)
            .putString(KEY_IGNORED_UPDATE_TAG, s.ignoredUpdateTag)
            .putString(KEY_SHORTCUTS, json.encodeToString(s.customShortcuts))
            .apply()
    }

    companion object {
        private const val KEY_APPEARANCE_MODE = "appearance_mode_v1"
        private const val KEY_INTERNET_SETTINGS = "internet_settings_v1"
        private const val KEY_DECODER_MODE = "decoder_mode"
        private const val KEY_AV1_HW_DECODE = "av1_hw_decode_v1"
        private const val KEY_TARGET_FPS = "target_fps"
        private const val KEY_QUALITY_PRESET = "quality_preset"
        private const val KEY_TRANSPORT_MODE = "transport_mode"
        private const val KEY_TOUCH_MODE = "touch_mode"
        private const val KEY_FILL_MODE = "fill_mode"
        private const val KEY_ORIENTATION = "orientation"
        private const val KEY_SHOW_VIRTUAL_MOUSE = "show_virtual_mouse"
        private const val KEY_VIRTUAL_MOUSE_LAYOUT = "virtual_mouse_layout"
        private const val KEY_TRACKPAD_SENSITIVITY = "trackpad_sensitivity"
        private const val KEY_TRACKPAD_ACCEL = "trackpad_accel"
        private const val KEY_SCROLL_SENSITIVITY = "scroll_sensitivity"
        private const val KEY_WHEEL_SPEED_PERCENT = "wheel_speed_percent"
        private const val KEY_NATURAL_SCROLL = "natural_scroll"
        private const val KEY_CURSOR_SCALE = "cursor_scale"
        private const val KEY_SHOW_LOCAL_CURSOR = "show_local_cursor"
        private const val KEY_AUTO_SYNC_CLIPBOARD = "auto_sync_clipboard"
        private const val KEY_IME_PREFER_DIRECT = "ime_prefer_direct"
        private const val KEY_HAPTIC = "haptic"
        private const val KEY_REMOTE_AUDIO = "remote_audio"
        private const val KEY_VOICE_MODE = "voice_mode"
        private const val KEY_GAMEPAD = "gamepad"
        private const val KEY_RUST_QUIC = "rust_quic"
        private const val KEY_MAC_CTRL_TO_CMD = "mac_ctrl_to_cmd"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates_v1"
        private const val KEY_IGNORED_UPDATE_TAG = "ignored_update_tag_v1"
        private const val KEY_SHORTCUTS = "custom_shortcuts_v1"

        private fun copySharedPreferences(source: SharedPreferences, dest: SharedPreferences) {
            val editor = dest.edit()
            for ((k, v) in source.all) {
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
