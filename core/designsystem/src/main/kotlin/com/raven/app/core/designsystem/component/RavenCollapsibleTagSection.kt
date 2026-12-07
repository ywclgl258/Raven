@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.RavenMotion
import com.raven.app.core.designsystem.theme.RavenSpacing

const val RAVEN_DEFAULT_COLLAPSED_TAG_COUNT: Int = 8

/**
 * Stateless collapsible tag section enforcing the v3.2 detail-page tag budget (`<= 8` visible by
 * default) without permanent instructional subtitles.
 */
@Composable
fun <T> RavenCollapsibleTagSection(
    tags: List<T>,
    modifier: Modifier = Modifier,
    title: String = "标签",
    collapsedLimit: Int = RAVEN_DEFAULT_COLLAPSED_TAG_COUNT,
    horizontalPadding: Dp = RavenSpacing.ScreenHorizontal,
    key: ((T) -> Any)? = null,
    tagContent: @Composable (T) -> Unit,
) {
    if (tags.isEmpty()) return

    val motionReduced = LocalMotionReduced.current
    val safeLimit = collapsedLimit.coerceAtLeast(1)
    var expanded by remember(tags) { mutableStateOf(false) }
    val hasOverflow = tags.size > safeLimit
    val visibleTags = if (expanded || !hasOverflow) tags else tags.take(safeLimit)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
    ) {
        if (title.isNotBlank()) {
            RavenSectionHeader(
                title = title,
                modifier = if (horizontalPadding != RavenSpacing.ScreenHorizontal) {
                    Modifier.padding(horizontal = horizontalPadding - RavenSpacing.ScreenHorizontal)
                } else {
                    Modifier
                },
            )
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding)
                .animateContentSize(
                    animationSpec = if (motionReduced) snap() else RavenMotion.interactiveSpringSpec(),
                ),
            horizontalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Inline),
        ) {
            visibleTags.forEach { tag ->
                androidx.compose.runtime.key(key?.invoke(tag) ?: tag) {
                    tagContent(tag)
                }
            }
            if (hasOverflow) {
                RavenCompactActionPill(
                    text = if (expanded) "收起标签" else "+${tags.size - safeLimit} 更多",
                    onClick = { expanded = !expanded },
                    modifier = Modifier.testTag("raven_tags_toggle"),
                )
            }
        }
    }
}
