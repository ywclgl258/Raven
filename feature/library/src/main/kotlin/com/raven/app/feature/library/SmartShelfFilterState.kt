package com.raven.app.feature.library

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.model.SmartShelfFilterSpec
import com.raven.app.core.model.TagRef
import java.util.Locale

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

internal fun parseTagList(text: String): List<String> = text.split(',', '，')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinct()

internal fun List<String>.toggled(value: String): List<String> = if (value in this) this - value else this + value
