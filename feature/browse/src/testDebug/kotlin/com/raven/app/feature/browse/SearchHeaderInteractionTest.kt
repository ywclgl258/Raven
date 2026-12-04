package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class SearchHeaderInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun nestedBackAndMidListEditUseTheirOwnCallbacks() {
        var returns = 0
        var edits = 0
        var openedSources = 0
        compose.setContent {
            var nested by remember { mutableStateOf(true) }
            var hidden by remember { mutableStateOf(true) }
            var mode by remember { mutableStateOf(SearchMode.SINGLE_SITE) }
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                RavenTheme(uiSoundEffectsEnabled = false) {
                    SearchModeHeader(
                        mode, { mode = it }, null, false, null, {}, {},
                        onNavigateBack = if (nested) ({
                            returns++
                            nested = false
                        }) else null,
                        onEditControls = if (hidden) ({
                            edits++
                            hidden = false
                        }) else null,
                        selectedCrossSiteCount = 1,
                        searchableCrossSiteCount = 2,
                        onOpenSources = { openedSources++ },
                    )
                }
            }
        }
        compose.onNodeWithTag("search_mode_single").assertIsDisplayed()
        compose.onNodeWithTag("search_mode_cross").assertIsDisplayed().performClick()
        compose.onNodeWithTag("cross_site_source_chip").assertIsDisplayed().assertTextContains("来源 1 站").performClick()
        compose.onNodeWithContentDescription("编辑搜索条件").performClick()
        compose.onNodeWithContentDescription("编辑搜索条件").assertDoesNotExist()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithContentDescription("返回").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, edits)
            assertEquals(1, returns)
            assertEquals(1, openedSources)
        }
    }
}
