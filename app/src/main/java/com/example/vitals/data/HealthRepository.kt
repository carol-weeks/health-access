package com.example.vitals.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Stores readings on the device only, in private app storage. */
class HealthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("vitals", Context.MODE_PRIVATE)

    private val _heart = MutableStateFlow(loadHeart())
    val heart: StateFlow<List<HeartRateReading>> = _heart.asStateFlow()

    private val _water = MutableStateFlow(loadWater())
    val water: StateFlow<List<WaterEntry>> = _water.asStateFlow()

    private val _waterUnit = MutableStateFlow(
        runCatching { WaterUnit.valueOf(prefs.getString(KEY_WATER_UNIT, null)!!) }
            .getOrDefault(WaterUnit.OUNCES)
    )
    val waterUnit: StateFlow<WaterUnit> = _waterUnit.asStateFlow()

    private val _goals = MutableStateFlow(
        DailyGoals(
            steps = prefs.getInt(KEY_STEP_GOAL, 8000),
            waterMl = prefs.getInt(KEY_WATER_GOAL, 1900), // about 64 ounces
            heartChecks = prefs.getInt(KEY_HEART_GOAL, 1),
        )
    )
    val goals: StateFlow<DailyGoals> = _goals.asStateFlow()

    // Heart rate

    fun addHeart(bpm: Int, source: HeartSource): HeartRateReading {
        val r = HeartRateReading(System.nanoTime(), System.currentTimeMillis(), bpm, source)
        putHeart(listOf(r) + _heart.value)
        return r
    }

    fun deleteHeart(r: HeartRateReading) = putHeart(_heart.value.filterNot { it.id == r.id })
    fun restoreHeart(r: HeartRateReading) =
        putHeart((_heart.value + r).sortedByDescending { it.time })

    // Water

    fun addWater(ml: Int): WaterEntry {
        val e = WaterEntry(System.nanoTime(), System.currentTimeMillis(), ml)
        putWater(listOf(e) + _water.value)
        return e
    }

    fun deleteWater(e: WaterEntry) = putWater(_water.value.filterNot { it.id == e.id })
    fun restoreWater(e: WaterEntry) =
        putWater((_water.value + e).sortedByDescending { it.time })

    fun setWaterUnit(unit: WaterUnit) {
        _waterUnit.value = unit
        prefs.edit().putString(KEY_WATER_UNIT, unit.name).apply()
    }

    // Goals

    fun setGoals(goals: DailyGoals) {
        _goals.value = goals
        prefs.edit()
            .putInt(KEY_STEP_GOAL, goals.steps)
            .putInt(KEY_WATER_GOAL, goals.waterMl)
            .putInt(KEY_HEART_GOAL, goals.heartChecks)
            .apply()
    }

    // Saving and loading

    private fun putHeart(list: List<HeartRateReading>) {
        _heart.value = list
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("id", it.id).put("time", it.time)
                .put("bpm", it.bpm).put("source", it.source.name))
        }
        prefs.edit().putString(KEY_HEART, arr.toString()).apply()
    }

    private fun putWater(list: List<WaterEntry>) {
        // Keep about a year of drinks so storage stays small.
        val kept = list.take(5000)
        _water.value = kept
        val arr = JSONArray()
        kept.forEach { arr.put(JSONObject().put("id", it.id).put("time", it.time).put("ml", it.ml)) }
        prefs.edit().putString(KEY_WATER, arr.toString()).apply()
    }

    private fun loadHeart(): List<HeartRateReading> = parse(KEY_HEART) {
        // Version 0.1 saved only a true or false "sensor" flag.
        val source = runCatching { HeartSource.valueOf(it.getString("source")) }.getOrElse { _ ->
            if (it.optBoolean("sensor")) HeartSource.SENSOR else HeartSource.HAND
        }
        HeartRateReading(it.getLong("id"), it.getLong("time"), it.getInt("bpm"), source)
    }

    private fun loadWater(): List<WaterEntry> = parse(KEY_WATER) {
        WaterEntry(it.getLong("id"), it.getLong("time"), it.getInt("ml"))
    }

    private fun <T> parse(key: String, map: (JSONObject) -> T): List<T> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { map(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private companion object {
        const val KEY_HEART = "heart"
        const val KEY_WATER = "water"
        const val KEY_WATER_UNIT = "water_unit"
        const val KEY_STEP_GOAL = "step_goal"
        const val KEY_WATER_GOAL = "water_goal_ml"
        const val KEY_HEART_GOAL = "heart_checks_goal"
    }
}
