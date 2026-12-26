package com.raven.app.feature.browse

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoadedFeedFiltersTest {
    @get:Rule val compose = createComposeRule()

    private val work = MediaItem(
        SiteId.ASMR100, "RJ123", "work", MediaKind.AUDIO, "Rain", durationSeconds = 3600,
        tags = listOf(TagRef("sea", "海边")), extra = mapOf("vas" to "Iris", "filter.字幕" to "带字幕"),
    )
    private val items = listOf(work, work.copy(id = "RJ456", durationSeconds = 7800, extra = emptyMap()))

    @Test fun localSearchIntersectsWordsAndPluginChoicesWithoutChangingNativeIds() {
        val index = LoadedFeedIndex(items)
        val choice = LoadedSelection("RaIN 海边 iris").pick("字幕", "带字幕")
        assertEquals(listOf(work), index.filter(choice))
        assertEquals(listOf(work), index.filter(LoadedSelection("rj123")))
        assertTrue(index.filter(choice.pick("时长", "2 小时及以上")).isEmpty())
        assertEquals(listOf("1 小时至不足 2 小时", "2 小时及以上"), index.choices["时长"])
        assertEquals(items, index.filter(LoadedSelection()))
    }

    @Test fun pageCountIsNeverConfusedWithChapterCountAndUnknownDataIsOmitted() {
        val album = work.copy(siteId = SiteId.FOURKUP, kind = MediaKind.PHOTO, pageCount = 20, extra = emptyMap())
        val serial = album.copy(siteId = SiteId.MANWA2, kind = MediaKind.SERIAL_COMIC)
        val index = LoadedFeedIndex(listOf(album, serial, album.copy(pageCount = null)))
        assertEquals(listOf(album), index.filter(LoadedSelection().pick("页数", "20 至 49 页")))
        assertEquals(setOf("页数"), index.choices.keys)
    }

    @Test fun repeatedTagsAndRankLabelsRetainTheUnderlyingAccessNotice() {
        val tagged = items + work.copy(id = "RJ789", tags = emptyList())
        val index = LoadedFeedIndex(tagged)
        assertEquals(listOf("海边"), index.choices["常见标签"])
        assertEquals(items, index.filter(LoadedSelection().pick("常见标签", "海边")))
        val restricted = work.copy(extra = mapOf("accessLabel" to "阅读受限", "badge" to "新上榜"))
        assertEquals("新上榜 · 阅读受限", restricted.galleryBadge)
    }

    @Test fun localFilteringPausesAutoPagingAndOnlyLoadsOnExplicitRequest() {
        val open = mutableStateOf(true)
        val initial = SiteFeedUiState(items = items, isLoading = false, hasMore = true)
        var visible = initial
        var requests = 0
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                visible = loadedMediaFilter(initial, open.value, { open.value = false }) { requests++ }
            }
        }
        compose.onNodeWithText("标题、作者、标签或编号").performTextInput("Rain")
        compose.onNodeWithText("带字幕").performScrollTo().performClick()
        compose.onNodeWithText("查看 1 项").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(work), visible.items)
            assertFalse(visible.hasMore)
            assertEquals(0, requests)
        }
        compose.onNodeWithText("再载一页").performClick()
        compose.onNodeWithText("清除").performClick()
        compose.runOnIdle {
            assertEquals(1, requests)
            assertEquals(initial, visible)
        }
    }
}
