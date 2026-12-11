package com.raven.app.feature.player

import app.cash.turbine.test
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoStream
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.VideoSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerChallengeErrorTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun challengeErrorExposesVerificationStateAndClearsAfterRetrySucceeds() = runTest {
        val harness = PlayerTestHarness(mainDispatcherRule.dispatcher)
        var blocked = true
        val plugin = object : SitePlugin {
            override val descriptor = SiteDescriptor(
                id = SiteId.HANIME1,
                displayName = "Hanime1",
                primaryKind = MediaKind.VIDEO,
                defaultHost = "hanime1.me",
                capabilities = setOf(SiteCapability.FEED, SiteCapability.CHALLENGE_VERIFICATION),
            )
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String): VideoDetail {
                    if (blocked) {
                        throw SiteException.Forbidden(
                            isChallenge = true,
                            message = "站点触发浏览器验证挑战 (HTTP 403)",
                            siteId = SiteId.HANIME1,
                        )
                    }
                    return VideoDetail(
                        item = MediaItem(
                            siteId = SiteId.HANIME1,
                            id = "9001",
                            url = url,
                            kind = MediaKind.VIDEO,
                            title = "Verified Clip",
                        ),
                        streams = listOf(VideoStream("1080p", "1080p", "https://v.hanime1.me/9001.mp4")),
                    )
                }
            }
        }
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            initialArgs = PlayerLaunchArgs(SiteId.HANIME1, "9001", "https://hanime1.me/watch?v=9001"),
        )
        vm.uiState.test {
            advanceUntilIdle()
            val errorState = expectMostRecentItem()
            assertTrue(errorState.local.challengeRequired)
            assertTrue(errorState.local.supportsChallengeVerification)
            assertEquals("站点要求完成人机验证。", errorState.local.loadError)
            assertFalse(errorState.local.requiresAuth)

            blocked = false
            vm.retryLoad()
            advanceUntilIdle()

            val recovered = expectMostRecentItem()
            assertFalse(recovered.local.challengeRequired)
            assertNull(recovered.local.loadError)
            assertEquals("Verified Clip", recovered.title)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
