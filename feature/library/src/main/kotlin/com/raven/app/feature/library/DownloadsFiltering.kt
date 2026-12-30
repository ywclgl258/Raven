package com.raven.app.feature.library

import com.raven.app.core.common.NaturalSortComparator
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.sortedByNaturalName
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.DownloadKind
import com.raven.app.core.model.DownloadStatus
import com.raven.app.core.model.TagRef
import com.raven.app.core.sitespi.SiteRegistry
import java.util.Locale

/** Per-download tag index used by the tag filter and tag grouping modes. */
internal data class DownloadTagIndex(
    val options: List<DownloadTagOption>,
    val tagsByItemId: Map<String, List<DownloadTagOption>>,
)

internal fun buildTagIndex(
    downloads: List<DownloadItem>,
    cachedTags: Map<String, List<TagRef>>,
    tagDictionary: TagDictionary,
): DownloadTagIndex {
    val tagsByItemId = HashMap<String, List<DownloadTagOption>>(downloads.size)
    val metadata = LinkedHashMap<String, DownloadTagOption>()
    val counts = HashMap<String, Int>()
    for (item in downloads) {
        // Priority: user override (merged into cachedTags) > tag cache > download snapshot.
        val refs = cachedTags["${item.siteId.value}:${item.mediaId}"].orEmpty().ifEmpty { item.tags }
        val itemTags = refs.mapNotNull { ref ->
            val (embeddedNamespace, rawBare) = TagDictionary.splitNamespace(ref.slug)
            val namespace = ref.namespace.trim().ifEmpty { embeddedNamespace }.lowercase(Locale.ROOT)
            val bare = TagDictionary.normalizeBareSlug(rawBare)
            if (bare.isEmpty()) return@mapNotNull null
            val key = "$namespace:$bare"
            DownloadTagOption(
                key = key,
                slug = bare,
                label = tagDictionary.displayLabel(
                    rawSlug = ref.slug,
                    fallbackLabel = ref.label.ifBlank { rawBare },
                    namespace = namespace,
                ),
                namespace = namespace,
                count = 0,
            )
        }.distinctBy(DownloadTagOption::key)
        tagsByItemId[item.id] = itemTags
        itemTags.forEach { tag ->
            metadata.putIfAbsent(tag.key, tag)
            counts[tag.key] = (counts[tag.key] ?: 0) + 1
        }
    }
    val options = metadata.values.map { tag -> tag.copy(count = counts[tag.key] ?: 0) }
        .sortedWith(compareByDescending<DownloadTagOption> { it.count }.thenBy { it.label })
    return DownloadTagIndex(options = options, tagsByItemId = tagsByItemId)
}

internal fun buildDownloadSections(
    sortedItems: List<DownloadItem>,
    groupMode: DownloadGroupMode,
    selectedTagKeys: Set<String>,
    tagIndex: DownloadTagIndex,
    collapsedSectionKeys: Set<String>,
    siteRegistry: SiteRegistry,
): List<DownloadSection> {
    val sections = when (groupMode) {
        DownloadGroupMode.NONE -> listOf(
            DownloadSection(key = "NONE:all", title = "全部下载", items = sortedItems),
        )

        DownloadGroupMode.CUSTOM -> {
            val byGroup = sortedItems.groupBy { it.groupName.trim() }
            val named = byGroup.keys.filter(String::isNotEmpty).sortedByNaturalName { it }.map { name ->
                DownloadSection(
                    key = "CUSTOM:named:$name",
                    title = name,
                    subtitle = "自定义分组",
                    items = byGroup[name].orEmpty(),
                )
            }
            val ungrouped = byGroup[""].orEmpty()
            if (ungrouped.isEmpty()) {
                named
            } else {
                named + DownloadSection(
                    key = "CUSTOM:special:ungrouped",
                    title = "未分组",
                    subtitle = "尚未归入手动分组",
                    items = ungrouped,
                )
            }
        }

        DownloadGroupMode.TAG -> {
            val itemsByTag = LinkedHashMap<String, MutableList<DownloadItem>>()
            val untagged = mutableListOf<DownloadItem>()
            sortedItems.forEach { item ->
                val itemTags = tagIndex.tagsByItemId[item.id].orEmpty()
                val includedTags = if (selectedTagKeys.isEmpty()) {
                    itemTags
                } else {
                    itemTags.filter { it.key in selectedTagKeys }
                }
                if (includedTags.isEmpty()) {
                    untagged += item
                } else {
                    includedTags.forEach { tag -> itemsByTag.getOrPut(tag.key) { mutableListOf() } += item }
                }
            }
            val tagOrder = tagIndex.options.mapIndexed { index, tag -> tag.key to index }.toMap()
            val taggedSections = itemsByTag.entries.sortedBy { (key, _) ->
                tagOrder[key] ?: Int.MAX_VALUE
            }.map { (key, items) ->
                val tag = tagIndex.options.first { it.key == key }
                DownloadSection(
                    key = "TAG:named:$key",
                    title = tag.label,
                    subtitle = "${downloadTagNamespaceLabel(tag.namespace)} · 同一作品可出现在多个标签下",
                    items = items,
                )
            }
            if (untagged.isEmpty()) {
                taggedSections
            } else {
                taggedSections + DownloadSection(
                    key = "TAG:special:untagged",
                    title = "未标记",
                    subtitle = "这些下载项还没有可用的标签",
                    items = untagged,
                )
            }
        }

        DownloadGroupMode.SITE -> sortedItems.groupBy { it.siteId }.entries
            .sortedWith { left, right ->
                NaturalSortComparator.compare(
                    siteRegistry.displayNameFor(left.key),
                    siteRegistry.displayNameFor(right.key),
                )
            }
            .map { (siteId, items) ->
                DownloadSection(
                    key = "SITE:${siteId.value}",
                    title = siteRegistry.displayNameFor(siteId),
                    subtitle = "站点",
                    items = items,
                )
            }

        DownloadGroupMode.KIND -> DownloadKind.entries.mapNotNull { kind ->
            val items = sortedItems.filter { it.kind == kind }
            if (items.isEmpty()) {
                null
            } else {
                DownloadSection(
                    key = "KIND:${kind.name}",
                    title = kind.displayLabel(),
                    subtitle = "内容类型",
                    items = items,
                )
            }
        }
    }
    return sections.map { it.copy(isCollapsed = it.key in collapsedSectionKeys) }
}

internal fun sortDownloads(items: List<DownloadItem>, sort: DownloadSort): List<DownloadItem> {
    if (items.size < 2) return items.toList()
    // JVM and Rust natural-sort comparators diverge on surrogate pairs and non-ASCII Unicode digits
    // (ART's isDigit accepts full-width ０-９ etc.), so those titles stay on the Kotlin comparator.
    if (sort != DownloadSort.QUEUE && items.any { row ->
            row.title.any { it.isSurrogate() || (it > '9' && it.isDigit()) }
        }
    ) return kotlinDownloadOrder(items, sort)
    return checkNotNull(nativeDownloadOrder(items, sort)) { "Rust download sorting (op 706) unavailable" }
}

internal fun nativeDownloadOrder(items: List<DownloadItem>, sort: DownloadSort): List<DownloadItem>? {
    return RustParsers.request(706, {
        text(sort.name)
        int(items.size)
        items.forEach { item ->
            text(item.id)
            if (sort != DownloadSort.QUEUE) {
                text(item.title)
                text(item.title.lowercase())
            }
            long(item.createdAt)
            long(item.updatedAt)
            when (sort) {
                DownloadSort.PROGRESS -> {
                    flag(item.status == DownloadStatus.COMPLETED)
                    int(item.completedUnits)
                    int(item.totalUnits)
                    int(item.progressFraction.toRawBits())
                }
                DownloadSort.QUEUE -> int(item.priority)
                DownloadSort.SIZE -> long(item.totalBytes ?: item.downloadedBytes)
                else -> Unit
            }
        }
    }) {
        val order = indices(items.size)
        require(order.size == items.size)
        val seen = BooleanArray(items.size)
        order.map { index ->
            require(!seen[index])
            seen[index] = true
            items[index]
        }
    }
}

internal fun kotlinDownloadOrder(items: List<DownloadItem>, sort: DownloadSort): List<DownloadItem> {
    val byTitle = Comparator<DownloadItem> { left, right -> NaturalSortComparator.compare(left.title, right.title) }
    return when (sort) {
        DownloadSort.RECENT -> items.sortedWith(
            compareByDescending<DownloadItem> { it.updatedAt }.then(byTitle).thenBy { it.id },
        )
        DownloadSort.NEWEST -> items.sortedWith(
            compareByDescending<DownloadItem> { it.createdAt }.then(byTitle).thenBy { it.id },
        )
        DownloadSort.OLDEST -> items.sortedWith(
            compareBy<DownloadItem> { it.createdAt }.then(byTitle).thenBy { it.id },
        )
        DownloadSort.TITLE -> items.sortedWith(
            compareByDescending<DownloadItem> { it.updatedAt }.thenBy { it.id },
        ).sortedByNaturalName { it.title }
        DownloadSort.SIZE -> items.sortedWith(
            compareByDescending<DownloadItem> { downloadBytes(it) }.then(byTitle).thenBy { it.id },
        )
        DownloadSort.PROGRESS -> items.sortedWith(
            compareByDescending<DownloadItem> { downloadProgress(it) }.then(byTitle).thenBy { it.id },
        )
        DownloadSort.QUEUE -> items.sortedWith(
            compareByDescending<DownloadItem> { it.priority }
                .thenBy { it.createdAt }
                .thenBy { it.id },
        )
    }
}

internal fun downloadBytes(item: DownloadItem): Long = (item.totalBytes ?: item.downloadedBytes).coerceAtLeast(0L)

private fun downloadProgress(item: DownloadItem): Float = when {
    item.status == DownloadStatus.COMPLETED -> 1f
    item.totalUnits > 0 -> (item.completedUnits.toFloat() / item.totalUnits).coerceIn(0f, 1f)
    else -> item.progressFraction.coerceIn(0f, 1f)
}

private val downloadNamespaceLabels = mapOf(
    "artist" to "作者",
    "parody" to "原作",
    "series" to "原作",
    "character" to "角色",
    "group" to "社团",
    "language" to "语言",
    "category" to "分类",
    "female" to "女性标签",
    "male" to "男性标签",
    "mixed" to "混合标签",
    "reclass" to "重分类",
    "other" to "其他",
    "" to "通用",
)

internal fun downloadTagNamespaceLabel(namespace: String): String =
    downloadNamespaceLabels[namespace.trim().lowercase(Locale.ROOT)] ?: namespace
