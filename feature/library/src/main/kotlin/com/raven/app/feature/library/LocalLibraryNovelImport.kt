package com.raven.app.feature.library

import android.net.Uri

/** EPUB/TXT import entry point, split out to keep [LocalLibraryViewModel] within its line budget. */
internal fun LocalLibraryViewModel.importNovel(uri: Uri) = imports.importNovel(uri)
