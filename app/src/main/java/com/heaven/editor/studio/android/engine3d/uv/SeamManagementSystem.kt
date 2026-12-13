package com.heaven.editor.studio.android.engine3d.uv

import com.heaven.editor.studio.android.domain.model.MeshUvData
import com.heaven.editor.studio.android.domain.model.UvMapData
import com.heaven.editor.studio.android.domain.model.UvSymmetryAxis
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

/**
 * Seam Management System:
 * - Manual seam marking / clearing / toggling
 * - Seam loop tracing (valence-4 quad loops and angular-continuity loops)
 * - Automatic seam suggestions (dihedral sharp edges, cylindrical/spherical cuts,
 *   and topological disk cuts on closed manifold shells)
 * - Symmetrical seam mirroring across X/Y/Z axes
 * - UV boundary edge extraction from per-face-corner UVs
 */
object SeamManagementSystem {

    fun markSeams(
        uvData: MeshUvData,
        edges: Set<Long>,
        mesh: EditableMesh? = null,
        mirrorSymmetry: Boolean = false,
        symmetryAxis: UvSymmetryAxis = UvSymmetryAxis.X
    ): MeshUvData {
        if (edges.isEmpty()) return uvData
        val set = uvData.seamSet()
        set.addAll(edges)
        if (mirrorSymmetry && mesh != null) {
            set.addAll(findSymmetricEdges(mesh, edges, symmetryAxis))
        }
        return uvData.copy(seamEdges = set.toLongArray())
    }

    fun clearSeams(
        uvData: MeshUvData,
        edges: Set<Long>,
        mesh: EditableMesh? = null,
        mirrorSymmetry: Boolean = false,
        symmetryAxis: UvSymmetryAxis = UvSymmetryAxis.X
    ): MeshUvData {
        if (edges.isEmpty()) return uvData
        val set = uvData.seamSet()
        set.removeAll(edges)
        if (mirrorSymmetry && mesh != null) {
            set.removeAll(findSymmetricEdges(mesh, edges, symmetryAxis))
        }
        return uvData.copy(seamEdges = set.toLongArray())
    }

    fun clearAllSeams(uvData: MeshUvData): MeshUvData =
        uvData.copy(seamEdges = LongArray(0))

    fun toggleSeams(
        uvData: MeshUvData,
        edges: Set<Long>,
        mesh: EditableMesh? = null,
        mirrorSymmetry: Boolean = false,
        symmetryAxis: UvSymmetryAxis = UvSymmetryAxis.X
    ): MeshUvData {
        if (edges.isEmpty()) return uvData
        val set = uvData.seamSet()
        val allMarked = edges.all { it in set }
        return if (allMarked) {
            clearSeams(uvData, edges, mesh, mirrorSymmetry, symmetryAxis)
        } else {
            markSeams(uvData, edges, mesh, mirrorSymmetry, symmetryAxis)
        }
    }

    fun selectAllSeams(uvData: MeshUvData): Set<Long> = uvData.seamSet()

    /**
     * Traces connected seam loops starting from [seedEdges] (or any edge if used to preview loops).
     * Walks both existing marked seams and collinear geometric edge loops when [followGeometryLoop] is true.
     */
    fun selectSeamLoops(
        mesh: EditableMesh,
        uvData: MeshUvData,
        seedEdges: Set<Long>,
        followGeometryLoop: Boolean = true
    ): Set<Long> {
        val marked = uvData.seamSet()
        val seeds = seedEdges.ifEmpty { marked.firstOrNull()?.let { setOf(it) } ?: emptySet() }
        if (seeds.isEmpty()) return emptySet()

        val result = LinkedHashSet<Long>(seeds)
        val edgeMap = mesh.buildEdgeToFaces()

        // Build vertex -> incident edges adjacency
        val vertEdges = Array(mesh.vertices.size) { ArrayList<Long>(6) }
        for (ek in edgeMap.keys) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            if (a in vertEdges.indices) vertEdges[a].add(ek)
            if (b in vertEdges.indices) vertEdges[b].add(ek)
        }

        val queue = ArrayDeque<Long>(seeds)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            val a = EditableMesh.edgeA(cur)
            val b = EditableMesh.edgeB(cur)
            if (a !in mesh.vertices.indices || b !in mesh.vertices.indices) continue
            val dirAB = (mesh.vertices[b] - mesh.vertices[a]).normalized()

            // First follow connected marked seams
            for (v in intArrayOf(a, b)) {
                for (nb in vertEdges[v]) {
                    if (nb in marked && result.add(nb)) {
                        queue.add(nb)
                    }
                }
            }

            if (followGeometryLoop) {
                // Continue collinearly past both endpoints along straightest opposing edge
                for ((tip, outDir) in arrayOf(b to dirAB, a to (dirAB * -1f))) {
                    val inc = vertEdges[tip]
                    if (inc.size < 2) continue
                    val sharedFacesWithCur = edgeMap[cur]?.toSet().orEmpty()
                    var bestEdge = -1L
                    var bestDot = 0.55f
                    for (cand in inc) {
                        if (cand == cur || cand in result) continue
                        val ca = EditableMesh.edgeA(cand)
                        val cb = EditableMesh.edgeB(cand)
                        val other = if (ca == tip) cb else ca
                        if (other !in mesh.vertices.indices) continue
                        // Prefer opposite edge across a valence-4 vertex (does not share a face with cur)
                        val candFaces = edgeMap[cand].orEmpty()
                        val sharesFace = candFaces.any { it in sharedFacesWithCur }
                        val candDir = (mesh.vertices[other] - mesh.vertices[tip]).normalized()
                        val dot = outDir.dot(candDir)
                        val score = if (!sharesFace && inc.size == 4) dot + 0.25f else dot
                        if (score > bestDot && dot > 0.35f) {
                            bestDot = score
                            bestEdge = cand
                        }
                    }
                    if (bestEdge == -1L && inc.size == 3 && sharedFacesWithCur.size == 2) {
                        val fList = sharedFacesWithCur.toList()
                        val curDihedralCos = mesh.faceNormal(fList[0]).dot(mesh.faceNormal(fList[1]))
                        if (curDihedralCos < 0.7f) {
                            // Low-poly hard-surface corner: walk sharp edges around the first incident face
                            val primaryFace = fList[0]
                            for (cand in inc) {
                                if (cand == cur || cand in result) continue
                                val cf = edgeMap[cand].orEmpty()
                                if (primaryFace in cf && cf.size == 2) {
                                    val cCos = mesh.faceNormal(cf[0]).dot(mesh.faceNormal(cf[1]))
                                    if (cCos < 0.7f) {
                                        bestEdge = cand
                                        break
                                    }
                                }
                            }
                        }
                    }
                    if (bestEdge != -1L && result.add(bestEdge)) {
                        queue.add(bestEdge)
                    }
                }
            }
        }
        return result
    }

    /**
     * Generates automatic UV seams suitable for flattening [mesh] into low-distortion charts:
     * 1. Marks dihedral sharp edges exceeding [angleThresholdDeg] modulated by [sensitivity].
     * 2. Ensures every closed connected shell receives at least one topological disk-opening cut
     *    (meridian/back-facing seam so spheres, capsules, cylinders, and characters flatten cleanly).
     */
    fun suggestAutoSeams(
        mesh: EditableMesh,
        angleThresholdDeg: Float = 56f,
        sensitivity: Float = 0.55f,
        preferBackSideCut: Boolean = true,
        symmetricX: Boolean = false
    ): Set<Long> {
        if (mesh.faces.isEmpty() || mesh.vertices.isEmpty()) return emptySet()
        val edgeMap = mesh.buildEdgeToFaces()
        val normals = Array(mesh.faces.size) { fi -> mesh.faceNormal(fi) }
        val effectiveAngle = (angleThresholdDeg * (1.25f - sensitivity.coerceIn(0f, 1f) * 0.55f)).coerceIn(18f, 110f)
        val cosThreshold = cos(Math.toRadians(effectiveAngle.toDouble())).toFloat()

        val seams = LinkedHashSet<Long>()
        val openBoundaryEdges = HashSet<Long>()

        for ((ek, adjFaces) in edgeMap) {
            if (adjFaces.size == 1) {
                openBoundaryEdges.add(ek)
            } else if (adjFaces.size >= 2) {
                var sharp = false
                for (i in 0 until adjFaces.size) {
                    for (j in i + 1 until adjFaces.size) {
                        val d = normals[adjFaces[i]].dot(normals[adjFaces[j]]).coerceIn(-1f, 1f)
                        if (d < cosThreshold) {
                            sharp = true
                            break
                        }
                    }
                    if (sharp) break
                }
                if (sharp) seams.add(ek)
            }
        }

        // Check each seam-bounded face chart: if closed (zero boundary & zero seam edges), cut a meridian seam
        val charts = collectCharts(mesh, edgeMap, seams)
        val (bMin, bMax) = mesh.bounds()
        val center = Vec3((bMin.x + bMax.x) * 0.5f, (bMin.y + bMax.y) * 0.5f, (bMin.z + bMax.z) * 0.5f)
        val spanX = (bMax.x - bMin.x).coerceAtLeast(1e-4f)
        val spanY = (bMax.y - bMin.y).coerceAtLeast(1e-4f)
        val spanZ = (bMax.z - bMin.z).coerceAtLeast(1e-4f)

        for (chart in charts) {
            if (chart.size < 4) continue
            val chartSet = chart.toHashSet()
            var boundaryCount = 0
            val internalEdges = ArrayList<Long>()
            val seen = HashSet<Long>()
            for (fi in chart) {
                val poly = mesh.faces[fi]
                for (k in poly.indices) {
                    val ek = EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size])
                    if (!seen.add(ek)) continue
                    val adj = edgeMap[ek].orEmpty()
                    val inChartAdj = adj.count { it in chartSet }
                    if (ek in seams || inChartAdj <= 1) {
                        boundaryCount++
                    } else {
                        internalEdges.add(ek)
                    }
                }
            }

            // Detect closed manifold OR cylinder-like tube (2 disconnected boundary loops)
            val needsCut = boundaryCount == 0 || isTubeLikeTopology(mesh, chart, edgeMap, seams)
            if (needsCut && internalEdges.isNotEmpty()) {
                // Cut along a meridian path from min to max dominant axis on the back (-Z) or least-visible side
                val majorAxis = when {
                    spanY >= spanX && spanY >= spanZ -> 1
                    spanX >= spanY && spanX >= spanZ -> 0
                    else -> 2
                }
                val cutEdges = buildMeridianCut(mesh, internalEdges, center, majorAxis, preferBackSideCut)
                seams.addAll(cutEdges)
            }
        }

        if (symmetricX) {
            seams.addAll(findSymmetricEdges(mesh, seams, UvSymmetryAxis.X))
        }
        return seams
    }

    /**
     * Checks whether a face chart has Euler characteristic consistent with a closed tube / torus
     * (2+ boundary loops where a single meridian cut opens it into a topological disk).
     */
    private fun isTubeLikeTopology(
        mesh: EditableMesh,
        chartFaces: List<Int>,
        edgeMap: Map<Long, List<Int>>,
        seams: Set<Long>
    ): Boolean {
        val chartSet = chartFaces.toHashSet()
        val boundaryAdj = HashMap<Int, MutableList<Int>>()
        val seen = HashSet<Long>()
        for (fi in chartFaces) {
            val poly = mesh.faces[fi]
            for (k in poly.indices) {
                val a = poly[k]
                val b = poly[(k + 1) % poly.size]
                val ek = EditableMesh.edgeKey(a, b)
                if (!seen.add(ek)) continue
                val inChart = edgeMap[ek].orEmpty().count { it in chartSet }
                if (ek in seams || inChart <= 1) {
                    boundaryAdj.getOrPut(a) { ArrayList(2) }.add(b)
                    boundaryAdj.getOrPut(b) { ArrayList(2) }.add(a)
                }
            }
        }
        if (boundaryAdj.isEmpty()) return true
        // Count connected boundary components
        val visited = HashSet<Int>(boundaryAdj.size)
        var components = 0
        for (start in boundaryAdj.keys) {
            if (!visited.add(start)) continue
            components++
            if (components >= 2) return true
            val q = ArrayDeque<Int>()
            q.add(start)
            while (q.isNotEmpty()) {
                val u = q.removeFirst()
                for (w in boundaryAdj[u].orEmpty()) {
                    if (visited.add(w)) q.add(w)
                }
            }
        }
        return false
    }

    /**
     * Shortest-weighted Dijkstra path between extreme vertices along [majorAxis], preferring back-side (-Z) edges.
     */
    private fun buildMeridianCut(
        mesh: EditableMesh,
        internalEdges: List<Long>,
        center: Vec3,
        majorAxis: Int,
        preferBack: Boolean
    ): Set<Long> {
        val adj = HashMap<Int, MutableList<Pair<Int, Long>>>()
        val verts = HashSet<Int>()
        for (ek in internalEdges) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            verts.add(a); verts.add(b)
            adj.getOrPut(a) { ArrayList(4) }.add(b to ek)
            adj.getOrPut(b) { ArrayList(4) }.add(a to ek)
        }
        if (verts.size < 2) return emptySet()

        fun axisCoord(v: Int): Float {
            val p = mesh.vertices[v]
            return when (majorAxis) {
                0 -> p.x
                1 -> p.y
                else -> p.z
            }
        }

        // Start/end at extremes along major axis, preferring back (-Z) side
        fun endScore(v: Int, wantMax: Boolean): Float {
            val p = mesh.vertices[v]
            val primary = if (wantMax) axisCoord(v) else -axisCoord(v)
            val backBonus = if (preferBack) -(p.z - center.z) * 0.15f else 0f
            return primary + backBonus
        }

        val startV = verts.maxByOrNull { endScore(it, wantMax = false) } ?: return emptySet()
        val endV = verts.maxByOrNull { endScore(it, wantMax = true) } ?: return emptySet()
        if (startV == endV) return emptySet()

        val dist = HashMap<Int, Float>(verts.size)
        val prev = HashMap<Int, Pair<Int, Long>>(verts.size)
        val pq = java.util.PriorityQueue<Pair<Int, Float>>(compareBy { it.second })
        dist[startV] = 0f
        pq.add(startV to 0f)

        while (pq.isNotEmpty()) {
            val (u, du) = pq.poll() ?: break
            if (u == endV) break
            if (du > (dist[u] ?: Float.POSITIVE_INFINITY)) continue
            val pu = mesh.vertices[u]
            for ((w, ek) in adj[u].orEmpty()) {
                val pw = mesh.vertices[w]
                val segLen = (pw - pu).length().coerceAtLeast(1e-5f)
                val mid = (pu + pw) * 0.5f
                val frontPenalty = if (preferBack) {
                    val dz = mid.z - center.z
                    if (dz > 0f) 1f + dz * 4f else 1f
                } else 1f
                val offPlanePenalty = when (majorAxis) {
                    1 -> 1f + abs(mid.x - center.x) * 2.5f
                    0 -> 1f + abs(mid.y - center.y) * 2.5f
                    else -> 1f + abs(mid.x - center.x) * 2.5f
                }
                val nd = du + segLen * frontPenalty * offPlanePenalty
                if (nd < (dist[w] ?: Float.POSITIVE_INFINITY)) {
                    dist[w] = nd
                    prev[w] = u to ek
                    pq.add(w to nd)
                }
            }
        }

        val cut = LinkedHashSet<Long>()
        var cur = endV
        var guard = 0
        while (cur != startV && guard++ < verts.size + 4) {
            val step = prev[cur] ?: break
            cut.add(step.second)
            cur = step.first
        }
        // Fallback if disconnected inside edge set: cut highest back-plane edges
        if (cut.isEmpty()) {
            val sorted = internalEdges.sortedBy { ek ->
                val a = mesh.vertices[EditableMesh.edgeA(ek)]
                val b = mesh.vertices[EditableMesh.edgeB(ek)]
                abs((a.x + b.x) * 0.5f - center.x) + ((a.z + b.z) * 0.5f - center.z)
            }
            cut.addAll(sorted.take(max(1, sorted.size / 12)))
        }
        return cut
    }

    /**
     * Groups mesh faces into connected charts separated by [seamEdges].
     */
    fun collectCharts(
        mesh: EditableMesh,
        edgeMap: Map<Long, List<Int>>,
        seamEdges: Set<Long>,
        allowedFaces: Set<Int>? = null
    ): List<List<Int>> {
        val fCount = mesh.faces.size
        val visited = BooleanArray(fCount)
        val charts = ArrayList<List<Int>>()
        val q = ArrayDeque<Int>()
        for (start in 0 until fCount) {
            if (visited[start]) continue
            if (allowedFaces != null && start !in allowedFaces) continue
            val chart = ArrayList<Int>()
            visited[start] = true
            q.add(start)
            while (q.isNotEmpty()) {
                val fi = q.removeFirst()
                chart.add(fi)
                val poly = mesh.faces[fi]
                for (k in poly.indices) {
                    val ek = EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size])
                    if (ek in seamEdges) continue
                    val adj = edgeMap[ek] ?: continue
                    for (nb in adj) {
                        if (nb in 0 until fCount && !visited[nb] && (allowedFaces == null || nb in allowedFaces)) {
                            visited[nb] = true
                            q.add(nb)
                        }
                    }
                }
            }
            if (chart.isNotEmpty()) charts.add(chart)
        }
        return charts
    }

    /**
     * Finds symmetric mirror edges across the specified axis passing through mesh bounding center.
     */
    fun findSymmetricEdges(
        mesh: EditableMesh,
        edges: Set<Long>,
        axis: UvSymmetryAxis = UvSymmetryAxis.X
    ): Set<Long> {
        if (edges.isEmpty() || mesh.vertices.isEmpty()) return emptySet()
        val center = mesh.centerOfBounds()
        val (bMin, bMax) = mesh.bounds()
        val diag = (bMax - bMin).length().coerceAtLeast(1e-3f)
        val tolSq = (diag * 0.045f).let { it * it }
        val allEdges = mesh.buildEdgeToFaces().keys

        fun mirrorPt(p: Vec3): Vec3 = when (axis) {
            UvSymmetryAxis.X -> Vec3(2f * center.x - p.x, p.y, p.z)
            UvSymmetryAxis.Y -> Vec3(p.x, 2f * center.y - p.y, p.z)
            UvSymmetryAxis.Z -> Vec3(p.x, p.y, 2f * center.z - p.z)
        }

        fun nearestVert(target: Vec3): Int {
            var best = -1
            var bestD = tolSq
            for (i in mesh.vertices.indices) {
                val p = mesh.vertices[i]
                val dx = p.x - target.x; val dy = p.y - target.y; val dz = p.z - target.z
                val d = dx * dx + dy * dy + dz * dz
                if (d < bestD) { bestD = d; best = i }
            }
            return best
        }

        val out = LinkedHashSet<Long>()
        for (ek in edges) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            if (a !in mesh.vertices.indices || b !in mesh.vertices.indices) continue
            val ma = nearestVert(mirrorPt(mesh.vertices[a]))
            val mb = nearestVert(mirrorPt(mesh.vertices[b]))
            if (ma >= 0 && mb >= 0 && ma != mb) {
                val mk = EditableMesh.edgeKey(ma, mb)
                if (mk in allEdges) out.add(mk)
            }
        }
        return out
    }

    /**
     * Extracts 3D mesh edges that represent UV discontinuity / island boundaries in [uvMap].
     */
    fun extractUvBoundaryEdges(mesh: EditableMesh, uvMap: UvMapData): Set<Long> {
        val fCount = min(mesh.faces.size, uvMap.faceCount)
        if (fCount == 0) return emptySet()
        val offsets = uvMap.buildFaceOffsets()
        // Map 3D edge key -> list of (uvA, uvB) pairs seen on incident faces
        val edgeUvPairs = HashMap<Long, MutableList<Pair<Int, Int>>>(fCount * 2)
        for (fi in 0 until fCount) {
            val poly = mesh.faces[fi]
            val cnt = uvMap.faceUvCounts[fi]
            if (poly.size != cnt || cnt < 3) continue
            val off = offsets[fi]
            for (k in 0 until cnt) {
                val va = poly[k]
                val vb = poly[(k + 1) % cnt]
                val ua = uvMap.faceUvIndices[off + k]
                val ub = uvMap.faceUvIndices[off + (k + 1) % cnt]
                val ek = EditableMesh.edgeKey(va, vb)
                val orderedUv = if (va < vb) ua to ub else ub to ua
                edgeUvPairs.getOrPut(ek) { ArrayList(2) }.add(orderedUv)
            }
        }
        val boundaries = LinkedHashSet<Long>()
        for ((ek, pairs) in edgeUvPairs) {
            if (pairs.size == 1) {
                boundaries.add(ek)
            } else if (pairs.size >= 2) {
                val first = pairs[0]
                if (pairs.any { it != first || it.first < 0 || it.second < 0 }) {
                    boundaries.add(ek)
                }
            }
        }
        return boundaries
    }
}
