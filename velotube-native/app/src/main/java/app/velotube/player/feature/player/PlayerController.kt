package app.velotube.player.feature.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import app.velotube.player.core.model.SponsorSegment
import app.velotube.player.core.model.StreamCandidate
import app.velotube.player.core.model.VideoChapter
import app.velotube.player.core.model.VideoDetail
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.VideoQualityOption
import app.velotube.player.core.network.YouTubeRepository
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Immutable UI snapshot for player chrome. Note that playback position lives in a separate
 * [PlayerController.positionMs] StateFlow so 250ms ticks never trigger root UI recomposition.
 */
data class PlaybackUiState(
    val activeVideo: VideoItem? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val isLooping: Boolean = false,
    val isAudioMode: Boolean = false,
    val isFullscreen: Boolean = false,
    val zoomToFill: Boolean = false,
    val isLocked: Boolean = false,
    val sponsorSegments: List<SponsorSegment> = emptyList(),
    val lastSkippedSegment: SponsorSegment? = null,
    val abStartMs: Long? = null,
    val abEndMs: Long? = null,
    val chapters: List<VideoChapter> = emptyList(),
    val qualities: List<VideoQualityOption> = emptyList(),
    val selectedQualityLabel: String = "Auto",
    val playbackError: String? = null,
    val useWebFallback: Boolean = false,
    val activeVideoIdForWeb: String? = null,
)

/**
 * Manages the [MediaController] connection to [VeloPlaybackService] with an immediate direct
 * [ExoPlayer] fallback so playback works instantly even before the service connection resolves.
 */
@UnstableApi
class PlayerController(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(PlaybackUiState())
    val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

    /** Isolated ticking position StateFlow — collect only in leaf seekbar / timer composables. */
    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _playerFlow = MutableStateFlow<Player?>(null)
    val playerFlow: StateFlow<Player?> = _playerFlow.asStateFlow()

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var fallbackPlayer: ExoPlayer? = null

    private var positionTickerJob: Job? = null
    private var skipToastJob: Job? = null
    private var bufferingWatchdogJob: Job? = null
    private var currentDetail: VideoDetail? = null
    private var candidates: List<StreamCandidate> = emptyList()
    private var currentCandidateIndex: Int = 0
    private var isPlayingOffline: Boolean = false
    private var fallbackMediaSourceFactory: DefaultMediaSourceFactory? = null

    @Volatile
    private var fallbackUserAgent: String = YouTubeRepository.IOS_USER_AGENT

    // Local SponsorBlock tracking when using fallback direct ExoPlayer or Web-Native player
    private val localSkippedIds = mutableSetOf<String>()
    private val localBypassedIds = mutableSetOf<String>()

    /** Callback wired by Web-Native player stage to send JS commands (togglePlay, play, pause, seekTo, setRate). */
    @Volatile
    var webCommandHandler: ((cmd: String, arg: Double) -> Unit)? = null

    /** Callback triggered when Web-Native video ends (for Auto-Next queue). */
    @Volatile
    var onVideoEndedListener: (() -> Unit)? = null

    private var lastWebIsPlaying: Boolean? = null

    val activePlayer: Player?
        get() = mediaController ?: fallbackPlayer

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) {
                cancelBufferingWatchdog()
            }
            _uiState.update {
                it.copy(
                    isPlaying = isPlaying,
                    isBuffering = if (isPlaying) false else it.isBuffering,
                    playbackError = if (isPlaying) null else it.playbackError,
                )
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val buffering = playbackState == Player.STATE_BUFFERING
            val player = activePlayer
            val dur = player?.duration?.takeIf { it > 0L && it != C.TIME_UNSET } ?: _uiState.value.durationMs
            when (playbackState) {
                Player.STATE_READY, Player.STATE_ENDED -> cancelBufferingWatchdog()
                Player.STATE_BUFFERING, Player.STATE_IDLE -> {
                    if (player?.playWhenReady == true && !_uiState.value.useWebFallback && !isPlayingOffline) {
                        startBufferingWatchdog()
                    }
                }
            }
            _uiState.update {
                it.copy(
                    isBuffering = buffering,
                    durationMs = dur,
                    isPlaying = playbackState == Player.STATE_READY && player?.isPlaying == true,
                    playbackError = if (playbackState == Player.STATE_READY) null else it.playbackError,
                )
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            _uiState.update { it.copy(playbackSpeed = playbackParameters.speed) }
        }

        override fun onRepeatModeChanged(repeatMode: Int) {
            _uiState.update { it.copy(isLooping = repeatMode == Player.REPEAT_MODE_ONE) }
        }

        override fun onPlayerError(error: PlaybackException) {
            handleStreamError(error)
        }
    }

    private val controllerListener = object : MediaController.Listener {
        override fun onCustomCommand(
            controller: MediaController,
            command: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (command.customAction == VeloPlaybackService.CMD_SPONSOR_SKIPPED) {
                val uuid = args.getString(VeloPlaybackService.EXTRA_SKIPPED_UUID).orEmpty()
                val category = args.getString(VeloPlaybackService.EXTRA_SKIPPED_CATEGORY).orEmpty()
                val startSec = args.getDouble(VeloPlaybackService.EXTRA_SKIPPED_START_SEC, 0.0)
                val endSec = args.getDouble(VeloPlaybackService.EXTRA_SKIPPED_END_SEC, 0.0)
                if (uuid.isNotBlank()) {
                    showSponsorSkippedToast(
                        SponsorSegment(
                            uuid = uuid,
                            startSec = startSec,
                            endSec = endSec,
                            category = category,
                        ),
                    )
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    init {
        VeloPlaybackService.sponsorSkipListener = { segment ->
            scope.launch { showSponsorSkippedToast(segment) }
        }
        WebBackgroundService.onTogglePlayPause = {
            scope.launch { togglePlayPause() }
        }
        WebBackgroundService.onStopPlayback = {
            scope.launch { stopPlayback() }
        }
        connectToService()
        startPositionTicker()
    }

    private fun connectToService() {
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, VeloPlaybackService::class.java),
        )
        val future = MediaController.Builder(appContext, sessionToken)
            .setListener(controllerListener)
            .buildAsync()
        controllerFuture = future

        future.addListener(
            {
                runCatching { future.get() }
                    .onSuccess { controller ->
                        val previousFallback = fallbackPlayer
                        val resumePosition = previousFallback?.currentPosition ?: 0L
                        val wasPlaying = previousFallback?.playWhenReady == true
                        val currentMedia = previousFallback?.currentMediaItem

                        mediaController = controller
                        controller.addListener(playerListener)
                        _playerFlow.value = controller

                        // Sync active User-Agent to service BEFORE transferring media items.
                        VeloPlaybackService.activeInstance?.setStreamUserAgent(fallbackUserAgent)
                        sendUserAgentCommand(fallbackUserAgent)

                        val detail = currentDetail
                        val activeCandidate = if (detail != null && currentCandidateIndex in candidates.indices) {
                            candidates[currentCandidateIndex]
                        } else {
                            null
                        }

                        if (currentMedia != null && controller.mediaItemCount == 0) {
                            if (detail != null && activeCandidate != null && !activeCandidate.audioUrl.isNullOrBlank()) {
                                val videoItem = buildMediaItem(
                                    detail = detail,
                                    url = activeCandidate.url,
                                    isHls = activeCandidate.isHls,
                                    isDash = activeCandidate.isDash,
                                )
                                val audioItem = MediaItem.Builder()
                                    .setMediaId("${detail.video.videoId}_audio")
                                    .setUri(activeCandidate.audioUrl)
                                    .build()
                                val service = VeloPlaybackService.activeInstance
                                if (service != null) {
                                    service.setMergedMediaSource(videoItem, audioItem, resumePosition, wasPlaying)
                                } else {
                                    controller.setMediaItem(currentMedia, resumePosition)
                                    controller.prepare()
                                    controller.playWhenReady = wasPlaying
                                }
                            } else {
                                controller.setMediaItem(currentMedia, resumePosition)
                                controller.prepare()
                                controller.playWhenReady = wasPlaying
                            }
                        }

                        previousFallback?.removeListener(playerListener)
                        previousFallback?.release()
                        fallbackPlayer = null
                        fallbackMediaSourceFactory = null

                        // Re-sync current modes with the connected service
                        val state = _uiState.value
                        VeloPlaybackService.activeInstance?.setSponsorSegments(state.sponsorSegments)
                        VeloPlaybackService.activeInstance?.setAbLoop(state.abStartMs, state.abEndMs)
                        sendAudioModeCommand(state.isAudioMode)

                        controller.setPlaybackSpeed(state.playbackSpeed)
                        controller.repeatMode = if (state.isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

                        _uiState.update {
                            it.copy(
                                isPlaying = controller.playbackState == Player.STATE_READY && controller.isPlaying,
                                isBuffering = controller.playbackState == Player.STATE_BUFFERING,
                                durationMs = controller.duration.takeIf { d -> d > 0L && d != C.TIME_UNSET }
                                    ?: it.durationMs,
                            )
                        }
                    }
                    .onFailure {
                        ensureFallbackPlayer()
                    }
            },
            ContextCompat.getMainExecutor(appContext),
        )
    }

    private fun ensurePlayer(): Player {
        return mediaController ?: ensureFallbackPlayer()
    }

    private fun ensureFallbackPlayer(): ExoPlayer {
        fallbackPlayer?.let { return it }
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val dynamicHttpFactory = DataSource.Factory {
            DefaultHttpDataSource.Factory()
                .setUserAgent(fallbackUserAgent)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000)
                .createDataSource()
        }
        val mediaSourceFactory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(appContext, dynamicHttpFactory),
        )
        fallbackMediaSourceFactory = mediaSourceFactory
        return ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                addListener(playerListener)
                fallbackPlayer = this
                _playerFlow.value = this
            }
    }

    fun playVideo(detail: VideoDetail, segments: List<SponsorSegment> = emptyList()) {
        cancelBufferingWatchdog()
        WebBackgroundService.stop(appContext)
        lastWebIsPlaying = null
        currentDetail = detail
        isPlayingOffline = false
        localSkippedIds.clear()
        localBypassedIds.clear()
        skipToastJob?.cancel()

        val sortedSegments = segments.sortedBy { it.startSec }
        val initialQuality = detail.qualities.firstOrNull()?.label ?: "Auto"
        candidates = buildStreamCandidates(detail, _uiState.value.isAudioMode)
        currentCandidateIndex = 0

        if (candidates.isEmpty()) {
            triggerWebFallback(detail.video, "Stream langsung tidak tersedia, beralih ke pemutar YouTube.")
            return
        }

        val initialCandidate = candidates[0]
        prepareCandidateStream(
            detail = detail,
            candidate = initialCandidate,
            resumePositionMs = 0L,
            autoPlay = true,
        )

        VeloPlaybackService.activeInstance?.setSponsorSegments(sortedSegments)
        VeloPlaybackService.activeInstance?.clearAbLoop()
        sendAudioModeCommand(_uiState.value.isAudioMode)

        _positionMs.value = 0L
        _uiState.update {
            it.copy(
                activeVideo = detail.video,
                isPlaying = false,
                isBuffering = true,
                durationMs = detail.video.durationSec * 1000L,
                sponsorSegments = sortedSegments,
                lastSkippedSegment = null,
                abStartMs = null,
                abEndMs = null,
                chapters = detail.chapters,
                qualities = detail.qualities,
                selectedQualityLabel = initialCandidate.label.ifBlank { initialQuality },
                playbackError = null,
                useWebFallback = false,
                activeVideoIdForWeb = detail.video.videoId,
            )
        }
    }

    /**
     * Starts Web-Native YouTube IFrame playback immediately without waiting for native stream extraction.
     * Also launches [WebBackgroundService] so audio continues playing when backgrounded or screen-off.
     */
    fun startWebNativePlayback(video: VideoItem, segments: List<SponsorSegment> = emptyList()) {
        cancelBufferingWatchdog()
        stopAndClearPlayer(mediaController)
        stopAndClearPlayer(fallbackPlayer)
        isPlayingOffline = false
        currentDetail = null
        candidates = emptyList()
        currentCandidateIndex = 0
        localSkippedIds.clear()
        localBypassedIds.clear()
        skipToastJob?.cancel()
        lastWebIsPlaying = true

        val sortedSegments = segments.sortedBy { it.startSec }
        _positionMs.value = 0L
        _uiState.update {
            it.copy(
                activeVideo = video,
                isPlaying = true,
                isBuffering = true,
                durationMs = video.durationSec * 1000L,
                sponsorSegments = sortedSegments,
                lastSkippedSegment = null,
                abStartMs = null,
                abEndMs = null,
                chapters = emptyList(),
                qualities = emptyList(),
                selectedQualityLabel = "Auto",
                playbackError = null,
                useWebFallback = true,
                activeVideoIdForWeb = video.videoId,
            )
        }
        WebBackgroundService.startOrUpdate(
            context = appContext,
            title = video.title,
            author = video.channelName,
            isPlaying = true,
        )
    }

    /**
     * Silently stores [detail] and builds native stream [candidates] WITHOUT interrupting active
     * Web-Native playback, so switching to Native or quality picker works anytime.
     */
    fun attachDetailForWebPlayback(detail: VideoDetail) {
        currentDetail = detail
        candidates = buildStreamCandidates(detail, _uiState.value.isAudioMode)
        currentCandidateIndex = 0
        _uiState.update {
            it.copy(
                chapters = detail.chapters.ifEmpty { it.chapters },
                qualities = detail.qualities.ifEmpty { it.qualities },
                durationMs = if (it.durationMs <= 0L) detail.video.durationSec * 1000L else it.durationMs,
            )
        }
    }

    /**
     * Receives playback state updates from the Web-Native YouTube IFrame JS bridge.
     * Syncs notification state, enforces SponsorBlock auto-skip, and enforces A-B loop bounds.
     */
    fun onWebPlayerStateChanged(isPlaying: Boolean, currentTimeMs: Long, durationMs: Long) {
        val state = _uiState.value
        if (!state.useWebFallback) return

        val safePosMs = currentTimeMs.coerceAtLeast(0L)
        _positionMs.value = safePosMs
        _uiState.update {
            it.copy(
                isPlaying = isPlaying,
                isBuffering = false,
                durationMs = durationMs.coerceAtLeast(it.durationMs),
                playbackError = null,
            )
        }

        val active = _uiState.value.activeVideo
        if (active != null && lastWebIsPlaying != isPlaying) {
            lastWebIsPlaying = isPlaying
            WebBackgroundService.startOrUpdate(
                context = appContext,
                title = active.title,
                author = active.channelName,
                isPlaying = isPlaying,
            )
        }

        // A-B Loop enforcement
        val abStart = state.abStartMs
        val abEnd = state.abEndMs
        if (abStart != null && abEnd != null && abEnd > abStart && safePosMs >= abEnd) {
            webCommandHandler?.invoke("seekTo", abStart / 1000.0)
            _positionMs.value = abStart
            return
        }

        // SponsorBlock auto-skip enforcement
        if (!isPlaying) return
        val currentSec = safePosMs / 1000.0
        for (segment in state.sponsorSegments) {
            if (segment.uuid in localSkippedIds || segment.uuid in localBypassedIds) continue
            val threshold = (segment.endSec - VeloPlaybackService.SPONSOR_END_BUFFER_SEC)
                .coerceAtLeast(segment.startSec)
            if (currentSec >= segment.startSec && currentSec < threshold) {
                localSkippedIds.add(segment.uuid)
                webCommandHandler?.invoke("seekTo", segment.endSec)
                _positionMs.value = (segment.endSec * 1000.0).toLong().coerceAtLeast(0L)
                showSponsorSkippedToast(segment)
                break
            }
        }
    }

    /** Triggered by the Web-Native YouTube IFrame JS bridge when the video finishes playing. */
    fun onWebVideoEnded() {
        if (!_uiState.value.useWebFallback) return
        _uiState.update { it.copy(isPlaying = false, isBuffering = false) }
        val active = _uiState.value.activeVideo
        if (active != null && lastWebIsPlaying != false) {
            lastWebIsPlaying = false
            WebBackgroundService.startOrUpdate(
                context = appContext,
                title = active.title,
                author = active.channelName,
                isPlaying = false,
            )
        }
        onVideoEndedListener?.invoke()
    }

    fun updateSponsorSegments(segments: List<SponsorSegment>) {
        val sorted = segments.sortedBy { it.startSec }
        VeloPlaybackService.activeInstance?.setSponsorSegments(sorted)
        _uiState.update { it.copy(sponsorSegments = sorted) }
    }

    fun triggerWebFallback(video: VideoItem, message: String? = null) {
        cancelBufferingWatchdog()
        stopAndClearPlayer(mediaController)
        stopAndClearPlayer(fallbackPlayer)
        localSkippedIds.clear()
        localBypassedIds.clear()
        lastWebIsPlaying = null
        _uiState.update {
            it.copy(
                activeVideo = video,
                isPlaying = false,
                isBuffering = false,
                playbackError = message,
                useWebFallback = true,
                activeVideoIdForWeb = video.videoId,
            )
        }
    }

    fun retryNativePlayback() {
        val detail = currentDetail ?: return
        playVideo(detail, _uiState.value.sponsorSegments)
    }

    fun stopPlayback() {
        cancelBufferingWatchdog()
        candidates = emptyList()
        currentCandidateIndex = 0
        isPlayingOffline = false
        currentDetail = null
        lastWebIsPlaying = null
        localSkippedIds.clear()
        localBypassedIds.clear()
        WebBackgroundService.stop(appContext)
        stopAndClearPlayer(mediaController)
        stopAndClearPlayer(fallbackPlayer)
        _uiState.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                playbackError = null,
                useWebFallback = false,
                activeVideoIdForWeb = null,
            )
        }
    }

    private fun stopAndClearPlayer(player: Player?) {
        if (player == null) return
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
    }

    private fun startBufferingWatchdog() {
        if (_uiState.value.useWebFallback || isPlayingOffline) return
        if (bufferingWatchdogJob?.isActive == true) return
        bufferingWatchdogJob = scope.launch {
            delay(BUFFERING_STALL_TIMEOUT_MS)
            val player = activePlayer
            val state = player?.playbackState ?: Player.STATE_IDLE
            val stalled = player != null &&
                player.playWhenReady &&
                (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE) &&
                !_uiState.value.useWebFallback &&
                !isPlayingOffline
            if (stalled) {
                advanceCandidateOrWebFallback(
                    reason = "Buffering terlalu lama (${BUFFERING_STALL_TIMEOUT_MS / 1000L}d)",
                )
            }
        }
    }

    private fun cancelBufferingWatchdog() {
        bufferingWatchdogJob?.cancel()
        bufferingWatchdogJob = null
    }

    private fun buildMediaItem(
        detail: VideoDetail,
        url: String,
        isHls: Boolean,
        isDash: Boolean,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(detail.video.title)
            .setArtist(detail.video.channelName)
            .setArtworkUri(detail.video.thumbnail.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

        val mediaItemBuilder = MediaItem.Builder()
            .setMediaId(detail.video.videoId)
            .setUri(url)
            .setMediaMetadata(metadata)

        when {
            isDash || isDashUrl(url) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            isHls || isHlsUrl(url) -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }

        return mediaItemBuilder.build()
    }

    private fun prepareCandidateStream(
        detail: VideoDetail,
        candidate: StreamCandidate,
        resumePositionMs: Long,
        autoPlay: Boolean,
    ) {
        val ua = candidate.userAgent.takeIf { it.isNotBlank() }
            ?: resolveUserAgentForUrl(candidate.url, detail.streamUserAgent)
        fallbackUserAgent = ua
        sendUserAgentCommand(ua)

        val videoItem = buildMediaItem(
            detail = detail,
            url = candidate.url,
            isHls = candidate.isHls,
            isDash = candidate.isDash,
        )
        val audioUrl = candidate.audioUrl?.takeIf { it.isNotBlank() }

        if (audioUrl != null) {
            val audioItem = MediaItem.Builder()
                .setMediaId("${detail.video.videoId}_audio")
                .setUri(audioUrl)
                .build()
            val service = VeloPlaybackService.activeInstance
            if (mediaController != null && service != null) {
                service.setMergedMediaSource(videoItem, audioItem, resumePositionMs, autoPlay)
            } else {
                val exo = ensureFallbackPlayer()
                val factory = fallbackMediaSourceFactory
                if (factory != null) {
                    val merged = MergingMediaSource(
                        factory.createMediaSource(videoItem),
                        factory.createMediaSource(audioItem),
                    )
                    if (resumePositionMs > 0L) {
                        exo.setMediaSource(merged, resumePositionMs)
                    } else {
                        exo.setMediaSource(merged)
                    }
                } else {
                    if (resumePositionMs > 0L) {
                        exo.setMediaItem(videoItem, resumePositionMs)
                    } else {
                        exo.setMediaItem(videoItem)
                    }
                }
                exo.prepare()
                exo.playWhenReady = autoPlay
            }
        } else {
            val player = ensurePlayer()
            if (resumePositionMs > 0L) {
                player.setMediaItem(videoItem, resumePositionMs)
            } else {
                player.setMediaItem(videoItem)
            }
            player.prepare()
            player.playWhenReady = autoPlay
        }

        if (autoPlay && !isPlayingOffline) {
            startBufferingWatchdog()
        } else {
            cancelBufferingWatchdog()
        }
    }

    private fun advanceCandidateOrWebFallback(reason: String) {
        val detail = currentDetail
        val nextIndex = currentCandidateIndex + 1
        if (detail != null && nextIndex < candidates.size) {
            currentCandidateIndex = nextIndex
            val nextCandidate = candidates[nextIndex]
            val resumePos = (activePlayer?.currentPosition ?: 0L).coerceAtLeast(0L)
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = true,
                    playbackError = null,
                )
            }
            prepareCandidateStream(
                detail = detail,
                candidate = nextCandidate,
                resumePositionMs = resumePos,
                autoPlay = true,
            )
        } else if (detail != null) {
            triggerWebFallback(
                video = detail.video,
                message = "Stream native gagal ($reason), memutar lewat YouTube player.",
            )
        } else {
            val active = _uiState.value.activeVideo
            if (active != null) {
                triggerWebFallback(active, "Stream gagal dimuat ($reason).")
            } else {
                _uiState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        playbackError = "Gagal memutar video ($reason).",
                    )
                }
            }
        }
    }

    private fun handleStreamError(error: PlaybackException) {
        cancelBufferingWatchdog()
        if (isPlayingOffline) {
            _uiState.update {
                it.copy(
                    isPlaying = false,
                    isBuffering = false,
                    playbackError = "File offline tidak dapat diputar (${error.errorCodeName}).",
                )
            }
            return
        }
        advanceCandidateOrWebFallback(error.errorCodeName)
    }

    fun playOfflineMedia(item: app.velotube.player.core.model.OfflineDownloadItem) {
        cancelBufferingWatchdog()
        currentDetail = null
        candidates = emptyList()
        currentCandidateIndex = 0
        isPlayingOffline = true
        localSkippedIds.clear()
        localBypassedIds.clear()
        skipToastJob?.cancel()

        val uri = Uri.parse(item.contentUri)
        val isAudio = item.format.contains("MP3", ignoreCase = true) ||
            item.format.contains("M4A", ignoreCase = true) ||
            item.format.contains("AUDIO", ignoreCase = true)

        val videoItem = VideoItem(
            videoId = item.videoId,
            title = item.title,
            channelName = "${item.channelName} • Offline (${item.format})",
            thumbnail = item.thumbnail,
        )

        val metadata = MediaMetadata.Builder()
            .setTitle(item.title)
            .setArtist(item.channelName)
            .setArtworkUri(item.thumbnail.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(uri)
            .setMediaMetadata(metadata)
            .build()

        val player = ensurePlayer()
        player.setMediaItem(mediaItem)
        player.prepare()
        player.playWhenReady = true

        VeloPlaybackService.activeInstance?.setSponsorSegments(emptyList())
        VeloPlaybackService.activeInstance?.clearAbLoop()
        sendAudioModeCommand(isAudio)

        _positionMs.value = 0L
        _uiState.update {
            it.copy(
                activeVideo = videoItem,
                isPlaying = false,
                isBuffering = true,
                isAudioMode = isAudio,
                durationMs = 0L,
                sponsorSegments = emptyList(),
                lastSkippedSegment = null,
                abStartMs = null,
                abEndMs = null,
                chapters = emptyList(),
                qualities = emptyList(),
                selectedQualityLabel = "Offline (${item.format})",
                playbackError = null,
                useWebFallback = false,
                activeVideoIdForWeb = null,
            )
        }
    }

    fun togglePlayPause() {
        if (_uiState.value.useWebFallback) {
            webCommandHandler?.invoke("togglePlay", 0.0)
            return
        }
        val player = activePlayer ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0L)
            }
            player.play()
        }
    }

    fun play() {
        if (_uiState.value.useWebFallback) {
            webCommandHandler?.invoke("play", 0.0)
            return
        }
        val player = activePlayer ?: return
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0L)
        }
        player.play()
    }

    fun pause() {
        if (_uiState.value.useWebFallback) {
            webCommandHandler?.invoke("pause", 0.0)
            return
        }
        activePlayer?.pause()
    }

    fun seekTo(ms: Long) {
        if (_uiState.value.useWebFallback) {
            val maxDuration = _uiState.value.durationMs
            val clamped = if (maxDuration > 0L) ms.coerceIn(0L, maxDuration) else ms.coerceAtLeast(0L)
            webCommandHandler?.invoke("seekTo", clamped / 1000.0)
            _positionMs.value = clamped
            return
        }
        val player = activePlayer ?: return
        val maxDuration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET } ?: _uiState.value.durationMs
        val clamped = if (maxDuration > 0L) ms.coerceIn(0L, maxDuration) else ms.coerceAtLeast(0L)
        player.seekTo(clamped)
        _positionMs.value = clamped
    }

    fun seekBy(deltaMs: Long) {
        if (_uiState.value.useWebFallback) {
            seekTo(_positionMs.value + deltaMs)
            return
        }
        val player = activePlayer ?: return
        seekTo(player.currentPosition + deltaMs)
    }

    fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        if (_uiState.value.useWebFallback) {
            webCommandHandler?.invoke("setRate", clamped.toDouble())
        } else {
            activePlayer?.setPlaybackSpeed(clamped)
        }
        _uiState.update { it.copy(playbackSpeed = clamped) }
    }

    fun setPlaybackSpeed(speed: Float) {
        setSpeed(speed)
    }

    fun toggleLoop() {
        val next = !_uiState.value.isLooping
        activePlayer?.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        _uiState.update { it.copy(isLooping = next) }
    }

    fun toggleAudioMode() {
        val next = !_uiState.value.isAudioMode
        sendAudioModeCommand(next)
        _uiState.update { it.copy(isAudioMode = next) }
    }

    fun toggleFullscreen() {
        _uiState.update { it.copy(isFullscreen = !it.isFullscreen) }
    }

    fun exitFullscreen() {
        _uiState.update { it.copy(isFullscreen = false) }
    }

    fun toggleZoomToFill() {
        _uiState.update { it.copy(zoomToFill = !it.zoomToFill) }
    }

    fun toggleLock() {
        _uiState.update { it.copy(isLocked = !it.isLocked) }
    }

    fun setAbPointA() {
        val current = activePlayer?.currentPosition ?: _positionMs.value
        val existingB = _uiState.value.abEndMs
        val newB = if (existingB != null && existingB <= current) null else existingB
        _uiState.update { it.copy(abStartMs = current, abEndMs = newB) }
        pushAbLoop(current, newB)
    }

    fun setAbPointB() {
        val current = activePlayer?.currentPosition ?: _positionMs.value
        val startA = _uiState.value.abStartMs ?: 0L
        if (current <= startA) return
        _uiState.update { it.copy(abStartMs = startA, abEndMs = current) }
        pushAbLoop(startA, current)
    }

    fun clearAbLoop() {
        _uiState.update { it.copy(abStartMs = null, abEndMs = null) }
        val controller = mediaController
        if (controller != null) {
            controller.sendCustomCommand(
                SessionCommand(VeloPlaybackService.CMD_CLEAR_AB_LOOP, Bundle.EMPTY),
                Bundle.EMPTY,
            )
        } else {
            VeloPlaybackService.activeInstance?.clearAbLoop()
        }
    }

    fun undoLastSkip() {
        val segment = _uiState.value.lastSkippedSegment ?: return
        skipToastJob?.cancel()
        _uiState.update { it.copy(lastSkippedSegment = null) }

        val targetMs = (segment.startSec * 1000.0).toLong().coerceAtLeast(0L)
        localBypassedIds.add(segment.uuid)
        localSkippedIds.remove(segment.uuid)

        if (_uiState.value.useWebFallback) {
            webCommandHandler?.invoke("seekTo", segment.startSec)
            _positionMs.value = targetMs
            return
        }

        val controller = mediaController
        if (controller != null) {
            val args = Bundle().apply {
                putString(VeloPlaybackService.EXTRA_SKIPPED_UUID, segment.uuid)
                putString(VeloPlaybackService.EXTRA_SKIPPED_CATEGORY, segment.category)
                putDouble(VeloPlaybackService.EXTRA_SKIPPED_START_SEC, segment.startSec)
                putDouble(VeloPlaybackService.EXTRA_SKIPPED_END_SEC, segment.endSec)
            }
            controller.sendCustomCommand(
                SessionCommand(VeloPlaybackService.CMD_BYPASS_SEGMENT, args),
                args,
            )
        } else {
            VeloPlaybackService.activeInstance?.undoSkip(segment) ?: activePlayer?.seekTo(targetMs)
        }
        _positionMs.value = targetMs
    }

    fun selectQuality(option: VideoQualityOption) {
        val player = activePlayer ?: return
        val detail = currentDetail ?: return
        val resumePos = player.currentPosition
        val wasPlaying = player.playWhenReady

        val idx = candidates.indexOfFirst { it.url == option.url }
        val candidate = if (idx >= 0) {
            currentCandidateIndex = idx
            candidates[idx]
        } else {
            val ua = option.userAgent?.takeIf { it.isNotBlank() }
                ?: resolveUserAgentForUrl(option.url, detail.streamUserAgent)
            StreamCandidate(
                url = option.url,
                userAgent = ua,
                audioUrl = if (option.isVideoOnly) detail.audioUrl?.takeIf { it.isNotBlank() } else null,
                isHls = isHlsUrl(option.url),
                isDash = isDashUrl(option.url),
                label = option.label,
            )
        }

        prepareCandidateStream(
            detail = detail,
            candidate = candidate,
            resumePositionMs = resumePos,
            autoPlay = wasPlaying,
        )

        _uiState.update {
            it.copy(
                isPlaying = false,
                isBuffering = true,
                selectedQualityLabel = option.label,
                playbackError = null,
                useWebFallback = false,
            )
        }
    }

    fun release() {
        cancelBufferingWatchdog()
        positionTickerJob?.cancel()
        skipToastJob?.cancel()
        VeloPlaybackService.sponsorSkipListener = null
        WebBackgroundService.onTogglePlayPause = null
        WebBackgroundService.onStopPlayback = null
        webCommandHandler = null
        onVideoEndedListener = null
        lastWebIsPlaying = null
        WebBackgroundService.stop(appContext)

        mediaController?.removeListener(playerListener)
        mediaController = null

        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null

        fallbackPlayer?.removeListener(playerListener)
        fallbackPlayer?.release()
        fallbackPlayer = null
        fallbackMediaSourceFactory = null

        _playerFlow.value = null
        scope.cancel()
    }

    private fun sendUserAgentCommand(userAgent: String) {
        if (userAgent.isBlank()) return
        VeloPlaybackService.activeInstance?.setStreamUserAgent(userAgent)
        val controller = mediaController ?: return
        val args = Bundle().apply {
            putString(VeloPlaybackService.EXTRA_USER_AGENT, userAgent)
        }
        controller.sendCustomCommand(
            SessionCommand(VeloPlaybackService.CMD_SET_USER_AGENT, args),
            args,
        )
    }

    private fun sendAudioModeCommand(enabled: Boolean) {
        val controller = mediaController
        if (controller != null) {
            val args = Bundle().apply {
                putBoolean(VeloPlaybackService.EXTRA_AUDIO_MODE, enabled)
            }
            controller.sendCustomCommand(
                SessionCommand(VeloPlaybackService.CMD_SET_AUDIO_MODE, args),
                args,
            )
        } else {
            fallbackPlayer?.let { exo ->
                exo.trackSelectionParameters = exo.trackSelectionParameters
                    .buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
                    .build()
            }
            VeloPlaybackService.activeInstance?.setAudioOnlyMode(enabled)
        }
    }

    private fun pushAbLoop(startMs: Long?, endMs: Long?) {
        val controller = mediaController
        if (controller != null) {
            val args = Bundle().apply {
                if (startMs != null) putLong(VeloPlaybackService.EXTRA_AB_START_MS, startMs)
                if (endMs != null) putLong(VeloPlaybackService.EXTRA_AB_END_MS, endMs)
            }
            controller.sendCustomCommand(
                SessionCommand(VeloPlaybackService.CMD_SET_AB_LOOP, args),
                args,
            )
        } else {
            VeloPlaybackService.activeInstance?.setAbLoop(startMs, endMs)
        }
    }

    private fun showSponsorSkippedToast(segment: SponsorSegment) {
        _uiState.update { it.copy(lastSkippedSegment = segment) }
        skipToastJob?.cancel()
        skipToastJob = scope.launch {
            delay(SKIP_TOAST_DURATION_MS)
            _uiState.update { current ->
                if (current.lastSkippedSegment?.uuid == segment.uuid) {
                    current.copy(lastSkippedSegment = null)
                } else {
                    current
                }
            }
        }
    }

    private fun startPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = scope.launch {
            while (isActive) {
                val player = activePlayer
                if (player != null) {
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    if (_positionMs.value != pos) {
                        _positionMs.value = pos
                    }

                    // Keep fallback ExoPlayer enforcing A-B loop & SponsorBlock when service isn't connected yet.
                    if (mediaController == null && fallbackPlayer != null && player.isPlaying) {
                        enforceLocalFallbackBounds(player, pos)
                    }
                }
                delay(VeloPlaybackService.TICK_INTERVAL_MS)
            }
        }
    }

    private fun enforceLocalFallbackBounds(player: Player, currentMs: Long) {
        val state = _uiState.value
        val start = state.abStartMs
        val end = state.abEndMs
        if (start != null && end != null && end > start && currentMs >= end) {
            player.seekTo(start)
            _positionMs.value = start
            return
        }

        val currentSec = currentMs / 1000.0
        for (segment in state.sponsorSegments) {
            if (segment.uuid in localSkippedIds || segment.uuid in localBypassedIds) continue
            val threshold = (segment.endSec - VeloPlaybackService.SPONSOR_END_BUFFER_SEC)
                .coerceAtLeast(segment.startSec)
            if (currentSec >= segment.startSec && currentSec < threshold) {
                localSkippedIds.add(segment.uuid)
                val targetMs = (segment.endSec * 1000.0).toLong().coerceAtLeast(0L)
                player.seekTo(targetMs)
                _positionMs.value = targetMs
                showSponsorSkippedToast(segment)
                break
            }
        }
    }

    companion object {
        private const val SKIP_TOAST_DURATION_MS = 4500L
        private const val BUFFERING_STALL_TIMEOUT_MS = 8_000L

        internal fun buildStreamCandidates(detail: VideoDetail, isAudioMode: Boolean): List<StreamCandidate> {
            val fromDetail = detail.streamCandidates.filter { it.url.isNotBlank() }
            return buildList {
                if (isAudioMode && !detail.audioUrl.isNullOrBlank()) {
                    add(
                        StreamCandidate(
                            url = detail.audioUrl,
                            userAgent = resolveUserAgentForUrl(detail.audioUrl, detail.streamUserAgent),
                            isHls = isHlsUrl(detail.audioUrl),
                            isDash = isDashUrl(detail.audioUrl),
                            label = "Audio",
                        ),
                    )
                }
                if (fromDetail.isNotEmpty()) {
                    addAll(fromDetail)
                } else {
                    detail.hlsUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        add(
                            StreamCandidate(
                                url = url,
                                userAgent = resolveUserAgentForUrl(url, detail.streamUserAgent),
                                isHls = true,
                                label = "Auto (HLS)",
                            ),
                        )
                    }
                    detail.streamUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        add(
                            StreamCandidate(
                                url = url,
                                userAgent = resolveUserAgentForUrl(url, detail.streamUserAgent),
                                isHls = isHlsUrl(url),
                                isDash = isDashUrl(url),
                                label = "Auto",
                            ),
                        )
                    }
                    detail.fallbackStreamUrls.forEach { url ->
                        if (url.isNotBlank()) {
                            add(
                                StreamCandidate(
                                    url = url,
                                    userAgent = resolveUserAgentForUrl(url, detail.streamUserAgent),
                                    isHls = isHlsUrl(url),
                                    isDash = isDashUrl(url),
                                    label = "Fallback",
                                ),
                            )
                        }
                    }
                    detail.qualities.forEach { quality ->
                        if (quality.url.isNotBlank()) {
                            val ua = quality.userAgent?.takeIf { it.isNotBlank() }
                                ?: resolveUserAgentForUrl(quality.url, detail.streamUserAgent)
                            add(
                                StreamCandidate(
                                    url = quality.url,
                                    userAgent = ua,
                                    audioUrl = if (quality.isVideoOnly) {
                                        detail.audioUrl?.takeIf { it.isNotBlank() }
                                    } else {
                                        null
                                    },
                                    isHls = isHlsUrl(quality.url),
                                    isDash = isDashUrl(quality.url),
                                    label = quality.label,
                                ),
                            )
                        }
                    }
                    detail.audioUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        add(
                            StreamCandidate(
                                url = url,
                                userAgent = resolveUserAgentForUrl(url, detail.streamUserAgent),
                                isHls = isHlsUrl(url),
                                isDash = isDashUrl(url),
                                label = "Audio",
                            ),
                        )
                    }
                }
            }.distinctBy { Triple(it.url, it.audioUrl, it.userAgent) }
        }

        internal fun resolveUserAgentForUrl(url: String, preferredUserAgent: String?): String {
            val lower = url.lowercase()
            return when {
                lower.contains("c=ios") || lower.contains("hls_variant") || lower.contains("hls_playlist") ->
                    YouTubeRepository.IOS_USER_AGENT
                lower.contains("c=android_vr") ->
                    YouTubeRepository.ANDROID_VR_USER_AGENT
                lower.contains("c=android") ->
                    YouTubeRepository.ANDROID_USER_AGENT
                lower.contains("googlevideo.com") ->
                    preferredUserAgent?.takeIf { it.isNotBlank() } ?: YouTubeRepository.IOS_USER_AGENT
                else ->
                    YouTubeRepository.WEB_USER_AGENT
            }
        }

        internal fun isHlsUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains(".m3u8") ||
                lower.contains("hls_variant") ||
                lower.contains("hls_playlist") ||
                lower.contains("/manifest/hls")
        }

        internal fun isDashUrl(url: String): Boolean {
            val lower = url.lowercase()
            return lower.contains(".mpd") ||
                lower.contains("/manifest/dash") ||
                lower.contains("dash_manifest")
        }
    }
}
