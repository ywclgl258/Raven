package com.raven.app.shared.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.shared.designsystem.theme.LocalMotionReduced
import com.raven.app.shared.designsystem.theme.LocalRavenColors
import com.raven.app.shared.designsystem.theme.RavenBreakpoints
import com.raven.app.shared.designsystem.theme.RavenDuration
import com.raven.app.shared.designsystem.theme.RavenGlassVariant
import com.raven.app.shared.designsystem.theme.RavenMaterialTier
import com.raven.app.shared.designsystem.theme.RavenShapes
import com.raven.app.shared.designsystem.theme.RavenSpacing
import com.raven.app.shared.designsystem.theme.RavenWindowWidthClass
import com.raven.app.shared.designsystem.theme.tabular

/** Navigation destination descriptor consumed by [RavenNavigationScaffold]. */
@Immutable
data class RavenNavDestination(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector = icon,
    val badgeCount: Int = 0,
)

/**
 * Adaptive HarmonyOS v5.0 navigation scaffold:
 * - `COMPACT` (`< 600dp`): frosted bottom bar
 * - `MEDIUM` (`600..839dp`): `72dp` icon rail
 * - `EXPANDED` (`840..1199dp`): `96dp` labeled rail
 * - `LARGE` (`>= 1200dp`, Windows PC): `220dp` permanent sidebar
 */
@Composable
fun RavenNavigationScaffold(
    destinations: List<RavenNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    topBar: (@Composable () -> Unit)? = null,
    railHeader: (@Composable ColumnScope.() -> Unit)? = null,
    showNavigation: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    BoxWithConstraints(modifier = modifier.fillMaxSize().background(colors.canvas)) {
        val spec = RavenBreakpoints.specFor(maxWidth)
        CompositionLocalProvider(LocalRavenBreakpointSpec provides spec) {
            if (spec.widthClass == RavenWindowWidthClass.COMPACT) {
                Box(modifier = Modifier.fillMaxSize()) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        topBar?.invoke()
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
                    }
                    if (showNavigation) {
                        CompactFloatingDock(
                            destinations = destinations,
                            selectedId = selectedId,
                            onSelect = onSelect,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            } else {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (showNavigation) {
                        when (spec.widthClass) {
                            RavenWindowWidthClass.LARGE -> DesktopNavSidebar(destinations, selectedId, onSelect, railHeader)
                            RavenWindowWidthClass.EXPANDED -> SideNavRail(destinations, selectedId, onSelect, extended = true, railHeader)
                            else -> SideNavRail(destinations, selectedId, onSelect, extended = false, railHeader)
                        }
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        topBar?.invoke()
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) { content() }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactFloatingDock(
    destinations: List<RavenNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = RavenSpacing.ScreenHorizontal, vertical = RavenSpacing.Item),
        contentAlignment = Alignment.Center,
    ) {
        RavenOpticalSurface(
            shape = RavenShapes.CapsuleShape,
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.THICK,
            cornerRadius = RavenShapes.DialogRadius,
            borderColor = colors.hairline.copy(alpha = 0.55f),
            borderWidth = 1.dp,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .shadow(elevation = 12.dp, shape = RavenShapes.CapsuleShape, clip = false),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 60.dp)
                    .padding(horizontal = RavenSpacing.Inline, vertical = RavenSpacing.Tight),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                destinations.forEach { dest ->
                    VerticalNavItem(
                        destination = dest,
                        selected = dest.id == selectedId,
                        showLabel = true,
                        onClick = { onSelect(dest.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun SideNavRail(
    destinations: List<RavenNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    extended: Boolean,
    header: (@Composable ColumnScope.() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Row(modifier = Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(if (extended) 92.dp else 72.dp)
                .fillMaxHeight()
                .background(colors.surface1)
                .padding(vertical = RavenSpacing.GridRow, horizontal = RavenSpacing.Tight),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            header?.invoke(this)
            destinations.forEach { dest ->
                VerticalNavItem(
                    destination = dest,
                    selected = dest.id == selectedId,
                    showLabel = extended,
                    onClick = { onSelect(dest.id) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(colors.hairline.copy(alpha = 0.35f)),
        )
    }
}

@Composable
private fun DesktopNavSidebar(
    destinations: List<RavenNavDestination>,
    selectedId: String,
    onSelect: (String) -> Unit,
    header: (@Composable ColumnScope.() -> Unit)?,
) {
    val colors = LocalRavenColors.current
    Row(modifier = Modifier.fillMaxHeight()) {
        Column(
            modifier = Modifier
                .width(220.dp)
                .fillMaxHeight()
                .background(colors.surface1)
                .padding(horizontal = RavenSpacing.Item, vertical = RavenSpacing.GridRow),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Tight),
        ) {
            header?.invoke(this)
            if (header != null) Spacer(Modifier.height(RavenSpacing.Inline))
            destinations.forEach { dest ->
                SidebarNavRow(
                    destination = dest,
                    selected = dest.id == selectedId,
                    onClick = { onSelect(dest.id) },
                )
            }
        }
        Box(
            modifier = Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(colors.hairline.copy(alpha = 0.35f)),
        )
    }
}

@Composable
private fun VerticalNavItem(
    destination: RavenNavDestination,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val targetTint = if (selected) colors.brandText else colors.inkSecondary
    val targetPill = when {
        selected -> colors.interactiveSelect
        hovered -> colors.interactiveHover
        else -> Color.Transparent
    }
    val tint = if (motionReduced) targetTint else animateColorAsState(targetTint, tween(RavenDuration.Chip)).value
    val pillColor = if (motionReduced) targetPill else animateColorAsState(targetPill, tween(RavenDuration.Chip)).value
    Column(
        modifier = modifier
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CapsuleShape)
            .clip(RavenShapes.CapsuleShape)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.selected = selected }
            .padding(vertical = RavenSpacing.Tight),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.TextTight),
    ) {
        Box(
            modifier = Modifier
                .clip(RavenShapes.CapsuleShape)
                .background(pillColor)
                .padding(horizontal = RavenSpacing.GridRow, vertical = RavenSpacing.Tight),
            contentAlignment = Alignment.Center,
        ) {
            RavenIcon(
                imageVector = if (selected) destination.selectedIcon else destination.icon,
                contentDescription = if (showLabel) null else destination.label,
                tint = tint,
                size = 22.dp,
            )
            if (destination.badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(6.dp)
                        .clip(RavenShapes.PillShape)
                        .background(colors.brandFill),
                )
            }
        }
        if (showLabel) {
            Text(
                text = destination.label,
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SidebarNavRow(
    destination: RavenNavDestination,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    var focused by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val targetBg = when {
        selected -> colors.interactiveSelect
        hovered -> colors.interactiveHover
        else -> Color.Transparent
    }
    val targetTint = if (selected) colors.brandText else colors.inkPrimary
    val bgColor = if (motionReduced) targetBg else animateColorAsState(targetBg, tween(RavenDuration.Chip)).value
    val tint = if (motionReduced) targetTint else animateColorAsState(targetTint, tween(RavenDuration.Chip)).value
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .ravenTouchTarget(48.dp)
            .onFocusChanged { focused = it.isFocused }
            .ravenFocusRing(focused = focused, shape = RavenShapes.CapsuleShape)
            .clip(RavenShapes.CapsuleShape)
            .background(bgColor)
            .hoverable(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .semantics { this.selected = selected }
            .padding(horizontal = RavenSpacing.Item, vertical = RavenSpacing.Inline),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        RavenIcon(
            imageVector = if (selected) destination.selectedIcon else destination.icon,
            contentDescription = null,
            tint = tint,
            size = 20.dp,
        )
        Text(
            text = destination.label,
            style = MaterialTheme.typography.titleSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (destination.badgeCount > 0) {
            Text(
                text = destination.badgeCount.toString(),
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = colors.onBrandFill,
                modifier = Modifier
                    .clip(RavenShapes.BadgeShape)
                    .background(colors.brandFill)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
