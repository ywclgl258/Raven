package com.raven.app.v2

import android.content.Context
import com.raven.app.core.model.SiteId
import com.raven.app.shared.bridge.BundledWasm

/** Inspect bundled components for both cold workers and the platform host. */
internal object AndroidRavenV2Runtime {
    internal fun discoverAvailableSites(context: Context): Map<String, BundledWasm> {
        val catalog = BundledWasm.readCatalog(context.assets.open("v2-plugins/manifest.sha256"))
        val available = context.assets.list("v2-plugins").orEmpty().toSet()
        return catalog.filter { (id, entry) ->
            val site = SiteId(id)
            site.isLive && !site.isRetired && !site.isFrozen && entry.filename in available &&
                entry.readVerified(context.assets.open("v2-plugins/${entry.filename}")) != null
        }
    }
}
