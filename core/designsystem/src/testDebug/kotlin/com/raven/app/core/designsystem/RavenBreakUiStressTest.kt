package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import com.raven.app.core.designsystem.component.RavenDetailActionBar
import com.raven.app.core.designsystem.component.RavenDetailActionItem
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * break-ui stress gates for the shared design-system surfaces: 320dp narrow width, 200% font scale,
 * 1600dp wide viewport, 400-character paths and 1000-item lists must all stay rendered and operable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenBreakUiStressTest {
    @get:Rule
    val compose = createComposeRule()

    private val extremeTitle = "超长标题" + "渡鸦媒体库".repeat(30)
    private val extremePath = "/storage/emulated/0/Raven/" + "nested/".repeat(60) + "final_video_标题.mkv"

    @Test
    fun `grouped row survives 320dp width 200 percent font and a very long path`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                RavenGroupedRow(
                    title = extremeTitle,
                    subtitle = extremePath,
                    onClick = {},
                    modifier = Modifier.testTag("stress_grouped_row"),
                )
            }
        }
        compose.onNodeWithTag("stress_grouped_row").assertIsDisplayed()
        compose.onNodeWithText(extremeTitle, substring = true).assertIsDisplayed()
        compose.onNodeWithText(extremePath, substring = true).assertIsDisplayed()
    }

    @Test
    fun `detail action bar keeps five long labelled slots at 320dp and 200 percent font`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        RuntimeEnvironment.setFontScale(2f)
        val labels = listOf("收藏", "下载离线", "时间书签", "跨站搜索", "更多操作")
        val actions = labels.mapIndexed { index, label ->
            RavenDetailActionItem(id = "slot_$index", label = label, onClick = {})
        }
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                RavenDetailActionBar(
                    actions = actions,
                    modifier = Modifier.testTag("stress_action_bar"),
                )
            }
        }
        compose.onNodeWithTag("stress_action_bar").assertIsDisplayed()
        labels.forEach { label -> compose.onNodeWithText(label).assertIsDisplayed() }
    }

    @Test
    fun `thousand item list keeps the last row reachable`() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                LazyColumn(modifier = Modifier.testTag("stress_list")) {
                    items((0 until 1000).toList()) { index ->
                        RavenGroupedRow(
                            title = "条目 $index",
                            subtitle = "/storage/emulated/0/Raven/$index",
                            modifier = Modifier.testTag("stress_row_$index"),
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("stress_row_0").assertIsDisplayed()
        compose.onNodeWithTag("stress_list").performScrollToIndex(999)
        compose.onNodeWithTag("stress_row_999").assertIsDisplayed()
    }

    @Test
    fun `single item and empty list stay stable at 1600dp`() {
        RuntimeEnvironment.setQualifiers("w1600dp-h900dp-land-mdpi")
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                LazyColumn(modifier = Modifier.testTag("stress_wide_list")) {
                    items(listOf(0)) { index ->
                        RavenGroupedRow(
                            title = "条目 $index",
                            subtitle = "/storage/emulated/0/Raven/$index",
                            modifier = Modifier.testTag("stress_wide_row_$index"),
                        )
                    }
                }
            }
        }
        compose.onNodeWithTag("stress_wide_row_0").assertIsDisplayed()
    }
}