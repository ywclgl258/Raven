package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BrowseErrorFormattingTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `isAuthError only flags AuthRequired and never misclassifies Forbidden or RateLimited`() {
        assertTrue(SiteException.AuthRequired("需要登录", siteId = SiteId.R34V).isAuthError())
        assertFalse(SiteException.Forbidden(isChallenge = false, message = "HTTP 403", siteId = SiteId.R34V).isAuthError())
        assertFalse(SiteException.Forbidden(isChallenge = true, message = "CF", siteId = SiteId.R34V).isAuthError())
        assertFalse(SiteException.RateLimited(retryAfterSeconds = 30L, siteId = SiteId.R34V).isAuthError())
        assertFalse(SiteException.Network("timeout", siteId = SiteId.R34V).isAuthError())
    }

    @Test
    fun `toBrowseErrorMessage explains rate limits with route-switch guidance`() {
        val withRetry = SiteException.RateLimited(retryAfterSeconds = 30L, siteId = SiteId.R34V).toBrowseErrorMessage()
        assertTrue("Expected rate-limit hint, got: $withRetry", withRetry.contains("限流"))
        assertTrue("Expected route-switch hint, got: $withRetry", withRetry.contains("路线") || withRetry.contains("节点"))
        assertTrue("Expected retry seconds, got: $withRetry", withRetry.contains("30"))

        val defaultRateLimited = SiteException.RateLimited(siteId = SiteId.R34V).toBrowseErrorMessage()
        assertTrue("Expected Chinese rate-limit hint, got: $defaultRateLimited", defaultRateLimited.contains("限流"))
        assertTrue("Expected route-switch hint, got: $defaultRateLimited", defaultRateLimited.contains("路线") || defaultRateLimited.contains("节点"))

        val plainForbidden = SiteException.Forbidden(isChallenge = false, message = "", siteId = SiteId.R34V).toBrowseErrorMessage()
        assertTrue("Expected route-switch hint on 403 fallback, got: $plainForbidden", plainForbidden.contains("路线") || plainForbidden.contains("节点"))
        assertFalse("Plain 403 fallback should not claim login required, got: $plainForbidden", plainForbidden.contains("登录"))
    }

    @Test
    fun `HomeViewModel shows rate-limit and 403 errors as normal error state instead of auth gate`() =
        runTest(mainDispatcherRule.dispatcher) {
            val harness = BrowseTestHarness(mainDispatcherRule.dispatcher)
            var nextError: SiteException = SiteException.RateLimited(
                retryAfterSeconds = 20L,
                message = "Rule34Video 已触发限流，建议切换代理路线/节点或稍后重试",
                siteId = SiteId.R34V,
            )
            val r34Plugin = FakeSitePlugin(
                descriptor = SiteDescriptor(
                    id = SiteId.R34V,
                    displayName = "Rule34Video",
                    shortName = "R34V",
                    primaryKind = MediaKind.VIDEO,
                    supportedKinds = setOf(MediaKind.VIDEO),
                    defaultHost = "rule34video.com",
                ),
                homeHandler = { throw nextError },
            )
            val registry = SiteRegistry(listOf(r34Plugin))
            val vm = HomeViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                blockedTermsRepository = harness.blockedTermsRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
            )

            vm.uiState.test {
                advanceUntilIdle()
                val rateLimitedState = expectMostRecentItem()
                assertFalse("RateLimited must not show auth gate", rateLimitedState.authGateRequired)
                assertNotNull(rateLimitedState.errorMessage)
                assertTrue(rateLimitedState.errorMessage!!.contains("限流"))
                assertTrue(rateLimitedState.errorMessage!!.contains("路线") || rateLimitedState.errorMessage!!.contains("节点"))

                // HTTP 403 Forbidden (non-challenge) must also not open the login gate.
                nextError = SiteException.Forbidden(
                    isChallenge = false,
                    message = "访问被站点拒绝或触发风控 (HTTP 403)，建议切换代理路线/节点或稍后重试",
                    siteId = SiteId.R34V,
                )
                vm.refresh()
                advanceUntilIdle()
                val forbiddenState = expectMostRecentItem()
                assertFalse("Plain 403 Forbidden must not show auth gate", forbiddenState.authGateRequired)
                assertNotNull(forbiddenState.errorMessage)
                assertTrue(forbiddenState.errorMessage!!.contains("路线") || forbiddenState.errorMessage!!.contains("节点"))

                // Genuine AuthRequired still opens the auth gate.
                nextError = SiteException.AuthRequired("此页面需要登录，请在设置中登录", siteId = SiteId.R34V)
                vm.refresh()
                advanceUntilIdle()
                val authState = expectMostRecentItem()
                assertTrue("AuthRequired must show auth gate", authState.authGateRequired)

                cancelAndIgnoreRemainingEvents()
            }
        }
}
