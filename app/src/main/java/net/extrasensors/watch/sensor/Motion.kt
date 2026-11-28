package net.extrasensors.watch.sensor

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.sqrt

/**
 * Detecta repouso pelo acelerômetro (sem permissão especial): lê alguns segundos e mede a
 * variação da aceleração. Medições automáticas de HRV só rodam em repouso, porque o movimento
 * estraga os intervalos entre batimentos do sensor óptico.
 */
class MotionSource(context: Context) {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val sensor: Sensor? = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    val available get() = sensor != null

    /** Desvio-padrão da magnitude da aceleração (m/s²) em [durationMs]; null sem leituras. */
    suspend fun motionStd(durationMs: Long = 6_000): Double? {
        val s = sensor ?: return null
        val values = mutableListOf<Double>()
        withTimeoutOrNull(durationMs) {
            callbackFlow {
                val l = object : SensorEventListener {
                    override fun onSensorChanged(e: SensorEvent) {
                        trySend(sqrt((e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]).toDouble()))
                    }
                    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
                }
                sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
                awaitClose { sm.unregisterListener(l) }
            }.collect { values += it }
        }
        if (values.size < 5) return null
        val m = values.average()
        return sqrt(values.sumOf { (it - m) * (it - m) } / (values.size - 1))
    }

    companion object {
        /** Abaixo disso o pulso está parado o bastante para medir (≈ sentado, deitado ou dormindo). */
        const val STILL_STD = 0.25
    }
}
