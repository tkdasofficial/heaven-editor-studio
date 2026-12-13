package com.heaven.editor.studio.android.engine3d

import kotlin.math.*

/**
 * Retopology, Remeshing, Decimation, Shrinkwrap & LOD Generation Engine (Part 10).
 */
object RetopologyEngine {

    /**
     * Spatial grid clustering decimation — fast O(V + F) and safe for enforcing GPU ShortArray budgets.
     */
    fun decimateByClustering(mesh: EditableMesh, targetRatio: Float = 0.5f): EditableMesh {
        val ratio = targetRatio.coerceIn(0.05f, 0.98f)
        if (mesh.vertices.size <= 8 || mesh.faces.isEmpty()) return mesh.copy()

        val (mn, mx) = mesh.bounds()
        val extentX = (mx.x - mn.x).coerceAtLeast(0.01f)
        val extentY = (mx.y - mn.y).coerceAtLeast(0.01f)
        val extentZ = (mx.z - mn.z).coerceAtLeast(0.01f)
        val maxSpan = maxOf(extentX, extentY, extentZ)
        val targetVerts = max(8, (mesh.vertices.size * ratio).toInt())
        val gridDim = max(2, cbrt(targetVerts.toDouble() * 1.4).toInt())
        val cellSize = (maxSpan / gridDim).coerceAtLeast(1e-4f)

        val cellAccPos = HashMap<Triple<Int, Int, Int>, MutableList<Int>>(targetVerts)
        val vertCell = ArrayList<Triple<Int, Int, Int>>(mesh.vertices.size)
        for (i in mesh.vertices.indices) {
            val p = mesh.vertices[i]
            val key = Triple(
                floor((p.x - mn.x) / cellSize).toInt(),
                floor((p.y - mn.y) / cellSize).toInt(),
                floor((p.z - mn.z) / cellSize).toInt()
            )
            vertCell.add(key)
            cellAccPos.getOrPut(key) { ArrayList(2) }.add(i)
        }

        val out = EditableMesh(doubleSided = mesh.doubleSided, sourceSummary = "Decimated (${(ratio * 100).toInt()}%)")
        val cellToNewVert = HashMap<Triple<Int, Int, Int>, Int>(cellAccPos.size)
        for ((cell, indices) in cellAccPos) {
            var sx = 0f; var sy = 0f; var sz = 0f
            for (vi in indices) {
                val p = mesh.vertices[vi]
                sx += p.x; sy += p.y; sz += p.z
            }
            val inv = 1f / indices.size
            val rep = indices.first()
            cellToNewVert[cell] = out.addVertex(
                Vec3(sx * inv, sy * inv, sz * inv),
                uv = mesh.uvs.getOrNull(rep),
                color = mesh.vertexColors.getOrNull(rep)
            )
        }

        val seenFaces = HashSet<String>(mesh.faces.size)
        for (poly in mesh.faces) {
            val mapped = ArrayList<Int>(poly.size)
            for (vi in poly) {
                val nv = cellToNewVert[vertCell[vi]] ?: continue
                if (mapped.isEmpty() || mapped.last() != nv) mapped.add(nv)
            }
            if (mapped.size >= 2 && mapped.first() == mapped.last()) mapped.removeAt(mapped.lastIndex)
            if (mapped.size >= 3 && mapped.distinct().size >= 3) {
                val sig = mapped.sorted().joinToString(",")
                if (seenFaces.add(sig)) {
                    out.faces.add(mapped.toIntArray())
                }
            }
        }
        return MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f)
    }

    /**
     * Progressive shortest-edge collapse decimation for medium meshes (< 4000 verts),
     * falling back to spatial clustering for massive meshes.
     */
    fun decimateEdgeCollapse(mesh: EditableMesh, targetRatio: Float = 0.5f): EditableMesh {
        if (mesh.vertices.size > 4000) return decimateByClustering(mesh, targetRatio)
        val out = MeshTopologyEngine.triangulate(mesh)
        val targetVerts = max(6, (out.vertices.size * targetRatio.coerceIn(0.1f, 0.95f)).toInt())
        if (out.vertices.size <= targetVerts) return out

        val remap = IntArray(out.vertices.size) { it }
        fun findRoot(v: Int): Int {
            var cur = v
            while (remap[cur] != cur) cur = remap[cur]
            var p = v
            while (p != cur) { val nxt = remap[p]; remap[p] = cur; p = nxt }
            return cur
        }

        data class EdgeCand(val a: Int, val b: Int, val lenSq: Float)
        val edges = out.uniqueEdges().map { ek ->
            val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
            val d = out.vertices[b] - out.vertices[a]
            EdgeCand(a, b, d.dot(d))
        }.sortedBy { it.lenSq }

        var aliveVerts = out.vertices.size
        for (e in edges) {
            if (aliveVerts <= targetVerts) break
            val ra = findRoot(e.a); val rb = findRoot(e.b)
            if (ra == rb) continue
            out.vertices[ra] = (out.vertices[ra] + out.vertices[rb]) * 0.5f
            remap[rb] = ra
            aliveVerts--
        }

        for (fi in out.faces.indices) {
            val poly = out.faces[fi]
            out.faces[fi] = IntArray(poly.size) { findRoot(poly[it]) }
        }
        return MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f).apply {
            sourceSummary = "Edge-Decimated (${vertices.size}v)"
        }
    }

    /**
     * Dual SurfaceNets Voxel Remesh: computes signed distance on uniform 3D grid around the mesh
     * and emits clean manifold quad surface cells.
     */
    fun voxelRemesh(mesh: EditableMesh, resolution: Int = 18): EditableMesh {
        val trisMesh = MeshTopologyEngine.triangulate(mesh)
        if (trisMesh.faces.isEmpty() || trisMesh.vertices.isEmpty()) return mesh.copy()

        val res = resolution.coerceIn(8, 28)
        val (mn, mx) = trisMesh.bounds()
        val span = maxOf(mx.x - mn.x, mx.y - mn.y, mx.z - mn.z, 0.1f)
        val pad = span * 0.14f
        val origin = Vec3(mn.x - pad, mn.y - pad, mn.z - pad)
        val boxSpan = span + pad * 2f
        val step = boxSpan / res
        val dim = res + 1

        // Build triangle centroids/normals for fast unsigned-distance + signed parity field
        val triCount = trisMesh.faces.size
        val tv0 = Array(triCount) { trisMesh.vertices[trisMesh.faces[it][0]] }
        val tv1 = Array(triCount) { trisMesh.vertices[trisMesh.faces[it][1]] }
        val tv2 = Array(triCount) { trisMesh.vertices[trisMesh.faces[it][2]] }
        val tNorm = Array(triCount) { trisMesh.faceNormal(it) }

        fun signedDist(p: Vec3): Float {
            var bestSq = Float.MAX_VALUE
            var bestSign = 1f
            for (t in 0 until triCount) {
                val closest = closestPointOnTriangle(p, tv0[t], tv1[t], tv2[t])
                val d = p - closest
                val dSq = d.dot(d)
                if (dSq < bestSq) {
                    bestSq = dSq
                    bestSign = if (d.dot(tNorm[t]) >= 0f) 1f else -1f
                }
            }
            return bestSign * sqrt(bestSq)
        }

        val sdf = FloatArray(dim * dim * dim)
        fun idx(x: Int, y: Int, z: Int) = (z * dim + y) * dim + x

        for (z in 0 until dim) for (y in 0 until dim) for (x in 0 until dim) {
            val p = Vec3(origin.x + x * step, origin.y + y * step, origin.z + z * step)
            sdf[idx(x, y, z)] = signedDist(p)
        }

        val out = EditableMesh(sourceSummary = "Voxel Remesh (${res}^3)")
        val cellVert = IntArray(res * res * res) { -1 }
        fun cIdx(x: Int, y: Int, z: Int) = (z * res + y) * res + x

        val cornerOffsets = arrayOf(
            intArrayOf(0, 0, 0), intArrayOf(1, 0, 0), intArrayOf(1, 1, 0), intArrayOf(0, 1, 0),
            intArrayOf(0, 0, 1), intArrayOf(1, 0, 1), intArrayOf(1, 1, 1), intArrayOf(0, 1, 1)
        )
        val edges12 = arrayOf(
            0 to 1, 1 to 2, 2 to 3, 3 to 0,
            4 to 5, 5 to 6, 6 to 7, 7 to 4,
            0 to 4, 1 to 5, 2 to 6, 3 to 7
        )

        for (z in 0 until res) for (y in 0 until res) for (x in 0 until res) {
            val vals = FloatArray(8) { c ->
                val o = cornerOffsets[c]
                sdf[idx(x + o[0], y + o[1], z + o[2])]
            }
            var mask = 0
            for (c in 0 until 8) if (vals[c] < 0f) mask = mask or (1 shl c)
            if (mask == 0 || mask == 255) continue

            var sx = 0f; var sy = 0f; var sz = 0f; var hits = 0
            for ((c0, c1) in edges12) {
                val d0 = vals[c0]; val d1 = vals[c1]
                if ((d0 < 0f) != (d1 < 0f)) {
                    val t = (d0 / (d0 - d1)).coerceIn(0f, 1f)
                    val o0 = cornerOffsets[c0]; val o1 = cornerOffsets[c1]
                    sx += (x + o0[0] + (o1[0] - o0[0]) * t) * step + origin.x
                    sy += (y + o0[1] + (o1[1] - o0[1]) * t) * step + origin.y
                    sz += (z + o0[2] + (o1[2] - o0[2]) * t) * step + origin.z
                    hits++
                }
            }
            if (hits > 0) {
                cellVert[cIdx(x, y, z)] = out.addVertex(Vec3(sx / hits, sy / hits, sz / hits))
            }
        }

        // Emit dual quads for every sign-changing grid edge
        for (z in 1 until res) for (y in 1 until res) for (x in 1 until res) {
            val p0 = sdf[idx(x, y, z)]
            // X-axis grid edge: (x,y,z)->(x+1,y,z)
            if (x < res) {
                val px = sdf[idx(x + 1, y, z)]
                if ((p0 < 0f) != (px < 0f)) {
                    val v0 = cellVert[cIdx(x, y - 1, z - 1)]
                    val v1 = cellVert[cIdx(x, y, z - 1)]
                    val v2 = cellVert[cIdx(x, y, z)]
                    val v3 = cellVert[cIdx(x, y - 1, z)]
                    if (v0 >= 0 && v1 >= 0 && v2 >= 0 && v3 >= 0) {
                        out.faces.add(if (p0 < 0f) intArrayOf(v0, v1, v2, v3) else intArrayOf(v0, v3, v2, v1))
                    }
                }
            }
            // Y-axis grid edge: (x,y,z)->(x,y+1,z)
            if (y < res) {
                val py = sdf[idx(x, y + 1, z)]
                if ((p0 < 0f) != (py < 0f)) {
                    val v0 = cellVert[cIdx(x - 1, y, z - 1)]
                    val v1 = cellVert[cIdx(x - 1, y, z)]
                    val v2 = cellVert[cIdx(x, y, z)]
                    val v3 = cellVert[cIdx(x, y, z - 1)]
                    if (v0 >= 0 && v1 >= 0 && v2 >= 0 && v3 >= 0) {
                        out.faces.add(if (p0 < 0f) intArrayOf(v0, v1, v2, v3) else intArrayOf(v0, v3, v2, v1))
                    }
                }
            }
            // Z-axis grid edge: (x,y,z)->(x,y,z+1)
            if (z < res) {
                val pz = sdf[idx(x, y, z + 1)]
                if ((p0 < 0f) != (pz < 0f)) {
                    val v0 = cellVert[cIdx(x - 1, y - 1, z)]
                    val v1 = cellVert[cIdx(x, y - 1, z)]
                    val v2 = cellVert[cIdx(x, y, z)]
                    val v3 = cellVert[cIdx(x - 1, y, z)]
                    if (v0 >= 0 && v1 >= 0 && v2 >= 0 && v3 >= 0) {
                        out.faces.add(if (p0 < 0f) intArrayOf(v0, v1, v2, v3) else intArrayOf(v0, v3, v2, v1))
                    }
                }
            }
        }

        if (out.faces.isEmpty()) return MeshTopologyEngine.quadrangulate(mesh)
        return MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0f)
    }

    /**
     * Auto Retopology: clean quad-dominant remesh + Taubin relaxation + surface shrinkwrap snap.
     */
    fun retopologizeQuadGrid(mesh: EditableMesh, targetResolution: Int = 16): EditableMesh {
        val remeshed = voxelRemesh(mesh, targetResolution)
        val smoothed = MeshEditingEngine.smoothGeometry(remeshed, null, factor = 0.4f, iterations = 2)
        return shrinkwrapToTarget(smoothed, mesh, offset = 0f).apply {
            sourceSummary = "Retopology (${vertices.size}v quad)"
        }
    }

    fun shrinkwrapToTarget(source: EditableMesh, target: EditableMesh, offset: Float = 0f): EditableMesh {
        val triTarget = MeshTopologyEngine.triangulate(target)
        if (triTarget.faces.isEmpty()) return source.copy()
        val out = source.copy()
        for (i in out.vertices.indices) {
            val p = out.vertices[i]
            var bestSq = Float.MAX_VALUE
            var bestPt = p
            var bestN = out.normals.getOrElse(i) { Vec3(0f, 1f, 0f) }
            for (fi in triTarget.faces.indices) {
                val poly = triTarget.faces[fi]
                val cp = closestPointOnTriangle(p, triTarget.vertices[poly[0]], triTarget.vertices[poly[1]], triTarget.vertices[poly[2]])
                val d = p - cp
                val dSq = d.dot(d)
                if (dSq < bestSq) {
                    bestSq = dSq
                    bestPt = cp
                    bestN = triTarget.faceNormal(fi)
                }
            }
            out.vertices[i] = bestPt + bestN * offset
        }
        out.recomputeNormals()
        return out
    }

    fun generateLodVariants(mesh: EditableMesh): Triple<EditableMesh, EditableMesh, EditableMesh> {
        val lod0 = mesh.copy()
        val lod1 = decimateByClustering(mesh, 0.5f)
        val lod2 = decimateByClustering(mesh, 0.25f)
        return Triple(lod0, lod1, lod2)
    }

    internal fun closestPointOnTriangle(p: Vec3, a: Vec3, b: Vec3, c: Vec3): Vec3 {
        val ab = b - a; val ac = c - a; val ap = p - a
        val d1 = ab.dot(ap); val d2 = ac.dot(ap)
        if (d1 <= 0f && d2 <= 0f) return a

        val bp = p - b
        val d3 = ab.dot(bp); val d4 = ac.dot(bp)
        if (d3 >= 0f && d4 <= d3) return b

        val vc = d1 * d4 - d3 * d2
        if (vc <= 0f && d1 >= 0f && d3 <= 0f) {
            val v = d1 / (d1 - d3).coerceAtLeast(1e-6f)
            return a + ab * v
        }

        val cp = p - c
        val d5 = ab.dot(cp); val d6 = ac.dot(cp)
        if (d6 >= 0f && d5 <= d6) return c

        val vb = d5 * d2 - d1 * d6
        if (vb <= 0f && d2 >= 0f && d6 <= 0f) {
            val w = d2 / (d2 - d6).coerceAtLeast(1e-6f)
            return a + ac * w
        }

        val va = d3 * d6 - d5 * d4
        if (va <= 0f && (d4 - d3) >= 0f && (d5 - d6) >= 0f) {
            val w = (d4 - d3) / ((d4 - d3) + (d5 - d6)).coerceAtLeast(1e-6f)
            return b + (c - b) * w
        }

        val denom = 1f / (va + vb + vc).coerceAtLeast(1e-6f)
        val v = vb * denom
        val w = vc * denom
        return a + ab * v + ac * w
    }
}
