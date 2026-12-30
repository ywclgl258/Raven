package com.raven.app.core.database.dao

import kotlinx.coroutines.flow.Flow

interface PrivateLibraryDao {
    fun observeHiddenLibrary(): Flow<List<PrivateLibraryIdentity>>

    suspend fun readHiddenLibrary(): List<PrivateLibraryIdentity>
}

data class PrivateLibraryIdentity(
    val siteId: String?,
    val targetId: String,
)
