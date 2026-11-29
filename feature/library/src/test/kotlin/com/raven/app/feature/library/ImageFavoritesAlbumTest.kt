package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.repository.BookmarkRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImageFavoritesAlbumTest {
    @get:Rule
    val mainRule = MainDispatcherRule()

    @Test
    fun `groups keep same-titled works and same IDs on different sites separate`() {
        val first = favorite("first")
        val nextPage = favorite("next").copy(pageIndex = 2)
        val distinctWork = favorite("another-work").copy(mediaId = "another")
        val otherSite = favorite("other-site", SiteId.EVERIA)
        val images = listOf(first, otherSite, distinctWork, nextPage)

        val bySite = groupImageFavorites(images, ImageFavoritesGrouping.SITE)
        assertEquals(listOf(listOf(first, distinctWork, nextPage), listOf(otherSite)), bySite.values.toList())
        val byWork = groupImageFavorites(images, ImageFavoritesGrouping.WORK)
        assertEquals(listOf(listOf(first, nextPage), listOf(otherSite), listOf(distinctWork)), byWork.values.toList())
    }

    @Test
    fun `tag cache refreshes existing favorites and keeps tag namespaces distinct`() = runTest {
        val fixture = AlbumFixture()
        val first = favorite("first")
        val otherSite = favorite("other-site", SiteId.EVERIA)
        fixture.bookmarkRepository.saveImageFavorite(first)
        fixture.bookmarkRepository.saveImageFavorite(otherSite)
        val model = fixture.albumModel()

        model.uiState.test {
            awaitItem()
            advanceUntilIdle()
            assertEquals(2, expectMostRecentItem().items.size)
            fixture.mediaTagCacheRepository.upsertTags(first.siteId, first.mediaId, listOf(TagRef("artist:Example")))
            fixture.mediaTagCacheRepository.upsertTags(
                otherSite.siteId,
                otherSite.mediaId,
                listOf(TagRef("example", namespace = "character")),
            )
            advanceUntilIdle()
            val tags = expectMostRecentItem().tagOptions
            assertEquals(setOf("artist:example", "character:example"), tags.map { it.key }.toSet())
            model.selectTag(tags.single { it.namespace == "artist" })
            advanceUntilIdle()
            assertEquals(listOf(first.id), expectMostRecentItem().items.map { it.id })
            model.selectSiteFilter(otherSite.siteId)
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().items.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `partial export retries failed images without saving successful images again`() = runTest {
        val fixture = AlbumFixture()
        val first = favorite("first")
        val second = favorite("second", SiteId.EVERIA)
        fixture.bookmarkRepository.saveImageFavorite(first)
        fixture.bookmarkRepository.saveImageFavorite(second)
        val model = fixture.albumModel()
        val attempts = mutableListOf<String>()

        model.uiState.test {
            awaitItem()
            advanceUntilIdle()
            expectMostRecentItem()
            model.toggleSelection(first.id)
            model.toggleSelection(second.id)
            model.exportSelected { image ->
                attempts += image.id
                if (image.id == second.id) throw IOException()
            }
            advanceUntilIdle()
            val incomplete = expectMostRecentItem()
            assertEquals(setOf(first.id, second.id), attempts.toSet())
            assertEquals(setOf(second.id), incomplete.selection.ids)
            assertEquals("已保存 1 张，1 张导出失败", incomplete.message)

            attempts.clear()
            model.exportSelected { attempts += it.id }
            advanceUntilIdle()
            val complete = expectMostRecentItem()
            assertEquals(listOf(second.id), attempts)
            assertFalse(complete.selection.active)
            assertEquals(2, complete.totalCount)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private inner class AlbumFixture {
        private val transactions = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R = block()
        }
        val bookmarkRepository = BookmarkRepository(
            pageBookmarkDao = InMemoryPageBookmarkDao(),
            timeBookmarkDao = InMemoryTimeBookmarkDao(),
            imageFavoriteDao = InMemoryImageFavoriteDao(),
            transactionRunner = transactions,
        )
        val mediaTagCacheRepository = MediaTagCacheRepository(InMemoryMediaTagCacheDao(), transactions)

        fun albumModel() = ImageFavoritesViewModel(
            bookmarkRepository = bookmarkRepository,
            siteRegistry = SiteRegistry(emptyList()),
            dispatchers = CustomAppDispatchers(mainRule.dispatcher),
            mediaTagCacheRepository = mediaTagCacheRepository,
        )
    }

    private fun favorite(id: String, site: SiteId = SiteId.NHENTAI) = ImageFavorite(
        id = id,
        siteId = site,
        mediaId = "same-id",
        mediaTitle = "Artbook",
        pageUrl = "",
        imageUrl = "",
        pageIndex = 1,
    )
}
