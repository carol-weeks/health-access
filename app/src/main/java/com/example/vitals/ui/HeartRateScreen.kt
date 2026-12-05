package com.example.vitals.ui

import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.vitals.data.HeartSource
import com.example.vitals.data.formatTime
import com.example.vitals.data.heartLevel
import com.example.vitals.data.heartLevelText
import com.example.vitals.sensors.CameraPulseScanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun HeartRateScreen(vm: HealthViewModel, snackbar: SnackbarHostState, modifier: Modifier) {
    val readings by vm.heart.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun saved(bpm: Int) = scope.launch {
        snackbar.showSnackbar("Saved $bpm beats per minute. ${heartLevelText(heartLevel(bpm))}.")
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val latest = readings.firstOrNull()
        if (latest == null) {
            Text("No heart rate readings yet.", style = MaterialTheme.typography.bodyLarge)
        } else {
            val level = heartLevelText(heartLevel(latest.bpm))
            SummaryCard("Latest heart rate: ${latest.bpm} beats per minute. $level. Taken ${formatTime(latest.time)}.") {
                Text("Latest", style = MaterialTheme.typography.labelLarge)
                Text("${latest.bpm} bpm", style = MaterialTheme.typography.displayMedium)
                LevelRow(heartLevel(latest.bpm), level)
                Text(formatTime(latest.time), style = MaterialTheme.typography.bodyMedium)
            }
        }

        CameraScanSection(vm, onSaved = { saved(it) })

        if (vm.heartSensorAvailable) {
            SensorSection(vm, onSaved = { saved(it) })
        }

        SectionHeading("Enter a reading")
        var input by rememberSaveable { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        val save: () -> Unit = {
            val bpm = input.trim().toIntOrNull()
            if (bpm == null || bpm !in 25..250) {
                error = "Enter a heart rate between 25 and 250 beats per minute"
            } else {
                vm.addHeart(bpm, HeartSource.HAND)
                input = ""
                error = null
                focus.clearFocus()
                saved(bpm)
            }
        }
        NumberField(input, { input = it; error = null }, "Heart rate (beats per minute)", error, false, save)
        Button(onClick = save, modifier = Modifier.fillMaxWidth()) { Text("Save heart rate") }

        SectionHeading("History")
        if (readings.isEmpty()) Text("Nothing saved yet.")
        readings.take(50).forEach { r ->
            val level = heartLevelText(heartLevel(r.bpm))
            HistoryRow(
                title = "${r.bpm} bpm · $level",
                subtitle = "${formatTime(r.time)} · ${r.source.label}",
                spoken = "${r.bpm} beats per minute, $level, ${formatTime(r.time)}, ${r.source.label}",
                deleteLabel = "Delete ${r.bpm} beats per minute from ${formatTime(r.time)}",
                onDelete = {
                    vm.deleteHeart(r)
                    scope.launch {
                        val result = snackbar.showSnackbar(
                            "Reading deleted", actionLabel = "Undo", duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) vm.restoreHeart(r)
                    }
                },
            )
        }

        Text(
            "This app is not a medical device. Camera scans are an estimate and can be thrown off by " +
                "movement, cold hands or pressing too hard. Ask your doctor what heart rate is right for you.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** What the camera scan finished with. */
private sealed interface ScanResult {
    data class Done(val bpm: Int) : ScanResult
    data class Failed(val reason: String) : ScanResult
}

@Composable
private fun CameraScanSection(vm: HealthViewModel, onSaved: (Int) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scanner = remember { CameraPulseScanner(context.applicationContext) }
    val permitted by vm.cameraPermission.collectAsStateWithLifecycle()
    var scanning by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var liveBpm by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<Int?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        vm.onCameraPermission(ok)
        if (ok) scanning = true else status = "The camera is needed to scan your heart rate."
    }

    // Always turn the flash off when leaving this tab.
    DisposableEffect(Unit) { onDispose { scanner.stop() } }

    LaunchedEffect(scanning) {
        if (!scanning) return@LaunchedEffect
        result = null
        liveBpm = null
        try {
            scanner.start(owner)
            val outcome = runScan(scanner, onStatus = { status = it }, onLive = { liveBpm = it }, buzz = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            })
            when (outcome) {
                is ScanResult.Done -> {
                    result = outcome.bpm
                    status = "Scan finished: ${outcome.bpm} beats per minute. Lift your finger. " +
                        "Choose Save to keep it."
                }
                is ScanResult.Failed -> status = outcome.reason
            }
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            status = "Could not start the camera. Close other camera apps and try again."
        } finally {
            scanner.stop()
            liveBpm = null
            scanning = false
        }
    }

    SectionHeading("Scan with the camera")
    if (!scanner.hasBackCameraWithFlash) {
        Text("This phone has no back camera with a flash, so it cannot scan heart rate.")
        return
    }
    Text(
        "Rest your fingertip gently over the back camera and the flash, covering both. " +
            "The flash turns on and the scan takes about 20 seconds. Keep still and do not press hard.",
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = {
            when {
                scanning -> { scanning = false; status = "Scan stopped." }
                permitted -> scanning = true
                else -> launcher.launch(Manifest.permission.CAMERA)
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (scanning) "Stop scan" else "Start heart rate scan") }

    // Live number for sighted users. Not a live region, so TalkBack is not flooded with updates.
    if (scanning && liveBpm != null) {
        Text("About $liveBpm bpm so far", style = MaterialTheme.typography.headlineMedium)
    }

    // Each status change is read once by TalkBack.
    Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })

    val bpm = result
    if (!scanning && bpm != null) {
        Button(
            onClick = {
                vm.addHeart(bpm, HeartSource.CAMERA)
                result = null
                status = ""
                onSaved(bpm)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save $bpm bpm") }
        OutlinedButton(onClick = { result = null; status = "" }, modifier = Modifier.fillMaxWidth()) {
            Text("Discard")
        }
    }
}

/** Waits for a fingertip, records 20 steady seconds, then works out the heart rate. */
private suspend fun runScan(
    scanner: CameraPulseScanner,
    onStatus: (String) -> Unit,
    onLive: (Int?) -> Unit,
    buzz: () -> Unit,
): ScanResult {
    val begin = SystemClock.elapsedRealtime()
    var fingerSince: Long? = null
    var lastSpoken = -1
    onStatus("Cover the back camera and flash with your fingertip.")
    while (true) {
        delay(250)
        val now = SystemClock.elapsedRealtime()
        if (!scanner.fingerOnCamera()) {
            if (fingerSince != null) {
                onStatus("Finger moved. Cover the camera and flash again to restart.")
                onLive(null)
                buzz()
            }
            fingerSince = null
            if (now - begin > GIVE_UP_MS) {
                return ScanResult.Failed("No fingertip found on the camera. Press Start to try again.")
            }
            continue
        }
        val since = fingerSince ?: now.also {
            fingerSince = it
            lastSpoken = -1
            scanner.clear()
            onStatus("Finger found. Hold still for 20 seconds.")
            buzz()
        }
        val elapsed = now - since
        val secondsLeft = ((SCAN_MS - elapsed + 999) / 1000).toInt()
        if (secondsLeft in 1..15 && secondsLeft % 5 == 0 && secondsLeft != lastSpoken) {
            lastSpoken = secondsLeft
            onStatus("$secondsLeft seconds left.")
        }
        if (elapsed >= 8_000) {
            val live = withContext(Dispatchers.Default) { scanner.estimate(6.0) }
            onLive(live?.takeIf { it.quality > 0.3 }?.bpm)
        }
        if (elapsed >= SCAN_MS) {
            // Skip the first 2 seconds, while the camera settles.
            val final = withContext(Dispatchers.Default) { scanner.estimate((SCAN_MS - 2_000) / 1000.0) }
            return if (final == null || final.quality < MIN_QUALITY) {
                ScanResult.Failed(
                    "Could not get a clear pulse. Warm your hands, rest your finger lightly, keep still, and try again."
                )
            } else {
                ScanResult.Done(final.bpm)
            }
        }
    }
}

private const val SCAN_MS = 20_000L
private const val GIVE_UP_MS = 60_000L
private const val MIN_QUALITY = 0.4

@Composable
private fun SensorSection(vm: HealthViewModel, onSaved: (Int) -> Unit) {
    val permitted by vm.heartPermission.collectAsStateWithLifecycle()
    val measuring by vm.measuring.collectAsStateWithLifecycle()
    val liveBpm by vm.liveBpm.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        vm.onHeartPermission(it)
    }

    SectionHeading("Measure with the heart rate sensor")
    if (!permitted) {
        Text("To measure heart rate, allow access to body sensors.")
        Button(onClick = { launcher.launch(Manifest.permission.BODY_SENSORS) }, modifier = Modifier.fillMaxWidth()) {
            Text("Allow heart rate sensor")
        }
        return
    }

    Button(
        onClick = { if (measuring) vm.stopMeasuring() else vm.startMeasuring() },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(if (measuring) "Stop measuring" else "Start measuring") }

    if (measuring && liveBpm != null) {
        Text("Now: $liveBpm bpm", style = MaterialTheme.typography.headlineMedium)
    }

    val status = when {
        measuring -> "Measuring for up to 20 seconds. Keep still with the sensor touching your skin."
        liveBpm != null -> "Measurement finished: $liveBpm beats per minute."
        else -> ""
    }
    Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite })

    val result = liveBpm
    if (!measuring && result != null) {
        Button(
            onClick = {
                vm.addHeart(result, HeartSource.SENSOR)
                vm.clearLiveBpm()
                onSaved(result)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save $result bpm") }
        OutlinedButton(onClick = { vm.clearLiveBpm() }, modifier = Modifier.fillMaxWidth()) {
            Text("Discard")
        }
    }
}
