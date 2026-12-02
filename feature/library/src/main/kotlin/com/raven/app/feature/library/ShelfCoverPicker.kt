package com.raven.app.feature.library

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenImage
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun ShelfCoverPicker(
    candidates: List<ShelfEntryUi>,
    selectedCoverKey: String?,
    onSelect: (String?) -> Unit,
) {
    val colors = LocalRavenColors.current
    RavenGroupedSection(title = "自定义封面") {
        LazyRow(
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "auto_cover") {
                val selected = selectedCoverKey == null
                ShelfCoverOption(selected, background = colors.surface2, onClick = { onSelect(null) }) {
                    Text(
                        text = "自动",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) colors.crimson else colors.inkSecondary,
                    )
                }
            }
            items(items = candidates, key = { "cover_${it.compositeKey}" }) { entry ->
                val selected = selectedCoverKey == entry.compositeKey
                ShelfCoverOption(selected, onClick = { onSelect(entry.compositeKey) }) {
                    RavenImage(
                        url = entry.coverUrl,
                        siteId = entry.siteId,
                        contentDescription = entry.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShelfCoverOption(
    selected: Boolean,
    onClick: () -> Unit,
    background: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(68.dp)
            .clip(RavenShapes.ControlShape)
            .then(if (background == Color.Unspecified) Modifier else Modifier.background(background))
            .border(
                width = if (selected) 2.dp else 0.5.dp,
                color = if (selected) colors.crimson else colors.hairline,
                shape = RavenShapes.ControlShape,
            )
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
