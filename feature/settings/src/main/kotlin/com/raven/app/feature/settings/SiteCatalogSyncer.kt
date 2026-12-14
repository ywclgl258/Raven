package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.SignedMirrorManifest
import com.raven.app.core.security.verifyManifestSignature
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteStatus
import com.raven.app.core.sitespi.SiteWire
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

private val siteSlug = Regex("[a-z0-9][a-z0-9_-]{0,39}")
private val sha256 = Regex("[0-9a-f]{64}")
private val entryName = Regex("""com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin""")
private val states = SiteStatus.entries.associateBy { it.name.lowercase() }

@Serializable
private data class CatalogEntry(
    val id: String,
    val status: String,
    val version: Long = 0,
    val sha256: String? = null,
    val entry: String? = null,
    val descriptor: SiteDescriptor? = null,
) {
    fun checkUpgrade(old: CatalogEntry) {
        require(old.status != "retired" || status == old.status)
        require(descriptor?.defaultHost == old.descriptor?.defaultHost)
        require(version >= old.version && (version != old.version || copy(status = old.status) == old))
    }
}

@Serializable
private data class Index(
    val schemaVersion: Int,
    val revision: Long,
    val entries: List<CatalogEntry>,
    val workerSha256: String? = null,
) {
    fun validate(previous: Index?) {
        require(schemaVersion in 1..2 && revision > 0 && entries.size <= 128)
        require((schemaVersion == 2) == (workerSha256 != null))
        require((schemaVersion == 2) == entries.any { it.entry != null })
        workerSha256?.let { require(sha256.matches(it)) }
        val byId = entries.associateBy { it.id }
        require(entries.size == byId.size)
        for (entry in entries) {
            require(siteSlug.matches(entry.id) && entry.status in states)
            entry.entry?.let { require(entryName.matches(it) && entry.version > 0) }
            entry.descriptor?.let { require(entry.entry != null && it.id.value == entry.id) }
            require(if (entry.sha256 == null) entry.version == 0L else entry.version > 0 && sha256.matches(entry.sha256))
        }
        // An incomplete upload must never be interpreted as removal or reactivation.
        previous?.entries?.forEach { old -> requireNotNull(byId[old.id]).checkUpgrade(old) }
    }
}

class SiteCodeBundle(val entry: String, val worker: ByteArray, val site: ByteArray)

/** One DataStore transaction publishes the signed index and all locally enabled packages. */
class SiteCatalogSyncer(
    client: OkHttpClient,
    pacer: HostPacer,
    private val store: DataStore<Preferences>,
    private val registry: SiteRegistry,
    private val publicKey: () -> ByteArray?,
    private val loadRule: (SiteId, ByteArray) -> SitePlugin,
    endpoint: String = RavenAppInfo.DEFAULT_MIRROR_RELEASES_API_BASE_URL.substringBeforeLast('/') + "/sites/index.json",
    private val codeKey: () -> ByteArray? = { null },
    private val loadCode: ((SitePlugin, SiteCodeBundle) -> SitePlugin)? = null,
    private val inspect: (suspend (SiteDescriptor, SiteCodeBundle) -> SiteDescriptor)? = null,
    baseIndex: (() -> String)? = null,
) {
    // Compare only after signature checks. A changed worker invalidates all baseline matches.
    private val baseline by lazy { baseIndex?.invoke()?.let { Json.decodeFromString<Index>(it) } }

    private fun Index.inBase(row: CatalogEntry): Boolean {
        val base = baseline ?: return false
        return row.descriptor == null && workerSha256 == base.workerSha256 && row in base.entries
    }

    private val channel = SignedChannel(client, pacer, endpoint)
    private val lock = Mutex()
    // The signed history survives a missing package. Only a complete snapshot can use HTTP 304.
    private var history: Index? = null
    private var installedDigest: String? = null

    suspend fun restore() = lock.withLock {
        val cached = store.data.first()
        val bytes = cached[BODY] ?: return@withLock
        val key = publicKey() ?: return@withLock
        val index = verify(bytes, requireNotNull(cached[SIGNATURE]), key, cached)
        history = index
        try {
            val proof = verifyCode(index, bytes, key, cached)
            val packages = packages(index, cached, offline = true, enableCode = proof != null)
            registry.install(build(index, packages, proof != null, restoring = true))
            installedDigest = cached[DIGEST]
        } catch (invalid: IllegalArgumentException) {
            if (registry.catalog.value.statuses.isEmpty()) retainSignedRestrictions(index)
            throw invalid
        }
    }

    private fun retainSignedRestrictions(index: Index) {
        val builtIns = registry.builtIns.mapTo(mutableSetOf()) { it.id }
        val restrictions = index.entries.filter { it.status != "active" && SiteId(it.id) in builtIns }
            .associate { SiteId(it.id) to states.getValue(it.status) }
        if (restrictions.isNotEmpty()) registry.install(SiteCatalog(registry.builtIns, restrictions))
    }

    suspend fun refresh() = lock.withLock {
        val key = publicKey() ?: return@withLock
        val state = store.data.first()
        val etag = state[ETAG].takeIf { installedDigest != null && installedDigest == state[DIGEST] }
        val response = channel.fetch(channel.manifestUrl.toString(), MAX_INDEX, etag)
        if (response.code == 404) return@withLock
        if (response.code == 304) {
            require(etag != null)
            return@withLock
        }
        val digest = channelDigest(response.bytes)
        if (digest == installedDigest) return@withLock
        val signature = download("signatures/$digest.sig", SignedMirrorManifest.MAX_SIGNATURE_BYTES)
        val index = verify(response.bytes, signature, key, state)
        val proof = verifyCode(index, response.bytes, key, null)
        val packages = packages(index, state, offline = false, enableCode = proof != null)
        val snapshot = build(index, packages, proof != null)
        withContext(NonCancellable) {
            store.edit { prefs ->
                prefs.clear()
                prefs[BODY] = response.bytes
                prefs[SIGNATURE] = signature
                proof?.let { prefs[CODE_SIGNATURE] = it }
                prefs[REVISION] = index.revision
                prefs[DIGEST] = digest
                response.etag?.let { prefs[ETAG] = it }
                packages.forEach { (hash, bytes) -> prefs[byteArrayPreferencesKey(hash)] = bytes }
            }
            registry.install(snapshot)
            history = index
            installedDigest = digest
        }
    }

    private fun verify(bytes: ByteArray, signature: ByteArray, key: ByteArray, state: Preferences): Index {
        require(bytes.size in 1..MAX_INDEX)
        verifyManifestSignature(bytes, signature, key)
        val index = Json.decodeFromString<Index>(bytes.decodeToString(throwOnInvalidSequence = true))
        val last = state[REVISION] ?: 0L
        require(index.revision > last || (index.revision == last && channelDigest(bytes) == state[DIGEST]))
        index.validate(history)
        return index
    }

    private suspend fun verifyCode(index: Index, bytes: ByteArray, key: ByteArray, cached: Preferences?): ByteArray? {
        if (index.workerSha256 == null || loadCode == null) return null
        val signer = codeKey() ?: return null
        require(!signer.contentEquals(key)) { "Site code requires an independent key" }
        val proof = if (cached != null) requireNotNull(cached[CODE_SIGNATURE])
        else download("signatures/${channelDigest(bytes)}.code.sig", SignedMirrorManifest.MAX_SIGNATURE_BYTES)
        verifyManifestSignature(bytes, proof, signer)
        return proof
    }

    private suspend fun packages(
        index: Index,
        state: Preferences,
        offline: Boolean,
        enableCode: Boolean,
    ): Map<String, ByteArray> {
        val assets = linkedMapOf<String, ByteArray>()
        var remaining = 16 * 1024 * 1024
        suspend fun fetch(hash: String, extension: String, limit: Int) {
            val cap = minOf(limit, remaining)
            require(cap > 0)
            val cached = state[byteArrayPreferencesKey(hash)]
            val bytes = if (cached != null && cached.size in 1..cap && channelDigest(cached) == hash) cached
            else {
                require(!offline) { "Missing or corrupt cached package" }
                download("packages/$hash.$extension", cap).also { require(channelDigest(it) == hash) }
            }
            assets[hash] = bytes
            remaining -= bytes.size
        }
        val activeCode = index.entries.filter { it.entry != null && it.status == "active" && !index.inBase(it) }
        if (enableCode && activeCode.isNotEmpty()) {
            fetch(requireNotNull(index.workerSha256), "dex", SiteWire.MAX_WORKER)
            activeCode.forEach { fetch(requireNotNull(it.sha256), "dex", SiteWire.MAX_SITE) }
        }
        index.entries.filter { it.entry == null }.mapNotNull { it.sha256 }.distinct().forEach {
            fetch(it, "json", MAX_RULE)
        }
        return assets
    }

    private suspend fun download(path: String, limit: Int): ByteArray {
        val url = requireNotNull(channel.manifestUrl.resolve(path))
        val result = channel.fetch(url.toString(), limit)
        require(result.code == 200 && result.bytes.isNotEmpty()) { "Missing catalog asset" }
        return result.bytes
    }

    private suspend fun build(
        index: Index,
        packages: Map<String, ByteArray>,
        enableCode: Boolean,
        restoring: Boolean = false,
    ): SiteCatalog {
        val plugins = registry.builtIns.associateByTo(linkedMapOf()) { it.id }
        val entries = index.entries.filter { enableCode || it.descriptor == null }.associateBy { SiteId(it.id) }
        val worker = if (enableCode) index.workerSha256?.let(packages::get) else null
        for ((id, entry) in entries) {
            val hash = entry.sha256 ?: continue
            if (entry.entry != null) {
                val original = entry.descriptor?.let { descriptor ->
                    require(id !in plugins)
                    CatalogSite(descriptor).also { plugins[id] = it }
                } ?: plugins.getValue(id)
                if (worker == null || entry.status != "active" || index.inBase(entry)) continue
                val bundle = SiteCodeBundle(entry.entry, worker, packages.getValue(hash))
                val old = history.takeIf { installedDigest != null }
                val unchanged = old?.workerSha256 == index.workerSha256 && old?.entries?.contains(entry) == true
                if (original is CatalogSite && !restoring && !unchanged) {
                    val actual = requireNotNull(inspect)(original.descriptor, bundle)
                    require(actual == original.descriptor) { "Package descriptor differs from signed identity" }
                }
                val updated = requireNotNull(loadCode)(original, bundle)
                require(updated.descriptor == original.descriptor)
                plugins[id] = updated
                continue
            }
            val plugin = loadRule(id, packages.getValue(hash))
            require(plugin.id == id)
            plugins[id] = plugin
        }
        for ((id, entry) in entries) {
            if (entry.sha256 == null || (entry.entry != null && entry.descriptor == null)) continue
            val descriptor = plugins.getValue(id).descriptor
            val host = descriptor.defaultHost
            require(!descriptor.matchesMediaHost(channel.manifestUrl.host))
            require(registry.knownDescriptor(id)?.defaultHost?.let { it == host } != false)
            require(plugins.values.none { other ->
                other.id != id && conflicts(descriptor, other.descriptor)
            }) { "Origin belongs to another site" }
        }
        return SiteCatalog(
            plugins.values,
            entries.mapValues { states.getValue(it.value.status) },
            entries.mapValues { (_, entry) -> if (entry.entry != null && !enableCode) 0L else entry.version },
        )
    }

    private fun conflicts(a: SiteDescriptor, b: SiteDescriptor): Boolean {
        fun SiteDescriptor.origins() = allHosts + networkProfile.apiHosts + networkProfile.mediaDomains
        return a.origins().any(b::matchesMediaHost) || b.origins().any(a::matchesMediaHost)
    }

    private companion object {
        const val MAX_INDEX = 64 * 1024
        const val MAX_RULE = 4096
        val BODY = byteArrayPreferencesKey("index")
        val SIGNATURE = byteArrayPreferencesKey("signature")
        val CODE_SIGNATURE = byteArrayPreferencesKey("code_signature")
        val ETAG = stringPreferencesKey("etag")
        val REVISION = longPreferencesKey("revision")
        val DIGEST = stringPreferencesKey("digest")
    }
}
