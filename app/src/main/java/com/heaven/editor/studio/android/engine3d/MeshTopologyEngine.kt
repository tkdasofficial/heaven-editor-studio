package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.EditSelectionMode
import kotlin.math.*

/**
 * Advanced Geometry Construction & Topology Operations Engine (Part 3).
 * Loop Cut, Knife Cut, Bisect, Bridge Edge Loops, Fill, Grid Fill, Poke Faces,
 * Spin, Screw/Revolve, Edge/Vertex/Face Slide, Edge Offset, Creases, Loop Removal,
 * Edge/Vertex/Face Dissolve, Triangulate, Quadrangulate, Consistent Normals, Cleanup.
 */
object MeshTopologyEngine {

    fun loopCut(
        mesh: EditableMesh,
        startEdge: Long,
        cuts: Int = 1,
        slideFactor: Float = 0f
    ): Pair<EditableMesh, Set<Long>> {
        val ringEdges = MeshSelectionEngine.selectEdgeRing(mesh, startEdge)
        if (ringEdges.isEmpty()) return mesh.copy() to emptySet()

        val cCount = cuts.coerceIn(1, 8)
        val slide = slideFactor.coerceIn(-0.45f, 0.45f)
        val out = mesh.copy()
        val ringSplitMap = HashMap<Long, IntArray>(ringEdges.size)

        // Create cut vertices along each edge in the ring
        for (ek in ringEdges) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            val pa = out.vertices[a]
            val pb = out.vertices[b]
            val pts = IntArray(cCount) { k ->
                val t = ((k + 1).toFloat() / (cCount + 1) + slide).coerceIn(0.05f, 0.95f)
                val p = pa + (pb - pa) * t
                val uv = if (out.uvs.size > max(a, b)) {
                    (out.uvs[a].first + (out.uvs[b].first - out.uvs[a].first) * t) to
                        (out.uvs[a].second + (out.uvs[b].second - out.uvs[a].second) * t)
                } else null
                out.addVertex(p, uv, out.vertexColors.getOrNull(a))
            }
            ringSplitMap[ek] = pts
        }

        val newFaces = ArrayList<IntArray>(out.faces.size + ringEdges.size * cCount)
        val newLoopEdges = LinkedHashSet<Long>()

        for (poly in out.faces) {
            if (poly.size == 4) {
                var splitSideIdx = -1
                for (i in 0 until 4) {
                    val ek = EditableMesh.edgeKey(poly[i], poly[(i + 1) % 4])
                    val opp = EditableMesh.edgeKey(poly[(i + 2) % 4], poly[(i + 3) % 4])
                    if (ek in ringSplitMap && opp in ringSplitMap) {
                        splitSideIdx = i
                        break
                    }
                }
                if (splitSideIdx >= 0) {
                    val a = poly[splitSideIdx]
                    val b = poly[(splitSideIdx + 1) % 4]
                    val c = poly[(splitSideIdx + 2) % 4]
                    val d = poly[(splitSideIdx + 3) % 4]
                    val ekAB = EditableMesh.edgeKey(a, b)
                    val ekCD = EditableMesh.edgeKey(c, d)
                    val sAB = ringSplitMap[ekAB]!!
                    val sDC = ringSplitMap[ekCD]!!
                    val abOrdered = if (EditableMesh.edgeA(ekAB) == a) sAB else sAB.reversedArray()
                    val dcOrdered = if (EditableMesh.edgeA(ekCD) == d) sDC else sDC.reversedArray()

                    var prevTop = a
                    var prevBot = d
                    for (k in 0 until cCount) {
                        val curTop = abOrdered[k]
                        val curBot = dcOrdered[k]
                        newFaces.add(intArrayOf(prevTop, curTop, curBot, prevBot))
                        newLoopEdges.add(EditableMesh.edgeKey(curTop, curBot))
                        prevTop = curTop
                        prevBot = curBot
                    }
                    newFaces.add(intArrayOf(prevTop, b, c, prevBot))
                    continue
                }
            }
            // Also handle boundary/triangle faces touching a cut edge by inserting midpoint vertices on polygon
            val rebuilt = ArrayList<Int>(poly.size + cCount * 2)
            for (i in poly.indices) {
                val u = poly[i]; val v = poly[(i + 1) % poly.size]
                rebuilt.add(u)
                val ek = EditableMesh.edgeKey(u, v)
                ringSplitMap[ek]?.let { arr ->
                    val ordered = if (EditableMesh.edgeA(ek) == u) arr else arr.reversedArray()
                    for (m in ordered) rebuilt.add(m)
                }
            }
            newFaces.add(rebuilt.toIntArray())
        }

        out.faces.clear()
        out.faces.addAll(newFaces)
        out.recomputeNormals()
        return out to newLoopEdges
    }

    /**
     * Knife Tool: cuts all polygons intersected by a 3D plane without deleting either side.
     */
    fun knifeCutPlane(mesh: EditableMesh, planeOrigin: Vec3, planeNormal: Vec3): EditableMesh {
        val n = planeNormal.normalized()
        val dists = FloatArray(mesh.vertices.size) { i -> (mesh.vertices[i] - planeOrigin).dot(n) }
        val out = mesh.copy()
        val edgeCutMap = HashMap<Long, Int>()
        val resultFaces = ArrayList<IntArray>(mesh.faces.size + 16)

        fun getCutVertex(a: Int, b: Int): Int {
            val ek = EditableMesh.edgeKey(a, b)
            edgeCutMap[ek]?.let { return it }
            val da = dists[a]; val db = dists[b]
            val t = (da / (da - db)).coerceIn(0.01f, 0.99f)
            val p = out.vertices[a] + (out.vertices[b] - out.vertices[a]) * t
            val idx = out.addVertex(p, out.uvs.getOrNull(a), out.vertexColors.getOrNull(a))
            edgeCutMap[ek] = idx
            return idx
        }

        for (poly in mesh.faces) {
            if (poly.size < 3) continue
            val front = ArrayList<Int>(poly.size + 1)
            val back = ArrayList<Int>(poly.size + 1)
            var hasPos = false; var hasNeg = false
            for (v in poly) {
                if (dists[v] > 1e-4f) hasPos = true
                if (dists[v] < -1e-4f) hasNeg = true
            }
            if (!hasPos || !hasNeg) {
                resultFaces.add(poly.copyOf())
                continue
            }
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                val da = dists[a]
                val db = dists[b]
                if (da >= -1e-4f) front.add(a)
                if (da <= 1e-4f) back.add(a)
                if ((da > 1e-4f && db < -1e-4f) || (da < -1e-4f && db > 1e-4f)) {
                    val mid = getCutVertex(a, b)
                    front.add(mid)
                    back.add(mid)
                }
            }
            if (front.distinct().size >= 3) resultFaces.add(front.toIntArray())
            if (back.distinct().size >= 3) resultFaces.add(back.toIntArray())
        }

        out.faces.clear()
        out.faces.addAll(resultFaces)
        out.recomputeNormals()
        return out
    }

    /**
     * Bisect Tool: slice mesh by plane, optionally clearing inner/outer half and filling planar cap.
     */
    fun bisectPlane(
        mesh: EditableMesh,
        planeOrigin: Vec3,
        planeNormal: Vec3,
        clearInner: Boolean = false,
        clearOuter: Boolean = true,
        fillCap: Boolean = true
    ): EditableMesh {
        val cut = knifeCutPlane(mesh, planeOrigin, planeNormal)
        val n = planeNormal.normalized()
        val kept = ArrayList<IntArray>()
        val boundaryPts = LinkedHashSet<Int>()

        for (fi in cut.faces.indices) {
            val poly = cut.faces[fi]
            val c = cut.faceCentroid(fi)
            val side = (c - planeOrigin).dot(n)
            val drop = (clearOuter && side > 1e-4f) || (clearInner && side < -1e-4f)
            if (!drop) {
                kept.add(poly)
                if (fillCap) {
                    for (v in poly) {
                        if (abs((cut.vertices[v] - planeOrigin).dot(n)) < 2e-3f) {
                            boundaryPts.add(v)
                        }
                    }
                }
            }
        }
        cut.faces.clear()
        cut.faces.addAll(kept)

        if (fillCap && boundaryPts.size >= 3) {
            val list = boundaryPts.toList()
            val c = list.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + cut.vertices[v] } * (1f / list.size)
            val capDir = if (clearOuter) n else n * -1f
            val sorted = MeshEditingEngine.sortPolygonPointsAroundNormal(list, cut.vertices, c, capDir)
            cut.faces.add(sorted.toIntArray())
        }
        return cleanupMesh(cut, weldThreshold = 0f)
    }

    fun bridgeEdgeLoops(mesh: EditableMesh, loopEdgesA: Set<Long>, loopEdgesB: Set<Long>): EditableMesh {
        val out = mesh.copy()
        fun extractOrderedVerts(edges: Set<Long>): List<Int> {
            val verts = edges.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.distinct()
            if (verts.size < 2) return verts
            val center = verts.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / verts.size)
            return MeshEditingEngine.sortPolygonPointsAroundNormal(verts, out.vertices, center, Vec3(0f, 1f, 0f))
        }
        val a = extractOrderedVerts(loopEdgesA)
        val b = extractOrderedVerts(loopEdgesB)
        return bridgeVertexSets(out, a, b)
    }

    fun bridgeVertexSets(mesh: EditableMesh, rawA: List<Int>, rawB: List<Int>): EditableMesh {
        val out = mesh.copy()
        val validA = rawA.filter { it in out.vertices.indices }.distinct()
        val validB = rawB.filter { it in out.vertices.indices }.distinct()
        if (validA.size < 2 || validB.size < 2) return out
        val ca = validA.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / validA.size)
        val cb = validB.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / validB.size)
        val axis = (cb - ca).let { if (it.length() > 1e-4f) it.normalized() else Vec3(0f, 1f, 0f) }
        val a = MeshEditingEngine.sortPolygonPointsAroundNormal(validA, out.vertices, ca, axis)
        val b = MeshEditingEngine.sortPolygonPointsAroundNormal(validB, out.vertices, cb, axis)

        // Align loop B start to closest vertex in loop A
        val startPos = out.vertices[a[0]]
        var bestIdx = 0
        var bestD = Float.MAX_VALUE
        for (i in b.indices) {
            val d = (out.vertices[b[i]] - startPos).length()
            if (d < bestD) { bestD = d; bestIdx = i }
        }
        val bAligned = List(b.size) { i -> b[(bestIdx + i) % b.size] }
        val maxLen = max(a.size, bAligned.size)
        for (i in 0 until maxLen) {
            val a0 = a[(i * a.size) / maxLen]
            val a1 = a[(((i + 1) * a.size) / maxLen) % a.size]
            val b0 = bAligned[(i * bAligned.size) / maxLen]
            val b1 = bAligned[(((i + 1) * bAligned.size) / maxLen) % bAligned.size]
            if (a0 != a1 && b0 != b1) {
                out.faces.add(intArrayOf(a0, a1, b1, b0))
            } else if (a0 != a1) {
                out.faces.add(intArrayOf(a0, a1, b0))
            } else if (b0 != b1) {
                out.faces.add(intArrayOf(a0, b1, b0))
            }
        }
        out.recomputeNormals()
        return out
    }

    fun fillHole(mesh: EditableMesh, edgeKeys: Set<Long>): EditableMesh {
        val verts = edgeKeys.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.distinct()
        return fillFromVertices(mesh, verts.toSet())
    }

    fun fillFromVertices(mesh: EditableMesh, vertIndices: Set<Int>): EditableMesh {
        val out = mesh.copy()
        val verts = vertIndices.filter { it in out.vertices.indices }.distinct()
        if (verts.size < 3) return out
        val center = verts.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / verts.size)
        var avgN = Vec3(0f, 0f, 0f)
        for (v in verts) avgN += out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
        val sorted = MeshEditingEngine.sortPolygonPointsAroundNormal(
            verts,
            out.vertices,
            center,
            if (avgN.length() > 1e-4f) avgN.normalized() else Vec3(0f, 1f, 0f)
        )
        val poly = sorted.toIntArray()
        out.faces.add(poly)
        for (k in poly.indices) {
            out.looseEdges.remove(EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size]))
        }
        out.recomputeNormals()
        return out
    }

    fun gridFill(mesh: EditableMesh, edgeKeys: Set<Long>): EditableMesh {
        val verts = edgeKeys.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.distinct()
        return gridFillFromVertices(mesh, verts.toSet())
    }

    fun gridFillFromVertices(mesh: EditableMesh, vertIndices: Set<Int>): EditableMesh {
        val out = mesh.copy()
        val verts = vertIndices.filter { it in out.vertices.indices }.distinct()
        if (verts.size < 4) return fillFromVertices(out, verts.toSet())
        val center = verts.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / verts.size)
        var avgN = Vec3(0f, 0f, 0f)
        for (v in verts) avgN += out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
        val ring = MeshEditingEngine.sortPolygonPointsAroundNormal(
            verts,
            out.vertices,
            center,
            if (avgN.length() > 1e-4f) avgN.normalized() else Vec3(0f, 1f, 0f)
        )

        // Create inner shrunk ring + center hub for clean quad topology fill
        val innerRing = IntArray(ring.size) { i ->
            val p = out.vertices[ring[i]]
            out.addVertex(center + (p - center) * 0.5f, out.uvs.getOrNull(ring[i]), out.vertexColors.getOrNull(ring[i]))
        }
        val hub = out.addVertex(center)
        for (i in ring.indices) {
            val ni = (i + 1) % ring.size
            out.faces.add(intArrayOf(ring[i], ring[ni], innerRing[ni], innerRing[i]))
            out.looseEdges.remove(EditableMesh.edgeKey(ring[i], ring[ni]))
            if (ring.size % 2 == 0 && i % 2 == 0) {
                val n2 = (i + 2) % ring.size
                out.faces.add(intArrayOf(innerRing[i], innerRing[ni], innerRing[n2], hub))
            } else if (ring.size % 2 != 0) {
                out.faces.add(intArrayOf(innerRing[i], innerRing[ni], hub))
            }
        }
        out.recomputeNormals()
        return out
    }

    private fun connectVerticesInPlace(out: EditableMesh, vertA: Int, vertB: Int): Boolean {
        if (vertA !in out.vertices.indices || vertB !in out.vertices.indices || vertA == vertB) return false
        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            val ia = poly.indexOf(vertA)
            val ib = poly.indexOf(vertB)
            if (ia >= 0 && ib >= 0) {
                val diff = abs(ia - ib)
                if (diff <= 1 || diff == poly.size - 1) continue // Already connected by polygon edge
                val path1 = ArrayList<Int>(poly.size)
                var cur = ia
                while (true) {
                    path1.add(poly[cur])
                    if (cur == ib) break
                    cur = (cur + 1) % poly.size
                }
                val path2 = ArrayList<Int>(poly.size)
                cur = ib
                while (true) {
                    path2.add(poly[cur])
                    if (cur == ia) break
                    cur = (cur + 1) % poly.size
                }
                if (path1.size >= 3 && path2.size >= 3) {
                    out.faces[fi] = path1.toIntArray()
                    out.faces.add(path2.toIntArray())
                    return true
                }
            }
        }
        return false
    }

    fun connectVertices(mesh: EditableMesh, vertA: Int, vertB: Int): EditableMesh {
        val out = mesh.copy()
        if (connectVerticesInPlace(out, vertA, vertB)) {
            out.recomputeNormals()
        }
        return out
    }

    fun connectSelection(mesh: EditableMesh, selection: MeshSelectionSet, mode: EditSelectionMode): EditableMesh {
        val cur = mesh.copy()
        when (mode) {
            EditSelectionMode.VERTEX -> {
                val verts = selection.resolvedVertices(cur, EditSelectionMode.VERTEX).toList()
                if (verts.size < 2) return cur
                var connectedAny = false
                for (i in 0 until verts.size) {
                    for (j in i + 1 until verts.size) {
                        if (connectVerticesInPlace(cur, verts[i], verts[j])) {
                            connectedAny = true
                        }
                    }
                }
                if (connectedAny) {
                    cur.recomputeNormals()
                } else {
                    for (i in 0 until verts.size - 1) {
                        cur.looseEdges.add(EditableMesh.edgeKey(verts[i], verts[i + 1]))
                    }
                }
            }
            EditSelectionMode.EDGE -> {
                val edges = selection.resolvedEdges(cur, EditSelectionMode.EDGE).toList()
                if (edges.size < 2) return cur
                // Subdivide each selected edge at midpoint and split shared faces across midpoints
                val midByEdge = HashMap<Long, Int>(edges.size)
                for (ek in edges) {
                    val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                    if (a !in cur.vertices.indices || b !in cur.vertices.indices) continue
                    val p = (cur.vertices[a] + cur.vertices[b]) * 0.5f
                    val uv = cur.uvs.getOrNull(a)?.let { uva ->
                        val uvb = cur.uvs.getOrNull(b) ?: uva
                        (uva.first + uvb.first) * 0.5f to (uva.second + uvb.second) * 0.5f
                    }
                    val col = cur.vertexColors.getOrNull(a)?.let { ca ->
                        val cb = cur.vertexColors.getOrNull(b) ?: ca
                        (ca + cb) * 0.5f
                    }
                    midByEdge[ek] = cur.addVertex(p, uv, col)
                }
                val newFaces = ArrayList<IntArray>(cur.faces.size + edges.size)
                for (poly in cur.faces) {
                    val expanded = ArrayList<Int>(poly.size + 2)
                    val faceMids = ArrayList<Int>(2)
                    for (k in poly.indices) {
                        val u = poly[k]; val v = poly[(k + 1) % poly.size]
                        expanded.add(u)
                        val mid = midByEdge[EditableMesh.edgeKey(u, v)]
                        if (mid != null) {
                            expanded.add(mid)
                            faceMids.add(mid)
                        }
                    }
                    if (faceMids.size == 2) {
                        val m0 = faceMids[0]; val m1 = faceMids[1]
                        val i0 = expanded.indexOf(m0); val i1 = expanded.indexOf(m1)
                        val pA = ArrayList<Int>(); var c = i0
                        while (true) { pA.add(expanded[c]); if (c == i1) break; c = (c + 1) % expanded.size }
                        val pB = ArrayList<Int>(); c = i1
                        while (true) { pB.add(expanded[c]); if (c == i0) break; c = (c + 1) % expanded.size }
                        if (pA.size >= 3 && pB.size >= 3) {
                            newFaces.add(pA.toIntArray())
                            newFaces.add(pB.toIntArray())
                        } else {
                            newFaces.add(expanded.toIntArray())
                        }
                    } else {
                        newFaces.add(expanded.toIntArray())
                    }
                }
                cur.faces.clear()
                cur.faces.addAll(newFaces)
                cur.recomputeNormals()
            }
            EditSelectionMode.FACE -> {
                val faces = selection.resolvedFaces(cur, EditSelectionMode.FACE)
                if (faces.size < 2) return cur
                // Poking selected faces and bridging adjacent edge midpoints simplifies/connects cleanly
                val verts = selection.resolvedVertices(cur, EditSelectionMode.FACE).toList()
                var changed = false
                for (i in 0 until verts.size) {
                    for (j in i + 1 until min(i + 3, verts.size)) {
                        if (connectVerticesInPlace(cur, verts[i], verts[j])) {
                            changed = true
                        }
                    }
                }
                if (changed) cur.recomputeNormals()
            }
        }
        return cur
    }

    fun unsubdivide(mesh: EditableMesh, iterations: Int = 1): EditableMesh {
        var cur = mesh.copy()
        repeat(iterations.coerceIn(1, 3)) {
            if (cur.faces.size < 4) return cur
            val vToF = cur.buildVertexToFaces()
            val adj = cur.buildVertexNeighbors()
            // Candidate grid centers: interior vertices surrounded by exactly 4 quad faces
            val candidates = ArrayList<Int>()
            for (v in cur.vertices.indices) {
                val fList = vToF[v]
                if (fList.size == 4 && adj[v].size == 4 && fList.all { cur.faces[it].size == 4 }) {
                    // Prefer face-center poles whose diagonal corners differ or lower valence exists
                    candidates.add(v)
                }
            }
            if (candidates.isEmpty()) {
                val q = quadrangulate(cur, maxNormalAngleCos = 0.88f)
                return if (q.faces.size < cur.faces.size) q else cur
            }
            // Prioritize vertices whose opposite quad corners aren't all degree 4 (e.g. cube corners have degree 3!)
            candidates.sortBy { v ->
                var lowValenceCorners = 0
                for (fi in vToF[v]) {
                    val poly = cur.faces[fi]
                    val idx = poly.indexOf(v)
                    val opp = poly[(idx + 2) % 4]
                    if (adj[opp].size != 4) lowValenceCorners++
                }
                -lowValenceCorners
            }

            // Pick a maximal independent set (no two selected centers share any face)
            val usedFace = BooleanArray(cur.faces.size)
            val mergedPolys = ArrayList<IntArray>()
            val removedCenterVerts = HashSet<Int>()
            for (c in candidates) {
                val fList = vToF[c]
                if (fList.any { usedFace[it] }) continue
                // Walk the 4 quads in cyclic order around center c to extract the 8-vertex outer ring
                val ringVerts = ArrayList<Int>(8)
                var prevEdgeV = -1
                val firstQuad = cur.faces[fList[0]]
                val cIdx0 = firstQuad.indexOf(c)
                var curEdgeV = firstQuad[(cIdx0 + 1) % 4]
                val visitedQ = HashSet<Int>(4)
                var ok = true
                for (step in 0 until 4) {
                    val nextQ = fList.firstOrNull { fi -> fi !in visitedQ && curEdgeV in cur.faces[fi] }
                    if (nextQ == null) { ok = false; break }
                    visitedQ.add(nextQ)
                    val q = cur.faces[nextQ]
                    val ci = q.indexOf(c)
                    val ei = q.indexOf(curEdgeV)
                    val dir = if ((ci + 1) % 4 == ei) 1 else -1
                    val eIn = q[(ci + dir + 4) % 4]
                    val corner = q[(ci + 2 * dir + 4) % 4]
                    val eOut = q[(ci + 3 * dir + 4) % 4]
                    if (step == 0) ringVerts.add(eIn)
                    ringVerts.add(corner)
                    ringVerts.add(eOut)
                    prevEdgeV = eIn
                    curEdgeV = eOut
                }
                if (ok && ringVerts.size >= 8) {
                    // Drop duplicate closing midpoint (last == first)
                    if (ringVerts.last() == ringVerts.first()) ringVerts.removeAt(ringVerts.lastIndex)
                    for (fi in fList) usedFace[fi] = true
                    removedCenterVerts.add(c)
                    mergedPolys.add(ringVerts.toIntArray())
                }
            }
            if (removedCenterVerts.isEmpty()) return cur

            val combined = ArrayList<IntArray>(cur.faces.size)
            for (fi in cur.faces.indices) if (!usedFace[fi]) combined.add(cur.faces[fi])
            combined.addAll(mergedPolys)

            // Build vertex incidence in combined faces to collapse valence-2 midpoint vertices along merged boundaries
            val vertFaceCount = IntArray(cur.vertices.size)
            for (poly in combined) for (v in poly.distinct()) if (v in vertFaceCount.indices) vertFaceCount[v]++
            val simplified = ArrayList<IntArray>(combined.size)
            for (poly in combined) {
                val filtered = ArrayList<Int>(poly.size)
                for (v in poly) {
                    // Keep if vertex is a true corner (appears in >= 3 faces or boundary corner whose 2 incident faces differ cleanly)
                    val isEdgeMid = v !in removedCenterVerts &&
                        vertFaceCount[v] == 2 &&
                        poly.size > 4 &&
                        v in candidates // was an interior 4-valence midpoint between subdivided faces
                    if (!isEdgeMid) filtered.add(v)
                }
                val finalPoly = if (filtered.size >= 3) filtered else poly.toList()
                simplified.add(finalPoly.toIntArray())
            }
            cur.faces.clear()
            cur.faces.addAll(simplified)
            cur = cleanupMesh(cur, weldThreshold = 0f)
        }
        return cur
    }

    fun pokeFaces(mesh: EditableMesh, faceIndices: Set<Int>, offset: Float = 0f): EditableMesh {
        val valid = faceIndices.filter { it in mesh.faces.indices }.toSet()
        if (valid.isEmpty()) return mesh.copy()
        val out = mesh.copy()
        val kept = ArrayList<IntArray>()
        val toPoke = ArrayList<Int>()
        for (fi in out.faces.indices) {
            if (fi in valid) toPoke.add(fi) else kept.add(out.faces[fi])
        }
        val origFaces = out.faces.toList()
        out.faces.clear()
        out.faces.addAll(kept)
        for (fi in toPoke) {
            val poly = origFaces[fi]
            val c = mesh.faceCentroid(fi) + mesh.faceNormal(fi) * offset
            val hub = out.addVertex(c)
            for (k in poly.indices) {
                val nk = (k + 1) % poly.size
                out.faces.add(intArrayOf(poly[k], poly[nk], hub))
            }
        }
        out.recomputeNormals()
        return out
    }

    fun spin(
        mesh: EditableMesh,
        faceIndices: Set<Int>,
        axis: Vec3 = Vec3(0f, 1f, 0f),
        center: Vec3 = Vec3(0f, 0f, 0f),
        steps: Int = 8,
        angleDeg: Float = 360f
    ): EditableMesh = screw(mesh, faceIndices, axis, center, steps, angleDeg, screwOffset = 0f)

    fun screw(
        mesh: EditableMesh,
        faceIndices: Set<Int>,
        axis: Vec3 = Vec3(0f, 1f, 0f),
        center: Vec3 = Vec3(0f, 0f, 0f),
        steps: Int = 12,
        angleDeg: Float = 360f,
        screwOffset: Float = 1.5f
    ): EditableMesh {
        val targets = if (faceIndices.isEmpty()) mesh.faces.indices.toSet() else faceIndices.filter { it in mesh.faces.indices }.toSet()
        if (targets.isEmpty()) return mesh.copy()

        val out = mesh.copy()
        val ax = axis.normalized()
        val st = steps.coerceIn(3, 32)
        val totalRad = Math.toRadians(angleDeg.toDouble()).toFloat()

        // Collect boundary edges of target region
        val edgeMap = out.buildEdgeToFaces()
        val profileEdges = ArrayList<Pair<Int, Int>>()
        val profileVerts = LinkedHashSet<Int>()
        for (fi in targets) {
            val poly = out.faces[fi]
            for (k in poly.indices) {
                val a = poly[k]; val b = poly[(k + 1) % poly.size]
                val adj = edgeMap[EditableMesh.edgeKey(a, b)].orEmpty()
                if (adj.size < 2 || adj.any { it !in targets }) {
                    profileEdges.add(a to b)
                }
                profileVerts.add(a)
            }
        }
        if (profileEdges.isEmpty()) {
            for (fi in targets) {
                val poly = out.faces[fi]
                for (k in poly.indices) profileEdges.add(poly[k] to poly[(k + 1) % poly.size])
            }
        }

        fun rotateAroundAxis(p: Vec3, rad: Float, axialShift: Float): Vec3 {
            val rel = p - center
            val ca = cos(rad); val sa = sin(rad)
            val rotated = rel * ca + ax.cross(rel) * sa + ax * (ax.dot(rel) * (1f - ca))
            return center + rotated + ax * axialShift
        }

        val rings = ArrayList<Map<Int, Int>>(st + 1)
        rings.add(profileVerts.associateWith { it })
        for (s in 1..st) {
            val t = s.toFloat() / st
            val ang = totalRad * t
            val shift = screwOffset * t
            val map = HashMap<Int, Int>(profileVerts.size)
            for (v in profileVerts) {
                map[v] = out.addVertex(rotateAroundAxis(out.vertices[v], ang, shift), out.uvs.getOrNull(v), out.vertexColors.getOrNull(v))
            }
            rings.add(map)
        }

        for (s in 0 until st) {
            val r0 = rings[s]; val r1 = rings[s + 1]
            for ((a, b) in profileEdges) {
                val a0 = r0[a] ?: continue; val b0 = r0[b] ?: continue
                val a1 = r1[a] ?: continue; val b1 = r1[b] ?: continue
                out.faces.add(intArrayOf(a0, b0, b1, a1))
            }
        }
        out.recomputeNormals()
        return out
    }

    fun edgeSlide(mesh: EditableMesh, edgeKeys: Set<Long>, factor: Float): EditableMesh {
        val verts = edgeKeys.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.toSet()
        return vertexSlide(mesh, verts, factor)
    }

    fun vertexSlide(mesh: EditableMesh, vertIndices: Set<Int>, factor: Float): EditableMesh {
        val out = mesh.copy()
        val adj = out.buildVertexNeighbors()
        val t = factor.coerceIn(-0.45f, 0.45f)
        val snap = out.vertices.toList()
        for (v in vertIndices) {
            if (v !in out.vertices.indices) continue
            val external = adj[v].filter { it !in vertIndices }.ifEmpty { adj[v].toList() }
            if (external.isEmpty()) continue
            val target = if (t >= 0f) external.first() else external.last()
            out.vertices[v] = snap[v] + (snap[target] - snap[v]) * abs(t)
        }
        out.recomputeNormals()
        return out
    }

    fun faceSlide(mesh: EditableMesh, faceIndices: Set<Int>, factor: Float): EditableMesh {
        val verts = faceIndices.filter { it in mesh.faces.indices }.flatMap { mesh.faces[it].asList() }.toSet()
        return vertexSlide(mesh, verts, factor)
    }

    fun edgeOffset(mesh: EditableMesh, edgeKeys: Set<Long>, amount: Float): EditableMesh {
        val out = mesh.copy()
        val verts = edgeKeys.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.toSet()
        for (v in verts) {
            if (v in out.vertices.indices) {
                out.vertices[v] = out.vertices[v] + out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) } * amount
            }
        }
        out.recomputeNormals()
        return out
    }

    fun setEdgeCrease(mesh: EditableMesh, edgeKeys: Set<Long>, weight: Float): EditableMesh {
        val out = mesh.copy()
        val w = weight.coerceIn(0f, 1f)
        for (ek in edgeKeys) {
            if (w <= 0.001f) out.edgeCreases.remove(ek) else out.edgeCreases[ek] = w
        }
        return out
    }

    fun setVertexCrease(mesh: EditableMesh, vertIndices: Set<Int>, weight: Float): EditableMesh {
        val out = mesh.copy()
        out.ensureAuxiliaryArraysAligned()
        val w = weight.coerceIn(0f, 1f)
        for (v in vertIndices) {
            if (v in out.vertexCreases.indices) out.vertexCreases[v] = w
        }
        return out
    }

    fun removeEdgeLoop(mesh: EditableMesh, edgeKeys: Set<Long>): EditableMesh {
        if (edgeKeys.isEmpty()) return mesh.copy()
        val targetVerts = edgeKeys.flatMap { listOf(EditableMesh.edgeA(it), EditableMesh.edgeB(it)) }.toSet()
        return dissolveVertices(mesh, targetVerts)
    }

    fun dissolveEdges(mesh: EditableMesh, edgeKeys: Set<Long>): EditableMesh {
        if (edgeKeys.isEmpty()) return mesh.copy()
        val out = mesh.copy()
        out.looseEdges.removeAll(edgeKeys)
        val faceCount = out.faces.size
        if (faceCount >= 2) {
            val edgeMap = out.buildEdgeToFaces()
            val removed = BooleanArray(faceCount)
            val redirect = IntArray(faceCount) { it }
            fun resolveFace(idx: Int): Int {
                var r = idx
                while (redirect[r] != r) {
                    redirect[r] = redirect[redirect[r]]
                    r = redirect[r]
                }
                return r
            }
            for (ek in edgeKeys) {
                val adj = edgeMap[ek] ?: continue
                if (adj.size < 2) continue
                val f0Idx = resolveFace(adj[0])
                val f1Idx = resolveFace(adj[1])
                if (f0Idx == f1Idx || removed[f0Idx] || removed[f1Idx]) continue
                val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                val combined = mergeTwoFacesAcrossEdge(out.faces[f0Idx], out.faces[f1Idx], a, b)
                if (combined.size >= 3) {
                    out.faces[f0Idx] = combined
                    removed[f1Idx] = true
                    redirect[f1Idx] = f0Idx
                }
            }
            val kept = ArrayList<IntArray>(faceCount)
            for (fi in 0 until faceCount) {
                if (!removed[fi]) kept.add(out.faces[fi])
            }
            out.faces.clear()
            out.faces.addAll(kept)
        }
        return cleanupMesh(out, weldThreshold = 0f)
    }

    fun dissolveVertices(mesh: EditableMesh, vertIndices: Set<Int>): EditableMesh {
        val valid = vertIndices.filter { it in mesh.vertices.indices }.toSet()
        if (valid.isEmpty()) return mesh.copy()
        val out = mesh.copy()
        val vToF = out.buildVertexToFaces()
        val removed = HashSet<Int>()
        val created = ArrayList<IntArray>()

        for (v in valid) {
            val adjFaces = vToF.getOrNull(v).orEmpty().filter { it !in removed }
            if (adjFaces.size >= 2) {
                val ringVerts = LinkedHashSet<Int>()
                for (fi in adjFaces) {
                    for (pv in out.faces[fi]) if (pv != v && pv !in valid) ringVerts.add(pv)
                }
                if (ringVerts.size >= 3) {
                    val center = out.vertices[v]
                    val refN = out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
                    val sorted = MeshEditingEngine.sortPolygonPointsAroundNormal(ringVerts.toList(), out.vertices, center, refN)
                    removed.addAll(adjFaces)
                    created.add(sorted.toIntArray())
                }
            }
        }
        val kept = out.faces.filterIndexed { i, _ -> i !in removed }
        out.faces.clear()
        out.faces.addAll(kept)
        out.faces.addAll(created)
        return cleanupMesh(out, weldThreshold = 0f)
    }

    fun dissolveFaces(mesh: EditableMesh, faceIndices: Set<Int>): EditableMesh {
        val valid = faceIndices.filter { it in mesh.faces.indices }.toSet()
        if (valid.size < 2) return mesh.copy()
        val out = mesh.copy()
        val edgeMap = out.buildEdgeToFaces()
        val boundaryVerts = LinkedHashSet<Int>()
        var avgN = Vec3(0f, 0f, 0f)
        var center = Vec3(0f, 0f, 0f)
        for (fi in valid) {
            avgN += out.faceNormal(fi)
            center += out.faceCentroid(fi)
            val poly = out.faces[fi]
            for (k in poly.indices) {
                val a = poly[k]; val b = poly[(k + 1) % poly.size]
                val adj = edgeMap[EditableMesh.edgeKey(a, b)].orEmpty()
                if (adj.size < 2 || adj.any { it !in valid }) {
                    boundaryVerts.add(a); boundaryVerts.add(b)
                }
            }
        }
        center = center * (1f / valid.size)
        val sorted = if (boundaryVerts.size >= 3) {
            MeshEditingEngine.sortPolygonPointsAroundNormal(boundaryVerts.toList(), out.vertices, center, avgN.normalized())
        } else emptyList()

        val kept = out.faces.filterIndexed { i, _ -> i !in valid }
        out.faces.clear()
        out.faces.addAll(kept)
        if (sorted.size >= 3) out.faces.add(sorted.toIntArray())
        return cleanupMesh(out, weldThreshold = 0f)
    }

    fun triangulate(mesh: EditableMesh, targetFaces: Set<Int>? = null): EditableMesh {
        val out = mesh.copy()
        val tris = ArrayList<IntArray>(out.faces.size * 2)
        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            if (poly.size <= 3 || (targetFaces != null && fi !in targetFaces)) {
                tris.add(poly.copyOf())
            } else {
                val a = poly[0]
                for (i in 1 until poly.size - 1) {
                    tris.add(intArrayOf(a, poly[i], poly[i + 1]))
                }
            }
        }
        out.faces.clear()
        out.faces.addAll(tris)
        out.recomputeNormals()
        return out
    }

    /**
     * Quadrangulate: pairs coplanar adjacent triangles into quads cleanly.
     */
    fun quadrangulate(mesh: EditableMesh, maxNormalAngleCos: Float = 0.92f): EditableMesh {
        val out = mesh.copy()
        val edgeMap = out.buildEdgeToFaces()
        val paired = BooleanArray(out.faces.size)
        val newFaces = ArrayList<IntArray>(out.faces.size)

        for ((ek, adj) in edgeMap) {
            if (adj.size != 2) continue
            val f0 = adj[0]; val f1 = adj[1]
            if (paired[f0] || paired[f1]) continue
            val p0 = out.faces[f0]; val p1 = out.faces[f1]
            if (p0.size != 3 || p1.size != 3) continue
            val n0 = out.faceNormal(f0); val n1 = out.faceNormal(f1)
            if (n0.dot(n1) < maxNormalAngleCos) continue

            val quad = mergeTwoFacesAcrossEdge(p0, p1, EditableMesh.edgeA(ek), EditableMesh.edgeB(ek))
            if (quad.size == 4) {
                paired[f0] = true; paired[f1] = true
                newFaces.add(quad)
            }
        }
        for (fi in out.faces.indices) {
            if (!paired[fi]) newFaces.add(out.faces[fi])
        }
        out.faces.clear()
        out.faces.addAll(newFaces)
        out.recomputeNormals()
        return out
    }

    /**
     * BFS consistent face winding + outward signed volume normal correction.
     */
    fun recalculateNormalsConsistent(mesh: EditableMesh): EditableMesh {
        val out = mesh.copy()
        if (out.faces.isEmpty()) return out
        val edgeMap = out.buildEdgeToFaces()
        val visited = BooleanArray(out.faces.size)

        fun hasEdge(poly: IntArray, u: Int, v: Int): Boolean {
            for (k in poly.indices) {
                if (poly[k] == u && poly[(k + 1) % poly.size] == v) return true
            }
            return false
        }

        // Consistent orientation via BFS across manifold edges
        for (start in out.faces.indices) {
            if (visited[start]) continue
            visited[start] = true
            val queue = ArrayDeque<Int>()
            queue.add(start)
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                val poly = out.faces[cur]
                for (k in poly.indices) {
                    val u = poly[k]; val v = poly[(k + 1) % poly.size]
                    val adj = edgeMap[EditableMesh.edgeKey(u, v)].orEmpty()
                    if (adj.size != 2) continue
                    val nb = if (adj[0] == cur) adj[1] else adj[0]
                    if (visited[nb]) continue
                    // Neighbor should traverse shared edge in OPPOSITE order (v -> u)
                    if (hasEdge(out.faces[nb], u, v)) {
                        out.faces[nb] = out.faces[nb].reversedArray()
                    }
                    visited[nb] = true
                    queue.add(nb)
                }
            }
        }

        // Check signed volume: if negative, flip all polygons
        var signedVol = 0.0
        for (poly in out.faces) {
            if (poly.size < 3) continue
            val a = out.vertices[poly[0]]
            for (k in 1 until poly.size - 1) {
                val b = out.vertices[poly[k]]
                val c = out.vertices[poly[k + 1]]
                signedVol += a.dot(b.cross(c)).toDouble()
            }
        }
        if (signedVol < -1e-6) {
            for (i in out.faces.indices) out.faces[i] = out.faces[i].reversedArray()
        }
        out.recomputeNormals()
        return out
    }

    fun flipNormals(mesh: EditableMesh, targetFaces: Set<Int>? = null): EditableMesh {
        val out = mesh.copy()
        for (i in out.faces.indices) {
            if (targetFaces == null || i in targetFaces) {
                out.faces[i] = out.faces[i].reversedArray()
            }
        }
        out.recomputeNormals()
        return out
    }

    fun cleanupMesh(mesh: EditableMesh, weldThreshold: Float = 0.0005f): EditableMesh {
        var working = if (weldThreshold > 0f) MeshEditingEngine.weldByDistance(mesh, weldThreshold).first else mesh.copy()
        // Remove degenerate faces and compact unused vertices
        val validFaces = working.faces.filter { poly ->
            poly.size >= 3 && poly.distinct().size >= 3 && poly.all { it in working.vertices.indices }
        }
        val used = BooleanArray(working.vertices.size)
        for (poly in validFaces) for (v in poly) used[v] = true

        val oldToNew = IntArray(working.vertices.size) { -1 }
        val clean = EditableMesh(doubleSided = working.doubleSided, sourceSummary = working.sourceSummary)
        for (i in working.vertices.indices) {
            if (used[i]) {
                oldToNew[i] = clean.addVertex(
                    working.vertices[i],
                    uv = working.uvs.getOrNull(i),
                    color = working.vertexColors.getOrNull(i),
                    mask = working.sculptMasks.getOrElse(i) { 0f },
                    crease = working.vertexCreases.getOrElse(i) { 0f }
                )
            }
        }
        for (poly in validFaces) {
            val np = IntArray(poly.size) { oldToNew[poly[it]] }
            if (np.all { it >= 0 } && np.distinct().size >= 3) {
                clean.faces.add(np)
            }
        }
        for ((ek, cw) in working.edgeCreases) {
            val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
            if (a in oldToNew.indices && b in oldToNew.indices && oldToNew[a] >= 0 && oldToNew[b] >= 0) {
                clean.edgeCreases[EditableMesh.edgeKey(oldToNew[a], oldToNew[b])] = cw
            }
        }
        clean.recomputeNormals()
        return clean
    }

    private fun mergeTwoFacesAcrossEdge(p0: IntArray, p1: IntArray, ea: Int, eb: Int): IntArray {
        val merged = LinkedHashSet<Int>()
        for (k in p0.indices) {
            val cur = p0[k]
            val nxt = p0[(k + 1) % p0.size]
            merged.add(cur)
            if ((cur == ea && nxt == eb) || (cur == eb && nxt == ea)) {
                // Splice p1 vertices in order from nxt around to cur
                val startIdx = p1.indexOf(cur)
                if (startIdx >= 0) {
                    val stepDir = if (p1[(startIdx + 1) % p1.size] == nxt) -1 else 1
                    for (m in 1 until p1.size - 1) {
                        val idx = ((startIdx + stepDir * m) % p1.size + p1.size) % p1.size
                        merged.add(p1[idx])
                    }
                }
            }
        }
        return merged.toIntArray()
    }
}
