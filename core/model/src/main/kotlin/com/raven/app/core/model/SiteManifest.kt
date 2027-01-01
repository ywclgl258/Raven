package com.raven.app.core.model

import java.util.Locale

/**
 * Single source of truth for the live site catalogue.
 *
 * Consumers derive from this table instead of repeating a site list:
 * [SiteId.ALL_LIVE] and its per-category lists, the site-switcher categories, the
 * `check-redlines.ps1` host allowlist, and the documentation counts audited by
 * `scripts/audit-stats.ps1 -Verify`.
 *
 * Adding a site: register its [SiteId] constant, then add exactly one row here.
 * Removing a site: replace the row with a [SiteId.RETIRED_HOSTS] entry.
 */
enum class SiteGroup { VIDEO, COMIC, SERIAL_COMIC, PHOTO, AUDIO, NOVEL }

data class SiteManifestEntry(
    val id: SiteId,
    val group: SiteGroup,
    val host: String,
    val extraHosts: List<String> = emptyList(),
) {
    /** Every host this site may legitimately answer on, primary first and deduplicated. */
    val hosts: List<String>
        get() = (listOf(host) + extraHosts)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
}

internal object SiteManifest {
    /** Sites gated by authentication or explicit age confirmation (never preconnected anonymously). */
    private val gatedPreconnectIds: Set<SiteId> = setOf(SiteId.EXHENTAI)

    /** Every live site exactly once; group declaration order drives switcher order. */
    val entries: List<SiteManifestEntry> = listOf(
        // Video (13, including anime)
        entry(SiteId.HANIME1, SiteGroup.VIDEO, "hanime1.me", "hanimeone.me"),
        entry(SiteId.R34V, SiteGroup.VIDEO, "rule34video.com"),
        entry(SiteId.IWARA, SiteGroup.VIDEO, "www.iwara.tv", "iwara.tv"),
        entry(SiteId.MISSAV, SiteGroup.VIDEO, "missav.ws", "missav.media", "missav.live", "missav123.com"),
        entry(SiteId.ROUVIDEO, SiteGroup.VIDEO, "rou.video"),
        entry(SiteId.PORNHUB, SiteGroup.VIDEO, "www.pornhub.com", "pornhub.com"),
        entry(SiteId.HOHOJ, SiteGroup.VIDEO, "hohoj.tv"),
        entry(SiteId.LEAKGALLERY, SiteGroup.VIDEO, "leakgallery.com"),
        entry(SiteId.JAVMENU, SiteGroup.VIDEO, "javmenu.com"),
        entry(SiteId.JAV_GURU, SiteGroup.VIDEO, "jav.guru"),
        entry(SiteId.XASIAT, SiteGroup.VIDEO, "www.xasiat.com", "xasiat.com"),
        entry(SiteId.HUAZIDM, SiteGroup.VIDEO, "www.huazidm.com", "huazidm.com"),
        entry(SiteId.MXFUNS, SiteGroup.VIDEO, "www.mxfuns.com", "mxfuns.com"),

        // Comics (6)
        entry(SiteId.EHENTAI, SiteGroup.COMIC, "e-hentai.org"),
        entry(SiteId.EXHENTAI, SiteGroup.COMIC, "exhentai.org"),
        entry(SiteId.NHENTAI, SiteGroup.COMIC, "nhentai.net"),
        entry(SiteId.HITOMI, SiteGroup.COMIC, "hitomi.la"),
        entry(SiteId.WNACG, SiteGroup.COMIC, "www.wnacg.com", "wnacg.com"),
        entry(SiteId.JMCOMIC, SiteGroup.COMIC, "jmcomic-zzz.one", "18comic.ink", "jmcomic-zzz.org", "18comic.vip"),

        // Serial comics (6)
        entry(SiteId.MANGACOPY, SiteGroup.SERIAL_COMIC, "www.mangacopy.com", "copymanga.com", "copy4000.com", "copy20.com"),
        entry(SiteId.RELAMANHUA, SiteGroup.SERIAL_COMIC, "m.relamanhua.org", "relamanhua.com", "2024manga.com", "manga2026.xyz"),
        entry(SiteId.MANWA2, SiteGroup.SERIAL_COMIC, "manwauu.cc"),
        entry(SiteId.BAOZIMH, SiteGroup.SERIAL_COMIC, "tw.webmota.com"),
        entry(SiteId.HIPMH, SiteGroup.SERIAL_COMIC, "m.hipmh.com", "hipmh.com", "reader.hipmh.top"),
        entry(SiteId.GUAZIMANHUA, SiteGroup.SERIAL_COMIC, "www.guazimanhua.com"),

        // Photo / gallery (11)
        entry(SiteId.FOURKHD, SiteGroup.PHOTO, "www.4khd.com"),
        entry(SiteId.EVERIA, SiteGroup.PHOTO, "everia.club"),
        entry(SiteId.FOURKUP, SiteGroup.PHOTO, "4kup.net"),
        entry(SiteId.GALLERYEPIC, SiteGroup.PHOTO, "galleryepic.com"),
        entry(SiteId.COSPLAYTELE, SiteGroup.PHOTO, "cosplaytele.com"),
        entry(SiteId.FOAMGIRL, SiteGroup.PHOTO, "foamgirl.net"),
        entry(SiteId.XXCOSPLAY, SiteGroup.PHOTO, "xxcosplay.com"),
        entry(SiteId.COSWIVES, SiteGroup.PHOTO, "coswives.com"),
        entry(SiteId.COSBLAY, SiteGroup.PHOTO, "cosblay.com"),
        entry(SiteId.BUONDUA, SiteGroup.PHOTO, "buondua.com"),
        entry(SiteId.PIXIBB, SiteGroup.PHOTO, "hub.pixibb.com", "cosplay.pixibb.com", "sexy.pixibb.com", "www.pixieugirls.com"),

        // Audio (1)
        entry(SiteId.ASMR100, SiteGroup.AUDIO, "www.asmr-100.com"),

        // Novels (2)
        entry(SiteId.LINOVELIB, SiteGroup.NOVEL, "www.linovelib.com", "linovelib.com"),
        entry(SiteId.COPYNOVEL, SiteGroup.NOVEL, "www.mangacopy.com"),
    )

    private fun entry(id: SiteId, group: SiteGroup, host: String, vararg extraHosts: String) =
        SiteManifestEntry(id, group, host, extraHosts.toList())

    private val idsByGroup = entries.groupBy({ it.group }, { it.id })
    val liveIds = entries.map { it.id }
    val liveSet = liveIds.toSet()
    val librarySources = liveIds + SiteId.LOCAL

    fun ids(group: SiteGroup): List<SiteId> = idsByGroup[group].orEmpty()

    fun entryOf(id: SiteId): SiteManifestEntry? = entries.firstOrNull { it.id == id }

    fun preconnectHostOf(id: SiteId): String? =
        if (id in gatedPreconnectIds) null else entryOf(id)?.host

    /** Every registered host across all sites, for tooling that audits hardcoded domains. */
    val allHosts: List<String> get() = entries.flatMap { it.hosts }.distinct()
}
