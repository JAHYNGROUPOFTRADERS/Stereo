package com.gungun.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gungun.music.domain.model.Track
import com.gungun.music.ui.GungunViewModel
import com.gungun.music.ui.components.EchoWebViewLoginDialog
import com.gungun.music.ui.components.GungunBackground
import com.gungun.music.ui.components.GungunBottomNavBar
import com.gungun.music.ui.components.GungunMiniPlayer
import com.gungun.music.ui.components.GungunTab
import com.gungun.music.ui.screens.AccountScreen
import com.gungun.music.ui.screens.ExploreScreen
import com.gungun.music.ui.screens.HomeScreen
import com.gungun.music.ui.screens.LibraryScreen
import com.gungun.music.ui.screens.NowPlayingScreen
import com.gungun.music.ui.screens.OnboardingScreen
import com.gungun.music.ui.screens.OpenSourceLicensesScreen
import com.gungun.music.ui.screens.PlaylistsScreen
import com.gungun.music.ui.screens.QueueScreen
import com.gungun.music.ui.screens.SearchScreen
import com.gungun.music.ui.screens.SettingsScreen
import com.gungun.music.ui.screens.SmartShuffleScreen
import com.gungun.music.ui.screens.SplashScreen
import com.gungun.music.ui.theme.GungunGlassStyle
import com.gungun.music.ui.theme.GungunLiquidGlassTheme
import com.gungun.music.ui.theme.GungunSpacing
import com.gungun.music.ui.theme.GungunTheme
import com.gungun.music.ui.theme.GungunThemeMode

class MainActivity : ComponentActivity() {

    private val viewModel: GungunViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)
        setContent {
            GungunAppRoot(viewModel = viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    /** Opens a shared or clicked Spotify link directly in Stereo. */
    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val text = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data?.toString()
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return
        val link = extractSpotifyLink(text) ?: return
        viewModel.openSpotifyLink(link)
    }

    private fun extractSpotifyLink(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("spotify:", ignoreCase = true)) return trimmed
        return Regex("""https?://(?:open\.spotify\.com|spotify\.link)/[^\s"'<>]+""", RegexOption.IGNORE_CASE)
            .find(text)?.value
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GungunAppRoot(viewModel: GungunViewModel) {
    val settings by viewModel.settings.collectAsState()
    val settingsLoaded by viewModel.settingsLoaded.collectAsState()
    val playback by viewModel.playbackState.collectAsState()
    val allTracks by viewModel.allTracks.collectAsState()
    val recentlyPlayed by viewModel.recentlyPlayed.collectAsState()
    val mostPlayed by viewModel.mostPlayed.collectAsState()
    val favoriteIds by viewModel.favoriteIds.collectAsState()
    val playlists by viewModel.playlists.collectAsState()
    val totalSizeBytes by viewModel.totalSizeBytes.collectAsState()
    val onlineState by viewModel.onlineState.collectAsState()
    val loginRequest by viewModel.loginRequest.collectAsState()
    val backupMessage by viewModel.backupMessage.collectAsState()
    val recentlyAdded by viewModel.recentlyAdded.collectAsState()
    val favoriteTracks by viewModel.favoriteTracks.collectAsState()
    val albums by viewModel.albums.collectAsState()
    val artists by viewModel.artists.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()

    val darkTheme = when (settings.themeMode) {
        GungunThemeMode.SYSTEM -> isSystemInDarkTheme()
        GungunThemeMode.DARK -> true
        GungunThemeMode.LIGHT -> false
    }

    val context = LocalContext.current
    val rootView = LocalView.current
    LaunchedEffect(settings.keepScreenOn, playback.isPlaying) {
        rootView.keepScreenOn = settings.keepScreenOn && playback.isPlaying
    }
    val audioPermission = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    var hasAudioPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasAudioPermission = result[audioPermission] == true ||
            ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED
        if (hasAudioPermission) {
            viewModel.scanLocalMusic()
        }
    }

    val diagnosticsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val report = viewModel.buildDiagnosticsJson()
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(report.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> if (uri != null) viewModel.exportBackup(uri) }

    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.importBackup(uri) }

    fun requestPermissions() {
        val perms = buildList {
            add(audioPermission)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    LaunchedEffect(hasAudioPermission) {
        if (hasAudioPermission) {
            viewModel.scanLocalMusic()
        }
    }

    GungunLiquidGlassTheme(
        darkTheme = darkTheme,
        accentPreset = settings.accentPreset,
        reducedMotion = settings.reducedMotion,
        glassIntensity = settings.glassIntensity,
        glassStyle = settings.glassStyle,
        glassTexture = settings.glassTexture,
        sliderSections = settings.sliderSections
    ) {
        var showSplash by rememberSaveable { mutableStateOf(true) }
        if (showSplash) {
            GungunBackground {
                SplashScreen(
                    durationMs = 3200L,
                    onFinished = { showSplash = false }
                )
            }
            return@GungunLiquidGlassTheme
        }

        if (!settingsLoaded) {
            GungunBackground { Box(modifier = Modifier.fillMaxSize()) }
            return@GungunLiquidGlassTheme
        }

        if (!settings.onboardingCompleted) {
            GungunBackground {
                OnboardingScreen(
                    initialName = settings.userName,
                    onRequestPermissions = ::requestPermissions,
                    onContinue = viewModel::completeOnboarding
                )
            }
            return@GungunLiquidGlassTheme
        }

        val navController = rememberNavController()
        val backStack by navController.currentBackStackEntryAsState()
        val currentRoute = backStack?.destination?.route
        val isMainTab = GungunTab.entries.any { it.route == currentRoute }

        var showNowPlaying by remember { mutableStateOf(false) }
        var trackMenuTarget by remember { mutableStateOf<Track?>(null) }

        val contentBottomPadding = if (playback.currentTrack != null) 168.dp else 96.dp

        GungunBackground {
            Box(modifier = Modifier.fillMaxSize()) {
                NavHost(
                    navController = navController,
                    startDestination = GungunTab.HOME.route,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(GungunTab.HOME.route) {
                        HomeScreen(
                            allTracks = allTracks,
                            recentlyPlayed = recentlyPlayed,
                            recentlyAdded = recentlyAdded,
                            favoriteTracks = favoriteTracks,
                            playlists = playlists,
                            favoriteIds = favoriteIds,
                            playback = playback,
                            hasAudioPermission = hasAudioPermission,
                            onRequestPermission = ::requestPermissions,
                            onScanLibrary = { viewModel.scanLocalMusic() },
                            onPlayTrack = { list, idx -> viewModel.playTracks(list, idx, false) },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onSmartShuffleClick = { navController.navigate("smart_shuffle") },
                            onOpenLibrary = {
                                navController.navigate(GungunTab.LIBRARY.route) {
                                    popUpTo(GungunTab.HOME.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onOpenPlaylists = { navController.navigate("playlists") },
                            onOpenQueue = { navController.navigate("queue") },
                            onOpenSearch = {
                                navController.navigate(GungunTab.SEARCH.route) {
                                    popUpTo(GungunTab.HOME.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onOpenAccount = { navController.navigate("account") },
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable(GungunTab.LIBRARY.route) {
                        LibraryScreen(
                            allTracks = allTracks,
                            albums = albums,
                            artists = artists,
                            playlists = playlists,
                            folders = folders,
                            favoriteIds = favoriteIds,
                            totalSizeBytes = totalSizeBytes,
                            playback = playback,
                            isScanning = isScanning,
                            hasAudioPermission = hasAudioPermission,
                            onRequestPermission = ::requestPermissions,
                            onScanLibrary = { viewModel.scanLocalMusic() },
                            onPlayTracks = { list, idx, shuf -> viewModel.playTracks(list, idx, shuf) },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onTrackMoreClick = { trackMenuTarget = it },
                            onOpenPlaylists = { navController.navigate("playlists") },
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable(GungunTab.EXPLORE.route) {
                        ExploreScreen(
                            onlineState = onlineState,
                            playback = playback,
                            recentlyPlayed = recentlyPlayed,
                            mostPlayed = mostPlayed,
                            favoriteIds = favoriteIds,
                            downloadAvailable = onlineState.downloadAvailable,
                            onRetryTrending = { viewModel.loadOnlineDiscovery() },
                            onSearchQueryChange = viewModel::onOnlineSearchQueryChange,
                            onPlayTracks = { list, idx, shuf -> viewModel.playTracks(list, idx, shuf) },
                            onAddToQueue = viewModel::addToQueue,
                            onDownloadTrack = viewModel::downloadTrack,
                            onTrackMoreClick = { trackMenuTarget = it },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onInstallExtension = viewModel::installExtension,
                            onAddSourceFromUrl = viewModel::addSourceFromUrl,
                            onConfirmPendingInstall = viewModel::confirmPendingInstall,
                            onCancelPendingInstall = viewModel::cancelPendingInstall,
                            onSelectSource = viewModel::selectSource,
                            onRequestLogin = { sourceId -> viewModel.requestSourceLogin(sourceId) },
                            onSignOutSource = viewModel::signOutSource,
                            onOpenCollection = viewModel::openCollection,
                            onCloseCollection = viewModel::closeCollection,
                            onDismissMessage = viewModel::dismissOnlineMessage,
                            onOpenExtensionSettings = viewModel::openExtensionSettings,
                            onCloseExtensionSettings = viewModel::closeExtensionSettings,
                            onUpdateExtensionSetting = viewModel::updateExtensionSetting,
                            onClickExtensionSetting = viewModel::clickExtensionSetting,
                            onRemoveExtension = viewModel::removeExtension,
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable(GungunTab.SEARCH.route) {
                        SearchScreen(
                            allTracks = allTracks,
                            onlineState = onlineState,
                            recentSearches = settings.recentSearches,
                            favoriteIds = favoriteIds,
                            playback = playback,
                            downloadAvailable = onlineState.downloadAvailable,
                            onOnlineSearchQueryChange = viewModel::onOnlineSearchQueryChange,
                            onPlayTracks = { list, idx, shuf -> viewModel.playTracks(list, idx, shuf) },
                            onToggleFavorite = viewModel::toggleFavorite,
                            onAddRecentSearch = viewModel::addRecentSearch,
                            onClearRecentSearches = viewModel::clearRecentSearches,
                            onAddToQueue = viewModel::addToQueue,
                            onDownloadTrack = viewModel::downloadTrack,
                            onTrackMoreClick = { trackMenuTarget = it },
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable(GungunTab.SETTINGS.route) {
                        SettingsScreen(
                            settings = settings,
                            trackCount = allTracks.size,
                            totalSizeBytes = totalSizeBytes,
                            onSetThemeMode = viewModel::setThemeMode,
                            onSetAccentPreset = viewModel::setAccentPreset,
                            onSetGlassIntensity = viewModel::setGlassIntensity,
                            onSetGlassStyle = viewModel::setGlassStyle,
                            onSetReducedMotion = viewModel::setReducedMotion,
                            onSetGlassTexture = viewModel::setGlassTexture,
                            onSetSliderSections = viewModel::setSliderSections,
                            onSetKeepScreenOn = viewModel::setKeepScreenOn,
                            onSetDynamicAlbumTint = viewModel::setDynamicAlbumTint,
                            onSetGaplessPlayback = viewModel::setGaplessPlayback,
                            onSetCrossfadeSeconds = viewModel::setCrossfadeSeconds,
                            onScanLibrary = { if (hasAudioPermission) viewModel.scanLocalMusic() else requestPermissions() },
                            onClearHistory = viewModel::clearListeningHistory,
                            onOpenSmartShuffle = { navController.navigate("smart_shuffle") },
                            onOpenLicenses = { navController.navigate("open_source_licenses") },
                            onExportDiagnostics = { diagnosticsLauncher.launch("stereo-diagnostics.json") },
                            onExportBackup = { backupExportLauncher.launch("stereo-backup.json") },
                            onImportBackup = { backupImportLauncher.launch(arrayOf("application/json", "*/*")) },
                            backupMessage = backupMessage,
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable("open_source_licenses") {
                        OpenSourceLicensesScreen(
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable("account") {
                        AccountScreen(
                            settings = settings,
                            onSaveProfile = viewModel::saveProfile,
                            contentPadding = PaddingValues(bottom = contentBottomPadding)
                        )
                    }
                    composable("playlists") {
                        PlaylistsScreen(
                            playlists = playlists,
                            favoriteIds = favoriteIds,
                            playback = playback,
                            observeTracks = viewModel::observeTracksForPlaylist,
                            onBack = { navController.popBackStack() },
                            onCreatePlaylist = viewModel::createPlaylist,
                            onDeletePlaylist = viewModel::deletePlaylist,
                            onRemoveTrack = viewModel::removeTrackFromPlaylist,
                            onPlayTracks = { list, idx, shuf -> viewModel.playTracks(list, idx, shuf) },
                            onToggleFavorite = viewModel::toggleFavorite
                        )
                    }
                    composable("queue") {
                        QueueScreen(
                            playback = playback,
                            onBack = { navController.popBackStack() },
                            onSkipToIndex = viewModel::skipToQueueIndex,
                            onMoveItem = viewModel::moveQueueItem,
                            onRemoveItem = viewModel::removeFromQueue,
                            onClearQueue = viewModel::clearQueue,
                            onShuffleQueue = viewModel::shuffleQueueNow,
                            onOpenSmartShuffle = { navController.navigate("smart_shuffle") }
                        )
                    }
                    composable("smart_shuffle") {
                        SmartShuffleScreen(
                            settings = settings,
                            onBack = { navController.popBackStack() },
                            onSelectMode = viewModel::applyShuffleMode,
                            onSetAvoidRecentHours = viewModel::setAvoidRecentHours,
                            onSetArtistSpacing = viewModel::setArtistSpacing,
                            onSetFavoriteBoost = viewModel::setFavoriteBoost,
                            onSetSkipPenalty = viewModel::setSkipPenalty,
                            onApplyToQueue = viewModel::applyShuffleMode
                        )
                    }
                }

                // Floating Mini Player + Bottom Nav Capsule
                if (isMainTab && !showNowPlaying) {
                    Column(
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        if (playback.currentTrack != null) {
                            GungunMiniPlayer(
                                playback = playback,
                                onOpenPlayer = { showNowPlaying = true },
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onNext = viewModel::seekToNext
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        GungunBottomNavBar(
                            currentRoute = currentRoute,
                            onSelectTab = { tab ->
                                navController.navigate(tab.route) {
                                    popUpTo(GungunTab.HOME.route) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        )
                    }
                }

                // Full-screen Now Playing overlay
                if (showNowPlaying) {
                    NowPlayingScreen(
                        playback = playback,
                        isFavorite = playback.currentTrack?.id in favoriteIds,
                        onDismiss = { showNowPlaying = false },
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onNext = viewModel::seekToNext,
                        onPrevious = viewModel::seekToPrevious,
                        onSeek = viewModel::seekTo,
                        onToggleShuffle = viewModel::toggleShuffleOnQueue,
                        onCycleRepeat = viewModel::cycleRepeatMode,
                        onToggleFavorite = {
                            playback.currentTrack?.id?.let(viewModel::toggleFavorite)
                        },
                        onOpenQueue = {
                            showNowPlaying = false
                            navController.navigate("queue")
                        },
                        onOpenSmartShuffle = {
                            showNowPlaying = false
                            navController.navigate("smart_shuffle")
                        },
                        downloadAvailable = onlineState.downloadAvailable,
                        onDownloadCurrent = {
                            playback.currentTrack?.let(viewModel::downloadTrack)
                        },
                        onSetSleepTimer = viewModel::setSleepTimer,
                        onSetPlaybackSpeed = viewModel::setPlaybackSpeed,
                        lyrics = onlineState.lyrics,
                        lyricsLoading = onlineState.lyricsLoading,
                        lyricsError = onlineState.lyricsError,
                        chapters = onlineState.chapters,
                        onLoadLyrics = viewModel::loadLyricsForCurrentTrack,
                        onStartRadio = viewModel::startRadioFromCurrentTrack,
                        onShare = viewModel::shareCurrentTrack
                    )
                }


                val shareContext = LocalContext.current
                LaunchedEffect(onlineState.shareText) {
                    val text = onlineState.shareText ?: return@LaunchedEffect
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    shareContext.startActivity(
                        Intent.createChooser(sendIntent, "Share track")
                    )
                    viewModel.consumeShareText()
                }

                // Automatic sign-in dialog (opened from a Spotify link or library prompt).
                loginRequest?.let { req ->
                    EchoWebViewLoginDialog(
                        title = req.title,
                        request = req.request,
                        onSuccess = { user ->
                            viewModel.completeSourceLogin(req.sourceId, user)
                        },
                        onDismiss = { viewModel.dismissSourceLogin() },
                        onError = { msg ->
                            viewModel.reportSourceLoginError(req.sourceId, msg)
                        }
                    )
                }
            }
        }

        // Track actions bottom sheet (Play Next, Add to Queue, Add to Playlist)
        trackMenuTarget?.let { track ->
            val palette = GungunTheme.palette
            ModalBottomSheet(
                onDismissRequest = { trackMenuTarget = null },
                containerColor = palette.surfaceCard
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = GungunSpacing.md, vertical = GungunSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(track.title, style = MaterialTheme.typography.titleMedium, color = palette.primaryText)
                    Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = palette.secondaryText)
                    Spacer(modifier = Modifier.height(GungunSpacing.xs))
                    if (track.isOnline && onlineState.downloadAvailable) {
                        SheetActionRow(Icons.Rounded.Download, "Download") {
                            viewModel.downloadTrack(track)
                            trackMenuTarget = null
                        }
                    }
                    SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistPlay, "Play next") {
                        viewModel.playNext(track)
                        trackMenuTarget = null
                    }
                    SheetActionRow(Icons.AutoMirrored.Rounded.QueueMusic, "Add to queue") {
                        viewModel.addToQueue(track)
                        trackMenuTarget = null
                    }
                    playlists.forEach { pl ->
                        SheetActionRow(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to \"${pl.name}\"") {
                            viewModel.addTrackToPlaylist(pl.id, track.id)
                            trackMenuTarget = null
                        }
                    }
                    Spacer(modifier = Modifier.height(GungunSpacing.md))
                }
            }
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val palette = GungunTheme.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = GungunSpacing.minTouch)
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = palette.accent)
        Spacer(modifier = Modifier.width(12.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = palette.primaryText)
    }
}
