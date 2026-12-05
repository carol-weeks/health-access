package com.example.vitals.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.NumberFormat

@Composable
fun StepsScreen(vm: HealthViewModel, modifier: Modifier) {
    val steps by vm.stepsToday.collectAsStateWithLifecycle()
    val goals by vm.goals.collectAsStateWithLifecycle()
    val goal = goals.steps
    val permitted by vm.stepPermission.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.onStepPermission(it)
    }
    val nf = remember { NumberFormat.getIntegerInstance() }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            !vm.stepSensorAvailable -> Text(
                "This phone does not have a step sensor, so steps cannot be counted.",
                style = MaterialTheme.typography.bodyLarge,
            )
            !permitted -> {
                Text(
                    "To count your steps, this app needs permission to read physical activity.",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Button(
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            launcher.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Allow step counting") }
            }
            steps == null -> Text("Waiting for the step sensor…")
            else -> {
                val count = steps ?: 0
                val fraction = if (goal > 0) (count.toFloat() / goal).coerceIn(0f, 1f) else 0f
                val percent = (fraction * 100).toInt()
                val reached = count >= goal
                val spoken = buildString {
                    append("Steps today: ${nf.format(count)}. Goal: ${nf.format(goal)}. ")
                    append(if (reached) "Goal reached." else "$percent percent of goal.")
                }
                SummaryCard(spoken) {
                    Text(nf.format(count), style = MaterialTheme.typography.displayMedium)
                    Text("steps today, goal ${nf.format(goal)}", style = MaterialTheme.typography.bodyLarge)
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    )
                    Text(
                        if (reached) "Goal reached!" else "$percent% of goal",
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }

        Text(
            "To change your daily step goal, go to the Today tab.",
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(
            "Your phone counts steps even when this app is closed. Open the app at least once a day " +
                "so steps are added to the right day.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
