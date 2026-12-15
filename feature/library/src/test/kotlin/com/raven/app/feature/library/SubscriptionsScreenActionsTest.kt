package com.raven.app.feature.library

import app.cash.turbine.test
import com.raven.app.core.model.InboxSourceKind
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SeriesFollow
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.UpdateInboxItem
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.database.repository.followSeries
import com.raven.app.core.database.repository.observeSeriesFollows
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SubscriptionsScreenActionsTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun inboxItem(id: String) = UpdateInboxItem(
        id = id,
        sourceKind = InboxSourceKind.TAG_SUBSCRIPTION,
        sourceId = "tag:example",
        sourceLabel = "Example",
        item = sampleMedia(SiteId.NHENTAI, "c-$id", MediaKind.COMIC),
        discoveredAt = 10L,
    )

    @Test
    fun `filters mark-read and tutorial actions reshape the subscriptions state`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("subs_actions"))
        harness.subscriptionRepository.upsertInboxItems(listOf(inboxItem("i1")))
        harness.preferencesRepository.tutorials.resetAllTutorials()
        val viewModel = SubscriptionsViewModel(
            subscriptionRepository = harness.subscriptionRepository,
            preferencesRepository = harness.preferencesRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
        )
        val actions = subscriptionsScreenActions(viewModel)

        viewModel.uiState.test {
            awaitItem()
            advanceUntilIdle()
            val loaded = expectMostRecentItem()
            assertEquals(1, loaded.inboxItems.size)
            assertTrue(loaded.showSubscriptionsTutorial)

            viewModel.selectTab(SubscriptionsTab.FEED)
            actions.inbox.updateInboxSearchQuery("clip")
            actions.inbox.setInboxUnreadOnly(true)
            actions.inbox.selectInboxSourceFilter(InboxSourceFilter.TAG_SUBSCRIPTION)
            actions.inbox.selectInboxSiteFilter(SiteId.NHENTAI)
            actions.groups.selectSubscriptionSite(SiteId.R34V)
            advanceUntilIdle()

            val filtered = expectMostRecentItem()
            assertEquals(SubscriptionsTab.FEED, filtered.selectedTab)
            assertEquals("clip", filtered.inboxSearchQuery)
            assertTrue(filtered.inboxUnreadOnly)
            assertEquals(InboxSourceFilter.TAG_SUBSCRIPTION, filtered.inboxSourceFilter)
            assertEquals(SiteId.NHENTAI, filtered.inboxSiteFilter)
            assertEquals(SiteId.R34V, filtered.selectedSiteId)

            actions.inbox.updateInboxSearchQuery("")
            actions.inbox.setInboxUnreadOnly(false)
            actions.inbox.selectInboxSourceFilter(InboxSourceFilter.ALL)
            actions.inbox.selectInboxSiteFilter(null)
            advanceUntilIdle()

            actions.inbox.markRead("i1")
            advanceUntilIdle()
            assertEquals(0, expectMostRecentItem().unreadCount)

            actions.inbox.markUnread("i1")
            advanceUntilIdle()
            assertEquals(1, expectMostRecentItem().unreadCount)

            actions.inbox.markAllRead()
            advanceUntilIdle()
            val afterAllRead = expectMostRecentItem()
            assertEquals(0, afterAllRead.unreadCount)
            assertEquals("已将当前筛选的 1 条更新标为已读", afterAllRead.message)

            actions.ui.completeSubscriptionsTutorial()
            advanceUntilIdle()
            assertFalse(expectMostRecentItem().showSubscriptionsTutorial)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `series follow actions cache unread mark read auto download and unfollow`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("subs_series"))
        val follow = SeriesFollow(
            siteId = SiteId.MANGACOPY,
            seriesId = "series",
            title = "Series Title",
            url = "https://mangacopy.example/comic/series",
        )
        harness.subscriptionRepository.followSeries(
            follow,
            listOf(sampleMedia(SiteId.MANGACOPY, "series:1", MediaKind.SERIAL_COMIC)),
        )
        val row = SeriesFollowRow(follow, emptyList())
        harness.subscriptionRepository.upsertInboxItems(
            listOf(
                UpdateInboxItem(
                    id = "s1",
                    sourceKind = InboxSourceKind.SERIES_FOLLOW,
                    sourceId = row.key,
                    sourceLabel = "Series Title",
                    item = sampleMedia(SiteId.MANGACOPY, "series:2", MediaKind.SERIAL_COMIC),
                    discoveredAt = 5L,
                ),
            ),
        )
        val workbench = SeriesFollowWorkbenchViewModel(
            subscriptions = harness.subscriptionRepository,
            preferences = harness.preferencesRepository,
            downloads = harness.downloadGateway,
            network = NetworkMonitor(context = null, SystemProxySelector(), ConnectionPool()),
            dispatchers = harness.dispatchers,
            history = harness.historyRepository,
        )
        val actions = seriesFollowActions(workbench)

        actions.cacheUnread(row)
        advanceUntilIdle()
        assertEquals(1, harness.downloadGateway.enqueuedBatches.size)
        assertEquals("Series Title", harness.downloadGateway.enqueuedBatches.single().second)

        actions.markRead("s1")
        advanceUntilIdle()
        assertEquals(0, harness.subscriptionRepository.observeInbox().first().count { !it.isRead })

        actions.setAutoDownload(follow, true)
        advanceUntilIdle()
        assertTrue(harness.subscriptionRepository.observeSeriesFollows().first().single().autoDownload)

        actions.unfollow(follow)
        advanceUntilIdle()
        assertEquals("已取消追更「Series Title」", workbench.message.value)
        assertEquals(0, harness.subscriptionRepository.observeSeriesFollows().first().size)

        actions.clearMessage()
        assertNull(workbench.message.value)
    }
}
