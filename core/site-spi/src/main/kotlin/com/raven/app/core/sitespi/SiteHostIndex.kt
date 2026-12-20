package com.raven.app.core.sitespi

import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import java.util.Locale

/**
 * Precomputed host → plugin lookup for one immutable [SiteCatalog] snapshot.
 *
 * Every HTTP call, cookie read and cover image resolves its owning site. A linear
 * `firstOrNull { descriptor.matches*Host(...) }` scan rebuilt each descriptor's host list per
 * plugin, so one request cost dozens of list allocations. This index keeps the exact
 * [SiteDescriptor.matchesHost], [SiteDescriptor.matchesRequestHost] and
 * [SiteDescriptor.matchesMediaHost] semantics, including "first plugin in catalog order wins".
 */
internal class SiteHostIndex(plugins: List<SitePlugin>) {
    private val siteHosts = HashMap<String, SitePlugin>()
    private val requestHosts = HashMap<String, SitePlugin>()
    private val mediaSuffixes = HashMap<String, Int>()
    private val ordered = plugins
    val accountDescriptors: Map<SiteId, List<SiteDescriptor>> =
        plugins.groupBy({ it.id.accountId }, { it.descriptor })

    init {
        plugins.forEachIndexed { order, plugin ->
            val descriptor = plugin.descriptor
            descriptor.allHosts.forEach { known ->
                val bare = known.removePrefix("www.")
                for (key in arrayOf(known, bare, "www.$bare")) {
                    siteHosts.putIfAbsent(key, plugin)
                    requestHosts.putIfAbsent(key, plugin)
                }
            }
            descriptor.networkProfile.apiHosts.forEach { requestHosts.putIfAbsent(it.lowercase(Locale.ROOT), plugin) }
            descriptor.networkProfile.mediaDomains.forEach { mediaSuffixes.putIfAbsent(it.trim().lowercase(Locale.ROOT), order) }
        }
    }

    fun site(hostname: String): SitePlugin? = normalize(hostname)?.let(siteHosts::get)

    fun request(hostname: String): SitePlugin? = normalize(hostname)?.let(requestHosts::get)

    /** Request hosts first, then the earliest plugin whose media domain equals or parents [hostname]. */
    fun media(hostname: String): SitePlugin? {
        val candidate = normalize(hostname) ?: return null
        requestHosts[candidate]?.let { return it }
        var best = mediaSuffixes[candidate] ?: Int.MAX_VALUE
        var dot = candidate.indexOf('.')
        while (dot >= 0) {
            mediaSuffixes[candidate.substring(dot + 1)]?.let { if (it < best) best = it }
            dot = candidate.indexOf('.', dot + 1)
        }
        return ordered.getOrNull(best)
    }

    private fun normalize(hostname: String): String? =
        hostname.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
}
