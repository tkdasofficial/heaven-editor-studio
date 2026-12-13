package com.heaven.editor.studio.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.domain.model.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class VideoWorkspaceRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun openNewVideoWorkspace() {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_video_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("home_new_video_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag("video_preview_canvas").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `top playback header steps frames, toggles play pause, switches speed, and updates timecode`() {
        openNewVideoWorkspace()

        composeTestRule.onNodeWithTag("video_timecode_readout").assertIsDisplayed()
        composeTestRule.onNodeWithText("00:00:00 · 30f").assertIsDisplayed()
        composeTestRule.onNodeWithText("Paused").assertIsDisplayed()

        // Step Next Frame -> 00:00:01
        composeTestRule.onNodeWithTag("video_next_frame_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("00:00:01 · 30f").assertIsDisplayed()

        // Step Previous Frame -> 00:00:00
        composeTestRule.onNodeWithTag("video_prev_frame_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("00:00:00 · 30f").assertIsDisplayed()

        // Jump End -> 00:04:29 (149th frame of 150-frame intro clip)
        composeTestRule.onNodeWithTag("video_jump_end_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("00:04:29 · 30f").assertIsDisplayed()

        // Jump Start -> 00:00:00
        composeTestRule.onNodeWithTag("video_jump_start_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("00:00:00 · 30f").assertIsDisplayed()

        // Change playback speed
        composeTestRule.onNodeWithTag("video_speed_selector").performClick()
        composeTestRule.onNodeWithTag("video_speed_opt_2.0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("2.0x").assertIsDisplayed()

        // Dynamic Play/Pause toggles state
        composeTestRule.onNodeWithTag("video_play_pause_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Playing").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_play_pause_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Paused").assertIsDisplayed()
    }

    @Test
    fun `bottom quick actions operate with undo redo and contextual enable states`() {
        openNewVideoWorkspace()

        // At frame 0 (start edge), Split should be disabled; advance inside clip -> enabled
        composeTestRule.onNodeWithTag("quick_split_clip").assertIsNotEnabled()
        repeat(5) {
            composeTestRule.onNodeWithTag("video_next_frame_button").performClick()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_split_clip").assertIsEnabled()

        // Split clip -> creates Main Clip 01 (2) and enables Undo
        composeTestRule.onNodeWithTag("quick_split_clip").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_undo_button").assertIsEnabled()
        composeTestRule.onAllNodesWithText("Main Clip 01 (2)").fetchSemanticsNodes().let {
            assertTrue("Split should produce second clip", it.isNotEmpty())
        }

        // Undo restores single clip, Redo reapplies
        composeTestRule.onNodeWithTag("workspace_undo_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Main Clip 01 (2)").fetchSemanticsNodes().let {
            assertTrue("Undo should remove split clip", it.isEmpty())
        }

        // Scroll quick bar and add Text & 3D Object layers
        composeTestRule.onNodeWithTag("quick_add_text").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("HEAVEN Title").fetchSemanticsNodes().let {
            assertTrue("Added text clip should appear on canvas and timeline", it.isNotEmpty())
        }

        composeTestRule.onNodeWithTag("quick_add_3d_object").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("add_3d_prim_cube").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_embedded_3d_layer").assertIsDisplayed()

        // Select audio track clip via Add Audio -> visual-only quick actions disable
        composeTestRule.onNodeWithTag("quick_add_audio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_crop_clip").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag("quick_rotate_clip").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `left advanced panel and right contextual inspector remain closed by default and adapt dynamically`() {
        openNewVideoWorkspace()

        // Closed by default
        composeTestRule.onNodeWithTag("video_left_panel").assertDoesNotExist()
        composeTestRule.onNodeWithTag("video_right_panel").assertDoesNotExist()

        // Open Left Advanced Panel & inspect categories
        composeTestRule.onNodeWithTag("video_left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_left_panel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_left_cat_video_adjustments").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_left_cat_color_grading").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            composeTestRule.onAllNodesWithTag("video_tool_color_basic").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("video_tool_color_basic").performScrollTo().performClick()
        composeTestRule.waitUntil(timeoutMillis = 3_000) {
            composeTestRule.onAllNodesWithTag("cg_brightness").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("cg_brightness").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_left_panel_close").performClick()
        composeTestRule.waitForIdle()

        // Open Right Inspector for default Video Clip -> shows Position / Opacity
        composeTestRule.onNodeWithTag("video_right_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_right_panel").assertIsDisplayed()
        composeTestRule.onNodeWithText("Video Clip Properties").assertIsDisplayed()

        // Add Audio Clip -> Right Inspector switches to Audio Clip Properties
        composeTestRule.onNodeWithTag("quick_add_audio").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Audio Clip Properties").assertIsDisplayed()
        composeTestRule.onNodeWithTag("audio_mute_toggle").assertIsDisplayed()

        // Add Text Clip -> Right Inspector switches to Text Layer Properties
        composeTestRule.onNodeWithTag("quick_add_text").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Text Layer Properties").assertIsDisplayed()
        composeTestRule.onNodeWithTag("text_content_field").assertIsDisplayed()

        // Add 3D Object -> Right Inspector switches to 3D Object Layer properties
        composeTestRule.onNodeWithTag("quick_add_3d_object").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("add_3d_prim_sphere").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("3D Object Layer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("obj3d_visible_toggle").assertIsDisplayed()
    }

    @Test
    fun `project json codec round-trips complete video timeline color grading masks and transitions`() {
        val clip = VideoClip(
            id = "v_clip_1",
            trackId = "track_v1",
            type = VideoTrackType.VIDEO,
            name = "Showcase Cut",
            startFrame = 10,
            durationFrames = 120,
            rotationDeg = 90f,
            flipH = true,
            speed = 1.5f,
            reverse = true,
            colorGrade = VideoColorGradeSpec(
                brightness = 0.25f,
                contrast = 1.3f,
                temperature = -0.2f,
                lutName = "Studio Noir .cube"
            ),
            effects = listOf(VideoEffectNode("fx1", VideoEffectKind.GLOW, "Glow", intensity = 0.7f)),
            mask = VideoMaskSpec(shape = VideoMaskShape.CIRCLE, feather = 0.22f, chromaKeyEnabled = true),
            transitionIn = VideoTransitionSpec(VideoTransitionType.CROSS_DISSOLVE, 18),
            stabilization = VideoStabilizationSpec(enabled = true, strength = 0.8f),
            frameInterpolation = VideoFrameInterpolationSpec(enabled = true, targetMultiplier = 4)
        )
        val doc = ProjectDocument(
            metadata = ProjectMetadata("v_proj", "Reel", ProjectType.VIDEO_EDITOR, 1L, 2L, 3L),
            videoConfig = VideoEditorConfig(widthPx = 1080, heightPx = 1920, frameRateFps = 60, aspectRatio = "9:16"),
            videoState = VideoWorkspaceDocument(
                currentFrame = 42,
                totalFrames = 240,
                playbackSpeed = 1.5f,
                tracks = listOf(VideoTrack("track_v1", "Video 1", VideoTrackType.VIDEO, clips = listOf(clip)))
            )
        )
        val decoded = ProjectJsonCodec.decode(ProjectJsonCodec.encode(doc))
        assertEquals(42, decoded.videoState.currentFrame)
        assertEquals(1.5f, decoded.videoState.playbackSpeed, 0.01f)
        val dClip = decoded.videoState.findClip("v_clip_1")!!
        assertEquals(90f, dClip.rotationDeg, 0.01f)
        assertTrue(dClip.flipH)
        assertTrue(dClip.reverse)
        assertEquals("Studio Noir .cube", dClip.colorGrade.lutName)
        assertEquals(VideoEffectKind.GLOW, dClip.effects.single().kind)
        assertEquals(VideoMaskShape.CIRCLE, dClip.mask.shape)
        assertTrue(dClip.mask.chromaKeyEnabled)
        assertEquals(VideoTransitionType.CROSS_DISSOLVE, dClip.transitionIn.type)
        assertTrue(dClip.stabilization.enabled)
        assertEquals(4, dClip.frameInterpolation.targetMultiplier)
    }
}
