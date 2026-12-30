package com.raven.app.feature.browse

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.FeedSort

internal fun resolveSearchServerSort(nativeSorts: List<FeedSort>, requested: FeedSort): FeedSort =
    checkNotNull(RustParsers.request(878, {
        text("SERVER_SORT")
        text(requested.name)
        strings(nativeSorts.map(FeedSort::name))
    }) { FeedSort.valueOf(text()) }) { "Rust search server sort (op 878) unavailable" }
