package com.raven.app.sites.gallery

import com.raven.app.core.model.ReaderMenuLayout
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.WorkLayout
import com.raven.app.core.sitespi.WorkFeatures

internal fun photoLayout(vararg shortcuts: ReaderSection) = WorkLayout(
    menu = ReaderMenuLayout(toolbar = listOf(
        ReaderSection.THUMBNAILS, *shortcuts, ReaderSection.MODE, ReaderSection.SETTINGS,
    )),
)

internal val slideshowFeatures = WorkFeatures(photoLayout(ReaderSection.AUTO_PAGE, ReaderSection.EXPORT))
internal val mixedAlbumFeatures = WorkFeatures(photoLayout(ReaderSection.AUTO_PAGE, ReaderSection.SPREAD))
internal val photoEditFeatures = WorkFeatures(photoLayout(ReaderSection.FILTER, ReaderSection.EXPORT))
