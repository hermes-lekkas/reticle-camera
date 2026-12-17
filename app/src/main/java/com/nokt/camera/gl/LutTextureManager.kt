package com.nokt.camera.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Manages a 3D LUT uploaded strictly as GL_RGBA8 (GL_RGBA / GL_UNSIGNED_BYTE) with GL_LINEAR
 * trilinear filtering. Guaranteed across 100% of OpenGL ES 3.0 GPUs (Adreno, Mali, PowerVR)
 * without requiring OES_texture_float_linear.
 */
class LutTextureManager {

    var textureId: Int = 0
        private set

    var lutSize: Int = 2
        private set

    var domainMin: FloatArray = floatArrayOf(0f, 0f, 0f)
        private set

    var domainMax: FloatArray = floatArrayOf(1f, 1f, 1f)
        private set

    fun initializeWithIdentity() {
        upload(CubeLut.identity())
    }

    fun upload(lut: CubeLut) {
        if (textureId == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            textureId = ids[0]
        }

        val buffer = ByteBuffer.allocateDirect(lut.rgbaBytes.size)
            .order(ByteOrder.nativeOrder())
        buffer.put(lut.rgbaBytes)
        buffer.position(0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, textureId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)

        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D,
            0,
            GLES30.GL_RGBA8,
            lut.size,
            lut.size,
            lut.size,
            0,
            GLES30.GL_RGBA,
            GLES30.GL_UNSIGNED_BYTE,
            buffer
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)

        lutSize = lut.size
        domainMin = lut.domainMin.copyOf()
        domainMax = lut.domainMax.copyOf()
    }

    fun release() {
        if (textureId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
            textureId = 0
        }
    }
}
