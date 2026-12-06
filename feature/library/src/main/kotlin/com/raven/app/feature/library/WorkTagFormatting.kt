package com.raven.app.feature.library

import com.raven.app.core.model.TagRef

private const val CUSTOM_TAG_NAMESPACE = "custom"

/** Parses comma-separated user input into local custom work tags (namespace `custom`). */
internal fun parseCustomWorkTags(raw: String): List<TagRef> =
    raw.split(',', '，')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinctBy { it.lowercase() }
        .map { TagRef(slug = it.lowercase(), label = it, namespace = CUSTOM_TAG_NAMESPACE) }

/** Formats tags for the editable comma-separated field. */
internal fun formatWorkTags(tags: List<TagRef>): String =
    tags.joinToString("，") { it.label.ifBlank { it.slug } }
