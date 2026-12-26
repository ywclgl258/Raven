package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.VideoDetail
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * PixiBB（G12）站外分集：「站外播放」表单逐集列出（来源与集号），点击把该集 URL 原样交给
 * 导航器 —— 不可用的分集只影响自己，绝不回退播放第 1 集；站点播放器项（provider 非空且
 * URL 为作品页）按 sitePlayer 交给 CustomTabs，不携带任何站内 Cookie。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixiBBExternalEpisodesSheetTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<Pair<String, Boolean>>()

    private fun uiState(players: List<ExternalPlayerLink>, workUrl: String) = PlayerUiState(
        url = workUrl,
        title = "Forest",
        externalPlayers = players,
        local = PlayerLocalUiState(
            detail = VideoDetail(
                item = MediaItem(com.raven.app.core.model.SiteId.PIXIBB, "work", workUrl, MediaKind.VIDEO, "Forest"),
                externalPlayers = players,
            ),
        ),
    )

    @Test
    fun episodesListTheirOwnUrlsAndSitePlayerRowTargetsCustomTabs() {
        val workUrl = "https://cosplay.pixibb.com/forest/videos/"
        compose.setContent {
            RavenTheme {
                PlayerExternalPlayersSheet(
                    uiState = uiState(
                        listOf(
                            ExternalPlayerLink("第 1 集", "https://myvidplay.com/e/one", "MyVidPlay"),
                            ExternalPlayerLink("第 2 集", "https://myvidplay.com/e/two", "MyVidPlay"),
                        ),
                        workUrl,
                    ),
                    onDismiss = {},
                    onOpenUrl = { url, sitePlayer -> opened += url to sitePlayer },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("第 1 集").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第 1 集").assertIsDisplayed()
        compose.onNodeWithText("第 2 集").assertIsDisplayed()
        compose.onNodeWithText("在浏览器中打开原网页").assertIsDisplayed()
        compose.onNodeWithText("第 2 集").performClick()
        compose.onNodeWithText("第 1 集").performClick()
        assertEquals(
            listOf(
                "https://myvidplay.com/e/two" to false,
                "https://myvidplay.com/e/one" to false,
            ),
            opened,
        )
    }

    @Test
    fun sitePlayerFallbackRowOpensTheWorkPageInCustomTabs() {
        val workUrl = "https://cosplay.pixibb.com/forest/videos/"
        compose.setContent {
            RavenTheme {
                PlayerExternalPlayersSheet(
                    uiState = uiState(
                        listOf(ExternalPlayerLink("打开站点播放器", workUrl, "PixiBB")),
                        workUrl,
                    ),
                    onDismiss = {},
                    onOpenUrl = { url, sitePlayer -> opened += url to sitePlayer },
                )
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("打开站点播放器").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("打开站点播放器").performClick()
        assertTrue(opened.single().second)
        assertEquals(workUrl, opened.single().first)
    }
}
