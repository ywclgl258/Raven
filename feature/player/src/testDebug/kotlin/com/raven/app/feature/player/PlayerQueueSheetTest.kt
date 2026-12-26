@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.player

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Covers the queue sheet: empty state, populated queue with mode controls, and the ended overlay. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerQueueSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private fun items() = listOf(
        sampleVideoItem(siteId = SiteId.R34V, id = "v1", title = "第一集"),
        sampleVideoItem(siteId = SiteId.R34V, id = "v2", title = "第二集"),
        sampleVideoItem(siteId = SiteId.R34V, id = "v3", title = "第三集"),
    )

    private fun queueState(
        currentIndex: Int = 0,
        countdown: Boolean = false,
    ) = PlayerQueueUiState(
        token = "q-1",
        title = "测试队列",
        currentIndex = currentIndex,
        totalCount = 3,
        items = items(),
        nextItem = items()[currentIndex + 1],
        remainingCount = 2,
        offlineOnly = false,
        repeatMode = QueueRepeatMode.OFF,
        shuffle = false,
        autoContinueEnabled = false,
        autoContinueCountdownActive = countdown,
        autoContinueRemainingMs = 4_000L,
    )

    private fun renderSheet(
        queue: PlayerQueueUiState?,
        onSelectRepeatMode: (QueueRepeatMode) -> Unit = {},
        onCancelAutoContinue: () -> Unit = {},
        onSelectItem: (Int) -> Unit = {},
    ) {
        compose.setContent {
            RavenTheme {
                PlayerQueueSheet(
                    uiState = PlayerUiState(queue = queue),
                    onDismiss = {},
                    onSelectItem = onSelectItem,
                    onRemoveItem = {},
                    onUpdateAutoContinue = {},
                    onCancelAutoContinue = onCancelAutoContinue,
                    onSelectRepeatMode = onSelectRepeatMode,
                    onToggleShuffle = {},
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `empty queue explains that nothing is playing`() {
        renderSheet(null)

        compose.onNodeWithText("当前没有进行中的播放队列").assertIsDisplayed()
    }

    @Test
    fun `populated queue lists items and reports repeat selection`() {
        var picked: QueueRepeatMode? = null
        renderSheet(queueState(), onSelectRepeatMode = { picked = it })

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("播放队列").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第一集").assertExists()
        compose.onNodeWithText("正在播放 1").assertExists()

        compose.onNodeWithText("队列循环").performClick()
        compose.runOnIdle { assertEquals(QueueRepeatMode.ALL, picked) }
    }

    @Test
    fun `countdown state renders the remaining seconds`() {
        renderSheet(queueState(countdown = true))

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("取消自动连播 · 4 秒后继续").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("取消自动连播 · 4 秒后继续").assertExists()
    }

    @Test
    fun `ended overlay shows the next item and both actions`() {
        var confirms = 0
        var ends = 0
        compose.setContent {
            RavenTheme {
                PlayerQueueEndedOverlay(
                    queue = queueState(currentIndex = 1),
                    onConfirmNext = { confirms++ },
                    onEndQueue = { ends++ },
                    onOpenQueue = {},
                    onCancelAutoContinue = {},
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("立即播放").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("第三集").assertIsDisplayed()
        compose.onNodeWithText("立即播放").performClick()
        compose.onNodeWithText("结束队列").performClick()
        compose.runOnIdle {
            assertEquals(1, confirms)
            assertEquals(1, ends)
        }
    }
}

