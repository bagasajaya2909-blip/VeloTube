package app.velotube.player

import android.app.Application
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.velotube.player.core.auth.GoogleYouTubeAuthManager
import app.velotube.player.core.database.VeloDatabase
import app.velotube.player.core.datastore.VeloPreferences
import app.velotube.player.core.download.DownloadRepository
import app.velotube.player.core.network.ReturnYouTubeDislikeClient
import app.velotube.player.core.network.SponsorBlockClient
import app.velotube.player.core.network.YouTubeAccountApiClient
import app.velotube.player.core.network.YouTubeRepository
import app.velotube.player.core.update.AppUpdateChecker
import app.velotube.player.feature.player.PlayerController
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val database: VeloDatabase by lazy {
        VeloDatabase.getInstance(appContext)
    }

    val preferences: VeloPreferences by lazy {
        VeloPreferences(appContext)
    }

    val youTubeRepository: YouTubeRepository by lazy {
        YouTubeRepository(httpClient = httpClient)
    }

    val sponsorBlockClient: SponsorBlockClient by lazy {
        SponsorBlockClient(httpClient = httpClient)
    }

    val returnYouTubeDislikeClient: ReturnYouTubeDislikeClient by lazy {
        ReturnYouTubeDislikeClient(httpClient = httpClient)
    }

    val authManager: GoogleYouTubeAuthManager by lazy {
        GoogleYouTubeAuthManager(appContext)
    }

    val youTubeAccountApi: YouTubeAccountApiClient by lazy {
        YouTubeAccountApiClient(httpClient = httpClient)
    }

    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(
            context = appContext,
            offlineDownloadDao = database.offlineDownloadDao(),
        )
    }

    val appUpdateChecker: AppUpdateChecker by lazy {
        AppUpdateChecker(httpClient = httpClient)
    }

    val playerController: PlayerController by lazy {
        PlayerController(appContext)
    }
}

class VeloTubeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    @OptIn(UnstableApi::class)
    override fun onTerminate() {
        container.playerController.release()
        super.onTerminate()
    }
}
