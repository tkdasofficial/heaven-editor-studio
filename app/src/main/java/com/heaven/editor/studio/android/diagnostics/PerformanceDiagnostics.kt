package com.heaven.editor.studio.android.diagnostics

import android.content.Context
import android.os.Looper
import android.os.StrictMode
import android.util.Log
import com.heaven.editor.studio.android.BuildConfig
import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import com.heaven.editor.studio.android.data.local.HeavenStudioDatabase
import com.heaven.editor.studio.android.domain.model.DeviceCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight engineering diagnostics, debug StrictMode setup, background pre-warming,
 * and latency span tracking for ANR prevention verification.
 * Pure-JVM unit-test safe: guards Android-only APIs gracefully when running off-device.
 */
object PerformanceDiagnostics {

    private const val TAG = "HeavenPerf"

    private val strictModeInstalled = AtomicBoolean(false)
    private val prewarmStarted = AtomicBoolean(false)

    private val lastProjectCreateMs = AtomicLong(-1L)
    private val last2DOpenMs = AtomicLong(-1L)
    private val last3DOpenMs = AtomicLong(-1L)
    private val lastNativeRendererInitMs = AtomicLong(-1L)
    private val last3DFirstFrameMs = AtomicLong(-1L)
    private val mainThreadViolationCount = AtomicLong(0L)

    data class Span(val name: String, val startNs: Long)

    data class DiagnosticsSnapshot(
        val lastProjectCreateMs: Long,
        val last2DOpenMs: Long,
        val last3DOpenMs: Long,
        val lastNativeRendererInitMs: Long,
        val last3DFirstFrameMs: Long,
        val mainThreadViolations: Long
    )

    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun installDebugStrictMode() {
        if (!BuildConfig.DEBUG) return
        if (!strictModeInstalled.compareAndSet(false, true)) return
        runCatching {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectCustomSlowCalls()
                    .penaltyLog()
                    .build()
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .detectActivityLeaks()
                    .penaltyLog()
                    .build()
            )
            logDebug("Debug StrictMode installed for Main-thread & leak detection.")
        }
    }

    /**
     * Kicks off lightweight background warm-up for C++23 Core, device capability inspection,
     * and Room database instance preparation without loading heavy editing engines at startup.
     */
    fun prewarmAppInBackground(appContext: Context) {
        if (!prewarmStarted.compareAndSet(false, true)) return
        val safeContext = appContext.applicationContext
        prewarmScope.launch(Dispatchers.Default) {
            val coreSpan = startSpan("Startup.PrewarmNativeCore")
            runCatching { NativeCoreBridge.ensureNativeLoaded() }
            endSpan(coreSpan)
        }
        prewarmScope.launch(Dispatchers.IO) {
            val ioSpan = startSpan("Startup.PrewarmCapabilitiesAndDb")
            runCatching { DeviceCapabilities.detect(safeContext) }
            runCatching { HeavenStudioDatabase.getInstance(safeContext) }
            endSpan(ioSpan)
        }
    }

    fun startSpan(name: String): Span = Span(name, System.nanoTime())

    fun endSpan(span: Span): Long {
        val elapsedMs = ((System.nanoTime() - span.startNs) / 1_000_000L).coerceAtLeast(0L)
        if (elapsedMs > 16L || BuildConfig.DEBUG) {
            logDebug("${span.name} completed in ${elapsedMs}ms (thread=${Thread.currentThread().name})")
        }
        return elapsedMs
    }

    fun noteSlowCallIfMainThread(operationName: String) {
        if (isMainThread()) {
            mainThreadViolationCount.incrementAndGet()
            if (BuildConfig.DEBUG) {
                runCatching { StrictMode.noteSlowCall("MainThreadBlocked:$operationName") }
                logWarn("Main-thread slow call detected: $operationName")
            }
        }
    }

    fun recordProjectCreateDuration(ms: Long) {
        lastProjectCreateMs.set(ms)
        logDebug("Metric.ProjectCreate=${ms}ms")
    }

    fun record2DOpenDuration(ms: Long) {
        last2DOpenMs.set(ms)
        logDebug("Metric.Workspace2DOpen=${ms}ms")
    }

    fun record3DOpenDuration(ms: Long) {
        last3DOpenMs.set(ms)
        logDebug("Metric.Workspace3DOpen=${ms}ms")
    }

    fun recordNativeRendererInitDuration(ms: Long) {
        lastNativeRendererInitMs.set(ms)
        logDebug("Metric.NativeRendererInit=${ms}ms")
    }

    fun record3DFirstFrameLatency(ms: Long) {
        last3DFirstFrameMs.set(ms)
        logDebug("Metric.Workspace3DFirstFrame=${ms}ms")
    }

    fun snapshot(): DiagnosticsSnapshot = DiagnosticsSnapshot(
        lastProjectCreateMs = lastProjectCreateMs.get(),
        last2DOpenMs = last2DOpenMs.get(),
        last3DOpenMs = last3DOpenMs.get(),
        lastNativeRendererInitMs = lastNativeRendererInitMs.get(),
        last3DFirstFrameMs = last3DFirstFrameMs.get(),
        mainThreadViolations = mainThreadViolationCount.get()
    )

    fun resetForTest() {
        lastProjectCreateMs.set(-1L)
        last2DOpenMs.set(-1L)
        last3DOpenMs.set(-1L)
        lastNativeRendererInitMs.set(-1L)
        last3DFirstFrameMs.set(-1L)
        mainThreadViolationCount.set(0L)
    }

    fun isMainThread(): Boolean {
        return runCatching {
            Looper.myLooper() == Looper.getMainLooper()
        }.getOrDefault(false)
    }

    private fun logDebug(msg: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.d(TAG, msg) }
        }
    }

    private fun logWarn(msg: String) {
        if (BuildConfig.DEBUG) {
            runCatching { Log.w(TAG, msg) }
        }
    }
}
