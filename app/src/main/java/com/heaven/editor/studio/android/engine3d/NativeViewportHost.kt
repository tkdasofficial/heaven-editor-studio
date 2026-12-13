package com.heaven.editor.studio.android.engine3d

import android.content.Context
import android.graphics.SurfaceTexture
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import kotlin.math.sqrt

/**
 * Custom Native C++ OpenGL ES 3.0 viewport host backed by a TextureView + ANativeWindow +
 * dedicated C++ GL render thread. Preserves all clipping, HUD overlays, large-world floating origin
 * precision, instanced drawing, dynamic shadows, MSAA + FXAA, wireframe, X-ray, normals, edit-mode
 * vertex points, and selection gizmo behavior.
 */
class NativeViewportHost(
    context: Context,
    initialState: Viewport3DRenderState,
    private val onTelemetry: (WorldRenderTelemetry) -> Unit,
    private val onNativeFatalError: (() -> Unit)? = null
) {
    companion object {
        internal const val INT_STRIDE = NativePbrBatchPacker.INT_STRIDE
        internal const val FLOAT_STRIDE = NativePbrBatchPacker.FLOAT_STRIDE
        private const val FLAG_DRAW_TRIS = 1 shl 0
        private const val FLAG_TRANSPARENT = 1 shl 1
        private const val FLAG_DOUBLE_SIDED = 1 shl 2
        private const val FLAG_CAST_SHADOWS = 1 shl 3
        private const val FLAG_DRAW_WIRE = 1 shl 4
        private const val FLAG_DRAW_POINTS = 1 shl 5
        private const val FLAG_DRAW_NORMALS = 1 shl 6
        private const val MAX_MESH_UPLOADS_PER_FRAME = 6
    }

    private data class MaterialSubRange(
        val matSlotIndex: Int,
        val triStartIndex: Int,
        val triDrawCount: Int
    )

    private data class UploadedTexState(
        val texKey: Int,
        val revision: Long,
        val wrapCode: Int,
        val filterCode: Int
    )

    val textureView: TextureView = TextureView(context).apply {
        isOpaque = true
    }

    private val largeWorldEngine = LargeWorldEngine()

    @Volatile
    private var state: Viewport3DRenderState = initialState

    @Volatile
    private var liveCamera: Camera3DState = initialState.scene.camera

    private var nativeHandle: Long = 0L
    private var nativeReady = false
    private var disposed = false
    private var paused = false
    private var surfaceAvailable = false
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private var lastRebaseNonce = initialState.manualOriginRebaseNonce
    private var frameSequence = 0L
    private var needsRender = true
    private var choreographed = false
    private var lastSubmittedNs = 0L
    private val hostCreatedNs = System.nanoTime()
    private var surfaceAvailableSinceNs = 0L
    private var recordedFirstFrame = false
    private var fatalErrorNotified = false
    private var lastContextResetGen = 0L
    private var slowFrameStreak = 0
    private var fastFrameStreak = 0
    private var dynamicQualityDowngraded = false
    private var dynamicResScaleCap = 1.0f

    // Reusable per-frame scratch buffers to avoid allocations during gestures
    private var batchSigScratch = Array(64) { "" }
    private var batchIntScratch = IntArray(64 * INT_STRIDE)
    private var batchFloatScratch = FloatArray(64 * FLOAT_STRIDE)
    private var matrixScratch = FloatArray(256 * 16)
    private var missingQueryScratch = Array(32) { "" }
    private val pendingSigOrder = ArrayList<String>(32)
    private val pendingBatchBySig = HashMap<String, InstancedDrawBatch>(32)
    private val batchGpuSigsScratch = ArrayList<String>(64)
    private val materialLookupScratch = HashMap<String, MaterialSlot3D>(16)
    private val textureLookupScratch = HashMap<String, TextureAsset>(32)
    private val objectLookupScratch = HashMap<String, SceneObject3D>(64)
    private val uploadedTextures = HashMap<String, UploadedTexState>(32)
    private var nextTexKeyCounter = 1
    private val subRangesByGpuSig = HashMap<String, List<MaterialSubRange>>(64)
    private val resolveTexKeyFn: (String) -> Int = { textureId -> uploadedTextures[textureId]?.texKey ?: 0 }
    private val sceneObjectLookupFn: (String) -> SceneObject3D? = { targetId -> objectLookupScratch[targetId] }
    private var lastDispatchedTelemetry: WorldRenderTelemetry? = null
    private var lastSyncedTexturesRef: List<TextureAsset>? = null
    private var lastSyncedMaterialsRef: List<MaterialSlot3D>? = null
    private var lastIsolatedInputObjects: List<SceneObject3D>? = null
    private var lastIsolatedIds: Set<String> = emptySet()
    private var cachedIsolatedObjects: List<SceneObject3D> = emptyList()
    private val viewMatScratch = FloatArray(16)
    private val projMatScratch = FloatArray(16)
    private var scenePlanDirty = true
    private var hasSubmittedFullFrame = false
    private var lastPlannedOrigin = WorldOriginState()
    private var lastPlannedAspect = -1f
    private var lastPlannedDistance = -1.0
    private var lastPlannedTargetX = 0.0
    private var lastPlannedTargetY = 0.0
    private var lastPlannedTargetZ = 0.0
    private var lastPlannedCulledCount = 0
    private var lastPlannedHasLightObject = false
    private var lastRigSyncObjectsRef: List<SceneObject3D>? = null
    private var lastRigSyncPoseRevision = -1L
    private var lastRigSyncHeatmap = false
    private var lastRigSyncBoneId: String? = null

    private val choreographer = Choreographer.getInstance()
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            choreographed = false
            if (disposed || paused || !surfaceAvailable || !nativeReady || nativeHandle == 0L) return

            if (NativeRendererBridge.nativeHasFatalError(nativeHandle)) {
                triggerFatalFallback()
                return
            }

            if (!recordedFirstFrame &&
                surfaceAvailableSinceNs != 0L &&
                surfaceWidth > 1 && surfaceHeight > 1 &&
                (frameTimeNanos - surfaceAvailableSinceNs) > 4_500_000_000L &&
                !NativeRendererBridge.nativeHasPresentedFirstFrame(nativeHandle)
            ) {
                triggerFatalFallback()
                return
            }

            val resetGen = NativeRendererBridge.nativeGetContextResetGeneration(nativeHandle)
            if (resetGen != lastContextResetGen) {
                lastContextResetGen = resetGen
                uploadedTextures.clear()
                subRangesByGpuSig.clear()
                lastSyncedTexturesRef = null
                lastSyncedMaterialsRef = null
                scenePlanDirty = true
                needsRender = true
            }

            val lastUs = NativeRendererBridge.nativeGetLastFrameRenderUs(nativeHandle)
            if (lastUs > 45_000L) {
                fastFrameStreak = 0
                slowFrameStreak++
                if (slowFrameStreak >= 6) {
                    slowFrameStreak = 0
                    dynamicQualityDowngraded = true
                    dynamicResScaleCap = (dynamicResScaleCap - 0.15f).coerceAtLeast(0.65f)
                    scenePlanDirty = true
                    needsRender = true
                }
            } else if (lastUs in 1L..16_000L && (dynamicQualityDowngraded || dynamicResScaleCap < 0.99f)) {
                slowFrameStreak = 0
                fastFrameStreak++
                if (fastFrameStreak >= 45) {
                    fastFrameStreak = 0
                    dynamicResScaleCap = (dynamicResScaleCap + 0.10f).coerceAtMost(1.0f)
                    if (dynamicResScaleCap >= 0.99f) {
                        dynamicQualityDowngraded = false
                    }
                    scenePlanDirty = true
                    needsRender = true
                }
            } else {
                slowFrameStreak = 0
            }

            val minIntervalNs = if (state.fpsCap <= 30 || dynamicQualityDowngraded) 27_000_000L else 0L
            if (minIntervalNs > 0L && lastSubmittedNs != 0L && (frameTimeNanos - lastSubmittedNs) < minIntervalNs) {
                scheduleNextFrame()
                return
            }

            if (needsRender) {
                needsRender = false
                lastSubmittedNs = frameTimeNanos
                renderFrame()
            }

            if (needsRender || (!recordedFirstFrame && nativeHandle != 0L)) {
                scheduleNextFrame()
            }
        }
    }

    init {
        val initSpan = PerformanceDiagnostics.startSpan("NativeRenderer.InitHost")
        val libOk = NativeRendererBridge.ensureNativeLoaded()
        if (libOk) {
            nativeHandle = NativeRendererBridge.nativeCreate()
            nativeReady = nativeHandle != 0L
        }
        val initMs = PerformanceDiagnostics.endSpan(initSpan)
        PerformanceDiagnostics.recordNativeRendererInitDuration(initMs)

        if (!nativeReady) {
            textureView.post { triggerFatalFallback() }
        }

        textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                if (disposed || !nativeReady || nativeHandle == 0L) return
                surfaceWidth = width.coerceAtLeast(1)
                surfaceHeight = height.coerceAtLeast(1)
                surfaceAvailable = true
                surfaceAvailableSinceNs = System.nanoTime()
                val surface = Surface(surfaceTexture)
                try {
                    NativeRendererBridge.nativeOnSurfaceAvailable(nativeHandle, surface)
                    NativeRendererBridge.nativeOnSurfaceResized(nativeHandle, surfaceWidth, surfaceHeight)
                } finally {
                    surface.release()
                }
                requestRender()
            }

            override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                if (disposed || !nativeReady || nativeHandle == 0L) return
                surfaceWidth = width.coerceAtLeast(1)
                surfaceHeight = height.coerceAtLeast(1)
                NativeRendererBridge.nativeOnSurfaceResized(nativeHandle, surfaceWidth, surfaceHeight)
                scenePlanDirty = true
                requestRender()
            }

            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                surfaceAvailable = false
                surfaceAvailableSinceNs = 0L
                if (nativeReady && nativeHandle != 0L) {
                    NativeRendererBridge.nativeOnSurfaceDestroyed(nativeHandle)
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) = Unit
        }
    }

    private fun triggerFatalFallback() {
        if (fatalErrorNotified || disposed) return
        fatalErrorNotified = true
        onNativeFatalError?.invoke()
    }

    fun updateStateIfChanged(newState: Viewport3DRenderState) {
        val prev = state
        if (prev == newState) return
        val onlyCameraChanged = prev == newState.copy(scene = newState.scene.copy(camera = prev.scene.camera))
        state = newState
        if (prev.scene.camera != newState.scene.camera) {
            liveCamera = newState.scene.camera
        }
        if (newState.manualOriginRebaseNonce != lastRebaseNonce) {
            lastRebaseNonce = newState.manualOriginRebaseNonce
            val cam = liveCamera
            largeWorldEngine.manualRebase(Vec3d(cam.targetX, cam.targetY, cam.targetZ))
            scenePlanDirty = true
        } else if (!onlyCameraChanged) {
            scenePlanDirty = true
        }
        requestRender()
    }

    fun updateCamera(camera: Camera3DState) {
        if (liveCamera == camera) return
        liveCamera = camera
        requestRender()
    }

    fun onPause() {
        paused = true
        if (nativeReady && nativeHandle != 0L) {
            NativeRendererBridge.nativeSetPaused(nativeHandle, true)
        }
        if (choreographed) {
            choreographer.removeFrameCallback(frameCallback)
            choreographed = false
        }
    }

    fun onResume() {
        if (disposed) return
        paused = false
        if (nativeReady && nativeHandle != 0L) {
            NativeRendererBridge.nativeSetPaused(nativeHandle, false)
        }
        requestRender()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        surfaceAvailable = false
        if (choreographed) {
            choreographer.removeFrameCallback(frameCallback)
            choreographed = false
        }
        val handleToFree = nativeHandle
        nativeHandle = 0L
        nativeReady = false
        if (handleToFree != 0L) {
            NativeRendererBridge.nativeOnSurfaceDestroyed(handleToFree)
            Thread({
                NativeRendererBridge.nativeDestroy(handleToFree)
            }, "HeavenNativeTeardown").start()
        }
    }

    private fun requestRender() {
        needsRender = true
        if (!disposed && !paused && surfaceAvailable && nativeReady) {
            scheduleNextFrame()
        }
    }

    private fun scheduleNextFrame() {
        if (!choreographed && !disposed && !paused && surfaceAvailable) {
            choreographed = true
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun renderFrame() {
        val curState = state
        val cam = liveCamera
        val effectiveScene = if (curState.scene.camera == cam) {
            curState.scene
        } else {
            curState.scene.copy(camera = cam)
        }

        val w = surfaceWidth.coerceAtLeast(1)
        val h = surfaceHeight.coerceAtLeast(1)
        val aspect = (w.toFloat() / h.toFloat()).coerceAtLeast(0.1f)
        val camTarget = Vec3d(cam.targetX, cam.targetY, cam.targetZ)
        val lw = effectiveScene.largeWorld
        val rebaseNeeded = FloatingOriginManager.rebaseIfNeeded(
            current = lastPlannedOrigin,
            cameraTarget = camTarget,
            thresholdMeters = lw.originRebaseThresholdMeters,
            enabled = lw.floatingOriginEnabled
        ) !== lastPlannedOrigin
        val distDeltaRatio = if (lastPlannedDistance > 0.0) {
            kotlin.math.abs(cam.distance - lastPlannedDistance) / kotlin.math.max(lastPlannedDistance, 0.1)
        } else 1.0
        val targetMoved = cam.targetX != lastPlannedTargetX || cam.targetY != lastPlannedTargetY || cam.targetZ != lastPlannedTargetZ

        if (hasSubmittedFullFrame &&
            !scenePlanDirty &&
            lastPlannedCulledCount == 0 &&
            lastPlannedAspect == aspect &&
            !rebaseNeeded &&
            distDeltaRatio < 0.15 &&
            (!lastPlannedHasLightObject || !targetMoved)
        ) {
            val origin = lastPlannedOrigin.origin
            val eyeWorld = Math3D.cameraEyeD(cam.targetX, cam.targetY, cam.targetZ, cam.yawDeg, cam.pitchDeg, cam.distance)
            val eyeRelX = (eyeWorld.x - origin.x).toFloat()
            val eyeRelY = (eyeWorld.y - origin.y).toFloat()
            val eyeRelZ = (eyeWorld.z - origin.z).toFloat()
            val targetRelX = (cam.targetX - origin.x).toFloat()
            val targetRelY = (cam.targetY - origin.y).toFloat()
            val targetRelZ = (cam.targetZ - origin.z).toFloat()
            val (nearP, farP) = Math3D.computeDynamicNearFar(cam.distance, curState.adaptiveConfig.maxRenderDistanceMeters)
            Math3D.lookAtInto(viewMatScratch, eyeRelX, eyeRelY, eyeRelZ, targetRelX, targetRelY, targetRelZ, 0f, 1f, 0f)
            if (cam.projection == ProjectionMode.PERSPECTIVE) {
                Math3D.perspectiveInto(projMatScratch, cam.fovDeg, aspect, nearP, farP)
            } else {
                val hs = cam.orthoScale.toFloat()
                Math3D.orthoInto(projMatScratch, hs * aspect, hs, nearP, farP)
            }
            val gizmoScale = (cam.distance * 0.14).coerceIn(0.45, 45.0).toFloat()
            frameSequence++
            NativeRendererBridge.nativeSubmitCameraUpdate(
                handle = nativeHandle,
                sequence = frameSequence,
                viewMatrix = viewMatScratch,
                projMatrix = projMatScratch,
                eyeX = eyeRelX,
                eyeY = eyeRelY,
                eyeZ = eyeRelZ,
                targetRelX = targetRelX,
                targetRelY = targetRelY,
                targetRelZ = targetRelZ,
                targetWorldX = cam.targetX,
                targetWorldZ = cam.targetZ,
                camDistance = cam.distance,
                gizmoScale = gizmoScale
            )
            return
        }

        val visibleScene = if (curState.isolatedObjectIds.isNotEmpty()) {
            if (effectiveScene.objects !== lastIsolatedInputObjects || curState.isolatedObjectIds != lastIsolatedIds) {
                lastIsolatedInputObjects = effectiveScene.objects
                lastIsolatedIds = curState.isolatedObjectIds
                cachedIsolatedObjects = effectiveScene.objects.filter { it.id in curState.isolatedObjectIds }
            }
            effectiveScene.copy(objects = cachedIsolatedObjects)
        } else effectiveScene

        if (effectiveScene.objects !== lastRigSyncObjectsRef ||
            curState.rigPoseRevision != lastRigSyncPoseRevision ||
            curState.showWeightHeatmap != lastRigSyncHeatmap ||
            curState.activeWeightBoneId != lastRigSyncBoneId
        ) {
            lastRigSyncObjectsRef = effectiveScene.objects
            lastRigSyncPoseRevision = curState.rigPoseRevision
            lastRigSyncHeatmap = curState.showWeightHeatmap
            lastRigSyncBoneId = curState.activeWeightBoneId
            com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry.syncScene(
                objects = effectiveScene.objects,
                showWeightHeatmap = curState.showWeightHeatmap,
                activeWeightBoneId = curState.activeWeightBoneId
            )
        }

        val primaryId = curState.primarySelectedObjectId ?: curState.selectedObjectIds.firstOrNull()
        val plan = largeWorldEngine.planFrame(
            scene = visibleScene,
            selectedIds = curState.selectedObjectIds,
            aspect = aspect,
            adaptive = curState.adaptiveConfig,
            primarySelectedId = primaryId
        )
        if (plan.telemetry != lastDispatchedTelemetry) {
            lastDispatchedTelemetry = plan.telemetry
            onTelemetry(plan.telemetry)
        }

        uploadMissingMeshes(plan.batches, curState.maxSegmentsCap, effectiveScene.objects)

        val origin = plan.originState.origin
        val eyeWorld = Math3D.cameraEyeD(cam.targetX, cam.targetY, cam.targetZ, cam.yawDeg, cam.pitchDeg, cam.distance)
        val eyeRelX = (eyeWorld.x - origin.x).toFloat()
        val eyeRelY = (eyeWorld.y - origin.y).toFloat()
        val eyeRelZ = (eyeWorld.z - origin.z).toFloat()
        val targetRelX = (cam.targetX - origin.x).toFloat()
        val targetRelY = (cam.targetY - origin.y).toFloat()
        val targetRelZ = (cam.targetZ - origin.z).toFloat()

        // Key light direction (from scene LIGHT object if present, otherwise studio key angle)
        var keyDirX = -0.46f
        var keyDirY = -0.78f
        var keyDirZ = -0.42f
        var hasLightObj = false
        val objs = effectiveScene.objects
        for (i in objs.indices) {
            val o = objs[i]
            if (o.isVisible && o.kind == ObjectKind3D.LIGHT) {
                hasLightObj = true
                val dx = (cam.targetX - o.transform.locX).toFloat()
                val dy = (cam.targetY - o.transform.locY).toFloat()
                val dz = (cam.targetZ - o.transform.locZ).toFloat()
                val len = sqrt(dx * dx + dy * dy + dz * dz)
                if (len > 1e-3f) {
                    keyDirX = dx / len
                    keyDirY = dy / len
                    keyDirZ = dz / len
                }
                break
            }
        }

        materialLookupScratch.clear()
        for (i in effectiveScene.materials.indices) {
            val mat = effectiveScene.materials[i]
            materialLookupScratch[mat.id] = mat
        }
        syncSceneTextures(effectiveScene.textures, effectiveScene.materials)

        val displayMode = effectiveScene.displayMode
        val displayModeInt = when (displayMode) {
            ViewportDisplayMode.WIREFRAME -> 0
            ViewportDisplayMode.SOLID -> 1
            ViewportDisplayMode.MATERIAL_PREVIEW -> 2
            ViewportDisplayMode.RENDERED_PREVIEW -> 3
            ViewportDisplayMode.X_RAY -> 4
        }
        val previewChannelInt = when (effectiveScene.materialPreviewChannel) {
            MaterialPreviewChannel.COMBINED_PBR -> 0
            MaterialPreviewChannel.BASE_COLOR -> 1
            MaterialPreviewChannel.NORMAL -> 2
            MaterialPreviewChannel.ROUGHNESS -> 3
            MaterialPreviewChannel.METALLIC -> 4
            MaterialPreviewChannel.AMBIENT_OCCLUSION -> 5
            MaterialPreviewChannel.EMISSIVE -> 6
            MaterialPreviewChannel.ALPHA -> 7
            MaterialPreviewChannel.UV_GRID -> 8
        }
        val baseQualityTierInt = when (curState.adaptiveConfig.qualityTier) {
            ViewportQuality.LOW_BATTERY -> 0
            ViewportQuality.BALANCED -> 1
            ViewportQuality.HIGH -> 2
        }
        val qualityTierInt = if (dynamicQualityDowngraded) 0 else baseQualityTierInt
        val effectiveResScale = minOf(curState.resolutionScale, dynamicResScaleCap)

        val batches = plan.batches
        var expandedBatchCount = 0
        for (bIdx in batches.indices) {
            val sig = batchGpuSigsScratch[bIdx]
            val ranges = subRangesByGpuSig[sig]
            expandedBatchCount += if (ranges != null && ranges.size > 1) ranges.size else 1
        }
        if (batchSigScratch.size < expandedBatchCount) {
            val cap = maxOf(expandedBatchCount, batchSigScratch.size * 2)
            batchSigScratch = Array(cap) { "" }
            batchIntScratch = IntArray(cap * INT_STRIDE)
            batchFloatScratch = FloatArray(cap * FLOAT_STRIDE)
        }

        var totalMatrixFloats = 0
        for (bIdx in batches.indices) {
            val instCount = batches[bIdx].instances.size
            totalMatrixFloats += instCount * 16
        }
        if (matrixScratch.size < totalMatrixFloats) {
            matrixScratch = FloatArray(maxOf(totalMatrixFloats, matrixScratch.size * 2))
        }

        var matWriteCursor = 0
        var outBatchIdx = 0
        for (bIdx in batches.indices) {
            val batch = batches[bIdx]
            val proto = batch.prototypeObj
            val meshSig = batchGpuSigsScratch[bIdx]

            val instances = batch.instances
            val instCount = instances.size
            val matOffset = matWriteCursor
            for (k in 0 until instCount) {
                val m = instances[k].modelMatrix
                System.arraycopy(m, 0, matrixScratch, matWriteCursor, 16)
                matWriteCursor += 16
            }

            val isSelected = instances.firstOrNull()?.isSelected == true
            val isMesh = proto.kind == ObjectKind3D.MESH || proto.kind == ObjectKind3D.CURVE
            val hasVertexColors = proto.customMesh?.vertexColors != null ||
                (com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry.showWeightHeatmap && proto.rigBinding != null)

            val ranges = subRangesByGpuSig[meshSig]
            val subCount = if (ranges != null && ranges.size > 1) ranges.size else 1
            val assignedMatList = proto.allAssignedMaterialIds()

            for (subIdx in 0 until subCount) {
                val subRange = ranges?.getOrNull(subIdx)
                val targetMatId = when {
                    subRange != null && subRange.matSlotIndex in assignedMatList.indices -> assignedMatList[subRange.matSlotIndex]
                    else -> proto.materialId ?: assignedMatList.firstOrNull()
                }
                val matSlot = targetMatId?.let { materialLookupScratch[it] }

                val drawTris = isMesh && displayMode != ViewportDisplayMode.WIREFRAME
                val matAlpha = (matSlot?.alpha ?: 1.0f).coerceIn(0.05f, 1.0f)
                val alphaModeCode = when (matSlot?.alphaMode ?: MaterialAlphaMode.OPAQUE) {
                    MaterialAlphaMode.OPAQUE -> 0
                    MaterialAlphaMode.MASK -> 1
                    MaterialAlphaMode.BLEND -> 2
                }
                val isXRay = displayMode == ViewportDisplayMode.X_RAY
                val isTransparent = isXRay || (alphaModeCode == 2) || (alphaModeCode == 0 && matAlpha < 0.99f) || ((matSlot?.transmission ?: 0f) > 0.05f)
                val doubleSided = isXRay ||
                    proto.primitiveType == PrimitiveType.PLANE ||
                    proto.primitiveType == PrimitiveType.GRID ||
                    proto.primitiveType == PrimitiveType.CIRCLE ||
                    proto.customMesh?.doubleSided == true ||
                    matSlot?.doubleSided == true
                val castShadows = drawTris && !isTransparent
                val drawWire = (subIdx == 0) && (
                    !isMesh ||
                        displayMode == ViewportDisplayMode.WIREFRAME ||
                        isXRay ||
                        isSelected
                    )
                val drawPoints = (subIdx == 0) && isMesh &&
                    isSelected &&
                    curState.activeMode == Mode3D.EDIT &&
                    (curState.editSelectionMode == EditSelectionMode.VERTEX || (proto.customMesh?.triangleCount ?: 1) == 0)
                val drawNormals = (subIdx == 0) && isMesh && effectiveScene.showNormals

                var flags = 0
                if (drawTris) flags = flags or FLAG_DRAW_TRIS
                if (isTransparent) flags = flags or FLAG_TRANSPARENT
                if (doubleSided) flags = flags or FLAG_DOUBLE_SIDED
                if (castShadows) flags = flags or FLAG_CAST_SHADOWS
                if (drawWire) flags = flags or FLAG_DRAW_WIRE
                if (drawPoints) flags = flags or FLAG_DRAW_POINTS
                if (drawNormals) flags = flags or FLAG_DRAW_NORMALS

                val iBase = outBatchIdx * INT_STRIDE
                val showMaterialTextures = displayMode == ViewportDisplayMode.MATERIAL_PREVIEW || displayMode == ViewportDisplayMode.RENDERED_PREVIEW
                batchSigScratch[outBatchIdx] = meshSig

                val isPrimarySelected = isSelected && (instances.firstOrNull()?.isPrimarySelected == true || instances.any { it.objectId == primaryId })
                val wireR: Float
                val wireG: Float
                val wireB: Float
                val wireA: Float
                when {
                    isPrimarySelected -> {
                        wireR = 1.0f; wireG = 0.62f; wireB = 0.11f; wireA = 1.0f
                    }
                    isSelected -> {
                        wireR = 0.22f; wireG = 0.74f; wireB = 0.97f; wireA = 0.96f
                    }
                    proto.kind == ObjectKind3D.LIGHT -> {
                        wireR = 1.0f; wireG = 0.88f; wireB = 0.38f; wireA = 0.95f
                    }
                    proto.kind == ObjectKind3D.CAMERA -> {
                        wireR = 0.45f; wireG = 0.78f; wireB = 1.0f; wireA = 0.95f
                    }
                    displayMode == ViewportDisplayMode.WIREFRAME -> {
                        wireR = 0.84f; wireG = 0.86f; wireB = 0.90f; wireA = 0.92f
                    }
                    else -> {
                        wireR = 0.68f; wireG = 0.74f; wireB = 0.82f; wireA = 0.60f
                    }
                }

                NativePbrBatchPacker.packBatchParams(
                    outInts = batchIntScratch,
                    iBase = iBase,
                    outFloats = batchFloatScratch,
                    fBase = outBatchIdx * FLOAT_STRIDE,
                    instCount = instCount,
                    matOffset = matOffset,
                    flags = flags,
                    triStartIndex = subRange?.triStartIndex ?: 0,
                    triDrawCount = subRange?.triDrawCount ?: -1,
                    alphaModeCode = if (isXRay) 2 else alphaModeCode,
                    matSlot = matSlot,
                    displayMode = displayMode,
                    isXRay = isXRay,
                    showMaterialTextures = showMaterialTextures,
                    hasVertexColors = hasVertexColors && displayMode != ViewportDisplayMode.SOLID,
                    wireR = wireR,
                    wireG = wireG,
                    wireB = wireB,
                    wireA = wireA,
                    resolveTexKey = resolveTexKeyFn
                )

                outBatchIdx++
            }
        }

        // Compute selection pivot gizmo centroid in origin-relative coordinates
        var showGizmo = false
        var gizmoX = 0f
        var gizmoY = 0f
        var gizmoZ = 0f
        if (curState.selectedObjectIds.isNotEmpty()) {
            var sumX = 0.0
            var sumY = 0.0
            var sumZ = 0.0
            var count = 0
            for (i in objs.indices) {
                val o = objs[i]
                if (o.id in curState.selectedObjectIds && o.isVisible) {
                    sumX += o.transform.locX - origin.x
                    sumY += o.transform.locY - origin.y
                    sumZ += o.transform.locZ - origin.z
                    count++
                }
            }
            if (count > 0) {
                showGizmo = true
                gizmoX = (sumX / count).toFloat()
                gizmoY = (sumY / count).toFloat()
                gizmoZ = (sumZ / count).toFloat()
            }
        }
        val gizmoScale = (cam.distance * 0.14).coerceIn(0.45, 45.0).toFloat()

        val bgArgb = if (effectiveScene.environment.transparentBackground) 0xFF202226 else effectiveScene.environment.backgroundArgb
        val bgR = ((bgArgb shr 16) and 0xFF) / 255.0f
        val bgG = ((bgArgb shr 8) and 0xFF) / 255.0f
        val bgB = (bgArgb and 0xFF) / 255.0f

        frameSequence++
        NativeRendererBridge.nativeSubmitFrame(
            handle = nativeHandle,
            sequence = frameSequence,
            qualityTier = qualityTierInt,
            displayMode = displayModeInt,
            materialPreviewChannel = previewChannelInt,
            resolutionScale = effectiveResScale,
            bgR = bgR,
            bgG = bgG,
            bgB = bgB,
            viewMatrix = plan.viewMatrix,
            projMatrix = plan.projMatrix,
            eyeX = eyeRelX,
            eyeY = eyeRelY,
            eyeZ = eyeRelZ,
            targetRelX = targetRelX,
            targetRelY = targetRelY,
            targetRelZ = targetRelZ,
            targetWorldX = cam.targetX,
            targetWorldZ = cam.targetZ,
            originX = origin.x,
            originY = origin.y,
            originZ = origin.z,
            camDistance = cam.distance,
            keyDirX = keyDirX,
            keyDirY = keyDirY,
            keyDirZ = keyDirZ,
            ambientStrength = effectiveScene.environment.ambientStrength,
            showGrid = effectiveScene.showGrid,
            showAxes = effectiveScene.showAxes,
            showGizmo = showGizmo,
            gizmoX = gizmoX,
            gizmoY = gizmoY,
            gizmoZ = gizmoZ,
            gizmoScale = gizmoScale,
            meshCacheLimit = curState.adaptiveConfig.meshCacheLimit,
            batchMeshSigs = batchSigScratch,
            batchCount = outBatchIdx,
            batchIntParams = batchIntScratch,
            batchIntStride = INT_STRIDE,
            batchFloatParams = batchFloatScratch,
            batchFloatStride = FLOAT_STRIDE,
            instanceMatrices = matrixScratch,
            instanceMatricesFloatCount = totalMatrixFloats
        )

        hasSubmittedFullFrame = true
        scenePlanDirty = needsRender
        lastPlannedOrigin = plan.originState
        lastPlannedAspect = aspect
        lastPlannedDistance = cam.distance
        lastPlannedTargetX = cam.targetX
        lastPlannedTargetY = cam.targetY
        lastPlannedTargetZ = cam.targetZ
        lastPlannedCulledCount = plan.telemetry.culledByDistanceOrChunk +
            plan.telemetry.culledByFrustum +
            plan.telemetry.culledByOcclusion
        lastPlannedHasLightObject = hasLightObj

        if (!recordedFirstFrame && NativeRendererBridge.nativeHasPresentedFirstFrame(nativeHandle)) {
            recordedFirstFrame = true
            val latencyMs = ((System.nanoTime() - hostCreatedNs) / 1_000_000L).coerceAtLeast(0L)
            PerformanceDiagnostics.record3DFirstFrameLatency(latencyMs)
        }
    }

    private fun gpuMeshSignature(obj: SceneObject3D, maxSegmentsCap: Int, lodTier: LodTier): String {
        val uvHash = obj.uvData?.activeMap?.let { uv ->
            "${uv.uvCoords.size}:${uv.faceUvIndices.size}:${uv.revision}"
        } ?: "nouv"
        val fmHash = obj.faceMaterialIndices?.contentHashCode() ?: 0
        return "${PrimitiveMeshGenerator.meshSignature(obj, maxSegmentsCap, lodTier)}|u:$uvHash|m:$fmHash:${obj.materialIds.size}"
    }

    private fun syncSceneTextures(textures: List<TextureAsset>, materials: List<MaterialSlot3D>) {
        if (!nativeReady || nativeHandle == 0L || textures.isEmpty()) return
        if (textures === lastSyncedTexturesRef && materials === lastSyncedMaterialsRef) return
        lastSyncedTexturesRef = textures
        lastSyncedMaterialsRef = materials
        textureLookupScratch.clear()
        for (i in textures.indices) {
            val tex = textures[i]
            textureLookupScratch[tex.id] = tex
            var uvTr: TextureUvTransform? = null
            for (mi in materials.indices) {
                val mat = materials[mi]
                if (mat.textureBindings.values.any { it.textureId == tex.id }) {
                    uvTr = mat.uvTransform
                    break
                }
            }
            val wrapCode = when (uvTr?.wrapMode ?: TextureWrapMode.REPEAT) {
                TextureWrapMode.REPEAT -> 0
                TextureWrapMode.CLAMP -> 1
                TextureWrapMode.MIRROR -> 2
            }
            val filterCode = when (uvTr?.filterMode ?: TextureFilterMode.TRILINEAR) {
                TextureFilterMode.NEAREST -> 0
                TextureFilterMode.LINEAR -> 1
                TextureFilterMode.TRILINEAR -> 2
            }
            val prev = uploadedTextures[tex.id]
            if (prev == null || prev.revision != tex.revision || prev.wrapCode != wrapCode || prev.filterCode != filterCode) {
                val pixelCountLong = tex.width.toLong() * tex.height.toLong()
                if (tex.width <= 0 || tex.height <= 0 || pixelCountLong <= 0L || pixelCountLong > 64_000_000L) continue
                val expectedSize = pixelCountLong.toInt()
                if (tex.flattenedArgb.size != expectedSize) continue
                val texKey = prev?.texKey ?: (nextTexKeyCounter++)
                NativeRendererBridge.nativeUploadTexture(
                    handle = nativeHandle,
                    texKey = texKey,
                    width = tex.width,
                    height = tex.height,
                    argbPixels = tex.flattenedArgb,
                    wrapMode = wrapCode,
                    filterMode = filterCode
                )
                uploadedTextures[tex.id] = UploadedTexState(texKey, tex.revision, wrapCode, filterCode)
            }
        }
    }

    private fun uploadMissingMeshes(
        batches: List<InstancedDrawBatch>,
        maxSegmentsCap: Int,
        sceneObjects: List<SceneObject3D>
    ) {
        batchGpuSigsScratch.clear()
        if (batches.isEmpty() || !nativeReady || nativeHandle == 0L) return
        pendingSigOrder.clear()
        pendingBatchBySig.clear()
        for (i in batches.indices) {
            val batch = batches[i]
            val sig = gpuMeshSignature(batch.prototypeObj, maxSegmentsCap, batch.lodTier)
            batchGpuSigsScratch.add(sig)
            if (!pendingBatchBySig.containsKey(sig)) {
                pendingSigOrder.add(sig)
                pendingBatchBySig[sig] = batch
            }
        }
        val queryCount = pendingSigOrder.size
        if (queryCount == 0) return

        if (missingQueryScratch.size < queryCount) {
            missingQueryScratch = Array(maxOf(queryCount, missingQueryScratch.size * 2)) { "" }
        }
        for (i in 0 until queryCount) {
            missingQueryScratch[i] = pendingSigOrder[i]
        }

        val missingFlags = NativeRendererBridge.nativeFindMissingMeshes(nativeHandle, missingQueryScratch, queryCount)
        var builtObjLookup = false
        var uploads = 0
        for (i in 0 until minOf(queryCount, missingFlags.size)) {
            if (!missingFlags[i]) continue
            if (uploads >= MAX_MESH_UPLOADS_PER_FRAME) {
                needsRender = true
                break
            }
            if (!builtObjLookup) {
                builtObjLookup = true
                objectLookupScratch.clear()
                for (oi in sceneObjects.indices) {
                    val o = sceneObjects[oi]
                    objectLookupScratch[o.id] = o
                }
            }
            val sig = pendingSigOrder[i]
            val batch = pendingBatchBySig[sig] ?: continue
            val mesh = PrimitiveMeshGenerator.generateForObject(
                obj = batch.prototypeObj,
                maxSegmentsCap = maxSegmentsCap,
                lodTier = batch.lodTier,
                sceneLookup = sceneObjectLookupFn
            )
            val payload = prepareRenderableMesh(batch.prototypeObj, mesh)
            if (payload.subRanges.isNotEmpty()) {
                subRangesByGpuSig[sig] = payload.subRanges
            } else {
                subRangesByGpuSig.remove(sig)
            }
            NativeRendererBridge.nativeUploadMesh(
                handle = nativeHandle,
                signature = sig,
                vertices = payload.vertices,
                normals = payload.normals,
                vertexColors = payload.vertexColors,
                uvs = payload.uvs,
                triIndices = payload.triIndices,
                wireIndices = payload.wireIndices
            )
            uploads++
        }
    }

    private class PreparedMeshPayload(
        val vertices: FloatArray,
        val normals: FloatArray,
        val vertexColors: FloatArray?,
        val uvs: FloatArray,
        val triIndices: ShortArray,
        val wireIndices: ShortArray,
        val subRanges: List<MaterialSubRange>
    )

    private fun prepareRenderableMesh(obj: SceneObject3D, src: MeshBuffers): PreparedMeshPayload {
        val uvData = obj.uvData
        val triCount = src.triangleIndices.size / 3
        val faceMats = obj.faceMaterialIndices
        val multiMat = faceMats != null && obj.materialIds.size > 1 && triCount > 0

        // Fast fallback planar/box UV projection per vertex when mesh has no custom uvData
        fun fallbackUv(vIdx: Int): Pair<Float, Float> {
            val ix = vIdx * 3
            if (ix + 2 >= src.vertices.size) return 0f to 0f
            val x = src.vertices[ix]
            val y = src.vertices[ix + 1]
            val z = src.vertices[ix + 2]
            val nx = kotlin.math.abs(src.normals[ix])
            val ny = kotlin.math.abs(src.normals[ix + 1])
            val nz = kotlin.math.abs(src.normals[ix + 2])
            return when {
                ny >= nx && ny >= nz -> (x * 0.5f + 0.5f) to (z * 0.5f + 0.5f)
                nx >= nz -> (z * 0.5f + 0.5f) to (y * 0.5f + 0.5f)
                else -> (x * 0.5f + 0.5f) to (y * 0.5f + 0.5f)
            }
        }

        // Order triangles by material index if multi-material is active
        val orderedTris = ShortArray(src.triangleIndices.size)
        val orderedUvLookup = IntArray(src.triangleIndices.size) { -1 }
        val subRanges = ArrayList<MaterialSubRange>(4)

        val uvMap = uvData?.activeMap
        val triUvCornerIndices = if (uvMap != null && uvMap.uvCoords.size >= 2 && uvMap.faceUvCounts.isNotEmpty()) {
            val out = IntArray(triCount * 3) { -1 }
            var outTri = 0
            var off = 0
            for (f in uvMap.faceUvCounts.indices) {
                val c = uvMap.faceUvCounts[f]
                if (c >= 3 && off + c <= uvMap.faceUvIndices.size) {
                    for (k in 1 until c - 1) {
                        if (outTri < triCount) {
                            val b = outTri * 3
                            out[b] = uvMap.faceUvIndices[off]
                            out[b + 1] = uvMap.faceUvIndices[off + k]
                            out[b + 2] = uvMap.faceUvIndices[off + k + 1]
                            outTri++
                        }
                    }
                }
                off += c
            }
            out
        } else null

        if (multiMat) {
            val matBuckets = HashMap<Int, MutableList<Int>>(4)
            for (t in 0 until triCount) {
                val mIdx = if (t < faceMats!!.size) faceMats[t].coerceIn(0, obj.materialIds.lastIndex) else 0
                matBuckets.getOrPut(mIdx) { ArrayList() }.add(t)
            }
            var writeIdx = 0
            for (mIdx in matBuckets.keys.sorted()) {
                val list = matBuckets[mIdx] ?: continue
                val startIdx = writeIdx
                for (t in list) {
                    val b = t * 3
                    orderedTris[writeIdx] = src.triangleIndices[b]
                    orderedTris[writeIdx + 1] = src.triangleIndices[b + 1]
                    orderedTris[writeIdx + 2] = src.triangleIndices[b + 2]
                    if (triUvCornerIndices != null && b + 2 < triUvCornerIndices.size) {
                        orderedUvLookup[writeIdx] = triUvCornerIndices[b]
                        orderedUvLookup[writeIdx + 1] = triUvCornerIndices[b + 1]
                        orderedUvLookup[writeIdx + 2] = triUvCornerIndices[b + 2]
                    }
                    writeIdx += 3
                }
                subRanges.add(MaterialSubRange(mIdx, startIdx, writeIdx - startIdx))
            }
        } else {
            System.arraycopy(src.triangleIndices, 0, orderedTris, 0, src.triangleIndices.size)
            if (triUvCornerIndices != null) {
                System.arraycopy(triUvCornerIndices, 0, orderedUvLookup, 0, minOf(orderedUvLookup.size, triUvCornerIndices.size))
            }
        }

        // If mesh has uvData and enough headroom in 16-bit indices, split seam corners cleanly
        if (uvMap != null && uvMap.uvCoords.size >= 2) {
            val cornerMap = HashMap<Long, Int>(src.vertexCount * 2)
            val newVerts = ArrayList<Float>(src.vertices.size)
            val newNorms = ArrayList<Float>(src.normals.size)
            val newCols = src.vertexColors?.let { ArrayList<Float>(it.size) }
            val newUvs = ArrayList<Float>(src.vertexCount * 2)
            val mappedTris = ShortArray(orderedTris.size)
            val oldToAnyNew = IntArray(src.vertexCount) { -1 }

            var overflow = false
            for (c in orderedTris.indices) {
                val origV = orderedTris[c].toInt() and 0xFFFF
                val uvIdx = orderedUvLookup[c]
                val u: Float
                val v: Float
                if (uvIdx >= 0 && uvIdx * 2 + 1 < uvMap.uvCoords.size) {
                    u = uvMap.uvCoords[uvIdx * 2]
                    v = uvMap.uvCoords[uvIdx * 2 + 1]
                } else {
                    val p = fallbackUv(origV)
                    u = p.first; v = p.second
                }
                val uq = (u * 8192f).toInt()
                val vq = (v * 8192f).toInt()
                val key = (origV.toLong() shl 32) xor ((uq.toLong() shl 16) xor (vq.toLong() and 0xFFFFL))
                var newV = cornerMap[key]
                if (newV == null) {
                    val candidate = newVerts.size / 3
                    if (candidate >= 65000) {
                        overflow = true
                        break
                    }
                    newV = candidate
                    val s = origV * 3
                    newVerts.add(src.vertices.getOrElse(s) { 0f })
                    newVerts.add(src.vertices.getOrElse(s + 1) { 0f })
                    newVerts.add(src.vertices.getOrElse(s + 2) { 0f })
                    newNorms.add(src.normals.getOrElse(s) { 0f })
                    newNorms.add(src.normals.getOrElse(s + 1) { 1f })
                    newNorms.add(src.normals.getOrElse(s + 2) { 0f })
                    if (newCols != null && src.vertexColors != null) {
                        newCols.add(src.vertexColors.getOrElse(s) { 1f })
                        newCols.add(src.vertexColors.getOrElse(s + 1) { 1f })
                        newCols.add(src.vertexColors.getOrElse(s + 2) { 1f })
                    }
                    newUvs.add(u)
                    newUvs.add(v)
                    cornerMap[key] = newV
                    if (oldToAnyNew[origV] == -1) oldToAnyNew[origV] = newV
                }
                mappedTris[c] = newV.toShort()
            }

            if (!overflow && newVerts.isNotEmpty()) {
                val mappedWires = ShortArray(src.wireIndices.size) { i ->
                    val ov = src.wireIndices[i].toInt() and 0xFFFF
                    val mv = if (ov in oldToAnyNew.indices && oldToAnyNew[ov] >= 0) oldToAnyNew[ov] else 0
                    mv.toShort()
                }
                return PreparedMeshPayload(
                    vertices = newVerts.toFloatArray(),
                    normals = newNorms.toFloatArray(),
                    vertexColors = newCols?.toFloatArray(),
                    uvs = newUvs.toFloatArray(),
                    triIndices = mappedTris,
                    wireIndices = mappedWires,
                    subRanges = subRanges
                )
            }
        }

        // Direct per-vertex fallback UVs
        val uvs = FloatArray(src.vertexCount * 2)
        for (vi in 0 until src.vertexCount) {
            val (u, v) = fallbackUv(vi)
            uvs[vi * 2] = u
            uvs[vi * 2 + 1] = v
        }
        return PreparedMeshPayload(
            vertices = src.vertices,
            normals = src.normals,
            vertexColors = src.vertexColors,
            uvs = uvs,
            triIndices = orderedTris,
            wireIndices = src.wireIndices,
            subRanges = subRanges
        )
    }
}

/**
 * Pure-Kotlin helper that packs all 11 PBR texture channels, workflow mode, and scalar parameters
 * into the flat JNI arrays consumed by `native_bridge.cpp`.
 */
internal object NativePbrBatchPacker {
    const val INT_STRIDE = 18
    const val FLOAT_STRIDE = 34

    fun workflowModeCode(workflow: PbrWorkflowMode): Int = when (workflow) {
        PbrWorkflowMode.METALLIC_ROUGHNESS -> 0
        PbrWorkflowMode.SPECULAR_GLOSSINESS -> 1
    }

    fun packBatchParams(
        outInts: IntArray,
        iBase: Int,
        outFloats: FloatArray,
        fBase: Int,
        instCount: Int,
        matOffset: Int,
        flags: Int,
        triStartIndex: Int,
        triDrawCount: Int,
        alphaModeCode: Int,
        matSlot: MaterialSlot3D?,
        displayMode: ViewportDisplayMode,
        isXRay: Boolean,
        showMaterialTextures: Boolean,
        hasVertexColors: Boolean,
        wireR: Float,
        wireG: Float,
        wireB: Float,
        wireA: Float,
        resolveTexKey: (String) -> Int
    ) {
        outInts[iBase + 0] = instCount
        outInts[iBase + 1] = matOffset
        outInts[iBase + 2] = flags
        outInts[iBase + 3] = triStartIndex
        outInts[iBase + 4] = triDrawCount
        outInts[iBase + 5] = alphaModeCode

        fun texKeyFor(channel: TextureMapChannel): Int {
            if (!showMaterialTextures || matSlot == null) return 0
            val binding = matSlot.textureBindings[channel] ?: return 0
            return resolveTexKey(binding.textureId)
        }

        outInts[iBase + 6] = texKeyFor(TextureMapChannel.BASE_COLOR)
        outInts[iBase + 7] = texKeyFor(TextureMapChannel.NORMAL)
        outInts[iBase + 8] = texKeyFor(TextureMapChannel.ROUGHNESS)
        outInts[iBase + 9] = texKeyFor(TextureMapChannel.METALLIC)
        outInts[iBase + 10] = texKeyFor(TextureMapChannel.AMBIENT_OCCLUSION)
        outInts[iBase + 11] = texKeyFor(TextureMapChannel.EMISSIVE)
        outInts[iBase + 12] = texKeyFor(TextureMapChannel.OPACITY)
        outInts[iBase + 13] = texKeyFor(TextureMapChannel.HEIGHT)
        outInts[iBase + 14] = texKeyFor(TextureMapChannel.DISPLACEMENT)
        outInts[iBase + 15] = texKeyFor(TextureMapChannel.SPECULAR)
        outInts[iBase + 16] = texKeyFor(TextureMapChannel.CLEARCOAT)
        outInts[iBase + 17] = if (showMaterialTextures && matSlot != null) {
            workflowModeCode(matSlot.workflow)
        } else {
            0
        }

        val matAlpha = (matSlot?.alpha ?: 1.0f).coerceIn(0.05f, 1.0f)
        val argb = when {
            displayMode == ViewportDisplayMode.SOLID -> matSlot?.baseColorArgb ?: 0xFFC2C6CE
            else -> matSlot?.baseColorArgb ?: 0xFFB8BEC8
        }
        val baseR = ((argb shr 16) and 0xFF) / 255.0f
        val baseG = ((argb shr 8) and 0xFF) / 255.0f
        val baseB = (argb and 0xFF) / 255.0f
        val alphaOut = if (isXRay) 0.36f else matAlpha

        val metallicOut: Float
        val roughnessOut: Float
        val emR: Float
        val emG: Float
        val emB: Float
        if (showMaterialTextures) {
            metallicOut = (matSlot?.metallic ?: 0.08f).coerceIn(0f, 1f)
            roughnessOut = (matSlot?.roughness ?: 0.48f).coerceIn(0.06f, 1f)
            val eStrength = (matSlot?.emissionStrength ?: 0f).coerceAtLeast(0f)
            val eArgb = matSlot?.emissionArgb ?: 0xFF000000
            emR = (((eArgb shr 16) and 0xFF) / 255.0f) * eStrength
            emG = (((eArgb shr 8) and 0xFF) / 255.0f) * eStrength
            emB = ((eArgb and 0xFF) / 255.0f) * eStrength
        } else {
            metallicOut = 0.05f
            roughnessOut = 0.56f
            emR = 0f
            emG = 0f
            emB = 0f
        }

        val specTintArgb = matSlot?.specularTintArgb ?: 0xFFFFFFFFL
        val specTintR = ((specTintArgb shr 16) and 0xFF) / 255.0f
        val specTintG = ((specTintArgb shr 8) and 0xFF) / 255.0f
        val specTintB = (specTintArgb and 0xFF) / 255.0f

        val uvTr = matSlot?.uvTransform ?: TextureUvTransform()
        outFloats[fBase + 0] = baseR
        outFloats[fBase + 1] = baseG
        outFloats[fBase + 2] = baseB
        outFloats[fBase + 3] = alphaOut
        outFloats[fBase + 4] = metallicOut
        outFloats[fBase + 5] = roughnessOut
        outFloats[fBase + 6] = emR
        outFloats[fBase + 7] = emG
        outFloats[fBase + 8] = emB
        outFloats[fBase + 9] = if (hasVertexColors) 1.0f else 0.0f
        outFloats[fBase + 10] = wireR
        outFloats[fBase + 11] = wireG
        outFloats[fBase + 12] = wireB
        outFloats[fBase + 13] = wireA
        outFloats[fBase + 14] = matSlot?.alphaCutoff ?: 0.5f
        outFloats[fBase + 15] = matSlot?.normalScale ?: 1f
        outFloats[fBase + 16] = matSlot?.aoStrength ?: 1f
        outFloats[fBase + 17] = if (showMaterialTextures) (matSlot?.clearcoat ?: 0f) else 0f
        outFloats[fBase + 18] = matSlot?.clearcoatRoughness ?: 0.1f
        outFloats[fBase + 19] = if (showMaterialTextures) (matSlot?.sheen ?: 0f) else 0f
        outFloats[fBase + 20] = matSlot?.ior ?: 1.5f
        outFloats[fBase + 21] = if (showMaterialTextures) (matSlot?.transmission ?: 0f) else 0f
        outFloats[fBase + 22] = uvTr.scaleU
        outFloats[fBase + 23] = uvTr.scaleV
        outFloats[fBase + 24] = uvTr.offsetU
        outFloats[fBase + 25] = uvTr.offsetV
        outFloats[fBase + 26] = Math.toRadians(uvTr.rotationDeg.toDouble()).toFloat()
        outFloats[fBase + 27] = if (showMaterialTextures) (matSlot?.specular ?: 0.5f) else 0.5f
        outFloats[fBase + 28] = if (showMaterialTextures) specTintR else 1f
        outFloats[fBase + 29] = if (showMaterialTextures) specTintG else 1f
        outFloats[fBase + 30] = if (showMaterialTextures) specTintB else 1f
        outFloats[fBase + 31] = if (showMaterialTextures) (matSlot?.glossiness ?: 0.45f) else 0.45f
        outFloats[fBase + 32] = if (showMaterialTextures) (matSlot?.heightScale ?: 0.05f) else 0f
        outFloats[fBase + 33] = if (showMaterialTextures) (matSlot?.displacementStrength ?: 0f) else 0f
    }
}

