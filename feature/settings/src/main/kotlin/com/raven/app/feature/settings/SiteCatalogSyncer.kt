package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.CatalogSite
import com.raven.app.core.network.HostPacer
import com.raven.app.core.security.SignedMirrorManifest
import com.raven.app.core.security.verifyManifestSignature
import com.raven.app.core.sitespi.SiteCatalog
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteEngines
import com.raven.app.core.sitespi.SiteRegistry
import com.raven.app.core.sitespi.SiteSource
import com.raven.app.core.sitespi.SiteStatus
import com.raven.app.core.sitespi.SiteWire
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient

private val siteSlug = Regex("[a-z0-9][a-z0-9_-]{0,39}")
private val sha256 = Regex("[0-9a-f]{64}")
private val entryName = Regex("""com\.raven\.app\.sites\.[a-z]+\.[A-Za-z0-9]+SitePlugin""")
private val states = SiteStatus.entries.associateBy { it.name.lowercase() }

/** Package engines a host may declare. Absent means the legacy Kotlin DEX engine. */
private const val KOTLIN_DEX = SiteEngines.KOTLIN_DEX
private val ENGINES = SiteEngines.ALL

@Serializable
private data class CatalogEntry(
    val id: String,
    val status: String,
    val version: Long = 0,
    val sha256: String? = null,
    val entry: String? = null,
    val descriptor: SiteDescriptor? = null,
    /** Minimum host version code that can run this package. Null means any host. */
    val minHostVersion: Long? = null,
    /** Declared execution engine. Null keeps the legacy Kotlin DEX engine. */
    val engine: String? = null,
) {
    fun checkUpgrade(old: CatalogEntry, signedOrigins: Boolean) {
        require(old.status != "retired" || status == old.status)
        require(signedOrigins && descriptor != null || descriptor?.defaultHost == old.descriptor?.defaultHost)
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
        require(schemaVersion in 1..3 && revision > 0 && entries.size <= 128)
        require(previous?.schemaVersion != 3 || schemaVersion == 3)
        require((schemaVersion >= 2) == (workerSha256 != null))
        require((schemaVersion >= 2) == entries.any { it.entry != null })
        workerSha256?.let { require(sha256.matches(it)) }
        val byId = entries.associateBy { it.id }
        require(entries.size == byId.size)
        for (entry in entries) {
            require(siteSlug.matches(entry.id) && entry.status in states)
            entry.entry?.let { require(entryName.matches(it) && entry.version > 0) }
            entry.descriptor?.let { require(entry.entry != null && it.id.value == entry.id) }
            require(if (entry.sha256 == null) entry.version == 0L else entry.version > 0 && sha256.matches(entry.sha256))
            entry.minHostVersion?.let { require(it > 0) { "minHostVersion must be positive" } }
            entry.engine?.let { require(it in ENGINES) { "Unknown package engine: $it" } }
        }
        // An incomplete upload must never be interpreted as removal or reactivation.
        previous?.entries?.forEach { old -> requireNotNull(byId[old.id]).checkUpgrade(old, schemaVersion == 3) }
    }
}

/** The package this host last accepted for one site, with the identity it was accepted under. */
@Serializable
private data class AcceptedPackage(
    val hash: String,
    val version: Long,
    val engine: String,
    val status: String,
    val host: String,
    val capabilities: List<String>,
    /** Plugin class for an executable package, null for a declarative rule package. */
    val entry: String? = null,
) {
    /** The package extension the channel serves this package under. */
    val extension: String get() = if (entry == null) "json" else "dex"
}

class SiteCodeBundle(
    val entry: String,
    val worker: ByteArray,
    val site: ByteArray,
    val ownsOrigins: Boolean = false,
)

data class SiteCatalogEndpoints(
    val legacyFallback: String? = null,
    val signed: String? = null,
    val signedFallback: String? = null,
) {
    internal companion object {
        fun defaults(primary: String, codeEnabled: Boolean): SiteCatalogEndpoints =
            if (primary != "$GITHUB_SITE_ROOT/index.json") SiteCatalogEndpoints()
            else SiteCatalogEndpoints(
                legacyFallback = "$VPS_SITE_ROOT/index.json",
                signed = "$GITHUB_SITE_ROOT/v3/index.json".takeIf { codeEnabled },
                signedFallback = "$VPS_SITE_ROOT/v3/index.json".takeIf { codeEnabled },
            )
    }
}

/** One DataStore transaction publishes the signed index and all locally enabled packages. */
class SiteCatalogSyncer(
    client: RavenHttpClient,
    pacer: HostPacer,
    private val store: DataStore<Preferences>,
    private val registry: SiteRegistry,
    private val publicKey: () -> ByteArray?,
    private val loadRule: (SiteId, ByteArray) -> SitePlugin,
    endpoint: String = "$GITHUB_SITE_ROOT/index.json",
    private val codeKey: () -> ByteArray? = { null },
    private val loadCode: ((SitePlugin, SiteCodeBundle) -> SitePlugin)? = null,
    private val inspect: (suspend (SiteDescriptor, SiteCodeBundle) -> SiteDescriptor)? = null,
    baseIndex: (() -> String)? = null,
    endpoints: SiteCatalogEndpoints = SiteCatalogEndpoints.defaults(endpoint, loadCode != null && inspect != null),
    private val hostVersion: Long = Long.MAX_VALUE,
    private val supportedEngines: Set<String> = ENGINES,
    /** Loader for rules interpreted by the Rust core. Absent until that interpreter lands. */
    private val loadRustRule: ((SiteId, ByteArray) -> SitePlugin)? = null,
) {
    /**
     * A package the host cannot run is refused, never half-applied. A package that declares the
     * Rust engine also needs a Rust rule loader: without one it must not fall back to the Kotlin
     * loader, because that would reintroduce Kotlin business logic through an update.
     */
    private fun CatalogEntry.supportedByHost(): Boolean {
        val required = minHostVersion ?: 0L
        val declared = engine ?: KOTLIN_DEX
        if (required > hostVersion || declared !in supportedEngines) return false
        return declared != SiteEngines.RUST_RULES || loadRustRule != null
    }
    // Compare only after signature checks. A changed worker invalidates all baseline matches.
    private val baseline by lazy { baseIndex?.invoke()?.let { Json.decodeFromString<Index>(it) } }

    private fun Index.inBase(row: CatalogEntry): Boolean {
        val base = baseline ?: return false
        return row.descriptor == null && workerSha256 == base.workerSha256 && row in base.entries
    }

    private val sources = SiteSources(client, pacer, endpoints.signed, endpoint, endpoints.signedFallback, endpoints.legacyFallback)
    private val originEndpoints = listOfNotNull(endpoints.signed, endpoints.signedFallback).toSet()
    private val lock = Mutex()
    // The signed history survives a missing package. Only a complete snapshot can use HTTP 304.
    private var history: Index? = null
    private var installedDigest: String? = null
    // Site id to "hash|version|engine" for the package this host last accepted, so a package the
    // host refuses later keeps its previous trusted resolution across a process restart.
    private var accepted: Map<String, AcceptedPackage> = emptyMap()

    suspend fun restore() = lock.withLock {
        val cached = store.data.first()
        val bytes = cached[BODY] ?: return@withLock
        val key = publicKey() ?: return@withLock
        val index = verify(bytes, requireNotNull(cached[SIGNATURE]), key, cached)
        history = index
        accepted = decodeAccepted(cached[ACCEPTED])
        try {
            val proof = verifyCode(index, bytes, key) { requireNotNull(cached[CODE_SIGNATURE]) }
            val packages = packages(index, cached, proof != null) { _, _ -> throw IllegalArgumentException("Missing or corrupt cached package") }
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
        sources.firstAvailable { channel -> prepareRefresh(channel, key, state) }?.invoke()
        Unit
    }

    private suspend fun prepareRefresh(
        channel: SignedChannel,
        key: ByteArray,
        state: Preferences,
    ): (suspend () -> Unit)? {
        // The accepted package list survives a refresh, so a refused update can roll back to it.
        accepted = decodeAccepted(state[ACCEPTED])
        val endpoint = channel.manifestUrl.toString()
        if (history?.schemaVersion == 3 && endpoint !in originEndpoints) return null
        val etag = state[ETAG].takeIf {
            endpoint == state[ETAG_SOURCE] && installedDigest != null && installedDigest == state[DIGEST]
        }
        val response = channel.fetch(endpoint, MAX_INDEX, etag)
        if (response.code == 404) return null
        if (response.code == 304) {
            require(etag != null)
            return {}
        }
        val digest = channelDigest(response.bytes)
        if (digest == installedDigest) return {
            store.edit { prefs -> saveEtag(prefs, endpoint, response.etag) }
        }
        val signature = channel.download("signatures/$digest.sig", SignedMirrorManifest.MAX_SIGNATURE_BYTES)
        val index = verify(response.bytes, signature, key, state)
        require((index.schemaVersion == 3) == (channel.manifestUrl.toString() in originEndpoints))
        val proof = verifyCode(index, response.bytes, key) { path -> channel.download(path, SignedMirrorManifest.MAX_SIGNATURE_BYTES) }
        val packages = packages(index, state, proof != null) { path, cap -> channel.download(path, cap) }
        val snapshot = build(index, packages, proof != null)
        return {
            withContext(NonCancellable) {
                store.edit { prefs ->
                    prefs.clear()
                    prefs[BODY] = response.bytes
                    prefs[SIGNATURE] = signature
                    proof?.let { prefs[CODE_SIGNATURE] = it }
                    prefs[REVISION] = index.revision
                    prefs[DIGEST] = digest
                    prefs[ACCEPTED] = Json.encodeToString(accepted)
                    saveEtag(prefs, endpoint, response.etag)
                    packages.forEach { (hash, bytes) -> prefs[byteArrayPreferencesKey(hash)] = bytes }
                    // Keep the package this host last accepted so a refused update can roll back
                    // to it after a restart.
                    accepted.values.map { it.hash }.distinct()
                        .forEach { hash ->
                            if (hash in packages) return@forEach
                            val cached = state[byteArrayPreferencesKey(hash)]
                            if (cached != null) prefs[byteArrayPreferencesKey(hash)] = cached
                        }
                }
                registry.install(snapshot)
                history = index
                installedDigest = digest
            }
        }
    }

    private fun decodeAccepted(text: String?): Map<String, AcceptedPackage> =
        text?.let { runCatching { Json.decodeFromString<Map<String, AcceptedPackage>>(it) }.getOrNull() }
            ?: emptyMap()

    private fun saveEtag(prefs: MutablePreferences, endpoint: String, etag: String?) {
        if (etag == null) {
            prefs.remove(ETAG)
            prefs.remove(ETAG_SOURCE)
        } else {
            prefs[ETAG] = etag
            prefs[ETAG_SOURCE] = endpoint
        }
    }

    private fun verify(bytes: ByteArray, signature: ByteArray, key: ByteArray, state: Preferences): Index {
        require(bytes.size in 1..MAX_INDEX)
        verifyManifestSignature(bytes, signature, key)
        val index = Json.decodeFromString<Index>(bytes.decodeToString(throwOnInvalidSequence = true))
        val last = state[REVISION] ?: 0L
        require(index.revision > last || (index.revision == last && channelDigest(bytes) == state[DIGEST]))
        index.validate(history)
        // A package may never go back to an older version than the one this host already
        // accepted. The check uses the persisted acceptance, so it also holds after a restart.
        index.entries.filter { it.sha256 != null }.forEach { entry ->
            val prior = accepted[entry.id]
            if (prior != null) {
                require(entry.version >= prior.version) { "Site package version must not go backwards" }
            }
        }
        return index
    }

    private suspend fun verifyCode(
        index: Index,
        bytes: ByteArray,
        key: ByteArray,
        signature: suspend (String) -> ByteArray,
    ): ByteArray? {
        require(index.schemaVersion != 3 || loadCode != null && inspect != null)
        if (index.workerSha256 == null || loadCode == null) return null
        val signer = codeKey()
        require(index.schemaVersion != 3 || signer != null)
        signer ?: return null
        require(!signer.contentEquals(key)) { "Site code requires an independent key" }
        val proof = signature("signatures/${channelDigest(bytes)}.code.sig")
        verifyManifestSignature(bytes, proof, signer)
        return proof
    }

    private suspend fun packages(
        index: Index,
        state: Preferences,
        enableCode: Boolean,
        download: suspend (String, Int) -> ByteArray,
    ): Map<String, ByteArray> {
        val assets = linkedMapOf<String, ByteArray>()
        var remaining = 16 * 1024 * 1024
        suspend fun fetch(hash: String, extension: String, limit: Int) {
            val cap = minOf(limit, remaining)
            require(cap > 0)
            val cached = state[byteArrayPreferencesKey(hash)]
            val bytes = if (cached != null && cached.size in 1..cap && channelDigest(cached) == hash) cached
            else download("packages/$hash.$extension", cap).also { require(channelDigest(it) == hash) }
            assets[hash] = bytes
            remaining -= bytes.size
        }
        val builtIns = registry.builtIns.mapTo(mutableSetOf()) { it.id }
        val activeCode = index.entries.filter { entry ->
            entry.entry != null && entry.status == "active" && !index.inBase(entry) &&
                entry.supportedByHost() &&
                SiteId(entry.id) !in SiteId.FROZEN &&
                (SiteId(entry.id) in builtIns || entry.descriptor != null)
        }
        if (enableCode && activeCode.isNotEmpty()) {
            fetch(requireNotNull(index.workerSha256), "dex", SiteWire.MAX_WORKER)
            activeCode.forEach { fetch(requireNotNull(it.sha256), "dex", SiteWire.MAX_SITE) }
        }
        index.entries.filter { it.entry == null && it.supportedByHost() }.mapNotNull { it.sha256 }.distinct().forEach {
            fetch(it, "json", MAX_RULE)
        }
        // The package this host last accepted may still be needed when a newer entry is refused.
        accepted.values.distinctBy { it.hash }.forEach { accepted ->
            val hash = accepted.hash
            if (hash in assets) return@forEach
            val cap = if (accepted.entry == null) MAX_RULE else SiteWire.MAX_SITE
            val cached = state[byteArrayPreferencesKey(hash)]
            if (cached != null && cached.size in 1..cap && channelDigest(cached) == hash) {
                assets[hash] = cached
                remaining -= cached.size
            }
        }
        return assets
    }

    private suspend fun SignedChannel.download(path: String, limit: Int): ByteArray {
        val url = requireNotNull(manifestUrl.resolve(path))
        val result = fetch(url.toString(), limit)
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
        val previous = registry.catalog.value
        val resolvedSources = registry.builtIns.associate { it.id to SiteSource("base", 0L, null, KOTLIN_DEX) }
            .toMutableMap()
        val versions = mutableMapOf<SiteId, Long>()
        val statuses = mutableMapOf<SiteId, SiteStatus>()
        val entries = index.entries
            .filter { enableCode || it.descriptor == null }
            .filter { it.supportedByHost() }
            .associateBy { SiteId(it.id) }
        // A package this host cannot run keeps the previously resolved implementation and state.
        for (refused in index.entries.filter { (enableCode || it.descriptor == null) && !it.supportedByHost() }) {
            val id = SiteId(refused.id)
            // A status change comes from the signed manifest and must not be blocked by the host
            // gate: a site the operator took down stays down even when its package is refused.
            statuses[id] = states.getValue(refused.status)
            val acceptedPackage = accepted[id.value]
            if (acceptedPackage != null && acceptedPackage.verifiedAgainst(refused)) {
                val acceptedBytes = packages[acceptedPackage.hash]
                val restored = if (acceptedBytes == null) {
                    null
                } else if (acceptedPackage.entry == null) {
                    runCatching { loadRule(id, acceptedBytes) }.getOrNull()
                } else {
                    // An executable package needs its worker and the host implementation to wrap.
                    val workerBytes = index.workerSha256?.let { hash -> packages[hash] }
                    val original = registry.record(id)
                    if (workerBytes == null || original == null) {
                        null
                    } else {
                        val bundle = SiteCodeBundle(
                            acceptedPackage.entry,
                            workerBytes,
                            acceptedBytes,
                            false,
                        )
                        runCatching { requireNotNull(loadCode)(original, bundle) }.getOrNull()
                    }
                }
                if (restored != null && restored.descriptor.matchesAccepted(acceptedPackage)) {
                    plugins[id] = restored
                    versions[id] = acceptedPackage.version
                    resolvedSources[id] = SiteSource(
                        "update",
                        acceptedPackage.version,
                        acceptedPackage.hash,
                        acceptedPackage.engine,
                    )
                    continue
                }
            }
            val kept = registry.record(id) ?: continue
            plugins[id] = kept
            // The kept implementation decides the version: a base implementation is version 0.
            versions[id] = previous.sources[id]?.version ?: 0L
            previous.sources[id]?.let { resolvedSources[id] = it }
        }
        val worker = if (enableCode) index.workerSha256?.let(packages::get) else null
        val signedOrigins = if (index.schemaVersion == 3) {
            entries.filterValues { it.descriptor != null }.keys
        } else emptySet()
        for ((id, entry) in entries) {
            val hash = entry.sha256 ?: continue
            val existing = plugins[id]
            if (id.isFrozen) {
                // A frozen site keeps the implementation shipped in the base package: it is never
                // replaced by a signed identity and never fetched as an executable package.
                continue
            }
            if (entry.entry != null) {
                val original = entry.descriptor?.let { descriptor ->
                    codeIdentity(descriptor, existing, id in signedOrigins).also { plugins[id] = it }
                } ?: existing
                if (original == null) {
                    // A delisted site keeps its signed identity but ships no implementation any more.
                    require(id.isRetired) { "Unknown native site identity: ${id.value}" }
                    continue
                }
                if (worker == null || entry.status != "active" || index.inBase(entry)) continue
                val bundle = SiteCodeBundle(entry.entry, worker, packages.getValue(hash), id in signedOrigins)
                plugins[id] = loadVerifiedCode(index, entry, original, bundle, restoring)
                val codeEngine = entry.engine ?: KOTLIN_DEX
                resolvedSources[id] = SiteSource("update", entry.version, hash, codeEngine)
                accepted = accepted + (
                    id.value to AcceptedPackage(
                        hash = hash,
                        version = entry.version,
                        engine = codeEngine,
                        status = entry.status,
                        host = plugins.getValue(id).descriptor.defaultHost,
                        capabilities = plugins.getValue(id).descriptor.capabilities.map { it.name },
                        entry = entry.entry,
                    )
                    )
                continue
            }
            val declaredEngine = entry.engine ?: KOTLIN_DEX
            val plugin = if (declaredEngine == SiteEngines.RUST_RULES) {
                requireNotNull(loadRustRule)(id, packages.getValue(hash))
            } else {
                loadRule(id, packages.getValue(hash))
            }
            require(plugin.id == id)
            plugins[id] = plugin
            val engine = entry.engine ?: KOTLIN_DEX
            resolvedSources[id] = SiteSource("update", entry.version, hash, engine)
            accepted = accepted + (
                id.value to AcceptedPackage(
                    hash = hash,
                    version = entry.version,
                    engine = engine,
                    status = entry.status,
                    host = plugin.descriptor.defaultHost,
                    capabilities = plugin.descriptor.capabilities.map { it.name },
                )
                )
        }
        for ((id, entry) in entries) {
            if (entry.sha256 == null || (entry.entry != null && entry.descriptor == null)) continue
            val descriptor = plugins.getValue(id).descriptor
            val host = descriptor.defaultHost
            require(sources.hosts.none(descriptor::matchesMediaHost))
            require(id in signedOrigins || registry.knownDescriptor(id)?.defaultHost?.let { it == host } != false)
            require(plugins.values.none { other ->
                other.id != id && conflicts(descriptor, other.descriptor)
            }) { "Origin belongs to another site" }
        }
        val installed = plugins.keys
        for ((id, entry) in entries) {
            if (id !in installed) continue
            statuses[id] = states.getValue(entry.status)
            versions[id] = if (entry.entry != null && !enableCode) 0L else entry.version
        }
        return SiteCatalog(
            plugins.values,
            statuses,
            versions,
            signedOrigins,
            resolvedSources.filterKeys { it in installed },
        )
    }

    /** The signed entry must still be active, at least the accepted version, and keep the identity. */
    private fun AcceptedPackage.verifiedAgainst(entry: CatalogEntry): Boolean {
        if (entry.status != status || entry.status != "active") return false
        if (entry.sha256 == null || entry.version < version) return false
        val signed = entry.descriptor ?: return true
        return signed.defaultHost == host &&
            signed.capabilities.map { it.name }.toSet() == capabilities.toSet()
    }

    private fun SiteDescriptor.matchesAccepted(accepted: AcceptedPackage): Boolean =
        defaultHost == accepted.host &&
            capabilities.map { it.name }.toSet() == accepted.capabilities.toSet()

    private fun codeIdentity(descriptor: SiteDescriptor, existing: SitePlugin?, signedOrigins: Boolean): CatalogSite {
        if (!signedOrigins) {
            require(existing == null)
            return CatalogSite(descriptor)
        }
        require(existing == null || existing.authProvider == AuthProvider.None)
        require(existing == null || existing.descriptor.capabilities.none { it.requiresAccountAuthority() })
        return CatalogSite.withSignedOrigins(descriptor)
    }

    private suspend fun loadVerifiedCode(
        index: Index,
        entry: CatalogEntry,
        original: SitePlugin,
        bundle: SiteCodeBundle,
        restoring: Boolean,
    ): SitePlugin {
        val old = history.takeIf { installedDigest != null }
        val unchanged = old?.schemaVersion == index.schemaVersion &&
            old.workerSha256 == index.workerSha256 && entry in old.entries
        if (original is CatalogSite && !restoring && !unchanged) {
            val actual = requireNotNull(inspect)(original.descriptor, bundle)
            require(actual == original.descriptor) { "Package descriptor differs from signed identity" }
        }
        return requireNotNull(loadCode)(original, bundle).also { require(it.descriptor == original.descriptor) }
    }

    private fun SiteCapability.requiresAccountAuthority() =
        this in setOf(
            SiteCapability.AUTH, SiteCapability.COOKIE_IMPORT,
            SiteCapability.AGE_CONFIRMATION,
        )

    private fun conflicts(a: SiteDescriptor, b: SiteDescriptor): Boolean {
        fun SiteDescriptor.origins() = allHosts + networkProfile.apiHosts + networkProfile.mediaDomains
        return a.origins().any(b::matchesMediaHost) || b.origins().any(a::matchesMediaHost)
    }

    private companion object {
        const val MAX_INDEX = 64 * 1024
        const val MAX_RULE = 64 * 1024
        val BODY = byteArrayPreferencesKey("index")
        val SIGNATURE = byteArrayPreferencesKey("signature")
        val CODE_SIGNATURE = byteArrayPreferencesKey("code_signature")
        val ETAG = stringPreferencesKey("etag")
        val ETAG_SOURCE = stringPreferencesKey("etag_source")
        val REVISION = longPreferencesKey("revision")
        val DIGEST = stringPreferencesKey("digest")
        val ACCEPTED = stringPreferencesKey("accepted")
    }
}
