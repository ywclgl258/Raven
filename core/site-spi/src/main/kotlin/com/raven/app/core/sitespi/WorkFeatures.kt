package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WorkLayout
import kotlinx.serialization.Serializable

data class WorkFeatures(
    val layout: WorkLayout = WorkLayout.Default,
    val comments: WorkCommentSource? = null,
    val chapterComments: WorkCommentSource? = null,
)

/** Sent only for an explicit work inspection. The original empty inspection still returns SiteDescriptor. */
@Serializable
data class WorkDeclaration(
    val siteId: SiteId,
    val layout: WorkLayout,
    val pagedComments: Boolean,
    val chapterComments: Boolean = false,
) {
    companion object {
        const val INSPECT = "work-v1"
        const val COMMENTS = "work-comments"
    }
}
