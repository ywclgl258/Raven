package com.raven.app.feature.player

import com.raven.app.core.database.PrivateLibraryAccess
import com.raven.app.core.database.dao.PrivateLibraryDao
import com.raven.app.core.database.dao.PrivateLibraryIdentity
import com.raven.app.core.model.ExternalPlayerLink
import com.raven.app.core.model.MediaItem
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.TagRef
import com.raven.app.core.model.VideoDetail
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.VideoSource
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class WorkDetailCacheFastReloadTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun privateReopenCannotReadOrSeedThePublicCache() {
        val dir = tempFolder.newFolder()
        val item = sampleVideoItem(id = "switch-privacy")
        val detail = VideoDetail(
            item = item.copy(previewUrl = "https://preview.test/private-preview"),
            streams = sampleStreams("signed-stream"),
            externalPlayers = listOf(ExternalPlayerLink("external", "https://external.test/signed-external")),
        )
        val cache = WorkDetailCache(dir)
        cache.write(item.siteId, item.url, 0L, 0L, detail, incognito = false, allowDisk = true)
        val encoded = dir.listFiles().orEmpty().single().readText()
        assertFalse(listOf("signed-stream", "signed-external", "private-preview").any { it in encoded })
        assertNull(cache.read(item.siteId, item.url, 0L, 0L, incognito = true, allowDisk = false))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        cache.write(item.siteId, item.url, 0L, 0L, detail, incognito = true, allowDisk = false)
        assertNull(cache.read(item.siteId, item.url, 0L, 0L, incognito = false, allowDisk = true))
    }

    @Test
    fun failedAccountLookupDisablesDiskSnapshotsWithoutBlockingPlayback() = runTest(main.dispatcher) {
        val dir = tempFolder.newFolder()
        val harness = PlayerTestHarness(main.dispatcher)
        val item = sampleVideoItem(id = "unknown-session")
        val plugin = object : SitePlugin {
            override val descriptor = sampleVideoDescriptor(item.siteId)
            override val authProvider = object : AuthProvider {
                override val mode = AuthMode.FormCredentials
                override suspend fun currentAuthState(): AuthState = throw IOException("offline")
            }
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String) = VideoDetail(item, streams = sampleStreams("live"))
            }
        }
        harness.createViewModel(
            SiteRegistry(listOf(plugin)), PlayerLaunchArgs(item.siteId, item.id, item.url), detailCache = WorkDetailCache(dir),
        )
        advanceUntilIdle()
        assertEquals(1, harness.playbackPort.onlineLoads.size)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `reopening video within stream fresh window starts playback without refetching detail`() = runTest(main.dispatcher) {
        val dir = tempFolder.newFolder()
        val harness = PlayerTestHarness(main.dispatcher)
        val cache = WorkDetailCache(directory = dir, clockMs = harness.clock)
        val item = sampleVideoItem(id = "vid-1")
        val streams = sampleStreams("token-v1")
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(item.siteId),
            detailHandler = {
                VideoDetail(
                    item = item,
                    description = "视频简介",
                    streams = streams,
                    tags = listOf(TagRef("3d", "3d")),
                )
            },
        )
        val registry = SiteRegistry(listOf(plugin))
        val args = PlayerLaunchArgs(item.siteId, item.id, item.url)

        val vm1 = harness.createViewModel(registry, args, detailCache = cache)
        advanceUntilIdle()
        assertEquals(1, plugin.detailRequests.size)
        assertEquals(1, harness.playbackPort.onlineLoads.size)
        assertEquals("视频简介", vm1.localState.value.ui.detail?.description)

        // Disk snapshot must never persist signed stream URLs.
        val diskFiles = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
        assertEquals(1, diskFiles.size)
        assertFalse(diskFiles.single().readText().contains("token-v1"))

        // Reopen within 5 minutes -> 0 additional loadVideoDetail calls.
        harness.nowMs += 60_000L
        val vm2 = harness.createViewModel(registry, args, detailCache = cache)
        advanceUntilIdle()
        assertEquals(1, plugin.detailRequests.size)
        assertEquals(2, harness.playbackPort.onlineLoads.size)
        assertEquals("视频简介", vm2.localState.value.ui.detail?.description)
    }

    @Test
    fun `cold start video disk SWR renders metadata immediately while resolving fresh streams`() = runTest(main.dispatcher) {
        val dir = tempFolder.newFolder()
        val harness = PlayerTestHarness(main.dispatcher)
        val item = sampleVideoItem(id = "vid-cold")
        val warmCache = WorkDetailCache(directory = dir, clockMs = harness.clock)
        warmCache.write(
            siteId = item.siteId,
            url = item.url,
            authEpoch = 0L,
            pluginVersion = 0L,
            detail = VideoDetail(item = item, description = "磁盘缓存简介", streams = sampleStreams("old-token")),
            incognito = false,
            allowDisk = true,
        )

        harness.nowMs += 15L * 60_000L
        val releaseStream = CompletableDeferred<Unit>()
        val freshStreams = sampleStreams("fresh-token")
        val plugin = object : SitePlugin {
            override val descriptor = sampleVideoDescriptor(item.siteId)
            override val videoSource = object : VideoSource {
                override suspend fun loadVideoDetail(url: String): VideoDetail {
                    releaseStream.await()
                    return VideoDetail(item = item, description = "最新简介", streams = freshStreams)
                }
            }
        }
        val coldCache = WorkDetailCache(directory = dir, clockMs = harness.clock)
        val vm = harness.createViewModel(
            SiteRegistry(listOf(plugin)),
            PlayerLaunchArgs(item.siteId, item.id, item.url),
            detailCache = coldCache,
        )

        runCurrent()
        // Frame 1: cached metadata is already populated while stream resolution is still in flight.
        assertEquals("磁盘缓存简介", vm.localState.value.ui.detail?.description)
        assertTrue(vm.localState.value.ui.isLoadingDetail)
        assertEquals(0, harness.playbackPort.onlineLoads.size)

        releaseStream.complete(Unit)
        advanceUntilIdle()
        assertFalse(vm.localState.value.ui.isLoadingDetail)
        assertEquals("最新简介", vm.localState.value.ui.detail?.description)
        assertEquals(1, harness.playbackPort.onlineLoads.size)
        assertTrue(harness.playbackPort.onlineLoads.single().chosenStream.url.contains("fresh-token"))
    }

    @Test
    fun `cold start video disk SWR still surfaces online error when stream fetch fails`() = runTest(main.dispatcher) {
        val dir = tempFolder.newFolder()
        val harness = PlayerTestHarness(main.dispatcher)
        val item = sampleVideoItem(id = "vid-offline")
        val cache = WorkDetailCache(directory = dir, clockMs = harness.clock)
        cache.write(
            siteId = item.siteId,
            url = item.url,
            authEpoch = 0L,
            pluginVersion = 0L,
            detail = VideoDetail(item = item, description = "离线缓存元数据", streams = sampleStreams("old")),
            incognito = false,
            allowDisk = true,
        )
        harness.nowMs += 10L * 60_000L
        val failingPlugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(item.siteId),
            detailHandler = { throw IOException("网络不可用") },
        )
        val vm = harness.createViewModel(
            SiteRegistry(listOf(failingPlugin)),
            PlayerLaunchArgs(item.siteId, item.id, item.url),
            detailCache = WorkDetailCache(directory = dir, clockMs = harness.clock),
        )
        advanceUntilIdle()
        assertFalse(vm.localState.value.ui.isLoadingDetail)
        assertEquals("离线缓存元数据", vm.localState.value.ui.detail?.description)
        assertNotNull(vm.localState.value.ui.loadError)
    }

    @Test
    fun lockedAudioHidesThePreviewAndOnlyFetchesAfterUnlock() = runTest(main.dispatcher) {
        val harness = PlayerTestHarness(main.dispatcher)
        val item = sampleVideoItem(id = "hidden").copy(kind = MediaKind.AUDIO)
        val hidden = listOf(PrivateLibraryIdentity(item.siteId.value, item.id))
        val dao = object : PrivateLibraryDao {
            override fun observeHiddenLibrary() = flowOf(hidden)
            override suspend fun readHiddenLibrary() = hidden
        }
        val access = PrivateLibraryAccess(harness.settingsDataStore, dao, backgroundScope)
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(item.siteId).copy(primaryKind = MediaKind.AUDIO),
            detailHandler = { VideoDetail(item, streams = sampleStreams("private")) },
        )
        val route = RavenRoute.AudioWork(item.siteId.value, item.id, item.url, item.title, item.coverUrl)
        val vm = AudioWorkViewModel(
            route, SiteRegistry(listOf(plugin)), FakeAudioWorkPlaybackPort(), harness.dispatchers,
            AudioWorkRepositories(privateLibrary = access),
        )
        assertNull(vm.structuralUiState.value.placeholderItem)
        runCurrent()
        assertNotNull(vm.contentState.value.loadError)
        assertNull(vm.contentState.value.placeholderItem)
        assertTrue(plugin.detailRequests.isEmpty())

        access.unlock()
        vm.reload()
        advanceUntilIdle()
        assertEquals(item, vm.contentState.value.detail?.item)
        access.lock()
        vm.reload()
        advanceUntilIdle()
        assertNull(vm.contentState.value.detail)
        assertNull(vm.contentState.value.placeholderItem)
        assertEquals(1, plugin.detailRequests.size)
    }

    @Test
    fun `audio work detail reopens from fresh cache without network and skips disk in incognito`() = runTest(main.dispatcher) {
        val dir = tempFolder.newFolder()
        val harness = PlayerTestHarness(main.dispatcher)
        val cache = WorkDetailCache(directory = dir, clockMs = harness.clock)
        val audioSite = SiteId.of("audio_demo")
        val audioUrl = "https://asmr.test/work/RJ123456"
        val item = MediaItem(audioSite, "RJ123456", audioUrl, MediaKind.AUDIO, "测试音声")
        val tracks = sampleStreams("track1")
        val plugin = FakeVideoSitePlugin(
            descriptor = sampleVideoDescriptor(audioSite).copy(primaryKind = MediaKind.AUDIO),
            detailHandler = { VideoDetail(item = item, description = "音声简介", streams = tracks) },
        )
        val registry = SiteRegistry(listOf(plugin))
        val route = RavenRoute.AudioWork(siteId = audioSite.value, mediaId = "RJ123456", url = audioUrl, title = "测试音声")
        val fakeAudioPort = FakeAudioWorkPlaybackPort()
        val repos = AudioWorkRepositories(preferencesRepository = harness.preferencesRepository, detailCache = cache)

        val vm1 = AudioWorkViewModel(route, registry, fakeAudioPort, harness.dispatchers, repos, harness.clock)
        advanceUntilIdle()
        assertEquals(1, plugin.detailRequests.size)
        assertNull(vm1.contentState.value.loadError)
        assertEquals("音声简介", vm1.contentState.value.detail?.description)

        harness.nowMs += 30_000L
        val vm2 = AudioWorkViewModel(route, registry, fakeAudioPort, harness.dispatchers, repos, harness.clock)
        advanceUntilIdle()
        assertEquals(1, plugin.detailRequests.size)
        assertEquals("音声简介", vm2.contentState.value.detail?.description)

        // Turning on incognito clears existing disk snapshots for the site and writes no new files.
        harness.settingsDataStore.privacy.setSiteIncognito(audioSite, true)
        vm2.reload()
        advanceUntilIdle()
        assertTrue(dir.listFiles().orEmpty().none { it.isFile && it.name.endsWith(".json") })
    }
}
