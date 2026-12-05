package com.example.vitals.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitals.data.DailyGoals
import com.example.vitals.data.WaterUnit
import com.example.vitals.data.formatWater
import com.example.vitals.data.isToday
import com.example.vitals.data.mlFrom
import com.example.vitals.data.suggestedWaterMl
import kotlinx.coroutines.launch
import java.text.NumberFormat

@Composable
fun TodayScreen(vm: HealthViewModel, snackbar: SnackbarHostState, modifier: Modifier) {
    val goals by vm.goals.collectAsStateWithLifecycle()
    val steps by vm.stepsToday.collectAsStateWithLifecycle()
    val water by vm.water.collectAsStateWithLifecycle()
    val heart by vm.heart.collectAsStateWithLifecycle()
    val unit by vm.waterUnit.collectAsStateWithLifecycle()
    val nf = remember { NumberFormat.getIntegerInstance() }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    val waterToday = water.filter { isToday(it.time) }.sumOf { it.ml }
    val checksToday = heart.count { isToday(it.time) }
    val stepsMet = steps != null && steps!! >= goals.steps
    val waterMet = waterToday >= goals.waterMl
    val heartMet = checksToday >= goals.heartChecks
    val met = listOf(stepsMet, waterMet, heartMet).count { it }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            when (met) {
                3 -> "All 3 daily goals met. Great work!"
                0 -> "0 of 3 daily goals met so far."
                else -> "$met of 3 daily goals met so far."
            },
            style = MaterialTheme.typography.titleLarge,
        )

        SectionHeading("Your goals today")

        val stepCount = steps
        GoalCard(
            name = "Steps",
            done = stepCount ?: 0,
            goal = goals.steps,
            shown = if (stepCount == null) "Steps not available" else
                "${nf.format(stepCount)} of ${nf.format(goals.steps)} steps",
            spoken = if (stepCount == null) "Steps: not available. Open the Steps tab to allow step counting." else
                "Steps: ${nf.format(stepCount)} of ${nf.format(goals.steps)}.",
        )
        GoalCard(
            name = "Water",
            done = waterToday,
            goal = goals.waterMl,
            shown = "${formatWater(waterToday, unit)} of ${formatWater(goals.waterMl, unit)} ${unit.label}",
            spoken = "Water: ${formatWater(waterToday, unit)} of ${formatWater(goals.waterMl, unit)} ${unit.spoken}.",
        )
        GoalCard(
            name = "Heart rate checks",
            done = checksToday,
            goal = goals.heartChecks,
            shown = "$checksToday of ${goals.heartChecks} ${checks(goals.heartChecks)}",
            spoken = "Heart rate checks: $checksToday of ${goals.heartChecks}.",
        )

        SectionHeading("Set your daily goals")
        var stepInput by rememberSaveable { mutableStateOf("") }
        var waterInput by rememberSaveable { mutableStateOf("") }
        var heartInput by rememberSaveable { mutableStateOf("") }
        var weightInput by rememberSaveable { mutableStateOf("") }
        var stepError by remember { mutableStateOf<String?>(null) }
        var waterError by remember { mutableStateOf<String?>(null) }
        var heartError by remember { mutableStateOf<String?>(null) }
        var weightError by remember { mutableStateOf<String?>(null) }

        val saveGoals: () -> Unit = save@{
            // Empty boxes keep the current goal.
            val newSteps = if (stepInput.isBlank()) goals.steps else stepInput.trim().toIntOrNull()
            val waterValue = waterInput.trim().replace(',', '.').toDoubleOrNull()
            val newWater = if (waterInput.isBlank()) goals.waterMl else waterValue?.let { mlFrom(it, unit) }
            val newHeart = if (heartInput.isBlank()) goals.heartChecks else heartInput.trim().toIntOrNull()
            stepError = if (newSteps == null || newSteps !in 100..100_000) "Enter between 100 and 100,000 steps" else null
            waterError = if (newWater == null || newWater !in 250..10_000)
                "Enter between ${formatWater(250, unit)} and ${formatWater(10_000, unit)} ${unit.label}" else null
            heartError = if (newHeart == null || newHeart !in 0..10) "Enter between 0 and 10 checks" else null
            if (stepError != null || waterError != null || heartError != null) return@save
            vm.setGoals(DailyGoals(newSteps!!, newWater!!, newHeart!!))
            stepInput = ""
            waterInput = ""
            heartInput = ""
            focus.clearFocus()
            scope.launch { snackbar.showSnackbar("Daily goals saved.") }
        }

        NumberField(
            stepInput, { stepInput = it; stepError = null },
            "Daily steps (now ${nf.format(goals.steps)})", stepError, false, saveGoals,
        )
        NumberField(
            waterInput, { waterInput = it; waterError = null },
            "Daily water in ${unit.spoken} (now ${formatWater(goals.waterMl, unit)})", waterError, true, saveGoals,
        )
        NumberField(
            heartInput, { heartInput = it; heartError = null },
            "Heart rate checks a day (now ${goals.heartChecks})", heartError, false, saveGoals,
        )
        Button(onClick = saveGoals, modifier = Modifier.fillMaxWidth()) { Text("Save goals") }

        SectionHeading("Water goal from your weight")
        val weightUnit = if (unit == WaterUnit.OUNCES) "pounds" else "kilograms"
        val suggest: () -> Unit = {
            val w = weightInput.trim().replace(',', '.').toDoubleOrNull()
            val ok = w != null && (if (weightUnit == "pounds") w in 50.0..700.0 else w in 20.0..320.0)
            if (!ok) {
                weightError = "Enter your weight in $weightUnit"
            } else {
                val ml = suggestedWaterMl(w!!, unit).coerceIn(250, 10_000)
                vm.setGoals(goals.copy(waterMl = ml))
                weightInput = ""
                weightError = null
                focus.clearFocus()
                scope.launch {
                    snackbar.showSnackbar("Water goal set to ${formatWater(ml, unit)} ${unit.spoken} a day.")
                }
            }
        }
        NumberField(weightInput, { weightInput = it; weightError = null }, "Your weight in $weightUnit", weightError, true, suggest)
        OutlinedButton(onClick = suggest, modifier = Modifier.fillMaxWidth()) { Text("Set water goal from weight") }
        Text(
            "This uses a common rule of thumb: about half your weight in pounds, in ounces of water. " +
                "Heat, exercise and some health conditions change what you need. Ask your doctor if you are not sure.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private fun checks(n: Int) = if (n == 1) "check" else "checks"

/** One goal: TalkBack reads the whole card as one sentence, ending with goal met or the percent done. */
@Composable
private fun GoalCard(name: String, done: Int, goal: Int, shown: String, spoken: String) {
    val fraction = if (goal > 0) (done.toFloat() / goal).coerceIn(0f, 1f) else 1f
    val reached = done >= goal
    val percent = (fraction * 100).toInt()
    val status = if (reached) "Goal met" else "$percent percent"
    SummaryCard("$spoken $status.") {
        Text(name, style = MaterialTheme.typography.labelLarge)
        Text(shown, style = MaterialTheme.typography.titleLarge)
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
        Text(if (reached) "Goal met" else "$percent%", style = MaterialTheme.typography.titleMedium)
    }
}
