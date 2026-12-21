package com.raven.app.core.database.repository

import com.raven.app.core.common.ChineseScriptNormalizer
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.model.TagRef

internal data class TagUpdate(val existing: List<TagRef>, val incoming: Collection<TagRef>)

private fun RustParsers.Packet.slug(value: String) {
    text(value)
    val converted = ChineseScriptNormalizer.toSimplified(value)
    text(if (converted === value) "" else converted)
}

internal fun List<TagUpdate>.nativeTagUpdates(): List<String?>? = RustParsers.request(74, {
    int(size)
    for (row in this@nativeTagUpdates) {
        int(row.existing.size)
        int(row.existing.size + row.incoming.size)
        for (tag in row.existing.asSequence() + row.incoming) {
            slug(tag.slug)
            slug(tag.label)
            text(tag.namespace)
            text(tag.url)
            flag(tag.count != null)
            tag.count?.let { int(it) }
        }
    }
}) {
    require(int() == size)
    List(size) { text().takeIf(String::isNotEmpty) }
}

internal fun List<TagUpdate>.encodedTagUpdates(): List<String?> = nativeTagUpdates() ?: map { row ->
    val incoming = deduplicate(row.incoming)
    if (incoming.isEmpty()) null
    else RavenTypeConverters.encodeTagRefList(if (row.existing.isEmpty()) incoming else deduplicate(row.existing + incoming))
}

private fun deduplicate(tags: Collection<TagRef>): List<TagRef> {
    val seen = LinkedHashMap<String, TagRef>(tags.size)
    for (tag in tags) {
        val bare = TagDictionary.normalizeBareSlug(TagDictionary.splitNamespace(tag.slug).second)
        val key = bare.ifEmpty { TagDictionary.normalizeBareSlug(TagDictionary.splitNamespace(tag.label).second) }
        if (key.isNotEmpty()) seen.putIfAbsent("${tag.namespace.trim().lowercase()}:$key", tag)
    }
    return seen.values.toList()
}

internal fun List<String>.nativeTagRows(): List<List<TagRef>>? = RustParsers.request(75, {
    strings(this@nativeTagRows)
}) {
    require(int() == size)
    List(size) { row ->
        val count = int()
        require(count >= -1)
        if (count == -1) RavenTypeConverters.decodeTagRefList(this@nativeTagRows[row])
        else buildList {
            repeat(count) {
                add(TagRef(text(), text(), text(), text(), if (flag()) int() else null))
            }
        }
    }
}

internal fun List<String>.decodedTagRows(): List<List<TagRef>> =
    nativeTagRows() ?: map(RavenTypeConverters::decodeTagRefList)
