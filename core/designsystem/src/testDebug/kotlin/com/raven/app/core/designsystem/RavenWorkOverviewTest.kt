package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenDetailDescription
import com.raven.app.core.designsystem.component.RavenDetailTitle
import com.raven.app.core.designsystem.component.RavenMetadataPill
import com.raven.app.core.designsystem.component.RavenMetadataRow
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenWorkOverviewTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun narrowMetadataFallsBackToTextWithoutDroppingLaterFacts() {
        val labels = listOf("站点", "正在下载 125/500 页", "500 页", "评分 4.9")
        compose.setContent {
            RavenTheme {
                RavenMetadataRow(
                    pills = labels.map { RavenMetadataPill(it) },
                    details = listOf("中文"),
                    modifier = Modifier.width(100.dp),
                )
            }
        }
        compose.onNodeWithText("站点").assertIsDisplayed()
        compose.onNodeWithText("中文 · 正在下载 125/500 页 · 500 页 · 评分 4.9").assertIsDisplayed()
    }

    @Test
    fun longTitleCanExpandWithoutTurningShortDescriptionIntoAButton() {
        val heading = "第一行\n第二行\n第三行\n第四行"
        compose.setContent {
            RavenTheme(reduceMotion = true) {
                Column {
                    RavenDetailTitle(heading)
                    RavenDetailDescription(AnnotatedString("短简介"))
                }
            }
        }
        val title = compose.onNodeWithText(heading).assertHasClickAction()
        val collapsed = title.fetchSemanticsNode().size.height
        title.performClick()
        assertTrue(title.fetchSemanticsNode().size.height > collapsed)
        title.performClick()
        assertEquals(collapsed, title.fetchSemanticsNode().size.height)
        compose.onNodeWithText("短简介").assertHasNoClickAction()
    }
}
