package com.raven.app.core.common

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.AuthorRef
import com.raven.app.core.model.TagRef
import java.util.Locale
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Persists a work's tags and authors inside extensible `extra` maps so library pages keep the
 * metadata even after the bounded media-tag cache evicts old entries.
 */
object WorkTagSnapshot {
    const val EXTRA_TAGS: String = "tags_json"
    const val EXTRA_AUTHORS: String = "authors_json"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val tagListSerializer = ListSerializer(TagRef.serializer())

    /** Serializes normalized tag references (slug/label/namespace only) for durable storage. */
    fun encode(tags: List<TagRef>): String {
        val normalized = tags.mapNotNull { tag ->
            val slug = tag.slug.trim()
            val label = tag.label.trim().ifBlank { slug }
            val namespace = tag.namespace.trim()
            if (slug.isEmpty() && label.isEmpty()) null else TagRef(slug = slug, label = label, namespace = namespace)
        }.distinctBy(::identityKey)
        return if (normalized.isEmpty()) "" else json.encodeToString(tagListSerializer, normalized)
    }

    fun decode(raw: String?): List<TagRef> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString(tagListSerializer, raw)
        } catch (error: IllegalArgumentException) {
            RavenLog.w("WorkTagSnapshot", "Unable to decode persisted work tag snapshot", error)
            emptyList()
        }
    }

    fun tagsFromExtra(extra: Map<String, String>): List<TagRef> = decode(extra[EXTRA_TAGS])

    fun authorsFromExtra(extra: Map<String, String>): List<TagRef> = decode(extra[EXTRA_AUTHORS])

    /** Deduplicates by original namespace + slug, preserving distinct namespaces for persistence. */
    fun distinctByIdentity(tags: List<TagRef>): List<TagRef> = tags.distinctBy(::identityKey)

    /** Returns a copy of [extra] with fresh tag/author snapshots; empty inputs keep prior keys. */
    fun merge(
        extra: Map<String, String> = emptyMap(),
        tags: List<TagRef> = emptyList(),
        authors: List<TagRef> = emptyList(),
    ): Map<String, String> = buildMap {
        putAll(extra)
        encode(tags).takeIf(String::isNotEmpty)?.let { put(EXTRA_TAGS, it) }
        encode(authors).takeIf(String::isNotEmpty)?.let { put(EXTRA_AUTHORS, it) }
    }

    /** Converts site/detail author references into `author` namespace tags for snapshots. */
    fun authorTags(authors: List<AuthorRef>, fallback: AuthorRef? = null): List<TagRef> =
        (authors + listOfNotNull(fallback)).mapNotNull { author ->
            val label = author.name.trim().ifBlank { author.id.trim() }
            if (label.isEmpty()) return@mapNotNull null
            val slug = author.id.trim().ifBlank { label }.lowercase(Locale.ROOT)
            TagRef(slug = slug, label = label, namespace = "author")
        }.distinctBy(::identityKey)

    private fun identityKey(tag: TagRef): String =
        "${tag.namespace.trim().lowercase(Locale.ROOT)}:${tag.slug.trim().lowercase(Locale.ROOT)}"
}
