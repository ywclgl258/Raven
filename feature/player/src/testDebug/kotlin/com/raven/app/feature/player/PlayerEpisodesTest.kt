package com.raven.app.feature.player

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.model.VideoEpisode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerEpisodesTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun changingLineDoesNotPlayUntilAnEpisodeIsChosen() {
        val episodes = listOf("线路甲", "线路乙").flatMap { line ->
            listOf("第1集", "特别篇").map { label ->
                MediaItem(
                    SiteId.MXFUNS, "$line-$label", "", MediaKind.VIDEO, label,
                    extra = mapOf(VideoEpisode.LINE to line, VideoEpisode.LABEL to label),
                )
            }
        }
        val detail = VideoDetail(episodes.first(), related = episodes)
        var opened: MediaItem? = null
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                LazyColumn { playerEpisodes(detail) { opened = it } }
            }
        }
        compose.onNodeWithText("在 Animeko 打开").assertDoesNotExist()
        compose.onNodeWithText("线路乙").performClick()
        compose.runOnIdle { assertNull(opened) }
        compose.onNodeWithText("特别篇").performClick()
        compose.runOnIdle { assertEquals(episodes.last(), opened) }
    }
}
