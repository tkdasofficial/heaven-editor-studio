package com.heaven.editor.studio.android.engine3d.textures

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.Vec3
import com.heaven.editor.studio.android.engine3d.Vec3d
import com.heaven.editor.studio.android.engine3d.rigging.DeformationEngine
import com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DPhase2Controller
import kotlin.math.*

/**
 * Phase 5: 3D Surface Texture Painting & 2D Brush Painting Engine.
 * Supports all 13 PaintBrushTools, raycasted barycentric UV hit detection on static and posed rigged meshes,
 * seam-aware UV bleed across shared 3D seam edges, stroke smoothing, symmetry X/Y/Z,
 * UV-island isolation, face/material masking, and dirty-region undo patch generation.
 */
object TexturePaintingEngine {

    data class SurfaceHitUv(
        val faceIndex: Int,
        val u: Float,
        val v: Float,
        val localPoint: Vec3,
        val islandId: String?,
        val distance: Float
    )

    data class PaintOutcome(
        val updatedTexture: TextureAsset,
        val patch: TexturePaintUndoStack.TilePatch?,
        val hitUvU: Float,
        val hitUvV: Float,
        val hitFaceIndex: Int
    )

    /**
     * Raycasts a viewport pointer position against the object (including active posed rig deformation),
     * resolves exact barycentric UV from the active UvMapData, and paints the target TextureAsset.
     */
    fun paintOnMeshSurface(
        obj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        texture: TextureAsset,
        cam: Camera3DState,
        origin: Vec3d,
        maxRenderDist: Double,
        pointerX: Float,
        pointerY: Float,
        prevPointerX: Float?,
        prevPointerY: Float?,
        viewW: Float,
        viewH: Float,
        settings: TexturePaintSettings,
        selectedFaces: Set<Int> = emptySet(),
        selectedIslandIds: Set<String> = emptySet(),
        stampTex: TextureAsset? = null
    ): PaintOutcome? {
        if (obj.kind != ObjectKind3D.MESH) return null
        val mesh = resolvePosedOrStaticEditableMesh(obj)
        if (mesh.faces.isEmpty()) return null
        val uvData = UVMappingEngine.ensureUvData(mesh, obj.uvData)
        val uvMap = uvData.activeMap ?: return null

        val mats = Workspace3DPhase2Controller.buildViewportMatrices(cam, origin, maxRenderDist, viewW, viewH)
        val modelRel = Workspace3DPhase2Controller.buildModelRelMatrix(obj, allObjects, origin)
        val invModel = Workspace3DPhase2Controller.invert4x4(modelRel) ?: return null

        val (rayOrigRel, rayDirRel) = Workspace3DPhase2Controller.screenRayRel(
            mats, pointerX, pointerY, viewW, viewH
        )
        val rayOrigLocal = Workspace3DPhase2Controller.transformPoint(invModel, rayOrigRel)
        val rayDirLocal = Workspace3DPhase2Controller.transformDirection(invModel, rayDirRel).normalized()

        val primaryHit = raycastMeshForUv(mesh, uvMap, rayOrigLocal, rayDirLocal) ?: return null

        // Enforce face selection / material slot / UV island isolation masks
        if (settings.maskToSelectedFaces && selectedFaces.isNotEmpty() && primaryHit.faceIndex !in selectedFaces) {
            return null
        }
        if (settings.isolateActiveUvIsland && selectedIslandIds.isNotEmpty() &&
            primaryHit.islandId != null && primaryHit.islandId !in selectedIslandIds
        ) {
            return null
        }

        // Resolve previous hit for smooth interpolated dab strokes
        var prevU = primaryHit.u
        var prevV = primaryHit.v
        if (prevPointerX != null && prevPointerY != null) {
            val (pOrigR, pDirR) = Workspace3DPhase2Controller.screenRayRel(
                mats, prevPointerX, prevPointerY, viewW, viewH
            )
            val pOrigL = Workspace3DPhase2Controller.transformPoint(invModel, pOrigR)
            val pDirL = Workspace3DPhase2Controller.transformDirection(invModel, pDirR).normalized()
            val prevHit = raycastMeshForUv(mesh, uvMap, pOrigL, pDirL)
            if (prevHit != null && prevHit.faceIndex == primaryHit.faceIndex) {
                prevU = prevHit.u
                prevV = prevHit.v
            } else if (prevHit != null) {
                // Only interpolate directly in UV if both hits belong to the same continuous UV island
                if (prevHit.islandId != null && prevHit.islandId == primaryHit.islandId &&
                    hypot(prevHit.u - primaryHit.u, prevHit.v - primaryHit.v) < 0.22f
                ) {
                    prevU = prevHit.u
                    prevV = prevHit.v
                }
            }
        }

        // Gather all UV stroke points: primary + symmetry reflections + cross-seam mirror points
        val uvTargets = ArrayList<Pair<Pair<Float, Float>, Pair<Float, Float>>>(4)
        uvTargets.add((prevU to prevV) to (primaryHit.u to primaryHit.v))

        if (settings.symmetryX || settings.symmetryY || settings.symmetryZ) {
            val symAxes = listOfNotNull(
                if (settings.symmetryX) Vec3(-1f, 1f, 1f) else null,
                if (settings.symmetryY) Vec3(1f, -1f, 1f) else null,
                if (settings.symmetryZ) Vec3(1f, 1f, -1f) else null
            )
            for (mul in symAxes) {
                val symPt = Vec3(primaryHit.localPoint.x * mul.x, primaryHit.localPoint.y * mul.y, primaryHit.localPoint.z * mul.z)
                val symHit = findClosestSurfaceUv(mesh, uvMap, symPt)
                if (symHit != null) {
                    uvTargets.add((symHit.u to symHit.v) to (symHit.u to symHit.v))
                }
            }
        }

        // Seam-aware UV bleed: if primaryHit is close to an island boundary/seam edge, project dab onto matching seam partner UVs
        if (settings.seamBleedPx > 0 && uvData.seamEdges.isNotEmpty()) {
            collectSeamBleedUvTargets(mesh, uvMap, uvData, primaryHit, settings.sizePx / texture.width.toFloat())
                .forEach { (su, sv) ->
                    uvTargets.add((su to sv) to (su to sv))
                }
        }

        return applyUvStrokes(
            texture = texture,
            uvTargets = uvTargets,
            settings = settings,
            uvMap = uvMap,
            isolatedIslandIds = if (settings.isolateActiveUvIsland) setOfNotNull(primaryHit.islandId) else emptySet(),
            stampTex = stampTex,
            hitFaceIndex = primaryHit.faceIndex,
            hitU = primaryHit.u,
            hitV = primaryHit.v
        )
    }

    /**
     * Direct 2D Canvas UV Texture Painting (from UV / 2D Texture Paint View).
     */
    fun paintOnTexture2D(
        texture: TextureAsset,
        uStart: Float,
        vStart: Float,
        uEnd: Float,
        vEnd: Float,
        settings: TexturePaintSettings,
        stampTex: TextureAsset? = null
    ): PaintOutcome {
        return applyUvStrokes(
            texture = texture,
            uvTargets = listOf((uStart to vStart) to (uEnd to vEnd)),
            settings = settings,
            uvMap = null,
            isolatedIslandIds = emptySet(),
            stampTex = stampTex,
            hitFaceIndex = -1,
            hitU = uEnd,
            hitV = vEnd
        )
    }

    private fun applyUvStrokes(
        texture: TextureAsset,
        uvTargets: List<Pair<Pair<Float, Float>, Pair<Float, Float>>>,
        settings: TexturePaintSettings,
        uvMap: UvMapData?,
        isolatedIslandIds: Set<String>,
        stampTex: TextureAsset?,
        hitFaceIndex: Int,
        hitU: Float,
        hitV: Float
    ): PaintOutcome {
        val activeLayer = texture.layers.firstOrNull { it.id == texture.activeLayerId }
            ?: texture.layers.firstOrNull()
            ?: TextureLayer(name = "Paint", width = texture.width, height = texture.height, pixelsArgb = texture.flattenedArgb.copyOf())

        if (activeLayer.isLocked) {
            return PaintOutcome(texture, null, hitU, hitV, hitFaceIndex)
        }

        val w = texture.width
        val h = texture.height
        val beforeAll = activeLayer.pixelsArgb.copyOf()
        val work = activeLayer.pixelsArgb.copyOf()

        var minDirtyX = w; var minDirtyY = h
        var maxDirtyX = -1; var maxDirtyY = -1
        fun expandDirty(x0: Int, y0: Int, x1: Int, y1: Int) {
            minDirtyX = minOf(minDirtyX, x0.coerceIn(0, w - 1))
            minDirtyY = minOf(minDirtyY, y0.coerceIn(0, h - 1))
            maxDirtyX = maxOf(maxDirtyX, x1.coerceIn(0, w - 1))
            maxDirtyY = maxOf(maxDirtyY, y1.coerceIn(0, h - 1))
        }

        // Fill Bucket or Gradient Tool executes on whole layer/dirty bounds cleanly
        if (settings.activeTool == PaintBrushTool.FILL_BUCKET) {
            val sx = (hitU.coerceIn(0f, 0.9999f) * w).toInt().coerceIn(0, w - 1)
            val sy = (hitV.coerceIn(0f, 0.9999f) * h).toInt().coerceIn(0, h - 1)
            floodFill(work, w, h, sx, sy, settings.colorArgb.toInt(), tolerance = 28)
            expandDirty(0, 0, w - 1, h - 1)
        } else if (settings.activeTool == PaintBrushTool.GRADIENT_TOOL) {
            val (u0, v0) = uvTargets.first().first
            val (u1, v1) = uvTargets.first().second
            applyLinearGradient(work, w, h, u0, v0, u1, v1, settings.colorArgb.toInt(), settings.secondaryColorArgb.toInt(), settings.opacity)
            expandDirty(0, 0, w - 1, h - 1)
        } else {
            // Optional UV island mask bounds
            val radiusPx = (settings.sizePx * 0.5f).coerceIn(1f, maxOf(w, h) * 0.5f)
            val stepPx = (radiusPx * settings.spacing.coerceIn(0.08f, 1.5f)).coerceAtLeast(1f)

            for ((startUv, endUv) in uvTargets) {
                val x0 = startUv.first * w
                val y0 = startUv.second * h
                val x1 = endUv.first * w
                val y1 = endUv.second * h
                val dx = x1 - x0; val dy = y1 - y0
                val dist = hypot(dx, dy)
                val steps = maxOf(1, ceil(dist / stepPx).toInt())
                val strokeAngle = if (settings.followStrokeAngle && dist > 0.5f) {
                    Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                } else settings.angleDeg

                for (s in 0..steps) {
                    val t = if (steps == 0) 1f else s.toFloat() / steps
                    val cx = x0 + dx * t
                    val cy = y0 + dy * t
                    val prevCx = if (s > 0) x0 + dx * ((s - 1).toFloat() / steps) else cx
                    val prevCy = if (s > 0) y0 + dy * ((s - 1).toFloat() / steps) else cy

                    rasterizeDab(
                        work = work,
                        snapshot = beforeAll,
                        w = w,
                        h = h,
                        cx = cx,
                        cy = cy,
                        prevCx = prevCx,
                        prevCy = prevCy,
                        radiusPx = radiusPx,
                        angleDeg = strokeAngle,
                        settings = settings,
                        stampTex = stampTex
                    )
                    expandDirty(
                        floor(cx - radiusPx - 2).toInt(),
                        floor(cy - radiusPx - 2).toInt(),
                        ceil(cx + radiusPx + 2).toInt(),
                        ceil(cy + radiusPx + 2).toInt()
                    )
                }
            }
        }

        // Enforce UV island isolation mask if enabled
        if (isolatedIslandIds.isNotEmpty() && uvMap != null) {
            restoreOutsideUvIslands(work, beforeAll, w, h, uvMap, isolatedIslandIds)
        }

        val patch = if (maxDirtyX >= minDirtyX && maxDirtyY >= minDirtyY) {
            val pw = maxDirtyX - minDirtyX + 1
            val ph = maxDirtyY - minDirtyY + 1
            val beforeRect = IntArray(pw * ph)
            val afterRect = IntArray(pw * ph)
            for (r in 0 until ph) {
                val rowOff = (minDirtyY + r) * w + minDirtyX
                System.arraycopy(beforeAll, rowOff, beforeRect, r * pw, pw)
                System.arraycopy(work, rowOff, afterRect, r * pw, pw)
            }
            TexturePaintUndoStack.TilePatch(
                textureId = texture.id,
                layerId = activeLayer.id,
                x = minDirtyX,
                y = minDirtyY,
                width = pw,
                height = ph,
                beforePixels = beforeRect,
                afterPixels = afterRect
            )
        } else null

        val nextLayers = if (texture.layers.isEmpty()) {
            listOf(activeLayer.copy(pixelsArgb = work))
        } else {
            texture.layers.map { if (it.id == activeLayer.id) it.copy(pixelsArgb = work) else it }
        }
        val updated = TextureLayerEngine.recomposite(texture.copy(layers = nextLayers, activeLayerId = activeLayer.id))
        return PaintOutcome(updated, patch, hitU, hitV, hitFaceIndex)
    }

    private fun rasterizeDab(
        work: IntArray,
        snapshot: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        prevCx: Float,
        prevCy: Float,
        radiusPx: Float,
        angleDeg: Float,
        settings: TexturePaintSettings,
        stampTex: TextureAsset?
    ) {
        val xMin = floor(cx - radiusPx).toInt().coerceIn(0, w - 1)
        val xMax = ceil(cx + radiusPx).toInt().coerceIn(0, w - 1)
        val yMin = floor(cy - radiusPx).toInt().coerceIn(0, h - 1)
        val yMax = ceil(cy + radiusPx).toInt().coerceIn(0, h - 1)

        val effHardness = when (settings.activeTool) {
            PaintBrushTool.HARD_BRUSH -> 0.96f
            PaintBrushTool.SOFT_BRUSH -> 0.15f
            PaintBrushTool.AIRBRUSH -> 0.1f
            else -> settings.hardness.coerceIn(0.02f, 0.99f)
        }
        val baseFlow = when (settings.activeTool) {
            PaintBrushTool.AIRBRUSH -> settings.flow * 0.45f
            else -> settings.flow
        }
        val strength = (settings.opacity * baseFlow * settings.pressureMultiplier).coerceIn(0.01f, 1f)

        val colInt = settings.colorArgb.toInt()
        val sr = ((colInt ushr 16) and 0xFF) / 255f
        val sg = ((colInt ushr 8) and 0xFF) / 255f
        val sb = (colInt and 0xFF) / 255f

        val cloneOffX = ((settings.cloneSourceU * w) - cx).roundToInt()
        val cloneOffY = ((settings.cloneSourceV * h) - cy).roundToInt()
        val smudgeDx = (cx - prevCx).roundToInt()
        val smudgeDy = (cy - prevCy).roundToInt()

        val radAngle = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(radAngle).toFloat()
        val sinA = sin(radAngle).toFloat()

        for (y in yMin..yMax) {
            val dy = y + 0.5f - cy
            for (x in xMin..xMax) {
                val dx = x + 0.5f - cx
                val distNorm = hypot(dx, dy) / radiusPx
                if (distNorm >= 1f) continue

                val falloff = if (distNorm <= effHardness) 1f else {
                    val t = ((1f - distNorm) / (1f - effHardness).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
                    t * t * (3f - 2f * t)
                }
                val alpha = (falloff * strength).coerceIn(0f, 1f)
                val idx = y * w + x
                val dst = work[idx]
                val dr = ((dst ushr 16) and 0xFF) / 255f
                val dg = ((dst ushr 8) and 0xFF) / 255f
                val db = (dst and 0xFF) / 255f
                val da = ((dst ushr 24) and 0xFF) / 255f

                when (settings.activeTool) {
                    PaintBrushTool.ERASER -> {
                        val na = (da * (1f - alpha)).coerceIn(0f, 1f)
                        work[idx] = packArgb(dr, dg, db, na)
                    }
                    PaintBrushTool.BLUR -> {
                        val (br, bg, bb) = neighborAvg(snapshot, w, h, x, y)
                        work[idx] = packArgb(dr + (br - dr) * alpha, dg + (bg - dg) * alpha, db + (bb - db) * alpha, da)
                    }
                    PaintBrushTool.SHARPEN -> {
                        val (br, bg, bb) = neighborAvg(snapshot, w, h, x, y)
                        val nr = (dr + (dr - br) * alpha * 0.85f).coerceIn(0f, 1f)
                        val ng = (dg + (dg - bg) * alpha * 0.85f).coerceIn(0f, 1f)
                        val nb = (db + (db - bb) * alpha * 0.85f).coerceIn(0f, 1f)
                        work[idx] = packArgb(nr, ng, nb, da)
                    }
                    PaintBrushTool.SMUDGE -> {
                        val sx = (x - smudgeDx).coerceIn(0, w - 1)
                        val sy = (y - smudgeDy).coerceIn(0, h - 1)
                        val sc = work[sy * w + sx]
                        val mr = ((sc ushr 16) and 0xFF) / 255f
                        val mg = ((sc ushr 8) and 0xFF) / 255f
                        val mb = (sc and 0xFF) / 255f
                        work[idx] = packArgb(dr + (mr - dr) * alpha * 0.7f, dg + (mg - dg) * alpha * 0.7f, db + (mb - db) * alpha * 0.7f, da)
                    }
                    PaintBrushTool.CLONE_BRUSH -> {
                        val sx = ((x + cloneOffX) % w + w) % w
                        val sy = ((y + cloneOffY) % h + h) % h
                        val sc = snapshot[sy * w + sx]
                        val cr = ((sc ushr 16) and 0xFF) / 255f
                        val cg = ((sc ushr 8) and 0xFF) / 255f
                        val cb = (sc and 0xFF) / 255f
                        work[idx] = packArgb(dr + (cr - dr) * alpha, dg + (cg - dg) * alpha, db + (cb - db) * alpha, maxOf(da, alpha))
                    }
                    PaintBrushTool.TEXTURE_STAMP -> {
                        if (stampTex != null && stampTex.flattenedArgb.isNotEmpty()) {
                            val rx = (dx * cosA - dy * sinA) / (radiusPx * 2f) + 0.5f
                            val ry = (dx * sinA + dy * cosA) / (radiusPx * 2f) + 0.5f
                            val stCol = sampleClamped(stampTex, rx, ry)
                            val stA = (((stCol ushr 24) and 0xFF) / 255f) * alpha
                            val tr = ((stCol ushr 16) and 0xFF) / 255f
                            val tg = ((stCol ushr 8) and 0xFF) / 255f
                            val tb = (stCol and 0xFF) / 255f
                            val (br, bg, bb) = TextureLayerEngine.blendRgb(dr, dg, db, tr, tg, tb, settings.blendMode)
                            work[idx] = packArgb(dr + (br - dr) * stA, dg + (bg - dg) * stA, db + (bb - db) * stA, maxOf(da, stA))
                        } else {
                            val (br, bg, bb) = TextureLayerEngine.blendRgb(dr, dg, db, sr, sg, sb, settings.blendMode)
                            work[idx] = packArgb(dr + (br - dr) * alpha, dg + (bg - dg) * alpha, db + (bb - db) * alpha, maxOf(da, alpha))
                        }
                    }
                    PaintBrushTool.PATTERN_BRUSH -> {
                        val u = x.toFloat() / w; val v = y.toFloat() / h
                        val pMask = when (settings.patternType) {
                            ProceduralPatternType.CHECKERBOARD -> if (((x / 8 + y / 8) and 1) == 0) 1f else 0.15f
                            else -> (sin(u * 32f) * sin(v * 32f) * 0.5f + 0.5f)
                        }
                        val effA = alpha * pMask
                        val (br, bg, bb) = TextureLayerEngine.blendRgb(dr, dg, db, sr, sg, sb, settings.blendMode)
                        work[idx] = packArgb(dr + (br - dr) * effA, dg + (bg - dg) * effA, db + (bb - db) * effA, maxOf(da, effA))
                    }
                    else -> {
                        val (br, bg, bb) = TextureLayerEngine.blendRgb(dr, dg, db, sr, sg, sb, settings.blendMode)
                        work[idx] = packArgb(dr + (br - dr) * alpha, dg + (bg - dg) * alpha, db + (bb - db) * alpha, maxOf(da, alpha))
                    }
                }
            }
        }
    }

    private fun neighborAvg(src: IntArray, w: Int, h: Int, x: Int, y: Int): Triple<Float, Float, Float> {
        var r = 0f; var g = 0f; var b = 0f; var cnt = 0
        for (oy in -1..1) {
            val sy = (y + oy).coerceIn(0, h - 1)
            for (ox in -1..1) {
                val sx = (x + ox).coerceIn(0, w - 1)
                val c = src[sy * w + sx]
                r += ((c ushr 16) and 0xFF) / 255f
                g += ((c ushr 8) and 0xFF) / 255f
                b += (c and 0xFF) / 255f
                cnt++
            }
        }
        return Triple(r / cnt, g / cnt, b / cnt)
    }

    private fun floodFill(work: IntArray, w: Int, h: Int, sx: Int, sy: Int, fillArgb: Int, tolerance: Int) {
        val target = work[sy * w + sx]
        if (target == fillArgb) return
        val tr = (target ushr 16) and 0xFF; val tg = (target ushr 8) and 0xFF; val tb = target and 0xFF
        val visited = BooleanArray(w * h)
        val queue = ArrayDeque<Int>(1024)
        val startIdx = sy * w + sx
        queue.addLast(startIdx)
        visited[startIdx] = true
        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            work[idx] = fillArgb
            val x = idx % w; val y = idx / w
            val neighbors = intArrayOf(
                if (x > 0) idx - 1 else -1,
                if (x + 1 < w) idx + 1 else -1,
                if (y > 0) idx - w else -1,
                if (y + 1 < h) idx + w else -1
            )
            for (ni in neighbors) {
                if (ni >= 0 && !visited[ni]) {
                    val c = work[ni]
                    val dr = abs(((c ushr 16) and 0xFF) - tr)
                    val dg = abs(((c ushr 8) and 0xFF) - tg)
                    val db = abs((c and 0xFF) - tb)
                    if (dr <= tolerance && dg <= tolerance && db <= tolerance) {
                        visited[ni] = true
                        queue.addLast(ni)
                    }
                }
            }
        }
    }

    private fun applyLinearGradient(
        work: IntArray, w: Int, h: Int,
        u0: Float, v0: Float, u1: Float, v1: Float,
        colA: Int, colB: Int, opacity: Float
    ) {
        val dx = (u1 - u0); val dy = (v1 - v0)
        val len2 = (dx * dx + dy * dy).coerceAtLeast(1e-4f)
        val ar = ((colA ushr 16) and 0xFF) / 255f; val ag = ((colA ushr 8) and 0xFF) / 255f; val ab = (colA and 0xFF) / 255f
        val br = ((colB ushr 16) and 0xFF) / 255f; val bg = ((colB ushr 8) and 0xFF) / 255f; val bb = (colB and 0xFF) / 255f
        for (y in 0 until h) {
            val v = (y + 0.5f) / h
            for (x in 0 until w) {
                val u = (x + 0.5f) / w
                val t = (((u - u0) * dx + (v - v0) * dy) / len2).coerceIn(0f, 1f)
                val gr = ar + (br - ar) * t; val gg = ag + (bg - ag) * t; val gb = ab + (bb - ab) * t
                val dst = work[y * w + x]
                val dr = ((dst ushr 16) and 0xFF) / 255f; val dg = ((dst ushr 8) and 0xFF) / 255f; val db = (dst and 0xFF) / 255f
                work[y * w + x] = packArgb(dr + (gr - dr) * opacity, dg + (gg - dg) * opacity, db + (gb - db) * opacity, 1f)
            }
        }
    }

    fun raycastMeshForUv(
        mesh: EditableMesh,
        uvMap: UvMapData,
        rayOrig: Vec3,
        rayDir: Vec3
    ): SurfaceHitUv? {
        var bestT = Float.POSITIVE_INFINITY
        var bestHit: SurfaceHitUv? = null
        val islandOfFace = HashMap<Int, String>()
        uvMap.islands.forEach { isl -> isl.faceIndices.forEach { f -> islandOfFace[f] = isl.id } }

        val faceOffsets = uvMap.buildFaceOffsets()
        fun cornerUv(idx: Int): Pair<Float, Float> {
            val uvIdx = if (idx in uvMap.faceUvIndices.indices) uvMap.faceUvIndices[idx] else -1
            return if (uvIdx >= 0 && uvIdx * 2 + 1 < uvMap.uvCoords.size) {
                uvMap.uvCoords[uvIdx * 2] to uvMap.uvCoords[uvIdx * 2 + 1]
            } else 0f to 0f
        }

        for (fi in mesh.faces.indices) {
            val face = mesh.faces[fi]
            if (face.size < 3 || fi >= uvMap.faceUvCounts.size) continue
            val count = uvMap.faceUvCounts[fi]
            if (count < face.size) continue
            val baseC = faceOffsets[fi]

            val v0Idx = face[0]
            val p0 = mesh.vertices[v0Idx]
            val (u0, v0) = cornerUv(baseC)

            for (k in 1 until face.size - 1) {
                val p1 = mesh.vertices[face[k]]
                val p2 = mesh.vertices[face[k + 1]]
                val hit = intersectRayTriangleBarycentric(rayOrig, rayDir, p0, p1, p2) ?: continue
                val (t, b1, b2) = hit
                if (t > 1e-4f && t < bestT) {
                    bestT = t
                    val b0 = 1f - b1 - b2
                    val (u1, v1) = cornerUv(baseC + k)
                    val (u2, v2) = cornerUv(baseC + k + 1)
                    val interpU = u0 * b0 + u1 * b1 + u2 * b2
                    val interpV = v0 * b0 + v1 * b1 + v2 * b2
                    bestHit = SurfaceHitUv(
                        faceIndex = fi,
                        u = interpU,
                        v = interpV,
                        localPoint = rayOrig + rayDir * t,
                        islandId = islandOfFace[fi],
                        distance = t
                    )
                }
            }
        }
        return bestHit
    }

    private fun findClosestSurfaceUv(mesh: EditableMesh, uvMap: UvMapData, localPt: Vec3): SurfaceHitUv? {
        var bestD2 = Float.POSITIVE_INFINITY
        var bestFace = -1
        for (fi in mesh.faces.indices) {
            val c = mesh.faceCentroid(fi)
            val d2 = (c.x - localPt.x).let { it * it } + (c.y - localPt.y).let { it * it } + (c.z - localPt.z).let { it * it }
            if (d2 < bestD2) {
                bestD2 = d2; bestFace = fi
            }
        }
        if (bestFace < 0 || bestFace >= uvMap.faceUvCounts.size) return null
        val faceOffsets = uvMap.buildFaceOffsets()
        val count = uvMap.faceUvCounts[bestFace]
        val start = faceOffsets[bestFace]
        if (count <= 0) return null
        var sumU = 0f; var sumV = 0f
        for (k in 0 until count) {
            val uvIdx = if (start + k in uvMap.faceUvIndices.indices) uvMap.faceUvIndices[start + k] else -1
            if (uvIdx >= 0 && uvIdx * 2 + 1 < uvMap.uvCoords.size) {
                sumU += uvMap.uvCoords[uvIdx * 2]
                sumV += uvMap.uvCoords[uvIdx * 2 + 1]
            }
        }
        return SurfaceHitUv(bestFace, sumU / count, sumV / count, localPt, null, sqrt(bestD2))
    }

    private fun collectSeamBleedUvTargets(
        mesh: EditableMesh,
        uvMap: UvMapData,
        uvData: MeshUvData,
        hit: SurfaceHitUv,
        brushRadiusUv: Float
    ): List<Pair<Float, Float>> {
        val face = mesh.faces.getOrNull(hit.faceIndex) ?: return emptyList()
        val seamSet = uvData.seamSet()
        val faceOffsets = uvMap.buildFaceOffsets()
        val thresh = maxOf(brushRadiusUv * 1.4f, 0.03f)
        val out = ArrayList<Pair<Float, Float>>()

        for (i in face.indices) {
            val a = face[i]; val b = face[(i + 1) % face.size]
            val ek = EditableMesh.edgeKey(a, b)
            if (ek !in seamSet) continue

            for (otherFi in mesh.faces.indices) {
                if (otherFi == hit.faceIndex || otherFi >= uvMap.faceUvCounts.size) continue
                val of = mesh.faces[otherFi]
                val idxA = of.indexOf(a); val idxB = of.indexOf(b)
                if (idxA >= 0 && idxB >= 0) {
                    val start = faceOffsets[otherFi]
                    val uvA = if (start + idxA in uvMap.faceUvIndices.indices) uvMap.faceUvIndices[start + idxA] else -1
                    val uvB = if (start + idxB in uvMap.faceUvIndices.indices) uvMap.faceUvIndices[start + idxB] else -1
                    if (uvA >= 0 && uvB >= 0 && uvA * 2 + 1 < uvMap.uvCoords.size && uvB * 2 + 1 < uvMap.uvCoords.size) {
                        val midU = (uvMap.uvCoords[uvA * 2] + uvMap.uvCoords[uvB * 2]) * 0.5f
                        val midV = (uvMap.uvCoords[uvA * 2 + 1] + uvMap.uvCoords[uvB * 2 + 1]) * 0.5f
                        if (hypot(midU - hit.u, midV - hit.v) > thresh) {
                            out.add(Pair(midU, midV))
                        }
                    }
                }
            }
        }
        return out
    }

    private fun restoreOutsideUvIslands(
        work: IntArray,
        before: IntArray,
        w: Int,
        h: Int,
        uvMap: UvMapData,
        allowedIslandIds: Set<String>
    ) {
        val mask = BooleanArray(w * h)
        val allowedFaces = HashSet<Int>()
        uvMap.islands.forEach { isl -> if (isl.id in allowedIslandIds) isl.faceIndices.forEach { allowedFaces.add(it) } }
        val faceOffsets = uvMap.buildFaceOffsets()
        fun cornerPx(idx: Int): Pair<Float, Float> {
            val uvIdx = if (idx in uvMap.faceUvIndices.indices) uvMap.faceUvIndices[idx] else -1
            return if (uvIdx >= 0 && uvIdx * 2 + 1 < uvMap.uvCoords.size) {
                (uvMap.uvCoords[uvIdx * 2] * w) to (uvMap.uvCoords[uvIdx * 2 + 1] * h)
            } else 0f to 0f
        }
        for (fi in allowedFaces) {
            if (fi !in uvMap.faceUvCounts.indices) continue
            val count = uvMap.faceUvCounts[fi]
            if (count < 3) continue
            val start = faceOffsets[fi]
            val (u0, v0) = cornerPx(start)
            for (k in 1 until count - 1) {
                val (u1, v1) = cornerPx(start + k)
                val (u2, v2) = cornerPx(start + k + 1)
                rasterizeTriangleMask(mask, w, h, u0, v0, u1, v1, u2, v2, padPx = 1)
            }
        }
        for (i in mask.indices) {
            if (!mask[i]) work[i] = before[i]
        }
    }

    private fun rasterizeTriangleMask(
        mask: BooleanArray, w: Int, h: Int,
        x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, padPx: Int
    ) {
        val minX = floor(minOf(x0, x1, x2)).toInt().minus(padPx).coerceIn(0, w - 1)
        val maxX = ceil(maxOf(x0, x1, x2)).toInt().plus(padPx).coerceIn(0, w - 1)
        val minY = floor(minOf(y0, y1, y2)).toInt().minus(padPx).coerceIn(0, h - 1)
        val maxY = ceil(maxOf(y0, y1, y2)).toInt().plus(padPx).coerceIn(0, h - 1)
        val area = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0)
        if (abs(area) < 1e-4f) return
        val invA = 1f / area
        for (y in minY..maxY) {
            val py = y + 0.5f
            for (x in minX..maxX) {
                val px = x + 0.5f
                val w0 = ((x1 - px) * (y2 - py) - (y1 - py) * (x2 - px)) * invA
                val w1 = ((x2 - px) * (y0 - py) - (y2 - py) * (x0 - px)) * invA
                val w2 = 1f - w0 - w1
                if (w0 >= -0.05f && w1 >= -0.05f && w2 >= -0.05f) {
                    mask[y * w + x] = true
                }
            }
        }
    }

    private fun resolvePosedOrStaticEditableMesh(obj: SceneObject3D): EditableMesh {
        val base = EditableMesh.fromSceneObject(obj)
        val rb = obj.rigBinding ?: return base
        if (!rb.isBound) return base
        val snapshot = RigRenderPoseRegistry.sceneObjectsSnapshot
        val armObj = snapshot.firstOrNull { it.id == rb.armatureObjectId } ?: return base
        val solvedPose = RigRenderPoseRegistry.solvedPosesByArmatureId[armObj.id] ?: return base
        val deformed = DeformationEngine.applyDeformation(base.toMeshBuffers(), obj, armObj, snapshot, solvedPose)
        val count = minOf(base.vertices.size, deformed.vertexCount)
        for (i in 0 until count) {
            val b = i * 3
            base.vertices[i] = Vec3(deformed.vertices[b], deformed.vertices[b + 1], deformed.vertices[b + 2])
        }
        base.recomputeNormals()
        return base
    }

    private fun intersectRayTriangleBarycentric(
        orig: Vec3, dir: Vec3, v0: Vec3, v1: Vec3, v2: Vec3
    ): Triple<Float, Float, Float>? {
        val e1 = v1 - v0
        val e2 = v2 - v0
        val pvec = dir.cross(e2)
        val det = e1.dot(pvec)
        if (abs(det) < 1e-6f) return null
        val invDet = 1f / det
        val tvec = orig - v0
        val u = tvec.dot(pvec) * invDet
        if (u < -0.001f || u > 1.001f) return null
        val qvec = tvec.cross(e1)
        val v = dir.dot(qvec) * invDet
        if (v < -0.001f || u + v > 1.001f) return null
        val t = e2.dot(qvec) * invDet
        if (t <= 1e-4f) return null
        return Triple(t, u.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
    }

    private fun sampleClamped(tex: TextureAsset, uIn: Float, vIn: Float): Int {
        val x = (uIn.coerceIn(0f, 0.9999f) * tex.width).toInt().coerceIn(0, tex.width - 1)
        val y = (vIn.coerceIn(0f, 0.9999f) * tex.height).toInt().coerceIn(0, tex.height - 1)
        return tex.flattenedArgb[y * tex.width + x]
    }

    private fun packArgb(r: Float, g: Float, b: Float, a: Float): Int {
        val ai = (a.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val ri = (r.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val gi = (g.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        val bi = (b.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
    }
}
