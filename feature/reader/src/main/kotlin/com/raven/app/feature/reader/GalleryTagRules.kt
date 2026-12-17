package com.raven.app.feature.reader

import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.TagRef

internal fun GalleryDetail.allWorkTags(): List<TagRef> = tags + characters + categories + item.tags

/** Canonical subscription key; some plugins expose only a readable label without a slug. */
internal fun tagSubscriptionSlug(tag: TagRef): String =
    tag.slug.trim().ifBlank { tag.label.trim() }

/** Display label honouring the user's Chinese tag-translation preference. */
internal fun tagDisplayLabel(tag: TagRef, translateTags: Boolean, dictionary: TagDictionary): String {
    val raw = tag.label.ifBlank { tag.slug }
    if (!translateTags) return TagDisplayText.display(raw, tag.namespace)
    val translated = dictionary.translate(tag.slug, tag.namespace)
        ?: dictionary.translate(raw, tag.namespace)
    return TagDisplayText.display(translated ?: raw, tag.namespace)
}

/** Favorites store tags/works under a coarse [FavoriteKind], not the raw [MediaKind]. */
internal fun favoriteKindOf(kind: MediaKind): FavoriteKind = when (kind) {
    MediaKind.PHOTO -> FavoriteKind.PHOTO
    MediaKind.VIDEO -> FavoriteKind.VIDEO
    MediaKind.AUDIO -> FavoriteKind.AUDIO
    MediaKind.NOVEL -> FavoriteKind.NOVEL
    MediaKind.COMIC, MediaKind.SERIAL_COMIC -> FavoriteKind.COMIC
}
