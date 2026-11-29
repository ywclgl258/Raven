package com.raven.app.feature.library

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.raven.app.core.media.reader.ExportFile
import com.raven.app.core.media.reader.ExportMode
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.model.GalleryDetail
import com.raven.app.core.model.GalleryPage
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.ResolvedLink
import com.raven.app.core.sitespi.SiteRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class ImageFavoritesAlbumMedia(
    private val context: Context,
    private val pages: GalleryPageRepository,
    private val exporter: GalleryExporter,
    private val sites: SiteRegistry,
) {
    suspend fun loadSlide(favorite: ImageFavorite): Bitmap = withFavoritePage(favorite) { detail, page ->
        pages.loadRenderedPage(detail, page, offlineOnly = favorite.siteId.isLocal).bitmap
    }

    suspend fun saveImage(favorite: ImageFavorite) {
        val prepared = exporter.prepare(
            title = favorite.mediaTitle.ifBlank { favorite.mediaId },
            pages = listOf(favorite.pageIndex.coerceAtLeast(1)),
            mode = ExportMode.SAVE_IMAGES,
            loadPageBytes = {
                withFavoritePage(favorite) { detail, page ->
                    pages.loadOriginalPage(detail, page, offlineOnly = favorite.siteId.isLocal).bytes
                }
            },
        )
        try {
            val image = prepared.files.single()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishScopedImage(image)
            } else {
                publishLegacyImage(image)
            }
        } finally {
            exporter.removeStagingFolder(prepared.folder)
        }
    }

    private suspend fun <T> withFavoritePage(
        favorite: ImageFavorite,
        load: suspend (GalleryDetail, Int) -> T,
    ): T {
        val page = favorite.pageIndex.coerceAtLeast(1)
        val siteId = favorite.siteId
        val resolved = sites.get(siteId)?.linkResolver?.resolve(favorite.pageUrl) as? ResolvedLink.Gallery
        val workUrl = if (siteId.isLocal) {
            LocalLibraryImporter.buildLocalUri(favorite.mediaId)
        } else {
            resolved?.canonicalUrl?.takeIf { resolved.id == favorite.mediaId }
                ?.substringBefore('#') ?: favorite.pageUrl
        }
        // Try the saved page link and downloaded page first. Some favorites only store a
        // work link, so resolve the full gallery if that link cannot identify this page.
        val reference = GalleryDetail(
            item = MediaItem(siteId, favorite.mediaId, workUrl, MediaKind.COMIC, favorite.mediaTitle),
            pageCount = page,
            pages = listOf(GalleryPage(index = page, pageUrl = favorite.pageUrl)),
        )
        try {
            return load(reference, page)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (limited: SiteException.RateLimited) {
            throw limited
        } catch (auth: SiteException.AuthRequired) {
            throw auth
        } catch (failure: Exception) {
            if (siteId.isLocal || workUrl.isBlank()) throw failure
        }
        val details = pages.loadDetail(siteId, favorite.mediaId, workUrl).detail
        check(details.item.siteId == siteId && details.item.id == favorite.mediaId)
        return load(details, page)
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun publishScopedImage(image: ExportFile) {
        val resolver = context.contentResolver
        val values = image.mediaValues().apply {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Raven")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = checkNotNull(resolver.insert(collection, values))
        var published = false
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { output ->
                GalleryExporter.copyFileChunked(image.file, output)
            }
            currentCoroutineContext().ensureActive()
            val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            check(resolver.update(uri, ready, null, null) == 1)
            published = true
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }

    @Suppress("DEPRECATION") // Public Pictures requires WRITE_EXTERNAL_STORAGE on API 24–28.
    private suspend fun publishLegacyImage(image: ExportFile) {
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Raven")
        check(folder.mkdirs() || folder.isDirectory)
        val pending = File.createTempFile(".raven-", ".tmp", folder)
        val ext = image.file.extension
        val fileName = if (ext.isBlank()) {
            "${image.file.nameWithoutExtension}-${UUID.randomUUID()}"
        } else {
            "${image.file.nameWithoutExtension}-${UUID.randomUUID()}.$ext"
        }
        val destination = File(folder, fileName)
        var published = false
        try {
            pending.outputStream().use { output -> GalleryExporter.copyFileChunked(image.file, output) }
            currentCoroutineContext().ensureActive()
            check(pending.renameTo(destination))
            val values = image.mediaValues(destination.name).apply {
                put(MediaStore.Images.Media.DATA, destination.absolutePath)
                put(MediaStore.Images.Media.SIZE, destination.length())
            }
            checkNotNull(context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            published = true
        } finally {
            pending.delete()
            if (!published) destination.delete()
        }
    }

    private fun ExportFile.mediaValues(name: String = file.name): ContentValues = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
    }
}
