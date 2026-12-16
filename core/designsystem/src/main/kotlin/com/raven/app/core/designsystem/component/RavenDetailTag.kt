package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.RavenTypography
import com.raven.app.core.model.TagRef

/** Namespaces stay recognizable across works. Untyped tags keep their color across translations. */
internal fun RavenExtendedColors.tagMarker(tag: TagRef): Color = when (tag.namespace.lowercase()) {
    "category", "type", "genre" -> warning
    "character", "artist", "author" -> success
    else -> listOf(crimsonText, success, warning)[Math.floorMod(tag.slug.ifBlank { tag.label }.lowercase().hashCode(), 3)]
}

@Composable
fun RavenDetailTag(
    tag: TagRef,
    modifier: Modifier = Modifier,
    label: String = tag.label,
    selected: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val marker = colors.tagMarker(tag)
    val active = selected == true
    val background = if (active) colors.primaryCtaContainer else marker.copy(alpha = 0.14f).compositeOver(colors.surface1)
    val ink = if (active) colors.primaryCtaInk else colors.inkPrimary
    val shape = RavenShapes.BadgeShape
    val face = @Composable {
        Row(
            modifier = Modifier.heightIn(min = 34.dp)
                .background(background, shape)
                .border(0.5.dp, marker.copy(alpha = 0.48f).compositeOver(background), shape)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            if (active) {
                Icon(RavenIcons.Filled.NotificationsActive, contentDescription = null, Modifier.size(15.dp), tint = ink)
            } else {
                Box(Modifier.size(8.dp).background(marker))
            }
            Text(
                text = label.ifBlank { tag.slug },
                style = RavenTypography.labelLarge,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    if (onClick == null) {
        Box(modifier.heightIn(min = RavenMinTouchTargetSize), contentAlignment = Alignment.Center) { face() }
    } else {
        CompactActionTarget(modifier, selected, emphasized = false, enabled = true, onClick, onLongClick, face)
    }
}
