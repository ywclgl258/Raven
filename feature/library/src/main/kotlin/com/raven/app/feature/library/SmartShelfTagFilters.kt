package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactTagPill
import com.raven.app.core.designsystem.theme.LocalRavenColors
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
                text = "高频标签快选",
                style = MaterialTheme.typography.labelMedium,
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
    val prefix = when (state) {
        SmartShelfTagTriState.IGNORE -> ""
        SmartShelfTagTriState.INCLUDE -> "✓ "
        SmartShelfTagTriState.EXCLUDE -> "✕ "
    }
    RavenCompactTagPill(
        label = "$prefix$label",
        onClick = onClick,
        modifier = modifier.semantics { stateDescription = state.accessibilityLabel },
        selected = state == SmartShelfTagTriState.INCLUDE,
        emphasized = state == SmartShelfTagTriState.EXCLUDE,
    )
}

/**
 * Tri-state filter mode for a tag pill inside Smart Shelf combined rules:
 * `IGNORE -> INCLUDE (✓ 必须包含) -> EXCLUDE (✕ 必须排除) -> IGNORE`.
 */
enum class SmartShelfTagTriState(val accessibilityLabel: String) {
    IGNORE("不参与筛选"),
    INCLUDE("必须包含"),
    EXCLUDE("必须排除"),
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
