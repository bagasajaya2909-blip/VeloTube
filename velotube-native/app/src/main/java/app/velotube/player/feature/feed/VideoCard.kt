package app.velotube.player.feature.feed

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WatchLater
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.velotube.player.core.designsystem.VeloTheme
import app.velotube.player.core.model.VideoItem
import coil3.compose.AsyncImage

/**
 * Full 16:9 Material 3 video card for Home and Subscriptions feeds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoCard(
    video: VideoItem,
    onClick: (VideoItem) -> Unit,
    onWatchLater: (VideoItem) -> Unit,
    onShare: (VideoItem) -> Unit,
    onNotInterested: (VideoItem) -> Unit,
    onBlockChannel: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
    watchedProgress: Float = 0f,
    onChannelClick: ((String) -> Unit)? = null,
) {
    var showMenuSheet by remember { mutableStateOf(false) }
    val clampedProgress = watchedProgress.coerceIn(0f, 1f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick(video) }
            .padding(bottom = 16.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )

            // Bottom-right duration / LIVE / SHORTS badge
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = if (clampedProgress > 0f) 10.dp else 8.dp),
            ) {
                when {
                    video.isLive -> LivePulsingBadge()
                    video.isShort -> ShortsBadge()
                    video.durationLabel.isNotBlank() -> DurationPill(label = video.durationLabel)
                }
            }

            // Watched progress bar at the bottom edge of thumbnail
            if (clampedProgress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(VeloTheme.extendedColors.miniProgressTrack),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clampedProgress)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            ChannelAvatar(
                avatarUrl = video.channelAvatar,
                channelName = video.channelName,
                onClick = if (onChannelClick != null) {
                    { onChannelClick(video.channelId) }
                } else {
                    null
                },
                modifier = Modifier.size(40.dp),
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = video.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = buildVideoMetaLine(video),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = { showMenuSheet = true },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Opsi lainnya",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }

    if (showMenuSheet) {
        VideoActionsBottomSheet(
            video = video,
            onDismiss = { showMenuSheet = false },
            onWatchLater = {
                showMenuSheet = false
                onWatchLater(video)
            },
            onShare = {
                showMenuSheet = false
                onShare(video)
            },
            onNotInterested = {
                showMenuSheet = false
                onNotInterested(video)
            },
            onBlockChannel = {
                showMenuSheet = false
                onBlockChannel(video)
            },
        )
    }
}

/**
 * Compact horizontal video card for related videos, history, and search results.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompactVideoCard(
    video: VideoItem,
    onClick: (VideoItem) -> Unit,
    onWatchLater: (VideoItem) -> Unit,
    onShare: (VideoItem) -> Unit,
    onNotInterested: (VideoItem) -> Unit,
    onBlockChannel: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
    watchedProgress: Float = 0f,
) {
    var showMenuSheet by remember { mutableStateOf(false) }
    val clampedProgress = watchedProgress.coerceIn(0f, 1f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick(video) }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(152.dp)
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )

            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 6.dp, bottom = if (clampedProgress > 0f) 7.dp else 6.dp),
            ) {
                when {
                    video.isLive -> LivePulsingBadge(compact = true)
                    video.isShort -> ShortsBadge(compact = true)
                    video.durationLabel.isNotBlank() -> DurationPill(
                        label = video.durationLabel,
                        compact = true,
                    )
                }
            }

            if (clampedProgress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(VeloTheme.extendedColors.miniProgressTrack),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clampedProgress)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = video.channelName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildCompactMetaLine(video),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        IconButton(
            onClick = { showMenuSheet = true },
            modifier = Modifier.size(32.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Opsi lainnya",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }

    if (showMenuSheet) {
        VideoActionsBottomSheet(
            video = video,
            onDismiss = { showMenuSheet = false },
            onWatchLater = {
                showMenuSheet = false
                onWatchLater(video)
            },
            onShare = {
                showMenuSheet = false
                onShare(video)
            },
            onNotInterested = {
                showMenuSheet = false
                onNotInterested(video)
            },
            onBlockChannel = {
                showMenuSheet = false
                onBlockChannel(video)
            },
        )
    }
}

@Composable
fun ChannelAvatar(
    avatarUrl: String?,
    channelName: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val initial = channelName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "V"
    val clickableModifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier

    Box(
        modifier = clickableModifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (!avatarUrl.isNullOrBlank()) {
            AsyncImage(
                model = avatarUrl,
                contentDescription = channelName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Text(
                text = initial,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@Composable
fun LivePulsingBadge(
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "livePulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "livePulseAlpha",
    )

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = VeloTheme.extendedColors.liveBadge,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 6.dp,
                vertical = if (compact) 2.dp else 3.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 5.dp else 6.dp)
                    .alpha(pulseAlpha)
                    .clip(CircleShape)
                    .background(Color.White),
            )
            Text(
                text = "LIVE",
                style = if (compact) {
                    MaterialTheme.typography.labelSmall
                } else {
                    MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold)
                },
                color = Color.White,
            )
        }
    }
}

@Composable
fun ShortsBadge(
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.Black.copy(alpha = 0.80f),
    ) {
        Text(
            text = "SHORTS",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 6.dp,
                vertical = if (compact) 2.dp else 3.dp,
            ),
        )
    }
}

@Composable
fun DurationPill(
    label: String,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        color = Color.Black.copy(alpha = 0.82f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum",
            ),
            color = Color.White,
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 6.dp,
                vertical = if (compact) 1.dp else 2.dp,
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoActionsBottomSheet(
    video: VideoItem,
    onDismiss: () -> Unit,
    onWatchLater: () -> Unit,
    onShare: () -> Unit,
    onNotInterested: () -> Unit,
    onBlockChannel: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
            ListItem(
                headlineContent = { Text("Tonton Nanti") },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Rounded.WatchLater,
                        contentDescription = null,
                    )
                },
                modifier = Modifier.clickable(onClick = onWatchLater),
            )
            ListItem(
                headlineContent = { Text("Bagikan") },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                    )
                },
                modifier = Modifier.clickable(onClick = onShare),
            )
            ListItem(
                headlineContent = { Text("Tidak tertarik") },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Rounded.VisibilityOff,
                        contentDescription = null,
                    )
                },
                modifier = Modifier.clickable(onClick = onNotInterested),
            )
            ListItem(
                headlineContent = {
                    Text(
                        text = "Blokir channel",
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                supportingContent = {
                    Text(
                        text = video.channelName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Rounded.Block,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier.clickable(onClick = onBlockChannel),
            )
        }
    }
}

private fun buildVideoMetaLine(video: VideoItem): String {
    return listOf(video.channelName, video.viewsLabel, video.publishedLabel)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
}

private fun buildCompactMetaLine(video: VideoItem): String {
    return listOf(video.viewsLabel, video.publishedLabel)
        .filter { it.isNotBlank() }
        .joinToString(" • ")
}
