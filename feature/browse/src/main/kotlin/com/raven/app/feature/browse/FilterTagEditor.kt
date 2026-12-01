package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.designsystem.component.displayLabel
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes

@OptIn(ExperimentalLayoutApi::class)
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
        IconButton(
            onClick = { if (inputValue.isNotBlank()) onAddTag(inputValue) },
            enabled = inputValue.isNotBlank(),
            modifier = Modifier
                .size(44.dp)
                .clip(RavenShapes.ControlShape)
                .background(if (inputValue.isNotBlank()) colors.primaryCtaContainer else colors.surface2),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Add,
                contentDescription = "添加标签",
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
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tags.forEach { tag ->
                val label = tagDictionary.displayLabel(tag, tag)
                Row(
                    modifier = Modifier
                        .clip(RavenShapes.PillShape)
                        .background(colors.crimson.copy(alpha = 0.14f))
                        .border(0.5.dp, colors.crimson.copy(alpha = 0.35f), RavenShapes.PillShape)
                        .clickable { onRemoveTag(tag) }
                        .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (label != tag) "$label · $tag" else tag,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.inkPrimary,
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = RavenIcons.Outlined.Close,
                        contentDescription = "移除 $tag",
                        tint = colors.crimson,
                        modifier = Modifier.size(14.dp),
                    )
                }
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
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                suggestions.forEach { sug ->
                    Row(
                        modifier = Modifier
                            .clip(RavenShapes.PillShape)
                            .background(colors.surface2)
                            .border(0.5.dp, colors.hairline, RavenShapes.PillShape)
                            .clickable { onAddTag(sug.slug) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "${sug.localizedName} (${sug.slug})",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.inkPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        RemovableTagChips(tags, onRemoveTag, tagDictionary)
    }
}
