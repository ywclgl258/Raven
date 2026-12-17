package com.raven.app.feature.library

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.MediaAuthorOverrideRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.MediaTagOverrideRepository
import com.raven.app.core.model.DownloadItem
import com.raven.app.core.model.TagRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Single-work tag/author editor state shown from the download item action sheet. */
internal data class DownloadMetadataEditorState(
    val item: DownloadItem,
    val tags: String = "",
    val author: String = "",
    val isLoading: Boolean = false,
)

internal class DownloadsMetadataActions(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val tagCache: MediaTagCacheRepository,
    private val tagOverrides: MediaTagOverrideRepository,
    private val authorOverrides: MediaAuthorOverrideRepository,
    private val feedback: LibraryActionFeedback,
) {
    private val _state = MutableStateFlow<DownloadMetadataEditorState?>(null)
    val state: StateFlow<DownloadMetadataEditorState?> = _state.asStateFlow()

    fun open(item: DownloadItem) {
        _state.value = DownloadMetadataEditorState(item, isLoading = true)
        scope.launch(dispatchers.io) {
            val tags = tagOverrides.get(item.siteId, item.mediaId)
                .ifEmpty { tagCache.getTags(item.siteId, item.mediaId) }
                .ifEmpty { item.tags }
            val authors = authorOverrides.get(item.siteId, item.mediaId)
            // The sheet may have been dismissed while loading; only publish for the same target.
            if (_state.value?.item?.id != item.id) return@launch
            _state.value = DownloadMetadataEditorState(
                item = item,
                tags = formatWorkTags(tags),
                author = authors.joinToString(" / ") { it.label.ifBlank { it.slug } },
            )
        }
    }

    fun save(tagsCsv: String, authorLabel: String) {
        val item = _state.value?.item ?: return
        val tags = parseCustomWorkTags(tagsCsv)
        val author = authorLabel.trim()
        scope.launch(dispatchers.io) {
            runCatching {
                tagOverrides.set(item.siteId, item.mediaId, tags)
                if (author.isEmpty()) authorOverrides.clear(item.siteId, item.mediaId)
                else authorOverrides.set(
                    item.siteId, item.mediaId,
                    listOf(TagRef(slug = author.lowercase(), label = author, namespace = "author")),
                )
            }.onSuccess {
                _state.value = null
                feedback.show("已更新标签与作者")
            }.onFailure { feedback.show("更新失败：${it.message ?: "请重试"}") }
        }
    }

    fun dismiss() {
        _state.value = null
    }
}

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
