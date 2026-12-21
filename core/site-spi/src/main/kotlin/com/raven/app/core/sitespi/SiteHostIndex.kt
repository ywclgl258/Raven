package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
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
    private val siteHosts: Map<String, Int>
    private val requestHosts: Map<String, Int>
    private val mediaSuffixes: Map<String, Int>
    private val ordered = plugins
    val accountDescriptors: Map<SiteId, List<SiteDescriptor>> =
        plugins.groupBy({ it.id.accountId }, { it.descriptor })

    init {
        val tables = RustParsers.request(13, {
            int(plugins.size)
            for (plugin in plugins) {
                val descriptor = plugin.descriptor
                strings(descriptor.allHosts)
                strings(descriptor.networkProfile.apiHosts.map { it.lowercase(Locale.ROOT) })
                strings(descriptor.networkProfile.mediaDomains.map { it.trim().lowercase(Locale.ROOT) })
            }
        }) {
            List(3) {
                val count = int()
                require(count >= 0)
                buildMap {
                    repeat(count) {
                        val host = text()
                        val index = int()
                        require(index in plugins.indices)
                        put(host, index)
                    }
                }
            }
        } ?: kotlinTables(plugins)
        siteHosts = tables[0]
        requestHosts = tables[1]
        mediaSuffixes = tables[2]
    }

    private fun kotlinTables(plugins: List<SitePlugin>): List<Map<String, Int>> {
        val pages = HashMap<String, Int>()
        val requests = HashMap<String, Int>()
        val media = HashMap<String, Int>()
        plugins.forEachIndexed { order, plugin ->
            val descriptor = plugin.descriptor
            descriptor.allHosts.forEach { known ->
                val bare = known.removePrefix("www.")
                for (key in arrayOf(known, bare, "www.$bare")) {
                    pages.putIfAbsent(key, order)
                    requests.putIfAbsent(key, order)
                }
            }
            descriptor.networkProfile.apiHosts.forEach { requests.putIfAbsent(it.lowercase(Locale.ROOT), order) }
            descriptor.networkProfile.mediaDomains.forEach { media.putIfAbsent(it.trim().lowercase(Locale.ROOT), order) }
        }
        return listOf(pages, requests, media)
    }

    fun site(hostname: String): SitePlugin? = normalize(hostname)?.let(siteHosts::get)?.let(ordered::get)

    fun request(hostname: String): SitePlugin? = normalize(hostname)?.let(requestHosts::get)?.let(ordered::get)

    /** Request hosts first, then the earliest plugin whose media domain equals or parents [hostname]. */
    fun media(hostname: String): SitePlugin? {
        val candidate = normalize(hostname) ?: return null
        requestHosts[candidate]?.let { return ordered[it] }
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
