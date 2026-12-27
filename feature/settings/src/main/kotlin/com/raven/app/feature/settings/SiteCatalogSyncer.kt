package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AccountReadMenu
import com.raven.app.core.sitespi.AccountReadPlugin
import com.raven.app.core.sitespi.DirectorySource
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import com.raven.app.core.network.RavenHttpClient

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
)

@Serializable
private data class Index(
    val schemaVersion: Int,
    val revision: Long,
    val entries: List<CatalogEntry>,
    val workerSha256: String? = null,
)

private enum class Action { IGNORE, BASE, IDENTITY, RULE, CODE, UNCHANGED, ROLLBACK }

private data class Plan(
    val index: Index,
    val digest: String,
    val actions: Map<CatalogEntry, Action>,
    val selected: Map<String, AcceptedPackage>,
    val assets: List<CatalogAsset>,
    val signer: ByteArray?,
    val writeRequest: RustParsers.Packet.() -> Unit,
)

private data class CatalogAsset(val hash: String, val extension: String, val limit: Int, val offline: Boolean)

@Serializable
private data class LoadedIdentity(val host: String, val capabilities: List<String>)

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
    val manifest: String? = null,
    val workerSha256: String? = null,
    val minHostVersion: Long? = null,
)

class SiteCodeBundle(
    val entry: String,
    val worker: ByteArray,
    val site: ByteArray,
    val ownsOrigins: Boolean = false,
)

internal fun SitePlugin.withPublicChannels(channels: List<SiteSectionSpec>): SitePlugin {
    val locked = (descriptor.sections + directorySource?.directorySections().orEmpty())
        .filter { it.requiresAuth || it.accountList != null }.distinctBy { it.id }
    val sections = channels + locked
    require(channels.size <= 256 && sections.distinctBy { it.id }.size == sections.size)
    require(channels.all {
        !it.requiresAuth && it.accountList == null && it.id.isNotBlank() && it.id.length <= 256 &&
            it.title.isNotBlank() && it.title.length <= 256 &&
            (it.mediaKind == null || it.mediaKind in descriptor.supportedKinds)
    })
    val updated = descriptor.copy(
        sections = sections,
        capabilities = if (sections.any { it.isDirectory }) descriptor.capabilities + SiteCapability.DIRECTORY
            else descriptor.capabilities,
    )
    return object : SitePlugin by this {
        override val descriptor = updated
        override val directorySource = this@withPublicChannels.directorySource?.let { original ->
            object : DirectorySource by original {
                override fun directorySections() = sections.filter { it.isDirectory }
            }
        }
    }
}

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
    private val inspectAccountMenu: (suspend (SiteDescriptor, SiteCodeBundle) -> AccountReadMenu?)? = null,
    private val inspectChannels: (suspend (SiteDescriptor, SiteCodeBundle) -> Map<String, List<SiteSectionSpec>>)? = null,
) {
    // Compare only after signature checks. A changed worker invalidates all baseline matches.
    private val baseline by lazy { baseIndex?.invoke()?.let { Json.decodeFromString<Index>(it) } }

    private val sources = SiteSources(client, pacer, endpoints.signed, endpoint, endpoints.signedFallback, endpoints.legacyFallback)
    private val originEndpoints = listOfNotNull(endpoints.signed, endpoints.signedFallback).toSet()
    private val lock = Mutex()
    // The signed history survives a missing package. Only a complete snapshot can use HTTP 304.
    private var history: Index? = null
    private var installedDigest: String? = null

    suspend fun restore() = lock.withLock {
        // Only a fully revalidated snapshot may authorize the next conditional request.
        installedDigest = null
        val cached = store.data.first()
        val bytes = cached[BODY] ?: return@withLock
        val key = publicKey() ?: return@withLock
        val digest = channelDigest(bytes)
        require(cached[DIGEST] == digest) { "Cached catalog digest mismatch" }
        val plan = plan(bytes, requireNotNull(cached[SIGNATURE]), key, cached, digest)
        val index = plan.index
        require(index.revision == cached[REVISION]) { "Cached catalog revision mismatch" }
        history = index
        try {
            verifyCode(plan, bytes, key) { requireNotNull(cached[CODE_SIGNATURE]) }
            val packages = packages(plan, cached, key) { _, _ -> throw IllegalArgumentException("Missing or corrupt cached package") }
            val snapshot = build(plan, packages, restoring = true)
            commit(plan, packages, snapshot, store.data.first())
            registry.install(snapshot)
            installedDigest = digest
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
        // A fresh syncer may refresh before restore. Revalidate signed history before diffing.
        if (state[DIGEST] != installedDigest || history == null) state[BODY]?.let { previous ->
            require(channelDigest(previous) == state[DIGEST])
            history = verifiedIndex(previous, requireNotNull(state[SIGNATURE]), key)
        }
        sources.firstAvailable { channel -> prepareRefresh(channel, key, state) }?.invoke()
        Unit
    }

    private suspend fun prepareRefresh(
        channel: SignedChannel,
        key: ByteArray,
        state: Preferences,
    ): (suspend () -> Unit)? {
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
        if (digest == installedDigest && digest == state[DIGEST]) return {
            store.edit { prefs -> if (prefs[DIGEST] == digest) saveEtag(prefs, endpoint, response.etag) }
        }
        val signature = channel.download("signatures/$digest.sig", SignedMirrorManifest.MAX_SIGNATURE_BYTES)
        val plan = plan(response.bytes, signature, key, state, digest)
        val index = plan.index
        require((index.schemaVersion == 3) == (endpoint in originEndpoints))
        val proof = verifyCode(plan, response.bytes, key) { path -> channel.download(path, SignedMirrorManifest.MAX_SIGNATURE_BYTES) }
        val packages = packages(plan, state, key) { path, cap -> channel.download(path, cap) }
        val snapshot = build(plan, packages)
        return {
            withContext(NonCancellable) {
                store.edit { prefs ->
                    val accepted = commit(plan, packages, snapshot, prefs)
                    prefs.clear()
                    prefs[BODY] = response.bytes
                    prefs[SIGNATURE] = signature
                    proof?.let { prefs[CODE_SIGNATURE] = it }
                    prefs[REVISION] = index.revision
                    prefs[DIGEST] = digest
                    prefs[ACCEPTED] = accepted
                    saveEtag(prefs, endpoint, response.etag)
                    packages.forEach { (hash, bytes) -> prefs[byteArrayPreferencesKey(hash)] = bytes }
                }
                registry.install(snapshot)
                history = index
                installedDigest = digest
            }
        }
    }

    private fun saveEtag(prefs: MutablePreferences, endpoint: String, etag: String?) {
        if (etag == null) {
            prefs.remove(ETAG)
            prefs.remove(ETAG_SOURCE)
        } else {
            prefs[ETAG] = etag
            prefs[ETAG_SOURCE] = endpoint
        }
    }

    private fun verifiedIndex(bytes: ByteArray, signature: ByteArray, key: ByteArray): Index {
        require(bytes.size in 1..MAX_INDEX)
        verifyManifestSignature(bytes, signature, key)
        return Json.decodeFromString<Index>(bytes.decodeToString(throwOnInvalidSequence = true))
    }

    private fun plan(bytes: ByteArray, signature: ByteArray, key: ByteArray, state: Preferences, digest: String): Plan {
        val index = verifiedIndex(bytes, signature, key)
        val signer = if (index.workerSha256 != null && loadCode != null) codeKey() else null
        val engines = if (loadRustRule != null) supportedEngines else supportedEngines - SiteEngines.RUST_RULES
        // Both calls use the same immutable inputs, including the history prior to restore.
        val prior = history
        val installed = installedDigest != null && state[DIGEST] == installedDigest
        val request: RustParsers.Packet.() -> Unit = {
            text(Json.encodeToString(index))
            text(Json.encodeToString(prior))
            text(Json.encodeToString(baseline))
            text(state[ACCEPTED] ?: "{}")
            long(hostVersion)
            strings(engines)
            strings((SiteId.RETIRED_HOSTS.keys + SiteId.FROZEN).map { it.value })
            flag(signer != null)
            flag(installed)
            long(state[REVISION] ?: 0L)
            flag(digest == state[DIGEST])
            text(state[DIGEST].orEmpty())
            text(digest)
        }
        val (plan, error) = requireNotNull(RustParsers.request(653, request) {
            if (!flag()) return@request null to text()
            val actions = index.entries.associateWith { Action.valueOf(text()) }
            val selected = Json.decodeFromString<Map<String, AcceptedPackage>>(text())
            val assets = List(count(16)) { CatalogAsset(text(), text(), int(), flag()) }
            Plan(index, digest, actions, selected, assets, signer, request) to null
        }) { "Invalid catalog plan" }
        return requireNotNull(plan) { error.orEmpty() }
    }

    private fun commit(
        plan: Plan,
        packages: Map<String, ByteArray>,
        snapshot: SiteCatalog,
        current: Preferences,
    ): String {
        val identities = plan.selected.keys.associateWith { id ->
            val descriptor = snapshot.identities.getValue(SiteId(id))
            LoadedIdentity(descriptor.defaultHost, descriptor.capabilities.map { it.name })
        }
        val (accepted, result) = requireNotNull(RustParsers.request(655, {
            plan.writeRequest(this)
            long(current[REVISION] ?: 0L)
            text(current[DIGEST].orEmpty())
            text(Json.encodeToString(identities))
            int(packages.size)
            packages.forEach { (name, content) ->
                text(name)
                int(content.size)
                // A loader can retain or mutate its input. Recheck the actual bytes before publish.
                text(channelDigest(content))
            }
        }) { flag() to text() }) { "Invalid catalog commit" }
        require(accepted) { result }
        return result
    }

    private suspend fun verifyCode(
        plan: Plan,
        bytes: ByteArray,
        key: ByteArray,
        signature: suspend (String) -> ByteArray,
    ): ByteArray? {
        require(plan.index.schemaVersion != 3 || plan.signer != null && inspect != null)
        val signer = plan.signer ?: return null
        require(!signer.contentEquals(key)) { "Site code requires an independent key" }
        val proof = signature("signatures/${plan.digest}.code.sig")
        verifyManifestSignature(bytes, proof, signer)
        return proof
    }

    private suspend fun packages(
        plan: Plan,
        state: Preferences,
        key: ByteArray,
        download: suspend (String, Int) -> ByteArray,
    ): Map<String, ByteArray> {
        val assets = linkedMapOf<String, ByteArray>()
        var remaining = 16 * 1024 * 1024
        // Verify each retained generation once, before exposing a package to a loader.
        val rollback = plan.selected.filterValues { it.manifest != plan.digest }
        for (generation in rollback.entries.groupBy { it.value.manifest }) {
            val digest = requireNotNull(generation.key)
            fun retain(field: Preferences.Key<ByteArray>): ByteArray {
                val name = "rollback/$digest/${field.name}"
                val source = if (digest == state[DIGEST]) field else byteArrayPreferencesKey(name)
                val bytes = requireNotNull(state[source])
                remaining -= bytes.size
                require(remaining >= 0)
                assets[name] = bytes
                return bytes
            }
            val body = retain(BODY)
            require(channelDigest(body) == digest)
            val prior = verifiedIndex(body, retain(SIGNATURE), key)
            if (prior.workerSha256 != null && plan.signer != null) {
                verifyManifestSignature(body, retain(CODE_SIGNATURE), plan.signer)
            }
            val selected = generation.value.associate { it.key to it.value }
            require(RustParsers.request(654, {
                text(Json.encodeToString(prior))
                text(Json.encodeToString(plan.index))
                text(digest)
                text(Json.encodeToString(selected))
            }) { flag() } == true) { "Invalid signed rollback package" }
        }
        for ((hash, extension, limit, offline) in plan.assets) {
            val cap = minOf(limit, remaining)
            require(cap > 0)
            val cached = state[byteArrayPreferencesKey(hash)]
            val bytes = if (cached != null && cached.size in 1..cap && channelDigest(cached) == hash) cached
            else {
                require(!offline) { "Missing or corrupt rollback package" }
                download("packages/$hash.$extension", cap).also { require(channelDigest(it) == hash) }
            }
            assets[hash] = bytes
            remaining -= bytes.size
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
        plan: Plan,
        packages: Map<String, ByteArray>,
        restoring: Boolean = false,
    ): SiteCatalog {
        val plugins = registry.builtIns.associateByTo(linkedMapOf()) { it.id }
        val resolvedSources = registry.builtIns.associate { it.id to SiteSource("base", 0L, null, KOTLIN_DEX) }
            .toMutableMap()
        val versions = mutableMapOf<SiteId, Long>()
        val statuses = mutableMapOf<SiteId, SiteStatus>()
        val signedOrigins = mutableSetOf<SiteId>()
        val checkOrigins = mutableSetOf<SiteId>()
        val menus = mutableMapOf<String, Map<String, List<SiteSectionSpec>>>()
        for ((row, action) in plan.actions) {
            if (action == Action.IGNORE) continue
            val id = SiteId(row.id)
            val ownsOrigins = plan.index.schemaVersion == 3 && row.descriptor != null && action != Action.BASE
            if (ownsOrigins) signedOrigins += id
            val existing = plugins[id]
            if (row.descriptor != null && action != Action.BASE) {
                plugins[id] = codeIdentity(row.descriptor, existing, ownsOrigins)
                checkOrigins += id
            }
            if (action == Action.BASE && existing == null) continue
            statuses[id] = states.getValue(row.status)
            versions[id] = if (action == Action.BASE) 0L else row.version
            if (action == Action.BASE || action == Action.IDENTITY) continue

            val selected = plan.selected.getValue(row.id)
            val hash = selected.hash
            val engine = selected.engine
            val entry = selected.entry
            val bytes = packages.getValue(hash)
            val plugin = if (entry == null) {
                checkOrigins += id
                if (engine == SiteEngines.RUST_RULES) requireNotNull(loadRustRule)(id, bytes) else loadRule(id, bytes)
            } else {
                val original = requireNotNull(plugins[id]) { "Unknown native site identity: ${id.value}" }
                val worker = packages.getValue(requireNotNull(selected.workerSha256))
                val bundle = SiteCodeBundle(entry, worker, bytes, ownsOrigins)
                if (original is CatalogSite && !restoring && action != Action.UNCHANGED) {
                    val actual = requireNotNull(inspect)(original.descriptor, bundle)
                    require(actual == original.descriptor) { "Package descriptor differs from signed identity" }
                }
                // A signed origin change must never inherit an adapter for another host.
                val adapter = existing?.takeIf { ownsOrigins && it.descriptor == original.descriptor } ?: original
                val supportsMenus = row.descriptor == null && (selected.minHostVersion ?: 0) >= 61 && !adapter.requiresHostAdapter
                val channels = if (supportsMenus && inspectChannels != null) {
                    menus.getOrPut(requireNotNull(selected.workerSha256)) {
                        inspectChannels(original.descriptor, bundle)
                    }[id.value]
                } else null
                val accountHost = if (supportsMenus && adapter is AccountReadPlugin && inspectAccountMenu != null) {
                    // A removed private alias must not become a public channel in the same update.
                    val reserved = adapter.descriptor.sections.filter { it.requiresAuth }.map { it.id }.toSet()
                    require(channels.orEmpty().none { it.id in reserved })
                    inspectAccountMenu(original.descriptor, bundle)?.let(adapter::withMenu) ?: adapter
                } else adapter
                val host = channels?.let(accountHost::withPublicChannels) ?: accountHost
                requireNotNull(loadCode)(host, bundle).also { require(it.descriptor == host.descriptor) }
            }
            require(plugin.id == id)
            versions[id] = selected.version
            plugins[id] = plugin
            resolvedSources[id] = SiteSource("update", selected.version, hash, engine)
        }
        for (id in checkOrigins) {
            val descriptor = plugins.getValue(id).descriptor
            val host = descriptor.defaultHost
            require(sources.hosts.none(descriptor::matchesMediaHost))
            require(id in signedOrigins || registry.knownDescriptor(id)?.defaultHost?.let { it == host } != false)
            require(plugins.values.none { other ->
                other.id != id && conflicts(descriptor, other.descriptor)
            }) { "Origin belongs to another site" }
        }
        return SiteCatalog(plugins.values, statuses, versions, signedOrigins, resolvedSources)
    }

    private fun codeIdentity(descriptor: SiteDescriptor, existing: SitePlugin?, signedOrigins: Boolean): CatalogSite {
        if (!signedOrigins) {
            require(existing == null)
            return CatalogSite(descriptor)
        }
        require(existing == null || existing.authProvider == AuthProvider.None)
        require(existing == null || existing.descriptor.capabilities.none { it.requiresAccountAuthority() })
        return CatalogSite.withSignedOrigins(descriptor)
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
