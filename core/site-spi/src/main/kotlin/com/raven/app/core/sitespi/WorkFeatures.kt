package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import kotlinx.serialization.Serializable

data class WorkFeatures(
    val layout: WorkLayout = WorkLayout.Default,
    val comments: WorkCommentSource? = null,
    val chapterComments: WorkCommentSource? = null,
    val interactions: CommentInteractions? = null,
) {
    @Deprecated("Binary compatibility with 1.1.8 site DEX", level = DeprecationLevel.HIDDEN)
    constructor(layout: WorkLayout = WorkLayout.Default, comments: WorkCommentSource? = null) :
        this(layout, comments, null, null)

    @Deprecated("Binary compatibility with 1.1.9 site DEX", level = DeprecationLevel.HIDDEN)
    constructor(
        layout: WorkLayout = WorkLayout.Default,
        comments: WorkCommentSource? = null,
        chapterComments: WorkCommentSource? = null,
    ) : this(layout, comments, chapterComments, null)

    fun declaration(siteId: SiteId, legacy: Boolean, extended: Boolean = !legacy): WorkDeclaration {
        val view = if (legacy) WorkLayout(layout.detail, layout.reader) else layout
        val actions = interactions?.takeUnless {
            legacy || !extended && (it.options != CommentOptions() || it.replies != null)
        }
        return WorkDeclaration(
            siteId, view, comments != null, chapterComments != null,
            actions?.work.orEmpty(), actions?.chapter.orEmpty(),
            actions?.options ?: CommentOptions(), actions?.replies != null,
        )
    }
}

/** Sent only for an explicit work inspection. The original empty inspection still returns SiteDescriptor. */
@Serializable
data class WorkDeclaration(
    val siteId: SiteId,
    val layout: WorkLayout,
    val pagedComments: Boolean,
    val chapterComments: Boolean = false,
    val workActions: Set<CommentAction> = emptySet(),
    val chapterActions: Set<CommentAction> = emptySet(),
    val options: CommentOptions = CommentOptions(),
    val replies: Boolean = false,
) {
    companion object {
        const val LEGACY_INSPECT = "work-v1"
        const val INSPECT_V2 = "work-v2"
        const val INSPECT = "work-v3"
        const val INTERACT = "work-interact"
        const val COMMENTS = "work-comments"
    }
}
