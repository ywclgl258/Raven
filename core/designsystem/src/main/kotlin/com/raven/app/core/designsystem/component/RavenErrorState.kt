package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

private const val DEFAULT_ERROR_TITLE = "加载失败"
private const val DEFAULT_RETRY_LABEL = "重试"

/**
 * Centered Dark error state with high-contrast Retry CTA, optional [category] preset metadata,
 * assertive live-region announcement, and optional secondary action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RavenErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    title: String = DEFAULT_ERROR_TITLE,
    retryLabel: String = DEFAULT_RETRY_LABEL,
    secondaryActionLabel: String? = null,
    onSecondaryActionClick: (() -> Unit)? = null,
    category: RavenErrorCategory? = null,
    leadingContent: (@Composable (compact: Boolean) -> Unit)? = null,
    supportingAction: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val spec = remember(category) { category?.let(::resolveErrorCategorySpec) }
    val resolvedTitle = if (spec != null && title == DEFAULT_ERROR_TITLE) spec.title else title
    val resolvedRetryLabel = if (spec != null && retryLabel == DEFAULT_RETRY_LABEL) spec.primaryActionLabel else retryLabel
    val resolvedSecondary = secondaryActionLabel ?: spec?.secondaryActionLabel
    RavenStatePanel(modifier, "raven_error_state") { compact ->
        if (leadingContent != null) leadingContent(compact)
        else if (!compact) ErrorStatePresence(badgeIcon = spec?.icon)
        Text(
            text = resolvedTitle,
            style = MaterialTheme.typography.titleLarge,
            color = colors.inkPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = if (message.contains("://")) "无法打开此地址，请返回后重新选择。" else message,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.inkSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .semantics { liveRegion = LiveRegionMode.Assertive },
        )
        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenPrimaryButton(
                text = resolvedRetryLabel,
                onClick = onRetry,
                variant = RavenPrimaryButtonVariant.Cta,
                leadingIcon = RavenIcons.Outlined.Refresh,
                modifier = Modifier.testTag("raven_error_retry"),
            )
            if (!resolvedSecondary.isNullOrBlank() && onSecondaryActionClick != null) {
                RavenSecondaryButton(text = resolvedSecondary, onClick = onSecondaryActionClick)
            }
        }
        supportingAction?.invoke()
    }
}
