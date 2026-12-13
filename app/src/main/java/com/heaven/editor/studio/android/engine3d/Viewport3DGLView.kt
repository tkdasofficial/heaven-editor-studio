package com.heaven.editor.studio.android.engine3d

import android.content.Context
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.rigging.BoneHierarchySolver
import com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry
import com.heaven.editor.studio.android.ui.theme.LocalStudioColors
import com.heaven.editor.studio.android.ui.theme.StudioColors
import com.heaven.editor.studio.android.ui.theme.StudioMonoTextStyle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class Viewport3DRenderState(
    val scene: Workspace3DDocument,
    val selectedObjectIds: Set<String>,
    val activeMode: Mode3D,
    val editSelectionMode: EditSelectionMode,
    val selectedEditIndex: Int,
    val maxSegmentsCap: Int,
    val resolutionScale: Float,
    val fpsCap: Int = 60,
    val isInteracting: Boolean = false,
    val adaptiveConfig: AdaptiveScalabilityConfig = AdaptiveScalabilityConfig.fromDevice(null, ViewportQuality.BALANCED, null),
    val manualOriginRebaseNonce: Long = 0L,
    val renderTick: Long = 0L,
    val objectMoveMode: Boolean = false,
    val transformTool: TransformTool3D = TransformTool3D.SELECT,
    val boxSelectMode: Boolean = false,
    val selectedVertices: Set<Int> = emptySet(),
    val selectedEdges: Set<Long> = emptySet(),
    val selectedFaces: Set<Int> = emptySet(),
    val activeSculptBrush: SculptBrushType = SculptBrushType.DRAW,
    val sculptBrushRadius: Float = 0.65f,
    val isolatedObjectIds: Set<String> = emptySet(),
    val selectedCurvePointIndex: Int = -1,
    val showSkeletons: Boolean = true,
    val showWeightHeatmap: Boolean = false,
    val activeWeightBoneId: String? = null,
    val weightPaintMode: Boolean = false,
    val weightBrushRadius: Float = 0.22f,
    val rigPoseRevision: Long = 0L,
    val showUvSeams: Boolean = true,
    val uvRevision: Long = 0L,
    val materialPreviewChannel: MaterialPreviewChannel = MaterialPreviewChannel.COMBINED_PBR,
    val materialRevision: Long = 0L,
    val texturePaintBrushRadiusPx: Float = 24f,
    val precisionControllerActive: Boolean = false,
    val primarySelectedObjectId: String? = selectedObjectIds.firstOrNull()
)

@Composable
fun Viewport3DView(
    renderState: Viewport3DRenderState,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>? = null,
    onOrbitDelta: (dx: Float, dy: Float) -> Unit,
    onPanDelta: (dx: Float, dy: Float) -> Unit,
    onZoomFactor: (zoom: Float) -> Unit,
    onTapViewport: (nx: Float, ny: Float, viewW: Float, viewH: Float) -> Unit,
    onDoubleTapViewport: () -> Unit,
    onInteractionStateChanged: (Boolean) -> Unit = {},
    onTelemetryUpdate: (WorldRenderTelemetry) -> Unit = {},
    onViewportDragAction: (dx: Float, dy: Float, pointerX: Float, pointerY: Float, viewW: Float, viewH: Float, phase: Int) -> Unit = { _, _, _, _, _, _, _ -> },
    onBoxSelectComplete: (minX: Float, minY: Float, maxX: Float, maxY: Float, viewW: Float, viewH: Float) -> Unit = { _, _, _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    var viewportSize by remember { mutableStateOf(IntSize(1, 1)) }
    val isRobolectric = remember { Build.FINGERPRINT.equals("robolectric", ignoreCase = true) }

    var boxDragStart by remember { mutableStateOf<Offset?>(null) }
    var boxDragEnd by remember { mutableStateOf<Offset?>(null) }
    var sculptCursorPos by remember { mutableStateOf<Offset?>(null) }

    val latestState by rememberUpdatedState(renderState)
    val latestOnOrbit by rememberUpdatedState(onOrbitDelta)
    val latestOnPan by rememberUpdatedState(onPanDelta)
    val latestOnZoom by rememberUpdatedState(onZoomFactor)
    val latestOnTap by rememberUpdatedState(onTapViewport)
    val latestOnDoubleTap by rememberUpdatedState(onDoubleTapViewport)
    val latestOnInteraction by rememberUpdatedState(onInteractionStateChanged)
    val latestOnTelemetry by rememberUpdatedState(onTelemetryUpdate)
    val latestOnDragAction by rememberUpdatedState(onViewportDragAction)
    val latestOnBoxSelect by rememberUpdatedState(onBoxSelectComplete)

    val lifecycleOwner = LocalLifecycleOwner.current

    Box(
        modifier = modifier
            .onSizeChanged { viewportSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { pos ->
                        latestOnTap(pos.x, pos.y, viewportSize.width.toFloat(), viewportSize.height.toFloat())
                    },
                    onDoubleTap = {
                        latestOnDoubleTap()
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    var signaledActive = false
                    var dragMode = 0 // 0=orbit, 1=boxSelect, 2=directDragAction (MoveMode / Sculpt / EditTransform)
                    val curSt = latestState
                    val hasSelection = curSt.selectedObjectIds.isNotEmpty()
                    val hasEditSelection = curSt.selectedVertices.isNotEmpty() || curSt.selectedEdges.isNotEmpty() || curSt.selectedFaces.isNotEmpty()
                    val hasActiveBone = curSt.scene.objects.any {
                        it.kind == ObjectKind3D.ARMATURE && it.armatureData?.activeBoneId != null
                    }
                    if (curSt.precisionControllerActive) {
                        // Floating Precision Controller ON: 1-finger drag rotates camera; disable direct touch editing
                        dragMode = 0
                    } else if (curSt.activeMode == Mode3D.EDIT && curSt.boxSelectMode) {
                        dragMode = 1
                        boxDragStart = firstDown.position
                        boxDragEnd = firstDown.position
                    } else if (
                        (curSt.activeMode == Mode3D.SCULPT && hasSelection) ||
                        (curSt.activeMode == Mode3D.TEXTURE_PAINT && hasSelection) ||
                        (curSt.activeMode == Mode3D.RIGGING && curSt.weightPaintMode && hasSelection) ||
                        (curSt.activeMode == Mode3D.SKELETON && curSt.transformTool != TransformTool3D.SELECT && hasActiveBone) ||
                        (curSt.activeMode == Mode3D.RIGGING && !curSt.weightPaintMode && curSt.transformTool != TransformTool3D.SELECT && hasActiveBone) ||
                        (curSt.activeMode == Mode3D.OBJECT && (curSt.objectMoveMode || curSt.transformTool != TransformTool3D.SELECT) && hasSelection) ||
                        (curSt.activeMode == Mode3D.EDIT && curSt.transformTool != TransformTool3D.SELECT && hasEditSelection)
                    ) {
                        dragMode = 2
                    }

                    var startedAction = false
                    var lastPos = firstDown.position
                    try {
                        do {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.count { it.pressed }
                            if (activePointers >= 2) {
                                // Two-finger zoom/pan always controls camera safely without mutating geometry
                                boxDragStart = null
                                boxDragEnd = null
                                sculptCursorPos = null
                                if (!signaledActive) {
                                    signaledActive = true
                                    latestOnInteraction(true)
                                }
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val centroidSize = event.calculateCentroidSize(useCurrent = true)
                                if (centroidSize > 0f && abs(zoomChange - 1f) > 0.002f) {
                                    latestOnZoom(zoomChange)
                                }
                                if (panChange != Offset.Zero) {
                                    latestOnPan(panChange.x, panChange.y)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            } else if (activePointers == 1) {
                                val panChange = event.calculatePan()
                                val pointerPos = event.changes.firstOrNull { it.pressed }?.position ?: lastPos
                                lastPos = pointerPos
                                if (panChange != Offset.Zero) {
                                    if (!signaledActive) {
                                        signaledActive = true
                                        latestOnInteraction(true)
                                    }
                                    when (dragMode) {
                                        1 -> {
                                            boxDragEnd = pointerPos
                                        }
                                        2 -> {
                                            val w = viewportSize.width.toFloat().coerceAtLeast(1f)
                                            val h = viewportSize.height.toFloat().coerceAtLeast(1f)
                                            if (latestState.activeMode == Mode3D.SCULPT ||
                                                latestState.activeMode == Mode3D.TEXTURE_PAINT ||
                                                (latestState.activeMode == Mode3D.RIGGING && latestState.weightPaintMode)
                                            ) {
                                                sculptCursorPos = pointerPos
                                            }
                                            if (!startedAction) {
                                                startedAction = true
                                                latestOnDragAction(0f, 0f, firstDown.position.x, firstDown.position.y, w, h, 0)
                                            }
                                            latestOnDragAction(panChange.x, panChange.y, pointerPos.x, pointerPos.y, w, h, 1)
                                        }
                                        else -> {
                                            latestOnOrbit(panChange.x, panChange.y)
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        val s = boxDragStart
                        val e = boxDragEnd
                        if (dragMode == 1 && s != null && e != null) {
                            if (abs(e.x - s.x) > 8f || abs(e.y - s.y) > 8f) {
                                latestOnBoxSelect(
                                    min(s.x, e.x), min(s.y, e.y),
                                    max(s.x, e.x), max(s.y, e.y),
                                    viewportSize.width.toFloat().coerceAtLeast(1f),
                                    viewportSize.height.toFloat().coerceAtLeast(1f)
                                )
                            }
                        }
                        if (dragMode == 2 && startedAction) {
                            latestOnDragAction(
                                0f, 0f, lastPos.x, lastPos.y,
                                viewportSize.width.toFloat().coerceAtLeast(1f),
                                viewportSize.height.toFloat().coerceAtLeast(1f),
                                2
                            )
                        }
                        boxDragStart = null
                        boxDragEnd = null
                        sculptCursorPos = null
                        if (signaledActive) {
                            latestOnInteraction(false)
                        }
                    }
                }
            }
    ) {
        var useFallbackCanvas by remember(isRobolectric) { mutableStateOf(isRobolectric) }
        if (useFallbackCanvas) {
            Fallback3DViewportCanvas(
                renderState = latestState,
                liveCameraFlow = liveCameraFlow,
                onTelemetryUpdate = latestOnTelemetry,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val hostRef = remember { mutableStateOf<NativeViewportHost?>(null) }

            LaunchedEffect(liveCameraFlow, hostRef.value) {
                val flow = liveCameraFlow ?: return@LaunchedEffect
                val host = hostRef.value ?: return@LaunchedEffect
                flow.collect { cam ->
                    host.updateCamera(cam)
                }
            }

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> hostRef.value?.onPause()
                        Lifecycle.Event.ON_RESUME -> hostRef.value?.onResume()
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                    hostRef.value?.dispose()
                    hostRef.value = null
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx: Context ->
                    val host = NativeViewportHost(
                        context = ctx,
                        initialState = latestState,
                        onTelemetry = { telemetry -> latestOnTelemetry(telemetry) },
                        onNativeFatalError = { useFallbackCanvas = true }
                    )
                    liveCameraFlow?.value?.let { host.updateCamera(it) }
                    hostRef.value = host
                    host.textureView
                },
                update = {
                    hostRef.value?.updateStateIfChanged(renderState)
                }
            )
        }

        // Compose HUD Overlay for Edit Selections, Box-Select Marquee, Curves, Sculpt Brush Ring & Move Mode border
        ViewportEditAndOverlayCanvas(
            renderState = renderState,
            liveCameraFlow = liveCameraFlow,
            boxDragStart = boxDragStart,
            boxDragEnd = boxDragEnd,
            sculptCursorPos = sculptCursorPos,
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ViewportEditAndOverlayCanvas(
    renderState: Viewport3DRenderState,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>?,
    boxDragStart: Offset?,
    boxDragEnd: Offset?,
    sculptCursorPos: Offset?,
    modifier: Modifier = Modifier
) {
    val armatures = remember(renderState.scene.objects) {
        renderState.scene.objects.filter { it.kind == ObjectKind3D.ARMATURE && it.isVisible && it.armatureData != null }
    }
    val showArmatureOverlay = renderState.showSkeletons && armatures.isNotEmpty() && (
        renderState.activeMode == Mode3D.SKELETON ||
            renderState.activeMode == Mode3D.RIGGING ||
            armatures.any { it.id in renderState.selectedObjectIds || it.armatureData?.xRayBones == true }
        )
    val showObjectBrackets = renderState.activeMode == Mode3D.OBJECT && renderState.selectedObjectIds.isNotEmpty()
    val showEditOverlay = (renderState.activeMode == Mode3D.EDIT || renderState.activeMode == Mode3D.UV_EDIT) &&
        (renderState.selectedVertices.isNotEmpty() || renderState.selectedEdges.isNotEmpty() || renderState.selectedFaces.isNotEmpty() ||
            renderState.scene.objects.any { it.id in renderState.selectedObjectIds && it.kind == ObjectKind3D.CURVE })
    val activeUvSeamObj = if (renderState.showUvSeams && (renderState.activeMode == Mode3D.UV_EDIT || renderState.activeMode == Mode3D.EDIT)) {
        renderState.scene.objects.firstOrNull {
            it.id in renderState.selectedObjectIds && it.kind == ObjectKind3D.MESH && (it.uvData?.seamEdges?.isNotEmpty() == true)
        }
    } else null
    val needsOverlay = showObjectBrackets || showEditOverlay || activeUvSeamObj != null || showArmatureOverlay || boxDragStart != null || sculptCursorPos != null || renderState.objectMoveMode

    if (!needsOverlay) return

    ViewportEditAndOverlayCanvasContent(
        renderState = renderState,
        liveCameraFlow = liveCameraFlow,
        armatures = armatures,
        showArmatureOverlay = showArmatureOverlay,
        showObjectBrackets = showObjectBrackets,
        showEditOverlay = showEditOverlay,
        activeUvSeamObj = activeUvSeamObj,
        boxDragStart = boxDragStart,
        boxDragEnd = boxDragEnd,
        sculptCursorPos = sculptCursorPos,
        modifier = modifier
    )
}

private inline fun projectPointXY(
    px: Float,
    py: Float,
    pz: Float,
    mvp: FloatArray,
    viewW: Float,
    viewH: Float,
    outXY: FloatArray
): Boolean {
    val clipX = mvp[0] * px + mvp[4] * py + mvp[8] * pz + mvp[12]
    val clipY = mvp[1] * px + mvp[5] * py + mvp[9] * pz + mvp[13]
    val clipW = mvp[3] * px + mvp[7] * py + mvp[11] * pz + mvp[15]
    if (clipW <= 1e-4f) return false
    val invW = 1f / clipW
    outXY[0] = (clipX * invW * 0.5f + 0.5f) * viewW
    outXY[1] = (1f - (clipY * invW * 0.5f + 0.5f)) * viewH
    return true
}

@Composable
private fun ViewportEditAndOverlayCanvasContent(
    renderState: Viewport3DRenderState,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>?,
    armatures: List<SceneObject3D>,
    showArmatureOverlay: Boolean,
    showObjectBrackets: Boolean,
    showEditOverlay: Boolean,
    activeUvSeamObj: SceneObject3D?,
    boxDragStart: Offset?,
    boxDragEnd: Offset?,
    sculptCursorPos: Offset?,
    modifier: Modifier = Modifier
) {
    // Hold State without reading .value in composition so Canvas DrawScope reads camera without recomposing
    val liveCamState = liveCameraFlow?.collectAsState()
    val sc = LocalStudioColors.current
    val primarySelectedId = renderState.primarySelectedObjectId ?: renderState.selectedObjectIds.firstOrNull()
    val textMeasurer = rememberTextMeasurer()
    val worldMap = remember(renderState.scene.objects, renderState.rigPoseRevision) {
        HierarchyTransformResolver.resolveAll(renderState.scene.objects)
    }
    val activeObj = remember(renderState.scene.objects, primarySelectedId, renderState.selectedObjectIds, activeUvSeamObj) {
        renderState.scene.objects.firstOrNull { it.id == primarySelectedId }
            ?: renderState.scene.objects.firstOrNull { it.id in renderState.selectedObjectIds }
            ?: activeUvSeamObj
    }
    val activeEditableMesh = remember(activeObj, renderState.uvRevision) {
        activeObj?.let { EditableMesh.fromSceneObject(it) }
    }
    val armDataMap = remember(armatures) {
        armatures.associate { it.id to it.armatureData!! }
    }
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f) }
    val scratchBonePath = remember { Path() }
    val scratchViewM = remember { FloatArray(16) }
    val scratchProjM = remember { FloatArray(16) }
    val scratchVpM = remember { FloatArray(16) }
    val scratchModelM = remember { FloatArray(16) }
    val scratchMvpM = remember { FloatArray(16) }
    val scratchProjA = remember { FloatArray(2) }
    val scratchProjB = remember { FloatArray(2) }
    val boneHighlightStyle = remember(sc) {
        StudioMonoTextStyle.copy(fontWeight = FontWeight.Bold, color = sc.selectionPrimary)
    }
    val boneNormalStyle = remember(sc) {
        StudioMonoTextStyle.copy(fontWeight = FontWeight.Medium, color = sc.textPrimary)
    }
    if (showArmatureOverlay) {
        remember(renderState.scene.objects, renderState.showWeightHeatmap, renderState.activeWeightBoneId, renderState.rigPoseRevision) {
            RigRenderPoseRegistry.syncScene(
                objects = renderState.scene.objects,
                showWeightHeatmap = renderState.showWeightHeatmap,
                activeWeightBoneId = renderState.activeWeightBoneId
            )
            true
        }
    }
    val halfExtentsById = remember(renderState.scene.objects) {
        renderState.scene.objects.associate { it.id to estimateLocalHalfExtents(it) }
    }
    val unselectedVertPtsScratch = remember { ArrayList<Offset>(256) }
    val pri72 = remember(sc) { sc.selectionPrimary.copy(alpha = 0.72f) }
    val pri92 = remember(sc) { sc.selectionPrimary.copy(alpha = 0.92f) }
    val sec16 = remember(sc) { sc.selectionSecondary.copy(alpha = 0.16f) }
    val sec92 = remember(sc) { sc.selectionSecondary.copy(alpha = 0.92f) }
    val sec95 = remember(sc) { sc.selectionSecondary.copy(alpha = 0.95f) }
    val contrast55 = remember(sc) { sc.selectionContrast.copy(alpha = 0.55f) }
    val contrast60 = remember(sc) { sc.selectionContrast.copy(alpha = 0.6f) }
    val contrast65 = remember(sc) { sc.selectionContrast.copy(alpha = 0.65f) }
    val contrast78 = remember(sc) { sc.selectionContrast.copy(alpha = 0.78f) }
    val contrast85 = remember(sc) { sc.selectionContrast.copy(alpha = 0.85f) }
    val contrast88 = remember(sc) { sc.selectionContrast.copy(alpha = 0.88f) }
    val text85 = remember(sc) { sc.textPrimary.copy(alpha = 0.85f) }
    val texPaint92 = remember { Color(0xFFEC4899).copy(alpha = 0.92f) }
    val boneRelColor = remember { Color(0xFF94A3B8).copy(alpha = 0.65f) }
    val controlBoneColor = remember { Color(0xFFC084FC) }
    val scratchProjC = remember { FloatArray(2) }
    val scratchProjD = remember { FloatArray(2) }

    Canvas(modifier = modifier) {
        val liveCam = liveCamState?.value ?: renderState.scene.camera
        val w = size.width
        val h = size.height
        val aspect = (w / h.coerceAtLeast(1f)).coerceAtLeast(0.1f)

        if (renderState.objectMoveMode && renderState.activeMode == Mode3D.OBJECT) {
            drawRect(
                color = pri72,
                style = Stroke(width = 4f)
            )
        }

        if (boxDragStart != null && boxDragEnd != null) {
            val lx = min(boxDragStart.x, boxDragEnd.x)
            val ly = min(boxDragStart.y, boxDragEnd.y)
            val bw = abs(boxDragEnd.x - boxDragStart.x)
            val bh = abs(boxDragEnd.y - boxDragStart.y)
            drawRect(
                color = sec16,
                topLeft = Offset(lx, ly),
                size = Size(bw, bh)
            )
            drawRect(
                color = contrast60,
                topLeft = Offset(lx, ly),
                size = Size(bw, bh),
                style = Stroke(width = 3.6f)
            )
            drawRect(
                color = sec95,
                topLeft = Offset(lx, ly),
                size = Size(bw, bh),
                style = Stroke(width = 2.0f)
            )
        }

        if (sculptCursorPos != null) {
            val isWeightBrush = renderState.activeMode == Mode3D.RIGGING && renderState.weightPaintMode
            val isTexPaint = renderState.activeMode == Mode3D.TEXTURE_PAINT
            val pxR = when {
                isTexPaint -> renderState.texturePaintBrushRadiusPx.coerceIn(10f, 160f)
                isWeightBrush -> (renderState.weightBrushRadius * 64f).coerceIn(20f, 180f)
                else -> (renderState.sculptBrushRadius * 64f).coerceIn(20f, 180f)
            }
            val reticleColor = when {
                isTexPaint -> texPaint92
                isWeightBrush -> sec92
                else -> pri92
            }
            drawCircle(
                color = contrast65,
                radius = pxR,
                center = sculptCursorPos,
                style = Stroke(width = 4.2f)
            )
            drawCircle(
                color = reticleColor,
                radius = pxR,
                center = sculptCursorPos,
                style = Stroke(width = 2.2f)
            )
        }

        val (nearP, farP) = Math3D.computeDynamicNearFar(liveCam.distance, 50_000.0)
        val eye = Math3D.cameraEyeD(liveCam.targetX, liveCam.targetY, liveCam.targetZ, liveCam.yawDeg, liveCam.pitchDeg, liveCam.distance)
        Math3D.lookAtInto(
            scratchViewM,
            eye.x.toFloat(), eye.y.toFloat(), eye.z.toFloat(),
            liveCam.targetX.toFloat(), liveCam.targetY.toFloat(), liveCam.targetZ.toFloat(),
            0f, 1f, 0f
        )
        if (liveCam.projection == ProjectionMode.PERSPECTIVE) {
            Math3D.perspectiveInto(scratchProjM, liveCam.fovDeg, aspect, nearP, farP)
        } else {
            val hs = liveCam.orthoScale.toFloat()
            Math3D.orthoInto(scratchProjM, hs * aspect, hs, nearP, farP)
        }
        Math3D.multiplyInto(scratchVpM, scratchProjM, scratchViewM)

        if (showObjectBrackets) {
            val zeroOrigin = Vec3d(0.0, 0.0, 0.0)
            for (obj in renderState.scene.objects) {
                if (obj.id !in renderState.selectedObjectIds || !obj.isVisible) continue
                if (renderState.isolatedObjectIds.isNotEmpty() && obj.id !in renderState.isolatedObjectIds) continue
                val wt = worldMap[obj.id]
                if (wt != null) {
                    wt.writeRelativeMatrix(scratchModelM, zeroOrigin)
                } else {
                    Math3D.trsMatrixInto(
                        scratchModelM,
                        obj.transform.locX.toFloat(), obj.transform.locY.toFloat(), obj.transform.locZ.toFloat(),
                        obj.transform.rotX, obj.transform.rotY, obj.transform.rotZ,
                        obj.transform.scaleX.toFloat(), obj.transform.scaleY.toFloat(), obj.transform.scaleZ.toFloat()
                    )
                }
                Math3D.multiplyInto(scratchMvpM, scratchVpM, scratchModelM)
                val isPrimary = obj.id == primarySelectedId
                val accent = if (isPrimary) sc.selectionPrimary else sc.selectionSecondary
                val strokeW = if (isPrimary) 2.5f else 1.9f
                val contrastW = strokeW + 2.2f
                val (hx, hy, hz) = halfExtentsById[obj.id] ?: estimateLocalHalfExtents(obj)

                var minX = Float.POSITIVE_INFINITY
                var minY = Float.POSITIVE_INFINITY
                var maxX = Float.NEGATIVE_INFINITY
                var maxY = Float.NEGATIVE_INFINITY
                var projCount = 0
                for (sxSign in -1..1 step 2) {
                    for (sySign in -1..1 step 2) {
                        for (szSign in -1..1 step 2) {
                            if (projectPointXY(hx * sxSign, hy * sySign, hz * szSign, scratchMvpM, w, h, scratchProjA)) {
                                projCount++
                                if (scratchProjA[0] < minX) minX = scratchProjA[0]
                                if (scratchProjA[1] < minY) minY = scratchProjA[1]
                                if (scratchProjA[0] > maxX) maxX = scratchProjA[0]
                                if (scratchProjA[1] > maxY) maxY = scratchProjA[1]
                            }
                        }
                    }
                }
                if (projCount >= 2 && maxX >= -24f && minX <= w + 24f && maxY >= -24f && minY <= h + 24f) {
                    val pad = 5f
                    val bx0 = (minX - pad).coerceIn(4f, w - 16f)
                    val by0 = (minY - pad).coerceIn(4f, h - 16f)
                    val bx1 = (maxX + pad).coerceIn(bx0 + 14f, w - 4f)
                    val by1 = (maxY + pad).coerceIn(by0 + 14f, h - 4f)
                    val arm = minOf((bx1 - bx0) * 0.28f, (by1 - by0) * 0.28f, 16f).coerceAtLeast(7f)

                    drawSelectionCornerBrackets(
                        x0 = bx0,
                        y0 = by0,
                        x1 = bx1,
                        y1 = by1,
                        armLen = arm,
                        contrastColor = contrast85,
                        accentColor = accent,
                        contrastWidth = contrastW,
                        accentWidth = strokeW
                    )
                    if (isPrimary) {
                        if (projectPointXY(0f, 0f, 0f, scratchMvpM, w, h, scratchProjA)) {
                            if (scratchProjA[0] in 0f..w && scratchProjA[1] in 0f..h) {
                                val pOff = Offset(scratchProjA[0], scratchProjA[1])
                                drawCircle(contrast85, radius = 5.2f, center = pOff)
                                drawCircle(accent, radius = 3.2f, center = pOff)
                            }
                        }
                    }
                }
            }
        }

        if ((showEditOverlay || activeUvSeamObj != null) && activeObj != null && activeEditableMesh != null) {
            val wt = worldMap[activeObj.id]
            if (wt != null) {
                wt.writeRelativeMatrix(scratchModelM, Vec3d(0.0, 0.0, 0.0))
            } else {
                Math3D.trsMatrixInto(
                    scratchModelM,
                    activeObj.transform.locX.toFloat(), activeObj.transform.locY.toFloat(), activeObj.transform.locZ.toFloat(),
                    activeObj.transform.rotX, activeObj.transform.rotY, activeObj.transform.rotZ,
                    activeObj.transform.scaleX.toFloat(), activeObj.transform.scaleY.toFloat(), activeObj.transform.scaleZ.toFloat()
                )
            }
            Math3D.multiplyInto(scratchMvpM, scratchVpM, scratchModelM)

            val editable = activeEditableMesh
            if (renderState.showUvSeams && activeObj.uvData?.seamEdges?.isNotEmpty() == true) {
                val seams = activeObj.uvData.seamEdges
                val maxDraw = min(seams.size, 1800)
                for (si in 0 until maxDraw) {
                    val ek = seams[si]
                    val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                    if (a in editable.vertices.indices && b in editable.vertices.indices) {
                        val va = editable.vertices[a]; val vb = editable.vertices[b]
                        if (projectPointXY(va.x, va.y, va.z, scratchMvpM, w, h, scratchProjA) &&
                            projectPointXY(vb.x, vb.y, vb.z, scratchMvpM, w, h, scratchProjB)
                        ) {
                            val pStart = Offset(scratchProjA[0], scratchProjA[1])
                            val pEnd = Offset(scratchProjB[0], scratchProjB[1])
                            drawLine(contrast65, pStart, pEnd, 5.2f)
                            drawLine(sc.danger, pStart, pEnd, 3.2f)
                        }
                    }
                }
            }
            for (ek in renderState.selectedEdges) {
                val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                if (a in editable.vertices.indices && b in editable.vertices.indices) {
                    val va = editable.vertices[a]; val vb = editable.vertices[b]
                    if (projectPointXY(va.x, va.y, va.z, scratchMvpM, w, h, scratchProjA) &&
                        projectPointXY(vb.x, vb.y, vb.z, scratchMvpM, w, h, scratchProjB)
                    ) {
                        val pStart = Offset(scratchProjA[0], scratchProjA[1])
                        val pEnd = Offset(scratchProjB[0], scratchProjB[1])
                        drawLine(contrast78, pStart, pEnd, 6.2f, cap = StrokeCap.Round)
                        drawLine(sc.selectionPrimary, pStart, pEnd, 3.8f, cap = StrokeCap.Round)
                    }
                }
            }
            for (fi in renderState.selectedFaces) {
                if (fi in editable.faces.indices) {
                    val fc = editable.faceCentroid(fi)
                    if (projectPointXY(fc.x, fc.y, fc.z, scratchMvpM, w, h, scratchProjA)) {
                        val c = Offset(scratchProjA[0], scratchProjA[1])
                        drawCircle(contrast85, radius = 8.0f, center = c)
                        drawCircle(sc.selectionPrimary, radius = 5.6f, center = c)
                        drawCircle(Color.White, radius = 2.0f, center = c)
                    }
                }
            }
            if (showEditOverlay && (renderState.editSelectionMode == EditSelectionMode.VERTEX || editable.faces.isEmpty())) {
                val maxV = min(editable.vertices.size, 1500)
                unselectedVertPtsScratch.clear()
                for (vi in 0 until maxV) {
                    if (vi in renderState.selectedVertices) continue
                    val vv = editable.vertices[vi]
                    if (projectPointXY(vv.x, vv.y, vv.z, scratchMvpM, w, h, scratchProjA)) {
                        unselectedVertPtsScratch.add(Offset(scratchProjA[0], scratchProjA[1]))
                    }
                }
                if (unselectedVertPtsScratch.isNotEmpty()) {
                    drawPoints(
                        points = unselectedVertPtsScratch,
                        pointMode = PointMode.Points,
                        color = contrast55,
                        strokeWidth = 8.4f,
                        cap = StrokeCap.Round
                    )
                    drawPoints(
                        points = unselectedVertPtsScratch,
                        pointMode = PointMode.Points,
                        color = text85,
                        strokeWidth = 5.2f,
                        cap = StrokeCap.Round
                    )
                }
            }
            for (vi in renderState.selectedVertices) {
                if (vi in editable.vertices.indices) {
                    val vv = editable.vertices[vi]
                    if (projectPointXY(vv.x, vv.y, vv.z, scratchMvpM, w, h, scratchProjA)) {
                        val c = Offset(scratchProjA[0], scratchProjA[1])
                        drawCircle(contrast88, radius = 8.2f, center = c)
                        drawCircle(sc.selectionPrimary, radius = 5.8f, center = c)
                        drawCircle(Color.White, radius = 2.4f, center = c)
                    }
                }
            }
            val cData = activeObj.curveData
            if (activeObj.kind == ObjectKind3D.CURVE && cData != null) {
                cData.points.forEachIndexed { idx, cp ->
                    if (projectPointXY(cp.x, cp.y, cp.z, scratchMvpM, w, h, scratchProjA)) {
                        val isActivePt = idx == renderState.selectedCurvePointIndex
                        val center = Offset(scratchProjA[0], scratchProjA[1])
                        drawCircle(
                            color = contrast88,
                            radius = if (isActivePt) 10.5f else 8.0f,
                            center = center
                        )
                        drawCircle(
                            color = if (isActivePt) sc.selectionPrimary else sc.selectionSecondary,
                            radius = if (isActivePt) 8.2f else 5.8f,
                            center = center
                        )
                        if (isActivePt) {
                            drawCircle(Color.White, radius = 2.8f, center = center)
                        }
                    }
                }
            }
        }

        if (showArmatureOverlay) {
            val solvedMap = RigRenderPoseRegistry.solvedPosesByArmatureId

            for (armObj in armatures) {
                val armData = armObj.armatureData ?: continue
                val solved = solvedMap[armObj.id] ?: BoneHierarchySolver.solveArmature(armData, armDataMap, useRestPoseOnly = false)
                val armWorld = BoneHierarchySolver.objectWorldMatrix(armObj, renderState.scene.objects)
                Math3D.multiplyInto(scratchMvpM, scratchVpM, armWorld)
                val flaggedIds = armData.generationReport?.flaggedBoneIds?.toSet() ?: emptySet()
                val anyIsolated = armData.bones.any { it.isIsolated }

                for (bone in armData.bones) {
                    if (!bone.isVisible) continue
                    if (anyIsolated && !bone.isIsolated && bone.id != armData.activeBoneId) continue

                    val headArm = solved.poseHeads[bone.id] ?: Vec3(bone.headX, bone.headY, bone.headZ)
                    val tailArm = solved.poseTails[bone.id] ?: Vec3(bone.tailX, bone.tailY, bone.tailZ)
                    if (!projectPointXY(headArm.x, headArm.y, headArm.z, scratchMvpM, w, h, scratchProjA)) continue
                    if (!projectPointXY(tailArm.x, tailArm.y, tailArm.z, scratchMvpM, w, h, scratchProjB)) continue
                    val pa = Offset(scratchProjA[0], scratchProjA[1])
                    val pb = Offset(scratchProjB[0], scratchProjB[1])

                    val isActive = bone.id == armData.activeBoneId
                    val isSelected = bone.id in armData.selectedBoneIds
                    val isWeightActive = bone.id == renderState.activeWeightBoneId
                    val isFlagged = bone.id in flaggedIds

                    val baseColor = when {
                        isFlagged -> sc.danger
                        isActive || isWeightActive -> sc.selectionPrimary
                        isSelected -> sc.selectionSecondary
                        bone.isControlBone -> controlBoneColor
                        else -> Color(bone.colorArgb)
                    }
                    val strokeW = when {
                        isActive || isWeightActive -> 3.2f
                        isSelected -> 2.6f
                        else -> 1.8f
                    }

                    // Dashed relationship line to parent tail if disconnected
                    if (armData.showRelationshipLines && !bone.connectedToParent && bone.parentId != null) {
                        val parentTail = solved.poseTails[bone.parentId]
                        if (parentTail != null && projectPointXY(parentTail.x, parentTail.y, parentTail.z, scratchMvpM, w, h, scratchProjC)) {
                            drawLine(
                                color = boneRelColor,
                                start = Offset(scratchProjC[0], scratchProjC[1]),
                                end = pa,
                                strokeWidth = 1.4f,
                                pathEffect = dashEffect
                            )
                        }
                    }

                    val dx = pb.x - pa.x
                    val dy = pb.y - pa.y
                    val pxLen = hypot(dx, dy).coerceAtLeast(1f)
                    val nx = -dy / pxLen
                    val ny = dx / pxLen

                    when (armData.displayStyle) {
                        BoneDisplayStyle.OCTAHEDRAL -> {
                            val halfWidth = (pxLen * 0.14f).coerceIn(5f, 18f)
                            val midX = pa.x + dx * 0.22f
                            val midY = pa.y + dy * 0.22f
                            scratchBonePath.rewind()
                            scratchBonePath.moveTo(pa.x, pa.y)
                            scratchBonePath.lineTo(midX + nx * halfWidth, midY + ny * halfWidth)
                            scratchBonePath.lineTo(pb.x, pb.y)
                            scratchBonePath.lineTo(midX - nx * halfWidth, midY - ny * halfWidth)
                            scratchBonePath.close()
                            drawPath(scratchBonePath, color = baseColor.copy(alpha = if (isActive) 0.34f else 0.20f), style = Fill)
                            drawPath(scratchBonePath, color = baseColor, style = Stroke(width = strokeW))
                        }
                        BoneDisplayStyle.STICK -> {
                            drawLine(baseColor, pa, pb, strokeWidth = strokeW * 1.8f, cap = StrokeCap.Round)
                        }
                        BoneDisplayStyle.B_BONE -> {
                            val halfWidth = (pxLen * 0.11f).coerceIn(4f, 13f)
                            val segs = bone.bendySegments.coerceIn(1, 8)
                            scratchBonePath.rewind()
                            scratchBonePath.moveTo(pa.x + nx * halfWidth, pa.y + ny * halfWidth)
                            scratchBonePath.lineTo(pb.x + nx * halfWidth, pb.y + ny * halfWidth)
                            scratchBonePath.lineTo(pb.x - nx * halfWidth, pb.y - ny * halfWidth)
                            scratchBonePath.lineTo(pa.x - nx * halfWidth, pa.y - ny * halfWidth)
                            scratchBonePath.close()
                            drawPath(scratchBonePath, color = baseColor.copy(alpha = 0.18f), style = Fill)
                            drawPath(scratchBonePath, color = baseColor, style = Stroke(width = strokeW))
                            for (s in 1 until segs) {
                                val t = s.toFloat() / segs
                                val cx = pa.x + dx * t
                                val cy = pa.y + dy * t
                                drawLine(
                                    baseColor.copy(alpha = 0.7f),
                                    Offset(cx + nx * halfWidth, cy + ny * halfWidth),
                                    Offset(cx - nx * halfWidth, cy - ny * halfWidth),
                                    1.2f
                                )
                            }
                        }
                        BoneDisplayStyle.ENVELOPE -> {
                            drawLine(baseColor, pa, pb, strokeWidth = strokeW * 1.4f, cap = StrokeCap.Round)
                            val pxEnv = if (projectPointXY(headArm.x + bone.envelopeRadius, headArm.y, headArm.z, scratchMvpM, w, h, scratchProjC)) {
                                hypot(scratchProjC[0] - pa.x, scratchProjC[1] - pa.y).coerceIn(10f, 90f)
                            } else 18f
                            drawCircle(baseColor.copy(alpha = 0.32f), radius = pxEnv, center = pa, style = Stroke(width = 1.4f))
                            drawCircle(baseColor.copy(alpha = 0.32f), radius = pxEnv * 0.85f, center = pb, style = Stroke(width = 1.4f))
                            drawLine(
                                baseColor.copy(alpha = 0.45f),
                                Offset(pa.x + nx * pxEnv, pa.y + ny * pxEnv),
                                Offset(pb.x + nx * pxEnv * 0.85f, pb.y + ny * pxEnv * 0.85f),
                                1.2f
                            )
                            drawLine(
                                baseColor.copy(alpha = 0.45f),
                                Offset(pa.x - nx * pxEnv, pa.y - ny * pxEnv),
                                Offset(pb.x - nx * pxEnv * 0.85f, pb.y - ny * pxEnv * 0.85f),
                                1.2f
                            )
                        }
                        BoneDisplayStyle.WIRE -> {
                            drawLine(baseColor, pa, pb, strokeWidth = strokeW)
                        }
                    }

                    // Head & Tail joint spheres
                    if (isActive || isSelected) {
                        drawCircle(
                            color = contrast85,
                            radius = if (isActive) 7.4f else 5.6f,
                            center = pa
                        )
                    }
                    drawCircle(
                        color = if (isActive) Color.White else baseColor,
                        radius = if (isActive) 5.2f else 3.8f,
                        center = pa
                    )
                    drawCircle(
                        color = baseColor,
                        radius = if (isActive) 4.2f else 3.0f,
                        center = pb
                    )

                    // Control handle shapes for IK targets, poles, and control bones
                    if (armData.showControlHandles && bone.controlShape != ControlShapeType.NONE) {
                        drawControlShapeOverlay(
                            shape = bone.controlShape,
                            centerWorld = solved.controlPositions[bone.id] ?: headArm,
                            size = bone.controlSize.coerceAtLeast(0.05f),
                            mvp = scratchMvpM,
                            w = w,
                            h = h,
                            color = baseColor,
                            scratchPath = scratchBonePath,
                            scratchA = scratchProjC,
                            scratchB = scratchProjD
                        )
                    }

                    // Local Bone XYZ axes
                    if (armData.showBoneAxes || isActive) {
                        val poseMat = solved.poseWorldMatrices[bone.id]
                        if (poseMat != null) {
                            val axScale = (sqrt(
                                (tailArm.x - headArm.x) * (tailArm.x - headArm.x) +
                                    (tailArm.y - headArm.y) * (tailArm.y - headArm.y) +
                                    (tailArm.z - headArm.z) * (tailArm.z - headArm.z)
                            ) * 0.45f).coerceIn(0.08f, 0.38f)
                            if (projectPointXY(headArm.x + poseMat[0] * axScale, headArm.y + poseMat[1] * axScale, headArm.z + poseMat[2] * axScale, scratchMvpM, w, h, scratchProjC)) {
                                drawLine(Color(0xFFEF4444), pa, Offset(scratchProjC[0], scratchProjC[1]), 2f)
                            }
                            if (projectPointXY(headArm.x + poseMat[4] * axScale, headArm.y + poseMat[5] * axScale, headArm.z + poseMat[6] * axScale, scratchMvpM, w, h, scratchProjC)) {
                                drawLine(Color(0xFF22C55E), pa, Offset(scratchProjC[0], scratchProjC[1]), 2f)
                            }
                            if (projectPointXY(headArm.x + poseMat[8] * axScale, headArm.y + poseMat[9] * axScale, headArm.z + poseMat[10] * axScale, scratchMvpM, w, h, scratchProjC)) {
                                drawLine(Color(0xFF3B82F6), pa, Offset(scratchProjC[0], scratchProjC[1]), 2f)
                            }
                        }
                    }

                    // Bone name tag (for active/selected or when showBoneNames & count <= 28)
                    val shouldDrawName = isActive || isWeightActive || (armData.showBoneNames && armData.bones.size <= 28)
                    if (shouldDrawName && pa.x in 12f..(w - 60f) && pa.y in 12f..(h - 18f)) {
                        drawBoneNameLabel(
                            measurer = textMeasurer,
                            text = bone.name,
                            pos = Offset(pa.x + 8f, pa.y - 14f),
                            isHighlighted = isActive || isWeightActive,
                            style = if (isActive || isWeightActive) boneHighlightStyle else boneNormalStyle,
                            sc = sc
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelectionCornerBrackets(
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    armLen: Float,
    contrastColor: Color,
    accentColor: Color,
    contrastWidth: Float,
    accentWidth: Float
) {
    val tl = Offset(x0, y0); val tlH = Offset(x0 + armLen, y0); val tlV = Offset(x0, y0 + armLen)
    val tr = Offset(x1, y0); val trH = Offset(x1 - armLen, y0); val trV = Offset(x1, y0 + armLen)
    val bl = Offset(x0, y1); val blH = Offset(x0 + armLen, y1); val blV = Offset(x0, y1 - armLen)
    val br = Offset(x1, y1); val brH = Offset(x1 - armLen, y1); val brV = Offset(x1, y1 - armLen)

    drawLine(contrastColor, tl, tlH, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, tl, tlV, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, tr, trH, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, tr, trV, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, bl, blH, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, bl, blV, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, br, brH, strokeWidth = contrastWidth, cap = StrokeCap.Round)
    drawLine(contrastColor, br, brV, strokeWidth = contrastWidth, cap = StrokeCap.Round)

    drawLine(accentColor, tl, tlH, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, tl, tlV, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, tr, trH, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, tr, trV, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, bl, blH, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, bl, blV, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, br, brH, strokeWidth = accentWidth, cap = StrokeCap.Round)
    drawLine(accentColor, br, brV, strokeWidth = accentWidth, cap = StrokeCap.Round)
}

private fun estimateLocalHalfExtents(obj: SceneObject3D): Triple<Float, Float, Float> {
    val cm = obj.customMesh
    if (cm != null && cm.vertices.size >= 3) {
        var maxX = 0.25f
        var maxY = 0.25f
        var maxZ = 0.25f
        val vertCount = cm.vertices.size / 3
        val strideFloats = maxOf(1, vertCount / 192) * 3
        var i = 0
        while (i + 2 < cm.vertices.size) {
            maxX = max(maxX, abs(cm.vertices[i]))
            maxY = max(maxY, abs(cm.vertices[i + 1]))
            maxZ = max(maxZ, abs(cm.vertices[i + 2]))
            i += strideFloats
        }
        return Triple(maxX, maxY, maxZ)
    }
    val pp = obj.primitiveParams
    val r = (pp?.radius ?: obj.paramA).coerceAtLeast(0.35f)
    return when (obj.primitiveType) {
        PrimitiveType.CUBE, PrimitiveType.PLANE, PrimitiveType.GRID -> Triple(
            (pp?.width ?: obj.paramA).coerceAtLeast(0.35f) * 0.5f,
            (pp?.height ?: obj.paramA).coerceAtLeast(0.25f) * 0.5f,
            (pp?.depth ?: obj.paramA).coerceAtLeast(0.35f) * 0.5f
        )
        PrimitiveType.CYLINDER, PrimitiveType.CONE, PrimitiveType.CAPSULE, PrimitiveType.PYRAMID, PrimitiveType.TUBE -> Triple(
            r,
            (pp?.height ?: obj.paramA * 2f).coerceAtLeast(0.4f) * 0.5f,
            r
        )
        else -> Triple(r, r, r)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBoneNameLabel(
    measurer: TextMeasurer,
    text: String,
    pos: Offset,
    isHighlighted: Boolean,
    style: TextStyle,
    sc: StudioColors
) {
    val result = measurer.measure(text = text, style = style)
    drawRect(
        color = sc.panelElevated.copy(alpha = if (isHighlighted) 0.90f else 0.72f),
        topLeft = Offset(pos.x - 3f, pos.y - 1f),
        size = Size(result.size.width + 6f, result.size.height + 2f)
    )
    drawText(result, topLeft = pos)
}

private val CTRL_BOX_EDGE_A = intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 0, 1, 2, 3)
private val CTRL_BOX_EDGE_B = intArrayOf(1, 2, 3, 0, 5, 6, 7, 4, 4, 5, 6, 7)

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawControlShapeOverlay(
    shape: ControlShapeType,
    centerWorld: Vec3,
    size: Float,
    mvp: FloatArray,
    w: Float,
    h: Float,
    color: Color,
    scratchPath: Path,
    scratchA: FloatArray,
    scratchB: FloatArray
) {
    val strokeW = 2.2f
    when (shape) {
        ControlShapeType.NONE -> Unit
        ControlShapeType.CIRCLE -> {
            var firstX = 0f; var firstY = 0f; var hasFirst = false
            var prevX = 0f; var prevY = 0f; var hasPrev = false
            for (i in 0 until 12) {
                val a = (i.toFloat() / 12f) * (Math.PI.toFloat() * 2f)
                if (projectPointXY(centerWorld.x + cos(a) * size, centerWorld.y, centerWorld.z + sin(a) * size, mvp, w, h, scratchA)) {
                    if (!hasFirst) {
                        firstX = scratchA[0]; firstY = scratchA[1]; hasFirst = true
                    }
                    if (hasPrev) {
                        drawLine(color, Offset(prevX, prevY), Offset(scratchA[0], scratchA[1]), strokeW)
                    }
                    prevX = scratchA[0]; prevY = scratchA[1]; hasPrev = true
                } else {
                    hasPrev = false
                }
            }
            if (hasFirst && hasPrev) {
                drawLine(color, Offset(prevX, prevY), Offset(firstX, firstY), strokeW)
            }
        }
        ControlShapeType.SPHERE -> {
            if (!projectPointXY(centerWorld.x, centerWorld.y, centerWorld.z, mvp, w, h, scratchA)) return
            if (!projectPointXY(centerWorld.x + size, centerWorld.y, centerWorld.z, mvp, w, h, scratchB)) return
            val r = hypot(scratchB[0] - scratchA[0], scratchB[1] - scratchA[1]).coerceIn(8f, 70f)
            drawCircle(color, radius = r, center = Offset(scratchA[0], scratchA[1]), style = Stroke(width = strokeW))
        }
        ControlShapeType.BOX -> {
            val boxX = FloatArray(8)
            val boxY = FloatArray(8)
            val boxOk = BooleanArray(8)
            for (ci in 0 until 8) {
                val sx = if (ci == 1 || ci == 2 || ci == 5 || ci == 6) size else -size
                val sy = if ((ci and 2) != 0) size else -size
                val sz = if ((ci and 4) != 0) size else -size
                val ok = projectPointXY(
                    centerWorld.x + sx,
                    centerWorld.y + sy,
                    centerWorld.z + sz,
                    mvp,
                    w,
                    h,
                    scratchA
                )
                boxOk[ci] = ok
                if (ok) {
                    boxX[ci] = scratchA[0]
                    boxY[ci] = scratchA[1]
                }
            }
            for (ei in CTRL_BOX_EDGE_A.indices) {
                val ia = CTRL_BOX_EDGE_A[ei]; val ib = CTRL_BOX_EDGE_B[ei]
                if (boxOk[ia] && boxOk[ib]) {
                    drawLine(color, Offset(boxX[ia], boxY[ia]), Offset(boxX[ib], boxY[ib]), strokeW)
                }
            }
        }
        ControlShapeType.DIAMOND -> {
            if (!projectPointXY(centerWorld.x, centerWorld.y + size, centerWorld.z, mvp, w, h, scratchA)) return
            val topX = scratchA[0]; val topY = scratchA[1]
            if (!projectPointXY(centerWorld.x, centerWorld.y - size, centerWorld.z, mvp, w, h, scratchA)) return
            val botX = scratchA[0]; val botY = scratchA[1]
            if (!projectPointXY(centerWorld.x - size, centerWorld.y, centerWorld.z, mvp, w, h, scratchA)) return
            val leftX = scratchA[0]; val leftY = scratchA[1]
            if (!projectPointXY(centerWorld.x + size, centerWorld.y, centerWorld.z, mvp, w, h, scratchA)) return
            val rightX = scratchA[0]; val rightY = scratchA[1]
            scratchPath.rewind()
            scratchPath.moveTo(topX, topY)
            scratchPath.lineTo(rightX, rightY)
            scratchPath.lineTo(botX, botY)
            scratchPath.lineTo(leftX, leftY)
            scratchPath.close()
            drawPath(scratchPath, color = color, style = Stroke(width = strokeW))
        }
        ControlShapeType.ARROW -> {
            if (!projectPointXY(centerWorld.x, centerWorld.y, centerWorld.z, mvp, w, h, scratchA)) return
            if (!projectPointXY(centerWorld.x, centerWorld.y, centerWorld.z + size * 1.6f, mvp, w, h, scratchB)) return
            val tipOff = Offset(scratchB[0], scratchB[1])
            drawLine(color, Offset(scratchA[0], scratchA[1]), tipOff, strokeW)
            if (projectPointXY(centerWorld.x - size * 0.5f, centerWorld.y, centerWorld.z + size, mvp, w, h, scratchA)) {
                drawLine(color, tipOff, Offset(scratchA[0], scratchA[1]), strokeW)
            }
            if (projectPointXY(centerWorld.x + size * 0.5f, centerWorld.y, centerWorld.z + size, mvp, w, h, scratchA)) {
                drawLine(color, tipOff, Offset(scratchA[0], scratchA[1]), strokeW)
            }
        }
        ControlShapeType.AXIS -> {
            if (!projectPointXY(centerWorld.x, centerWorld.y, centerWorld.z, mvp, w, h, scratchA)) return
            val origOff = Offset(scratchA[0], scratchA[1])
            if (projectPointXY(centerWorld.x + size, centerWorld.y, centerWorld.z, mvp, w, h, scratchB)) {
                drawLine(Color(0xFFEF4444), origOff, Offset(scratchB[0], scratchB[1]), strokeW)
            }
            if (projectPointXY(centerWorld.x, centerWorld.y + size, centerWorld.z, mvp, w, h, scratchB)) {
                drawLine(Color(0xFF22C55E), origOff, Offset(scratchB[0], scratchB[1]), strokeW)
            }
            if (projectPointXY(centerWorld.x, centerWorld.y, centerWorld.z + size, mvp, w, h, scratchB)) {
                drawLine(Color(0xFF3B82F6), origOff, Offset(scratchB[0], scratchB[1]), strokeW)
            }
        }
    }
}

internal fun computeDynamicGridStep(cameraDistance: Double): Double {
    val raw = (cameraDistance / 8.0).coerceAtLeast(1.0)
    val pow10 = 10.0.pow(floor(log10(raw)))
    return when {
        raw / pow10 >= 5.0 -> pow10 * 5.0
        raw / pow10 >= 2.0 -> pow10 * 2.0
        else -> pow10
    }
}

@Composable
private fun Fallback3DViewportCanvas(
    renderState: Viewport3DRenderState,
    liveCameraFlow: kotlinx.coroutines.flow.StateFlow<Camera3DState>? = null,
    onTelemetryUpdate: (WorldRenderTelemetry) -> Unit,
    modifier: Modifier = Modifier
) {
    val sc = LocalStudioColors.current
    val primarySelectedId = renderState.primarySelectedObjectId ?: renderState.selectedObjectIds.firstOrNull()
    val engine = remember { LargeWorldEngine() }
    val liveCamState = liveCameraFlow?.collectAsState()
    val isolatedScene = remember(renderState.scene, renderState.isolatedObjectIds) {
        if (renderState.isolatedObjectIds.isNotEmpty()) {
            renderState.scene.copy(objects = renderState.scene.objects.filter { it.id in renderState.isolatedObjectIds })
        } else renderState.scene
    }
    var lastNonce by remember { mutableStateOf(0L) }
    LaunchedEffect(renderState.manualOriginRebaseNonce) {
        if (renderState.manualOriginRebaseNonce != lastNonce) {
            lastNonce = renderState.manualOriginRebaseNonce
            val cam = liveCameraFlow?.value ?: renderState.scene.camera
            engine.manualRebase(Vec3d(cam.targetX, cam.targetY, cam.targetZ))
        }
    }
    val scratchMvp = remember { FloatArray(16) }
    val scratchXY1 = remember { FloatArray(2) }
    val scratchXY2 = remember { FloatArray(2) }
    val objectById = remember(renderState.scene.objects) { renderState.scene.objects.associateBy { it.id } }
    val fallbackLookup: (String) -> SceneObject3D? = remember(objectById) { { tid -> objectById[tid] } }
    var lastTelemetry by remember { mutableStateOf<WorldRenderTelemetry?>(null) }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val liveCam = liveCamState?.value ?: isolatedScene.camera
        val baseScene = if (isolatedScene.camera == liveCam) isolatedScene else isolatedScene.copy(camera = liveCam)
        val bg = Color(baseScene.environment.backgroundArgb)
        drawRect(color = bg)

        val aspect = (w / h.coerceAtLeast(1f)).coerceAtLeast(0.1f)
        val plan = engine.planFrame(
            scene = baseScene,
            selectedIds = renderState.selectedObjectIds,
            aspect = aspect,
            adaptive = renderState.adaptiveConfig,
            primarySelectedId = primarySelectedId
        )
        if (plan.telemetry != lastTelemetry) {
            lastTelemetry = plan.telemetry
            onTelemetryUpdate(plan.telemetry)
        }

        val vp = plan.vpMatrix
        val origin = plan.originState.origin
        val cam = baseScene.camera

        if (renderState.scene.showGrid) {
            val step = computeDynamicGridStep(cam.distance)
            val snapX = floor(cam.targetX / step) * step - origin.x
            val snapZ = floor(cam.targetZ / step) * step - origin.z
            val yPlane = (-origin.y).toFloat()
            val halfSpan = (step * 8.0).toFloat()
            for (i in -8..8) {
                val off = (i * step).toFloat()
                val gx = snapX.toFloat() + off
                val gz = snapZ.toFloat() + off
                val isMajor = i % 5 == 0
                val fade = (1f - abs(i) / 9f).coerceIn(0.15f, 1f)
                val gridColor = if (isMajor) Color(0xFF525252).copy(alpha = 0.7f * fade) else Color(0xFF424242).copy(alpha = 0.4f * fade)
                if (projectPointXY(gx, yPlane, snapZ.toFloat() - halfSpan, vp, w, h, scratchXY1) &&
                    projectPointXY(gx, yPlane, snapZ.toFloat() + halfSpan, vp, w, h, scratchXY2)
                ) {
                    drawLine(gridColor, Offset(scratchXY1[0], scratchXY1[1]), Offset(scratchXY2[0], scratchXY2[1]), if (isMajor) 1.4f else 1f)
                }
                if (projectPointXY(snapX.toFloat() - halfSpan, yPlane, gz, vp, w, h, scratchXY1) &&
                    projectPointXY(snapX.toFloat() + halfSpan, yPlane, gz, vp, w, h, scratchXY2)
                ) {
                    drawLine(gridColor, Offset(scratchXY1[0], scratchXY1[1]), Offset(scratchXY2[0], scratchXY2[1]), if (isMajor) 1.4f else 1f)
                }
            }
        }

        if (renderState.scene.showAxes) {
            val axOrigin = (Vec3d(cam.targetX, 0.0, cam.targetZ) - origin).toVec3()
            val len = (cam.distance * 0.45).coerceIn(3.5, 2000.0).toFloat()
            if (projectPointXY(axOrigin.x - len, axOrigin.y, axOrigin.z, vp, w, h, scratchXY1) &&
                projectPointXY(axOrigin.x + len, axOrigin.y, axOrigin.z, vp, w, h, scratchXY2)
            ) {
                drawLine(Color(0xFFEF4444).copy(alpha = 0.7f), Offset(scratchXY1[0], scratchXY1[1]), Offset(scratchXY2[0], scratchXY2[1]), 2f)
            }
            if (projectPointXY(axOrigin.x, axOrigin.y, axOrigin.z - len, vp, w, h, scratchXY1) &&
                projectPointXY(axOrigin.x, axOrigin.y, axOrigin.z + len, vp, w, h, scratchXY2)
            ) {
                drawLine(Color(0xFF3B82F6).copy(alpha = 0.7f), Offset(scratchXY1[0], scratchXY1[1]), Offset(scratchXY2[0], scratchXY2[1]), 2f)
            }
        }

        for (batch in plan.batches) {
            val mesh = PrimitiveMeshGenerator.generateForObject(batch.prototypeObj, renderState.maxSegmentsCap, batch.lodTier, sceneLookup = fallbackLookup)
            val verts = mesh.vertices
            val wire = mesh.wireIndices
            for (inst in batch.instances) {
                Math3D.multiplyInto(scratchMvp, vp, inst.modelMatrix)
                val isPrimary = inst.isSelected && inst.objectId == primarySelectedId
                val strokeColor = when {
                    isPrimary -> sc.selectionPrimary
                    inst.isSelected -> sc.selectionSecondary
                    else -> Color(0xFFB4B4B4)
                }
                val strokeWidth = when {
                    isPrimary -> 2.8f
                    inst.isSelected -> 2.2f
                    else -> 1.2f
                }
                var i = 0
                while (i + 1 < wire.size) {
                    val ia = (wire[i].toInt() and 0xFFFF) * 3
                    val ib = (wire[i + 1].toInt() and 0xFFFF) * 3
                    if (ia >= 0 && ib >= 0 && ia + 2 < verts.size && ib + 2 < verts.size) {
                        if (projectPointXY(verts[ia], verts[ia + 1], verts[ia + 2], scratchMvp, w, h, scratchXY1) &&
                            projectPointXY(verts[ib], verts[ib + 1], verts[ib + 2], scratchMvp, w, h, scratchXY2)
                        ) {
                            drawLine(strokeColor, Offset(scratchXY1[0], scratchXY1[1]), Offset(scratchXY2[0], scratchXY2[1]), strokeWidth)
                        }
                    }
                    i += 2
                }
            }
        }
    }
}
