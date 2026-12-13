package com.heaven.editor.studio.android

import android.content.Context
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.heaven.editor.studio.android.bridge.NativeCoreBridge
import com.heaven.editor.studio.android.data.local.NameValidationResult
import com.heaven.editor.studio.android.data.local.ProjectJsonCodec
import com.heaven.editor.studio.android.diagnostics.PerformanceDiagnostics
import com.heaven.editor.studio.android.domain.model.*
import com.heaven.editor.studio.android.engine3d.NativeRendererBridge
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class Phase1FoundationAndCoreTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `official application identity build config and version match phase 1 spec`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.heaven.editor.studio.android", BuildConfig.APPLICATION_ID)
        assertEquals("com.heaven.editor.studio.android", context.packageName)
        assertEquals(10002, BuildConfig.VERSION_CODE)
        assertEquals("1.000.2-alpha", BuildConfig.VERSION_NAME)
        assertEquals("HEAVEN EDITOR STUDIO", context.getString(R.string.app_name))
        assertEquals("HEAVEN ES", context.getString(R.string.launcher_app_name))
        assertEquals("HEAVEN EDITOR STUDIO", NativeCoreBridge.officialAppName())
        assertEquals("HEAVEN ES", NativeCoreBridge.launcherAppName())
        assertEquals("com.heaven.editor.studio.android", NativeCoreBridge.packageId())
    }

    @Test
    fun `home filter catalogs cover Design and Video workspaces`() {
        assertEquals(
            listOf(ProjectFilter.ALL, ProjectFilter.IMAGE_EDITOR, ProjectFilter.VIDEO_EDITOR),
            ProjectFilter.entries
        )
        assertEquals("Design", ProjectFilter.IMAGE_EDITOR.label)
        assertEquals("Video", ProjectFilter.VIDEO_EDITOR.label)
    }

    @Test
    fun `native core bridge validates names processes metadata checks paths and keeps heavy engines uninitialized`() {
        assertEquals(0, NativeCoreBridge.initializedEngineCount())

        assertTrue(NativeCoreBridge.validateProjectName("Poster Edit", emptyList()) is NameValidationResult.Valid)
        assertTrue(NativeCoreBridge.validateProjectName("   ", emptyList()) is NameValidationResult.Invalid)
        assertTrue(NativeCoreBridge.validateProjectName("Bad/Name", emptyList()) is NameValidationResult.Invalid)
        val conflict = NativeCoreBridge.validateProjectName("Reel Cut", listOf("reel cut"))
        assertTrue(conflict is NameValidationResult.Conflict)
        assertEquals("Reel Cut (2)", (conflict as NameValidationResult.Conflict).suggestedAlternative)

        val imgMeta = NativeCoreBridge.processProjectCreationMetadata(
            rawName = "Photo Touchup",
            kindId = ProjectType.IMAGE_EDITOR.name,
            widthPx = 2048,
            heightPx = 1152,
            dpiOrFps = 300,
            orientationOrAspect = "LANDSCAPE",
            backgroundMode = "TRANSPARENT_CHECKER",
            colorMode = "RGB (8-bit)"
        ).getOrThrow()
        assertTrue(imgMeta.summaryDims.contains("2048"))
        assertTrue(imgMeta.metadataJson.contains("C++23"))

        val vidMeta = NativeCoreBridge.processProjectCreationMetadata(
            rawName = "Trailer Cut",
            kindId = ProjectType.VIDEO_EDITOR.name,
            widthPx = 3840,
            heightPx = 2160,
            dpiOrFps = 60,
            orientationOrAspect = "16:9",
            backgroundMode = "SOLID_WHITE",
            colorMode = "RGB (8-bit)"
        ).getOrThrow()
        assertTrue(vidMeta.summaryDims.contains("60 fps"))

        assertTrue(NativeCoreBridge.isSafeArchivePath("projects/sample.hstudio"))
        assertFalse(NativeCoreBridge.isSafeArchivePath("../evil.txt"))
        assertFalse(NativeCoreBridge.isSafeArchivePath("/abs/path"))
        assertEquals("hstudio", NativeCoreBridge.extractExtension("MyProject.hstudio.json"))
        assertEquals("MyProject", NativeCoreBridge.deriveSuggestedProjectName("MyProject.hstudio.json"))
    }

    @Test
    fun `project json codec round-trips image editor and video editor configs cleanly`() {
        val imageDoc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "img_1",
                name = "Studio Poster",
                type = ProjectType.IMAGE_EDITOR,
                createdAt = 100L,
                modifiedAt = 200L,
                lastOpenedAt = 200L,
                summaryDims = "2560×1440 • 300 DPI"
            ),
            canvas2D = Canvas2DConfig(widthPx = 2560, heightPx = 1440, dpi = 300)
        )
        val decodedImage = ProjectJsonCodec.decode(ProjectJsonCodec.encode(imageDoc))
        assertEquals(ProjectType.IMAGE_EDITOR, decodedImage.metadata.type)
        assertEquals(2560, decodedImage.canvas2D.widthPx)
        assertEquals(300, decodedImage.canvas2D.dpi)

        val videoDoc = ProjectDocument(
            metadata = ProjectMetadata(
                id = "vid_1",
                name = "Cinema Edit",
                type = ProjectType.VIDEO_EDITOR,
                createdAt = 100L,
                modifiedAt = 200L,
                lastOpenedAt = 200L,
                summaryDims = "3840×2160 • 60 fps"
            ),
            videoConfig = VideoEditorConfig(widthPx = 3840, heightPx = 2160, frameRateFps = 60, aspectRatio = "16:9", audioSampleRateHz = 48000)
        )
        val decodedVideo = ProjectJsonCodec.decode(ProjectJsonCodec.encode(videoDoc))
        assertEquals(ProjectType.VIDEO_EDITOR, decodedVideo.metadata.type)
        assertEquals(3840, decodedVideo.videoConfig.widthPx)
        assertEquals(60, decodedVideo.videoConfig.frameRateFps)
        assertEquals("16:9", decodedVideo.videoConfig.aspectRatio)
    }

    @Test
    fun `home New Video routes directly to 3D workspace and New Design routes directly to 2D workspace`() {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_video_button").fetchSemanticsNodes().isNotEmpty()
        }
        assertFalse("Startup prewarm must not load heavy 3D renderer library", NativeRendererBridge.isLoaded())
        PerformanceDiagnostics.prewarmAppInBackground(composeTestRule.activity.applicationContext)
        assertFalse(NativeRendererBridge.isLoaded())

        composeTestRule.onNodeWithTag("home_new_video_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_new_design_button").assertIsDisplayed()

        // Tap New Video -> bypasses any type selection screen and opens Video Workspace directly
        composeTestRule.onNodeWithTag("home_new_video_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag("video_preview_canvas").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("video_play_pause_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_timeline_pane").assertIsDisplayed()
        composeTestRule.onNodeWithTag("choice_image_editor").assertDoesNotExist()
        composeTestRule.onNodeWithTag("choice_video_editor").assertDoesNotExist()

        // Return Home cleanly
        composeTestRule.onNodeWithTag("workspace_home_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_design_button").fetchSemanticsNodes().isNotEmpty()
        }

        // Tap New Design -> bypasses any type selection screen and opens 2D Workspace directly
        composeTestRule.onNodeWithTag("home_new_design_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag("2d_left_tab_2").fetchSemanticsNodes().isNotEmpty()
        }

        // Return Home and verify Design / Video filters
        composeTestRule.onNodeWithTag("workspace_home_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("filter_image_editor").fetchSemanticsNodes().isNotEmpty() &&
                composeTestRule.onAllNodesWithText("Untitled Design").fetchSemanticsNodes().isNotEmpty() &&
                composeTestRule.onAllNodesWithText("Untitled Video").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("filter_image_editor").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Untitled Design").assertIsDisplayed()
        composeTestRule.onNodeWithText("Untitled Video").assertDoesNotExist()

        composeTestRule.onNodeWithTag("filter_video_editor").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Untitled Video").assertIsDisplayed()
        composeTestRule.onNodeWithText("Untitled Design").assertDoesNotExist()
    }
}
