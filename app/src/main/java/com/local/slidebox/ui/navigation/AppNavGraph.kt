package com.local.slidebox.ui.navigation

import android.app.PendingIntent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.remember
import com.local.slidebox.ui.component.LinearBottomNavBar
import com.local.slidebox.ui.component.linearGridBackground
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.local.slidebox.ui.component.LightSystemBarsEffect
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import com.local.slidebox.ui.screen.ScreenshotScreen
import com.local.slidebox.ui.screen.ScreenshotDraft
import com.local.slidebox.data.screenshots.ScreenshotStore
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
import com.local.slidebox.data.model.AlbumItem
import com.local.slidebox.ui.screen.AlbumScreen
import com.local.slidebox.ui.screen.HomeScreen
import com.local.slidebox.ui.component.LinearBottomNavTab
import com.local.slidebox.ui.screen.AlbumViewerScreen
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
    screenshotRequestId: Long = 0L,
    syncSettingsRequestId: Long = 0L
) {
    LightSystemBarsEffect()
    val navController = rememberNavController()
    var picked by remember { mutableStateOf(emptyList<com.local.slidebox.data.model.PhotoItem>()) }
    var pendingPhotos by remember { mutableStateOf(emptyList<com.local.slidebox.data.model.PhotoItem>()) }
    val selectedTab = rememberSaveable { mutableStateOf(LinearBottomNavTab.HOME) }
    var shortcutAlbum by remember { mutableStateOf<AlbumItem?>(null) }
    val app = LocalAppContainer.current
    val albumChanges by app.mediaRepository.albumChanges.collectAsState()
    val hasPermission = photoReadAccess == PhotoReadAccess.FULL

    var screenshotDraft by remember { mutableStateOf<ScreenshotDraft?>(null) }
    var screenshotOpen by rememberSaveable { mutableStateOf(false) }
    fun openScreenshotSheet() {
        selectedTab.value = LinearBottomNavTab.SETTINGS
        screenshotDraft = ScreenshotDraft(ScreenshotStore(app).current())
        screenshotOpen = true
    }
    LaunchedEffect(screenshotRequestId) {
        if (screenshotRequestId > 0) {
            selectedTab.value = LinearBottomNavTab.SETTINGS
            navController.popBackStack(Routes.HOME, inclusive = false)
            openScreenshotSheet()
        }
    }
    LaunchedEffect(syncSettingsRequestId) {
        if (syncSettingsRequestId > 0L) {
            selectedTab.value = LinearBottomNavTab.SYNC
            navController.popBackStack(Routes.HOME, inclusive = false)
        }
    }

    @Composable
    fun SyncPage(
        vm: SyncSettingsViewModel,
        active: Boolean,
        settingsPage: Boolean = false,
        accountsOnly: Boolean = false,
        onSubpage: (Boolean) -> Unit = {}
    ) {
        val state by vm.uiState.collectAsState()
        LaunchedEffect(active) {
            if (active) vm.onPageOpened()
        }
        SyncSettingsScreen(
            vm = vm, state = state, active = active, settingsPage = settingsPage, accountsOnly = accountsOnly,
            photoReadAccess = photoReadAccess, onSubpage = onSubpage,
            onScopedStorageRequest = launchScopedStorageRequest,
            onOpenScreenshots = ::openScreenshotSheet,
            onRequestPermission = { requestPermission { } },
            onOpenSettings = openSettings,
            onBack = { navController.popBackStack() },
            shortcutAlbum = if (settingsPage || accountsOnly) null else shortcutAlbum,
            onShortcutConsumed = { shortcutAlbum = null },
            selectedPhotos = if (settingsPage || accountsOnly) emptyList() else pendingPhotos,
            onPhotosConsumed = { pendingPhotos = emptyList() },
            onSafety = {
                if (accountsOnly) navController.popBackStack(Routes.HOME, inclusive = false)
                selectedTab.value = LinearBottomNavTab.SETTINGS
            }
        )
    }

    NavHost(
        navController = navController, startDestination = Routes.HOME,
        enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None }
    ) {
        composable(Routes.HOME) {
            val tab = selectedTab.value
            val albumsActive = tab == LinearBottomNavTab.ALBUMS
            val syncActive = tab == LinearBottomNavTab.SYNC
            val settingsActive = tab == LinearBottomNavTab.SETTINGS
            var subpage by remember(tab) { mutableStateOf(false) }
            var albumsReady by remember { mutableStateOf(false) }
            var syncReady by remember { mutableStateOf(false) }
            var settingsReady by remember { mutableStateOf(false) }

            BackHandler(enabled = tab != LinearBottomNavTab.HOME) {
                selectedTab.value = LinearBottomNavTab.HOME
            }
            val homeList = rememberLazyListState()
            LaunchedEffect(tab, hasPermission) {
                when (tab) {
                    LinearBottomNavTab.HOME -> {
                        // Stagger first composition. Scrolling or changing pages cancels outstanding work.
                        snapshotFlow { homeList.isScrollInProgress }.collectLatest { scrolling ->
                            if (scrolling) return@collectLatest
                            if (hasPermission && !albumsReady) {
                                delay(700)
                                albumsReady = true
                            }
                            if (!syncReady) {
                                delay(600)
                                syncReady = true
                            }
                            if (!settingsReady) {
                                delay(600)
                                settingsReady = true
                            }
                        }
                    }
                    LinearBottomNavTab.ALBUMS -> albumsReady = true
                    LinearBottomNavTab.SYNC -> syncReady = true
                    LinearBottomNavTab.SETTINGS -> settingsReady = true
                }
            }
            // Only detail screens use the back stack. Keep the same tab bar attached during a tap.
            Column(Modifier.fillMaxSize().linearGridBackground()) {
                Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                    TabLayer(tab == LinearBottomNavTab.HOME) {
                        val vm: HomeViewModel = viewModel(
                            factory = HomeViewModelFactory(app.mediaRepository, app.albumRepository)
                        )
                        val state by vm.uiState.collectAsState()
                        LaunchedEffect(hasPermission, albumChanges) { vm.refresh(hasPermission) }
                        HomeScreen(
                            state = state,
                            listState = homeList,
                            hasPartialPhotoAccess = photoReadAccess == PhotoReadAccess.PARTIAL,
                            onRefresh = app.mediaRepository::invalidateAlbums,
                            onRequestPermission = { requestPermission { granted -> vm.refresh(granted) } },
                            onOpenSettings = openSettings,
                            onOpenSort = { source, albumId -> navController.navigate(sortRoute(source, albumId)) },
                        )
                    }
                    if (albumsReady || albumsActive) TabLayer(albumsActive) {
                        val vm: AlbumViewModel = viewModel(factory = AlbumViewModelFactory(app.mediaRepository, app.albumRepository))
                        val state by vm.uiState.collectAsState()
                        LaunchedEffect(photoReadAccess, albumChanges) { vm.refresh(hasPermission) }
                        AlbumScreen(
                            active = albumsActive,
                            state = state,
                            hasPermission = hasPermission,
                            onRequestPermission = { requestPermission { } },
                            onRefresh = app.mediaRepository::invalidateAlbums,
                            onOpenAlbum = { album ->
                                navController.navigate("viewer/${Uri.encode(album.id)}?title=${Uri.encode(album.name)}")
                            },
                            onOpenSync = { album ->
                                shortcutAlbum = album
                                selectedTab.value = LinearBottomNavTab.SYNC
                            },
                            onToggleResident = vm::toggleResident,
                            onTogglePin = vm::togglePin,
                            onSort = { navController.navigate(sortRoute(PhotoSourceType.ALBUM, it.id)) }
                        )
                    }
                    if (syncReady || settingsReady || syncActive || settingsActive) {
                        val vm: SyncSettingsViewModel = viewModel(
                            factory = SyncSettingsViewModelFactory(app.syncRepository, app.mediaRepository, app.albumRepository)
                        )
                        LaunchedEffect(photoReadAccess, albumChanges) { vm.refreshAlbums(hasPermission) }
                        if (syncReady || syncActive) TabLayer(syncActive) {
                            SyncPage(vm, active = syncActive, onSubpage = { subpage = it })
                        }
                        if (settingsReady || settingsActive) TabLayer(settingsActive) {
                            SyncPage(vm, active = settingsActive, settingsPage = true, onSubpage = { subpage = it })
                        }
                    }
                }
                if (subpage) androidx.compose.foundation.layout.Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                else LinearBottomNavBar(tab, onSelect = { selectedTab.value = it })
                if (settingsActive && screenshotOpen) {
                    val draft = screenshotDraft ?: remember { ScreenshotDraft(ScreenshotStore(app).current()) }
                    ScreenshotScreen(draft, hasPermission, { requestPermission { } }, openSettings,
                        back = { screenshotOpen = false; screenshotDraft = null },
                        openAccounts = { screenshotDraft = draft; navController.navigate(Routes.ACCOUNTS) })
                }
            }
        }

        composable("viewer/{albumId}?title={title}") { entry ->
            val id = requireNotNull(entry.arguments?.getString("albumId"))
            AlbumViewerScreen(
                albumId = id,
                title = entry.arguments?.getString("title").orEmpty(),
                onBack = { navController.popBackStack() },
                onSyncSelection = { rows ->
                    pendingPhotos = rows
                    selectedTab.value = LinearBottomNavTab.SYNC
                    navController.popBackStack()
                },
                onSortSelection = { rows ->
                    picked = rows
                    navController.navigate(sortRoute(PhotoSourceType.ALBUM, "@selected"))
                },
                onSort = {
                    val source = PhotoSourceType.entries.firstOrNull { id == "@${it.name}" }
                    navController.navigate(sortRoute(source ?: PhotoSourceType.ALBUM, id.takeIf { source == null }))
                }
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
            val albumId = entry.arguments?.getString("albumId")
            val vm: SortViewModel = viewModel(
                key = "sort-${source.name}-$albumId",
                factory = SortViewModelFactory(app.mediaRepository, app.albumRepository, app.sortHistoryRepository, source, albumId, if (albumId == "@selected") picked else emptyList())
            )
            LaunchedEffect(vm) { picked = emptyList() }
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
                onRestoreQueuedDeletes = vm::restoreQueuedDeletes,
                onKeepQueuedDeletes = vm::keepQueuedDeletes,
                onDiscardPendingActions = vm::discardPendingActions
            )
        }

        composable(Routes.ACCOUNTS) { entry ->
            val owner = remember(entry) { navController.getBackStackEntry(Routes.HOME) }
            val vm: SyncSettingsViewModel = viewModel(
                viewModelStoreOwner = owner,
                factory = SyncSettingsViewModelFactory(app.syncRepository, app.mediaRepository, app.albumRepository)
            )
            SyncPage(vm, active = true, accountsOnly = true)
        }
    }
}

private object Routes {
    const val HOME = "home"
    const val ACCOUNTS = "manage_accounts"
    const val SORT = "sort/{sourceType}?albumId={albumId}"
}

private fun sortRoute(sourceType: PhotoSourceType, albumId: String?): String =
    "sort/${sourceType.name}?albumId=${Uri.encode(albumId.orEmpty())}"

// Moving the inactive layer outside the viewport retains the display list and scroll state.
// Remove its accessibility subtree so screen readers only expose the visible tab.
@Composable
private fun TabLayer(visible: Boolean, content: @Composable () -> Unit) {
    val semantics = if (visible) Modifier else Modifier.clearAndSetSemantics { }
    Box(
        Modifier.fillMaxSize().then(semantics).graphicsLayer {
            translationX = if (visible) 0f else size.width + 1f
            clip = true
        }
    ) { content() }
}
