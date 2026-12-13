package com.heaven.editor.studio.android

import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.Vec3d
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.textures.*
import com.heaven.editor.studio.android.engine3d.uv.UVMappingEngine
import com.heaven.editor.studio.android.io.FileFormatId
import com.heaven.editor.studio.android.io.codecs3d.GltfGlbCodec
import com.heaven.editor.studio.android.io.codecs3d.ObjMtlCodec
import com.heaven.editor.studio.android.io.codecs3d.Universal3DEngine
import org.junit.Assert.*
import org.junit.Test

class Phase5PaintBakeAndIoTest {

    @Test
    fun `2D and 3D raycast painting with symmetry seam bleed and tile-patch undo redo works cleanly`() {
        var cube = SceneObject3D("cube_paint", "PaintCube", ObjectKind3D.MESH, primitiveType = PrimitiveType.CUBE)
        val mesh = EditableMesh.fromSceneObject(cube)
        cube = cube.copy(uvData = UVMappingEngine.ensureUvData(mesh, null))

        val tex = TextureAssetManager.createBlankTexture("PaintMap", 128, 128, 0xFFFFFFFF.toInt())
        val undoStack = TexturePaintUndoStack()

        // 1. 3D raycast paint dead-center on viewport looking at cube at origin
        val cam = Camera3DState(targetX = 0.0, targetY = 0.0, targetZ = 0.0, yawDeg = 35f, pitchDeg = 20f, distance = 5.0)
        val settings = TexturePaintSettings(
            activeTool = PaintBrushTool.PAINT_BRUSH,
            sizePx = 18f,
            opacity = 1.0f,
            colorArgb = 0xFFEF4444,
            symmetryX = true,
            seamBleedPx = 3
        )
        val outcome3D = TexturePaintingEngine.paintOnMeshSurface(
            obj = cube,
            allObjects = listOf(cube),
            texture = tex,
            cam = cam,
            origin = Vec3d(0.0, 0.0, 0.0),
            maxRenderDist = 5000.0,
            pointerX = 400f,
            pointerY = 200f,
            prevPointerX = null,
            prevPointerY = null,
            viewW = 800f,
            viewH = 400f,
            settings = settings
        )
        assertNotNull("Raycast against centered cube should hit UV surface", outcome3D)
        val painted3D = outcome3D!!.updatedTexture
        assertTrue("3D paint must modify pixels", painted3D.flattenedArgb.any { it != 0xFFFFFFFF.toInt() })
        outcome3D.patch?.let { undoStack.recordPatch(it) }

        // Test tile-patch undo & redo
        val undoneList = undoStack.popUndo(listOf(painted3D))
        assertNotNull(undoneList)
        assertTrue("Undone texture should revert painted pixels to white", undoneList!!.first().flattenedArgb.all { it == 0xFFFFFFFF.toInt() })
        val redoneList = undoStack.popRedo(undoneList)
        assertNotNull(redoneList)
        assertTrue("Redone texture should restore painted pixels", redoneList!!.first().flattenedArgb.any { it != 0xFFFFFFFF.toInt() })

        // Test all 13 PaintBrushTools on 2D canvas without crashing
        var rolling = painted3D
        for (tool in PaintBrushTool.entries) {
            val out2d = TexturePaintingEngine.paintOnTexture2D(
                texture = rolling,
                uStart = 0.25f,
                vStart = 0.25f,
                uEnd = 0.65f,
                vEnd = 0.65f,
                settings = settings.copy(activeTool = tool, cloneSourceSet = true)
            )
            rolling = out2d.updatedTexture
        }
        assertEquals(128 * 128, rolling.flattenedArgb.size)
    }

    @Test
    fun `texture baking produces Normal AO Albedo Roughness Metallic Height Combined with dilation and ORM`() {
        var lowSphere = SceneObject3D("low_sph", "LowSphere", ObjectKind3D.MESH, primitiveType = PrimitiveType.UV_SPHERE, paramA = 1.0f)
        lowSphere = lowSphere.copy(uvData = UVMappingEngine.ensureUvData(EditableMesh.fromSceneObject(lowSphere), null))
        val highSphere = SceneObject3D("high_sph", "HighSphere", ObjectKind3D.MESH, primitiveType = PrimitiveType.ICOSPHERE, paramA = 1.08f, extraSubdivisions = 1)

        val mat = MaterialSlot3D("mat_bake", "BakeMat", baseColorArgb = 0xFF22C55E, metallic = 0.4f, roughness = 0.35f)
        lowSphere = lowSphere.copy(materialId = mat.id)

        val bakeSettings = TextureBakeSettings(
            selectedChannels = BakeTargetChannel.entries.toSet(),
            resolution = 64,
            dilationMarginPx = 4,
            samples = 4,
            rayDistance = 0.35f,
            highPolySourceObjectId = highSphere.id,
            normalSpace = NormalBakeSpace.TANGENT,
            packOrmTexture = true
        )

        val result = TextureBakingEngine.bakeTexturesForObject(
            obj = lowSphere,
            materialsById = mapOf(mat.id to mat),
            texturesById = emptyMap(),
            settings = bakeSettings,
            highPolySource = highSphere
        )
        assertEquals(BakeTargetChannel.entries.size, result.bakedTextures.size)
        assertNotNull(result.packedOrmTexture)
        assertEquals(64 * 64, result.bakedTextures[BakeTargetChannel.NORMAL]!!.flattenedArgb.size)
        assertEquals(64 * 64, result.bakedTextures[BakeTargetChannel.AMBIENT_OCCLUSION]!!.flattenedArgb.size)
    }

    @Test
    fun `GLB glTF and OBJ MTL round-trip preserve PBR materials embedded textures and per-face slots`() {
        val texAlb = ProceduralTextureGenerator.generateFromRecipe("WoodAlb", 32, 32, TextureMapChannel.BASE_COLOR, ProceduralTextureRecipe(ProceduralPatternType.WOOD_GRAIN))
        val texNorm = ProceduralTextureGenerator.generateNormalFromHeight(texAlb)
        val matA = MaterialSlot3D(
            id = "mat_a",
            name = "OakWood",
            baseColorArgb = 0xFF8B5A2B,
            metallic = 0.0f,
            roughness = 0.65f,
            clearcoat = 0.45f,
            sheen = 0.2f,
            ior = 1.48f,
            textureBindings = mapOf(
                TextureMapChannel.BASE_COLOR to TextureMapSlotBinding(TextureMapChannel.BASE_COLOR, texAlb.id),
                TextureMapChannel.NORMAL to TextureMapSlotBinding(TextureMapChannel.NORMAL, texNorm.id)
            ),
            shaderGraph = ShaderNodeEngine.createDefaultPrincipledGraph(MaterialSlot3D("mat_a", "OakWood")),
            useShaderGraph = true
        )
        val matB = MaterialSlot3D("mat_b", "ChromeTrim", baseColorArgb = 0xFFE5E7EB, metallic = 1.0f, roughness = 0.08f)

        val cube = SceneObject3D(
            id = "obj_pbr",
            name = "Chest",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE,
            materialId = matA.id,
            materialIds = listOf(matA.id, matB.id),
            faceMaterialIndices = IntArray(6) { if (it < 4) 0 else 1 }
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p_pbr", "PBR Roundtrip", ProjectType.MODELING_3D, 1L, 1L, 1L),
            state3D = Workspace3DDocument(
                objects = listOf(cube),
                materials = listOf(matA, matB),
                textures = listOf(texAlb, texNorm),
                materialPreviewChannel = MaterialPreviewChannel.NORMAL
            )
        )

        // 1. GLB binary export + re-import preserves textures & PBR materials
        val uniScene = Universal3DEngine.fromProjectDocument(doc)
        val glbOut = GltfGlbCodec.exportGltfOrGlb(uniScene, "chest", FileFormatId.GLB)
        assertTrue(glbOut.primaryBytes.size > 128)
        val glbIn = GltfGlbCodec.importGlb(glbOut.primaryBytes, "chest.glb")
        assertTrue("GLB import should recover textures", glbIn.textures.isNotEmpty())
        assertTrue("GLB import should recover materials", glbIn.materials.isNotEmpty())

        // 3. OBJ + MTL export emits companion PNG & PBR MTL tags
        val objOut = ObjMtlCodec.exportObj(uniScene, "chest")
        assertTrue(objOut.companionFiles.keys.any { it.endsWith(".mtl") })
        assertTrue(objOut.companionFiles.keys.any { it.endsWith(".png") })
        val objText = String(objOut.primaryBytes)
        assertTrue("OBJ should emit usemtl directives for multi-material", objText.contains("usemtl"))

        // 4. Export compatibility report
        val glbReport = Universal3DEngine.inspectMaterialExportCompatibility(FileFormatId.GLB, doc.state3D)
        val stlReport = Universal3DEngine.inspectMaterialExportCompatibility(FileFormatId.STL, doc.state3D)
        assertTrue(glbReport.supportsEmbeddedTextures)
        assertFalse(stlReport.supportsPbrMetallicRoughness)
        assertTrue(stlReport.warnings.isNotEmpty())
    }
}
