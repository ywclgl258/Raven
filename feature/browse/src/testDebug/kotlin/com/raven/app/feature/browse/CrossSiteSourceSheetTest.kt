package com.raven.app.feature.browse

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class CrossSiteSourceSheetTest {
    @get:Rule val compose = createComposeRule()

    private fun sampleSites(): List<SiteDescriptor> = listOf(
        SiteDescriptor(id = SiteId.HANIME1, displayName = "Hanime1", primaryKind = MediaKind.VIDEO, defaultHost = "hanime1.me"),
        SiteDescriptor(id = SiteId.EHENTAI, displayName = "E-Hentai", primaryKind = MediaKind.COMIC, defaultHost = "e-hentai.org"),
        SiteDescriptor(id = SiteId.NHENTAI, displayName = "nhentai", primaryKind = MediaKind.COMIC, defaultHost = "nhentai.net"),
        SiteDescriptor(id = SiteId.FOURKHD, displayName = "4KHD", primaryKind = MediaKind.PHOTO, defaultHost = "4khd.com"),
        SiteDescriptor(id = SiteId.ASMR100, displayName = "ASMR100", primaryKind = MediaKind.AUDIO, defaultHost = "asmr100.com"),
    )

    @Test
    fun pinnedCategoryBarAndToggleAllWorkWithoutScrolling() {
        val sites = sampleSites()
        var appliedIds: List<SiteId> = emptyList()
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CrossSiteSourceSheet(
                    sites = sites,
                    selectedIds = sites.map { it.id },
                    onApply = { appliedIds = it },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("source_quick_kind_photo").assertIsDisplayed().performClick()
        compose.onNodeWithTag("cross_source_apply_button").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(SiteId.HANIME1, SiteId.EHENTAI, SiteId.NHENTAI, SiteId.ASMR100), appliedIds)
        }
    }

    @Test
    fun clearAllThenQuickSelectComicAppliesOnlyComics() {
        val sites = sampleSites()
        var appliedIds: List<SiteId> = emptyList()
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CrossSiteSourceSheet(
                    sites = sites,
                    selectedIds = sites.map { it.id },
                    onApply = { appliedIds = it },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithTag("cross_source_toggle_all").assertIsDisplayed().performClick()
        compose.onNodeWithTag("cross_source_apply_button").assertIsNotEnabled()
        compose.onNodeWithTag("source_quick_kind_comic").assertIsDisplayed().performClick()
        compose.onNodeWithTag("cross_source_apply_button").assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(listOf(SiteId.EHENTAI, SiteId.NHENTAI), appliedIds)
        }
    }
}
