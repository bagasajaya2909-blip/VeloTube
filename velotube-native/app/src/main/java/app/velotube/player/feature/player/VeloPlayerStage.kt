package app.velotube.player.feature.player

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.velotube.player.core.designsystem.VeloTheme
import app.velotube.player.core.model.SponsorSegment
import app.velotube.player.core.model.VideoChapter
import app.velotube.player.core.model.formatTime
import kotlinx.coroutines.delay
import kotlin.math.abs

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/**
 * Native Media3 Compose player stage hosting [PlayerView] with ALL custom Material 3 HUD controls
 * rendered INSIDE the fullscreen container (fixing the WebView fullscreen control-loss bug).
 */
@UnstableApi
@Composable
fun VeloPlayerStage(
    controller: PlayerController,
    modifier: Modifier = Modifier,
    onRequestPip: (() -> Unit)? = null,
    onNextVideo: (() -> Unit)? = null,
    onMinimize: (() -> Unit)? = null,
    onRetry: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }

    val uiState by controller.uiState.collectAsState()
    val boundPlayer by controller.playerFlow.collectAsState()

    var hudVisible by remember { mutableStateOf(true) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    var speedMenuOpen by remember { mutableStateOf(false) }
    var qualityMenuOpen by remember { mutableStateOf(false) }

    // Double-tap seek indicator
    var seekRippleSide by remember { mutableIntStateOf(0) } // -1 left, +1 right, 0 none
    var seekRippleToken by remember { mutableIntStateOf(0) }

    // Long-press 2.0x boost
    var isTempBoostActive by remember { mutableStateOf(false) }
    var preBoostSpeed by remember { mutableFloatStateOf(1.0f) }

    // Vertical swipe brightness / volume pill
    var overlayPillText by remember { mutableStateOf<String?>(null) }
    var overlayPillIsBrightness by remember { mutableStateOf(true) }
    var overlayPillToken by remember { mutableIntStateOf(0) }

    // Auto-hide HUD after 3.5s when playing & unlocked
    LaunchedEffect(hudVisible, uiState.isPlaying, uiState.isLocked, speedMenuOpen, qualityMenuOpen) {
        if (hudVisible && uiState.isPlaying && !uiState.isLocked && !speedMenuOpen && !qualityMenuOpen) {
            delay(3500L)
            hudVisible = false
        }
    }

    // Clear double-tap ripple
    LaunchedEffect(seekRippleToken) {
        if (seekRippleToken > 0) {
            delay(650L)
            seekRippleSide = 0
        }
    }

    // Clear brightness / volume pill
    LaunchedEffect(overlayPillToken) {
        if (overlayPillToken > 0) {
            delay(900L)
            overlayPillText = null
        }
    }

    // True native fullscreen: landscape orientation + immersive system bars + keep screen on
    DisposableEffect(activity, uiState.isFullscreen) {
        val window = activity?.window
        if (activity != null && window != null) {
            val previousOrientation = activity.requestedOrientation
            val hadKeepScreenOn = (window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)

            if (uiState.isFullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                insetsController.hide(WindowInsetsCompat.Type.systemBars())
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                insetsController.show(WindowInsetsCompat.Type.systemBars())
                if (!hadKeepScreenOn) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            onDispose {
                if (uiState.isFullscreen) {
                    activity.requestedOrientation = previousOrientation
                    insetsController.show(WindowInsetsCompat.Type.systemBars())
                    if (!hadKeepScreenOn) {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        } else {
            onDispose { }
        }
    }

    val stageModifier = if (uiState.isFullscreen) {
        modifier
            .fillMaxSize()
            .background(Color.Black)
    } else {
        modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(Color.Black)
    }

    val webVideoId = uiState.activeVideoIdForWeb ?: uiState.activeVideo?.videoId
    if (uiState.useWebFallback && !webVideoId.isNullOrBlank()) {
        BackHandler(enabled = uiState.isFullscreen) {
            controller.exitFullscreen()
        }
        Box(modifier = stageModifier) {
            YouTubeWebFallbackPlayer(
                videoId = webVideoId,
                controller = controller,
                modifier = Modifier.fillMaxSize(),
                isFullscreen = uiState.isFullscreen,
                onFullscreenChange = { wantFs ->
                    if (wantFs != uiState.isFullscreen) {
                        controller.toggleFullscreen()
                    }
                },
            )
            // Minimal top-left minimize button so user can collapse without blocking WebView controls
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (onMinimize != null) {
                    IconButton(
                        onClick = onMinimize,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Perkecil",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.Black.copy(alpha = 0.62f),
                    modifier = Modifier.clickable { controller.retryNativePlayback() },
                ) {
                    Text(
                        text = "Mode Web • Coba Native",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
            // Native fullscreen toggle button so users can enter/exit fullscreen reliably in WebView mode
            IconButton(
                onClick = { controller.toggleFullscreen() },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f)),
            ) {
                Icon(
                    imageVector = if (uiState.isFullscreen) {
                        Icons.Rounded.FullscreenExit
                    } else {
                        Icons.Rounded.Fullscreen
                    },
                    contentDescription = if (uiState.isFullscreen) "Keluar layar penuh" else "Layar penuh",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        return
    }

    Box(
        modifier = stageModifier
            .onSizeChanged { stageSize = it }
            // Pinch-to-zoom toggles Zoom-to-Fill
            .pointerInput(uiState.isLocked) {
                if (!uiState.isLocked) {
                    var lastToggleTime = 0L
                    detectTransformGestures { _, _, zoom, _ ->
                        val now = System.currentTimeMillis()
                        if (now - lastToggleTime > 500L && abs(zoom - 1f) > 0.14f) {
                            if (zoom > 1.14f && !uiState.zoomToFill) {
                                controller.toggleZoomToFill()
                                lastToggleTime = now
                            } else if (zoom < 0.86f && uiState.zoomToFill) {
                                controller.toggleZoomToFill()
                                lastToggleTime = now
                            }
                        }
                    }
                }
            }
            // Single-tap HUD, double-tap +-10s, long-press 2.0x boost
            .pointerInput(uiState.isLocked, stageSize) {
                detectTapGestures(
                    onTap = {
                        hudVisible = !hudVisible
                    },
                    onDoubleTap = { offset ->
                        if (uiState.isLocked || stageSize.width <= 0) return@detectTapGestures
                        val ratio = offset.x / stageSize.width.toFloat()
                        when {
                            ratio < 0.30f -> {
                                controller.seekBy(-10_000L)
                                seekRippleSide = -1
                                seekRippleToken++
                            }
                            ratio > 0.70f -> {
                                controller.seekBy(10_000L)
                                seekRippleSide = 1
                                seekRippleToken++
                            }
                            else -> {
                                controller.togglePlayPause()
                            }
                        }
                    },
                    onLongPress = {
                        if (uiState.isLocked) return@detectTapGestures
                        preBoostSpeed = uiState.playbackSpeed
                        isTempBoostActive = true
                        controller.setSpeed(2.0f)
                    },
                    onPress = {
                        tryAwaitRelease()
                        if (isTempBoostActive) {
                            isTempBoostActive = false
                            controller.setSpeed(preBoostSpeed)
                        }
                    },
                )
            }
            // Vertical swipe left = window brightness, right = media volume
            .pointerInput(uiState.isLocked, stageSize) {
                if (uiState.isLocked) return@pointerInput
                var isLeftSide = true
                var startBrightness = 0.5f
                var startVolume = 0
                var maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                var accumulatedDrag = 0f

                detectVerticalDragGestures(
                    onDragStart = { startOffset ->
                        isLeftSide = stageSize.width <= 0 || startOffset.x < stageSize.width * 0.5f
                        accumulatedDrag = 0f
                        maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                        startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                        val attr = activity?.window?.attributes?.screenBrightness ?: -1f
                        startBrightness = if (attr in 0.0f..1.0f) attr else 0.5f
                    },
                    onVerticalDrag = { _, dragAmount ->
                        val height = stageSize.height.coerceAtLeast(1).toFloat()
                        accumulatedDrag -= dragAmount
                        val deltaFraction = accumulatedDrag / (height * 0.75f)
                        if (isLeftSide) {
                            val newBrightness = (startBrightness + deltaFraction).coerceIn(0.05f, 1.0f)
                            activity?.window?.let { win ->
                                val params = win.attributes
                                params.screenBrightness = newBrightness
                                win.attributes = params
                            }
                            overlayPillIsBrightness = true
                            overlayPillText = "Kecerahan ${(newBrightness * 100).toInt()}%"
                            overlayPillToken++
                        } else {
                            val newVol = (startVolume + (deltaFraction * maxVolume).toInt()).coerceIn(0, maxVolume)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                            val pct = ((newVol.toFloat() / maxVolume) * 100).toInt()
                            overlayPillIsBrightness = false
                            overlayPillText = "Volume $pct%"
                            overlayPillToken++
                        }
                    },
                )
            },
    ) {
        // Native Media3 PlayerView surface
        var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                playerViewRef?.player = null
                playerViewRef = null
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    resizeMode = if (uiState.zoomToFill) {
                        AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    } else {
                        AspectRatioFrameLayout.RESIZE_MODE_FIT
                    }
                    player = boundPlayer
                    playerViewRef = this
                }
            },
            update = { playerView ->
                playerViewRef = playerView
                if (playerView.player !== boundPlayer) {
                    playerView.player = boundPlayer
                }
                playerView.resizeMode = if (uiState.zoomToFill) {
                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                } else {
                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
        )

        // Audio-only mode visual scrim so users clearly know video track is detached
        if (uiState.isAudioMode) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.86f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = "Mode Audio",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp),
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Mode Audio Aktif",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                    )
                }
            }
        }

        // Buffering spinner
        if (uiState.isBuffering && !uiState.isLocked && uiState.playbackError == null) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(42.dp)
                    .align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }

        // Native playback error overlay with Coba Lagi + Pemutar YouTube
        if (uiState.playbackError != null && !uiState.isPlaying) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.82f))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = uiState.playbackError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { onRetry() },
                        ) {
                            Text(
                                text = "Coba Lagi",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                        if (uiState.activeVideo != null) {
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = Color.White.copy(alpha = 0.18f),
                                modifier = Modifier.clickable {
                                    uiState.activeVideo?.let { controller.triggerWebFallback(it, null) }
                                },
                            ) {
                                Text(
                                    text = "Pemutar YouTube",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Double-tap +-10s animated ripple overlays
        AnimatedVisibility(
            visible = seekRippleSide == -1,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 1.1f),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 28.dp),
        ) {
            SeekRipplePill(isForward = false)
        }
        AnimatedVisibility(
            visible = seekRippleSide == 1,
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 1.1f),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 28.dp),
        ) {
            SeekRipplePill(isForward = true)
        }

        // Long-press 2.0x boost pill
        AnimatedVisibility(
            visible = isTempBoostActive,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.78f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FastForward,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "2.0x",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                    )
                }
            }
        }

        // Brightness / Volume gesture pill
        AnimatedVisibility(
            visible = overlayPillText != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 14.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color.Black.copy(alpha = 0.78f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (overlayPillIsBrightness) {
                            Icons.Rounded.BrightnessHigh
                        } else {
                            Icons.Rounded.VolumeUp
                        },
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = overlayPillText.orEmpty(),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                    )
                }
            }
        }

        // Floating SponsorBlock skip toast with 1-tap Batalkan (Undo)
        AnimatedVisibility(
            visible = uiState.lastSkippedSegment != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = if (hudVisible && !uiState.isLocked) 68.dp else 18.dp),
        ) {
            val skipped = uiState.lastSkippedSegment
            if (skipped != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = VeloTheme.extendedColors.sponsor.copy(alpha = 0.94f),
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Sponsor dilewati (${skipped.category.ifBlank { "segmen" }})",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        TextButton(
                            onClick = { controller.undoLastSkip() },
                        ) {
                            Text(
                                text = "Batalkan",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }

        // Touch-Lock Shield (only unlock pill remains interactive)
        if (uiState.isLocked) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { hudVisible = !hudVisible })
                    },
            ) {
                AnimatedVisibility(
                    visible = hudVisible,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 20.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier.clickable { controller.toggleLock() },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "Buka kunci layar",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Layar Terkunci",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
            return@Box
        }

        // FULL CUSTOM MATERIAL 3 HUD (lives inside the fullscreen container!)
        AnimatedVisibility(
            visible = hudVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Black.copy(alpha = 0.65f),
                                Color.Black.copy(alpha = 0.12f),
                                Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                    ),
            ) {
                // Top Bar: Title + Audio mode + Speed + Quality + PiP + Lock
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (uiState.isFullscreen) {
                        IconButton(onClick = { controller.exitFullscreen() }) {
                            Icon(
                                imageVector = Icons.Rounded.FullscreenExit,
                                contentDescription = "Keluar layar penuh",
                                tint = Color.White,
                            )
                        }
                    } else if (onMinimize != null) {
                        IconButton(onClick = onMinimize) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Perkecil",
                                tint = Color.White,
                            )
                        }
                    }

                    Text(
                        text = uiState.activeVideo?.title.orEmpty(),
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                    )

                    IconButton(onClick = { controller.toggleAudioMode() }) {
                        Icon(
                            imageVector = if (uiState.isAudioMode) Icons.Rounded.Videocam else Icons.Rounded.Headphones,
                            contentDescription = if (uiState.isAudioMode) "Mode Video" else "Mode Audio",
                            tint = if (uiState.isAudioMode) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }

                    IconButton(onClick = { controller.toggleLoop() }) {
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = "Ulangi",
                            tint = if (uiState.isLooping) MaterialTheme.colorScheme.primary else Color.White,
                        )
                    }

                    Box {
                        IconButton(onClick = { speedMenuOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = "Kecepatan",
                                tint = if (uiState.playbackSpeed != 1.0f) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    Color.White
                                },
                            )
                        }
                        DropdownMenu(
                            expanded = speedMenuOpen,
                            onDismissRequest = { speedMenuOpen = false },
                        ) {
                            SPEED_OPTIONS.forEach { spd ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = "${spd}x",
                                            fontWeight = if (spd == uiState.playbackSpeed) {
                                                FontWeight.Bold
                                            } else {
                                                FontWeight.Normal
                                            },
                                        )
                                    },
                                    onClick = {
                                        controller.setSpeed(spd)
                                        speedMenuOpen = false
                                    },
                                )
                            }
                        }
                    }

                    if (uiState.qualities.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { qualityMenuOpen = true }) {
                                Icon(
                                    imageVector = Icons.Rounded.Settings,
                                    contentDescription = "Kualitas",
                                    tint = Color.White,
                                )
                            }
                            DropdownMenu(
                                expanded = qualityMenuOpen,
                                onDismissRequest = { qualityMenuOpen = false },
                            ) {
                                uiState.qualities.forEach { option ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = option.label,
                                                fontWeight = if (option.label == uiState.selectedQualityLabel) {
                                                    FontWeight.Bold
                                                } else {
                                                    FontWeight.Normal
                                                },
                                            )
                                        },
                                        onClick = {
                                            controller.selectQuality(option)
                                            qualityMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }

                    if (onRequestPip != null) {
                        IconButton(onClick = onRequestPip) {
                            Icon(
                                imageVector = Icons.Rounded.PictureInPictureAlt,
                                contentDescription = "PiP",
                                tint = Color.White,
                            )
                        }
                    }

                    IconButton(onClick = { controller.toggleLock() }) {
                        Icon(
                            imageVector = Icons.Rounded.LockOpen,
                            contentDescription = "Kunci layar",
                            tint = Color.White,
                        )
                    }
                }

                // Center Transport Controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    IconButton(
                        onClick = {
                            controller.seekBy(-10_000L)
                            seekRippleSide = -1
                            seekRippleToken++
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastRewind,
                            contentDescription = "Mundur 10 detik",
                            tint = Color.White,
                        )
                    }

                    IconButton(
                        onClick = { controller.togglePlayPause() },
                        modifier = Modifier
                            .size(60.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f)),
                    ) {
                        Icon(
                            imageVector = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (uiState.isPlaying) "Jeda" else "Putar",
                            tint = Color.White,
                            modifier = Modifier.size(34.dp),
                        )
                    }

                    IconButton(
                        onClick = {
                            controller.seekBy(10_000L)
                            seekRippleSide = 1
                            seekRippleToken++
                        },
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.42f)),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FastForward,
                            contentDescription = "Maju 10 detik",
                            tint = Color.White,
                        )
                    }
                }

                // Bottom Bar: A-B Loop pills + Deferred-read Canvas SeekBar + Fullscreen
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    // Leaf composable reads positionMs only here!
                    VeloSeekBarLeaf(
                        controller = controller,
                        durationMs = uiState.durationMs,
                        sponsorSegments = uiState.sponsorSegments,
                        chapters = uiState.chapters,
                        abStartMs = uiState.abStartMs,
                        abEndMs = uiState.abEndMs,
                        isFullscreen = uiState.isFullscreen,
                        onToggleFullscreen = { controller.toggleFullscreen() },
                    )
                }
            }
        }
    }
}

/**
 * Isolated leaf composable that collects [PlayerController.positionMs] so 250ms ticks
 * ONLY recompose the timer + single-Canvas seekbar and NEVER the root UI tree.
 */
@UnstableApi
@Composable
private fun VeloSeekBarLeaf(
    controller: PlayerController,
    durationMs: Long,
    sponsorSegments: List<SponsorSegment>,
    chapters: List<VideoChapter>,
    abStartMs: Long?,
    abEndMs: Long?,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
) {
    val positionMs by controller.positionMs.collectAsState()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubMs by remember { mutableLongStateOf(0L) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }

    val displayMs = if (isScrubbing) scrubMs else positionMs
    val safeDuration = durationMs.coerceAtLeast(1L)
    val progress = (displayMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

    val sponsorColor = VeloTheme.extendedColors.sponsor
    val abLoopColor = VeloTheme.extendedColors.abLoop
    val activeTrackColor = VeloTheme.extendedColors.liveBadge
    val trackBgColor = VeloTheme.extendedColors.miniProgressTrack

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${formatTime((displayMs / 1000L).toInt())} / ${formatTime((durationMs / 1000L).toInt())}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AbLoopChip(
                    label = "A",
                    active = abStartMs != null,
                    activeColor = abLoopColor,
                    onClick = { controller.setAbPointA() },
                )
                AbLoopChip(
                    label = "B",
                    active = abEndMs != null,
                    activeColor = abLoopColor,
                    onClick = { controller.setAbPointB() },
                )
                if (abStartMs != null || abEndMs != null) {
                    AbLoopChip(
                        label = "✕",
                        active = false,
                        activeColor = abLoopColor,
                        onClick = { controller.clearAbLoop() },
                    )
                }

                IconButton(
                    onClick = onToggleFullscreen,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = if (isFullscreen) {
                            Icons.Rounded.FullscreenExit
                        } else {
                            Icons.Rounded.Fullscreen
                        },
                        contentDescription = if (isFullscreen) "Keluar layar penuh" else "Layar penuh",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }

        // Single-Canvas SponsorBlock + Chapter + A-B loop seekbar
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { barWidthPx = it.width.coerceAtLeast(1).toFloat() }
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        val fraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                        controller.seekTo((fraction * safeDuration).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isScrubbing = true
                            val fraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                            scrubMs = (fraction * safeDuration).toLong()
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val fraction = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            scrubMs = (fraction * safeDuration).toLong()
                        },
                        onDragEnd = {
                            controller.seekTo(scrubMs)
                            isScrubbing = false
                        },
                        onDragCancel = {
                            isScrubbing = false
                        },
                    )
                },
        ) {
            val trackHeight = 4.dp.toPx()
            val centerY = size.height / 2f
            val trackTop = centerY - trackHeight / 2f
            val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

            // 1. Base track
            drawRoundRect(
                color = trackBgColor.copy(alpha = 0.5f),
                topLeft = Offset(0f, trackTop),
                size = Size(size.width, trackHeight),
                cornerRadius = corner,
            )

            // 2. A-B loop shaded region
            if (abStartMs != null && abEndMs != null && abEndMs > abStartMs) {
                val xA = (abStartMs.toFloat() / safeDuration) * size.width
                val xB = (abEndMs.toFloat() / safeDuration) * size.width
                drawRoundRect(
                    color = abLoopColor.copy(alpha = 0.38f),
                    topLeft = Offset(xA, trackTop - 2.dp.toPx()),
                    size = Size((xB - xA).coerceAtLeast(2f), trackHeight + 4.dp.toPx()),
                    cornerRadius = corner,
                )
            }

            // 3. SponsorBlock segments
            for (segment in sponsorSegments) {
                val startX = ((segment.startSec * 1000.0) / safeDuration).toFloat().coerceIn(0f, 1f) * size.width
                val endX = ((segment.endSec * 1000.0) / safeDuration).toFloat().coerceIn(0f, 1f) * size.width
                if (endX > startX) {
                    drawRect(
                        color = sponsorColor,
                        topLeft = Offset(startX, trackTop),
                        size = Size((endX - startX).coerceAtLeast(2f), trackHeight),
                    )
                }
            }

            // 4. Active played progress bar
            drawRoundRect(
                color = activeTrackColor,
                topLeft = Offset(0f, trackTop),
                size = Size(progress * size.width, trackHeight),
                cornerRadius = corner,
            )

            // 5. Chapter notch ticks
            for (chapter in chapters) {
                if (chapter.timeSec <= 0) continue
                val chapX = ((chapter.timeSec * 1000.0) / safeDuration).toFloat().coerceIn(0f, 1f) * size.width
                drawRect(
                    color = Color.Black.copy(alpha = 0.85f),
                    topLeft = Offset(chapX - 1.dp.toPx(), trackTop - 1.dp.toPx()),
                    size = Size(2.dp.toPx(), trackHeight + 2.dp.toPx()),
                )
            }

            // 6. A-B loop marker ticks
            if (abStartMs != null) {
                val xA = (abStartMs.toFloat() / safeDuration).coerceIn(0f, 1f) * size.width
                drawRect(
                    color = abLoopColor,
                    topLeft = Offset(xA - 1.5.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(3.dp.toPx(), 14.dp.toPx()),
                )
            }
            if (abEndMs != null) {
                val xB = (abEndMs.toFloat() / safeDuration).coerceIn(0f, 1f) * size.width
                drawRect(
                    color = abLoopColor,
                    topLeft = Offset(xB - 1.5.dp.toPx(), centerY - 7.dp.toPx()),
                    size = Size(3.dp.toPx(), 14.dp.toPx()),
                )
            }

            // 7. Scrubber thumb
            val thumbRadius = if (isScrubbing) 8.dp.toPx() else 6.dp.toPx()
            drawCircle(
                color = activeTrackColor,
                radius = thumbRadius,
                center = Offset(progress * size.width, centerY),
            )
        }
    }
}

@Composable
private fun AbLoopChip(
    label: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (active) activeColor else Color.White.copy(alpha = 0.16f),
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun SeekRipplePill(isForward: Boolean) {
    Surface(
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.62f),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = if (isForward) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = if (isForward) "+10d" else "-10d",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Custom [WebView] that forces Chromium to keep treating the view as visible so `<video>`/`<audio>`
 * playback does not freeze when the user presses Home or turns off the screen.
 */
private class BackgroundWebView(context: Context) : WebView(context) {
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(View.VISIBLE)
    }
}

@UnstableApi
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YouTubeWebFallbackPlayer(
    videoId: String,
    controller: PlayerController,
    modifier: Modifier = Modifier,
    isFullscreen: Boolean = false,
    onFullscreenChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val currentIsFullscreen by rememberUpdatedState(isFullscreen)
    val currentOnFullscreenChange by rememberUpdatedState(onFullscreenChange)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val safeId = remember(videoId) { videoId.replace(Regex("[^a-zA-Z0-9_-]"), "") }
    val baseUrl = "https://www.youtube.com"
    val html = remember(safeId) {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
          <style>
            * { margin: 0; padding: 0; box-sizing: border-box; }
            html, body { width: 100%; height: 100%; background: #000; overflow: hidden; }
            #player { width: 100%; height: 100%; border: 0; }
          </style>
          <script>
            (function() {
              try {
                Object.defineProperty(document, 'hidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'webkitHidden', { get: function() { return false; }, configurable: true });
                Object.defineProperty(document, 'visibilityState', { get: function() { return 'visible'; }, configurable: true });
                Object.defineProperty(document, 'webkitVisibilityState', { get: function() { return 'visible'; }, configurable: true });
              } catch (e) {}
              var blockEvents = ['visibilitychange', 'webkitvisibilitychange', 'pagehide', 'blur'];
              var stop = function(ev) {
                ev.stopImmediatePropagation();
                ev.stopPropagation();
              };
              blockEvents.forEach(function(name) {
                window.addEventListener(name, stop, true);
                document.addEventListener(name, stop, true);
              });
            })();
          </script>
        </head>
        <body>
          <div id="player"></div>
          <script src="https://www.youtube.com/iframe_api"></script>
          <script>
            var veloPlayer = null;
            var veloPollTimer = null;

            function sendState(isPlaying) {
              try {
                if (!veloPlayer || typeof veloPlayer.getCurrentTime !== 'function') return;
                var cur = Number(veloPlayer.getCurrentTime()) || 0;
                var dur = Number(veloPlayer.getDuration()) || 0;
                if (window.VeloWebBridge) {
                  window.VeloWebBridge.onState(!!isPlaying, cur, dur);
                }
              } catch (e) {}
            }

            function startPolling() {
              stopPolling();
              veloPollTimer = setInterval(function() {
                sendState(true);
              }, 500);
            }

            function stopPolling() {
              if (veloPollTimer !== null) {
                clearInterval(veloPollTimer);
                veloPollTimer = null;
              }
            }

            window.onYouTubeIframeAPIReady = function() {
              veloPlayer = new YT.Player('player', {
                videoId: '$safeId',
                width: '100%',
                height: '100%',
                playerVars: {
                  autoplay: 1,
                  playsinline: 1,
                  fs: 1,
                  rel: 0,
                  modestbranding: 1,
                  enablejsapi: 1,
                  origin: 'https://www.youtube.com'
                },
                events: {
                  onReady: function(ev) {
                    try {
                      ev.target.playVideo();
                    } catch (e) {}
                    if (window.VeloWebBridge) {
                      window.VeloWebBridge.onReady();
                    }
                    sendState(true);
                  },
                  onStateChange: function(ev) {
                    if (ev.data === YT.PlayerState.PLAYING) {
                      sendState(true);
                      startPolling();
                    } else if (ev.data === YT.PlayerState.PAUSED || ev.data === YT.PlayerState.BUFFERING) {
                      stopPolling();
                      sendState(false);
                    } else if (ev.data === YT.PlayerState.ENDED) {
                      stopPolling();
                      sendState(false);
                      if (window.VeloWebBridge) {
                        window.VeloWebBridge.onEnded();
                      }
                    }
                  },
                  onError: function(ev) {
                    stopPolling();
                    if (window.VeloWebBridge) {
                      window.VeloWebBridge.onError(Number(ev.data) || -1);
                    }
                  }
                }
              });
            };

            window.__veloCmd = function(cmd, arg) {
              try {
                if (!veloPlayer) return;
                if (cmd === 'togglePlay') {
                  var st = veloPlayer.getPlayerState();
                  if (st === YT.PlayerState.PLAYING) {
                    veloPlayer.pauseVideo();
                  } else {
                    veloPlayer.playVideo();
                  }
                } else if (cmd === 'play') {
                  veloPlayer.playVideo();
                } else if (cmd === 'pause') {
                  veloPlayer.pauseVideo();
                } else if (cmd === 'seekTo') {
                  veloPlayer.seekTo(Number(arg) || 0, true);
                  sendState(veloPlayer.getPlayerState() === YT.PlayerState.PLAYING);
                } else if (cmd === 'setRate') {
                  veloPlayer.setPlaybackRate(Number(arg) || 1.0);
                }
              } catch (e) {}
            };
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    var webViewRef by remember { mutableStateOf<BackgroundWebView?>(null) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var isLoading by remember(safeId) { mutableStateOf(true) }
    var webError by remember(safeId) { mutableStateOf<String?>(null) }

    fun exitCustomView() {
        val viewToRemove = customView
        val callbackToNotify = customViewCallback
        if (viewToRemove == null && callbackToNotify == null) return
        customView = null
        customViewCallback = null
        val window = activity?.window
        val decorView = window?.decorView as? FrameLayout
        if (viewToRemove != null && decorView != null) {
            decorView.removeView(viewToRemove)
        }
        callbackToNotify?.onCustomViewHidden()
        if (activity != null && window != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            val insetsController = WindowCompat.getInsetsController(window, window.decorView)
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        }
        if (currentIsFullscreen) {
            currentOnFullscreenChange(false)
        }
    }

    BackHandler(enabled = customView != null) {
        exitCustomView()
    }

    // Wire Kotlin PlayerController commands into the WebView JS IFrame player on the main thread
    DisposableEffect(webViewRef) {
        val wv = webViewRef
        val handler: (String, Double) -> Unit = { cmd, arg ->
            val safeCmd = cmd.replace(Regex("[^a-zA-Z]"), "")
            val safeArg = if (arg.isFinite()) arg else 0.0
            wv?.post {
                wv.evaluateJavascript("window.__veloCmd && window.__veloCmd('$safeCmd', $safeArg);", null)
            }
        }
        if (wv != null) {
            controller.webCommandHandler = handler
        }
        onDispose {
            if (controller.webCommandHandler === handler) {
                controller.webCommandHandler = null
            }
        }
    }

    DisposableEffect(safeId) {
        onDispose {
            exitCustomView()
            webViewRef?.apply {
                removeJavascriptInterface("VeloWebBridge")
                stopLoading()
                loadUrl("about:blank")
                destroy()
            }
            webViewRef = null
        }
    }

    Box(modifier = modifier.background(Color.Black)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                BackgroundWebView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundColor(android.graphics.Color.BLACK)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onState(isPlaying: Boolean, currentSec: Double, durationSec: Double) {
                                mainHandler.post {
                                    controller.onWebPlayerStateChanged(
                                        isPlaying = isPlaying,
                                        currentTimeMs = (currentSec * 1000.0).toLong(),
                                        durationMs = (durationSec * 1000.0).toLong(),
                                    )
                                }
                            }

                            @JavascriptInterface
                            fun onEnded() {
                                mainHandler.post {
                                    controller.onWebVideoEnded()
                                }
                            }

                            @JavascriptInterface
                            fun onReady() {
                                mainHandler.post {
                                    isLoading = false
                                    webError = null
                                }
                            }

                            @JavascriptInterface
                            fun onError(code: Int) {
                                mainHandler.post {
                                    isLoading = false
                                    webError = "Pemutar YouTube mengembalikan error kode $code."
                                }
                            }
                        },
                        "VeloWebBridge",
                    )
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            if (customView != null) {
                                exitCustomView()
                            }
                            val window = activity?.window
                            val decorView = window?.decorView as? FrameLayout
                            if (decorView != null) {
                                view.setBackgroundColor(android.graphics.Color.BLACK)
                                decorView.addView(
                                    view,
                                    FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    ),
                                )
                                customView = view
                                customViewCallback = callback
                                activity.requestedOrientation =
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                val insetsController =
                                    WindowCompat.getInsetsController(window, window.decorView)
                                insetsController.systemBarsBehavior =
                                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                                insetsController.hide(WindowInsetsCompat.Type.systemBars())
                                if (!currentIsFullscreen) {
                                    currentOnFullscreenChange(true)
                                }
                            } else {
                                callback?.onCustomViewHidden()
                            }
                        }

                        override fun onHideCustomView() {
                            exitCustomView()
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun onPageStarted(
                            view: WebView?,
                            url: String?,
                            favicon: android.graphics.Bitmap?,
                        ) {
                            isLoading = true
                            webError = null
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            isLoading = false
                        }

                        override fun onReceivedError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            error: WebResourceError?,
                        ) {
                            if (request?.isForMainFrame == true) {
                                isLoading = false
                                webError = "Gagal memuat pemutar YouTube (${error?.errorCode ?: -1})."
                            }
                        }

                        override fun onReceivedHttpError(
                            view: WebView?,
                            request: WebResourceRequest?,
                            errorResponse: WebResourceResponse?,
                        ) {
                            val code = errorResponse?.statusCode ?: 0
                            if (request?.isForMainFrame == true && code >= 400) {
                                isLoading = false
                                webError = "Pemutar YouTube mengembalikan error HTTP $code."
                            }
                        }
                    }
                    loadDataWithBaseURL(
                        baseUrl,
                        html,
                        "text/html",
                        "utf-8",
                        null,
                    )
                    tag = safeId
                    webViewRef = this
                }
            },
            update = { wv ->
                if (wv.tag != safeId) {
                    wv.tag = safeId
                    isLoading = true
                    webError = null
                    wv.loadDataWithBaseURL(
                        baseUrl,
                        html,
                        "text/html",
                        "utf-8",
                        null,
                    )
                }
            },
        )

        if (isLoading && webError == null) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(40.dp)
                    .align(Alignment.Center),
                color = MaterialTheme.colorScheme.primary,
                strokeWidth = 3.dp,
            )
        }

        if (webError != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.88f))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = webError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                    )
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            webError = null
                            isLoading = true
                            webViewRef?.loadDataWithBaseURL(
                                baseUrl,
                                html,
                                "text/html",
                                "utf-8",
                                null,
                            )
                        },
                    ) {
                        Text(
                            text = "Coba Lagi",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
