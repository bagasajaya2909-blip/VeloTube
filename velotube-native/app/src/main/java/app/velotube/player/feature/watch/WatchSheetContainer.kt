package app.velotube.player.feature.watch

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.velotube.player.core.designsystem.VeloTheme
import app.velotube.player.core.model.DislikeStats
import app.velotube.player.core.model.VideoChapter
import app.velotube.player.core.model.VideoDetail
import app.velotube.player.core.model.VideoItem
import app.velotube.player.core.model.YouTubeComment
import app.velotube.player.core.model.formatCompactCount
import app.velotube.player.core.model.formatTime
import app.velotube.player.feature.feed.ChannelAvatar
import app.velotube.player.feature.feed.CommentRow
import app.velotube.player.feature.feed.CompactVideoCard
import kotlin.math.abs
import kotlin.math.roundToInt

data class WatchUiState(
    val video: VideoItem,
    val detail: VideoDetail? = null,
    val dislikeStats: DislikeStats? = null,
    val comments: List<YouTubeComment> = emptyList(),
    val relatedVideos: List<VideoItem> = emptyList(),
    val chapters: List<VideoChapter> = emptyList(),
    val isPlaying: Boolean = false,
    val currentPositionSec: Long = 0L,
    val durationSec: Long = 0L,
    val isSubscribed: Boolean = false,
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val isSavedWatchLater: Boolean = false,
    val isAudioMode: Boolean = false,
    val activeChapterIndex: Int = -1,
    val watchedProgressMap: Map<String, Float> = emptyMap(),
)

/**
 * Smooth Watch <-> Mini-Player container that keeps a single `playerSlot` mounted at all times so
 * the underlying VeloPlayerStage never detaches during collapse/expand transitions.
 */
@Composable
fun WatchSheetContainer(
    uiState: WatchUiState,
    isMini: Boolean,
    onCollapseToMini: () -> Unit,
    onExpandFromMini: () -> Unit,
    onDismissMini: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onShare: (VideoItem) -> Unit,
    onWatchLater: (VideoItem) -> Unit,
    onToggleAudioMode: () -> Unit,
    onEnterPip: () -> Unit,
    onSeekToChapter: (VideoChapter) -> Unit,
    onRelatedVideoClick: (VideoItem) -> Unit,
    onNotInterested: (VideoItem) -> Unit,
    onBlockChannel: (VideoItem) -> Unit,
    onChannelClick: (String) -> Unit = {},
    onDownloadOption: (url: String, formatLabel: String, ext: String, mimeType: String) -> Unit = { _, _, _, _ -> },
    onPostComment: (String) -> Unit = {},
    onReplyComment: (parentId: String, text: String) -> Unit = { _, _ -> },
    playerSlot: @Composable (isMini: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val collapseThresholdPx = with(density) { 110.dp.toPx() }
    val dismissThresholdPx = with(density) { 130.dp.toPx() }

    var verticalDragOffset by remember(isMini) { mutableFloatStateOf(0f) }
    var horizontalDragOffset by remember(isMini) { mutableFloatStateOf(0f) }

    val animatedVerticalOffset by animateFloatAsState(
        targetValue = if (isMini) 0f else verticalDragOffset,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "watchVerticalOffset",
    )
    val animatedHorizontalOffset by animateFloatAsState(
        targetValue = if (isMini) horizontalDragOffset else 0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "miniHorizontalOffset",
    )
    val miniHeight by animateDpAsState(
        targetValue = 68.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "miniHeight",
    )

    val progressFraction = if (uiState.durationSec > 0L) {
        (uiState.currentPositionSec.toFloat() / uiState.durationSec.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        color = if (isMini) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.background
        },
        tonalElevation = if (isMini) 6.dp else 0.dp,
        shadowElevation = if (isMini) 8.dp else 0.dp,
        modifier = modifier
            .then(
                if (isMini) {
                    Modifier
                        .fillMaxWidth()
                        .height(miniHeight)
                        .offset { IntOffset(animatedHorizontalOffset.roundToInt(), 0) }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures(
                                onDragEnd = {
                                    if (abs(horizontalDragOffset) > dismissThresholdPx) {
                                        onDismissMini()
                                    }
                                    horizontalDragOffset = 0f
                                },
                                onDragCancel = { horizontalDragOffset = 0f },
                                onHorizontalDrag = { _, dragAmount ->
                                    horizontalDragOffset += dragAmount
                                },
                            )
                        }
                        .clickable(onClick = onExpandFromMini)
                } else {
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .offset { IntOffset(0, animatedVerticalOffset.roundToInt().coerceAtLeast(0)) }
                },
            ),
    ) {
        if (isMini) {
            // Mini-player row with single mounted playerSlot + thin bottom progress bar
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(120.dp)
                            .height(miniHeight - 3.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    ) {
                        playerSlot(true)
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = uiState.video.title,
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = uiState.video.channelName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    IconButton(onClick = onTogglePlayPause) {
                        Icon(
                            imageVector = if (uiState.isPlaying) {
                                Icons.Rounded.Pause
                            } else {
                                Icons.Rounded.PlayArrow
                            },
                            contentDescription = if (uiState.isPlaying) "Jeda" else "Putar",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = onDismissMini) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Tutup pemutar mini",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Thin red progress bar at the bottom of Mini-Player
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(VeloTheme.extendedColors.miniProgressTrack),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progressFraction)
                            .height(3.dp)
                            .background(VeloTheme.extendedColors.liveBadge),
                    )
                }
            }
        } else {
            // Expanded Watch sheet with swipe-down gesture on the player stage to collapse
            Column(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragEnd = {
                                    if (verticalDragOffset > collapseThresholdPx) {
                                        onCollapseToMini()
                                    }
                                    verticalDragOffset = 0f
                                },
                                onDragCancel = { verticalDragOffset = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    val next = verticalDragOffset + dragAmount
                                    if (next >= 0f) {
                                        verticalDragOffset = next
                                    }
                                },
                            )
                        },
                ) {
                    playerSlot(false)

                    // Subtle top-left collapse affordance
                    IconButton(
                        onClick = onCollapseToMini,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .size(36.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "Perkecil ke pemutar mini",
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }

                WatchDetailsPanel(
                    uiState = uiState,
                    onToggleSubscribe = onToggleSubscribe,
                    onToggleLike = onToggleLike,
                    onToggleDislike = onToggleDislike,
                    onShare = { onShare(uiState.video) },
                    onWatchLater = { onWatchLater(uiState.video) },
                    onToggleAudioMode = onToggleAudioMode,
                    onEnterPip = onEnterPip,
                    onSeekToChapter = onSeekToChapter,
                    onRelatedVideoClick = onRelatedVideoClick,
                    onNotInterested = onNotInterested,
                    onBlockChannel = onBlockChannel,
                    onChannelClick = { onChannelClick(uiState.video.channelId) },
                    onDownloadOption = onDownloadOption,
                    onPostComment = onPostComment,
                    onReplyComment = onReplyComment,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                )
            }
        }
    }
}

/**
 * Scrollable details panel rendered beneath the expanded video player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchDetailsPanel(
    uiState: WatchUiState,
    onToggleSubscribe: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onShare: () -> Unit,
    onWatchLater: () -> Unit,
    onToggleAudioMode: () -> Unit,
    onEnterPip: () -> Unit,
    onSeekToChapter: (VideoChapter) -> Unit,
    onRelatedVideoClick: (VideoItem) -> Unit,
    onNotInterested: (VideoItem) -> Unit,
    onBlockChannel: (VideoItem) -> Unit,
    onChannelClick: () -> Unit,
    onDownloadOption: (url: String, formatLabel: String, ext: String, mimeType: String) -> Unit = { _, _, _, _ -> },
    onPostComment: (String) -> Unit = {},
    onReplyComment: (parentId: String, text: String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var descriptionExpanded by remember(uiState.video.videoId) { mutableStateOf(false) }
    var showCommentsSheet by remember(uiState.video.videoId) { mutableStateOf(false) }
    var showDownloadSheet by remember(uiState.video.videoId) { mutableStateOf(false) }
    var commentDraft by remember(uiState.video.videoId) { mutableStateOf("") }
    var replyingCommentId by remember(uiState.video.videoId) { mutableStateOf<String?>(null) }
    var replyDraft by remember(uiState.video.videoId) { mutableStateOf("") }

    val stats = uiState.dislikeStats
    val likeLabel = stats?.takeIf { it.likes > 0 }?.let { formatCompactCount(it.likes) } ?: "Suka"
    val dislikeLabel = stats?.takeIf { it.dislikes > 0 }?.let { formatCompactCount(it.dislikes) }
        ?: "Dislike"
    val fullDescription = uiState.detail?.description?.ifBlank { uiState.video.description }
        ?: uiState.video.description

    LazyColumn(
        modifier = modifier.background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 32.dp),
    ) {
        // Title, views/date, expandable description
        item(key = "watch_header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { descriptionExpanded = !descriptionExpanded }
                    .animateContentSize()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = uiState.video.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = buildWatchStatsLine(uiState.video, descriptionExpanded),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (descriptionExpanded && fullDescription.isNotBlank()) {
                    Text(
                        text = fullDescription,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }

        // Channel row + Subscribe button
        item(key = "channel_row") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onChannelClick),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChannelAvatar(
                        avatarUrl = uiState.video.channelAvatar,
                        channelName = uiState.video.channelName,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = uiState.video.channelName,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onToggleSubscribe,
                    shape = RoundedCornerShape(50),
                    colors = if (uiState.isSubscribed) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        )
                    },
                ) {
                    Text(if (uiState.isSubscribed) "Disubscribe" else "Subscribe")
                }
            }
        }

        // Horizontal action pills
        item(key = "action_pills") {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "pill_like_dislike") {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ActionPillSegment(
                                icon = Icons.Rounded.ThumbUp,
                                label = likeLabel,
                                isActive = uiState.isLiked,
                                onClick = onToggleLike,
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(20.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant),
                            )
                            ActionPillSegment(
                                icon = Icons.Rounded.ThumbDown,
                                label = dislikeLabel,
                                isActive = uiState.isDisliked,
                                onClick = onToggleDislike,
                            )
                        }
                    }
                }
                item(key = "pill_download") {
                    WatchActionPill(
                        icon = Icons.Rounded.Download,
                        label = "Unduh",
                        isActive = false,
                        onClick = { showDownloadSheet = true },
                    )
                }
                item(key = "pill_share") {
                    WatchActionPill(
                        icon = Icons.Rounded.Share,
                        label = "Bagikan",
                        isActive = false,
                        onClick = onShare,
                    )
                }
                item(key = "pill_watch_later") {
                    WatchActionPill(
                        icon = Icons.Rounded.WatchLater,
                        label = if (uiState.isSavedWatchLater) "Tersimpan" else "Tonton Nanti",
                        isActive = uiState.isSavedWatchLater,
                        onClick = onWatchLater,
                    )
                }
                item(key = "pill_audio") {
                    WatchActionPill(
                        icon = Icons.Rounded.Headphones,
                        label = "Audio Mode",
                        isActive = uiState.isAudioMode,
                        onClick = onToggleAudioMode,
                    )
                }
                item(key = "pill_pip") {
                    WatchActionPill(
                        icon = Icons.Rounded.PictureInPictureAlt,
                        label = "PiP",
                        isActive = false,
                        onClick = onEnterPip,
                    )
                }
            }
        }

        // Chapters horizontal strip
        if (uiState.chapters.isNotEmpty()) {
            item(key = "chapters_strip") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Bab Video",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = uiState.chapters,
                            key = { "${it.timeSec}_${it.label}" },
                        ) { chapter ->
                            val index = uiState.chapters.indexOf(chapter)
                            FilterChip(
                                selected = index == uiState.activeChapterIndex,
                                onClick = { onSeekToChapter(chapter) },
                                label = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = chapter.timestamp.ifBlank { formatTime(chapter.timeSec) },
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = chapter.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // Comments preview card
        item(key = "comments_preview") {
            val preview = uiState.comments.firstOrNull()
            Surface(
                onClick = { showCommentsSheet = true },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Komentar (${uiState.comments.size})",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (preview != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ChannelAvatar(
                                avatarUrl = preview.avatar,
                                channelName = preview.author,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = preview.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Text(
                            text = "Ketuk untuk menulis atau melihat komentar",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (uiState.relatedVideos.isNotEmpty()) {
            item(key = "related_header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Text(
                        text = "Video Terkait",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
            }

            items(
                items = uiState.relatedVideos,
                key = { "rel_${it.videoId}" },
                contentType = { "compact_video" },
            ) { related ->
                CompactVideoCard(
                    video = related,
                    watchedProgress = uiState.watchedProgressMap[related.videoId] ?: 0f,
                    onClick = onRelatedVideoClick,
                    onWatchLater = onWatchLater.let { cb -> { _ -> cb() } },
                    onShare = { onShare() },
                    onNotInterested = onNotInterested,
                    onBlockChannel = onBlockChannel,
                )
            }
        }
    }

    // Download Video / Audio Bottom Sheet
    if (showDownloadSheet) {
        val dlSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val detail = uiState.detail
        ModalBottomSheet(
            onDismissRequest = { showDownloadSheet = false },
            sheetState = dlSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Unduh Offline (Download/VeloTube)",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = uiState.video.title,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val audioUrl = detail?.audioUrl?.takeIf { it.startsWith("http") }
                if (audioUrl != null) {
                    DownloadOptionRow(
                        icon = Icons.Rounded.MusicNote,
                        title = "Audio M4A (Kualitas Terbaik)",
                        subtitle = "Hemat kuota • bisa diputar offline di Mode Audio",
                        onClick = {
                            onDownloadOption(audioUrl, "Audio M4A", "m4a", "audio/mp4")
                            showDownloadSheet = false
                        },
                    )
                }

                val videoQualities = detail?.qualities
                    ?.filter { it.url.startsWith("http") && !it.isVideoOnly }
                    .orEmpty()
                if (videoQualities.isNotEmpty()) {
                    videoQualities.forEach { q ->
                        DownloadOptionRow(
                            icon = Icons.Rounded.Movie,
                            title = "Video MP4 • ${q.label}",
                            subtitle = "Video + Audio • simpan untuk tonton offline",
                            onClick = {
                                onDownloadOption(q.url, "MP4 ${q.label}", "mp4", q.mimeType.ifBlank { "video/mp4" })
                                showDownloadSheet = false
                            },
                        )
                    }
                } else {
                    val fallbackStream = detail?.streamUrl?.takeIf { it.startsWith("http") }
                    if (fallbackStream != null) {
                        DownloadOptionRow(
                            icon = Icons.Rounded.Movie,
                            title = "Video MP4 (Otomatis)",
                            subtitle = "Simpan ke folder Download/VeloTube",
                            onClick = {
                                onDownloadOption(fallbackStream, "MP4", "mp4", "video/mp4")
                                showDownloadSheet = false
                            },
                        )
                    }
                }

                if (audioUrl == null && videoQualities.isEmpty() && detail?.streamUrl.isNullOrBlank()) {
                    Text(
                        text = "Stream unduhan sedang dimuat atau belum tersedia untuk video ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                }
            }
        }
    }

    // Comments + Public Comment & Reply Composer Bottom Sheet
    if (showCommentsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(
            onDismissRequest = { showCommentsSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
            ) {
                Text(
                    text = "Komentar (${uiState.comments.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )

                // Public YouTube Comment Composer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = commentDraft,
                        onValueChange = { commentDraft = it },
                        placeholder = { Text("Tulis komentar publik ke YouTube...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            if (commentDraft.isNotBlank()) {
                                onPostComment(commentDraft.trim())
                                commentDraft = ""
                            }
                        },
                        enabled = commentDraft.isNotBlank(),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Kirim komentar",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (uiState.comments.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Belum ada komentar",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(items = uiState.comments, key = { it.id }) { comment ->
                            Column(modifier = Modifier.fillMaxWidth()) {
                                CommentRow(comment = comment)
                                Row(
                                    modifier = Modifier.padding(start = 58.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    TextButton(
                                        onClick = {
                                            replyingCommentId = if (replyingCommentId == comment.id) null else comment.id
                                            replyDraft = ""
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Reply,
                                            contentDescription = "Balas",
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Balas", style = MaterialTheme.typography.labelSmall)
                                    }
                                }

                                if (replyingCommentId == comment.id) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 58.dp, end = 16.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = replyDraft,
                                            onValueChange = { replyDraft = it },
                                            placeholder = { Text("Balas ${comment.author}...") },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f),
                                        )
                                        IconButton(
                                            onClick = {
                                                if (replyDraft.isNotBlank()) {
                                                    onReplyComment(comment.id, replyDraft.trim())
                                                    replyDraft = ""
                                                    replyingCommentId = null
                                                }
                                            },
                                            enabled = replyDraft.isNotBlank(),
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                                contentDescription = "Kirim balasan",
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    }
                                }

                                if (comment.replies.isNotEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 58.dp, end = 16.dp, bottom = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        comment.replies.forEach { reply ->
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                                ) {
                                                    Text(
                                                        text = "${reply.author} • ${reply.published}",
                                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                    )
                                                    Text(
                                                        text = reply.text,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = "Unduh",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ActionPillSegment(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
            color = if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
private fun WatchActionPill(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (isActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isActive) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
        }
    }
}

private fun buildWatchStatsLine(video: VideoItem, expanded: Boolean): String {
    val parts = listOf(video.viewsLabel, video.publishedLabel).filter { it.isNotBlank() }
    val base = parts.joinToString(" • ")
    return if (expanded) base else "$base  ...lainnya"
}
