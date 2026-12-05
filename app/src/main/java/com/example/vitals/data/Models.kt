package com.example.vitals.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

enum class Level { LOW, NORMAL, HIGH }

/** How a heart rate reading was taken. [label] is used on screen and by TalkBack. */
enum class HeartSource(val label: String) {
    CAMERA("camera scan"),
    SENSOR("heart rate sensor"),
    HAND("entered by hand"),
}

data class HeartRateReading(val id: Long, val time: Long, val bpm: Int, val source: HeartSource)

/** One drink of water. Amounts are stored in milliliters and shown in the user's chosen unit. */
data class WaterEntry(val id: Long, val time: Long, val ml: Int)

/** [label] is shown on screen; [spoken] is what TalkBack reads, since "fl oz" reads poorly. */
enum class WaterUnit(val label: String, val spoken: String) {
    OUNCES("oz", "ounces"),
    MILLILITERS("ml", "milliliters"),
}

/** The three daily goals shown on the Today tab. */
data class DailyGoals(val steps: Int, val waterMl: Int, val heartChecks: Int)

private const val ML_PER_OZ = 29.5735

fun mlFrom(value: Double, unit: WaterUnit): Int =
    (if (unit == WaterUnit.OUNCES) value * ML_PER_OZ else value).roundToInt()

fun formatWater(ml: Int, unit: WaterUnit): String =
    if (unit == WaterUnit.OUNCES) (ml / ML_PER_OZ).roundToInt().toString() else ml.toString()

/** A common rule of thumb: drink about half your weight in pounds, in ounces (about 33 ml per kg). */
fun suggestedWaterMl(weight: Double, unit: WaterUnit): Int =
    if (unit == WaterUnit.OUNCES) mlFrom(weight / 2.0, WaterUnit.OUNCES) else (weight * 33).roundToInt()

/** General adult resting range. Users should ask their doctor what is right for them. */
const val HEART_LOW_BPM = 60
const val HEART_HIGH_BPM = 100

fun heartLevel(bpm: Int): Level = when {
    bpm < HEART_LOW_BPM -> Level.LOW
    bpm > HEART_HIGH_BPM -> Level.HIGH
    else -> Level.NORMAL
}

fun heartLevelText(level: Level) = when (level) {
    Level.LOW -> "Below typical resting range"
    Level.NORMAL -> "Typical resting range"
    Level.HIGH -> "Above typical resting range"
}

fun isToday(millis: Long): Boolean =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate() == LocalDate.now()

private val timeFormat: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

private val clockFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)

fun formatTime(millis: Long): String =
    timeFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

/** Just the time of day, for lists that only show today. */
fun formatClock(millis: Long): String =
    clockFormat.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
