package app.velotube.player.feature.player

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.velotube.player.core.model.SponsorSegment
import app.velotube.player.core.network.YouTubeRepository
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Foreground-capable Media3 [MediaSessionService] that owns the single [ExoPlayer] instance.
 *
 * Features:
 * - Audio focus + MOVIE media attributes + audio-becoming-noisy handling.
 * - Dynamic User-Agent HTTP DataSource wrapped in [DefaultDataSource] so YouTube InnerTube
 *   (IOS HLS / ANDROID_VR / ANDROID) and offline content:// files all play reliably.
 * - Clean audio-only mode that disables the video renderer track via [TrackSelectionParameters]
 *   without interrupting audio playback.
 * - 250ms coroutine ticker enforcing SponsorBlock auto-skip (with Undo support) and A-B loop bounds.
 */
@UnstableApi
class VeloPlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var mediaSourceFactory: DefaultMediaSourceFactory? = null
    private var tickerJob: Job? = null

    @Volatile
    private var sponsorSegments: List<SponsorSegment> = emptyList()

    private val skippedSegmentIds: MutableSet<String> = mutableSetOf()
    private val bypassedSegmentIds: MutableSet<String> = mutableSetOf()

    @Volatile
    private var abStartMs: Long? = null

    @Volatile
    private var abEndMs: Long? = null

    @Volatile
    private var isAudioOnlyMode: Boolean = false

    @Volatile
    private var streamUserAgent: String = YouTubeRepository.IOS_USER_AGENT

    override fun onCreate() {
        super.onCreate()
        activeInstance = this

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val dynamicHttpFactory = DataSource.Factory {
            DefaultHttpDataSource.Factory()
                .setUserAgent(streamUserAgent)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000)
                .createDataSource()
        }
        val factory = DefaultMediaSourceFactory(
            DefaultDataSource.Factory(this, dynamicHttpFactory),
        )
        mediaSourceFactory = factory

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(factory)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                addListener(playerListener)
            }

        player = exoPlayer

        val sessionActivityIntent = packageManager
            .getLaunchIntentForPackage(packageName)
            ?.apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        val sessionActivityPendingIntent = sessionActivityIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val sessionBuilder = MediaSession.Builder(this, exoPlayer)
            .setCallback(sessionCallback)

        if (sessionActivityPendingIntent != null) {
            sessionBuilder.setSessionActivity(sessionActivityPendingIntent)
        }

        mediaSession = sessionBuilder.build()
        startTicker()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = mediaSession?.player
        if (currentPlayer == null || !currentPlayer.playWhenReady || currentPlayer.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        activeInstance = null
        sponsorSkipListener = null
        tickerJob?.cancel()
        tickerJob = null
        serviceScope.cancel()
        mediaSession?.run {
            player.removeListener(playerListener)
            player.release()
            release()
        }
        mediaSession = null
        mediaSourceFactory = null
        player = null
        super.onDestroy()
    }

    /** Updates the User-Agent used by future HTTP stream requests (IOS / ANDROID_VR / ANDROID / WEB). */
    fun setStreamUserAgent(userAgent: String) {
        if (userAgent.isNotBlank()) {
            streamUserAgent = userAgent
        }
    }

    /**
     * Loads a video-only adaptive stream merged with a separate audio stream using
     * [MergingMediaSource]. Caller should update [setStreamUserAgent] before invoking this.
     */
    fun setMergedMediaSource(
        videoItem: MediaItem,
        audioItem: MediaItem,
        startPositionMs: Long = 0L,
        playWhenReady: Boolean = true,
    ) {
        val exo = player ?: return
        val factory = mediaSourceFactory ?: return
        val videoSource = factory.createMediaSource(videoItem)
        val audioSource = factory.createMediaSource(audioItem)
        val merged = MergingMediaSource(videoSource, audioSource)
        if (startPositionMs > 0L) {
            exo.setMediaSource(merged, startPositionMs)
        } else {
            exo.setMediaSource(merged)
        }
        exo.prepare()
        exo.playWhenReady = playWhenReady
    }

    /** Replaces the active SponsorBlock segments and resets skip history for the new video. */
    fun setSponsorSegments(segments: List<SponsorSegment>) {
        sponsorSegments = segments.sortedBy { it.startSec }
        skippedSegmentIds.clear()
        bypassedSegmentIds.clear()
    }

    /** Enables or disables audio-only playback by detaching/re-attaching the video track. */
    fun setAudioOnlyMode(enabled: Boolean) {
        isAudioOnlyMode = enabled
        val exo = player ?: return
        exo.trackSelectionParameters = exo.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, enabled)
            .build()
    }

    /** Configures A-B loop bounds in milliseconds. Pass nulls to disable. */
    fun setAbLoop(startMs: Long?, endMs: Long?) {
        abStartMs = startMs
        abEndMs = endMs
    }

    /** Clears A-B loop bounds. */
    fun clearAbLoop() {
        abStartMs = null
        abEndMs = null
    }

    /** Marks a segment as bypassed so Undo can seek back into it without immediately re-skipping. */
    fun bypassSegment(segment: SponsorSegment) {
        bypassedSegmentIds.add(segment.uuid)
        skippedSegmentIds.remove(segment.uuid)
    }

    /** Seeks back to the beginning of a previously skipped SponsorBlock segment and bypasses it. */
    fun undoSkip(segment: SponsorSegment) {
        bypassSegment(segment)
        val targetMs = (segment.startSec * 1000.0).toLong().coerceAtLeast(0L)
        player?.seekTo(targetMs)
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            while (isActive) {
                enforcePlaybackBounds()
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    private fun enforcePlaybackBounds() {
        val exo = player ?: return
        if (exo.playbackState == Player.STATE_IDLE || exo.playbackState == Player.STATE_ENDED) {
            return
        }

        val currentMs = exo.currentPosition
        if (currentMs < 0L) return

        // 1. A-B Loop enforcement
        val start = abStartMs
        val end = abEndMs
        if (start != null && end != null && end > start && currentMs >= end) {
            exo.seekTo(start)
            return
        }

        // 2. SponsorBlock auto-skip enforcement
        if (!exo.isPlaying) return
        val currentSec = currentMs / 1000.0
        val segments = sponsorSegments
        for (segment in segments) {
            if (segment.uuid in skippedSegmentIds || segment.uuid in bypassedSegmentIds) continue
            val skipEndThreshold = (segment.endSec - SPONSOR_END_BUFFER_SEC).coerceAtLeast(segment.startSec)
            if (currentSec >= segment.startSec && currentSec < skipEndThreshold) {
                skippedSegmentIds.add(segment.uuid)
                val targetMs = (segment.endSec * 1000.0).toLong().coerceAtLeast(0L)
                exo.seekTo(targetMs)
                notifySponsorSkipped(segment)
                break
            }
        }
    }

    private fun notifySponsorSkipped(segment: SponsorSegment) {
        sponsorSkipListener?.invoke(segment)
        val session = mediaSession ?: return
        val extras = Bundle().apply {
            putString(EXTRA_SKIPPED_UUID, segment.uuid)
            putString(EXTRA_SKIPPED_CATEGORY, segment.category)
            putDouble(EXTRA_SKIPPED_START_SEC, segment.startSec)
            putDouble(EXTRA_SKIPPED_END_SEC, segment.endSec)
        }
        session.broadcastCustomCommand(SessionCommand(CMD_SPONSOR_SKIPPED, extras), extras)
    }

    private val playerListener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                skippedSegmentIds.clear()
                bypassedSegmentIds.clear()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(TAG, "Playback error (${error.errorCodeName}): ${error.message}", error)
            player?.playWhenReady = false
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_SET_AUDIO_MODE, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_USER_AGENT, Bundle.EMPTY))
                .add(SessionCommand(CMD_SET_AB_LOOP, Bundle.EMPTY))
                .add(SessionCommand(CMD_CLEAR_AB_LOOP, Bundle.EMPTY))
                .add(SessionCommand(CMD_BYPASS_SEGMENT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_SET_AUDIO_MODE -> {
                    val enabled = args.getBoolean(EXTRA_AUDIO_MODE, false)
                    setAudioOnlyMode(enabled)
                }
                CMD_SET_USER_AGENT -> {
                    val ua = args.getString(EXTRA_USER_AGENT).orEmpty()
                    setStreamUserAgent(ua)
                }
                CMD_SET_AB_LOOP -> {
                    val start = if (args.containsKey(EXTRA_AB_START_MS)) args.getLong(EXTRA_AB_START_MS) else null
                    val end = if (args.containsKey(EXTRA_AB_END_MS)) args.getLong(EXTRA_AB_END_MS) else null
                    setAbLoop(start, end)
                }
                CMD_CLEAR_AB_LOOP -> {
                    clearAbLoop()
                }
                CMD_BYPASS_SEGMENT -> {
                    val uuid = args.getString(EXTRA_SKIPPED_UUID)
                    val startSec = args.getDouble(EXTRA_SKIPPED_START_SEC, 0.0)
                    val endSec = args.getDouble(EXTRA_SKIPPED_END_SEC, 0.0)
                    val category = args.getString(EXTRA_SKIPPED_CATEGORY).orEmpty()
                    if (!uuid.isNullOrBlank()) {
                        undoSkip(
                            SponsorSegment(
                                uuid = uuid,
                                startSec = startSec,
                                endSec = endSec,
                                category = category,
                            ),
                        )
                    }
                }
                else -> {
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    companion object {
        private const val TAG = "VeloPlaybackService"
        const val TICK_INTERVAL_MS = 250L
        const val SPONSOR_END_BUFFER_SEC = 0.15

        const val CMD_SET_AUDIO_MODE = "app.velotube.player.CMD_SET_AUDIO_MODE"
        const val CMD_SET_USER_AGENT = "app.velotube.player.CMD_SET_USER_AGENT"
        const val CMD_SET_AB_LOOP = "app.velotube.player.CMD_SET_AB_LOOP"
        const val CMD_CLEAR_AB_LOOP = "app.velotube.player.CMD_CLEAR_AB_LOOP"
        const val CMD_BYPASS_SEGMENT = "app.velotube.player.CMD_BYPASS_SEGMENT"
        const val CMD_SPONSOR_SKIPPED = "app.velotube.player.CMD_SPONSOR_SKIPPED"

        const val EXTRA_AUDIO_MODE = "audio_mode"
        const val EXTRA_USER_AGENT = "user_agent"
        const val EXTRA_AB_START_MS = "ab_start_ms"
        const val EXTRA_AB_END_MS = "ab_end_ms"
        const val EXTRA_SKIPPED_UUID = "skipped_uuid"
        const val EXTRA_SKIPPED_CATEGORY = "skipped_category"
        const val EXTRA_SKIPPED_START_SEC = "skipped_start_sec"
        const val EXTRA_SKIPPED_END_SEC = "skipped_end_sec"

        @Volatile
        var activeInstance: VeloPlaybackService? = null
            private set

        @Volatile
        var sponsorSkipListener: ((SponsorSegment) -> Unit)? = null
    }
}

/**
 * Lightweight mediaPlayback foreground [Service] keeping Web-Native YouTube playback alive
 * when the app is backgrounded or the screen is turned off, with Play/Pause and Stop controls.
 */
class WebBackgroundService : Service() {

    private var lastTitle: String = "VeloTube"
    private var lastAuthor: String = ""
    private var lastIsPlaying: Boolean = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_PLAY -> {
                onTogglePlayPause?.invoke()
                // Update notification optimistically until web state reports back
                lastIsPlaying = !lastIsPlaying
                showForegroundNotification(lastTitle, lastAuthor, lastIsPlaying)
            }
            ACTION_STOP -> {
                onStopPlayback?.invoke()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_START_OR_UPDATE, null -> {
                val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { lastTitle }
                val author = intent?.getStringExtra(EXTRA_AUTHOR).orEmpty()
                val isPlaying = intent?.getBooleanExtra(EXTRA_IS_PLAYING, true) ?: true
                lastTitle = title
                lastAuthor = author
                lastIsPlaying = isPlaying
                showForegroundNotification(title, author, isPlaying)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        onStopPlayback?.invoke()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Pemutaran Latar Belakang",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Kontrol pemutaran video saat VeloTube berjalan di latar belakang"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun showForegroundNotification(title: String, author: String, isPlaying: Boolean) {
        ensureNotificationChannel()

        val contentIntent = packageManager
            .getLaunchIntentForPackage(packageName)
            ?.apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            ?.let { launchIntent ->
                PendingIntent.getActivity(
                    this,
                    REQ_CONTENT,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }

        val toggleIntent = Intent(this, WebBackgroundService::class.java).apply {
            action = ACTION_TOGGLE_PLAY
        }
        val togglePendingIntent = PendingIntent.getService(
            this,
            REQ_TOGGLE_PLAY,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, WebBackgroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val playPauseIcon = if (isPlaying) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val playPauseLabel = if (isPlaying) "Jeda" else "Putar"

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(playPauseIcon)
            .setContentTitle(title.ifBlank { "VeloTube" })
            .setContentText(author.ifBlank { "Memutar di latar belakang" })
            .setContentIntent(contentIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(playPauseIcon, playPauseLabel, togglePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Tutup", stopPendingIntent)
            .build()

        val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        } else {
            0
        }

        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType)
        }.onFailure { err ->
            Log.w(TAG, "Gagal memulai foreground service WebBackgroundService: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "WebBackgroundService"
        const val CHANNEL_ID = "velotube_bg_playback"
        const val NOTIFICATION_ID = 2042

        const val ACTION_START_OR_UPDATE = "app.velotube.player.web.START_OR_UPDATE"
        const val ACTION_TOGGLE_PLAY = "app.velotube.player.web.TOGGLE_PLAY"
        const val ACTION_STOP = "app.velotube.player.web.STOP"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_AUTHOR = "extra_author"
        const val EXTRA_IS_PLAYING = "extra_is_playing"

        private const val REQ_CONTENT = 100
        private const val REQ_TOGGLE_PLAY = 101
        private const val REQ_STOP = 102

        @Volatile
        var onTogglePlayPause: (() -> Unit)? = null

        @Volatile
        var onStopPlayback: (() -> Unit)? = null

        fun startOrUpdate(context: Context, title: String, author: String, isPlaying: Boolean) {
            runCatching {
                val intent = Intent(context, WebBackgroundService::class.java).apply {
                    action = ACTION_START_OR_UPDATE
                    putExtra(EXTRA_TITLE, title)
                    putExtra(EXTRA_AUTHOR, author)
                    putExtra(EXTRA_IS_PLAYING, isPlaying)
                }
                ContextCompat.startForegroundService(context, intent)
            }.onFailure { err ->
                Log.w(TAG, "Gagal startOrUpdate WebBackgroundService: ${err.message}")
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context, WebBackgroundService::class.java)
                context.stopService(intent)
            }.onFailure { err ->
                Log.w(TAG, "Gagal stop WebBackgroundService: ${err.message}")
            }
        }
    }
}

