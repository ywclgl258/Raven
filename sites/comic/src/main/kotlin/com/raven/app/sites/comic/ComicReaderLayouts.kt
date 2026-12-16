package com.raven.app.sites.comic

import com.raven.app.core.model.CommentAvatar
import com.raven.app.core.model.CommentStyle
import com.raven.app.core.model.DiscussionLayout
import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.WorkCommentSource
import com.raven.app.core.sitespi.WorkFeatures
import com.raven.app.core.sitespi.readOnlyDiscussion

private fun comicControls(first: ReaderSection, shortcut: ReaderSection) = WorkFeatures(
    WorkLayout(menu = ReaderMenuLayout(toolbar = listOf(
        first, ReaderSection.MODE, shortcut, ReaderSection.SPREAD, ReaderSection.SETTINGS,
    ))),
)

internal val comicBookFeatures = comicControls(ReaderSection.THUMBNAILS, ReaderSection.FILTER)
internal val comicSeriesFeatures = comicControls(ReaderSection.CATALOG, ReaderSection.LAYOUT)
internal val stripSeriesFeatures = comicControls(ReaderSection.CATALOG, ReaderSection.AUTO_PAGE)

internal fun galleryDiscussion(source: WorkCommentSource) = readOnlyDiscussion(
    source,
    WorkLayout(
        menu = ReaderMenuLayout(toolbar = listOf(
            ReaderSection.THUMBNAILS, ReaderSection.COMMENTS, ReaderSection.MODE,
            ReaderSection.SPREAD, ReaderSection.SETTINGS,
        )),
        discussion = DiscussionLayout(avatar = CommentAvatar.HIDDEN, style = CommentStyle.RELAXED),
    ),
)
