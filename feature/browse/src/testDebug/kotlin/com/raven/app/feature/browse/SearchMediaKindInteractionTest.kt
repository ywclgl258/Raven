package com.raven.app.feature.browse

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h840dp-night-mdpi")
class SearchMediaKindInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun searchControlsSwitchGridsAndDisappearInCrossSiteMode() {
        val plugin = mediaSearchSite()
        compose.setContent {
            var kind by remember { mutableStateOf(MediaKind.VIDEO) }
            var mode by remember { mutableStateOf(SearchMode.SINGLE_SITE) }
            val state = SearchUiState(
                mode = mode, activeSite = plugin.descriptor, query = "Landscape", submittedQuery = "Landscape",
                mediaKinds = plugin.searchMediaKinds(), mediaKind = kind, hasSearchedSingleSite = true,
                singleSiteItems = listOf("Quiet Harbor", "First Light", "Blue Hour", "Night Train").mapIndexed { i, title ->
                    MediaItem(
                        plugin.id, "$i", "https://example.invalid/$i", kind, title,
                        durationSeconds = if (kind.isVideo) 180 + i * 20 else null,
                        pageCount = if (kind.isGallery) 12 + i else null,
                        coverAspectRatio = if (kind.isVideo) 1.78f else 0.72f + i * 0.08f,
                    )
                },
            )
            val query = SearchQueryActions(
                onSetMode = { mode = it }, onQueryChange = {}, onClearQuery = {}, onSubmitSearch = {},
                onApplySuggestion = {}, onSelectScope = {}, onSelectMediaKind = { kind = it }, onSelectSort = {},
                onApplyAdvancedFilters = { _, _ -> }, onApplyDateRange = { _, _ -> }, onResetAdvancedFilters = {},
            )
            RavenTheme(reduceMotion = true, uiSoundEffectsEnabled = false) {
                Column(Modifier.fillMaxSize().background(LocalRavenColors.current.canvas)) {
                    SearchModeHeader(mode, query.onSetMode, false, null, {}, null, null)
                    SearchCollapsibleControls(
                        query, SavedSearchActions({}, {}, {}, {}, {}, {}, {}), state, rememberSearchOverlays(),
                        remember { mutableStateOf(true) }, EnterTransition.None, ExitTransition.None,
                    )
                    if (mode == SearchMode.SINGLE_SITE) {
                        SingleSiteResultsBody(state, plugin, ScreenshotBrowseNavigator, {}, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithText("视频").assertIsSelected()
        compose.onNodeWithTag("browse_video_grid").assertIsDisplayed()
        capture("video")
        compose.onNodeWithText("图库").performClick().assertIsSelected()
        compose.onNodeWithTag("browse_video_grid").assertDoesNotExist()
        compose.onNodeWithTag("browse_gallery_grid").assertIsDisplayed()
        capture("gallery")
        compose.onNodeWithText("视频").performClick().assertIsSelected()
        compose.onNodeWithTag("browse_video_grid").assertIsDisplayed()
        compose.onNodeWithTag("search_mode_cross").performClick()
        compose.onNodeWithText("图库").assertDoesNotExist()
    }

    private fun capture(name: String) {
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val output = File("build/outputs/search-media/$name.png")
        requireNotNull(output.parentFile).mkdirs()
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }
}
