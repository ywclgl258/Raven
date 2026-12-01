package com.raven.app.feature.settings

import com.raven.app.core.common.AppDispatchers
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.security.BackupSummary
import com.raven.app.core.security.BackupValidator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class WebDavBackupSummary(
    private val scope: CoroutineScope,
    private val state: MutableStateFlow<BackupRestoreUiState>,
    private val dispatchers: AppDispatchers,
    private val repository: BackupDataRepository,
    private val validator: BackupValidator,
    private val appInfo: RavenAppInfo,
) {
    suspend fun readLocal(): BackupSummary? = withContext(dispatchers.io) {
        runCatching {
            val payload = repository.exportPayload(appVersion = appInfo.versionName)
            validator.validate(payload)
        }.getOrNull()
    }

    fun refreshLocal() {
        scope.launch {
            val summary = readLocal()
            if (summary != null) {
                state.update { it.copy(webDavLocalSummary = summary) }
            }
        }
    }
}
