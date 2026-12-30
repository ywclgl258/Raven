package com.raven.app.shared.bridge

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job

/** No network access. Compare descriptor fields and actual component execution in manifest order. */
internal suspend fun verifyBundledPlugins(
    bridge: RavenCoreBridge,
    catalog: Map<String, BundledWasm>,
    open: (String) -> InputStream,
    report: (String) -> Unit,
) {
    check(bridge.listPlugins().isEmpty())
    val lazySites = catalog.values.map { PluginSummaryModel(it.id, it.id, it.group, "pending") }
    val frozen = listOf(
        PluginSummaryModel("coserslove", "coserslove", "PHOTO", "legacy"),
        PluginSummaryModel("cospie", "cospie", "VIDEO", "legacy"),
    )
    val candidates = frozen + lazySites.reversed()
    val visible = lazySites.map { BrowseSiteModel(it, false) }
    check(bridge.browseNavigation(null) == BrowseNavigationModel(emptyList(), null))
    check(bridge.browseNavigation(candidates) == BrowseNavigationModel(visible, "hanime1"))
    check(bridge.browseNavigation(listOf(lazySites.first().copy(primaryKind = "NOVEL"))).sites.isEmpty())
    bridge.settingPutString("active_site_id", "jmcomic")
    check(bridge.browseNavigation(candidates).selected == "jmcomic")
    bridge.settingPutString("default_site_id", "hitomi")
    check(bridge.browseNavigation(candidates).selected == "hitomi")
    bridge.settingPutString("browse.default_site_id", "  mangacopy  ")
    check(bridge.browseNavigation(candidates).selected == "mangacopy")
    check(bridge.browseNavigation(candidates, "jmcomic").selected == "jmcomic")
    bridge.settingPutString("browse.default_site_id", "")
    check(bridge.browseNavigation(candidates).selected == "jmcomic")
    bridge.settingPutString("browse.default_site_id", "cospie")
    check(bridge.browseNavigation(candidates, "coserslove").selected == "jmcomic")
    check(bridge.listPlugins().isEmpty())
    val first = catalog.values.first()
    val bytes = open(first.filename).use { it.readBytes() }
    val badBytes = bytes.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }
    val failure = try {
        first.load(bridge, badBytes.inputStream())
        null
    } catch (e: IllegalArgumentException) {
        e.message
    }
    check(failure == "WASM digest mismatch for ${first.id}")
    coroutineScope {
        val task = async {
            val caller = coroutineContext.job
            val source = object : ByteArrayInputStream(bytes) {
                override fun close() {
                    super.close()
                    caller.cancel(CancellationException("Cancelled after digest check"))
                }
            }
            first.load(bridge, source)
        }
        task.join()
        check(task.isCancelled)
    }
    check(bridge.listPlugins().isEmpty())
    val summaries = catalog.values.map { entry ->
        val summary = entry.load(bridge, open(entry.filename))
        check(entry.matches(summary) && summary.name.isNotBlank() && summary.version.isNotBlank())
        val reply = bridge.pingPlugin(entry.id, "https://example.invalid/probe?q=1")
        check(reply.isNotBlank())
        // ASCII transport preserves Unicode and separators through JUnit XML and Android status bundles.
        val fields = listOf(summary.id, summary.name, summary.primaryKind, summary.version, reply)
        report(fields.joinToString(".") { Base64.encode(it.encodeToByteArray()) })
        summary
    }
    verifyEmptyAudioPage(bridge)
    check(bridge.listPlugins() == summaries.sortedBy { it.id })
    check(bridge.healthCheck().loadedPluginCount == catalog.size)
    val ready = summaries.map { BrowseSiteModel(it, false) }
    check(bridge.browseNavigation(null) == BrowseNavigationModel(ready, "jmcomic"))
    check(bridge.browseNavigation(candidates) == BrowseNavigationModel(ready, "jmcomic"))
    check(bridge.browseNavigation(emptyList()) == BrowseNavigationModel(emptyList(), null))
    for (site in summaries.distinctBy { it.primaryKind }) {
        bridge.rememberBrowseSite(site.id)
        check(bridge.browseNavigation(null) == BrowseNavigationModel(ready, site.id))
    }
    bridge.rememberBrowseSite("jmcomic")
    bridge.setSiteIncognito("hitomi", true)
    bridge.rememberBrowseSite("hitomi")
    check(bridge.browseNavigation(null).selected == "jmcomic")
    check(bridge.browseNavigation(null).sites.single { it.plugin.id == "hitomi" }.incognito)
    bridge.setGlobalIncognito(true)
    bridge.rememberBrowseSite("hanime1")
    check(bridge.browseNavigation(null).sites.all { it.incognito })
    check(bridge.settingGetString("browse.active_site_id") == "jmcomic")
    bridge.setGlobalIncognito(false)
    bridge.settingPutString("browse.default_site_id", "hitomi")
    bridge.setSiteHidden("hitomi", true)
    check(bridge.browseNavigation(candidates, "hitomi") ==
        BrowseNavigationModel(ready.filterNot { it.plugin.id == "hitomi" }, "jmcomic"))
    for (id in listOf("hitomi", "coserslove", "cospie")) {
        rejectedSite(id) { bridge.browsePage(BrowseRequestModel(id)) }
        rejectedSite(id) {
            bridge.browsePage(
                BrowseRequestModel(
                    siteId = id, query = "probe", sort = "title", page = 2, cursor = "next",
                    kind = "COMIC", tags = listOf("中文"), existing = listOf(BrowseItemRefModel("1", "标题")),
                ),
            )
        }
        rejectedSite(id) { bridge.pluginLoadHome(id) }
        rejectedSite(id) { bridge.pluginSearch(id, "probe", page = 2) }
        rejectedSite(id) { bridge.rememberBrowseSite(id) }
    }
    check(bridge.settingGetString("browse.active_site_id") == "jmcomic")
    check(bridge.browseNavigation(lazySites.filter { it.id == "hitomi" }) == BrowseNavigationModel(emptyList(), null))
}

private suspend fun rejectedSite(id: String, block: suspend () -> Unit) {
    try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        check(failure.message == "siteId=$id") { "Unexpected access error for $id: $failure" }
        return
    }
    error("Unexpected browse access for $id")
}

internal suspend fun verifyEmptyAudioPage(bridge: RavenCoreBridge) {
    // An empty tag expression is handled by the audio guest before HTTP.
    val emptyPage = bridge.browsePage(
        BrowseRequestModel(
            siteId = "asmr100", query = "\$tag:\$", kind = "AUDIO", page = 2,
            sort = "title", tags = listOf("音频", "音频"), knownTags = listOf(" 访谈 "),
            existing = listOf(BrowseItemRefModel("1", "Z"), BrowseItemRefModel("2", "a")),
        ),
    )
    check(emptyPage == BrowsePageModel(
        sections = emptyList(), items = emptyList(), order = listOf(1, 0), page = 2,
        nextPage = null, nextCursor = null, availableTags = listOf("访谈", "音频"),
    ))
}
