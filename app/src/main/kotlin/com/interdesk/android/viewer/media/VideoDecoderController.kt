package com.interdesk.android.viewer.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import com.interdesk.protocol.AnnexBParser
import com.interdesk.protocol.Av1ObuParser
import com.interdesk.protocol.VideoCodecFlag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware zero-copy `MediaCodec` H.264/H.265 decoder directly rendering onto a `SurfaceView` `Surface`,
 * with automatic SPS/PPS/VPS reconfiguration, 120Hz low-latency tuning, static-desktop frame-drain
 * guarantee (eliminates black screen on 1-IDR static desktops), cached keyframe instant resume replay,
 * accurate H.264 crop sizing (1080 vs 1088), and JPEG fallback rendering.
 */
class VideoDecoderController {
    private val lock = Any()
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var currentMime: String? = null
    private var configuredWidth: Int = 1920
    private var configuredHeight: Int = 1080
    private var cachedConfigBytes: ByteArray? = null
    private var cachedLastKeyFrameFlag: VideoCodecFlag? = null
    private var cachedLastKeyFramePayload: ByteArray? = null
    private var waitingForKeyFrame: Boolean = true
    private var needsSurfaceFrame: Boolean = true
    private var lastIdrRequestMs: Long = 0L
    private var lastSubmittedFrameMs: Long = 0L
    private var presentationUs: Long = 0L
    private var desiredTargetFps: Int = 60
    private var appliedSurfaceFps: Float = -1f
    private val suspended = AtomicBoolean(false)
    private val bufferInfo = MediaCodec.BufferInfo()
    private val jpegPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val _decodedSize = MutableStateFlow(1920 to 1080)
    val decodedSize: StateFlow<Pair<Int, Int>> = _decodedSize.asStateFlow()

    private val _hasFirstFrame = MutableStateFlow(false)
    val hasFirstFrame: StateFlow<Boolean> = _hasFirstFrame.asStateFlow()

    @Volatile var onRequestKeyFrame: (() -> Unit)? = null
    @Volatile var onFramePresented: (() -> Unit)? = null
    @Volatile var onFirstFramePresented: (() -> Unit)? = null

    fun attachSurface(newSurface: Surface?) = synchronized(lock) {
        if (surface === newSurface) return
        releaseCodecLocked()
        surface = newSurface
        appliedSurfaceFps = -1f
        waitingForKeyFrame = true
        needsSurfaceFrame = true
        if (newSurface != null && newSurface.isValid) {
            applySurfaceFrameRateLocked(desiredTargetFps)
            replayCachedKeyFrameLocked(newSurface)
            requestKeyFrameThrottledLocked(force = true)
        }
    }

    fun setDesiredTargetFps(fps: Int) = synchronized(lock) {
        desiredTargetFps = fps.coerceIn(30, 120)
        applySurfaceFrameRateLocked(desiredTargetFps)
    }

    private fun applySurfaceFrameRateLocked(fps: Int) {
        val activeSurface = surface ?: return
        if (!activeSurface.isValid) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val requested = if (fps > 60) fps.toFloat() else 0f
            if (requested == appliedSurfaceFps) return
            appliedSurfaceFps = requested
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    activeSurface.setFrameRate(
                        requested,
                        Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                        Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
                    )
                } else {
                    activeSurface.setFrameRate(
                        requested,
                        Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                    )
                }
            }
        }
    }

    fun updateExpectedSize(width: Int, height: Int) = synchronized(lock) {
        if (width > 0 && height > 0) {
            configuredWidth = width
            configuredHeight = height
            _decodedSize.value = width to height
        }
    }

    fun suspendForBackground() {
        suspended.set(true)
    }

    fun resumeFromBackground() = synchronized(lock) {
        suspended.set(false)
        releaseCodecLocked()
        waitingForKeyFrame = true
        needsSurfaceFrame = true
        val activeSurface = surface
        if (activeSurface != null && activeSurface.isValid) {
            applySurfaceFrameRateLocked(desiredTargetFps)
            replayCachedKeyFrameLocked(activeSurface)
        }
        requestKeyFrameThrottledLocked(force = true)
    }

    fun reset() = synchronized(lock) {
        releaseCodecLocked()
        cachedConfigBytes = null
        cachedLastKeyFrameFlag = null
        cachedLastKeyFramePayload = null
        waitingForKeyFrame = true
        needsSurfaceFrame = true
        _hasFirstFrame.value = false
    }

    fun submitEncodedFrame(codecFlag: VideoCodecFlag, payload: ByteArray) {
        if (payload.isEmpty() || suspended.get()) return
        synchronized(lock) {
            val activeSurface = surface ?: return
            if (!activeSurface.isValid) return
            decodeAndRenderLocked(activeSurface, codecFlag, payload, saveAsCachedKeyFrame = true)
        }
    }

    private fun replayCachedKeyFrameLocked(activeSurface: Surface) {
        if (suspended.get()) return
        val flag = cachedLastKeyFrameFlag ?: return
        val payload = cachedLastKeyFramePayload ?: return
        if (payload.isEmpty()) return
        decodeAndRenderLocked(activeSurface, flag, payload, saveAsCachedKeyFrame = false)
    }

    private fun decodeAndRenderLocked(
        activeSurface: Surface,
        codecFlag: VideoCodecFlag,
        payload: ByteArray,
        saveAsCachedKeyFrame: Boolean
    ) {
        if (codecFlag.isJpeg) {
            if (saveAsCachedKeyFrame && payload.size <= 4 * 1024 * 1024) {
                cachedLastKeyFrameFlag = codecFlag
                cachedLastKeyFramePayload = payload.copyOf()
            }
            renderJpegLocked(activeSurface, payload)
            return
        }

        if (codecFlag.isAv1) {
            val mime = "video/av01"
            val seqObu = Av1ObuParser.extractSequenceHeaderObu(payload)
            val isKeyFrame = seqObu != null
            if (saveAsCachedKeyFrame && isKeyFrame && payload.size <= 4 * 1024 * 1024) {
                cachedLastKeyFrameFlag = codecFlag
                cachedLastKeyFramePayload = payload.copyOf()
            }

            var justReconfigured = false
            if (seqObu != null) {
                val newAv1C = Av1ObuParser.buildAv1CConfigurationRecord(seqObu)
                val configChanged = cachedConfigBytes == null || !cachedConfigBytes!!.contentEquals(newAv1C)
                cachedConfigBytes = newAv1C
                if (codec == null || currentMime != mime || configChanged) {
                    reconfigureCodecLocked(mime, activeSurface, newAv1C)
                    waitingForKeyFrame = true
                    justReconfigured = true
                }
            } else if (codec == null || currentMime != mime) {
                if (cachedConfigBytes != null && (currentMime == mime || currentMime == null)) {
                    reconfigureCodecLocked(mime, activeSurface, cachedConfigBytes!!)
                    justReconfigured = true
                } else {
                    requestKeyFrameThrottledLocked(force = false)
                    return
                }
            }

            if (waitingForKeyFrame) {
                if (!isKeyFrame) {
                    requestKeyFrameThrottledLocked(force = false)
                    return
                }
                waitingForKeyFrame = false
            }

            val dec = codec ?: return
            val nowMs = SystemClock.elapsedRealtime()
            val isSparseOrFirst = needsSurfaceFrame || justReconfigured || isKeyFrame || (nowMs - lastSubmittedFrameMs > 90L)
            lastSubmittedFrameMs = nowMs

            try {
                val inIdx = dec.dequeueInputBuffer(8_000)
                if (inIdx >= 0) {
                    val inBuf: ByteBuffer? = dec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        if (payload.size <= inBuf.capacity()) {
                            inBuf.put(payload)
                            presentationUs += 8_333L
                            val flags = if (isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            dec.queueInputBuffer(inIdx, 0, payload.size, presentationUs, flags)
                        } else {
                            dec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                        }
                    }
                }
                drainOutputLocked(dec, waitForOutput = isSparseOrFirst)
            } catch (_: Exception) {
                releaseCodecLocked()
                waitingForKeyFrame = true
                needsSurfaceFrame = true
                requestKeyFrameThrottledLocked(force = true)
            }
            return
        }

        val isHevc = codecFlag.isH265
        val mime = if (isHevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        val parsed = AnnexBParser.parseAccessUnit(payload, isHevc = isHevc)
        val newConfig = parsed.buildAnnexBConfigData()
        val hasNewConfig = if (isHevc) {
            parsed.vps.isNotEmpty() && parsed.sps.isNotEmpty() && parsed.pps.isNotEmpty()
        } else {
            parsed.sps.isNotEmpty() && parsed.pps.isNotEmpty()
        }

        if (saveAsCachedKeyFrame && (parsed.isKeyFrame || hasNewConfig) && payload.size <= 4 * 1024 * 1024) {
            cachedLastKeyFrameFlag = codecFlag
            cachedLastKeyFramePayload = payload.copyOf()
        }

        var justReconfigured = false
        if (hasNewConfig) {
            val configChanged = cachedConfigBytes == null || !cachedConfigBytes!!.contentEquals(newConfig)
            cachedConfigBytes = newConfig
            if (codec == null || currentMime != mime || configChanged) {
                reconfigureCodecLocked(mime, activeSurface, newConfig)
                waitingForKeyFrame = true
                justReconfigured = true
            }
        } else if (codec == null || currentMime != mime) {
            if (cachedConfigBytes != null && (currentMime == mime || currentMime == null)) {
                reconfigureCodecLocked(mime, activeSurface, cachedConfigBytes!!)
                justReconfigured = true
            } else {
                requestKeyFrameThrottledLocked(force = false)
                return
            }
        }

        if (waitingForKeyFrame) {
            if (!parsed.isKeyFrame && !hasNewConfig) {
                requestKeyFrameThrottledLocked(force = false)
                return
            }
            waitingForKeyFrame = false
        }

        val dec = codec ?: return
        val nowMs = SystemClock.elapsedRealtime()
        val isSparseOrFirst = needsSurfaceFrame || justReconfigured || parsed.isKeyFrame || (nowMs - lastSubmittedFrameMs > 90L)
        lastSubmittedFrameMs = nowMs

        try {
            val inIdx = dec.dequeueInputBuffer(8_000)
            if (inIdx >= 0) {
                val inBuf: ByteBuffer? = dec.getInputBuffer(inIdx)
                if (inBuf != null) {
                    inBuf.clear()
                    if (payload.size <= inBuf.capacity()) {
                        inBuf.put(payload)
                        presentationUs += 8_333L
                        val flags = if (parsed.isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                        dec.queueInputBuffer(inIdx, 0, payload.size, presentationUs, flags)
                    } else {
                        dec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                    }
                }
            }
            drainOutputLocked(dec, waitForOutput = isSparseOrFirst)
        } catch (_: Exception) {
            releaseCodecLocked()
            waitingForKeyFrame = true
            needsSurfaceFrame = true
            requestKeyFrameThrottledLocked(force = true)
        }
    }

    private fun drainOutputLocked(dec: MediaCodec, waitForOutput: Boolean) {
        var latestIndex = -1
        var attempts = 0
        val maxAttempts = if (waitForOutput) 6 else 1

        while (attempts < maxAttempts) {
            val timeoutUs = if (waitForOutput && latestIndex < 0) 12_000L else 0L
            val outIdx = dec.dequeueOutputBuffer(bufferInfo, timeoutUs)
            when {
                outIdx >= 0 -> {
                    if (latestIndex >= 0) {
                        // Drop superseded frame to guarantee zero-queue low latency
                        dec.releaseOutputBuffer(latestIndex, false)
                    }
                    latestIndex = outIdx
                    // Drain any extra queued frames non-blockingly
                    while (true) {
                        val nextIdx = dec.dequeueOutputBuffer(bufferInfo, 0L)
                        if (nextIdx >= 0) {
                            dec.releaseOutputBuffer(latestIndex, false)
                            latestIndex = nextIdx
                        } else if (nextIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            applyOutputFormatSizeLocked(dec.outputFormat)
                        } else {
                            break
                        }
                    }
                    break
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    applyOutputFormatSizeLocked(dec.outputFormat)
                    // Format changed arrives immediately before the first decoded frame; keep draining!
                }
                else -> {
                    attempts++
                    if (!waitForOutput) break
                }
            }
        }

        if (latestIndex >= 0) {
            dec.releaseOutputBuffer(latestIndex, true)
            needsSurfaceFrame = false
            val wasFirst = !_hasFirstFrame.value
            if (wasFirst) {
                _hasFirstFrame.value = true
                onFirstFramePresented?.invoke()
            }
            onFramePresented?.invoke()
        }
    }

    private fun applyOutputFormatSizeLocked(fmt: MediaFormat) {
        val rawW = fmt.getInteger(MediaFormat.KEY_WIDTH, configuredWidth)
        val rawH = fmt.getInteger(MediaFormat.KEY_HEIGHT, configuredHeight)
        val w = if (fmt.containsKey("crop-left") && fmt.containsKey("crop-right")) {
            (fmt.getInteger("crop-right") - fmt.getInteger("crop-left") + 1).coerceAtLeast(1)
        } else rawW
        val h = if (fmt.containsKey("crop-top") && fmt.containsKey("crop-bottom")) {
            (fmt.getInteger("crop-bottom") - fmt.getInteger("crop-top") + 1).coerceAtLeast(1)
        } else rawH
        if (w > 0 && h > 0) {
            configuredWidth = w
            configuredHeight = h
            _decodedSize.value = w to h
        }
    }

    private fun reconfigureCodecLocked(mime: String, surface: Surface, csd0: ByteArray) {
        releaseCodecLocked()
        try {
            val format = MediaFormat.createVideoFormat(mime, configuredWidth, configuredHeight).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
                setInteger(MediaFormat.KEY_PRIORITY, 0) // realtime
                setInteger(MediaFormat.KEY_OPERATING_RATE, 120)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4 * 1024 * 1024)
            }
            val dec = if (mime.equals("video/av01", ignoreCase = true)) {
                val hwName = AndroidDeviceCapabilities.hardwareAv1DecoderName()
                if (!hwName.isNullOrBlank()) MediaCodec.createByCodecName(hwName)
                else MediaCodec.createDecoderByType(mime)
            } else {
                MediaCodec.createDecoderByType(mime)
            }
            dec.configure(format, surface, null, 0)
            dec.start()
            codec = dec
            currentMime = mime
        } catch (_: Exception) {
            releaseCodecLocked()
        }
    }

    private fun renderJpegLocked(activeSurface: Surface, payload: ByteArray) {
        releaseCodecLocked()
        val bmp: Bitmap = BitmapFactory.decodeByteArray(payload, 0, payload.size) ?: return
        try {
            if (bmp.width > 0 && bmp.height > 0 && (bmp.width != configuredWidth || bmp.height != configuredHeight)) {
                configuredWidth = bmp.width
                configuredHeight = bmp.height
                _decodedSize.value = bmp.width to bmp.height
            }
            val canvas: Canvas = activeSurface.lockCanvas(null)
            try {
                canvas.drawColor(Color.BLACK)
                canvas.drawBitmap(bmp, null, Rect(0, 0, canvas.width, canvas.height), jpegPaint)
            } finally {
                activeSurface.unlockCanvasAndPost(canvas)
            }
            needsSurfaceFrame = false
            val wasFirst = !_hasFirstFrame.value
            if (wasFirst) {
                _hasFirstFrame.value = true
                onFirstFramePresented?.invoke()
            }
            onFramePresented?.invoke()
        } catch (_: Exception) {
            // Surface may have detached mid-frame
        } finally {
            bmp.recycle()
        }
    }

    private fun releaseCodecLocked() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        currentMime = null
    }

    private fun requestKeyFrameThrottledLocked(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (force || now - lastIdrRequestMs >= 350L) {
            lastIdrRequestMs = now
            onRequestKeyFrame?.invoke()
        }
    }
}
