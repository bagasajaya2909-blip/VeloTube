package app.velotube.player

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.OptIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.media3.common.util.UnstableApi
import app.velotube.player.core.designsystem.VeloTubeTheme
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.network.YouTubeUrlParser
import app.velotube.player.feature.player.PipHelper
import kotlinx.coroutines.flow.MutableStateFlow

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as VeloTubeApp).container

    private val viewModel: VeloViewModel by viewModels {
        VeloViewModel.Factory(appContainer)
    }

    private val pendingDeepLink = MutableStateFlow<String?>(null)
    private val isInPipModeFlow = MutableStateFlow(false)

    private var pipReceiver: BroadcastReceiver? = null
    private var lastBackPressMs: Long = 0L

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.onGoogleSignInResult(result.data, isFallback = false)
    }

    private val basicGoogleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.onGoogleSignInResult(result.data, isFallback = true)
    }

    private val youtubeConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.syncYouTubeAccount()
        } else {
            viewModel.emitMessage("Izin akses YouTube dibatalkan")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        extractDeepLinkFromIntent(intent)
        registerBackHandler()
        registerPipReceiver()

        setContent {
            val prefs by viewModel.preferencesState.collectAsState()
            val isInPipMode by isInPipModeFlow.collectAsState()
            val deepLink by pendingDeepLink.collectAsState()

            LaunchedEffect(deepLink) {
                val url = deepLink ?: return@LaunchedEffect
                viewModel.handleDeepLink(url)
                pendingDeepLink.value = null
            }

            LaunchedEffect(viewModel) {
                viewModel.consentIntentEvents.collect { intent ->
                    youtubeConsentLauncher.launch(intent)
                }
            }

            LaunchedEffect(viewModel) {
                viewModel.basicSignInFallbackEvents.collect {
                    basicGoogleSignInLauncher.launch(appContainer.authManager.buildBasicSignInIntent())
                }
            }

            VeloTubeTheme(
                themeMode = prefs.themeMode,
                accentKey = prefs.accentKey,
                useDynamicColor = prefs.useDynamicColor,
            ) {
                VeloNavHost(
                    viewModel = viewModel,
                    isInPipMode = isInPipMode,
                    onRequestPip = { enterPipIfPossible() },
                    onShareVideo = { video -> shareVideo(video) },
                    onRequestGoogleSignIn = {
                        googleSignInLauncher.launch(appContainer.authManager.buildSignInIntent())
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractDeepLinkFromIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val playback = appContainer.playerController.uiState.value
        if (playback.activeVideo != null && playback.isPlaying && !playback.isAudioMode) {
            enterPipIfPossible()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration,
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeFlow.value = isInPictureInPictureMode
    }

    override fun onDestroy() {
        pipReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        pipReceiver = null
        super.onDestroy()
    }

    private fun extractDeepLinkFromIntent(intent: Intent?) {
        if (intent == null) return
        val candidate = when (intent.action) {
            Intent.ACTION_VIEW -> intent.dataString
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            else -> null
        } ?: return

        val trimmed = candidate.trim()
        if (YouTubeUrlParser.extractVideoId(trimmed) != null) {
            pendingDeepLink.value = trimmed
        }
    }

    private fun registerBackHandler() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val playback = appContainer.playerController.uiState.value
                    when {
                        // 1. Exit fullscreen first
                        playback.isFullscreen -> {
                            appContainer.playerController.exitFullscreen()
                        }
                        // 2. Collapse expanded watch sheet to mini-player
                        viewModel.watchState.value != null && !viewModel.isWatchMini.value -> {
                            viewModel.collapseWatchToMini()
                        }
                        // 3. Return to Home tab
                        viewModel.selectedTab.value != VeloTab.HOME -> {
                            viewModel.selectTab(VeloTab.HOME)
                        }
                        // 4. Double-back to exit
                        else -> {
                            val now = System.currentTimeMillis()
                            if (now - lastBackPressMs <= 2000L) {
                                finish()
                            } else {
                                lastBackPressMs = now
                                viewModel.emitMessage("Tekan kembali sekali lagi untuk keluar")
                            }
                        }
                    }
                }
            },
        )
    }

    private fun registerPipReceiver() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val receiver = PipHelper.createActionReceiver(
            onRewind = { appContainer.playerController.seekBy(-10_000L) },
            onPlayPause = {
                appContainer.playerController.togglePlayPause()
                val playing = appContainer.playerController.uiState.value.isPlaying
                PipHelper.updatePipParams(activity = this, isPlaying = playing)
            },
            onNext = { viewModel.playNextRelated() },
        )
        PipHelper.registerActionReceiver(this, receiver)
        pipReceiver = receiver
    }

    private fun enterPipIfPossible() {
        val playback = appContainer.playerController.uiState.value
        if (playback.activeVideo == null) return
        PipHelper.enterPip(
            activity = this,
            isPlaying = playback.isPlaying,
        )
    }

    private fun shareVideo(video: VideoItem) {
        val shareUrl = "https://youtu.be/${video.videoId}"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, video.title)
            putExtra(Intent.EXTRA_TEXT, "${video.title}\n$shareUrl")
        }
        startActivity(Intent.createChooser(sendIntent, "Bagikan video"))
    }
}
