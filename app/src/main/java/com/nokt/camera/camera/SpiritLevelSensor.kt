package com.nokt.camera.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

data class HorizonLevelState(
    val rollDegrees: Float = 0f,
    val isLevel: Boolean = false,
    val isVisible: Boolean = false
)

/**
 * Low-pass filtered gravity/accelerometer spirit level for precision horizon framing.
 * Hides automatically when the phone is laid nearly flat facing straight up/down.
 */
class SpiritLevelSensor(
    context: Context,
    private val onLevelChanged: (HorizonLevelState) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravitySensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private var smoothedRoll = 0f
    private var lastEmitMs = 0L

    fun start() {
        gravitySensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun stop() {
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        if (now - lastEmitMs < 32L) return
        lastEmitMs = now

        val ax = event.values[0]
        val ay = event.values[1]
        val az = event.values[2]
        val mag = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(0.001f)

        // Hide horizon bar when camera is aimed nearly straight down/up (flat lay)
        val flatFactor = abs(az / mag)
        if (flatFactor > 0.85f) {
            onLevelChanged(HorizonLevelState(rollDegrees = 0f, isLevel = false, isVisible = false))
            return
        }

        // Portrait upright roll angle: 0° when perfectly level
        var rawDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
        // Normalize near nearest 90° cardinal orientation (portrait or landscape)
        rawDeg = when {
            rawDeg > 45f && rawDeg <= 135f -> rawDeg - 90f
            rawDeg < -45f && rawDeg >= -135f -> rawDeg + 90f
            rawDeg > 135f -> rawDeg - 180f
            rawDeg < -135f -> rawDeg + 180f
            else -> rawDeg
        }

        smoothedRoll = smoothedRoll * 0.78f + rawDeg * 0.22f
        val isLevel = abs(smoothedRoll) <= 1.1f
        onLevelChanged(
            HorizonLevelState(
                rollDegrees = smoothedRoll.coerceIn(-45f, 45f),
                isLevel = isLevel,
                isVisible = true
            )
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
