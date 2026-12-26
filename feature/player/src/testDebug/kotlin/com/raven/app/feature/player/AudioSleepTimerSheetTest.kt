@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.playback.AudioSleepTimerState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the three sleep-timer branches: presets, stop-after-track and cancelling an active timer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioSleepTimerSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private class Recorder {
        val minutes = mutableListOf<Int>()
        var dismissals = 0
        var afterTrack = 0
        var cancels = 0
    }

    private fun render(state: AudioSleepTimerState, rec: Recorder) {
        compose.setContent {
            RavenTheme {
                AudioSleepTimerSheet(
                    sleepTimer = state,
                    onDismiss = { rec.dismissals++ },
                    onSetMinutes = { rec.minutes += it },
                    onSetAfterCurrentTrack = { rec.afterTrack++ },
                    onCancelTimer = { rec.cancels++ },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("睡眠定时").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `preset chip starts the timer and closes the sheet`() {
        val rec = Recorder()
        render(AudioSleepTimerState(), rec)

        compose.onNode(hasText("30 分钟") and hasClickAction()).performClick()
        compose.runOnIdle {
            assertEquals(listOf(30), rec.minutes)
            assertEquals(1, rec.dismissals)
        }
    }

    @Test
    fun `stop-after-current-track branch reports the choice and closes`() {
        val rec = Recorder()
        render(AudioSleepTimerState(), rec)

        compose.onNodeWithText("播完当前音轨后暂停").performClick()
        compose.runOnIdle {
            assertEquals(1, rec.afterTrack)
            assertEquals(1, rec.dismissals)
            assertEquals(emptyList<Int>(), rec.minutes)
        }
    }

    @Test
    fun `active timer shows countdown row and can be cancelled`() {
        val rec = Recorder()
        render(AudioSleepTimerState(remainingMs = 90_000L, durationMinutes = 30), rec)

        compose.onNodeWithText("定时倒计时中").assertIsDisplayed()
        compose.onNodeWithText("取消睡眠定时").performClick()
        compose.runOnIdle {
            assertEquals(1, rec.cancels)
            assertEquals(1, rec.dismissals)
        }
    }

    @Test
    fun `stop-after-track state shows the active row instead of a countdown`() {
        val rec = Recorder()
        render(AudioSleepTimerState(stopAfterCurrentTrack = true), rec)

        compose.onNodeWithText("已开启本轨播完暂停").assertIsDisplayed()
        compose.onNodeWithText("定时倒计时中").assertDoesNotExist()
    }

    @Test
    fun `custom duration button confirms the remembered minutes`() {
        val rec = Recorder()
        render(AudioSleepTimerState(), rec)

        compose.onNodeWithText("开启 30 分钟定时").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(30), rec.minutes)
            assertEquals(1, rec.dismissals)
        }
    }
}

