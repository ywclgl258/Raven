package com.raven.app.feature.browse

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenMorphIcon
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SiteDescriptor

@Composable
internal fun SiteSwitcherTile(
    site: SiteDescriptor,
    tiles: SiteTileOptions,
    modifier: Modifier,
    reorderEnabled: Boolean = false,
    isDropTarget: Boolean = false,
    accessibilityReorderActions: List<CustomAccessibilityAction> = emptyList(),
    category: SiteSwitcherCategory? = null,
) {
    val isSelected = site.id == tiles.activeSiteId
    val isStartupDefault = site.id == tiles.startupDefaultSiteId
    val isPinned = site.id in tiles.pinned
    val isUnhealthy = site.id in tiles.unhealthy
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val interactionSource = remember { MutableInteractionSource() }
    val colorSpec = RavenMotion.chipColorTween(motionReduced)

    val onElevatedSurface = isDropTarget || (tiles.startupSiteMode && isStartupDefault) || isSelected
    val containerColor by animateColorAsState(
        targetValue = if (onElevatedSurface) colors.surface3 else colors.surface1,
        animationSpec = colorSpec,
        label = "siteTileContainer",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isDropTarget -> colors.crimson
            isSelected -> colors.crimson.copy(alpha = 0.72f)
            tiles.startupSiteMode && isStartupDefault -> colors.crimson.copy(alpha = 0.72f)
            isStartupDefault -> colors.rimHighlight
            tiles.editPinsMode && isPinned -> colors.rimHighlight
            else -> colors.hairline
        },
        animationSpec = colorSpec,
        label = "siteTileBorder",
    )

    Column(
        modifier = modifier
            .heightIn(min = 56.dp)
            .clip(RavenShapes.ControlShape)
            .background(containerColor)
            .border(
                width = if (isSelected || isDropTarget) 1.dp else 0.5.dp,
                color = borderColor,
                shape = RavenShapes.ControlShape,
            )
            .semantics {
                if (accessibilityReorderActions.isNotEmpty()) {
                    customActions = accessibilityReorderActions
                }
            }
            .ravenSpringPress(interactionSource = interactionSource)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { tiles.open(site.id) },
                onLongClick = { if (!tiles.startupSiteMode && !reorderEnabled) tiles.togglePin(site.id) },
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("site_tile_${site.id.value}"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SiteTileTitle(site, isSelected, isUnhealthy, isPinned, tiles.editPinsMode, site.id in tiles.authenticated)
        SiteTileSubtitle(site, isUnhealthy, isStartupDefault, onSurface3 = onElevatedSurface, category = category)
    }
}

@Composable
private fun SiteTileTitle(
    site: SiteDescriptor,
    isSelected: Boolean,
    isUnhealthy: Boolean,
    isPinned: Boolean,
    editPinsMode: Boolean,
    isAuthenticated: Boolean,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isSelected || isUnhealthy) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(if (isSelected) colors.crimson else colors.warning))
        }
        Text(
            text = site.shortName,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (editPinsMode || isPinned) {
            RavenMorphIcon(
                glyph = if (isPinned) RavenMorphIcons.PinFilled else RavenMorphIcons.PinOutline,
                contentDescription = if (isPinned) "已置顶" else "置顶",
                tint = if (isPinned) colors.crimson else colors.inkTertiary,
                size = 14.dp,
                springPreset = MorphSpringPreset.SNAPPY,
            )
        } else if (site.networkProfile.requiresAuthGate) {
            Icon(
                imageVector = if (isAuthenticated) RavenIcons.Outlined.LockOpen else RavenIcons.Outlined.Lock,
                contentDescription = if (isAuthenticated) "已登录" else "需要登录",
                tint = if (isAuthenticated) colors.success else colors.warning,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun SiteTileSubtitle(
    site: SiteDescriptor,
    isUnhealthy: Boolean,
    isStartupDefault: Boolean,
    onSurface3: Boolean,
    category: SiteSwitcherCategory?,
) {
    val colors = LocalRavenColors.current
    val accessNote = site.accessNote
    val detail = when {
        isUnhealthy -> "连接异常 · ${site.defaultHost}"
        !accessNote.isNullOrBlank() -> accessNote
        else -> site.defaultHost
    }
    val secondaryLine = when {
        category == null -> detail
        detail.isBlank() -> stringResource(category.title)
        else -> "${stringResource(category.title)} · $detail"
    }
    if (secondaryLine.isNotBlank() || isStartupDefault) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (secondaryLine.isNotBlank()) {
                Text(
                    text = secondaryLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        isUnhealthy -> colors.warning
                        onSurface3 || !accessNote.isNullOrBlank() -> colors.inkSecondary
                        else -> colors.inkTertiary
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }
            if (isStartupDefault) {
                RavenStatusPill(
                    text = "启动页",
                    tone = RavenStatusTone.ACCENT,
                )
            }
        }
    }
}
