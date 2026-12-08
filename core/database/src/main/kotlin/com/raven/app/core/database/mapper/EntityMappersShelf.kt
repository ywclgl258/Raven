package com.raven.app.core.database.mapper

import java.util.Locale
import com.raven.app.core.database.converter.RavenTypeConverters
import com.raven.app.core.database.entity.LocalMediaMetadataEntity
import com.raven.app.core.database.entity.ShelfEntity
import com.raven.app.core.database.entity.ShelfItemEntity
import com.raven.app.core.database.entity.SmartShelfEntity
import com.raven.app.core.model.LocalMediaMetadata
import com.raven.app.core.model.Shelf
import com.raven.app.core.model.ShelfItem
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SmartShelf
import com.raven.app.core.model.SmartShelfFilterSpec

fun Shelf.toEntity(): ShelfEntity = ShelfEntity(
    id = id,
    name = name,
    note = note,
    isPinned = isPinned,
    isSystem = isSystem,
    coverCompositeKey = coverCompositeKey?.takeIf(String::isNotBlank),
    createdAt = createdAt,
    modifiedAt = modifiedAt,
    isHidden = isHidden,
)

fun ShelfEntity.toDomain(): Shelf = Shelf(
    id = id,
    name = name,
    note = note,
    isPinned = isPinned,
    isSystem = isSystem,
    coverCompositeKey = coverCompositeKey,
    createdAt = createdAt,
    modifiedAt = modifiedAt,
    isHidden = isHidden,
)

fun ShelfItem.toEntity(): ShelfItemEntity = ShelfItemEntity(
    shelfId = shelfId,
    siteId = siteId.value,
    mediaId = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    position = position,
    addedAt = addedAt,
    completed = completed,
    completionChangedAt = completionChangedAt,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
)

fun ShelfItemEntity.toDomain(): ShelfItem = ShelfItem(
    shelfId = shelfId,
    siteId = SiteId(siteId),
    mediaId = mediaId,
    url = url,
    kind = kind,
    title = title,
    coverUrl = coverUrl,
    position = position,
    addedAt = addedAt,
    completed = completed,
    completionChangedAt = completionChangedAt,
    durationSeconds = durationSeconds,
    pageCount = pageCount,
)

internal fun SmartShelfFilterSpec.sanitized(): SmartShelfFilterSpec = copy(
    includeTags = includeTags.map(String::trim).filter(String::isNotEmpty).distinct(),
    excludeTags = excludeTags.map(String::trim).filter(String::isNotEmpty).distinct(),
    siteIds = siteIds.map { it.trim().lowercase(Locale.ROOT) }.filter(String::isNotEmpty).distinct(),
    mediaKinds = mediaKinds.map { it.trim().uppercase(Locale.ROOT) }.filter(String::isNotEmpty).distinct(),
    completedState = completedState.trim().uppercase(Locale.ROOT)
        .takeIf { it == "ANY" || it == "UNFINISHED" || it == "COMPLETED" }.orEmpty(),
    updatedWithinDays = updatedWithinDays.coerceAtLeast(0),
)

fun SmartShelf.toEntity(): SmartShelfEntity = SmartShelfEntity(
    id = id,
    name = name,
    rule = rule,
    mediaKindFilter = mediaKindFilter,
    siteIdFilter = siteIdFilter?.value,
    isPinned = isPinned,
    createdAt = createdAt,
    filterJson = RavenTypeConverters.encodeSmartShelfFilterSpec(filterSpec.sanitized()),
)

fun SmartShelfEntity.toDomain(): SmartShelf = SmartShelf(
    id = id,
    name = name,
    rule = rule,
    mediaKindFilter = mediaKindFilter,
    siteIdFilter = siteIdFilter?.takeIf(String::isNotBlank)?.let(::SiteId),
    isPinned = isPinned,
    createdAt = createdAt,
    filterSpec = RavenTypeConverters.decodeSmartShelfFilterSpec(filterJson).sanitized(),
)

fun LocalMediaMetadata.toEntity(): LocalMediaMetadataEntity = LocalMediaMetadataEntity(
    localId = localId,
    title = title,
    author = author,
    series = series,
    language = language,
    tags = tags.takeIf(List<String>::isNotEmpty),
    customCoverPage = customCoverPage,
    updatedAt = updatedAt,
)

fun LocalMediaMetadataEntity.toDomain(): LocalMediaMetadata = LocalMediaMetadata(
    localId = localId,
    title = title,
    author = author,
    series = series,
    language = language,
    tags = tags.orEmpty(),
    customCoverPage = customCoverPage,
    updatedAt = updatedAt,
)
