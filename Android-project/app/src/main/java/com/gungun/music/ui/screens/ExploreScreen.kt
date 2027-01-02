package com.gungun.music.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gungun.music.data.extension.ExtensionManager
import com.gungun.music.data.extension.ExtensionSettingItem
import com.gungun.music.data.extension.ExtensionSettingKind
import com.gungun.music.data.extension.InstalledExtension
import com.gungun.music.domain.model.PlaybackState
import com.gungun.music.domain.model.SourceCollection
import com.gungun.music.domain.model.Track
import com.gungun.music.ui.OnlineUiState
import com.gungun.music.ui.components.AlbumArtwork
import com.gungun.music.ui.components.EmptyState
import com.gungun.music.ui.components.ErrorState
import com.gungun.music.ui.components.GlassButton
import com.gungun.music.ui.components.GlassCard
import com.gungun.music.ui.components.GlassIconButton
import com.gungun.music.ui.components.LoadingState
import com.gungun.music.ui.components.SectionHeader
import com.gungun.music.ui.components.SongListItem
import com.gungun.music.ui.theme.GungunMonoStyle
import com.gungun.music.ui.theme.GungunRadii
import com.gungun.music.ui.theme.GungunSpacing
import com.gungun.music.ui.theme.GungunTheme

private const val DOWNLOAD_SOURCE_URL = com.gungun.music.data.extension.StereoSources.DOWNLOAD_SOURCE_URL
private const val YOUTUBE_SOURCE_URL = com.gungun.music.data.extension.StereoSources.YOUTUBE_SOURCE_URL
private const val JIOSAAVN_SOURCE_URL = com.gungun.music.data.extension.StereoSources.JIOSAAVN_SOURCE_URL
private const val SOURCE_REPO_DISPLAY = com.gungun.music.data.extension.StereoSources.REPO_DISPLAY

private enum class YtFilterChip(val label: String) {
    ALL("All"),
    PLAYLISTS("Your Library"),
    TRENDING("Trending"),
    HISTORY("History")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    onlineState: OnlineUiState,
    playback: PlaybackState,
    recentlyPlayed: List<Track>,
    mostPlayed: List<Track>,
    favoriteIds: Set<String>,
    downloadAvailable: Boolean,
    onRetryTrending: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onPlayTracks: (List<Track>, Int, Boolean) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onTrackMoreClick: (Track) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onInstallExtension: (Uri) -> Unit,
    onAddSourceFromUrl: (String) -> Unit,
    onConfirmPendingInstall: () -> Unit,
    onCancelPendingInstall: () -> Unit,
    onSelectSource: (String) -> Unit,
    onRequestLogin: (String) -> Boolean,
    onSignOutSource: (String) -> Unit,
    onOpenCollection: (SourceCollection) -> Unit,
    onCloseCollection: () -> Unit,
    onDismissMessage: () -> Unit,
    onOpenExtensionSettings: (String) -> Unit = {},
    onCloseExtensionSettings: () -> Unit = {},
    onUpdateExtensionSetting: (ExtensionSettingItem) -> Unit = {},
    onClickExtensionSetting: (String) -> Unit = {},
    onRemoveExtension: (String) -> Unit = {},
    onRetryDefaultSources: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(bottom = 160.dp)
) {
    val palette = GungunTheme.palette
    val usableExtensions = onlineState.extensions.filter { !it.quarantined }
    val quarantinedExtensions = onlineState.extensions.filter { it.quarantined }
    val hasSources = usableExtensions.isNotEmpty()
    val activeSource = usableExtensions.firstOrNull { it.id == onlineState.activeSourceId }
        ?: usableExtensions.firstOrNull()
    val isLibraryFeedMode = activeSource?.supportsLibrary == true ||
        activeSource?.id == ExtensionManager.YOUTUBE_SOURCE_ID

    var showMenu by remember { mutableStateOf(false) }
    var showManageDialog by remember { mutableStateOf(false) }
    var showAddSourceDialog by remember { mutableStateOf(false) }
    var ytFilter by remember { mutableStateOf(YtFilterChip.ALL) }
    var removeTarget by remember { mutableStateOf<InstalledExtension?>(null) }
    // Unsaved text-field edits in the source settings dialog, by setting key.
    // "Done" (and dismissing) saves these instead of silently discarding them.
    var pendingTextEdits by remember(onlineState.settingsSourceId) {
        mutableStateOf<Map<String, String>>(emptyMap())
    }

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onInstallExtension(uri)
    }

    // Remove-source confirmation (also the repair path for quarantined sources).
    removeTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            containerColor = palette.surfaceCard,
            shape = RoundedCornerShape(GungunRadii.xl),
            title = { Text("Remove ${target.name}?", color = palette.primaryText) },
            text = {
                Text(
                    text = "This deletes the source package, its sign-in and its settings " +
                        "from Stereo. You can add it again later.",
                    color = palette.secondaryText
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    removeTarget = null
                    showManageDialog = false
                    onRemoveExtension(target.id)
                }) {
                    Text("Remove", color = palette.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removeTarget = null }) {
                    Text("Cancel", color = palette.secondaryText)
                }
            }
        )
    }

    // Verified security & permission consent dialog before loading any extension package.
    onlineState.pendingInstall?.let { pending ->
        val statusLabel = when (pending.signatureStatus) {
            com.gungun.music.data.security.ExtensionSignatureStatus.TRUSTED_PINNED -> "Verified & Pinned Signer"
            com.gungun.music.data.security.ExtensionSignatureStatus.VALID_UNTRUSTED -> "Valid Signature (Untrusted Publisher)"
            com.gungun.music.data.security.ExtensionSignatureStatus.UNSIGNED -> "Unsigned Package"
            com.gungun.music.data.security.ExtensionSignatureStatus.INVALID_SIGNATURE -> "Invalid Signature (Blocked)"
        }
        val statusColor = when (pending.signatureStatus) {
            com.gungun.music.data.security.ExtensionSignatureStatus.TRUSTED_PINNED -> palette.success
            com.gungun.music.data.security.ExtensionSignatureStatus.VALID_UNTRUSTED,
            com.gungun.music.data.security.ExtensionSignatureStatus.UNSIGNED -> palette.warning
            com.gungun.music.data.security.ExtensionSignatureStatus.INVALID_SIGNATURE -> palette.error
        }
        AlertDialog(
            onDismissRequest = onCancelPendingInstall,
            containerColor = palette.surfaceCard,
            shape = RoundedCornerShape(GungunRadii.xl),
            title = {
                Text(
                    text = if (pending.isUpdate) "Update ${pending.name}" else "Install ${pending.name}",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.primaryText
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "$statusLabel · v${pending.version} · ${pending.formatLabel}",
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor
                    )
                    pending.trustWarning?.let { warning ->
                        Text(
                            text = warning,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.warning
                        )
                    }
                    pending.signerDn?.let { dn ->
                        Text(
                            text = "Signer: $dn",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    pending.signerSha256?.let { fp ->
                        Text(
                            text = "Signer SHA-256: ${fp.take(16)}…${fp.takeLast(8)}",
                            style = GungunMonoStyle,
                            color = palette.secondaryText
                        )
                    }
                    Text(
                        text = "Package SHA-256: ${pending.sha256Hex.take(16)}…${pending.sha256Hex.takeLast(8)}",
                        style = GungunMonoStyle,
                        color = palette.secondaryText
                    )
                    if (pending.disclosedPermissions.isNotEmpty()) {
                        Text(
                            text = "Capabilities:\n" + pending.disclosedPermissions.joinToString("\n") { "• $it" },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.secondaryText
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onConfirmPendingInstall) {
                    Text(if (pending.isUpdate) "Update" else "Install", color = palette.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = onCancelPendingInstall) {
                    Text("Cancel", color = palette.secondaryText)
                }
            }
        )
    }

    // Playlist / Album detail bottom sheet when tapping a collection card.
    onlineState.selectedCollection?.let { col ->
        ModalBottomSheet(
            onDismissRequest = onCloseCollection,
            containerColor = palette.surfaceCard
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = GungunSpacing.lg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md, vertical = GungunSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AlbumArtwork(
                        artworkUri = col.artworkUri,
                        contentDescription = col.title,
                        modifier = Modifier.size(64.dp),
                        cornerRadius = GungunRadii.md
                    )
                    Spacer(modifier = Modifier.width(GungunSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = col.title,
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.primaryText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        col.subtitle?.let { sub ->
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.secondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (onlineState.collectionTracks.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = GungunSpacing.md, vertical = GungunSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                    ) {
                        GlassButton(
                            text = "Play All",
                            icon = Icons.Rounded.PlayArrow,
                            primary = true,
                            onClick = {
                                onPlayTracks(onlineState.collectionTracks, 0, false)
                                onCloseCollection()
                            },
                            modifier = Modifier.weight(1f)
                        )
                        GlassButton(
                            text = "Shuffle",
                            icon = Icons.Rounded.Shuffle,
                            onClick = {
                                onPlayTracks(onlineState.collectionTracks, 0, true)
                                onCloseCollection()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                when {
                    onlineState.isLoadingCollection -> LoadingState("Loading tracks…")
                    onlineState.collectionTracks.isEmpty() -> EmptyState(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        title = "No tracks loaded",
                        message = "This playlist returned no playable items."
                    )
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        itemsIndexed(onlineState.collectionTracks, key = { _, t -> "col_${t.id}" }) { idx, track ->
                            SongListItem(
                                track = track,
                                isCurrent = playback.currentTrack?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isFavorite = track.id in favoriteIds,
                                onClick = { onPlayTracks(onlineState.collectionTracks, idx, false) },
                                onFavoriteClick = { onToggleFavorite(track.id) },
                                onAddToQueueClick = { onAddToQueue(track) },
                                onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                                onMoreClick = { onTrackMoreClick(track) }
                            )
                        }
                    }
                }
            }
        }
    }

    // Add source dialog — verified GitHub release links + local .eapk file picker.
    if (showAddSourceDialog) {
        val installedIds = onlineState.extensions.map { it.id }.toSet()
        val sources = listOf(
            Triple(
                "JioSaavn source (default)" +
                    if (ExtensionManager.DEFAULT_SOURCE_ID in installedIds) " · Installed" else "",
                "$SOURCE_REPO_DISPLAY/jiosaavn-source.eapk", JIOSAAVN_SOURCE_URL
            ),
            Triple(
                "YouTube source" +
                    if (ExtensionManager.YOUTUBE_SOURCE_ID in installedIds) " · Installed" else "",
                "$SOURCE_REPO_DISPLAY/youtube-source.eapk", YOUTUBE_SOURCE_URL
            ),
            Triple("Download source", "$SOURCE_REPO_DISPLAY/download-source.eapk", DOWNLOAD_SOURCE_URL)
        )
        AlertDialog(
            onDismissRequest = { showAddSourceDialog = false },
            containerColor = palette.surfaceCard,
                    shape = RoundedCornerShape(GungunRadii.xl),
            title = {
                Text(
                    text = "Add source",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.primaryText
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(GungunSpacing.sm)) {
                    Text(
                        text = "Download an official release source below, or tap Pick file to install any compatible local .eapk package.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.secondaryText
                    )
                    sources.forEach { (label, origin, url) ->
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(GungunSpacing.sm),
                            onClick = {
                                showAddSourceDialog = false
                                onAddSourceFromUrl(url)
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = palette.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = origin,
                                        style = GungunMonoStyle,
                                        color = palette.secondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Download $label",
                                    tint = palette.accent
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showAddSourceDialog = false
                    installLauncher.launch(arrayOf("*/*"))
                }) {
                    Text("Pick file", color = palette.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSourceDialog = false }) {
                    Text("Close", color = palette.secondaryText)
                }
            }
        )
    }

    // Manage sources dialog — select, settings, remove; quarantined sources
    // stay visible with the reason and a repair path.
    if (showManageDialog) {
        AlertDialog(
            onDismissRequest = { showManageDialog = false },
            containerColor = palette.surfaceCard,
                    shape = RoundedCornerShape(GungunRadii.xl),
            title = {
                Text(
                    text = "Music Sources",
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.primaryText
                )
            },
            text = {
                if (onlineState.extensions.isEmpty()) {
                    Text(
                        text = "No sources added yet. Tap Add to choose a source.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.secondaryText
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 420.dp),
                        verticalArrangement = Arrangement.spacedBy(GungunSpacing.xs)
                    ) {
                        items(onlineState.extensions, key = { "dlg_${it.id}" }) { ext ->
                            val selected = ext.id == activeSource?.id && !ext.quarantined
                            GlassCard(
                                modifier = Modifier.fillMaxWidth(),
                                elevated = selected,
                                contentPadding = PaddingValues(GungunSpacing.sm),
                                onClick = if (ext.quarantined) null else ({
                                    onSelectSource(ext.id)
                                    showManageDialog = false
                                })
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (!ext.quarantined) {
                                            RadioButton(
                                                selected = selected,
                                                onClick = {
                                                    onSelectSource(ext.id)
                                                    showManageDialog = false
                                                },
                                                colors = RadioButtonDefaults.colors(
                                                    selectedColor = palette.accent,
                                                    unselectedColor = palette.secondaryText
                                                )
                                            )
                                        } else {
                                            Icon(
                                                Icons.Rounded.WarningAmber,
                                                contentDescription = null,
                                                tint = palette.warning,
                                                modifier = Modifier.padding(horizontal = 12.dp)
                                            )
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = ext.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = if (selected) palette.accent else palette.primaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "v${ext.version}" +
                                                    (ext.description?.let { " · $it" } ?: ""),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.secondaryText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        SourceStatusChip(ext = ext, isActive = selected)
                                    }
                                    if (ext.quarantined) {
                                        Text(
                                            text = ext.quarantineReason
                                                ?: "This source was not loaded.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.warning
                                        )
                                    }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(GungunSpacing.xs),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (ext.quarantined) {
                                            TextButton(onClick = {
                                                showManageDialog = false
                                                showAddSourceDialog = true
                                            }) {
                                                Icon(
                                                    Icons.Rounded.Add,
                                                    contentDescription = null,
                                                    tint = palette.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Re-add source", color = palette.accent)
                                            }
                                        } else {
                                            TextButton(onClick = {
                                                showManageDialog = false
                                                onOpenExtensionSettings(ext.id)
                                            }) {
                                                Icon(
                                                    Icons.Rounded.Settings,
                                                    contentDescription = null,
                                                    tint = palette.accent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("Settings", color = palette.accent)
                                            }
                                            if (ext.supportsSignIn &&
                                                ext.signedInUserName.isNullOrBlank()
                                            ) {
                                                TextButton(onClick = {
                                                    showManageDialog = false
                                                    onRequestLogin(ext.id)
                                                }) {
                                                    Text("Sign in", color = palette.accent)
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.weight(1f))
                                        TextButton(onClick = { removeTarget = ext }) {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                contentDescription = null,
                                                tint = palette.error,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Remove", color = palette.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showManageDialog = false
                    showAddSourceDialog = true
                }) {
                    Text("Add", color = palette.accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showManageDialog = false }) {
                    Text("Close", color = palette.secondaryText)
                }
            }
        )
    }

    // Extension settings dialog.
    // "Done" saves any typed-but-unsaved text instead of discarding it.
    onlineState.settingsSourceId?.let { settingsSourceId ->
        val sourceName = onlineState.extensions.firstOrNull { it.id == settingsSourceId }?.name
            ?: "Source"
        val savePendingAndClose = {
            val edits = pendingTextEdits
            if (edits.isNotEmpty()) {
                onlineState.extensionSettings
                    .filter { it.kind == ExtensionSettingKind.TEXT && it.key in edits }
                    .forEach { item ->
                        onUpdateExtensionSetting(item.copy(textValue = edits.getValue(item.key)))
                    }
                pendingTextEdits = emptyMap()
            }
            onCloseExtensionSettings()
        }
        AlertDialog(
            onDismissRequest = savePendingAndClose,
            containerColor = palette.surfaceCard,
            shape = RoundedCornerShape(GungunRadii.xl),
            title = { Text("$sourceName settings", color = palette.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(GungunSpacing.sm)) {
                    onlineState.extensionSettingsMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (msg.startsWith("Saved") || msg.endsWith("OK.")) {
                                palette.success
                            } else {
                                palette.warning
                            }
                        )
                    }
                    when {
                        onlineState.extensionSettingsLoading ->
                            Text("Loading settings…", color = palette.secondaryText)
                        onlineState.extensionSettings.isEmpty() ->
                            Text("This source has no settings.", color = palette.secondaryText)
                        else -> LazyColumn(
                            modifier = Modifier.heightIn(max = 480.dp),
                            verticalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                        ) {
                            items(onlineState.extensionSettings, key = { it.key + it.kind.name }) { item ->
                                ExtensionSettingRow(
                                    item = item,
                                    onUpdate = { updated ->
                                        pendingTextEdits = pendingTextEdits - updated.key
                                        onUpdateExtensionSetting(updated)
                                    },
                                    onClick = { onClickExtensionSetting(item.key) },
                                    onTextChange = { key, value ->
                                        pendingTextEdits = pendingTextEdits + (key to value)
                                    }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = savePendingAndClose) {
                    Text("Save & Done", color = palette.accent)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GungunSpacing.md, vertical = GungunSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Explore",
                        style = MaterialTheme.typography.displayLarge,
                        color = palette.primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Online sources & discovery",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (activeSource != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(GungunRadii.pill))
                                    .background(palette.surfaceGlassElevated)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(GungunRadii.pill))
                                    .clickable { showManageDialog = true }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (!activeSource.signedInUserName.isNullOrBlank()) palette.success else palette.accent)
                                )
                                Text(
                                    text = activeSource.signedInUserName?.takeIf { it.isNotBlank() } ?: activeSource.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.primaryText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (activeSource.supportsSignIn && activeSource.signedInUserName == null) {
                                Text(
                                    text = "Sign in",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.onAccent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(GungunRadii.pill))
                                        .background(palette.accent)
                                        .clickable {
                                            onRequestLogin(activeSource.id)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 9.dp)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(GungunRadii.pill))
                                    .background(palette.surfaceGlassElevated)
                                    .border(1.dp, palette.glassBorder, RoundedCornerShape(GungunRadii.pill))
                                    .clickable { onOpenExtensionSettings(activeSource.id) }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Settings",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.primaryText
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasSources) {
                        GlassIconButton(
                            icon = Icons.Rounded.Refresh,
                            contentDescription = "Refresh",
                            onClick = onRetryTrending
                        )
                        Spacer(modifier = Modifier.width(GungunSpacing.xs))
                    }
                    Box {
                        GlassIconButton(
                            icon = Icons.Rounded.MoreVert,
                            contentDescription = "More options",
                            onClick = { showMenu = true }
                        )
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Manage sources") },
                                leadingIcon = { Icon(Icons.Rounded.Tune, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    showManageDialog = true
                                }
                            )
                            if (activeSource != null) {
                                DropdownMenuItem(
                                    text = { Text("Source settings") },
                                    leadingIcon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onOpenExtensionSettings(activeSource.id)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Add source") },
                                leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                                onClick = {
                                    showMenu = false
                                    showAddSourceDialog = true
                                }
                            )
                            if (activeSource?.supportsSignIn == true) {
                                if (activeSource.signedInUserName == null) {
                                    DropdownMenuItem(
                                        text = { Text("Sign in") },
                                        leadingIcon = { Icon(Icons.Rounded.AccountCircle, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            onRequestLogin(activeSource.id)
                                        }
                                    )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text("Sign out (${activeSource.signedInUserName})") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null) },
                                        onClick = {
                                            showMenu = false
                                            onSignOutSource(activeSource.id)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Status message card
        onlineState.message?.let { message ->
            item {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md),
                    elevated = true
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.primaryText,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onDismissMessage) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = palette.secondaryText)
                        }
                    }
                }
            }
        }

        // Default-source auto-install status (JioSaavn default + YouTube).
        onlineState.defaultSourceStatus?.let { status ->
            item {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md),
                    elevated = true
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(GungunSpacing.xs)) {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.primaryText
                        )
                        if (!onlineState.defaultSourcesInstalling &&
                            listOf(
                                ExtensionManager.DEFAULT_SOURCE_ID,
                                ExtensionManager.YOUTUBE_SOURCE_ID
                            ).any { wantedId ->
                                onlineState.extensions.none {
                                    it.id == wantedId && !it.quarantined
                                }
                            }
                        ) {
                            GlassButton(
                                text = "Phir se try karo (Retry)",
                                primary = true,
                                onClick = onRetryDefaultSources
                            )
                        }
                    }
                }
            }
        }

        // Quarantined sources: visible with reason + repair path, never silent.
        if (quarantinedExtensions.isNotEmpty()) {
            item {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md),
                    elevated = true
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(GungunSpacing.xs)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                        ) {
                            Icon(
                                Icons.Rounded.WarningAmber,
                                contentDescription = null,
                                tint = palette.warning
                            )
                            Text(
                                text = "A source needs attention",
                                style = MaterialTheme.typography.titleMedium,
                                color = palette.primaryText
                            )
                        }
                        quarantinedExtensions.forEach { ext ->
                            Text(
                                text = "${ext.name}: ${ext.quarantineReason ?: "not loaded"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.secondaryText
                            )
                        }
                        GlassButton(
                            text = "Manage sources",
                            primary = true,
                            onClick = { showManageDialog = true }
                        )
                    }
                }
            }
        }

        // Sign-in CTA: Explore must never be blank without a clear next step.
        if (activeSource != null && activeSource.supportsSignIn &&
            activeSource.signedInUserName.isNullOrBlank()
        ) {
            item {
                GlassCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md),
                    elevated = true
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(GungunSpacing.xs)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                        ) {
                            Icon(
                                Icons.Rounded.AccountCircle,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(34.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Sign in to ${activeSource.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.primaryText
                                )
                                Text(
                                    text = "Connect your account to see your playlists " +
                                        "and personalized picks.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.secondaryText
                                )
                            }
                            SourceStatusChip(ext = activeSource, isActive = true)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)) {
                            GlassButton(
                                text = "Settings",
                                icon = Icons.Rounded.Settings,
                                onClick = { onOpenExtensionSettings(activeSource.id) },
                                modifier = Modifier.weight(1f)
                            )
                            GlassButton(
                                text = "Sign in",
                                primary = true,
                                onClick = { onRequestLogin(activeSource.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        // Search field
        if (hasSources) {
            item {
                OutlinedTextField(
                    value = onlineState.searchQuery,
                    onValueChange = onSearchQueryChange,
                    placeholder = {
                        Text(
                            "Search songs & albums",
                            color = palette.secondaryText
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = palette.accent) },
                    trailingIcon = {
                        if (onlineState.searchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchQueryChange("") }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = palette.secondaryText)
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(GungunRadii.pill),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.glassBorderStrong,
                        focusedContainerColor = palette.surfaceGlassElevated,
                        unfocusedContainerColor = palette.surfaceGlass,
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = GungunSpacing.md)
                )
            }
        }

        // Active search results
        if (onlineState.searchQuery.isNotBlank()) {
            when {
                onlineState.isSearching -> item { LoadingState("Searching…") }
                onlineState.searchError != null -> item {
                    ErrorState(
                        title = "Search unavailable",
                        message = onlineState.searchError,
                        icon = Icons.Rounded.WifiOff,
                        onRetry = { onSearchQueryChange(onlineState.searchQuery) }
                    )
                }
                onlineState.searchTracks.isEmpty() -> item {
                    EmptyState(
                        icon = Icons.Rounded.Search,
                        title = "No tracks found",
                        message = "No results for \"${onlineState.searchQuery}\"."
                    )
                }
                else -> {
                    item { SectionHeader(title = "Results (${onlineState.searchTracks.size})") }
                    itemsIndexed(onlineState.searchTracks, key = { _, t -> "st_${t.id}" }) { index, track ->
                        SongListItem(
                            track = track,
                            isCurrent = playback.currentTrack?.id == track.id,
                            isPlaying = playback.isPlaying,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlayTracks(onlineState.searchTracks, index, false) },
                            onFavoriteClick = { onToggleFavorite(track.id) },
                            onAddToQueueClick = { onAddToQueue(track) },
                            onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                            onMoreClick = { onTrackMoreClick(track) }
                        )
                    }
                }
            }
            return@LazyColumn
        }

        if (!hasSources) {
            item {
                EmptyState(
                    icon = Icons.Rounded.MusicNote,
                    title = "No online source added",
                    message = "Add a source to play online music. You can browse your offline music in Search.",
                    actionLabel = "Add source",
                    onActionClick = { showAddSourceDialog = true }
                )
            }
            return@LazyColumn
        }

        // ------------------------------------------------------------------
        // TWO DISTINCT DESIGNS BASED ON ACTIVE SOURCE
        // ------------------------------------------------------------------
        if (isLibraryFeedMode) {
            // === YOUTUBE MUSIC DESIGN (Built from scratch) ===
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(GungunSpacing.xs)
                ) {
                    items(YtFilterChip.entries) { chip ->
                        val selected = ytFilter == chip
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(GungunRadii.pill))
                                .background(if (selected) palette.accent else palette.surfaceGlassElevated)
                                .border(
                                    1.dp,
                                    if (selected) palette.accent else palette.glassBorder,
                                    RoundedCornerShape(GungunRadii.pill)
                                )
                                .clickable { ytFilter = chip }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = chip.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) palette.onAccent else palette.primaryText
                            )
                        }
                    }
                }
            }

            // Your Playlists & Library (from LibraryFeedClient when signed in)
            if (ytFilter == YtFilterChip.ALL || ytFilter == YtFilterChip.PLAYLISTS) {
                onlineState.libraryShelves.forEach { libShelf ->
                    if (libShelf.collections.isNotEmpty()) {
                        item { SectionHeader(title = libShelf.title.ifBlank { "Your Playlists" }) }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                                horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                            ) {
                                items(libShelf.collections, key = { "yt_lib_${libShelf.id}_${it.id}" }) { col ->
                                    CollectionSquareCard(
                                        collection = col,
                                        onClick = { onOpenCollection(col) }
                                    )
                                }
                            }
                        }
                    }
                    if (libShelf.tracks.isNotEmpty()) {
                        item { SectionHeader(title = libShelf.title.ifBlank { "Liked & Saved" }) }
                        itemsIndexed(libShelf.tracks.take(8), key = { _, t -> "yt_libtr_${libShelf.id}_${t.id}" }) { idx, track ->
                            SongListItem(
                                track = track,
                                isCurrent = playback.currentTrack?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isFavorite = track.id in favoriteIds,
                                onClick = { onPlayTracks(libShelf.tracks, idx, false) },
                                onFavoriteClick = { onToggleFavorite(track.id) },
                                onAddToQueueClick = { onAddToQueue(track) },
                                onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                                onMoreClick = { onTrackMoreClick(track) }
                            )
                        }
                    }
                }
            }

            // Recently Played + Most Played
            if (ytFilter == YtFilterChip.ALL || ytFilter == YtFilterChip.HISTORY) {
                if (recentlyPlayed.isNotEmpty()) {
                    item { SectionHeader(title = "Recently Played") }
                    item {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                            horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                        ) {
                            itemsIndexed(recentlyPlayed.take(12), key = { _, t -> "yt_rp_${t.id}" }) { index, track ->
                                YouTubeSquareCard(
                                    track = track,
                                    isCurrent = playback.currentTrack?.id == track.id,
                                    onClick = { onPlayTracks(recentlyPlayed, index, false) }
                                )
                            }
                        }
                    }
                }

                if (mostPlayed.isNotEmpty()) {
                    item { SectionHeader(title = "Most Played") }
                    itemsIndexed(mostPlayed.take(5), key = { _, t -> "yt_mp_${t.id}" }) { index, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = GungunSpacing.md, end = GungunSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${index + 1}",
                                style = GungunMonoStyle.copy(fontWeight = FontWeight.Bold),
                                color = palette.accent,
                                modifier = Modifier.width(22.dp)
                            )
                            SongListItem(
                                track = track,
                                isCurrent = playback.currentTrack?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isFavorite = track.id in favoriteIds,
                                onClick = { onPlayTracks(mostPlayed, index, false) },
                                onFavoriteClick = { onToggleFavorite(track.id) },
                                onAddToQueueClick = { onAddToQueue(track) },
                                onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                                onMoreClick = { onTrackMoreClick(track) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // Home Shelves + Trending / Quick Picks
            if (ytFilter == YtFilterChip.ALL || ytFilter == YtFilterChip.TRENDING) {
                when {
                    onlineState.isLoadingTrending -> item { LoadingState("Loading music…") }
                    onlineState.trendingError != null -> item {
                        ErrorState(
                            title = "Couldn't load music",
                            message = onlineState.trendingError,
                            icon = Icons.Rounded.WifiOff,
                            onRetry = onRetryTrending
                        )
                    }
                    onlineState.homeShelves.isEmpty() && onlineState.trendingTracks.isEmpty() -> item {
                        EmptyState(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            title = "No picks yet",
                            message = "Tap Refresh or search above to play music."
                        )
                    }
                    onlineState.homeShelves.isNotEmpty() -> {
                        onlineState.homeShelves.forEach { shelf ->
                            if (shelf.collections.isNotEmpty()) {
                                item { SectionHeader(title = shelf.title) }
                                item {
                                    LazyRow(
                                        contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                                        horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                                    ) {
                                        items(shelf.collections, key = { "yt_col_${shelf.id}_${it.id}" }) { col ->
                                            CollectionSquareCard(
                                                collection = col,
                                                onClick = { onOpenCollection(col) }
                                            )
                                        }
                                    }
                                }
                            }
                            if (shelf.tracks.isNotEmpty()) {
                                item {
                                    SectionHeader(
                                        title = shelf.title,
                                        actionLabel = "Play all",
                                        onActionClick = { onPlayTracks(shelf.tracks, 0, false) }
                                    )
                                }
                                itemsIndexed(shelf.tracks.take(10), key = { _, t -> "yt_sh_${shelf.id}_${t.id}" }) { idx, track ->
                                    SongListItem(
                                        track = track,
                                        isCurrent = playback.currentTrack?.id == track.id,
                                        isPlaying = playback.isPlaying,
                                        isFavorite = track.id in favoriteIds,
                                        onClick = { onPlayTracks(shelf.tracks, idx, false) },
                                        onFavoriteClick = { onToggleFavorite(track.id) },
                                        onAddToQueueClick = { onAddToQueue(track) },
                                        onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                                        onMoreClick = { onTrackMoreClick(track) }
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        item {
                            SectionHeader(
                                title = "Quick Picks & Trending",
                                actionLabel = "Refresh",
                                onActionClick = onRetryTrending
                            )
                        }
                        itemsIndexed(onlineState.trendingTracks, key = { _, t -> "yt_qp_${t.id}" }) { index, track ->
                            SongListItem(
                                track = track,
                                isCurrent = playback.currentTrack?.id == track.id,
                                isPlaying = playback.isPlaying,
                                isFavorite = track.id in favoriteIds,
                                onClick = { onPlayTracks(onlineState.trendingTracks, index, false) },
                                onFavoriteClick = { onToggleFavorite(track.id) },
                                onAddToQueueClick = { onAddToQueue(track) },
                                onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                                onMoreClick = { onTrackMoreClick(track) }
                            )
                        }
                    }
                }
            }
        } else {
            // === JIOSAAVN (DEFAULT) DESIGN ===
            if (recentlyPlayed.isNotEmpty()) {
                item { SectionHeader(title = "Recently Played") }
                item {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                        horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                    ) {
                        itemsIndexed(recentlyPlayed.take(10), key = { _, t -> "sv_rp_${t.id}" }) { index, track ->
                            SaavnPillTrackCard(
                                track = track,
                                isCurrent = playback.currentTrack?.id == track.id,
                                onClick = { onPlayTracks(recentlyPlayed, index, false) }
                            )
                        }
                    }
                }
            }

            when {
                onlineState.isLoadingTrending -> item { LoadingState("Loading music…") }
                onlineState.trendingError != null -> item {
                    ErrorState(
                        title = "Couldn't load music",
                        message = onlineState.trendingError,
                        icon = Icons.Rounded.WifiOff,
                        onRetry = onRetryTrending
                    )
                }
                onlineState.trendingTracks.isEmpty() && onlineState.homeShelves.isEmpty() -> item {
                    EmptyState(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        title = "No tracks yet",
                        message = "Tap Refresh above to reload trending music."
                    )
                }
                else -> {
                    // Featured Hero Spotlight Row
                    if (onlineState.trendingTracks.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = "Featured Spotlight",
                                actionLabel = "Play all",
                                onActionClick = { onPlayTracks(onlineState.trendingTracks, 0, false) }
                            )
                        }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                                horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                            ) {
                                itemsIndexed(onlineState.trendingTracks.take(8), key = { _, t -> "sv_hero_${t.id}" }) { index, track ->
                                    SaavnFeatureCard(
                                        track = track,
                                        isCurrent = playback.currentTrack?.id == track.id,
                                        downloadAvailable = downloadAvailable,
                                        onClick = { onPlayTracks(onlineState.trendingTracks, index, false) },
                                        onQueueClick = { onAddToQueue(track) },
                                        onDownloadClick = { onDownloadTrack(track) }
                                    )
                                }
                            }
                        }
                    }

                    // Collection shelves (Trending Playlists / Albums from Saavn)
                    onlineState.homeShelves.filter { it.collections.isNotEmpty() }.forEach { shelf ->
                        item { SectionHeader(title = shelf.title) }
                        item {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = GungunSpacing.md),
                                horizontalArrangement = Arrangement.spacedBy(GungunSpacing.sm)
                            ) {
                                items(shelf.collections, key = { "sv_col_${shelf.id}_${it.id}" }) { col ->
                                    CollectionSquareCard(
                                        collection = col,
                                        onClick = { onOpenCollection(col) }
                                    )
                                }
                            }
                        }
                    }

                    item {
                        SectionHeader(
                            title = "Trending Songs",
                            actionLabel = "Refresh",
                            onActionClick = onRetryTrending
                        )
                    }
                    itemsIndexed(onlineState.trendingTracks, key = { _, t -> "sv_tr_${t.id}" }) { index, track ->
                        SongListItem(
                            track = track,
                            isCurrent = playback.currentTrack?.id == track.id,
                            isPlaying = playback.isPlaying,
                            isFavorite = track.id in favoriteIds,
                            onClick = { onPlayTracks(onlineState.trendingTracks, index, false) },
                            onFavoriteClick = { onToggleFavorite(track.id) },
                            onAddToQueueClick = { onAddToQueue(track) },
                            onDownloadClick = if (downloadAvailable) ({ onDownloadTrack(track) }) else null,
                            onMoreClick = { onTrackMoreClick(track) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SaavnFeatureCard(
    track: Track,
    isCurrent: Boolean,
    downloadAvailable: Boolean,
    onClick: () -> Unit,
    onQueueClick: () -> Unit,
    onDownloadClick: () -> Unit
) {
    val palette = GungunTheme.palette
    GlassCard(
        modifier = Modifier.width(172.dp),
        elevated = isCurrent,
        contentPadding = PaddingValues(GungunSpacing.xs),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box {
                AlbumArtwork(
                    artworkUri = track.artworkUri,
                    contentDescription = track.title,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                    cornerRadius = GungunRadii.sm
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .align(Alignment.BottomCenter)
                        .clip(RoundedCornerShape(bottomStart = GungunRadii.sm, bottomEnd = GungunRadii.sm))
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                            )
                        )
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onQueueClick,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.PlaylistAdd,
                            contentDescription = "Add to queue",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    if (downloadAvailable) {
                        IconButton(
                            onClick = onDownloadClick,
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                        ) {
                            Icon(
                                Icons.Rounded.Download,
                                contentDescription = "Download",
                                tint = palette.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) palette.accent else palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CollectionSquareCard(
    collection: SourceCollection,
    onClick: () -> Unit
) {
    val palette = GungunTheme.palette
    GlassCard(
        modifier = Modifier.width(142.dp),
        contentPadding = PaddingValues(GungunSpacing.xs),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AlbumArtwork(
                artworkUri = collection.artworkUri,
                contentDescription = collection.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp),
                cornerRadius = GungunRadii.sm
            )
            Text(
                text = collection.title,
                style = MaterialTheme.typography.labelLarge,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            collection.subtitle?.let { sub ->
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.secondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SaavnPillTrackCard(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val palette = GungunTheme.palette
    Row(
        modifier = Modifier
            .width(214.dp)
            .clip(RoundedCornerShape(GungunRadii.md))
            .background(if (isCurrent) palette.accent.copy(alpha = 0.14f) else palette.surfaceGlass)
            .border(
                1.dp,
                if (isCurrent) palette.accent.copy(alpha = 0.4f) else palette.glassBorder,
                RoundedCornerShape(GungunRadii.md)
            )
            .clickable(onClick = onClick)
            .padding(GungunSpacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AlbumArtwork(
            artworkUri = track.artworkUri,
            contentDescription = track.title,
            modifier = Modifier.size(44.dp),
            cornerRadius = GungunRadii.sm
        )
        Spacer(modifier = Modifier.width(GungunSpacing.xs))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (isCurrent) palette.accent else palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.bodySmall,
                color = palette.secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun YouTubeSquareCard(
    track: Track,
    isCurrent: Boolean,
    onClick: () -> Unit
) {
    val palette = GungunTheme.palette
    Column(
        modifier = Modifier
            .width(126.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AlbumArtwork(
            artworkUri = track.artworkUri,
            contentDescription = track.title,
            modifier = Modifier
                .size(126.dp)
                .clip(RoundedCornerShape(GungunRadii.sm)),
            cornerRadius = GungunRadii.sm
        )
        Text(
            text = track.title,
            style = MaterialTheme.typography.labelLarge,
            color = if (isCurrent) palette.accent else palette.primaryText,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}


@Composable
private fun ExtensionSettingRow(
    item: ExtensionSettingItem,
    onUpdate: (ExtensionSettingItem) -> Unit,
    onClick: () -> Unit,
    onTextChange: (String, String) -> Unit = { _, _ -> }
) {
    val palette = GungunTheme.palette
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (item.kind == ExtensionSettingKind.CATEGORY) {
            Text(item.title, style = MaterialTheme.typography.titleMedium, color = palette.accent)
            return@Column
        }
        Text(item.title, style = MaterialTheme.typography.titleSmall, color = palette.primaryText)
        item.summary?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
        }
        when (item.kind) {
            ExtensionSettingKind.TEXT -> {
                var text by remember(item.key, item.textValue) { mutableStateOf(item.textValue) }
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        onTextChange(item.key, it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = palette.primaryText,
                        unfocusedTextColor = palette.primaryText,
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.secondaryText
                    )
                )
                TextButton(onClick = { onUpdate(item.copy(textValue = text)) }) {
                    Text("Save", color = palette.accent)
                }
            }
            ExtensionSettingKind.SWITCH -> Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = item.boolValue,
                    onCheckedChange = { onUpdate(item.copy(boolValue = it)) }
                )
                Spacer(Modifier.width(8.dp))
                Text(if (item.boolValue) "On" else "Off", color = palette.secondaryText)
            }
            ExtensionSettingKind.LIST -> item.entryTitles.forEachIndexed { index, title ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        onUpdate(item.copy(selectedIndices = setOf(index)))
                    }
                ) {
                    RadioButton(
                        selected = index in item.selectedIndices,
                        onClick = { onUpdate(item.copy(selectedIndices = setOf(index))) }
                    )
                    Text(title, color = palette.primaryText)
                }
            }
            ExtensionSettingKind.MULTIPLE_CHOICE -> item.entryTitles.forEachIndexed { index, title ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        val next = item.selectedIndices.toMutableSet()
                        if (index in next) next.remove(index) else next.add(index)
                        onUpdate(item.copy(selectedIndices = next))
                    }
                ) {
                    Checkbox(
                        checked = index in item.selectedIndices,
                        onCheckedChange = { checked ->
                            val next = item.selectedIndices.toMutableSet()
                            if (checked) next.add(index) else next.remove(index)
                            onUpdate(item.copy(selectedIndices = next))
                        }
                    )
                    Text(title, color = palette.primaryText)
                }
            }
            ExtensionSettingKind.SLIDER -> {
                var value by remember(item.key, item.intValue) {
                    mutableStateOf(item.intValue.toFloat())
                }
                Text(value.toInt().toString(), color = palette.secondaryText)
                Slider(
                    value = value,
                    onValueChange = { value = it },
                    onValueChangeFinished = { onUpdate(item.copy(intValue = value.toInt())) },
                    valueRange = item.rangeFrom.toFloat()..item.rangeTo.toFloat()
                )
            }
            ExtensionSettingKind.ACTION -> TextButton(onClick = onClick) {
                Text(item.title, color = palette.accent)
            }
            ExtensionSettingKind.CATEGORY -> Unit
        }
    }
}


@Composable
private fun SourceStatusChip(ext: InstalledExtension, isActive: Boolean) {
    val palette = GungunTheme.palette
    val (label, color) = when {
        ext.quarantined -> "Quarantined" to palette.warning
        ext.id == ExtensionManager.DEFAULT_SOURCE_ID && isActive ->
            "Installed · Default" to palette.success
        ext.id == ExtensionManager.DEFAULT_SOURCE_ID ->
            "Installed · Default" to palette.accent
        !ext.signedInUserName.isNullOrBlank() -> "Signed in" to palette.success
        ext.supportsSignIn -> "Sign-in needed" to palette.accent
        isActive -> "Installed · Active" to palette.success
        else -> "Installed" to palette.secondaryText
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(GungunRadii.pill))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(GungunRadii.pill))
            .padding(horizontal = 10.dp, vertical = 5.dp)
    )
}
