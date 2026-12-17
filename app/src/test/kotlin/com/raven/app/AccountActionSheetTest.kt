package com.raven.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.sites.video.IwaraSitePlugin
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A settings tick unrelated to incognito (update timestamps, audio speed, reader font) must not
 * recreate [AccountActionHost]'s remembered selection and close an open account sheet; only
 * enabling global or per-site incognito may dismiss and block it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccountActionSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val store = InMemorySiteSessionStore().apply { saveBearerToken(SiteId.IWARA, "fixture", "reader") }
    private val writes = AtomicInteger()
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

    private val plugin = IwaraSitePlugin(http, store)

    @Test
    fun unrelatedSettingsChangesKeepAnOpenSheetAndItsChosenMultiplier() {
        val registry = SiteRegistry(listOf(plugin))
        var settings by mutableStateOf(AppSettings())
        compose.setContent {
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                AccountActionHost(settings, registry, { settings.isIncognitoForSite(it) }) {
                    AccountActionButton(item)
                }
            }
        }
        clickAndWait("原站账号操作")
        clickAndWait("关注 Artist")
        waitForText("确认关注 Artist").assertIsDisplayed()
        // The chosen multiplier must still be pending, not submitted or reset.
        assertEquals(0, writes.get())

        compose.runOnIdle {
            settings = settings.copy(
                audioPlaybackSpeed = 1.5f,
                audioSeekStepSeconds = 30,
                novelFontFamily = "SERIF",
                webDavLastSyncAt = 1_700_000_000_000L,
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("确认关注 Artist").assertIsDisplayed()

        clickAndWait("确认关注 Artist")
        waitForText("已重新核对，原站当前状态与所选一致。").assertIsDisplayed()
        assertEquals(1, writes.get())

        // Incognito on the open site still dismisses the sheet and hides the entry.
        clickAndWait("重新核对")
        waitForText("取消关注 Artist").assertIsDisplayed()
        compose.runOnIdle { settings = settings.copy(incognitoMode = true) }
        compose.waitUntil(8_000) { compose.onAllNodesWithText("取消关注 Artist").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("取消关注 Artist").assertDoesNotExist()
        compose.onNodeWithText("原站账号操作").assertDoesNotExist()
        assertEquals(1, writes.get())
    }

    private fun clickAndWait(text: String) {
        waitForText(text).performClick()
        compose.waitForIdle()
    }

    private fun waitForText(text: String) = compose.onNodeWithText(text).also {
        compose.waitUntil(8_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }
}
