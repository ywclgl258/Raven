package com.raven.app.feature.player

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the audio-work hero blocks: cover toggle, metadata header and creator chips. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioWorkHeroTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun completedAudioKeepsDownloadManagementAvailableWithoutExportTracks() {
        val state = audioWorkState()
        val row = DownloadItem(
            "audio", state.siteId, state.resolvedMediaId, "", "音声",
            kind = DownloadKind.AUDIO, status = DownloadStatus.COMPLETED,
        )
        var opened: AudioWorkSheet? = null
        compose.setContent {
            RavenTheme {
                AudioWorkDetailActionBar(
                    state.copy(completedDownload = row), canDownloadAudio = false,
                    onOpenSheet = { opened = it }, onOpenLyrics = {}, onToggleFavorite = {},
                )
            }
        }
        compose.onNodeWithText("已下载").performClick()
        assertEquals(AudioWorkSheet.Downloads, opened)
    }

    @Test
    fun `cover toggles playback when tapped`() {
        var toggles = 0
        compose.setContent {
            RavenTheme {
                AudioWorkCover(
                    coverUrl = "",
                    siteId = SiteId.of("asmr100"),
                    title = "封面作品",
                    isPlaying = false,
                    onToggle = { toggles++ },
                    modifier = Modifier.size(120.dp),
                )
            }
        }

        compose.onNode(hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(1, toggles) }
    }

    @Test
    fun `meta falls back to the route title when the detail has not loaded`() {
        compose.setContent {
            RavenTheme {
                AudioWorkOverview(
                    ui = audioWorkState(route = audioWorkRoute(title = "路由标题")),
                    actions = noopAudioWorkActions(),
                    onOpenTag = {},
                    onOpenAuthor = {},
                    onOpenSheet = {},
                    canDownloadAudio = false,
                )
            }
        }

        compose.onNodeWithText("路由标题").assertIsDisplayed()
    }

    @Test
    fun `meta uses the generic label when the route title is blank`() {
        compose.setContent {
            RavenTheme {
                AudioWorkOverview(
                    ui = audioWorkState(route = audioWorkRoute(title = "")),
                    actions = noopAudioWorkActions(),
                    onOpenTag = {},
                    onOpenAuthor = {},
                    onOpenSheet = {},
                    canDownloadAudio = false,
                )
            }
        }

        compose.onNodeWithText("音声作品").assertIsDisplayed()
    }

    @Test
    fun `creator chips render nothing harmful without a loaded detail`() {
        compose.setContent {
            RavenTheme {
                AudioCreatorChips(ui = audioWorkState(), onOpenAuthor = {})
            }
        }

        compose.onNodeWithText("路由标题").assertDoesNotExist()
    }
}
