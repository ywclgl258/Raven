package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenSecondaryButtonVariant
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * Restrained inline notice shown on sites that neither return listing-level tags nor support
 * server-side exclude tags when the user has active blocked terms.
 */
@Composable
internal fun LimitedTagBlockNoticeBanner(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .testTag("limited_tag_block_notice"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Info,
            contentDescription = null,
            tint = colors.inkSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "该站列表不返回标签，打开详情后可按标签过滤",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "关闭提示",
                tint = colors.inkTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

/**
 * Recovery empty state when client-side blocked-term or date filtering hides an entire page while
 * more pages remain available on the server (`filteredOutCount > 0 && hasMore`).
 */
@Composable
internal fun FilteredEmptyWithMoreState(
    filteredOutCount: Int,
    isLoadingMore: Boolean,
    onLoadNextPage: () -> Unit,
    onManageBlockedTerms: (() -> Unit)? = null,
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
            imageVector = Icons.Outlined.Block,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(30.dp),
        )
        Text(
            text = "本页内容均被筛选/屏蔽",
            style = MaterialTheme.typography.titleMedium,
            color = colors.inkPrimary,
        )
        Text(
            text = "已拉取的 $filteredOutCount 条内容命中当前屏蔽词或日期范围，可继续加载下一页查看其余内容。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkSecondary,
        )
        if (onManageBlockedTerms != null) {
            RavenButtonRow(
                secondary = { buttonModifier ->
                    RavenSecondaryButton(
                        text = "管理屏蔽词",
                        onClick = onManageBlockedTerms,
                        modifier = buttonModifier,
                        variant = RavenSecondaryButtonVariant.Surface2,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        maxLines = 2,
                    )
                },
                primary = { buttonModifier ->
                    RavenPrimaryButton(
                        text = if (isLoadingMore) "加载中…" else "加载下一页",
                        onClick = onLoadNextPage,
                        enabled = !isLoadingMore,
                        modifier = buttonModifier.testTag("filtered_empty_load_next_button"),
                        variant = RavenPrimaryButtonVariant.Cta,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        maxLines = 2,
                    )
                },
            )
        } else {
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
    IconButton(
        onClick = {
            feedback.perform(
                if (safeCoverMode) RavenFeedbackEffect.TOGGLE_OFF else RavenFeedbackEffect.TOGGLE_ON,
            )
            onToggle()
        },
        modifier = modifier.testTag("boss_key_toggle_button"),
    ) {
        Icon(
            imageVector = if (safeCoverMode) Icons.Rounded.VisibilityOff else Icons.Outlined.Visibility,
            contentDescription = if (safeCoverMode) "关闭封面模糊" else "一键封面模糊",
            tint = if (safeCoverMode) colors.crimson else colors.inkPrimary,
            modifier = Modifier.size(21.dp),
        )
    }
}
