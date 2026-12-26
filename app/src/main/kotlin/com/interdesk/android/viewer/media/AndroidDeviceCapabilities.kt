package com.interdesk.android.viewer.media

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.view.WindowManager
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable
data class AndroidDeviceCapabilitySnapshot(
    val manufacturer: String,
    val model: String,
    val socModel: String,
    val androidVersion: String,
    val sdkInt: Int,
    val processorCount: Int,
    val physicalMemoryGb: Int,
    val screenWidthPixels: Int,
    val screenHeightPixels: Int,
    val maxRefreshRateHz: Int,
    val h264HardwareDecode: Boolean,
    val hevcHardwareDecode: Boolean,
    val av1HardwareDecode: Boolean,
    val h264DecoderName: String = "",
    val hevcDecoderName: String = "",
    val av1DecoderName: String = ""
) {
    val supportedHardwareDecodeSummary: String
        get() {
            val items = buildList {
                if (h264HardwareDecode) add("H.264")
                if (hevcHardwareDecode) add("HEVC")
                if (av1HardwareDecode) add("AV1")
            }
            return if (items.isEmpty()) "软解回退" else items.joinToString(" / ")
        }
}

/**
 * Zero-session-overhead read-only probe of Android MediaCodec hardware decoders and display refresh rate.
 */
object AndroidDeviceCapabilities {
    private const val MIME_AV1 = "video/av01"

    @Volatile
    private var cachedAv1HwDecoderName: String? = null

    @Volatile
    private var av1ProbeDone: Boolean = false

    fun findHardwareDecoderName(mimeType: String): String? {
        return runCatching {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            var fallbackNonGoogle: String? = null
            for (info in list.codecInfos) {
                if (info.isEncoder) continue
                if (!info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }) continue
                val lower = info.name.lowercase()
                val isSoftware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    info.isSoftwareOnly || !info.isHardwareAccelerated
                } else {
                    lower.startsWith("omx.google.") || lower.startsWith("c2.android.") || lower.contains(".sw.")
                }
                if (!isSoftware) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && info.isAlias) {
                        if (fallbackNonGoogle == null) fallbackNonGoogle = info.name
                    } else {
                        return@runCatching info.name
                    }
                }
            }
            fallbackNonGoogle
        }.getOrNull()
    }

    fun isAv1HardwareDecodeSupported(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        if (!av1ProbeDone) {
            cachedAv1HwDecoderName = findHardwareDecoderName(MIME_AV1)
            av1ProbeDone = true
        }
        return !cachedAv1HwDecoderName.isNullOrBlank()
    }

    fun hardwareAv1DecoderName(): String? {
        isAv1HardwareDecodeSupported()
        return cachedAv1HwDecoderName
    }

    fun probe(context: Context): AndroidDeviceCapabilitySnapshot {
        val h264Name = findHardwareDecoderName(MediaFormat.MIMETYPE_VIDEO_AVC).orEmpty()
        val hevcName = findHardwareDecoderName(MediaFormat.MIMETYPE_VIDEO_HEVC).orEmpty()
        val av1Name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hardwareAv1DecoderName().orEmpty()
        } else {
            ""
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramGb = (memInfo.totalMem / (1024.0 * 1024.0 * 1024.0)).roundToInt().coerceAtLeast(1)

        val dm = context.resources.displayMetrics
        var screenW = dm.widthPixels
        var screenH = dm.heightPixels
        var maxHz = 60
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            @Suppress("DEPRECATION")
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                context.display ?: wm?.defaultDisplay
            } else {
                wm?.defaultDisplay
            }
            if (display != null) {
                val modes = display.supportedModes
                if (modes.isNotEmpty()) {
                    maxHz = modes.maxOf { it.refreshRate.roundToInt() }.coerceAtLeast(60)
                    val cur = display.mode
                    if (cur.physicalWidth > 0 && cur.physicalHeight > 0) {
                        screenW = cur.physicalWidth
                        screenH = cur.physicalHeight
                    }
                }
            }
        }

        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty().ifBlank { Build.HARDWARE.orEmpty() }
        } else {
            Build.HARDWARE.orEmpty()
        }

        return AndroidDeviceCapabilitySnapshot(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            socModel = soc,
            androidVersion = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            processorCount = Runtime.getRuntime().availableProcessors(),
            physicalMemoryGb = ramGb,
            screenWidthPixels = screenW,
            screenHeightPixels = screenH,
            maxRefreshRateHz = maxHz,
            h264HardwareDecode = h264Name.isNotBlank(),
            hevcHardwareDecode = hevcName.isNotBlank(),
            av1HardwareDecode = av1Name.isNotBlank(),
            h264DecoderName = h264Name,
            hevcDecoderName = hevcName,
            av1DecoderName = av1Name
        )
    }
}
