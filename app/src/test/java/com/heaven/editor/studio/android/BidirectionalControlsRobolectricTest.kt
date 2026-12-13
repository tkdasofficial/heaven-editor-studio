package com.heaven.editor.studio.android

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.domain.model.BottomOp3D
import com.heaven.editor.studio.android.domain.model.Mode3D
import com.heaven.editor.studio.android.domain.model.ProjectType
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class BidirectionalControlsRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun openNew3DProjectWithCube() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Bidirectional 3D Test",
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

        // Navigate back to Left Panel Home
        repeat(3) {
            composeTestRule.onNodeWithTag("left_panel_back").performClick()
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun `mesh editing sculpt skeleton rigging uv isolate and bottom op strip all support bidirectional ON and OFF controls`() {
        openNew3DProjectWithCube()

        // 1. Mesh Editing ON -> OFF inside LeftMeshEditingPage3D using single ON/OFF toggle
        composeTestRule.onNodeWithTag("left_cat_mesh_editing").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").assertIsOff().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertIsDisplayed()
            .assertContentDescriptionContains("Edit Mode active", substring = true)

        // Turn OFF directly in Mesh Editing panel via same single toggle
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").assertIsOff()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Edit Mode inactive", substring = true)

        // Enter Mesh Edit ON again, close left drawer, close bottom op strip via 'x', and deactivate via header tool button
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_edge_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("op_extrude_step").assertIsDisplayed()
        composeTestRule.onNodeWithTag("active_op_strip_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("op_extrude_step").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Edit Mode inactive", substring = true)

        // 2. Sculpting ON -> OFF using single toggle
        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_sculpting").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").assertIsOff().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Sculpt active", substring = true)
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").assertIsOff()

        // 3. Skeleton & Rigging ON -> OFF using single toggles
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_skeleton_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skeleton_mode_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("skeleton_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skeleton_mode_toggle").assertIsOff()

        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_rigging_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("rigging_mode_toggle").assertIsOn()
        composeTestRule.onNodeWithTag("rigging_mode_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("rigging_mode_toggle").assertIsOff()

        // 4. UV Edit 3D-only chip & single UV mode toggle OFF
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_uv_unwrap_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_editor_pane").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_layout_viewport_only_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_reopen_split_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("uv_mode_toggle").performScrollTo().assertIsOn().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("uv_mode_toggle").assertIsOff()
        composeTestRule.onNodeWithTag("uv_editor_pane").assertDoesNotExist()

        // 5. Isolate View ON -> HUD quick-exit turns Isolate OFF cleanly
        composeTestRule.onNodeWithTag("left_panel_edge_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("top_organize_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("isolate_selected_toggle").performScrollTo().assertIsOff().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hud_exit_isolate_btn").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("hud_exit_isolate_btn").assertDoesNotExist()
    }

    @Test
    fun `2D workspace dismissed contextual toolbar can be restored cleanly`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "2D Restore Test",
            type = ProjectType.DESIGN_2D,
            expectedNodeTag = "2d_left_tab_2"
        )

        composeTestRule.onNodeWithTag("2d_left_tab_2").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("insert_shape_rectangle").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("floating_contextual_toolbar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dismiss_context_toolbar").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_contextual_toolbar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("restore_context_toolbar").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_contextual_toolbar").assertIsDisplayed()
    }

    @Test
    fun `viewmodel mode exit clears box select tap place bone and edit bottom ops`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = WorkspaceViewModel(app)

        vm.set3DMode(Mode3D.EDIT)
        vm.toggleBoxSelectMode3D()
        assertTrue(vm.ui3D.value.boxSelectMode)
        assertEquals(BottomOp3D.EXTRUDE, vm.ui3D.value.activeBottomOp)

        vm.set3DMode(Mode3D.OBJECT)
        assertFalse(vm.ui3D.value.boxSelectMode)
        assertEquals(BottomOp3D.SELECT, vm.ui3D.value.activeBottomOp)

        vm.set3DMode(Mode3D.SKELETON)
        vm.toggleTapToPlaceBoneMode()
        assertTrue(vm.ui3D.value.tapToPlaceBoneMode)

        vm.set3DMode(Mode3D.OBJECT)
        assertFalse(vm.ui3D.value.tapToPlaceBoneMode)
    }
}
