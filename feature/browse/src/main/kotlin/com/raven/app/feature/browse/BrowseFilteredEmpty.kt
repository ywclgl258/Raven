package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes

/** Lets users continue when the selected date range filters out every loaded result. */
@Composable
internal fun FilteredEmptyWithMoreState(
    filteredOutCount: Int,
    isLoadingMore: Boolean,
    onLoadNextPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 28.dp)
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .padding(horizontal = 20.dp, vertical = 24.dp)
            .testTag("filtered_empty_load_next_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.DateRange,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(30.dp),
        )
        Text(
            text = "暂无符合日期范围的作品",
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
        )
        Text(
            text = "已加载的 $filteredOutCount 条作品均不在所选日期范围内，可继续加载下一页。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
        RavenPrimaryButton(
            text = if (isLoadingMore) "加载中…" else "加载下一页",
            onClick = onLoadNextPage,
            enabled = !isLoadingMore,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("filtered_empty_load_next_button"),
            variant = RavenPrimaryButtonVariant.Cta,
            maxLines = 2,
        )
    }
}

/**
 * Optional Boss Key (Safe Cover Blur) quick toggle button for browse top bars.
 */
@Composable
internal fun BossKeyTopBarButton(
    safeCoverMode: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    RavenIconButton(
        onClick = {
            feedback.perform(
                if (safeCoverMode) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
            )
            onToggle()
        },
        modifier = modifier.testTag("boss_key_toggle_button"),
        contentDescription = if (safeCoverMode) "关闭封面模糊" else "一键封面模糊",
    ) {
        Icon(
            imageVector = if (safeCoverMode) RavenIcons.Filled.VisibilityOff else RavenIcons.Outlined.Visibility,
            contentDescription = null,
            tint = if (safeCoverMode) colors.crimson else colors.inkPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}
