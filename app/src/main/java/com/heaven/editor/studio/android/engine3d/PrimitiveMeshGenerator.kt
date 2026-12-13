package com.heaven.editor.studio.android.engine3d

import com.heaven.editor.studio.android.domain.model.Modifier3D
import com.heaven.editor.studio.android.domain.model.ModifierType
import com.heaven.editor.studio.android.domain.model.PrimitiveType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import com.heaven.editor.studio.android.engine3d.animation.MorphTargetEngine
import com.heaven.editor.studio.android.engine3d.rigging.DeformationEngine
import com.heaven.editor.studio.android.engine3d.rigging.RigRenderPoseRegistry
import kotlin.math.*

data class MeshBuffers(
    val vertices: FloatArray,        // 3 floats per vertex
    val normals: FloatArray,         // 3 floats per vertex
    val triangleIndices: ShortArray, // 3 shorts per triangle
    val wireIndices: ShortArray,     // 2 shorts per edge
    val vertexCount: Int,
    val edgeCount: Int,
    val faceCount: Int,
    val triangleCount: Int,
    val nonManifoldCount: Int = 0,
    val duplicateVertexCount: Int = 0,
    val vertexColors: FloatArray? = null // optional 3 RGB floats per vertex
)

object PrimitiveMeshGenerator {

    private const val MAX_CPU_MESH_CACHE = 96
    private val cpuMeshCache = object : LinkedHashMap<String, MeshBuffers>(MAX_CPU_MESH_CACHE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MeshBuffers>?): Boolean {
            return size > MAX_CPU_MESH_CACHE
        }
    }

    fun clearCache() {
        synchronized(cpuMeshCache) {
            cpuMeshCache.clear()
        }
    }

    fun cacheSize(): Int = synchronized(cpuMeshCache) { cpuMeshCache.size }

    fun meshSignature(obj: SceneObject3D, maxSegmentsCap: Int = 32, lodTier: LodTier = LodTier.LOD0_HIGH): String {
        val modSig = if (obj.modifiers.isEmpty()) "" else buildString(obj.modifiers.size * 32) {
            for (i in obj.modifiers.indices) {
                val m = obj.modifiers[i]
                if (i > 0) append(';')
                append(m.type.name).append(':').append(m.enabled).append(':')
                    .append(m.paramInt).append(':').append(m.paramFloat).append(':').append(m.axis)
                    .append(':').append(m.paramFloat2).append(':').append(m.mode).append(':').append(m.targetObjectId ?: "")
            }
        }
        val pp = obj.primitiveParams
        val ppSig = if (pp == null) "" else "${pp.width},${pp.height},${pp.depth},${pp.radius},${pp.innerRadius},${pp.segments},${pp.rings},${pp.resolution},${pp.subdivisions},${pp.sides},${pp.polygonPoints.size}"
        val curveSig = obj.curveData?.let { "${it.splineType.name}:${it.points.size}:${it.closed}:${it.bevelRadius}:${it.extrudeDepth}:${it.resolution}" } ?: ""
        val rigSig = RigRenderPoseRegistry.signatureSuffixForObject(obj)
        val morphSig = MorphTargetEngine.shapeKeySignatureSuffix(obj)
        return "${obj.kind.name}|${obj.primitiveType}|${obj.customMesh?.meshId ?: ""}:${obj.customMesh?.geometryRevision ?: 0L}|${obj.paramA}|${obj.paramB}|$ppSig|$curveSig|${obj.vertexOffsetScale}|${obj.taperFactor}|${obj.extraSubdivisions}|$maxSegmentsCap|${lodTier.name}|$modSig$morphSig$rigSig"
    }

    fun estimateBoundingRadius(obj: SceneObject3D): Double {
        val maxScale = maxOf(abs(obj.transform.scaleX), abs(obj.transform.scaleY), abs(obj.transform.scaleZ), 0.1)
        val cm = obj.customMesh
        val baseRadius = if (cm != null && cm.vertices.size >= 3) {
            var maxSq = 0f
            var i = 0
            while (i + 2 < cm.vertices.size) {
                val vx = cm.vertices[i]
                val vy = cm.vertices[i + 1]
                val vz = cm.vertices[i + 2]
                val dSq = vx * vx + vy * vy + vz * vz
                if (dSq > maxSq) maxSq = dSq
                i += 3
            }
            sqrt(maxSq.toDouble()).coerceAtLeast(0.35)
        } else {
            val pp = obj.primitiveParams
            when (obj.primitiveType) {
                PrimitiveType.CUBE, PrimitiveType.PLANE, PrimitiveType.GRID -> maxOf(pp?.width ?: obj.paramA, pp?.depth ?: obj.paramA, pp?.height ?: obj.paramA).toDouble() * 0.9
                PrimitiveType.CYLINDER, PrimitiveType.CONE, PrimitiveType.CAPSULE, PrimitiveType.PYRAMID, PrimitiveType.TUBE -> maxOf(pp?.radius ?: obj.paramA, (pp?.height ?: obj.paramA * 2f) * 0.6f).toDouble() * 1.4
                PrimitiveType.TORUS -> (pp?.radius ?: obj.paramA).toDouble() * 1.35
                null -> if (obj.curveData != null) 3.0 else 0.6
                else -> (pp?.radius ?: obj.paramA).toDouble()
            }
        }
        var arrayBoost = 0.0
        for (i in obj.modifiers.indices) {
            val m = obj.modifiers[i]
            if (m.enabled && m.type == ModifierType.ARRAY) {
                val b = m.paramInt * m.paramFloat.coerceAtLeast(0.4f) * 2.2
                if (b > arrayBoost) arrayBoost = b
            }
        }
        return (baseRadius + arrayBoost) * maxScale
    }

    fun createEmptyGizmoPublic(): MeshBuffers = createEmptyGizmo()

    fun generateBasePrimitiveEditable(obj: SceneObject3D, maxSegmentsCap: Int = 32): EditableMesh {
        return ProceduralGeometryEngine.buildPrimitiveEditable(obj, maxSegmentsCap)
    }

    fun generateForObject(
        obj: SceneObject3D,
        maxSegmentsCap: Int = 32,
        lodTier: LodTier = LodTier.LOD0_HIGH,
        useCache: Boolean = true,
        sceneLookup: ((String) -> SceneObject3D?)? = null
    ): MeshBuffers {
        val hasSceneDep = obj.modifiers.any { it.enabled && (it.type == ModifierType.BOOLEAN || it.type == ModifierType.SHRINKWRAP) && !it.targetObjectId.isNullOrBlank() }
        val sig = if (useCache && !hasSceneDep) meshSignature(obj, maxSegmentsCap, lodTier) else ""
        if (useCache && !hasSceneDep) {
            synchronized(cpuMeshCache) {
                cpuMeshCache[sig]?.let { return it }
            }
        }
        val built = buildMeshUncached(obj, maxSegmentsCap, lodTier, sceneLookup)
        if (useCache && !hasSceneDep) {
            synchronized(cpuMeshCache) {
                cpuMeshCache[sig] = built
            }
        }
        return built
    }

    private fun buildMeshUncached(
        obj: SceneObject3D,
        maxSegmentsCap: Int,
        lodTier: LodTier,
        sceneLookup: ((String) -> SceneObject3D?)? = null
    ): MeshBuffers {
        val customMesh = obj.customMesh
        if (lodTier == LodTier.LOD3_PROXY_BOX && customMesh != null) {
            return createCustomProxyBox(customMesh)
        }
        if (lodTier == LodTier.LOD3_PROXY_BOX && obj.primitiveType != null) {
            return createCube(obj.paramA.coerceAtLeast(0.5f), 1)
        }
        val effectiveSegCap = when (lodTier) {
            LodTier.LOD0_HIGH -> maxSegmentsCap
            LodTier.LOD1_MEDIUM -> (maxSegmentsCap * 0.55f).toInt().coerceAtLeast(8)
            LodTier.LOD2_LOW -> (maxSegmentsCap * 0.30f).toInt().coerceAtLeast(6)
            LodTier.LOD3_PROXY_BOX -> 6
        }
        val effectiveSubdiv = when (lodTier) {
            LodTier.LOD0_HIGH -> obj.extraSubdivisions
            LodTier.LOD1_MEDIUM -> (obj.extraSubdivisions / 2)
            LodTier.LOD2_LOW, LodTier.LOD3_PROXY_BOX -> 0
        }
        val pp = obj.primitiveParams
        val base = when {
            customMesh != null -> fromCustomMeshData(customMesh, lodTier, effectiveSubdiv)
            obj.kind == com.heaven.editor.studio.android.domain.model.ObjectKind3D.CURVE && obj.curveData != null ->
                CurveSplineEngine.toEditableMesh(obj.curveData).toMeshBuffers()
            pp != null -> ProceduralGeometryEngine.buildPrimitiveEditable(obj.copy(extraSubdivisions = effectiveSubdiv), effectiveSegCap).toMeshBuffers()
            else -> when (obj.primitiveType) {
                PrimitiveType.CUBE -> createCube(obj.paramA, (obj.paramB + effectiveSubdiv).coerceIn(1, 5).let { if (lodTier == LodTier.LOD2_LOW) 1 else it })
                PrimitiveType.UV_SPHERE -> createUvSphere(obj.paramA, obj.paramB.coerceIn(6, effectiveSegCap), (obj.paramB / 2).coerceIn(4, (effectiveSegCap / 2).coerceAtLeast(4)))
                PrimitiveType.ICOSPHERE -> createIcosphere(obj.paramA, (obj.paramB + effectiveSubdiv).coerceIn(0, if (lodTier == LodTier.LOD0_HIGH) 3 else 1))
                PrimitiveType.PLANE -> createPlane(obj.paramA, (obj.paramB + effectiveSubdiv).coerceIn(1, 8).let { if (lodTier == LodTier.LOD2_LOW) 1 else it })
                PrimitiveType.CIRCLE -> createCircle(obj.paramA, obj.paramB.coerceIn(6, effectiveSegCap))
                PrimitiveType.CYLINDER -> createCylinder(obj.paramA, obj.paramA * 2f, obj.paramB.coerceIn(6, effectiveSegCap))
                PrimitiveType.CONE -> createCone(obj.paramA, obj.paramA * 2f, obj.paramB.coerceIn(6, effectiveSegCap))
                PrimitiveType.TORUS -> createTorus(obj.paramA, obj.paramA * 0.35f, obj.paramB.coerceIn(8, effectiveSegCap), (obj.paramB / 2).coerceIn(6, 16))
                PrimitiveType.CAPSULE -> createCapsule(obj.paramA, obj.paramA * 1.6f, obj.paramB.coerceIn(8, effectiveSegCap))
                PrimitiveType.SPHERE,
                PrimitiveType.PYRAMID,
                PrimitiveType.GRID,
                PrimitiveType.TUBE,
                PrimitiveType.CUSTOM_POLYGON -> ProceduralGeometryEngine.buildPrimitiveEditable(obj, effectiveSegCap).toMeshBuffers()
                null -> createEmptyGizmo()
            }
        }

        val hasOffset = abs(obj.vertexOffsetScale) > 0.001f && lodTier != LodTier.LOD2_LOW
        val hasTaper = abs(obj.taperFactor) > 0.001f && (obj.primitiveType != null || customMesh != null)
        var result = if (hasOffset || hasTaper) {
            val vOut = base.vertices.copyOf()
            var minY = Float.POSITIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            if (hasTaper) {
                for (i in 0 until base.vertexCount) {
                    val y = vOut[i * 3 + 1]
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
            val spanY = (maxY - minY).coerceAtLeast(0.001f)
            for (i in 0 until base.vertexCount) {
                val ix = i * 3
                if (hasOffset) {
                    vOut[ix] += base.normals[ix] * obj.vertexOffsetScale
                    vOut[ix + 1] += base.normals[ix + 1] * obj.vertexOffsetScale
                    vOut[ix + 2] += base.normals[ix + 2] * obj.vertexOffsetScale
                }
                if (hasTaper) {
                    val normY = ((vOut[ix + 1] - minY) / spanY) - 0.5f
                    val radialMul = (1f - obj.taperFactor * normY).coerceIn(0.15f, 3.0f)
                    vOut[ix] *= radialMul
                    vOut[ix + 2] *= radialMul
                }
            }
            base.copy(vertices = vOut)
        } else base

        for (i in obj.modifiers.indices) {
            val mod = obj.modifiers[i]
            if (!mod.enabled) continue
            result = applyModifierPreview(result, mod, obj, sceneLookup)
        }
        if (obj.shapeKeys.isNotEmpty() && lodTier != LodTier.LOD3_PROXY_BOX) {
            result = MorphTargetEngine.applyMorphTargets(result, obj)
        }
        val rb = obj.rigBinding
        if (rb != null) {
            val allObjs = RigRenderPoseRegistry.sceneObjectsSnapshot
            val armObj = sceneLookup?.invoke(rb.armatureObjectId)
                ?: allObjs.firstOrNull { it.id == rb.armatureObjectId }
            val solved = RigRenderPoseRegistry.solvedPosesByArmatureId[rb.armatureObjectId]
            if (armObj != null && solved != null) {
                result = DeformationEngine.applyDeformation(
                    baseBuffers = result,
                    meshObj = obj,
                    armatureObj = armObj,
                    allObjects = if (allObjs.isNotEmpty()) allObjs else listOf(obj, armObj),
                    solvedPose = solved,
                    showWeightHeatmap = RigRenderPoseRegistry.showWeightHeatmap,
                    activeWeightBoneId = RigRenderPoseRegistry.activeWeightBoneId
                )
            }
        }
        return result
    }

    private fun applyModifierPreview(
        src: MeshBuffers,
        mod: Modifier3D,
        owner: SceneObject3D,
        sceneLookup: ((String) -> SceneObject3D?)?
    ): MeshBuffers {
        if (mod.type == ModifierType.MIRROR || (mod.type == ModifierType.ARRAY && !mod.mode.equals("RADIAL", ignoreCase = true))) {
            // Fast path preserves split-face outward winding/normals cleanly
        } else {
            val editable = EditableMesh.fromMeshBuffers(src, doubleSided = owner.customMesh?.doubleSided == true)
            val applied = ModifierEngine.applySingleModifier(editable, mod, owner, sceneLookup)
            return applied.toMeshBuffers()
        }
        return when (mod.type) {
            ModifierType.MIRROR -> {
                val ax = if (mod.axis == "X") -1f else 1f
                val ay = if (mod.axis == "Y") -1f else 1f
                val az = if (mod.axis == "Z") -1f else 1f
                val offset = 0.75f
                val ox = if (mod.axis == "X") offset else 0f
                val oy = if (mod.axis == "Y") offset else 0f
                val oz = if (mod.axis == "Z") offset else 0f
                if (src.vertexCount * 2 > 16000) return src
                val v = FloatArray(src.vertices.size * 2)
                val n = FloatArray(src.normals.size * 2)
                System.arraycopy(src.vertices, 0, v, 0, src.vertices.size)
                System.arraycopy(src.normals, 0, n, 0, src.normals.size)
                for (i in 0 until src.vertexCount) {
                    val s = i * 3
                    val d = (src.vertexCount + i) * 3
                    v[d] = src.vertices[s] * ax + ox
                    v[d + 1] = src.vertices[s + 1] * ay + oy
                    v[d + 2] = src.vertices[s + 2] * az + oz
                    n[d] = src.normals[s] * ax
                    n[d + 1] = src.normals[s + 1] * ay
                    n[d + 2] = src.normals[s + 2] * az
                }
                val t = ShortArray(src.triangleIndices.size * 2)
                val w = ShortArray(src.wireIndices.size * 2)
                System.arraycopy(src.triangleIndices, 0, t, 0, src.triangleIndices.size)
                System.arraycopy(src.wireIndices, 0, w, 0, src.wireIndices.size)
                val vOff = src.vertexCount
                val tBase = src.triangleIndices.size
                var ti = 0
                while (ti + 2 < tBase) {
                    t[tBase + ti] = (src.triangleIndices[ti].toInt() + vOff).toShort()
                    t[tBase + ti + 1] = (src.triangleIndices[ti + 2].toInt() + vOff).toShort()
                    t[tBase + ti + 2] = (src.triangleIndices[ti + 1].toInt() + vOff).toShort()
                    ti += 3
                }
                for (i in src.wireIndices.indices) {
                    w[src.wireIndices.size + i] = (src.wireIndices[i].toInt() + vOff).toShort()
                }
                val colOut = src.vertexColors?.let { vc ->
                    FloatArray(vc.size * 2).also { out ->
                        System.arraycopy(vc, 0, out, 0, vc.size)
                        System.arraycopy(vc, 0, out, vc.size, vc.size)
                    }
                }
                src.copy(
                    vertices = v,
                    normals = n,
                    triangleIndices = t,
                    wireIndices = w,
                    vertexCount = src.vertexCount * 2,
                    edgeCount = src.edgeCount * 2,
                    faceCount = src.faceCount * 2,
                    triangleCount = src.triangleCount * 2,
                    vertexColors = colOut
                )
            }
            ModifierType.ARRAY -> {
                val count = mod.paramInt.coerceIn(1, 5)
                if (count <= 1 || src.vertexCount * count > 18000) return src
                val step = (mod.paramFloat.coerceAtLeast(0.4f)) * 2.2f
                val v = FloatArray(src.vertices.size * count)
                val n = FloatArray(src.normals.size * count)
                val t = ShortArray(src.triangleIndices.size * count)
                val w = ShortArray(src.wireIndices.size * count)
                val vc = src.vertexColors
                val colOut = vc?.let { FloatArray(it.size * count) }
                for (c in 0 until count) {
                    val dx = if (mod.axis == "X") c * step else 0f
                    val dy = if (mod.axis == "Y") c * step else 0f
                    val dz = if (mod.axis == "Z") c * step else 0f
                    val vOff = c * src.vertexCount
                    for (i in 0 until src.vertexCount) {
                        val s = i * 3
                        val d = (vOff + i) * 3
                        v[d] = src.vertices[s] + dx
                        v[d + 1] = src.vertices[s + 1] + dy
                        v[d + 2] = src.vertices[s + 2] + dz
                        n[d] = src.normals[s]
                        n[d + 1] = src.normals[s + 1]
                        n[d + 2] = src.normals[s + 2]
                        if (vc != null && colOut != null) {
                            colOut[d] = vc[s]
                            colOut[d + 1] = vc[s + 1]
                            colOut[d + 2] = vc[s + 2]
                        }
                    }
                    val tOff = c * src.triangleIndices.size
                    for (i in src.triangleIndices.indices) {
                        t[tOff + i] = (src.triangleIndices[i].toInt() + vOff).toShort()
                    }
                    val wOff = c * src.wireIndices.size
                    for (i in src.wireIndices.indices) {
                        w[wOff + i] = (src.wireIndices[i].toInt() + vOff).toShort()
                    }
                }
                src.copy(
                    vertices = v,
                    normals = n,
                    triangleIndices = t,
                    wireIndices = w,
                    vertexCount = src.vertexCount * count,
                    edgeCount = src.edgeCount * count,
                    faceCount = src.faceCount * count,
                    triangleCount = src.triangleCount * count,
                    vertexColors = colOut
                )
            }
            ModifierType.SOLIDIFY -> {
                val scale = 1f + mod.paramFloat.coerceIn(0.02f, 0.5f)
                val v = src.vertices.copyOf()
                for (i in v.indices) v[i] *= scale
                src.copy(vertices = v)
            }
            else -> src
        }
    }

    private fun createCube(size: Float, sub: Int): MeshBuffers {
        val half = size * 0.5f
        val n = sub.coerceIn(1, 6)
        val stride = n + 1
        val vertsPerFace = stride * stride
        val totalVerts = 6 * vertsPerFace
        val totalTris = 6 * n * n * 2
        val totalEdgesPerFace = 2 * n * n + 2 * n
        val totalWires = 6 * totalEdgesPerFace

        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(totalTris * 3)
        val wires = ShortArray(totalWires * 2)

        var vp = 0
        var tp = 0
        var wp = 0
        var vertBase = 0

        fun addFace(
            ox: Float, oy: Float, oz: Float,
            ux: Float, uy: Float, uz: Float,
            vx: Float, vy: Float, vz: Float,
            nx: Float, ny: Float, nz: Float
        ) {
            val baseIdx = vertBase
            for (iy in 0..n) {
                val fv = (iy.toFloat() / n) * size
                for (ix in 0..n) {
                    val fu = (ix.toFloat() / n) * size
                    verts[vp] = ox + ux * fu + vx * fv
                    verts[vp + 1] = oy + uy * fu + vy * fv
                    verts[vp + 2] = oz + uz * fu + vz * fv
                    norms[vp] = nx
                    norms[vp + 1] = ny
                    norms[vp + 2] = nz
                    vp += 3
                }
            }
            for (iy in 0 until n) {
                for (ix in 0 until n) {
                    val i0 = (baseIdx + iy * stride + ix).toShort()
                    val i1 = (baseIdx + iy * stride + ix + 1).toShort()
                    val i2 = (baseIdx + (iy + 1) * stride + ix).toShort()
                    val i3 = (baseIdx + (iy + 1) * stride + ix + 1).toShort()
                    tris[tp++] = i0; tris[tp++] = i1; tris[tp++] = i3
                    tris[tp++] = i0; tris[tp++] = i3; tris[tp++] = i2
                    wires[wp++] = i0; wires[wp++] = i1
                    wires[wp++] = i0; wires[wp++] = i2
                    if (ix == n - 1) { wires[wp++] = i1; wires[wp++] = i3 }
                    if (iy == n - 1) { wires[wp++] = i2; wires[wp++] = i3 }
                }
            }
            vertBase += vertsPerFace
        }

        // Front (+Z), Back (-Z), Right (+X), Left (-X), Top (+Y), Bottom (-Y)
        addFace(-half, -half, half, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        addFace(half, -half, -half, -1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, -1f)
        addFace(half, -half, half, 0f, 0f, -1f, 0f, 1f, 0f, 1f, 0f, 0f)
        addFace(-half, -half, -half, 0f, 0f, 1f, 0f, 1f, 0f, -1f, 0f, 0f)
        addFace(-half, half, half, 1f, 0f, 0f, 0f, 0f, -1f, 0f, 1f, 0f)
        addFace(-half, -half, -half, 1f, 0f, 0f, 0f, 0f, 1f, 0f, -1f, 0f)

        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = totalWires,
            faceCount = 6 * n * n,
            triangleCount = totalTris
        )
    }

    private fun createPlane(size: Float, sub: Int): MeshBuffers {
        val half = size * 0.5f
        val n = sub.coerceIn(1, 10)
        val stride = n + 1
        val totalVerts = stride * stride
        val totalTris = n * n * 2
        val totalWires = 2 * n * n + 2 * n

        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(totalTris * 3)
        val wires = ShortArray(totalWires * 2)

        var vp = 0
        for (iz in 0..n) {
            val zPos = -half + (iz.toFloat() / n) * size
            for (ix in 0..n) {
                val xPos = -half + (ix.toFloat() / n) * size
                verts[vp] = xPos; verts[vp + 1] = 0f; verts[vp + 2] = zPos
                norms[vp] = 0f; norms[vp + 1] = 1f; norms[vp + 2] = 0f
                vp += 3
            }
        }
        var tp = 0
        var wp = 0
        for (iz in 0 until n) {
            for (ix in 0 until n) {
                val i0 = (iz * stride + ix).toShort()
                val i1 = (iz * stride + ix + 1).toShort()
                val i2 = ((iz + 1) * stride + ix).toShort()
                val i3 = ((iz + 1) * stride + ix + 1).toShort()
                tris[tp++] = i0; tris[tp++] = i2; tris[tp++] = i3
                tris[tp++] = i0; tris[tp++] = i3; tris[tp++] = i1
                wires[wp++] = i0; wires[wp++] = i1
                wires[wp++] = i0; wires[wp++] = i2
                if (ix == n - 1) { wires[wp++] = i1; wires[wp++] = i3 }
                if (iz == n - 1) { wires[wp++] = i2; wires[wp++] = i3 }
            }
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = totalWires,
            faceCount = n * n,
            triangleCount = totalTris,
            nonManifoldCount = n * 4
        )
    }

    private fun createCircle(radius: Float, segs: Int): MeshBuffers {
        val s = segs.coerceIn(6, 48)
        val totalVerts = s + 1
        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(s * 3)
        val wires = ShortArray(s * 2)

        norms[1] = 1f
        val step = (2.0 * PI / s)
        for (i in 0 until s) {
            val a = (step * i).toFloat()
            val vBase = (i + 1) * 3
            verts[vBase] = radius * cos(a)
            verts[vBase + 2] = radius * sin(a)
            norms[vBase + 1] = 1f
        }
        var tp = 0
        var wp = 0
        for (i in 0 until s) {
            val next = (i + 1) % s
            tris[tp++] = 0
            tris[tp++] = (next + 1).toShort()
            tris[tp++] = (i + 1).toShort()
            wires[wp++] = (i + 1).toShort()
            wires[wp++] = (next + 1).toShort()
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = s,
            faceCount = 1,
            triangleCount = s,
            nonManifoldCount = s
        )
    }

    private fun createUvSphere(radius: Float, segs: Int, rings: Int): MeshBuffers {
        val stride = segs + 1
        val totalVerts = (rings + 1) * stride
        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val triCountExact = rings * segs * 2 - 2 * segs
        val tris = ShortArray(triCountExact.coerceAtLeast(0) * 3)
        val wireEdges = rings * segs * 2
        val wires = ShortArray(wireEdges * 2)

        var vp = 0
        for (r in 0..rings) {
            val phi = PI * r / rings
            val y = cos(phi).toFloat()
            val sinPhi = sin(phi).toFloat()
            for (s in 0..segs) {
                val theta = 2.0 * PI * s / segs
                val x = (sinPhi * cos(theta)).toFloat()
                val z = (sinPhi * sin(theta)).toFloat()
                verts[vp] = x * radius; verts[vp + 1] = y * radius; verts[vp + 2] = z * radius
                norms[vp] = x; norms[vp + 1] = y; norms[vp + 2] = z
                vp += 3
            }
        }
        var tp = 0
        var wp = 0
        for (r in 0 until rings) {
            for (s in 0 until segs) {
                val i0 = (r * stride + s).toShort()
                val i1 = (i0 + 1).toShort()
                val i2 = ((r + 1) * stride + s).toShort()
                val i3 = (i2 + 1).toShort()
                if (r > 0) {
                    tris[tp++] = i0; tris[tp++] = i1; tris[tp++] = i2
                }
                if (r < rings - 1) {
                    tris[tp++] = i1; tris[tp++] = i3; tris[tp++] = i2
                }
                wires[wp++] = i0; wires[wp++] = i1
                wires[wp++] = i0; wires[wp++] = i2
            }
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = wireEdges,
            faceCount = rings * segs,
            triangleCount = tris.size / 3
        )
    }

    private fun createIcosphere(radius: Float, subdivisions: Int): MeshBuffers {
        val t = (1f + sqrt(5f)) * 0.5f
        val verts = ArrayList<Vec3>(642)
        verts.addAll(
            listOf(
                Vec3(-1f, t, 0f), Vec3(1f, t, 0f), Vec3(-1f, -t, 0f), Vec3(1f, -t, 0f),
                Vec3(0f, -1f, t), Vec3(0f, 1f, t), Vec3(0f, -1f, -t), Vec3(0f, 1f, -t),
                Vec3(t, 0f, -1f), Vec3(t, 0f, 1f), Vec3(-t, 0f, -1f), Vec3(-t, 0f, 1f)
            ).map { it.normalized() }
        )

        var faces = ArrayList<IntArray>(20).apply {
            add(intArrayOf(0, 11, 5)); add(intArrayOf(0, 5, 1)); add(intArrayOf(0, 1, 7)); add(intArrayOf(0, 7, 10)); add(intArrayOf(0, 10, 11))
            add(intArrayOf(1, 5, 9)); add(intArrayOf(5, 11, 4)); add(intArrayOf(11, 10, 2)); add(intArrayOf(10, 7, 6)); add(intArrayOf(7, 1, 8))
            add(intArrayOf(3, 9, 4)); add(intArrayOf(3, 4, 2)); add(intArrayOf(3, 2, 6)); add(intArrayOf(3, 6, 8)); add(intArrayOf(3, 8, 9))
            add(intArrayOf(4, 9, 5)); add(intArrayOf(2, 4, 11)); add(intArrayOf(6, 2, 10)); add(intArrayOf(8, 6, 7)); add(intArrayOf(9, 8, 1))
        }

        val midCache = HashMap<Long, Int>(1024)
        repeat(subdivisions.coerceIn(0, 3)) {
            midCache.clear()
            fun midPoint(i1: Int, i2: Int): Int {
                val minIdx = min(i1, i2).toLong()
                val maxIdx = max(i1, i2).toLong()
                val key = (minIdx shl 32) or maxIdx
                midCache[key]?.let { return it }
                val m = ((verts[i1] + verts[i2]) * 0.5f).normalized()
                val idx = verts.size
                verts.add(m)
                midCache[key] = idx
                return idx
            }
            val nextFaces = ArrayList<IntArray>(faces.size * 4)
            for (fIdx in faces.indices) {
                val f = faces[fIdx]
                val a = f[0]; val b = f[1]; val c = f[2]
                val ab = midPoint(a, b)
                val bc = midPoint(b, c)
                val ca = midPoint(c, a)
                nextFaces.add(intArrayOf(a, ab, ca))
                nextFaces.add(intArrayOf(b, bc, ab))
                nextFaces.add(intArrayOf(c, ca, bc))
                nextFaces.add(intArrayOf(ab, bc, ca))
            }
            faces = nextFaces
        }

        val vArr = FloatArray(verts.size * 3)
        val nArr = FloatArray(verts.size * 3)
        for (i in verts.indices) {
            val n = verts[i]
            val ix = i * 3
            vArr[ix] = n.x * radius
            vArr[ix + 1] = n.y * radius
            vArr[ix + 2] = n.z * radius
            nArr[ix] = n.x
            nArr[ix + 1] = n.y
            nArr[ix + 2] = n.z
        }
        val tArr = ShortArray(faces.size * 3)
        val wArr = ShortArray(faces.size * 6)
        var tp = 0
        var wp = 0
        for (i in faces.indices) {
            val f = faces[i]
            val a = f[0].toShort()
            val b = f[1].toShort()
            val c = f[2].toShort()
            tArr[tp++] = a; tArr[tp++] = b; tArr[tp++] = c
            wArr[wp++] = a; wArr[wp++] = b
            wArr[wp++] = b; wArr[wp++] = c
            wArr[wp++] = c; wArr[wp++] = a
        }
        return MeshBuffers(
            vertices = vArr,
            normals = nArr,
            triangleIndices = tArr,
            wireIndices = wArr,
            vertexCount = verts.size,
            edgeCount = faces.size * 3 / 2,
            faceCount = faces.size,
            triangleCount = faces.size
        )
    }

    private fun createCylinder(radius: Float, height: Float, segs: Int): MeshBuffers {
        val halfH = height * 0.5f
        // Split top cap, bottom cap, and side walls so cap normals stay pure (0, ±1, 0) and side normals stay purely radial
        val totalVerts = 2 + segs * 4
        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(segs * 4 * 3)
        val wires = ShortArray(segs * 3 * 2)

        // Vertex 0: top center, Vertex 1: bottom center
        verts[1] = halfH; norms[1] = 1f
        verts[4] = -halfH; norms[4] = -1f

        val topCapStart = 2
        val botCapStart = 2 + segs
        val sideTopStart = 2 + segs * 2
        val sideBotStart = 2 + segs * 3

        for (i in 0 until segs) {
            val a = (2.0 * PI * i / segs).toFloat()
            val cx = cos(a)
            val cz = sin(a)
            val vx = cx * radius
            val vz = cz * radius

            val tc = (topCapStart + i) * 3
            verts[tc] = vx; verts[tc + 1] = halfH; verts[tc + 2] = vz
            norms[tc + 1] = 1f

            val bc = (botCapStart + i) * 3
            verts[bc] = vx; verts[bc + 1] = -halfH; verts[bc + 2] = vz
            norms[bc + 1] = -1f

            val st = (sideTopStart + i) * 3
            verts[st] = vx; verts[st + 1] = halfH; verts[st + 2] = vz
            norms[st] = cx; norms[st + 2] = cz

            val sb = (sideBotStart + i) * 3
            verts[sb] = vx; verts[sb + 1] = -halfH; verts[sb + 2] = vz
            norms[sb] = cx; norms[sb + 2] = cz
        }

        var tp = 0
        var wp = 0
        for (i in 0 until segs) {
            val next = (i + 1) % segs
            val tc0 = (topCapStart + i).toShort()
            val tc1 = (topCapStart + next).toShort()
            val bc0 = (botCapStart + i).toShort()
            val bc1 = (botCapStart + next).toShort()
            val st0 = (sideTopStart + i).toShort()
            val st1 = (sideTopStart + next).toShort()
            val sb0 = (sideBotStart + i).toShort()
            val sb1 = (sideBotStart + next).toShort()

            tris[tp++] = 0; tris[tp++] = tc1; tris[tp++] = tc0
            tris[tp++] = 1; tris[tp++] = bc0; tris[tp++] = bc1
            tris[tp++] = st0; tris[tp++] = st1; tris[tp++] = sb1
            tris[tp++] = st0; tris[tp++] = sb1; tris[tp++] = sb0

            wires[wp++] = st0; wires[wp++] = st1
            wires[wp++] = sb0; wires[wp++] = sb1
            wires[wp++] = st0; wires[wp++] = sb0
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = segs * 3,
            faceCount = segs + 2,
            triangleCount = segs * 4
        )
    }

    private fun createCone(radius: Float, height: Float, segs: Int): MeshBuffers {
        val halfH = height * 0.5f
        // Split bottom cap from side cone faces so bottom has crisp (0, -1, 0) normal and side faces have true slope normals
        val totalVerts = 1 + segs * 3
        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(segs * 2 * 3)
        val wires = ShortArray(segs * 2 * 2)

        // Vertex 0: bottom center
        verts[1] = -halfH; norms[1] = -1f

        val botCapStart = 1
        val sideTipStart = 1 + segs
        val sideRimStart = 1 + segs * 2

        val slopeLen = sqrt(height * height + radius * radius).coerceAtLeast(1e-5f)
        val ny = radius / slopeLen
        val nr = height / slopeLen

        for (i in 0 until segs) {
            val a = (2.0 * PI * i / segs).toFloat()
            val cx = cos(a)
            val cz = sin(a)

            val bc = (botCapStart + i) * 3
            verts[bc] = cx * radius; verts[bc + 1] = -halfH; verts[bc + 2] = cz * radius
            norms[bc + 1] = -1f

            val st = (sideTipStart + i) * 3
            verts[st] = 0f; verts[st + 1] = halfH; verts[st + 2] = 0f
            norms[st] = cx * nr; norms[st + 1] = ny; norms[st + 2] = cz * nr

            val sr = (sideRimStart + i) * 3
            verts[sr] = cx * radius; verts[sr + 1] = -halfH; verts[sr + 2] = cz * radius
            norms[sr] = cx * nr; norms[sr + 1] = ny; norms[sr + 2] = cz * nr
        }

        var tp = 0
        var wp = 0
        for (i in 0 until segs) {
            val next = (i + 1) % segs
            val bc0 = (botCapStart + i).toShort()
            val bc1 = (botCapStart + next).toShort()
            val tip0 = (sideTipStart + i).toShort()
            val sr0 = (sideRimStart + i).toShort()
            val sr1 = (sideRimStart + next).toShort()

            tris[tp++] = tip0; tris[tp++] = sr1; tris[tp++] = sr0
            tris[tp++] = 0; tris[tp++] = bc0; tris[tp++] = bc1

            wires[wp++] = sr0; wires[wp++] = sr1
            wires[wp++] = tip0; wires[wp++] = sr0
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = segs * 2,
            faceCount = segs + 1,
            triangleCount = segs * 2
        )
    }

    private fun createTorus(majorR: Float, minorR: Float, majorSegs: Int, minorSegs: Int): MeshBuffers {
        val stride = minorSegs + 1
        val totalVerts = (majorSegs + 1) * stride
        val totalTris = majorSegs * minorSegs * 2
        val totalWires = majorSegs * minorSegs * 2

        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(totalTris * 3)
        val wires = ShortArray(totalWires * 2)

        var vp = 0
        for (i in 0..majorSegs) {
            val u = 2.0 * PI * i / majorSegs
            val cu = cos(u).toFloat(); val su = sin(u).toFloat()
            for (j in 0..minorSegs) {
                val v = 2.0 * PI * j / minorSegs
                val cv = cos(v).toFloat(); val sv = sin(v).toFloat()
                val r = majorR + minorR * cv
                verts[vp] = r * cu; verts[vp + 1] = minorR * sv; verts[vp + 2] = r * su
                norms[vp] = cv * cu; norms[vp + 1] = sv; norms[vp + 2] = cv * su
                vp += 3
            }
        }
        var tp = 0
        var wp = 0
        for (i in 0 until majorSegs) {
            for (j in 0 until minorSegs) {
                val i0 = (i * stride + j).toShort()
                val i1 = (i0 + 1).toShort()
                val i2 = ((i + 1) * stride + j).toShort()
                val i3 = (i2 + 1).toShort()
                tris[tp++] = i0; tris[tp++] = i1; tris[tp++] = i3
                tris[tp++] = i0; tris[tp++] = i3; tris[tp++] = i2
                wires[wp++] = i0; wires[wp++] = i1
                wires[wp++] = i0; wires[wp++] = i2
            }
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = totalWires,
            faceCount = majorSegs * minorSegs,
            triangleCount = totalTris
        )
    }

    private fun createCapsule(radius: Float, bodyLength: Float, segs: Int): MeshBuffers {
        val rings = (segs / 2).coerceIn(4, 14)
        val halfLen = bodyLength * 0.5f
        val stride = segs + 1
        val totalVerts = (rings + 1) * stride
        val totalTris = rings * segs * 2
        val totalWires = rings * segs * 2

        val verts = FloatArray(totalVerts * 3)
        val norms = FloatArray(totalVerts * 3)
        val tris = ShortArray(totalTris * 3)
        val wires = ShortArray(totalWires * 2)

        var vp = 0
        for (r in 0..rings) {
            val phi = PI * r / rings
            val ny = cos(phi).toFloat()
            val sinPhi = sin(phi).toFloat()
            val yOff = if (r <= rings / 2) halfLen else -halfLen
            for (s in 0..segs) {
                val theta = 2.0 * PI * s / segs
                val nx = (sinPhi * cos(theta)).toFloat()
                val nz = (sinPhi * sin(theta)).toFloat()
                verts[vp] = nx * radius; verts[vp + 1] = ny * radius + yOff; verts[vp + 2] = nz * radius
                norms[vp] = nx; norms[vp + 1] = ny; norms[vp + 2] = nz
                vp += 3
            }
        }
        var tp = 0
        var wp = 0
        for (r in 0 until rings) {
            for (s in 0 until segs) {
                val i0 = (r * stride + s).toShort()
                val i1 = (i0 + 1).toShort()
                val i2 = ((r + 1) * stride + s).toShort()
                val i3 = (i2 + 1).toShort()
                tris[tp++] = i0; tris[tp++] = i1; tris[tp++] = i2
                tris[tp++] = i1; tris[tp++] = i3; tris[tp++] = i2
                wires[wp++] = i0; wires[wp++] = i1
                wires[wp++] = i0; wires[wp++] = i2
            }
        }
        return MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = totalVerts,
            edgeCount = totalWires,
            faceCount = rings * segs,
            triangleCount = totalTris
        )
    }

    private fun createEmptyGizmo(): MeshBuffers {
        val s = 0.45f
        val v = floatArrayOf(
            -s, 0f, 0f, s, 0f, 0f,
            0f, -s, 0f, 0f, s, 0f,
            0f, 0f, -s, 0f, 0f, s
        )
        val n = floatArrayOf(
            -1f, 0f, 0f, 1f, 0f, 0f,
            0f, -1f, 0f, 0f, 1f, 0f,
            0f, 0f, -1f, 0f, 0f, 1f
        )
        val w = shortArrayOf(0, 1, 2, 3, 4, 5)
        return MeshBuffers(v, n, ShortArray(0), w, 6, 3, 0, 0)
    }

    private fun createCustomProxyBox(cm: com.heaven.editor.studio.android.domain.model.CustomMeshData): MeshBuffers {
        var maxHalf = 0.5f
        var i = 0
        while (i + 2 < cm.vertices.size) {
            maxHalf = maxOf(maxHalf, abs(cm.vertices[i]), abs(cm.vertices[i + 1]), abs(cm.vertices[i + 2]))
            i += 3
        }
        return createCube(maxHalf * 2f, 1)
    }

    private fun fromCustomMeshData(
        cm: com.heaven.editor.studio.android.domain.model.CustomMeshData,
        lodTier: LodTier,
        extraSubdivisions: Int
    ): MeshBuffers {
        val verts = cm.vertices
        val vCount = verts.size / 3
        if (vCount <= 0) return createEmptyGizmo()

        val colors = cm.vertexColors?.takeIf { it.size == verts.size }
        if (cm.triangleIndices.size < 3) {
            val normsZero = if (cm.normals.size == verts.size) {
                cm.normals
            } else {
                FloatArray(verts.size) { idx -> if (idx % 3 == 1) 1f else 0f }
            }
            return MeshBuffers(
                vertices = verts,
                normals = normsZero,
                triangleIndices = ShortArray(0),
                wireIndices = cm.wireIndices,
                vertexCount = vCount,
                edgeCount = cm.wireIndices.size / 2,
                faceCount = 0,
                triangleCount = 0,
                vertexColors = colors
            )
        }

        val norms = if (cm.normals.size == verts.size) {
            cm.normals
        } else {
            val triInts = IntArray(cm.triangleIndices.size) { cm.triangleIndices[it].toInt() and 0xFFFF }
            OfflineReconstructionEngine.finalizeMeshNormalsAndWires(
                vertices = verts,
                triangleIndices = triInts,
                vertexColors = cm.vertexColors,
                meshId = cm.meshId,
                doubleSided = cm.doubleSided,
                sourceSummary = cm.sourceSummary,
                symmetryAxis = cm.symmetryAxis,
                symmetryScore = cm.symmetryScore
            ).normals
        }

        var tris = cm.triangleIndices
        var wires = cm.wireIndices
        if (lodTier == LodTier.LOD2_LOW && tris.size >= 2700) {
            val triCount = tris.size / 3
            val keep = (triCount + 1) / 2
            val thinTris = ShortArray(keep * 3)
            val thinWires = ShortArray(keep * 6)
            var tp = 0
            var wp = 0
            var t = 0
            while (t < triCount && tp + 2 < thinTris.size) {
                val a = tris[t * 3]
                val b = tris[t * 3 + 1]
                val c = tris[t * 3 + 2]
                thinTris[tp++] = a; thinTris[tp++] = b; thinTris[tp++] = c
                thinWires[wp++] = a; thinWires[wp++] = b
                thinWires[wp++] = b; thinWires[wp++] = c
                thinWires[wp++] = c; thinWires[wp++] = a
                t += 2
            }
            tris = thinTris
            wires = thinWires
        }

        var buffers = MeshBuffers(
            vertices = verts,
            normals = norms,
            triangleIndices = tris,
            wireIndices = wires,
            vertexCount = vCount,
            edgeCount = wires.size / 2,
            faceCount = tris.size / 3,
            triangleCount = tris.size / 3,
            vertexColors = colors
        )

        if (extraSubdivisions > 0 && lodTier == LodTier.LOD0_HIGH && vCount < 3500 && tris.size / 3 < 7000) {
            buffers = subdivideCustomOnce(buffers)
        }
        return buffers
    }

    private fun subdivideCustomOnce(src: MeshBuffers): MeshBuffers {
        val triCount = src.triangleIndices.size / 3
        if (triCount <= 0 || src.vertexCount + triCount * 3 > 14_000) return src

        val verts = ArrayList<Float>(src.vertices.size + triCount * 9)
        for (f in src.vertices) verts.add(f)
        val norms = ArrayList<Float>(src.normals.size + triCount * 9)
        for (f in src.normals) norms.add(f)
        val cols = src.vertexColors?.let { vc ->
            ArrayList<Float>(vc.size + triCount * 9).also { list -> for (f in vc) list.add(f) }
        }

        val edgeMidMap = HashMap<Long, Int>(triCount * 2)
        fun midpointIndex(a: Int, b: Int): Int {
            val lo = minOf(a, b)
            val hi = maxOf(a, b)
            val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
            edgeMidMap[key]?.let { return it }
            val idx = verts.size / 3
            val ai = a * 3; val bi = b * 3
            verts.add((verts[ai] + verts[bi]) * 0.5f)
            verts.add((verts[ai + 1] + verts[bi + 1]) * 0.5f)
            verts.add((verts[ai + 2] + verts[bi + 2]) * 0.5f)
            val nx = (norms[ai] + norms[bi]) * 0.5f
            val ny = (norms[ai + 1] + norms[bi + 1]) * 0.5f
            val nz = (norms[ai + 2] + norms[bi + 2]) * 0.5f
            val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            norms.add(nx / nl); norms.add(ny / nl); norms.add(nz / nl)
            if (cols != null) {
                cols.add((cols[ai] + cols[bi]) * 0.5f)
                cols.add((cols[ai + 1] + cols[bi + 1]) * 0.5f)
                cols.add((cols[ai + 2] + cols[bi + 2]) * 0.5f)
            }
            edgeMidMap[key] = idx
            return idx
        }

        val newTris = ShortArray(triCount * 4 * 3)
        val newWires = ShortArray(triCount * 4 * 6)
        var tp = 0
        var wp = 0
        for (t in 0 until triCount) {
            val a = src.triangleIndices[t * 3].toInt() and 0xFFFF
            val b = src.triangleIndices[t * 3 + 1].toInt() and 0xFFFF
            val c = src.triangleIndices[t * 3 + 2].toInt() and 0xFFFF
            val ab = midpointIndex(a, b)
            val bc = midpointIndex(b, c)
            val ca = midpointIndex(c, a)
            if (ab >= 32767 || bc >= 32767 || ca >= 32767) return src

            fun emitTri(p0: Int, p1: Int, p2: Int) {
                val s0 = p0.toShort(); val s1 = p1.toShort(); val s2 = p2.toShort()
                newTris[tp++] = s0; newTris[tp++] = s1; newTris[tp++] = s2
                newWires[wp++] = s0; newWires[wp++] = s1
                newWires[wp++] = s1; newWires[wp++] = s2
                newWires[wp++] = s2; newWires[wp++] = s0
            }
            emitTri(a, ab, ca)
            emitTri(ab, b, bc)
            emitTri(ca, bc, c)
            emitTri(ab, bc, ca)
        }

        return MeshBuffers(
            vertices = verts.toFloatArray(),
            normals = norms.toFloatArray(),
            triangleIndices = newTris,
            wireIndices = newWires,
            vertexCount = verts.size / 3,
            edgeCount = newWires.size / 2,
            faceCount = newTris.size / 3,
            triangleCount = newTris.size / 3,
            vertexColors = cols?.toFloatArray()
        )
    }
}
