package com.interdesk.android.viewer.media

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import com.interdesk.android.viewer.transport.TlsFramedConnection
import com.interdesk.protocol.InterDeskProtocolException
import com.interdesk.protocol.SystemAudioPacket
import com.interdesk.protocol.SystemAudioProtocol
import com.interdesk.protocol.VoiceUplinkAck
import com.interdesk.protocol.VoiceUplinkAckStatus
import com.interdesk.protocol.VoiceUplinkHello
import com.interdesk.protocol.VoiceUplinkProtocol
import com.interdesk.protocol.VoiceUplinkTargetMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * Low-latency Android 48kHz Stereo 20ms Opus decoder (`MediaCodec` "audio/opus" + `AudioTrack`)
 * for downlink system audio (`IAS1` over TCP 50006).
 */
class SystemAudioPlayer {
    private val lock = Any()
    private var codec: MediaCodec? = null
    private var audioTrack: AudioTrack? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    @Volatile private var muted: Boolean = false
    private var started = false

    fun start() = synchronized(lock) {
        if (started) return
        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                SystemAudioProtocol.SAMPLE_RATE,
                SystemAudioProtocol.CHANNELS
            )
            format.setByteBuffer("csd-0", ByteBuffer.wrap(buildOpusHead()))
            format.setByteBuffer("csd-1", ByteBuffer.wrap(longToLE(0L))) // pre-skip ns
            format.setByteBuffer("csd-2", ByteBuffer.wrap(longToLE(80_000_000L))) // seek pre-roll 80ms

            val dec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            dec.configure(format, null, null, 0)
            dec.start()

            val minBuf = AudioTrack.getMinBufferSize(
                SystemAudioProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3840 * 4)

            val trackBuilder = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SystemAudioProtocol.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            }
            val track = trackBuilder.build()
            track.play()

            codec = dec
            audioTrack = track
            started = true
        } catch (_: Exception) {
            stop()
        }
    }

    fun setMuted(muted: Boolean) {
        this.muted = muted
    }

    fun enqueueOpusPacket(packet: SystemAudioPacket) {
        if (!started) start()
        synchronized(lock) {
            val dec = codec ?: return
            val track = audioTrack ?: return
            try {
                val inIdx = dec.dequeueInputBuffer(10_000)
                if (inIdx >= 0) {
                    val inBuf = dec.getInputBuffer(inIdx)
                    if (inBuf != null) {
                        inBuf.clear()
                        inBuf.put(packet.payload)
                        val ptsUs = (packet.samplePosition * 1_000_000L) / SystemAudioProtocol.SAMPLE_RATE
                        dec.queueInputBuffer(inIdx, 0, packet.payload.size, ptsUs, 0)
                    }
                }
                while (true) {
                    val outIdx = dec.dequeueOutputBuffer(bufferInfo, 0)
                    if (outIdx >= 0) {
                        val outBuf = dec.getOutputBuffer(outIdx)
                        if (outBuf != null && bufferInfo.size > 0 && !muted) {
                            val pcm = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.get(pcm, 0, bufferInfo.size)
                            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
                        }
                        dec.releaseOutputBuffer(outIdx, false)
                    } else {
                        break
                    }
                }
            } catch (_: Exception) {
                // ignore transient decode drop
            }
        }
    }

    fun stop() = synchronized(lock) {
        started = false
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        runCatching { audioTrack?.stop() }
        runCatching { audioTrack?.release() }
        audioTrack = null
    }

    private fun buildOpusHead(): ByteArray {
        val buf = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusHead".toByteArray(Charsets.US_ASCII))
        buf.put(1.toByte()) // version
        buf.put(SystemAudioProtocol.CHANNELS.toByte())
        buf.putShort(0) // pre-skip
        buf.putInt(SystemAudioProtocol.SAMPLE_RATE)
        buf.putShort(0) // output gain
        buf.put(0.toByte()) // channel mapping 0
        return buf.array()
    }

    private fun longToLE(v: Long): ByteArray =
        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
}

/**
 * Captures Android microphone (`AudioRecord` + hardware `AcousticEchoCanceler`),
 * encodes 48kHz stereo 20ms Opus via `MediaCodec`, and streams over TCP 50006 (`IAU1` -> `IAUA` -> `SystemAudioProtocol`).
 */
class VoiceUplinkClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stopped = AtomicBoolean(false)
    @Volatile private var muted: Boolean = false
    @Volatile private var gainScale: Float = 1.0f

    private var connection: TlsFramedConnection? = null
    private var captureJob: Job? = null
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var encoder: MediaCodec? = null

    var onInputLevelChanged: ((Float) -> Unit)? = null
    var onClosed: ((String?) -> Unit)? = null

    @SuppressLint("MissingPermission")
    suspend fun start(
        connection: TlsFramedConnection,
        targetMode: VoiceUplinkTargetMode,
        gainPercent: Int = 100
    ): VoiceUplinkAck {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            connection.close()
            throw InterDeskProtocolException.InvalidPayload("Android 10 及以上系统才支持原生 Opus 语音编码。")
        }

        val hello = VoiceUplinkHello(targetMode = targetMode, gainPercent = gainPercent)
        connection.send(VoiceUplinkProtocol.encodeUplinkHello(hello))
        val ack = VoiceUplinkProtocol.readAck(connection)
        if (ack.status != VoiceUplinkAckStatus.ACCEPTED) {
            connection.close()
            throw InterDeskProtocolException.InvalidPayload(
                ack.message.ifEmpty { "被控端拒绝了语音上行请求（${ack.status}）。" }
            )
        }

        val encFormat = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_OPUS,
            SystemAudioProtocol.SAMPLE_RATE,
            SystemAudioProtocol.CHANNELS
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, 64_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 960 * 4 * 2)
        }
        val enc = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
                configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (e: Exception) {
            connection.close()
            throw InterDeskProtocolException.InvalidPayload("无法初始化 Opus 编码器：${e.message}")
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SystemAudioProtocol.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(960 * 4)

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SystemAudioProtocol.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (e: Exception) {
            runCatching { enc.stop(); enc.release() }
            connection.close()
            throw InterDeskProtocolException.InvalidPayload("麦克风启动失败（请授予录音权限）：${e.message}")
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            runCatching { enc.stop(); enc.release() }
            connection.close()
            throw InterDeskProtocolException.InvalidPayload("麦克风初始化失败，请检查录音权限。")
        }

        val echoCanceler = if (AcousticEchoCanceler.isAvailable()) {
            runCatching {
                AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true }
            }.getOrNull()
        } else null

        this.connection = connection
        this.encoder = enc
        this.audioRecord = record
        this.aec = echoCanceler
        this.gainScale = gainPercent.coerceIn(0, 200) / 100f
        this.stopped.set(false)

        record.startRecording()

        captureJob = scope.launch {
            val monoFrame = ShortArray(960) // 20ms @ 48kHz
            val stereoBytes = ByteArray(960 * 4) // 2 channels * 16-bit LE
            val outInfo = MediaCodec.BufferInfo()
            var sequence = 0u
            var samplePosition = 0L

            try {
                while (isActive && !stopped.get()) {
                    var readTotal = 0
                    while (readTotal < monoFrame.size && isActive && !stopped.get()) {
                        val n = record.read(monoFrame, readTotal, monoFrame.size - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    if (readTotal < monoFrame.size) continue

                    val effectiveGain = if (muted) 0f else gainScale
                    var sumSq = 0.0
                    var dst = 0
                    for (i in 0 until 960) {
                        val scaled = (monoFrame[i] * effectiveGain).toInt().coerceIn(-32768, 32767)
                        sumSq += (scaled.toDouble() / 32768.0) * (scaled.toDouble() / 32768.0)
                        val lo = (scaled and 0xFF).toByte()
                        val hi = ((scaled ushr 8) and 0xFF).toByte()
                        // Duplicate mono mic into stereo L/R
                        stereoBytes[dst++] = lo
                        stereoBytes[dst++] = hi
                        stereoBytes[dst++] = lo
                        stereoBytes[dst++] = hi
                    }
                    val rms = sqrt(sumSq / 960.0).toFloat().coerceIn(0f, 1f)
                    onInputLevelChanged?.invoke(if (muted) 0f else rms)

                    val inIdx = enc.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = enc.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            inBuf.put(stereoBytes)
                            val ptsUs = (samplePosition * 1_000_000L) / SystemAudioProtocol.SAMPLE_RATE
                            enc.queueInputBuffer(inIdx, 0, stereoBytes.size, ptsUs, 0)
                        }
                    }

                    while (true) {
                        val outIdx = enc.dequeueOutputBuffer(outInfo, 0)
                        if (outIdx >= 0) {
                            val outBuf = enc.getOutputBuffer(outIdx)
                            if (outBuf != null && outInfo.size in 1..SystemAudioProtocol.MAXIMUM_PACKET_BYTES &&
                                (outInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            ) {
                                val opus = ByteArray(outInfo.size)
                                outBuf.position(outInfo.offset)
                                outBuf.get(opus, 0, outInfo.size)
                                val pkt = SystemAudioPacket(sequence, samplePosition, opus)
                                sequence += 1u
                                samplePosition += SystemAudioProtocol.SAMPLES_PER_FRAME
                                connection.sendFireAndForget(SystemAudioProtocol.encodeFrame(pkt))
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                        } else {
                            break
                        }
                    }
                }
            } catch (_: Exception) {
                // stream closed
            } finally {
                stop()
            }
        }
        return ack
    }

    fun setMuted(muted: Boolean) {
        this.muted = muted
    }

    fun stop() {
        if (!stopped.compareAndSet(false, true)) return
        captureJob?.cancel()
        captureJob = null
        runCatching { audioRecord?.stop(); audioRecord?.release() }
        audioRecord = null
        runCatching { aec?.release() }
        aec = null
        runCatching { encoder?.stop(); encoder?.release() }
        encoder = null
        runCatching { connection?.close() }
        connection = null
        val cb = onClosed
        onClosed = null
        cb?.invoke(null)
    }
}
