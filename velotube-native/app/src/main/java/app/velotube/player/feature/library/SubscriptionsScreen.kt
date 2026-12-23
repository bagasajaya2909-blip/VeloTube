package app.velotube.player.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.velotube.player.core.model.ChannelSubscription
import app.velotube.player.core.model.VideoItem
import app.velotube.player.feature.feed.ChannelAvatar
import app.velotube.player.feature.feed.VideoCard

enum class SubscriptionFilter(val label: String) {
    ALL("Semua"),
    VIDEO("Video"),
    SHORTS("Shorts"),
}

data class SubscriptionsUiState(
    val channels: List<ChannelSubscription> = emptyList(),
    val videos: List<VideoItem> = emptyList(),
    val selectedChannelId: String? = null,
    val selectedFilter: SubscriptionFilter = SubscriptionFilter.ALL,
    val watchedProgressMap: Map<String, Float> = emptyMap(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * Stateless Subscriptions screen with PullToRefreshBox, horizontal subscribed channels avatar strip,
 * filter chips (`Semua`, `Video`, `Shorts`), and latest uploads LazyColumn.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubscriptionsScreen(
    uiState: SubscriptionsUiState,
    onRefresh: () -> Unit,
    onChannelSelected: (String?) -> Unit,
    onFilterSelected: (SubscriptionFilter) -> Unit,
    onVideoClick: (VideoItem) -> Unit,
    onWatchLater: (VideoItem) -> Unit,
    onShare: (VideoItem) -> Unit,
    onNotInterested: (VideoItem) -> Unit,
    onBlockChannel: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filteredVideos = uiState.videos.filter { video ->
        val matchesChannel = uiState.selectedChannelId == null || video.channelId == uiState.selectedChannelId
        val matchesType = when (uiState.selectedFilter) {
            SubscriptionFilter.ALL -> true
            SubscriptionFilter.VIDEO -> !video.isShort
            SubscriptionFilter.SHORTS -> video.isShort
        }
        matchesChannel && matchesType
    }

    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        onRefresh = onRefresh,
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            item(key = "subscriptions_title") {
                Text(
                    text = "Subscription",
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            if (uiState.channels.isNotEmpty()) {
                item(key = "channels_strip") {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(
                            items = uiState.channels,
                            key = { it.channelId },
                            contentType = { "channel_avatar" },
                        ) { channel ->
                            val isSelected = uiState.selectedChannelId == channel.channelId
                            Column(
                                modifier = Modifier
                                    .width(64.dp)
                                    .clickable {
                                        onChannelSelected(if (isSelected) null else channel.channelId)
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .border(
                                            width = if (isSelected) 2.5.dp else 0.dp,
                                            color = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            shape = CircleShape,
                                        )
                                        .padding(if (isSelected) 3.dp else 0.dp),
                                ) {
                                    ChannelAvatar(
                                        avatarUrl = channel.thumbnail,
                                        channelName = channel.name,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Text(
                                    text = channel.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }

            item(key = "filter_chips") {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = SubscriptionFilter.entries,
                        key = { it.name },
                        contentType = { "filter_chip" },
                    ) { filter ->
                        FilterChip(
                            selected = uiState.selectedFilter == filter,
                            onClick = { onFilterSelected(filter) },
                            label = { Text(filter.label) },
                        )
                    }
                }
            }

            if (filteredVideos.isEmpty()) {
                item(key = "empty_subscriptions") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Subscriptions,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp),
                        )
                        Text(
                            text = uiState.errorMessage ?: "Belum ada upload terbaru",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (uiState.channels.isEmpty()) {
                                "Subscribe ke channel favorit untuk melihat video terbaru di sini."
                            } else {
                                "Coba pilih filter lain atau muat ulang feed."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Button(onClick = onRefresh) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Muat Ulang")
                        }
                    }
                }
            } else {
                items(
                    items = filteredVideos,
                    key = { it.videoId },
                    contentType = { if (it.isShort) "short_card" else "video_card" },
                ) { video ->
                    VideoCard(
                        video = video,
                        watchedProgress = uiState.watchedProgressMap[video.videoId] ?: 0f,
                        onClick = onVideoClick,
                        onWatchLater = onWatchLater,
                        onShare = onShare,
                        onNotInterested = onNotInterested,
                        onBlockChannel = onBlockChannel,
                        onChannelClick = { channelId -> onChannelSelected(channelId) },
                    )
                }
            }
        }
    }
}
