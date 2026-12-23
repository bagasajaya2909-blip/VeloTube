package app.velotube.player.feature.player

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/**
 * Helper for building and managing Android Picture-in-Picture (PiP) parameters and remote controls.
 */
object PipHelper {
    const val ACTION_PIP_REWIND = "app.velotube.player.ACTION_PIP_REWIND"
    const val ACTION_PIP_PLAY_PAUSE = "app.velotube.player.ACTION_PIP_PLAY_PAUSE"
    const val ACTION_PIP_NEXT = "app.velotube.player.ACTION_PIP_NEXT"

    private const val MIN_ASPECT_RATIO = 0.418f
    private const val MAX_ASPECT_RATIO = 2.39f
    private const val DEFAULT_ASPECT_RATIO = 16f / 9f

    private const val REQ_REWIND = 4101
    private const val REQ_PLAY_PAUSE = 4102
    private const val REQ_NEXT = 4103

    /** Clamps any aspect ratio to the Android PiP-safe range `[0.418, 2.39]`. */
    fun clampedAspectRatio(rawRatio: Float = DEFAULT_ASPECT_RATIO): Rational {
        val safe = if (rawRatio.isFinite() && rawRatio > 0f) {
            rawRatio.coerceIn(MIN_ASPECT_RATIO, MAX_ASPECT_RATIO)
        } else {
            DEFAULT_ASPECT_RATIO
        }
        val denominator = 1000
        val numerator = (safe * denominator).toInt().coerceIn(418, 2390)
        return Rational(numerator, denominator)
    }

    /** Builds a [PictureInPictureParams] configured with auto-enter (API 31+) and 3 remote actions. */
    @RequiresApi(Build.VERSION_CODES.O)
    fun buildParams(
        context: Context,
        isPlaying: Boolean,
        aspectRatio: Float = DEFAULT_ASPECT_RATIO,
        sourceRectHint: Rect? = null,
    ): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(clampedAspectRatio(aspectRatio))
            .setActions(buildRemoteActions(context, isPlaying))

        if (sourceRectHint != null && !sourceRectHint.isEmpty) {
            builder.setSourceRectHint(sourceRectHint)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(true)
            builder.setSeamlessResizeEnabled(true)
        }

        return builder.build()
    }

    /** Updates the activity's active PiP params without forcing entry. */
    fun updatePipParams(
        activity: Activity,
        isPlaying: Boolean,
        aspectRatio: Float = DEFAULT_ASPECT_RATIO,
        sourceRectHint: Rect? = null,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                activity.setPictureInPictureParams(
                    buildParams(activity, isPlaying, aspectRatio, sourceRectHint),
                )
            }
        }
    }

    /** Enters Picture-in-Picture mode immediately if supported. */
    fun enterPip(
        activity: Activity,
        isPlaying: Boolean,
        aspectRatio: Float = DEFAULT_ASPECT_RATIO,
        sourceRectHint: Rect? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        return runCatching {
            activity.enterPictureInPictureMode(
                buildParams(activity, isPlaying, aspectRatio, sourceRectHint),
            )
        }.getOrDefault(false)
    }

    /** IntentFilter matching all 3 PiP remote action broadcasts. */
    fun actionIntentFilter(): IntentFilter = IntentFilter().apply {
        addAction(ACTION_PIP_REWIND)
        addAction(ACTION_PIP_PLAY_PAUSE)
        addAction(ACTION_PIP_NEXT)
    }

    /** Creates a [BroadcastReceiver] wired to the 3 PiP remote action callbacks. */
    fun createActionReceiver(
        onRewind: () -> Unit,
        onPlayPause: () -> Unit,
        onNext: () -> Unit,
    ): BroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_REWIND -> onRewind()
                ACTION_PIP_PLAY_PAUSE -> onPlayPause()
                ACTION_PIP_NEXT -> onNext()
            }
        }
    }

    /** Safely registers the PiP action receiver with `RECEIVER_NOT_EXPORTED` on Android 13+. */
    fun registerActionReceiver(context: Context, receiver: BroadcastReceiver) {
        ContextCompat.registerReceiver(
            context,
            receiver,
            actionIntentFilter(),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun buildRemoteActions(context: Context, isPlaying: Boolean): List<RemoteAction> {
        val rewindAction = createRemoteAction(
            context = context,
            action = ACTION_PIP_REWIND,
            requestCode = REQ_REWIND,
            iconRes = android.R.drawable.ic_media_rew,
            title = "Mundur 10 detik",
        )
        val playPauseAction = createRemoteAction(
            context = context,
            action = ACTION_PIP_PLAY_PAUSE,
            requestCode = REQ_PLAY_PAUSE,
            iconRes = if (isPlaying) {
                android.R.drawable.ic_media_pause
            } else {
                android.R.drawable.ic_media_play
            },
            title = if (isPlaying) "Jeda" else "Putar",
        )
        val nextAction = createRemoteAction(
            context = context,
            action = ACTION_PIP_NEXT,
            requestCode = REQ_NEXT,
            iconRes = android.R.drawable.ic_media_next,
            title = "Berikutnya",
        )
        return listOf(rewindAction, playPauseAction, nextAction)
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun createRemoteAction(
        context: Context,
        action: String,
        requestCode: Int,
        iconRes: Int,
        title: String,
    ): RemoteAction {
        val intent = Intent(action).setPackage(context.packageName)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return RemoteAction(
            Icon.createWithResource(context, iconRes),
            title,
            title,
            pendingIntent,
        )
    }
}
