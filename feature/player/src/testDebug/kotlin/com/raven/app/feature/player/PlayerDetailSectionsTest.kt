package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Video detail surface tests: the unified metadata row and the queue card that hosts it.
 *
 * The metadata capsules and the compact detail line are assembled by
 * [buildVideoDetailMetadata]; this test locks what the detail page actually renders.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerDetailSectionsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun mediaItem(id: String, title: String) = MediaItem(
        siteId = SiteId.of("example.com"),
        id = id,
        url = "https://example.com/media/$id",
        kind = MediaKind.VIDEO,
        title = title,
    )

    private fun playerState(
        siteDisplayName: String = "",
        detail: VideoDetail? = null,
        isOffline: Boolean = false,
    ) = PlayerUiState(
        local = PlayerLocalUiState(siteDisplayName = siteDisplayName, detail = detail),
        isOffline = isOffline,
    )

    @Test
    fun `metadata strip renders the site capsule and the compact detail line`() {
        compose.setContent {
            RavenTheme {
                VideoMetadataStrip(
                    uiState = playerState(
                        siteDisplayName = "示例站点",
                        detail = VideoDetail(
                            item = mediaItem("m1", "作品一").copy(
                                durationSeconds = 65,
                                views = 120,
                                dateLabel = "2026-01-02",
                            ),
                        ),
                    ),
                )
            }
        }

        compose.onNodeWithText("示例站点").assertIsDisplayed()
        compose.onNodeWithText("01:05 · 120 次观看 · 2026-01-02").assertIsDisplayed()
    }

    @Test
    fun `metadata strip flags preview only items`() {
        compose.setContent {
            RavenTheme {
                VideoMetadataStrip(
                    uiState = playerState(
                        detail = VideoDetail(
                            item = mediaItem("m1", "作品一"),
                            isPreviewOnly = true,
                        ),
                    ),
                )
            }
        }

        compose.onNodeWithText("试看预览").assertIsDisplayed()
    }

    @Test
    fun `queue card renders the next item and its confirm action`() {
        val next = mediaItem("m2", "下一部作品")
        compose.setContent {
            RavenTheme {
                SequentialQueueNextCard(
                    queue = PlayerQueueUiState(
                        token = "token",
                        title = "队列标题",
                        currentIndex = 0,
                        totalCount = 2,
                        items = listOf(mediaItem("m1", "当前作品"), next),
                        nextItem = next,
                        remainingCount = 1,
                        offlineOnly = false,
                    ),
                    onConfirmNext = {},
                    onEndQueue = {},
                    onOpenQueue = {},
                )
            }
        }

        compose.onNodeWithText("下一项 · 队列标题").assertIsDisplayed()
        compose.onNodeWithText("下一部作品").assertIsDisplayed()
        compose.onNodeWithText("下一项").assertIsDisplayed()
    }
}
