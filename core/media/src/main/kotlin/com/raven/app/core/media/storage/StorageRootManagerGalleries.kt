package com.raven.app.core.media.storage

import com.raven.app.core.model.StorageLocation
import java.io.File

/** Tracks which galleries already live in the shared (public) Downloads folder. */
fun StorageRootManager.noteSharedGallery(relativeFolder: String) {
    if (relativeFolder.isBlank()) return
    synchronized(knownSharedComics) { knownSharedComics.add(relativeFolder) }
}

fun StorageRootManager.forgetSharedGallery(relativeFolder: String) {
    if (relativeFolder.isBlank()) return
    synchronized(knownSharedComics) { knownSharedComics.remove(relativeFolder) }
}

fun StorageRootManager.galleryRemovalLayouts(
    sourceRoot: String = "",
    knownRoot: String = "",
    relativeFolder: String = "",
): List<StorageLayout> {
    val hasSharedCopy = if (sourceRoot.isNotBlank()) isSharedSource(sourceRoot)
        else isSharedSource(knownRoot) || hasKnownSharedGallery(relativeFolder)
    check(!hasSharedCopy || isSharedPermissionGranted()) { "公共下载目录权限不可用，请重新授权后重试删除" }
    return if (sourceRoot.isBlank()) readableLayouts() else listOf(resolveSourceLayout(sourceRoot))
}

private fun StorageRootManager.hasKnownSharedGallery(relativeFolder: String): Boolean {
    if (relativeFolder.isBlank()) return false
    val tracked = synchronized(knownSharedComics) { relativeFolder in knownSharedComics }
    return tracked || (sharedRoot != null && File(layoutOf(StorageLocation.SHARED).comicsDir, relativeFolder).exists())
}

