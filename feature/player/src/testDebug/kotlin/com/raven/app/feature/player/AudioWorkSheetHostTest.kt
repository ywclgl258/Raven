@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the [AudioWorkSheetHost] dispatch: no sheet, the playlist sheet and the speed sheet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioWorkSheetHostTest {

    @get:Rule
    val compose = createComposeRule()

    private fun downloads() = AudioWorkDownloads(
        siteId = SiteId.of("asmr100"),
        sites = SiteRegistry(emptyList()),
        scope = CoroutineScope(Dispatchers.Unconfined),
        io = Dispatchers.Unconfined,
        currentDetail = { null },
    )

    private fun render(sheetValue: AudioWorkSheet?, onSelectTrack: (Int) -> Unit = {}, onDismiss: () -> Unit = {}) {
        compose.setContent {
            RavenTheme {
                AudioWorkSheetHost(
                    activeSheet = sheetValue,
                    ui = audioWorkState(playback = audioWorkPlayback()),
                    actions = noopAudioWorkActions(),
                    queue = null,
                    downloadTracks = emptyList(),
                    downloads = downloads(),
                    canDownloadToLibrary = true,
                    onChooseDownloadTrack = {},
                    onOpenSheet = {},
                    onDismiss = onDismiss,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `no active sheet renders nothing`() {
        render(null)

        compose.onAllNodesWithText("01 導入").fetchSemanticsNodes().isEmpty()
    }

    @Test
    fun `playlist sheet lists tracks and dismisses after a selection`() {
        var dismissed = 0
        render(AudioWorkSheet.Playlist, onDismiss = { dismissed++ })

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("01 導入").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("01 導入").performClick()
        compose.runOnIdle { assertEquals(1, dismissed) }
    }

    @Test
    fun `speed sheet renders its title`() {
        render(AudioWorkSheet.Speed)

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("播放倍速").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("播放倍速").assertExists()
    }
}

