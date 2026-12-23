package app.velotube.player.feature.library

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.velotube.player.BuildConfig
import app.velotube.player.core.designsystem.VeloTheme
import app.velotube.player.core.model.AccentKey
import app.velotube.player.core.model.AppReleaseInfo
import app.velotube.player.core.model.GoogleAccountState
import app.velotube.player.core.model.OfflineDownloadItem
import app.velotube.player.core.model.SyncedYouTubePlaylist
import app.velotube.player.core.model.ThemeMode
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeProfile
import app.velotube.player.core.model.formatFileSize
import coil3.compose.AsyncImage

data class LibraryYouUiState(
    val activeProfile: YouTubeProfile? = null,
    val profiles: List<YouTubeProfile> = emptyList(),
    val isIncognito: Boolean = false,
    val watchLaterCount: Int = 0,
    val historyCount: Int = 0,
    val watchLaterVideos: List<VideoItem> = emptyList(),
    val historyVideos: List<VideoItem> = emptyList(),
    val offlineDownloads: List<OfflineDownloadItem> = emptyList(),
    val googleAccount: GoogleAccountState? = null,
    val isSyncingYouTube: Boolean = false,
    val syncedPlaylists: List<SyncedYouTubePlaylist> = emptyList(),
    val lastYouTubeSyncMs: Long = 0L,
    val syncErrorMessage: String? = null,
    val updateRelease: AppReleaseInfo? = null,
    val isCheckingUpdate: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColorEnabled: Boolean = true,
    val selectedAccent: AccentKey = AccentKey.CRIMSON,
    val sponsorBlockEnabled: Boolean = true,
)

private enum class LibrarySheetMode {
    NONE,
    WATCH_LATER,
    HISTORY,
    DOWNLOADS,
    PLAYLISTS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryYouScreen(
    uiState: LibraryYouUiState,
    onSelectProfile: (YouTubeProfile) -> Unit,
    onToggleIncognito: (Boolean) -> Unit,
    onSignInGoogle: () -> Unit,
    onSyncYouTube: () -> Unit,
    onSignOutGoogle: () -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onPlayOffline: (OfflineDownloadItem) -> Unit,
    onDeleteOffline: (OfflineDownloadItem) -> Unit,
    onRefreshOffline: () -> Unit,
    onCheckUpdate: () -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
    onSelectAccent: (AccentKey) -> Unit,
    onToggleSponsorBlock: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeName = uiState.activeProfile?.name ?: "Pengguna VeloTube"
    val activeInitial = activeName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "V"
    var activeSheet by remember { mutableStateOf(LibrarySheetMode.NONE) }
    var selectedPlaylistId by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Profile header + Multi-Profile switcher chips
        item(key = "profile_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        val photo = uiState.googleAccount?.photoUrl
                        if (!uiState.isIncognito && !photo.isNullOrBlank()) {
                            AsyncImage(
                                model = photo,
                                contentDescription = uiState.googleAccount.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Text(
                                text = if (uiState.isIncognito) "INC" else activeInitial,
                                style = if (uiState.isIncognito) {
                                    MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                                } else {
                                    MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                                },
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = if (uiState.isIncognito) {
                                "Mode Penyamaran"
                            } else {
                                uiState.googleAccount?.displayName ?: activeName
                            },
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (uiState.isIncognito) {
                                "Riwayat tontonan dijeda sementara"
                            } else {
                                uiState.googleAccount?.email
                                    ?: "${uiState.profiles.size.coerceAtLeast(1)} profil lokal tersedia"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (uiState.profiles.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(items = uiState.profiles, key = { it.id }) { profile ->
                            FilterChip(
                                selected = uiState.activeProfile?.id == profile.id,
                                onClick = { onSelectProfile(profile) },
                                label = { Text(profile.name) },
                            )
                        }
                    }
                }
            }
        }

        // Google Account & 2-Way YouTube Sync Card
        item(key = "google_youtube_sync_card") {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (uiState.googleAccount != null) {
                                    "Akun Google & YouTube Terhubung"
                                } else {
                                    "Masuk Akun Google"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (uiState.googleAccount != null) {
                                    "Sinkron playlist, channel, like, & komentar 2 arah"
                                } else {
                                    "Tarik langganan, playlist, serta like & komentar langsung ke YouTube"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (uiState.googleAccount == null) {
                        Button(
                            onClick = onSignInGoogle,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Masuk dengan Google")
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = onSyncYouTube,
                                enabled = !uiState.isSyncingYouTube,
                                modifier = Modifier.weight(1f),
                            ) {
                                if (uiState.isSyncingYouTube) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (uiState.isSyncingYouTube) "Menyinkronkan..." else "Sinkron YouTube")
                            }
                            OutlinedButton(onClick = onSignOutGoogle) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = "Keluar",
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (uiState.lastYouTubeSyncMs > 0L && uiState.syncErrorMessage.isNullOrBlank()) {
                            val formattedTime = remember(uiState.lastYouTubeSyncMs) {
                                java.text.SimpleDateFormat("dd MMM HH:mm", java.util.Locale("id", "ID"))
                                    .format(java.util.Date(uiState.lastYouTubeSyncMs))
                            }
                            Text(
                                text = "Sinkron terakhir: $formattedTime • ${uiState.syncedPlaylists.size} playlist tersimpan",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    uiState.syncErrorMessage?.takeIf { it.isNotBlank() }?.let { errText ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = errText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }

        // Incognito banner/toggle
        item(key = "incognito_banner") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (uiState.isIncognito) {
                    MaterialTheme.colorScheme.tertiaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PrivacyTip,
                        contentDescription = null,
                        tint = if (uiState.isIncognito) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mode Incognito",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (uiState.isIncognito) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Text(
                            text = if (uiState.isIncognito) {
                                "Aktif • aktivitas tidak disimpan ke riwayat"
                            } else {
                                "Tonton tanpa menyimpan riwayat & pencarian"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (uiState.isIncognito) {
                                MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Switch(
                        checked = uiState.isIncognito,
                        onCheckedChange = onToggleIncognito,
                    )
                }
            }
        }

        // Quick-access cards: Tonton Nanti, Riwayat, Playlist YouTube, Unduhan Offline
        item(key = "quick_access_cards") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Koleksi Cepat",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickAccessCard(
                        icon = Icons.Rounded.WatchLater,
                        title = "Tonton Nanti",
                        subtitle = "${uiState.watchLaterCount} video",
                        onClick = { activeSheet = LibrarySheetMode.WATCH_LATER },
                        modifier = Modifier.weight(1f),
                    )
                    QuickAccessCard(
                        icon = Icons.Rounded.History,
                        title = "Riwayat",
                        subtitle = "${uiState.historyCount} video",
                        onClick = { activeSheet = LibrarySheetMode.HISTORY },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuickAccessCard(
                        icon = Icons.Rounded.DownloadDone,
                        title = "Unduhan Offline",
                        subtitle = "${uiState.offlineDownloads.size} file",
                        onClick = {
                            onRefreshOffline()
                            activeSheet = LibrarySheetMode.DOWNLOADS
                        },
                        modifier = Modifier.weight(1f),
                    )
                    QuickAccessCard(
                        icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                        title = "Playlist YT",
                        subtitle = "${uiState.syncedPlaylists.size} daftar",
                        onClick = {
                            if (uiState.syncedPlaylists.isEmpty() && uiState.googleAccount != null) {
                                onSyncYouTube()
                            }
                            activeSheet = LibrarySheetMode.PLAYLISTS
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Appearance & playback extensions section
        item(key = "appearance_section") {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ColorLens,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Tampilan",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    // Theme selector: Gelap / Terang / Sistem
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Tema",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        val options = listOf(
                            ThemeMode.DARK to "Gelap",
                            ThemeMode.LIGHT to "Terang",
                            ThemeMode.SYSTEM to "Sistem",
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            options.forEachIndexed { index, (mode, label) ->
                                SegmentedButton(
                                    selected = uiState.themeMode == mode,
                                    onClick = { onSelectThemeMode(mode) },
                                    shape = SegmentedButtonDefaults.itemShape(
                                        index = index,
                                        count = options.size,
                                    ),
                                    label = { Text(label) },
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        icon = Icons.Rounded.DarkMode,
                        title = "Dynamic Color",
                        subtitle = "Sesuaikan palet warna dari wallpaper Android",
                        checked = uiState.dynamicColorEnabled,
                        onCheckedChange = onToggleDynamicColor,
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "5 Aksen Profil",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            AccentKey.entries.forEach { accent ->
                                val isSelected = uiState.selectedAccent == accent
                                val swatchColor = accentPreviewColor(accent)
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.clickable { onSelectAccent(accent) },
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(swatchColor)
                                            .border(
                                                width = if (isSelected) 3.dp else 0.dp,
                                                color = if (isSelected) {
                                                    MaterialTheme.colorScheme.onSurface
                                                } else {
                                                    Color.Transparent
                                                },
                                                shape = CircleShape,
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Dipilih",
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = accentDisplayLabel(accent),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingsToggleRow(
                        icon = Icons.Rounded.Block,
                        title = "SponsorBlock",
                        subtitle = "Lewati otomatis segmen sponsor, intro, dan outro",
                        checked = uiState.sponsorBlockEnabled,
                        iconTint = VeloTheme.extendedColors.sponsor,
                        onCheckedChange = onToggleSponsorBlock,
                    )
                }
            }
        }

        // In-App Auto-Update Card
        item(key = "app_update_card") {
            val rel = uiState.updateRelease
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "VeloTube v${BuildConfig.VERSION_NAME} (Native)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (rel?.hasUpdate == true) {
                                "Pembaruan ${rel.tagName} siap diunduh"
                            } else {
                                "Cek pembaruan APK terbaru dari GitHub Releases"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onCheckUpdate,
                        enabled = !uiState.isCheckingUpdate,
                    ) {
                        if (uiState.isCheckingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text(if (rel?.hasUpdate == true) "Perbarui" else "Cek Update")
                        }
                    }
                }
            }
        }
    }

    // Interactive Playable Bottom Sheets for Tonton Nanti, Riwayat, Unduhan Offline, & Playlist YouTube
    if (activeSheet != LibrarySheetMode.NONE) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { activeSheet = LibrarySheetMode.NONE },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 28.dp),
            ) {
                when (activeSheet) {
                    LibrarySheetMode.WATCH_LATER -> {
                        SheetVideoList(
                            title = "Tonton Nanti (${uiState.watchLaterVideos.size})",
                            emptyMessage = "Belum ada video disimpan ke Tonton Nanti.",
                            videos = uiState.watchLaterVideos,
                            onSelect = { video ->
                                activeSheet = LibrarySheetMode.NONE
                                onPlayVideo(video)
                            },
                        )
                    }

                    LibrarySheetMode.HISTORY -> {
                        SheetVideoList(
                            title = "Riwayat Tontonan (${uiState.historyVideos.size})",
                            emptyMessage = "Belum ada riwayat tontonan.",
                            videos = uiState.historyVideos,
                            onSelect = { video ->
                                activeSheet = LibrarySheetMode.NONE
                                onPlayVideo(video)
                            },
                        )
                    }

                    LibrarySheetMode.PLAYLISTS -> {
                        val playlists = uiState.syncedPlaylists
                        val activePl = playlists.firstOrNull { it.id == selectedPlaylistId }
                            ?: playlists.firstOrNull()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Playlist YouTube (${playlists.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onSyncYouTube) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Sinkron ulang")
                            }
                        }
                        if (playlists.isNotEmpty()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(playlists, key = { it.id }) { pl ->
                                    FilterChip(
                                        selected = activePl?.id == pl.id,
                                        onClick = { selectedPlaylistId = pl.id },
                                        label = { Text("${pl.name} (${pl.items.size})") },
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SheetVideoList(
                            title = null,
                            emptyMessage = if (uiState.googleAccount == null) {
                                "Masuk akun Google terlebih dahulu untuk menarik playlist YouTube."
                            } else {
                                "Belum ada video di playlist ini. Ketuk segarkan untuk sinkron."
                            },
                            videos = activePl?.items.orEmpty(),
                            onSelect = { video ->
                                activeSheet = LibrarySheetMode.NONE
                                onPlayVideo(video)
                            },
                        )
                    }

                    LibrarySheetMode.DOWNLOADS -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Unduhan Offline (${uiState.offlineDownloads.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = onRefreshOffline) {
                                Icon(Icons.Rounded.Refresh, contentDescription = "Segarkan")
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        if (uiState.offlineDownloads.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp)
                                    .padding(horizontal = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "Belum ada unduhan di Download/VeloTube. Tekan Unduh pada video untuk menyimpan.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(uiState.offlineDownloads, key = { it.id }) { item ->
                                    Surface(
                                        onClick = {
                                            activeSheet = LibrarySheetMode.NONE
                                            onPlayOffline(item)
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.PlayArrow,
                                                    contentDescription = "Putar offline",
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.title,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = buildString {
                                                        append(item.format)
                                                        if (item.sizeBytes > 0L) {
                                                            append(" • ")
                                                            append(formatFileSize(item.sizeBytes))
                                                        }
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            IconButton(onClick = { onDeleteOffline(item) }) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Delete,
                                                    contentDescription = "Hapus file",
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    LibrarySheetMode.NONE -> Unit
                }
            }
        }
    }
}

@Composable
private fun SheetVideoList(
    title: String?,
    emptyMessage: String,
    videos: List<VideoItem>,
    onSelect: (VideoItem) -> Unit,
) {
    if (title != null) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (videos.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = emptyMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(videos, key = { it.videoId }) { video ->
                Surface(
                    onClick = { onSelect(video) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AsyncImage(
                            model = video.thumbnail,
                            contentDescription = video.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(96.dp)
                                .height(54.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = video.title,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = video.channelName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickAccessCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    iconTint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

private fun accentDisplayLabel(accent: AccentKey): String {
    return when (accent) {
        AccentKey.CRIMSON -> "Crimson"
        AccentKey.AMBER -> "Amber"
        AccentKey.SKY -> "Sky"
        AccentKey.EMERALD -> "Emerald"
        AccentKey.VIOLET -> "Violet"
    }
}

private fun accentPreviewColor(accent: AccentKey): Color {
    return when (accent) {
        AccentKey.CRIMSON -> Color(0xFFE53935)
        AccentKey.AMBER -> Color(0xFFF59E0B)
        AccentKey.SKY -> Color(0xFF0EA5E9)
        AccentKey.EMERALD -> Color(0xFF10B981)
        AccentKey.VIOLET -> Color(0xFF8B5CF6)
    }
}
