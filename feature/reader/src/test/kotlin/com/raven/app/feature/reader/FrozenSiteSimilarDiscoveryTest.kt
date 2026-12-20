package com.raven.app.feature.reader

import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.SitePlugin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A frozen site keeps rendering its historical work, yet it must never pull fresh works into the
 * related rail: discovery stays an active-site feature.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FrozenSiteSimilarDiscoveryTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `frozen site never queries the feed for related discovery`() = runTest(mainDispatcherRule.dispatcher) {
        val harness = ReaderTestHarness(mainDispatcherRule.dispatcher, tempFolder.newFolder())
        var feedCalls = 0
        val plugin = object : SitePlugin {
            override val descriptor = sampleSiteDescriptor(SiteId.RETIRED_COSERSLOVE)
            override val feedSource = object : FeedSource {
                override suspend fun loadHome(language: ComicLanguage): HomeFeed =
                    HomeFeed(siteId = SiteId.RETIRED_COSERSLOVE)

                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    feedCalls++
                    return FeedPage(emptyList())
                }
            }
        }
        val detail = sampleGalleryDetail(
            siteId = SiteId.RETIRED_COSERSLOVE,
            mediaId = "frozen-book",
            pageCount = 2,
            tags = listOf(TagRef("tag-a", "Tag A")),
        ).let { value ->
            value.copy(
                item = value.item.copy(title = "Frozen Work", author = AuthorRef("a1", "Frozen Author")),
                related = listOf(
                    value.item.copy(id = "other-work", title = "Never Saved Work"),
                ),
            )
        }
        val state = MutableStateFlow(
            GalleryDetailUiState(
                siteId = SiteId.RETIRED_COSERSLOVE,
                mediaId = "frozen-book",
                url = detail.item.url,
                detail = detail,
            ),
        )
        val controller = GallerySimilarController(
            preferences = harness.preferencesRepository,
            scope = backgroundScope,
            dispatchers = harness.dispatchers,
            siteId = SiteId.RETIRED_COSERSLOVE,
            plugin = { plugin },
            state = { state.value },
            update = { transform -> state.value = transform(state.value) },
        )

        controller.refresh(detail, expectedMediaId = "frozen-book")
        advanceUntilIdle()

        assertEquals(0, feedCalls)
        // Neither fresh discovery nor the cached related list may point at unsaved works.
        assertTrue(controller.candidates(detail).isEmpty())
    }
}
