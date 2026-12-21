package com.raven.app.core.model

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/**
 * Strongly typed site identifier. Serializes transparently as a plain JSON string.
 * Explicit [SiteId] is required on all domain entities and requests — never rely on mutable global site state.
 */
@Serializable
@JvmInline
value class SiteId(val value: String) {
    init {
        require(value.isNotBlank()) { "SiteId must not be blank" }
    }

    val isLive: Boolean get() = this in LIVE_SET
    val isLocal: Boolean get() = this == LOCAL
    val isGlobal: Boolean get() = this == GLOBAL
    val isRetired: Boolean get() = this in RETIRED_HOSTS

    /** Retired site whose last implementation still ships in the base package. */
    val isFrozen: Boolean get() = this in FROZEN_SET
    val isKnown: Boolean get() = isLive || isLocal || isRetired || isGlobal

    /** Primary static host from [SiteManifest] eligible for cold-start anonymous preconnect. */
    val manifestPreconnectHost: String?
        get() = SiteManifest.preconnectHostOf(this)

    /**
     * Identity under which credentials/session cookies are stored.
     *
     * E-Hentai (`e-hentai.org`) and ExHentai (`exhentai.org`) share one forum-cookie account bucket
     * ([EHENTAI]); CopyManga (`mangacopy`) and CopyNovel (`copynovel`) share one token bucket
     * ([MANGACOPY]). Every other site is its own account holder.
     */
    val accountId: SiteId
        get() = ACCOUNT_OWNERS[this] ?: this

    /** Canonical owner first, followed by aliases that may have older per-site session records. */
    fun accountStorageOwners(): List<SiteId> {
        val owner = accountId
        return buildList {
            add(owner)
            for ((alias, canonical) in ACCOUNT_OWNERS) if (canonical == owner) add(alias)
        }
    }

    override fun toString(): String = value

    companion object {
        // Video sites
        val R34V = SiteId("r34v")
        val HANIME1 = SiteId("hanime1")
        val IWARA = SiteId("iwara")
        val MISSAV = SiteId("missav")
        val ROUVIDEO = SiteId("rouvideo")
        val PORNHUB = SiteId("pornhub")
        val HOHOJ = SiteId("hohoj")
        val LEAKGALLERY = SiteId("leakgallery")
        val JAVMENU = SiteId("javmenu")
        val COSPIE = SiteId("cospie")
        val JAV_GURU = SiteId("javguru")
        val XASIAT = SiteId("xasiat")
        val HUAZIDM = SiteId("huazidm")
        val MXFUNS = SiteId("mxfuns")

        // Comic sites (6)
        val EHENTAI = SiteId("ehentai")
        val EXHENTAI = SiteId("exhentai")
        val NHENTAI = SiteId("nhentai")
        val HITOMI = SiteId("hitomi")
        val WNACG = SiteId("wnacg")
        val JMCOMIC = SiteId("jmcomic")

        // Serial manga sites (6)
        val MANGACOPY = SiteId("mangacopy")
        val RELAMANHUA = SiteId("relamanhua")
        val MANWA2 = SiteId("manwa2")
        val BAOZIMH = SiteId("baozimh")
        val GUAZIMANHUA = SiteId("guazimanhua")
        val HIPMH = SiteId("hipmh")

        // Photo / gallery sites
        val FOURKHD = SiteId("4khd")
        val EVERIA = SiteId("everia")
        val FOURKUP = SiteId("4kup")
        val GALLERYEPIC = SiteId("galleryepic")
        val COSPLAYTELE = SiteId("cosplaytele")
        val XXCOSPLAY = SiteId("xxcosplay")
        val FOAMGIRL = SiteId("foamgirl")
        val COSWIVES = SiteId("coswives")
        val COSBLAY = SiteId("cosblay")
        val BUONDUA = SiteId("buondua")
        val PIXIBB = SiteId("pixibb")

        // Audio sites
        val ASMR100 = SiteId("asmr100")

        // Novel sites
        val LINOVELIB = SiteId("linovelib")
        val COPYNOVEL = SiteId("copynovel")

        private val ACCOUNT_OWNERS = mapOf(EXHENTAI to EHENTAI, COPYNOVEL to MANGACOPY)

        /** Only these signed-in catalogues cover a public source. Sharing an account alone is insufficient. */
        val SEARCH_FALLBACKS = mapOf(EXHENTAI to EHENTAI)

        // Local non-network library source
        val LOCAL = SiteId("local")

        // Global cross-site wildcard scope (used by global blocked terms; excluded from ALL_LIVE)
        val GLOBAL = SiteId("*")

        // Retired site identities retained for historical records, backups, and offline media
        val RETIRED_KBJ = SiteId("kbj")
        val RETIRED_KBJFREE = SiteId("kbjfree")
        val RETIRED_NETFLAV = SiteId("netflav")
        val RETIRED_HDOUJIN = SiteId("hdoujin")
        val RETIRED_MH160 = SiteId("mh160")
        val RETIRED_MYCOMIC = SiteId("mycomic")
        val RETIRED_VOMIC = SiteId("vomic")
        val RETIRED_NUDEBIRD = SiteId("nudebird")
        val RETIRED_COSERTV = SiteId("cosertv")
        val RETIRED_ASMRPLEASURE = SiteId("asmrpleasure")
        val RETIRED_JABLE = SiteId("jable")
        val RETIRED_SFACG = SiteId("sfacg")
        val RETIRED_COSERSLOVE = SiteId("coserslove")

        /**
         * Retired sites whose last implementation still ships inside the site base package.
         * They stay resolvable for existing favourites, downloads and cached media, yet they are
         * never listed as active sites and never take part in browsing or cross-site search.
         */
        val FROZEN: List<SiteId> = listOf(RETIRED_COSERSLOVE, COSPIE)

        val AV_SITES: Set<SiteId> = setOf(MISSAV, HOHOJ, JAVMENU, JAV_GURU)
        val ANIME_SITES: Set<SiteId> = setOf(HUAZIDM, MXFUNS)

        // Derived from SiteManifest: add or remove a site there, never in this file.
        val VIDEO_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.VIDEO)
        val COMIC_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.COMIC)
        val SERIAL_COMIC_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.SERIAL_COMIC)
        val PHOTO_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.PHOTO)
        val AUDIO_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.AUDIO)
        val NOVEL_SITES: List<SiteId> = SiteManifest.ids(SiteGroup.NOVEL)

        /** All live network sites in switcher display order. */
        val ALL_LIVE: List<SiteId> = VIDEO_SITES + COMIC_SITES + SERIAL_COMIC_SITES + PHOTO_SITES + AUDIO_SITES + NOVEL_SITES

        private val LIVE_SET: Set<SiteId> = ALL_LIVE.toSet()

        /** All sources that may appear in personal library records. */
        val LIBRARY_SOURCES: List<SiteId> = ALL_LIVE + LOCAL

        val RETIRED_HOSTS: Map<SiteId, String> = mapOf(
            RETIRED_KBJ to "kbj.im",
            RETIRED_KBJFREE to "kbjfree.com",
            RETIRED_NETFLAV to "netflav.com",
            RETIRED_HDOUJIN to "hdoujin.org",
            RETIRED_MH160 to "www.mh160ba.com",
            RETIRED_MYCOMIC to "mycomic.com",
            RETIRED_VOMIC to "www.vomicmh.com",
            RETIRED_NUDEBIRD to "nudebird.biz",
            RETIRED_COSERTV to "coser.tv",
            RETIRED_ASMRPLEASURE to "asmrpleasure.com",
            RETIRED_JABLE to "jable.vip",
            RETIRED_SFACG to "sfacg.com",
            RETIRED_COSERSLOVE to "coserslove.com",
            COSPIE to "cospie.xyz",
        )

        private val FROZEN_SET: Set<SiteId> = FROZEN.toSet()

        fun of(raw: String): SiteId = SiteId(raw.trim().lowercase(Locale.ROOT))
    }
}

@Serializable
enum class SiteCapability {
    FEED,
    EXPLORE,
    SEARCH,
    ADVANCED_SEARCH,
    DIRECTORY,
    TAGS,
    AUTHORS,
    CHARACTERS,
    COMMENTS,
    RELATED,
    AUTH,
    COOKIE_IMPORT,
    CHALLENGE_VERIFICATION,
    AGE_CONFIRMATION,
    MIRRORS,
    LANGUAGE_FILTER,
    ORIGINAL_IMAGES,
    STREAM_QUALITIES,
    DUAL_MEDIA,
    PREVIEW_ONLY,
    LISTING_TAGS,
    SERVER_EXCLUDE_TAGS,
    NATIVE_VIDEO_DOWNLOADS,
    NATIVE_AUDIO_DOWNLOADS,
    NATIVE_GALLERY_ARCHIVES,
}

@Serializable
enum class FeedSort {
    DEFAULT,
    NEWEST,
    OLDEST,
    POPULAR,
    TRENDING,
    VIEWS,
    VIEWS_TODAY,
    VIEWS_WEEK,
    VIEWS_MONTH,
    LIKES,
    RATING,
    DURATION,
    RELEVANCE,
    RANDOM,
}

@Serializable
enum class ComicLanguage {
    ALL,
    CHINESE,
    JAPANESE,
    CHINESE_AND_JAPANESE,
}

@Serializable
enum class SearchScope {
    ALL,
    TAG,
    AUTHOR,
    CHARACTER,
}

@Serializable
enum class AdvancedFilterField {
    INCLUDE_TAGS,
    EXCLUDE_TAGS,
    CATEGORY,
    YEAR,
    MONTH,
    DURATION,
    BRAND,
    PAGES,
    RATING,
    LANGUAGE,
}

@Serializable
data class SiteSectionSpec(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val category: String = "",
    val defaultSort: FeedSort = FeedSort.NEWEST,
    val mediaKind: MediaKind? = null,
    val isDirectory: Boolean = false,
    val requiresAuth: Boolean = false,
    val groupTitle: String? = null,
    val accountList: SiteAccountList? = null,
    /** Local, whole-feed fallback. Does not advertise another selectable channel or search scope. */
    @Transient val fallbackMediaKind: MediaKind? = null,
) {
    @Deprecated("Binary compatibility with the pinned site DEX", level = DeprecationLevel.HIDDEN)
    constructor(
        id: String,
        title: String,
        subtitle: String = "",
        category: String = "",
        defaultSort: FeedSort = FeedSort.NEWEST,
        mediaKind: MediaKind? = null,
        isDirectory: Boolean = false,
        requiresAuth: Boolean = false,
        groupTitle: String? = null,
    ) : this(
        id, title, subtitle, category, defaultSort, mediaKind, isDirectory, requiresAuth, groupTitle,
        accountList = null, fallbackMediaKind = null,
    )
}

/** Declared read-only channel semantics, never proof of login or item membership. */
@Serializable
enum class SiteAccountList { LIKES, WATCH_LATER, SUBSCRIPTIONS, FAVORITES, HISTORY, BOOKSHELF, PLAYLISTS }

fun accountSection(id: String, title: String, list: SiteAccountList, kind: MediaKind? = null) =
    SiteSectionSpec(id, title, mediaKind = kind, requiresAuth = true, groupTitle = "原站账号", accountList = list)
