package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import org.koin.compose.koinInject

internal val SmartShelfFilterSpecSaver = androidx.compose.runtime.saveable.listSaver<SmartShelfFilterSpec, Any>(
    save = { spec ->
        listOf(
            spec.includeTags.joinToString("\u001F"),
            spec.excludeTags.joinToString("\u001F"),
            spec.siteIds.joinToString("\u001F"),
            spec.mediaKinds.joinToString("\u001F"),
            spec.offlineOnly,
            spec.completedState,
            spec.updatedWithinDays,
        )
    },
    restore = { saved ->
        fun decodeList(index: Int): List<String> =
            (saved.getOrNull(index) as? String)?.split('\u001F')?.filter { it.isNotEmpty() }.orEmpty()
        SmartShelfFilterSpec(
            includeTags = decodeList(0),
            excludeTags = decodeList(1),
            siteIds = decodeList(2),
            mediaKinds = decodeList(3),
            offlineOnly = saved.getOrNull(4) as? Boolean ?: false,
            completedState = saved.getOrNull(5) as? String ?: "ANY",
            updatedWithinDays = saved.getOrNull(6) as? Int ?: 0,
        )
    },
)

@Composable
internal fun SmartShelfPreview(
    draft: SmartShelf,
    observeCount: ((SmartShelf) -> kotlinx.coroutines.flow.Flow<Int>)? = null,
) {
    val filters = draft.copy(name = "", isPinned = false, createdAt = 0)
    val countFlow = if (observeCount != null) {
        remember(filters, observeCount) { observeCount(filters) }
    } else {
        val repository = koinInject<ShelfRepository>()
        remember(filters, repository) { repository.observeSmartShelfMatchCount(filters) }
    }
    val count by countFlow.collectAsStateWithLifecycle(initialValue = -1)
    Text(
        text = if (count >= 0) "当前匹配 $count 项" else "正在计算匹配数量…",
        color = LocalRavenColors.current.inkSecondary,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CombinedSmartShelfFilters(
    filter: SmartShelfFilterSpec,
    sites: List<SiteFilterOption>,
    onChange: (SmartShelfFilterSpec) -> Unit,
    shelfKey: String? = null,
) {
    var includeText by rememberSaveable(shelfKey) { mutableStateOf(filter.includeTags.joinToString(", ")) }
    var excludeText by rememberSaveable(shelfKey) { mutableStateOf(filter.excludeTags.joinToString(", ")) }
    var daysText by rememberSaveable(shelfKey) {
        mutableStateOf(filter.updatedWithinDays.takeIf { it > 0 }?.toString().orEmpty())
    }
    RavenGroupedSection(title = "标签与时间") {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryTextInputField(
                value = includeText,
                onValueChange = {
                    includeText = it
                    onChange(filter.copy(includeTags = parseTagList(it)))
                },
                label = "包含全部标签",
                placeholder = "多个标签用逗号分隔",
            )
            LibraryTextInputField(
                value = excludeText,
                onValueChange = {
                    excludeText = it
                    onChange(filter.copy(excludeTags = parseTagList(it)))
                },
                label = "排除任意标签",
                placeholder = "多个标签用逗号分隔",
            )
            LibraryTextInputField(
                value = daysText,
                onValueChange = {
                    daysText = it.filter(Char::isDigit).take(4)
                    onChange(filter.copy(updatedWithinDays = daysText.toIntOrNull() ?: 0))
                },
                label = "最近更新天数",
                placeholder = "留空不限",
            )
        }
    }
    RavenGroupedSection(title = "站点与内容类型") {
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sites.forEach { site ->
                val id = site.siteId.value
                RavenFilterChip(
                    label = site.label,
                    selected = id in filter.siteIds,
                    onClick = { onChange(filter.copy(siteIds = filter.siteIds.toggled(id))) },
                )
            }
        }
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryMediaFilter.entries.forEach { option ->
                val kind = option.mediaKind ?: return@forEach
                RavenFilterChip(
                    label = option.label,
                    selected = kind.name in filter.mediaKinds,
                    onClick = { onChange(filter.copy(mediaKinds = filter.mediaKinds.toggled(kind.name))) },
                )
            }
        }
    }
    RavenGroupedSection(title = "离线与完成状态") {
        RavenGroupedSwitchRow(
            title = "仅显示离线作品",
            checked = filter.offlineOnly,
            onCheckedChange = { onChange(filter.copy(offlineOnly = it)) },
        )
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("ANY" to "不限", "UNFINISHED" to "未完成", "COMPLETED" to "已完成").forEach { (value, label) ->
                RavenFilterChip(
                    label = label,
                    selected = filter.completedState.ifBlank { "ANY" } == value,
                    onClick = { onChange(filter.copy(completedState = value)) },
                )
            }
        }
    }
}

private fun parseTagList(text: String): List<String> = text.split(',', '，')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()

private fun List<String>.toggled(value: String): List<String> = if (value in this) this - value else this + value
