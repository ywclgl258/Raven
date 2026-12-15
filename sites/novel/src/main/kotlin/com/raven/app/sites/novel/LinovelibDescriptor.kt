package com.raven.app.sites.novel

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteCapability
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteNetworkProfile
import com.raven.app.core.model.SiteSectionSpec

internal object LinovelibDescriptor {
    const val BASE_URL = "https://www.linovelib.com"
    const val HOST = "www.linovelib.com"

    val SECTIONS: List<SiteSectionSpec> = listOf(
        SiteSectionSpec(
            id = "lastupdate",
            groupTitle = "找新书",
            title = "最近更新",
            subtitle = "最新更新的轻小说章节",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "postdate",
            groupTitle = "找新书",
            title = "最新入库",
            subtitle = "新收录轻小说作品",
            defaultSort = FeedSort.NEWEST,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "allvisit",
            groupTitle = "看榜",
            title = "总点击榜",
            subtitle = "全站人气总排行",
            defaultSort = FeedSort.VIEWS,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "monthvisit",
            groupTitle = "看榜",
            title = "月点击榜",
            subtitle = "本月热门轻小说",
            defaultSort = FeedSort.VIEWS_MONTH,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "goodnum",
            groupTitle = "看榜",
            title = "收藏榜",
            subtitle = "按全站读者收藏量公开排名",
            defaultSort = FeedSort.LIKES,
            mediaKind = MediaKind.NOVEL,
        ),
        SiteSectionSpec(
            id = "full",
            groupTitle = "读完结",
            title = "完结精选",
            subtitle = "已完结高人气轻小说",
            defaultSort = FeedSort.POPULAR,
            mediaKind = MediaKind.NOVEL,
        ),
    )

    val descriptor: SiteDescriptor = SiteDescriptor(
        id = SiteId.LINOVELIB,
        displayName = "哔哩轻小说",
        shortName = "哔哩轻小说",
        primaryKind = MediaKind.NOVEL,
        supportedKinds = setOf(MediaKind.NOVEL),
        defaultHost = HOST,
        mirrorHosts = listOf("linovelib.com"),
        capabilities = setOf(
            SiteCapability.FEED,
            SiteCapability.EXPLORE,
            SiteCapability.TAGS,
            SiteCapability.AUTHORS,
        ),
        accessNote = "免登录阅读轻小说正文；搜索功能受原站图形验证码限制暂不启用",
        feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR),
        sections = SECTIONS,
        featuredSectionIds = listOf("lastupdate", "allvisit", "monthvisit", "goodnum", "full"),
        networkProfile = SiteNetworkProfile(
            userAgent = SiteNetworkProfile.DESKTOP_WINDOWS_UA,
            referer = "$BASE_URL/",
            mediaReferer = "$BASE_URL/",
            mediaDomains = setOf("linovelib.com", "readpai.com", "img3.readpai.com", "img.linovelib.com"),
            pageIntervalMs = 350L,
            imageIntervalMs = 150L,
        ),
    )
}
