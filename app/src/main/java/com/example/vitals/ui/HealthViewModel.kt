package com.example.vitals.ui

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.vitals.data.DailyGoals
import com.example.vitals.data.HealthRepository
import com.example.vitals.data.HeartRateReading
import com.example.vitals.data.HeartSource
import com.example.vitals.data.WaterEntry
import com.example.vitals.data.WaterUnit
import com.example.vitals.sensors.HeartRateSensor
import com.example.vitals.sensors.StepCounter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class HealthViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = HealthRepository(app)
    private val stepCounter = StepCounter(app)
    private val heartSensor = HeartRateSensor(app)

    val stepSensorAvailable = stepCounter.available
    val heartSensorAvailable = heartSensor.available

    val heart: StateFlow<List<HeartRateReading>> = repo.heart
    val water: StateFlow<List<WaterEntry>> = repo.water
    val waterUnit: StateFlow<WaterUnit> = repo.waterUnit
    val goals: StateFlow<DailyGoals> = repo.goals

    // Permissions
    private val _stepPermission = MutableStateFlow(
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            granted(Manifest.permission.ACTIVITY_RECOGNITION)
    )
    val stepPermission: StateFlow<Boolean> = _stepPermission.asStateFlow()
    fun onStepPermission(granted: Boolean) { _stepPermission.value = granted }

    private val _heartPermission = MutableStateFlow(granted(Manifest.permission.BODY_SENSORS))
    val heartPermission: StateFlow<Boolean> = _heartPermission.asStateFlow()
    fun onHeartPermission(granted: Boolean) { _heartPermission.value = granted }

    private val _cameraPermission = MutableStateFlow(granted(Manifest.permission.CAMERA))
    val cameraPermission: StateFlow<Boolean> = _cameraPermission.asStateFlow()
    fun onCameraPermission(granted: Boolean) { _cameraPermission.value = granted }

    private fun granted(p: String) =
        ContextCompat.checkSelfPermission(getApplication(), p) == PackageManager.PERMISSION_GRANTED

    // Steps
    @OptIn(ExperimentalCoroutinesApi::class)
    val stepsToday: StateFlow<Int?> = _stepPermission
        .flatMapLatest { ok -> if (ok && stepCounter.available) stepCounter.stepsToday() else flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // Goals
    fun setGoals(goals: DailyGoals) = repo.setGoals(goals)

    // Heart rate measuring with a built-in heart rate sensor (watches and a few phones)
    private val _measuring = MutableStateFlow(false)
    val measuring: StateFlow<Boolean> = _measuring.asStateFlow()
    private val _liveBpm = MutableStateFlow<Int?>(null)
    val liveBpm: StateFlow<Int?> = _liveBpm.asStateFlow()
    private var measureJob: Job? = null

    fun startMeasuring() {
        measureJob?.cancel()
        _liveBpm.value = null
        measureJob = viewModelScope.launch {
            _measuring.value = true
            try {
                withTimeoutOrNull(MEASURE_MILLIS) {
                    heartSensor.readings().collect { _liveBpm.value = it }
                }
            } finally {
                _measuring.value = false
            }
        }
    }

    fun stopMeasuring() { measureJob?.cancel() }
    fun clearLiveBpm() { _liveBpm.value = null }

    // Readings
    fun addHeart(bpm: Int, source: HeartSource) = repo.addHeart(bpm, source)
    fun deleteHeart(r: HeartRateReading) = repo.deleteHeart(r)
    fun restoreHeart(r: HeartRateReading) = repo.restoreHeart(r)

    fun addWater(ml: Int) = repo.addWater(ml)
    fun deleteWater(e: WaterEntry) = repo.deleteWater(e)
    fun restoreWater(e: WaterEntry) = repo.restoreWater(e)
    fun setWaterUnit(u: WaterUnit) = repo.setWaterUnit(u)

    private companion object {
        const val MEASURE_MILLIS = 20_000L
    }
}
