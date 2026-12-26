package com.raven.app.feature.player

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Feasibility probe: can a Material3 `ModalBottomSheet` (and the [RavenBottomSheet] wrapper over it)
 * be found and driven by the Compose test rule under Robolectric?
 *
 * If these pass, the ~560 lines of sheet-only composables in this module become testable.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SheetProbeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `raven bottom sheet exposes its content and tag`() {
        compose.setContent {
            RavenTheme {
                RavenBottomSheet(onDismissRequest = {}, title = "探针标题") {
                    Text("探针正文")
                }
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("探针正文").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("探针正文").assertIsDisplayed()
        compose.onNodeWithTag("raven_bottom_sheet").assertExists()
    }

    @Test
    fun `audio speed sheet renders presets and reports the tapped speed`() {
        val picked = mutableListOf<Float>()
        compose.setContent {
            RavenTheme {
                AudioSpeedSheet(
                    currentSpeed = 1.0f,
                    seekStepSeconds = 15,
                    onDismiss = {},
                    onSelectSpeed = { speed -> picked += speed },
                    onSelectSeekStep = {},
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("播放倍速").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("播放倍速").assertExists()
        val preset = AudioWorkViewModel.AUDIO_SPEED_PRESETS.first { it != 1.0f }
        compose.onNodeWithText(formatAudioSpeedLabel(preset)).performClick()
        compose.runOnIdle { assertEquals(listOf(preset), picked) }
    }
}

