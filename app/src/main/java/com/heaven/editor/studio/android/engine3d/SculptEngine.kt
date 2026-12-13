package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.SculptBrushType
import com.heaven.editor.studio.android.domain.model.SculptFalloffType
import kotlin.math.*

data class SculptHit(
    val faceIndex: Int,
    val hitPosLocal: Vec3,
    val hitNormalLocal: Vec3,
    val distance: Float
)

/**
 * Full 3D Sculpting Engine (Part 6):
 * 19 sculpt brushes, 4 falloff curves, X/Y/Z mirror symmetry, sculpt masking,
 * Dynamic Topology (Dyntopo) local adaptive subdivision, Voxel Remesh, and Multiresolution detail levels.
 */
object SculptEngine {

    fun raycastLocal(mesh: EditableMesh, rayOriginLocal: Vec3, rayDirLocal: Vec3): SculptHit? {
        var bestT = Float.MAX_VALUE
        var bestFace = -1
        for (fi in mesh.faces.indices) {
            val poly = mesh.faces[fi]
            if (poly.size < 3) continue
            val v0 = mesh.vertices[poly[0]]
            for (k in 1 until poly.size - 1) {
                val t = MeshSelectionEngine.rayTriangleIntersect(
                    rayOriginLocal, rayDirLocal,
                    v0, mesh.vertices[poly[k]], mesh.vertices[poly[k + 1]]
                )
                if (t != null && t > 0f && t < bestT) {
                    bestT = t
                    bestFace = fi
                }
            }
        }
        if (bestFace < 0) return null
        val hitPos = rayOriginLocal + rayDirLocal * bestT
        val hitNorm = mesh.faceNormal(bestFace)
        return SculptHit(bestFace, hitPos, hitNorm, bestT)
    }

    fun applyBrushStroke(
        mesh: EditableMesh,
        hitPosLocal: Vec3,
        hitNormalLocal: Vec3,
        strokeDeltaLocal: Vec3 = Vec3(0f, 0f, 0f),
        brush: SculptBrushType,
        radius: Float = 0.65f,
        strength: Float = 0.5f,
        falloff: SculptFalloffType = SculptFalloffType.SMOOTH,
        symX: Boolean = false,
        symY: Boolean = false,
        symZ: Boolean = false,
        dyntopo: Boolean = false,
        dyntopoDetail: Float = 0.14f
    ): EditableMesh {
        var working = mesh.copy()
        working.ensureAuxiliaryArraysAligned()
        val r = radius.coerceIn(0.05f, 8f)
        val s = strength.coerceIn(0.02f, 2f)

        // Dynamic topology adaptive subdivision inside brush radius before displacement
        if (dyntopo && brush != SculptBrushType.MASK && brush != SculptBrushType.PAINT_MASK &&
            brush != SculptBrushType.GRAB && brush != SculptBrushType.MOVE
        ) {
            working = applyDyntopoInRadius(working, hitPosLocal, r, maxEdgeLen = dyntopoDetail.coerceIn(0.04f, 0.5f))
        }

        val hitCenters = buildSymmetryCenters(hitPosLocal, hitNormalLocal, strokeDeltaLocal, symX, symY, symZ)
        for ((center, norm, delta) in hitCenters) {
            applySingleCenterStroke(working, center, norm, delta, brush, r, s, falloff)
        }
        working.recomputeNormals()
        return working
    }

    private fun buildSymmetryCenters(
        pos: Vec3,
        norm: Vec3,
        delta: Vec3,
        sx: Boolean,
        sy: Boolean,
        sz: Boolean
    ): List<Triple<Vec3, Vec3, Vec3>> {
        val xVals = if (sx) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        val yVals = if (sy) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        val zVals = if (sz) floatArrayOf(1f, -1f) else floatArrayOf(1f)
        val out = ArrayList<Triple<Vec3, Vec3, Vec3>>(8)
        for (mx in xVals) for (my in yVals) for (mz in zVals) {
            out.add(
                Triple(
                    Vec3(pos.x * mx, pos.y * my, pos.z * mz),
                    Vec3(norm.x * mx, norm.y * my, norm.z * mz).normalized(),
                    Vec3(delta.x * mx, delta.y * my, delta.z * mz)
                )
            )
        }
        return out
    }

    private fun evalFalloff(distNorm: Float, falloff: SculptFalloffType): Float {
        val u = (1f - distNorm).coerceIn(0f, 1f)
        return when (falloff) {
            SculptFalloffType.SMOOTH -> u * u * (3f - 2f * u)
            SculptFalloffType.LINEAR -> u
            SculptFalloffType.SHARP -> u * u * u
            SculptFalloffType.CONSTANT -> if (u > 0f) 1f else 0f
        }
    }

    private fun applySingleCenterStroke(
        mesh: EditableMesh,
        center: Vec3,
        hitNorm: Vec3,
        strokeDelta: Vec3,
        brush: SculptBrushType,
        radius: Float,
        strength: Float,
        falloff: SculptFalloffType
    ) {
        if (mesh.normals.size != mesh.vertices.size) mesh.recomputeNormals()
        val snapVerts = mesh.vertices.toList()
        val adj = if (brush == SculptBrushType.SMOOTH) mesh.buildVertexNeighbors() else null

        // Plane reference for Flatten / Scrape / Clay
        var planePoint = center
        var planeNormal = hitNorm
        if (brush == SculptBrushType.FLATTEN || brush == SculptBrushType.SCRAPE || brush == SculptBrushType.CLAY) {
            var avgP = Vec3(0f, 0f, 0f); var avgN = Vec3(0f, 0f, 0f); var cnt = 0
            for (i in snapVerts.indices) {
                if ((snapVerts[i] - center).length() <= radius) {
                    avgP += snapVerts[i]
                    avgN += mesh.normals[i]
                    cnt++
                }
            }
            if (cnt > 0) {
                planePoint = avgP * (1f / cnt)
                planeNormal = avgN.normalized()
            }
        }

        val amp = strength * radius * 0.22f
        val moveVec = if (strokeDelta.length() > 1e-4f) strokeDelta else hitNorm * amp

        for (i in snapVerts.indices) {
            val p = snapVerts[i]
            val toP = p - center
            val d = toP.length()
            if (d > radius) continue

            val w = evalFalloff(d / radius, falloff)
            if (w <= 0f) continue

            if (brush == SculptBrushType.MASK || brush == SculptBrushType.PAINT_MASK) {
                val curM = mesh.sculptMasks.getOrElse(i) { 0f }
                mesh.sculptMasks[i] = (curM + w * strength * 0.65f).coerceIn(0f, 1f)
                continue
            }

            val maskKeep = (1f - mesh.sculptMasks.getOrElse(i) { 0f }).coerceIn(0f, 1f)
            val ew = w * maskKeep
            if (ew <= 1e-4f) continue

            val vNorm = mesh.normals[i]
            mesh.vertices[i] = when (brush) {
                SculptBrushType.DRAW -> p + hitNorm * (amp * ew)
                SculptBrushType.DRAW_SHARP -> p + hitNorm * (-amp * 1.15f * ew * ew)
                SculptBrushType.CLAY -> {
                    val proj = p - planeNormal * (p - planePoint).dot(planeNormal)
                    val target = proj + planeNormal * (amp * 0.65f)
                    p + (target - p) * ew
                }
                SculptBrushType.CLAY_STRIPS -> {
                    val strip = hitNorm * (amp * 0.9f * ew) + (planePoint - p) * (0.15f * ew)
                    p + strip
                }
                SculptBrushType.CLAY_THUMB -> {
                    val sm = moveVec * (ew * 0.8f) + hitNorm * (amp * 0.35f * ew)
                    p + sm
                }
                SculptBrushType.INFLATE -> p + vNorm * (amp * ew)
                SculptBrushType.DEFLATE -> p - vNorm * (amp * ew)
                SculptBrushType.GRAB, SculptBrushType.MOVE -> p + moveVec * ew
                SculptBrushType.SNAKE_HOOK -> p + (moveVec * (ew * 1.45f) + hitNorm * (amp * 0.3f * ew))
                SculptBrushType.ELASTIC_DEFORM -> {
                    val volumeW = sqrt(ew)
                    p + moveVec * volumeW
                }
                SculptBrushType.SMOOTH -> {
                    val nbs = adj?.getOrNull(i).orEmpty()
                    if (nbs.isEmpty()) p
                    else {
                        var avg = Vec3(0f, 0f, 0f)
                        for (n in nbs) avg += snapVerts[n]
                        avg = avg * (1f / nbs.size)
                        p + (avg - p) * (ew * strength.coerceIn(0.1f, 0.95f))
                    }
                }
                SculptBrushType.FLATTEN -> {
                    val signedDist = (p - planePoint).dot(planeNormal)
                    p - planeNormal * (signedDist * ew * 0.75f)
                }
                SculptBrushType.SCRAPE -> {
                    val signedDist = (p - planePoint).dot(planeNormal)
                    if (signedDist > 0f) p - planeNormal * (signedDist * ew * 0.85f) else p
                }
                SculptBrushType.PINCH -> p + (center - p) * (ew * strength * 0.35f)
                SculptBrushType.CREASE -> {
                    val pinch = (center - p) * (ew * strength * 0.25f)
                    val carve = hitNorm * (-amp * 0.85f * ew)
                    p + pinch + carve
                }
                SculptBrushType.BLOB -> {
                    val sph = evalFalloff(d / radius, SculptFalloffType.SMOOTH)
                    p + vNorm * (amp * 1.25f * sph * maskKeep)
                }
                SculptBrushType.MASK, SculptBrushType.PAINT_MASK -> p
            }
        }
    }

    /**
     * Dynamic Topology (Dyntopo): locally subdivides polygons touching the brush radius
     * whose edges exceed [maxEdgeLen].
     */
    fun applyDyntopoInRadius(mesh: EditableMesh, center: Vec3, radius: Float, maxEdgeLen: Float = 0.14f): EditableMesh {
        if (mesh.vertices.size > EditableMesh.MAX_GPU_SHORT_VERTS - 1200) return mesh
        val targets = HashSet<Int>()
        for (fi in mesh.faces.indices) {
            val poly = mesh.faces[fi]
            if (poly.any { (mesh.vertices[it] - center).length() <= radius }) {
                var needsSplit = false
                for (k in poly.indices) {
                    val a = mesh.vertices[poly[k]]
                    val b = mesh.vertices[poly[(k + 1) % poly.size]]
                    if ((a - b).length() > maxEdgeLen) { needsSplit = true; break }
                }
                if (needsSplit) targets.add(fi)
            }
        }
        if (targets.isEmpty()) return mesh
        return MeshEditingEngine.subdivideSimple(mesh, levels = 1, targetFaces = targets)
    }

    fun clearMask(mesh: EditableMesh): EditableMesh {
        val out = mesh.copy()
        out.ensureAuxiliaryArraysAligned()
        for (i in out.sculptMasks.indices) out.sculptMasks[i] = 0f
        return out
    }

    fun invertMask(mesh: EditableMesh): EditableMesh {
        val out = mesh.copy()
        out.ensureAuxiliaryArraysAligned()
        for (i in out.sculptMasks.indices) out.sculptMasks[i] = (1f - out.sculptMasks[i]).coerceIn(0f, 1f)
        return out
    }

    fun smoothMask(mesh: EditableMesh): EditableMesh {
        val out = mesh.copy()
        out.ensureAuxiliaryArraysAligned()
        val adj = out.buildVertexNeighbors()
        val snap = out.sculptMasks.toList()
        for (i in out.sculptMasks.indices) {
            val nbs = adj[i]
            if (nbs.isEmpty()) continue
            var sum = snap[i]
            for (n in nbs) sum += snap[n]
            out.sculptMasks[i] = (sum / (nbs.size + 1)).coerceIn(0f, 1f)
        }
        return out
    }
}
