package com.raven.app.feature.player

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.database.repository.TagDictionaryRepository
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.TagSubscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Subscriptions and custom translations available from a player tag chip. */
internal class PlayerTagActions(
    private val scope: () -> CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val clock: () -> Long,
    private val activeSiteId: () -> SiteId?,
    private val subscriptions: SubscriptionRepository?,
    private val tagDictionaryRepository: TagDictionaryRepository?,
    private val dictionary: TagDictionary,
    private val message: (String) -> Unit,
) {
    fun toggleSubscription(tag: TagRef) {
        val repository = subscriptions ?: return
        val siteId = activeSiteId() ?: return
        val slug = tag.slug.trim().ifBlank { tag.label.trim() }
        if (slug.isEmpty()) return
        val translated = dictionary.translate(tag.slug, tag.namespace)
            ?: dictionary.translate(tag.label, tag.namespace)
        val label = TagDisplayText.display(translated ?: tag.label.ifBlank { slug }, tag.namespace)
        scope().launch {
            val subscribed = repository.toggleSubscription(
                TagSubscription(
                    siteId = siteId,
                    slug = slug,
                    label = label,
                    url = tag.url,
                    scope = SearchScope.TAG,
                    createdAt = clock(),
                ),
            )
            message(if (subscribed) "已订阅标签「$label」" else "已取消订阅标签「$label」")
        }
    }

    fun toggleFavorite(tag: TagRef) = toggleSubscription(tag)

    fun saveCustomTranslation(tag: TagRef, chineseName: String) {
        val repository = tagDictionaryRepository ?: return
        val slug = tag.slug.trim().ifBlank { tag.label.trim() }
        val cleanZh = chineseName.trim()
        if (slug.isEmpty() || cleanZh.isEmpty()) {
            message("请输入有效的中文译名")
            return
        }
        scope().launch(dispatchers.io) {
            val saved = repository.upsertCustomTranslation(
                rawSlug = slug,
                chineseName = cleanZh,
                namespace = tag.namespace,
            )
            if (saved) {
                // upsertCustomTranslation already rehydrates the custom layer and bumps revision.
                message("已更新中文译名：$cleanZh")
            }
        }
    }
}
