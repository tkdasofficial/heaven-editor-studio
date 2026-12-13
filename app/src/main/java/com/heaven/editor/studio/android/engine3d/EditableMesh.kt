package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.CustomMeshData
import com.heaven.editor.studio.android.domain.model.PrimitiveType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import kotlin.math.*

data class MeshDiagnostics(
    val vertices: Int,
    val edges: Int,
    val faces: Int,
    val triangles: Int,
    val quads: Int,
    val ngons: Int,
    val nonManifoldEdges: Int,
    val holeBoundaryEdges: Int,
    val looseVertices: Int,
    val degenerateFaces: Int,
    val width: Float,
    val height: Float,
    val depth: Float,
    val estimatedMemoryBytes: Long
)

/**
 * Mutable indexed polygon mesh supporting triangles, quads, and n-gons,
 * edge/vertex creases, sculpt masks, UVs, and vertex colors.
 */
class EditableMesh(
    val vertices: MutableList<Vec3> = ArrayList(),
    val faces: MutableList<IntArray> = ArrayList(),
    val normals: MutableList<Vec3> = ArrayList(),
    val uvs: MutableList<Pair<Float, Float>> = ArrayList(),
    val vertexColors: MutableList<Vec3> = ArrayList(),
    val sculptMasks: MutableList<Float> = ArrayList(),
    val vertexCreases: MutableList<Float> = ArrayList(),
    val edgeCreases: HashMap<Long, Float> = HashMap(),
    val looseEdges: MutableSet<Long> = LinkedHashSet(),
    var doubleSided: Boolean = false,
    var sourceSummary: String = ""
) {
    companion object {
        const val MAX_GPU_SHORT_VERTS = 24_000

        fun edgeKey(a: Int, b: Int): Long {
            val lo = min(a, b).toLong()
            val hi = max(a, b).toLong()
            return (lo shl 32) or (hi and 0xFFFFFFFFL)
        }

        fun edgeA(key: Long): Int = (key ushr 32).toInt()
        fun edgeB(key: Long): Int = (key and 0xFFFFFFFFL).toInt()

        fun fromSceneObject(obj: SceneObject3D, maxSegmentsCap: Int = 32): EditableMesh {
            val cm = obj.customMesh
            if (cm != null) return fromCustomMeshData(cm)
            if (obj.kind == com.heaven.editor.studio.android.domain.model.ObjectKind3D.CURVE && obj.curveData != null) {
                return CurveSplineEngine.toEditableMesh(obj.curveData)
            }
            val baseObj = obj.copy(modifiers = emptyList(), extraSubdivisions = 0)
            val buffers = PrimitiveMeshGenerator.generateBasePrimitiveEditable(baseObj, maxSegmentsCap)
            return buffers
        }

        fun fromCustomMeshData(cm: CustomMeshData): EditableMesh {
            val vCount = cm.vertices.size / 3
            val verts = ArrayList<Vec3>(vCount)
            val norms = ArrayList<Vec3>(vCount)
            val cols = ArrayList<Vec3>(vCount)
            val uvList = ArrayList<Pair<Float, Float>>(vCount)
            val masks = ArrayList<Float>(vCount)
            val vCreases = ArrayList<Float>(vCount)

            for (i in 0 until vCount) {
                val ix = i * 3
                verts.add(Vec3(cm.vertices[ix], cm.vertices[ix + 1], cm.vertices[ix + 2]))
                if (cm.normals.size == cm.vertices.size) {
                    norms.add(Vec3(cm.normals[ix], cm.normals[ix + 1], cm.normals[ix + 2]))
                }
                if (cm.vertexColors != null && cm.vertexColors.size == cm.vertices.size) {
                    cols.add(Vec3(cm.vertexColors[ix], cm.vertexColors[ix + 1], cm.vertexColors[ix + 2]))
                }
                if (cm.uvs != null && cm.uvs.size >= (i + 1) * 2) {
                    uvList.add(cm.uvs[i * 2] to cm.uvs[i * 2 + 1])
                }
                masks.add(if (cm.sculptMask != null && i < cm.sculptMask.size) cm.sculptMask[i] else 0f)
                vCreases.add(if (cm.vertexCreases != null && i < cm.vertexCreases.size) cm.vertexCreases[i] else 0f)
            }

            val faceList = ArrayList<IntArray>()
            val pCounts = cm.polyCounts
            val pIndices = cm.polyIndices
            if (pCounts != null && pIndices != null && pCounts.isNotEmpty()) {
                var cursor = 0
                for (cnt in pCounts) {
                    if (cnt >= 3 && cursor + cnt <= pIndices.size) {
                        val poly = IntArray(cnt) { k -> pIndices[cursor + k] }
                        if (poly.all { it in 0 until vCount }) {
                            faceList.add(poly)
                        }
                    }
                    cursor += cnt
                }
            }
            if (faceList.isEmpty()) {
                var t = 0
                while (t + 2 < cm.triangleIndices.size) {
                    val a = cm.triangleIndices[t].toInt() and 0xFFFF
                    val b = cm.triangleIndices[t + 1].toInt() and 0xFFFF
                    val c = cm.triangleIndices[t + 2].toInt() and 0xFFFF
                    if (a < vCount && b < vCount && c < vCount && a != b && b != c && c != a) {
                        faceList.add(intArrayOf(a, b, c))
                    }
                    t += 3
                }
            }

            val creases = HashMap<Long, Float>()
            if (cm.creaseEdges != null && cm.creaseWeights != null) {
                val n = min(cm.creaseEdges.size, cm.creaseWeights.size)
                for (i in 0 until n) {
                    creases[cm.creaseEdges[i]] = cm.creaseWeights[i]
                }
            }

            val loose = LinkedHashSet<Long>()
            if (cm.wireIndices.size >= 2 && vCount > 0) {
                val faceEdges = HashSet<Long>(faceList.size * 4)
                for (poly in faceList) {
                    for (k in poly.indices) {
                        val pa = poly[k]; val pb = poly[(k + 1) % poly.size]
                        if (pa != pb) faceEdges.add(edgeKey(pa, pb))
                    }
                }
                var w = 0
                while (w + 1 < cm.wireIndices.size) {
                    val wa = cm.wireIndices[w].toInt() and 0xFFFF
                    val wb = cm.wireIndices[w + 1].toInt() and 0xFFFF
                    if (wa in 0 until vCount && wb in 0 until vCount && wa != wb) {
                        val ek = edgeKey(wa, wb)
                        if (ek !in faceEdges) loose.add(ek)
                    }
                    w += 2
                }
            }

            return EditableMesh(
                vertices = verts,
                faces = faceList,
                normals = norms,
                uvs = uvList,
                vertexColors = cols,
                sculptMasks = masks,
                vertexCreases = vCreases,
                edgeCreases = creases,
                looseEdges = loose,
                doubleSided = cm.doubleSided,
                sourceSummary = cm.sourceSummary
            ).also {
                if (it.normals.size != it.vertices.size) it.recomputeNormals()
            }
        }

        fun fromMeshBuffers(buf: MeshBuffers, doubleSided: Boolean = false, summary: String = ""): EditableMesh {
            val verts = ArrayList<Vec3>(buf.vertexCount)
            val norms = ArrayList<Vec3>(buf.vertexCount)
            val cols = ArrayList<Vec3>(if (buf.vertexColors != null) buf.vertexCount else 0)
            for (i in 0 until buf.vertexCount) {
                val ix = i * 3
                verts.add(Vec3(buf.vertices[ix], buf.vertices[ix + 1], buf.vertices[ix + 2]))
                if (buf.normals.size == buf.vertices.size) {
                    norms.add(Vec3(buf.normals[ix], buf.normals[ix + 1], buf.normals[ix + 2]))
                }
                if (buf.vertexColors != null && buf.vertexColors.size == buf.vertices.size) {
                    cols.add(Vec3(buf.vertexColors[ix], buf.vertexColors[ix + 1], buf.vertexColors[ix + 2]))
                }
            }
            val faceList = ArrayList<IntArray>(buf.triangleIndices.size / 3)
            var t = 0
            while (t + 2 < buf.triangleIndices.size) {
                val a = buf.triangleIndices[t].toInt() and 0xFFFF
                val b = buf.triangleIndices[t + 1].toInt() and 0xFFFF
                val c = buf.triangleIndices[t + 2].toInt() and 0xFFFF
                if (a < verts.size && b < verts.size && c < verts.size && a != b && b != c && c != a) {
                    faceList.add(intArrayOf(a, b, c))
                }
                t += 3
            }
            return EditableMesh(
                vertices = verts,
                faces = faceList,
                normals = norms,
                vertexColors = cols,
                sculptMasks = MutableList(verts.size) { 0f },
                vertexCreases = MutableList(verts.size) { 0f },
                doubleSided = doubleSided,
                sourceSummary = summary
            ).also {
                if (it.normals.size != it.vertices.size) it.recomputeNormals()
            }
        }
    }

    fun copy(): EditableMesh = EditableMesh(
        vertices = ArrayList(vertices),
        faces = faces.map { it.copyOf() }.toMutableList(),
        normals = ArrayList(normals),
        uvs = ArrayList(uvs),
        vertexColors = ArrayList(vertexColors),
        sculptMasks = ArrayList(sculptMasks),
        vertexCreases = ArrayList(vertexCreases),
        edgeCreases = HashMap(edgeCreases),
        looseEdges = LinkedHashSet(looseEdges),
        doubleSided = doubleSided,
        sourceSummary = sourceSummary
    )

    fun ensureAuxiliaryArraysAligned() {
        val vc = vertices.size
        while (sculptMasks.size < vc) sculptMasks.add(0f)
        if (sculptMasks.size > vc) sculptMasks.subList(vc, sculptMasks.size).clear()
        while (vertexCreases.size < vc) vertexCreases.add(0f)
        if (vertexCreases.size > vc) vertexCreases.subList(vc, vertexCreases.size).clear()
        if (uvs.isNotEmpty()) {
            while (uvs.size < vc) uvs.add(0f to 0f)
            if (uvs.size > vc) uvs.subList(vc, uvs.size).clear()
        }
        if (vertexColors.isNotEmpty()) {
            while (vertexColors.size < vc) vertexColors.add(Vec3(0.75f, 0.75f, 0.78f))
            if (vertexColors.size > vc) vertexColors.subList(vc, vertexColors.size).clear()
        }
    }

    fun addVertex(p: Vec3, uv: Pair<Float, Float>? = null, color: Vec3? = null, mask: Float = 0f, crease: Float = 0f): Int {
        val idx = vertices.size
        vertices.add(p)
        normals.add(Vec3(0f, 1f, 0f))
        if (uvs.isNotEmpty() || uv != null) {
            while (uvs.size < idx) uvs.add(0f to 0f)
            uvs.add(uv ?: (0f to 0f))
        }
        if (vertexColors.isNotEmpty() || color != null) {
            while (vertexColors.size < idx) vertexColors.add(Vec3(0.75f, 0.75f, 0.78f))
            vertexColors.add(color ?: Vec3(0.75f, 0.75f, 0.78f))
        }
        while (sculptMasks.size < idx) sculptMasks.add(0f)
        sculptMasks.add(mask)
        while (vertexCreases.size < idx) vertexCreases.add(0f)
        vertexCreases.add(crease)
        return idx
    }

    fun faceNormal(fIdx: Int): Vec3 {
        val poly = faces[fIdx]
        if (poly.size < 3) return Vec3(0f, 1f, 0f)
        var nx = 0f; var ny = 0f; var nz = 0f
        for (i in poly.indices) {
            val a = vertices[poly[i]]
            val b = vertices[poly[(i + 1) % poly.size]]
            nx += (a.y - b.y) * (a.z + b.z)
            ny += (a.z - b.z) * (a.x + b.x)
            nz += (a.x - b.x) * (a.y + b.y)
        }
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        return if (len > 1e-7f) Vec3(nx / len, ny / len, nz / len) else Vec3(0f, 1f, 0f)
    }

    fun faceArea(fIdx: Int): Float {
        val poly = faces[fIdx]
        if (poly.size < 3) return 0f
        val p0 = vertices[poly[0]]
        var area = 0f
        for (i in 1 until poly.size - 1) {
            val e1 = vertices[poly[i]] - p0
            val e2 = vertices[poly[i + 1]] - p0
            area += 0.5f * e1.cross(e2).length()
        }
        return area
    }

    fun faceCentroid(fIdx: Int): Vec3 {
        val poly = faces[fIdx]
        if (poly.isEmpty()) return Vec3(0f, 0f, 0f)
        var sx = 0f; var sy = 0f; var sz = 0f
        for (v in poly) {
            val p = vertices[v]
            sx += p.x; sy += p.y; sz += p.z
        }
        val inv = 1f / poly.size
        return Vec3(sx * inv, sy * inv, sz * inv)
    }

    fun recomputeNormals(areaWeighted: Boolean = true) {
        val vc = vertices.size
        val accX = FloatArray(vc)
        val accY = FloatArray(vc)
        val accZ = FloatArray(vc)

        for (poly in faces) {
            if (poly.size < 3) continue
            var nx = 0f; var ny = 0f; var nz = 0f
            for (i in poly.indices) {
                val a = vertices[poly[i]]
                val b = vertices[poly[(i + 1) % poly.size]]
                nx += (a.y - b.y) * (a.z + b.z)
                ny += (a.z - b.z) * (a.x + b.x)
                nz += (a.x - b.x) * (a.y + b.y)
            }
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len < 1e-8f) continue
            val ux: Float; val uy: Float; val uz: Float
            if (areaWeighted) {
                // Newell magnitude is 2x polygon area, preserving natural area weight
                ux = nx; uy = ny; uz = nz
            } else {
                val inv = 1f / len
                ux = nx * inv; uy = ny * inv; uz = nz * inv
            }
            for (vi in poly) {
                if (vi in 0 until vc) {
                    accX[vi] += ux
                    accY[vi] += uy
                    accZ[vi] += uz
                }
            }
        }

        normals.clear()
        for (i in 0 until vc) {
            val x = accX[i]; val y = accY[i]; val z = accZ[i]
            val len = sqrt(x * x + y * y + z * z)
            if (len > 1e-6f) {
                normals.add(Vec3(x / len, y / len, z / len))
            } else {
                normals.add(Vec3(0f, 1f, 0f))
            }
        }
    }

    fun buildEdgeToFaces(): LinkedHashMap<Long, MutableList<Int>> {
        val map = LinkedHashMap<Long, MutableList<Int>>(faces.size * 2)
        for (fi in faces.indices) {
            val poly = faces[fi]
            if (poly.size < 2) continue
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                if (a != b) {
                    map.getOrPut(edgeKey(a, b)) { ArrayList(2) }.add(fi)
                }
            }
        }
        return map
    }

    fun buildVertexToFaces(): Array<MutableList<Int>> {
        val adj = Array<MutableList<Int>>(vertices.size) { ArrayList<Int>(4) }
        for (fi in faces.indices) {
            for (v in faces[fi]) {
                if (v in adj.indices) adj[v].add(fi)
            }
        }
        return adj
    }

    fun buildVertexNeighbors(): Array<LinkedHashSet<Int>> {
        val adj = Array(vertices.size) { LinkedHashSet<Int>(6) }
        for (poly in faces) {
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                if (a in adj.indices && b in adj.indices && a != b) {
                    adj[a].add(b)
                    adj[b].add(a)
                }
            }
        }
        return adj
    }

    fun uniqueEdges(): List<Long> {
        val faceKeys = buildEdgeToFaces().keys
        if (looseEdges.isEmpty()) return faceKeys.toList()
        val combined = LinkedHashSet<Long>(faceKeys.size + looseEdges.size)
        combined.addAll(faceKeys)
        for (ek in looseEdges) {
            val a = edgeA(ek); val b = edgeB(ek)
            if (a in vertices.indices && b in vertices.indices && a != b) combined.add(ek)
        }
        return combined.toList()
    }

    fun bounds(): Pair<Vec3, Vec3> {
        if (vertices.isEmpty()) return Vec3(0f, 0f, 0f) to Vec3(0f, 0f, 0f)
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (v in vertices) {
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        return Vec3(minX, minY, minZ) to Vec3(maxX, maxY, maxZ)
    }

    fun centerOfBounds(): Vec3 {
        val (mn, mx) = bounds()
        return Vec3((mn.x + mx.x) * 0.5f, (mn.y + mx.y) * 0.5f, (mn.z + mx.z) * 0.5f)
    }

    fun diagnostics(): MeshDiagnostics {
        val edgeMap = buildEdgeToFaces()
        val usedVerts = BooleanArray(vertices.size)
        var tris = 0
        var quads = 0
        var ngons = 0
        var triTotal = 0
        var degen = 0
        for (fi in faces.indices) {
            val poly = faces[fi]
            for (v in poly) if (v in usedVerts.indices) usedVerts[v] = true
            when {
                poly.size < 3 -> degen++
                poly.size == 3 -> { tris++; triTotal += 1 }
                poly.size == 4 -> { quads++; triTotal += 2 }
                else -> { ngons++; triTotal += poly.size - 2 }
            }
            if (poly.size >= 3 && faceArea(fi) < 1e-8f) degen++
        }
        val nonManifold = edgeMap.values.count { it.size > 2 }
        val holes = edgeMap.values.count { it.size == 1 }
        val loose = usedVerts.count { !it }
        val (mn, mx) = bounds()
        val memBytes = (vertices.size * 24L) + (triTotal * 12L) + (edgeMap.size * 16L)
        return MeshDiagnostics(
            vertices = vertices.size,
            edges = edgeMap.size,
            faces = faces.size,
            triangles = triTotal,
            quads = quads,
            ngons = ngons,
            nonManifoldEdges = nonManifold,
            holeBoundaryEdges = holes,
            looseVertices = loose,
            degenerateFaces = degen,
            width = (mx.x - mn.x).coerceAtLeast(0f),
            height = (mx.y - mn.y).coerceAtLeast(0f),
            depth = (mx.z - mn.z).coerceAtLeast(0f),
            estimatedMemoryBytes = memBytes
        )
    }

    fun toMeshBuffers(edgeMapOpt: Map<Long, List<Int>>? = null): MeshBuffers {
        if (normals.size != vertices.size) recomputeNormals()
        val vc = vertices.size
        val vertsArr = FloatArray(vc * 3)
        val normsArr = FloatArray(vc * 3)
        val hasCols = vertexColors.size == vc && vc > 0
        val colsArr = if (hasCols) FloatArray(vc * 3) else null
        for (i in 0 until vc) {
            val ix = i * 3
            val v = vertices[i]; val n = normals[i]
            vertsArr[ix] = v.x; vertsArr[ix + 1] = v.y; vertsArr[ix + 2] = v.z
            normsArr[ix] = n.x; normsArr[ix + 1] = n.y; normsArr[ix + 2] = n.z
            if (colsArr != null) {
                val c = vertexColors[i]
                colsArr[ix] = c.x; colsArr[ix + 1] = c.y; colsArr[ix + 2] = c.z
            }
        }

        val triList = ArrayList<Short>(faces.size * 6)
        for (poly in faces) {
            if (poly.size < 3) continue
            if (poly.size == 3) {
                val a = poly[0]; val b = poly[1]; val c = poly[2]
                if (a in 0 until vc && b in 0 until vc && c in 0 until vc && a < 65535 && b < 65535 && c < 65535) {
                    triList.add(a.toShort()); triList.add(b.toShort()); triList.add(c.toShort())
                }
            } else {
                // Ear-clipping / centroid-consistent fan triangulation
                val a = poly[0]
                if (a !in 0 until vc || a >= 65535) continue
                for (i in 1 until poly.size - 1) {
                    val b = poly[i]; val c = poly[i + 1]
                    if (b in 0 until vc && c in 0 until vc && b < 65535 && c < 65535) {
                        triList.add(a.toShort()); triList.add(b.toShort()); triList.add(c.toShort())
                    }
                }
            }
        }

        val edgeKeys = edgeMapOpt?.keys ?: buildEdgeToFaces().keys
        val allEdgeKeys = if (looseEdges.isEmpty()) {
            edgeKeys
        } else {
            LinkedHashSet<Long>(edgeKeys.size + looseEdges.size).apply {
                addAll(edgeKeys)
                for (ek in looseEdges) {
                    val a = edgeA(ek); val b = edgeB(ek)
                    if (a in 0 until vc && b in 0 until vc && a != b) add(ek)
                }
            }
        }
        val wireList = ArrayList<Short>(allEdgeKeys.size * 2)
        for (k in allEdgeKeys) {
            val a = edgeA(k); val b = edgeB(k)
            if (a in 0 until vc && b in 0 until vc && a < 65535 && b < 65535) {
                wireList.add(a.toShort())
                wireList.add(b.toShort())
            }
        }

        return MeshBuffers(
            vertices = vertsArr,
            normals = normsArr,
            triangleIndices = triList.toShortArray(),
            wireIndices = wireList.toShortArray(),
            vertexCount = vc,
            edgeCount = allEdgeKeys.size,
            faceCount = faces.size,
            triangleCount = triList.size / 3,
            vertexColors = colsArr
        )
    }

    fun toCustomMeshData(
        meshId: String,
        revision: Long = System.nanoTime(),
        summaryOverride: String? = null
    ): CustomMeshData {
        // Guard GPU ShortArray index range cleanly if mesh exceeded 24k verts
        val safeMesh = if (vertices.size > MAX_GPU_SHORT_VERTS) {
            RetopologyEngine.decimateByClustering(this, targetRatio = (MAX_GPU_SHORT_VERTS.toFloat() / vertices.size).coerceIn(0.15f, 0.9f))
        } else this

        safeMesh.ensureAuxiliaryArraysAligned()
        val buf = safeMesh.toMeshBuffers()
        val vc = safeMesh.vertices.size
        val polyCounts = IntArray(safeMesh.faces.size)
        var totalPolyIndices = 0
        for (i in safeMesh.faces.indices) {
            val c = safeMesh.faces[i].size
            polyCounts[i] = c
            totalPolyIndices += c
        }
        val polyIndices = IntArray(totalPolyIndices)
        var pCursor = 0
        for (poly in safeMesh.faces) {
            for (vi in poly) polyIndices[pCursor++] = vi
        }

        val uvArr = if (safeMesh.uvs.size == vc && vc > 0) {
            FloatArray(vc * 2).also { out ->
                for (i in 0 until vc) {
                    out[i * 2] = safeMesh.uvs[i].first
                    out[i * 2 + 1] = safeMesh.uvs[i].second
                }
            }
        } else null

        val creaseKeys = if (safeMesh.edgeCreases.isNotEmpty()) safeMesh.edgeCreases.keys.toLongArray() else null
        val creaseVals = creaseKeys?.let { keys -> FloatArray(keys.size) { safeMesh.edgeCreases[keys[it]] ?: 0f } }
        val vCreases = if (safeMesh.vertexCreases.any { it > 0.001f }) safeMesh.vertexCreases.toFloatArray() else null
        val maskArr = if (safeMesh.sculptMasks.any { it > 0.001f }) safeMesh.sculptMasks.toFloatArray() else null

        return CustomMeshData(
            meshId = meshId,
            vertices = buf.vertices,
            normals = buf.normals,
            triangleIndices = buf.triangleIndices,
            wireIndices = buf.wireIndices,
            vertexColors = buf.vertexColors,
            doubleSided = safeMesh.doubleSided,
            sourceSummary = summaryOverride ?: safeMesh.sourceSummary.ifBlank { "${safeMesh.vertices.size}v / ${safeMesh.faces.size}f" },
            uvs = uvArr,
            polyCounts = polyCounts,
            polyIndices = polyIndices,
            creaseEdges = creaseKeys,
            creaseWeights = creaseVals,
            vertexCreases = vCreases,
            sculptMask = maskArr,
            geometryRevision = revision
        )
    }
}
