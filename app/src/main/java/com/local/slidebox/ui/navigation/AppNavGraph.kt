package com.local.slidebox.ui.navigation

import android.app.PendingIntent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.local.slidebox.LocalAppContainer
import com.local.slidebox.data.model.PhotoSourceType
import com.local.slidebox.ui.screen.AlbumScreen
import com.local.slidebox.ui.screen.HomeScreen
import com.local.slidebox.ui.screen.SettingsScreen
import com.local.slidebox.ui.screen.SortScreen
import com.local.slidebox.ui.screen.SyncSettingsScreen
import com.local.slidebox.viewmodel.AlbumViewModel
import com.local.slidebox.viewmodel.AlbumViewModelFactory
import com.local.slidebox.viewmodel.HomeViewModel
import com.local.slidebox.viewmodel.HomeViewModelFactory
import com.local.slidebox.viewmodel.SortViewModel
import com.local.slidebox.viewmodel.SortViewModelFactory
import com.local.slidebox.viewmodel.SyncSettingsViewModel
import com.local.slidebox.viewmodel.SyncSettingsViewModelFactory
import com.local.slidebox.util.PhotoReadAccess

@Composable
fun AppNavGraph(
    photoReadAccess: PhotoReadAccess,
    requestPermission: ((Boolean) -> Unit) -> Unit,
    openSettings: () -> Unit,
    launchScopedStorageRequest: (PendingIntent, (Boolean) -> Unit) -> Unit,
    syncSettingsRequestId: Long = 0L
) {
    val navController = rememberNavController()
    val app = LocalAppContainer.current
    val hasPermission = photoReadAccess == PhotoReadAccess.FULL

    LaunchedEffect(syncSettingsRequestId) {
        if (syncSettingsRequestId > 0L) {
            navController.navigate(Routes.SYNC_SETTINGS) { launchSingleTop = true }
        }
    }

    NavHost(navController = navController, startDestination = Routes.HOME) {
        composable(Routes.HOME) {
            val vm: HomeViewModel = viewModel(
                factory = HomeViewModelFactory(app.mediaRepository, app.albumRepository)
            )
            val state by vm.uiState.collectAsState()
            LaunchedEffect(hasPermission) { vm.refresh(hasPermission) }
            HomeScreen(
                state = state,
                hasPartialPhotoAccess = photoReadAccess == PhotoReadAccess.PARTIAL,
                onRefresh = { vm.refresh(state.hasPermission) },
                onRequestPermission = { requestPermission { granted -> vm.refresh(granted) } },
                onOpenSettings = openSettings,
                onOpenSort = { source, albumId -> navController.navigate(sortRoute(source, albumId)) },
                onOpenAlbums = { navController.navigate(Routes.ALBUMS) },
                onOpenMore = { navController.navigate(Routes.SETTINGS) }
            )
        }

        composable(Routes.ALBUMS) {
            val vm: AlbumViewModel = viewModel(factory = AlbumViewModelFactory(app.mediaRepository, app.syncRepository))
            val state by vm.uiState.collectAsState()
            LaunchedEffect(Unit) { vm.refresh() }
            LaunchedEffect(state.lastSyncResult?.pendingTrashIntent) {
                val pending = state.lastSyncResult?.pendingTrashIntent ?: return@LaunchedEffect
                launchScopedStorageRequest(pending) { granted -> vm.onTrashRequestResult(granted) }
            }
            AlbumScreen(
                state = state,
                onRefresh = vm::refresh,
                onOpenHome = { navController.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = true } } },
                onOpenMore = { navController.navigate(Routes.SETTINGS) },
                onOpenAlbum = { album -> navController.navigate(sortRoute(PhotoSourceType.ALBUM, album.id)) },
                onOpenSyncSettings = { navController.navigate(Routes.SYNC_SETTINGS) },
                onOpenSyncChooser = vm::openSyncChooser,
                onDismissSyncChooser = vm::dismissSyncChooser,
                onPreviewSyncAlbum = vm::previewSelectedAlbumSync,
                onConfirmSyncAlbum = vm::syncSelectedAlbum,
                onSetConflictPolicy = vm::setConflictPolicy,
                onCancelSync = vm::cancelSync,
                onPrepareRetryPlan = vm::prepareRetryPlan,
                onClearSyncPreview = vm::clearSyncPreview,
                onClearSyncResult = vm::clearSyncResult,
                onClearError = vm::clearError
            )
        }

        composable(
            route = Routes.SORT,
            arguments = listOf(
                navArgument("sourceType") { type = NavType.StringType },
                navArgument("albumId") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
        ) { entry ->
            val source = PhotoSourceType.fromRoute(entry.arguments?.getString("sourceType"))
            val albumId = entry.arguments?.getString("albumId")?.let(Uri::decode)
            val vm: SortViewModel = viewModel(
                key = "sort-${source.name}-$albumId",
                factory = SortViewModelFactory(app.mediaRepository, app.albumRepository, app.sortHistoryRepository, source, albumId)
            )
            val state by vm.uiState.collectAsState()
            SortScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onSelectSource = vm::selectSource,
                onPrevious = vm::previousPhoto,
                onNext = vm::nextPhoto,
                onDelete = vm::deleteCurrentPhoto,
                onMoveToAlbum = vm::moveCurrentPhoto,
                onCreateAlbum = vm::createAlbum,
                onRefresh = vm::load,
                onClearMessages = vm::clearMessages,
                onScopedStorageRequest = launchScopedStorageRequest,
                onScopedStorageResult = vm::onScopedStorageResult,
                onConfirmPendingActions = vm::confirmPendingActions,
                onUndoLastQueuedAction = vm::undoLastQueuedAction,
                onRestoreQueuedDelete = vm::restoreQueuedDelete,
                onRestoreQueuedDeletes = vm::restoreQueuedDeletes,
                onKeepQueuedDeletes = vm::keepQueuedDeletes,
                onDiscardPendingActions = vm::discardPendingActions
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                photoReadAccess = photoReadAccess,
                onBack = { navController.popBackStack() },
                onRequestPermission = { requestPermission { } },
                onOpenSettings = openSettings,
                onOpenSyncSettings = { navController.navigate(Routes.SYNC_SETTINGS) }
            )
        }

        composable(Routes.SYNC_SETTINGS) {
            val vm: SyncSettingsViewModel = viewModel(
                factory = SyncSettingsViewModelFactory(app.syncRepository, app.mediaRepository)
            )
            val state by vm.uiState.collectAsState()
            LaunchedEffect(state.lastSyncResult?.pendingTrashIntent) {
                val pending = state.lastSyncResult?.pendingTrashIntent ?: return@LaunchedEffect
                launchScopedStorageRequest(pending) { granted -> vm.onTrashRequestResult(granted) }
            }
            LaunchedEffect(state.pendingTrashRestoreIntent) {
                val pending = state.pendingTrashRestoreIntent ?: return@LaunchedEffect
                launchScopedStorageRequest(pending) { granted -> vm.onTrashRestoreRequestResult(granted) }
            }
            SyncSettingsScreen(
                state = state,
                onBack = { navController.popBackStack() },
                onRefreshAlbums = vm::refreshAlbums,
                onTestAccount = vm::testAccount,
                onSaveAccount = vm::saveAccount,
                onDeleteAccount = vm::deleteAccount,
                onSaveRule = vm::saveRule,
                onSetRulesEnabled = vm::setRulesEnabled,
                onDeleteRule = vm::deleteRule,
                onAddDirectory = vm::addDirectoryTarget,
                onDirectoryPermissionFailure = vm::reportDirectoryPermissionFailure,
                onOpenSyncChooser = vm::openSyncChooser,
                onDismissSyncChooser = vm::dismissSyncChooser,
                onPreviewSyncTarget = vm::previewSelectedTargetSync,
                onConfirmSyncTarget = vm::syncSelectedTarget,
                onSetConflictPolicy = vm::setConflictPolicy,
                onCancelSync = vm::cancelSync,
                onPrepareRetryPlan = vm::prepareRetryPlan,
                onPrepareRetryPlanFromLog = vm::prepareRetryPlanFromLog,
                onOpenSyncLogDetails = vm::openSyncLogDetails,
                onResumePendingAuthorization = vm::resumePendingAuthorization,
                onClearSyncLogDetails = vm::clearSyncLogDetails,
                onClearSyncPreview = vm::clearSyncPreview,
                onClearSyncResult = vm::clearSyncResult,
                onSetBackgroundTwoWaySyncEnabled = vm::setBackgroundTwoWaySyncEnabled,
                onSetSyncScheduleSettings = vm::setSyncScheduleSettings,
                onSetSyncSafetySettings = vm::setSyncSafetySettings,
                onReviewAllTwoWayRules = vm::previewAllTwoWayRules,
                onRestoreTrashRecord = vm::restoreTrashRecord,
                onPurgeTrashRecord = vm::purgeTrashRecord,
                onCleanupExpiredTrash = vm::cleanupExpiredTrash,
                onClearMessages = vm::clearMessages
            )
        }
    }
}

private object Routes {
    const val HOME = "home"
    const val ALBUMS = "albums"
    const val SETTINGS = "settings"
    const val SYNC_SETTINGS = "sync_settings"
    const val SORT = "sort/{sourceType}?albumId={albumId}"
}

private fun sortRoute(sourceType: PhotoSourceType, albumId: String?): String =
    "sort/${sourceType.name}?albumId=${Uri.encode(albumId.orEmpty())}"
