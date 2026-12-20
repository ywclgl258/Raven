package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.PanOffset
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReaderGestureRegressionTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `strip canvas without edge-turn callback keeps zoom on edge drag`() {
        val transform = ReaderZoomState(mutableStateOf(IntSize(200, 400)))
        transform.zoom = 2.5f
        transform.viewportSize = IntSize(200, 400)
        compose.setContent {
            RavenTheme {
                Box(
                    modifier = Modifier
                        .size(200.dp, 400.dp)
                        .testTag("strip")
                        .readerCanvasGestures(
                            key = Unit,
                            transform = transform,
                            geometry = ReaderCanvasGestureGeometry(ReaderFit.WIDTH, 0),
                            onTap = {},
                            onHorizontalEdgeTurn = null,
                        ),
                )
            }
        }
        compose.onNodeWithTag("strip").performTouchInput {
            swipe(Offset(50f, height / 2f), Offset(width - 10f, height / 2f), durationMillis = 200)
        }
        compose.waitForIdle()
        assertEquals(2.5f, transform.zoom, 0.001f)
    }

    @Test
    fun `paged edge turn fires once even when the drag continues past the threshold`() {
        var turns = 0
        val transform = ReaderZoomState(mutableStateOf(IntSize(200, 200)))
        transform.zoom = 2.5f
        transform.viewportSize = IntSize(200, 200)
        val geometry = ReaderCanvasGestureGeometry(
            fit = ReaderFit.WIDTH,
            cropPercent = 0,
            source = com.raven.app.core.media.reader.SourceCropBounds(0, 0, 2000, 800),
            singlePage = true,
        )
        val limit = geometry.limit(transform.viewportSize, transform.zoom)
        // Start near the right edge so the leftward drag pins the pan against the edge, then
        // keeps pushing past it (overflow > 72dp threshold).
        transform.pan = PanOffset(limit.maxX - 20f, 0f)
        compose.setContent {
            RavenTheme {
                Box(
                    modifier = Modifier
                        .size(200.dp, 200.dp)
                        .testTag("paged")
                        .readerCanvasGestures(
                            key = Unit,
                            transform = transform,
                            geometry = geometry,
                            onTap = {},
                            onHorizontalEdgeTurn = { turns++ },
                        ),
                )
            }
        }
        compose.onNodeWithTag("paged").performTouchInput {
            val y = height / 2f
            val startX = width - 10f
            val leftwardStep = (width * 0.03f).coerceAtLeast(4f)
            var x = startX
            down(Offset(x, y))
            repeat(70) {
                x -= leftwardStep
                moveTo(Offset(x, y))
                advanceEventTime(8)
            }
            up()
        }
        compose.waitForIdle()
        assertEquals("turns=$turns zoom=${transform.zoom} pan=${transform.pan} limit=$limit", 1, turns)
        assertEquals(1f, transform.zoom, 0.001f)
    }

    @Test
    fun `slider stays put across digit boundaries and commits the final preview only on release`() {
        val current = mutableStateOf(9)
        val commits = mutableListOf<Int>()
        compose.setContent {
            RavenTheme {
                ReaderPageSlider(
                    scrub = rememberPageScrub(current.value, 125, { commits += it; current.value = it }),
                    isRtl = false,
                    onJumpToPage = { current.value = it },
                )
            }
        }
        val track = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
        val initial = track.fetchSemanticsNode().boundsInRoot
        track.performTouchInput {
            down(percentOffset(0.1f, 0.5f))
            moveTo(percentOffset(0.95f, 0.5f))
        }
        compose.runOnIdle { assertEquals(emptyList<Int>(), commits) }
        assertEquals(initial, track.fetchSemanticsNode().boundsInRoot)
        track.performTouchInput { up() }
        compose.runOnIdle { check(commits.single() in 100..125) }
        assertEquals(initial, track.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun `page jump field keeps typed text when external page changes while editing`() {
        val currentPage = mutableStateOf(2)
        val jumps = mutableListOf<Int>()
        compose.setContent {
            RavenTheme {
                ReaderPageSlider(
                    scrub = rememberPageScrub(currentPage.value, 10, { jumps += it }),
                    isRtl = false,
                    onJumpToPage = { jumps += it },
                )
            }
        }
        compose.onNodeWithTag("reader_page_jump_field").performClick()
        compose.onNodeWithTag("reader_page_jump_input").performTextReplacement("7")
        compose.runOnIdle { currentPage.value = 5 }
        compose.waitForIdle()
        compose.onNodeWithTag("reader_page_jump_input").assertTextContains("7")
        compose.onNodeWithTag("reader_page_jump_cancel").performClick()
        compose.runOnIdle { assertEquals(emptyList<Int>(), jumps) }
        compose.onNodeWithTag("reader_page_jump_field").performClick()
        val input = compose.onNodeWithTag("reader_page_jump_input")
        val confirm = compose.onNodeWithTag("reader_page_jump_confirm")
        input.performTextReplacement("11")
        confirm.assertIsNotEnabled()
        input.performTextReplacement("9")
        confirm.performClick()
        compose.runOnIdle { assertEquals(listOf(9), jumps) }
    }
}
