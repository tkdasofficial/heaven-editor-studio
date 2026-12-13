package com.heaven.editor.studio.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.*
import com.heaven.editor.studio.android.engine3d.animation.*
import com.heaven.editor.studio.android.engine3d.materials.*
import com.heaven.editor.studio.android.engine3d.rigging.*
import com.heaven.editor.studio.android.engine3d.textures.*
import com.heaven.editor.studio.android.engine3d.uv.*
import com.heaven.editor.studio.android.io.*
import com.heaven.editor.studio.android.io.codecs3d.BvhCodec
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import com.heaven.editor.studio.android.ui.viewmodel.AppViewModel
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DPhase6AnimationController
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FullPipelineAuditAndFixesTest {

    @Test
    fun `catmull clark subdivision preserves remapped edge creases without corrupting low edge point indices`() {
        val cubeObj = SceneObject3D("c_crease", "CreasedCube", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val cubeMesh = EditableMesh.fromSceneObject(cubeObj)
        // Edge (0, 1) on an 8-vertex cube: after Step 1 (6 facePts) and Step 2 (12 edgePts),
        // early edge point indices (6, 7) are < 8 (vertRemap.size), which previously broke edgeCreases!
        val origEdge = EditableMesh.edgeKey(0, 1)
        cubeMesh.edgeCreases[origEdge] = 1.0f

        val sub = MeshEditingEngine.subdivideCatmullClark(cubeMesh, levels = 1)
        assertTrue("Creased edges should survive subdivision", sub.edgeCreases.isNotEmpty())

        // Every crease key in `sub` must correspond to an actual topological edge of `sub`
        val topoEdges = sub.buildEdgeToFaces().keys
        for ((ek, w) in sub.edgeCreases) {
            assertTrue("Subdivided crease weight should be positive (was $w)", w > 0.05f)
            assertTrue("Remapped crease edge $ek must exist in subdivided topology edges", ek in topoEdges)
        }
    }

    @Test
    fun `ik to fk animation bake captures solved ik bone rotations and reproduces end effector position`() {
        val armBoneUpper = Bone3D(
            id = "b_upper",
            name = "upper_arm.L",
            parentId = null,
            headX = 0f, headY = 1.0f, headZ = 0f,
            tailX = 0.5f, tailY = 1.0f, tailZ = 0f
        )
        val armBoneLower = Bone3D(
            id = "b_lower",
            name = "forearm.L",
            parentId = armBoneUpper.id,
            connectedToParent = true,
            headX = 0.5f, headY = 1.0f, headZ = 0f,
            tailX = 1.0f, tailY = 1.0f, tailZ = 0f,
            useIk = true,
            ikTargetBoneId = "b_target",
            ikChainLength = 2,
            ikFkBlend = 1.0f
        )
        val ikTarget = Bone3D(
            id = "b_target",
            name = "ik_hand.L",
            parentId = null,
            isDeformBone = false,
            isControlBone = true,
            headX = 1.0f, headY = 1.0f, headZ = 0f,
            tailX = 1.0f, tailY = 1.15f, tailZ = 0f
        )
        val armData = ArmatureData(
            profile = SkeletonProfile.HUMAN,
            bones = listOf(armBoneUpper, armBoneLower, ikTarget)
        )
        val armObj = SceneObject3D("arm_ik", "IkArm", ObjectKind3D.ARMATURE, armatureData = armData)

        // Animate the IK target bone lifting/bending toward (0.45, 1.55, 0.35), while bone poseRot* remain 0 in FK!
        val targetTrack = AnimationTrack(
            id = "trk_tgt",
            name = "IK Target Move",
            targetKind = AnimationTargetKind.BONE,
            targetObjectId = armObj.id,
            targetBoneId = ikTarget.id,
            channels = listOf(
                AnimationChannel("c_x", AnimationProperty.LOC_X, keyframes = listOf(AnimationKeyframe("kx1", 1f, -0.55f), AnimationKeyframe("kx2", 5f, -0.55f))),
                AnimationChannel("c_y", AnimationProperty.LOC_Y, keyframes = listOf(AnimationKeyframe("ky1", 1f, 0.55f), AnimationKeyframe("ky2", 5f, 0.55f))),
                AnimationChannel("c_z", AnimationProperty.LOC_Z, keyframes = listOf(AnimationKeyframe("kz1", 1f, 0.35f), AnimationKeyframe("kz2", 5f, 0.35f)))
            )
        )
        val ikClip = AnimationClipData("clip_ik", "IkTest", startFrame = 1, endFrame = 5, fps = 24, tracks = listOf(targetTrack))

        // Evaluate IK at frame 3
        val evalIk = AnimationEvaluator.evaluateSceneAtFrame(ikClip, listOf(armObj), emptyList(), 3f, syncPoseRegistry = false)
        val solvedIk = BoneHierarchySolver.solveArmature(evalIk.objects.first().armatureData!!)
        val ikTip = solvedIk.poseTails[armBoneLower.id]!!

        // Bake IK -> FK
        val fkClip = AnimationBakingEngine.executeBake(ikClip, listOf(armObj), emptyList(), BakeOperationType.IK_TO_FK)
        val upperTrack = fkClip.tracks.first { it.targetBoneId == armBoneUpper.id }
        val lowerTrack = fkClip.tracks.first { it.targetBoneId == armBoneLower.id }
        val upperMaxRot = upperTrack.channels
            .filter { it.property in setOf(AnimationProperty.ROT_X, AnimationProperty.ROT_Y, AnimationProperty.ROT_Z) }
            .flatMap { it.keyframes }
            .maxOf { abs(it.value) }
        val lowerMaxRot = lowerTrack.channels
            .filter { it.property in setOf(AnimationProperty.ROT_X, AnimationProperty.ROT_Y, AnimationProperty.ROT_Z) }
            .flatMap { it.keyframes }
            .maxOf { abs(it.value) }

        assertTrue("IK_TO_FK must extract non-zero upper rotation (was $upperMaxRot)", upperMaxRot > 1.0f)
        assertTrue("IK_TO_FK must extract non-zero lower rotation (was $lowerMaxRot)", lowerMaxRot > 1.0f)

        // Disable IK on the armature entirely so ONLY pure FK tracks drive the pose
        val fkOnlyArmObj = armObj.copy(
            armatureData = armData.copy(bones = armData.bones.map { it.copy(useIk = false, ikTargetBoneId = null, ikFkBlend = 0f) })
        )
        val evalFk = AnimationEvaluator.evaluateSceneAtFrame(fkClip, listOf(fkOnlyArmObj), emptyList(), 3f, syncPoseRegistry = false)
        val solvedFk = BoneHierarchySolver.solveArmature(evalFk.objects.first().armatureData!!)
        val fkTip = solvedFk.poseTails[armBoneLower.id]!!

        val dx = ikTip.x - fkTip.x
        val dy = ikTip.y - fkTip.y
        val dz = ikTip.z - fkTip.z
        val tipErr = sqrt(dx * dx + dy * dy + dz * dz)
        assertTrue("FK-baked end-effector tip must match solved IK tip closely (err=$tipErr, ik=$ikTip, fk=$fkTip)", tipErr < 0.03f)
    }

    @Test
    fun `app view model resolves bvh catalog export id correctly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = AppViewModel(app)
        assertEquals(FileFormatId.BVH, vm.resolveExportFormatId("bvh"))
        assertEquals(FileFormatId.GLB, vm.resolveExportFormatId("glb"))
        assertEquals(FileFormatId.HSTUDIO, vm.resolveExportFormatId("hstudio"))
    }

    @Test
    fun `full 3d production pipeline all 4 rigging modes uv pbr paint bake animation and persistence work end to end`() {
        // 1. Start with humanoid mesh + Phase 2 modeling edit (subdivision + smooth)
        val baseObj = SceneObject3D(
            id = "mesh_hero",
            name = "HeroMesh",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CAPSULE,
            paramA = 0.35f,
            paramB = 12,
            transform = Transform3D(locY = 1.0, scaleY = 1.6)
        )
        val baseMesh = EditableMesh.fromSceneObject(baseObj)
        val editedMesh = MeshEditingEngine.subdivideCatmullClark(baseMesh, levels = 1)
        val editedObj = baseObj.copy(customMesh = editedMesh.toCustomMeshData("mesh_hero_subdiv"))
        assertTrue(editedMesh.faces.size > baseMesh.faces.size)

        // 2. Verify all 4 skeleton + rigging combinations cleanly:
        // (1) Auto Skeleton + Auto Rigging
        val (autoArmData, _) = SkeletonGenerationEngine.generateAutomaticSkeleton(
            selectedObject = editedObj,
            allObjects = listOf(editedObj),
            requestedProfile = SkeletonProfile.HUMAN,
            includeFacialBones = true,
            includeFingers = false,
            includeTwistBones = false,
            includeIkControls = true
        )
        val autoArmObj = SceneObject3D("arm_auto", "AutoArm", ObjectKind3D.ARMATURE, armatureData = autoArmData)
        val boundAutoAuto = SkinningAndWeightEngine.bindAutomatic(editedObj, autoArmObj, autoArmData, listOf(editedObj, autoArmObj))
        assertTrue(boundAutoAuto.rigBinding?.isBound == true)
        assertTrue(boundAutoAuto.rigBinding!!.vertexGroups.any { it.weights.isNotEmpty() })

        // (2) Auto Skeleton + Manual Rigging (manual vertex weight painting + normalization)
        val manualEmpty = SkinningAndWeightEngine.bindManualEmpty(editedObj, autoArmObj, autoArmData)
        val primaryBone = autoArmData.bones.first { it.isDeformBone }
        val manualRestVerts = manualEmpty.rigBinding!!.restVertices!!
        val paintedBinding = SkinningAndWeightEngine.paintBrushStroke(
            binding = manualEmpty.rigBinding!!,
            vertices = manualRestVerts,
            triangleIndices = PrimitiveMeshGenerator.generateForObject(editedObj, useCache = false).triangleIndices,
            meshWorldMatrix = BoneHierarchySolver.objectWorldMatrix(editedObj, listOf(editedObj)),
            brushCenterWorld = Vec3(0f, 1.0f, 0f),
            brushRadius = 3.0f,
            boneId = primaryBone.id,
            boneName = primaryBone.name,
            tool = WeightPaintTool.ADD,
            strength = 0.85f
        )
        val normBinding = SkinningAndWeightEngine.normalizeAllWeights(paintedBinding, manualRestVerts.size / 3)
        val boundAutoManual = manualEmpty.copy(rigBinding = normBinding)
        assertEquals(RigWorkflowMode.MANUAL, boundAutoManual.rigBinding?.workflowMode)
        assertTrue(boundAutoManual.rigBinding!!.vertexGroups.any { it.weights.isNotEmpty() })

        // (3) Manual Skeleton + Auto Rigging
        var manArm = ArmatureData(profile = SkeletonProfile.CUSTOM)
        manArm = ManualSkeletonEditor.addBone(manArm, name = "Root", head = Vec3(0f, 0.2f, 0f), tail = Vec3(0f, 1.0f, 0f))
        manArm = ManualSkeletonEditor.extrudeBoneChain(manArm, manArm.activeBoneId, dx = 0f, dy = 0.8f, dz = 0f, segments = 1)
        val manArmObj = SceneObject3D("arm_man", "ManualArm", ObjectKind3D.ARMATURE, armatureData = manArm)
        val boundManAuto = SkinningAndWeightEngine.bindAutomatic(editedObj, manArmObj, manArm, listOf(editedObj, manArmObj))
        val valReport = RigValidationEngine.validateRig(manArmObj, listOf(boundManAuto, manArmObj))
        assertTrue("Manual rig validation should pass without errors: ${valReport.issues}", valReport.isRigReady)

        // (4) Manual Skeleton + Manual Rigging + Dual-Quaternion Deformation Check
        val manManualEmpty = SkinningAndWeightEngine.bindManualEmpty(editedObj, manArmObj, manArm, SkinningMethod.DUAL_QUATERNION)
        val manBone = manArm.bones.last()
        val manRestVerts = manManualEmpty.rigBinding!!.restVertices!!
        val manManualBinding = SkinningAndWeightEngine.paintBrushStroke(
            binding = manManualEmpty.rigBinding!!,
            vertices = manRestVerts,
            triangleIndices = PrimitiveMeshGenerator.generateForObject(editedObj, useCache = false).triangleIndices,
            meshWorldMatrix = BoneHierarchySolver.objectWorldMatrix(editedObj, listOf(editedObj)),
            brushCenterWorld = Vec3(0f, 1.2f, 0f),
            brushRadius = 4.0f,
            boneId = manBone.id,
            boneName = manBone.name,
            tool = WeightPaintTool.REPLACE,
            strength = 1.0f
        )
        val boundManManual = manManualEmpty.copy(
            rigBinding = SkinningAndWeightEngine.normalizeAllWeights(manManualBinding, manRestVerts.size / 3)
        )
        val posedManArm = manArm.copy(bones = manArm.bones.map { if (it.id == manBone.id) it.copy(poseRotZ = 35f) else it })
        val solvedMan = BoneHierarchySolver.solveArmature(posedManArm)
        val restGeo = PrimitiveMeshGenerator.generateForObject(boundManManual.copy(rigBinding = null), useCache = false)
        val deformedGeo = DeformationEngine.applyDeformation(restGeo, boundManManual, manArmObj.copy(armatureData = posedManArm), listOf(boundManManual, manArmObj), solvedMan)
        assertFalse(deformedGeo.vertices.contentEquals(restGeo.vertices))

        // 3. Phase 4 UV Unwrap + Pack
        val ensuredUv = UVMappingEngine.ensureUvData(editedMesh, editedObj.uvData)
        val (unwrappedMap, nextSeams) = AutomaticUVUnwrapper.unwrap(editedMesh, ensuredUv, UvUnwrapMethod.SMART_UV_PROJECT)
        val packed = UVPackingEngine.packIslands(editedMesh, unwrappedMap, UvPackingSettings(textureResolution = 512))
        assertTrue(packed.packedIslandCount >= 1)
        val uvReadyMeshObj = boundAutoAuto.copy(
            uvData = ensuredUv.copy(
                maps = listOf(packed.uvMap),
                activeMapId = packed.uvMap.id,
                seamEdges = nextSeams
            )
        )

        // 4. Phase 5 PBR Material + Procedural Texture + Texture Bake + Surface Paint + Shader Node Compile
        val metalPreset = MaterialPresetsAndWorkflows.builtInPresets.first { it.id == "preset_gold" }
        var mat = MaterialPresetsAndWorkflows.createMaterialFromPreset(metalPreset, existingId = "mat_hero")
        val procTex = ProceduralTextureGenerator.generateFromRecipe(
            name = "GoldNoise",
            width = 64,
            height = 64,
            channelHint = TextureMapChannel.BASE_COLOR,
            recipe = ProceduralTextureRecipe(ProceduralPatternType.PERLIN_FBM)
        )
        val paintedOutcome = TexturePaintingEngine.paintOnTexture2D(
            texture = procTex,
            uStart = 0.2f, vStart = 0.2f, uEnd = 0.8f, vEnd = 0.8f,
            settings = TexturePaintSettings(activeTool = PaintBrushTool.PAINT_BRUSH, colorArgb = 0xFFFF0000, sizePx = 10f)
        )
        mat = mat.copy(
            textureBindings = mapOf(TextureMapChannel.BASE_COLOR to TextureMapSlotBinding(TextureMapChannel.BASE_COLOR, paintedOutcome.updatedTexture.id)),
            shaderGraph = ShaderNodeEngine.createDefaultPrincipledGraph(mat),
            useShaderGraph = true
        )
        val compiledGraphTextures = ShaderNodeEngine.compileGraphToPbrTextures(mat.shaderGraph!!, mapOf(paintedOutcome.updatedTexture.id to paintedOutcome.updatedTexture), resolution = 64)
        assertTrue(compiledGraphTextures.containsKey(TextureMapChannel.BASE_COLOR))

        val matMeshObj = uvReadyMeshObj.copy(materialId = mat.id)
        val bakeResult = TextureBakingEngine.bakeTexturesForObject(
            obj = matMeshObj,
            materialsById = mapOf(mat.id to mat),
            texturesById = mapOf(paintedOutcome.updatedTexture.id to paintedOutcome.updatedTexture),
            settings = TextureBakeSettings(selectedChannels = setOf(BakeTargetChannel.BASE_COLOR, BakeTargetChannel.NORMAL), resolution = 64)
        )
        assertEquals(2, bakeResult.bakedTextures.size)

        // 5. Phase 6 Animation (Keyframes + Shape Keys + Evaluator) + Persistence + Export/Import
        var scene = Workspace3DDocument(
            objects = listOf(matMeshObj, autoArmObj),
            materials = listOf(mat),
            textures = listOf(paintedOutcome.updatedTexture) + bakeResult.bakedTextures.values
        )
        scene = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(scene, matMeshObj.id)
        val spineBone = autoArmData.bones.first { "spine" in it.name.lowercase() }
        val clip = AnimationClipData(
            id = "clip_full",
            name = "FullCycle",
            startFrame = 1,
            endFrame = 24,
            fps = 24,
            tracks = listOf(
                AnimationTrack(
                    id = "trk_spine",
                    name = "SpineMove",
                    targetKind = AnimationTargetKind.BONE,
                    targetObjectId = autoArmObj.id,
                    targetBoneId = spineBone.id,
                    channels = listOf(
                        AnimationChannel("c_sp_x", AnimationProperty.ROT_X, keyframes = listOf(AnimationKeyframe("k1", 1f, 0f), AnimationKeyframe("k2", 24f, 25f)))
                    )
                )
            )
        )
        scene = scene.copy(animationClips = listOf(clip), activeClipId = clip.id)
        val evalMid = AnimationEvaluator.evaluateSceneAtFrame(clip, scene.objects, scene.materials, 12.5f, syncPoseRegistry = false)
        val midRot = evalMid.objects.first { it.id == autoArmObj.id }.armatureData!!.bones.first { it.id == spineBone.id }.poseRotX
        assertEquals(12.5f, midRot, 0.25f)

        // Save/Reload via ProjectJsonCodec (.hstudio)
        val projectDoc = ProjectDocument(
            metadata = ProjectMetadata("proj_e2e", "FullPipelineHero", ProjectType.ANIMATION_3D, 100L, 200L, 1L),
            state3D = scene
        )
        val encodedHstudio = ProjectJsonCodec.encode(projectDoc)
        val decodedProject = ProjectJsonCodec.decode(encodedHstudio)
        assertEquals("FullPipelineHero", decodedProject.metadata.name)
        assertEquals(scene.objects.size, decodedProject.state3D.objects.size)
        assertEquals(scene.materials.size, decodedProject.state3D.materials.size)
        assertEquals(scene.animationClips.size, decodedProject.state3D.animationClips.size)

        // Export & Reimport GLB + BVH via Universal3DEngine
        val uScene = Universal3DEngine.fromProjectDocument(decodedProject, ExportOptions3D(includeMaterials = true, includeTextures = true, includeAnimation = true))
        val glbExport = Universal3DEngine.exportScene3D(uScene, FileFormatId.GLB, "hero_e2e", ExportOptions3D(includeMaterials = true, includeTextures = true, includeAnimation = true))
        val glbReimport = Universal3DEngine.importScene3D(FileFormatId.GLB, glbExport.primaryBytes, glbExport.primaryFileName)
        assertTrue(glbReimport.meshes.isNotEmpty())
        assertTrue(glbReimport.animations.isNotEmpty())
        assertTrue(glbReimport.skins.isNotEmpty())

        val bvhExport = Universal3DEngine.exportScene3D(uScene, FileFormatId.BVH, "hero_mocap", ExportOptions3D(includeAnimation = true))
        val bvhReimport = BvhCodec.importBvh(bvhExport.primaryBytes, bvhExport.primaryFileName)
        assertTrue(bvhReimport.animations.isNotEmpty())
    }
}
