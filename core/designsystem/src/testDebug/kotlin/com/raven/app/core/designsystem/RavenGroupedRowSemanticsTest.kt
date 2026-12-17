package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.AnnotatedString
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Guards the merged semantics of [RavenGroupedRow]: a disabled row must announce its subtitle
 * exactly once. The subtitle is already part of the merged text tree, so re-declaring it as
 * `stateDescription` made TalkBack read it twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenGroupedRowSemanticsTest {
    @get:Rule
    val compose = createComposeRule()

    private val subtitle = "当前视频没有可用的外部链接"

    @Test
    fun `disabled clickable row announces subtitle once through merged text`() {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                RavenGroupedRow(
                    title = "外部播放器",
                    subtitle = subtitle,
                    enabled = false,
                    onClick = {},
                    modifier = Modifier.testTag("grouped_row_disabled_clickable"),
                )
            }
        }

        val row = compose.onNodeWithTag("grouped_row_disabled_clickable")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        val announced = row.fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .map(AnnotatedString::text)
        assertEquals(1, announced.count { it == "外部播放器" })
        assertEquals(1, announced.count { it == subtitle })
        compose.onAllNodesWithText(subtitle).assertCountEquals(1)
    }

    @Test
    fun `disabled static row keeps subtitle out of state description`() {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                RavenGroupedRow(
                    title = "外部播放器",
                    subtitle = subtitle,
                    enabled = false,
                    modifier = Modifier.testTag("grouped_row_disabled_static"),
                )
            }
        }

        compose.onNodeWithTag("grouped_row_disabled_static")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        compose.onAllNodesWithText(subtitle).assertCountEquals(1)
    }
}