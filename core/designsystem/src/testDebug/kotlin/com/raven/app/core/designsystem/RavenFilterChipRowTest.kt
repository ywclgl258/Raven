package com.raven.app.core.designsystem

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp-night-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenFilterChipRowTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun nullOptionHasVisibleSelectionWithSharedHighlight() {
        val selection = mutableStateOf<String?>(null)
        var highlight = Color.Unspecified
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                val colors = LocalRavenColors.current
                highlight = colors.primaryCtaContainer
                CompositionLocalProvider(LocalMotionReduced provides false) {
                    RavenFilterChipRow(
                        items = listOf(null, "A"),
                        selectedItem = selection.value,
                        labelProvider = { it ?: "全部" },
                        keyProvider = { it ?: "all" },
                        onItemSelected = { selection.value = it },
                        modifier = Modifier.background(colors.canvas),
                    )
                }
            }
        }
        val all = compose.onNodeWithText("全部")
        fun checkHighlight() {
            val pixels = all.assertIsSelected().captureToImage().toPixelMap()
            // Sample the pill's inner padding, clear of the glyphs and rounded edge.
            assertEquals(highlight, pixels[9, pixels.height / 2])
        }
        checkHighlight()
        compose.onNodeWithText("A").performClick().assertIsSelected()
        all.performClick()
        checkHighlight()
    }
}
