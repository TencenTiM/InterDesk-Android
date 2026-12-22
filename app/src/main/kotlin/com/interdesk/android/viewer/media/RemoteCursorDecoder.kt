package com.interdesk.android.viewer.media

import android.graphics.Bitmap
import com.interdesk.protocol.RemoteCursorPacket
import com.interdesk.protocol.RemoteNativeCursorBitmap
import com.interdesk.protocol.RemoteNativeCursorPacket
import com.interdesk.protocol.RemoteStandardCursorType
import java.nio.ByteBuffer

data class RemoteCursorVisual(
    val id: ULong = 1uL,
    val standardType: RemoteStandardCursorType = RemoteStandardCursorType.ARROW,
    val customBitmap: Bitmap? = null,
    val pixelWidth: Int = 32,
    val pixelHeight: Int = 32,
    val logicalWidth: Int = 32,
    val logicalHeight: Int = 32,
    val hotspotX: Float = 0f,
    val hotspotY: Float = 0f,
    val isVisible: Boolean = true
) {
    val effectiveLogicalWidth: Int get() = if (logicalWidth > 0) logicalWidth else pixelWidth.coerceAtLeast(1)
    val effectiveLogicalHeight: Int get() = if (logicalHeight > 0) logicalHeight else pixelHeight.coerceAtLeast(1)

    companion object {
        val DEFAULT_ARROW = RemoteCursorVisual()
    }
}

/**
 * Decodes Windows/macOS cursor payloads (`cmd = 110` BGRA8888 & `cmd = 112` Win32 mask/color bitmaps)
 * into Android ARGB_8888 Bitmaps for 0ms local single-pointer rendering.
 * Uses `copyPixelsFromBuffer` on premultiplied RGBA bytes to avoid double-premultiplication dark halos.
 */
object RemoteCursorDecoder {

    fun decodeBgraBitmap(width: Int, height: Int, bgraBytes: ByteArray): Bitmap? {
        if (width <= 0 || height <= 0 || width > 512 || height > 512) return null
        val pixelCount = width * height
        if (bgraBytes.size < pixelCount * 4) return null
        val rgba = ByteArray(pixelCount * 4)
        var i = 0
        val totalBytes = pixelCount * 4
        while (i < totalBytes) {
            val b = bgraBytes[i]
            val g = bgraBytes[i + 1]
            val r = bgraBytes[i + 2]
            val a = bgraBytes[i + 3]
            rgba[i] = r
            rgba[i + 1] = g
            rgba[i + 2] = b
            rgba[i + 3] = a
            i += 4
        }
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.isPremultiplied = true
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
        return bmp
    }

    fun fromCursorPacket(packet: RemoteCursorPacket, cache: MutableMap<ULong, Bitmap>): RemoteCursorVisual? {
        if (!packet.isVisible) {
            return RemoteCursorVisual(id = packet.cacheKey, isVisible = false)
        }
        if (packet.standardType != RemoteStandardCursorType.NONE) {
            val w = packet.width.coerceAtLeast(24)
            val h = packet.height.coerceAtLeast(24)
            return RemoteCursorVisual(
                id = packet.cacheKey,
                standardType = packet.standardType,
                customBitmap = null,
                pixelWidth = w,
                pixelHeight = h,
                logicalWidth = w,
                logicalHeight = h,
                hotspotX = packet.hotspotX.toFloat(),
                hotspotY = packet.hotspotY.toFloat(),
                isVisible = true
            )
        }
        val cached = cache[packet.cacheKey] ?: decodeBgraBitmap(packet.width, packet.height, packet.colorPixels)?.also {
            if (cache.size > 48) cache.clear()
            cache[packet.cacheKey] = it
        }
        val w = packet.width.coerceAtLeast(1)
        val h = packet.height.coerceAtLeast(1)
        return RemoteCursorVisual(
            id = packet.cacheKey,
            standardType = RemoteStandardCursorType.NONE,
            customBitmap = cached,
            pixelWidth = w,
            pixelHeight = h,
            logicalWidth = w,
            logicalHeight = h,
            hotspotX = packet.hotspotX.toFloat(),
            hotspotY = packet.hotspotY.toFloat(),
            isVisible = true
        )
    }

    fun fromNativeCursorPacket(packet: RemoteNativeCursorPacket, cache: MutableMap<ULong, Bitmap>): RemoteCursorVisual {
        if (!packet.isVisible) {
            return RemoteCursorVisual(id = packet.signature, isVisible = false)
        }
        val logW = packet.hostCursorWidth.coerceAtLeast(0)
        val logH = packet.hostCursorHeight.coerceAtLeast(0)
        if (packet.standardType != RemoteStandardCursorType.NONE) {
            val w = if (logW > 0) logW else 32
            val h = if (logH > 0) logH else 32
            return RemoteCursorVisual(
                id = packet.signature,
                standardType = packet.standardType,
                customBitmap = null,
                pixelWidth = w,
                pixelHeight = h,
                logicalWidth = w,
                logicalHeight = h,
                hotspotX = packet.hotspotX.toFloat(),
                hotspotY = packet.hotspotY.toFloat(),
                isVisible = true
            )
        }
        val bmp = cache[packet.signature] ?: decodeWin32NativeBitmap(packet.mask, packet.color)?.also {
            if (cache.size > 48) cache.clear()
            cache[packet.signature] = it
        }
        val w = bmp?.width ?: if (logW > 0) logW else 32
        val h = bmp?.height ?: if (logH > 0) logH else 32
        return RemoteCursorVisual(
            id = packet.signature,
            standardType = if (bmp == null) RemoteStandardCursorType.ARROW else RemoteStandardCursorType.NONE,
            customBitmap = bmp,
            pixelWidth = w,
            pixelHeight = h,
            logicalWidth = if (logW > 0) logW else w,
            logicalHeight = if (logH > 0) logH else h,
            hotspotX = packet.hotspotX.toFloat(),
            hotspotY = packet.hotspotY.toFloat(),
            isVisible = true
        )
    }

    private fun decodeWin32NativeBitmap(
        mask: RemoteNativeCursorBitmap?,
        color: RemoteNativeCursorBitmap?
    ): Bitmap? {
        if (color != null && color.bitsPerPixel == 32u.toUShort()) {
            val w = color.width
            val h = color.height
            if (w in 1..512 && h in 1..512 && color.bytes.size >= w * h * 4) {
                val rgba = ByteArray(w * h * 4)
                var hasAnyAlpha = false
                for (y in 0 until h) {
                    val rowStart = y * color.widthBytes
                    for (x in 0 until w) {
                        val off = rowStart + x * 4
                        if (off + 3 >= color.bytes.size) continue
                        val b = color.bytes[off]
                        val g = color.bytes[off + 1]
                        val r = color.bytes[off + 2]
                        val a = color.bytes[off + 3]
                        if (a.toInt() != 0) hasAnyAlpha = true
                        val dst = (y * w + x) * 4
                        rgba[dst] = r
                        rgba[dst + 1] = g
                        rgba[dst + 2] = b
                        rgba[dst + 3] = a
                    }
                }
                if (!hasAnyAlpha && mask != null) {
                    for (y in 0 until minOf(h, mask.height)) {
                        for (x in 0 until minOf(w, mask.width)) {
                            val andBit = getMaskBit(mask, x, y)
                            val dst = (y * w + x) * 4
                            if (andBit == 0) {
                                rgba[dst + 3] = 0xFF.toByte()
                            } else {
                                rgba[dst] = 0; rgba[dst + 1] = 0; rgba[dst + 2] = 0; rgba[dst + 3] = 0
                            }
                        }
                    }
                }
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.isPremultiplied = true
                bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgba))
                return bmp
            }
        }
        // Monochrome Win32 cursor: mask height = 2 * cursorHeight (top AND mask, bottom XOR mask)
        if (mask != null && color == null && mask.height >= 2 && mask.height % 2 == 0) {
            val w = mask.width
            val h = mask.height / 2
            if (w in 1..512 && h in 1..512) {
                val argb = IntArray(w * h)
                for (y in 0 until h) {
                    for (x in 0 until w) {
                        val andBit = getMaskBit(mask, x, y)
                        val xorBit = getMaskBit(mask, x, y + h)
                        argb[y * w + x] = when {
                            andBit == 0 && xorBit == 0 -> 0xFF000000.toInt() // black
                            andBit == 0 && xorBit == 1 -> 0xFFFFFFFF.toInt() // white
                            andBit == 1 && xorBit == 1 -> 0xFF111111.toInt() // inverted -> visible dark
                            else -> 0x00000000 // transparent
                        }
                    }
                }
                return Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
            }
        }
        return null
    }

    private fun getMaskBit(mask: RemoteNativeCursorBitmap, x: Int, y: Int): Int {
        val byteIdx = y * mask.widthBytes + (x ushr 3)
        if (byteIdx !in mask.bytes.indices) return 1
        val shift = 7 - (x and 7)
        return (mask.bytes[byteIdx].toInt() ushr shift) and 1
    }
}
