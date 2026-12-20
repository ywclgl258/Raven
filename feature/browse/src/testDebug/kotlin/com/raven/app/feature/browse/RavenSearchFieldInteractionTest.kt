package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class RavenSearchFieldInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun tappingTheLeadingIconFocusesTheEditorAndClearKeepsFocus() {
        val query = mutableStateOf("")
        setContent { RavenSearchField(query.value, { query.value = it }) }
        compose.onNodeWithTag("raven_search_field", useUnmergedTree = true)
            .performTouchInput { click(Offset(width * 0.06f, center.y)) }
        val editor = compose.onNode(hasSetTextAction())
        editor.assertIsFocused().performTextInput("Raven")
        compose.onNodeWithContentDescription("清除搜索内容").performClick()
        editor.assertIsFocused().assertTextEquals("")
    }

    @Test
    fun imeSubmitsTheLatestEditAndEscapeClearsBeforeMovingFocus() {
        val callerQuery = mutableStateOf("")
        val changes = mutableListOf<String>()
        val searches = mutableListOf<String>()
        val focusRequester = FocusRequester()
        var clears = 0
        setContent {
            RavenSearchField(
                query = callerQuery.value,
                onQueryChange = { changes += it },
                onSearch = { searches += it },
                onClear = {
                    clears++
                    callerQuery.value = ""
                },
                placeholder = "Find a title",
                focusRequester = focusRequester,
            )
        }
        val field = compose.onNode(hasSetTextAction())
        val fieldHint = SemanticsMatcher.expectValue(SemanticsProperties.HintText, "Find a title")
        field.assert(fieldHint).assertTextEquals("")
        compose.onNodeWithText("Find a title", useUnmergedTree = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))

        compose.runOnIdle { focusRequester.requestFocus() }
        field.assertIsFocused()
        field.performTextInput("ra")
        field.performTextInput("ven")
        field.performTextInputSelection(TextRange(1, 4))

        compose.runOnIdle { callerQuery.value = "ra" }
        field.assertIsFocused().assertTextEquals("raven").assert(fieldHint)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(1, 4)))
        field.performImeAction()
        compose.runOnIdle { assertEquals(listOf("raven"), searches) }

        field.performKeyInput { pressKey(Key.Escape) }
        field.assertIsFocused().assertTextEquals("").assert(fieldHint)
        compose.onNodeWithText("Find a title").assertIsDisplayed()
        field.performKeyInput { pressKey(Key.Escape) }
        field.assertIsNotFocused()
        compose.runOnIdle {
            assertEquals(listOf("ra", "raven"), changes)
            assertEquals(1, clears)
        }
    }

    @Test
    fun clearButtonIsHiddenWhenReadOnlyAndClearsThroughTheQueryCallback() {
        val query = mutableStateOf("raven")
        val readOnly = mutableStateOf(true)
        val changes = mutableListOf<String>()
        setContent {
            RavenSearchField(
                query = query.value,
                onQueryChange = {
                    changes += it
                    query.value = it
                },
                readOnly = readOnly.value,
                placeholder = "Find a title",
            )
        }
        val clear = compose.onNodeWithContentDescription("清除搜索内容")
        clear.assertDoesNotExist()
        compose.runOnIdle { readOnly.value = false }
        clear.assertIsDisplayed().performClick()
        clear.assertDoesNotExist()
        compose.onNodeWithText("Find a title").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(""), changes) }
    }

    private fun setContent(content: @Composable () -> Unit) {
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalMotionReduced provides true, content = content)
            }
        }
    }
}
