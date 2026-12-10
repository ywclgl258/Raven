package com.raven.app.feature.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.model.RavenRoute
import org.koin.androidx.compose.koinViewModel

@Composable
fun SettingsScreen(
    navigator: SettingsNavigator,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = koinViewModel(),
    route: RavenRoute.Settings = RavenRoute.Settings(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val upscaleViewModel: UpscaleModelViewModel = koinViewModel()
    val upscaleState by upscaleViewModel.state.collectAsStateWithLifecycle()
    val upscaleEngineState by upscaleViewModel.engineState.collectAsStateWithLifecycle()
    val upscale = UpscaleModelRowState(
        state = upscaleState,
        model = upscaleViewModel.model,
        engine = UpscaleEngineRowState(
            state = upscaleEngineState,
            entry = upscaleViewModel.engine,
            onDownload = upscaleViewModel::downloadEngine,
            onDelete = upscaleViewModel::deleteEngine,
        ),
        onDownload = upscaleViewModel::download,
        onDelete = upscaleViewModel::delete,
    )

    val context = LocalContext.current
    var notificationsAllowed by remember(context) {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onScreenResumed()
        notificationsAllowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    val actions = viewModel.settingsActions(
        navigator = navigator,
        onToggleUpdateNotifications = { enabled ->
            viewModel.setUpdateNotificationsEnabled(enabled)
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onOpenNotificationSettings = if (notificationsAllowed) null else ({
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            }
            context.startActivity(intent)
        }),
        privacyExtras = {
            LauncherAppearanceSettings()
            if (!uiState.isDecoySession) {
                PrivateSpaceSettings()
            }
        },
    )
    SettingsPage(uiState, navigator, route, modifier, actions, upscale)
}
