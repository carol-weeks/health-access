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
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import com.example.vitals.data.WaterUnit
import com.example.vitals.data.formatClock
import com.example.vitals.data.formatWater
import com.example.vitals.data.isToday
import com.example.vitals.data.mlFrom
import kotlinx.coroutines.launch

/** A quick-add button: what it is called and how much it adds in each unit. */
private data class Drink(val name: String, val ounces: Int, val ml: Int)

private val drinks = listOf(
    Drink("glass", 8, 250),
    Drink("bottle", 16, 500),
)

@Composable
fun WaterScreen(vm: HealthViewModel, snackbar: SnackbarHostState, modifier: Modifier) {
    val entries by vm.water.collectAsStateWithLifecycle()
    val unit by vm.waterUnit.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    val today = entries.filter { isToday(it.time) }
    val total = today.sumOf { it.ml }
    val goal = goals.waterMl

    fun added(ml: Int) {
        val newTotal = total + ml
        val left = goal - newTotal
        val after = if (left <= 0) "Daily goal met!" else "${formatWater(left, unit)} ${unit.spoken} to go."
        scope.launch {
            snackbar.showSnackbar("Added ${formatWater(ml, unit)} ${unit.spoken}. $after")
        }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val fraction = if (goal > 0) (total.toFloat() / goal).coerceIn(0f, 1f) else 1f
        val percent = (fraction * 100).toInt()
        val reached = total >= goal
        SummaryCard(
            "Water today: ${formatWater(total, unit)} of ${formatWater(goal, unit)} ${unit.spoken}. " +
                if (reached) "Goal met." else "$percent percent of goal."
        ) {
            Text("${formatWater(total, unit)} ${unit.label}", style = MaterialTheme.typography.displayMedium)
            Text("water today, goal ${formatWater(goal, unit)} ${unit.label}", style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
            Text(if (reached) "Goal met!" else "$percent% of goal", style = MaterialTheme.typography.titleMedium)
        }

        SectionHeading("Add a drink")
        drinks.forEach { d ->
            val ml = if (unit == WaterUnit.OUNCES) mlFrom(d.ounces.toDouble(), unit) else d.ml
            val amount = if (unit == WaterUnit.OUNCES) d.ounces else d.ml
            Button(
                onClick = { vm.addWater(ml); added(ml) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Add a ${d.name}, $amount ${unit.spoken}") }
        }

        var input by rememberSaveable { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val save: () -> Unit = {
            val v = input.trim().replace(',', '.').toDoubleOrNull()
            val ml = v?.let { mlFrom(it, unit) }
            if (ml == null || ml !in 10..3000) {
                error = "Enter an amount up to ${formatWater(3000, unit)} ${unit.label}"
            } else {
                vm.addWater(ml)
                input = ""
                error = null
                focus.clearFocus()
                added(ml)
            }
        }
        NumberField(input, { input = it; error = null }, "Other amount (${unit.spoken})", error, true, save)
        OutlinedButton(onClick = save, modifier = Modifier.fillMaxWidth()) { Text("Add this amount") }

        SectionHeading("Today's drinks")
        if (today.isEmpty()) Text("Nothing logged today.")
        today.forEach { e ->
            val amount = "${formatWater(e.ml, unit)} ${unit.spoken}"
            HistoryRow(
                title = "${formatWater(e.ml, unit)} ${unit.label}",
                subtitle = formatClock(e.time),
                spoken = "$amount at ${formatClock(e.time)}",
                deleteLabel = "Delete $amount from ${formatClock(e.time)}",
                onDelete = {
                    vm.deleteWater(e)
                    scope.launch {
                        val result = snackbar.showSnackbar(
                            "Drink deleted", actionLabel = "Undo", duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.restoreWater(e)
                    }
                },
            )
        }

        SectionHeading("Units")
        RadioGroup(WaterUnit.entries, unit, { "${it.spoken.replaceFirstChar(Char::uppercase)} (${it.label})" }) {
            vm.setWaterUnit(it)
        }

        SectionHeading("About water")
        Text(
            "A phone cannot measure how much water is in your body. Log what you drink here " +
                "and the app tracks it against your daily goal. To change your goal, go to the Today tab.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
