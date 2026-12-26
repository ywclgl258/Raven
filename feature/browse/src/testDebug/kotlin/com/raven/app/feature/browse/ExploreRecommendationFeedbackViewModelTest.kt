package com.raven.app.feature.browse

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.DatabaseTransactionRunner
import com.raven.app.core.database.dao.FeedEventDao
import com.raven.app.core.database.dao.MediaLikeDao
import com.raven.app.core.database.dao.MediaTagCacheDao
import com.raven.app.core.database.dao.PlaybackPreferencesDao
import com.raven.app.core.database.dao.ReaderPreferencesDao
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.FeedEventEntity
import com.raven.app.core.database.entity.MediaLikeEntity
import com.raven.app.core.database.repository.FeedEventRepository
import com.raven.app.core.database.repository.LikeRepository
import com.raven.app.core.database.repository.MediaTagCacheRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FeedEventKind
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.SiteRegistry
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExploreRecommendationFeedbackViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val site = SiteId.R34V

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `exposure skip and block are recorded and blocks can be restored`() = runTest(dispatcher) {
        val feedDao = RecordingFeedEventDao()
        val viewModel = viewModel(feedDao)
        val item = work("work-1")

        viewModel.recordExposure(item)
        viewModel.recordSkipped(listOf(item))
        advanceUntilIdle()

        assertEquals(listOf(FeedEventKind.IMPRESSION, FeedEventKind.SKIP), feedDao.rows.map { it.eventType })

        viewModel.blockRecommendation(item)
        advanceUntilIdle()

        assertEquals(FeedEventKind.BLOCK, feedDao.rows.last().eventType)
        assertEquals(listOf("work-1"), feedDao.rows.filter { it.eventType == FeedEventKind.BLOCK }.map { it.mediaId })

        viewModel.restoreBlockedWorks()
        advanceUntilIdle()

        assertEquals(emptyList<String>(), feedDao.rows.filter { it.eventType == FeedEventKind.BLOCK }.map { it.mediaId })
    }

    @Test
    fun `an opened work is never reported as skipped`() = runTest(dispatcher) {
        val feedDao = RecordingFeedEventDao()
        val viewModel = viewModel(feedDao)
        val item = work("work-1")

        viewModel.recordExposure(item)
        viewModel.recordOpen(item)
        viewModel.recordSkipped(listOf(item))
        advanceUntilIdle()

        // The explicit skip is still recorded; the tracker must not add a second pass event.
        assertEquals(listOf(FeedEventKind.IMPRESSION, FeedEventKind.SKIP), feedDao.rows.map { it.eventType })
    }

    @Test
    fun `the blocked count reaches the presented state`() = runTest(dispatcher) {
        val feedDao = RecordingFeedEventDao()
        val viewModel = viewModel(feedDao)

        assertEquals(0, viewModel.awaitBlockedCount(0))

        viewModel.blockRecommendation(work("work-1"))
        assertEquals(1, viewModel.awaitBlockedCount(1))

        viewModel.blockRecommendation(work("work-2"))
        assertEquals(2, viewModel.awaitBlockedCount(2))

        viewModel.restoreBlockedWorks()
        assertEquals(0, viewModel.awaitBlockedCount(0))
    }

    /**
     * Waits for the projected blocked count.
     *
     * The count is awaited instead of read after a scheduler drain: advancing the virtual clock
     * far enough restarts the shared upstream and can swallow the intermediate value.
     */
    private suspend fun ExploreRecommendationsViewModel.awaitBlockedCount(count: Int): Int =
        withTimeout(5_000L) { uiState.first { it.blockedCount == count } }.blockedCount

    private fun viewModel(feedDao: RecordingFeedEventDao): ExploreRecommendationsViewModel {
        val transactionRunner = object : DatabaseTransactionRunner {
            override suspend fun <R> invoke(block: suspend () -> R): R = block()
        }
        val settings = SettingsDataStore(InMemoryPreferencesDataStore())
        val preferences = PreferencesRepository(
            settings,
            noOpDao(PlaybackPreferencesDao::class.java),
            noOpDao(ReaderPreferencesDao::class.java),
        )
        val likes = LikeRepository(emptyLikeDao(), transactionRunner)
        val tags = MediaTagCacheRepository(noOpDao(MediaTagCacheDao::class.java), transactionRunner)
        // The in-memory store keeps the adjustments flow emitting, so the composed state is
        // observable instead of staying on its initial value.
        val tastePreferences = ExploreTastePreferences(InMemoryPreferencesDataStore())
        val feedEvents = FeedEventRepository(
            dao = feedDao,
            transactionRunner = transactionRunner,
            isIncognito = { false },
            clock = { 1_000L },
            batchSize = 1,
        )
        return ExploreRecommendationsViewModel(
            likeRepository = likes,
            preferencesRepository = preferences,
            mediaTagCacheRepository = tags,
            feedEventRepository = feedEvents,
            siteRegistry = SiteRegistry(emptyList()),
            dispatchers = CustomAppDispatchers(dispatcher),
            tagDictionary = TagDictionary(emptyMap()),
            tastePreferences = tastePreferences,
            clockMs = { 1_000L },
        )
    }

    private fun work(id: String) = MediaItem(
        siteId = site,
        id = id,
        url = "",
        kind = MediaKind.VIDEO,
        title = id,
    )

    /** Records every written feed event so the test can assert the exact event stream. */
    private class RecordingFeedEventDao : FeedEventDao {
        val rows = mutableListOf<FeedEventEntity>()

        override suspend fun insertAll(events: List<FeedEventEntity>) {
            rows += events
        }

        override suspend fun count(): Int = rows.size

        override suspend fun keysOfTypeSince(eventType: String, since: Long): List<String> =
            rows.filter { it.eventType == eventType && it.occurredAt >= since }.map { it.mediaId }.distinct()

        override suspend fun keysOfType(eventType: String): List<String> =
            rows.filter { it.eventType == eventType }.map { it.mediaId }.distinct()

        override suspend fun deleteOlderThan(cutoff: Long, keepType: String): Int = 0

        override suspend fun deleteBeyondKeep(keep: Int, keepType: String): Int = 0

        override suspend fun deleteBlockedBeyondKeep(keep: Int, blockType: String): Int = 0

        override suspend fun deleteAllOfType(eventType: String): Int {
            val doomed = rows.filter { it.eventType == eventType }
            rows.removeAll(doomed.toSet())
            return doomed.size
        }

        override suspend fun deleteAll() {
            rows.clear()
        }
    }

    /** Likes are empty, but the flow must still emit so the UI state can be composed. */
    private fun emptyLikeDao(): MediaLikeDao = object : MediaLikeDao {
        private val rows = MutableStateFlow<List<MediaLikeEntity>>(emptyList())

        override fun observeAll(): Flow<List<MediaLikeEntity>> = rows

        override fun observeBySite(siteId: String): Flow<List<MediaLikeEntity>> = rows

        override fun observeExists(siteId: String, mediaId: String): Flow<Boolean> =
            MutableStateFlow(false)

        override suspend fun exists(siteId: String, mediaId: String): Boolean = false

        override suspend fun getAll(): List<MediaLikeEntity> = emptyList()

        override suspend fun upsert(entity: MediaLikeEntity) = Unit

        override suspend fun upsertAll(entities: List<MediaLikeEntity>) = Unit

        override suspend fun delete(siteId: String, mediaId: String) = Unit

        override suspend fun deleteBySite(siteId: String) = Unit

        override suspend fun deleteAll() = Unit
    }

    /** A DAO stub that answers reads without touching Room. */
    private fun <T : Any> noOpDao(type: Class<T>): T {
        val proxy = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
            when (method.returnType) {
                Flow::class.java -> emptyFlow<Any>()
                List::class.java -> emptyList<Any>()
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        }
        return checkNotNull(type.cast(proxy))
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(state.value).toPreferences()
            state.update { next }
            return next
        }
    }
}