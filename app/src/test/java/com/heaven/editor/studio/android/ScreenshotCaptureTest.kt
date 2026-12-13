package com.heaven.editor.studio.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land-xhdpi")
class ScreenshotCaptureTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private fun saveCurrentScreenBitmap(fileName: String): File {
        composeTestRule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val bitmap: Bitmap = runCatching {
            composeTestRule.onRoot().captureToImage().asAndroidBitmap()
        }.getOrElse {
            val decor = composeTestRule.activity.window.decorView
            val w = decor.width.coerceAtLeast(1680)
            val h = decor.height.coerceAtLeast(824)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                decor.draw(Canvas(bmp))
            }
        }

        val userDir = File(System.getProperty("user.dir") ?: ".")
        val rootDir = if (userDir.name == "app" && userDir.parentFile != null) userDir.parentFile else userDir
        val outDir = File(rootDir, "outputs/screenshots").apply { mkdirs() }
        val outFile = File(outDir, fileName)
        outFile.outputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
        val artifactDir = File("/.aistudio/artifacts/brain/594eb0ce-352d-4043-9171-9f206fa5aba1")
        if (artifactDir.exists()) {
            File(artifactDir, fileName).outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
        }
        assertTrue("Screenshot $fileName should be non-empty", outFile.length() > 1024L)
        return outFile
    }

    @Test
    fun `capture mobile landscape screenshots for Home, 3D Video Workspace, and 2D Design Workspace`() {
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_video_button").fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Tap New Video -> capture Video Workspace default view
        composeTestRule.onNodeWithTag("home_new_video_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag("video_preview_canvas").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        saveCurrentScreenBitmap("workspace_video_landscape.png")

        // 1b. Open Left Advanced Panel & capture
        composeTestRule.onNodeWithTag("video_left_panel_toggle").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("video_left_panel").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        saveCurrentScreenBitmap("workspace_video_left_panel.png")
        composeTestRule.onNodeWithTag("video_left_panel_close").performClick()

        // 1c. Open Right Contextual Inspector & capture
        composeTestRule.onNodeWithTag("video_right_panel_toggle").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("video_right_panel").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        saveCurrentScreenBitmap("workspace_video_right_panel.png")
        composeTestRule.onNodeWithTag("video_right_panel_close").performClick()

        // 2. Return Home
        composeTestRule.onNodeWithTag("workspace_home_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_design_button").fetchSemanticsNodes().isNotEmpty()
        }

        // 3. Tap New Design -> capture 2D Design Workspace directly
        composeTestRule.onNodeWithTag("home_new_design_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 15_000) {
            composeTestRule.onAllNodesWithTag("2d_left_tab_2").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        saveCurrentScreenBitmap("workspace_2d_landscape.png")

        // 4. Return Home and capture populated HEAVEN EDITOR STUDIO Home screen
        composeTestRule.onNodeWithTag("workspace_home_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 10_000) {
            composeTestRule.onAllNodesWithTag("home_new_video_button").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.waitForIdle()
        saveCurrentScreenBitmap("home_landscape.png")
    }
}
