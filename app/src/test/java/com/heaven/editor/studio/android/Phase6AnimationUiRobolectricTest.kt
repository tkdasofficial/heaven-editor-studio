package com.heaven.editor.studio.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.ui.viewmodel.Workspace3DPhase6AnimationController
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class Phase6AnimationUiRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `hstudio ProjectJsonCodec round-trip preserves full phase 6 clips shape keys poses drivers and state machine`() {
        val sphere = SceneObject3D("obj_p6", "HeroMesh", ObjectKind3D.MESH, primitiveType = PrimitiveType.UV_SPHERE)
        var scene = Workspace3DPhase6AnimationController.addFacialBlendshapePackToObject(
            Workspace3DDocument(objects = listOf(sphere)),
            sphere.id
        )
        val hero = scene.objects.first()
        scene = Workspace3DPhase6AnimationController.insertSmartKeyframe(scene, hero, frame = 1f)
        val activeClip = Workspace3DPhase6AnimationController.resolveActiveClip(scene)
        val doc = ProjectDocument(
            metadata = ProjectMetadata("p6_save", "Phase6 Roundtrip", ProjectType.ANIMATION_3D, 1L, 1L, 1L),
            state3D = scene.copy(
                poseLibrary = listOf(PoseAsset("pose_1", "HeroStance", bones = listOf(BonePoseSnapshot("b1", "Hips", rotY = 12f)))),
                mechanicalDrivers = listOf(MechanicalDriverSpec("drv1", "WheelSpin", MechanicalDriverKind.WHEEL_SPIN, sphere.id)),
                stateMachine = AnimationStateMachine(enabled = true, activeStateId = "st1", states = listOf(AnimStateNode("st1", "Idle", activeClip.id)))
            )
        )
        val decoded = ProjectJsonCodec.decode(ProjectJsonCodec.encode(doc))
        assertEquals(1, decoded.state3D.animationClips.size)
        assertEquals(6, decoded.state3D.objects.first().shapeKeys.size)
        assertEquals(1, decoded.state3D.poseLibrary.size)
        assertEquals(1, decoded.state3D.mechanicalDrivers.size)
        assertTrue(decoded.state3D.stateMachine.enabled)
    }

    @Test
    fun `phase 6 animation studio dock dope sheet graph facial gate morphs drivers state machine and bake CUJ in landscape`() {
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Phase6 Anim CUJ",
            type = ProjectType.ANIMATION_3D,
            expectedNodeTag = "left_panel_toggle"
        )

        // Verify landscape Animation Dock auto-opened for ANIMATION_3D project
        composeTestRule.onNodeWithTag("phase6_animation_dock").assertExists()

        // Add Cube mesh so keyframe/morph/driver targets exist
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

        // Insert keyframe directly from Bottom Dock, toggle AutoKey, cycle Dope Sheet -> Graph -> Lip-Sync -> Timeline
        composeTestRule.onNodeWithTag("dock_tl_insert_key").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_autokey_toggle").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("anim_dock_tab_dope_sheet").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_dock_tab_graph_editor").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("graph_fcurve_canvas").assertExists()
        composeTestRule.onNodeWithTag("anim_dock_tab_facial_lipsync").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_dock_tab_timeline").performClick()
        composeTestRule.waitForIdle()

        // Back to Left Main Menu -> open Left Animation Studio
        repeat(3) {
            composeTestRule.onNodeWithTag("left_panel_back").performClick()
            composeTestRule.waitForIdle()
        }
        composeTestRule.onNodeWithTag("left_cat_animation_studio").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 1. Clips tab: create clip & change FPS
        composeTestRule.onNodeWithTag("anim_new_clip_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_fps_60").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 2. Layers tab: add layer
        composeTestRule.onNodeWithTag("anim_studio_tab_layers").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_add_layer_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 3. Facial tab: verify capability gate reports No Facial Controls Detected, then add Pack -> unlocks Expr presets
        composeTestRule.onNodeWithTag("anim_studio_tab_facial_lipsync").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("facial_capability_banner").assertExists()
        composeTestRule.onNodeWithTag("anim_add_facial_pack_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("expr_expr_smile").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 4. Shape Keys tab: create custom key
        composeTestRule.onNodeWithTag("anim_studio_tab_shape_keys").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_create_shape_key_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 5. Mechanical tab: auto-detect drivers
        composeTestRule.onNodeWithTag("anim_studio_tab_mechanical").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_auto_detect_drivers_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 6. State Machine tab: enable & step crossfade
        composeTestRule.onNodeWithTag("anim_studio_tab_state_machine").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_sm_toggle_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_sm_step_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 7. Bake tab: non-destructive preview + apply confirm
        composeTestRule.onNodeWithTag("anim_studio_tab_bake_cleanup").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_bake_keyframe_reduction").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("anim_bake_preview_confirm_btn").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Undo & Export compatibility dialog check
        composeTestRule.onNodeWithTag("workspace_undo_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_project_menu_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Export…").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("export_confirm_button").assertExists()
    }
}
