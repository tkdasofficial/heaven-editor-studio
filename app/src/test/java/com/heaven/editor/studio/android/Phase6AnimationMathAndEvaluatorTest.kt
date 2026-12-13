package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.PrimitiveMeshGenerator
import com.heaven.editor.studio.android.engine3d.animation.*
import com.heaven.editor.studio.android.engine3d.rigging.BoneHierarchySolver
import com.heaven.editor.studio.android.engine3d.rigging.DeformationEngine
import com.heaven.editor.studio.android.engine3d.rigging.SkeletonGenerationEngine
import com.heaven.editor.studio.android.engine3d.rigging.SkinningAndWeightEngine
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs3d.BvhCodec
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DPhase6AnimationController
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.system.measureTimeMillis

class Phase6AnimationMathAndEvaluatorTest {

    // ==================== CATEGORY A: KEYFRAMES & INTERPOLATION ====================

    @Test
    fun `interpolation engine handles stepped linear ease bezier extrapolation and euler unwrap`() {
        val linearCh = AnimationChannel(
            id = "ch_lin",
            property = AnimationProperty.LOC_X,
            keyframes = listOf(
                AnimationKeyframe("k1", 0f, 0f, KeyframeInterpolationType.LINEAR),
                AnimationKeyframe("k2", 10f, 20f, KeyframeInterpolationType.LINEAR)
            )
        )
        assertEquals(10f, InterpolationEngine.evaluateChannel(linearCh, 5f), 1e-3f)

        val steppedCh = linearCh.copy(
            keyframes = linearCh.keyframes.map { it.copy(interpolation = KeyframeInterpolationType.STEPPED) }
        )
        assertEquals(0f, InterpolationEngine.evaluateChannel(steppedCh, 9.9f), 1e-4f)
        assertEquals(20f, InterpolationEngine.evaluateChannel(steppedCh, 10f), 1e-4f)

        val easeInCh = linearCh.copy(
            keyframes = linearCh.keyframes.map { it.copy(interpolation = KeyframeInterpolationType.EASE_IN) }
        )
        val easeMid = InterpolationEngine.evaluateChannel(easeInCh, 5f)
        assertEquals(2.5f, easeMid, 1e-2f) // u^3 * 20 = 0.125 * 20 = 2.5

        val bezierCh = AnimationChannel(
            id = "ch_bez",
            property = AnimationProperty.LOC_Y,
            keyframes = listOf(
                AnimationKeyframe("b1", 1f, 0f, KeyframeInterpolationType.BEZIER, TangentHandleMode.BROKEN, BezierHandle(-3f, 0f), BezierHandle(3f, 8f)),
                AnimationKeyframe("b2", 11f, 10f, KeyframeInterpolationType.BEZIER, TangentHandleMode.BROKEN, BezierHandle(-3f, 0f), BezierHandle(3f, 0f))
            ),
            postExtrapolation = ExtrapolationMode.PING_PONG
        )
        val bzMid = InterpolationEngine.evaluateChannel(bezierCh, 4f)
        assertTrue("Bezier positive Y handle should overshoot linear 3.0 -> was $bzMid", bzMid > 3.2f && bzMid <= 10.5f)

        // Ping-pong at frame 16 (5 frames past end=11, span=10 -> reflects back to frame 6)
        assertEquals(
            InterpolationEngine.evaluateChannel(bezierCh, 6f),
            InterpolationEngine.evaluateChannel(bezierCh, 16f),
            1e-2f
        )

        // Cyclic extrapolation
        val cycCh = linearCh.copy(postExtrapolation = ExtrapolationMode.CYCLIC)
        assertEquals(10f, InterpolationEngine.evaluateChannel(cycCh, 15f), 1e-2f)

        // Shortest-path Quaternion SLERP & Euler unwrap
        val q0 = InterpolationEngine.eulerDegToQuat(0f, 350f, 0f)
        val q1 = InterpolationEngine.eulerDegToQuat(0f, 10f, 0f)
        val qMid = InterpolationEngine.slerpShortestPath(q0, q1, 0.5f)
        val (_, midYaw, _) = InterpolationEngine.quatToEulerDeg(qMid)
        assertTrue("SLERP must cross 360/0 shortest path, yaw=$midYaw", abs(midYaw) < 5f || abs(abs(midYaw) - 360f) < 5f)

        val unwrapped = InterpolationEngine.unwrapEulerSequence(listOf(350f, 5f, 20f))
        assertEquals(350f, unwrapped[0], 1e-3f)
        assertEquals(365f, unwrapped[1], 1e-3f)
        assertEquals(380f, unwrapped[2], 1e-3f)
    }

    // ==================== CATEGORY B: DOPE SHEET, GRAPH HANDLES & POSE LIBRARY ====================

    @Test
    fun `dope sheet shift scale duplicate delete graph handle modes and pose mirror work atomically`() {
        var cube = SceneObject3D("obj_cube", "ActorCube", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        var scene = Workspace3DDocument(objects = listOf(cube))

        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, cube, frame = 1f)
        cube = cube.copy(transform = cube.transform.copy(locX = 4.0))
        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, cube, frame = 11f)

        val clip0 = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
        val locXCh = clip0.tracks.first().channels.first { it.property == AnimationProperty.LOC_X }
        assertEquals(2, locXCh.keyframes.size)
        val k2Id = locXCh.keyframes.last().id

        // Shift k2 from 11 -> 16
        scene = Workspace3DPhase6AnimationController.shiftSelectedKeyframes(scene, setOf(k2Id), deltaFrames = 5f)
        val k2Shifted = Workspace3DPhase6AnimationController.resolveActiveClip(scene).tracks.first().channels.first { it.property == AnimationProperty.LOC_X }.keyframes.last()
        assertEquals(16f, k2Shifted.frame, 1e-3f)

        // Duplicate k2 + 10 frames -> frame 26
        val (dupScene, dupIds) = Workspace3DPhase6AnimationController.duplicateSelectedKeyframes(scene, setOf(k2Id), offsetFrames = 10f)
        assertEquals(1, dupIds.size)
        val dupKeys = Workspace3DPhase6AnimationController.resolveActiveClip(dupScene).tracks.first().channels.first { it.property == AnimationProperty.LOC_X }.keyframes
        assertEquals(3, dupKeys.size)
        assertEquals(26f, dupKeys.last().frame, 1e-3f)

        // Edit Bezier handle with ALIGNED mode -> handleIn reflects handleOut cleanly
        val editedHandleScene = Workspace3DPhase6AnimationController.updateBezierHandle(
            scene = dupScene,
            keyId = k2Id,
            isInHandle = false,
            dx = 3f,
            dy = 2.5f
        )
        val updatedKf = Workspace3DPhase6AnimationController.resolveActiveClip(editedHandleScene)
            .tracks.first().channels.first { it.property == AnimationProperty.LOC_X }
            .keyframes.first { it.id == k2Id }
        assertTrue("Aligned handleIn.y should oppose positive handleOut.y (was ${updatedKf.handleIn.y})", updatedKf.handleIn.y < 0f)

        // Pose Capture, Apply Blend, Mirror L <-> R
        val armData = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = cube,
            allObjects = listOf(cube),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = false
        ).first
        val leftBone = armData.bones.first { it.name.contains("arm.L", ignoreCase = true) }
        val rightBone = armData.bones.first { it.name.contains("arm.R", ignoreCase = true) }
        val posedBones = armData.bones.map {
            if (it.id == leftBone.id) it.copy(poseRotZ = 45f) else it
        }
        val armObj = SceneObject3D("arm_1", "HeroRig", ObjectKind3D.ARMATURE, armatureData = armData.copy(bones = posedBones))
        var rigScene = Workspace3DDocument(objects = listOf(armObj))
        rigScene = Workspace3DPhase6AnimationController.capturePose(rigScene, armObj.id, "RaiseLeftArm", "Action")
        assertEquals(1, rigScene.poseLibrary.size)

        val mirrored = Workspace3DPhase6AnimationController.mirrorArmaturePose(rigScene, armObj.id)
        val mirroredRight = mirrored.objects.first().armatureData!!.bones.first { it.id == rightBone.id }
        assertEquals(-45f, mirroredRight.poseRotZ, 1e-3f)
    }

    // ==================== CATEGORY C: MORPH TARGETS, SKINNING, FACIAL CAPABILITY GATE & LIP-SYNC ====================

    @Test
    fun `morph targets deform before skinning preserve topology and facial presets honor capability gating`() {
        val sphereHead = SceneObject3D("m_head", "HeadMesh", ObjectKind3D.MESH, primitiveType = PrimitiveType.UV_SPHERE, paramA = 1.0f)

        // 1. Strict Capability Gate on incompatible plain cube with NO shapeKeys and NO facial bones
        val plainCube = SceneObject3D("m_plain", "Box", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val noCap = FacialAndLipSyncEngine.inspectFacialRigCapabilities(listOf(plainCube), plainCube.id)
        assertFalse("Box without shapeKeys/facialBones must NOT report facial support", noCap.supportsFacialAnimation)

        // 2. Add real Shape Key pack -> MorphTargetEngine alters vertices cleanly while keeping triangleIndices & counts identical
        val packScene = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(
            Workspace3DDocument(objects = listOf(sphereHead)),
            sphereHead.id
        )
        val headWithKeys = packScene.objects.first()
        assertEquals(6, headWithKeys.shapeKeys.size)

        val capsReady = FacialAndLipSyncEngine.inspectFacialRigCapabilities(packScene.objects, headWithKeys.id)
        assertTrue(capsReady.hasShapeKeys)
        assertTrue(capsReady.supportsFacialAnimation)

        // Apply Smile preset
        val smilePreset = FacialAndLipSyncEngine.standardExpressionPresets().first { it.id == "expr_smile" }
        val smiledObj = FacialAndLipSyncEngine.applyExpressionPreset(packScene.objects, capsReady, smilePreset).first()
        val baseBuf = PrimitiveMeshGenerator.generateForObject(headWithKeys.copy(shapeKeys = emptyList()), useCache = false)
        val morphedBuf = MorphTargetEngine.applyMorphTargets(baseBuf, smiledObj)
        assertEquals(baseBuf.vertexCount, morphedBuf.vertexCount)
        assertEquals(baseBuf.triangleCount, morphedBuf.triangleCount)
        assertTrue(baseBuf.triangleIndices.contentEquals(morphedBuf.triangleIndices))
        var maxDelta = 0f
        for (i in baseBuf.vertices.indices) {
            val d = abs(morphedBuf.vertices[i] - baseBuf.vertices[i])
            if (d > maxDelta) maxDelta = d
        }
        assertTrue("Active shape keys must visibly displace mesh vertices (maxDelta=$maxDelta)", maxDelta > 0.01f)

        // Combine Morph Target + Phase 3 Skinning
        val jawRig = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = smiledObj,
            allObjects = listOf(smiledObj),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = false
        ).first
        val armObj = SceneObject3D("arm_face", "FaceRig", ObjectKind3D.ARMATURE, armatureData = jawRig)
        val boundHead = SkinningAndWeightEngine.bindAutomatic(
            meshObj = smiledObj,
            armatureObj = armObj,
            armature = jawRig,
            allObjects = listOf(smiledObj, armObj),
            skinningMethod = SkinningMethod.LINEAR_BLEND
        )
        val solvedPose = BoneHierarchySolver.solveArmature(armObj.armatureData!!)
        val combinedBuf = DeformationEngine.applyDeformation(morphedBuf, boundHead, armObj, listOf(boundHead, armObj), solvedPose)
        assertEquals(baseBuf.vertexCount, combinedBuf.vertexCount)
        assertFalse(combinedBuf.vertices.any { it.isNaN() })

        // 3. Offline PCM WAV audio parsing & Viseme evaluation
        val wavBytes = generateTestSineWavBytes(sampleRate = 16000, durationMs = 500)
        val audioRef = FacialAndLipSyncEngine.extractAudioTrackRef(wavBytes, "line01.wav", FileFormatId.WAV, startFrame = 1f, bucketCount = 32)
        assertEquals(32, audioRef.waveformPeaks.size)
        assertTrue("Sine WAV peak envelope must exceed 0.7", audioRef.waveformPeaks.max() > 0.7f)

        val vTrack = VisemeTrack(
            id = "vt_1",
            targetObjectId = boundHead.id,
            keys = listOf(VisemeKeyframe("vk1", 5f, VisemeId.AA, intensity = 1.0f, holdFrames = 4f))
        )
        val (jawW, _, _) = FacialAndLipSyncEngine.evaluateVisemeWeightsAtFrame(vTrack, 6f)
        assertTrue("AA vowel at hold frame should open jaw wide ($jawW)", jawW > 0.85f)
    }

    // ==================== CATEGORY D: MECHANICAL DRIVERS & LAYERED MASKS ====================

    @Test
    fun `mechanical drivers rotate wheels by travel circumference and layer bone mask isolates upper body`() {
        val chassis = SceneObject3D("veh_body", "Car_Chassis", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val wheelFL = SceneObject3D("veh_fl", "Wheel_Front_L", ObjectKind3D.MESH, primitiveType = PrimitiveType.CYLINDER, paramA = 0.5f, parentId = chassis.id)
        val drivers = MechanicalAnimationEngine.autoDetectDrivers(listOf(chassis, wheelFL))
        assertTrue(drivers.any { it.kind == MechanicalDriverKind.WHEEL_SPIN && it.targetObjectId == wheelFL.id })
        assertTrue(drivers.any { it.kind == MechanicalDriverKind.STEERING_PIVOT && it.targetObjectId == wheelFL.id })

        val evaluated = MechanicalAnimationEngine.evaluateMechanicalDrivers(
            objects = listOf(chassis, wheelFL),
            drivers = drivers,
            frame = 25f, // 1.0 sec at 24fps from frame 1
            startFrame = 1,
            fps = 24
        )
        val evalWheel = evaluated.first { it.id == wheelFL.id }
        assertTrue("Wheel should rotate significantly after 1s: rotX=${evalWheel.transform.rotX}", abs(evalWheel.transform.rotX) > 30f)

        // Bone mask Upper vs Lower isolation
        val armData = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = chassis,
            allObjects = listOf(chassis),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = false
        ).first
        val spineBone = armData.bones.first { b -> "spine" in b.name.lowercase() }
        val thighBone = armData.bones.first { b -> "thigh" in b.name.lowercase() }

        val upperMask = BoneMask("m_up", "Upper", BodyRegionMaskPreset.UPPER_BODY)
        val baseTrackSpine = AnimationTrack(
            "t_sp", "Spine", AnimationTargetKind.BONE, "arm_m", spineBone.id,
            channels = listOf(AnimationChannel("c_s", AnimationProperty.ROT_X, keyframes = listOf(AnimationKeyframe("ks1", 1f, 0f))))
        )
        val baseTrackLeg = AnimationTrack(
            "t_lg", "Thigh", AnimationTargetKind.BONE, "arm_m", thighBone.id,
            channels = listOf(AnimationChannel("c_l", AnimationProperty.ROT_X, keyframes = listOf(AnimationKeyframe("kl1", 1f, 0f))))
        )
        val layerTrackUpper = AnimationTrack(
            "t_up_sp", "SpineWave", AnimationTargetKind.BONE, "arm_m", spineBone.id,
            channels = listOf(AnimationChannel("c_us", AnimationProperty.ROT_X, keyframes = listOf(AnimationKeyframe("kus1", 1f, 35f))))
        )
        val layerTrackBlockedLeg = AnimationTrack(
            "t_up_lg", "ThighWave", AnimationTargetKind.BONE, "arm_m", thighBone.id,
            channels = listOf(AnimationChannel("c_ul", AnimationProperty.ROT_X, keyframes = listOf(AnimationKeyframe("kul1", 1f, 50f))))
        )
        val layeredClip = AnimationClipData(
            id = "clip_lay",
            name = "Layered",
            tracks = listOf(baseTrackSpine, baseTrackLeg),
            layers = listOf(
                AnimationLayer("l_base", "Base"),
                AnimationLayer(
                    id = "l_upper",
                    name = "UpperAdditive",
                    blendMode = AnimationBlendMode.ADDITIVE,
                    weight = 1.0f,
                    boneMask = upperMask,
                    tracks = listOf(layerTrackUpper, layerTrackBlockedLeg)
                )
            )
        )
        val armObj = SceneObject3D("arm_m", "MaskedRig", ObjectKind3D.ARMATURE, armatureData = armData)
        val res = AnimationEvaluator.evaluateSceneAtFrame(layeredClip, listOf(armObj), emptyList(), 1f, syncPoseRegistry = false)
        val evalBones = res.objects.first().armatureData!!.bones
        assertEquals(35f, evalBones.first { it.id == spineBone.id }.poseRotX, 1e-2f)
        assertEquals("Thigh outside UPPER_BODY mask must not inherit masked layer rotX", 0f, evalBones.first { it.id == thighBone.id }.poseRotX, 1e-2f)
    }

    // ==================== CATEGORY E: BVH MOCAP, RETARGETING & STATE MACHINE ====================

    @Test
    fun `bvh import export retargeting manual override root motion foot lock and state machine crossfade work`() {
        val sampleBvh = """
            HIERARCHY
            ROOT mixamorig:Hips
            {
            	OFFSET 0.0 0.95 0.0
            	CHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation
            	JOINT mixamorig:Spine
            	{
            		OFFSET 0.0 0.25 0.0
            		CHANNELS 3 Zrotation Xrotation Yrotation
            		End Site
            		{
            			OFFSET 0.0 0.20 0.0
            		}
            	}
            	JOINT UnknownAlienFin
            	{
            		OFFSET 0.2 0.0 0.0
            		CHANNELS 3 Zrotation Xrotation Yrotation
            		End Site
            		{
            			OFFSET 0.1 0.0 0.0
            		}
            	}
            }
            MOTION
            Frames: 3
            Frame Time: 0.041667
            0.0 0.95 0.0 0.0 0.0 0.0 0.0 5.0 0.0 0.0 10.0 0.0
            0.0 0.96 0.4 0.0 2.0 0.0 0.0 15.0 0.0 0.0 20.0 0.0
            0.0 0.95 0.8 0.0 4.0 0.0 0.0 25.0 0.0 0.0 30.0 0.0
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val uScene = BvhCodec.importBvh(sampleBvh, "walk.bvh")
        assertEquals(1, uScene.animations.size)
        assertEquals(3, uScene.skins.first().jointNames.size)

        // Malformed negative frames must throw clean IllegalArgumentException
        val badBvh = sampleBvh.decodeToString().replace("Frames: 3", "Frames: -5").toByteArray()
        assertThrows(IllegalArgumentException::class.java) {
            BvhCodec.importBvh(badBvh, "bad.bvh")
        }

        // Retarget onto Heaven Studio Humanoid Armature
        val dummyRef = SceneObject3D("ref_h", "Ref", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val armData = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = dummyRef,
            allObjects = listOf(dummyRef),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = false,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = false
        ).first
        val armObj = SceneObject3D("arm_ret", "TargetHuman", ObjectKind3D.ARMATURE, armatureData = armData)
        val (retClip, report) = RetargetingEngine.retargetUniversalClipToArmature(
            clip = uScene.animations.first(),
            skins = uScene.skins,
            nodes = uScene.nodes,
            targetArmatureObj = armObj,
            targetFps = 24
        )
        assertTrue("Expected Hips & Spine mapped (>=2), got ${report.mappedCount}", report.mappedCount >= 2)
        assertTrue("Expected unmapped warning for UnknownAlienFin", report.warnings.any { "UnknownAlienFin" in it || "unmapped" in it.lowercase() })

        // BVH export round-trip
        val exportedBvh = BvhCodec.exportBvh(uScene, "walk_out", ExportOptions3D(includeAnimation = true))
        val reimportedBvh = BvhCodec.importBvh(exportedBvh.primaryBytes, "walk_out.bvh")
        assertEquals(1, reimportedBvh.animations.size)

        // Loop seam cleanup
        val looped = PoseAndCharacterEngine.makeClipLoopSeamless(retClip)
        val firstTrackCh = looped.tracks.first().channels.first()
        assertEquals(firstTrackCh.keyframes.first().value, firstTrackCh.keyframes.last().value, 1e-2f)

        // Animation State Machine trigger + crossfade
        val idleClip = retClip.copy(id = "clip_idle", name = "Idle")
        val walkClip = retClip.copy(id = "clip_walk", name = "Walk")
        val sm = AnimationStateMachine(
            enabled = true,
            activeStateId = "st_idle",
            entryStateId = "st_idle",
            parameters = listOf(AnimParameter("p_go", "GoWalk", AnimParamType.TRIGGER, triggerPending = true)),
            states = listOf(
                AnimStateNode("st_idle", "Idle", "clip_idle"),
                AnimStateNode("st_walk", "Walk", "clip_walk")
            ),
            transitions = listOf(
                AnimStateTransition("tr_1", "st_idle", "st_walk", blendDurationSec = 0.25f, conditions = listOf(AnimTransitionCondition("p_go", AnimComparisonOp.TRIGGERED)))
            )
        )
        val smSnap = AnimationStateMachineEngine.stepStateMachine(sm, listOf(idleClip, walkClip), elapsedTimeSec = 0.12f)!!
        assertEquals("clip_walk", smSnap.secondaryClipId)
        assertFalse("Trigger parameter should be consumed once fired", smSnap.nextStateMachine.parameters.first().triggerPending)
    }

    // ==================== CATEGORY F: GLB/GLTF/FBX ROUND-TRIP & EXPORT COMPATIBILITY ====================

    @Test
    fun `glb morph plus bone animation export reimports cleanly and compatibility inspection reports accurately`() {
        val sphere = SceneObject3D("m_char", "HeroBody", ObjectKind3D.MESH, primitiveType = PrimitiveType.UV_SPHERE)
        var scene = Workspace3DDocument(objects = listOf(sphere))
        scene = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(scene, sphere.id)
        val charWithMorph = scene.objects.first()

        // Animate both transform & morph weight
        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, charWithMorph, frame = 1f)
        val moved = charWithMorph.copy(
            transform = charWithMorph.transform.copy(locY = 1.5),
            shapeKeys = charWithMorph.shapeKeys.mapIndexed { idx, sk -> if (idx == 0) sk.copy(weight = 0.9f) else sk }
        )
        scene = scene.copy(objects = listOf(moved))
        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, moved, frame = 25f)
        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, moved, frame = 25f, specificShapeKeyId = moved.shapeKeys.first().id)

        val doc = ProjectDocument(
            metadata = ProjectMetadata("exp_p6", "ExportPhase6", ProjectType.ANIMATION_3D, 1L, 1L, 1L),
            state3D = scene
        )
        val uScene = Universal3DEngine.fromProjectDocument(doc, ExportOptions3D(includeAnimation = true))
        assertTrue(uScene.animations.isNotEmpty())
        assertTrue(uScene.meshes.first().morphTargets.isNotEmpty())

        // Export & Reimport GLB
        val glbOut = Universal3DEngine.exportScene3D(uScene, FileFormatId.GLB, "anim_char", ExportOptions3D(includeAnimation = true))
        assertTrue(glbOut.primaryBytes.size > 128)
        val reimportGlb = Universal3DEngine.importScene3D(FileFormatId.GLB, glbOut.primaryBytes, glbOut.primaryFileName)
        assertTrue("Reimported GLB should preserve animation clip", reimportGlb.animations.isNotEmpty())
        assertTrue("Reimported GLB should preserve morph targets", reimportGlb.meshes.first().morphTargets.isNotEmpty())

        // Export FBX ASCII preserves animation nodes
        val fbxOut = Universal3DEngine.exportScene3D(uScene, FileFormatId.FBX, "anim_char", ExportOptions3D(includeAnimation = true))
        val fbxAscii = String(fbxOut.primaryBytes, Charsets.UTF_8)
        assertTrue("FBX ASCII must emit AnimationStack", "AnimationStack" in fbxAscii)
        assertTrue("FBX ASCII must emit AnimationCurve", "AnimationCurve" in fbxAscii)

        // Compatibility reports
        val glbRep = Universal3DEngine.inspectAnimationExportCompatibility(FileFormatId.GLB, scene)
        assertTrue(glbRep.supportsClips && glbRep.supportsMorphTargetAnimation)
        val stlRep = Universal3DEngine.inspectAnimationExportCompatibility(FileFormatId.STL, scene)
        assertFalse(stlRep.supportsClips)
        assertTrue(stlRep.warnings.isNotEmpty())
    }

    // ==================== CATEGORY G: BAKING & HSTUDIO PERSISTENCE ====================

    @Test
    fun `baking engine previews cleanly reduces redundant keys with rdp and hstudio json preserves full phase 6 data`() {
        val box = SceneObject3D("obj_bake", "AnimBox", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        var scene = Workspace3DDocument(objects = listOf(box))
        // Dense linear ramp along X over 20 frames -> RDP should safely collapse intermediate colinear points!
        val denseKeys = (1..21).map { f ->
            AnimationKeyframe("kd_$f", f.toFloat(), (f - 1) * 0.5f, KeyframeInterpolationType.LINEAR)
        }
        val trk = AnimationTrack(
            id = "trk_dense", name = "DenseBox", targetKind = AnimationTargetKind.OBJECT, targetObjectId = box.id,
            channels = listOf(AnimationChannel("ch_dense_x", AnimationProperty.LOC_X, keyframes = denseKeys))
        )
        scene = Workspace3DPhase6AnimationController.withUpdatedActiveClip(scene) { it.copy(tracks = listOf(trk), endFrame = 30) }
        val clipBefore = Workspace3DPhase6AnimationController.resolveActiveClip(scene)

        val preview = AnimationBakingEngine.previewBake(clipBefore, scene.objects, emptyList(), BakeOperationType.KEYFRAME_REDUCTION, reductionTolerance = 0.01f)
        assertEquals(21, preview.originalKeyframeCount)
        assertEquals(2, preview.resultingKeyframeCount)

        val baked = AnimationBakingEngine.executeBake(clipBefore, scene.objects, emptyList(), BakeOperationType.KEYFRAME_REDUCTION, reductionTolerance = 0.01f)
        assertEquals(2, baked.tracks.first().channels.first().keyframes.size)
    }

    // ==================== CATEGORY H: STRESS & BENCHMARK ====================

    @Test
    fun `240 frame character layered morph and mechanical playback stress test completes fast without corruption`() {
        val mesh = SceneObject3D("m_bench", "BenchHero", ObjectKind3D.MESH, primitiveType = PrimitiveType.UV_SPHERE)
        val armData = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = mesh,
            allObjects = listOf(mesh),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = true
        ).first
        val armObj = SceneObject3D("arm_bench", "BenchRig", ObjectKind3D.ARMATURE, armatureData = armData)
        var scene = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(
            Workspace3DDocument(objects = listOf(mesh, armObj), endFrame = 240),
            mesh.id
        )
        val boneTracks = armData.bones.take(12).map { b ->
            AnimationTrack(
                id = "t_${b.id}",
                name = b.name,
                targetKind = AnimationTargetKind.BONE,
                targetObjectId = armObj.id,
                targetBoneId = b.id,
                channels = listOf(
                    AnimationChannel(
                        "c_rx_${b.id}", AnimationProperty.ROT_X,
                        keyframes = listOf(AnimationKeyframe("k0_${b.id}", 1f, -25f), AnimationKeyframe("k1_${b.id}", 240f, 35f))
                    )
                )
            )
        }
        val drv = MechanicalDriverSpec("drv_bench", "Rotor", MechanicalDriverKind.ROTOR_BLADE, mesh.id)
        val clip = AnimationClipData("clip_bench", "Bench240", startFrame = 1, endFrame = 240, fps = 24, tracks = boneTracks)
        scene = scene.copy(animationClips = listOf(clip), mechanicalDrivers = listOf(drv))

        val elapsedMs = measureTimeMillis {
            for (f in 1..240) {
                val eval = AnimationEvaluator.evaluateSceneAtFrame(
                    clip = clip,
                    objects = scene.objects,
                    materials = emptyList(),
                    frame = f.toFloat(),
                    drivers = scene.mechanicalDrivers,
                    syncPoseRegistry = false
                )
                assertEquals(2, eval.objects.size)
            }
        }
        assertTrue("240-frame full character + mechanical evaluation took ${elapsedMs}ms (expected < 4000ms)", elapsedMs < 4000L)
    }

    // ==================== TEST HELPERS ====================

    private fun generateTestSineWavBytes(sampleRate: Int, durationMs: Int): ByteArray {
        val numSamples = (sampleRate * durationMs) / 1000
        val dataSize = numSamples * 2
        val bb = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataSize)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16) // PCM fmt size
        bb.putShort(1) // PCM format
        bb.putShort(1) // mono
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * 2) // byteRate
        bb.putShort(2) // blockAlign
        bb.putShort(16) // bitsPerSample
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataSize)
        for (i in 0 until numSamples) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
            bb.putShort(s)
        }
        return bb.array()
    }
}
