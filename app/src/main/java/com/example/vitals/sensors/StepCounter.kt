package com.example.vitals.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.time.LocalDate

/**
 * Uses the hardware step counter, which counts all the time (even with the app closed)
 * and resets only on reboot. We store the last counter value and add the difference
 * to today's total each time a new value arrives.
 */
class StepCounter(context: Context) {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    private val prefs = context.getSharedPreferences("steps", Context.MODE_PRIVATE)

    val available: Boolean get() = sensor != null

    fun stepsToday(): Flow<Int> = callbackFlow {
        val s = sensor ?: run { close(); return@callbackFlow }
        trySend(savedStepsToday())
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(record(event.values[0].toLong()))
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, s, SensorManager.SENSOR_DELAY_UI)
        awaitClose { sensorManager.unregisterListener(listener) }
    }

    private fun today() = LocalDate.now().toString()

    private fun savedStepsToday(): Int =
        if (prefs.getString(KEY_DAY, null) == today()) prefs.getInt(KEY_STEPS, 0) else 0

    @Synchronized
    private fun record(counter: Long): Int {
        val today = today()
        val sameDay = prefs.getString(KEY_DAY, null) == today
        val last = prefs.getLong(KEY_LAST, -1L)
        var steps = if (sameDay) prefs.getInt(KEY_STEPS, 0) else 0
        if (sameDay && last >= 0) {
            // A smaller value means the phone rebooted and the counter restarted at zero.
            val delta = if (counter >= last) counter - last else counter
            steps += delta.toInt()
        }
        prefs.edit()
            .putString(KEY_DAY, today)
            .putLong(KEY_LAST, counter)
            .putInt(KEY_STEPS, steps)
            .apply()
        return steps
    }

    private companion object {
        const val KEY_DAY = "day"
        const val KEY_LAST = "last_counter"
        const val KEY_STEPS = "steps_today"
    }
}
