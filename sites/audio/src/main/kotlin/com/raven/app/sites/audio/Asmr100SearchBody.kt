package com.raven.app.sites.audio

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** JSON request bodies for `/api/search/` and the two recommender endpoints. */
internal object Asmr100SearchBody {
    fun searchRequestBody(
        keyword: String,
        page: Int,
        order: String,
        sort: String,
        subtitleOnly: Boolean = false,
        pageSize: Int = Asmr100Constants.PAGE_SIZE,
        randomSeed: Int? = null,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword)
        put("order", order)
        put("sort", sort)
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        if (subtitleOnly) {
            put("subtitle", 1)
        } else {
            put("subtitle", JsonNull)
        }
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("includeTranslationWorks", true)
        put("withPlaylistStatus", false)
        if (order == "betterRandom" && randomSeed != null) {
            put("seed", randomSeed.coerceIn(1, 999_999))
        }
    }

    fun popularRequestBody(
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = Asmr100Constants.PAGE_SIZE,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword.ifBlank { " " })
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        put("subtitle", if (subtitleOnly) 1 else 0)
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("withPlaylistStatus", JsonArray(emptyList()))
    }

    fun recommendForUserRequestBody(
        recommenderUuid: String,
        page: Int,
        keyword: String = " ",
        subtitleOnly: Boolean = false,
        pageSize: Int = Asmr100Constants.PAGE_SIZE,
    ): JsonObject = buildJsonObject {
        put("keyword", keyword.ifBlank { " " })
        put("recommenderUuid", recommenderUuid)
        put("page", page.coerceAtLeast(1))
        put("pageSize", pageSize.coerceIn(1, 100))
        put("subtitle", if (subtitleOnly) 1 else 0)
        put("localSubtitledWorks", JsonArray(emptyList()))
        put("withPlaylistStatus", JsonArray(emptyList()))
    }
}
