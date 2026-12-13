package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.BooleanOperation
import com.heaven.editor.studio.android.domain.model.Modifier3D
import com.heaven.editor.studio.android.domain.model.ModifierType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import kotlin.math.*

/**
 * Non-Destructive Modifier Stack Engine (Part 11):
 * Evaluates and bakes all 15 modifiers live without mutating base geometry until Apply.
 */
object ModifierEngine {

    fun applyStack(
        base: EditableMesh,
        owner: SceneObject3D,
        sceneLookup: ((String) -> SceneObject3D?)? = null,
        lodLimitVerts: Int = EditableMesh.MAX_GPU_SHORT_VERTS
    ): EditableMesh {
        var cur = base
        for (mod in owner.modifiers) {
            if (!mod.enabled) continue
            cur = applySingleModifier(cur, mod, owner, sceneLookup, lodLimitVerts)
        }
        return cur
    }

    fun applySingleModifier(
        mesh: EditableMesh,
        mod: Modifier3D,
        owner: SceneObject3D? = null,
        sceneLookup: ((String) -> SceneObject3D?)? = null,
        lodLimitVerts: Int = EditableMesh.MAX_GPU_SHORT_VERTS
    ): EditableMesh {
        if (!mod.enabled) return mesh
        if (mesh.vertices.size > lodLimitVerts && mod.type != ModifierType.DECIMATE) {
            return mesh
        }
        return when (mod.type) {
            ModifierType.MIRROR -> {
                val merge = mod.paramFloat < 0.05f
                val shifted = if (!merge) {
                    val m = mesh.copy()
                    val off = mod.paramFloat
                    for (i in m.vertices.indices) {
                        val v = m.vertices[i]
                        m.vertices[i] = when (mod.axis) {
                            "Y" -> Vec3(v.x, v.y + off, v.z)
                            "Z" -> Vec3(v.x, v.y, v.z + off)
                            else -> Vec3(v.x + off, v.y, v.z)
                        }
                    }
                    m
                } else mesh
                MeshEditingEngine.mirrorGeometry(shifted, axis = mod.axis, mergeCenter = merge, mergeThreshold = 0.015f)
            }
            ModifierType.ARRAY -> {
                val isRadial = mod.mode.equals("RADIAL", ignoreCase = true)
                val spacing = if (isRadial) mod.paramFloat else mod.paramFloat.coerceAtLeast(0.25f) * 2.0f
                val angle = if (mod.paramFloat2 > 1f) mod.paramFloat2 else 360f
                ProceduralGeometryEngine.duplicateArray(
                    source = mesh,
                    count = mod.paramInt.coerceIn(1, 16),
                    radial = isRadial,
                    axis = mod.axis,
                    spacing = spacing,
                    angleDeg = angle
                )
            }
            ModifierType.BEVEL -> {
                val w = mod.paramFloat.coerceIn(0.01f, 0.45f)
                val segs = mod.paramInt.coerceIn(1, 8)
                val prof = if (mod.paramFloat2 > 0.01f) mod.paramFloat2.coerceIn(0.05f, 1.0f) else 0.5f
                if (mesh.vertices.size > 4000) mesh
                else MeshEditingEngine.bevelEdges(mesh, mesh.uniqueEdges().toSet(), width = w, segments = segs, profile = prof)
            }
            ModifierType.SOLIDIFY -> {
                buildSolidifyShell(mesh, thickness = mod.paramFloat.coerceIn(0.01f, 1.5f), offsetBias = mod.paramFloat2)
            }
            ModifierType.SUBDIVISION -> {
                val levels = mod.paramInt.coerceIn(1, 2)
                if (mod.mode.equals("SIMPLE", ignoreCase = true)) {
                    MeshEditingEngine.subdivideSimple(mesh, levels)
                } else {
                    MeshEditingEngine.subdivideCatmullClark(mesh, levels)
                }
            }
            ModifierType.BOOLEAN -> {
                val targetId = mod.targetObjectId
                val targetObj = if (!targetId.isNullOrBlank()) sceneLookup?.invoke(targetId) else null
                if (targetObj == null || targetObj.id == owner?.id) return mesh
                val targetLocalMesh = buildTransformedTargetInOwnerSpace(targetObj, owner)
                val op = when (mod.mode.uppercase()) {
                    "UNION" -> BooleanOperation.UNION
                    "INTERSECTION", "INTERSECT" -> BooleanOperation.INTERSECTION
                    else -> BooleanOperation.DIFFERENCE
                }
                BooleanEngine.execute(mesh, targetLocalMesh, op)
            }
            ModifierType.REMESH -> {
                val res = mod.paramInt.coerceIn(8, 22)
                RetopologyEngine.voxelRemesh(mesh, resolution = res)
            }
            ModifierType.DECIMATE -> {
                val ratio = mod.paramFloat.coerceIn(0.1f, 0.95f)
                RetopologyEngine.decimateByClustering(mesh, targetRatio = ratio)
            }
            ModifierType.SMOOTH -> {
                MeshEditingEngine.smoothGeometry(
                    mesh,
                    targetVerts = null,
                    factor = mod.paramFloat.coerceIn(0.05f, 0.9f),
                    iterations = mod.paramInt.coerceIn(1, 8)
                )
            }
            ModifierType.WEIGHTED_NORMAL -> {
                BooleanEngine.applyWeightedNormals(mesh, weightPower = mod.paramFloat.coerceIn(0.5f, 4f) * 2f)
            }
            ModifierType.WIREFRAME -> {
                buildWireframeStruts(mesh, thickness = mod.paramFloat.coerceIn(0.01f, 0.25f))
            }
            ModifierType.DISPLACE -> {
                applyDisplace(mesh, strength = mod.paramFloat, freq = (mod.paramFloat2.takeIf { it > 0.1f } ?: 3.5f))
            }
            ModifierType.SHRINKWRAP -> {
                val targetId = mod.targetObjectId
                val targetObj = if (!targetId.isNullOrBlank()) sceneLookup?.invoke(targetId) else null
                if (targetObj == null) return mesh
                val targetLocal = buildTransformedTargetInOwnerSpace(targetObj, owner)
                RetopologyEngine.shrinkwrapToTarget(mesh, targetLocal, offset = mod.paramFloat)
            }
            ModifierType.SIMPLE_DEFORM -> {
                applySimpleDeform(mesh, mode = mod.mode.ifBlank { "TWIST" }, factor = mod.paramFloat, axis = mod.axis)
            }
            ModifierType.LATTICE_DEFORM -> {
                applyLatticeDeform(mesh, strength = mod.paramFloat, axis = mod.axis, mode = mod.mode.ifBlank { "TAPER_FFD" })
            }
        }
    }

    private fun buildSolidifyShell(mesh: EditableMesh, thickness: Float, offsetBias: Float): EditableMesh {
        if (mesh.vertices.size * 2 > EditableMesh.MAX_GPU_SHORT_VERTS) return mesh
        val out = EditableMesh(doubleSided = false, sourceSummary = "Solidify ($thickness)")
        if (mesh.normals.size != mesh.vertices.size) mesh.recomputeNormals()
        val vc = mesh.vertices.size
        val outerMap = IntArray(vc)
        val innerMap = IntArray(vc)
        val bias = offsetBias.coerceIn(-1f, 1f)
        val dOut = thickness * (0.5f + bias * 0.5f)
        val dIn = thickness * (-0.5f + bias * 0.5f)

        for (i in 0 until vc) {
            val p = mesh.vertices[i]
            val n = mesh.normals[i]
            outerMap[i] = out.addVertex(p + n * dOut, mesh.uvs.getOrNull(i), mesh.vertexColors.getOrNull(i))
        }
        for (i in 0 until vc) {
            val p = mesh.vertices[i]
            val n = mesh.normals[i]
            innerMap[i] = out.addVertex(p + n * dIn, mesh.uvs.getOrNull(i), mesh.vertexColors.getOrNull(i))
        }
        for (poly in mesh.faces) {
            out.faces.add(IntArray(poly.size) { outerMap[poly[it]] })
            out.faces.add(IntArray(poly.size) { innerMap[poly[poly.size - 1 - it]] })
        }
        // Rim bridge on open boundary edges
        val edgeMap = mesh.buildEdgeToFaces()
        for ((ek, adj) in edgeMap) {
            if (adj.size == 1) {
                val a = EditableMesh.edgeA(ek); val b = EditableMesh.edgeB(ek)
                out.faces.add(intArrayOf(outerMap[a], outerMap[b], innerMap[b], innerMap[a]))
            }
        }
        out.recomputeNormals()
        return out
    }

    private fun buildWireframeStruts(mesh: EditableMesh, thickness: Float): EditableMesh {
        val edges = mesh.uniqueEdges()
        if (edges.isEmpty() || edges.size * 8 > EditableMesh.MAX_GPU_SHORT_VERTS) return mesh
        val out = EditableMesh(sourceSummary = "Wireframe (${edges.size} struts)")
        val r = thickness * 0.5f
        for (ek in edges) {
            val p0 = mesh.vertices[EditableMesh.edgeA(ek)]
            val p1 = mesh.vertices[EditableMesh.edgeB(ek)]
            val dir = p1 - p0
            if (dir.length() < 1e-4f) continue
            val dn = dir.normalized()
            val ref = if (abs(dn.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
            val u = dn.cross(ref).normalized() * r
            val v = dn.cross(u).normalized() * r
            val b0 = intArrayOf(
                out.addVertex(p0 + u + v), out.addVertex(p0 - u + v),
                out.addVertex(p0 - u - v), out.addVertex(p0 + u - v)
            )
            val b1 = intArrayOf(
                out.addVertex(p1 + u + v), out.addVertex(p1 - u + v),
                out.addVertex(p1 - u - v), out.addVertex(p1 + u - v)
            )
            for (k in 0 until 4) {
                val nk = (k + 1) % 4
                out.faces.add(intArrayOf(b0[k], b0[nk], b1[nk], b1[k]))
            }
            out.faces.add(intArrayOf(b0[3], b0[2], b0[1], b0[0]))
            out.faces.add(b1)
        }
        out.recomputeNormals()
        return out
    }

    private fun applyDisplace(mesh: EditableMesh, strength: Float, freq: Float): EditableMesh {
        val out = mesh.copy()
        if (out.normals.size != out.vertices.size) out.recomputeNormals()
        for (i in out.vertices.indices) {
            val p = out.vertices[i]
            val n = out.normals[i]
            val wave = (sin(p.x * freq) * cos(p.y * freq) + sin(p.z * freq * 1.3f)) * 0.5f
            out.vertices[i] = p + n * (wave * strength)
        }
        out.recomputeNormals()
        return out
    }

    private fun applySimpleDeform(mesh: EditableMesh, mode: String, factor: Float, axis: String): EditableMesh {
        val out = mesh.copy()
        val (mn, mx) = out.bounds()
        val spanY = (mx.y - mn.y).coerceAtLeast(0.01f)
        val spanX = (mx.x - mn.x).coerceAtLeast(0.01f)
        for (i in out.vertices.indices) {
            val p = out.vertices[i]
            val ny = ((p.y - mn.y) / spanY) - 0.5f
            val nx = ((p.x - mn.x) / spanX) - 0.5f
            out.vertices[i] = when (mode.uppercase()) {
                "BEND" -> {
                    val ang = nx * factor * 1.5f
                    val r = 2.0f / factor.coerceAtLeast(0.15f)
                    Vec3(sin(ang) * (r + p.y), (cos(ang) - 1f) * r + p.y, p.z)
                }
                "TAPER" -> {
                    val s = (1f + ny * factor).coerceIn(0.15f, 3.5f)
                    Vec3(p.x * s, p.y, p.z * s)
                }
                "STRETCH" -> {
                    val sY = (1f + factor).coerceIn(0.2f, 4f)
                    val sRad = 1f / sqrt(sY)
                    Vec3(p.x * sRad, p.y * sY, p.z * sRad)
                }
                else -> { // TWIST
                    val ang = ny * factor * 2.5f
                    val ca = cos(ang); val sa = sin(ang)
                    when (axis) {
                        "X" -> Vec3(p.x, p.y * ca - p.z * sa, p.y * sa + p.z * ca)
                        "Z" -> Vec3(p.x * ca - p.y * sa, p.x * sa + p.y * ca, p.z)
                        else -> Vec3(p.x * ca - p.z * sa, p.y, p.x * sa + p.z * ca)
                    }
                }
            }
        }
        out.recomputeNormals()
        return out
    }

    private fun applyLatticeDeform(mesh: EditableMesh, strength: Float, axis: String, mode: String): EditableMesh {
        val out = mesh.copy()
        val (mn, mx) = out.bounds()
        val cx = (mn.x + mx.x) * 0.5f; val cy = (mn.y + mx.y) * 0.5f; val cz = (mn.z + mx.z) * 0.5f
        val hx = ((mx.x - mn.x) * 0.5f).coerceAtLeast(0.05f)
        val hy = ((mx.y - mn.y) * 0.5f).coerceAtLeast(0.05f)
        val hz = ((mx.z - mn.z) * 0.5f).coerceAtLeast(0.05f)
        for (i in out.vertices.indices) {
            val p = out.vertices[i]
            val u = ((p.x - cx) / hx).coerceIn(-1f, 1f)
            val v = ((p.y - cy) / hy).coerceIn(-1f, 1f)
            val w = ((p.z - cz) / hz).coerceIn(-1f, 1f)
            val bulge = (1f - v * v) * strength
            out.vertices[i] = when (mode.uppercase()) {
                "PINCH" -> Vec3(cx + u * hx * (1f - bulge * 0.5f), p.y, cz + w * hz * (1f - bulge * 0.5f))
                "SHEAR" -> Vec3(p.x + v * strength * hx * 0.5f, p.y, p.z)
                else -> Vec3(cx + u * hx * (1f + bulge * 0.5f), p.y, cz + w * hz * (1f + bulge * 0.5f))
            }
        }
        out.recomputeNormals()
        return out
    }

    private fun buildTransformedTargetInOwnerSpace(target: SceneObject3D, owner: SceneObject3D?): EditableMesh {
        val raw = EditableMesh.fromSceneObject(target)
        val tMat = Math3D.trsMatrix(
            target.transform.locX.toFloat(), target.transform.locY.toFloat(), target.transform.locZ.toFloat(),
            target.transform.rotX, target.transform.rotY, target.transform.rotZ,
            target.transform.scaleX.toFloat(), target.transform.scaleY.toFloat(), target.transform.scaleZ.toFloat()
        )
        val ox = owner?.transform?.locX?.toFloat() ?: 0f
        val oy = owner?.transform?.locY?.toFloat() ?: 0f
        val oz = owner?.transform?.locZ?.toFloat() ?: 0f
        val sx = owner?.transform?.scaleX?.toFloat()?.takeIf { abs(it) > 1e-4f } ?: 1f
        val sy = owner?.transform?.scaleY?.toFloat()?.takeIf { abs(it) > 1e-4f } ?: 1f
        val sz = owner?.transform?.scaleZ?.toFloat()?.takeIf { abs(it) > 1e-4f } ?: 1f

        for (i in raw.vertices.indices) {
            val p = raw.vertices[i]
            val wx = tMat[0] * p.x + tMat[4] * p.y + tMat[8] * p.z + tMat[12]
            val wy = tMat[1] * p.x + tMat[5] * p.y + tMat[9] * p.z + tMat[13]
            val wz = tMat[2] * p.x + tMat[6] * p.y + tMat[10] * p.z + tMat[14]
            raw.vertices[i] = Vec3((wx - ox) / sx, (wy - oy) / sy, (wz - oz) / sz)
        }
        raw.recomputeNormals()
        return raw
    }
}
