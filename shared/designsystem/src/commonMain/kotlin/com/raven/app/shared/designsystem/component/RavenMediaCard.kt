package com.raven.app.shared.designsystem.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing

/**
 * Canonical HarmonyOS v5.0 cover-first media poster card (`16dp` radius, borderless opaque
 * `surface1` at rest — subtle stroke only on hover/focus; strictly NO glass blur on content-layer
 * cards per `DESIGN_GUIDE.md` §7). Optional [trailingAction] keeps the cover pure artwork.
 */
@Composable
fun RavenMediaPosterCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    aspectRatio: Float = 0.72f,
    badgeText: String? = null,
    footerBadgeText: String? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    cover: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val border = if (hovered || focused) BorderStroke(1.dp, colors.controlStroke) else null

    Surface(
        shape = RavenShapes.CardShape,
        color = colors.surface1,
        border = border,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CardShape)
            .clip(RavenShapes.CardShape)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Column {
            PosterCoverSlot(aspectRatio, badgeText, footerBadgeText, cover)
            PosterMetadataRow(
                title = title,
                subtitle = subtitle,
                trailingAction = trailingAction,
            )
        }
    }
}

@Composable
private fun PosterMetadataRow(
    title: String,
    subtitle: String?,
    trailingAction: (@Composable () -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = RavenSpacing.Item,
                end = if (trailingAction != null) RavenSpacing.Tight else RavenSpacing.Item,
                top = RavenSpacing.Inline,
                bottom = RavenSpacing.Item,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.TextTight),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingAction?.invoke()
    }
}

@Composable
private fun PosterCoverSlot(
    aspectRatio: Float,
    badgeText: String?,
    footerBadgeText: String?,
    cover: @Composable BoxScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .background(colors.surface2)
            .clip(RavenShapes.CardShape),
    ) {
        cover()
        if (!badgeText.isNullOrBlank()) {
            RavenTagBadge(
                text = badgeText,
                emphasized = true,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(RavenSpacing.Inline),
            )
        }
        if (!footerBadgeText.isNullOrBlank()) {
            RavenTagBadge(
                text = footerBadgeText,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(RavenSpacing.Inline),
            )
        }
    }
}
