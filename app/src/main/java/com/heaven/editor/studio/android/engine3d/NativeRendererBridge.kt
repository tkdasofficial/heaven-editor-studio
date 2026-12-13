package com.heaven.editor.studio.android.engine3d

import android.os.Build
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * JNI bridge to the custom Native C++ OpenGL ES 3.0 StudioRenderer (`libheaven_renderer.so`).
 * Safe to reference from Robolectric or pure-JVM unit tests: library loading is skipped under
 * Robolectric/non-Android JVMs.
 */
object NativeRendererBridge {

    private val loaded = AtomicBoolean(false)
    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun isRobolectricOrJvmTest(): Boolean {
        val fingerprint = runCatching { Build.FINGERPRINT }.getOrNull() ?: return true
        return fingerprint.equals("robolectric", ignoreCase = true)
    }

    fun ensureNativeLoaded(): Boolean {
        if (loaded.get()) return true
        if (isRobolectricOrJvmTest()) return false
        return synchronized(this) {
            if (loaded.get()) return@synchronized true
            runCatching {
                System.loadLibrary("heaven_renderer")
                loaded.set(true)
                true
            }.getOrDefault(false)
        }
    }

    fun isLoaded(): Boolean = loaded.get()

    fun prewarmAsync() {
        if (loaded.get() || isRobolectricOrJvmTest()) return
        prewarmScope.launch {
            ensureNativeLoaded()
        }
    }

    external fun nativeCreate(): Long

    external fun nativeDestroy(handle: Long)

    external fun nativeOnSurfaceAvailable(handle: Long, surface: Surface)

    external fun nativeOnSurfaceDestroyed(handle: Long)

    external fun nativeOnSurfaceResized(handle: Long, width: Int, height: Int)

    external fun nativeSetPaused(handle: Long, paused: Boolean)

    external fun nativeFindMissingMeshes(handle: Long, signatures: Array<String>, signatureCount: Int): BooleanArray

    external fun nativeUploadMesh(
        handle: Long,
        signature: String,
        vertices: FloatArray,
        normals: FloatArray,
        vertexColors: FloatArray?,
        uvs: FloatArray?,
        triIndices: ShortArray?,
        wireIndices: ShortArray?
    )

    external fun nativeUploadTexture(
        handle: Long,
        texKey: Int,
        width: Int,
        height: Int,
        argbPixels: IntArray,
        wrapMode: Int,
        filterMode: Int
    )

    external fun nativeSubmitFrame(
        handle: Long,
        sequence: Long,
        qualityTier: Int,
        displayMode: Int,
        materialPreviewChannel: Int,
        resolutionScale: Float,
        bgR: Float,
        bgG: Float,
        bgB: Float,
        viewMatrix: FloatArray,
        projMatrix: FloatArray,
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        targetRelX: Float,
        targetRelY: Float,
        targetRelZ: Float,
        targetWorldX: Double,
        targetWorldZ: Double,
        originX: Double,
        originY: Double,
        originZ: Double,
        camDistance: Double,
        keyDirX: Float,
        keyDirY: Float,
        keyDirZ: Float,
        ambientStrength: Float,
        showGrid: Boolean,
        showAxes: Boolean,
        showGizmo: Boolean,
        gizmoX: Float,
        gizmoY: Float,
        gizmoZ: Float,
        gizmoScale: Float,
        meshCacheLimit: Int,
        batchMeshSigs: Array<String>,
        batchCount: Int,
        batchIntParams: IntArray,
        batchIntStride: Int,
        batchFloatParams: FloatArray,
        batchFloatStride: Int,
        instanceMatrices: FloatArray,
        instanceMatricesFloatCount: Int
    )

    external fun nativeSubmitCameraUpdate(
        handle: Long,
        sequence: Long,
        viewMatrix: FloatArray,
        projMatrix: FloatArray,
        eyeX: Float,
        eyeY: Float,
        eyeZ: Float,
        targetRelX: Float,
        targetRelY: Float,
        targetRelZ: Float,
        targetWorldX: Double,
        targetWorldZ: Double,
        camDistance: Double,
        gizmoScale: Float
    )

    external fun nativeHasPresentedFirstFrame(handle: Long): Boolean

    external fun nativeHasFatalError(handle: Long): Boolean

    external fun nativeGetContextResetGeneration(handle: Long): Long

    external fun nativeGetLastFrameRenderUs(handle: Long): Long
}
