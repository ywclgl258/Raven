package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenTabularMediumTextStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadsTagHeader(
    availableTagCount: Int,
    selectedTagKeys: Set<String>,
    matchAll: Boolean,
    onToggleMatchAll: () -> Unit,
    onClearTags: () -> Unit,
    horizontalPadding: Dp,
) {
    val colors = LocalRavenColors.current
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "标签快筛",
                style = MaterialTheme.typography.labelLarge,
                color = colors.inkPrimary,
                modifier = Modifier.semantics { heading() },
            )
            if (availableTagCount > 0) {
                Text(
                    text = " · $availableTagCount",
                    style = RavenTabularMediumTextStyle,
                    color = colors.inkTertiary,
                )
            }
        }
        if (selectedTagKeys.size > 1) {
            RavenTextButton(
                text = if (matchAll) "同时包含全部" else "包含任一标签",
                onClick = onToggleMatchAll,
                size = RavenButtonSize.Small,
                maxLines = 2,
            )
        }
        if (selectedTagKeys.isNotEmpty()) {
            RavenTextButton(
                text = "清除 ${selectedTagKeys.size}",
                onClick = onClearTags,
                modifier = Modifier.testTag("downloads_clear_tags"),
                size = RavenButtonSize.Small,
                tone = RavenTextButtonTone.Neutral,
                maxLines = 2,
            )
        }
    }
}

@Composable
internal fun DownloadsTagChoices(
    visibleTags: List<DownloadTagOption>,
    namespaces: List<DownloadTagNamespace>,
    selectedNamespace: String?,
    selectedTagKeys: Set<String>,
    onToggleTag: (String) -> Unit,
    onSelectNamespace: (String?) -> Unit,
    horizontalPadding: Dp,
) {
    val colors = LocalRavenColors.current
    if (namespaces.size > 1) {
        val options: List<DownloadTagNamespace?> = listOf(null) + namespaces
        RavenFilterChipRow(
            items = options,
            selectedItem = namespaces.firstOrNull { it.key == selectedNamespace },
            labelProvider = { option -> option?.let { "${it.label} ${it.tagCount}" } ?: "全部标签" },
            onItemSelected = { onSelectNamespace(it?.key) },
            keyProvider = { it?.key ?: "__all_namespaces__" },
            contentPadding = PaddingValues(horizontal = horizontalPadding),
        )
    }

    if (visibleTags.isEmpty()) {
        Text(
            text = "当前类别或关键词下没有匹配标签，下载标题搜索仍然有效。",
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkTertiary,
            modifier = Modifier.padding(horizontal = horizontalPadding),
        )
    } else {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(visibleTags, key = DownloadTagOption::key) { tag ->
                RavenFilterChip(
                    label = "${tag.label} ${tag.count}",
                    selected = tag.key in selectedTagKeys,
                    onClick = { onToggleTag(tag.key) },
                    modifier = Modifier.testTag("download_tag_${tag.key}"),
                )
            }
        }
    }
}

@Composable
internal fun DownloadsTagPanel(
    availableTagCount: Int,
    visibleTags: List<DownloadTagOption>,
    namespaces: List<DownloadTagNamespace>,
    selectedNamespace: String?,
    selectedTagKeys: Set<String>,
    selectedTags: List<DownloadTagOption>,
    matchAll: Boolean,
    onToggleTag: (String) -> Unit,
    onSelectNamespace: (String?) -> Unit,
    onToggleMatchAll: () -> Unit,
    onClearTags: () -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val colors = LocalRavenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("downloads_tag_panel"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DownloadsTagHeader(
            availableTagCount, selectedTagKeys, matchAll, onToggleMatchAll, onClearTags,
            horizontalPadding,
        )

        if (availableTagCount == 0) {
            Text(
                text = "浏览作品详情后，已识别的标签会出现在这里，可直接搜索与分组。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = horizontalPadding),
            )
            return@Column
        }

        if (selectedTags.isNotEmpty()) {
            Text(
                text = selectedTags.joinToString(" · ") { it.label },
                style = MaterialTheme.typography.bodySmall,
                color = colors.crimson,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = horizontalPadding),
            )
        }

        DownloadsTagChoices(
            visibleTags, namespaces, selectedNamespace, selectedTagKeys, onToggleTag,
            onSelectNamespace, horizontalPadding,
        )
    }
}
