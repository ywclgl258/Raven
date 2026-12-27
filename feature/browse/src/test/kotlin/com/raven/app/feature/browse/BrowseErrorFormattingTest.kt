package com.raven.app.feature.browse

import app.cash.turbine.test
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.network.SiteHttpErrorMapper
import com.raven.app.core.sitespi.SiteRegistry
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun `network errors use the retained cause and require evidence before claiming the device is offline`() {
        val cause = UnknownHostException("Unable to resolve host fixture.invalid")
        val dnsError = SiteHttpErrorMapper.fromThrowable(cause)
        assertTrue(dnsError.cause === cause)
        assertTrue(dnsError.toBrowseErrorMessage().contains("解析站点地址"))
        assertFalse(dnsError.toBrowseErrorMessage().contains("fixture.invalid"))
        assertTrue(dnsError.toBrowseFailure().message.contains("解析站点地址"))
        assertTrue(dnsError.toBrowseFailure(deviceConnected = true).message.contains("解析站点地址"))
        assertTrue(dnsError.toBrowseFailure(deviceConnected = false).message.contains("设备未连接网络"))
        assertFalse(dnsError.toBrowseFailure().message.contains("fixture.invalid"))

        val httpError = SiteException.Network("HTTP 503 for https://fixture.invalid")
        assertFalse(httpError.toBrowseFailure(deviceConnected = false).message.contains("设备未连接网络"))
        assertFalse(httpError.toBrowseFailure().message.contains("fixture.invalid"))
    }

    @Test
    fun `timeouts login and human verification have distinct user messages`() {
        val timeout = SiteHttpErrorMapper.fromThrowable(SocketTimeoutException("failed endpoint"))
        val callTimeout = SiteHttpErrorMapper.fromThrowable(InterruptedIOException("timeout"))
        assertTrue(timeout.toBrowseFailure().message.contains("超时"))
        assertTrue(callTimeout.toBrowseFailure().message.contains("超时"))
        val tls = SiteException.Network("wrapped", cause = SSLHandshakeException("certificate error"))
        assertTrue(tls.toBrowseFailure().message.contains("安全连接验证失败"))
        assertFalse(tls.toBrowseFailure().message.contains("certificate error"))
        val auth = IllegalStateException("wrapped", SiteException.AuthRequired()).toBrowseFailure()
        assertTrue(auth.authRequired)
        assertTrue(auth.message.contains("登录"))
        val challenge = SiteException.Forbidden(isChallenge = true, message = "403 raw response").toBrowseFailure()
        assertFalse(challenge.authRequired)
        assertTrue(challenge.message.contains("人机验证"))
        assertFalse(challenge.message.contains("403"))
        val restricted = SiteException.RegionRestricted(SiteId.JAV_GURU).toBrowseFailure()
        assertTrue(restricted.connectionIssue)
        assertFalse(restricted.authRequired)
        assertTrue(restricted.message.contains("地区"))
    }

    @Test
    fun `toBrowseErrorMessage tells users to wait after rate limiting`() {
        val withRetry = SiteException.RateLimited(retryAfterSeconds = 30L, siteId = SiteId.R34V).toBrowseErrorMessage()
        assertTrue("Expected rate-limit hint, got: $withRetry", withRetry.contains("限流"))
        assertTrue("Expected retry seconds, got: $withRetry", withRetry.contains("30"))

        val defaultRateLimited = SiteException.RateLimited(siteId = SiteId.R34V).toBrowseErrorMessage()
        assertTrue("Expected Chinese rate-limit hint, got: $defaultRateLimited", defaultRateLimited.contains("限流"))
        assertTrue("Expected wait guidance, got: $defaultRateLimited", defaultRateLimited.contains("稍后"))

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
                    sections = listOf(SiteSectionSpec("private", "我的收藏", requiresAuth = true)),
                ),
                homeHandler = { throw nextError },
            )
            val registry = SiteRegistry(listOf(r34Plugin))
            val connected = MutableStateFlow(true)
            val vm = HomeViewModel(
                siteRegistry = registry,
                preferencesRepository = harness.preferencesRepository,
                historyRepository = harness.historyRepository,
                favoriteRepository = harness.favoriteRepository,
                shelfRepository = harness.shelfRepository,
                browsePositionRepository = harness.browsePositionRepository,
                dispatchers = harness.dispatchers,
                dependencies = HomeViewModelDependencies(networkConnected = connected),
            )

            vm.uiState.test {
                advanceUntilIdle()
                val rateLimitedState = expectMostRecentItem()
                assertFalse("RateLimited must not show auth gate", rateLimitedState.authGateRequired)
                assertTrue(rateLimitedState.channelAccess.isAuthenticated)
                assertNotNull(rateLimitedState.errorMessage)
                assertTrue(rateLimitedState.errorMessage!!.contains("限流"))
                assertTrue(rateLimitedState.errorMessage.contains("20 秒"))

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
                assertTrue(forbiddenState.errorMessage!!.contains("路线") || forbiddenState.errorMessage.contains("节点"))

                connected.value = false
                nextError = SiteHttpErrorMapper.fromThrowable(UnknownHostException("private.invalid"))
                vm.refresh()
                advanceUntilIdle()
                val offlineState = expectMostRecentItem()
                assertTrue(offlineState.connectionIssue)
                assertTrue(offlineState.errorMessage.orEmpty().contains("设备未连接网络"))
                assertFalse(offlineState.errorMessage.orEmpty().contains("private.invalid"))

                // Genuine AuthRequired still opens the auth gate.
                nextError = SiteException.AuthRequired("此页面需要登录，请在设置中登录", siteId = SiteId.R34V)
                vm.refresh()
                advanceUntilIdle()
                val authState = expectMostRecentItem()
                assertTrue("AuthRequired must show auth gate", authState.authGateRequired)
                assertTrue(authState.channelAccess.isLocked(authState.accountSections.single()))

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun accessGatesKeepTheReasonButNeverEchoRawCredentialsOrLinks() {
        val hints = mapOf(
            "已检测到共享账号，ExHentai 暂未放行，请在原站核对访问权限" to "未放行",
            "ExHentai 会话已失效，请重新登录" to "会话已失效",
            "本站年龄确认：已授权自动恢复，可在站点设置关闭。" to "已授权自动恢复",
            "本站年龄确认：未授权自动恢复。" to "未授权自动恢复",
            "unknown" to "登录",
        )
        for ((raw, expected) in hints) {
            val failure = SiteException.AuthRequired("$raw https://example.invalid/private?token=sample").toBrowseFailure()
            assertTrue(failure.authRequired)
            assertTrue(failure.message.contains(expected))
            assertFalse(failure.message.contains("private"))
            assertFalse(failure.message.contains("sample"))
        }
    }
}
