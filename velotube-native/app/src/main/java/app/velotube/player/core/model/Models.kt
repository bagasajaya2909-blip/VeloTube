package app.velotube.player.core.model

import kotlinx.serialization.Serializable
import java.util.Locale

enum class AccentKey {
    CRIMSON,
    AMBER,
    SKY,
    EMERALD,
    VIOLET
}

enum class ThemeMode {
    DARK,
    LIGHT,
    SYSTEM
}

enum class UserVideoRating {
    NONE,
    LIKE,
    DISLIKE
}

enum class HomeCategory(val id: String, val label: String) {
    ALL("all", "Semua"),
    TRENDING("trending", "Trending"),
    MUSIC("music", "Musik"),
    GAMING("gaming", "Gaming"),
    LIVE("live", "Live"),
    PODCAST("podcast", "Podcast"),
    TECH("tech", "Teknologi"),
    NEWS("news", "Berita")
}

@Serializable
data class VideoItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val channelId: String = "",
    val channelUrl: String = "",
    val channelAvatar: String = "",
    val thumbnail: String,
    val durationSec: Int = 0,
    val durationLabel: String = "",
    val views: Long = 0L,
    val viewsLabel: String = "",
    val publishedLabel: String = "",
    val publishedAtMs: Long = 0L,
    val description: String = "",
    val isShort: Boolean = false,
    val isLive: Boolean = false,
    val watchedSec: Int = 0
)

@Serializable
data class SponsorSegment(
    val uuid: String,
    val category: String,
    val startSec: Double,
    val endSec: Double
)

@Serializable
data class VideoChapter(
    val title: String,
    val timeSec: Int
) {
    val label: String get() = title
    val timestamp: String get() = formatTime(timeSec)
}

@Serializable
data class DislikeStats(
    val available: Boolean = false,
    val likes: Long = 0L,
    val dislikes: Long = 0L,
    val rating: Double = 0.0,
    val viewCount: Long = 0L
)

@Serializable
data class YouTubeComment(
    val id: String,
    val author: String,
    val authorAvatar: String = "",
    val text: String,
    val likesLabel: String = "",
    val publishedLabel: String = "",
    val verified: Boolean = false,
    val likes: Long = 0L,
    val replies: List<YouTubeComment> = emptyList()
) {
    val avatar: String get() = authorAvatar
    val published: String get() = publishedLabel
}

@Serializable
data class StreamCandidate(
    val url: String,
    val userAgent: String,
    val audioUrl: String? = null,
    val isHls: Boolean = false,
    val isDash: Boolean = false,
    val label: String = "",
)

@Serializable
data class VideoQualityOption(
    val label: String,
    val url: String,
    val mimeType: String = "video/mp4",
    val width: Int = 0,
    val height: Int = 0,
    val isVideoOnly: Boolean = false,
    val userAgent: String? = null
)

@Serializable
data class VideoDetail(
    val video: VideoItem,
    val streamUrl: String? = null,
    val audioUrl: String? = null,
    val hlsUrl: String? = null,
    val streamUserAgent: String? = null,
    val fallbackStreamUrls: List<String> = emptyList(),
    val qualities: List<VideoQualityOption> = emptyList(),
    val chapters: List<VideoChapter> = emptyList(),
    val related: List<VideoItem> = emptyList(),
    val channelAvatar: String? = null,
    val subscriberCount: String? = null,
    val streamCandidates: List<StreamCandidate> = emptyList()
) {
    val description: String get() = video.description
}

@Serializable
data class FeedPage(
    val items: List<VideoItem> = emptyList(),
    val nextToken: String? = null
)

@Serializable
data class ChannelSubscription(
    val channelId: String,
    val name: String,
    val url: String = "",
    val thumbnail: String = "",
    val bellPref: String = "all"
)

@Serializable
data class YouTubeProfile(
    val id: String,
    val name: String,
    val accent: AccentKey = AccentKey.CRIMSON,
    val homeTopic: String = "trending indonesia",
    val hideShorts: Boolean = false,
    val sponsorBlockEnabled: Boolean = true,
    val sponsorSkippedSec: Long = 0L
)

@Serializable
data class OfflineDownloadItem(
    val id: String,
    val videoId: String,
    val title: String,
    val channelName: String,
    val thumbnail: String,
    val format: String,
    val contentUri: String,
    val sizeBytes: Long = 0L,
    val savedAtMs: Long = 0L
)

@Serializable
data class GoogleAccountState(
    val email: String,
    val displayName: String,
    val photoUrl: String? = null
)

@Serializable
data class SyncedYouTubePlaylist(
    val id: String,
    val youtubeId: String,
    val name: String,
    val items: List<VideoItem> = emptyList()
)

@Serializable
data class AppReleaseInfo(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    val apkUrl: String? = null,
    val apkName: String = "VeloTube-release.apk",
    val apkSizeBytes: Long = 0L,
    val hasUpdate: Boolean = false
)

fun formatTime(sec: Int): String {
    val safeSec = sec.coerceAtLeast(0)
    val hours = safeSec / 3600
    val minutes = (safeSec % 3600) / 60
    val seconds = safeSec % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatCompactCount(num: Long): String {
    val safe = num.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000_000L -> {
            val v = safe / 1_000_000_000.0
            if (v >= 10.0) String.format(Locale.US, "%.0fM", v)
            else String.format(Locale.US, "%.1fM", v).replace(".0", "")
        }
        safe >= 1_000_000L -> {
            val v = safe / 1_000_000.0
            if (v >= 10.0) String.format(Locale.US, "%.0f jt", v)
            else String.format(Locale.US, "%.1f jt", v).replace(".0", "")
        }
        safe >= 1_000L -> {
            val v = safe / 1_000.0
            if (v >= 10.0) String.format(Locale.US, "%.0f rb", v)
            else String.format(Locale.US, "%.1f rb", v).replace(".0", "")
        }
        else -> safe.toString()
    }
}

fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < mb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < gb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        else -> String.format(Locale.US, "%.2f GB", bytes / gb)
    }
}
