package com.raven.app

import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.component.RavenFloatingToolbar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenToolbarAction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RavenSharedAccessibilityAndroidTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun editorExposesItsHintWithoutReplacingTextOrSelection() {
        val hint = "搜索设置项（如 隐私、WebDAV、缓存…）"
        val query = mutableStateOf("")
        lateinit var view: View
        setNarrowLargeTextContent {
            view = LocalView.current
            RavenSearchField(
                query = query.value,
                onQueryChange = { query.value = it },
                placeholder = hint,
                trailingContent = {
                    RavenIconButton(
                        icon = RavenIcons.Outlined.BookmarkBorder,
                        onClick = {},
                        contentDescription = "保存当前搜索",
                    )
                },
            )
        }
        val field = compose.onNode(hasSetTextAction()).assertIsDisplayed()
            .assertTouchHeightIsEqualTo(48.dp).assertWidthIsAtLeast(48.dp)
        val fieldId = field.fetchSemanticsNode().id
        val placeholder = compose.onNodeWithText(hint, useUnmergedTree = true).assertIsDisplayed()
        placeholder.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        assertEditorInfo(view, fieldId, hint, "")
        compose.onNodeWithContentDescription("保存当前搜索").assertTargetSize()

        field.performTextInput("WebDAV")
        field.performTextInputSelection(TextRange(0, 3))
        field.assertIsFocused().assertTextEquals("WebDAV")
        assertEditorInfo(view, fieldId, hint, "WebDAV", TextRange(0, 3))

        val clear = compose.onNodeWithContentDescription("清除搜索内容")
        clear.assertTargetSize().performClick()
        clear.assertDoesNotExist()
        field.assertIsFocused().assertTextEquals("")
        assertEditorInfo(view, fieldId, hint, "")
    }

    @Test
    fun compactTagExposesBothSelectionStatesAndPlainTagsStayActions() {
        val subscribed = mutableStateOf(false)
        setNarrowLargeTextContent {
            RavenCompactTagPill(label = "科幻", selected = subscribed.value, onClick = { subscribed.value = !subscribed.value })
            RavenCompactTagPill(label = "查看更多", onClick = {})
        }
        val selectable = compose.onNodeWithText("科幻").assertTargetSize()
        selectable.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)).performClick()
        selectable.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)).performClick()
        selectable.assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, false))
        compose.onNodeWithText("查看更多").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected))
    }

    @Test
    fun toolbarActionsHaveOneLabelInTextAndIconModes() {
        val showLabels = mutableStateOf(true)
        setNarrowLargeTextContent {
            RavenFloatingToolbar(
                actions = listOf(
                    RavenToolbarAction(id = "select_all", label = "全选", icon = RavenIcons.Outlined.SelectAll, onClick = {}),
                    RavenToolbarAction(
                        id = "archive",
                        label = "归档",
                        icon = RavenIcons.Outlined.Folder,
                        contentDescription = "归档选中的下载",
                        onClick = {},
                    ),
                ),
                showLabels = showLabels.value,
            )
        }
        val selectAll = compose.onNodeWithTag("raven_floating_toolbar_action_select_all").assertTargetSize()
        val archive = compose.onNodeWithTag("raven_floating_toolbar_action_archive").assertTargetSize()
        selectAll.assertTextEquals("全选").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        archive.assertContentDescriptionEquals("归档选中的下载")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))

        compose.runOnIdle { showLabels.value = false }
        selectAll.assertTargetSize().assertContentDescriptionEquals("全选")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
    }

    private fun setNarrowLargeTextContent(content: @Composable () -> Unit) {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f),
                    LocalMotionReduced provides true,
                ) {
                    Column(Modifier.width(360.dp)) { content() }
                }
            }
        }
    }

    private fun assertEditorInfo(view: View, fieldId: Int, hint: String, text: String, selection: TextRange? = null) {
        compose.runOnIdle {
            val info = AccessibilityNodeInfoCompat.wrap(
                requireNotNull(view.accessibilityNodeProvider?.createAccessibilityNodeInfo(fieldId)),
            )
            assertEquals("android.widget.EditText", info.className.toString())
            assertTrue(info.isEditable)
            assertEquals(hint, info.hintText?.toString())
            assertEquals(text, info.text?.toString().orEmpty())
            assertNull(info.contentDescription)
            if (selection != null) {
                assertEquals(selection.start, info.textSelectionStart)
                assertEquals(selection.end, info.textSelectionEnd)
            }
        }
    }

    private fun SemanticsNodeInteraction.assertTargetSize(): SemanticsNodeInteraction =
        assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
}
