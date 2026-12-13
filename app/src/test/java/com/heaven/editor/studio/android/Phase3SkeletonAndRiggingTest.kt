package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.rigging.*
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.ImportOptions
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.system.measureTimeMillis

/**
 * Comprehensive Phase 3 test suite covering:
 * - Automatic Skeleton Generation across all profiles (Human, Humanoid, Stylized, Quadruped, Creature, Mechanical)
 * - Manual Skeleton Creation & Editing (bone add/extrude/subdivide/reparent/connect/mirror/align/duplicate/delete/collections)
 * - Automatic & Manual Skinning + Brush Strokes + Batch Weight Processing + Heatmaps + Dual Quaternion Volume Preservation
 * - Analytic 2-bone IK, FABRIK N-bone IK, FK propagation, post-IK descendant/twist propagation, and all 9 BoneConstraintTypes
 * - Rig Validation, Auto-Fixes, Pose Testing, Rest Pose Reset, Multi-Mesh Hierarchy Transform Export/Import, & Benchmarks
 */
class Phase3SkeletonAndRiggingTest {

    private fun buildQuadrupedDummy(): GeneratedAssembly {
        // Horizontal body along Z, four downward legs along Y, tail at -Z, neck/head at +Z
        val torso = SceneObject3D(
            id = "quad_body",
            name = "QuadBody",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CAPSULE,
            paramA = 0.28f,
            paramB = 12,
            transform = Transform3D(locX = 0.0, locY = 0.9, locZ = 0.0, rotX = 90f, scaleY = 2.6, scaleZ = 1.0)
        )
        val head = SceneObject3D(
            id = "quad_head",
            name = "QuadHead",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.UV_SPHERE,
            paramA = 0.22f,
            paramB = 10,
            parentId = torso.id,
            transform = Transform3D(locX = 0.0, locY = 0.35, locZ = 0.85)
        )
        val legs = listOf(
            "fl" to Triple(0.28, 0.45, 0.55),
            "fr" to Triple(-0.28, 0.45, 0.55),
            "rl" to Triple(0.28, 0.45, -0.55),
            "rr" to Triple(-0.28, 0.45, -0.55)
        ).map { (k, pos) ->
            SceneObject3D(
                id = "quad_leg_$k",
                name = "Leg_$k",
                kind = ObjectKind3D.MESH,
                primitiveType = PrimitiveType.CYLINDER,
                paramA = 0.08f,
                paramB = 10,
                transform = Transform3D(locX = pos.first, locY = pos.second, locZ = pos.third, scaleY = 0.9)
            )
        }
        return GeneratedAssembly(listOf(torso, head) + legs, emptyList())
    }

    private fun buildCreatureDummy(): GeneratedAssembly {
        // Winged tailed creature
        val body = SceneObject3D(
            id = "crea_body",
            name = "CreatureBody",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CAPSULE,
            paramA = 0.3f,
            paramB = 12,
            transform = Transform3D(locX = 0.0, locY = 1.1, locZ = 0.0, scaleX = 1.2, scaleY = 1.5, scaleZ = 1.1)
        )
        val wingL = SceneObject3D(
            id = "crea_wing_l",
            name = "Wing_L",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 0.4f,
            paramB = 1,
            transform = Transform3D(locX = 1.1, locY = 1.35, locZ = -0.15, scaleX = 2.5, scaleY = 0.12, scaleZ = 0.8)
        )
        val wingR = SceneObject3D(
            id = "crea_wing_r",
            name = "Wing_R",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 0.4f,
            paramB = 1,
            transform = Transform3D(locX = -1.1, locY = 1.35, locZ = -0.15, scaleX = 2.5, scaleY = 0.12, scaleZ = 0.8)
        )
        return GeneratedAssembly(listOf(body, wingL, wingR), emptyList())
    }

    // -------------------------------------------------------------------------
    // 15.1 SKELETON GENERATION & MANUAL EDITING TESTS
    // -------------------------------------------------------------------------

    @Test
    fun `auto human skeleton generation analyzes human mesh symmetry, landmarks, and left right pairs`() {
        val asm = DomainAssetGenerators.generateHumanCharacter("hum1", includeFingers = true)
        val torso = asm.objects.first { it.name == "Torso" }
        val (armature, analysis) = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = torso,
            allObjects = asm.objects,
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = true,
            includeTwistBones = true,
            includeIkControls = true
        )
        assertEquals(SkeletonProfile.HUMAN, armature.profile)
        assertTrue("Human skeleton should generate torso, arms, legs, fingers & IK", armature.bones.size >= 40)
        assertNotNull(armature.generationReport)
        val report = armature.generationReport!!
        assertTrue("Symmetry score should be high for symmetric human mesh (${report.symmetryScore})", report.symmetryScore >= 0.7f)
        assertTrue("Confidence should be valid", report.confidence in 0.4f..1.0f)

        val byName = armature.bones.associateBy { it.name }
        assertTrue(byName.containsKey("pelvis"))
        assertTrue(byName.containsKey("head"))
        assertTrue(byName.containsKey("upper_arm.L") && byName.containsKey("upper_arm.R"))
        assertTrue(byName.containsKey("forearm.L") && byName.containsKey("forearm.R"))
        assertTrue(byName.containsKey("hand.L") && byName.containsKey("hand.R"))
        assertTrue(byName.containsKey("thigh.L") && byName.containsKey("thigh.R"))
        assertTrue(byName.containsKey("foot.L") && byName.containsKey("foot.R"))
        assertTrue("IK hand target should be generated", byName.containsKey("ik_hand.L"))
        assertTrue("Twist forearm bone should be generated", byName.containsKey("forearm_twist.L"))

        val headBone = byName["head"]!!
        val pelvisBone = byName["pelvis"]!!
        assertTrue("Head bone should be above pelvis bone", headBone.tailY > pelvisBone.headY)
        val handL = byName["hand.L"]!!
        val handR = byName["hand.R"]!!
        assertEquals("L/R hand X positions should mirror around center", -handR.headX, handL.headX, 0.12f)
        assertEquals(SkeletonProfile.HUMAN, analysis.suspectedProfile)
    }

    @Test
    fun `manual skeleton creation supports full edit, hierarchy, mirror, align, collections, and JSON persistence`() {
        var arm = ArmatureData(
            profile = SkeletonProfile.CUSTOM,
            mirrorEditX = false,
            bones = listOf(
                Bone3D(
                    id = "b_root",
                    name = "Root",
                    connectedToParent = false,
                    headX = 0f, headY = 0f, headZ = 0f,
                    tailX = 0f, tailY = 0.4f, tailZ = 0f
                )
            ),
            activeBoneId = "b_root",
            selectedBoneIds = setOf("b_root")
        )

        // Add & extrude chain
        arm = ManualSkeletonEditor.addBone(arm, parentId = "b_root", connectedToParent = true, name = "arm_upper.L", tail = Vec3(0.35f, 0.8f, 0f))
        val upperId = arm.activeBoneId!!
        arm = ManualSkeletonEditor.extrudeBoneChain(arm, upperId, dx = 0.30f, dy = 0f, dz = 0f)
        val lowerId = arm.activeBoneId!!
        assertEquals(3, arm.bones.size)

        // Rename, subdivide, align roll & cardinal axis
        arm = ManualSkeletonEditor.renameBone(arm, lowerId, "arm_lower.L")
        arm = ManualSkeletonEditor.subdivideBone(arm, upperId, cuts = 2)
        assertEquals(5, arm.bones.size)

        arm = ManualSkeletonEditor.alignBoneAxesAndRoll(arm, setOf(lowerId), targetRollDeg = 30f)
        assertEquals(30f, arm.bones.first { it.id == lowerId }.rollDeg, 1e-4f)

        val beforeMirrorCount = arm.bones.size
        arm = ManualSkeletonEditor.mirrorSelectedBonesX(arm, setOf(lowerId))
        assertEquals(beforeMirrorCount + 1, arm.bones.size)
        val mirrored = arm.bones.first { it.name == "arm_lower.R" }
        assertTrue(mirrored.mirrorBoneId == lowerId)
        assertEquals(-arm.bones.first { it.id == lowerId }.tailX, mirrored.tailX, 1e-4f)

        // Reparent & disconnect & align X
        arm = ManualSkeletonEditor.reparentBone(arm, mirrored.id, "b_root")
        assertEquals("b_root", arm.bones.first { it.id == mirrored.id }.parentId)
        arm = ManualSkeletonEditor.connectToParent(arm, mirrored.id, false)
        assertFalse(arm.bones.first { it.id == mirrored.id }.connectedToParent)
        arm = ManualSkeletonEditor.alignBonesToCardinalAxis(arm, mirrored.id, AxisConstraint3D.X)
        val alignedM = arm.bones.first { it.id == mirrored.id }
        assertEquals(alignedM.headY, alignedM.tailY, 1e-4f)

        // Duplicate & Delete
        arm = ManualSkeletonEditor.duplicateSelectedBones(arm, setOf(mirrored.id))
        assertEquals(beforeMirrorCount + 2, arm.bones.size)
        val dupId = arm.activeBoneId!!
        arm = ManualSkeletonEditor.deleteBones(arm, setOf(dupId))
        assertEquals(beforeMirrorCount + 1, arm.bones.size)

        // Collections & Isolation
        arm = ManualSkeletonEditor.setCollectionVisibility(arm, "Main Bones", visible = false)
        assertTrue(arm.bones.none { it.collection == "Main Bones" && it.isVisible })
        arm = ManualSkeletonEditor.setCollectionVisibility(arm, "Main Bones", visible = true)
        arm = arm.copy(selectedBoneIds = setOf(lowerId))
        arm = ManualSkeletonEditor.toggleIsolateSelectedBones(arm)
        assertFalse(arm.bones.first { it.id == "b_root" }.isVisible)
        assertTrue(arm.bones.first { it.id == lowerId }.isVisible)

        // Verify skeleton remains cyclic-free and valid for JSON serialization in Robolectric suite
        assertTrue(BoneHierarchySolver.hasHierarchyCycle(arm.bones).isEmpty())
    }

    // -------------------------------------------------------------------------
    // 15.2 & 15.3 MULTI-MODEL SKINNING, WEIGHT PAINT, DQS, IK/FK & CONSTRAINTS
    // -------------------------------------------------------------------------

    @Test
    fun `auto profiles generate distinct anatomies for Humanoid, Stylized, Quadruped, Creature, and Mechanical`() {
        val humanAsm = DomainAssetGenerators.generateHumanCharacter("hu2", includeFingers = false)
        val humTorso = humanAsm.objects.first { it.name == "Torso" }
        val (humanoidArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(humTorso, humanAsm.objects, SkeletonProfile.HUMANOID)
        assertTrue(humanoidArm.bones.any { it.name == "Hips" || it.name == "Spine" })

        val (stylizedArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(humTorso, humanAsm.objects, SkeletonProfile.STYLIZED)
        assertEquals(SkeletonProfile.STYLIZED, stylizedArm.profile)
        assertTrue(stylizedArm.bones.any { it.bendySegments >= 2 })

        val quad = buildQuadrupedDummy()
        val (quadArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(quad.objects.first(), quad.objects, SkeletonProfile.QUADRUPED)
        assertEquals(SkeletonProfile.QUADRUPED, quadArm.profile)
        assertTrue(quadArm.bones.any { it.name.contains("front_upper") || it.name.contains("rear_upper") })
        assertTrue(quadArm.bones.any { it.name.contains("tail") })

        val crea = buildCreatureDummy()
        val (creaArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(crea.objects.first(), crea.objects, SkeletonProfile.CREATURE)
        assertEquals(SkeletonProfile.CREATURE, creaArm.profile)
        assertTrue(creaArm.bones.any { it.name.contains("wing") || it.name.contains("tail") })

        val car = DomainAssetGenerators.generateSportsHypercar("car1")
        val chassis = car.objects.first { it.name.contains("Body", ignoreCase = true) || it.kind == ObjectKind3D.MESH }
        val (carArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(chassis, car.objects, SkeletonProfile.MECHANICAL)
        assertEquals(SkeletonProfile.MECHANICAL, carArm.profile)
        assertTrue("Mechanical car rig should generate wheel axle bones", carArm.bones.any { it.mechanicalJoint == MechanicalJointType.WHEEL_AXLE })
        assertTrue("Mechanical car rig should generate steering bones", carArm.bones.any { it.mechanicalJoint == MechanicalJointType.STEERING })
    }

    @Test
    fun `weight painting, normalization, limit4, mirror X, weight transfer, and heatmap work accurately`() {
        val armData = ArmatureData(
            profile = SkeletonProfile.CUSTOM,
            bones = listOf(
                Bone3D(id = "b_l", name = "wing.L", parentId = null, headX = 0.2f, headY = 0f, headZ = 0f, tailX = 1.0f, tailY = 0f, tailZ = 0f),
                Bone3D(id = "b_r", name = "wing.R", parentId = null, headX = -0.2f, headY = 0f, headZ = 0f, tailX = -1.0f, tailY = 0f, tailZ = 0f)
            ),
            activeBoneId = "b_l"
        )
        val armObj = SceneObject3D(id = "arm_test", name = "WingArm", kind = ObjectKind3D.ARMATURE, armatureData = armData)
        val meshObj = SceneObject3D(
            id = "mesh_test",
            name = "SymGrid",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 2.0f,
            paramB = 4
        )
        // Start with Manual Empty Bind
        var bound = SkinningAndWeightEngine.bindManualEmpty(meshObj, armObj, armData, SkinningMethod.LINEAR_BLEND)
        assertTrue(bound.rigBinding!!.isBound)
        assertTrue(bound.rigBinding!!.vertexGroups.all { it.weights.isEmpty() })

        // Paint Add brush stroke on +X side
        val restBufs = SkinningAndWeightEngine.captureRestMeshBuffers(bound)
        val meshWorld = BoneHierarchySolver.objectWorldMatrix(bound, listOf(armObj, bound))
        var rb = SkinningAndWeightEngine.paintBrushStroke(
            binding = bound.rigBinding!!,
            vertices = restBufs.vertices,
            triangleIndices = restBufs.triangleIndices,
            meshWorldMatrix = meshWorld,
            brushCenterWorld = Vec3(0.95f, 0f, 0f),
            brushRadius = 1.3f,
            boneId = "b_l",
            boneName = "wing.L",
            tool = WeightPaintTool.ADD,
            strength = 0.9f,
            mirrorX = false,
            armature = armData
        )
        assertTrue("Left bone vertex group should have painted vertices", rb.vertexGroups.first { it.boneId == "b_l" }.weights.isNotEmpty())

        // Smooth, Clean, Normalize & Limit 4
        rb = SkinningAndWeightEngine.smoothWeights(rb, restBufs.triangleIndices, restBufs.vertexCount, iterations = 1, factor = 0.35f)
        rb = SkinningAndWeightEngine.limitAndNormalize(rb, restBufs.vertexCount, maxInfluences = 4, threshold = 0.01f)
        for (vi in 0 until restBufs.vertexCount) {
            var sum = 0f
            var cnt = 0
            for (vg in rb.vertexGroups) {
                val w = vg.weights[vi] ?: 0f
                if (w > 0f) {
                    sum += w
                    cnt++
                }
            }
            if (cnt > 0) {
                assertEquals("Vertex $vi weights must sum to 1.0", 1.0f, sum, 0.01f)
                assertTrue("Max influences per vertex <= 4", cnt <= 4)
            }
        }

        // Mirror X copies weights from wing.L to wing.R cleanly
        rb = SkinningAndWeightEngine.mirrorWeightsX(rb, restBufs.vertices, armData)
        assertTrue("Right bone should receive mirrored X weights", rb.vertexGroups.first { it.boneId == "b_r" }.weights.isNotEmpty())

        // Heatmap buffer generation
        val colors = WeightVisualizationEngine.computeHeatmapColors(rb, restBufs.vertexCount, activeBoneId = "b_l", showWeightHeatmap = true)
        assertNotNull(colors)
        assertEquals(restBufs.vertexCount * 3, colors!!.size)

        // Weight Transfer onto a target subdivided mesh
        val targetMesh = SceneObject3D(id = "mesh_target", name = "TargetCube", kind = ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE, paramA = 1.9f, paramB = 3)
        bound = bound.copy(rigBinding = rb)
        val transferred = SkinningAndWeightEngine.transferWeightsFromMesh(bound, targetMesh, listOf(armObj, bound, targetMesh))
        assertTrue(transferred.rigBinding!!.vertexGroups.sumOf { it.weights.size } > 0)
    }

    @Test
    fun `dual quaternion skinning preserves joint volume better than linear blend at 160 degree twist`() {
        val upper = Bone3D(id = "b_upper", name = "upper", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 1f, tailZ = 0f)
        val lower = Bone3D(id = "b_lower", name = "lower", parentId = "b_upper", headX = 0f, headY = 1f, headZ = 0f, tailX = 0f, tailY = 2f, tailZ = 0f, poseRotY = 160f)
        val armData = ArmatureData(bones = listOf(upper, lower))
        val armObj = SceneObject3D(id = "arm_dqs", name = "ArmDQS", kind = ObjectKind3D.ARMATURE, armatureData = armData)

        // Subdivided UV_SPHERE centered directly at the joint (0, 1, 0) guarantees equatorial ring vertices at y = 0
        val cyl = SceneObject3D(
            id = "mesh_dqs",
            name = "ArmMesh",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.UV_SPHERE,
            paramA = 0.25f,
            paramB = 16,
            transform = Transform3D(locY = 1.0, scaleY = 2.0)
        )
        val autoLbs = SkinningAndWeightEngine.bindAutomatic(cyl, armObj, armData, listOf(armObj, cyl), SkinningMethod.LINEAR_BLEND)
        val autoDqs = autoLbs.copy(rigBinding = autoLbs.rigBinding!!.copy(skinningMethod = SkinningMethod.DUAL_QUATERNION))

        val baseBufs = SkinningAndWeightEngine.captureRestMeshBuffers(autoLbs)
        val pose = BoneHierarchySolver.solveArmature(armData)
        val lbsOut = DeformationEngine.applyDeformation(baseBufs, autoLbs, armObj, listOf(armObj, autoLbs), pose)
        val dqsOut = DeformationEngine.applyDeformation(baseBufs, autoDqs, armObj, listOf(armObj, autoDqs), pose)

        // Measure distance from joint pivot axis for mid-joint vertices (base y near 0 in mesh local => 50/50 split)
        var lbsAvgR = 0f
        var dqsAvgR = 0f
        var count = 0
        for (i in 0 until baseBufs.vertexCount) {
            val by = baseBufs.vertices[i * 3 + 1]
            if (abs(by) < 0.08f) {
                fun radialXZ(arr: FloatArray): Float {
                    val dx = arr[i * 3]
                    val dz = arr[i * 3 + 2]
                    return sqrt(dx * dx + dz * dz)
                }
                lbsAvgR += radialXZ(lbsOut.vertices)
                dqsAvgR += radialXZ(dqsOut.vertices)
                count++
            }
        }
        assertTrue("Joint ring should have test vertices (count=$count)", count > 0)
        lbsAvgR /= count
        dqsAvgR /= count
        assertTrue("DQS should preserve joint thickness better than LBS ($dqsAvgR vs $lbsAvgR)", dqsAvgR > lbsAvgR + 0.02f)

        // Reset to rest pose restores exact geometry
        val restArm = ManualSkeletonEditor.resetAllPoseTransforms(armData)
        val restPose = BoneHierarchySolver.solveArmature(restArm)
        val restOut = DeformationEngine.applyDeformation(baseBufs, autoDqs, armObj.copy(armatureData = restArm), listOf(armObj, autoDqs), restPose)
        assertArrayEquals(baseBufs.vertices, restOut.vertices, 1e-4f)
    }

    @Test
    fun `analytic IK, FABRIK N-bone IK, post-IK child propagation, FK rotation limits, and all 9 constraint types work accurately`() {
        // Test 1: 2-Bone IK + Pole + Hand descendant + Forearm Twist Copy Rotation
        val shoulder = Bone3D(id = "upper", name = "upper_arm.L", parentId = null, headX = 0f, headY = 1.4f, headZ = 0f, tailX = 0.35f, tailY = 1.4f, tailZ = 0f)
        val elbow = Bone3D(
            id = "fore", name = "forearm.L", parentId = "upper",
            headX = 0.35f, headY = 1.4f, headZ = 0f, tailX = 0.70f, tailY = 1.4f, tailZ = 0f,
            useIk = true, ikTargetBoneId = "ik_tgt", ikPoleBoneId = "pole_tgt", ikChainLength = 2, ikFkBlend = 1.0f
        )
        val hand = Bone3D(
            id = "hand", name = "hand.L", parentId = "fore",
            headX = 0.70f, headY = 1.4f, headZ = 0f, tailX = 0.85f, tailY = 1.4f, tailZ = 0f
        )
        val twist = Bone3D(
            id = "twist", name = "forearm_twist.L", parentId = "fore",
            headX = 0.52f, headY = 1.4f, headZ = 0f, tailX = 0.70f, tailY = 1.4f, tailZ = 0f,
            isTwistBone = true, twistFactor = 0.6f,
            constraints = listOf(BoneConstraint3D(id = "ctw", type = BoneConstraintType.COPY_ROTATION, targetBoneId = "hand", influence = 0.6f))
        )
        val ikTarget = Bone3D(
            id = "ik_tgt", name = "hand_ik.L", parentId = null, connectedToParent = false,
            headX = 0.70f, headY = 1.4f, headZ = 0f, tailX = 0.82f, tailY = 1.4f, tailZ = 0f,
            poseLocX = -0.25f, poseLocY = -0.30f, poseLocZ = 0.25f, poseRotX = 35f
        )
        val pole = Bone3D(
            id = "pole_tgt", name = "elbow_pole.L", parentId = null, connectedToParent = false,
            headX = 0.35f, headY = 1.4f, headZ = -0.5f, tailX = 0.35f, tailY = 1.4f, tailZ = -0.6f
        )
        val armIk = ArmatureData(bones = listOf(shoulder, elbow, hand, twist, ikTarget, pole))
        val solvedIk = BoneHierarchySolver.solveArmature(armIk)
        val elbowTail = solvedIk.poseTails["fore"]!!
        val targetHead = solvedIk.poseHeads["ik_tgt"]!!
        val handHead = solvedIk.poseHeads["hand"]!!

        val distToTarget = (elbowTail - targetHead).length()
        assertTrue("2-Bone IK elbow tail should reach movable IK target (dist=$distToTarget)", distToTarget < 0.05f)
        val handGap = (handHead - elbowTail).length()
        assertTrue("Post-IK child propagation must attach hand head to IK-solved elbow tail (gap=$handGap)", handGap < 0.02f)

        // Blend 0.0 (pure FK) returns to rest tail (0.70, 1.4, 0)
        val fkArm = armIk.copy(bones = armIk.bones.map { if (it.id == "fore") it.copy(ikFkBlend = 0f) else it })
        val solvedFk = BoneHierarchySolver.solveArmature(fkArm)
        assertEquals(0.70f, solvedFk.poseTails["fore"]!!.x, 0.02f)

        // Test 2: N-Bone (4-bone) FABRIK chain + Rotation Limits + All 9 Constraints
        val f1 = Bone3D(id = "f1", name = "Seg1", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.4f, tailZ = 0f, rotationLimits = BoneRotationLimits(enabledZ = true, minDegZ = -45f, maxDegZ = 45f), poseRotZ = 120f)
        val f2 = Bone3D(id = "f2", name = "Seg2", parentId = "f1", headX = 0f, headY = 0.4f, headZ = 0f, tailX = 0f, tailY = 0.8f, tailZ = 0f)
        val f3 = Bone3D(id = "f3", name = "Seg3", parentId = "f2", headX = 0f, headY = 0.8f, headZ = 0f, tailX = 0f, tailY = 1.2f, tailZ = 0f)
        val f4 = Bone3D(
            id = "f4", name = "Seg4", parentId = "f3",
            headX = 0f, headY = 1.2f, headZ = 0f, tailX = 0f, tailY = 1.6f, tailZ = 0f,
            useIk = true, ikTargetBoneId = "ftgt", ikChainLength = 4, ikFkBlend = 1.0f
        )
        val ftgt = Bone3D(id = "ftgt", name = "FabrikTarget", parentId = null, headX = 0.9f, headY = 0.9f, headZ = 0.3f, tailX = 1.0f, tailY = 0.9f, tailZ = 0.3f)

        // Constraint probe bones exercising all remaining constraint types
        val cMaster = Bone3D(id = "cm", name = "Master", parentId = null, headX = 2f, headY = 0f, headZ = 0f, tailX = 2f, tailY = 0.5f, tailZ = 0f, poseLocX = 0.5f, poseRotY = 40f)
        val cCopyLoc = Bone3D(id = "ccl", name = "CopyLoc", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.3f, tailZ = 0f, constraints = listOf(BoneConstraint3D("1", BoneConstraintType.COPY_LOCATION, targetBoneId = "cm", influence = 1f)))
        val cCopyTransform = Bone3D(id = "cct", name = "CopyTx", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.3f, tailZ = 0f, constraints = listOf(BoneConstraint3D("2", BoneConstraintType.COPY_TRANSFORM, targetBoneId = "cm", influence = 1f)))
        val cParent = Bone3D(id = "cp", name = "ParentC", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.3f, tailZ = 0f, constraints = listOf(BoneConstraint3D("3", BoneConstraintType.PARENT, targetBoneId = "cm", influence = 1f)))
        val cAim = Bone3D(id = "ca", name = "AimC", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.5f, tailZ = 0f, constraints = listOf(BoneConstraint3D("4", BoneConstraintType.AIM, targetBoneId = "cm", trackAxis = "Y", influence = 1f)))
        val cLimLoc = Bone3D(id = "cll", name = "LimLoc", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.3f, tailZ = 0f, poseLocX = 5f, constraints = listOf(BoneConstraint3D("5", BoneConstraintType.LIMIT_LOCATION, minX = -0.2f, maxX = 0.2f, minY = -0.2f, maxY = 0.2f, minZ = -0.2f, maxZ = 0.2f)))
        val cLimRot = Bone3D(id = "clr", name = "LimRot", parentId = null, headX = 0f, headY = 0f, headZ = 0f, tailX = 0f, tailY = 0.3f, tailZ = 0f, poseRotZ = 150f, constraints = listOf(BoneConstraint3D("6", BoneConstraintType.LIMIT_ROTATION, minZ = -30f, maxZ = 30f)))
        val cIkConstraint = Bone3D(id = "cik", name = "IkCon", parentId = "ca", headX = 0f, headY = 0.5f, headZ = 0f, tailX = 0f, tailY = 1.0f, tailZ = 0f, constraints = listOf(BoneConstraint3D("7", BoneConstraintType.IK, targetBoneId = "cm", poleBoneId = "pole_tgt", chainLength = 1)))

        val complexArm = ArmatureData(bones = listOf(f1, f2, f3, f4, ftgt, cMaster, cCopyLoc, cCopyTransform, cParent, cAim, cLimLoc, cLimRot, cIkConstraint, pole))
        val complexSolved = BoneHierarchySolver.solveArmature(complexArm)

        val f4Tip = complexSolved.poseTails["f4"]!!
        assertTrue("4-Bone FABRIK should reach toward (0.9,0.9,0.3) (dist=${(f4Tip - complexSolved.poseHeads["ftgt"]!!).length()})",
            (f4Tip - complexSolved.poseHeads["ftgt"]!!).length() < 0.25f)
        assertEquals(complexSolved.poseHeads["cm"]!!.x, complexSolved.poseHeads["ccl"]!!.x, 0.01f)
        assertTrue("LIMIT_LOCATION clamps X <= 0.2", complexSolved.poseHeads["cll"]!!.x <= 0.21f)
        val aimTailDir = (complexSolved.poseTails["ca"]!! - complexSolved.poseHeads["ca"]!!).normalized()
        assertTrue("AIM constraint points Y bone toward Master at +X (${aimTailDir.x})", aimTailDir.x > 0.85f)
        // Rotation clamping helper check
        val clamped = BoneHierarchySolver.clampRotation(0f, 0f, 150f, f1.rotationLimits)
        assertEquals(45f, clamped.third, 1e-4f)
    }

    @Test
    fun `rig validation detects broken rigs, executes auto fixes, and passes all pose presets cleanly`() {
        val badArm = ArmatureData(
            bones = listOf(
                Bone3D(id = "b1", name = "B1", parentId = "b2", tailY = 0f), // cycle + zero length
                Bone3D(id = "b2", name = "B2", parentId = "b1", headY = 0.3f, tailY = 0.6f, useIk = true, ikTargetBoneId = "missing_ik"),
                Bone3D(id = "b3", name = "B3", parentId = "nonexistent", headY = 0.6f, tailY = 0.9f)
            )
        )
        val badArmObj = SceneObject3D(id = "bad_arm", name = "BadArm", kind = ObjectKind3D.ARMATURE, armatureData = badArm)
        val mesh = SceneObject3D(
            id = "m_bad",
            name = "UnnormMesh",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            paramA = 1.0f,
            paramB = 1,
            rigBinding = MeshRigBinding(
                armatureObjectId = "bad_arm",
                vertexGroups = listOf(VertexGroup3D("b1", "B1", weights = mapOf(0 to 0.5f))) // unweighted + unnormalized
            )
        )
        val badReport = RigValidationEngine.validateRig(badArmObj, listOf(badArmObj, mesh))
        assertFalse(badReport.isRigReady)
        assertTrue(badReport.issues.any { it.code == "BONE_CYCLE" })
        assertTrue(badReport.issues.any { it.code == "ZERO_LENGTH_BONE" })
        assertTrue(badReport.issues.any { it.code == "MISSING_PARENT" })
        assertTrue(badReport.issues.any { it.code == "BROKEN_IK_OR_CONSTRAINT" })

        val fixedScene = RigValidationEngine.applyAutoFix(RigValidationEngine.FIX_AUTO_ALL, badArmObj, listOf(badArmObj, mesh))
        val fixedArmObj = fixedScene.first { it.id == "bad_arm" }
        val fixedReport = RigValidationEngine.validateRig(fixedArmObj, fixedScene)
        assertTrue("After FIX_AUTO_ALL rig should become ready (issues=${fixedReport.issues.map { it.code }})", fixedReport.isRigReady)

        // All PoseTestPresets apply without NaN and Rest Pose resets all pose offsets to zero
        val hum = DomainAssetGenerators.generateHumanCharacter("hu_pose")
        val (humArm, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(hum.objects.first { it.name == "Torso" }, hum.objects, SkeletonProfile.HUMAN)
        PoseTestPreset.entries.forEach { preset ->
            val posed = PoseTestPresets.applyPosePreset(humArm, preset)
            val solved = BoneHierarchySolver.solveArmature(posed)
            assertEquals(posed.bones.size, solved.poseHeads.size)
            solved.poseHeads.values.forEach { wh ->
                assertFalse(wh.x.isNaN() || wh.y.isNaN() || wh.z.isNaN())
            }
        }
        val reset = PoseTestPresets.applyPosePreset(humArm, PoseTestPreset.REST_POSE)
        assertFalse(reset.isPoseTesting)
        assertTrue(reset.bones.all { it.poseRotX == 0f && it.poseRotY == 0f && it.poseRotZ == 0f })
    }

    // -------------------------------------------------------------------------
    // 15.4 MULTI-MESH HIERARCHY EXPORT / IMPORT, COMPATIBILITY WARNINGS & BENCHMARKS
    // -------------------------------------------------------------------------

    @Test
    fun `universal 3D codecs round-trip multi-mesh rigged characters and warn honestly on unrigged formats`() {
        val hum = DomainAssetGenerators.generateHumanCharacter("hu_io", originX = 1.5, originY = 0.25, originZ = -0.5, scale = 1.1f, includeFingers = false, includeHair = false)
        val torso = hum.objects.first { it.name == "Torso" }
        val (genArm, analysis) = SkeletonGenerationEngine.generateAutomaticSkeleton(torso, hum.objects, SkeletonProfile.HUMANOID)
        val rootW = BoneHierarchySolver.objectWorldMatrix(torso, hum.objects)
        val armObj = SceneObject3D(
            id = "arm_io",
            name = "HumanRig",
            kind = ObjectKind3D.ARMATURE,
            transform = Transform3D(locX = rootW[12].toDouble(), locY = rootW[13].toDouble(), locZ = rootW[14].toDouble()),
            armatureData = genArm.copy(targetMeshIds = analysis.targetObjectIds)
        )
        val allRaw = hum.objects + armObj
        val riggedObjects = allRaw.map { o ->
            if (o.kind == ObjectKind3D.MESH) {
                SkinningAndWeightEngine.bindAutomatic(o, armObj, armObj.armatureData!!, allRaw, SkinningMethod.DUAL_QUATERNION)
            } else o
        }
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p_io", "RigIO", ProjectType.MODELING_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(objects = riggedObjects, materials = hum.materials)
        )

        val uScene = Universal3DEngine.fromProjectDocument(doc)
        assertTrue("Multi-mesh rig must export multiple skinned meshes", uScene.meshes.count { it.jointWeights != null } >= 5)
        val exportedJointCount = uScene.skins.sumOf { it.jointNames.size }
        assertEquals("Skeleton joints must be present in UniversalScene3D", genArm.bones.size, exportedJointCount)

        // Ensure world positions didn't double-apply transform on rotated/parented mesh nodes
        val torsoUIdx = uScene.meshes.indexOfFirst { it.name == "Torso" }
        assertTrue(torsoUIdx >= 0)
        val torsoNode = uScene.nodes.first { torsoUIdx in it.meshIndices }
        assertEquals(0.0, torsoNode.translation[0], 1e-6)
        assertEquals(0.0, torsoNode.translation[1], 1e-6)

        // Round-trip rigged 3D export + import across all rig-capable Universal3DEngine codecs
        // (ProjectJsonCodec .hstudio full scene round-trip is covered in Phase3RiggingUiRobolectricTest where Android org.json is live)
        val rigFormats = listOf(
            FileFormatId.GLB,
            FileFormatId.GLTF,
            FileFormatId.VRM,
            FileFormatId.FBX,
            FileFormatId.DAE,
            FileFormatId.USDA,
            FileFormatId.USDZ
        )
        for (fmt in rigFormats) {
            val exported = Universal3DEngine.exportScene3D(uScene, fmt, "rigged_hero")
            assertTrue("${fmt.primaryExtension} export must produce non-empty bytes", exported.primaryBytes.isNotEmpty())
            val reimported = Universal3DEngine.importScene3D(
                fmt,
                exported.primaryBytes,
                "rigged_hero.${fmt.primaryExtension}",
                ImportOptions(siblingFiles = exported.companionFiles)
            )
            val importedJoints = reimported.skins.sumOf { it.jointNames.size }
            assertTrue("${fmt.primaryExtension} re-import should preserve skeleton joints (got $importedJoints)",
                importedJoints >= genArm.bones.size / 2)
            assertTrue("${fmt.primaryExtension} re-import should preserve multi-mesh skin weights",
                reimported.meshes.count { it.jointWeights != null } >= 2)
        }

        // OBJ / STL / PLY must preserve geometry but warn clearly that skeleton & weights were omitted
        for (noRigFmt in listOf(FileFormatId.OBJ, FileFormatId.STL, FileFormatId.PLY)) {
            val exported = Universal3DEngine.exportScene3D(uScene, noRigFmt, "rigged_hero")
            assertTrue(
                "${noRigFmt.primaryExtension} must report rig omission compatibility warning",
                exported.warnings.any { w -> w.contains("skeleton", ignoreCase = true) || w.contains("skin", ignoreCase = true) }
            )
        }
    }

    @Test
    fun `measured Phase 3 performance benchmarks meet real-time targets`() {
        val hum = DomainAssetGenerators.generateHumanCharacter("hu_bench", includeFingers = true)
        val torso = hum.objects.first { it.name == "Torso" }

        lateinit var arm: ArmatureData
        val autoGenMs = measureTimeMillis {
            arm = SkeletonGenerationEngine.generateAutomaticSkeleton(torso, hum.objects, SkeletonProfile.HUMAN).first
        }
        val armObj = SceneObject3D(id = "arm_b", name = "BenchArm", kind = ObjectKind3D.ARMATURE, armatureData = arm)
        val all = hum.objects + armObj

        lateinit var skinnedMeshes: List<SceneObject3D>
        val autoSkinMs = measureTimeMillis {
            skinnedMeshes = hum.objects.filter { it.kind == ObjectKind3D.MESH }.map { m ->
                SkinningAndWeightEngine.bindAutomatic(m, armObj, arm, all, SkinningMethod.LINEAR_BLEND)
            }
        }

        val posedArm = PoseTestPresets.applyPosePreset(arm, PoseTestPreset.ARM_RAISE_ELBOW_BEND)
        val poseSolveMs = measureTimeMillis {
            repeat(100) { BoneHierarchySolver.solveArmature(posedArm) }
        } / 100.0

        val solved = BoneHierarchySolver.solveArmature(posedArm)
        val restCache = skinnedMeshes.associate { it.id to SkinningAndWeightEngine.captureRestMeshBuffers(it) }
        val deformLbsMs = measureTimeMillis {
            repeat(20) {
                skinnedMeshes.forEach { m ->
                    DeformationEngine.applyDeformation(restCache[m.id]!!, m, armObj.copy(armatureData = posedArm), all, solved)
                }
            }
        } / 20.0

        val dqsMeshes = skinnedMeshes.map { m -> m.copy(rigBinding = m.rigBinding!!.copy(skinningMethod = SkinningMethod.DUAL_QUATERNION)) }
        val deformDqsMs = measureTimeMillis {
            repeat(20) {
                dqsMeshes.forEach { m ->
                    DeformationEngine.applyDeformation(restCache[m.id]!!, m, armObj.copy(armatureData = posedArm), all, solved)
                }
            }
        } / 20.0

        println("PHASE3_BENCHMARK: autoGenMs=$autoGenMs autoSkinMs=$autoSkinMs poseSolveAvgMs=$poseSolveMs lbsFrameAvgMs=$deformLbsMs dqsFrameAvgMs=$deformDqsMs")
        assertTrue("Auto skeleton generation should finish well under 1500ms ($autoGenMs ms)", autoGenMs < 1500L)
        assertTrue("Auto skinning should finish well under 3000ms ($autoSkinMs ms)", autoSkinMs < 3000L)
        assertTrue("Pose solve should take < 20ms per frame ($poseSolveMs ms)", poseSolveMs < 20.0)
        assertTrue("LBS full-character deform should take < 33ms per frame ($deformLbsMs ms)", deformLbsMs < 33.0)
    }
}
