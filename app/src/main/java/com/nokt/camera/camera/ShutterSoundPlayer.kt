package com.nokt.camera.camera

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Synthesizes a whisper-crisp mechanical rangefinder leaf-shutter click via AudioTrack
 * (zero bundled audio bloat, respects Silent Street Mode).
 */
class ShutterSoundPlayer {

    private val sampleRate = 44_100
    private val clickPcm: ShortArray by lazy { synthesizeLeafShutterClick() }

    fun playClick() {
        Thread({
            runCatching {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(clickPcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(clickPcm, 0, clickPcm.size)
                track.play()
                Thread.sleep(95)
                track.stop()
                track.release()
            }
        }, "ReticleShutterSfx").start()
    }

    private fun synthesizeLeafShutterClick(): ShortArray {
        val durationSec = 0.048
        val count = (sampleRate * durationSec).toInt()
        val out = ShortArray(count)
        val rng = Random(42)

        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            // Crisp dual-transient mechanical leaf shutter (blade open + soft metallic settle)
            val env1 = exp(-t * 210.0)
            val env2 = if (t > 0.011) exp(-(t - 0.011) * 165.0) * 0.55 else 0.0
            val metallic = sin(2.0 * Math.PI * 1950.0 * t) * 0.45 + sin(2.0 * Math.PI * 4200.0 * t) * 0.25
            val noise = (rng.nextDouble() * 2.0 - 1.0) * 0.55
            val sample = ((metallic + noise) * (env1 + env2) * 0.48).coerceIn(-1.0, 1.0)
            out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }
}
