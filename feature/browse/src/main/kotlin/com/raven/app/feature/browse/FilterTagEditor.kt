package com.raven.app.feature.browse

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress

@Composable
internal fun TagInput(
    inputValue: String,
    placeholder: String,
    onInputChange: (String) -> Unit,
    onAddTag: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CompactSheetTextField(
            value = inputValue,
            onValueChange = onInputChange,
            placeholder = placeholder,
            onDone = { if (inputValue.isNotBlank()) onAddTag(inputValue) },
            modifier = Modifier.weight(1f),
        )
        RavenIconButton(
            onClick = { if (inputValue.isNotBlank()) onAddTag(inputValue) },
            enabled = inputValue.isNotBlank(),
            modifier = Modifier
                .size(48.dp)
                .clip(RavenShapes.ControlShape)
                .background(if (inputValue.isNotBlank()) colors.primaryCtaContainer else colors.surface2),
            contentDescription = "添加标签",
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Add,
                contentDescription = null,
                tint = if (inputValue.isNotBlank()) colors.primaryCtaInk else colors.inkTertiary,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RemovableTagChips(
    tags: List<String>,
    onRemoveTag: (String) -> Unit,
    tagDictionary: TagDictionary,
) {
    val colors = LocalRavenColors.current
    if (tags.isNotEmpty()) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tags.forEach { tag ->
                val label = tagDictionary.displayLabel(tag, tag)
                TagEditorChip(
                    label = if (label != tag) "$label · $tag" else tag,
                    actionLabel = "移除 $tag",
                    onClick = { onRemoveTag(tag) },
                    container = colors.crimson.copy(alpha = 0.14f),
                    border = colors.crimson.copy(alpha = 0.35f),
                    trailingIcon = {
                        Icon(
                            imageVector = RavenIcons.Outlined.Close,
                            contentDescription = null,
                            tint = colors.crimson,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagChipsEditorBlock(
    tags: List<String>,
    inputValue: String,
    placeholder: String,
    onInputChange: (String) -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
    tagDictionary: TagDictionary,
) {
    val colors = LocalRavenColors.current
    val suggestions = remember(inputValue) {
        if (inputValue.isBlank()) emptyList() else tagDictionary.suggest(inputValue, limit = 5)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TagInput(inputValue, placeholder, onInputChange, onAddTag)

        if (suggestions.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestions.forEach { sug ->
                    TagEditorChip(
                        label = "${sug.localizedName} (${sug.slug})",
                        actionLabel = "添加 ${sug.localizedName}",
                        onClick = { onAddTag(sug.slug) },
                        container = colors.surface2,
                        border = colors.hairline,
                    )
                }
            }
        }

        RemovableTagChips(tags, onRemoveTag, tagDictionary)
    }
}

@Composable
private fun TagEditorChip(
    label: String,
    actionLabel: String,
    onClick: () -> Unit,
    container: Color,
    border: Color,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RavenShapes.PillShape)
            .background(container)
            .border(0.5.dp, border, RavenShapes.PillShape)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button, onClickLabel = actionLabel) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelMedium,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        trailingIcon?.invoke()
    }
}
