package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.ShelfRepository
import com.raven.app.core.designsystem.component.RavenFilterChip
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenGroupedSwitchRow
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.TagRef
import java.util.Locale
import kotlinx.coroutines.flow.flowOf
import org.koin.compose.koinInject
import org.koin.core.context.GlobalContext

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

internal fun deriveFrequentSmartShelfTags(
    cachedTags: Map<String, List<TagRef>>,
    tagDictionary: TagDictionary = TagDictionary.default,
    limit: Int = 20,
): List<SmartShelfTagChipOption> {
    if (cachedTags.isEmpty()) return emptyList()
    val counts = LinkedHashMap<String, Int>()
    val labels = LinkedHashMap<String, String>()
    for (refs in cachedTags.values) {
        val seenInMedia = HashSet<String>(refs.size)
        for (ref in refs) {
            val (embeddedNs, rawBare) = TagDictionary.splitNamespace(ref.slug)
            val bare = TagDictionary.normalizeBareSlug(rawBare)
            if (bare.isEmpty() || !seenInMedia.add(bare)) continue
            val ns = ref.namespace.trim().ifEmpty { embeddedNs }.lowercase(Locale.ROOT)
            counts[bare] = (counts[bare] ?: 0) + 1
            labels.putIfAbsent(
                bare,
                tagDictionary.displayLabel(
                    rawSlug = ref.slug,
                    fallbackLabel = ref.label.ifBlank { rawBare },
                    namespace = ns,
                ),
            )
        }
    }
    return counts.entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { labels[it.key].orEmpty() })
        .take(limit)
        .map { (slug, count) ->
            SmartShelfTagChipOption(
                slug = slug,
                label = labels[slug].orEmpty().ifBlank { slug },
                count = count,
            )
        }
}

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
    suggestedTags: List<SmartShelfTagChipOption>? = null,
) {
    val colors = LocalRavenColors.current
    val tagRepo = remember { GlobalContext.getOrNull()?.getOrNull<MediaTagCacheRepository>() }
    val tagDictionary = remember { GlobalContext.getOrNull()?.getOrNull<TagDictionary>() ?: TagDictionary.default }
    val cachedTags by (tagRepo?.observeAllTags() ?: flowOf(emptyMap()))
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    val frequentTags = remember(suggestedTags, cachedTags, tagDictionary) {
        suggestedTags ?: deriveFrequentSmartShelfTags(cachedTags, tagDictionary)
    }

    var includeText by rememberSaveable(shelfKey) { mutableStateOf(filter.includeTags.joinToString(", ")) }
    var excludeText by rememberSaveable(shelfKey) { mutableStateOf(filter.excludeTags.joinToString(", ")) }
    var daysText by rememberSaveable(shelfKey) {
        mutableStateOf(filter.updatedWithinDays.takeIf { it > 0 }?.toString().orEmpty())
    }
    LaunchedEffect(filter.includeTags) {
        if (parseTagList(includeText) != filter.includeTags) {
            includeText = filter.includeTags.joinToString(", ")
        }
    }
    LaunchedEffect(filter.excludeTags) {
        if (parseTagList(excludeText) != filter.excludeTags) {
            excludeText = filter.excludeTags.joinToString(", ")
        }
    }

    RavenGroupedSection(title = "标签与时间") {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            LibraryTextInputField(
                value = includeText,
                onValueChange = {
                    includeText = it
                    onChange(filter.copy(includeTags = parseTagList(it)))
                },
                label = "包含全部标签",
                placeholder = "多个标签用逗号分隔，也可点选上方高频标签",
            )
            LibraryTextInputField(
                value = excludeText,
                onValueChange = {
                    excludeText = it
                    onChange(filter.copy(excludeTags = parseTagList(it)))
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

@Composable
private fun SmartShelfTriStateTagPill(
    label: String,
    state: SmartShelfTagTriState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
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
        SmartShelfTagTriState.EXCLUDE -> colors.error
    }
    val prefix = when (state) {
        SmartShelfTagTriState.IGNORE -> ""
        SmartShelfTagTriState.INCLUDE -> "✓ "
        SmartShelfTagTriState.EXCLUDE -> "✕ "
    }
    Row(
        modifier = modifier
            .heightIn(min = 36.dp)
            .clip(RavenShapes.PillShape)
            .background(backgroundColor)
            .border(if (state == SmartShelfTagTriState.IGNORE) 0.5.dp else 1.dp, borderColor, RavenShapes.PillShape)
            .clickable(role = Role.Button, onClick = onClick)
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

private fun parseTagList(text: String): List<String> = text.split(',', '，')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()

private fun List<String>.toggled(value: String): List<String> = if (value in this) this - value else this + value
