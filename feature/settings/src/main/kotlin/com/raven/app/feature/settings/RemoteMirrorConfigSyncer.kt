package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.model.SiteId
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.SignedMirrorManifest
import com.raven.app.core.sitespi.MirrorHostGroup
import com.raven.app.core.sitespi.MirrorLeaseRouter
import com.raven.app.core.sitespi.SiteRegistry
import java.io.IOException
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.toByteString

/** Restores the signed DataStore overlay offline, then conditionally refreshes it after first frame. */
class RemoteMirrorConfigSyncer internal constructor(
    client: OkHttpClient,
    private val pacer: HostPacer,
    private val store: DataStore<Preferences>,
    private val registry: SiteRegistry,
    private val publicKey: () -> ByteArray?,
    private val clockMs: () -> Long = System::currentTimeMillis,
    endpoint: String = "${RavenAppInfo.DEFAULT_MIRROR_RELEASES_API_BASE_URL}/mirrors.json",
) {
    private val manifestUrl = endpoint.toHttpUrl()
    private val transport = client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        .authenticator(Authenticator.NONE)
        .followRedirects(false)
        .build()
    private val lock = Mutex()
    private val routers: Map<SiteId, MirrorLeaseRouter> = registry.allPlugins().mapNotNull { plugin ->
        (plugin.hostRouter as? MirrorLeaseRouter)?.let { plugin.id to it }
    }.toMap()

    suspend fun syncIfDue(): Unit = lock.withLock {
        val state = store.data.first()
        val key = publicKey()
        val cached = key?.let { restore(state, it) }
        apply(cached)
        if (cached == null && (BODY in state || SIGNATURE in state || ETAG in state)) discard()
        if (key == null) return@withLock

        val now = clockMs()
        val previous = state[LAST_ATTEMPT]
        if (previous != null && now - previous in 0 until REFRESH_INTERVAL_MS) return@withLock
        store.edit { it[LAST_ATTEMPT] = now }
        try {
            refresh(state, key, etag = state[ETAG].takeIf { cached != null })
        } catch (rejected: IllegalArgumentException) {
            discard()
            throw rejected
        }
    }

    private fun restore(state: Preferences, key: ByteArray): SignedMirrorManifest? {
        val bytes = state[BODY] ?: return null
        val signature = state[SIGNATURE] ?: return null
        if (digest(bytes) != state[DIGEST]) return null
        return try {
            verify(bytes, signature, key).takeIf { it.publishedAt == state[PUBLISHED] }
        } catch (error: IllegalArgumentException) {
            RavenLog.w("RemoteMirrorConfigSyncer", "manifest signature rejected (${error.message})")
            null
        }
    }

    private suspend fun refresh(state: Preferences, key: ByteArray, etag: String?) {
        val response = fetch(manifestUrl.toString(), SignedMirrorManifest.MAX_BYTES, etag)
        if (response.code == 404) return
        if (response.code == 304) {
            require(etag != null) { "Unexpected mirror cache response" }
            return
        }
        val digest = digest(response.bytes)
        val signatureUrl = requireNotNull(manifestUrl.resolve("mirror-revisions/$digest/mirrors.json.sig"))
        val signature = fetch(signatureUrl.toString(), SignedMirrorManifest.MAX_SIGNATURE_BYTES)
        require(signature.code == 200) { "Mirror signature endpoint HTTP ${signature.code}" }
        val manifest = verify(response.bytes, signature.bytes, key)
        val lastPublished = state[PUBLISHED] ?: 0L
        require(manifest.publishedAt >= lastPublished) { "Mirror manifest predates installed revision" }
        if (manifest.publishedAt == lastPublished) {
            require(digest == state[DIGEST]) { "Mirror revision reused" }
        }
        withContext(NonCancellable) {
            store.edit {
                it[BODY] = response.bytes
                it[SIGNATURE] = signature.bytes
                it[PUBLISHED] = manifest.publishedAt
                it[DIGEST] = digest
                if (response.etag == null) it.remove(ETAG) else it[ETAG] = response.etag
            }
            apply(manifest)
        }
    }

    private fun verify(bytes: ByteArray, signature: ByteArray, key: ByteArray): SignedMirrorManifest {
        val manifest = SignedMirrorManifest.verify(bytes, signature, key)
        for ((id, patch) in manifest.entries) {
            val router = requireNotNull(routers[id]) { "Site does not support remote mirror routing" }
            require(if (router.remoteHostGroup == MirrorHostGroup.WEB) patch.apiHosts.isEmpty() else patch.hosts.isEmpty())
            for (host in patch.hosts + patch.apiHosts) {
                require(host != manifestUrl.host && registry.allPlugins().none { plugin ->
                    plugin.id != id && plugin.descriptor.matchesRequestHost(host)
                }) { "Mirror origin already belongs to another service" }
            }
        }
        return manifest
    }

    private suspend fun apply(manifest: SignedMirrorManifest?) {
        for ((id, router) in routers) {
            val patch = manifest?.entries?.get(id)?.takeIf { it.disabledReason == null }
            val hosts = if (router.remoteHostGroup == MirrorHostGroup.WEB) patch?.hosts else patch?.apiHosts
            router.replaceRemoteHosts(hosts.orEmpty())
        }
    }

    private suspend fun discard() = withContext(NonCancellable) {
        apply(null)
        store.edit {
            it.remove(BODY)
            it.remove(SIGNATURE)
            it.remove(ETAG)
        }
        Unit
    }

    private data class Download(val code: Int, val bytes: ByteArray, val etag: String?)

    private suspend fun fetch(url: String, limit: Int, etag: String? = null): Download {
        pacer.pace(manifestUrl.host, 400L)
        val request = Request.Builder().url(url).apply { etag?.let { header("If-None-Match", it) } }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = transport.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val download = response.use {
                            if (it.code == 304 || it.code == 404) return@use Download(it.code, byteArrayOf(), null)
                            if (it.code >= 500 || it.code == 429) throw IOException("Mirror service HTTP ${it.code}")
                            require(it.code == 200) { "Mirror endpoint HTTP ${it.code}" }
                            val source = requireNotNull(it.body).source()
                            require(!source.request(limit + 1L)) { "Mirror response exceeds limit" }
                            Download(it.code, source.readByteArray(), it.header("ETag")?.takeIf { tag -> tag.length <= 256 })
                        }
                        continuation.resume(download)
                    } catch (e: Exception) {
                        continuation.resumeWithException(e)
                    }
                }
            })
        }
    }

    private companion object {
        const val REFRESH_INTERVAL_MS = 12 * 60 * 60 * 1000L
        val BODY = byteArrayPreferencesKey("mirror_manifest_signed_bytes")
        val SIGNATURE = byteArrayPreferencesKey("mirror_manifest_signature")
        val ETAG = stringPreferencesKey("mirror_manifest_etag")
        val PUBLISHED = longPreferencesKey("mirror_manifest_revision")
        val DIGEST = stringPreferencesKey("mirror_manifest_revision_sha256")
        val LAST_ATTEMPT = longPreferencesKey("mirror_manifest_attempt_ms")

        fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toByteString().hex()
    }
}
