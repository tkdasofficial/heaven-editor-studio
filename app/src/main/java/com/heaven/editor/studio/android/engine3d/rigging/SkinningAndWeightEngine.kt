package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Math3D
import com.heaven.editor.studio.android.engine3d.MeshBuffers
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.Vec3
import kotlin.math.*

object WeightVisualizationEngine {

    fun computeHeatmapColors(
        binding: MeshRigBinding?,
        vertexCount: Int,
        activeBoneId: String?,
        showWeightHeatmap: Boolean
    ): FloatArray? {
        if (!showWeightHeatmap || binding == null || vertexCount <= 0) return null
        val out = FloatArray(vertexCount * 3)
        if (binding.rigidAttachedBoneId != null) {
            val match = activeBoneId == null || activeBoneId == binding.rigidAttachedBoneId
            val r = if (match) 0.94f else 0.14f
            val g = if (match) 0.22f else 0.20f
            val b = if (match) 0.20f else 0.36f
            for (v in 0 until vertexCount) {
                out[v * 3] = r; out[v * 3 + 1] = g; out[v * 3 + 2] = b
            }
            return out
        }

        if (activeBoneId != null) {
            val vg = binding.vertexGroups.firstOrNull { it.boneId == activeBoneId }
            val weights = vg?.weights ?: emptyMap()
            for (v in 0 until vertexCount) {
                val w = (weights[v] ?: 0f).coerceIn(0f, 1f)
                writeHeatmapRgb(out, v * 3, w)
            }
        } else {
            // Overall diagnostic coverage: unweighted = magenta, normalized = green, over/under-weighted = amber
            val totals = FloatArray(vertexCount)
            for (vg in binding.vertexGroups) {
                for ((vi, w) in vg.weights) {
                    if (vi in 0 until vertexCount) totals[vi] += w
                }
            }
            for (v in 0 until vertexCount) {
                val sum = totals[v]
                val idx = v * 3
                when {
                    sum <= 0.001f -> { // Unweighted!
                        out[idx] = 0.92f; out[idx + 1] = 0.18f; out[idx + 2] = 0.85f
                    }
                    abs(sum - 1f) > 0.08f -> { // Unnormalized
                        out[idx] = 0.98f; out[idx + 1] = 0.72f; out[idx + 2] = 0.15f
                    }
                    else -> { // Normalized OK
                        out[idx] = 0.14f; out[idx + 1] = 0.78f; out[idx + 2] = 0.45f
                    }
                }
            }
        }
        return out
    }

    private fun writeHeatmapRgb(out: FloatArray, base: Int, weight: Float) {
        val w = weight.coerceIn(0f, 1f)
        if (w <= 0.001f) {
            out[base] = 0.13f; out[base + 1] = 0.21f; out[base + 2] = 0.40f
            return
        }
        val (r, g, b) = when {
            w < 0.25f -> {
                val t = w / 0.25f
                Triple(lerp(0.10f, 0.04f, t), lerp(0.28f, 0.74f, t), lerp(0.75f, 0.92f, t))
            }
            w < 0.50f -> {
                val t = (w - 0.25f) / 0.25f
                Triple(lerp(0.04f, 0.18f, t), lerp(0.74f, 0.86f, t), lerp(0.92f, 0.36f, t))
            }
            w < 0.75f -> {
                val t = (w - 0.50f) / 0.25f
                Triple(lerp(0.18f, 0.98f, t), lerp(0.86f, 0.72f, t), lerp(0.36f, 0.10f, t))
            }
            else -> {
                val t = (w - 0.75f) / 0.25f
                Triple(lerp(0.98f, 0.95f, t), lerp(0.72f, 0.14f, t), lerp(0.10f, 0.14f, t))
            }
        }
        out[base] = r; out[base + 1] = g; out[base + 2] = b
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}

object SkinningAndWeightEngine {

    fun captureRestMeshBuffers(obj: SceneObject3D): MeshBuffers {
        // Generate base undeformed buffers (even if already bound, clear binding temporarily)
        val unbound = if (obj.rigBinding != null) obj.copy(rigBinding = null) else obj
        return PrimitiveMeshGenerator.generateForObject(unbound, maxSegmentsCap = 32, useCache = false)
    }

    fun bindAutomatic(
        meshObj: SceneObject3D,
        armatureObj: SceneObject3D,
        armature: ArmatureData,
        allObjects: List<SceneObject3D>,
        skinningMethod: SkinningMethod = if (armature.profile == SkeletonProfile.MECHANICAL) SkinningMethod.RIGID_ATTACHMENT else SkinningMethod.LINEAR_BLEND,
        smoothPasses: Int = 2,
        maxInfluences: Int = 4
    ): SceneObject3D {
        val restBufs = captureRestMeshBuffers(meshObj)
        val vCount = restBufs.vertexCount
        if (vCount <= 0 || armature.bones.isEmpty()) return meshObj

        val meshWorld = BoneHierarchySolver.objectWorldMatrix(meshObj, allObjects)
        val armWorld = BoneHierarchySolver.objectWorldMatrix(armatureObj, allObjects)
        val armInv = BoneHierarchySolver.invertMatrix4(armWorld)
        val meshToArm = Math3D.multiply(armInv, meshWorld)

        val deformBones = armature.bones.filter { it.isDeformBone || armature.profile == SkeletonProfile.MECHANICAL }
        if (deformBones.isEmpty()) return meshObj

        // Check if this sub-part should be rigidly attached (Vehicle mechanical part OR facial eye/teeth/brow in assembly)
        val rigidMatch = detectRigidPartBone(meshObj.name, armature, deformBones)
        if (skinningMethod == SkinningMethod.RIGID_ATTACHMENT || (rigidMatch != null && (armature.profile == SkeletonProfile.MECHANICAL || isRigidSubpartName(meshObj.name)))) {
            val chosenBone = rigidMatch ?: findClosestBoneByCentroid(restBufs.vertices, meshToArm, deformBones)
            val vg = VertexGroup3D(
                boneId = chosenBone.id,
                boneName = chosenBone.name,
                weights = (0 until vCount).associateWith { 1.0f }
            )
            val binding = MeshRigBinding(
                armatureObjectId = armatureObj.id,
                workflowMode = RigWorkflowMode.AUTOMATIC,
                skinningMethod = SkinningMethod.RIGID_ATTACHMENT,
                rigidAttachedBoneId = chosenBone.id,
                maxInfluencesPerVertex = maxInfluences,
                isBound = true,
                vertexGroups = listOf(vg),
                restVertices = restBufs.vertices.copyOf(),
                restNormals = restBufs.normals.copyOf()
            )
            return meshObj.copy(rigBinding = binding)
        }

        // Compute heat-geodesic envelope weights per vertex in armature space
        val armVerts = FloatArray(vCount * 3)
        for (v in 0 until vCount) {
            val p = BoneHierarchySolver.transformPoint(
                meshToArm,
                restBufs.vertices[v * 3],
                restBufs.vertices[v * 3 + 1],
                restBufs.vertices[v * 3 + 2]
            )
            armVerts[v * 3] = p.x; armVerts[v * 3 + 1] = p.y; armVerts[v * 3 + 2] = p.z
        }

        val perVertWeights = Array(vCount) { LinkedHashMap<String, Float>(4) }
        val partNameBiasBone = detectSoftPartBiasBone(meshObj.name, deformBones)

        for (v in 0 until vCount) {
            val vp = Vec3(armVerts[v * 3], armVerts[v * 3 + 1], armVerts[v * 3 + 2])
            val scores = ArrayList<Pair<String, Float>>(deformBones.size)
            for (b in deformBones) {
                val h = Vec3(b.headX, b.headY, b.headZ)
                val t = Vec3(b.tailX, b.tailY, b.tailZ)
                val dist = pointToSegmentDistance(vp, h, t)
                val env = b.envelopeRadius.coerceAtLeast(0.03f)
                val nameBoost = if (partNameBiasBone?.id == b.id) 2.4f else 1.0f
                // Sharp Gaussian-inverse falloff so local joints dominate cleanly
                val normalized = dist / env
                val rawScore = (b.weightMultiplier * nameBoost) / (0.008f + normalized * normalized * normalized * 1.4f + normalized * 0.25f)
                scores += b.id to rawScore
            }
            scores.sortByDescending { it.second }
            val top = scores.take(maxInfluences.coerceIn(1, 6))
            val total = top.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
            for ((bId, w) in top) {
                val nw = w / total
                if (nw >= 0.005f) perVertWeights[v][bId] = nw
            }
            if (perVertWeights[v].isEmpty() && scores.isNotEmpty()) {
                perVertWeights[v][scores.first().first] = 1.0f
            }
        }

        // Convert to vertex groups and run topological neighbor smoothing
        var groups = toVertexGroups(deformBones, perVertWeights)
        var binding = MeshRigBinding(
            armatureObjectId = armatureObj.id,
            workflowMode = RigWorkflowMode.AUTOMATIC,
            skinningMethod = skinningMethod,
            rigidAttachedBoneId = null,
            maxInfluencesPerVertex = maxInfluences,
            isBound = true,
            vertexGroups = groups,
            restVertices = restBufs.vertices.copyOf(),
            restNormals = restBufs.normals.copyOf()
        )
        if (smoothPasses > 0) {
            binding = smoothWeights(binding, restBufs.triangleIndices, vCount, iterations = smoothPasses, factor = 0.38f)
        }
        binding = limitAndNormalize(binding, vCount, maxInfluences, threshold = 0.002f)
        return meshObj.copy(rigBinding = binding)
    }

    fun bindManualEmpty(
        meshObj: SceneObject3D,
        armatureObj: SceneObject3D,
        armature: ArmatureData,
        skinningMethod: SkinningMethod = SkinningMethod.LINEAR_BLEND
    ): SceneObject3D {
        val restBufs = captureRestMeshBuffers(meshObj)
        val deformBones = armature.bones.filter { it.isDeformBone || armature.profile == SkeletonProfile.MECHANICAL }
        val groups = deformBones.map { b -> VertexGroup3D(boneId = b.id, boneName = b.name, weights = emptyMap()) }
        val binding = MeshRigBinding(
            armatureObjectId = armatureObj.id,
            workflowMode = RigWorkflowMode.MANUAL,
            skinningMethod = skinningMethod,
            rigidAttachedBoneId = null,
            maxInfluencesPerVertex = 4,
            isBound = true,
            vertexGroups = groups,
            restVertices = restBufs.vertices.copyOf(),
            restNormals = restBufs.normals.copyOf()
        )
        return meshObj.copy(rigBinding = binding)
    }

    fun paintBrushStroke(
        binding: MeshRigBinding,
        vertices: FloatArray,
        triangleIndices: ShortArray,
        meshWorldMatrix: FloatArray,
        brushCenterWorld: Vec3,
        brushRadius: Float,
        boneId: String,
        boneName: String,
        tool: WeightPaintTool,
        strength: Float,
        mirrorX: Boolean = false,
        armature: ArmatureData? = null
    ): MeshRigBinding {
        val vCount = vertices.size / 3
        if (vCount <= 0) return binding
        val ensured = ensureVertexGroup(binding, boneId, boneName)
        val targetGroup = ensured.vertexGroups.first { it.boneId == boneId }
        if (targetGroup.locked) return binding

        val rSq = (brushRadius * brushRadius).coerceAtLeast(1e-5f)
        val s = strength.coerceIn(0.02f, 1f)
        val newWeights = targetGroup.weights.toMutableMap()
        val neighbors = if (tool == WeightPaintTool.SMOOTH) buildVertexAdjacency(triangleIndices, vCount) else emptyArray()

        for (v in 0 until vCount) {
            val wp = BoneHierarchySolver.transformPoint(meshWorldMatrix, vertices[v * 3], vertices[v * 3 + 1], vertices[v * 3 + 2])
            val dSq = (wp.x - brushCenterWorld.x) * (wp.x - brushCenterWorld.x) +
                (wp.y - brushCenterWorld.y) * (wp.y - brushCenterWorld.y) +
                (wp.z - brushCenterWorld.z) * (wp.z - brushCenterWorld.z)
            if (dSq > rSq) continue
            val dist = sqrt(dSq)
            val falloff = (1f - (dist / brushRadius)).coerceIn(0f, 1f)
            val cur = newWeights[v] ?: 0f
            val updated = when (tool) {
                WeightPaintTool.ADD -> (cur + s * falloff).coerceIn(0f, 1f)
                WeightPaintTool.SUBTRACT -> (cur - s * falloff).coerceIn(0f, 1f)
                WeightPaintTool.REPLACE -> lerp(cur, s, falloff)
                WeightPaintTool.SMOOTH -> {
                    val adj = neighbors[v]
                    if (adj.isEmpty()) cur else {
                        val avg = adj.sumOf { (targetGroup.weights[it] ?: 0f).toDouble() }.toFloat() / adj.size
                        lerp(cur, avg, s * falloff)
                    }
                }
                WeightPaintTool.GRADIENT -> ((1f - dist / brushRadius) * s).coerceIn(0f, 1f)
            }
            if (updated <= binding.weightThreshold) newWeights.remove(v) else newWeights[v] = updated
        }

        var nextBinding = ensured.copy(
            workflowMode = if (ensured.workflowMode == RigWorkflowMode.AUTOMATIC) RigWorkflowMode.HYBRID else ensured.workflowMode,
            rigidAttachedBoneId = null,
            skinningMethod = if (ensured.skinningMethod == SkinningMethod.RIGID_ATTACHMENT) SkinningMethod.LINEAR_BLEND else ensured.skinningMethod,
            vertexGroups = ensured.vertexGroups.map { if (it.boneId == boneId) it.copy(weights = newWeights) else it }
        )

        if (mirrorX && armature != null) {
            val mirrorBoneId = armature.bones.firstOrNull { it.id == boneId }?.mirrorBoneId
            if (mirrorBoneId != null) {
                val mirrorBone = armature.bones.firstOrNull { it.id == mirrorBoneId }
                if (mirrorBone != null) {
                    val mirroredCenter = Vec3(-brushCenterWorld.x, brushCenterWorld.y, brushCenterWorld.z)
                    nextBinding = paintBrushStroke(
                        binding = nextBinding,
                        vertices = vertices,
                        triangleIndices = triangleIndices,
                        meshWorldMatrix = meshWorldMatrix,
                        brushCenterWorld = mirroredCenter,
                        brushRadius = brushRadius,
                        boneId = mirrorBone.id,
                        boneName = mirrorBone.name,
                        tool = tool,
                        strength = strength,
                        mirrorX = false,
                        armature = null
                    )
                }
            }
        }
        return normalizeAllWeights(nextBinding, vCount)
    }

    fun assignVertexWeight(
        binding: MeshRigBinding,
        boneId: String,
        boneName: String,
        vertexIndices: Set<Int>,
        weight: Float,
        vertexCount: Int,
        normalizeAfter: Boolean = true
    ): MeshRigBinding {
        val ensured = ensureVertexGroup(binding, boneId, boneName)
        val grp = ensured.vertexGroups.first { it.boneId == boneId }
        if (grp.locked) return binding
        val nextMap = grp.weights.toMutableMap()
        val clamped = weight.coerceIn(0f, 1f)
        for (vi in vertexIndices) {
            if (vi in 0 until vertexCount) {
                if (clamped <= binding.weightThreshold) nextMap.remove(vi) else nextMap[vi] = clamped
            }
        }
        val updated = ensured.copy(
            rigidAttachedBoneId = null,
            skinningMethod = if (ensured.skinningMethod == SkinningMethod.RIGID_ATTACHMENT) SkinningMethod.LINEAR_BLEND else ensured.skinningMethod,
            vertexGroups = ensured.vertexGroups.map { if (it.boneId == boneId) it.copy(weights = nextMap) else it }
        )
        return if (normalizeAfter) normalizeAllWeights(updated, vertexCount) else updated
    }

    fun smoothWeights(
        binding: MeshRigBinding,
        triangleIndices: ShortArray,
        vertexCount: Int,
        iterations: Int = 2,
        factor: Float = 0.45f,
        targetBoneId: String? = null
    ): MeshRigBinding {
        if (vertexCount <= 0 || triangleIndices.isEmpty()) return binding
        val adj = buildVertexAdjacency(triangleIndices, vertexCount)
        var currentGroups = binding.vertexGroups
        val alpha = factor.coerceIn(0.05f, 0.9f)

        repeat(iterations.coerceIn(1, 8)) {
            currentGroups = currentGroups.map { grp ->
                if (grp.locked || (targetBoneId != null && grp.boneId != targetBoneId)) return@map grp
                val next = LinkedHashMap<Int, Float>(grp.weights.size + 32)
                for (v in 0 until vertexCount) {
                    val w0 = grp.weights[v] ?: 0f
                    val nb = adj[v]
                    if (nb.isEmpty()) {
                        if (w0 > binding.weightThreshold) next[v] = w0
                        continue
                    }
                    var sum = 0f
                    for (nIdx in nb) sum += grp.weights[nIdx] ?: 0f
                    val avg = sum / nb.size
                    val w = lerp(w0, avg, alpha)
                    if (w > binding.weightThreshold) next[v] = w
                }
                grp.copy(weights = next)
            }
        }
        return normalizeAllWeights(binding.copy(vertexGroups = currentGroups), vertexCount)
    }

    fun normalizeAllWeights(binding: MeshRigBinding, vertexCount: Int): MeshRigBinding {
        if (binding.vertexGroups.isEmpty() || vertexCount <= 0) return binding
        val lockedSums = FloatArray(vertexCount)
        val unlockedSums = FloatArray(vertexCount)

        for (vg in binding.vertexGroups) {
            for ((vi, w) in vg.weights) {
                if (vi in 0 until vertexCount && w > 0f) {
                    if (vg.locked) lockedSums[vi] += w else unlockedSums[vi] += w
                }
            }
        }

        val normalizedGroups = binding.vertexGroups.map { vg ->
            if (vg.locked) return@map vg
            val out = LinkedHashMap<Int, Float>(vg.weights.size)
            for ((vi, w) in vg.weights) {
                if (vi !in 0 until vertexCount || w <= binding.weightThreshold) continue
                val available = (1.0f - lockedSums[vi]).coerceAtLeast(0f)
                val uSum = unlockedSums[vi]
                val nw = if (uSum > 1e-6f) (w / uSum) * available else w
                if (nw > binding.weightThreshold) out[vi] = nw.coerceIn(0f, 1f)
            }
            vg.copy(weights = out)
        }
        return binding.copy(vertexGroups = normalizedGroups)
    }

    fun cleanWeights(binding: MeshRigBinding, threshold: Float): MeshRigBinding {
        val t = threshold.coerceIn(0.0001f, 0.25f)
        val cleaned = binding.vertexGroups.map { vg ->
            if (vg.locked) vg else vg.copy(weights = vg.weights.filterValues { it >= t })
        }
        return binding.copy(weightThreshold = t, vertexGroups = cleaned)
    }

    fun limitAndNormalize(binding: MeshRigBinding, vertexCount: Int, maxInfluences: Int = binding.maxInfluencesPerVertex, threshold: Float = binding.weightThreshold): MeshRigBinding {
        val cap = maxInfluences.coerceIn(1, 8)
        val groupCount = binding.vertexGroups.size
        if (groupCount == 0) return binding

        val perVert = Array(vertexCount) { ArrayList<Pair<Int, Float>>(4) }
        for (gi in 0 until groupCount) {
            for ((vi, w) in binding.vertexGroups[gi].weights) {
                if (vi in 0 until vertexCount && w >= threshold) {
                    perVert[vi] += gi to w
                }
            }
        }

        val maps = Array(groupCount) { LinkedHashMap<Int, Float>() }
        for (v in 0 until vertexCount) {
            val list = perVert[v]
            if (list.isEmpty()) continue
            list.sortByDescending { it.second }
            val kept = if (list.size > cap) list.subList(0, cap) else list
            val sum = kept.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-6f)
            for ((gi, w) in kept) {
                maps[gi][v] = (w / sum).coerceIn(0f, 1f)
            }
        }

        return binding.copy(
            maxInfluencesPerVertex = cap,
            weightThreshold = threshold,
            vertexGroups = binding.vertexGroups.mapIndexed { idx, vg -> vg.copy(weights = maps[idx]) }
        )
    }

    fun mirrorWeightsX(binding: MeshRigBinding, restVertices: FloatArray, armature: ArmatureData): MeshRigBinding {
        val vCount = restVertices.size / 3
        if (vCount <= 0) return binding
        val byBoneId = armature.bones.associateBy { it.id }

        // Build X-mirror vertex map
        val mirrorVert = IntArray(vCount) { it }
        for (v in 0 until vCount) {
            val vx = restVertices[v * 3]
            val vy = restVertices[v * 3 + 1]
            val vz = restVertices[v * 3 + 2]
            if (vx <= 1e-4f) continue
            var bestIdx = v
            var bestDistSq = Float.POSITIVE_INFINITY
            val tx = -vx
            for (u in 0 until vCount) {
                val dx = restVertices[u * 3] - tx
                val dy = restVertices[u * 3 + 1] - vy
                val dz = restVertices[u * 3 + 2] - vz
                val dSq = dx * dx + dy * dy + dz * dz
                if (dSq < bestDistSq) {
                    bestDistSq = dSq
                    bestIdx = u
                }
            }
            mirrorVert[v] = bestIdx
            mirrorVert[bestIdx] = v
        }

        val byBoneNameLower = armature.bones.associateBy { it.name.lowercase() }
        val updatedMap = binding.vertexGroups.associate { it.boneId to it.weights.toMutableMap() }.toMutableMap()
        for (vg in binding.vertexGroups) {
            val bone = byBoneId[vg.boneId] ?: continue
            val mId = bone.mirrorBoneId?.takeIf { it in byBoneId }
                ?: ManualSkeletonEditor.swapSideName(bone.name)
                    .takeIf { it != bone.name }
                    ?.let { swapped -> byBoneNameLower[swapped.lowercase()]?.id }
                ?: continue
            if (vg.weights.isEmpty()) continue
            val targetMap = updatedMap.getOrPut(mId) { LinkedHashMap() }
            for ((v, w) in vg.weights) {
                if (v in 0 until vCount) {
                    val mv = mirrorVert[v]
                    targetMap[mv] = w
                }
            }
        }

        val groups = updatedMap.entries.map { (bId, wMap) ->
            val existing = binding.vertexGroups.firstOrNull { it.boneId == bId }
            val bName = existing?.boneName ?: byBoneId[bId]?.name ?: bId
            VertexGroup3D(boneId = bId, boneName = bName, locked = existing?.locked ?: false, weights = wMap)
        }
        return normalizeAllWeights(binding.copy(vertexGroups = groups), vCount)
    }

    fun transferWeightsFromMesh(
        sourceObj: SceneObject3D,
        targetObj: SceneObject3D,
        allObjects: List<SceneObject3D>
    ): SceneObject3D {
        val srcBinding = sourceObj.rigBinding ?: return targetObj
        val srcVerts = srcBinding.restVertices ?: captureRestMeshBuffers(sourceObj).vertices
        val tgtBufs = captureRestMeshBuffers(targetObj)
        val srcVCount = srcVerts.size / 3
        val tgtVCount = tgtBufs.vertexCount
        if (srcVCount <= 0 || tgtVCount <= 0) return targetObj

        val srcWorld = BoneHierarchySolver.objectWorldMatrix(sourceObj, allObjects)
        val tgtWorld = BoneHierarchySolver.objectWorldMatrix(targetObj, allObjects)

        val srcWorldPts = Array(srcVCount) { v ->
            BoneHierarchySolver.transformPoint(srcWorld, srcVerts[v * 3], srcVerts[v * 3 + 1], srcVerts[v * 3 + 2])
        }

        val closestSrc = IntArray(tgtVCount)
        for (v in 0 until tgtVCount) {
            val tp = BoneHierarchySolver.transformPoint(tgtWorld, tgtBufs.vertices[v * 3], tgtBufs.vertices[v * 3 + 1], tgtBufs.vertices[v * 3 + 2])
            var best = 0
            var bestD = Float.POSITIVE_INFINITY
            for (s in 0 until srcVCount) {
                val sp = srcWorldPts[s]
                val d = (sp.x - tp.x) * (sp.x - tp.x) + (sp.y - tp.y) * (sp.y - tp.y) + (sp.z - tp.z) * (sp.z - tp.z)
                if (d < bestD) { bestD = d; best = s }
            }
            closestSrc[v] = best
        }

        val transferredGroups = srcBinding.vertexGroups.map { srcGrp ->
            val outW = LinkedHashMap<Int, Float>()
            for (tv in 0 until tgtVCount) {
                val w = srcGrp.weights[closestSrc[tv]]
                if (w != null && w > srcBinding.weightThreshold) outW[tv] = w
            }
            srcGrp.copy(weights = outW)
        }

        return targetObj.copy(
            rigBinding = srcBinding.copy(
                rigidAttachedBoneId = srcBinding.rigidAttachedBoneId,
                vertexGroups = transferredGroups,
                restVertices = tgtBufs.vertices.copyOf(),
                restNormals = tgtBufs.normals.copyOf()
            )
        )
    }

    private fun ensureVertexGroup(binding: MeshRigBinding, boneId: String, boneName: String): MeshRigBinding {
        if (binding.vertexGroups.any { it.boneId == boneId }) return binding
        return binding.copy(vertexGroups = binding.vertexGroups + VertexGroup3D(boneId, boneName))
    }

    private fun toVertexGroups(bones: List<Bone3D>, perVert: Array<LinkedHashMap<String, Float>>): List<VertexGroup3D> {
        val groupMaps = bones.associate { it.id to LinkedHashMap<Int, Float>() }
        for (v in perVert.indices) {
            for ((bId, w) in perVert[v]) {
                groupMaps[bId]?.put(v, w)
            }
        }
        return bones.mapNotNull { b ->
            val w = groupMaps[b.id]
            if (w == null || w.isEmpty()) null else VertexGroup3D(boneId = b.id, boneName = b.name, weights = w)
        }
    }

    private fun buildVertexAdjacency(triangleIndices: ShortArray, vertexCount: Int): Array<IntArray> {
        val sets = Array(vertexCount) { HashSet<Int>(6) }
        var i = 0
        while (i + 2 < triangleIndices.size) {
            val a = triangleIndices[i].toInt() and 0xFFFF
            val b = triangleIndices[i + 1].toInt() and 0xFFFF
            val c = triangleIndices[i + 2].toInt() and 0xFFFF
            if (a < vertexCount && b < vertexCount && c < vertexCount) {
                sets[a].add(b); sets[a].add(c)
                sets[b].add(a); sets[b].add(c)
                sets[c].add(a); sets[c].add(b)
            }
            i += 3
        }
        return Array(vertexCount) { v -> sets[v].toIntArray() }
    }

    private fun isRigidSubpartName(name: String): Boolean {
        val l = name.lowercase()
        return "eye" in l || "teeth" in l || "jaw" in l || "wheel" in l || "tire" in l ||
            "rim" in l || "brake" in l || "door" in l || "spoiler" in l || "steering" in l || "mirror" in l
    }

    private fun detectRigidPartBone(partName: String, armature: ArmatureData, deformBones: List<Bone3D>): Bone3D? {
        val l = partName.lowercase()
        fun find(vararg tokens: String): Bone3D? =
            armature.bones.firstOrNull { b -> tokens.all { it in b.name.lowercase() } }

        return when {
            "wheel" in l || "tire" in l || "rim" in l || "brake" in l -> when {
                "fl" in l -> find("wheel", "fl") ?: find("fl")
                "fr" in l -> find("wheel", "fr") ?: find("fr")
                "rl" in l -> find("wheel", "rl") ?: find("rl")
                "rr" in l -> find("wheel", "rr") ?: find("rr")
                else -> find("chassis")
            }
            "steering" in l -> find("steering")
            "spoiler" in l || "wing" in l -> find("spoiler") ?: find("chassis")
            "door" in l -> if ("_l" in l || ".l" in l) find("door", "l") else find("door", "r")
            "eye" in l -> if ("_l" in l || ".l" in l) find("eye", "l") else find("eye", "r")
            "teeth" in l -> find("jaw") ?: find("head")
            armature.profile == SkeletonProfile.MECHANICAL -> find("chassis") ?: deformBones.firstOrNull()
            else -> null
        }
    }

    private fun detectSoftPartBiasBone(partName: String, deformBones: List<Bone3D>): Bone3D? {
        val l = partName.lowercase()
        val isL = l.endsWith("_l") || l.endsWith(".l") || "_l_" in l || "left" in l
        val isR = l.endsWith("_r") || l.endsWith(".r") || "_r_" in l || "right" in l
        fun bySide(token: String): Bone3D? = deformBones.firstOrNull {
            val bn = it.name.lowercase()
            token in bn && ((!isL && !isR) || (isL && ("_l" in bn || ".l" in bn || "left" in bn)) || (isR && ("_r" in bn || ".r" in bn || "right" in bn)))
        }
        return when {
            "pelvis" in l || "hips" in l -> bySide("pelvis") ?: bySide("hips")
            "torso" in l || "chest" in l -> bySide("chest") ?: bySide("spine")
            "neck" in l -> bySide("neck")
            "head" in l || "hair" in l || "nose" in l || "brow" in l -> bySide("head")
            "upper_arm" in l || "upperarm" in l -> bySide("upper_arm") ?: bySide("upperarm")
            "forearm" in l || "lowerarm" in l -> bySide("forearm") ?: bySide("lowerarm")
            "hand" in l -> bySide("hand")
            "thumb" in l -> bySide("thumb")
            "index" in l -> bySide("index")
            "middle" in l -> bySide("middle")
            "ring" in l -> bySide("ring")
            "pinky" in l -> bySide("pinky")
            "thigh" in l || "upperleg" in l -> bySide("thigh") ?: bySide("upperleg")
            "shin" in l || "lowerleg" in l -> bySide("shin") ?: bySide("lowerleg")
            "foot" in l -> bySide("foot")
            else -> null
        }
    }

    private fun findClosestBoneByCentroid(vertices: FloatArray, meshToArm: FloatArray, bones: List<Bone3D>): Bone3D {
        val count = (vertices.size / 3).coerceAtLeast(1)
        var cx = 0f; var cy = 0f; var cz = 0f
        for (i in 0 until count) {
            cx += vertices[i * 3]; cy += vertices[i * 3 + 1]; cz += vertices[i * 3 + 2]
        }
        val centroid = BoneHierarchySolver.transformPoint(meshToArm, cx / count, cy / count, cz / count)
        return bones.minByOrNull { b ->
            pointToSegmentDistance(centroid, Vec3(b.headX, b.headY, b.headZ), Vec3(b.tailX, b.tailY, b.tailZ))
        } ?: bones.first()
    }

    fun pointToSegmentDistance(p: Vec3, a: Vec3, b: Vec3): Float {
        val ab = b - a
        val lenSq = ab.dot(ab)
        if (lenSq < 1e-8f) return (p - a).length()
        val t = ((p - a).dot(ab) / lenSq).coerceIn(0f, 1f)
        val proj = a + ab * t
        return (p - proj).length()
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}
