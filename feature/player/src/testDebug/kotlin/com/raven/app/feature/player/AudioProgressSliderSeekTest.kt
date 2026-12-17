package com.raven.app.feature.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Regression coverage for the audio progress slider: clean tap, TalkBack `setProgress` and keyboard
 * stepping all invoke `onValueChange` + `onValueChangeFinished` in the same frame, so the finish
 * handler must seek to the just-picked fraction rather than to the previous frame's value (which
 * used to be the initial `0f`, snapping playback back to the start).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioProgressSliderSeekTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun `talkback setProgress seeks to the picked fraction in the same frame`() {
        val seekTargets = mutableListOf<Long>()
        var active by mutableStateOf(true)
        var positionMs by mutableLongStateOf(30_000L)
        val durationMs = 120_000L
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        AudioProgressBar(
                            active = active,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            onSeekTo = {
                                seekTargets += it
                                positionMs = it
                            },
                        )
                    }
                }
            }
            val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.75f) }
            compose.waitForIdle()
            assertEquals(listOf(90_000L), seekTargets)

            // A second step in the same composition must move from the latest fraction, not 0.
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
            compose.waitForIdle()
            assertEquals(listOf(90_000L, 30_000L), seekTargets)

            // Stopping playback must drop any in-flight drag so a stale fraction never sticks.
            scenario.onActivity { active = false }
            compose.waitForIdle()
            scenario.onActivity { active = true }
            compose.waitForIdle()
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
            compose.waitForIdle()
            assertEquals(listOf(90_000L, 30_000L, 60_000L), seekTargets)
        }
    }

    @Test
    fun `drag holder keeps latest fraction across same frame callbacks and resets on disable`() {
        val drag = AudioProgressDragState()
        drag.syncSeekable(true)
        drag.onValueChange(0.6f)
        assertEquals(72_000L, drag.consumeSeekTarget(active = true, durationMs = 120_000L))
        assertFalse(drag.dragging)

        drag.onValueChange(0.1f)
        assertNull(drag.consumeSeekTarget(active = false, durationMs = 120_000L))
        assertFalse(drag.dragging)

        // Disabling after playback stopped must clear a dangling drag; re-enabling keeps working.
        drag.onValueChange(0.4f)
        assertTrue(drag.dragging)
        drag.syncSeekable(false)
        assertFalse(drag.dragging)
        drag.syncSeekable(true)
        drag.onValueChange(0.8f)
        assertEquals(96_000L, drag.consumeSeekTarget(active = true, durationMs = 120_000L))
        assertFalse(drag.dragging)
    }
}
