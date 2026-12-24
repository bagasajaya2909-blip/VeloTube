package app.velotube.player

import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.formatFileSize
import app.velotube.player.feature.feed.HomeScreen
import app.velotube.player.feature.feed.ShortsScreen
import app.velotube.player.feature.library.LibraryYouScreen
import app.velotube.player.feature.library.SubscriptionsScreen
import app.velotube.player.feature.player.VeloPlayerStage
import app.velotube.player.feature.watch.WatchSheetContainer

@OptIn(UnstableApi::class)
@Composable
fun VeloNavHost(
    viewModel: VeloViewModel,
    isInPipMode: Boolean,
    onRequestPip: () -> Unit,
    onShareVideo: (VideoItem) -> Unit,
    onRequestGoogleSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val selectedTab by viewModel.selectedTab.collectAsState()
    val homeState by viewModel.homeState.collectAsState()
    val shortsState by viewModel.shortsState.collectAsState()
    val subscriptionsState by viewModel.subscriptionsState.collectAsState()
    val libraryState by viewModel.libraryState.collectAsState()
    val watchState by viewModel.watchState.collectAsState()
    val isWatchMini by viewModel.isWatchMini.collectAsState()
    val playbackState by viewModel.playerController.uiState.collectAsState()
    val updateRelease by viewModel.updateRelease.collectAsState()
    val showUpdateDialog by viewModel.showUpdateDialog.collectAsState()

    var updateBannerDismissed by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val isFullscreenOrPip = playbackState.isFullscreen || isInPipMode
    val showBottomBar = !isFullscreenOrPip && (watchState == null || isWatchMini)
    val latestIsFullscreenOrPip by rememberUpdatedState(isFullscreenOrPip)
    val latestIsInPipMode by rememberUpdatedState(isInPipMode)
    val latestOnRequestPip by rememberUpdatedState(onRequestPip)

    // Persistent movable player slot so Watch <-> MiniPlayer <-> Fullscreen <-> PiP
    // reuse the exact same VeloPlayerStage (WebView / PlayerView) instance without reloading.
    val sharedPlayerStage = remember(viewModel) {
        movableContentOf {
            VeloPlayerStage(
                controller = viewModel.playerController,
                modifier = Modifier.fillMaxSize(),
                onRequestPip = if (latestIsInPipMode) null else latestOnRequestPip,
                onNextVideo = { viewModel.playNextRelated() },
                onRetry = { viewModel.retryCurrentVideo() },
                onMinimize = {
                    if (latestIsFullscreenOrPip) {
                        viewModel.playerController.exitFullscreen()
                    }
                    viewModel.collapseWatchToMini()
                },
            )
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (!isFullscreenOrPip) {
            Scaffold(
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.padding(
                            bottom = if (watchState != null && isWatchMini) 72.dp else 0.dp,
                        ),
                    )
                },
                bottomBar = {
                    if (showBottomBar) {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedTab == VeloTab.HOME,
                                onClick = { viewModel.selectTab(VeloTab.HOME) },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Beranda") },
                                label = { Text(VeloTab.HOME.label) },
                            )
                            NavigationBarItem(
                                selected = selectedTab == VeloTab.SHORTS,
                                onClick = { viewModel.selectTab(VeloTab.SHORTS) },
                                icon = { Icon(Icons.Rounded.VideoLibrary, contentDescription = "Shorts") },
                                label = { Text(VeloTab.SHORTS.label) },
                            )
                            NavigationBarItem(
                                selected = selectedTab == VeloTab.SUBSCRIPTIONS,
                                onClick = { viewModel.selectTab(VeloTab.SUBSCRIPTIONS) },
                                icon = { Icon(Icons.Rounded.Subscriptions, contentDescription = "Langganan") },
                                label = { Text(VeloTab.SUBSCRIPTIONS.label) },
                            )
                            NavigationBarItem(
                                selected = selectedTab == VeloTab.YOU,
                                onClick = { viewModel.selectTab(VeloTab.YOU) },
                                icon = { Icon(Icons.Rounded.Person, contentDescription = "Anda") },
                                label = { Text(VeloTab.YOU.label) },
                            )
                        }
                    }
                },
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    // Slim In-App Update Available Banner
                    val availableRelease = updateRelease
                    if (availableRelease?.hasUpdate == true && !updateBannerDismissed) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Pembaruan ${availableRelease.tagName} tersedia!",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { viewModel.openUpdateDialog() }) {
                                    Text("Perbarui")
                                }
                                IconButton(
                                    onClick = { updateBannerDismissed = true },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Tutup",
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (selectedTab) {
                            VeloTab.HOME -> HomeScreen(
                                uiState = homeState,
                                onRefresh = { viewModel.loadHomeFeed(forceRefresh = true) },
                                onCategorySelected = { viewModel.selectHomeCategory(it) },
                                onSearchQueryChanged = { viewModel.updateSearchQuery(it) },
                                onSearchSubmitted = { viewModel.submitSearch(it) },
                                onRemoveRecentSearch = { viewModel.removeRecentSearch(it) },
                                onVideoClick = { viewModel.openVideo(it) },
                                onWatchLater = { viewModel.toggleWatchLater(it) },
                                onShare = onShareVideo,
                                onNotInterested = { viewModel.markNotInterested(it) },
                                onBlockChannel = { viewModel.blockChannel(it) },
                                onLoadMore = { viewModel.loadMoreHomeFeed() },
                                onChannelClick = { channelId ->
                                    viewModel.selectSubscriptionChannel(channelId)
                                    viewModel.selectTab(VeloTab.SUBSCRIPTIONS)
                                },
                            )

                            VeloTab.SHORTS -> ShortsScreen(
                                uiState = shortsState,
                                onRefresh = { viewModel.loadShortsFeed(forceRefresh = true) },
                                onActiveShortChanged = { viewModel.onActiveShortChanged(it) },
                                onToggleLike = { viewModel.toggleLike(it) },
                                onToggleDislike = { viewModel.toggleDislike(it) },
                                onOpenComments = { viewModel.openShortComments(it) },
                                onToggleSave = { viewModel.toggleWatchLater(it) },
                                onShare = onShareVideo,
                                onToggleSubscribe = { viewModel.toggleSubscribe(it) },
                                onLoadMore = { viewModel.loadMoreShortsFeed() },
                                onChannelClick = { channelId ->
                                    viewModel.selectSubscriptionChannel(channelId)
                                    viewModel.selectTab(VeloTab.SUBSCRIPTIONS)
                                },
                                onOpenVideo = { video -> viewModel.openVideo(video) },
                            )

                            VeloTab.SUBSCRIPTIONS -> SubscriptionsScreen(
                                uiState = subscriptionsState,
                                onRefresh = { viewModel.loadSubscriptionsFeed(forceRefresh = true) },
                                onChannelSelected = { viewModel.selectSubscriptionChannel(it) },
                                onFilterSelected = { viewModel.selectSubscriptionFilter(it) },
                                onVideoClick = { viewModel.openVideo(it) },
                                onWatchLater = { viewModel.toggleWatchLater(it) },
                                onShare = onShareVideo,
                                onNotInterested = { viewModel.markNotInterested(it) },
                                onBlockChannel = { viewModel.blockChannel(it) },
                            )

                            VeloTab.YOU -> LibraryYouScreen(
                                uiState = libraryState,
                                onSelectProfile = { viewModel.selectProfile(it) },
                                onToggleIncognito = { viewModel.setIncognitoMode(it) },
                                onSignInGoogle = onRequestGoogleSignIn,
                                onSyncYouTube = { viewModel.syncYouTubeAccount() },
                                onSignOutGoogle = { viewModel.signOutGoogle() },
                                onPlayVideo = { viewModel.openVideo(it) },
                                onPlayOffline = { viewModel.playOfflineDownload(it) },
                                onDeleteOffline = { viewModel.deleteOfflineDownload(it) },
                                onRefreshOffline = { viewModel.refreshOfflineDownloads() },
                                onCheckUpdate = { viewModel.checkForAppUpdate(silent = false) },
                                onSelectThemeMode = { viewModel.setThemeMode(it) },
                                onToggleDynamicColor = { viewModel.setDynamicColor(it) },
                                onSelectAccent = { viewModel.setAccentKey(it) },
                                onToggleSponsorBlock = { viewModel.setSponsorBlockEnabled(it) },
                            )
                        }
                    }
                }
            }
        }

        // Persistent player host — never detaches across Watch <-> Mini-Player or Fullscreen/PiP
        val activeWatch = watchState
        if (activeWatch != null) {
            if (isFullscreenOrPip) {
                Box(modifier = Modifier.fillMaxSize()) {
                    sharedPlayerStage()
                }
            } else {
                Box(
                    modifier = if (isWatchMini) {
                        Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 80.dp)
                            .fillMaxWidth()
                    } else {
                        Modifier.fillMaxSize()
                    },
                ) {
                    WatchSheetContainer(
                        uiState = activeWatch,
                        isMini = isWatchMini,
                        onCollapseToMini = { viewModel.collapseWatchToMini() },
                        onExpandFromMini = { viewModel.expandWatchFromMini() },
                        onDismissMini = { viewModel.dismissMiniPlayer() },
                        onTogglePlayPause = { viewModel.playerController.togglePlayPause() },
                        onToggleSubscribe = { viewModel.toggleSubscribe(activeWatch.video) },
                        onToggleLike = { viewModel.toggleLike(activeWatch.video) },
                        onToggleDislike = { viewModel.toggleDislike(activeWatch.video) },
                        onShare = onShareVideo,
                        onWatchLater = { viewModel.toggleWatchLater(it) },
                        onToggleAudioMode = { viewModel.playerController.toggleAudioMode() },
                        onEnterPip = onRequestPip,
                        onSeekToChapter = { viewModel.seekToChapter(it) },
                        onRelatedVideoClick = { viewModel.openVideo(it) },
                        onNotInterested = { viewModel.markNotInterested(it) },
                        onBlockChannel = { viewModel.blockChannel(it) },
                        onChannelClick = { channelId ->
                            viewModel.collapseWatchToMini()
                            viewModel.selectSubscriptionChannel(channelId)
                            viewModel.selectTab(VeloTab.SUBSCRIPTIONS)
                        },
                        onDownloadOption = { url, formatLabel, ext, mimeType ->
                            viewModel.downloadVideoOption(
                                video = activeWatch.video,
                                url = url,
                                formatLabel = formatLabel,
                                ext = ext,
                                mimeType = mimeType,
                            )
                        },
                        onQuickDownload = { preferAudio ->
                            viewModel.quickDownloadCurrentVideo(preferAudio)
                        },
                        onPostComment = { text -> viewModel.postComment(activeWatch.video.videoId, text) },
                        onReplyComment = { parentId, text ->
                            viewModel.replyComment(activeWatch.video.videoId, parentId, text)
                        },
                        playerSlot = { _ ->
                            sharedPlayerStage()
                        },
                    )
                }
            }
        }

        // In-App Auto-Update Dialog
        if (showUpdateDialog) {
            val rel = updateRelease
            AlertDialog(
                onDismissRequest = { viewModel.dismissUpdateDialog() },
                title = {
                    Text(
                        text = if (rel?.hasUpdate == true) {
                            "Pembaruan ${rel.tagName} Tersedia"
                        } else {
                            "VeloTube Sudah Terbaru"
                        },
                    )
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = "Versi terpasang: v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (rel?.hasUpdate == true) {
                            if (rel.apkSizeBytes > 0L) {
                                Text(
                                    text = "Ukuran APK: ${formatFileSize(rel.apkSizeBytes)} (bisa langsung update tanpa uninstall)",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (rel.notes.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Text(
                                        text = rel.notes,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(10.dp),
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Kamu sudah menggunakan rilis terbaru (${rel?.tagName ?: "v${BuildConfig.VERSION_NAME}"}).",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                },
                confirmButton = {
                    if (rel?.hasUpdate == true) {
                        Button(onClick = { viewModel.downloadLatestUpdateApk() }) {
                            Text("Unduh APK")
                        }
                    } else {
                        Button(onClick = { viewModel.dismissUpdateDialog() }) {
                            Text("Tutup")
                        }
                    }
                },
                dismissButton = {
                    if (rel?.hasUpdate == true) {
                        TextButton(
                            onClick = {
                                viewModel.dismissUpdateDialog()
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.htmlUrl)))
                                }
                            },
                        ) {
                            Text("Buka GitHub")
                        }
                    }
                },
            )
        }
    }
}
