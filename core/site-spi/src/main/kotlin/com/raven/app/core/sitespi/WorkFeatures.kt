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

    fun declaration(siteId: SiteId, legacy: Boolean): WorkDeclaration {
        val view = if (legacy) WorkLayout(layout.detail, layout.reader) else layout
        val actions = interactions.takeUnless { legacy }
        return WorkDeclaration(
            siteId, view, comments != null, chapterComments != null,
            actions?.work.orEmpty(), actions?.chapter.orEmpty(),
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
) {
    companion object {
        const val LEGACY_INSPECT = "work-v1"
        const val INSPECT = "work-v2"
        const val INTERACT = "work-interact"
        const val COMMENTS = "work-comments"
    }
}
