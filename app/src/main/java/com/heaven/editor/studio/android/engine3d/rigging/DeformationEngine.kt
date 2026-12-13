package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.MeshBuffers
import kotlin.math.sqrt

object RigRenderPoseRegistry {
    @Volatile
    var sceneObjectsSnapshot: List<SceneObject3D> = emptyList()
        private set

    @Volatile
    var solvedPosesByArmatureId: Map<String, SolvedArmaturePose> = emptyMap()
        private set

    @Volatile
    var poseHashesByArmatureId: Map<String, Int> = emptyMap()
        private set

    @Volatile
    var showWeightHeatmap: Boolean = false
        private set

    @Volatile
    var activeWeightBoneId: String? = null
        private set

    private var lastArmatureEntries: List<Pair<SceneObject3D, ArmatureData>> = emptyList()

    fun syncScene(
        objects: List<SceneObject3D>,
        showWeightHeatmap: Boolean = this.showWeightHeatmap,
        activeWeightBoneId: String? = this.activeWeightBoneId
    ) {
        if (objects === sceneObjectsSnapshot &&
            showWeightHeatmap == this.showWeightHeatmap &&
            activeWeightBoneId == this.activeWeightBoneId
        ) {
            return
        }

        var armCount = 0
        for (i in objects.indices) {
            val o = objects[i]
            if (o.kind == ObjectKind3D.ARMATURE && o.armatureData != null) {
                armCount++
            }
        }
        if (armCount == 0) {
            if (solvedPosesByArmatureId.isNotEmpty()) {
                solvedPosesByArmatureId = emptyMap()
                poseHashesByArmatureId = emptyMap()
                lastArmatureEntries = emptyList()
            }
            sceneObjectsSnapshot = objects
            this.showWeightHeatmap = showWeightHeatmap
            this.activeWeightBoneId = activeWeightBoneId
            return
        }

        // Fast check: if exact same armature objects/data/transforms exist, skip re-solving & re-hashing
        if (armCount == lastArmatureEntries.size && solvedPosesByArmatureId.size == armCount) {
            var idx = 0
            var allSame = true
            for (i in objects.indices) {
                val o = objects[i]
                val data = o.armatureData
                if (o.kind == ObjectKind3D.ARMATURE && data != null) {
                    val prev = lastArmatureEntries[idx++]
                    if (prev.first.id != o.id || prev.second !== data || prev.first.transform != o.transform) {
                        allSame = false
                        break
                    }
                }
            }
            if (allSame) {
                sceneObjectsSnapshot = objects
                this.showWeightHeatmap = showWeightHeatmap
                this.activeWeightBoneId = activeWeightBoneId
                return
            }
        }

        val armatures = ArrayList<Pair<SceneObject3D, ArmatureData>>(armCount)
        val armMap = HashMap<String, ArmatureData>(armCount)
        for (i in objects.indices) {
            val o = objects[i]
            val data = o.armatureData
            if (o.kind == ObjectKind3D.ARMATURE && data != null) {
                armatures.add(o to data)
                armMap[o.id] = data
            }
        }

        val solved = LinkedHashMap<String, SolvedArmaturePose>(armCount)
        val hashes = LinkedHashMap<String, Int>(armCount)
        for (i in armatures.indices) {
            val armObj = armatures[i].first
            val data = armatures[i].second
            solved[armObj.id] = BoneHierarchySolver.solveArmature(data, armMap, useRestPoseOnly = false)
            var h = armObj.transform.hashCode()
            val bones = data.bones
            for (bi in bones.indices) {
                val b = bones[bi]
                h = 31 * h + b.headX.toBits() + b.headY.toBits() + b.headZ.toBits()
                h = 31 * h + b.tailX.toBits() + b.tailY.toBits() + b.tailZ.toBits()
                h = 31 * h + b.poseLocX.toBits() + b.poseLocY.toBits() + b.poseLocZ.toBits()
                h = 31 * h + b.poseRotX.toBits() + b.poseRotY.toBits() + b.poseRotZ.toBits()
                h = 31 * h + b.poseScaleX.toBits() + b.poseScaleY.toBits() + b.poseScaleZ.toBits()
                h = 31 * h + b.ikFkBlend.toBits() + b.useIk.hashCode()
            }
            hashes[armObj.id] = h
        }
        lastArmatureEntries = armatures
        sceneObjectsSnapshot = objects
        solvedPosesByArmatureId = solved
        poseHashesByArmatureId = hashes
        this.showWeightHeatmap = showWeightHeatmap
        this.activeWeightBoneId = activeWeightBoneId
    }

    fun signatureSuffixForObject(obj: SceneObject3D): String {
        val rb = obj.rigBinding ?: return ""
        val armHash = poseHashesByArmatureId[rb.armatureObjectId] ?: 0
        val meshWorldHash = obj.transform.hashCode()
        val heatTag = if (showWeightHeatmap) "hm:${activeWeightBoneId ?: "diag"}" else "nohm"
        return "|rig:${rb.armatureObjectId}:$armHash:$meshWorldHash:${rb.skinningMethod.name}:${rb.isBound}:$heatTag:${rb.vertexGroups.sumOf { it.weights.size }}"
    }
}

object DeformationEngine {

    /**
     * Applies live LBS, Dual-Quaternion, or Rigid-Attachment deformation onto MeshBuffers without mutating rest geometry.
     * Supports different world transforms between meshObj and armatureObj (critical for multi-part character & vehicle assemblies).
     */
    fun applyDeformation(
        baseBuffers: MeshBuffers,
        meshObj: SceneObject3D,
        armatureObj: SceneObject3D,
        allObjects: List<SceneObject3D>,
        solvedPose: SolvedArmaturePose,
        showWeightHeatmap: Boolean = false,
        activeWeightBoneId: String? = null
    ): MeshBuffers {
        val binding = meshObj.rigBinding ?: return baseBuffers
        val armData = armatureObj.armatureData ?: return baseBuffers
        val vCount = baseBuffers.vertexCount
        if (vCount <= 0) return baseBuffers

        val hasActiveMorphs = meshObj.shapeKeys.any { !it.muted && kotlin.math.abs(it.weight) > 1e-4f && it.vertexIndices.isNotEmpty() }
        val restVerts = if (hasActiveMorphs) baseBuffers.vertices else (binding.restVertices?.takeIf { it.size == baseBuffers.vertices.size } ?: baseBuffers.vertices)
        val restNorms = if (hasActiveMorphs) baseBuffers.normals else (binding.restNormals?.takeIf { it.size == baseBuffers.normals.size } ?: baseBuffers.normals)
        val heatmap = WeightVisualizationEngine.computeHeatmapColors(
            binding = binding,
            vertexCount = vCount,
            activeBoneId = activeWeightBoneId,
            showWeightHeatmap = showWeightHeatmap
        )

        if (!binding.isBound || armData.bones.isEmpty()) {
            return if (heatmap != null) baseBuffers.copy(vertexColors = heatmap) else baseBuffers
        }

        // Convert bone skin matrices from Armature-local space into Mesh-local space:
        // deltaMesh = inv(meshWorld) * armWorld * skinArm * inv(armWorld) * meshWorld
        val meshWorld = BoneHierarchySolver.objectWorldMatrix(meshObj, allObjects)
        val meshInv = BoneHierarchySolver.invertMatrix4(meshWorld)
        val armWorld = BoneHierarchySolver.objectWorldMatrix(armatureObj, allObjects)
        val armInv = BoneHierarchySolver.invertMatrix4(armWorld)
        val meshToArm = Math3D.multiply(armInv, meshWorld)
        val armToMesh = Math3D.multiply(meshInv, armWorld)

        val deformMats = HashMap<String, FloatArray>(solvedPose.skinMatrices.size)
        val deformDqs = if (binding.skinningMethod == SkinningMethod.DUAL_QUATERNION) {
            HashMap<String, DualQuat>(solvedPose.skinMatrices.size)
        } else null

        var anyMoved = false
        for ((boneId, sm) in solvedPose.skinMatrices) {
            val dm = Math3D.multiply(armToMesh, Math3D.multiply(sm, meshToArm))
            deformMats[boneId] = dm
            deformDqs?.put(boneId, DualQuat.fromMatrix4(dm))
            if (!anyMoved && !isApproxIdentity(sm)) {
                anyMoved = true
            }
        }

        // Fast path when armature is in exact rest pose!
        if (!anyMoved) {
            return if (heatmap != null) baseBuffers.copy(vertexColors = heatmap) else baseBuffers
        }

        val outVerts = FloatArray(vCount * 3)
        val outNorms = FloatArray(vCount * 3)

        // Rigid-Attachment path (fast single matrix transform)
        val rigidBoneId = binding.rigidAttachedBoneId
        if (binding.skinningMethod == SkinningMethod.RIGID_ATTACHMENT || rigidBoneId != null) {
            val dm = deformMats[rigidBoneId] ?: deformMats.values.firstOrNull() ?: Math3D.identity()
            for (v in 0 until vCount) {
                val idx = v * 3
                val vx = restVerts[idx]; val vy = restVerts[idx + 1]; val vz = restVerts[idx + 2]
                outVerts[idx] = dm[0] * vx + dm[4] * vy + dm[8] * vz + dm[12]
                outVerts[idx + 1] = dm[1] * vx + dm[5] * vy + dm[9] * vz + dm[13]
                outVerts[idx + 2] = dm[2] * vx + dm[6] * vy + dm[10] * vz + dm[14]

                val nx = restNorms[idx]; val ny = restNorms[idx + 1]; val nz = restNorms[idx + 2]
                val rx = dm[0] * nx + dm[4] * ny + dm[8] * nz
                val ry = dm[1] * nx + dm[5] * ny + dm[9] * nz
                val rz = dm[2] * nx + dm[6] * ny + dm[10] * nz
                val nLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6f)
                outNorms[idx] = rx / nLen; outNorms[idx + 1] = ry / nLen; outNorms[idx + 2] = rz / nLen
            }
            return baseBuffers.copy(
                vertices = outVerts,
                normals = outNorms,
                vertexColors = heatmap ?: baseBuffers.vertexColors
            )
        }

        // Flatten vertex influences into flat arrays for zero-allocation hot loop
        val maxInf = binding.maxInfluencesPerVertex.coerceIn(1, 8)
        val activeGroups = binding.vertexGroups.filter { it.weights.isNotEmpty() && deformMats.containsKey(it.boneId) }
        if (activeGroups.isEmpty()) {
            return if (heatmap != null) baseBuffers.copy(vertexColors = heatmap) else baseBuffers
        }

        val infMats = Array(vCount * maxInf) { Math3D.identity() }
        val infDqs = if (deformDqs != null) Array(vCount * maxInf) { DualQuat.IDENTITY } else null
        val infWeights = FloatArray(vCount * maxInf)
        val infCounts = IntArray(vCount)

        for (vg in activeGroups) {
            val mat = deformMats[vg.boneId] ?: continue
            val dq = deformDqs?.get(vg.boneId)
            for ((vi, w) in vg.weights) {
                if (vi !in 0 until vCount || w <= 1e-5f) continue
                val c = infCounts[vi]
                if (c < maxInf) {
                    val slot = vi * maxInf + c
                    infMats[slot] = mat
                    if (infDqs != null && dq != null) infDqs[slot] = dq
                    infWeights[slot] = w
                    infCounts[vi] = c + 1
                }
            }
        }

        val useDqs = deformDqs != null && infDqs != null
        for (v in 0 until vCount) {
            val idx = v * 3
            val vx = restVerts[idx]; val vy = restVerts[idx + 1]; val vz = restVerts[idx + 2]
            val nx = restNorms[idx]; val ny = restNorms[idx + 1]; val nz = restNorms[idx + 2]
            val count = infCounts[v]
            if (count == 0) {
                outVerts[idx] = vx; outVerts[idx + 1] = vy; outVerts[idx + 2] = vz
                outNorms[idx] = nx; outNorms[idx + 1] = ny; outNorms[idx + 2] = nz
                continue
            }

            if (useDqs) {
                val baseSlot = v * maxInf
                val refDq = infDqs!![baseSlot]
                var acc = refDq * infWeights[baseSlot]
                var wSum = infWeights[baseSlot]
                for (k in 1 until count) {
                    val slot = baseSlot + k
                    val w = infWeights[slot]
                    wSum += w
                    val dq = infDqs[slot]
                    val aligned = if (refDq.dotReal(dq) < 0f) dq * -1f else dq
                    acc += aligned * w
                }
                val blendMat = if (wSum > 1e-5f) (acc * (1f / wSum)).toMatrix4() else Math3D.identity()
                outVerts[idx] = blendMat[0] * vx + blendMat[4] * vy + blendMat[8] * vz + blendMat[12]
                outVerts[idx + 1] = blendMat[1] * vx + blendMat[5] * vy + blendMat[9] * vz + blendMat[13]
                outVerts[idx + 2] = blendMat[2] * vx + blendMat[6] * vy + blendMat[10] * vz + blendMat[14]

                val rx = blendMat[0] * nx + blendMat[4] * ny + blendMat[8] * nz
                val ry = blendMat[1] * nx + blendMat[5] * ny + blendMat[9] * nz
                val rz = blendMat[2] * nx + blendMat[6] * ny + blendMat[10] * nz
                val nLen = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(1e-6f)
                outNorms[idx] = rx / nLen; outNorms[idx + 1] = ry / nLen; outNorms[idx + 2] = rz / nLen
            } else {
                var sx = 0f; var sy = 0f; var sz = 0f
                var snx = 0f; var sny = 0f; var snz = 0f
                var wSum = 0f
                val baseSlot = v * maxInf
                for (k in 0 until count) {
                    val slot = baseSlot + k
                    val w = infWeights[slot]
                    val m = infMats[slot]
                    wSum += w
                    sx += (m[0] * vx + m[4] * vy + m[8] * vz + m[12]) * w
                    sy += (m[1] * vx + m[5] * vy + m[9] * vz + m[13]) * w
                    sz += (m[2] * vx + m[6] * vy + m[10] * vz + m[14]) * w
                    snx += (m[0] * nx + m[4] * ny + m[8] * nz) * w
                    sny += (m[1] * nx + m[5] * ny + m[9] * nz) * w
                    snz += (m[2] * nx + m[6] * ny + m[10] * nz) * w
                }
                if (wSum > 1e-5f && kotlin.math.abs(wSum - 1f) > 1e-3f) {
                    val inv = 1f / wSum
                    sx *= inv; sy *= inv; sz *= inv
                }
                outVerts[idx] = sx; outVerts[idx + 1] = sy; outVerts[idx + 2] = sz
                val nLen = sqrt(snx * snx + sny * sny + snz * snz).coerceAtLeast(1e-6f)
                outNorms[idx] = snx / nLen; outNorms[idx + 1] = sny / nLen; outNorms[idx + 2] = snz / nLen
            }
        }

        return baseBuffers.copy(
            vertices = outVerts,
            normals = outNorms,
            vertexColors = heatmap ?: baseBuffers.vertexColors
        )
    }

    private fun isApproxIdentity(m: FloatArray): Boolean {
        val eps = 1e-4f
        return kotlin.math.abs(m[0] - 1f) < eps &&
            kotlin.math.abs(m[5] - 1f) < eps &&
            kotlin.math.abs(m[10] - 1f) < eps &&
            kotlin.math.abs(m[12]) < eps &&
            kotlin.math.abs(m[13]) < eps &&
            kotlin.math.abs(m[14]) < eps &&
            kotlin.math.abs(m[1]) < eps &&
            kotlin.math.abs(m[4]) < eps &&
            kotlin.math.abs(m[8]) < eps
    }
}
