package com.heaven.editor.studio.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.heaven.editor.studio.android.domain.model.ProjectType
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric Compose UI latency and interaction responsiveness checks covering
 * workspace transitions, side-panel slide toggles, button taps, and 3D viewport control updates.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class UiLatencyOptimizationRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `measure panel toggle, tool button dispatch, and 3D workspace interaction latency`() {
        val tCreateStart = System.nanoTime()
        LegacyWorkspaceSeedHelper.seedAndOpenProject(
            composeTestRule = composeTestRule,
            name = "Latency Bench 3D",
            type = ProjectType.MODELING_3D,
            expectedNodeTag = "viewport_3d_frame"
        )
        val createOpenMs = (System.nanoTime() - tCreateStart) / 1_000_000.0

        // Add object via Left Panel
        val tLeftOpen = System.nanoTime()
        composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
        composeTestRule.waitForIdle()
        val leftOpenMs = (System.nanoTime() - tLeftOpen) / 1_000_000.0

        composeTestRule.onNodeWithTag("left_cat_object_creation").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("left_sub_primitives").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("add_primitive_cube").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_add_primitive").performClick()
        composeTestRule.waitForIdle()

        // Switch Left <-> Right panels repeatedly to measure panel responsiveness
        val panelCycleMs = DoubleArray(4)
        for (i in 0 until 4) {
            val t0 = System.nanoTime()
            composeTestRule.onNodeWithTag("right_panel_toggle").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("right_panel_edge_close").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("left_panel_toggle").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("left_panel_edge_close").performClick()
            composeTestRule.waitForIdle()
            panelCycleMs[i] = (System.nanoTime() - t0) / 1_000_000.0
        }

        // Toggle display modes and viewport info dot
        val tToggles = System.nanoTime()
        repeat(4) {
            composeTestRule.onNodeWithTag("viewport_display_mode_toggle").performClick()
            composeTestRule.waitForIdle()
        }
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("viewport_info_readout_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("viewport_info_dot_toggle").performClick()
        composeTestRule.waitForIdle()
        val toggleBurstMs = (System.nanoTime() - tToggles) / 1_000_000.0

        println(
            "PERF_BENCH_UI createOpen=${"%.2f".format(createOpenMs)}ms " +
                "leftOpen=${"%.2f".format(leftOpenMs)}ms " +
                "panelCycleAvg=${"%.2f".format(panelCycleMs.average())}ms " +
                "toggleBurst=${"%.2f".format(toggleBurstMs)}ms"
        )
        assertTrue(panelCycleMs.average() > 0.0)
    }
}
