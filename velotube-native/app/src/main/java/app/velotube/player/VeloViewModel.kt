package app.velotube.player

import android.content.Intent
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import app.velotube.player.core.auth.ConsentRequiredException
import app.velotube.player.core.auth.GoogleYouTubeAuthManager
import app.velotube.player.core.database.BlockedChannelEntity
import app.velotube.player.core.database.HiddenVideoEntity
import app.velotube.player.core.database.ProfileEntity
import app.velotube.player.core.database.RecentSearchEntity
import app.velotube.player.core.database.SubscriptionEntity
import app.velotube.player.core.database.WatchHistoryEntity
import app.velotube.player.core.database.WatchLaterEntity
import app.velotube.player.core.database.toEntity
import app.velotube.player.core.database.toModel
import app.velotube.player.core.database.toVideoItem
import app.velotube.player.core.datastore.VeloPreferencesState
import app.velotube.player.core.model.AccentKey
import app.velotube.player.core.model.AppReleaseInfo
import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.DislikeStats
import app.velotube.player.core.model.GoogleAccountState
import app.velotube.player.core.model.HomeCategory
import app.velotube.player.core.model.OfflineDownloadItem
import app.velotube.player.core.model.StreamCandidate
import app.velotube.player.core.model.SyncedYouTubePlaylist
import app.velotube.player.core.model.ThemeMode
import app.velotube.player.core.model.UserVideoRating
import app.velotube.player.core.model.VideoChapter
import app.velotube.player.core.model.VideoDetail
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeComment
import app.velotube.player.core.model.YouTubeProfile
import app.velotube.player.core.network.YouTubeApiErrorCode
import app.velotube.player.core.network.YouTubeApiException
import app.velotube.player.core.network.YouTubeUrlParser
import app.velotube.player.feature.feed.HomeUiState
import app.velotube.player.feature.feed.ShortsUiState
import app.velotube.player.feature.library.LibraryYouUiState
import app.velotube.player.feature.library.SubscriptionFilter
import app.velotube.player.feature.library.SubscriptionsUiState
import app.velotube.player.feature.watch.WatchUiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class VeloTab(val label: String) {
    HOME("Beranda"),
    SHORTS("Shorts"),
    SUBSCRIPTIONS("Langganan"),
    YOU("Anda"),
}

@OptIn(UnstableApi::class)
class VeloViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val database = container.database
    private val preferences = container.preferences
    private val repository = container.youTubeRepository
    private val sponsorBlock = container.sponsorBlockClient
    private val rydClient = container.returnYouTubeDislikeClient
    private val authManager = container.authManager
    private val youTubeAccountApi = container.youTubeAccountApi
    private val downloadRepository = container.downloadRepository
    private val updateChecker = container.appUpdateChecker
    val playerController = container.playerController
    private val playlistJson = Json { ignoreUnknownKeys = true }

    private val _selectedTab = MutableStateFlow(VeloTab.HOME)
    val selectedTab: StateFlow<VeloTab> = _selectedTab.asStateFlow()

    private val _preferencesState = MutableStateFlow(VeloPreferencesState())
    val preferencesState: StateFlow<VeloPreferencesState> = _preferencesState.asStateFlow()

    private val _homeState = MutableStateFlow(HomeUiState(isLoading = true))
    val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

    private val _shortsState = MutableStateFlow(ShortsUiState(isLoading = false))
    val shortsState: StateFlow<ShortsUiState> = _shortsState.asStateFlow()

    private val _subscriptionsState = MutableStateFlow(SubscriptionsUiState(isLoading = false))
    val subscriptionsState: StateFlow<SubscriptionsUiState> = _subscriptionsState.asStateFlow()

    private val _libraryState = MutableStateFlow(LibraryYouUiState())
    val libraryState: StateFlow<LibraryYouUiState> = _libraryState.asStateFlow()

    private val _watchState = MutableStateFlow<WatchUiState?>(null)
    val watchState: StateFlow<WatchUiState?> = _watchState.asStateFlow()

    private val _isWatchMini = MutableStateFlow(false)
    val isWatchMini: StateFlow<Boolean> = _isWatchMini.asStateFlow()

    private val _historyVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val historyVideos: StateFlow<List<VideoItem>> = _historyVideos.asStateFlow()

    private val _watchLaterVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val watchLaterVideos: StateFlow<List<VideoItem>> = _watchLaterVideos.asStateFlow()

    private val _updateRelease = MutableStateFlow<AppReleaseInfo?>(null)
    val updateRelease: StateFlow<AppReleaseInfo?> = _updateRelease.asStateFlow()

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _consentIntentEvents = MutableSharedFlow<Intent>(extraBufferCapacity = 2)
    val consentIntentEvents: SharedFlow<Intent> = _consentIntentEvents.asSharedFlow()

    private val _basicSignInFallbackEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val basicSignInFallbackEvents: SharedFlow<Unit> = _basicSignInFallbackEvents.asSharedFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private var rawHomeVideos: List<VideoItem> = emptyList()
    private var homeContinuationToken: String? = null
    private var homePageIndex: Int = 0
    private var shortsContinuationToken: String? = null
    private var shortsPageIndex: Int = 0
    private var hiddenVideoIds: Set<String> = emptySet()
    private var blockedChannelKeys: Set<String> = emptySet()
    private var subscribedChannelIds: Set<String> = emptySet()
    private var watchLaterIds: Set<String> = emptySet()
    private var likedVideoIds: Set<String> = emptySet()
    private var dislikedVideoIds: Set<String> = emptySet()
    private var watchedProgressMap: Map<String, Float> = emptyMap()
    private var currentSubscriptions: List<ChannelSubscription> = emptyList()
    private var currentProfileId: String = VeloPreferencesState.DEFAULT_PROFILE_ID

    private var profileObserveJob: Job? = null
    private var homeLoadJob: Job? = null
    private var homeLoadMoreJob: Job? = null
    private var shortsLoadJob: Job? = null
    private var shortsLoadMoreJob: Job? = null
    private var subscriptionsLoadJob: Job? = null
    private var watchLoadJob: Job? = null

    init {
        _libraryState.update { it.copy(googleAccount = authManager.currentAccount()) }
        ensureDefaultProfileAndObserve()
        observePlayerState()
        refreshOfflineDownloads()
        viewModelScope.launch {
            delay(3500L)
            checkForAppUpdate(silent = true)
        }
    }

    private fun ensureDefaultProfileAndObserve() {
        viewModelScope.launch {
            if (database.profileDao().getProfile(VeloPreferencesState.DEFAULT_PROFILE_ID) == null) {
                database.profileDao().upsert(
                    ProfileEntity(
                        id = VeloPreferencesState.DEFAULT_PROFILE_ID,
                        name = "Utama",
                        accent = AccentKey.CRIMSON.name,
                    ),
                )
            }
        }

        viewModelScope.launch {
            combine(
                preferences.state,
                database.profileDao().observeProfiles(),
                database.offlineDownloadDao().observeDownloads(),
            ) { prefs, profileEntities, downloadEntities ->
                Triple(prefs, profileEntities.map { it.toModel() }, downloadEntities.map { it.toModel() })
            }.collectLatest { (prefs, profiles, downloads) ->
                _preferencesState.value = prefs
                val activeProfile = profiles.firstOrNull { it.id == prefs.activeProfileId }
                    ?: profiles.firstOrNull()
                    ?: YouTubeProfile(id = VeloPreferencesState.DEFAULT_PROFILE_ID, name = "Utama")

                val persistedPlaylists = runCatching {
                    playlistJson.decodeFromString<List<SyncedYouTubePlaylist>>(prefs.syncedPlaylistsJson)
                }.getOrDefault(emptyList())

                _libraryState.update { current ->
                    current.copy(
                        activeProfile = activeProfile,
                        profiles = profiles.ifEmpty { listOf(activeProfile) },
                        isIncognito = prefs.incognitoMode,
                        offlineDownloads = downloads,
                        themeMode = prefs.themeMode,
                        dynamicColorEnabled = prefs.useDynamicColor,
                        selectedAccent = prefs.accentKey,
                        sponsorBlockEnabled = prefs.sponsorBlockEnabled,
                        syncedPlaylists = if (persistedPlaylists.isNotEmpty() || current.googleAccount == null) {
                            persistedPlaylists
                        } else {
                            current.syncedPlaylists
                        },
                        lastYouTubeSyncMs = prefs.lastYouTubeSyncMs,
                    )
                }

                if (currentProfileId != activeProfile.id || profileObserveJob == null) {
                    currentProfileId = activeProfile.id
                    observeProfileScopedData(activeProfile.id)
                    loadHomeFeed(forceRefresh = false)
                }
            }
        }
    }

    private fun observeProfileScopedData(profileId: String) {
        profileObserveJob?.cancel()
        profileObserveJob = viewModelScope.launch {
            launch {
                database.subscriptionDao().observeSubscriptions(profileId).collect { entities ->
                    val subs = entities.map { it.toModel() }
                    currentSubscriptions = subs
                    subscribedChannelIds = subs.map { it.channelId }.toSet()
                    _subscriptionsState.update { it.copy(channels = subs) }
                    _shortsState.update { it.copy(subscribedChannelIds = subscribedChannelIds) }
                    _watchState.update { state ->
                        state?.copy(isSubscribed = state.video.channelId in subscribedChannelIds)
                    }
                    if (_selectedTab.value == VeloTab.SUBSCRIPTIONS && subs.isNotEmpty()) {
                        loadSubscriptionsFeed(forceRefresh = false)
                    }
                }
            }

            launch {
                database.watchHistoryDao().observeHistory(profileId).collect { entities ->
                    val videos = entities.map { it.toVideoItem() }
                    _historyVideos.value = videos
                    watchedProgressMap = entities.associate { entity ->
                        val ratio = if (entity.durationSec > 0) {
                            (entity.watchedSec.toFloat() / entity.durationSec.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        entity.videoId to ratio
                    }
                    _homeState.update { it.copy(watchedProgressMap = watchedProgressMap) }
                    _subscriptionsState.update { it.copy(watchedProgressMap = watchedProgressMap) }
                    _watchState.update { it?.copy(watchedProgressMap = watchedProgressMap) }
                    _libraryState.update { it.copy(historyCount = entities.size, historyVideos = videos) }
                }
            }

            launch {
                database.watchLaterDao().observeWatchLater(profileId).collect { entities ->
                    val videos = entities.map { it.toVideoItem() }
                    _watchLaterVideos.value = videos
                    watchLaterIds = videos.map { it.videoId }.toSet()
                    _shortsState.update { it.copy(savedVideoIds = watchLaterIds) }
                    _watchState.update { state ->
                        state?.copy(isSavedWatchLater = state.video.videoId in watchLaterIds)
                    }
                    _libraryState.update { it.copy(watchLaterCount = entities.size, watchLaterVideos = videos) }
                }
            }

            launch {
                database.hiddenVideoDao().observeHiddenVideoIds(profileId).collect { ids ->
                    hiddenVideoIds = ids.toSet()
                    applyHomeFilters()
                }
            }

            launch {
                database.blockedChannelDao().observeBlockedChannels(profileId).collect { blocked ->
                    blockedChannelKeys = blocked.map { it.channelKey.lowercase() }.toSet()
                    applyHomeFilters()
                }
            }

            launch {
                database.recentSearchDao().observeRecentSearches(profileId).collect { entities ->
                    _homeState.update { it.copy(recentSearches = entities.map { s -> s.query }) }
                }
            }
        }
    }

    private fun observePlayerState() {
        viewModelScope.launch {
            playerController.uiState.collect { playback ->
                _watchState.update { state ->
                    state?.copy(
                        isPlaying = playback.isPlaying,
                        isAudioMode = playback.isAudioMode,
                        durationSec = (playback.durationMs / 1000L).coerceAtLeast(state.video.durationSec.toLong()),
                    )
                }
            }
        }

        viewModelScope.launch {
            playerController.positionMs.collect { posMs ->
                val posSec = (posMs / 1000L).coerceAtLeast(0L)
                _watchState.update { state ->
                    if (state == null) return@update null
                    val activeChapterIdx = state.chapters.indexOfLast { it.timeSec <= posSec }
                    if (state.currentPositionSec == posSec && state.activeChapterIndex == activeChapterIdx) {
                        state
                    } else {
                        state.copy(
                            currentPositionSec = posSec,
                            activeChapterIndex = activeChapterIdx,
                        )
                    }
                }
            }
        }
    }

    // region Navigation
    fun selectTab(tab: VeloTab) {
        _selectedTab.value = tab
        when (tab) {
            VeloTab.HOME -> {
                if (_homeState.value.videos.isEmpty() && !_homeState.value.isLoading) {
                    loadHomeFeed(forceRefresh = false)
                }
            }
            VeloTab.SHORTS -> {
                if (_shortsState.value.shorts.isEmpty() && !_shortsState.value.isLoading) {
                    loadShortsFeed(forceRefresh = false)
                }
            }
            VeloTab.SUBSCRIPTIONS -> {
                if (_subscriptionsState.value.videos.isEmpty() && currentSubscriptions.isNotEmpty()) {
                    loadSubscriptionsFeed(forceRefresh = false)
                }
            }
            VeloTab.YOU -> Unit
        }
    }
    // endregion

    // region Home & Search
    fun loadHomeFeed(forceRefresh: Boolean = false) {
        homeLoadJob?.cancel()
        homeLoadMoreJob?.cancel()
        homeContinuationToken = null
        homePageIndex = 0
        homeLoadJob = viewModelScope.launch {
            val current = _homeState.value
            val query = current.searchQuery.trim()
            val topic = _libraryState.value.activeProfile?.homeTopic ?: "trending indonesia"
            _homeState.update {
                it.copy(
                    isLoading = if (forceRefresh) false else it.videos.isEmpty(),
                    isRefreshing = forceRefresh,
                    isLoadingMore = false,
                    errorMessage = null,
                )
            }
            runCatching {
                if (query.isNotEmpty()) {
                    repository.searchPage(
                        query = query,
                        continuationToken = null,
                        forceRefresh = forceRefresh,
                    )
                } else {
                    repository.getHomeFeedPage(
                        category = current.selectedCategory,
                        topic = topic,
                        continuationToken = null,
                        pageIndex = 0,
                        forceRefresh = forceRefresh,
                    )
                }
            }.onSuccess { page ->
                rawHomeVideos = page.items.distinctBy { it.videoId }
                homeContinuationToken = page.nextToken
                homePageIndex = 1
                applyHomeFilters()
                _homeState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = if (page.items.isEmpty()) "Belum ada video ditemukan." else null,
                    )
                }
            }.onFailure { err ->
                _homeState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = err.message ?: "Gagal memuat beranda.",
                    )
                }
            }
        }
    }

    fun loadMoreHomeFeed() {
        if (_homeState.value.isLoading || _homeState.value.isRefreshing || _homeState.value.isLoadingMore) return
        if (rawHomeVideos.isEmpty()) return
        homeLoadMoreJob?.cancel()
        homeLoadMoreJob = viewModelScope.launch {
            val current = _homeState.value
            val query = current.searchQuery.trim()
            val topic = _libraryState.value.activeProfile?.homeTopic ?: "trending indonesia"
            val token = homeContinuationToken
            val nextPageIndex = homePageIndex
            _homeState.update { it.copy(isLoadingMore = true) }

            runCatching {
                if (query.isNotEmpty()) {
                    val effectiveQuery = if (token.isNullOrBlank()) {
                        val suffix = listOf("terbaru", "viral", "2026", "review", "lengkap")[nextPageIndex % 5]
                        "$query $suffix"
                    } else {
                        query
                    }
                    repository.searchPage(
                        query = effectiveQuery,
                        continuationToken = token,
                        forceRefresh = false,
                    )
                } else {
                    repository.getHomeFeedPage(
                        category = current.selectedCategory,
                        topic = topic,
                        continuationToken = token,
                        pageIndex = nextPageIndex,
                        forceRefresh = false,
                    )
                }
            }.onSuccess { page ->
                val existingIds = rawHomeVideos.mapTo(mutableSetOf()) { it.videoId }
                val fresh = page.items.filter { existingIds.add(it.videoId) }
                if (fresh.isNotEmpty()) {
                    rawHomeVideos = rawHomeVideos + fresh
                    applyHomeFilters()
                }
                homeContinuationToken = page.nextToken
                homePageIndex = nextPageIndex + 1
                _homeState.update { it.copy(isLoadingMore = false) }
            }.onFailure {
                homeContinuationToken = null
                homePageIndex = nextPageIndex + 1
                _homeState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun selectHomeCategory(category: HomeCategory) {
        _homeState.update { it.copy(selectedCategory = category, searchQuery = "") }
        loadHomeFeed(forceRefresh = false)
    }

    fun updateSearchQuery(query: String) {
        _homeState.update { it.copy(searchQuery = query) }
    }

    fun submitSearch(rawQuery: String) {
        val clean = rawQuery.trim()
        _homeState.update { it.copy(searchQuery = clean) }
        if (clean.isEmpty()) {
            loadHomeFeed(forceRefresh = false)
            return
        }
        val parsedVideoId = YouTubeUrlParser.extractVideoId(clean)
        if (parsedVideoId != null && (clean.contains("http") || clean.contains("youtu"))) {
            openVideoById(parsedVideoId)
            return
        }
        viewModelScope.launch {
            database.recentSearchDao().upsert(
                RecentSearchEntity(profileId = currentProfileId, query = clean),
            )
        }
        loadHomeFeed(forceRefresh = true)
    }

    fun removeRecentSearch(query: String) {
        viewModelScope.launch {
            database.recentSearchDao().delete(profileId = currentProfileId, query = query)
        }
    }

    private fun applyHomeFilters() {
        val filtered = rawHomeVideos.filter { video ->
            val keyById = video.channelId.lowercase()
            val keyByName = video.channelName.lowercase()
            video.videoId !in hiddenVideoIds &&
                (keyById.isEmpty() || keyById !in blockedChannelKeys) &&
                (keyByName.isEmpty() || keyByName !in blockedChannelKeys)
        }
        _homeState.update { it.copy(videos = filtered) }
    }
    // endregion

    // region Shorts
    fun loadShortsFeed(forceRefresh: Boolean = false) {
        shortsLoadJob?.cancel()
        shortsLoadMoreJob?.cancel()
        shortsContinuationToken = null
        shortsPageIndex = 0
        shortsLoadJob = viewModelScope.launch {
            _shortsState.update { it.copy(isLoading = true, isLoadingMore = false, errorMessage = null) }
            runCatching {
                repository.getShortsFeedPage(
                    continuationToken = null,
                    pageIndex = 0,
                    forceRefresh = forceRefresh,
                )
            }.onSuccess { page ->
                shortsContinuationToken = page.nextToken
                shortsPageIndex = 1
                val unique = page.items.distinctBy { it.videoId }
                _shortsState.update {
                    it.copy(
                        shorts = unique,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = if (unique.isEmpty()) "Shorts tidak tersedia." else null,
                    )
                }
            }.onFailure { err ->
                _shortsState.update {
                    it.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = err.message ?: "Gagal memuat Shorts.",
                    )
                }
            }
        }
    }

    fun loadMoreShortsFeed() {
        if (_shortsState.value.isLoading || _shortsState.value.isLoadingMore) return
        if (_shortsState.value.shorts.isEmpty()) return
        shortsLoadMoreJob?.cancel()
        shortsLoadMoreJob = viewModelScope.launch {
            val token = shortsContinuationToken
            val nextPageIndex = shortsPageIndex
            _shortsState.update { it.copy(isLoadingMore = true) }
            runCatching {
                repository.getShortsFeedPage(
                    continuationToken = token,
                    pageIndex = nextPageIndex,
                    forceRefresh = false,
                )
            }.onSuccess { page ->
                shortsContinuationToken = page.nextToken
                shortsPageIndex = nextPageIndex + 1
                _shortsState.update { state ->
                    val existingIds = state.shorts.mapTo(mutableSetOf()) { it.videoId }
                    val fresh = page.items.filter { existingIds.add(it.videoId) }
                    state.copy(
                        shorts = state.shorts + fresh,
                        isLoadingMore = false,
                    )
                }
            }.onFailure {
                shortsContinuationToken = null
                shortsPageIndex = nextPageIndex + 1
                _shortsState.update { it.copy(isLoadingMore = false) }
            }
        }
    }

    fun onActiveShortChanged(video: VideoItem) {
        viewModelScope.launch {
            if (_shortsState.value.dislikeStatsByVideoId.containsKey(video.videoId)) return@launch
            val stats = rydClient.getDislikes(video.videoId)
            _shortsState.update { state ->
                state.copy(dislikeStatsByVideoId = state.dislikeStatsByVideoId + (video.videoId to stats))
            }
        }
    }

    fun openShortComments(video: VideoItem) {
        viewModelScope.launch {
            val comments = repository.getComments(video.videoId)
            _shortsState.update { state ->
                state.copy(commentsByVideoId = state.commentsByVideoId + (video.videoId to comments))
            }
        }
    }
    // endregion

    // region Watch & Deep-Link
    fun handleDeepLink(rawUrl: String) {
        val videoId = YouTubeUrlParser.extractVideoId(rawUrl) ?: return
        openVideoById(videoId)
    }

    fun openVideoById(videoId: String) {
        val cleanId = YouTubeUrlParser.extractVideoId(videoId) ?: return
        val placeholder = VideoItem(
            videoId = cleanId,
            title = "Memuat video...",
            channelName = "YouTube",
            thumbnail = "https://i.ytimg.com/vi/$cleanId/hqdefault.jpg",
        )
        openVideo(placeholder)
    }

    fun openVideo(video: VideoItem) {
        watchLoadJob?.cancel()
        playerController.stopPlayback()
        _isWatchMini.value = false
        _watchState.value = WatchUiState(
            video = video,
            isPlaying = false,
            durationSec = video.durationSec.toLong(),
            isSubscribed = video.channelId in subscribedChannelIds,
            isLiked = video.videoId in likedVideoIds,
            isDisliked = video.videoId in dislikedVideoIds,
            isSavedWatchLater = video.videoId in watchLaterIds,
            isAudioMode = playerController.uiState.value.isAudioMode,
            watchedProgressMap = watchedProgressMap,
        )
        // Start Web-Native playback immediately (0s wait, no stuck spinner)
        playerController.startWebNativePlayback(video)

        watchLoadJob = viewModelScope.launch {
            val targetVideoId = video.videoId
            val detailDeferred = async { repository.getVideoDetail(targetVideoId) }
            val segmentsDeferred = async {
                if (_preferencesState.value.sponsorBlockEnabled) {
                    sponsorBlock.getSegments(targetVideoId)
                } else {
                    emptyList()
                }
            }
            val dislikesDeferred = async { rydClient.getDislikes(targetVideoId) }
            val commentsDeferred = async { repository.getComments(targetVideoId) }

            // Apply SponsorBlock segments dynamically once ready
            launch {
                val segments = runCatching { segmentsDeferred.await() }.getOrDefault(emptyList())
                if (_watchState.value?.video?.videoId == targetVideoId && segments.isNotEmpty()) {
                    playerController.updateSponsorSegments(segments)
                }
            }

            // Populate detail, related videos, chapters & native fallback candidates without interrupting playback
            launch {
                val detail = runCatching {
                    withTimeoutOrNull(18_000L) {
                        detailDeferred.await()
                    }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                }.getOrNull()

                if (detail == null && detailDeferred.isActive) {
                    detailDeferred.cancel()
                }

                // Stale videoId guard: ignore late extraction results after switching videos
                if (_watchState.value?.video?.videoId != targetVideoId) return@launch

                val effectiveVideo = detail?.video ?: video
                _watchState.update { state ->
                    if (state?.video?.videoId != targetVideoId) return@update state
                    state.copy(
                        video = effectiveVideo,
                        detail = detail,
                        relatedVideos = detail?.related.orEmpty(),
                        chapters = detail?.chapters.orEmpty(),
                        durationSec = effectiveVideo.durationSec.toLong().coerceAtLeast(state.durationSec),
                        isSubscribed = effectiveVideo.channelId in subscribedChannelIds,
                    )
                }
                if (detail != null) {
                    playerController.attachDetailForWebPlayback(detail)
                }
                saveWatchHistoryIfAllowed(effectiveVideo)
            }

            // Load dislikes & comments asynchronously in parallel
            launch {
                val dislikes = runCatching { dislikesDeferred.await() }.getOrNull() ?: return@launch
                _watchState.update { state ->
                    if (state?.video?.videoId != video.videoId) return@update state
                    state.copy(dislikeStats = dislikes)
                }
            }
            launch {
                val comments = runCatching { commentsDeferred.await() }.getOrDefault(emptyList())
                _watchState.update { state ->
                    if (state?.video?.videoId != video.videoId) return@update state
                    state.copy(comments = comments)
                }
            }

            if (_libraryState.value.googleAccount != null) {
                launch {
                    runCatching {
                        val token = authManager.acquireYouTubeAccessToken() ?: return@runCatching
                        val rating = youTubeAccountApi.getVideoRating(token, video.videoId)
                        when (rating) {
                            UserVideoRating.LIKE -> {
                                likedVideoIds = likedVideoIds + video.videoId
                                dislikedVideoIds = dislikedVideoIds - video.videoId
                            }
                            UserVideoRating.DISLIKE -> {
                                dislikedVideoIds = dislikedVideoIds + video.videoId
                                likedVideoIds = likedVideoIds - video.videoId
                            }
                            UserVideoRating.NONE -> {
                                likedVideoIds = likedVideoIds - video.videoId
                                dislikedVideoIds = dislikedVideoIds - video.videoId
                            }
                        }
                        syncLocalRatingState(video.videoId)
                    }
                }
            }
        }
    }

    private suspend fun saveWatchHistoryIfAllowed(video: VideoItem) {
        val prefs = _preferencesState.value
        if (prefs.incognitoMode || prefs.historyPaused) return
        database.watchHistoryDao().upsert(
            WatchHistoryEntity(
                profileId = currentProfileId,
                videoId = video.videoId,
                title = video.title,
                channelName = video.channelName,
                channelId = video.channelId,
                thumbnail = video.thumbnail,
                durationSec = video.durationSec,
                durationLabel = video.durationLabel,
                watchedSec = video.watchedSec,
                isShort = video.isShort,
            ),
        )
    }

    fun collapseWatchToMini() {
        if (_watchState.value != null) {
            _isWatchMini.value = true
        }
    }

    fun expandWatchFromMini() {
        if (_watchState.value != null) {
            _isWatchMini.value = false
        }
    }

    fun dismissMiniPlayer() {
        watchLoadJob?.cancel()
        playerController.stopPlayback()
        playerController.exitFullscreen()
        _watchState.value = null
        _isWatchMini.value = false
    }

    fun retryCurrentVideo() {
        val activeVideo = _watchState.value?.video ?: return
        watchLoadJob?.cancel()
        playerController.stopPlayback()
        openVideo(activeVideo)
    }

    fun seekToChapter(chapter: VideoChapter) {
        playerController.seekTo(chapter.timeSec * 1000L)
    }

    fun playNextRelated() {
        val next = _watchState.value?.relatedVideos?.firstOrNull() ?: return
        openVideo(next)
    }
    // endregion

    // region Subscriptions
    fun loadSubscriptionsFeed(forceRefresh: Boolean = false) {
        subscriptionsLoadJob?.cancel()
        subscriptionsLoadJob = viewModelScope.launch {
            val channels = currentSubscriptions
            if (channels.isEmpty()) {
                _subscriptionsState.update {
                    it.copy(videos = emptyList(), isLoading = false, isRefreshing = false)
                }
                return@launch
            }
            _subscriptionsState.update {
                it.copy(
                    isLoading = if (forceRefresh) false else it.videos.isEmpty(),
                    isRefreshing = forceRefresh,
                    errorMessage = null,
                )
            }
            runCatching {
                repository.getSubscriptionsFeed(channels, forceRefresh = forceRefresh)
            }.onSuccess { videos ->
                _subscriptionsState.update {
                    it.copy(videos = videos, isLoading = false, isRefreshing = false)
                }
            }.onFailure { err ->
                _subscriptionsState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.message ?: "Gagal memuat feed langganan.",
                    )
                }
            }
        }
    }

    fun selectSubscriptionChannel(channelId: String?) {
        _subscriptionsState.update { it.copy(selectedChannelId = channelId) }
    }

    fun selectSubscriptionFilter(filter: SubscriptionFilter) {
        _subscriptionsState.update { it.copy(selectedFilter = filter) }
    }

    fun toggleSubscribe(video: VideoItem) {
        val chId = video.channelId.ifBlank { return }
        viewModelScope.launch {
            val wasSubscribed = chId in subscribedChannelIds
            if (wasSubscribed) {
                database.subscriptionDao().delete(profileId = currentProfileId, channelId = chId)
                emitMessage("Berhenti berlangganan ${video.channelName}")
            } else {
                database.subscriptionDao().upsert(
                    SubscriptionEntity(
                        profileId = currentProfileId,
                        channelId = chId,
                        name = video.channelName,
                        url = video.channelUrl,
                        thumbnail = video.channelAvatar,
                    ),
                )
                emitMessage("Berlangganan ${video.channelName}")
            }
            // 2-way sync to YouTube when signed in
            if (_libraryState.value.googleAccount != null) {
                runCatching {
                    val token = authManager.acquireYouTubeAccessToken() ?: return@runCatching
                    if (wasSubscribed) {
                        youTubeAccountApi.unsubscribeChannel(token, chId)
                    } else {
                        youTubeAccountApi.subscribeChannel(token, chId)
                    }
                }.onFailure { err ->
                    handleYouTubeApiFailure(err, silent = true)
                }
            }
        }
    }
    // endregion

    // region Library, Interactions & Settings
    fun toggleLike(video: VideoItem) {
        val id = video.videoId
        val nextRating = if (id in likedVideoIds) {
            likedVideoIds = likedVideoIds - id
            UserVideoRating.NONE
        } else {
            likedVideoIds = likedVideoIds + id
            dislikedVideoIds = dislikedVideoIds - id
            UserVideoRating.LIKE
        }
        syncLocalRatingState(id)
        syncRatingToYouTube(id, nextRating)
    }

    fun toggleDislike(video: VideoItem) {
        val id = video.videoId
        val nextRating = if (id in dislikedVideoIds) {
            dislikedVideoIds = dislikedVideoIds - id
            UserVideoRating.NONE
        } else {
            dislikedVideoIds = dislikedVideoIds + id
            likedVideoIds = likedVideoIds - id
            UserVideoRating.DISLIKE
        }
        syncLocalRatingState(id)
        syncRatingToYouTube(id, nextRating)
    }

    private fun syncLocalRatingState(videoId: String) {
        _shortsState.update { it.copy(likedVideoIds = likedVideoIds, dislikedVideoIds = dislikedVideoIds) }
        _watchState.update { state ->
            if (state?.video?.videoId == videoId) {
                state.copy(isLiked = videoId in likedVideoIds, isDisliked = videoId in dislikedVideoIds)
            } else {
                state
            }
        }
    }

    private fun syncRatingToYouTube(videoId: String, rating: UserVideoRating) {
        if (_libraryState.value.googleAccount == null) return
        viewModelScope.launch {
            runCatching {
                val token = authManager.acquireYouTubeAccessToken() ?: return@runCatching
                youTubeAccountApi.rateVideo(token, videoId, rating)
            }.onSuccess {
                val msg = when (rating) {
                    UserVideoRating.LIKE -> "Disukai (tersinkron ke YouTube)"
                    UserVideoRating.DISLIKE -> "Tidak disukai (tersinkron ke YouTube)"
                    UserVideoRating.NONE -> "Rating dihapus di YouTube"
                }
                emitMessage(msg)
            }.onFailure { err ->
                handleYouTubeApiFailure(err, silent = false)
            }
        }
    }

    fun postComment(videoId: String, text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        if (_libraryState.value.googleAccount == null) {
            emitMessage("Masuk akun Google di tab Anda untuk mengirim komentar ke YouTube")
            return
        }
        viewModelScope.launch {
            runCatching {
                val token = authManager.acquireYouTubeAccessToken()
                    ?: error("Silakan masuk ulang akun Google")
                youTubeAccountApi.postComment(token, videoId, clean)
            }.onSuccess { created ->
                _watchState.update { state ->
                    if (state?.video?.videoId == videoId) {
                        state.copy(comments = listOf(created) + state.comments)
                    } else {
                        state
                    }
                }
                emitMessage("Komentar dikirim ke YouTube")
            }.onFailure { err ->
                handleYouTubeApiFailure(err, silent = false)
            }
        }
    }

    fun replyComment(videoId: String, parentCommentId: String, text: String) {
        val clean = text.trim()
        if (clean.isBlank()) return
        if (_libraryState.value.googleAccount == null) {
            emitMessage("Masuk akun Google di tab Anda untuk membalas komentar")
            return
        }
        viewModelScope.launch {
            runCatching {
                val token = authManager.acquireYouTubeAccessToken()
                    ?: error("Silakan masuk ulang akun Google")
                youTubeAccountApi.replyComment(token, parentCommentId, clean)
            }.onSuccess { reply ->
                _watchState.update { state ->
                    if (state?.video?.videoId != videoId) return@update state
                    state.copy(
                        comments = state.comments.map { c ->
                            if (c.id == parentCommentId) c.copy(replies = c.replies + reply) else c
                        },
                    )
                }
                emitMessage("Balasan dikirim ke YouTube")
            }.onFailure { err ->
                handleYouTubeApiFailure(err, silent = false)
            }
        }
    }

    // region Google Auth & YouTube Account Sync
    fun onGoogleSignInResult(data: Intent?, isFallback: Boolean = false) {
        authManager.handleSignInResult(data)
            .onSuccess { account ->
                _libraryState.update {
                    it.copy(
                        googleAccount = account,
                        syncErrorMessage = null,
                    )
                }
                emitMessage("Masuk sebagai ${account.displayName}")
                syncYouTubeAccount()
            }
            .onFailure { err ->
                if (GoogleYouTubeAuthManager.isUserCancelled(err)) return@onFailure
                if (!isFallback && GoogleYouTubeAuthManager.shouldFallbackToBasicSignIn(err)) {
                    emitMessage("Mengulang login Google tanpa izin awal...")
                    _basicSignInFallbackEvents.tryEmit(Unit)
                    return@onFailure
                }
                val friendly = GoogleYouTubeAuthManager.formatSignInError(err)
                _libraryState.update { it.copy(syncErrorMessage = friendly) }
                emitMessage(friendly)
            }
    }

    fun signOutGoogle() {
        viewModelScope.launch {
            authManager.signOut()
            preferences.setSyncedPlaylistsJson("[]")
            preferences.setLastYouTubeSyncMs(0L)
            _libraryState.update {
                it.copy(
                    googleAccount = null,
                    syncedPlaylists = emptyList(),
                    lastYouTubeSyncMs = 0L,
                    syncErrorMessage = null,
                    isSyncingYouTube = false,
                )
            }
            emitMessage("Berhasil keluar dari akun Google")
        }
    }

    fun syncYouTubeAccount() {
        if (_libraryState.value.isSyncingYouTube) return
        if (_libraryState.value.googleAccount == null) {
            emitMessage("Masuk akun Google terlebih dahulu untuk sinkron YouTube")
            return
        }
        viewModelScope.launch {
            _libraryState.update { it.copy(isSyncingYouTube = true, syncErrorMessage = null) }
            runCatching {
                val token = authManager.acquireYouTubeAccessToken()
                    ?: error("Token akses Google tidak tersedia")
                youTubeAccountApi.fetchAccountData(token)
            }.onSuccess { payload ->
                for (ch in payload.subscriptions) {
                    database.subscriptionDao().upsert(
                        SubscriptionEntity(
                            profileId = currentProfileId,
                            channelId = ch.channelId,
                            name = ch.name,
                            url = ch.url,
                            thumbnail = ch.thumbnail,
                        ),
                    )
                }
                currentSubscriptions = payload.subscriptions.ifEmpty { currentSubscriptions }
                subscribedChannelIds = subscribedChannelIds + payload.subscriptions.map { it.channelId }
                likedVideoIds = likedVideoIds + payload.likedVideos.map { it.videoId }

                val nowMs = System.currentTimeMillis()
                runCatching {
                    val encoded = playlistJson.encodeToString(payload.playlists)
                    preferences.setSyncedPlaylistsJson(encoded)
                    preferences.setLastYouTubeSyncMs(nowMs)
                }

                _libraryState.update {
                    it.copy(
                        isSyncingYouTube = false,
                        syncedPlaylists = payload.playlists,
                        lastYouTubeSyncMs = nowMs,
                        syncErrorMessage = null,
                    )
                }
                if (payload.subscriptions.isNotEmpty()) {
                    loadSubscriptionsFeed(forceRefresh = true)
                }
                emitMessage(
                    "Sinkron YouTube selesai: ${payload.subscriptions.size} channel, ${payload.playlists.size} playlist",
                )
            }.onFailure { err ->
                _libraryState.update { it.copy(isSyncingYouTube = false) }
                handleYouTubeApiFailure(err, silent = false)
            }
        }
    }

    private fun handleYouTubeApiFailure(err: Throwable, silent: Boolean) {
        if (err is ConsentRequiredException) {
            _consentIntentEvents.tryEmit(err.consentIntent)
            return
        }
        if (err is YouTubeApiException) {
            if (err.code == YouTubeApiErrorCode.UNAUTHORIZED) {
                authManager.invalidateToken()
            }
            val displayMsg = if (err.code == YouTubeApiErrorCode.API_NOT_ENABLED) {
                "${err.message} (Aktifkan YouTube Data API v3 di Google Cloud Console project velotube-d9af7)"
            } else {
                err.message
            }
            if (!silent) {
                _libraryState.update { it.copy(syncErrorMessage = displayMsg) }
                emitMessage(displayMsg)
            }
            return
        }
        if (!silent) {
            val fallbackMsg = err.message ?: "Gagal terhubung ke akun YouTube"
            _libraryState.update { it.copy(syncErrorMessage = fallbackMsg) }
            emitMessage(fallbackMsg)
        }
    }
    // endregion

    // region Downloader & Offline Media3 Playback
    fun quickDownloadCurrentVideo(preferAudio: Boolean) {
        val video = _watchState.value?.video ?: playerController.uiState.value.activeVideo ?: return
        emitMessage("Menyiapkan tautan unduhan...")
        viewModelScope.launch {
            val detail = _watchState.value?.detail?.takeIf { it.video.videoId == video.videoId }
            val existingCandidate: StreamCandidate? = if (detail != null) {
                if (preferAudio) {
                    val directAudio = detail.audioUrl?.takeIf { it.startsWith("http") }
                    if (directAudio != null) {
                        StreamCandidate(
                            url = directAudio,
                            userAgent = detail.streamUserAgent.orEmpty(),
                            audioUrl = directAudio,
                            label = "Audio M4A",
                        )
                    } else {
                        detail.streamCandidates.firstOrNull {
                            !it.audioUrl.isNullOrBlank() && it.audioUrl.startsWith("http")
                        }?.let { c ->
                            StreamCandidate(
                                url = c.audioUrl!!,
                                userAgent = c.userAgent,
                                audioUrl = c.audioUrl,
                                label = "Audio M4A",
                            )
                        }
                    }
                } else {
                    val progressiveQuality = detail.qualities.firstOrNull {
                        it.url.startsWith("http") && !it.isVideoOnly
                    }
                    if (progressiveQuality != null) {
                        StreamCandidate(
                            url = progressiveQuality.url,
                            userAgent = progressiveQuality.userAgent
                                ?: detail.streamUserAgent.orEmpty(),
                            label = progressiveQuality.label,
                        )
                    } else {
                        detail.streamCandidates.firstOrNull {
                            it.url.startsWith("http") && !it.isHls && !it.isDash
                        } ?: detail.streamUrl?.takeIf { it.startsWith("http") }?.let { stream ->
                            StreamCandidate(
                                url = stream,
                                userAgent = detail.streamUserAgent.orEmpty(),
                                label = "HD",
                            )
                        }
                    }
                }
            } else {
                null
            }

            val candidate = existingCandidate ?: runCatching {
                repository.resolveDownloadCandidate(video.videoId, preferAudio)
            }.getOrNull()

            if (candidate == null || !candidate.url.startsWith("http")) {
                emitMessage("Gagal menemukan stream unduhan yang valid untuk video ini. Coba lagi sebentar.")
                return@launch
            }

            runCatching {
                downloadRepository.enqueueMediaDownload(
                    video = video,
                    url = candidate.url,
                    formatLabel = if (preferAudio) "Audio M4A" else "MP4 ${candidate.label.ifBlank { "HD" }}",
                    ext = if (preferAudio) "m4a" else "mp4",
                    mimeType = if (preferAudio) "audio/mp4" else "video/mp4",
                    wifiOnly = false,
                    userAgent = candidate.userAgent,
                )
            }.onSuccess { res ->
                emitMessage("Unduhan selesai: ${res.savedPath}")
                refreshOfflineDownloads()
            }.onFailure { err ->
                emitMessage(err.message ?: "Gagal memulai unduhan")
            }
        }
    }

    fun downloadVideoOption(
        video: VideoItem,
        url: String,
        formatLabel: String,
        ext: String,
        mimeType: String,
    ) {
        viewModelScope.launch {
            val detail = _watchState.value?.detail?.takeIf { it.video.videoId == video.videoId }
            val resolvedUserAgent = detail?.qualities?.firstOrNull { it.url == url }
                ?.userAgent?.takeIf { it.isNotBlank() }
                ?: detail?.streamCandidates?.firstOrNull { it.url == url || it.audioUrl == url }
                    ?.userAgent?.takeIf { it.isNotBlank() }
                ?: detail?.streamUserAgent?.takeIf { it.isNotBlank() }
            runCatching {
                if (!resolvedUserAgent.isNullOrBlank()) {
                    downloadRepository.enqueueMediaDownload(
                        video = video,
                        url = url,
                        formatLabel = formatLabel,
                        ext = ext,
                        mimeType = mimeType,
                        wifiOnly = false,
                        userAgent = resolvedUserAgent,
                    )
                } else {
                    downloadRepository.enqueueMediaDownload(
                        video = video,
                        url = url,
                        formatLabel = formatLabel,
                        ext = ext,
                        mimeType = mimeType,
                        wifiOnly = false,
                    )
                }
            }.onSuccess { res ->
                emitMessage("Mengunduh ke ${res.savedPath}")
                delay(1200L)
                refreshOfflineDownloads()
            }.onFailure { err ->
                emitMessage(err.message ?: "Gagal memulai unduhan")
            }
        }
    }

    fun refreshOfflineDownloads() {
        viewModelScope.launch {
            runCatching { downloadRepository.syncAndListDownloads() }
                .onSuccess { list ->
                    _libraryState.update { it.copy(offlineDownloads = list) }
                }
        }
    }

    fun playOfflineDownload(item: OfflineDownloadItem) {
        if (!item.contentUri.startsWith("content://") && !item.contentUri.startsWith("file://")) {
            emitMessage("File masih diunduh · ketuk Segarkan setelah unduhan selesai")
            refreshOfflineDownloads()
            return
        }
        val offlineVideo = VideoItem(
            videoId = item.videoId,
            title = item.title,
            channelName = "${item.channelName} • Offline (${item.format})",
            thumbnail = item.thumbnail,
        )
        _isWatchMini.value = false
        _watchState.value = WatchUiState(
            video = offlineVideo,
            isPlaying = true,
            isAudioMode = item.format.contains("MP3", ignoreCase = true) ||
                item.format.contains("M4A", ignoreCase = true) ||
                item.format.contains("AUDIO", ignoreCase = true),
            watchedProgressMap = watchedProgressMap,
        )
        playerController.playOfflineMedia(item)
        emitMessage("Memutar offline: ${item.title}")
    }

    fun deleteOfflineDownload(item: OfflineDownloadItem) {
        viewModelScope.launch {
            runCatching { downloadRepository.deleteDownload(item) }
                .onSuccess {
                    emitMessage("Unduhan dihapus: ${item.title}")
                    refreshOfflineDownloads()
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Gagal menghapus file")
                }
        }
    }
    // endregion

    // region In-App Auto-Updater
    fun checkForAppUpdate(silent: Boolean = false) {
        if (_isCheckingUpdate.value) return
        viewModelScope.launch {
            _isCheckingUpdate.value = true
            _libraryState.update { it.copy(isCheckingUpdate = true) }
            runCatching {
                updateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
            }.onSuccess { info ->
                _updateRelease.value = info
                _libraryState.update { it.copy(updateRelease = info, isCheckingUpdate = false) }
                _isCheckingUpdate.value = false
                if (!silent) {
                    _showUpdateDialog.value = true
                }
            }.onFailure { err ->
                _isCheckingUpdate.value = false
                _libraryState.update { it.copy(isCheckingUpdate = false) }
                if (!silent) {
                    emitMessage(err.message ?: "Gagal memeriksa pembaruan")
                }
            }
        }
    }

    fun openUpdateDialog() {
        _showUpdateDialog.value = true
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
    }

    fun downloadLatestUpdateApk() {
        val release = _updateRelease.value ?: return
        runCatching {
            updateChecker.downloadApkUpdate(container.appContext, release)
        }.onSuccess { savedPath ->
            _showUpdateDialog.value = false
            emitMessage("Mengunduh ${release.tagName} ke $savedPath · ketuk notifikasi untuk pasang")
        }.onFailure { err ->
            emitMessage(err.message ?: "Gagal mengunduh APK pembaruan")
        }
    }
    // endregion

    fun toggleWatchLater(video: VideoItem) {
        viewModelScope.launch {
            if (video.videoId in watchLaterIds) {
                database.watchLaterDao().delete(profileId = currentProfileId, videoId = video.videoId)
                emitMessage("Dihapus dari Tonton Nanti")
            } else {
                database.watchLaterDao().upsert(
                    WatchLaterEntity(
                        profileId = currentProfileId,
                        videoId = video.videoId,
                        title = video.title,
                        channelName = video.channelName,
                        channelId = video.channelId,
                        thumbnail = video.thumbnail,
                        durationSec = video.durationSec,
                        durationLabel = video.durationLabel,
                        isShort = video.isShort,
                    ),
                )
                emitMessage("Disimpan ke Tonton Nanti")
            }
        }
    }

    fun markNotInterested(video: VideoItem) {
        viewModelScope.launch {
            database.hiddenVideoDao().upsert(
                HiddenVideoEntity(profileId = currentProfileId, videoId = video.videoId),
            )
            emitMessage("Video disembunyikan")
        }
    }

    fun blockChannel(video: VideoItem) {
        val key = video.channelId.ifBlank { video.channelName }
        if (key.isBlank()) return
        viewModelScope.launch {
            database.blockedChannelDao().upsert(
                BlockedChannelEntity(
                    profileId = currentProfileId,
                    channelKey = key,
                    channelName = video.channelName,
                ),
            )
            emitMessage("Channel ${video.channelName} diblokir")
        }
    }

    fun selectProfile(profile: YouTubeProfile) {
        viewModelScope.launch {
            database.profileDao().upsert(profile.toEntity())
            preferences.setActiveProfileId(profile.id)
            emitMessage("Profil aktif: ${profile.name}")
        }
    }

    fun setIncognitoMode(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setIncognitoMode(enabled)
            emitMessage(if (enabled) "Mode Samaran aktif" else "Mode Samaran nonaktif")
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { preferences.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { preferences.setUseDynamicColor(enabled) }
    }

    fun setAccentKey(accent: AccentKey) {
        viewModelScope.launch { preferences.setAccentKey(accent) }
    }

    fun setSponsorBlockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setSponsorBlockEnabled(enabled)
            emitMessage(if (enabled) "SponsorBlock aktif" else "SponsorBlock nonaktif")
        }
    }

    fun emitMessage(message: String) {
        _snackbarMessages.tryEmit(message)
    }
    // endregion

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(VeloViewModel::class.java)) {
                return VeloViewModel(container) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
