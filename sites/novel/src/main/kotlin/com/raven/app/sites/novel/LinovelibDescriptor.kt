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

    private val imprints = mapOf(
        1 to "电击文库", 2 to "富士见文库", 3 to "角川文库", 4 to "MF文库J",
        5 to "Fami通文库", 6 to "GA文库", 7 to "HJ文库", 8 to "一迅社",
        9 to "集英社", 10 to "小学馆", 11 to "讲谈社", 12 to "少女文库",
        13 to "其他文库", 14 to "华文轻小说", 15 to "Web轻小说", 17 to "韩国轻小说",
        18 to "游戏剧本",
    )

    private fun ranking(id: String, title: String, sort: FeedSort = FeedSort.DEFAULT) =
        SiteSectionSpec(id, title, groupTitle = "看榜", defaultSort = sort, mediaKind = MediaKind.NOVEL)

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
        ranking("newhot", "新书榜", FeedSort.TRENDING),
        ranking("weekvisit", "周点击榜", FeedSort.VIEWS_WEEK),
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
        ranking("weekvote", "周推荐榜"),
        ranking("monthvote", "月推荐榜"),
        ranking("weekflower", "周鲜花榜"),
        ranking("monthflower", "月鲜花榜"),
        ranking("weekegg", "周鸡蛋榜"),
        ranking("monthegg", "月鸡蛋榜"),
        SiteSectionSpec(
            id = "full",
            groupTitle = "读完结",
            title = "完结精选",
            subtitle = "已完结高人气轻小说",
            defaultSort = FeedSort.POPULAR,
            mediaKind = MediaKind.NOVEL,
        ),
    ) + imprints.map { (sortId, label) ->
        SiteSectionSpec("wenku_$sortId", label, groupTitle = "文库", mediaKind = MediaKind.NOVEL)
    }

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
        feedSorts = listOf(FeedSort.NEWEST, FeedSort.VIEWS_WEEK, FeedSort.VIEWS_MONTH, FeedSort.LIKES, FeedSort.POPULAR, FeedSort.TRENDING),
        sections = SECTIONS,
        featuredSectionIds = listOf("lastupdate", "weekvisit", "monthvisit", "goodnum", "full"),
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
