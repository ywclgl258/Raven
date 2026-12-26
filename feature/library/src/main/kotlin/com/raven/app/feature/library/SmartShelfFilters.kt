package com.raven.app.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.tabular
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import kotlinx.coroutines.flow.flowOf
import org.koin.compose.koinInject
import org.koin.core.context.GlobalContext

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
        style = MaterialTheme.typography.bodyMedium.tabular(),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CombinedSmartShelfFilters(
    filter: SmartShelfFilterSpec,
    sites: List<SiteFilterOption>,
    onChange: (SmartShelfFilterSpec) -> Unit,
    shelfKey: String? = null,
    suggestedTags: List<SmartShelfTagChipOption>? = null,
) {
    val colors = LocalRavenColors.current
    val tagRepo = remember { GlobalContext.getOrNull()?.getOrNull<MediaTagCacheRepository>() }
    val tagDictionary = remember { GlobalContext.getOrNull()?.getOrNull<TagDictionary>() ?: TagDictionary.default }
    val frequentTags = suggestedTags ?: run {
        val tagsFlow = remember(tagRepo) { tagRepo?.observeAllTags() ?: flowOf(emptyMap()) }
        val cachedTags by tagsFlow.collectAsStateWithLifecycle(initialValue = emptyMap())
        remember(cachedTags, tagDictionary) { deriveFrequentSmartShelfTags(cachedTags, tagDictionary) }
    }

    var includeText by rememberSaveable(shelfKey) { mutableStateOf(filter.includeTags.joinToString(", ")) }
    var excludeText by rememberSaveable(shelfKey) { mutableStateOf(filter.excludeTags.joinToString(", ")) }
    var daysText by rememberSaveable(shelfKey) {
        mutableStateOf(filter.updatedWithinDays.takeIf { it > 0 }?.toString().orEmpty())
    }
    var lastEmittedInclude by remember(shelfKey) { mutableStateOf(filter.includeTags) }
    var lastEmittedExclude by remember(shelfKey) { mutableStateOf(filter.excludeTags) }
    LaunchedEffect(filter.includeTags) {
        if (filter.includeTags != lastEmittedInclude) {
            lastEmittedInclude = filter.includeTags
            includeText = filter.includeTags.joinToString(", ")
        }
    }
    LaunchedEffect(filter.excludeTags) {
        if (filter.excludeTags != lastEmittedExclude) {
            lastEmittedExclude = filter.excludeTags
            excludeText = filter.excludeTags.joinToString(", ")
        }
    }

    RavenGroupedSection(title = "标签与时间") {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FrequentTagFilters(
                filter = filter,
                onChange = { next ->
                    if (next.includeTags != filter.includeTags) {
                        lastEmittedInclude = next.includeTags
                        includeText = next.includeTags.joinToString(", ")
                    }
                    if (next.excludeTags != filter.excludeTags) {
                        lastEmittedExclude = next.excludeTags
                        excludeText = next.excludeTags.joinToString(", ")
                    }
                    onChange(next)
                },
                frequentTags = frequentTags,
            )
            LibraryTextInputField(
                value = includeText,
                onValueChange = {
                    includeText = it
                    val parsed = parseTagList(it)
                    if (parsed != filter.includeTags) {
                        lastEmittedInclude = parsed
                        onChange(filter.copy(includeTags = parsed))
                    }
                },
                label = "包含全部标签",
                placeholder = "多个标签用逗号分隔，也可点选上方高频标签",
            )
            LibraryTextInputField(
                value = excludeText,
                onValueChange = {
                    excludeText = it
                    val parsed = parseTagList(it)
                    if (parsed != filter.excludeTags) {
                        lastEmittedExclude = parsed
                        onChange(filter.copy(excludeTags = parsed))
                    }
                },
                label = "排除任意标签",
                placeholder = "多个标签用逗号分隔，也可连点两下上方标签",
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
    ShelfSiteAndKindFilters(filter, sites, onChange)
    ShelfCompletionFilters(filter, onChange)
}
