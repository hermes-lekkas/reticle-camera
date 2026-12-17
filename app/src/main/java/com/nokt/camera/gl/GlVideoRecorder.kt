package com.nokt.camera.gl

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.util.Log
import android.view.Surface
import com.nokt.camera.camera.AudioInputSource
import com.nokt.camera.camera.VideoBitrateTier
import com.nokt.camera.camera.VideoCodecChoice
import com.nokt.camera.camera.VideoQualityPreset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

/**
 * Cinema-grade OpenGL ES 3.0 real-time 3D LUT video & time-lapse recorder:
 * - Supports 1080p (24/30/60fps) & 4K UHD (30fps) with automatic fallback
 * - H.264 (AVC) and H.265 (HEVC) codecs + Standard/High/Pro 50Mbps bitrate tiers
 * - True portrait & landscape orientation hints
 * - Seamless Pause / Resume without A/V drift
 * - Live normalized audio level VU meter (0..1) + Mic Source selection
 * - Still snapshot capture during active recording
 * - Built-in Time-Lapse intervalometer mode (1s / 2s / 5s / 10s -> smooth 30fps MP4)
 */
class GlVideoRecorder {

    private val recording = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    val isRecording: Boolean get() = recording.get()
    val isPaused: Boolean get() = paused.get()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    @Volatile
    private var videoWidth: Int = 1080
    @Volatile
    private var videoHeight: Int = 1920
    @Volatile
    private var timelapseIntervalMs: Long = 0L
    @Volatile
    private var slowMotionFactor: Float = 1.0f

    private var outputFile: File? = null
    private var videoEncoder: MediaCodec? = null
    private var encoderInputSurface: Surface? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var muxer: MediaMuxer? = null

    private val muxerLock = Any()
    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var expectAudio = false
    private var muxerStarted = false

    private var videoDrainThread: Thread? = null
    private var audioThread: Thread? = null

    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var encoderEglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var firstFrameNs: Long = -1L
    private var pausedStartNs: Long = 0L
    private var totalPausedNs: Long = 0L
    private var lastTimelapseCaptureMs: Long = 0L
    private var encodedFrameCount: Int = 0
    @Volatile
    private var pendingGlCleanup = false

    private val pendingSnapshotCallback = AtomicReference<((Bitmap) -> Unit)?>(null)

    fun start(
        destFile: File,
        quality: VideoQualityPreset = VideoQualityPreset.FHD_30,
        codecChoice: VideoCodecChoice = VideoCodecChoice.H264,
        bitrateTier: VideoBitrateTier = VideoBitrateTier.HIGH,
        orientationHintDegrees: Int = 0,
        audioSource: AudioInputSource = AudioInputSource.INTERNAL,
        hasAudioPermission: Boolean = false,
        timelapseIntervalSec: Int = 0,
        slowMoFactor: Float = 1.0f
    ): Result<Unit> = runCatching {
        check(!recording.get()) { "Recording already in progress" }

        timelapseIntervalMs = timelapseIntervalSec.coerceAtLeast(0) * 1000L
        slowMotionFactor = slowMoFactor.coerceIn(1.0f, 8.0f)
        val isTimelapse = timelapseIntervalMs > 0L
        val isSlowMo = slowMotionFactor > 1.05f

        val targetW = (quality.width / 16) * 16
        val targetH = (quality.height / 16) * 16
        val targetFps = if (isTimelapse || isSlowMo) 30 else quality.fps
        val is8k = targetW >= 4000 || targetH >= 7000
        val isUhd = targetW >= 2000 || targetH >= 3000
        val bitrateBps = when {
            is8k -> (bitrateTier.uhdMbps * 2).coerceAtLeast(80) * 1_000_000
            isUhd -> bitrateTier.uhdMbps * 1_000_000
            else -> bitrateTier.fhdMbps * 1_000_000
        }
        val effectiveMime = if (is8k) MediaFormat.MIMETYPE_VIDEO_HEVC else codecChoice.mimeType

        // Try requested codec/resolution first, falling back gracefully to 4K/1080p H.264 on budget codecs
        val (vCodec, actualW, actualH) = configureVideoEncoderWithFallback(
            requestedMime = effectiveMime,
            width = targetW,
            height = targetH,
            fps = targetFps,
            bitrate = bitrateBps
        )
        videoWidth = actualW
        videoHeight = actualH
        outputFile = destFile
        videoTrackIndex = -1
        audioTrackIndex = -1
        muxerStarted = false
        firstFrameNs = -1L
        pausedStartNs = 0L
        totalPausedNs = 0L
        lastTimelapseCaptureMs = 0L
        encodedFrameCount = 0
        pendingGlCleanup = false
        paused.set(false)
        _audioLevel.value = 0f

        val inputSurf = vCodec.createInputSurface()
        vCodec.start()

        val mediaMuxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
            if (orientationHintDegrees in setOf(0, 90, 180, 270)) {
                setOrientationHint(orientationHintDegrees)
            }
        }

        videoEncoder = vCodec
        encoderInputSurface = inputSurf
        muxer = mediaMuxer

        val shouldRecordAudio = !isTimelapse && !isSlowMo && hasAudioPermission && audioSource != AudioInputSource.MUTE
        expectAudio = if (shouldRecordAudio) setupAudioPipeline(audioSource) else false

        recording.set(true)

        videoDrainThread = Thread({ drainVideoEncoder() }, "ReticleVideoDrain").apply { start() }
        if (expectAudio) {
            audioThread = Thread({ runAudioCaptureAndEncode() }, "ReticleAudioEncode").apply { start() }
        }
    }.onFailure {
        cleanupAll()
    }

    fun togglePause(): Boolean {
        if (!recording.get()) return false
        val nowPaused = !paused.get()
        if (nowPaused) {
            pausedStartNs = System.nanoTime()
            paused.set(true)
            _audioLevel.value = 0f
        } else {
            if (pausedStartNs > 0L) {
                totalPausedNs += (System.nanoTime() - pausedStartNs).coerceAtLeast(0L)
                pausedStartNs = 0L
            }
            paused.set(false)
        }
        return nowPaused
    }

    fun requestSnapshot(onBitmap: (Bitmap) -> Unit) {
        pendingSnapshotCallback.set(onBitmap)
    }

    fun onGlFrame(
        timestampNs: Long,
        renderVideoQuad: (width: Int, height: Int) -> Unit
    ) {
        if (pendingGlCleanup) {
            releaseEncoderEglSurfaceOnGlThread()
            pendingGlCleanup = false
        }
        if (!recording.get() || paused.get()) return
        val surf = encoderInputSurface ?: return

        // Time-lapse frame throttling
        val tlMs = timelapseIntervalMs
        if (tlMs > 0L) {
            val nowMs = System.currentTimeMillis()
            if (lastTimelapseCaptureMs > 0L && nowMs - lastTimelapseCaptureMs < tlMs) {
                return
            }
            lastTimelapseCaptureMs = nowMs
        }

        val display = EGL14.eglGetCurrentDisplay()
        val context = EGL14.eglGetCurrentContext()
        val prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
        val prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
        if (display == EGL14.EGL_NO_DISPLAY || context == EGL14.EGL_NO_CONTEXT) return

        if (encoderEglSurface == EGL14.EGL_NO_SURFACE) {
            val config = queryActiveConfig(display, context) ?: return
            val created = EGL14.eglCreateWindowSurface(
                display, config, surf, intArrayOf(EGL14.EGL_NONE), 0
            )
            if (created == EGL14.EGL_NO_SURFACE) {
                Log.e(TAG, "Failed to create encoder EGL window surface")
                return
            }
            encoderEglSurface = created
            encoderEglDisplay = display
        }

        if (!EGL14.eglMakeCurrent(display, encoderEglSurface, encoderEglSurface, context)) {
            return
        }

        try {
            val ptsNs = if (tlMs > 0L) {
                // Smooth 30fps playback timestamps for time-lapse MP4
                encodedFrameCount * 33_333_333L
            } else {
                if (firstFrameNs < 0L) firstFrameNs = timestampNs
                val rawNs = (timestampNs - firstFrameNs - totalPausedNs).coerceAtLeast(0L)
                (rawNs * slowMotionFactor.toDouble()).toLong()
            }

            renderVideoQuad(videoWidth, videoHeight)

            // Optional mid-recording still snapshot readback
            pendingSnapshotCallback.getAndSet(null)?.let { callback ->
                runCatching {
                    val bmp = readBackCurrentGlFrame(videoWidth, videoHeight)
                    callback(bmp)
                }
            }

            EGLExt.eglPresentationTimeANDROID(display, encoderEglSurface, ptsNs)
            EGL14.eglSwapBuffers(display, encoderEglSurface)
            encodedFrameCount++
        } finally {
            EGL14.eglMakeCurrent(display, prevDraw, prevRead, context)
        }
    }

    private fun readBackCurrentGlFrame(w: Int, h: Int): Bitmap {
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        buf.position(0)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(buf)
        // Flip vertically because window-surface origin is bottom-left
        val mat = android.graphics.Matrix().apply { preScale(1f, -1f) }
        val upright = Bitmap.createBitmap(bmp, 0, 0, w, h, mat, false)
        bmp.recycle()
        return upright
    }

    fun releaseGlResourcesOnGlThread() {
        releaseEncoderEglSurfaceOnGlThread()
    }

    fun stop(): Result<File> = runCatching {
        val file = outputFile ?: error("No active recording")
        if (!recording.compareAndSet(true, false)) {
            error("Recorder is not running")
        }
        paused.set(false)
        _audioLevel.value = 0f

        runCatching { videoEncoder?.signalEndOfInputStream() }
        runCatching { audioThread?.join(2000) }
        runCatching { videoDrainThread?.join(3000) }

        pendingGlCleanup = true
        val frames = encodedFrameCount
        cleanupAll()

        check(frames > 0 && file.exists() && file.length() > 1024L) {
            "Recording too short — hold slightly longer"
        }
        file
    }

    private fun configureVideoEncoderWithFallback(
        requestedMime: String,
        width: Int,
        height: Int,
        fps: Int,
        bitrate: Int
    ): Triple<MediaCodec, Int, Int> {
        val attempts = listOf(
            Triple(requestedMime, width, height),
            Triple(MediaFormat.MIMETYPE_VIDEO_AVC, width, height),
            Triple(MediaFormat.MIMETYPE_VIDEO_AVC, 1088, 1920)
        ).distinct()

        var lastErr: Throwable? = null
        for ((mime, w, h) in attempts) {
            try {
                val format = MediaFormat.createVideoFormat(mime, w, h).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                    // Explicit BT.709 Limited-Range SDR color metadata (matches Android Surface MediaCodec
                    // encoder output so exported videos have deep, accurate blacks and zero washed-out shift
                    // across ColorOS Gallery, Google Photos, Instagram, and iOS/macOS players).
                    setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                        val level = when {
                            maxOf(w, h) >= 3840 && fps >= 50 -> MediaCodecInfo.CodecProfileLevel.AVCLevel52
                            maxOf(w, h) >= 3840 -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
                            fps >= 50 -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
                            else -> MediaCodecInfo.CodecProfileLevel.AVCLevel41
                        }
                        setInteger(MediaFormat.KEY_LEVEL, level)
                    } else if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
                        setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain)
                    }
                }
                val codec = MediaCodec.createEncoderByType(mime)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                return Triple(codec, w, h)
            } catch (t: Throwable) {
                // Retry without strict High-Profile level before stepping down resolution/codec
                try {
                    val safeFormat = MediaFormat.createVideoFormat(mime, w, h).apply {
                        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                        setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                        setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                        setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                        setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
                    }
                    val codec = MediaCodec.createEncoderByType(mime)
                    codec.configure(safeFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    return Triple(codec, w, h)
                } catch (inner: Throwable) {
                    lastErr = inner
                    Log.w(TAG, "Encoder config fallback from $mime ${w}x$h: ${inner.message}")
                }
            }
        }
        throw lastErr ?: IllegalStateException("No compatible video encoder available")
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioPipeline(source: AudioInputSource): Boolean {
        return try {
            val audioSrc = when (source) {
                AudioInputSource.INTERNAL -> MediaRecorder.AudioSource.CAMCORDER
                AudioInputSource.EXTERNAL -> MediaRecorder.AudioSource.UNPROCESSED
                AudioInputSource.MUTE -> return false
            }

            // Prefer flagship 48kHz Stereo 192kbps AAC-LC (iPhone cinema standard), falling back
            // gracefully to 48kHz / 44.1kHz Mono on budget single-mic hardware.
            val configs = listOf(
                Triple(48_000, AudioFormat.CHANNEL_IN_STEREO, 2 to 192_000),
                Triple(48_000, AudioFormat.CHANNEL_IN_MONO, 1 to 128_000),
                Triple(44_100, AudioFormat.CHANNEL_IN_MONO, 1 to 128_000)
            )

            var chosenRec: AudioRecord? = null
            var chosenRate = 48_000
            var chosenChannels = 2
            var chosenBitrate = 192_000
            var chosenMinBuf = 4096

            for ((rate, chanCfg, chAndBitrate) in configs) {
                val minBuf = AudioRecord.getMinBufferSize(rate, chanCfg, AudioFormat.ENCODING_PCM_16BIT)
                if (minBuf <= 0) continue
                val candidate = runCatching {
                    AudioRecord(audioSrc, rate, chanCfg, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
                }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
                    ?: runCatching {
                        AudioRecord(MediaRecorder.AudioSource.MIC, rate, chanCfg, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
                    }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }

                if (candidate != null) {
                    chosenRec = candidate
                    chosenRate = rate
                    chosenChannels = chAndBitrate.first
                    chosenBitrate = chAndBitrate.second
                    chosenMinBuf = minBuf
                    break
                }
            }

            val rec = chosenRec ?: return false

            val aFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                chosenRate,
                chosenChannels
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, chosenBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, chosenMinBuf * 2)
            }
            val aCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()

            audioRecord = rec
            audioEncoder = aCodec
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Audio pipeline unavailable, recording silent video: ${t.message}")
            runCatching { audioRecord?.release() }
            runCatching { audioEncoder?.release() }
            audioRecord = null
            audioEncoder = null
            false
        }
    }

    private fun drainVideoEncoder() {
        val codec = videoEncoder ?: return
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                val outIdx = codec.dequeueOutputBuffer(info, 15_000L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!recording.get()) continue
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        synchronized(muxerLock) {
                            if (videoTrackIndex < 0) {
                                videoTrackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                                maybeStartMuxerLocked()
                            }
                        }
                    }
                    outIdx >= 0 -> {
                        val encodedBuf = codec.getOutputBuffer(outIdx)
                        if (encodedBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            synchronized(muxerLock) {
                                if (muxerStarted && videoTrackIndex >= 0) {
                                    encodedBuf.position(info.offset)
                                    encodedBuf.limit(info.offset + info.size)
                                    muxer?.writeSampleData(videoTrackIndex, encodedBuf, info)
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Video drain terminated: ${t.message}")
        }
    }

    private fun runAudioCaptureAndEncode() {
        val rec = audioRecord ?: return
        val codec = audioEncoder ?: return
        val info = MediaCodec.BufferInfo()
        val pcmChunk = ByteArray(2048)
        val startNs = System.nanoTime()

        try {
            rec.startRecording()
            while (recording.get()) {
                val read = rec.read(pcmChunk, 0, pcmChunk.size)
                if (read > 0) {
                    if (paused.get()) {
                        _audioLevel.value = 0f
                        continue
                    }
                    updateAudioRmsMeter(pcmChunk, read)
                    val inIdx = codec.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        inBuf?.clear()
                        inBuf?.put(pcmChunk, 0, read)
                        val ptsUs = ((System.nanoTime() - startNs - totalPausedNs).coerceAtLeast(0L)) / 1000L
                        codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                    }
                }
                drainAudioOnce(codec, info)
            }
            val eosIdx = codec.dequeueInputBuffer(20_000L)
            if (eosIdx >= 0) {
                val ptsUs = ((System.nanoTime() - startNs - totalPausedNs).coerceAtLeast(0L)) / 1000L
                codec.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
            repeat(20) {
                if (drainAudioOnce(codec, info)) return
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Audio capture terminated: ${t.message}")
        } finally {
            _audioLevel.value = 0f
            runCatching { rec.stop() }
        }
    }

    private fun updateAudioRmsMeter(pcm: ByteArray, length: Int) {
        var sumSq = 0.0
        var samples = 0
        var i = 0
        while (i + 1 < length) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort().toDouble()
            sumSq += sample * sample
            samples++
            i += 2
        }
        if (samples > 0) {
            val rms = sqrt(sumSq / samples) / 32768.0
            val boosted = (rms * 4.2).toFloat().coerceIn(0f, 1f)
            _audioLevel.value = _audioLevel.value * 0.65f + boosted * 0.35f
        }
    }

    private fun drainAudioOnce(codec: MediaCodec, info: MediaCodec.BufferInfo): Boolean {
        while (true) {
            val outIdx = codec.dequeueOutputBuffer(info, 2_000L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = muxer?.addTrack(codec.outputFormat) ?: -1
                            maybeStartMuxerLocked()
                        }
                    }
                }
                outIdx >= 0 -> {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                muxer?.writeSampleData(audioTrackIndex, buf, info)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true
                }
            }
        }
    }

    private fun maybeStartMuxerLocked() {
        if (muxerStarted) return
        val ready = videoTrackIndex >= 0 && (!expectAudio || audioTrackIndex >= 0)
        if (ready) {
            muxer?.start()
            muxerStarted = true
        }
    }

    private fun queryActiveConfig(display: EGLDisplay, context: EGLContext): EGLConfig? {
        val configId = IntArray(1)
        EGL14.eglQueryContext(display, context, EGL14.EGL_CONFIG_ID, configId, 0)
        val attribs = intArrayOf(EGL14.EGL_CONFIG_ID, configId[0], EGL14.EGL_NONE)
        val configs = arrayOfNulls<EGLConfig>(1)
        val num = IntArray(1)
        if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && configs[0] != null) {
            return configs[0]
        }
        val fallback = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x0040,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        if (EGL14.eglChooseConfig(display, fallback, 0, configs, 0, 1, num, 0)) {
            return configs[0]
        }
        return null
    }

    private fun releaseEncoderEglSurfaceOnGlThread() {
        if (encoderEglSurface != EGL14.EGL_NO_SURFACE && encoderEglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglDestroySurface(encoderEglDisplay, encoderEglSurface)
        }
        encoderEglSurface = EGL14.EGL_NO_SURFACE
        encoderEglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun cleanupAll() {
        recording.set(false)
        paused.set(false)
        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { encoderInputSurface?.release() }
        encoderInputSurface = null

        runCatching { audioRecord?.release() }
        audioRecord = null

        runCatching { audioEncoder?.stop() }
        runCatching { audioEncoder?.release() }
        audioEncoder = null

        synchronized(muxerLock) {
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }
    }

    companion object {
        private const val TAG = "ReticleVideoRec"
        private const val EGL_RECORDABLE_ANDROID = 0x3142
    }
}
