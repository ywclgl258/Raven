package com.raven.app.core.security

import com.raven.app.core.common.UrlSanitizer
import com.raven.app.core.model.RavenBackupPayload
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.workId

/** Watch / reading / favorite / shelf / bookmark collection rules. */

internal fun BackupValidationContext.validateWatchProgress(): Int {
    val countBySite = HashMap<SiteId, Int>()
    return validateRecords(RavenBackupPayload::watchProgress) { watch ->
        validateSite(watch.siteId)
        val count = (countBySite[watch.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_HISTORY_PER_SITE) {
            "站点 ${watch.siteId.value} 观看记录超过上限 (${BackupValidator.MAX_HISTORY_PER_SITE})"
        }
        countBySite[watch.siteId] = count
        checkRule(watch.mediaId.isNotBlank() && watch.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "观看记录作品 ID 无效" }
        checkRule(watch.positionMs >= 0L && watch.durationMs >= 0L && watch.updatedAt >= 0L) { "观看进度数值无效" }
        validateSiteUrl(watch.url, watch.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(watch.coverUrl, watch.siteId)
    }
}

internal fun BackupValidationContext.validateReadingProgress(): Int {
    val worksBySite = HashMap<SiteId, MutableSet<String>>()
    validateRecords(RavenBackupPayload::readingProgress) { reading ->
        validateSite(reading.siteId)
        val works = worksBySite.getOrPut(reading.siteId) { HashSet() }
        works.add(reading.workId)
        checkRule(works.size <= BackupValidator.MAX_HISTORY_PER_SITE) {
            "站点 ${reading.siteId.value} 阅读记录超过上限 (${BackupValidator.MAX_HISTORY_PER_SITE})"
        }
        checkRule(reading.mediaId.isNotBlank() && reading.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "阅读记录作品 ID 无效" }
        checkRule(reading.currentPage in 1..BackupValidator.MAX_PAGE_INDEX) { "阅读页码超出范围：${reading.currentPage}" }
        checkRule(reading.totalPages == 0 || reading.totalPages >= reading.currentPage) { "总页数小于当前页码" }
        checkRule(reading.scrollOffsetPx in -BackupValidator.MAX_SCROLL_OFFSET..BackupValidator.MAX_SCROLL_OFFSET) { "滚动偏移超出范围" }
        checkRule(reading.updatedAt >= 0L) { "阅读时间戳无效" }
        validateSiteUrl(reading.url, reading.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(reading.coverUrl, reading.siteId)
        val seriesId = reading.seriesId
        checkRule(seriesId.isNullOrBlank() || seriesId.length <= BackupValidator.MAX_ID_LENGTH) { "阅读记录作品系列 ID 无效" }
        checkRule((reading.seriesTitle?.length ?: 0) <= BackupValidator.MAX_TEXT_LENGTH) { "阅读记录系列标题过长" }
        val seriesUrl = reading.seriesUrl
        if (!seriesUrl.isNullOrBlank()) {
            validateSiteUrl(seriesUrl, reading.siteId, allowBlank = true, allowRelative = true)
        }
    }
    return worksBySite.values.sumOf { it.size }
}

internal fun BackupValidationContext.validateFavorites(): Int {
    val countBySite = HashMap<SiteId, Int>()
    return validateRecords(RavenBackupPayload::favorites) { fav ->
        validateSite(fav.siteId)
        val count = (countBySite[fav.siteId] ?: 0) + 1
        checkRule(count <= BackupValidator.MAX_FAVORITES_PER_SITE) {
            "站点 ${fav.siteId.value} 收藏超过上限 (${BackupValidator.MAX_FAVORITES_PER_SITE})"
        }
        countBySite[fav.siteId] = count
        checkRule(fav.targetId.isNotBlank() && fav.targetId.length <= BackupValidator.MAX_ID_LENGTH) { "收藏目标 ID 无效" }
        validateSiteUrl(fav.url, fav.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(fav.coverUrl, fav.siteId)
    }
}

internal fun BackupValidationContext.validateShelves(): Pair<Int, Int> {
    val itemsPerShelf = HashMap<String, Int>()
    val pendingCovers = LinkedHashMap<String, String>()
    val shelfCount = validateRecords(RavenBackupPayload::shelves, BackupValidator.MAX_SHELVES, "片单数量") { shelf ->
        checkRule(shelf.id.isNotBlank() && shelf.id.length <= BackupValidator.MAX_ID_LENGTH) { "片单 ID 无效" }
        checkRule(itemsPerShelf.put(shelf.id, 0) == null) { "备份包含重复片单 ID：${shelf.id}" }
        checkRule(shelf.name.length in 1..BackupValidator.MAX_NAME_LENGTH) {
            "片单名称长度必须在 1..${BackupValidator.MAX_NAME_LENGTH} 之间"
        }
        checkRule(shelf.note.length <= BackupValidator.MAX_NOTE_LENGTH) { "片单备注超过上限 (${BackupValidator.MAX_NOTE_LENGTH})" }
        checkRule(shelf.createdAt >= 0L && shelf.modifiedAt >= 0L) { "片单时间戳无效" }
        val coverKey = shelf.coverCompositeKey
        if (!coverKey.isNullOrBlank()) pendingCovers[shelf.id] = coverKey
    }
    val itemCount = validateRecords(RavenBackupPayload::shelfItems) { item ->
        val count = itemsPerShelf[item.shelfId]
            ?: throw BackupValidationException("片单条目引用了不存在的片单：${item.shelfId}")
        checkRule(count < BackupValidator.MAX_ITEMS_PER_SHELF) {
            "片单 ${item.shelfId} 条目数超过上限 (${BackupValidator.MAX_ITEMS_PER_SHELF})"
        }
        itemsPerShelf[item.shelfId] = count + 1
        validateSite(item.siteId)
        checkRule(item.mediaId.isNotBlank() && item.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "片单作品 ID 无效" }
        validateSiteUrl(item.url, item.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(item.coverUrl, item.siteId)
        val coverKey = pendingCovers[item.shelfId]
        if (coverKey != null && coverKey == item.compositeKey) pendingCovers.remove(item.shelfId)
    }
    checkRule(pendingCovers.isEmpty()) {
        val (shelfId, coverKey) = pendingCovers.entries.first()
        "片单 $shelfId 的封面条目 ($coverKey) 不在片单内容中"
    }
    return shelfCount to itemCount
}

internal fun BackupValidationContext.validateSmartShelves(): Int {
    val ids = HashSet<String>()
    return validateRecords(RavenBackupPayload::smartShelves, BackupValidator.MAX_SMART_SHELVES, "智能片单") { smart ->
        checkRule(smart.id.isNotBlank() && smart.id.length <= BackupValidator.MAX_ID_LENGTH) { "智能片单 ID 无效" }
        checkRule(ids.add(smart.id)) { "备份包含重复智能片单 ID：${smart.id}" }
        checkRule(smart.name.length in 1..BackupValidator.MAX_NAME_LENGTH) { "智能片单名称无效" }
        smart.siteIdFilter?.let(::validateSite)
        val spec = smart.filterSpec
        checkRule(spec.includeTags.size <= BackupValidator.MAX_SMART_SHELF_TAGS && spec.excludeTags.size <= BackupValidator.MAX_SMART_SHELF_TAGS) {
            "智能片单标签筛选超出上限"
        }
        checkRule(spec.includeTags.all { it.length <= BackupValidator.MAX_NAME_LENGTH } && spec.excludeTags.all { it.length <= BackupValidator.MAX_NAME_LENGTH }) {
            "智能片单标签筛选长度无效"
        }
        checkRule(spec.siteIds.size <= BackupValidator.MAX_SMART_SHELF_SITES) { "智能片单站点筛选超出上限" }
        spec.siteIds.forEach { rawSite -> validateSite(SiteId.of(rawSite)) }
        checkRule(spec.updatedWithinDays in 0..3650) { "智能片单时间范围无效" }
    }
}

internal fun BackupValidationContext.validatePageBookmarks(): Int {
    return validateRecords(RavenBackupPayload::pageBookmarks, BackupValidator.MAX_PAGE_BOOKMARKS, "页码书签") { mark ->
        validateSite(mark.siteId)
        checkRule(mark.id.isNotBlank() && mark.id.length <= BackupValidator.MAX_ID_LENGTH) { "页码书签 ID 无效" }
        checkRule(mark.mediaId.isNotBlank() && mark.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "页码书签作品 ID 无效" }
        checkRule(mark.page in 1..BackupValidator.MAX_PAGE_INDEX) { "书签页码超出范围：${mark.page}" }
        checkRule(mark.scrollOffsetPx in -BackupValidator.MAX_SCROLL_OFFSET..BackupValidator.MAX_SCROLL_OFFSET) { "书签滚动偏移超出范围" }
        checkRule(mark.note.length <= BackupValidator.MAX_NOTE_LENGTH) { "书签备注过长" }
        validateSiteUrl(mark.url, mark.siteId, allowBlank = true, allowRelative = true)
        // Portable backups never carry device paths. Local comics can hold a file:// thumbnail,
        // which export strips; a payload that still contains one is broken and must be rejected.
        validateOptionalImageUrl(mark.coverUrl, mark.siteId)
    }
}

internal fun BackupValidationContext.validateTimeBookmarks(): Int {
    val ids = HashSet<String>()
    return validateRecords(RavenBackupPayload::timeBookmarks, BackupValidator.MAX_TIME_BOOKMARKS, "时间书签") { mark ->
        validateSite(mark.siteId)
        checkRule(mark.id.isNotBlank() && mark.id.length <= BackupValidator.MAX_ID_LENGTH) { "时间书签 ID 无效" }
        checkRule(ids.add(mark.id)) { "备份包含重复时间书签 ID：${mark.id}" }
        checkRule(mark.mediaId.isNotBlank() && mark.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "时间书签作品 ID 无效" }
        checkRule(mark.positionMs >= 0L && mark.durationMs >= 0L) { "时间书签位置无效" }
        val endMs = mark.endPositionMs
        checkRule(endMs == null || endMs >= mark.positionMs) { "片段书签结束时间早于开始时间" }
        checkRule(mark.label.length <= 500 && mark.groupName.length <= BackupValidator.MAX_NAME_LENGTH) { "时间书签标签或分组过长" }
        validateSiteUrl(mark.url, mark.siteId, allowBlank = true, allowRelative = true)
        validateOptionalImageUrl(mark.coverUrl, mark.siteId)
    }
}

internal fun BackupValidationContext.validateImageFavorites(): Int {
    val ids = HashSet<String>()
    return validateRecords(RavenBackupPayload::imageFavorites, BackupValidator.MAX_IMAGE_FAVORITES, "单图收藏") { fav ->
        validateSite(fav.siteId)
        checkRule(fav.id.isNotBlank() && fav.id.length <= BackupValidator.MAX_ID_LENGTH) { "单图收藏 ID 无效" }
        checkRule(ids.add(fav.id)) { "备份包含重复单图收藏 ID：${fav.id}" }
        checkRule(fav.mediaId.isNotBlank() && fav.mediaId.length <= BackupValidator.MAX_ID_LENGTH) { "单图收藏作品 ID 无效" }
        checkRule(fav.pageIndex in 1..BackupValidator.MAX_PAGE_INDEX) { "单图收藏页码无效：${fav.pageIndex}" }
        if (fav.siteId.isLocal) {
            checkRule(BackupValidator.LOCAL_SHA256_REGEX.matches(fav.mediaId)) { "本地单图收藏 ID 必须为 64 位 SHA-256" }
            val expectedR34 = "r34local://${fav.mediaId}/${fav.pageIndex}"
            val expectedRaven = "ravenlocal://${fav.mediaId}/${fav.pageIndex}"
            checkRule(fav.pageUrl == expectedR34 || fav.pageUrl == expectedRaven) {
                "本地单图收藏页址不匹配：${fav.pageUrl}"
            }
            checkRule(fav.imageUrl.isBlank() || UrlSanitizer.isHttpsUrl(fav.imageUrl)) {
                "本地单图收藏不允许携带本地文件路径：${fav.imageUrl}"
            }
        } else {
            validateSiteUrl(fav.pageUrl, fav.siteId, allowBlank = false, allowRelative = true)
            validateOptionalImageUrl(fav.imageUrl, fav.siteId)
        }
    }
}

internal fun BackupValidationContext.validateUpdateInbox(): Int {
    return validateRecords(RavenBackupPayload::updateInbox, BackupValidator.MAX_INBOX_ITEMS, "订阅更新") { inboxItem ->
        checkRule(inboxItem.id.isNotBlank() && inboxItem.id.length <= BackupValidator.MAX_ID_LENGTH) { "收件箱条目 ID 无效" }
        validateMediaItem(inboxItem.item)
    }
}
