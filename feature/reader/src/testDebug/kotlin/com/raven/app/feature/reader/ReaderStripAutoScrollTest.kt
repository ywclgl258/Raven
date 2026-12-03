package com.raven.app.feature.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "mdpi")
class ReaderStripAutoScrollTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun `parked smooth scroll observes next chapter becoming available`() {
        val current = sampleGalleryDetail(SiteId.MANGACOPY, "current", kind = MediaKind.SERIAL_COMIC)
        val next = current.item.copy(id = "next")
        val state = mutableStateOf(
            ReaderUiState(SiteId.MANGACOPY, current.item.id, current.item.url, offlineOnly = false, detail = current),
        )
        val entries = listOf(StripFeedEntry.PrimaryPage(current.item.id, 1))
        val touch = StripScrollTouch()
        var endEvents = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    val list = rememberLazyListState(initialFirstVisibleItemIndex = 1)
                    StripEndEffect(state.value, entries, list, touch) { endEvents++ }
                    LazyColumn(state = list, modifier = Modifier.height(200.dp)) {
                        item { Box(Modifier.fillMaxWidth().height(500.dp)) }
                        item { Box(Modifier.fillMaxWidth().height(50.dp)) }
                    }
                }
            }
            compose.runOnIdle {
                assertEquals(0, endEvents)
                state.value = state.value.copy(nextChapter = next, isChapterListReady = true)
            }
            compose.runOnIdle { assertEquals(1, endEvents) }
        }
    }

    @Test
    fun `long page scrolls by frame time and waits for release before resuming`() {
        val touch = StripScrollTouch()
        val reduced = mutableStateOf(false)
        val resumeAfterTouch = mutableStateOf(true)
        val enabled = mutableStateOf(true)
        lateinit var list: LazyListState
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    list = rememberLazyListState()
                    CompositionLocalProvider(LocalMotionReduced provides reduced.value) {
                        if (enabled.value) StripAutoScrollEffect(list, 80, touch)
                        LazyColumn(
                            state = list,
                            modifier = with(touch) {
                                Modifier.height(200.dp).observeTouches({ resumeAfterTouch.value }) {
                                    enabled.value = false
                                }
                            }.testTag("strip"),
                        ) {
                            item { Box(Modifier.fillMaxWidth().height(2000.dp)) }
                        }
                    }
                }
            }
            val strip = compose.onNodeWithTag("strip")
            fun offset() = compose.runOnIdle { list.firstVisibleItemScrollOffset }
            compose.mainClock.advanceTimeBy(160)
            val start = offset()
            compose.mainClock.advanceTimeBy(1_000)
            assertTrue(offset() - start in 75..85)

            strip.performTouchInput { down(center) }
            val held = offset()
            compose.mainClock.advanceTimeBy(2_000)
            assertEquals(held, offset())
            strip.performTouchInput { up() }
            compose.mainClock.advanceTimeBy(1_200)
            assertEquals(held, offset())
            compose.mainClock.advanceTimeBy(800)
            assertTrue(offset() > held)

            reduced.value = true
            compose.mainClock.advanceTimeBy(64)
            val still = offset()
            compose.mainClock.advanceTimeBy(1_000)
            assertEquals(still, offset())
            reduced.value = false
            resumeAfterTouch.value = false
            compose.mainClock.advanceTimeBy(160)
            strip.performTouchInput { down(center); up() }
            compose.runOnIdle {
                assertTrue("Manual touch must disable scrolling on down (resumeAt=${touch.resumeAtMs})", !enabled.value)
                assertTrue("Manual release must leave scrolling paused", touch.resumeAtMs == null)
            }
            compose.mainClock.advanceTimeBy(64)
            val stopped = offset()
            compose.mainClock.advanceTimeBy(2_000)
            assertEquals(stopped, offset())
            assertTrue(!enabled.value)
        }
    }
}
