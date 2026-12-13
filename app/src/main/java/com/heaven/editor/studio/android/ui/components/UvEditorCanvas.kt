package com.heaven.editor.studio.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.uv.UVDistortionAnalyzer
import com.heaven.editor.studio.android.engine3d.uv.UVSelectionSystem
import com.heaven.editor.studio.android.ui.theme.*
import java.util.Locale
import kotlin.math.*

/**
 * Dedicated interactive touchscreen 2D UV Editor pane.
 *
 * Features:
 * - Pinch-to-zoom & 2-finger pan, Fit / Reset Center controls
 * - Configurable UV grid subdivisions, UDIM tile outlines & labels (1001, 1002...)
 * - Coordinate rulers (0.0..1.0 + pixel ticks for active texture resolution)
 * - Live diagnostic overlays: Wire, Checker, Stretch heatmap, Angle Distortion heatmap,
 *   Overlap highlights (unintended crimson vs intentional mirrored cyan), Texel Density,
 *   Missing UV banner, and Out-of-Bounds highlight
 * - Per-face-corner wireframe, bright seam boundary highlights, pinned UV double-rings,
 *   selected elements highlight, island bounding box & transform gizmo
 * - 1-finger tap select (Vertex / Edge / Face / Island), Box marquee, Lasso polygon,
 *   and live drag Move / Rotate / Scale transforms
 */
@Composable
fun UvEditorPane(
    activeObject: SceneObject3D?,
    uvMap: UvMapData?,
    seamCount: Int,
    selection: UvSelectionState,
    transformTool: UvTransformTool,
    overlayMode: UvOverlayMode,
    layoutMode: UvEditorLayoutMode,
    snapToGrid: Boolean,
    gridSubdivisions: Int,
    snapToPixels: Boolean,
    previewSnapshot: UvPreviewSnapshot?,
    uvRevision: Long,
    onLayoutModeChange: (UvEditorLayoutMode) -> Unit,
    onSelectionModeChange: (UvSelectionMode) -> Unit,
    onTransformToolChange: (UvTransformTool) -> Unit,
    onCycleOverlay: () -> Unit,
    onToggleGridSnap: () -> Unit,
    onTogglePixelSnap: () -> Unit,
    onTapSelect: (u: Float, v: Float, hitRadiusUv: Float, additive: Boolean) -> Unit,
    onBoxSelect: (u0: Float, v0: Float, u1: Float, v1: Float, additive: Boolean) -> Unit,
    onLassoSelect: (poly: List<Pair<Float, Float>>, additive: Boolean) -> Unit,
    onDragTransform: (du: Float, dv: Float, tool: UvTransformTool) -> Unit,
    onDragTransformEnd: () -> Unit,
    onConfirmPreview: () -> Unit,
    onDiscardPreview: () -> Unit,
    modifier: Modifier = Modifier
) {
    var zoom by remember { mutableFloatStateOf(0.82f) }
    var panU by remember { mutableFloatStateOf(0.5f) }
    var panV by remember { mutableFloatStateOf(0.5f) }
    var canvasSize by remember { mutableStateOf(IntSize(400, 400)) }
    var additiveMode by remember { mutableStateOf(false) }

    // Live marquee / lasso state
    var marqueeStart by remember { mutableStateOf<Offset?>(null) }
    var marqueeEnd by remember { mutableStateOf<Offset?>(null) }
    var lassoPoints by remember { mutableStateOf<List<Offset>>(emptyList()) }

    val displayMap = previewSnapshot?.previewUvData?.activeMap ?: uvMap
    val mesh = remember(activeObject?.id, activeObject?.customMesh?.geometryRevision, activeObject?.primitiveType, activeObject?.paramA, activeObject?.paramB) {
        activeObject?.takeIf { it.kind == ObjectKind3D.MESH }?.let { EditableMesh.fromSceneObject(it) }
    }
    val metrics = remember(displayMap?.id, displayMap?.revision, uvRevision, overlayMode, mesh) {
        if (mesh != null && displayMap != null && displayMap.uvVertexCount > 0 &&
            overlayMode != UvOverlayMode.NONE && overlayMode != UvOverlayMode.CHECKER
        ) {
            UVDistortionAnalyzer.analyze(mesh, displayMap)
        } else null
    }

    val selectedVerts = remember(displayMap?.revision, selection) {
        displayMap?.let { UVSelectionSystem.resolveSelectedUvVertices(it, selection) } ?: emptySet()
    }
    val selectedFaces = remember(displayMap?.revision, selection) {
        displayMap?.let { UVSelectionSystem.resolveSelectedFaces(it, selection) } ?: emptySet()
    }

    // UV boundary edges for seam visualization on 2D canvas
    val boundaryEdges = remember(displayMap?.id, displayMap?.revision, uvRevision) {
        val m = displayMap ?: return@remember emptySet<Long>()
        val counts = HashMap<Long, Int>(m.faceUvIndices.size)
        val offsets = m.buildFaceOffsets()
        for (fi in 0 until m.faceCount) {
            val off = offsets[fi]; val cnt = m.faceUvCounts[fi]
            if (cnt < 3) continue
            for (k in 0 until cnt) {
                val a = m.faceUvIndices[off + k]
                val b = m.faceUvIndices[off + (k + 1) % cnt]
                if (a >= 0 && b >= 0) {
                    val ek = UvSelectionState.uvEdgeKey(a, b)
                    counts[ek] = (counts[ek] ?: 0) + 1
                }
            }
        }
        counts.entries.filter { it.value == 1 }.mapTo(HashSet()) { it.key }
    }

    fun fitToView() {
        val m = displayMap
        if (m == null || m.islands.isEmpty()) {
            panU = 0.5f; panV = 0.5f; zoom = 0.82f; return
        }
        val minU = min(0f, m.islands.minOf { it.minU })
        val maxU = max(1f, m.islands.maxOf { it.maxU })
        val minV = min(0f, m.islands.minOf { it.minV })
        val maxV = max(1f, m.islands.maxOf { it.maxV })
        panU = (minU + maxU) * 0.5f
        panV = (minV + maxV) * 0.5f
        val span = max(maxU - minU, maxV - minV).coerceAtLeast(0.1f)
        zoom = (0.82f / span).coerceIn(0.2f, 12f)
    }

    fun unitPx(size: IntSize): Float = min(size.width, size.height).coerceAtLeast(100) * zoom
    fun screenToUv(pt: Offset, size: IntSize): Pair<Float, Float> {
        val px = unitPx(size)
        val u = panU + (pt.x - size.width * 0.5f) / px
        val v = panV - (pt.y - size.height * 0.5f) / px
        return u to v
    }

    val sc = LocalStudioColors.current
    Column(
        modifier = modifier
            .background(sc.viewportBg)
            .border(1.dp, sc.hairlineBorder)
            .testTag("uv_editor_pane")
    ) {
        // Compact UV mini-toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(sc.panelBg)
                .border(0.5.dp, sc.hairlineBorder)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = displayMap?.name ?: "UV Editor",
                color = sc.textPrimary,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(end = 4.dp)
            )
            // Layout switcher
            UvMiniChip(
                label = when (layoutMode) {
                    UvEditorLayoutMode.SPLIT -> "Split"
                    UvEditorLayoutMode.UV_ONLY -> "Full UV"
                    UvEditorLayoutMode.VIEWPORT_ONLY -> "3D"
                },
                active = layoutMode == UvEditorLayoutMode.UV_ONLY,
                tag = "uv_layout_toggle_btn"
            ) {
                val next = if (layoutMode == UvEditorLayoutMode.SPLIT) UvEditorLayoutMode.UV_ONLY else UvEditorLayoutMode.SPLIT
                onLayoutModeChange(next)
            }
            UvMiniChip(
                label = "3D Only",
                active = layoutMode == UvEditorLayoutMode.VIEWPORT_ONLY,
                tag = "uv_layout_viewport_only_btn"
            ) {
                onLayoutModeChange(UvEditorLayoutMode.VIEWPORT_ONLY)
            }
            Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))
            // Selection Mode: V / E / F / Isl
            listOf(
                UvSelectionMode.VERTEX to "V",
                UvSelectionMode.EDGE to "E",
                UvSelectionMode.FACE to "F",
                UvSelectionMode.ISLAND to "Isl"
            ).forEach { (m, short) ->
                UvMiniChip(
                    label = short,
                    active = selection.mode == m,
                    tag = "uv_sel_mode_${m.name.lowercase()}"
                ) { onSelectionModeChange(m) }
            }
            UvMiniChip(
                label = "+Multi",
                active = additiveMode,
                tag = "uv_additive_sel_btn"
            ) { additiveMode = !additiveMode }
            Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))
            // Transform / marquee tool chips
            listOf(
                UvTransformTool.SELECT to "Tap",
                UvTransformTool.BOX_SELECT to "Box",
                UvTransformTool.LASSO_SELECT to "Lasso",
                UvTransformTool.MOVE to "Move",
                UvTransformTool.ROTATE to "Rot",
                UvTransformTool.SCALE to "Scale"
            ).forEach { (t, lbl) ->
                UvMiniChip(
                    label = lbl,
                    active = transformTool == t,
                    tag = "uv_tool_${t.name.lowercase()}"
                ) { onTransformToolChange(t) }
            }
            Box(Modifier.width(1.dp).height(18.dp).background(sc.hairlineBorder))
            UvMiniChip(
                label = "Map:${overlayMode.label}",
                active = overlayMode != UvOverlayMode.NONE,
                tag = "uv_overlay_cycle_btn"
            ) { onCycleOverlay() }
            UvMiniChip(label = "Grid", active = snapToGrid, tag = "uv_snap_grid_btn") { onToggleGridSnap() }
            UvMiniChip(label = "Px", active = snapToPixels, tag = "uv_snap_px_btn") { onTogglePixelSnap() }
            UvMiniChip(label = "Fit", active = false, tag = "uv_fit_view_btn") { fitToView() }
        }

        // Preview-before-Apply banner when active
        if (previewSnapshot != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(sc.info.copy(alpha = 0.16f))
                    .border(0.5.dp, sc.info)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Preview: ${previewSnapshot.label} · ${previewSnapshot.islandCount} isl · ${String.format(Locale.US, "%.1f", previewSnapshot.coveragePercent)}% cov",
                    color = sc.textPrimary,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    UvMiniChip("Discard", active = false, tag = "uv_preview_discard_btn") { onDiscardPreview() }
                    UvMiniChip("Apply", active = true, accent = sc.success, tag = "uv_preview_apply_btn") { onConfirmPreview() }
                }
            }
        }

        // Main interactive 2D Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
                .onSizeChanged { canvasSize = it }
                .pointerInput(transformTool, selection.mode, additiveMode, displayMap?.id) {
                    detectTapGestures { offset ->
                        val (u, v) = screenToUv(offset, canvasSize)
                        val px = unitPx(canvasSize)
                        val hitR = (26f / px).coerceIn(0.012f, 0.14f)
                        onTapSelect(u, v, hitR, additiveMode)
                    }
                }
                .pointerInput(transformTool, selection.mode, additiveMode, displayMap?.id) {
                    detectTransformGestures { centroid, pan, gestureZoom, _ ->
                        if (abs(gestureZoom - 1f) > 0.002f) {
                            val prevPx = unitPx(canvasSize)
                            val beforeU = panU + (centroid.x - canvasSize.width * 0.5f) / prevPx
                            val beforeV = panV - (centroid.y - canvasSize.height * 0.5f) / prevPx
                            zoom = (zoom * gestureZoom).coerceIn(0.15f, 24f)
                            val nextPx = unitPx(canvasSize)
                            panU = beforeU - (centroid.x - canvasSize.width * 0.5f) / nextPx
                            panV = beforeV + (centroid.y - canvasSize.height * 0.5f) / nextPx
                        }
                        if (transformTool == UvTransformTool.SELECT || abs(gestureZoom - 1f) > 0.004f) {
                            val px = unitPx(canvasSize)
                            panU -= pan.x / px
                            panV += pan.y / px
                        }
                    }
                }
                .pointerInput(transformTool, selection.mode, additiveMode, displayMap?.id) {
                    if (transformTool == UvTransformTool.SELECT) return@pointerInput
                    detectDragGestures(
                        onDragStart = { start ->
                            when (transformTool) {
                                UvTransformTool.BOX_SELECT -> {
                                    marqueeStart = start; marqueeEnd = start
                                }
                                UvTransformTool.LASSO_SELECT -> {
                                    lassoPoints = listOf(start)
                                }
                                else -> {}
                            }
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            when (transformTool) {
                                UvTransformTool.BOX_SELECT -> marqueeEnd = change.position
                                UvTransformTool.LASSO_SELECT -> {
                                    val last = lassoPoints.lastOrNull()
                                    if (last == null || hypot(change.position.x - last.x, change.position.y - last.y) > 8f) {
                                        lassoPoints = lassoPoints + change.position
                                    }
                                }
                                UvTransformTool.MOVE, UvTransformTool.ROTATE, UvTransformTool.SCALE -> {
                                    val px = unitPx(canvasSize).coerceAtLeast(24f)
                                    val du = dragAmount.x / px
                                    val dv = -dragAmount.y / px
                                    onDragTransform(du, dv, transformTool)
                                }
                                else -> {}
                            }
                        },
                        onDragEnd = {
                            when (transformTool) {
                                UvTransformTool.BOX_SELECT -> {
                                    val a = marqueeStart; val b = marqueeEnd
                                    if (a != null && b != null) {
                                        val (u0, v0) = screenToUv(a, canvasSize)
                                        val (u1, v1) = screenToUv(b, canvasSize)
                                        onBoxSelect(u0, v0, u1, v1, additiveMode)
                                    }
                                    marqueeStart = null; marqueeEnd = null
                                }
                                UvTransformTool.LASSO_SELECT -> {
                                    if (lassoPoints.size >= 3) {
                                        onLassoSelect(lassoPoints.map { screenToUv(it, canvasSize) }, additiveMode)
                                    }
                                    lassoPoints = emptyList()
                                }
                                UvTransformTool.MOVE, UvTransformTool.ROTATE, UvTransformTool.SCALE -> onDragTransformEnd()
                                else -> {}
                            }
                        },
                        onDragCancel = {
                            marqueeStart = null; marqueeEnd = null; lassoPoints = emptyList()
                        }
                    )
                }
                .testTag("uv_editor_canvas")
        ) {
            val canvasBg = if (sc.isDark) Color(0xFF111114) else sc.viewportBg
            val unitTileBg = if (sc.isDark) Color(0xFF1A1B20) else sc.panelBg
            val majorGridCol = if (sc.isDark) Color(0x44FFFFFF) else Color(0x33000000)
            val minorGridCol = if (sc.isDark) Color(0x1CFFFFFF) else Color(0x14000000)
            val wireIdleCol = if (sc.isDark) Color(0xB8E2E8F0) else Color(0xB8334155)
            val vertIdleCol = if (sc.isDark) Color(0xCCFFFFFF) else Color(0xCC1E293B)
            val selPrimary = sc.selectionPrimary
            val selSecondary = sc.selectionSecondary
            val dangerCol = sc.danger
            val udimPrimaryCol = sc.textSecondary
            val udimSecondaryCol = sc.hairlineBorder
            val rulerPaint = remember(sc.isDark) {
                android.graphics.Paint().apply {
                    color = if (sc.isDark) android.graphics.Color.argb(145, 190, 196, 208) else android.graphics.Color.argb(175, 55, 65, 81)
                    textSize = 20f
                    isAntiAlias = true
                }
            }
            val tickPaint = remember(sc.isDark) {
                android.graphics.Paint().apply {
                    color = if (sc.isDark) android.graphics.Color.argb(175, 180, 186, 198) else android.graphics.Color.argb(190, 55, 65, 81)
                    textSize = 18f
                    isAntiAlias = true
                }
            }
            val checkerTextPaint = remember {
                android.graphics.Paint().apply {
                    isAntiAlias = true
                    textAlign = android.graphics.Paint.Align.CENTER
                }
            }
            val facePathScratch = remember { Path() }
            val lassoPathScratch = remember { Path() }
            val idleVertPtsScratch = remember { ArrayList<Offset>(256) }
            val axisX70 = remember { AxisXColor.copy(alpha = 0.7f) }
            val axisY70 = remember { AxisYColor.copy(alpha = 0.7f) }
            val danger35 = remember(sc) { dangerCol.copy(alpha = 0.35f) }
            val selPrimary85 = remember(sc) { selPrimary.copy(alpha = 0.85f) }
            val selSecondary16 = remember(sc) { selSecondary.copy(alpha = 0.16f) }
            val selectionDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(8f, 6f)) }
            val drawnEdgesScratch = remember { HashSet<Long>(256) }
            val pinnedSet = remember(displayMap?.revision, displayMap?.pinnedUvVertices) {
                displayMap?.pinnedUvVertices?.toHashSet() ?: emptySet()
            }
            val faceOffsetsCached = remember(displayMap?.id, displayMap?.revision, uvRevision) {
                displayMap?.buildFaceOffsets()
            }
            val tilesToDraw = remember(displayMap?.id, displayMap?.revision, uvRevision) {
                val usedTiles = displayMap?.islands?.map { it.udimTile }?.distinct().orEmpty().ifEmpty { listOf(1001) }
                (usedTiles + 1001).distinct()
            }
            Canvas(modifier = Modifier.fillMaxSize()) {
                val px = min(size.width, size.height).coerceAtLeast(100f) * zoom
                fun uvToX(u: Float) = size.width * 0.5f + (u - panU) * px
                fun uvToY(v: Float) = size.height * 0.5f - (v - panV) * px

                // 1. Editor background
                drawRect(canvasBg)

                // 2. Unit [0,1]^2 tile background & optional checker pattern
                val x0 = uvToX(0f); val y0 = uvToY(1f)
                val x1 = uvToX(1f); val y1 = uvToY(0f)
                drawRect(unitTileBg, topLeft = Offset(x0, y0), size = Size(x1 - x0, y1 - y0))

                if (overlayMode == UvOverlayMode.CHECKER) {
                    drawDiagnosticChecker(x0, y0, x1 - x0, y1 - y0, tiles = 8, textPaint = checkerTextPaint)
                }

                // 3. Visible UDIM tile outlines (1001, 1002, ...)
                for (udim in tilesToDraw) {
                    val uOff = (udim - 1001) % 10
                    val vOff = (udim - 1001) / 10
                    val tx0 = uvToX(uOff.toFloat()); val ty0 = uvToY((vOff + 1).toFloat())
                    val tw = px; val th = px
                    drawRect(
                        color = if (udim == 1001) udimPrimaryCol else udimSecondaryCol,
                        topLeft = Offset(tx0, ty0),
                        size = Size(tw, th),
                        style = Stroke(width = if (udim == 1001) 1.8f else 1.1f)
                    )
                    drawContext.canvas.nativeCanvas.drawText("$udim", tx0 + 6f, ty0 + 22f, rulerPaint)
                }

                // 4. Grid subdivisions inside primary [0,1]^2 square
                val subs = gridSubdivisions.coerceIn(4, 32)
                for (i in 1 until subs) {
                    val t = i.toFloat() / subs
                    val isMajor = i % max(1, subs / 4) == 0
                    val col = if (isMajor) majorGridCol else minorGridCol
                    val gx = uvToX(t); val gy = uvToY(t)
                    drawLine(col, Offset(gx, y0), Offset(gx, y1), strokeWidth = if (isMajor) 1.1f else 0.7f)
                    drawLine(col, Offset(x0, gy), Offset(x1, gy), strokeWidth = if (isMajor) 1.1f else 0.7f)
                }

                // 5. Coordinate Axes (U = X red, V = Y green)
                drawLine(axisX70, Offset(0f, uvToY(0f)), Offset(size.width, uvToY(0f)), strokeWidth = 1.6f)
                drawLine(axisY70, Offset(uvToX(0f), 0f), Offset(uvToX(0f), size.height), strokeWidth = 1.6f)

                // 6. UV Faces (with diagnostic heatmap / selection tint)
                val map = displayMap
                val offsets = faceOffsetsCached
                if (map != null && offsets != null && map.isVisible && map.uvVertexCount > 0) {
                    val avgTd = metrics?.averageTexelDensity?.coerceAtLeast(1f) ?: 1f

                    for (fi in 0 until map.faceCount) {
                        val off = offsets[fi]; val cnt = map.faceUvCounts[fi]
                        if (cnt < 3) continue
                        var valid = true
                        facePathScratch.reset()
                        for (k in 0 until cnt) {
                            val ui = map.faceUvIndices[off + k]
                            if (ui !in 0 until map.uvVertexCount) { valid = false; break }
                            val u = map.uvCoords[ui * 2]; val v = map.uvCoords[ui * 2 + 1]
                            if (!u.isFinite() || !v.isFinite()) { valid = false; break }
                            val sx = uvToX(u); val sy = uvToY(v)
                            if (k == 0) facePathScratch.moveTo(sx, sy) else facePathScratch.lineTo(sx, sy)
                        }
                        if (!valid) continue
                        facePathScratch.close()

                        val isSel = fi in selectedFaces
                        val fillColor = computeFaceFillColor(fi, isSel, selPrimary, overlayMode, metrics, avgTd)
                        drawPath(facePathScratch, color = fillColor)
                    }

                    // 7. Wireframe edges + seam boundaries + selected UV edges
                    drawnEdgesScratch.clear()
                    for (fi in 0 until map.faceCount) {
                        val off = offsets[fi]; val cnt = map.faceUvCounts[fi]
                        if (cnt < 3) continue
                        for (k in 0 until cnt) {
                            val a = map.faceUvIndices[off + k]
                            val b = map.faceUvIndices[off + (k + 1) % cnt]
                            if (a !in 0 until map.uvVertexCount || b !in 0 until map.uvVertexCount) continue
                            val ek = UvSelectionState.uvEdgeKey(a, b)
                            if (!drawnEdgesScratch.add(ek)) continue
                            val p1 = Offset(uvToX(map.uvCoords[a * 2]), uvToY(map.uvCoords[a * 2 + 1]))
                            val p2 = Offset(uvToX(map.uvCoords[b * 2]), uvToY(map.uvCoords[b * 2 + 1]))
                            val isEdgeSel = ek in selection.selectedUvEdges || (a in selectedVerts && b in selectedVerts)
                            val isSeamBnd = ek in boundaryEdges
                            val col = when {
                                isEdgeSel -> selPrimary
                                isSeamBnd -> dangerCol
                                else -> wireIdleCol
                            }
                            drawLine(col, p1, p2, strokeWidth = when {
                                isEdgeSel -> 2.6f
                                isSeamBnd -> 1.8f
                                else -> 1.0f
                            })
                        }
                    }

                    // 8. Vertices & Pinned UV rings (drawn clearly when vertex count reasonable or in vertex mode)
                    val showAllVerts = selection.mode == UvSelectionMode.VERTEX || map.uvVertexCount <= 600
                    idleVertPtsScratch.clear()
                    for (ui in 0 until map.uvVertexCount) {
                        val isPin = ui in pinnedSet
                        val isSel = ui in selectedVerts
                        if (!showAllVerts && !isPin && !isSel) continue
                        val sx = uvToX(map.uvCoords[ui * 2])
                        val sy = uvToY(map.uvCoords[ui * 2 + 1])
                        if (isPin) {
                            val pt = Offset(sx, sy)
                            drawCircle(dangerCol, radius = 6.5f, center = pt, style = Stroke(2f))
                            drawCircle(danger35, radius = 2.8f, center = pt)
                        } else if (isSel) {
                            drawCircle(selPrimary, radius = 4.6f, center = Offset(sx, sy))
                        } else {
                            idleVertPtsScratch.add(Offset(sx, sy))
                        }
                    }
                    if (idleVertPtsScratch.isNotEmpty()) {
                        drawPoints(
                            points = idleVertPtsScratch,
                            pointMode = PointMode.Points,
                            color = vertIdleCol,
                            strokeWidth = 4.4f,
                            cap = StrokeCap.Round
                        )
                    }

                    // 9. Selection bounding box & transform gizmo handle
                    if (selectedVerts.isNotEmpty()) {
                        var sMinU = Float.POSITIVE_INFINITY; var sMaxU = Float.NEGATIVE_INFINITY
                        var sMinV = Float.POSITIVE_INFINITY; var sMaxV = Float.NEGATIVE_INFINITY
                        for (ui in selectedVerts) {
                            val u = map.uvCoords[ui * 2]; val v = map.uvCoords[ui * 2 + 1]
                            if (u.isFinite() && v.isFinite()) {
                                if (u < sMinU) sMinU = u; if (u > sMaxU) sMaxU = u
                                if (v < sMinV) sMinV = v; if (v > sMaxV) sMaxV = v
                            }
                        }
                        if (sMinU.isFinite()) {
                            val bx0 = uvToX(sMinU); val by0 = uvToY(sMaxV)
                            val bx1 = uvToX(sMaxU); val by1 = uvToY(sMinV)
                            drawRect(
                                color = selPrimary85,
                                topLeft = Offset(bx0 - 4f, by0 - 4f),
                                size = Size((bx1 - bx0) + 8f, (by1 - by0) + 8f),
                                style = Stroke(1.5f, pathEffect = selectionDashEffect)
                            )
                            val cx = (bx0 + bx1) * 0.5f; val cy = (by0 + by1) * 0.5f
                            drawLine(AxisXColor, Offset(cx, cy), Offset(cx + 28f, cy), 2.5f)
                            drawLine(AxisYColor, Offset(cx, cy), Offset(cx, cy - 28f), 2.5f)
                            drawCircle(selPrimary, radius = 4.5f, center = Offset(cx, cy))
                        }
                    }
                }

                // 10. Active Box Select marquee / Lasso path
                val ms = marqueeStart; val me = marqueeEnd
                if (ms != null && me != null) {
                    val left = min(ms.x, me.x); val top = min(ms.y, me.y)
                    val w = abs(me.x - ms.x); val h = abs(me.y - ms.y)
                    drawRect(selSecondary16, topLeft = Offset(left, top), size = Size(w, h))
                    drawRect(selSecondary, topLeft = Offset(left, top), size = Size(w, h), style = Stroke(1.6f))
                }
                if (lassoPoints.size >= 2) {
                    lassoPathScratch.reset()
                    lassoPathScratch.moveTo(lassoPoints.first().x, lassoPoints.first().y)
                    for (i in 1 until lassoPoints.size) lassoPathScratch.lineTo(lassoPoints[i].x, lassoPoints[i].y)
                    drawPath(lassoPathScratch, color = selSecondary, style = Stroke(1.8f))
                }

                // 11. Subtle coordinate rulers (0.0, 0.5, 1.0 & pixel resolution)
                val texW = displayMap?.textureWidth ?: 1024
                for (i in UV_RULER_TICKS.indices) {
                    val t = UV_RULER_TICKS[i]
                    val sx = uvToX(t)
                    val sy = uvToY(t)
                    if (sx in 18f..(size.width - 24f)) {
                        drawContext.canvas.nativeCanvas.drawText(UV_RULER_LABELS[i], sx - 12f, size.height - 6f, tickPaint)
                    }
                    if (sy in 22f..(size.height - 18f)) {
                        drawContext.canvas.nativeCanvas.drawText("${(t * texW).toInt()}", 4f, sy + 5f, tickPaint)
                    }
                }
            }

            // Bottom-left compact stats HUD
            val map = displayMap
            val statsText = if (map == null) {
                "Select a 3D mesh to edit UVs"
            } else {
                val pinTxt = if (map.pinnedUvVertices.isNotEmpty()) " · ${map.pinnedUvVertices.size} pin" else ""
                val covTxt = metrics?.let { " · ${String.format(Locale.US, "%.1f", it.uvCoveragePercent)}% cov" }.orEmpty()
                val missCount = metrics?.perFaceMissing?.count { it } ?: 0
                val missTxt = if (missCount > 0) " · $missCount missing!" else ""
                "${map.islands.size} isl · ${map.uvVertexCount} uvv · $seamCount seams · ${map.textureWidth}px$pinTxt$covTxt$missTxt"
            }
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(sc.panelElevated.copy(alpha = 0.88f))
                    .border(0.5.dp, sc.hairlineBorder, CircleShape)
                    .padding(horizontal = 10.dp, vertical = 3.dp)
            ) {
                Text(
                    text = statsText,
                    color = sc.textSecondary,
                    style = StudioMonoTextStyle
                )
            }
        }
    }
}

private val UV_RULER_TICKS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
private val UV_RULER_LABELS = arrayOf("0.00", "0.25", "0.50", "0.75", "1.00")
private val CHECKER_PALETTE_DARK = arrayOf(
    Color(0x8C2B303A), Color(0x8C3A4454), Color(0x8C2F3E46), Color(0x8C3D344B)
)
private val CHECKER_PALETTE_LIGHT = arrayOf(
    Color(0x3DDCE1E9), Color(0x3DC5D1E0), Color(0x3DCDE0DA), Color(0x3DDCD3E8)
)

private fun DrawScope.drawDiagnosticChecker(
    x0: Float,
    y0: Float,
    w: Float,
    h: Float,
    tiles: Int,
    textPaint: android.graphics.Paint
) {
    val cw = w / tiles; val ch = h / tiles
    textPaint.textSize = (min(cw, ch) * 0.34f).coerceIn(10f, 26f)
    for (r in 0 until tiles) {
        for (c in 0 until tiles) {
            val isLight = (r + c) % 2 == 0
            val pIdx = ((r / 2) + (c / 2)) % 4
            val col = if (isLight) CHECKER_PALETTE_LIGHT[pIdx] else CHECKER_PALETTE_DARK[pIdx]
            val tx = x0 + c * cw; val ty = y0 + r * ch
            drawRect(col, topLeft = Offset(tx, ty), size = Size(cw, ch))
            if (cw >= 24f && ch >= 24f) {
                textPaint.color = if (isLight) android.graphics.Color.argb(120, 240, 244, 248) else android.graphics.Color.argb(90, 175, 185, 198)
                val label = "${'A' + r}${c + 1}"
                drawContext.canvas.nativeCanvas.drawText(label, tx + cw * 0.5f, ty + ch * 0.58f, textPaint)
            }
        }
    }
}

private fun computeFaceFillColor(
    fi: Int,
    isSel: Boolean,
    selPrimary: Color,
    mode: UvOverlayMode,
    metrics: UvDistortionMetrics?,
    avgTd: Float
): Color {
    if (isSel) return selPrimary.copy(alpha = 0.34f)
    if (metrics == null) {
        return if (mode == UvOverlayMode.CHECKER) Color(0x18FFFFFF) else Color(0x2294A3B8)
    }
    return when (mode) {
        UvOverlayMode.STRETCH -> {
            val s = metrics.perFaceStretch.getOrElse(fi) { 1f }
            val t = ((s - 1f) / 1.5f).coerceIn(0f, 1f)
            heatmapColor(t, 0.52f)
        }
        UvOverlayMode.DISTORTION -> {
            val a = metrics.perFaceAngleDistortion.getOrElse(fi) { 0f }
            val t = (a / 0.45f).coerceIn(0f, 1f)
            heatmapColor(t, 0.52f)
        }
        UvOverlayMode.OVERLAP -> when {
            fi in metrics.overlappingFaces -> Color(0x88FF1744)
            fi in metrics.intentionalOverlapFaces -> Color(0x6606B6D4)
            else -> Color(0x2094A3B8)
        }
        UvOverlayMode.TEXEL_DENSITY -> {
            val td = metrics.perFaceTexelDensity.getOrElse(fi) { avgTd }
            val ratio = (td / avgTd.coerceAtLeast(1f)).coerceIn(0.25f, 2.5f)
            val t = ((ratio - 0.5f) / 1.5f).coerceIn(0f, 1f)
            heatmapColor(t, 0.48f)
        }
        UvOverlayMode.OUT_OF_BOUNDS -> {
            if (metrics.perFaceOutOfBounds.getOrElse(fi) { false }) Color(0x88F59E0B) else Color(0x2094A3B8)
        }
        UvOverlayMode.MISSING -> {
            if (metrics.perFaceDegenerate.getOrElse(fi) { false }) Color(0x88EF4444) else Color(0x2222C55E)
        }
        else -> Color(0x2294A3B8)
    }
}

private fun heatmapColor(t: Float, alpha: Float): Color {
    val c = t.coerceIn(0f, 1f)
    return when {
        c < 0.33f -> {
            val k = c / 0.33f
            Color(red = 0.12f, green = 0.35f + 0.55f * k, blue = 0.92f - 0.32f * k, alpha = alpha)
        }
        c < 0.66f -> {
            val k = (c - 0.33f) / 0.33f
            Color(red = 0.12f + 0.85f * k, green = 0.9f, blue = 0.6f * (1f - k), alpha = alpha)
        }
        else -> {
            val k = (c - 0.66f) / 0.34f
            Color(red = 0.97f, green = 0.9f - 0.72f * k, blue = 0.1f, alpha = alpha)
        }
    }
}

@Composable
private fun UvMiniChip(
    label: String,
    active: Boolean,
    tag: String,
    accent: Color = LocalStudioColors.current.activeFill,
    onClick: () -> Unit
) {
    val sc = LocalStudioColors.current
    val bg = if (active) accent.copy(alpha = 0.22f) else sc.buttonIdleFill
    val stroke = if (active) accent else sc.buttonIdleBorder
    val txt = if (active) sc.textPrimary else sc.textSecondary
    Box(
        modifier = Modifier
            .height(26.dp)
            .clip(CircleShape)
            .background(bg)
            .border(0.8.dp, stroke, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = txt,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal),
            maxLines = 1
        )
    }
}
