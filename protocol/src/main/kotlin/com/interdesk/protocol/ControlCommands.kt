package com.interdesk.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import kotlin.math.round

enum class VideoDecoderMode(val rawValue: Int, val displayName: String) {
    AUTO_OR_JPEG(0, "自动 / JPEG"),
    H264_HARDWARE(1, "H.264 硬解 (推荐)"),
    H264_SOFTWARE(2, "H.264 软编"),
    H265_HARDWARE(3, "H.265 / HEVC 硬解");

    companion object {
        fun fromRaw(raw: Int): VideoDecoderMode? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class RemoteMonitorDescriptor(
    val index: Int,
    val isPrimary: Boolean,
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val label: String
)

data class RemoteDisplayTopologySnapshot(
    val generation: Int,
    val activeSelection: Int,
    val monitors: List<RemoteMonitorDescriptor>
)

data class VideoCanvasInfo(
    val width: Int,
    val height: Int,
    val generation: Int
)

enum class RemoteDisplaySwitchMode(val rawValue: UByte) {
    FAILED(0u),
    PHYSICAL(1u),
    VIRTUAL(2u),
    RESTORED(3u);

    companion object {
        fun fromRaw(raw: UByte): RemoteDisplaySwitchMode? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class RemoteCursorMessageKind(val rawValue: UByte) {
    SHAPE(1u),
    STATE(2u);

    companion object {
        fun fromRaw(raw: UByte): RemoteCursorMessageKind? = entries.firstOrNull { it.rawValue == raw }
    }
}

enum class RemoteStandardCursorType(val rawValue: UByte) {
    NONE(0u),
    ARROW(1u),
    I_BEAM(2u),
    WAIT(3u),
    CROSS(4u),
    UP_ARROW(5u),
    SIZE_NWSE(6u),
    SIZE_NESW(7u),
    SIZE_WE(8u),
    SIZE_NS(9u),
    SIZE_ALL(10u),
    NO(11u),
    HAND(12u),
    APP_STARTING(13u),
    HELP(14u),
    PIN(15u),
    PERSON(16u);

    companion object {
        fun fromRaw(raw: UByte): RemoteStandardCursorType? = entries.firstOrNull { it.rawValue == raw }
    }
}

data class RemoteCursorPacket(
    val kind: RemoteCursorMessageKind,
    val standardType: RemoteStandardCursorType,
    val isVisible: Boolean,
    val isEmbeddedInVideo: Boolean,
    val cacheKey: ULong,
    val width: Int,
    val height: Int,
    val hotspotX: Int,
    val hotspotY: Int,
    val screenX: Int = 0,
    val screenY: Int = 0,
    val colorPixels: ByteArray = ByteArray(0),
    val maskBits: ByteArray = ByteArray(0)
) {
    /** Serializes the 44-byte little-endian `RemoteCursorProtocol` v1 header + optional BGRA8888 pixels. */
    fun encodePayload(): ByteArray {
        val includePixels = kind == RemoteCursorMessageKind.SHAPE && standardType == RemoteStandardCursorType.NONE
        val colorBytes = if (includePixels) colorPixels else ByteArray(0)
        val maskBytes = if (includePixels) maskBits else ByteArray(0)
        val writer = BinaryDataWriter(44 + colorBytes.size + maskBytes.size)
        writer.writeUByte(1u) // Version = 1
        writer.writeUByte(kind.rawValue)
        var flags = 0
        if (isVisible) flags = flags or 0x01
        if (isEmbeddedInVideo) flags = flags or 0x02
        writer.writeByte(flags)
        writer.writeUByte(standardType.rawValue)
        writer.writeULongLE(cacheKey)
        writer.writeIntLE(width)
        writer.writeIntLE(height)
        writer.writeIntLE(hotspotX)
        writer.writeIntLE(hotspotY)
        writer.writeIntLE(screenX)
        writer.writeIntLE(screenY)
        writer.writeIntLE(colorBytes.size)
        writer.writeIntLE(maskBytes.size)
        if (colorBytes.isNotEmpty()) writer.writeBytes(colorBytes)
        if (maskBytes.isNotEmpty()) writer.writeBytes(maskBytes)
        return writer.toByteArray()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RemoteCursorPacket) return false
        return kind == other.kind &&
            standardType == other.standardType &&
            isVisible == other.isVisible &&
            isEmbeddedInVideo == other.isEmbeddedInVideo &&
            cacheKey == other.cacheKey &&
            width == other.width &&
            height == other.height &&
            hotspotX == other.hotspotX &&
            hotspotY == other.hotspotY &&
            screenX == other.screenX &&
            screenY == other.screenY &&
            colorPixels.contentEquals(other.colorPixels) &&
            maskBits.contentEquals(other.maskBits)
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + cacheKey.hashCode()
        result = 31 * result + colorPixels.contentHashCode()
        return result
    }

    companion object {
        fun decode(payload: ByteArray): RemoteCursorPacket {
            if (payload.size < 44) throw InterDeskProtocolException.InvalidLength(payload.size)
            val reader = BinaryDataReader(payload)
            val version = reader.readUByte().toInt()
            if (version != 1) throw InterDeskProtocolException.UnsupportedVersion(version)
            val rawKind = reader.readUByte()
            val kind = RemoteCursorMessageKind.fromRaw(rawKind)
                ?: throw InterDeskProtocolException.InvalidPayload("光标消息类型无效：$rawKind")
            val flags = reader.readUByte().toInt()
            val standardType = RemoteStandardCursorType.fromRaw(reader.readUByte()) ?: RemoteStandardCursorType.NONE
            val cacheKey = reader.readULongLE()
            val width = reader.readIntLE()
            val height = reader.readIntLE()
            val hotspotX = reader.readIntLE()
            val hotspotY = reader.readIntLE()
            val screenX = reader.readIntLE()
            val screenY = reader.readIntLE()
            val colorLength = reader.readIntLE()
            val maskLength = reader.readIntLE()
            if (colorLength < 0 || colorLength > 512 * 512 * 4 ||
                maskLength < 0 || maskLength > 512 * 512 / 4 ||
                reader.remainingCount != colorLength + maskLength
            ) {
                throw InterDeskProtocolException.InvalidPayload("光标数据包像素长度无效。")
            }
            val colorPixels = reader.readBytes(colorLength)
            val maskBits = reader.readBytes(maskLength)
            return RemoteCursorPacket(
                kind = kind,
                standardType = standardType,
                isVisible = (flags and 0x01) != 0,
                isEmbeddedInVideo = (flags and 0x02) != 0,
                cacheKey = cacheKey,
                width = width,
                height = height,
                hotspotX = hotspotX,
                hotspotY = hotspotY,
                screenX = screenX,
                screenY = screenY,
                colorPixels = colorPixels,
                maskBits = maskBits
            )
        }
    }
}

data class RemoteNativeCursorBitmap(
    val width: Int,
    val height: Int,
    val widthBytes: Int,
    val planes: UShort,
    val bitsPerPixel: UShort,
    val bytes: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RemoteNativeCursorBitmap) return false
        return width == other.width &&
            height == other.height &&
            widthBytes == other.widthBytes &&
            planes == other.planes &&
            bitsPerPixel == other.bitsPerPixel &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = width
        result = 31 * result + height
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

data class RemoteNativeCursorPacket(
    val standardType: RemoteStandardCursorType,
    val isVisible: Boolean,
    val signature: ULong,
    val sourceCursorHandle: Long = 0L,
    val hotspotX: Int,
    val hotspotY: Int,
    val hostCursorWidth: Int,
    val hostCursorHeight: Int,
    val mask: RemoteNativeCursorBitmap? = null,
    val color: RemoteNativeCursorBitmap? = null
) {
    /** Serializes `RemoteNativeCursorProtocol` v3 matching Windows `Core/RemoteNativeCursorProtocol.cs`. */
    fun encodePayload(): ByteArray {
        val writer = BinaryDataWriter(64 + (mask?.bytes?.size ?: 0) + (color?.bytes?.size ?: 0))
        writer.writeUByte(3u) // Version = 3
        writer.writeUByte(standardType.rawValue)
        writer.writeBool(isVisible)
        writer.writeULongLE(signature)
        writer.writeLongLE(sourceCursorHandle)
        writer.writeIntLE(hotspotX)
        writer.writeIntLE(hotspotY)
        writer.writeIntLE(if (hostCursorWidth > 0) hostCursorWidth else 32)
        writer.writeIntLE(if (hostCursorHeight > 0) hostCursorHeight else 32)
        if (isVisible && standardType == RemoteStandardCursorType.NONE && mask != null) {
            writeBitmap(mask, writer)
            writer.writeBool(color != null)
            if (color != null) {
                writeBitmap(color, writer)
            }
        }
        return writer.toByteArray()
    }

    companion object {
        private fun writeBitmap(bitmap: RemoteNativeCursorBitmap, writer: BinaryDataWriter) {
            writer.writeIntLE(bitmap.width)
            writer.writeIntLE(bitmap.height)
            writer.writeIntLE(bitmap.widthBytes)
            writer.writeUShortLE(bitmap.planes)
            writer.writeUShortLE(bitmap.bitsPerPixel)
            writer.writeIntLE(bitmap.bytes.size)
            writer.writeBytes(bitmap.bytes)
        }

        fun decode(payload: ByteArray): RemoteNativeCursorPacket {
            if (payload.isEmpty()) throw InterDeskProtocolException.InvalidLength(payload.size)
            val reader = BinaryDataReader(payload)
            val version = reader.readUByte().toInt()
            if (version != 1 && version != 2 && version != 3) {
                throw InterDeskProtocolException.UnsupportedVersion(version)
            }
            var standardType = RemoteStandardCursorType.NONE
            var isVisible = true
            if (version >= 2) {
                standardType = RemoteStandardCursorType.fromRaw(reader.readUByte()) ?: RemoteStandardCursorType.NONE
                isVisible = reader.readBool()
            }
            val signature = reader.readULongLE()
            val sourceHandle = reader.readLongLE()
            val hotspotX = reader.readIntLE()
            val hotspotY = reader.readIntLE()
            var hostWidth = 32
            var hostHeight = 32
            if (version >= 3) {
                hostWidth = reader.readIntLE()
                hostHeight = reader.readIntLE()
            }
            var mask: RemoteNativeCursorBitmap? = null
            var color: RemoteNativeCursorBitmap? = null
            if (isVisible && standardType == RemoteStandardCursorType.NONE) {
                mask = readBitmap(reader)
                val hasColor = reader.readBool()
                if (hasColor) {
                    color = readBitmap(reader)
                }
            }
            if (hostWidth <= 0 && mask != null && mask.width > 0) {
                hostWidth = mask.width
                hostHeight = mask.height
            }
            return RemoteNativeCursorPacket(
                standardType = standardType,
                isVisible = isVisible,
                signature = signature,
                sourceCursorHandle = sourceHandle,
                hotspotX = hotspotX,
                hotspotY = hotspotY,
                hostCursorWidth = hostWidth,
                hostCursorHeight = hostHeight,
                mask = mask,
                color = color
            )
        }

        private fun readBitmap(reader: BinaryDataReader): RemoteNativeCursorBitmap {
            val width = reader.readIntLE()
            val height = reader.readIntLE()
            val widthBytes = reader.readIntLE()
            val planes = reader.readUShortLE()
            val bpp = reader.readUShortLE()
            val length = reader.readIntLE()
            if (width <= 0 || width > 512 || height <= 0 || height > 512 ||
                widthBytes <= 0 || length <= 0 || length > 4 * 1024 * 1024
            ) {
                throw InterDeskProtocolException.InvalidPayload("原生光标位图元数据无效。")
            }
            val bytes = reader.readBytes(length)
            return RemoteNativeCursorBitmap(width, height, widthBytes, planes, bpp, bytes)
        }
    }
}

data class RemoteDisplaySwitchResult(
    val requestId: Int,
    val mode: RemoteDisplaySwitchMode,
    val width: Int,
    val height: Int,
    val message: String
)

/** DPI scaling metadata reported by Windows Host (`Core/RemoteDisplayProtocol.cs`, cmd `195`). */
data class RemoteDisplayDpiScaleState(
    val supported: Boolean,
    val currentPercent: Int,
    val recommendedPercent: Int,
    val supportedPercents: List<Int>
)

/** Wheel speed scaling policy matching Windows `Network/ExtendedMouseProtocol.cs` (`50%..200%`). */
object ExtendedMouseWheelPolicy {
    const val MIN_SPEED_PERCENT: Int = 50
    const val MAX_SPEED_PERCENT: Int = 200
    const val DEFAULT_SPEED_PERCENT: Int = 100

    fun clampSpeedPercent(speedPercent: Int): Int =
        speedPercent.coerceIn(MIN_SPEED_PERCENT, MAX_SPEED_PERCENT)

    fun scaleWheelDelta(delta: Int, speedPercent: Int): Int {
        if (delta == 0) return 0
        val clamped = clampSpeedPercent(speedPercent)
        if (clamped == DEFAULT_SPEED_PERCENT) return delta
        val scaled = round(delta.toDouble() * clamped.toDouble() / 100.0)
        if (scaled == 0.0) return if (delta > 0) 1 else -1
        if (scaled >= Int.MAX_VALUE.toDouble()) return Int.MAX_VALUE
        if (scaled <= Int.MIN_VALUE.toDouble()) return Int.MIN_VALUE
        return scaled.toInt()
    }
}

/** Xbox 360-layout gamepad state matching Windows `Network/GamepadProtocol.cs` (cmd `210`). */
data class GamepadStatePacket(
    val slot: UByte,
    val buttons: UShort = 0u,
    val leftTrigger: UByte = 0u,
    val rightTrigger: UByte = 0u,
    val thumbLX: Short = 0,
    val thumbLY: Short = 0,
    val thumbRX: Short = 0,
    val thumbRY: Short = 0
) {
    companion object {
        fun neutral(slot: UByte): GamepadStatePacket = GamepadStatePacket(slot = slot)
    }
}

object GamepadCapabilityFlags {
    const val VIGEM_READY: UByte = 0x01u
    const val RUMBLE_SUPPORTED: UByte = 0x02u
}

/**
 * Structured hardware configuration profile reported by remote hosts (`cmd = 214/215/216` on TCP 50002
 * and optional `hardwareProfile` JSON object in Cloud Account `/api/v1/account/devices`).
 */
@Serializable
data class DeviceHardwareProfile(
    val motherboard: String = "",
    val cpu: String = "",
    val nicMac: String = "",
    val totalMemoryMb: Long = 0L,
    val osVersion: String = "",
    val gpus: String = ""
) {
    val isEmpty: Boolean
        get() = motherboard.isBlank() &&
            cpu.isBlank() &&
            nicMac.isBlank() &&
            totalMemoryMb <= 0L &&
            osVersion.isBlank() &&
            gpus.isBlank()

    val formattedTotalMemory: String
        get() {
            if (totalMemoryMb <= 0L) return ""
            val gb = totalMemoryMb / 1024.0
            val nearestInt = round(gb)
            return if (kotlin.math.abs(gb - nearestInt) < 0.1 && nearestInt >= 1.0) {
                "${nearestInt.toLong()} GB"
            } else {
                String.format(java.util.Locale.US, "%.1f GB", gb)
            }
        }

    fun merging(fallback: DeviceHardwareProfile?): DeviceHardwareProfile {
        if (fallback == null) return this
        return DeviceHardwareProfile(
            motherboard = motherboard.trim().ifEmpty { fallback.motherboard.trim() },
            cpu = cpu.trim().ifEmpty { fallback.cpu.trim() },
            nicMac = nicMac.trim().ifEmpty { fallback.nicMac.trim() },
            totalMemoryMb = if (totalMemoryMb > 0L) totalMemoryMb else fallback.totalMemoryMb,
            osVersion = osVersion.trim().ifEmpty { fallback.osVersion.trim() },
            gpus = gpus.trim().ifEmpty { fallback.gpus.trim() }
        )
    }
}

/**
 * Installed remote application descriptor (`cmd = 217/218/219/220` on TCP 50002).
 */
@Serializable
data class RemoteAppEntry(
    val id: String = "",
    val name: String = "",
    val launchTarget: String = "",
    val arguments: String = "",
    val iconPngBase64: String = ""
) {
    val stableId: String get() = id.ifBlank { launchTarget.ifBlank { name } }
}

@Serializable
data class LaunchRemoteAppRequest(
    val id: String = "",
    val launchTarget: String = "",
    val arguments: String = ""
)

/** Messages pushed by Windows/macOS server over the authenticated 50002 TLS control stream. */
sealed class ControlServerEvent {
    data class TargetOsInfo(val osInfo: String) : ControlServerEvent()
    data class LegacyTopologyJson(val json: String) : ControlServerEvent()
    data class Capability(val code: UByte) : ControlServerEvent()
    data class DisplaySwitchResult(val result: RemoteDisplaySwitchResult) : ControlServerEvent()
    data class RefreshRateHz(val hz: Int) : ControlServerEvent()
    data class DpiScaleState(val state: RemoteDisplayDpiScaleState) : ControlServerEvent()
    data class GamepadCapability(val flags: UByte) : ControlServerEvent()
    data class GamepadRumble(
        val slot: UByte,
        val largeMotor: UByte,
        val smallMotor: UByte,
        val ledNumber: UByte
    ) : ControlServerEvent()
    data class HardwareProfile(val profile: DeviceHardwareProfile) : ControlServerEvent()
    data class InstalledApps(val apps: List<RemoteAppEntry>) : ControlServerEvent()
    data class Pong(val sequence: Int, val clientTimestamp: Long) : ControlServerEvent()
    data class TicketResponse(
        val requestId: Int,
        val purpose: SecureChannelPurpose,
        val tickets: List<String>
    ) : ControlServerEvent()
    data class CanvasChanged(val info: VideoCanvasInfo) : ControlServerEvent()
    data class StreamV2EnableResult(val accepted: Boolean) : ControlServerEvent()
    data class HdrToSdrState(val effective: Boolean) : ControlServerEvent()
    data class DisplayTopology(val snapshot: RemoteDisplayTopologySnapshot) : ControlServerEvent()
    data class CursorPacket(val payload: ByteArray) : ControlServerEvent() {
        override fun equals(other: Any?): Boolean =
            other is CursorPacket && payload.contentEquals(other.payload)
        override fun hashCode(): Int = payload.contentHashCode()
    }
    data class NativeCursorPacket(val payload: ByteArray) : ControlServerEvent() {
        override fun equals(other: Any?): Boolean =
            other is NativeCursorPacket && payload.contentEquals(other.payload)
        override fun hashCode(): Int = payload.contentHashCode()
    }
    data class PowerOrSessionEvent(val eventKind: UByte) : ControlServerEvent()
    data class BandwidthProbeChunk(
        val probeSessionId: Int,
        val chunkIndex: UByte,
        val isFinal: Boolean,
        val payloadLength: Int
    ) : ControlServerEvent()
    data class BandwidthProbeAck(
        val probeSessionId: Int,
        val scheduledTargetBps: Long,
        val scheduledCeilingBps: Long
    ) : ControlServerEvent()
    data object ServerAv1Capability : ControlServerEvent()
    data object ServerUpdateComplete : ControlServerEvent()
    data object ServerUpdating : ControlServerEvent()
    data object ServerDisconnected : ControlServerEvent()
    data class IgnoredPayloadCommand(val cmd: UByte) : ControlServerEvent()
}

/** Client -> Server binary command builders for TCP 50002. */
object ControlCommandEncoder {
    fun mouseMove(x: Float, y: Float): ByteArray = pointerCommand(0u, x, y)
    fun mouseLeftDown(x: Float, y: Float): ByteArray = pointerCommand(1u, x, y)
    fun mouseLeftUp(x: Float, y: Float): ByteArray = pointerCommand(2u, x, y)
    fun mouseRightDown(x: Float, y: Float): ByteArray = pointerCommand(3u, x, y)
    fun mouseRightUp(x: Float, y: Float): ByteArray = pointerCommand(4u, x, y)
    fun mouseMiddleDown(x: Float, y: Float): ByteArray = pointerCommand(8u, x, y)
    fun mouseMiddleUp(x: Float, y: Float): ByteArray = pointerCommand(9u, x, y)
    fun mouseXButton1Down(x: Float, y: Float): ByteArray = pointerCommand(205u, x, y)
    fun mouseXButton1Up(x: Float, y: Float): ByteArray = pointerCommand(206u, x, y)
    fun mouseXButton2Down(x: Float, y: Float): ByteArray = pointerCommand(207u, x, y)
    fun mouseXButton2Up(x: Float, y: Float): ByteArray = pointerCommand(208u, x, y)

    fun mouseHorizontalWheel(delta: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(209u)
        writer.writeIntLE(delta)
        return writer.toByteArray()
    }

    /** Toggles remote host privacy black-screen overlay (`RemotePrivacyScreenProtocol`, cmd `198`). */
    fun setPrivacyScreenEnabled(enabled: Boolean): ByteArray =
        byteArrayOf(198.toByte(), if (enabled) 1 else 0)

    /** Sends a UTF-8 Unicode text burst directly to the remote input injector (`UnicodeTextInputProtocol`, cmd `189`). */
    fun unicodeText(text: String): ByteArray? {
        if (text.isEmpty()) return null
        val utf8 = text.toByteArray(StandardCharsets.UTF_8)
        if (utf8.isEmpty() || utf8.size > 4096) return null
        val writer = BinaryDataWriter(5 + utf8.size)
        writer.writeUByte(189u)
        writer.writeIntLE(utf8.size)
        writer.writeBytes(utf8)
        return writer.toByteArray()
    }

    fun enableRefreshRate(): ByteArray = byteArrayOf(191.toByte())
    fun enableDpiScale(): ByteArray = byteArrayOf(194.toByte())

    /** Requests DPI scaling change on Windows Host (`ClientSetDpiScaleCommand`, cmd `196`). */
    fun setDpiScale(targetPercent: Int, flags: UByte = 0u): ByteArray {
        val writer = BinaryDataWriter(6)
        writer.writeUByte(196u)
        writer.writeIntLE(targetPercent)
        writer.writeUByte(flags)
        return writer.toByteArray()
    }

    /** Reports Xbox 360 gamepad state (`GamepadProtocol`, cmd `210`, 14 bytes total). */
    fun gamepadState(state: GamepadStatePacket): ByteArray {
        val writer = BinaryDataWriter(14)
        writer.writeUByte(210u)
        writer.writeUByte(state.slot)
        writer.writeUShortLE(state.buttons)
        writer.writeUByte(state.leftTrigger)
        writer.writeUByte(state.rightTrigger)
        writer.writeShortLE(state.thumbLX)
        writer.writeShortLE(state.thumbLY)
        writer.writeShortLE(state.thumbRX)
        writer.writeShortLE(state.thumbRY)
        return writer.toByteArray()
    }

    /** Plugs or unplugs a virtual gamepad slot on the remote host (`GamepadProtocol`, cmd `211`). */
    fun gamepadPlug(slot: UByte, plugged: Boolean): ByteArray =
        byteArrayOf(211.toByte(), slot.toByte(), if (plugged) 1 else 0)

    private fun pointerCommand(cmd: UByte, x: Float, y: Float): ByteArray {
        val writer = BinaryDataWriter(9)
        writer.writeUByte(cmd)
        writer.writeFloatLE(x.coerceIn(0f, 1f))
        writer.writeFloatLE(y.coerceIn(0f, 1f))
        return writer.toByteArray()
    }

    fun keyDown(vkCode: UByte): ByteArray = byteArrayOf(5, vkCode.toByte())
    fun keyUp(vkCode: UByte): ByteArray = byteArrayOf(6, vkCode.toByte())

    fun mouseWheel(delta: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(7u)
        writer.writeIntLE(delta)
        return writer.toByteArray()
    }

    fun setTargetFps(fps: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(10u)
        writer.writeIntLE(fps)
        return writer.toByteArray()
    }

    fun setTargetSize(width: Int, height: Int): ByteArray {
        val writer = BinaryDataWriter(9)
        writer.writeUByte(11u)
        writer.writeIntLE(width)
        writer.writeIntLE(height)
        return writer.toByteArray()
    }

    fun setDecoderMode(mode: VideoDecoderMode): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(12u)
        writer.writeIntLE(mode.rawValue)
        return writer.toByteArray()
    }

    fun selectMonitor(index: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(13u)
        writer.writeIntLE(index)
        return writer.toByteArray()
    }

    fun setSuppressCapturedCursor(suppress: Boolean): ByteArray =
        byteArrayOf(14, if (suppress) 1 else 0)

    fun setBlockLocalInput(blocked: Boolean): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(15u)
        writer.writeIntLE(if (blocked) 1 else 0)
        return writer.toByteArray()
    }

    fun setHostCursorHidden(hidden: Boolean): ByteArray =
        byteArrayOf(35, if (hidden) 1 else 0)

    fun setCaptureMode(mode: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(16u)
        writer.writeIntLE(mode)
        return writer.toByteArray()
    }

    fun setRemoteCursorSync(enabled: Boolean): ByteArray =
        byteArrayOf(17, if (enabled) 1 else 0)

    fun setNativeCursorSync(enabled: Boolean): ByteArray =
        byteArrayOf(19, if (enabled) 1 else 0)

    /** Required immediately after authentication so the server activates control ownership. */
    fun activateSession(): ByteArray = byteArrayOf(18)

    fun sendCtrlAltDel(): ByteArray = byteArrayOf(20)
    fun lockComputer(): ByteArray = byteArrayOf(21)
    fun restartComputer(): ByteArray = byteArrayOf(22)
    fun shutdownComputer(): ByteArray = byteArrayOf(23)

    fun requestDisplaySwitch(requestId: Int, width: Int, height: Int, forceVirtual: Boolean = false): ByteArray {
        val writer = BinaryDataWriter(13)
        writer.writeUByte(if (forceVirtual) 29u else 27u)
        writer.writeIntLE(requestId)
        writer.writeIntLE(width)
        writer.writeIntLE(height)
        return writer.toByteArray()
    }

    fun requestDisplayRestore(requestId: Int): ByteArray {
        val writer = BinaryDataWriter(5)
        writer.writeUByte(28u)
        writer.writeIntLE(requestId)
        return writer.toByteArray()
    }

    fun setVideoAdaptiveEnabled(enabled: Boolean): ByteArray =
        byteArrayOf(116, 1, if (enabled) 1 else 0)

    /**
     * Sends `VideoAdaptiveProtocol.ClientVideoTuningCommand` (`cmd = 176`, v2, 15 bytes total)
     * matching Windows `Core/VideoAdaptiveProtocol.cs:WriteVideoTuningPayload`.
     */
    fun setVideoTuning(lockTargetFps: Boolean, highRefresh: Boolean = false): ByteArray {
        val writer = BinaryDataWriter(15)
        writer.writeUByte(176u)
        writer.writeUByte(2u)
        writer.writeUByte(if (highRefresh) 96u else 88u)
        writer.writeUShortLE(if (highRefresh) 80u else 110u)
        writer.writeUByte(if (highRefresh) 200u else 120u)
        writer.writeUShortLE(120u)
        writer.writeUShortLE(if (highRefresh) 240u else 360u)
        writer.writeUByte(if (highRefresh) 3u else 5u)
        writer.writeUShortLE(if (highRefresh) 45u else 60u)
        writer.writeUByte(24u)
        writer.writeUByte(if (lockTargetFps) 1u else 0u)
        return writer.toByteArray()
    }

    /**
     * Sends `VideoAdaptiveProtocol.ClientFeedbackCommand` (`cmd = 119`, 46B) or
     * `ClientFeedbackWindowCommand` (`cmd = 166`, 62B when `receiverEpoch` and `sampleSequence` are provided).
     */
    fun videoAdaptiveFeedback(
        peerRttMs: Int,
        receiveBitrateBps: Long,
        receiveQueueDepth: Int = 0,
        droppedFramesDelta: Long = 0,
        decodeLatencyMs: Int = 4,
        presentedFps: Int,
        latestFrameAgeMs: Int = 4,
        packetLossPercent: Double,
        receiverEpoch: Long? = null,
        sampleSequence: Long? = null
    ): ByteArray {
        val safeRtt = peerRttMs.coerceIn(0, 60_000)
        val safeBitrate = receiveBitrateBps.coerceIn(0L, 1_000_000_000L)
        val safeQueue = receiveQueueDepth.coerceIn(0, 1024)
        val safeDropped = droppedFramesDelta.coerceIn(0L, 1_000_000L)
        val safeDecode = decodeLatencyMs.coerceIn(0, 60_000)
        val safeFps = presentedFps.coerceIn(0, 1000)
        val safeAge = latestFrameAgeMs.coerceIn(0, 60_000)
        val safeLoss = if (packetLossPercent.isFinite()) packetLossPercent.coerceIn(0.0, 100.0) else 0.0
        val extended = receiverEpoch != null && sampleSequence != null && receiverEpoch > 0L && sampleSequence > 0L

        val writer = BinaryDataWriter(if (extended) 62 else 46)
        writer.writeUByte(if (extended) 166u else 119u)
        writer.writeUByte(1u)
        writer.writeIntLE(safeRtt)
        writer.writeLongLE(safeBitrate)
        writer.writeIntLE(safeQueue)
        writer.writeLongLE(safeDropped)
        writer.writeIntLE(safeDecode)
        writer.writeIntLE(safeFps)
        writer.writeIntLE(safeAge)
        writer.writeDoubleLE(safeLoss)
        if (extended) {
            writer.writeLongLE(receiverEpoch!!)
            writer.writeLongLE(sampleSequence!!)
        }
        return writer.toByteArray()
    }

    fun enableUdpVideoRepair(): ByteArray = byteArrayOf(161.toByte())

    fun udpVideoNack(frameId: Int, missingSlices: List<UShort>): ByteArray? {
        if (frameId <= 0 || missingSlices.isEmpty()) return null
        val limited = missingSlices.take(32)
        val writer = BinaryDataWriter(7 + limited.size * 2)
        writer.writeUByte(163u)
        writer.writeUByte(1u)
        writer.writeIntLE(frameId)
        writer.writeUByte(limited.size.toUByte())
        for (slice in limited) {
            writer.writeUShortLE(slice)
        }
        return writer.toByteArray()
    }

    fun bandwidthProbeRequest(reason: UByte, probeSessionId: Int): ByteArray {
        val writer = BinaryDataWriter(7)
        writer.writeUByte(170u)
        writer.writeUByte(1u)
        writer.writeUByte(reason)
        writer.writeIntLE(probeSessionId)
        return writer.toByteArray()
    }

    fun bandwidthProbeResult(
        probeSessionId: Int,
        measuredCapacityBps: Long,
        probeDurationMs: Int,
        minRttMs: Int,
        reason: UByte
    ): ByteArray {
        val writer = BinaryDataWriter(23)
        writer.writeUByte(172u)
        writer.writeUByte(1u)
        writer.writeIntLE(probeSessionId)
        writer.writeLongLE(maxOf(200_000L, measuredCapacityBps))
        writer.writeIntLE(maxOf(1, probeDurationMs))
        writer.writeIntLE(maxOf(1, minRttMs))
        writer.writeUByte(reason)
        return writer.toByteArray()
    }

    fun ping(sequence: Int, clientTimestamp: Long): ByteArray {
        val writer = BinaryDataWriter(14)
        writer.writeUByte(117u)
        writer.writeUByte(1u)
        writer.writeIntLE(sequence)
        writer.writeLongLE(clientTimestamp)
        return writer.toByteArray()
    }

    fun requestKeyFrame(): ByteArray = byteArrayOf(123, 1)

    fun setVideoStreamV2Enabled(enabled: Boolean): ByteArray =
        byteArrayOf(125, 1, if (enabled) 1 else 0)

    fun syncKeyboardLockState(mask: UByte): ByteArray =
        byteArrayOf(135.toByte(), 1, (mask.toInt() and 0x07).toByte())

    fun controllerIdentity(deviceId: String, deviceName: String): ByteArray {
        val writer = BinaryDataWriter()
        writer.writeUByte(137u)
        writer.writeUByte(1u)
        writer.writeLen32String(deviceId, maxBytes = 256)
        writer.writeLen32String(deviceName, maxBytes = 512)
        return writer.toByteArray()
    }

    fun enableDisplayTopology(): ByteArray = byteArrayOf(186.toByte())

    fun requestHardwareProfile(): ByteArray = byteArrayOf(215.toByte())

    fun requestInstalledApps(): ByteArray = byteArrayOf(218.toByte())

    fun launchRemoteApp(request: LaunchRemoteAppRequest): ByteArray {
        val jsonBytes = Json.encodeToString(LaunchRemoteAppRequest.serializer(), request)
            .toByteArray(StandardCharsets.UTF_8)
        val writer = BinaryDataWriter(6 + jsonBytes.size)
        writer.writeUByte(220u)
        writer.writeUByte(1u)
        writer.writeIntLE(jsonBytes.size)
        writer.writeBytes(jsonBytes)
        return writer.toByteArray()
    }

    fun enableAv1Decode(): ByteArray = byteArrayOf(222.toByte())

    fun gracefulDisconnect(): ByteArray = byteArrayOf(255.toByte())
}

/**
 * Strictly framed Server -> Client stream parser for TCP 50002.
 * Consumes exact payload lengths for every server command so the TCP stream never desynchronizes.
 */
object ControlServerEventParser {
    private val hardwareJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    val singleByteCapabilities: Set<UByte> = setOf(
        105u, 106u, 107u, 108u, 109u, 111u, 113u, 115u, 124u, 127u,
        134u, 136u, 138u, 144u, 145u, 146u, 150u, 151u, 153u, 155u,
        157u, 159u, 160u, 162u, 164u, 165u, 169u, 175u, 185u,
        188u, 190u, 193u, 199u, 214u, 217u
    )

    suspend fun readNextEvent(stream: AsyncByteReader): ControlServerEvent {
        val cmd = stream.readUByte()

        if (cmd in singleByteCapabilities) {
            return ControlServerEvent.Capability(cmd)
        }

        return when (cmd.toInt()) {
            97, 99 -> ControlServerEvent.TargetOsInfo(stream.readDotNetString(maxBytes = 4096))
            98 -> ControlServerEvent.LegacyTopologyJson(stream.readDotNetString(maxBytes = 65_536))

            110 -> {
                val length = stream.readIntLE()
                if (length < 44 || length > 2_000_000) {
                    throw InterDeskProtocolException.InvalidLength(length)
                }
                ControlServerEvent.CursorPacket(stream.readExactly(length))
            }

            112 -> {
                val length = stream.readIntLE()
                if (length < 1 || length > 4_000_000) {
                    throw InterDeskProtocolException.InvalidLength(length)
                }
                ControlServerEvent.NativeCursorPacket(stream.readExactly(length))
            }

            114 -> {
                val reqId = stream.readIntLE()
                val rawMode = stream.readUByte()
                val mode = RemoteDisplaySwitchMode.fromRaw(rawMode)
                    ?: throw InterDeskProtocolException.InvalidPayload("显示切换结果模式无效：$rawMode")
                val width = stream.readIntLE()
                val height = stream.readIntLE()
                val message = stream.readLen32String(maxBytes = 4096)
                ControlServerEvent.DisplaySwitchResult(
                    RemoteDisplaySwitchResult(reqId, mode, width, height, message)
                )
            }

            118 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val seq = stream.readIntLE()
                val ts = stream.readLongLE()
                ControlServerEvent.Pong(seq, ts)
            }

            121 -> {
                val reqId = stream.readIntLE()
                val rawPurpose = stream.readUByte()
                val purpose = SecureChannelPurpose.fromRaw(rawPurpose)
                    ?: throw InterDeskProtocolException.InvalidPayload("票据响应通道用途无效：$rawPurpose")
                val count = stream.readIntLE()
                if (count < 0 || count > SecureControlProtocol.MAXIMUM_TICKET_COUNT_PER_PURPOSE) {
                    throw InterDeskProtocolException.InvalidLength(count)
                }
                val tickets = ArrayList<String>(count)
                repeat(count) {
                    tickets.add(stream.readLen32String(maxBytes = 1024))
                }
                ControlServerEvent.TicketResponse(reqId, purpose, tickets)
            }

            122 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val width = stream.readIntLE()
                val height = stream.readIntLE()
                val generation = stream.readIntLE()
                ControlServerEvent.CanvasChanged(VideoCanvasInfo(width, height, generation))
            }

            126 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                ControlServerEvent.StreamV2EnableResult(stream.readBool())
            }

            129 -> {
                // P2pControlActivationResponse: UInt64 reqId, Bool accepted, Guid(16B), UInt8 ticketLen, bytes
                stream.readULongLE()
                stream.readBool()
                stream.readGuid()
                val ticketLen = stream.readUByte().toInt()
                if (ticketLen > 0) stream.readExactly(ticketLen)
                ControlServerEvent.IgnoredPayloadCommand(cmd)
            }

            131, 133 -> {
                // P2pControlCommitResponse / FallbackResponse: Guid(16B), Bool accepted
                stream.readGuid()
                stream.readBool()
                ControlServerEvent.IgnoredPayloadCommand(cmd)
            }

            149 -> ControlServerEvent.HdrToSdrState(stream.readBool())

            171 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val probeId = stream.readIntLE()
                val chunkIdx = stream.readUByte()
                val isFinal = stream.readUByte().toInt() != 0
                stream.readLongLE()
                val len = stream.readIntLE()
                if (len < 0 || len > 2 * 1024 * 1024) {
                    throw InterDeskProtocolException.InvalidLength(len)
                }
                if (len > 0) stream.readExactly(len)
                ControlServerEvent.BandwidthProbeChunk(probeId, chunkIdx, isFinal, len)
            }

            173 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val probeId = stream.readIntLE()
                val targetBps = stream.readLongLE()
                val ceilingBps = stream.readLongLE()
                ControlServerEvent.BandwidthProbeAck(probeId, targetBps, ceilingBps)
            }

            187 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val generation = stream.readIntLE()
                val activeSelection = stream.readIntLE()
                val count = stream.readIntLE()
                if (count < 0 || count > 16) throw InterDeskProtocolException.InvalidLength(count)
                val monitors = ArrayList<RemoteMonitorDescriptor>(count)
                repeat(count) {
                    val index = stream.readIntLE()
                    val isPrimary = stream.readBool()
                    val left = stream.readIntLE()
                    val top = stream.readIntLE()
                    val width = stream.readIntLE()
                    val height = stream.readIntLE()
                    val label = stream.readLen32String(maxBytes = 256)
                    monitors.add(RemoteMonitorDescriptor(index, isPrimary, left, top, width, height, label))
                }
                ControlServerEvent.DisplayTopology(
                    RemoteDisplayTopologySnapshot(generation, activeSelection, monitors)
                )
            }

            192 -> ControlServerEvent.RefreshRateHz(stream.readIntLE())

            195 -> {
                val supported = stream.readBool()
                val currentPercent = stream.readIntLE()
                val recommendedPercent = stream.readIntLE()
                val count = stream.readIntLE()
                if (count < 0 || count > 16) throw InterDeskProtocolException.InvalidLength(count)
                val percents = ArrayList<Int>(count)
                repeat(count) {
                    percents.add(stream.readIntLE())
                }
                ControlServerEvent.DpiScaleState(
                    RemoteDisplayDpiScaleState(supported, currentPercent, recommendedPercent, percents)
                )
            }

            212 -> {
                val slot = stream.readUByte()
                val large = stream.readUByte()
                val small = stream.readUByte()
                val led = stream.readUByte()
                ControlServerEvent.GamepadRumble(slot, large, small, led)
            }

            213 -> ControlServerEvent.GamepadCapability(stream.readUByte())
            216 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val len = stream.readIntLE()
                if (len < 2 || len > 16_384) throw InterDeskProtocolException.InvalidLength(len)
                val jsonBytes = stream.readExactly(len)
                val profile = runCatching {
                    hardwareJson.decodeFromString(
                        DeviceHardwareProfile.serializer(),
                        String(jsonBytes, StandardCharsets.UTF_8)
                    )
                }.getOrDefault(DeviceHardwareProfile())
                ControlServerEvent.HardwareProfile(profile)
            }
            219 -> {
                val ver = stream.readUByte().toInt()
                if (ver != 1) throw InterDeskProtocolException.UnsupportedVersion(ver)
                val len = stream.readIntLE()
                if (len < 2 || len > 4 * 1024 * 1024) throw InterDeskProtocolException.InvalidLength(len)
                val jsonBytes = stream.readExactly(len)
                val apps = runCatching {
                    hardwareJson.decodeFromString(
                        ListSerializer(RemoteAppEntry.serializer()),
                        String(jsonBytes, StandardCharsets.UTF_8)
                    )
                }.getOrDefault(emptyList())
                ControlServerEvent.InstalledApps(apps)
            }
            221 -> ControlServerEvent.ServerAv1Capability
            251 -> ControlServerEvent.PowerOrSessionEvent(stream.readUByte())
            252 -> ControlServerEvent.ServerUpdateComplete
            253 -> ControlServerEvent.ServerUpdating
            254, 255 -> ControlServerEvent.ServerDisconnected
            else -> ControlServerEvent.Capability(cmd)
        }
    }
}

// MARK: - Host (Server) Side TCP 50002 Event Encoder & Client Command Parser

object ControlServerEventEncoder {
    fun targetOsInfo(osInfo: String): ByteArray {
        val writer = BinaryDataWriter(64)
        writer.writeUByte(99u)
        writer.writeDotNetString(osInfo)
        return writer.toByteArray()
    }

    fun capability(code: UByte): ByteArray = byteArrayOf(code.toByte())

    fun pong(sequence: Int, clientTimestamp: Long): ByteArray {
        val writer = BinaryDataWriter(14)
        writer.writeUByte(118u)
        writer.writeUByte(1u)
        writer.writeIntLE(sequence)
        writer.writeLongLE(clientTimestamp)
        return writer.toByteArray()
    }

    fun canvasChanged(info: VideoCanvasInfo): ByteArray {
        val writer = BinaryDataWriter(14)
        writer.writeUByte(122u)
        writer.writeUByte(1u)
        writer.writeIntLE(info.width)
        writer.writeIntLE(info.height)
        writer.writeIntLE(info.generation)
        return writer.toByteArray()
    }

    fun streamV2EnableResult(accepted: Boolean): ByteArray =
        byteArrayOf(126, 1, if (accepted) 1 else 0)

    fun hdrToSdrState(effective: Boolean): ByteArray =
        byteArrayOf(149.toByte(), if (effective) 1 else 0)

    fun displaySwitchResult(result: RemoteDisplaySwitchResult): ByteArray {
        val writer = BinaryDataWriter(64)
        writer.writeUByte(114u)
        writer.writeIntLE(result.requestId)
        writer.writeUByte(result.mode.rawValue)
        writer.writeIntLE(result.width)
        writer.writeIntLE(result.height)
        writer.writeLen32String(result.message, maxBytes = 4096)
        return writer.toByteArray()
    }

    fun displayTopology(snapshot: RemoteDisplayTopologySnapshot): ByteArray {
        val writer = BinaryDataWriter(64 + snapshot.monitors.size * 48)
        writer.writeUByte(187u)
        writer.writeUByte(1u)
        writer.writeIntLE(snapshot.generation)
        writer.writeIntLE(snapshot.activeSelection)
        writer.writeIntLE(snapshot.monitors.size)
        for (m in snapshot.monitors) {
            writer.writeIntLE(m.index)
            writer.writeBool(m.isPrimary)
            writer.writeIntLE(m.left)
            writer.writeIntLE(m.top)
            writer.writeIntLE(m.width)
            writer.writeIntLE(m.height)
            writer.writeLen32String(m.label, maxBytes = 256)
        }
        return writer.toByteArray()
    }

    fun cursorPacket(packet: RemoteCursorPacket): ByteArray {
        val payload = packet.encodePayload()
        val writer = BinaryDataWriter(5 + payload.size)
        writer.writeUByte(110u)
        writer.writeIntLE(payload.size)
        writer.writeBytes(payload)
        return writer.toByteArray()
    }

    fun nativeCursorPacket(packet: RemoteNativeCursorPacket): ByteArray {
        val payload = packet.encodePayload()
        val writer = BinaryDataWriter(5 + payload.size)
        writer.writeUByte(112u)
        writer.writeIntLE(payload.size)
        writer.writeBytes(payload)
        return writer.toByteArray()
    }

    fun serverDisconnected(): ByteArray = byteArrayOf(255.toByte())
}

sealed class ControlClientCommand {
    data class MouseMove(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseLeftDown(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseLeftUp(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseRightDown(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseRightUp(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseMiddleDown(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseMiddleUp(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseXButton1Down(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseXButton1Up(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseXButton2Down(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseXButton2Up(val x: Float, val y: Float) : ControlClientCommand()
    data class MouseHorizontalWheel(val delta: Int) : ControlClientCommand()
    data class UnicodeText(val text: String) : ControlClientCommand()
    data class SetPrivacyScreenEnabled(val enabled: Boolean) : ControlClientCommand()
    data class KeyDown(val vkCode: UByte) : ControlClientCommand()
    data class KeyUp(val vkCode: UByte) : ControlClientCommand()
    data class MouseWheel(val delta: Int) : ControlClientCommand()
    data class SetTargetFps(val fps: Int) : ControlClientCommand()
    data class SetTargetSize(val width: Int, val height: Int) : ControlClientCommand()
    data class SetDecoderMode(val mode: Int) : ControlClientCommand()
    data class SelectMonitor(val index: Int) : ControlClientCommand()
    data class SetSuppressCapturedCursor(val suppress: Boolean) : ControlClientCommand()
    data class SetBlockLocalInput(val blocked: Boolean) : ControlClientCommand()
    data class SetCaptureMode(val mode: Int) : ControlClientCommand()
    data class SetRemoteCursorSync(val enabled: Boolean) : ControlClientCommand()
    data object ActivateSession : ControlClientCommand()
    data class SetNativeCursorSync(val enabled: Boolean) : ControlClientCommand()
    data object CtrlAltDel : ControlClientCommand()
    data object LockComputer : ControlClientCommand()
    data object RestartComputer : ControlClientCommand()
    data object ShutdownComputer : ControlClientCommand()
    data class RequestDisplaySwitch(
        val requestId: Int,
        val width: Int,
        val height: Int,
        val forceVirtual: Boolean
    ) : ControlClientCommand()
    data class RequestDisplayRestore(val requestId: Int) : ControlClientCommand()
    data class SetHostCursorHidden(val hidden: Boolean) : ControlClientCommand()
    data class SetVideoAdaptiveEnabled(val enabled: Boolean) : ControlClientCommand()
    data class Ping(val sequence: Int, val clientTimestamp: Long) : ControlClientCommand()
    data class TicketRequest(
        val requestId: Int,
        val purpose: SecureChannelPurpose,
        val count: Int
    ) : ControlClientCommand()
    data object RequestKeyFrame : ControlClientCommand()
    data class SetVideoStreamV2Enabled(val enabled: Boolean) : ControlClientCommand()
    data class SyncKeyboardLockState(val mask: UByte) : ControlClientCommand()
    data class ControllerIdentity(val deviceId: String, val deviceName: String) : ControlClientCommand()
    data object QueryHdrToSdr : ControlClientCommand()
    data class SetHdrToSdr(val enabled: Boolean) : ControlClientCommand()
    data object EnableDisplayTopology : ControlClientCommand()
    data class CustomBandwidthLimit(val limit: Int) : ControlClientCommand()
    data object GracefulDisconnect : ControlClientCommand()
    data class Ignored(val cmd: UByte) : ControlClientCommand()
}

object ControlClientCommandParser {
    suspend fun readNextCommand(stream: AsyncByteReader): ControlClientCommand {
        val cmd = stream.readUByte()
        return when (cmd.toInt()) {
            0 -> ControlClientCommand.MouseMove(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            1 -> ControlClientCommand.MouseLeftDown(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            2 -> ControlClientCommand.MouseLeftUp(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            3 -> ControlClientCommand.MouseRightDown(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            4 -> ControlClientCommand.MouseRightUp(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            5, 33 -> ControlClientCommand.KeyDown(stream.readUByte())
            6, 34 -> ControlClientCommand.KeyUp(stream.readUByte())
            7 -> ControlClientCommand.MouseWheel(stream.readIntLE())
            8 -> ControlClientCommand.MouseMiddleDown(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            9 -> ControlClientCommand.MouseMiddleUp(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            10 -> ControlClientCommand.SetTargetFps(stream.readIntLE())
            11 -> ControlClientCommand.SetTargetSize(stream.readIntLE(), stream.readIntLE())
            12 -> ControlClientCommand.SetDecoderMode(stream.readIntLE())
            13 -> ControlClientCommand.SelectMonitor(stream.readIntLE())
            14 -> ControlClientCommand.SetSuppressCapturedCursor(stream.readBool())
            15 -> ControlClientCommand.SetBlockLocalInput(stream.readIntLE() != 0)
            16 -> ControlClientCommand.SetCaptureMode(stream.readIntLE())
            17 -> ControlClientCommand.SetRemoteCursorSync(stream.readBool())
            18 -> ControlClientCommand.ActivateSession
            19 -> ControlClientCommand.SetNativeCursorSync(stream.readBool())
            20 -> ControlClientCommand.CtrlAltDel
            21 -> ControlClientCommand.LockComputer
            22 -> ControlClientCommand.RestartComputer
            23 -> ControlClientCommand.ShutdownComputer
            27, 29 -> ControlClientCommand.RequestDisplaySwitch(
                requestId = stream.readIntLE(),
                width = stream.readIntLE(),
                height = stream.readIntLE(),
                forceVirtual = cmd.toInt() == 29
            )
            28 -> ControlClientCommand.RequestDisplayRestore(stream.readIntLE())
            35 -> ControlClientCommand.SetHostCursorHidden(stream.readBool())
            116 -> {
                stream.readUByte()
                ControlClientCommand.SetVideoAdaptiveEnabled(stream.readBool())
            }
            117 -> {
                stream.readUByte()
                ControlClientCommand.Ping(stream.readIntLE(), stream.readLongLE())
            }
            119 -> {
                stream.readExactly(45)
                ControlClientCommand.Ignored(cmd)
            }
            120 -> {
                val reqId = stream.readIntLE()
                val rawPurpose = stream.readUByte()
                val count = stream.readIntLE()
                val purpose = SecureChannelPurpose.fromRaw(rawPurpose)
                    ?: throw InterDeskProtocolException.InvalidPayload("票据请求通道用途无效：$rawPurpose")
                ControlClientCommand.TicketRequest(reqId, purpose, count)
            }
            123 -> {
                stream.readUByte()
                ControlClientCommand.RequestKeyFrame
            }
            125 -> {
                stream.readUByte()
                ControlClientCommand.SetVideoStreamV2Enabled(stream.readBool())
            }
            128 -> {
                stream.readULongLE()
                ControlClientCommand.Ignored(cmd)
            }
            130, 132 -> {
                stream.readGuid()
                ControlClientCommand.Ignored(cmd)
            }
            135 -> {
                stream.readUByte()
                ControlClientCommand.SyncKeyboardLockState(stream.readUByte())
            }
            137 -> {
                stream.readUByte()
                val deviceId = stream.readLen32String(maxBytes = 256)
                val deviceName = stream.readLen32String(maxBytes = 512)
                ControlClientCommand.ControllerIdentity(deviceId, deviceName)
            }
            147 -> ControlClientCommand.QueryHdrToSdr
            148 -> ControlClientCommand.SetHdrToSdr(stream.readBool())
            161 -> ControlClientCommand.Ignored(cmd)
            163 -> {
                stream.readUByte()
                stream.readIntLE()
                val count = stream.readUByte().toInt()
                if (count > 0) stream.readExactly(count * 2)
                ControlClientCommand.Ignored(cmd)
            }
            166 -> {
                stream.readExactly(61)
                ControlClientCommand.Ignored(cmd)
            }
            170 -> {
                stream.readExactly(6)
                ControlClientCommand.Ignored(cmd)
            }
            172 -> {
                stream.readExactly(22)
                ControlClientCommand.Ignored(cmd)
            }
            174 -> ControlClientCommand.CustomBandwidthLimit(stream.readIntLE())
            176 -> {
                stream.readExactly(14)
                ControlClientCommand.Ignored(cmd)
            }
            186 -> ControlClientCommand.EnableDisplayTopology
            189 -> {
                val utf8Len = stream.readIntLE()
                if (utf8Len < 1 || utf8Len > 4096) {
                    throw InterDeskProtocolException.InvalidLength(utf8Len)
                }
                val bytes = stream.readExactly(utf8Len)
                val text = runCatching { decodeStrictUtf8(bytes) }.getOrNull()
                if (text.isNullOrEmpty()) ControlClientCommand.Ignored(cmd)
                else ControlClientCommand.UnicodeText(text)
            }
            191, 194 -> ControlClientCommand.Ignored(cmd)
            196 -> {
                stream.readExactly(5)
                ControlClientCommand.Ignored(cmd)
            }
            197 -> {
                stream.readExactly(17)
                ControlClientCommand.Ignored(cmd)
            }
            198 -> ControlClientCommand.SetPrivacyScreenEnabled(stream.readBool())
            205 -> ControlClientCommand.MouseXButton1Down(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            206 -> ControlClientCommand.MouseXButton1Up(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            207 -> ControlClientCommand.MouseXButton2Down(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            208 -> ControlClientCommand.MouseXButton2Up(
                java.lang.Float.intBitsToFloat(stream.readIntLE()),
                java.lang.Float.intBitsToFloat(stream.readIntLE())
            )
            209 -> ControlClientCommand.MouseHorizontalWheel(stream.readIntLE())
            210 -> {
                stream.readExactly(13)
                ControlClientCommand.Ignored(cmd)
            }
            211 -> {
                stream.readExactly(2)
                ControlClientCommand.Ignored(cmd)
            }
            255 -> ControlClientCommand.GracefulDisconnect
            else -> ControlClientCommand.Ignored(cmd)
        }
    }
}
