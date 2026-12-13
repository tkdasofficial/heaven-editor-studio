package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

/**
 * UV Selection System:
 * Supports Vertex, Edge, Face, and Island selection modes; tap picking with radius tolerance;
 * rectangular box selection; ray-cast lasso polygon selection; smart queries (linked,
 * overlapping, pinned, distorted, out-of-bounds, boundary); and bidirectional 3D <-> UV sync.
 */
object UVSelectionSystem {

    fun resolveSelectedUvVertices(uvMap: UvMapData, sel: UvSelectionState): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (vi in sel.selectedUvVertices) {
            if (vi in 0 until uvMap.uvVertexCount) out.add(vi)
        }
        for (ek in sel.selectedUvEdges) {
            val a = UvSelectionState.uvEdgeA(ek)
            val b = UvSelectionState.uvEdgeB(ek)
            if (a in 0 until uvMap.uvVertexCount) out.add(a)
            if (b in 0 until uvMap.uvVertexCount) out.add(b)
        }
        if (sel.selectedFaces.isNotEmpty()) {
            val offsets = uvMap.buildFaceOffsets()
            for (fi in sel.selectedFaces) {
                if (fi !in 0 until uvMap.faceCount) continue
                val off = offsets[fi]
                val cnt = uvMap.faceUvCounts[fi]
                for (k in 0 until cnt) {
                    val ui = uvMap.faceUvIndices[off + k]
                    if (ui in 0 until uvMap.uvVertexCount) out.add(ui)
                }
            }
        }
        if (sel.selectedIslandIds.isNotEmpty()) {
            for (isl in uvMap.islands) {
                if (isl.id in sel.selectedIslandIds) {
                    for (ui in isl.uvVertexIndices) {
                        if (ui in 0 until uvMap.uvVertexCount) out.add(ui)
                    }
                }
            }
        }
        return out
    }

    fun resolveSelectedFaces(uvMap: UvMapData, sel: UvSelectionState): Set<Int> {
        val out = LinkedHashSet<Int>()
        for (fi in sel.selectedFaces) {
            if (fi in 0 until uvMap.faceCount) out.add(fi)
        }
        if (sel.selectedIslandIds.isNotEmpty()) {
            for (isl in uvMap.islands) {
                if (isl.id in sel.selectedIslandIds) {
                    for (fi in isl.faceIndices) out.add(fi)
                }
            }
        }
        if (out.isEmpty() && (sel.selectedUvVertices.isNotEmpty() || sel.selectedUvEdges.isNotEmpty())) {
            val verts = resolveSelectedUvVertices(uvMap, sel)
            val offsets = uvMap.buildFaceOffsets()
            for (fi in 0 until uvMap.faceCount) {
                val off = offsets[fi]
                val cnt = uvMap.faceUvCounts[fi]
                if (cnt < 3) continue
                var allHit = true
                for (k in 0 until cnt) {
                    if (uvMap.faceUvIndices[off + k] !in verts) {
                        allHit = false
                        break
                    }
                }
                if (allHit) out.add(fi)
            }
        }
        return out
    }

    fun resolveSelectedIslands(uvMap: UvMapData, sel: UvSelectionState): Set<String> {
        val out = LinkedHashSet<String>()
        val valid = uvMap.islands.mapTo(HashSet()) { it.id }
        for (id in sel.selectedIslandIds) if (id in valid) out.add(id)
        if (out.isEmpty()) {
            val verts = resolveSelectedUvVertices(uvMap, sel)
            if (verts.isNotEmpty()) {
                for (isl in uvMap.islands) {
                    if (isl.uvVertexIndices.any { it in verts }) out.add(isl.id)
                }
            } else if (sel.selectedFaces.isNotEmpty()) {
                for (isl in uvMap.islands) {
                    if (isl.faceIndices.any { it in sel.selectedFaces }) out.add(isl.id)
                }
            }
        }
        return out
    }

    fun computeSelectionCentroid(uvMap: UvMapData, verts: Set<Int>): Pair<Float, Float> {
        if (verts.isEmpty()) return 0.5f to 0.5f
        var su = 0.0; var sv = 0.0; var n = 0
        for (ui in verts) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
            if (u.isFinite() && v.isFinite()) {
                su += u; sv += v; n++
            }
        }
        return if (n > 0) (su / n).toFloat() to (sv / n).toFloat() else 0.5f to 0.5f
    }

    fun pickTap(
        uvMap: UvMapData,
        tapU: Float,
        tapV: Float,
        hitRadiusUv: Float,
        current: UvSelectionState,
        additive: Boolean = false
    ): UvSelectionState {
        val r2 = hitRadiusUv * hitRadiusUv
        val base = if (additive) current else UvSelectionState(mode = current.mode)
        val offsets = uvMap.buildFaceOffsets()

        return when (current.mode) {
            UvSelectionMode.VERTEX -> {
                var best = -1; var bestD2 = r2
                for (ui in 0 until uvMap.uvVertexCount) {
                    val du = uvMap.uvCoords[ui * 2] - tapU
                    val dv = uvMap.uvCoords[ui * 2 + 1] - tapV
                    val d2 = du * du + dv * dv
                    if (d2 <= bestD2) { bestD2 = d2; best = ui }
                }
                if (best < 0) return base
                val next = base.selectedUvVertices.toMutableSet()
                if (additive && best in next) next.remove(best) else next.add(best)
                base.copy(selectedUvVertices = next)
            }
            UvSelectionMode.EDGE -> {
                var bestKey = -1L; var bestD2 = r2
                for (fi in 0 until uvMap.faceCount) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    if (cnt < 2) continue
                    for (k in 0 until cnt) {
                        val a = uvMap.faceUvIndices[off + k]
                        val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                        if (a < 0 || b < 0 || a * 2 + 1 >= uvMap.uvCoords.size || b * 2 + 1 >= uvMap.uvCoords.size) continue
                        val d2 = pointToSegmentDistSq(
                            tapU, tapV,
                            uvMap.uvCoords[a * 2], uvMap.uvCoords[a * 2 + 1],
                            uvMap.uvCoords[b * 2], uvMap.uvCoords[b * 2 + 1]
                        )
                        if (d2 <= bestD2) {
                            bestD2 = d2
                            bestKey = UvSelectionState.uvEdgeKey(a, b)
                        }
                    }
                }
                if (bestKey < 0L) return base
                val next = base.selectedUvEdges.toMutableSet()
                if (additive && bestKey in next) next.remove(bestKey) else next.add(bestKey)
                base.copy(selectedUvEdges = next)
            }
            UvSelectionMode.FACE -> {
                val hitFace = findFaceAt(uvMap, offsets, tapU, tapV, hitRadiusUv)
                if (hitFace < 0) return base
                val next = base.selectedFaces.toMutableSet()
                if (additive && hitFace in next) next.remove(hitFace) else next.add(hitFace)
                base.copy(selectedFaces = next)
            }
            UvSelectionMode.ISLAND -> {
                val hitFace = findFaceAt(uvMap, offsets, tapU, tapV, hitRadiusUv)
                val hitIsland = if (hitFace >= 0) {
                    uvMap.islands.firstOrNull { hitFace in it.faceIndices }?.id
                } else {
                    uvMap.islands.firstOrNull {
                        tapU in (it.minU - hitRadiusUv * 0.4f)..(it.maxU + hitRadiusUv * 0.4f) &&
                            tapV in (it.minV - hitRadiusUv * 0.4f)..(it.maxV + hitRadiusUv * 0.4f)
                    }?.id
                }
                if (hitIsland == null) return base
                val next = base.selectedIslandIds.toMutableSet()
                if (additive && hitIsland in next) next.remove(hitIsland) else next.add(hitIsland)
                base.copy(selectedIslandIds = next)
            }
        }
    }

    fun boxSelect(
        uvMap: UvMapData,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        current: UvSelectionState,
        additive: Boolean = false
    ): UvSelectionState {
        val minU = min(u0, u1); val maxU = max(u0, u1)
        val minV = min(v0, v1); val maxV = max(v0, v1)
        val base = if (additive) current else UvSelectionState(mode = current.mode)
        val offsets = uvMap.buildFaceOffsets()

        fun inBox(u: Float, v: Float) = u in minU..maxU && v in minV..maxV

        return when (current.mode) {
            UvSelectionMode.VERTEX -> {
                val next = base.selectedUvVertices.toMutableSet()
                for (ui in 0 until uvMap.uvVertexCount) {
                    if (inBox(uvMap.uvCoords[ui * 2], uvMap.uvCoords[ui * 2 + 1])) next.add(ui)
                }
                base.copy(selectedUvVertices = next)
            }
            UvSelectionMode.EDGE -> {
                val next = base.selectedUvEdges.toMutableSet()
                for (fi in 0 until uvMap.faceCount) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    for (k in 0 until cnt) {
                        val a = uvMap.faceUvIndices[off + k]
                        val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                        if (a < 0 || b < 0) continue
                        val mu = (uvMap.uvCoords[a * 2] + uvMap.uvCoords[b * 2]) * 0.5f
                        val mv = (uvMap.uvCoords[a * 2 + 1] + uvMap.uvCoords[b * 2 + 1]) * 0.5f
                        if (inBox(uvMap.uvCoords[a * 2], uvMap.uvCoords[a * 2 + 1]) ||
                            inBox(uvMap.uvCoords[b * 2], uvMap.uvCoords[b * 2 + 1]) ||
                            inBox(mu, mv)
                        ) {
                            next.add(UvSelectionState.uvEdgeKey(a, b))
                        }
                    }
                }
                base.copy(selectedUvEdges = next)
            }
            UvSelectionMode.FACE -> {
                val next = base.selectedFaces.toMutableSet()
                for (fi in 0 until uvMap.faceCount) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    if (cnt < 3) continue
                    var anyIn = false; var cu = 0f; var cv = 0f; var valid = true
                    for (k in 0 until cnt) {
                        val ui = uvMap.faceUvIndices[off + k]
                        if (ui < 0) { valid = false; break }
                        val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
                        cu += u; cv += v
                        if (inBox(u, v)) anyIn = true
                    }
                    if (valid && (anyIn || inBox(cu / cnt, cv / cnt))) next.add(fi)
                }
                base.copy(selectedFaces = next)
            }
            UvSelectionMode.ISLAND -> {
                val next = base.selectedIslandIds.toMutableSet()
                for (isl in uvMap.islands) {
                    if (isl.maxU >= minU && isl.minU <= maxU && isl.maxV >= minV && isl.minV <= maxV) {
                        next.add(isl.id)
                    }
                }
                base.copy(selectedIslandIds = next)
            }
        }
    }

    fun lassoSelect(
        uvMap: UvMapData,
        polygon: List<Pair<Float, Float>>,
        current: UvSelectionState,
        additive: Boolean = false
    ): UvSelectionState {
        if (polygon.size < 3) return current
        val base = if (additive) current else UvSelectionState(mode = current.mode)
        val offsets = uvMap.buildFaceOffsets()

        return when (current.mode) {
            UvSelectionMode.VERTEX -> {
                val next = base.selectedUvVertices.toMutableSet()
                for (ui in 0 until uvMap.uvVertexCount) {
                    if (pointInPolygon(uvMap.uvCoords[ui * 2], uvMap.uvCoords[ui * 2 + 1], polygon)) next.add(ui)
                }
                base.copy(selectedUvVertices = next)
            }
            UvSelectionMode.EDGE -> {
                val next = base.selectedUvEdges.toMutableSet()
                for (fi in 0 until uvMap.faceCount) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    for (k in 0 until cnt) {
                        val a = uvMap.faceUvIndices[off + k]
                        val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                        if (a < 0 || b < 0) continue
                        val mu = (uvMap.uvCoords[a * 2] + uvMap.uvCoords[b * 2]) * 0.5f
                        val mv = (uvMap.uvCoords[a * 2 + 1] + uvMap.uvCoords[b * 2 + 1]) * 0.5f
                        if (pointInPolygon(mu, mv, polygon)) next.add(UvSelectionState.uvEdgeKey(a, b))
                    }
                }
                base.copy(selectedUvEdges = next)
            }
            UvSelectionMode.FACE -> {
                val next = base.selectedFaces.toMutableSet()
                for (fi in 0 until uvMap.faceCount) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    if (cnt < 3) continue
                    var cu = 0f; var cv = 0f; var valid = true
                    for (k in 0 until cnt) {
                        val ui = uvMap.faceUvIndices[off + k]
                        if (ui < 0) { valid = false; break }
                        cu += uvMap.uvCoords[ui * 2]; cv += uvMap.uvCoords[ui * 2 + 1]
                    }
                    if (valid && pointInPolygon(cu / cnt, cv / cnt, polygon)) next.add(fi)
                }
                base.copy(selectedFaces = next)
            }
            UvSelectionMode.ISLAND -> {
                val next = base.selectedIslandIds.toMutableSet()
                for (isl in uvMap.islands) {
                    val hit = pointInPolygon(isl.centerU, isl.centerV, polygon) ||
                        isl.uvVertexIndices.any { ui ->
                            pointInPolygon(uvMap.uvCoords[ui * 2], uvMap.uvCoords[ui * 2 + 1], polygon)
                        }
                    if (hit) next.add(isl.id)
                }
                base.copy(selectedIslandIds = next)
            }
        }
    }

    fun selectAll(uvMap: UvMapData, mode: UvSelectionMode): UvSelectionState = when (mode) {
        UvSelectionMode.VERTEX -> UvSelectionState(mode, selectedUvVertices = (0 until uvMap.uvVertexCount).toSet())
        UvSelectionMode.EDGE -> {
            val edges = LinkedHashSet<Long>()
            val offsets = uvMap.buildFaceOffsets()
            for (fi in 0 until uvMap.faceCount) {
                val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                for (k in 0 until cnt) {
                    val a = uvMap.faceUvIndices[off + k]
                    val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                    if (a >= 0 && b >= 0) edges.add(UvSelectionState.uvEdgeKey(a, b))
                }
            }
            UvSelectionState(mode, selectedUvEdges = edges)
        }
        UvSelectionMode.FACE -> UvSelectionState(mode, selectedFaces = (0 until uvMap.faceCount).toSet())
        UvSelectionMode.ISLAND -> UvSelectionState(mode, selectedIslandIds = uvMap.islands.mapTo(LinkedHashSet()) { it.id })
    }

    fun clearSelection(mode: UvSelectionMode): UvSelectionState = UvSelectionState(mode = mode)

    fun invertSelection(uvMap: UvMapData, current: UvSelectionState): UvSelectionState = when (current.mode) {
        UvSelectionMode.VERTEX -> current.copy(
            selectedUvVertices = (0 until uvMap.uvVertexCount).filterTo(LinkedHashSet()) { it !in current.selectedUvVertices }
        )
        UvSelectionMode.EDGE -> {
            val all = selectAll(uvMap, UvSelectionMode.EDGE).selectedUvEdges
            current.copy(selectedUvEdges = all.filterTo(LinkedHashSet()) { it !in current.selectedUvEdges })
        }
        UvSelectionMode.FACE -> current.copy(
            selectedFaces = (0 until uvMap.faceCount).filterTo(LinkedHashSet()) { it !in current.selectedFaces }
        )
        UvSelectionMode.ISLAND -> current.copy(
            selectedIslandIds = uvMap.islands.map { it.id }.filterTo(LinkedHashSet()) { it !in current.selectedIslandIds }
        )
    }

    fun selectLinkedUvs(uvMap: UvMapData, current: UvSelectionState): UvSelectionState {
        val seedIds = resolveSelectedIslands(uvMap, current)
        if (seedIds.isEmpty()) return current
        val verts = LinkedHashSet<Int>()
        val faces = LinkedHashSet<Int>()
        for (isl in uvMap.islands) {
            if (isl.id in seedIds) {
                for (u in isl.uvVertexIndices) verts.add(u)
                for (f in isl.faceIndices) faces.add(f)
            }
        }
        return when (current.mode) {
            UvSelectionMode.VERTEX -> current.copy(selectedUvVertices = verts)
            UvSelectionMode.FACE -> current.copy(selectedFaces = faces)
            UvSelectionMode.ISLAND -> current.copy(selectedIslandIds = seedIds)
            UvSelectionMode.EDGE -> {
                val offsets = uvMap.buildFaceOffsets()
                val edges = LinkedHashSet<Long>()
                for (fi in faces) {
                    val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
                    for (k in 0 until cnt) {
                        val a = uvMap.faceUvIndices[off + k]
                        val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                        if (a >= 0 && b >= 0) edges.add(UvSelectionState.uvEdgeKey(a, b))
                    }
                }
                current.copy(selectedUvEdges = edges)
            }
        }
    }

    fun selectOverlappingUvs(mesh: EditableMesh, uvMap: UvMapData, includeIntentional: Boolean = false): UvSelectionState {
        val m = UVDistortionAnalyzer.analyze(mesh, uvMap)
        val faces = if (includeIntentional) m.overlappingFaces + m.intentionalOverlapFaces else m.overlappingFaces
        return UvSelectionState(mode = UvSelectionMode.FACE, selectedFaces = faces)
    }

    fun selectPinnedUvs(uvMap: UvMapData): UvSelectionState =
        UvSelectionState(mode = UvSelectionMode.VERTEX, selectedUvVertices = uvMap.pinnedUvVertices.toSet())

    fun selectDistortedUvs(mesh: EditableMesh, uvMap: UvMapData, stretchThreshold: Float = 1.45f): UvSelectionState {
        val m = UVDistortionAnalyzer.analyze(mesh, uvMap)
        val faces = LinkedHashSet<Int>()
        for (fi in m.perFaceStretch.indices) {
            if (m.perFaceStretch[fi] >= stretchThreshold || m.perFaceAngleDistortion[fi] >= 0.35f) {
                faces.add(fi)
            }
        }
        return UvSelectionState(mode = UvSelectionMode.FACE, selectedFaces = faces)
    }

    fun selectOutOfBoundsUvs(uvMap: UvMapData): UvSelectionState {
        val faces = LinkedHashSet<Int>()
        val offsets = uvMap.buildFaceOffsets()
        for (fi in 0 until uvMap.faceCount) {
            val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui < 0) continue
                val u = uvMap.uvCoords[ui * 2]; val v = uvMap.uvCoords[ui * 2 + 1]
                if (u < -1e-4f || u > 1f + 1e-4f || v < -1e-4f || v > 1f + 1e-4f) {
                    faces.add(fi); break
                }
            }
        }
        return UvSelectionState(mode = UvSelectionMode.FACE, selectedFaces = faces)
    }

    fun selectBoundaryUvs(uvMap: UvMapData): UvSelectionState {
        val edgeCount = HashMap<Long, Int>()
        val offsets = uvMap.buildFaceOffsets()
        for (fi in 0 until uvMap.faceCount) {
            val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
            if (cnt < 3) continue
            for (k in 0 until cnt) {
                val a = uvMap.faceUvIndices[off + k]
                val b = uvMap.faceUvIndices[off + (k + 1) % cnt]
                if (a >= 0 && b >= 0) {
                    val ek = UvSelectionState.uvEdgeKey(a, b)
                    edgeCount[ek] = (edgeCount[ek] ?: 0) + 1
                }
            }
        }
        val boundary = edgeCount.entries.filter { it.value == 1 }.mapTo(LinkedHashSet()) { it.key }
        return UvSelectionState(mode = UvSelectionMode.EDGE, selectedUvEdges = boundary)
    }

    fun syncFromMeshSelection(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedMeshVerts: Set<Int>,
        selectedMeshEdges: Set<Long>,
        selectedMeshFaces: Set<Int>,
        targetMode: UvSelectionMode
    ): UvSelectionState {
        val offsets = uvMap.buildFaceOffsets()
        val uvVerts = LinkedHashSet<Int>()
        val uvEdges = LinkedHashSet<Long>()
        val faces = LinkedHashSet<Int>(selectedMeshFaces.filter { it in 0 until uvMap.faceCount })

        for (fi in 0 until min(mesh.faces.size, uvMap.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui < 0) continue
                if (poly[k] in selectedMeshVerts || fi in faces) uvVerts.add(ui)
                val vNext = poly[(k + 1) % cnt]
                val uNext = uvMap.faceUvIndices[off + (k + 1) % cnt]
                if (uNext >= 0 && EditableMesh.edgeKey(poly[k], vNext) in selectedMeshEdges) {
                    uvEdges.add(UvSelectionState.uvEdgeKey(ui, uNext))
                }
            }
        }
        return when (targetMode) {
            UvSelectionMode.VERTEX -> UvSelectionState(targetMode, selectedUvVertices = uvVerts)
            UvSelectionMode.EDGE -> UvSelectionState(targetMode, selectedUvEdges = uvEdges)
            UvSelectionMode.FACE -> UvSelectionState(targetMode, selectedFaces = faces)
            UvSelectionMode.ISLAND -> {
                val ids = uvMap.islands.filter { isl ->
                    isl.faceIndices.any { it in faces } || isl.uvVertexIndices.any { it in uvVerts }
                }.mapTo(LinkedHashSet()) { it.id }
                UvSelectionState(targetMode, selectedIslandIds = ids)
            }
        }
    }

    fun syncToMeshSelection(
        mesh: EditableMesh,
        uvMap: UvMapData,
        uvSel: UvSelectionState
    ): Triple<Set<Int>, Set<Long>, Set<Int>> {
        val faces = resolveSelectedFaces(uvMap, uvSel)
        val uvVerts = resolveSelectedUvVertices(uvMap, uvSel)
        val meshVerts = LinkedHashSet<Int>()
        val meshEdges = LinkedHashSet<Long>()
        val offsets = uvMap.buildFaceOffsets()
        for (fi in 0 until min(mesh.faces.size, uvMap.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui in uvVerts || fi in faces) meshVerts.add(poly[k])
                val uNext = uvMap.faceUvIndices[off + (k + 1) % cnt]
                if (ui >= 0 && uNext >= 0 && UvSelectionState.uvEdgeKey(ui, uNext) in uvSel.selectedUvEdges) {
                    meshEdges.add(EditableMesh.edgeKey(poly[k], poly[(k + 1) % cnt]))
                }
            }
        }
        return Triple(meshVerts, meshEdges, faces)
    }

    private fun findFaceAt(uvMap: UvMapData, offsets: IntArray, u: Float, v: Float, pad: Float): Int {
        val polyPts = ArrayList<Pair<Float, Float>>(8)
        for (fi in 0 until uvMap.faceCount) {
            val off = offsets[fi]; val cnt = uvMap.faceUvCounts[fi]
            if (cnt < 3) continue
            polyPts.clear()
            var minU = Float.POSITIVE_INFINITY; var maxU = Float.NEGATIVE_INFINITY
            var minV = Float.POSITIVE_INFINITY; var maxV = Float.NEGATIVE_INFINITY
            var valid = true
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui < 0 || ui * 2 + 1 >= uvMap.uvCoords.size) { valid = false; break }
                val pu = uvMap.uvCoords[ui * 2]; val pv = uvMap.uvCoords[ui * 2 + 1]
                if (pu < minU) minU = pu; if (pu > maxU) maxU = pu
                if (pv < minV) minV = pv; if (pv > maxV) maxV = pv
                polyPts.add(pu to pv)
            }
            if (!valid) continue
            if (u < minU - pad * 0.25f || u > maxU + pad * 0.25f || v < minV - pad * 0.25f || v > maxV + pad * 0.25f) continue
            if (pointInPolygon(u, v, polyPts)) return fi
        }
        return -1
    }

    internal fun pointInPolygon(px: Float, py: Float, poly: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val xi = poly[i].first; val yi = poly[i].second
            val xj = poly[j].first; val yj = poly[j].second
            val intersect = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-12f) 1e-12f else it }) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    private fun pointToSegmentDistSq(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val abx = bx - ax; val aby = by - ay
        val apx = px - ax; val apy = py - ay
        val denom = abx * abx + aby * aby
        val t = if (denom > 1e-12f) ((apx * abx + apy * aby) / denom).coerceIn(0f, 1f) else 0f
        val cx = ax + abx * t - px
        val cy = ay + aby * t - py
        return cx * cx + cy * cy
    }
}

/**
 * Manual UV Transformation, Pinning, Snapping, Alignment, Relaxation, and Stretch Optimization Tools.
 */
object UVTransformTools {

    fun moveUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        deltaU: Float,
        deltaV: Float,
        respectPins: Boolean = false
    ): UvMapData {
        if (uvMap.uvVertexCount == 0) return uvMap
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val pinned = if (respectPins) uvMap.pinnedUvVertices.toHashSet() else emptySet()
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount || ui in pinned) continue
            coords[ui * 2] += deltaU
            coords[ui * 2 + 1] += deltaV
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun rotateUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        angleDeg: Float,
        pivotU: Float? = null,
        pivotV: Float? = null
    ): UvMapData {
        if (uvMap.uvVertexCount == 0 || abs(angleDeg) < 1e-5f) return uvMap
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val (cu, cv) = if (pivotU != null && pivotV != null) pivotU to pivotV
        else UVSelectionSystem.computeSelectionCentroid(uvMap, targets)
        val rad = Math.toRadians(angleDeg.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            val du = coords[ui * 2] - cu
            val dv = coords[ui * 2 + 1] - cv
            coords[ui * 2] = cu + du * c - dv * s
            coords[ui * 2 + 1] = cv + du * s + dv * c
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun scaleUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        scaleU: Float,
        scaleV: Float,
        pivotU: Float? = null,
        pivotV: Float? = null
    ): UvMapData {
        if (uvMap.uvVertexCount == 0) return uvMap
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val (cu, cv) = if (pivotU != null && pivotV != null) pivotU to pivotV
        else UVSelectionSystem.computeSelectionCentroid(uvMap, targets)
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            coords[ui * 2] = cu + (coords[ui * 2] - cu) * scaleU
            coords[ui * 2 + 1] = cv + (coords[ui * 2 + 1] - cv) * scaleV
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun scaleIslandsAroundCentroids(
        mesh: EditableMesh,
        uvMap: UvMapData,
        islandIds: Set<String>,
        scaleU: Float,
        scaleV: Float
    ): UvMapData {
        val ensured = if (uvMap.islands.isEmpty()) UVIslandManager.rebuildIslands(mesh, uvMap) else uvMap
        val coords = ensured.uvCoords.copyOf()
        for (isl in ensured.islands) {
            if (islandIds.isNotEmpty() && isl.id !in islandIds) continue
            val cu = isl.centerU; val cv = isl.centerV
            for (ui in isl.uvVertexIndices) {
                if (ui !in 0 until ensured.uvVertexCount) continue
                coords[ui * 2] = cu + (coords[ui * 2] - cu) * scaleU
                coords[ui * 2 + 1] = cv + (coords[ui * 2 + 1] - cv) * scaleV
            }
        }
        return UVIslandManager.rebuildIslands(mesh, ensured.copy(uvCoords = coords, revision = ensured.revision + 1))
    }

    fun mirrorUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        horizontal: Boolean,
        aroundUnitCenter: Boolean = false
    ): UvMapData {
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val (pu, pv) = if (aroundUnitCenter) 0.5f to 0.5f else UVSelectionSystem.computeSelectionCentroid(uvMap, targets)
        return scaleUvs(
            mesh, uvMap, targets,
            scaleU = if (horizontal) -1f else 1f,
            scaleV = if (horizontal) 1f else -1f,
            pivotU = pu, pivotV = pv
        )
    }

    fun flipIslands(
        mesh: EditableMesh,
        uvMap: UvMapData,
        islandIds: Set<String>,
        horizontal: Boolean = true
    ): UvMapData = scaleIslandsAroundCentroids(
        mesh, uvMap, islandIds,
        scaleU = if (horizontal) -1f else 1f,
        scaleV = if (horizontal) 1f else -1f
    )

    fun applyNumericTransform(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        transform: UvNumericTransform,
        useSelectionCentroid: Boolean = true
    ): UvMapData {
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val (pu, pv) = if (useSelectionCentroid) {
            UVSelectionSystem.computeSelectionCentroid(uvMap, targets)
        } else transform.pivotU to transform.pivotV
        val rad = Math.toRadians(transform.rotationDeg.toDouble())
        val c = cos(rad).toFloat(); val s = sin(rad).toFloat()
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            val du = (coords[ui * 2] - pu) * transform.scaleU
            val dv = (coords[ui * 2 + 1] - pv) * transform.scaleV
            coords[ui * 2] = pu + (du * c - dv * s) + transform.translateU
            coords[ui * 2 + 1] = pv + (du * s + dv * c) + transform.translateV
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun alignOrDistributeIslands(
        mesh: EditableMesh,
        uvMap: UvMapData,
        islandIds: Set<String>,
        mode: UvAlignMode
    ): UvMapData {
        val ensured = if (uvMap.islands.isEmpty()) UVIslandManager.rebuildIslands(mesh, uvMap) else uvMap
        val targets = if (islandIds.isNotEmpty()) ensured.islands.filter { it.id in islandIds } else ensured.islands
        if (targets.size < 2 && (mode == UvAlignMode.DISTRIBUTE_H || mode == UvAlignMode.DISTRIBUTE_V)) return ensured
        if (targets.isEmpty()) return ensured

        val coords = ensured.uvCoords.copyOf()
        fun shiftIsland(isl: UvIslandInfo, du: Float, dv: Float) {
            for (ui in isl.uvVertexIndices) {
                coords[ui * 2] += du
                coords[ui * 2 + 1] += dv
            }
        }

        val gMinU = targets.minOf { it.minU }
        val gMaxU = targets.maxOf { it.maxU }
        val gMinV = targets.minOf { it.minV }
        val gMaxV = targets.maxOf { it.maxV }
        val gCenterU = (gMinU + gMaxU) * 0.5f
        val gCenterV = (gMinV + gMaxV) * 0.5f

        when (mode) {
            UvAlignMode.LEFT -> for (i in targets) shiftIsland(i, gMinU - i.minU, 0f)
            UvAlignMode.RIGHT -> for (i in targets) shiftIsland(i, gMaxU - i.maxU, 0f)
            UvAlignMode.BOTTOM -> for (i in targets) shiftIsland(i, 0f, gMinV - i.minV)
            UvAlignMode.TOP -> for (i in targets) shiftIsland(i, 0f, gMaxV - i.maxV)
            UvAlignMode.CENTER_H -> for (i in targets) shiftIsland(i, gCenterU - i.centerU, 0f)
            UvAlignMode.CENTER_V -> for (i in targets) shiftIsland(i, 0f, gCenterV - i.centerV)
            UvAlignMode.DISTRIBUTE_H -> {
                val sorted = targets.sortedBy { it.centerU }
                val totalW = sorted.sumOf { it.width.toDouble() }.toFloat()
                val span = (sorted.last().maxU - sorted.first().minU).coerceAtLeast(totalW)
                val gap = (span - totalW) / (sorted.size - 1).coerceAtLeast(1)
                var cursor = sorted.first().minU
                for (i in sorted) {
                    shiftIsland(i, cursor - i.minU, 0f)
                    cursor += i.width + gap
                }
            }
            UvAlignMode.DISTRIBUTE_V -> {
                val sorted = targets.sortedBy { it.centerV }
                val totalH = sorted.sumOf { it.height.toDouble() }.toFloat()
                val span = (sorted.last().maxV - sorted.first().minV).coerceAtLeast(totalH)
                val gap = (span - totalH) / (sorted.size - 1).coerceAtLeast(1)
                var cursor = sorted.first().minV
                for (i in sorted) {
                    shiftIsland(i, 0f, cursor - i.minV)
                    cursor += i.height + gap
                }
            }
        }
        return UVIslandManager.rebuildIslands(mesh, ensured.copy(uvCoords = coords, revision = ensured.revision + 1))
    }

    fun snapToGrid(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        subdivisions: Int = 16
    ): UvMapData {
        val step = 1f / subdivisions.coerceIn(2, 256).toFloat()
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            coords[ui * 2] = (round(coords[ui * 2] / step) * step)
            coords[ui * 2 + 1] = (round(coords[ui * 2 + 1] / step) * step)
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun snapToPixels(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        texWidth: Int = uvMap.textureWidth,
        texHeight: Int = uvMap.textureHeight
    ): UvMapData {
        val w = texWidth.coerceIn(16, 8192).toFloat()
        val h = texHeight.coerceIn(16, 8192).toFloat()
        val targets = selectedUvVerts.ifEmpty { (0 until uvMap.uvVertexCount).toSet() }
        val coords = uvMap.uvCoords.copyOf()
        for (ui in targets) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            coords[ui * 2] = round(coords[ui * 2] * w) / w
            coords[ui * 2 + 1] = round(coords[ui * 2 + 1] * h) / h
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun pinVertices(uvMap: UvMapData, uvVerts: Set<Int>): UvMapData {
        val set = uvMap.pinnedUvVertices.toMutableSet()
        for (ui in uvVerts) if (ui in 0 until uvMap.uvVertexCount) set.add(ui)
        return uvMap.copy(pinnedUvVertices = set.sorted().toIntArray(), revision = uvMap.revision + 1)
    }

    fun unpinVertices(uvMap: UvMapData, uvVerts: Set<Int>): UvMapData {
        if (uvVerts.isEmpty()) return uvMap.copy(pinnedUvVertices = IntArray(0), revision = uvMap.revision + 1)
        val set = uvMap.pinnedUvVertices.filterTo(ArrayList()) { it !in uvVerts }
        return uvMap.copy(pinnedUvVertices = set.toIntArray(), revision = uvMap.revision + 1)
    }

    /**
     * Edge-length weighted Laplacian UV relaxation.
     * Strictly preserves pinned UV vertices AND anchors island outer boundaries lightly so
     * islands do not shrink to a point during smoothing.
     */
    fun relaxUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int> = emptySet(),
        iterations: Int = 8,
        strength: Float = 0.4f,
        lockBoundary: Boolean = true
    ): UvMapData {
        val n = uvMap.uvVertexCount
        if (n == 0) return uvMap
        val offsets = uvMap.buildFaceOffsets()
        val adj = Array(n) { ArrayList<Pair<Int, Float>>(6) }
        val edgeUse = HashMap<Long, Int>()

        for (fi in 0 until min(mesh.faces.size, uvMap.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            if (cnt < 3) continue
            for (k in 0 until cnt) {
                val ua = uvMap.faceUvIndices[off + k]
                val ub = uvMap.faceUvIndices[off + (k + 1) % cnt]
                if (ua !in 0 until n || ub !in 0 until n || ua == ub) continue
                val ek = UvSelectionState.uvEdgeKey(ua, ub)
                edgeUse[ek] = (edgeUse[ek] ?: 0) + 1
                val pa = mesh.vertices[poly[k]]
                val pb = mesh.vertices[poly[(k + 1) % cnt]]
                val len3D = (pb - pa).length().coerceAtLeast(1e-4f)
                val w = 1f / len3D
                adj[ua].add(ub to w)
                adj[ub].add(ua to w)
            }
        }

        val boundaryVerts = HashSet<Int>()
        if (lockBoundary) {
            for ((ek, count) in edgeUse) {
                if (count == 1) {
                    boundaryVerts.add(UvSelectionState.uvEdgeA(ek))
                    boundaryVerts.add(UvSelectionState.uvEdgeB(ek))
                }
            }
        }

        val pinned = uvMap.pinnedUvVertices.toHashSet()
        val activeSet = if (selectedUvVerts.isNotEmpty()) selectedUvVerts else (0 until n).toSet()
        val coords = uvMap.uvCoords.copyOf()
        val next = coords.copyOf()
        val alpha = strength.coerceIn(0.02f, 0.85f)

        repeat(iterations.coerceIn(1, 50)) {
            for (ui in activeSet) {
                if (ui !in 0 until n || ui in pinned) continue
                val isBnd = ui in boundaryVerts
                if (isBnd && lockBoundary) continue
                val nbs = adj[ui]
                if (nbs.isEmpty()) continue
                var su = 0.0; var sv = 0.0; var sw = 0.0
                for ((nb, w) in nbs) {
                    val u = coords[nb * 2]; val v = coords[nb * 2 + 1]
                    if (u.isFinite() && v.isFinite()) {
                        su += u * w; sv += v * w; sw += w
                    }
                }
                if (sw > 1e-8) {
                    val tu = (su / sw).toFloat()
                    val tv = (sv / sw).toFloat()
                    next[ui * 2] = coords[ui * 2] + (tu - coords[ui * 2]) * alpha
                    next[ui * 2 + 1] = coords[ui * 2 + 1] + (tv - coords[ui * 2 + 1]) * alpha
                }
            }
            next.copyInto(coords)
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    /**
     * Iterative stretch-minimizing optimization (respects pinned vertices).
     * Nudges each free interior & boundary vertex toward the optimal local target that matches
     * 3D edge lengths relative to the island's global UV/3D scale factor.
     */
    fun optimizeUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int> = emptySet(),
        iterations: Int = 10
    ): UvMapData {
        val ensured = UVIslandManager.rebuildIslands(mesh, uvMap)
        val n = ensured.uvVertexCount
        if (n == 0) return ensured
        val offsets = ensured.buildFaceOffsets()
        val pinned = ensured.pinnedUvVertices.toHashSet()
        val activeSet = if (selectedUvVerts.isNotEmpty()) selectedUvVerts else (0 until n).toSet()
        val coords = ensured.uvCoords.copyOf()

        // Map each UV vertex to its island's ideal UV/3D ratio
        val vertScale = FloatArray(n) { 1f }
        for (isl in ensured.islands) {
            val s = if (isl.area3D > 1e-8f && isl.areaUv > 1e-10f) sqrt(isl.areaUv / isl.area3D) else 1f
            for (ui in isl.uvVertexIndices) if (ui in 0 until n) vertScale[ui] = s
        }

        // Collect unique 3D-to-UV spring edges
        val springs = Array(n) { ArrayList<Pair<Int, Float>>(6) }
        for (fi in 0 until min(mesh.faces.size, ensured.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, ensured.faceUvCounts[fi])
            if (cnt < 3) continue
            for (k in 0 until cnt) {
                val ua = ensured.faceUvIndices[off + k]
                val ub = ensured.faceUvIndices[off + (k + 1) % cnt]
                if (ua !in 0 until n || ub !in 0 until n || ua == ub) continue
                val rest3D = (mesh.vertices[poly[(k + 1) % cnt]] - mesh.vertices[poly[k]]).length()
                val targetLenUv = (rest3D * vertScale[ua]).coerceAtLeast(1e-5f)
                springs[ua].add(ub to targetLenUv)
                springs[ub].add(ua to targetLenUv)
            }
        }

        val accU = FloatArray(n)
        val accV = FloatArray(n)
        val accW = FloatArray(n)

        repeat(iterations.coerceIn(1, 30)) {
            accU.fill(0f); accV.fill(0f); accW.fill(0f)
            for (ui in activeSet) {
                if (ui !in 0 until n || ui in pinned) continue
                val u0 = coords[ui * 2]; val v0 = coords[ui * 2 + 1]
                for ((nb, targetLen) in springs[ui]) {
                    val du = u0 - coords[nb * 2]
                    val dv = v0 - coords[nb * 2 + 1]
                    val curLen = sqrt(du * du + dv * dv).coerceAtLeast(1e-6f)
                    val desiredU = coords[nb * 2] + du * (targetLen / curLen)
                    val desiredV = coords[nb * 2 + 1] + dv * (targetLen / curLen)
                    accU[ui] += desiredU
                    accV[ui] += desiredV
                    accW[ui] += 1f
                }
            }
            for (ui in activeSet) {
                if (ui !in 0 until n || ui in pinned) continue
                val w = accW[ui]
                if (w > 0f) {
                    val tu = accU[ui] / w
                    val tv = accV[ui] / w
                    coords[ui * 2] = coords[ui * 2] + (tu - coords[ui * 2]) * 0.32f
                    coords[ui * 2 + 1] = coords[ui * 2 + 1] + (tv - coords[ui * 2 + 1]) * 0.32f
                }
            }
        }
        return UVIslandManager.rebuildIslands(mesh, ensured.copy(uvCoords = coords, revision = ensured.revision + 1))
    }
}

/**
 * Symmetrical UV Mapping & Mirroring System.
 */
object UVSymmetrySystem {

    /**
     * Copies UV layout from the positive side of [axis] to the negative side, mirrored across U = [mirrorCenterU].
     * When [overlapMirrored] is true, marks the affected islands as intentional mirrored overlaps so
     * validation warns gently without ever deleting or auto-separating them destructively.
     */
    fun matchLeftRightUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        axis: UvSymmetryAxis = UvSymmetryAxis.X,
        mirrorCenterU: Float = 0.5f,
        overlapMirrored: Boolean = false
    ): UvMapData {
        val fCount = min(mesh.faces.size, uvMap.faceCount)
        if (fCount == 0 || uvMap.uvVertexCount == 0) return uvMap

        val offsets = uvMap.buildFaceOffsets()
        val centroids = Array(fCount) { fi ->
            val poly = mesh.faces[fi]
            var x = 0f; var y = 0f; var z = 0f
            for (v in poly) { x += mesh.vertices[v].x; y += mesh.vertices[v].y; z += mesh.vertices[v].z }
            val inv = 1f / poly.size.coerceAtLeast(1)
            Vec3(x * inv, y * inv, z * inv)
        }

        // Compute mesh center along symmetry axis
        var minA = Float.POSITIVE_INFINITY; var maxA = Float.NEGATIVE_INFINITY
        for (v in mesh.vertices) {
            val a = axisVal(v, axis)
            if (a < minA) minA = a; if (a > maxA) maxA = a
        }
        val midA = (minA + maxA) * 0.5f
        val tol = ((maxA - minA) * 0.08f).coerceAtLeast(0.02f)
        val tol2 = tol * tol

        val coords = uvMap.uvCoords.copyOf()
        val mirroredFaces = HashSet<Int>()

        for (fi in 0 until fCount) {
            val c = centroids[fi]
            if (axisVal(c, axis) <= midA + 1e-4f) continue
            val target = mirrorVec(c, axis, midA)
            var bestNeg = -1; var bestD2 = tol2
            for (fj in 0 until fCount) {
                if (fj == fi) continue
                val d = centroids[fj] - target
                val d2 = d.x * d.x + d.y * d.y + d.z * d.z
                if (d2 < bestD2) { bestD2 = d2; bestNeg = fj }
            }
            if (bestNeg < 0) continue

            val polyPos = mesh.faces[fi]
            val polyNeg = mesh.faces[bestNeg]
            if (polyPos.size != polyNeg.size) continue
            val offPos = offsets[fi]
            val offNeg = offsets[bestNeg]

            for (kn in polyNeg.indices) {
                val uNeg = uvMap.faceUvIndices[offNeg + kn]
                if (uNeg !in 0 until uvMap.uvVertexCount) continue
                val pMir = mirrorVec(mesh.vertices[polyNeg[kn]], axis, midA)
                var bestKp = 0; var bestVd = Float.POSITIVE_INFINITY
                for (kp in polyPos.indices) {
                    val dd = mesh.vertices[polyPos[kp]] - pMir
                    val d2 = dd.x * dd.x + dd.y * dd.y + dd.z * dd.z
                    if (d2 < bestVd) { bestVd = d2; bestKp = kp }
                }
                val uPos = uvMap.faceUvIndices[offPos + bestKp]
                if (uPos !in 0 until uvMap.uvVertexCount) continue
                val srcU = uvMap.uvCoords[uPos * 2]
                val srcV = uvMap.uvCoords[uPos * 2 + 1]
                coords[uNeg * 2] = if (overlapMirrored) srcU else (mirrorCenterU * 2f - srcU)
                coords[uNeg * 2 + 1] = srcV
            }
            mirroredFaces.add(bestNeg)
            if (overlapMirrored) mirroredFaces.add(fi)
        }

        val rebuilt = UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
        val intentional = if (overlapMirrored) {
            rebuilt.intentionalOverlapIslandIds + rebuilt.islands.filter { isl ->
                isl.faceIndices.any { it in mirroredFaces }
            }.map { it.id }
        } else rebuilt.intentionalOverlapIslandIds

        return rebuilt.copy(intentionalOverlapIslandIds = intentional)
    }

    /**
     * Generates intentional overlapping mirrored UVs for selected islands by stamping their
     * mirrored twin across U = 0.5 or directly stacking symmetric halves for texture reuse.
     */
    fun generateMirroredIslandUvs(
        mesh: EditableMesh,
        uvMap: UvMapData,
        axis: UvSymmetryAxis = UvSymmetryAxis.X,
        markIntentionalOverlap: Boolean = true
    ): UvMapData = matchLeftRightUvs(
        mesh = mesh,
        uvMap = uvMap,
        axis = axis,
        mirrorCenterU = 0.5f,
        overlapMirrored = markIntentionalOverlap
    )

    fun applySymmetricalMove(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        deltaU: Float,
        deltaV: Float,
        axis: UvSymmetryAxis = UvSymmetryAxis.X
    ): UvMapData {
        val sym = findSymmetricUvVertices(mesh, uvMap, selectedUvVerts, axis)
        val coords = uvMap.uvCoords.copyOf()
        for (ui in selectedUvVerts) {
            if (ui !in 0 until uvMap.uvVertexCount) continue
            coords[ui * 2] += deltaU
            coords[ui * 2 + 1] += deltaV
        }
        for (ui in sym) {
            if (ui in selectedUvVerts || ui !in 0 until uvMap.uvVertexCount) continue
            coords[ui * 2] -= deltaU
            coords[ui * 2 + 1] += deltaV
        }
        return UVIslandManager.rebuildIslands(mesh, uvMap.copy(uvCoords = coords, revision = uvMap.revision + 1))
    }

    fun findSymmetricUvVertices(
        mesh: EditableMesh,
        uvMap: UvMapData,
        selectedUvVerts: Set<Int>,
        axis: UvSymmetryAxis = UvSymmetryAxis.X
    ): Set<Int> {
        if (selectedUvVerts.isEmpty() || mesh.vertices.isEmpty()) return emptySet()
        var minA = Float.POSITIVE_INFINITY; var maxA = Float.NEGATIVE_INFINITY
        for (v in mesh.vertices) {
            val a = axisVal(v, axis)
            if (a < minA) minA = a; if (a > maxA) maxA = a
        }
        val midA = (minA + maxA) * 0.5f
        val tol = ((maxA - minA) * 0.04f).coerceAtLeast(0.01f)
        val tol2 = tol * tol

        // Map UV vertex -> representative 3D vertex
        val offsets = uvMap.buildFaceOffsets()
        val uvToMesh = IntArray(uvMap.uvVertexCount) { -1 }
        val meshToUv = HashMap<Int, MutableList<Int>>()
        for (fi in 0 until min(mesh.faces.size, uvMap.faceCount)) {
            val poly = mesh.faces[fi]
            val off = offsets[fi]
            val cnt = min(poly.size, uvMap.faceUvCounts[fi])
            for (k in 0 until cnt) {
                val ui = uvMap.faceUvIndices[off + k]
                if (ui in 0 until uvMap.uvVertexCount) {
                    if (uvToMesh[ui] < 0) uvToMesh[ui] = poly[k]
                    meshToUv.getOrPut(poly[k]) { ArrayList(2) }.add(ui)
                }
            }
        }

        val out = LinkedHashSet<Int>()
        for (ui in selectedUvVerts) {
            val mv = uvToMesh.getOrElse(ui) { -1 }
            if (mv !in mesh.vertices.indices) continue
            val mir = mirrorVec(mesh.vertices[mv], axis, midA)
            var bestV = -1; var bestD2 = tol2
            for (j in mesh.vertices.indices) {
                val d = mesh.vertices[j] - mir
                val d2 = d.x * d.x + d.y * d.y + d.z * d.z
                if (d2 < bestD2) { bestD2 = d2; bestV = j }
            }
            if (bestV >= 0) {
                meshToUv[bestV]?.let { out.addAll(it) }
            }
        }
        return out
    }

    private fun axisVal(v: Vec3, axis: UvSymmetryAxis): Float = when (axis) {
        UvSymmetryAxis.X -> v.x
        UvSymmetryAxis.Y -> v.y
        UvSymmetryAxis.Z -> v.z
    }

    private fun mirrorVec(v: Vec3, axis: UvSymmetryAxis, mid: Float): Vec3 = when (axis) {
        UvSymmetryAxis.X -> Vec3(mid * 2f - v.x, v.y, v.z)
        UvSymmetryAxis.Y -> Vec3(v.x, mid * 2f - v.y, v.z)
        UvSymmetryAxis.Z -> Vec3(v.x, v.y, mid * 2f - v.z)
    }
}
