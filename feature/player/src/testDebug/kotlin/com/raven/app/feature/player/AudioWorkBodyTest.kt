package com.raven.app.feature.player

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.VideoDetail
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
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

    private fun renderBody(ui: AudioWorkUiState, isWide: Boolean = false, onReload: () -> Unit = {}) {
        compose.setContent {
            RavenTheme {
                RavenWorkDetailScaffold(
                    item = ui.detail?.item,
                    onBack = {},
                    modifier = if (isWide) Modifier.requiredSize(960.dp, 720.dp) else Modifier,
                ) { layout ->
                    AudioWorkBody(
                        actions = noopAudioWorkActions(onReload),
                        onOpenTag = {},
                        onOpenAuthor = {},
                        onOpenMedia = {},
                        ui = ui,
                        playbackProgress = MutableStateFlow(
                            AudioProgressSnapshot(
                                positionMs = ui.playback?.positionMs ?: 0L,
                                durationMs = ui.playback?.durationMs ?: 0L,
                            ),
                        ),
                        layout = layout,
                        onOpenSheet = {},
                        canDownloadAudio = true,
                    )
                }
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

    private fun cachedWork(loading: Boolean, error: String? = null): AudioWorkUiState {
        val ui = audioWorkState(isLoading = loading, loadError = error, tracks = emptyList())
        val item = requireNotNull(ui.placeholderItem)
        return ui.copy(detail = VideoDetail(item, description = "缓存简介"))
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun pendingTracksShowProgressInsteadOfAnEmptyPlaylist() {
        renderBody(cachedWork(loading = true), isWide = true)
        awaitText("正在加载音轨…")
        compose.onNodeWithText("暂无可播放音轨").assertDoesNotExist()
        compose.onNodeWithText("开始播放").assertDoesNotExist()
    }

    @Test
    fun failedTracksRetryTheLoadWithoutStartingPlayback() {
        var reloads = 0
        renderBody(cachedWork(loading = false, error = "音轨加载失败")) { reloads++ }
        awaitText("音轨加载失败")
        compose.onNodeWithText("重试").performScrollTo().performClick()
        assertEquals(1, reloads)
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
