package com.raven.app

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.designsystem.component.AccountActionButton
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.IwaraSitePlugin
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class AccountWriteAndroidTest {
    @get:Rule val compose = createComposeRule()
    private val store = InMemorySiteSessionStore().apply { saveBearerToken(SiteId.IWARA, "fixture", "reader") }
    private val writes = AtomicInteger()
    private val opened = mutableStateOf(true)
    private val item = MediaItem(SiteId.IWARA, "7", "https://www.iwara.tv/video/7", MediaKind.VIDEO, "Work")
    private val http = object : HttpClientAdapter {
        override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
            val data = when {
                request.method != SiteHttpMethod.GET -> {
                    writes.incrementAndGet()
                    "{}"
                }
                request.url.endsWith("/user") -> """{"user":{"id":"reader"}}"""
                else -> """{"id":"7","user":{"id":"42","name":"Artist","following":${writes.get() > 0}}}"""
            }
            return SiteHttpResponse(200, request.url, body = data.encodeToByteArray())
        }
    }

    private fun show() {
        val plugin = IwaraSitePlugin(http, store)
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                if (opened.value) {
                    AccountActionSheet(item, "Iwara", plugin.accountWriter, onDismiss = { opened.value = false }) { true }
                }
            }
        }
    }

    private fun label(text: String) = compose.onNodeWithText(text).also {
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        it.assertIsDisplayed()
    }

    @Test fun verifiedBaseRegistersExactlyTheNineSupportedSites() {
        val app = GlobalContext.get()
        val ready = runBlocking { withTimeout(30_000) { app.get<SiteBootstrap>().awaitNavigation() } }
        assertEquals(SiteStartup.READY, ready)
        val registry = app.get<SiteRegistry>()
        val expected = setOf(
            SiteId.HANIME1, SiteId.R34V, SiteId.IWARA, SiteId.EHENTAI, SiteId.EXHENTAI,
            SiteId.MANGACOPY, SiteId.RELAMANHUA, SiteId.COPYNOVEL, SiteId.ASMR100,
        )
        assertEquals(SiteId.ALL_LIVE + SiteId.FROZEN, registry.builtIns.map { it.id })
        val writers = registry.builtIns.mapNotNull { plugin ->
            plugin.accountWriter?.let {
                assertEquals(plugin.id, it.site)
                it.site
            }
        }
        assertEquals(expected, writers.toSet())
    }

    @Test fun privateModeAndSourceReplacementRemoveTheRealEntryAndPendingReview() {
        val plugin = IwaraSitePlugin(http, store)
        val registry = SiteRegistry(listOf(plugin))
        val settings = mutableStateOf(AppSettings(incognitoMode = true))
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                AccountActionHost(settings.value, registry, { settings.value.isIncognitoForSite(it) }) {
                    AccountActionButton(item)
                }
            }
        }
        compose.onNodeWithText("原站账号操作").assertDoesNotExist()
        compose.runOnIdle { settings.value = AppSettings() }
        label("原站账号操作").performClick()
        label("关注 Artist").performClick()
        label("确认关注 Artist")
        compose.runOnIdle { settings.value = AppSettings(incognitoSiteIds = setOf(item.siteId.value)) }
        compose.onNodeWithText("确认关注 Artist").assertDoesNotExist()
        compose.onNodeWithText("原站账号操作").assertDoesNotExist()
        compose.runOnIdle {
            registry.install(SiteCatalog(listOf(plugin), signedOrigins = setOf(plugin.id)))
            settings.value = AppSettings()
        }
        compose.onNodeWithText("原站账号操作").assertDoesNotExist()
        assertEquals(0, writes.get())
    }

    @Test fun confirmationIsExplicitAndRefreshNeverReplays() {
        show()
        label("关注 Artist").performClick()
        label("返回选择").performClick()
        label("关注 Artist").performClick()
        assertEquals(0, writes.get())
        label("确认关注 Artist").performClick()
        label("已重新核对，原站当前状态与所选一致。")
        label("重新核对").performClick()
        label("取消关注 Artist").performClick()
        label("关闭").performClick()
        compose.runOnIdle { opened.value = true }
        label("取消关注 Artist")
        assertEquals(1, writes.get())
    }

    @Test fun switchingAccountsClosesAnOutstandingConfirmation() {
        show()
        label("关注 Artist").performClick()
        label("确认关注 Artist")
        store.saveBearerToken(SiteId.IWARA, "second", "another")
        compose.waitUntil(5_000) { !opened.value }
        assertEquals(0, writes.get())
    }
}
