package com.raven.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SitePlugin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Renders the shared-link confirmation sheet for a resolvable link and for an unknown link, and
 * verifies the confirm/cancel contract carries the resolved link out of the sheet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SharedLinkSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val plugin = object : SitePlugin {
        override val descriptor = SiteDescriptor(
            id = SiteId.NHENTAI,
            displayName = "NHentai",
            shortName = "NH",
            primaryKind = MediaKind.COMIC,
            defaultHost = "nhentai.net",
        )
    }

    @Test
    fun resolvableGalleryLinkShowsPreviewAndConfirmsWithTheResolvedLink() {
        val resolved = ResolvedLink.Gallery(
            siteId = SiteId.NHENTAI,
            id = "177013",
            canonicalUrl = "https://nhentai.net/g/177013/",
            pageIndex = 3,
        )
        val confirmed = mutableListOf<ResolvedLink>()
        var dismissed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                SharedLinkConfirmationSheet(
                    prompt = SharedLinkPrompt(
                        rawText = "https://nhentai.net/g/177013/3/",
                        plugin = plugin,
                        resolved = resolved,
                    ),
                    onDismissRequest = { dismissed++ },
                    onConfirmOpen = { confirmed += it },
                )
            }
        }
        compose.mainClock.advanceTimeBy(600L)

        compose.onNodeWithText("打开分享链接").assertIsDisplayed()
        compose.onNodeWithText("已匹配 NHentai · 图集 · 第 3 页").assertIsDisplayed()
        compose.onNodeWithText("https://nhentai.net/g/177013/").assertIsDisplayed()
        compose.onNodeWithText("NH").assertIsDisplayed()

        compose.onNodeWithTag("shared_link_confirm_button").performClick()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(listOf<ResolvedLink>(resolved), confirmed)
        assertEquals(0, dismissed)
    }

    @Test
    fun unknownLinkOffersOnlyDismissAndNeverConfirms() {
        var dismissed = 0
        var confirmed = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                SharedLinkConfirmationSheet(
                    prompt = SharedLinkPrompt(
                        rawText = "https://unsupported.example.org/work/1",
                        plugin = null,
                        resolved = null,
                    ),
                    onDismissRequest = { dismissed++ },
                    onConfirmOpen = { confirmed++ },
                )
            }
        }
        compose.mainClock.advanceTimeBy(600L)

        compose.onNodeWithText("无法识别链接").assertIsDisplayed()
        compose.onNodeWithText("暂不支持该链接所属的站点或路径格式").assertIsDisplayed()
        compose.onNodeWithText("https://unsupported.example.org/work/1").assertIsDisplayed()

        compose.onNodeWithTag("shared_link_cancel_button").performClick()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    @Test
    fun cancellingAResolvableLinkDismissesWithoutConfirming() {
        var dismissed = 0
        val confirmed = mutableListOf<ResolvedLink>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            RavenTheme {
                SharedLinkConfirmationSheet(
                    prompt = SharedLinkPrompt(
                        rawText = "https://example.org/audio/RJ123",
                        plugin = plugin,
                        resolved = ResolvedLink.Audio(
                            siteId = SiteId.ASMR100,
                            id = "RJ123",
                            canonicalUrl = "https://example.org/audio/RJ123",
                        ),
                    ),
                    onDismissRequest = { dismissed++ },
                    onConfirmOpen = { confirmed += it },
                )
            }
        }
        compose.mainClock.advanceTimeBy(600L)

        compose.onNodeWithText("音声作品").assertIsDisplayed()
        compose.onNodeWithTag("shared_link_cancel_button").performClick()
        compose.mainClock.advanceTimeByFrame()

        assertEquals(1, dismissed)
        assertTrue(confirmed.isEmpty())
    }
}
