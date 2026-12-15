package com.raven.app.feature.reader

import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.database.repository.SubscriptionRepository
import com.raven.app.core.model.ReadingProgress
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.raven.app.core.database.repository.recordSeriesChapterRead

internal class ReaderProgressWrite(
    val version: Long,
    val progress: ReadingProgress,
    val completedChapterId: String?,
)

/** Final saves can outlive the reader. The writer owns no viewport or ViewModel references. */
internal class ReaderProgressWriter(
    private val history: HistoryRepository,
    private val subscriptions: SubscriptionRepository?,
    private val preferences: PreferencesRepository,
) {
    private val lock = Mutex()
    private val saved = ConcurrentHashMap<String, ReaderProgressWrite>()

    fun lastSaved(mediaId: String): ReaderProgressWrite? = saved[mediaId]

    suspend fun save(snapshot: ReaderProgressWrite): Boolean = readerResult { write(snapshot) }
        .onFailure { RavenLog.w("ReaderProgress", "Unable to save reading progress (${it.javaClass.simpleName})") }
        .isSuccess

    suspend fun write(snapshot: ReaderProgressWrite) = lock.withLock {
        val progress = snapshot.progress
        val previous = saved[progress.mediaId]
        if (previous != null && previous.version >= snapshot.version) return@withLock
        if (preferences.currentSettings().isIncognitoForSite(progress.siteId) ||
            preferences.privacy.isIncognitoForSite(progress.siteId)
        ) return@withLock

        val seriesId = progress.seriesId
        // An existing bare work row may describe a different chapter from an earlier catalogue.
        if (previous == null && progress.kind.isSerialComic && progress.mediaId == seriesId &&
            history.getReadingProgress(progress.siteId, progress.mediaId) != null
        ) return@withLock
        val result = history.saveReadingProgress(progress)
        val chapterId = snapshot.completedChapterId
        if (result.completed && seriesId != null && chapterId != null) {
            subscriptions?.recordSeriesChapterRead(progress.siteId, seriesId, chapterId)
        }
        saved[progress.mediaId] = snapshot
    }
}
