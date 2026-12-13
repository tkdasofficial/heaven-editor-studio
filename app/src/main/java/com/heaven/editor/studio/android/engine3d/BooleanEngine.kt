package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.BooleanOperation
import kotlin.math.*

/**
 * Boolean CSG & Hard-Surface Modeling Engine (Part 5).
 * Executes crisp BSP-based CSG Union / Difference / Intersection for closed solids,
 * weighted normals, hard-surface panel cutouts, and repeated mechanical bolt placement.
 */
object BooleanEngine {

    private const val EPS = 1e-4f
    private const val MAX_BSP_POLYS = 12_000

    private class Plane(val normal: Vec3, val w: Float) {
        fun clone() = Plane(normal, w)
        fun flip() = Plane(normal * -1f, -w)
    }

    private class CsgPoly(val verts: List<Vec3>, val plane: Plane) {
        fun flipped(): CsgPoly = CsgPoly(verts.reversed(), plane.flip())
    }

    private class BspNode(polys: List<CsgPoly> = emptyList()) {
        var plane: Plane? = null
        var front: BspNode? = null
        var back: BspNode? = null
        val polygons = ArrayList<CsgPoly>()

        init {
            if (polys.isNotEmpty()) build(polys)
        }

        fun clone(): BspNode {
            val n = BspNode()
            n.plane = plane?.clone()
            n.polygons.addAll(polygons)
            n.front = front?.clone()
            n.back = back?.clone()
            return n
        }

        fun invert() {
            for (i in polygons.indices) polygons[i] = polygons[i].flipped()
            plane = plane?.flip()
            front?.invert()
            back?.invert()
            val tmp = front; front = back; back = tmp
        }

        fun clipPolygons(list: List<CsgPoly>): List<CsgPoly> {
            val p = plane ?: return list
            var fList = ArrayList<CsgPoly>()
            var bList = ArrayList<CsgPoly>()
            for (poly in list) splitPolygon(p, poly, fList, bList, fList, bList)
            if (front != null) fList = ArrayList(front!!.clipPolygons(fList))
            bList = if (back != null) ArrayList(back!!.clipPolygons(bList)) else ArrayList()
            fList.addAll(bList)
            return fList
        }

        fun clipTo(bsp: BspNode) {
            val clipped = bsp.clipPolygons(polygons)
            polygons.clear()
            polygons.addAll(clipped)
            front?.clipTo(bsp)
            back?.clipTo(bsp)
        }

        fun allPolygons(): List<CsgPoly> {
            val list = ArrayList<CsgPoly>(polygons)
            front?.let { list.addAll(it.allPolygons()) }
            back?.let { list.addAll(it.allPolygons()) }
            return list
        }

        fun build(polys: List<CsgPoly>, depth: Int = 0) {
            if (polys.isEmpty() || depth > 48) return
            if (plane == null) plane = polys[0].plane.clone()
            val p = plane!!
            val fList = ArrayList<CsgPoly>()
            val bList = ArrayList<CsgPoly>()
            for (poly in polys) {
                splitPolygon(p, poly, polygons, polygons, fList, bList)
            }
            if (fList.isNotEmpty()) {
                if (front == null) front = BspNode()
                front!!.build(fList, depth + 1)
            }
            if (bList.isNotEmpty()) {
                if (back == null) back = BspNode()
                back!!.build(bList, depth + 1)
            }
        }
    }

    private fun splitPolygon(
        plane: Plane,
        poly: CsgPoly,
        coplanarFront: MutableList<CsgPoly>,
        coplanarBack: MutableList<CsgPoly>,
        front: MutableList<CsgPoly>,
        back: MutableList<CsgPoly>
    ) {
        val COPLANAR = 0; val FRONT = 1; val BACK = 2; val SPANNING = 3
        var polyType = 0
        val types = IntArray(poly.verts.size)
        for (i in poly.verts.indices) {
            val t = plane.normal.dot(poly.verts[i]) - plane.w
            val type = when {
                t < -EPS -> BACK
                t > EPS -> FRONT
                else -> COPLANAR
            }
            polyType = polyType or type
            types[i] = type
        }

        when (polyType) {
            COPLANAR -> {
                if (plane.normal.dot(poly.plane.normal) > 0f) coplanarFront.add(poly)
                else coplanarBack.add(poly)
            }
            FRONT -> front.add(poly)
            BACK -> back.add(poly)
            SPANNING -> {
                val f = ArrayList<Vec3>(poly.verts.size + 1)
                val b = ArrayList<Vec3>(poly.verts.size + 1)
                for (i in poly.verts.indices) {
                    val j = (i + 1) % poly.verts.size
                    val ti = types[i]; val tj = types[j]
                    val vi = poly.verts[i]; val vj = poly.verts[j]
                    if (ti != BACK) f.add(vi)
                    if (ti != FRONT) b.add(vi)
                    if ((ti or tj) == SPANNING) {
                        val denom = plane.normal.dot(vj - vi)
                        val t = if (abs(denom) > 1e-6f) ((plane.w - plane.normal.dot(vi)) / denom).coerceIn(0f, 1f) else 0.5f
                        val v = vi + (vj - vi) * t
                        f.add(v); b.add(v)
                    }
                }
                if (f.size >= 3) front.add(CsgPoly(f, poly.plane))
                if (b.size >= 3) back.add(CsgPoly(b, poly.plane))
            }
        }
    }

    fun execute(meshA: EditableMesh, meshB: EditableMesh, op: BooleanOperation): EditableMesh {
        val polysA = toCsgPolys(meshA)
        val polysB = toCsgPolys(meshB)
        if (polysA.isEmpty()) return meshB.copy()
        if (polysB.isEmpty()) return meshA.copy()

        if (polysA.size + polysB.size > MAX_BSP_POLYS) {
            // Decimate high-density inputs into crisp CSG range to guarantee interactive performance
            val aSimple = RetopologyEngine.decimateByClustering(meshA, 0.35f)
            val bSimple = RetopologyEngine.decimateByClustering(meshB, 0.35f)
            return executeBspInternal(toCsgPolys(aSimple), toCsgPolys(bSimple), op)
        }
        return executeBspInternal(polysA, polysB, op)
    }

    private fun executeBspInternal(polysA: List<CsgPoly>, polysB: List<CsgPoly>, op: BooleanOperation): EditableMesh {
        val a = BspNode(polysA)
        val b = BspNode(polysB)

        val resultPolys = when (op) {
            BooleanOperation.UNION -> {
                a.clipTo(b)
                b.clipTo(a)
                b.invert()
                b.clipTo(a)
                b.invert()
                a.build(b.allPolygons())
                a.allPolygons()
            }
            BooleanOperation.DIFFERENCE -> {
                a.invert()
                a.clipTo(b)
                b.clipTo(a)
                b.invert()
                b.clipTo(a)
                b.invert()
                a.build(b.allPolygons())
                a.invert()
                a.allPolygons()
            }
            BooleanOperation.INTERSECTION -> {
                a.invert()
                b.clipTo(a)
                b.invert()
                a.clipTo(b)
                b.clipTo(a)
                a.build(b.allPolygons())
                a.invert()
                a.allPolygons()
            }
        }

        val out = EditableMesh(sourceSummary = "Boolean ${op.label}")
        val vertIndexMap = HashMap<Triple<Int, Int, Int>, Int>(resultPolys.size * 3)
        fun getWeldedVert(p: Vec3): Int {
            val key = Triple((p.x * 1000f).roundToInt(), (p.y * 1000f).roundToInt(), (p.z * 1000f).roundToInt())
            return vertIndexMap.getOrPut(key) { out.addVertex(p) }
        }

        for (cp in resultPolys) {
            if (cp.verts.size < 3) continue
            val polyIdx = IntArray(cp.verts.size) { getWeldedVert(cp.verts[it]) }
            val dedup = polyIdx.distinct()
            if (dedup.size >= 3) out.faces.add(dedup.toIntArray())
        }
        return MeshTopologyEngine.cleanupMesh(out, weldThreshold = 0.001f).apply {
            sourceSummary = "Boolean ${op.label}"
        }
    }

    private fun toCsgPolys(mesh: EditableMesh): List<CsgPoly> {
        val triMesh = MeshTopologyEngine.triangulate(mesh)
        val list = ArrayList<CsgPoly>(triMesh.faces.size)
        for (poly in triMesh.faces) {
            if (poly.size < 3) continue
            val v0 = triMesh.vertices[poly[0]]
            val v1 = triMesh.vertices[poly[1]]
            val v2 = triMesh.vertices[poly[2]]
            val n = (v1 - v0).cross(v2 - v0)
            val len = n.length()
            if (len < 1e-6f) continue
            val normal = n * (1f / len)
            list.add(CsgPoly(listOf(v0, v1, v2), Plane(normal, normal.dot(v0))))
        }
        return list
    }

    /**
     * Face-area weighted normals preserving hard-surface crisp bevel shading.
     */
    fun applyWeightedNormals(mesh: EditableMesh, weightPower: Float = 2.0f): EditableMesh {
        val out = mesh.copy()
        val vc = out.vertices.size
        val accX = FloatArray(vc)
        val accY = FloatArray(vc)
        val accZ = FloatArray(vc)
        for (fi in out.faces.indices) {
            val area = out.faceArea(fi).coerceAtLeast(1e-6f)
            val w = area.pow(weightPower.coerceIn(0.5f, 4f))
            val n = out.faceNormal(fi)
            for (v in out.faces[fi]) {
                accX[v] += n.x * w
                accY[v] += n.y * w
                accZ[v] += n.z * w
            }
        }
        out.normals.clear()
        for (i in 0 until vc) {
            out.normals.add(Vec3(accX[i], accY[i], accZ[i]).normalized())
        }
        return out
    }

    /**
     * Hard-surface recessed panel cutout carved cleanly with Boolean Difference.
     */
    fun createPanelCutout(
        base: EditableMesh,
        center: Vec3 = Vec3(0f, 0.5f, 0f),
        width: Float = 0.6f,
        height: Float = 0.3f,
        depth: Float = 0.6f
    ): EditableMesh {
        val cutter = ProceduralGeometryEngine.createBox(width, height, depth, 1)
        for (i in cutter.vertices.indices) cutter.vertices[i] = cutter.vertices[i] + center
        return execute(base, cutter, BooleanOperation.DIFFERENCE)
    }

    /**
     * Repeated mechanical detail: places hex bolt fasteners onto face centers or selected face indices.
     */
    fun placeFastenersOnFaces(
        base: EditableMesh,
        faceIndices: Set<Int>,
        fastenerRadius: Float = 0.06f,
        maxFasteners: Int = 12
    ): EditableMesh {
        val targets = if (faceIndices.isEmpty()) base.faces.indices.take(4) else faceIndices.filter { it in base.faces.indices }.take(maxFasteners)
        if (targets.isEmpty()) return base.copy()

        val protoBolt = ProceduralGeometryEngine.createHexBolt(radius = fastenerRadius, length = fastenerRadius * 2.4f)
        val parts = ArrayList<EditableMesh>(targets.size + 1)
        parts.add(base)

        for (fi in targets) {
            val c = base.faceCentroid(fi)
            val n = base.faceNormal(fi).normalized()
            val up = Vec3(0f, 1f, 0f)
            val rotAxis = up.cross(n)
            val rotDot = up.dot(n).coerceIn(-1f, 1f)
            val angle = acos(rotDot)

            val inst = protoBolt.copy()
            for (i in inst.vertices.indices) {
                var p = inst.vertices[i]
                if (rotAxis.length() > 1e-4f) {
                    val k = rotAxis.normalized()
                    val ca = cos(angle); val sa = sin(angle)
                    p = p * ca + k.cross(p) * sa + k * (k.dot(p) * (1f - ca))
                } else if (rotDot < -0.99f) {
                    p = Vec3(p.x, -p.y, -p.z)
                }
                inst.vertices[i] = p + c
            }
            parts.add(inst)
        }
        return MeshEditingEngine.mergeMeshes(parts).apply {
            sourceSummary = "Hard-Surface Fasteners (+${targets.size})"
        }
    }
}
