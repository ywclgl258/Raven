package com.raven.app.core.designsystem

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import com.dropbox.differ.SimpleImageComparator
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.raven.app.core.designsystem.component.RAVEN_SKELETON_DELAY_MS
import com.raven.app.core.designsystem.component.RavenDetailSkeleton
import com.raven.app.core.designsystem.component.RavenDownloadListSkeleton
import com.raven.app.core.designsystem.component.RavenHeroSkeleton
import com.raven.app.core.designsystem.component.RavenSearchResultSkeleton
import com.raven.app.core.designsystem.component.RavenSettingsSkeleton
import com.raven.app.core.designsystem.component.RavenShelfSkeleton
import com.raven.app.core.designsystem.component.RavenWorkDetailScaffold
import com.raven.app.core.designsystem.component.RavenWorkErrorState
import com.raven.app.core.designsystem.component.RavenWorkLoading
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTheme
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RavenDesignSystemV31ScreenshotTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun surfaceRampDark() = captureBoard("ds-surface-ramp-dark", themeMode = ThemeMode.DARK) { SurfaceRampFixture() }

    @Test
    fun surfaceRampLight() = captureBoard("ds-surface-ramp-light", themeMode = ThemeMode.LIGHT) { SurfaceRampFixture() }

    @Test
    fun buttonMatrixDark() = captureBoard("ds-buttons-dark", themeMode = ThemeMode.DARK) { ButtonMatrixFixture() }

    @Test
    fun buttonMatrixLight() = captureBoard("ds-buttons-light", themeMode = ThemeMode.LIGHT) { ButtonMatrixFixture() }

    @Test
    fun styledTextFieldDark() = captureBoard("ds-textfields-dark", themeMode = ThemeMode.DARK) { StyledTextFieldFixture() }

    @Test
    fun styledTextFieldLight() = captureBoard("ds-textfields-light", themeMode = ThemeMode.LIGHT) { StyledTextFieldFixture() }

    @Test
    fun pillsTagsChipsDark() = captureBoard("ds-pills-tags-chips-dark", themeMode = ThemeMode.DARK) {
        PillsTagsAndChipsFixture()
    }

    @Test
    fun pillsTagsChipsLight() = captureBoard("ds-pills-tags-chips-light", themeMode = ThemeMode.LIGHT) {
        PillsTagsAndChipsFixture()
    }

    @Test
    fun groupedRowExtreme320Font200() = captureBoard("ds-grouped-row-320dp-font200", widthDp = 320, fontScale = 2.0f) {
        GroupedRowSpecFixture()
    }

    @Test
    fun groupedRowBaseline360Font100() = captureBoard(
        name = "ds-grouped-row-360dp-font100",
        widthDp = 360,
        fontScale = 1.0f,
        verifySemantics = {
            compose.onNodeWithTag("grouped_row_speed")
                .assertTextContains("默认播放倍速")
                .assertTextContains("1.25x")
        },
    ) {
        GroupedRowSpecFixture()
    }

    @Test
    fun snackbarAvatarDark() = captureBoard("ds-snackbar-avatar-dark", themeMode = ThemeMode.DARK) {
        SnackbarAndAvatarFixture()
    }

    @Test
    fun snackbarAvatarLight() = captureBoard("ds-snackbar-avatar-light", themeMode = ThemeMode.LIGHT) {
        SnackbarAndAvatarFixture()
    }

    @Test
    fun downloadContinueCompact320() = captureBoard("ds-download-continue-320dp", widthDp = 320) {
        DownloadAndContinueFixture()
    }

    @Test
    fun downloadContinueRegular360() = captureBoard("ds-download-continue-360dp", widthDp = 360) {
        DownloadAndContinueFixture()
    }

    @Test
    fun skeletonHero() = captureBoard("ds-skeleton-hero", padded = false) { RavenHeroSkeleton() }

    @Test
    fun skeletonDetailCompact() = captureBoard("ds-skeleton-detail-compact", widthDp = 360, padded = false) {
        RavenDetailSkeleton()
    }

    @Test
    fun skeletonDetailExpanded() = captureBoard("ds-skeleton-detail-expanded", widthDp = 840, heightDp = 720, padded = false) {
        RavenDetailSkeleton()
    }

    @Test
    fun skeletonSettings() = captureBoard("ds-skeleton-settings") { RavenSettingsSkeleton() }

    @Test
    fun skeletonShelfAndSearch() = captureBoard(
        name = "ds-skeleton-shelf-search",
        padded = false,
        advanceClockMs = RAVEN_SKELETON_DELAY_MS + 50L,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(vertical = 16.dp)) {
            RavenShelfSkeleton(slotCount = 2)
            RavenSearchResultSkeleton(rowCount = 2)
        }
    }

    @Test
    fun skeletonDownloadList() = captureBoard(
        name = "ds-skeleton-download-list",
        advanceClockMs = RAVEN_SKELETON_DELAY_MS + 50L,
    ) {
        RavenDownloadListSkeleton(rowCount = 3)
    }

    @Test
    fun selectionControlsDark() = captureBoard("ds-selection-controls-dark", themeMode = ThemeMode.DARK) {
        SelectionControlsAndTabsFixture()
    }

    @Test
    fun selectionControlsLight() = captureBoard("ds-selection-controls-light", themeMode = ThemeMode.LIGHT) {
        SelectionControlsAndTabsFixture()
    }

    @Test
    fun selectionControlsFont200() = captureBoard("ds-selection-controls-font200", fontScale = 2.0f) {
        SelectionControlsAndTabsFixture()
    }

    private val preview = MediaItem(SiteId.LINOVELIB, "demo", "", MediaKind.NOVEL, "云海列车 · 春日旅行手记")

    @Test
    fun workLoadingPhone() = captureBoard(
        "ds-work-loading-phone", heightDp = 760, padded = false, advanceClockMs = RAVEN_SKELETON_DELAY_MS + 100,
    ) {
        RavenWorkDetailScaffold(preview, onBack = {}) { RavenWorkLoading(it, preview) }
    }

    @Test
    fun workLoadingWide() = captureBoard(
        "ds-work-loading-wide", widthDp = 960, heightDp = 620, themeMode = ThemeMode.LIGHT,
        padded = false, advanceClockMs = RAVEN_SKELETON_DELAY_MS + 100,
    ) {
        RavenWorkDetailScaffold(preview, onBack = {}) { RavenWorkLoading(it, preview) }
    }

    @Test
    fun workErrorLargeText() = captureBoard(
        "ds-work-error-large", widthDp = 320, heightDp = 640, fontScale = 2f, padded = false,
    ) {
        RavenWorkDetailScaffold(preview, onBack = {}) {
            RavenWorkErrorState(preview, "无法打开轻小说", "网络连接已断开，请检查网络后重试。", onRetry = {})
        }
    }

    private fun captureBoard(
        name: String,
        widthDp: Int = 360,
        heightDp: Int = 900,
        fontScale: Float = 1.0f,
        themeMode: ThemeMode = ThemeMode.DARK,
        padded: Boolean = true,
        advanceClockMs: Long = 0L,
        verifySemantics: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        val orientation = if (widthDp > heightDp) "land" else "port"
        val nightMode = if (themeMode == ThemeMode.LIGHT) "notnight" else "night"
        RuntimeEnvironment.setQualifiers("zh-rCN-w${widthDp}dp-h${heightDp}dp-$orientation-$nightMode-mdpi")
        RuntimeEnvironment.setFontScale(fontScale)

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    RavenTheme(
                        reduceTransparency = true,
                        uiSoundEffectsEnabled = false,
                        themeMode = themeMode,
                        reduceMotion = true,
                    ) {
                        CompositionLocalProvider(LocalMotionReduced provides true) {
                            val colors = LocalRavenColors.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.canvas)
                                    .then(if (padded) Modifier.padding(16.dp) else Modifier)
                                    .testTag("ds_snapshot_root"),
                            ) {
                                content()
                            }
                        }
                    }
                }
            }

            if (advanceClockMs > 0L) {
                compose.waitForIdle()
                compose.mainClock.advanceTimeBy(advanceClockMs)
                compose.waitForIdle()
            }
            compose.onNodeWithTag("ds_snapshot_root", useUnmergedTree = true).assertIsDisplayed()
            verifySemantics()
            compose.onRoot().captureRoboImage(
                "$name.png",
                roborazziOptions = RoborazziOptions(
                    compareOptions = RoborazziOptions.CompareOptions(
                        imageComparator = SimpleImageComparator(maxDistance = 0.04f),
                    ),
                ),
            )
        }
    }
}
