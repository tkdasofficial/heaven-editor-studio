package com.heaven.editor.studio.android.engine3d.rigging

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

object RigValidationEngine {

    const val FIX_BREAK_CYCLES = "fix_break_cycles"
    const val FIX_ZERO_LENGTH_BONES = "fix_zero_length_bones"
    const val FIX_MISSING_PARENTS = "fix_missing_parents"
    const val FIX_BROKEN_IK = "fix_broken_ik"
    const val FIX_NORMALIZE_AND_LIMIT = "fix_normalize_and_limit"
    const val FIX_UNWEIGHTED_VERTICES = "fix_unweighted_vertices"
    const val FIX_AUTO_ALL = "fix_all"

    fun validateRig(
        armatureObj: SceneObject3D,
        allObjects: List<SceneObject3D>
    ): RigValidationReport {
        val arm = armatureObj.armatureData ?: return RigValidationReport(
            issues = listOf(RigValidationIssue(RigIssueSeverity.ERROR, "NO_ARMATURE", "Object has no armature data")),
            isRigReady = false
        )
        val passed = mutableListOf<String>()
        val issues = mutableListOf<RigValidationIssue>()
        val byId = arm.bones.associateBy { it.id }

        if (arm.bones.isEmpty()) {
            issues += RigValidationIssue(RigIssueSeverity.ERROR, "EMPTY_SKELETON", "Armature contains 0 bones", suggestedFix = "Add bones or run Auto Generate Skeleton")
            return RigValidationReport(passedChecks = passed, issues = issues, isRigReady = false)
        }

        // 1. Cycle check
        val cycleIds = BoneHierarchySolver.hasHierarchyCycle(arm.bones)
        if (cycleIds.isNotEmpty()) {
            issues += RigValidationIssue(
                severity = RigIssueSeverity.ERROR,
                code = "BONE_CYCLE",
                message = "Circular parent cycle detected across ${cycleIds.size} bone(s)",
                affectedBoneIds = cycleIds,
                suggestedFix = "Break cycle by clearing parent on cyclic bone",
                autoFixActionId = FIX_BREAK_CYCLES
            )
        } else {
            passed += "Acyclic bone hierarchy (${arm.bones.size} bones)"
        }

        // 2. Zero-length bones
        val zeroBones = arm.bones.filter { BoneHierarchySolver.boneLength(it) < 0.008f }
        if (zeroBones.isNotEmpty()) {
            issues += RigValidationIssue(
                severity = RigIssueSeverity.ERROR,
                code = "ZERO_LENGTH_BONE",
                message = "${zeroBones.size} bone(s) have near-zero length",
                affectedBoneIds = zeroBones.map { it.id },
                suggestedFix = "Extend tail coordinates away from bone head",
                autoFixActionId = FIX_ZERO_LENGTH_BONES
            )
        } else {
            passed += "Valid bone lengths"
        }

        // 3. Missing parent IDs
        val missingParents = arm.bones.filter { it.parentId != null && it.parentId !in byId }
        if (missingParents.isNotEmpty()) {
            issues += RigValidationIssue(
                severity = RigIssueSeverity.WARNING,
                code = "MISSING_PARENT",
                message = "${missingParents.size} bone(s) reference a missing parent",
                affectedBoneIds = missingParents.map { it.id },
                suggestedFix = "Clear invalid parentId links",
                autoFixActionId = FIX_MISSING_PARENTS
            )
        }

        // 4. IK chain & Constraint validation
        val brokenIk = mutableListOf<String>()
        for (b in arm.bones) {
            if (b.useIk && (b.ikTargetBoneId == null || b.ikTargetBoneId !in byId)) {
                brokenIk += b.id
            }
            for (c in b.constraints) {
                if (c.enabled && c.type in listOf(
                        BoneConstraintType.COPY_LOCATION,
                        BoneConstraintType.COPY_ROTATION,
                        BoneConstraintType.COPY_TRANSFORM,
                        BoneConstraintType.AIM,
                        BoneConstraintType.PARENT,
                        BoneConstraintType.IK
                    ) && c.targetBoneId != null && c.targetBoneId !in byId && c.targetArmatureId.isNullOrBlank()
                ) {
                    brokenIk += b.id
                }
            }
        }
        if (brokenIk.isNotEmpty()) {
            issues += RigValidationIssue(
                severity = RigIssueSeverity.WARNING,
                code = "BROKEN_IK_OR_CONSTRAINT",
                message = "${brokenIk.distinct().size} bone(s) have broken IK target or constraint references",
                affectedBoneIds = brokenIk.distinct(),
                suggestedFix = "Disable or clear unresolved IK/constraint targets",
                autoFixActionId = FIX_BROKEN_IK
            )
        } else {
            passed += "IK chains and constraints valid"
        }

        // 5. Bound mesh weight diagnostics
        val boundMeshes = allObjects.filter { it.rigBinding?.armatureObjectId == armatureObj.id && it.rigBinding.isBound }
        var totalVerts = 0
        var weightedVerts = 0
        var unweightedVerts = 0
        var unnormalizedVerts = 0
        var overLimitVerts = 0
        var maxEdgeStretch = 1.0f

        if (boundMeshes.isEmpty()) {
            issues += RigValidationIssue(
                severity = RigIssueSeverity.WARNING,
                code = "NO_BOUND_MESHES",
                message = "No meshes are currently bound to ${armatureObj.name}",
                suggestedFix = "Use Automatic Skinning or Manual Weight Assignment to bind mesh"
            )
        } else {
            val solved = BoneHierarchySolver.solveArmature(arm, useRestPoseOnly = false)
            for (mesh in boundMeshes) {
                val rb = mesh.rigBinding ?: continue
                val restBufs = SkinningAndWeightEngine.captureRestMeshBuffers(mesh)
                val vCount = restBufs.vertexCount
                totalVerts += vCount
                if (rb.rigidAttachedBoneId != null) {
                    if (rb.rigidAttachedBoneId in byId) {
                        weightedVerts += vCount
                    } else {
                        unweightedVerts += vCount
                    }
                    continue
                }
                val sums = FloatArray(vCount)
                val counts = IntArray(vCount)
                for (vg in rb.vertexGroups) {
                    if (vg.boneId !in byId) continue
                    for ((vi, w) in vg.weights) {
                        if (vi in 0 until vCount && w > 1e-4f) {
                            sums[vi] += w
                            counts[vi]++
                        }
                    }
                }
                for (v in 0 until vCount) {
                    when {
                        sums[v] <= 0.001f -> unweightedVerts++
                        else -> {
                            weightedVerts++
                            if (abs(sums[v] - 1f) > 0.03f) unnormalizedVerts++
                        }
                    }
                    if (counts[v] > rb.maxInfluencesPerVertex) overLimitVerts++
                }
                // Check live pose stretch ratio across sample edges
                val deformed = DeformationEngine.applyDeformation(restBufs, mesh, armatureObj, allObjects, solved)
                val tCount = deformed.triangleIndices.size
                val step = max(3, (tCount / 300) * 3)
                var ti = 0
                while (ti + 2 < tCount) {
                    val a = deformed.triangleIndices[ti].toInt() and 0xFFFF
                    val b = deformed.triangleIndices[ti + 1].toInt() and 0xFFFF
                    if (a < vCount && b < vCount) {
                        val rLen = dist(restBufs.vertices, a, b)
                        val dLen = dist(deformed.vertices, a, b)
                        if (rLen > 1e-4f) {
                            maxEdgeStretch = max(maxEdgeStretch, dLen / rLen)
                        }
                    }
                    ti += step
                }
            }

            if (unweightedVerts > 0) {
                issues += RigValidationIssue(
                    severity = RigIssueSeverity.WARNING,
                    code = "UNWEIGHTED_VERTICES",
                    message = "$unweightedVerts vertex(es) across bound meshes have zero skin weight",
                    affectedVertexCount = unweightedVerts,
                    suggestedFix = "Auto-assign nearest deform bone weights to unweighted vertices",
                    autoFixActionId = FIX_UNWEIGHTED_VERTICES
                )
            } else {
                passed += "100% vertex skin coverage"
            }

            if (unnormalizedVerts > 0 || overLimitVerts > 0) {
                issues += RigValidationIssue(
                    severity = RigIssueSeverity.WARNING,
                    code = "UNNORMALIZED_OR_OVER_LIMIT",
                    message = "$unnormalizedVerts unnormalized / $overLimitVerts over-limit vertex weights",
                    affectedVertexCount = unnormalizedVerts + overLimitVerts,
                    suggestedFix = "Normalize weights and prune to max influence limit",
                    autoFixActionId = FIX_NORMALIZE_AND_LIMIT
                )
            } else {
                passed += "Vertex weights normalized within influence limit"
            }

            if (maxEdgeStretch > 3.2f) {
                issues += RigValidationIssue(
                    severity = RigIssueSeverity.WARNING,
                    code = "EXCESSIVE_STRETCH",
                    message = "Current pose shows ${String.format(Locale.US, "%.1f", maxEdgeStretch)}x triangle edge stretch — check bone weights or enable DQS",
                    suggestedFix = "Switch to Dual Quaternion skinning or smooth weights around joint crease"
                )
            } else {
                passed += "Deformation stretch healthy (max ${String.format(Locale.US, "%.2f", maxEdgeStretch)}x)"
            }
        }

        val coverage = if (totalVerts > 0) (weightedVerts.toFloat() / totalVerts) * 100f else 0f
        val hasErrors = issues.any { it.severity == RigIssueSeverity.ERROR }
        val ready = !hasErrors && boundMeshes.isNotEmpty() && unweightedVerts == 0 && unnormalizedVerts == 0
        return RigValidationReport(
            passedChecks = passed,
            issues = issues,
            isRigReady = ready,
            weightCoveragePercent = coverage,
            unweightedVertexCount = unweightedVerts,
            overLimitVertexCount = overLimitVerts,
            unnormalizedVertexCount = unnormalizedVerts
        )
    }

    fun applyAutoFix(
        actionId: String,
        armatureObj: SceneObject3D,
        allObjects: List<SceneObject3D>
    ): List<SceneObject3D> {
        var arm = armatureObj.armatureData ?: return allObjects
        var updatedObjects = allObjects.toMutableList()
        val doAll = actionId == FIX_AUTO_ALL

        if (doAll || actionId == FIX_BREAK_CYCLES) {
            val cycleIds = BoneHierarchySolver.hasHierarchyCycle(arm.bones)
            if (cycleIds.isNotEmpty()) {
                val breakId = cycleIds.first()
                arm = arm.copy(bones = arm.bones.map { if (it.id == breakId) it.copy(parentId = null, connectedToParent = false) else it })
            }
        }

        if (doAll || actionId == FIX_ZERO_LENGTH_BONES) {
            arm = arm.copy(bones = arm.bones.map { b ->
                if (BoneHierarchySolver.boneLength(b) < 0.008f) b.copy(tailY = b.headY + 0.2f) else b
            })
        }

        if (doAll || actionId == FIX_MISSING_PARENTS) {
            val ids = arm.bones.map { it.id }.toSet()
            arm = arm.copy(bones = arm.bones.map { b ->
                if (b.parentId != null && b.parentId !in ids) b.copy(parentId = null, connectedToParent = false) else b
            })
        }

        if (doAll || actionId == FIX_BROKEN_IK) {
            val ids = arm.bones.map { it.id }.toSet()
            arm = arm.copy(bones = arm.bones.map { b ->
                val validIk = b.ikTargetBoneId != null && b.ikTargetBoneId in ids
                b.copy(
                    useIk = if (!validIk) false else b.useIk,
                    ikTargetBoneId = if (validIk) b.ikTargetBoneId else null,
                    ikPoleBoneId = b.ikPoleBoneId?.takeIf { it in ids },
                    constraints = b.constraints.filter { c ->
                        c.targetBoneId == null || c.targetBoneId in ids || !c.targetArmatureId.isNullOrBlank()
                    }
                )
            })
        }

        // Write updated armature
        updatedObjects = updatedObjects.map { if (it.id == armatureObj.id) it.copy(armatureData = arm) else it }.toMutableList()

        // Mesh weight fixes
        val deformBones = arm.bones.filter { it.isDeformBone || arm.profile == SkeletonProfile.MECHANICAL }
        for (idx in updatedObjects.indices) {
            val obj = updatedObjects[idx]
            val rb = obj.rigBinding ?: continue
            if (rb.armatureObjectId != armatureObj.id) continue
            val rest = SkinningAndWeightEngine.captureRestMeshBuffers(obj)
            val vCount = rest.vertexCount
            var nextRb = rb

            if ((doAll || actionId == FIX_UNWEIGHTED_VERTICES) && deformBones.isNotEmpty() && rb.rigidAttachedBoneId == null) {
                val sums = FloatArray(vCount)
                for (vg in nextRb.vertexGroups) {
                    for ((vi, w) in vg.weights) if (vi in 0 until vCount) sums[vi] += w
                }
                val meshWorld = BoneHierarchySolver.objectWorldMatrix(obj, updatedObjects)
                val armWorld = BoneHierarchySolver.objectWorldMatrix(armatureObj, updatedObjects)
                val meshToArm = com.heaven.editor.studio.android.engine3d.Math3D.multiply(BoneHierarchySolver.invertMatrix4(armWorld), meshWorld)
                val groupMaps = nextRb.vertexGroups.associate { it.boneId to it.weights.toMutableMap() }.toMutableMap()

                for (v in 0 until vCount) {
                    if (sums[v] <= 0.001f) {
                        val p = BoneHierarchySolver.transformPoint(meshToArm, rest.vertices[v * 3], rest.vertices[v * 3 + 1], rest.vertices[v * 3 + 2])
                        val nearest = deformBones.minByOrNull { b ->
                            SkinningAndWeightEngine.pointToSegmentDistance(p, Vec3(b.headX, b.headY, b.headZ), Vec3(b.tailX, b.tailY, b.tailZ))
                        } ?: deformBones.first()
                        groupMaps.getOrPut(nearest.id) { LinkedHashMap() }[v] = 1.0f
                    }
                }
                nextRb = nextRb.copy(vertexGroups = groupMaps.entries.map { (bId, map) ->
                    val name = deformBones.firstOrNull { it.id == bId }?.name ?: bId
                    VertexGroup3D(bId, name, weights = map)
                })
            }

            if ((doAll || actionId == FIX_NORMALIZE_AND_LIMIT || actionId == FIX_UNWEIGHTED_VERTICES) && rb.rigidAttachedBoneId == null) {
                nextRb = SkinningAndWeightEngine.limitAndNormalize(nextRb, vCount, nextRb.maxInfluencesPerVertex, nextRb.weightThreshold)
            }

            updatedObjects[idx] = obj.copy(rigBinding = nextRb)
        }
        return updatedObjects
    }

    private fun dist(verts: FloatArray, a: Int, b: Int): Float {
        val dx = verts[a * 3] - verts[b * 3]
        val dy = verts[a * 3 + 1] - verts[b * 3 + 1]
        val dz = verts[a * 3 + 2] - verts[b * 3 + 2]
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
}

object PoseTestPresets {

    fun applyPosePreset(armature: ArmatureData, preset: PoseTestPreset): ArmatureData {
        val reset = ManualSkeletonEditor.resetAllPoseTransforms(armature)
        if (preset == PoseTestPreset.REST_POSE) {
            return reset.copy(isPoseTesting = false)
        }
        val bones = reset.bones.map { b ->
            val n = b.name.lowercase()
            when (preset) {
                PoseTestPreset.REST_POSE -> b
                PoseTestPreset.A_POSE -> when {
                    "upper_arm.l" in n || "leftupperarm" in n -> b.copy(poseRotZ = -42f)
                    "upper_arm.r" in n || "rightupperarm" in n -> b.copy(poseRotZ = 42f)
                    else -> b
                }
                PoseTestPreset.ARM_RAISE_ELBOW_BEND -> when {
                    "upper_arm.l" in n || "leftupperarm" in n -> b.copy(poseRotX = -35f, poseRotZ = 55f)
                    "forearm.l" in n || "leftlowerarm" in n -> b.copy(poseRotX = -75f, ikFkBlend = 0f)
                    "upper_arm.r" in n || "rightupperarm" in n -> b.copy(poseRotX = -25f, poseRotZ = -40f)
                    "forearm.r" in n || "rightlowerarm" in n -> b.copy(poseRotX = -60f, ikFkBlend = 0f)
                    else -> b
                }
                PoseTestPreset.HAND_FIST_CURL -> when {
                    "thumb_01" in n -> b.copy(poseRotX = 35f, poseRotZ = 20f)
                    "thumb_02" in n -> b.copy(poseRotX = 50f)
                    "index_01" in n || "middle_01" in n || "ring_01" in n || "pinky_01" in n -> b.copy(poseRotX = 65f)
                    "index_02" in n || "middle_02" in n || "ring_02" in n || "pinky_02" in n -> b.copy(poseRotX = 75f)
                    else -> b
                }
                PoseTestPreset.LEG_KNEE_SQUAT -> when {
                    "pelvis" in n || "hips" in n -> b.copy(poseLocY = -0.18f, poseRotX = 12f)
                    "thigh" in n || "upperleg" in n -> b.copy(poseRotX = -48f)
                    "shin" in n || "lowerleg" in n -> b.copy(poseRotX = 82f, ikFkBlend = 0f)
                    "foot" in n -> b.copy(poseRotX = -32f)
                    else -> b
                }
                PoseTestPreset.SPINE_TWIST_NECK -> when {
                    "spine" in n -> b.copy(poseRotY = 22f, poseRotX = 8f)
                    "chest" in n -> b.copy(poseRotY = 24f)
                    "neck" in n -> b.copy(poseRotY = -18f, poseRotX = -10f)
                    "head" in n -> b.copy(poseRotY = -20f, poseRotZ = 12f)
                    else -> b
                }
                PoseTestPreset.JAW_EYES_TEST -> when {
                    "jaw" in n -> b.copy(poseRotX = 28f)
                    "eye" in n -> b.copy(poseRotY = 24f, poseRotX = -10f)
                    else -> b
                }
                PoseTestPreset.QUADRUPED_STRIDE -> when {
                    "front_upper.l" in n -> b.copy(poseRotX = -30f)
                    "front_lower.l" in n -> b.copy(poseRotX = 35f, ikFkBlend = 0f)
                    "front_upper.r" in n -> b.copy(poseRotX = 24f)
                    "rear_upper.l" in n -> b.copy(poseRotX = 26f)
                    "rear_upper.r" in n -> b.copy(poseRotX = -28f)
                    "tail_01" in n -> b.copy(poseRotX = 18f, poseRotY = 22f)
                    "tail_02" in n -> b.copy(poseRotX = 14f, poseRotY = 18f)
                    else -> b
                }
                PoseTestPreset.CREATURE_WING_TAIL -> when {
                    "wing_root.l" in n -> b.copy(poseRotZ = 32f)
                    "wing_mid.l" in n -> b.copy(poseRotZ = -22f)
                    "wing_root.r" in n -> b.copy(poseRotZ = -32f)
                    "wing_mid.r" in n -> b.copy(poseRotZ = 22f)
                    "tail_0" in n -> b.copy(poseRotY = 25f, poseRotX = 12f)
                    else -> b
                }
                PoseTestPreset.VEHICLE_STEER_ROLL -> when {
                    "wheel_steer" in n -> b.copy(poseRotY = 28f)
                    "steering_wheel" in n -> b.copy(poseRotZ = 65f)
                    "wheel_axle" in n -> b.copy(poseRotX = 72f)
                    "door_hinge_l" in n -> b.copy(poseRotY = -52f)
                    "spoiler" in n -> b.copy(poseRotX = -14f)
                    else -> b
                }
            }
        }
        return reset.copy(bones = bones, isPoseTesting = true)
    }
}
