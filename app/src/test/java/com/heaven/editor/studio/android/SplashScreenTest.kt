package com.heaven.editor.studio.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.heaven.editor.studio.android.ui.screens.SplashScreen
import com.heaven.editor.studio.android.ui.theme.HeavenStudioTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w840dp-h412dp-land")
class SplashScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `splash screen displays heaven icon on left and HEAVEN brand name on right side by side`() {
        var finished = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            HeavenStudioTheme {
                SplashScreen(
                    reducedMotion = true,
                    durationMs = 1300L,
                    onFinished = { finished = true }
                )
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithTag("splash_screen_container").assertIsDisplayed()
        composeRule.onNodeWithTag("splash_brand_icon").assertIsDisplayed()
        composeRule.onNodeWithTag("splash_brand_name").assertIsDisplayed()
        composeRule.onNodeWithText("HEAVEN").assertIsDisplayed()

        val iconBounds = composeRule.onNodeWithTag("splash_brand_icon").fetchSemanticsNode().boundsInRoot
        val nameBounds = composeRule.onNodeWithTag("splash_brand_name").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Splash icon (right=${iconBounds.right}) must appear to the left of HEAVEN text (left=${nameBounds.left})",
            iconBounds.right <= nameBounds.left
        )

        composeRule.mainClock.advanceTimeBy(1500L)
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("Splash screen should invoke onFinished after duration", finished)
    }
}
