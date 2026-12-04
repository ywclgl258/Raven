package com.raven.app.feature.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SiteCapability

@Composable
internal fun CrossSiteSuccessCount(
    bucket: CrossSiteBucketState,
    selected: Boolean,
    onLoadMoreClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Text(
        text = bucket.items.size.toString(),
        style = MaterialTheme.typography.labelSmall.tabular(),
        color = if (selected) colors.primaryCtaInk else colors.inkSecondary,
    )
    if (bucket.hasMore) {
        if (bucket.isLoadingMore) {
            RavenCircularProgress(
                size = 12.dp,
                strokeWidth = 1.6.dp,
                color = colors.crimson,
            )
        } else {
            Box(
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable { onLoadMoreClick() }
                    .testTag("cross_load_more_${bucket.site.id.value}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+更多",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.crimson,
                )
            }
        }
    }
}

@Composable
internal fun CrossSiteStatusIndicator(
    bucket: CrossSiteBucketState,
    selected: Boolean,
    onLoadMoreClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    when (bucket.status) {
        CrossSiteStatus.LOADING -> {
            RavenCircularProgress(
                size = 12.dp,
                strokeWidth = 1.6.dp,
                color = colors.crimson,
            )
        }
        CrossSiteStatus.SUCCESS -> {
            CrossSiteSuccessCount(bucket, selected, onLoadMoreClick)
        }
        CrossSiteStatus.EMPTY -> {
            Text(
                text = "0",
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.inkTertiary,
            )
        }
        CrossSiteStatus.ERROR -> {
            Icon(
                imageVector = RavenIcons.Outlined.Refresh,
                contentDescription = "重试 ${bucket.site.shortName}",
                tint = colors.error,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelSmall,
                color = colors.error,
            )
        }
        CrossSiteStatus.AUTH_REQUIRED -> {
            val isAgeConfirmation = bucket.site.hasCapability(SiteCapability.AGE_CONFIRMATION)
            Icon(
                imageVector = RavenIcons.Outlined.Lock,
                contentDescription = if (isAgeConfirmation) null else "需登录",
                tint = colors.warning,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = if (isAgeConfirmation) stringResource(R.string.browse_age_confirmation_label) else "登录",
                style = MaterialTheme.typography.labelSmall,
                color = colors.warning,
            )
        }
        CrossSiteStatus.IDLE -> Unit
    }
}

@Composable
internal fun CrossSiteStatusChip(
    bucket: CrossSiteBucketState,
    selected: Boolean,
    onFilterClick: () -> Unit,
    onRetryClick: () -> Unit,
    onLoadMoreClick: () -> Unit,
    onAuthClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }

    val containerColor = when {
        selected -> colors.primaryCtaContainer
        bucket.status == CrossSiteStatus.ERROR -> colors.error.copy(alpha = 0.14f)
        bucket.status == CrossSiteStatus.AUTH_REQUIRED -> colors.warning.copy(alpha = 0.14f)
        else -> colors.surface1
    }
    val borderColor = when {
        selected -> colors.crimson
        bucket.status == CrossSiteStatus.ERROR -> colors.error.copy(alpha = 0.35f)
        bucket.status == CrossSiteStatus.AUTH_REQUIRED -> colors.warning.copy(alpha = 0.35f)
        else -> colors.hairline
    }
    val contentColor = when {
        selected -> colors.primaryCtaInk
        bucket.status == CrossSiteStatus.ERROR -> colors.error
        bucket.status == CrossSiteStatus.AUTH_REQUIRED -> colors.warning
        else -> colors.inkPrimary
    }

    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RavenShapes.PillShape)
            .background(containerColor)
            .border(0.5.dp, borderColor, RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .semantics { bucket.errorMessage?.let { stateDescription = it } }
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                when (bucket.status) {
                    CrossSiteStatus.ERROR -> onRetryClick()
                    CrossSiteStatus.AUTH_REQUIRED -> onAuthClick()
                    CrossSiteStatus.SUCCESS -> onFilterClick()
                    else -> Unit
                }
            }
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .testTag("cross_status_${bucket.site.id.value}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = bucket.site.shortName,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 1,
        )

        CrossSiteStatusIndicator(bucket, selected, onLoadMoreClick)
    }
}
