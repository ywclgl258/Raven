package com.raven.app

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.State
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import com.raven.app.core.database.PrivateLibraryVisibility
import com.raven.app.core.model.RavenRoute
import com.raven.app.feature.settings.BackupRestoreScreen
import com.raven.app.feature.settings.BlockedTermsScreen
import com.raven.app.feature.settings.DuplicateScannerScreen
import com.raven.app.feature.settings.FeedbackScreen
import com.raven.app.feature.settings.SettingsNavigator
import com.raven.app.feature.settings.SettingsScreen
import com.raven.app.feature.settings.SiteAccountScreen
import com.raven.app.feature.settings.StorageHealthScreen
import com.raven.app.feature.settings.StorageMigrationScreen
import com.raven.app.feature.settings.TagDictionaryScreen
import com.raven.app.feature.settings.lansync.LanSyncScreen

@OptIn(ExperimentalSharedTransitionApi::class)
internal fun NavGraphBuilder.settingsDestinations(
    navController: NavHostController,
    visibilityState: State<PrivateLibraryVisibility?>,
    settingsNavigator: SettingsNavigator,
) {
    composable<RavenRoute.Settings> { entry ->
        val route = entry.toRoute<RavenRoute.Settings>()
        val effectiveRoute = if (visibilityState.value?.allows(route) == false) {
            route.copy(diagnosticsSiteId = null)
        } else {
            route
        }
        SettingsScreen(navigator = settingsNavigator, route = effectiveRoute)
    }
    privateDestination<RavenRoute.SiteAccount>(navController, visibilityState) { route ->
        SiteAccountScreen(route = route, navigator = settingsNavigator)
    }
    privateDestination<RavenRoute.BlockedTerms>(navController, visibilityState) { route ->
        BlockedTermsScreen(route = route, navigator = settingsNavigator)
    }
    composable<RavenRoute.TagDictionary> {
        TagDictionaryScreen(navigator = settingsNavigator)
    }
    composable<RavenRoute.BackupRestore> { entry ->
        BackupRestoreScreen(navigator = settingsNavigator, route = entry.toRoute())
    }
    composable<RavenRoute.LanSync> {
        LanSyncScreen(navigator = settingsNavigator)
    }
    composable<RavenRoute.Feedback> {
        FeedbackScreen(navigator = settingsNavigator)
    }
    composable<RavenRoute.StorageMigration> {
        StorageMigrationScreen(navigator = settingsNavigator)
    }
    composable<RavenRoute.StorageHealth> {
        StorageHealthScreen(
            navigator = settingsNavigator,
            clearDiagnosticLogs = RavenDiagnostics::clear,
        )
    }
    composable<RavenRoute.DuplicateScanner> {
        DuplicateScannerScreen(navigator = settingsNavigator)
    }
}
