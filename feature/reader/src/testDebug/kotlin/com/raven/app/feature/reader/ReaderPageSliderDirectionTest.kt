package com.raven.app.feature.reader

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ActivityScenario
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "zh-rCN-mdpi")
class ReaderPageSliderDirectionTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun rtlBookStartsOnTheRightInAnLtrApp() = checkEndpoints(true, LayoutDirection.Ltr)

    @Test fun ltrBookStartsOnTheLeftInAnRtlApp() = checkEndpoints(false, LayoutDirection.Rtl)

    private fun checkEndpoints(rtl: Boolean, appDirection: LayoutDirection) {
        val pages = listOf(2, 6, 9)
        val current = mutableIntStateOf(6)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme {
                        CompositionLocalProvider(LocalLayoutDirection provides appDirection) {
                            ReaderPageSlider(
                                onScrubPreview = {},
                                onScrubCommit = { current.intValue = it },
                                pages = pages, currentPage = current.intValue, totalPages = pages.last(),
                                maxIdx = pages.lastIndex, currentIdx = pages.indexOf(current.intValue),
                                scrubInteractions = remember { MutableInteractionSource() },
                                displayPage = current.intValue, isScrubbingState = remember { mutableStateOf(false) },
                                scrubIndexState = remember { mutableIntStateOf(1) }, isRtl = rtl,
                            )
                        }
                    }
                }
            }
            val slider = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "第 6 页，共 9 页"))
            slider.performTouchInput { click(percentOffset(0.03f, 0.5f)) }
            compose.runOnIdle { assertEquals(if (rtl) pages.last() else pages.first(), current.intValue) }
            slider.performTouchInput { click(percentOffset(0.97f, 0.5f)) }
            compose.runOnIdle { assertEquals(if (rtl) pages.first() else pages.last(), current.intValue) }
        }
    }
}
