package com.heaven.editor.studio.android

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.EditableMesh
import com.heaven.editor.studio.android.ui.viewmodel.SelectedTool3D
import com.heaven.editor.studio.android.ui.viewmodel.WorkspaceViewModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class DynamicControlsAndPrecisionControllerTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun openNew3DProjectWithCube(projectName: String = "Dynamic3D_${System.nanoTime()}") {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = projectName,
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "dynamic_header_tool_button"
        )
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
        repeat(3) {
            composeTestRule.onNodeWithTag("left_panel_back").performClick()
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun `dynamic header button starts neutral activates deactivates closes only tool subpanel and lists multiple active features`() {
        openNew3DProjectWithCube()

        // Neutral prohibited-circle state when no tool has been selected; tap must NOT activate any tool
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertIsDisplayed()
            .assertContentDescriptionContains("No active tool")
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("No active tool")

        // Activate Sculpt Mode from left menu
        composeTestRule.onNodeWithTag("left_cat_sculpting").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").performClick()
        composeTestRule.waitForIdle()

        // Header button now shows active tool (white + glow)
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Sculpt active", substring = true)

        // Single tap on active tool deactivates it & closes ONLY Sculpt sub-panel
        composeTestRule.onNodeWithTag("dynamic_header_tool_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sculpt_mode_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Sculpt inactive", substring = true)

        // Tap inactive selected tool to reactivate it cleanly
        composeTestRule.onNodeWithTag("dynamic_header_tool_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Sculpt active", substring = true)

        // Enable Floating Precision Controller -> multiple active features now show compact list
        composeTestRule.onNodeWithTag("precision_controller_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_precision_controller").assertIsDisplayed()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("2 active features", substring = true)
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("dynamic_header_features_menu").assertIsDisplayed()
        composeTestRule.onNodeWithTag("header_feature_toggle_mode_sculpt").assertIsDisplayed()
        composeTestRule.onNodeWithTag("header_feature_toggle_precision_controller")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        // Disabling controller via popover leaves Sculpt Mode active & undisturbed
        composeTestRule.onNodeWithTag("floating_precision_controller").assertDoesNotExist()
        composeTestRule.onNodeWithTag("dynamic_header_tool_button")
            .assertContentDescriptionContains("Sculpt active", substring = true)
    }

    @Test
    fun `floating precision controller ui toggles size sensitivity and preserves state independently`() {
        openNew3DProjectWithCube()

        // Activate Edit Mode first
        composeTestRule.onNodeWithTag("left_cat_mesh_editing").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").performClick()
        composeTestRule.waitForIdle()

        // Turn ON Floating Precision Controller
        composeTestRule.onNodeWithTag("precision_controller_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_precision_controller").assertIsDisplayed()
        composeTestRule.onNodeWithTag("precision_joystick_pad").assertIsDisplayed()
        composeTestRule.onNodeWithTag("precision_step_plus").assertIsDisplayed()
        composeTestRule.onNodeWithTag("precision_step_minus").assertIsDisplayed()

        // Open controller settings & switch size preset
        composeTestRule.onNodeWithTag("precision_settings_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("precision_size_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("precision_sensitivity_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("precision_size_preset_l").performClick()
        composeTestRule.waitForIdle()

        // Close Floating Precision Controller -> Edit Mode tool must remain intact & active!
        composeTestRule.onNodeWithTag("precision_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_precision_controller").assertDoesNotExist()
        composeTestRule.onNodeWithTag("mesh_edit_mode_toggle").assertIsOn()
    }

    @Test
    fun `viewmodel verifies precision controller blocks direct touch editing scales with sensitivity clamps position and stays independent of tool`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = WorkspaceViewModel(app)
        val project = createStarter3DProjectWithCube(vm)
        assertNotNull(project)

        // Neutral initial header state: no tool selected, tapping does nothing
        assertNull(vm.ui3D.value.lastSelectedTool3D)
        vm.onDynamicHeaderToolClick3D()
        assertEquals(Mode3D.OBJECT, vm.ui3D.value.mode)
        assertNull(vm.ui3D.value.lastSelectedTool3D)

        // Open unrelated panel (SCENE_HIERARCHY) + Sculpt mode sub-panel check:
        // Deactivating Sculpt closes SCULPTING page without closing unrelated SCENE_HIERARCHY if present
        vm.navigateLeft3D(LeftPanelPage3D.SCENE_HIERARCHY)
        vm.set3DMode(Mode3D.SCULPT)
        vm.navigateLeft3D(LeftPanelPage3D.SCULPTING)
        assertEquals(SelectedTool3D.SCULPT, vm.ui3D.value.lastSelectedTool3D)
        assertTrue(vm.ui3D.value.isHeaderToolActive)

        vm.onDynamicHeaderToolClick3D()
        assertEquals(Mode3D.OBJECT, vm.ui3D.value.mode)
        assertEquals(SelectedTool3D.SCULPT, vm.ui3D.value.lastSelectedTool3D)
        assertFalse(vm.ui3D.value.isHeaderToolActive)
        assertEquals(LeftPanelPage3D.SCENE_HIERARCHY, vm.ui3D.value.currentLeftPage)
        assertEquals(SidePanel3D.LEFT, vm.ui3D.value.activeSidePanel)

        // Reactivate Sculpt from grey inactive state
        vm.onDynamicHeaderToolClick3D()
        assertEquals(Mode3D.SCULPT, vm.ui3D.value.mode)
        assertTrue(vm.ui3D.value.isHeaderToolActive)

        // Switch to Edit Mode, enable Floating Precision Controller
        vm.set3DMode(Mode3D.EDIT)
        vm.setPrecisionControllerEnabled3D(true)
        assertTrue(vm.ui3D.value.precisionController.enabled)
        assertEquals(Mode3D.EDIT, vm.ui3D.value.mode)

        // While controller is ON, direct viewport tap in EDIT mode must NOT mutate component selection
        val beforeVerts = vm.ui3D.value.selectedVertices
        vm.selectObjectAtTap3D(400f, 300f, 800f, 600f)
        assertEquals(beforeVerts, vm.ui3D.value.selectedVertices)

        // Adjust position & settings (bounds clamped and kept stable across mode switch)
        vm.updatePrecisionControllerPosition3D(2000f, 2000f, 800f, 400f, 220f, 200f)
        assertEquals(580f, vm.ui3D.value.precisionController.offsetX, 0.01f)
        assertEquals(200f, vm.ui3D.value.precisionController.offsetY, 0.01f)
        vm.updatePrecisionControllerSettings3D(sizeScale = 1.25f, sensitivity = 2.0f)

        // Switch mode while project stays open -> controller visibility, position & settings persist
        vm.set3DMode(Mode3D.OBJECT)
        assertTrue(vm.ui3D.value.precisionController.enabled)
        assertEquals(1.25f, vm.ui3D.value.precisionController.sizeScale, 0.01f)
        assertEquals(2.0f, vm.ui3D.value.precisionController.sensitivity, 0.01f)
        assertEquals(580f, vm.ui3D.value.precisionController.offsetX, 0.01f)

        // Camera orbit, pan, and zoom remain functional while controller is ON
        val camBefore = vm.liveCamera3D.value
        vm.orbitCamera3D(25f, -10f, 1.0f, false)
        vm.panCamera3D(12f, 6f)
        vm.zoomCamera3D(1.15f)
        val camAfter = vm.liveCamera3D.value
        assertNotEquals(camBefore.yawDeg, camAfter.yawDeg, 0.001f)
        assertNotEquals(camBefore.distance, camAfter.distance, 0.001)

        // Editing through Floating Precision Controller transforms object along constrained axis scaled by sensitivity
        vm.setAxisConstraint3D(AxisConstraint3D.X)
        vm.set3DTransformTool(TransformTool3D.MOVE)
        val objBefore = vm.shell.value.project!!.state3D.objects.first().transform.locX
        vm.applyPrecisionStep3D(1f)
        val objAfter = vm.shell.value.project!!.state3D.objects.first().transform.locX
        assertTrue(objAfter > objBefore)

        // Disabling controller does NOT reset active tool/mode and immediately restores normal state
        vm.set3DMode(Mode3D.EDIT)
        vm.selectBottomOp3D(BottomOp3D.BEVEL)
        vm.setPrecisionControllerEnabled3D(false)
        assertFalse(vm.ui3D.value.precisionController.enabled)
        assertEquals(Mode3D.EDIT, vm.ui3D.value.mode)
        assertEquals(BottomOp3D.BEVEL, vm.ui3D.value.activeBottomOp)
        assertEquals(SelectedTool3D.EDIT, vm.ui3D.value.lastSelectedTool3D)
    }

    @Test
    fun `2D precision controller and dynamic header tool button maintain independent state and apply canvas actions`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = WorkspaceViewModel(app)
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "proj_2d_prec",
                name = "2D Precision Spec",
                type = ProjectType.DESIGN_2D,
                createdAt = 1L,
                modifiedAt = 1L,
                lastOpenedAt = 1L
            ),
            canvas2D = Canvas2DConfig(widthPx = 512, heightPx = 512),
            state2D = Workspace2DDocument(
                frames = listOf(Frame2D(id = "f1", name = "Frame 1", durationMs = 100, layers = listOf(Layer2D(id = "layer_1", name = "Layer 1")))),
                activeLayerId = "layer_1"
            )
        )
        vm.openProjectDocument(doc, AppSettings(), isNarrowLandscape = false)

        // Header button starts active for default Brush tool; tap deactivates tool only
        assertTrue(vm.ui2D.value.toolActive2D)
        vm.onDynamicHeaderToolClick2D()
        assertFalse(vm.ui2D.value.toolActive2D)
        assertFalse(vm.shell.value.contextualToolbarVisible)
        vm.onDynamicHeaderToolClick2D()
        assertTrue(vm.ui2D.value.toolActive2D)

        // Turn ON 2D Precision Controller, nudge cursor, apply brush stroke, then turn OFF preserving Brush tool
        vm.select2DTool(Tool2D.BRUSH)
        vm.setPrecisionControllerEnabled2D(true)
        assertTrue(vm.ui2D.value.precisionController.enabled)
        val startX = vm.ui2D.value.precisionCursorX!!
        vm.applyPrecisionNudge2D(20f, 10f)
        assertTrue(vm.ui2D.value.precisionCursorX!! > startX)
        vm.applyPrecisionAction2D()
        val strokesCount = vm.shell.value.project!!.state2D.frames.first().layers.first().strokes.size
        assertEquals(1, strokesCount)

        vm.setPrecisionControllerEnabled2D(false)
        assertFalse(vm.ui2D.value.precisionController.enabled)
        assertEquals(Tool2D.BRUSH, vm.ui2D.value.activeTool)
        assertTrue(vm.ui2D.value.toolActive2D)
    }

    private fun createStarter3DProjectWithCube(vm: WorkspaceViewModel): ProjectDocument {
        val doc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "proj_3d_prec",
                name = "VM Precision Unit",
                type = ProjectType.MODELING_3D,
                createdAt = 1L,
                modifiedAt = 1L,
                lastOpenedAt = 1L
            )
        )
        vm.openProjectDocument(doc, AppSettings(), isNarrowLandscape = false)
        vm.addPrimitive3D(PrimitiveType.CUBE)
        val obj = vm.shell.value.project!!.state3D.objects.first()
        val mesh = EditableMesh.fromSceneObject(obj)
        assertTrue(mesh.vertices.isNotEmpty())
        return vm.shell.value.project!!
    }
}
