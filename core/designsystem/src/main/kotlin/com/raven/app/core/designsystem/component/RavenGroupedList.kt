package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

/**
 * HarmonyOS Design inset grouped container with a neutral surface and a shared card shape.
 * Use inside settings screens, preferences sheets, and single-screen form sheets instead of
 * chained `AlertDialog` workflows.
 */
@Composable
fun RavenGroupedSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val sectionModifier = if (!title.isNullOrBlank()) {
        modifier.fillMaxWidth().semantics { paneTitle = title }
    } else {
        modifier.fillMaxWidth()
    }
    Column(
        modifier = sectionModifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .semantics { heading() },
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RavenShapes.CardShape)
                .background(colors.surface1)
                .border(0.5.dp, colors.hairline, RavenShapes.CardShape),
        ) {
            content()
        }

        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

/**
 * Crisp `0.5dp` Apple HIG inset hairline divider between rows inside [RavenGroupedSection].
 */
@Composable
fun RavenGroupedDivider(
    modifier: Modifier = Modifier,
    insetWithIcon: Boolean = false,
) {
    val colors = LocalRavenColors.current
    HorizontalDivider(
        modifier = modifier.padding(start = if (insetWithIcon) 56.dp else 16.dp),
        thickness = 0.5.dp,
        color = colors.hairline,
    )
}
