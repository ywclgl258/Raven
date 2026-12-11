package com.raven.app.feature.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.media.reader.GalleryExporter
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.model.ImageFavorite
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject

@Composable
fun ImageFavoritesScreen(
    navigator: LibraryNavigator,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    viewModel: ImageFavoritesViewModel = koinViewModel(),
    onScrollFractionChange: ((Float) -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) { imageFavoritesScreenActions(viewModel) }
    val colors = LocalRavenColors.current
    val context = LocalContext.current
    val galleryPages = koinInject<GalleryPageRepository>()
    val exporter = koinInject<GalleryExporter>()
    val sites = koinInject<SiteRegistry>()
    val media = remember(context.applicationContext, galleryPages, exporter, sites) {
        ImageFavoritesAlbumMedia(context.applicationContext, galleryPages, exporter, sites)
    }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.exportSelected(media::saveImage)
        else viewModel.showMessage("需要存储权限才能保存到系统相册")
    }
    val sections = remember(uiState.items, uiState.grouping) { groupImageFavorites(uiState.items, uiState.grouping) }
    val controls = rememberImageAlbumControls()
    val isExporting = uiState.selection.exportProgress != null
    val hasActiveFilter = uiState.siteFilter != null || uiState.selectedTag != null || uiState.searchQuery.isNotBlank()
    val confirmClear = {
        controls.clearAllInsteadOfFiltered = !hasActiveFilter
        controls.showClearConfirm = true
    }
    val startSlideshow: (ImageFavorite?) -> Unit = { favorite ->
        val images = sections.values.flatten()
        if (images.isNotEmpty()) {
            controls.slides = ImageFavoritesSlides(images, images.indexOfFirst { it.id == favorite?.id }.coerceAtLeast(0))
        }
    }
    val onExport: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(
                context, Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            viewModel.exportSelected(media::saveImage)
        } else {
            permissionRequest.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }
    BackHandler(enabled = uiState.selection.active && !isExporting, onBack = actions.selection.exitSelection)
    ImageAlbumContent(
        navigator, modifier, embedded, actions, onScrollFractionChange, uiState, sections,
        isExporting, confirmClear, startSlideshow, onExport, controls,
    )

    ImageAlbumOverlays(navigator, actions, uiState, media, startSlideshow, controls)
    ImageAlbumClearDialog(actions, uiState, hasActiveFilter, controls)
}
