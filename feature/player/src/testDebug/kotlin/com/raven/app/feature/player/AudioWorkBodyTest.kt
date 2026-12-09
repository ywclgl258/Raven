package com.raven.app.feature.player

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the three [AudioWorkBody] dispatch branches: loading, load failure and the loaded body. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AudioWorkBodyTest {

    @get:Rule
    val compose = createComposeRule()

    private fun renderBody(ui: AudioWorkUiState, isWide: Boolean = false) {
        compose.setContent {
            RavenTheme {
                val compact = remember { LazyListState() }
                val wide = rememberScrollState()
                val sheet = remember { mutableStateOf<AudioWorkSheet?>(null) }
                AudioWorkBody(
                    actions = noopAudioWorkActions(),
                    onOpenSearch = {},
                    onOpenMedia = {},
                    ui = ui,
                    compactListState = compact,
                    wideLeftScrollState = wide,
                    topBarClearance = 0.dp,
                    effectiveAmbientTint = null,
                    isWide = isWide,
                    activeSheetState = sheet,
                    canDownloadAudio = true,
                )
            }
        }
    }

    private fun awaitText(text: String) {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `loading state renders without the work chrome`() {
        renderBody(audioWorkState(isLoading = true, playback = audioWorkPlayback()))

        compose.waitForIdle()
        compose.onNodeWithText("01 導入").assertDoesNotExist()
    }

    @Test
    fun `load failure shows the error pane message`() {
        renderBody(audioWorkState(loadError = "作品加载失败"))

        awaitText("作品加载失败")
        compose.onNodeWithText("作品加载失败").assertIsDisplayed()
    }

    @Test
    fun `loaded work renders the track list in the compact body`() {
        renderBody(audioWorkState(playback = audioWorkPlayback()))

        awaitText("测试音声作品")
        compose.onAllNodesWithText("测试音声作品").fetchSemanticsNodes().isNotEmpty()
        compose.onAllNodesWithText("测试音声作品")[0].assertExists()
    }

    @Test
    fun `loaded work renders in the wide body layout too`() {
        renderBody(audioWorkState(playback = audioWorkPlayback()), isWide = true)

        awaitText("测试音声作品")
        compose.onAllNodesWithText("测试音声作品")[0].assertExists()
    }
}

