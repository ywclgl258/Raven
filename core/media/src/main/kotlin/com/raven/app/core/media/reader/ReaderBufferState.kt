package com.raven.app.core.media.reader

/** Immutable snapshot of the pages and load state owned by [ReaderBuffer]. */
data class ReaderBufferState<T : Any>(
    val anchorPage: Int = 0,
    val visiblePages: Set<Int> = emptySet(),
    val pages: Map<Int, T> = emptyMap(),
    val errors: Map<Int, String> = emptyMap(),
    val ratios: Map<Int, Float> = emptyMap(),
    val loadingPages: Set<Int> = emptySet(),
    val offscreenBytes: Long = 0L,
)
