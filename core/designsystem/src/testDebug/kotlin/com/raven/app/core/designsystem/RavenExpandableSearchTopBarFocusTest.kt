package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class RavenExpandableSearchTopBarFocusTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun initialExpandedStateDoesNotAutoShowImeUntilExplicitlyExpanded() {
        var showCalls = 0
        var hideCalls = 0
        val controller = object : SoftwareKeyboardController {
            override fun show() {
                showCalls += 1
            }

            override fun hide() {
                hideCalls += 1
            }
        }
        var expanded by mutableStateOf(true)
        var query by mutableStateOf("tag")

        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides controller) {
                    RavenExpandableSearchTopBar(
                        state = RavenSearchTopBarState(
                            title = "收藏",
                            searchQuery = query,
                            onSearchQueryChange = { query = it },
                            searchExpanded = expanded,
                            onSearchExpandedChange = { expanded = it },
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0, showCalls)

        compose.runOnUiThread { expanded = false }
        compose.waitForIdle()
        assertEquals(1, hideCalls)

        compose.runOnUiThread { expanded = true }
        compose.waitForIdle()
        assertEquals(0, showCalls)

        compose.runOnUiThread {
            expanded = false
            query = ""
        }
        compose.waitForIdle()
        compose.onNodeWithTag("topbar_search_button").performClick()
        compose.waitForIdle()
        assertEquals(1, showCalls)
    }

    @Test
    fun asyncQueryReplayDoesNotAutoShowImeButUserSearchClickDoes() {
        var showCalls = 0
        val controller = object : SoftwareKeyboardController {
            override fun show() {
                showCalls += 1
            }

            override fun hide() = Unit
        }
        var userExpanded by mutableStateOf(false)
        var query by mutableStateOf("")

        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides controller) {
                    RavenExpandableSearchTopBar(
                        state = RavenSearchTopBarState(
                            title = "下载",
                            searchQuery = query,
                            onSearchQueryChange = { query = it },
                            searchExpanded = userExpanded || query.isNotEmpty(),
                            onSearchExpandedChange = { userExpanded = it },
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        assertEquals(0, showCalls)

        // Simulates async StateFlow replay emitting a saved non-empty query without user interaction.
        compose.runOnUiThread { query = "restored" }
        compose.waitForIdle()
        assertEquals(0, showCalls)

        compose.runOnUiThread {
            query = ""
            userExpanded = false
        }
        compose.waitForIdle()
        compose.onNodeWithTag("topbar_search_button").performClick()
        compose.waitForIdle()
        assertEquals(1, showCalls)
    }
}
