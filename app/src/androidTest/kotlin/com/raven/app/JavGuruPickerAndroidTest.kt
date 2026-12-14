package com.raven.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteHttpRequest
import com.raven.app.core.sitespi.SiteHttpResponse
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.feature.player.PlayerLaunchArgs
import com.raven.app.feature.player.PlayerTestTags
import com.raven.app.sites.video.JavGuruSitePlugin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.dsl.module

@RunWith(AndroidJUnit4::class)
class JavGuruPickerAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun playerShowsOneOrderedSitePickerForThisWork() {
        val page = """
            <h1>Sample</h1>
            <a id="wp-btn-iframe" data-localize="first">STREAM LU</a>
            <a id="wp-btn-iframe" data-localize="second">STREAM SB</a>
            <a id="wp-btn-iframe" data-localize="copy">STREAM LU</a>
            <a id="wp-btn-iframe" data-localize="file">Download</a>
        """.trimIndent()
        withExternalSheet(page) {
            compose.onAllNodesWithText("原站选源", substring = true).assertCountEquals(1)
            val row = hasText("原站选源 · LU、SB") and hasText("JAV.GURU") and hasClickAction()
            compose.onNode(row).assertIsDisplayed()
        }
    }

    @Test
    fun noPickerKeepsOrdinaryPageFallback() {
        withExternalSheet("""<h1>Sample</h1><a href="/ad">STREAM SB</a>""", viaSettings = true) {
            compose.onAllNodesWithText("原站选源", substring = true).assertCountEquals(0)
            compose.onNode(hasText("打开原网页") and hasClickAction()).assertIsDisplayed()
        }
    }

    private fun withExternalSheet(page: String, viaSettings: Boolean = false, checkSheet: () -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        runBlocking {
            assertEquals(SiteStartup.READY, withTimeout(60_000) { koin.get<SiteBootstrap>().awaitNavigation() })
        }
        val original = koin.get<SiteRegistry>()
        val work = "https://jav.guru/42/sample/"
        val plugin = JavGuruSitePlugin(object : HttpClientAdapter {
            override suspend fun execute(request: SiteHttpRequest): SiteHttpResponse {
                assertEquals(work, request.url)
                return SiteHttpResponse(200, work, body = page.encodeToByteArray())
            }
        })
        val fixtures = SiteRegistry(listOf(plugin))
        koin.loadModules(listOf(module { single { fixtures } }))
        try {
            val args = PlayerLaunchArgs(plugin.id, "42", work, autoplay = false)
            ActivityScenario.launch<PlayerActivity>(args.toIntent(app, PlayerActivity::class.java)).use {
                if (viaSettings) {
                    val more = compose.onNodeWithTag(PlayerTestTags.PLAYER_MORE_BUTTON)
                    compose.waitUntil(15_000) { more.isDisplayed() }
                    more.performClick()
                }
                val button = compose.onNodeWithText("站外播放")
                compose.waitUntil(15_000) { button.isDisplayed() }
                button.performClick()
                val sheet = compose.onNodeWithTag(PlayerTestTags.PLAYER_EXTERNAL_SHEET)
                compose.waitUntil(10_000) { sheet.isDisplayed() }
                checkSheet()
            }
        } finally {
            koin.loadModules(listOf(module { single { original } }))
        }
    }
}
