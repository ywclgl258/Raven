package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle
import com.raven.app.core.model.MediaItem

@Composable
internal fun OverlayMicroBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .clip(RavenShapes.BadgeShape)
            .background(colors.badgeBackdrop)
            .border(0.5.dp, colors.hairline, RavenShapes.BadgeShape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = RavenTabularTextStyle.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = colors.inkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun buildMediaMetadataLine(item: MediaItem): String = buildList {
    item.author?.name?.takeIf { it.isNotBlank() }?.let { add(it) }
    val views = RavenFormatters.formatCount(item.views)
    if (views.isNotEmpty()) add("$views 次")
    item.dateLabel?.takeIf { it.isNotBlank() }?.let { add(it) }
    item.language?.takeIf { it.isNotBlank() }?.let { add(it) }
}.take(2).joinToString(" · ")
