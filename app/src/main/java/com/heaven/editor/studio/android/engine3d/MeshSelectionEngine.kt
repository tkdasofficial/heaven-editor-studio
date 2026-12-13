package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.EditSelectionMode
import kotlin.math.*

data class MeshSelectionSet(
    val vertices: Set<Int> = emptySet(),
    val edges: Set<Long> = emptySet(),
    val faces: Set<Int> = emptySet()
) {
    fun isEmpty(): Boolean = vertices.isEmpty() && edges.isEmpty() && faces.isEmpty()

    fun resolvedVertices(mesh: EditableMesh, mode: EditSelectionMode): Set<Int> {
        val out = LinkedHashSet<Int>()
        when (mode) {
            EditSelectionMode.VERTEX -> out.addAll(vertices)
            EditSelectionMode.EDGE -> {
                for (ek in edges) {
                    out.add(EditableMesh.edgeA(ek))
                    out.add(EditableMesh.edgeB(ek))
                }
                if (out.isEmpty()) out.addAll(vertices)
            }
            EditSelectionMode.FACE -> {
                for (fi in faces) {
                    if (fi in mesh.faces.indices) {
                        for (v in mesh.faces[fi]) out.add(v)
                    }
                }
                if (out.isEmpty()) out.addAll(vertices)
            }
        }
        return out.filter { it in mesh.vertices.indices }.toSet()
    }

    fun resolvedEdges(mesh: EditableMesh, mode: EditSelectionMode): Set<Long> {
        return when (mode) {
            EditSelectionMode.EDGE -> edges
            EditSelectionMode.FACE -> {
                val out = LinkedHashSet<Long>()
                for (fi in faces) {
                    val poly = mesh.faces.getOrNull(fi) ?: continue
                    for (i in poly.indices) {
                        out.add(EditableMesh.edgeKey(poly[i], poly[(i + 1) % poly.size]))
                    }
                }
                out
            }
            EditSelectionMode.VERTEX -> {
                if (vertices.size < 2) emptySet()
                else mesh.uniqueEdges().filter { ek ->
                    EditableMesh.edgeA(ek) in vertices && EditableMesh.edgeB(ek) in vertices
                }.toSet()
            }
        }
    }

    fun resolvedFaces(mesh: EditableMesh, mode: EditSelectionMode): Set<Int> {
        return when (mode) {
            EditSelectionMode.FACE -> faces.filter { it in mesh.faces.indices }.toSet()
            EditSelectionMode.VERTEX -> {
                mesh.faces.indices.filter { fi ->
                    mesh.faces[fi].all { it in vertices }
                }.toSet()
            }
            EditSelectionMode.EDGE -> {
                val verts = resolvedVertices(mesh, EditSelectionMode.EDGE)
                mesh.faces.indices.filter { fi ->
                    mesh.faces[fi].all { it in verts }
                }.toSet()
            }
        }
    }
}

/**
 * Selection & Topology Query Engine (Part 2B):
 * Element picking (vertex/edge/face), box selection, loop selection,
 * ring selection, select linked, grow/shrink, non-manifold & hole boundary detection.
 */
object MeshSelectionEngine {

    fun pickElement(
        mesh: EditableMesh,
        mode: EditSelectionMode,
        rayOriginLocal: Vec3,
        rayDirLocal: Vec3,
        mvp: FloatArray,
        tapX: Float,
        tapY: Float,
        viewW: Float,
        viewH: Float
    ): MeshSelectionSet? {
        return when (mode) {
            EditSelectionMode.VERTEX -> {
                var bestIdx = -1
                var bestDist = 42f
                for (i in mesh.vertices.indices) {
                    val sc = Math3D.projectPoint(mesh.vertices[i], mvp, viewW, viewH) ?: continue
                    val d = hypot(sc.first - tapX, sc.second - tapY)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                if (bestIdx >= 0) MeshSelectionSet(vertices = setOf(bestIdx)) else null
            }
            EditSelectionMode.EDGE -> {
                var bestEdge: Long? = null
                var bestDist = 36f
                for (ek in mesh.uniqueEdges()) {
                    val a = mesh.vertices[EditableMesh.edgeA(ek)]
                    val b = mesh.vertices[EditableMesh.edgeB(ek)]
                    val sa = Math3D.projectPoint(a, mvp, viewW, viewH) ?: continue
                    val sb = Math3D.projectPoint(b, mvp, viewW, viewH) ?: continue
                    val d = distPointToSegment2D(tapX, tapY, sa.first, sa.second, sb.first, sb.second)
                    if (d < bestDist) {
                        bestDist = d
                        bestEdge = ek
                    }
                }
                bestEdge?.let { MeshSelectionSet(edges = setOf(it)) }
            }
            EditSelectionMode.FACE -> {
                var bestFace = -1
                var bestT = Float.MAX_VALUE
                for (fi in mesh.faces.indices) {
                    val poly = mesh.faces[fi]
                    if (poly.size < 3) continue
                    val v0 = mesh.vertices[poly[0]]
                    for (k in 1 until poly.size - 1) {
                        val v1 = mesh.vertices[poly[k]]
                        val v2 = mesh.vertices[poly[k + 1]]
                        val t = rayTriangleIntersect(rayOriginLocal, rayDirLocal, v0, v1, v2)
                        if (t != null && t > 0f && t < bestT) {
                            bestT = t
                            bestFace = fi
                        }
                    }
                }
                if (bestFace >= 0) MeshSelectionSet(faces = setOf(bestFace)) else null
            }
        }
    }

    fun boxSelect(
        mesh: EditableMesh,
        mode: EditSelectionMode,
        mvp: FloatArray,
        viewW: Float,
        viewH: Float,
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float
    ): MeshSelectionSet {
        val loX = min(minX, maxX); val hiX = max(minX, maxX)
        val loY = min(minY, maxY); val hiY = max(minY, maxY)
        fun inBox(pt: Pair<Float, Float>?): Boolean =
            pt != null && pt.first in loX..hiX && pt.second in loY..hiY

        return when (mode) {
            EditSelectionMode.VERTEX -> {
                val verts = mesh.vertices.indices.filter { i ->
                    inBox(Math3D.projectPoint(mesh.vertices[i], mvp, viewW, viewH))
                }.toSet()
                MeshSelectionSet(vertices = verts)
            }
            EditSelectionMode.EDGE -> {
                val edges = mesh.uniqueEdges().filter { ek ->
                    val mid = (mesh.vertices[EditableMesh.edgeA(ek)] + mesh.vertices[EditableMesh.edgeB(ek)]) * 0.5f
                    inBox(Math3D.projectPoint(mid, mvp, viewW, viewH))
                }.toSet()
                MeshSelectionSet(edges = edges)
            }
            EditSelectionMode.FACE -> {
                val faces = mesh.faces.indices.filter { fi ->
                    inBox(Math3D.projectPoint(mesh.faceCentroid(fi), mvp, viewW, viewH))
                }.toSet()
                MeshSelectionSet(faces = faces)
            }
        }
    }

    /**
     * Walks a quad edge loop in both directions from [startEdge].
     */
    fun selectEdgeLoop(mesh: EditableMesh, startEdge: Long): Set<Long> {
        val edgeToFaces = mesh.buildEdgeToFaces()
        val vertToFaces = mesh.buildVertexToFaces()
        val loop = LinkedHashSet<Long>()
        loop.add(startEdge)

        fun walkFrom(fromV: Int, currentV: Int, currentEdge: Long) {
            var prevV = fromV
            var curV = currentV
            var curE = currentEdge
            var guard = 0
            while (guard++ < mesh.faces.size * 2) {
                val adjFaces = vertToFaces.getOrNull(curV) ?: break
                // Only unambiguous vertex valence (typically 4 faces around a quad pole)
                val incidentEdges = LinkedHashSet<Long>()
                for (fi in adjFaces) {
                    val poly = mesh.faces[fi]
                    val idx = poly.indexOf(curV)
                    if (idx >= 0) {
                        val p = poly[(idx - 1 + poly.size) % poly.size]
                        val n = poly[(idx + 1) % poly.size]
                        incidentEdges.add(EditableMesh.edgeKey(curV, p))
                        incidentEdges.add(EditableMesh.edgeKey(curV, n))
                    }
                }
                val curFaces = edgeToFaces[curE].orEmpty().toSet()
                // Opposite edge at curV doesn't share any face with curE
                val candidates = incidentEdges.filter { ek ->
                    ek != curE && edgeToFaces[ek].orEmpty().none { it in curFaces }
                }
                val nextEdge = if (candidates.size == 1) candidates.first()
                else if (incidentEdges.size == 4 && candidates.isNotEmpty()) candidates.first()
                else break

                if (!loop.add(nextEdge)) break
                val na = EditableMesh.edgeA(nextEdge)
                val nb = EditableMesh.edgeB(nextEdge)
                prevV = curV
                curV = if (na == curV) nb else na
                curE = nextEdge
            }
        }

        val a = EditableMesh.edgeA(startEdge)
        val b = EditableMesh.edgeB(startEdge)
        walkFrom(a, b, startEdge)
        walkFrom(b, a, startEdge)
        return loop
    }

    /**
     * Walks a quad edge ring (parallel opposite edges across quad faces).
     */
    fun selectEdgeRing(mesh: EditableMesh, startEdge: Long): Set<Long> {
        val edgeToFaces = mesh.buildEdgeToFaces()
        val ring = LinkedHashSet<Long>()
        val queue = ArrayDeque<Long>()
        ring.add(startEdge)
        queue.add(startEdge)

        while (queue.isNotEmpty()) {
            val curE = queue.removeFirst()
            val ca = EditableMesh.edgeA(curE)
            val cb = EditableMesh.edgeB(curE)
            for (fi in edgeToFaces[curE].orEmpty()) {
                val poly = mesh.faces[fi]
                if (poly.size != 4) continue
                // Find index of curE in quad, opposite edge is (idx + 2) mod 4
                for (i in 0 until 4) {
                    val u = poly[i]
                    val v = poly[(i + 1) % 4]
                    if ((u == ca && v == cb) || (u == cb && v == ca)) {
                        val opp = EditableMesh.edgeKey(poly[(i + 2) % 4], poly[(i + 3) % 4])
                        if (ring.add(opp)) queue.add(opp)
                        break
                    }
                }
            }
        }
        return ring
    }

    fun selectLinked(mesh: EditableMesh, seedVertices: Set<Int>): Set<Int> {
        if (seedVertices.isEmpty()) return emptySet()
        val adj = mesh.buildVertexNeighbors()
        val visited = LinkedHashSet<Int>(seedVertices)
        val queue = ArrayDeque<Int>(seedVertices)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            for (n in adj.getOrNull(v).orEmpty()) {
                if (visited.add(n)) queue.add(n)
            }
        }
        return visited
    }

    fun growSelection(mesh: EditableMesh, current: MeshSelectionSet, mode: EditSelectionMode): MeshSelectionSet {
        return when (mode) {
            EditSelectionMode.VERTEX -> {
                val adj = mesh.buildVertexNeighbors()
                val out = LinkedHashSet(current.vertices)
                for (v in current.vertices) out.addAll(adj.getOrNull(v).orEmpty())
                current.copy(vertices = out)
            }
            EditSelectionMode.EDGE -> {
                val verts = current.resolvedVertices(mesh, EditSelectionMode.EDGE)
                val out = mesh.uniqueEdges().filter { ek ->
                    EditableMesh.edgeA(ek) in verts || EditableMesh.edgeB(ek) in verts
                }.toSet()
                current.copy(edges = out)
            }
            EditSelectionMode.FACE -> {
                val verts = current.resolvedVertices(mesh, EditSelectionMode.FACE)
                val out = mesh.faces.indices.filter { fi ->
                    mesh.faces[fi].any { it in verts }
                }.toSet()
                current.copy(faces = out)
            }
        }
    }

    fun shrinkSelection(mesh: EditableMesh, current: MeshSelectionSet, mode: EditSelectionMode): MeshSelectionSet {
        return when (mode) {
            EditSelectionMode.VERTEX -> {
                val adj = mesh.buildVertexNeighbors()
                val out = current.vertices.filter { v ->
                    adj.getOrNull(v).orEmpty().all { it in current.vertices }
                }.toSet()
                current.copy(vertices = out)
            }
            EditSelectionMode.FACE -> {
                val edgeMap = mesh.buildEdgeToFaces()
                val out = current.faces.filter { fi ->
                    val poly = mesh.faces.getOrNull(fi) ?: return@filter false
                    poly.indices.all { i ->
                        val ek = EditableMesh.edgeKey(poly[i], poly[(i + 1) % poly.size])
                        val adj = edgeMap[ek].orEmpty()
                        adj.size >= 2 && adj.all { it in current.faces }
                    }
                }.toSet()
                current.copy(faces = out)
            }
            EditSelectionMode.EDGE -> {
                val edgeMap = mesh.buildEdgeToFaces()
                val vAdjEdges = HashMap<Int, MutableSet<Long>>()
                for (ek in edgeMap.keys) {
                    vAdjEdges.getOrPut(EditableMesh.edgeA(ek)) { HashSet() }.add(ek)
                    vAdjEdges.getOrPut(EditableMesh.edgeB(ek)) { HashSet() }.add(ek)
                }
                val out = current.edges.filter { ek ->
                    val aAll = vAdjEdges[EditableMesh.edgeA(ek)].orEmpty().all { it in current.edges }
                    val bAll = vAdjEdges[EditableMesh.edgeB(ek)].orEmpty().all { it in current.edges }
                    aAll || bAll
                }.toSet()
                current.copy(edges = out)
            }
        }
    }

    fun findNonManifoldEdges(mesh: EditableMesh): Set<Long> =
        mesh.buildEdgeToFaces().filterValues { it.size > 2 }.keys

    fun findHoleBoundaryEdges(mesh: EditableMesh): Set<Long> =
        mesh.buildEdgeToFaces().filterValues { it.size == 1 }.keys

    fun rayTriangleIntersect(orig: Vec3, dir: Vec3, v0: Vec3, v1: Vec3, v2: Vec3): Float? {
        val eps = 1e-6f
        val e1 = v1 - v0
        val e2 = v2 - v0
        val h = dir.cross(e2)
        val a = e1.dot(h)
        if (abs(a) < eps) return null
        val f = 1f / a
        val s = orig - v0
        val u = f * s.dot(h)
        if (u < 0f || u > 1f) return null
        val q = s.cross(e1)
        val v = f * dir.dot(q)
        if (v < 0f || u + v > 1f) return null
        val t = f * e2.dot(q)
        return if (t > eps) t else null
    }

    private fun distPointToSegment2D(px: Float, py: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x2 - x1; val dy = y2 - y1
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-5f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / lenSq).coerceIn(0f, 1f)
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }
}
