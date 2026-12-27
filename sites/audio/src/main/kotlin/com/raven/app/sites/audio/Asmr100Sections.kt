package com.raven.app.sites.audio

import com.raven.app.core.model.FeedSort
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.model.accountSection
import com.raven.app.sites.audio.Asmr100QueryBuilder.DIR_CIRCLES
import com.raven.app.sites.audio.Asmr100QueryBuilder.DIR_TAGS
import com.raven.app.sites.audio.Asmr100QueryBuilder.DIR_VAS
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_ALL_AGES
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_BINAURAL
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_CHINESE
import com.raven.app.core.sitespi.AccountFilterSlot
import com.raven.app.core.sitespi.AccountListFilter
import com.raven.app.core.sitespi.AccountReadMenu
import com.raven.app.core.sitespi.AccountReadSpec
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_EAR_CLEANING
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_LATEST
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_POPULAR
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_R15
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_R18
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_RANDOM
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_RECENT
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_RECOMMEND
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_RECOMMENDER
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_SUBTITLED
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_TOP_RATED
import com.raven.app.sites.audio.Asmr100QueryBuilder.SECTION_WHISPER

private const val RANKING_GROUP = "排行榜"
private const val LANGUAGE_AND_SUBTITLES_GROUP = "语言与字幕"
private const val AGE_RATING_GROUP = "年龄分级"
private const val THEME_GROUP = "主题"

internal val listeningStates = mapOf(
    "marked" to "想听", "listening" to "在听", "listened" to "听完",
    "replay" to "重听", "postponed" to "搁置",
)

internal val asmrAccountReads = AccountReadSpec(
    sourceSection = "progress-marked",
    listQuery = AccountFilterSlot("/api/review", "filter"),
    folderQuery = AccountFilterSlot("/api/playlist/get-playlists", "filterBy"),
    defaults = AccountReadMenu(
        lists = listOf(AccountListFilter("favourites", "我的收藏", SiteAccountList.FAVORITES, null)) +
            listeningStates.map { (state, title) -> AccountListFilter("progress-$state", title, SiteAccountList.PLAYLISTS, state) },
        folderFilter = "all",
    ),
)

internal val asmr100Sections: List<SiteSectionSpec> = listOf(
    SiteSectionSpec(SECTION_LATEST, "最新发售", subtitle = "按发售日期倒序", defaultSort = FeedSort.NEWEST),
    SiteSectionSpec(SECTION_RECENT, "最近收录", subtitle = "按站内收录时间", defaultSort = FeedSort.NEWEST),
    SiteSectionSpec(SECTION_RECOMMENDER, "热门作品", subtitle = "全站近期热门音声", defaultSort = FeedSort.TRENDING, groupTitle = RANKING_GROUP),
    SiteSectionSpec(SECTION_RECOMMEND, "推荐作品", subtitle = "登录后查看个性化推荐", defaultSort = FeedSort.TRENDING, requiresAuth = true),
    SiteSectionSpec(SECTION_POPULAR, "销量排行", subtitle = "按 DLsite 销量排序", defaultSort = FeedSort.POPULAR, groupTitle = RANKING_GROUP),
    SiteSectionSpec(
        SECTION_SUBTITLED, "带字幕音声", subtitle = "含 LRC / VTT 字幕",
        category = SECTION_SUBTITLED, defaultSort = FeedSort.NEWEST, groupTitle = LANGUAGE_AND_SUBTITLES_GROUP,
    ),
    SiteSectionSpec(
        SECTION_CHINESE, "中文音声", subtitle = "简/繁中文作品",
        category = SECTION_CHINESE, defaultSort = FeedSort.NEWEST, groupTitle = LANGUAGE_AND_SUBTITLES_GROUP,
    ),
    SiteSectionSpec(SECTION_TOP_RATED, "高分精选", subtitle = "按综合评分排序", defaultSort = FeedSort.RATING, groupTitle = RANKING_GROUP),
    SiteSectionSpec(
        SECTION_ALL_AGES, "全年龄治愈", subtitle = "全年龄向音声",
        category = SECTION_ALL_AGES, defaultSort = FeedSort.POPULAR, groupTitle = AGE_RATING_GROUP,
    ),
    SiteSectionSpec(SECTION_R15, "R15 音声", subtitle = "轻度成人向", category = SECTION_R15, defaultSort = FeedSort.POPULAR, groupTitle = AGE_RATING_GROUP),
    SiteSectionSpec(SECTION_R18, "R18 音声", subtitle = "成人向同人音声", category = SECTION_R18, defaultSort = FeedSort.NEWEST, groupTitle = AGE_RATING_GROUP),
    SiteSectionSpec(
        SECTION_BINAURAL, "环绕音 / 人头麦", subtitle = "双声道立体声录制",
        category = SECTION_BINAURAL, defaultSort = FeedSort.POPULAR, groupTitle = THEME_GROUP,
    ),
    SiteSectionSpec(
        SECTION_EAR_CLEANING, "掏耳 / 耳搔", subtitle = "经典掏耳助眠",
        category = SECTION_EAR_CLEANING, defaultSort = FeedSort.POPULAR, groupTitle = THEME_GROUP,
    ),
    SiteSectionSpec(
        SECTION_WHISPER, "耳语 / 哄睡", subtitle = "轻声细语陪伴",
        category = SECTION_WHISPER, defaultSort = FeedSort.POPULAR, groupTitle = THEME_GROUP,
    ),
    SiteSectionSpec(SECTION_RANDOM, "手气不错", subtitle = "随机发现音声", defaultSort = FeedSort.RANDOM),
    *asmrAccountReads.defaults.lists.map { accountSection(it.id, it.title, it.kind) }.toTypedArray(),
    SiteSectionSpec(DIR_TAGS, "标签目录", subtitle = "按作品数浏览全部标签", isDirectory = true),
    SiteSectionSpec(DIR_VAS, "声优 / CV 目录", subtitle = "按作品数浏览声优", isDirectory = true),
    SiteSectionSpec(DIR_CIRCLES, "社团目录", subtitle = "按作品数浏览社团", isDirectory = true),
)
