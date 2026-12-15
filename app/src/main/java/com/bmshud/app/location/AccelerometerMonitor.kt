package com.bmshud.app.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.sqrt

class AccelerometerMonitor(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val samples = ArrayDeque<Sample>()
    var available: Boolean = sensor != null
        private set

    fun start(): Boolean {
        val target = sensor
        if (target == null) {
            available = false
            return false
        }
        available = sensorManager.registerListener(this, target, SensorManager.SENSOR_DELAY_GAME)
        return available
    }

    @Synchronized
    fun stop() {
        sensorManager.unregisterListener(this)
        samples.clear()
    }

    @Synchronized
    fun standardDeviation(now: Long = System.currentTimeMillis()): Double? {
        prune(now)
        if (samples.size < MIN_SAMPLES) return null
        val span = samples.last().timestamp - samples.first().timestamp
        if (span < MIN_SPAN_MS) return null
        val mean = samples.sumOf { it.magnitude } / samples.size
        val variance = samples.sumOf { (it.magnitude - mean) * (it.magnitude - mean) } / samples.size
        return sqrt(variance)
    }

    @Synchronized
    override fun onSensorChanged(event: SensorEvent) {
        val now = System.currentTimeMillis()
        val magnitude = sqrt(
            (event.values[0] * event.values[0] + event.values[1] * event.values[1] +
                event.values[2] * event.values[2]).toDouble(),
        ) / SensorManager.GRAVITY_EARTH
        samples.addLast(Sample(now, magnitude))
        prune(now)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun prune(now: Long) {
        while (samples.firstOrNull()?.let { now - it.timestamp > WINDOW_MS } == true) samples.removeFirst()
    }

    private data class Sample(val timestamp: Long, val magnitude: Double)

    companion object {
        private const val WINDOW_MS = 5_000L
        private const val MIN_SAMPLES = 10
        private const val MIN_SPAN_MS = 2_500L
    }
}
