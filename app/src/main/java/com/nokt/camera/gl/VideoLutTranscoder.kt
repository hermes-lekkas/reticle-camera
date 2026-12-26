package com.nokt.camera.gl

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Offline OpenGL ES 3.0 Video 3D LUT Transcoder for Reticle Lab:
 * Decodes gallery MP4 frames into an OES SurfaceTexture, applies the exact Reticle 3D LUT +
 * tone/halation/grain/vignette fragment shader, encodes to H.264, and preserves original audio.
 */
class VideoLutTranscoder(private val context: Context) {

    suspend fun transcodeVideo(
        sourceUri: Uri,
        destFile: File,
        lut: CubeLut,
        params: LookParameters,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.Default) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            val durationUs: Long
            val rotationDeg: Int
            try {
                retriever.setDataSource(context, sourceUri)
                durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 1000L) * 1000L
                rotationDeg = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally {
                retriever.release()
            }

            val videoExtractor = MediaExtractor().apply { setDataSource(context, sourceUri, null) }
            val audioExtractor = MediaExtractor().apply { setDataSource(context, sourceUri, null) }

            var videoTrack = -1
            var audioTrack = -1
            var inputVideoFormat: MediaFormat? = null
            var inputAudioFormat: MediaFormat? = null

            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoTrack < 0) {
                    videoTrack = i
                    inputVideoFormat = fmt
                } else if (mime.startsWith("audio/") && audioTrack < 0) {
                    audioTrack = i
                    inputAudioFormat = fmt
                }
            }
            require(videoTrack >= 0 && inputVideoFormat != null) { "No video track found in selected file" }
            videoExtractor.selectTrack(videoTrack)
            if (audioTrack >= 0) audioExtractor.selectTrack(audioTrack)

            val rawW = inputVideoFormat.getInteger(MediaFormat.KEY_WIDTH)
            val rawH = inputVideoFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val encW = ((rawW.coerceAtMost(1920)) / 16) * 16
            val encH = ((rawH.coerceAtMost(1920)) / 16) * 16
            val fps = if (inputVideoFormat.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                inputVideoFormat.getInteger(MediaFormat.KEY_FRAME_RATE).coerceIn(24, 60)
            } else 30

            val encFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, encW, encH).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 18_000_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709)
                setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
                setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
            }

            val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder.configure(encFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encInputSurface = encoder.createInputSurface()
            encoder.start()

            // Set up dedicated EGL14 ES 3.0 context targeting encoder's input surface
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            EGL14.eglInitialize(display, ver, 0, ver, 1)
            val cfgAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, 0x0040,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                0x3142, 1, // EGL_RECORDABLE_ANDROID
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            EGL14.eglChooseConfig(display, cfgAttribs, 0, configs, 0, 1, num, 0)
            val eglConfig = configs[0] ?: error("No recordable EGLConfig")
            val eglCtx = EGL14.eglCreateContext(
                display, eglConfig, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
            )
            val eglSurface = EGL14.eglCreateWindowSurface(
                display, eglConfig, encInputSurface, intArrayOf(EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglCtx)

            val program = Shaders.compileProgram(
                Shaders.VIEWFINDER_VERTEX_SHADER,
                Shaders.VIEWFINDER_FRAGMENT_SHADER
            )
            val lutManager = LutTextureManager().apply { upload(lut) }

            val oesIds = IntArray(1)
            GLES30.glGenTextures(1, oesIds, 0)
            val oesTex = oesIds[0]
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            var frameLatch = CountDownLatch(1)
            val decodeSt = SurfaceTexture(oesTex).apply {
                setOnFrameAvailableListener { frameLatch.countDown() }
            }
            val decodeSurface = Surface(decodeSt)

            val decMime = inputVideoFormat.getString(MediaFormat.KEY_MIME)!!
            val decoder = MediaCodec.createDecoderByType(decMime)
            decoder.configure(inputVideoFormat, decodeSurface, null, 0)
            decoder.start()

            val muxer = MediaMuxer(destFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
                if (rotationDeg in setOf(0, 90, 180, 270)) setOrientationHint(rotationDeg)
            }
            var muxVideoTrack = -1
            var muxAudioTrack = -1
            var muxerStarted = false

            val quadBuf = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f))
                position(0)
            }
            val identity = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
            val texMat = FloatArray(16)

            val decInfo = MediaCodec.BufferInfo()
            val encInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var frameIdx = 0

            try {
                while (!encoderDone) {
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val buf = decoder.getInputBuffer(inIdx)!!
                            val sampleSize = videoExtractor.readSampleData(buf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, videoExtractor.sampleTime, 0)
                                videoExtractor.advance()
                            }
                        }
                    }

                    if (!decoderDone) {
                        val outIdx = decoder.dequeueOutputBuffer(decInfo, 5_000L)
                        if (outIdx >= 0) {
                            val render = decInfo.size > 0
                            if (render) frameLatch = CountDownLatch(1)
                            decoder.releaseOutputBuffer(outIdx, render)
                            if (render && frameLatch.await(500, TimeUnit.MILLISECONDS)) {
                                decodeSt.updateTexImage()
                                decodeSt.getTransformMatrix(texMat)
                                drawGradedFrame(
                                    program, oesTex, lutManager, params,
                                    identity, texMat, encW, encH, quadBuf, frameIdx / fps.toFloat()
                                )
                                EGLExt.eglPresentationTimeANDROID(display, eglSurface, decInfo.presentationTimeUs * 1000L)
                                EGL14.eglSwapBuffers(display, eglSurface)
                                frameIdx++
                                if (durationUs > 0L) {
                                    onProgress((decInfo.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.95f))
                                }
                            }
                            if ((decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                decoderDone = true
                                encoder.signalEndOfInputStream()
                            }
                        }
                    }

                    // Drain encoder
                    val encOut = encoder.dequeueOutputBuffer(encInfo, 5_000L)
                    when {
                        encOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            muxVideoTrack = muxer.addTrack(encoder.outputFormat)
                            if (audioTrack >= 0 && inputAudioFormat != null) {
                                muxAudioTrack = muxer.addTrack(inputAudioFormat)
                            }
                            muxer.start()
                            muxerStarted = true
                        }
                        encOut >= 0 -> {
                            val outBuf = encoder.getOutputBuffer(encOut)
                            if (muxerStarted && outBuf != null && encInfo.size > 0 &&
                                (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                            ) {
                                outBuf.position(encInfo.offset)
                                outBuf.limit(encInfo.offset + encInfo.size)
                                muxer.writeSampleData(muxVideoTrack, outBuf, encInfo)
                            }
                            encoder.releaseOutputBuffer(encOut, false)
                            if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                encoderDone = true
                            }
                        }
                    }
                }

                // Passthrough copy of original audio track cleanly without re-encoding
                if (muxerStarted && muxAudioTrack >= 0) {
                    val audioBuf = ByteBuffer.allocateDirect(256 * 1024)
                    val audioInfo = MediaCodec.BufferInfo()
                    while (true) {
                        val size = audioExtractor.readSampleData(audioBuf, 0)
                        if (size < 0) break
                        audioInfo.offset = 0
                        audioInfo.size = size
                        audioInfo.presentationTimeUs = audioExtractor.sampleTime
                        audioInfo.flags = audioExtractor.sampleFlags
                        muxer.writeSampleData(muxAudioTrack, audioBuf, audioInfo)
                        audioExtractor.advance()
                    }
                }
                onProgress(1f)
            } finally {
                runCatching { decoder.stop(); decoder.release() }
                runCatching { encoder.stop(); encoder.release() }
                runCatching { if (muxerStarted) muxer.stop(); muxer.release() }
                runCatching { videoExtractor.release(); audioExtractor.release() }
                runCatching { decodeSurface.release(); decodeSt.release(); encInputSurface.release() }
                lutManager.release()
                GLES30.glDeleteTextures(1, intArrayOf(oesTex), 0)
                GLES30.glDeleteProgram(program)
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, eglSurface)
                EGL14.eglDestroyContext(display, eglCtx)
                // Never eglTerminate(EGL_DEFAULT_DISPLAY): it kills the process-wide display
                // shared with the viewfinder renderer and concurrent offscreen passes.
                EGL14.eglReleaseThread()
            }
            destFile
        }
    }

    private fun drawGradedFrame(
        program: Int,
        oesTex: Int,
        lutManager: LutTextureManager,
        params: LookParameters,
        viewportMat: FloatArray,
        texMat: FloatArray,
        w: Int,
        h: Int,
        quadBuf: java.nio.FloatBuffer,
        timeSec: Float
    ) {
        GLES30.glViewport(0, 0, w, h)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glUseProgram(program)

        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uViewportMatrix"), 1, false, viewportMat, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(program, "uTexMatrix"), 1, false, texMat, 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTex)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uCameraTex"), 0)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutManager.textureId)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uLutTex"), 1)

        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLutSize"), lutManager.lutSize.toFloat())
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uDomainMin"), 1, lutManager.domainMin, 0)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uDomainMax"), 1, lutManager.domainMax, 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLutIntensity"), params.lutIntensity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uExposure"), params.exposureEv)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uContrast"), params.contrast)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uHighlights"), params.highlights)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uShadows"), params.shadows)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uWhites"), params.whites)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uBlacks"), params.blacks)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTemperature"), params.temperature)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTint"), params.tint)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSaturation"), params.saturation)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVibrance"), params.vibrance)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSharpening"), params.sharpening)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uPhotonicStrength"), params.photonicStrength)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uClarity"), params.clarity)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uHalation"), params.halationAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uGrainAmount"), params.grainAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uVignetteAmount"), params.vignetteAmount)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uTime"), timeSec)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uLogProfile"), if (params.logProfileEnabled) 1f else 0f)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uFocusPeakingEnabled"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uZebraEnabled"), 0)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uFalseColorEnabled"), 0)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uSplitPosition"), 0f)
        GLES30.glUniform2f(GLES30.glGetUniformLocation(program, "uTexelStep"), 1f / w, 1f / h)

        quadBuf.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, quadBuf)
        quadBuf.position(2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, quadBuf)

        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
    }
}
