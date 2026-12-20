package com.raven.app.feature.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.media.reader.NormalizedCropRect
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun tallPageLoadingAndRetryStayInViewWithoutMovingThePage() {
        val error = mutableStateOf<String?>(null)
        val state = LazyListState()
        var retries = 0
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                        LazyColumn(state = state, modifier = Modifier.height(320.dp)) {
                            item(key = "page") {
                                StripReaderPageItem(
                                    pageNumber = 1, loadedPage = null, errorMessage = error.value,
                                    preservedAspectRatio = 0.2f, cropPercent = 0, colorFilter = null,
                                    autoTrim = NormalizedCropRect(), onRetry = { retries++ },
                                    statusModifier = Modifier.stripStatusPosition(state, "page"),
                                )
                            }
                        }
                    }
                }
            }
            compose.onNodeWithTag("reader_page_loading").assertIsDisplayed()
            compose.runOnIdle { error.value = "网络超时" }
            val retry = compose.onNodeWithTag("reader_retry_page")
            retry.assertIsDisplayed().performClick()
            compose.runOnIdle { state.requestScrollToItem(0, 600) }
            retry.assertIsDisplayed()
            compose.runOnIdle {
                assertEquals(600, state.firstVisibleItemScrollOffset)
                assertEquals(1, retries)
            }
        }
    }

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
    fun `short last page stays selected until manual scroll and long pages restore their offset`() {
        val pages = listOf(1, 2, 3)
        val mediaId = "book"
        val state = ReaderUiState(SiteId.LOCAL, mediaId, "", offlineOnly = true, pageNumbers = pages)
        val entries = pages.map { StripFeedEntry.PrimaryPage(mediaId, it) }
        val requests = MutableStateFlow<StripScrollRequest?>(null)
        var latest = Triple(0, emptySet<Int>(), 0)
        lateinit var list: LazyListState
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    list = rememberLazyListState()
                    StripReadingProgress(state, entries, list, null, requests, rememberReaderZoomState(Unit)) {
                        _, page, visible, offset, _, request ->
                        request?.applied = true
                        latest = Triple(page, visible.getValue(mediaId), offset)
                    }
                    LazyColumn(state = list, modifier = Modifier.height(200.dp).testTag("strip")) {
                        items(entries, key = { it.key }) { entry ->
                            val height = listOf(320.dp, 150.dp, 110.dp)[entry.pageNumber - 1]
                            Box(Modifier.fillMaxWidth().height(height))
                        }
                    }
                }
            }
            compose.runOnIdle { requests.value = StripScrollRequest(ReaderEvent.ScrollToPage(3)) }
            compose.runOnIdle {
                assertEquals(1, list.firstVisibleItemIndex)
                assertEquals(Triple(3, setOf(2, 3), 0), latest)
            }

            compose.onNodeWithTag("strip").performTouchInput {
                swipeDown(startY = 60f, endY = 90f, durationMillis = 700L)
            }
            compose.runOnIdle {
                assertEquals(2, latest.first)
                assertEquals(setOf(2, 3), latest.second)
                assertTrue(latest.third in 1 until 60)
                requests.value = StripScrollRequest(ReaderEvent.ScrollToPage(1, scrollOffsetPx = 100))
            }
            compose.runOnIdle { assertEquals(Triple(1, setOf(1), 100), latest) }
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
