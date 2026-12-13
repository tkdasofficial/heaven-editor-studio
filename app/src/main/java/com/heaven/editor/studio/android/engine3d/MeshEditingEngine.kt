package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.AxisConstraint3D
import com.heaven.editor.studio.android.domain.model.EditSelectionMode
import com.heaven.editor.studio.android.domain.model.TransformTool3D
import kotlin.math.*

enum class MergeMode { CENTER, FIRST, LAST, COLLAPSE }

/**
 * Core & Advanced Mesh Editing Engine (Part 2 & Part 3 Geometry Construction).
 * All 25+ core mesh editing features backed by exact indexed polygon geometry processing.
 */
object MeshEditingEngine {

    fun transformVertices(
        mesh: EditableMesh,
        selectedVerts: Set<Int>,
        tool: TransformTool3D,
        dx: Float,
        dy: Float,
        dz: Float,
        axisConstraint: AxisConstraint3D = AxisConstraint3D.ALL,
        proportional: Boolean = false,
        proportionalRadius: Float = 1.5f,
        symmetryX: Boolean = false,
        symmetryY: Boolean = false,
        symmetryZ: Boolean = false
    ): EditableMesh {
        val out = mesh.copy()
        val targets = if (selectedVerts.isEmpty()) out.vertices.indices.toSet() else selectedVerts.filter { it in out.vertices.indices }.toSet()
        if (targets.isEmpty()) return out

        val ax = if (axisConstraint == AxisConstraint3D.ALL || axisConstraint == AxisConstraint3D.X) dx else 0f
        val ay = if (axisConstraint == AxisConstraint3D.ALL || axisConstraint == AxisConstraint3D.Y) dy else 0f
        val az = if (axisConstraint == AxisConstraint3D.ALL || axisConstraint == AxisConstraint3D.Z) dz else 0f

        var cx = 0f; var cy = 0f; var cz = 0f
        for (vi in targets) {
            val v = out.vertices[vi]
            cx += v.x; cy += v.y; cz += v.z
        }
        val pivot = Vec3(cx / targets.size, cy / targets.size, cz / targets.size)

        val weights = FloatArray(out.vertices.size)
        for (vi in targets) weights[vi] = 1f

        if (proportional && proportionalRadius > 0.01f) {
            for (i in out.vertices.indices) {
                if (weights[i] > 0f) continue
                val p = out.vertices[i]
                var minDist = Float.MAX_VALUE
                for (t in targets) {
                    val d = (p - out.vertices[t]).length()
                    if (d < minDist) minDist = d
                }
                if (minDist < proportionalRadius) {
                    val tNorm = (1f - minDist / proportionalRadius).coerceIn(0f, 1f)
                    // Smoothstep falloff
                    weights[i] = tNorm * tNorm * (3f - 2f * tNorm)
                }
            }
        }

        // Apply optional X/Y/Z symmetry matching across mirror planes
        if (symmetryX || symmetryY || symmetryZ) {
            val eps = 0.03f
            val baseTargets = out.vertices.indices.filter { weights[it] > 0f }
            for (src in baseTargets) {
                val sp = out.vertices[src]
                val w = weights[src]
                for (i in out.vertices.indices) {
                    if (weights[i] >= w) continue
                    val q = out.vertices[i]
                    val matchX = !symmetryX || (abs(q.x + sp.x) < eps && abs(q.y - sp.y) < eps && abs(q.z - sp.z) < eps)
                    val matchY = !symmetryY || (abs(q.y + sp.y) < eps && abs(q.x - sp.x) < eps && abs(q.z - sp.z) < eps)
                    val matchZ = !symmetryZ || (abs(q.z + sp.z) < eps && abs(q.x - sp.x) < eps && abs(q.y - sp.y) < eps)
                    if ((symmetryX && abs(q.x + sp.x) < eps && abs(q.y - sp.y) < eps && abs(q.z - sp.z) < eps) ||
                        (symmetryY && abs(q.y + sp.y) < eps && abs(q.x - sp.x) < eps && abs(q.z - sp.z) < eps) ||
                        (symmetryZ && abs(q.z + sp.z) < eps && abs(q.x - sp.x) < eps && abs(q.y - sp.y) < eps)
                    ) {
                        weights[i] = w
                    } else if (matchX && matchY && matchZ && (symmetryX && symmetryY)) {
                        weights[i] = w
                    }
                }
            }
        }

        val movedOrig = out.vertices.map { it }
        for (i in out.vertices.indices) {
            val w = weights[i]
            if (w <= 0f) continue
            val p = movedOrig[i]
            val maskFactor = (1f - out.sculptMasks.getOrElse(i) { 0f }).coerceIn(0f, 1f)
            val effW = w * maskFactor
            if (effW <= 0f) continue

            val targetPos = when (tool) {
                TransformTool3D.MOVE, TransformTool3D.SELECT -> {
                    val sx = if (symmetryX && p.x < -1e-4f && i !in targets) -ax else ax
                    val sy = if (symmetryY && p.y < -1e-4f && i !in targets) -ay else ay
                    val sz = if (symmetryZ && p.z < -1e-4f && i !in targets) -az else az
                    Vec3(p.x + sx * effW, p.y + sy * effW, p.z + sz * effW)
                }
                TransformTool3D.SCALE -> {
                    val sx = 1f + ax * effW
                    val sy = 1f + ay * effW
                    val sz = 1f + az * effW
                    val rel = p - pivot
                    Vec3(pivot.x + rel.x * sx, pivot.y + rel.y * sy, pivot.z + rel.z * sz)
                }
                TransformTool3D.ROTATE -> {
                    val angle = (ax + ay + az) * 0.6f * effW
                    val ca = cos(angle); val sa = sin(angle)
                    val rel = p - pivot
                    val rot = when (axisConstraint) {
                        AxisConstraint3D.X -> Vec3(rel.x, rel.y * ca - rel.z * sa, rel.y * sa + rel.z * ca)
                        AxisConstraint3D.Z -> Vec3(rel.x * ca - rel.y * sa, rel.x * sa + rel.y * ca, rel.z)
                        else -> Vec3(rel.x * ca - rel.z * sa, rel.y, rel.x * sa + rel.z * ca)
                    }
                    pivot + rot
                }
            }
            out.vertices[i] = targetPos
        }
        out.recomputeNormals()
        return out
    }

    fun extrudeFaces(
        mesh: EditableMesh,
        faceIndices: Set<Int>,
        amount: Float = 0.4f,
        individual: Boolean = false
    ): Pair<EditableMesh, Set<Int>> {
        val validFaces = faceIndices.filter { it in mesh.faces.indices }.toSet()
        if (validFaces.isEmpty()) return mesh.copy() to emptySet()
        val out = mesh.copy()

        if (individual) {
            val newFaces = LinkedHashSet<Int>()
            val removed = BooleanArray(out.faces.size)
            for (fi in validFaces) removed[fi] = true
            val origFaces = ArrayList(out.faces)
            out.faces.clear()
            for (fi in origFaces.indices) {
                if (!removed[fi]) out.faces.add(origFaces[fi])
            }

            for (fi in validFaces) {
                val poly = origFaces[fi]
                val n = mesh.faceNormal(fi)
                val newPoly = IntArray(poly.size) { k ->
                    val ov = poly[k]
                    out.addVertex(
                        out.vertices[ov] + n * amount,
                        uv = out.uvs.getOrNull(ov),
                        color = out.vertexColors.getOrNull(ov)
                    )
                }
                for (k in poly.indices) {
                    val nk = (k + 1) % poly.size
                    out.faces.add(intArrayOf(poly[k], poly[nk], newPoly[nk], newPoly[k]))
                }
                newFaces.add(out.faces.size)
                out.faces.add(newPoly)
            }
            out.recomputeNormals()
            return out to newFaces
        }

        // Region extrude: average normal across selected faces, duplicate boundary vertices and bridge boundary edges
        val edgeMap = out.buildEdgeToFaces()
        var avgN = Vec3(0f, 0f, 0f)
        for (fi in validFaces) avgN += out.faceNormal(fi)
        avgN = avgN.normalized()

        val selectedVerts = HashSet<Int>()
        for (fi in validFaces) for (v in out.faces[fi]) selectedVerts.add(v)

        val remap = HashMap<Int, Int>(selectedVerts.size)
        for (v in selectedVerts) {
            remap[v] = out.addVertex(
                out.vertices[v] + avgN * amount,
                uv = out.uvs.getOrNull(v),
                color = out.vertexColors.getOrNull(v)
            )
        }

        // Boundary directed edges inside validFaces (edges shared with unselected face or outer boundary)
        val sideQuads = ArrayList<IntArray>()
        for (fi in validFaces) {
            val poly = out.faces[fi]
            for (k in poly.indices) {
                val a = poly[k]; val b = poly[(k + 1) % poly.size]
                val adj = edgeMap[EditableMesh.edgeKey(a, b)].orEmpty()
                val isBoundary = adj.size < 2 || adj.any { it !in validFaces }
                if (isBoundary) {
                    val na = remap[a] ?: a
                    val nb = remap[b] ?: b
                    sideQuads.add(intArrayOf(a, b, nb, na))
                }
            }
        }

        val newCapFaces = LinkedHashSet<Int>()
        for (fi in validFaces) {
            val poly = out.faces[fi]
            out.faces[fi] = IntArray(poly.size) { k -> remap[poly[k]] ?: poly[k] }
            newCapFaces.add(fi)
        }
        out.faces.addAll(sideQuads)
        out.recomputeNormals()
        return out to newCapFaces
    }

    fun extrudeEdges(mesh: EditableMesh, edgeKeys: Set<Long>, offset: Vec3): Pair<EditableMesh, Set<Long>> {
        if (edgeKeys.isEmpty()) return mesh.copy() to emptySet()
        val out = mesh.copy()
        val verts = HashSet<Int>()
        for (ek in edgeKeys) {
            verts.add(EditableMesh.edgeA(ek))
            verts.add(EditableMesh.edgeB(ek))
        }
        val remap = HashMap<Int, Int>()
        for (v in verts) {
            if (v in out.vertices.indices) {
                remap[v] = out.addVertex(out.vertices[v] + offset, out.uvs.getOrNull(v), out.vertexColors.getOrNull(v))
            }
        }
        val newEdges = LinkedHashSet<Long>()
        for (ek in edgeKeys) {
            val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
            val na = remap[a] ?: continue
            val nb = remap[b] ?: continue
            out.faces.add(intArrayOf(a, b, nb, na))
            newEdges.add(EditableMesh.edgeKey(na, nb))
        }
        out.recomputeNormals()
        return out to newEdges
    }

    fun extrudeVertices(mesh: EditableMesh, vertIndices: Set<Int>, offset: Vec3): Pair<EditableMesh, Set<Int>> {
        val valid = vertIndices.filter { it in mesh.vertices.indices }
        if (valid.isEmpty()) return mesh.copy() to emptySet()
        val out = mesh.copy()
        val added = LinkedHashSet<Int>()
        for (v in valid) {
            val nv = out.addVertex(out.vertices[v] + offset, out.uvs.getOrNull(v), out.vertexColors.getOrNull(v))
            added.add(nv)
        }
        if (valid.size >= 2 && added.size >= 2) {
            val origList = valid.toList()
            val newList = added.toList()
            for (i in 0 until origList.size - 1) {
                out.faces.add(intArrayOf(origList[i], origList[i + 1], newList[i + 1], newList[i]))
            }
        }
        out.recomputeNormals()
        return out to added
    }

    fun insetFaces(
        mesh: EditableMesh,
        faceIndices: Set<Int>,
        thickness: Float = 0.22f,
        depth: Float = 0f,
        individual: Boolean = true
    ): Pair<EditableMesh, Set<Int>> {
        val valid = faceIndices.filter { it in mesh.faces.indices }.toSet()
        if (valid.isEmpty()) return mesh.copy() to emptySet()
        val t = thickness.coerceIn(0.03f, 0.85f)
        val out = mesh.copy()
        val newCapFaces = LinkedHashSet<Int>()

        if (individual || valid.size == 1) {
            val origFaces = ArrayList(out.faces)
            val removed = BooleanArray(origFaces.size)
            for (fi in valid) removed[fi] = true
            out.faces.clear()
            for (fi in origFaces.indices) {
                if (!removed[fi]) out.faces.add(origFaces[fi])
            }

            for (fi in valid) {
                val poly = origFaces[fi]
                val c = mesh.faceCentroid(fi)
                val n = mesh.faceNormal(fi)
                val inner = IntArray(poly.size) { k ->
                    val ov = poly[k]
                    val p = out.vertices[ov]
                    val np = p + (c - p) * t + n * depth
                    out.addVertex(np, out.uvs.getOrNull(ov), out.vertexColors.getOrNull(ov))
                }
                for (k in poly.indices) {
                    val nk = (k + 1) % poly.size
                    out.faces.add(intArrayOf(poly[k], poly[nk], inner[nk], inner[k]))
                }
                newCapFaces.add(out.faces.size)
                out.faces.add(inner)
            }
        } else {
            // Region inset
            val (ext, caps) = extrudeFaces(out, valid, amount = depth, individual = false)
            var avgCenter = Vec3(0f, 0f, 0f)
            val capVerts = HashSet<Int>()
            for (fi in caps) for (v in ext.faces[fi]) capVerts.add(v)
            for (v in capVerts) avgCenter += ext.vertices[v]
            if (capVerts.isNotEmpty()) {
                avgCenter = avgCenter * (1f / capVerts.size)
                for (v in capVerts) {
                    val p = ext.vertices[v]
                    ext.vertices[v] = p + (avgCenter - p) * t
                }
            }
            ext.recomputeNormals()
            return ext to caps
        }

        out.recomputeNormals()
        return out to newCapFaces
    }

    fun bevelEdges(
        mesh: EditableMesh,
        edgeKeys: Set<Long>,
        width: Float = 0.14f,
        segments: Int = 1,
        profile: Float = 0.5f
    ): EditableMesh {
        if (edgeKeys.isEmpty() || width <= 1e-4f) return mesh.copy()
        val segs = segments.coerceIn(1, 12)
        val prof = profile.coerceIn(0.05f, 1.0f)
        val out = mesh.copy()
        if (out.normals.size != out.vertices.size) out.recomputeNormals()
        val origVertsSnapshot = out.vertices.toList()
        val edgeMap = out.buildEdgeToFaces()
        val vToFaces = out.buildVertexToFaces()
        val targetVerts = HashSet<Int>()
        for (ek in edgeKeys) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            if (a in origVertsSnapshot.indices) targetVerts.add(a)
            if (b in origVertsSnapshot.indices) targetVerts.add(b)
        }

        fun lerpUv(uIdx: Int, vIdx: Int, t: Float): Pair<Float, Float>? {
            val uvU = out.uvs.getOrNull(uIdx)
            val uvV = out.uvs.getOrNull(vIdx)
            if (uvU == null && uvV == null) return null
            val a = uvU ?: uvV!!
            val b = uvV ?: uvU!!
            return (a.first + (b.first - a.first) * t) to (a.second + (b.second - a.second) * t)
        }

        fun lerpCol(uIdx: Int, vIdx: Int, t: Float): Vec3? {
            val cU = out.vertexColors.getOrNull(uIdx)
            val cV = out.vertexColors.getOrNull(vIdx)
            if (cU == null && cV == null) return null
            val a = cU ?: cV!!
            val b = cV ?: cU!!
            return Vec3(
                a.x + (b.x - a.x) * t,
                a.y + (b.y - a.y) * t,
                a.z + (b.z - a.z) * t
            )
        }

        // 1. Place corner anchors:
        // - Along an unbeveled edge adjacent to a beveled edge -> shared vertex (curV, nonBeveledEdgeKey)
        // - Inside a face where both adjacent edges at curV are beveled -> per-(face, curV) corner vertex
        val cornerVerts = HashMap<Pair<Int, Int>, Int>()       // (faceIdx, oldVert) -> newVert
        val slidEdgeVerts = HashMap<Pair<Int, Long>, Int>()    // (oldVert, unBeveledEdgeKey) -> newVert

        fun getOrCreateSlidAlongEdge(curV: Int, otherV: Int): Int {
            val ek = EditableMesh.edgeKey(curV, otherV)
            return slidEdgeVerts.getOrPut(curV to ek) {
                val p = origVertsSnapshot[curV]
                val d = origVertsSnapshot[otherV] - p
                val len = d.length().coerceAtLeast(1e-4f)
                val step = min(width, len * 0.42f)
                val t = (step / len).coerceIn(0f, 0.42f)
                out.addVertex(p + d * t, lerpUv(curV, otherV, t), lerpCol(curV, otherV, t))
            }
        }

        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            if (poly.size < 3) continue
            val c = out.faceCentroid(fi)
            for (k in poly.indices) {
                val prevV = poly[(k - 1 + poly.size) % poly.size]
                val curV = poly[k]
                val nextV = poly[(k + 1) % poly.size]
                val ePrev = EditableMesh.edgeKey(prevV, curV)
                val eNext = EditableMesh.edgeKey(curV, nextV)
                val bPrev = ePrev in edgeKeys
                val bNext = eNext in edgeKeys
                when {
                    bPrev && !bNext -> cornerVerts[fi to curV] = getOrCreateSlidAlongEdge(curV, nextV)
                    !bPrev && bNext -> cornerVerts[fi to curV] = getOrCreateSlidAlongEdge(curV, prevV)
                    bPrev && bNext -> {
                        val p = origVertsSnapshot[curV]
                        val d1 = origVertsSnapshot[nextV] - p
                        val l1 = d1.length().coerceAtLeast(1e-4f)
                        val t1 = (min(width, l1 * 0.42f) / l1).coerceIn(0f, 0.42f)
                        val d2 = origVertsSnapshot[prevV] - p
                        val l2 = d2.length().coerceAtLeast(1e-4f)
                        val t2 = (min(width, l2 * 0.42f) / l2).coerceIn(0f, 0.42f)
                        var offset = d1 * t1 + d2 * t2
                        if (offset.length() < 1e-5f) offset = (c - p) * 0.2f
                        val uvVal = lerpUv(curV, nextV, t1)?.let { uv1 ->
                            val uv0 = out.uvs.getOrNull(curV) ?: uv1
                            val uv2 = lerpUv(curV, prevV, t2) ?: uv0
                            (uv1.first + uv2.first - uv0.first) to (uv1.second + uv2.second - uv0.second)
                        }
                        val colVal = lerpCol(curV, nextV, t1)?.let { c1 ->
                            val c0 = out.vertexColors.getOrNull(curV) ?: c1
                            val c2 = lerpCol(curV, prevV, t2) ?: c0
                            Vec3(c1.x + c2.x - c0.x, c1.y + c2.y - c0.y, c1.z + c2.z - c0.z)
                        }
                        cornerVerts[fi to curV] = out.addVertex(p + offset, uvVal, colVal)
                    }
                }
            }
        }

        // 2. Rational quadratic Bezier rounded bevel profile arc generator keyed canonically by (origV, minEnd, maxEnd)
        val arcCache = HashMap<Triple<Int, Int, Int>, List<Int>>()
        fun getOrCreateArc(origV: Int, startV: Int, endV: Int): List<Int> {
            if (startV == endV) return List(segs + 1) { startV }
            if (segs == 1) return listOf(startV, endV)
            val flip = startV > endV
            val minV = if (flip) endV else startV
            val maxV = if (flip) startV else endV
            val key = Triple(origV, minV, maxV)
            val canonical = arcCache.getOrPut(key) {
                val p0 = out.vertices[minV]
                val p1 = out.vertices[maxV]
                val vCtrl = origVertsSnapshot[origV]
                val d0 = p0 - vCtrl
                val d1 = p1 - vCtrl
                val pts = ArrayList<Int>(segs + 1)
                pts.add(minV)
                if (d0.length() > 1e-5f && d1.length() > 1e-5f) {
                    val cosAlpha = d0.normalized().dot(d1.normalized()).coerceIn(-0.98f, 0.98f)
                    val sinHalf = sqrt(((1f - cosAlpha) * 0.5f).coerceIn(0.01f, 0.99f))
                    // profile == 0.5f -> exact circular arc weight sin(theta/2)
                    val wCtrl = if (prof <= 0.5f) {
                        sinHalf * (prof / 0.5f)
                    } else {
                        sinHalf * (1f + ((prof - 0.5f) / 0.5f) * 2.5f)
                    }
                    for (s in 1 until segs) {
                        val t = s / segs.toFloat()
                        val b0 = (1f - t) * (1f - t)
                        val b1 = 2f * wCtrl * (1f - t) * t
                        val b2 = t * t
                        val denom = (b0 + b1 + b2).coerceAtLeast(1e-5f)
                        val pos = (p0 * b0 + vCtrl * b1 + p1 * b2) * (1f / denom)
                        pts.add(out.addVertex(pos, lerpUv(minV, maxV, t), lerpCol(minV, maxV, t)))
                    }
                } else {
                    for (s in 1 until segs) {
                        val t = s / segs.toFloat()
                        val pos = p0 + (p1 - p0) * t
                        pts.add(out.addVertex(pos, lerpUv(minV, maxV, t), lerpCol(minV, maxV, t)))
                    }
                }
                pts.add(maxV)
                pts
            }
            return if (flip) canonical.reversed() else canonical
        }

        // 3. Rebuild original faces: replace modified corners, and splice full curved arcs into un-beveled end-cap faces
        val newFaces = ArrayList<IntArray>(out.faces.size + edgeKeys.size * segs)
        val remainingUnreplacedTargetVerts = HashSet<Int>()

        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            if (poly.size < 3) continue
            val rebuilt = ArrayList<Int>(poly.size + segs)
            for (k in poly.indices) {
                val prevV = poly[(k - 1 + poly.size) % poly.size]
                val curV = poly[k]
                val nextV = poly[(k + 1) % poly.size]
                val directCorner = cornerVerts[fi to curV]
                if (directCorner != null) {
                    rebuilt.add(directCorner)
                } else {
                    val sPrev = slidEdgeVerts[curV to EditableMesh.edgeKey(prevV, curV)]
                    val sNext = slidEdgeVerts[curV to EditableMesh.edgeKey(curV, nextV)]
                    if (sPrev != null && sNext != null && sPrev != sNext) {
                        rebuilt.addAll(getOrCreateArc(curV, sPrev, sNext))
                    } else {
                        if (curV in targetVerts && (sPrev != null || sNext != null)) {
                            remainingUnreplacedTargetVerts.add(curV)
                        }
                        rebuilt.add(curV)
                    }
                }
            }
            val cleaned = ArrayList<Int>(rebuilt.size)
            for (v in rebuilt) {
                if (cleaned.isEmpty() || cleaned.last() != v) cleaned.add(v)
            }
            if (cleaned.size >= 2 && cleaned.first() == cleaned.last()) cleaned.removeAt(cleaned.lastIndex)
            if (cleaned.size >= 3) newFaces.add(cleaned.toIntArray())
        }

        fun emitOrientedPoly(pts: IntArray, refNormal: Vec3) {
            val distinct = pts.distinct()
            if (distinct.size < 3) return
            val n = computePolyNormal(out.vertices, pts)
            newFaces.add(if (n.dot(refNormal) >= 0f) pts else pts.reversedArray())
        }

        // 4. Bridge rounded bevel quad strips across every beveled edge (including boundary edges)
        for (ek in edgeKeys) {
            val a = EditableMesh.edgeA(ek)
            val b = EditableMesh.edgeB(ek)
            val adj = edgeMap[ek].orEmpty()
            if (adj.size == 2) {
                val f0 = adj[0]
                val f1 = adj[1]
                val a0 = cornerVerts[f0 to a] ?: a
                val b0 = cornerVerts[f0 to b] ?: b
                val a1 = cornerVerts[f1 to a] ?: a
                val b1 = cornerVerts[f1 to b] ?: b
                if (a0 != a1 || b0 != b1) {
                    val nAvg = (out.faceNormal(f0) + out.faceNormal(f1)).normalized()
                    val arcA = getOrCreateArc(a, a0, a1)
                    val arcB = getOrCreateArc(b, b0, b1)
                    for (s in 0 until segs) {
                        val sa0 = arcA[s]
                        val sa1 = arcA[s + 1]
                        val sb0 = arcB[s]
                        val sb1 = arcB[s + 1]
                        when {
                            sa0 == sa1 && sb0 == sb1 -> Unit
                            sa0 == sa1 -> emitOrientedPoly(intArrayOf(sa0, sb0, sb1), nAvg)
                            sb0 == sb1 -> emitOrientedPoly(intArrayOf(sa0, sb0, sa1), nAvg)
                            else -> emitOrientedPoly(intArrayOf(sa0, sb0, sb1, sa1), nAvg)
                        }
                    }
                    // If either endpoint was still shared by multi-face fan polygons, cap the bevel end cleanly
                    if (a in remainingUnreplacedTargetVerts && a != a0 && a != a1) {
                        for (s in 0 until segs) {
                            emitOrientedPoly(intArrayOf(arcA[s], arcA[s + 1], a), nAvg)
                        }
                    }
                    if (b in remainingUnreplacedTargetVerts && b != b0 && b != b1) {
                        for (s in 0 until segs) {
                            emitOrientedPoly(intArrayOf(arcB[s], arcB[s + 1], b), nAvg)
                        }
                    }
                }
            } else if (adj.size == 1) {
                val f0 = adj[0]
                val n0 = out.faceNormal(f0)
                val a0 = cornerVerts[f0 to a] ?: a
                val b0 = cornerVerts[f0 to b] ?: b
                if (a0 != a || b0 != b) {
                    val arcA = getOrCreateArc(a, a0, a)
                    val arcB = getOrCreateArc(b, b0, b)
                    for (s in 0 until segs) {
                        val sa0 = arcA[s]
                        val sa1 = arcA[s + 1]
                        val sb0 = arcB[s]
                        val sb1 = arcB[s + 1]
                        when {
                            sa0 == sa1 && sb0 == sb1 -> Unit
                            sa0 == sa1 -> emitOrientedPoly(intArrayOf(sa0, sb0, sb1), n0)
                            sb0 == sb1 -> emitOrientedPoly(intArrayOf(sa0, sb0, sa1), n0)
                            else -> emitOrientedPoly(intArrayOf(sa0, sb0, sb1, sa1), n0)
                        }
                    }
                }
            }
        }

        // 5. Fill rounded corner patches at vertices touched by >= 3 corner anchors
        for (v in targetVerts) {
            val adjFaces = vToFaces.getOrNull(v).orEmpty()
            val corners = adjFaces.mapNotNull { fi -> cornerVerts[fi to v] }.distinct()
            if (corners.size >= 3) {
                val center = corners.fold(Vec3(0f, 0f, 0f)) { acc, idx -> acc + out.vertices[idx] } * (1f / corners.size)
                val refN = out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }.normalized()
                val sortedCorners = sortPolygonPointsAroundNormal(corners, out.vertices, center, refN)
                if (segs == 1) {
                    emitOrientedPoly(sortedCorners.toIntArray(), refN)
                } else {
                    // Build cyclic boundary loop concatenating the exact edge-bevel arcs between consecutive corners
                    val boundaryRing = ArrayList<Int>(sortedCorners.size * segs)
                    for (ci in sortedCorners.indices) {
                        val c0 = sortedCorners[ci]
                        val c1 = sortedCorners[(ci + 1) % sortedCorners.size]
                        val canonicalKey = if (c0 <= c1) Triple(v, c0, c1) else Triple(v, c1, c0)
                        val segArc = if (arcCache.containsKey(canonicalKey)) {
                            getOrCreateArc(v, c0, c1)
                        } else {
                            // Connect across corner gap if not directly linked by a beveled edge
                            getOrCreateArc(v, c0, c1)
                        }
                        for (s in 0 until segArc.size - 1) {
                            boundaryRing.add(segArc[s])
                        }
                    }
                    // Compute rounded corner apex blended between corner centroid and original corner vertex V
                    val vOrig = origVertsSnapshot[v]
                    val avgHalfCos = corners.mapNotNull { ci ->
                        val aVec = out.vertices[ci] - vOrig
                        val cVec = center - vOrig
                        if (aVec.length() > 1e-5f && cVec.length() > 1e-5f) {
                            aVec.normalized().dot(cVec.normalized())
                        } else null
                    }.takeIf { it.isNotEmpty() }?.average()?.toFloat()?.coerceIn(0f, 0.98f) ?: 0f
                    val wBase = sqrt(((1f - avgHalfCos) * 0.5f).coerceIn(0.05f, 0.95f))
                    val wApex = if (prof <= 0.5f) {
                        wBase * (prof / 0.5f)
                    } else {
                        wBase * (1f + ((prof - 0.5f) / 0.5f) * 2.2f)
                    }
                    val pApex = (center + vOrig * wApex) * (1f / (1f + wApex))
                    val avgUv = corners.mapNotNull { out.uvs.getOrNull(it) }.takeIf { it.isNotEmpty() }?.let { list ->
                        (list.sumOf { it.first.toDouble() } / list.size).toFloat() to
                            (list.sumOf { it.second.toDouble() } / list.size).toFloat()
                    }
                    val avgCol = corners.mapNotNull { out.vertexColors.getOrNull(it) }.takeIf { it.isNotEmpty() }?.let { list ->
                        var sx = 0f; var sy = 0f; var sz = 0f
                        for (cv in list) { sx += cv.x; sy += cv.y; sz += cv.z }
                        val inv = 1f / list.size
                        Vec3(sx * inv, sy * inv, sz * inv)
                    }
                    val apexIdx = out.addVertex(pApex, avgUv, avgCol)

                    if (segs == 2 || boundaryRing.size < 4) {
                        for (bi in boundaryRing.indices) {
                            val b0 = boundaryRing[bi]
                            val b1 = boundaryRing[(bi + 1) % boundaryRing.size]
                            emitOrientedPoly(intArrayOf(b0, b1, apexIdx), refN)
                        }
                    } else {
                        // Add 1 curved concentric mid-ring so multi-segment corners have spherical quad rings
                        val midRing = ArrayList<Int>(boundaryRing.size)
                        for (bi in boundaryRing) {
                            val bPos = out.vertices[bi]
                            val wMid = wApex * 0.85f
                            val midPos = (bPos * 0.25f + vOrig * wMid + pApex * 0.25f) * (1f / (0.5f + wMid))
                            midRing.add(out.addVertex(midPos, lerpUv(bi, apexIdx, 0.5f), lerpCol(bi, apexIdx, 0.5f)))
                        }
                        for (bi in boundaryRing.indices) {
                            val next = (bi + 1) % boundaryRing.size
                            emitOrientedPoly(intArrayOf(boundaryRing[bi], boundaryRing[next], midRing[next], midRing[bi]), refN)
                            emitOrientedPoly(intArrayOf(midRing[bi], midRing[next], apexIdx), refN)
                        }
                    }
                }
            }
        }

        out.faces.clear()
        out.faces.addAll(newFaces)
        out.recomputeNormals()
        return out
    }

    fun bevelVertices(mesh: EditableMesh, vertIndices: Set<Int>, width: Float = 0.16f): EditableMesh {
        val valid = vertIndices.filter { it in mesh.vertices.indices }.toSet()
        if (valid.isEmpty()) return mesh.copy()
        val out = mesh.copy()
        val vToFaces = out.buildVertexToFaces()
        val cornerMap = HashMap<Pair<Int, Int>, Int>()
        val newFaces = ArrayList<IntArray>()

        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            val resultPoly = ArrayList<Int>(poly.size + 2)
            for (k in poly.indices) {
                val cur = poly[k]
                if (cur !in valid) {
                    resultPoly.add(cur)
                } else {
                    val prev = poly[(k - 1 + poly.size) % poly.size]
                    val next = poly[(k + 1) % poly.size]
                    val p = out.vertices[cur]
                    val dPrev = out.vertices[prev] - p
                    val dNext = out.vertices[next] - p
                    val t1 = (width / dPrev.length().coerceAtLeast(1e-4f)).coerceIn(0.05f, 0.45f)
                    val t2 = (width / dNext.length().coerceAtLeast(1e-4f)).coerceIn(0.05f, 0.45f)
                    val c1 = out.addVertex(p + dPrev * t1, out.uvs.getOrNull(cur), out.vertexColors.getOrNull(cur))
                    val c2 = out.addVertex(p + dNext * t2, out.uvs.getOrNull(cur), out.vertexColors.getOrNull(cur))
                    resultPoly.add(c1)
                    resultPoly.add(c2)
                    cornerMap[fi to cur] = c1
                }
            }
            newFaces.add(resultPoly.toIntArray())
        }

        for (v in valid) {
            val adjFaces = vToFaces.getOrNull(v).orEmpty()
            val pts = ArrayList<Int>()
            for (fi in adjFaces) {
                val poly = newFaces[fi]
                // Add both split corners near v
                cornerMap[fi to v]?.let { pts.add(it) }
                for (idx in poly) {
                    if (idx >= mesh.vertices.size && (out.vertices[idx] - out.vertices[v]).length() <= width * 1.15f) {
                        if (idx !in pts) pts.add(idx)
                    }
                }
            }
            val unique = pts.distinct()
            if (unique.size >= 3) {
                val c = unique.fold(Vec3(0f, 0f, 0f)) { acc, i -> acc + out.vertices[i] } * (1f / unique.size)
                val sorted = sortPolygonPointsAroundNormal(unique, out.vertices, c, out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) })
                newFaces.add(sorted.toIntArray())
            }
        }
        out.faces.clear()
        out.faces.addAll(newFaces)
        val clean = MeshTopologyEngine.cleanupMesh(out)
        clean.recomputeNormals()
        return clean
    }

    fun subdivideSimple(mesh: EditableMesh, levels: Int = 1, targetFaces: Set<Int>? = null): EditableMesh {
        var cur = mesh.copy()
        repeat(levels.coerceIn(1, 3)) {
            if (cur.vertices.size + cur.faces.size * 3 > EditableMesh.MAX_GPU_SHORT_VERTS) return cur
            val next = EditableMesh(doubleSided = cur.doubleSided, sourceSummary = cur.sourceSummary)
            cur.vertices.forEachIndexed { idx, v ->
                next.addVertex(v, cur.uvs.getOrNull(idx), cur.vertexColors.getOrNull(idx), cur.sculptMasks.getOrElse(idx) { 0f }, cur.vertexCreases.getOrElse(idx) { 0f })
            }
            val edgeMid = HashMap<Long, Int>()
            fun getMid(a: Int, b: Int): Int {
                val ek = EditableMesh.edgeKey(a, b)
                edgeMid[ek]?.let { return it }
                val mp = (cur.vertices[a] + cur.vertices[b]) * 0.5f
                val mUv = if (cur.uvs.size > max(a, b)) ((cur.uvs[a].first + cur.uvs[b].first) * 0.5f to (cur.uvs[a].second + cur.uvs[b].second) * 0.5f) else null
                val mCol = if (cur.vertexColors.size > max(a, b)) (cur.vertexColors[a] + cur.vertexColors[b]) * 0.5f else null
                val idx = next.addVertex(mp, mUv, mCol)
                edgeMid[ek] = idx
                cur.edgeCreases[ek]?.let { cw ->
                    next.edgeCreases[EditableMesh.edgeKey(a, idx)] = cw
                    next.edgeCreases[EditableMesh.edgeKey(idx, b)] = cw
                }
                return idx
            }

            for (fi in cur.faces.indices) {
                val poly = cur.faces[fi]
                if (targetFaces != null && fi !in targetFaces) {
                    next.faces.add(poly.copyOf())
                    continue
                }
                if (poly.size == 3) {
                    val ab = getMid(poly[0], poly[1])
                    val bc = getMid(poly[1], poly[2])
                    val ca = getMid(poly[2], poly[0])
                    next.faces.add(intArrayOf(poly[0], ab, ca))
                    next.faces.add(intArrayOf(ab, poly[1], bc))
                    next.faces.add(intArrayOf(ca, bc, poly[2]))
                    next.faces.add(intArrayOf(ab, bc, ca))
                } else if (poly.size >= 4) {
                    val cIdx = next.addVertex(cur.faceCentroid(fi))
                    val mids = IntArray(poly.size) { k -> getMid(poly[k], poly[(k + 1) % poly.size]) }
                    for (k in poly.indices) {
                        val prevMid = mids[(k - 1 + poly.size) % poly.size]
                        next.faces.add(intArrayOf(poly[k], mids[k], cIdx, prevMid))
                    }
                }
            }
            next.recomputeNormals()
            cur = next
        }
        return cur
    }

    /**
     * Full Catmull-Clark Subdivision with edge & vertex crease weighting.
     */
    fun subdivideCatmullClark(mesh: EditableMesh, levels: Int = 1): EditableMesh {
        var cur = mesh.copy()
        repeat(levels.coerceIn(1, 3)) {
            if (cur.vertices.size + cur.faces.size * 4 > EditableMesh.MAX_GPU_SHORT_VERTS) return cur
            val edgeMap = cur.buildEdgeToFaces()
            val vertFaces = cur.buildVertexToFaces()
            val vertNeighbors = cur.buildVertexNeighbors()

            val next = EditableMesh(doubleSided = cur.doubleSided, sourceSummary = cur.sourceSummary)

            // 1. Face points
            val facePts = IntArray(cur.faces.size) { fi ->
                val c = cur.faceCentroid(fi)
                next.addVertex(c)
            }

            // 2. Edge points (respect edgeCreases sharpness 0..1)
            val edgePts = HashMap<Long, Int>(edgeMap.size)
            val pendingEdgeCreases = ArrayList<Triple<Int, Int, Float>>()
            for ((ek, adj) in edgeMap) {
                val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                val mid = (cur.vertices[a] + cur.vertices[b]) * 0.5f
                val crease = cur.edgeCreases[ek]?.coerceIn(0f, 1f) ?: 0f
                val pt = if (adj.size == 2 && crease < 0.99f) {
                    val fAvg = (cur.vertices[facePts[adj[0]]] + cur.vertices[facePts[adj[1]]]) * 0.5f
                    val smoothPt = (mid + fAvg) * 0.5f
                    smoothPt * (1f - crease) + mid * crease
                } else mid
                val idx = next.addVertex(pt)
                edgePts[ek] = idx
                if (crease > 0.05f) {
                    val decayed = (crease - 0.35f).coerceAtLeast(0f)
                    if (decayed > 0.05f) {
                        pendingEdgeCreases += Triple(a, idx, decayed)
                        pendingEdgeCreases += Triple(b, idx, decayed)
                    }
                }
            }

            // 3. Updated original vertices
            val vertRemap = IntArray(cur.vertices.size)
            for (v in cur.vertices.indices) {
                val p = cur.vertices[v]
                val vCrease = cur.vertexCreases.getOrElse(v) { 0f }.coerceIn(0f, 1f)
                val adjF = vertFaces[v]
                val adjV = vertNeighbors[v]
                val boundaryVert = adjV.any { n -> edgeMap[EditableMesh.edgeKey(v, n)].orEmpty().size == 1 }
                val newPos = when {
                    vCrease >= 0.99f || adjF.isEmpty() -> p
                    boundaryVert -> {
                        val bNeighbors = adjV.filter { n -> edgeMap[EditableMesh.edgeKey(v, n)].orEmpty().size == 1 }
                        if (bNeighbors.size >= 2) {
                            p * 0.75f + (cur.vertices[bNeighbors[0]] + cur.vertices[bNeighbors[1]]) * 0.125f
                        } else p
                    }
                    else -> {
                        val n = adjF.size.toFloat()
                        var fAvg = Vec3(0f, 0f, 0f)
                        for (fi in adjF) fAvg += next.vertices[facePts[fi]]
                        fAvg = fAvg * (1f / n)

                        var rAvg = Vec3(0f, 0f, 0f)
                        for (nb in adjV) rAvg += (p + cur.vertices[nb]) * 0.5f
                        rAvg = rAvg * (1f / adjV.size.coerceAtLeast(1))

                        val smoothV = (fAvg + rAvg * 2f + p * (n - 3f)) * (1f / n)
                        smoothV * (1f - vCrease) + p * vCrease
                    }
                }
                vertRemap[v] = next.addVertex(newPos, cur.uvs.getOrNull(v), cur.vertexColors.getOrNull(v), cur.sculptMasks.getOrElse(v) { 0f }, (vCrease - 0.35f).coerceAtLeast(0f))
            }

            for ((origV, edgePtIdx, cw) in pendingEdgeCreases) {
                next.edgeCreases[EditableMesh.edgeKey(vertRemap[origV], edgePtIdx)] = cw
            }

            // 4. Emit quads
            for (fi in cur.faces.indices) {
                val poly = cur.faces[fi]
                val fp = facePts[fi]
                for (k in poly.indices) {
                    val v = poly[k]
                    val prev = poly[(k - 1 + poly.size) % poly.size]
                    val nxt = poly[(k + 1) % poly.size]
                    val epNext = edgePts[EditableMesh.edgeKey(v, nxt)] ?: continue
                    val epPrev = edgePts[EditableMesh.edgeKey(prev, v)] ?: continue
                    next.faces.add(intArrayOf(vertRemap[v], epNext, fp, epPrev))
                }
            }
            next.recomputeNormals()
            cur = next
        }
        return cur
    }

    fun mergeVertices(mesh: EditableMesh, vertIndices: Set<Int>, mode: MergeMode = MergeMode.CENTER): EditableMesh {
        val valid = vertIndices.filter { it in mesh.vertices.indices }
        if (valid.size < 2) return mesh.copy()
        val out = mesh.copy()
        val targetPos = when (mode) {
            MergeMode.FIRST -> out.vertices[valid.first()]
            MergeMode.LAST -> out.vertices[valid.last()]
            MergeMode.CENTER, MergeMode.COLLAPSE -> {
                var sum = Vec3(0f, 0f, 0f)
                for (v in valid) sum += out.vertices[v]
                sum * (1f / valid.size)
            }
        }
        val keep = valid.first()
        out.vertices[keep] = targetPos
        val mergedSet = valid.toSet()
        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            val cleaned = ArrayList<Int>(poly.size)
            for (v in poly) {
                val nv = if (v in mergedSet) keep else v
                if (cleaned.isEmpty() || cleaned.last() != nv) cleaned.add(nv)
            }
            if (cleaned.size >= 2 && cleaned.first() == cleaned.last()) cleaned.removeAt(cleaned.lastIndex)
            out.faces[fi] = cleaned.toIntArray()
        }
        out.faces.removeAll { it.size < 3 || it.distinct().size < 3 }
        return MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f)
    }

    private inline fun packedGridKey(gx: Int, gy: Int, gz: Int): Long {
        return (gx.toLong() and 0x1FFFFFL) or
            ((gy.toLong() and 0x1FFFFFL) shl 21) or
            ((gz.toLong() and 0x1FFFFFL) shl 42)
    }

    fun weldByDistance(mesh: EditableMesh, threshold: Float = 0.008f, targetVerts: Set<Int>? = null): Pair<EditableMesh, Int> {
        val out = mesh.copy()
        val cell = threshold.coerceAtLeast(1e-5f)
        val cellSq = cell * cell
        val grid = HashMap<Long, MutableList<Int>>(out.vertices.size.coerceAtLeast(16))
        val remap = IntArray(out.vertices.size) { it }
        var mergedCount = 0

        for (i in out.vertices.indices) {
            if (targetVerts != null && i !in targetVerts) continue
            val p = out.vertices[i]
            val gx = floor(p.x / cell).toInt()
            val gy = floor(p.y / cell).toInt()
            val gz = floor(p.z / cell).toInt()
            var matchIdx = -1
            loop@ for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                val bucket = grid[packedGridKey(gx + dx, gy + dy, gz + dz)] ?: continue
                for (cand in bucket) {
                    val cp = out.vertices[cand]
                    val ex = cp.x - p.x
                    val ey = cp.y - p.y
                    val ez = cp.z - p.z
                    if (ex * ex + ey * ey + ez * ez <= cellSq) {
                        matchIdx = cand
                        break@loop
                    }
                }
            }
            if (matchIdx >= 0) {
                remap[i] = matchIdx
                mergedCount++
            } else {
                grid.getOrPut(packedGridKey(gx, gy, gz)) { ArrayList(2) }.add(i)
            }
        }

        if (mergedCount == 0) return out to 0
        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            val dedup = ArrayList<Int>(poly.size)
            for (v in poly) {
                val rv = remap[v]
                if (dedup.isEmpty() || dedup.last() != rv) dedup.add(rv)
            }
            if (dedup.size >= 2 && dedup.first() == dedup.last()) dedup.removeAt(dedup.lastIndex)
            out.faces[fi] = dedup.toIntArray()
        }
        out.faces.removeAll { it.size < 3 || it.distinct().size < 3 }
        val clean = MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f)
        return clean to mergedCount
    }

    fun addVertex(mesh: EditableMesh, position: Vec3): Pair<EditableMesh, Int> {
        val out = mesh.copy()
        val idx = out.addVertex(
            p = position,
            uv = if (out.uvs.isNotEmpty()) 0.5f to 0.5f else null,
            color = if (out.vertexColors.isNotEmpty()) Vec3(0.75f, 0.75f, 0.78f) else null
        )
        return out to idx
    }

    fun addEdgeOrFace(mesh: EditableMesh, vertIndices: Set<Int>): Triple<EditableMesh, MeshSelectionSet, String> {
        val valid = vertIndices.filter { it in mesh.vertices.indices }
        val out = mesh.copy()
        return when {
            valid.size >= 3 -> {
                val center = valid.fold(Vec3(0f, 0f, 0f)) { acc, v -> acc + out.vertices[v] } * (1f / valid.size)
                var avgN = Vec3(0f, 0f, 0f)
                for (v in valid) avgN += out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
                if (avgN.length() < 1e-4f) {
                    val p0 = out.vertices[valid[0]]
                    val p1 = out.vertices[valid[1]]
                    val p2 = out.vertices[valid[2]]
                    avgN = (p1 - p0).cross(p2 - p0)
                }
                val sorted = sortPolygonPointsAroundNormal(
                    valid,
                    out.vertices,
                    center,
                    if (avgN.length() > 1e-4f) avgN.normalized() else Vec3(0f, 1f, 0f)
                )
                val newPoly = sorted.toIntArray()
                val newIdx = out.faces.size
                out.faces.add(newPoly)
                for (k in newPoly.indices) {
                    out.looseEdges.remove(EditableMesh.edgeKey(newPoly[k], newPoly[(k + 1) % newPoly.size]))
                }
                out.recomputeNormals()
                Triple(out, MeshSelectionSet(faces = setOf(newIdx)), "Created face (${newPoly.size}v)")
            }
            valid.size == 2 -> {
                val a = valid[0]
                val b = valid[1]
                val splitMesh = MeshTopologyEngine.connectVertices(out, a, b)
                val ek = EditableMesh.edgeKey(a, b)
                if (splitMesh.faces.size > out.faces.size) {
                    Triple(splitMesh, MeshSelectionSet(edges = setOf(ek)), "Split face with edge")
                } else {
                    out.looseEdges.add(ek)
                    Triple(out, MeshSelectionSet(edges = setOf(ek)), "Added edge")
                }
            }
            valid.size == 1 -> {
                val a = valid[0]
                val n = out.normals.getOrElse(a) { Vec3(0f, 1f, 0f) }
                val step = if (n.length() > 1e-4f) n.normalized() * 0.45f else Vec3(0.45f, 0f, 0f)
                val b = out.addVertex(out.vertices[a] + step)
                val ek = EditableMesh.edgeKey(a, b)
                out.looseEdges.add(ek)
                Triple(out, MeshSelectionSet(vertices = setOf(b), edges = setOf(ek)), "Added connected vertex")
            }
            else -> {
                val basePos = if (out.vertices.isEmpty()) Vec3(0f, 0f, 0f)
                else out.centerOfBounds() + Vec3(0.45f + out.vertices.size * 0.05f, 0f, 0f)
                val vIdx = out.addVertex(basePos)
                Triple(out, MeshSelectionSet(vertices = setOf(vIdx)), "Added vertex #$vIdx")
            }
        }
    }

    fun deleteSelected(mesh: EditableMesh, selection: MeshSelectionSet, mode: EditSelectionMode): EditableMesh {
        val out = mesh.copy()
        when (mode) {
            EditSelectionMode.FACE -> {
                val delF = selection.resolvedFaces(out, EditSelectionMode.FACE)
                val kept = out.faces.filterIndexed { fi, _ -> fi !in delF }
                out.faces.clear()
                out.faces.addAll(kept)
            }
            EditSelectionMode.EDGE -> {
                val delE = selection.resolvedEdges(out, EditSelectionMode.EDGE)
                out.looseEdges.removeAll(delE)
                val kept = out.faces.filter { poly ->
                    poly.indices.none { k -> EditableMesh.edgeKey(poly[k], poly[(k + 1) % poly.size]) in delE }
                }
                out.faces.clear()
                out.faces.addAll(kept)
            }
            EditSelectionMode.VERTEX -> {
                val delV = selection.resolvedVertices(out, EditSelectionMode.VERTEX)
                if (delV.isEmpty()) return out
                out.looseEdges.removeAll { ek ->
                    EditableMesh.edgeA(ek) in delV || EditableMesh.edgeB(ek) in delV
                }
                val hadFaces = out.faces.isNotEmpty()
                val kept = out.faces.filter { poly -> poly.none { it in delV } }
                out.faces.clear()
                out.faces.addAll(kept)
                if (!hadFaces || out.looseEdges.isNotEmpty()) {
                    // Compact ONLY deleted vertices (preserving un-deleted loose vertices & loose edges)
                    return compactVertices(out, delV)
                }
            }
        }
        return if (out.looseEdges.isEmpty()) {
            MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f)
        } else {
            val used = BooleanArray(out.vertices.size)
            for (poly in out.faces) for (v in poly) if (v in used.indices) used[v] = true
            for (ek in out.looseEdges) {
                val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                if (a in used.indices) used[a] = true
                if (b in used.indices) used[b] = true
            }
            val dropSet = used.indices.filter { !used[it] }.toSet()
            compactVertices(out, dropSet)
        }
    }

    private fun compactVertices(src: EditableMesh, dropVerts: Set<Int>): EditableMesh {
        val oldToNew = IntArray(src.vertices.size) { -1 }
        val clean = EditableMesh(doubleSided = src.doubleSided, sourceSummary = src.sourceSummary)
        for (i in src.vertices.indices) {
            if (i !in dropVerts) {
                oldToNew[i] = clean.addVertex(
                    src.vertices[i],
                    uv = src.uvs.getOrNull(i),
                    color = src.vertexColors.getOrNull(i),
                    mask = src.sculptMasks.getOrElse(i) { 0f },
                    crease = src.vertexCreases.getOrElse(i) { 0f }
                )
            }
        }
        for (poly in src.faces) {
            if (poly.size >= 3 && poly.all { it in oldToNew.indices && oldToNew[it] >= 0 }) {
                val np = IntArray(poly.size) { oldToNew[poly[it]] }
                if (np.distinct().size >= 3) clean.faces.add(np)
            }
        }
        for (ek in src.looseEdges) {
            val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
            if (a in oldToNew.indices && b in oldToNew.indices && oldToNew[a] >= 0 && oldToNew[b] >= 0 && a != b) {
                clean.looseEdges.add(EditableMesh.edgeKey(oldToNew[a], oldToNew[b]))
            }
        }
        for ((ek, cw) in src.edgeCreases) {
            val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
            if (a in oldToNew.indices && b in oldToNew.indices && oldToNew[a] >= 0 && oldToNew[b] >= 0) {
                clean.edgeCreases[EditableMesh.edgeKey(oldToNew[a], oldToNew[b])] = cw
            }
        }
        clean.recomputeNormals()
        return clean
    }

    fun splitSelection(mesh: EditableMesh, selection: MeshSelectionSet, mode: EditSelectionMode): Pair<EditableMesh, Set<Int>> {
        val out = mesh.copy()
        val splitFaces = selection.resolvedFaces(out, mode).let { rf ->
            if (rf.isNotEmpty()) rf
            else {
                val verts = selection.resolvedVertices(out, mode)
                out.faces.indices.filter { fi -> out.faces[fi].any { it in verts } }.toSet()
            }
        }
        if (splitFaces.isEmpty() || splitFaces.size == out.faces.size) return out to splitFaces

        // Duplicate any vertex shared between splitFaces and unselected faces so splitFaces form an independent island inside the same mesh
        val unselectedVerts = HashSet<Int>()
        for (fi in out.faces.indices) {
            if (fi !in splitFaces) {
                for (v in out.faces[fi]) unselectedVerts.add(v)
            }
        }
        val dupMap = HashMap<Int, Int>()
        for (fi in splitFaces) {
            val poly = out.faces[fi]
            val remapped = IntArray(poly.size) { k ->
                val v = poly[k]
                if (v in unselectedVerts) {
                    dupMap.getOrPut(v) {
                        out.addVertex(
                            out.vertices[v],
                            uv = out.uvs.getOrNull(v),
                            color = out.vertexColors.getOrNull(v),
                            mask = out.sculptMasks.getOrElse(v) { 0f },
                            crease = out.vertexCreases.getOrElse(v) { 0f }
                        )
                    }
                } else v
            }
            out.faces[fi] = remapped
        }
        out.recomputeNormals()
        return out to splitFaces
    }

    fun separateBySelection(mesh: EditableMesh, selection: MeshSelectionSet, mode: EditSelectionMode): Pair<EditableMesh, EditableMesh> {
        val splitFaces = selection.resolvedFaces(mesh, mode)
        if (splitFaces.isEmpty() || splitFaces.size == mesh.faces.size) return mesh.copy() to EditableMesh()

        val remain = EditableMesh(doubleSided = mesh.doubleSided, sourceSummary = mesh.sourceSummary)
        val separated = EditableMesh(doubleSided = mesh.doubleSided, sourceSummary = "${mesh.sourceSummary} (Separated)")

        fun copyFaceInto(target: EditableMesh, vMap: HashMap<Int, Int>, poly: IntArray) {
            val np = IntArray(poly.size) { k ->
                val ov = poly[k]
                vMap.getOrPut(ov) {
                    target.addVertex(mesh.vertices[ov], mesh.uvs.getOrNull(ov), mesh.vertexColors.getOrNull(ov))
                }
            }
            target.faces.add(np)
        }

        val remMap = HashMap<Int, Int>()
        val sepMap = HashMap<Int, Int>()
        for (fi in mesh.faces.indices) {
            if (fi in splitFaces) copyFaceInto(separated, sepMap, mesh.faces[fi])
            else copyFaceInto(remain, remMap, mesh.faces[fi])
        }
        remain.recomputeNormals()
        separated.recomputeNormals()
        return remain to separated
    }

    fun separateLooseParts(mesh: EditableMesh): List<EditableMesh> {
        if (mesh.faces.isEmpty()) return emptyList()
        val adj = mesh.buildVertexNeighbors()
        val vToF = mesh.buildVertexToFaces()
        val visitedFaces = BooleanArray(mesh.faces.size)
        val parts = ArrayList<EditableMesh>()

        for (startF in mesh.faces.indices) {
            if (visitedFaces[startF]) continue
            val compFaces = ArrayList<Int>()
            val vQueue = ArrayDeque<Int>()
            val visitedVerts = HashSet<Int>()
            visitedFaces[startF] = true
            compFaces.add(startF)
            for (v in mesh.faces[startF]) if (visitedVerts.add(v)) vQueue.add(v)

            while (vQueue.isNotEmpty()) {
                val v = vQueue.removeFirst()
                for (fi in vToF.getOrNull(v).orEmpty()) {
                    if (!visitedFaces[fi]) {
                        visitedFaces[fi] = true
                        compFaces.add(fi)
                        for (nv in mesh.faces[fi]) if (visitedVerts.add(nv)) vQueue.add(nv)
                    }
                }
                for (nb in adj.getOrNull(v).orEmpty()) {
                    if (visitedVerts.add(nb)) vQueue.add(nb)
                }
            }

            val part = EditableMesh(doubleSided = mesh.doubleSided, sourceSummary = "Loose Part ${parts.size + 1}")
            val vMap = HashMap<Int, Int>()
            for (fi in compFaces) {
                val poly = mesh.faces[fi]
                part.faces.add(IntArray(poly.size) { k ->
                    val ov = poly[k]
                    vMap.getOrPut(ov) {
                        part.addVertex(mesh.vertices[ov], mesh.uvs.getOrNull(ov), mesh.vertexColors.getOrNull(ov))
                    }
                })
            }
            part.recomputeNormals()
            parts.add(part)
        }
        return parts
    }

    fun mergeMeshes(meshes: List<EditableMesh>): EditableMesh {
        val out = EditableMesh(sourceSummary = "Joined Mesh (${meshes.size} parts)")
        val anyDoubleSided = meshes.any { it.doubleSided }
        out.doubleSided = anyDoubleSided
        for (m in meshes) {
            val base = out.vertices.size
            for (i in m.vertices.indices) {
                out.addVertex(
                    m.vertices[i],
                    uv = m.uvs.getOrNull(i),
                    color = m.vertexColors.getOrNull(i),
                    mask = m.sculptMasks.getOrElse(i) { 0f },
                    crease = m.vertexCreases.getOrElse(i) { 0f }
                )
            }
            for (poly in m.faces) {
                out.faces.add(IntArray(poly.size) { poly[it] + base })
            }
            for ((ek, cw) in m.edgeCreases) {
                out.edgeCreases[EditableMesh.edgeKey(EditableMesh.edgeA(ek) + base, EditableMesh.edgeB(ek) + base)] = cw
            }
        }
        out.recomputeNormals()
        return out
    }

    fun smoothGeometry(mesh: EditableMesh, targetVerts: Set<Int>?, factor: Float = 0.5f, iterations: Int = 2): EditableMesh {
        val out = mesh.copy()
        val adj = out.buildVertexNeighbors()
        val targets = targetVerts?.filter { it in out.vertices.indices }?.toSet() ?: out.vertices.indices.toSet()
        val lambda = factor.coerceIn(0.05f, 0.9f)
        val mu = -lambda * 0.92f // Taubin anti-shrinkage pass
        repeat(iterations.coerceIn(1, 12)) {
            for (passFactor in floatArrayOf(lambda, mu)) {
                val snap = out.vertices.toList()
                for (v in targets) {
                    val nbs = adj[v]
                    if (nbs.isEmpty()) continue
                    var avg = Vec3(0f, 0f, 0f)
                    for (n in nbs) avg += snap[n]
                    avg = avg * (1f / nbs.size)
                    val p = snap[v]
                    out.vertices[v] = p + (avg - p) * passFactor
                }
            }
        }
        out.recomputeNormals()
        return out
    }

    fun flattenGeometry(mesh: EditableMesh, targetVerts: Set<Int>?, strength: Float = 1.0f): EditableMesh {
        val out = mesh.copy()
        val targets = targetVerts?.filter { it in out.vertices.indices } ?: out.vertices.indices.toList()
        if (targets.size < 3) return out
        var center = Vec3(0f, 0f, 0f)
        var avgN = Vec3(0f, 0f, 0f)
        for (v in targets) {
            center += out.vertices[v]
            avgN += out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
        }
        center = center * (1f / targets.size)
        avgN = avgN.normalized()
        val s = strength.coerceIn(0f, 1f)
        for (v in targets) {
            val p = out.vertices[v]
            val d = (p - center).dot(avgN)
            out.vertices[v] = p - avgN * (d * s)
        }
        out.recomputeNormals()
        return out
    }

    fun shrinkFatten(mesh: EditableMesh, targetVerts: Set<Int>?, distance: Float): EditableMesh {
        val out = mesh.copy()
        if (out.normals.size != out.vertices.size) out.recomputeNormals()
        val targets = targetVerts?.filter { it in out.vertices.indices } ?: out.vertices.indices.toList()
        for (v in targets) {
            out.vertices[v] = out.vertices[v] + out.normals[v] * distance
        }
        out.recomputeNormals()
        return out
    }

    fun pushPull(mesh: EditableMesh, targetVerts: Set<Int>?, distance: Float): EditableMesh {
        val out = mesh.copy()
        if (out.normals.size != out.vertices.size) out.recomputeNormals()
        val targets = targetVerts?.filter { it in out.vertices.indices }.orEmpty()
            .ifEmpty { out.vertices.indices.toList() }
        if (targets.isEmpty()) return out
        var cx = 0f; var cy = 0f; var cz = 0f
        for (v in targets) {
            val p = out.vertices[v]
            cx += p.x; cy += p.y; cz += p.z
        }
        val centroid = Vec3(cx / targets.size, cy / targets.size, cz / targets.size)
        for (v in targets) {
            val p = out.vertices[v]
            val radial = p - centroid
            val dir = if (radial.length() > 1e-5f) radial.normalized() else out.normals[v]
            out.vertices[v] = p + dir * distance
        }
        out.recomputeNormals()
        return out
    }

    fun randomizeVertices(
        mesh: EditableMesh,
        targetVerts: Set<Int>?,
        amount: Float,
        seed: Int = 1337
    ): EditableMesh {
        val out = mesh.copy()
        if (out.normals.size != out.vertices.size) out.recomputeNormals()
        val targets = targetVerts?.filter { it in out.vertices.indices }.orEmpty()
            .ifEmpty { out.vertices.indices.toList() }
        val scale = amount * 0.25f
        for (v in targets) {
            val p = out.vertices[v]
            val maskFactor = (1f - out.sculptMasks.getOrElse(v) { 0f }).coerceIn(0f, 1f)
            val s = scale * maskFactor
            if (abs(s) < 1e-6f) continue
            // Deterministic spatial/index hash in [-1, 1]
            fun hash01(salt: Int): Float {
                var h = (v * 73856093) xor (seed * 19349663) xor (salt * 83492791)
                h = (h xor (h ushr 13)) * 1274126177
                h = h xor (h ushr 16)
                return ((h and 0x7FFFFFFF) % 10000) / 5000f - 1f
            }
            val n = out.normals.getOrElse(v) { Vec3(0f, 1f, 0f) }
            val jitter = n * (hash01(1) * s) + Vec3(hash01(2) * s * 0.35f, hash01(3) * s * 0.35f, hash01(4) * s * 0.35f)
            out.vertices[v] = p + jitter
        }
        out.recomputeNormals()
        return out
    }

    fun shearGeometry(mesh: EditableMesh, targetVerts: Set<Int>?, amount: Float, axis: String = "X"): EditableMesh {
        val out = mesh.copy()
        val targets = targetVerts?.filter { it in out.vertices.indices } ?: out.vertices.indices.toList()
        for (v in targets) {
            val p = out.vertices[v]
            out.vertices[v] = when (axis) {
                "Z" -> Vec3(p.x, p.y, p.z + p.y * amount)
                "Y" -> Vec3(p.x, p.y + p.x * amount, p.z)
                else -> Vec3(p.x + p.y * amount, p.y, p.z)
            }
        }
        out.recomputeNormals()
        return out
    }

    fun duplicateGeometry(mesh: EditableMesh, faceIndices: Set<Int>, offset: Vec3 = Vec3(0.45f, 0f, 0f)): Pair<EditableMesh, Set<Int>> {
        val out = mesh.copy()
        val targets = if (faceIndices.isEmpty()) out.faces.indices.toList() else faceIndices.filter { it in out.faces.indices }
        val remap = HashMap<Int, Int>()
        val addedFaces = LinkedHashSet<Int>()
        for (fi in targets) {
            val poly = out.faces[fi]
            val np = IntArray(poly.size) { k ->
                val ov = poly[k]
                remap.getOrPut(ov) {
                    out.addVertex(out.vertices[ov] + offset, out.uvs.getOrNull(ov), out.vertexColors.getOrNull(ov))
                }
            }
            addedFaces.add(out.faces.size)
            out.faces.add(np)
        }
        out.recomputeNormals()
        return out to addedFaces
    }

    fun mirrorGeometry(mesh: EditableMesh, axis: String = "X", mergeCenter: Boolean = true, mergeThreshold: Float = 0.02f): EditableMesh {
        val out = mesh.copy()
        val ax = if (axis == "X") -1f else 1f
        val ay = if (axis == "Y") -1f else 1f
        val az = if (axis == "Z") -1f else 1f
        val base = out.vertices.size
        for (i in 0 until base) {
            val p = out.vertices[i]
            val onPlane = (axis == "X" && abs(p.x) < mergeThreshold) ||
                (axis == "Y" && abs(p.y) < mergeThreshold) ||
                (axis == "Z" && abs(p.z) < mergeThreshold)
            val mp = if (mergeCenter && onPlane) {
                Vec3(if (axis == "X") 0f else p.x, if (axis == "Y") 0f else p.y, if (axis == "Z") 0f else p.z)
            } else {
                Vec3(p.x * ax, p.y * ay, p.z * az)
            }
            if (mergeCenter && onPlane) out.vertices[i] = mp
            out.addVertex(mp, out.uvs.getOrNull(i), out.vertexColors.getOrNull(i))
        }
        val origFaceCount = out.faces.size
        for (fi in 0 until origFaceCount) {
            val poly = out.faces[fi]
            // Reverse winding on mirrored polygons so normals stay outward
            out.faces.add(IntArray(poly.size) { k -> poly[poly.size - 1 - k] + base })
        }
        val res = if (mergeCenter) weldByDistance(out, mergeThreshold).first else out
        res.recomputeNormals()
        return res
    }

    internal fun computePolyNormal(verts: List<Vec3>, poly: IntArray): Vec3 {
        if (poly.size < 3) return Vec3(0f, 1f, 0f)
        var nx = 0f; var ny = 0f; var nz = 0f
        for (i in poly.indices) {
            val a = verts[poly[i]]
            val b = verts[poly[(i + 1) % poly.size]]
            nx += (a.y - b.y) * (a.z + b.z)
            ny += (a.z - b.z) * (a.x + b.x)
            nz += (a.x - b.x) * (a.y + b.y)
        }
        return Vec3(nx, ny, nz).normalized()
    }

    internal fun sortPolygonPointsAroundNormal(indices: List<Int>, verts: List<Vec3>, center: Vec3, normal: Vec3): List<Int> {
        val n = normal.normalized()
        val ref = if (abs(n.x) < 0.8f) Vec3(1f, 0f, 0f) else Vec3(0f, 1f, 0f)
        val u = n.cross(ref).normalized()
        val v = n.cross(u).normalized()
        return indices.sortedBy { idx ->
            val d = verts[idx] - center
            atan2(d.dot(v), d.dot(u))
        }
    }
}
