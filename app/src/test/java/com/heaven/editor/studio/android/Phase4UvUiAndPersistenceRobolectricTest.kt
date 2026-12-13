package com.heaven.editor.studio.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.engine3d.uv.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 4 Robolectric Suite:
 * 1. Full `.hstudio` JSON persistence round-trip (`ProjectJsonCodec`) verifying multi-UV channels,
 *    per-face-corner indices, seams, pinned vertices, island names/groups, intentional mirrored
 *    overlap IDs, bake prep metadata, and `lightmapMapId`.
 * 2. End-to-end Compose UI CUJ in landscape mode verifying 3D+2D Split UV Editor, UV-Only layout,
 *    Preview-before-Apply (Discard & Apply), Auto/Manual workflow switch, multi-UV & Lightmap UV1
 *    creation, Seams & Islands panel, Pack & Density panel, Validation & Phase 5 Prep panel,
 *    Undo/Redo, and Right UV Properties panel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class Phase4UvUiAndPersistenceRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `hstudio ProjectJsonCodec round-trip preserves full multi-UV per-corner data seams pins islands mirror flags and lightmap`() {
        val rawCube = SceneObject3D(
            id = "obj_persist_1",
            name = "HeroCube",
            kind = ObjectKind3D.MESH,
            primitiveType = PrimitiveType.CUBE
        )
        val mesh = EditableMesh.fromSceneObject(rawCube)
        var uv = UVMappingEngine.ensureUvData(mesh)
        val (smart, seams) = AutomaticUVUnwrapper.smartUvProject(mesh, uv, uv.activeMap!!)
        var m0 = UVTransformTools.pinVertices(smart, setOf(0, 2, 4))
        val firstIslId = m0.islands.first().id
        val secondIslId = m0.islands[1].id
        m0 = UVIslandManager.renameIsland(m0, firstIslId, "FrontPlate")
        m0 = UVIslandManager.groupIslands(m0, setOf(firstIslId, secondIslId), "Armor")
        m0 = m0.copy(
            intentionalOverlapIslandIds = setOf(firstIslId, secondIslId),
            previewTextureLabel = "Checker 1K"
        )
        uv = UVMappingEngine.replaceActiveMap(uv, m0).copy(seamEdges = seams, bakeMarginPx = 12)
        uv = UVMappingEngine.createLightmapUvMap(mesh, uv, resolution = 512)
        val finalObj = UVRiggingCompatibility.applyUvSafelyToRiggedObject(rawCube, mesh, uv)

        val now = 1_700_000_000_000L
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "proj_persist_uv",
                name = "UV Persist Check",
                type = ProjectType.MODELING_3D,
                createdAt = now,
                modifiedAt = now,
                lastOpenedAt = now
            ),
            state3D = Workspace3DDocument(objects = listOf(finalObj))
        )

        val json = ProjectJsonCodec.encode(doc)
        val decoded = ProjectJsonCodec.decode(json)
        val decObj = decoded.state3D.objects.first { it.id == "obj_persist_1" }
        val decUv = decObj.uvData
        assertNotNull("Decoded uvData must not be null", decUv)
        assertEquals(2, decUv!!.maps.size)
        assertEquals(uv.activeMapId, decUv.activeMapId)
        assertEquals(uv.lightmapMapId, decUv.lightmapMapId)
        assertArrayEquals(uv.seamEdges, decUv.seamEdges)

        val decM0 = decUv.maps.first { it.id == m0.id }
        assertArrayEquals(m0.uvCoords, decM0.uvCoords, 1e-6f)
        assertArrayEquals(m0.faceUvCounts, decM0.faceUvCounts)
        assertArrayEquals(m0.faceUvIndices, decM0.faceUvIndices)
        assertArrayEquals(m0.pinnedUvVertices, decM0.pinnedUvVertices)
        assertEquals(setOf(firstIslId, secondIslId), decM0.intentionalOverlapIslandIds)
        assertEquals("Checker 1K", decM0.previewTextureLabel)
        assertEquals(12, decUv.bakeMarginPx)
        assertEquals("FrontPlate", decM0.islands.first { it.id == firstIslId }.name)
        assertEquals("Armor", decM0.islands.first { it.id == firstIslId }.groupName)
    }

    @Test
    fun `phase 4 UV workspace end-to-end UI CUJ split canvas preview discard apply multi-UV seams pack validation undo redo`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Phase4 UV CUJ",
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

        // Back to Left Main Menu
        repeat(3) {
            composeTestRule.onNodeWithTag("left_panel_back").performClick()
            composeTestRule.waitForIdle()
        }

        // 1. Open UV Unwrap Studio -> enters UV_EDIT & renders Split 3D + 2D UV Editor
        composeTestRule.onNodeWithTag("left_cat_uv_unwrap_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_uv_unwrap_studio").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_editor_pane").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_editor_canvas").assertIsDisplayed()

        // Toggle layout UV_ONLY -> SPLIT
        composeTestRule.onNodeWithTag("uv_layout_mode_uv_only").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_editor_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_layout_mode_split").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 2. Preview-before-apply: toggle ON -> Run -> Discard -> Run -> Apply
        composeTestRule.onNodeWithTag("uv_preview_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_run_unwrap_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_preview_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_panel_preview_discard_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_preview_card").assertDoesNotExist()

        composeTestRule.onNodeWithTag("uv_method_box_cubic").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_run_unwrap_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_panel_preview_apply_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 3. Add secondary Lightmap UV1 channel & switch workflow mode
        composeTestRule.onNodeWithTag("uv_add_lightmap_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_map_row_1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_workflow_manual").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_workflow_automatic").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 4. Open Seams & Islands panel -> Auto Seams + Select All
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_uv_seams_islands").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_uv_seams_islands").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_auto_seams_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_sel_all_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 5. Open Pack & Density panel -> Pack + Match Islands
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_uv_pack_density").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_uv_pack_density").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_run_pack_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_td_match_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 6. Open Validation & Prep panel -> Run validation & verify report + Phase 5 prep card
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_uv_validation_prep").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_uv_validation_prep").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_run_validate_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_validation_report_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_phase5_prep_card").performScrollTo().assertIsDisplayed()

        // 7. Undo / Redo works safely inside UV Edit mode
        composeTestRule.onNodeWithTag("workspace_undo_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_redo_button").performClick()
        composeTestRule.waitForIdle()

        // 8. Open Right Panel -> UV Properties
        composeTestRule.onNodeWithTag("right_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("right_cat_uv_properties").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("panel_right_uv_properties").assertIsDisplayed()
    }
}
