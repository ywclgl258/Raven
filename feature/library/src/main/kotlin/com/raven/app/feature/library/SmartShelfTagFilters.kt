package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SmartShelfFilterSpec
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FrequentTagFilters(
    filter: SmartShelfFilterSpec,
    onChange: (SmartShelfFilterSpec) -> Unit,
    frequentTags: List<SmartShelfTagChipOption>,
) {
    val colors = LocalRavenColors.current
    if (frequentTags.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "高频标签快选（轻点切换：忽略 → ✓ 必须包含 → ✕ 必须排除）",
                style = MaterialTheme.typography.labelSmall,
                color = colors.inkSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                frequentTags.forEach { tag ->
                    val state = filter.tagTriState(tag.slug)
                    SmartShelfTriStateTagPill(
                        label = tag.label,
                        state = state,
                        onClick = { onChange(filter.cycleTagTriState(tag.slug)) },
                        modifier = Modifier.testTag("smart_tag_tri_${tag.slug}"),
                    )
                }
            }
        }
    }
}

@Composable
internal fun SmartShelfTriStateTagPill(
    label: String,
    state: SmartShelfTagTriState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val feedback = LocalRavenFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val backgroundColor = when (state) {
        SmartShelfTagTriState.IGNORE -> colors.surface2
        SmartShelfTagTriState.INCLUDE -> colors.inkPrimary
        SmartShelfTagTriState.EXCLUDE -> colors.errorFill
    }
    val borderColor = when (state) {
        SmartShelfTagTriState.IGNORE -> colors.hairline
        SmartShelfTagTriState.INCLUDE -> colors.inkPrimary
        SmartShelfTagTriState.EXCLUDE -> colors.error
    }
    val contentColor = when (state) {
        SmartShelfTagTriState.IGNORE -> colors.inkSecondary
        SmartShelfTagTriState.INCLUDE -> colors.canvas
        SmartShelfTagTriState.EXCLUDE -> colors.inkPrimary
    }
    val prefix = when (state) {
        SmartShelfTagTriState.IGNORE -> ""
        SmartShelfTagTriState.INCLUDE -> "✓ "
        SmartShelfTagTriState.EXCLUDE -> "✕ "
    }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .ravenSpringPress(interactionSource = interactionSource)
            .clickable(interactionSource = interactionSource, indication = LocalIndication.current, role = Role.Button) {
                feedback.perform(RavenFeedbackEffect.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 36.dp)
                .clip(RavenShapes.PillShape)
                .background(backgroundColor)
                .border(if (state == SmartShelfTagTriState.IGNORE) 0.5.dp else 1.dp, borderColor, RavenShapes.PillShape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$prefix$label",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (state == SmartShelfTagTriState.IGNORE) FontWeight.Normal else FontWeight.SemiBold,
                    textDecoration = if (state == SmartShelfTagTriState.EXCLUDE) TextDecoration.LineThrough else TextDecoration.None,
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Tri-state filter mode for a tag pill inside Smart Shelf combined rules:
 * `IGNORE -> INCLUDE (✓ 必须包含) -> EXCLUDE (✕ 必须排除) -> IGNORE`.
 */
enum class SmartShelfTagTriState {
    IGNORE,
    INCLUDE,
    EXCLUDE,
}

data class SmartShelfTagChipOption(
    val slug: String,
    val label: String,
    val count: Int,
)

internal fun SmartShelfFilterSpec.tagTriState(tag: String): SmartShelfTagTriState {
    val needle = tag.trim().lowercase(Locale.ROOT)
    if (needle.isEmpty()) return SmartShelfTagTriState.IGNORE
    if (includeTags.any { it.trim().lowercase(Locale.ROOT) == needle }) return SmartShelfTagTriState.INCLUDE
    if (excludeTags.any { it.trim().lowercase(Locale.ROOT) == needle }) return SmartShelfTagTriState.EXCLUDE
    return SmartShelfTagTriState.IGNORE
}

internal fun SmartShelfFilterSpec.cycleTagTriState(tag: String): SmartShelfFilterSpec {
    val clean = tag.trim()
    if (clean.isEmpty()) return this
    val needle = clean.lowercase(Locale.ROOT)
    val withoutInclude = includeTags.filterNot { it.trim().lowercase(Locale.ROOT) == needle }
    val withoutExclude = excludeTags.filterNot { it.trim().lowercase(Locale.ROOT) == needle }
    return when (tagTriState(clean)) {
        SmartShelfTagTriState.IGNORE -> copy(
            includeTags = withoutInclude + clean,
            excludeTags = withoutExclude,
        )
        SmartShelfTagTriState.INCLUDE -> copy(
            includeTags = withoutInclude,
            excludeTags = withoutExclude + clean,
        )
        SmartShelfTagTriState.EXCLUDE -> copy(
            includeTags = withoutInclude,
            excludeTags = withoutExclude,
        )
    }
}
