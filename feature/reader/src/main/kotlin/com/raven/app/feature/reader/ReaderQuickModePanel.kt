package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenFrostedSurface
import com.raven.app.core.model.ImageUpscaleMode
import com.raven.app.core.model.ReaderFit
import com.raven.app.core.model.ReaderMode

/**
 * Compact frosted quick panel floating above the bottom bar for instant reading mode & fit switching.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReaderQuickModePanel(
    currentMode: ReaderMode,
    currentFit: ReaderFit,
    isLandscapeViewport: Boolean,
    modifier: Modifier = Modifier,
    stripPageGapDp: Int = 0,
    upscaleMode: ImageUpscaleMode = ImageUpscaleMode.OFF,
    onSelectMode: (ReaderMode) -> Unit,
    onSelectFit: (ReaderFit) -> Unit,
    onSelectStripGap: (Int) -> Unit = {},
    onSelectUpscaleMode: (ImageUpscaleMode) -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .ravenFrostedSurface(
                reduceTransparency = reduceTransparency,
                shape = RavenShapes.CardShape,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(ReaderTestTags.READER_MODE_PANEL),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "阅读模式",
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkSecondary,
        )
        ReaderPreferenceChoices(ReaderMode.entries, currentMode, ::readerModeLabel, onSelectMode)
        if (currentMode == ReaderMode.SPREAD && !isLandscapeViewport) {
            Text(
                text = "竖屏自动单页显示，横屏自动启用双页并排",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
            )
        }
        if (currentMode == ReaderMode.STRIP) {
            Text(
                text = "条漫页间距",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
            ReaderPreferenceChoices(STRIP_PAGE_GAP_PRESETS_DP, stripPageGapDp, ::stripPageGapLabel, onSelectStripGap)
        } else if (currentMode == ReaderMode.LTR || currentMode == ReaderMode.RTL) {
            Text(
                text = "画面适配",
                style = MaterialTheme.typography.labelMedium,
                color = colors.inkSecondary,
            )
            ReaderPreferenceChoices(ReaderFit.entries, currentFit, ::readerFitLabel, onSelectFit)
        }
        Text(text = "图片超分", style = MaterialTheme.typography.labelMedium, color = colors.inkSecondary)
        ReaderPreferenceChoices(ImageUpscaleMode.entries, upscaleMode, ImageUpscaleMode::label, onSelectUpscaleMode)
        if (upscaleMode.isEnabled) {
            RavenInlineBanner(
                message = UPSCALE_PERFORMANCE_WARNING,
                tone = RavenStatusTone.WARNING,
                modifier = Modifier.testTag("reader_quick_upscale_warning"),
            )
        }
    }
}
