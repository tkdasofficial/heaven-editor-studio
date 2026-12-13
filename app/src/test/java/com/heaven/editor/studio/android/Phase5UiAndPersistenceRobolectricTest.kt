package com.heaven.editor.studio.android

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.data.local.SettingsRepository
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.materials.ShaderNodeEngine
import com.heaven.editor.studio.android.engine3d.textures.ProceduralTextureGenerator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class Phase5UiAndPersistenceRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `offline user material library persists saved MaterialLibraryTemplates in SettingsRepository`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(ctx)
        val tpl = MaterialLibraryTemplate(
            id = "tpl_test_gold",
            name = "Custom Anodized Gold",
            category = MaterialPresetCategory.CUSTOM,
            material = MaterialSlot3D("mat_gold_1", "Custom Anodized Gold", baseColorArgb = 0xFFD4AF37, metallic = 1.0f, roughness = 0.14f)
        )
        repo.saveUserMaterialTemplates(listOf(tpl))
        val loaded = repo.userMaterialTemplatesFlow.first()
        assertEquals(1, loaded.size)
        assertEquals("Custom Anodized Gold", loaded.first().name)
        assertEquals(1.0f, loaded.first().material.metallic, 1e-4f)
    }

    @Test
    fun `hstudio ProjectJsonCodec and ShaderNodeEngine JSON round-trip preserve PBR materials textures and node graphs`() {
        val texAlb = ProceduralTextureGenerator.generateFromRecipe("WoodAlb", 32, 32, TextureMapChannel.BASE_COLOR, ProceduralTextureRecipe(ProceduralPatternType.WOOD_GRAIN))
        val texNorm = ProceduralTextureGenerator.generateNormalFromHeight(texAlb)
        var graph = ShaderNodeEngine.createDefaultPrincipledGraph(MaterialSlot3D("mat_a", "OakWood"))
        val (g1, vorNode) = ShaderNodeEngine.addNode(graph, ShaderNodeType.VORONOI_TEXTURE, 100f, 300f)
        val (g2, mathNode) = ShaderNodeEngine.addNode(g1, ShaderNodeType.MATH, 260f, 300f)
        graph = ShaderNodeEngine.connectNodes(g2, vorNode.id, "Distance", mathNode.id, "A")
        val (_, dupIds) = ShaderNodeEngine.duplicateNodes(graph, setOf(vorNode.id))
        val gGrouped = ShaderNodeEngine.groupNodes(graph, dupIds, "NoiseGroup")
        val decodedGraph = ShaderNodeEngine.decodeGraphJson(ShaderNodeEngine.encodeGraphJson(gGrouped))
        assertEquals(gGrouped.nodes.size, decodedGraph.nodes.size)
        assertEquals(gGrouped.links.size, decodedGraph.links.size)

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
            shaderGraph = decodedGraph,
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
        val decDoc = ProjectJsonCodec.decode(ProjectJsonCodec.encode(doc))
        assertEquals(2, decDoc.state3D.materials.size)
        assertEquals(2, decDoc.state3D.textures.size)
        assertEquals(MaterialPreviewChannel.NORMAL, decDoc.state3D.materialPreviewChannel)
        assertNotNull(decDoc.state3D.materials.first().shaderGraph)
        assertEquals(0.45f, decDoc.state3D.materials.first().clearcoat, 1e-4f)
    }

    @Test
    fun `phase 5 material studio shader node editor texture paint and bake CUJ in landscape`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Phase5 Materials CUJ",
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "left_panel_toggle"
        )

        // Add Cube mesh
        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_object_creation").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_sub_primitives").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_primitive_cube").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_add_primitive").performClick()
        composeTestRule.waitForIdle()

        // Navigate back to Left Main Menu and open Material Studio
        repeat(3) {
            composeTestRule.onNodeWithTag("left_panel_back").performClick()
            composeTestRule.waitForIdle()
        }
        composeTestRule.onNodeWithTag("left_cat_material_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_material_studio").assertExists()

        // Apply Gold preset
        composeTestRule.onNodeWithTag("mat_preset_preset_gold").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Open Shader Node Editor from Material Studio
        composeTestRule.onNodeWithTag("mat_studio_nodes_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("shader_node_editor_overlay").assertExists()
        composeTestRule.onNodeWithTag("node_editor_compile_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("node_editor_close_btn").performClick()
        composeTestRule.waitForIdle()

        // Go back to Left Main Menu -> open Texture Paint Studio -> toggle 2D Split Pane & generate procedural texture
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_texture_paint_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_texture_paint_studio").assertExists()
        composeTestRule.onNodeWithTag("gen_procedural_tex_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_2d_paint_split_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("texture_2d_paint_pane").assertExists()

        // Go back -> open Texture Bake Studio & verify controls
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_texture_bake_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_texture_bake_studio").assertExists()
        composeTestRule.onNodeWithTag("start_texture_bake_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
    }
}
