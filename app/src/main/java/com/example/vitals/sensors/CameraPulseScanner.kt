package com.example.vitals.sensors

import android.content.Context
import android.content.pm.PackageManager
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Measures heart rate with the back camera and flash. With a fingertip over both,
 * each heartbeat pushes a little more blood into the finger, which makes the picture
 * very slightly darker. We record how bright each frame is and find how often that repeats.
 */
class CameraPulseScanner(private val context: Context) {
    private class Sample(val nanos: Long, val brightness: Double, val redness: Double)

    /** A heart rate estimate. [quality] runs from 0 (noise) to 1 (a clean, steady pulse). */
    data class Estimate(val bpm: Int, val quality: Double)

    private val samples = ArrayList<Sample>()
    private val executor = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null

    val hasBackCameraWithFlash: Boolean
        get() = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA) &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)

    /** Opens the back camera and turns on the flash. */
    suspend fun start(owner: LifecycleOwner) {
        val future = ProcessCameraProvider.getInstance(context)
        val p = suspendCancellableCoroutine { cont ->
            future.addListener({ cont.resumeWith(runCatching { future.get() }) }, ContextCompat.getMainExecutor(context))
        }
        provider = p
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(320, 240),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        analysis.setAnalyzer(executor) { image ->
            try {
                record(image)
            } finally {
                image.close()
            }
        }
        p.unbindAll()
        clear()
        val camera = p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        camera.cameraControl.enableTorch(true)
    }

    /** Turns off the flash and closes the camera. Safe to call more than once. */
    fun stop() {
        provider?.unbindAll()
        provider = null
    }

    @Synchronized
    fun clear() = samples.clear()

    /** True when the last half second of frames looks like a fingertip lit by the flash: red and not dark. */
    @Synchronized
    fun fingerOnCamera(): Boolean {
        if (samples.isEmpty()) return false
        val newest = samples.last().nanos
        val recent = samples.filter { newest - it.nanos < 500_000_000L }
        if (recent.size < 5) return false
        val redness = recent.sumOf { it.redness } / recent.size
        val brightness = recent.sumOf { it.brightness } / recent.size
        return redness > FINGER_REDNESS && brightness > 25
    }

    /** Estimate from the frames of the last [seconds] seconds, or null if there are too few. */
    fun estimate(seconds: Double): Estimate? {
        val window = synchronized(this) {
            if (samples.isEmpty()) return null
            val newest = samples.last().nanos
            samples.filter { newest - it.nanos <= (seconds * 1e9).toLong() }
        }
        return estimate(window)
    }

    private fun record(image: ImageProxy) {
        val w = image.width
        val h = image.height
        // Brightness: the Y plane, sampled across the middle of the picture.
        val yPlane = image.planes[0]
        val yBuf = yPlane.buffer
        var ySum = 0L
        var yCount = 0
        for (row in h / 4 until h * 3 / 4 step 4) {
            for (col in w / 4 until w * 3 / 4 step 4) {
                ySum += yBuf.get(row * yPlane.rowStride + col * yPlane.pixelStride).toInt() and 0xFF
                yCount++
            }
        }
        // Redness: the V (red difference) plane, which is half size.
        val vPlane = image.planes[2]
        val vBuf = vPlane.buffer
        var vSum = 0L
        var vCount = 0
        for (row in h / 8 until h * 3 / 8 step 2) {
            for (col in w / 8 until w * 3 / 8 step 2) {
                val i = row * vPlane.rowStride + col * vPlane.pixelStride
                if (i < vBuf.limit()) {
                    vSum += vBuf.get(i).toInt() and 0xFF
                    vCount++
                }
            }
        }
        if (yCount == 0 || vCount == 0) return
        val s = Sample(image.imageInfo.timestamp, ySum.toDouble() / yCount, vSum.toDouble() / vCount)
        synchronized(this) {
            samples.add(s)
            // Keep about a minute of frames at most.
            if (samples.size > 2000) samples.subList(0, samples.size - 2000).clear()
        }
    }

    private fun estimate(window: List<Sample>): Estimate? {
        if (window.size < 60) return null
        val t0 = window.first().nanos
        val duration = (window.last().nanos - t0) / 1e9
        if (duration < 5) return null

        // 1. Resample to an even 30 frames a second, since camera frames are not perfectly even.
        val n = (duration * RATE).toInt()
        val x = DoubleArray(n)
        var j = 0
        for (i in 0 until n) {
            val t = t0 + (i / RATE * 1e9).toLong()
            while (j < window.size - 2 && window[j + 1].nanos < t) j++
            val a = window[j]
            val b = window[j + 1]
            val span = (b.nanos - a.nanos).coerceAtLeast(1)
            val f = ((t - a.nanos).toDouble() / span).coerceIn(0.0, 1.0)
            x[i] = a.brightness + (b.brightness - a.brightness) * f
        }

        // 2. Remove slow drift (finger pressure, the flash warming up) with a one second average.
        val drift = movingAverage(x, RATE.toInt())
        val detrended = DoubleArray(n) { x[it] - drift[it] }
        // 3. Smooth out frame-to-frame noise.
        val y = movingAverage(detrended, 5)
        val mean = y.average()
        for (i in y.indices) y[i] -= mean

        // 4. Autocorrelation: how well the signal matches itself shifted by one beat.
        val minLag = (RATE * 60 / MAX_BPM).toInt()
        val maxLag = (RATE * 60 / MIN_BPM).toInt().coerceAtMost(n / 2)
        if (maxLag <= minLag + 2) return null
        val r = DoubleArray(maxLag + 2)
        for (lag in minLag - 1..maxLag + 1) r[lag] = correlation(y, lag)

        var best = minLag
        for (lag in minLag..maxLag) if (r[lag] > r[best]) best = lag
        if (r[best] <= 0) return null
        // A pulse also matches itself two beats later. Take the first strong peak, not a multiple.
        for (lag in minLag..maxLag) {
            if (r[lag] >= r[best] * 0.85 && r[lag] >= r[lag - 1] && r[lag] >= r[lag + 1]) {
                best = lag
                break
            }
        }
        // Fine tune between whole frames.
        val a = r[best - 1]
        val b = r[best]
        val c = r[best + 1]
        val denom = a - 2 * b + c
        val shift = if (denom != 0.0) (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5) else 0.0
        val bpm = (60 * RATE / (best + shift)).roundToInt()
        return Estimate(bpm, b.coerceIn(0.0, 1.0))
    }

    private fun correlation(y: DoubleArray, lag: Int): Double {
        var sxy = 0.0
        var sxx = 0.0
        var syy = 0.0
        for (i in 0 until y.size - lag) {
            sxy += y[i] * y[i + lag]
            sxx += y[i] * y[i]
            syy += y[i + lag] * y[i + lag]
        }
        val d = sqrt(sxx * syy)
        return if (d > 0) sxy / d else 0.0
    }

    private fun movingAverage(x: DoubleArray, width: Int): DoubleArray {
        val half = width / 2
        val prefix = DoubleArray(x.size + 1)
        for (i in x.indices) prefix[i + 1] = prefix[i] + x[i]
        return DoubleArray(x.size) {
            val from = (it - half).coerceAtLeast(0)
            val to = (it + half + 1).coerceAtMost(x.size)
            (prefix[to] - prefix[from]) / (to - from)
        }
    }

    private companion object {
        const val RATE = 30.0
        const val MIN_BPM = 40.0
        const val MAX_BPM = 200.0
        // Neutral is 128. A fingertip lit from behind by the flash is strongly red.
        const val FINGER_REDNESS = 150.0
    }
}
