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
    fun statusActionsTargetTheRightSiteAndEmptyResultsStayCollapsed() {
        val sites = sampleSites()
        val buckets = listOf(
            CrossSiteBucketState(sites[0], CrossSiteStatus.SUCCESS, hasMore = true),
            CrossSiteBucketState(sites[1], CrossSiteStatus.ERROR),
            CrossSiteBucketState(sites[2], CrossSiteStatus.AUTH_REQUIRED),
            CrossSiteBucketState(sites[3], CrossSiteStatus.EMPTY),
        )
        val actions = mutableListOf<Pair<String, SiteId>>()
        compose.setContent {
            RavenTheme(uiSoundEffectsEnabled = false) {
                CrossSiteStatusSheet(
                    SearchUiState(crossSiteBuckets = buckets),
                    onRetry = { actions += "retry" to it },
                    onLoadMore = { actions += "more" to it },
                    onFilter = { actions += "filter" to it },
                    onAuthenticate = { actions += "login" to it },
                    onDismiss = {},
                )
            }
        }
        fun status(index: Int) = compose.onNodeWithTag("cross_status_${sites[index].id.value}")
        status(3).assertDoesNotExist()
        compose.onNodeWithTag("cross_load_more_${sites[0].id.value}").performClick()
        (0..2).forEach { status(it).performClick() }
        compose.onNodeWithTag("cross_status_empty_toggle").performClick()
        status(3).assertIsDisplayed()
        assertEquals(
            listOf("more" to sites[0].id, "filter" to sites[0].id, "retry" to sites[1].id, "login" to sites[2].id),
            actions,
        )
    }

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
