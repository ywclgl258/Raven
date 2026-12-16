package com.raven.app.feature.player

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.StreamSubtitle
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AudioTrackSubtitlesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun seekingUsesLoadedCuesAndTrackChangeClearsOldTextEvenWhenDownloadFails() {
        val first = StreamSubtitle("first", "第一轨", "lrc")
        val second = StreamSubtitle("second", "第二轨", "lrc")
        var source by mutableStateOf(first)
        val progress = MutableStateFlow(AudioProgressSnapshot(positionMs = 1_500L, durationMs = 10_000L))
        val requests = mutableListOf<String>()
        compose.setContent {
            RavenTheme {
                AudioSubtitleRow(SiteId.ASMR100, listOf(source), progress) { _, subtitle ->
                    requests += subtitle.url
                    when {
                        subtitle == first -> "[00:01]第一句\n[00:03]第二句"
                        requests.count { it == second.url } == 1 -> throw IOException("offline")
                        else -> "[00:01]另一条音轨"
                    }
                }
            }
        }
        expectVisible("第一句")
        compose.runOnIdle { progress.value = AudioProgressSnapshot(positionMs = 3_000L, durationMs = 10_000L) }
        expectVisible("第二句")
        compose.runOnIdle { progress.value = AudioProgressSnapshot(positionMs = 1_000L, durationMs = 10_000L) }
        expectVisible("第一句")
        compose.runOnIdle { source = second }
        expectVisible("字幕加载失败")
        compose.onNodeWithText("第一句").assertDoesNotExist()
        compose.onNodeWithText("重试").performClick()
        expectVisible("另一条音轨")
        compose.runOnIdle { assertEquals(listOf("first", "second", "second"), requests) }
    }

    private fun expectVisible(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(text).assertIsDisplayed()
    }
}
