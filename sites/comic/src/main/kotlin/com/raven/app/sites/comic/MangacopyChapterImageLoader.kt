package com.raven.app.sites.comic

import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.LruCache
import kotlinx.coroutines.CancellationException
import com.raven.app.core.sitespi.safeObject

/**
 * Three-tier chapter image loading chain:
 * 1) CopyManga signed API `/chapter2/{uuid}` (reordered by `words`) -> `/chapter/{uuid}`
 * 2) HotManga same-origin cluster `/chapter/{uuid}` (210 mitigation)
 * 3) Desktop web `/comic/{pathWord}/chapter/{uuid}` AES-CBC fallback
 */
internal class MangacopyChapterImageLoader(
    private val copyApp: CopyAppApiStrategy,
    private val hotFallback: CopyHotFallbackStrategy,
    private val desktopHtml: CopyDesktopHtmlStrategy,
    clockMs: () -> Long,
) {
    private val chapterImageCache = LruCache<String, List<String>>(
        maxEntries = 128,
        ttlMs = CHAPTER_CACHE_TTL_MS,
        clockMs = clockMs,
    )

    suspend fun load(
        pathWord: String,
        uuid: String,
        forceReload: Boolean,
    ): List<String> {
        if (uuid.isBlank()) return emptyList()
        val cacheKey = "$pathWord:$uuid"
        if (!forceReload) {
            chapterImageCache.get(cacheKey)?.let { return it }
        }

        // Tier 1: CopyManga App signed API (/chapter2/ then /chapter/)
        var lastError: Throwable? = null
        for (suffix in listOf("chapter2", "chapter")) {
            val apiResult = try {
                val results = copyApp.request(
                    path = "comic/$pathWord/$suffix/$uuid",
                    query = listOf("platform" to "3"),
                    allowDynamicRefresh = false,
                )
                val chapterObj = results.safeObject("chapter") ?: results
                CopyHotApiSupport.orderChapterImages(chapterObj)
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                lastError = error
                emptyList()
            }
            if (apiResult.isNotEmpty()) {
                chapterImageCache.put(cacheKey, apiResult)
                return apiResult
            }
        }

        // Tier 2: HotManga cluster fallback
        val hotResult = try {
            val results = hotFallback.request(
                path = "comic/$pathWord/chapter/$uuid",
                query = listOf("platform" to "3"),
            )
            val chapterObj = results.safeObject("chapter") ?: results
            CopyHotApiSupport.orderChapterImages(chapterObj)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (lastError == null) lastError = error
            emptyList()
        }
        if (hotResult.isNotEmpty()) {
            chapterImageCache.put(cacheKey, hotResult)
            return hotResult
        }

        // Tier 3: Desktop HTML AES-CBC fallback
        val htmlImages = try {
            desktopHtml.loadChapterImages(pathWord, uuid)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            throw (error as? SiteException ?: (lastError ?: error))
        }
        if (htmlImages.isNotEmpty()) {
            chapterImageCache.put(cacheKey, htmlImages)
        }
        return htmlImages
    }

    private companion object {
        private const val CHAPTER_CACHE_TTL_MS = 30 * 60 * 1_000L
    }
}
