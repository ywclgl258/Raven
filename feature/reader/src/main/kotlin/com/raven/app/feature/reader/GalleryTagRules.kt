package com.raven.app.feature.reader

import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.common.TagDisplayText
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.TagRef

internal fun GalleryDetail.allWorkTags(): List<TagRef> = tags + characters + categories + item.tags

/** Canonical subscription key; some plugins expose only a readable label without a slug. */
internal fun tagSubscriptionSlug(tag: TagRef): String =
    checkNotNull(
        RustParsers.request(89, {
            text("TAG_SUBSCRIPTION_SLUG")
            text(tag.slug)
            text(tag.label)
        }) { text() },
    ) { "Rust tag subscription slug (op 89) unavailable" }

/** Display label honouring the user's Chinese tag-translation preference. */
internal fun tagDisplayLabel(tag: TagRef, translateTags: Boolean, dictionary: TagDictionary): String {
    val raw = tag.label.ifBlank { tag.slug }
    if (!translateTags) return TagDisplayText.display(raw, tag.namespace)
    val translated = dictionary.translate(tag.slug, tag.namespace)
        ?: dictionary.translate(raw, tag.namespace)
    return TagDisplayText.display(translated ?: raw, tag.namespace)
}

/** Favorites store tags/works under a coarse [FavoriteKind], not the raw [MediaKind]. */
internal fun favoriteKindOf(kind: MediaKind): FavoriteKind =
    FavoriteKind.valueOf(
        checkNotNull(
            RustParsers.request(89, {
                text("FAVORITE_KIND_OF")
                text(kind.name)
            }) { text() },
        ) { "Rust favorite kind mapping (op 89) unavailable" },
    )
