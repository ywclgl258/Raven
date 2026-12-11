package com.raven.app.feature.player

import app.cash.turbine.test
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerSkipRuleDeletionTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `failed deletion retains the active rule until deletion is retried`() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        val item = sampleVideoItem(SiteId.R34V, "ep1", title = "Cyber Odyssey EP01")
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(item.siteId),
            detailHandler = { VideoDetail(item = item, streams = sampleStreams(item.id)) },
        )
        val viewModel = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(item.siteId, item.id, item.url, title = item.title),
        )
        viewModel.uiState.test {
            advanceUntilIdle()
            viewModel.saveSkipRule(0, 90, 0, autoSkip = false)
            advanceUntilIdle()
            val rule = viewModel.uiState.value.local.activeSkipRule
            assertNotNull(rule)
            val key = viewModel.uiState.value.local.activeSkipSeriesKey
            viewModel.sideEffects.test {
                harness.seriesSkipRuleDao.deleteFailure = IOException("database unavailable")
                viewModel.clearSkipRule()
                assertEquals(PlayerSideEffect.ShowMessage("无法清除跳过规则：database unavailable"), awaitItem())
                advanceUntilIdle()
                assertEquals(rule, viewModel.uiState.value.local.activeSkipRule)
                assertEquals(rule, harness.seriesSkipRuleRepository.getRule(item.siteId, key))
                expectNoEvents()

                harness.seriesSkipRuleDao.deleteFailure = null
                viewModel.clearSkipRule()
                assertEquals(PlayerSideEffect.ShowMessage("已清除该系列跳过规则"), awaitItem())
                advanceUntilIdle()
                assertNull(viewModel.uiState.value.local.activeSkipRule)
                assertNull(harness.seriesSkipRuleRepository.getRule(item.siteId, key))
            }
            cancelAndIgnoreRemainingEvents()
        }
    }
}
