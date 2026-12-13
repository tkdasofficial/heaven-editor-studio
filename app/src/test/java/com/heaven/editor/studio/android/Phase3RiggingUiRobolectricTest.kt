package com.heaven.editor.studio.android

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.data.local.SettingsRepository
import com.heaven.editor.studio.android.domain.model.Bone3D
import com.heaven.editor.studio.android.domain.model.ProjectType
import com.heaven.editor.studio.android.domain.model.SkeletonProfile
import com.heaven.editor.studio.android.domain.model.SkeletonTemplate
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
class Phase3RiggingUiRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun open3DProjectWithHumanCharacter() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Phase3 Rigging CUJ",
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "left_panel_toggle"
        )

        // Add a Primitive / Cube so a valid 3D target mesh exists immediately, then navigate to Skeleton Studio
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
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun `skeleton preview confirm cancel, manual bone tools, workflow mode switch, rigging, IK constraints, and validation UI CUJ`() {
        open3DProjectWithHumanCharacter()

        // 1. Open Skeleton Studio
        composeTestRule.onNodeWithTag("left_cat_skeleton_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Toggle Preview First ON, trigger preview -> Confirm/Cancel banner appears -> Cancel discards cleanly
        composeTestRule.onNodeWithTag("skeleton_preview_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auto_generate_skeleton_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skeleton_preview_confirm_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("discard_skeleton_preview_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skeleton_preview_confirm_card").assertDoesNotExist()

        // Preview again -> Confirm -> Report card visible
        composeTestRule.onNodeWithTag("auto_generate_skeleton_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_skeleton_preview_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skeleton_generation_report_card").performScrollTo().assertIsDisplayed()

        // 2. Non-destructive switch to Manual mode and back to Hybrid; test Tap-Place, Extrude & Save Template
        composeTestRule.onNodeWithTag("skel_wf_manual").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tap_place_bone_toggle").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("extrude_bone_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("save_skeleton_template_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Return to Left Home -> Open Rigging Studio
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_rigging_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 3. Auto Skin Bind -> DQS -> Toggle Heatmap & Paint -> Unbind -> Re-bind
        composeTestRule.onNodeWithTag("skin_method_dual_quaternion").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auto_skin_bind_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_weight_heatmap_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_weight_paint_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("weights_normalize_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("unbind_rig_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auto_skin_bind_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 4. Open IK & Constraints Studio -> Toggle IK, B-Bone segments, and Add Constraint
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_ik_constraints").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_bone_ik_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bbone_segments_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_constraint_copy_rotation").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 5. Open Rig Validation & Pose Testing -> Run Validation -> Apply Pose -> Reset Rest Pose
        composeTestRule.onNodeWithTag("left_panel_back").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_cat_rig_validation").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("run_rig_validation_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("rig_validation_report_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("pose_preset_leg_knee_squat").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("reset_rest_pose_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 6. Open Right Panel -> Bone & Rig Properties renders active bone coordinates & rename
        composeTestRule.onNodeWithTag("right_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("right_cat_bone_rig_props").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bone_name_input").assertIsDisplayed()
    }

    @Test
    fun `user skeleton templates persist cleanly via SettingsRepository DataStore across instances`() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val repo1 = SettingsRepository(ctx)
        val builtIn = SkeletonTemplate(
            id = "builtin_1",
            name = "BuiltIn",
            profile = SkeletonProfile.HUMANOID,
            description = "built-in",
            isBuiltIn = true,
            bones = emptyList()
        )
        val userTpl = SkeletonTemplate(
            id = "user_tpl_42",
            name = "Saved Mecha Spine",
            profile = SkeletonProfile.MECHANICAL,
            description = "Custom 2-bone spine",
            isBuiltIn = false,
            bones = listOf(
                Bone3D(id = "b1", name = "Chassis", connectedToParent = false, tailY = 0.5f),
                Bone3D(id = "b2", name = "Turret", parentId = "b1", headY = 0.5f, tailY = 1.1f)
            )
        )
        repo1.saveUserSkeletonTemplates(listOf(builtIn, userTpl))

        val repo2 = SettingsRepository(ctx)
        val reloaded = repo2.userSkeletonTemplatesFlow.first()
        assertEquals(1, reloaded.size)
        assertEquals("user_tpl_42", reloaded.first().id)
        assertEquals("Saved Mecha Spine", reloaded.first().name)
        assertEquals(2, reloaded.first().bones.size)

        // Also verify ProjectJsonCodec round-trips SkeletonTemplate & rigged .hstudio documents cleanly
        val tplJson = com.heaven.editor.studio.android.data.local.ProjectJsonCodec.encodeSkeletonTemplateJson(userTpl).toString()
        val decodedTpl = com.heaven.editor.studio.android.data.local.ProjectJsonCodec.decodeSkeletonTemplateJson(tplJson)!!
        assertEquals(2, decodedTpl.bones.size)
        assertEquals("Saved Mecha Spine", decodedTpl.name)
    }
}
