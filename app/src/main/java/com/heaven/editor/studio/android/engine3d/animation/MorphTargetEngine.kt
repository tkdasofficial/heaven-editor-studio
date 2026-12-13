package com.heaven.editor.studio.android.engine3d.animation

import com.heaven.editor.studio.android.domain.model.PrimitiveType
import com.heaven.editor.studio.android.domain.model.SceneObject3D
import com.heaven.editor.studio.android.domain.model.ShapeKeySpec
import com.heaven.editor.studio.android.engine3d.MeshBuffers
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Non-destructive Morph Target / Shape Key engine.
 * Stores sparse vertex deltas relative to the object's basis mesh and blends active weights
 * without mutating UVs, triangle topology, or skinning vertex groups.
 */
object MorphTargetEngine {

    fun shapeKeySignatureSuffix(obj: SceneObject3D): String {
        if (obj.shapeKeys.isEmpty()) return ""
        val active = obj.shapeKeys.filter { !it.muted && abs(it.weight) > 1e-4f }
        if (active.isEmpty()) return "|sk:0"
        return buildString(active.size * 24) {
            append("|sk:")
            active.forEachIndexed { idx, sk ->
                if (idx > 0) append(',')
                append(sk.id).append('=').append((sk.weight * 1000f).toInt())
                    .append(':').append(sk.vertexIndices.size)
            }
        }
    }

    fun applyMorphTargets(baseBuffers: MeshBuffers, obj: SceneObject3D): MeshBuffers {
        val active = obj.shapeKeys.filter { !it.muted && abs(it.weight) > 1e-4f && it.vertexIndices.isNotEmpty() }
        if (active.isEmpty() || baseBuffers.vertexCount <= 0) return baseBuffers

        val verts = baseBuffers.vertices.copyOf()
        val norms = baseBuffers.normals.copyOf()
        val vCount = baseBuffers.vertexCount
        var touchedNormals = false

        for (sk in active) {
            val w = sk.weight.coerceIn(sk.minWeight, sk.maxWeight)
            val idxs = sk.vertexIndices
            val pDeltas = sk.positionDeltas
            val nDeltas = sk.normalDeltas
            val hasNrm = nDeltas.size >= idxs.size * 3
            if (hasNrm) touchedNormals = true

            for (k in idxs.indices) {
                val vi = idxs[k]
                if (vi !in 0 until vCount) continue
                val dOff = k * 3
                if (dOff + 2 >= pDeltas.size) break
                val vOff = vi * 3
                verts[vOff] += pDeltas[dOff] * w
                verts[vOff + 1] += pDeltas[dOff + 1] * w
                verts[vOff + 2] += pDeltas[dOff + 2] * w
                if (hasNrm) {
                    norms[vOff] += nDeltas[dOff] * w
                    norms[vOff + 1] += nDeltas[dOff + 1] * w
                    norms[vOff + 2] += nDeltas[dOff + 2] * w
                }
            }
        }

        if (touchedNormals) {
            for (v in 0 until vCount) {
                val o = v * 3
                val nx = norms[o]; val ny = norms[o + 1]; val nz = norms[o + 2]
                val len = sqrt(nx * nx + ny * ny + nz * nz)
                if (len > 1e-6f) {
                    norms[o] = nx / len; norms[o + 1] = ny / len; norms[o + 2] = nz / len
                }
            }
        }

        return baseBuffers.copy(vertices = verts, normals = norms)
    }

    /**
     * Records a shape key from vertex offsets compared to current rest/basis mesh, or creates a
     * sculptural facial/stylized preset deformation (e.g. JawOpen, Smile, Blink, Puff).
     */
    fun createShapeKeyFromPresetOrDelta(
        obj: SceneObject3D,
        name: String,
        presetKind: String = "CUSTOM_EXPAND",
        magnitude: Float = 0.2f,
        customVertexOffsets: Map<Int, FloatArray>? = null
    ): ShapeKeySpec {
        val baseMesh = obj.customMesh?.let {
            MeshBuffers(it.vertices, it.normals, it.triangleIndices, it.wireIndices, it.vertexCount, it.edgeCount, it.polygonFaceCount, it.triangleCount)
        } ?: PrimitiveMeshGenerator.generateForObject(obj.copy(shapeKeys = emptyList()), useCache = false)

        val vCount = baseMesh.vertexCount
        val idxList = ArrayList<Int>()
        val posList = ArrayList<Float>()
        val nrmList = ArrayList<Float>()

        if (customVertexOffsets != null && customVertexOffsets.isNotEmpty()) {
            customVertexOffsets.forEach { (vi, delta) ->
                if (vi in 0 until vCount && delta.size >= 3) {
                    idxList += vi
                    posList += delta[0]; posList += delta[1]; posList += delta[2]
                    nrmList += 0f; nrmList += 0f; nrmList += 0f
                }
            }
        } else {
            // Compute bounding box so normalized regions correspond predictably
            var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
            var maxZ = Float.NEGATIVE_INFINITY
            for (v in 0 until vCount) {
                val y = baseMesh.vertices[v * 3 + 1]
                val z = baseMesh.vertices[v * 3 + 2]
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (z > maxZ) maxZ = z
            }
            val ySpan = (maxY - minY).coerceAtLeast(1e-4f)
            val keyLower = name.lowercase()
            for (v in 0 until vCount) {
                val x = baseMesh.vertices[v * 3]
                val y = baseMesh.vertices[v * 3 + 1]
                val z = baseMesh.vertices[v * 3 + 2]
                val nx = baseMesh.normals[v * 3]
                val ny = baseMesh.normals[v * 3 + 1]
                val nz = baseMesh.normals[v * 3 + 2]
                val yNorm = (y - minY) / ySpan

                var dx = 0f; var dy = 0f; var dz = 0f
                when {
                    "jaw" in keyLower || "open" in keyLower || "aa" in keyLower -> {
                        if (yNorm < 0.45f && z >= maxZ * 0.1f) {
                            val w = (0.45f - yNorm) / 0.45f
                            dy = -magnitude * w
                            dz = -magnitude * 0.25f * w
                        }
                    }
                    "smile" in keyLower || "spread" in keyLower -> {
                        if (yNorm in 0.25f..0.6f && abs(x) > 0.05f && z >= 0f) {
                            dx = kotlin.math.sign(x) * magnitude * 0.45f
                            dy = magnitude * 0.55f
                        }
                    }
                    "blink" in keyLower || "eye" in keyLower -> {
                        if (yNorm in 0.52f..0.78f && z > 0f) {
                            val sideOk = when {
                                "_l" in keyLower || ".l" in keyLower -> x > 0f
                                "_r" in keyLower || ".r" in keyLower -> x < 0f
                                else -> true
                            }
                            if (sideOk) dy = -magnitude * 0.5f
                        }
                    }
                    "brow" in keyLower -> {
                        if (yNorm > 0.7f && z > 0f) dy = magnitude * 0.5f
                    }
                    "pucker" in keyLower || "kiss" in keyLower || "oo" in keyLower || "ou" in keyLower -> {
                        if (yNorm in 0.2f..0.55f && z > 0f) {
                            dx = -x * magnitude * 0.6f
                            dz = magnitude * 0.65f
                        }
                    }
                    presetKind == "SQUASH" -> {
                        dy = -(y - (minY + ySpan * 0.5f)) * magnitude
                        dx = x * magnitude * 0.5f
                        dz = z * magnitude * 0.5f
                    }
                    else -> {
                        // Outward radial inflate along normals
                        dx = nx * magnitude
                        dy = ny * magnitude
                        dz = nz * magnitude
                    }
                }
                if (abs(dx) > 1e-5f || abs(dy) > 1e-5f || abs(dz) > 1e-5f) {
                    idxList += v
                    posList += dx; posList += dy; posList += dz
                    nrmList += nx * 0.15f; nrmList += ny * 0.15f; nrmList += nz * 0.15f
                }
            }
            // Fallback for simple primitives like plane where all normals point +Y
            if (idxList.isEmpty() && vCount > 0) {
                for (v in 0 until vCount) {
                    idxList += v
                    posList += baseMesh.normals[v * 3] * magnitude
                    posList += baseMesh.normals[v * 3 + 1] * magnitude
                    posList += baseMesh.normals[v * 3 + 2] * magnitude
                    nrmList += 0f; nrmList += 0f; nrmList += 0f
                }
            }
        }

        return ShapeKeySpec(
            id = "sk_${UUID.randomUUID().toString().take(8)}",
            name = name.ifBlank { "ShapeKey_${obj.shapeKeys.size + 1}" },
            weight = 0f,
            vertexIndices = idxList.toIntArray(),
            positionDeltas = posList.toFloatArray(),
            normalDeltas = nrmList.toFloatArray(),
            category = if (name.lowercase().let { "jaw" in it || "smile" in it || "blink" in it || "brow" in it || "oo" in it }) "Face" else "Shape"
        )
    }

    /**
     * Generates a curated standard facial blendshape pack (JawOpen, Smile, Blink_L, Blink_R, BrowUp, MouthPucker)
     * so character meshes gain live non-destructive facial shape keys cleanly.
     */
    fun addStandardFacialBlendshapePack(obj: SceneObject3D): SceneObject3D {
        val existingNames = obj.shapeKeys.map { it.name.lowercase() }.toSet()
        val packSpecs = listOf(
            "JawOpen" to 0.18f,
            "MouthSmile" to 0.12f,
            "MouthPucker" to 0.14f,
            "Blink_L" to 0.10f,
            "Blink_R" to 0.10f,
            "BrowUp" to 0.11f
        )
        val added = packSpecs.mapNotNull { (name, mag) ->
            if (name.lowercase() in existingNames) null
            else createShapeKeyFromPresetOrDelta(obj, name, "FACIAL", mag)
        }
        return obj.copy(shapeKeys = obj.shapeKeys + added)
    }
}
