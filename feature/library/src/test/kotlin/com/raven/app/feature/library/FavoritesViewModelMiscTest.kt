package com.raven.app.feature.library

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FavoritesViewModelMiscTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `private library visibility and site plugin lookup stay available`() = runTest {
        val harness = LibraryTestHarness(mainRule.dispatcher, tempFolder.newFolder("fav_misc"))
        val access = PrivateLibraryAccess(
            harness.settingsDataStore,
            InMemoryPrivateLibraryDao(listOf(PrivateLibraryIdentity(siteId = null, targetId = "shelf-1"))),
            backgroundScope,
        )
        val viewModel = FavoritesViewModel(
            favoriteRepository = harness.favoriteRepository,
            folderRepository = harness.favoriteFolderRepository,
            authorOverrideRepository = harness.mediaAuthorOverrideRepository,
            tagOverrideRepository = harness.mediaTagOverrideRepository,
            mediaTagCacheRepository = harness.mediaTagCacheRepository,
            preferencesRepository = harness.preferencesRepository,
            shelfRepository = harness.shelfRepository,
            siteRegistry = harness.siteRegistry,
            dispatchers = harness.dispatchers,
            privateLibrary = access,
        )
        advanceUntilIdle()

        assertEquals(access.snapshot(), viewModel.currentVisibility())
        val visibility = viewModel.visibility.first()
        assertFalse(visibility!!.allowsShelf("shelf-1"))
        assertTrue(visibility.allowsShelf("shelf-2"))

        assertEquals("Rule34Video", viewModel.pluginFor(SiteId.R34V)?.descriptor?.displayName)
        assertNull(viewModel.pluginFor(SiteId.of("unknown-site")))
    }
}
