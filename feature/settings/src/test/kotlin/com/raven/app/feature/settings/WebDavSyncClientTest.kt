package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.ApplicationScope
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.security.VaultStorage
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebDavSyncClientTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val baseConfig = WebDavConfig(
        endpointUrl = "https://dav.example.com/vault",
        username = "raven-user",
        password = "app-password",
        backupPassphrase = "test-cloud-backup-passphrase",
        remoteFileName = "backup.rvnbk",
    )

    @Test
    fun `rejects non-HTTPS WebDAV endpoints before sending credentials`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        var called = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                called = true
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody(null))
                    .build()
            }
            .build()
        val webDav = WebDavSyncClient(
            apiClient = client,
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = db.preferencesRepository,
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
        )

        val outcome = webDav.pushBackup(
            WebDavConfig(
                endpointUrl = "http://dav.example.com/raven",
                username = "alice",
                password = "secret",
                backupPassphrase = "Passphrase#1",
            ),
        )
        assertTrue(outcome is WebDavSyncOutcome.Error)
        assertFalse(called)
    }

    @Test
    fun `encrypted RVNBK02 round trip previews before merging and never sends site cookies`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()
        var authHeaderSeen: String? = null
        val seenCookies = mutableListOf<String?>()

        db.favoriteDao.upsert(sampleFavorite("777"))

        val fakeWebDavHttp = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                assertEquals("https", req.url.scheme)
                authHeaderSeen = req.header("Authorization")
                seenCookies += req.header("Cookie")
                val path = req.url.encodedPath
                when (req.method) {
                    "PROPFIND" -> xmlResponse(req, 207, "Multi-Status")
                    "HEAD" -> emptyResponse(req, if (path in storage) 200 else 404, "HEAD")
                    "PUT" -> {
                        val buf = Buffer()
                        req.body!!.writeTo(buf)
                        storage[path] = buf.readByteArray()
                        emptyResponse(req, 201, "Created")
                    }
                    "GET" -> {
                        val payload = storage[path] ?: return@addInterceptor emptyResponse(req, 404, "Not Found")
                        bytesResponse(req, payload)
                    }
                    else -> error("Unexpected method ${req.method}")
                }
            }
            .build()

        val webDav = WebDavSyncClient(
            apiClient = fakeWebDavHttp,
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = db.preferencesRepository,
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockMs = { 55_000L },
        )

        val conn = webDav.testConnection(baseConfig)
        assertTrue(conn is WebDavSyncOutcome.Connected)
        assertNotNull(authHeaderSeen)
        assertTrue(authHeaderSeen!!.startsWith("Basic "))

        val push = webDav.pushBackup(baseConfig)
        assertTrue(push is WebDavSyncOutcome.PushCompleted)
        push as WebDavSyncOutcome.PushCompleted
        assertTrue(push.syncTimestampSaved)
        assertNull(push.timestampWarning)
        assertNotNull(storage["/vault/backup.rvnbk"])
        assertEquals(55_000L, db.preferencesRepository.currentSettings().webDavLastSyncAt)

        // Wipe local Room favorites; a preview must not repopulate them.
        db.favoriteDao.deleteAll()
        assertEquals(0, db.favoriteDao.getAll().size)

        val preview = webDav.pullPreview(baseConfig)
        assertTrue(preview is WebDavSyncOutcome.PullPreviewReady)
        preview as WebDavSyncOutcome.PullPreviewReady
        assertEquals("backup.rvnbk", preview.remoteFileName)
        assertEquals(1, preview.summary.favoritesCount)
        assertEquals("dav.example.com/vault", preview.endpointLabel)
        assertEquals(0, db.favoriteDao.getAll().size)

        val applied = webDav.applyConfirmedPull(preview)
        assertTrue(applied is WebDavSyncOutcome.PullCompleted)
        applied as WebDavSyncOutcome.PullCompleted
        assertTrue(applied.syncTimestampSaved)
        assertEquals(1, db.favoriteDao.getAll().size)
        assertEquals("777", db.favoriteDao.getAll().single().targetId)

        // Dedicated client must carry NO_COOKIES: nothing may ever leak to a third-party DAV host.
        assertTrue(seenCookies.isNotEmpty())
        assertTrue(seenCookies.all { it == null })
    }

    @Test
    fun `ViewModel pull previews and only merges on confirm, cancel leaves local data untouched`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()

        db.favoriteDao.upsert(sampleFavorite("777"))

        val http = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when (req.method) {
                    "HEAD" -> emptyResponse(req, if (path in storage) 200 else 404, "HEAD")
                    "PUT" -> {
                        val buf = Buffer()
                        req.body!!.writeTo(buf)
                        storage[path] = buf.readByteArray()
                        emptyResponse(req, 201, "Created")
                    }
                    "GET" -> bytesResponse(req, storage[path]!!)
                    else -> xmlResponse(req, 207, "Multi-Status")
                }
            }
            .build()

        val webDav = WebDavSyncClient(
            apiClient = http,
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = db.preferencesRepository,
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockMs = { 90_000L },
        )
        assertTrue(webDav.pushBackup(baseConfig) is WebDavSyncOutcome.PushCompleted)
        db.favoriteDao.deleteAll()

        val vm = createViewModel(db, codec, validator, webDav)
        vm.updateWebDavEndpointUrl(baseConfig.endpointUrl)
        vm.updateWebDavUsername(baseConfig.username)
        vm.updateWebDavPassword(baseConfig.password)
        vm.updateWebDavPassphrase(baseConfig.backupPassphrase)
        vm.updateWebDavRemoteFileName(baseConfig.remoteFileName)

        vm.pullAndPreviewWebDavBackup()
        advanceUntilIdle()

        assertNull(vm.uiState.value.webDavError)
        val preview = vm.uiState.value.webDavPullPreview
        assertNotNull(preview)
        assertEquals(1, preview!!.summary.favoritesCount)
        assertEquals(0, db.favoriteDao.getAll().size)
        assertNull(vm.uiState.value.webDavRestoreCompleted)

        vm.cancelWebDavPullPreview()
        advanceUntilIdle()
        assertNull(vm.uiState.value.webDavPullPreview)
        assertEquals(0, db.favoriteDao.getAll().size)

        vm.pullAndPreviewWebDavBackup()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.webDavPullPreview)
        vm.confirmWebDavRestore()
        advanceUntilIdle()

        assertNull(vm.uiState.value.webDavError)
        assertEquals(1, db.favoriteDao.getAll().size)
        assertEquals("777", db.favoriteDao.getAll().single().targetId)
        assertEquals(1, vm.uiState.value.webDavRestoreCompleted!!.mergedSummary.favoritesCount)
        assertEquals(90_000L, vm.uiState.value.webDavLastSyncAt)
        assertNull(vm.uiState.value.webDavPullPreview)
    }

    @Test
    fun `redirect to a foreign origin is rejected and the PUT body is never forwarded`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        var foreignOriginSawBody = false
        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.host != "dav.example.com") {
                    if (req.method == "PUT") foreignOriginSawBody = true
                    return@addInterceptor emptyResponse(req, 200, "OK")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(307)
                    .message("Temporary Redirect")
                    .header("Location", "https://evil.example/backup.rvnbk")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        val outcome = webDav.pushBackup(baseConfig)

        assertTrue(outcome is WebDavSyncOutcome.Error)
        assertFalse(foreignOriginSawBody)
    }

    @Test
    fun `redirect that downgrades to http is rejected before any body is sent`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        var downgradedOriginSawBody = false
        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.scheme != "https") {
                    if (req.method == "PUT") downgradedOriginSawBody = true
                    return@addInterceptor emptyResponse(req, 200, "OK")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(308)
                    .message("Permanent Redirect")
                    .header("Location", "http://dav.example.com/vault/backup.rvnbk")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        assertTrue(webDav.pushBackup(baseConfig) is WebDavSyncOutcome.Error)
        assertFalse(downgradedOriginSawBody)
    }

    @Test
    fun `redirect to the same host on a different effective port is rejected`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        var altPortSawBody = false
        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.url.port != 443 && req.url.port != -1) {
                    if (req.method == "PUT") altPortSawBody = true
                    return@addInterceptor emptyResponse(req, 200, "OK")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(308)
                    .message("Permanent Redirect")
                    .header("Location", "https://dav.example.com:8443/vault/backup.rvnbk")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        assertTrue(webDav.pushBackup(baseConfig) is WebDavSyncOutcome.Error)
        assertFalse(altPortSawBody)
    }

    @Test
    fun `same-origin redirect preserving the method is followed for upload and download`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()

        db.favoriteDao.upsert(sampleFavorite("555"))

        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                if (path == "/vault/backup.rvnbk") {
                    return@addInterceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(307)
                        .message("Temporary Redirect")
                        .header("Location", "/dav-root/backup.rvnbk")
                        .body(ByteArray(0).toResponseBody(null))
                        .build()
                }
                when (req.method) {
                    "HEAD" -> emptyResponse(req, if (path in storage) 200 else 404, "HEAD")
                    "PUT" -> {
                        val buf = Buffer()
                        req.body!!.writeTo(buf)
                        storage[path] = buf.readByteArray()
                        emptyResponse(req, 201, "Created")
                    }
                    "GET" -> bytesResponse(req, storage[path]!!)
                    else -> xmlResponse(req, 207, "Multi-Status")
                }
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        assertTrue(webDav.pushBackup(baseConfig) is WebDavSyncOutcome.PushCompleted)
        assertNull(storage["/vault/backup.rvnbk"])
        assertNotNull(storage["/dav-root/backup.rvnbk"])
        assertTrue(webDav.pullPreview(baseConfig) is WebDavSyncOutcome.PullPreviewReady)
    }

    @Test
    fun `endpoint with query string keeps the file name as a path segment and preserves the query`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val recordedPaths = mutableListOf<String>()
        val recordedQueries = mutableListOf<String?>()
        val recordedFragments = mutableListOf<String?>()

        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                recordedPaths += req.url.encodedPath
                recordedQueries += req.url.query
                recordedFragments += req.url.fragment
                when (req.method) {
                    "HEAD" -> emptyResponse(req, 404, "Not Found")
                    "PUT" -> emptyResponse(req, 201, "Created").newBuilder().header("ETag", "\"created\"").build()
                    else -> error("Unexpected method ${req.method}")
                }
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        val outcome = webDav.pushBackup(
            baseConfig.copy(endpointUrl = "https://dav.example.com/vault?token=abc&dir=1#section"),
        )
        assertTrue(outcome is WebDavSyncOutcome.PushCompleted)
        assertEquals(List(2) { "/vault/backup.rvnbk" }, recordedPaths)
        assertEquals(List(2) { "token=abc&dir=1" }, recordedQueries)
        assertEquals(List(2) { null }, recordedFragments)
    }

    @Test
    fun `302 on a PUT is not silently degraded to GET and reports the upload as failed`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val methodsSeen = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                methodsSeen += req.method
                if (req.method == "HEAD") return@addInterceptor emptyResponse(req, 404, "Not Found")
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .header("Location", "https://dav.example.com/dav-root/backup.rvnbk")
                    .body(ByteArray(0).toResponseBody(null))
                    .build()
            }
            .build()

        val webDav = newClient(db, codec, validator, client)
        val outcome = webDav.pushBackup(baseConfig)

        assertTrue(outcome is WebDavSyncOutcome.Error)
        // The PUT is issued once and never replayed as a GET that would fake a success.
        assertEquals(listOf("HEAD", "PUT"), methodsSeen)
        assertFalse(db.preferencesRepository.currentSettings().webDavLastSyncAt > 0L)
    }

    @Test
    fun `timestamp write failure after a successful upload is a warning, not a failed sync`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val failingPrefs = PreferencesRepository(
            settingsDataStore = SettingsDataStore(FailingUpdateDataStore()),
            playbackPreferencesDao = db.playbackPreferencesDao,
            readerPreferencesDao = db.readerPreferencesDao,
        )

        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain -> newFileResponse(chain.request()) }
            .build()

        val webDav = WebDavSyncClient(
            apiClient = client,
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = failingPrefs,
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
        )

        val push = webDav.pushBackup(baseConfig)
        assertTrue(push is WebDavSyncOutcome.PushCompleted)
        push as WebDavSyncOutcome.PushCompleted
        assertFalse(push.syncTimestampSaved)
        assertNotNull(push.timestampWarning)
        assertTrue(push.timestampWarning!!.contains("云端操作已成功"))
        assertTrue(push.uploadedBytes > 0)
    }

    @Test
    fun `testConnection rejects HTTPS downgrade and cross-host redirect on 405 HEAD probe`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val downgradeClient = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                val downgraded = req.newBuilder()
                    .url(req.url.newBuilder().scheme("http").build())
                    .build()
                Response.Builder()
                    .request(downgraded)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody(null))
                    .build()
            }
            .build()

        val downgradeWebDav = newClient(db, codec, validator, downgradeClient)
        assertTrue(downgradeWebDav.testConnection(baseConfig) is WebDavSyncOutcome.Error)

        val headRedirectClient = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain ->
                val req = chain.request()
                if (req.method == "PROPFIND") {
                    emptyResponse(req, 405, "Method Not Allowed")
                } else {
                    val foreignReq = req.newBuilder().url("https://evil.example/backup.rvnbk").build()
                    Response.Builder()
                        .request(foreignReq)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody(null))
                        .build()
                }
            }
            .build()

        val headRedirectWebDav = newClient(db, codec, validator, headRedirectClient)
        assertTrue(headRedirectWebDav.testConnection(baseConfig) is WebDavSyncOutcome.Error)
    }

    @Test
    fun `credential save failure on push keeps upload success and reports not saved`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val client = OkHttpClient.Builder()
            .dispatcher(directDispatcher())
            .addInterceptor { chain -> newFileResponse(chain.request()) }
            .build()
        val webDav = newClient(db, codec, validator, client)

        val readOnlyStore = WebDavCredentialStore(
            cipher = passthroughCipher(),
            storage = object : VaultStorage {
                override fun getString(key: String): String? = null
                override fun putString(key: String, value: String) =
                    throw IllegalStateException("vault read-only")
                override fun remove(key: String) = throw IllegalStateException("vault read-only")
                override fun keysWithPrefix(prefix: String): Set<String> = emptySet()
                override fun clear() = throw IllegalStateException("vault read-only")
            },
        )

        val vm = BackupRestoreViewModel(
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            safBridge = InMemoryBackupSafBridge(),
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            webDavCredentialStore = readOnlyStore,
            webDavSyncClient = webDav,
            preferencesRepository = db.preferencesRepository,
        )
        vm.updateWebDavEndpointUrl(baseConfig.endpointUrl)
        vm.updateWebDavUsername(baseConfig.username)
        vm.updateWebDavPassword(baseConfig.password)
        vm.updateWebDavPassphrase(baseConfig.backupPassphrase)
        vm.updateWebDavRemoteFileName(baseConfig.remoteFileName)

        vm.pushWebDavBackup()
        advanceUntilIdle()

        assertNull(vm.uiState.value.webDavError)
        assertNotNull(vm.uiState.value.webDavStatusMessage)
        assertFalse(vm.uiState.value.webDavSaved)
        assertTrue(vm.uiState.value.webDavWarnings.any { it.contains("WebDAV 配置") })
    }

    @Test
    fun `credential clear failure reports error and keeps the visible fields`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val store = WebDavCredentialStore(
            cipher = passthroughCipher(),
            storage = object : VaultStorage {
                private val map = HashMap<String, String>()
                override fun getString(key: String): String? = map[key]
                override fun putString(key: String, value: String) { map[key] = value }
                override fun remove(key: String) = throw IllegalStateException("clear failed")
                override fun keysWithPrefix(prefix: String): Set<String> = emptySet()
                override fun clear() = throw IllegalStateException("clear failed")
            },
        )
        store.save(baseConfig)

        val vm = BackupRestoreViewModel(
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            safBridge = InMemoryBackupSafBridge(),
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            webDavCredentialStore = store,
            preferencesRepository = db.preferencesRepository,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavSaved)

        vm.clearWebDavConfig()
        advanceUntilIdle()

        // Clear failed, so the record is still stored: the UI must keep claiming "saved" and
        // surface an error instead of a success message.
        assertTrue(vm.uiState.value.webDavSaved)
        assertNotNull(vm.uiState.value.webDavError)
        assertNull(vm.uiState.value.webDavStatusMessage)
        assertEquals(baseConfig.endpointUrl, vm.uiState.value.webDavEndpointUrl)
        assertTrue(vm.uiState.value.webDavPassword.isNotEmpty())
    }

    @Test
    fun `first manual upload from a new device requires explicit overwrite of an existing backup`() = runTest {
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource()
        val otherDevice = FakeDatabaseBundle()
        otherDevice.favoriteDao.upsert(sampleFavorite("801"))
        assertTrue(newClient(otherDevice, codec, validator, remote.client).pushBackup(baseConfig) is WebDavSyncOutcome.PushCompleted)

        val local = FakeDatabaseBundle()
        local.favoriteDao.upsert(sampleFavorite("802"))
        val client = newClient(local, codec, validator, remote.client)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig)
        val vm = createViewModel(local, codec, validator, client, store)
        advanceUntilIdle()
        vm.pushWebDavBackup()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*"), remote.preconditions)
        val preview = client.pullPreview(baseConfig) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf("801"), preview.decoded.payload.favorites.map { it.targetId })

        vm.updateWebDavRemoteFileName("another.rvnbk")
        vm.forceOverwriteWebDavBackup()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.webDavError)
        assertEquals(listOf("*"), remote.preconditions)
        vm.updateWebDavRemoteFileName(baseConfig.remoteFileName)
        vm.forceOverwriteWebDavBackup()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*", "\"revision-1\""), remote.preconditions)
        val overwritten = client.pullPreview(baseConfig) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf("802"), overwritten.decoded.payload.favorites.map { it.targetId })
    }

    @Test
    fun `manual creation and replacement use preconditions even when automatic sync is off`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource().apply { putStatus = 412 }
        val client = newClient(db, codec, validator, remote.client)

        assertTrue(client.pushBackup(baseConfig) is WebDavSyncOutcome.Error)
        assertEquals(listOf("*"), remote.preconditions)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        remote.putStatus = null
        assertTrue(client.pushBackup(baseConfig) is WebDavSyncOutcome.PushCompleted)
        val acknowledged = remote.etag

        remote.putStatus = 412
        assertTrue(client.pushBackup(baseConfig) is WebDavSyncOutcome.Error)
        assertEquals(listOf("*", "*", acknowledged), remote.preconditions)
    }

    @Test
    fun `quiet tag subscription checks do not upload an otherwise identical backup`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource()
        val client = newClient(db, codec, validator, remote.client)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig.copy(autoSyncEnabled = true))
        val tag = com.raven.app.core.database.entity.TagSubscriptionEntity(
            siteId = SiteId.R34V.value,
            slug = "tag",
            label = "Tag",
            url = "",
            scope = com.raven.app.core.model.SearchScope.TAG,
            sortOrder = 0,
            createdAt = 1L,
            lastCheckedAt = 10L,
        )
        db.tagSubscriptionDao.upsert(tag)
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)
        db.tagSubscriptionDao.upsert(tag.copy(lastCheckedAt = 20L, nextCheckAfterMs = 100L))
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)

        val acknowledged = db.preferencesRepository.currentSettings().webDavAutoSync
        db.preferencesRepository.sync.setWebDavAutoSyncState(acknowledged.copy(localFingerprint = "a".repeat(64)))
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)
        assertEquals(acknowledged.localFingerprint, db.preferencesRepository.currentSettings().webDavAutoSync.localFingerprint)

        db.tagSubscriptionDao.upsert(tag.copy(label = "Renamed"))
        client.runAutoSync(store)
        assertEquals(2, remote.preconditions.size)
    }

    @Test
    fun `oversized stored queries do not block validation and encryption during upload`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val client = newClient(db, codec, validator, TestDavResource().client)
        val boundary = "a".repeat(2_048)
        for ((index, query) in listOf(boundary, boundary + "b").withIndex()) {
            db.searchHistoryDao.upsert(com.raven.app.core.database.entity.SearchHistoryEntity(
                SiteId.R34V.value, query, com.raven.app.core.model.SearchScope.ALL, searchedAt = index + 1L,
            ))
        }

        assertTrue(client.pushBackup(baseConfig) is WebDavSyncOutcome.PushCompleted)
        val preview = client.pullPreview(baseConfig) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf(boundary), preview.decoded.payload.searchHistory.map { it.query })
        assertEquals(2, db.searchHistoryDao.getAll().size)
    }

    @Test
    fun `auto sync only uploads changes and resumes after the user merges a newer remote copy`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource()
        val webDav = newClient(db, codec, validator, remote.client)

        webDav.runAutoSync(store)
        store.save(baseConfig)
        webDav.runAutoSync(store)
        assertEquals(0, remote.requests)

        store.save(baseConfig.copy(autoSyncEnabled = true))
        webDav.runAutoSync(store)
        assertEquals(listOf("*"), remote.preconditions)
        webDav.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)

        val initialEtag = remote.etag
        db.favoriteDao.upsert(sampleFavorite("801"))
        webDav.runAutoSync(store)
        assertEquals(listOf("*", initialEtag), remote.preconditions)

        remote.etag = "\"external\""
        webDav.runAutoSync(store)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertEquals(2, remote.preconditions.size)
        assertTrue(webDav.pushBackup(baseConfig) is WebDavSyncOutcome.Error)
        assertEquals(2, remote.preconditions.size)
        val preview = webDav.pullPreview(baseConfig) as WebDavSyncOutcome.PullPreviewReady
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertTrue(webDav.applyConfirmedPull(preview) is WebDavSyncOutcome.PullCompleted)
        assertFalse(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        db.favoriteDao.upsert(sampleFavorite("802"))
        webDav.runAutoSync(store)
        assertEquals("\"external\"", remote.preconditions.last())
        assertEquals(3, remote.preconditions.size)
    }

    @Test
    fun `auto sync backs off after failure then reports a concurrent remote revision as conflict`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig.copy(autoSyncEnabled = true))
        val remote = TestDavResource()
        var now = 1_730_000_000_000L
        val webDav = newClient(db, codec, validator, remote.client, clockMs = { now })
        remote.headStatus = 503

        webDav.runAutoSync(store)
        val failed = db.preferencesRepository.currentSettings().webDavAutoSync
        assertEquals(1, failed.failureCount)
        assertTrue(failed.retryAfter > now)
        webDav.runAutoSync(store)
        assertEquals(1, remote.requests)

        now = failed.retryAfter
        remote.headStatus = null
        remote.putStatus = 412
        webDav.runAutoSync(store)
        assertEquals(listOf("*"), remote.preconditions)
        val conflict = db.preferencesRepository.currentSettings().webDavAutoSync
        assertTrue(conflict.hasConflict)
        assertEquals(0, conflict.failureCount)
        assertEquals(0L, db.preferencesRepository.currentSettings().webDavLastSyncAt)
    }

    @Test
    fun `WebDAV conflict stays visible even when autoSync toggle is off and supports smart merge and force overwrite`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig.copy(autoSyncEnabled = true))
        val remote = TestDavResource()
        val webDav = newClient(db, codec, validator, remote.client, clockMs = { 1_750_000_000_000L })

        // Seed remote backup then simulate concurrent external modification
        db.favoriteDao.upsert(sampleFavorite("901"))
        webDav.runAutoSync(store)
        remote.etag = "\"remote-v2\""
        db.favoriteDao.upsert(sampleFavorite("902"))
        webDav.runAutoSync(store)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        val vm = BackupRestoreViewModel(
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            safBridge = InMemoryBackupSafBridge(),
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            webDavCredentialStore = store,
            webDavSyncClient = webDav,
            preferencesRepository = db.preferencesRepository,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)

        // Turning off auto-sync on saved config persists immediately and MUST NOT hide conflict state
        vm.updateWebDavAutoSyncEnabled(false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.webDavAutoSyncEnabled)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)
        assertFalse(store.load()!!.autoSyncEnabled)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        // Editing endpoint marks unsaved draft changes
        vm.updateWebDavEndpointUrl("https://dav.example.com/vault2")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavHasUnsavedChanges)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        vm.updateWebDavEndpointUrl(baseConfig.endpointUrl)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)

        // Smart merge resolves conflict and keeps both local & remote items
        vm.smartMergeWebDavConflict()
        advanceUntilIdle()
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        // Simulate another remote conflict and verify forceOverwrite resolves it
        remote.etag = "\"remote-v3\""
        vm.pushWebDavBackup()
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.webDavError)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        vm.forceOverwriteWebDavBackup()
        advanceUntilIdle()
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
    }

    @Test
    fun `leaving the page while the sync lock is held still persists disabling auto upload`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig.copy(autoSyncEnabled = true))
        val remote = TestDavResource()
        val application = ApplicationScope(mainDispatcherRule.appDispatchers)
        val page = CoroutineScope(mainDispatcherRule.dispatcher)
        try {
            val webDav = newClient(db, codec, validator, remote.client, autoSyncScope = application)
            val state = kotlinx.coroutines.flow.MutableStateFlow(BackupRestoreUiState())
            val config = WebDavBackupConfigController(
                page, state, mainDispatcherRule.appDispatchers, store, webDav, db.preferencesRepository, {},
            )
            config.load()
            advanceUntilIdle()
            assertTrue(state.value.webDavAutoSyncEnabled)

            val unlock = CompletableDeferred<Unit>()
            val hold = launch { webDav.withSyncLock { unlock.await() } }
            runCurrent()
            config.updateAutoSyncEnabled(false)
            runCurrent()
            assertTrue(state.value.isWebDavBusy)
            assertTrue(state.value.webDavAutoSyncEnabled)
            assertTrue(checkNotNull(store.load()).autoSyncEnabled)
            page.cancel()
            unlock.complete(Unit)
            hold.join()

            webDav.runAutoSync(store)
            assertFalse(checkNotNull(store.load()).autoSyncEnabled)
            assertEquals(0, remote.requests)
        } finally {
            page.cancel()
            application.cancel()
        }
    }

    @Test
    fun `successful conditional PUT without a verifiable ETag keeps the persisted conflict visible`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(baseConfig.copy(autoSyncEnabled = true))
        val remote = TestDavResource().apply { includeRevision = false }
        val client = newClient(db, codec, validator, remote.client)
        val vm = createViewModel(db, codec, validator, client, store)
        advanceUntilIdle()
        vm.pushWebDavBackup()
        advanceUntilIdle()
        assertNull(vm.uiState.value.webDavError)
        assertNotNull(vm.uiState.value.webDavStatusMessage)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        vm.forceOverwriteWebDavBackup()
        advanceUntilIdle()
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*", null), remote.preconditions)
    }

    private inner class TestDavResource {
        private var bytes: ByteArray? = null
        var etag: String? = null
        var headStatus: Int? = null
        var putStatus: Int? = null
        var includeRevision = true
        var requests = 0
            private set
        val preconditions = mutableListOf<String?>()

        val client = OkHttpClient.Builder().dispatcher(directDispatcher()).addInterceptor { chain ->
            val request = chain.request()
            requests++
            when (request.method) {
                "HEAD" -> {
                    val status = headStatus ?: if (bytes == null) 404 else 200
                    emptyResponse(request, status, "HEAD").newBuilder().apply {
                        if (includeRevision) etag?.let { header("ETag", it) }
                    }.build()
                }
                "GET" -> bytesResponse(request, requireNotNull(bytes)).newBuilder().apply {
                    if (includeRevision) header("ETag", requireNotNull(etag))
                }.build()
                "PUT" -> {
                    val ifNoneMatch = request.header("If-None-Match")
                    val ifMatch = request.header("If-Match")
                    val expected = if (bytes == null) ifNoneMatch else ifMatch
                    preconditions += expected
                    val unconditional = ifNoneMatch == null && ifMatch == null
                    val status = putStatus ?: if (unconditional || expected == (etag ?: "*")) 201 else 412
                    if (status != 201) return@addInterceptor emptyResponse(request, status, "PUT")
                    val body = Buffer()
                    requireNotNull(request.body).writeTo(body)
                    bytes = body.readByteArray()
                    val nextEtag = "\"revision-${preconditions.size}\""
                    etag = nextEtag
                    emptyResponse(request, 201, "Created").newBuilder().apply {
                        if (includeRevision) header("ETag", nextEtag)
                    }.build()
                }
                else -> error("Unexpected method ${request.method}")
            }
        }.build()
    }

    // ---- helpers ---------------------------------------------------------------------------

    private fun newFileResponse(request: okhttp3.Request): Response = when (request.method) {
        "HEAD" -> emptyResponse(request, 404, "Not Found")
        "PUT" -> emptyResponse(request, 201, "Created").newBuilder().header("ETag", "\"created\"").build()
        else -> error("Unexpected method ${request.method}")
    }

    private val testAppInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app")

    private fun newClient(
        db: FakeDatabaseBundle,
        codec: BackupCodec,
        validator: BackupValidator,
        http: OkHttpClient,
        clockMs: () -> Long = System::currentTimeMillis,
        autoSyncScope: CoroutineScope? = null,
    ): WebDavSyncClient = WebDavSyncClient(
        apiClient = http,
        backupDataRepository = db.backupDataRepository,
        backupCodec = codec,
        backupValidator = validator,
        preferencesRepository = db.preferencesRepository,
        appInfo = testAppInfo,
        dispatchers = mainDispatcherRule.appDispatchers,
        clockMs = clockMs,
        autoSyncScope = autoSyncScope,
    )

    private fun createViewModel(
        db: FakeDatabaseBundle,
        codec: BackupCodec,
        validator: BackupValidator,
        client: WebDavSyncClient,
        store: WebDavCredentialStore? = null,
    ): BackupRestoreViewModel = BackupRestoreViewModel(
        backupDataRepository = db.backupDataRepository,
        backupCodec = codec,
        backupValidator = validator,
        safBridge = InMemoryBackupSafBridge(),
        appInfo = testAppInfo,
        dispatchers = mainDispatcherRule.appDispatchers,
        webDavSyncClient = client,
        webDavCredentialStore = store,
        preferencesRepository = db.preferencesRepository,
    )

    private fun sampleFavorite(targetId: String) = FavoriteEntity(
        siteId = SiteId.R34V.value,
        kind = FavoriteKind.VIDEO,
        targetId = targetId,
        title = "Cloud Synced Clip",
        url = "https://rule34video.com/video/$targetId/",
        coverUrl = "https://rule34video.com/cover.jpg",
        addedAt = 1_000L,
        extra = emptyMap(),
    )

    private fun passthroughCipher() = object : VaultCipher {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = plaintext.copyOf()
        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray) = ciphertext.copyOf()
    }

    private fun emptyResponse(req: okhttp3.Request, code: Int, message: String) = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(message)
        .body(ByteArray(0).toResponseBody(null))
        .build()

    private fun xmlResponse(req: okhttp3.Request, code: Int, message: String) = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(message)
        .body("<multistatus/>".toResponseBody("application/xml".toMediaType()))
        .build()

    private fun bytesResponse(req: okhttp3.Request, payload: ByteArray) = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(payload.toResponseBody("application/octet-stream".toMediaType()))
        .build()

    /** DataStore whose every write fails, to exercise post-success timestamp failures. */
    private class FailingUpdateDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = throw IllegalStateException("prefs write failed")
    }

    private fun directDispatcher(): Dispatcher = Dispatcher(
        object : AbstractExecutorService() {
            private var shutdown = false
            override fun shutdown() { shutdown = true }
            override fun shutdownNow(): List<Runnable> { shutdown = true; return emptyList() }
            override fun isShutdown(): Boolean = shutdown
            override fun isTerminated(): Boolean = shutdown
            override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean = true
            override fun execute(command: Runnable) { command.run() }
        },
    )
}
