package com.raven.app.core.sitespi

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class SiteStatus { ACTIVE, MAINTENANCE, DISABLED, RETIRED }

/** Execution engines a signed package may declare. */
object SiteEngines {
    const val KOTLIN_DEX = "kotlin-dex"
    const val RUST_RULES = "rust-rules"
    val ALL = setOf(RUST_RULES, KOTLIN_DEX)
}

/**
 * Where one resolved site implementation came from. Recorded on every catalog build so the
 * acceptance evidence can name the package source, version, digest and running engine.
 */
data class SiteSource(
    val origin: String,
    val version: Long,
    val digest: String?,
    val engine: String,
)

/** Each publication replaces the whole snapshot. Inactive sites are indexed only for offline identity. */
class SiteCatalog(
    plugins: Collection<SitePlugin>,
    statuses: Map<SiteId, SiteStatus> = emptyMap(),
    versions: Map<SiteId, Long> = emptyMap(),
    signedOrigins: Set<SiteId> = emptySet(),
    val sources: Map<SiteId, SiteSource> = emptyMap(),
) {
    val identities = plugins.associate { it.id to it.descriptor }
    val statuses = statuses.toMap()
    val versions = versions.toMap()
    val signedOrigins = signedOrigins.toSet()
    internal val active = plugins.filter { !it.id.isFrozen && (statuses[it.id] ?: SiteStatus.ACTIVE) == SiteStatus.ACTIVE }
    internal val byId = active.associateBy { it.id }
    internal val descriptors = active.map { it.descriptor }
    internal val hosts = SiteHostIndex(active)

    /** Retired sites whose last implementation still ships in the base package. */
    internal val frozen = plugins.filter { it.id.isFrozen }.associateBy { it.id }

    init {
        require(identities.size == plugins.size) { "Duplicate SitePlugin registered" }
        require(identities.keys.containsAll(statuses.keys) && identities.keys.containsAll(versions.keys) && identities.keys.containsAll(signedOrigins))
        require(identities.keys.containsAll(sources.keys))
    }
}

/** The implementation shipped with the host: it is the fallback for every site. */
private fun baseSources(plugins: Collection<SitePlugin>): Map<SiteId, SiteSource> =
    plugins.associate { it.id to SiteSource("base", 0L, null, SiteEngines.KOTLIN_DEX) }

/** App-scoped catalog. The user's active site stays in preferences. */
class SiteRegistry(plugins: Collection<SitePlugin>) {
    @Volatile
    var builtIns = plugins.toList()
        private set

    /** Set once on cold start, before applying any signed overlays. */
    @Synchronized
    fun installBase(plugins: List<SitePlugin>) {
        check(builtIns.isEmpty() && catalog.value.identities.isEmpty())
        require(plugins.map { it.id } == SiteId.ALL_LIVE + SiteId.FROZEN)
        val base = SiteCatalog(plugins, sources = baseSources(plugins))
        builtIns = plugins.toList()
        install(base)
    }

    private val snapshots = MutableStateFlow(SiteCatalog(builtIns, sources = baseSources(builtIns)))
    val catalog = snapshots.asStateFlow()
    private val orderedPlugins get() = catalog.value.active

    fun install(snapshot: SiteCatalog) {
        snapshots.value = snapshot
    }

    fun knownDescriptor(id: SiteId): SiteDescriptor? = catalog.value.identities[id]

    fun isRetired(id: SiteId): Boolean = id.isRetired || catalog.value.statuses[id] == SiteStatus.RETIRED

    fun version(id: SiteId): Long = catalog.value.versions[id] ?: 0L

    val size: Int get() = orderedPlugins.size

    fun allPlugins(): List<SitePlugin> = orderedPlugins

    fun allDescriptors(): List<SiteDescriptor> = catalog.value.descriptors

    /** Active site implementation. Frozen (retired but shipped) sites are never browsable. */
    fun get(siteId: SiteId): SitePlugin? = catalog.value.byId[siteId]

    /**
     * Implementation able to render an existing record, including frozen sites whose last
     * implementation still ships in the base package. Browsing paths must keep using [get].
     */
    fun record(siteId: SiteId): SitePlugin? = get(siteId) ?: catalog.value.frozen[siteId]

    fun require(siteId: SiteId): SitePlugin = record(siteId) ?: throw when {
        isRetired(siteId) -> SiteException.Unsupported(
            message = "Site '${siteId.value}' has been retired and is no longer supported",
            siteId = siteId,
        )
        knownDescriptor(siteId) != null -> SiteException.Unsupported(
            message = "站点暂不可用",
            siteId = siteId,
        )
        else -> SiteException.Unsupported(
            message = "No SitePlugin registered for '${siteId.value}'",
            siteId = siteId,
        )
    }

    fun byPrimaryKind(kind: MediaKind): List<SitePlugin> =
        orderedPlugins.filter { it.descriptor.primaryKind == kind }

    fun supportingKind(kind: MediaKind): List<SitePlugin> =
        orderedPlugins.filter { kind in it.descriptor.supportedKinds }

    fun withCapability(capability: SiteCapability): List<SitePlugin> =
        orderedPlugins.filter { it.descriptor.hasCapability(capability) }

    fun findForHost(hostname: String): SitePlugin? = catalog.value.hosts.site(hostname)

    fun findForRequestHost(hostname: String): SitePlugin? = catalog.value.hosts.request(hostname)

    /** Active descriptors sharing [accountId]'s credential bucket (E-Hentai / ExHentai share one). */
    fun accountDescriptors(accountId: SiteId): List<SiteDescriptor> =
        catalog.value.hosts.accountDescriptors[accountId].orEmpty()

    fun findForMediaHost(hostname: String): SitePlugin? = forRequest(null, hostname)

    /** A request from a stale screen must not switch identities after deactivation. */
    fun forRequest(id: SiteId?, hostname: String): SitePlugin? {
        val snapshot = catalog.value
        if (id != null && (id in snapshot.identities || id.isRetired)) {
            // A frozen site may only serve its own requests; host discovery below stays active-only.
            return snapshot.byId[id] ?: snapshot.frozen[id]
                ?: throw SiteException.Unsupported(message = "站点暂不可用", siteId = id)
        }
        return snapshot.hosts.media(hostname)
    }

    /**
     * True only when [hostname] is a registered primary or mirror site host (never CDN or update hosts).
     */
    fun isRegisteredSiteHost(hostname: String): Boolean = findForHost(hostname) != null

    fun resolveLink(url: String): Pair<SitePlugin, ResolvedLink>? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        for (plugin in orderedPlugins) {
            val resolver = plugin.linkResolver ?: continue
            if (!resolver.canHandle(trimmed)) continue
            val resolved = resolver.resolve(trimmed) ?: continue
            return plugin to resolved
        }
        return null
    }

    fun resolveLinkFromText(text: String): Pair<SitePlugin, ResolvedLink>? {
        val candidates = runCatching { UrlSanitizer.extractUrlsFromText(text) }.getOrDefault(emptyList())
        for (candidate in candidates) {
            resolveLink(candidate)?.let { return it }
        }
        return null
    }
}
