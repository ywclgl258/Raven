package com.raven.app.core.common

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteId
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** One format for backup validation, restore journals and stored site lists. */
object PortableSiteIds {
    val keys = setOf(
        "pinned_site_ids",
        "cross_search_site_ids",
        "cross_search_sites",
        "hidden_site_ids",
        "incognito_site_ids",
    )

    /** Null means malformed. An absent setting or a valid empty list yields an empty list. */
    fun decodeOrNull(raw: String?): List<SiteId>? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return emptyList()
        val values = if (text.startsWith('[')) {
            try {
                Json.decodeFromString<List<String>>(text)
            } catch (_: SerializationException) {
                // Decoder diagnostics can contain private data from the backup.
                RavenLog.w("PortableSiteIds", "Invalid JSON site list")
                return null
            }
        } else {
            // Older clients wrote CSV, sometimes with individually quoted fields.
            text.split(',').map { it.trim().removeSurrounding("\"") }
        }
        return values.mapNotNull { value ->
            val id = value.trim()
            if (id.isEmpty()) return@mapNotNull null
            if (id.any { it.isWhitespace() || it in "[]{}\",\\'" }) return null
            SiteId.of(id)
        }
    }

    fun requireValid(settings: Map<String, String>) {
        keys.forEach { key ->
            require(decodeOrNull(settings[key]) != null) { "备份中的站点列表格式无效，已暂停恢复以保护片库隐私" }
        }
    }
}
